package com.meuapp.player

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import java.io.File
import java.util.concurrent.Executors

/**
 * Miniatura (um quadro do próprio vídeo) e duração de cada aula baixada.
 * Ficam guardadas no app, então continuam aparecendo mesmo se o vídeo
 * estiver só no pCloud.
 */
object Miniaturas {
    private val cache = LruCache<String, Bitmap>(40)
    private val fila = Executors.newSingleThreadExecutor()
    private val emAndamento = HashSet<String>()

    private fun arquivo(ctx: Context, id: String) = File(File(ctx.filesDir, "miniaturas").apply { mkdirs() }, "$id.jpg")

    /** Miniatura já pronta (memória ou disco), ou null. */
    fun obter(ctx: Context, id: String): Bitmap? {
        cache.get(id)?.let { return it }
        val f = arquivo(ctx, id)
        if (!f.exists()) return null
        return BitmapFactory.decodeFile(f.path)?.also { cache.put(id, it) }
    }

    /** Gera a miniatura (e lê a duração) em segundo plano; chama [pronto] na thread de fundo. */
    fun gerar(ctx: Context, item: Downloads.Item, pronto: () -> Unit = {}) {
        val uri = item.uri ?: return
        synchronized(emAndamento) { if (!emAndamento.add(item.id)) return }
        val app = ctx.applicationContext
        fila.execute {
            try { gerarAgora(app, item.id, Uri.parse(uri)); pronto() }
            finally { synchronized(emAndamento) { emAndamento.remove(item.id) } }
        }
    }

    /** Gera na hora (chamar fora da thread principal). */
    fun gerarAgora(ctx: Context, id: String, uri: Uri) {
        val r = MediaMetadataRetriever()
        try {
            if (uri.scheme == "file") r.setDataSource(uri.path) else r.setDataSource(ctx, uri)
            val dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            if (dur > 0) Downloads.alterar(ctx, id) { it.duracaoMs = dur }
            // quadro a 12% do vídeo (evita a tela preta do início)
            val quadro = r.getFrameAtTime(dur * 1000 * 12 / 100, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: r.frameAtTime ?: return
            val larg = 480
            val alt = (quadro.height * larg / quadro.width.coerceAtLeast(1)).coerceAtLeast(1)
            val menor = Bitmap.createScaledBitmap(quadro, larg, alt, true)
            arquivo(ctx, id).outputStream().use { menor.compress(Bitmap.CompressFormat.JPEG, 82, it) }
            cache.put(id, menor)
        } catch (_: Exception) {
        } finally {
            runCatching { r.release() }
        }
    }

    fun apagar(ctx: Context, id: String) {
        cache.remove(id)
        arquivo(ctx, id).delete()
    }
}
