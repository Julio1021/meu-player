package com.meuapp.player

import android.content.Context
import android.os.Environment
import android.os.StatFs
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

    private fun titulo(cap: CapituloCurso, e: Entrada, total: Int, variasSecoes: Boolean, curto: Boolean): String =
        tituloArquivo(cap.nome, e.ordem, total, e.secao.titulo, e.video.nome, variasSecoes, curto)

    /**
     * Nome do arquivo. Completo: capítulo, posição (01, 02…), seção e vídeo — fica em ordem na pasta.
     * Curto: só posição e vídeo ("01 - Princípios e Fontes"); com várias seções, o nome do vídeo
     * não perde o tema da seção. A posição é a do capítulo inteiro, então não se repete.
     */
    fun tituloArquivo(capitulo: String, ordem: Int, total: Int, secao: String, video: String,
                      variasSecoes: Boolean, curto: Boolean): String {
        if (curto) {
            val n = ordem.toString().padStart(2, '0')
            val nome = Nomes.curto(video, if (variasSecoes) "" else secao)
            return BaixarService.nomeSeguro("$n - $nome")
        }
        val digitos = total.toString().length.coerceAtLeast(2)
        val n = ordem.toString().padStart(digitos, '0')
        val nome = Nomes.curto(video, secao)
        val sec = if (variasSecoes) " - " + secao.trim().take(40) else ""
        return BaixarService.nomeSeguro("${capitulo.trim().take(40)} - $n$sec - $nome")
    }

    /**
     * Coloca na fila os vídeos que ainda não estão no celular nem na fila
     * (e de novo os que falharam). Devolve quantos entraram.
     */
    fun enfileirar(ctx: Context, slug: String, cap: CapituloCurso, secoes: List<Secao>, nivelPedido: String, apenas: Set<String>? = null): Int {
        // envio ao VK ligado: sempre a melhor qualidade (vale para todos os caminhos de download)
        val nivel = if (VkEnvio.exigeMelhor(ctx, slug)) Qualidade.MAX else nivelPedido
        val todas = entradas(secoes)
        val est = estados(ctx, todas.map { it.video })
        val variasSecoes = secoes.size > 1
        val curto = nomeCurto(ctx)
        val cabecalhos = JSONObject()
        val base = System.currentTimeMillis()
        var n = 0
        todas.forEach { e ->
            if (apenas != null && e.video.id !in apenas) return@forEach
            val s = est[e.video.id]
            if (s?.situacao == Situacao.BAIXADO || s?.situacao == Situacao.NA_FILA || s?.situacao == Situacao.BAIXANDO) return@forEach
            val src = link(e.video, nivel)
            val host = runCatching { java.net.URL(src).host }.getOrNull()
            if (host != null && !cabecalhos.has(host)) cabecalhos.put(host, JSONObject(CursoApi.cabecalhosPara(ctx, src) as Map<*, *>))
            val referer = when {
                Qc.eh(slug) -> "${Qc.SITE}/"
                Gran.eh(slug) -> "${Gran.SITE}/"
                Focus.eh(slug) -> "${Focus.SITE}/"
                PcloudCurso.eh(slug) -> "https://my.pcloud.com/"
                Vk.eh(slug) -> "${Vk.SITE}/"
                CursoApi.ehConcursos(slug) -> "https://www.estrategiaconcursos.com.br/"
                else -> "https://cj.estrategia.com/"
            }
            val pedido = JSONObject()
                .put("titulo", titulo(cap, e, todas.size, variasSecoes, curto))
                .put("src", src)
                .put("referer", referer)
                .put("cabecalhos", cabecalhos)
                .put("video_id", e.video.id)
                .put("playlist_slug", slug)
                .put("playlist_capitulo", cap.chapterId)
                .put("playlist_nome", cap.nome)
                .put("qualidade", when (nivel) { Qualidade.ECO -> "economica"; Qualidade.MIN -> "minima"; else -> "maxima" })
                .put("nivel", nivel)
            CursoApi.cabecalhosPara(ctx, src)["User-Agent"]?.let { pedido.put("ua", it) }
            // tenta de novo no mesmo item quando tinha falhado
            val id = BaixarService.iniciar(ctx, pedido, s?.item?.takeIf { s.situacao == Situacao.FALHOU }?.id)
            // ordem certa na tela de Downloads (do primeiro ao último)
            Downloads.alterar(ctx, id) { it.criado = base + (todas.size - e.ordem) }
            n++
        }
        return n
    }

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
