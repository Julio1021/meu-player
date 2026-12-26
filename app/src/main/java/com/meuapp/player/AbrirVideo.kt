package com.meuapp.player

import android.content.Context
import android.net.Uri

/**
 * Para onde o player vai buscar um vídeo e com quais cabeçalhos: troca os endereços fixos do app
 * (VK, OK.ru, Gran, Direção, Focus, pCloud) pelo link atual e põe o login de cada site.
 * É a mesma regra para o player e para a Saúde dos sites (que testa abrir o vídeo como o player abre).
 */
object AbrirVideo {

    /** Endereço final e cabeçalhos a acrescentar (vazio = nenhum). */
    class Destino(val url: String, val cabecalhos: Map<String, String> = emptyMap())

    /**
     * [slug]/[aula] só para o Estratégia Concursos renovar o link (padrão: a playlist que está tocando).
     */
    fun destino(ctx: Context, u: String, slug: String? = null, aula: String? = null): Destino =
        // o login do Estratégia é o do site do curso que está tocando (ou sendo testado)
        CursoApi.comCurso(slug ?: PlaylistAtual.slug) { achar(ctx, u, slug, aula) }

    private fun achar(ctx: Context, u: String, slug: String?, aula: String?): Destino {
        if (!u.startsWith("http")) return Destino(u)
        val host = Uri.parse(u).host ?: ""
        return when {
            // VK Vídeo: endereço fixo do app → link atual do vídeo (vence e vale só para o IP atual)
            // OK.ru: endereço fixo do app → link atual do arquivo (vence e vale só para o IP atual)
            Ok.ehPseudo(u) -> Destino(Ok.resolver(ctx, u), Ok.cabecalhos(ctx))
            Vk.ehPseudo(u) -> Destino(Vk.resolver(ctx, u), Vk.cabecalhos(ctx))
            Vk.ehHostVideo(host) -> Destino(u, Vk.cabecalhos(ctx))
            // Gran Cursos: endereço fixo do app → link atual do .mp4 (renovado se vencer)
            Gran.ehPseudo(u) -> Gran.resolver(ctx, u).let { f -> Destino(f, CursoApi.cabecalhosPara(ctx, f)) }
            // Focus Concursos: endereço fixo do app → lista HLS do Panda com endereços completos
            Focus.ehLista(u) -> Destino(Focus.mediaParaPlayer(ctx, u))
            Focus.ehPedaco(u) -> Destino(u)   // aberto e decifrado pela FocusFonte
            Focus.ehPseudo(u) -> Destino(Focus.listaParaPlayer(ctx, u))
            Focus.ehHostVideo(host) -> Destino(u, Focus.cabecalhos(ctx, u))
            // Direção Concursos: endereço fixo do app → link atual do vídeo (aula com cadeado não toca)
            Direcao.ehPseudo(u) -> Direcao.resolver(ctx, u).let { f -> Destino(f, Direcao.cabecalhos(ctx, f)) }
            Direcao.ehHost(host) -> Destino(u, Direcao.cabecalhos(ctx, u))
            // pCloud: endereço fixo do app → link atual do arquivo (o do pCloud vence em horas)
            PcloudCurso.ehLista(u) -> Destino(PcloudCurso.listaParaPlayer(ctx, u))
            PcloudCurso.ehPseudo(u) -> Destino(PcloudCurso.resolver(ctx, u))
            // TeraBox: endereço fixo do app → lista de partes do vídeo, pedida na hora (os links vencem)
            Terabox.ehOriginal(u) -> Terabox.originalParaPlayer(ctx, u).let { f -> Destino(f, Terabox.cabecalhosVideo(ctx, f)) }
            Terabox.ehPseudo(u) -> Destino(Terabox.listaParaPlayer(ctx, u))
            Terabox.ehHostVideo(host) -> Destino(u, Terabox.cabecalhosVideo(ctx, u))
            host.endsWith("grancursosonline.com.br") -> Destino(u, CursoApi.cabecalhosPara(ctx, u))
            // Concursos: link assinado que vence; renova se preciso (sem login no arquivo)
            u.contains("cdn.estrategiaconcursos.com.br") -> Destino(runCatching {
                CursoApi.renovarLink(ctx, slug ?: PlaylistAtual.slug, aula ?: PlaylistAtual.chapterId, u)
            }.getOrDefault(u))
            // o link "materiais/sign" leva o login e devolve o arquivo; o arquivo vai sem o login
            u.contains("/materiais/sign/") -> {
                val f = CursoApi.enderecoFinal(ctx, u)
                if (f == u) Destino(u, CursoApi.cabecalhosPara(ctx, u)) else Destino(f)
            }
            host.endsWith("estrategia.com") || host.endsWith("grupoq.io") || host.endsWith("qconcursos.com") ->
                Destino(u, CursoApi.cabecalhosPara(ctx, u))
            else -> Destino(u)
        }
    }
}
