package com.meuapp.player

import android.Manifest
import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.ContentValues
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.ImageButton
import kotlin.math.abs
import java.io.File
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.*
import android.widget.FrameLayout
import android.widget.ProgressBar
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

class MainActivity : AppCompatActivity() {

    companion object {
        private const val URL_INICIAL = "https://cj.estrategia.com"
    }

    private lateinit var webView: WebView
    private lateinit var progress: ProgressBar
    private lateinit var chromeClient: WebChromeClient
    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null

    private val injectJs: String by lazy {
        assets.open("inject.js").bufferedReader().use { it.readText() }
    }

    /** true enquanto o player próprio (inject.js) estiver aberto em tela cheia */
    private var playerAberto = false

    /** Ponte chamada pelo inject.js (window.MeuPlayerApp). */
    inner class Ponte {
        @JavascriptInterface
        fun playerAberto(aberto: Boolean) = runOnUiThread {
            playerAberto = aberto
            atualizarBotao()
            if (aberto) entrarTelaCheia() else sairTelaCheia()
        }

        @JavascriptInterface
        fun girar(paisagem: Boolean) = runOnUiThread {
            if (!playerAberto) return@runOnUiThread
            requestedOrientation =
                if (paisagem) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }

        /** Chamado pelo botão de download do player. */
        @JavascriptInterface
        fun baixarVideo(src: String, titulo: String) = runOnUiThread { this@MainActivity.baixarVideo(src, titulo) }

        /** Recebe um arquivo (blob:/data:) já lido pelo JavaScript, em base64. */
        @JavascriptInterface
        fun salvarArquivo(nome: String, mime: String, base64: String) {
            try {
                val bytes = Base64.decode(base64, Base64.DEFAULT)
                salvarEmDownloads(nome, mime.ifEmpty { "application/octet-stream" }, bytes)
                runOnUiThread { aviso("Salvo em Downloads: $nome") }
            } catch (e: Exception) {
                runOnUiThread { aviso("Não foi possível salvar o arquivo") }
            }
        }

        @JavascriptInterface
        fun abrirDownloads() = runOnUiThread { this@MainActivity.abrirDownloads() }

        @JavascriptInterface
        fun aviso(msg: String) = runOnUiThread { this@MainActivity.aviso(msg) }

        @JavascriptInterface
        fun telaLigada(ligada: Boolean) = runOnUiThread {
            if (ligada) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    /** Endereços de vídeo vistos pela WebView (mais antigo → mais recente). */
    private val m3u8Vistas = ArrayList<String>()
    private val mpdVistas = ArrayList<String>()

    /** Cabeçalhos que o site usou nas requisições de vídeo, por servidor. */
    private val cabecalhos = HashMap<String, Map<String, String>>()

    /** Últimas requisições da página (host + caminho), para saber qual vídeo está tocando. */
    private val recentes = ArrayDeque<String>()

    private lateinit var botaoDownloads: ImageButton

    private fun aviso(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    private fun cookies(url: String) = CookieManager.getInstance().getCookie(url)

    private fun abrirDownloads() = startActivity(Intent(this, DownloadsActivity::class.java))

    private fun pedirNotificacoes() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
    }

    private fun lembrar(lista: ArrayList<String>, u: String) = synchronized(lista) {
        lista.remove(u)
        lista.add(u)
        while (lista.size > 30) lista.removeAt(0)
    }

    private fun registrarRequisicao(request: WebResourceRequest) {
        val u = request.url.toString()
        val caminho = (request.url.path ?: "").lowercase()
        when {
            caminho.endsWith(".m3u8") || u.contains(".m3u8", true) -> lembrar(m3u8Vistas, u)
            caminho.endsWith(".mpd") -> lembrar(mpdVistas, u)
        }
        val ehMidia = listOf(".m3u8", ".mpd", ".ts", ".m4s", ".mp4", ".key", ".aac", ".m4a", ".m4v")
            .any { caminho.endsWith(it) } || u.contains(".m3u8", true)
        val host = request.url.host
        if (host != null && !request.isForMainFrame) synchronized(recentes) {
            recentes.addLast(host + (request.url.path ?: ""))
            while (recentes.size > 600) recentes.removeFirst()
        }
        if (ehMidia && host != null) synchronized(cabecalhos) { cabecalhos[host] = HashMap(request.requestHeaders) }
    }

    private fun baixarVideo(src: String, titulo: String) {
        pedirNotificacoes()
        val pedido = JSONObject().apply {
            put("titulo", BaixarService.nomeSeguro(titulo))
            put("src", src)
            put("ua", webView.settings.userAgentString)
            put("referer", webView.url ?: URL_INICIAL)
            put("m3u8", JSONArray(synchronized(m3u8Vistas) { m3u8Vistas.asReversed().toList() }))
            put("recentes", JSONArray(synchronized(recentes) { recentes.reversed().take(400) }))
            put("mpd", JSONArray(synchronized(mpdVistas) { mpdVistas.asReversed().toList() }))
            put("cabecalhos", JSONObject().also { o ->
                synchronized(cabecalhos) { cabecalhos.forEach { (h, m) -> o.put(h, JSONObject(m)) } }
            })
        }
        val ehHls = src.substringBefore('?').lowercase().endsWith(".m3u8") ||
            (!src.startsWith("http") && synchronized(m3u8Vistas) { m3u8Vistas.isNotEmpty() })
        if (!ehHls) {
            iniciarDownload(pedido)
            return
        }
        // Lê as qualidades disponíveis e deixa escolher.
        aviso("Verificando as qualidades disponíveis…")
        Thread {
            val qualidades = runCatching { HlsCliente(pedido) {}.analisar() }.getOrNull()
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (qualidades.isNullOrEmpty() || qualidades.size == 1) {
                    qualidades?.firstOrNull()?.let { escolher(pedido, it) }
                    iniciarDownload(pedido)
                    return@runOnUiThread
                }
                val nomes = qualidades.map { v ->
                    val tam = HlsCliente.tamanhoTexto(v.tamanhoEstimado())
                    v.rotulo() + (if (v.largura > 0) "  (${v.largura}×${v.altura})" else "") +
                        (if (tam.isNotEmpty()) "  ·  ~$tam" else "")
                }.toTypedArray()
                AlertDialog.Builder(this)
                    .setTitle("Qualidade do download")
                    .setItems(nomes) { _, i ->
                        escolher(pedido, qualidades[i])
                        iniciarDownload(pedido)
                    }
                    .setNegativeButton("Cancelar", null)
                    .show()
            }
        }.start()
    }

    private fun escolher(pedido: JSONObject, v: HlsCliente.Variante) {
        pedido.put("variante", v.url)
        pedido.put("audio", v.audio ?: "")
        pedido.put("qualidade", v.rotulo())
    }

    private fun iniciarDownload(pedido: JSONObject) {
        BaixarService.iniciar(this, pedido)
        aviso("Download iniciado — acompanhe em Meus downloads")
    }

    private fun baixarComDownloadManager(
        url: String, ua: String, nome: String, mime: String, pasta: String, subpasta: String = ""
    ) {
        try {
            val req = DownloadManager.Request(Uri.parse(url)).apply {
                setMimeType(mime)
                cookies(url)?.let { addRequestHeader("Cookie", it) }
                addRequestHeader("User-Agent", ua)
                webView.url?.let { addRequestHeader("Referer", it) }
                setTitle(nome)
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                if (Build.VERSION.SDK_INT >= 29) setDestinationInExternalPublicDir(pasta, subpasta + nome)
                else setDestinationInExternalFilesDir(this@MainActivity, pasta, nome)
            }
            (getSystemService(DOWNLOAD_SERVICE) as DownloadManager).enqueue(req)
            aviso("Baixando: $nome")
        } catch (e: Exception) {
            aviso("Não foi possível iniciar o download")
        }
    }

    private fun salvarEmDownloads(nome: String, mime: String, bytes: ByteArray) {
        if (Build.VERSION.SDK_INT >= 29) {
            val cv = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, nome)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            }
            val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv)
                ?: throw IllegalStateException("sem destino")
            contentResolver.openOutputStream(uri)!!.use { it.write(bytes) }
        } else {
            val dir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)!!
            File(dir, nome).writeBytes(bytes)
        }
    }

    /** Downloads disparados pelo próprio site (PDFs, materiais etc.). */
    private fun aoBaixarDoSite(url: String, ua: String, disposicao: String?, mime: String?) {
        val nome = URLUtil.guessFileName(url, disposicao, mime)
        if (url.startsWith("blob:") || url.startsWith("data:")) {
            val js = """
                (function(){
                  fetch(${JSONObject.quote(url)}).then(function(r){return r.blob();}).then(function(b){
                    var fr = new FileReader();
                    fr.onload = function(){
                      MeuPlayerApp.salvarArquivo(${JSONObject.quote(nome)}, b.type || ${JSONObject.quote(mime ?: "")},
                        String(fr.result).split(',')[1] || '');
                    };
                    fr.readAsDataURL(b);
                  }).catch(function(){ MeuPlayerApp.aviso('Não foi possível baixar o arquivo'); });
                })();
            """
            webView.evaluateJavascript(js, null)
            return
        }
        baixarComDownloadManager(url, ua, nome, mime ?: "application/octet-stream", Environment.DIRECTORY_DOWNLOADS)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        webView = findViewById(R.id.webView)
        progress = findViewById(R.id.progress)

        configurarBarras()
        configurarWebView()
        configurarVoltar()
        configurarBotaoDownloads()

        if (savedInstanceState != null) {
            webView.restoreState(savedInstanceState)
        } else {
            webView.loadUrl(URL_INICIAL)
        }
    }

    private fun configurarBarras() {
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root)) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            insets
        }
        WindowInsetsControllerCompat(window, window.decorView)
            .isAppearanceLightStatusBars = false
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configurarWebView() {
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            mediaPlaybackRequiresUserGesture = false
            // Sem zoom: a página fica sempre no tamanho da tela.
            loadWithOverviewMode = false
            useWideViewPort = false
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
            textZoom = 100
        }
        webView.setInitialScale(0)

        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(webView, true)
        }

        webView.addJavascriptInterface(Ponte(), "MeuPlayerApp")
        webView.setDownloadListener { url, ua, disposicao, mime, _ ->
            aoBaixarDoSite(url, ua, disposicao, mime)
        }

        webView.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                super.onPageStarted(view, url, favicon)
                if (playerAberto) {
                    playerAberto = false
                    sairTelaCheia()
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }

            override fun shouldInterceptRequest(
                view: WebView?, request: WebResourceRequest?
            ): WebResourceResponse? {
                if (request != null) runCatching { registrarRequisicao(request) }
                return null
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                view?.evaluateJavascript(injectJs, null)
            }

            override fun shouldOverrideUrlLoading(
                view: WebView?, request: WebResourceRequest?
            ): Boolean {
                val url = request?.url ?: return false
                if (url.scheme == "http" || url.scheme == "https") return false
                try { startActivity(Intent(Intent.ACTION_VIEW, url)) } catch (_: Exception) {}
                return true
            }

            override fun onReceivedError(
                view: WebView?, request: WebResourceRequest?, error: WebResourceError?
            ) {
                if (request?.isForMainFrame != true) return
                val html = """
                    <html><body style="background:#111;color:#eee;font-family:sans-serif;
                    text-align:center;padding-top:40%">
                    <h3>Sem conexão</h3>
                    <button onclick="location.href='${request.url}'"
                      style="padding:12px 24px;font-size:16px;border:0;border-radius:8px">
                      Tentar de novo</button>
                    <br><br>
                    <button onclick="MeuPlayerApp.abrirDownloads()"
                      style="padding:12px 24px;font-size:16px;border:0;border-radius:8px;background:#3ea6ff;color:#fff">
                      Meus downloads</button>
                    </body></html>
                """
                view?.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
            }
        }

        chromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                progress.progress = newProgress
                progress.visibility = if (newProgress < 100) View.VISIBLE else View.GONE
            }

            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                if (customView != null) {
                    callback.onCustomViewHidden()
                    return
                }
                customView = view
                customViewCallback = callback
                view.setBackgroundColor(Color.BLACK)
                (window.decorView as FrameLayout).addView(
                    view,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                )
                webView.visibility = View.GONE
                atualizarBotao()
                entrarTelaCheia()
            }

            override fun onHideCustomView() {
                customView?.let { (window.decorView as FrameLayout).removeView(it) }
                customView = null
                webView.visibility = View.VISIBLE
                customViewCallback?.onCustomViewHidden()
                customViewCallback = null
                atualizarBotao()
                sairTelaCheia()
            }
        }
        webView.webChromeClient = chromeClient
    }

    private fun configurarVoltar() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    customView != null -> chromeClient.onHideCustomView()
                    playerAberto -> webView.evaluateJavascript(
                        "window.__mp && window.__mp.fechar()", null
                    )
                    webView.canGoBack() -> webView.goBack()
                    else -> {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    }
                }
            }
        })
    }

    /** Botão flutuante "Meus downloads": toque abre, arrastar muda de lugar. */
    @SuppressLint("ClickableViewAccessibility")
    private fun configurarBotaoDownloads() {
        botaoDownloads = findViewById(R.id.botaoDownloads)
        val prefs = getSharedPreferences("ui", MODE_PRIVATE)
        botaoDownloads.post {
            botaoDownloads.translationX = prefs.getFloat("botaoX", 0f)
            botaoDownloads.translationY = prefs.getFloat("botaoY", 0f)
        }
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        var x0 = 0f; var y0 = 0f; var tx0 = 0f; var ty0 = 0f; var arrastou = false
        botaoDownloads.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    x0 = e.rawX; y0 = e.rawY; tx0 = v.translationX; ty0 = v.translationY; arrastou = false
                    v.alpha = 1f
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - x0
                    val dy = e.rawY - y0
                    if (arrastou || abs(dx) > slop || abs(dy) > slop) {
                        arrastou = true
                        val pai = v.parent as View
                        v.translationX = (tx0 + dx).coerceIn(-v.left.toFloat(), (pai.width - v.right).toFloat())
                        v.translationY = (ty0 + dy).coerceIn(-v.top.toFloat(), (pai.height - v.bottom).toFloat())
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.alpha = 0.85f
                    if (arrastou) {
                        prefs.edit().putFloat("botaoX", v.translationX).putFloat("botaoY", v.translationY).apply()
                    } else if (e.actionMasked == MotionEvent.ACTION_UP) {
                        v.performClick()
                    }
                }
            }
            true
        }
        botaoDownloads.setOnClickListener { abrirDownloads() }
    }

    private fun atualizarBotao() {
        if (!::botaoDownloads.isInitialized) return
        botaoDownloads.visibility = if (playerAberto || customView != null) View.GONE else View.VISIBLE
    }

    private fun entrarTelaCheia() {
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    }

    private fun sairTelaCheia() {
        WindowInsetsControllerCompat(window, window.decorView)
            .show(WindowInsetsCompat.Type.systemBars())
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        webView.saveState(outState)
    }

    override fun onPause() {
        super.onPause()
        webView.onPause()
        CookieManager.getInstance().flush()
    }

    override fun onResume() {
        super.onResume()
        webView.onResume()
    }

    override fun onDestroy() {
        webView.apply {
            stopLoading()
            (parent as? ViewGroup)?.removeView(this)
            destroy()
        }
        super.onDestroy()
    }
}
