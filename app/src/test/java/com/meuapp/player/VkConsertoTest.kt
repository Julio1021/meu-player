package com.meuapp.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VkConsertoTest {
    @Test fun novoFicaLogoAntesDoAntigo() {
        // o VK põe o vídeo novo no topo; ele deve ir para o lugar do antigo
        val atual = listOf("N", "A1", "A2", "VELHO", "A4")
        assertEquals(listOf("A1", "A2", "N", "VELHO", "A4"), VkConserto.ordemDesejada(atual, "N", "VELHO"))
        // e só os de cima precisam ser refeitos (o resto fica parado)
        assertEquals(2, VkEnvio.quantosMover(atual, VkConserto.ordemDesejada(atual, "N", "VELHO")!!))
    }

    @Test fun novoForaDaListaOuAntigoSumido() {
        assertEquals(listOf("A1", "N", "VELHO"), VkConserto.ordemDesejada(listOf("A1", "VELHO"), "N", "VELHO"))
        assertNull(VkConserto.ordemDesejada(listOf("N", "A1"), "N", "VELHO"))
        // antigo no topo: novo fica em primeiro
        assertEquals(listOf("N", "VELHO", "A1"), VkConserto.ordemDesejada(listOf("VELHO", "A1", "N"), "N", "VELHO"))
    }

    @Test fun tamanhoPeloContentRange() {
        assertEquals(1234L, VkConserto.totalDoIntervalo("bytes 100-1233/1234"))
        assertNull(VkConserto.totalDoIntervalo("bytes 0-1/*"))
        assertNull(VkConserto.totalDoIntervalo(null))
    }

    @Test fun primeiroEnderecoDaLista() {
        val mestre = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1\n\nvideo/720/index.m3u8?x=1\n#EXT-X-STREAM-INF:BANDWIDTH=2\nb.m3u8\n"
        assertEquals("https://cdn.vk/v/123/video/720/index.m3u8?x=1", VkConserto.primeiroEndereco(mestre, "https://cdn.vk/v/123/master.m3u8"))
        assertEquals("https://outro/seg1.ts", VkConserto.primeiroEndereco("#EXTINF:4,\nhttps://outro/seg1.ts", "https://cdn.vk/a.m3u8"))
        assertNull(VkConserto.primeiroEndereco("#EXTM3U\n#EXT-X-ENDLIST", "https://cdn.vk/a.m3u8"))
    }

    @Test fun duracaoDoEnvio() {
        assertTrue(VkConserto.duracaoConfere(3600, 3602))
        assertTrue(VkConserto.duracaoConfere(0, 100))
        assertFalse(VkConserto.duracaoConfere(3600, 1800))
    }
}
