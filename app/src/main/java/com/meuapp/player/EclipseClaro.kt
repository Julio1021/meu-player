package com.meuapp.player

import android.content.Context
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable

/**
 * Tema "Eclipse claro": a versão clara do Eclipse, sem o sol — fundo de papel
 * quente com o verde forte do Eclipse subindo da base, cartões brancos de vidro e
 * botões em laranja-queimado (escuro o bastante para ler bem sobre o branco).
 */
object EclipseClaro : Brilho {
    private const val LARANJA = 0xFFC2570C.toInt()   // contraste ≈ 4,9:1 sobre branco
    private const val TINTA = 0xFF3A1F06.toInt()     // texto escuro sobre o cartão âmbar

    private val cores: Map<Int, Int> by lazy {
        mapOf(
            R.color.mp_fundo to android.graphics.Color.TRANSPARENT,
            R.color.mp_superficie to 0xEBFFFFFF.toInt(),
            R.color.mp_superficie2 to 0xFFF4EDE3.toInt(),
            R.color.mp_linha to 0x1F6B4320,
            R.color.mp_texto to 0xFF211B15.toInt(),
            R.color.mp_texto2 to 0xFF6E655C.toInt(),
            R.color.mp_destaque to LARANJA,
            R.color.mp_destaque_suave to 0x1FF08A2E,
            R.color.mp_sobre_destaque to 0xFFFFFFFF.toInt(),
            R.color.mp_alerta to 0xFFA8690F.toInt(),
            R.color.mp_alerta_suave to 0x24F2B035,
            R.color.mp_ok to 0xFF0E8C80.toInt(),              // turquesa escuro (legível no claro)
            R.color.mp_ok_suave to 0x1F14B8A6,
            R.color.mp_erro to 0xFFD0453A.toInt(),
            R.color.mp_erro_suave to 0x1FD0453A,
            R.color.mp_nav to 0xF2FFFBF6.toInt(),
            R.color.mp_miniatura to 0xFFF0E7DB.toInt(),
            R.color.mp_card_inicio to 0xFFFFC978.toInt(),
            R.color.mp_card_fim to 0xFFF08A3E.toInt(),
            R.color.mp_icone to LARANJA,
            R.color.mp_icone_fundo to 0x1FF08A2E
        )
    }

    override fun cor(id: Int): Int? = cores[id]
    override val solido = 0xFFFBF7F1.toInt()
    override val estilo get() = R.style.Theme_MeuPlayer_EclipseClaro
    override val estiloVideo get() = R.style.Theme_MeuPlayer_EclipseClaro_Video
    override val heroi = Brilho.Heroi(
        texto = TINTA, texto2 = 0xB83A1F06.toInt(),
        barra = TINTA, trilho = 0x2E3A1F06,
        quadro = 0x40FFFFFF, quadroBorda = 0x59FFFFFF,
        icone = 0xFFFFD08A.toInt(), iconeFundo1 = 0xF03A1F06.toInt(), iconeFundo2 = 0xF03A1F06.toInt()
    )

    /** Vidro branco com filete âmbar. */
    override fun cartao(raio: Float, borda: Int) = GradientDrawable(
        GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xF2FFFFFF.toInt(), 0xE6FFFDFA.toInt())
    ).apply { cornerRadius = raio; setStroke(borda, 0x24C2570C) }

    /** Âmbar claro → mel: quente, mas claro o bastante para o texto escuro. */
    override fun cartaoDestaque(raio: Float, borda: Int) = GradientDrawable(
        GradientDrawable.Orientation.TL_BR, intArrayOf(0xFFFFE3B3.toInt(), 0xFFFFC77E.toInt(), 0xFFF9A65A.toInt())
    ).apply { cornerRadius = raio; setStroke(borda, 0x33C2570C) }

    /** Papel quente no alto e o verde forte do Eclipse subindo da base (sem o sol). */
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
            // papel quente no alto descendo para um verde-água na base
            GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xFFFCF8F2.toInt(), 0xFFF3F3EC.toInt(), 0xFFDDF0EA.toInt())),
            brilho(0x38FFB547, 1.0f, 0.0f, maior * 0.45f),     // âmbar suave no alto
            // o verde forte do Eclipse, subindo do canto de baixo
            brilho(0x8C0FA394.toInt(), 0.0f, 1.0f, maior * 0.62f),
            brilho(0x5214B8A6, 1.0f, 0.70f, maior * 0.38f),
            brilho(0x2E0E8C80, 0.5f, 1.0f, maior * 0.40f)
        ))
    }
}
