package com.meuapp.player

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Testes do corte do registro de diagnóstico ([YtFundoLog.limitar]).
 * Roda sem emulador e sem rede: `gradle testDebugUnitTest`.
 */
class YtFundoLogTest {

    @Test
    fun limitarMantemTudoQuandoCabe() {
        assertEquals(listOf("a", "b"), YtFundoLog.limitar(listOf("a", "b")))
    }

    @Test
    fun limitarFicaSoComAsUltimas50() {
        val linhas = (1..60).map { "linha $it" }
        val cortadas = YtFundoLog.limitar(linhas)
        assertEquals(50, cortadas.size)
        assertEquals("linha 11", cortadas.first())
        assertEquals("linha 60", cortadas.last())
    }
}
