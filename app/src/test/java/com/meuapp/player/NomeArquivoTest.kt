package com.meuapp.player

import org.junit.Assert.assertEquals
import org.junit.Test

class NomeArquivoTest {
    private fun nome(ordem: Int, total: Int, secao: String, video: String, varias: Boolean, curto: Boolean) =
        BaixarCapitulo.tituloArquivo("Direito do Trabalho", ordem, total, secao, video, varias, curto)

    @Test
    fun curtoSoNumeroETitulo() {
        assertEquals("01 - Princípios e Fontes", nome(1, 100, "Direito do Trabalho", "Princípios e Fontes", false, true))
        assertEquals("09 - Aula", nome(9, 9, "", "Aula", false, true))
        assertEquals("100 - Final", nome(100, 100, "", "Final", false, true))
    }

    @Test
    fun completoContinuaIgual() {
        assertEquals("Direito do Trabalho - 001 - Princípios e Fontes",
            nome(1, 100, "Direito do Trabalho", "Princípios e Fontes", false, false))
        assertEquals("Direito do Trabalho - 03 - Tema B - Análise",
            nome(3, 12, "Tema B", "02 - Tema B - Análise - LDI", true, false))
    }

    @Test
    fun curtoComVariasSecoesNaoPerdeOTema() {
        assertEquals("03 - Tema B - Análise", nome(3, 12, "Tema B", "02 - Tema B - Análise - LDI", true, true))
    }

    @Test
    fun curtoFicaEmOrdemNatural() {
        val nomes = (1..100).map { nome(it, 100, "", "Aula $it", false, true) }.shuffled()
        val ordenados = nomes.sortedWith(compareBy(PcloudCurso.ordemNatural) { it })
        assertEquals((1..100).map { nome(it, 100, "", "Aula $it", false, true) }, ordenados)
    }
}
