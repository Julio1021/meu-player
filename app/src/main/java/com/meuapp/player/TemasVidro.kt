package com.meuapp.player

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable

/**
 * Os temas do app, todos de vidro: o fundo tem brilhos fortes na cor
 * principal (é o que dá o efeito de vidro aos cartões translúcidos por cima),
 * os cartões têm um reflexo de luz no alto e borda clara, e a cor principal
 * aparece no cartão de destaque, nos botões, nos ícones e na barra.
 */
class TemaVidro(
    override val escuro: Boolean,
    override val estilo: Int,
    override val estiloVideo: Int,
    override val solido: Int,
    override val superficieSolida: Int,
    private val cores: Map<Int, Int>,
    /** Fundo: degradê de base (de cima para baixo) e os brilhos. */
    private val base: IntArray,
    private val brilhos: List<Luz>,
    /** Vidro dos cartões: cor do alto, do meio e de baixo + borda. */
    private val vidro: IntArray,
    private val bordaVidro: Int,
    /** Cartão de destaque na cor principal. */
    private val destaque: IntArray,
    private val bordaDestaque: Int,
    override val heroi: Brilho.Heroi,
    /** Temas da coruja: moldura dourada do cartão de destaque (degradê, como o ícone). */
    private val molduraOuro: IntArray? = null,
    /** Temas da coruja: cor da trama de losangos (a textura do fundo do ícone). */
    private val trama: Int = 0,
    /** Bolhas de vidro esmaecidas no fundo (ver [BolhasDeVidro]). */
    private val bolhas: List<BolhasDeVidro.Bolha> = emptyList(),
    /** Direção do degradê do vidro dos cartões (o padrão é de cima para baixo). */
    private val direcaoVidro: GradientDrawable.Orientation = GradientDrawable.Orientation.TOP_BOTTOM,
    /** Constância: cartão de destaque branco com o brilho verde-lima no canto (ver [CartaoLima]);
     *  as cores são o lima do canto, o lima do meio e o fio cinza de fora. */
    private val limaDestaque: IntArray? = null,
    override val contornoLista: Int? = null,
    override val contornoListaAtual: Int? = null,
    override val contornoNav: Int? = null,
    override val indicadorNav: Int? = null,
    override val ativo: Int? = null,
    override val sobreAtivo: Int? = null,
    /** Vidro Escuro: cartões de vidro fosco (ver [VidroFosco]) e a barra de vidro de verdade. */
    private val fosco: Fosco? = null,
    override val vidroVivo: Boolean = false,
    override val coresVidroVivo: Brilho.CoresVidroVivo? = null,
    override val profundo: Boolean = false
) : Brilho {

    /** Desenho do vidro fosco: borda (alto/baixo), reflexo e os brilhos do cartão principal. */
    class Fosco(val bordaAlto: Int, val bordaBaixo: Int, val reflexo: Int,
                val bordaDestaqueAlto: Int, val bordaDestaqueBaixo: Int, val luzesDestaque: List<VidroFosco.Luz>)

    companion object {
        /** Trama de losangos dentro do cartão de destaque (sempre clara sobre o azul-marinho). */
        private const val TRAMA_HEROI = 0x1AC8D8EE
    }

    /** Um brilho do fundo: cor (com transparência), centro (0..1) e raio (fração do lado maior). */
    class Luz(val cor: Int, val x: Float, val y: Float, val raio: Float)

    override fun cor(id: Int): Int? = cores[id]

    override fun cartao(raio: Float, borda: Int): GradientDrawable {
        fosco?.let { f ->
            return VidroFosco(direcaoVidro, vidro, f.bordaAlto, f.bordaBaixo, f.reflexo)
                .apply { cornerRadius = raio; bordaDoTema(borda) }
        }
        return GradientDrawable(direcaoVidro, vidro).apply { cornerRadius = raio; setStroke(borda, bordaVidro) }
    }

    override fun cartaoDestaque(raio: Float, borda: Int): Drawable {
        fosco?.let { f ->
            return VidroFosco(GradientDrawable.Orientation.TL_BR, destaque, f.bordaDestaqueAlto, f.bordaDestaqueBaixo, f.reflexo, f.luzesDestaque)
                .apply { cornerRadius = raio; bordaDoTema(borda) }
        }
        limaDestaque?.let { l -> return CartaoLima(raio, borda.toFloat(), destaque, l[0], l[1], l[2], bordaDestaque) }
        val moldura = molduraOuro
            ?: return GradientDrawable(GradientDrawable.Orientation.TL_BR, destaque).apply { cornerRadius = raio; setStroke(borda, bordaDestaque) }
        // como o ícone: azul-marinho com a trama de losangos, dentro de uma moldura de ouro
        val fio = borda * 3 / 2 + 1
        val ouro = GradientDrawable(GradientDrawable.Orientation.TL_BR, moldura).apply { cornerRadius = raio }
        val dentro = GradientDrawable(GradientDrawable.Orientation.TL_BR, destaque).apply { cornerRadius = raio - fio }
        val camadas = mutableListOf<Drawable>(ouro, dentro)
        if (trama != 0) camadas += Losangos(TRAMA_HEROI, passo = borda * 20f, traco = (borda * 0.7f).coerceAtLeast(1f), raio = raio - fio, desvanece = false)
        return LayerDrawable(camadas.toTypedArray()).apply {
            setLayerInset(1, fio, fio, fio, fio)
            if (trama != 0) setLayerInset(2, fio, fio, fio, fio)
        }
    }

    override fun fundo(ctx: Context): Drawable {
        if (profundo) return CenaVidro(ctx)
        val dm = ctx.resources.displayMetrics
        val maior = maxOf(dm.widthPixels, dm.heightPixels).toFloat()
        val camadas = mutableListOf<Drawable>(GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, base))
        brilhos.forEach { l ->
            camadas += GradientDrawable().apply {
                gradientType = GradientDrawable.RADIAL_GRADIENT
                // três paradas: o brilho se espalha mais macio que um degradê de duas cores
                colors = intArrayOf(l.cor, (l.cor and 0x00FFFFFF) or (((l.cor ushr 24) * 45 / 100) shl 24), l.cor and 0x00FFFFFF)
                setGradientCenter(l.x, l.y)
                gradientRadius = maior * l.raio
            }
        }
        if (trama != 0) camadas += Losangos(trama, passo = dm.density * 26f, traco = dm.density * 1f)
        if (bolhas.isNotEmpty()) camadas += BolhasDeVidro(bolhas, dm.density)
        return LayerDrawable(camadas.toTypedArray())
    }
}

/**
 * Bolhas de vidro esmaecidas atrás dos cartões: esferas grandes e translúcidas, de cor
 * bem leve, como vidro soprado iluminado de cima à esquerda. Cada uma tem:
 *  - corpo: mais denso na borda que no meio (o vidro é mais espesso visto de lado);
 *  - reflexo: uma luz branca macia no quadrante de cima à esquerda;
 *  - aro: fio de luz branca no alto à esquerda que some embaixo à direita;
 *  - brilho de quina: um pontinho de luz bem pequeno, como numa esfera de verdade.
 * É desenhado uma vez (fundo estático): não custa nada ao rolar.
 */
class BolhasDeVidro(private val bolhas: List<Bolha>, private val densidade: Float) : Drawable() {
    /** [cor] com a opacidade da borda; [x], [y] em fração da tela; [raio] em fração do lado maior. */
    class Bolha(val cor: Int, val x: Float, val y: Float, val raio: Float)

    private val corpo = Paint(Paint.ANTI_ALIAS_FLAG)
    private val luz = Paint(Paint.ANTI_ALIAS_FLAG)
    private val aro = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val ponto = Paint(Paint.ANTI_ALIAS_FLAG)

    private fun alfa(c: Int, f: Float) = (c and 0x00FFFFFF) or ((((c ushr 24) * f).toInt().coerceIn(0, 255)) shl 24)

    override fun draw(c: Canvas) {
        val b = bounds
        if (b.isEmpty) return
        val maior = maxOf(b.width(), b.height()).toFloat()
        for (o in bolhas) {
            val cx = b.left + o.x * b.width(); val cy = b.top + o.y * b.height(); val r = o.raio * maior
            // corpo: quase transparente no meio, mais cheio perto da borda, e some no limite
            corpo.shader = android.graphics.RadialGradient(cx, cy, r,
                intArrayOf(alfa(o.cor, 0.35f), alfa(o.cor, 0.55f), alfa(o.cor, 1f), alfa(o.cor, 0.6f)),
                floatArrayOf(0f, 0.6f, 0.93f, 1f), Shader.TileMode.CLAMP)
            c.drawCircle(cx, cy, r, corpo)
            // reflexo macio no alto à esquerda
            val lx = cx - r * 0.38f; val ly = cy - r * 0.42f
            luz.shader = android.graphics.RadialGradient(lx, ly, r * 0.62f,
                intArrayOf(0x47FFFFFF, 0x14FFFFFF, 0x00FFFFFF), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
            c.drawCircle(cx, cy, r, luz)
            // aro de luz: forte no alto à esquerda, some embaixo à direita
            aro.strokeWidth = densidade * 1.3f
            aro.shader = LinearGradient(cx - r * 0.7f, cy - r * 0.7f, cx + r * 0.7f, cy + r * 0.7f,
                intArrayOf(0xB3FFFFFF.toInt(), 0x33FFFFFF, 0x00FFFFFF, 0x26FFFFFF), floatArrayOf(0f, 0.45f, 0.75f, 1f), Shader.TileMode.CLAMP)
            c.drawCircle(cx, cy, r - aro.strokeWidth / 2f, aro)
            // brilho de quina: pontinho de luz bem pequeno
            ponto.shader = android.graphics.RadialGradient(cx - r * 0.5f, cy - r * 0.55f, r * 0.09f,
                intArrayOf(0x8CFFFFFF.toInt(), 0x00FFFFFF), null, Shader.TileMode.CLAMP)
            c.drawCircle(cx - r * 0.5f, cy - r * 0.55f, r * 0.09f, ponto)
        }
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(cf: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/**
 * Cartão de destaque do Constância, como o cartão da imagem de metas: branco que
 * desce para um branco-gelo, com um brilho verde-lima suave que nasce no canto
 * superior direito e some em direção ao centro. O contorno é duplo e bem fino:
 * um fio cinza quase invisível por fora (separa o cartão do fundo cinza-claro)
 * e um reflexo branco por dentro (o "vidro"), com os cantos bem arredondados.
 */
class CartaoLima(
    private val raio: Float, private val fio: Float, private val base: IntArray,
    private val limaCanto: Int, private val limaMeio: Int, private val fora: Int, private val dentro: Int
) : Drawable() {
    private val tintaBase = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tintaLima = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tintaFora = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = fio; color = fora }
    private val tintaDentro = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = fio; color = dentro }
    private val r = RectF()
    private val rFora = RectF()
    private val rDentro = RectF()

    override fun onBoundsChange(b: Rect) {
        super.onBoundsChange(b)
        r.set(b)
        if (r.width() <= 0f || r.height() <= 0f) return
        rFora.set(r); rFora.inset(fio / 2f, fio / 2f)
        rDentro.set(r); rDentro.inset(fio * 1.5f, fio * 1.5f)
        tintaBase.shader = LinearGradient(0f, r.top, 0f, r.bottom, base, null, Shader.TileMode.CLAMP)
        // brilho lima: cheio no canto superior direito, se espalhando em diagonal até sumir
        val alcance = maxOf(r.width() * 0.85f, r.height() * 1.1f)
        tintaLima.shader = android.graphics.RadialGradient(r.right, r.top, alcance,
            intArrayOf(limaCanto, limaMeio, limaMeio and 0x00FFFFFF), floatArrayOf(0f, 0.42f, 1f), Shader.TileMode.CLAMP)
    }

    override fun draw(c: Canvas) {
        if (r.isEmpty) return
        c.drawRoundRect(r, raio, raio, tintaBase)
        c.drawRoundRect(r, raio, raio, tintaLima)
        c.drawRoundRect(rDentro, raio - fio * 1.5f, raio - fio * 1.5f, tintaDentro)
        c.drawRoundRect(rFora, raio - fio / 2f, raio - fio / 2f, tintaFora)
    }

    override fun getOutline(outline: android.graphics.Outline) { outline.setRoundRect(bounds, raio) }
    override fun setAlpha(alpha: Int) {
        listOf(tintaBase, tintaLima, tintaFora, tintaDentro).forEach { it.alpha = alpha }; invalidateSelf()
    }
    override fun setColorFilter(cf: ColorFilter?) {
        listOf(tintaBase, tintaLima, tintaFora, tintaDentro).forEach { it.colorFilter = cf }; invalidateSelf()
    }
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/**
 * Trama de losangos (a textura do fundo dos ícones da coruja): duas famílias de
 * linhas finas cruzadas. No fundo da tela ela vai sumindo de cima para baixo.
 */
class Losangos(
    private val cor: Int, private val passo: Float, traco: Float,
    private val raio: Float = 0f, private val desvanece: Boolean = true
) : Drawable() {
    private val tinta = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = traco; color = cor }
    private val recorte = Path()
    private var linhas = FloatArray(0)
    /** Inclinação das linhas: losangos mais altos que largos, como no ícone. */
    private val k = 1.45f

    override fun onBoundsChange(b: Rect) {
        super.onBoundsChange(b)
        val w = b.width().toFloat(); val h = b.height().toFloat()
        if (w <= 0f || h <= 0f) return
        if (desvanece) {
            val a = cor ushr 24
            tinta.shader = LinearGradient(0f, b.top.toFloat(), 0f, b.bottom.toFloat(),
                intArrayOf(cor, (cor and 0x00FFFFFF) or ((a * 40 / 100) shl 24), (cor and 0x00FFFFFF) or ((a * 12 / 100) shl 24)),
                floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        }
        recorte.reset()
        if (raio > 0f) recorte.addRoundRect(RectF(b), raio, raio, Path.Direction.CW)
        // linhas que cruzam o retângulo inteiro, nas duas direções
        val l = ArrayList<Float>()
        val alcance = h / k
        var x = -alcance
        while (x < w + alcance) {
            l += b.left + x; l += b.top.toFloat(); l += b.left + x + alcance; l += b.bottom.toFloat()
            l += b.left + x; l += b.top.toFloat(); l += b.left + x - alcance; l += b.bottom.toFloat()
            x += passo
        }
        linhas = l.toFloatArray()
    }

    override fun draw(c: Canvas) {
        if (linhas.isEmpty()) return
        val salvo = c.save()
        if (raio > 0f) c.clipPath(recorte)
        c.drawLines(linhas, tinta)
        c.restoreToCount(salvo)
    }

    override fun setAlpha(alpha: Int) { tinta.alpha = alpha; invalidateSelf() }
    override fun setColorFilter(cf: ColorFilter?) { tinta.colorFilter = cf; invalidateSelf() }
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

object TemasVidro {
    private fun c(s: String) = Color.parseColor("#$s")

    /** Cores comuns de um tema escuro de vidro. */
    private fun escuro(
        destaque: Int, destaqueSuave: Int, sobre: Int, texto: Int, texto2: Int,
        nav: Int, miniatura: Int, cardIni: Int, cardFim: Int, ok: Int, erro: Int, alerta: Int
    ) = mapOf(
        R.color.mp_fundo to Color.TRANSPARENT,
        R.color.mp_superficie to 0x1FFFFFFF,
        R.color.mp_superficie2 to 0x2BFFFFFF,
        R.color.mp_linha to 0x29FFFFFF,
        R.color.mp_texto to texto, R.color.mp_texto2 to texto2,
        R.color.mp_destaque to destaque, R.color.mp_destaque_suave to destaqueSuave,
        R.color.mp_sobre_destaque to sobre,
        R.color.mp_ok to ok, R.color.mp_ok_suave to ((ok and 0x00FFFFFF) or 0x29000000),
        R.color.mp_erro to erro, R.color.mp_erro_suave to ((erro and 0x00FFFFFF) or 0x29000000),
        R.color.mp_alerta to alerta, R.color.mp_alerta_suave to ((alerta and 0x00FFFFFF) or 0x29000000),
        R.color.mp_nav to nav, R.color.mp_miniatura to miniatura,
        R.color.mp_card_inicio to cardIni, R.color.mp_card_fim to cardFim,
        R.color.mp_icone to destaque, R.color.mp_icone_fundo to destaqueSuave
    )

    /** Cores comuns de um tema claro de vidro (cartões de vidro branco sobre fundo colorido). */
    private fun claro(
        destaque: Int, texto: Int, texto2: Int, superficie2: Int, linha: Int,
        miniatura: Int, cardIni: Int, cardFim: Int, ok: Int, erro: Int, alerta: Int
    ) = mapOf(
        R.color.mp_fundo to Color.TRANSPARENT,
        R.color.mp_superficie to 0xB8FFFFFF.toInt(),
        R.color.mp_superficie2 to superficie2,
        R.color.mp_linha to linha,
        R.color.mp_texto to texto, R.color.mp_texto2 to texto2,
        R.color.mp_destaque to destaque, R.color.mp_destaque_suave to ((destaque and 0x00FFFFFF) or 0x24000000),
        R.color.mp_sobre_destaque to Color.WHITE,
        R.color.mp_ok to ok, R.color.mp_ok_suave to ((ok and 0x00FFFFFF) or 0x21000000),
        R.color.mp_erro to erro, R.color.mp_erro_suave to ((erro and 0x00FFFFFF) or 0x21000000),
        R.color.mp_alerta to alerta, R.color.mp_alerta_suave to ((alerta and 0x00FFFFFF) or 0x24000000),
        R.color.mp_nav to 0xEBFFFFFF.toInt(), R.color.mp_miniatura to miniatura,
        R.color.mp_card_inicio to cardIni, R.color.mp_card_fim to cardFim,
        R.color.mp_icone to destaque, R.color.mp_icone_fundo to ((destaque and 0x00FFFFFF) or 0x1F000000)
    )

    // vidro: reflexo de luz no alto, mais transparente embaixo
    private val VIDRO_ESCURO = intArrayOf(0x33FFFFFF, 0x1AFFFFFF, 0x0DFFFFFF)
    private val VIDRO_CLARO = intArrayOf(0xEBFFFFFF.toInt(), 0xC7FFFFFF.toInt(), 0xADFFFFFF.toInt())
    // vidro mais nítido do Azul Céu: branco mais opaco do alto a baixo, para o
    // cartão saltar sobre o fundo azul-claro (a borda branca cheia faz o contorno)
    private val VIDRO_AZUL_CEU = intArrayOf(0xF5FFFFFF.toInt(), 0xDEFFFFFF.toInt(), 0xC8FFFFFF.toInt())

    /** Conteúdo do cartão de destaque em cor forte: texto branco. */
    private val HEROI_BRANCO = Brilho.Heroi(
        texto = Color.WHITE, texto2 = 0xD9FFFFFF.toInt(),
        barra = Color.WHITE, trilho = 0x40FFFFFF,
        quadro = 0x29FFFFFF, quadroBorda = 0x47FFFFFF,
        icone = Color.WHITE, iconeFundo1 = 0x38FFFFFF, iconeFundo2 = 0x38FFFFFF
    )

    /** Safira — azul-noite e azul elétrico (escuro). */
    val SAFIRA = TemaVidro(
        escuro = true, estilo = R.style.Theme_MeuPlayer_T_Safira, estiloVideo = R.style.Theme_MeuPlayer_T_Safira_Video,
        solido = c("0B1020"), superficieSolida = c("1C2440"),
        cores = escuro(c("5B9BFF"), 0x335B9BFF, Color.WHITE, c("F2F5FC"), c("9DA9C2"),
            0xD9111832.toInt(), c("1C2438"), c("6AA2FF"), c("2F5BEA"), c("34D399"), c("F87171"), c("FBBF24")),
        base = intArrayOf(c("111A33"), c("0B1124"), c("070A16")),
        brilhos = listOf(
            TemaVidro.Luz(0x993B7BFF.toInt(), 0.95f, 0.0f, 0.58f),
            TemaVidro.Luz(0x6622D3EE, 0.0f, 0.86f, 0.50f),
            TemaVidro.Luz(0x4D2F5BEA, 0.05f, 0.22f, 0.36f),
            TemaVidro.Luz(0x1AFFFFFF, 0.80f, 0.92f, 0.26f)
        ),
        vidro = VIDRO_ESCURO, bordaVidro = 0x3DB8CCFF,
        destaque = intArrayOf(c("6AA6FF"), c("3D78F2"), c("2849C9")), bordaDestaque = 0x47FFFFFF,
        heroi = HEROI_BRANCO
    )

    /** Esmeralda — vidro branco sobre verde forte (claro). */
    val ESMERALDA = TemaVidro(
        escuro = false, estilo = R.style.Theme_MeuPlayer_T_Esmeralda, estiloVideo = R.style.Theme_MeuPlayer_T_Esmeralda_Video,
        solido = c("E4F5EC"), superficieSolida = Color.WHITE,
        cores = claro(c("087A56"), c("0F241B"), c("4B675A"), 0xCCE3F4EC.toInt(), 0x240A4D3A,
            c("D6EFE3"), c("34D399"), c("087A56"), c("059669"), c("C93A32"), c("A35F00")),
        base = intArrayOf(c("F1FBF6"), c("D6F2E5"), c("A6E2C8")),
        brilhos = listOf(
            TemaVidro.Luz(0xA610B981.toInt(), 0.0f, 1.0f, 0.62f),
            TemaVidro.Luz(0x8014B8A6.toInt(), 1.0f, 0.58f, 0.42f),
            TemaVidro.Luz(0x6634D399, 0.92f, 0.0f, 0.48f),
            TemaVidro.Luz(0x80FFFFFF.toInt(), 0.2f, 0.16f, 0.34f)
        ),
        vidro = VIDRO_CLARO, bordaVidro = 0xF2FFFFFF.toInt(),
        destaque = intArrayOf(c("1BB884"), c("0A9466"), c("066B4C")), bordaDestaque = 0x59FFFFFF,
        heroi = HEROI_BRANCO
    )

    /** Lavanda — vidro branco sobre lilás e azul-céu, destaque índigo (claro). */
    val LAVANDA = TemaVidro(
        escuro = false, estilo = R.style.Theme_MeuPlayer_T_Lavanda, estiloVideo = R.style.Theme_MeuPlayer_T_Lavanda_Video,
        solido = c("F0EEFE"), superficieSolida = Color.WHITE,
        cores = claro(c("5A48D8"), c("1D1933"), c("5F5980"), 0xCCECEAFC.toInt(), 0x243B2F9E,
            c("E6E3FA"), c("7B6BF0"), c("4B3BC9"), c("1D8752"), c("C73A2E"), c("A65F00")),
        base = intArrayOf(c("F8F7FF"), c("EAE7FD"), c("D7D1FA")),
        brilhos = listOf(
            TemaVidro.Luz(0x997B6BF0.toInt(), 1.0f, 0.0f, 0.58f),
            TemaVidro.Luz(0x7360A5FA, 0.0f, 0.92f, 0.52f),
            TemaVidro.Luz(0x4DA78BFA, 0.0f, 0.18f, 0.36f),
            TemaVidro.Luz(0x80FFFFFF.toInt(), 0.80f, 0.60f, 0.30f)
        ),
        vidro = VIDRO_CLARO, bordaVidro = 0xF2FFFFFF.toInt(),
        destaque = intArrayOf(c("8577F5"), c("5A48D8"), c("4033B5")), bordaDestaque = 0x59FFFFFF,
        heroi = HEROI_BRANCO
    )

    /** Estratégia Concursos — vidro branco sobre lilás e violeta, roxos do logotipo (claro). */
    val ESTRATEGIA = TemaVidro(
        escuro = false, estilo = R.style.Theme_MeuPlayer_T_Estrategia, estiloVideo = R.style.Theme_MeuPlayer_T_Estrategia_Video,
        solido = c("F2EFFF"), superficieSolida = Color.WHITE,
        cores = claro(c("5640C4"), c("1C1638"), c("625A85"), 0xCCEEEAFE.toInt(), 0x24402FA0,
            c("E7E1FC"), c("9C86F0"), c("4A3FBF"), c("1D8752"), c("C73A2E"), c("9A6400")),
        base = intArrayOf(c("FAF8FF"), c("EFEBFE"), c("DCD3FB")),
        brilhos = listOf(
            TemaVidro.Luz(0xA68C74DB.toInt(), 1.0f, 0.0f, 0.58f),
            TemaVidro.Luz(0x6B4A3FBF, 0.0f, 0.93f, 0.54f),
            TemaVidro.Luz(0x40BCA8FF, 0.0f, 0.18f, 0.34f),
            TemaVidro.Luz(0x8CFFFFFF.toInt(), 0.78f, 0.58f, 0.30f)
        ),
        vidro = VIDRO_CLARO, bordaVidro = 0xF2FFFFFF.toInt(),
        destaque = intArrayOf(c("A08AF2"), c("7A62E0"), c("4A3FBF")), bordaDestaque = 0x59FFFFFF,
        heroi = HEROI_BRANCO
    )

    /** Azul Céu — vidro branco nítido sobre céu claro, azul vivo do print (claro).
     *  O destaque de texto/ícone (#0060C2) é o azul amostrado (#0174E9) escurecido
     *  para ler bem sobre branco (contraste 6,1:1); o azul amostrado aparece
     *  no degradê do cartão de destaque e nos brilhos do fundo. */
    val AZUL_CEU = TemaVidro(
        escuro = false, estilo = R.style.Theme_MeuPlayer_T_AzulCeu, estiloVideo = R.style.Theme_MeuPlayer_T_AzulCeu_Video,
        solido = c("EAF4FF"), superficieSolida = Color.WHITE,
        cores = claro(c("0060C2"), c("0E1E33"), c("4A657F"), 0xCCE6F2FF.toInt(), 0x240A3D91,
            c("D9EBFF"), c("0174E9"), c("005CB8"), c("1D8752"), c("C73A2E"), c("A65F00")),
        base = intArrayOf(c("F4FAFF"), c("DCEEFF"), c("B9DCFF")),
        brilhos = listOf(
            TemaVidro.Luz(0xB30174E9.toInt(), 1.0f, 0.0f, 0.58f),
            TemaVidro.Luz(0x8056B8FF.toInt(), 0.0f, 0.92f, 0.52f),
            TemaVidro.Luz(0x4D2E9BFF, 0.0f, 0.18f, 0.36f),
            TemaVidro.Luz(0x8CFFFFFF.toInt(), 0.80f, 0.60f, 0.30f)
        ),
        vidro = VIDRO_AZUL_CEU, bordaVidro = 0xFFFFFFFF.toInt(),
        destaque = intArrayOf(c("2E9BFF"), c("0174E9"), c("005CB8")), bordaDestaque = 0x59FFFFFF,
        heroi = HEROI_BRANCO
    )

    /** Turquesa — vidro branco nítido sobre água clara, verde-azulado (claro).
     *  O destaque de texto/ícone (#0F766E) é um teal escuro que lê bem sobre
     *  branco; o turquesa vivo (#14B8A6) aparece no degradê do cartão de
     *  destaque e nos brilhos do fundo. Fica entre o Azul Céu (azul) e o
     *  Esmeralda (verde-folha): calmo para estudo longo. */
    val TURQUESA = TemaVidro(
        escuro = false, estilo = R.style.Theme_MeuPlayer_T_Turquesa, estiloVideo = R.style.Theme_MeuPlayer_T_Turquesa_Video,
        solido = c("E6F7F3"), superficieSolida = Color.WHITE,
        cores = claro(c("0F766E"), c("0F2A26"), c("4A6B66"), 0xCCD9F3EE.toInt(), 0x240F766E,
            c("C9EDE6"), c("14B8A6"), c("0F766E"), c("1D8752"), c("C73A2E"), c("A65F00")),
        base = intArrayOf(c("F2FBFA"), c("D9F3EE"), c("A8E6DC")),
        brilhos = listOf(
            TemaVidro.Luz(0xB314B8A6.toInt(), 1.0f, 0.0f, 0.58f),
            TemaVidro.Luz(0x8022D3EE.toInt(), 0.0f, 0.92f, 0.52f),
            TemaVidro.Luz(0x4D38BDF8, 0.0f, 0.18f, 0.36f),
            TemaVidro.Luz(0x8CFFFFFF.toInt(), 0.80f, 0.60f, 0.30f)
        ),
        vidro = VIDRO_AZUL_CEU, bordaVidro = 0xFFFFFFFF.toInt(),
        destaque = intArrayOf(c("14B8A6"), c("0F766E"), c("115E59")), bordaDestaque = 0x59FFFFFF,
        heroi = HEROI_BRANCO
    )


    /** Constância — fiel à imagem de metas (claro). Medido na imagem: o fundo é
     *  cinza-claro neutro (#E8E8EA no alto, #D8D8DA embaixo), sem verde; o verde-lima
     *  vive só dentro do cartão principal, num brilho suave no canto superior direito
     *  (#D8FCA2 no canto, #E4FCBA no meio, sumindo no branco); os cartões são branco
     *  quase opaco com fio fino; o texto é quase preto (#0C0C0C) e o secundário
     *  cinza (#666); o destaque é o preto (#0E0E10), e sobre ele vai o limão
     *  fluorescente (#B6FF3E), como a pílula "Constância" e o ícone da imagem;
     *  pílulas e trilhos em cinza bem claro (#ECECEA / #E7E7E5); a barra de baixo é
     *  vidro branco. O limão forte (#B6FF3E) é reservado para o que está ligado ou
     *  selecionado: botões ligados, aba aberta, item atual, interruptores. */
    private val LIMA = 0xFFB6FF3E.toInt()
    private val PRETO = 0xFF0E0E10.toInt()
    val CONSTANCIA = TemaVidro(
        escuro = false, estilo = R.style.Theme_MeuPlayer_T_Constancia, estiloVideo = R.style.Theme_MeuPlayer_T_Constancia_Video,
        solido = c("ECECEE"), superficieSolida = Color.WHITE,
        cores = claro(PRETO, c("0C0C0E"), c("66676B"), 0x10000000, 0x14000000,
            c("E9E9E7"), c("343A28"), c("0E0E10"), c("1D8752"), c("D23C50"), c("A65F00")) + mapOf(
            // pílulas suaves (selos, contadores, números, "Expandir tudo"): cinza bem claro,
            // como as pílulas da imagem; o limão forte fica só no que está ligado (ativo)
            R.color.mp_destaque_suave to 0x12000000,
            // texto e ícone sobre os botões pretos: o limão da pílula "Constância"
            R.color.mp_sobre_destaque to LIMA,
            // ícones como os botões redondos da imagem: preto sobre cinza bem claro
            R.color.mp_icone to c("141416"), R.color.mp_icone_fundo to 0x0F000000,
            R.color.mp_superficie to 0xF5FFFFFF.toInt(),
            R.color.mp_nav to 0xF0F3F3F1.toInt()
        ),
        base = intArrayOf(c("EDEDEF"), c("E5E5E7"), c("DADADC")),
        brilhos = listOf(
            // reflexo branco macio no alto (o "vidro" da tela), sem cor
            TemaVidro.Luz(0x99FFFFFF.toInt(), 0.12f, 0.0f, 0.55f),
            TemaVidro.Luz(0x4DFFFFFF, 0.95f, 0.35f, 0.40f)
        ),
        // cartões: branco quase opaco, sem verde (o lima fica no cartão principal, como na
        // imagem, e no limão forte do que está ligado)
        vidro = intArrayOf(0xFAFFFFFF.toInt(), 0xFAFEFEFD.toInt(), 0xFAFFFFFF.toInt(), 0xFAFFFFFF.toInt(), 0xFAF9F9F7.toInt()),
        bordaVidro = 0xFFFFFFFF.toInt(),
        direcaoVidro = GradientDrawable.Orientation.TR_BL,
        // cartão principal: branco descendo para o branco-gelo da imagem, reflexo branco por dentro
        destaque = intArrayOf(c("FFFFFF"), c("FAFAF8"), c("F2F3EC")), bordaDestaque = 0xFFFFFFFF.toInt(),
        limaDestaque = intArrayOf(0xFFD6FB9C.toInt(), 0xCCE2FCB8.toInt(), 0x1A000000),
        heroi = Brilho.Heroi(
            texto = c("0C0C0E"), texto2 = c("66676B"), barra = PRETO, trilho = 0x17000000,
            quadro = 0xB8FFFFFF.toInt(), quadroBorda = 0xFFFFFFFF.toInt(),
            icone = LIMA, iconeFundo1 = PRETO, iconeFundo2 = PRETO
        ),
        contornoLista = 0x14000000, contornoListaAtual = PRETO,
        // a aba aberta da barra de baixo e tudo que está ligado/selecionado: limão forte,
        // com preto por cima (botões ligados do player, item atual, tema escolhido, filtro)
        contornoNav = 0xFFFFFFFF.toInt(), indicadorNav = LIMA,
        ativo = LIMA, sobreAtivo = PRETO
    )

    /** Conteúdo do cartão de destaque nos temas da coruja: texto claro, ouro na barra e nos ícones. */
    private val HEROI_CORUJA = Brilho.Heroi(
        texto = 0xFFF6F1E3.toInt(), texto2 = 0xC2F6F1E3.toInt(),
        barra = 0xFFE5C068.toInt(), trilho = 0x2EFFFFFF,
        quadro = 0x12FFFFFF, quadroBorda = 0x40E5C068,
        icone = 0xFF091C32.toInt(), iconeFundo1 = 0xFFE5C068.toInt(), iconeFundo2 = 0xFFE5C068.toInt()
    )

    /** Ouro do ícone (amostrado: #EDCE82 no brilho, #C18B29 na sombra), em moldura. */
    private val OURO = intArrayOf(c("F3DA94"), c("D6A945"), c("A9761F"), c("E9C877"))
    /** Azul-marinho do ícone (#091C32), um pouco mais claro no alto. */
    private val MARINHO = intArrayOf(c("17375F"), c("0E2747"), c("08182C"))

    /** Coruja Noite — azul-marinho e ouro, das cores do ícone azul (escuro). */
    val CORUJA = TemaVidro(
        escuro = true, estilo = R.style.Theme_MeuPlayer_T_Coruja, estiloVideo = R.style.Theme_MeuPlayer_T_Coruja_Video,
        solido = c("091C32"), superficieSolida = c("12294A"),
        cores = escuro(c("E5C068"), c("1E3E68"), c("091C32"), c("F4F1E8"), c("A9B6C8"),
            0xF2102644.toInt(), c("17325A"), c("1F4373"), c("0C2240"), c("6BD6A0"), c("FF8A7A"), c("F2C14E")),
        base = intArrayOf(c("0F2645"), c("091C32"), c("061322")),
        brilhos = listOf(
            TemaVidro.Luz(0x3DE5C068, 1.0f, 0.0f, 0.55f),
            TemaVidro.Luz(0x662A5C9E, 0.0f, 0.9f, 0.6f),
            TemaVidro.Luz(0x1FFFFFFF, 0.15f, 0.08f, 0.32f)
        ),
        vidro = intArrayOf(0xE6163259.toInt(), 0xE0112A4C.toInt(), 0xDB0D2340.toInt()), bordaVidro = 0x24FFFFFF,
        destaque = MARINHO, bordaDestaque = 0x59E5C068,
        heroi = HEROI_CORUJA, molduraOuro = OURO, trama = 0x1FB8CCE8
    )

    /** Como o da coruja, com o ícone sobre o ouro em verde-floresta. */
    private val HEROI_FLORESTA = Brilho.Heroi(
        texto = 0xFFF6F1E3.toInt(), texto2 = 0xC2F6F1E3.toInt(),
        barra = 0xFFE5C068.toInt(), trilho = 0x2EFFFFFF,
        quadro = 0x12FFFFFF, quadroBorda = 0x40E5C068,
        icone = 0xFF0A2A1E.toInt(), iconeFundo1 = 0xFFE5C068.toInt(), iconeFundo2 = 0xFFE5C068.toInt()
    )

    /** Verde-floresta para o cartão de destaque (um pouco mais claro no alto), no lugar do azul-marinho. */
    private val FLORESTA = intArrayOf(c("1C5240"), c("113D2D"), c("0A2A1E"))

    /** Coruja Floresta — verde-floresta profundo e ouro, no mesmo estilo do Coruja Noite (escuro):
     *  moldura de ouro, trama de losangos e vidro esverdeado. */
    val CORUJA_VERDE = TemaVidro(
        escuro = true, estilo = R.style.Theme_MeuPlayer_T_CorujaVerde, estiloVideo = R.style.Theme_MeuPlayer_T_CorujaVerde_Video,
        solido = c("0A2A1E"), superficieSolida = c("113A2C"),
        cores = escuro(c("E5C068"), c("1E4A3B"), c("0A2A1E"), c("F4F1E8"), c("A8C2B5"),
            0xF20E3024.toInt(), c("164034"), c("1F5442"), c("0B2A20"), c("8EE3B6"), c("FF8A7A"), c("F2C14E")),
        base = intArrayOf(c("10392A"), c("0A2A1E"), c("061A12")),
        brilhos = listOf(
            TemaVidro.Luz(0x3DE5C068, 1.0f, 0.0f, 0.55f),
            TemaVidro.Luz(0x662B8A63, 0.0f, 0.9f, 0.6f),
            TemaVidro.Luz(0x1FFFFFFF, 0.15f, 0.08f, 0.32f)
        ),
        vidro = intArrayOf(0xE6154233.toInt(), 0xE010392C.toInt(), 0xDB0C3025.toInt()), bordaVidro = 0x24FFFFFF,
        destaque = FLORESTA, bordaDestaque = 0x59E5C068,
        heroi = HEROI_FLORESTA, molduraOuro = OURO, trama = 0x1FB8E8CC
    )

    /** Coruja Prata — prata e azul-marinho, com ouro, das cores do ícone cinza (claro). */
    val CORUJA_PRATA = TemaVidro(
        escuro = false, estilo = R.style.Theme_MeuPlayer_T_CorujaPrata, estiloVideo = R.style.Theme_MeuPlayer_T_CorujaPrata_Video,
        solido = c("E9ECF0"), superficieSolida = Color.WHITE,
        cores = claro(c("163A66"), c("0B1B30"), c("556275"), 0xCCE8EBEF.toInt(), 0x240B1B30,
            c("DDE2E8"), c("1F4373"), c("0C2240"), c("1D8752"), c("C73A2E"), c("9A6400")),
        base = intArrayOf(c("F6F7F9"), c("E4E7EB"), c("CBD1D8")),
        brilhos = listOf(
            TemaVidro.Luz(0x1AC18B29, 1.0f, 0.0f, 0.4f),
            TemaVidro.Luz(0x33163A66, 0.0f, 0.95f, 0.6f),
            TemaVidro.Luz(0xB3FFFFFF.toInt(), 0.2f, 0.12f, 0.38f)
        ),
        vidro = intArrayOf(0xFAFFFFFF.toInt(), 0xF0FFFFFF.toInt(), 0xE6FFFFFF.toInt()), bordaVidro = 0xFFFFFFFF.toInt(),
        destaque = MARINHO, bordaDestaque = 0x59E5C068,
        heroi = HEROI_CORUJA, molduraOuro = OURO, trama = 0x1A163A66
    )

    /** Limão das telas de referência (o ícone com o ✓ e o cartão "Regras"). */
    private val LIMAO = 0xFFBDF43B.toInt()

    /** Vidro Escuro — das telas de referência (Minimal Planner): fundo quase preto com
     *  manchas de cor macias e desfocadas nas bordas (oliva no alto à esquerda, roxo e azul
     *  à direita, marrom-avermelhado embaixo à esquerda); cartões de vidro fosco com borda
     *  fina clara em degradê e reflexo no alto ([VidroFosco]); barra de baixo de vidro de
     *  verdade, flutuante, com a aba aberta numa pílula de vidro mais clara ([VidroVivo]);
     *  botão principal branco com texto preto; texto branco forte e o secundário cinza;
     *  o limão aparece no cartão principal, no que está ligado e nos interruptores. */
    val VIDRO_FOSCO = TemaVidro(
        escuro = true, estilo = R.style.Theme_MeuPlayer_T_VidroEscuro, estiloVideo = R.style.Theme_MeuPlayer_T_VidroEscuro_Video,
        solido = c("0E0E10"), superficieSolida = c("1C1C20"),
        cores = escuro(c("F4F4F6"), 0x1FFFFFFF, c("0C0C0E"), c("F5F5F7"), c("9C9CA4"),
            0xD9141417.toInt(), c("1E1E22"), c("2A3317"), c("221C38"), c("7ED69A"), c("FF6F6F"), c("F5C451")) + mapOf(
            R.color.mp_superficie to 0x1AFFFFFF,
            R.color.mp_superficie2 to 0x24FFFFFF,
            R.color.mp_linha to 0x1CFFFFFF,
            // ícones brancos sobre o vidro redondo, como os botões do cabeçalho da referência
            R.color.mp_icone to c("F4F4F6"), R.color.mp_icone_fundo to 0x1AFFFFFF
        ),
        base = intArrayOf(c("141416"), c("0C0C0E"), c("09090B")),
        brilhos = listOf(
            TemaVidro.Luz(0x995C7A22.toInt(), 0.0f, 0.06f, 0.48f),     // oliva, alto à esquerda
            TemaVidro.Luz(0x8C5B43B8.toInt(), 1.0f, 0.20f, 0.46f),     // roxo, à direita
            TemaVidro.Luz(0x66334FA0, 1.0f, 0.72f, 0.42f),             // azul, embaixo à direita
            TemaVidro.Luz(0x8C6E3328.toInt(), 0.0f, 0.82f, 0.46f),     // marrom-avermelhado, embaixo à esquerda
            TemaVidro.Luz(0x14FFFFFF, 0.5f, 0.0f, 0.30f)               // luz branca bem leve no alto
        ),
        // vidro fosco: um pouco mais claro no alto, mais transparente embaixo
        vidro = intArrayOf(0x24FFFFFF, 0x17FFFFFF, 0x12FFFFFF), bordaVidro = 0x29FFFFFF,
        // cartão principal: vidro um pouco mais claro, com o brilho limão no canto (como "Regras")
        destaque = intArrayOf(0x2BFFFFFF, 0x1AFFFFFF, 0x12FFFFFF), bordaDestaque = 0x52FFFFFF,
        heroi = Brilho.Heroi(
            texto = 0xFFF6F6F7.toInt(), texto2 = 0xB8F6F6F7.toInt(), barra = LIMAO, trilho = 0x24FFFFFF,
            quadro = 0x17FFFFFF, quadroBorda = 0x29FFFFFF,
            icone = 0xFF0C0C0E.toInt(), iconeFundo1 = LIMAO, iconeFundo2 = 0xFFF4A9C0.toInt()
        ),
        contornoLista = 0x1FFFFFFF, contornoListaAtual = 0xD9BDF43B.toInt(),
        indicadorNav = 0x29FFFFFF,
        // ligado/selecionado: véu limão (o texto branco continua legível) e o limão cheio por cima
        ativo = 0x3DBDF43B, sobreAtivo = LIMAO,
        fosco = TemaVidro.Fosco(
            bordaAlto = 0x4DFFFFFF, bordaBaixo = 0x1FFFFFFF, reflexo = 0x14FFFFFF,
            bordaDestaqueAlto = 0x6BFFFFFF, bordaDestaqueBaixo = 0x24FFFFFF,
            luzesDestaque = listOf(
                VidroFosco.Luz(0x8C9BD62A.toInt(), 1.02f, -0.06f, 0.95f),
                VidroFosco.Luz(0x2E735CD6, -0.05f, 1.08f, 0.60f)
            )
        ),
        vidroVivo = true
    )

    /** Menta suave do Vidro Premium (a barra de progresso da referência): usada com moderação. */
    private val MENTA = 0xFFA6E68C.toInt()

    /**
     * Vidro Premium — vidro lapidado sobre azul-petróleo profundo (referência "estudos"):
     * fundo em degradê de azul-noite com luzes desfocadas (azul-celeste no alto, um coral
     * bem discreto à esquerda, aço claro embaixo); cartões de vidro fosco levemente
     * azulados, borda fina iluminada no alto que some embaixo, reflexo quase imperceptível;
     * texto branco-gelo e o secundário aço; a menta aparece só no progresso, no que está
     * ligado e nos interruptores; botão principal branco-gelo com texto azul-noite. O
     * equilíbrio vem do contraste e da luz, não da quantidade de desfoque.
     */
    val PREMIUM = TemaVidro(
        escuro = true, estilo = R.style.Theme_MeuPlayer_T_Premium, estiloVideo = R.style.Theme_MeuPlayer_T_Premium_Video,
        solido = c("0B1E2C"), superficieSolida = c("16293A"),
        cores = escuro(c("EEF4F9"), 0x1FEEF4F9, c("0B1C2A"), c("F2F6FA"), c("A7B6C4"),
            0xD90D2131.toInt(), c("17293A"), c("1B3A52"), c("10263A"), c("8EDBA8"), c("FF8A80"), c("F2C46B")) + mapOf(
            // vidro um pouco azulado (do fundo), com transparência calibrada para o texto ler bem
            R.color.mp_superficie to 0x1CD6E6F2,
            R.color.mp_superficie2 to 0x29D6E6F2,
            R.color.mp_linha to 0x1FD6E6F2,
            R.color.mp_icone to c("EEF4F9"), R.color.mp_icone_fundo to 0x1CD6E6F2
        ),
        // azul-noite: mais claro e azulado no alto, quase petróleo embaixo
        base = intArrayOf(c("123247"), c("0C2436"), c("081A28")),
        brilhos = listOf(
            TemaVidro.Luz(0x8C1F78B8.toInt(), 0.12f, 0.02f, 0.55f),     // azul-celeste, alto à esquerda
            TemaVidro.Luz(0x59176C8F, 1.0f, 0.30f, 0.50f),             // petróleo, à direita
            TemaVidro.Luz(0x33C9605A, 0.0f, 0.42f, 0.34f),             // coral bem discreto, à esquerda
            TemaVidro.Luz(0x4D7FA3BD, 0.05f, 0.88f, 0.48f),            // aço claro, embaixo à esquerda
            TemaVidro.Luz(0x33175A80, 0.95f, 0.95f, 0.45f),            // azul fundo, embaixo à direita
            TemaVidro.Luz(0x12FFFFFF, 0.5f, 0.0f, 0.32f)               // luz branca levíssima no alto
        ),
        // vidro fosco azulado: mais claro no alto (a luz vem de cima), mais transparente embaixo
        vidro = intArrayOf(0x2ED9E8F5, 0x1FC8DCEC, 0x17B8D0E4), bordaVidro = 0x33FFFFFF,
        // cartão principal: o vidro mais "presente" da tela (hierarquia), com a luz menta no canto
        destaque = intArrayOf(0x38E2EEF8, 0x26CFE1F0, 0x1CBCD3E6), bordaDestaque = 0x59FFFFFF,
        heroi = Brilho.Heroi(
            texto = 0xFFF2F6FA.toInt(), texto2 = 0xB8E6EEF5.toInt(), barra = MENTA, trilho = 0x29D6E6F2,
            quadro = 0x1AD6E6F2, quadroBorda = 0x2EFFFFFF,
            icone = 0xFF0B1C2A.toInt(), iconeFundo1 = MENTA, iconeFundo2 = 0xFFF2A49C.toInt()
        ),
        contornoLista = 0x1FD6E6F2, contornoListaAtual = 0xCCA6E68C.toInt(),
        indicadorNav = 0x2ED6E6F2,
        ativo = 0x38A6E68C, sobreAtivo = MENTA,
        fosco = TemaVidro.Fosco(
            // borda lapidada: fio de luz no alto que some embaixo; reflexo quase imperceptível
            bordaAlto = 0x66FFFFFF, bordaBaixo = 0x14FFFFFF, reflexo = 0x12FFFFFF,
            bordaDestaqueAlto = 0x80FFFFFF.toInt(), bordaDestaqueBaixo = 0x1FFFFFFF,
            luzesDestaque = listOf(
                VidroFosco.Luz(0x59A6E68C, 1.02f, -0.06f, 0.90f),        // menta, canto de cima à direita
                VidroFosco.Luz(0x403C8FD0, -0.05f, 1.08f, 0.65f)         // azul-celeste, embaixo à esquerda
            )
        ),
        vidroVivo = true,
        coresVidroVivo = Brilho.CoresVidroVivo(
            tinta = intArrayOf(0x99183247.toInt(), 0x8C10273A.toInt(), 0x990C2030.toInt()),
            lisa = intArrayOf(0xF01A3448.toInt(), 0xEB12293B.toInt(), 0xF00D2131.toInt()),
            tintaPainel = intArrayOf(0xB3183247.toInt(), 0xA610273A.toInt(), 0xB30C2030.toInt()),
            lisaPainel = intArrayOf(0xF51A3448.toInt(), 0xF212293B.toInt(), 0xF50D2131.toInt()),
            bordaAlto = 0x5CFFFFFF, bordaBaixo = 0x14FFFFFF, reflexo = 0x14FFFFFF,
            // pílula: vidro aço quase sólido, mais claro no alto
            pilula = intArrayOf(0xF0355269.toInt(), 0xF0284459.toInt(), 0xF0213A4E.toInt()),
            pilulaBorda = intArrayOf(0x73FFFFFF, 0x1FFFFFFF, 0x12FFFFFF)
        )
    )

    /**
     * Vidro Royal — Premium Royal Blue Glass, claro: branco cristalino predominante e o azul
     * royal como personalidade. Fundo branco-gelo com luz difusa e nuances azuladas quase
     * imperceptíveis; cartões de vidro branco fosco com fio de luz branca no alto e borda
     * azulada embaixo; o cartão principal é o único em azul royal (com brilho branco no
     * canto e azul cristal embaixo), o resto é vidro; barra de baixo de vidro de verdade
     * branco, com a aba aberta numa pílula azul-cristal e o ícone em azul royal.
     * Textos em azul-marinho (contraste alto); o royal #4169E1 em textos/ícones (4,9:1 no branco).
     */
    val ROYAL = TemaVidro(
        escuro = false, estilo = R.style.Theme_MeuPlayer_T_Royal, estiloVideo = R.style.Theme_MeuPlayer_T_Royal_Video,
        solido = c("F5F8FD"), superficieSolida = Color.WHITE,
        cores = claro(c("4169E1"), c("10244A"), c("566A88"), 0xCCE5EFFB.toInt(), 0x24183A78,
            c("DCE9F9"), c("4169E1"), c("2854B8"), c("1D8752"), c("C73A2E"), c("A65F00")) + mapOf(
            R.color.mp_superficie to 0xBFFFFFFF.toInt(),
            R.color.mp_nav to 0xEBFFFFFF.toInt()
        ),
        // branco-gelo em cima, cinza-azulado e azul-névoa embaixo: quase imperceptível
        base = intArrayOf(c("F7FAFE"), c("EDF2F8"), c("E5EFFB")),
        brilhos = listOf(
            TemaVidro.Luz(0xE6FFFFFF.toInt(), 0.22f, 0.0f, 0.45f),     // luz branca difusa, alto
            TemaVidro.Luz(0x2E4169E1, 1.0f, 0.10f, 0.50f),             // royal bem leve, alto à direita
            TemaVidro.Luz(0x59A9C8EF, 0.0f, 0.62f, 0.50f),             // azul suave, à esquerda
            TemaVidro.Luz(0x40C9DDF7, 1.0f, 0.95f, 0.55f),             // azul translúcido, embaixo à direita
            TemaVidro.Luz(0x99FFFFFF.toInt(), 0.75f, 0.55f, 0.30f)     // reflexo branco no meio
        ),
        // vidro branco fosco: quase opaco no alto (onde bate a luz), mais translúcido embaixo
        // bolhas de vidro esmaecidas: royal grande saindo do alto à direita, verde-água à
        // esquerda, pêssego embaixo à direita, lavanda e um royal pequeno de acompanhamento
        bolhas = listOf(
            BolhasDeVidro.Bolha(0x404169E1, 0.98f, 0.10f, 0.25f),
            BolhasDeVidro.Bolha(0x3D5CC7B0, -0.02f, 0.52f, 0.23f),
            BolhasDeVidro.Bolha(0x3DFFA98A, 1.0f, 0.90f, 0.20f),
            BolhasDeVidro.Bolha(0x339C8CF0.toInt(), 0.80f, 0.44f, 0.075f),
            BolhasDeVidro.Bolha(0x2E4169E1, 0.20f, 0.83f, 0.06f)
        ),
        vidro = intArrayOf(0xEBFFFFFF.toInt(), 0xCCFFFFFF.toInt(), 0xB8FFFFFF.toInt()), bordaVidro = 0xFFFFFFFF.toInt(),
        // cartão principal em azul royal, com um degradê muito discreto
        destaque = intArrayOf(c("4E76E8"), c("4169E1"), c("2E5AC6")), bordaDestaque = 0x66FFFFFF,
        heroi = Brilho.Heroi(
            texto = Color.WHITE, texto2 = 0xDBFFFFFF.toInt(),
            barra = Color.WHITE, trilho = 0x40FFFFFF,
            quadro = 0x24FFFFFF, quadroBorda = 0x40FFFFFF,
            icone = c("2854B8"), iconeFundo1 = Color.WHITE, iconeFundo2 = c("DCE9F9")
        ),
        contornoLista = 0x29A9C8EF, contornoListaAtual = 0xCC4169E1.toInt(),
        indicadorNav = c("DCE9F9"),
        ativo = 0x244169E1, sobreAtivo = c("4169E1"),
        fosco = TemaVidro.Fosco(
            // fio de luz branca no alto; embaixo a borda fica azulada (vidro sobre azul-névoa)
            bordaAlto = 0xFFFFFFFF.toInt(), bordaBaixo = 0x4DA9C8EF, reflexo = 0x59FFFFFF,
            bordaDestaqueAlto = 0x99FFFFFF.toInt(), bordaDestaqueBaixo = 0x332854B8,
            luzesDestaque = listOf(
                VidroFosco.Luz(0x52FFFFFF, 1.02f, -0.08f, 0.85f),        // brilho branco, canto de cima à direita
                VidroFosco.Luz(0x40A9C8EF, -0.05f, 1.08f, 0.70f)         // azul cristal, embaixo à esquerda
            )
        ),
        vidroVivo = true,
        coresVidroVivo = Brilho.CoresVidroVivo(
            tinta = intArrayOf(0xC7FFFFFF.toInt(), 0xB8F5F8FD.toInt(), 0xC7EDF2F8.toInt()),
            lisa = intArrayOf(0xF7FFFFFF.toInt(), 0xF5F8FBFE.toInt(), 0xF7F1F5FA.toInt()),
            tintaPainel = intArrayOf(0xD9FFFFFF.toInt(), 0xCCF5F8FD.toInt(), 0xD9EDF2F8.toInt()),
            lisaPainel = intArrayOf(0xFAFFFFFF.toInt(), 0xF7F8FBFE.toInt(), 0xFAF1F5FA.toInt()),
            bordaAlto = 0xFFFFFFFF.toInt(), bordaBaixo = 0x4DA9C8EF, reflexo = 0x4DFFFFFF,
            // pílula azul-cristal, quase sólida, com fio branco no alto
            pilula = intArrayOf(0xFAE5EFFB.toInt(), 0xFADCE9F9.toInt(), 0xFAD0E2F8.toInt()),
            pilulaBorda = intArrayOf(0xFFFFFFFF.toInt(), 0x4DA9C8EF, 0x66A9C8EF)
        )
    )

    /**
     * Vidro Profundo — o vidro com profundidade do app Carteira (escuro): lâminas grossas de grafite com a borda de
     * baixo verde, como a de um vidro de verdade, rebaixos cavados nelas e botões em relevo. O que está ligado e o
     * progresso são limão; a aba aberta e o botão principal, brancos. As luzes verdes ficam paradas na tela, atrás de
     * tudo, e o brilho dos cartões muda quando a lista rola. As peças são desenhadas em [VidroProfundo].
     */
    val PROFUNDO = TemaVidro(
        escuro = true, estilo = R.style.Theme_MeuPlayer_T_Profundo, estiloVideo = R.style.Theme_MeuPlayer_T_Profundo_Video,
        solido = c("101113"), superficieSolida = c("1E2024"),
        cores = escuro(c("C2F23C"), 0x24C2F23C, c("131416"), c("F4F4F5"), c("AEB0B8"),
            0xF0191A1D.toInt(), c("1B1D21"), c("1D3B30"), c("101417"), c("5EDB8A"), c("FF7A7A"), c("F5B544")) + mapOf(
            R.color.mp_superficie to 0x14FFFFFF, R.color.mp_superficie2 to 0x1AFFFFFF, R.color.mp_linha to 0x1FFFFFFF,
            R.color.mp_icone_fundo to 0x52000000
        ),
        // (o fundo e os cartões vêm de VidroProfundo; estas cores só valem se algo pedir o desenho comum)
        base = intArrayOf(c("141518"), c("101113"), c("0C0D0F")), brilhos = emptyList(),
        vidro = intArrayOf(c("24252A"), c("1E1F23"), c("18191C")), bordaVidro = 0x24FFFFFF,
        destaque = intArrayOf(c("24252A"), c("1E1F23"), c("18191C")), bordaDestaque = 0x24FFFFFF,
        heroi = Brilho.Heroi(
            texto = c("F4F4F5"), texto2 = c("AEB0B8"), barra = c("C2F23C"), trilho = 0x73000000,
            quadro = 0x4D000000, quadroBorda = 0x14FFFFFF,
            icone = c("131416"), iconeFundo1 = c("C2F23C"), iconeFundo2 = c("F4F4F5")
        ),
        ativo = 0x24C2F23C, sobreAtivo = c("C2F23C"),
        vidroVivo = true, profundo = true
    )

    /**
     * Vidro Profundo Claro — o mesmo vidro, na versão clara do app Carteira e um pouco mais polido: lâminas brancas de
     * beirada esverdeada sobre um cinza bem clarinho, com as luzes verdes e azuladas da cena. O botão principal é preto; o
     * que está ligado, limão com o ícone escuro; nos textos, um verde mais fechado (o limão não se lê no branco).
     */
    val PROFUNDO_CLARO = TemaVidro(
        escuro = false, estilo = R.style.Theme_MeuPlayer_T_ProfundoClaro, estiloVideo = R.style.Theme_MeuPlayer_T_ProfundoClaro_Video,
        solido = c("EBEEEE"), superficieSolida = c("F8FBFA"),
        cores = claro(c("4D7C0F"), c("121316"), c("5F636C"), 0x120B2A1C, 0x1A0B2A1C, c("E2EBE7"), c("24493A"), c("121B1C"), c("15803D"), c("DC2626"), c("B45309")) + mapOf(
            R.color.mp_icone_fundo to 0x140B2A1C, R.color.mp_destaque_suave to 0x2E7DB51B
        ),
        // (o fundo e os cartões vêm de VidroProfundo; estas cores só valem se algo pedir o desenho comum)
        base = intArrayOf(c("F0F1F2"), c("EBEEEE"), c("E5E8E9")), brilhos = emptyList(),
        vidro = intArrayOf(c("FFFFFF"), c("FBFDFC"), c("F4F8F6")), bordaVidro = 0x1F0B2A1C,
        destaque = intArrayOf(c("FFFFFF"), c("FBFDFC"), c("F4F8F6")), bordaDestaque = 0x1F0B2A1C,
        heroi = Brilho.Heroi(
            texto = c("121316"), texto2 = c("5F636C"), barra = c("4D7C0F"), trilho = 0x240B2A1C,
            quadro = 0x120B2A1C, quadroBorda = 0x1A0B2A1C,
            icone = c("131416"), iconeFundo1 = c("C2F23C"), iconeFundo2 = c("1B1C20")
        ),
        ativo = 0x3D8CC224, sobreAtivo = c("4D7C0F"),
        vidroVivo = true, profundo = true
    )

    fun de(id: Int): TemaVidro = when (id) {
        App.TEMA_PROFUNDO -> PROFUNDO
        App.TEMA_PROFUNDO_CLARO -> PROFUNDO_CLARO
        App.TEMA_ROYAL -> ROYAL
        App.TEMA_PREMIUM -> PREMIUM
        App.TEMA_VIDRO_ESCURO -> VIDRO_FOSCO
        App.TEMA_CORUJA -> CORUJA
        App.TEMA_CORUJA_PRATA -> CORUJA_PRATA
        App.TEMA_CORUJA_VERDE -> CORUJA_VERDE
        App.TEMA_ESTRATEGIA -> ESTRATEGIA
        App.TEMA_AZUL_CEU -> AZUL_CEU
        App.TEMA_TURQUESA -> TURQUESA
        App.TEMA_CONSTANCIA -> CONSTANCIA
        App.TEMA_SAFIRA -> SAFIRA
        App.TEMA_ESMERALDA -> ESMERALDA
        else -> LAVANDA
    }
}
