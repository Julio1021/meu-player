package com.meuapp.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PrecargaTest {
    @Test fun voltarNuncaTomaOLugarDoQueVemAFrente() {
        val mb = 1024 * 1024
        assertEquals(60_000, Precarga.voltaMs(150 * mb))
        for (t in listOf(24, 48, 90, 150)) {
            val ms = Precarga.voltaMs(t * mb)
            assertTrue("$t MB", ms in 10_000..60_000 && ms / 1000L * 750_000 <= t.toLong() * mb / 2)
        }
    }
}
