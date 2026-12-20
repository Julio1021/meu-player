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
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Cursos do Direção Concursos como playlists (os mesmos dados que o site do aluno usa).
 *
 * API em prod-api.direcaoconcursos.com.br/learning, com o login da aba Site:
 * - /course/{curso}/basic: os módulos (matérias) do curso — cada um vira uma playlist;
 * - /content/menu/{módulo}?courseId={curso}: as aulas do módulo e os capítulos de cada aula;
 * - /content: um capítulo aberto, com os vídeos (contents[], media.url) e o PDF dos slides.
 *
 * O campo available.lock da API não decide sozinho: com a assinatura do Júlio o site toca as
 * aulas marcadas assim. O app lista e toca o que o servidor entrega para a conta (o endereço do
 * vídeo em media.url) e não decifra nada; se o servidor recusar, o erro aparece no player.
 *
 * O formato exato do pedido de /content (parâmetros) é aprendido da aba Site quando uma
 * aula é aberta lá; até lá o app tenta os formatos mais comuns.
 */
object Direcao {
    const val SITE = "https://aluno.direcaoconcursos.com.br"
    const val API = "https://prod-api.direcaoconcursos.com.br/learning"
    private const val MP = "$SITE/mp/"
    private val ID = Regex("^[0-9a-f]{24}$")
    private val PAGINA = Regex("/course/([0-9a-f]{24})/module/([0-9a-f]{24})/lesson/([0-9a-f]{24})/chapter/([0-9a-f]{24})")

    fun eh(slug: String) = slug.startsWith("dc-")
    fun slugDe(idCurso: String) = "dc-$idCurso"
    fun curso(slug: String) = slug.removePrefix("dc-")
    fun codigoValido(id: String) = ID.matches(id)
    fun urlDoCurso(slug: String) = "$SITE/course/${curso(slug)}"
    fun ehHost(host: String) = host == "direcaoconcursos.com.br" || host.endsWith(".direcaoconcursos.com.br")
    fun ehPseudo(u: String?) = u != null && u.startsWith(MP)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("direcao", Context.MODE_PRIVATE)

    private fun ua(ctx: Context) = ctx.getSharedPreferences("curso", Context.MODE_PRIVATE).getString("ua", null)
        ?: runCatching { WebSettings.getDefaultUserAgent(ctx) }.getOrDefault("Mozilla/5.0")

    // ---------------------------------------------------------------- login (aprendido da aba Site)

    private val ignorar = setOf("range", "host", "connection", "accept-encoding", "content-length", "cookie", "if-none-match",
        "if-modified-since", "accept", "referer", "origin", "user-agent", "content-type", "accept-language", "x-requested-with", "priority")

    /** Cabeçalhos que o site usou na API (ex.: o login), vistos pela aba Site. */
    fun guardarCabecalhos(ctx: Context, h: Map<String, String>) {
        val o = runCatching { JSONObject(prefs(ctx).getString("cab", "{}") ?: "{}") }.getOrElse { JSONObject() }
        var mudou = false
        h.forEach { (k, v) ->
            val n = k.lowercase()
            if (n in ignorar || n.startsWith("sec-") || v.isBlank()) return@forEach
            if (o.optString(k) != v) { o.put(k, v); mudou = true }
        }
        if (mudou) prefs(ctx).edit().putString("cab", o.toString()).apply()
    }

    fun cabecalhos(ctx: Context, url: String): Map<String, String> {
        val m = LinkedHashMap<String, String>()
        m["User-Agent"] = ua(ctx)
        m["Referer"] = "$SITE/"
        m["Origin"] = SITE
        val host = runCatching { URL(url).host }.getOrDefault("")
        if (host.startsWith("prod-api.")) runCatching { JSONObject(prefs(ctx).getString("cab", "{}") ?: "{}") }.getOrNull()?.let { o ->
            o.keys().forEach { k -> m[k] = o.optString(k) }
        }
        if (ehHost(host)) CookieManager.getInstance().getCookie(url)?.let { m["Cookie"] = it }
        return m
    }

    /**
     * Pedido que o site fez para abrir uma aula (método, endereço e corpo), visto pela aba Site.
     * Os códigos do curso/módulo/aula/capítulo viram marcadores, para o app repetir em outras aulas.
     */
    fun aprenderPedido(ctx: Context, json: String) = runCatching {
        val o = JSONObject(json)
        o.optJSONObject("cab")?.let { c -> guardarCabecalhos(ctx, c.keys().asSequence().associateWith { c.optString(it) }) }
        var url = o.optString("url")
        if (url.startsWith("/")) url = "https://prod-api.direcaoconcursos.com.br$url"
        val caminho = runCatching { URL(url).path }.getOrDefault("")
        if (!caminho.trimEnd('/').endsWith("/learning/content")) return@runCatching
        val g = PAGINA.find(o.optString("pagina"))?.groupValues ?: return@runCatching
        val ids = linkedMapOf("curso" to g[1], "modulo" to g[2], "aula" to g[3], "capitulo" to g[4])
        fun modelo(t: String) = ids.entries.fold(t) { a, (k, v) -> a.replace(v, "{$k}") }
        val corpo = o.optString("corpo")
        val novo = JSONObject().put("metodo", o.optString("metodo", "GET").uppercase())
            .put("url", modelo(url)).put("corpo", modelo(corpo)).put("tipo", o.optString("tipo"))
        // só vale se o pedido leva o capítulo (senão não dá para repetir em outra aula)
        if (!novo.toString().contains("{capitulo}")) return@runCatching
        if (prefs(ctx).getString("pedido", null) != novo.toString()) {
            prefs(ctx).edit().putString("pedido", novo.toString()).apply()
            val chaves = runCatching { JSONObject(modelo(corpo)).keys().asSequence().joinToString(",") }.getOrDefault(if (corpo.isBlank()) "sem corpo" else "?")
            Registro.info(ctx, "Direção", "aprendi como o site abre uma aula: ${novo.optString("metodo")} ${modelo(url).substringAfter("/learning")} · corpo: $chaves")
        }
    }

    // ---------------------------------------------------------------- rede

    private fun pedir(ctx: Context, metodo: String, url: String, corpo: String?, tipo: String? = null): Pair<Int, String> {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000; c.readTimeout = 40_000
            c.requestMethod = metodo
            cabecalhos(ctx, url).forEach { (k, v) -> c.setRequestProperty(k, v) }
            c.setRequestProperty("Accept", "application/json, text/plain, */*")
            if (corpo != null && metodo != "GET") {
                c.doOutput = true
                c.setRequestProperty("Content-Type", tipo?.takeIf { it.isNotBlank() } ?: "application/json")
                c.outputStream.use { it.write(corpo.toByteArray(Charsets.UTF_8)) }
            }
            val code = c.responseCode
            val t = runCatching { (if (code in 200..299) c.inputStream else c.errorStream)?.use { String(it.readBytes()) } }.getOrNull().orEmpty()
            return code to t
        } finally { c.disconnect() }
    }

    private fun checar(code: Int, t: String) {
        if (code == 401 || code == 403) throw SemLogin("O Direção Concursos pediu login de novo (HTTP $code). Entre pela aba Site.")
        if (code !in 200..299) throw IOException("Direção Concursos: HTTP $code")
        if (t.trimStart().startsWith("<")) throw SemLogin("O Direção Concursos mostrou a página de login. Entre pela aba Site.")
    }

    private fun pasta(ctx: Context, slug: String) = File(File(ctx.filesDir, "cursos"), slug).apply { mkdirs() }
    private fun gravar(f: File, t: String) { val tmp = File(f.path + ".tmp"); tmp.writeText(t); tmp.renameTo(f) }
    private fun limpo(t: String) = t.replace(Regex("\\s+"), " ").trim()

    /** Um capítulo aberto (vídeos, slides e o bloqueio), como o site pede ao abrir a aula. */
    private fun conteudo(ctx: Context, c: String, m: String, l: String, ch: String): JSONObject {
        val valores = mapOf("curso" to c, "modulo" to m, "aula" to l, "capitulo" to ch)
        fun preencher(t: String) = valores.entries.fold(t) { a, (k, v) -> a.replace("{$k}", v) }
        // (nome, método, endereço, corpo, tipo do corpo)
        val tentativas = ArrayList<List<String?>>()
        prefs(ctx).getString("pedido", null)?.let { s -> runCatching { JSONObject(s) }.getOrNull() }?.let { p ->
            tentativas += listOf("site", p.optString("metodo", "GET"), preencher(p.optString("url")),
                p.optString("corpo").takeIf { it.isNotBlank() }?.let { preencher(it) }, p.optString("tipo"))
        }
        val ids = JSONObject().put("courseId", c).put("moduleId", m).put("lessonId", l).put("chapterId", ch).toString()
        val ids2 = JSONObject().put("course", c).put("module", m).put("lesson", l).put("chapter", ch).toString()
        val q = "courseId=$c&moduleId=$m&lessonId=$l&chapterId=$ch"
        val padrao = listOf(
            listOf("post", "POST", "$API/content", ids, null),
            listOf("get", "GET", "$API/content?$q", null, null),
            listOf("post2", "POST", "$API/content", ids2, null),
            listOf("get2", "GET", "$API/content?course=$c&module=$m&lesson=$l&chapter=$ch", null, null)
        )
        val antes = prefs(ctx).getString("formato", null)
        tentativas += padrao.sortedBy { if (it[0] == antes) 0 else 1 }
        val notas = ArrayList<String>()
        var semLogin = false
        for (t in tentativas) {
            val nome = t[0]!!
            val (code, texto) = try { pedir(ctx, t[1]!!, t[2]!!, t[3], t[4]) }
                catch (e: IOException) {
                    // o pedido que o site usa demorou demais: é lentidão do site/da internet, não formato
                    // errado. Tenta de novo uma vez; os outros formatos (palpites) só dariam 400/404.
                    if (nome == "site" && e is java.net.SocketTimeoutException) {
                        Thread.sleep(1500)
                        val r2 = runCatching { pedir(ctx, t[1]!!, t[2]!!, t[3], t[4]) }.getOrNull()
                        val o2 = r2?.takeIf { it.first in 200..299 }?.let { runCatching { JSONObject(it.second) }.getOrNull() }
                        if (o2 != null && (o2.has("contents") || o2.has("chapter"))) return o2
                        if (r2 == null) throw IOException("O Direção Concursos demorou para responder (tempo esgotado). Toque em Atualizar para tentar de novo.")
                    }
                    notas += "$nome: ${e.javaClass.simpleName}"; continue
                }
            if (code == 401 || code == 403) semLogin = true
            val o = if (code in 200..299) runCatching { JSONObject(texto) }.getOrNull() else null
            if (o != null && (o.has("contents") || o.has("chapter"))) {
                if (nome != "site" && nome != antes) prefs(ctx).edit().putString("formato", nome).apply()
                return o
            }
            notas += "$nome: HTTP $code"
        }
        Registro.info(ctx, "Direção", "não consegui abrir a aula $l/$ch · " + notas.joinToString(" | "))
        if (semLogin) throw SemLogin("O Direção Concursos pediu login de novo. Entre pela aba Site.")
        throw IOException("Não consegui ler esta aula do Direção Concursos. Abra uma aula do curso pela aba Site (com login) e tente de novo.")
    }

    private fun bloqueado(o: JSONObject?) = o?.optJSONObject("available")?.optBoolean("lock") == true

    // ---------------------------------------------------------------- índice (módulos)

    private fun montar(ctx: Context, slug: String, log: StringBuilder): JSONObject {
        val (code, t) = pedir(ctx, "GET", "$API/course/${curso(slug)}/basic", null)
        checar(code, t)
        val o = JSONObject(t)
        val ms = o.optJSONArray("children") ?: JSONArray()
        val lista = (0 until ms.length()).mapNotNull { ms.optJSONObject(it) }.withIndex()
            .sortedBy { (i, m) -> m.optInt("order", i) }.map { it.value }
        val caps = JSONArray()
        var bloq = 0
        lista.forEachIndexed { i, m ->
            val id = m.optString("ref").takeIf { codigoValido(it) } ?: m.optString("_id").takeIf { it.isNotBlank() } ?: return@forEachIndexed
            val lock = bloqueado(m)
            if (lock) bloq++
            caps.put(JSONObject().put("id", id).put("t", limpo(m.optString("name")).ifBlank { "Módulo ${i + 1}" })
                .put("lock", lock).put("sub", limpo(m.optString("subject"))))
        }
        if (caps.length() == 0) throw IOException("O Direção Concursos não mostrou módulos neste curso.")
        log.append("Direção Concursos · ${caps.length()} módulos · bloqueados: $bloq\n")
        return JSONObject().put("nome", limpo(o.optString("name"))).put("caps", caps)
    }

    @Volatile private var atualizandoPorTras = false

    private fun arvore(ctx: Context, slug: String, atualizar: Boolean, rede: Boolean, log: StringBuilder = StringBuilder()): JSONObject {
        val f = File(pasta(ctx, slug), "indice_dc2.json")
        val salvo = if (f.exists()) runCatching { JSONObject(f.readText()) }.getOrNull() else null
        if (salvo != null && !atualizar) {
            if (rede && !atualizandoPorTras && System.currentTimeMillis() - f.lastModified() > 24 * 3600_000L) {
                atualizandoPorTras = true
                val app = ctx.applicationContext
                Thread {
                    try { synchronized(this) { gravar(f, montar(app, slug, StringBuilder()).toString()) } }
                    catch (e: Exception) { if (e !is SemLogin) Registro.erro(app, "Direção", "não atualizou a lista de módulos", e) }
                    finally { atualizandoPorTras = false }
                }.start()
            }
            return salvo
        }
        if (!rede) return salvo ?: throw IOException("A lista deste curso do Direção Concursos ainda não foi carregada.")
        return montar(ctx, slug, log).also { n ->
            if (n.optString("nome").isBlank()) salvo?.optString("nome")?.let { n.put("nome", it) }
            synchronized(this) { gravar(f, n.toString()) }
        }
    }

    private fun caps(a: JSONObject) = (0 until (a.optJSONArray("caps")?.length() ?: 0)).mapNotNull { a.getJSONArray("caps").optJSONObject(it) }

    fun indice(ctx: Context, slug: String, atualizar: Boolean): IndiceCurso {
        val a = arvore(ctx, slug, atualizar, rede = true)
        val lista = caps(a).mapIndexed { i, c ->
            val id = c.getString("id")
            val salvo = File(pasta(ctx, slug), "mod2_$id.json").takeIf { it.exists() }?.let { runCatching { JSONObject(it.readText()) }.getOrNull() }
            val n = salvo?.let { s -> aulas(s).sumOf { it.optJSONArray("v")?.length() ?: 0 } } ?: 0
            val dur = salvo?.let { s -> aulas(s).sumOf { l -> (0 until (l.optJSONArray("v")?.length() ?: 0)).sumOf { l.getJSONArray("v").optJSONObject(it)?.optInt("d") ?: 0 } } } ?: 0
            val desc = when {
                n > 0 -> "$n ${if (n == 1) "vídeo" else "vídeos"}"
                else -> c.optString("sub")
            }
            CapituloCurso(id, c.optString("t"), i, listOf(id to c.optString("t")), setOf(id), emptyMap(), dur, desc)
        }
        val nome = a.optString("nome").ifBlank { "Curso do Direção" }
        CursoApi.registrarCurso(ctx, slug, nome)
        return IndiceCurso(slug, curso(slug), nome, lista)
    }

    // ---------------------------------------------------------------- aulas e vídeos de um módulo

    private fun aulas(s: JSONObject) = (0 until (s.optJSONArray("aulas")?.length() ?: 0)).mapNotNull { s.getJSONArray("aulas").optJSONObject(it) }

    private fun segundos(media: JSONObject?): Int {
        media ?: return 0
        media.optDouble("total", 0.0).takeIf { it > 0 }?.let { return it.toInt() }
        val p = media.optString("duration").split(':').mapNotNull { it.trim().toIntOrNull() }
        return when (p.size) { 3 -> p[0] * 3600 + p[1] * 60 + p[2]; 2 -> p[0] * 60 + p[1]; else -> 0 }
    }

    /** Tipo do vídeo pelo endereço: lista HLS (m3u8) ou arquivo (mp4). */
    private fun tipo(ctx: Context, url: String): String {
        val caminho = url.substringBefore('?').substringBefore('#').lowercase()
        if (caminho.endsWith(".m3u8") || caminho.endsWith(".mpd")) return "m3u8"
        if (caminho.endsWith(".mp4")) return "mp4"
        prefs(ctx).getString("tipo_padrao", null)?.let { return it }
        // endereço sem extensão: olha o começo da resposta uma vez
        val t = runCatching {
            val c = URL(url).openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 15_000; c.readTimeout = 20_000
                cabecalhos(ctx, url).forEach { (k, v) -> c.setRequestProperty(k, v) }
                c.setRequestProperty("Range", "bytes=0-511")
                val ct = c.contentType.orEmpty()
                val ini = c.inputStream.use { s -> ByteArray(512).let { b -> String(b, 0, s.read(b).coerceAtLeast(0)) } }
                val r = if (ini.trimStart().startsWith("#EXTM3U") || ct.contains("mpegurl", true)) "m3u8" else "mp4"
                Registro.info(ctx, "Direção", "vídeo sem extensão no endereço: HTTP ${c.responseCode} · $ct → $r")
                r
            } finally { c.disconnect() }
        }.getOrDefault("m3u8")
        prefs(ctx).edit().putString("tipo_padrao", t).apply()
        return t
    }

    /** Endereço do vídeo que o player usa: Cloudflare entrega a mesma aula em HLS no lugar do DASH. */
    private fun paraPlayer(url: String) =
        if (url.substringBefore('?').endsWith("/manifest/video.mpd")) url.replace("/manifest/video.mpd", "/manifest/video.m3u8") else url

    private class Link(val url: String, val quando: Long)
    private val links = ConcurrentHashMap<String, Link>()

    private fun pseudo(c: String, m: String, l: String, ch: String, obj: String, ext: String) = "$MP$c/$m/$l/$ch/$obj/video.$ext"

    private fun montarModulo(ctx: Context, slug: String, m: String, log: StringBuilder): JSONObject {
        val c = curso(slug)
        val (code, t) = pedir(ctx, "GET", "$API/content/menu/$m?courseId=$c", null)
        checar(code, t)
        val menu = JSONObject(t)
        val ls = menu.optJSONArray("children") ?: JSONArray()
        data class Cap(val id: String, val nome: String)
        data class Aula(val id: String, val nome: String, val lock: Boolean, val caps: List<Cap>)
        val lista = (0 until ls.length()).mapNotNull { ls.optJSONObject(it) }.mapIndexedNotNull { i, l ->
            val id = l.optString("_id").takeIf { it.isNotBlank() } ?: return@mapIndexedNotNull null
            val chs = l.optJSONArray("children") ?: JSONArray()
            val caps = (0 until chs.length()).mapNotNull { chs.optJSONObject(it) }.filter { ch ->
                val tipos = ch.optJSONArray("types")
                val temVideo = tipos == null || (0 until tipos.length()).any { tipos.optString(it).equals("video", true) }
                temVideo && !ch.optBoolean("hasNoObjects") && ch.optString("_id").isNotBlank()
            }.map { Cap(it.optString("_id"), limpo(it.optString("name"))) }
            Aula(id, limpo(l.optString("name")).ifBlank { "Aula ${i + 1}" }, bloqueado(l), caps)
        }
        // capítulos de todas as aulas: lidos em paralelo (como o site faria ao abrir cada um)
        // o primeiro capítulo vai sozinho: confirma o login e o formato do pedido antes dos demais
        val todos = lista.flatMap { a -> a.caps.map { ch -> a.id to ch.id } }
        val respostas = HashMap<String, Result<JSONObject>>()
        todos.firstOrNull()?.let { (l, ch) -> respostas[ch] = Result.success(conteudo(ctx, c, m, l, ch)) }
        val pool = Executors.newFixedThreadPool(4)
        val pedidos = todos.drop(1).map { (l, ch) -> Triple(l, ch, pool.submit(Callable { conteudo(ctx, c, m, l, ch) })) }
        pool.shutdown()
        var falhas = 0
        var erro: Throwable? = null
        pedidos.forEach { (l, ch, f) ->
            // o que falhou (servidor ocupado, conexão) tenta mais uma vez, sozinho
            val r = runCatching { f.get(60, TimeUnit.SECONDS) }.let { r1 -> if (r1.isSuccess) r1 else runCatching { conteudo(ctx, c, m, l, ch) } }
            r.exceptionOrNull()?.let { e -> falhas++; erro = (e as? java.util.concurrent.ExecutionException)?.cause ?: e }
            respostas[ch] = r
        }
        pool.shutdownNow()
        if (pedidos.isNotEmpty() && falhas == pedidos.size) throw (erro as? IOException) ?: IOException("Não consegui ler as aulas deste módulo do Direção Concursos.", erro)
        var tipoVisto: String? = null
        var bloqueadas = 0
        val saida = JSONArray()
        var formaRegistrada = false
        lista.forEach { a ->
            var lock = a.lock
            val vs = JSONArray()
            for (ch in a.caps) {
                val o = respostas[ch.id]?.getOrNull() ?: continue
                if (bloqueado(o)) lock = true
                val cs = o.optJSONArray("contents") ?: continue
                for (k in 0 until cs.length()) {
                    val item = cs.optJSONObject(k) ?: continue
                    if (!item.optString("type").equals("video", true)) continue
                    val obj = item.optString("_id").takeIf { it.isNotBlank() } ?: continue
                    val media = item.optJSONObject("media")
                    val url = media?.optString("url")?.takeIf { it.startsWith("http") }?.let(::paraPlayer) ?: continue
                    if (!formaRegistrada) {
                        formaRegistrada = true
                        Registro.info(ctx, "Direção", "forma do endereço do vídeo: " + runCatching { URL(url).let { u ->
                            u.host + Regex("[0-9a-fA-F]{20,}|[A-Za-z0-9_-]{32,}").replace(u.path, "•") + (if (u.query != null) "?" + u.query.split('&').joinToString("&") { it.substringBefore('=') + "=•" } else "") } }.getOrDefault("?"))
                    }
                    val ext = tipoVisto?.takeIf { url.substringBefore('?').lowercase().let { p -> !p.endsWith(".m3u8") && !p.endsWith(".mp4") } }
                        ?: tipo(ctx, url).also { tipoVisto = it }
                    links[obj] = Link(url, System.currentTimeMillis())
                    val slide = media?.optJSONObject("slide")
                    val pdf = if (slide != null && slide.optString("url").startsWith("http")) slide.optString("name").ifBlank { "Slides" } else ""
                    vs.put(JSONObject().put("id", obj).put("t", limpo(item.optString("name")).ifBlank { ch.nome })
                        .put("d", segundos(media)).put("ch", ch.id).put("ext", ext).put("pdf", pdf))
                }
            }
            if (lock) bloqueadas++
            saida.put(JSONObject().put("id", a.id).put("t", a.nome).put("lock", lock).put("v", vs))
        }
        log.append("Direção Concursos · módulo $m · ${lista.size} aulas (${bloqueadas} marcadas com cadeado pela API) · capítulos lidos: ${todos.size - falhas}/${todos.size}\n")
        if (falhas > 0) Registro.info(ctx, "Direção", "módulo $m: $falhas de ${todos.size} capítulos não abriram (${erro?.message?.take(120)})")
        return JSONObject().put("aulas", saida).put("bloq", bloqueadas)
    }

    @Volatile private var modPorTras = false

    fun secoes(ctx: Context, slug: String, cap: CapituloCurso, rede: Boolean, atualizar: Boolean, log: StringBuilder): List<Secao> {
        val m = cap.chapterId
        val f = File(pasta(ctx, slug), "mod2_$m.json")
        var dados = if (f.exists() && !atualizar) runCatching { JSONObject(f.readText()) }.getOrNull() else null
        if (dados != null && rede && !modPorTras && System.currentTimeMillis() - f.lastModified() > 24 * 3600_000L) {
            modPorTras = true
            val app = ctx.applicationContext
            Thread {
                try { gravar(f, montarModulo(app, slug, m, StringBuilder()).toString()) }
                catch (e: Exception) { if (e !is SemLogin) Registro.erro(app, "Direção", "não atualizou as aulas do módulo", e) }
                finally { modPorTras = false }
            }.start()
        }
        if (dados == null) {
            if (!rede) return emptyList()
            dados = montarModulo(ctx, slug, m, log)
            gravar(f, dados.toString())
        }
        val c = curso(slug)
        val secs = aulas(dados).mapNotNull { a ->
            val vs = a.optJSONArray("v") ?: return@mapNotNull null
            val l = a.optString("id")
            val videos = (0 until vs.length()).mapNotNull { vs.optJSONObject(it) }.map { v ->
                val obj = v.optString("id")
                if (atualizar) links.remove(obj)
                val u = pseudo(c, m, l, v.optString("ch"), obj, v.optString("ext", "m3u8"))
                VideoAula("dc-$obj", v.optString("t"), u, v.optInt("d"), 0L, null, tocar = u)
            }
            if (videos.isEmpty()) null else Secao(l, a.optString("t"), videos)
        }
        log.append("Direção Concursos · ${cap.nome} · ${secs.sumOf { it.videos.size }} vídeos em ${secs.size} aulas\n")
        return secs
    }

    /** PDFs dos slides das aulas do módulo: (nome, endereço do app do vídeo, de onde o link é pedido na hora). */
    fun materiais(ctx: Context, slug: String, cap: CapituloCurso): List<Pair<String, String>> = runCatching {
        val f = File(pasta(ctx, slug), "mod2_${cap.chapterId}.json")
        val dados = JSONObject(f.readText())
        val c = curso(slug)
        aulas(dados).flatMap { a ->
            val vs = a.optJSONArray("v") ?: JSONArray()
            (0 until vs.length()).mapNotNull { vs.optJSONObject(it) }.filter { it.optString("pdf").isNotBlank() }.map { v ->
                "${a.optString("t")} · ${v.optString("pdf").substringBeforeLast('.')}" to
                    pseudo(c, cap.chapterId, a.optString("id"), v.optString("ch"), v.optString("id"), v.optString("ext", "m3u8"))
            }
        }.distinctBy { it.first }
    }.getOrDefault(emptyList())

    // ---------------------------------------------------------------- na hora de tocar / baixar

    private fun abrir(ctx: Context, u: String): JSONObject {
        val p = u.removePrefix(MP).split('/')
        if (p.size < 5 || p.take(5).any { !codigoValido(it) }) throw IOException("Direção Concursos: endereço inválido")
        val o = conteudo(ctx, p[0], p[1], p[2], p[3])
        val cs = o.optJSONArray("contents") ?: JSONArray()
        return (0 until cs.length()).mapNotNull { cs.optJSONObject(it) }.firstOrNull { it.optString("_id") == p[4] }
            ?: throw IOException("Este vídeo não está mais nesta aula do Direção Concursos. Atualize a lista.")
    }

    /** Endereço atual do vídeo da aula (o que o site entrega para a conta). */
    fun resolver(ctx: Context, u: String): String {
        val obj = u.removePrefix(MP).split('/').getOrNull(4) ?: throw IOException("Direção Concursos: endereço inválido")
        links[obj]?.takeIf { System.currentTimeMillis() - it.quando < 15 * 60_000L }?.let { return it.url }
        val url = abrir(ctx, u).optJSONObject("media")?.optString("url")?.takeIf { it.startsWith("http") }?.let(::paraPlayer)
            ?: throw IOException("O Direção Concursos não entregou o vídeo desta aula.")
        links[obj] = Link(url, System.currentTimeMillis())
        return url
    }

    /** Link atual do PDF dos slides do vídeo. */
    fun linkSlide(ctx: Context, u: String): String =
        abrir(ctx, u).optJSONObject("media")?.optJSONObject("slide")?.optString("url")?.takeIf { it.startsWith("http") }
            ?: throw IOException("O Direção Concursos não entregou o PDF desta aula.")

    fun esquecer(u: String?) {
        if (u == null) return
        when {
            u.startsWith("dc-") -> links.remove(u.removePrefix("dc-"))
            ehPseudo(u) -> u.removePrefix(MP).split('/').getOrNull(4)?.let { links.remove(it) }
        }
    }
}
