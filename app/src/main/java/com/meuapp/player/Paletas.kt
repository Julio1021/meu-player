package com.meuapp.player

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.view.View
import android.widget.FrameLayout

/** Lista dos temas (para a escolha em Ajustes), com as cores da amostra. */
object Temas {
    class Tema(val id: Int, val nome: String, val desc: String, val fundo: Int, val destaque: Int, val fundo2: Int? = null, val claro: Boolean = true)

    val lista: List<Tema> by lazy {
        listOf(
            Tema(App.TEMA_VIDRO, "Vidro", "Grafite e laranja", 0xFF1A1A1E.toInt(), 0xFFFF9F0A.toInt(), fundo2 = 0xFF6B3A08.toInt(), claro = false),
            Tema(App.TEMA_SAFIRA, "Safira", "Azul-noite e azul elétrico", 0xFF0B1124.toInt(), 0xFF5B9BFF.toInt(), fundo2 = 0xFF1E3F8F.toInt(), claro = false),
            Tema(App.TEMA_ESMERALDA, "Esmeralda", "Vidro sobre verde forte", 0xFFF1FBF6.toInt(), 0xFF087A56.toInt(), fundo2 = 0xFF6FD3A8.toInt()),
            Tema(App.TEMA_RUBI, "Rubi", "Vermelho-rubi, coral e damasco", 0xFFFFF4EF.toInt(), 0xFFC42638.toInt(), fundo2 = 0xFFF5A07F.toInt()),
            Tema(App.TEMA_LAVANDA, "Lavanda", "Índigo, lilás e azul-céu", 0xFFF5F3FF.toInt(), 0xFF5A48D8.toInt(), fundo2 = 0xFFB3AAF7.toInt())
        )
    }

    /** Bolinha com o fundo do tema (base e brilho) e um ponto na cor principal. */
    fun amostra(ctx: Context, t: Tema, tamanhoDp: Int): View {
        val tam = Ui.dp(ctx, tamanhoDp.toFloat())
        val fundo = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(t.fundo, t.fundo, t.fundo2 ?: t.fundo))
        fundo.shape = GradientDrawable.OVAL
        fundo.setStroke(Ui.dp(ctx, 1f), 0x33808080)
        val ponto = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(t.destaque); setStroke(Ui.dp(ctx, 1.5f), 0x66FFFFFF) }
        val camadas = LayerDrawable(arrayOf(fundo, ponto))
        val m = tam * 3 / 10
        camadas.setLayerInset(1, m, m, m, m)
        // a moldura mantém o tamanho em qualquer lugar onde a amostra for colocada
        return FrameLayout(ctx).apply {
            addView(View(ctx).apply { background = camadas }, FrameLayout.LayoutParams(tam, tam))
        }
    }
}
