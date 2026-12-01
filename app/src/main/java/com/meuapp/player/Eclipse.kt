package com.meuapp.player

import android.content.Context
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable

/**
 * Tema "Eclipse": preto-obsidiana com um eclipse no alto — um disco escuro
 * cercado por uma coroa de luz âmbar —, brilho turquesa embaixo, cartões de
 * vidro esfumado e um cartão principal em metal derretido (âmbar → cobre).
 */
object Eclipse : Brilho {
    private const val TINTA = 0xFF1A0E04.toInt()   // "tinta" escura sobre o âmbar

    private val cores: Map<Int, Int> by lazy {
        mapOf(
            R.color.mp_fundo to android.graphics.Color.TRANSPARENT,
            R.color.mp_superficie to 0xC714171B.toInt(),
            R.color.mp_superficie2 to 0xFF1F2328.toInt(),
            R.color.mp_linha to 0x21FFFFFF,
            R.color.mp_texto to 0xFFF6F1E9.toInt(),            // branco quente
            R.color.mp_texto2 to 0xFF9BA4AA.toInt(),
            R.color.mp_destaque to 0xFFFF9A3C.toInt(),         // âmbar
            R.color.mp_destaque_suave to 0x2EFF9A3C,
            R.color.mp_sobre_destaque to TINTA,
            R.color.mp_alerta to 0xFFFFC857.toInt(),
            R.color.mp_alerta_suave to 0x29FFC857,
            R.color.mp_ok to 0xFF2DD4BF.toInt(),               // turquesa
            R.color.mp_ok_suave to 0x292DD4BF,
            R.color.mp_erro to 0xFFFF6B5B.toInt(),
            R.color.mp_erro_suave to 0x29FF6B5B,
            R.color.mp_nav to 0xEB0B0D10.toInt(),
            R.color.mp_miniatura to 0xFF1A1D21.toInt(),
            R.color.mp_card_inicio to 0xFFFFB547.toInt(),
            R.color.mp_card_fim to 0xFFD9480F.toInt(),
            R.color.mp_icone to 0xFFFFB547.toInt(),
            R.color.mp_icone_fundo to 0xFF1F2328.toInt()
        )
    }

    override fun cor(id: Int): Int? = cores[id]
    override val solido = 0xFF08090B.toInt()
    override val estilo get() = R.style.Theme_MeuPlayer_Eclipse
    override val estiloVideo get() = R.style.Theme_MeuPlayer_Eclipse_Video
    override val heroi = Brilho.Heroi(
        texto = TINTA, texto2 = 0xB31A0E04.toInt(),
        barra = TINTA, trilho = 0x2E000000,
        quadro = 0x1F000000, quadroBorda = 0x26000000,
        icone = 0xFFFFC062.toInt(), iconeFundo1 = 0xE61A0E04.toInt(), iconeFundo2 = 0xE61A0E04.toInt()
    )

    /** Vidro esfumado, com um filete de luz âmbar na borda. */
    override fun cartao(raio: Float, borda: Int) = GradientDrawable(
        GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xD91A1D22.toInt(), 0xC2111317.toInt())
    ).apply { cornerRadius = raio; setStroke(borda, 0x1FFFC062) }

    /** Metal derretido: âmbar claro → laranja → cobre. */
    override fun cartaoDestaque(raio: Float, borda: Int) = GradientDrawable(
        GradientDrawable.Orientation.TL_BR, intArrayOf(0xFFFFC062.toInt(), 0xFFFF8A3D.toInt(), 0xFFD9480F.toInt())
    ).apply { cornerRadius = raio; setStroke(borda, 0x40FFE0B0) }

    override fun fundo(ctx: Context): Drawable {
        val dm = ctx.resources.displayMetrics
        val larg = dm.widthPixels.toFloat()
        val maior = maxOf(dm.widthPixels, dm.heightPixels).toFloat()
        fun radial(cores: IntArray, x: Float, y: Float, raio: Float) = GradientDrawable().apply {
            gradientType = GradientDrawable.RADIAL_GRADIENT
            colors = cores
            setGradientCenter(x, y)
            gradientRadius = raio
        }
        return LayerDrawable(arrayOf(
            GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xFF0B0D10.toInt(), 0xFF060708.toInt())),
            // turquesa subindo do canto de baixo
            radial(intArrayOf(0x4014B8A6, 0x0014B8A6), 0.0f, 0.92f, maior * 0.48f),
            radial(intArrayOf(0x1F2DD4BF, 0x002DD4BF), 1.0f, 0.62f, maior * 0.30f),
            // halo largo e quente atrás do eclipse
            radial(intArrayOf(0x40FF8A3D, 0x00FF8A3D), 0.82f, 0.07f, larg * 0.95f),
            // o eclipse: disco escuro + coroa âmbar (anel de luz)
            radial(intArrayOf(0xFF07080A.toInt(), 0xFF07080A.toInt(), 0xFF0A0B0D.toInt(), 0xE6FFC062.toInt(),
                0x8CFF8A3D.toInt(), 0x26D9480F, 0x00D9480F), 0.82f, 0.07f, larg * 0.42f)
        ))
    }
}
