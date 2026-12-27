package com.meuapp.player

import com.meuapp.player.TeraPreparo.Aula
import com.meuapp.player.TeraPreparo.Resposta
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TeraPreparoTest {
    private var relogio = 0L
    private val pedidos = ArrayList<String>()
    private var juntasMax = 0

    private fun aulas(n: Int) = (1..n).map { Aula("tb-$it", "Aula $it", "u$it") }
    private fun motor(wifi: () -> Boolean = { true }, parar: () -> Boolean = { false }, limite: Long = 6 * 3600_000L, r: (Aula) -> Resposta) =
        TeraPreparo.Motor({ a -> pedidos += a.id; r(a) }, { relogio += it }, { relogio }, wifi, parar, limite)

    @Test fun converteDuasPorVezEConferePoucoAPouco() {
        val comecou = HashMap<String, Long>(); val fazendo = HashSet<String>()
        val f = motor { a ->
            val t0 = comecou.getOrPut(a.id) { relogio }
            if (relogio - t0 >= 120_000) { fazendo -= a.id; Resposta.Pronta }
            else { fazendo += a.id; juntasMax = maxOf(juntasMax, fazendo.size); Resposta.Preparando(((relogio - t0) / 1000).toInt()) }
        }.rodar(aulas(5))
        assertEquals(5, f.prontas); assertEquals(0, f.falhas); assertNull(f.motivo)
        assertEquals(2, juntasMax)
        assertTrue("poucos pedidos: ${pedidos.size}", pedidos.size <= 5 * 6)
    }

    @Test fun prontasPassamDireto() {
        val f = motor { Resposta.Pronta }.rodar(aulas(10))
        assertEquals(10, f.prontas); assertEquals(10, pedidos.size); assertTrue(relogio <= 25_000)
    }

    @Test fun paraSeOTeraboxRecusar() {
        val f = motor { Resposta.Recusada("código 9") }.rodar(aulas(30))
        assertEquals("código 9", f.motivo); assertEquals(3, pedidos.size)
    }

    @Test fun umaRecusaNoMeioNaoPara() {
        val f = motor { if (it.id == "tb-3") Resposta.Recusada("x") else Resposta.Pronta }.rodar(aulas(6))
        assertEquals(5, f.prontas); assertEquals(1, f.falhas); assertNull(f.motivo)
    }

    @Test fun loginVencidoParaNaHora() {
        assertEquals("login", motor { Resposta.Parar("login") }.rodar(aulas(5)).motivo); assertEquals(1, pedidos.size)
    }

    @Test fun semWifiNaoPedeNada() {
        val f = motor(wifi = { relogio > 600_000 }) { assertTrue(relogio > 600_000); Resposta.Pronta }.rodar(aulas(2))
        assertEquals(2, f.prontas)
    }

    @Test fun paradaNaoPrendeAFila() {
        val f = motor { if (it.id == "tb-1") Resposta.Preparando(0) else Resposta.Pronta }.rodar(aulas(4))
        assertEquals(3, f.prontas); assertEquals(1, f.falhas); assertNull(f.motivo)
    }

    @Test fun semInternetTentaDeNovo() {
        var n = 0
        val f = motor { if (++n <= 3) Resposta.SemInternet else Resposta.Pronta }.rodar(aulas(2))
        assertEquals(2, f.prontas); assertEquals(0, f.falhas)
    }

    @Test fun pararETempo() {
        assertEquals("parado", motor(parar = { pedidos.size >= 2 }) { Resposta.Pronta }.rodar(aulas(9)).motivo)
        assertEquals("tempo", motor(limite = 60_000) { Resposta.Preparando(0) }.rodar(aulas(2)).motivo)
    }

    @Test fun comecaComTresMinutosAFrente() {
        assertTrue(Terabox.comecaSozinha(240, 0)); assertFalse(Terabox.comecaSozinha(120, 0))
        assertFalse(Terabox.comecaSozinha(240, 200)); assertTrue(Terabox.comecaSozinha(400, 200))
    }
}
