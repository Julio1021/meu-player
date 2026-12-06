package com.meuapp.player

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.widget.ImageView
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

class YtVideo(val id: String, var titulo: String, var duracao: Int)

class YtPlaylist(val id: String, var nome: String, var videos: List<YtVideo>, var atualizada: Long = 0) {
    val duracaoTotal get() = videos.sumOf { it.duracao }
}

/**
 * Playlists do YouTube (públicas ou não listadas) adicionadas pelo link.
 * Guarda a lista e a ordem escolhida; o progresso de cada vídeo fica no
 * [Progresso] com o prefixo "yt:".
 */
object YouTube {
    private const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    fun chave(videoId: String) = "yt:$videoId"

    // ---------- armazenamento

    private fun arquivo(ctx: Context) = File(ctx.filesDir, "youtube.json")

    @Synchronized
    fun lista(ctx: Context): MutableList<YtPlaylist> = runCatching {
        val a = JSONArray(arquivo(ctx).readText())
        (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            val vs = o.optJSONArray("videos") ?: JSONArray()
            YtPlaylist(o.getString("id"), o.optString("nome"),
                (0 until vs.length()).map { j -> vs.getJSONObject(j).let { v -> YtVideo(v.getString("id"), v.optString("t"), v.optInt("d")) } },
                o.optLong("quando"))
        }.toMutableList()
    }.getOrDefault(mutableListOf())

    @Synchronized
    fun salvar(ctx: Context, l: List<YtPlaylist>) {
        val a = JSONArray()
        l.forEach { p ->
            a.put(JSONObject().put("id", p.id).put("nome", p.nome).put("quando", p.atualizada)
                .put("videos", JSONArray().apply { p.videos.forEach { v -> put(JSONObject().put("id", v.id).put("t", v.titulo).put("d", v.duracao)) } }))
        }
        val tmp = File(ctx.filesDir, "youtube.json.tmp")
        tmp.writeText(a.toString())
        tmp.renameTo(arquivo(ctx))
    }

    fun de(ctx: Context, id: String) = lista(ctx).firstOrNull { it.id == id }

    /** Atualiza uma playlist guardada (mantém nome e posição na lista). */
    fun atualizar(ctx: Context, p: YtPlaylist) {
        val l = lista(ctx)
        val i = l.indexOfFirst { it.id == p.id }
        if (i >= 0) l[i] = p else l += p
        salvar(ctx, l)
    }

    /** Duração descoberta ao tocar (quando a página não informou). */
    fun anotarDuracao(ctx: Context, listaId: String, videoId: String, seg: Int) {
        if (seg <= 0) return
        val l = lista(ctx)
        val p = l.firstOrNull { it.id == listaId } ?: return
        val v = p.videos.firstOrNull { it.id == videoId } ?: return
        if (v.duracao == seg) return
        v.duracao = seg
        salvar(ctx, l)
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("youtube", Context.MODE_PRIVATE)
    fun ultimoVideo(ctx: Context, listaId: String): String? = prefs(ctx).getString("ultimo_$listaId", null)
    fun marcarUltimo(ctx: Context, listaId: String, videoId: String) {
        prefs(ctx).edit().putString("ultimo_$listaId", videoId).putString("ultima_lista", listaId).apply()
    }

    // ---------- link

    /** Id da playlist a partir do link (ou do próprio id colado). */
    fun idDoLink(texto: String): String? {
        val t = texto.trim()
        Regex("[?&]list=([A-Za-z0-9_-]{10,})").find(t)?.let { return it.groupValues[1] }
        if (Regex("^(PL|UU|LL|FL|OL|RD)[A-Za-z0-9_-]{10,}$").matches(t)) return t
        return null
    }

    // ---------- leitura da playlist (sem chave de API)

    class Falha(msg: String) : Exception(msg)

    /** Lê nome e vídeos da playlist. Rede: chamar fora da thread principal. */
    fun buscar(listaId: String): YtPlaylist {
        val html = get("https://www.youtube.com/playlist?list=$listaId&hl=pt-BR&gl=BR")
        val dados = jsonApos(html, "ytInitialData")?.let { runCatching { JSONObject(it) }.getOrNull() }
        val nome = metaTitulo(html) ?: dados?.let { tituloDe(it) } ?: "Playlist do YouTube"
        val videos = LinkedHashMap<String, YtVideo>()
        var continuacao: String? = null
        if (dados != null) continuacao = colher(dados, videos)

        // mais de 100 vídeos: o resto vem em páginas
        val chave = Regex("\"INNERTUBE_API_KEY\":\"([^\"]+)\"").find(html)?.groupValues?.get(1)
        val versao = Regex("\"INNERTUBE_CLIENT_VERSION\":\"([^\"]+)\"").find(html)?.groupValues?.get(1)
            ?: Regex("\"clientVersion\":\"([^\"]+)\"").find(html)?.groupValues?.get(1) ?: "2.20250101.00.00"
        var paginas = 0
        while (continuacao != null && paginas < 30) {
            paginas++
            val corpo = JSONObject()
                .put("context", JSONObject().put("client", JSONObject().put("clientName", "WEB").put("clientVersion", versao).put("hl", "pt").put("gl", "BR")))
                .put("continuation", continuacao)
            val r = runCatching {
                JSONObject(post("https://www.youtube.com/youtubei/v1/browse?prettyPrint=false" + (chave?.let { "&key=$it" } ?: ""), corpo.toString(), versao))
            }.getOrNull() ?: break
            val antes = videos.size
            continuacao = colher(r, videos)
            if (videos.size == antes) break
        }

        // último recurso: o feed RSS (até 15 vídeos)
        if (videos.isEmpty()) runCatching { rss(listaId, videos) }
        if (videos.isEmpty()) throw Falha(if (logado()) "Não encontrei vídeos nessa playlist." else
            "Não encontrei vídeos nessa playlist. Se ela for privada, entre no YouTube pela aba Site e tente de novo.")
        return YtPlaylist(listaId, nome, videos.values.toList(), System.currentTimeMillis())
    }

    /** Junta os vídeos encontrados em [raiz]; devolve o token da próxima página, se houver. */
    private fun colher(raiz: Any, saida: LinkedHashMap<String, YtVideo>): String? {
        var token: String? = null
        andar(raiz) { o ->
            o.optJSONObject("playlistVideoRenderer")?.let { r ->
                val id = r.optString("videoId")
                val jogavel = !r.has("isPlayable") || r.optBoolean("isPlayable", true)
                if (id.isNotBlank() && jogavel && id !in saida) {
                    val dur = r.optString("lengthSeconds").toIntOrNull() ?: segundos(texto(r.opt("lengthText")))
                    saida[id] = YtVideo(id, texto(r.opt("title")).ifBlank { "Vídeo" }, dur)
                }
            }
            // formato novo das páginas ("lockup")
            o.optJSONObject("lockupViewModel")?.let { r ->
                val id = r.optString("contentId")
                if (r.optString("contentType").contains("VIDEO") && id.isNotBlank() && id !in saida) {
                    val t = r.optJSONObject("metadata")?.optJSONObject("lockupMetadataViewModel")?.optJSONObject("title")?.optString("content").orEmpty()
                    var d = 0
                    andar(r) { x -> x.optJSONObject("thumbnailBadgeViewModel")?.optString("text")?.let { s -> if (d == 0) d = segundos(s) } }
                    saida[id] = YtVideo(id, t.ifBlank { "Vídeo" }, d)
                }
            }
            o.optJSONObject("continuationItemRenderer")?.let { c ->
                andar(c) { x ->
                    x.optJSONObject("continuationCommand")?.optString("token")?.takeIf { it.isNotBlank() }?.let { token = it }
                }
            }
        }
        return token
    }

    private fun rss(listaId: String, saida: LinkedHashMap<String, YtVideo>) {
        val xml = get("https://www.youtube.com/feeds/videos.xml?playlist_id=$listaId")
        Regex("<entry>.*?<yt:videoId>([^<]+)</yt:videoId>.*?<title>([^<]*)</title>", RegexOption.DOT_MATCHES_ALL).findAll(xml).forEach { m ->
            val id = m.groupValues[1]
            if (id !in saida) saida[id] = YtVideo(id, html(m.groupValues[2]), 0)
        }
    }

    private fun tituloDe(d: JSONObject): String? {
        var t: String? = null
        andar(d) { o ->
            if (t == null) o.optJSONObject("playlistMetadataRenderer")?.optString("title")?.takeIf { it.isNotBlank() }?.let { t = it }
        }
        return t
    }

    private fun metaTitulo(html: String): String? =
        Regex("<meta property=\"og:title\" content=\"([^\"]+)\"").find(html)?.groupValues?.get(1)?.let { html(it) }?.takeIf { it.isNotBlank() }

    private fun html(s: String) = android.text.Html.fromHtml(s, android.text.Html.FROM_HTML_MODE_LEGACY).toString().trim()

    private fun texto(o: Any?): String = when (o) {
        is JSONObject -> o.optString("simpleText").ifBlank {
            o.optJSONArray("runs")?.let { r -> (0 until r.length()).joinToString("") { r.optJSONObject(it)?.optString("text").orEmpty() } }.orEmpty()
        }
        is String -> o
        else -> ""
    }

    /** "1:02:03" ou "12:34" em segundos. */
    private fun segundos(s: String): Int {
        val p = s.trim().split(":").mapNotNull { it.trim().toIntOrNull() }
        if (p.isEmpty() || p.size > 3 || !s.contains(":")) return 0
        return p.fold(0) { acc, n -> acc * 60 + n }
    }

    private fun andar(x: Any?, f: (JSONObject) -> Unit) {
        when (x) {
            is JSONObject -> { f(x); x.keys().forEach { k -> andar(x.opt(k), f) } }
            is JSONArray -> for (i in 0 until x.length()) andar(x.opt(i), f)
        }
    }

    /** Recorta o objeto JSON que vem depois de [marcador] no HTML (contando chaves, fora de textos). */
    private fun jsonApos(html: String, marcador: String): String? {
        var i = html.indexOf(marcador)
        while (i >= 0) {
            val ini = html.indexOf('{', i)
            if (ini < 0) return null
            // o objeto precisa começar logo depois do "=" (e não numa menção qualquer)
            if (html.substring(i + marcador.length, ini).trim().trim('"', '\'', ']').trim() in setOf("=", "")) {
                var nivel = 0; var emTexto = false; var escape = false
                for (j in ini until html.length) {
                    val c = html[j]
                    if (emTexto) {
                        if (escape) escape = false else if (c == '\\') escape = true else if (c == '"') emTexto = false
                    } else when (c) {
                        '"' -> emTexto = true
                        '{' -> nivel++
                        '}' -> { nivel--; if (nivel == 0) return html.substring(ini, j + 1) }
                    }
                }
                return null
            }
            i = html.indexOf(marcador, i + marcador.length)
        }
        return null
    }

    /** Cookies do login do YouTube feito na aba Site (vazio se não entrou). */
    private fun cookiesLogin(): String = runCatching {
        android.webkit.CookieManager.getInstance().getCookie("https://www.youtube.com").orEmpty()
    }.getOrDefault("")

    /** Entrou no YouTube pela aba Site? */
    fun logado(): Boolean = Regex("(^|;\\s*)(SAPISID|__Secure-3PAPISID)=").containsMatchIn(cookiesLogin())

    /** Assinatura que o YouTube exige nos pedidos logados (SAPISIDHASH). */
    private fun autorizacao(cookies: String): String? {
        val sap = Regex("(?:^|;\\s*)(?:SAPISID|__Secure-3PAPISID)=([^;]+)").find(cookies)?.groupValues?.get(1) ?: return null
        val ts = System.currentTimeMillis() / 1000
        val h = java.security.MessageDigest.getInstance("SHA-1").digest("$ts $sap https://www.youtube.com".toByteArray())
            .joinToString("") { "%02x".format(it) }
        return "SAPISIDHASH ${ts}_$h"
    }

    private fun conexao(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15000; readTimeout = 20000
        setRequestProperty("User-Agent", UA)
        setRequestProperty("Accept-Language", "pt-BR,pt;q=0.9")
        // com o login da aba Site, as playlists privadas e as da conta também abrem
        val login = cookiesLogin()
        val nomes = login.split(';').map { it.trim().substringBefore('=') }.toSet()
        val extra = listOfNotNull(if ("CONSENT" !in nomes) "CONSENT=YES+cb" else null, if ("SOCS" !in nomes) "SOCS=CAI" else null)
        setRequestProperty("Cookie", (listOf(login).filter { it.isNotBlank() } + extra).joinToString("; "))
        autorizacao(login)?.let {
            setRequestProperty("Authorization", it)
            setRequestProperty("X-Origin", "https://www.youtube.com")
            setRequestProperty("X-Goog-AuthUser", "0")
        }
    }

    /** Playlists da conta logada (id, nome) — inclui "Assistir mais tarde". Rede: fora da thread principal. */
    fun minhasPlaylists(): List<Pair<String, String>> {
        if (!logado()) return emptyList()
        val html = get("https://www.youtube.com/feed/playlists?hl=pt-BR&gl=BR")
        val dados = jsonApos(html, "ytInitialData")?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return emptyList()
        val r = LinkedHashMap<String, String>()
        andar(dados) { o ->
            o.optJSONObject("lockupViewModel")?.let { l ->
                val id = l.optString("contentId")
                if (l.optString("contentType").contains("PLAYLIST") && id.isNotBlank() && id !in r) {
                    val t = l.optJSONObject("metadata")?.optJSONObject("lockupMetadataViewModel")?.optJSONObject("title")?.optString("content").orEmpty()
                    r[id] = t.ifBlank { "Playlist" }
                }
            }
            for (k in listOf("gridPlaylistRenderer", "playlistRenderer", "compactPlaylistRenderer")) {
                o.optJSONObject(k)?.let { p ->
                    val id = p.optString("playlistId")
                    if (id.isNotBlank() && id !in r) r[id] = texto(p.opt("title")).ifBlank { "Playlist" }
                }
            }
        }
        // "Vídeos marcados com gostei" costuma ser enorme e cheio de música: fica de fora
        return r.filterKeys { it != "LL" }.map { it.key to it.value }
    }

    private fun get(url: String): String {
        val c = conexao(url)
        try {
            if (c.responseCode !in 200..299) throw Falha("O YouTube respondeu ${c.responseCode}. Confira o link e a internet.")
            return c.inputStream.bufferedReader().readText()
        } finally { c.disconnect() }
    }

    private fun post(url: String, corpo: String, versao: String): String {
        val c = conexao(url)
        try {
            c.requestMethod = "POST"; c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.setRequestProperty("X-YouTube-Client-Name", "1")
            c.setRequestProperty("X-YouTube-Client-Version", versao)
            c.setRequestProperty("Origin", "https://www.youtube.com")
            c.outputStream.use { it.write(corpo.toByteArray()) }
            if (c.responseCode !in 200..299) throw Falha("página ${c.responseCode}")
            return c.inputStream.bufferedReader().readText()
        } finally { c.disconnect() }
    }

    // ---------- miniaturas (com cache no celular)

    private val fila = Executors.newFixedThreadPool(3)
    private val principal = Handler(Looper.getMainLooper())
    private val memoria = object : android.util.LruCache<String, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    fun miniatura(iv: ImageView, videoId: String) {
        iv.tag = videoId
        memoria.get(videoId)?.let { iv.setImageBitmap(it); return }
        iv.setImageDrawable(null)
        val ctx = iv.context.applicationContext
        fila.execute {
            val arq = File(File(ctx.cacheDir, "yt_mini").apply { mkdirs() }, "$videoId.jpg")
            val bmp = runCatching {
                if (!arq.exists() || arq.length() == 0L) {
                    val c = conexao("https://i.ytimg.com/vi/$videoId/mqdefault.jpg")
                    try { c.inputStream.use { i -> arq.outputStream().use { o -> i.copyTo(o) } } } finally { c.disconnect() }
                }
                BitmapFactory.decodeFile(arq.path)
            }.getOrNull() ?: return@execute
            memoria.put(videoId, bmp)
            principal.post { if (iv.tag == videoId) { iv.alpha = 0f; iv.setImageBitmap(bmp); iv.animate().alpha(1f).setDuration(180).start() } }
        }
    }
}
