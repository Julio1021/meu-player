package com.meuapp.player

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * "Estou vendo na melhor qualidade?" para uma aula do TeraBox: pede as qualidades maiores de novo,
 * mede a imagem real que cada uma traz (pelo primeiro pedaço do vídeo) e compara com o arquivo
 * original — do qual lê só o cabeçalho, nunca o vídeo. Só no Wi-Fi e só quando a pessoa pede.
 */
object TeraboxQualidade {
    /** Uma qualidade pedida: a imagem que veio ([altura]; 0 = veio, mas não deu para medir) ou por que não veio. */
    class Item(val pedida: Int, val veio: Boolean, val altura: Int, val motivo: String)
    /** [original]: altura do arquivo original; 0 = não deu para ler ([semOriginal] diz por quê). */
    class Resultado(val itens: List<Item>, val original: Int, val semOriginal: String, val conta: Terabox.Conta? = null) {
        /** A maior imagem que o TeraBox entrega em partes (0 = não deu para medir). */
        val melhor get() = itens.filter { it.veio }.maxOfOrNull { it.altura } ?: 0
        val nenhuma get() = itens.none { it.veio }
        val falhaPassageira get() = itens.any { !it.veio && it.motivo == Terabox.POR_INTERNET }
    }

    enum class Veredito { MELHOR, QUASE_IGUAL, HA_MAIOR, LIMITE_SITE, SEM_ORIGINAL, INCERTO }

    /** Mesma altura, com folga para arredondamentos (1088 × 1080, 478 × 480). */
    private fun alcanca(a: Int, b: Int) = a >= b * 95 / 100

    /** [tocando] = altura na tela agora (0 = ainda não se sabe). Testada em TeraboxQualidadeTest. */
    fun veredito(tocando: Int, melhor: Int, original: Int): Veredito {
        val atual = if (tocando > 0) tocando else melhor
        return when {
            atual <= 0 -> Veredito.INCERTO
            melhor > 0 && !alcanca(atual, melhor) -> Veredito.HA_MAIOR
            original <= 0 -> Veredito.SEM_ORIGINAL
            alcanca(atual, original) -> Veredito.MELHOR
            // original pequeno: não há 720p/1080p para existir, e a diferença mal aparece no celular
            original <= 480 && atual >= original * 85 / 100 -> Veredito.QUASE_IGUAL
            melhor <= 0 -> Veredito.INCERTO
            else -> Veredito.LIMITE_SITE
        }
    }

    fun conferir(ctx: Context, pseudo: String): Resultado {
        if (Qualidade.redeMedida(ctx)) throw IOException("Conecte ao Wi-Fi para conferir: assim não gasta os dados móveis.")
        Terabox.esquecerRecusas()
        val conta = Terabox.conta(ctx, denovo = true)
        val itens = ArrayList<Item>()
        for (h in listOf(1080, 720, 480, 360)) {
            val t = Terabox.tentar(ctx, pseudo, h)
            val p = t.partes
            itens += if (p == null) Item(h, false, 0, t.motivo) else Item(h, true, runCatching { alturaReal(ctx, p.texto) }.getOrDefault(0), "")
            if (p != null) break   // as menores não interessam
            t.erro?.let { e -> if (e is SemLogin || e is Terabox.PastaSumiu) throw e }
        }
        var motivo = ""
        val original = try { alturaOriginal(ctx, pseudo) } catch (e: Exception) { motivo = e.message?.take(120) ?: e.javaClass.simpleName; 0 }
        val r = Resultado(itens, original, motivo, conta)
        Registro.info(ctx, "TeraBox", "qualidade conferida: " + itens.joinToString(" · ") { "${it.pedida}p " + if (it.veio) "→ imagem ${it.altura}p" else it.motivo } +
            " · conta: ${conta.campos}" +
            " · original ${if (original > 0) "${original}p" else "não lido ($motivo)"}")
        return r
    }

    /** Altura da imagem, medida no primeiro pedaço da lista (0 = não deu). Baixa no máximo 2 MB. */
    private fun alturaReal(ctx: Context, lista: String): Int {
        if ("METHOD=" in lista && "METHOD=NONE" !in lista || "#EXT-X-MAP" in lista) return 0
        val seg = lista.lines().firstOrNull { it.isNotBlank() && !it.startsWith("#") } ?: return 0
        val f = File(ctx.cacheDir, "tb_medir_${System.nanoTime()}.ts")
        val ex = MediaExtractor()
        try {
            val c = URL(seg).openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 15_000; c.readTimeout = 20_000
                Terabox.cabecalhosVideo(ctx, seg).forEach { (k, v) -> c.setRequestProperty(k, v) }
                if (c.responseCode !in 200..299) return 0
                f.writeBytes(lerAte(c, 2 * 1024 * 1024))
            } finally { c.disconnect() }
            ex.setDataSource(f.path)
            return (0 until ex.trackCount).map { ex.getTrackFormat(it) }
                .firstOrNull { it.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true }
                ?.let { minOf(it.getInteger(MediaFormat.KEY_WIDTH), it.getInteger(MediaFormat.KEY_HEIGHT)) }?.let(::arredondar) ?: 0
        } finally { runCatching { ex.release() }; f.delete() }
    }

    /** 1088 → 1080 (o vídeo é guardado em blocos de 16 linhas). */
    private fun arredondar(h: Int) = when (h) { 1088 -> 1080; 368 -> 360; else -> h }

    private fun lerAte(c: HttpURLConnection, max: Int): ByteArray = c.inputStream.use { inp ->
        val s = java.io.ByteArrayOutputStream(); val b = ByteArray(16384)
        while (s.size() < max) { val n = inp.read(b, 0, minOf(b.size, max - s.size())); if (n < 0) break; s.write(b, 0, n) }
        s.toByteArray()
    }

    // ---------------------------------------------------------------- arquivo original (só o cabeçalho)

    private fun alturaOriginal(ctx: Context, pseudo: String): Int {
        val info = Terabox.dadosDoArquivo(ctx, pseudo)
        alturaInformada(info)?.let { return it }
        val link = info.optString("dlink").takeIf { it.startsWith("https://") } ?: throw IOException("o TeraBox não informou a resolução")
        val total = info.optLong("size")
        val leitor = Leitor(ctx, link)
        val (w, h) = dimensoesMp4(total, leitor::ler) ?: throw IOException("formato do arquivo não reconhecido")
        return arredondar(minOf(w, h))
    }

    /** Resolução que o próprio TeraBox informa, se informar (width/height ou "resolution"). Testada. */
    internal fun alturaInformada(o: JSONObject): Int? {
        fun par(w: Int, h: Int) = if (w >= 100 && h >= 100) minOf(w, h) else null
        par(o.optInt("width"), o.optInt("height"))?.let { return it }
        val n = Regex("\\d{3,5}").findAll(o.optString("resolution")).map { it.value.toInt() }.toList()
        return if (n.size == 2) par(n[0], n[1]) else null
    }

    /** Endereço final do arquivo original (depois dos redirecionamentos) e o tamanho. */
    fun linkOriginal(ctx: Context, pseudo: String): Pair<String, Long> {
        val info = Terabox.dadosDoArquivo(ctx, pseudo)
        val l = Leitor(ctx, info.optString("dlink").takeIf { it.startsWith("https://") } ?: throw IOException("O TeraBox não liberou o arquivo original."))
        l.ler(0, 8) ?: throw IOException("O arquivo original veio vazio.")
        return l.url to (if (l.total > 0) l.total else info.optLong("size"))
    }

    /** Lê trechos do arquivo (64 KB por pedido). Servidor que não aceita trecho: desiste, para nunca baixar o vídeo. */
    private class Leitor(val ctx: Context, var url: String) {
        var total = 0L; private set
        private var ini = -1L; private var bloco = ByteArray(0); private var pedidos = 0
        fun ler(pos: Long, n: Int): ByteArray? {
            if (ini < 0 || pos < ini || pos + n > ini + bloco.size) { bloco = pedir(pos); ini = pos }
            val de = (pos - ini).toInt()
            return if (de + n <= bloco.size) bloco.copyOfRange(de, de + n) else null
        }
        private fun pedir(pos: Long): ByteArray {
            if (++pedidos > 12) throw IOException("cabeçalho do arquivo não encontrado")
            for (salto in 0..5) {
                val c = URL(url).openConnection() as HttpURLConnection
                try {
                    c.connectTimeout = 15_000; c.readTimeout = 20_000
                    c.instanceFollowRedirects = false   // cada servidor recebe só o login dele
                    Terabox.cabecalhosVideo(ctx, url).forEach { (k, v) -> c.setRequestProperty(k, v) }
                    c.setRequestProperty("Range", "bytes=$pos-${pos + 65535}")
                    val cod = c.responseCode
                    if (cod in 300..399) { url = URL(URL(url), c.getHeaderField("Location") ?: throw IOException("redirecionamento sem destino")).toString(); continue }
                    if (cod != 206) throw IOException("o TeraBox não deixou ler o arquivo original (HTTP $cod)")
                    total = c.getHeaderField("Content-Range")?.substringAfterLast('/')?.trim()?.toLongOrNull() ?: total
                    return lerAte(c, 65536)
                } finally { c.disconnect() }
            }
            throw IOException("redirecionamentos demais")
        }
    }

    /**
     * Largura e altura de um .mp4/.mov andando pelas "caixas" do arquivo (moov › trak › tkhd), sem
     * passar pelo vídeo. [ler] (posição, quantidade) devolve null fora do arquivo. Testada.
     */
    internal fun dimensoesMp4(total: Long, ler: (Long, Int) -> ByteArray?): Pair<Int, Int>? {
        fun u32(b: ByteArray, i: Int) = ((b[i].toLong() and 255) shl 24) or ((b[i + 1].toLong() and 255) shl 16) or ((b[i + 2].toLong() and 255) shl 8) or (b[i + 3].toLong() and 255)
        class Caixa(val tipo: String, val dentro: Long, val fim: Long)
        fun caixa(pos: Long, limite: Long): Caixa? {
            if (limite > 0 && pos + 8 > limite) return null
            val b = ler(pos, 8) ?: return null
            val tipo = String(b, 4, 4, Charsets.ISO_8859_1)
            if (!tipo.all { it.code in 32..126 || it.code == 169 }) return null
            var tam = u32(b, 0); var cab = 8L
            if (tam == 1L) { val g = ler(pos + 8, 8) ?: return null; tam = (u32(g, 0) shl 32) or u32(g, 4); cab = 16 }
            else if (tam == 0L) tam = (if (limite > 0) limite else Long.MAX_VALUE / 2) - pos
            return if (tam < cab) null else Caixa(tipo, pos + cab, pos + tam)
        }
        fun filhas(de: Long, ate: Long, max: Int, f: (Caixa) -> Pair<Int, Int>?): Pair<Int, Int>? {
            var p = de
            for (i in 0 until max) { val c = caixa(p, ate) ?: return null; f(c)?.let { return it }; p = c.fim }
            return null
        }
        return filhas(0, total, 30) { a ->
            if (a.tipo != "moov") null else filhas(a.dentro, a.fim, 30) { t ->
                if (t.tipo != "trak") null else filhas(t.dentro, t.fim, 10) { k ->
                    if (k.tipo != "tkhd") null else {
                        val v = ler(k.dentro, 1)?.get(0)?.toInt() ?: 0
                        ler(k.dentro + if (v == 1) 88 else 76, 8)?.let { b -> (u32(b, 0) shr 16).toInt() to (u32(b, 4) shr 16).toInt() }
                            ?.takeIf { it.first > 0 && it.second > 0 }
                    }
                }
            }
        }
    }

    // ---------------------------------------------------------------- texto para a pessoa

    /** Explicação do resultado. [maxima] = o app está na qualidade máxima agora. Testada. */
    fun texto(r: Resultado, tocando: Int, maxima: Boolean): Pair<String, String> {
        val v = veredito(tocando, r.melhor, r.original)
        val titulo = when (v) {
            Veredito.MELHOR -> "É a melhor qualidade"
            Veredito.QUASE_IGUAL -> "Praticamente igual ao original"
            Veredito.HA_MAIOR -> "Dá para melhorar"
            Veredito.LIMITE_SITE -> if (r.falhaPassageira) "Não deu para ter certeza" else "É a melhor que o TeraBox entrega"
            Veredito.SEM_ORIGINAL -> if (r.falhaPassageira) "Não deu para ter certeza" else "É a maior que o TeraBox entregou"
            Veredito.INCERTO -> "Não deu para conferir"
        }
        val sb = StringBuilder()
        sb.append("Tocando: ${if (tocando > 0) "${tocando}p" else "ainda não carregou"}\n")
        sb.append("Original: ${if (r.original > 0) "${r.original}p" else "não consegui ler"}\n\n")
        r.itens.forEach { i -> sb.append("${i.pedida}p: " + (if (!i.veio) i.motivo else if (i.altura > 0) "entregou, com imagem de ${i.altura}p" else "entregou") + "\n") }
        r.conta?.let { sb.append("Conta no TeraBox: ${when (it.premium) { true -> "Premium"; false -> "grátis"; null -> "não deu para ver" }}\n") }
        sb.append("\n").append(when (v) {
            Veredito.MELHOR -> "A imagem é igual à do arquivo original."
            Veredito.QUASE_IGUAL -> "O original é ${r.original}p. Não existe versão maior desta aula."
            Veredito.HA_MAIOR -> if (maxima) "Há uma versão maior que a que está tocando. Toque em \"Tocar na maior\"."
                else "Há uma versão maior, mas o app está em qualidade econômica. Para usar a maior, escolha Automática ou Máxima."
            Veredito.LIMITE_SITE -> if (r.falhaPassageira) "O original é maior, mas a internet falhou ao pedir uma das qualidades. Confira de novo daqui a pouco."
                else "O original é maior, mas para assistir em partes o TeraBox não entregou versão maior." +
                    (if (r.conta?.premium == false) " Para ele, sua conta está como grátis fora do aplicativo." else "") +
                    " Toque em \"Tocar em ${r.original}p\" para usar o original."
            Veredito.SEM_ORIGINAL -> if (r.falhaPassageira) "A internet falhou ao pedir uma das qualidades. Confira de novo daqui a pouco."
                else "Sem ler o original (${r.semOriginal}), não dá para dizer se ele é maior."
            Veredito.INCERTO -> if (r.nenhuma) "O TeraBox não entregou nenhuma qualidade agora. Confira de novo daqui a pouco." else "Espere a aula começar a tocar e confira de novo."
        })
        return titulo to sb.toString()
    }
}
