package com.meuapp.player

import android.content.Context
import android.os.Environment
import android.os.StatFs
import org.json.JSONArray
import org.json.JSONObject

/**
 * Baixar um capítulo inteiro pela playlist: cada vídeo de cada seção entra na
 * fila de downloads (um por vez), com nome em ordem e ligado ao vídeo da
 * playlist — depois a playlist toca do celular.
 */
object BaixarCapitulo {

    /** Situação de um vídeo do capítulo na fila de downloads. */
    enum class Situacao { NAO_BAIXADO, NA_FILA, BAIXANDO, BAIXADO, FALHOU }

    class Estado(val situacao: Situacao, val progresso: Int = 0, val item: Downloads.Item? = null)

    /** Um vídeo do capítulo, com a seção e a posição (para o nome do arquivo). */
    class Entrada(val secao: Secao, val video: VideoAula, val ordem: Int)

    fun entradas(secoes: List<Secao>): List<Entrada> {
        var n = 0
        return secoes.flatMap { s -> s.videos.map { v -> Entrada(s, v, ++n) } }
    }

    /** O download (mais recente) ligado a cada vídeo. */
    fun estados(ctx: Context, videos: List<VideoAula>): Map<String, Estado> {
        val lista = Downloads.lista(ctx)
        val porVideo = HashMap<String, Downloads.Item>()
        val porLink = HashMap<String, Downloads.Item>()
        lista.forEach { d ->
            val p = runCatching { JSONObject(d.pedido ?: "{}") }.getOrNull() ?: return@forEach
            p.optString("video_id").takeIf { it.isNotBlank() }?.let { porVideo.putIfAbsent(it, d) }
            p.optString("src").takeIf { it.isNotBlank() }?.let { porLink.putIfAbsent(it.substringBefore('?'), d) }
        }
        return videos.associate { v ->
            val d = porVideo[v.id] ?: listOfNotNull(v.url, v.economica, v.minima).firstNotNullOfOrNull { porLink[it.substringBefore('?')] }
            v.id to when {
                d == null -> Estado(Situacao.NAO_BAIXADO)
                d.status == Downloads.CONCLUIDO && d.uri != null -> Estado(Situacao.BAIXADO, 100, d)
                d.status == Downloads.CONCLUIDO -> Estado(Situacao.NAO_BAIXADO, 0, d)   // foi só para a nuvem / apagado
                d.status == Downloads.FALHOU || d.interrompido() -> Estado(Situacao.FALHOU, 0, d)
                d.status == Downloads.AGUARDANDO_WIFI -> Estado(Situacao.NA_FILA, d.progresso, d)
                d.progresso > 0 -> Estado(Situacao.BAIXANDO, d.progresso, d)
                else -> Estado(Situacao.NA_FILA, 0, d)
            }
        }
    }

    /**
     * Link do vídeo para baixar na qualidade [nivel] (Qualidade.MAX/ECO/MIN).
     * Prefere o arquivo .mp4 da qualidade; senão o vídeo em partes (HLS), do qual
     * o download pega a qualidade certa (ver "nivel" no pedido).
     */
    fun link(v: VideoAula, nivel: String): String {
        fun util(u: String?) = u?.takeIf { CursoApi.ehMp4(it) || CursoApi.ehHls(it) }
        return when (nivel) {
            Qualidade.ECO -> util(v.economica) ?: v.url
            Qualidade.MIN -> v.minima?.takeIf(CursoApi::ehMp4) ?: util(v.minima) ?: link(v, Qualidade.ECO)
            else -> v.url
        }
    }

    /** Dá para baixar este vídeo numa qualidade menor que a máxima? */
    fun temMenor(v: VideoAula, nivel: String): Boolean = when (nivel) {
        Qualidade.MAX -> true
        else -> link(v, nivel) != v.url || CursoApi.ehHls(v.url)
    }

    /** Tamanho aproximado em bytes (quando o site não informa, estima pela duração). */
    fun tamanho(v: VideoAula, nivel: String): Long {
        val efetivo = if (nivel != Qualidade.MAX && temMenor(v, nivel)) nivel else Qualidade.MAX
        if (efetivo == Qualidade.MAX && v.tamanho > 0) return v.tamanho
        return v.duracao * Qualidade.bytesPorSegundo(efetivo)   // ~1 Mbps (720p) / ~0,4 Mbps (480p) / ~0,16 Mbps (144p)
    }

    fun espacoLivre(): Long = runCatching {
        StatFs(Environment.getExternalStorageDirectory().path).availableBytes
    }.getOrDefault(-1L)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("player", Context.MODE_PRIVATE)

    /** Ajuste "Nome do arquivo": só número e título ("01 - Princípios e Fontes"). Ligado por padrão. */
    fun nomeCurto(ctx: Context) = prefs(ctx).getBoolean("baixar_nome_curto", true)
    fun definirNomeCurto(ctx: Context, v: Boolean) = prefs(ctx).edit().putBoolean("baixar_nome_curto", v).apply()

    /**
     * Título que só faz sentido com o capítulo/seção junto: "Parte I", "Aula 2", "Vídeo 03",
     * "Introdução", "Continuação", ou só um número.
     */
    private val GENERICO = Regex(
        "^(?:(?:parte|aula|v[ií]deo|bloco|m[oó]dulo|cap[ií]tulo|introdu[cç][aã]o|continua[cç][aã]o|encerramento)(?:\\s*[-–.:]?\\s*(?:[0-9]+|[ivxlc]{1,6}))?|[0-9]+)$",
        RegexOption.IGNORE_CASE)

    /** Junta o contexto (capítulo ou seção) a um título genérico; senão, fica só o título. */
    fun comContexto(nome: String, contexto: String): String {
        val n = nome.trim(); val c = contexto.trim()
        if (c.isBlank() || !GENERICO.matches(n) || n.contains(c, ignoreCase = true)) return n
        return "${c.take(60)} - $n"
    }

    /** Dígitos do número: 2 até 99 vídeos, 3 a partir de 100 (para ordenar certo na pasta e no VK). */
    fun digitos(total: Int) = total.toString().length.coerceAtLeast(2)

    /**
     * Nome do arquivo. Completo: capítulo, posição (01, 02…), seção e vídeo — fica em ordem na pasta.
     * Curto: só posição e vídeo ("01 - Princípios e Fontes"); com várias seções, o nome do vídeo
     * não perde o tema da seção, e um título genérico ("Parte I") ganha o capítulo/seção junto.
     * A posição é a do capítulo inteiro, então não se repete.
     */
    fun tituloArquivo(capitulo: String, ordem: Int, total: Int, secao: String, video: String,
                      variasSecoes: Boolean, curto: Boolean): String {
        val n = ordem.toString().padStart(digitos(total), '0')
        if (curto) {
            val nome = comContexto(Nomes.curto(video, if (variasSecoes) "" else secao), if (variasSecoes) secao else capitulo)
            return BaixarService.nomeSeguro("$n - $nome")
        }
        val nome = Nomes.curto(video, secao)
        val sec = if (variasSecoes) " - " + secao.trim().take(40) else ""
        return BaixarService.nomeSeguro("${capitulo.trim().take(40)} - $n$sec - $nome")
    }

    /** Um vídeo a pôr na fila: de qual capítulo, a posição (para a ordem na tela) e o nome do arquivo. */
    class Pedido(val cap: CapituloCurso, val video: VideoAula, val ordem: Int, val total: Int, val titulo: String)

    /**
     * Coloca na fila os vídeos que ainda não estão no celular nem na fila
     * (e de novo os que falharam). Devolve quantos entraram.
     */
    fun enfileirar(ctx: Context, slug: String, cap: CapituloCurso, secoes: List<Secao>, nivelPedido: String, apenas: Set<String>? = null,
                   pelosDados: Boolean = false): Int {
        val todas = entradas(secoes)
        val variasSecoes = secoes.size > 1
        val curto = nomeCurto(ctx)
        val pedidos = todas.filter { apenas == null || it.video.id in apenas }.map { e ->
            Pedido(cap, e.video, e.ordem, todas.size, tituloArquivo(cap.nome, e.ordem, todas.size, e.secao.titulo, e.video.nome, variasSecoes, curto))
        }
        return enfileirarPedidos(ctx, slug, pedidos, nivelPedido, pelosDados)
    }

    /**
     * A matéria inteira (vários capítulos), numerada em sequência do primeiro ao último vídeo:
     * "01 - Apresentação da Disciplina", "02 - Princípios", "03 - Empregado | Empregador - Parte I"…
     * O número é a posição do vídeo na matéria — baixando de novo depois, não muda nem repete.
     */
    fun pedidosMateria(caps: List<Pair<CapituloCurso, List<Secao>>>): List<Pedido> {
        val total = caps.sumOf { (_, ss) -> ss.sumOf { it.videos.size } }
        var n = 0
        return caps.flatMap { (cap, ss) ->
            val variasSecoes = ss.size > 1
            ss.flatMap { sec ->
                sec.videos.map { v ->
                    n++
                    val base = Nomes.curto(v.nome, if (variasSecoes) "" else sec.titulo)
                    // título genérico: junta o capítulo (e a seção, se o capítulo tem várias)
                    val ctxNome = if (variasSecoes && !sec.titulo.equals(cap.nome, true)) "${cap.nome.trim()} - ${sec.titulo.trim()}" else cap.nome
                    val nome = comContexto(base, ctxNome)
                    Pedido(cap, v, n, total, BaixarService.nomeSeguro("${n.toString().padStart(digitos(total), '0')} - $nome"))
                }
            }
        }
    }

    /** [pelosDados]: baixar agora mesmo nos dados móveis ("Baixar só no Wi-Fi" ligado). */
    fun enfileirarPedidos(ctx: Context, slug: String, pedidos: List<Pedido>, nivelPedido: String, pelosDados: Boolean = false): Int {
        // envio ao VK ligado: sempre a melhor qualidade (vale para todos os caminhos de download)
        val nivel = if (VkEnvio.exigeMelhor(ctx, slug) || OkEnvio.exigeMelhor(ctx, slug)) Qualidade.MAX else nivelPedido
        val est = estados(ctx, pedidos.map { it.video })
        val cabecalhos = JSONObject()
        val base = System.currentTimeMillis()
        val referer = when {
            Qc.eh(slug) -> "${Qc.SITE}/"
            Gran.eh(slug) -> "${Gran.SITE}/"
            Focus.eh(slug) -> "${Focus.SITE}/"
            Direcao.eh(slug) -> "${Direcao.SITE}/"
            PcloudCurso.eh(slug) -> "https://my.pcloud.com/"
            Vk.eh(slug) -> "${Vk.SITE}/"
            Ok.eh(slug) -> "${Ok.SITE}/"
            CursoApi.ehConcursos(slug) -> "https://www.estrategiaconcursos.com.br/"
            CursoApi.ehVest(slug) -> "${CursoApi.SITE_VEST}/"
            else -> "${CursoApi.SITE_CJ}/"
        }
        var n = 0
        pedidos.forEach { e ->
            val s = est[e.video.id]
            // já esperando o Wi-Fi e agora pediu pelos dados: libera esse mesmo
            if (pelosDados && s?.item?.status == Downloads.AGUARDANDO_WIFI) { n += SoWifi.liberarAgora(ctx, listOfNotNull(s.item)); return@forEach }
            if (s?.situacao == Situacao.BAIXADO || s?.situacao == Situacao.NA_FILA || s?.situacao == Situacao.BAIXANDO) return@forEach
            var src = link(e.video, nivel)
            // máxima no Estratégia: a fonte que já se mostrou maior neste curso (conferida no player)
            val preferida = if (nivel == Qualidade.MAX && e.video.fontes.size > 1) PlaylistAtual.fontePreferida(ctx, slug) else null
            if (preferida != null) e.video.fontes.firstOrNull { it.first == preferida }?.second?.let { src = it }
            val host = runCatching { java.net.URL(src).host }.getOrNull()
            if (host != null && !cabecalhos.has(host)) cabecalhos.put(host, JSONObject(CursoApi.cabecalhosPara(ctx, src) as Map<*, *>))
            val pedido = JSONObject()
                .put("titulo", e.titulo)
                .put("src", src)
                .put("referer", referer)
                .put("cabecalhos", cabecalhos)
                .put("video_id", e.video.id)
                .put("playlist_slug", slug)
                .put("playlist_capitulo", e.cap.chapterId)
                .put("playlist_nome", e.cap.nome)
                .put("qualidade", when (nivel) { Qualidade.ECO -> "economica"; Qualidade.MIN -> "minima"; else -> "maxima" })
                .put("nivel", nivel)
            if (nivel == Qualidade.MAX && e.video.fontes.size > 1) {
                pedido.put("fontes", JSONArray().apply { e.video.fontes.forEach { (r, u) -> put(JSONArray().put(r).put(u)) } })
                if (preferida != null) pedido.put("fonte_aprendida", preferida)
            }
            CursoApi.cabecalhosPara(ctx, src)["User-Agent"]?.let { pedido.put("ua", it) }
            if (pelosDados) pedido.put("dados", true)
            // tenta de novo no mesmo item quando tinha falhado
            val id = BaixarService.iniciar(ctx, pedido, s?.item?.takeIf { s.situacao == Situacao.FALHOU }?.id)
            // ordem certa na tela de Downloads (do primeiro ao último)
            Downloads.alterar(ctx, id) { it.criado = base + (e.total - e.ordem) }
            n++
        }
        return n
    }

    /** Texto para as telas de baixar quando estiver nos dados móveis com "Baixar só no Wi-Fi" ligado. */
    fun avisoDados(ctx: Context): String? = if (SoWifi.perguntar(ctx))
        "Você está nos dados móveis: os vídeos entram na fila e baixam quando conectar no Wi-Fi " +
            "(também com o app fechado). Para baixar já, toque em \"Agora pelos dados\"." else null

    /** Cancela os downloads deste capítulo que ainda não terminaram. */
    fun cancelar(ctx: Context, videos: List<VideoAula>): Int {
        var n = 0
        estados(ctx, videos).values.forEach { s ->
            val d = s.item ?: return@forEach
            if (s.situacao == Situacao.NA_FILA || s.situacao == Situacao.BAIXANDO) {
                BaixarService.cancelar(d.id)
                if (d.id !in BaixarService.ativos) Downloads.remover(ctx, d.id)
                n++
            }
        }
        return n
    }
}
