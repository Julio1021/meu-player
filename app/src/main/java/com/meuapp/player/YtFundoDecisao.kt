package com.meuapp.player

/**
 * Decisão de manter o player do YouTube tocando em segundo plano ao sair da tela.
 *
 * Causa raiz do bug: `YtPlayerActivity.sair()` e `onDestroy()` decidiam pelo flag
 * `YtMotor.tocando`, que só vira true no callback do IFrame quando o vídeo começa
 * de fato (estado 1) e fica false durante o carregamento (estado 3, buffering) e
 * antes do primeiro callback. Apertar Voltar nessa janela chamava `encerrar()`,
 * que destrói a WebView — o vídeo pausava sozinho.
 * Nas demais playlists o player é ExoPlayer local, com `isPlaying` síncrono, e o
 * serviço já está em foreground desde `onStart`, por isso não acontecia lá.
 *
 * Regra nova: com 2º plano ligado e um vídeo carregado, o motor continua —
 * tocando, carregando ou ainda sem o primeiro estado — e só fecha quando o
 * usuário pausou de propósito (estado 2), quando o 2º plano está desligado
 * ou quando não há vídeo. Buffering nunca é tratado como pausa.
 *
 * Puro e sem android.*: dá para testar sem emulador.
 */
object YtFundoDecisao {
    /** Estados do IFrame do YouTube (onStateChange). */
    const val ESTADO_NAO_INICIADO = -1 // nenhum estado recebido ainda
    const val ESTADO_TERMINOU = 0
    const val ESTADO_TOCANDO = 1
    const val ESTADO_PAUSADO = 2
    const val ESTADO_CARREGANDO = 3 // buffering
    const val ESTADO_NA_FILA = 5 // vídeo carregado, pronto para tocar (cued)

    /**
     * Continua em segundo plano?
     * - fundoLigado: preferência "2º plano" (padrão ligada)
     * - temVideo: há playlist/vídeo carregado no motor
     * - estado: último estado do IFrame (-1 se nenhum ainda)
     * - pausadoPeloUsuario: o usuário pausou de propósito (estado 2)
     *
     * Vídeo terminado (0) continua: a sequência já avançou para o próximo
     * ou o vídeo pode recomeçar pela notificação.
     */
    fun decidirContinuar(fundoLigado: Boolean, temVideo: Boolean, estado: Int, pausadoPeloUsuario: Boolean): Boolean {
        if (!fundoLigado) return false
        if (!temVideo) return false
        if (pausadoPeloUsuario) return false
        return true
    }

    /** Pausa explícita: estado 2 e sem tocar. Buffering (3) não é pausa. */
    fun pausadoPeloUsuario(estado: Int, tocando: Boolean): Boolean =
        estado == ESTADO_PAUSADO && !tocando

    /** Tocando agora ou carregando para tocar. */
    fun tocandoOuCarregando(tocando: Boolean, estado: Int): Boolean =
        tocando || estado == ESTADO_CARREGANDO
}
