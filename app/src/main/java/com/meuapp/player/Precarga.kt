package com.meuapp.player

import android.content.Context
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.upstream.Allocator

/**
 * Quanto o player carrega à frente (margem de segurança): Normal 2 min, Grande 5 min,
 * Máxima 10 min — escolhas separadas para o Wi-Fi e para os dados móveis.
 */
object Precarga {
    const val NORMAL = "normal"
    const val GRANDE = "grande"
    const val MAXIMA = "maxima"
    val opcoes = arrayOf(NORMAL, GRANDE, MAXIMA)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("player", Context.MODE_PRIVATE)
    fun wifi(ctx: Context) = prefs(ctx).getString("precarga_wifi", GRANDE)?.takeIf { it in opcoes } ?: GRANDE
    fun dados(ctx: Context) = prefs(ctx).getString("precarga_dados", NORMAL)?.takeIf { it in opcoes } ?: NORMAL
    fun definir(ctx: Context, dadosMoveis: Boolean, v: String) =
        prefs(ctx).edit().putString(if (dadosMoveis) "precarga_dados" else "precarga_wifi", v).apply()

    fun minutos(v: String) = when (v) { MAXIMA -> 10; GRANDE -> 5; else -> 2 }
    fun nome(v: String) = when (v) { MAXIMA -> "Máxima"; GRANDE -> "Grande"; else -> "Normal" } + " · ${minutos(v)} min"
    val descricoes = arrayOf("Normal — 2 minutos", "Grande — 5 minutos", "Máxima — 10 minutos")

    /** Minutos à frente agora (pela rede atual). */
    fun atualMs(ctx: Context) = minutos(if (Qualidade.redeMedida(ctx)) dados(ctx) else wifi(ctx)) * 60_000L

    /**
     * Teto de memória da reserva: até ~150 MB, sem passar de 35% da memória que o
     * Android dá ao app (celulares mais simples ficam com menos, sem risco de travar).
     */
    fun tetoBytes(): Int = (Runtime.getRuntime().maxMemory() * 0.35).toLong()
        .coerceIn(24L * 1024 * 1024, 150L * 1024 * 1024).toInt()
}

/**
 * Controle de carga do player com margem ajustável sem recriar o player:
 * carrega até a margem escolhida e só volta a carregar quando a reserva cai
 * à metade (a margem fica sempre cheia). O DefaultLoadControl por baixo cuida
 * do teto de memória e do início da reprodução.
 */
@UnstableApi
class CargaAjustavel(private val alvoMs: () -> Long) : LoadControl {
    private val base = DefaultLoadControl.Builder()
        .setBufferDurationsMs(600_000, 600_000, 1_500, 3_000)
        .setTargetBufferBytes(Precarga.tetoBytes())
        .setPrioritizeTimeOverSizeThresholds(false)
        .build()
    /** Onde a carga parou (µs de reserva), por player: só volta a carregar quando cai à metade disso. */
    private val parouEm = java.util.concurrent.ConcurrentHashMap<PlayerId, Long>()

    override fun shouldContinueLoading(parameters: LoadControl.Parameters): Boolean {
        var alvoUs = alvoMs().coerceIn(60_000L, 600_000L) * 1000
        // mais rápido que 1x: a margem é em tempo de reprodução
        if (parameters.playbackSpeed > 1f) alvoUs = Util.getMediaDurationForPlayoutDuration(alvoUs, parameters.playbackSpeed)
        // nunca acima do teto do controle de baixo (10 min): senão a margem nunca "enche" e o
        // rádio fica carregando pedacinhos sem parar (gasta bateria)
        alvoUs = minOf(alvoUs, 600_000_000L)
        val id = parameters.playerId
        val b = parameters.bufferedDurationUs
        if (b >= alvoUs) { parouEm[id] = alvoUs; return false }
        parouEm[id]?.let { p -> if (b > minOf(p, alvoUs) / 2) return false }
        parouEm.remove(id)
        val continua = base.shouldContinueLoading(parameters)
        // parou pelo teto de memória: o mesmo respiro, a partir de onde parou
        if (!continua && b > 0) parouEm[id] = b
        return continua
    }

    override fun shouldStartPlayback(parameters: LoadControl.Parameters) = base.shouldStartPlayback(parameters)
    override fun onPrepared(playerId: PlayerId) { parouEm.remove(playerId); base.onPrepared(playerId) }
    override fun onTracksSelected(parameters: LoadControl.Parameters, trackGroups: TrackGroupArray, trackSelections: Array<ExoTrackSelection?>) =
        base.onTracksSelected(parameters, trackGroups, trackSelections)
    override fun onStopped(playerId: PlayerId) { parouEm.remove(playerId); base.onStopped(playerId) }
    override fun onReleased(playerId: PlayerId) { parouEm.remove(playerId); base.onReleased(playerId) }
    override fun getAllocator(): Allocator = base.allocator
    override fun getBackBufferDurationUs(playerId: PlayerId) = base.getBackBufferDurationUs(playerId)
    override fun retainBackBufferFromKeyframe(playerId: PlayerId) = base.retainBackBufferFromKeyframe(playerId)
    override fun shouldContinuePreloading(timeline: androidx.media3.common.Timeline, mediaPeriodId: MediaSource.MediaPeriodId, bufferedDurationUs: Long) =
        base.shouldContinuePreloading(timeline, mediaPeriodId, bufferedDurationUs)
}
