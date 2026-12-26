package com.meuapp.player

import com.meuapp.player.VkLista.Video
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import kotlin.random.Random

/**
 * Ordenar uma lista do VK sem perder vídeo, com um VK de mentira que engole vídeos, demora a mostrar,
 * cai no meio e até "mata" o app. Regra que nunca pode falhar: todo vídeo que estava na lista ou
 * continua nela ou está anotado para voltar.
 */
class VkListaTest {
    private class AppMorreu : Error()

    private class VkFalso(inicial: List<Video>) : VkLista.Acesso {
        val lista = inicial.toMutableList()
        val anotados = LinkedHashSet<String>()
        var operacoes = 0; var tirados = 0; var postos = 0
        /** O VK responde que pôs, mas não pôs. Recebe o vídeo e quantas vezes ele já foi posto. */
        var engole: (Video, Int) -> Boolean = { _, _ -> false }
        var cai: (Int) -> Boolean = { false }          // sem internet na operação N
        var morreEm = -1                               // o app é fechado na operação N
        var atraso = 0                                 // leituras que ainda mostram a lista antiga
        var foto: List<Video>? = null
        var contador: () -> Int = { lista.size }
        var noFim = false                              // põe no fim em vez de no topo
        private val vezes = HashMap<String, Int>()

        private fun op() {
            val n = operacoes++
            if (n == morreEm) throw AppMorreu()
            if (cai(n)) throw IOException("sem internet")
        }
        override fun ler(): List<Video> { op(); if (atraso > 0 && foto != null) { atraso--; return foto!! }; return lista.toList() }
        override fun tamanho() = contador()
        override fun tirar(v: Video) {
            op()
            assertTrue("tirou ${v.titulo} sem anotar antes", v.chave in anotados)
            lista.removeAll { it.chave == v.chave }; tirados++
        }
        override fun por(v: Video, tentativa: Int) {
            op()
            val n = vezes.merge(v.chave, 1, Int::plus)!!
            postos++
            if (engole(v, n) || lista.any { it.chave == v.chave }) return
            if (noFim) lista.add(v) else lista.add(0, v)
        }
        override fun estaNaLista(v: Video): Boolean? = try { op(); lista.any { it.chave == v.chave } } catch (e: IOException) { null }
        override fun anotar(v: Video) { anotados += v.chave }
        override fun desanotar(vs: Collection<Video>) { anotados -= vs.map { it.chave }.toSet() }
        override fun esperar(ms: Long) = Unit
    }

    private fun v(n: Int) = Video("1_$n", "%03d - Aula".format(n))
    private val certa = (1..136).map(::v)
    /** Como a "DA - Thamiris" estava: os enviados depois em cima, e o resto em ordem. */
    private val baguncada = listOf(v(80), v(10)) + certa.filter { it != v(80) && it != v(10) && it != v(2) } + v(2)

    private fun arrumar(vk: VkFalso, incluir: List<Video> = emptyList(), crescente: Boolean = true, parar: () -> Boolean = { false }) =
        VkLista.arrumar(vk, incluir, parar = parar) { VkLista.porNome(it, crescente) }

    private fun ninguemSePerdeu(vk: VkFalso, inicial: List<Video>, caso: String) {
        val tem = vk.lista.map { it.chave }.toSet()
        inicial.forEach { assertTrue("$caso: ${it.titulo} sumiu sem estar anotado", it.chave in tem || it.chave in vk.anotados) }
        assertEquals("$caso: repetido", tem.size, vk.lista.size)
    }

    @Test
    fun semProblemaMexeNoMinimoEConfere() {
        val vk = VkFalso(baguncada)
        val r = arrumar(vk)
        assertEquals(certa, vk.lista)
        assertTrue(r.conferiu)
        // do 001 ao 079; o 080 já está em sequência com o 081 e nem sai da lista
        assertEquals(79, r.refeitos); assertEquals(79, vk.tirados); assertEquals(79, vk.postos)
        assertTrue(r.repostos.isEmpty() && r.fora.isEmpty() && vk.anotados.isEmpty())
    }

    @Test
    fun jaEmOrdemNaoMexe() {
        val vk = VkFalso(certa)
        assertTrue(arrumar(vk).jaEstava)
        assertEquals(0, vk.tirados + vk.postos)
    }

    @Test
    fun oQueAconteceuComO002EO012() {
        // o VK respondeu "ok" e não pôs o 002 e o 012: antes, a lista ficava com 134
        val vk = VkFalso(baguncada).apply { engole = { x, n -> n == 1 && (x == v(2) || x == v(12)) } }
        val r = arrumar(vk)
        assertEquals(certa, vk.lista)
        assertTrue(r.conferiu)
        assertEquals(setOf(v(2), v(12)), r.repostos.toSet())
        assertTrue(vk.anotados.isEmpty())
        assertTrue(VkLista.texto("DA", r).let { "136 vídeos" in it && "002 - Aula" in it && "pus de volta" in it })
    }

    @Test
    fun recuperaOsDoisQueSairam() {
        val vk = VkFalso(certa.filter { it != v(2) && it != v(12) })
        assertEquals(listOf(2, 12), NumeroVideo.faltando(vk.lista.map { it.titulo }))
        val r = arrumar(vk, incluir = listOf(v(12), v(2)))
        assertEquals(certa, vk.lista)
        assertTrue(r.conferiu)
        assertEquals(12, r.refeitos)   // só do 001 ao 012; os outros 124 nem saem da lista
    }

    @Test
    fun vkQueEngoleMuitoNuncaPerdeNinguem() {
        for (semente in 1..300) {
            val sorte = Random(semente)
            val inicial = (1..30).map(::v).shuffled(sorte)
            val vk = VkFalso(inicial).apply { engole = { _, _ -> sorte.nextInt(100) < 30 } }
            val r = arrumar(vk)
            ninguemSePerdeu(vk, inicial, "semente $semente")
            if (r.fora.isEmpty()) assertEquals("semente $semente", 30, vk.lista.size)
            assertEquals(r.fora.map { it.chave }.toSet(), vk.anotados)
        }
    }

    @Test
    fun videoQueNuncaVoltaFicaAnotadoEApareceNoAviso() {
        val vk = VkFalso(baguncada).apply { engole = { x, _ -> x == v(12) } }
        val r = arrumar(vk)
        assertEquals(certa - v(12), vk.lista)
        assertEquals(listOf(v(12)), r.fora)
        assertFalse(r.conferiu)
        assertEquals(setOf(v(12).chave), vk.anotados.toSet())
        assertTrue("012 - Aula" in VkLista.texto("DA", r))
    }

    @Test
    fun internetCaiEmQualquerPonto() {
        val inicial = (1..12).map(::v).shuffled(Random(7))
        val total = VkFalso(inicial).also { arrumar(it) }.operacoes
        for (n in 1..total) {
            // cai e não volta
            VkFalso(inicial).apply { cai = { it >= n } }.let { vk -> arrumar(vk); ninguemSePerdeu(vk, inicial, "caiu em $n") }
            // cai por um momento e volta: todos na lista no fim
            VkFalso(inicial).apply { cai = { it in n until n + 3 } }.let { vk ->
                arrumar(vk)
                assertEquals("caiu e voltou em $n", inicial.toSet(), vk.lista.toSet())
            }
        }
    }

    @Test
    fun appFechadoEmQualquerPonto() {
        val inicial = (1..12).map(::v).shuffled(Random(3))
        val total = VkFalso(inicial).also { arrumar(it) }.operacoes
        for (n in 0 until total) {
            val vk = VkFalso(inicial).apply { morreEm = n }
            assertThrows(AppMorreu::class.java) { arrumar(vk) }
            ninguemSePerdeu(vk, inicial, "fechou em $n")
        }
    }

    @Test
    fun pararNoMeioDeixaTodosNaLista() {
        // 79 na primeira rodada + 50 (001 ao 050) na que corrige o 050 engolido
        for (quando in 0..140 step 7) {
            var n = 0
            val vk = VkFalso(baguncada).apply { engole = { x, k -> k == 1 && x == v(50) } }
            val r = arrumar(vk, parar = { n++ >= quando })
            assertEquals("parou em $quando", certa.toSet(), vk.lista.toSet())
            assertEquals("parou em $quando", quando < 79 + 50, r.parado)
        }
    }

    @Test
    fun vkDemoraAMostrar() {
        val vk = VkFalso(baguncada)
        vk.foto = certa.drop(3); vk.atraso = 0
        var lidas = 0
        val lento = object : VkLista.Acesso by vk { override fun ler(): List<Video> { if (++lidas == 2) vk.atraso = 2; return vk.ler() } }
        val r = VkLista.arrumar(lento) { VkLista.porNome(it, true) }
        assertTrue(r.conferiu)
        assertEquals(79, r.refeitos)          // não mexeu de novo só porque o VK demorou
        assertTrue(r.repostos.isEmpty())
    }

    @Test
    fun leituraPelaMetadeNaoMexeEmNada() {
        val vk = VkFalso(baguncada).apply { contador = { 200 } }
        assertThrows(VkLista.LeituraIncompleta::class.java) { arrumar(vk) }
        assertEquals(baguncada, vk.lista)
    }

    @Test
    fun ordemQueOVkNaoRespeitaNaoViraRepeticaoSemFim() {
        val vk = VkFalso(baguncada).apply { noFim = true }
        val r = arrumar(vk)
        assertFalse(r.conferiu)
        assertEquals(certa.toSet(), vk.lista.toSet())
        assertTrue("mexeu demais: ${vk.tirados}", vk.tirados <= 5 * 136)
    }

    @Test
    fun decrescenteComNomesIguais() {
        val inicial = listOf(Video("1_1", "001 - A"), Video("1_2", "002 - B"), Video("1_3", "002 - B"), Video("1_4", "003 - C"))
        val vk = VkFalso(inicial)
        assertTrue(arrumar(vk, crescente = false).conferiu)
        assertEquals(listOf("003 - C", "002 - B", "002 - B", "001 - A"), vk.lista.map { it.titulo })
        assertTrue(arrumar(vk, crescente = false).jaEstava)
        assertTrue(NumeroVideo.decrescente(vk.lista.map { it.titulo }))
    }

    @Test
    fun consertoPoeONovoNoLugarDoAntigoMesmoComPerda() {
        val novo = Video("1_999", "050 - Aula")
        val vk = VkFalso(listOf(novo) + certa).apply { engole = { x, n -> n == 1 && x == v(20) } }
        val r = VkLista.arrumar(vk) { l ->
            val por = l.associateBy { it.chave }
            VkConserto.ordemDesejada(l.map { it.chave }, novo.chave, v(50).chave)?.mapNotNull { por[it] } ?: l
        }
        assertEquals(certa.toSet() + novo, vk.lista.toSet())
        assertEquals(vk.lista.indexOf(v(50)) - 1, vk.lista.indexOf(novo))
        assertTrue(r.fora.isEmpty())
    }
}
