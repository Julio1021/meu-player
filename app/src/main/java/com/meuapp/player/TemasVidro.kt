package com.meuapp.player

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable

/**
 * Os temas do app, todos de vidro: o fundo tem brilhos fortes na cor
 * principal (é o que dá o efeito de vidro aos cartões translúcidos por cima),
 * os cartões têm um reflexo de luz no alto e borda clara, e a cor principal
 * aparece no cartão de destaque, nos botões, nos ícones e na barra.
 */
class TemaVidro(
    override val escuro: Boolean,
    override val estilo: Int,
    override val estiloVideo: Int,
    override val solido: Int,
    override val superficieSolida: Int,
    private val cores: Map<Int, Int>,
    /** Fundo: degradê de base (de cima para baixo) e os brilhos. */
    private val base: IntArray,
    private val brilhos: List<Luz>,
    /** Vidro dos cartões: cor do alto, do meio e de baixo + borda. */
    private val vidro: IntArray,
    private val bordaVidro: Int,
    /** Cartão de destaque na cor principal. */
    private val destaque: IntArray,
    private val bordaDestaque: Int,
    override val heroi: Brilho.Heroi
) : Brilho {

    /** Um brilho do fundo: cor (com transparência), centro (0..1) e raio (fração do lado maior). */
    class Luz(val cor: Int, val x: Float, val y: Float, val raio: Float)

    override fun cor(id: Int): Int? = cores[id]

    override fun cartao(raio: Float, borda: Int) = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, vidro)
        .apply { cornerRadius = raio; setStroke(borda, bordaVidro) }

    override fun cartaoDestaque(raio: Float, borda: Int) = GradientDrawable(GradientDrawable.Orientation.TL_BR, destaque)
        .apply { cornerRadius = raio; setStroke(borda, bordaDestaque) }

    override fun fundo(ctx: Context): Drawable {
        val dm = ctx.resources.displayMetrics
        val maior = maxOf(dm.widthPixels, dm.heightPixels).toFloat()
        val camadas = mutableListOf<Drawable>(GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, base))
        brilhos.forEach { l ->
            camadas += GradientDrawable().apply {
                gradientType = GradientDrawable.RADIAL_GRADIENT
                // três paradas: o brilho se espalha mais macio que um degradê de duas cores
                colors = intArrayOf(l.cor, (l.cor and 0x00FFFFFF) or (((l.cor ushr 24) * 45 / 100) shl 24), l.cor and 0x00FFFFFF)
                setGradientCenter(l.x, l.y)
                gradientRadius = maior * l.raio
            }
        }
        return LayerDrawable(camadas.toTypedArray())
    }
}

object TemasVidro {
    private fun c(s: String) = Color.parseColor("#$s")

    /** Cores comuns de um tema escuro de vidro. */
    private fun escuro(
        destaque: Int, destaqueSuave: Int, sobre: Int, texto: Int, texto2: Int,
        nav: Int, miniatura: Int, cardIni: Int, cardFim: Int, ok: Int, erro: Int, alerta: Int
    ) = mapOf(
        R.color.mp_fundo to Color.TRANSPARENT,
        R.color.mp_superficie to 0x1FFFFFFF,
        R.color.mp_superficie2 to 0x2BFFFFFF,
        R.color.mp_linha to 0x29FFFFFF,
        R.color.mp_texto to texto, R.color.mp_texto2 to texto2,
        R.color.mp_destaque to destaque, R.color.mp_destaque_suave to destaqueSuave,
        R.color.mp_sobre_destaque to sobre,
        R.color.mp_ok to ok, R.color.mp_ok_suave to ((ok and 0x00FFFFFF) or 0x29000000),
        R.color.mp_erro to erro, R.color.mp_erro_suave to ((erro and 0x00FFFFFF) or 0x29000000),
        R.color.mp_alerta to alerta, R.color.mp_alerta_suave to ((alerta and 0x00FFFFFF) or 0x29000000),
        R.color.mp_nav to nav, R.color.mp_miniatura to miniatura,
        R.color.mp_card_inicio to cardIni, R.color.mp_card_fim to cardFim,
        R.color.mp_icone to destaque, R.color.mp_icone_fundo to destaqueSuave
    )

    /** Cores comuns de um tema claro de vidro (cartões de vidro branco sobre fundo colorido). */
    private fun claro(
        destaque: Int, texto: Int, texto2: Int, superficie2: Int, linha: Int,
        miniatura: Int, cardIni: Int, cardFim: Int, ok: Int, erro: Int, alerta: Int
    ) = mapOf(
        R.color.mp_fundo to Color.TRANSPARENT,
        R.color.mp_superficie to 0xB8FFFFFF.toInt(),
        R.color.mp_superficie2 to superficie2,
        R.color.mp_linha to linha,
        R.color.mp_texto to texto, R.color.mp_texto2 to texto2,
        R.color.mp_destaque to destaque, R.color.mp_destaque_suave to ((destaque and 0x00FFFFFF) or 0x24000000),
        R.color.mp_sobre_destaque to Color.WHITE,
        R.color.mp_ok to ok, R.color.mp_ok_suave to ((ok and 0x00FFFFFF) or 0x21000000),
        R.color.mp_erro to erro, R.color.mp_erro_suave to ((erro and 0x00FFFFFF) or 0x21000000),
        R.color.mp_alerta to alerta, R.color.mp_alerta_suave to ((alerta and 0x00FFFFFF) or 0x24000000),
        R.color.mp_nav to 0xEBFFFFFF.toInt(), R.color.mp_miniatura to miniatura,
        R.color.mp_card_inicio to cardIni, R.color.mp_card_fim to cardFim,
        R.color.mp_icone to destaque, R.color.mp_icone_fundo to ((destaque and 0x00FFFFFF) or 0x1F000000)
    )

    // vidro: reflexo de luz no alto, mais transparente embaixo
    private val VIDRO_ESCURO = intArrayOf(0x33FFFFFF, 0x1AFFFFFF, 0x0DFFFFFF)
    private val VIDRO_CLARO = intArrayOf(0xEBFFFFFF.toInt(), 0xC7FFFFFF.toInt(), 0xADFFFFFF.toInt())
    // vidro mais nítido do Azul Céu: branco mais opaco do alto a baixo, para o
    // cartão saltar sobre o fundo azul-claro (a borda branca cheia faz o contorno)
    private val VIDRO_AZUL_CEU = intArrayOf(0xF5FFFFFF.toInt(), 0xDEFFFFFF.toInt(), 0xC8FFFFFF.toInt())

    /** Conteúdo do cartão de destaque em cor forte: texto branco. */
    private val HEROI_BRANCO = Brilho.Heroi(
        texto = Color.WHITE, texto2 = 0xD9FFFFFF.toInt(),
        barra = Color.WHITE, trilho = 0x40FFFFFF,
        quadro = 0x29FFFFFF, quadroBorda = 0x47FFFFFF,
        icone = Color.WHITE, iconeFundo1 = 0x38FFFFFF, iconeFundo2 = 0x38FFFFFF
    )

    /** Vidro — grafite e laranja (escuro). */
    val VIDRO = TemaVidro(
        escuro = true, estilo = R.style.Theme_MeuPlayer_T_Vidro, estiloVideo = R.style.Theme_MeuPlayer_T_Vidro_Video,
        solido = c("19191C"), superficieSolida = c("2C2C30"),
        cores = escuro(c("FF9F0A"), 0x33FF9F0A, c("1C1206"), c("F5F5F7"), c("A3A3AB"),
            0xD91E1E22.toInt(), c("2C2C2E"), c("FFB340"), c("FF6A00"), c("30D158"), c("FF453A"), c("FFD60A")),
        base = intArrayOf(c("2A2A30"), c("1A1A1E"), c("111113")),
        brilhos = listOf(
            TemaVidro.Luz(0x8CFF9500.toInt(), 0.95f, 0.02f, 0.58f),
            TemaVidro.Luz(0x66FF6A00, 0.0f, 0.82f, 0.50f),
            TemaVidro.Luz(0x33FFC266, 0.55f, 0.45f, 0.32f),
            TemaVidro.Luz(0x1AFFFFFF, 0.10f, 0.10f, 0.30f)
        ),
        vidro = VIDRO_ESCURO, bordaVidro = 0x3DFFFFFF,
        destaque = intArrayOf(c("FFB340"), c("FF9500"), c("F26B00")), bordaDestaque = 0x52FFFFFF,
        heroi = Brilho.Heroi(
            texto = c("1C1206"), texto2 = 0xB81C1206.toInt(), barra = c("1C1206"), trilho = 0x2E000000,
            quadro = 0x2EFFFFFF, quadroBorda = 0x47FFFFFF,
            icone = c("FFB340"), iconeFundo1 = 0xF01C1206.toInt(), iconeFundo2 = 0xF01C1206.toInt()
        )
    )

    /** Safira — azul-noite e azul elétrico (escuro). */
    val SAFIRA = TemaVidro(
        escuro = true, estilo = R.style.Theme_MeuPlayer_T_Safira, estiloVideo = R.style.Theme_MeuPlayer_T_Safira_Video,
        solido = c("0B1020"), superficieSolida = c("1C2440"),
        cores = escuro(c("5B9BFF"), 0x335B9BFF, Color.WHITE, c("F2F5FC"), c("9DA9C2"),
            0xD9111832.toInt(), c("1C2438"), c("6AA2FF"), c("2F5BEA"), c("34D399"), c("F87171"), c("FBBF24")),
        base = intArrayOf(c("111A33"), c("0B1124"), c("070A16")),
        brilhos = listOf(
            TemaVidro.Luz(0x993B7BFF.toInt(), 0.95f, 0.0f, 0.58f),
            TemaVidro.Luz(0x6622D3EE, 0.0f, 0.86f, 0.50f),
            TemaVidro.Luz(0x4D2F5BEA, 0.05f, 0.22f, 0.36f),
            TemaVidro.Luz(0x1AFFFFFF, 0.80f, 0.92f, 0.26f)
        ),
        vidro = VIDRO_ESCURO, bordaVidro = 0x3DB8CCFF,
        destaque = intArrayOf(c("6AA6FF"), c("3D78F2"), c("2849C9")), bordaDestaque = 0x47FFFFFF,
        heroi = HEROI_BRANCO
    )

    /** Esmeralda — vidro branco sobre verde forte (claro). */
    val ESMERALDA = TemaVidro(
        escuro = false, estilo = R.style.Theme_MeuPlayer_T_Esmeralda, estiloVideo = R.style.Theme_MeuPlayer_T_Esmeralda_Video,
        solido = c("E4F5EC"), superficieSolida = Color.WHITE,
        cores = claro(c("087A56"), c("0F241B"), c("4B675A"), 0xCCE3F4EC.toInt(), 0x240A4D3A,
            c("D6EFE3"), c("34D399"), c("087A56"), c("059669"), c("C93A32"), c("A35F00")),
        base = intArrayOf(c("F1FBF6"), c("D6F2E5"), c("A6E2C8")),
        brilhos = listOf(
            TemaVidro.Luz(0xA610B981.toInt(), 0.0f, 1.0f, 0.62f),
            TemaVidro.Luz(0x8014B8A6.toInt(), 1.0f, 0.58f, 0.42f),
            TemaVidro.Luz(0x6634D399, 0.92f, 0.0f, 0.48f),
            TemaVidro.Luz(0x80FFFFFF.toInt(), 0.2f, 0.16f, 0.34f)
        ),
        vidro = VIDRO_CLARO, bordaVidro = 0xF2FFFFFF.toInt(),
        destaque = intArrayOf(c("1BB884"), c("0A9466"), c("066B4C")), bordaDestaque = 0x59FFFFFF,
        heroi = HEROI_BRANCO
    )

    /** Rubi — vidro branco sobre coral e damasco, destaque vermelho-rubi (claro). */
    val RUBI = TemaVidro(
        escuro = false, estilo = R.style.Theme_MeuPlayer_T_Rubi, estiloVideo = R.style.Theme_MeuPlayer_T_Rubi_Video,
        solido = c("FCEDE7"), superficieSolida = Color.WHITE,
        cores = claro(c("C42638"), c("2A1512"), c("765550"), 0xCCFBEAE5.toInt(), 0x247A2A20,
            c("F7E1DA"), c("F0543C"), c("C42638"), c("1D8752"), c("B91C1C"), c("A65F00")),
        base = intArrayOf(c("FFF8F4"), c("FCE8E0"), c("F8D3C6")),
        brilhos = listOf(
            TemaVidro.Luz(0x99F0543C.toInt(), 1.0f, 0.0f, 0.58f),
            TemaVidro.Luz(0x80F59E5B.toInt(), 0.0f, 0.95f, 0.55f),
            TemaVidro.Luz(0x4DC42638, 0.0f, 0.18f, 0.36f),
            TemaVidro.Luz(0x80FFFFFF.toInt(), 0.78f, 0.55f, 0.30f)
        ),
        vidro = VIDRO_CLARO, bordaVidro = 0xF2FFFFFF.toInt(),
        destaque = intArrayOf(c("EE5A44"), c("D3303F"), c("A81E33")), bordaDestaque = 0x59FFFFFF,
        heroi = HEROI_BRANCO
    )

    /** Lavanda — vidro branco sobre lilás e azul-céu, destaque índigo (claro). */
    val LAVANDA = TemaVidro(
        escuro = false, estilo = R.style.Theme_MeuPlayer_T_Lavanda, estiloVideo = R.style.Theme_MeuPlayer_T_Lavanda_Video,
        solido = c("F0EEFE"), superficieSolida = Color.WHITE,
        cores = claro(c("5A48D8"), c("1D1933"), c("5F5980"), 0xCCECEAFC.toInt(), 0x243B2F9E,
            c("E6E3FA"), c("7B6BF0"), c("4B3BC9"), c("1D8752"), c("C73A2E"), c("A65F00")),
        base = intArrayOf(c("F8F7FF"), c("EAE7FD"), c("D7D1FA")),
        brilhos = listOf(
            TemaVidro.Luz(0x997B6BF0.toInt(), 1.0f, 0.0f, 0.58f),
            TemaVidro.Luz(0x7360A5FA, 0.0f, 0.92f, 0.52f),
            TemaVidro.Luz(0x4DA78BFA, 0.0f, 0.18f, 0.36f),
            TemaVidro.Luz(0x80FFFFFF.toInt(), 0.80f, 0.60f, 0.30f)
        ),
        vidro = VIDRO_CLARO, bordaVidro = 0xF2FFFFFF.toInt(),
        destaque = intArrayOf(c("8577F5"), c("5A48D8"), c("4033B5")), bordaDestaque = 0x59FFFFFF,
        heroi = HEROI_BRANCO
    )

    /** Qconcursos — vidro branco sobre laranja e pêssego, laranja do logotipo (claro). */
    val QCONCURSOS = TemaVidro(
        escuro = false, estilo = R.style.Theme_MeuPlayer_T_Qconcursos, estiloVideo = R.style.Theme_MeuPlayer_T_Qconcursos_Video,
        solido = c("FFF1E8"), superficieSolida = Color.WHITE,
        cores = claro(c("C4470A"), c("24160E"), c("7A5E4F"), 0xCCFFF0E6.toInt(), 0x24A84A12,
            c("FFE6D6"), c("FF8A3D"), c("E04E00"), c("1D8752"), c("C42F2F"), c("9A6400")),
        base = intArrayOf(c("FFFAF6"), c("FFF0E5"), c("FFDDC7")),
        brilhos = listOf(
            TemaVidro.Luz(0xA6FF6512.toInt(), 1.0f, 0.0f, 0.58f),
            TemaVidro.Luz(0x73FFB27A, 0.0f, 0.95f, 0.55f),
            TemaVidro.Luz(0x40FF8A3D, 0.0f, 0.18f, 0.34f),
            TemaVidro.Luz(0x8CFFFFFF.toInt(), 0.78f, 0.58f, 0.30f)
        ),
        vidro = VIDRO_CLARO, bordaVidro = 0xF2FFFFFF.toInt(),
        destaque = intArrayOf(c("FF7A2B"), c("EE5A0A"), c("C24000")), bordaDestaque = 0x59FFFFFF,
        heroi = HEROI_BRANCO
    )

    /** Carreiras Jurídicas — vidro branco sobre mel e bronze, dourado do logotipo (claro). */
    val CARREIRAS = TemaVidro(
        escuro = false, estilo = R.style.Theme_MeuPlayer_T_Carreiras, estiloVideo = R.style.Theme_MeuPlayer_T_Carreiras_Video,
        solido = c("FBF1E4"), superficieSolida = Color.WHITE,
        cores = claro(c("8E5419"), c("261A0E"), c("6F5B45"), 0xCCFBF0E1.toInt(), 0x24734A1F,
            c("F3E3CC"), c("E3A35A"), c("8A4F1C"), c("1D8752"), c("C2402F"), c("8E5419")),
        base = intArrayOf(c("FFFCF7"), c("FBF1E3"), c("F1DCBE")),
        brilhos = listOf(
            TemaVidro.Luz(0xA6E0A257.toInt(), 1.0f, 0.0f, 0.58f),
            TemaVidro.Luz(0x6BB7762F, 0.0f, 0.93f, 0.54f),
            TemaVidro.Luz(0x40F3CB8A, 0.0f, 0.18f, 0.34f),
            TemaVidro.Luz(0x8CFFFFFF.toInt(), 0.78f, 0.58f, 0.30f)
        ),
        vidro = VIDRO_CLARO, bordaVidro = 0xF2FFFFFF.toInt(),
        destaque = intArrayOf(c("D39650"), c("AD6B2B"), c("7A4618")), bordaDestaque = 0x59FFFFFF,
        heroi = HEROI_BRANCO
    )

    /** Estratégia Concursos — vidro branco sobre lilás e violeta, roxos do logotipo (claro). */
    val ESTRATEGIA = TemaVidro(
        escuro = false, estilo = R.style.Theme_MeuPlayer_T_Estrategia, estiloVideo = R.style.Theme_MeuPlayer_T_Estrategia_Video,
        solido = c("F2EFFF"), superficieSolida = Color.WHITE,
        cores = claro(c("5640C4"), c("1C1638"), c("625A85"), 0xCCEEEAFE.toInt(), 0x24402FA0,
            c("E7E1FC"), c("9C86F0"), c("4A3FBF"), c("1D8752"), c("C73A2E"), c("9A6400")),
        base = intArrayOf(c("FAF8FF"), c("EFEBFE"), c("DCD3FB")),
        brilhos = listOf(
            TemaVidro.Luz(0xA68C74DB.toInt(), 1.0f, 0.0f, 0.58f),
            TemaVidro.Luz(0x6B4A3FBF, 0.0f, 0.93f, 0.54f),
            TemaVidro.Luz(0x40BCA8FF, 0.0f, 0.18f, 0.34f),
            TemaVidro.Luz(0x8CFFFFFF.toInt(), 0.78f, 0.58f, 0.30f)
        ),
        vidro = VIDRO_CLARO, bordaVidro = 0xF2FFFFFF.toInt(),
        destaque = intArrayOf(c("A08AF2"), c("7A62E0"), c("4A3FBF")), bordaDestaque = 0x59FFFFFF,
        heroi = HEROI_BRANCO
    )

    /** Azul Céu — vidro branco nítido sobre céu claro, azul vivo do print (claro).
     *  O destaque de texto/ícone (#0060C2) é o azul amostrado (#0174E9) escurecido
     *  para ler bem sobre branco (contraste 6,1:1); o azul amostrado aparece
     *  no degradê do cartão de destaque e nos brilhos do fundo. */
    val AZUL_CEU = TemaVidro(
        escuro = false, estilo = R.style.Theme_MeuPlayer_T_AzulCeu, estiloVideo = R.style.Theme_MeuPlayer_T_AzulCeu_Video,
        solido = c("EAF4FF"), superficieSolida = Color.WHITE,
        cores = claro(c("0060C2"), c("0E1E33"), c("4A657F"), 0xCCE6F2FF.toInt(), 0x240A3D91,
            c("D9EBFF"), c("0174E9"), c("005CB8"), c("1D8752"), c("C73A2E"), c("A65F00")),
        base = intArrayOf(c("F4FAFF"), c("DCEEFF"), c("B9DCFF")),
        brilhos = listOf(
            TemaVidro.Luz(0xB30174E9.toInt(), 1.0f, 0.0f, 0.58f),
            TemaVidro.Luz(0x8056B8FF.toInt(), 0.0f, 0.92f, 0.52f),
            TemaVidro.Luz(0x4D2E9BFF, 0.0f, 0.18f, 0.36f),
            TemaVidro.Luz(0x8CFFFFFF.toInt(), 0.80f, 0.60f, 0.30f)
        ),
        vidro = VIDRO_AZUL_CEU, bordaVidro = 0xFFFFFFFF.toInt(),
        destaque = intArrayOf(c("2E9BFF"), c("0174E9"), c("005CB8")), bordaDestaque = 0x59FFFFFF,
        heroi = HEROI_BRANCO
    )

    /** Turquesa — vidro branco nítido sobre água clara, verde-azulado (claro).
     *  O destaque de texto/ícone (#0F766E) é um teal escuro que lê bem sobre
     *  branco; o turquesa vivo (#14B8A6) aparece no degradê do cartão de
     *  destaque e nos brilhos do fundo. Fica entre o Azul Céu (azul) e o
     *  Esmeralda (verde-folha): calmo para estudo longo. */
    val TURQUESA = TemaVidro(
        escuro = false, estilo = R.style.Theme_MeuPlayer_T_Turquesa, estiloVideo = R.style.Theme_MeuPlayer_T_Turquesa_Video,
        solido = c("E6F7F3"), superficieSolida = Color.WHITE,
        cores = claro(c("0F766E"), c("0F2A26"), c("4A6B66"), 0xCCD9F3EE.toInt(), 0x240F766E,
            c("C9EDE6"), c("14B8A6"), c("0F766E"), c("1D8752"), c("C73A2E"), c("A65F00")),
        base = intArrayOf(c("F2FBFA"), c("D9F3EE"), c("A8E6DC")),
        brilhos = listOf(
            TemaVidro.Luz(0xB314B8A6.toInt(), 1.0f, 0.0f, 0.58f),
            TemaVidro.Luz(0x8022D3EE.toInt(), 0.0f, 0.92f, 0.52f),
            TemaVidro.Luz(0x4D38BDF8, 0.0f, 0.18f, 0.36f),
            TemaVidro.Luz(0x8CFFFFFF.toInt(), 0.80f, 0.60f, 0.30f)
        ),
        vidro = VIDRO_AZUL_CEU, bordaVidro = 0xFFFFFFFF.toInt(),
        destaque = intArrayOf(c("14B8A6"), c("0F766E"), c("115E59")), bordaDestaque = 0x59FFFFFF,
        heroi = HEROI_BRANCO
    )

    fun de(id: Int): TemaVidro = when (id) {
        App.TEMA_QCONCURSOS -> QCONCURSOS
        App.TEMA_CARREIRAS -> CARREIRAS
        App.TEMA_ESTRATEGIA -> ESTRATEGIA
        App.TEMA_AZUL_CEU -> AZUL_CEU
        App.TEMA_TURQUESA -> TURQUESA
        App.TEMA_VIDRO -> VIDRO
        App.TEMA_SAFIRA -> SAFIRA
        App.TEMA_ESMERALDA -> ESMERALDA
        App.TEMA_RUBI -> RUBI
        else -> LAVANDA
    }
}
