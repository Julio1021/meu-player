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
    fun limitarFicaSoComAsUltimas() {
        val max = YtFundoLog.MAX_LINHAS
        val linhas = (1..max + 10).map { "linha $it" }
        val cortadas = YtFundoLog.limitar(linhas)
        assertEquals(max, cortadas.size)
        assertEquals("linha 11", cortadas.first())
        assertEquals("linha ${max + 10}", cortadas.last())
    }
}
