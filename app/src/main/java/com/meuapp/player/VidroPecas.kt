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
    private var fracao = 0f
    private var animador: ValueAnimator? = null
    var cor = cor or 0xFF000000.toInt()
        set(v) { field = v or 0xFF000000.toInt(); tintaDe = 0; invalidate() }

    private val arco = RectF()
    private val tinta = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val brilho = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; xfermode = VidroProfundo.SOMA }
    private var tintaDe = 0

    // o brilho em volta: sete traços cada vez mais largos e mais fracos, somados
    private val meia = gel / 2f
    private val larguras = FloatArray(FIOS) { gel + 2f * (0.35f + it * (meia * 2.3f - 0.35f) / FIOS) }
    private val forcas = IntArray(FIOS) { i ->
        fun d(n: Int) = 0.35f + n * (meia * 2.3f - 0.35f) / FIOS
        val dentro = halo(if (i > 0) (d(i) + d(i - 1)) / 2f else d(0) * 0.6f)
        ((dentro - halo((d(i) + d(i + 1)) / 2f)) * 255f).roundToInt().coerceAtLeast(1)
    }
    private fun halo(d: Float) = 0.46f * exp(-d / (meia * 0.9f)) * ContasVidro.suave(meia * 2.3f, meia * 0.3f, d)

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
        VidroProfundo.vaiPrecisarAnel(min(w, h) - 2 * folga(dens), traco, gel, dens, cor)
    }

    override fun onDraw(c: Canvas) {
        val f = folga(dens)
        val t = min(width, height) - 2 * f
        if (t <= 0) return
        c.translate(f.toFloat(), f.toFloat())
        VidroProfundo.anel(t, traco, dens)?.let { c.drawBitmap(it, 0f, 0f, VidroProfundo.copia) }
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
            val b = VidroProfundo.anelGel(t, traco, gel, dens, cor) ?: return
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
    private val gel = PecaVidro(dens, Tipo.GEMA, 40f, cor or 0xFF000000.toInt(), 0f, 3.6f, 1f)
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

/** Filtro em pílula: lâmina de vidro; o escolhido vira uma peça branca. */
internal class ChipVidro(ctx: Context) : com.google.android.material.chip.Chip(ctx) {
    private val dens = resources.displayMetrics.density
    private val solto = PecaVidro(dens, Tipo.BOTAO, 17f, 0x8C2E3036.toInt(), 2.5f, 5f, 0.7f)
    private val escolhido = PecaVidro(dens, Tipo.GEMA, 17f, VidroProfundo.BRANCO, 2.5f, 7f, 0.8f)

    /** Tira o desenho do Material (chamar depois de definir cores e contorno). */
    fun vestir() {
        val nada = android.content.res.ColorStateList.valueOf(0)
        chipBackgroundColor = nada; chipStrokeWidth = 0f; rippleColor = nada
        setTextColor(android.content.res.ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(VidroProfundo.TINTA, Ui.cor(context, R.color.mp_texto))))
        solto.callback = this; escolhido.callback = this
    }

    override fun onDraw(c: Canvas) {
        val h = min(height, (34f * dens).roundToInt()); val t = (height - h) / 2
        (if (isChecked) escolhido else solto).let { it.setBounds(0, t, width, t + h); it.draw(c) }
        super.onDraw(c)
    }
}

/** Tela que rola: no Vidro Profundo os cartões somem numa névoa curta ao chegar no alto, em vez de um corte reto. */
internal class RolagemVidro(ctx: Context) : android.widget.ScrollView(ctx) {
    private val nevoa = VidroProfundo.ligado
    init { if (nevoa) { isVerticalFadingEdgeEnabled = true; setFadingEdgeLength(Ui.dp(ctx, NEVOA)) } }
    override fun getBottomFadingEdgeStrength() = if (nevoa) 0f else super.getBottomFadingEdgeStrength()
}

/** O mesmo, para as listas longas. */
internal class ListaVidro(ctx: Context) : androidx.recyclerview.widget.RecyclerView(ctx) {
    private val nevoa = VidroProfundo.ligado
    init { if (nevoa) { isVerticalFadingEdgeEnabled = true; setFadingEdgeLength(Ui.dp(ctx, NEVOA)) } }
    override fun getBottomFadingEdgeStrength() = if (nevoa) 0f else super.getBottomFadingEdgeStrength()
}

private const val NEVOA = 20f

/**
 * Barra de baixo e menu lateral: a mesma placa, um pouco translúcida, com o que está atrás desfocado (Android 12+;
 * nos outros, inteira) e a aba aberta numa peça branca que sobe da barra.
 */
internal class PlacaViva(private val dono: View, raiz: ViewGroup, private val raio: Float, permitirDesfoque: Boolean) : VidroVivo(
    dono, raiz, FloatArray(8) { raio }, tinta = NADA, tintaSemDesfoque = NADA, bordaAlto = 0, bordaBaixo = 0, reflexo = 0,
    raioDesfoque = dono.resources.displayMetrics.density * 20f, permitirDesfoque = permitirDesfoque) {

    private val dens = dono.resources.displayMetrics.density
    private val face = FacePlaca(dens)
    private val lugar = Lugar()
    private val aba = PecaVidro(dens, Tipo.GEMA, 24f, VidroProfundo.BRANCO, 3f, 7f, 0.8f)

    override fun draw(c: Canvas) {
        val b = bounds
        if (b.isEmpty) return
        val v = lugar.conferir(dono, luz = true)
        val rr = min(raio, min(b.width(), b.height()) / 2f)
        val rc = PlacaVidro.receita(rr / dens, 4f, 0)
        VidroProfundo.camada(rc, false, b.width(), b.height(), dens)?.let { VidroProfundo.copiar(c, it, b.left, b.top, b.right, b.bottom, VidroProfundo.copia, false) }
        val vivo = desenharDesfoque(c)
        val p = VidroProfundo.lugar(v)
        face.pintar(c, r, rr, p[0].toFloat(), p[1].toFloat(), v, alfa = if (vivo) 172 else 255)
        VidroProfundo.camada(rc, true, b.width(), b.height(), dens)?.let { VidroProfundo.copiar(c, it, b.left, b.top, b.right, b.bottom, VidroProfundo.copiaSoma, false) }
        if (pilula.isEmpty) return
        aba.setBounds(pilula.left.roundToInt(), pilula.top.roundToInt(), pilula.right.roundToInt(), pilula.bottom.roundToInt())
        aba.draw(c)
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

/** Botão principal: peça branca. */
internal class BotaoBrancoVidro : TeclaVidro(Tipo.GEMA, 15f, VidroProfundo.BRANCO, 3f, 7f, 0.8f)

/** Botão de contorno: lâmina de vidro. */
internal class BotaoLaminaVidro : TeclaVidro(Tipo.BOTAO, 15f, 0x8C2E3036.toInt(), 2.5f, 5f, 0.7f)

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
        gel = PecaVidro(dens, Tipo.GEMA, 40f, 0xFF8FC31F.toInt(), 0f, 7f, 0.5f)
    }
    override fun draw(c: Canvas) {
        if (canal == null) montar()
        canal!!.let { it.bounds = bounds; it.alpha = forca; it.draw(c) }
        if (aceso <= 0f) return
        val m = (1.5f * dens).roundToInt()
        gel!!.let { it.setBounds(bounds.left + m, bounds.top + m, bounds.right - m, bounds.bottom - m); it.alpha = (forca * aceso).roundToInt(); it.draw(c) }
    }
}

/** Botão do interruptor: cinza desligado, branco ligado. */
internal class BotaoChaveVidro : ChaveVidro(30f, 30f) {
    private var cinza: PecaVidro? = null
    private var branca: PecaVidro? = null
    override fun montar() {
        cinza = PecaVidro(dens, Tipo.GEMA, 40f, 0xFF9A9CA4.toInt(), 2f, 5f, 0.5f)
        branca = PecaVidro(dens, Tipo.GEMA, 40f, VidroProfundo.BRANCO, 2f, 5f, 0.7f)
    }
    override fun draw(c: Canvas) {
        if (cinza == null) montar()
        val b = bounds; val m = (3f * dens).roundToInt()
        fun por(p: PecaVidro, a: Int) { if (a <= 0) return; p.setBounds(b.left + m, b.top + m, b.right - m, b.bottom - m); p.alpha = a; p.draw(c) }
        if (aceso < 1f) por(cinza!!, forca)
        por(branca!!, (forca * aceso).roundToInt())
    }
}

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
