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
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Baixa videoaulas em HLS (.m3u8) — sem criptografia ou com AES-128 —
 * e salva como .mp4 na galeria (Filmes/Meu Player).
 * Roda como serviço em primeiro plano, com progresso na notificação.
 */
class BaixarService : Service() {

    companion object {
        private const val CANAL = "downloads"
        private const val ID_PROGRESSO = 1

        /** [playlists]: endereços .m3u8 candidatos, do mais recente para o mais antigo. */
        fun iniciar(ctx: Context, playlists: List<String>, titulo: String, ua: String, referer: String) {
            val i = Intent(ctx, BaixarService::class.java)
                .putExtra("playlists", playlists.toTypedArray())
                .putExtra("titulo", titulo)
                .putExtra("ua", ua)
                .putExtra("referer", referer)
            ContextCompat.startForegroundService(ctx, i)
        }

        fun nomeSeguro(s: String): String =
            s.replace(Regex("[\\\\/:*?\"<>|\\n\\r\\t]"), " ")
                .replace(Regex("\\s+"), " ").trim().take(90).ifEmpty { "videoaula" }
    }

    private class Tarefa(val playlists: List<String>, val titulo: String, val ua: String, val referer: String)
    private class Protegido : IOException("Este vídeo é protegido (DRM) e não pode ser baixado.")

    private val executor = Executors.newSingleThreadExecutor()
    private val pendentes = AtomicInteger(0)
    private val nm by lazy { getSystemService(NotificationManager::class.java) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel(CANAL, "Downloads", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val titulo = intent?.getStringExtra("titulo") ?: "videoaula"
        ServiceCompat.startForeground(
            this, ID_PROGRESSO, notifProgresso(titulo, 0, 0),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        )
        val pls = intent?.getStringArrayExtra("playlists")?.toList().orEmpty()
        if (pls.isEmpty()) {
            if (pendentes.get() == 0) encerrar()
            return START_NOT_STICKY
        }
        val t = Tarefa(pls, titulo, intent!!.getStringExtra("ua") ?: "", intent.getStringExtra("referer") ?: "")
        pendentes.incrementAndGet()
        executor.execute {
            try {
                val uri = baixar(t)
                notifFim(t.titulo, "Download concluído — toque para assistir", uri)
            } catch (e: Throwable) {
                notifFim(t.titulo, "Falha no download: " + (e.message ?: e.javaClass.simpleName), null)
            } finally {
                if (pendentes.decrementAndGet() == 0) encerrar()
            }
        }
        return START_NOT_STICKY
    }

    private fun encerrar() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        executor.shutdownNow()
        super.onDestroy()
    }

    // ---------------------------------------------------------------- download

    private fun baixar(t: Tarefa): Uri? {
        // Escolhe a playlist: prefere uma "master" (lista de qualidades) recente.
        var escolhida: String? = null
        var texto: String? = null
        for (url in t.playlists.take(12)) {
            val txt = try { String(get(url, t)) } catch (e: IOException) { continue }
            if (!txt.contains("#EXTM3U")) continue
            if (escolhida == null) { escolhida = url; texto = txt }
            if (txt.contains("#EXT-X-STREAM-INF")) { escolhida = url; texto = txt; break }
        }
        if (escolhida == null || texto == null) throw IOException("não consegui ler o endereço do vídeo")

        var videoPl: String = escolhida
        var audioPl: String? = null
        val txtEscolhido: String = texto
        if (txtEscolhido.contains("#EXT-X-STREAM-INF")) {
            val (v, a) = melhorVariante(escolhida, txtEscolhido)
            videoPl = v; audioPl = a
        }

        val tmp = File(cacheDir, "dl_" + System.currentTimeMillis()).apply { mkdirs() }
        try {
            val partes = mutableListOf<File>()
            val v = File(tmp, "video")
            baixarMidia(videoPl, v, t, if (audioPl != null) 0.0 to 0.85 else 0.0 to 1.0)
            partes += v
            if (audioPl != null) {
                val a = File(tmp, "audio")
                baixarMidia(audioPl, a, t, 0.85 to 1.0)
                partes += a
            }
            nm.notify(ID_PROGRESSO, notifProgresso(t.titulo, -1, 0))
            val mp4 = File(tmp, "final.mp4")
            return try {
                remux(partes, mp4)
                salvarNaGaleria(mp4, nomeSeguro(t.titulo) + ".mp4", "video/mp4")
            } catch (e: Exception) {
                // Se não der para converter, salva o arquivo bruto (abre no VLC).
                val bruto = partes.first()
                val ext = if (ehFmp4(bruto)) ".mp4" else ".ts"
                salvarNaGaleria(bruto, nomeSeguro(t.titulo) + ext, if (ext == ".mp4") "video/mp4" else "video/mp2t")
            }
        } finally {
            tmp.deleteRecursively()
        }
    }

    private fun atributos(linha: String): Map<String, String> {
        val m = HashMap<String, String>()
        Regex("([A-Z0-9-]+)=(\"[^\"]*\"|[^,]*)").findAll(linha.substringAfter(':')).forEach {
            m[it.groupValues[1]] = it.groupValues[2].trim('"')
        }
        return m
    }

    private fun resolver(base: String, rel: String) = URL(URL(base), rel).toString()

    /** Retorna (playlist de vídeo de maior qualidade, playlist de áudio separado ou null). */
    private fun melhorVariante(base: String, txt: String): Pair<String, String?> {
        val linhas = txt.lines().map { it.trim() }
        val audios = HashMap<String, String>()
        linhas.filter { it.startsWith("#EXT-X-MEDIA:") }.forEach {
            val a = atributos(it)
            if (a["TYPE"] == "AUDIO" && a["URI"] != null) {
                val g = a["GROUP-ID"] ?: ""
                if (!audios.containsKey(g) || a["DEFAULT"] == "YES") audios[g] = resolver(base, a["URI"]!!)
            }
        }
        var melhor: String? = null
        var melhorBw = -1L
        var melhorAudio: String? = null
        for (i in linhas.indices) {
            if (!linhas[i].startsWith("#EXT-X-STREAM-INF")) continue
            val a = atributos(linhas[i])
            val uri = linhas.drop(i + 1).firstOrNull { it.isNotEmpty() && !it.startsWith("#") } ?: continue
            val bw = a["BANDWIDTH"]?.toLongOrNull() ?: 0L
            if (bw > melhorBw) {
                melhorBw = bw
                melhor = resolver(base, uri)
                melhorAudio = a["AUDIO"]?.let { audios[it] }
            }
        }
        return (melhor ?: throw IOException("playlist sem qualidades")) to melhorAudio
    }

    private class Seg(val url: String, val chave: ByteArray?, val iv: ByteArray?, val seq: Long)

    private fun baixarMidia(urlPl: String, destino: File, t: Tarefa, faixa: Pair<Double, Double>) {
        val txt = String(get(urlPl, t))
        if (!txt.contains("#EXTM3U")) throw IOException("playlist inválida")
        val chaves = HashMap<String, ByteArray>()
        var chave: ByteArray? = null
        var iv: ByteArray? = null
        var seq = 0L
        var mapa: String? = null
        val segs = ArrayList<Seg>()
        for (raw in txt.lines()) {
            val l = raw.trim()
            when {
                l.startsWith("#EXT-X-MEDIA-SEQUENCE:") -> seq = l.substringAfter(':').trim().toLongOrNull() ?: 0L
                l.startsWith("#EXT-X-KEY:") || l.startsWith("#EXT-X-SESSION-KEY:") -> {
                    val a = atributos(l)
                    when (a["METHOD"]) {
                        null, "NONE" -> { chave = null; iv = null }
                        "AES-128" -> {
                            val u = resolver(urlPl, a["URI"] ?: throw IOException("chave sem endereço"))
                            chave = chaves.getOrPut(u) { get(u, t) }
                            iv = a["IV"]?.let { hex(it) }
                        }
                        else -> throw Protegido()
                    }
                }
                l.startsWith("#EXT-X-MAP:") -> mapa = atributos(l)["URI"]?.let { resolver(urlPl, it) }
                l.startsWith("#EXT-X-BYTERANGE") -> throw IOException("formato de vídeo não suportado")
                l.isNotEmpty() && !l.startsWith("#") -> {
                    segs += Seg(resolver(urlPl, l), chave, iv, seq)
                    seq++
                }
            }
        }
        if (segs.isEmpty()) throw IOException("vídeo sem segmentos")

        var ultimaNotif = 0L
        FileOutputStream(destino).use { out ->
            mapa?.let { out.write(get(it, t)) }
            segs.forEachIndexed { i, s ->
                if (Thread.currentThread().isInterrupted) throw IOException("cancelado")
                var b = getComRetentativa(s.url, t)
                if (s.chave != null) b = decifrar(b, s.chave, s.iv ?: ivDaSequencia(s.seq))
                out.write(b)
                val agora = System.currentTimeMillis()
                if (agora - ultimaNotif > 1000 || i == segs.size - 1) {
                    ultimaNotif = agora
                    val p = faixa.first + (faixa.second - faixa.first) * (i + 1) / segs.size
                    nm.notify(ID_PROGRESSO, notifProgresso(t.titulo, (p * 100).toInt(), 100))
                }
            }
        }
    }

    private fun hex(s: String): ByteArray {
        val h = s.removePrefix("0x").removePrefix("0X").padStart(32, '0')
        return ByteArray(16) { h.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }

    private fun ivDaSequencia(seq: Long) = ByteArray(16).also {
        for (i in 0 until 8) it[15 - i] = (seq ushr (8 * i)).toByte()
    }

    private fun decifrar(dados: ByteArray, chave: ByteArray, iv: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/CBC/PKCS5Padding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(chave, "AES"), IvParameterSpec(iv))
        return c.doFinal(dados)
    }

    private fun getComRetentativa(url: String, t: Tarefa): ByteArray {
        var erro: IOException? = null
        repeat(4) { tentativa ->
            try { return get(url, t) } catch (e: IOException) {
                erro = e
                Thread.sleep(1000L * (tentativa + 1))
            }
        }
        throw erro ?: IOException("falha de rede")
    }

    private fun get(url: String, t: Tarefa): ByteArray {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 20_000
            c.readTimeout = 30_000
            c.instanceFollowRedirects = true
            if (t.ua.isNotEmpty()) c.setRequestProperty("User-Agent", t.ua)
            if (t.referer.isNotEmpty()) {
                c.setRequestProperty("Referer", t.referer)
                runCatching { URL(t.referer).let { c.setRequestProperty("Origin", "${it.protocol}://${it.host}") } }
            }
            CookieManager.getInstance().getCookie(url)?.let { c.setRequestProperty("Cookie", it) }
            val code = c.responseCode
            if (code !in 200..299) throw IOException("servidor respondeu $code")
            return c.inputStream.use { it.readBytes() }
        } finally {
            c.disconnect()
        }
    }

    // ---------------------------------------------------------------- conversão

    private fun ehFmp4(f: File): Boolean = f.inputStream().use {
        val b = ByteArray(8)
        it.read(b) == 8 && String(b, 4, 4, Charsets.ISO_8859_1) in setOf("ftyp", "styp", "moof")
    }

    /** Junta as faixas (vídeo e, se houver, áudio separado) num .mp4 sem recodificar. */
    private fun remux(entradas: List<File>, saida: File) {
        val muxer = MediaMuxer(saida.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val exs = entradas.map { f -> MediaExtractor().apply { setDataSource(f.path) } }
        try {
            val destino = HashMap<Pair<Int, Int>, Int>() // (extrator, faixa) -> faixa no mp4
            var temVideo = false
            var temAudio = false
            exs.forEachIndexed { e, ex ->
                for (i in 0 until ex.trackCount) {
                    val fmt = ex.getTrackFormat(i)
                    val mime = fmt.getString(android.media.MediaFormat.KEY_MIME) ?: continue
                    val ok = (mime.startsWith("video/") && !temVideo).also { if (it) temVideo = true } ||
                        (mime.startsWith("audio/") && !temAudio).also { if (it) temAudio = true }
                    if (!ok) continue
                    ex.selectTrack(i)
                    destino[e to i] = muxer.addTrack(fmt)
                }
            }
            if (!temVideo) throw IOException("sem faixa de vídeo")
            val base = exs.filter { it.sampleTime >= 0 }.minOfOrNull { it.sampleTime } ?: 0L
            muxer.start()
            val buf = ByteBuffer.allocate(8 * 1024 * 1024)
            val info = MediaCodec.BufferInfo()
            exs.forEachIndexed { e, ex ->
                while (true) {
                    val tr = ex.sampleTrackIndex
                    if (tr < 0) break
                    val m = destino[e to tr]
                    val n = ex.readSampleData(buf, 0)
                    if (n < 0) break
                    if (m != null) {
                        info.set(0, n, (ex.sampleTime - base).coerceAtLeast(0),
                            if (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0)
                                MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                        muxer.writeSampleData(m, buf, info)
                    }
                    ex.advance()
                }
            }
            muxer.stop()
        } finally {
            runCatching { muxer.release() }
            exs.forEach { runCatching { it.release() } }
        }
    }

    private fun salvarNaGaleria(arq: File, nome: String, mime: String): Uri? {
        if (Build.VERSION.SDK_INT >= 29) {
            val cv = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, nome)
                put(MediaStore.Video.Media.MIME_TYPE, mime)
                put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/Meu Player")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val uri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, cv)
                ?: throw IOException("não consegui salvar na galeria")
            contentResolver.openOutputStream(uri)!!.use { out -> arq.inputStream().use { it.copyTo(out) } }
            cv.clear()
            cv.put(MediaStore.Video.Media.IS_PENDING, 0)
            contentResolver.update(uri, cv, null, null)
            return uri
        }
        val dir = File(getExternalFilesDir(Environment.DIRECTORY_MOVIES), "Meu Player").apply { mkdirs() }
        arq.copyTo(File(dir, nome), overwrite = true)
        return null
    }

    // ---------------------------------------------------------------- notificações

    private fun notifProgresso(titulo: String, atual: Int, max: Int): Notification =
        NotificationCompat.Builder(this, CANAL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(titulo)
            .setContentText(
                when {
                    atual < 0 -> "Finalizando o arquivo…"
                    max > 0 -> "Baixando… $atual%"
                    else -> "Preparando download…"
                }
            )
            .setProgress(max.coerceAtLeast(0), atual.coerceAtLeast(0), atual < 0 || max == 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()

    private fun notifFim(titulo: String, texto: String, uri: Uri?) {
        val b = NotificationCompat.Builder(this, CANAL)
            .setSmallIcon(if (uri != null) android.R.drawable.stat_sys_download_done else android.R.drawable.stat_notify_error)
            .setContentTitle(titulo)
            .setContentText(texto)
            .setStyle(NotificationCompat.BigTextStyle().bigText(texto))
            .setAutoCancel(true)
        if (uri != null) {
            val abrir = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "video/*")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            b.setContentIntent(
                PendingIntent.getActivity(this, uri.hashCode(), abrir,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            )
        }
        nm.notify((System.currentTimeMillis() % 100000).toInt() + 10, b.build())
    }
}
