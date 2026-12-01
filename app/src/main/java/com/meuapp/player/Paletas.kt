package com.meuapp.player

/**
 * Temas claros com paleta própria (sem branco puro):
 * - Menta: verde-sálvia suave com destaque em verde-esmeralda.
 * - Rubi: areia quente com destaque em vermelho-rubi e toque de coral.
 */
object Menta {
    private val cores: Map<Int, Int> by lazy {
        mapOf(
            R.color.mp_fundo to 0xFFE6F1EA.toInt(),
            R.color.mp_superficie to 0xFFF2F8F4.toInt(),
            R.color.mp_superficie2 to 0xFFD8E9DF.toInt(),
            R.color.mp_linha to 0xFFC6DDCF.toInt(),
            R.color.mp_texto to 0xFF12281C.toInt(),
            R.color.mp_texto2 to 0xFF4D6A5A.toInt(),
            R.color.mp_destaque to 0xFF1C8457.toInt(),
            R.color.mp_destaque_suave to 0x261C8457,
            R.color.mp_sobre_destaque to 0xFFFFFFFF.toInt(),
            R.color.mp_alerta to 0xFF9A6200.toInt(),
            R.color.mp_alerta_suave to 0x249A6200,
            R.color.mp_ok to 0xFF16804B.toInt(),
            R.color.mp_ok_suave to 0x2216804B,
            R.color.mp_erro to 0xFFC0392B.toInt(),
            R.color.mp_erro_suave to 0x22C0392B,
            R.color.mp_nav to 0xF5EDF6F0.toInt(),
            R.color.mp_miniatura to 0xFFD2E4D9.toInt(),
            R.color.mp_card_inicio to 0xFF1C8457.toInt(),
            R.color.mp_card_fim to 0xFF2BA39A.toInt()
        )
    }

    fun cor(id: Int): Int? = cores[id]
}

object Rubi {
    private val cores: Map<Int, Int> by lazy {
        mapOf(
            R.color.mp_fundo to 0xFFF5ECE6.toInt(),
            R.color.mp_superficie to 0xFFFBF5F1.toInt(),
            R.color.mp_superficie2 to 0xFFEEDFD6.toInt(),
            R.color.mp_linha to 0xFFE3CFC3.toInt(),
            R.color.mp_texto to 0xFF2B1614.toInt(),
            R.color.mp_texto2 to 0xFF7B5850.toInt(),
            R.color.mp_destaque to 0xFFC3283A.toInt(),
            R.color.mp_destaque_suave to 0x24C3283A,
            R.color.mp_sobre_destaque to 0xFFFFFFFF.toInt(),
            R.color.mp_alerta to 0xFF9C5A00.toInt(),
            R.color.mp_alerta_suave to 0x249C5A00,
            R.color.mp_ok to 0xFF1E7D4F.toInt(),
            R.color.mp_ok_suave to 0x221E7D4F,
            R.color.mp_erro to 0xFFB3261E.toInt(),
            R.color.mp_erro_suave to 0x22B3261E,
            R.color.mp_nav to 0xF5F8F0EB.toInt(),
            R.color.mp_miniatura to 0xFFEBDCD2.toInt(),
            R.color.mp_card_inicio to 0xFFC3283A.toInt(),
            R.color.mp_card_fim to 0xFFE8743B.toInt()
        )
    }

    fun cor(id: Int): Int? = cores[id]
}

/** Lista dos temas (para a escolha em Ajustes), com as cores da amostra. */
object Temas {
    class Tema(val id: Int, val nome: String, val desc: String, val fundo: Int, val destaque: Int, val fundo2: Int? = null)

    val lista = listOf(
        Tema(App.TEMA_SISTEMA, "Sistema", "Lavanda ou Escuro, como o celular", 0xFFE9E6F4.toInt(), 0xFF5A48D8.toInt(), fundo2 = 0xFF0E1014.toInt()),
        Tema(App.TEMA_CLARO, "Lavanda", "Claro, lilás e índigo", 0xFFE9E6F4.toInt(), 0xFF5A48D8.toInt()),
        Tema(App.TEMA_MENTA, "Menta", "Claro, verde-sálvia e esmeralda", 0xFFE6F1EA.toInt(), 0xFF1C8457.toInt()),
        Tema(App.TEMA_RUBI, "Rubi", "Claro, areia, vermelho e coral", 0xFFF5ECE6.toInt(), 0xFFC3283A.toInt()),
        Tema(App.TEMA_ESCURO, "Escuro", "Preto e azul", 0xFF0E1014.toInt(), 0xFF5AA2FF.toInt()),
        Tema(App.TEMA_VERDE, "Floresta", "Escuro, verde e âmbar", 0xFF0E2A1F.toInt(), 0xFFF5B841.toInt()),
        Tema(App.TEMA_VIDRO, "Vidro", "Escuro, grafite e laranja", 0xFF1F1F23.toInt(), 0xFFFF9F0A.toInt())
    )

    /** Bolinha com o fundo do tema e um ponto na cor de destaque. */
    fun amostra(ctx: android.content.Context, t: Tema, tamanhoDp: Int): android.view.View {
        val tam = Ui.dp(ctx, tamanhoDp.toFloat())
        val fundo = if (t.fundo2 != null)
            android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(t.fundo, t.fundo, t.fundo2, t.fundo2))
        else android.graphics.drawable.GradientDrawable().apply { setColor(t.fundo) }
        fundo.shape = android.graphics.drawable.GradientDrawable.OVAL
        fundo.setStroke(Ui.dp(ctx, 1f), 0x33808080)
        val ponto = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(t.destaque) }
        val camadas = android.graphics.drawable.LayerDrawable(arrayOf(fundo, ponto))
        val m = tam * 3 / 10
        camadas.setLayerInset(1, m, m, m, m)
        // a moldura mantém o tamanho em qualquer lugar onde a amostra for colocada
        return android.widget.FrameLayout(ctx).apply {
            addView(android.view.View(ctx).apply { background = camadas }, android.widget.FrameLayout.LayoutParams(tam, tam))
        }
    }
}
