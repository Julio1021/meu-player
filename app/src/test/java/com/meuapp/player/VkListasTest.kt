package com.meuapp.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Playlists do VK: endereço de playlist aberta na aba Site e o código de cada lista no app. */
class VkListasTest {

    @Test
    fun reconhecePlaylistPeloEndereco() {
        assertEquals("-220754053" to "2", Vk.listaDaUrl("https://vkvideo.ru/playlist/-220754053_2"))
        assertEquals("123456" to "7", Vk.listaDaUrl("https://m.vkvideo.ru/playlist/123456_7?linked=1"))
        assertEquals("123456" to "7", Vk.listaDaUrl("https://vk.com/video/playlist/123456_7"))
        assertEquals("-1" to "45", Vk.listaDaUrl("https://vk.com/videos-1?z=x&section=album_45"))
    }

    @Test
    fun naoConfundeOutrasPaginas() {
        assertNull(Vk.listaDaUrl("https://vkvideo.ru/video-220754053_456239017"))
        assertNull(Vk.listaDaUrl("https://m.vkvideo.ru/my_albums"))
        assertNull(Vk.listaDaUrl("https://vk.com/videos-1"))
    }

    @Test
    fun listaDaPropriaContaFicaSoComONumero() {
        // as playlists de sempre não mudam de código (progresso e downloads continuam)
        assertEquals("7", Vk.codigoLista("123456", "123456", "7"))
        assertEquals("123456" to "7", Vk.partesLista("123456", "7"))
    }
}
