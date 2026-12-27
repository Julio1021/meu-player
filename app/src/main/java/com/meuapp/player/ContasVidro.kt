package com.meuapp.player

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * As contas do vidro com profundidade (tema Vidro Profundo), sem nada do Android.
 *
 * São as mesmas do vidro do app Carteira, que lá rodam na placa de vídeo a cada quadro. Aqui cada peça é
 * calculada ponto a ponto UMA vez e guardada como imagem em fatias (cantos fixos e miolo que estica, ver
 * [Fatias]); a tela só copia as fatias. Fica igual em qualquer Android e custa quase nada ao rolar.
 *
 * As peças:
 *  - PLACA (cartões): lâmina com grossura. A borda de baixo aparece verde, como a de um vidro de verdade,
 *    a de cima pega a luz e a sombra faz a lâmina flutuar;
 *  - POÇO (quadros de número, campos, trilhos): rebaixo cavado na placa;
 *  - GEMA (botão principal, o que está ligado): peça cheia que sobe da placa;
 *  - BOTÃO (redondos e pílulas secundárias): lâmina pequena de vidro;
 *  - ANEL: trilho cavado e gel colorido dos círculos de progresso.
 *
 * Cada peça sai em duas camadas: [Forno.porBaixo] (o que aparece por fora da face: sombra, luz que cai e
 * grossura) e [Forno.face]. Separadas, a peça afunda no toque sem calcular nada de novo: a face desce por
 * cima da camada de baixo, que fica parada. Na placa, a camada de cima traz só os brilhos da beirada, para
 * serem somados; a face mesmo é pintada na hora, porque a luz dela depende do lugar na tela.
 *
 * O tema claro ([Receita.claro]) tem contas próprias, mais adiante: ali o vidro é branco, e o que lhe dá forma são as
 * sombras e o verde da beirada. As camadas dele cobrem o que está embaixo, em vez de somar luz.
 *
 * Medidas em dp; [Forno.dens] = pontos por dp. As cores saem já multiplicadas pelo alfa, na ordem de bytes
 * do Bitmap do Android (vermelho, verde, azul, alfa).
 */
internal object ContasVidro {

    enum class Tipo { PLACA, POCO, GEMA, BOTAO }

    /**
     * Uma peça: cantos, grossura (quanto a borda de baixo aparece) e largura do chanfro, em dp.
     * [cor] = a cor da peça (gema) ou a tinta do vidro (o alfa diz quanto pinta); [forca] = força da luz.
     */
    data class Receita(
        val tipo: Tipo, val raio: Float, val esp: Float = 0f, val bisel: Float = 7f,
        val cor: Int = 0, val forca: Float = 1f, val claro: Boolean = false,
        /** Rebaixo com uma imagem dentro: fica só a sombra da beirada, sem escurecer o meio dela. */
        val semChao: Boolean = false
    ) {
        /** O gel de um trilho: peça cheia sem grossura. A largura dele muda com o progresso, e a imagem serve para todas. */
        val gel get() = tipo == Tipo.GEMA && esp <= 0f
        /** A luz muda ao longo da largura desta peça (mais forte a 62%): a imagem vale para larguras parecidas. */
        val temSaida get() = tipo == Tipo.PLACA || tipo == Tipo.BOTAO || (claro && tipo == Tipo.GEMA && !gel)
    }

    /**
     * Imagem em fatias. A face da peça começa em ([foraE], [foraC]); o que está fora dela é sombra, luz e
     * grossura. Os cantos ([cantoX], [cantoY], medidos para dentro da face) são copiados no tamanho certo e o
     * miolo ([meioX], [meioY] pontos) estica. Miolo 0 = a imagem já está no tamanho exato naquela direção.
     */
    class Fatias(
        val w: Int, val h: Int, val px: IntArray,
        val foraE: Int, val foraC: Int, val foraD: Int, val foraB: Int,
        val cantoX: Int, val cantoY: Int, val meioX: Int, val meioY: Int
    ) {
        /** Só as medidas: com a imagem já pronta, os pontos não precisam continuar na memória. */
        fun semPontos() = Fatias(w, h, NENHUM, foraE, foraC, foraD, foraB, cantoX, cantoY, meioX, meioY)
        private companion object { val NENHUM = IntArray(0) }
    }

    /**
     * Largura (ou altura) para guardar uma imagem que estica: peças de tamanhos parecidos usam a mesma.
     * [total] = o tamanho de verdade, [canto] e [meio] = as partes da imagem, [passo] = de quanto em quanto.
     */
    fun tamanhoBase(total: Int, canto: Int, meio: Int, passo: Int): Int {
        val minimo = 2 * canto + meio + 1
        if (meio <= 0 || total < minimo) return total       // não estica: é o tamanho exato
        return if (passo <= 0) minimo else max(minimo, (total + passo / 2) / passo * passo)
    }

    /** De 0 a 1 entre [a] e [b], com começo e fim macios (aceita [a] maior que [b]). */
    internal fun suave(a: Float, b: Float, x: Float): Float {
        val t = lim((x - a) / (b - a), 0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /** Distância até um retângulo arredondado de meias-medidas [bx], [by] (negativa por dentro). */
    internal fun distancia(x: Float, y: Float, bx: Float, by: Float, r: Float): Float {
        val qx = abs(x) - bx + r; val qy = abs(y) - by + r
        if (qx <= 0f || qy <= 0f) return max(qx, qy) - r
        return sqrt(qx * qx + qy * qy) - r
    }

    /** Por onde a luz sai mais forte na borda de baixo: perto de 62% da largura. [u] vai de 0 a 1. */
    internal fun saida(u: Float) = 0.35f + 0.65f * exp(-quad((u - 0.62f) / 0.34f))

    private fun lim(v: Float, a: Float, b: Float) = if (v < a) a else if (v > b) b else v
    private fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t
    private fun quad(x: Float) = x * x
    /** Curva em sino: 1 em zero, some depois de 2. */
    private fun sino(x: Float) = exp(-x * x)
    private fun maior(a: Float, b: Float, c: Float) = max(a, max(b, c))
    private fun potencia(base: Float, e: Int): Float {
        var r = 1f; var x = base; var n = e
        while (n > 0) { if (n and 1 == 1) r *= x; x *= x; n = n shr 1 }
        return r
    }

    /** Grão finíssimo (meio nível de cor): tira as faixas dos degradês escuros. */
    private fun grao(x: Int, y: Int): Float {
        val a = 0.06711056f * x + 0.00583715f * y
        val b = 52.9829189f * (a - floor(a))
        return (b - floor(b) - 0.5f) / 255f
    }

    private fun nivel(v: Float) = (lim(v, 0f, 1f) * 255f + 0.5f).toInt()

    // ------------------------------------------------------------------ a luz (de cima, um pouco da esquerda)

    private const val LX = -0.42f
    private const val LY = -0.80f
    private const val LZ = 0.62f
    private val LXY = sqrt(LX * LX + LY * LY)
    private val PARA_X = LX / LXY
    private val PARA_Y = LY / LXY

    /** Meio do caminho entre uma luz e o olho (que olha de frente). */
    private fun metade(x: Float, y: Float, z: Float): FloatArray {
        val nl = sqrt(x * x + y * y + z * z)
        val hx = x / nl; val hy = y / nl; val hz = z / nl + 1f
        val n = sqrt(hx * hx + hy * hy + hz * hz)
        return floatArrayOf(hx / n, hy / n, hz / n)
    }
    private val BRILHO = metade(LX, LY, LZ)          // o chanfro do lado da luz
    private val REFLEXO = metade(-LX, -LY, LZ)       // e o do lado oposto

    // luz do gel dos anéis (a mesma ideia, um pouco mais de frente)
    private val GL = floatArrayOf(-0.30f, -0.78f, 0.72f).let { v -> val n = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]); floatArrayOf(v[0] / n, v[1] / n, v[2] / n) }
    private val GEL_BRILHO = metade(-0.30f, -0.78f, 0.72f)

    /**
     * Calcula as imagens de uma peça cuja face mede [wPx]×[hPx] pontos na tela. Um forno por imagem (guarda as
     * contas da vez, para não criar objetos a cada ponto).
     */
    class Forno(private val rc: Receita, private val wPx: Int, private val hPx: Int, private val dens: Float) {

        private val px = 1f / dens
        // a cor da peça
        private val tr = (rc.cor shr 16 and 255) / 255f
        private val tg = (rc.cor shr 8 and 255) / 255f
        private val tb = (rc.cor and 255) / 255f
        private val ta = (rc.cor ushr 24) / 255f
        private val cMax = maior(tr, tg, tb)
        private val cMin = min(tr, min(tg, tb))
        /** Peça tingida de cor viva: a borda e a luz que cai saem na própria cor, e não no verde do vidro. */
        private val viva = suave(0.10f, 0.36f, cMax - cMin) * min(ta * 1.7f, 1f)

        // a cor do ponto da vez (multiplicada pelo alfa) e a direção para fora na borda mais próxima
        private var r = 0f; private var g = 0f; private var b = 0f; private var a = 0f
        private var nx = 0f; private var ny = 0f

        // a face "virtual" da imagem: só os cantos e o miolo que estica
        private var bx = 0f; private var by = 0f; private var raio = 0f

        private fun pontos(dp: Float) = (dp * dens).roundToInt()

        private fun normal(x: Float, y: Float) {
            val qx = abs(x) - bx + raio; val qy = abs(y) - by + raio
            val sx = if (x < 0f) -1f else 1f; val sy = if (y < 0f) -1f else 1f
            if (qx > 0f && qy > 0f) {
                val n = sqrt(qx * qx + qy * qy) + 1e-6f
                nx = sx * qx / n; ny = sy * qy / n
            } else if (qx > qy) { nx = sx; ny = 0f } else { nx = 0f; ny = sy }
        }

        /**
         * Luz que entra pela beirada e se perde dentro do vidro, a [d] dp dela. Acaba de vez antes dos 33 dp: o miolo
         * das placas não é guardado (ver [cantoFace]), e um resto de luz ali apareceria como uma emenda.
         */
        private fun some(d: Float, alcance: Float) = if (d >= 33f) 0f else exp(-d / alcance) * suave(33f, 12f, d)

        /** Guarda a cor da vez, com o grão. O alfa nunca fica menor que a cor (senão a cor não é válida). */
        private fun guardar(ix: Int, iy: Int): Int {
            val k = grao(ix, iy)
            val ir = nivel(r + k); val ig = nivel(g + k); val ib = nivel(b + k)
            val ia = max(nivel(a + k * 0.7f), max(ir, max(ig, ib)))
            return (ia shl 24) or (ib shl 16) or (ig shl 8) or ir
        }

        /**
         * Percorre a imagem. Para cada ponto entrega a posição em dp a partir do centro da face virtual, a
         * posição de verdade de 0 a 1 ([u] na largura, [v] na altura) e os índices. [c] = canto em pontos;
         * [meioX] e [meioY] = pontos do miolo que estica (0 = sempre do tamanho exato naquela direção).
         */
        private inline fun varrer(foraE: Float, foraC: Float, foraD: Float, foraB: Float, c: Int, meioX: Int, meioY: Int,
                                  conta: (x: Float, y: Float, u: Float, v: Float, ix: Int, iy: Int) -> Int): Fatias {
            val esticaX = meioX > 0 && wPx > 2 * c + meioX
            val esticaY = meioY > 0 && hPx > 2 * c + meioY
            val fw = if (esticaX) 2 * c + meioX else wPx
            val fh = if (esticaY) 2 * c + meioY else hPx
            val e = pontos(foraE); val s = pontos(foraC); val d = pontos(foraD); val i = pontos(foraB)
            val w = e + fw + d; val h = s + fh + i
            val f = Fatias(w, h, IntArray(w * h), e, s, d, i,
                if (esticaX) c else fw / 2, if (esticaY) c else fh / 2, if (esticaX) meioX else 0, if (esticaY) meioY else 0)
            bx = fw / dens / 2f; by = fh / dens / 2f; raio = min(rc.raio, min(bx, by))
            val us = FloatArray(w) { real(it - e + 0.5f, wPx, fw, c, esticaX) }
            for (iy in 0 until h) {
                val yp = iy - s + 0.5f
                val v = real(yp, hPx, fh, c, esticaY)
                val y = yp / dens - by
                val linha = iy * w
                for (ix in 0 until w) f.px[linha + ix] = conta((ix - e + 0.5f) / dens - bx, y, us[ix], v, ix, iy)
            }
            return f
        }

        /** Posição de verdade (0 a 1) de um ponto da imagem: o miolo dela representa o miolo inteiro da peça. */
        private fun real(p: Float, total: Int, virtual: Int, canto: Int, estica: Boolean): Float = when {
            !estica || p < canto -> p / total
            p > virtual - canto -> 1f - (virtual - p) / total
            else -> { val a = canto.toFloat() / total; a + (1f - 2f * a) * (p - canto) / (virtual - 2 * canto) }
        }

        // ---------------------------------------------------------------- o que fica por fora da face

        /** Sombra, luz que atravessou o vidro e caiu embaixo, e a grossura. [dist] = distância até a face. */
        private fun porFora(x: Float, y: Float, dist: Float, u: Float, pequeno: Boolean) {
            val s = saida(u)
            // a grossura: a mesma forma, um pouco mais para baixo
            val dT = distancia(x, y - rc.esp, bx, by, raio)
            val longe = if (pequeno) suave(14f, -14f, distancia(x, y - rc.esp - 5f, bx - 2f, by - 2f, raio))
                else suave(30f, -14f, distancia(x, y - rc.esp - 15f, bx - 5f, by - 4f, raio))
            val perto = suave(6f, -2f, distancia(x, y - rc.esp - 2.5f, bx - 0.5f, by - 0.5f, raio))
            normal(x, y - rc.esp)
            val queda = exp(-max(dT, 0f) / 7f) * suave(-0.2f, 1f, ny) * s * rc.forca * 0.16f * (if (pequeno) suave(23f, 10f, dT) else 1f)
            r = mix(0.30f, tr / max(cMax, 1e-3f), viva) * queda
            g = mix(0.86f, tg / max(cMax, 1e-3f), viva) * queda
            b = mix(0.46f, tb / max(cMax, 1e-3f), viva) * queda
            a = lim(0.50f * longe * sqrt(longe) + 0.34f * perto, 0f, 0.9f)
            val tras = lim(0.5f - dT / px, 0f, 1f)
            if (tras <= 0f) return
            // a parede de vidro: verde, mais clara onde a luz sai e junto da face
            val tw = lim(dist / max(dist - dT, 1e-3f), 0f, 1f)
            val t7 = exp(0.7f * ln(max(tw, 1e-4f)))
            val luz = (0.52f + 1.08f * s) * rc.forca
            val quina = 0.35f * s * exp(-quad(dist / (0.9f * px)))
            val k = mix(0.86f, 0.38f, t7) * (0.55f + 0.65f * s) / max(cMax, 1e-3f)
            r = mix(r, mix(mix(0.30f, 0.09f, t7) * luz + 0.75f * quina, tr * k, viva), tras)
            g = mix(g, mix(mix(0.62f, 0.31f, t7) * luz + 1.00f * quina, tg * k, viva), tras)
            b = mix(b, mix(mix(0.36f, 0.19f, t7) * luz + 0.55f * quina, tb * k, viva), tras)
            a = mix(a, 1f, tras)
        }

        /** A camada de baixo: o que aparece por fora da face (a face cobre o resto). Poço não tem. */
        fun porBaixo(): Fatias? = when (rc.tipo) {
            Tipo.PLACA -> placaPorBaixo()
            Tipo.GEMA -> if (!rc.claro) gemaPorBaixo() else if (rc.gel) gelClaroPorBaixo() else gemaClaraPorBaixo()
            Tipo.BOTAO -> botaoPorBaixo()
            Tipo.POCO -> null
        }

        /** A camada de cima. Na placa, só os brilhos da beirada (para somar à face pintada na hora). */
        fun face(): Fatias = when (rc.tipo) {
            Tipo.PLACA -> placaPorCima()
            Tipo.GEMA -> if (rc.claro && !rc.gel) gemaClara() else gema()
            Tipo.BOTAO -> botao()
            Tipo.POCO -> if (rc.claro) pocoClaro() else poco()
        }

        private fun placaPorBaixo(): Fatias = varrer(26f, 9f, 26f, rc.esp + 46f, cantoBaixo(rc, dens), MEIO_PLACA, 2) { x, y, u, _, ix, iy ->
            val dist = distancia(x, y, bx, by, raio)
            if (dist <= -2.5f * px) 0 else { if (rc.claro) porForaClaro(x, y, dist, u, false) else porFora(x, y, dist, u, false); guardar(ix, iy) }
        }

        // ---------------------------------------------------------------- os brilhos da beirada

        /** Soma à cor da vez a luz espalhada, o brilho do chanfro, a quina e o fio de luz do alto. [e] = distância da borda, por dentro. */
        private fun beirada(px0: Float, py0: Float, e: Float, u: Float, s: Float) {
            val x = 1f - lim(e / rc.bisel, 0f, 1f)
            val nz = sqrt(max(1f - x * x, 0f))
            val paraLuz = nx * PARA_X + ny * PARA_Y
            val claro = max(paraLuz, 0f); val oposto = max(-paraLuz, 0f)
            val b1 = if (x > 0f) potencia(max(nx * x * BRILHO[0] + ny * x * BRILHO[1] + nz * BRILHO[2], 0f), 90) * x * 0.55f * rc.forca else 0f
            val b2 = if (x > 0f) potencia(max(nx * x * REFLEXO[0] + ny * x * REFLEXO[1] + nz * REFLEXO[2], 0f), 70) * x * 0.18f * rc.forca else 0f
            val fio = exp(-quad((e - 0.55f * px) / (0.85f * px)))
            val topo = max(-ny, 0f) * (0.55f + 0.45f * exp(-quad((u - 0.30f) / 0.36f)))
            // a luz espalhada dos dois lados se encontra sem marca, e nos cantos acompanha também a curva: vale
            // sempre a maior das duas contas (trocar de uma para a outra deixaria um degrau na divisa)
            val canto = abs(px0) > bx - raio && abs(py0) > by - raio
            val espalha = LUZ_ESPALHADA * max(max(-PARA_Y * some(py0 + by, 13f), -PARA_X * some(px0 + bx, 13f)),
                if (canto) some(e, 13f) * claro else 0f)
            val verde = 0.060f * s * max(max(-PARA_Y * some(by - py0, 10f), -PARA_X * some(bx - px0, 10f)),
                if (canto) some(e, 10f) * oposto else 0f)
            val quina = quad(x * x) * (0.05f + 0.20f * claro)
            val linha = fio * (0.10f + 0.34f * topo)
            r += 0.80f * espalha + 0.35f * verde + b1 + 0.62f * b2 + 0.85f * quina + linha
            g += 0.95f * espalha + 0.95f * verde + b1 + 1.00f * b2 + 0.95f * quina + linha
            b += 0.85f * espalha + 0.50f * verde + 0.97f * b1 + 0.60f * b2 + 0.90f * quina + linha
        }

        private fun placaPorCima(): Fatias = varrer(0f, 0f, 0f, 0f, cantoFace(rc, dens), MEIO_PLACA, 2) { x, y, u, _, ix, iy ->
            val dist = distancia(x, y, bx, by, raio)
            val dentro = lim(0.5f - dist / px, 0f, 1f)
            if (dentro <= 0f || dist < -46f) 0 else {
                normal(x, y)
                r = 0f; g = 0f; b = 0f; a = 0f
                if (rc.claro) { beiradaClara(max(-dist, 0f), u, saida(u), false); a *= dentro }
                else beirada(x, y, max(-dist, 0f), u, saida(u))
                r *= dentro; g *= dentro; b *= dentro
                guardar(ix, iy)
            }
        }

        // ---------------------------------------------------------------- poço

        /** Rebaixo no vidro: a sombra da beirada de cima cai dentro e a quina de baixo pega um fio de luz. */
        private fun poco(): Fatias = varrer(0f, 0f, 0f, 0f, cantoFace(rc, dens), MEIO, if (hPx > ALTO_POCO * dens) MEIO_POCO else 0) { x, y, _, v, ix, iy ->
            val dist = distancia(x, y, bx, by, raio)
            val dentro = lim(0.5f - dist / px, 0f, 1f)
            if (dentro <= 0f) 0 else {
                val e = max(-dist, 0f)
                normal(x, y)
                val cima = max(-ny, 0f); val baixo = max(ny, 0f); val lados = abs(nx)
                val funda = 0.42f * exp(-e / 5f) * (cima + 0.35f * lados) + 0.22f * exp(-e / 1.6f) * (cima + 0.5f * lados)
                val esc = lim((if (rc.semChao) 0f else mix(0.30f, 0.20f, lim(v, 0f, 1f))) + funda, 0f, 0.85f)
                val labio = exp(-quad((e - 0.6f * px) / (0.9f * px))) * (0.20f * baixo + 0.05f * lados)
                r = (tr * ta * (1f - esc) + 0.92f * labio) * dentro
                g = (tg * ta * (1f - esc) + labio) * dentro
                b = (tb * ta * (1f - esc) + 0.90f * labio) * dentro
                a = (esc + ta * (1f - esc)) * dentro
                guardar(ix, iy)
            }
        }

        // ---------------------------------------------------------------- gema

        /** Embaixo de uma peça cheia: a sombra curta, a luz da própria cor em volta e a grossura mais escura. */
        private fun gemaPorBaixo(): Fatias {
            val solta = rc.esp > 0f        // sem grossura (o gel de um trilho) quase nada sobra para fora
            val neutro = 1f - (cMax - cMin)
            val fHalo = mix(0.34f, 0.08f, neutro * neutro) * rc.forca * (if (solta) 1f else 0.8f)
            val fSombra = if (solta) 0.46f else 0.28f
            val lado = if (solta) 20f else 9f
            return varrer(lado, if (solta) 10f else 6f, lado, if (solta) 28f + rc.esp else 14f, cantoBaixo(rc, dens), MEIO, 0) { x, y, _, _, ix, iy ->
                val dist = distancia(x, y, bx, by, raio)
                if (dist <= -1.5f * px) 0 else {
                    val dT = distancia(x, y - rc.esp, bx, by, raio)
                    val folga = min(3f, by * 0.4f); val folgaH = min(6f, by * 0.6f)
                    // o gel dentro do trilho espalha pouco: a luz dele não sai da canaleta
                    val so = if (solta) suave(13f, -6f, distancia(x, y - rc.esp - 5f, bx - folga, by - folga, max(raio - folga, 0f)))
                        else suave(5f, -3f, distancia(x, y - 1.5f, bx, by, raio))
                    val ha = if (solta) suave(18f, -8f, distancia(x, y - rc.esp - 7f, bx - folgaH, by - folgaH, max(raio - folgaH, 0f)))
                        else suave(8f, -4f, distancia(x, y - 2f, bx, by, raio))
                    val h = fHalo * ha * sqrt(ha)
                    r = tr * h; g = tg * h; b = tb * h
                    a = fSombra * exp(1.3f * ln(max(so, 1e-5f)))
                    val tras = lim(0.5f - dT / px, 0f, 1f)
                    if (tras > 0f && solta) {
                        val tw = lim(dist / max(dist - dT, 1e-3f), 0f, 1f)
                        val k = mix(0.74f, 0.46f, tw)
                        r = mix(r, tr * k, tras); g = mix(g, tg * k, tras); b = mix(b, tb * k, tras); a = mix(a, 1f, tras)
                    }
                    if (a < 0.002f && r < 0.002f && g < 0.002f && b < 0.002f) 0 else guardar(ix, iy)
                }
            }
        }

        /** Peça cheia com a própria cor, levemente convexa: a luz entra por cima e se junta embaixo. */
        private fun gema(): Fatias = varrer(0f, 0f, 0f, 0f, cantoFace(rc, dens), MEIO, 0) { x, y, _, v, ix, iy ->
            val dist = distancia(x, y, bx, by, raio)
            val dentro = lim(0.5f - dist / px, 0f, 1f)
            if (dentro <= 0f) 0 else {
                val e = max(-dist, 0f)
                normal(x, y)
                val desce = suave(0f, 0.75f, v)
                val pe = 0.55f * exp(-(by - y) / (rc.bisel * 0.9f))
                val claro = max(nx * PARA_X + ny * PARA_Y, 0f)
                val fio = 0.62f * exp(-quad((e - 0.75f * px) / px)) * claro * claro
                val macio = 0.14f * max(-PARA_Y * exp(-(y + by) / (rc.bisel * 0.7f)), -PARA_X * exp(-(x + bx) / (rc.bisel * 0.7f)))
                r = cheia(tr, desce, pe, fio, macio) * dentro
                g = cheia(tg, desce, pe, fio, macio) * dentro
                b = cheia(tb, desce, pe, fio, macio) * dentro
                a = dentro
                guardar(ix, iy)
            }
        }

        private fun cheia(c: Float, desce: Float, pe: Float, fio: Float, macio: Float): Float {
            var f = mix(c + (1f - c) * 0.20f, c * 0.95f, desce)
            f += (c * 0.45f + 0.10f) * pe * (1f - c * 0.6f)
            f += (1f - f) * fio
            return min(f + (1f - f) * macio, 1f)
        }

        // ---------------------------------------------------------------- botão de vidro

        private fun botaoPorBaixo(): Fatias = varrer(18f, 8f, 18f, 24f + rc.esp, cantoBaixo(rc, dens), MEIO_BOTAO, 0) { x, y, u, _, ix, iy ->
            val dist = distancia(x, y, bx, by, raio)
            if (dist <= -1.5f * px) 0 else { if (rc.claro) porForaClaro(x, y, dist, u, true) else porFora(x, y, dist, u, true); guardar(ix, iy) }
        }

        /** Lâmina pequena de vidro (a luz da cena entra depois, somada). */
        private fun botao(): Fatias = varrer(0f, 0f, 0f, 0f, cantoFace(rc, dens), MEIO_BOTAO, 0) { x, y, u, v, ix, iy ->
            val dist = distancia(x, y, bx, by, raio)
            val dentro = lim(0.5f - dist / px, 0f, 1f)
            if (dentro <= 0f) 0 else {
                val desce = suave(0f, 1f, v)
                val k = if (rc.claro) mix(1.03f, 0.96f, desce) else mix(1.08f, 0.86f, desce)
                val alto = if (rc.claro) CLARO_ALTO else CORPO_ALTO; val baixo = if (rc.claro) CLARO_BAIXO else CORPO_BAIXO
                r = mix(mix(alto[0], baixo[0], desce), min(tr * k, 1f), ta)
                g = mix(mix(alto[1], baixo[1], desce), min(tg * k, 1f), ta)
                b = mix(mix(alto[2], baixo[2], desce), min(tb * k, 1f), ta)
                normal(x, y)
                if (rc.claro) {
                    val r0 = r; val g0 = g; val b0 = b
                    beiradaClara(max(-dist, 0f), u, saida(u), true)
                    r += r0 * (1f - a); g += g0 * (1f - a); b += b0 * (1f - a)
                } else beirada(x, y, max(-dist, 0f), u, saida(u))
                r = min(r, 1f) * dentro; g = min(g, 1f) * dentro; b = min(b, 1f) * dentro; a = dentro
                guardar(ix, iy)
            }
        }

        // ---------------------------------------------------------------- anel de progresso

        /**
         * Anel inteiro de lado [wPx], encostado na beirada, com a faixa de [traco] dp. [espGel] 0: o trilho
         * cavado; senão, o gel de [espGel] dp no meio do trilho, na cor da peça, que a tela mostra só até onde vai o
         * progresso (o arco usa esta imagem como tinta).
         */
        fun anel(traco: Float, espGel: Float = 0f): IntArray {
            val gel = espGel > 0f
            val meia = (if (gel) espGel else traco) / 2f; val lado = wPx / dens; val rc0 = lado / 2f - traco / 2f - px
            val saiu = IntArray(wPx * wPx)
            for (iy in 0 until wPx) for (ix in 0 until wPx) {
                val x = (ix + 0.5f) / dens - lado / 2f; val y = (iy + 0.5f) / dens - lado / 2f
                val raioP = max(sqrt(x * x + y * y), 1e-3f)
                val q = raioP - rc0
                val dist = abs(q) - meia
                // o gel vai um pouco além da faixa: quem recorta a beirada é o arco desenhado na tela
                val dentro = if (gel) (if (dist < 1.5f) 1f else 0f) else lim(0.5f - dist / px, 0f, 1f)
                if (dentro <= 0f) continue
                val sinal = if (q < 0f) -1f else 1f
                nx = x / raioP * sinal; ny = y / raioP * sinal
                val e = max(-dist, 0f)
                if (rc.claro) anelClaro(gel, q, y / raioP, espGel, e, dentro)
                else if (!gel) {
                    val cima = max(-ny, 0f); val baixo = max(ny, 0f); val lados = abs(nx)
                    a = lim(0.30f + 0.40f * exp(-e / 4.5f) * (cima + 0.35f * lados) + 0.22f * exp(-e / 1.6f) * (cima + 0.5f * lados), 0f, 0.85f)
                    val labio = exp(-quad((e - 0.6f * px) / (0.9f * px))) * (0.20f * baixo + 0.05f * lados)
                    r = 0.92f * labio * dentro; g = labio * dentro; b = 0.90f * labio * dentro; a *= dentro
                } else {
                    var c = 1f - lim(e / meia, 0f, 1f); c = c * c * (1.5f - 0.5f * c)
                    val nz = sqrt(max(1f - c * c, 0f))
                    val difusa = nx * c * GL[0] + ny * c * GL[1] + nz * GL[2]
                    val m = mix(0.56f, 1.05f, suave(-0.2f, 0.95f, difusa)) + 0.34f * c * c * max(ny, 0f)
                    val refl = potencia(max(nx * c * GEL_BRILHO[0] + ny * c * GEL_BRILHO[1] + nz * GEL_BRILHO[2], 0f), 26) * 0.34f
                    val fio = 0.40f * exp(-quad((e - 0.9f * px) / (1.1f * px))) * max(-ny, 0f)
                    r = gelo(tr * m, refl, fio); g = gelo(tg * m, refl, fio); b = gelo(tb * m, refl, fio); a = 1f
                }
                saiu[iy * wPx + ix] = guardar(ix, iy)
            }
            return saiu
        }

        private fun gelo(f0: Float, refl: Float, fio: Float): Float { val f = f0 + (1f - f0) * refl; return f + (1f - f) * fio }

        // ================================================================ vidro claro
        //
        // O branco do vidro já é o ponto mais claro da tela: não há para onde somar luz. Quem dá forma a ele é o pouco que
        // escurece em volta, como numa lâmina de vidro polido sobre a mesa: a beirada esverdeada em toda a volta, a quina de
        // dentro do chanfro e, do lado oposto à luz, a faixa branca onde a luz que atravessou se junta (com as cores um
        // tantinho separadas, como num prisma). A sombra cai em três distâncias e, dentro dela, aparece a claridade verde
        // que passou pelo vidro.

        /** Cor de uma parte da parede do vidro: [alto] junto da face, [baixo] no pé, com o fio de luz e a claridade que sai embaixo. */
        private fun parede(alto: Float, baixo: Float, claro: Float, saindo: Float, c: Float, t: Float, s: Float, fio: Float, pe: Float): Float {
            val vidro = mix(mix(mix(alto, baixo, t) + 0.10f * (s - 0.35f), claro, 0.62f * fio), saindo, 0.38f * pe)
            return if (viva <= 0f) vidro else mix(vidro, mix(mix(c, 1f, 0.14f) * mix(0.96f, 0.68f, t), 1f, 0.5f * fio + 0.25f * pe), viva)
        }

        /** Embaixo de uma lâmina clara: sombra em três distâncias, a claridade que atravessou e a parede de vidro. */
        private fun porForaClaro(x: Float, y: Float, dist: Float, u: Float, pequeno: Boolean) {
            val s = saida(u); val esp = rc.esp
            val dT = distancia(x, y - esp, bx, by, raio)
            val longe = if (pequeno) suave(15f, -12f, distancia(x, y - esp - 5.5f, bx - 2f, by - 2f, raio))
                else suave(32f, -14f, distancia(x, y - esp - 16f, bx - 6f, by - 5f, raio))
            val medio = if (pequeno) suave(6f, -3f, distancia(x, y - esp - 2.5f, bx - 1f, by - 1f, raio))
                else suave(12f, -5f, distancia(x, y - esp - 5f, bx - 1.5f, by - 1.5f, raio))
            val perto = suave(2.6f, -1.2f, distancia(x, y - esp - 1f, bx - 0.4f, by - 0.4f, raio))
            val sombra = (if (pequeno) 0.15f else 0.175f) * longe * sqrt(longe) + 0.085f * medio + 0.10f * perto
            normal(x, y - esp)
            val luz = (if (pequeno) 0.30f * exp(-max(dT - 1f, 0f) / 4f) * suave(23f, 10f, dT) else 0.42f * exp(-max(dT - 1f, 0f) / 6.5f) * suave(45f, 24f, dT)) *
                suave(-0.1f, 1f, ny) * s * rc.forca
            val so = sombra * (1f - luz)
            r = 0.05f * so + mix(0.80f, tr / max(cMax, 1e-3f), viva) * luz
            g = 0.13f * so + mix(1.00f, tg / max(cMax, 1e-3f), viva) * luz
            b = 0.10f * so + mix(0.84f, tb / max(cMax, 1e-3f), viva) * luz
            a = so + luz
            val tras = lim(0.5f - dT / px, 0f, 1f)
            if (tras <= 0f) return
            val t = exp(0.9f * ln(max(lim(dist / max(dist - dT, 1e-3f), 0f, 1f), 1e-4f)))
            val fio = sino((dist - 0.55f) / 0.55f) * (0.35f + 0.65f * s)
            val pe = sino((dT + 0.55f) / 0.5f) * s * (if (esp > 3f) 1f else 0.5f)
            r = mix(r, parede(0.70f, 0.36f, 0.93f, 0.86f, tr, t, s, fio, pe), tras)
            g = mix(g, parede(0.90f, 0.64f, 1.00f, 1.00f, tg, t, s, fio, pe), tras)
            b = mix(b, parede(0.72f, 0.46f, 0.93f, 0.86f, tb, t, s, fio, pe), tras)
            a = mix(a, 1f, tras)
        }

        /**
         * A beirada polida de uma lâmina clara, a [e] dp da borda: sai como uma camada que cobre a face (o que escurece
         * vira um véu esverdeado; o que acende, branco).
         */
        private fun beiradaClara(e: Float, u: Float, s: Float, pequeno: Boolean) {
            val x = 1f - lim(e / rc.bisel, 0f, 1f)
            val nz = sqrt(max(1f - x * x, 0f))
            val paraLuz = nx * PARA_X + ny * PARA_Y
            val aLuz = max(paraLuz, 0f); val oposto = max(-paraLuz, 0f)
            val b1 = if (x > 0f) potencia(max(nx * x * BRILHO[0] + ny * x * BRILHO[1] + nz * BRILHO[2], 0f), 90) * x else 0f
            val b2 = if (x > 0f) potencia(max(nx * x * REFLEXO[0] + ny * x * REFLEXO[1] + nz * REFLEXO[2], 0f), 60) * x else 0f
            val topo = max(-ny, 0f) * (0.55f + 0.45f * sino((u - 0.30f) / 0.36f))
            val brancas = 0.95f * b1 + 0.45f * b2 * s + sino((e - 0.55f * px) / (0.85f * px)) * (0.40f + 0.60f * topo)
            // onde a luz que atravessou se junta: o vermelho mais perto da borda, o azul mais para dentro
            val junta = oposto * (0.45f + 0.55f * s)
            val wr = lim(brancas + junta * sino((e - 2.95f) / 1.2f), 0f, 1f)
            val wg = lim(brancas + junta * sino((e - 3.20f) / 1.2f), 0f, 1f)
            val wb = lim(brancas + junta * sino((e - 3.45f) / 1.2f), 0f, 1f)
            val aro = 0.80f * exp(-e / 3.2f) * (1f - exp(-e / 0.35f))
            val quina = (0.35f + 0.65f * aLuz) * (if (pequeno) 0.21f * sino((e - 4.46f) / 0.88f) else 0.34f * sino((e - 6.2f) / 1.1f))
            val longe = 0.50f * some(e, 5.5f) * oposto
            val verde = (aro + quina) * suave(33f, 20f, e)
            val dr = (0.200f * verde + 0.135f * longe) * (1f - wr)
            val dg = (0.060f * verde + 0.062f * longe) * (1f - wg)
            val db = (0.130f * verde + 0.100f * longe) * (1f - wb)
            a = min(min(wr, min(wg, wb)) + maior(dr, dg, db), 1f)
            r = max(a - dr, 0f); g = max(a - dg, 0f); b = max(a - db, 0f)
        }

        /** Rebaixo no vidro claro: a beirada de cima faz sombra lá dentro e a de baixo pega um fio branco. */
        private fun pocoClaro(): Fatias = varrer(0f, 0f, 0f, 0f, cantoFace(rc, dens), MEIO, if (hPx > ALTO_POCO * dens) MEIO_POCO else 0) { x, y, _, v, ix, iy ->
            val dist = distancia(x, y, bx, by, raio)
            val dentro = lim(0.5f - dist / px, 0f, 1f)
            if (dentro <= 0f) 0 else {
                val e = max(-dist, 0f)
                normal(x, y)
                cavado(mix(0.062f, 0.048f, lim(v, 0f, 1f)), e, 5.5f, 1.5f, dentro)
                guardar(ix, iy)
            }
        }

        /** Cor da vez para um ponto dentro de um rebaixo claro: [chao] = quanto o fundo escurece; [d1] e [d2] = alcance das sombras. */
        private fun cavado(chao: Float, e: Float, d1: Float, d2: Float, dentro: Float) {
            val cima = max(-ny, 0f); val baixo = max(ny, 0f); val lados = abs(nx)
            val esc = lim(chao + 0.15f * exp(-e / d1) * (cima + 0.38f * lados) + 0.13f * exp(-e / d2) * (cima + 0.45f * lados) + 0.018f * exp(-e / 2f) * baixo, 0f, 0.85f)
            val labio = lim(sino((e - 0.55f * px) / (0.9f * px)) * (0.95f * baixo + 0.32f * lados) + 0.22f * exp(-max(e - 1.2f * px, 0f) / (d1 * 0.58f)) * baixo, 0f, 1f)
            val t = ta * (1f - esc)
            r = mix(0.040f * esc + tr * t, 1f, labio) * dentro
            g = mix(0.100f * esc + tg * t, 1f, labio) * dentro
            b = mix(0.085f * esc + tb * t, 1f, labio) * dentro
            a = mix(esc + t, 1f, labio) * dentro
        }

        /** Quanto a cor da peça é viva (0 = cinza): a luz que atravessa vidro colorido cai colorida. */
        private val cromo = cMax - cMin
        /** Peça branca: porcelana clara, que quase não escurece na beirada nem na grossura. */
        private val branca = suave(0.80f, 0.95f, cMin)

        /** Embaixo de uma peça de vidro colorido no claro: sombra curta, a luz da própria cor e a grossura. */
        private fun gemaClaraPorBaixo(): Fatias = varrer(20f, 10f, 20f, 28f + rc.esp, cantoBaixo(rc, dens), MEIO_BOTAO, 0) { x, y, u, _, ix, iy ->
            val dist = distancia(x, y, bx, by, raio)
            if (dist <= -1.5f * px) 0 else {
                val s = saida(u); val dT = distancia(x, y - rc.esp, bx, by, raio)
                val f3 = min(3f, by * 0.4f); val f6 = min(6f, by * 0.6f)
                val curta = suave(13f, -6f, distancia(x, y - rc.esp - 5f, bx - f3, by - f3, max(raio - f3, 0f)))
                val perto = suave(3f, -1.2f, distancia(x, y - rc.esp - 1f, bx - 0.4f, by - 0.4f, raio))
                val ha = suave(17f, -7f, distancia(x, y - rc.esp - 6.5f, bx - f6, by - f6, max(raio - f6, 0f)))
                normal(x, y - rc.esp)
                val luz = lim(cromo * (0.55f * ha * sqrt(ha) * rc.forca + 0.30f * exp(-max(dT - 0.6f, 0f) / 4.5f) * suave(0f, 1f, ny) * s * suave(26f, 12f, dT)), 0f, 0.9f)
                val so = 0.62f * (0.30f * exp(1.4f * ln(max(curta, 1e-5f))) + 0.12f * perto) * (1f - luz)
                r = 0.05f * so + mix(tr, 1f, 0.12f) * luz; g = 0.09f * so + mix(tg, 1f, 0.12f) * luz; b = 0.07f * so + mix(tb, 1f, 0.12f) * luz
                a = so + luz
                val tras = lim(0.5f - dT / px, 0f, 1f)
                if (tras > 0f) {
                    val k = mix(mix(0.80f, 0.50f, lim(dist / max(dist - dT, 1e-3f), 0f, 1f)), 0.80f, 0.6f * branca)
                    val clara = 0.55f * sino((dist - 0.5f) / 0.5f) * (0.3f + 0.7f * s) + 0.28f * sino((dT + 0.5f) / 0.45f) * s
                    r = mix(r, mix(tr * k, mix(tr, 1f, 0.35f), clara), tras)
                    g = mix(g, mix(tg * k, mix(tg, 1f, 0.35f), clara), tras)
                    b = mix(b, mix(tb * k, mix(tb, 1f, 0.35f), clara), tras)
                    a = mix(a, 1f, tras)
                }
                if (a < 0.002f) 0 else guardar(ix, iy)
            }
        }

        /**
         * Peça cheia de vidro colorido: mais funda perto da beirada, com o céu refletido na metade de cima, a luz que
         * atravessou acesa do lado de baixo e um fio branco na quina.
         */
        private fun gemaClara(): Fatias = varrer(0f, 0f, 0f, 0f, cantoFace(rc, dens), MEIO_BOTAO, 0) { x, y, u, v, ix, iy ->
            val dist = distancia(x, y, bx, by, raio)
            val dentro = lim(0.5f - dist / px, 0f, 1f)
            if (dentro <= 0f) 0 else {
                val e = max(-dist, 0f)
                normal(x, y)
                val paraLuz = nx * PARA_X + ny * PARA_Y
                val aLuz = max(paraLuz, 0f); val oposto = max(-paraLuz, 0f)
                val desce = suave(0f, 0.80f, v)
                val pe = 0.51f * exp(-(by - y) / (rc.bisel * 0.9f))
                val funda = 0.30f * (1f - 0.55f * branca) * exp(-e / 1.8f) * (1f - exp(-e / 0.3f))
                // o horizonte do reflexo desce um pouco nas pontas
                val ponta = quad(lim(1f - (bx - abs(x)) / max(raio, 12f), 0f, 1f))
                val ceu = (1f - suave(-1.2f, 1.2f, y + by - by * (0.88f + 0.14f * ponta))) * suave(1.2f, 3.2f, e) *
                    0.10f * max(1.15f - 1.1f * v, 0f) * (0.6f + 0.4f * cromo)
                val junta = 0.62f * sino((e - 3f) / 1.3f) * oposto * (0.40f + 0.60f * saida(u)) * (0.45f + 0.55f * (0.30f * tr + 0.59f * tg + 0.11f * tb))
                val fio = sino((e - 0.7f * px) / px) * (0.63f * aLuz * aLuz + 0.05f)
                r = colorida(tr, desce, pe, funda, ceu, junta, fio) * dentro
                g = colorida(tg, desce, pe, funda, ceu, junta, fio) * dentro
                b = colorida(tb, desce, pe, funda, ceu, junta, fio) * dentro
                a = dentro
                guardar(ix, iy)
            }
        }

        private fun colorida(c: Float, desce: Float, pe: Float, funda: Float, ceu: Float, junta: Float, fio: Float): Float {
            var f = mix(c + (1f - c) * 0.22f, c * (0.94f + 0.035f * branca), desce)
            f += (c * 0.45f + 0.08f) * pe * (1f - c * 0.6f)
            f *= 1f - funda * (1f - 0.5f * c)
            f = mix(min(f, 1f), 1f, ceu)
            f = mix(f, mix(c, 1f, 0.70f), junta)
            return mix(f, 1f, min(fio, 1f))
        }

        /** Em volta do gel de um trilho claro: um resto de sombra e a cor dele, sem sair da canaleta. */
        private fun gelClaroPorBaixo(): Fatias = varrer(9f, 6f, 9f, 14f, cantoBaixo(rc, dens), MEIO, 0) { x, y, _, _, ix, iy ->
            if (distancia(x, y, bx, by, raio) <= -1.5f * px) 0 else {
                val ha = suave(8f, -4f, distancia(x, y - 2f, bx, by, raio))
                val luz = 0.26f * ha * sqrt(ha) * rc.forca * (0.35f + 0.65f * cromo)
                val so = 0.12f * suave(5f, -3f, distancia(x, y - 1.5f, bx, by, raio)) * (1f - luz)
                r = 0.04f * so + tr * luz; g = 0.10f * so + tg * luz; b = 0.08f * so + tb * luz
                a = so + luz
                if (a < 0.002f) 0 else guardar(ix, iy)
            }
        }

        /** Um ponto do anel no claro: [q] = distância até a linha do meio da faixa; [paraBaixo] = quanto a direção aponta para baixo. */
        private fun anelClaro(gel: Boolean, q: Float, paraBaixo: Float, espGel: Float, e: Float, dentro: Float) {
            if (!gel) { cavado(0.062f, e, 2.8f, 1.1f, dentro); return }
            val aLuz = max(nx * PARA_X + ny * PARA_Y, 0f)
            val desce = suave(0f, 0.75f, lim(0.5f + q * paraBaixo / espGel, 0f, 1f))
            val pe = 0.45f * exp(-e / 1.6f) * max(ny, 0f)
            val fio = 0.55f * sino((e - 0.75f * px) / px) * aLuz * aLuz
            val macio = 0.14f * exp(-e / 1.3f) * aLuz
            r = cheia(tr, desce, pe, fio, macio); g = cheia(tg, desce, pe, fio, macio); b = cheia(tb, desce, pe, fio, macio); a = 1f
        }
    }

    /** Claridade espalhada por dentro, junto das beiradas que olham para a luz. */
    private const val LUZ_ESPALHADA = 0.062f

    // ------------------------------------------------------------------ o tamanho dos cantos e do miolo

    /** Pontos do miolo que estica: nas placas e nos botões ele guarda também a luz mais forte a 62% da largura. */
    const val MEIO_PLACA = 48
    const val MEIO_BOTAO = 24
    const val MEIO = 2
    const val MEIO_POCO = 8
    /** Poço mais alto que isto (dp) estica também na altura. */
    const val ALTO_POCO = 170f

    /** Canto fixo da camada de baixo, em pontos (na placa, com folga para a curva da grossura, que é mais baixa). */
    fun cantoBaixo(rc: Receita, dens: Float) = (when (rc.tipo) {
        // (no claro a sombra é mais recolhida nos lados: a curva dela entra um pouco mais)
        Tipo.PLACA -> max(rc.raio, 20f) + (if (rc.claro) max(rc.esp, 5f) + 3f else rc.esp + 2f)
        Tipo.BOTAO -> max(rc.raio, 20f)
        else -> max(rc.raio, 12f)
    } * dens).roundToInt() + 1

    /** Canto fixo da camada de cima, em pontos. */
    fun cantoFace(rc: Receita, dens: Float) = (max(rc.raio, when (rc.tipo) {
        Tipo.PLACA -> 34f; Tipo.POCO -> 18f; Tipo.BOTAO -> 20f; Tipo.GEMA -> 12f
    }) * dens).roundToInt() + 1

    fun meioLargura(rc: Receita) = if (!rc.temSaida) MEIO else if (rc.tipo == Tipo.PLACA) MEIO_PLACA else MEIO_BOTAO

    /** Cor da face do vidro, no alto e embaixo. */
    internal val CORPO_ALTO = floatArrayOf(0.142f, 0.147f, 0.162f)
    internal val CORPO_BAIXO = floatArrayOf(0.094f, 0.097f, 0.108f)
    /** O mesmo no claro: quase branco, com uma folga para os reflexos ainda aparecerem. */
    internal val CLARO_ALTO = floatArrayOf(0.994f, 1f, 0.999f)
    internal val CLARO_BAIXO = floatArrayOf(0.958f, 0.972f, 0.968f)

    // ------------------------------------------------------------------ as luzes da cena

    /** O quanto a imagem da cena é clareada para caber bem nos 8 bits (na tela, ela é somada com este peso). */
    const val PESO_CENA = 0.16f

    /**
     * As luzes atrás de tudo, paradas na tela: verdes suaves à direita no alto e à esquerda no meio, uma
     * azulada embaixo e uma claridade no alto. Imagem pequena de [w]×[h] pontos para a tela inteira, já
     * dividida por [PESO_CENA]. No escuro ela é somada; no [claro] é uma tinta que cobre: tira do branco o que não
     * é da cor da luz (o alfa é a diferença entre a cor mais forte e a mais fraca dela).
     */
    fun cena(w: Int, h: Int, claro: Boolean = false): IntArray {
        val alturaRel = h.toFloat() / w
        val saiu = IntArray(w * h)
        fun mancha(x: Float, y: Float, cx: Float, cy: Float, s: Float) = exp(-(quad(x - cx) + quad(y - cy)) / (2f * s * s))
        for (iy in 0 until h) for (ix in 0 until w) {
            val x = (ix + 0.5f) / w; val y = (iy + 0.5f) / w
            val m1 = 0.17f * mancha(x, y, 1.06f, 0.12f * alturaRel, 0.36f)
            val m2 = 0.17f * mancha(x, y, -0.14f, 0.46f * alturaRel, 0.42f)
            val m3 = 0.13f * mancha(x, y, 1.04f, 0.80f * alturaRel, 0.42f)
            val m4 = 0.07f * mancha(x, y, 0.16f, -0.06f, 0.44f)
            val r = 0.24f * m1 + 0.04f * m2 + 0.08f * m3 + 0.62f * m4
            val g = 0.62f * m1 + 0.56f * m2 + 0.44f * m3 + 0.68f * m4
            val b = 0.30f * m1 + 0.40f * m2 + 0.48f * m3 + 0.80f * m4
            val k = grao(ix, iy)
            val m = if (claro) min(r, min(g, b)) else 0f
            val ir = nivel((r - m) / PESO_CENA + k); val ig = nivel((g - m) / PESO_CENA + k); val ib = nivel((b - m) / PESO_CENA + k)
            saiu[iy * w + ix] = (max(ir, max(ig, ib)) shl 24) or (ib shl 16) or (ig shl 8) or ir
        }
        return saiu
    }
}
