package com.meuapp.player

import androidx.media3.common.PlaybackParameters
import androidx.media3.common.audio.AudioProcessor
import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class CadeiaSilencioTest {
    /** Passa [ms] de som pela cadeia, como o Media3 faz; devolve quantos ms saíram. */
    private fun passar(c: CadeiaSilencio, ms: Int, voz: Boolean): Int {
        val corte = c.audioProcessors[1]; val sonic = c.audioProcessors[2]; var saiu = 0
        repeat(ms / 20) { n ->
            val b = ByteBuffer.allocateDirect(960 * 2).order(ByteOrder.nativeOrder())
            repeat(960) { b.putShort(if (voz) (6000 * Math.sin((n * 960 + it) * 0.03)).toInt().toShort() else 0) }
            b.flip(); corte.queueInput(b)
            var o = corte.output
            if (sonic.isActive && o.hasRemaining()) { sonic.queueInput(o); o = sonic.output }
            saiu += o.remaining()
        }
        return saiu / 96
    }
    private fun trecho(c: CadeiaSilencio, v: Float) {
        c.applyPlaybackParameters(PlaybackParameters(v)); c.applySkipSilenceEnabled(true)
        c.audioProcessors.forEach { it.configure(AudioProcessor.AudioFormat(48000, 1, 2)); it.flush(AudioProcessor.StreamMetadata.DEFAULT) }
    }

    @Test fun posicaoContaOsCortesDoProprioTrecho() {
        var avisos = 0
        val c = CadeiaSilencio(FolgaSilencio()) { avisos++ }
        trecho(c, 1f)
        val saiu = passar(c, 2000, true) + passar(c, 10_000, false) + passar(c, 1000, true)
        assertEquals("na fala, nada pulado", 1000.0, c.getMediaDuration(1_000_000) / 1000.0, 1.0)
        assertEquals("depois da pausa, a aula toda", 13_000.0, c.getMediaDuration(saiu * 1000L) / 1000.0, 200.0)
        assertEquals(1, avisos)
        // trocou de velocidade duas vezes seguidas: o trecho novo começa do zero, sem herdar os 10 s
        trecho(c, 1.5f); trecho(c, 2f); passar(c, 3000, true)
        assertEquals(1000.0, c.getMediaDuration(500_000) / 1000.0, 60.0)
        assertEquals(0L, c.skippedOutputFrameCount)
    }
}
