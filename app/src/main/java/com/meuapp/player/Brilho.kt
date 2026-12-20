package com.meuapp.player

import android.content.Context
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable

/**
 * Tema "com cenário": fundo desenhado (brilhos na cor do tema), cartões de vidro
 * e um cartão principal (herói) na cor principal. Todos os temas seguem este molde.
 */
interface Brilho {
    /** Tema escuro (modo noite) ou claro. */
    val escuro: Boolean
    /** Cor sólida de superfície (avisos, folhas) — os cartões são translúcidos. */
    val superficieSolida: Int
    fun cor(id: Int): Int?
    /** Fundo sólido para janelas que ficam por cima do site. */
    val solido: Int
    val estilo: Int
    val estiloVideo: Int
    fun cartao(raio: Float, borda: Int): GradientDrawable
    fun cartaoDestaque(raio: Float, borda: Int): Drawable
    fun fundo(ctx: Context): Drawable

    /** Cores do conteúdo dentro do cartão principal. */
    class Heroi(
        val texto: Int, val texto2: Int,
        val barra: Int, val trilho: Int,
        val quadro: Int, val quadroBorda: Int,
        val icone: Int, val iconeFundo1: Int, val iconeFundo2: Int
    )
    val heroi: Heroi

    /** Contorno fino próprio do tema nos cartões de lista (normal e o atual) e na barra de
     *  baixo, e a pílula do item ativo da barra. null = o padrão (cor de destaque),
     *  que é o que todos os temas usam, menos o Constância. */
    val contornoLista: Int? get() = null
    val contornoListaAtual: Int? get() = null
    val contornoNav: Int? get() = null
    val indicadorNav: Int? get() = null

    /** Fundo de um botão ligado ou de um item selecionado, e a cor do que vai por cima.
     *  null = o padrão de cada tela (destaque suave), que todos os temas usam, menos o
     *  Constância, onde ligado é o limão forte com preto por cima. */
    val ativo: Int? get() = null
    val sobreAtivo: Int? get() = null

    /** Vidro de verdade (desfoque do que está atrás) na barra de baixo e no menu lateral,
     *  com a pílula de vidro na aba aberta. Só o Vidro Escuro usa; os outros temas
     *  continuam com a barra de tinta lisa. */
    val vidroVivo: Boolean get() = false
}
