package com.meuapp.player

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class CorteSilencioTest {
    private val taxa = 48000
    private val sorte = java.util.Random(7)

    /** "Fala": sílabas de 200 Hz com volume variando. [ms] de som, amplitude [amp], sobre um ruído [ruido]. */
    private fun fala(ms: Int, amp: Int, ruido: Int = 5) = ShortArray(taxa / 1000 * ms) { i ->
        val silaba = 0.55 + 0.45 * sin(2 * PI * 4 * i / taxa)
        (amp * silaba * sin(2 * PI * 200 * i / taxa) + sorte.nextGaussian() * ruido).toInt().coerceIn(-32768, 32767).toShort()
    }
    private fun pausa(ms: Int, ruido: Int = 5) = ShortArray(taxa / 1000 * ms) { (sorte.nextGaussian() * ruido).toInt().toShort() }

    private fun passar(c: CorteSilencio, som: ShortArray, canais: Int = 1, pedaco: Int = 1024): ShortArray {
        val r = ArrayList<Short>(som.size)
        fun tirar(b: ByteBuffer) { b.flip(); while (b.hasRemaining()) r += b.short }
        var i = 0
        while (i < som.size) {
            val f = minOf(som.size, i + pedaco * canais)
            val e = ByteBuffer.allocate((f - i) * 2).order(ByteOrder.LITTLE_ENDIAN)
            for (k in i until f) e.putShort(som[k]); e.flip()
            val s = ByteBuffer.allocate(c.capacidade(e.remaining())).order(ByteOrder.LITTLE_ENDIAN)
            c.processar(e, s); assertEquals(0, e.remaining()); tirar(s); i = f
        }
        val s = ByteBuffer.allocate(c.capacidade(0)).order(ByteOrder.LITTLE_ENDIAN); c.terminar(s); tirar(s)
        return r.toShortArray()
    }
    private fun ms(a: ShortArray) = a.size / (taxa / 1000)

    @Test fun falaSemPausaSaiIgual() {
        val som = fala(5000, 6000) + pausa(250) + fala(2003, 6000)   // pausa curta, tamanho quebrado
        assertArrayEquals(som, passar(CorteSilencio(taxa, 1), som))
    }

    @Test fun pausaViraOTamanhoEscolhido() {
        for (nivel in Silencio.niveis) {
            val c = CorteSilencio(taxa, 1).apply { manterMs = nivel.manterMs }
            val som = fala(3000, 6000) + pausa(3000) + fala(3000, 6000)
            val r = passar(c, som)
            assertEquals(nivel.nome, 6000.0 + nivel.manterMs, ms(r).toDouble(), 60.0)
            // nada se perde na conta: o que saiu + o que pulou = o que entrou
            assertEquals(som.size.toLong(), r.size + c.puladosAte(Long.MAX_VALUE))
        }
    }

    @Test fun aulaGravadaBaixoNaoPerdeFala() {
        // o limite fixo do Media3 (1024) cortaria esta aula inteira
        val som = fala(8000, 500) + pausa(2000) + fala(8000, 500)
        assertEquals(16_350.0, ms(passar(CorteSilencio(taxa, 1), som)).toDouble(), 80.0)
    }

    @Test fun ruidoDeFundoTambemEncurta() {
        val som = fala(6000, 8000, 150) + pausa(3000, 150) + fala(3000, 8000, 150)
        assertEquals(9_350.0, ms(passar(CorteSilencio(taxa, 1), som)).toDouble(), 120.0)
    }

    @Test fun vinhetaAltaNaoFazOProfessorSumir() {
        // música alta na abertura e depois um professor que fala bem mais baixo
        val r = passar(CorteSilencio(taxa, 1), fala(8000, 25000) + fala(20000, 1200))
        assertTrue("sobraram ${ms(r)} ms", ms(r) > 27_700)
    }

    @Test fun pausaLongaContinuaSendoPulada() {
        val r = passar(CorteSilencio(taxa, 1), fala(4000, 6000, 20) + pausa(60_000, 20) + fala(2000, 6000, 20))
        assertEquals(6_350.0, ms(r).toDouble(), 100.0)
    }

    @Test fun cliqueNoMeioDaPausaNaoConta() {
        val p = pausa(2000); for (i in 0 until 200) p[48_000 + 100 + i] = 9000
        assertEquals(6_350.0, ms(passar(CorteSilencio(taxa, 1), fala(3000, 6000) + p + fala(3000, 6000))).toDouble(), 60.0)
    }

    @Test fun emendaSemEstalo() {
        // ruído grave contínuo no fundo: sem a mistura, a emenda daria um degrau
        val zumbido = { i: Int -> 60 * sin(2 * PI * 37 * i / taxa) }
        val som = fala(3000, 6000, 0) + pausa(1503, 0) + fala(3000, 6000, 0)
        for (i in som.indices) som[i] = (som[i] + zumbido(i)).toInt().toShort()
        val r = passar(CorteSilencio(taxa, 1), som)
        val ini = 3050 * 48; val fim = 3300 * 48
        val degrau = (ini until fim).maxOf { abs(r[it + 1] - r[it]) }
        assertTrue("cortou", ms(r) < 6500); assertTrue("degrau $degrau", degrau <= 4)
    }

    @Test fun estereoFicaAlinhado() {
        val m = fala(2000, 6000) + pausa(2000) + fala(2000, 6000)
        val som = ShortArray(m.size * 2) { if (it % 2 == 0) m[it / 2] else (-m[it / 2]).toShort() }
        val r = passar(CorteSilencio(taxa, 2), som, canais = 2, pedaco = 777)
        assertEquals(0, r.size % 2)
        for (i in 0 until r.size / 2) assertTrue(abs(r[2 * i] + r[2 * i + 1]) <= 1)
    }

    @Test fun corteSoContaQuandoEOuvido() {
        val c = CorteSilencio(taxa, 1)
        val r = passar(c, fala(2000, 6000) + pausa(2000) + fala(1000, 6000) + pausa(2000) + fala(1000, 6000))
        assertEquals("ainda na primeira fala", 0L, c.puladosAte(taxa * 1L))
        val um = c.puladosAte(taxa * 5L / 2); assertEquals(1650.0, um / 48.0, 40.0)
        assertEquals(3300.0, c.puladosAte(r.size.toLong()) / 48.0, 80.0)
        c.recomecar(); assertEquals(0L, c.puladosAte(Long.MAX_VALUE))
    }

    @Test fun tempoPoupadoPorExtenso() {
        assertEquals("42 s", Silencio.tempo(42_900)); assertEquals("3 min 5 s", Silencio.tempo(185_000))
        assertEquals("12 min", Silencio.tempo(725_000)); assertEquals("1 h 05 min", Silencio.tempo(3_900_000))
    }
}
