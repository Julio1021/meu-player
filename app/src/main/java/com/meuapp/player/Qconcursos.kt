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
