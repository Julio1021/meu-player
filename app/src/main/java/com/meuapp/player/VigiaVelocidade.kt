@file:OptIn(UnstableApi::class)

package com.meuapp.player

import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import java.nio.ByteBuffer

/**
 * O componente que muda a velocidade (Sonic), sem o defeito do Media3 1.5.1: ao trocar de velocidade ele às vezes chega a
 * um resto de som negativo. Aí ou nunca avisa que terminou (a aula fica parada até ser fechada) ou, avisado do fim outra
 * vez, escreve fora da memória e derruba o player. Corrigido no Media3 1.6.0. Aqui o aviso de fim vale uma vez só e,
 * depois dele, se não saiu mais som é porque acabou.
 */
internal class SonicSeguro(private val sonic: SonicAudioProcessor = SonicAudioProcessor()) : AudioProcessor by sonic {
    private var fim = false
    private var vazio = false

    fun velocidade(v: Float, tom: Float) { sonic.setSpeed(v); sonic.setPitch(tom) }
    fun duracaoTocada(us: Long) = if (sonic.isActive) sonic.getMediaDuration(us) else us

    override fun queueEndOfStream() {
        if (fim) return   // o Media3 repete o aviso a cada volta
        fim = true; sonic.queueEndOfStream()
    }
    override fun getOutput(): ByteBuffer = sonic.output.also { if (fim && !it.hasRemaining()) vazio = true }
    override fun isEnded() = sonic.isEnded || (fim && vazio)
    override fun flush() { fim = false; vazio = false; sonic.flush() }
    override fun reset() { fim = false; vazio = false; sonic.reset() }
}

/**
 * Rede de segurança da troca de velocidade: nos segundos seguintes confere se a aula anda (posição e imagem). Parou com
 * vídeo já carregado? Recomeça do mesmo ponto; se ainda assim não anda, reabre o vídeo — o que fechar e voltar fazia.
 */
internal class VigiaVelocidade(private val p: ExoPlayer, private val anotar: (String) -> Unit) : Player.Listener {
    private val h = Handler(Looper.getMainLooper())
    private var fim = 0L
    private var parado = 0          // segundos seguidos sem andar
    private var semImagem = 0
    private var socorros = 0
    private var pos = C.TIME_UNSET
    private var item: String? = null
    private var quadros = 0
    private var comImagem = false   // a imagem estava andando antes da troca

    private fun quadrosAgora() = p.videoDecoderCounters?.let { it.renderedOutputBufferCount + it.droppedBufferCount + it.skippedOutputBufferCount } ?: 0
    private fun devia() = p.playWhenReady && p.playerError == null && p.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE &&
        (p.playbackState == Player.STATE_READY || (p.playbackState == Player.STATE_BUFFERING && p.totalBufferedDuration > 8_000))

    // antes da troca: a imagem anda? (tela apagada ou slide parado não contam)
    private var amostra = 0; private var amostraEm = 0L
    fun amostrar() {
        val agora = android.os.SystemClock.elapsedRealtime(); val q = quadrosAgora()
        val s = (agora - amostraEm) / 1000f
        if (fim == 0L) comImagem = p.isPlaying && amostraEm > 0 && s in 1f..15f && (q - amostra) / s > 5f
        amostra = q; amostraEm = agora
    }

    override fun onPlaybackParametersChanged(v: PlaybackParameters) {
        fim = android.os.SystemClock.elapsedRealtime() + DURACAO
        parado = 0; semImagem = 0; socorros = 0; guardar()
        h.removeCallbacks(conferir); h.postDelayed(conferir, PASSO)
    }

    private fun guardar() { pos = p.currentPosition; item = p.currentMediaItem?.mediaId; quadros = quadrosAgora() }

    private val conferir = object : Runnable {
        override fun run() {
            if (android.os.SystemClock.elapsedRealtime() > fim) { fim = 0; return }
            if (!devia() || item != p.currentMediaItem?.mediaId) { parado = 0; semImagem = 0 }
            else {
                val andou = kotlin.math.abs(p.currentPosition - pos) >= 100
                parado = if (andou) 0 else parado + 1
                semImagem = if (comImagem && andou && quadrosAgora() == quadros) semImagem + 1 else 0
                if (parado >= 3 || semImagem >= 5) socorrer(if (parado >= 3) "a aula parou" else "a imagem parou")
            }
            guardar()
            h.postDelayed(this, PASSO)
        }
    }

    private fun socorrer(o: String) {
        val ponto = p.currentPosition.coerceAtLeast(0); val v = p.playbackParameters.speed
        parado = 0; semImagem = 0; socorros++
        when (socorros) {
            1 -> { anotar("$o depois de trocar a velocidade (${v}x): recomecei do mesmo ponto"); p.seekTo(ponto) }
            2 -> { anotar("$o de novo depois de trocar a velocidade (${v}x): reabri o vídeo"); p.stop(); p.seekTo(ponto); p.prepare(); p.play() }
            else -> { fim = 0L }
        }
        if (socorros <= 2) fim = android.os.SystemClock.elapsedRealtime() + DURACAO
    }

    fun parar() { h.removeCallbacksAndMessages(null) }

    private companion object { const val PASSO = 1_000L; const val DURACAO = 15_000L }
}
