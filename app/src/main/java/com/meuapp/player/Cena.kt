package com.meuapp.player

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.LruCache
import java.io.File
import java.util.concurrent.Executors

/**
 * Cena de um vídeo da playlist no ponto onde você parou (para o cartão
 * "Continuar assistindo"). Lida do arquivo baixado ou da versão menor do
 * vídeo na internet, e guardada para não buscar de novo.
 */
object Cena {
    private val memoria = LruCache<String, Bitmap>(6)
    private val fila = Executors.newSingleThreadExecutor()

    private fun pasta(ctx: Context) = File(ctx.filesDir, "cenas").apply { mkdirs() }
    private fun seguro(s: String) = s.replace(Regex("[^A-Za-z0-9_-]"), "_").take(80)

    /** Chama [pronto] (em segundo plano) com a cena, ou null se não deu para ler. */
    fun carregar(ctx: Context, slug: String, capitulo: String, v: VideoAula, posicaoMs: Long, pronto: (Bitmap?) -> Unit) {
        val app = ctx.applicationContext
        // uma cena por minuto do vídeo: muda quando você avança na aula
        val chave = "${seguro(v.id)}_${posicaoMs / 60_000}"
        memoria.get(chave)?.let { pronto(it); return }
        val arq = File(pasta(app), "$chave.jpg")
        if (arq.exists()) {
            BitmapFactory.decodeFile(arq.path)?.let { memoria.put(chave, it); pronto(it); return }
        }
        fila.execute {
            val bmp = runCatching { ler(app, slug, capitulo, v, posicaoMs) }.getOrNull()
            if (bmp != null) {
                memoria.put(chave, bmp)
                runCatching {
                    // apaga as cenas antigas deste vídeo e guarda a nova
                    pasta(app).listFiles()?.filter { it.name.startsWith(seguro(v.id) + "_") }?.forEach { it.delete() }
                    arq.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 82, it) }
                }
            }
            pronto(bmp)
        }
    }

    private fun ler(ctx: Context, slug: String, capitulo: String, v: VideoAula, posicaoMs: Long): Bitmap? {
        // YouTube: a capa do vídeo (o arquivo do vídeo não é acessível)
        if (v.id.startsWith("yt:")) return runCatching {
            java.net.URL("https://i.ytimg.com/vi/${v.id.removePrefix("yt:")}/hqdefault.jpg").openStream().use { BitmapFactory.decodeStream(it) }
        }.getOrNull()
        if (v.id.startsWith("tb-")) return null   // TeraBox: só há vídeo em partes, sem arquivo para tirar a imagem
        val r = MediaMetadataRetriever()
        try {
            val local = BaixarCapitulo.estados(ctx, listOf(v))[v.id]
                ?.takeIf { it.situacao == BaixarCapitulo.Situacao.BAIXADO }?.item?.uri
            if (local != null) {
                val u = Uri.parse(local)
                if (u.scheme == "file") r.setDataSource(u.path) else r.setDataSource(ctx, u)
            } else {
                // nos dados móveis (qualidade automática/econômica), não gasta internet só com a imagem
                if (Qualidade.redeMedida(ctx) && Qualidade.modo(ctx) != Qualidade.MAX) return null
                // a versão menor (360p/480p) tem a mesma cena e chega mais rápido
                var url = v.economica?.takeIf(CursoApi::ehMp4) ?: v.url
                url = when {
                    url.contains("/materiais/sign/") -> CursoApi.comCurso(slug) { CursoApi.enderecoFinal(ctx, url) }
                    url.contains("cdn.estrategiaconcursos.com.br") -> CursoApi.renovarLink(ctx, slug, capitulo, url)
                    Vk.ehPseudo(url) -> Vk.resolver(ctx, url)
                    Ok.ehPseudo(url) -> Ok.resolver(ctx, url)
                    Gran.ehPseudo(url) -> Gran.resolver(ctx, url)
                    Direcao.ehPseudo(url) -> Direcao.resolver(ctx, url)
                    PcloudCurso.ehPseudo(url) -> PcloudCurso.resolver(ctx, url)
                    else -> url
                }
                val host = runCatching { java.net.URL(url).host }.getOrDefault("")
                r.setDataSource(url, if (host.endsWith("grancursosonline.com.br")) HashMap(CursoApi.cabecalhosPara(ctx, url)) else HashMap())
            }
            val us = posicaoMs.coerceAtLeast(1000) * 1000
            val quadro = if (Build.VERSION.SDK_INT >= 27)
                r.getScaledFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 640, 360)
            else r.getFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            return quadro?.let { b ->
                if (b.width > 720) Bitmap.createScaledBitmap(b, 640, 640 * b.height / b.width, true) else b
            }
        } finally {
            runCatching { r.release() }
        }
    }
}
