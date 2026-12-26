package com.meuapp.player

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Investigação do TeraBox: como o site lista as pastas e entrega os vídeos, para saber se dá para
 * montar playlists. A leitura é feita pela página (assets/terabox_sonda.js) e não muda nada na conta.
 * O relatório mostra nomes de pastas e vídeos, mas nenhum link completo, login ou token.
 */
object TeraboxInvestigacao {
    private val HOST = Regex("""(^|\.)([a-z0-9-]*terabox[a-z0-9-]*|1024tera|teraboxapp|dubox|4funbox|mirrobox|nephobox)\.(com|app|co|link|fun)$""", RegexOption.IGNORE_CASE)
    fun eh(url: String) = HOST.containsMatchIn(url.substringAfter("://", "").substringBefore('/').substringBefore('?').substringBefore(':'))

    const val JS_LER = "JSON.stringify(window.__mpTb||{pronto:false})"

    /** O código da sonda chamado com os endereços que o app viu a página pedir. */
    fun js(codigo: String, vistos: List<String>) = codigo.trim().trimEnd(';') + "(" + JSONArray(vistos).toString().replace("\u2028", "").replace("\u2029", "") + ");"

    private val CONSULTA = Regex("""([?&][A-Za-z0-9_.-]+=)([^&\s"•]+)""")
    private val LIVRES = setOf("type", "order", "desc", "num", "page", "category", "app_id", "channel", "clienttype", "web", "showempty", "folder")

    /** Segunda barreira: parâmetros fora da lista livre e sequências longas saem mascarados. */
    internal fun limpo(t: String) = Registro.semSegredos(CONSULTA.replace(t) { m ->
        if (m.groupValues[1].drop(1).dropLast(1) in LIVRES) m.value else m.groupValues[1] + "•••"
    }.replace(Regex("[A-Za-z0-9_%+=-]{40,}"), "•••"))

    private fun JSONArray?.objetos() = this?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }.orEmpty()
    private fun JSONArray?.textos() = this?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()

    /** [sonda] = o que JS_LER devolveu (texto JSON dentro de aspas, como o WebView entrega). */
    fun executar(pagina: String, sonda: String?): String {
        val sb = StringBuilder()
        fun l(s: String = "") { sb.append(limpo(s)).append('\n') }
        l("INVESTIGAÇÃO — TERABOX · Meu Player")
        l(SimpleDateFormat("dd/MM/yyyy HH:mm", Locale("pt", "BR")).format(Date()))
        l("Página: ${pagina.substringBefore('?').substringBefore('#')}")
        val o = runCatching { JSONObject(JSONTokener(sonda).nextValue() as String) }.getOrElse { JSONObject() }
        if (!o.optBoolean("pronto")) l("⚠️ A página não terminou de responder a tempo; o relatório pode estar incompleto.")
        o.optString("erro").takeIf { it.isNotBlank() }?.let { l("❌ $it") }
        val passos = o.optJSONArray("passos").objetos()
        val listas = passos.filter { it.optString("passo") == "listar" }
        val videos = passos.filter { it.optString("passo") == "video" }

        l(); l("═══ RESUMO ═══")
        l((if (listas.any { it.optInt("total") > 0 }) "✅" else "❌") + " Ler a pasta")
        l((if (listas.any { it.optInt("videos") > 0 }) "✅" else "❌") + " Achar vídeos")
        l((if (videos.any { it.optBoolean("m3u8") && it.optInt("partes") > 0 }) "✅" else "❌") + " Obter o vídeo para tocar")
        l("Proteção do vídeo: " + (videos.filter { it.optBoolean("m3u8") }.map { it.optString("cifra") }.distinct().joinToString().ifEmpty { "não deu para ver" }))

        l(); l("═══ 1. PASTAS ═══")
        if (listas.isEmpty()) l("(nenhuma resposta)")
        listas.forEach { p ->
            l("Pasta: ${p.optString("pasta")}")
            resposta(p, ::l)
            l("  ${p.optInt("total")} itens (até 100): ${p.optInt("pastas")} pastas, ${p.optInt("videos")} vídeos")
            p.optJSONArray("itens").objetos().forEach { i ->
                l("  ${if (i.optInt("d") == 1) "📁" else if (i.optInt("c") == 1) "🎬" else "📄"} ${i.optString("n")}" +
                    (if (i.optInt("d") == 1) "" else "  ·  ${i.optInt("mb")} MB") + (if (i.optInt("dur") > 0) "  ·  ${i.optInt("dur")} s" else ""))
            }
            l("  campos do item: ${p.optJSONArray("chavesItem").textos().joinToString()}")
        }

        l(); l("═══ 2. VÍDEO ═══")
        if (videos.isEmpty()) l("(nenhum vídeo testado)")
        videos.forEach { p ->
            l("Vídeo: ${p.optString("video")}")
            resposta(p, ::l)
            l("  tipo: ${p.optString("tipo")} · vídeo em partes: ${if (p.optBoolean("m3u8")) "sim" else "não"}")
            if (p.optBoolean("m3u8")) {
                l("  ${p.optInt("partes")} partes · ${p.optInt("segundos")} s · completo: ${if (p.optBoolean("fim")) "sim" else "não"} · cifra: ${p.optString("cifra")}")
                p.optJSONArray("qualidades").textos().takeIf { it.isNotEmpty() }?.let { l("  qualidades: ${it.joinToString()}") }
                l("  1ª parte: ${p.optString("parte")}")
            }
        }

        l(); l("═══ 3. PLAYER DA PÁGINA ═══")
        val pl = o.optJSONArray("player").objetos()
        if (pl.isEmpty()) l("(nenhum vídeo aberto — abra um vídeo e rode de novo para completar)")
        pl.forEach { l("${it.optString("origem")} · ${it.optInt("w")}x${it.optInt("h")} · ${it.optInt("dur")} s · ${if (it.optBoolean("tocando")) "tocando" else "parado"}") }
        l("Código da página (jsToken): ${if (o.optBoolean("temJsToken")) "usa (não mostrado)" else "não visto"}")

        l(); l("═══ 4. PEDIDOS DA PÁGINA ═══")
        o.optJSONArray("pedidos").objetos().ifEmpty { l("(nenhum visto)"); emptyList() }.forEach { l("${it.optInt("vezes")}x ${it.optString("k")}") }
        return sb.toString()
    }

    private fun resposta(p: JSONObject, l: (String) -> Unit) {
        l("  pedido${if (p.optBoolean("dePedidoDaPagina")) " (igual ao da página)" else ""}: ${p.optString("pedido")}")
        l("  HTTP ${p.optInt("http")}" + (if (p.isNull("errno")) "" else " · errno ${p.opt("errno")}") +
            (p.optString("msg").takeIf { it.isNotBlank() }?.let { " · $it" } ?: "") + (p.optString("erro").takeIf { it.isNotBlank() }?.let { " · falha: $it" } ?: ""))
        p.optJSONArray("chaves").textos().takeIf { it.isNotEmpty() }?.let { l("  campos: ${it.joinToString()}") }
    }
}
