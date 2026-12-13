package com.meuapp.player

import android.content.Context

/**
 * Velocidade das aulas: uma geral (vale para tudo) e, se o aluno quiser, uma própria por curso
 * ("Só neste curso") — professor que fala devagar num curso, rápido em outro. Mais uma
 * velocidade favorita (★), escolhida segurando um atalho.
 */
object Velocidade {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("player", Context.MODE_PRIVATE)

    fun geral(ctx: Context) = prefs(ctx).getFloat("velocidade", 1f)

    /** Velocidade própria do curso, se "Só neste curso" estiver ligado nele. */
    fun doCurso(ctx: Context, slug: String): Float? =
        if (slug.isBlank()) null else prefs(ctx).getFloat("vel_curso_$slug", -1f).takeIf { it > 0f }

    /** A velocidade que vale para o curso: a dele, se tiver; senão a geral. */
    fun para(ctx: Context, slug: String) = doCurso(ctx, slug) ?: geral(ctx)

    /** Guarda a velocidade escolhida: no curso (se ele tem a sua) ou na geral. */
    fun salvar(ctx: Context, slug: String, v: Float) {
        if (doCurso(ctx, slug) != null) prefs(ctx).edit().putFloat("vel_curso_$slug", v).apply()
        else prefs(ctx).edit().putFloat("velocidade", v).apply()
    }

    /** Liga/desliga a velocidade própria do curso (ligando, começa com [atual]). */
    fun definirNoCurso(ctx: Context, slug: String, ligar: Boolean, atual: Float) {
        if (slug.isBlank()) return
        prefs(ctx).edit().apply { if (ligar) putFloat("vel_curso_$slug", atual) else remove("vel_curso_$slug") }.apply()
    }

    fun favorita(ctx: Context): Float? = prefs(ctx).getFloat("vel_favorita", -1f).takeIf { it > 0f }
    fun definirFavorita(ctx: Context, v: Float?) {
        prefs(ctx).edit().apply { if (v == null) remove("vel_favorita") else putFloat("vel_favorita", v) }.apply()
    }
}
