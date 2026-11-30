package com.meuapp.player

import android.app.PendingIntent
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/** Playlist que está tocando (montada pela tela do capítulo, no mesmo processo). */
object PlaylistAtual {
    var slug = ""
    var chapterId = ""
    var nomeCapitulo = ""
    val itens = LinkedHashMap<String, MediaItem>()      // mediaId -> item completo (com endereço e legenda)
    val secaoDe = HashMap<String, String>()             // mediaId -> título da seção
}

/**
 * Toca a playlist em segundo plano: notificação, tela de bloqueio, fone e
 * Bluetooth (anterior/próximo pulam de vídeo). Guarda a posição e marca como
 * concluído o vídeo que termina.
 */
@OptIn(UnstableApi::class)
class PlaylistService : MediaSessionService() {

    private var sessao: MediaSession? = null
    private val handler = Handler(Looper.getMainLooper())
    private var anterior: String? = null

    private val salvarPeriodico = object : Runnable {
        override fun run() {
            salvar()
            handler.postDelayed(this, 5000)
        }
    }

    override fun onCreate() {
        super.onCreate()
        // cada pedido de vídeo/legenda leva o login atual do site
        val http = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(20_000)
            .setReadTimeoutMs(30_000)
        // o link "materiais/sign" leva o login e devolve o arquivo; o arquivo vai sem o login
        val comLogin = ResolvingDataSource.Factory(http) { spec ->
            val u = spec.uri.toString()
            when {
                !u.startsWith("http") -> spec
                // Concursos: link assinado que vence; renova se preciso (sem login no arquivo)
                u.contains("cdn.estrategiaconcursos.com.br") -> {
                    val f = runCatching { CursoApi.urlFresca(this, u) }.getOrDefault(u)
                    if (f == u) spec else spec.withUri(android.net.Uri.parse(f))
                }
                u.contains("/materiais/sign/") -> {
                    val f = CursoApi.enderecoFinal(this, u)
                    if (f == u) spec.withAdditionalHeaders(CursoApi.cabecalhosPara(this, u))
                    else spec.withUri(android.net.Uri.parse(f))
                }
                (spec.uri.host ?: "").endsWith("estrategia.com") -> spec.withAdditionalHeaders(CursoApi.cabecalhosPara(this, u))
                else -> spec
            }
        }
        val fonte = DefaultDataSource.Factory(this, comLogin)

        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(fonte))
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build(), true
            )
            .setHandleAudioBecomingNoisy(true)
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()

        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
                // terminou sozinho e passou para o próximo: o anterior está concluído
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) anterior?.let { Progresso.marcar(this@PlaylistService, it, true) }
                anterior = item?.mediaId
                item?.mediaId?.let { Progresso.ultimo(this@PlaylistService, PlaylistAtual.slug, PlaylistAtual.chapterId, it) }
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) player.currentMediaItem?.mediaId?.let { Progresso.marcar(this@PlaylistService, it, true) }
            }

            override fun onIsPlayingChanged(tocando: Boolean) {
                salvar()
            }
        })

        val abrir = PendingIntent.getActivity(
            this, 7, Intent(this, PlaylistPlayerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        sessao = MediaSession.Builder(this, player)
            .setId("playlist")
            .setSessionActivity(abrir)
            .setCallback(object : MediaSession.Callback {
                // os itens chegam sem o endereço: completa com a playlist montada na tela
                override fun onAddMediaItems(
                    s: MediaSession, c: MediaSession.ControllerInfo, itens: MutableList<MediaItem>
                ): ListenableFuture<MutableList<MediaItem>> =
                    Futures.immediateFuture(itens.map { PlaylistAtual.itens[it.mediaId] ?: it }.toMutableList())
            })
            .build()
        handler.postDelayed(salvarPeriodico, 5000)
    }

    private fun salvar() {
        val p = sessao?.player ?: return
        val id = p.currentMediaItem?.mediaId ?: return
        val dur = p.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L
        if (p.playbackState == Player.STATE_ENDED) return
        Progresso.posicao(this, id, p.currentPosition, dur)
    }

    override fun onGetSession(info: MediaSession.ControllerInfo): MediaSession? = sessao

    override fun onTaskRemoved(rootIntent: Intent?) {
        val p = sessao?.player
        if (p == null || !p.playWhenReady || p.mediaItemCount == 0) {
            salvar()
            stopSelf()
        }
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        salvar()
        sessao?.run {
            player.release()
            release()
        }
        sessao = null
        super.onDestroy()
    }
}
