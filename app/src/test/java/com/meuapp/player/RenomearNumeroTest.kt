package com.meuapp.player

import org.junit.Assert.assertEquals
import org.junit.Test

/** Renomear vídeo do VK com o número da posição na frente. */
class RenomearNumeroTest {
    @Test
    fun zerosPeloTamanhoDaLista() {
        assertEquals("5", numeroDaPosicao(5, 9))
        assertEquals("05", numeroDaPosicao(5, 60))
        assertEquals("15", numeroDaPosicao(15, 60))
        assertEquals("005", numeroDaPosicao(5, 120))
        assertEquals("115", numeroDaPosicao(115, 120))
        assertEquals("10", numeroDaPosicao(10, 10))
    }

    @Test
    fun tiraNumeroAntigoDaFrente() {
        assertEquals("Assunto", semNumeroNaFrente("15 - Assunto"))
        assertEquals("Assunto", semNumeroNaFrente("015 – Assunto"))
        assertEquals("Assunto", semNumeroNaFrente("7) Assunto"))
        assertEquals("Assunto", semNumeroNaFrente("3. Assunto"))
        assertEquals("Assunto", semNumeroNaFrente("12-Assunto"))
    }

    @Test
    fun naoMexeEmNomesQueComecamDiferente() {
        assertEquals("Aula 04.5 - Organização Administrativa - Parte 01", semNumeroNaFrente("Aula 04.5 - Organização Administrativa - Parte 01"))
        assertEquals("05.1 - Organização", semNumeroNaFrente("05.1 - Organização"))
        assertEquals("2024 em revisão", semNumeroNaFrente("2024 em revisão"))
        assertEquals("15 -", semNumeroNaFrente("15 -"))   // só o número: mantém
    }
}
