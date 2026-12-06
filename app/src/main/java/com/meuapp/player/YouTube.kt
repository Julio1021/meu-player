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
 *
 * A leitura da página (extração) vive em [YtExtracao], sem rede e sem tela,
 * para que uma mudança de layout do YouTube quebre só a extração — e com
 * um erro claro — em vez do app inteiro. Este objeto só faz rede,
 * armazenamento e miniaturas; o player não muda.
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
        // Erro de rede (código HTTP) já vem como Falha de get(): não é confundido
        // com "playlist vazia" nem com "layout mudou".
        val html = get("https://www.youtube.com/playlist?list=$listaId&hl=pt-BR&gl=BR")
        val iniciais = YtExtracao.dadosIniciais(html)
        val dados = iniciais.dados
        val nome = YtExtracao.tituloDaPlaylist(html, dados) ?: "Playlist do YouTube"
        val videos = LinkedHashMap<String, YtVideo>()
        var continuacao: String? = null
        var viuRenderer = false
        if (dados != null) {
            val colheita = YtExtracao.colher(dados, videos)
            continuacao = colheita.token
            viuRenderer = colheita.encontrouRenderer
        }

        // mais de 100 vídeos: o resto vem em páginas
        val chave = YtExtracao.chaveApi(html)
        val versao = YtExtracao.versaoCliente(html)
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
            val colheita = YtExtracao.colher(r, videos)
            continuacao = colheita.token
            viuRenderer = viuRenderer || colheita.encontrouRenderer
            if (videos.size == antes) break
        }

        // último recurso: o feed RSS (até 15 vídeos)
        if (videos.isEmpty()) runCatching {
            val xml = get("https://www.youtube.com/feeds/videos.xml?playlist_id=$listaId")
            YtExtracao.rssPara(xml, videos)
        }
        if (videos.isEmpty()) throw Falha(mensagemSemVideos(iniciais, viuRenderer))
        return YtPlaylist(listaId, nome, videos.values.toList(), System.currentTimeMillis())
    }

    /**
     * Por que não achamos vídeos, em linguagem para quem usa o app.
     * Distingue: layout do YouTube mudou (nada do formato conhecido na
     * página) / playlist privada sem login / playlist sem vídeos.
     */
    private fun mensagemSemVideos(iniciais: YtExtracao.DadosIniciais, viuRenderer: Boolean): String {
        if (!iniciais.encontrouJson && !viuRenderer) {
            return "Não consegui ler essa playlist: o YouTube mudou o layout da página. Atualize o app e tente de novo."
        }
        if (!logado()) {
            return "Não encontrei vídeos nessa playlist. Se ela for privada, entre no YouTube pela aba Site e tente de novo."
        }
        return "Não encontrei vídeos nessa playlist."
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
        val dados = YtExtracao.dadosIniciais(html).dados ?: return emptyList()
        return YtExtracao.extrairPlaylistsDaConta(dados)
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
