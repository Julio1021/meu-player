package com.meuapp.player

import java.nio.ByteBuffer

/**
 * Encurta as pausas de um som em PCM de 16 bits (sem nada do Android: testado em CorteSilencioTest).
 *
 * O som é lido em janelas de 10 ms. O que é "silêncio" depende da própria aula: o limite acompanha o volume da voz e o
 * ruído de fundo, então aula gravada baixo não perde fala e aula com chiado também tem as pausas encurtadas. De cada
 * pausa ficam [manterMs]: um pedaço depois da última palavra e outro antes da próxima, com a emenda suavizada.
 */
class CorteSilencio(private val taxa: Int, private val canais: Int) {
    /** Quanto fica de cada pausa (pode mudar tocando). */
    @Volatile var manterMs = 350

    private val quadros = (taxa / 100).coerceAtLeast(1)
    private val n = quadros * canais
    private var janela = ShortArray(n)
    private var cheia = 0

    // ---- o que é voz e o que é silêncio nesta aula (volume médio da janela)
    private var voz = 0.0
    private var piso = 30.0
    internal val limite: Double get() {
        // o teto da voz existe por causa das vinhetas altas: depois delas, um professor que fala baixo não pode sumir
        val l = maxOf(minOf(voz * 0.08, 300.0), piso * 1.8, 40.0)
        return if (voz > 0) minOf(l, maxOf(voz * 0.2, 40.0)) else minOf(l, 150.0)
    }

    private fun temVoz(j: ShortArray): Boolean {
        // uma amostra a cada três basta para o volume (e alterna os dois lados no estéreo): bem mais leve
        var soma = 0L; var i = 0; val f = j.size
        while (i < f) { val s = j[i].toInt(); soma += s * s; i += 3 }
        val v = Math.sqrt(soma.toDouble() / ((f + 2) / 3))
        val alto = v > limite
        if (alto) voz += (v - voz) * (if (voz == 0.0) 0.5 else if (v > voz) 0.05 else 0.01)
        // baixo demais para a voz de antes, mas bem acima do ruído: pode ser um professor que fala baixo — reaprende
        else if (v > piso * 2.5) voz *= 0.996
        piso = (if (v < piso) piso + (v - piso) * 0.5 else piso * 1.002).coerceIn(5.0, 3000.0)
        return alto
    }

    // ---- a pausa em andamento
    private var falando = true
    private var quietas = 0                                  // janelas da pausa já entregues
    private var altas = 0
    private val espera = ArrayDeque<ShortArray>()            // o fim da pausa (vai antes da próxima palavra)
    private val livres = ArrayDeque<ShortArray>()
    private var emenda: ShortArray? = null                   // o que vinha logo depois do último som entregue

    // ---- onde cada corte ficou no som entregue
    private class Corte(val pos: Long, var total: Long)
    private val cortes = ArrayDeque<Corte>()
    private var entregues = 0L
    private var pulados = 0L
    private var confirmados = 0L

    /** Tamanho de saída que basta para [bytes] de entrada. */
    fun capacidade(bytes: Int) = bytes + (espera.size + 3) * n * 2

    fun processar(ent: ByteBuffer, sai: ByteBuffer) {
        // em blocos, não amostra por amostra: o corte de uma pausa longa precisa ser mais rápido que o som
        val e = ent.asShortBuffer()
        while (e.hasRemaining()) {
            val k = minOf(n - cheia, e.remaining())
            e.get(janela, cheia, k); cheia += k
            if (cheia == n) { cheia = 0; receber(sai) }
        }
        ent.position(ent.limit())
    }

    private fun receber(sai: ByteBuffer) {
        val alto = temVoz(janela)
        if (falando) {
            if (alto) { entregar(janela, sai); return }
            falando = false; quietas = 0; altas = 0
        }
        val depois = (manterMs * 6 / 10 / 10).coerceAtLeast(3); val antes = (manterMs * 4 / 10 / 10).coerceAtLeast(3)
        if (espera.isEmpty() && emenda == null && quietas < depois) {
            entregar(janela, sai)
            if (alto) falando = true else quietas++
            return
        }
        altas = if (alto) altas + 1 else 0
        espera.addLast(janela); janela = livres.removeLastOrNull() ?: ShortArray(n)
        // dois pedaços seguidos: um estalo ou clique de mouse não conta como voz
        if (altas >= 2) { soltar(sai); falando = true; return }
        while (espera.size > antes + altas) {
            val fora = espera.removeFirst()
            pulados += quadros
            cortes.lastOrNull()?.takeIf { it.pos == entregues }?.let { it.total = pulados } ?: cortes.addLast(Corte(entregues, pulados))
            if (emenda == null) emenda = fora else livres.addLast(fora)
        }
    }

    /** Entrega o fim da pausa; se houve corte, o começo dele se mistura com o que vinha antes (sem estalo). */
    private fun soltar(sai: ByteBuffer) {
        emenda?.let { e ->
            espera.firstOrNull()?.let { j ->
                for (q in 0 until quadros) {
                    val t = (q + 1f) / (quadros + 1)
                    for (c in 0 until canais) { val i = q * canais + c; j[i] = (j[i] * t + e[i] * (1 - t)).toInt().toShort() }
                }
            }
            livres.addLast(e); emenda = null
        }
        while (espera.isNotEmpty()) { val j = espera.removeFirst(); entregar(j, sai); livres.addLast(j) }
    }

    private fun entregar(j: ShortArray, sai: ByteBuffer) { por(j, n, sai); entregues += quadros }

    private fun por(j: ShortArray, k: Int, sai: ByteBuffer) { sai.asShortBuffer().put(j, 0, k); sai.position(sai.position() + k * 2) }

    /** Fim do som: entrega o que estava guardado. */
    fun terminar(sai: ByteBuffer) {
        soltar(sai)
        por(janela, cheia, sai)
        entregues += cheia / canais; cheia = 0
        falando = true
    }

    /** Recomeça (pulou de ponto na aula). O que aprendeu da voz continua valendo. */
    fun recomecar() {
        cheia = 0; falando = true; quietas = 0; altas = 0
        while (espera.isNotEmpty()) livres.addLast(espera.removeFirst())
        emenda = null
        cortes.clear(); entregues = 0; pulados = 0; confirmados = 0
    }

    /** Quanto foi pulado até o quadro [tocado] do som entregue: só os cortes que o ouvido já alcançou. */
    fun puladosAte(tocado: Long): Long {
        while (cortes.isNotEmpty() && cortes.first().pos <= tocado) {
            confirmados = cortes.first().total
            if (cortes.size == 1) break   // o último ainda pode crescer (pausa em andamento)
            cortes.removeFirst()
        }
        return confirmados
    }
}
