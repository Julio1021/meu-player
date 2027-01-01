@file:OptIn(UnstableApi::class)

package com.meuapp.player

import android.content.Context
import android.media.AudioTrack
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessorChain
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.DefaultAudioTrackBufferSizeProvider
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** "Pular silêncios": a escolha (desligado de fábrica), a intensidade e o tempo poupado. */
object Silencio {
    class Nivel(val nome: String, val manterMs: Int, val desc: String)
    val niveis = listOf(
        Nivel("Suave", 600, "Encurta só as pausas longas"),
        Nivel("Normal", 350, "Tira as pausas sem apressar a fala"),
        Nivel("Forte", 180, "Quase sem pausas: rende mais, fala corrida"))

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("player", Context.MODE_PRIVATE)
    fun ligado(ctx: Context) = prefs(ctx).getBoolean("silencio", false)
    fun nivel(ctx: Context) = prefs(ctx).getInt("silencio_nivel", 1).coerceIn(0, niveis.size - 1)

    /** Quanto fica de cada pausa (lido pelo som a cada pedaço: mudar a intensidade vale na hora). */
    @Volatile internal var manterMs = 350
    fun carregar(ctx: Context) { manterMs = niveis[nivel(ctx)].manterMs }

    fun ligar(ctx: Context, sim: Boolean) {
        prefs(ctx).edit().putBoolean("silencio", sim).apply()
        PlaylistService.instancia?.aplicarSilencio()
    }

    fun definirNivel(ctx: Context, n: Int) { prefs(ctx).edit().putInt("silencio_nivel", n).apply(); carregar(ctx) }

    // ---- tempo poupado de verdade (já com a velocidade), contado quando o corte é ouvido
    private var aulaUs = 0L
    private var guardarUs = 0L
    @Synchronized internal fun somar(us: Long) { aulaUs += us; guardarUs += us }
    @Synchronized fun novaAula() { aulaUs = 0 }
    @Synchronized fun naAulaMs() = aulaUs / 1000
    @Synchronized fun guardar(ctx: Context) {
        val ms = guardarUs / 1000
        if (ms < 1000) return
        guardarUs -= ms * 1000
        prefs(ctx).edit().putLong("silencio_total", prefs(ctx).getLong("silencio_total", 0) + ms).apply()
    }
    @Synchronized fun totalMs(ctx: Context) = prefs(ctx).getLong("silencio_total", 0) + guardarUs / 1000

    fun tempo(ms: Long): String {
        val s = ms / 1000
        return when { s < 60 -> "$s s"; s < 3600 -> "${s / 60} min" + (if (s < 600 && s % 60 > 0) " ${s % 60} s" else ""); else -> "${s / 3600} h " + "%02d min".format(s / 60 % 60) }
    }

    /** Peças do player com o corte do app no lugar do que vem no Media3. Desligado, o som passa direto, como antes. */
    fun pecas(ctx: Context): DefaultRenderersFactory {
        carregar(ctx)
        return object : DefaultRenderersFactory(ctx) {
            // se o decodificador do aparelho recusar o vídeo, tenta o próximo em vez de dar erro
            init { setEnableDecoderFallback(true)
                val f = java.io.File(ctx.filesDir, "var"); val v = if (f.exists()) f.readText() else ""
                Medidor.log("VARIANTE $v")
                if ("late" in v) experimentalSetLateThresholdToDropDecoderInputUs(androidx.media3.common.C.TIME_UNSET)
                if ("vdur" in v) setEnableMediaCodecVideoRendererDurationToProgressUs(false)
            }

            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
                SaidaSilencio.Elo().let { elo -> SaidaSilencio(DefaultAudioSink.Builder(context).setEnableFloatOutput(enableFloatOutput)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    .run {
                        val folga = FolgaSilencio()
                        setAudioProcessorChain(CadeiaSilencio(folga) { elo.ouvinte?.onSilenceSkipped() }).setAudioTrackBufferSizeProvider(folga).setAudioTrackProvider(folga).build()
                    }, elo) }
        }
    }
}

/** Liga o [CorteSilencio] ao som do Media3. */
internal class ProcessadorSilencio : BaseAudioProcessor() {
    var ligado = false
    private var corte: CorteSilencio? = null
    private var formato = AudioProcessor.AudioFormat.NOT_SET
    private var fim: ByteBuffer? = null
    private var terminou = false

    override fun onConfigure(f: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (f.encoding != C.ENCODING_PCM_16BIT) throw AudioProcessor.UnhandledAudioFormatException(f)
        return f
    }

    override fun isActive() = super.isActive() && ligado

    override fun queueInput(b: ByteBuffer) {
        val c = corte ?: return
        c.manterMs = Silencio.manterMs
        val sai = replaceOutputBuffer(c.capacidade(b.remaining()))
        c.processar(b, sai)
        sai.flip()
    }

    // o último pedaço tem espaço próprio: o anterior ainda pode estar sendo escrito no alto-falante
    override fun onQueueEndOfStream() {
        val c = corte ?: return
        if (terminou) return   // o Media3 repete o aviso: o segundo apagaria o último pedaço
        terminou = true
        fim = ByteBuffer.allocateDirect(c.capacidade(0)).order(ByteOrder.nativeOrder()).also { c.terminar(it); it.flip() }.takeIf { it.hasRemaining() }
    }

    override fun getOutput(): ByteBuffer {
        val o = super.getOutput()
        if (o.hasRemaining()) return o
        return fim?.also { fim = null } ?: o
    }

    override fun isEnded() = super.isEnded() && fim == null

    override fun onFlush() {
        fim = null; terminou = false
        if (!isActive) { corte = null; formato = AudioProcessor.AudioFormat.NOT_SET; return }
        if (corte == null || formato != inputAudioFormat) { formato = inputAudioFormat; corte = CorteSilencio(formato.sampleRate, formato.channelCount) }
        corte?.recomecar()
    }

    override fun onReset() { corte = null; formato = AudioProcessor.AudioFormat.NOT_SET }

    fun puladosAte(us: Long): Long = corte?.puladosAte(us * formato.sampleRate / 1_000_000L) ?: 0L
    fun emUs(quadros: Long): Long = if (formato.sampleRate > 0) quadros * 1_000_000L / formato.sampleRate else 0L
}

/**
 * Folga do som. Enquanto a pausa é lida e descartada, nada novo vai para o alto-falante: com pouca folga o aparelho lento
 * fica mudo esperando. Ligado, o som fica pronto [LIGADO_US] à frente e a pausa some sem parar. Desligado, vale o tamanho
 * que o Media3 escolheria (a troca de velocidade continua rápida). Muda com a aula tocando.
 */
internal class FolgaSilencio : DefaultAudioTrackBufferSizeProvider(Builder()), DefaultAudioSink.AudioTrackProvider {
    private var ligado = false
    private var normal = 0          // tamanho de sempre, em bytes; 0 = som que não é PCM (não mexe)
    private var quadro = 1
    private var trilha: java.lang.ref.WeakReference<AudioTrack>? = null

    override fun getBufferSizeInBytes(min: Int, encoding: Int, outputMode: Int, pcmFrameSize: Int, sampleRate: Int, bitrate: Int, maxSpeed: Double): Int {
        normal = 0
        return super.getBufferSizeInBytes(min, encoding, outputMode, pcmFrameSize, sampleRate, bitrate, maxSpeed)
    }

    override fun getPcmBufferSizeInBytes(min: Int, sampleRate: Int, frameSize: Int): Int {
        normal = super.getPcmBufferSizeInBytes(min, sampleRate, frameSize); quadro = frameSize.coerceAtLeast(1)
        return maxOf(normal, (LIGADO_US * sampleRate / 1_000_000L).toInt() * quadro)
    }

    override fun getAudioTrack(c: AudioSink.AudioTrackConfig, a: AudioAttributes, sessao: Int, ctx: Context?): AudioTrack =
        DefaultAudioSink.AudioTrackProvider.DEFAULT.getAudioTrack(c, a, sessao, ctx).also { trilha = java.lang.ref.WeakReference(it); aplicar(it) }

    fun definir(sim: Boolean) { if (sim != ligado) { ligado = sim; trilha?.get()?.let(::aplicar) } }

    private fun aplicar(t: AudioTrack) {
        if (normal <= 0 || t.state != AudioTrack.STATE_INITIALIZED) return
        runCatching {
            t.bufferSizeInFrames = if (ligado) t.bufferCapacityInFrames else (normal / quadro).coerceAtMost(t.bufferCapacityInFrames)
            // o som começa assim que tem o de sempre, sem esperar a folga encher
            if (android.os.Build.VERSION.SDK_INT >= 31) t.startThresholdInFrames = (normal / quadro).coerceIn(1, t.bufferCapacityInFrames)
        }
    }

    private companion object { const val LIGADO_US = 1_000_000L }
}

/**
 * Corte + velocidade. Quanto da aula já passou = som que saiu no alto-falante (desfeita a velocidade) + os cortes que ele
 * já alcançou; cortes ainda por ouvir ficam de fora, senão a imagem saltaria antes de o som chegar na pausa.
 *
 * O Media3 tem um lugar próprio para os cortes ([getSkippedOutputFrameCount]), mas ele vale para o som todo, sem separar
 * os trechos: trocando a velocidade várias vezes seguidas (arrastar a barra), os cortes de um trecho somavam em outro, a
 * posição ia longe demais e a imagem congelava até alcançá-la. Dentro da duração de cada trecho isso não acontece.
 */
internal class CadeiaSilencio(private val folga: FolgaSilencio, private val aoPular: () -> Unit = {}) : AudioProcessorChain {
    private val corte = ProcessadorSilencio()
    private val sonic = SonicAudioProcessor()
    private var velocidade = 1f
    private var pulados = 0L
    private var aAvisarUs = 0L

    // o trecho recomeçou (velocidade, chave ou ponto da aula): a conta dele também
    private val marca = object : BaseAudioProcessor() {
        override fun queueInput(b: ByteBuffer) {}
        override fun onFlush() { pulados = 0L }
    }

    override fun getAudioProcessors(): Array<AudioProcessor> = arrayOf(marca, corte, sonic)
    override fun applyPlaybackParameters(p: PlaybackParameters): PlaybackParameters {
        sonic.setSpeed(p.speed); sonic.setPitch(p.pitch); velocidade = p.speed; return p
    }
    override fun applySkipSilenceEnabled(sim: Boolean): Boolean { corte.ligado = sim; folga.definir(sim); return sim }

    override fun getMediaDuration(us: Long): Long {
        val m = if (sonic.isActive) sonic.getMediaDuration(us) else us
        val p = corte.puladosAte(m.coerceAtLeast(0))
        if (p > pulados) {
            val novos = corte.emUs(p - pulados)
            Silencio.somar((novos / velocidade.coerceAtLeast(0.1f)).toLong())
            // a tela é avisada do salto (a barra acompanha na hora), sem um aviso para cada pedacinho
            aAvisarUs += novos
            if (aAvisarUs >= 300_000L) { aAvisarUs = 0; aoPular() }
        }
        pulados = p
        return m + corte.emUs(p)
    }

    override fun getSkippedOutputFrameCount() = 0L
}

/** Repassa ao player o aviso de "pulou silêncio" da [CadeiaSilencio]. */
internal class SaidaSilencio(saida: AudioSink, private val elo: Elo) : ForwardingAudioSink(saida) {
    class Elo { var ouvinte: AudioSink.Listener? = null }
    override fun setListener(l: AudioSink.Listener) { elo.ouvinte = l; super.setListener(l) }
}
