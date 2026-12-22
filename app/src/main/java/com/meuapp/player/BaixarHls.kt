package com.meuapp.player

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.provider.MediaStore
import android.webkit.CookieManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec


// Serviço de download: vídeos em partes (HLS), Focus, juntar vídeos e montar o MP4.
// Funções do BaixarService separadas por assunto (o estado continua no serviço).

// ---------------------------------------------------------------- juntar vídeos

/** Baixa os originais e junta tudo num .mp4 só, sem recodificar. */
internal fun BaixarService.juntarVideos(t: BaixarService.Tarefa, h: HlsCliente, lista: org.json.JSONArray, tmp: File): Pair<Uri, Long> {
    val itens = (0 until lista.length()).map { lista.getJSONObject(it) }
    if (itens.isEmpty()) throw Aviso("Nenhum vídeo escolhido.")
    t.anota("Modo: juntar ${itens.size} vídeos")
    val pesos = itens.map { it.optLong("tamanho").coerceAtLeast(1) }
    val totalPeso = pesos.sum().toDouble()
    var feito = 0L
    val partes = mutableListOf<File>()
    val nomes = itens.map { it.optString("nome") }
    itens.forEachIndexed { i, o ->
        val url = o.getString("url")
        val dest = File(tmp, "parte_$i.mp4")
        t.anota("Parte ${i + 1}: ${nomes[i]}")
        try {
            baixarArquivo(t, h, url, dest, null) { lidos, total ->
                val frac = if (total > 0) lidos.toDouble() / total else 0.0
                progresso(t, (((feito + pesos[i] * frac) / totalPeso) * 95).toInt())
            }
        } catch (e: Aviso) {
            throw Aviso("\"${nomes[i].take(60)}\": ${e.message}")
        }
        if (!ehFmp4(dest)) throw Aviso("\"${nomes[i]}\" não veio como MP4.")
        feito += pesos[i]
        partes += dest
    }
    progresso(t, -1)

    // Agrupa por formato: só dá para colar sem recodificar vídeos do mesmo formato.
    val formatos = partes.map { runCatching { Juntar.formato(it) }.getOrElse { e ->
        throw Aviso("Não consegui ler um dos vídeos (${e.message}).")
    } }.toMutableList()
    val porFormato = LinkedHashMap<String, MutableList<Int>>()
    formatos.forEachIndexed { i, f -> porFormato.getOrPut(f.chave) { mutableListOf() } += i }
    // formato principal: o de maior duração somada
    val principal = porFormato.maxByOrNull { (_, idx) -> idx.sumOf { itens[it].optInt("duracao").coerceAtLeast(1) } }!!.key
    val fp = formatos[porFormato[principal]!!.first()]
    val separados = mutableListOf<Int>()
    val colados = mutableListOf<Int>()
    val observacoes = mutableListOf<String>()
    val modo = t.p.optString("diferente", "ampliar") // ampliar | colar | separar
    fun podeColar(i: Int) = formatos[i].semResolucao == fp.semResolucao
    fun colar(i: Int, motivo: String) {
        val curto = nomes[i].take(60)
        if (podeColar(i)) {
            colados += i
            observacoes += "⚠️ \"$curto\" colado em ${formatos[i].res}, sem converter$motivo — alguns players podem falhar nesse trecho"
            t.anota("Parte ${i + 1} colada como está (${formatos[i].res})")
        } else {
            separados += i
            observacoes += "⚠️ \"$curto\" (${formatos[i].res}, áudio diferente) salvo num arquivo à parte"
            t.anota("Parte ${i + 1}: áudio em outro formato, não dá para colar — arquivo à parte")
        }
    }

    // Vídeos em outro formato: converte só eles para o formato principal (os demais não são tocados).
    val diferentes = porFormato.filterKeys { it != principal }.values.flatten().sorted()
    if (diferentes.isNotEmpty()) {
        t.anota("Formato principal: ${fp.res} · diferentes: " + diferentes.joinToString { "${it + 1} (${formatos[it].res})" })
        // taxa de dados do principal (para a conversão não perder nitidez)
        val idxP = porFormato[principal]!!
        val bytes = idxP.sumOf { partes[it].length() }
        val seg = idxP.sumOf { itens[it].optInt("duracao") }.coerceAtLeast(1)
        val taxa = maxOf(1_500_000, (bytes * 8 / seg * 1.3).toInt())
        t.anota("Modo para resolução diferente: $modo")
        diferentes.forEach { i ->
            val f = formatos[i]
            val curto = nomes[i].take(60)
            if (modo == "colar") { colar(i, ""); return@forEach }
            if (modo == "separar") {
                separados += i
                observacoes += "⚠️ \"$curto\" (${f.res}) salvo num arquivo à parte"
                return@forEach
            }
            Downloads.alterar(this, t.id) { it.observacao = "⚠️ Convertendo \"$curto\" (${f.res}) para ${fp.res}…" }
            nm.notify(BaixarService.ID_PROGRESSO, NotificationCompat.Builder(this, BaixarService.CANAL)
                .setSmallIcon(android.R.drawable.stat_sys_download).setContentTitle(t.titulo)
                .setContentText("Convertendo vídeo ${f.altura}p para ${fp.altura}p…")
                .setProgress(100, 0, true).setOngoing(true).setOnlyAlertOnce(true).build())
            val convertido = File(tmp, "convertido_$i.mp4")
            try {
                ConversorService.converter(this, partes[i], convertido, fp.largura, fp.altura, taxa,
                    fp.amostragem, fp.canais, f.canais, f.amostragem, { t.id in BaixarService.cancelados }) { pct ->
                    nm.notify(BaixarService.ID_PROGRESSO, NotificationCompat.Builder(this, BaixarService.CANAL)
                        .setSmallIcon(android.R.drawable.stat_sys_download).setContentTitle(t.titulo)
                        .setContentText("Convertendo vídeo ${f.altura}p para ${fp.altura}p… $pct%")
                        .setProgress(100, pct, false).setOngoing(true).setOnlyAlertOnce(true).build())
                }
                val novo = Juntar.formato(convertido)
                if (novo.chave != principal) throw IOException("formato após conversão: ${novo.res} (${novo.chave})")
                partes[i].delete()
                partes[i] = convertido
                formatos[i] = novo
                observacoes += "⚠️ \"$curto\" é ${f.res} no site — ampliado para ${fp.res}"
                t.anota("Parte ${i + 1} convertida de ${f.res} para ${fp.res} (taxa ${taxa / 1000} kbps)")
            } catch (e: Exception) {
                checar(t)
                t.anota("Conversão da parte ${i + 1} falhou: ${e.message}")
                colar(i, " (a ampliação falhou)")
            }
        }
        Downloads.alterar(this, t.id) { it.observacao = observacoes.joinToString("\n") }
    }

    fun juntarGrupo(idx: List<Int>, destino: File): Long {
        if (idx.size == 1) { partes[idx[0]].copyTo(destino, overwrite = true); return itens[idx[0]].optLong("duracao") }
        return try {
            Juntar.juntar(idx.map { partes[it] }, idx.map { nomes[it] }, destino, { t.anota(it) }, { t.id in BaixarService.cancelados },
                permitirResolucao = colados.isNotEmpty())
        } catch (e: Aviso) {
            throw e
        } catch (e: Exception) {
            t.anota("Junção falhou: ${e.javaClass.simpleName} ${e.message}")
            throw Aviso("Não consegui juntar os vídeos. Toque em \"Copiar detalhes\" e me envie.")
        }
    }

    // Plano B: o que não deu para converter vai num arquivo à parte.
    separados.forEach { i ->
        val extra = File(tmp, "extra_$i.mp4")
        partes[i].copyTo(extra, overwrite = true)
        val nomeExtra = nomes[i]
        val (uri, tam) = salvarNaGaleria(extra, BaixarService.nomeSeguro(nomeExtra) + ".mp4", "video/mp4")
        extra.delete()
        val idExtra = UUID.randomUUID().toString()
        Downloads.salvar(this, Downloads.Item(
            id = idExtra, titulo = BaixarService.nomeSeguro(nomeExtra), status = Downloads.CONCLUIDO, progresso = 100,
            uri = uri.toString(), tamanho = tam,
            pedido = JSONObject().put("qualidade", "Original · ${formatos[i].res}").toString(),
            observacao = "⚠️ Resolução diferente (${formatos[i].res}) — separado de \"${t.titulo}\"",
            detalhes = "Separado do download \"${t.titulo}\" por ter outra resolução (${formatos[i].res})."
        ))
        depoisDeBaixar(idExtra)
    }
    val grupos = mapOf(principal to partes.indices.filter { it !in separados }.toMutableList())
    progresso(t, -1)

    val idxPrincipal = grupos[principal]!!
    val saida = File(tmp, "juntado.mp4")
    val total = juntarGrupo(idxPrincipal, saida)
    val esperado = idxPrincipal.sumOf { itens[it].optInt("duracao") }
    if (esperado > 0) {
        val dif = kotlin.math.abs(total - esperado)
        t.anota(if (dif <= 3L * idxPrincipal.size + 5) "Conferência: ✅ ${total} s (site: ${esperado} s)"
                else "Conferência: ⚠️ arquivo com ${total} s, site informa ${esperado} s")
    }
    partes.forEach { it.delete() }
    return salvarNaGaleria(saida, BaixarService.nomeSeguro(t.titulo) + ".mp4", "video/mp4")
}

// ---------------------------------------------------------------- HLS

internal fun BaixarService.hls(t: BaixarService.Tarefa, h: HlsCliente, videoPl: String, audioPl: String?, tmp: File): Pair<Uri, Long> {
    t.anota("Modo: HLS · vídeo ${h.curto(videoPl)}" + (if (audioPl != null) " · áudio separado ${h.curto(audioPl)}" else ""))
    val partes = mutableListOf<File>()
    val v = File(tmp, "video")
    baixarMidia(h, videoPl, v, t, if (audioPl != null) 0 to 85 else 0 to 100)
    partes += v
    if (audioPl != null) {
        val a = File(tmp, "audio")
        baixarMidia(h, audioPl, a, t, 85 to 100)
        partes += a
    }
    progresso(t, -1)
    val mp4 = File(tmp, "final.mp4")
    val nome = BaixarService.nomeSeguro(t.titulo)

    if (audioPl == null) {
        // Áudio e vídeo no mesmo arquivo: guarda como veio, sem converter
        // (a conversão para MP4 perdia o áudio ou derrubava o app).
        val bruto = partes.first()
        return if (ehFmp4(bruto)) salvarNaGaleria(bruto, "$nome.mp4", "video/mp4")
        else salvarTs(bruto, "$nome.ts")
    }

    // Áudio separado: junta as duas faixas.
    try {
        val faixas = remux(partes, mp4)
        t.anota("Faixas no MP4: $faixas (${mp4.length() / 1048576} MB)")
        if (faixas.none { it.startsWith("audio/") }) throw IOException("sem faixa de áudio")
        return salvarNaGaleria(mp4, "$nome.mp4", "video/mp4")
    } catch (e: Exception) {
        t.anota("Junção de áudio e vídeo falhou: ${e.javaClass.simpleName} ${e.message}")
        throw Aviso("Não consegui juntar o áudio com o vídeo. Toque em \"Copiar detalhes\" e me envie.")
    }
}

internal fun BaixarService.baixarMidia(h: HlsCliente, urlPl: String, destino: File, t: BaixarService.Tarefa, faixa: Pair<Int, Int>) {
    // Focus (Panda): arquivo único lido por faixas e cifrado inteiro — o app decifra pedaço a pedaço
    if (Focus.ehHostVideo(runCatching { URL(urlPl).host }.getOrDefault(""))) return baixarMidiaFocus(urlPl, destino, t, faixa)
    val pl = try { h.lerPlaylist(urlPl) } catch (e: Aviso) { throw e } catch (e: IOException) {
        throw Aviso("A lista do vídeo veio em formato inválido.")
    }
    val txt = pl.txt
    val base = pl.url
    val chaves = HashMap<String, ByteArray>()
    var chave: ByteArray? = null
    var iv: ByteArray? = null
    var seq = 0L
    var mapa: String? = null
    val segs = ArrayList<BaixarService.Seg>()
    for (raw in txt.lines()) {
        val l = raw.trim()
        when {
            l.startsWith("#EXT-X-MEDIA-SEQUENCE:") -> seq = l.substringAfter(':').trim().toLongOrNull() ?: 0L
            l.startsWith("#EXT-X-KEY:") -> {
                val a = h.atributos(l)
                t.anota("Criptografia: ${a["METHOD"]} ${a["KEYFORMAT"] ?: ""}")
                when (a["METHOD"]) {
                    null, "NONE" -> { chave = null; iv = null }
                    "AES-128" -> {
                        val u = h.resolver(base, a["URI"] ?: throw Aviso("Chave do vídeo sem endereço."))
                        chave = chaves.getOrPut(u) { getComRetentativa(h, u, t) }
                        iv = a["IV"]?.let { hex(it) }
                    }
                    else -> throw Aviso("Este vídeo é protegido contra download (${a["METHOD"]}).")
                }
            }
            l.startsWith("#EXT-X-MAP:") -> mapa = h.atributos(l)["URI"]?.let { h.resolver(base, it) }
            l.startsWith("#EXT-X-BYTERANGE") -> throw Aviso("Formato de vídeo ainda não suportado (BYTERANGE).")
            l.isNotEmpty() && !l.startsWith("#") -> {
                segs += BaixarService.Seg(h.resolver(base, l), chave, iv, seq)
                seq++
            }
        }
    }
    if (segs.isEmpty()) throw Aviso("A lista do vídeo está vazia.")
    t.anota("Segmentos: ${segs.size} · primeiro: ${h.curto(segs.first().url)}")

    var ultima = 0L
    FileOutputStream(destino).use { out ->
        mapa?.let { out.write(getComRetentativa(h, it, t)) }
        segs.forEachIndexed { i, s ->
            checar(t)
            var b = getComRetentativa(h, s.url, t)
            val k = s.chave
            if (k != null) b = decifrar(b, k, s.iv ?: ivDaSequencia(s.seq))
            if (i == 0) t.anota("Início do 1º segmento: " + b.take(4).joinToString(" ") { "%02x".format(it) })
            out.write(semId3(b))
            val agora = System.currentTimeMillis()
            if (agora - ultima > 1000 || i == segs.size - 1) {
                ultima = agora
                progresso(t, faixa.first + (faixa.second - faixa.first) * (i + 1) / segs.size)
            }
        }
    }
}

internal fun BaixarService.pedacoFocus(t: BaixarService.Tarefa, u: String, ini: Long, compr: Long): ByteArray {
    var tent = 0
    while (true) {
        try { return Focus.baixarPedaco(this, u, ini, compr) }
        catch (e: IOException) { if (++tent >= 4) throw e; esperarRede(t); Thread.sleep(1500L * tent) }
    }
}

internal fun BaixarService.baixarMidiaFocus(urlPl: String, destino: File, t: BaixarService.Tarefa, faixa: Pair<Int, Int>) {
    val ps = Focus.pedacos(this, urlPl)
    if (ps.isEmpty()) throw Aviso("A lista do vídeo está vazia.")
    t.anota("Focus: ${ps.size} pedaços (decifrados pelo app)")
    var ultima = 0L
    FileOutputStream(destino).use { out ->
        ps.forEachIndexed { i, (u, ini, compr) ->
            checar(t)
            out.write(pedacoFocus(t, u, ini, compr))
            val agora = System.currentTimeMillis()
            if (agora - ultima > 1000 || i == ps.size - 1) {
                ultima = agora
                progresso(t, faixa.first + (faixa.second - faixa.first) * (i + 1) / ps.size)
            }
        }
    }
}

/** Segmentos de áudio puro (AAC) começam com uma etiqueta ID3 que atrapalha a junção. */
internal fun BaixarService.semId3(b: ByteArray): ByteArray {
    var ini = 0
    while (b.size - ini > 10 && b[ini] == 'I'.code.toByte() && b[ini + 1] == 'D'.code.toByte() && b[ini + 2] == '3'.code.toByte()) {
        val tam = ((b[ini + 6].toInt() and 0x7f) shl 21) or ((b[ini + 7].toInt() and 0x7f) shl 14) or
            ((b[ini + 8].toInt() and 0x7f) shl 7) or (b[ini + 9].toInt() and 0x7f)
        val rodape = if (b[ini + 5].toInt() and 0x10 != 0) 10 else 0
        ini += 10 + tam + rodape
    }
    return if (ini == 0 || ini >= b.size) b else b.copyOfRange(ini, b.size)
}

internal fun BaixarService.hex(s: String): ByteArray {
    val h = s.removePrefix("0x").removePrefix("0X").padStart(32, '0')
    return ByteArray(16) { h.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}

internal fun BaixarService.ivDaSequencia(seq: Long) = ByteArray(16).also {
    for (i in 0 until 8) it[15 - i] = (seq ushr (8 * i)).toByte()
}

internal fun BaixarService.decifrar(dados: ByteArray, chave: ByteArray, iv: ByteArray): ByteArray {
    val c = Cipher.getInstance("AES/CBC/PKCS5Padding")
    c.init(Cipher.DECRYPT_MODE, SecretKeySpec(chave, "AES"), IvParameterSpec(iv))
    return c.doFinal(dados)
}

// ---------------------------------------------------------------- conversão / gravação

internal fun BaixarService.ehFmp4(f: File): Boolean = f.inputStream().use {
    val b = ByteArray(8)
    it.read(b) == 8 && String(b, 4, 4, Charsets.ISO_8859_1) in setOf("ftyp", "styp", "moof")
}

/** Junta as faixas (vídeo e, se houver, áudio separado) num .mp4 sem recodificar. Retorna os tipos das faixas. */
internal fun BaixarService.remux(entradas: List<File>, saida: File): List<String> {
    val muxer = MediaMuxer(saida.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    val exs = entradas.map { f -> MediaExtractor().apply { setDataSource(f.path) } }
    val tipos = mutableListOf<String>()
    try {
        val destino = HashMap<Pair<Int, Int>, Int>()
        var temVideo = false
        var temAudio = false
        exs.forEachIndexed { e, ex ->
            for (i in 0 until ex.trackCount) {
                val fmt = ex.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                val usar = when {
                    mime.startsWith("video/") && !temVideo -> { temVideo = true; true }
                    mime.startsWith("audio/") && !temAudio -> { temAudio = true; true }
                    else -> false
                }
                if (!usar) continue
                ex.selectTrack(i)
                destino[e to i] = muxer.addTrack(fmt)
                tipos += mime
            }
        }
        if (!temVideo) throw IOException("sem faixa de vídeo")
        // Cada arquivo começa no zero (áudio AAC puro não tem relógio próprio).
        val bases = exs.map { it.sampleTime.coerceAtLeast(0) }
        muxer.start()
        val buf = ByteBuffer.allocate(8 * 1024 * 1024)
        val info = MediaCodec.BufferInfo()
        exs.forEachIndexed { e, ex ->
            while (true) {
                val tr = ex.sampleTrackIndex
                if (tr < 0) break
                val n = ex.readSampleData(buf, 0)
                if (n < 0) break
                val m = destino[e to tr]
                if (m != null) {
                    info.set(0, n, (ex.sampleTime - bases[e]).coerceAtLeast(0),
                        if (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0)
                            MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                    muxer.writeSampleData(m, buf, info)
                }
                ex.advance()
            }
        }
        muxer.stop()
        return tipos
    } finally {
        runCatching { muxer.release() }
        exs.forEach { runCatching { it.release() } }
    }
}
