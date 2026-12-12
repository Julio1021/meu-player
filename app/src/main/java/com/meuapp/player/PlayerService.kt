package com.meuapp.player

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat

/** Estado da aula tocando no site e canal de comandos para a página. */
object Midia {
    data class Estado(
        val tocando: Boolean, val posicao: Long, val duracao: Long,
        val velocidade: Float, val titulo: String
    )

    @Volatile var estado: Estado? = null

    /** Envia um comando para o player da página (definido pela MainActivity). */
    @Volatile var comando: ((String, Long) -> Unit)? = null

    fun enviar(c: String, arg: Long = 0) { comando?.invoke(c, arg) }
}

/**
 * Mantém a aula tocando com a tela desligada / app em segundo plano e mostra
 * os controles na notificação, na tela de bloqueio e nos botões do fone.
 */
class PlayerService : Service() {

    companion object {
        private const val CANAL = "reproducao"
        private const val ID = 2
        @Volatile private var rodando = false

        /** Publica o estado atual (ou encerra, se não houver aula aberta). */
        fun atualizar(ctx: Context) {
            val i = Intent(ctx, PlayerService::class.java).setAction("atualizar")
            // com o app em segundo plano o Android pode recusar iniciar o serviço: não derruba o app
            runCatching {
                when {
                    Midia.estado == null -> if (rodando) ctx.stopService(Intent(ctx, PlayerService::class.java))
                    rodando -> ctx.startService(i)
                    Midia.estado?.tocando == true -> ContextCompat.startForegroundService(ctx, i)
                }
            }.onFailure { Registro.erro(ctx, "Player", "o Android não deixou mostrar os controles da aula agora", it) }
        }
    }

    private lateinit var sessao: MediaSessionCompat
    private val nm by lazy { getSystemService(NotificationManager::class.java) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        rodando = true
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel(CANAL, "Reprodução", NotificationManager.IMPORTANCE_LOW).apply {
                    setShowBadge(false)
                }
            )
        }
        sessao = MediaSessionCompat(this, "MeuPlayer").apply {
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() = Midia.enviar("play")
                override fun onPause() = Midia.enviar("pause")
                override fun onStop() = Midia.enviar("pause")
                override fun onFastForward() = Midia.enviar("ff")
                override fun onRewind() = Midia.enviar("rew")
                override fun onSkipToNext() = Midia.enviar("ff")
                override fun onSkipToPrevious() = Midia.enviar("rew")
                override fun onSeekTo(pos: Long) = Midia.enviar("seek", pos)
                override fun onCustomAction(action: String?, extras: android.os.Bundle?) {
                    when (action) {
                        "rew" -> Midia.enviar("rew")
                        "ff" -> Midia.enviar("ff")
                    }
                }
            })
            setSessionActivity(abrirApp())
            isActive = true
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            "rew" -> Midia.enviar("rew")
            "ff" -> Midia.enviar("ff")
            "alternar" -> Midia.enviar("toggle")
            "fechar" -> {
                Midia.enviar("pause")
                Midia.estado = null
                encerrar()
                return START_NOT_STICKY
            }
        }
        if (!publicar()) {
            // pedido como serviço em primeiro plano, mas o vídeo já tinha parado: o Android exige o
            // aviso mesmo assim, senão fecha o app ("não chamou startForeground"); some na hora
            runCatching {
                ServiceCompat.startForeground(this, ID,
                    NotificationCompat.Builder(this, CANAL).setSmallIcon(R.drawable.ms_coruja)
                        .setContentTitle("Meu Player").setSilent(true).build(),
                    if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0)
            }
            encerrar()
        }
        return START_NOT_STICKY
    }

    private fun encerrar() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        rodando = false
        sessao.isActive = false
        sessao.release()
        nm.cancel(ID)
        super.onDestroy()
    }

    private fun abrirApp(): PendingIntent {
        // Volta para o app já aberto (não cria outra tela).
        val i = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        return PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun acao(nome: String): PendingIntent =
        PendingIntent.getService(
            this, nome.hashCode(),
            Intent(this, PlayerService::class.java).setAction(nome),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

    private fun publicar(): Boolean {
        val e = Midia.estado ?: return false

        sessao.setMetadata(
            MediaMetadataCompat.Builder()
                .putString(MediaMetadataCompat.METADATA_KEY_TITLE, e.titulo)
                .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, "Meu Player")
                .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, if (e.duracao > 0) e.duracao else -1)
                .build()
        )
        sessao.setPlaybackState(
            PlaybackStateCompat.Builder()
                .setActions(
                    PlaybackStateCompat.ACTION_PLAY or PlaybackStateCompat.ACTION_PAUSE or
                        PlaybackStateCompat.ACTION_PLAY_PAUSE or PlaybackStateCompat.ACTION_SEEK_TO or
                        PlaybackStateCompat.ACTION_FAST_FORWARD or PlaybackStateCompat.ACTION_REWIND or
                        PlaybackStateCompat.ACTION_STOP
                )
                // No Android 13+ estes viram os botões ao lado do play/pausa.
                .addCustomAction("rew", "Voltar 10 s", R.drawable.ic_voltar10)
                .addCustomAction("ff", "Avançar 10 s", R.drawable.ic_avancar10)
                .setState(
                    if (e.tocando) PlaybackStateCompat.STATE_PLAYING else PlaybackStateCompat.STATE_PAUSED,
                    e.posicao, if (e.tocando) e.velocidade else 0f
                )
                .build()
        )

        val n = NotificationCompat.Builder(this, CANAL)
            .setSmallIcon(R.drawable.ms_coruja)
            .setContentTitle(e.titulo)
            .setContentText(if (e.tocando) "Tocando" else "Pausado")
            .setContentIntent(abrirApp())
            .setDeleteIntent(acao("fechar"))
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setSilent(true)
            .addAction(R.drawable.ic_voltar10, "Voltar 10 s", acao("rew"))
            .addAction(
                if (e.tocando) R.drawable.ic_pausa else R.drawable.ic_play,
                if (e.tocando) "Pausar" else "Tocar", acao("alternar")
            )
            .addAction(R.drawable.ic_avancar10, "Avançar 10 s", acao("ff"))
            .addAction(R.drawable.ic_fechar, "Fechar", acao("fechar"))
            .setStyle(
                androidx.media.app.NotificationCompat.MediaStyle()
                    .setMediaSession(sessao.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2)
            )
            .build()

        ServiceCompat.startForeground(
            this, ID, n,
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0
        )
        return true
    }
}
