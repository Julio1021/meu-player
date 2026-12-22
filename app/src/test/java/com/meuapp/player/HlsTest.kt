package com.meuapp.player

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

/** Leitura das listas de vídeo em partes (HLS). */
class HlsTest {
    private val h = HlsCliente(JSONObject()) {}

    @Test
    fun atributosDaLinha() {
        val a = h.atributos("#EXT-X-STREAM-INF:BANDWIDTH=2500000,RESOLUTION=1280x720,CODECS=\"avc1.4d401f,mp4a.40.2\",AUDIO=\"aud\"")
        assertEquals("2500000", a["BANDWIDTH"])
        assertEquals("1280x720", a["RESOLUTION"])
        assertEquals("avc1.4d401f,mp4a.40.2", a["CODECS"])   // vírgula dentro das aspas não quebra
        assertEquals("aud", a["AUDIO"])
    }

    @Test
    fun chaveDeCriptografia() {
        val a = h.atributos("#EXT-X-KEY:METHOD=AES-128,URI=\"https://cdn/chave.key\",IV=0x1234")
        assertEquals("AES-128", a["METHOD"])
        assertEquals("https://cdn/chave.key", a["URI"])
        assertEquals("0x1234", a["IV"])
    }

    @Test
    fun enderecoRelativo() {
        assertEquals("https://cdn.site/videos/720/seg1.ts", h.resolver("https://cdn.site/videos/master.m3u8", "720/seg1.ts"))
        assertEquals("https://cdn.site/outro/seg.ts", h.resolver("https://cdn.site/videos/master.m3u8", "/outro/seg.ts"))
        assertEquals("https://outro.cdn/a.ts", h.resolver("https://cdn.site/videos/master.m3u8", "https://outro.cdn/a.ts"))
    }

    @Test
    fun rotuloDaVariante() {
        assertEquals("720p", HlsCliente.Variante("u", 2500000, 1280, 720, null, 0.0).rotulo())
        assertEquals("800 kbps", HlsCliente.Variante("u", 800000, 0, 0, null, 0.0).rotulo())
        assertEquals("Qualidade única", HlsCliente.Variante("u", 0, 0, 0, null, 0.0).rotulo())
    }
}
