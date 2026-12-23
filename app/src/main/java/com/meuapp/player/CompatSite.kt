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

    fun ligado(ctx: Context): Boolean {
        val p = ctx.getSharedPreferences("site", Context.MODE_PRIVATE)
        // 12.5: a proteção da 12.3 pode ter tirado sites do modo compatível por um problema já corrigido
        if (!p.getBoolean("compat_v2", false)) p.edit().remove("compat_fora").putBoolean("compat_v2", true).apply()
        return precisa(ctx) && p.getBoolean("compat", true)
    }

    /** Sites tirados do modo compatível (para a Saúde dos sites mostrar). */
    fun sitesFora(ctx: Context): Set<String> = semCompat(ctx)

    // ------------------------------------------------------------ script no começo de cada página

    /**
     * Roda antes de qualquer coisa da página (só com o modo compatível ligado):
     *  - tira a "assinatura" (integrity) dos arquivos de visual — o visual convertido não bate com a
     *    assinatura do original, e o navegador recusaria o arquivo inteiro;
     *  - se mesmo assim um arquivo de visual falhar, impede o site de recarregar a página sem parar
     *    (sites feitos com Vite recarregam ao falhar um "preload" de CSS).
     */
    private const val JS_COMECO = """(function(){
  if (window.__mpCompat) return; window.__mpCompat = true;
  function ehVisual(el){ try { var r = (el.rel || '').toLowerCase(); return r.indexOf('stylesheet') >= 0 || (r === 'preload' && (el.as || '') === 'style'); } catch (e) { return false; } }
  function limpar(el){ try { if (el && el.tagName === 'LINK' && el.hasAttribute('integrity') && ehVisual(el)) el.removeAttribute('integrity'); } catch (e) {} }
  try {
    var d = Object.getOwnPropertyDescriptor(HTMLLinkElement.prototype, 'integrity');
    if (d && d.set) Object.defineProperty(HTMLLinkElement.prototype, 'integrity', { configurable: true, enumerable: d.enumerable,
      get: d.get, set: function(v){ if (ehVisual(this)) return; d.set.call(this, v); } });
  } catch (e) {}
  try {
    new MutationObserver(function(ms){ ms.forEach(function(m){
      if (m.type === 'attributes') { limpar(m.target); return; }
      for (var i = 0; i < m.addedNodes.length; i++) { var n = m.addedNodes[i]; limpar(n);
        if (n.querySelectorAll) { var ls = n.querySelectorAll('link[integrity]'); for (var j = 0; j < ls.length; j++) limpar(ls[j]); } }
    }); }).observe(document, { childList: true, subtree: true, attributes: true, attributeFilter: ['integrity', 'rel'] });
  } catch (e) {}
  window.addEventListener('vite:preloadError', function(e){
    try { var m = String((e.payload && e.payload.message) || e.payload || ''); if (/\.css/i.test(m)) { e.preventDefault(); e.stopImmediatePropagation(); } } catch (x) {}
  }, true);
})();"""

    private val scripts = java.util.WeakHashMap<android.webkit.WebView, androidx.webkit.ScriptHandler>()

    /** Põe (ou tira) o script do começo das páginas conforme o modo compatível. Chamar na linha principal. */
    fun aplicarNoNavegador(ctx: Context, w: android.webkit.WebView) {
        runCatching {
            if (!androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.DOCUMENT_START_SCRIPT)) return
            val tem = scripts[w]
            if (ligado(ctx) && tem == null) scripts[w] = androidx.webkit.WebViewCompat.addDocumentStartJavaScript(w, JS_COMECO, setOf("*"))
            else if (!ligado(ctx) && tem != null) { tem.remove(); scripts.remove(w) }
        }
    }

    // ------------------------------------------------------------ proteção contra recarregar sem parar

    /** Sites em que o modo compatível não deu certo (a página ficou recarregando): ficam com o visual original. */
    private fun semCompat(ctx: Context): Set<String> =
        ctx.getSharedPreferences("site", Context.MODE_PRIVATE).getStringSet("compat_fora", emptySet()) ?: emptySet()

    private fun base(host: String) = host.split('.').takeLast(if (host.endsWith(".com.br") || host.endsWith(".gov.br")) 3 else 2).joinToString(".")

    private fun foraDoCompat(ctx: Context, host: String?) = host != null && base(host) in semCompat(ctx)

    /** Servidores cujo visual foi convertido há pouco (para tirar do modo compatível junto com o site). */
    private val convertidosAgora = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val carregamentos = java.util.ArrayDeque<Pair<String, Long>>()

    /**
     * Começou a abrir uma página. Se a mesma página abriu 3 vezes em 20 s com o modo compatível agindo,
     * a conversão está fazendo a página recarregar: o site sai do modo compatível. Devolve o nome do
     * site quando isso acontece (para avisar e recarregar uma vez com o visual original).
     */
    @Synchronized
    fun aoAbrirPagina(ctx: Context, url: String?): String? {
        if (!ligado(ctx)) return null
        val host = runCatching { URL(url).host }.getOrNull() ?: return null
        val pagina = url!!.substringBefore('#')
        val agora = System.currentTimeMillis()
        carregamentos.addLast(pagina to agora)
        while (carregamentos.isNotEmpty() && agora - carregamentos.first().second > 20_000) carregamentos.removeFirst()
        val vezes = carregamentos.count { it.first == pagina }
        val converteu = convertidosAgora.values.any { agora - it < 20_000 }
        if (vezes < 3 || !converteu || foraDoCompat(ctx, host)) return null
        val novos = HashSet(semCompat(ctx)).apply {
            add(base(host))
            convertidosAgora.filterValues { agora - it < 20_000 }.keys.forEach { add(base(it)) }
        }
        ctx.getSharedPreferences("site", Context.MODE_PRIVATE).edit().putStringSet("compat_fora", novos).apply()
        carregamentos.clear(); convertidosAgora.clear()
        synchronized(prontos) { prontos.clear() }
        Registro.info(ctx, "Site", "modo compatível desligado em ${base(host)}: a página recarregava sem parar")
        return base(host)
    }

    /** Volta o modo compatível em todos os sites (ao religar o interruptor). */
    fun liberarTodos(ctx: Context) = ctx.getSharedPreferences("site", Context.MODE_PRIVATE).edit().remove("compat_fora").apply()
    fun definir(ctx: Context, v: Boolean) {
        ctx.getSharedPreferences("site", Context.MODE_PRIVATE).edit().putBoolean("compat", v).apply()
        if (v) liberarTodos(ctx)
        synchronized(prontos) { prontos.clear() }
    }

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
        val pagina = request.requestHeaders.entries.firstOrNull { it.key.equals("Referer", true) }?.value?.let { runCatching { URL(it).host }.getOrNull() }
        if (foraDoCompat(ctx, url.host) || foraDoCompat(ctx, pagina)) return null
        val chave = url.toString()
        synchronized(prontos) { prontos[chave] }?.let { url.host?.let { h -> convertidosAgora[h] = System.currentTimeMillis() }; return resposta(it) }
        val a = baixarEConverter(ctx, request) ?: return null
        synchronized(prontos) { prontos[chave] = a }
        url.host?.let { h -> convertidosAgora[h] = System.currentTimeMillis() }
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
            // visual pedido com "crossorigin": sem esta permissão o navegador recusa o arquivo (e o site
            // pode recarregar tentando de novo). Usa a origem de quem pediu, como o servidor responderia.
            if (cab.keys.none { it.equals("Access-Control-Allow-Origin", true) }) {
                val origem = request.requestHeaders.entries.firstOrNull { it.key.equals("Origin", true) }?.value
                    ?: request.requestHeaders.entries.firstOrNull { it.key.equals("Referer", true) }?.value
                        ?.let { r -> runCatching { URL(r).let { "${it.protocol}://${it.host}" + if (it.port > 0) ":${it.port}" else "" } }.getOrNull() }
                if (origem != null) {
                    cab["Access-Control-Allow-Origin"] = origem
                    cab["Access-Control-Allow-Credentials"] = "true"
                    cab["Vary"] = listOfNotNull(cab["Vary"], "Origin").joinToString(", ")
                } else cab["Access-Control-Allow-Origin"] = "*"
            }
            convertidos++
            Arquivo(convertido.toByteArray(Charsets.UTF_8), cab)
        } finally { c.disconnect() }
    }.getOrNull()
}
