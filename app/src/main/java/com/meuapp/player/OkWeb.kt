package com.meuapp.player

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONObject
import org.json.JSONTokener
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Navegador invisível no OK.ru (com o login da aba Site), para o que só a página consegue:
 *  - rolar um álbum grande até aparecerem todos os vídeos;
 *  - pedir o endereço de envio de um vídeo (/dk?cmd=videoCommand&a=GUI), que o site
 *    só aceita com o código "TKN" que a própria página usa nos pedidos dela.
 * Uma página por vez; roda fora da thread principal (espera o resultado).
 */
object OkWeb {
    private val principal = Handler(Looper.getMainLooper())
    private val trava = Any()

    /** Antes dos scripts da página: anota o TKN e o "gwt.requested" que a página usa. */
    private const val GANCHO = """(function(){
  if (window.__mpOkG) return; window.__mpOkG = 1;
  function tk(v){ try { if (v && String(v).length > 8) window.__mpTkn = String(v); } catch(e){} }
  function gw(b){ try { var m = String(b).match(/gwt\.requested=([^&]+)/); if (m) window.__mpGwt = decodeURIComponent(m[1]); } catch(e){} }
  var sh = XMLHttpRequest.prototype.setRequestHeader;
  XMLHttpRequest.prototype.setRequestHeader = function(n, v){ if (String(n).toUpperCase() === 'TKN') tk(v); return sh.apply(this, arguments); };
  var sd = XMLHttpRequest.prototype.send;
  XMLHttpRequest.prototype.send = function(b){
    if (typeof b === 'string') gw(b);
    var x = this; try { x.addEventListener('load', function(){ try { tk(x.getResponseHeader('TKN')); } catch(e){} }); } catch(e){}
    return sd.apply(this, arguments);
  };
  var of = window.fetch;
  if (of) window.fetch = function(u, o){
    try {
      var h = o && o.headers;
      if (h) { if (typeof h.get === 'function') tk(h.get('TKN')); else for (var k in h) if (String(k).toUpperCase() === 'TKN') tk(h[k]); }
      if (o && typeof o.body === 'string') gw(o.body);
    } catch(e){}
    return of.apply(this, arguments).then(function(r){ try { tk(r.headers.get('TKN')); } catch(e){} return r; });
  };
})();"""

    /**
     * Abre [url] e, quando a página terminar de carregar, roda [js] — que deve pôr o
     * resultado (texto) em window.__mpRes. Devolve esse texto (ou null no tempo-limite).
     */
    @SuppressLint("SetJavaScriptEnabled")
    private fun rodar(ctx: Context, url: String, js: String, limiteMs: Long): String? = synchronized(trava) {
        check(Looper.myLooper() != Looper.getMainLooper()) { "OkWeb fora da thread principal" }
        val pronto = CountDownLatch(1)
        var resultado: String? = null
        var web: WebView? = null
        val inicio = System.currentTimeMillis()
        principal.post {
            try {
                val w = WebView(ctx.applicationContext)
                web = w
                w.settings.javaScriptEnabled = true
                w.settings.domStorageEnabled = true
                w.settings.mediaPlaybackRequiresUserGesture = true
                w.settings.blockNetworkImage = true
                w.settings.userAgentString = Ok.ua(ctx)
                // sem janela: dá um tamanho de celular para a página montar e rolar
                w.measure(android.view.View.MeasureSpec.makeMeasureSpec(1080, android.view.View.MeasureSpec.EXACTLY),
                    android.view.View.MeasureSpec.makeMeasureSpec(2340, android.view.View.MeasureSpec.EXACTLY))
                w.layout(0, 0, 1080, 2340)
                if (androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.DOCUMENT_START_SCRIPT))
                    runCatching { androidx.webkit.WebViewCompat.addDocumentStartJavaScript(w, GANCHO, setOf("https://ok.ru", "https://m.ok.ru")) }
                var rodou = false
                fun ler() {
                    w.evaluateJavascript("window.__mpRes||null") { r ->
                        val t = runCatching { JSONTokener(r).nextValue() as? String }.getOrNull()
                        if (t != null) { resultado = t; pronto.countDown() }
                        else if (System.currentTimeMillis() - inicio < limiteMs) principal.postDelayed({ ler() }, 500)
                        else pronto.countDown()
                    }
                }
                w.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(v: WebView, u: String) {
                        if (rodou) return
                        rodou = true
                        // sem o gancho (WebView antigo): põe agora, antes do nosso script
                        principal.postDelayed({
                            w.evaluateJavascript(GANCHO + "\n" + js, null)
                            principal.postDelayed({ ler() }, 600)
                        }, 1200)
                    }
                }
                w.loadUrl(url)
            } catch (e: Throwable) {
                Registro.info(ctx, "OK.ru", "navegador invisível: ${e.javaClass.simpleName}: ${e.message}")
                pronto.countDown()
            }
        }
        pronto.await(limiteMs + 15_000, TimeUnit.MILLISECONDS)
        principal.post { web?.let { runCatching { it.stopLoading(); it.destroy() } } }
        resultado
    }

    /** Rola a página do álbum até aparecerem [esperado] vídeos (ou parar de aparecer novos). */
    fun cartoesRolando(ctx: Context, album: String, esperado: Int): List<Ok.Cartao> {
        val js = """(function(){
  window.__mpRes = null; var ant = -1, parado = 0, voltas = 0;
  function cartoes(){
    var r = [], vis = {};
    Array.prototype.slice.call(document.querySelectorAll('.vid-card_cnt_w')).forEach(function(c){
      var m = (c.id || '').match(/movie_\d+_(\d{6,})C/);
      var a = c.querySelector('a[href*="/video/"]');
      if (!m && a) m = (a.getAttribute('href') || '').match(/\/video\/(\d{6,})/);
      if (!m || vis[m[1]]) return; vis[m[1]] = 1;
      var h = a ? (a.getAttribute('href') || '') : '';
      var img = c.querySelector('img[alt]'), d = c.querySelector('.vid-card_duration');
      r.push({ id: m[1], t: img ? img.getAttribute('alt') : '', d: d ? d.textContent.trim() : '', al: h.indexOf('$album') >= 0 });
    });
    return r;
  }
  function passo(){
    var r = cartoes();
    if (r.length === ant) parado++; else { parado = 0; ant = r.length; }
    if (r.length >= $esperado || parado >= 6 || voltas++ > 120) { window.__mpRes = JSON.stringify(r); return; }
    window.scrollTo(0, document.body.scrollHeight);
    var mais = document.querySelector('.js-show-more, .show-more, [data-l*="showMore"], .link-show-more');
    if (mais && parado >= 2) try { mais.click(); } catch(e) {}
    setTimeout(passo, 1200);
  }
  passo();
})();"""
        val txt = rodar(ctx, "${Ok.SITE}/video/$album", js, 150_000) ?: throw IOException("a página do álbum não respondeu")
        val a = org.json.JSONArray(txt)
        val todos = (0 until a.length()).mapNotNull { a.optJSONObject(it) }
        val doAlbum = todos.filter { it.optBoolean("al") }.ifEmpty { todos }
        return doAlbum.map { o ->
            val d = o.optString("d").split(':').mapNotNull { it.trim().toIntOrNull() }.fold(0) { s, n -> s * 60 + n }
            Ok.Cartao(o.optString("id"), o.optString("t").trim().ifBlank { "Vídeo ${o.optString("id")}" }, d)
        }
    }

    class Envio(val movieId: String, val url: String)

    /**
     * Pede ao OK.ru um vídeo novo (com o nome [arquivo]) no álbum [album] e o endereço
     * para mandar o arquivo. Como o site faz ao escolher um arquivo na página de vídeos.
     */
    fun pedirEnvio(ctx: Context, arquivo: String, album: String?): Envio {
        val nome = JSONObject.quote(arquivo)
        val alb = JSONObject.quote(album.orEmpty())
        val js = """(function(){
  window.__mpRes = null; var t0 = Date.now();
  function pedir(albumId, depois){
    var corpo = 'filenames=' + encodeURIComponent($nome) + (window.__mpGwt ? '&gwt.requested=' + encodeURIComponent(window.__mpGwt) : '');
    var h = { 'Content-Type': 'application/x-www-form-urlencoded', 'X-Requested-With': 'XMLHttpRequest', 'Accept': '*/*' };
    if (window.__mpTkn) h.TKN = window.__mpTkn;
    var u = '/dk?cmd=videoCommand&a=GUI' + (albumId ? '&albumId=' + encodeURIComponent(albumId) : '');
    fetch(u, { method: 'POST', credentials: 'include', headers: h, body: corpo })
      .then(function(r){ return r.text().then(function(t){ depois({ s: r.status, t: t }); }); })
      .catch(function(e){ depois({ s: 0, t: String(e) }); });
  }
  function ok(t){ try { var j = JSON.parse(t); return Array.isArray(j) && j[0] && j[0].url; } catch(e) { return false; } }
  function ir(){
    if (!window.__mpTkn && Date.now() - t0 < 9000) { setTimeout(ir, 400); return; }
    var alb = $alb;
    pedir(alb, function(r){
      // o álbum pode ir com ou sem o "c" na frente: tenta o outro jeito antes de desistir
      if (ok(r.t) || !alb) { r.tk = !!window.__mpTkn; r.g = !!window.__mpGwt; window.__mpRes = JSON.stringify(r); return; }
      var outro = alb.charAt(0) === 'c' ? alb.slice(1) : 'c' + alb;
      pedir(outro, function(r2){ r2.tk = !!window.__mpTkn; r2.g = !!window.__mpGwt; r2.alt = 1; window.__mpRes = JSON.stringify(ok(r2.t) ? r2 : r); });
    });
  }
  ir();
})();"""
        val txt = rodar(ctx, "${Ok.SITE}/video/manager", js, 40_000)
            ?: throw IOException("O OK.ru não respondeu (página de vídeos). Confira a internet e o login na aba Site.")
        val r = JSONObject(txt)
        val corpo = r.optString("t")
        val arr = runCatching { org.json.JSONArray(corpo) }.getOrNull()
        val o = arr?.optJSONObject(0)
        val url = o?.optString("url").orEmpty()
        val mid = o?.optString("movieId").orEmpty()
        if (!url.startsWith("http") || mid.isBlank()) {
            Registro.info(ctx, "OK.ru", "pedido de envio recusado: HTTP ${r.optInt("s")} · TKN ${if (r.optBoolean("tk")) "sim" else "não"} · " +
                "gwt ${if (r.optBoolean("g")) "sim" else "não"} · resposta: ${corpo.replace(Regex("sig=[^&\"]+"), "sig=•••").take(160)}")
            if (corpo.contains("anonym", true) || r.optInt("s") == 401 || r.optInt("s") == 403)
                throw SemLogin("Entre no OK.ru pela aba Site (com login) e tente de novo.")
            throw IOException("O OK.ru não deu o endereço de envio (HTTP ${r.optInt("s")}).")
        }
        if (r.optInt("alt") == 1) Registro.info(ctx, "OK.ru", "álbum aceito no formato alternativo")
        return Envio(mid, url)
    }
}
