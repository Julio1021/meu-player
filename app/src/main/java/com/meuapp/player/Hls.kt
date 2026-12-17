package com.meuapp.player

import android.webkit.CookieManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Erro com mensagem já pronta para o usuário. */
class Aviso(msg: String) : IOException(msg)

/**
 * Acesso às listas HLS do site, usando os mesmos cookies e cabeçalhos da página.
 * [p] é o "pedido" montado pela MainActivity.
 */
class HlsCliente(val p: JSONObject, private val anota: (String) -> Unit) {

    class Pl(val pedido: String, val url: String, val txt: String) {
        val master get() = txt.contains("#EXT-X-STREAM-INF")
    }

    class Variante(
        val url: String, val banda: Long, val largura: Int, val altura: Int,
        val audio: String?, val duracao: Double
    ) {
        /** Tamanho medido nos pedaços (0 = não medido). */
        var tamanhoReal: Long = 0
        fun rotulo(): String = when {
            altura > 0 -> "${altura}p"
            banda > 0 -> "${banda / 1000} kbps"
            else -> "Qualidade única"
        }

        fun tamanhoEstimado(): Long = when {
            tamanhoReal > 0 -> tamanhoReal
            banda > 0 && duracao > 0 -> (banda * duracao / 8).toLong()
            else -> 0
        }

        /** Dados por segundo (bits/s): quanto maior, melhor a imagem na mesma resolução. */
        fun taxa(): Long = if (tamanhoReal > 0 && duracao > 0) (tamanhoReal * 8 / duracao).toLong() else banda
    }

    /** Endereço pedido da lista de qualidades da aula que está tocando (preenchido por [analisar]). */
    var masterPedido: String? = null
    var tocandoPedido: String? = null

    val ua: String = p.optString("ua")
    val referer: String = p.optString("referer")

    fun lista(chave: String): List<String> {
        val a = p.optJSONArray(chave) ?: JSONArray()
        return (0 until a.length()).map { a.getString(it) }
    }

    // ------------------------------------------------------------ rede

    private val ignorar = setOf("range", "host", "connection", "accept-encoding", "content-length", "cookie", "if-range")

    fun abrir(url: String): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 20_000
        c.readTimeout = 30_000
        c.instanceFollowRedirects = true
        if (ua.isNotEmpty()) c.setRequestProperty("User-Agent", ua)
        if (referer.isNotEmpty()) {
            c.setRequestProperty("Referer", referer)
            runCatching { URL(referer).let { c.setRequestProperty("Origin", "${it.protocol}://${it.host}") } }
        }
        p.optJSONObject("cabecalhos")?.optJSONObject(URL(url).host)?.let { h ->
            h.keys().forEach { k -> if (k.lowercase() !in ignorar) c.setRequestProperty(k, h.optString(k)) }
        }
        CookieManager.getInstance().getCookie(url)?.let { c.setRequestProperty("Cookie", it) }
        return c
    }

    private fun erroHttp(url: String, code: Int): IOException {
        anota("GET ${curto(url)} → HTTP $code")
        return if (code == 401 || code == 403) Aviso("O servidor recusou o acesso ao vídeo (HTTP $code).")
        else IOException("servidor respondeu $code")
    }

    fun get(url: String, anotar: Boolean = true): ByteArray {
        val c = abrir(url)
        try {
            val code = c.responseCode
            if (code !in 200..299) throw erroHttp(url, code)
            val b = c.inputStream.use { it.readBytes() }
            if (anotar) anota("GET ${curto(url)} → $code (${b.size / 1024} KB)")
            return b
        } finally {
            c.disconnect()
        }
    }

    /** Lê uma playlist guardando o endereço FINAL (depois de redirecionamentos). */
    fun lerPlaylist(url: String): Pl {
        val c = abrir(url)
        try {
            val code = c.responseCode
            if (code !in 200..299) throw erroHttp(url, code)
            val txt = c.inputStream.use { String(it.readBytes()) }
            val final = c.url.toString()
            anota("GET ${curto(url)} → $code" + if (final != url) " ⇒ ${curto(final)}" else "")
            if (!txt.contains("#EXTM3U")) throw IOException("não é playlist")
            return Pl(url, final, txt)
        } finally {
            c.disconnect()
        }
    }

    // ------------------------------------------------------------ análise

    fun curto(u: String) = if (u.length > 140) u.take(140) + "…" else u

    fun resolver(base: String, rel: String) = URL(URL(base), rel).toString()

    fun atributos(linha: String): Map<String, String> {
        val m = HashMap<String, String>()
        Regex("([A-Z0-9-]+)=(\"[^\"]*\"|[^,]*)").findAll(linha.substringAfter(':')).forEach {
            m[it.groupValues[1]] = it.groupValues[2].trim('"')
        }
        return m
    }

    private fun caminho(u: String): String? = runCatching { URL(u).let { it.host + it.path } }.getOrNull()
    private fun pasta(u: String): String? = caminho(u)?.substringBeforeLast('/')

    private fun segmentos(pl: Pl): List<String> = pl.txt.lines().map { it.trim() }
        .filter { it.isNotEmpty() && !it.startsWith("#") }
        .mapNotNull { runCatching { resolver(pl.url, it) }.getOrNull() }

    private fun duracao(pl: Pl): Double = pl.txt.lines().map { it.trim() }
        .filter { it.startsWith("#EXTINF:") }
        .sumOf { it.substringAfter(':').substringBefore(',').trim().toDoubleOrNull() ?: 0.0 }

    /** (endereço da variante, atributos) de uma master. */
    private fun variantesBrutas(m: Pl): List<Pair<String, Map<String, String>>> {
        val linhas = m.txt.lines().map { it.trim() }
        val r = mutableListOf<Pair<String, Map<String, String>>>()
        linhas.forEachIndexed { i, l ->
            if (l.startsWith("#EXT-X-STREAM-INF")) {
                linhas.drop(i + 1).firstOrNull { it.isNotEmpty() && !it.startsWith("#") }
                    ?.let { r += resolver(m.url, it) to atributos(l) }
            }
        }
        return r
    }

    private fun audiosDe(m: Pl): Map<String, String> {
        val audios = HashMap<String, String>()
        m.txt.lines().map { it.trim() }.filter { it.startsWith("#EXT-X-MEDIA:") }.forEach {
            val a = atributos(it)
            val uri = a["URI"]
            if (a["TYPE"] == "AUDIO" && uri != null) {
                val g = a["GROUP-ID"] ?: ""
                if (!audios.containsKey(g) || a["DEFAULT"] == "YES") audios[g] = resolver(m.url, uri)
            }
        }
        return audios
    }

    /**
     * Descobre a aula que está tocando (a página carrega listas de várias aulas)
     * comparando os segmentos de cada lista com os pedaços de vídeo que a
     * WebView baixou por último, e devolve as qualidades dela, da melhor para a pior.
     */
    fun analisar(): List<Variante> {
        val src = p.optString("src")
        val candidatas = (if (src.substringBefore('#').substringBefore('?').lowercase().endsWith(".m3u8") || p.optBoolean("src_hls")) listOf(src.removeSuffix(CursoApi.MARCA_HLS)) else emptyList()) +
            lista("m3u8")
        val ordem = HashMap<String, Int>()
        lista("recentes").forEachIndexed { i, c -> ordem.putIfAbsent(c, i) }

        val lidas = LinkedHashMap<String, Pl>()
        var ultimoAviso: Aviso? = null
        fun ler(u: String) {
            if (lidas.containsKey(u)) return
            try { lidas[u] = lerPlaylist(u) } catch (e: Aviso) { ultimoAviso = e } catch (_: IOException) {}
        }
        candidatas.distinct().take(15).forEach { ler(it) }
        lidas.values.filter { it.master }.toList().forEach { m ->
            variantesBrutas(m).take(8).forEach { ler(it.first) }
            audiosDe(m).values.take(4).forEach { ler(it) }
        }
        if (lidas.isEmpty()) throw (ultimoAviso ?: Aviso("Não consegui ler a lista do vídeo (playlist)."))

        val masters = lidas.values.filter { it.master }.distinctBy { it.url }
        val medias = lidas.values.filter { !it.master }.distinctBy { it.url }

        fun recencia(pl: Pl) = segmentos(pl).mapNotNull { caminho(it)?.let { c -> ordem[c] } }.minOrNull() ?: Int.MAX_VALUE
        fun pertence(m: Pl, media: Pl): Boolean {
            val alvos = variantesBrutas(m).map { it.first } + audiosDe(m).values
            return alvos.any { v -> v == media.pedido || lidas[v]?.url == media.url || caminho(v) == caminho(media.url) }
        }

        val tocando = medias.filter { recencia(it) != Int.MAX_VALUE }.minByOrNull { recencia(it) }
        tocandoPedido = tocando?.pedido
        val master = if (tocando != null) {
            anota("Vídeo tocando: ${curto(tocando.url)}")
            masters.firstOrNull { pertence(it, tocando) }
                ?: masters.firstOrNull { pasta(it.url) != null && pasta(it.url) == pasta(tocando.url) }
        } else {
            anota("Aviso: não deu para confirmar qual vídeo está tocando; usando a lista mais recente")
            masters.firstOrNull()
        }

        masterPedido = master?.pedido
        if (master == null) {
            val unica = tocando ?: medias.first()
            anota("Sem lista de qualidades; usando ${curto(unica.url)}")
            // Áudio separado tocando junto (outra lista recente da mesma pasta).
            val audio = medias.filter { it.url != unica.url && recencia(it) != Int.MAX_VALUE && pasta(it.url) == pasta(unica.url) }
                .minByOrNull { recencia(it) }?.url
            return listOf(Variante(unica.url, 0, 0, 0, audio, duracao(unica)))
        }

        val audios = audiosDe(master)
        val lidasDoMaster = variantesBrutas(master).mapNotNull { lidas[it.first] }
        val dur = lidasDoMaster.maxOfOrNull { duracao(it) } ?: 0.0
        val vs = variantesBrutas(master).map { (u, a) ->
            val res = a["RESOLUTION"]?.split('x')
            Variante(
                url = u,
                banda = (a["AVERAGE-BANDWIDTH"] ?: a["BANDWIDTH"])?.toLongOrNull() ?: 0L,
                largura = res?.getOrNull(0)?.toIntOrNull() ?: 0,
                altura = res?.getOrNull(1)?.toIntOrNull() ?: 0,
                audio = a["AUDIO"]?.let { audios[it] },
                duracao = dur
            )
        }.distinctBy { it.url }.sortedWith(compareByDescending<Variante> { it.altura }.thenByDescending { it.banda })
        if (vs.isEmpty()) throw Aviso("A lista do vídeo não tem nenhuma qualidade.")
        medirTamanhos(vs, lidas)
        anota("Qualidades: " + vs.joinToString { it.rotulo() + if (it.audio != null) " (+áudio)" else "" })
        return vs
    }

    /** Mede o tamanho real de cada qualidade pelo tamanho de 3 pedaços (início, meio e fim). */
    private fun medirTamanhos(vs: List<Variante>, lidas: Map<String, Pl>) {
        val pool = Executors.newFixedThreadPool(6)
        try {
            val tarefas = vs.mapNotNull { v ->
                val pl = lidas[v.url] ?: runCatching { lerPlaylist(v.url) }.getOrNull() ?: return@mapNotNull null
                Callable {
                    val linhas = pl.txt.lines().map { it.trim() }
                    val segs = mutableListOf<Pair<String, Double>>()
                    var dur = 0.0
                    linhas.forEach { l ->
                        if (l.startsWith("#EXTINF:")) dur = l.substringAfter(':').substringBefore(',').toDoubleOrNull() ?: 0.0
                        else if (l.isNotEmpty() && !l.startsWith("#")) { segs += resolver(pl.url, l) to dur; dur = 0.0 }
                    }
                    if (segs.isEmpty()) return@Callable
                    val total = segs.sumOf { it.second }
                    val amostra = listOf(0, segs.size / 2, segs.size - 1).distinct().map { segs[it] }
                    var bytes = 0L
                    var segundos = 0.0
                    amostra.forEach { (u, d) ->
                        val t = tamanhoDe(u)
                        if (t > 0 && d > 0) { bytes += t; segundos += d }
                    }
                    if (segundos > 0) v.tamanhoReal = (bytes / segundos * total).toLong()
                }
            }
            pool.invokeAll(tarefas, 25, TimeUnit.SECONDS)
        } catch (_: Exception) {
        } finally {
            pool.shutdownNow()
        }
    }

    /** Tamanho de um arquivo sem baixá-lo (pede só 1 byte). */
    private fun tamanhoDe(url: String): Long = runCatching {
        val c = abrir(url)
        c.setRequestProperty("Range", "bytes=0-0")
        try {
            c.getHeaderField("Content-Range")?.substringAfter('/')?.toLongOrNull()
                ?: c.contentLengthLong.takeIf { c.responseCode == 200 } ?: -1L
        } finally { c.disconnect() }
    }.getOrDefault(-1L)

    // ------------------------------------------------------------ arquivo completo

    /** Resultado do teste de um endereço candidato a arquivo completo. */
    class Teste(val url: String, val altura: Int, val codigo: Int, val tipo: String, val tamanho: Long, val mp4: Boolean) {
        val encontrado get() = codigo in 200..299 && (mp4 || tipo.startsWith("video/")) && tamanho > 1_000_000
    }

    /** Testa um endereço lendo só os primeiros bytes. */
    fun testar(url: String, altura: Int): Teste {
        return try {
            val c = abrir(url)
            c.readTimeout = 15_000
            c.setRequestProperty("Range", "bytes=0-15")
            try {
                val code = c.responseCode
                val tipo = c.contentType ?: ""
                val total = c.getHeaderField("Content-Range")?.substringAfter('/')?.toLongOrNull() ?: c.contentLengthLong
                var mp4 = false
                if (code in 200..299) {
                    val b = ByteArray(16)
                    var n = 0
                    c.inputStream.use { s -> while (n < 16) { val r = s.read(b, n, 16 - n); if (r < 0) break; n += r } }
                    mp4 = n >= 8 && String(b, 4, 4, Charsets.ISO_8859_1) == "ftyp"
                }
                Teste(url, altura, code, tipo, total, mp4)
            } finally {
                c.disconnect()
            }
        } catch (e: Exception) {
            Teste(url, altura, -1, e.javaClass.simpleName, -1, false)
        }
    }

    /** Endereços onde um .mp4 completo da aula poderia estar (na pasta dela, pelos dois caminhos do site). */
    fun candidatos(variantes: List<Variante>): List<Pair<String, Int>> {
        val pastas = LinkedHashSet<String>()
        variantes.forEach { v -> pastas += v.url.substringBefore('?').substringBeforeLast('/') + "/" }
        val sign = lista("m3u8").firstOrNull { it.contains("/sign/") }?.let { it.substringBefore("/sign/") + "/sign/" }
        if (sign != null) pastas.toList().forEach { pa ->
            runCatching { URL(pa).path.removePrefix("/") }.getOrNull()?.let { if (!pa.startsWith(sign)) pastas += sign + it }
        }
        val alturas = variantes.map { it.altura }.filter { it > 0 }.distinct()
        val r = mutableListOf<Pair<String, Int>>()
        for (pa in pastas) {
            val hash = pa.trimEnd('/').substringAfterLast('/')
            for (q in alturas) {
                listOf("${q}p.mp4", "video_${q}p.mp4", "${q}.mp4", "playlist_${q}p.mp4", "mp4_${q}p.mp4", "video-${q}p.mp4", "${hash}_${q}p.mp4")
                    .forEach { r += pa + it to q }
            }
            listOf("video.mp4", "original.mp4", "source.mp4", "download.mp4", "file.mp4", "master.mp4",
                "index.mp4", "playlist.mp4", "$hash.mp4", "video_original.mp4")
                .forEach { r += pa + it to 0 }
        }
        return r.distinctBy { it.first }
    }

    /** Testa todos os candidatos em paralelo (alguns segundos). */
    fun procurarInteiros(variantes: List<Variante>): List<Teste> {
        val cand = candidatos(variantes)
        if (cand.isEmpty()) return emptyList()
        val pool = Executors.newFixedThreadPool(8)
        return try {
            pool.invokeAll(cand.map { (u, q) -> Callable { testar(u, q) } }, 40, TimeUnit.SECONDS)
                .mapNotNull { f -> runCatching { f.get() }.getOrNull() }
        } finally {
            pool.shutdownNow()
        }
    }

    // ------------------------------------------------------------ MP4 citado nos dados da aula

    class Mp4(val url: String, val rotulo: String, val altura: Int)

    /** Trecho dos dados da aula que cita o vídeo tocando (para o relatório). */
    var trechoJson: String? = null

    /**
     * Procura, nas respostas do site (JSON dos dados da aula), os .mp4 que pertencem
     * ao vídeo que está tocando: o trecho do JSON que cita a lista HLS desse vídeo
     * é o mesmo que cita o .mp4 dele. [textos]: respostas guardadas pela página.
     * Retorna (mp4 do vídeo tocando, se identificado; todos os mp4 citados).
     */
    fun mp4sDaAula(textos: List<String>, variantes: List<Variante>): Pair<List<Mp4>, List<Mp4>> {
        // identificadores do vídeo tocando: token da lista assinada e pasta (hash) dos pedaços
        val chaves = LinkedHashSet<String>()
        listOfNotNull(masterPedido, tocandoPedido).forEach { u ->
            u.substringBefore('?').substringAfterLast('/').takeIf { it.length >= 12 && !it.endsWith(".m3u8") }?.let { chaves += it }
            u.substringBefore('?').substringBeforeLast('/').substringAfterLast('/').takeIf { it.length >= 24 }?.let { chaves += it }
        }
        variantes.forEach { v ->
            v.url.substringBefore('?').substringBeforeLast('/').substringAfterLast('/').takeIf { it.length >= 24 }?.let { chaves += it }
        }

        class Folha(val valor: String, val caminho: List<Int>, val nomes: List<String>)
        val folhas = mutableListOf<Folha>()
        val nos = HashMap<Int, Any>()
        var proximo = 0
        fun andar(no: Any?, caminho: List<Int>, nomes: List<String>) {
            val id = proximo++
            if (no is JSONObject || no is JSONArray) nos[id] = no
            val cam = caminho + id
            when (no) {
                is JSONObject -> no.keys().forEach { k -> andar(no.opt(k), cam, nomes + k) }
                is JSONArray -> for (i in 0 until no.length()) andar(no.opt(i), cam, nomes)
                is String -> folhas += Folha(no.replace("\\/", "/"), cam, nomes)
                else -> {}
            }
        }
        textos.forEach { t ->
            runCatching { org.json.JSONTokener(t).nextValue() }.getOrNull()?.let { andar(it, emptyList(), emptyList()) }
        }

        fun ehMp4(f: Folha) = f.valor.startsWith("http") && f.valor.substringBefore('?').lowercase().endsWith(".mp4")
        fun rotular(f: Folha): Mp4 {
            val alt = Regex("(\\d{3,4})p", RegexOption.IGNORE_CASE).find(f.nomes.joinToString(" ") + " " + f.valor)
                ?.groupValues?.get(1)?.toIntOrNull() ?: 0
            val nome = f.nomes.takeLast(2).joinToString(".")
            return Mp4(f.valor, if (alt > 0) "${alt}p" else nome.ifEmpty { "MP4" }, alt)
        }
        val todos = folhas.filter(::ehMp4).distinctBy { it.valor }.map(::rotular)

        // trecho do JSON que cita o vídeo tocando → sobe até achar .mp4 no mesmo trecho
        val marca = folhas.firstOrNull { f -> chaves.any { c -> f.valor.contains(c) } }
        if (marca != null) {
            anota("Dados da aula: vídeo tocando citado em \"${marca.nomes.joinToString(".")}\"")
            // guarda o trecho (alguns níveis acima) para análise
            val objs = marca.caminho.dropLast(1).mapNotNull { nos[it] }
            val alvo = objs.getOrNull(objs.size - 3) ?: objs.firstOrNull()
            trechoJson = runCatching {
                when (alvo) { is JSONObject -> alvo.toString(2); is JSONArray -> alvo.toString(2); else -> null }
            }.getOrNull()?.replace("\\/", "/")
            for (anc in marca.caminho.asReversed()) {
                val doTrecho = folhas.filter { ehMp4(it) && anc in it.caminho }.distinctBy { it.valor }
                if (doTrecho.isNotEmpty()) {
                    // trecho grande demais (a aula toda) não identifica o vídeo
                    if (doTrecho.size > 6) break
                    return doTrecho.map(::rotular) to todos
                }
            }
        } else anota("Dados da aula: não achei a citação do vídeo tocando (chaves: ${chaves.joinToString()})")
        return emptyList<Mp4>() to todos
    }

    /** Resultado: .mp4 completos acessíveis e se são com certeza do vídeo tocando. */
    class Mp4Testado(val mp4: Mp4, val teste: Teste, val doVideoTocando: Boolean) {
        var largura = 0
        var altura = 0
        var duracao = 0.0
        fun taxa(): Long = if (duracao > 0 && teste.tamanho > 0) (teste.tamanho * 8 / duracao).toLong() else 0
    }

    private fun lerFaixa(url: String, ini: Long, fim: Long): ByteArray? = runCatching {
        val c = abrir(url)
        c.setRequestProperty("Range", "bytes=$ini-$fim")
        c.readTimeout = 20_000
        try {
            if (c.responseCode != 206) return@runCatching null
            c.inputStream.use { it.readBytes() }
        } finally { c.disconnect() }
    }.getOrNull()

    private fun u32(b: ByteArray, i: Int) = ((b[i].toLong() and 0xff) shl 24) or ((b[i + 1].toLong() and 0xff) shl 16) or
        ((b[i + 2].toLong() and 0xff) shl 8) or (b[i + 3].toLong() and 0xff)

    private fun achar(b: ByteArray, tipo: String, de: Int = 0): Int {
        val t = tipo.toByteArray(Charsets.ISO_8859_1)
        var i = de
        while (i <= b.size - 4) {
            if (b[i] == t[0] && b[i + 1] == t[1] && b[i + 2] == t[2] && b[i + 3] == t[3]) return i
            i++
        }
        return -1
    }

    /** Lê resolução e duração reais do .mp4 (cabeçalho no início ou no fim do arquivo). */
    fun lerCabecalho(m: Mp4Testado) {
        val total = m.teste.tamanho
        val pedacos = listOfNotNull(
            lerFaixa(m.mp4.url, 0, 512 * 1024 - 1),
            if (total > 4 * 1024 * 1024) lerFaixa(m.mp4.url, total - 3 * 1024 * 1024, total - 1) else null
        )
        for (b in pedacos) {
            val mv = achar(b, "mvhd")
            if (mv >= 0 && mv + 32 < b.size) {
                val p = mv + 4
                val v1 = b[p].toInt() == 1
                val escala = if (v1) u32(b, p + 20) else u32(b, p + 12)
                val dur = if (v1) (u32(b, p + 24) shl 32) or u32(b, p + 28) else u32(b, p + 16)
                if (escala > 0) m.duracao = dur.toDouble() / escala
            }
            var i = achar(b, "tkhd")
            while (i >= 0) {
                val p = i + 4
                val v1 = b[p].toInt() == 1
                val off = if (v1) p + 88 else p + 76
                if (off + 8 <= b.size) {
                    val w = (u32(b, off) ushr 16).toInt()
                    val h = (u32(b, off + 4) ushr 16).toInt()
                    if (w > 0 && h > 0 && h > m.altura) { m.largura = w; m.altura = h }
                }
                i = achar(b, "tkhd", i + 4)
            }
            if (m.altura > 0) break
        }
        anota("MP4: ${m.largura}×${m.altura} · ${m.duracao.toInt()} s · ${m.taxa() / 1000} kbps")
    }

    fun mp4sAcessiveis(textos: List<String>, variantes: List<Variante>): List<Mp4Testado> {
        val (doVideo, todos) = mp4sDaAula(textos, variantes)
        val alvo = if (doVideo.isNotEmpty()) doVideo else todos.take(8)
        if (alvo.isEmpty()) return emptyList()
        val pool = Executors.newFixedThreadPool(4)
        return try {
            pool.invokeAll(alvo.map { m -> Callable { Mp4Testado(m, testar(m.url, m.altura), doVideo.isNotEmpty()) } }, 30, TimeUnit.SECONDS)
                .mapNotNull { f -> runCatching { f.get() }.getOrNull() }
                .onEach { anota("MP4 citado: ${if (it.teste.encontrado) "✅" else "✗"} HTTP ${it.teste.codigo} ${tamanhoTexto(it.teste.tamanho)} · ${curto(it.mp4.url)}") }
                .filter { it.teste.encontrado }
                .onEach { runCatching { lerCabecalho(it) } }
                .sortedByDescending { it.teste.tamanho }
        } finally {
            pool.shutdownNow()
        }
    }

    /** Testa TODOS os .mp4 citados (resolução, tamanho, kbps) — usado no relatório. */
    fun testarTodosMp4(textos: List<String>, variantes: List<Variante>): List<Mp4Testado> {
        val (doVideo, todos) = mp4sDaAula(textos, variantes)
        if (todos.isEmpty()) return emptyList()
        val doVideoUrls = doVideo.map { it.url }.toSet()
        val pool = Executors.newFixedThreadPool(4)
        return try {
            pool.invokeAll(todos.take(12).map { m ->
                Callable {
                    val r = Mp4Testado(m, testar(m.url, m.altura), m.url in doVideoUrls)
                    if (r.teste.encontrado) runCatching { lerCabecalho(r) }
                    r
                }
            }, 60, TimeUnit.SECONDS).mapNotNull { f -> runCatching { f.get() }.getOrNull() }
        } finally {
            pool.shutdownNow()
        }
    }

    /** Resolução real de um .mp4 (lê só o cabeçalho). Null se não deu para ler. */
    fun resolucao(url: String): Pair<Int, Int>? {
        val t = testar(url, 0)
        if (!t.encontrado) return null
        val m = Mp4Testado(Mp4(url, "", 0), t, false)
        runCatching { lerCabecalho(m) }
        return if (m.altura > 0) m.largura to m.altura else null
    }

    companion object {
        fun tamanhoTexto(b: Long): String = when {
            b <= 0 -> ""
            b >= 1L shl 30 -> String.format(Locale("pt", "BR"), "%.1f GB", b / 1073741824.0)
            else -> "${b / 1048576} MB"
        }
    }
}
