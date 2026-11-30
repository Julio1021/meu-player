package com.meuapp.player

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable

/**
 * Tema "Vidro": inspirado no visual da Apple — fundo grafite com brilhos
 * laranja, cartões de vidro fosco (translúcidos, com borda clara) e destaque
 * no laranja do sistema da Apple.
 */
object Vidro {
    private val cores: Map<Int, Int> by lazy {
        mapOf(
            R.color.mp_fundo to Color.TRANSPARENT,          // deixa ver o fundo com brilho
            R.color.mp_superficie to 0x1CFFFFFF,
            R.color.mp_superficie2 to 0x2BFFFFFF,
            R.color.mp_linha to 0x30FFFFFF,
            R.color.mp_texto to 0xFFF5F5F7.toInt(),
            R.color.mp_texto2 to 0xFFA6A6AE.toInt(),
            R.color.mp_destaque to 0xFFFF9F0A.toInt(),
            R.color.mp_destaque_suave to 0x33FF9F0A,
            R.color.mp_sobre_destaque to 0xFF1C1C1E.toInt(),
            R.color.mp_alerta to 0xFFFFD60A.toInt(),
            R.color.mp_alerta_suave to 0x26FFD60A,
            R.color.mp_ok to 0xFF30D158.toInt(),
            R.color.mp_ok_suave to 0x2630D158,
            R.color.mp_erro to 0xFFFF453A.toInt(),
            R.color.mp_erro_suave to 0x26FF453A,
            R.color.mp_nav to 0xD9242427.toInt(),
            R.color.mp_miniatura to 0xFF2C2C2E.toInt(),
            R.color.mp_card_inicio to 0xFFFF9F0A.toInt(),
            R.color.mp_card_fim to 0xFFFF5E00.toInt()
        )
    }

    /** Cor do tema Vidro para [id], ou null se não houver troca. */
    fun cor(id: Int): Int? = cores[id]

    /** Fundo sólido (para janelas que ficam por cima do site). */
    const val SOLIDO = 0xFF1C1C1E.toInt()

    /** Cartão de vidro: leve degradê de cima para baixo e borda clara. */
    fun cartao(raio: Float, borda: Int) = GradientDrawable(
        GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0x30FFFFFF, 0x14FFFFFF)
    ).apply { cornerRadius = raio; setStroke(borda, 0x33FFFFFF) }

    /** Fundo das telas: grafite com brilhos laranja e um reflexo cinza. */
    fun fundo(ctx: Context): Drawable {
        val dm = ctx.resources.displayMetrics
        val maior = maxOf(dm.widthPixels, dm.heightPixels).toFloat()
        fun brilho(cor: Int, x: Float, y: Float, raio: Float) = GradientDrawable().apply {
            gradientType = GradientDrawable.RADIAL_GRADIENT
            colors = intArrayOf(cor, cor and 0x00FFFFFF)
            setGradientCenter(x, y)
            gradientRadius = raio
        }
        return LayerDrawable(arrayOf(
            GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xFF2A2A2F.toInt(), 0xFF141416.toInt())),
            brilho(0x73FF9500, 0.92f, 0.04f, maior * 0.55f),
            brilho(0x47FF6200, 0.0f, 0.78f, maior * 0.45f),
            brilho(0x1FFFFFFF, 0.15f, 0.12f, maior * 0.30f)
        ))
    }
}
