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
 * Cursos do Gran Cursos Online como playlists.
 *
 * Índice: a API da "jornada do aluno" lista as matérias do curso
 * (/curso/conteudo/aula/codigo/{curso}/tipo/video), os tópicos de cada matéria
 * (.../disciplina/{id}) e as aulas de cada tópico (.../conteudo/{tópico}), com
 * título, ordem e duração — tudo de 30 em 30, como o site pede.
 * Igual ao site: matéria com uma lista só vira uma playlist; matéria dividida por
 * assunto vira uma playlist por assunto, agrupadas pelo nome da matéria.
 *
 * Vídeo: a "sala de aula" (/aluno/sala-de-aula/video/co/{curso}/a/{aula}) traz os
 * arquivos .mp4 em várias qualidades e a legenda. O app guarda um endereço fixo
 * por aula (e qualidade) e troca pelo link atual na hora de tocar ou baixar — se o
 * link do site vencer, pede outro sozinho.
 */
object Gran {
    const val SITE = "https://www.grancursosonline.com.br"
    const val API = "https://jornada-aluno-api.grancursosonline.com.br"
    private const val MP = "$SITE/mp/"
    private const val POR_PAGINA = 30


    fun eh(slug: String) = slug.startsWith("gr-")

    // os códigos do site são base64 ("Okcvt5H31AQ="): "+" e "/" viram "-" e "_" no app
    // (o código vira nome de pasta/arquivo); a troca é reversível
    private fun seguro(id: String) = id.replace('+', '-').replace('/', '_')
    private fun original(s: String) = s.replace('-', '+').replace('_', '/')
    private fun enc(id: String) = java.net.URLEncoder.encode(id, "UTF-8")

    fun slugDe(idCurso: String) = "gr-" + seguro(idCurso)
    fun curso(slug: String) = original(slug.removePrefix("gr-"))

    /** Código de curso válido do Gran (base64 curto, como "Okcvt5H31AQ="). */
    fun codigoValido(id: String) = id.length in 6..48 && Regex("^[A-Za-z0-9+/]+={0,2}$").matches(id)

    fun urlDoCurso(slug: String) = "$SITE/aluno/curso/video/codigo/${enc(curso(slug))}"

    // ---------------------------------------------------------------- rede

    private class NaoAchado : IOException("não encontrado")

    /** Cabeçalhos que só servem para a API (login); nunca vão para o servidor de vídeo. */
    private val LOGIN = Regex("authorization|token|^x-|session|client|tenant", RegexOption.IGNORE_CASE)

    /**
     * Cabeçalhos para o site/API do Gran e para os arquivos de vídeo: o login vem dos
     * cookies da aba Site e, na API, dos cabeçalhos que o próprio site usou ([salvos]).
     */
    fun cabecalhos(ctx: Context, url: String, ua: String?, salvos: Map<String, String> = emptyMap()): Map<String, String> {
        val m = LinkedHashMap<String, String>()
        salvos.forEach { (k, v) -> if (LOGIN.containsMatchIn(k) && !k.equals("x-requested-with", true) && v.isNotBlank()) m[k] = v }
        val host = runCatching { URL(url).host }.getOrDefault("")
        val api = host == "www.grancursosonline.com.br" || host.startsWith("jornada-aluno-api.")
        m["User-Agent"] = ua ?: runCatching { WebSettings.getDefaultUserAgent(ctx) }.getOrDefault("Mozilla/5.0")
        m["Referer"] = "$SITE/"
        if (api) m["Origin"] = SITE
        CookieManager.getInstance().getCookie(url)?.let { m["Cookie"] = it }
        return m
    }

    // Ritmo dos pedidos ao Gran: um curso grande (muitas matérias, várias páginas cada) dava
    // centenas de pedidos em segundos e o site passava a recusar tudo (HTTP 429) por um tempo.
    // Agora: um pedido a cada 350 ms no máximo e, se o site pedir pausa, o app espera e tenta de novo.
    private val ritmo = Any()
    @Volatile private var proximoPedido = 0L
    @Volatile private var pausaAte = 0L
    private const val INTERVALO = 350L

    /** O site pediu pausa e ela ainda não acabou (em segundos; 0 = livre). */
    fun pausaRestante(): Int = ((pausaAte - System.currentTimeMillis()) / 1000).toInt().coerceAtLeast(0)

    private fun esperarVez() {
        synchronized(ritmo) {
            val agora = System.currentTimeMillis()
            val vez = maxOf(agora, proximoPedido, pausaAte)
            proximoPedido = vez + INTERVALO
            if (vez > agora) Thread.sleep(vez - agora)
        }
    }

    private fun get(ctx: Context, url: String): String {
        var tentativa = 0
        while (true) {
            esperarVez()
            val c = URL(url).openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 15_000; c.readTimeout = 40_000
                CursoApi.cabecalhosPara(ctx, url).forEach { (k, v) -> c.setRequestProperty(k, v) }
                c.setRequestProperty("Accept", "application/json, text/plain, */*")
                if (url.startsWith(SITE)) c.setRequestProperty("X-Requested-With", "XMLHttpRequest")
                val code = c.responseCode
                if (code == 401 || code == 403 || code == 419) throw SemLogin("O Gran Cursos pediu login de novo (HTTP $code).")
                if (code == 404) throw NaoAchado()
                if (code == 429) {
                    // pausa pedida pelo site (Retry-After, em segundos) ou crescente: 15 s, 30 s, 60 s
                    val pedida = c.getHeaderField("Retry-After")?.trim()?.toLongOrNull()?.coerceIn(1, 600)
                    val espera = (pedida ?: (15L shl tentativa).coerceAtMost(60)) * 1000
                    pausaAte = maxOf(pausaAte, System.currentTimeMillis() + espera)
                    tentativa++
                    if (tentativa > 3 || espera > 90_000) throw IOException(
                        "Gran Cursos: o site pediu uma pausa por excesso de pedidos (HTTP 429). Tente de novo em ${(espera / 60_000).coerceAtLeast(1)} min.")
                    continue   // espera a pausa (esperarVez) e tenta de novo
                }
                if (code !in 200..299) throw IOException("Gran Cursos: HTTP $code")
                val t = c.inputStream.use { String(it.readBytes()) }
                // página em vez de dados: o site mandou para a tela de login
                if (t.trimStart().startsWith("<")) throw SemLogin("O Gran Cursos mostrou a página de login.")
                return t
            } finally { c.disconnect() }
        }
    }

    /** A resposta pode vir como lista ou como objeto com a lista dentro ("data", "aulas"…). */
    private fun lista(txt: String): JSONArray {
        val t = txt.trimStart()
        if (t.startsWith("[")) return JSONArray(t)
        val o = JSONObject(t)
        for (k in listOf("data", "aulas", "videos", "itens", "items", "conteudo", "disciplinas", "result", "results")) {
            o.optJSONArray(k)?.let { return it }
            o.optJSONObject(k)?.let { d -> d.keys().forEach { kk -> d.optJSONArray(kk)?.let { a -> if (a.optJSONObject(0) != null) return a } } }
        }
        o.keys().forEach { k -> o.optJSONArray(k)?.let { a -> if (a.optJSONObject(0) != null) return a } }
        return JSONArray()
    }

    private fun pasta(ctx: Context, slug: String) = File(File(ctx.filesDir, "cursos"), slug).apply { mkdirs() }
    private fun gravar(f: File, t: String) { val tmp = File(f.path + ".tmp"); tmp.writeText(t); tmp.renameTo(f) }

    // ---------------------------------------------------------------- índice

    private fun duracao(o: JSONObject): Int {
        o.optInt("_tempo_duracao", 0).takeIf { it > 0 }?.let { return it }
        val p = o.optString("st_tempo_duracao").split(':').mapNotNull { it.trim().toIntOrNull() }
        return when (p.size) { 3 -> p[0] * 3600 + p[1] * 60 + p[2]; 2 -> p[0] * 60 + p[1]; else -> 0 }
    }

    private fun titulo(o: JSONObject, n: Int): String {
        val t = listOf("st_titulo_novo", "st_titulo", "titulo", "nome").firstNotNullOfOrNull { k ->
            o.optString(k).takeIf { it.isNotBlank() && it != "null" }
        } ?: return "Aula $n"
        return t.replace(Regex("\\s+"), " ").trim()
    }

    /** Lê todas as páginas de uma lista do site (o site pede de 30 em 30: "pag" e "limit"). */
    private fun paginas(ctx: Context, base: String, chave: (JSONObject) -> String?): List<JSONObject> {
        val achados = LinkedHashMap<String, JSONObject>()
        for (pag in 1..60) {
            val a = lista(get(ctx, "$base${if ('?' in base) '&' else '?'}pag=$pag&limit=$POR_PAGINA"))
            var novos = 0
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                val k = chave(o) ?: continue
                if (achados.putIfAbsent(k, o) == null) novos++
            }
            // página incompleta, vazia ou repetida (site que ignora "pag"): acabou
            if (a.length() < POR_PAGINA || novos == 0) break
        }
        return achados.values.toList()
    }

    private fun texto(o: JSONObject, k: String) = o.optString(k).takeIf { it.isNotBlank() && it != "null" }

    /**
     * Aulas em vídeo de uma matéria, na ordem do site: a matéria é dividida em
     * tópicos ("conteúdos": 1 Estado, governo e Administração…, 2 …), cada um com
     * as suas aulas. Junta tópico por tópico, na ordem dos tópicos e, dentro de
     * cada um, na ordem em que o site entrega as aulas.
     */
    private fun aulas(ctx: Context, ce: String, disc: String, log: StringBuilder): List<JSONObject> {
        val base = "$API/curso/conteudo/aula/codigo/$ce/tipo/video/disciplina/${enc(disc)}"
        // tópicos da matéria; se o site não listar, segue pelos números (1, 2, 3…)
        val listaTopicos = runCatching {
            paginas(ctx, "$base?audiobooks=true") { o -> texto(o, "id") }
        }.onFailure { if (it is SemLogin) throw it }.getOrDefault(emptyList())
        val nomes = listaTopicos.associate { o ->
            texto(o, "id")!! to (listOf("desc", "nome", "titulo", "st_nome").firstNotNullOfOrNull { k -> texto(o, k) }
                ?.replace(Regex("\\s+"), " ")?.trim() ?: "")
        }
        val topicos = nomes.keys.toList()
        val achadas = LinkedHashMap<String, JSONObject>()
        fun lerTopico(t: String): Int {
            // na ordem em que o site entrega (é a ordem que ele mostra): o "nr_ordem" não serve —
            // aula reaproveitada de outro curso traz o número de lá (ex.: 58 no meio do tópico)
            val vs = paginas(ctx, "$base/conteudo/${enc(t)}?audiobooks=true") { o -> texto(o, "id_video") }
            var novas = 0
            vs.forEach { o -> if (achadas.putIfAbsent(o.getString("id_video"), o.put("_tp", t).put("_tpn", nomes[t].orEmpty())) == null) novas++ }
            return novas
        }
        if (topicos.isNotEmpty()) {
            topicos.forEach { t ->
                try { lerTopico(t) } catch (e: SemLogin) { throw e } catch (e: NaoAchado) { }
            }
        } else {
            var vazios = 0
            for (n in 1..80) {
                val novas = try { lerTopico("$n") } catch (e: SemLogin) { throw e } catch (e: NaoAchado) { 0 }
                    catch (e: Exception) { if (n == 1) throw e else 0 }
                vazios = if (novas == 0) vazios + 1 else 0
                if (vazios >= 3) break
            }
        }
        synchronized(log) { log.append("  matéria $disc: ${topicos.size.takeIf { it > 0 }?.let { "$it tópicos" } ?: "tópicos pelos números"} · ${achadas.size} aulas\n") }
        return achadas.values.toList()
    }

    private fun montarArvore(ctx: Context, slug: String, log: StringBuilder): JSONObject {
        val c = curso(slug)
        val ce = enc(c)
        val nome = runCatching { JSONObject(get(ctx, "$SITE/aluno/sala-de-aula/curso/co/$ce")).optString("nome").trim() }
            .getOrNull()?.takeIf { it.isNotBlank() && it != "null" }
        val ds = lista(get(ctx, "$API/curso/conteudo/aula/codigo/$ce/tipo/video?audiobooks=true"))
        val disciplinas = (0 until ds.length()).mapNotNull { i ->
            val o = ds.optJSONObject(i) ?: return@mapNotNull null
            val id = listOf("id", "id_disciplina", "disciplina_id").firstNotNullOfOrNull { k -> o.optString(k).takeIf { it.isNotBlank() && it != "null" } }
                ?: return@mapNotNull null
            id to (o.optString("nome").ifBlank { o.optString("st_nome") }.trim().ifBlank { "Matéria ${i + 1}" })
        }.distinctBy { it.first }
        if (disciplinas.isEmpty()) throw IOException("O Gran Cursos não mostrou matérias em vídeo neste curso.")
        log.append("Gran Cursos · ${disciplinas.size} matérias\n")

        // matérias em paralelo (poucos pedidos por vez; o ritmo de get() segura o total)
        val pool = Executors.newFixedThreadPool(2)
        val porMateria = try {
            pool.invokeAll(disciplinas.map { (id, _) -> Callable { runCatching { aulas(ctx, ce, id, log) } } }, 10, TimeUnit.MINUTES)
                .map { f -> runCatching { f.get() }.getOrElse { Result.failure(it) } }
        } finally { pool.shutdownNow() }
        // lista incompleta não substitui a guardada: qualquer matéria que falhou interrompe (tenta de novo depois)
        porMateria.forEachIndexed { i, r ->
            r.exceptionOrNull()?.let { e ->
                log.append("  ✗ ${disciplinas[i].second}: ${e.javaClass.simpleName}: ${e.message}\n")
                throw e
            }
        }

        val caps = JSONArray()
        disciplinas.forEachIndexed { i, (did, dnome) ->
            val r = porMateria[i]
            val lista = r.getOrNull().orEmpty()
            if (lista.isEmpty()) return@forEachIndexed
            val vs = lista.mapIndexed { n, o ->
                JSONObject().put("id", o.optString("id_video")).put("t", titulo(o, n + 1)).put("d", duracao(o))
                    .put("tp", o.optString("_tp")).put("nr", o.optString("nr_ordem"))
            }
            // tópicos do site, na ordem: (id, nome) → aulas
            val porTopico = LinkedHashMap<String, MutableList<JSONObject>>()
            val nomeTopico = HashMap<String, String>()
            lista.zip(vs).forEach { (o, v) ->
                val tp = o.optString("_tp")
                porTopico.getOrPut(tp) { ArrayList() } += v
                nomeTopico.putIfAbsent(tp, o.optString("_tpn"))
            }
            log.append("  • $dnome: ${vs.size} aulas · ${porTopico.size} ${if (porTopico.size == 1) "tópico" else "tópicos"}\n")
            if (porTopico.size <= 1) {
                // o site mostra uma lista só: uma playlist com a matéria inteira
                val secoes = JSONArray().put(JSONObject().put("id", "d$did").put("t", dnome).put("v", JSONArray(vs)))
                caps.put(JSONObject().put("id", "d$did").put("t", dnome).put("de", "").put("s", secoes))
            } else {
                // o site divide a matéria por assunto: uma playlist por assunto, agrupadas pela matéria
                porTopico.entries.forEachIndexed { k, (tp, aulasTp) ->
                    val t = nomeTopico[tp].orEmpty().ifBlank { "Assunto ${k + 1}" }
                    val id = "d$did-t$tp"
                    caps.put(JSONObject().put("id", id).put("t", t).put("de", dnome)
                        .put("s", JSONArray().put(JSONObject().put("id", id).put("t", t).put("v", JSONArray(aulasTp)))))
                }
            }
        }
        if (caps.length() == 0) {
            porMateria.firstNotNullOfOrNull { it.exceptionOrNull() }?.let { throw it }
            throw IOException("O Gran Cursos não mostrou aulas em vídeo neste curso.")
        }
        return JSONObject().put("nome", nome ?: "").put("caps", caps)
    }

    @Volatile private var atualizandoPorTras = false

    /**
     * Índice guardado (abre na hora); busca de novo quando pedido ([atualizar]) ou quando
     * ainda não há. Com mais de 1 dia, atualiza por trás (o curso ganha aulas novas).
     */
    private fun arvore(ctx: Context, slug: String, atualizar: Boolean, rede: Boolean, log: StringBuilder = StringBuilder()): JSONObject {
        val f = File(pasta(ctx, slug), "indice_gr6.json")
        val salvo = if (f.exists()) runCatching { JSONObject(f.readText()) }.getOrNull() else null
        if (salvo != null && !atualizar) {
            if (rede && !atualizandoPorTras && System.currentTimeMillis() - f.lastModified() > 24 * 3600_000L) {
                atualizandoPorTras = true
                val app = ctx.applicationContext
                Thread {
                    try { baixarArvore(app, slug, f, salvo, StringBuilder()) }
                    catch (e: Exception) { if (e !is SemLogin) Registro.erro(app, "Gran", "não atualizou a lista de aulas", e) }
                    finally { atualizandoPorTras = false }
                }.start()
            }
            return salvo
        }
        if (!rede) return salvo ?: throw IOException("A lista de aulas deste curso do Gran ainda não foi carregada.")
        return baixarArvore(ctx, slug, f, salvo, log)
    }

    private fun baixarArvore(ctx: Context, slug: String, f: File, salvo: JSONObject?, log: StringBuilder): JSONObject =
        montarArvore(ctx, slug, log).also { novo ->
            // o nome que o site deu antes continua se agora não veio
            if (novo.optString("nome").isBlank()) salvo?.optString("nome")?.let { novo.put("nome", it) }
            synchronized(this) { gravar(f, novo.toString()) }
        }

    fun indice(ctx: Context, slug: String, atualizar: Boolean): IndiceCurso {
        val a = arvore(ctx, slug, atualizar, rede = true)
        val cs = a.optJSONArray("caps") ?: JSONArray()
        val caps = (0 until cs.length()).mapNotNull { i ->
            val c = cs.optJSONObject(i) ?: return@mapNotNull null
            val secoes = c.optJSONArray("s") ?: JSONArray()
            val itens = (0 until secoes.length()).map { j -> secoes.getJSONObject(j).let { it.getString("id") to it.optString("t") } }
            val vids = (0 until secoes.length()).flatMap { j ->
                val v = secoes.getJSONObject(j).optJSONArray("v") ?: JSONArray()
                (0 until v.length()).mapNotNull { v.optJSONObject(it) }
            }
            val n = vids.size
            // "Matéria · N vídeos": os assuntos da mesma matéria ficam num grupo na lista
            val de = c.optString("de")
            val desc = (if (de.isNotBlank()) "$de · " else "") + "$n ${if (n == 1) "vídeo" else "vídeos"}"
            CapituloCurso(c.getString("id"), c.optString("t").ifBlank { "Capítulo ${i + 1}" }, i, itens, itens.map { it.first }.toSet(),
                emptyMap(), vids.sumOf { it.optInt("d") }, desc)
        }
        val nome = a.optString("nome").ifBlank { "Curso do Gran" }
        CursoApi.registrarCurso(ctx, slug, nome)
        return IndiceCurso(slug, curso(slug), nome, caps)
    }

    // ---------------------------------------------------------------- vídeos

    private fun pseudo(curso: String, aula: String, q: String) = "$MP${seguro(curso)}/${seguro(aula)}/$q.mp4"
    private fun pseudoLegenda(curso: String, aula: String) = "$MP${seguro(curso)}/${seguro(aula)}/legenda.vtt"
    fun ehPseudo(u: String?) = u != null && u.startsWith(MP)

    /**
     * Seções do capítulo com os vídeos. Tudo vem do índice guardado; [rede] só
     * permite atualizar o índice quando ele não existe ainda.
     */
    fun secoes(ctx: Context, slug: String, cap: CapituloCurso, rede: Boolean, atualizar: Boolean, log: StringBuilder): List<Secao> {
        val a = arvore(ctx, slug, false, rede = rede, log = log)
        val c = (0 until (a.optJSONArray("caps")?.length() ?: 0)).mapNotNull { a.getJSONArray("caps").optJSONObject(it) }
            .firstOrNull { it.optString("id") == cap.chapterId } ?: return emptyList()
        val curso = curso(slug)
        val secoes = c.optJSONArray("s") ?: JSONArray()
        val r = (0 until secoes.length()).mapNotNull { i ->
            val s = secoes.getJSONObject(i)
            val vs = s.optJSONArray("v") ?: JSONArray()
            val videos = (0 until vs.length()).mapNotNull { j ->
                val v = vs.optJSONObject(j) ?: return@mapNotNull null
                val id = v.optString("id").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                if (atualizar) esquecerAula(curso, id)
                VideoAula("gr-" + seguro(id), v.optString("t"), pseudo(curso, id, "max"), v.optInt("d"), 0L,
                    pseudoLegenda(curso, id), economica = pseudo(curso, id, "eco"), minima = pseudo(curso, id, "min"))
            }
            Secao(s.getString("id"), s.optString("t"), videos).takeIf { videos.isNotEmpty() }
        }
        val n = r.sumOf { it.videos.size }
        // ordem montada (tópico do site e número de ordem de cada aula), para conferir no diagnóstico
        (0 until secoes.length()).forEach { i ->
            val vs = secoes.getJSONObject(i).optJSONArray("v") ?: JSONArray()
            for (j in 0 until vs.length()) vs.optJSONObject(j)?.let { v ->
                log.append("  ${j + 1}. ${v.optString("t").take(60)}  [tópico ${v.optString("tp").ifBlank { "?" }} · ordem ${v.optString("nr").ifBlank { "?" }}]\n")
            }
        }
        log.append("Gran Cursos · capítulo ${cap.chapterId} · $n vídeos · login salvo: ${
            CursoApi.cabecalhosPara(ctx, "$API/").keys.filter { LOGIN.containsMatchIn(it) || it == "Cookie" }.joinToString().ifBlank { "nenhum" }}\n")
        return r
    }

    /** Arquivos de uma aula, lidos da sala de aula do site (guardados por um tempo). */
    private class Info(val quando: Long, val fontes: List<Pair<Int, String>>, val legenda: String?,
                       val rotulos: Map<String, String> = emptyMap())   // link → nome que o site deu à qualidade
    private val infos = ConcurrentHashMap<String, Info>()

    /** Aulas sem legenda no site (não pergunta de novo a cada abertura). */
    private val semLegenda: MutableSet<String> = ConcurrentHashMap.newKeySet()

    private fun esquecerAula(curso: String, aula: String) { infos.remove("$curso|$aula") }

    /** Esquece o link guardado (endereço do app ou id "gr-…"): o próximo uso pede um novo. */
    fun esquecer(u: String?) {
        if (u == null) return
        when {
            ehPseudo(u) -> u.removePrefix(MP).split('/').let { p -> if (p.size >= 2) esquecerAula(original(p[0]), original(p[1])) }
            u.startsWith("gr-") -> { val a = original(u.removePrefix("gr-")); infos.keys.filter { it.endsWith("|$a") }.forEach { infos.remove(it) } }
        }
    }

    /** "1080p" → 1080, "720" → 720, "HD" → 720, "Full HD" → 1080; desconhecido → 0. */
    internal fun altura(rotulo: String): Int {
        Regex("(\\d{3,4})").find(rotulo)?.groupValues?.get(1)?.toIntOrNull()?.let { return it }
        val r = rotulo.lowercase()
        return when { "full" in r || "fhd" in r -> 1080; "hd" in r -> 720; "sd" in r -> 480; else -> 0 }
    }

    private fun absoluto(u: String) = when {
        u.startsWith("http") -> u
        u.startsWith("//") -> "https:$u"
        u.startsWith("/") -> SITE + u
        else -> u
    }

    private fun vence(u: String): Long? = Regex("[?&](?:expires|exp|e|Expires)=(\\d{9,13})").find(u)?.groupValues?.get(1)?.toLongOrNull()
        ?.let { if (it > 10_000_000_000L) it else it * 1000 }

    private fun info(ctx: Context, curso: String, aula: String): Info {
        val k = "$curso|$aula"
        infos[k]?.let { i ->
            val validade = i.fontes.mapNotNull { vence(it.second) }.minOrNull()
            val ok = if (validade != null) validade > System.currentTimeMillis() + 10 * 60_000L
                     else System.currentTimeMillis() - i.quando < 40 * 60_000L
            if (ok) return i
        }
        val o = JSONObject(get(ctx, "$SITE/aluno/sala-de-aula/video/co/${enc(curso)}/a/${enc(aula)}"))
        val player = o.optJSONObject("player") ?: o.optJSONObject("data")?.optJSONObject("player") ?: JSONObject()
        val fontes = ArrayList<Pair<Int, String>>()
        val rotulos = HashMap<String, String>()
        val src = player.optJSONArray("sources") ?: JSONArray()
        for (i in 0 until src.length()) {
            val s = src.optJSONObject(i) ?: continue
            val f = absoluto(s.optString("file").ifBlank { s.optString("src") })
            if (f.startsWith("http")) { fontes += altura(s.optString("label")) to f; rotulos[f] = s.optString("label") }
        }
        if (fontes.isEmpty()) player.optString("file").takeIf { it.isNotBlank() }?.let { fontes += 0 to absoluto(it) }
        val leg = (player.optJSONObject("caption")?.optString("src")
            ?: player.optJSONArray("captions")?.optJSONObject(0)?.optString("src")
            ?: player.optJSONArray("tracks")?.optJSONObject(0)?.optString("file"))
            ?.takeIf { it.isNotBlank() && it != "null" }?.let(::absoluto)
            ?: o.optJSONObject("_links")?.optString("legenda")?.takeIf { it.isNotBlank() && it != "null" }?.let(::absoluto)
        // altura desconhecida vai para o fim (tratada como a melhor) só se for a única
        val ordenadas = fontes.distinctBy { it.second }.sortedBy { it.first }
        return Info(System.currentTimeMillis(), ordenadas, leg, rotulos).also { infos[k] = it }
    }

    /** Troca o endereço fixo do app pelo link atual do arquivo na qualidade pedida. */
    fun resolver(ctx: Context, pseudo: String): String {
        val p = pseudo.removePrefix(MP).split('/')
        if (p.size < 3) return pseudo
        val curso = original(p[0]); val aula = original(p[1]); val q = p[2].substringBefore('.')
        val fs = info(ctx, curso, aula).fontes
        if (fs.isEmpty()) throw IOException("Esta aula do Gran não tem vídeo próprio para o app tocar (pode ser só PDF ou um vídeo do YouTube).")
        return escolherFonte(fs, q)
    }

    /** Fonte na qualidade pedida; [fs] em ordem crescente de altura (0 = desconhecida). Testada em QualidadeSitesTest. */
    internal fun escolherFonte(fs: List<Pair<Int, String>>, q: String): String {
        val conhecidas = fs.filter { it.first > 0 }
        val escolhida = when (q) {
            "eco" -> conhecidas.lastOrNull { it.first <= 480 } ?: conhecidas.firstOrNull() ?: fs.first()  // a melhor até 480p
            "min" -> conhecidas.firstOrNull() ?: fs.first()                                                 // a menor
            else -> conhecidas.lastOrNull() ?: fs.last()                                                    // a maior
        }
        return escolhida.second
    }

    /**
     * Só para o diagnóstico do download: as qualidades que o site ofereceu para a aula
     * (nome que o site deu e a altura que o app entendeu) e qual delas é o link [escolhido].
     */
    fun explicar(ctx: Context, pseudo: String, escolhido: String): String {
        val p = pseudo.removePrefix(MP).split('/')
        if (p.size < 3) return "Gran: endereço sem qualidade"
        val i = info(ctx, original(p[0]), original(p[1]))
        fun nome(f: Pair<Int, String>) = "\"" + i.rotulos[f.second].orEmpty().ifBlank { "sem nome" } + "\"" +
            if (f.first > 0) " (${f.first}p)" else " (altura desconhecida)"
        val ofereceu = i.fontes.joinToString(" · ") { nome(it) }
        val pegou = i.fontes.firstOrNull { it.second == escolhido }?.let { nome(it) } ?: "?"
        return "Gran ofereceu ${i.fontes.size}: $ofereceu\nGran: pedido \"${p[2].substringBefore('.')}\", o app pegou $pegou"
    }

    /** Baixa as legendas das aulas (WebVTT; converte se o site mandar SRT). Devolve quantas gravou. */
    fun baixarLegendas(ctx: Context, videos: List<VideoAula>, dir: File, gravar: (File, String) -> Unit): Int {
        val alvo = videos.filter { ehPseudo(it.legenda) && it.id !in semLegenda }
        if (alvo.isEmpty()) return 0
        val feitas = java.util.concurrent.atomic.AtomicInteger(0)
        val pool = Executors.newFixedThreadPool(3)
        try {
            pool.invokeAll(alvo.map { v -> Callable {
                runCatching {
                    val p = v.legenda!!.removePrefix(MP).split('/')
                    val leg = info(ctx, original(p[0]), original(p[1])).legenda
                    if (leg == null) { semLegenda += v.id; return@runCatching }
                    val c = URL(leg).openConnection() as HttpURLConnection
                    try {
                        c.connectTimeout = 10_000; c.readTimeout = 20_000
                        CursoApi.cabecalhosPara(ctx, leg).forEach { (k, x) -> c.setRequestProperty(k, x) }
                        if (c.responseCode in 200..299) {
                            val t = c.inputStream.use { String(it.readBytes(), Charsets.UTF_8) }.trimStart('\uFEFF')
                            val vtt = paraVtt(t)
                            if (vtt != null) { gravar(File(dir, "${v.id}.vtt"), vtt); feitas.incrementAndGet() } else semLegenda += v.id
                        }
                    } finally { c.disconnect() }
                }
            } }, 3, TimeUnit.MINUTES)
        } finally { pool.shutdownNow() }
        return feitas.get()
    }

    /** WebVTT como está; SRT vira WebVTT (vírgula dos milésimos → ponto). */
    internal fun paraVtt(t: String): String? {
        val s = t.trimStart()
        if (s.startsWith("WEBVTT")) return s
        if (!Regex("\\d{2}:\\d{2}:\\d{2},\\d{3}\\s*-->").containsMatchIn(s)) return null
        return "WEBVTT\n\n" + s.replace("\r\n", "\n")
            .replace(Regex("(\\d{2}:\\d{2}:\\d{2}),(\\d{3})"), "$1.$2")
    }
}
