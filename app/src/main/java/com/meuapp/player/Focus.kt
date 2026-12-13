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
import java.util.concurrent.ConcurrentHashMap

/**
 * Cursos do Focus Concursos como playlists.
 *
 * Índice: a página do curso carrega /api/concursos/courses/{curso} (com o login dos
 * cookies da aba Site): "subjects" são as matérias (uma playlist cada) e cada uma traz
 * "lessons" com nome, duração e "providers" — o vídeo novo fica no Panda Video
 * (o antigo, Kaltura, o site não usa mais).
 *
 * Vídeo: o player do Panda (player-vz-….tv.pandavideo.com.br/embed/?v={id}) toca uma
 * lista HLS (.m3u8). O app guarda um endereço fixo por aula e, na hora de tocar ou
 * baixar, descobre a lista atual do Panda e entrega com os endereços completos.
 */
object Focus {
    const val SITE = "https://focusconcursos.com.br"
    private const val MP = "$SITE/mp/"
    /** Servidor do player do Panda visto no site (cada biblioteca tem o seu). */
    private const val PANDA_PADRAO = "player-vz-5c216740-104.tv.pandavideo.com.br"
    /** Bibliotecas do Panda já vistas nas aulas do Focus (a aula pode estar em qualquer uma). */
    private val PANDA_CONHECIDOS = listOf(PANDA_PADRAO, "player-vz-ded14ebd-85a.tv.pandavideo.com.br")

    private fun hostsConhecidos(ctx: Context): List<String> {
        val p = ctx.getSharedPreferences("focus", Context.MODE_PRIVATE)
        return (listOfNotNull(p.getString("panda_host", null)) + p.getStringSet("panda_hosts", emptySet())!!.toList() + PANDA_CONHECIDOS).distinct()
    }

    private fun aprenderHost(ctx: Context, host: String) {
        val p = ctx.getSharedPreferences("focus", Context.MODE_PRIVATE)
        p.edit().putString("panda_host", host).putStringSet("panda_hosts", (p.getStringSet("panda_hosts", emptySet())!! + host).toSet()).apply()
    }

    fun eh(slug: String) = slug.startsWith("fc-")
    fun slugDe(idCurso: String) = "fc-$idCurso"
    fun curso(slug: String) = slug.removePrefix("fc-")
    fun codigoValido(id: String) = Regex("^[0-9a-f]{24}$").matches(id)

    /** Caminho do aluno no site (ex.: "julio_dHL8m"), visto na aba Site — para "Abrir no site". */
    @Volatile private var aluno: String? = null

    fun urlDoCurso(slug: String): String = aluno?.let { "$SITE/aluno/$it/concursos/meus-cursos/${curso(slug)}" } ?: "$SITE/aluno"

    fun lembrarAluno(ctx: Context, url: String) {
        Regex("focusconcursos\\.com\\.br/aluno/([^/?#]+)/").find(url)?.groupValues?.get(1)?.let {
            aluno = it
            ctx.getSharedPreferences("focus", Context.MODE_PRIVATE).edit().putString("aluno", it).apply()
        }
    }

    private fun carregarAluno(ctx: Context) {
        if (aluno == null) aluno = ctx.getSharedPreferences("focus", Context.MODE_PRIVATE).getString("aluno", null)
    }

    // ---------------------------------------------------------------- rede

    private fun ua(ctx: Context) = ctx.getSharedPreferences("curso", Context.MODE_PRIVATE).getString("ua", null)
        ?: runCatching { WebSettings.getDefaultUserAgent(ctx) }.getOrDefault("Mozilla/5.0")

    /** Cabeçalhos para o site (cookies do login) e para o Panda (só origem; o Panda confere o site). */
    /** Origem que o Panda aceitou (a página do player ou o site do Focus); aprendida no primeiro vídeo. */
    @Volatile private var refPanda: String? = null

    fun cabecalhos(ctx: Context, url: String, referer: String? = null): Map<String, String> {
        val m = LinkedHashMap<String, String>()
        m["User-Agent"] = ua(ctx)
        val host = runCatching { URL(url).host }.getOrDefault("")
        if (refPanda == null) refPanda = ctx.getSharedPreferences("focus", Context.MODE_PRIVATE).getString("panda_ref", null)
        val ref = referer ?: (if (ehHostVideo(host)) refPanda else null) ?: "$SITE/"
        m["Referer"] = ref
        m["Origin"] = ref.trimEnd('/')
        if (runCatching { URL(url).host }.getOrDefault("").endsWith("focusconcursos.com.br"))
            CookieManager.getInstance().getCookie(url)?.let { m["Cookie"] = it }
        return m
    }

    private fun get(ctx: Context, url: String, json: Boolean = true, referer: String? = null, extra: Map<String, String> = emptyMap()): Pair<Int, String> {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000; c.readTimeout = 40_000
            cabecalhos(ctx, url, referer).forEach { (k, v) -> c.setRequestProperty(k, v) }
            extra.forEach { (k, v) -> c.setRequestProperty(k, v) }
            c.setRequestProperty("Accept", if (json) "application/json, text/plain, */*" else "*/*")
            val code = c.responseCode
            val t = runCatching { (if (code in 200..299) c.inputStream else c.errorStream)?.use { String(it.readBytes()) } }.getOrNull().orEmpty()
            return code to t
        } finally { c.disconnect() }
    }

    private fun pasta(ctx: Context, slug: String) = File(File(ctx.filesDir, "cursos"), slug).apply { mkdirs() }
    private fun gravar(f: File, t: String) { val tmp = File(f.path + ".tmp"); tmp.writeText(t); tmp.renameTo(f) }

    // ---------------------------------------------------------------- índice

    private fun segundos(d: String): Int {
        val p = d.split(':').mapNotNull { it.trim().toIntOrNull() }
        return when (p.size) { 3 -> p[0] * 3600 + p[1] * 60 + p[2]; 2 -> p[0] * 60 + p[1]; else -> 0 }
    }

    private fun montar(ctx: Context, slug: String, log: StringBuilder): JSONObject {
        val (code, t) = get(ctx, "$SITE/api/concursos/courses/${curso(slug)}")
        if (code == 401 || code == 403) throw SemLogin("O Focus Concursos pediu login de novo (HTTP $code). Entre pela aba Site.")
        if (code !in 200..299) throw IOException("Focus Concursos: HTTP $code")
        if (t.trimStart().startsWith("<")) throw SemLogin("O Focus Concursos mostrou a página de login. Entre pela aba Site.")
        val o = JSONObject(t)
        val ms = o.optJSONArray("subjects") ?: JSONArray()
        val caps = JSONArray()
        var semPanda = 0
        for (i in 0 until ms.length()) {
            val m = ms.optJSONObject(i) ?: continue
            val ls = m.optJSONArray("lessons") ?: JSONArray()
            val vs = JSONArray()
            for (j in 0 until ls.length()) {
                val l = ls.optJSONObject(j) ?: continue
                val id = l.optString("_id").takeIf { it.isNotBlank() } ?: continue
                val prov = l.optJSONArray("providers") ?: JSONArray()
                if ((0 until prov.length()).none { prov.optJSONObject(it)?.optString("name").orEmpty().contains("panda", true) }) semPanda++
                val pdfs = JSONArray()
                l.optJSONArray("attachments")?.let { a -> for (k in 0 until a.length()) a.optJSONObject(k)?.optString("url")?.takeIf { it.startsWith("http") }?.let { pdfs.put(it) } }
                vs.put(JSONObject().put("id", id).put("t", l.optString("name").replace(Regex("\\s+"), " ").trim().ifBlank { "Aula ${j + 1}" })
                    .put("d", segundos(l.optString("duration"))).put("p", prov).put("pdf", pdfs))
            }
            if (vs.length() == 0) continue
            val prof = m.optJSONObject("teacher")?.optString("name").orEmpty().trim()
            caps.put(JSONObject().put("id", m.optString("_id").ifBlank { "m$i" })
                .put("t", m.optString("name").replace(Regex("\\s+"), " ").trim().ifBlank { "Matéria ${i + 1}" })
                .put("prof", prof).put("v", vs))
        }
        if (caps.length() == 0) throw IOException("O Focus Concursos não mostrou aulas neste curso.")
        log.append("Focus Concursos · ${caps.length()} matérias · aulas sem vídeo do Panda: $semPanda\n")
        return JSONObject().put("nome", o.optString("name").trim()).put("caps", caps)
    }

    @Volatile private var atualizandoPorTras = false

    private fun arvore(ctx: Context, slug: String, atualizar: Boolean, rede: Boolean, log: StringBuilder = StringBuilder()): JSONObject {
        val f = File(pasta(ctx, slug), "indice_fc1.json")
        val salvo = if (f.exists()) runCatching { JSONObject(f.readText()) }.getOrNull() else null
        if (salvo != null && !atualizar) {
            if (rede && !atualizandoPorTras && System.currentTimeMillis() - f.lastModified() > 24 * 3600_000L) {
                atualizandoPorTras = true
                val app = ctx.applicationContext
                Thread {
                    try { synchronized(this) { gravar(f, montar(app, slug, StringBuilder()).toString()) } }
                    catch (e: Exception) { if (e !is SemLogin) Registro.erro(app, "Focus", "não atualizou a lista de aulas", e) }
                    finally { atualizandoPorTras = false }
                }.start()
            }
            return salvo
        }
        if (!rede) return salvo ?: throw IOException("A lista de aulas deste curso do Focus ainda não foi carregada.")
        return montar(ctx, slug, log).also { n ->
            if (n.optString("nome").isBlank()) salvo?.optString("nome")?.let { n.put("nome", it) }
            synchronized(this) { gravar(f, n.toString()) }
        }
    }

    private fun caps(a: JSONObject) = (0 until (a.optJSONArray("caps")?.length() ?: 0)).mapNotNull { a.getJSONArray("caps").optJSONObject(it) }

    fun indice(ctx: Context, slug: String, atualizar: Boolean): IndiceCurso {
        carregarAluno(ctx)
        val a = arvore(ctx, slug, atualizar, rede = true)
        val lista = caps(a).mapIndexed { i, c ->
            val vs = c.optJSONArray("v") ?: JSONArray()
            val n = vs.length()
            val dur = (0 until n).sumOf { vs.optJSONObject(it)?.optInt("d") ?: 0 }
            val prof = c.optString("prof")
            val desc = (if (prof.isNotBlank()) "$prof · " else "") + "$n ${if (n == 1) "vídeo" else "vídeos"}"
            val id = c.getString("id")
            CapituloCurso(id, c.optString("t"), i, listOf(id to c.optString("t")), setOf(id), emptyMap(), dur, desc)
        }
        val nome = a.optString("nome").ifBlank { "Curso do Focus" }
        CursoApi.registrarCurso(ctx, slug, nome)
        return IndiceCurso(slug, curso(slug), nome, lista)
    }

    private fun pseudo(curso: String, aula: String) = "$MP$curso/$aula/video.m3u8"
    fun ehPseudo(u: String?) = u != null && u.startsWith(MP) && !u.startsWith(PL) && !u.startsWith(SEG)

    fun secoes(ctx: Context, slug: String, cap: CapituloCurso, rede: Boolean, atualizar: Boolean, log: StringBuilder): List<Secao> {
        val a = arvore(ctx, slug, atualizar && rede, rede = rede, log = log)
        val c = caps(a).firstOrNull { it.optString("id") == cap.chapterId } ?: return emptyList()
        val curso = curso(slug)
        val vs = c.optJSONArray("v") ?: JSONArray()
        val videos = (0 until vs.length()).mapNotNull { j ->
            val v = vs.optJSONObject(j) ?: return@mapNotNull null
            val id = v.optString("id")
            aulas[id] = v
            if (atualizar) links.remove(id)
            VideoAula("fc-$id", v.optString("t"), pseudo(curso, id), v.optInt("d"), 0L, null, tocar = pseudo(curso, id))
        }
        log.append("Focus Concursos · ${cap.nome} · ${videos.size} vídeos\n")
        return if (videos.isEmpty()) emptyList() else listOf(Secao(cap.chapterId, c.optString("t"), videos))
    }

    /** PDFs da matéria (anexos das aulas), na ordem: (nome da aula, endereço). */
    fun materiais(ctx: Context, slug: String, cap: CapituloCurso): List<Pair<String, String>> = runCatching {
        val c = caps(arvore(ctx, slug, false, rede = false)).firstOrNull { it.optString("id") == cap.chapterId } ?: return emptyList()
        val vs = c.optJSONArray("v") ?: JSONArray()
        (0 until vs.length()).flatMap { j ->
            val v = vs.optJSONObject(j) ?: return@flatMap emptyList()
            val p = v.optJSONArray("pdf") ?: JSONArray()
            (0 until p.length()).map { v.optString("t") to p.getString(it) }
        }.distinctBy { it.second }
    }.getOrDefault(emptyList())

    // ---------------------------------------------------------------- vídeos (Panda)

    /** Aula guardada do índice (id → dados com os "providers"). */
    private val aulas = ConcurrentHashMap<String, JSONObject>()
    private class Link(val url: String, val quando: Long)
    private val links = ConcurrentHashMap<String, Link>()

    fun esquecer(u: String?) {
        if (u == null) return
        when {
            u.startsWith("fc-") -> links.remove(u.removePrefix("fc-"))
            ehPseudo(u) -> links.remove(u.removePrefix(MP).split('/').getOrNull(1) ?: return)
        }
    }

    private val UUID = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}", RegexOption.IGNORE_CASE)

    private fun aulaDoIndice(ctx: Context, curso: String, aula: String): JSONObject? {
        aulas[aula]?.let { return it }
        val a = runCatching { arvore(ctx, slugDe(curso), false, rede = true) }.getOrNull() ?: return null
        caps(a).forEach { c ->
            val vs = c.optJSONArray("v") ?: return@forEach
            for (j in 0 until vs.length()) vs.optJSONObject(j)?.let { v -> aulas[v.optString("id")] = v }
        }
        return aulas[aula]
    }

    /** (servidor do player, id do vídeo) a tentar, do mais provável ao menos. */
    private fun candidatos(ctx: Context, aula: JSONObject): List<Pair<String, String>> {
        val prov = aula.optJSONArray("p") ?: JSONArray()
        val r = ArrayList<Pair<String, String>>()
        val hosts = hostsConhecidos(ctx)
        for (i in 0 until prov.length()) {
            val o = prov.optJSONObject(i) ?: continue
            if (!o.optString("name").contains("panda", true)) continue
            val url = o.optString("url")
            // endereço completo do Panda: a biblioteca (servidor) vem nele
            val doLink = if (url.contains("pandavideo", true)) runCatching { URL(if (url.startsWith("http")) url else "https://$url").host }.getOrNull()
                ?.let { h -> if (h.startsWith("b-")) h.replaceFirst("b-", "player-") else h }?.takeIf { it.startsWith("player-") } else null
            val ids = (Regex("[?&]v=([0-9a-f-]{36})", RegexOption.IGNORE_CASE).find(url)?.groupValues?.get(1)?.let { listOf(it) } ?: emptyList()) +
                listOf(o.optString("url_external_id"), o.optString("external_id"), o.optString("video_id"), url).flatMap { t -> UUID.findAll(t).map { it.value }.toList() }
            ids.distinct().forEach { id -> (listOfNotNull(doLink) + hosts).distinct().forEach { h -> r += h to id } }
        }
        return r.distinct()
    }

    /** Lê uma lista e confere se é HLS. */
    private fun lista(ctx: Context, url: String, referer: String? = null): String? = runCatching {
        val (code, t) = get(ctx, url, json = false, referer = referer)
        t.takeIf { code in 200..299 && it.trimStart().startsWith("#EXTM3U") }
    }.getOrNull()

    /** Duração (s) do vídeo pela lista: soma os trechos da primeira qualidade. */
    private fun duracaoHls(ctx: Context, url: String, corpo: String, referer: String?): Double {
        fun soma(t: String) = Regex("#EXTINF:([0-9.]+)").findAll(t).sumOf { it.groupValues[1].toDoubleOrNull() ?: 0.0 }
        soma(corpo).takeIf { it > 0 }?.let { return it }
        val v = corpo.lines().map { it.trim() }.firstOrNull { it.isNotEmpty() && !it.startsWith("#") } ?: return 0.0
        val u = runCatching { URL(URL(url), v).toString() }.getOrNull() ?: return 0.0
        return lista(ctx, u, referer)?.let(::soma) ?: 0.0
    }

    /**
     * O Panda responde com um vídeo de erro de ~6 s ("This video encountered an error") quando
     * o vídeo é de outra biblioteca ou a origem não é aceita: só vale a lista com a duração da aula.
     */
    private fun conferir(ctx: Context, url: String, referer: String, esperado: Int, notas: MutableList<String>): Boolean {
        val corpo = lista(ctx, url, referer) ?: return false
        val d = duracaoHls(ctx, url, corpo, referer)
        val ok = if (esperado > 60) d >= minOf(esperado * 0.6, esperado - 120.0) else d > 15
        if (!ok) notas += "vídeo de ${d.toInt()} s (esperado ${esperado} s)"
        return ok
    }

    private fun aceitar(ctx: Context, aula: String, url: String, host: String, referer: String): String {
        aprenderHost(ctx, host)
        refPanda = referer
        ctx.getSharedPreferences("focus", Context.MODE_PRIVATE).edit().putString("panda_ref", referer).apply()
        links[aula] = Link(url, System.currentTimeMillis())
        Registro.info(ctx, "Focus", "aula $aula: vídeo do Panda em ${host.removePrefix("player-")} (origem ${if (referer.startsWith(SITE)) "do site" else "do player"})")
        return url
    }

    /**
     * Endereço atual da lista HLS (.m3u8) do Panda para a aula: lê a página do player
     * (que traz o endereço da lista) e, se não achar, tenta o endereço padrão do Panda.
     */
    /** Resumo de uma resposta para o registro: código, tipo, tamanho e as chaves (sem os valores). */
    private fun forma(code: Int, t: String): String {
        val raiz = runCatching { org.json.JSONTokener(t).nextValue() }.getOrNull()
        val chaves = when (raiz) {
            is JSONObject -> raiz.keys().asSequence().take(25).joinToString(",") { k ->
                val v = raiz.opt(k); k + when (v) { is JSONObject -> "{${v.keys().asSequence().take(10).joinToString(",")}}"; is JSONArray -> "[${v.length()}]"; else -> "" } }
            is JSONArray -> "lista[${raiz.length()}]"
            else -> if (t.trimStart().startsWith("#EXTM3U")) "m3u8" else t.take(40).replace(Regex("[A-Za-z0-9_-]{24,}"), "•••").replace(Regex("\\s+"), " ")
        }
        return "HTTP $code · ${t.length} b · $chaves"
    }

    /** Procura um "token" (valor de chave com "token" no nome, ou token=… num endereço). */
    private fun acharToken(t: String): String? {
        Regex("[?&]token=([A-Za-z0-9._~%-]{16,})").find(t)?.let { return it.groupValues[1] }
        fun andar(no: Any?): String? = when (no) {
            is JSONObject -> no.keys().asSequence().firstNotNullOfOrNull { k ->
                val v = no.opt(k)
                if (k.contains("token", true) && v is String && v.length >= 16) v else andar(v)
            }
            is JSONArray -> (0 until no.length()).firstNotNullOfOrNull { andar(no.opt(it)) }
            else -> null
        }
        andar(runCatching { org.json.JSONTokener(t).nextValue() }.getOrNull())?.let { return it }
        return Regex("[\"']?token[\"']?\\s*[:=]\\s*[\"']([A-Za-z0-9._~%-]{16,})[\"']", RegexOption.IGNORE_CASE).find(t)?.groupValues?.get(1)
    }

    /**
     * O player do Panda pede a lista com um código ("token"): sem ele o Panda entrega uma chave
     * que não abre o vídeo (BAD_DECRYPT). O código vem do pedido "get_qualities" (com o
     * cabeçalho X-Custom-Referer), da configuração do vídeo ou da página do player.
     * O registro guarda só a forma das respostas — nunca o código.
     */
    private fun tokenPanda(ctx: Context, host: String, id: String): String? {
        val cdn = host.replaceFirst("player-", "b-")
        val lib = host.removePrefix("player-").substringBefore(".tv.")
        val ref = "https://$host/"
        val notas = ArrayList<String>()
        val pedidos = listOf(
            "qualidades" to ("https://$cdn/$id/playlist.m3u8?get_qualities=1" to mapOf("X-Custom-Referer" to "$SITE/")),
            "config" to ("https://config.tv.pandavideo.com.br/$lib/$id.json?date=${System.currentTimeMillis()}" to emptyMap()),
            "player" to ("https://$host/embed/?v=$id" to emptyMap<String, String>())
        )
        for ((nome, par) in pedidos) {
            val (u, extra) = par
            val (code, t) = try { get(ctx, u, json = nome != "player", referer = if (nome == "player") "$SITE/" else ref, extra = extra) }
                catch (e: Exception) { notas += "$nome: ${e.javaClass.simpleName}"; continue }
            notas += "$nome: ${forma(code, t)}"
            if (code in 200..299) acharToken(t)?.let { tk ->
                Registro.info(ctx, "Focus", "código do Panda achado em \"$nome\" (${tk.length} caracteres) · " + notas.joinToString(" | ").take(500))
                return tk
            }
        }
        Registro.info(ctx, "Focus", "código do Panda não achado · " + notas.joinToString(" | ").take(700))
        return null
    }

    private fun comToken(u: String, tk: String?) = if (tk == null || u.contains("token=")) u else u + (if ('?' in u) "&" else "?") + "token=" + tk

    fun listaReal(ctx: Context, pseudo: String): String {
        val partes = pseudo.removePrefix(MP).split('/')
        val curso = partes.getOrNull(0) ?: throw IOException("Focus: endereço inválido")
        val aula = partes.getOrNull(1) ?: throw IOException("Focus: endereço inválido")
        links[aula]?.takeIf { System.currentTimeMillis() - it.quando < 30 * 60_000L }?.let { return it.url }
        val dados = aulaDoIndice(ctx, curso, aula) ?: throw IOException("Focus: aula não encontrada no curso. Atualize a lista.")
        val cand = candidatos(ctx, dados)
        if (cand.isEmpty()) throw IOException("Esta aula do Focus só tem o player antigo (Kaltura), que o app ainda não toca.")
        val tentados = ArrayList<String>()
        val esperado = dados.optInt("d")
        // origens a tentar: a que já deu certo, a página do player (como no navegador) e o site
        fun origens(host: String) = listOfNotNull(refPanda, "https://$host/", "$SITE/").distinct()
        // 1) endereço padrão do Panda (b-vz-…/{id}/playlist.m3u8): rápido, uma biblioteca por vez
        for ((host, id) in cand) {
            val u = "https://${host.replaceFirst("player-", "b-")}/$id/playlist.m3u8"
            for (ref in origens(host)) if (conferir(ctx, u, ref, esperado, tentados)) {
                // lista certa: agora o código que libera a chave verdadeira (sem ele, BAD_DECRYPT)
                val tk = tokenPanda(ctx, host, id)
                val comTk = comToken(u, tk)
                if (tk != null && lista(ctx, comTk, "https://$host/") != null) return aceitar(ctx, aula, comTk, host, "https://$host/")
                return aceitar(ctx, aula, u, host, ref)
            }
        }
        tentados += "lista padrão: ${cand.size} tentativas"
        for ((host, id) in cand) {
            // 2) a página do player traz o endereço da lista
            runCatching {
                val (code, html) = get(ctx, "https://$host/embed/?v=$id", json = false, referer = "$SITE/")
                tentados += "player HTTP $code"
                Regex("https?:(?:\\\\?/){2}[^\"'\\s<>]+?\\.m3u8[^\"'\\s<>]*").findAll(html)
                    .map { it.value.replace("\\/", "/").replace("\\u0026", "&").replace("&amp;", "&") }
                    .distinct().forEach { u -> for (ref in origens(host)) if (conferir(ctx, u, ref, esperado, tentados)) return aceitar(ctx, aula, u, host, ref) }
            }.onFailure { tentados += "player: ${it.javaClass.simpleName}" }
        }
        Registro.info(ctx, "Focus", "aula $aula: não achei a lista do Panda (${tentados.joinToString(" / ").take(200)}) · " +
            "Panda na aula: ${(0 until (dados.optJSONArray("p")?.length() ?: 0)).mapNotNull { dados.optJSONArray("p")?.optJSONObject(it) }
                .filter { it.optString("name").contains("panda", true) }.joinToString { o ->
                    o.keys().asSequence().filter { it != "updated_at" && it != "created_at" }.joinToString(", ") { k -> "$k=${o.optString(k).take(110)}" } }}")
        throw IOException("Não consegui o vídeo desta aula no Panda (o player do Focus). Tente de novo; se continuar, rode a investigação do Focus nesta aula.")
    }

    @Volatile private var chaveConferida = false

    /**
     * Diagnóstico (uma vez por abertura do app): como a primeira qualidade é protegida — a linha
     * EXT-X-KEY (sem a query) e o que o servidor da chave responde (código, tipo e tamanho;
     * nunca a chave em si).
     */
    private fun conferirChave(ctx: Context, master: String, corpo: String) {
        if (chaveConferida) return
        chaveConferida = true
        runCatching {
            val v = corpo.lines().map { it.trim() }.firstOrNull { it.isNotEmpty() && !it.startsWith("#") } ?: return
            val vu = URL(URL(master), v).toString()
            val media = lista(ctx, vu, refPanda) ?: run { Registro.info(ctx, "Focus", "chave: a lista da qualidade não veio"); return }
            val linha = media.lines().firstOrNull { it.startsWith("#EXT-X-KEY") || it.startsWith("#EXT-X-SESSION-KEY") }
            val mapa = media.lines().firstOrNull { it.startsWith("#EXT-X-MAP") }
            if (linha == null) { Registro.info(ctx, "Focus", "chave: vídeo sem EXT-X-KEY (sem proteção) · ${if (mapa != null) "fMP4" else "TS"}"); return }
            val uri = Regex("URI=\"([^\"]+)\"").find(linha)?.groupValues?.get(1)
            val semQuery = linha.replace(Regex("URI=\"([^\"?]*)\\?[^\"]*\""), "URI=\"$1?•••\"")
            var resposta = "sem URI"
            if (uri != null) {
                val ku = URL(URL(vu), uri).toString()
                val c = URL(ku).openConnection() as HttpURLConnection
                try {
                    c.connectTimeout = 10_000; c.readTimeout = 15_000
                    cabecalhos(ctx, ku).forEach { (k, x) -> c.setRequestProperty(k, x) }
                    val code = c.responseCode
                    val b = runCatching { (if (code in 200..299) c.inputStream else c.errorStream)?.use { it.readBytes() } }.getOrNull() ?: ByteArray(0)
                    resposta = "HTTP $code · ${c.contentType ?: "?"} · ${b.size} bytes · servidor ${URL(ku).host}"
                } finally { c.disconnect() }
            }
            Registro.info(ctx, "Focus", "chave: ${semQuery.take(220)} · ${if (mapa != null) "fMP4" else "TS"} · resposta: $resposta")
        }.onFailure { Registro.info(ctx, "Focus", "chave: não consegui conferir (${it.javaClass.simpleName}: ${it.message?.take(80)})") }
    }

    /** Para o player: a lista do Panda com os endereços completos (o app troca o endereço). */
    fun listaParaPlayer(ctx: Context, pseudo: String): String {
        val real = listaReal(ctx, pseudo)
        val corpo = lista(ctx, real, refPanda) ?: run { esquecer(pseudo); throw IOException("O Panda não entregou a lista do vídeo.") }
        conferirChave(ctx, real, corpo)
        val base = URL(real)
        val tk = Regex("[?&]token=([^&]+)").find(real)?.groupValues?.get(1)
        // as listas de cada qualidade também levam o código (o player do Panda faz assim)
        // cada lista de qualidade/áudio passa pelo app (ver mediaParaPlayer): a proteção do Panda
        // não segue o padrão e o player do Android não abriria os pedaços sozinho
        fun abs(u: String) = runCatching { URL(base, u.trim()).toString() }.getOrDefault(u)
            .let { a -> if (tk != null && a.contains(".m3u8") && URL(a).host == base.host) comToken(a, tk) else a }
            .let { a -> if (a.substringBefore('?').endsWith(".m3u8")) PL + b64(a) + ".m3u8" else a }
        val reescrita = corpo.lines().joinToString("\n") { l ->
            when {
                l.isBlank() -> l
                !l.startsWith("#") -> abs(l)
                "URI=\"" in l -> l.replace(Regex("URI=\"([^\"]+)\"")) { m -> "URI=\"${abs(m.groupValues[1])}\"" }
                else -> l
            }
        }
        return "data:application/vnd.apple.mpegurl;base64," +
            android.util.Base64.encodeToString(reescrita.toByteArray(Charsets.UTF_8), android.util.Base64.NO_WRAP)
    }

    // ---------------------------------------------------------------- pedaços protegidos

    /**
     * O Panda protege o vídeo (fMP4 num arquivo só, lido por faixas de bytes) com AES-128 de um
     * jeito fora do padrão: o arquivo inteiro é cifrado de uma vez, então cada faixa depende do
     * fim da anterior e só a última tem o preenchimento. O player do Android espera cada pedaço
     * cifrado à parte e falha (BAD_DECRYPT). Por isso o app reescreve as listas: os pedaços vão
     * para um endereço do app ([SEG]) e são abertos por [FocusFonte], que decifra do jeito certo.
     */
    const val PL = "$SITE/mp/pl/"
    const val SEG = "$SITE/mp/seg/"
    fun ehLista(u: String) = u.startsWith(PL)
    fun ehPedaco(u: String) = u.startsWith(SEG)

    private fun b64(t: String) = android.util.Base64.encodeToString(t.toByteArray(Charsets.UTF_8),
        android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING)
    internal fun deB64(t: String) = String(android.util.Base64.decode(t, android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING), Charsets.UTF_8)

    /** Lista de uma qualidade (ou do áudio): pedaços cifrados viram endereços do app, sem EXT-X-KEY. */
    fun mediaParaPlayer(ctx: Context, pseudo: String): String {
        val real = deB64(pseudo.removePrefix(PL).substringBefore(".m3u8"))
        val corpo = lista(ctx, real, refPanda) ?: throw IOException("O Panda não entregou a lista da qualidade.")
        val base = URL(real)
        fun abs(u: String) = runCatching { URL(base, u.trim()).toString() }.getOrDefault(u)
        val linhas = corpo.lines()
        // fim de cada arquivo: a maior faixa pedida dele (só ela tem o preenchimento do AES)
        val fimDe = HashMap<String, Long>()
        run {
            var off = HashMap<String, Long>(); var pend: Pair<Long, Long?>? = null
            fun conta(u: String, faixa: Pair<Long, Long?>?) {
                val (len, o) = faixa ?: return
                val ini = o ?: off[u] ?: 0L
                off[u] = ini + len
                fimDe[u] = maxOf(fimDe[u] ?: 0L, ini + len)
            }
            fun br(t: String): Pair<Long, Long?>? = t.split('@').let { p -> p[0].trim().toLongOrNull()?.let { it to p.getOrNull(1)?.trim()?.toLongOrNull() } }
            for (l in linhas) {
                when {
                    l.startsWith("#EXT-X-MAP") -> Regex("URI=\"([^\"]+)\"").find(l)?.groupValues?.get(1)?.let { u ->
                        conta(abs(u), Regex("BYTERANGE=\"([^\"]+)\"").find(l)?.groupValues?.get(1)?.let(::br) ?: return@let) }
                    l.startsWith("#EXT-X-BYTERANGE:") -> pend = br(l.substringAfter(':'))
                    l.isNotBlank() && !l.startsWith("#") -> { conta(abs(l), pend); pend = null }
                }
            }
        }
        var chave: String? = null; var iv: String? = null; var seq = 0L
        val fora = StringBuilder()
        var pendFaixa: String? = null
        fun pedaco(u: String, faixa: String?): String {
            val k = chave ?: return u
            val fim = faixa?.split('@')?.let { p -> val len = p[0].toLongOrNull() ?: 0; p.getOrNull(1)?.toLongOrNull()?.let { it + len } }
            return SEG + b64(u) + "?k=" + b64(k) + "&iv=" + (iv ?: "") + "&sq=$seq" + "&fim=" + (fimDe[u] ?: 0L) +
                (if (fim != null) "&ate=$fim" else "") + "&pl=" + b64(real)
        }
        for (l in linhas) {
            when {
                l.startsWith("#EXT-X-MEDIA-SEQUENCE:") -> { seq = l.substringAfter(':').trim().toLongOrNull() ?: 0L; fora.append(l).append('\n') }
                l.startsWith("#EXT-X-KEY") -> {
                    val m = Regex("METHOD=([A-Z0-9-]+)").find(l)?.groupValues?.get(1)
                    if (m == "AES-128") {
                        chave = Regex("URI=\"([^\"]+)\"").find(l)?.groupValues?.get(1)?.let(::abs)
                        iv = Regex("IV=0[xX]([0-9a-fA-F]+)").find(l)?.groupValues?.get(1)
                    } else if (m == "NONE") { chave = null; iv = null } else fora.append(l).append('\n')
                }
                l.startsWith("#EXT-X-MAP") -> fora.append(l.replace(Regex("URI=\"([^\"]+)\"")) { mm ->
                    "URI=\"${pedaco(abs(mm.groupValues[1]), Regex("BYTERANGE=\"([^\"]+)\"").find(l)?.groupValues?.get(1))}\"" }).append('\n')
                l.startsWith("#EXT-X-BYTERANGE:") -> { pendFaixa = l.substringAfter(':').trim(); fora.append(l).append('\n') }
                l.isNotBlank() && !l.startsWith("#") -> { fora.append(pedaco(abs(l), pendFaixa)).append('\n'); pendFaixa = null; seq++ }
                else -> fora.append(l).append('\n')
            }
        }
        return "data:application/vnd.apple.mpegurl;base64," +
            android.util.Base64.encodeToString(fora.toString().toByteArray(Charsets.UTF_8), android.util.Base64.NO_WRAP)
    }

    private val chaves = ConcurrentHashMap<String, ByteArray>()
    /** Modo de cada chave: true = arquivo cifrado inteiro (cada faixa segue a anterior); false = padrão. */
    private val emCadeia = ConcurrentHashMap<String, Boolean>()
    @Volatile private var avisouModo = false

    private fun bytes(ctx: Context, url: String, ini: Long, fim: Long?): ByteArray {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000; c.readTimeout = 30_000
            cabecalhos(ctx, url).forEach { (k, v) -> c.setRequestProperty(k, v) }
            if (ini > 0 || fim != null) c.setRequestProperty("Range", "bytes=$ini-${fim?.let { it - 1 } ?: ""}")
            val code = c.responseCode
            if (code == 401 || code == 403 || code == 410) throw Recusado(code)
            if (code !in 200..299) throw IOException("Panda: HTTP $code no pedaço do vídeo")
            val b = c.inputStream.use { it.readBytes() }
            // servidor que ignora o Range: recorta aqui
            return if (code == 200 && (ini > 0 || fim != null)) b.copyOfRange(ini.toInt().coerceAtMost(b.size), (fim?.toInt() ?: b.size).coerceAtMost(b.size)) else b
        } finally { c.disconnect() }
    }

    /** O Panda recusou o pedaço ou a chave: a autorização do endereço venceu (ou mudou a rede). */
    private class Recusado(code: Int) : IOException("Panda: HTTP $code no pedaço do vídeo")

    private fun semQ(u: String) = u.substringBefore('?')
    /** Endereço mais novo (com autorização renovada) de cada arquivo/chave, pelo caminho sem a query. */
    private val renovados = ConcurrentHashMap<String, String>()
    private fun atual(u: String) = renovados[semQ(u)] ?: u
    private val ultimaRenovacao = ConcurrentHashMap<String, Long>()
    @Volatile private var avisoRenovacao = 0L

    /**
     * Lê de novo a lista da qualidade (o Panda dá autorizações novas para os pedaços e a chave)
     * e guarda os endereços novos. Uma renovação por lista a cada 5 s: vários pedaços recusados
     * ao mesmo tempo usam a mesma. Devolve se há endereços novos para tentar.
     */
    private fun renovar(ctx: Context, plUrl: String): Boolean = synchronized(ultimaRenovacao) {
        val agora = System.currentTimeMillis()
        if (agora - (ultimaRenovacao[plUrl] ?: 0L) < 5_000) return true   // acabou de renovar: usa o que veio
        val corpo = lista(ctx, plUrl, refPanda) ?: return false
        val base = URL(plUrl)
        var n = 0
        fun guardar(u: String) { runCatching { URL(base, u.trim()).toString() }.getOrNull()?.let { a -> renovados[semQ(a)] = a; n++ } }
        corpo.lines().forEach { l ->
            when {
                l.isBlank() -> Unit
                !l.startsWith("#") -> guardar(l)
                "URI=\"" in l -> Regex("URI=\"([^\"]+)\"").findAll(l).forEach { guardar(it.groupValues[1]) }
            }
        }
        if (n == 0) return false
        ultimaRenovacao[plUrl] = agora
        if (agora - avisoRenovacao > 60_000) { avisoRenovacao = agora; Registro.info(ctx, "Focus", "autorização do vídeo renovada (o Panda recusou um pedaço; troca de rede?)") }
        true
    }

    private fun aes(k: ByteArray, iv: ByteArray, d: ByteArray): ByteArray {
        val c = javax.crypto.Cipher.getInstance("AES/CBC/NoPadding")
        c.init(javax.crypto.Cipher.DECRYPT_MODE, javax.crypto.spec.SecretKeySpec(k, "AES"), javax.crypto.spec.IvParameterSpec(iv))
        return c.doFinal(d, 0, d.size - d.size % 16)
    }

    private fun semPreenchimento(d: ByteArray): ByteArray {
        val n = d.lastOrNull()?.toInt()?.and(0xff) ?: return d
        if (n !in 1..16 || n > d.size) return d
        for (i in d.size - n until d.size) if (d[i].toInt() and 0xff != n) return d
        return d.copyOf(d.size - n)
    }

    /** Começo de uma caixa do MP4 (sinal de que a decifragem deu certo). */
    private fun pareceMp4(d: ByteArray) = d.size >= 8 &&
        String(d, 4, 4, Charsets.ISO_8859_1) in setOf("ftyp", "styp", "moof", "sidx", "moov", "emsg", "prft", "mdat", "free")

    private fun hexIv(h: String?, seq: Long): ByteArray =
        if (!h.isNullOrBlank()) h.padStart(32, '0').takeLast(32).chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        else ByteArray(16).also { for (i in 0 until 8) it[15 - i] = (seq ushr (8 * i)).toByte() }

    /** Abre um pedaço protegido: baixa, decifra e devolve os bytes do vídeo. */
    fun pedacoDecifrado(ctx: Context, pseudo: String, ini: Long, compr: Long): ByteArray {
        val q = android.net.Uri.parse(pseudo)
        return try { decifrar(ctx, q, ini, compr) } catch (e: Recusado) {
            // autorização vencida (ou outra rede): pega endereços novos e tenta uma vez mais, por dentro
            val pl = q.getQueryParameter("pl")?.let(::deB64) ?: throw e
            if (!renovar(ctx, pl)) throw e
            decifrar(ctx, q, ini, compr)
        }
    }

    private fun decifrar(ctx: Context, q: android.net.Uri, ini: Long, compr: Long): ByteArray {
        val url = atual(deB64(q.lastPathSegment ?: throw IOException("Focus: pedaço inválido")))
        val ku = atual(deB64(q.getQueryParameter("k") ?: throw IOException("Focus: pedaço sem chave")))
        val idChave = semQ(ku)
        val iv0 = hexIv(q.getQueryParameter("iv"), q.getQueryParameter("sq")?.toLongOrNull() ?: 0L)
        val fim = if (compr > 0) ini + compr else q.getQueryParameter("ate")?.toLongOrNull()
        val k = chaves[idChave] ?: bytes(ctx, ku, 0, null).also { if (it.size != 16) throw IOException("Panda: chave com ${it.size} bytes"); chaves[idChave] = it }
        val modo = emCadeia[idChave]

        // padrão HLS: cada pedaço cifrado à parte, com o IV da lista e o preenchimento no fim
        fun padrao(): ByteArray = semPreenchimento(aes(k, iv0, bytes(ctx, url, ini, fim)))

        // arquivo cifrado inteiro: os blocos de 16 bytes contam do começo do arquivo; o IV de um
        // bloco é o bloco cifrado anterior. Lê do bloco alinhado (com o anterior junto) e recorta.
        fun cadeia(): ByteArray {
            val alinhado = ini - ini % 16
            val de = if (alinhado >= 16) alinhado - 16 else 0L
            val ate = fim?.let { f -> f + (16 - f % 16) % 16 }
            val b = bytes(ctx, url, de, ate)
            val (iv, cif) = if (alinhado >= 16) b.copyOf(16) to b.copyOfRange(16, b.size) else iv0 to b
            val d = aes(k, iv, cif)
            val desde = (ini - alinhado).toInt()
            val ateR = fim?.let { (it - alinhado).toInt().coerceAtMost(d.size) } ?: d.size
            val r = d.copyOfRange(desde.coerceAtMost(ateR), ateR)
            return if (fim == null) semPreenchimento(r) else r
        }

        if (modo == true) return cadeia()
        if (modo == false) return padrao()
        // ainda não se sabe: o começo do arquivo não decide (os dois jeitos coincidem)
        if (ini < 16) return if (fim != null && fim % 16 != 0L) cadeia() else padrao()
        val c = cadeia()
        if (pareceMp4(c)) {
            emCadeia[idChave] = true
            if (!avisouModo) { avisouModo = true; Registro.info(ctx, "Focus", "vídeo do Panda: arquivo cifrado inteiro (decifrando faixa a faixa)") }
            return c
        }
        val p = padrao()
        if (pareceMp4(p)) emCadeia[idChave] = false
        else if (!avisouModo) { avisouModo = true; Registro.info(ctx, "Focus", "vídeo do Panda: nenhum jeito de decifrar deu um MP4 (faixa $ini)") }
        return p
    }

    /**
     * Para baixar: os pedaços de uma lista (qualidade ou áudio) na ordem, já com a faixa de bytes:
     * (endereço — do app se for protegido —, início, tamanho ou -1). O início vem primeiro (EXT-X-MAP).
     */
    fun pedacos(ctx: Context, listaUrl: String): List<Triple<String, Long, Long>> {
        val data = mediaParaPlayer(ctx, PL + b64(listaUrl) + ".m3u8")
        val txt = String(android.util.Base64.decode(data.substringAfter(','), android.util.Base64.DEFAULT), Charsets.UTF_8)
        val r = ArrayList<Triple<String, Long, Long>>()
        val prox = HashMap<String, Long>()
        var faixa: Pair<Long, Long?>? = null
        fun br(t: String) = t.split('@').let { p -> (p[0].trim().toLongOrNull() ?: -1L) to p.getOrNull(1)?.trim()?.toLongOrNull() }
        for (l in txt.lines()) {
            when {
                l.startsWith("#EXT-X-MAP") -> Regex("URI=\"([^\"]+)\"").find(l)?.groupValues?.get(1)?.let { u ->
                    val f = Regex("BYTERANGE=\"([^\"]+)\"").find(l)?.groupValues?.get(1)?.let(::br)
                    val ini = f?.second ?: 0L
                    r += Triple(u, ini, f?.first ?: -1L)
                    if (f != null) prox[u] = ini + f.first
                }
                l.startsWith("#EXT-X-BYTERANGE:") -> faixa = br(l.substringAfter(':'))
                l.isNotBlank() && !l.startsWith("#") -> {
                    val f = faixa
                    if (f == null) r += Triple(l, 0L, -1L) else {
                        val ini = f.second ?: prox[l] ?: 0L
                        r += Triple(l, ini, f.first); prox[l] = ini + f.first
                    }
                    faixa = null
                }
            }
        }
        return r
    }

    /** Bytes de um pedaço para o download (decifrado se for protegido). */
    fun baixarPedaco(ctx: Context, u: String, ini: Long, compr: Long): ByteArray =
        if (ehPedaco(u)) pedacoDecifrado(ctx, u, ini, compr) else bytes(ctx, u, ini, if (compr > 0) ini + compr else null)

    /** Origem a mandar ao Panda (a que ele aceitou por último; senão, o site do Focus). */
    fun refererPanda(ctx: Context): String {
        if (refPanda == null) refPanda = ctx.getSharedPreferences("focus", Context.MODE_PRIVATE).getString("panda_ref", null)
        return refPanda ?: "$SITE/"
    }

    fun ehHostVideo(host: String) = host.endsWith("pandavideo.com.br") || host.endsWith("pandavideo.com")
}
