package com.meuapp.player

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Navegador invisível no TeraBox, com o login da aba Site: repete um pedido do jeito que a página
 * faria, para quando o TeraBox não aceita o pedido direto do app. Abre só um endereço leve do site
 * (não a página inteira), atende um pedido por vez e se fecha sozinho depois de 45 s parado.
 */
object TeraWeb {
    private val principal = Handler(Looper.getMainLooper())
    private val trava = Any()
    private var web: WebView? = null       // só na linha principal
    private var aberto: String? = null
    private var numero = 0
    private val fechar = Runnable { web?.let { runCatching { it.stopLoading(); it.destroy() } }; web = null; aberto = null }

    /** (código HTTP, texto) de [url], que tem que ser do site [origem]. Chamar fora da linha principal. */
    fun pegar(ctx: Context, origem: String, url: String, ua: String): Pair<Int, String> = synchronized(trava) {
        check(Looper.myLooper() != Looper.getMainLooper()) { "TeraWeb fora da linha principal" }
        val fim = CountDownLatch(1)
        var texto: String? = null
        val limite = System.currentTimeMillis() + 40_000
        val n = ++numero
        principal.post {
            try {
                principal.removeCallbacks(fechar)
                val pedido = "(function(){var r=window.__mpR=window.__mpR||{};fetch(${JSONArray().put(url).toString().drop(1).dropLast(1)},{credentials:'include'})" +
                    ".then(function(x){return x.text().then(function(t){r[$n]=JSON.stringify({s:x.status,t:t});});})" +
                    ".catch(function(e){r[$n]=JSON.stringify({s:0,t:String(e&&e.message||e)});});})()"
                fun ler(w: WebView) {
                    w.evaluateJavascript("(function(){var r=window.__mpR||{},t=r[$n]||null;if(t)delete r[$n];return t;})()") { v ->
                        texto = runCatching { JSONTokener(v).nextValue() as? String }.getOrNull()
                        if (texto != null || System.currentTimeMillis() > limite) fim.countDown() else principal.postDelayed({ if (web === w) ler(w) else fim.countDown() }, 250)
                    }
                }
                val pronto = web
                if (pronto != null && aberto == origem) { pronto.evaluateJavascript(pedido, null); ler(pronto) }
                else { fechar.run(); abrir(ctx, origem, ua) { w -> w.evaluateJavascript(pedido, null); ler(w) } }
            } catch (e: Throwable) { fechar.run(); fim.countDown() }
        }
        fim.await(45, TimeUnit.SECONDS)
        principal.post { principal.removeCallbacks(fechar); principal.postDelayed(fechar, if (texto == null) 0L else 45_000L) }
        val o = JSONObject(texto ?: throw IOException("sem resposta"))
        if (o.optInt("s") == 0) throw IOException("falhou (${o.optString("t").take(80)})")
        o.optInt("s") to o.optString("t")
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun abrir(ctx: Context, origem: String, ua: String, depois: (WebView) -> Unit) {
        val w = WebView(ctx.applicationContext)
        web = w
        w.settings.javaScriptEnabled = true
        w.settings.domStorageEnabled = true
        w.settings.blockNetworkImage = true
        w.settings.userAgentString = ua
        var foi = false
        w.webViewClient = object : WebViewClient() {
            override fun onPageFinished(v: WebView, u: String) {
                if (foi || web !== v) return
                foi = true; aberto = origem
                depois(v)
            }
            override fun onRenderProcessGone(v: WebView, d: android.webkit.RenderProcessGoneDetail?): Boolean { if (web === v) fechar.run(); return true }
        }
        w.loadUrl("$origem/robots.txt")
    }
}
