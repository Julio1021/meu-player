package com.meuapp.player

import android.content.Context
import java.io.IOException

/**
 * YouTube dentro das Playlists, como um "curso": cada playlist guardada na aba
 * YouTube vira um capítulo (mesmos dados, mesmo progresso "yt:<vídeo>").
 * Com o login da aba Site, as playlists da conta entram sozinhas ao atualizar.
 * Os vídeos tocam no player do YouTube do app (YtPlayerActivity).
 */
object YtSite {
    const val SLUG = "yt-minhas"
    const val SITE = "https://m.youtube.com"

    fun eh(slug: String) = slug.startsWith("yt-")
    fun chaveVideo(id: String) = YouTube.chave(id)            // "yt:<id>"
    fun idVideo(chave: String) = chave.removePrefix("yt:")

    /**
     * Arquivo-resumo das playlists (o app usa a data dele para saber se a lista mudou):
     * regravado quando muda algo na aba YouTube ou ao atualizar.
     */
    private fun sincronizarArquivo(ctx: Context, forcar: Boolean = false) {
        val f = java.io.File(java.io.File(java.io.File(ctx.filesDir, "cursos"), SLUG).apply { mkdirs() }, "indice.json")
        val txt = org.json.JSONArray().apply {
            YouTube.lista(ctx).forEach { p -> put(org.json.JSONObject().put("id", p.id).put("t", p.nome).put("n", p.videos.size).put("d", p.duracaoTotal)) }
        }.toString()
        if (forcar || !f.exists() || runCatching { f.readText() }.getOrNull() != txt) runCatching { f.writeText(txt); f.setLastModified(System.currentTimeMillis()) }
    }

    /** Põe o YouTube em "Meus cursos" quando há playlists (ou login) e ainda não está lá. */
    fun garantir(ctx: Context) {
        sincronizarArquivo(ctx)
        if (CursoApi.cursos(ctx).any { it.first == SLUG }) return
        if (YouTube.lista(ctx).isNotEmpty()) {
            val atual = CursoApi.cursoAtual(ctx)
            CursoApi.registrarCurso(ctx, SLUG, "YouTube")
            // não rouba a seleção de quem já usa outro curso
            atual?.let { CursoApi.selecionar(ctx, it) }
        }
    }

    private fun secaoDe(p: YtPlaylist) = Secao(p.id, "Vídeos", p.videos.map { v ->
        VideoAula(chaveVideo(v.id), v.titulo, "https://www.youtube.com/watch?v=${v.id}", v.duracao, 0L, null)
    })

    fun indice(ctx: Context, slug: String, atualizar: Boolean): IndiceCurso {
        if (atualizar && YouTube.logado()) {
            // playlists novas da conta entram no fim (as que já estão ficam como estão)
            val minhas = YouTube.minhasPlaylists()
            val ja = YouTube.lista(ctx).map { it.id }.toSet()
            minhas.filter { it.first !in ja }.forEach { (id, nome) ->
                runCatching { YouTube.buscar(id) }.getOrNull()?.let { p ->
                    p.nome = p.nome.takeIf { it.isNotBlank() && it != "Playlist do YouTube" } ?: nome
                    YouTube.atualizar(ctx, p)
                }
            }
        }
        sincronizarArquivo(ctx, forcar = atualizar)
        val ls = YouTube.lista(ctx)
        if (ls.isEmpty() && atualizar && !YouTube.logado())
            throw SemLogin("Entre no YouTube pela aba Site (ou adicione uma playlist na aba YouTube).")
        val caps = ls.mapIndexed { i, p ->
            // resumo pronto para o progresso aparecer sem abrir cada playlist
            CursoApi.salvarResumo(ctx, slug, p.id, listOf(secaoDe(p)))
            val n = p.videos.size
            CapituloCurso(p.id, p.nome, i, listOf(p.id to "Vídeos"), setOf(p.id), emptyMap(), p.duracaoTotal,
                "$n ${if (n == 1) "vídeo" else "vídeos"}")
        }
        CursoApi.registrarCurso(ctx, slug, "YouTube")
        return IndiceCurso(slug, "minhas", "YouTube", caps)
    }

    fun secoes(ctx: Context, slug: String, cap: CapituloCurso, rede: Boolean, atualizar: Boolean, log: StringBuilder): List<Secao> {
        var p = YouTube.de(ctx, cap.chapterId) ?: return emptyList()
        if (rede && atualizar) {
            try {
                val novo = YouTube.buscar(p.id)
                novo.nome = p.nome   // mantém o nome que já estava
                YouTube.atualizar(ctx, novo)
                p = novo
            } catch (e: Exception) {
                log.append("YouTube: ${e.message}\n")
                if (p.videos.isEmpty()) throw IOException(e.message)
            }
        }
        log.append("YouTube · ${p.nome} · ${p.videos.size} vídeos\n")
        return if (p.videos.isEmpty()) emptyList() else listOf(secaoDe(p))
    }
}
