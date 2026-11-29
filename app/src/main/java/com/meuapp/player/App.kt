package com.meuapp.player

import android.app.Application
import android.content.Context
import androidx.appcompat.app.AppCompatDelegate

/** Aplica o tema escolhido em Ajustes (sistema, claro ou escuro) ao abrir o app. */
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        aplicarTema(this)
    }

    companion object {
        const val TEMA_SISTEMA = 0
        const val TEMA_CLARO = 1
        const val TEMA_ESCURO = 2

        fun tema(ctx: Context) = ctx.getSharedPreferences("ui", Context.MODE_PRIVATE).getInt("tema", TEMA_SISTEMA)

        fun definirTema(ctx: Context, t: Int) {
            ctx.getSharedPreferences("ui", Context.MODE_PRIVATE).edit().putInt("tema", t).apply()
            aplicarTema(ctx)
        }

        fun aplicarTema(ctx: Context) {
            AppCompatDelegate.setDefaultNightMode(
                when (tema(ctx)) {
                    TEMA_CLARO -> AppCompatDelegate.MODE_NIGHT_NO
                    TEMA_ESCURO -> AppCompatDelegate.MODE_NIGHT_YES
                    else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
                }
            )
        }
    }
}
