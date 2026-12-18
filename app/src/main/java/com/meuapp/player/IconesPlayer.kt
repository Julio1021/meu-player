package com.meuapp.player

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import kotlin.math.min
import kotlin.math.sin

/** Animações valem só se o sistema não pediu para reduzir movimento. */
private fun animacoesLigadas() = android.os.Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled()

/**
 * Lua do timer de suspensão, desenhada em estilo ícone (branca, lisa): crescente, anel do
 * tempo que falta (esvazia conforme o tempo passa) e estrelinhas que piscam devagar enquanto
 * o timer está ligado. No último minuto o anel pulsa.
 */
class IconeLua(ctx: Context) : View(ctx) {
    /** Timer ligado (estrelas cintilando e anel). */
    var ativo = false
        set(v) { if (field != v) { field = v; animar(); invalidate() } }
    /** Quanto do tempo ainda falta (1 = cheio, 0 = acabando). */
    var fracao = 1f
        set(v) { val n = v.coerceIn(0f, 1f); if (field != n) { field = n; invalidate() } }
    /** Último minuto: o anel pulsa de leve. */
    var ultimoMinuto = false
        set(v) { if (field != v) { field = v; invalidate() } }

    private var fase = 0f
    private var anim: ValueAnimator? = null
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val arco = RectF()
    private val estrela = Path()

    init { setLayerType(LAYER_TYPE_HARDWARE, null) }

    private fun animar() {
        anim?.cancel(); anim = null
        if (!ativo || !isAttachedToWindow || !animacoesLigadas()) return
        anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 2600; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
            addUpdateListener { fase = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); animar() }
    override fun onDetachedFromWindow() { anim?.cancel(); anim = null; super.onDetachedFromWindow() }

    private fun desenharEstrela(c: Canvas, cx: Float, cy: Float, r: Float, alfa: Int) {
        if (alfa <= 0 || r <= 0f) return
        estrela.reset()
        // estrela de quatro pontas, com o miolo fino (brilho, não asterisco)
        estrela.moveTo(cx, cy - r)
        estrela.quadTo(cx + r * 0.18f, cy - r * 0.18f, cx + r, cy)
        estrela.quadTo(cx + r * 0.18f, cy + r * 0.18f, cx, cy + r)
        estrela.quadTo(cx - r * 0.18f, cy + r * 0.18f, cx - r, cy)
        estrela.quadTo(cx - r * 0.18f, cy - r * 0.18f, cx, cy - r)
        p.shader = null; p.style = Paint.Style.FILL
        p.color = Color.argb(alfa, 255, 255, 255)
        c.drawPath(estrela, p)
    }

    override fun onDraw(c: Canvas) {
        val s = min(width, height).toFloat()
        if (s <= 0f) return
        val cx = width / 2f; val cy = height / 2f
        val traco = s * 0.075f
        val rAnel = s / 2f - traco
        // anel do tempo (branco liso): trilha discreta + o que falta, do topo no sentido horário
        if (ativo) {
            arco.set(cx - rAnel, cy - rAnel, cx + rAnel, cy + rAnel)
            p.shader = null; p.style = Paint.Style.STROKE; p.strokeWidth = traco; p.strokeCap = Paint.Cap.ROUND
            p.color = Color.argb(70, 255, 255, 255)
            c.drawArc(arco, 0f, 360f, false, p)
            val pulso = if (ultimoMinuto && animacoesLigadas()) (0.55f + 0.45f * (0.5f + 0.5f * sin(fase * 2 * Math.PI.toFloat() * 2))) else 1f
            p.color = Color.argb((255 * pulso).toInt(), 255, 255, 255)
            if (fracao > 0.003f) c.drawArc(arco, -90f, 360f * fracao, false, p)
        }

        // lua crescente lisa, branca (estilo ícone, sem relevo)
        val r = s * (if (ativo) 0.24f else 0.30f)
        val mx = cx - s * 0.03f; val my = cy + s * 0.03f
        val camada = c.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), null)
        p.shader = null; p.style = Paint.Style.FILL; p.color = Color.WHITE
        c.drawCircle(mx, my, r, p)
        p.xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
        c.drawCircle(mx + r * 0.58f, my - r * 0.40f, r * 0.86f, p)
        p.xfermode = null
        c.restoreToCount(camada)

        // estrelas: cintilam com o timer ligado; desligado, só uma bem discreta
        val base = s * 0.085f
        val estrelas = arrayOf(floatArrayOf(0.74f, 0.24f, 1f, 0f), floatArrayOf(0.86f, 0.46f, 0.62f, 0.33f), floatArrayOf(0.58f, 0.13f, 0.5f, 0.66f))
        estrelas.forEachIndexed { i, e ->
            val (fx, fy, tam, atraso) = e.toList()
            if (!ativo) { if (i < 2) desenharEstrela(c, width * fx, height * fy, base * tam * 0.85f, 235); return@forEachIndexed }
            val t = if (animacoesLigadas()) ((fase + atraso) % 1f) else 0.5f
            val brilho = (0.5f - 0.5f * kotlin.math.cos(t * 2 * Math.PI.toFloat()))   // 0 → 1 → 0
            desenharEstrela(c, width * fx, height * fy, base * tam * (0.6f + 0.5f * brilho), (70 + 185 * brilho).toInt())
        }
    }
}

/**
 * Cadeado em estilo ícone (branco, liso, fechadura vazada).
 * Abre (a alça sobe e gira) e fecha com um balanço curto; [abrir]/[fechar] animam.
 */
class IconeCadeado(ctx: Context) : View(ctx) {
    /** 0 = fechado, 1 = aberto. */
    var abertura = 0f
        set(v) { field = v; invalidate() }

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val corpo = RectF()
    private val alca = Path()
    private var anim: ValueAnimator? = null

    fun fechar(aoTerminar: (() -> Unit)? = null) = mover(0f, aoTerminar)
    fun abrir(aoTerminar: (() -> Unit)? = null) = mover(1f, aoTerminar)

    private fun mover(alvo: Float, aoTerminar: (() -> Unit)?) {
        anim?.cancel()
        if (!animacoesLigadas() || !isAttachedToWindow) { abertura = alvo; aoTerminar?.invoke(); return }
        anim = ValueAnimator.ofFloat(abertura, alvo).apply {
            duration = 300; interpolator = OvershootInterpolator(2.2f)
            addUpdateListener { abertura = it.animatedValue as Float }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: android.animation.Animator) { aoTerminar?.invoke() }
            })
            start()
        }
        // balanço do corpo, como um cadeado de verdade ao ser mexido
        animate().cancel(); rotation = 0f
        animate().rotation(if (alvo > 0.5f) -9f else 7f).setDuration(90).withEndAction {
            animate().rotation(if (alvo > 0.5f) 5f else -4f).setDuration(110).withEndAction {
                animate().rotation(0f).setDuration(120).start()
            }.start()
        }.start()
    }

    override fun onDetachedFromWindow() { anim?.cancel(); super.onDetachedFromWindow() }

    override fun onDraw(c: Canvas) {
        val s = min(width, height).toFloat()
        if (s <= 0f) return
        val ox = (width - s) / 2f; val oy = (height - s) / 2f
        val a = abertura.coerceIn(-0.2f, 1.25f)

        // corpo
        corpo.set(ox + s * 0.20f, oy + s * 0.46f, ox + s * 0.80f, oy + s * 0.90f)
        val raio = s * 0.10f

        // alça: U invertido em traço branco; aberta, sobe e gira em torno da perna direita
        val esp = s * 0.10f
        val xe = ox + s * 0.34f; val xd = ox + s * 0.66f
        val topo = oy + s * 0.12f
        val baseY = corpo.top + s * 0.04f
        alca.reset()
        alca.moveTo(xe, baseY)
        alca.lineTo(xe, oy + s * 0.30f)
        alca.cubicTo(xe, topo - s * 0.02f, xd, topo - s * 0.02f, xd, oy + s * 0.30f)
        alca.lineTo(xd, baseY)
        c.save()
        c.translate(0f, -s * 0.12f * a)
        c.rotate(-24f * a, xd, baseY)
        p.shader = null; p.xfermode = null
        p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND; p.strokeWidth = esp
        p.color = Color.WHITE
        c.drawPath(alca, p)
        c.restore()

        // corpo branco liso com a fechadura vazada
        val camada = c.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), null)
        p.style = Paint.Style.FILL; p.color = Color.WHITE
        c.drawRoundRect(corpo, raio, raio, p)
        p.xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
        val kx = corpo.centerX(); val ky = corpo.top + corpo.height() * 0.42f
        c.drawCircle(kx, ky, s * 0.06f, p)
        c.drawRoundRect(kx - s * 0.025f, ky, kx + s * 0.025f, ky + s * 0.14f, s * 0.02f, s * 0.02f, p)
        p.xfermode = null
        c.restoreToCount(camada)
    }
}
