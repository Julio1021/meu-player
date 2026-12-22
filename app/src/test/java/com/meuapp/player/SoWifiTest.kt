package com.meuapp.player

import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Baixar só no Wi-Fi": quais pedidos gastam internet e quando foram liberados pelos dados. */
class SoWifiTest {
    private fun pedido(src: String) = JSONObject().put("src", src)

    @Test
    fun siteUsaInternet() {
        assertTrue(SoWifi.usaInternet(pedido("https://cdn.estrategia.com/video.mp4")))
        assertTrue(SoWifi.usaInternet(null))
    }

    @Test
    fun arquivoDoCelularNaoUsa() {
        assertFalse(SoWifi.usaInternet(pedido("content://media/external/video/media/123")))
        assertFalse(SoWifi.usaInternet(pedido("file:///storage/emulated/0/Movies/aula.mp4")))
    }

    @Test
    fun arquivoDoDriveUsa() {
        assertTrue(SoWifi.usaInternet(pedido("content://com.google.android.apps.docs.storage/document/acc%3D1%3Bdoc%3Dencoded")))
    }

    @Test
    fun liberadoPelosDados() {
        assertTrue(SoWifi.liberado(JSONObject().put("dados", true)))
        assertFalse(SoWifi.liberado(JSONObject()))
        assertFalse(SoWifi.liberado(null))
    }
}
