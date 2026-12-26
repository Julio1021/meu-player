package com.meuapp.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Renomear vídeo do VK: número e assunto separados, repetidos, buracos e lugar na lista. */
class RenomearNumeroTest {
    /** A lista real "DA - Thamiris": 001 a 136 sem o 002, o 010 e o 080, e um vídeo sem número no fim. */
    private val da = (1..136).filter { it !in listOf(2, 10, 80) }.map { "%03d - Assunto %c".format(it, 'A' + it % 26) } +
        "Dicas de Organização da Administração Pública - Administração Indireta"

    @Test
    fun separaNumeroEAssunto() {
        fun sep(n: String) = NumeroVideo.separar(n).let { it.numero to it.assunto }
        assertEquals("15" to "Assunto", sep("15 - Assunto"))
        assertEquals("015" to "Assunto", sep("015 – Assunto"))
        assertEquals("7" to "Assunto", sep("7) Assunto"))
        assertEquals("3" to "Assunto", sep("3. Assunto"))
        assertEquals("12" to "Assunto", sep("12-Assunto"))
        assertEquals("011" to "Requisitos do ato - forma", sep("  011 -  Requisitos do ato - forma "))
    }

    @Test
    fun naoMexeEmNomesQueComecamDiferente() {
        for (n in listOf("Aula 04.5 - Organização Administrativa - Parte 01", "05.1 - Organização", "2024 em revisão", "15 -", "8.112/90"))
            assertEquals(NumeroVideo.Partes(null, n), NumeroVideo.separar(n))
    }

    @Test
    fun zerosComoALista() {
        assertEquals(3, NumeroVideo.digitos(da))
        assertEquals(1, NumeroVideo.digitos(List(9) { "Aula" }))
        assertEquals(2, NumeroVideo.digitos(List(60) { "Aula" }))
        assertEquals(3, NumeroVideo.digitos(List(60) { "%03d - Aula".format(it + 1) }))   // a lista já usa 3 dígitos
        assertEquals("002", NumeroVideo.formatar("2", 3))
        assertEquals("002", NumeroVideo.formatar("0002", 3))
        assertEquals("115", NumeroVideo.formatar("115", 2))
        assertEquals("", NumeroVideo.formatar(" ", 3))
    }

    @Test
    fun montaONomeFinal() {
        assertEquals("002 - Dicas de Organização", NumeroVideo.montar("002", " Dicas  de Organização "))
        assertEquals("Dicas", NumeroVideo.montar("", "Dicas"))
        assertEquals(128, NumeroVideo.montar("002", "x".repeat(300)).length)
        // abrir e salvar sem mudar nada devolve o mesmo nome
        da.forEach { n -> NumeroVideo.separar(n).let { assertEquals(n, NumeroVideo.montar(NumeroVideo.formatar(it.numero.orEmpty(), 3), it.assunto)) } }
    }

    @Test
    fun numerosQueFaltamNaLista() {
        assertEquals(listOf(2, 10, 80), NumeroVideo.faltando(da))
        assertTrue(NumeroVideo.faltando(List(30) { "Aula ${it + 1}" }).isEmpty())           // lista sem numeração
        assertTrue(NumeroVideo.faltando(listOf("1 - a", "50 - b", "51 - c", "52 - d")).isEmpty())   // falta demais
        assertEquals(listOf(52), NumeroVideo.faltando(listOf("50 - a", "51 - b", "53 - c")))      // começa no 50
        assertEquals(listOf(2), NumeroVideo.faltando(listOf("1 - a", "3 - b", "4 - c", "2024 - Revisão")))   // o ano não conta
    }

    @Test
    fun numeroRepetido() {
        assertEquals(1, NumeroVideo.repetidoEm(da, da.lastIndex, 3))           // 003 é o 2º da lista
        assertNull(NumeroVideo.repetidoEm(da, da.lastIndex, 2))                // 002 está livre
        assertNull(NumeroVideo.repetidoEm(da, 1, 3))                           // o próprio não conta
        assertEquals("134", NumeroVideo.formatar("${da.size}", 3))             // a posição do último…
        assertEquals(131 - 1, NumeroVideo.repetidoEm(da, da.lastIndex, 134))   // …já é de outro vídeo
    }

    @Test
    fun lugarNaListaPelosVizinhos() {
        assertTrue(NumeroVideo.foraDoLugar(da, da.lastIndex, 2))       // no fim com o 002: precisa ordenar
        assertFalse(NumeroVideo.foraDoLugar(da, da.lastIndex, 137))
        // com buracos, o 011 é o 9º da lista e mesmo assim está no lugar
        assertEquals("011", NumeroVideo.separar(da[8]).numero)
        assertFalse(NumeroVideo.foraDoLugar(da, 8, 11))
        assertTrue(NumeroVideo.foraDoLugar(da, 8, 9 + 100))
        // numerando do zero, um por um, ninguém fica "fora do lugar"
        val nova = MutableList(5) { "Vídeo" }
        for (i in listOf(3, 0, 4, 1, 2)) { assertFalse(NumeroVideo.foraDoLugar(nova, i, i + 1)); nova[i] = "${i + 1} - Tema" }
        // lista decrescente também está em ordem
        val desc = listOf("5 - e", "4 - d", "3 - c", "2 - b", "1 - a")
        assertFalse(NumeroVideo.foraDoLugar(desc, 2, 3))
        assertTrue(NumeroVideo.foraDoLugar(desc, 4, 9))
    }

    @Test
    fun ordenarPeloNomeLevaO002AoLugar() {
        val nomes = da.dropLast(1) + "002 - Dicas - Administração Indireta"
        val ordem = nomes.sortedWith(PcloudCurso.ordemNatural)
        assertEquals("002 - Dicas - Administração Indireta", ordem[1])
        assertEquals(2, VkEnvio.quantosMover(nomes, ordem))   // só o 001 e o 002 saem e voltam para a lista
    }

    @Test
    fun nomeNovoEntraNasSecoesAbertas() {
        val v = VideoAula("vk-1_2", "velho", "", 0, 0, null)
        val s = listOf(Secao("x", "Vídeos", listOf(v, v.copy(id = "vk-1_3", nome = "outro"))))
        assertEquals(listOf("novo", "outro"), Vk.comNomesNovos(s, listOf("vk-1_2" to "meio", "vk-1_2" to "novo"))[0].videos.map { it.nome })
        assertTrue(Vk.comNomesNovos(s, listOf("vk-9_9" to "nada")) === s)
    }

    @Test
    fun numeroSugeridoParaQuemNaoTem() {
        // sem ter salvo nada: o da posição
        assertEquals(da.size, NumeroVideo.sugerir(da, da.lastIndex, null))
        // "Salvar e próximo": continua a contagem, mesmo com a lista começando no 050
        val lista = mutableListOf("050 - A", "Aula", "Aula", "Aula")
        assertEquals(51, NumeroVideo.sugerir(lista, 1, 50)); lista[1] = "051 - B"
        assertEquals(52, NumeroVideo.sugerir(lista, 2, 51)); lista[2] = "052 - C"
        // o seguinte já é de outro vídeo (ou não cabe ali): volta para o da posição
        assertEquals(3, NumeroVideo.sugerir(listOf("001 - A", "003 - C", "Aula"), 2, 2))
        assertEquals(1, NumeroVideo.sugerir(listOf("Aula", "001 - A"), 0, 7))
    }

    @Test
    fun numeroNaFrenteSoEmListaNumerada() {
        assertTrue(NumeroVideo.numerada(da))
        assertFalse(NumeroVideo.numerada(listOf("Aula 01", "Aula 02", "03 - Extra")))
        assertFalse(NumeroVideo.numerada(emptyList()))
        assertEquals("011", NumeroVideo.etiqueta(da[8]))       // 9º da lista, mas é o 011
        assertEquals("s/nº", NumeroVideo.etiqueta(da.last()))
    }
}
