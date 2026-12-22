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


// Serviço de download: arquivo direto (continua de onde parou), cópia do Drive, rede e gravação na galeria.
// Funções do BaixarService separadas por assunto (o estado continua no serviço).

/**
 * Vídeo escolhido no seletor do Android (Google Drive, Downloads, cartão…): o próprio
 * app de origem entrega o arquivo (o Drive baixa na hora); o app copia com progresso.
 */
internal fun BaixarService.copiarLocal(t: BaixarService.Tarefa, uri: Uri): Pair<Uri, Long> {
    t.anota("Modo: arquivo escolhido no celular/Drive")
    val cr = contentResolver
    val nome = t.p.optString("nome_arquivo").ifBlank { BaixarService.nomeSeguro(t.titulo) + ".mp4" }
    val mime = t.p.optString("mime").takeIf { it.startsWith("video/") } ?: runCatching { cr.getType(uri) }.getOrNull()
        ?.takeIf { it.startsWith("video/") } ?: "video/mp4"
    val total = t.p.optLong("tamanho", -1L).takeIf { it > 0 }
        ?: runCatching { cr.openAssetFileDescriptor(uri, "r")?.use { it.length } }.getOrNull()?.takeIf { it > 0 } ?: -1L
    if (total > 0) {
        val livre = runCatching { android.os.StatFs(cacheDir.path).availableBytes }.getOrDefault(Long.MAX_VALUE)
        if (livre < total * 2 + 50L * 1048576)
            throw Aviso("Falta espaço no celular: este vídeo precisa de uns ${(total * 2 + 50L * 1048576) / 1048576} MB livres (há ${livre / 1048576} MB).")
    }
    val tmp = File(cacheDir, "dl_" + t.id).apply { deleteRecursively(); mkdirs() }
    try {
        val dest = File(tmp, "video")
        val ent = try { cr.openInputStream(uri) } catch (e: SecurityException) {
            throw Aviso("O app perdeu o acesso a este arquivo. Escolha o vídeo de novo.")
        } catch (e: java.io.FileNotFoundException) {
            throw Aviso("O arquivo não foi encontrado (foi apagado ou movido?). Escolha de novo.")
        } ?: throw Aviso("Não consegui abrir o arquivo.")
        var lidos = 0L
        var ultima = 0L
        ent.use { inp ->
            FileOutputStream(dest).use { out ->
                val buf = ByteArray(256 * 1024)
                while (true) {
                    checar(t)
                    val n = inp.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    lidos += n
                    val agora = System.currentTimeMillis()
                    if (agora - ultima > 1000) {
                        ultima = agora
                        progresso(t, if (total > 0) (lidos * 100 / total).toInt().coerceAtMost(99) else 0,
                            if (total > 0) "${lidos / 1048576} de ${total / 1048576} MB" else "${lidos / 1048576} MB")
                    }
                }
            }
        }
        if (lidos == 0L) throw Aviso("O arquivo veio vazio.")
        t.anota("Copiado: ${lidos / 1048576} MB")
        return salvarNaGaleria(dest, nome, mime)
    } finally {
        tmp.deleteRecursively()
    }
}

/** Pede de novo o link do vídeo (o anterior venceu): VK, Gran e Estratégia Concursos. */
internal fun BaixarService.linkNovo(t: BaixarService.Tarefa, origem: String): String? = runCatching {
    when {
        Ok.ehPseudo(origem) -> { Ok.esquecer(origem); Ok.resolver(this, origem) }
        Vk.ehPseudo(origem) -> { Vk.esquecer(origem); Vk.resolver(this, origem) }
        Gran.ehPseudo(origem) -> { Gran.esquecer(origem); Gran.resolver(this, origem) }
        Focus.ehPseudo(origem) -> { Focus.esquecer(origem); Focus.listaReal(this, origem) }
        Direcao.ehPseudo(origem) -> { Direcao.esquecer(origem); Direcao.resolver(this, origem) }
        PcloudCurso.ehPseudo(origem) -> { PcloudCurso.esquecer(origem); PcloudCurso.resolver(this, PcloudCurso.semPartesUrl(origem), paraBaixar = true) }
        CursoApi.ehConcursos(t.p.optString("playlist_slug")) ->
            CursoApi.renovarLink(this, t.p.optString("playlist_slug"), t.p.optString("playlist_capitulo"), origem)
        else -> null
    }
}.onFailure { t.anota("Não consegui um link novo: ${it.message}") }.getOrNull()?.also { t.anota("Link do vídeo renovado") }

// ---------------------------------------------------------------- rede

internal fun BaixarService.temInternet(): Boolean = runCatching {
    val cm = getSystemService(android.net.ConnectivityManager::class.java) ?: return true
    val n = cm.activeNetwork ?: return false
    cm.getNetworkCapabilities(n)?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
}.getOrDefault(true)

/** Sem internet: espera ela voltar (até 30 min), com aviso na notificação, e segue de onde parou. */
internal fun BaixarService.esperarRede(t: BaixarService.Tarefa) {
    // caiu porque saiu do Wi-Fi: com "Baixar só no Wi-Fi", não continua pelos dados
    if (SoWifi.ligado(this) && !SoWifi.liberado(t.p) && SoWifi.usaInternet(t.p) && SoWifi.nosDados(this)) { emDados = true; esperarWifi(t) }
    if (temInternet()) return
    t.anota("Sem internet: aguardando a conexão voltar")
    nm.notify(BaixarService.ID_PROGRESSO, NotificationCompat.Builder(this, BaixarService.CANAL)
        .setSmallIcon(android.R.drawable.stat_sys_download).setContentTitle(t.titulo)
        .setContentText("Sem internet — continua sozinho quando a conexão voltar")
        .setProgress(0, 0, true).setOngoing(true).setOnlyAlertOnce(true)
        .setContentIntent(abrirTela(null)).build())
    val limite = System.currentTimeMillis() + 30 * 60_000L
    while (!temInternet()) {
        if (t.id in BaixarService.cancelados) throw BaixarService.Cancelado()
        if (System.currentTimeMillis() > limite)
            throw Aviso("Ficou sem internet por 30 minutos. Toque em \"Tentar de novo\" — continua de onde parou.")
        Thread.sleep(3000)
    }
    t.anota("Internet voltou")
}

internal fun BaixarService.getComRetentativa(h: HlsCliente, url: String, t: BaixarService.Tarefa): ByteArray {
    var erro: IOException? = null
    val esperas = longArrayOf(1, 2, 4, 8, 15, 30)
    repeat(esperas.size + 1) { n ->
        checar(t)
        try {
            return h.get(url, anotar = false)
        } catch (e: Aviso) {
            throw e
        } catch (e: IOException) {
            erro = e
            if (n == esperas.size) return@repeat
            esperarRede(t)
            Thread.sleep(esperas[n] * 1000)
        }
    }
    t.anota("Segmento falhou ${esperas.size + 1}x: ${h.curto(url)}")
    throw erro ?: IOException("falha de rede")
}

// ---------------------------------------------------------------- arquivo direto

internal fun BaixarService.direto(t: BaixarService.Tarefa, h: HlsCliente, url: String, tmp: File, renovar: () -> String?): Pair<Uri, Long> {
    t.anota("Modo: arquivo direto")
    val dest = File(tmp, "video")
    // velocidade média dos últimos ~10 s, para mostrar quanto falta
    val amostras = ArrayDeque<Pair<Long, Long>>()
    baixarArquivo(t, h, url, dest, renovar) { lidos, total ->
        val agora = System.currentTimeMillis()
        if (amostras.isNotEmpty() && lidos < amostras.last().second) amostras.clear()   // recomeçou
        amostras.addLast(agora to lidos)
        while (amostras.size > 2 && agora - amostras.first().first > 10_000) amostras.removeFirst()
        val (t0, b0) = amostras.first()
        val bps = if (agora - t0 >= 2000) (lidos - b0) * 1000 / (agora - t0) else 0L
        val extra = buildString {
            if (total > 0) append("${lidos / 1048576} de ${total / 1048576} MB")
            if (bps > 0) {
                append(" · ").append(String.format(java.util.Locale("pt", "BR"), "%.1f MB/s", bps / 1048576.0))
                if (total > lidos) {
                    val seg = (total - lidos) / bps
                    append(" · faltam ").append(if (seg >= 60) "${(seg + 30) / 60} min" else "$seg s")
                }
            }
        }.ifBlank { null }
        progresso(t, if (total > 0) (lidos * 100 / total).toInt().coerceAtMost(99) else 0, extra)
    }
    anotarResolucao(t, dest)
    return salvarNaGaleria(dest, BaixarService.nomeSeguro(t.titulo) + ".mp4", "video/mp4")
}

/** Só para o diagnóstico: largura × altura lidas do próprio arquivo baixado. */
internal fun BaixarService.anotarResolucao(t: BaixarService.Tarefa, arquivo: File) {
    runCatching {
        val r = android.media.MediaMetadataRetriever()
        try {
            r.setDataSource(arquivo.path)
            val l = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
            val a = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
            val taxa = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull()
            t.anota("Resolução do arquivo baixado: ${l ?: "?"} × ${a ?: "?"}" +
                (taxa?.takeIf { it > 0 }?.let { " · " + String.format(java.util.Locale("pt", "BR"), "%.1f Mbps", it / 1_000_000.0) } ?: ""))
        } finally { runCatching { r.release() } }
    }.onFailure { t.anota("Resolução do arquivo baixado: não consegui ler (${it.javaClass.simpleName})") }
}

/**
 * Baixa um arquivo continuando de onde parou: se a conexão cai, espera a internet
 * e pede só o que falta (Range); se o link vence (401/403/404/410), pede um novo.
 * O tamanho total fica anotado ao lado, para não emendar arquivos diferentes.
 */
internal fun BaixarService.baixarArquivo(t: BaixarService.Tarefa, h: HlsCliente, url: String, dest: File, renovar: (() -> String?)?,
                          aoAvancar: (Long, Long) -> Unit) {
    val anotado = File(dest.path + ".total")
    var link = url
    var falhas = 0
    var quedas = 0
    var renovacoes = 0
    var ultima = 0L
    var avisouEspaco = false
    while (true) {
        checar(t)
        val ja = if (dest.exists()) dest.length() else 0L
        val totalAnotado = runCatching { anotado.readText().trim().toLong() }.getOrDefault(-1L)
        if (ja > 0 && ja == totalAnotado) { t.anota("Arquivo já estava completo (${ja / 1048576} MB)"); return }
        val c = h.abrir(link)
        if (ja > 0) c.setRequestProperty("Range", "bytes=$ja-")
        var avancou = false
        try {
            val code = c.responseCode
            if (ja > 0 || falhas > 0) t.anota("GET (${ja / 1048576} MB já baixados) → HTTP $code")
            else t.anota("GET ${h.curto(link)} → HTTP $code · ${c.contentType} · ${c.contentLengthLong / 1048576} MB")
            if (code == 416 && ja > 0) {
                // pediu além do fim: o pedaço guardado não confere — recomeça
                dest.delete(); anotado.delete(); continue
            }
            if (code in setOf(401, 403, 404, 410) && renovar != null && renovacoes < 3) {
                renovacoes++
                val novo = renovar()
                if (novo != null && novo.startsWith("http")) { link = novo; continue }
            }
            if (code == 401 || code == 403) throw Aviso("O servidor recusou o acesso ao vídeo (HTTP $code).")
            if (code == 404 || code == 410) throw Aviso("O vídeo não foi encontrado no servidor (HTTP $code).")
            if (code !in 200..299) throw IOException("servidor respondeu $code")
            val parcial = code == 206 && ja > 0
            val total = if (parcial) {
                c.getHeaderField("Content-Range")?.substringAfter('/')?.trim()?.toLongOrNull() ?: -1L
            } else c.contentLengthLong
            if (!parcial && ja > 0) { t.anota("O servidor não continua downloads: recomeçando"); dest.delete() }
            if (parcial && totalAnotado > 0 && total > 0 && total != totalAnotado) {
                t.anota("O arquivo no servidor mudou: recomeçando"); dest.delete(); anotado.delete(); continue
            }
            if (total > 0) anotado.writeText(total.toString())
            // espaço: o arquivo inteiro aqui e a cópia na galeria
            if (total > 0 && !avisouEspaco) {
                avisouEspaco = true
                val livre = runCatching { android.os.StatFs(cacheDir.path).availableBytes }.getOrDefault(Long.MAX_VALUE)
                val falta = (total - (if (parcial) ja else 0L)) + total + 50L * 1048576
                if (livre < falta) throw Aviso("Falta espaço no celular: este vídeo precisa de uns " +
                    "${falta / 1048576} MB livres (há ${livre / 1048576} MB).")
            }
            var lidos = if (parcial) ja else 0L
            c.inputStream.use { inp ->
                FileOutputStream(dest, parcial).use { out ->
                    val buf = ByteArray(256 * 1024)
                    while (true) {
                        checar(t)
                        val n = inp.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        lidos += n
                        avancou = true
                        val agora = System.currentTimeMillis()
                        if (agora - ultima > 1000) { ultima = agora; aoAvancar(lidos, total) }
                    }
                }
            }
            if (total > 0 && lidos < total) throw IOException("conexão caiu (${lidos / 1048576} de ${total / 1048576} MB)")
            aoAvancar(lidos, total)
            return
        } catch (e: BaixarService.Cancelado) {
            throw e
        } catch (e: Aviso) {
            throw e
        } catch (e: IOException) {
            if ((e.message ?: "").contains("ENOSPC", true)) throw Aviso("O celular ficou sem espaço durante o download.")
            // só conta como falha seguida quando nada avançou (queda no meio de um arquivo grande é normal)
            falhas = if (avancou) 1 else falhas + 1
            quedas++
            t.anota("Conexão interrompida (${e.javaClass.simpleName}: ${e.message}) · tentativa $falhas")
            if (falhas > 8 || quedas > 40) throw Aviso("A conexão caiu várias vezes. Toque em \"Tentar de novo\" — continua de onde parou.")
            esperarRede(t)
            Thread.sleep(minOf(30_000L, 1000L shl (falhas - 1).coerceAtMost(5)))
        } finally {
            c.disconnect()
        }
    }
}

internal fun BaixarService.salvarNaGaleria(arq: File, nome: String, mime: String): Pair<Uri, Long> {
    val tamanho = arq.length()
    if (Build.VERSION.SDK_INT >= 29) {
        val cv = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, nome)
            put(MediaStore.Video.Media.MIME_TYPE, mime)
            put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/Meu Player")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val uri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, cv)
            ?: throw Aviso("Não consegui gravar o vídeo na galeria.")
        try {
            val out = contentResolver.openOutputStream(uri) ?: throw Aviso("Não consegui gravar o vídeo na galeria.")
            out.use { o -> arq.inputStream().use { it.copyTo(o) } }
            cv.clear()
            cv.put(MediaStore.Video.Media.IS_PENDING, 0)
            contentResolver.update(uri, cv, null, null)
        } catch (e: Exception) {
            // não deixa um arquivo pela metade (e invisível) ocupando espaço
            runCatching { contentResolver.delete(uri, null, null) }
            if (e is java.io.IOException && (e.message ?: "").contains("ENOSPC", true)) throw Aviso("Sem espaço no celular para salvar o vídeo.")
            throw e
        }
        return uri to tamanho
    }
    val f = arquivoLivre(File(getExternalFilesDir(Environment.DIRECTORY_MOVIES), "Meu Player").apply { mkdirs() }, nome)
    arq.copyTo(f)
    return Uri.fromFile(f) to tamanho
}

/** Android 9 ou anterior: não sobrescreve outra aula de mesmo nome ("Aula (2).mp4", como a galeria faz). */
internal fun BaixarService.arquivoLivre(dir: File, nome: String): File {
    var f = File(dir, nome)
    val base = nome.substringBeforeLast('.'); val ext = nome.substringAfterLast('.', "")
    var n = 2
    while (f.exists()) { f = File(dir, "$base ($n)" + if (ext.isNotEmpty()) ".$ext" else ""); n++ }
    return f
}

/** .ts vai para Downloads/Meu Player (a galeria do Android não aceita esse formato). */
internal fun BaixarService.salvarTs(arq: File, nome: String): Pair<Uri, Long> {
    val tamanho = arq.length()
    if (Build.VERSION.SDK_INT >= 29) {
        val cv = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, nome)
            put(MediaStore.Downloads.MIME_TYPE, "video/mp2t")
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Meu Player")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv)
            ?: throw Aviso("Não consegui gravar o vídeo no celular.")
        try {
            val out = contentResolver.openOutputStream(uri) ?: throw Aviso("Não consegui gravar o vídeo no celular.")
            out.use { o -> arq.inputStream().use { it.copyTo(o) } }
            cv.clear()
            cv.put(MediaStore.Downloads.IS_PENDING, 0)
            contentResolver.update(uri, cv, null, null)
        } catch (e: Exception) {
            // não deixa um arquivo pela metade (e invisível) ocupando espaço
            runCatching { contentResolver.delete(uri, null, null) }
            if (e is java.io.IOException && (e.message ?: "").contains("ENOSPC", true)) throw Aviso("Sem espaço no celular para salvar o vídeo.")
            throw e
        }
        return uri to tamanho
    }
    val f = arquivoLivre(File(getExternalFilesDir(Environment.DIRECTORY_MOVIES), "Meu Player").apply { mkdirs() }, nome)
    arq.copyTo(f)
    return Uri.fromFile(f) to tamanho
}
