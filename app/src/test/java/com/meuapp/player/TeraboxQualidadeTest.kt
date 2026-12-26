package com.meuapp.player

import com.meuapp.player.TeraboxQualidade.Item
import com.meuapp.player.TeraboxQualidade.Resultado
import com.meuapp.player.TeraboxQualidade.Veredito
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

class TeraboxQualidadeTest {
    private fun caixa(tipo: String, corpo: ByteArray) = ByteArrayOutputStream().also { o ->
        DataOutputStream(o).run { writeInt(corpo.size + 8); writeBytes(tipo); write(corpo) } }.toByteArray()
    private fun tkhd(w: Int, h: Int, v: Int = 0) = caixa("tkhd", ByteArrayOutputStream().also { o ->
        DataOutputStream(o).run { writeByte(v); write(ByteArray((if (v == 1) 88 else 76) - 1)); writeInt(w shl 16); writeInt(h shl 16) } }.toByteArray())
    private fun moov(vararg t: ByteArray) = caixa("moov", caixa("mvhd", ByteArray(100)) + t.map { caixa("trak", it + caixa("mdia", ByteArray(50))) }.fold(ByteArray(0)) { a, b -> a + b })

    private fun medir(b: ByteArray, lidos: MutableList<Long> = mutableListOf()) = TeraboxQualidade.dimensoesMp4(b.size.toLong()) { p, n ->
        lidos += p; if (p + n <= b.size) b.copyOfRange(p.toInt(), p.toInt() + n) else null }

    @Test fun resolucaoComCabecalhoNoComecoOuNoFim() {
        val ftyp = caixa("ftyp", ByteArray(16)); val video = caixa("mdat", ByteArray(500_000))
        assertEquals(1280 to 720, medir(ftyp + moov(tkhd(1280, 720)) + video))
        val lidos = mutableListOf<Long>()
        // áudio primeiro (sem tamanho), depois o vídeo; cabeçalho no fim do arquivo
        assertEquals(1920 to 1080, medir(ftyp + video + moov(tkhd(0, 0), tkhd(1920, 1080, 1)), lidos))
        assertTrue("não lê o vídeo", lidos.none { it in 100L..500_000L })
    }

    @Test fun arquivoQueNaoEMp4() {
        assertNull(medir(ByteArray(2000) { 0x1A }))
        assertNull(medir(ByteArray(0)))
        assertNull(medir(caixa("ftyp", ByteArray(16)) + caixa("mdat", ByteArray(100))))
    }

    @Test fun resolucaoInformadaPeloSite() {
        assertEquals(720, TeraboxQualidade.alturaInformada(JSONObject("{\"width\":1280,\"height\":720}")))
        assertEquals(480, TeraboxQualidade.alturaInformada(JSONObject("{\"resolution\":\"width:854,height:480\"}")))
        assertNull(TeraboxQualidade.alturaInformada(JSONObject("{\"dlink\":\"x\"}")))
    }

    @Test fun vereditos() {
        assertEquals(Veredito.MELHOR, TeraboxQualidade.veredito(720, 720, 720))
        assertEquals(Veredito.MELHOR, TeraboxQualidade.veredito(480, 480, 360))
        assertEquals(Veredito.HA_MAIOR, TeraboxQualidade.veredito(480, 720, 720))
        assertEquals(Veredito.QUASE_IGUAL, TeraboxQualidade.veredito(424, 424, 480))
        assertEquals(Veredito.LIMITE_SITE, TeraboxQualidade.veredito(360, 360, 480))
        assertEquals(Veredito.LIMITE_SITE, TeraboxQualidade.veredito(480, 480, 1080))
        assertEquals(Veredito.SEM_ORIGINAL, TeraboxQualidade.veredito(480, 480, 0))
        assertEquals(Veredito.INCERTO, TeraboxQualidade.veredito(0, 0, 720))
        assertEquals(Veredito.INCERTO, TeraboxQualidade.veredito(480, 0, 1080))
    }

    @Test fun textoNaoAfirmaOQueNaoConferiu() {
        val recusou = listOf(Item(1080, false, 0, "o TeraBox não entregou (código 2)"), Item(480, true, 480, ""))
        val limite = TeraboxQualidade.texto(Resultado(recusou, 1080, ""), 480, true)
        assertTrue(limite.toString(), limite.second.contains("Original: 1080p") && limite.second.contains("não entregou versão maior"))
        val semOrig = TeraboxQualidade.texto(Resultado(recusou, 0, "HTTP 403"), 480, true)
        assertFalse(semOrig.toString(), semOrig.second.contains("igual à do arquivo original"))
        assertTrue(semOrig.second.contains("não dá para dizer"))
        val rede = TeraboxQualidade.texto(Resultado(listOf(Item(1080, false, 0, Terabox.POR_INTERNET), Item(480, true, 480, "")), 1080, ""), 480, true)
        assertEquals("Não deu para ter certeza", rede.first)
    }
}
