package com.meuapp.player

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Registro dos downloads (arquivo JSON interno do app). */
object Downloads {

    const val BAIXANDO = "baixando"
    const val CONCLUIDO = "concluido"
    const val FALHOU = "falhou"
    /** Na fila, esperando o Wi-Fi ("Baixar só no Wi-Fi"); começa sozinho quando o Wi-Fi volta. */
    const val AGUARDANDO_WIFI = "wifi"

    data class Item(
        val id: String,
        var titulo: String,
        var status: String = BAIXANDO,
        var progresso: Int = 0,
        var uri: String? = null,
        var tamanho: Long = 0,
        var erro: String? = null,
        var detalhes: String? = null,
        var criado: Long = System.currentTimeMillis(),
        var atualizado: Long = System.currentTimeMillis(),
        var posicao: Long = 0,
        var pedido: String? = null,
        /** pCloud: null (não enviado), "enviando", "ok" ou "falhou". */
        var nuvem: String? = null,
        var nuvemProgresso: Int = 0,
        var nuvemErro: String? = null,
        var nuvemId: Long = 0,
        /** Aviso para mostrar na lista (ex.: vídeo com resolução diferente). */
        var observacao: String? = null,
        /** Duração do vídeo baixado (para a barra de "onde parei"). */
        var duracaoMs: Long = 0,
        /** VK: null (não enviado), "aguardando" (Wi-Fi), "enviando", "ok" ou "falhou". */
        var vk: String? = null,
        var vkProgresso: Int = 0,
        var vkErro: String? = null,
        /** "dono_id" do vídeo no VK. */
        var vkVideo: String? = null,
        var vkLista: String? = null,
        /** OK.ru: null (não enviado), "aguardando" (Wi-Fi), "enviando", "ok" ou "falhou". */
        var ok: String? = null,
        var okProgresso: Int = 0,
        var okErro: String? = null,
        /** id do vídeo no OK.ru. */
        var okVideo: String? = null,
        var okAlbum: String? = null
    ) {
        /** Ficou "baixando" mas o app foi fechado no meio. */
        fun interrompido() = status == BAIXANDO && id !in BaixarService.ativos

        /** Envio ao pCloud parado (app fechou no meio). */
        fun nuvemParada() = nuvem == "enviando" && "nuvem:$id" !in BaixarService.ativos && id !in BaixarService.ativos

        /** Envio ao VK parado (app fechou no meio). */
        fun vkParado() = vk == "enviando" && "vk:$id" !in BaixarService.ativos && id !in BaixarService.ativos

        /** Envio ao OK.ru parado (app fechou no meio). */
        fun okParado() = ok == "enviando" && "ok:$id" !in BaixarService.ativos && id !in BaixarService.ativos
    }

    private var cache: MutableList<Item>? = null

    private fun arquivo(ctx: Context) = File(ctx.filesDir, "downloads.json")

    @Synchronized
    private fun itens(ctx: Context): MutableList<Item> {
        cache?.let { return it }
        val lista = mutableListOf<Item>()
        try {
            val f = arquivo(ctx)
            if (f.exists()) {
                val arr = JSONArray(f.readText())
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    lista += Item(
                        id = o.getString("id"),
                        titulo = o.optString("titulo"),
                        status = o.optString("status", FALHOU),
                        progresso = o.optInt("progresso"),
                        uri = o.optString("uri").ifEmpty { null },
                        tamanho = o.optLong("tamanho"),
                        erro = o.optString("erro").ifEmpty { null },
                        detalhes = o.optString("detalhes").ifEmpty { null },
                        criado = o.optLong("criado"),
                        atualizado = o.optLong("atualizado"),
                        posicao = o.optLong("posicao"),
                        pedido = o.optString("pedido").ifEmpty { null },
                        nuvem = o.optString("nuvem").ifEmpty { null },
                        nuvemProgresso = o.optInt("nuvemProgresso"),
                        nuvemErro = o.optString("nuvemErro").ifEmpty { null },
                        nuvemId = o.optLong("nuvemId"),
                        observacao = o.optString("observacao").ifEmpty { null },
                        duracaoMs = o.optLong("duracaoMs"),
                        vk = o.optString("vk").ifEmpty { null },
                        vkProgresso = o.optInt("vkProgresso"),
                        vkErro = o.optString("vkErro").ifEmpty { null },
                        vkVideo = o.optString("vkVideo").ifEmpty { null },
                        vkLista = o.optString("vkLista").ifEmpty { null },
                        ok = o.optString("ok").ifEmpty { null },
                        okProgresso = o.optInt("okProgresso"),
                        okErro = o.optString("okErro").ifEmpty { null },
                        okVideo = o.optString("okVideo").ifEmpty { null },
                        okAlbum = o.optString("okAlbum").ifEmpty { null }
                    )
                }
            }
        } catch (e: Exception) {
            // arquivo estragado: guarda uma cópia antes que a próxima gravação o substitua (nada se perde de vez)
            runCatching { arquivo(ctx).copyTo(File(ctx.filesDir, "downloads.json.estragado"), overwrite = true) }
            Registro.erro(ctx, "Downloads", "a lista de downloads não pôde ser lida; cópia guardada", e)
        }
        cache = lista
        return lista
    }

    @Synchronized
    private fun gravar(ctx: Context) {
        val arr = JSONArray()
        itens(ctx).forEach {
            arr.put(JSONObject().apply {
                put("id", it.id); put("titulo", it.titulo); put("status", it.status)
                put("progresso", it.progresso); put("uri", it.uri ?: ""); put("tamanho", it.tamanho)
                put("erro", it.erro ?: ""); put("detalhes", it.detalhes ?: "")
                put("criado", it.criado); put("atualizado", it.atualizado)
                put("posicao", it.posicao); put("pedido", it.pedido ?: "")
                put("nuvem", it.nuvem ?: ""); put("nuvemProgresso", it.nuvemProgresso)
                put("nuvemErro", it.nuvemErro ?: ""); put("nuvemId", it.nuvemId)
                put("observacao", it.observacao ?: ""); put("duracaoMs", it.duracaoMs)
                put("vk", it.vk ?: ""); put("vkProgresso", it.vkProgresso); put("vkErro", it.vkErro ?: "")
                put("vkVideo", it.vkVideo ?: ""); put("vkLista", it.vkLista ?: "")
                put("ok", it.ok ?: ""); put("okProgresso", it.okProgresso); put("okErro", it.okErro ?: "")
                put("okVideo", it.okVideo ?: ""); put("okAlbum", it.okAlbum ?: "")
            })
        }
        val f = arquivo(ctx)
        val tmp = File(f.path + ".tmp")
        // sem espaço ou erro de disco: a lista continua certa na memória e é gravada na próxima mudança
        runCatching {
            tmp.writeText(arr.toString())
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
        }.onFailure { Registro.erro(ctx, "Downloads", "não consegui gravar a lista de downloads", it) }
    }

    /** Cópia da lista, mais recentes primeiro. */
    @Synchronized
    fun lista(ctx: Context): List<Item> = itens(ctx).map { it.copy() }.sortedByDescending { it.criado }

    @Synchronized
    fun obter(ctx: Context, id: String): Item? = itens(ctx).firstOrNull { it.id == id }?.copy()

    /** Ids de tudo que está na lista (para conferir muitos de uma vez, sem copiar os itens). */
    @Synchronized
    fun ids(ctx: Context): Set<String> = itens(ctx).mapTo(HashSet()) { it.id }

    @Synchronized
    fun salvar(ctx: Context, item: Item) {
        val l = itens(ctx)
        val i = l.indexOfFirst { it.id == item.id }
        item.atualizado = System.currentTimeMillis()
        if (i >= 0) l[i] = item.copy() else l += item.copy()
        gravar(ctx)
    }

    @Synchronized
    fun alterar(ctx: Context, id: String, gravarAgora: Boolean = true, bloco: (Item) -> Unit) {
        val it = itens(ctx).firstOrNull { it.id == id } ?: return
        bloco(it)
        it.atualizado = System.currentTimeMillis()
        if (gravarAgora) gravar(ctx)
    }

    @Synchronized
    fun remover(ctx: Context, id: String) {
        itens(ctx).removeAll { it.id == id }
        gravar(ctx)
    }
}
