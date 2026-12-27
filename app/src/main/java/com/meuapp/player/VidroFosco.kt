package com.meuapp.player

import android.animation.ValueAnimator
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.webkit.WebView

/** Ajuda de cor: [cor] com a transparência multiplicada por [f] (0..2, limitada a 255). */
private fun alfa(cor: Int, f: Float): Int {
    val a = ((cor ushr 24) * f).toInt().coerceIn(0, 255)
    return (cor and 0x00FFFFFF) or (a shl 24)
}

/** Caminho de retângulo arredondado com os 8 raios (ou um só). */
private fun arredondado(p: Path, r: RectF, raios: FloatArray?, raio: Float, recuo: Float = 0f) {
    p.reset()
    if (r.width() <= 0f || r.height() <= 0f) return
    val rr = RectF(r).apply { inset(recuo, recuo) }
    val lim = minOf(rr.width(), rr.height()) / 2f
    val rs = if (raios != null && raios.size == 8) FloatArray(8) { (raios[it] - recuo).coerceIn(0f, lim) }
        else FloatArray(8) { (raio - recuo).coerceIn(0f, lim) }
    p.addRoundRect(rr, rs, Path.Direction.CW)
}

/**
 * Vidro fosco dos cartões do tema Vidro Escuro, como os cartões das telas de
 * referência: tinta translúcida (o fundo com as manchas de cor aparece através),
 * um reflexo de luz macio na metade de cima, borda fina em degradê (mais clara
 * no alto, como luz batendo na quina do vidro, e um fio de luz embaixo) e um
 * realce bem fino logo abaixo da borda de cima. Opcionalmente leva brilhos de cor
 * dentro (o cartão principal tem o brilho verde-limão no canto, como o cartão
 * "Regras" da referência).
 *
 * É um GradientDrawable (as telas pedem cor, cantos e contorno como em qualquer
 * cartão): o contorno pedido pelas telas ([setStroke]) vira a borda em degradê
 * dessa cor; com cor quase cheia (o item atual da lista) a borda fica sólida.
 */
class VidroFosco(
    orientacao: Orientation, cores: IntArray,
    /** Borda: cor no alto e embaixo (o meio é mais apagado). */
    private val bordaAlto: Int, private val bordaBaixo: Int,
    /** Reflexo de luz no alto do cartão (some até a metade). */
    private val reflexo: Int,
    /** Brilhos de cor dentro do cartão. */
    private val luzes: List<Luz> = emptyList()
) : GradientDrawable(orientacao, cores) {

    /** Brilho: cor, centro (fração da largura/altura) e raio (fração do lado maior). */
    class Luz(val cor: Int, val x: Float, val y: Float, val raio: Float)

    private var larguraBorda = 0f
    /** Cor de contorno pedida pela tela (null = a borda do tema). */
    private var corBorda: Int? = null

    private val tintaReflexo = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tintaLuzes = luzes.map { Paint(Paint.ANTI_ALIAS_FLAG) }
    private val tintaBorda = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val tintaRealce = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val r = RectF()
    private val forma = Path()
    private val contorno = Path()
    private val realce = Path()
    private var montadoPara = ""

    /** Borda do tema, com a largura [w]. */
    fun bordaDoTema(w: Int) { larguraBorda = w.toFloat(); corBorda = null; montadoPara = ""; invalidateSelf() }

    override fun setStroke(width: Int, color: Int) {
        larguraBorda = width.toFloat(); corBorda = color; montadoPara = ""; invalidateSelf()
    }
    override fun setStroke(width: Int, colorStateList: ColorStateList?) = setStroke(width, colorStateList?.defaultColor ?: 0)
    override fun setStroke(width: Int, color: Int, dashWidth: Float, dashGap: Float) = setStroke(width, color)
    override fun setStroke(width: Int, colorStateList: ColorStateList?, dashWidth: Float, dashGap: Float) = setStroke(width, colorStateList)

    override fun onBoundsChange(b: Rect) { super.onBoundsChange(b); montadoPara = "" }

    private fun raiosAtuais(): FloatArray? = runCatching { cornerRadii }.getOrNull()

    private fun montar() {
        val b = bounds
        val raios = raiosAtuais()
        val raio = cornerRadius
        val chave = "${b.left},${b.top},${b.right},${b.bottom},$raio,${raios?.contentToString()},$larguraBorda,$corBorda"
        if (chave == montadoPara) return
        montadoPara = chave
        r.set(b)
        if (r.isEmpty) return
        arredondado(forma, r, raios, raio)
        val w = larguraBorda
        arredondado(contorno, r, raios, raio, w / 2f)
        arredondado(realce, r, raios, raio, w * 1.6f)
        // reflexo: luz branca no alto que some até a metade (no máximo ~140 dp em cartões altos)
        val fimReflexo = r.top + minOf(r.height() * 0.55f, w * 140f + r.height() * 0.2f)
        tintaReflexo.shader = LinearGradient(0f, r.top, 0f, fimReflexo,
            intArrayOf(reflexo, alfa(reflexo, 0.35f), reflexo and 0x00FFFFFF), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        val maior = maxOf(r.width(), r.height())
        luzes.forEachIndexed { i, l ->
            tintaLuzes[i].shader = RadialGradient(r.left + r.width() * l.x, r.top + r.height() * l.y, (maior * l.raio).coerceAtLeast(1f),
                intArrayOf(l.cor, alfa(l.cor, 0.45f), l.cor and 0x00FFFFFF), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        }
        tintaBorda.strokeWidth = w
        val pedida = corBorda
        if (pedida != null && (pedida ushr 24) >= 0xB0) {
            // contorno firme (o vídeo atual na lista): cor sólida
            tintaBorda.shader = null; tintaBorda.color = pedida
        } else {
            val alto = if (pedida == null) bordaAlto else alfa(pedida, 1.7f)
            val baixo = if (pedida == null) bordaBaixo else pedida
            tintaBorda.color = 0xFFFFFFFF.toInt()
            tintaBorda.shader = LinearGradient(0f, r.top, 0f, r.bottom,
                intArrayOf(alto, alfa(alto, 0.42f), alfa(baixo, 0.7f), baixo), floatArrayOf(0f, 0.38f, 0.8f, 1f), Shader.TileMode.CLAMP)
        }
        // realce: fio de luz logo abaixo da borda de cima, só no primeiro quinto
        tintaRealce.strokeWidth = (w * 0.8f).coerceAtLeast(1f)
        tintaRealce.shader = LinearGradient(0f, r.top, 0f, r.top + minOf(r.height() * 0.22f, w * 36f),
            intArrayOf(alfa(reflexo, 1.1f), reflexo and 0x00FFFFFF), null, Shader.TileMode.CLAMP)
    }

    override fun draw(canvas: Canvas) {
        super.draw(canvas)          // a tinta translúcida (sem contorno: o contorno é desenhado aqui)
        montar()
        if (r.isEmpty) return
        val a = alpha
        tintaLuzes.forEach { it.alpha = a; canvas.drawPath(forma, it) }
        tintaReflexo.alpha = a
        canvas.drawPath(forma, tintaReflexo)
        if (larguraBorda > 0f) {
            tintaRealce.alpha = a
            canvas.drawPath(realce, tintaRealce)
            tintaBorda.alpha = a
            canvas.drawPath(contorno, tintaBorda)
        }
    }
}

/**
 * Vidro de verdade para a barra de baixo e o menu lateral do tema Vidro Escuro:
 * o que está atrás (a lista, os cartões) aparece desfocado e um pouco mais
 * saturado, com a tinta escura translúcida por cima, o reflexo no alto, a borda
 * em degradê e a pílula de vidro mais clara na aba aberta.
 *
 * No Android 12+ o desfoque é feito pela placa de vídeo: as telas irmãs que ficam
 * atrás de [dono] dentro de [raiz] são gravadas num RenderNode próprio (só as
 * referências delas, sem copiar nada) com o efeito de desfoque. Como a gravação
 * aponta para os nós das telas, o que muda dentro delas aparece sozinho; quem
 * rola chama [atualizar]. Em celular sem suporte, num erro ou com conteúdo que não
 * pode ser desfocado (o site), fica só a tinta, um pouco mais opaca.
 */
open class VidroVivo(
    private val dono: View,
    private val raiz: ViewGroup,
    private val raios: FloatArray,
    /** Tinta por cima do desfoque (de cima para baixo) e a mais opaca, sem desfoque. */
    private val tinta: IntArray, private val tintaSemDesfoque: IntArray,
    private val bordaAlto: Int, private val bordaBaixo: Int, private val reflexo: Int,
    private val raioDesfoque: Float,
    permitirDesfoque: Boolean,
    /** Pílula da aba aberta (de cima para baixo) e a borda dela. */
    private val corPilula: IntArray = Brilho.GRAFITE.pilula,
    private val corPilulaBorda: IntArray = Brilho.GRAFITE.pilulaBorda
) : Drawable() {

    companion object {
        /** Desligado no app todo depois de um erro (fica a tinta). */
        @Volatile private var falhou = false
    }

    /** No emulador (placa de vídeo feita em software) o desfoque a cada quadro trava tudo: fica só a tinta. */
    private val emulador = Build.HARDWARE == "ranchu" || Build.HARDWARE == "goldfish"
    private val desfocar = permitirDesfoque && !falhou && !emulador && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    private var desfoque: Desfoque31? = null

    protected val r = RectF()
    private val forma = Path()
    private val contorno = Path()
    private val tintaFundo = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tintaReflexo = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tintaBorda = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val tintaPilula = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tintaPilulaBorda = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val largura = dono.resources.displayMetrics.density

    /** Pílula da aba aberta (em coordenadas do [dono]); vazia = sem pílula. */
    protected val pilula = RectF()
    private val pilulaDe = RectF()
    private val pilulaPara = RectF()
    private var animador: ValueAnimator? = null

    /** Grava de novo o que está atrás (chamar quando a tela de trás rolar). */
    fun atualizar() = invalidateSelf()

    /** Move a pílula de vidro para [alvo] (coordenadas do [dono]). */
    open fun moverPilula(alvo: RectF, animar: Boolean) {
        animador?.cancel()
        if (!animar || pilula.isEmpty) { pilula.set(alvo); invalidateSelf(); return }
        pilulaDe.set(pilula); pilulaPara.set(alvo)
        animador = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 280
            interpolator = DecelerateInterpolator(1.8f)
            addUpdateListener { va ->
                val f = va.animatedValue as Float
                pilula.set(pilulaDe.left + (pilulaPara.left - pilulaDe.left) * f, pilulaDe.top + (pilulaPara.top - pilulaDe.top) * f,
                    pilulaDe.right + (pilulaPara.right - pilulaDe.right) * f, pilulaDe.bottom + (pilulaPara.bottom - pilulaDe.bottom) * f)
                invalidateSelf()
            }
            start()
        }
    }

    override fun onBoundsChange(b: Rect) {
        super.onBoundsChange(b)
        r.set(b)
        if (r.isEmpty) return
        arredondado(forma, r, raios, 0f)
        val w = largura
        arredondado(contorno, r, raios, 0f, w / 2f)
        tintaBorda.strokeWidth = w
        tintaBorda.shader = LinearGradient(0f, r.top, 0f, r.bottom,
            intArrayOf(bordaAlto, alfa(bordaAlto, 0.45f), bordaBaixo), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        tintaReflexo.shader = LinearGradient(0f, r.top, 0f, r.top + r.height() * 0.6f,
            intArrayOf(reflexo, reflexo and 0x00FFFFFF), null, Shader.TileMode.CLAMP)
        tintaPilulaBorda.strokeWidth = w
        sombraVivo = LinearGradient(0f, r.top, 0f, r.bottom, tinta, null, Shader.TileMode.CLAMP)
        sombraLisa = LinearGradient(0f, r.top, 0f, r.bottom, tintaSemDesfoque, null, Shader.TileMode.CLAMP)
    }

    private var sombraVivo: Shader? = null
    private var sombraLisa: Shader? = null

    /** Grava as telas que ficam atrás do [dono] e desenha desfocadas, recortadas no formato. */
    protected fun desenharDesfoque(c: Canvas): Boolean {
        if (!desfocar || falhou || !c.isHardwareAccelerated || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
        return try {
            // qual filho da raiz contém o dono, e a posição do dono na raiz (sem as animações de translação dele)
            var v: View = dono
            var ox = 0f; var oy = 0f
            while (true) {
                ox += v.left; oy += v.top
                if (v !== dono) { ox += v.translationX - v.scrollX; oy += v.translationY - v.scrollY }
                val pai = v.parent as? ViewGroup ?: return false
                if (pai === raiz) break
                v = pai
            }
            val limite = raiz.indexOfChild(v)
            if (limite <= 0) return false
            val w = bounds.width(); val h = bounds.height()
            if (w <= 0 || h <= 0) return false
            // o fundo da janela (as manchas de cor do tema) também vai para trás do vidro: sem ele,
            // o desfoque sai transparente e o texto nítido de baixo aparece através
            val decor = dono.rootView
            val pr = IntArray(2); val pd = IntArray(2)
            raiz.getLocationInWindow(pr); decor.getLocationInWindow(pd)
            val d = desfoque ?: Desfoque31(raioDesfoque).also { desfoque = it }
            d.desenhar(c, forma, raiz, limite, ox, oy, w, h,
                App.brilho.solido, decor.background, (pr[0] - pd[0]).toFloat(), (pr[1] - pd[1]).toFloat())
        } catch (t: Throwable) {
            falhou = true
            runCatching { Registro.erro(dono.context, "Vidro", "desfoque desligado", t) }
            false
        }
    }

    override fun draw(c: Canvas) {
        if (r.isEmpty) return
        val vivo = desenharDesfoque(c)
        tintaFundo.shader = if (vivo) sombraVivo else sombraLisa
        c.drawPath(forma, tintaFundo)
        c.drawPath(forma, tintaReflexo)
        if (!pilula.isEmpty) {
            // cápsula atrás do ícone da aba aberta: grafite quase sólido (destaca do vidro da barra
            // e do que passa por trás), um pouco mais claro no alto, com a borda fina de vidro
            val rp = pilula.height() / 2f
            tintaPilula.shader = LinearGradient(0f, pilula.top, 0f, pilula.bottom,
                corPilula, null, Shader.TileMode.CLAMP)
            c.drawRoundRect(pilula, rp, rp, tintaPilula)
            tintaPilulaBorda.shader = LinearGradient(0f, pilula.top, 0f, pilula.bottom,
                corPilulaBorda, null, Shader.TileMode.CLAMP)
            val m = tintaPilulaBorda.strokeWidth / 2f
            c.drawRoundRect(pilula.left + m, pilula.top + m, pilula.right - m, pilula.bottom - m, rp - m, rp - m, tintaPilulaBorda)
        }
        c.drawPath(contorno, tintaBorda)
    }

    override fun getOutline(outline: Outline) {
        if (bounds.isEmpty) return
        outline.setRoundRect(bounds, raios.maxOrNull() ?: 0f)
        outline.alpha = 0.55f
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/**
 * A parte do desfoque que só existe no Android 12+ (RenderNode com RenderEffect),
 * separada para que celulares antigos nunca carreguem essas classes.
 */
@androidx.annotation.RequiresApi(Build.VERSION_CODES.S)
internal class Desfoque31(raio: Float) {
    private val no = android.graphics.RenderNode("vidro").apply {
        val desfoque = android.graphics.RenderEffect.createBlurEffect(raio, raio, Shader.TileMode.CLAMP)
        // um pouco mais de cor no que aparece através do vidro
        val sat = android.graphics.ColorMatrix().apply { setSaturation(1.35f) }
        setRenderEffect(android.graphics.RenderEffect.createColorFilterEffect(android.graphics.ColorMatrixColorFilter(sat), desfoque))
    }

    /** Grava os filhos de [raiz] antes de [limite] (a área ox,oy,w,h) e desenha desfocados dentro de [forma]. */
    fun desenhar(c: Canvas, forma: Path, raiz: ViewGroup, limite: Int, ox: Float, oy: Float, w: Int, h: Int,
                 cor: Int, fundo: Drawable?, rx: Float, ry: Float): Boolean {
        no.setPosition(0, 0, w, h)
        val rc = no.beginRecording(w, h)
        try {
            // base opaca: a cor do tema e o fundo da janela no lugar certo
            rc.drawColor(cor or 0xFF000000.toInt())
            rc.translate(-ox, -oy)
            if (fundo != null) {
                val s0 = rc.save()
                rc.translate(-rx, -ry)
                fundo.draw(rc)
                rc.restoreToCount(s0)
            }
            raiz.background?.draw(rc)
            for (i in 0 until limite) {
                val f = raiz.getChildAt(i)
                if (f.visibility != View.VISIBLE || f.alpha < 0.05f || f.width <= 0 || f.height <= 0) continue
                if (f is WebView || f is SurfaceView || f is TextureView) continue
                val fx = f.left + f.translationX; val fy = f.top + f.translationY
                // só o que fica atrás do dono
                if (fx > ox + w || fy > oy + h || fx + f.width < ox || fy + f.height < oy) continue
                val s = rc.save()
                rc.translate(fx - f.scrollX, fy - f.scrollY)
                f.draw(rc)
                rc.restoreToCount(s)
            }
        } finally {
            no.endRecording()
        }
        val s = c.save()
        c.clipPath(forma)
        c.drawRenderNode(no)
        c.restoreToCount(s)
        return true
    }
}
