package com.meuapp.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Testes da decisão de segundo plano do YouTube ([YtFundoDecisao]).
 * Roda sem emulador e sem rede: `gradle testDebugUnitTest`.
 */
class YtFundoDecisaoTest {

    @Test
    fun tocandoComFundoLigadoContinua() {
        assertTrue(YtFundoDecisao.decidirContinuar(true, true, 1, false))
    }

    @Test
    fun carregandoComFundoLigadoContinua() {
        // o bug: Voltar durante o buffering (estado 3) encerrava o motor
        assertTrue(YtFundoDecisao.decidirContinuar(true, true, 3, false))
    }

    @Test
    fun semEstadoAindaComFundoLigadoContinua() {
        // Voltar logo ao abrir, antes do primeiro callback do IFrame
        assertTrue(YtFundoDecisao.decidirContinuar(true, true, -1, false))
    }

    @Test
    fun videoNaFilaComFundoLigadoContinua() {
        assertTrue(YtFundoDecisao.decidirContinuar(true, true, 5, false))
    }

    @Test
    fun videoTerminouComFundoLigadoContinua() {
        // a sequência já avançou (ou o vídeo pode recomeçar pela notificação)
        assertTrue(YtFundoDecisao.decidirContinuar(true, true, 0, false))
    }

    @Test
    fun pausadoPeloUsuarioFecha() {
        assertFalse(YtFundoDecisao.decidirContinuar(true, true, 2, true))
    }

    @Test
    fun fundoDesligadoFechaMesmoTocando() {
        assertFalse(YtFundoDecisao.decidirContinuar(false, true, 1, false))
    }

    @Test
    fun semVideoFechaMesmoTocando() {
        assertFalse(YtFundoDecisao.decidirContinuar(true, false, 1, false))
    }

    @Test
    fun pausadoPeloUsuarioSoQuandoEstado2ESemTocar() {
        assertTrue(YtFundoDecisao.pausadoPeloUsuario(2, false))
        assertFalse(YtFundoDecisao.pausadoPeloUsuario(2, true))
        assertFalse(YtFundoDecisao.pausadoPeloUsuario(3, false))
        assertFalse(YtFundoDecisao.pausadoPeloUsuario(1, true))
        assertFalse(YtFundoDecisao.pausadoPeloUsuario(-1, false))
    }

    @Test
    fun tocandoOuCarregando() {
        assertTrue(YtFundoDecisao.tocandoOuCarregando(true, 1))
        assertTrue(YtFundoDecisao.tocandoOuCarregando(false, 3))
        assertFalse(YtFundoDecisao.tocandoOuCarregando(false, 2))
        assertFalse(YtFundoDecisao.tocandoOuCarregando(false, -1))
    }

    @Test
    fun voltarComContinuarMantemTelaViva() {
        // v10.5: Voltar não dá finish() nem destaca a WebView — a tela fica viva
        assertEquals(YtFundoDecisao.AcaoVoltar.MANTER_TELA, YtFundoDecisao.acaoAoVoltar(true))
    }

    @Test
    fun voltarSemContinuarFechaPlayer() {
        // pausado de propósito, 2º plano desligado ou sem vídeo: fecha como antes
        assertEquals(YtFundoDecisao.AcaoVoltar.FECHAR_PLAYER, YtFundoDecisao.acaoAoVoltar(false))
    }

    @Test
    fun semNadaParaTocarFecha() {
        // playlist terminou (sem repetir) ou o vídeo deu erro: o Voltar fecha o player
        assertFalse(YtFundoDecisao.decidirContinuar(true, true, 0, false, semNadaParaTocar = true))
        assertFalse(YtFundoDecisao.decidirContinuar(true, true, -1, false, semNadaParaTocar = true))
        assertTrue(YtFundoDecisao.decidirContinuar(true, true, 0, false, semNadaParaTocar = false))
    }
}
