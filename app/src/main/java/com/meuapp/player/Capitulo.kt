package com.meuapp.player

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Monta a lista de vídeos do capítulo aberto: acha o capítulo no índice do curso
 * (cached-toc), pede ao servidor os dados de cada item dele e junta os vídeos
 * originais (.mp4), na ordem do índice.
 */
object Capitulo {

    class Grupo(val titulo: String, val videos: List<VideoPagina>)
    class Resultado(val titulo: String, val grupos: List<Grupo>, val diagnostico: String) {
        val videos get() = grupos.flatMap { it.videos }
        val duracao get() = videos.sumOf { it.duracao }
    }

    private val UUID = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
    private const val API = "https://api.estrategia.com"

    private fun titulo(o: JSONObject?): String {
        if (o == null) return ""
        for (k in listOf("title", "name", "titulo", "nome", "label")) {
            val v = o.optString(k)
            if (v.isNotBlank() && v.length < 200) return v.trim()
        }
        return ""
    }

    /**
     * [api]: respostas da API guardadas pela página (url → texto);
     * [caminhos]: endereços acessados (para achar o capítulo e o item abertos).
     */
    fun montar(cliente: HlsCliente, api: List<Pair<String, String>>, caminhos: List<String>): Resultado {
        val log = StringBuilder()
        fun l(s: String) { log.append(s).append('\n') }

        val capituloId = caminhos.asReversed().firstNotNullOfOrNull { Regex("/chapters?/(${UUID.pattern})").find(it)?.groupValues?.get(1) }
        val itemId = caminhos.asReversed().firstNotNullOfOrNull { Regex("/items/(${UUID.pattern})").find(it)?.groupValues?.get(1) }
        l("Capítulo aberto: ${capituloId ?: "?"} · item aberto: ${itemId ?: "?"}")

        val toc = api.lastOrNull { it.first.contains("cached-toc") }?.second
        l("Índice do curso: ${if (toc == null) "não carregado" else "${toc.length / 1024} KB"}")
        val raiz = toc?.let { runCatching { JSONTokener(it).nextValue() }.getOrNull() }

        // 1) acha o nó do capítulo no índice
        var noCapitulo: Any? = null
        if (raiz != null) {
            fun contem(no: Any?, alvo: String): Boolean = when (no) {
                is JSONObject -> no.keys().asSequence().any { k -> val v = no.opt(k); (v is String && v == alvo) || contem(v, alvo) }
                is JSONArray -> (0 until no.length()).any { i -> val v = no.opt(i); (v is String && v == alvo) || contem(v, alvo) }
                else -> false
            }
            fun acharPorId(no: Any?, id: String): JSONObject? {
                when (no) {
                    is JSONObject -> {
                        if (no.optString("id") == id || no.optString("uuid") == id) return no
                        no.keys().forEach { k -> acharPorId(no.opt(k), id)?.let { return it } }
                    }
                    is JSONArray -> for (i in 0 until no.length()) acharPorId(no.opt(i), id)?.let { return it }
                }
                return null
            }
            noCapitulo = capituloId?.let { acharPorId(raiz, it) }
            if (noCapitulo == null && itemId != null) {
                // sobe do item até um objeto com título que tenha vários filhos
                fun subir(no: Any?, cam: List<Any>): List<Any>? {
                    when (no) {
                        is JSONObject -> {
                            if (no.optString("id") == itemId) return cam + no
                            no.keys().forEach { k -> subir(no.opt(k), cam + no)?.let { return it } }
                        }
                        is JSONArray -> for (i in 0 until no.length()) subir(no.opt(i), cam + no)?.let { return it }
                    }
                    return null
                }
                val caminho = subir(raiz, emptyList())
                noCapitulo = caminho?.asReversed()?.drop(1)?.firstOrNull { it is JSONObject && titulo(it).isNotBlank() && UUID.findAll(it.toString()).count() > 3 }
            }
            if (noCapitulo != null && itemId != null && !contem(noCapitulo, itemId)) l("Aviso: o item aberto não está no capítulo encontrado")
        }
        val tituloCap = titulo(noCapitulo as? JSONObject)
        l("Capítulo no índice: ${if (noCapitulo == null) "não encontrado" else "\"$tituloCap\""}")

        // 2) ids dentro do capítulo, na ordem do índice
        val ids = LinkedHashSet<String>()
        if (noCapitulo != null) UUID.findAll(noCapitulo.toString()).forEach { ids += it.value }
        capituloId?.let { ids.remove(it) }
        if (ids.isEmpty() && itemId != null) ids += itemId
        l("Ids no capítulo: ${ids.size}")

        // 3) dados de cada item (do que a página já tem, ou pedindo ao servidor)
        val jaTem = HashMap<String, String>()
        api.forEach { (u, t) -> Regex("/items/(${UUID.pattern})/?$").find(u.substringBefore('?'))?.let { jaTem[it.groupValues[1]] = t } }
        val pool = Executors.newFixedThreadPool(6)
        val respostas = try {
            val tarefas = ids.take(300).map { id ->
                Callable {
                    val txt = jaTem[id] ?: runCatching {
                        val c = cliente.abrir("$API/v3/mci/items/$id")
                        c.setRequestProperty("Accept", "application/json")
                        try {
                            if (c.responseCode in 200..299) c.inputStream.use { String(it.readBytes()) } else "#${c.responseCode}"
                        } finally { c.disconnect() }
                    }.getOrNull()
                    id to txt
                }
            }
            pool.invokeAll(tarefas, 90, TimeUnit.SECONDS).mapNotNull { runCatching { it.get() }.getOrNull() }
        } finally {
            pool.shutdownNow()
        }
        val codigos = respostas.mapNotNull { it.second?.takeIf { t -> t.startsWith("#") } }.groupingBy { it }.eachCount()
        if (codigos.isNotEmpty()) l("Respostas sem dados: " + codigos.entries.joinToString { "HTTP ${it.key.drop(1)} ×${it.value}" })

        // 4) vídeos de cada item, agrupados pelo título do item
        val vistos = HashSet<String>()
        val grupos = mutableListOf<Grupo>()
        respostas.forEach { (_, txt) ->
            if (txt == null || txt.startsWith("#")) return@forEach
            val o = runCatching { JSONTokener(txt).nextValue() }.getOrNull()
            val dados = (o as? JSONObject)?.optJSONObject("data") ?: (o as? JSONObject)
            val vids = Juntar.videosDaPagina(listOf(txt)).filter { vistos.add(it.url.substringBefore('?')) }
            if (vids.isNotEmpty()) grupos += Grupo(titulo(dados).ifBlank { "Item ${grupos.size + 1}" }, vids)
        }
        l("Itens com vídeo: ${grupos.size} · vídeos: ${grupos.sumOf { it.videos.size }}")
        return Resultado(tituloCap, grupos, log.toString())
    }
}
