package com.meuapp.player

/**
 * Decisão de manter o player do YouTube tocando em segundo plano ao sair da tela.
 *
 * Causa raiz do bug (v10.3 e v10.4): `YtPlayerActivity.sair()` e `onDestroy()`
 * decidiam pelo flag `YtMotor.tocando`, que só vira true no callback do IFrame
 * quando o vídeo começa de fato (estado 1) e fica false durante o carregamento
 * (estado 3, buffering) e antes do primeiro callback. Apertar Voltar nessa janela
 * chamava `encerrar()`, que destrói a WebView — o vídeo pausava sozinho.
 * Nas demais playlists o player é ExoPlayer local, com `isPlaying` síncrono, e o
 * serviço já está em foreground desde `onStart`, por isso não acontecia lá.
 *
 * Por que a v10.4 também falhou no aparelho real (10.4 instalada, 2º plano
 * ligado, provado por prints): a v10.4 corrigiu a decisão (`continuarEmFundo()`),
 * mas manteve o `finish()` + `soltar(web)`. Destacar a WebView da janela não
 * basta: sem janela, o Chromium pausa a mídia mesmo com o truque de
 * visibilidade (`onWindowVisibilityChanged` forçando VISIBLE) e mesmo com o
 * serviço em foreground — o serviço só mantém o processo, não a WebView.
 *
 * Regra v10.5: com 2º plano ligado e um vídeo carregado, o Voltar NÃO dá
 * `finish()` nem destaca a WebView. A tela do player fica viva na pilha,
 * parada mas não destruída, com a WebView ainda anexada à sua janela, e a
 * lista (YoutubeActivity) vem para frente por cima dela. A notificação traz
 * o player de volta; fechar pela notificação encerra o motor. Só fecha o
 * player quando o usuário pausou de propósito (estado 2), quando o 2º plano
 * está desligado ou quando não há vídeo. Buffering nunca é tratado como pausa.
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

    /** O que o Voltar faz no player do YouTube (v10.5). */
    enum class AcaoVoltar { MANTER_TELA, FECHAR_PLAYER }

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
    fun decidirContinuar(fundoLigado: Boolean, temVideo: Boolean, estado: Int, pausadoPeloUsuario: Boolean,
                         semNadaParaTocar: Boolean = false): Boolean {
        if (!fundoLigado) return false
        if (!temVideo) return false
        if (pausadoPeloUsuario) return false
        // playlist terminou (sem repetir) ou o vídeo deu erro: não há o que tocar fora da tela
        if (semNadaParaTocar) return false
        return true
    }

    /**
     * O que o Voltar faz: mantém a tela do player viva na pilha quando deve
     * continuar em fundo; só fecha o player quando a decisão é fechar.
     * Manter a tela viva (e não destacar a WebView) é o que faz o áudio
     * continuar no aparelho real — ver o comentário no topo deste arquivo.
     */
    fun acaoAoVoltar(continuarEmFundo: Boolean): AcaoVoltar =
        if (continuarEmFundo) AcaoVoltar.MANTER_TELA else AcaoVoltar.FECHAR_PLAYER

    /** Pausa explícita: estado 2 e sem tocar. Buffering (3) não é pausa. */
    fun pausadoPeloUsuario(estado: Int, tocando: Boolean): Boolean =
        estado == ESTADO_PAUSADO && !tocando

    /** Tocando agora ou carregando para tocar. */
    fun tocandoOuCarregando(tocando: Boolean, estado: Int): Boolean =
        tocando || estado == ESTADO_CARREGANDO
}
