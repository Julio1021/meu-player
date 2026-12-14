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
 * Lua do timer de suspensão, desenhada (não é um caractere da fonte, que muda de celular para
 * celular): crescente com luz quente e crateras, halo suave, anel do tempo que falta e
 * estrelinhas que cintilam enquanto o timer está ligado. No último minuto o anel pulsa.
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
        p.color = Color.argb(alfa, 255, 248, 220)
        c.drawPath(estrela, p)
    }

    override fun onDraw(c: Canvas) {
        val s = min(width, height).toFloat()
        if (s <= 0f) return
        val cx = width / 2f; val cy = height / 2f
        val traco = s * 0.075f
        val rAnel = s / 2f - traco
        // anel do tempo: trilha + o que falta (do topo, no sentido horário)
        if (ativo) {
            arco.set(cx - rAnel, cy - rAnel, cx + rAnel, cy + rAnel)
            p.shader = null; p.style = Paint.Style.STROKE; p.strokeWidth = traco; p.strokeCap = Paint.Cap.ROUND
            p.color = Color.argb(60, 255, 255, 255)
            c.drawArc(arco, 0f, 360f, false, p)
            val pulso = if (ultimoMinuto && animacoesLigadas()) (0.55f + 0.45f * (0.5f + 0.5f * sin(fase * 2 * Math.PI.toFloat() * 2))) else 1f
            p.color = Color.argb((255 * pulso).toInt(), 255, 226, 140)
            if (fracao > 0.003f) c.drawArc(arco, -90f, 360f * fracao, false, p)
        }

        // lua: um pouco para a esquerda e para baixo, para as estrelas caberem em cima à direita
        val r = s * (if (ativo) 0.25f else 0.31f)
        val mx = cx - s * 0.04f; val my = cy + s * 0.03f
        // halo quente
        p.style = Paint.Style.FILL
        p.shader = RadialGradient(mx, my, r * 1.9f,
            intArrayOf(Color.argb(if (ativo) 110 else 70, 255, 214, 120), Color.argb(0, 255, 214, 120)), null, Shader.TileMode.CLAMP)
        c.drawCircle(mx, my, r * 1.9f, p)

        // crescente: disco com luz vinda do alto à esquerda, menos um disco deslocado
        val camada = c.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), null)
        p.shader = RadialGradient(mx - r * 0.45f, my - r * 0.5f, r * 1.7f,
            intArrayOf(Color.rgb(255, 250, 228), Color.rgb(250, 222, 140), Color.rgb(214, 160, 52)),
            floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(mx, my, r, p)
        // crateras (só aparecem na parte acesa)
        p.shader = null
        p.color = Color.argb(46, 120, 78, 10)
        c.drawCircle(mx - r * 0.42f, my + r * 0.12f, r * 0.16f, p)
        c.drawCircle(mx - r * 0.18f, my + r * 0.55f, r * 0.10f, p)
        c.drawCircle(mx - r * 0.55f, my - r * 0.38f, r * 0.08f, p)
        // a sombra que forma o crescente
        p.xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
        c.drawCircle(mx + r * 0.62f, my - r * 0.42f, r * 0.92f, p)
        p.xfermode = null
        c.restoreToCount(camada)

        // estrelas: cintilam com o timer ligado; desligado, só uma bem discreta
        val base = s * 0.085f
        val estrelas = arrayOf(floatArrayOf(0.74f, 0.24f, 1f, 0f), floatArrayOf(0.86f, 0.46f, 0.62f, 0.33f), floatArrayOf(0.58f, 0.13f, 0.5f, 0.66f))
        estrelas.forEachIndexed { i, e ->
            val (fx, fy, tam, atraso) = e.toList()
            if (!ativo) { if (i == 0) desenharEstrela(c, width * fx, height * fy, base * tam * 0.9f, 150); return@forEachIndexed }
            val t = if (animacoesLigadas()) ((fase + atraso) % 1f) else 0.5f
            val brilho = (0.5f - 0.5f * kotlin.math.cos(t * 2 * Math.PI.toFloat()))   // 0 → 1 → 0
            desenharEstrela(c, width * fx, height * fy, base * tam * (0.55f + 0.55f * brilho), (40 + 215 * brilho).toInt())
        }
    }
}

/**
 * Cadeado de metal: alça de aço escovado e corpo de latão com brilho, sombra e fechadura.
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
        corpo.set(ox + s * 0.17f, oy + s * 0.44f, ox + s * 0.83f, oy + s * 0.92f)
        val raio = s * 0.11f

        // alça (aço): U invertido; aberta, sobe e gira em torno da perna direita
        val esp = s * 0.105f
        val xe = ox + s * 0.32f; val xd = ox + s * 0.68f
        val topo = oy + s * 0.10f
        val baseY = corpo.top + s * 0.06f
        alca.reset()
        alca.moveTo(xe, baseY)
        alca.lineTo(xe, oy + s * 0.30f)
        alca.cubicTo(xe, topo - s * 0.02f, xd, topo - s * 0.02f, xd, oy + s * 0.30f)
        alca.lineTo(xd, baseY)
        c.save()
        c.translate(0f, -s * 0.13f * a)
        c.rotate(-24f * a, xd, baseY)
        p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND; p.strokeWidth = esp
        p.shader = LinearGradient(xe - esp, 0f, xd + esp, 0f,
            intArrayOf(Color.rgb(130, 138, 148), Color.rgb(244, 246, 249), Color.rgb(160, 168, 178), Color.rgb(232, 236, 240), Color.rgb(120, 128, 138)),
            floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f), Shader.TileMode.CLAMP)
        c.drawPath(alca, p)
        // reflexo fino na alça
        p.shader = null; p.strokeWidth = esp * 0.22f; p.color = Color.argb(150, 255, 255, 255)
        c.save(); c.translate(-esp * 0.18f, -esp * 0.1f); c.drawPath(alca, p); c.restore()
        c.restore()

        // sombra do corpo
        p.style = Paint.Style.FILL; p.shader = null
        p.color = Color.argb(70, 0, 0, 0)
        c.drawRoundRect(corpo.left + s * 0.02f, corpo.top + s * 0.04f, corpo.right + s * 0.02f, corpo.bottom + s * 0.04f, raio, raio, p)
        // latão: claro em cima, escuro embaixo
        p.shader = LinearGradient(0f, corpo.top, 0f, corpo.bottom,
            intArrayOf(Color.rgb(255, 236, 150), Color.rgb(236, 190, 70), Color.rgb(196, 140, 26), Color.rgb(150, 100, 10)),
            floatArrayOf(0f, 0.35f, 0.75f, 1f), Shader.TileMode.CLAMP)
        c.drawRoundRect(corpo, raio, raio, p)
        // brilho no topo e borda escura embaixo (relevo)
        p.shader = LinearGradient(0f, corpo.top, 0f, corpo.top + (corpo.height() * 0.45f),
            intArrayOf(Color.argb(150, 255, 255, 255), Color.argb(0, 255, 255, 255)), null, Shader.TileMode.CLAMP)
        c.drawRoundRect(corpo.left + s * 0.04f, corpo.top + s * 0.02f, corpo.right - s * 0.04f, corpo.top + corpo.height() * 0.45f, raio * 0.8f, raio * 0.8f, p)
        p.shader = null; p.style = Paint.Style.STROKE; p.strokeWidth = s * 0.025f; p.color = Color.argb(110, 90, 55, 0)
        c.drawRoundRect(corpo, raio, raio, p)

        // fechadura
        p.style = Paint.Style.FILL
        val kx = corpo.centerX(); val ky = corpo.top + corpo.height() * 0.42f
        p.color = Color.rgb(66, 42, 6)
        c.drawCircle(kx, ky, s * 0.065f, p)
        val fenda = Path().apply {
            moveTo(kx - s * 0.035f, ky); lineTo(kx + s * 0.035f, ky)
            lineTo(kx + s * 0.05f, ky + s * 0.17f); lineTo(kx - s * 0.05f, ky + s * 0.17f); close()
        }
        c.drawPath(fenda, p)
        p.color = Color.argb(90, 255, 240, 200)
        c.drawCircle(kx - s * 0.02f, ky - s * 0.025f, s * 0.018f, p)
    }
}
