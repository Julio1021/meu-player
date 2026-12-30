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
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.DefaultAudioTrackBufferSizeProvider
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
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
                DefaultAudioSink.Builder(context).setEnableFloatOutput(enableFloatOutput)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    .run {
                        val folga = FolgaSilencio()
                        setAudioProcessorChain(CadeiaSilencio(folga)).setAudioTrackBufferSizeProvider(folga).setAudioTrackProvider(folga).build()
                    }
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

    override fun getAudioTrack(c: AudioSink.AudioTrackConfig, a: AudioAttributes, sessao: Int): AudioTrack =
        DefaultAudioSink.AudioTrackProvider.DEFAULT.getAudioTrack(c, a, sessao).also { trilha = java.lang.ref.WeakReference(it); aplicar(it) }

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
 * Corte + velocidade. O Media3 pergunta a cada instante quanto já foi pulado e soma na posição: aqui só entram os cortes
 * que já saíram no alto-falante, senão a imagem saltaria (até meio segundo) antes de o som chegar na pausa.
 */
internal class CadeiaSilencio(private val folga: FolgaSilencio) : AudioProcessorChain {
    private val corte = ProcessadorSilencio()
    private val sonic = SonicSeguro()
    private var velocidade = 1f
    private var tocadoUs = -1L      // -1: o som novo (velocidade ou chave mudou) ainda não começou a sair
    private var pulados = 0L

    // avisa quando o som recomeça: até ele ser ouvido, valem os cortes de antes
    private val marca = object : BaseAudioProcessor() {
        override fun queueInput(b: ByteBuffer) {}
        override fun onFlush() { tocadoUs = -1L }
    }

    override fun getAudioProcessors(): Array<AudioProcessor> = arrayOf(marca, corte, sonic)
    override fun applyPlaybackParameters(p: PlaybackParameters): PlaybackParameters {
        sonic.velocidade(p.speed, p.pitch); velocidade = p.speed; return p
    }
    override fun applySkipSilenceEnabled(sim: Boolean): Boolean { corte.ligado = sim; folga.definir(sim); return sim }

    override fun getMediaDuration(us: Long): Long {
        val m = sonic.duracaoTocada(us)
        if (tocadoUs < 0) pulados = 0
        tocadoUs = m.coerceAtLeast(0)
        return m
    }

    override fun getSkippedOutputFrameCount(): Long {
        if (tocadoUs < 0) return pulados
        val p = corte.puladosAte(tocadoUs)
        if (p > pulados) Silencio.somar((corte.emUs(p - pulados) / velocidade.coerceAtLeast(0.1f)).toLong())
        pulados = p
        return p
    }
}
