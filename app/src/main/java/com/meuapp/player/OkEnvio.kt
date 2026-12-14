package com.meuapp.player

import android.content.Context
import android.net.Uri
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Envio dos vídeos baixados para o OK.ru (segundo destino, ao lado do VK).
 *
 * Fluxo do site: pede o vídeo novo já no álbum (videoCommand GUI, pela página com login)
 * → manda o arquivo em pedaços de 2 MB para o endereço recebido (upload.do).
 * O vídeo fica sem publicar (rascunho: aparece só na sua conta) com o nome da aula.
 *
 * Destino: o álbum com o nome do capítulo ("Curso · Capítulo") ou do curso, se existir
 * na conta; senão o álbum escolhido; sem nenhum, vai só para "Meus vídeos".
 * (O OK.ru não deixa o app criar álbuns: crie no site, uma vez.)
 */
object OkEnvio {
    const val POR_NOME = "nome"
    const val FIXO = "fixo"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("ok_envio", Context.MODE_PRIVATE)

    fun auto(ctx: Context) = prefs(ctx).getBoolean("auto", false)
    fun soWifi(ctx: Context) = prefs(ctx).getBoolean("wifi", true)
    fun apagar(ctx: Context) = prefs(ctx).getBoolean("apagar", false)
    fun destino(ctx: Context) = prefs(ctx).getString("destino", POR_NOME) ?: POR_NOME
    fun albumFixo(ctx: Context): Pair<String, String>? {
        val id = prefs(ctx).getString("fixo_id", null) ?: return null
        return id to (prefs(ctx).getString("fixo_nome", null) ?: id)
    }

    fun definir(ctx: Context, auto: Boolean = this.auto(ctx), soWifi: Boolean = this.soWifi(ctx), apagar: Boolean = this.apagar(ctx)) =
        prefs(ctx).edit().putBoolean("auto", auto).putBoolean("wifi", soWifi).putBoolean("apagar", apagar).apply()

    fun definirDestino(ctx: Context, destino: String, fixo: Pair<String, String>? = null) {
        val e = prefs(ctx).edit().putString("destino", destino)
        if (fixo != null) e.putString("fixo_id", fixo.first).putString("fixo_nome", fixo.second)
        e.apply()
    }

    fun conectado(ctx: Context) = Ok.usuario(ctx) != null

    /** Pode enviar agora (rede)? */
    fun redeOk(ctx: Context) = !soWifi(ctx) || !Qualidade.redeMedida(ctx)

    private fun pedido(item: Downloads.Item) = item.pedido?.let { runCatching { JSONObject(it) }.getOrNull() }

    /** Esta aula vale enviar? (as do próprio OK.ru e do YouTube, não) */
    fun cabe(item: Downloads.Item): Boolean {
        val slug = pedido(item)?.optString("playlist_slug").orEmpty()
        return !Ok.eh(slug) && !YtSite.eh(slug)
    }

    /** Esta aula vai (ou devia ir) ao OK.ru e ainda não chegou lá? Ninguém apaga o arquivo antes. */
    fun pendente(ctx: Context, item: Downloads.Item?): Boolean {
        if (item == null || item.ok == "ok") return false
        val pediu = item.ok != null || pedido(item)?.optBoolean("enviar_ok") == true
        return (auto(ctx) || pediu) && conectado(ctx) && cabe(item)
    }

    /** Com o envio ao OK.ru ligado, os downloads vêm na melhor qualidade (o OK.ru guarda o arquivo como chegou). */
    fun exigeMelhor(ctx: Context, slug: String) = auto(ctx) && conectado(ctx) && !Ok.eh(slug) && !YtSite.eh(slug)

    // ---------------------------------------------------------------- álbum

    private fun nomes(ctx: Context, item: Downloads.Item): List<String> {
        val p = pedido(item)
        val slug = p?.optString("playlist_slug").orEmpty()
        val curso = CursoApi.cursos(ctx).firstOrNull { it.first == slug }?.second?.trim()?.takeIf { it.isNotBlank() }
            ?: p?.optString("origem_nome")?.takeIf { slug.startsWith("arquivo-") && it.isNotBlank() }
            ?: Plataforma.de(slug).nome
        val cap = p?.optString("playlist_nome").orEmpty().trim()
        return listOfNotNull(if (cap.isNotBlank()) "$curso · $cap" else null, cap.takeIf { it.isNotBlank() }, curso)
    }

    private fun normal(s: String) = java.text.Normalizer.normalize(s.lowercase().trim(), java.text.Normalizer.Form.NFD)
        .replace(Regex("\\p{M}"), "").replace(Regex("\\s+"), " ")

    /** Álbum de destino desta aula: (id, nome) — null = sem álbum ("Meus vídeos"). */
    private fun albumPara(ctx: Context, item: Downloads.Item): Pair<String, String>? {
        if (destino(ctx) == POR_NOME) {
            val todos = runCatching { Ok.albuns(ctx) }.getOrElse { if (it is SemLogin) throw it; emptyList() }
            for (n in nomes(ctx, item)) todos.firstOrNull { normal(it.titulo) == normal(n) }?.let { return it.id to it.titulo }
        }
        return albumFixo(ctx)
    }

    // ---------------------------------------------------------------- envio

    class Resultado(val video: String, val album: String)

    /** Envia o arquivo [uri] da aula [item]. Rodar fora da thread principal. */
    fun enviar(ctx: Context, item: Downloads.Item, uri: Uri, progresso: (Int) -> Unit, cancelado: () -> Boolean): Resultado {
        if (!conectado(ctx)) throw IOException("Entre no OK.ru pela aba Site primeiro.")
        val tamanho = ctx.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize }
            ?: throw IOException("O arquivo não está mais no celular.")
        if (tamanho <= 0) throw IOException("O arquivo está vazio.")
        val album = albumPara(ctx, item)
        // o OK.ru usa o nome do arquivo como título do vídeo
        val nome = item.titulo.replace(Regex("[\\\\/:*?\"<>|\\n\\r\\t]"), " ").replace(Regex("\\s+"), " ").trim().take(150)
            .ifEmpty { "videoaula" } + ".mp4"
        val e = OkWeb.pedirEnvio(ctx, nome, album?.first)
        subir(e.url, ctx, uri, tamanho, progresso, cancelado)
        Ok.esquecerListas(ctx)
        return Resultado(e.movieId, album?.second ?: "Meus vídeos")
    }

    private const val PEDACO = 2 * 1024 * 1024

    /** Nome só com letras simples (vai no cabeçalho; o título do vídeo já foi dado no pedido). */
    private fun nomeCabecalho(s: String) = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD)
        .replace(Regex("\\p{M}"), "").replace(Regex("[^A-Za-z0-9 ._-]"), "_").take(100).ifBlank { "video.mp4" }

    /** Manda o arquivo em pedaços (Content-Range); cada pedaço tenta até 4 vezes. */
    private fun subir(url: String, ctx: Context, uri: Uri, tamanho: Long, progresso: (Int) -> Unit, cancelado: () -> Boolean) {
        val inp: InputStream = ctx.contentResolver.openInputStream(uri) ?: throw IOException("O arquivo não está mais no celular.")
        val nome = nomeCabecalho("video.mp4")
        inp.use { entrada ->
            val buf = ByteArray(PEDACO)
            var inicio = 0L
            var ultima = 0L
            while (inicio < tamanho) {
                if (cancelado()) throw IOException("cancelado")
                // lê um pedaço inteiro (o read pode devolver menos)
                var n = 0
                while (n < PEDACO && inicio + n < tamanho) {
                    val r = entrada.read(buf, n, (PEDACO - n).coerceAtMost((tamanho - inicio - n).toInt().coerceAtLeast(1)))
                    if (r < 0) break
                    n += r
                }
                if (n == 0) throw IOException("O arquivo acabou antes do esperado.")
                val fim = inicio + n - 1
                var tentativa = 0
                while (true) {
                    try {
                        val (code, txt) = mandar(url, buf, n, inicio, fim, tamanho, nome)
                        if (code == 200 || code == 201) break
                        if (code in 500..599 || code == 416) throw IOException("HTTP $code")
                        throw Recusado("O OK.ru recusou o arquivo (HTTP $code) ${txt.take(120)}")
                    } catch (e: Recusado) { throw IOException(e.message)
                    } catch (e: IOException) {
                        if (cancelado() || ++tentativa >= 4) throw IOException("Envio ao OK.ru interrompido: ${e.message}", e)
                        Thread.sleep(2000L * tentativa)
                    }
                }
                inicio += n
                val agora = System.currentTimeMillis()
                if (agora - ultima > 800 || inicio >= tamanho) {
                    ultima = agora
                    progresso((inicio * 100 / tamanho).toInt().coerceAtMost(if (inicio >= tamanho) 100 else 99))
                }
            }
        }
    }

    private class Recusado(m: String) : Exception(m)

    private fun mandar(url: String, buf: ByteArray, n: Int, ini: Long, fim: Long, total: Long, nome: String): Pair<Int, String> {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 20_000; c.readTimeout = 120_000
            c.doOutput = true; c.requestMethod = "POST"
            c.setRequestProperty("Content-Type", "application/octet-stream")
            c.setRequestProperty("Content-Disposition", "attachment; filename=\"$nome\"")
            c.setRequestProperty("Content-Range", "bytes $ini-$fim/$total")
            c.setRequestProperty("X-Uploading-Mode", "parallel")
            c.setRequestProperty("Origin", Ok.SITE)
            c.setRequestProperty("Referer", "${Ok.SITE}/")
            c.setFixedLengthStreamingMode(n)
            c.outputStream.use { it.write(buf, 0, n) }
            val code = c.responseCode
            val txt = (if (code in 200..299) c.inputStream else c.errorStream)?.use { String(it.readBytes()) }.orEmpty()
            return code to txt
        } finally { c.disconnect() }
    }

    /** Aulas esperando o Wi-Fi (ou com envio interrompido): manda agora, se a rede permitir. */
    fun retomarPendentes(ctx: Context) {
        if (!conectado(ctx) || !redeOk(ctx)) return
        Downloads.lista(ctx).filter { it.status == Downloads.CONCLUIDO && it.uri != null &&
            (it.ok == "aguardando" || it.okParado()) && (auto(ctx) || pedido(it)?.optBoolean("enviar_ok") == true || it.okParado()) }
            .forEach { BaixarService.enviarOk(ctx, it.id) }
    }
}
