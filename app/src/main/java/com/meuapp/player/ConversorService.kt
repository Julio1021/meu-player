package com.meuapp.player

import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import androidx.annotation.OptIn
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import java.io.File
import java.io.IOException

/**
 * Converte UM vídeo para a resolução/áudio dos demais (para poder juntar sem
 * recodificar os outros). Roda num processo separado (":conversao"): se o
 * conversor travar, o app continua e o vídeo vai num arquivo à parte.
 * Comunicação por arquivos: <saida>.prog (andamento), .ok, .erro.
 */
@OptIn(UnstableApi::class)
class ConversorService : Service() {

    companion object {
        /**
         * Pede a conversão e espera terminar (rodar fora da thread principal).
         * Lança IOException com o motivo se não der certo.
         */
        fun converter(
            ctx: Context, entrada: File, saida: File, largura: Int, altura: Int, taxa: Int,
            taxaAmostragem: Int, canais: Int, canaisEntrada: Int, taxaAmostragemEntrada: Int,
            cancelado: () -> Boolean, progresso: (Int) -> Unit
        ) {
            val prog = File(saida.path + ".prog")
            val ok = File(saida.path + ".ok")
            val erro = File(saida.path + ".erro")
            listOf(saida, prog, ok, erro).forEach { it.delete() }
            ctx.startService(Intent(ctx, ConversorService::class.java)
                .putExtra("entrada", entrada.path).putExtra("saida", saida.path)
                .putExtra("largura", largura).putExtra("altura", altura).putExtra("taxa", taxa)
                .putExtra("amostragem", taxaAmostragem).putExtra("canais", canais)
                .putExtra("canaisEntrada", canaisEntrada).putExtra("amostragemEntrada", taxaAmostragemEntrada))
            val inicio = System.currentTimeMillis()
            while (true) {
                Thread.sleep(700)
                if (cancelado()) {
                    ctx.stopService(Intent(ctx, ConversorService::class.java))
                    throw IOException("cancelado")
                }
                if (ok.exists()) { listOf(prog, ok).forEach { it.delete() }; return }
                if (erro.exists()) {
                    val m = runCatching { erro.readText() }.getOrDefault("erro")
                    listOf(prog, erro).forEach { it.delete() }
                    throw IOException(m)
                }
                val ultimo = if (prog.exists()) prog.lastModified() else inicio
                if (System.currentTimeMillis() - ultimo > 45_000) {
                    ctx.stopService(Intent(ctx, ConversorService::class.java))
                    throw IOException("o conversor parou de responder")
                }
                runCatching { prog.readText().trim().toInt() }.getOrNull()?.let(progresso)
            }
        }
    }

    private var thread: HandlerThread? = null
    private var transformer: Transformer? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val i = intent ?: return START_NOT_STICKY
        val entrada = File(i.getStringExtra("entrada") ?: return START_NOT_STICKY)
        val saida = File(i.getStringExtra("saida") ?: return START_NOT_STICKY)
        val prog = File(saida.path + ".prog")
        val ok = File(saida.path + ".ok")
        val erro = File(saida.path + ".erro")
        val w = i.getIntExtra("largura", 1280)
        val h = i.getIntExtra("altura", 720)
        val taxa = i.getIntExtra("taxa", 2_000_000)
        val amostragem = i.getIntExtra("amostragem", -1)
        val amostragemEntrada = i.getIntExtra("amostragemEntrada", -1)
        val canais = i.getIntExtra("canais", -1)
        val canaisEntrada = i.getIntExtra("canaisEntrada", -1)

        val ht = HandlerThread("conversor").apply { start() }
        thread = ht
        val handler = Handler(ht.looper)
        handler.post {
            try {
                prog.writeText("0")
                val video = listOf<Effect>(Presentation.createForWidthAndHeight(w, h, Presentation.LAYOUT_SCALE_TO_FIT))
                val audio = mutableListOf<AudioProcessor>()
                if (amostragem > 0 && amostragemEntrada > 0 && amostragem != amostragemEntrada)
                    audio += SonicAudioProcessor().apply { setOutputSampleRateHz(amostragem) }
                if (canais > 0 && canaisEntrada > 0 && canais != canaisEntrada)
                    audio += ChannelMixingAudioProcessor().apply {
                        putChannelMixingMatrix(ChannelMixingMatrix.createForConstantGain(canaisEntrada, canais))
                    }
                val item = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(entrada)))
                    .setEffects(Effects(audio, video))
                    .build()
                val t = Transformer.Builder(this)
                    .setLooper(ht.looper)
                    .setVideoMimeType(MimeTypes.VIDEO_H264)
                    .setAudioMimeType(MimeTypes.AUDIO_AAC)
                    .setEncoderFactory(
                        DefaultEncoderFactory.Builder(this)
                            .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(taxa).build())
                            .build()
                    )
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, r: ExportResult) {
                            ok.writeText("ok"); encerrar()
                        }

                        override fun onError(composition: Composition, r: ExportResult, e: ExportException) {
                            erro.writeText("${e.errorCodeName}: ${e.message}"); encerrar()
                        }
                    })
                    .build()
                transformer = t
                t.start(item, saida.path)
                val ph = ProgressHolder()
                handler.post(object : Runnable {
                    override fun run() {
                        val tr = transformer ?: return
                        if (tr.getProgress(ph) == Transformer.PROGRESS_STATE_AVAILABLE) prog.writeText(ph.progress.toString())
                        else prog.setLastModified(System.currentTimeMillis())
                        handler.postDelayed(this, 1000)
                    }
                })
            } catch (e: Throwable) {
                runCatching { erro.writeText("${e.javaClass.simpleName}: ${e.message}") }
                encerrar()
            }
        }
        return START_NOT_STICKY
    }

    private fun encerrar() {
        transformer = null
        stopSelf()
    }

    override fun onDestroy() {
        // o Transformer só pode ser usado na thread dele
        thread?.let { t -> Handler(t.looper).post { runCatching { transformer?.cancel() }; transformer = null } }
        thread?.quitSafely()
        super.onDestroy()
    }
}
