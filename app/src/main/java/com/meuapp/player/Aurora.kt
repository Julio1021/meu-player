package com.meuapp.player

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable

/**
 * Tema "Aurora": azul-noite com brilhos roxo e dourado ao fundo, cartão
 * principal em azul-royal, cartões de vidro escuro, ícones dourados e
 * verde/coral para o que é positivo/negativo.
 */
object Aurora : Brilho {
    private val cores: Map<Int, Int> by lazy {
        mapOf(
            R.color.mp_fundo to Color.TRANSPARENT,              // deixa ver o fundo com os brilhos
            R.color.mp_superficie to 0xCC1A1D28.toInt(),
            R.color.mp_superficie2 to 0xFF262A37.toInt(),
            R.color.mp_linha to 0x26FFFFFF,
            R.color.mp_texto to 0xFFF4F6FB.toInt(),
            R.color.mp_texto2 to 0xFFA4AABD.toInt(),
            R.color.mp_destaque to 0xFF5B7CFF.toInt(),
            R.color.mp_destaque_suave to 0x335B7CFF,
            R.color.mp_sobre_destaque to 0xFFFFFFFF.toInt(),
            R.color.mp_alerta to 0xFFF2C14E.toInt(),
            R.color.mp_alerta_suave to 0x29F2C14E,
            R.color.mp_ok to 0xFF5FD39A.toInt(),
            R.color.mp_ok_suave to 0x295FD39A,
            R.color.mp_erro to 0xFFF87171.toInt(),
            R.color.mp_erro_suave to 0x29F87171,
            R.color.mp_nav to 0xE6151925.toInt(),
            R.color.mp_miniatura to 0xFF232735.toInt(),
            R.color.mp_card_inicio to 0xFF3D5EF0.toInt(),
            R.color.mp_card_fim to 0xFF2A3BB0.toInt(),
            // ícones dourados em círculos escuros (como os botões de ação)
            R.color.mp_icone to 0xFFF2C14E.toInt(),
            R.color.mp_icone_fundo to 0xFF262A37.toInt()
        )
    }

    override fun cor(id: Int): Int? = cores[id]
    override val solido get() = SOLIDO
    override val estilo get() = R.style.Theme_MeuPlayer_Aurora
    override val estiloVideo get() = R.style.Theme_MeuPlayer_Aurora_Video
    override val heroi = Brilho.Heroi(
        texto = 0xFFFFFFFF.toInt(), texto2 = 0xC8FFFFFF.toInt(),
        barra = 0xFFFFFFFF.toInt(), trilho = 0x33FFFFFF,
        quadro = 0x1FFFFFFF, quadroBorda = 0x2EFFFFFF,
        icone = 0xFFFFFFFF.toInt(), iconeFundo1 = 0xCC4FB3A9.toInt(), iconeFundo2 = 0xCCB0739E.toInt()
    )

    /** Fundo sólido (para janelas que ficam por cima do site). */
    const val SOLIDO = 0xFF0E1220.toInt()

    /** Cartão de vidro escuro com borda clara fina. */
    override fun cartao(raio: Float, borda: Int) = GradientDrawable(
        GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xD91D2130.toInt(), 0xBF161925.toInt())
    ).apply { cornerRadius = raio; setStroke(borda, 0x24FFFFFF) }

    /** Cartão principal (destaque): azul-royal em degradê, como o cartão do saldo. */
    override fun cartaoDestaque(raio: Float, borda: Int) = GradientDrawable(
        GradientDrawable.Orientation.TL_BR, intArrayOf(0xFF4A68F2.toInt(), 0xFF3350D8.toInt(), 0xFF2637A8.toInt())
    ).apply { cornerRadius = raio; setStroke(borda, 0x33FFFFFF) }

    /** Fundo das telas: azul-noite com brilho roxo em cima e dourado embaixo. */
    override fun fundo(ctx: Context): Drawable {
        val dm = ctx.resources.displayMetrics
        val maior = maxOf(dm.widthPixels, dm.heightPixels).toFloat()
        fun brilho(cor: Int, x: Float, y: Float, raio: Float) = GradientDrawable().apply {
            gradientType = GradientDrawable.RADIAL_GRADIENT
            colors = intArrayOf(cor, cor and 0x00FFFFFF)
            setGradientCenter(x, y)
            gradientRadius = raio
        }
        return LayerDrawable(arrayOf(
            GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xFF0C1020.toInt(), 0xFF080A14.toInt())),
            brilho(0x6B6A3BD6, 1.0f, 0.0f, maxOf(dm.widthPixels.toFloat(), maior * 0.45f)),
            brilho(0x332F4FD8, 0.0f, 0.18f, maior * 0.40f),
            brilho(0x4DC79A3E, 0.95f, 0.95f, maior * 0.45f),
            brilho(0x266A3BD6, 0.05f, 1.0f, maior * 0.35f)
        ))
    }
}
