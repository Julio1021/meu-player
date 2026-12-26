package com.meuapp.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ListaTitulosTest {
    @Test fun numeraNaOrdemComDuracao() {
        val t = ListaTitulos.texto("DA - Thamiris", "VK Vídeo", listOf(
            ListaTitulos.Parte("DA - Thamiris", listOf("Poder de Polícia" to 1689, "Aula\nlonga" to 3725, "Sem duração" to 0))))
        val linhas = t.trim().lines()
        assertTrue(linhas[0].startsWith("Playlist: DA - Thamiris — VK Vídeo (3 vídeos"))
        assertEquals("001 · Poder de Polícia · 28:09", linhas[1])
        assertEquals("002 · Aula longa · 1:02:05", linhas[2])
        assertEquals("003 · Sem duração", linhas[3])
    }

    @Test fun variasSecoesTitulamEContinuamANumeracao() {
        val t = ListaTitulos.texto("Cap", "Estratégia", listOf(
            ListaTitulos.Parte("Seção A", listOf("a" to 60)), ListaTitulos.Parte("Vazia", emptyList()), ListaTitulos.Parte("Seção B", listOf("b" to 61))))
        assertTrue(t.contains("— Seção A\n001 · a · 1:00"))
        assertTrue(t.contains("— Seção B\n002 · b · 1:01"))
        assertTrue(!t.contains("Vazia"))
    }
}
