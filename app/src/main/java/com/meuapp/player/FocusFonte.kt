package com.meuapp.player

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener

/**
 * Fonte do player que abre os pedaços protegidos do Focus (Panda) — endereços [Focus.SEG] —
 * decifrando-os no app; todo o resto vai para a fonte normal ([base]).
 */
@OptIn(UnstableApi::class)
class FocusFonte(private val ctx: Context, private val base: DataSource) : DataSource {
    private var dados: ByteArray? = null
    private var pos = 0
    private var restante = 0
    private var uri: Uri? = null
    private var usandoBase = false

    override fun addTransferListener(transferListener: TransferListener) = base.addTransferListener(transferListener)

    override fun open(dataSpec: DataSpec): Long {
        val u = dataSpec.uri.toString()
        if (!Focus.ehPedaco(u)) { usandoBase = true; return base.open(dataSpec) }
        usandoBase = false
        uri = dataSpec.uri
        val b = Focus.pedacoDecifrado(ctx, u, dataSpec.position, dataSpec.length)
        dados = b; pos = 0; restante = b.size
        return b.size.toLong()
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (usandoBase) return base.read(buffer, offset, length)
        val d = dados ?: return C.RESULT_END_OF_INPUT
        if (restante == 0) return C.RESULT_END_OF_INPUT
        val n = minOf(length, restante)
        System.arraycopy(d, pos, buffer, offset, n)
        pos += n; restante -= n
        return n
    }

    override fun getUri(): Uri? = if (usandoBase) base.uri else uri

    override fun getResponseHeaders(): Map<String, List<String>> = if (usandoBase) base.responseHeaders else emptyMap()

    override fun close() {
        if (usandoBase) base.close()
        dados = null; uri = null; usandoBase = false
    }

    class Fabrica(private val ctx: Context, private val base: DataSource.Factory) : DataSource.Factory {
        override fun createDataSource(): DataSource = FocusFonte(ctx, base.createDataSource())
    }
}
