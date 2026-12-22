package com.meuapp.player

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.provider.MediaStore
import android.webkit.CookieManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec


// Serviço de download: envios ao VK, OK.ru e pCloud depois de baixar.
// Funções do BaixarService separadas por assunto (o estado continua no serviço).

/** Envios automáticos ao terminar um download: VK (se ligado) e depois pCloud. */
internal fun BaixarService.depoisDeBaixar(id: String) {
    val item = Downloads.obter(this, id) ?: return
    val pedirVk = runCatching { JSONObject(item.pedido ?: "{}").optBoolean("enviar_vk") }.getOrDefault(false)
    if ((VkEnvio.auto(this) || pedirVk) && VkEnvio.conectado(this) && VkEnvio.cabe(item)) {
        if (VkEnvio.redeOk(this)) {
            Downloads.alterar(this, id) { it.vk = "enviando"; it.vkProgresso = 0; it.vkErro = null }
            BaixarService.ativos += "vk:$id"
            try { enviarVk(id) } finally { BaixarService.ativos.remove("vk:$id") }
        } else Downloads.alterar(this, id) { it.vk = "aguardando" }
    }
    val pedirOk = runCatching { JSONObject(item.pedido ?: "{}").optBoolean("enviar_ok") }.getOrDefault(false)
    if ((OkEnvio.auto(this) || pedirOk) && OkEnvio.conectado(this) && OkEnvio.cabe(item)) {
        if (OkEnvio.redeOk(this)) {
            Downloads.alterar(this, id) { it.ok = "enviando"; it.okProgresso = 0; it.okErro = null }
            BaixarService.ativos += "ok:$id"
            try { enviarOk(id) } finally { BaixarService.ativos.remove("ok:$id") }
        } else Downloads.alterar(this, id) { it.ok = "aguardando" }
    }
    // aula que já veio do pCloud não volta para lá (ficaria duplicada)
    val doPcloud = runCatching { PcloudCurso.eh(JSONObject(item.pedido ?: "{}").optString("playlist_slug")) }.getOrDefault(false)
    if (Pcloud.conectado(this) && Pcloud.auto(this) && !doPcloud) {
        // aguardando o Wi-Fi para o VK: o pCloud não pode apagar o arquivo antes
        val esperaVk = Downloads.obter(this, id).let { it?.vk == "aguardando" || it?.ok == "aguardando" }
        Downloads.alterar(this, id) { it.nuvem = "enviando"; it.nuvemProgresso = 0 }
        BaixarService.ativos += "nuvem:$id"
        try { enviarNuvem(id, podeApagar = !esperaVk) } finally { BaixarService.ativos.remove("nuvem:$id") }
    }
}

// ---------------------------------------------------------------- VK

internal fun BaixarService.enviarVk(id: String) {
    val item = Downloads.obter(this, id) ?: return
    val uri = item.uri?.let { Uri.parse(it) }
    if (uri == null) {
        Downloads.alterar(this, id) { it.vk = "falhou"; it.vkErro = "O arquivo não está mais no celular." }
        return
    }
    var ultima = 0L
    try {
        val r = VkEnvio.enviar(this, item, uri, { pct ->
            Downloads.alterar(this, id, gravarAgora = false) { it.vkProgresso = pct }
            val agora = System.currentTimeMillis()
            if (agora - ultima > 1000) {
                ultima = agora
                nm.notify(BaixarService.ID_PROGRESSO, NotificationCompat.Builder(this, BaixarService.CANAL)
                    .setSmallIcon(android.R.drawable.stat_sys_upload)
                    .setContentTitle(item.titulo)
                    .setContentText("Enviando para o VK… $pct%")
                    .setProgress(100, pct, false)
                    .setOngoing(true).setOnlyAlertOnce(true)
                    .setContentIntent(abrirTela(null))
                    .build())
            }
        }, { id in BaixarService.cancelados })
        // só apaga se o pCloud não precisar mais do arquivo (envio dele já feito ou desligado)
        val atual = Downloads.obter(this, id)
        val pcloudPendente = Pcloud.conectado(this) && Pcloud.auto(this) && atual?.nuvem != "ok"
        var apagou = false
        // o OK.ru ainda vai precisar do arquivo: não apaga
        if (VkEnvio.apagar(this) && !pcloudPendente && !OkEnvio.pendente(this, atual)) {
            apagou = runCatching {
                if (uri.scheme == "file") File(uri.path!!).delete()
                else contentResolver.delete(uri, null, null) > 0
            }.getOrDefault(false)
        }
        Registro.info(this, "VK", "enviado: \"${item.titulo.take(60)}\" → lista \"${r.lista}\"" +
            (if (r.pendente) " (o VK ainda está processando — entra na lista daqui a pouco)" else " (conferido na lista)") +
            if (apagou) " (apagado do celular)" else "")
        Downloads.alterar(this, id) {
            it.vk = "ok"; it.vkVideo = r.chave; it.vkLista = r.lista; it.vkProgresso = 100; it.vkErro = null
            if (apagou) it.uri = null
        }
        nm.notify(("vk" + id).hashCode(), NotificationCompat.Builder(this, BaixarService.CANAL)
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setContentTitle(item.titulo)
            .setContentText("No VK, na lista \"${r.lista}\"" + if (apagou) " (removido do celular)" else "")
            .setContentIntent(abrirTela(null)).setAutoCancel(true).build())
    } catch (e: Exception) {
        Downloads.alterar(this, id) { it.vk = "falhou"; it.vkErro = e.message ?: e.javaClass.simpleName }
        Registro.erro(this, "VK", "envio de \"${item.titulo.take(60)}\" falhou", e)
        nm.notify(("vk" + id).hashCode(), NotificationCompat.Builder(this, BaixarService.CANAL)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle(item.titulo)
            .setContentText("Falha ao enviar para o VK: ${e.message}")
            .setContentIntent(abrirTela(null)).setAutoCancel(true).build())
    }
}

// ---------------------------------------------------------------- OK.ru

internal fun BaixarService.enviarOk(id: String) {
    val item = Downloads.obter(this, id) ?: return
    val uri = item.uri?.let { Uri.parse(it) }
    if (uri == null) {
        Downloads.alterar(this, id) { it.ok = "falhou"; it.okErro = "O arquivo não está mais no celular." }
        return
    }
    var ultima = 0L
    try {
        val r = OkEnvio.enviar(this, item, uri, { pct ->
            Downloads.alterar(this, id, gravarAgora = false) { it.okProgresso = pct }
            val agora = System.currentTimeMillis()
            if (agora - ultima > 1000) {
                ultima = agora
                nm.notify(BaixarService.ID_PROGRESSO, NotificationCompat.Builder(this, BaixarService.CANAL)
                    .setSmallIcon(android.R.drawable.stat_sys_upload)
                    .setContentTitle(item.titulo)
                    .setContentText("Enviando para o OK.ru… $pct%")
                    .setProgress(100, pct, false)
                    .setOngoing(true).setOnlyAlertOnce(true)
                    .setContentIntent(abrirTela(null))
                    .build())
            }
        }, { id in BaixarService.cancelados })
        Downloads.alterar(this, id) { it.ok = "ok"; it.okVideo = r.video; it.okAlbum = r.album; it.okProgresso = 100; it.okErro = null }
        // só apaga se ninguém mais precisa do arquivo (VK e pCloud já enviados ou desligados)
        val atual = Downloads.obter(this, id)
        val pedirVk = runCatching { JSONObject(atual?.pedido ?: "{}").optBoolean("enviar_vk") }.getOrDefault(false)
        val vkPendente = atual != null && atual.vk != "ok" && (VkEnvio.auto(this) || pedirVk || atual.vk != null) &&
            VkEnvio.conectado(this) && VkEnvio.cabe(atual)
        val doPcloud = runCatching { PcloudCurso.eh(JSONObject(atual?.pedido ?: "{}").optString("playlist_slug")) }.getOrDefault(false)
        val pcloudPendente = Pcloud.conectado(this) && Pcloud.auto(this) && atual?.nuvem != "ok" && !doPcloud
        var apagou = false
        if (OkEnvio.apagar(this) && !vkPendente && !pcloudPendente) {
            apagou = runCatching {
                if (uri.scheme == "file") File(uri.path!!).delete()
                else contentResolver.delete(uri, null, null) > 0
            }.getOrDefault(false)
            if (apagou) Downloads.alterar(this, id) { it.uri = null }
        }
        Registro.info(this, "OK.ru", "enviado: \"${item.titulo.take(60)}\" → \"${r.album}\" (vídeo ${r.video})" + if (apagou) " (apagado do celular)" else "")
        nm.notify(("ok" + id).hashCode(), NotificationCompat.Builder(this, BaixarService.CANAL)
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setContentTitle(item.titulo)
            .setContentText("No OK.ru, em \"${r.album}\"" + if (apagou) " (removido do celular)" else "")
            .setContentIntent(abrirTela(null)).setAutoCancel(true).build())
    } catch (e: Exception) {
        Downloads.alterar(this, id) { it.ok = "falhou"; it.okErro = e.message ?: e.javaClass.simpleName }
        Registro.erro(this, "OK.ru", "envio de \"${item.titulo.take(60)}\" falhou", e)
        nm.notify(("ok" + id).hashCode(), NotificationCompat.Builder(this, BaixarService.CANAL)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle(item.titulo)
            .setContentText("Falha ao enviar para o OK.ru: ${e.message}")
            .setContentIntent(abrirTela(null)).setAutoCancel(true).build())
    }
}

// ---------------------------------------------------------------- pCloud

internal fun BaixarService.enviarNuvem(id: String, podeApagar: Boolean = true) {
    val item = Downloads.obter(this, id) ?: return
    val uri = item.uri?.let { Uri.parse(it) }
    if (uri == null) {
        Downloads.alterar(this, id) { it.nuvem = "falhou"; it.nuvemErro = "O arquivo não está mais no celular." }
        return
    }
    val nome = BaixarService.nomeSeguro(item.titulo) + if (ehMp4Nome(uri)) ".mp4" else ".ts"
    var ultima = 0L
    try {
        val fileId = Pcloud.enviar(this, uri, nomeArquivo(uri) ?: nome, { pct ->
            Downloads.alterar(this, id, gravarAgora = false) { it.nuvemProgresso = pct }
            val agora = System.currentTimeMillis()
            if (agora - ultima > 1000) {
                ultima = agora
                nm.notify(BaixarService.ID_PROGRESSO, NotificationCompat.Builder(this, BaixarService.CANAL)
                    .setSmallIcon(android.R.drawable.stat_sys_upload)
                    .setContentTitle(item.titulo)
                    .setContentText("Enviando para o pCloud… $pct%")
                    .setProgress(100, pct, false)
                    .setOngoing(true).setOnlyAlertOnce(true)
                    .setContentIntent(abrirTela(null))
                    .build())
            }
        }, { id in BaixarService.cancelados })
        var apagou = false
        // não apaga se o VK ainda vai precisar do arquivo (aguardando Wi-Fi ou enviando)
        val vkPendente = Downloads.obter(this, id)?.vk.let { it == "aguardando" || it == "enviando" } ||
            OkEnvio.pendente(this, Downloads.obter(this, id))
        // apaga se o pCloud pede, ou se o VK pedia e já recebeu (ele esperou o pCloud terminar)
        val apagarPeloVk = VkEnvio.apagar(this) && Downloads.obter(this, id)?.vk == "ok" ||
            OkEnvio.apagar(this) && Downloads.obter(this, id)?.ok == "ok"
        if ((Pcloud.apagar(this) || apagarPeloVk) && podeApagar && !vkPendente) {
            apagou = runCatching {
                if (uri.scheme == "file") File(uri.path!!).delete()
                else contentResolver.delete(uri, null, null) > 0
            }.getOrDefault(false)
        }
        Registro.info(this, "pCloud", "enviado: \"${item.titulo.take(60)}\"" + if (apagou) " (apagado do celular)" else "")
        Downloads.alterar(this, id) {
            it.nuvem = "ok"; it.nuvemId = fileId; it.nuvemProgresso = 100; it.nuvemErro = null
            if (apagou) it.uri = null
        }
        nm.notify(("nuvem" + id).hashCode(), NotificationCompat.Builder(this, BaixarService.CANAL)
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setContentTitle(item.titulo)
            .setContentText(if (apagou) "Salvo no pCloud (removido do celular)" else "Salvo no pCloud")
            .setContentIntent(abrirTela(null)).setAutoCancel(true).build())
    } catch (e: Exception) {
        Downloads.alterar(this, id) {
            it.nuvem = "falhou"; it.nuvemErro = e.message ?: e.javaClass.simpleName
        }
        Registro.erro(this, "pCloud", "envio de \"${item.titulo.take(60)}\" falhou", e)
        nm.notify(("nuvem" + id).hashCode(), NotificationCompat.Builder(this, BaixarService.CANAL)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle(item.titulo)
            .setContentText("Falha ao enviar para o pCloud: ${e.message}")
            .setContentIntent(abrirTela(null)).setAutoCancel(true).build())
    }
}

internal fun BaixarService.ehMp4Nome(uri: Uri) = (nomeArquivo(uri) ?: "").endsWith(".mp4")

internal fun BaixarService.nomeArquivo(uri: Uri): String? = runCatching {
    if (uri.scheme == "file") return@runCatching uri.lastPathSegment
    contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) else null
    }
}.getOrNull()
