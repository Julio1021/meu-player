package com.meuapp.player

import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class SonicSeguroTest {
    /** Toca um pouco, avisa o fim (é o que a troca de velocidade faz) e diz quantas vezes ele nunca terminou. */
    private fun travadas(novo: () -> Pair<AudioProcessor, (Float) -> Unit>, v: Float): Int {
        val sorte = java.util.Random(3)
        return (1..400).count {
            val (p, velocidade) = novo()
            velocidade(v); p.configure(AudioProcessor.AudioFormat(44100, 2, 2)); p.flush()
            val f = 80 + sorte.nextInt(250); var k = 0
            repeat(sorte.nextInt(30)) {
                val b = ByteBuffer.allocateDirect(4096).order(ByteOrder.nativeOrder())
                repeat(1024) { val s = (6000 * Math.sin(2 * Math.PI * f * k++ / 44100) + sorte.nextGaussian() * 200).toInt().toShort(); b.putShort(s); b.putShort(s) }
                b.flip(); p.queueInput(b); p.output
            }
            // o Media3 avisa o fim de novo a cada volta: não pode travar nem cair
            runCatching { repeat(5) { p.queueEndOfStream(); p.output } }.isFailure || !p.isEnded
        }
    }

    @Test fun trocarDeVelocidadeSempreTermina() {
        val original = travadas({ SonicAudioProcessor().let { s -> s to { v: Float -> s.setSpeed(v) } } }, 0.95f)
        assertTrue("o defeito do Media3 não apareceu mais: dá para tirar o SonicSeguro", original > 0)
        for (v in listOf(0.5f, 0.8f, 0.9f, 0.95f, 1.25f, 2f, 3f))
            assertTrue("${v}x", travadas({ SonicSeguro().let { s -> s to { x: Float -> s.velocidade(x, 1f) } } }, v) == 0)
    }
}
