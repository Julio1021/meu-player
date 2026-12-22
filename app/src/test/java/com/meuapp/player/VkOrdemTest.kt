package com.meuapp.player

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * "Ordenar lista" do VK: refazer um vídeo põe ele no topo. O app calcula quantos do começo da ordem
 * certa precisam ser refeitos — tem que ser o mínimo possível e sempre terminar na ordem certa.
 */
class VkOrdemTest {

    /** Simula o VK: refaz (põe no topo) os [k] primeiros da ordem desejada, do último para o primeiro. */
    private fun simular(atual: List<Int>, desejada: List<Int>, k: Int): List<Int> {
        val l = atual.toMutableList()
        for (v in desejada.take(k).reversed()) { l.remove(v); l.add(0, v) }
        return l
    }

    /** O mínimo de verdade, por busca em largura sobre todas as ordens possíveis. */
    private fun minimoReal(atual: List<Int>, desejada: List<Int>): Int {
        val vistos = hashSetOf(atual)
        var nivel = listOf(atual)
        var passos = 0
        while (nivel.isNotEmpty()) {
            if (desejada in nivel) return passos
            val prox = ArrayList<List<Int>>()
            for (l in nivel) for (v in l) {
                val n = listOf(v) + (l - v)
                if (vistos.add(n)) prox += n
            }
            nivel = prox; passos++
        }
        error("inalcançável")
    }

    private fun permutacoes(l: List<Int>): List<List<Int>> =
        if (l.size <= 1) listOf(l) else l.flatMap { x -> permutacoes(l - x).map { listOf(x) + it } }

    @Test
    fun jaEmOrdemNaoMexeEmNada() {
        assertEquals(0, VkEnvio.quantosMover(listOf(1, 2, 3, 4), listOf(1, 2, 3, 4)))
    }

    @Test
    fun baguncaNoTopoSaiBarata() {
        // 200 vídeos, os dois de cima trocados: basta pôr o 1 de volta no topo (1 refeito, não 200)
        val desejada = (1..200).toList()
        val atual = listOf(2, 1) + (3..200)
        val k = VkEnvio.quantosMover(atual, desejada)
        assertEquals(1, k)
        assertEquals(desejada, simular(atual, desejada, k))
    }

    @Test
    fun ehOMinimoEmTodasAsOrdensPossiveis() {
        for (n in 1..6) {
            val desejada = (1..n).toList()
            for (atual in permutacoes(desejada)) {
                val k = VkEnvio.quantosMover(atual, desejada)
                assertEquals("atual=$atual", desejada, simular(atual, desejada, k))
                assertEquals("atual=$atual", minimoReal(atual, desejada), k)
            }
        }
    }

    @Test
    fun funcionaEmOrdemDecrescente() {
        val desejada = (10 downTo 1).toList()
        val atual = listOf(9, 10) + (8 downTo 1)
        val k = VkEnvio.quantosMover(atual, desejada)
        assertEquals(1, k)
        assertEquals(desejada, simular(atual, desejada, k))
    }
}
