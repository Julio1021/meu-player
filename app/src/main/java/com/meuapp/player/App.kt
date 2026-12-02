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
        IconeApp.curar(this)
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            private val temaDe = WeakHashMap<Activity, Int>()
            private var visiveis = 0

            private fun vestir(a: Activity) {
                if (temaDe.containsKey(a)) return
                temaDe[a] = temaAtual
                val video = a is OfflinePlayerActivity
                val player = video || a is PlaylistPlayerActivity || a is YtPlayerActivity
                when (temaAtual) {
                    TEMA_VIDRO -> {
                        a.setTheme(if (player) R.style.Theme_MeuPlayer_Vidro_Video else R.style.Theme_MeuPlayer_Vidro)
                        if (!video) a.window.setBackgroundDrawable(Vidro.fundo(a))
                    }
                    TEMA_VERDE -> a.setTheme(if (player) R.style.Theme_MeuPlayer_Verde_Video else R.style.Theme_MeuPlayer_Verde)
                    TEMA_AURORA, TEMA_ECLIPSE, TEMA_ECLIPSE_CLARO -> brilho?.let { b ->
                        a.setTheme(if (player) b.estiloVideo else b.estilo)
                        if (!video) a.window.setBackgroundDrawable(b.fundo(a))
                    }
                    else -> Claros.estilo(temaAtual, player)?.let { a.setTheme(it) }
                }
            }

            override fun onActivityPreCreated(a: Activity, b: Bundle?) = vestir(a)
            override fun onActivityCreated(a: Activity, b: Bundle?) = vestir(a)
            override fun onActivityResumed(a: Activity) {
                // o tema mudou enquanto esta tela estava aberta por trás: refaz com o tema novo
                if (temaDe[a] != null && temaDe[a] != temaAtual) a.recreate()
            }
            override fun onActivityDestroyed(a: Activity) { temaDe.remove(a) }
            override fun onActivityStarted(a: Activity) { visiveis++ }
            override fun onActivityPaused(a: Activity) {}
            override fun onActivityStopped(a: Activity) {
                visiveis = (visiveis - 1).coerceAtLeast(0)
                // troca de ícone só com o app fora da tela (girar a tela não conta)
                if (visiveis == 0 && !a.isChangingConfigurations) IconeApp.aplicarPendente(this@App)
            }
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
        const val TEMA_OCEANO = 7
        const val TEMA_PESSEGO = 8
        const val TEMA_AMEIXA = 9
        const val TEMA_CAFE = 10
        const val TEMA_NEBLINA = 11
        const val TEMA_AURORA = 12
        const val TEMA_ECLIPSE = 13
        const val TEMA_ECLIPSE_CLARO = 14

        @Volatile var temaAtual = TEMA_SISTEMA
            private set

        val vidro get() = temaAtual == TEMA_VIDRO
        /** Tema com cenário próprio (Aurora, Eclipse), ou null. */
        val brilho: Brilho? get() = when (temaAtual) { TEMA_AURORA -> Aurora; TEMA_ECLIPSE -> Eclipse; TEMA_ECLIPSE_CLARO -> EclipseClaro; else -> null }

        /** Fundo sólido para janelas por cima do site, nos temas de fundo transparente. */
        fun fundoSolido(): Int? = if (temaAtual == TEMA_VIDRO) Vidro.SOLIDO else brilho?.solido

        /** Cor do tema atual quando ele tem paleta própria (Vidro, Verde). */
        fun corDoTema(id: Int): Int? = when (temaAtual) {
            TEMA_VIDRO -> Vidro.cor(id)
            TEMA_VERDE -> Verde.cor(id)
            TEMA_AURORA, TEMA_ECLIPSE, TEMA_ECLIPSE_CLARO -> brilho?.cor(id)
            else -> Claros.paletas[temaAtual]?.cores?.get(id)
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
                    TEMA_SISTEMA -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
                    TEMA_ESCURO, TEMA_VIDRO, TEMA_VERDE, TEMA_AURORA, TEMA_ECLIPSE -> AppCompatDelegate.MODE_NIGHT_YES
                    // Lavanda e os demais temas claros
                    else -> AppCompatDelegate.MODE_NIGHT_NO
                }
            )
        }
    }
}
