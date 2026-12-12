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
    /** Vídeos cuja miniatura não deu para tirar nesta abertura do app: não tenta de novo a cada
     *  redesenho da lista (antes isso virava um ciclo: falha → redesenha → tenta → falha…). */
    private val falhou = HashSet<String>()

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
        synchronized(emAndamento) { if (item.id in falhou || !emAndamento.add(item.id)) return }
        val app = ctx.applicationContext
        fila.execute {
            try {
                if (gerarAgora(app, item.id, Uri.parse(uri))) pronto()
                else synchronized(emAndamento) { falhou.add(item.id) }
            } finally { synchronized(emAndamento) { emAndamento.remove(item.id) } }
        }
    }

    /** Gera na hora (chamar fora da thread principal). Diz se a miniatura ficou pronta. */
    fun gerarAgora(ctx: Context, id: String, uri: Uri): Boolean {
        val r = MediaMetadataRetriever()
        try {
            if (uri.scheme == "file") r.setDataSource(uri.path) else r.setDataSource(ctx, uri)
            val dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            // só grava a lista de baixados se a duração mudou (cada gravação reescreve o arquivo todo)
            if (dur > 0 && Downloads.obter(ctx, id)?.duracaoMs != dur)
                Downloads.alterar(ctx, id) { it.duracaoMs = dur }
            // quadro a 12% do vídeo (evita a tela preta do início)
            val quadro = r.getFrameAtTime(dur * 1000 * 12 / 100, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: r.frameAtTime ?: return false
            val larg = 480
            val alt = (quadro.height * larg / quadro.width.coerceAtLeast(1)).coerceAtLeast(1)
            val menor = Bitmap.createScaledBitmap(quadro, larg, alt, true)
            if (menor !== quadro) quadro.recycle()
            // grava num temporário e troca no fim: um corte no meio não deixa um JPEG pela metade
            val destino = arquivo(ctx, id)
            val tmp = File(destino.path + ".tmp")
            tmp.outputStream().use { menor.compress(Bitmap.CompressFormat.JPEG, 82, it) }
            if (!tmp.renameTo(destino)) { destino.delete(); if (!tmp.renameTo(destino)) { tmp.delete(); return false } }
            cache.put(id, menor)
            synchronized(emAndamento) { falhou.remove(id) }
            return true
        } catch (_: Exception) {
            return false
        } finally {
            runCatching { r.release() }
        }
    }

    fun apagar(ctx: Context, id: String) {
        cache.remove(id)
        synchronized(emAndamento) { falhou.remove(id) }
        arquivo(ctx, id).delete()
    }
}
