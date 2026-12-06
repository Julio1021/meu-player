package com.meuapp.player

import org.json.JSONArray
import org.json.JSONObject

/**
 * Extração do YouTube — só leitura de texto (HTML/JSON/XML).
 *
 * É a parte mais frágil do app: o YouTube não tem API oficial aqui, então a
 * lista de vídeos é lida da página da playlist. Para que uma mudança de
 * layout do site não quebre o app inteiro sem explicação, toda essa leitura
 * vive neste arquivo, separada de rede, de tela e do player:
 *
 * - sem Context, sem WebView, sem android.* e sem rede;
 * - cada extrator devolve o que encontrou e um motivo quando não encontra
 *   nada, para o app mostrar um erro claro em vez de uma lista vazia;
 * - [YouTube] só faz rede/armazenamento e chama daqui.
 *
 * O player (YtMotor, YtFundoService, qualidade automática, segundo plano,
 * progresso) não depende de nada daqui além de [YtVideo]/[YtPlaylist],
 * então mudar a extração não muda como o vídeo toca.
 */
object YtExtracao {

    /** Resultado de procurar o `ytInitialData` no HTML da página. */
    data class DadosIniciais(
        val dados: JSONObject?,
        val encontrouJson: Boolean,
        /** Motivo em pt-BR, ou null quando encontrou. */
        val motivo: String?,
    )

    /** Resultado de colher vídeos de um JSON (página ou continuação). */
    data class VideosExtraidos(
        val videos: List<YtVideo>,
        val continuacao: String?,
        /** true se apareceu ao menos um renderer de vídeo na página. */
        val encontrouRenderer: Boolean,
        /** Motivo em pt-BR quando não achou nenhum vídeo, ou null. */
        val motivo: String?,
    )

    /** Resultado de uma colheita que alimenta um mapa acumulado. */
    data class Colheita(
        val token: String?,
        val encontrouRenderer: Boolean,
    )

    /** Título da playlist e de onde ele veio. */
    data class Titulo(
        val titulo: String?,
        /** "og:title", "playlistMetadataRenderer" ou null. */
        val fonte: String?,
    )

    // ---------- ytInitialData

    /** Recorta o objeto JSON que vem depois de [marcador] no HTML (contando chaves, fora de textos). */
    fun extrairJsonApos(html: String, marcador: String): String? {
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

    /** Lê o `ytInitialData` do HTML; se não achar, explica o motivo. */
    fun dadosIniciais(html: String): DadosIniciais {
        val texto = extrairJsonApos(html, "ytInitialData")
            ?: return DadosIniciais(null, false, "ytInitialData não encontrado no HTML — o YouTube pode ter mudado o layout da página")
        val dados = runCatching { JSONObject(texto) }.getOrNull()
            ?: return DadosIniciais(null, false, "ytInitialData encontrado, mas o JSON não pôde ser lido")
        return DadosIniciais(dados, true, null)
    }

    // ---------- vídeos

    /** Junta os vídeos encontrados em [raiz]; devolve também o token da próxima página, se houver. */
    fun extrairVideos(raiz: Any): VideosExtraidos {
        val saida = LinkedHashMap<String, YtVideo>()
        var token: String? = null
        var viuPlaylistVideo = false
        var viuLockupVideo = false
        andar(raiz) { o ->
            o.optJSONObject("playlistVideoRenderer")?.let { r ->
                viuPlaylistVideo = true
                val id = r.optString("videoId")
                val jogavel = !r.has("isPlayable") || r.optBoolean("isPlayable", true)
                if (id.isNotBlank() && jogavel && id !in saida) {
                    val dur = r.optString("lengthSeconds").toIntOrNull() ?: segundos(texto(r.opt("lengthText")))
                    saida[id] = YtVideo(id, texto(r.opt("title")).ifBlank { "Vídeo" }, dur)
                }
            }
            // formato novo das páginas ("lockup")
            o.optJSONObject("lockupViewModel")?.let { r ->
                if (r.optString("contentType").contains("VIDEO")) {
                    viuLockupVideo = true
                    val id = r.optString("contentId")
                    if (id.isNotBlank() && id !in saida) {
                        val t = r.optJSONObject("metadata")?.optJSONObject("lockupMetadataViewModel")?.optJSONObject("title")?.optString("content").orEmpty()
                        var d = 0
                        andar(r) { x -> x.optJSONObject("thumbnailBadgeViewModel")?.optString("text")?.let { s -> if (d == 0) d = segundos(s) } }
                        saida[id] = YtVideo(id, t.ifBlank { "Vídeo" }, d)
                    }
                }
            }
            o.optJSONObject("continuationItemRenderer")?.let { c ->
                andar(c) { x ->
                    x.optJSONObject("continuationCommand")?.optString("token")?.takeIf { it.isNotBlank() }?.let { token = it }
                }
            }
        }
        val encontrouRenderer = viuPlaylistVideo || viuLockupVideo
        val motivo = if (saida.isEmpty()) {
            if (!encontrouRenderer) "nenhum renderer de vídeo encontrado (nem playlistVideoRenderer nem lockupViewModel) — o YouTube pode ter mudado o layout"
            else "renderers de vídeo encontrados, mas nenhum vídeo jogável com id"
        } else null
        return VideosExtraidos(saida.values.toList(), token, encontrouRenderer, motivo)
    }

    /** Colhe vídeos de [raiz] para dentro de [saida] (acumulado entre páginas). */
    fun colher(raiz: Any, saida: LinkedHashMap<String, YtVideo>): Colheita {
        val r = extrairVideos(raiz)
        r.videos.forEach { v -> if (v.id !in saida) saida[v.id] = v }
        return Colheita(r.continuacao, r.encontrouRenderer)
    }

    // ---------- título da playlist

    fun metaTitulo(html: String): String? =
        Regex("<meta property=\"og:title\" content=\"([^\"]+)\"").find(html)?.groupValues?.get(1)?.let { html(it) }?.takeIf { it.isNotBlank() }

    fun tituloDe(d: JSONObject): String? {
        var t: String? = null
        andar(d) { o ->
            if (t == null) o.optJSONObject("playlistMetadataRenderer")?.optString("title")?.takeIf { it.isNotBlank() }?.let { t = it }
        }
        return t
    }

    /** Título e sua fonte; prefere o `og:title` da página. */
    fun tituloComFonte(html: String, dados: JSONObject?): Titulo {
        metaTitulo(html)?.let { return Titulo(it, "og:title") }
        dados?.let { tituloDe(it) }?.let { return Titulo(it, "playlistMetadataRenderer") }
        return Titulo(null, null)
    }

    fun tituloDaPlaylist(html: String, dados: JSONObject?): String? = tituloComFonte(html, dados).titulo

    // ---------- feed RSS (último recurso: até 15 vídeos, sem login)

    /** Lê os vídeos do feed `videos.xml` de uma playlist. */
    fun extrairRss(xml: String): List<YtVideo> {
        val saida = LinkedHashMap<String, YtVideo>()
        Regex("<entry>.*?<yt:videoId>([^<]+)</yt:videoId>.*?<title>([^<]*)</title>", RegexOption.DOT_MATCHES_ALL).findAll(xml).forEach { m ->
            val id = m.groupValues[1]
            if (id !in saida) saida[id] = YtVideo(id, html(m.groupValues[2]), 0)
        }
        return saida.values.toList()
    }

    /** Colhe vídeos do feed RSS para dentro de [saida] (acumulado). */
    fun rssPara(xml: String, saida: LinkedHashMap<String, YtVideo>) {
        extrairRss(xml).forEach { v -> if (v.id !in saida) saida[v.id] = v }
    }

    // ---------- playlists da conta logada

    /** Playlists da conta (id, nome) a partir do `ytInitialData` da página de playlists. */
    fun extrairPlaylistsDaConta(dados: JSONObject): List<Pair<String, String>> {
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

    // ---------- Innertube (continuações)

    fun chaveApi(html: String): String? =
        Regex("\"INNERTUBE_API_KEY\":\"([^\"]+)\"").find(html)?.groupValues?.get(1)

    fun versaoCliente(html: String): String =
        Regex("\"INNERTUBE_CLIENT_VERSION\":\"([^\"]+)\"").find(html)?.groupValues?.get(1)
            ?: Regex("\"clientVersion\":\"([^\"]+)\"").find(html)?.groupValues?.get(1) ?: "2.20250101.00.00"

    // ---------- helpers de texto (puros, sem android.*)

    /**
     * Decodifica entidades HTML (`&amp;`, `&lt;`, `&#39;`…) e remove marcas
     * `<...>`. Equivale ao que o app fazia com `Html.fromHtml`, mas funciona
     * também nos testes de unidade (sem Android).
     */
    fun html(s: String): String {
        // primeiro as marcas reais; as entidades (&lt;tag&gt;) só viram "<tag>" depois
        val semMarcas = Regex("<[^>]*>").replace(s, "")
        val entidades = Regex("&(#(\\d+)|#x([0-9a-fA-F]+)|amp|lt|gt|quot|apos|nbsp);")
        val decodificado = entidades.replace(semMarcas) { m ->
            when (val nome = m.groupValues[1]) {
                "amp" -> "&"
                "lt" -> "<"
                "gt" -> ">"
                "quot" -> "\""
                "apos" -> "'"
                "nbsp" -> " "
                else -> {
                    val codigo = m.groupValues[2].toIntOrNull()
                        ?: m.groupValues[3].toIntOrNull(16)
                    if (codigo != null) runCatching { String(Character.toChars(codigo)) }.getOrDefault(m.value) else m.value
                }
            }
        }
        return decodificado.trim()
    }

    fun texto(o: Any?): String = when (o) {
        is JSONObject -> o.optString("simpleText").ifBlank {
            o.optJSONArray("runs")?.let { r -> (0 until r.length()).joinToString("") { r.optJSONObject(it)?.optString("text").orEmpty() } }.orEmpty()
        }
        is String -> o
        else -> ""
    }

    /** "1:02:03" ou "12:34" em segundos. */
    fun segundos(s: String): Int {
        val p = s.trim().split(":").mapNotNull { it.trim().toIntOrNull() }
        if (p.isEmpty() || p.size > 3 || !s.contains(":")) return 0
        return p.fold(0) { acc, n -> acc * 60 + n }
    }

    fun andar(x: Any?, f: (JSONObject) -> Unit) {
        when (x) {
            is JSONObject -> { f(x); x.keys().forEach { k -> andar(x.opt(k), f) } }
            is JSONArray -> for (i in 0 until x.length()) andar(x.opt(i), f)
        }
    }
}
