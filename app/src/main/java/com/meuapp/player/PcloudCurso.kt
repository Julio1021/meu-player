package com.meuapp.player

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.text.Normalizer
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Pastas do pCloud como cursos, com as mesmas funções dos sites.
 *
 * Organização (como nas suas pastas):
 *  - a pasta escolhida é o curso;
 *  - cada subpasta é um capítulo (playlist); as pastas dentro dela, seções;
 *  - vídeos soltos na pasta do curso formam o capítulo "Vídeos da pasta" — e os que o
 *    próprio app enviou ("Capítulo - 01 - Aula") voltam a ficar separados por capítulo;
 *  - ordem natural dos nomes ("Aula 2" antes de "Aula 10");
 *  - legenda .srt/.vtt com o mesmo nome do vídeo; PDFs viram "Materiais" do capítulo.
 *
 * Vídeo: o app guarda um endereço fixo por arquivo e qualidade e troca pelo link atual
 * do pCloud na hora de tocar ou baixar (o link do pCloud vence em algumas horas).
 * Máxima = arquivo original; econômica/mínima = versões menores que o pCloud gera.
 */
object PcloudCurso {
    private const val MP = "https://my.pcloud.com/mp/"

    fun eh(slug: String) = slug.startsWith("pc-")
    fun slugDe(pasta: Long) = "pc-$pasta"
    private fun pastaDe(slug: String) = slug.removePrefix("pc-").toLongOrNull() ?: 0L
    fun urlDoCurso(slug: String) = "https://my.pcloud.com/#page=filemanager&folder=${pastaDe(slug)}"
    fun ehPseudo(u: String?) = u != null && u.startsWith(MP)

    private val VIDEO = setOf("mp4", "m4v", "mkv", "webm", "mov", "avi", "ts", "3gp", "mpg", "mpeg", "wmv", "flv")
    private val AUDIO = setOf("mp3", "m4a", "aac", "ogg", "opus", "wav", "flac")
    private val LEGENDA = setOf("srt", "vtt")

    private fun ext(nome: String) = nome.substringAfterLast('.', "").lowercase()
    private fun semExt(nome: String) = if ('.' in nome) nome.substringBeforeLast('.') else nome

    private fun ehMidia(o: JSONObject): Boolean {
        val e = ext(o.optString("name"))
        val tipo = o.optString("contenttype")
        return e in VIDEO || e in AUDIO || tipo.startsWith("video/") || tipo.startsWith("audio/") ||
            o.optInt("category") == 2 || o.optInt("category") == 3
    }
    private fun ehPdf(o: JSONObject) = ext(o.optString("name")) == "pdf" || o.optString("contenttype") == "application/pdf"
    private fun ehLegenda(o: JSONObject) = ext(o.optString("name")) in LEGENDA

    // ---------------------------------------------------------------- nomes e ordem

    private fun chaveTexto(s: String) = Normalizer.normalize(s, Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "").lowercase()

    /** Ordem natural: compara números pelo valor ("Aula 2" < "Aula 10"), sem acento e sem maiúsculas. */
    val ordemNatural = Comparator<String> { a, b ->
        val ra = Regex("\\d+|\\D+").findAll(chaveTexto(a)).map { it.value }.toList()
        val rb = Regex("\\d+|\\D+").findAll(chaveTexto(b)).map { it.value }.toList()
        for (i in 0 until minOf(ra.size, rb.size)) {
            val x = ra[i]; val y = rb[i]
            val c = if (x[0].isDigit() && y[0].isDigit()) {
                val nx = x.trimStart('0'); val ny = y.trimStart('0')
                if (nx.length != ny.length) nx.length - ny.length else nx.compareTo(ny).takeIf { it != 0 } ?: (x.length - y.length)
            } else x.compareTo(y)
            if (c != 0) return@Comparator c
        }
        ra.size - rb.size
    }

    /** Nome para a lista: sem extensão, sem "_" e espaços repetidos. */
    fun limpar(nome: String) = semExt(nome).replace('_', ' ').replace(Regex("\\s+"), " ").trim().ifBlank { nome }

    /** Base para achar a legenda do vídeo: "Aula 1.pt-br.srt" → "aula 1". */
    private fun baseLegenda(nome: String) = semExt(nome).replace(Regex("\\.(?:[a-z]{2,3})(?:[-_][a-z]{2,4})?$", RegexOption.IGNORE_CASE), "").lowercase()

    /** Nome dos arquivos que o app envia ao pCloud: "Capítulo - 01 - Aula". */
    private val DO_APP = Regex("^(.+?) - (\\d{2,4}) - (.+)$")

    // ---------------------------------------------------------------- índice

    private fun pasta(ctx: Context, slug: String) = File(File(ctx.filesDir, "cursos"), slug).apply { mkdirs() }
    private fun arquivoIndice(ctx: Context, slug: String) = File(pasta(ctx, slug), "indice_pc.json")
    private fun gravar(f: File, t: String) { val tmp = File(f.path + ".tmp"); tmp.writeText(t); tmp.renameTo(f) }

    private fun conteudo(o: JSONObject) = o.optJSONArray("contents") ?: JSONArray()
    private fun itens(o: JSONObject) = (0 until conteudo(o).length()).mapNotNull { conteudo(o).optJSONObject(it) }
    private fun pastas(o: JSONObject) = itens(o).filter { it.optBoolean("isfolder") }.sortedWith(compareBy(ordemNatural) { it.optString("name") })
    private fun arquivos(o: JSONObject) = itens(o).filter { !it.optBoolean("isfolder") }

    private fun duracao(o: JSONObject): Int = o.optString("duration").toDoubleOrNull()?.toInt()?.takeIf { it > 0 } ?: 0

    private fun temMidia(o: JSONObject): Boolean = arquivos(o).any(::ehMidia) || pastas(o).any(::temMidia)

    /** Vídeo (JSON do índice): id do arquivo, título, duração, tamanho e legenda (id do .srt/.vtt). */
    private fun video(o: JSONObject, titulo: String, legendas: Map<String, Long>) = JSONObject()
        .put("id", o.optLong("fileid")).put("t", titulo).put("d", duracao(o)).put("b", o.optLong("size"))
        .apply { legendas[baseLegenda(o.optString("name"))]?.let { put("l", it) } }

    private fun legendasDe(o: JSONObject) = arquivos(o).filter(::ehLegenda)
        .associate { baseLegenda(it.optString("name")) to it.optLong("fileid") }

    private fun midiasOrdenadas(o: JSONObject) = arquivos(o).filter(::ehMidia).sortedWith(compareBy(ordemNatural) { it.optString("name") })

    /** PDFs da pasta e das de dentro (com o caminho quando estão numa subpasta). */
    private fun materiais(o: JSONObject, caminho: String = ""): List<JSONObject> =
        arquivos(o).filter(::ehPdf).sortedWith(compareBy(ordemNatural) { it.optString("name") }).map {
            JSONObject().put("id", it.optLong("fileid")).put("t", caminho + limpar(it.optString("name"))).put("b", it.optLong("size"))
        } + pastas(o).flatMap { materiais(it, caminho + it.optString("name").trim() + " / ") }

    /** Capítulo a partir de uma pasta: os vídeos dela e, como seções, os das pastas de dentro. */
    private fun capitulo(f: JSONObject): JSONObject? {
        val secoes = JSONArray()
        fun juntar(p: JSONObject, titulo: String) {
            val leg = legendasDe(p)
            val vs = midiasOrdenadas(p).map { video(it, limpar(it.optString("name")), leg) }
            if (vs.isNotEmpty()) secoes.put(JSONObject().put("id", "f${p.optLong("folderid")}").put("t", titulo).put("v", JSONArray(vs)))
            pastas(p).forEach { sub -> juntar(sub, if (p === f) sub.optString("name").trim() else "$titulo / ${sub.optString("name").trim()}") }
        }
        juntar(f, f.optString("name").trim())
        if (secoes.length() == 0) return null
        return JSONObject().put("id", "f${f.optLong("folderid")}").put("t", f.optString("name").trim())
            .put("s", secoes).put("m", JSONArray(materiais(f)))
    }

    private fun montar(raiz: JSONObject): JSONObject {
        val caps = JSONArray()
        // 1) vídeos soltos na pasta do curso: os enviados pelo app voltam a formar capítulos
        val leg = legendasDe(raiz)
        val soltos = midiasOrdenadas(raiz)
        val doApp = soltos.mapNotNull { o -> DO_APP.find(semExt(o.optString("name")))?.let { m -> o to m } }
        val grupos = doApp.groupBy { it.second.groupValues[1].trim() }.filter { it.value.size >= 2 }
        val agrupados = grupos.values.flatten().map { it.first }.toSet()
        grupos.entries.sortedWith(compareBy(ordemNatural) { it.key }).forEach { (nome, lista) ->
            val vs = lista.sortedWith(compareBy({ it.second.groupValues[2].toInt() }, { it.first.optString("name") }))
                .map { (o, m) -> video(o, m.groupValues[3].replace('_', ' ').trim(), leg) }
            val id = "g" + Integer.toHexString(nome.lowercase().hashCode())
            caps.put(JSONObject().put("id", id).put("t", nome).put("de", "Enviados pelo app")
                .put("s", JSONArray().put(JSONObject().put("id", id).put("t", nome).put("v", JSONArray(vs)))).put("m", JSONArray()))
        }
        val resto = soltos.filter { it !in agrupados }
        val subpastas = pastas(raiz).filter(::temMidia)
        if (resto.isNotEmpty()) {
            val t = if (subpastas.isEmpty() && grupos.isEmpty()) raiz.optString("name").trim().ifBlank { "Vídeos" } else "Vídeos da pasta"
            val id = "f${raiz.optLong("folderid")}"
            caps.put(JSONObject().put("id", id).put("t", t).put("de", "")
                .put("s", JSONArray().put(JSONObject().put("id", id).put("t", t).put("v", JSONArray(resto.map { video(it, limpar(it.optString("name")), leg) }))))
                .put("m", JSONArray(arquivos(raiz).filter(::ehPdf).sortedWith(compareBy(ordemNatural) { it.optString("name") })
                    .map { JSONObject().put("id", it.optLong("fileid")).put("t", limpar(it.optString("name"))).put("b", it.optLong("size")) }))))
        }
        // 2) cada subpasta é um capítulo
        subpastas.forEach { f -> capitulo(f)?.let { caps.put(it.put("de", "")) } }
        return JSONObject().put("nome", raiz.optString("name").trim()).put("caps", caps)
    }

    private fun baixarArvore(ctx: Context, slug: String): JSONObject {
        val r = Pcloud.api(ctx, "listfolder", mapOf("folderid" to pastaDe(slug).toString(), "recursive" to "1"))
        val raiz = r.optJSONObject("metadata") ?: throw IOException("O pCloud não devolveu a pasta.")
        val a = montar(raiz)
        if ((a.optJSONArray("caps")?.length() ?: 0) == 0)
            throw IOException("Não achei vídeos na pasta \"${raiz.optString("name")}\" nem nas pastas de dentro.")
        synchronized(this) { gravar(arquivoIndice(ctx, slug), a.toString()) }
        return a
    }

    @Volatile private var atualizandoPorTras = false

    /** Índice guardado (abre na hora); busca de novo quando pedido, quando não há, ou por trás se tem mais de 2 h. */
    private fun arvore(ctx: Context, slug: String, atualizar: Boolean, rede: Boolean): JSONObject {
        val f = arquivoIndice(ctx, slug)
        val salvo = if (f.exists()) runCatching { JSONObject(f.readText()) }.getOrNull() else null
        if (salvo != null && !atualizar) {
            if (rede && !atualizandoPorTras && System.currentTimeMillis() - f.lastModified() > 2 * 3600_000L) {
                atualizandoPorTras = true
                val app = ctx.applicationContext
                Thread {
                    try { baixarArvore(app, slug) } catch (e: Exception) { Registro.erro(app, "pCloud", "não atualizou a pasta do curso", e) }
                    finally { atualizandoPorTras = false }
                }.start()
            }
            return salvo
        }
        if (!rede) return salvo ?: throw IOException("A pasta deste curso do pCloud ainda não foi lida.")
        return baixarArvore(ctx, slug)
    }

    private fun caps(a: JSONObject) = (0 until (a.optJSONArray("caps")?.length() ?: 0)).mapNotNull { a.getJSONArray("caps").optJSONObject(it) }

    fun indice(ctx: Context, slug: String, atualizar: Boolean): IndiceCurso {
        val a = arvore(ctx, slug, atualizar, rede = true)
        val lista = caps(a).mapIndexed { i, c ->
            val secoes = c.optJSONArray("s") ?: JSONArray()
            val itens = (0 until secoes.length()).map { j -> secoes.getJSONObject(j).let { it.getString("id") to it.optString("t") } }
            val vids = (0 until secoes.length()).flatMap { j ->
                val v = secoes.getJSONObject(j).optJSONArray("v") ?: JSONArray()
                (0 until v.length()).mapNotNull { v.optJSONObject(it) }
            }
            val n = vids.size
            val m = c.optJSONArray("m")?.length() ?: 0
            val de = c.optString("de")
            val desc = (if (de.isNotBlank()) "$de · " else "") + "$n ${if (n == 1) "vídeo" else "vídeos"}" +
                (if (m > 0) " · $m ${if (m == 1) "material" else "materiais"}" else "")
            CapituloCurso(c.getString("id"), c.optString("t").ifBlank { "Capítulo ${i + 1}" }, i, itens, itens.map { it.first }.toSet(),
                emptyMap(), vids.sumOf { it.optInt("d") }, desc)
        }
        val nome = a.optString("nome").ifBlank { "Pasta do pCloud" }
        CursoApi.registrarCurso(ctx, slug, nome)
        return IndiceCurso(slug, pastaDe(slug).toString(), nome, lista)
    }

    private fun pseudo(id: Long, q: String) = "$MP$id/$q.mp4"
    private fun pseudoLegenda(id: Long) = "${MP}leg/$id.vtt"

    fun secoes(ctx: Context, slug: String, cap: CapituloCurso, rede: Boolean, atualizar: Boolean, log: StringBuilder): List<Secao> {
        val a = arvore(ctx, slug, false, rede)
        val c = caps(a).firstOrNull { it.optString("id") == cap.chapterId } ?: return emptyList()
        val secoes = c.optJSONArray("s") ?: JSONArray()
        val r = (0 until secoes.length()).mapNotNull { i ->
            val s = secoes.getJSONObject(i)
            val vs = s.optJSONArray("v") ?: JSONArray()
            val videos = (0 until vs.length()).mapNotNull { j ->
                val v = vs.optJSONObject(j) ?: return@mapNotNull null
                val id = v.optLong("id").takeIf { it > 0 } ?: return@mapNotNull null
                if (atualizar) esquecer("pc-$id")
                VideoAula("pc-$id", v.optString("t"), pseudo(id, "max"), v.optInt("d"), v.optLong("b"),
                    v.optLong("l").takeIf { it > 0 }?.let(::pseudoLegenda),
                    economica = pseudo(id, "eco"), minima = pseudo(id, "min"))
            }
            Secao(s.getString("id"), s.optString("t"), videos).takeIf { videos.isNotEmpty() }
        }
        log.append("pCloud · capítulo ${cap.chapterId} · ${r.size} seções · ${r.sumOf { it.videos.size }} vídeos · " +
            "${c.optJSONArray("m")?.length() ?: 0} materiais · conectado: ${Pcloud.conectado(ctx)}\n")
        return r
    }

    /** PDFs do capítulo (nome, id do arquivo, tamanho), do índice guardado. */
    fun materiais(ctx: Context, slug: String, capitulo: String): List<Triple<String, Long, Long>> = runCatching {
        val c = caps(arvore(ctx, slug, false, rede = false)).firstOrNull { it.optString("id") == capitulo } ?: return emptyList()
        val m = c.optJSONArray("m") ?: return emptyList()
        (0 until m.length()).mapNotNull { m.optJSONObject(it) }.map { Triple(it.optString("t"), it.optLong("id"), it.optLong("b")) }
    }.getOrDefault(emptyList())

    // ---------------------------------------------------------------- links

    private class Link(val url: String, val vence: Long)
    private val links = ConcurrentHashMap<String, Link>()

    private fun valido(l: Link?) = l != null && l.vence > System.currentTimeMillis() + 10 * 60_000L

    /** Validade que o pCloud informa ("expires"), ou 3 h. */
    private fun vence(r: JSONObject): Long = runCatching {
        java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss Z", java.util.Locale.US).parse(r.optString("expires"))!!.time
    }.getOrDefault(System.currentTimeMillis() + 3 * 3600_000L)

    private fun original(ctx: Context, id: Long): String {
        val k = "$id|max"
        links[k]?.takeIf(::valido)?.let { return it.url }
        val r = Pcloud.api(ctx, "getfilelink", mapOf("fileid" to id.toString(), "skipfilename" to "1"))
        val u = "https://" + r.getJSONArray("hosts").getString(0) + r.getString("path")
        links[k] = Link(u, vence(r))
        return u
    }

    /** Versões que o pCloud gera do vídeo: (altura, link), da menor para a maior. */
    private fun versoes(ctx: Context, id: Long): List<Pair<Int, String>> {
        val r = Pcloud.api(ctx, "getvideolinks", mapOf("fileid" to id.toString(), "skipfilename" to "1"))
        val vs = r.optJSONArray("variants") ?: return emptyList()
        val fim = vence(r)
        return (0 until vs.length()).mapNotNull { i ->
            val v = vs.optJSONObject(i) ?: return@mapNotNull null
            if (v.optBoolean("isoriginal")) return@mapNotNull null
            val h = v.optJSONArray("hosts")?.optString(0)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val p = v.optString("path").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            minOf(v.optInt("height"), v.optInt("width")).let { alt -> (if (alt > 0) alt else v.optInt("height")) to "https://$h$p" }
        }.sortedBy { it.first }.also { lista -> lista.forEach { (a, u) -> links["$id|$a"] = Link(u, fim) } }
    }

    /** Troca o endereço fixo do app pelo link atual (qualidade pedida; sem versão menor, o original). */
    fun resolver(ctx: Context, pseudo: String): String {
        val resto = pseudo.removePrefix(MP)
        if (resto.startsWith("leg/")) {
            val id = resto.removePrefix("leg/").substringBefore('.').toLong()
            return original(ctx, id)
        }
        val id = resto.substringBefore('/').toLongOrNull() ?: return pseudo
        val q = resto.substringAfter('/').substringBefore('.')
        if (q == "max") return original(ctx, id)
        links["$id|$q"]?.takeIf(::valido)?.let { return it.url }
        val escolhido = runCatching {
            val vs = versoes(ctx, id)
            when (q) {
                "eco" -> vs.lastOrNull { it.first in 1..480 } ?: vs.firstOrNull()
                else -> vs.firstOrNull()
            }?.second
        }.getOrNull()
        val u = escolhido ?: original(ctx, id)   // o pCloud ainda não preparou versões menores: o original
        links["$id|$q"] = Link(u, System.currentTimeMillis() + if (escolhido != null) 3 * 3600_000L else 30 * 60_000L)
        return u
    }

    /** Esquece os links guardados (endereço do app ou id "pc-…"). */
    fun esquecer(u: String?) {
        if (u == null) return
        val id = when {
            u.startsWith("pc-") -> u.removePrefix("pc-")
            ehPseudo(u) -> u.removePrefix(MP).removePrefix("leg/").substringBefore('/').substringBefore('.')
            else -> return
        }
        links.keys.filter { it.startsWith("$id|") }.forEach { links.remove(it) }
    }

    /** Link para abrir um material (PDF). */
    fun linkMaterial(ctx: Context, id: Long): String = original(ctx, id)

    // ---------------------------------------------------------------- legendas

    fun baixarLegendas(ctx: Context, videos: List<VideoAula>, dir: File, gravar: (File, String) -> Unit): Int {
        val alvo = videos.filter { ehPseudo(it.legenda) }
        if (alvo.isEmpty()) return 0
        val feitas = java.util.concurrent.atomic.AtomicInteger(0)
        val pool = Executors.newFixedThreadPool(3)
        try {
            pool.invokeAll(alvo.map { v -> Callable {
                runCatching {
                    val c = URL(resolver(ctx, v.legenda!!)).openConnection() as HttpURLConnection
                    try {
                        c.connectTimeout = 10_000; c.readTimeout = 20_000
                        if (c.responseCode in 200..299) {
                            val t = c.inputStream.use { String(it.readBytes(), Charsets.UTF_8) }.trimStart('\uFEFF')
                            Gran.paraVtt(t)?.let { gravar(File(dir, "${v.id}.vtt"), it); feitas.incrementAndGet() }
                        }
                    } finally { c.disconnect() }
                }.onFailure { Registro.erro(ctx, "pCloud", "legenda de \"${v.nome.take(50)}\"", it) }
            } }, 3, TimeUnit.MINUTES)
        } finally { pool.shutdownNow() }
        return feitas.get()
    }

    // ---------------------------------------------------------------- escolher a pasta

    /** Uma pasta para o navegador: subpastas (id, nome) e quantas mídias há direto nela. */
    class Pasta(val id: Long, val nome: String, val pai: Long?, val subpastas: List<Pair<Long, String>>, val midias: Int, val pdfs: Int)

    fun abrirPasta(ctx: Context, id: Long): Pasta {
        val r = Pcloud.api(ctx, "listfolder", mapOf("folderid" to id.toString()))
        val m = r.getJSONObject("metadata")
        val pai = m.optLong("parentfolderid", -1).takeIf { it >= 0 && id != 0L }
        return Pasta(id, if (id == 0L) "Meu pCloud" else m.optString("name"), pai,
            pastas(m).map { it.optLong("folderid") to it.optString("name") },
            arquivos(m).count(::ehMidia), arquivos(m).count(::ehPdf))
    }
}
