package com.meuapp.player

/**
 * Temas claros com paleta própria: fundo branco, cartões e áreas com um
 * toque da cor do tema e uma cor de destaque marcante.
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
        App.TEMA_MENTA to Paleta(c("FFFFFF"), c("F5F9F7"), c("E8F3EE"), c("D8EAE2"), c("12281C"), c("4D6A5A"), c("1C8457"), c("1C8457"), c("2BA39A"),
            0xF7FFFFFF.toInt(), c("E4F0EB")),
        // Rubi: areia quente com vermelho-rubi e coral
        App.TEMA_RUBI to Paleta(c("FFFFFF"), c("FCF5F6"), c("F9EAEB"), c("F5DADE"), c("2B1614"), c("7B5850"), c("C3283A"), c("C3283A"), c("E8743B"),
            0xF7FFFFFF.toInt(), c("F8E5E7")),
        // Oceano: azul-água claro com destaque azul-petróleo
        App.TEMA_OCEANO to Paleta(c("FFFFFF"), c("F4F8FA"), c("E7F0F5"), c("D6E6EE"), c("0F2330"), c("4A6676"), c("0B6E99"), c("0B6E99"), c("14A3B8"),
            0xF7FFFFFF.toInt(), c("E2EEF3")),
        // Pêssego: pêssego suave com destaque terracota
        App.TEMA_PESSEGO to Paleta(c("FFFFFF"), c("FDF7F6"), c("FAEEEA"), c("F6E2DB"), c("2E1A12"), c("7E5A47"), c("C9572C"), c("C9572C"), c("EE9A45"),
            0xF7FFFFFF.toInt(), c("F9EBE6")),
        // Ameixa: rosado suave com destaque ameixa
        App.TEMA_AMEIXA to Paleta(c("FFFFFF"), c("FAF6F9"), c("F3EBF1"), c("EBDDE7"), c("2A1424"), c("6F5066"), c("8A3672"), c("8A3672"), c("C46A9B"),
            0xF7FFFFFF.toInt(), c("F1E7EE")),
        // Café: creme com destaque café
        App.TEMA_CAFE to Paleta(c("FFFFFF"), c("FAF7F5"), c("F3EEEA"), c("EAE2DB"), c("2A2016"), c("6E5D4B"), c("86562A"), c("86562A"), c("C08A4E"),
            0xF7FFFFFF.toInt(), c("F0EBE5")),
        // Neblina: cinza-neblina com destaque azul
        App.TEMA_NEBLINA to Paleta(c("FFFFFF"), c("F6F8FE"), c("EAEFFD"), c("DCE3FB"), c("1A1E24"), c("5A6270"), c("2F5BEA"), c("2F5BEA"), c("5B8CFF"),
            0xF7FFFFFF.toInt(), c("E6EBFC"))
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
            Tema(App.TEMA_SISTEMA, "Sistema", "Lavanda ou Escuro, como o celular", 0xFFEBE9FA.toInt(), 0xFF5A48D8.toInt(), fundo2 = 0xFF0E1014.toInt()),
            Tema(App.TEMA_CLARO, "Lavanda", "Índigo e lilás", 0xFFEBE9FA.toInt(), 0xFF5A48D8.toInt())
        ) + listOf(
            Tema(App.TEMA_MENTA, "Menta", "Esmeralda e verde-água", 0xFFE4F0EB.toInt(), 0xFF1C8457.toInt()),
            Tema(App.TEMA_RUBI, "Rubi", "Vermelho-rubi e coral", 0xFFF8E5E7.toInt(), 0xFFC3283A.toInt()),
            Tema(App.TEMA_OCEANO, "Oceano", "Azul-petróleo e turquesa", 0xFFE2EEF3.toInt(), 0xFF0B6E99.toInt()),
            Tema(App.TEMA_PESSEGO, "Pêssego", "Terracota e mel", 0xFFF9EBE6.toInt(), 0xFFC9572C.toInt()),
            Tema(App.TEMA_AMEIXA, "Ameixa", "Ameixa e rosa", 0xFFF1E7EE.toInt(), 0xFF8A3672.toInt()),
            Tema(App.TEMA_CAFE, "Café", "Café e caramelo", 0xFFF0EBE5.toInt(), 0xFF86562A.toInt()),
            Tema(App.TEMA_NEBLINA, "Neblina", "Azul vivo e cinza", 0xFFE6EBFC.toInt(), 0xFF2F5BEA.toInt())
        ) + listOf(
            Tema(App.TEMA_ESCURO, "Escuro", "Preto e azul", 0xFF0E1014.toInt(), 0xFF5AA2FF.toInt(), claro = false),
            Tema(App.TEMA_VERDE, "Floresta", "Verde-escuro e âmbar", 0xFF0E2A1F.toInt(), 0xFFF5B841.toInt(), claro = false),
            Tema(App.TEMA_VIDRO, "Vidro", "Grafite e laranja", 0xFF1F1F23.toInt(), 0xFFFF9F0A.toInt(), claro = false),
            Tema(App.TEMA_AURORA, "Aurora", "Azul-noite, roxo e dourado", 0xFF0C1020.toInt(), 0xFF5B7CFF.toInt(), fundo2 = 0xFF3D5EF0.toInt(), claro = false),
            Tema(App.TEMA_ECLIPSE, "Eclipse", "Obsidiana, âmbar e turquesa", 0xFF07080A.toInt(), 0xFFFF9A3C.toInt(), fundo2 = 0xFF2DD4BF.toInt(), claro = false),
            Tema(App.TEMA_ECLIPSE_CLARO, "Eclipse claro", "Papel quente, laranja e turquesa", 0xFFFBF5EC.toInt(), 0xFFC2570C.toInt(), fundo2 = 0xFFFFC77E.toInt())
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
