package com.meuapp.player

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebSettings
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Lê o formato "turbo-stream" que o site do Qconcursos (React Router) usa nas
 * respostas ".data": uma lista plana em que objetos e listas apontam para outras
 * posições da própria lista. Devolve o conteúdo em JSON comum.
 */
object TurboStream {
    private val ESPECIAIS = setOf(-1, -2, -3, -4, -5, -6, -7)

    fun decodificar(txt: String): Any? {
        val linhas = txt.split('\n').filter { it.isNotBlank() }
        if (linhas.isEmpty()) return null
        val valores = ArrayList<Any?>()
        val primeira = JSONArray(linhas[0])
        for (i in 0 until primeira.length()) valores += primeira.opt(i)
        val prontos = HashMap<Int, Any?>()
        val emConstrucao = HashSet<Int>()
        val promessas = HashMap<String, Any?>()

        fun montar(i: Int): Any? {
            if (i < 0) return if (i in ESPECIAIS) JSONObject.NULL else JSONObject.NULL
            if (i >= valores.size) return JSONObject.NULL
            prontos[i]?.let { return it }
            if (!emConstrucao.add(i)) return "[ciclo]"
            val v = valores[i]
            val r: Any? = when (v) {
                is JSONArray -> {
                    val tipo = if (v.length() > 0) v.opt(0) as? String else null
                    if (tipo != null && tipo.length == 1) when (tipo) {
                        "D" -> v.opt(1)                       // data (milissegundos)
                        "U", "R", "Y", "B" -> v.opt(1)?.toString()
                        "Z" -> montar(v.optInt(1, -5))
                        "N" -> if (v.length() > 1 && v.opt(1) is Number) montar(v.optInt(1)) else JSONObject()
                        "P" -> JSONObject().put("__promessa", v.opt(1)?.toString())
                        "E" -> JSONObject().put("__erro", v.opt(1)?.toString())
                        "S" -> JSONArray().apply { for (k in 1 until v.length()) put(montar(v.optInt(k, -5))) }
                        "M" -> JSONObject().apply {
                            var k = 1
                            while (k + 1 < v.length()) { put(montar(v.optInt(k, -5)).toString(), montar(v.optInt(k + 1, -5))); k += 2 }
                        }
                        else -> JSONArray().apply { for (k in 0 until v.length()) put(v.opt(k)) }
                    } else JSONArray().apply { for (k in 0 until v.length()) put(montar(v.optInt(k, -5))) }
                }
                is JSONObject -> JSONObject().apply {
                    v.keys().forEach { k ->
                        val nome = if (k.startsWith("_")) (k.substring(1).toIntOrNull()?.let { valores.getOrNull(it)?.toString() } ?: k) else k
                        put(nome, montar(v.optInt(k, -5)))
                    }
                }
                else -> v
            }
            emConstrucao.remove(i)
            prontos[i] = r
            return r
        }

        val raiz = montar(0)
        // partes que chegam depois ("P<id>:..."): valores novos no fim da lista
        for (l in linhas.drop(1)) {
            val m = Regex("^P(\\d+):(.*)$", RegexOption.DOT_MATCHES_ALL).find(l) ?: continue
            val corpo = m.groupValues[2].trim()
            val res = runCatching {
                if (corpo.startsWith("[")) {
                    val a = JSONArray(corpo); val ini = valores.size
                    for (k in 0 until a.length()) valores += a.opt(k)
                    montar(ini)
                } else corpo.toIntOrNull()?.let { montar(it) }
            }.getOrNull()
            promessas[m.groupValues[1]] = res
        }
        if (promessas.isEmpty()) return raiz
        return JSONObject().put("raiz", raiz).put("promessas", JSONObject().apply { promessas.forEach { (k, v) -> put(k, v ?: JSONObject.NULL) } })
    }
}

/** Investigação de cursos do Qconcursos (para montar as playlists). */
object QcInvestigacao {
    /** JSON completo decodificado da última investigação (salvo junto com o relatório). */
    var anexo: String? = null

    private val TITULO = listOf("title", "name", "titulo", "nome", "label", "heading")
    private val ID = listOf("id", "node_id", "nodeId", "uuid", "slug", "key", "_id")
    private val TIPO = listOf("type", "tipo", "kind", "__typename", "content_type", "contentType", "node_type", "nodeType", "category", "format", "resource_type")

    fun get(ctx: Context, url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000; c.readTimeout = 40_000
            c.setRequestProperty("User-Agent", runCatching { WebSettings.getDefaultUserAgent(ctx) }.getOrDefault("Mozilla/5.0"))
            c.setRequestProperty("Accept", "*/*")
            CookieManager.getInstance().getCookie(url)?.let { c.setRequestProperty("Cookie", it) }
            if (c.responseCode !in 200..299) throw Exception("HTTP ${c.responseCode}")
            return c.inputStream.use { String(it.readBytes()) }
        } finally { c.disconnect() }
    }

    fun executar(ctx: Context, pagina: String, capturados: List<Pair<String, String>>, midia: List<String>, dom: List<String>): String {
        val sb = StringBuilder()
        sb.append("INVESTIGAÇÃO DO CURSO — QCONCURSOS\n")
        sb.append("Meu Player ").append(versaoApp(ctx)).append(" · ").append(java.util.Date()).append('\n')
        sb.append("Página: ").append(pagina).append("\n\n")

        // 1. dados da página atual (.data) — pedidos de novo, inteiros
        val base = pagina.substringBefore('#').substringBefore('?').trimEnd('/')
        val fontes = ArrayList<Pair<String, String>>()
        val urlData = "$base.data"
        runCatching { get(ctx, urlData) }
            .onSuccess { fontes += urlData to it; sb.append("Dados da página: ").append(urlData).append(" · ").append(it.length / 1024).append(" KB\n") }
            .onFailure { sb.append("Dados da página: falhou (").append(it.message).append("); usando os capturados\n") }
        capturados.filter { (u, _) -> fontes.none { it.first == u } }.takeLast(4).forEach { fontes += it }
        sb.append("Respostas .data capturadas: ").append(capturados.size).append('\n')
        capturados.forEach { (u, t) -> sb.append("  • ").append(u.take(160)).append(" · ").append(t.length / 1024).append(" KB\n") }

        val completo = JSONObject()
        fontes.forEachIndexed { n, (u, t) ->
            val dec = runCatching { TurboStream.decodificar(t) }.getOrElse { e -> sb.append("\n✗ não decodificou ").append(u).append(": ").append(e.message).append('\n'); null }
                ?: return@forEachIndexed
            completo.put(u, dec)
            if (n > 1) return@forEachIndexed   // detalha só as duas principais
            sb.append("\n═══ ").append(if (n == 0) "PÁGINA ATUAL" else "OUTRA RESPOSTA").append(": ").append(u.take(140)).append(" ═══\n")
            sb.append("\n── Estrutura (3 níveis) ──\n")
            estrutura(dec, sb, 0, 3)
            sb.append("\n── Árvore (itens com nome e id) ──\n")
            val linhas = ArrayList<String>()
            arvore(dec, 0, linhas)
            if (linhas.isEmpty()) sb.append("(nenhum)\n")
            linhas.take(450).forEach { sb.append(it).append('\n') }
            if (linhas.size > 450) sb.append("… mais ").append(linhas.size - 450).append(" itens (veja o arquivo .json)\n")
            sb.append("\n── Exemplos de cada tipo de item ──\n")
            exemplos(dec, sb)
            sb.append("\n── Links citados (vídeo/player) ──\n")
            val links = LinkedHashSet<String>()
            links(dec, links)
            if (links.isEmpty()) sb.append("(nenhum)\n") else links.take(60).forEach { sb.append("  ").append(it.take(220)).append('\n') }
        }

        sb.append("\n═══ VÍDEO NA PÁGINA ═══\n")
        sb.append("Elementos (video/source/iframe/plyr):\n")
        if (dom.isEmpty()) sb.append("  (nenhum — abra uma videoaula e deixe tocar uns segundos)\n") else dom.forEach { sb.append("  ").append(it.take(260)).append('\n') }
        sb.append("Pedidos de mídia vistos:\n")
        if (midia.isEmpty()) sb.append("  (nenhum)\n") else midia.distinct().take(80).forEach { sb.append("  ").append(it.take(260)).append('\n') }

        anexo = completo.toString()
        sb.append("\n(O conteúdo completo, decodificado, vai no arquivo .json — toque em Salvar.)\n")
        return sb.toString()
    }

    private fun prev(v: Any?): String = when (v) {
        is JSONObject -> "{${v.length()} chaves}"
        is JSONArray -> "[${v.length()} itens]"
        is String -> "\"" + v.replace("\n", " ").take(90) + (if (v.length > 90) "…" else "") + "\""
        else -> v.toString()
    }

    private fun estrutura(x: Any?, sb: StringBuilder, nivel: Int, max: Int) {
        val pre = "  ".repeat(nivel + 1)
        when (x) {
            is JSONObject -> x.keys().asSequence().take(40).forEach { k ->
                val v = x.opt(k)
                sb.append(pre).append(k).append(" = ").append(prev(v)).append('\n')
                if (nivel + 1 < max) estrutura(v, sb, nivel + 1, max)
            }
            is JSONArray -> if (x.length() > 0) {
                sb.append(pre).append("[0] = ").append(prev(x.opt(0))).append('\n')
                if (nivel + 1 < max) estrutura(x.opt(0), sb, nivel + 1, max)
            }
        }
    }

    private fun primeiro(o: JSONObject, chaves: List<String>): String? =
        chaves.firstNotNullOfOrNull { k -> o.opt(k)?.takeIf { it is String || it is Number }?.toString()?.takeIf { it.isNotBlank() } }

    private fun ehNo(o: JSONObject) = primeiro(o, TITULO) != null && primeiro(o, ID) != null

    private fun extras(o: JSONObject): String {
        val e = ArrayList<String>()
        primeiro(o, TIPO)?.let { e += "tipo=$it" }
        o.keys().forEach { k ->
            val kl = k.lowercase()
            val v = o.opt(k)
            if (v is String || v is Number || v is Boolean) {
                if (kl.contains("dura") || kl.contains("length") || kl.contains("seconds") || kl.contains("tempo") ||
                    kl.contains("video") || kl.contains("watched") || kl.contains("assist") || kl.contains("complet") || kl.contains("progress") || kl.contains("order") || kl.contains("position"))
                    e += "$k=${v.toString().take(60)}"
            }
        }
        return e.joinToString(" · ")
    }

    private fun arvore(x: Any?, nivel: Int, saida: MutableList<String>) {
        when (x) {
            is JSONObject -> {
                val no = ehNo(x)
                if (no) saida += "  ".repeat(nivel) + "• " + primeiro(x, TITULO)!!.replace("\n", " ").take(80) +
                    "  [id=" + primeiro(x, ID) + "]" + extras(x).let { if (it.isEmpty()) "" else "  $it" }
                x.keys().forEach { k -> arvore(x.opt(k), if (no) nivel + 1 else nivel, saida) }
            }
            is JSONArray -> for (i in 0 until x.length()) arvore(x.opt(i), nivel, saida)
        }
    }

    private fun exemplos(raiz: Any?, sb: StringBuilder) {
        val vistos = LinkedHashMap<String, JSONObject>()
        fun andar(x: Any?) {
            when (x) {
                is JSONObject -> {
                    if (ehNo(x)) {
                        val assinatura = (primeiro(x, TIPO) ?: "") + "|" + x.keys().asSequence().sorted().joinToString(",")
                        if (assinatura !in vistos && vistos.size < 14) vistos[assinatura] = x
                    }
                    x.keys().forEach { andar(x.opt(it)) }
                }
                is JSONArray -> for (i in 0 until x.length()) andar(x.opt(i))
            }
        }
        andar(raiz)
        if (vistos.isEmpty()) { sb.append("(nenhum)\n"); return }
        vistos.values.forEach { o ->
            sb.append("\n◆ ").append(primeiro(o, TITULO)!!.take(70)).append('\n')
            o.keys().forEach { k ->
                val v = o.opt(k)
                sb.append("    ").append(k).append(" = ").append(prev(v)).append('\n')
                if (v is JSONObject) v.keys().asSequence().take(14).forEach { k2 -> sb.append("        .").append(k2).append(" = ").append(prev(v.opt(k2))).append('\n') }
                if (v is JSONArray && v.length() > 0 && v.opt(0) is JSONObject) sb.append("        [0] chaves: ")
                    .append((v.opt(0) as JSONObject).keys().asSequence().joinToString(",")).append('\n')
            }
        }
    }

    private val MIDIA = Regex("m3u8|\\.mp4|\\.mpd|vimeo|panda|bunny|b-cdn|mediadelivery|cloudflarestream|videodelivery|youtube|youtu\\.be|jwplayer|wistia|brightcove|player|embed|stream|video", RegexOption.IGNORE_CASE)

    private fun links(x: Any?, saida: MutableSet<String>) {
        when (x) {
            is JSONObject -> x.keys().forEach { links(x.opt(it), saida) }
            is JSONArray -> for (i in 0 until x.length()) links(x.opt(i), saida)
            is String -> if (x.startsWith("http") && MIDIA.containsMatchIn(x) && !x.contains("alfheim-assets")) saida += x
        }
    }
}

/**
 * Cursos do Qconcursos (elite.qconcursos.com) como playlists:
 *  - índice: /cursos/{curso}/central-de-preparacao.data → disciplinas (capítulos) →
 *    assuntos (seções) → vídeos (os repetidos entre assuntos aparecem uma vez só);
 *  - vídeo: /cursos/{curso}/videoaulas/{id}.data → código do vídeo no servidor
 *    proteus.grupoq.io → lista HLS "levels.m3u8" (o player do app toca e mede a duração).
 */
object Qc {
    const val SITE = "https://elite.qconcursos.com"
    private const val PROTEUS = "https://proteus.grupoq.io/videos/"
    private val UUID_RX = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")

    fun eh(slug: String) = slug.startsWith("qc-")
    fun curso(slug: String) = slug.removePrefix("qc-")

    /** Cabeçalhos para o site e para o servidor de vídeo (login pelos cookies do app). */
    fun cabecalhos(ctx: Context, url: String, ua: String?): Map<String, String> {
        val m = LinkedHashMap<String, String>()
        m["Origin"] = SITE
        m["Referer"] = "$SITE/"
        m["User-Agent"] = ua ?: runCatching { WebSettings.getDefaultUserAgent(ctx) }.getOrDefault("Mozilla/5.0")
        CookieManager.getInstance().getCookie(url)?.let { m["Cookie"] = it }
        return m
    }

    private fun get(ctx: Context, url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000; c.readTimeout = 40_000
            CursoApi.cabecalhosPara(ctx, url).forEach { (k, v) -> c.setRequestProperty(k, v) }
            c.setRequestProperty("Accept", "*/*")
            val code = c.responseCode
            if (code == 401 || code == 403) throw SemLogin("O Qconcursos pediu login de novo (HTTP $code).")
            if (code !in 200..299) throw java.io.IOException("HTTP $code")
            return c.inputStream.use { String(it.readBytes()) }
        } finally { c.disconnect() }
    }

    private fun pasta(ctx: Context, slug: String) = java.io.File(java.io.File(ctx.filesDir, "cursos"), slug).apply { mkdirs() }
    private fun gravar(f: java.io.File, t: String) { val tmp = java.io.File(f.path + ".tmp"); tmp.writeText(t); tmp.renameTo(f) }

    // ---------------------------------------------------------------- índice

    /** Árvore compacta guardada: disciplinas → assuntos → vídeos. */
    private fun arvore(ctx: Context, slug: String, atualizar: Boolean): JSONObject {
        val f = java.io.File(pasta(ctx, slug), "indice.json")
        if (!atualizar && f.exists()) runCatching { return JSONObject(f.readText()) }
        val c = curso(slug)
        val dec = TurboStream.decodificar(get(ctx, "$SITE/cursos/$c/central-de-preparacao.data"))
            ?: throw java.io.IOException("Resposta vazia do Qconcursos")
        val disciplinas = acharDisciplinas(dec) ?: throw java.io.IOException("Não encontrei as disciplinas do curso")
        val saida = JSONArray()
        for (i in 0 until disciplinas.length()) {
            val d = disciplinas.optJSONObject(i) ?: continue
            val vistos = HashSet<String>()
            val assuntos = JSONArray()
            // vídeos ligados direto à disciplina
            val diretos = JSONArray().also { videosDe(d, it, vistos) }
            if (diretos.length() > 0) assuntos.put(JSONObject().put("id", d.optString("id")).put("t", d.optString("title")).put("v", diretos))
            val filhos = d.optJSONArray("children") ?: JSONArray()
            for (j in 0 until filhos.length()) {
                val a = filhos.optJSONObject(j) ?: continue
                val vs = JSONArray()
                juntar(a, vs, vistos)
                if (vs.length() > 0) assuntos.put(JSONObject().put("id", a.optString("id")).put("t", a.optString("title").trim()).put("v", vs))
            }
            if (assuntos.length() > 0) saida.put(JSONObject().put("id", d.optString("id")).put("t", d.optString("title").trim()).put("a", assuntos))
        }
        val o = JSONObject().put("nome", nomeDoCurso(dec, c)).put("d", saida)
        gravar(f, o.toString())
        return o
    }

    /** A lista de disciplinas: a maior lista de itens {title, children/contents} com vídeos. */
    private fun acharDisciplinas(raiz: Any?): JSONArray? {
        var melhor: JSONArray? = null; var melhorN = 0
        fun contar(x: Any?): Int = when (x) {
            is JSONObject -> (if (x.optString("kind") == "video") 1 else 0) + x.keys().asSequence().sumOf { contar(x.opt(it)) }
            is JSONArray -> (0 until x.length()).sumOf { contar(x.opt(it)) }
            else -> 0
        }
        fun andar(x: Any?) {
            when (x) {
                is JSONArray -> {
                    val objs = (0 until x.length()).mapNotNull { x.optJSONObject(it) }
                    if (objs.isNotEmpty() && objs.all { it.has("title") && (it.has("children") || it.has("contents")) }) {
                        val n = contar(x)
                        if (n > melhorN) { melhorN = n; melhor = x }
                    }
                    objs.forEach { andar(it) }
                }
                is JSONObject -> x.keys().forEach { andar(x.opt(it)) }
            }
        }
        andar(raiz)
        return melhor
    }

    /** Vídeos de um nó (em ordem) e depois dos filhos, sem repetir. */
    private fun juntar(no: JSONObject, saida: JSONArray, vistos: MutableSet<String>) {
        videosDe(no, saida, vistos)
        val filhos = no.optJSONArray("children") ?: return
        for (i in 0 until filhos.length()) filhos.optJSONObject(i)?.let { juntar(it, saida, vistos) }
    }

    private fun videosDe(no: JSONObject, saida: JSONArray, vistos: MutableSet<String>) {
        val cs = no.optJSONArray("contents") ?: return
        val lista = (0 until cs.length()).mapNotNull { cs.optJSONObject(it) }
            .filter { it.optString("kind") == "video" }
            .sortedBy { it.optInt("order", 0) }
        lista.forEach { v ->
            val id = v.optString("id")
            if (id.isNotBlank() && vistos.add(id)) saida.put(JSONObject().put("id", id).put("t", v.optString("name").trim()))
        }
    }

    private fun nomeDoCurso(dec: Any?, curso: String): String {
        var achado: String? = null
        fun andar(x: Any?) {
            if (achado != null) return
            when (x) {
                is JSONObject -> {
                    if (x.optString("slug") == curso) (x.optString("title").ifBlank { x.optString("name") }).takeIf { it.isNotBlank() }?.let { achado = it; return }
                    x.keys().forEach { andar(x.opt(it)) }
                }
                is JSONArray -> for (i in 0 until x.length()) andar(x.opt(i))
            }
        }
        andar(dec)
        return achado ?: curso.replace(Regex("-\\d+$"), "").split('-')
            .joinToString(" ") { p -> p.replaceFirstChar { it.uppercase() } }
    }

    fun indice(ctx: Context, slug: String, atualizar: Boolean): IndiceCurso {
        val a = arvore(ctx, slug, atualizar)
        val ds = a.optJSONArray("d") ?: JSONArray()
        val caps = (0 until ds.length()).mapNotNull { i ->
            val d = ds.optJSONObject(i) ?: return@mapNotNull null
            val assuntos = d.optJSONArray("a") ?: JSONArray()
            val itens = (0 until assuntos.length()).map { j -> assuntos.getJSONObject(j).let { it.getString("id") to it.optString("t") } }
            val n = (0 until assuntos.length()).sumOf { j -> assuntos.getJSONObject(j).optJSONArray("v")?.length() ?: 0 }
            CapituloCurso(d.getString("id"), d.optString("t").ifBlank { "Disciplina ${i + 1}" }, i, itens, itens.map { it.first }.toSet(),
                emptyMap(), 0, "$n ${if (n == 1) "vídeo" else "vídeos"} · ${itens.size} ${if (itens.size == 1) "assunto" else "assuntos"}")
        }
        val nome = a.optString("nome")
        CursoApi.registrarCurso(ctx, slug, nome)
        return IndiceCurso(slug, curso(slug), nome, caps)
    }

    // ---------------------------------------------------------------- vídeos

    private fun cacheVideos(ctx: Context, slug: String) = java.io.File(pasta(ctx, slug), "videos.json")

    /**
     * Seções (assuntos) do capítulo com os vídeos. Os endereços já descobertos ficam
     * guardados; os que faltam são buscados ([rede] = pode usar a internet).
     */
    fun secoes(ctx: Context, slug: String, cap: CapituloCurso, rede: Boolean, atualizar: Boolean,
               progresso: (Int, Int) -> Unit, log: StringBuilder): List<Secao> {
        val a = arvore(ctx, slug, false)
        val d = (0 until (a.optJSONArray("d")?.length() ?: 0)).mapNotNull { a.getJSONArray("d").optJSONObject(it) }
            .firstOrNull { it.optString("id") == cap.chapterId } ?: return emptyList()
        val assuntos = d.optJSONArray("a") ?: JSONArray()
        val cache = synchronized(this) { runCatching { JSONObject(cacheVideos(ctx, slug).readText()) }.getOrElse { JSONObject() } }
        val todos = (0 until assuntos.length()).flatMap { i ->
            val vs = assuntos.getJSONObject(i).optJSONArray("v") ?: JSONArray()
            (0 until vs.length()).map { vs.getJSONObject(it).getString("id") }
        }
        val faltam = if (!rede) emptyList() else todos.filter { atualizar || !cache.has(it) }
        log.append("Qconcursos · ${todos.size} vídeos · guardados: ${todos.count { cache.has(it) }} · a buscar: ${faltam.size}\n")
        if (faltam.isNotEmpty()) {
            val feitos = java.util.concurrent.atomic.AtomicInteger(0)
            val erros = java.util.concurrent.ConcurrentHashMap<String, String>()
            var semLogin: SemLogin? = null
            val pool = java.util.concurrent.Executors.newFixedThreadPool(6)
            try {
                pool.invokeAll(faltam.map { id ->
                    java.util.concurrent.Callable {
                        try {
                            val (u, dur) = resolver(ctx, slug, id)
                            synchronized(cache) { cache.put(id, JSONObject().put("u", u).put("d", dur)) }
                        } catch (e: SemLogin) { semLogin = e; erros[id] = e.message ?: "sem login" }
                        catch (e: Exception) { erros[id] = "${e.javaClass.simpleName}: ${e.message}" }
                        progresso(feitos.incrementAndGet(), faltam.size)
                    }
                }, 10, java.util.concurrent.TimeUnit.MINUTES)
            } finally { pool.shutdownNow() }
            synchronized(this) { gravar(cacheVideos(ctx, slug), cache.toString()) }
            if (erros.isNotEmpty()) {
                log.append("Falharam ${erros.size}:\n")
                erros.entries.take(10).forEach { (k, v) -> log.append("  • $k: $v\n") }
            }
            if (cache.length() == 0) semLogin?.let { throw it }
        }
        return (0 until assuntos.length()).mapNotNull { i ->
            val s = assuntos.getJSONObject(i)
            val vs = s.optJSONArray("v") ?: JSONArray()
            val videos = (0 until vs.length()).mapNotNull { j ->
                val v = vs.getJSONObject(j)
                val c = cache.optJSONObject(v.getString("id")) ?: return@mapNotNull null
                VideoAula("qc-" + v.getString("id"), v.optString("t"), c.getString("u"), c.optInt("d"), 0L, null)
            }
            Secao(s.getString("id"), s.optString("t"), videos).takeIf { videos.isNotEmpty() }
        }
    }

    /** Endereço HLS e duração (s) de uma videoaula. */
    private fun resolver(ctx: Context, slug: String, conteudo: String): Pair<String, Int> {
        val dec = TurboStream.decodificar(get(ctx, "$SITE/cursos/${curso(slug)}/videoaulas/$conteudo.data"))
        val textos = ArrayList<Pair<String, String>>()   // (chave, valor) de todo o conteúdo
        val numeros = ArrayList<Pair<String, Double>>()
        fun andar(x: Any?, chave: String) {
            when (x) {
                is JSONObject -> x.keys().forEach { k ->
                    if (UUID_RX.matches(k)) textos += "__chave" to k     // objetos indexados pelo código do vídeo
                    andar(x.opt(k), k)
                }
                is JSONArray -> for (i in 0 until x.length()) andar(x.opt(i), chave)
                is String -> textos += chave to x
                is Number -> numeros += chave to x.toDouble()
            }
        }
        andar(dec, "")
        // 1) link do servidor de vídeo citado nos dados
        var url = textos.firstNotNullOfOrNull { (_, v) ->
            Regex("proteus\\.grupoq\\.io/videos/([0-9a-f-]{36})").find(v)?.groupValues?.get(1)?.let { "$PROTEUS$it/levels.m3u8" }
        } ?: textos.firstOrNull { (_, v) -> v.startsWith("http") && v.substringBefore('?').endsWith(".m3u8") }?.second
        // 2) senão, testa os códigos citados (os de nome "video/media/…" primeiro)
        if (url == null) {
            val prior = Regex("video|media|file|hash|extern|source|stream|asset|uuid|proteus|player|chave", RegexOption.IGNORE_CASE)
            val cands = textos.filter { (_, v) -> UUID_RX.matches(v) && v != conteudo }
                .sortedByDescending { (k, _) -> if (prior.containsMatchIn(k)) 1 else 0 }
                .map { it.second }.distinct().take(8)
            for (u in cands) {
                val teste = "$PROTEUS$u/levels.m3u8"
                if (runCatching { get(ctx, teste).trimStart().startsWith("#EXTM3U") }.getOrDefault(false)) { url = teste; break }
            }
        }
        url ?: throw java.io.IOException("não achei o vídeo nos dados da aula")
        // duração: informada pelo site ou medida na lista HLS
        var dur = numeros.firstOrNull { (k, v) -> v > 0 && Regex("^(duration|durationInSeconds|duration_in_seconds|videoDuration|lengthInSeconds|seconds)$", RegexOption.IGNORE_CASE).matches(k) }
            ?.second?.let { if (it > 36_000) it / 1000 else it }?.toInt() ?: 0
        if (dur <= 0) dur = runCatching { duracaoHls(ctx, url) }.getOrDefault(0)
        return url to dur
    }

    /** Soma a duração dos pedaços da primeira qualidade da lista HLS. */
    private fun duracaoHls(ctx: Context, master: String): Int {
        val m = get(ctx, master)
        val linhas = m.lines()
        if (linhas.any { it.startsWith("#EXTINF") }) return soma(m)
        val i = linhas.indexOfFirst { it.startsWith("#EXT-X-STREAM-INF") }
        val rel = linhas.drop(i + 1).firstOrNull { it.isNotBlank() && !it.startsWith("#") } ?: return 0
        return soma(get(ctx, URL(URL(master), rel.trim()).toString()))
    }

    private fun soma(m3u8: String) = m3u8.lines().filter { it.startsWith("#EXTINF:") }
        .sumOf { it.removePrefix("#EXTINF:").substringBefore(',').toDoubleOrNull() ?: 0.0 }.toInt()
}
