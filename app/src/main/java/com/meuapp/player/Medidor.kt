package com.meuapp.player
import android.content.*
import android.os.*
import android.util.Log
import androidx.media3.common.*
import androidx.media3.exoplayer.ExoPlayer
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
object Medidor {
    private val h = Handler(Looper.getMainLooper()); private var r: BroadcastReceiver? = null
    fun log(t: String) { Log.i("MED", "${SystemClock.elapsedRealtime()} $t") }
    fun ligar(c: Context, p: ExoPlayer) {
        log("SERVICO"); r?.let { runCatching { c.applicationContext.unregisterReceiver(it) } }; h.removeCallbacksAndMessages(null)
        p.addListener(object : Player.Listener {
            override fun onRenderedFirstFrame() = log("QUADRO1")
            override fun onPlaybackStateChanged(s: Int) = log("ESTADO $s")
            override fun onPlayerError(e: PlaybackException) = log("ERRO ${e.errorCode} ${e.message} ${e.cause}".replace('\n', ' '))
            override fun onMediaItemTransition(m: MediaItem?, x: Int) = log("ITEM ${m?.mediaId} motivo $x")
        })
        h.post(object : Runnable { override fun run() {
            val d = p.videoDecoderCounters
            log("P ${p.currentPosition} ${if (p.isPlaying) 1 else 0} ${if (p.skipSilenceEnabled) 1 else 0} ${p.playbackParameters.speed} ${Silencio.naAulaMs()} ${d?.renderedOutputBufferCount ?: 0} ${d?.droppedBufferCount ?: 0} ${Process.getElapsedCpuTime()} ${p.totalBufferedDuration}")
            h.postDelayed(this, 40) } })
        r = object : BroadcastReceiver() { override fun onReceive(x: Context, i: Intent) {
            i.getStringExtra("marca")?.let { log("MARCA $it") }
            if (i.hasExtra("sil")) Silencio.ligar(x, i.getIntExtra("sil", 0) == 1)
            if (i.hasExtra("vel")) p.setPlaybackSpeed(i.getFloatExtra("vel", 1f))
            i.getStringExtra("url")?.let { p.setMediaItem(MediaItem.fromUri(it)); p.prepare(); p.play(); log("URL $it") }
            if (i.hasExtra("ir") || i.hasExtra("pulo")) {
                val a = if (i.hasExtra("ir")) i.getIntExtra("ir", 0).toLong() else p.currentPosition + i.getIntExtra("pulo", 0)
                val t0 = SystemClock.elapsedRealtime(); p.seekTo(a)
                h.post(object : Runnable { override fun run() {
                    if (p.isPlaying && p.currentPosition > a + 80) log("BUSCA ${SystemClock.elapsedRealtime() - t0} ms para $a") else if (SystemClock.elapsedRealtime() - t0 < 15000) h.postDelayed(this, 10) else log("BUSCA FALHOU $a") } })
            }
            if (i.hasExtra("play")) p.playWhenReady = i.getIntExtra("play", 1) == 1
            if (i.hasExtra("yt")) { YtFundoService.ligar(x); h.postDelayed({ YtFundoService.atualizar("abc", "Aula do YouTube", "Canal", true, 60_000, 600_000, true, true, 1f) }, 2000) }
            if (i.hasExtra("estresse")) estresse(p, i.getIntExtra("estresse", 60) * 1000L)
        } }.also { c.applicationContext.registerReceiver(it, IntentFilter("MEDIR")) }
    }
    private fun estresse(p: ExoPlayer, dur: Long) {
        val l = (10..60).map { it / 20f } + listOf(.95f, .9f, 1f, .85f, .95f, 1.25f, .8f, .95f, .9f, 1.5f, .95f, .9f, .85f, .8f)
        val r = java.util.Random(5); var trocas = 0; var presos = 0; var pausas = 0; p.seekTo(0); p.play()
        var ult = 0L; var desde = SystemClock.elapsedRealtime(); val t0 = desde; var prox = desde + 2000
        h.post(object : Runnable { override fun run() {
            val a = SystemClock.elapsedRealtime(); val x = p.currentPosition
            if (kotlin.math.abs(x - ult) > 60) { if (a - desde > 1200) pausas++; ult = x; desde = a }
            if (x > 235_000) { p.seekTo(0); ult = 0; desde = a }
            if (a - desde > 5000) { presos++; log("PRESO estado=${p.playbackState} pos=$x erro=${p.playerError}"); p.seekTo(x + 1); desde = a; prox = a + 1500 }
            if (a >= prox && a - desde < 400) { p.setPlaybackSpeed(l[r.nextInt(l.size)]); trocas++; prox = a + (if (r.nextInt(3) == 0) 60 else 300 + r.nextInt(1000)) }
            if (a - t0 < dur) h.postDelayed(this, 30) else { p.setPlaybackSpeed(1f); log("FIMESTRESSE trocas=$trocas presos=$presos pausas=$pausas") }
        } })
    }
}
