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
 * Cursos do Qconcursos (elite.qconcursos.com) como playlists.
 *
 * Índice: /cursos/{curso}/central-de-preparacao.data → disciplinas → assuntos →
 * subtópicos → vídeos. Disciplinas pequenas viram um capítulo (seções = assuntos);
 * as grandes (mais de 150 vídeos) viram um capítulo por assunto (seções = subtópicos).
 *
 * Vídeos: o endereço só aparece na página de uma "aula" (/videoaulas/{aula}), que
 * traz os vídeos dela com o link HLS (deliveryM3u8Url). O app percorre as aulas do
 * curso (cada página aponta para as outras), guarda id do vídeo → link, e para assim
 * que achar todos os vídeos do capítulo aberto. Tudo fica guardado no aparelho.
 */
object Qc {
    const val SITE = "https://elite.qconcursos.com"
    private const val ROTA_AULA = "features/courses/courses.track.route"
    private val UUID_RX = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
    private const val GRANDE = 150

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

    private class NaoAchado : java.io.IOException("não encontrado")

    private fun get(ctx: Context, url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000; c.readTimeout = 40_000
            CursoApi.cabecalhosPara(ctx, url).forEach { (k, v) -> c.setRequestProperty(k, v) }
            c.setRequestProperty("Accept", "*/*")
            val code = c.responseCode
            if (code == 401 || code == 403) throw SemLogin("O Qconcursos pediu login de novo (HTTP $code).")
            if (code == 404) throw NaoAchado()
            if (code !in 200..299) throw java.io.IOException("HTTP $code")
            return c.inputStream.use { String(it.readBytes()) }
        } finally { c.disconnect() }
    }

    private fun pasta(ctx: Context, slug: String) = java.io.File(java.io.File(ctx.filesDir, "cursos"), slug).apply { mkdirs() }
    private fun gravar(f: java.io.File, t: String) { val tmp = java.io.File(f.path + ".tmp"); tmp.writeText(t); tmp.renameTo(f) }
    private fun lerJson(f: java.io.File) = runCatching { JSONObject(f.readText()) }.getOrElse { JSONObject() }

    // ---------------------------------------------------------------- aulas conhecidas

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("qc", Context.MODE_PRIVATE)

    /** Guarda uma aula aberta no site (ponto de partida para achar os vídeos). */
    fun anotarAula(ctx: Context, slug: String, aula: String) {
        val k = "aulas_$slug"
        val atual = prefs(ctx).getStringSet(k, emptySet())!!
        if (aula !in atual) prefs(ctx).edit().putStringSet(k, atual + aula).apply()
    }

    // ---------------------------------------------------------------- índice

    private fun arvore(ctx: Context, slug: String, atualizar: Boolean): JSONObject {
        val f = java.io.File(pasta(ctx, slug), "indice_qc2.json")
        if (!atualizar && f.exists()) runCatching { return JSONObject(f.readText()) }
        val c = curso(slug)
        val dec = TurboStream.decodificar(get(ctx, "$SITE/cursos/$c/central-de-preparacao.data"))
            ?: throw java.io.IOException("Resposta vazia do Qconcursos")
        val disciplinas = acharDisciplinas(dec) ?: throw java.io.IOException("Não encontrei as disciplinas do curso")
        val caps = JSONArray()
        val todosVideos = HashSet<String>()
        for (i in 0 until disciplinas.length()) {
            val d = disciplinas.optJSONObject(i) ?: continue
            val nomeD = d.optString("title").trim()
            val filhos = (0 until (d.optJSONArray("children")?.length() ?: 0)).mapNotNull { d.getJSONArray("children").optJSONObject(it) }
            val total = HashSet<String>().also { juntarIds(d, it) }
            todosVideos += total
            if (total.size > GRANDE && filhos.isNotEmpty()) {
                // disciplina grande: um capítulo por assunto (seções = subtópicos)
                filhos.forEach { a ->
                    val vistos = HashSet<String>()
                    val secoes = JSONArray()
                    val diretos = JSONArray().also { videosDe(a, it, vistos) }
                    if (diretos.length() > 0) secoes.put(secao(a.optString("id"), a.optString("title"), diretos))
                    (0 until (a.optJSONArray("children")?.length() ?: 0)).mapNotNull { a.getJSONArray("children").optJSONObject(it) }.forEach { s ->
                        val vs = JSONArray(); juntar(s, vs, vistos)
                        if (vs.length() > 0) secoes.put(secao(s.optString("id"), s.optString("title"), vs))
                    }
                    if (secoes.length() > 0) caps.put(JSONObject().put("id", a.optString("id")).put("t", a.optString("title").trim().replaceFirstChar { it.uppercase() })
                        .put("de", nomeD).put("s", secoes))
                }
            } else {
                val vistos = HashSet<String>()
                val secoes = JSONArray()
                val diretos = JSONArray().also { videosDe(d, it, vistos) }
                if (diretos.length() > 0) secoes.put(secao(d.optString("id"), nomeD, diretos))
                filhos.forEach { a ->
                    val vs = JSONArray(); juntar(a, vs, vistos)
                    if (vs.length() > 0) secoes.put(secao(a.optString("id"), a.optString("title"), vs))
                }
                if (secoes.length() > 0) caps.put(JSONObject().put("id", d.optString("id")).put("t", nomeD).put("de", "").put("s", secoes))
            }
        }
        // pontos de partida para achar as aulas: links /videoaulas/{id} citados na central
        val sementes = JSONArray()
        textos(dec).forEach { t -> Regex("/videoaulas/(${UUID_RX.pattern})").findAll(t).forEach { sementes.put(it.groupValues[1]) } }
        itensDeAula(dec, todosVideos).forEach { sementes.put(it) }
        val o = JSONObject().put("nome", nomeDoCurso(dec, c)).put("caps", caps).put("sementes", sementes)
            .put("videos", JSONArray(todosVideos.toList()))
        gravar(f, o.toString())
        return o
    }

    /**
     * Prováveis aulas citadas nos dados: objetos {id, name} com código no formato do
     * site e sem "kind"/"title"/"children" (vídeos têm kind; disciplinas têm title).
     */
    private fun itensDeAula(dec: Any?, excluir: Set<String>): LinkedHashSet<String> {
        val r = LinkedHashSet<String>()
        fun andar(x: Any?) {
            when (x) {
                is JSONObject -> {
                    val id = x.opt("id") as? String
                    if (id != null && UUID_RX.matches(id) && x.opt("name") is String && !x.has("kind") && !x.has("title") &&
                        !x.has("children") && !x.has("contents") && id !in excluir) r += id
                    x.optJSONObject("class")?.optString("id")?.takeIf { UUID_RX.matches(it) }?.let { r += it }
                    x.keys().forEach { andar(x.opt(it)) }
                }
                is JSONArray -> for (i in 0 until x.length()) andar(x.opt(i))
                is String -> Regex("/videoaulas/(${UUID_RX.pattern})").findAll(x).forEach { r += it.groupValues[1] }
            }
        }
        andar(dec)
        return r
    }

    private fun secao(id: String, t: String, v: JSONArray) =
        JSONObject().put("id", id).put("t", t.trim().replaceFirstChar { it.uppercase() }).put("v", v)

    private fun textos(x: Any?): List<String> {
        val r = ArrayList<String>()
        fun andar(y: Any?) { when (y) {
            is JSONObject -> y.keys().forEach { andar(y.opt(it)) }
            is JSONArray -> for (i in 0 until y.length()) andar(y.opt(i))
            is String -> r += y
        } }
        andar(x); return r
    }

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

    private fun juntarIds(no: JSONObject, saida: MutableSet<String>) {
        val cs = no.optJSONArray("contents")
        if (cs != null) for (i in 0 until cs.length()) cs.optJSONObject(i)?.takeIf { it.optString("kind") == "video" }?.optString("id")?.let { saida += it }
        val f = no.optJSONArray("children") ?: return
        for (i in 0 until f.length()) f.optJSONObject(i)?.let { juntarIds(it, saida) }
    }

    private fun juntar(no: JSONObject, saida: JSONArray, vistos: MutableSet<String>) {
        videosDe(no, saida, vistos)
        val filhos = no.optJSONArray("children") ?: return
        for (i in 0 until filhos.length()) filhos.optJSONObject(i)?.let { juntar(it, saida, vistos) }
    }

    private fun videosDe(no: JSONObject, saida: JSONArray, vistos: MutableSet<String>) {
        val cs = no.optJSONArray("contents") ?: return
        (0 until cs.length()).mapNotNull { cs.optJSONObject(it) }
            .filter { it.optString("kind") == "video" }
            .sortedBy { it.optInt("order", 0) }
            .forEach { v ->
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
                    if (x.optString("slug") == curso) (x.optString("name").ifBlank { x.optString("title") }).takeIf { it.isNotBlank() }?.let { achado = it; return }
                    x.keys().forEach { andar(x.opt(it)) }
                }
                is JSONArray -> for (i in 0 until x.length()) andar(x.opt(i))
            }
        }
        andar(dec)
        return achado ?: curso.replace(Regex("-\\d+$"), "").split('-').joinToString(" ") { p -> p.replaceFirstChar { it.uppercase() } }
    }

    fun indice(ctx: Context, slug: String, atualizar: Boolean): IndiceCurso {
        val a = arvore(ctx, slug, atualizar)
        val cs = a.optJSONArray("caps") ?: JSONArray()
        val caps = (0 until cs.length()).mapNotNull { i ->
            val c = cs.optJSONObject(i) ?: return@mapNotNull null
            val secoes = c.optJSONArray("s") ?: JSONArray()
            val itens = (0 until secoes.length()).map { j -> secoes.getJSONObject(j).let { it.getString("id") to it.optString("t") } }
            val n = (0 until secoes.length()).sumOf { j -> secoes.getJSONObject(j).optJSONArray("v")?.length() ?: 0 }
            val de = c.optString("de")
            CapituloCurso(c.getString("id"), c.optString("t").ifBlank { "Capítulo ${i + 1}" }, i, itens, itens.map { it.first }.toSet(),
                emptyMap(), 0, (if (de.isNotBlank()) "$de · " else "") + "$n ${if (n == 1) "vídeo" else "vídeos"}")
        }
        val nome = a.optString("nome")
        CursoApi.registrarCurso(ctx, slug, nome)
        return IndiceCurso(slug, curso(slug), nome, caps)
    }

    // ---------------------------------------------------------------- vídeos

    private fun cacheVideos(ctx: Context, slug: String) = java.io.File(pasta(ctx, slug), "videos_qc.json")
    private fun cacheAulas(ctx: Context, slug: String) = java.io.File(pasta(ctx, slug), "aulas_qc2.json")

    /** Lê uma página de aula: vídeos (id → link e nome) e outras aulas citadas; null se não for aula. */
    private fun lerAula(ctx: Context, slug: String, aula: String, videosDoCurso: Set<String>): Pair<List<JSONObject>, Set<String>>? {
        val base = "$SITE/cursos/${curso(slug)}/videoaulas/$aula.data"
        val txt = try { get(ctx, "$base?_routes=$ROTA_AULA") } catch (e: NaoAchado) { return null }
            catch (e: SemLogin) { throw e } catch (e: Exception) { get(ctx, base) }
        val dec = TurboStream.decodificar(txt) ?: return null
        // a página precisa ser da aula pedida (o site devolve a página genérica para códigos que não são aula)
        var ehAula = false
        fun conferir(x: Any?) {
            if (ehAula) return
            when (x) {
                is JSONObject -> { if (x.optJSONObject("class")?.optString("id") == aula) { ehAula = true; return }; x.keys().forEach { conferir(x.opt(it)) } }
                is JSONArray -> for (i in 0 until x.length()) conferir(x.opt(i))
            }
        }
        conferir(dec)
        if (!ehAula) return null
        val videos = ArrayList<JSONObject>()
        val refs = HashSet<String>()
        fun andar(x: Any?) {
            when (x) {
                is JSONObject -> {
                    val m3u8 = x.optString("deliveryM3u8Url")
                    if (x.optString("kind") == "video" && m3u8.startsWith("http")) {
                        videos += JSONObject().put("id", x.optString("id")).put("u", m3u8).put("t", x.optString("name").trim())
                        x.optString("reference").takeIf { it.isNotBlank() }?.let { refs += it }
                    }
                    x.keys().forEach { andar(x.opt(it)) }
                }
                is JSONArray -> for (i in 0 until x.length()) andar(x.opt(i))
            }
        }
        andar(dec)
        val ids = videos.map { it.optString("id") }.toSet()
        val outras = itensDeAula(dec, videosDoCurso + ids + refs)
        outras.remove(aula)
        return videos to outras
    }

    /**
     * Garante o link de todos os vídeos em [alvo]: percorre as aulas do curso (as já
     * visitadas não são lidas de novo) até achar todos ou acabarem as aulas.
     */
    private fun buscarLinks(ctx: Context, slug: String, alvo: List<Pair<String, String>>, cache: JSONObject,
                            progresso: (Int, Int) -> Unit, log: StringBuilder) {
        val a = arvore(ctx, slug, false)
        val videosDoCurso = HashSet<String>().apply { a.optJSONArray("videos")?.let { v -> for (i in 0 until v.length()) add(v.getString(i)) } }
        val aulas = lerJson(cacheAulas(ctx, slug))           // aula → {lidas: true, outras: [...]}
        val porNome = HashMap<String, String>()               // nome normalizado → id do vídeo (para casar quando o id difere)
        fun norm(t: String) = t.lowercase().replace(Regex("[^a-z0-9à-ú]+"), " ").trim()
        val falta = { alvo.count { (id, _) -> !cache.has(id) } }
        val fila = ArrayDeque<String>()
        // ordem: aulas citadas e ainda não lidas, depois as abertas no site, depois as da central
        aulas.keys().forEach { k -> aulas.optJSONObject(k)?.optJSONArray("outras")?.let { o -> for (i in 0 until o.length()) o.getString(i).let { if (!aulas.has(it)) fila += it } } }
        prefs(ctx).getStringSet("aulas_$slug", emptySet())!!.forEach { if (!aulas.has(it)) fila += it }
        a.optJSONArray("sementes")?.let { s -> for (i in 0 until s.length()) s.getString(i).let { if (!aulas.has(it)) fila += it } }
        if (fila.isEmpty() && aulas.length() == 0) throw java.io.IOException("Abra uma videoaula deste curso no site uma vez (pela aba Site) para o app achar os vídeos.")
        // vídeos já vistos em aulas lidas antes, mas guardados com outro id
        cache.keys().forEach { k -> cache.optJSONObject(k)?.optString("t")?.takeIf { it.isNotBlank() }?.let { porNome[norm(it)] = k } }
        fun casarPorNome() {
            alvo.forEach { (id, t) ->
                if (cache.has(id)) return@forEach
                porNome[norm(t)]?.let { outro -> cache.optJSONObject(outro)?.let { cache.put(id, JSONObject(it.toString())) } }
            }
        }
        casarPorNome()
        val total = alvo.size
        progresso(total - falta(), total)
        var lidas = 0; var validas = 0; var naoAulas = 0
        val vistas = HashSet<String>()
        while (falta() > 0 && fila.isNotEmpty() && lidas < 150) {
            // lê até 6 aulas ao mesmo tempo
            val lote = ArrayList<String>()
            while (lote.size < 6 && fila.isNotEmpty()) fila.removeFirst().let { if (vistas.add(it) && !aulas.has(it)) lote += it }
            if (lote.isEmpty()) continue
            val pool = java.util.concurrent.Executors.newFixedThreadPool(lote.size)
            val res = try {
                pool.invokeAll(lote.map { aula -> java.util.concurrent.Callable { aula to runCatching { lerAula(ctx, slug, aula, videosDoCurso) } } })
                    .map { it.get() }
            } finally { pool.shutdownNow() }
            for ((aula, r) in res) {
                lidas++
                r.exceptionOrNull()?.let { e -> if (e is SemLogin) throw e; log.append("  aula $aula: ${e.message}\n") }
                val ok = r.getOrNull()
                if (ok == null) { naoAulas++; aulas.put(aula, JSONObject().put("lida", true).put("aula", false)); continue }
                validas++
                aulas.put(aula, JSONObject().put("lida", true).put("aula", true).put("outras", JSONArray(ok.second.toList())))
                ok.first.forEach { v ->
                    val id = v.optString("id")
                    if (!cache.has(id)) cache.put(id, JSONObject().put("u", v.optString("u")).put("t", v.optString("t")).put("d", 0))
                    porNome[norm(v.optString("t"))] = id
                }
                ok.second.forEach { if (!aulas.has(it) && it !in vistas) fila += it }
            }
            casarPorNome()
            progresso(total - falta(), total)
        }
        log.append("Páginas lidas agora: $lidas (aulas: $validas · não eram aula: $naoAulas) · aulas conhecidas: ${aulas.length()} · na fila: ${fila.size} · vídeos sem link: ${falta()}\n")
        gravar(cacheAulas(ctx, slug), aulas.toString())
    }

    /** Mede a duração (segundos) dos vídeos que ainda não têm. */
    private fun medirDuracoes(ctx: Context, ids: List<String>, cache: JSONObject) {
        val faltam = ids.filter { cache.optJSONObject(it)?.optInt("d", 0) == 0 }
        if (faltam.isEmpty()) return
        val pool = java.util.concurrent.Executors.newFixedThreadPool(6)
        try {
            pool.invokeAll(faltam.map { id -> java.util.concurrent.Callable {
                val o = synchronized(cache) { cache.optJSONObject(id) } ?: return@Callable
                runCatching { duracaoHls(ctx, o.getString("u")) }.getOrNull()?.takeIf { it > 0 }?.let { d -> synchronized(cache) { o.put("d", d) } }
            } }, 5, java.util.concurrent.TimeUnit.MINUTES)
        } finally { pool.shutdownNow() }
    }

    /**
     * Seções do capítulo com os vídeos. [rede] = pode usar a internet para achar
     * links e durações que faltam; sem rede usa só o que já está guardado.
     */
    fun secoes(ctx: Context, slug: String, cap: CapituloCurso, rede: Boolean, atualizar: Boolean,
               progresso: (Int, Int) -> Unit, log: StringBuilder): List<Secao> {
        val a = arvore(ctx, slug, false)
        val c = (0 until (a.optJSONArray("caps")?.length() ?: 0)).mapNotNull { a.getJSONArray("caps").optJSONObject(it) }
            .firstOrNull { it.optString("id") == cap.chapterId } ?: return emptyList()
        val secoes = c.optJSONArray("s") ?: JSONArray()
        val alvo = (0 until secoes.length()).flatMap { i ->
            val vs = secoes.getJSONObject(i).optJSONArray("v") ?: JSONArray()
            (0 until vs.length()).map { vs.getJSONObject(it).let { v -> v.getString("id") to v.optString("t") } }
        }
        val cache = synchronized(this) { lerJson(cacheVideos(ctx, slug)) }
        if (atualizar) alvo.forEach { (id, _) -> cache.remove(id) }
        log.append("Qconcursos · ${alvo.size} vídeos · com link guardado: ${alvo.count { cache.has(it.first) }}\n")
        if (rede) {
            try {
                if (alvo.any { !cache.has(it.first) }) buscarLinks(ctx, slug, alvo, cache, progresso, log)
                medirDuracoes(ctx, alvo.map { it.first }.filter { cache.has(it) }, cache)
            } finally {
                synchronized(this) { gravar(cacheVideos(ctx, slug), cache.toString()) }
            }
        }
        val sem = alvo.filter { !cache.has(it.first) }
        if (sem.isNotEmpty()) {
            log.append("Sem link (${sem.size}):\n")
            sem.take(10).forEach { (id, t) -> log.append("  • $t [$id]\n") }
        }
        return (0 until secoes.length()).mapNotNull { i ->
            val s = secoes.getJSONObject(i)
            val vs = s.optJSONArray("v") ?: JSONArray()
            val videos = (0 until vs.length()).mapNotNull { j ->
                val v = vs.getJSONObject(j)
                val x = cache.optJSONObject(v.getString("id")) ?: return@mapNotNull null
                VideoAula("qc-" + v.getString("id"), v.optString("t"), x.getString("u"), x.optInt("d"), 0L, null)
            }
            Secao(s.getString("id"), s.optString("t"), videos).takeIf { videos.isNotEmpty() }
        }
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
