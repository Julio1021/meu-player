package com.meuapp.player

import android.app.Activity
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * "Copiar lista de títulos": a lista de vídeos em texto (número na ordem, título e duração),
 * para comparar, conferir ou guardar. Sem links nem dados de login.
 */
object ListaTitulos {
    fun duracao(s: Int) = if (s >= 3600) String.format(java.util.Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
        else String.format(java.util.Locale.ROOT, "%d:%02d", s / 60, s % 60)

    /** Uma seção: título (pode ser vazio) e os vídeos (título, duração em segundos). */
    data class Parte(val titulo: String, val videos: List<Pair<String, Int>>)

    /** Texto da lista de uma playlist (capítulo), na ordem em que aparece no app. */
    fun texto(nome: String, origem: String, partes: List<Parte>): String {
        val com = partes.filter { it.videos.isNotEmpty() }
        val total = com.sumOf { it.videos.size }
        val segundos = com.sumOf { p -> p.videos.sumOf { it.second.coerceAtLeast(0) } }
        val sb = StringBuilder()
        sb.append("Playlist: ").append(nome.trim()).append(" — ").append(origem)
            .append(" (").append(total).append(if (total == 1) " vídeo" else " vídeos")
        if (segundos > 0) sb.append(" · ").append(Nomes.duracaoCurta(segundos))
        sb.append(")\n")
        var n = 0
        val digitos = maxOf(3, total.toString().length)
        com.forEach { p ->
            val t = p.titulo.replace('\n', ' ').trim()
            if (com.size > 1 && t.isNotEmpty() && t != nome.trim()) sb.append('\n').append("— ").append(t).append('\n')
            p.videos.forEach { (titulo, d) ->
                n++
                sb.append(n.toString().padStart(digitos, '0')).append(" · ").append(titulo.replace('\n', ' ').trim())
                if (d > 0) sb.append(" · ").append(duracao(d))
                sb.append('\n')
            }
        }
        return sb.toString()
    }

    /** Mostra o começo da lista e oferece copiar ou salvar como .txt em Downloads. */
    fun mostrar(act: Activity, nomeArquivo: String, texto: String, total: Int) {
        val grande = texto.length > 400_000   // acima disso a área de transferência do Android pode recusar
        val qtd = "$total ${if (total == 1) "vídeo" else "vídeos"}"
        val d = MaterialAlertDialogBuilder(act).setTitle("Lista de títulos ($qtd)")
            .setMessage(texto.lineSequence().take(9).joinToString("\n") + if (total > 7) "\n…" else "")
            .setNeutralButton("Fechar", null)
            .setNegativeButton("Salvar .txt") { _, _ -> salvar(act, nomeArquivo, texto) }
        if (!grande) d.setPositiveButton("Copiar") { _, _ ->
            act.getSystemService(android.content.ClipboardManager::class.java)
                .setPrimaryClip(android.content.ClipData.newPlainText("Lista de títulos", texto))
            Ui.aviso(act, "Lista copiada ($qtd)")
        }
        d.show()
    }

    /** Salva em Downloads como lista-de-titulos-<nome>.txt. */
    fun salvar(act: Activity, nomeArquivo: String, texto: String) {
        val limpo = nomeArquivo.replace(Regex("[^\\p{L}\\p{N}_ -]+"), "_").replace(' ', '-').trim('-', '_').take(60).ifEmpty { "playlist" }
        val arquivo = "lista-de-titulos-$limpo.txt"
        val ok = runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                val valores = android.content.ContentValues().apply {
                    put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, arquivo)
                    put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "text/plain")
                    put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS)
                }
                val uri = act.contentResolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, valores) ?: error("sem acesso a Downloads")
                act.contentResolver.openOutputStream(uri)!!.use { it.write(texto.toByteArray()) }
                "Downloads/$arquivo"
            } else {
                val f = java.io.File(act.getExternalFilesDir(null), arquivo)
                f.writeText(texto)
                f.path
            }
        }
        ok.onSuccess { Ui.aviso(act, "Salvo em $it") }
            .onFailure { Ui.aviso(act, "Não deu para salvar: ${it.message}") }
    }
}
