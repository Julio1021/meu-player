package com.meuapp.player

import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** O Sonic do Media3 1.5.1 travava ou caía ao trocar a velocidade. Se voltar numa atualização do motor, aparece aqui. */
class TrocaVelocidadeTest {
    @Test fun trocarDeVelocidadeSempreTermina() {
        val sorte = java.util.Random(3)
        for (v in listOf(0.5f, 0.8f, 0.9f, 0.95f, 1.25f, 2f, 3f)) {
            val travadas = (1..400).count {
                val p = SonicAudioProcessor(); p.setSpeed(v)
                p.configure(AudioProcessor.AudioFormat(44100, 2, 2)); p.flush(AudioProcessor.StreamMetadata.DEFAULT)
                val f = 80 + sorte.nextInt(250); var k = 0
                repeat(sorte.nextInt(30)) {
                    val b = ByteBuffer.allocateDirect(4096).order(ByteOrder.nativeOrder())
                    repeat(1024) { val s = (6000 * Math.sin(2 * Math.PI * f * k++ / 44100) + sorte.nextGaussian() * 200).toInt().toShort(); b.putShort(s); b.putShort(s) }
                    b.flip(); p.queueInput(b); p.output
                }
                // o aviso de fim é repetido a cada volta
                runCatching { repeat(5) { p.queueEndOfStream(); p.output } }.isFailure || !p.isEnded
            }
            assertEquals("${v}x", 0, travadas)
        }
    }
}
