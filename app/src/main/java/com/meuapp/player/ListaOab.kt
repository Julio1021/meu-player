package com.meuapp.player

import org.json.JSONObject

/** Quanto do curso veio na lista de capítulos do Estratégia (o site manda só o nome do capítulo que não entrega). */
object ListaOab {
    data class Conta(val capitulos: Int, val vazios: Int, val secoes: Int) {
        override fun toString() = "${capitulos - vazios} de $capitulos capítulos com aulas, $secoes seções"
    }

    fun contar(toc: String): Conta = runCatching {
        val caps = JSONObject(toc).getJSONObject("data").getJSONArray("chapters")
        val porCap = (0 until caps.length()).map { caps.optJSONObject(it)?.optJSONArray("items")?.length() ?: 0 }
        Conta(porCap.size, porCap.count { it == 0 }, porCap.sum())
    }.getOrDefault(Conta(0, 0, 0))
}
