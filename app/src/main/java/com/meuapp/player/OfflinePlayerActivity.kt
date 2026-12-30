package com.meuapp.player

import android.content.pm.ActivityInfo
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView

/** Toca uma aula baixada, retomando de onde parou. */
@OptIn(UnstableApi::class)
class OfflinePlayerActivity : AppCompatActivity() {

    private var player: ExoPlayer? = null
    private var id: String? = null
    private var barra: BarraNavegacao? = null

    /** A alça do menu só com a tela em pé (deitado e na janela flutuante o vídeo fica livre). */
    private fun atualizarAlca() {
        barra?.bloqueada = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE ||
            isInPictureInPictureMode
        window.decorView.post { barra?.reposicionar() }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        atualizarAlca()
    }

    override fun onPictureInPictureModeChanged(pip: Boolean, newConfig: android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(pip, newConfig)
        atualizarAlca()
    }

    override fun onResume() {
        super.onResume()
        barra?.aoVoltar(); atualizarAlca()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        id = intent.getStringExtra("id")
        val item = id?.let { Downloads.obter(this, it) }
        val uri = item?.uri
        // só no VK (arquivo saiu do celular e não está no pCloud)
        val doVk = item != null && uri == null && item.nuvemId <= 0 && item.vk == "ok" && item.vkVideo != null
        // só no OK.ru (sem cópia no celular, no pCloud nem no VK)
        val doOk = item != null && uri == null && item.nuvemId <= 0 && !doVk && item.ok == "ok" && item.okVideo != null
        if (item == null || (uri == null && item.nuvemId <= 0 && !doVk && !doOk)) {
            Toast.makeText(this, "Vídeo não encontrado", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE

        val prefs = getSharedPreferences("player", MODE_PRIVATE)
        val p = ExoPlayer.Builder(this, Silencio.pecas(this))
            .apply {
                // o servidor de vídeo do VK quer os mesmos cabeçalhos do site
                if (doOk) setMediaSourceFactory(androidx.media3.exoplayer.source.DefaultMediaSourceFactory(
                    androidx.media3.datasource.DefaultDataSource.Factory(this@OfflinePlayerActivity,
                        androidx.media3.datasource.DefaultHttpDataSource.Factory()
                            .setUserAgent(Ok.cabecalhos(this@OfflinePlayerActivity)["User-Agent"])
                            .setDefaultRequestProperties(Ok.cabecalhos(this@OfflinePlayerActivity) - "User-Agent")
                            .setAllowCrossProtocolRedirects(true))))
                else if (doVk) setMediaSourceFactory(androidx.media3.exoplayer.source.DefaultMediaSourceFactory(
                    androidx.media3.datasource.DefaultDataSource.Factory(this@OfflinePlayerActivity,
                        androidx.media3.datasource.DefaultHttpDataSource.Factory()
                            .setUserAgent(Vk.cabecalhos(this@OfflinePlayerActivity)["User-Agent"])
                            .setDefaultRequestProperties(Vk.cabecalhos(this@OfflinePlayerActivity) - "User-Agent")
                            .setAllowCrossProtocolRedirects(true))))
            }
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000)
            .build()
        player = p

        val view = PlayerView(this).apply {
            setBackgroundColor(Color.BLACK)
            this.player = p
            setShowRewindButton(true)
            setShowFastForwardButton(true)
            setShowNextButton(false)
            setShowPreviousButton(false)
            controllerShowTimeoutMs = 3000
            keepScreenOn = true
        }
        barraVermelha(view)
        // repetir o vídeo
        view.setRepeatToggleModes(androidx.media3.common.util.RepeatModeUtil.REPEAT_TOGGLE_MODE_ONE)
        // moldura: o vídeo e a alça do menu (só em pé, abaixo do vídeo)
        val moldura = android.widget.FrameLayout(this)
        moldura.addView(view, android.widget.FrameLayout.LayoutParams(-1, -1))
        setContentView(moldura)
        barra = BarraNavegacao(this, moldura, R.id.nav_downloads, soAlca = true, principal = false,
            limiteTopo = { (moldura.height + moldura.width * 9 / 16) / 2 + Ui.dp(this, 12f) })
        atualizarAlca()

        p.skipSilenceEnabled = Silencio.ligado(this)
        p.playbackParameters = PlaybackParameters(prefs.getFloat("velocidade", 1f))
        if (uri != null) {
            p.setMediaItem(MediaItem.fromUri(Uri.parse(uri)), item.posicao)
        } else {
            // Só na nuvem (pCloud ou VK): pede um link e toca pela internet.
            Toast.makeText(this, when { doOk -> "Abrindo do OK.ru…"; doVk -> "Abrindo do VK…"; else -> "Abrindo do pCloud…" }, Toast.LENGTH_SHORT).show()
            Thread {
                val link = runCatching {
                    if (doOk) Ok.resolver(applicationContext, "https://ok.ru/mp/${item.okVideo}/max.mp4")
                    else if (doVk) VkEnvio.linkParaTocar(applicationContext, item.vkVideo!!)
                    else Pcloud.link(applicationContext, item.nuvemId)
                }
                runOnUiThread {
                    val pl = player ?: return@runOnUiThread
                    link.onSuccess { l ->
                        pl.setMediaItem(MediaItem.fromUri(l), item.posicao)
                        pl.prepare()
                        pl.playWhenReady = true
                    }.onFailure { e ->
                        Registro.erro(applicationContext, when { doOk -> "OK.ru"; doVk -> "VK"; else -> "pCloud" }, "não abriu \"${item.titulo.take(60)}\" para tocar", e)
                        val msg = when {
                            doOk -> e.message ?: "Não consegui abrir do OK.ru"
                            !doVk -> e.message ?: "Não consegui abrir do pCloud"
                            (e.message ?: "").contains("arquivo") -> "O VK ainda está processando este vídeo. Tente daqui a alguns minutos."
                            else -> "Não consegui abrir do VK: ${e.message}"
                        }
                        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                        finish()
                    }
                }
            }.start()
        }
        p.addListener(object : Player.Listener {
            override fun onPlaybackParametersChanged(pp: PlaybackParameters) {
                prefs.edit().putFloat("velocidade", pp.speed).apply()
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED && p.mediaItemCount > 0) salvarPosicao(0)
            }

            override fun onPlayerError(error: PlaybackException) {
                val ctx = applicationContext
                Registro.erro(ctx, "Offline", "${error.errorCodeName} em \"${item.titulo.take(60)}\"", error.cause)
                // o arquivo sumiu do celular (apagado pela galeria, por exemplo): corrige a lista
                val sumiu = uri != null && runCatching { contentResolver.openInputStream(Uri.parse(uri))?.close() ?: throw java.io.IOException() }.isFailure
                if (sumiu) {
                    Downloads.alterar(ctx, item.id) { it.uri = null }
                    val naNuvem = item.nuvem == "ok" || item.vk == "ok"
                    Toast.makeText(this@OfflinePlayerActivity,
                        if (naNuvem) "O arquivo foi apagado do celular. Abra de novo para tocar da nuvem."
                        else "O arquivo foi apagado do celular.", Toast.LENGTH_LONG).show()
                    finish()
                } else Toast.makeText(this@OfflinePlayerActivity,
                    "Não foi possível tocar este arquivo (${error.errorCodeName})", Toast.LENGTH_LONG).show()
            }
        })
        if (uri != null) {
            p.prepare()
            p.playWhenReady = true
        }
    }

    private fun salvarPosicao(pos: Long) {
        val i = id ?: return
        Downloads.alterar(this, i) { it.posicao = pos }
    }

    override fun onPause() {
        super.onPause()
        player?.let {
            Silencio.guardar(this)
            if (it.playbackState != Player.STATE_ENDED) salvarPosicao(it.currentPosition)
            it.pause()
        }
    }

    override fun onDestroy() {
        player?.release()
        player = null
        super.onDestroy()
    }
}
