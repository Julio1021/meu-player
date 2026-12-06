package com.meuapp.player

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import java.util.concurrent.Executors

/**
 * Notificação e tela de bloqueio do player do YouTube (que é uma página, não um
 * player do Android): uma "ponte" mostra ao sistema o vídeo, a capa e a posição,
 * e repassa tocar/pausar, anterior, próximo e arrastar a barra para o player.
 * O Media3 cuida da notificação de mídia e de manter o app vivo enquanto toca.
 */
@OptIn(UnstableApi::class)
class YtFundoService : MediaSessionService() {

    companion object {
        const val TOCAR = "mp.yt.tocar"
        const val PAUSAR = "mp.yt.pausar"
        const val PROXIMO = "mp.yt.proximo"
        const val ANTERIOR = "mp.yt.anterior"
        const val FECHAR = "mp.yt.fechar"
        const val IR_PARA = "mp.yt.ir:"     // + segundos

        /** Quem recebe os comandos (o player aberto). */
        @Volatile var comando: ((String) -> Unit)? = null
        @Volatile private var instancia: YtFundoService? = null

        /** O serviço de fundo está ligado? (para o registro de diagnóstico). */
        fun estaLigado() = instancia != null

        /** Liga o serviço (chame com o player na tela). */
        fun ligar(ctx: Context) {
            if (instancia != null) return
            runCatching {
                val i = Intent(ctx, YtFundoService::class.java)
                // v10.5: foreground de verdade ao sair da tela — startService()
                // não bastava quando a tela estava para ser parada
                if (android.os.Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
            }
        }

        /** Estado do vídeo para a notificação (thread principal). */
        fun atualizar(videoId: String, titulo: String, sub: String, tocando: Boolean, posMs: Long, durMs: Long,
                      temAnterior: Boolean, temProximo: Boolean, velocidade: Float) {
            instancia?.ponte?.atualizar(videoId, titulo, sub, tocando, posMs, durMs, temAnterior, temProximo, velocidade)
        }

        fun parar(ctx: Context) {
            if (instancia == null) return
            instancia?.ponte?.encerrar()
            runCatching { ctx.stopService(Intent(ctx, YtFundoService::class.java)) }
        }
    }

    private var sessao: MediaSession? = null
    private var ponte: Ponte? = null

    override fun onCreate() {
        super.onCreate()
        instancia = this
        val p = Ponte()
        ponte = p
        val abrir = PendingIntent.getActivity(this, 11,
            Intent(this, YtPlayerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        sessao = MediaSession.Builder(this, p).setId("youtube").setSessionActivity(abrir).build()
        runCatching {
            setMediaNotificationProvider(DefaultMediaNotificationProvider.Builder(this).build().apply { setSmallIcon(R.drawable.ms_coruja) })
        }
        sessao?.let { addSession(it) }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = sessao

    override fun onDestroy() {
        instancia = null
        sessao?.release()
        sessao = null
        ponte?.release()
        ponte = null
        super.onDestroy()
    }

    /** Player "de fachada": o que o sistema vê e controla; o vídeo de verdade está na página. */
    private inner class Ponte : SimpleBasePlayer(Looper.getMainLooper()) {
        private var videoId = ""
        private var titulo = ""
        private var sub = ""
        private var tocando = false
        private var posBase = 0L
        private var tBase = SystemClock.elapsedRealtime()
        private var durMs = 0L
        private var temAnterior = false
        private var temProximo = false
        private var velocidade = 1f
        private var capa: ByteArray? = null
        private var capaDe = ""
        private var fim = false
        private val rede = Executors.newSingleThreadExecutor()
        private val principal = android.os.Handler(Looper.getMainLooper())

        fun atualizar(id: String, t: String, s: String, toca: Boolean, pos: Long, dur: Long, ant: Boolean, prox: Boolean, vel: Float) {
            val mudou = id != videoId || t != titulo || s != sub || toca != tocando || dur != durMs ||
                ant != temAnterior || prox != temProximo || vel != velocidade || fim ||
                kotlin.math.abs(pos - posAgora()) > 2500
            videoId = id; titulo = t; sub = s; tocando = toca; durMs = dur; temAnterior = ant; temProximo = prox; velocidade = vel
            posBase = pos; tBase = SystemClock.elapsedRealtime()
            fim = false
            if (capaDe != id) buscarCapa(id)
            if (mudou) invalidateState()
        }

        fun encerrar() { fim = true; tocando = false; invalidateState() }

        private fun posAgora(): Long {
            val p = posBase + if (tocando) ((SystemClock.elapsedRealtime() - tBase) * velocidade).toLong() else 0L
            return if (durMs > 0) p.coerceAtMost(durMs) else p
        }

        private fun buscarCapa(id: String) {
            capaDe = id; capa = null
            rede.execute {
                val b = runCatching {
                    java.net.URL("https://i.ytimg.com/vi/$id/hqdefault.jpg").openStream().use { it.readBytes() }
                }.getOrNull()
                principal.post { if (capaDe == id && b != null) { capa = b; invalidateState() } }
            }
        }

        private fun item(uid: String, meta: MediaMetadata?, dur: Long) = MediaItemData.Builder(uid)
            .setMediaItem(MediaItem.Builder().setMediaId(uid).build())
            .setMediaMetadata(meta)
            .setDurationUs(if (dur > 0) dur * 1000 else C.TIME_UNSET)
            .setIsSeekable(dur > 0)
            .build()

        override fun getState(): State {
            if (fim || videoId.isEmpty()) return State.Builder()
                .setAvailableCommands(Player.Commands.EMPTY)
                .setPlaybackState(Player.STATE_IDLE)
                .build()
            val meta = MediaMetadata.Builder()
                .setTitle(titulo).setDisplayTitle(titulo).setArtist(sub).setAlbumArtist("YouTube")
                .apply { capa?.let { setArtworkData(it, MediaMetadata.PICTURE_TYPE_FRONT_COVER) } }
                .build()
            // vizinhos "de fachada": o sistema só mostra anterior/próximo se houver itens antes/depois
            val lista = ArrayList<MediaItemData>()
            if (temAnterior) lista += item("ant", null, 0)
            lista += item("atual:$videoId", meta, durMs)
            if (temProximo) lista += item("prox", null, 0)
            val atual = if (temAnterior) 1 else 0
            return State.Builder()
                .setAvailableCommands(Player.Commands.Builder().addAll(
                    Player.COMMAND_PLAY_PAUSE, Player.COMMAND_STOP,
                    Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
                    Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                    Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM, Player.COMMAND_SEEK_TO_MEDIA_ITEM,
                    Player.COMMAND_GET_CURRENT_MEDIA_ITEM, Player.COMMAND_GET_METADATA, Player.COMMAND_GET_TIMELINE
                ).build())
                .setPlayWhenReady(tocando, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
                .setPlaybackState(Player.STATE_READY)
                .setPlaybackParameters(androidx.media3.common.PlaybackParameters(velocidade))
                .setPlaylist(lista)
                .setCurrentMediaItemIndex(atual)
                .setContentPositionMs(PositionSupplier { posAgora() })
                .build()
        }

        private fun enviar(c: String) { comando?.invoke(c) }

        override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
            posBase = posAgora(); tBase = SystemClock.elapsedRealtime()
            tocando = playWhenReady
            enviar(if (playWhenReady) TOCAR else PAUSAR)
            return Futures.immediateVoidFuture()
        }

        override fun handleStop(): ListenableFuture<*> {
            enviar(PAUSAR)
            return Futures.immediateVoidFuture()
        }

        override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
            val atual = if (temAnterior) 1 else 0
            when {
                mediaItemIndex > atual -> enviar(PROXIMO)
                mediaItemIndex in 0 until atual -> enviar(ANTERIOR)
                else -> {
                    val p = positionMs.coerceAtLeast(0)
                    posBase = p; tBase = SystemClock.elapsedRealtime()
                    enviar(IR_PARA + (p / 1000))
                }
            }
            return Futures.immediateVoidFuture()
        }

        override fun handleRelease(): ListenableFuture<*> {
            rede.shutdownNow()
            return Futures.immediateVoidFuture()
        }
    }
}
