package com.meuapp.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Nomes dos arquivos baixados (e dos títulos no VK): os casos combinados com o Júlio.
 * Nome com sentido fica como está; nome que é só um pedaço ganha o assunto da seção.
 */
class NomesCasosTest {
    private fun sec(titulo: String, vararg videos: String) =
        Secao("", titulo, videos.mapIndexed { i, n -> VideoAula("$i", n, "", 0, 0, null) })

    private fun nomes(vararg s: Secao) =
        BaixarCapitulo.titulos("Direito Administrativo", s.toList(), 1, 100, curto = true)

    @Test
    fun siglaParteENumeroSozinho() {
        assertEquals(listOf(
            "001 - Lei 8.112-90 - Parte 01",          // "LIA - 1/3": a sigla repete o assunto
            "002 - Lei 8.112-90 - Parte 02",          // "Parte 2"
            "003 - Lei 8.112-90 - Parte 03"),         // "3"
            nomes(sec("20 Lei 8.112/90", "LIA - 1/3", "Parte 2", "3")))
    }

    @Test
    fun rotulosDoSiteSaoMantidos() {
        assertEquals(listOf(
            "001 - Lei 8.112-90 - Aula 5",
            "002 - Lei 8.112-90 - Módulo II - Parte 2",
            "003 - Lei 8.112-90 - Videoaula 03",
            "004 - Lei 8.112-90 - Bloco 1"),
            nomes(sec("20 Lei 8.112/90", "Aula 5", "Módulo II (parte 2)", "Videoaula 03", "Bloco 1")))
    }

    @Test
    fun tipoDaAulaVaiEntreParenteses() {
        assertEquals(listOf(
            "001 - Teoria da Imprevisão - Parte 01",                          // assunto antes da fração
            "002 - Teoria da Imprevisão - Parte 02 (Exercícios)",
            "003 - Teoria da Imprevisão - Parte 01 (Resolução de Questões)",
            "004 - Teoria da Imprevisão - Parte 01 (Revisão)"),
            nomes(sec("Teoria da Imprevisão", "Teoria da Imprevisão 1/2", "Exercícios 2/2", "Resolução de Questões 1/3", "Revisão 1/2")))
    }

    @Test
    fun videoComONomeDaSecaoOuNomeProprio() {
        assertEquals(listOf("001 - Atos administrativos", "002 - Introdução", "003 - Conceito"),
            nomes(sec("Atos administrativos", "Atos administrativos", "Introdução", "Conceito")))
    }

    @Test
    fun leiNoTituloQueNaoEhONomeDaLeiFica() {
        // "Licitações" sozinho diz pouco: o número da lei continua no assunto
        assertEquals(listOf(
            "001 - Licitações (Lei nº 14.133-2021) - Aula 1",
            "002 - Licitações (Lei nº 14.133-2021) - Aula 2",
            "003 - Fase interna"),
            nomes(sec("05 Licitações (Lei nº 14.133/2021)", "Aula 1", "Aula 2"), sec("Outra", "Fase interna")))
    }

    @Test
    fun fragmentos() {
        assertEquals("Capítulo IV - Parte 2", BaixarCapitulo.fragmento("capítulo iv - pt. 2"))
        assertEquals("Vídeo 4", BaixarCapitulo.fragmento("LGPD - Vídeo 4"))
        assertEquals("Aula 3", BaixarCapitulo.fragmento("Aula nº 3"))
        assertEquals("Capítulo II", BaixarCapitulo.fragmento("Capítulo II"))
        // com palavra de conteúdo, não é pedaço
        assertNull(BaixarCapitulo.fragmento("Capítulo I - Disposições Gerais"))
        assertNull(BaixarCapitulo.fragmento("Desapropriação"))
    }

    @Test
    fun tituloDaSecaoLimpo() {
        assertEquals("Contratos administrativos", BaixarCapitulo.tituloLimpo("3.2 Contratos administrativos 3.2.1 Conceito 3.2.2 Cláusulas"))
        // número que não é índice (lei, ano) não é cortado
        assertEquals("Lei 8.666 de 1993", BaixarCapitulo.tituloLimpo("Lei 8.666 de 1993"))
        assertEquals("Improbidade (Lei nº 8.429/1992)", BaixarCapitulo.tituloLimpo("7 Improbidade (Lei nº 8.429/1992)"))
        assertEquals("Lei Maria (LMP)", BaixarCapitulo.tituloLimpo("Lei Maria (LMP)"))
    }

    @Test
    fun nomeDeArquivoNuncaTemCaracterProibido() {
        val t = nomes(sec("1 Seção: \"A/B\" <teste>?", "Aula 1 / parte *2*"))
        t.forEach { n -> assertEquals(n, n.filterNot { it in "\\/:*?\"<>|" }) }
    }
}
