package com.meuapp.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuestoesTest {
    private val base = "https://www.qconcursos.com/questoes-de-concursos/questoes"

    @Test
    fun semPaginaTiraSoAPagina() {
        assertEquals("$base?discipline_ids[]=1", Questoes.semPagina("$base?discipline_ids[]=1&page=3"))
        assertEquals("$base?discipline_ids[]=1", Questoes.semPagina("$base?page=3&discipline_ids[]=1"))
        assertEquals(base, Questoes.semPagina("$base?page=12"))
        assertEquals("$base?a=1", Questoes.semPagina("$base?a=1#topo"))
        assertEquals("$base?homepage=2", Questoes.semPagina("$base?homepage=2"))
    }

    @Test
    fun mesmoFiltroIgnoraPaginaEOrdem() {
        assertTrue(Questoes.mesmoFiltro("$base?a=1&b=2", "$base?b=2&a=1&page=4"))
        assertTrue(Questoes.mesmoFiltro("$base?a=1", "$base?a=1#x"))
        assertFalse(Questoes.mesmoFiltro("$base?a=1", "$base?a=2"))
    }

    @Test
    fun comPaginaTrocaSoAPagina() {
        assertEquals("$base?a=1", QuestoesLeitura.comPagina("$base?a=1&page=3", 1))
        assertEquals("$base?a=1&page=2", QuestoesLeitura.comPagina("$base?a=1", 2))
        assertEquals("$base?page=4", QuestoesLeitura.comPagina("$base?page=2", 4))
    }
}
