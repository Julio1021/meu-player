package com.meuapp.player

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebSettings
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * OK.ru: os álbuns de vídeo da conta viram capítulos das Playlists.
 *
 * Acesso: as próprias páginas do site, com o login da aba Site (cookies).
 *  - álbuns: página /video/myAlbums (cartões com /video/c{id});
 *  - vídeos de um álbum: página /video/c{id} (cartões "vid-card");
 *  - arquivos de um vídeo: página do player /videoembed/{id} (data-options → metadata → videos[]).
 *
 * Os links dos arquivos vencem e valem só para o IP de quem pediu (como no VK): a playlist
 * guarda um endereço fixo do app (https://ok.ru/mp/{id}/max.mp4), trocado pelo link atual
 * na hora de tocar ou baixar.
 */
object Ok {
    const val SITE = "https://ok.ru"

    fun eh(slug: String) = slug.startsWith("ok-")
    fun slugDe(uid: String) = "ok-$uid"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("ok", Context.MODE_PRIVATE)
    fun usuario(ctx: Context): String? = prefs(ctx).getString("uid", null)
    fun guardarUsuario(ctx: Context, uid: String) {
        if (uid.isNotBlank() && uid != "0" && uid.all { it.isDigit() }) prefs(ctx).edit().putString("uid", uid).apply()
    }

    fun ua(ctx: Context) = ctx.getSharedPreferences("curso", Context.MODE_PRIVATE).getString("ua", null)
        ?: runCatching { WebSettings.getDefaultUserAgent(ctx) }.getOrDefault("Mozilla/5.0")

    /** Cabeçalhos para o servidor de vídeo do OK.ru. */
    fun cabecalhos(ctx: Context): Map<String, String> = mapOf("User-Agent" to ua(ctx), "Referer" to "$SITE/", "Origin" to SITE)

    // ---------------------------------------------------------------- páginas

    /** Página do site com o login da aba Site. */
    fun pagina(ctx: Context, caminho: String): String {
        val url = if (caminho.startsWith("http")) caminho else SITE + caminho
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000; c.readTimeout = 40_000
            c.instanceFollowRedirects = true
            c.setRequestProperty("User-Agent", ua(ctx))
            c.setRequestProperty("Accept", "text/html,application/xhtml+xml,*/*")
            c.setRequestProperty("Accept-Language", "pt-BR,pt;q=0.9,en;q=0.8")
            c.setRequestProperty("Referer", "$SITE/")
            cookies()?.let { c.setRequestProperty("Cookie", it) }
            val code = c.responseCode
            if (code !in 200..299) throw IOException("OK.ru: HTTP $code")
            val txt = c.inputStream.use { String(it.readBytes()) }
            // sem login o site devolve a página de visitante
            if (Regex("<html[^>]*class=\"[^\"]*\\banonym").containsMatchIn(txt.take(4000)) || c.url.toString().contains("anonym"))
                throw SemLogin("Entre no OK.ru pela aba Site (com login) e tente de novo.")
            return txt
        } finally { c.disconnect() }
    }

    /** Login da aba Site: os cookies do ok.ru e do m.ok.ru juntos (o celular pode ter entrado por qualquer um). */
    private fun cookies(): String? = runCatching {
        listOf(SITE, "https://m.ok.ru").mapNotNull { CookieManager.getInstance().getCookie(it) }
            .flatMap { it.split(';') }.map { it.trim() }.filter { it.isNotBlank() }
            .distinctBy { it.substringBefore('=') }.joinToString("; ").ifBlank { null }
    }.getOrNull()

    // ---------------------------------------------------------------- reconhecer a conta

    /** Número da conta logada numa página do OK.ru (os mesmos sinais que a página mostra). */
    internal fun contaNaPagina(html: String): String? = listOf(
        Regex("data-user-id=\"(\\d{5,})\""),
        Regex("currentUserId(?:&quot;|\")\\s*:\\s*(?:&quot;|\")?(\\d{5,})"),
        Regex("/profile/(\\d{5,})\\?st\\.cmd=userPage")
    ).firstNotNullOfOrNull { it.find(html)?.groupValues?.get(1) }

    /** A pessoa usou a parte de vídeos do OK.ru na aba Site (só então o OK.ru entra nas Playlists). */
    fun marcarInteresse(ctx: Context) {
        if (!prefs(ctx).getBoolean("videos", false)) prefs(ctx).edit().putBoolean("videos", true).apply()
    }
    fun temInteresse(ctx: Context) = prefs(ctx).getBoolean("videos", false)

    /** Há login do OK.ru guardado no navegador do app? */
    fun temLoginNoSite(): Boolean = cookies() != null

    @Volatile var motivoSemConta: String? = null
        private set
    private val reconhecendo = java.util.concurrent.atomic.AtomicBoolean(false)
    @Volatile private var ultimaTentativa = 0L

    /**
     * Reconhece a conta do OK.ru com o login da aba Site, lendo a página direto do OK.ru — sem
     * depender do navegador do celular nem do tempo de carregamento. Com [registrar], põe o OK.ru
     * nas Playlists. Devolve (conta, se é nova nas Playlists) ou null. Chamar fora da linha principal.
     */
    fun reconhecer(ctx: Context, registrar: Boolean, forcar: Boolean = false): Pair<String, Boolean>? {
        val uid0 = usuario(ctx)
        if (!forcar && uid0 != null && (!registrar || CursoApi.cursos(ctx).any { it.first == slugDe(uid0) })) return uid0 to false
        if (!forcar && System.currentTimeMillis() - ultimaTentativa < 8_000) return null
        if (!reconhecendo.compareAndSet(false, true)) return null
        try {
            ultimaTentativa = System.currentTimeMillis()
            runCatching { CookieManager.getInstance().flush() }
            var uid: String? = null
            var motivo = "o OK.ru não respondeu"
            // a página do celular e, se não der, a do computador
            for (caminho in listOf("https://m.ok.ru/", "$SITE/video/myVideos")) {
                val html = try { pagina(ctx, caminho) } catch (e: SemLogin) { motivo = "sem login no OK.ru (entre na sua conta pela aba Site)"; break }
                    catch (e: Exception) { motivo = "sem conexão com o OK.ru (${e.javaClass.simpleName})"; continue }
                uid = contaNaPagina(html)
                if (uid != null) break
                motivo = "não achei a conta na página do OK.ru"
            }
            if (uid == null) {
                motivoSemConta = motivo
                Registro.info(ctx, "OK", "não reconheci a conta pelo login do site: $motivo")
                return null
            }
            motivoSemConta = null
            guardarUsuario(ctx, uid)
            if (!registrar) return uid to false
            val slug = slugDe(uid)
            val novo = CursoApi.cursos(ctx).none { it.first == slug }
            CursoApi.registrarCurso(ctx, slug, "OK.ru")
            if (novo) Registro.info(ctx, "OK", "conta reconhecida pelo login do site")
            return uid to novo
        } finally { reconhecendo.set(false) }
    }

    /** true só na primeira vez que a conta aparece nas Playlists (para avisar uma vez). */
    fun primeiroAviso(ctx: Context): Boolean {
        if (prefs(ctx).getBoolean("avisou_conta", false)) return false
        prefs(ctx).edit().putBoolean("avisou_conta", true).apply()
        return true
    }

    /** Texto de um atributo HTML (&quot; &amp; &#39; &#x27; …) de volta ao normal. */
    fun desescapar(s: String): String {
        if (!s.contains('&')) return s
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val ch = s[i]
            if (ch == '&') {
                val fim = s.indexOf(';', i)
                if (fim in (i + 2)..(i + 10)) {
                    val ent = s.substring(i + 1, fim)
                    val rep = when {
                        ent == "quot" -> "\""; ent == "amp" -> "&"; ent == "lt" -> "<"; ent == "gt" -> ">"
                        ent == "apos" -> "'"; ent == "nbsp" -> " "
                        ent.startsWith("#x") || ent.startsWith("#X") -> ent.drop(2).toIntOrNull(16)?.let { String(Character.toChars(it)) }
                        ent.startsWith("#") -> ent.drop(1).toIntOrNull()?.let { String(Character.toChars(it)) }
                        else -> null
                    }
                    if (rep != null) { sb.append(rep); i = fim + 1; continue }
                }
            }
            sb.append(ch); i++
        }
        return sb.toString()
    }

    private fun semTags(s: String) = desescapar(s.replace(Regex("<[^>]+>"), " ")).replace(Regex("\\s+"), " ").trim()

    // ---------------------------------------------------------------- álbuns

    class Album(val id: String, val titulo: String, val qtd: Int)

    /** Álbuns de vídeo da conta (página "Meus álbuns"). id = "c{número}". */
    fun albuns(ctx: Context): List<Album> {
        val html = pagina(ctx, "/video/myAlbums")
        val saida = LinkedHashMap<String, Album>()
        val qtdRx = Regex("(\\d[\\d\\s.]*)\\s*(?:videos?|vídeos?|видео|ролик)", RegexOption.IGNORE_CASE)
        val blocos = html.split("video-subsciption_cnt\"").drop(1)
        for (b in blocos) {
            val id = Regex("href=\"/video/(c\\d+)").find(b)?.groupValues?.get(1) ?: continue
            if (id == "c0" || saida.containsKey(id)) continue
            // o nome está no link de texto do álbum (o outro link é a capa, sem texto)
            val titulo = Regex("<a[^>]*href=\"/video/$id[^\"]*\"[^>]*>(.*?)</a>", RegexOption.DOT_MATCHES_ALL).findAll(b.take(20000))
                .map { semTags(it.groupValues[1]) }.firstOrNull { it.isNotBlank() && it.length <= 200 } ?: continue
            val qtd = qtdRx.find(semTags(b.take(6000)))?.groupValues?.get(1)?.filter { it.isDigit() }?.toIntOrNull() ?: -1
            saida[id] = Album(id, titulo, qtd)
        }
        if (saida.isEmpty()) {
            // outro desenho da página: qualquer link de álbum com texto
            Regex("<a[^>]*href=\"/video/(c\\d+)[^\"]*\"[^>]*>([^<]{1,200})</a>").findAll(html).forEach { m ->
                val id = m.groupValues[1]
                val t = desescapar(m.groupValues[2]).trim()
                if (id != "c0" && t.isNotBlank() && !saida.containsKey(id)) saida[id] = Album(id, t, -1)
            }
        }
        return saida.values.toList()
    }

    // ---------------------------------------------------------------- cache

    private fun pasta(ctx: Context, slug: String) = File(File(ctx.filesDir, "cursos"), slug).apply { mkdirs() }
    private fun gravar(f: File, t: String) { f.parentFile?.mkdirs(); val tmp = File(f.path + ".tmp"); tmp.writeText(t); tmp.renameTo(f) }
    private fun lerJson(f: File) = if (f.exists()) runCatching { JSONObject(f.readText()) }.getOrNull() else null

    fun indice(ctx: Context, slug: String, atualizar: Boolean): IndiceCurso {
        val f = File(pasta(ctx, slug), "indice.json")
        var o = if (atualizar) null else lerJson(f)
        if (o == null) {
            val ls = JSONArray()
            albuns(ctx).forEach { a -> ls.put(JSONObject().put("id", a.id).put("t", a.titulo).put("n", a.qtd)) }
            if (ls.length() == 0) throw IOException("Nenhum álbum de vídeo encontrado no OK.ru. Crie um álbum no site (Vídeo › Meus vídeos) e ponha os vídeos nele.")
            o = JSONObject().put("listas", ls)
            gravar(f, o.toString())
        }
        val ls = o.optJSONArray("listas") ?: JSONArray()
        val caps = (0 until ls.length()).mapNotNull { i ->
            val l = ls.optJSONObject(i) ?: return@mapNotNull null
            val n = l.optInt("n", -1)
            CapituloCurso(l.getString("id"), l.optString("t").ifBlank { "Álbum ${i + 1}" }, i,
                listOf(l.getString("id") to "Vídeos"), setOf(l.getString("id")), emptyMap(), 0,
                if (n >= 0) "$n ${if (n == 1) "vídeo" else "vídeos"}" else "")
        }
        CursoApi.registrarCurso(ctx, slug, "OK.ru")
        return IndiceCurso(slug, slug.removePrefix("ok-"), "OK.ru", caps)
    }

    /** Esquece os álbuns guardados (ex.: depois de enviar vídeos novos). */
    fun esquecerListas(ctx: Context) {
        File(ctx.filesDir, "cursos").listFiles()?.filter { it.name.startsWith("ok-") }?.forEach { d ->
            d.listFiles()?.filter { it.name.startsWith("lista_") }?.forEach { it.delete() }
        }
    }

    // ---------------------------------------------------------------- vídeos de um álbum

    class Cartao(val id: String, val titulo: String, val duracao: Int)

    private fun segundos(t: String): Int = t.split(':').mapNotNull { it.trim().toIntOrNull() }.fold(0) { acc, n -> acc * 60 + n }

    /** Cartões de vídeo de uma página de álbum (só os do próprio álbum, quando dá para saber). */
    fun cartoesDaPagina(html: String, album: String): List<Cartao> {
        val todos = LinkedHashMap<String, Pair<Cartao, Boolean>>()
        for (seg in html.split("class=\"vid-card_cnt_w\"").drop(1)) {
            val trecho = seg.take(8000)
            val id = Regex("movie_\\d+_(\\d{6,})C").find(trecho)?.groupValues?.get(1)
                ?: Regex("/video/(\\d{6,})[?\"]").find(trecho)?.groupValues?.get(1) ?: continue
            if (todos.containsKey(id)) continue
            val titulo = Regex("alt=\"([^\"]*)\"").find(trecho)?.groupValues?.get(1)?.let { desescapar(it).trim() }.orEmpty()
            val dur = Regex("vid-card_duration\">\\s*([\\d:]+)\\s*<").find(trecho)?.groupValues?.get(1)?.let { segundos(it) } ?: 0
            val doAlbum = trecho.contains("albumId=$album") || trecho.contains("st.aid=$album")
            todos[id] = Cartao(id, titulo.ifBlank { "Vídeo $id" }, dur) to doAlbum
        }
        // a página pode ter outros vídeos (sugestões): se os cartões dizem de qual álbum são, fica só com estes
        val marcados = todos.values.filter { it.second }
        return (if (marcados.isNotEmpty()) marcados else todos.values).map { it.first }
    }

    private fun baixarAlbum(ctx: Context, album: String, esperado: Int, log: StringBuilder): List<Cartao> {
        val nativos = cartoesDaPagina(pagina(ctx, "/video/$album"), album)
        log.append("OK.ru · álbum $album · página: ${nativos.size} vídeos" + (if (esperado >= 0) " (o álbum diz $esperado)" else "") + "\n")
        if (esperado < 0 || nativos.size >= esperado) return nativos
        // álbum grande: a página traz só o começo; o resto vem página por página (como o site faz ao rolar)
        val r = runCatching { OkWeb.cartoesRolando(ctx, album, esperado) }
            .onFailure { log.append("OK.ru · páginas seguintes: ${it.javaClass.simpleName}: ${it.message}\n") }.getOrNull()
        r?.let { log.append("OK.ru · páginas seguintes: ${it.cartoes.size} vídeos · ${it.diag}\n") }
        val junto = LinkedHashMap<String, Cartao>()
        (nativos + r?.cartoes.orEmpty()).forEach { if (!junto.containsKey(it.id)) junto[it.id] = it }
        Registro.info(ctx, "OK.ru", "álbum $album: ${junto.size} de $esperado vídeos" + (r?.diag?.let { " · $it" } ?: ""))
        return junto.values.toList()
    }

    private fun pseudo(id: String, q: String) = "https://ok.ru/mp/$id/$q.mp4"
    fun ehPseudo(u: String) = u.startsWith("https://ok.ru/mp/")

    fun secoes(ctx: Context, slug: String, cap: CapituloCurso, rede: Boolean, atualizar: Boolean, log: StringBuilder): List<Secao> {
        appCtx = ctx.applicationContext
        val f = File(pasta(ctx, slug), "lista_${cap.chapterId}.json")
        var o = if (atualizar) null else lerJson(f)
        val esperadoCap = Regex("^(\\d+) ").find(cap.descricao)?.groupValues?.get(1)?.toIntOrNull() ?: -1
        val idade = System.currentTimeMillis() - f.lastModified()
        val incompleta = (o?.optJSONArray("v")?.length() ?: 0) < esperadoCap
        val velho = o == null || idade > 3 * 3600_000L || incompleta && idade > 10 * 60_000L
        if (rede && (o == null || velho)) {
            o = try {
                val esperado = Regex("^(\\d+) ").find(cap.descricao)?.groupValues?.get(1)?.toIntOrNull() ?: -1
                val vs = JSONArray()
                baixarAlbum(ctx, cap.chapterId, esperado, log).forEach { c -> vs.put(JSONObject().put("k", c.id).put("t", c.titulo).put("d", c.duracao)) }
                JSONObject().put("v", vs).also { gravar(f, it.toString()) }
            } catch (e: Exception) {
                log.append("OK.ru: ${e.javaClass.simpleName}: ${e.message}\n")
                o ?: throw e
            }
        }
        val vs = o?.optJSONArray("v") ?: return emptyList()
        val videos = (0 until vs.length()).mapNotNull { i ->
            val v = vs.optJSONObject(i) ?: return@mapNotNull null
            val k = v.getString("k")
            VideoAula("ok-$k", v.optString("t"), pseudo(k, "max"), v.optInt("d"), 0L, null, pseudo(k, "eco"), pseudo(k, "min"))
        }.sortedWith(compareBy(PcloudCurso.ordemNatural) { it.nome })   // o site mostra o mais novo em cima; aqui, pelo nome
        log.append("OK.ru · álbum ${cap.chapterId} · ${videos.size} vídeos\n")
        // faltou vídeo: o título da lista avisa (em vez de parecer o álbum todo)
        val titulo = if (esperadoCap > videos.size) "Vídeos (${videos.size} de $esperadoCap — toque em Atualizar)" else "Vídeos"
        return if (videos.isEmpty()) emptyList() else listOf(Secao(cap.chapterId, titulo, videos))
    }

    // ---------------------------------------------------------------- arquivos de um vídeo

    /** Qualidades do OK.ru, da menor para a maior. */
    private val ORDEM = listOf("mobile", "lowest", "low", "sd", "hd", "full", "quad", "ultra")

    private class Arquivos(val rede: String, val q: List<Pair<String, String>>)

    /** Arquivo na qualidade pedida; [l] = (nome do OK.ru, endereço) da menor para a maior. Testada em QualidadeSitesTest. */
    internal fun escolherQualidade(l: List<Pair<String, String>>, q: String): String = when (q) {
        "eco" -> l.lastOrNull { ORDEM.indexOf(it.first) in 0..3 } ?: l.first()   // a melhor até 480p
        "min" -> l.first()
        else -> l.last()
    }.second

    /** Ordem das qualidades do OK.ru, da menor para a maior (nome desconhecido fica no meio). */
    internal fun ordenarQualidades(l: List<Pair<String, String>>) =
        l.sortedBy { (n, _) -> ORDEM.indexOf(n).let { i -> if (i < 0) 3 else i } }

    private val arquivos = java.util.concurrent.ConcurrentHashMap<String, Arquivos>()
    @Volatile private var appCtx: Context? = null

    private fun redeAtual(): String = runCatching {
        val cm = appCtx?.getSystemService(android.net.ConnectivityManager::class.java)
        val n = cm?.activeNetwork
        "$n|" + cm?.getLinkProperties(n)?.linkAddresses?.joinToString(",") { it.address.hostAddress ?: "" }
    }.getOrDefault("?")

    fun esquecer(u: String?) {
        val id = when {
            u == null -> return
            ehPseudo(u) -> u.removePrefix("https://ok.ru/mp/").substringBefore('/')
            u.startsWith("ok-") -> u.removePrefix("ok-")
            else -> return
        }
        arquivos.remove(id)
    }

    /** Dados do player de um vídeo (data-options → flashvars.metadata). */
    fun metadados(ctx: Context, id: String): JSONObject {
        val html = pagina(ctx, "/videoembed/$id")
        val opts = Regex("data-options=\"([^\"]+)\"").findAll(html).map { desescapar(it.groupValues[1]) }
            .firstOrNull { it.contains("flashvars") } ?: throw IOException("OK.ru: o player do vídeo $id não veio (vídeo apagado ou sem acesso).")
        val fv = JSONObject(opts).optJSONObject("flashvars") ?: throw IOException("OK.ru: player sem dados.")
        return when (val md = fv.opt("metadata")) {
            is JSONObject -> md
            is String -> JSONObject(md)
            else -> throw IOException("OK.ru: o player não trouxe os arquivos do vídeo.")
        }
    }

    private fun lerArquivos(ctx: Context, id: String): Arquivos {
        val md = metadados(ctx, id)
        val vs = md.optJSONArray("videos") ?: JSONArray()
        val q = (0 until vs.length()).mapNotNull { vs.optJSONObject(it) }
            .filter { it.optString("url").startsWith("http") && !it.optBoolean("disallowed") }
            .map { it.optString("name") to it.optString("url") }
            .let(::ordenarQualidades)
        if (q.isEmpty()) {
            val st = md.optJSONObject("movie")?.optString("status").orEmpty()
            throw IOException("O OK.ru ainda não liberou este vídeo" + (if (st.isNotBlank() && st != "OK") " ($st)" else "") +
                " — se acabou de ser enviado, ainda está processando. Tente daqui a alguns minutos.")
        }
        return Arquivos(redeAtual(), q).also { arquivos[id] = it }
    }

    /** Troca o endereço fixo do app pelo link atual do arquivo (na qualidade pedida). */
    fun resolver(ctx: Context, pseudo: String): String {
        appCtx = ctx.applicationContext
        val partes = pseudo.removePrefix("https://ok.ru/mp/").split('/')
        val id = partes.getOrNull(0) ?: return pseudo
        val q = partes.getOrNull(1)?.substringBefore('.') ?: "max"
        fun escolher(a: Arquivos): String = escolherQualidade(a.q, q)
        fun valido(u: String) = Regex("[?&/]expires[=/](\\d+)").find(u)?.groupValues?.get(1)?.toLongOrNull()
            ?.let { e -> (if (e > 10_000_000_000L) e else e * 1000) > System.currentTimeMillis() + 10 * 60_000L } ?: true
        arquivos[id]?.let { a -> if (a.rede == redeAtual()) escolher(a).takeIf { valido(it) }?.let { return it } }
        return escolher(lerArquivos(ctx, id))
    }

    fun ehHostVideo(host: String) = host.endsWith("okcdn.ru") || host.endsWith("mycdn.me")
}
