package com.meuapp.player

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Build
import android.os.Bundle
import androidx.appcompat.app.AppCompatDelegate
import java.util.WeakHashMap

/** Aplica o tema escolhido em Ajustes (sistema, Lavanda, escuro ou Vidro) em todas as telas. */
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        temaAtual = tema(this)
        aplicarTema(this)
        // guarda o motivo se o app fechar sozinho (mostrado na próxima abertura)
        val padrao = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching {
                java.io.File(filesDir, "ultimo_erro.txt").writeText(
                    "Meu Player ${versaoApp(this)} · ${java.util.Date()}\nThread: ${t.name}\n" + android.util.Log.getStackTraceString(e).take(6000))
            }
            padrao?.uncaughtException(t, e)
        }
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            private val temaDe = WeakHashMap<Activity, Int>()

            private fun vestir(a: Activity) {
                if (temaDe.containsKey(a)) return
                temaDe[a] = temaAtual
                val video = a is OfflinePlayerActivity
                val player = video || a is PlaylistPlayerActivity
                when (temaAtual) {
                    TEMA_VIDRO -> {
                        a.setTheme(if (player) R.style.Theme_MeuPlayer_Vidro_Video else R.style.Theme_MeuPlayer_Vidro)
                        if (!video) a.window.setBackgroundDrawable(Vidro.fundo(a))
                    }
                    TEMA_VERDE -> a.setTheme(if (player) R.style.Theme_MeuPlayer_Verde_Video else R.style.Theme_MeuPlayer_Verde)
                    TEMA_MENTA -> a.setTheme(if (player) R.style.Theme_MeuPlayer_Menta_Video else R.style.Theme_MeuPlayer_Menta)
                    TEMA_RUBI -> a.setTheme(if (player) R.style.Theme_MeuPlayer_Rubi_Video else R.style.Theme_MeuPlayer_Rubi)
                }
            }

            override fun onActivityPreCreated(a: Activity, b: Bundle?) = vestir(a)
            override fun onActivityCreated(a: Activity, b: Bundle?) = vestir(a)
            override fun onActivityResumed(a: Activity) {
                // o tema mudou enquanto esta tela estava aberta por trás: refaz com o tema novo
                if (temaDe[a] != null && temaDe[a] != temaAtual) a.recreate()
            }
            override fun onActivityDestroyed(a: Activity) { temaDe.remove(a) }
            override fun onActivityStarted(a: Activity) {}
            override fun onActivityPaused(a: Activity) {}
            override fun onActivityStopped(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
        })
    }

    companion object {
        const val TEMA_SISTEMA = 0
        const val TEMA_CLARO = 1
        const val TEMA_ESCURO = 2
        const val TEMA_VIDRO = 3
        const val TEMA_VERDE = 4
        const val TEMA_MENTA = 5
        const val TEMA_RUBI = 6

        @Volatile var temaAtual = TEMA_SISTEMA
            private set

        val vidro get() = temaAtual == TEMA_VIDRO

        /** Cor do tema atual quando ele tem paleta própria (Vidro, Verde). */
        fun corDoTema(id: Int): Int? = when (temaAtual) {
            TEMA_VIDRO -> Vidro.cor(id)
            TEMA_VERDE -> Verde.cor(id)
            TEMA_MENTA -> Menta.cor(id)
            TEMA_RUBI -> Rubi.cor(id)
            else -> null
        }

        fun tema(ctx: Context) = ctx.getSharedPreferences("ui", Context.MODE_PRIVATE).getInt("tema", TEMA_SISTEMA)

        fun definirTema(ctx: Context, t: Int) {
            ctx.getSharedPreferences("ui", Context.MODE_PRIVATE).edit().putInt("tema", t).apply()
            temaAtual = t
            aplicarTema(ctx)
        }

        fun aplicarTema(ctx: Context) {
            AppCompatDelegate.setDefaultNightMode(
                when (tema(ctx)) {
                    TEMA_CLARO, TEMA_MENTA, TEMA_RUBI -> AppCompatDelegate.MODE_NIGHT_NO
                    TEMA_ESCURO, TEMA_VIDRO, TEMA_VERDE -> AppCompatDelegate.MODE_NIGHT_YES
                    else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
                }
            )
        }
    }
}
