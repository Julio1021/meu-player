package com.meuapp.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CorujaMovTest {
    @Test fun piscaNoComecoDeCadaSegundoEFicaAbertaNoResto() {
        assertEquals(1f, CorujaMov.olhos(0f), 0.001f)
        assertEquals(0f, CorujaMov.olhos(1.07f), 0.01f)      // olho fechado logo depois do segundo
        assertEquals(1f, CorujaMov.olhos(2.5f), 0.001f)
        for (i in 0..500) { val v = CorujaMov.olhos(i * 0.013f); assertTrue(v in 0f..1f) }
    }

    @Test fun asasEPuloSoNoFimDaContagem() {
        assertEquals(0f, CorujaMov.asas(0.5f), 0f)
        assertEquals(0f, CorujaMov.pulo(0.83f), 0f)
        assertTrue(CorujaMov.asas(0.88f) > 0.5f)
        assertTrue(CorujaMov.pulo(0.92f) > 0.9f)
        assertEquals(0f, CorujaMov.pulo(1f), 0.001f)          // volta ao galho quando o vídeo troca
        for (i in 0..100) { val p = i / 100f; assertTrue(CorujaMov.asas(p) in 0f..1f); assertTrue(CorujaMov.pulo(p) in 0f..1f) }
    }

    @Test fun balancoEConfeteDentroDosLimites() {
        for (i in 0..300) {
            val t = i * 0.05f
            assertTrue(kotlin.math.abs(CorujaMov.inclinacao(t)) <= 5.001f)
            assertTrue(CorujaMov.estrela(t, i % 5) in 0f..1f)
        }
        assertEquals(0f, CorujaMov.confete(0.5f), 0f)
        assertEquals(1f, CorujaMov.confete(1f), 0.001f)
    }
}
