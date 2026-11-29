package com.meuapp.player

import android.webkit.CookieManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/** Erro com mensagem já pronta para o usuário. */
class Aviso(msg: String) : IOException(msg)

/**
 * Acesso às listas HLS do site, usando os mesmos cookies e cabeçalhos da página.
 * [p] é o "pedido" montado pela MainActivity.
 */
class HlsCliente(val p: JSONObject, private val anota: (String) -> Unit) {

    class Pl(val pedido: String, val url: String, val txt: String) {
        val master get() = txt.contains("#EXT-X-STREAM-INF")
    }

    class Variante(
        val url: String, val banda: Long, val largura: Int, val altura: Int,
        val audio: String?, val duracao: Double
    ) {
        fun rotulo(): String = when {
            altura > 0 -> "${altura}p"
            banda > 0 -> "${banda / 1000} kbps"
            else -> "Qualidade única"
        }

        fun tamanhoEstimado(): Long = if (banda > 0 && duracao > 0) (banda * duracao / 8).toLong() else 0
    }

    val ua: String = p.optString("ua")
    val referer: String = p.optString("referer")

    fun lista(chave: String): List<String> {
        val a = p.optJSONArray(chave) ?: JSONArray()
        return (0 until a.length()).map { a.getString(it) }
    }

    // ------------------------------------------------------------ rede

    private val ignorar = setOf("range", "host", "connection", "accept-encoding", "content-length", "cookie", "if-range")

    fun abrir(url: String): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 20_000
        c.readTimeout = 30_000
        c.instanceFollowRedirects = true
        if (ua.isNotEmpty()) c.setRequestProperty("User-Agent", ua)
        if (referer.isNotEmpty()) {
            c.setRequestProperty("Referer", referer)
            runCatching { URL(referer).let { c.setRequestProperty("Origin", "${it.protocol}://${it.host}") } }
        }
        p.optJSONObject("cabecalhos")?.optJSONObject(URL(url).host)?.let { h ->
            h.keys().forEach { k -> if (k.lowercase() !in ignorar) c.setRequestProperty(k, h.optString(k)) }
        }
        CookieManager.getInstance().getCookie(url)?.let { c.setRequestProperty("Cookie", it) }
        return c
    }

    private fun erroHttp(url: String, code: Int): IOException {
        anota("GET ${curto(url)} → HTTP $code")
        return if (code == 401 || code == 403) Aviso("O servidor recusou o acesso ao vídeo (HTTP $code).")
        else IOException("servidor respondeu $code")
    }

    fun get(url: String, anotar: Boolean = true): ByteArray {
        val c = abrir(url)
        try {
            val code = c.responseCode
            if (code !in 200..299) throw erroHttp(url, code)
            val b = c.inputStream.use { it.readBytes() }
            if (anotar) anota("GET ${curto(url)} → $code (${b.size / 1024} KB)")
            return b
        } finally {
            c.disconnect()
        }
    }

    /** Lê uma playlist guardando o endereço FINAL (depois de redirecionamentos). */
    fun lerPlaylist(url: String): Pl {
        val c = abrir(url)
        try {
            val code = c.responseCode
            if (code !in 200..299) throw erroHttp(url, code)
            val txt = c.inputStream.use { String(it.readBytes()) }
            val final = c.url.toString()
            anota("GET ${curto(url)} → $code" + if (final != url) " ⇒ ${curto(final)}" else "")
            if (!txt.contains("#EXTM3U")) throw IOException("não é playlist")
            return Pl(url, final, txt)
        } finally {
            c.disconnect()
        }
    }

    // ------------------------------------------------------------ análise

    fun curto(u: String) = if (u.length > 140) u.take(140) + "…" else u

    fun resolver(base: String, rel: String) = URL(URL(base), rel).toString()

    fun atributos(linha: String): Map<String, String> {
        val m = HashMap<String, String>()
        Regex("([A-Z0-9-]+)=(\"[^\"]*\"|[^,]*)").findAll(linha.substringAfter(':')).forEach {
            m[it.groupValues[1]] = it.groupValues[2].trim('"')
        }
        return m
    }

    private fun caminho(u: String): String? = runCatching { URL(u).let { it.host + it.path } }.getOrNull()
    private fun pasta(u: String): String? = caminho(u)?.substringBeforeLast('/')

    private fun segmentos(pl: Pl): List<String> = pl.txt.lines().map { it.trim() }
        .filter { it.isNotEmpty() && !it.startsWith("#") }
        .mapNotNull { runCatching { resolver(pl.url, it) }.getOrNull() }

    private fun duracao(pl: Pl): Double = pl.txt.lines().map { it.trim() }
        .filter { it.startsWith("#EXTINF:") }
        .sumOf { it.substringAfter(':').substringBefore(',').trim().toDoubleOrNull() ?: 0.0 }

    /** (endereço da variante, atributos) de uma master. */
    private fun variantesBrutas(m: Pl): List<Pair<String, Map<String, String>>> {
        val linhas = m.txt.lines().map { it.trim() }
        val r = mutableListOf<Pair<String, Map<String, String>>>()
        linhas.forEachIndexed { i, l ->
            if (l.startsWith("#EXT-X-STREAM-INF")) {
                linhas.drop(i + 1).firstOrNull { it.isNotEmpty() && !it.startsWith("#") }
                    ?.let { r += resolver(m.url, it) to atributos(l) }
            }
        }
        return r
    }

    private fun audiosDe(m: Pl): Map<String, String> {
        val audios = HashMap<String, String>()
        m.txt.lines().map { it.trim() }.filter { it.startsWith("#EXT-X-MEDIA:") }.forEach {
            val a = atributos(it)
            val uri = a["URI"]
            if (a["TYPE"] == "AUDIO" && uri != null) {
                val g = a["GROUP-ID"] ?: ""
                if (!audios.containsKey(g) || a["DEFAULT"] == "YES") audios[g] = resolver(m.url, uri)
            }
        }
        return audios
    }

    /**
     * Descobre a aula que está tocando (a página carrega listas de várias aulas)
     * comparando os segmentos de cada lista com os pedaços de vídeo que a
     * WebView baixou por último, e devolve as qualidades dela, da melhor para a pior.
     */
    fun analisar(): List<Variante> {
        val src = p.optString("src")
        val candidatas = (if (src.substringBefore('?').lowercase().endsWith(".m3u8")) listOf(src) else emptyList()) +
            lista("m3u8")
        val ordem = HashMap<String, Int>()
        lista("recentes").forEachIndexed { i, c -> ordem.putIfAbsent(c, i) }

        val lidas = LinkedHashMap<String, Pl>()
        var ultimoAviso: Aviso? = null
        fun ler(u: String) {
            if (lidas.containsKey(u)) return
            try { lidas[u] = lerPlaylist(u) } catch (e: Aviso) { ultimoAviso = e } catch (_: IOException) {}
        }
        candidatas.distinct().take(15).forEach { ler(it) }
        lidas.values.filter { it.master }.toList().forEach { m ->
            variantesBrutas(m).take(8).forEach { ler(it.first) }
            audiosDe(m).values.take(4).forEach { ler(it) }
        }
        if (lidas.isEmpty()) throw (ultimoAviso ?: Aviso("Não consegui ler a lista do vídeo (playlist)."))

        val masters = lidas.values.filter { it.master }.distinctBy { it.url }
        val medias = lidas.values.filter { !it.master }.distinctBy { it.url }

        fun recencia(pl: Pl) = segmentos(pl).mapNotNull { caminho(it)?.let { c -> ordem[c] } }.minOrNull() ?: Int.MAX_VALUE
        fun pertence(m: Pl, media: Pl): Boolean {
            val alvos = variantesBrutas(m).map { it.first } + audiosDe(m).values
            return alvos.any { v -> v == media.pedido || lidas[v]?.url == media.url || caminho(v) == caminho(media.url) }
        }

        val tocando = medias.filter { recencia(it) != Int.MAX_VALUE }.minByOrNull { recencia(it) }
        val master = if (tocando != null) {
            anota("Vídeo tocando: ${curto(tocando.url)}")
            masters.firstOrNull { pertence(it, tocando) }
                ?: masters.firstOrNull { pasta(it.url) != null && pasta(it.url) == pasta(tocando.url) }
        } else {
            anota("Aviso: não deu para confirmar qual vídeo está tocando; usando a lista mais recente")
            masters.firstOrNull()
        }

        if (master == null) {
            val unica = tocando ?: medias.first()
            anota("Sem lista de qualidades; usando ${curto(unica.url)}")
            // Áudio separado tocando junto (outra lista recente da mesma pasta).
            val audio = medias.filter { it.url != unica.url && recencia(it) != Int.MAX_VALUE && pasta(it.url) == pasta(unica.url) }
                .minByOrNull { recencia(it) }?.url
            return listOf(Variante(unica.url, 0, 0, 0, audio, duracao(unica)))
        }

        val audios = audiosDe(master)
        val lidasDoMaster = variantesBrutas(master).mapNotNull { lidas[it.first] }
        val dur = lidasDoMaster.maxOfOrNull { duracao(it) } ?: 0.0
        val vs = variantesBrutas(master).map { (u, a) ->
            val res = a["RESOLUTION"]?.split('x')
            Variante(
                url = u,
                banda = (a["AVERAGE-BANDWIDTH"] ?: a["BANDWIDTH"])?.toLongOrNull() ?: 0L,
                largura = res?.getOrNull(0)?.toIntOrNull() ?: 0,
                altura = res?.getOrNull(1)?.toIntOrNull() ?: 0,
                audio = a["AUDIO"]?.let { audios[it] },
                duracao = dur
            )
        }.distinctBy { it.url }.sortedWith(compareByDescending<Variante> { it.altura }.thenByDescending { it.banda })
        if (vs.isEmpty()) throw Aviso("A lista do vídeo não tem nenhuma qualidade.")
        anota("Qualidades: " + vs.joinToString { it.rotulo() + if (it.audio != null) " (+áudio)" else "" })
        return vs
    }

    companion object {
        fun tamanhoTexto(b: Long): String = when {
            b <= 0 -> ""
            b >= 1L shl 30 -> String.format(Locale("pt", "BR"), "%.1f GB", b / 1073741824.0)
            else -> "${b / 1048576} MB"
        }
    }
}
