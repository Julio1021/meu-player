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
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONTokener
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.ImageButton
import android.util.TypedValue
import kotlin.math.abs
import java.io.ByteArrayInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.*
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

// Aba Site: o navegador (configuração, voltar, puxar para recarregar, modos, menus, tela cheia).
// Funções da MainActivity separadas por assunto (o estado continua na Activity).

@SuppressLint("SetJavaScriptEnabled")
internal fun MainActivity.configurarWebView() {
    // mantém a página viva quando você vai para outra aba do app
    if (android.os.Build.VERSION.SDK_INT >= 26) runCatching {
        webView.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
    }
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
        // tamanho do texto escolhido no menu do site (sem zoom de página)
        textZoom = MenuSite.zoomTexto(this@configurarWebView)
        // pop-ups: abrir janela só com toque da pessoa (onCreateWindow decide)
        setSupportMultipleWindows(true)
        javaScriptCanOpenWindowsAutomatically = true
    }
    aplicarModoComputador(recarregar = false)
    webView.setInitialScale(0)

    CookieManager.getInstance().apply {
        setAcceptCookie(true)
        setAcceptThirdPartyCookies(webView, true)
    }

    webView.addJavascriptInterface(Ponte(), "MeuPlayerApp")
    // Navegador interno antigo (ex.: WebView 91 travado pelo fabricante): ensina os comandos novos de
    // JavaScript que os sites passaram a usar (ex.: .at(), que deixava o curso do CJ em branco).
    // Vem antes dos scripts do site; cada complemento só entra se o comando faltar.
    // Dois caminhos: antes da página (se o navegador oferecer) e, em qualquer navegador, quando a página
    // começa a abrir, durante o carregamento, ao terminar e ao trocar de tela sem recarregar (entra uma vez só).
    val complementos = CompatSite.codigoComplementos(this)
    if (complementos != null && WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
        runCatching { WebViewCompat.addDocumentStartJavaScript(webView, complementos, setOf("*")) }
    }
    fun complementar(v: WebView?) { if (complementos != null) runCatching { v?.evaluateJavascript(complementos, null) } }
    // Lê as respostas do site (antes dos scripts dele) procurando links de vídeo/download.
    if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
        runCatching {
            WebViewCompat.addDocumentStartJavaScript(
                webView, assets.open("espiao.js").bufferedReader().use { it.readText() }, setOf("*")
            )
        }
    }
    if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
        runCatching { WebViewCompat.addDocumentStartJavaScript(webView, SiteOpcoes.JS_ESCURO, setOf("*")) }
    }
    webView.setDownloadListener { url, ua, disposicao, mime, _ ->
        aoBaixarDoSite(url, ua, disposicao, mime)
    }

    webView.webViewClient = object : WebViewClient() {
        override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
            super.onPageStarted(view, url, favicon)
            // navegou para outra página de verdade: esquece a que falhou sem internet
            if (url != null && url.startsWith("http")) urlSemRede = null
            url?.let { u -> runCatching { URL(u).let { origemPagina = "${it.protocol}://${it.host}" } } }
            // modo compatível fazendo a página recarregar sem parar: tira o site dele e abre com o visual original
            runCatching { CompatSite.aoAbrirPagina(this@configurarWebView, url) }.getOrNull()?.let { site ->
                principal.post {
                    if (isDestroyed) return@post
                    Ui.aviso(this@configurarWebView, "Modo compatível desligado em $site: a página não abria com ele")
                    webView.stopLoading(); url?.let { webView.loadUrl(it) }
                }
            }
            if (Midia.estado != null) {
                Midia.estado = null
                PlayerService.atualizar(this@configurarWebView)
            }
            complementar(view)
            if (temBarraSite) barraSite.aoComecar(url)
            bloqueados = 0
            if (playerAberto) {
                playerAberto = false
                if (temBarraSite) barraSite.visivel(true)
                sairTelaCheia()
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }

        override fun shouldInterceptRequest(
            view: WebView?, request: WebResourceRequest?
        ): WebResourceResponse? {
            if (request == null) return null
            // anúncios: resposta vazia (a página segue sem eles)
            if (!request.isForMainFrame && SiteOpcoes.bloquear(this@configurarWebView) && SiteOpcoes.ehAnuncio(request.url.host)) {
                bloqueados++
                return SiteOpcoes.vazio()
            }
            runCatching { registrarRequisicao(request) }
            runCatching { aplicarQualidade(request) }.getOrNull()?.let { return it }
            // navegador interno antigo: o visual (CSS) dos sites modernos vem convertido (Modo compatível)
            return runCatching { CompatSite.interceptar(this@configurarWebView, request) }.getOrNull()
        }

        // O Android encerrou o motor da página (falta de memória): recria a tela em vez de fechar o app.
        override fun onRenderProcessGone(view: WebView?, detail: android.webkit.RenderProcessGoneDetail?): Boolean {
            Registro.erro(applicationContext, "Site", "O Android encerrou o motor da página (" +
                (if (Build.VERSION.SDK_INT >= 26 && detail?.didCrash() == true) "falha interna" else "falta de memória") + "); tela recriada")
            val ui = getSharedPreferences("ui", android.content.Context.MODE_PRIVATE)
            val agora = System.currentTimeMillis()
            val seguidas = if (agora - ui.getLong("motorCaiuEm", 0) < 60_000) ui.getInt("motorSeguidas", 0) + 1 else 1
            val ed = ui.edit().putLong("motorCaiuEm", agora).putInt("motorSeguidas", seguidas)
            // caiu 3 vezes em 1 minuto: a página que estava aberta é a causa; reabre no início
            if (seguidas >= 3) {
                ed.remove("ultimaPagina").putInt("motorSeguidas", 0).putBoolean("motorVoltarInicio", true)
                Registro.erro(applicationContext, "Site", "o motor caiu 3 vezes seguidas; voltando à página inicial")
            }
            ed.commit()
            if (!isFinishing && !isDestroyed) recreate()
            return true
        }

        // Chamado também na navegação interna do site (sem recarregar a página).
        override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
            super.doUpdateVisitedHistory(view, url, isReload)
            complementar(view)
            if (temBarraSite) barraSite.aoMudarEndereco(url)
            if (url != null && (url.startsWith("https://") || url.startsWith("http://"))) {
                getSharedPreferences("ui", android.content.Context.MODE_PRIVATE).edit().putString("ultimaPagina", url).apply()
                guardarAcesso(url)
            }
        }

        override fun onPageFinished(view: WebView?, url: String?) {
            super.onPageFinished(view, url)
            complementar(view)
            if (temBarraSite) barraSite.aoTerminar(url)
            principal.postDelayed({ guardarAcesso(webView.url) }, 4000)
            // celular lento: o login que a página guarda pode demorar mais; lê de novo (só se ainda na mesma página)
            val pagina = webView.url
            listOf(10_000L, 25_000L).forEach { t ->
                principal.postDelayed({ if (!isDestroyed && webView.url == pagina) guardarAcesso(pagina) }, t)
            }
            principal.postDelayed({ MenuSite.registrar(this@configurarWebView, webView.url, webView.title) }, 1500)
            if (SiteOpcoes.computador(this@configurarWebView)) view?.evaluateJavascript("window.__mpComputador=true", null)
            view?.evaluateJavascript(injectJs, null)
            if (TeraboxInvestigacao.eh(url ?: "")) view?.evaluateJavascript(Terabox.JS_BOTAO, null)
            if ((url ?: "").contains("qconcursos.com", true)) view?.evaluateJavascript(JS_MATERIAIS_QC, null)
            if (temPuxar) puxar.isRefreshing = false
        }

        override fun shouldOverrideUrlLoading(
            view: WebView?, request: WebResourceRequest?
        ): Boolean {
            val url = request?.url ?: return false
            // link "http://" (o Android bloqueia): abre a versão segura "https://"
            if (url.scheme == "http" && request.isForMainFrame) {
                view?.loadUrl(url.buildUpon().scheme("https").build().toString())
                return true
            }
            if (url.scheme == "https" || url.scheme == "http") return false
            // "intent://": abre o app indicado ou, se não houver, a página alternativa do link
            if (url.scheme == "intent") {
                val i = runCatching { Intent.parseUri(url.toString(), Intent.URI_INTENT_SCHEME) }.getOrNull()
                val aberto = i != null && runCatching { startActivity(i.addCategory(Intent.CATEGORY_BROWSABLE).setComponent(null)) }.isSuccess
                if (!aberto) i?.getStringExtra("browser_fallback_url")?.let { view?.loadUrl(it) }
                return true
            }
            try { startActivity(Intent(Intent.ACTION_VIEW, url)) } catch (_: Exception) {}
            return true
        }

        // certificado recusado (página ou parte dela): anota para a Saúde dos sites e recusa, como o padrão
        override fun onReceivedSslError(view: WebView?, handler: android.webkit.SslErrorHandler?, error: android.net.http.SslError?) {
            runCatching {
                FalhasPagina.anotar(applicationContext, android.net.Uri.parse(error?.url ?: "").host,
                    webView.url?.let { android.net.Uri.parse(it).host }, FalhasPagina.CERTIFICADO, FalhasPagina.motivoSsl(error))
            }
            handler?.cancel()
        }

        override fun onReceivedError(
            view: WebView?, request: WebResourceRequest?, error: WebResourceError?
        ) {
            if (request?.isForMainFrame != true) {
                // parte da página que não carregou (visual, imagem, script): anota o servidor e o motivo
                runCatching {
                    val c = error?.errorCode ?: 0
                    val desc = error?.description?.toString().orEmpty()
                    if (c == android.webkit.WebViewClient.ERROR_UNKNOWN && desc.contains("ERR_ABORTED")) return@runCatching
                    if (desc.contains("ERR_BLOCKED_BY_CLIENT") || desc.contains("ERR_CACHE_MISS")) return@runCatching
                    val tipo = when {
                        c == android.webkit.WebViewClient.ERROR_FAILED_SSL_HANDSHAKE || desc.contains("CERT", true) || desc.contains("SSL", true) -> FalhasPagina.CERTIFICADO
                        c == android.webkit.WebViewClient.ERROR_HOST_LOOKUP || c == android.webkit.WebViewClient.ERROR_CONNECT ||
                            c == android.webkit.WebViewClient.ERROR_TIMEOUT -> FalhasPagina.REDE
                        else -> FalhasPagina.ERRO
                    }
                    FalhasPagina.anotar(applicationContext, request?.url?.host, webView.url?.let { android.net.Uri.parse(it).host }, tipo,
                        desc.ifBlank { "erro $c" } + (request?.url?.lastPathSegment?.take(40)?.let { " · $it" } ?: ""))
                }
                return
            }
            val codigo = error?.errorCode ?: 0
            if (codigo == android.webkit.WebViewClient.ERROR_UNKNOWN && error?.description?.contains("ERR_ABORTED") == true) return
            val endereco = request.url.toString()
            val semRede = codigo == android.webkit.WebViewClient.ERROR_HOST_LOOKUP || codigo == android.webkit.WebViewClient.ERROR_CONNECT || codigo == android.webkit.WebViewClient.ERROR_TIMEOUT
            // sem internet: a página volta sozinha quando a conexão voltar
            urlSemRede = if (semRede) endereco else null
            if (!semRede) Registro.info(applicationContext, "Site", "erro $codigo ao abrir ${request.url.host}")
            val (titulo, explicacao) = when (codigo) {
                android.webkit.WebViewClient.ERROR_HOST_LOOKUP, android.webkit.WebViewClient.ERROR_CONNECT, android.webkit.WebViewClient.ERROR_TIMEOUT ->
                    "Sem conexão" to "Não consegui chegar ao site. A página abre sozinha quando a internet voltar."
                android.webkit.WebViewClient.ERROR_UNSUPPORTED_SCHEME ->
                    "Link não suportado" to "Este link é para outro app ou formato."
                android.webkit.WebViewClient.ERROR_FAILED_SSL_HANDSHAKE ->
                    "Conexão não segura" to "O site recusou a conexão segura."
                else -> "Não consegui abrir esta página" to "O site respondeu com um erro."
            }
            val esc = { t: String -> t.replace("&", "&amp;").replace("<", "&lt;").replace("\"", "&quot;").replace("'", "&#39;") }
            // nas cores do tema (antes era sempre preta, mesmo nos temas claros)
            val css = { c: Int -> "rgba(${(c shr 16) and 255},${(c shr 8) and 255},${c and 255},${"%.3f".format(java.util.Locale.US, ((c ushr 24) and 255) / 255f)})" }
            val fundo = css(App.brilho.solido)
            val texto = css(Ui.cor(this@configurarWebView, R.color.mp_texto))
            val texto2 = css(Ui.cor(this@configurarWebView, R.color.mp_texto2))
            val destaque = css(Ui.cor(this@configurarWebView, R.color.mp_destaque))
            val sobre = css(Ui.cor(this@configurarWebView, R.color.mp_sobre_destaque))
            val botao = css(App.brilho.superficieSolida)
            val linha = css(Ui.cor(this@configurarWebView, R.color.mp_linha))
            val icone = if (semRede) "&#x1F4F6;" else "&#x26A0;&#xFE0F;"
            val html = """
                    <html><head><meta name="viewport" content="width=device-width,initial-scale=1"><meta charset="utf-8">
                    <style>
                      html,body{margin:0;background:$fundo;color:$texto;font-family:sans-serif;-webkit-tap-highlight-color:transparent}
                      .c{max-width:420px;margin:0 auto;padding:22vh 24px 40px;text-align:center}
                      .i{font-size:42px;margin-bottom:10px}
                      h3{font-size:20px;margin:0 0 8px}
                      p{color:$texto2;font-size:14.5px;line-height:1.45;margin:0 0 6px}
                      .d{font-size:12px;word-break:break-all;margin:10px 0 24px;opacity:.85}
                      button{display:block;width:100%;padding:13px 18px;font-size:15.5px;border-radius:24px;margin:8px 0;
                        background:$botao;color:$texto;border:1px solid $linha;font-family:inherit}
                      button.p{background:$destaque;color:$sobre;border:0;font-weight:bold}
                      .g{display:flex;gap:8px}.g button{flex:1}
                    </style></head>
                    <body><div class="c">
                    <div class="i">$icone</div>
                    <h3>${esc(titulo)}</h3>
                    <p>${esc(explicacao)}</p>
                    <p class="d">${esc(error?.description?.toString() ?: "")}<br>${esc(endereco)}</p>
                    <button class="p" data-u="${esc(endereco)}" onclick="location.href=this.dataset.u">Tentar de novo</button>
                    <div class="g">
                      <button onclick="MeuPlayerApp.voltarPagina()">Voltar</button>
                      <button onclick="MeuPlayerApp.paginaInicial()">Página inicial</button>
                    </div>
                    <div class="g">
                      <button data-u="${esc(endereco)}" onclick="MeuPlayerApp.abrirFora(this.dataset.u)">Abrir no navegador</button>
                      <button onclick="MeuPlayerApp.abrirDownloads()">Meus downloads</button>
                    </div>
                    </div></body></html>
                """
            view?.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
        }
    }

    chromeClient = object : WebChromeClient() {
        // erros da página que explicam visual que não aparece ou página recarregando (anotados para a Saúde dos sites)
        override fun onConsoleMessage(m: android.webkit.ConsoleMessage?): Boolean {
            runCatching {
                if (m?.messageLevel() != android.webkit.ConsoleMessage.MessageLevel.ERROR) return@runCatching
                val t = m.message()?.trim().orEmpty()
                if (t.isEmpty()) return@runCatching
                // de onde veio o erro (só o servidor e o nome do arquivo, sem endereço completo)
                val fonte = runCatching { android.net.Uri.parse(m.sourceId()) }.getOrNull()
                val arquivo = fonte?.lastPathSegment?.take(40)
                val servidor = fonte?.host?.takeIf { it.isNotBlank() } ?: webView.url?.let { android.net.Uri.parse(it).host }
                if (servidor != null && FalhasPagina.ehRastreador(servidor)) return@runCatching
                FalhasPagina.anotar(applicationContext, servidor, webView.url?.let { android.net.Uri.parse(it).host }, FalhasPagina.PAGINA,
                    Registro.semSegredos(t).take(130) + (arquivo?.let { " ($it:${m.lineNumber()})" } ?: ""))
            }
            return false
        }

        override fun onProgressChanged(view: WebView?, newProgress: Int) {
            if (newProgress < 100) complementar(view)
            if (temBarraSite) barraSite.aoProgresso(newProgress)
        }

        // janela nova (window.open / link "_blank"): com toque da pessoa abre aqui mesmo; sozinha é pop-up e fica bloqueada
        override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: android.os.Message?): Boolean {
            val msg = resultMsg ?: return false
            // sem toque nos últimos segundos = pop-up (o site abre sozinho); com toque recente, é a pessoa
            val tocouAgora = System.currentTimeMillis() - ultimoToqueWeb < 5000
            if (!isUserGesture && !tocouAgora && SiteOpcoes.bloquear(this@configurarWebView)) {
                bloqueados++
                aviso("Pop-up bloqueado")
                return false
            }
            // link com target="_blank": o endereço já é conhecido — abre na própria aba, sem janela
            val h = view?.hitTestResult
            if (isUserGesture && h != null && h.type == WebView.HitTestResult.SRC_ANCHOR_TYPE && h.extra?.startsWith("http") == true) {
                webView.loadUrl(h.extra!!)
                return false
            }
            // window.open: janela temporária só para descobrir o endereço; depois abre na própria aba
            val temp = WebView(this@configurarWebView)
            temp.webViewClient = object : WebViewClient() {
                private var feito = false
                private fun levar(u: String?) {
                    if (feito || u.isNullOrBlank() || u == "about:blank") return
                    feito = true
                    webView.loadUrl(u)
                    temp.post { runCatching { temp.stopLoading(); temp.destroy() } }
                }
                override fun shouldOverrideUrlLoading(v: WebView?, r: WebResourceRequest?): Boolean { levar(r?.url?.toString()); return true }
                override fun onPageStarted(v: WebView?, u: String?, f: android.graphics.Bitmap?) { levar(u) }
            }
            principal.postDelayed({ runCatching { temp.destroy() } }, 15_000)   // janela sem endereço: some sozinha
            (msg.obj as? WebView.WebViewTransport)?.webView = temp
            msg.sendToTarget()
            return true
        }

        override fun onReceivedIcon(view: WebView?, icon: android.graphics.Bitmap?) {
            if (temBarraSite) barraSite.aoIcone(icon)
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
            atualizarBarra()
            entrarTelaCheia()
        }

        // campo "escolher arquivo" dos sites (enviar vídeo ao OK.ru, anexos…): abre o seletor do Android
        override fun onShowFileChooser(view: WebView?, callback: ValueCallback<Array<Uri>>?, params: FileChooserParams?): Boolean {
            escolhaArquivo?.onReceiveValue(null)   // um pedido antigo sem resposta: encerra
            escolhaArquivo = callback ?: return false
            val intent = runCatching { params?.createIntent() }.getOrNull() ?: Intent(Intent.ACTION_GET_CONTENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"
            }
            intent.addCategory(Intent.CATEGORY_OPENABLE)
            // aceita mais de um tipo (ex.: "video/*,.mp4,.mkv"): o seletor mostra todos os compatíveis
            val tipos = params?.acceptTypes?.flatMap { it.split(',') }?.map { it.trim() }?.filter { it.contains('/') }?.distinct().orEmpty()
            if (tipos.size > 1) { intent.type = "*/*"; intent.putExtra(Intent.EXTRA_MIME_TYPES, tipos.toTypedArray()) }
            else if (tipos.size == 1) intent.type = tipos[0]
            else if (intent.type.isNullOrBlank()) intent.type = "*/*"
            if (params?.mode == FileChooserParams.MODE_OPEN_MULTIPLE) intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            return try { seletorArquivo.launch(Intent.createChooser(intent, "Escolher arquivo")); true }
            catch (e: Exception) { escolhaArquivo = null; Ui.aviso(this@configurarWebView, "Não há app para escolher arquivos neste celular"); false }
        }

        override fun onHideCustomView() {
            customView?.let { (window.decorView as FrameLayout).removeView(it) }
            customView = null
            webView.visibility = View.VISIBLE
            customViewCallback?.onCustomViewHidden()
            customViewCallback = null
            atualizarBarra()
            sairTelaCheia()
        }
    }
    webView.webChromeClient = chromeClient
}

internal fun MainActivity.configurarVoltar() {
    onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() {
            when {
                temBarraSite && barraSite.voltar() -> {}
                customView != null -> chromeClient.onHideCustomView()
                playerAberto -> webView.evaluateJavascript(
                    "window.__mp && window.__mp.fechar()", null
                )
                webView.canGoBack() -> webView.goBack()
                else -> BarraNavegacao.ir(this@configurarVoltar, R.id.nav_playlists)
            }
        }
    })
}

internal fun MainActivity.atualizarBarra() {
    if (!temBarra) return
    barra.bloqueada = playerAberto || customView != null || painelSiteAberto
}

/** Volta para a página inicial do Estratégia (o link de entrada do app). */
fun MainActivity.irParaInicio() {
    if (playerAberto) webView.evaluateJavascript("window.__mp && window.__mp.fechar()", null)
    webView.loadUrl(MainActivity.URL_INICIAL)
    Ui.aviso(this, "Página inicial do Estratégia")
}

/** Puxar a página para baixo (estando no topo) recarrega. */
internal fun MainActivity.configurarPuxar() {
    puxar = findViewById(R.id.puxar)
    puxar.setColorSchemeColors(Ui.cor(this, R.color.mp_destaque))
    puxar.setProgressBackgroundColorSchemeColor(Ui.cor(this, R.color.mp_superficie2))
    puxar.isEnabled = SiteOpcoes.puxar(this)
    // só puxa com a página (e a parte tocada dela) no topo — nunca no meio de uma lista que rola por dentro
    puxar.setOnChildScrollUpCallback { _, _ ->
        // só recarrega se a página confirmou, para ESTE toque, que a parte tocada está no topo
        playerAberto || customView != null || webView.scrollY > 0 || !paginaNoTopo || noTopoEm < dedoEm
    }
    puxar.setOnRefreshListener {
        webView.reload()
        principal.postDelayed({ puxar.isRefreshing = false }, 6000)
    }
}

fun MainActivity.aplicarPuxar() { if (temPuxar) puxar.isEnabled = SiteOpcoes.puxar(this) }

/** Versão para computador: navegador de PC e página no tamanho de tela de PC (com zoom). */
fun MainActivity.aplicarModoComputador(recarregar: Boolean = true) {
    val pc = SiteOpcoes.computador(this)
    webView.settings.apply {
        userAgentString = if (pc) SiteOpcoes.uaComputador(this@aplicarModoComputador) else null
        useWideViewPort = pc
        loadWithOverviewMode = pc
        setSupportZoom(pc)
        builtInZoomControls = pc
        displayZoomControls = false
    }
    if (recarregar) webView.reload()
}

/** Modo escuro ligado/desligado na hora, sem recarregar. */
fun MainActivity.aplicarModoEscuro() {
    val js = if (SiteOpcoes.escuro(this))
        "try{localStorage.removeItem('__mpEscuroNao')}catch(e){};window.__mpEscuro=0;" + SiteOpcoes.JS_ESCURO
    else "window.__mpEscuroTirar&&window.__mpEscuroTirar();window.__mpEscuro=0;"
    webView.evaluateJavascript(js, null)
}

fun MainActivity.barraSiteAtual() = barraSite

/** "Localizar na página" (menu do site). */
fun MainActivity.localizarNaPagina() {
    if (playerAberto) return
    barraSite.localizar()
}

/** Segurar um link: abrir, copiar, enviar, abrir no navegador ou salvar nos favoritos. */
internal fun MainActivity.configurarToqueLongo() {
    webView.setOnLongClickListener {
        val h = webView.hitTestResult
        when (h.type) {
            WebView.HitTestResult.SRC_ANCHOR_TYPE -> { h.extra?.let { menuLink(it) }; h.extra != null }
            WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE -> {
                // imagem com link: o endereço do link vem à parte
                val msg = android.os.Handler(mainLooper) { m ->
                    (m.data.getString("url") ?: h.extra)?.let { menuLink(it) }; true
                }.obtainMessage()
                webView.requestFocusNodeHref(msg); true
            }
            else -> false   // texto etc.: o comportamento normal do site (selecionar)
        }
    }
}

internal fun MainActivity.menuLink(url: String) {
    if (playerAberto || !(url.startsWith("http://") || url.startsWith("https://"))) return
    val folha = Folha(this)
    val corpo = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, Ui.dp(this@menuLink, 4f), 0, Ui.dp(this@menuLink, 16f)) }
    val d = { v: Int -> Ui.dp(this, v.toFloat()) }
    corpo.addView(Ui.texto(this, runCatching { Uri.parse(url).host?.removePrefix("www.") }.getOrNull() ?: "Link", 16f, R.color.mp_texto, true).apply {
        setPadding(d(22), 0, d(22), 0)
    })
    corpo.addView(Ui.texto(this, url, 12f, R.color.mp_texto2).apply {
        maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(d(22), d(2), d(22), d(10))
    })
    fun opcao(icone: Int, nome: String, f: () -> Unit) {
        val l = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(d(22), d(13), d(22), d(13)); isClickable = true
            background = android.util.TypedValue().let { tv -> theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true); getDrawable(tv.resourceId) }
            setOnClickListener { folha.dismiss(); f() }
        }
        val ic = android.widget.ImageView(this).apply {
            setImageResource(icone); imageTintList = android.content.res.ColorStateList.valueOf(Ui.cor(this@menuLink, R.color.mp_icone))
        }
        l.addView(ic, Ui.casaIcone(l, ic, LinearLayout.LayoutParams(d(22), d(22))))
        l.addView(Ui.texto(this, nome, 15f, R.color.mp_texto).apply { setPadding(d(18), 0, 0, 0) })
        corpo.addView(l)
    }
    opcao(R.drawable.ms_avancar, "Abrir") { webView.loadUrl(url) }
    opcao(R.drawable.ms_copiar, "Copiar link") {
        getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("Link", url))
        aviso("Link copiado")
    }
    opcao(R.drawable.ms_compartilhar, "Enviar link") {
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url), "Enviar link"))
    }
    opcao(R.drawable.ms_abrir_fora, "Abrir no navegador do celular") { runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } }
    opcao(R.drawable.ms_estrela_vazia, "Salvar nos favoritos") { MenuSite.favoritar(this, url, null); aviso("Salvo nos favoritos") }
    folha.setContentView(corpo)
    folha.show()
}

/** Menu da aba Site (tocar de novo em "Site"): endereço, navegação, atalhos, favoritos e recentes. */
fun MainActivity.menuSite() {
    MenuSite(this, webView).mostrar()
}

/** Ações pedidas por outras telas (ex.: aba Baixar, Ajustes > Investigar). */
internal fun MainActivity.tratarAcao(i: Intent) {
    val acao = i.getStringExtra("acao") ?: return
    i.removeExtra("acao")
    principal.postDelayed({
        when (acao) {
            "baixar" -> acaoBaixar()
            "teste_capitulo" -> {
                fun v(n: String, m: Int) = VideoPagina(n, "https://x/" + n.hashCode(), m * 60, m * 9_000_000L)
                mostrarCapitulo(Capitulo.Resultado("Período Joanino e Independência", listOf(
                    Capitulo.Grupo("Antecedentes", listOf(v("01 - Antecedentes - Bloqueio Continental", 28), v("02 - Antecedentes - Vinda da Corte para o Brasil", 56), v("03 - Antecedentes - Abertura dos portos e tratados de 1810", 26))),
                    Capitulo.Grupo("Independência", listOf(v("01 - Independência - Revolução Pernambucana", 51), v("02 - Independência - Revisão do período", 28), v("03 - Independência - Questões comentadas", 41)))), ""), 5 * 3600, org.json.JSONObject())
            }
            "teste_baixar" -> iniciarDownload(org.json.JSONObject().put("titulo", "Aula 01 - Princípios da licitação"), null) {}
            "teste_moderno" -> NavegadorModerno.abrir(this, null)
            "teste_carregando" -> janelaCarregando("Verificando as qualidades", "Lendo as versões deste vídeo…")
            "teste_marcas" -> Janela(this).setTitle("Marcas").setView(android.widget.LinearLayout(this).apply {
                orientation = android.widget.LinearLayout.VERTICAL; setPadding(44, 10, 44, 0)
                fun mais(b: android.widget.CompoundButton, t: String, ok: Boolean, vivo: Boolean = true) { b.text = t; b.isChecked = ok; b.isEnabled = vivo; addView(b) }
                mais(com.google.android.material.checkbox.MaterialCheckBox(context), "Enviar em ordem pelo nome", true)
                mais(com.google.android.material.checkbox.MaterialCheckBox(context), "Renomear em sequência", false)
                mais(com.google.android.material.checkbox.MaterialCheckBox(context), "Desligada e marcada", true, false)
                mais(com.google.android.material.radiobutton.MaterialRadioButton(context), "Melhor qualidade", true)
                mais(com.google.android.material.radiobutton.MaterialRadioButton(context), "Econômica (até 480p)", false)
                mais(com.google.android.material.radiobutton.MaterialRadioButton(context), "Indisponível", false, false)
                mais(android.widget.CheckBox(context), "Caixa simples do Android", true)
            }).setPositiveButton("Ok", null).setNegativeButton("Cancelar", null).show()
            "teste_varias" -> Janela(this).setTitle("Várias opções").setMultiChoiceItems(arrayOf("Copiar também os que já estão no celular, com o nome da playlist", "Números na frente", "Só os que faltam"), booleanArrayOf(true, false, true)) { _, _, _ -> }.setPositiveButton("Ok", null).show()
            "inicio" -> irParaInicio()
            "abrir" -> i.getStringExtra("url")?.let { u -> if (playerAberto) webView.evaluateJavascript("window.__mp && window.__mp.fechar()", null); webView.loadUrl(u) }
            "investigar" -> if (VkInvestigacao.eh(webView.url ?: "")) investigarVk() else iniciarInvestigacao()
            "investigar_curso" -> investigarCurso()
            "investigar_concluir" -> iniciarInvestigacaoConcluir()
        }
    }, 300)
}

internal fun MainActivity.entrarTelaCheia() {
    WindowInsetsControllerCompat(window, window.decorView).apply {
        hide(WindowInsetsCompat.Type.systemBars())
        systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }
    requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
}

internal fun MainActivity.sairTelaCheia() {
    WindowInsetsControllerCompat(window, window.decorView)
        .show(WindowInsetsCompat.Type.systemBars())
    requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
}
