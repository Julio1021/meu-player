package com.meuapp.player

import org.junit.Assert.assertEquals
import org.junit.Test

/** O título da seção sai da frente do nome só quando é rótulo, não quando a frase continua. */
class NomeDaSecaoTest {
    @Test
    fun fraseQueContinuaFicaInteira() {
        assertEquals("Bens Públicos em Espécie", Nomes.curto("Bens Públicos em Espécie", "Bens Públicos"))
        assertEquals("Atos administrativos", Nomes.curto("012 - Atos administrativos", "Ato"))
        assertEquals("Poderes da Administração", Nomes.curto("Poderes da Administração", "Poderes"))
        assertEquals("Aula 10 - Conceito", Nomes.curto("Aula 10 - Conceito", "Aula 1"))
        assertEquals("Lei 8.112", Nomes.curto("Lei 8.112", "Lei 8"))
    }

    @Test
    fun rotuloContinuaSaindo() {
        assertEquals("Análise do Art. 150", Nomes.curto("02 - Princípio da Legalidade - Análise do Art. 150 - LDI", "Princípio da Legalidade"))
        assertEquals("1/6", Nomes.curto("Bens Públicos - 1/6", "Bens Públicos"))
        assertEquals("1/2", Nomes.curto("Teoria da Imprevisão 1/2", "Teoria da Imprevisão"))
        assertEquals("Parte 2", Nomes.curto("Bens Públicos Parte 2", "Bens Públicos"))
        assertEquals("Introdução", Nomes.curto("Bens Públicos", "Bens Públicos"))
    }

    @Test
    fun arquivoBaixadoNaoPerdeOComecoDoNome() {
        val s = Secao("", "Bens Públicos", listOf(VideoAula("1", "Bens Públicos em Espécie", "", 0, 0, null),
            VideoAula("2", "Utilização dos Bens Públicos", "", 0, 0, null)))
        assertEquals(listOf("107 - Bens Públicos em Espécie", "108 - Utilização dos Bens Públicos"),
            BaixarCapitulo.titulos("Direito Administrativo", listOf(s), 107, 136, curto = true))
    }
}
