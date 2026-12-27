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
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/**
 * Login no site oficial do pCloud.
 *  - normal: autorização do app (OAuth); ao tocar em "Permitir", guarda o acesso e fecha;
 *  - "site": entrar no próprio site (my.pcloud.com) — o app pega a chave de sessão do
 *    site, que libera a conversão de vídeo para qualidade menor (o acesso OAuth não libera).
 *
 * Navegador interno antigo: a página recebe os complementos e o JavaScript traduzido ([CompatSite]); se mesmo assim ela
 * ficar vazia, o login pode ser feito no navegador, e a volta chega por [PcloudVoltaActivity].
 */
class PcloudLoginActivity : AppCompatActivity() {

    private var concluindo = false
    private val principal = android.os.Handler(android.os.Looper.getMainLooper())
    private val testadas = HashSet<String>()
    @Volatile private var conferindo = false
    private val doSite by lazy { intent.getBooleanExtra("site", false) }
    private lateinit var web: WebView
    private lateinit var carregando: ProgressBar
    private var aviso: androidx.appcompat.app.AlertDialog? = null
    private var dispensado = false
    private var naFrente = false
    /** Quando a página atual terminou de abrir (0 = ainda abrindo). */
    private var abriuEm = 0L
    private val erros = LinkedHashSet<String>()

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
        web = WebView(this)
        carregando = ProgressBar(this)
        raiz.addView(web)
        raiz.addView(carregando, FrameLayout.LayoutParams(-2, -2, android.view.Gravity.CENTER))
        setContentView(raiz)
        title = "Conectar ao pCloud"

        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        val complementos = CompatSite.codigoComplementos(this)
        if (complementos != null && WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT))
            runCatching { WebViewCompat.addDocumentStartJavaScript(web, complementos, setOf("https://*.pcloud.com")) }
        web.webChromeClient = object : android.webkit.WebChromeClient() {
            // guarda o motivo, para o relatório, se a página não montar o formulário
            override fun onConsoleMessage(m: android.webkit.ConsoleMessage?): Boolean {
                if (m?.messageLevel() == android.webkit.ConsoleMessage.MessageLevel.ERROR && erros.size < 4)
                    erros += Registro.semSegredos(m.message().orEmpty()).take(130) +
                        " (${runCatching { android.net.Uri.parse(m.sourceId()).lastPathSegment }.getOrNull()?.take(40)}:${m.lineNumber()})"
                return false
            }
        }
        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): android.webkit.WebResourceResponse? =
                CompatSite.jsTraduzido(applicationContext, request, "pcloud.com")

            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                abriuEm = 0; erros.clear()
                if (complementos != null) runCatching { view?.evaluateJavascript(complementos, null) }
            }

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
                abriuEm = android.os.SystemClock.elapsedRealtime()
                if (url != null && url.startsWith(Pcloud.RETORNO)) concluir(url)
            }
        }
        val volta = intent.getStringExtra(VOLTA)
        if (volta != null) { concluir(volta); return }
        vigiar()
        if (doSite) {
            title = "Entrar no pCloud"
            web.loadUrl("https://my.pcloud.com/#page=login")
            conferirSite(web)
        } else web.loadUrl(Pcloud.urlLogin())
    }

    /** Volta do navegador com esta tela ainda aberta. */
    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra(VOLTA)?.let(::concluir)
    }

    override fun onResume() { super.onResume(); naFrente = true }
    override fun onPause() { naFrente = false; super.onPause() }

    /** Página aberta e vazia (só o logotipo) por alguns segundos: oferece outro caminho; se o formulário aparecer, o aviso some. */
    private fun vigiar() {
        if (isFinishing || concluindo) return
        principal.postDelayed(::vigiar, 1500)
        if (abriuEm == 0L || !naFrente || dispensado || android.os.SystemClock.elapsedRealtime() - abriuEm < 7000) return
        runCatching {
            web.evaluateJavascript(TEM_CONTEUDO) { r ->
                if (isFinishing || concluindo || !naFrente || abriuEm == 0L) return@evaluateJavascript
                if (r == "false") avisar() else { aviso?.dismiss(); aviso = null }
            }
        }
    }

    private fun avisar() {
        if (aviso != null) return
        Registro.erro(applicationContext, "pCloud", "a página de login ficou vazia (navegador interno ${CompatSite.versaoNavegador(this)}): " +
            (erros.joinToString(" | ").ifEmpty { "sem erro anotado" }))
        val j = Janela(this).setTitle("A página do pCloud não abriu")
            .setNeutralButton("Tentar de novo") { _, _ -> aviso = null; abriuEm = 0; carregando.visibility = android.view.View.VISIBLE; web.reload() }
            .setNegativeButton("Voltar") { _, _ -> finish() }
            .setOnCancelListener { dispensado = true; aviso = null }
        if (doSite) j.setMessage("O navegador interno deste celular não conseguiu mostrar o login do site. " +
            "Sem ele, as aulas do pCloud continuam tocando, na qualidade original.")
        else j.setMessage("O navegador interno deste celular não conseguiu mostrar o login. Você pode entrar pelo navegador: " +
            "faça o login, toque em permitir (Allow) e o Meu Player abre de novo, já conectado.")
            .setPositiveButton("Entrar pelo navegador") { _, _ -> aviso = null; entrarPeloNavegador() }
        aviso = j.show()
    }

    private fun entrarPeloNavegador() {
        val url = Pcloud.urlLoginFora(this)
        if (!NavegadorModerno.instalado(this)) {
            val abriu = runCatching { startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))) }.isSuccess
            if (abriu) return
        }
        NavegadorModerno.abrir(this, url)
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
        aviso?.dismiss()
        super.onDestroy()
    }

    private fun concluir(link: String) {
        if (concluindo) return
        concluindo = true
        aviso?.dismiss(); aviso = null
        web.visibility = android.view.View.INVISIBLE
        carregando.visibility = android.view.View.VISIBLE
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
                // o app foi fechado enquanto o login era feito no navegador: não deixa a pessoa numa tela vazia
                if (isTaskRoot) startActivity(android.content.Intent(this, PlaylistsActivity::class.java))
                finish()
            }
        }.start()
    }

    companion object {
        const val VOLTA = "volta"
        private const val TEM_CONTEUDO = "(function(){try{if((document.body.innerText||'').trim().length>30)return true;" +
            "var c=document.querySelectorAll('input,button,iframe');for(var i=0;i<c.length;i++)if(c[i].offsetHeight>0)return true;return false}catch(e){return true}})()"
    }
}

/** Recebe do navegador a volta do login do pCloud, confere que foi este app que pediu e entrega à tela de login. */
class PcloudVoltaActivity : android.app.Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val link = intent?.dataString.orEmpty()
        if (Pcloud.voltaValida(this, link)) startActivity(android.content.Intent(this, PcloudLoginActivity::class.java)
            .putExtra(PcloudLoginActivity.VOLTA, link)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP))
        else Toast.makeText(applicationContext, "Esse login do pCloud venceu. Comece de novo pelo Meu Player.", Toast.LENGTH_LONG).show()
        finish()
    }
}
