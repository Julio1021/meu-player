package com.meuapp.player

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.view.View
import android.widget.FrameLayout

/** Lista dos temas (para a escolha em Ajustes), com as cores da amostra. */
object Temas {
    class Tema(val id: Int, val nome: String, val desc: String, val fundo: Int, val destaque: Int, val fundo2: Int? = null,
               val claro: Boolean = true, val logo: Int? = null)

    val lista: List<Tema> by lazy {
        listOf(
            // os temas da coruja: a amostra é o próprio ícone do app
            Tema(App.TEMA_CORUJA, "Coruja Noite", "Azul-marinho e ouro, como o ícone azul", 0xFF091C32.toInt(), 0xFFE5C068.toInt(),
                claro = false, logo = R.drawable.ic_coruja_azul_fundo),
            Tema(App.TEMA_CORUJA_VERDE, "Coruja Floresta", "Verde-floresta e ouro, no estilo do Coruja Noite", 0xFF0A2A1E.toInt(), 0xFFE5C068.toInt(),
                claro = false, logo = R.drawable.ic_coruja_verde_fundo),
            Tema(App.TEMA_CORUJA_PRATA, "Coruja Prata", "Prata, azul-marinho e ouro, como o ícone cinza", 0xFFE9ECF0.toInt(), 0xFF163A66.toInt(),
                logo = R.drawable.ic_coruja_cinza_fundo),
            Tema(App.TEMA_PROFUNDO, "Vidro Profundo", "Vidro grosso com borda verde, relevo e luzes, como o app Carteira", 0xFF17181B.toInt(), 0xFFC2F23C.toInt(), fundo2 = 0xFF1F5C43.toInt(), claro = false),
            Tema(App.TEMA_PREMIUM, "Vidro Premium", "Vidro lapidado sobre azul-petróleo, gelo e menta", 0xFF0C2436.toInt(), 0xFFA6E68C.toInt(), fundo2 = 0xFF1F78B8.toInt(), claro = false),
            Tema(App.TEMA_VIDRO_ESCURO, "Vidro Escuro", "Vidro fosco sobre preto, branco e limão", 0xFF141416.toInt(), 0xFFBDF43B.toInt(), fundo2 = 0xFF3A2E66.toInt(), claro = false),
            Tema(App.TEMA_SAFIRA, "Safira", "Azul-noite e azul elétrico", 0xFF0B1124.toInt(), 0xFF5B9BFF.toInt(), fundo2 = 0xFF1E3F8F.toInt(), claro = false),
            Tema(App.TEMA_PROFUNDO_CLARO, "Vidro Profundo Claro", "Vidro branco polido com borda verde, relevo e luzes", 0xFFF7FBFA.toInt(), 0xFFA6DB2B.toInt(), fundo2 = 0xFF8FD3A6.toInt()),
            Tema(App.TEMA_ROYAL, "Vidro Royal", "Vidro branco cristalino e azul royal", 0xFFF5F8FD.toInt(), 0xFF4169E1.toInt(), fundo2 = 0xFFA9C8EF.toInt()),
            Tema(App.TEMA_ESMERALDA, "Esmeralda", "Vidro sobre verde forte", 0xFFF1FBF6.toInt(), 0xFF087A56.toInt(), fundo2 = 0xFF6FD3A8.toInt()),
            Tema(App.TEMA_LAVANDA, "Lavanda", "Índigo, lilás e azul-céu", 0xFFF5F3FF.toInt(), 0xFF5A48D8.toInt(), fundo2 = 0xFFB3AAF7.toInt()),
            Tema(App.TEMA_AZUL_CEU, "Azul Céu", "Azul vivo sobre céu claro", 0xFFF2F9FF.toInt(), 0xFF0060C2.toInt(), fundo2 = 0xFF7CC0FF.toInt()),
            Tema(App.TEMA_TURQUESA, "Turquesa", "Vidro sobre água clara", 0xFFF2FBFA.toInt(), 0xFF0F766E.toInt(), fundo2 = 0xFF7FDCD0.toInt()),
            Tema(App.TEMA_CONSTANCIA, "Constância", "Vidro branco, preto e verde-limão", 0xFFF4F4F2.toInt(), 0xFF0E0E10.toInt(), fundo2 = 0xFFB6FF3E.toInt()),
            Tema(App.TEMA_ESTRATEGIA, "Estratégia Concursos", "Lilás e violeta", 0xFFF3F0FF.toInt(), 0xFF7A62E0.toInt(), fundo2 = 0xFFB9A2FF.toInt(), logo = R.drawable.logo_ec)
        )
    }

    /** Bolinha com o fundo do tema (base e brilho) e um ponto na cor principal. */
    fun amostra(ctx: Context, t: Tema, tamanhoDp: Int): View {
        val tam = Ui.dp(ctx, tamanhoDp.toFloat())
        // temas dos sites: a amostra é o próprio logotipo, em círculo
        t.logo?.let { logo ->
            return FrameLayout(ctx).apply {
                addView(android.widget.ImageView(ctx).apply {
                    setImageResource(logo); scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                    outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
                    background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(t.destaque) }
                    clipToOutline = true
                }, FrameLayout.LayoutParams(tam, tam))
            }
        }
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
