package com.meuapp.player

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Saúde dos sites: testa de verdade, com o login salvo, se cada site que o Júlio usa continua
 * funcionando no app — lista de aulas, vídeos de uma aula, abrir o vídeo como o player abre e a
 * qualidade máxima. O teste não deixa rastro: os dados guardados do curso são copiados antes e
 * devolvidos depois, exatamente como estavam (o teste pede tudo de novo ao site).
 */
object Saude {

    enum class Estado { OK, AVISO, FALHA, PULADO }

    /** Um passo do teste: o que foi testado, como foi e, se deu problema, o que fazer. */
    class Etapa(val nome: String, val estado: Estado, val detalhe: String, val dica: String? = null)

    /** Resultado de um item (um site, uma conta ou o aparelho). */
    class Resultado(
        val chave: String, val titulo: String, val sub: String, val logo: Int,
        val etapas: List<Etapa>, val quando: Long, val ms: Long, val slug: String? = null
    ) {
        val estado: Estado get() = pior(etapas.map { it.estado })
    }

    /** O que pode ser testado agora (só o que o Júlio usa: cursos cadastrados e contas conectadas). */
    class Alvo(val chave: String, val titulo: String, val sub: String, val logo: Int, val slug: String? = null,
               val limiteSeg: Long, val testar: (Context) -> List<Etapa>)

    fun pior(es: List<Estado>): Estado = when {
        Estado.FALHA in es -> Estado.FALHA
        Estado.AVISO in es -> Estado.AVISO
        Estado.OK in es -> Estado.OK
        else -> Estado.PULADO
    }

    private const val DICA_RELATORIO = "Provavelmente o site mudou algo. Toque em \"Copiar relatório\" e me envie para o app ser ajustado."

    // ------------------------------------------------------------ o que testar

    fun alvos(ctx: Context): List<Alvo> {
        CursoApi.iniciar(ctx)   // carrega quais cursos são do Vestibulares
        val lista = ArrayList<Alvo>()
        lista += Alvo("internet", "Internet", "Conexão do celular", R.drawable.ms_wifi, limiteSeg = 20) { testarInternet(it) }
        // um curso por site: o usado mais recentemente (materiais do Qconcursos à parte)
        CursoApi.cursos(ctx)
            .groupBy { (slug, _) -> Plataforma.de(slug).name + if (Qc.ehMaterial(slug)) "-ma" else "" }
            .values.mapNotNull { grupo -> grupo.maxByOrNull { (slug, _) -> CursoApi.quandoUsado(ctx, slug) } }
            .sortedBy { (slug, _) -> Plataforma.de(slug).ordinal }
            .forEach { (slug, nome) ->
                val p = Plataforma.de(slug)
                val titulo = if (Qc.ehMaterial(slug)) "${p.nome} · materiais" else p.nome
                val nomeVisivel = nome.takeIf { it.isNotBlank() && it != slug } ?: nomesLidos[slug] ?: "Curso cadastrado"
                lista += Alvo("curso:$slug", titulo, nomeVisivel, p.logo, slug, limiteSeg = 180) { testarCurso(it, slug) }
            }
        // entrou no VK pela aba Site, mas as playlists não apareceram: testa o reconhecimento da conta
        if (CursoApi.cursos(ctx).none { Vk.eh(it.first) } && Vk.temLoginNoSite())
            lista += Alvo("vk:conta-site", "VK Vídeo", "Playlists do VK", R.drawable.logo_vk, limiteSeg = 40) { testarVkPlaylists(it) }
        if (CursoApi.cursos(ctx).none { Ok.eh(it.first) } && Ok.temInteresse(ctx) && Ok.temLoginNoSite())
            lista += Alvo("ok:conta-site", "OK.ru", "Álbuns de vídeo do OK.ru", R.drawable.logo_ok, limiteSeg = 60) { testarOkAlbuns(it) }
        if (VkEnvio.conectado(ctx)) lista += Alvo("conta:vk", "Conta do VK", "Envio dos vídeos ao VK", R.drawable.logo_vk, limiteSeg = 40) { testarContaVk(it) }
        if (OkEnvio.conectado(ctx)) lista += Alvo("conta:ok", "Conta do OK.ru", "Envio dos vídeos ao OK.ru", R.drawable.logo_ok, limiteSeg = 60) { testarContaOk(it) }
        if (Pcloud.conectado(ctx)) lista += Alvo("conta:pcloud", "Conta do pCloud", "Cópia das aulas na nuvem", R.drawable.logo_pc, limiteSeg = 40) { testarContaPcloud(it) }
        lista += Alvo("aparelho", "Celular", "Espaço, downloads e navegador interno", R.drawable.ms_baixar, limiteSeg = 15) { testarAparelho(it) }
        return lista
    }

    // ------------------------------------------------------------ rodar

    private val emAndamento = java.util.concurrent.atomic.AtomicBoolean(false)
    val rodando get() = emAndamento.get()

    /** Cursos com teste em andamento (a cópia dos dados deles não pode ser mexida por outro teste). */
    private val emTeste: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** O teste anterior deste curso ainda está terminando (passou do limite de tempo). */
    private class Ocupado : IOException("ocupado")

    /** Estratégia (CJ, Vestibulares, Concursos): um de cada vez, para ler o diagnóstico certo de cada um. */
    private val travaEstrategia = Any()

    /**
     * Testa os [alvos] (a internet primeiro; sem ela, os sites nem são testados) e avisa cada
     * resultado em [aoTerminar] (na linha de execução do teste). [aoComecar] avisa quem começou.
     */
    fun rodar(ctx: Context, alvos: List<Alvo>, aoComecar: (Alvo) -> Unit, aoTerminar: (Resultado) -> Unit): Boolean {
        val app = ctx.applicationContext
        recuperarCopias(app)
        if (!emAndamento.compareAndSet(false, true)) return false   // já tem um teste rodando
        // o teste registra cada curso como "usado agora" (mudaria a ordem da lista de cursos): no fim, volta a de antes
        val ordem = CursoApi.fotoCursos(app)
        try {
            val internet = alvos.firstOrNull { it.chave == "internet" }
            var semInternet = false
            if (internet != null) {
                aoComecar(internet)
                val r = executar(app, internet)
                semInternet = r.estado == Estado.FALHA
                guardar(app, r); aoTerminar(r)
            }
            val resto = alvos.filter { it.chave != "internet" }
            if (semInternet) {
                resto.forEach { a ->
                    val r = if (a.chave == "aparelho") executar(app, a)
                    else Resultado(a.chave, a.titulo, a.sub, a.logo,
                        listOf(Etapa("Teste", Estado.PULADO, "Não testado: o celular está sem internet.")), System.currentTimeMillis(), 0, a.slug)
                    guardar(app, r); aoTerminar(r)
                }
                return true
            }
            // até 3 ao mesmo tempo (os sites são independentes); cada um com o seu limite de tempo
            val pool = Executors.newFixedThreadPool(3)
            try {
                resto.map { a -> pool.submit(Callable { aoComecar(a); executar(app, a).also { r -> guardar(app, r); aoTerminar(r) } }) }
                    .forEach { runCatching { it.get() } }
            } finally { pool.shutdown() }
            return true
        } finally {
            runCatching { CursoApi.voltarOrdemCursos(app, ordem) }
            emAndamento.set(false)
        }
    }

    /** Um alvo, com limite de tempo (o teste que passar do limite termina sozinho e devolve os dados do curso). */
    private fun executar(ctx: Context, a: Alvo): Resultado {
        val t0 = System.currentTimeMillis()
        val exec = Executors.newSingleThreadExecutor()
        val etapas = try {
            exec.submit(Callable { a.testar(ctx) }).get(a.limiteSeg, TimeUnit.SECONDS)
        } catch (e: TimeoutException) {
            listOf(Etapa("Teste", Estado.FALHA, "Não terminou em ${if (a.limiteSeg >= 60) "${a.limiteSeg / 60} minutos" else "${a.limiteSeg} segundos"}: o site está muito lento ou travado.",
                "Teste de novo daqui a pouco. Se continuar, me mande o relatório."))
        } catch (e: Exception) {
            val causa = e.cause ?: e
            if (causa is Ocupado) listOf(Etapa("Teste", Estado.PULADO, "O teste anterior deste site ainda está terminando. Teste de novo em 1 minuto."))
            else explicar(causa, a.titulo).let { (msg, dica) -> listOf(Etapa("Teste", Estado.FALHA, msg, dica)) }
        } finally {
            exec.shutdown()   // não interrompe: um teste atrasado termina e devolve os dados do curso
        }
        val sub = a.slug?.let { nomesLidos[it] } ?: a.sub
        val r = Resultado(a.chave, a.titulo, sub, a.logo, etapas, System.currentTimeMillis(), System.currentTimeMillis() - t0, a.slug)
        Registro.info(ctx, "Saúde", "${a.titulo}: ${r.estado} em ${r.ms / 1000} s" +
            r.etapas.filter { it.estado == Estado.FALHA || it.estado == Estado.AVISO }.joinToString("") { " · ${it.nome}: ${it.detalhe.take(120)}" })
        return r
    }

    // ------------------------------------------------------------ explicar erros

    /** Mensagem clara e o que fazer, para cada tipo de erro. */
    internal fun explicar(e: Throwable, site: String): Pair<String, String?> {
        val m = Registro.semSegredos(e.message ?: "").take(220)
        return when {
            e is SemLogin -> "Login vencido ou sem acesso ao curso." to
                "Abra o $site na aba Site, entre na sua conta e teste de novo."
            e is Pcloud.Sessao -> m to "Conecte o pCloud de novo em Ajustes › pCloud."
            e is java.net.UnknownHostException -> "Não consegui chegar ao site (endereço não encontrado)." to
                "Confira a internet. Se ela estiver boa, o site pode estar fora do ar."
            e is java.net.SocketTimeoutException -> "O site demorou demais para responder." to
                "Pode ser instabilidade no site. Teste de novo daqui a pouco."
            e is java.net.ConnectException -> "A conexão com o site foi recusada." to "Teste de novo daqui a pouco."
            e is javax.net.ssl.SSLException -> "Falha na conexão segura com o site (${e.javaClass.simpleName})." to
                "Confira a data e a hora do celular e a internet (Wi-Fi de hotel/empresa pode bloquear). Se continuar, me mande o relatório."
            e is org.json.JSONException -> "O site respondeu num formato diferente do esperado." to DICA_RELATORIO
            e is Aviso -> m.ifBlank { "Falhou" } to null
            e is IOException -> m.ifBlank { "Falha de rede (${e.javaClass.simpleName})" } to
                "Se continuar depois de testar de novo, me mande o relatório."
            else -> "Erro inesperado (${e.javaClass.simpleName}${if (m.isNotBlank()) ": $m" else ""})." to DICA_RELATORIO
        }
    }

    private fun falha(nome: String, e: Throwable, site: String): Etapa =
        explicar(e, site).let { (m, d) -> Etapa(nome, Estado.FALHA, m, d) }

    // ------------------------------------------------------------ internet

    private fun testarInternet(ctx: Context): List<Etapa> {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val caps = runCatching { cm.getNetworkCapabilities(cm.activeNetwork) }.getOrNull()
            ?: return listOf(Etapa("Conexão", Estado.FALHA, "O celular está sem internet.", "Ligue o Wi-Fi ou os dados móveis e teste de novo."))
        val tipo = when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "dados móveis"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "cabo"
            else -> "rede"
        } + if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) &&
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) " (limitado)" else ""
        val t0 = System.currentTimeMillis()
        val code = runCatching {
            val c = URL("https://www.gstatic.com/generate_204").openConnection() as HttpURLConnection
            try { c.connectTimeout = 8000; c.readTimeout = 8000; c.instanceFollowRedirects = false; c.responseCode } finally { c.disconnect() }
        }.getOrElse { e ->
            return listOf(Etapa("Conexão", Estado.FALHA, "Conectado ao $tipo, mas sem acesso à internet (${e.javaClass.simpleName}).",
                "Confira o Wi-Fi/dados. Em Wi-Fi público, pode faltar fazer o login da rede."))
        }
        val ms = System.currentTimeMillis() - t0
        if (code != 204) return listOf(Etapa("Conexão", Estado.FALHA, "Conectado ao $tipo, mas a internet está bloqueada (HTTP $code).",
            "Em Wi-Fi público ou de empresa, faça o login da rede no navegador."))
        val lenta = ms > 2500
        return listOf(Etapa("Conexão", if (lenta) Estado.AVISO else Estado.OK,
            "$tipo · respondeu em $ms ms" + if (lenta) " (lenta)" else "",
            if (lenta) "A internet está lenta agora: os vídeos podem demorar para carregar." else null))
    }

    // ------------------------------------------------------------ um curso (site)

    /** Nome do curso lido no teste (para o cartão mostrar o nome em vez do código). */
    private val nomesLidos = java.util.concurrent.ConcurrentHashMap<String, String>()

    private fun testarCurso(ctx: Context, slug: String): List<Etapa> {
        val site = Plataforma.de(slug).nome
        val etapas = ArrayList<Etapa>()
        comCopia(ctx, slug) { cursoPorDentro(ctx, slug, site, etapas) }
        return etapas
    }

    private fun cursoPorDentro(ctx: Context, slug: String, site: String, etapas: MutableList<Etapa>) {
        // 1. lista de aulas (o login é conferido aqui)
        val ind = try { CursoApi.indice(ctx, slug, atualizar = true) } catch (e: Throwable) {
            etapas += falha("Lista de aulas", e, site); return
        }
        if (ind.capitulos.isEmpty()) {
            etapas += Etapa("Lista de aulas", Estado.FALHA, "O site respondeu, mas sem nenhuma aula.", DICA_RELATORIO); return
        }
        ind.nome.takeIf { it.isNotBlank() && it != slug }?.let { nomesLidos[slug] = it }
        etapas += Etapa("Lista de aulas", Estado.OK, "${ind.capitulos.size} aula${if (ind.capitulos.size == 1) "" else "s"}")

        // 2. vídeos de uma aula: a última assistida; senão as primeiras que têm vídeo (até 3 tentativas)
        val ultima = Progresso.ultimo(ctx, slug)?.first
        val candidatas = (listOfNotNull(ind.capitulos.firstOrNull { it.chapterId == ultima }) +
            ind.capitulos.filter { it.itensComVideo.isNotEmpty() } + ind.capitulos).distinctBy { it.chapterId }.take(3)
        var cap: CapituloCurso? = null
        var videos: List<VideoAula> = emptyList()
        var erro: Throwable? = null
        var semVideo = 0
        val estrategia = Plataforma.de(slug) in setOf(Plataforma.CJ, Plataforma.EV, Plataforma.EC)
        var diag = ""
        for (c in candidatas) {
            try {
                val vs = if (!estrategia) CursoApi.secoes(ctx, slug, c, atualizar = true) { _, _ -> }.flatMap { it.videos }
                else synchronized(travaEstrategia) {
                    CursoApi.secoes(ctx, slug, c, atualizar = true) { _, _ -> }.flatMap { it.videos }.also { diag = CursoApi.diagnostico }
                }
                if (vs.isNotEmpty()) { cap = c; videos = vs; break }
                semVideo++
            } catch (e: Throwable) { erro = e; if (e is SemLogin) break }
        }
        if (cap == null) {
            etapas += erro?.let { falha("Vídeos de uma aula", it, site) }
                ?: Etapa("Vídeos de uma aula", Estado.FALHA, "Nenhum vídeo encontrado em $semVideo aula${if (semVideo == 1) "" else "s"}.", DICA_RELATORIO)
            return
        }
        // Estratégia: cada parte da aula é pedida ao site; se o site recusou, o app mostra a cópia
        // guardada — o diagnóstico conta o que veio do site de verdade (o login vencido não passa)
        val origens = diag.lines().map { it.trim() }.filter { !it.startsWith("•") && it.isNotEmpty() }
        val semLogin = origens.count { it.startsWith("SEM LOGIN") }
        val falhas = origens.count { it.startsWith("ERRO") || it.contains("leitura falhou") } + semLogin
        val doSite = origens.count { it.startsWith("internet") && !it.contains("leitura falhou") }
        // tudo recusado = login vencido; só uma parte recusada pode ser conteúdo bloqueado daquela parte
        if (estrategia && semLogin > 0 && doSite == 0) {
            etapas += Etapa("Vídeos de uma aula", Estado.FALHA, "Login vencido: o site recusou a aula.",
                "Abra o $site na aba Site, entre na sua conta e teste de novo.")
            return
        }
        if (estrategia && falhas > 0 && doSite == 0) {
            etapas += Etapa("Vídeos de uma aula", Estado.FALHA, "Nenhuma parte da aula veio do site ($falhas com erro).", DICA_RELATORIO)
            return
        }
        etapas += Etapa("Vídeos de uma aula", if (falhas > 0) Estado.AVISO else Estado.OK,
            "\"${cap.nome.take(60)}\": ${videos.size} vídeo${if (videos.size == 1) "" else "s"}" +
                if (falhas > 0) " · $falhas parte${if (falhas == 1) "" else "s"} da aula não carregou" else "",
            if (falhas > 0) "Parte da aula falhou ao carregar. Teste de novo; se continuar, me mande o relatório." else null)

        // 3. abrir o vídeo na qualidade máxima, como o player abre
        val v = videos.first()
        if (YtSite.eh(slug)) {
            etapas += Etapa("Abrir o vídeo", Estado.PULADO, "Os vídeos do YouTube tocam no player do YouTube (não testado aqui).")
            return
        }
        val preferida = PlaylistAtual.fontePreferida(ctx, slug)?.let { r -> v.fontes.firstOrNull { it.first == r }?.second }
        val endereco = preferida ?: v.tocar ?: v.url
        val s = try {
            val d = AbrirVideo.destino(ctx, endereco, slug, cap.chapterId)
            sondar(ctx, d.url, d.cabecalhos, 0)
        } catch (e: Throwable) { etapas += falha("Abrir o vídeo", e, site); return }
        etapas += Etapa("Abrir o vídeo", if (s.ok) Estado.OK else Estado.FALHA,
            "\"${v.nome.take(50)}\" · ${s.detalhe}", if (s.ok) null else s.dica ?: "Teste de novo; se continuar, me mande o relatório.")
        if (!s.ok) return

        // 4. qualidade máxima de verdade
        etapas += qualidade(ctx, v, preferida ?: v.url, s)
    }

    /** Qualidade máxima: vídeo em partes → a maior variante; arquivo → confere se não há fonte maior que a usada. */
    private fun qualidade(ctx: Context, v: VideoAula, usada: String, s: Sondagem): Etapa {
        if (s.alturaMax > 0) return Etapa("Qualidade máxima", Estado.OK,
            "${s.alturaMax}p" + if (s.qualidades > 1) " (a maior de ${s.qualidades} qualidades)" else "")
        // Estratégia: várias fontes em arquivo — a usada tem que ser a maior (o caso dos 360p)
        val arquivos = v.fontes.filter { !CursoApi.ehHls(it.second) }.take(4)
        if (arquivos.size >= 2) {
            val medidas = arquivos.map { (r, u) -> Triple(r, u, runCatching { CursoApi.tamanhoRemoto(ctx, u) }.getOrDefault(0L)) }
            val maior = medidas.maxByOrNull { it.third }
            val daUsada = medidas.firstOrNull { it.second == usada }?.third ?: s.bytes
            val texto = medidas.filter { it.third > 0 }.joinToString(" · ") { "${it.first} ${HlsCliente.tamanhoTexto(it.third)}" }
            if (maior != null && maior.third > 0 && daUsada > 0 && maior.third > daUsada * 115 / 100)
                return Etapa("Qualidade máxima", Estado.AVISO,
                    "Existe uma versão maior (\"${maior.first}\", ${HlsCliente.tamanhoTexto(maior.third)}) que a usada (${HlsCliente.tamanhoTexto(daUsada)}).",
                    "Me mande o relatório: o app pode estar escolhendo uma qualidade menor neste site.")
            if (texto.isNotEmpty()) return Etapa("Qualidade máxima", Estado.OK, "Usando a maior: $texto")
        }
        val taxa = if (s.bytes > 0 && v.duracao > 0) s.bytes * 8.0 / v.duracao / 1_000_000 else 0.0
        val rotulo = v.fontes.firstOrNull { it.second == usada }?.first?.takeIf { it.endsWith("p") }
        val partes = listOfNotNull(rotulo, s.bytes.takeIf { it > 0 }?.let { HlsCliente.tamanhoTexto(it) },
            taxa.takeIf { it > 0 }?.let { String.format(Locale("pt", "BR"), "≈ %.1f Mbps", it) })
        return Etapa("Qualidade máxima", Estado.OK, if (partes.isEmpty()) "A maior que o site oferece" else partes.joinToString(" · "))
    }

    // ------------------------------------------------------------ sondar um endereço de vídeo

    /** O que a sondagem achou: se abre, o tipo, a maior altura (vídeo em partes) e o tamanho. */
    class Sondagem(val ok: Boolean, val detalhe: String, val dica: String? = null,
                   val alturaMax: Int = 0, val qualidades: Int = 0, val bytes: Long = -1)

    /**
     * Abre o endereço como o player: lista HLS → segue a melhor variante até um pedaço do vídeo;
     * arquivo → lê o começo e confere que é vídeo. Lê só o começo (no máximo 64 KB).
     */
    internal fun sondar(ctx: Context, url: String, cab: Map<String, String>, prof: Int): Sondagem {
        if (prof > 4) return Sondagem(false, "Redirecionamentos demais entre listas de vídeo.")
        if (url.startsWith("data:")) return sondarLista(ctx, lerData(url) ?: return Sondagem(false, "Lista do vídeo inválida."), null, prof)
        if (url.startsWith("file:") || url.startsWith("content:")) return Sondagem(true, "Arquivo no celular")
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000; c.readTimeout = 20_000
            c.instanceFollowRedirects = true
            cab.forEach { (k, v) -> c.setRequestProperty(k, v) }
            c.setRequestProperty("Range", "bytes=0-65535")
            val code = c.responseCode
            when (code) {
                401, 403 -> return Sondagem(false, "O servidor recusou o vídeo (HTTP $code).",
                    "Pode ser login vencido ou link expirado: abra o site na aba Site, entre e teste de novo.")
                404, 410 -> return Sondagem(false, "O vídeo não foi encontrado no servidor (HTTP $code).", DICA_RELATORIO)
                in 500..599 -> return Sondagem(false, "O servidor do vídeo está com erro (HTTP $code).", "Teste de novo daqui a pouco.")
            }
            if (code !in 200..299) return Sondagem(false, "Resposta inesperada do servidor (HTTP $code).", DICA_RELATORIO)
            val corpo = c.inputStream.use { inp ->
                val buf = java.io.ByteArrayOutputStream(); val b = ByteArray(8192); var n = 0
                while (buf.size() < 65536) { n = inp.read(b); if (n < 0) break; buf.write(b, 0, n) }
                buf.toByteArray()
            }
            val total = c.getHeaderField("Content-Range")?.substringAfterLast('/')?.trim()?.toLongOrNull()
                ?: c.contentLengthLong.takeIf { code == 200 } ?: -1L
            val texto = String(corpo, 0, minOf(corpo.size, 65536), Charsets.UTF_8)
            if (texto.trimStart('\uFEFF', ' ', '\n', '\r').startsWith("#EXTM3U")) return sondarLista(ctx, texto, c.url.toString(), prof)
            val tipo = tipoDoArquivo(corpo, c.contentType)
                ?: return if (texto.trimStart().startsWith("<")) Sondagem(false, "O servidor devolveu uma página em vez do vídeo.",
                    "Pode ser login vencido: abra o site na aba Site, entre e teste de novo.")
                else Sondagem(false, "O conteúdo não parece um vídeo (${c.contentType ?: "tipo desconhecido"}).", DICA_RELATORIO)
            return Sondagem(true, "$tipo · abriu" + if (total > 0) " · ${HlsCliente.tamanhoTexto(total)}" else "", bytes = total)
        } finally { c.disconnect() }
    }

    /** Lista HLS: a mestra escolhe a maior variante; a de mídia confere o primeiro pedaço. */
    private fun sondarLista(ctx: Context, txt: String, base: String?, prof: Int): Sondagem {
        val linhas = txt.lines().map { it.trim() }
        fun abs(u: String) = if (base == null || u.startsWith("http") || u.startsWith("data:")) u else URL(URL(base), u).toString()
        if (linhas.any { it.startsWith("#EXT-X-STREAM-INF") }) {
            val vs = ArrayList<Triple<Int, Long, String>>()   // (altura, banda, endereço)
            linhas.forEachIndexed { i, l ->
                if (!l.startsWith("#EXT-X-STREAM-INF")) return@forEachIndexed
                val alt = Regex("RESOLUTION=\\d+x(\\d+)").find(l)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                val banda = Regex("(?<![-A-Z])BANDWIDTH=(\\d+)").find(l)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                linhas.drop(i + 1).firstOrNull { it.isNotEmpty() && !it.startsWith("#") }?.let { vs += Triple(alt, banda, abs(it)) }
            }
            val melhor = vs.maxWithOrNull(compareBy<Triple<Int, Long, String>> { it.first }.thenBy { it.second })
                ?: return Sondagem(false, "Lista de qualidades vazia.", DICA_RELATORIO)
            val d = AbrirVideo.destino(ctx, melhor.third)
            val s = sondar(ctx, d.url, d.cabecalhos, prof + 1)
            val alturas = vs.map { it.first }.filter { it > 0 }.distinct()
            return Sondagem(s.ok, if (s.ok) "vídeo em partes · ${s.detalhe}" else s.detalhe, s.dica,
                alturaMax = melhor.first, qualidades = maxOf(alturas.size, vs.size))
        }
        val seg = linhas.firstOrNull { it.isNotEmpty() && !it.startsWith("#") }
            ?: return Sondagem(false, "A lista do vídeo veio sem nenhum pedaço.", DICA_RELATORIO)
        val segAbs = abs(seg)
        // Focus: pedaços cifrados, abertos e decifrados pelo próprio app ao tocar
        if (Focus.ehPedaco(segAbs)) return Sondagem(true, "abriu (vídeo protegido, decifrado pelo app)")
        val cifrado = linhas.any { it.startsWith("#EXT-X-KEY") && !it.contains("METHOD=NONE") }
        val d = AbrirVideo.destino(ctx, segAbs)
        val s = sondarPedaco(d.url, d.cabecalhos, cifrado)
        return s
    }

    /** Primeiro pedaço do vídeo em partes: tem que vir (cifrado ou não). */
    private fun sondarPedaco(url: String, cab: Map<String, String>, cifrado: Boolean): Sondagem {
        if (url.startsWith("data:") || url.startsWith("file:")) return Sondagem(true, "abriu")
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000; c.readTimeout = 20_000
            cab.forEach { (k, v) -> c.setRequestProperty(k, v) }
            c.setRequestProperty("Range", "bytes=0-4095")
            val code = c.responseCode
            if (code == 401 || code == 403) return Sondagem(false, "Um pedaço do vídeo foi recusado (HTTP $code).",
                "Pode ser login vencido ou link expirado: abra o site na aba Site, entre e teste de novo.")
            if (code !in 200..299) return Sondagem(false, "Um pedaço do vídeo falhou (HTTP $code).", DICA_RELATORIO)
            val b = c.inputStream.use { inp -> val buf = ByteArray(4096); var lido = 0
                while (lido < buf.size) { val n = inp.read(buf, lido, buf.size - lido); if (n < 0) break; lido += n }
                buf.copyOf(lido) }
            if (b.isEmpty()) return Sondagem(false, "Um pedaço do vídeo veio vazio.", DICA_RELATORIO)
            if (!cifrado && tipoDoArquivo(b, c.contentType) == null && String(b, 0, minOf(b.size, 64)).trimStart().startsWith("<"))
                return Sondagem(false, "O servidor devolveu uma página em vez do vídeo.", "Pode ser login vencido: abra o site na aba Site e entre de novo.")
            return Sondagem(true, "abriu" + if (cifrado) " (cifrado, como deve ser)" else "")
        } finally { c.disconnect() }
    }

    /** "data:…;base64,…" (lista montada pelo app) → texto. */
    private fun lerData(u: String): String? = runCatching {
        val cabeca = u.substringBefore(',')
        val corpo = u.substringAfter(',')
        if (cabeca.endsWith(";base64")) String(Base64.decode(corpo, Base64.DEFAULT), Charsets.UTF_8)
        else java.net.URLDecoder.decode(corpo, "UTF-8")
    }.getOrNull()

    /** Reconhece o começo de um arquivo de vídeo; null se não parece vídeo. */
    internal fun tipoDoArquivo(b: ByteArray, contentType: String?): String? {
        fun asc(i: Int, s: String) = b.size >= i + s.length && String(b, i, s.length, Charsets.ISO_8859_1) == s
        return when {
            asc(4, "ftyp") -> "MP4"
            asc(4, "styp") || asc(4, "moof") || asc(4, "sidx") -> "MP4 em partes"
            b.size >= 189 && b[0] == 0x47.toByte() && b[188] == 0x47.toByte() -> "TS"
            b.isNotEmpty() && b[0] == 0x47.toByte() && b.size < 189 -> "TS"
            asc(0, "ID3") -> "áudio/vídeo"
            b.size >= 4 && b[0] == 0x1A.toByte() && b[1] == 0x45.toByte() && b[2] == 0xDF.toByte() && b[3] == 0xA3.toByte() -> "WebM"
            contentType?.startsWith("video/") == true -> "vídeo"
            else -> null
        }
    }

    // ------------------------------------------------------------ contas

    private fun testarContaVk(ctx: Context): List<Etapa> = try {
        val r = Vk.chamar(ctx, "users.get", emptyMap(), insistir = 2, anotar = false)
        val ok = (r.opt("response") as? JSONArray)?.length()?.let { it > 0 } == true
        listOf(if (ok) Etapa("Login", Estado.OK, "Conectado (login válido)")
        else Etapa("Login", Estado.FALHA, "O VK não confirmou a conta.", "Abra o VK Vídeo na aba Site e entre de novo."))
    } catch (e: Throwable) { listOf(falha("Login", e, "VK Vídeo")) }

    private fun testarVkPlaylists(ctx: Context): List<Etapa> {
        val r = Vk.reconhecer(ctx, forcar = true)
        return if (r != null) listOf(Etapa("Reconhecer a conta", Estado.OK, "Conta reconhecida: as playlists já aparecem em Playlists."))
        else listOf(Etapa("Reconhecer a conta", Estado.FALHA, "Não reconheci a sua conta: ${Vk.motivoSemConta ?: "o VK não confirmou o login"}.",
            "Abra o VK Vídeo na aba Site, entre na sua conta e teste de novo."))
    }

    private fun testarOkAlbuns(ctx: Context): List<Etapa> {
        val r = Ok.reconhecer(ctx, registrar = true, forcar = true)
        return if (r != null) listOf(Etapa("Reconhecer a conta", Estado.OK, "Conta reconhecida: os álbuns já aparecem em Playlists."))
        else listOf(Etapa("Reconhecer a conta", Estado.FALHA, "Não reconheci a sua conta: ${Ok.motivoSemConta ?: "o OK.ru não confirmou o login"}.",
            "Abra o OK.ru na aba Site, entre na sua conta e teste de novo."))
    }

    private fun testarContaOk(ctx: Context): List<Etapa> = try {
        val n = Ok.albuns(ctx).size
        listOf(Etapa("Login", Estado.OK, "Conectado · $n álbu${if (n == 1) "m" else "ns"}"))
    } catch (e: Throwable) { listOf(falha("Login", e, "OK.ru")) }

    private fun testarContaPcloud(ctx: Context): List<Etapa> = try {
        val r = Pcloud.api(ctx, "userinfo")
        val livre = r.optLong("quota") - r.optLong("usedquota")
        val pouco = r.has("quota") && livre < 1L shl 30
        listOf(Etapa("Login", Estado.OK, "Conectado"),
            if (!r.has("quota")) Etapa("Espaço", Estado.PULADO, "O pCloud não informou o espaço.")
            else Etapa("Espaço", if (pouco) Estado.AVISO else Estado.OK, "${HlsCliente.tamanhoTexto(livre).ifEmpty { "0 MB" }} livres",
                if (pouco) "Pouco espaço no pCloud: as próximas cópias podem falhar." else null))
    } catch (e: Throwable) { listOf(falha("Login", e, "pCloud")) }

    // ------------------------------------------------------------ celular

    private fun testarAparelho(ctx: Context): List<Etapa> {
        val livre = runCatching { android.os.StatFs(ctx.filesDir.path).availableBytes }.getOrDefault(-1L)
        val espaco = when {
            livre < 0 -> Etapa("Espaço livre", Estado.PULADO, "Não consegui ler o espaço livre.")
            livre < 500L * 1048576 -> Etapa("Espaço livre", Estado.FALHA, "${HlsCliente.tamanhoTexto(livre).ifEmpty { "0 MB" }} livres",
                "Quase sem espaço: os downloads vão falhar. Apague vídeos já assistidos em Meus downloads.")
            livre < 2L * 1073741824 -> Etapa("Espaço livre", Estado.AVISO, "${HlsCliente.tamanhoTexto(livre)} livres",
                "Pouco espaço: dá para poucas aulas. Considere liberar espaço.")
            else -> Etapa("Espaço livre", Estado.OK, "${HlsCliente.tamanhoTexto(livre)} livres")
        }
        val itens = Downloads.lista(ctx)
        val falhos = itens.count { it.status == Downloads.FALHOU }
        val esperando = itens.count { it.status == Downloads.AGUARDANDO_WIFI }
        val envios = itens.count { it.vk == "falhou" || it.ok == "falhou" || it.nuvem == "falhou" }
        val baixar = Etapa("Downloads", if (falhos > 0 || envios > 0) Estado.AVISO else Estado.OK,
            listOfNotNull(
                if (falhos > 0) "$falhos com falha" else null,
                if (envios > 0) "$envios envio${if (envios == 1) "" else "s"} com falha" else null,
                if (esperando > 0) "$esperando esperando o Wi-Fi" else null
            ).joinToString(" · ").ifEmpty { "Nenhum com problema" },
            if (falhos > 0 || envios > 0) "Abra Meus downloads e toque em \"Tentar de novo\" nos que falharam." else null)
        return listOfNotNull(espaco, baixar, navegador(ctx), paginas(ctx), errosDaPagina(ctx))
    }

    /** Navegador interno (o que mostra a aba Site): qual app faz esse papel, se é antigo e o Modo compatível. */
    private fun navegador(ctx: Context): Etapa {
        val pacote = runCatching { if (android.os.Build.VERSION.SDK_INT >= 26) android.webkit.WebView.getCurrentWebViewPackage() else null }.getOrNull()
        val ua = runCatching { android.webkit.WebSettings.getDefaultUserAgent(ctx) }.getOrDefault("")
        val versao = pacote?.versionName ?: Regex("Chrome/([\\d.]+)").find(ua)?.groupValues?.get(1)
        val maior = versao?.substringBefore('.')?.toIntOrNull() ?: 0
        val doFabricante = pacote?.packageName == "com.android.webview"
        val app = when (pacote?.packageName) {
            "com.android.chrome" -> "Google Chrome"
            "com.android.webview" -> "WebView do fabricante"
            "com.google.android.webview", null -> "Android System WebView"
            else -> pacote.packageName
        }
        val abi = android.os.Build.SUPPORTED_ABIS.firstOrNull()?.let { if (it.contains("64")) "64 bits" else "32 bits" }
        val texto = "$app ${versao ?: "(versão desconhecida)"} · Android ${android.os.Build.VERSION.RELEASE}" + (abi?.let { " · celular de $it" } ?: "")
        if (maior == 0) return Etapa("Navegador interno", Estado.PULADO, texto)
        if (!CompatSite.precisa(ctx)) return Etapa("Navegador interno", Estado.OK, texto)
        val compat = CompatSite.ligado(ctx)
        val travado = if (doFabricante) " — o fabricante não deixa atualizar" else " (antigo)"
        val fora = CompatSite.sitesFora(ctx)
        val pm = ctx.getSharedPreferences("navegador_moderno", android.content.Context.MODE_PRIVATE)
        val sinc = pm.getLong("sinc_em", 0L)
        val login = if (sinc > 0) " · login do navegador moderno passado ao app ${quandoTexto(sinc)}" +
            (pm.getString("sinc_sites", null)?.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: "") +
            (if (pm.contains("espiao_ok")) " · leitura das páginas: " + (if (pm.getBoolean("espiao_ok", false)) "ok" else "bloqueada em ${pm.getString("espiao_site", "")}") else "")
            else " · login do navegador moderno: ainda nada passado ao app"
        val robos = if (pm.getBoolean("robos_limpos", false)) " (sem os cookies de proteção contra robôs" +
            (pm.getInt("robos_limpos_n", 0).takeIf { it > 0 }?.let { "; $it copiados antes foram apagados" } ?: "") + ")" else ""
        val ponteTxt = pm.getString("ext_estado", null)?.let { est ->
            val con = pm.getLong("ext_conectou_em", 0L)
            " · ponte do login: $est, " + (if (con > 0) "conectada ${quandoTexto(con)}, ${pm.getInt("ext_msgs", 0)} mensagens" else "ainda não conectou") +
                (pm.getString("ext_falhas", null)?.takeIf { it.isNotBlank() }?.let { " (falhou: $it)" } ?: "") +
                (pm.getString("ext_aviso", null)?.takeIf { it.isNotBlank() }?.let { " (aviso: $it)" } ?: "")
        } ?: ""
        val erroNav = pm.getString("nav_erro", null)?.takeIf { System.currentTimeMillis() - pm.getLong("nav_erro_em", 0L) < 86_400_000L }
            ?.let { " · última página que não abriu no navegador moderno (${quandoTexto(pm.getLong("nav_erro_em", 0L))}): $it" } ?: ""
        val moderno = if (NavegadorModerno.disponivel(ctx)) " · Navegador moderno embutido: " + (if (NavegadorModerno.naAba(ctx)) "em uso na aba Site" else "disponível") + ponteTxt + login + robos + erroNav +
            NavegadorModerno.paginasCurso(ctx).takeIf { it.isNotEmpty() }?.let { " · últimas páginas de curso: " + it.joinToString("; ") }.orEmpty() +
            (" · conferência das páginas: ${NavegadorModerno.numero(ctx, "diag_trocas")} trocas de endereço, " +
                "${NavegadorModerno.numero(ctx, "diag_carregadas")} páginas carregadas, ${NavegadorModerno.numero(ctx, "diag_conferencias")} conferidas, " +
                "${NavegadorModerno.numero(ctx, "diag_canceladas")} canceladas (página já trocada)" +
                (pm.getInt("diag_sem_ouvinte", 0).takeIf { it > 0 }?.let { ", $it sem a tela principal escutando" } ?: "") +
                (pm.getString("diag_ultima", null)?.let { "; última página vista: $it" } ?: "") +
                (pm.getString("diag_erro", null)?.let { "; erro: $it" } ?: ""))
            else " · Navegador moderno: só na versão compatível do app (meu-player-compat.apk)"
        return when {
            compat -> Etapa("Navegador interno", Estado.OK, "$texto$travado · Modo compatível ligado: " +
                "${CompatSite.convertidos} arquivo${if (CompatSite.convertidos == 1) "" else "s"} de visual convertido${if (CompatSite.convertidos == 1) "" else "s"} desde que o app abriu" +
                " (pedidos: ${CompatSite.pedidos}, sem cópia: ${CompatSite.semCopia}; script ${if (CompatSite.scriptNoComeco) "no começo" else "ao aparecer"} da página)" +
                (CompatSite.motivo?.let { " · última falha: $it" } ?: "") +
                (if (fora.isNotEmpty()) " · desligado em: ${fora.joinToString(", ")} (a página recarregava)" else "") + moderno)
            NavegadorModerno.disponivel(ctx) -> Etapa("Navegador interno", Estado.OK, "$texto$travado$moderno")
            doFabricante -> Etapa("Navegador interno", Estado.AVISO, "$texto$travado$moderno",
                "Para sites modernos que não abrem direito na aba Site, instale a versão compatível do app (meu-player-compat.apk).")
            else -> Etapa("Navegador interno", Estado.AVISO, "$texto$travado$moderno",
                "Atualize o \"$app\" na Play Store, ou instale a versão compatível do app (meu-player-compat.apk).")
        }
    }

    /**
     * Erros que a programação das páginas informou nas últimas 24 h, um por linha (ex.: uma função que
     * o navegador interno antigo não conhece). É o que mostra por que um site fica "girando" ou sem visual.
     */
    private fun errosDaPagina(ctx: Context): Etapa? {
        val es = FalhasPagina.recentes(ctx, 24).filter { it.tipo == FalhasPagina.PAGINA && !FalhasPagina.ehRastreador(it.servidor) }
            .distinctBy { it.servidor + it.detalhe }.take(8)
        if (es.isEmpty()) return null
        val porSite = es.groupBy { it.pagina.ifBlank { it.servidor } }
        val texto = porSite.entries.joinToString("\n") { (site, l) ->
            "$site:\n" + l.joinToString("\n") { "   – ${it.detalhe}" + if (it.servidor != site) " [${it.servidor}]" else "" }
        }
        return Etapa("Erros das páginas", Estado.AVISO, texto,
            "Se um desses sites fica girando ou sem visual, toque em \"Copiar relatório\" e me envie: estes erros mostram o que falta.")
    }

    /** O que não carregou nas páginas da aba Site nas últimas 24 h (certificado, rede…). */
    private fun paginas(ctx: Context): Etapa {
        val fs = FalhasPagina.recentes(ctx, 24)
        val cert = fs.filter { it.tipo == FalhasPagina.CERTIFICADO && !FalhasPagina.ehRastreador(it.servidor) }
        if (cert.isNotEmpty()) {
            val lista = cert.distinctBy { it.servidor }.take(4).joinToString(" · ") { "${it.servidor} (${it.detalhe})" + if (it.pagina.isNotBlank()) " em ${it.pagina}" else "" }
            return Etapa("Páginas da aba Site", Estado.AVISO, "Certificado recusado: $lista",
                "Partes dessas páginas não carregaram (ex.: o visual). Toque em \"Copiar relatório\" e me envie.")
        }
        val outras = fs.filter { it.tipo == FalhasPagina.ERRO && !FalhasPagina.ehRastreador(it.servidor) }.distinctBy { it.servidor }
        return Etapa("Páginas da aba Site", Estado.OK,
            if (outras.isEmpty()) "Nenhuma falha de carregamento nas últimas 24 h"
            else "Carregando normalmente (${outras.size} servidor${if (outras.size == 1) "" else "es"} com falhas pontuais: " +
                outras.take(4).joinToString("; ") { "${it.servidor} — ${it.detalhe}" } + ")")
    }

    // ------------------------------------------------------------ dados do curso intocados

    private fun pastaCursos(ctx: Context) = File(ctx.filesDir, "cursos")
    private fun pastaCopias(ctx: Context) = File(ctx.filesDir, "saude_copia")

    /**
     * Guarda os dados do curso, roda o teste (que pede tudo de novo ao site) e devolve tudo como
     * estava — inclusive as datas dos arquivos, que decidem quando o app atualiza sozinho. Assim um
     * site com defeito no momento do teste não estraga a lista guardada no celular.
     */
    private fun comCopia(ctx: Context, slug: String, bloco: () -> Unit) {
        if (!emTeste.add(slug)) throw Ocupado()
        try {
            val dir = File(pastaCursos(ctx), slug)
            val copia = File(pastaCopias(ctx), slug)
            copia.deleteRecursively()
            if (dir.exists()) {
                if (!copiar(dir, copia)) { copia.deleteRecursively(); throw IOException("Não consegui guardar os dados do curso antes do teste (celular sem espaço?).") }
                File(copia, MARCA_EXISTIA).writeText("1")
            } else copia.mkdirs()
            try { bloco() } finally { devolver(ctx, slug) }
        } finally { emTeste.remove(slug) }
    }

    private const val MARCA_EXISTIA = ".saude_existia"

    /** Devolve os dados guardados de um curso e apaga a cópia. */
    private fun devolver(ctx: Context, slug: String) {
        val dir = File(pastaCursos(ctx), slug)
        val copia = File(pastaCopias(ctx), slug)
        if (!copia.exists()) return
        val existia = File(copia, MARCA_EXISTIA).exists()
        dir.deleteRecursively()
        if (!existia) { copia.deleteRecursively(); return }
        // mesma pasta do app: mover é instantâneo; se não der, copia — e só apaga a cópia (com a marca)
        // depois que tudo voltou: se falhar no meio, a próxima abertura tenta de novo sem perder nada
        if (copia.renameTo(dir)) File(dir, MARCA_EXISTIA).delete()
        else if (copiar(copia, dir)) { File(dir, MARCA_EXISTIA).delete(); copia.deleteRecursively() }
    }

    /** O app fechou no meio de um teste: devolve os dados que ficaram guardados. */
    fun recuperarCopias(ctx: Context) {
        pastaCopias(ctx).listFiles()?.forEach { f -> if (f.name !in emTeste) runCatching { devolver(ctx, f.name) } }
    }

    /** Copia uma pasta inteira mantendo as datas dos arquivos; false se não conseguiu. */
    private fun copiar(de: File, para: File): Boolean = runCatching {
        de.walkTopDown().forEach { f ->
            val alvo = File(para, f.relativeTo(de).path)
            if (f.isDirectory) alvo.mkdirs()
            else { alvo.parentFile?.mkdirs(); f.copyTo(alvo, overwrite = true); alvo.setLastModified(f.lastModified()) }
        }
        true
    }.getOrDefault(false)

    // ------------------------------------------------------------ guardar e mostrar

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("saude", Context.MODE_PRIVATE)

    @Synchronized
    private fun guardar(ctx: Context, r: Resultado) {
        val todos = JSONObject(prefs(ctx).getString("resultados", "{}") ?: "{}")
        todos.put(r.chave, JSONObject()
            .put("titulo", r.titulo).put("sub", r.sub).put("quando", r.quando).put("ms", r.ms).put("slug", r.slug ?: "")
            .put("etapas", JSONArray().apply { r.etapas.forEach { e ->
                put(JSONObject().put("nome", e.nome).put("estado", e.estado.name).put("detalhe", e.detalhe).put("dica", e.dica ?: ""))
            } }))
        prefs(ctx).edit().putString("resultados", todos.toString()).apply()
    }

    /** Últimos resultados guardados, por chave do alvo. */
    fun ultimos(ctx: Context, alvos: List<Alvo>): Map<String, Resultado> = runCatching {
        val todos = JSONObject(prefs(ctx).getString("resultados", "{}") ?: "{}")
        alvos.mapNotNull { a ->
            val o = todos.optJSONObject(a.chave) ?: return@mapNotNull null
            val es = o.optJSONArray("etapas") ?: JSONArray()
            a.chave to Resultado(a.chave, a.titulo, a.sub, a.logo, (0 until es.length()).mapNotNull { i ->
                es.optJSONObject(i)?.let { e ->
                    Etapa(e.optString("nome"), runCatching { Estado.valueOf(e.optString("estado")) }.getOrDefault(Estado.PULADO),
                        e.optString("detalhe"), e.optString("dica").ifBlank { null })
                }
            }, o.optLong("quando"), o.optLong("ms"), a.slug)
        }.toMap()
    }.getOrDefault(emptyMap())

    /** Resumo de uma linha (para Ajustes): "Tudo funcionando · testado hoje às 23:10". */
    fun resumo(ctx: Context): String {
        val alvos = runCatching { alvos(ctx) }.getOrDefault(emptyList())
        val rs = ultimos(ctx, alvos).values
        if (rs.isEmpty()) return "Teste se os sites, os logins e os vídeos estão funcionando"
        val quando = rs.maxOf { it.quando }
        val prob = rs.count { it.estado == Estado.FALHA }
        val aten = rs.count { it.estado == Estado.AVISO }
        val estado = when {
            prob > 0 -> "$prob com problema"
            aten > 0 -> "$aten pedindo atenção"
            else -> "Tudo funcionando"
        }
        return "$estado · testado ${quandoTexto(quando)}"
    }

    fun quandoTexto(t: Long): String {
        if (t <= 0) return "nunca"
        val agora = java.util.Calendar.getInstance()
        val c = java.util.Calendar.getInstance().apply { timeInMillis = t }
        val hora = String.format(Locale("pt", "BR"), "%02d:%02d", c.get(java.util.Calendar.HOUR_OF_DAY), c.get(java.util.Calendar.MINUTE))
        val dias = ((agora.timeInMillis - t) / 86_400_000L).toInt()
        val mesmoDia = agora.get(java.util.Calendar.YEAR) == c.get(java.util.Calendar.YEAR) &&
            agora.get(java.util.Calendar.DAY_OF_YEAR) == c.get(java.util.Calendar.DAY_OF_YEAR)
        val ontem = java.util.Calendar.getInstance().apply { add(java.util.Calendar.DAY_OF_YEAR, -1) }
        val foiOntem = ontem.get(java.util.Calendar.YEAR) == c.get(java.util.Calendar.YEAR) &&
            ontem.get(java.util.Calendar.DAY_OF_YEAR) == c.get(java.util.Calendar.DAY_OF_YEAR)
        return when {
            mesmoDia -> "hoje às $hora"
            foiOntem -> "ontem às $hora"
            dias < 7 -> "há $dias dias"
            else -> String.format(Locale("pt", "BR"), "em %02d/%02d", c.get(java.util.Calendar.DAY_OF_MONTH), c.get(java.util.Calendar.MONTH) + 1)
        }
    }

    /** Relatório em texto (sem senhas nem links assinados) para copiar e enviar. */
    fun relatorio(ctx: Context, resultados: List<Resultado>): String = buildString {
        append("Saúde dos sites — Meu Player ${versaoApp(ctx)}\n")
        resultados.forEach { r ->
            val marca = when (r.estado) { Estado.OK -> "✅"; Estado.AVISO -> "⚠️"; Estado.FALHA -> "❌"; Estado.PULADO -> "➖" }
            append("\n$marca ${r.titulo} — ${r.sub} (${quandoTexto(r.quando)}, ${r.ms / 1000} s)\n")
            r.etapas.forEach { e ->
                val m = when (e.estado) { Estado.OK -> "ok"; Estado.AVISO -> "atenção"; Estado.FALHA -> "FALHOU"; Estado.PULADO -> "não testado" }
                append("  • ${e.nome} [$m]: ${Registro.semSegredos(e.detalhe)}\n")
            }
        }
    }
}
