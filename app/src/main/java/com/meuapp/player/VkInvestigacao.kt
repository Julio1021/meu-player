package com.meuapp.player

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/**
 * Investigação do VK Vídeo (vkvideo.ru / vk.com): lê as chamadas da API que a página
 * fez (capturadas pelo espiao.js, já SEM o código de acesso) e resume o que o app
 * precisa para montar as listas de gravação e tocar/baixar os vídeos.
 */
object VkInvestigacao {
    /** JSON com todas as chamadas (salvo junto com o relatório como vk-*.json). */
    var anexo: String? = null

    class Chamada(val nome: String, val metodo: String, val url: String, val corpo: String, val status: Int, val tamanho: Int, val texto: String)

    fun eh(url: String) = Regex("""(^|\.)(vkvideo\.ru|vk\.com|vk\.ru)(/|$|:)""", RegexOption.IGNORE_CASE)
        .containsMatchIn(url.substringAfter("://").substringBefore('/') + "/")

    /** JS que devolve tudo o que a página guardou. */
    const val JS = "JSON.stringify({vk:(window.__mpVk||[]),midia:(window.__mpMidia||[]).concat((window.__mpAchados||[]).map(function(a){return a.url;}))," +
        "dom:Array.prototype.slice.call(document.querySelectorAll('video,source,iframe')).slice(0,20).map(function(e){" +
        "return e.tagName.toLowerCase()+' src='+String(e.currentSrc||e.src||'').slice(0,200)+' class='+String(e.className||'').slice(0,60);})})"

    fun ler(bruto: String?): Triple<List<Chamada>, List<String>, List<String>> {
        val o = runCatching { JSONObject(JSONTokener(bruto).nextValue() as String) }.getOrElse { JSONObject() }
        val vk = o.optJSONArray("vk") ?: JSONArray()
        val ch = (0 until vk.length()).mapNotNull { i ->
            vk.optJSONObject(i)?.let {
                Chamada(it.optString("nome"), it.optString("metodo"), it.optString("url"), it.optString("corpo"),
                    it.optInt("status"), it.optInt("tamanho"), it.optString("texto"))
            }
        }
        fun lista(n: String) = o.optJSONArray(n)?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()
        return Triple(ch, lista("midia"), lista("dom"))
    }

    private val SEGREDO = Regex("""((?:^|[?&])(?:access_token|anonymous_token|refresh_token|auth_token|token|secret|password|hash|device_id)=)[^&]*""", RegexOption.IGNORE_CASE)
    private val SEGREDO_JSON = Regex(""""(access_token|anonymous_token|refresh_token|auth_token|token|secret|password|hash|device_id)"\s*:\s*"[^"]*"""", RegexOption.IGNORE_CASE)
    /** Segunda barreira: mesmo que algo escape do espiao.js, nada de código de acesso no relatório. */
    private fun limpo(t: String) = SEGREDO_JSON.replace(SEGREDO.replace(t, "$1•••")) { "\"${it.groupValues[1]}\":\"•••\"" }

    private fun curto(t: String, n: Int) = if (t.length > n) t.take(n) + "…" else t

    private fun params(corpo: String): Map<String, String> =
        corpo.split('&').mapNotNull { p -> p.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to runCatching { java.net.URLDecoder.decode(it[1], "UTF-8") }.getOrDefault(it[1]) } }.toMap()

    /** Procura objetos de vídeo (com owner_id + id + title) em qualquer resposta. */
    private fun videos(no: Any?, r: MutableList<JSONObject>, prof: Int = 0) {
        if (prof > 14 || r.size > 400) return
        when (no) {
            is JSONObject -> {
                if (no.has("owner_id") && no.has("id") && no.has("title") && (no.has("duration") || no.has("files") || no.has("player"))) r += no
                no.keys().forEach { videos(no.opt(it), r, prof + 1) }
            }
            is JSONArray -> for (i in 0 until no.length()) videos(no.opt(i), r, prof + 1)
        }
    }

    /** Procura listas (álbuns) — objetos com title + count/videos_count. */
    private fun albuns(no: Any?, r: MutableList<JSONObject>, prof: Int = 0) {
        if (prof > 14 || r.size > 300) return
        when (no) {
            is JSONObject -> {
                if (no.has("title") && no.has("id") && (no.has("count") || no.has("videos_count")) && !no.has("duration")) r += no
                no.keys().forEach { albuns(no.opt(it), r, prof + 1) }
            }
            is JSONArray -> for (i in 0 until no.length()) albuns(no.opt(i), r, prof + 1)
        }
    }

    private fun json(t: String): Any? = runCatching { JSONTokener(t.trimStart().removePrefix("<!--")).nextValue() }.getOrNull()

    fun executar(ctx: android.content.Context, pagina: String, chamadas: List<Chamada>, midia: List<String>, dom: List<String>): String {
        val sb = StringBuilder()
        fun l(s: String = "") { sb.append(s).append('\n') }
        l("INVESTIGAÇÃO — VK VÍDEO")
        l("Versão do app: ${runCatching { versaoApp(ctx) }.getOrDefault("?")}")
        l("Página: ${limpo(pagina)}")
        l("Chamadas capturadas: ${chamadas.size}   (o código de acesso foi escondido: •••)")
        l()
        if (chamadas.isEmpty()) {
            l("Nenhuma chamada da API foi capturada.")
            l("Dica: depois de atualizar o app, recarregue a página do VK, abra uma lista e dê play num vídeo; só então investigue.")
        }

        l("== CHAMADAS ==")
        chamadas.forEachIndexed { i, c ->
            val p = params(c.corpo)
            l("${i + 1}. ${c.nome}  [${c.metodo} ${c.status}]  ${c.tamanho} bytes")
            l("   url: ${curto(limpo(c.url), 220)}")
            if (p.isNotEmpty()) l("   parâmetros: " + p.entries.joinToString(", ") { "${it.key}=${curto(limpo(it.value), 80)}" })
            else if (c.corpo.isNotBlank()) l("   corpo: ${curto(limpo(c.corpo), 400)}")
            val j = json(c.texto)
            val erro = (j as? JSONObject)?.optJSONObject("error")
            if (erro != null) l("   ERRO: ${erro.optInt("error_code")} ${erro.optString("error_msg")}")
            else {
                val resp = (j as? JSONObject)?.opt("response")
                val chaves = when (resp) {
                    is JSONObject -> resp.keys().asSequence().take(25).joinToString(", ")
                    is JSONArray -> "lista com ${resp.length()} itens"
                    else -> (j as? JSONObject)?.keys()?.asSequence()?.take(25)?.joinToString(", ") ?: "(não é JSON)"
                }
                l("   resposta: $chaves")
            }
        }
        l()

        // Listas de gravação
        val als = ArrayList<JSONObject>()
        chamadas.forEach { albuns(json(it.texto), als) }
        val vistosAl = HashSet<String>()
        l("== LISTAS (ÁLBUNS) ENCONTRADAS ==")
        als.filter { vistosAl.add("${it.optLong("owner_id")}_${it.optLong("id")}") }.take(60).forEach {
            l("• ${it.optString("title")}  — id ${it.optLong("id")}, dono ${it.optLong("owner_id")}, " +
                "${it.optInt("count", it.optInt("videos_count"))} vídeos, privacidade ${it.opt("privacy_view") ?: it.opt("privacy") ?: "?"}")
        }
        if (vistosAl.isEmpty()) l("(nenhuma)")
        l()

        // Vídeos e arquivos
        val vs = ArrayList<JSONObject>()
        chamadas.forEach { videos(json(it.texto), vs) }
        val vistosV = HashSet<String>()
        l("== VÍDEOS ENCONTRADOS ==")
        vs.filter { vistosV.add("${it.optLong("owner_id")}_${it.optLong("id")}") }.take(40).forEach { v ->
            l("• ${v.optString("title")}  (${v.optLong("owner_id")}_${v.optLong("id")}, ${v.optInt("duration")} s)")
            v.optJSONObject("files")?.let { f ->
                l("   files: " + f.keys().asSequence().joinToString(", "))
                f.keys().asSequence().filter { it.startsWith("mp4") || it.startsWith("hls") || it.startsWith("dash") }.take(8)
                    .forEach { k -> l("     $k → ${curto(limpo(f.optString(k)), 160)}") }
            }
            v.optString("player").takeIf { it.isNotBlank() }?.let { l("   player: ${curto(limpo(it), 160)}") }
            if (v.has("access_key")) l("   tem access_key (necessário para vídeos privados)")
        }
        if (vistosV.isEmpty()) l("(nenhum — abra uma lista e dê play num vídeo antes de investigar)")
        l()

        l("== MÍDIA VISTA PELA PÁGINA ==")
        midia.distinct().takeLast(40).forEach { l("• ${curto(limpo(it), 200)}") }
        if (midia.isEmpty()) l("(nenhuma)")
        l()
        l("== PLAYER NA PÁGINA ==")
        dom.forEach { l("• ${limpo(it)}") }
        if (dom.isEmpty()) l("(nenhum)")

        anexo = JSONObject().apply {
            put("pagina", limpo(pagina))
            put("chamadas", JSONArray().apply {
                chamadas.forEach { c ->
                    put(JSONObject().put("nome", c.nome).put("metodo", c.metodo).put("status", c.status)
                        .put("url", limpo(c.url)).put("corpo", limpo(c.corpo)).put("resposta", limpo(c.texto)))
                }
            })
            put("midia", JSONArray(midia.distinct().map { limpo(it) }))
        }.toString()
        return sb.toString()
    }
}
