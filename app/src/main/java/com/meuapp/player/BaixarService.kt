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

/**
 * Baixa videoaulas e salva como .mp4 na galeria (Filmes/Meu Player).
 * Aceita arquivo direto (.mp4) ou HLS (.m3u8) sem criptografia ou com AES-128.
 * Tudo fica registrado em [Downloads], inclusive o motivo detalhado de falhas.
 *
 * O "pedido" é um JSON: { titulo, src, ua, referer, m3u8:[...], mpd:[...],
 * cabecalhos:{ host:{ nome:valor } } } — m3u8/mpd do mais recente ao mais antigo.
 */
class BaixarService : Service() {

    companion object {
        private const val CANAL = "downloads"
        private const val ID_PROGRESSO = 1
        private val cancelados: MutableSet<String> = ConcurrentHashMap.newKeySet()

        fun iniciar(ctx: Context, pedido: JSONObject, idExistente: String? = null): String {
            val id = idExistente ?: UUID.randomUUID().toString()
            Downloads.salvar(ctx, Downloads.Item(
                id = id,
                titulo = pedido.optString("titulo", "videoaula"),
                pedido = pedido.toString(),
                criado = Downloads.obter(ctx, id)?.criado ?: System.currentTimeMillis()
            ))
            val i = Intent(ctx, BaixarService::class.java).putExtra("id", id)
            ContextCompat.startForegroundService(ctx, i)
            return id
        }

        fun cancelar(id: String) { cancelados += id }

        fun nomeSeguro(s: String): String =
            s.replace(Regex("[\\\\/:*?\"<>|\\n\\r\\t]"), " ")
                .replace(Regex("\\s+"), " ").trim().take(90).ifEmpty { "videoaula" }
    }

    /** Erro com mensagem já pronta para o usuário. */
    private class Aviso(msg: String) : IOException(msg)
    private class Cancelado : IOException("cancelado")

    private class Tarefa(val id: String, val titulo: String, val p: JSONObject, val log: StringBuilder) {
        val ua: String = p.optString("ua")
        val referer: String = p.optString("referer")
        fun anota(s: String) { log.append(s).append('\n') }
    }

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
        val id = intent?.getStringExtra("id")
        val item = id?.let { Downloads.obter(this, it) }
        ServiceCompat.startForeground(
            this, ID_PROGRESSO, notifProgresso(item?.titulo ?: "Download", 0, 0),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        )
        val pedido = item?.pedido?.let { runCatching { JSONObject(it) }.getOrNull() }
        if (item == null || pedido == null) {
            if (pendentes.get() == 0) encerrar()
            return START_NOT_STICKY
        }
        cancelados.remove(item.id)
        pendentes.incrementAndGet()
        executor.execute { executar(Tarefa(item.id, item.titulo, pedido, StringBuilder())) }
        return START_NOT_STICKY
    }

    private fun executar(t: Tarefa) {
        try {
            t.anota("Meu Player ${versaoApp(this)} · Android ${Build.VERSION.RELEASE} · ${Build.MODEL}")
            val (uri, tamanho) = baixar(t)
            Downloads.alterar(this, t.id) {
                it.status = Downloads.CONCLUIDO; it.progresso = 100
                it.uri = uri.toString(); it.tamanho = tamanho
                it.erro = null; it.detalhes = t.log.toString()
            }
            notifFim(t, "Download concluído — toque para assistir", true)
        } catch (e: Cancelado) {
            Downloads.remover(this, t.id)
        } catch (e: Throwable) {
            t.anota("ERRO: ${e.javaClass.simpleName}: ${e.message}")
            e.stackTrace.take(4).forEach { t.anota("  em $it") }
            val msg = if (e is Aviso) (e.message ?: "falha") else "Erro inesperado (${e.message ?: e.javaClass.simpleName})"
            Downloads.alterar(this, t.id) {
                it.status = Downloads.FALHOU; it.erro = msg; it.detalhes = t.log.toString()
            }
            notifFim(t, "Falhou: $msg", false)
        } finally {
            cancelados.remove(t.id)
            if (pendentes.decrementAndGet() == 0) encerrar()
        }
    }

    private fun encerrar() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        executor.shutdownNow()
        super.onDestroy()
    }

    // ---------------------------------------------------------------- escolha

    private fun lista(t: Tarefa, chave: String): List<String> {
        val a = t.p.optJSONArray(chave) ?: JSONArray()
        return (0 until a.length()).map { a.getString(it) }
    }

    private fun curto(u: String) = if (u.length > 140) u.take(140) + "…" else u

    private fun baixar(t: Tarefa): Pair<Uri, Long> {
        val src = t.p.optString("src")
        val m3u8 = lista(t, "m3u8")
        val mpd = lista(t, "mpd")
        t.anota("Fonte do <video>: " + if (src.isEmpty()) "(vazia)" else curto(src))
        t.anota("Playlists HLS vistas: ${m3u8.size} · DASH vistas: ${mpd.size}")
        val hosts = t.p.optJSONObject("cabecalhos")?.keys()?.asSequence()?.joinToString()
        t.anota("Cabeçalhos capturados de: " + (hosts?.ifEmpty { null } ?: "nenhum"))

        val tmp = File(cacheDir, "dl_" + t.id).apply { deleteRecursively(); mkdirs() }
        try {
            val semQuery = src.substringBefore('?').lowercase()
            return when {
                src.startsWith("http") && semQuery.endsWith(".m3u8") -> hls(t, listOf(src) + m3u8, tmp)
                src.startsWith("http") && !semQuery.endsWith(".mpd") -> direto(t, src, tmp)
                m3u8.isNotEmpty() -> hls(t, m3u8, tmp)
                mpd.isNotEmpty() -> throw Aviso("Este vídeo usa o formato DASH, que o app ainda não baixa.")
                else -> throw Aviso("Não achei o endereço do vídeo. Dê play, deixe tocar uns segundos e tente de novo.")
            }
        } finally {
            tmp.deleteRecursively()
        }
    }

    // ---------------------------------------------------------------- rede

    private val ignorar = setOf("range", "host", "connection", "accept-encoding", "content-length", "cookie", "if-range")

    private fun abrir(url: String, t: Tarefa): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 20_000
        c.readTimeout = 30_000
        c.instanceFollowRedirects = true
        if (t.ua.isNotEmpty()) c.setRequestProperty("User-Agent", t.ua)
        if (t.referer.isNotEmpty()) {
            c.setRequestProperty("Referer", t.referer)
            runCatching { URL(t.referer).let { c.setRequestProperty("Origin", "${it.protocol}://${it.host}") } }
        }
        // Mesmos cabeçalhos que o site usou para esse servidor (ex.: Authorization).
        t.p.optJSONObject("cabecalhos")?.optJSONObject(URL(url).host)?.let { h ->
            h.keys().forEach { k -> if (k.lowercase() !in ignorar) c.setRequestProperty(k, h.optString(k)) }
        }
        CookieManager.getInstance().getCookie(url)?.let { c.setRequestProperty("Cookie", it) }
        return c
    }

    private fun get(url: String, t: Tarefa, anotar: Boolean = true): ByteArray {
        val c = abrir(url, t)
        try {
            val code = c.responseCode
            if (code !in 200..299) {
                t.anota("GET ${curto(url)} → HTTP $code")
                throw if (code == 401 || code == 403)
                    Aviso("O servidor recusou o acesso ao vídeo (HTTP $code).")
                else IOException("servidor respondeu $code")
            }
            val b = c.inputStream.use { it.readBytes() }
            if (anotar) t.anota("GET ${curto(url)} → $code (${b.size / 1024} KB)")
            return b
        } finally {
            c.disconnect()
        }
    }

    /** Playlist lida, com o endereço FINAL (depois de redirecionamentos). */
    private class Pl(val pedido: String, val url: String, val txt: String) {
        val master get() = txt.contains("#EXT-X-STREAM-INF")
    }

    private fun lerPlaylist(url: String, t: Tarefa): Pl {
        val c = abrir(url, t)
        try {
            val code = c.responseCode
            if (code !in 200..299) {
                t.anota("GET ${curto(url)} → HTTP $code")
                throw if (code == 401 || code == 403)
                    Aviso("O servidor recusou o acesso ao vídeo (HTTP $code).")
                else IOException("servidor respondeu $code")
            }
            val txt = c.inputStream.use { String(it.readBytes()) }
            val final = c.url.toString()
            t.anota("GET ${curto(url)} → $code" + if (final != url) " ⇒ ${curto(final)}" else "")
            if (!txt.contains("#EXTM3U")) throw IOException("não é playlist")
            return Pl(url, final, txt)
        } finally {
            c.disconnect()
        }
    }

    private fun getComRetentativa(url: String, t: Tarefa): ByteArray {
        var erro: IOException? = null
        repeat(4) { n ->
            if (t.id in cancelados) throw Cancelado()
            try {
                return get(url, t, anotar = false)
            } catch (e: Aviso) {
                throw e
            } catch (e: IOException) {
                erro = e
                Thread.sleep(1000L * (n + 1))
            }
        }
        t.anota("Segmento falhou 4x: ${curto(url)}")
        throw erro ?: IOException("falha de rede")
    }

    // ---------------------------------------------------------------- arquivo direto

    private fun direto(t: Tarefa, url: String, tmp: File): Pair<Uri, Long> {
        t.anota("Modo: arquivo direto")
        val dest = File(tmp, "video")
        val c = abrir(url, t)
        try {
            val code = c.responseCode
            t.anota("GET ${curto(url)} → HTTP $code · ${c.contentType} · ${c.contentLengthLong / 1048576} MB")
            if (code == 401 || code == 403) throw Aviso("O servidor recusou o acesso ao vídeo (HTTP $code).")
            if (code !in 200..299) throw Aviso("O servidor respondeu com erro (HTTP $code).")
            val total = c.contentLengthLong
            var lidos = 0L
            var ultima = 0L
            c.inputStream.use { inp ->
                FileOutputStream(dest).use { out ->
                    val buf = ByteArray(256 * 1024)
                    while (true) {
                        if (t.id in cancelados) throw Cancelado()
                        val n = inp.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        lidos += n
                        val agora = System.currentTimeMillis()
                        if (agora - ultima > 1000) {
                            ultima = agora
                            progresso(t, if (total > 0) (lidos * 100 / total).toInt() else 0)
                        }
                    }
                }
            }
            if (total > 0 && lidos < total) throw Aviso("A conexão caiu no meio do download.")
        } finally {
            c.disconnect()
        }
        return salvarNaGaleria(dest, nomeSeguro(t.titulo) + ".mp4", "video/mp4")
    }

    // ---------------------------------------------------------------- HLS

    private fun hls(t: Tarefa, candidatas: List<String>, tmp: File): Pair<Uri, Long> {
        t.anota("Modo: HLS")
        val (videoPl, audioPl) = escolherVideo(t, candidatas)

        val partes = mutableListOf<File>()
        val v = File(tmp, "video")
        baixarMidia(videoPl, v, t, if (audioPl != null) 0 to 85 else 0 to 100)
        partes += v
        if (audioPl != null) {
            val a = File(tmp, "audio")
            baixarMidia(audioPl, a, t, 85 to 100)
            partes += a
        }
        progresso(t, -1)
        val mp4 = File(tmp, "final.mp4")
        return try {
            remux(partes, mp4)
            t.anota("Convertido para MP4 (${mp4.length() / 1048576} MB)")
            salvarNaGaleria(mp4, nomeSeguro(t.titulo) + ".mp4", "video/mp4")
        } catch (e: Exception) {
            t.anota("Conversão para MP4 falhou (${e.message}); salvando arquivo original")
            val bruto = partes.first()
            val fmp4 = ehFmp4(bruto)
            salvarNaGaleria(bruto, nomeSeguro(t.titulo) + if (fmp4) ".mp4" else ".ts",
                if (fmp4) "video/mp4" else "video/mp2t")
        }
    }

    private fun caminho(u: String): String? = runCatching { URL(u).let { it.host + it.path } }.getOrNull()

    private fun segmentos(pl: Pl): List<String> = pl.txt.lines().map { it.trim() }
        .filter { it.isNotEmpty() && !it.startsWith("#") }
        .mapNotNull { runCatching { resolver(pl.url, it) }.getOrNull() }

    private fun variantes(pl: Pl): List<String> {
        val linhas = pl.txt.lines().map { it.trim() }
        val r = mutableListOf<String>()
        linhas.forEachIndexed { i, l ->
            if (l.startsWith("#EXT-X-STREAM-INF")) {
                linhas.drop(i + 1).firstOrNull { it.isNotEmpty() && !it.startsWith("#") }
                    ?.let { r += resolver(pl.url, it) }
            }
        }
        return r
    }

    /**
     * Descobre qual vídeo está tocando: a página costuma carregar listas de
     * várias aulas, então compara os segmentos de cada lista com os pedaços
     * de vídeo que a WebView baixou por último.
     * Retorna (playlist de vídeo na melhor qualidade, playlist de áudio separado ou null).
     */
    private fun escolherVideo(t: Tarefa, candidatas: List<String>): Pair<String, String?> {
        val recentes = lista(t, "recentes") // mais recente primeiro
        val ordem = HashMap<String, Int>()
        recentes.forEachIndexed { i, p -> ordem.putIfAbsent(p, i) }

        val lidas = LinkedHashMap<String, Pl>() // por endereço pedido
        var ultimoAviso: Aviso? = null
        fun ler(u: String) {
            if (lidas.containsKey(u)) return
            try { lidas[u] = lerPlaylist(u, t) } catch (e: Aviso) { ultimoAviso = e } catch (_: IOException) {}
        }
        candidatas.distinct().take(15).forEach { ler(it) }
        lidas.values.filter { it.master }.toList().forEach { m -> variantes(m).take(8).forEach { ler(it) } }
        if (lidas.isEmpty()) throw (ultimoAviso ?: Aviso("Não consegui ler a lista do vídeo (playlist)."))

        val masters = lidas.values.filter { it.master }
        val medias = lidas.values.filter { !it.master }.distinctBy { it.url }

        fun recencia(pl: Pl) = segmentos(pl).mapNotNull { caminho(it)?.let { c -> ordem[c] } }.minOrNull() ?: Int.MAX_VALUE
        fun ehVarianteDe(m: Pl, media: Pl) = variantes(m).any { v ->
            v == media.pedido || lidas[v]?.url == media.url || caminho(v) == caminho(media.url)
        }

        val tocando = medias.minByOrNull { recencia(it) }?.takeIf { recencia(it) != Int.MAX_VALUE }
        val master: Pl? = if (tocando != null) {
            t.anota("Vídeo tocando: ${curto(tocando.url)}")
            masters.firstOrNull { ehVarianteDe(it, tocando) }
        } else {
            t.anota("Aviso: não deu para confirmar qual vídeo está tocando; usando a lista mais recente")
            masters.firstOrNull()
        }

        if (master != null) {
            val (v, a) = melhorVariante(master.url, master.txt)
            t.anota("Qualidade escolhida: ${curto(v)}" + (if (a != null) " + áudio separado" else ""))
            return v to a
        }
        val unica = tocando ?: medias.firstOrNull() ?: throw Aviso("Não consegui ler a lista do vídeo (playlist).")
        t.anota("Sem lista de qualidades; usando ${curto(unica.url)}")
        return unica.url to null
    }

    private fun atributos(linha: String): Map<String, String> {
        val m = HashMap<String, String>()
        Regex("([A-Z0-9-]+)=(\"[^\"]*\"|[^,]*)").findAll(linha.substringAfter(':')).forEach {
            m[it.groupValues[1]] = it.groupValues[2].trim('"')
        }
        return m
    }

    private fun resolver(base: String, rel: String) = URL(URL(base), rel).toString()

    private fun melhorVariante(base: String, txt: String): Pair<String, String?> {
        val linhas = txt.lines().map { it.trim() }
        val audios = HashMap<String, String>()
        linhas.filter { it.startsWith("#EXT-X-MEDIA:") }.forEach {
            val a = atributos(it)
            val uri = a["URI"]
            if (a["TYPE"] == "AUDIO" && uri != null) {
                val g = a["GROUP-ID"] ?: ""
                if (!audios.containsKey(g) || a["DEFAULT"] == "YES") audios[g] = resolver(base, uri)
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
        return (melhor ?: throw Aviso("A lista do vídeo não tem nenhuma qualidade.")) to melhorAudio
    }

    private class Seg(val url: String, val chave: ByteArray?, val iv: ByteArray?, val seq: Long)

    private fun baixarMidia(urlPl: String, destino: File, t: Tarefa, faixa: Pair<Int, Int>) {
        val pl = try { lerPlaylist(urlPl, t) } catch (e: Aviso) { throw e } catch (e: IOException) {
            throw Aviso("A lista do vídeo veio em formato inválido.")
        }
        val txt = pl.txt
        val base = pl.url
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
                l.startsWith("#EXT-X-KEY:") -> {
                    val a = atributos(l)
                    t.anota("Criptografia: ${a["METHOD"]} ${a["KEYFORMAT"] ?: ""}")
                    when (a["METHOD"]) {
                        null, "NONE" -> { chave = null; iv = null }
                        "AES-128" -> {
                            val u = resolver(base, a["URI"] ?: throw Aviso("Chave do vídeo sem endereço."))
                            chave = chaves.getOrPut(u) { get(u, t) }
                            iv = a["IV"]?.let { hex(it) }
                        }
                        else -> throw Aviso("Este vídeo é protegido contra download (${a["METHOD"]}).")
                    }
                }
                l.startsWith("#EXT-X-MAP:") -> mapa = atributos(l)["URI"]?.let { resolver(base, it) }
                l.startsWith("#EXT-X-BYTERANGE") -> throw Aviso("Formato de vídeo ainda não suportado (BYTERANGE).")
                l.isNotEmpty() && !l.startsWith("#") -> {
                    segs += Seg(resolver(base, l), chave, iv, seq)
                    seq++
                }
            }
        }
        if (segs.isEmpty()) throw Aviso("A lista do vídeo está vazia.")
        t.anota("Segmentos: ${segs.size} · primeiro: ${curto(segs.first().url)}")

        var ultima = 0L
        FileOutputStream(destino).use { out ->
            mapa?.let { out.write(get(it, t)) }
            segs.forEachIndexed { i, s ->
                if (t.id in cancelados) throw Cancelado()
                var b = getComRetentativa(s.url, t)
                val k = s.chave
                if (k != null) b = decifrar(b, k, s.iv ?: ivDaSequencia(s.seq))
                out.write(b)
                val agora = System.currentTimeMillis()
                if (agora - ultima > 1000 || i == segs.size - 1) {
                    ultima = agora
                    progresso(t, faixa.first + (faixa.second - faixa.first) * (i + 1) / segs.size)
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

    // ---------------------------------------------------------------- conversão / gravação

    private fun ehFmp4(f: File): Boolean = f.inputStream().use {
        val b = ByteArray(8)
        it.read(b) == 8 && String(b, 4, 4, Charsets.ISO_8859_1) in setOf("ftyp", "styp", "moof")
    }

    /** Junta as faixas (vídeo e, se houver, áudio separado) num .mp4 sem recodificar. */
    private fun remux(entradas: List<File>, saida: File) {
        val muxer = MediaMuxer(saida.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val exs = entradas.map { f -> MediaExtractor().apply { setDataSource(f.path) } }
        try {
            val destino = HashMap<Pair<Int, Int>, Int>()
            var temVideo = false
            var temAudio = false
            exs.forEachIndexed { e, ex ->
                for (i in 0 until ex.trackCount) {
                    val fmt = ex.getTrackFormat(i)
                    val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                    val usar = when {
                        mime.startsWith("video/") && !temVideo -> { temVideo = true; true }
                        mime.startsWith("audio/") && !temAudio -> { temAudio = true; true }
                        else -> false
                    }
                    if (!usar) continue
                    ex.selectTrack(i)
                    destino[e to i] = muxer.addTrack(fmt)
                }
            }
            if (!temVideo) throw IOException("sem faixa de vídeo")
            val base = exs.map { it.sampleTime }.filter { it >= 0 }.minOrNull() ?: 0L
            muxer.start()
            val buf = ByteBuffer.allocate(8 * 1024 * 1024)
            val info = MediaCodec.BufferInfo()
            exs.forEachIndexed { e, ex ->
                while (true) {
                    val tr = ex.sampleTrackIndex
                    if (tr < 0) break
                    val n = ex.readSampleData(buf, 0)
                    if (n < 0) break
                    val m = destino[e to tr]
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

    private fun salvarNaGaleria(arq: File, nome: String, mime: String): Pair<Uri, Long> {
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
            val out = contentResolver.openOutputStream(uri) ?: throw Aviso("Não consegui gravar o vídeo na galeria.")
            out.use { o -> arq.inputStream().use { it.copyTo(o) } }
            cv.clear()
            cv.put(MediaStore.Video.Media.IS_PENDING, 0)
            contentResolver.update(uri, cv, null, null)
            return uri to tamanho
        }
        val dir = File(getExternalFilesDir(Environment.DIRECTORY_MOVIES), "Meu Player").apply { mkdirs() }
        val f = File(dir, nome)
        arq.copyTo(f, overwrite = true)
        return Uri.fromFile(f) to tamanho
    }

    // ---------------------------------------------------------------- progresso / notificações

    private fun progresso(t: Tarefa, pct: Int) {
        Downloads.alterar(this, t.id) { if (pct >= 0) it.progresso = pct }
        nm.notify(ID_PROGRESSO, notifProgresso(t.titulo, pct, 100))
    }

    private fun abrirTela(id: String?): PendingIntent {
        val i = if (id != null) Intent(this, OfflinePlayerActivity::class.java).putExtra("id", id)
        else Intent(this, DownloadsActivity::class.java)
        return PendingIntent.getActivity(
            this, id?.hashCode() ?: 0,
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    private fun notifProgresso(titulo: String, atual: Int, max: Int): Notification =
        NotificationCompat.Builder(this, CANAL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(titulo)
            .setContentText(
                when {
                    atual < 0 -> "Finalizando o arquivo…"
                    max > 0 && atual > 0 -> "Baixando… $atual%"
                    else -> "Preparando download…"
                }
            )
            .setProgress(100, atual.coerceAtLeast(0), atual <= 0)
            .setContentIntent(abrirTela(null))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()

    private fun notifFim(t: Tarefa, texto: String, ok: Boolean) {
        val n = NotificationCompat.Builder(this, CANAL)
            .setSmallIcon(if (ok) android.R.drawable.stat_sys_download_done else android.R.drawable.stat_notify_error)
            .setContentTitle(t.titulo)
            .setContentText(texto)
            .setStyle(NotificationCompat.BigTextStyle().bigText(texto))
            .setContentIntent(abrirTela(if (ok) t.id else null))
            .setAutoCancel(true)
            .build()
        nm.notify(t.id.hashCode(), n)
    }
}

fun versaoApp(ctx: Context): String = runCatching {
    ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName
}.getOrNull() ?: "?"
