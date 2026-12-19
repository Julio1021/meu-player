package com.meuapp.player

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import android.view.animation.LinearInterpolator

/**
 * Três barrinhas que dançam ao lado do vídeo que está tocando (como nos apps de música).
 * Com o vídeo pausado, ficam paradas e baixas. Só desenho: não mexe no player.
 */
class Equalizador(ctx: Context, cor: Int, private val tocando: () -> Boolean) : View(ctx) {
    private val tinta = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = cor; style = Paint.Style.FILL }
    private val r = RectF()
    private var fase = 0f
    private var ultimoLigado = true
    private val animador = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1400; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
        addUpdateListener {
            fase = it.animatedValue as Float
            // pausado, só redesenha quando muda (não gasta bateria à toa)
            val l = runCatching { tocando() }.getOrDefault(false)
            if (l || l != ultimoLigado) { ultimoLigado = l; invalidate() }
        }
    }

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); if (!animador.isStarted) animador.start() }
    override fun onDetachedFromWindow() { animador.cancel(); super.onDetachedFromWindow() }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val n = 3
        val vao = w * 0.16f
        val larg = (w - vao * (n - 1)) / n
        val ligado = runCatching { tocando() }.getOrDefault(false)
        for (i in 0 until n) {
            // cada barra em seu ritmo; pausado, baixas e paradas
            val alt = if (ligado) {
                // frequências inteiras: a volta do ciclo não dá salto
                val x = (fase * 2 * Math.PI * intArrayOf(2, 3, 2)[i] + i * 2.1).toFloat()
                0.3f + 0.7f * (0.5f + 0.5f * kotlin.math.sin(x))
            } else floatArrayOf(0.35f, 0.6f, 0.45f)[i]
            val left = i * (larg + vao)
            r.set(left, h * (1f - alt), left + larg, h)
            canvas.drawRoundRect(r, larg / 2, larg / 2, tinta)
        }
    }
}
