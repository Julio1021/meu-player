package com.meuapp.player

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat

/**
 * Mantém o player do YouTube tocando com o app em segundo plano ou a tela
 * desligada: notificação com tocar/pausar, anterior, próximo e fechar, e o
 * celular acordado (CPU e Wi-Fi) enquanto toca.
 */
class YtFundoService : Service() {

    companion object {
        private const val CANAL = "yt_fundo"
        private const val ID = 4317
        const val TOCAR = "mp.yt.tocar"
        const val PAUSAR = "mp.yt.pausar"
        const val PROXIMO = "mp.yt.proximo"
        const val ANTERIOR = "mp.yt.anterior"
        const val FECHAR = "mp.yt.fechar"

        /** Quem recebe os botões da notificação (o player aberto). */
        @Volatile var comando: ((String) -> Unit)? = null
        @Volatile private var instancia: YtFundoService? = null

        private var titulo = ""
        private var sub = ""
        private var tocando = false

        /** Liga (ou atualiza) a notificação. Chame com o player na tela para ligar. */
        fun mostrar(ctx: Context, titulo: String, sub: String, tocando: Boolean) {
            this.titulo = titulo; this.sub = sub; this.tocando = tocando
            val s = instancia
            if (s != null) { s.atualizar(); return }
            if (!tocando) return
            runCatching {
                val i = Intent(ctx, YtFundoService::class.java)
                if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
            }
        }

        fun parar(ctx: Context) {
            instancia?.let { runCatching { ctx.stopService(Intent(ctx, YtFundoService::class.java)) } }
        }
    }

    private var cpu: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instancia = this
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CANAL, "YouTube em segundo plano", NotificationManager.IMPORTANCE_LOW).apply {
                    setShowBadge(false); lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                })
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val n = notificacao()
        runCatching {
            if (Build.VERSION.SDK_INT >= 29) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            else startForeground(ID, n)
        }
        when (val a = intent?.action) {
            TOCAR, PAUSAR, PROXIMO, ANTERIOR, FECHAR -> {
                val f = comando
                if (f == null) { if (a == FECHAR || a == PAUSAR) { stopSelf(); return START_NOT_STICKY } }
                else f(a)
            }
        }
        travas()
        return START_NOT_STICKY
    }

    /** CPU e Wi-Fi acordados só enquanto toca (economiza bateria pausado). */
    private fun travas() {
        if (tocando) {
            if (cpu == null) cpu = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MeuPlayer:youtube").apply { setReferenceCounted(false) }
            if (wifi == null) wifi = runCatching {
                @Suppress("DEPRECATION")
                (applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager)
                    .createWifiLock(if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF, "MeuPlayer:youtube")
                    .apply { setReferenceCounted(false) }
            }.getOrNull()
            runCatching { cpu?.acquire(4 * 3600_000L) }
            runCatching { wifi?.acquire() }
        } else {
            runCatching { if (cpu?.isHeld == true) cpu?.release() }
            runCatching { if (wifi?.isHeld == true) wifi?.release() }
        }
    }

    fun atualizar() {
        runCatching { getSystemService(NotificationManager::class.java).notify(ID, notificacao()) }
        travas()
    }

    private fun acao(icone: Int, nome: String, a: String) = NotificationCompat.Action(icone, nome,
        PendingIntent.getService(this, a.hashCode(), Intent(this, YtFundoService::class.java).setAction(a),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))

    private fun notificacao(): Notification {
        val abrir = PendingIntent.getActivity(this, 11,
            Intent(this, YtPlayerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return NotificationCompat.Builder(this, CANAL)
            .setSmallIcon(R.drawable.ms_coruja)
            .setContentTitle(titulo.ifBlank { "YouTube" })
            .setContentText(sub)
            .setContentIntent(abrir)
            .setOngoing(tocando)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setColor(0xFFFF0033.toInt())
            .addAction(acao(R.drawable.ms_voltar, "Anterior", ANTERIOR))
            .addAction(if (tocando) acao(R.drawable.ms_pausar, "Pausar", PAUSAR) else acao(R.drawable.ms_play, "Tocar", TOCAR))
            .addAction(acao(R.drawable.ms_avancar, "Próximo", PROXIMO))
            .addAction(acao(R.drawable.ms_fechar, "Fechar", FECHAR))
            .build()
    }

    override fun onDestroy() {
        instancia = null
        runCatching { if (cpu?.isHeld == true) cpu?.release() }
        runCatching { if (wifi?.isHeld == true) wifi?.release() }
        super.onDestroy()
    }
}
