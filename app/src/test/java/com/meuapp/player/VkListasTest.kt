package com.meuapp.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Reconhecimento das playlists do VK abertas na aba Site e o código de cada lista no app. */
class VkListasTest {

    @Test
    fun reconhecePlaylistPeloEndereco() {
        assertEquals("-220754053" to "2", Vk.listaDaUrl("https://vkvideo.ru/playlist/-220754053_2"))
        assertEquals("-220754053" to "2", Vk.listaDaUrl("https://m.vkvideo.ru/playlist/-220754053_2?linked=1"))
        assertEquals("123456" to "7", Vk.listaDaUrl("https://vk.com/video/playlist/123456_7"))
        assertEquals("-1" to "45", Vk.listaDaUrl("https://vk.com/videos-1?section=album_45"))
        assertEquals("-1" to "45", Vk.listaDaUrl("https://vk.com/videos-1?z=x&section=album_45"))
    }

    @Test
    fun naoConfundeOutrasPaginas() {
        assertNull(Vk.listaDaUrl("https://vkvideo.ru/video-220754053_456239017"))
        assertNull(Vk.listaDaUrl("https://m.vkvideo.ru/my_albums"))
        assertNull(Vk.listaDaUrl("https://vk.com/videos-1"))
    }

    @Test
    fun codigoDaListaNoApp() {
        // a da própria conta continua só com o número (as playlists antigas não mudam)
        assertEquals("7", Vk.codigoLista("123456", "123456", "7"))
        assertEquals("-220754053_2", Vk.codigoLista("123456", "-220754053", "2"))
        assertEquals("123456" to "7", Vk.partesLista("123456", "7"))
        assertEquals("-220754053" to "2", Vk.partesLista("123456", "-220754053_2"))
        assertEquals("999" to "3", Vk.partesLista("123456", "999_3"))
    }
}
