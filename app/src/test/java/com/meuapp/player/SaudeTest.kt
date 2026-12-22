package com.meuapp.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Saúde dos sites: as partes que decidem o veredito (sem internet). */
class SaudeTest {

    @Test
    fun estadoGeralEhOPior() {
        val E = Saude.Estado.values()
        assertEquals(Saude.Estado.FALHA, Saude.pior(listOf(Saude.Estado.OK, Saude.Estado.FALHA, Saude.Estado.AVISO)))
        assertEquals(Saude.Estado.AVISO, Saude.pior(listOf(Saude.Estado.OK, Saude.Estado.AVISO, Saude.Estado.PULADO)))
        assertEquals(Saude.Estado.OK, Saude.pior(listOf(Saude.Estado.OK, Saude.Estado.PULADO)))
        assertEquals(Saude.Estado.PULADO, Saude.pior(listOf(Saude.Estado.PULADO)))
        assertEquals(Saude.Estado.PULADO, Saude.pior(emptyList()))
        assertEquals(4, E.size)
    }

    private fun bytes(vararg s: Any): ByteArray = s.flatMap { x ->
        when (x) { is String -> x.toByteArray(Charsets.ISO_8859_1).toList(); is Int -> listOf(x.toByte()); else -> emptyList() }
    }.toByteArray()

    @Test
    fun reconheceOsFormatosDeVideo() {
        assertEquals("MP4", Saude.tipoDoArquivo(bytes(0, 0, 0, 0x20, "ftypisom"), null))
        assertEquals("MP4 em partes", Saude.tipoDoArquivo(bytes(0, 0, 0, 0x18, "styp"), null))
        val ts = ByteArray(400).also { it[0] = 0x47; it[188] = 0x47 }
        assertEquals("TS", Saude.tipoDoArquivo(ts, null))
        assertEquals("WebM", Saude.tipoDoArquivo(bytes(0x1A, 0x45, 0xDF, 0xA3, 0, 0), null))
        assertEquals("vídeo", Saude.tipoDoArquivo(bytes("xxxxxxxx"), "video/mp4"))
    }

    @Test
    fun paginaDeLoginNaoEhVideo() {
        assertNull(Saude.tipoDoArquivo("<!DOCTYPE html><html>Entrar</html>".toByteArray(), "text/html"))
        assertNull(Saude.tipoDoArquivo(ByteArray(0), null))
    }

    @Test
    fun loginVencidoMandaEntrarNoSite() {
        val (msg, dica) = Saude.explicar(SemLogin("HTTP 401"), "Estratégia Carreiras Jurídicas")
        assertTrue(msg.contains("Login vencido"))
        assertTrue(dica!!.contains("aba Site"))
        assertTrue(dica.contains("Estratégia Carreiras Jurídicas"))
    }

    @Test
    fun siteQueMudouOFormatoPedeORelatorio() {
        val (msg, dica) = Saude.explicar(org.json.JSONException("Value <html> cannot be converted"), "Gran Cursos")
        assertTrue(msg.contains("formato"))
        assertTrue(dica!!.contains("relatório"))
    }

    @Test
    fun erroNaoMostraSenhaNemToken() {
        val (msg, _) = Saude.explicar(java.io.IOException("falhou https://api.site/x?access_token=abc123segredo&id=1"), "Site")
        assertTrue(!msg.contains("abc123segredo"))
    }

    @Test
    fun lentidaoEForaDoAr() {
        assertTrue(Saude.explicar(java.net.SocketTimeoutException(), "X").first.contains("demorou"))
        assertTrue(Saude.explicar(java.net.UnknownHostException("x"), "X").first.contains("Não consegui chegar"))
    }
}
