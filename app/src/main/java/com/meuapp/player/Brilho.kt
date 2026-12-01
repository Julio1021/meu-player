package com.meuapp.player

import android.content.Context
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable

/**
 * Tema escuro "com cenário": fundo desenhado (brilhos), cartões de vidro e um
 * cartão principal (herói) com cores próprias. Aurora e Eclipse seguem este molde.
 */
interface Brilho {
    fun cor(id: Int): Int?
    /** Fundo sólido para janelas que ficam por cima do site. */
    val solido: Int
    val estilo: Int
    val estiloVideo: Int
    fun cartao(raio: Float, borda: Int): GradientDrawable
    fun cartaoDestaque(raio: Float, borda: Int): GradientDrawable
    fun fundo(ctx: Context): Drawable

    /** Cores do conteúdo dentro do cartão principal. */
    class Heroi(
        val texto: Int, val texto2: Int,
        val barra: Int, val trilho: Int,
        val quadro: Int, val quadroBorda: Int,
        val icone: Int, val iconeFundo1: Int, val iconeFundo2: Int
    )
    val heroi: Heroi
}
