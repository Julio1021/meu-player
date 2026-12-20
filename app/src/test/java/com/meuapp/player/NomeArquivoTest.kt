package com.meuapp.player

import org.junit.Assert.assertEquals
import org.junit.Test

class NomeArquivoTest {
    private fun sec(titulo: String, vararg videos: String) =
        Secao("", titulo, videos.mapIndexed { i, n -> VideoAula("$i", n, "", 0, 0, null) })

    private fun curto(vararg s: Secao, primeiro: Int = 1, total: Int = 100) =
        BaixarCapitulo.titulos("Direito Administrativo", s.toList(), primeiro, total, curto = true)

    @Test
    fun assuntoAntesDaFracaoViraONome() {
        assertEquals(
            listOf("061 - Bens Públicos - Parte 01", "062 - Bens Públicos - Parte 02", "063 - Bens públicos - Parte 03 (Questões)"),
            curto(sec("15 Bens públicos 15.1 Conceito 15.2 Uso de bens", "Bens Públicos - 1/6", "Bens Públicos - 2/6", "Questões 3/3"),
                sec("Outra", "Outro"), primeiro = 61, total = 200).take(3))
    }

    @Test
    fun pedacosGanhamOAssuntoDaSecao() {
        assertEquals(
            listOf(
                "001 - Lei Geral de Proteção de Dados Pessoais - Capítulo I - Parte 1",
                "002 - Lei Geral de Proteção de Dados Pessoais - Capítulo I - Parte 2",
                "003 - Lei Geral de Proteção de Dados Pessoais - Capítulo II",
                "004 - Lei Geral de Proteção de Dados Pessoais - Vídeo 4"),
            curto(sec("18 Lei Geral de Proteção de Dados Pessoais (Lei nº 13.709/2018)",
                "Capítulo I - parte 1", "Capítulo I - parte 2", "Capítulo II", "LGPD - Vídeo 4")))
    }

    @Test
    fun nomeComSentidoFicaComoEsta() {
        assertEquals(
            listOf("001 - Desapropriação", "002 - Capítulo I - Disposições Gerais"),
            curto(sec("16 Intervenção do Estado", "Desapropriação", "Capítulo I - Disposições Gerais")))
    }

    @Test
    fun barraEntreNumerosViraHifen() {
        assertEquals(
            listOf("001 - Lei nº 12.527, de 18-11-2011 - Parte 01", "002 - Lei nº 12.527, de 18-11-2011 - Parte 02"),
            curto(sec("19 Lei de Acesso à Informação (Lei nº 12.527/2011)",
                "Lei nº 12.527, de 18/11/2011 - 1/2", "Lei nº 12.527, de 18/11/2011 - 2/2")))
    }

    @Test
    fun tituloLimpo() {
        assertEquals("Lei Geral de Proteção de Dados Pessoais",
            BaixarCapitulo.tituloLimpo("18 Lei Geral de Proteção de Dados Pessoais (Lei nº 13.709/2018)"))
        assertEquals("Bens públicos", BaixarCapitulo.tituloLimpo("15 Bens públicos 15.1 Conceito 15.2 Uso"))
        assertEquals("Lei 8.112/90", BaixarCapitulo.tituloLimpo("20 Lei 8.112/90"))
        assertEquals("Teoria da Imprevisão", BaixarCapitulo.tituloLimpo("Teoria da Imprevisão"))
    }
}
