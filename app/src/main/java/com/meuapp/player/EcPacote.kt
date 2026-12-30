package com.meuapp.player

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.io.IOException

/**
 * Pacote do Estratégia Concursos (…/app/dashboard/pacote/{número}): um conjunto de matérias. Nas Playlists é um cartão só
 * ("ep-{número}"); cada matéria dele continua sendo o curso de sempre ("ec-{número}"), lido quando é aberto.
 *
 * A lista vem dos links da página ([daPagina], assets/pacote.js) e, quando dá para confirmar que é a mesma, do endereço
 * de onde o próprio site a lê ([doServidor]) — é o que permite atualizar sem abrir o site. Só texto, nenhum vídeo.
 */
object EcPacote {
    data class Materia(val id: String, val nome: String) { val slug get() = "ec-$id" }
    data class Lido(val nome: String, val materias: List<Materia>, val rota: String = "")

    fun eh(slug: String) = slug.startsWith("ep-")
    fun slugDe(id: String) = "ep-$id"
    fun idDaUrl(url: String?): String? =
        Regex("^https://(?:www\\.)?estrategiaconcursos\\.com\\.br/app/dashboard/pacotes?/(\\d+)").find(url ?: "")?.groupValues?.get(1)
    fun urlDoPacote(slug: String) = "https://www.estrategiaconcursos.com.br/app/dashboard/pacote/${slug.removePrefix("ep-")}"

    // ------------------------------------------------------------ leitura (sem Android: testada em EcPacoteTest)

    /** O que o pacote.js viu na página. */
    fun daPagina(json: String?): Lido = runCatching {
        val o = JSONObject(json!!)
        val a = o.optJSONArray("materias") ?: JSONArray()
        Lido(o.optString("nome").trim(), (0 until a.length()).mapNotNull { a.optJSONObject(it) }
            .map { Materia(it.optString("id"), it.optString("nome").trim()) }.filter { numero(it.id) }.distinctBy { it.id })
    }.getOrDefault(Lido("", emptyList()))

    private fun numero(s: String) = s.isNotEmpty() && s.length < 15 && s.all { it.isDigit() }
    private val LISTA = Regex("(cursos?|disciplinas?|mat[eé]rias?)$", RegexOption.IGNORE_CASE)
    private fun JSONObject.texto(vararg nomes: String) =
        nomes.firstNotNullOfOrNull { k -> (opt(k) as? String)?.trim()?.takeIf { it.isNotBlank() && it != "null" } }.orEmpty()
    private fun JSONObject.id(vararg nomes: String) =
        nomes.firstNotNullOfOrNull { k -> opt(k)?.takeIf { it is Number || it is String }?.toString()?.takeIf(::numero) }.orEmpty()

    /** Matérias do pacote [id] numa resposta do site; null = a resposta não é deste pacote. */
    fun doServidor(txt: String, id: String, url: String): Lido? {
        val raiz = runCatching { JSONTokener(txt).nextValue() }.getOrNull() ?: return null
        val dono = donoDe(raiz, id, 0) ?: raiz.takeIf { Regex("pacotes?/$id(?:\\D|$)").containsMatchIn(url.substringBefore('?')) } ?: return null
        val r = LinkedHashMap<String, Materia>()
        juntarDe(dono, r, 0)
        val o = dono as? JSONObject
        val nome = (o?.optJSONObject("data") ?: o)?.texto("nome", "titulo", "title", "name").orEmpty()
        return if (r.isEmpty()) null else Lido(nome, r.values.toList(), url)
    }

    /** O objeto do pacote: tem o número dele e uma lista de matérias dentro. */
    private fun donoDe(no: Any?, id: String, prof: Int): Any? {
        if (prof > 8) return null
        when (no) {
            is JSONObject -> {
                if (no.id("pacote_id", "id_pacote", "id") == id && LinkedHashMap<String, Materia>().also { juntarDe(no, it, 0) }.isNotEmpty()) return no
                no.keys().forEach { k -> donoDe(no.opt(k), id, prof + 1)?.let { return it } }
            }
            is JSONArray -> for (i in 0 until no.length()) donoDe(no.opt(i), id, prof + 1)?.let { return it }
        }
        return null
    }

    private fun juntarDe(no: Any?, r: LinkedHashMap<String, Materia>, prof: Int) {
        if (prof > 6) return
        when (no) {
            is JSONObject -> no.keys().forEach { k ->
                val v = no.opt(k)
                if (v is JSONArray && LISTA.containsMatchIn(k)) for (i in 0 until v.length()) {
                    val x = v.optJSONObject(i) ?: continue
                    val c = x.optJSONObject("curso") ?: x
                    val id = c.id("curso_id", "id_curso", "id"); val nome = c.texto("nome", "titulo", "title", "name")
                    if (id.isNotEmpty() && nome.isNotEmpty()) r.getOrPut(id) { Materia(id, nome) } else juntarDe(x, r, prof + 1)
                } else juntarDe(v, r, prof + 1)
            }
            is JSONArray -> for (i in 0 until no.length()) juntarDe(no.opt(i), r, prof + 1)
        }
    }

    /**
     * Página e servidor: vale a lista do servidor só se ela for a mesma da página (pelo menos metade dos links dela);
     * senão os números podem ser de outra coisa, como a matrícula. Página sem links: quem chama confere uma matéria.
     */
    fun escolher(pagina: Lido, servidor: Lido?): Lido {
        if (servidor == null) return pagina
        val ids = servidor.materias.map { it.id }.toSet()
        if (pagina.materias.isNotEmpty() && pagina.materias.count { it.id in ids } * 2 < pagina.materias.size) return pagina
        return servidor.copy(nome = servidor.nome.ifBlank { pagina.nome })
    }

    /** Leitura nova sobre a guardada. A página pode mostrar as matérias aos poucos: a que já era conhecida não some. */
    fun juntar(antes: Lido?, novo: Lido): Lido {
        val nomes = antes?.materias.orEmpty().associate { it.id to it.nome }
        val agora = novo.materias.map { m -> if (m.nome.isBlank()) m.copy(nome = nomes[m.id].orEmpty()) else m }
        val ids = agora.map { it.id }.toSet()
        val resto = if (novo.rota.isNotBlank()) emptyList() else antes?.materias.orEmpty().filter { it.id !in ids }
        // o nome que veio do servidor é o do pacote mesmo; o da página é só o título mais provável
        val nome = if (novo.rota.isBlank() && antes?.rota?.isNotBlank() == true && antes.nome.isNotBlank()) antes.nome else novo.nome.ifBlank { antes?.nome.orEmpty() }
        return Lido(nome, agora + resto, novo.rota.ifBlank { antes?.rota.orEmpty() })
    }

    /** Endereços que o site usou e que podem ser a lista do pacote, do mais provável para o menos. */
    fun rotas(pedidos: List<String>, id: String): List<String> = pedidos.distinct().asReversed().mapNotNull { u ->
        val c = u.substringBefore('?').substringBefore('#').lowercase()
        val peso = when {
            Regex("\\.(js|css|png|jpe?g|svg|webp|gif|woff2?|ico|pdf|mp4|m3u8|json)$").containsMatchIn(c) || c.contains("/aula") -> return@mapNotNull null
            Regex("/$id(/|$)").containsMatchIn(c) -> 0
            c.contains("pacote") -> 1
            Regex("/cursos?/?$").containsMatchIn(c) -> 2
            else -> return@mapNotNull null
        }
        peso to u
    }.sortedBy { it.first }.map { it.second }.take(4)

    // ------------------------------------------------------------ guardado no aparelho

    private val memoria = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, Lido>>()
    private fun arquivo(ctx: Context, slug: String) = File(File(File(ctx.filesDir, "cursos"), slug), "indice.json")

    fun guardado(ctx: Context, slug: String): Lido? {
        val f = arquivo(ctx, slug); val t = f.lastModified()
        if (t == 0L) return null
        memoria[slug]?.let { (q, l) -> if (q == t) return l }
        return runCatching {
            val o = JSONObject(f.readText())
            daPagina(o.toString()).copy(rota = o.optString("rota"))
        }.getOrNull()?.takeIf { it.materias.isNotEmpty() }?.also { memoria[slug] = t to it }
    }

    @Synchronized
    fun guardar(ctx: Context, slug: String, l: Lido) {
        val f = arquivo(ctx, slug); f.parentFile?.mkdirs()
        val o = JSONObject().put("nome", l.nome).put("rota", l.rota)
            .put("materias", JSONArray().apply { l.materias.forEach { put(JSONObject().put("id", it.id).put("nome", it.nome)) } })
        val tmp = File(f.path + ".tmp"); tmp.writeText(o.toString())
        if (!tmp.renameTo(f)) throw IOException("não consegui guardar o pacote")
        memoria[slug] = f.lastModified() to l
    }

    fun apagar(ctx: Context, slug: String) { arquivo(ctx, slug).delete(); memoria.remove(slug) }

    fun nomeDa(m: Materia) = m.nome.ifBlank { "Matéria ${m.id}" }

    /** Matérias (slugs) dos pacotes que estão na lista [cursos]. */
    fun materiasDe(ctx: Context, cursos: Collection<String>): Set<String> =
        cursos.filter(::eh).flatMapTo(HashSet()) { p -> guardado(ctx, p)?.materias.orEmpty().map { it.slug } }

    /** O pacote (da lista de cursos) a que a matéria pertence, o usado por último; null = matéria avulsa. */
    fun pacoteDe(ctx: Context, slug: String): String? = if (!CursoApi.ehConcursos(slug)) null else
        CursoApi.cursos(ctx).firstOrNull { (p, _) -> eh(p) && guardado(ctx, p)?.materias.orEmpty().any { it.slug == slug } }?.first

    /** O pacote no formato dos cursos: cada matéria no lugar de um capítulo (a tela das Playlists desenha à parte). */
    fun indice(ctx: Context, slug: String, atualizar: Boolean): IndiceCurso {
        var l = guardado(ctx, slug)
        val rota = l?.rota.orEmpty()
        if (atualizar && rota.isNotBlank()) {
            val novo = doServidor(CursoApi.lerEc(ctx, rota), slug.removePrefix("ep-"), rota)
                ?: throw IOException("O site não mandou a lista de matérias. Abra o pacote na aba Site.")
            l = juntar(l, novo); guardar(ctx, slug, l)
        }
        if (l == null) throw IOException("Abra o pacote na aba Site para o app ler as matérias.")
        return IndiceCurso(slug, slug.removePrefix("ep-"), l.nome, l.materias.mapIndexed { i, m ->
            CapituloCurso(m.id, nomeDa(m), i, emptyList(), emptySet(), emptyMap(), 0)
        })
    }

    // ------------------------------------------------------------ página aberta

    /** Procura a lista no servidor: nas respostas que a página recebeu e nos endereços que ela pediu. */
    private fun buscarServidor(ctx: Context, id: String, bruto: String?, pedidos: List<String>, pagina: Lido, nota: (String) -> Unit = {}): Lido? {
        fun serve(l: Lido) = if (pagina.materias.isNotEmpty()) escolher(pagina, l) !== pagina
            // sem links na página para comparar: a primeira matéria precisa abrir como curso
            else runCatching { CursoApi.lerEc(ctx, "https://api.estrategiaconcursos.com.br/api/aluno/curso/${l.materias.first().id}") }.isSuccess
        runCatching { JSONObject(bruto!!).optJSONArray("resp") }.getOrNull()?.let { a ->
            for (i in a.length() - 1 downTo 0) {
                val r = a.optJSONArray(i) ?: continue
                val url = r.optString(0).takeIf { it.startsWith("https://") } ?: continue
                val l = doServidor(r.optString(1), id, url) ?: continue
                nota("resposta da página ${curta(url)}: ${l.materias.size} matérias")
                if (serve(l)) return l
            }
        }
        rotas(pedidos, id).forEach { u ->
            val txt = try { CursoApi.lerEc(ctx, u) } catch (e: Exception) {
                nota("${curta(u)}: ${Registro.semSegredos(e.message ?: e.javaClass.simpleName)}"); return@forEach
            }
            val l = doServidor(txt, id, u)
            nota("${curta(u)}: ${txt.length / 1024} KB, ${l?.materias?.size?.let { "$it matérias" } ?: "não é a lista deste pacote"}")
            if (l == null) nota(Investigacao.resumoJson(txt)) else if (serve(l)) return l else nota("números diferentes dos links da página: não usei")
        }
        return null
    }

    private fun curta(u: String) = u.substringBefore('?').removePrefix("https://")

    /** Junta página + servidor, guarda e põe o pacote na lista. Devolve (quantas havia antes, agora). Fora da thread principal. */
    fun registrar(ctx: Context, id: String, bruto: String?, pedidos: List<String>, comServidor: Boolean): Pair<Int, Int> {
        val slug = slugDe(id)
        val pagina = daPagina(bruto)
        val antes = guardado(ctx, slug)
        val lido = escolher(pagina, if (comServidor) buscarServidor(ctx, id, bruto, pedidos, pagina) else null)
        if (lido.materias.isEmpty()) return (antes?.materias?.size ?: 0) to (antes?.materias?.size ?: 0)
        val novo = juntar(antes, lido)
        if (novo != antes) guardar(ctx, slug, novo)
        CursoApi.registrarCurso(ctx, slug, novo.nome)
        return (antes?.materias?.size ?: 0) to novo.materias.size
    }

    /** Relatório do "Investigar o curso". Não muda nada do que está guardado. */
    fun testar(ctx: Context, id: String, bruto: String?, pedidos: List<String>): String {
        val sb = StringBuilder(); fun l(t: String) { sb.append(t).append('\n') }
        val pagina = daPagina(bruto)
        val o = runCatching { JSONObject(bruto!!) }.getOrNull()
        l("Pacote $id do Estratégia Concursos")
        l("Nome na página: ${pagina.nome.ifBlank { "não achei" }} · página ${o?.optString("pronta") ?: "não respondeu"}")
        l("${if (pagina.materias.isEmpty()) "❌" else "✅"} Links de matéria na página: ${pagina.materias.size}" +
            (o?.optInt("fora")?.takeIf { it > 0 }?.let { " (mais $it no menu, ignorados)" } ?: ""))
        pagina.materias.take(60).forEach { l("   ${it.id} · ${it.nome.ifBlank { "(sem nome)" }}") }
        l("Pedidos do site ao servidor: ${pedidos.size}")
        pedidos.map(::curta).distinct().takeLast(25).forEach { l("   $it") }
        val s = buscarServidor(ctx, id, bruto, pedidos, pagina) { l("   → $it") }
        l(if (s == null) "ℹ️ Lista direto do servidor: não achei" + (if (pagina.materias.isNotEmpty()) " (uso os links da página)" else "")
            else "✅ Lista direto do servidor: \"${s.nome}\" · ${s.materias.size} matérias")
        escolher(pagina, s).materias.firstOrNull()?.let { m ->
            l(runCatching { JSONObject(CursoApi.lerEc(ctx, "https://api.estrategiaconcursos.com.br/api/aluno/curso/${m.id}")).getJSONObject("data").getJSONArray("aulas").length() }.fold(
                { "✅ Abrir \"${nomeDa(m)}\": $it aulas" }, { e -> "❌ Abrir \"${nomeDa(m)}\": ${Registro.semSegredos(e.message ?: e.javaClass.simpleName)}" }))
        }
        l("Guardado no app: ${guardado(ctx, slugDe(id))?.let { "${it.materias.size} matérias" + if (it.rota.isBlank()) ", só pela página" else ", atualiza sozinho" } ?: "nada ainda"}")
        return Registro.semSegredos(sb.toString())
    }
}
