package com.meuapp.player

import org.junit.Assert.assertEquals
import org.junit.Test

class PcloudCursoTest {
    @Test
    fun ordemNaturalDosNomes() {
        val nomes = listOf("Aula 10.mp4", "aula 2.mp4", "Aula 1.mp4", "Aula 02b.mp4", "Ética.mp4", "Apresentação.mp4")
        assertEquals(listOf("Apresentação.mp4", "Aula 1.mp4", "aula 2.mp4", "Aula 02b.mp4", "Aula 10.mp4", "Ética.mp4"),
            nomes.sortedWith(PcloudCurso.ordemNatural))
    }

    @Test
    fun nomeLimpo() {
        assertEquals("Aula 01 Atos administrativos", PcloudCurso.limpar("Aula_01__Atos administrativos.mp4"))
        assertEquals("Sem extensão", PcloudCurso.limpar("Sem extensão"))
    }
}
