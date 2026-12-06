package com.meuapp.player

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.widget.TextView

/** De qual site é o curso: sigla, nome e cor fixa (para reconhecer de relance). */
enum class Plataforma(val sigla: String, val nome: String, val cor: Int) {
    CJ("CJ", "Estratégia Carreiras Jurídicas", 0xFF3B5BDB.toInt()),
    EC("EC", "Estratégia Concursos", 0xFFE8590C.toInt()),
    QC("QC", "Qconcursos", 0xFF2B8A3E.toInt());

    companion object {
        fun de(slug: String) = when {
            Qc.eh(slug) -> QC
            CursoApi.ehConcursos(slug) -> EC
            else -> CJ
        }

        /** Selo quadrado arredondado com a sigla do site. */
        fun selo(ctx: Context, slug: String, tamDp: Int = 36): TextView {
            val p = de(slug)
            return TextView(ctx).apply {
                text = p.sigla
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                textSize = (tamDp * 0.33f).coerceAtLeast(10f)
                typeface = Typeface.DEFAULT_BOLD
                includeFontPadding = false
                background = Ui.fundo(p.cor, Ui.dp(ctx, tamDp * 0.3f).toFloat())
                contentDescription = p.nome
            }
        }
    }
}
