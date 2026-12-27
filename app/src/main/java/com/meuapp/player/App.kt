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
    @Volatile private var emPrimeiroPlano = false
    private val TOKEN_WIFI = Any()

    override fun onCreate() {
        super.onCreate()
        runCatching { CursoApi.iniciar(this) }
        Terabox.iniciar(this)
        estrearCoruja(this)
        temaAtual = tema(this)
        aplicarTema(this)
        if (brilho.profundo) runCatching { VidroProfundo.aquecer(this) }
        // guarda o motivo se o app fechar sozinho (mostrado na próxima abertura)
        val padrao = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            Registro.fechamento(this, t.name, e)
            runCatching {
                java.io.File(filesDir, "ultimo_erro.txt").writeText(
                    "Meu Player ${versaoApp(this)} · ${java.util.Date()}\nThread: ${t.name}\n" + android.util.Log.getStackTraceString(e).take(6000))
            }
            padrao?.uncaughtException(t, e)
        }
        IconeApp.curar(this)
        // com o app aberto: o Wi-Fi voltou, a fila que esperava começa na hora (sem esperar o agendamento)
        runCatching {
            val principal = android.os.Handler(mainLooper)
            getSystemService(android.net.ConnectivityManager::class.java).registerDefaultNetworkCallback(object : android.net.ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(n: android.net.Network, caps: android.net.NetworkCapabilities) {
                    if (!caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED) || !emPrimeiroPlano) return
                    principal.removeCallbacksAndMessages(TOKEN_WIFI)
                    principal.postAtTime({ runCatching { SoWifi.retomar(this@App, deFundo = false) } }, TOKEN_WIFI, android.os.SystemClock.uptimeMillis() + 2500)
                }
            })
        }
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            private val temaDe = WeakHashMap<Activity, Int>()
            private var visiveis = 0

            private fun vestir(a: Activity) {
                if (temaDe.containsKey(a)) return
                temaDe[a] = temaAtual
                val video = a is OfflinePlayerActivity
                val player = video || a is PlaylistPlayerActivity || a is YtPlayerActivity
                val b = brilho
                a.setTheme(if (player) b.estiloVideo else b.estilo)
                // fundo com os brilhos na cor do tema (as telas de vídeo ficam pretas)
                if (!video) a.window.setBackgroundDrawable(b.fundo(a))
            }

            override fun onActivityPreCreated(a: Activity, b: Bundle?) = vestir(a)
            override fun onActivityCreated(a: Activity, b: Bundle?) = vestir(a)
            override fun onActivityResumed(a: Activity) {
                // vídeo do YouTube tocando fora do player: a página vai, escondida, para esta tela
                YtMotor.retomou(a)
                // downloads que o Android interrompeu (app fechado no meio): continuam
                runCatching { BaixarService.retomarInterrompidos(a.applicationContext) }
                // aulas esperando o Wi-Fi: abriu o app já no Wi-Fi, começam
                runCatching { SoWifi.retomar(a.applicationContext, deFundo = false) }
                // o tema mudou enquanto esta tela estava aberta por trás: refaz com o tema novo
                if (temaDe[a] != null && temaDe[a] != temaAtual) a.recreate()
                LuzViva.aoAbrir(a)
                vestirAbertura(a)
            }
            override fun onActivityDestroyed(a: Activity) { temaDe.remove(a); YtMotor.hospedeSaindo(a) }
            override fun onActivityStarted(a: Activity) { visiveis++; emPrimeiroPlano = true }
            override fun onActivityPaused(a: Activity) { LuzViva.aoSair(a) }
            override fun onActivityStopped(a: Activity) {
                visiveis = (visiveis - 1).coerceAtLeast(0)
                emPrimeiroPlano = visiveis > 0
                // a tela que mostrava o vídeo do YouTube parou (bloqueio, Início): ele continua
                YtMotor.aoPararTela(a)
                // troca de ícone só com o app fora da tela (girar a tela não conta)
                if (visiveis == 0 && !a.isChangingConfigurations) IconeApp.aplicarPendente(this@App)
            }
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
        })
    }

    /**
     * Android 12+: a abertura do app (o ícone no meio, antes de a primeira tela aparecer) tem o fundo do Vidro Profundo em uso,
     * o escuro ou o claro, esteja o celular em que modo estiver. O Android guarda a escolha para as próximas vezes; nos
     * outros temas, a de sempre.
     */
    private fun vestirAbertura(a: Activity) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val p = a.getSharedPreferences("ui", Context.MODE_PRIVATE)
        // 0 = a de sempre, 1 = escura, 2 = clara (a 17.2 só tinha a escura e guardava sim ou não)
        val quer = if (!brilho.profundo) 0 else if (brilho.escuro) 1 else 2
        if (p.getInt("abertura_vidro", if (p.getBoolean("abertura_profundo", false)) 1 else 0) == quer) return
        runCatching {
            a.splashScreen.setSplashScreenTheme(when (quer) {
                1 -> R.style.Theme_MeuPlayer_T_Profundo; 2 -> R.style.Theme_MeuPlayer_T_ProfundoClaro; else -> android.content.res.Resources.ID_NULL })
            p.edit().putInt("abertura_vidro", quer).remove("abertura_profundo").apply()
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_MODERATE && brilho.profundo) VidroProfundo.soltarMemoria()
    }

    companion object {
        // os temas (os números antigos continuam valendo para quem já tinha escolhido)
        const val TEMA_SISTEMA = 0          // antigo "Sistema": vira Lavanda
        const val TEMA_LAVANDA = 1
        const val TEMA_SAFIRA = 2
        const val TEMA_VIDRO = 3
        const val TEMA_ESMERALDA = 5
        const val TEMA_RUBI = 6
        // temas dos sites (cores dos logotipos)
        const val TEMA_QCONCURSOS = 15
        const val TEMA_CARREIRAS = 16
        const val TEMA_ESTRATEGIA = 17
        // tema claro novo: azul vivo do print, sobre céu claro
        const val TEMA_AZUL_CEU = 18
        // tema claro novo: turquesa sobre água clara
        const val TEMA_TURQUESA = 19
        // os temas da coruja, das cores dos dois ícones do app
        const val TEMA_CORUJA = 20
        const val TEMA_CORUJA_PRATA = 21
        // verde-floresta e ouro, no estilo do Coruja Noite
        const val TEMA_CORUJA_VERDE = 22
        // verde vivo e ouro (claro e luminoso, sem escurecer)
        const val TEMA_CORUJA_PRADO = 23
        // tema claro novo: degradê verde-lima sobre vidro branco, da imagem de metas
        const val TEMA_CONSTANCIA = 24
        // tema escuro novo: vidro fosco sobre preto, das telas de referência
        const val TEMA_VIDRO_ESCURO = 25
        // tema escuro novo: vidro lapidado sobre azul-petróleo (Premium Glassmorphism)
        const val TEMA_PREMIUM = 26
        // tema claro novo: vidro branco cristalino e azul royal (Premium Royal Blue Glass)
        const val TEMA_ROYAL = 27
        // tema escuro novo: vidro com profundidade, do app Carteira
        const val TEMA_PROFUNDO = 28
        // tema claro novo: o mesmo vidro com profundidade, na versão clara
        const val TEMA_PROFUNDO_CLARO = 29

        @Volatile var temaAtual = TEMA_LAVANDA
            private set

        /** O tema atual (todos são de vidro, com cenário próprio). */
        val brilho: TemaVidro get() = TemasVidro.de(temaAtual)

        /** Fundo sólido para janelas por cima do site (o fundo dos temas é desenhado). */
        fun fundoSolido(): Int = brilho.solido

        /** Cor do tema atual para [id]. */
        fun corDoTema(id: Int): Int? = brilho.cor(id)

        /** Converte os temas antigos (eram 15) para um dos atuais. */
        private fun normalizar(t: Int) = when (t) {
            TEMA_LAVANDA, TEMA_SAFIRA, TEMA_ESMERALDA, TEMA_ESTRATEGIA, TEMA_AZUL_CEU, TEMA_TURQUESA,
            TEMA_CORUJA, TEMA_CORUJA_PRATA, TEMA_CORUJA_VERDE, TEMA_CONSTANCIA, TEMA_VIDRO_ESCURO, TEMA_PREMIUM, TEMA_ROYAL, TEMA_PROFUNDO,
            TEMA_PROFUNDO_CLARO -> t
            // temas retirados: vão para o mais parecido
            TEMA_CORUJA_PRADO -> TEMA_CORUJA_VERDE        // Coruja Prado → Coruja Floresta
            TEMA_VIDRO, 10, 13 -> TEMA_VIDRO_ESCURO       // Vidro (grafite e laranja), Café, Eclipse
            TEMA_RUBI, TEMA_QCONCURSOS, TEMA_CARREIRAS, 8 -> TEMA_LAVANDA   // Rubi, Qconcursos, Carreiras, Pêssego
            4, 14 -> TEMA_ESMERALDA                // Floresta, Eclipse claro
            7, 11, 12 -> TEMA_SAFIRA               // Oceano, Neblina, Aurora
            else -> TEMA_LAVANDA                   // Sistema, Ameixa
        }

        /**
         * Visual novo (v11): na primeira abertura, troca uma vez para o tema da coruja
         * que combina com o ícone em uso (azul → Coruja Noite, cinza → Coruja Prata).
         * O tema anterior fica guardado para o aviso "Voltar ao anterior".
         */
        private fun estrearCoruja(ctx: Context) {
            val p = ctx.getSharedPreferences("ui", Context.MODE_PRIVATE)
            if (p.getBoolean("repaginada_vista", false)) return
            val novo = if (runCatching { IconeApp.atual(ctx) }.getOrNull() == IconeApp.CINZA) TEMA_CORUJA_PRATA else TEMA_CORUJA
            p.edit().putInt("tema_antes_coruja", p.getInt("tema", TEMA_LAVANDA)).putInt("tema", novo)
                .putBoolean("repaginada_vista", true).putBoolean("repaginada_aviso", false).apply()
        }

        /** Tema de antes do visual novo, enquanto o aviso ainda não foi mostrado (null: nada a oferecer). */
        fun temaAntesDaCoruja(ctx: Context): Int? {
            val p = ctx.getSharedPreferences("ui", Context.MODE_PRIVATE)
            if (p.getBoolean("repaginada_aviso", true)) return null
            p.edit().putBoolean("repaginada_aviso", true).apply()
            return p.getInt("tema_antes_coruja", -1).takeIf { it >= 0 }?.let { normalizar(it) }?.takeIf { it != tema(ctx) }
        }

        fun tema(ctx: Context): Int {
            val p = ctx.getSharedPreferences("ui", Context.MODE_PRIVATE)
            val bruto = p.getInt("tema", TEMA_LAVANDA)
            val t = normalizar(bruto)
            if (t != bruto) p.edit().putInt("tema", t).apply()
            return t
        }

        fun definirTema(ctx: Context, t: Int) {
            ctx.getSharedPreferences("ui", Context.MODE_PRIVATE).edit().putInt("tema", t).apply()
            temaAtual = t
            if (brilho.profundo) runCatching { VidroProfundo.aquecer(ctx) }
            aplicarTema(ctx)
        }

        fun aplicarTema(ctx: Context) {
            AppCompatDelegate.setDefaultNightMode(
                if (TemasVidro.de(tema(ctx)).escuro) AppCompatDelegate.MODE_NIGHT_YES else AppCompatDelegate.MODE_NIGHT_NO
            )
        }
    }
}
