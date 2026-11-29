package com.meuapp.player

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer

/** Um vídeo original citado nos dados da página. */
data class VideoPagina(val nome: String, val url: String, val duracao: Int, val tamanho: Long)

object Juntar {

    /** "00:05:40" → 340 */
    private fun segundos(s: String?): Int {
        if (s.isNullOrBlank()) return 0
        val p = s.trim().split(':').mapNotNull { it.toDoubleOrNull() }
        return when (p.size) {
            3 -> (p[0] * 3600 + p[1] * 60 + p[2]).toInt()
            2 -> (p[0] * 60 + p[1]).toInt()
            1 -> p[0].toInt()
            else -> 0
        }
    }

    private fun ehMp4(u: String?) = u != null && u.startsWith("http") && u.substringBefore('?').lowercase().endsWith(".mp4")

    /** O melhor .mp4 de um objeto de vídeo: o original ("data") ou a maior resolução. */
    private fun mp4De(o: JSONObject): String? {
        o.optString("data").takeIf { ehMp4(it) }?.let { return it }
        val r = o.optJSONObject("resolutions") ?: return null
        return r.keys().asSequence()
            .mapNotNull { k -> r.optString(k).takeIf { ehMp4(it) }?.let { (Regex("(\\d{3,4})").find(k)?.value?.toIntOrNull() ?: 0) to it } }
            .maxByOrNull { it.first }?.second
    }

    /**
     * Procura nos dados da página (respostas guardadas, na ordem em que chegaram)
     * todos os vídeos com arquivo original .mp4, na ordem em que aparecem.
     */
    fun videosDaPagina(textos: List<String>): List<VideoPagina> {
        val r = LinkedHashMap<String, VideoPagina>()
        fun andar(no: Any?) {
            when (no) {
                is JSONObject -> {
                    val ehVideo = no.optString("type") == "video" || no.has("video_duration") || no.has("resolutions")
                    val url = if (ehVideo) mp4De(no) else null
                    if (url != null) {
                        val chave = url.substringBefore('?')
                        if (!r.containsKey(chave)) r[chave] = VideoPagina(
                            nome = no.optString("name").ifBlank { no.optString("original_name").ifBlank { "Vídeo ${r.size + 1}" } },
                            url = url,
                            duracao = segundos(no.optString("video_duration")),
                            tamanho = no.optLong("file_size")
                        )
                    } else no.keys().forEach { k -> andar(no.opt(k)) }
                }
                is JSONArray -> for (i in 0 until no.length()) andar(no.opt(i))
            }
        }
        textos.forEach { t -> runCatching { JSONTokener(t).nextValue() }.getOrNull()?.let { andar(it) } }
        return r.values.toList()
    }

    fun tempo(seg: Int): String {
        val h = seg / 3600
        val m = seg % 3600 / 60
        val s = seg % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    }

    // ------------------------------------------------------------------ junção

    private class Faixas(val ex: MediaExtractor, val video: Int, val audio: Int) {
        val vfmt: MediaFormat get() = ex.getTrackFormat(video)
        val afmt: MediaFormat? get() = if (audio >= 0) ex.getTrackFormat(audio) else null
    }

    /** Formato de um .mp4: vídeos com a mesma [chave] podem ser colados sem recodificar. */
    class Formato(val chave: String, val largura: Int, val altura: Int, val amostragem: Int, val canais: Int, val semResolucao: String) {
        val res get() = "${largura}×$altura"
    }

    fun formato(f: File): Formato {
        val x = abrir(f)
        try {
            val v = x.vfmt
            val a = x.afmt
            val w = int(v, MediaFormat.KEY_WIDTH)
            val h = int(v, MediaFormat.KEY_HEIGHT)
            val sr = int(a, MediaFormat.KEY_SAMPLE_RATE)
            val ch = int(a, MediaFormat.KEY_CHANNEL_COUNT)
            val chave = listOf(v.getString(MediaFormat.KEY_MIME), w, h, a?.getString(MediaFormat.KEY_MIME), sr, ch).joinToString("|")
            val semRes = listOf(v.getString(MediaFormat.KEY_MIME), a?.getString(MediaFormat.KEY_MIME), sr, ch).joinToString("|")
            return Formato(chave, w, h, sr, ch, semRes)
        } finally {
            runCatching { x.ex.release() }
        }
    }

    private fun abrir(f: File): Faixas {
        val ex = MediaExtractor()
        ex.setDataSource(f.path)
        var v = -1
        var a = -1
        for (i in 0 until ex.trackCount) {
            val m = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
            if (m.startsWith("video/") && v < 0) v = i
            if (m.startsWith("audio/") && a < 0) a = i
        }
        if (v < 0) { ex.release(); throw IOException("${f.name}: sem faixa de vídeo") }
        return Faixas(ex, v, a)
    }

    private fun bytes(fmt: MediaFormat?, chave: String): ByteArray? {
        val b = fmt?.takeIf { it.containsKey(chave) }?.getByteBuffer(chave) ?: return null
        val d = b.duplicate()
        d.rewind()
        return ByteArray(d.remaining()).also { d.get(it) }
    }

    private fun int(fmt: MediaFormat?, chave: String): Int {
        if (fmt == null || !fmt.containsKey(chave)) return -1
        return runCatching { fmt.getInteger(chave) }.getOrNull()
            ?: runCatching { fmt.getFloat(chave).toInt() }.getOrNull() ?: -1
    }

    /**
     * Cola os .mp4 um atrás do outro num único .mp4, copiando os quadros como estão
     * (sem recodificar: qualidade idêntica). [nomes] servem só para as mensagens.
     */
    fun juntar(
        partes: List<File>, nomes: List<String>, saida: File, anota: (String) -> Unit, cancelado: () -> Boolean,
        permitirResolucao: Boolean = false
    ): Long {
        val fs = mutableListOf<Faixas>()
        try {
            partes.forEach { fs += abrir(it) }
            val base = fs.first()
            val v0 = base.vfmt
            val a0 = base.afmt
            val w0 = int(v0, MediaFormat.KEY_WIDTH)
            val h0 = int(v0, MediaFormat.KEY_HEIGHT)
            anota("Base: ${v0.getString(MediaFormat.KEY_MIME)} ${w0}×$h0 · áudio ${a0?.getString(MediaFormat.KEY_MIME)} " +
                "${int(a0, MediaFormat.KEY_SAMPLE_RATE)} Hz ${int(a0, MediaFormat.KEY_CHANNEL_COUNT)} canais")

            // Confere se dá para juntar sem recodificar.
            fs.forEachIndexed { i, f ->
                val vf = f.vfmt
                val af = f.afmt
                val nome = nomes.getOrElse(i) { "vídeo ${i + 1}" }
                if (vf.getString(MediaFormat.KEY_MIME) != v0.getString(MediaFormat.KEY_MIME))
                    throw Aviso("\"$nome\" usa outro formato de vídeo. Desmarque esse vídeo e junte os demais.")
                if (!permitirResolucao && (int(vf, MediaFormat.KEY_WIDTH) != w0 || int(vf, MediaFormat.KEY_HEIGHT) != h0))
                    throw Aviso("\"$nome\" tem outra resolução (${int(vf, MediaFormat.KEY_WIDTH)}×${int(vf, MediaFormat.KEY_HEIGHT)}). Desmarque esse vídeo e junte os demais.")
                if ((af == null) != (a0 == null))
                    throw Aviso("\"$nome\" ${if (af == null) "não tem" else "tem"} áudio, diferente do primeiro. Desmarque esse vídeo.")
                if (af != null && a0 != null && (
                        af.getString(MediaFormat.KEY_MIME) != a0.getString(MediaFormat.KEY_MIME) ||
                            int(af, MediaFormat.KEY_SAMPLE_RATE) != int(a0, MediaFormat.KEY_SAMPLE_RATE) ||
                            int(af, MediaFormat.KEY_CHANNEL_COUNT) != int(a0, MediaFormat.KEY_CHANNEL_COUNT)))
                    throw Aviso("\"$nome\" tem o áudio em outro formato. Desmarque esse vídeo e junte os demais.")
            }

            val muxer = android.media.MediaMuxer(saida.path, android.media.MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            try {
                val tv = muxer.addTrack(v0)
                val ta = if (a0 != null) muxer.addTrack(a0) else -1
                muxer.start()

                val csd0 = (bytes(v0, "csd-0") ?: ByteArray(0)) + (bytes(v0, "csd-1") ?: ByteArray(0))
                val fps = int(v0, MediaFormat.KEY_FRAME_RATE).takeIf { it > 0 } ?: 30
                val durQuadro = 1_000_000L / fps
                val durAudio = if (a0 != null) 1024L * 1_000_000L / int(a0, MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(1) else 0L

                val buf = ByteBuffer.allocate(8 * 1024 * 1024)
                val info = MediaCodec.BufferInfo()
                var deslocamento = 0L

                fs.forEachIndexed { i, f ->
                    val ex = f.ex
                    ex.selectTrack(f.video)
                    if (f.audio >= 0) ex.selectTrack(f.audio)
                    // parâmetros de vídeo diferentes do primeiro: vão junto no 1º quadro
                    val csd = (bytes(f.vfmt, "csd-0") ?: ByteArray(0)) + (bytes(f.vfmt, "csd-1") ?: ByteArray(0))
                    val injetar = i > 0 && !csd.contentEquals(csd0) && csd.isNotEmpty()
                    if (injetar) anota("Parte ${i + 1}: parâmetros de vídeo diferentes — incluídos no primeiro quadro")
                    var primeiro = true
                    val inicio = ex.sampleTime.coerceAtLeast(0)
                    var fimV = 0L
                    var fimA = 0L
                    var n0 = 0
                    while (true) {
                        if (cancelado()) throw IOException("cancelado")
                        val tr = ex.sampleTrackIndex
                        if (tr < 0) break
                        buf.clear()
                        val n = ex.readSampleData(buf, 0)
                        if (n < 0) break
                        val t = (ex.sampleTime - inicio).coerceAtLeast(0)
                        val chave = ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0
                        if (tr == f.video) {
                            var dados = buf
                            var tam = n
                            if (primeiro && injetar) {
                                val novo = ByteBuffer.allocate(csd.size + n)
                                novo.put(csd)
                                buf.position(0); buf.limit(n)
                                novo.put(buf)
                                novo.flip()
                                dados = novo
                                tam = csd.size + n
                            }
                            primeiro = false
                            info.set(0, tam, deslocamento + t, if (chave) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                            muxer.writeSampleData(tv, dados, info)
                            fimV = maxOf(fimV, t + durQuadro)
                        } else if (tr == f.audio && ta >= 0) {
                            info.set(0, n, deslocamento + t, 0)
                            muxer.writeSampleData(ta, buf, info)
                            fimA = maxOf(fimA, t + durAudio)
                        }
                        n0++
                        ex.advance()
                    }
                    anota("Parte ${i + 1} (${nomes.getOrElse(i) { "" }}): $n0 quadros · ${(maxOf(fimV, fimA) / 1_000_000).toInt()} s")
                    deslocamento += maxOf(fimV, fimA)
                }
                muxer.stop()
                anota("Total: ${(deslocamento / 1_000_000).toInt()} s · ${saida.length() / 1048576} MB")
                return deslocamento / 1_000_000
            } finally {
                runCatching { muxer.release() }
            }
        } finally {
            fs.forEach { runCatching { it.ex.release() } }
        }
    }
}
