package com.meuapp.player

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.Resources
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.LinearLayout
import com.meuapp.player.ContasVidro.Tipo
import org.xmlpull.v1.XmlPullParser
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/*
 * Tema Vidro Profundo: as vistas prontas (anel, tubo, cartão com linhas), o fundo da barra de baixo e do menu, e as
 * peças usadas pelos estilos (botões, interruptores e menus, em res/drawable/vidro_*.xml).
 */

/** Círculo de progresso: trilho cavado no vidro e um gel aceso até onde foi, com o brilho escapando em volta. */
internal class AnelVidro(ctx: Context, private val traco: Float = 6f, private val gel: Float = 4f, cor: Int = VidroProfundo.LIMAO) : View(ctx) {

    private val dens = resources.displayMetrics.density
    private val claro = VidroProfundo.claro
    private var fracao = 0f
    private var animador: ValueAnimator? = null
    var cor = VidroProfundo.gel(cor) or 0xFF000000.toInt()
        set(v) { field = VidroProfundo.gel(v) or 0xFF000000.toInt(); tintaDe = 0; invalidate() }

    private val arco = RectF()
    private val tinta = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    // (no claro não dá para somar luz ao branco: em volta do gel fica um halo da cor dele, mais fraco)
    private val brilho = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; if (!claro) xfermode = VidroProfundo.SOMA }
    private var tintaDe = 0

    // o brilho em volta: sete traços cada vez mais largos e mais fracos, somados
    private val meia = gel / 2f
    private val larguras = FloatArray(FIOS) { gel + 2f * (0.35f + it * (meia * 2.3f - 0.35f) / FIOS) }
    private val forcas = IntArray(FIOS) { i ->
        fun d(n: Int) = 0.35f + n * (meia * 2.3f - 0.35f) / FIOS
        val dentro = halo(if (i > 0) (d(i) + d(i - 1)) / 2f else d(0) * 0.6f)
        ((dentro - halo((d(i) + d(i + 1)) / 2f)) * 255f).roundToInt().coerceAtLeast(1)
    }
    private fun halo(d: Float) = (if (claro) 0.27f else 0.46f) * exp(-d / (meia * 0.9f)) * ContasVidro.suave(meia * 2.3f, meia * 0.3f, d)

    /** Leva o progresso até [f] (0 a 1), enchendo aos poucos se [animar]. */
    fun definir(f: Float, animar: Boolean = false, atraso: Long = 0) {
        animador?.cancel()
        val alvo = f.coerceIn(0f, 1f)
        if (!animar || alvo == fracao) { fracao = alvo; invalidate(); return }
        animador = ValueAnimator.ofFloat(fracao, alvo).apply {
            duration = 750; startDelay = atraso; interpolator = DecelerateInterpolator(1.8f)
            addUpdateListener { fracao = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onDetachedFromWindow() { animador?.end(); super.onDetachedFromWindow() }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        VidroProfundo.vaiPrecisarAnel(min(w, h) - 2 * folga(dens), traco, gel, dens, cor, claro)
    }

    override fun onDraw(c: Canvas) {
        val f = folga(dens)
        val t = min(width, height) - 2 * f
        if (t <= 0) return
        c.translate(f.toFloat(), f.toFloat())
        VidroProfundo.anel(t, traco, dens, claro)?.let { c.drawBitmap(it, 0f, 0f, VidroProfundo.copia) }
        if (fracao <= 0f) return
        val r = t / 2f - traco * dens / 2f - 1f
        if (r <= 0f) return
        arco.set(t / 2f - r, t / 2f - r, t / 2f + r, t / 2f + r)
        // as pontas são redondas: o arco começa um pouco depois e para um pouco antes
        val folga = Math.toDegrees((meia * dens / r).toDouble()).toFloat()
        var ini = -90f; var varre = 360f * fracao
        if (fracao < 1f) { ini += folga; varre = max(0.1f, varre - 2f * folga) }
        for (i in 0 until FIOS) {
            brilho.strokeWidth = larguras[i] * dens
            brilho.color = (cor and 0x00FFFFFF) or (forcas[i] shl 24)
            c.drawArc(arco, ini, varre, false, brilho)
        }
        if (tintaDe != t) {
            // o gel inteiro, na mesma volta do trilho; o arco mostra só o pedaço que já foi
            val b = VidroProfundo.anelGel(t, traco, gel, dens, cor, claro) ?: return
            tinta.shader = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP); tintaDe = t
        }
        tinta.strokeWidth = gel * dens
        c.drawArc(arco, ini, varre, false, tinta)
    }

    companion object {
        private const val FIOS = 7
        /** Espaço em volta do anel, dentro da vista: o brilho do gel passa um pouco da faixa (ver [Ui.lugarAnel]). */
        internal fun folga(dens: Float) = (3f * dens).roundToInt()
    }
}

/** Barra de progresso: tubo cavado no vidro com o gel dentro. */
internal class TuboVidro(ctx: Context, cor: Int = VidroProfundo.LIMAO) : View(ctx) {

    private val dens = resources.displayMetrics.density
    private val tubo = PecaVidro(dens, Tipo.POCO, 40f, 0, 0f, 7f, 1f)
    private val gel = PecaVidro(dens, Tipo.GEMA, 40f, VidroProfundo.gel(cor) or 0xFF000000.toInt(), 0f, 3.6f, 1f)
    private var fracao = 0f
    private var animador: ValueAnimator? = null

    fun definir(f: Float, animar: Boolean = false, atraso: Long = 0) {
        animador?.cancel()
        val alvo = f.coerceIn(0f, 1f)
        if (!animar || alvo == fracao) { fracao = alvo; invalidate(); return }
        animador = ValueAnimator.ofFloat(fracao, alvo).apply {
            duration = 750; startDelay = atraso; interpolator = DecelerateInterpolator(1.8f)
            addUpdateListener { fracao = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onDetachedFromWindow() { animador?.end(); super.onDetachedFromWindow() }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(getDefaultSize(suggestedMinimumWidth, w),
        if (MeasureSpec.getMode(h) == MeasureSpec.EXACTLY) MeasureSpec.getSize(h) else (ALTURA * dens).roundToInt())

    override fun onDraw(c: Canvas) {
        if (width <= 0 || height <= 0) return
        tubo.setBounds(0, 0, width, height); tubo.draw(c)
        if (fracao <= 0f) return
        val m = (1.5f * dens).roundToInt()
        val a = height - 2 * m
        if (a <= 0) return
        // o brilho do gel passa um pouco da faixa: aqui a própria vista é o limite, e ele fica dentro do tubo
        gel.setBounds(m, m, m + max(a, ((width - 2 * m) * fracao).roundToInt()), height - m); gel.draw(c)
    }

    companion object { const val ALTURA = 11f }
}

/**
 * Cartão com linhas dentro. Nos outros temas o corte nos cantos é do próprio Android (clipToOutline), que cortaria
 * também a grossura e a sombra da placa: aqui só o que está dentro dele é cortado.
 */
internal class CaixaCartao(ctx: Context) : LinearLayout(ctx) {
    private val forma = Path()
    private val r = RectF()

    override fun dispatchDraw(c: Canvas) {
        val p = background as? PlacaVidro
        if (p == null || width <= 0) { super.dispatchDraw(c); return }
        val raio = min(p.cornerRadius, min(width, height) / 2f)
        forma.rewind()
        r.set(0f, 0f, width.toFloat(), height.toFloat())
        forma.addRoundRect(r, raio, raio, Path.Direction.CW)
        val s = c.save()
        c.clipPath(forma)
        super.dispatchDraw(c)
        c.restoreToCount(s)
    }
}

/** Filtro em pílula: lâmina de vidro; o escolhido vira uma peça cheia (branca, ou preta no claro). */
internal class ChipVidro(ctx: Context) : com.google.android.material.chip.Chip(ctx) {
    private val dens = resources.displayMetrics.density
    private val solto = PecaVidro(dens, Tipo.BOTAO, 17f, VidroProfundo.vidroBotao(VidroProfundo.claro), 2.5f, 5f, 0.7f)
    private val escolhido = PecaVidro(dens, Tipo.GEMA, 17f, VidroProfundo.PRINCIPAL, 2.5f, 7f, 0.8f)

    /** Tira o desenho do Material (chamar depois de definir cores e contorno). */
    fun vestir() {
        val nada = android.content.res.ColorStateList.valueOf(0)
        chipBackgroundColor = nada; chipStrokeWidth = 0f; rippleColor = nada
        setTextColor(android.content.res.ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(VidroProfundo.sobre(VidroProfundo.PRINCIPAL), Ui.cor(context, R.color.mp_texto))))
        solto.callback = this; escolhido.callback = this
    }

    override fun onDraw(c: Canvas) {
        val h = min(height, (34f * dens).roundToInt()); val t = (height - h) / 2
        (if (isChecked) escolhido else solto).let { it.setBounds(0, t, width, t + h); it.draw(c) }
        super.onDraw(c)
    }
}

/**
 * Tela que rola: no Vidro Profundo os cartões somem numa névoa curta ao chegar no alto e no pé da tela, em vez de um corte
 * reto. [alto] = false quando a lista começa encostada no vídeo, que já a corta. Nos outros temas é a rolagem de sempre.
 */
internal class RolagemVidro(ctx: Context, private val alto: Boolean = true) : android.widget.ScrollView(ctx) {
    private val nevoa = VidroProfundo.ligado
    init { if (nevoa) { isVerticalFadingEdgeEnabled = true; setFadingEdgeLength(Ui.dp(ctx, NEVOA)) } }
    override fun getTopFadingEdgeStrength() = if (nevoa && !alto) 0f else super.getTopFadingEdgeStrength()
}

/** O mesmo, para as listas longas (que sozinhas acendem e apagam a névoa de uma vez, no fim da rolagem). */
internal class ListaVidro(ctx: Context) : androidx.recyclerview.widget.RecyclerView(ctx) {
    private val nevoa = VidroProfundo.ligado
    init { if (nevoa) { isVerticalFadingEdgeEnabled = true; setFadingEdgeLength(Ui.dp(ctx, NEVOA)) } }

    override fun getTopFadingEdgeStrength() = if (!nevoa) super.getTopFadingEdgeStrength() else quanto(computeVerticalScrollOffset())
    override fun getBottomFadingEdgeStrength() = if (!nevoa) super.getBottomFadingEdgeStrength()
        else quanto(computeVerticalScrollRange() - computeVerticalScrollExtent() - computeVerticalScrollOffset())

    /** Quanto da névoa aparece, faltando [falta] pontos para a ponta da lista. */
    private fun quanto(falta: Int) = (falta / max(verticalFadingEdgeLength, 1).toFloat()).coerceIn(0f, 1f)

    // quando a lista corre por baixo da própria folga, a névoa vai até a beirada da vista, e não até onde a folga começa
    override fun isPaddingOffsetRequired() = nevoa && !clipToPadding
    override fun getLeftPaddingOffset() = -paddingLeft
    override fun getRightPaddingOffset() = paddingRight
    override fun getTopPaddingOffset() = -paddingTop
    override fun getBottomPaddingOffset() = paddingBottom
}

private const val NEVOA = 20f

/** Fila que anda de lado e acaba no meio da tela: no Vidro Profundo as peças somem nas pontas, com a sombra delas junto (ela cai para fora da fila). */
internal class FilaVidro(ctx: Context) : android.widget.HorizontalScrollView(ctx) {
    private val nevoa = VidroProfundo.ligado
    private val folga = Ui.dp(ctx, 28f)
    init {
        isHorizontalScrollBarEnabled = false
        if (nevoa) { isHorizontalFadingEdgeEnabled = true; setFadingEdgeLength(Ui.dp(ctx, 24f)) }
    }
    override fun isPaddingOffsetRequired() = nevoa
    override fun getTopPaddingOffset() = -folga
    override fun getBottomPaddingOffset() = folga
}

/**
 * O fim da lista some no cenário antes de passar por baixo da barra, como no app Carteira: nada aparece cortado embaixo
 * dela. É o próprio fundo da tela, que vai aparecendo por cima do conteúdo; some junto com a barra.
 */
internal class NevoaVidro(ctx: Context) : View(ctx) {
    private val cenario = CenaVidro(ctx).also { it.callback = this }
    private val mascara = Paint().apply { xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN) }
    private val lugar = Lugar()

    // Só muda se a luz ou a própria vista andar: fica pronta numa imagem pequena (o cenário é todo suave, esticado não se
    // nota) e a rolagem só a copia.
    private var pronta: android.graphics.Bitmap? = null
    private val pincel = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
    private val para = Rect()
    private var x = 0; private var y = 0; private var lx = 0f; private var ly = 0f; private var cena = -1

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        cenario.setBounds(0, 0, w, h); para.set(0, 0, w, h); pronta = null
        // de nada, no alto, até inteira aos 66% da altura, sem quina no começo nem no fim
        mascara.shader = android.graphics.LinearGradient(0f, 0f, 0f, h * 0.66f, IntArray(9) { i -> (ContasVidro.suave(0f, 1f, i / 8f) * 255f).roundToInt() shl 24 }, null, Shader.TileMode.CLAMP)
    }

    override fun onDraw(c: Canvas) {
        if (width <= 0 || height <= 0) return
        val p = VidroProfundo.lugar(lugar.conferir(this, luz = true, solta = false))
        val feita = pronta
        val b = if (feita != null && p[0] == x && p[1] == y && lx == VidroProfundo.luzX && ly == VidroProfundo.luzY && cena == VidroProfundo.versaoCena) feita
            else fazer(p[0], p[1])
        c.drawBitmap(b, null, para, pincel)
    }

    private fun fazer(px: Int, py: Int): android.graphics.Bitmap {
        val w = max(width / MENOS, 1); val h = max(height / MENOS, 2)
        val b = pronta?.takeIf { it.width == w && it.height == h }?.apply { eraseColor(0) }
            ?: android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888).apply { density = android.graphics.Bitmap.DENSITY_NONE }
        val k = Canvas(b)
        k.scale(w / width.toFloat(), h / height.toFloat())
        cenario.draw(k)
        k.drawRect(para, mascara)
        x = px; y = py; lx = VidroProfundo.luzX; ly = VidroProfundo.luzY; cena = VidroProfundo.versaoCena
        pronta = b
        return b
    }

    override fun verifyDrawable(who: Drawable) = who === cenario || super.verifyDrawable(who)

    companion object {
        /** Do pé da tela até onde a lista começa a sumir, em dp: um pouco acima da barra. */
        const val ALTURA = 116f
        private const val MENOS = 4
    }
}

/**
 * Barra de baixo e menu lateral: a mesma placa, um pouco translúcida, com o que está atrás desfocado (Android 12+;
 * nos outros, inteira). Na barra, a aba aberta fica numa bolha de vidro que desliza até ela.
 */
internal class PlacaViva(private val dono: View, raiz: ViewGroup, private val raio: Float, permitirDesfoque: Boolean) : VidroVivo(
    dono, raiz, FloatArray(8) { raio }, tinta = NADA, tintaSemDesfoque = NADA, bordaAlto = 0, bordaBaixo = 0, reflexo = 0,
    raioDesfoque = dono.resources.displayMetrics.density * (if (VidroProfundo.claro) 32f else 20f), permitirDesfoque = permitirDesfoque) {

    private val dens = dono.resources.displayMetrics.density
    private val claro = VidroProfundo.claro
    private val face = FacePlaca(dens, claro)
    private val lugar = Lugar()
    private val aba = VidroProfundo.bolha(dono.context, 31f * dens)

    // ---- a bolha anda como uma gota: a frente sai primeiro, a traseira vem atrás e as duas se encontram no lugar
    private val de = RectF()
    private val para = RectF()
    /** Tamanho da bolha parada. */
    private var bolhaW = 0f
    private var bolhaH = 0f
    private var gota: ValueAnimator? = null

    override fun moverPilula(alvo: RectF, animar: Boolean) {
        gota?.cancel()
        bolhaW = alvo.width(); bolhaH = alvo.height()
        if (!animar || pilula.isEmpty) { pilula.set(alvo); invalidateSelf(); return }
        de.set(pilula); para.set(alvo)
        val direita = para.centerX() >= de.centerX()
        val chega = OvershootInterpolator(0.9f); val segue = DecelerateInterpolator(1.7f)
        gota = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 430
            interpolator = android.view.animation.LinearInterpolator()
            addUpdateListener { va ->
                val t = va.animatedValue as Float
                val frente = chega.getInterpolation(min(1f, t / 0.80f)); val tras = segue.getInterpolation(((t - 0.14f) / 0.86f).coerceIn(0f, 1f))
                val e = de.left + (para.left - de.left) * (if (direita) tras else frente)
                val d = de.right + (para.right - de.right) * (if (direita) frente else tras)
                // esticada, ela afina um pouco
                val fina = ((d - e) / max(bolhaW, 1f) - 1f).coerceIn(0f, 1f) * 0.10f * bolhaH / 2f
                pilula.set(e, para.top + fina, d, para.bottom - fina)
                invalidateSelf()
            }
            start()
        }
    }

    private var solta = false

    override fun draw(c: Canvas) {
        val b = bounds
        if (b.isEmpty) return
        val v = lugar.conferir(dono, luz = true)
        // a sombra dela continua na faixa dos gestos, que fica fora da tela do app
        if (!solta && dono.isAttachedToWindow) { solta = true; Palco.soltar(dono, ateAJanela = true) }
        val rr = min(raio, min(b.width(), b.height()) / 2f)
        val rc = PlacaVidro.receita(rr / dens, 4f, 0, claro)
        VidroProfundo.camada(rc, false, b.width(), b.height(), dens)?.let { VidroProfundo.copiar(c, it, b.left, b.top, b.right, b.bottom, VidroProfundo.copia, false) }
        val vivo = desenharDesfoque(c)
        val p = VidroProfundo.lugar(v)
        val naTela = p[0].toFloat()
        face.pintar(c, r, rr, p[0].toFloat(), p[1].toFloat(), v, alfa = if (vivo) (if (claro) 168 else 172) else 255)
        VidroProfundo.camada(rc, true, b.width(), b.height(), dens)?.let { VidroProfundo.copiar(c, it, b.left, b.top, b.right, b.bottom, if (claro) VidroProfundo.copia else VidroProfundo.copiaSoma, false) }
        if (pilula.isEmpty || bolhaW < 1f || bolhaH < 1f) return
        // desenhada sempre no tamanho dela; no meio do caminho, só esticada
        aba.setBounds(0, 0, bolhaW.roundToInt(), bolhaH.roundToInt())
        aba.naTela = naTela + pilula.left
        val s = c.save()
        c.translate(pilula.left, pilula.top)
        if (pilula.width() != bolhaW || pilula.height() != bolhaH) c.scale(pilula.width() / bolhaW, pilula.height() / bolhaH)
        aba.draw(c)
        c.restoreToCount(s)
    }

    // a sombra já faz parte da placa
    override fun getOutline(outline: Outline) {
        if (bounds.isEmpty) return
        outline.setRoundRect(bounds, raio); outline.alpha = 0f
    }

    private companion object { val NADA = intArrayOf(0, 0, 0) }
}

// ====================================================================== peças dos estilos (XML)

/** Botão do Material com a peça de vidro no fundo: ela afunda no ritmo do botão (animator/vidro_tecla). */
internal abstract class TeclaVidro(tipo: Tipo, raio: Float, cor: Int, esp: Float, bisel: Float, forca: Float) :
    PecaVidro(Resources.getSystem().displayMetrics.density, tipo, raio, cor, esp, bisel, forca) {

    private var pontosPorDp = Resources.getSystem().displayMetrics.density

    private var apertada = false
    private var animador: ValueAnimator? = null

    override fun inflate(r: Resources, parser: XmlPullParser, attrs: AttributeSet, theme: Resources.Theme?) {
        super.inflate(r, parser, attrs, theme)
        pontosPorDp = r.displayMetrics.density
        definirDensidade(pontosPorDp)
        recuo = (3f * r.displayMetrics.density).roundToInt()
    }

    override fun isStateful() = true

    override fun onStateChange(state: IntArray): Boolean {
        val vivo = state.contains(android.R.attr.state_enabled)
        alpha = if (vivo) 255 else 96
        val p = vivo && state.contains(android.R.attr.state_pressed)
        if (p == apertada) return true
        apertada = p
        animador?.cancel()
        animador = ValueAnimator.ofFloat(desce, if (p) DESCE * pontosPorDp else 0f).apply {
            // o mesmo tempo e o mesmo jeito de animator/vidro_tecla.xml, que move o texto
            duration = if (p) 90 else 320
            interpolator = if (p) DecelerateInterpolator() else OvershootInterpolator(2.4f)
            addUpdateListener { desce = it.animatedValue as Float }
            start()
        }
        return true
    }

    override fun jumpToCurrentState() { super.jumpToCurrentState(); animador?.end() }

    companion object { const val DESCE = 2f }
}

/** Campo de texto solto (renomear, colar um link…): casa cavada no vidro. */
internal class CampoVidro : PecaVidro(Resources.getSystem().displayMetrics.density, Tipo.POCO, 14f, 0, 0f, 7f, 1f) {
    override fun inflate(r: Resources, parser: XmlPullParser, attrs: AttributeSet, theme: Resources.Theme?) {
        super.inflate(r, parser, attrs, theme)
        definirDensidade(r.displayMetrics.density)
    }
}

/** Botão principal: peça branca (preta no claro). */
internal class BotaoBrancoVidro : TeclaVidro(Tipo.GEMA, 15f, VidroProfundo.PRINCIPAL, 3f, 7f, 0.8f)

/** Botão de contorno: lâmina de vidro. */
internal class BotaoLaminaVidro : TeclaVidro(Tipo.BOTAO, 15f, VidroProfundo.vidroBotao(VidroProfundo.claro), 2.5f, 5f, 0.7f)

/** Desenho que acompanha "ligado" (interruptor), passando de um estado ao outro aos poucos. */
internal abstract class ChaveVidro(private val largura: Float, private val altura: Float) : Drawable() {
    protected var dens = Resources.getSystem().displayMetrics.density
    /** 0 = desligado, 1 = ligado. */
    protected var aceso = 0f
    protected var forca = 255
    private var ligado = false
    private var animador: ValueAnimator? = null

    override fun inflate(r: Resources, parser: XmlPullParser, attrs: AttributeSet, theme: Resources.Theme?) {
        super.inflate(r, parser, attrs, theme)
        dens = r.displayMetrics.density
        montar()
    }

    protected open fun montar() {}

    override fun getIntrinsicWidth() = (largura * dens).roundToInt()
    override fun getIntrinsicHeight() = (altura * dens).roundToInt()
    override fun isStateful() = true

    override fun onStateChange(state: IntArray): Boolean {
        forca = if (state.contains(android.R.attr.state_enabled)) 255 else 110
        val l = state.contains(android.R.attr.state_checked)
        if (l != ligado) {
            ligado = l
            animador?.cancel()
            if (VidroProfundo.vistaDe(this)?.isLaidOut == true) animador = ValueAnimator.ofFloat(aceso, if (l) 1f else 0f).apply {
                duration = 220
                addUpdateListener { aceso = it.animatedValue as Float; invalidateSelf() }
                start()
            } else aceso = if (l) 1f else 0f
        }
        invalidateSelf()
        return true
    }

    override fun jumpToCurrentState() { super.jumpToCurrentState(); animador?.end() }
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** Trilho do interruptor: canaleta cavada; ligado, um gel limão acende dentro dela. */
internal class TrilhoChaveVidro : ChaveVidro(52f, 30f) {
    private var canal: PecaVidro? = null
    private var gel: PecaVidro? = null
    override fun montar() {
        canal = PecaVidro(dens, Tipo.POCO, 40f, 0, 0f, 7f, 1f)
        gel = PecaVidro(dens, Tipo.GEMA, 40f, if (VidroProfundo.claro) 0xFF8CCB22.toInt() else 0xFF8FC31F.toInt(), 0f, 7f, 0.5f)
    }
    override fun draw(c: Canvas) {
        if (canal == null) montar()
        canal!!.let { it.bounds = bounds; it.alpha = forca; it.draw(c) }
        if (aceso <= 0f) return
        val m = (1.5f * dens).roundToInt()
        gel!!.let { it.setBounds(bounds.left + m, bounds.top + m, bounds.right - m, bounds.bottom - m); it.alpha = (forca * aceso).roundToInt(); it.draw(c) }
    }
}

/** Botão do interruptor: cinza desligado, branco ligado (no claro, branco sempre: quem diz é o gel do trilho). */
internal class BotaoChaveVidro : ChaveVidro(30f, 30f) {
    private var cinza: PecaVidro? = null
    private var branca: PecaVidro? = null
    private val canal = Path()
    private val r = RectF()
    override fun montar() {
        cinza = PecaVidro(dens, Tipo.GEMA, 40f, if (VidroProfundo.claro) 0xFFF7FAF9.toInt() else 0xFF9A9CA4.toInt(), 2f, 5f, 0.5f)
        branca = PecaVidro(dens, Tipo.GEMA, 40f, if (VidroProfundo.claro) 0xFFFFFFFF.toInt() else VidroProfundo.BRANCO, 2f, 5f, 0.7f)
    }
    override fun draw(c: Canvas) {
        if (cinza == null) montar()
        val b = bounds; val m = (3f * dens).roundToInt()
        fun por(p: PecaVidro, a: Int) { if (a <= 0) return; p.setBounds(b.left + m, b.top + m, b.right - m, b.bottom - m); p.alpha = a; p.draw(c) }
        // ele corre dentro da canaleta: a sombra bate na parede dela e não cai no cartão
        val t = (VidroProfundo.vistaDe(this) as? androidx.appcompat.widget.SwitchCompat)?.trackDrawable?.bounds
        val s = c.save()
        if (t != null && !t.isEmpty) {
            r.set(t); canal.rewind(); canal.addRoundRect(r, r.height() / 2f, r.height() / 2f, Path.Direction.CW)
            c.clipPath(canal)
        }
        if (aceso < 1f) por(cinza!!, forca)
        por(branca!!, (forca * aceso).roundToInt())
        c.restoreToCount(s)
    }
}

/**
 * Escolha nas janelas do vidro claro: um furo no vidro, redondo (uma opção só) ou quadrado (várias); escolhida, uma conta
 * verde acende dentro dele.
 */
internal abstract class FuroVidro(private val raio: Float, private val visto: Boolean) : ChaveVidro(32f, 32f) {
    private var furo: PecaVidro? = null
    private var conta: PecaVidro? = null
    private val forma = Path()
    private val r = RectF()
    private val fio = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0xFF5F636C.toInt() }

    override fun montar() {
        furo = PecaVidro(dens, Tipo.POCO, raio, 0, 0f, 7f, 1f)
        conta = PecaVidro(dens, Tipo.GEMA, if (visto) raio else 6.5f, if (visto) MarcaVidro.VERDE else 0xFF7DB81A.toInt(), if (visto) 0.5f else 1.5f, 4f, 1f)
    }

    override fun draw(c: Canvas) {
        if (furo == null) montar()
        val b = bounds
        val lado = (20f * dens).roundToInt(); val x = b.centerX() - lado / 2; val y = b.centerY() - lado / 2
        furo!!.let { it.setBounds(x, y, x + lado, y + lado); it.alpha = forca; it.draw(c) }
        if (aceso > 0f) {
            // a conta nasce no meio do furo; a sombra dela não sai dele
            val t = ((if (visto) 20f else 13f) * dens).roundToInt(); val e = x + (lado - t) / 2; val d = y + (lado - t) / 2
            val s = c.save()
            r.set(x.toFloat(), y.toFloat(), (x + lado).toFloat(), (y + lado).toFloat())
            forma.rewind(); forma.addRoundRect(r, raio * dens, raio * dens, Path.Direction.CW); c.clipPath(forma)
            val k = 0.5f + 0.5f * aceso
            c.scale(k, k, r.centerX(), r.centerY())
            conta!!.let { it.setBounds(e, d, e + t, d + t); it.alpha = (forca * aceso).roundToInt(); it.draw(c) }
            c.restoreToCount(s)
            if (visto) MarcaVidro.vistar(c, r, dens, (forca * aceso).roundToInt())
        }
        if (visto && aceso >= 1f) return
        fio.strokeWidth = 1.2f * dens; fio.alpha = 168 * forca / 255
        val m = fio.strokeWidth / 2f
        r.set(x + m, y + m, x + lado - m, y + lado - m); c.drawRoundRect(r, raio * dens - m, raio * dens - m, fio)
    }
}
internal class EscolhaVidro : FuroVidro(10f, visto = false)
internal class CaixinhaVidro : FuroVidro(6f, visto = true)

/** Menu de opções (⋮): placa com a folga da sombra por dentro da janela dele. */
internal class PlacaMenuVidro : Drawable() {
    private var dens = Resources.getSystem().displayMetrics.density
    private var placa: PlacaVidro? = null

    override fun inflate(r: Resources, parser: XmlPullParser, attrs: AttributeSet, theme: Resources.Theme?) {
        super.inflate(r, parser, attrs, theme)
        dens = r.displayMetrics.density
    }

    private fun dp(v: Float) = (v * dens).roundToInt()

    // o que sobra em volta é da sombra, que some antes da beirada da janelinha
    override fun getPadding(p: Rect): Boolean { p.set(dp(24f), dp(12f), dp(16f), dp(46f)); return true }

    override fun draw(c: Canvas) {
        val b = bounds
        if (b.isEmpty) return
        val p = placa ?: PlacaVidro(dens, 16f * dens, 4f).also { placa = it }
        p.setBounds(b.left + dp(24f), b.top + dp(6f), b.right - dp(16f), b.bottom - dp(40f))
        p.draw(c)
    }

    override fun getOutline(outline: Outline) { outline.setEmpty() }
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** Cursor das barras deslizantes (velocidade): botão branco redondo. */
internal fun cursorVidro(ctx: Context): Drawable = CursorVidro(ctx.resources.displayMetrics.density)

private class CursorVidro(private val d: Float) : PecaVidro(d, Tipo.GEMA, 40f, VidroProfundo.BRANCO, 2.5f, 6f, 0.7f) {
    override fun getIntrinsicWidth() = (24f * d).roundToInt()
    override fun getIntrinsicHeight() = (24f * d).roundToInt()
    // o Slider guarda uma cópia do desenho, feita a partir do "estado" dele
    override fun getConstantState() = object : ConstantState() {
        override fun newDrawable(): Drawable = CursorVidro(d)
        override fun getChangingConfigurations() = 0
    }
}

/**
 * Barra deslizante do vidro claro: canaleta cavada, com o gel verde até o cursor. O resto (toque, passos, leitor de tela)
 * é a barra do Material, que aqui desenha só o cursor.
 */
internal class DeslizanteVidro(ctx: Context) : com.google.android.material.slider.Slider(ctx) {
    private val dens = resources.displayMetrics.density
    private val tubo = PecaVidro(dens, Tipo.POCO, 40f, 0, 0f, 7f, 1f)
    private val gel = PecaVidro(dens, Tipo.GEMA, 40f, VidroProfundo.gel(VidroProfundo.LIMAO), 0f, 3.6f, 1f)

    init {
        val nada = android.content.res.ColorStateList.valueOf(0)
        trackActiveTintList = nada; trackInactiveTintList = nada
        setCustomThumbDrawable(cursorVidro(ctx))
    }

    override fun onDraw(canvas: Canvas) {
        val h = trackHeight; val y = (height - h) / 2
        // o trilho do Material passa meia altura de cada ponta, para os cantos redondos
        val e = trackSidePadding - h / 2; val d = trackSidePadding + trackWidth + h / 2
        if (d > e && h > 0) {
            tubo.setBounds(e, y, d, y + h); tubo.draw(canvas)
            val m = (1.5f * dens).roundToInt(); val a = h - 2 * m
            val quanto = if (valueTo > valueFrom) (value - valueFrom) / (valueTo - valueFrom) else 0f
            if (a > 0) { gel.setBounds(e + m, y + m, max(e + m + a, trackSidePadding + (trackWidth * quanto).roundToInt()), y + h - m); gel.draw(canvas) }
        }
        super.onDraw(canvas)
    }
}

/**
 * A marca "aula concluída" das linhas no vidro claro: um furo redondo no cartão; concluída, uma conta de vidro verde dentro
 * dele, com o ✓. Ocupa o mesmo lugar do ícone dos outros temas.
 */
internal class MarcaVidro(private val dens: Float, feita: Boolean) : Drawable(), Drawable.Callback {
    private val furo = PecaVidro(dens, Tipo.POCO, 10f, 0, 0f, 7f, 1f)
    private val conta = if (feita) PecaVidro(dens, Tipo.GEMA, 10f, VERDE, 1.5f, 5f, 1f) else null
    private val fio = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.2f * dens; color = 0xA85F636C.toInt() }
    private val r = RectF()

    // por aqui a conta acha a vista em que está, e a sombra dela não é cortada
    init { conta?.callback = this }
    override fun invalidateDrawable(who: Drawable) = invalidateSelf()
    override fun scheduleDrawable(who: Drawable, what: Runnable, `when`: Long) {}
    override fun unscheduleDrawable(who: Drawable, what: Runnable) {}

    override fun getIntrinsicWidth() = (24f * dens).roundToInt()
    override fun getIntrinsicHeight() = intrinsicWidth

    override fun draw(c: Canvas) {
        val b = bounds
        val lado = min(b.width(), b.height())
        if (lado <= 0) return
        val g = lado * 2 / 24
        val e = b.centerX() - lado / 2 + g; val t = b.centerY() - lado / 2 + g; val d = e + lado - 2 * g; val f = t + lado - 2 * g
        if (conta == null) {
            furo.setBounds(e, t, d, f); furo.draw(c)
            c.drawCircle((e + d) / 2f, (t + f) / 2f, (d - e) / 2f - fio.strokeWidth / 2f, fio)
            return
        }
        conta.setBounds(e, t, d, f); conta.draw(c)
        r.set(e.toFloat(), t.toFloat(), d.toFloat(), f.toFloat()); vistar(c, r, dens, 255)
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT

    companion object {
        const val VERDE = 0xFF1C9449.toInt()
        /** O ✓ do ícone ms_check_circulo: num quadro de 960, dentro do círculo que vai de 80 a 880. */
        private val VISTO = Path().apply { moveTo(424f, 664f); lineTo(706f, 382f); lineTo(650f, 326f); lineTo(424f, 552f); lineTo(310f, 438f); lineTo(254f, 494f); close() }
        private val desenho = Path()
        private val m = Matrix()
        private val tinta = Paint(Paint.ANTI_ALIAS_FLAG)

        /** O ✓ branco no meio de [r], com um fio de sombra embaixo dele. */
        internal fun vistar(c: Canvas, r: RectF, dens: Float, forca: Int) {
            val k = r.width() / 800f
            m.setScale(k, k); m.postTranslate(r.left - 80f * k, r.top - 80f * k + 0.6f * dens)
            VISTO.transform(m, desenho)
            tinta.color = 0xFF063A18.toInt(); tinta.alpha = 64 * forca / 255; c.drawPath(desenho, tinta)
            desenho.offset(0f, -0.6f * dens)
            tinta.color = 0xFFFFFFFF.toInt(); tinta.alpha = forca; c.drawPath(desenho, tinta)
        }
    }
}

/** Puxador das folhas que sobem de baixo: um rebaixo curto no alto, no meio ([folga] = barra de status, na folha inteira). */
internal class PuxadorVidro(private val dens: Float, private val folga: () -> Int) : Drawable() {
    private val p = PecaVidro(dens, Tipo.POCO, 3f, 0, 0f, 7f, 1f)
    override fun draw(c: Canvas) {
        val w = (40f * dens).roundToInt(); val h = (6f * dens).roundToInt()
        val x = bounds.centerX() - w / 2; val y = bounds.top + folga() + (10f * dens).roundToInt()
        p.setBounds(x, y, x + w, y + h); p.draw(c)
    }
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
