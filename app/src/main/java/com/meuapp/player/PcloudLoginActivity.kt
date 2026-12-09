package com.meuapp.player

import android.annotation.SuppressLint
import android.graphics.Color
import android.os.Bundle
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/**
 * Login no site oficial do pCloud.
 *  - normal: autorização do app (OAuth); ao tocar em "Permitir", guarda o acesso e fecha;
 *  - "site": entrar no próprio site (my.pcloud.com) — o app pega a chave de sessão do
 *    site, que libera a conversão de vídeo para qualidade menor (o acesso OAuth não libera).
 */
class PcloudLoginActivity : AppCompatActivity() {

    private var concluindo = false
    private val principal = android.os.Handler(android.os.Looper.getMainLooper())
    private val testadas = HashSet<String>()
    @Volatile private var conferindo = false

    /** Procura a chave que o site deixa: cookie, endereços das chamadas à API e armazenamento. */
    private val procurar = """
        (function(){try{
          var m = document.cookie.match(/(?:^|; )pcauth=([^;]+)/);
          if (m) return 'c|' + m[1];
          var es = performance.getEntriesByType('resource');
          for (var i = es.length - 1; i >= 0; i--) {
            var u = es[i].name;
            var x = u.match(/[?&]auth=([^&#]+)/);
            if (x && /pcloud\.com/.test(u)) return 'r|' + u.split('/')[2] + '|' + x[1];
          }
          for (var k in localStorage) {
            if (/auth/i.test(k)) {
              var v = localStorage.getItem(k);
              if (v && v.length > 20 && v.length < 90 && !/[\s{}"]/.test(v)) return 'l|' + v;
            }
          }
        }catch(e){} return '';})()
    """.trimIndent()

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val raiz = FrameLayout(this).apply { setBackgroundColor(Color.WHITE) }
        ViewCompat.setOnApplyWindowInsetsListener(raiz) { v, ins ->
            val b = ins.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            ins
        }
        val web = WebView(this)
        val carregando = ProgressBar(this)
        raiz.addView(web)
        raiz.addView(carregando, FrameLayout.LayoutParams(-2, -2, android.view.Gravity.CENTER))
        setContentView(raiz)
        title = "Conectar ao pCloud"

        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val u = request?.url?.toString() ?: return false
                if (u.startsWith(Pcloud.RETORNO)) {
                    concluir(u)
                    return true
                }
                return false
            }

            // motor da página encerrado pelo Android: fecha só esta tela (sem derrubar o app)
            override fun onRenderProcessGone(view: WebView?, detail: android.webkit.RenderProcessGoneDetail?): Boolean {
                Registro.erro(applicationContext, "pCloud", "O motor da página de login foi encerrado; tela fechada")
                runCatching { (view?.parent as? android.view.ViewGroup)?.removeView(view); view?.destroy() }
                if (!isFinishing) { Toast.makeText(this@PcloudLoginActivity, "A página de login fechou. Tente de novo.", Toast.LENGTH_LONG).show(); finish() }
                return true
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                carregando.visibility = android.view.View.GONE
                if (url != null && url.startsWith(Pcloud.RETORNO)) concluir(url)
            }
        }
        if (intent.getBooleanExtra("site", false)) {
            title = "Entrar no pCloud"
            web.loadUrl("https://my.pcloud.com/#page=login")
            conferirSite(web)
        } else web.loadUrl(Pcloud.urlLogin())
    }

    /** Modo "site": a cada pouco procura a chave de sessão; achou e o pCloud aceitou, fecha. */
    private fun conferirSite(web: WebView) {
        if (isFinishing || concluindo) return
        principal.postDelayed({ conferirSite(web) }, 1200)
        if (conferindo) return
        web.evaluateJavascript(procurar) { bruto ->
            val r = bruto?.trim()?.removeSurrounding("\"").orEmpty()
            val achados = ArrayList<Pair<String?, String>>()
            if (r.isNotEmpty()) {
                val p = r.split('|')
                if (p[0] == "r" && p.size >= 3) achados += p[1] to p[2] else if (p.size >= 2) achados += null to p[1]
            }
            // o Android também lê os cookies protegidos que o JavaScript não vê
            android.webkit.CookieManager.getInstance().getCookie("https://my.pcloud.com")?.let { ck ->
                Regex("(?:^|;\\s*)pcauth=([^;]+)").find(ck)?.let { achados += null to it.groupValues[1] }
            }
            val novos = achados.map { (h, c) -> h to android.net.Uri.decode(c) }.filter { testadas.add(it.second) }
            if (novos.isEmpty()) return@evaluateJavascript
            conferindo = true
            Thread {
                val ok = novos.any { (h, c) -> runCatching { Pcloud.entrarComChaveDoSite(applicationContext, c, h) }.getOrDefault(false) }
                runOnUiThread {
                    conferindo = false
                    if (ok && !concluindo && !isFinishing) {
                        concluindo = true
                        Toast.makeText(this, "Pronto: conversão de vídeo liberada", Toast.LENGTH_SHORT).show()
                        setResult(RESULT_OK)
                        finish()
                    }
                }
            }.start()
        }
    }

    override fun onDestroy() {
        principal.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun concluir(link: String) {
        if (concluindo) return
        concluindo = true
        Thread {
            val erro = runCatching { Pcloud.concluirLogin(applicationContext, link) }.exceptionOrNull()
            // a página de autorização também pode deixar a sessão do site: aproveita (libera a conversão)
            if (erro == null) runCatching { Pcloud.chaveDosCookies(applicationContext) }
            runOnUiThread {
                if (erro == null) {
                    Toast.makeText(this, "pCloud conectado", Toast.LENGTH_SHORT).show()
                    setResult(RESULT_OK)
                } else {
                    Toast.makeText(this, erro.message ?: "Falha no login", Toast.LENGTH_LONG).show()
                }
                finish()
            }
        }.start()
    }
}
