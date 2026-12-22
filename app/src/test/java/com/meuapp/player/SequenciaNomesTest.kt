package com.meuapp.player

import org.junit.Assert.assertEquals
import org.junit.Test

/** Renomear em lote (vídeos enviados do Drive para o VK): "005 - Assunto - Parte 01" → 006 … Parte 02. */
class SequenciaNomesTest {
    private val primeiro = "005 - Organização Administrativa - Parte 01"

    @Test
    fun aumentaONumeroDoComecoEODoFim() {
        assertEquals(primeiro, SequenciaNomes.nome(primeiro, 0, true))
        assertEquals("006 - Organização Administrativa - Parte 02", SequenciaNomes.nome(primeiro, 1, true))
        assertEquals("010 - Organização Administrativa - Parte 06", SequenciaNomes.nome(primeiro, 5, true))
    }

    @Test
    fun semNumerarOFimSoOComecoMuda() {
        assertEquals("006 - Organização Administrativa - Parte 01", SequenciaNomes.nome(primeiro, 1, false))
    }

    @Test
    fun zerosAEsquerdaSeguemOPrimeiro() {
        assertEquals("10 - Aula", SequenciaNomes.nome("09 - Aula", 1, true))
        assertEquals("10 - Aula", SequenciaNomes.nome("9 - Aula", 1, true))
        assertEquals("100 - Aula - Parte 2", SequenciaNomes.nome("099 - Aula - Parte 1", 1, true))
    }

    @Test
    fun nomeSemNumeroGanhaParte() {
        assertEquals("Organização Administrativa - Parte 01", SequenciaNomes.nome("Organização Administrativa", 0, true))
        assertEquals("Organização Administrativa - Parte 03", SequenciaNomes.nome("Organização Administrativa", 2, true))
        assertEquals(0, SequenciaNomes.quantosAumentam("Organização Administrativa", true))
    }

    @Test
    fun quantosNumerosAumentam() {
        assertEquals(2, SequenciaNomes.quantosAumentam(primeiro, true))
        assertEquals(1, SequenciaNomes.quantosAumentam(primeiro, false))
        // o número do fim só conta se for mesmo o fim (pode ter parêntese ou ponto depois)
        assertEquals(2, SequenciaNomes.quantosAumentam("001 - Assunto (Parte 1)", true))
        assertEquals(1, SequenciaNomes.quantosAumentam("001 - Assunto 2 de março", true))
    }

    @Test
    fun proximoLoteContinuaDeOndeParou() {
        assertEquals("009 - Organização Administrativa - Parte 05", SequenciaNomes.seguinte("008 - Organização Administrativa - Parte 04", true))
    }

    @Test
    fun nomeVazio() {
        assertEquals("", SequenciaNomes.nome("   ", 3, true))
    }
}
