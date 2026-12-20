package com.meuapp.player

/**
 * Renomear em sequência: a partir do primeiro nome ("005 - Organização Administrativa - Parte 01")
 * gera os seguintes, aumentando o primeiro número do nome e, se pedido, o número do fim
 * ("Parte 01" → "Parte 02"). Números no meio do nome (ex.: "Lei 14.133") não mudam.
 * Os zeros à esquerda seguem os do primeiro nome (005 → 006 … 010; 01 → 02 … 10).
 */
object SequenciaNomes {
    private val NUMERO = Regex("\\d+")

    /** Posições dos números que vão aumentar no nome. */
    private fun alvos(nome: String, numerarFim: Boolean): List<IntRange> {
        val todos = NUMERO.findAll(nome).toList()
        if (todos.isEmpty()) return emptyList()
        val primeiro = todos.first().range
        if (!numerarFim || todos.size < 2) return listOf(primeiro)
        val ultimo = todos.last().range
        // o "do fim": o último número, se depois dele só houver espaço/pontuação
        val fim = nome.substring(ultimo.last + 1).isBlank() || nome.substring(ultimo.last + 1).trim().matches(Regex("[)\\].]*"))
        return if (fim) listOf(primeiro, ultimo) else listOf(primeiro)
    }

    /** Quantos números o nome vai aumentar (0 = nenhum: o app acrescenta " - Parte 01, 02…"). */
    fun quantosAumentam(nome: String, numerarFim: Boolean) = alvos(nome.trim(), numerarFim).size

    /** O nome na posição [i] da sequência (0 = o próprio primeiro nome). */
    fun nome(primeiro: String, i: Int, numerarFim: Boolean): String {
        val base = primeiro.trim()
        if (base.isEmpty()) return ""
        val pos = alvos(base, numerarFim)
        if (pos.isEmpty()) {
            // sem número nenhum: numera todos no fim ("Assunto - Parte 01", "… - Parte 02")
            return "$base - Parte %02d".format(i + 1)
        }
        val sb = StringBuilder(base)
        // de trás para a frente, para as posições não andarem
        pos.sortedByDescending { it.first }.forEach { r ->
            val txt = base.substring(r)
            val novo = (txt.toLongOrNull() ?: 0L) + i
            sb.replace(r.first, r.last + 1, novo.toString().padStart(txt.length, '0'))
        }
        return sb.toString()
    }

    /** O nome que viria depois do último da sequência (para sugerir no próximo lote). */
    fun seguinte(ultimo: String, numerarFim: Boolean) = nome(ultimo, 1, numerarFim)
}
