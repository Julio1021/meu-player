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


// Serviço de download: progresso e avisos (notificações).
// Funções do BaixarService separadas por assunto (o estado continua no serviço).

// ---------------------------------------------------------------- progresso / notificações

@Volatile private var gravadoEm = 0L

internal fun BaixarService.progresso(t: BaixarService.Tarefa, pct: Int, extra: String? = null) {
    // a tela lê da memória; o arquivo da lista é regravado no máximo a cada 10 s (não a cada segundo)
    val agora = System.currentTimeMillis()
    val gravar = pct < 0 || agora - gravadoEm > 10_000
    if (gravar) gravadoEm = agora
    Downloads.alterar(this, t.id, gravarAgora = gravar) {
        if (pct >= 0) it.progresso = pct
        it.detalhes = t.log.toString()
    }
    nm.notify(BaixarService.ID_PROGRESSO, notifProgresso(t.titulo, pct, 100, extra))
}

internal fun BaixarService.abrirTela(id: String?): PendingIntent {
    val i = if (id != null) Intent(this, OfflinePlayerActivity::class.java).putExtra("id", id)
    else Intent(this, DownloadsActivity::class.java)
    return PendingIntent.getActivity(
        this, id?.hashCode() ?: 0,
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )
}

internal fun BaixarService.notifProgresso(titulo: String, atual: Int, max: Int, extra: String? = null): Notification =
    NotificationCompat.Builder(this, BaixarService.CANAL)
        .setSmallIcon(android.R.drawable.stat_sys_download)
        .setContentTitle(titulo)
        .setContentText(
            when {
                atual < 0 -> "Finalizando o arquivo…"
                max > 0 && atual > 0 -> "Baixando… $atual%" + (extra?.let { " · $it" } ?: "")
                else -> "Preparando download…"
            }
        )
        .setProgress(100, atual.coerceAtLeast(0), atual <= 0)
        // capítulo na fila: quantos ainda faltam depois deste
        .apply { (aFazer() - 1).takeIf { it > 0 }?.let { setSubText("mais $it na fila") } }
        .setContentIntent(abrirTela(null))
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .build()

internal fun BaixarService.notifFim(t: BaixarService.Tarefa, texto: String, ok: Boolean) {
    val n = NotificationCompat.Builder(this, BaixarService.CANAL)
        .setSmallIcon(if (ok) android.R.drawable.stat_sys_download_done else android.R.drawable.stat_notify_error)
        .setContentTitle(t.titulo)
        .setContentText(texto)
        .setStyle(NotificationCompat.BigTextStyle().bigText(texto))
        .setContentIntent(abrirTela(if (ok) t.id else null))
        .setAutoCancel(true)
        .build()
    nm.notify(t.id.hashCode(), n)
}
