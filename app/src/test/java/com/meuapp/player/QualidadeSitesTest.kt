package com.meuapp.player

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Escolha da qualidade em cada site: "max" (a maior), "eco" (a melhor até 480p) e "min" (a menor). */
class QualidadeSitesTest {

    // ------------------------------------------------------------ VK Vídeo

    private val vk = JSONObject()
        .put("mp4_480", "https://vk/480.mp4")
        .put("mp4_1080", "https://vk/1080.mp4")
        .put("mp4_240", "https://vk/240.mp4")
        .put("mp4_720", "https://vk/720.mp4")
        .put("mp4_2160", "")                       // qualidade anunciada sem arquivo: ignorada
        .put("hls", "https://vk/video.m3u8")

    @Test
    fun vkMaximaEconomicaEMinima() {
        assertEquals("https://vk/1080.mp4", Vk.escolherArquivo(vk, "max"))
        assertEquals("https://vk/480.mp4", Vk.escolherArquivo(vk, "eco"))
        assertEquals("https://vk/240.mp4", Vk.escolherArquivo(vk, "min"))
        assertEquals("https://vk/video.m3u8", Vk.escolherArquivo(vk, "hls"))
    }

    @Test
    fun vkSemQualidadeAte480pEconomicaPegaAMenor() {
        val f = JSONObject().put("mp4_720", "https://vk/720.mp4").put("mp4_1080", "https://vk/1080.mp4")
        assertEquals("https://vk/720.mp4", Vk.escolherArquivo(f, "eco"))
        assertEquals("https://vk/1080.mp4", Vk.escolherArquivo(f, "max"))
    }

    @Test
    fun vkSemArquivoDevolveNada() {
        assertNull(Vk.escolherArquivo(JSONObject().put("mp4_720", ""), "max"))
        assertNull(Vk.escolherArquivo(JSONObject(), "hls"))
    }

    // ------------------------------------------------------------ Gran Cursos

    @Test
    fun granAlturaPeloRotulo() {
        assertEquals(1080, Gran.altura("1080p"))
        assertEquals(720, Gran.altura("720"))
        assertEquals(1080, Gran.altura("Full HD"))
        assertEquals(720, Gran.altura("HD"))
        assertEquals(480, Gran.altura("SD"))
        assertEquals(0, Gran.altura("Automático"))
    }

    @Test
    fun granMaximaEconomicaEMinima() {
        val fs = listOf(360 to "https://gran/360.mp4", 480 to "https://gran/480.mp4", 720 to "https://gran/720.mp4", 1080 to "https://gran/1080.mp4")
        assertEquals("https://gran/1080.mp4", Gran.escolherFonte(fs, "max"))
        assertEquals("https://gran/480.mp4", Gran.escolherFonte(fs, "eco"))
        assertEquals("https://gran/360.mp4", Gran.escolherFonte(fs, "min"))
    }

    @Test
    fun granComQualidadeDesconhecida() {
        // só uma fonte sem rótulo: é ela em qualquer qualidade
        val so = listOf(0 to "https://gran/unica.mp4")
        listOf("max", "eco", "min").forEach { assertEquals("https://gran/unica.mp4", Gran.escolherFonte(so, it)) }
        // a desconhecida não ganha da conhecida na máxima
        val mista = listOf(0 to "https://gran/auto.mp4", 720 to "https://gran/720.mp4")
        assertEquals("https://gran/720.mp4", Gran.escolherFonte(mista, "max"))
    }

    // ------------------------------------------------------------ OK.ru

    @Test
    fun okOrdenaAsQualidadesDaMenorParaAMaior() {
        val l = listOf("hd" to "h", "mobile" to "m", "full" to "f", "sd" to "s", "nova" to "n")
        assertEquals(listOf("mobile", "sd", "nova", "hd", "full"), Ok.ordenarQualidades(l).map { it.first })
    }

    @Test
    fun okMaximaEconomicaEMinima() {
        val l = Ok.ordenarQualidades(listOf("hd" to "https://ok/hd", "lowest" to "https://ok/lowest",
            "full" to "https://ok/full", "sd" to "https://ok/sd", "low" to "https://ok/low"))
        assertEquals("https://ok/full", Ok.escolherQualidade(l, "max"))
        assertEquals("https://ok/sd", Ok.escolherQualidade(l, "eco"))
        assertEquals("https://ok/lowest", Ok.escolherQualidade(l, "min"))
    }

    @Test
    fun okSoComQualidadesAltasEconomicaPegaAMenor() {
        val l = Ok.ordenarQualidades(listOf("full" to "https://ok/full", "hd" to "https://ok/hd"))
        assertEquals("https://ok/hd", Ok.escolherQualidade(l, "eco"))
    }
}
