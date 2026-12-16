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

    class Albuns(val cartoes: List<Ok.Cartao>, val diag: String)

    /**
     * Lê o álbum inteiro pela própria página: o site carrega os próximos vídeos pelo bloco
     * "Loader" (VideoAlbumBlock, parâmetro st.lastelem) — o app faz o mesmo pedido, página
     * por página, com o código TKN da página. Se isso não andar, rola a página como reserva.
     */
    fun cartoesRolando(ctx: Context, album: String, esperado: Int): Albuns {
        val js = """(function(){
  window.__mpRes = null; var t0 = Date.now(), diag = [], vis = {}, todos = [];
  function lim(t, n){ t = String(t == null ? '' : t); return t.length > n ? t.slice(0, n) + '…' : t; }
  function add(id, t, d, al){ if (!id || vis[id]) return false; vis[id] = 1; todos.push({ id: id, t: t || '', d: d || '', al: !!al }); return true; }
  function doDom(){
    var n = 0;
    Array.prototype.slice.call(document.querySelectorAll('.vid-card_cnt_w')).forEach(function(c){
      var m = (c.id || '').match(/movie_\d+_(\d{6,})C/);
      var a = c.querySelector('a[href*="/video/"]');
      if (!m && a) m = (a.getAttribute('href') || '').match(/\/video\/(\d{6,})/);
      if (!m) return;
      var h = a ? (a.getAttribute('href') || '') : '';
      var img = c.querySelector('img[alt]'), d = c.querySelector('.vid-card_duration');
      if (add(m[1], img ? img.getAttribute('alt') : '', d ? d.textContent.trim() : '', h.indexOf('$album') >= 0)) n++;
    });
    return n;
  }
  function doHtml(html){
    var n = 0, partes = String(html).split('class="vid-card_cnt_w"');
    for (var i = 1; i < partes.length; i++) {
      var p = partes[i].slice(0, 8000);
      var m = p.match(/movie_\d+_(\d{6,})C/) || p.match(/\/video\/(\d{6,})[?"]/);
      if (!m) continue;
      var alt = p.match(/alt="([^"]*)"/), d = p.match(/vid-card_duration">\s*([\d:]+)\s*</);
      var t = alt ? alt[1].replace(/&quot;/g,'"').replace(/&#39;/g,"'").replace(/&amp;/g,'&').replace(/&lt;/g,'<').replace(/&gt;/g,'>') : '';
      if (add(m[1], t, d ? d[1] : '', p.indexOf('$album') >= 0)) n++;
    }
    return n;
  }
  // valor do "último elemento" (cursor da próxima página), onde quer que o site o ponha
  function ultimo(raiz, html, nome){
    var rx = /data-last-?elem(?:ent)?="([^"]+)"/i, m;
    if (html) {
      m = String(html).match(rx); if (m) return { v: m[1], de: 'resposta: atributo' };
      m = String(html).match(new RegExp(nome.replace('.', '\\.') + '=([^&"\\s]+)')); if (m) return { v: decodeURIComponent(m[1]), de: 'resposta: ' + nome };
    }
    if (raiz) {
      var els = [raiz].concat(Array.prototype.slice.call(raiz.querySelectorAll('*')));
      for (var i = els.length - 1; i >= 0; i--) {
        var at = els[i].attributes || [];
        for (var k = 0; k < at.length; k++) if (/last-?elem/i.test(at[k].name) && at[k].value) return { v: at[k].value, de: 'página: ' + at[k].name };
      }
      var inp = raiz.querySelector('input[name="' + nome + '"]'); if (inp && inp.value) return { v: inp.value, de: 'página: campo' };
    }
    return null;
  }
  function rolar(){
    var ant = -1, parado = 0, voltas = 0;
    (function passo(){
      doDom();
      if (todos.length === ant) parado++; else { parado = 0; ant = todos.length; }
      if (todos.length >= $esperado || parado >= 6 || voltas++ > 80) { diag.push('rolagem: ' + todos.length); fim(); return; }
      window.scrollTo(0, document.body.scrollHeight);
      setTimeout(passo, 1200);
    })();
  }
  function fim(){ window.__mpRes = JSON.stringify({ c: todos, diag: diag.join(' | ') }); }
  function ir(){
    if (!window.__mpTkn && Date.now() - t0 < 9000) { setTimeout(ir, 400); return; }
    doDom();
    var ld = document.querySelector('[data-module="Loader"][data-block="VideoAlbumBlock"]') || document.querySelector('[data-module="Loader"][data-url*="$album"]');
    if (!ld) { diag.push('sem Loader na página'); rolar(); return; }
    var url = ld.getAttribute('data-url'), nome = ld.getAttribute('data-dynamic') || 'st.lastelem';
    var pagina = parseInt(ld.getAttribute('data-page') || '1', 10) || 1;
    var u = ultimo(ld.parentElement || ld, null, nome) || ultimo(document.body, null, nome);
    diag.push('Loader: ' + lim(url, 120) + ' · ' + nome + ' · pág ' + pagina + ' · cursor ' + (u ? u.de : 'não achei (uso o último vídeo)') +
      ' · TKN ' + (window.__mpTkn ? 'sim' : 'não') + ' · gwt ' + (window.__mpGwt ? 'sim' : 'não'));
    var cursor = u ? u.v : (todos.length ? todos[todos.length - 1].id : '');
    var voltas = 0, semNovos = 0;
    (function proxima(){
      if (todos.length >= $esperado || voltas++ >= 60 || !cursor) { fim(); return; }
      pagina++;
      var corpo = 'fetch=false&st.page=' + pagina + '&' + nome + '=' + encodeURIComponent(cursor) +
        (window.__mpGwt ? '&gwt.requested=' + encodeURIComponent(window.__mpGwt) : '');
      var h = { 'Content-Type': 'application/x-www-form-urlencoded', 'X-Requested-With': 'XMLHttpRequest' };
      if (window.__mpTkn) h.TKN = window.__mpTkn;
      var alvo = url + (url.indexOf('?') >= 0 ? '&' : '?') + 'st.page=' + pagina + '&' + nome + '=' + encodeURIComponent(cursor);
      fetch(alvo, { method: 'POST', credentials: 'include', headers: h, body: corpo }).then(function(r){
        var hdr = null; try { hdr = r.headers.get(nome) || r.headers.get('lastelem'); } catch(e){}
        return r.text().then(function(t){
          var n = doHtml(t);
          if (voltas <= 2) diag.push('pág ' + pagina + ': HTTP ' + r.status + ' · ' + t.length + ' car. · +' + n);
          var nu = hdr ? { v: hdr, de: 'cabeçalho' } : ultimo(null, t, nome);
          var novoCursor = nu ? nu.v : (n > 0 ? todos[todos.length - 1].id : '');
          if (n === 0) semNovos++; else semNovos = 0;
          if (semNovos >= 2 || !novoCursor || novoCursor === cursor && n === 0) {
            if (todos.length < $esperado && voltas <= 2) { diag.push('páginas não vieram: rolando'); rolar(); return; }
            fim(); return;
          }
          cursor = novoCursor; setTimeout(proxima, 250);
        });
      }).catch(function(e){ diag.push('erro: ' + String(e)); rolar(); });
    })();
  }
  ir();
})();"""
        val txt = rodar(ctx, "${Ok.SITE}/video/$album", js, 180_000) ?: throw IOException("a página do álbum não respondeu")
        val o = JSONObject(txt)
        val a = o.optJSONArray("c") ?: org.json.JSONArray()
        val todos = (0 until a.length()).mapNotNull { a.optJSONObject(it) }
        val doAlbum = todos.filter { it.optBoolean("al") }.let { if (it.size * 2 >= todos.size) it else todos }
        return Albuns(doAlbum.map { c ->
            val d = c.optString("d").split(':').mapNotNull { it.trim().toIntOrNull() }.fold(0) { s, n -> s * 60 + n }
            Ok.Cartao(c.optString("id"), c.optString("t").trim().ifBlank { "Vídeo ${c.optString("id")}" }, d)
        }, o.optString("diag"))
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
