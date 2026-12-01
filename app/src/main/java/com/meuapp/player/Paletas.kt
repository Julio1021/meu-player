package com.meuapp.player

/**
 * Temas claros com paleta própria (sem branco puro): fundo levemente
 * colorido, cartões um tom mais claro e uma cor de destaque marcante.
 */
object Claros {
    class Paleta(
        val fundo: Int, val superficie: Int, val superficie2: Int, val linha: Int,
        val texto: Int, val texto2: Int, val destaque: Int, val card1: Int, val card2: Int,
        val nav: Int, val miniatura: Int
    ) {
        val cores: Map<Int, Int> by lazy {
            mapOf(
                R.color.mp_fundo to fundo,
                R.color.mp_superficie to superficie,
                R.color.mp_superficie2 to superficie2,
                R.color.mp_linha to linha,
                R.color.mp_texto to texto,
                R.color.mp_texto2 to texto2,
                R.color.mp_destaque to destaque,
                R.color.mp_destaque_suave to ((destaque and 0x00FFFFFF) or 0x26000000),
                R.color.mp_sobre_destaque to 0xFFFFFFFF.toInt(),
                R.color.mp_alerta to 0xFF9A5E00.toInt(),
                R.color.mp_alerta_suave to 0x249A5E00,
                R.color.mp_ok to 0xFF1C7F4C.toInt(),
                R.color.mp_ok_suave to 0x221C7F4C,
                R.color.mp_erro to 0xFFB8322A.toInt(),
                R.color.mp_erro_suave to 0x22B8322A,
                R.color.mp_nav to nav,
                R.color.mp_miniatura to miniatura,
                R.color.mp_card_inicio to card1,
                R.color.mp_card_fim to card2
            )
        }
    }

    private fun c(h: String) = (0xFF000000 or h.toLong(16)).toInt()

    val paletas: Map<Int, Paleta> = mapOf(
        // Menta: verde-sálvia com destaque esmeralda
        App.TEMA_MENTA to Paleta(c("E6F1EA"), c("F2F8F4"), c("D8E9DF"), c("C6DDCF"), c("12281C"), c("4D6A5A"), c("1C8457"), c("1C8457"), c("2BA39A"),
            (0xF5000000.toInt()) or (c("EDF6F0") and 0x00FFFFFF), c("D2E4D9")),
        // Rubi: areia quente com vermelho-rubi e coral
        App.TEMA_RUBI to Paleta(c("F5ECE6"), c("FBF5F1"), c("EEDFD6"), c("E3CFC3"), c("2B1614"), c("7B5850"), c("C3283A"), c("C3283A"), c("E8743B"),
            (0xF5000000.toInt()) or (c("F8F0EB") and 0x00FFFFFF), c("EBDCD2")),
        // Oceano: azul-água claro com destaque azul-petróleo
        App.TEMA_OCEANO to Paleta(c("E4EFF4"), c("F0F7FA"), c("D3E5ED"), c("C0D6E1"), c("0F2330"), c("4A6676"), c("0B6E99"), c("0B6E99"), c("14A3B8"),
            (0xF5000000.toInt()) or (c("ECF4F8") and 0x00FFFFFF), c("CFE2EA")),
        // Pêssego: pêssego suave com destaque terracota
        App.TEMA_PESSEGO to Paleta(c("FAEDE4"), c("FDF6F0"), c("F2DCCD"), c("E8CAB7"), c("2E1A12"), c("7E5A47"), c("C9572C"), c("C9572C"), c("EE9A45"),
            (0xF5000000.toInt()) or (c("FBF2EB") and 0x00FFFFFF), c("EFD8C9")),
        // Ameixa: rosado suave com destaque ameixa
        App.TEMA_AMEIXA to Paleta(c("F2E8EF"), c("F9F2F6"), c("E8D5E1"), c("DBC2D1"), c("2A1424"), c("6F5066"), c("8A3672"), c("8A3672"), c("C46A9B"),
            (0xF5000000.toInt()) or (c("F6EEF3") and 0x00FFFFFF), c("E4D0DC")),
        // Café: creme com destaque café
        App.TEMA_CAFE to Paleta(c("F1EBE2"), c("F8F4EE"), c("E6DBCB"), c("D8CBB7"), c("2A2016"), c("6E5D4B"), c("86562A"), c("86562A"), c("C08A4E"),
            (0xF5000000.toInt()) or (c("F5F0E9") and 0x00FFFFFF), c("E2D6C5")),
        // Neblina: cinza-neblina com destaque azul
        App.TEMA_NEBLINA to Paleta(c("EBEDF1"), c("F5F6F9"), c("DDE1E7"), c("CDD3DB"), c("1A1E24"), c("5A6270"), c("2F5BEA"), c("2F5BEA"), c("5B8CFF"),
            (0xF5000000.toInt()) or (c("F1F3F6") and 0x00FFFFFF), c("D8DCE3"))
    )

    /** Estilo do tema (cores dos componentes Material). */
    fun estilo(tema: Int, player: Boolean): Int? = when (tema) {
        App.TEMA_MENTA -> if (player) R.style.Theme_MeuPlayer_Menta_Video else R.style.Theme_MeuPlayer_Menta
        App.TEMA_RUBI -> if (player) R.style.Theme_MeuPlayer_Rubi_Video else R.style.Theme_MeuPlayer_Rubi
        App.TEMA_OCEANO -> if (player) R.style.Theme_MeuPlayer_Oceano_Video else R.style.Theme_MeuPlayer_Oceano
        App.TEMA_PESSEGO -> if (player) R.style.Theme_MeuPlayer_Pessego_Video else R.style.Theme_MeuPlayer_Pessego
        App.TEMA_AMEIXA -> if (player) R.style.Theme_MeuPlayer_Ameixa_Video else R.style.Theme_MeuPlayer_Ameixa
        App.TEMA_CAFE -> if (player) R.style.Theme_MeuPlayer_Cafe_Video else R.style.Theme_MeuPlayer_Cafe
        App.TEMA_NEBLINA -> if (player) R.style.Theme_MeuPlayer_Neblina_Video else R.style.Theme_MeuPlayer_Neblina
        else -> null
    }
}

/** Lista dos temas (para a escolha em Ajustes), com as cores da amostra. */
object Temas {
    class Tema(val id: Int, val nome: String, val desc: String, val fundo: Int, val destaque: Int, val fundo2: Int? = null, val claro: Boolean = true)

    val lista: List<Tema> by lazy {
        listOf(
            Tema(App.TEMA_SISTEMA, "Sistema", "Lavanda ou Escuro, como o celular", 0xFFE9E6F4.toInt(), 0xFF5A48D8.toInt(), fundo2 = 0xFF0E1014.toInt()),
            Tema(App.TEMA_CLARO, "Lavanda", "Lilás e índigo", 0xFFE9E6F4.toInt(), 0xFF5A48D8.toInt())
        ) + listOf(
            Tema(App.TEMA_MENTA, "Menta", "Verde-sálvia e esmeralda", 0xFFE6F1EA.toInt(), 0xFF1C8457.toInt()),
            Tema(App.TEMA_RUBI, "Rubi", "Areia, vermelho e coral", 0xFFF5ECE6.toInt(), 0xFFC3283A.toInt()),
            Tema(App.TEMA_OCEANO, "Oceano", "Azul-água e petróleo", 0xFFE4EFF4.toInt(), 0xFF0B6E99.toInt()),
            Tema(App.TEMA_PESSEGO, "Pêssego", "Pêssego e terracota", 0xFFFAEDE4.toInt(), 0xFFC9572C.toInt()),
            Tema(App.TEMA_AMEIXA, "Ameixa", "Rosado e ameixa", 0xFFF2E8EF.toInt(), 0xFF8A3672.toInt()),
            Tema(App.TEMA_CAFE, "Café", "Creme e café", 0xFFF1EBE2.toInt(), 0xFF86562A.toInt()),
            Tema(App.TEMA_NEBLINA, "Neblina", "Cinza-claro e azul", 0xFFEBEDF1.toInt(), 0xFF2F5BEA.toInt())
        ) + listOf(
            Tema(App.TEMA_ESCURO, "Escuro", "Preto e azul", 0xFF0E1014.toInt(), 0xFF5AA2FF.toInt(), claro = false),
            Tema(App.TEMA_VERDE, "Floresta", "Verde-escuro e âmbar", 0xFF0E2A1F.toInt(), 0xFFF5B841.toInt(), claro = false),
            Tema(App.TEMA_VIDRO, "Vidro", "Grafite e laranja", 0xFF1F1F23.toInt(), 0xFFFF9F0A.toInt(), claro = false)
        )
    }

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
