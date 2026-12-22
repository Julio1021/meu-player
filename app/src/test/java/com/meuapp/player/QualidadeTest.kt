package com.meuapp.player

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A regra de ouro do app: no Wi-Fi, sempre a qualidade máxima — para assistir e para baixar.
 * Estes testes guardam essa regra e os casos que já deram problema (ex.: Vestibulares tocando 360p
 * porque o campo "data" do site era a versão menor do vídeo).
 */
class QualidadeTest {

    // ------------------------------------------------------------ qual qualidade vale agora

    @Test
    fun automaticaNoWifiEhSempreAMaxima() {
        assertEquals(Qualidade.MAX, Qualidade.efetiva(Qualidade.AUTO, redeMedida = false, nosDados = Qualidade.ECO))
        assertEquals(Qualidade.MAX, Qualidade.efetiva(Qualidade.AUTO, redeMedida = false, nosDados = Qualidade.MIN))
    }

    @Test
    fun automaticaNosDadosUsaOQueFoiEscolhidoParaOsDados() {
        assertEquals(Qualidade.ECO, Qualidade.efetiva(Qualidade.AUTO, redeMedida = true, nosDados = Qualidade.ECO))
        assertEquals(Qualidade.MIN, Qualidade.efetiva(Qualidade.AUTO, redeMedida = true, nosDados = Qualidade.MIN))
    }

    @Test
    fun modoFixoValeEmQualquerRede() {
        for (medida in listOf(true, false)) {
            assertEquals(Qualidade.MAX, Qualidade.efetiva(Qualidade.MAX, medida, Qualidade.MIN))
            assertEquals(Qualidade.ECO, Qualidade.efetiva(Qualidade.ECO, medida, Qualidade.MIN))
            assertEquals(Qualidade.MIN, Qualidade.efetiva(Qualidade.MIN, medida, Qualidade.ECO))
        }
    }

    // ------------------------------------------------------------ vídeo em partes (HLS): qual variante baixar

    private fun v(altura: Int) = HlsCliente.Variante("https://cdn/v$altura.m3u8", altura * 3000L, altura * 16 / 9, altura, null, 600.0)

    /** Como o app recebe: da melhor para a pior. */
    private val variantes = listOf(v(1080), v(720), v(480), v(360), v(240))

    @Test
    fun hlsMaximaBaixaAMelhorVariante() {
        assertEquals(1080, Qualidade.variante(variantes, Qualidade.MAX).altura)
        // nível vazio (pedido antigo, sem nível) também é a máxima
        assertEquals(1080, Qualidade.variante(variantes, "").altura)
    }

    @Test
    fun hlsEconomicaEhAMelhorAte480p() {
        assertEquals(480, Qualidade.variante(variantes, Qualidade.ECO).altura)
        // sem nenhuma até 480p: a menor que houver
        assertEquals(720, Qualidade.variante(listOf(v(1080), v(720)), Qualidade.ECO).altura)
    }

    @Test
    fun hlsEconomiaMaximaEhAMenor() {
        assertEquals(240, Qualidade.variante(variantes, Qualidade.MIN).altura)
    }

    // ------------------------------------------------------------ player: qual endereço tocar

    @After
    fun limparPlaylist() {
        listOf("q1", "q2").forEach { PlaylistAtual.economica.remove(it); PlaylistAtual.minima.remove(it); PlaylistAtual.melhor.remove(it) }
    }

    @Test
    fun playerNaMaximaUsaAFonteQueDeuAMaiorImagem() {
        PlaylistAtual.economica["q1"] = "https://cdn/480.mp4"
        PlaylistAtual.minima["q1"] = "https://cdn/240.mp4"
        PlaylistAtual.melhor["q1"] = "https://cdn/1080.mp4"
        assertEquals("https://cdn/1080.mp4", PlaylistAtual.alvo("q1", Qualidade.MAX))
        assertEquals("https://cdn/480.mp4", PlaylistAtual.alvo("q1", Qualidade.ECO))
        assertEquals("https://cdn/240.mp4", PlaylistAtual.alvo("q1", Qualidade.MIN))
    }

    @Test
    fun playerSemFonteConferidaTocaOPrincipal() {
        // null = o endereço principal do vídeo, que já é o de maior qualidade
        assertNull(PlaylistAtual.alvo("q2", Qualidade.MAX))
        // sem a menor, a economia máxima cai na econômica
        PlaylistAtual.economica["q2"] = "https://cdn/480.mp4"
        assertEquals("https://cdn/480.mp4", PlaylistAtual.alvo("q2", Qualidade.MIN))
    }

    // ------------------------------------------------------------ Estratégia: leitura das qualidades do vídeo

    private fun bloco(resolutions: Map<String, String>, data: String, extra: (JSONObject) -> Unit = {}) = JSONObject().put("type", "video")
        .put("data", JSONObject().put("resolved", JSONObject()
            .put("type", "video").put("id", "v1").put("name", "Atos administrativos - Parte 1")
            .put("video_duration", "00:42:10").put("file_size", 123456789L)
            .put("data", data)
            .put("resolutions", JSONObject(resolutions))
            .also(extra)))

    @Test
    fun estrategiaMaximaEhOMaiorCampoMesmoComDataMenor() {
        // o caso dos Vestibulares: "data" apontava para o 360p, e o app tocava 360p dizendo "HD"
        val (v, _) = CursoApi.avaliar(bloco(mapOf(
            "720p" to "https://cdn.estrategia/x_720.mp4",
            "480p" to "https://cdn.estrategia/x_480.mp4",
            "360p" to "https://cdn.estrategia/x_360.mp4",
            "m3u8" to "https://cdn.estrategia/x.m3u8"
        ), data = "https://cdn.estrategia/x_360.mp4"), 0)
        assertNotNull(v); v!!
        assertEquals("https://cdn.estrategia/x_720.mp4", v.url)
        assertEquals("https://cdn.estrategia/x_480.mp4", v.economica)
        assertEquals("https://cdn.estrategia/x_360.mp4", v.minima)
        assertEquals(2530, v.duracao)
        // todas as fontes, da maior para a menor, sem repetir o mesmo arquivo; HLS no fim
        assertEquals(listOf("720p", "480p", "360p", "em partes"), v.fontes.map { it.first })
        assertEquals("https://cdn.estrategia/x_720.mp4", v.fontes.first().second)
    }

    @Test
    fun estrategiaLinksAssinadosSemExtensao() {
        // link "materiais/sign/…" não termina em .mp4/.m3u8: a qualidade vem do nome do campo
        val (v, _) = CursoApi.avaliar(bloco(mapOf(
            "720p" to "https://api.estrategia.com/v3/materiais/sign/aaa",
            "360p" to "https://api.estrategia.com/v3/materiais/sign/bbb",
            "m3u8" to "https://api.estrategia.com/v3/materiais/sign/ccc"
        ), data = "https://api.estrategia.com/v3/materiais/sign/bbb"), 0)
        v!!
        assertEquals("https://api.estrategia.com/v3/materiais/sign/aaa", v.url)
        assertEquals("https://api.estrategia.com/v3/materiais/sign/bbb", v.economica)
        // o campo "m3u8" com link assinado vira vídeo em partes (marcado depois do "#", que não vai ao servidor)
        val hls = v.fontes.last().second
        assertEquals("https://api.estrategia.com/v3/materiais/sign/ccc" + CursoApi.MARCA_HLS, hls)
        assertTrue(CursoApi.ehHls(hls))
    }

    @Test
    fun estrategiaSoComVideoEmPartes() {
        val (v, _) = CursoApi.avaliar(bloco(emptyMap(), data = "https://cdn.estrategia/master.m3u8"), 0)
        v!!
        assertEquals("https://cdn.estrategia/master.m3u8", v.url)
        // sem arquivo menor, a econômica não troca de endereço (o player limita a taxa)
        assertNull(v.economica)
        assertNull(v.minima)
    }

    @Test
    fun estrategiaIgnoraBlocoInativoOuSemVideo() {
        val inativo = bloco(mapOf("720p" to "https://cdn/x.mp4"), data = "https://cdn/x.mp4").put("is_active", false)
        assertNull(CursoApi.avaliar(inativo, 0).first)
        val texto = JSONObject().put("type", "text").put("data", JSONObject().put("resolved", JSONObject().put("type", "text")))
        assertNull(CursoApi.avaliar(texto, 0).first)
    }

    @Test
    fun estrategiaVideoSemNomeGanhaNumero() {
        val (v, _) = CursoApi.avaliar(bloco(mapOf("720p" to "https://cdn/x.mp4"), data = "https://cdn/x.mp4") { it.put("name", "  ") }, 4)
        assertEquals("Vídeo 5", v!!.nome)
    }

    // ------------------------------------------------------------ formatos

    @Test
    fun duracaoEmVariosFormatos() {
        assertEquals(462, CursoApi.hms("00:07:42.63"))
        assertEquals(3723, CursoApi.hms("1:02:03"))
        assertEquals(600, CursoApi.hms("10:00"))
        assertEquals(75, CursoApi.hms("75"))
        assertEquals(0, CursoApi.hms(""))
        assertEquals(0, CursoApi.hms(null))
        assertEquals(0, CursoApi.hms("abc"))
    }

    @Test
    fun reconheceMp4EVideoEmPartes() {
        assertTrue(CursoApi.ehMp4("https://cdn/a.MP4?token=1"))
        assertFalse(CursoApi.ehMp4("https://cdn/a.m3u8"))
        assertTrue(CursoApi.ehHls("https://cdn/a.m3u8?x=1"))
        assertTrue(CursoApi.ehHls("https://api/materiais/sign/abc" + CursoApi.MARCA_HLS))
        assertFalse(CursoApi.ehHls("https://cdn/a.mp4"))
        assertFalse(CursoApi.ehHls(null))
        assertFalse(CursoApi.ehHls("content://x.m3u8"))
    }

    @Test
    fun marcaDeVideoEmPartesNaoDuplica() {
        val u = "https://api/materiais/sign/abc"
        val marcado = CursoApi.marcarHls(u)
        assertEquals(u + CursoApi.MARCA_HLS, marcado)
        assertEquals(marcado, CursoApi.marcarHls(marcado))
        assertEquals("https://cdn/a.m3u8", CursoApi.marcarHls("https://cdn/a.m3u8"))
    }
}
