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
        if (!p.getBoolean("compat_v3", false)) p.edit().remove("compat_fora").putBoolean("compat_v3", true).apply()
        // 12.8: desligado por padrão (o navegador moderno da versão compatível resolve melhor)
        return precisa(ctx) && p.getBoolean("compat2", false)
    }

    /** Sites tirados do modo compatível (para a Saúde dos sites mostrar). */
    fun sitesFora(ctx: Context): Set<String> = semCompat(ctx)

    // ------------------------------------------------------------ script no começo de cada página

    /** Marca no endereço das cópias convertidas (o app atende essa cópia; o arquivo original não é tocado). */
    const val MARCA = "__mpcompat"

    /**
     * Desde a 12.6 o visual original da página carrega intocado (o site não percebe nada e não recarrega).
     * Este script, rodando antes da página, pede ao app uma CÓPIA convertida de cada arquivo de visual e
     * de cada bloco <style>, e a aplica por cima com "folhas adotadas" — sem pôr nada na página.
     */
    private const val JS_COMECO = """(function(){
  if (window.__mpCompat) return; window.__mpCompat = true;
  if (typeof CSSStyleSheet !== 'function' || !('adoptedStyleSheets' in document)) return;
  var MARCA = '__mpcompat', itens = [], dono = new WeakMap(), agendado = false;
  function aplicar(){ agendado = false;
    try {
      itens = itens.filter(function(x){ return x.el.isConnected; });
      itens.sort(function(a, b){ return a.el.compareDocumentPosition(b.el) & 4 ? -1 : 1; });
      var meus = itens.map(function(x){ return x.folha; }).filter(Boolean);
      var outros = document.adoptedStyleSheets.filter(function(f){ return !f.__mp; });
      document.adoptedStyleSheets = outros.concat(meus);
    } catch (e) {}
  }
  function agendar(){ if (!agendado) { agendado = true; setTimeout(aplicar, 0); } }
  function folha(txt, media){
    try { var f = new CSSStyleSheet(media ? { media: media } : undefined); f.__mp = true;
      f.replaceSync(txt.replace(/@import[^;]*;/g, '')); return f; } catch (e) { return null; }
  }
  function item(el){ var x = dono.get(el); if (!x) { x = { el: el, folha: null }; dono.set(el, x); } if (itens.indexOf(x) < 0) { itens.push(x); agendar(); } return x; }
  function deLink(el){
    try {
      if (el.tagName !== 'LINK' || (el.rel || '').toLowerCase().indexOf('stylesheet') < 0) return;
      var href = el.href; if (!/^https:/i.test(href) || href.indexOf(MARCA) >= 0) return;
      var x = item(el); if (x.href === href) return; x.href = href;
      fetch(href + (href.indexOf('?') < 0 ? '?' : '&') + MARCA + '=1', { credentials: 'omit', cache: 'force-cache' })
        .then(function(r){ return r.ok ? r.text() : ''; })
        .then(function(t){ if (t && x.href === href) { x.folha = folha(t, el.media && el.media !== 'all' ? el.media : ''); agendar(); } })
        .catch(function(){});
    } catch (e) {}
  }
  function deStyle(el){
    try {
      if (el.tagName !== 'STYLE' || !window.MeuPlayerApp || !MeuPlayerApp.compatCss) return;
      var t = el.textContent || ''; var x = item(el); if (x.txt === t) return; x.txt = t;
      var c = t ? MeuPlayerApp.compatCss(t) : '';
      x.folha = c && c !== t ? folha(c, el.media && el.media !== 'all' ? el.media : '') : null; agendar();
    } catch (e) {}
  }
  function ver(n){
    if (!n || n.nodeType !== 1) return;
    if (n.tagName === 'LINK') deLink(n); else if (n.tagName === 'STYLE') deStyle(n);
    else if (n.querySelectorAll) { var l = n.querySelectorAll('link[rel~="stylesheet"],style'); for (var i = 0; i < l.length; i++) ver(l[i]); }
  }
  try {
    new MutationObserver(function(ms){ var tirou = false; ms.forEach(function(m){
      if (m.type === 'attributes') { ver(m.target); return; }
      var alvo = m.target && m.target.nodeType === 1 ? m.target : m.target && m.target.parentNode;
      if (alvo && alvo.tagName === 'STYLE') deStyle(alvo);
      for (var i = 0; i < m.addedNodes.length; i++) ver(m.addedNodes[i]);
      if (m.removedNodes.length) tirou = true;
    }); if (tirou) agendar(); }).observe(document, { childList: true, subtree: true, characterData: true, attributes: true, attributeFilter: ['href', 'rel'] });
  } catch (e) {}
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', function(){ ver(document.documentElement); });
  else ver(document.documentElement);
})();"""

    private val scripts = java.util.WeakHashMap<android.webkit.WebView, androidx.webkit.ScriptHandler>()

    /** Põe (ou tira) o script do começo das páginas conforme o modo compatível. Chamar na linha principal. */
    /** O navegador roda o script no começo da página (senão ele é posto quando a página aparece). */
    val scriptNoComeco: Boolean by lazy {
        runCatching { androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.DOCUMENT_START_SCRIPT) }.getOrDefault(false)
    }
    @Volatile var pedidos = 0
        private set
    @Volatile var semCopia = 0
        private set
    /** Por que a última cópia não saiu (para a Saúde dos sites). */
    @Volatile var motivo: String? = null
        private set

    /** Reserva: põe o script na página já aberta (não repete: o script se marca na página). */
    fun porScriptTarde(ctx: Context, w: android.webkit.WebView) {
        if (!ligado(ctx)) return
        val host = runCatching { URL(w.url).host }.getOrNull() ?: return
        if (foraDoCompat(ctx, host)) return
        w.evaluateJavascript(JS_COMECO, null)
    }

    fun aplicarNoNavegador(ctx: Context, w: android.webkit.WebView) {
        runCatching {
            if (!scriptNoComeco) return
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
        ctx.getSharedPreferences("site", Context.MODE_PRIVATE).edit().putBoolean("compat2", v).apply()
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
        // só as cópias pedidas pelo script do modo compatível; o arquivo original da página segue intocado
        if (url.getQueryParameter(MARCA) == null) return null
        pedidos++
        if (!ligado(ctx)) return vazio()
        val pagina = request.requestHeaders.entries.firstOrNull { it.key.equals("Referer", true) }?.value?.let { runCatching { URL(it).host }.getOrNull() }
        if (foraDoCompat(ctx, url.host) || foraDoCompat(ctx, pagina)) return vazio()
        val chave = url.toString()
        synchronized(prontos) { prontos[chave] }?.let { url.host?.let { h -> convertidosAgora[h] = System.currentTimeMillis() }; return resposta(it) }
        val a = baixarEConverter(ctx, request) ?: return vazio()
        synchronized(prontos) { prontos[chave] = a }
        url.host?.let { h -> convertidosAgora[h] = System.currentTimeMillis() }
        return resposta(a)
    }

    /** Sem cópia (o original já está aplicado): resposta vazia, sem o navegador ir à internet. */
    private fun vazio() = run { semCopia++; WebResourceResponse("text/css", "utf-8", 204, "No Content",
        mapOf("Access-Control-Allow-Origin" to "*"), ByteArrayInputStream(ByteArray(0))) }

    /** Endereço do arquivo original (sem a marca do modo compatível). */
    internal fun semMarca(u: String): String {
        val semFrag = u.substringBefore('#')
        val q = semFrag.indexOf('?'); if (q < 0) return semFrag
        val resto = semFrag.substring(q + 1).split('&').filter { it.isNotEmpty() && it.substringBefore('=') != MARCA }
        return semFrag.substring(0, q) + if (resto.isEmpty()) "" else "?" + resto.joinToString("&")
    }

    /** A cópia é aplicada em outro lugar: endereços relativos dentro dela (fontes, imagens) viram completos. */
    internal fun enderecosCompletos(css: String, base: String): String {
        val b = runCatching { URL(base) }.getOrNull() ?: return css
        return Regex("""url\(\s*(['"]?)([^'")]+)\1\s*\)""").replace(css) { m ->
            val alvo = m.groupValues[2].trim()
            if (alvo.isEmpty() || Regex("^(?i)(data:|https?:|//|#|blob:|about:)").containsMatchIn(alvo)) m.value
            else runCatching { "url(\"" + URL(b, alvo).toString().replace("\"", "%22") + "\")" }.getOrDefault(m.value)
        }
    }

    private fun resposta(a: Arquivo) =
        WebResourceResponse("text/css", "utf-8", 200, "OK", a.cabecalhos, ByteArrayInputStream(a.bytes))

    private fun baixarEConverter(ctx: Context, request: WebResourceRequest): Arquivo? = runCatching {
        val original = semMarca(request.url.toString())
        val c = URL(original).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000; c.readTimeout = 30_000
            c.instanceFollowRedirects = true
            request.requestHeaders.forEach { (k, v) ->
                if (!k.equals("Accept-Encoding", true) && !k.equals("Range", true) && !k.startsWith("If-", true) &&
                    !k.equals("Accept", true) && !k.equals("Origin", true) && !k.startsWith("Sec-Fetch", true)) c.setRequestProperty(k, v)
            }
            c.setRequestProperty("Accept", "text/css,*/*;q=0.1")
            if (request.requestHeaders.keys.none { it.equals("User-Agent", true) })
                c.setRequestProperty("User-Agent", SiteOpcoes.uaCelular(ctx))
            CookieManager.getInstance().getCookie(original)?.let { c.setRequestProperty("Cookie", it) }
            if (c.responseCode != 200) { motivo = "o servidor respondeu ${c.responseCode}"; return@runCatching null }
            val tipo = c.contentType.orEmpty()
            if (tipo.isNotEmpty() && !tipo.contains("css", true)) { motivo = "não era visual (${tipo.substringBefore(';')})"; return@runCatching null }
            if (c.contentLengthLong > 4L * 1048576) return@runCatching null
            val bytes = c.inputStream.use { it.readBytes() }
            if (bytes.size > 4 * 1048576) return@runCatching null
            val charset = Regex("charset=([\\w-]+)", RegexOption.IGNORE_CASE).find(tipo)?.groupValues?.get(1)
                ?.let { runCatching { charset(it) }.getOrNull() } ?: Charsets.UTF_8
            val texto = String(bytes, charset)
            val convertido = enderecosCompletos(CssCompat.converter(texto), c.url.toString())
            val cab = LinkedHashMap<String, String>()
            c.headerFields.forEach { (k, vs) ->
                if (k == null || vs.isNullOrEmpty()) return@forEach
                if (k.equals("Content-Length", true) || k.equals("Content-Encoding", true) || k.equals("Transfer-Encoding", true) ||
                    k.equals("Content-Type", true) || k.equals("Set-Cookie", true)) return@forEach
                cab[k] = vs.joinToString(", ")
            }
            // visual pedido com "crossorigin": sem esta permissão o navegador recusa o arquivo (e o site
            // pode recarregar tentando de novo). Usa a origem de quem pediu, como o servidor responderia.
            cab.keys.filter { it.startsWith("Access-Control-", true) || it.equals("Cache-Control", true) }.forEach { cab.remove(it) }
            cab["Cache-Control"] = "max-age=3600"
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
    }.onFailure { motivo = (it.javaClass.simpleName + ": " + it.message.orEmpty()).take(80) }.getOrNull()
}
