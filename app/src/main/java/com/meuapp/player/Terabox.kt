package com.meuapp.player

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebSettings
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Pastas do TeraBox como playlists. Só leitura: nada é criado, movido ou apagado na conta.
 *
 *  - a pasta escolhida na aba Site é o curso; as pastas de dentro viram capítulos e seções
 *    (veja [capitulos]); a ordem é a natural dos nomes ("Aula 2" antes de "Aula 10");
 *  - acesso: os mesmos pedidos da página, com o login da aba Site. Se o TeraBox não aceitar o pedido
 *    feito pelo app, ele é repetido por um navegador invisível ([TeraWeb]), como a página faria;
 *  - vídeo: sempre "em partes" (HLS). O arquivo original nunca é aberto. O app guarda um endereço
 *    fixo por vídeo e pede a lista de partes na hora de tocar, porque os links vencem;
 *  - qualidade: 1080p, 720p e 480p são pedidas ao mesmo tempo e toca a maior que o TeraBox entregar.
 */
object Terabox {
    private const val MP = "https://www.terabox.com/mp/"
    private const val PADRAO = "https://www.terabox.com"
    private const val POR_PAGINA = 100
    private const val MAX_PASTAS = 3000
    private const val MAX_NIVEL = 15

    fun eh(slug: String) = slug.startsWith("tb-")
    fun ehPseudo(u: String?) = u != null && u.startsWith(MP)
    fun slugDe(pasta: String) = "tb-" + resumo(pasta)
    fun ehHostVideo(host: String) = TeraboxInvestigacao.eh("https://$host/")

    /** A pasta não existe mais no TeraBox (apagada, movida ou renomeada). */
    class PastaSumiu(msg: String) : IOException(msg)
    class Cancelado : IOException("Cancelado")

    /**
     * O TeraBox ainda está preparando o vídeo para assistir em partes (acontece na 1ª vez, e demora mais
     * em aulas grandes). [prontos] de [total] segundos já saíram (0 = não informou). [detalhe] = o que ele respondeu.
     */
    class Preparando(val id: String, val prontos: Int, val total: Int, val detalhe: String) :
        java.io.FileNotFoundException("O TeraBox ainda está preparando este vídeo" + (if (prontos > 0 && total > 0) " (${prontos / 60} de ${total / 60} min prontos)" else "") + ".")

    @Volatile private var app: Context? = null
    fun iniciar(ctx: Context) { app = ctx.applicationContext }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("terabox", Context.MODE_PRIVATE)
    private fun resumo(t: String) = java.security.MessageDigest.getInstance("SHA-1").digest(t.toByteArray())
        .take(8).joinToString("") { "%02x".format(it) }
    private fun enc(t: String) = URLEncoder.encode(t, "UTF-8").replace("+", "%20")
    private fun dec(t: String) = runCatching { URLDecoder.decode(t, "UTF-8") }.getOrDefault(t)

    // ---------------------------------------------------------------- acesso (login da aba Site)

    fun origem(ctx: Context) = prefs(ctx).getString("origem", null) ?: PADRAO
    fun ua(ctx: Context) = prefs(ctx).getString("ua", null)
        ?: runCatching { WebSettings.getDefaultUserAgent(ctx) }.getOrDefault("Mozilla/5.0")

    /** Página do TeraBox aberta na aba Site: guarda o endereço do site e o navegador usado. */
    fun lembrarSite(ctx: Context, url: String, ua: String?) {
        val o = runCatching { URL(url).let { "https://${it.host}" } }.getOrNull() ?: return
        val p = prefs(ctx)
        if (p.getString("origem", null) != o || p.getString("ua", null) != ua) p.edit().putString("origem", o).putString("ua", ua).apply()
    }

    /** A página listou uma pasta: o formato do pedido (com o código dela) serve para o app listar as outras. */
    fun lembrarPedido(ctx: Context, url: String) {
        val p = prefs(ctx)
        val rota = url.substringBefore('?')
        // situação da conta (grátis ou Premium), do jeito que a página pergunta
        if (rota.endsWith("/membership/proxy/user")) {
            if ("method=query" in url || !p.contains("conta")) { if (p.getString("conta", null) != url) p.edit().putString("conta", url).apply() }
            return
        }
        // o site tocando um vídeo: o formato do pedido dele serve para pedir as qualidades maiores
        if (rota.endsWith("/api/streaming")) {
            val novo = extrasDoVideo(url)
            if (novo.isNotEmpty() && p.getString("video", null) != novo) p.edit().putString("video", novo).putString("video_origem", "https://" + url.substringAfter("://").substringBefore('/')).apply()
            return
        }
        if (!rota.endsWith("/api/list")) return
        if (p.getString("lista", null) != url) p.edit().putString("lista", url).apply()
    }

    /** Parâmetros do pedido de vídeo da página, sem os que são do vídeo ou da qualidade. Testada. */
    internal fun extrasDoVideo(url: String): String = url.substringAfter('?', "").split('&')
        .filter { it.isNotBlank() && it.substringBefore('=') !in setOf("path", "type", "fid", "fs_id", "isplayer") }.joinToString("&")

    /** Endereço para listar [pasta], no formato que a página usa ([modelo]; null = o básico). Testada. */
    internal fun pedidoLista(modelo: String?, origem: String, pasta: String, pagina: Int): String {
        val base = modelo?.takeIf { it.startsWith("$origem/") } ?: "$origem/api/list?app_id=250528&web=1&channel=dubox&clienttype=0"
        val meus = setOf("dir", "num", "page", "order", "desc", "showempty")
        val resto = base.substringAfter('?', "").split('&').filter { it.isNotBlank() && it.substringBefore('=') !in meus }
        return base.substringBefore('?') + "?" + (resto + listOf("order=name", "desc=0", "dir=${enc(pasta)}",
            "num=$POR_PAGINA", "page=$pagina", "showempty=0")).joinToString("&")
    }

    private fun cookies(url: String) = runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull()?.takeIf { it.isNotBlank() }

    /** Cabeçalhos para as partes do vídeo (iguais aos do navegador na página). */
    fun cabecalhosVideo(ctx: Context, url: String): Map<String, String> = LinkedHashMap<String, String>().apply {
        put("User-Agent", ua(ctx)); put("Referer", "${origem(ctx)}/"); put("Origin", origem(ctx))
        cookies(url)?.let { put("Cookie", it) }
    }

    private class Resposta(val codigo: Int, val texto: String)

    private fun direto(ctx: Context, url: String): Resposta {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000; c.readTimeout = 30_000
            c.setRequestProperty("User-Agent", ua(ctx))
            c.setRequestProperty("Accept", "application/json, text/plain, */*")
            c.setRequestProperty("Accept-Language", "pt-BR,pt;q=0.9,en;q=0.8")
            c.setRequestProperty("Referer", "${origem(ctx)}/main")
            cookies(url)?.let { c.setRequestProperty("Cookie", it) }
            val cod = c.responseCode
            val txt = (if (cod in 200..299) c.inputStream else c.errorStream)?.use { String(it.readBytes()) }.orEmpty()
            // resposta lida até o fim: a conexão fica aberta e o próximo pedido sai bem mais rápido
            return Resposta(cod, txt)
        } catch (e: IOException) { c.disconnect(); throw e }
    }

    /** O pedido direto foi recusado e o do navegador invisível deu certo: os próximos já vão por ele. */
    @Volatile private var peloNavegador = false

    /** [serve] diz se a resposta é a esperada. Direto primeiro; recusado, pelo navegador invisível. */
    private fun pedir(ctx: Context, url: String, serve: (Resposta) -> Boolean): Resposta {
        val d = if (peloNavegador) null else direto(ctx, url)
        if (d != null && serve(d)) return d
        val w = runCatching { TeraWeb.pegar(ctx, origem(ctx), url, ua(ctx)).let { Resposta(it.first, it.second) } }
            .onFailure { Registro.info(ctx, "TeraBox", "navegador invisível: ${it.message}") }.getOrNull()
        if (w != null && serve(w)) {
            if (!peloNavegador) Registro.info(ctx, "TeraBox", "o pedido direto não foi aceito (${motivo(d)}); usando o navegador invisível")
            peloNavegador = true
            return w
        }
        if (w == null && d == null) return direto(ctx, url)
        return d ?: w!!
    }

    private fun json(t: String) = if (t.trimStart().startsWith("{")) runCatching { JSONObject(t) }.getOrNull() else null
    private fun errno(r: Resposta?) = r?.let { json(it.texto) }?.takeIf { it.has("errno") }?.optInt("errno")
    private fun motivo(r: Resposta?) = r?.let { errno(it)?.let { e -> "código $e" } ?: "HTTP ${it.codigo}" } ?: "sem resposta"

    /** Erro do TeraBox em palavras; -6 = sem login, -9 = pasta/arquivo inexistente. */
    private fun erro(r: Resposta, oque: String): IOException {
        val e = errno(r)
        return when {
            e == -6 || r.codigo == 401 -> SemLogin("O TeraBox pediu login. Entre nele pela aba Site e tente de novo.")
            e == -9 || e == 31066 -> PastaSumiu("$oque não está mais no mesmo lugar no TeraBox. Se mudou de nome ou de pasta, atualize a playlist.")
            else -> IOException("O TeraBox não respondeu como esperado (${motivo(r)}). Abra o TeraBox na aba Site, espere carregar e tente de novo.")
        }
    }

    // ---------------------------------------------------------------- pastas

    class Video(val id: Long, val nome: String, val caminho: String, val dur: Int, val bytes: Long)
    /** O que há direto numa pasta. */
    class Conteudo(val videos: List<Video>, val pastas: List<String>)

    private val EXT_VIDEO = setOf("mp4", "m4v", "mkv", "webm", "mov", "avi", "ts", "3gp", "mpg", "mpeg", "wmv", "flv")

    /** Lê a resposta da listagem. O TeraBox informa a duração em milésimos de segundo. Testada. */
    internal fun conteudo(lista: JSONArray): Conteudo {
        val vs = ArrayList<Video>(); val ps = ArrayList<String>()
        for (i in 0 until lista.length()) {
            val o = lista.optJSONObject(i) ?: continue
            val caminho = o.optString("path").takeIf { it.startsWith("/") } ?: continue
            if (o.optInt("isdir") == 1) { ps += caminho; continue }
            val nome = o.optString("server_filename").ifBlank { caminho.substringAfterLast('/') }
            if (o.optInt("category") != 1 && nome.substringAfterLast('.', "").lowercase() !in EXT_VIDEO) continue
            val id = o.optLong("fs_id").takeIf { it > 0 } ?: continue
            vs += Video(id, nome, caminho, ((o.optDouble("duration", 0.0).takeIf { !it.isNaN() } ?: 0.0) / 1000).toInt(), o.optLong("size"))
        }
        return Conteudo(vs, ps)
    }

    fun listar(ctx: Context, pasta: String): Conteudo {
        val vs = LinkedHashMap<Long, Video>(); val ps = LinkedHashSet<String>()
        for (pagina in 1..200) {
            val r = pedir(ctx, pedidoLista(prefs(ctx).getString("lista", null), origem(ctx), pasta, pagina)) { x ->
                // pasta inexistente é resposta válida (não adianta repetir pelo navegador)
                json(x.texto)?.let { it.optInt("errno", -1).let { e -> e == 0 && it.has("list") || e == -9 } } == true
            }
            val o = json(r.texto)
            val lista = o?.optJSONArray("list")
            if (o == null || o.optInt("errno", -1) != 0 || lista == null) throw erro(r, "A pasta \"${nomeDe(pasta)}\"")
            val c = conteudo(lista)
            val antes = vs.size + ps.size
            c.videos.forEach { vs[it.id] = it }; ps += c.pastas
            // última página, ou página repetida (nada novo numa página que trouxe vídeos/pastas)
            if (lista.length() < POR_PAGINA || (c.videos.size + c.pastas.size > 0 && vs.size + ps.size == antes)) break
        }
        return Conteudo(vs.values.toList(), ps.toList())
    }

    class Leitura(val pastas: Map<String, List<Video>>, val falhas: List<String>)

    /**
     * Lê [raiz] e tudo dentro, nível por nível (3 pastas por vez). Pasta que não responder depois de
     * 3 tentativas entra em [Leitura.falhas] e o resto segue; sem login ou sem internet, para tudo.
     */
    private fun ler(ctx: Context, raiz: String, cancelado: () -> Boolean, aviso: (Int, Int) -> Unit): Leitura {
        val achados = ConcurrentHashMap<String, List<Video>>()
        val falhas = java.util.Collections.synchronizedList(ArrayList<String>())
        val lidas = AtomicInteger(); val videos = AtomicInteger()
        fun uma(p: String): List<String> {
            var ultimo: IOException? = null
            for (t in 0 until 3) {
                if (cancelado()) throw Cancelado()
                try {
                    val c = listar(ctx, p)
                    if (c.videos.isNotEmpty()) achados[p] = c.videos
                    aviso(lidas.incrementAndGet(), videos.addAndGet(c.videos.size))
                    return c.pastas
                } catch (e: SemLogin) { throw e }
                catch (e: PastaSumiu) { if (p == raiz) throw e; return emptyList() }
                catch (e: IOException) { ultimo = e; if (t < 2) Thread.sleep(700L * (t + 1)) }
            }
            val e = ultimo!!
            val rede = e is java.net.UnknownHostException || e is java.net.ConnectException || e is java.net.SocketTimeoutException || e is java.net.NoRouteToHostException
            if (p == raiz || rede || falhas.size >= 10) throw if (rede) IOException("A internet falhou durante a leitura das pastas. Tente de novo.") else e
            falhas += p
            return emptyList()
        }
        val pool = Executors.newFixedThreadPool(3)
        try {
            var nivel = listOf(raiz); var prof = 0; var total = 1
            while (nivel.isNotEmpty() && prof++ <= MAX_NIVEL) {
                val res = pool.invokeAll(nivel.map { p -> Callable { uma(p) } })
                nivel = res.flatMap { f -> try { f.get() } catch (e: java.util.concurrent.ExecutionException) { throw e.cause ?: e } }
                total += nivel.size
                if (total > MAX_PASTAS) throw IOException("Esta pasta tem pastas demais para uma playlist só (mais de $MAX_PASTAS). Entre numa pasta de dentro, como a de um curso ou matéria.")
            }
        } finally { pool.shutdownNow() }
        return Leitura(achados, falhas.toList())
    }

    // ---------------------------------------------------------------- capítulos

    fun nomeDe(caminho: String) = caminho.trimEnd('/').substringAfterLast('/').trim().ifBlank { "TeraBox" }
    private fun mae(caminho: String) = caminho.substringBeforeLast('/')

    class Sec(val pasta: String, val titulo: String)
    class Cap(val id: String, val pasta: String, val nome: String, val grupo: String, val secoes: List<Sec>)

    /** Pastas na ordem natural, nível por nível ("Aula 2" antes de "Aula 10"; a pasta antes das de dentro). */
    internal val ordemPastas = Comparator<String> { a, b ->
        val x = a.split('/'); val y = b.split('/')
        for (i in 0 until minOf(x.size, y.size)) PcloudCurso.ordemNatural.compare(x[i], y[i]).let { if (it != 0) return@Comparator it }
        x.size - y.size
    }

    /** "02 - ESTRATÉGIA" → "ESTRATÉGIA" (a tela só agrupa nomes que não começam com número). */
    private fun nomeGrupo(partes: List<String>): String = partes.joinToString(" / ") { p ->
        val t = p.trim().replace(" · ", " - ")
        t.replace(Regex("^\\d+\\s*[-–.)_]+\\s*"), "").ifBlank { t }
    }.let { if (it.firstOrNull()?.isDigit() == true) "Pasta $it" else it }

    /**
     * Organiza as pastas que têm vídeo ([comVideo]) em capítulos:
     *  - pasta logo abaixo da escolhida: um capítulo;
     *  - mais fundo: a pasta de cima é o capítulo e cada pasta de vídeos, uma seção
     *    (ESTRATÉGIA › ADMINISTRAÇÃO › AULA 0 → grupo › capítulo › seção);
     *  - pasta com vídeos soltos e outras pastas dentro: ela mesma é o capítulo.
     * Testada em TeraboxTest.
     */
    internal fun capitulos(raiz: String, comVideo: Collection<String>): List<Cap> {
        val r = raiz.trimEnd('/')
        val todas = comVideo.sortedWith(ordemPastas)
        val temDentro = HashSet<String>()
        todas.forEach { p -> var m = mae(p); while (m.length >= r.length && m.isNotEmpty()) { if (!temDentro.add(m)) break; m = mae(m) } }
        fun nivel(p: String) = p.removePrefix(r).count { it == '/' }
        val grupos = LinkedHashMap<String, MutableList<String>>()
        todas.forEach { p -> grupos.getOrPut(if (nivel(p) <= 1 || p in temDentro) p else mae(p)) { mutableListOf() } += p }
        return grupos.entries.sortedWith(compareBy(ordemPastas) { it.key }).map { (cap, ps) ->
            val meio = cap.removePrefix(r).trim('/').split('/').filter { it.isNotBlank() }.dropLast(1)
            Cap("p" + resumo(cap), cap,
                if (cap == r && grupos.size > 1) "Vídeos da pasta" else nomeDe(cap),
                if (meio.isEmpty()) "" else nomeGrupo(meio),
                ps.map { p -> Sec(p, if (p == cap && ps.size > 1) "Vídeos da pasta" else nomeDe(p)) })
        }
    }

    // ---------------------------------------------------------------- dados guardados

    private fun arquivo(ctx: Context, slug: String) = File(File(File(ctx.filesDir, "cursos"), slug).apply { mkdirs() }, "indice.json")
    private fun gravar(f: File, t: String) { val tmp = File(f.path + ".tmp"); tmp.writeText(t); tmp.renameTo(f) }
    private class Arvore(val raiz: String, val pastas: Map<String, List<Video>>)

    private fun ler(ctx: Context, slug: String): Arvore? = runCatching {
        val o = JSONObject(arquivo(ctx, slug).takeIf { it.exists() }?.readText() ?: return null)
        val ps = o.getJSONArray("pastas")
        Arvore(o.getString("raiz"), (0 until ps.length()).associate { i ->
            val p = ps.getJSONObject(i); val vs = p.getJSONArray("v")
            p.getString("p") to (0 until vs.length()).map { j ->
                vs.getJSONObject(j).let { v -> Video(v.getLong("i"), v.getString("n"), v.getString("c"), v.optInt("d"), v.optLong("b")) }
            }
        })
    }.getOrNull()

    private fun guardar(ctx: Context, slug: String, a: Arvore) {
        val ps = JSONArray()
        a.pastas.forEach { (p, vs) ->
            ps.put(JSONObject().put("p", p).put("v", JSONArray(vs.map {
                JSONObject().put("i", it.id).put("n", it.nome).put("c", it.caminho).put("d", it.dur).put("b", it.bytes)
            })))
        }
        gravar(arquivo(ctx, slug), JSONObject().put("raiz", a.raiz).put("pastas", ps).toString())
    }

    private fun raizDe(ctx: Context, slug: String) = prefs(ctx).getString("pasta:$slug", null) ?: ler(ctx, slug)?.raiz

    /** Endereço da pasta no site ("Abrir no site"). */
    fun urlDoCurso(slug: String): String {
        val c = app ?: return "$PADRAO/main"
        return "${origem(c)}/main?category=all&path=" + enc(raizDe(c, slug) ?: "/")
    }

    /** Resultado de criar/atualizar: índice, vídeos e pastas que não responderam. */
    class Criada(val indice: IndiceCurso, val videos: Int, val falhas: Int)

    private val trava = Any()

    /**
     * Lê a pasta [raiz] do TeraBox e guarda como playlist. Se alguma pasta de dentro não responder,
     * os vídeos dela que já estavam na playlist continuam (nada some por uma falha passageira).
     */
    fun criar(ctx: Context, raiz: String, cancelado: () -> Boolean = { false }, aviso: (Int, Int) -> Unit = { _, _ -> }): Criada = synchronized(trava) {
        val r = raiz.trimEnd('/')
        if (r.isEmpty()) throw IOException("Entre numa pasta do TeraBox primeiro.")
        val slug = slugDe(r)
        val l = ler(ctx, r, cancelado, aviso)
        if (cancelado()) throw Cancelado()
        val junto = HashMap(l.pastas)
        if (l.falhas.isNotEmpty()) {
            ler(ctx, slug)?.pastas?.forEach { (p, vs) -> if (l.falhas.any { p == it || p.startsWith("$it/") }) junto.putIfAbsent(p, vs) }
            Registro.info(ctx, "TeraBox", "\"${nomeDe(r)}\": ${l.falhas.size} pastas não responderam")
        }
        if (junto.isEmpty()) throw IOException(if (l.falhas.isEmpty()) "Não achei vídeos nesta pasta nem nas de dentro." else "As pastas de dentro não responderam. Tente de novo daqui a pouco.")
        prefs(ctx).edit().putString("pasta:$slug", r).apply()
        guardar(ctx, slug, Arvore(r, junto))
        val ind = indice(ctx, slug, atualizar = false)
        val n = junto.values.sumOf { it.size }
        Registro.info(ctx, "TeraBox", "playlist \"${ind.nome}\": ${ind.capitulos.size} capítulos, $n vídeos")
        Criada(ind, n, l.falhas.size)
    }

    fun existe(ctx: Context, pasta: String) = slugDe(pasta.trimEnd('/')).let { s -> CursoApi.cursos(ctx).any { it.first == s } }

    fun indice(ctx: Context, slug: String, atualizar: Boolean): IndiceCurso {
        val salva = if (atualizar) null else ler(ctx, slug)
        if (salva == null) return criar(ctx, raizDe(ctx, slug) ?: throw IOException("Abra a pasta no TeraBox pela aba Site e crie a playlist de novo.")).indice
        val nome = nomeDe(salva.raiz)
        val caps = capitulos(salva.raiz, salva.pastas.keys).mapIndexed { i, c ->
            val vs = c.secoes.flatMap { salva.pastas[it.pasta].orEmpty() }
            val ids = c.secoes.map { "s" + resumo(it.pasta) }
            CapituloCurso(c.id, c.nome, i, ids.zip(c.secoes.map { it.titulo }), ids.toSet(), emptyMap(), vs.sumOf { it.dur },
                (if (c.grupo.isNotBlank()) "${c.grupo} · " else "") + "${vs.size} ${if (vs.size == 1) "vídeo" else "vídeos"}")
        }
        CursoApi.registrarCurso(ctx, slug, nome)
        return IndiceCurso(slug, slug.removePrefix("tb-"), nome, caps)
    }

    private fun pseudo(v: Video, q: String) = "$MP${v.id}/$q.m3u8?d=${v.dur}&p=${enc(v.caminho)}"

    fun secoes(ctx: Context, slug: String, cap: CapituloCurso, rede: Boolean, atualizar: Boolean, log: StringBuilder): List<Secao> {
        var a = ler(ctx, slug) ?: throw IOException("A lista desta pasta não está no aparelho. Toque em Atualizar.")
        var c = capitulos(a.raiz, a.pastas.keys).firstOrNull { it.id == cap.chapterId } ?: return emptyList()
        if (rede && atualizar) synchronized(trava) {
            // só este capítulo: a pasta dele e as de dentro (na pasta do curso, só os vídeos soltos)
            a = ler(ctx, slug) ?: a
            val novas = HashMap(a.pastas)
            if (c.pasta == a.raiz) listar(ctx, c.pasta).videos.let { if (it.isEmpty()) novas.remove(c.pasta) else novas[c.pasta] = it }
            else {
                val l = ler(ctx, c.pasta, { false }) { _, _ -> }
                novas.keys.filter { p -> (p == c.pasta || p.startsWith("${c.pasta}/")) && l.falhas.none { p == it || p.startsWith("$it/") } }.forEach { novas.remove(it) }
                novas.putAll(l.pastas)
                log.append("TeraBox · relido: ${l.pastas.size} pastas com vídeo · ${l.falhas.size} sem resposta\n")
            }
            if (novas.isEmpty()) throw IOException("Não achei mais vídeos nesta pasta do TeraBox.")
            a = Arvore(a.raiz, novas)
            guardar(ctx, slug, a)
            c.secoes.forEach { s -> novas[s.pasta]?.forEach { v -> esquecer("tb-${v.id}") } }
            c = capitulos(a.raiz, a.pastas.keys).firstOrNull { it.id == cap.chapterId } ?: return emptyList()
        }
        val r = c.secoes.mapNotNull { s ->
            val vs = a.pastas[s.pasta].orEmpty().sortedWith(compareBy(PcloudCurso.ordemNatural) { it.nome }).map { v ->
                VideoAula("tb-${v.id}", PcloudCurso.limpar(v.nome), pseudo(v, "max"), v.dur, v.bytes, null, pseudo(v, "eco"), pseudo(v, "min"))
            }
            Secao("s" + resumo(s.pasta), s.titulo, vs).takeIf { vs.isNotEmpty() }
        }
        log.append("TeraBox · capítulo ${cap.nome} · ${r.size} seções · ${r.sumOf { it.videos.size }} vídeos\n")
        return r
    }

    // ---------------------------------------------------------------- lista de partes do vídeo

    private class Lista(val arquivo: File, val rede: String, val vale: Long)
    private val listas = ConcurrentHashMap<String, Lista>()
    private fun redeAtual(ctx: Context): String = runCatching {
        val cm = ctx.getSystemService(android.net.ConnectivityManager::class.java)
        val n = cm.activeNetwork
        "$n|" + cm.getLinkProperties(n)?.linkAddresses?.joinToString(",") { it.address.hostAddress ?: "" }
    }.getOrDefault("?")

    /** Alturas a pedir, da preferida para a reserva. Nos dados móveis nunca passa de 480p. Testada. */
    internal fun alturas(q: String, dados: Boolean): List<Int> = when {
        q == "min" -> listOf(360, 480)
        q == "eco" || dados -> listOf(480, 360)
        else -> listOf(1080, 720, 480, 360)
    }

    /** O que uma lista de partes traz: endereços completos, duração e se terminou de ser preparada. */
    internal class Partes(val texto: String, val segundos: Int, val completa: Boolean, val quantas: Int)

    /** Lista de partes com os endereços completos, ou null se [texto] não é uma lista. Testada. */
    internal fun partes(texto: String, base: String): Partes? {
        if (!texto.trimStart('\uFEFF', ' ', '\r', '\n').startsWith("#EXTM3U")) return null
        fun abs(u: String) = runCatching { URL(URL(base), u.trim()).toString() }.getOrDefault(u)
        var seg = 0.0; var n = 0
        val saida = texto.lines().joinToString("\n") { l0 ->
            val l = l0.trim()
            when {
                l.isEmpty() -> l
                !l.startsWith("#") -> { n++; abs(l) }
                l.startsWith("#EXTINF:") -> { seg += l.removePrefix("#EXTINF:").substringBefore(',').toDoubleOrNull() ?: 0.0; l }
                "URI=\"" in l -> l.replace(Regex("URI=\"([^\"]+)\"")) { m -> "URI=\"${abs(m.groupValues[1])}\"" }
                else -> l
            }
        }
        if (n == 0) return null
        return Partes(saida, seg.toInt(), "#EXT-X-ENDLIST" in texto, n)
    }

    private fun parametro(u: String, nome: String) = u.substringAfter('?', "").split('&').firstOrNull { it.startsWith("$nome=") }?.substringAfter('=')?.let(::dec)

    fun ehLista(u: String) = u.startsWith("file:") && "/terabox/" in u && u.endsWith(".m3u8")

    internal const val POR_INTERNET = "a internet falhou"

    /** Uma qualidade pedida: as partes, ou o motivo. [recusa] = o TeraBox disse não (não foi falha passageira). */
    internal class Tentativa(val altura: Int, val partes: Partes?, val motivo: String, val recusa: Boolean, val erro: IOException?,
                             val preparando: Boolean = false, val parcial: Partes? = null)

    /**
     * A lista cobre a aula? Com a marca de fim, basta chegar perto da duração; sem a marca, tem que cobrir
     * praticamente tudo (o TeraBox às vezes demora a marcar o fim). Testada.
     */
    internal fun pronta(segundos: Int, temFim: Boolean, dur: Int) =
        if (dur <= 60) temFim else segundos >= dur * (if (temFim) 90 else 97) / 100

    private const val FIM = "#EXT-X-ENDLIST"
    private fun comFim(t: String) = if (FIM in t) t else t.trimEnd() + "\n$FIM\n"

    private fun caminhoDe(pseudo: String) = parametro(pseudo, "p") ?: throw IOException("Endereço do vídeo incompleto. Atualize a playlist.")

    private const val BASICO = "app_id=250528&web=1&channel=dubox&clienttype=0"

    /** Jeitos de pedir uma qualidade maior: como o site pediu ("site"), como a página pede as pastas ("lista") e o básico. */
    private fun jeito(ctx: Context, nome: String): String? {
        val vip = if (contaVista?.second?.premium == true) "&vip=2" else ""   // só se o TeraBox disse que a conta é Premium
        return when (nome) {
            "site" -> prefs(ctx).getString("video", null)?.takeIf { prefs(ctx).getString("video_origem", null) == origem(ctx) }
            "lista" -> extrasDaLista(ctx).joinToString("&") + vip
            else -> BASICO + vip
        }
    }

    /**
     * Pede o vídeo em partes na altura [h]. Acima de 480p é opcional: usa o jeito que já deu certo (ou o do
     * site) e não insiste; com [todos], tenta os três jeitos e guarda o que funcionar.
     */
    internal fun tentar(ctx: Context, pseudo: String, h: Int, todos: Boolean = false): Tentativa {
        if (h <= 480) return tentarCom(ctx, pseudo, h, BASICO)
        if (!todos) return tentarCom(ctx, pseudo, h, prefs(ctx).getString("jeito", null)?.let { jeito(ctx, it) } ?: jeito(ctx, "site") ?: jeito(ctx, "")!!)
        var ultima: Tentativa? = null
        for (nome in listOf("site", "lista", "basico")) {
            val t = tentarCom(ctx, pseudo, h, jeito(ctx, nome) ?: continue)
            if (t.partes != null) {
                if (prefs(ctx).getString("jeito", null) != nome) prefs(ctx).edit().putString("jeito", nome).apply()
                return t
            }
            if (t.preparando || t.motivo == POR_INTERNET) return t
            ultima = t
        }
        return ultima!!
    }

    private fun tentarCom(ctx: Context, pseudo: String, h: Int, extras: String): Tentativa {
        val caminho = caminhoDe(pseudo)
        val dur = parametro(pseudo, "d")?.toIntOrNull() ?: 0
        val url = "${origem(ctx)}/api/streaming?$extras&type=M3U8_AUTO_$h&path=${enc(caminho)}"
        val r = try {
            if (h > 480 && !peloNavegador) direto(ctx, url)
            else pedir(ctx, url) { x -> partes(x.texto, url) != null || (errno(x) ?: 0) in setOf(-9, 31066, 31341) }
        } catch (e: IOException) { return Tentativa(h, null, POR_INTERNET, false, e) }
        val p = if (r.codigo in 200..299) partes(r.texto, url) else null
        if (p == null) {
            val e = errno(r)
            val passageira = r.codigo >= 500 || r.codigo == 429 || e == 31341
            return Tentativa(h, null, if (e == 31341) "ainda está sendo preparada" else "o TeraBox não entregou (${motivo(r)})", !passageira, erro(r, "O vídeo"), preparando = e == 31341)
        }
        // versão cortada ou ainda sendo preparada não serve (o vídeo pararia no meio)
        if (!pronta(p.segundos, p.completa, dur)) return Tentativa(h, null, "ainda está sendo preparada (${p.segundos / 60} de ${dur / 60} min)", false,
            IOException("vídeo incompleto"), preparando = true, parcial = p)
        return Tentativa(h, p, "", false, null)
    }

    /** Parâmetros comuns que a página manda nos pedidos dela (vistos na listagem de pastas). */
    private fun extrasDaLista(ctx: Context): List<String> =
        prefs(ctx).getString("lista", null)?.takeIf { it.startsWith("${origem(ctx)}/") }?.substringAfter('?', "").orEmpty().split('&')
            .filter { it.isNotBlank() && it.substringBefore('=') !in setOf("dir", "num", "page", "order", "desc", "showempty") }
            .ifEmpty { listOf("app_id=250528", "web=1", "channel=dubox", "clienttype=0") }

    /** O que o TeraBox diz da conta: Premium, grátis, ou null se não deu para saber. [campos] sem nada pessoal. */
    class Conta(val premium: Boolean?, val campos: String)
    @Volatile private var contaVista: Pair<Long, Conta>? = null

    /** Lê os campos "vip" da resposta. Testada. */
    internal fun lerConta(texto: String): Conta {
        val c = Regex("\"([a-z_]*vip[a-z_]*)\"\\s*:\\s*\"?(\\d{1,2})\"?(?=\\s*[,}])").findAll(texto).map { it.groupValues[1] to it.groupValues[2].toInt() }.distinct().take(12).toList()
        val sinais = c.filter { it.first in setOf("is_vip", "vip", "is_svip", "vip_type", "is_vip_v2") }
        return Conta(if (sinais.isEmpty()) null else sinais.any { it.second > 0 }, c.joinToString(", ") { "${it.first}=${it.second}" })
    }

    /** Pergunta ao TeraBox se a conta é Premium (guardado por 10 min). Falhou: null, sem atrapalhar o vídeo. */
    fun conta(ctx: Context, denovo: Boolean = false): Conta {
        contaVista?.let { (t, c) -> if (!denovo && System.currentTimeMillis() - t < 10 * 60_000L) return c }
        val o = origem(ctx)
        val url = prefs(ctx).getString("conta", null)?.takeIf { it.startsWith("$o/") }
            ?: "$o/rest/2.0/membership/proxy/user?${extrasDaLista(ctx).joinToString("&")}&method=query&membership_version=1.0"
        val r = runCatching { pedirSimples(ctx, url) }.getOrNull()
        val c = if (r == null) Conta(null, "sem resposta") else lerConta(r.texto).let { if (it.campos.isEmpty()) Conta(null, "não informou (${motivo(r)})") else it }
        contaVista = System.currentTimeMillis() to c
        return c
    }

    /** O app já viu o site tocar um vídeo (e sabe repetir o pedido dele)? */
    fun conhecePedidoDoSite(ctx: Context) = prefs(ctx).getString("video", null) != null

    /**
     * Com a aula já tocando no Wi-Fi, de 2 em 2 horas: vê se a conta passou a liberar 720p/1080p por outro
     * jeito de pedir. Achou: as próximas aulas já abrem na maior. Nunca atrasa a abertura.
     */
    fun procurarMelhor(ctx: Context, pseudo: String) {
        if (Qualidade.redeMedida(ctx) || System.currentTimeMillis() - prefs(ctx).getLong("procurou", 0) < 2 * 3600_000L) return
        val id = pseudo.removePrefix(MP).substringBefore('/')
        if ((alturaEntregue[id] ?: return) > 480) return
        prefs(ctx).edit().putLong("procurou", System.currentTimeMillis()).apply()
        conta(ctx, denovo = true)
        val achou = listOf(1080, 720).firstOrNull { tentar(ctx, pseudo, it, todos = true).partes != null } ?: return
        Registro.info(ctx, "TeraBox", "a conta passou a liberar ${achou}p; as próximas aulas já abrem nela")
        listas.clear()
    }

    /** Dados do arquivo original, como o TeraBox informa (resolução ou link, para ler só o cabeçalho). */
    internal fun dadosDoArquivo(ctx: Context, pseudo: String): JSONObject {
        val o = origem(ctx)
        val url = "$o/api/filemetas?" + (extrasDaLista(ctx) + "dlink=1" + "target=${enc(JSONArray().put(caminhoDe(pseudo)).toString().replace("\\/", "/"))}").joinToString("&")
        fun info(r: Resposta) = json(r.texto)?.let { j -> (j.optJSONArray("info") ?: j.optJSONArray("list"))?.optJSONObject(0) }
        val r = pedirSimples(ctx, url)
        return info(r) ?: throw IOException("o TeraBox não informou os dados do original (${motivo(r)})")
    }

    /** Pedido opcional: não muda o caminho (direto ou navegador invisível) dos outros pedidos. */
    private fun pedirSimples(ctx: Context, url: String): Resposta =
        if (peloNavegador) TeraWeb.pegar(ctx, origem(ctx), url, ua(ctx)).let { Resposta(it.first, it.second) } else direto(ctx, url)

    // ---- aula ainda sendo preparada

    /** Últimas respostas "preparando" (20 s): o player insiste sozinho e não precisa repetir o pedido. */
    private val emPreparo = ConcurrentHashMap<String, Pair<Long, Preparando>>()
    /** A pessoa pediu para tocar o que já está pronto: vídeo → mínimo de segundos prontos para começar. */
    private val aceitaParte = ConcurrentHashMap<String, Int>()
    /** Vídeos que estão tocando só uma parte → duração verdadeira, em ms. */
    private val incompletos = ConcurrentHashMap<String, Long>()

    fun mediaIdDe(pseudo: String) = "tb-" + pseudo.removePrefix(MP).substringBefore('/')
    private fun idDe(mediaId: String?) = mediaId?.takeIf { it.startsWith("tb-") }?.removePrefix("tb-")
    fun aceitarParte(mediaId: String, minimo: Int) { idDe(mediaId)?.let { aceitaParte[it] = minimo; esquecer(mediaId) } }
    /** Duração verdadeira (ms) se o que está tocando é só a parte pronta; null = o vídeo está inteiro. */
    fun duracaoVerdadeira(mediaId: String?): Long? = idDe(mediaId)?.let { incompletos[it] }

    /** Troca geral de qualidade: a aula que já está neste endereço (só renovado) não recomeça. Testada. */
    internal fun manter(atual: String?, novo: String?): Boolean = ehPseudo(atual) && atual!!.substringBefore("&r=") == novo

    // ---- a maior qualidade disponível, sem espera

    private val pedidos = Executors.newCachedThreadPool { r -> Thread(r, "terabox-qualidade").apply { isDaemon = true } }
    /** Um pedido por vez para a mesma aula: quem chega depois aproveita o resultado do primeiro. */
    private val travas = ConcurrentHashMap<String, java.util.concurrent.locks.ReentrantLock>()
    /** Altura que cada aula entregou nesta abertura do app. */
    private val alturaEntregue = ConcurrentHashMap<String, Int>()

    /**
     * Pede todas as alturas de [ordem] (da maior para a menor) ao mesmo tempo e devolve a maior que servir
     * ([boa]). Uma menor pronta espera as maiores por no máximo [esperaMs]. Também devolve o que já chegou. Testada.
     */
    internal fun <T : Any> maiorDisponivel(ordem: List<Int>, esperaMs: Long, pool: java.util.concurrent.Executor, pedir: (Int) -> T, boa: (T) -> Boolean): Pair<T?, Map<Int, T?>> {
        val fila = java.util.concurrent.LinkedBlockingQueue<Pair<Int, T?>>()
        ordem.forEach { h -> pool.execute { fila.put(h to runCatching { pedir(h) }.getOrNull()) } }
        val veio = HashMap<Int, T?>()
        var limite = Long.MAX_VALUE
        while (veio.size < ordem.size) {
            val resta = limite - System.nanoTime() / 1_000_000
            if (resta <= 0) break
            val (h, t) = fila.poll(minOf(resta, 60_000L), java.util.concurrent.TimeUnit.MILLISECONDS) ?: if (limite == Long.MAX_VALUE) continue else break
            veio[h] = t
            val melhor = ordem.firstOrNull { x -> veio[x]?.let(boa) == true } ?: continue
            if (ordem.takeWhile { it != melhor }.all { it in veio }) return veio[melhor] to veio   // nenhuma maior a esperar
            if (limite == Long.MAX_VALUE) limite = System.nanoTime() / 1_000_000 + esperaMs
        }
        return ordem.firstNotNullOfOrNull { x -> veio[x]?.takeIf(boa) } to veio
    }

    /** Pede ao TeraBox a lista de partes do vídeo e devolve o arquivo (no celular) que o player abre. */
    fun listaParaPlayer(ctx: Context, pseudo: String): String {
        val trava = travas.getOrPut(pseudo.substringBefore('?')) { java.util.concurrent.locks.ReentrantLock() }
        try { trava.lockInterruptibly() } catch (e: InterruptedException) { Thread.currentThread().interrupt(); throw java.io.InterruptedIOException() }
        try { return montarLista(ctx, pseudo) }
        catch (e: InterruptedException) { Thread.currentThread().interrupt(); throw java.io.InterruptedIOException() }
        finally { trava.unlock() }
    }

    private fun montarLista(ctx: Context, pseudo: String): String {
        val inicio = System.currentTimeMillis()
        val id = pseudo.removePrefix(MP).substringBefore('/')
        val q = pseudo.removePrefix("$MP$id/").substringBefore('.')
        val rede = redeAtual(ctx)
        val dados = Qualidade.redeMedida(ctx)
        val chave = "$id|$q|$dados"
        listas[chave]?.let { l -> if (l.rede == rede && System.currentTimeMillis() < l.vale && l.arquivo.exists()) return android.net.Uri.fromFile(l.arquivo).toString() }
        emPreparo[chave]?.let { (t, e) -> if (System.currentTimeMillis() - t < 20_000L) throw e }
        caminhoDe(pseudo)   // endereço incompleto: avisa antes de pedir
        val ordem = alturas(q, dados)
        val antes = peloNavegador
        val feitas = ArrayList<Tentativa>()
        var boa: Tentativa? = null
        var semResposta = false   // uma maior não respondeu a tempo
        val juntas = if (ordem.first() > 480 && !antes) ordem.filter { it >= 480 } else emptyList()
        if (juntas.isNotEmpty()) {
            val (b, veio) = maiorDisponivel(juntas, 3_000, pedidos, { h -> tentar(ctx, pseudo, h) }) { it.partes != null }
            boa = b
            feitas += juntas.mapNotNull { veio[it] }.filter { it !== b }
            semResposta = juntas.any { it > (b?.altura ?: 480) && veio[it] == null }
            if (b == null) feitas.firstOrNull { it.altura <= 480 }?.let { t -> t.erro?.takeIf { it is PastaSumiu || it is SemLogin || t.motivo == POR_INTERNET }?.let { throw it } }
        }
        for (h in ordem.filter { it !in juntas }) {
            if (boa != null) break
            val t = tentar(ctx, pseudo, h)
            if (t.partes != null) { boa = t; break }
            feitas += t
            if (h <= 480) t.erro?.takeIf { it is PastaSumiu || it is SemLogin || t.motivo == POR_INTERNET }?.let { throw it }
        }
        // só agora se viu que o TeraBox exige o navegador invisível: as maiores não tiveram chance por ele
        if (!antes && peloNavegador) feitas.filter { it.altura > 480 }.map { it.altura }.forEach { h ->
            if (boa?.altura?.let { it <= 480 } != false) tentar(ctx, pseudo, h).let { t -> feitas.removeAll { it.altura == h }; if (t.partes != null) boa = t else feitas += t }
        }
        // nenhuma inteira, mas alguma sendo preparada: toca a parte pronta (se a pessoa pediu) ou avisa e espera
        val emEspera = if (boa != null) emptyList() else feitas.filter { it.preparando && it.altura <= 480 }
        val maior = emEspera.mapNotNull { x -> x.parcial?.let { x to it } }.maxByOrNull { it.second.segundos }
        val total = parametro(pseudo, "d")?.toIntOrNull() ?: 0
        val minimo = aceitaParte[id]
        val parte = maior?.takeIf { minimo != null && it.second.segundos >= minimo }
        if (emEspera.isNotEmpty() && parte == null) {
            val e = Preparando(id, maior?.second?.segundos ?: 0, total, feitas.joinToString(" · ") { "${it.altura}p: ${it.motivo}" })
            emPreparo[chave] = System.currentTimeMillis() to e
            throw e
        }
        if (parte != null) incompletos[id] = total * 1000L else if (boa != null) { incompletos.remove(id); aceitaParte.remove(id) }
        val b = boa ?: parte?.first ?: throw (feitas.firstOrNull { it.altura <= 480 }?.erro ?: IOException("O TeraBox não entregou este vídeo."))
        val p = b.partes ?: parte!!.second
        val dir = File(ctx.cacheDir, "terabox").apply { mkdirs() }
        dir.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 24 * 3600_000L }?.forEach { it.delete() }
        val f = File(dir, "$id-$q-${System.currentTimeMillis()}.m3u8")
        f.writeText(comFim(p.texto))
        // uma maior falhou só por um momento: a próxima abertura desta aula já tenta de novo
        val passageira = parte != null || semResposta || feitas.any { it.altura > b.altura && !it.recusa }
        listas[chave] = Lista(f, rede, System.currentTimeMillis() + if (passageira) 60_000L else 60 * 60_000L)
        alturaEntregue[id] = b.altura
        Registro.info(ctx, "TeraBox", "vídeo $id: ${b.altura}p em ${System.currentTimeMillis() - inicio} ms (${p.quantas} partes, ${p.segundos / 60} min)" + (if (parte != null) " · só a parte pronta, de ${total / 60} min" else "") + (if (dados) " · dados móveis" else "") +
            feitas.filter { it.altura > b.altura }.joinToString("") { " · ${it.altura}p: ${it.motivo}" })
        return android.net.Uri.fromFile(f).toString()
    }

    /** O mesmo vídeo com endereço novo: o player carrega de novo e pede as qualidades outra vez. */
    fun renovado(pseudo: String): String {
        val id = pseudo.removePrefix(MP).substringBefore('/')
        esquecer("tb-$id")
        return pseudo.substringBefore("&r=") + "&r=" + System.currentTimeMillis() % 1_000_000
    }

    /** Esquece a lista de partes (link vencido): a próxima abertura pede outra. */
    fun esquecer(u: String?) {
        val id = when { u == null -> return; ehPseudo(u) -> u.removePrefix(MP).substringBefore('/'); u.startsWith("tb-") -> u.removePrefix("tb-"); else -> return }
        listas.keys.filter { it.startsWith("$id|") }.forEach { listas.remove(it) }
        emPreparo.keys.filter { it.startsWith("$id|") }.forEach { emPreparo.remove(it) }
    }

    // ---------------------------------------------------------------- pasta aberta na aba Site

    /** Pasta aberta na página do TeraBox (na página de um vídeo, a pasta dele); null = nenhuma. Testada. */
    fun pastaDaUrl(url: String?): String? {
        if (url == null || !TeraboxInvestigacao.eh(url)) return null
        val bruto = Regex("[?&]path=([^&#]+)").find(url)?.groupValues?.get(1) ?: return null
        val p = dec(bruto).trimEnd('/')
        val pasta = if (Regex("/play/").containsMatchIn(url.substringBefore('?'))) mae(p) else p
        return pasta.takeIf { it.startsWith("/") && it.length > 1 }
    }

    /** Botão "Criar playlist" nas páginas do TeraBox (aparece só dentro de uma pasta). */
    const val JS_BOTAO = """(function(){
  if (window.__mpTbBotao) return; window.__mpTbBotao = 1;
  var b = null, fechado = false;
  function dentro(){ var m = location.href.match(/[?&]path=([^&#]+)/); if (!m) return false;
    try { return decodeURIComponent(m[1]).replace(/\/+$/,'').length > 1; } catch (e) { return false; } }
  function criar(){
    b = document.createElement('div');
    b.style.cssText = 'position:fixed;right:12px;bottom:84px;z-index:2147483000;display:flex;align-items:center;border-radius:24px;' +
      'background:#5B4FC9;color:#fff;font:600 14px/20px sans-serif;box-shadow:0 3px 12px rgba(0,0,0,.35);-webkit-tap-highlight-color:transparent;user-select:none';
    var t = document.createElement('div'); t.setAttribute('role','button'); t.textContent = '+ Criar playlist'; t.style.cssText = 'padding:14px 6px 14px 18px;cursor:pointer';
    var x = document.createElement('div'); x.setAttribute('role','button'); x.setAttribute('aria-label','Esconder este botão'); x.textContent = '\u00D7';
    x.style.cssText = 'padding:14px 16px 14px 10px;cursor:pointer;opacity:.85;font-size:18px';
    t.addEventListener('click', function(e){ e.preventDefault(); e.stopPropagation(); try { MeuPlayerApp.teraboxPlaylist(location.href); } catch (z) {} }, true);
    x.addEventListener('click', function(e){ e.preventDefault(); e.stopPropagation(); fechado = true; ver(); }, true);
    b.appendChild(t); b.appendChild(x);
  }
  function ver(){
    if (!document.body) return;
    var mostrar = !fechado && dentro() && !document.fullscreenElement;
    if (mostrar && !b) criar();
    if (!b) return;
    if (mostrar && !b.isConnected) document.body.appendChild(b);
    b.style.display = mostrar ? 'flex' : 'none';
  }
  ver(); setInterval(ver, 1200);
})();"""
}
