package com.meuapp.player

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Outline
import android.graphics.drawable.Drawable
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.ImageView
import androidx.core.graphics.drawable.RoundedBitmapDrawableFactory

/** De qual site é o curso: logotipo, sigla, nome e cor (para reconhecer de relance). */
enum class Plataforma(val sigla: String, val nome: String, val cor: Int, val logo: Int) {
    CJ("CJ", "Estratégia Carreiras Jurídicas", 0xFFB7762F.toInt(), R.drawable.logo_cj),
    EV("EV", "Estratégia Vestibulares", 0xFF1F5FBF.toInt(), R.drawable.logo_ev),
    EM("EM", "Estratégia Militares", 0xFF0F7F47.toInt(), R.drawable.logo_em),
    EO("OAB", "Estratégia OAB", 0xFFA3161F.toInt(), R.drawable.logo_eo),
    EC("EC", "Estratégia Concursos", 0xFF8C74DB.toInt(), R.drawable.logo_ec),
    QC("QC", "Qconcursos", 0xFFFF6512.toInt(), R.drawable.logo_qc),
    GR("GR", "Gran Cursos", 0xFF0E134D.toInt(), R.drawable.logo_gr),
    FC("FC", "Focus Concursos", 0xFF0A5BEA.toInt(), R.drawable.logo_fc),
    DC("DC", "Direção Concursos", 0xFFD7262E.toInt(), R.drawable.logo_dc),
    PC("PC", "pCloud", 0xFF17A9C4.toInt(), R.drawable.logo_pc),
    VK("VK", "VK Vídeo", 0xFFFF2B42.toInt(), R.drawable.logo_vk),
    OK("OK", "OK.ru", 0xFFEE8208.toInt(), R.drawable.logo_ok),
    YT("YT", "YouTube", 0xFFFF0033.toInt(), R.drawable.logo_yt),
    TB("TB", "TeraBox", 0xFF2F6BFF.toInt(), R.drawable.logo_tb);

    companion object {
        fun de(slug: String) = when {
            Qc.eh(slug) -> QC
            Gran.eh(slug) -> GR
            Focus.eh(slug) -> FC
            Direcao.eh(slug) -> DC
            PcloudCurso.eh(slug) -> PC
            Vk.eh(slug) -> VK
            Ok.eh(slug) -> OK
            YtSite.eh(slug) -> YT
            Terabox.eh(slug) -> TB
            CursoApi.ehConcursos(slug) || EcPacote.eh(slug) -> EC
            CursoApi.ehOab(slug) -> EO
            CursoApi.ehMil(slug) -> EM
            CursoApi.ehVest(slug) -> EV
            else -> CJ
        }

        /** Logotipo do site com cantos arredondados (igual em todos os temas). */
        fun selo(ctx: Context, slug: String, tamDp: Int = 36): View {
            val p = de(slug)
            val raio = Ui.dp(ctx, tamDp * 0.28f).toFloat()
            return ImageView(ctx).apply {
                setImageResource(p.logo)
                scaleType = ImageView.ScaleType.CENTER_CROP
                contentDescription = p.nome
                outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, raio) }
                }
                clipToOutline = true
            }
        }

        /** Logotipo pequeno para pôr ao lado de um texto (setCompoundDrawablesRelative). */
        fun logoTexto(ctx: Context, slug: String, tamDp: Int = 18): Drawable {
            val tam = Ui.dp(ctx, tamDp.toFloat())
            val bmp = BitmapFactory.decodeResource(ctx.resources, de(slug).logo)
            return RoundedBitmapDrawableFactory.create(ctx.resources, bmp).apply {
                cornerRadius = bmp.width * 0.24f
                setBounds(0, 0, tam, tam)
            }
        }
    }
}
