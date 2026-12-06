package com.meuapp.player

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Testes de unidade da extração do YouTube ([YtExtracao]).
 * Roda sem emulador e sem rede: `gradle testDebugUnitTest`.
 * Usa só HTML/JSON de exemplo mínimos, no formato que o YouTube devolve.
 */
class YtExtracaoTest {

    @Test
    fun playlistVideoRendererExtraiIdTituloEDuracao() {
        val json = JSONObject(
            """
            {"contents": [
              {"playlistVideoRenderer": {"videoId": "abc123", "title": {"simpleText": "Aula 1"}, "lengthSeconds": "754"}},
              {"playlistVideoRenderer": {"videoId": "def456", "title": {"runs": [{"text": "Aula "}, {"text": "2"}]}, "lengthText": {"simpleText": "12:34"}}}
            ]}
            """.trimIndent()
        )
        val r = YtExtracao.extrairVideos(json)
        assertEquals(2, r.videos.size)
        assertEquals("abc123", r.videos[0].id)
        assertEquals("Aula 1", r.videos[0].titulo)
        assertEquals(754, r.videos[0].duracao)
        assertEquals("Aula 2", r.videos[1].titulo)
        assertEquals(754, r.videos[1].duracao)
        assertTrue(r.encontrouRenderer)
        assertNull(r.motivo)
    }

    @Test
    fun playlistVideoRendererIgnoraNaoJogavelEDuplicado() {
        val json = JSONObject(
            """
            {"a": {"playlistVideoRenderer": {"videoId": "x1", "title": {"simpleText": "Ok"}, "lengthSeconds": "60"}},
             "b": {"playlistVideoRenderer": {"videoId": "x1", "title": {"simpleText": "Repetido"}, "lengthSeconds": "60"}},
             "c": {"playlistVideoRenderer": {"videoId": "x2", "title": {"simpleText": "Bloqueado"}, "isPlayable": false, "lengthSeconds": "60"}}}
            """.trimIndent()
        )
        val r = YtExtracao.extrairVideos(json)
        assertEquals(listOf("x1"), r.videos.map { it.id })
        assertEquals("Ok", r.videos[0].titulo)
    }

    @Test
    fun lockupViewModelExtraiVideoETokenDeContinuacao() {
        val json = JSONObject(
            """
            {"a": {"lockupViewModel": {"contentId": "lk987", "contentType": "VIDEO",
              "metadata": {"lockupMetadataViewModel": {"title": {"content": "Aula Lockup"}}},
              "contentImage": {"thumbnailViewModel": {"image": {"sources": []}}},
              "thumbnailBadgeViewModel": {"text": "1:02:03"}}},
             "b": {"continuationItemRenderer": {"continuationEndpoint": {"continuationCommand": {"token": "CONT123"}}}}}
            """.trimIndent()
        )
        val r = YtExtracao.extrairVideos(json)
        assertEquals(1, r.videos.size)
        assertEquals("lk987", r.videos[0].id)
        assertEquals("Aula Lockup", r.videos[0].titulo)
        assertEquals(3723, r.videos[0].duracao)
        assertEquals("CONT123", r.continuacao)
    }

    @Test
    fun extrairVideosVazioExplicaMotivo() {
        val r = YtExtracao.extrairVideos(JSONObject("{}"))
        assertTrue(r.videos.isEmpty())
        assertFalse(r.encontrouRenderer)
        assertNull(r.continuacao)
        assertNotNull(r.motivo)
        assertTrue(r.motivo!!.contains("layout"))
    }

    @Test
    fun ytInitialDataAusenteTemMotivo() {
        val r = YtExtracao.dadosIniciais("<html><head><title>YouTube</title></head><body>sem dados</body></html>")
        assertFalse(r.encontrouJson)
        assertNull(r.dados)
        assertTrue(r.motivo!!.contains("ytInitialData"))
    }

    @Test
    fun ytInitialDataPresenteEhLido() {
        val html = """<html><script>var ytInitialData = {"playlistMetadataRenderer": {"title": "Minha Playlist"}};</script></html>"""
        val r = YtExtracao.dadosIniciais(html)
        assertTrue(r.encontrouJson)
        assertNull(r.motivo)
        assertEquals("Minha Playlist", YtExtracao.tituloDe(r.dados!!))
    }

    @Test
    fun tituloPrefereOgTitleEDecodifica() {
        val html = """<html><head><meta property="og:title" content="Curso de Direito &amp; Concursos"></head><body></body></html>"""
        val titulo = YtExtracao.tituloComFonte(html, JSONObject("""{"playlistMetadataRenderer": {"title": "Outro"}}"""))
        assertEquals("Curso de Direito & Concursos", titulo.titulo)
        assertEquals("og:title", titulo.fonte)
    }

    @Test
    fun tituloCaiParaPlaylistMetadataRenderer() {
        val titulo = YtExtracao.tituloComFonte("<html></html>", JSONObject("""{"x": {"playlistMetadataRenderer": {"title": "Só Metadata"}}}"""))
        assertEquals("Só Metadata", titulo.titulo)
        assertEquals("playlistMetadataRenderer", titulo.fonte)
    }

    @Test
    fun rssExtraiVideosEDecodificaTitulo() {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <feed xmlns:yt="http://www.youtube.com/xml/schemas/2015">
              <entry><yt:videoId>rss111</yt:videoId><title>Aula &amp; Exercícios</title></entry>
              <entry><yt:videoId>rss222</yt:videoId><title>Segunda aula</title></entry>
            </feed>
        """.trimIndent()
        val videos = YtExtracao.extrairRss(xml)
        assertEquals(listOf("rss111", "rss222"), videos.map { it.id })
        assertEquals("Aula & Exercícios", videos[0].titulo)
        assertEquals(0, videos[0].duracao)
    }

    @Test
    fun segundosConverteDuracoes() {
        assertEquals(3723, YtExtracao.segundos("1:02:03"))
        assertEquals(754, YtExtracao.segundos("12:34"))
        assertEquals(45, YtExtracao.segundos("0:45"))
        assertEquals(0, YtExtracao.segundos("ao vivo"))
        assertEquals(0, YtExtracao.segundos(""))
    }

    @Test
    fun htmlDecodificaEntidades() {
        assertEquals("Tom & Jerry", YtExtracao.html("Tom &amp; Jerry"))
        assertEquals("A <B>", YtExtracao.html("A &lt;B&gt;"))
        assertEquals("aspas 'x'", YtExtracao.html("aspas &#39;x&#39;"))
    }

    @Test
    fun playlistsDaContaIgnoraCurtidas() {
        val dados = JSONObject(
            """
            {"a": {"lockupViewModel": {"contentId": "PLabc", "contentType": "PLAYLIST",
              "metadata": {"lockupMetadataViewModel": {"title": {"content": "Assistir mais tarde"}}}}},
             "b": {"lockupViewModel": {"contentId": "LL", "contentType": "PLAYLIST",
              "metadata": {"lockupMetadataViewModel": {"title": {"content": "Curtidas"}}}}},
             "c": {"gridPlaylistRenderer": {"playlistId": "PLxyz", "title": {"simpleText": "Curso"}}}}
            """.trimIndent()
        )
        val listas = YtExtracao.extrairPlaylistsDaConta(dados)
        assertEquals(listOf("PLabc" to "Assistir mais tarde", "PLxyz" to "Curso"), listas)
    }

    @Test
    fun chaveEversaoInnertube() {
        val html = """{"INNERTUBE_API_KEY":"CHAVE123","INNERTUBE_CLIENT_VERSION":"2.20250101.00.00"}"""
        assertEquals("CHAVE123", YtExtracao.chaveApi(html))
        assertEquals("2.20250101.00.00", YtExtracao.versaoCliente(html))
        assertEquals("2.20250101.00.00", YtExtracao.versaoCliente("<html></html>"))
    }
}
