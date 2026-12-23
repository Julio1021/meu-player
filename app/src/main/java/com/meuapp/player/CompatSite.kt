package com.meuapp.player

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Modo compatível na aba Site: em celular com navegador interno antigo (abaixo da versão 111, como
 * os de fábrica que o fabricante não deixa atualizar), o app baixa o arquivo de visual (CSS) de cada
 * página e entrega convertido por [CssCompat]. Em celular com navegador atualizado não faz nada.
 * Se algo der errado com um arquivo, devolve null e o navegador busca o original, como sempre.
 */
object CompatSite {
    /** A partir desta versão o navegador entende o visual moderno (cores oklch, regras aninhadas, @layer…). */
    private const val VERSAO_MODERNA = 112

    @Volatile private var versao = -1
    @Volatile var convertidos = 0
        private set

    /** Versão principal do navegador interno (0 = desconhecida). */
    fun versaoNavegador(ctx: Context): Int {
        if (versao >= 0) return versao
        val pacote = runCatching { if (android.os.Build.VERSION.SDK_INT >= 26) android.webkit.WebView.getCurrentWebViewPackage()?.versionName else null }.getOrNull()
        val ua = if (pacote == null) runCatching { WebSettings.getDefaultUserAgent(ctx) }.getOrDefault("") else ""
        versao = (pacote ?: Regex("Chrome/(\\d+)").find(ua)?.groupValues?.get(1))?.substringBefore('.')?.toIntOrNull() ?: 0
        return versao
    }

    /** O navegador interno é antigo demais para o visual dos sites atuais. */
    fun precisa(ctx: Context) = versaoNavegador(ctx) in 1 until VERSAO_MODERNA

    fun ligado(ctx: Context) = precisa(ctx) && ctx.getSharedPreferences("site", Context.MODE_PRIVATE).getBoolean("compat", true)
    fun definir(ctx: Context, v: Boolean) = ctx.getSharedPreferences("site", Context.MODE_PRIVATE).edit().putBoolean("compat", v).apply()

    private class Arquivo(val bytes: ByteArray, val cabecalhos: Map<String, String>)

    /** Arquivos já convertidos (a mesma página pede o mesmo visual de novo a cada abertura). */
    private val prontos = object : LinkedHashMap<String, Arquivo>(16, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Arquivo>?) = size > 16
    }

    fun interceptar(ctx: Context, request: WebResourceRequest): WebResourceResponse? {
        if (request.isForMainFrame || !request.method.equals("GET", true)) return null
        val url = request.url
        if (url.scheme != "https") return null
        val caminho = (url.path ?: "").lowercase()
        val aceita = request.requestHeaders.entries.firstOrNull { it.key.equals("Accept", true) }?.value.orEmpty()
        if (!caminho.endsWith(".css") && !aceita.startsWith("text/css")) return null
        if (!ligado(ctx)) return null
        val chave = url.toString()
        synchronized(prontos) { prontos[chave] }?.let { return resposta(it) }
        val a = baixarEConverter(ctx, request) ?: return null
        synchronized(prontos) { prontos[chave] = a }
        return resposta(a)
    }

    private fun resposta(a: Arquivo) =
        WebResourceResponse("text/css", "utf-8", 200, "OK", a.cabecalhos, ByteArrayInputStream(a.bytes))

    private fun baixarEConverter(ctx: Context, request: WebResourceRequest): Arquivo? = runCatching {
        val c = URL(request.url.toString()).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000; c.readTimeout = 30_000
            c.instanceFollowRedirects = true
            request.requestHeaders.forEach { (k, v) ->
                if (!k.equals("Accept-Encoding", true) && !k.equals("Range", true) && !k.startsWith("If-", true)) c.setRequestProperty(k, v)
            }
            if (request.requestHeaders.keys.none { it.equals("User-Agent", true) })
                c.setRequestProperty("User-Agent", SiteOpcoes.uaCelular(ctx))
            CookieManager.getInstance().getCookie(request.url.toString())?.let { c.setRequestProperty("Cookie", it) }
            if (c.responseCode != 200) return@runCatching null
            val tipo = c.contentType.orEmpty()
            if (tipo.isNotEmpty() && !tipo.contains("css", true)) return@runCatching null
            if (c.contentLengthLong > 4L * 1048576) return@runCatching null
            val bytes = c.inputStream.use { it.readBytes() }
            if (bytes.size > 4 * 1048576) return@runCatching null
            val charset = Regex("charset=([\\w-]+)", RegexOption.IGNORE_CASE).find(tipo)?.groupValues?.get(1)
                ?.let { runCatching { charset(it) }.getOrNull() } ?: Charsets.UTF_8
            val original = String(bytes, charset)
            val convertido = CssCompat.converter(original)
            val cab = LinkedHashMap<String, String>()
            c.headerFields.forEach { (k, vs) ->
                if (k == null || vs.isNullOrEmpty()) return@forEach
                if (k.equals("Content-Length", true) || k.equals("Content-Encoding", true) || k.equals("Transfer-Encoding", true) ||
                    k.equals("Content-Type", true) || k.equals("Set-Cookie", true)) return@forEach
                cab[k] = vs.joinToString(", ")
            }
            convertidos++
            Arquivo(convertido.toByteArray(Charsets.UTF_8), cab)
        } finally { c.disconnect() }
    }.getOrNull()
}
