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

class MainActivity : AppCompatActivity() {
    /** Resposta pendente do campo "escolher arquivo" da página. */
    private var escolhaArquivo: ValueCallback<Array<Uri>>? = null
    private val seletorArquivo = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { r ->
        val cb = escolhaArquivo; escolhaArquivo = null
        val d = r.data
        val uris: Array<Uri>? = if (r.resultCode != RESULT_OK || d == null) null else {
            d.clipData?.let { c -> Array(c.itemCount) { c.getItemAt(it).uri } } ?: d.data?.let { arrayOf(it) }
        }
        cb?.onReceiveValue(uris)
    }


    companion object {
        private const val URL_INICIAL = "https://cj.estrategia.com"
    }

    private lateinit var webView: WebView
    private lateinit var progress: ProgressBar
    private lateinit var barraSite: BarraSite
    /** O painel de favoritos/atalhos da barra de endereço está aberto. */
    private var painelSiteAberto = false
    private lateinit var chromeClient: WebChromeClient
    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null

    private val injectJs: String by lazy {
        assets.open("inject.js").bufferedReader().use { it.readText() }
    }

    /** A área tocada da página está no topo (sem rolagem interna para cima)? Informado pelo inject.js. */
    @Volatile private var paginaNoTopo = true
    private var ultimoToqueWeb = 0L
    /** Quando a página respondeu "no topo?" e quando o dedo encostou (a resposta tem de ser deste toque). */
    @Volatile private var noTopoEm = 0L
    @Volatile private var dedoEm = 0L
    private lateinit var puxar: androidx.swiperefreshlayout.widget.SwipeRefreshLayout
    /** Anúncios bloqueados nesta página (mostrado no menu). */
    @Volatile var bloqueados = 0
        private set

    /** true enquanto o player próprio (inject.js) estiver aberto em tela cheia */
    private var playerAberto = false

    /** Ponte chamada pelo inject.js (window.MeuPlayerApp). */
    inner class Ponte {
        @JavascriptInterface
        fun playerAberto(aberto: Boolean) = runOnUiThread {
            playerAberto = aberto
            atualizarBarra()
            if (::barraSite.isInitialized) barraSite.visivel(!aberto)
            if (aberto) entrarTelaCheia() else sairTelaCheia()
        }

        @JavascriptInterface
        fun girar(paisagem: Boolean) = runOnUiThread {
            if (!playerAberto) return@runOnUiThread
            requestedOrientation =
                if (paisagem) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }

        /** Direção Concursos: como o site pediu a aula aberta (o app repete o pedido nas playlists). */
        @JavascriptInterface
        fun direcaoPedido(json: String) {
            if (!origemPagina.endsWith("direcaoconcursos.com.br")) return
            Direcao.aprenderPedido(this@MainActivity, json)
        }

        /** Qconcursos, materiais de apoio: vídeos lidos da página (vira playlist em Meus cursos). */
        @JavascriptInterface
        fun materiaisQc(json: String) {
            val o = runCatching { JSONObject(json) }.getOrNull() ?: return
            val a = o.optJSONArray("videos") ?: return
            val videos = (0 until a.length()).mapNotNull { a.optJSONObject(it) }
                .map { it.optString("id").lowercase() to it.optString("t").trim() }.filter { it.first.length == 36 }
            if (videos.isEmpty()) return
            val autorId = o.optString("autorId").filter { it.isDigit() }
            val chave = when {
                autorId.isNotBlank() -> "autor-$autorId"
                o.optBoolean("lista") -> "busca-" + Integer.toHexString(o.optString("busca").hashCode())
                else -> "avulsos"
            }
            // nome: o do professor (visto na página de um vídeo); sem ele, mantém o que já havia
            val nome = when {
                o.optString("autorNome").isNotBlank() -> "Materiais de apoio · " + o.optString("autorNome").take(60)
                chave == "avulsos" -> "Materiais de apoio · avulsos"
                autorId.isNotBlank() -> ""
                else -> o.optString("nome").take(80)
            }
            val padrao = if (autorId.isNotBlank()) "Materiais de apoio · professor $autorId" else "Materiais de apoio"
            runCatching {
                val (slug, novos) = Qc.guardarMateriais(applicationContext, chave, nome, videos, padrao)
                CursoApi.selecionar(applicationContext, slug)
                CursoApi.salvarCabecalhos(applicationContext, emptyMap(), SiteOpcoes.uaCelular(applicationContext))
                if (novos > 0) runOnUiThread { aviso(if (novos == 1) "Videoaula adicionada em Meus cursos" else "$novos videoaulas adicionadas em Meus cursos") }
            }.onFailure { Registro.erro(applicationContext, "Qconcursos", "não guardou os materiais de apoio", it) }
        }

        /** Chamado pelo botão de download do player. */
        @JavascriptInterface
        fun baixarVideo(src: String, titulo: String) = runOnUiThread { this@MainActivity.baixarVideo(src, titulo) }

        /** Recebe um arquivo (blob:/data:) já lido pelo JavaScript, em base64. */
        @JavascriptInterface
        fun salvarArquivo(nome: String, mime: String, base64: String) {
            try {
                val limpo = nome.substringAfterLast('/').substringAfterLast('\\')
                    .replace(Regex("[\\x00-\\x1f:*?\"<>|]"), "_").trim().trimStart('.').take(150).ifBlank { "arquivo" }
                val bytes = Base64.decode(base64, Base64.DEFAULT)
                salvarEmDownloads(limpo, mime.ifEmpty { "application/octet-stream" }, bytes)
                runOnUiThread { aviso("Salvo em Downloads: $limpo") }
            } catch (e: Throwable) {
                Registro.erro(applicationContext, "Site", "não salvou o arquivo \"${nome.take(60)}\"", e)
                runOnUiThread { aviso("Não foi possível salvar o arquivo") }
            }
        }

        /** Estado da aula (tocando, posição…) para a notificação de reprodução. */
        @JavascriptInterface
        fun estadoMidia(json: String) {
            val o = runCatching { JSONObject(json) }.getOrNull() ?: return
            Midia.estado = if (o.optBoolean("fechado")) null else Midia.Estado(
                tocando = o.optBoolean("tocando"),
                posicao = o.optLong("pos"),
                duracao = o.optLong("dur"),
                velocidade = o.optDouble("vel", 1.0).toFloat(),
                titulo = o.optString("titulo", "Aula")
            )
            runOnUiThread { PlayerService.atualizar(this@MainActivity) }
        }

        @JavascriptInterface
        fun qualidadeAtual(): Int = alvoAltura

        @JavascriptInterface
        fun definirQualidade(altura: Int) {
            alvoAltura = altura
            getSharedPreferences("player", MODE_PRIVATE).edit().putInt("qualidade", altura).apply()
        }

        /** Busca as qualidades em segundo plano e devolve para window.__mp.qualidades(). */
        @JavascriptInterface
        fun listarQualidades(src: String, titulo: String) {
            runOnUiThread {
                val pedido = montarPedido(src, titulo)
                Thread {
                    val lista = JSONArray()
                    runCatching { HlsCliente(pedido) {}.analisar() }.getOrNull()
                        ?.filter { it.altura > 0 }?.distinctBy { it.altura }
                        ?.forEach { v ->
                            lista.put(JSONObject().put("altura", v.altura).put("largura", v.largura)
                                .put("rotulo", "${v.altura}p" + if (v.largura > 0) "  (${v.largura}×${v.altura})" else ""))
                        }
                    runOnUiThread {
                        if (!isDestroyed) webView.evaluateJavascript(
                            "window.__mp && window.__mp.qualidades($lista, $alvoAltura)", null)
                    }
                }.start()
            }
        }

        /** A página (ou uma área interna dela) rolou: mostra a barra de navegação. */
        @JavascriptInterface
        fun rolou() = runOnUiThread { if (::barra.isInitialized && !playerAberto && customView == null) barra.mostrar() }

        /** Modo escuro das páginas ligado? (lido pelo script do início da página) */
        @JavascriptInterface
        fun modoEscuro(): Boolean = SiteOpcoes.escuro(this@MainActivity)

        /** O dedo tocou numa parte da página que está no topo? (puxar para recarregar só aí) */
        @JavascriptInterface
        fun noTopo(topo: Boolean) { paginaNoTopo = topo; noTopoEm = android.os.SystemClock.uptimeMillis() }

        @JavascriptInterface
        fun abrirDownloads() = runOnUiThread { this@MainActivity.abrirDownloads() }

        @JavascriptInterface
        fun voltarPagina() = runOnUiThread {
            // a página de erro não conta: volta duas vezes se for preciso
            if (webView.canGoBackOrForward(-2)) webView.goBackOrForward(-2) else if (webView.canGoBack()) webView.goBack() else irParaInicio()
        }

        @JavascriptInterface
        fun paginaInicial() = runOnUiThread { irParaInicio() }

        @JavascriptInterface
        fun abrirFora(url: String) = runOnUiThread {
            val u = runCatching { android.net.Uri.parse(url) }.getOrNull() ?: return@runOnUiThread
            if (u.scheme != "https" && u.scheme != "http") return@runOnUiThread   // só links de site
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, u).addCategory(Intent.CATEGORY_BROWSABLE)) }
                .onFailure { this@MainActivity.aviso("Nenhum navegador para abrir o link") }
        }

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
    private val pedidosPanda = ArrayDeque<String>()
    private val pedidosOk = ArrayDeque<String>()

    /** Altura (ex.: 720) da qualidade fixada pelo usuário; 0 = automática. */
    @Volatile private var alvoAltura = 0

    /** Origem da página atual (lida fora da thread principal, então guardada aqui). */
    @Volatile private var origemPagina = "https://cj.estrategia.com"

    @Volatile private var ultimoCab = 0L
    @Volatile private var ultimaChaveCab = "cab"
    private val ultimoCabGr = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** Guarda o curso aberto e o login que o site usa (para as playlists). */
    private fun guardarAcesso(url: String?) {
        Regex("(cj|vestibulares)\\.estrategia\\.com/ldi/([^/?#]+)").find(url ?: "")?.groupValues?.let { g ->
            val slug = g[2]
            if (g[1] == "vestibulares") CursoApi.marcarVest(this, slug)
            CursoApi.registrarCurso(this, slug)
            CursoApi.selecionar(this, slug)
        }
        // Qconcursos: elite.qconcursos.com/cursos/{curso}/...
        Regex("elite\\.qconcursos\\.com/cursos/([a-z0-9-]+-\\d+)").find(url ?: "")?.groupValues?.get(1)?.let { c ->
            CursoApi.registrarCurso(this, "qc-$c")
            CursoApi.selecionar(this, "qc-$c")
            CursoApi.salvarCabecalhos(this, emptyMap(), SiteOpcoes.uaCelular(this))
        }
        // Gran Cursos: .../aluno/curso/video/codigo/{curso}/... ou .../sala-de-aula/.../co/{curso}
        Regex("grancursosonline\\.com\\.br/aluno/[^?#]*?/(?:codigo|co)/([^/?#]+)").find(url ?: "")?.groupValues?.get(1)?.let { bruto ->
            val id = android.net.Uri.decode(bruto)
            if (Gran.codigoValido(id)) {
                val slug = Gran.slugDe(id)
                CursoApi.registrarCurso(this, slug)
                CursoApi.selecionar(this, slug)
                CursoApi.salvarCabecalhos(this, emptyMap(), SiteOpcoes.uaCelular(this))
            }
        }
        // Focus Concursos: .../aluno/{aluno}/concursos/meus-cursos/{curso}/...
        Regex("focusconcursos\\.com\\.br/aluno/[^/]+/concursos/meus-cursos/([0-9a-f]{24})").find(url ?: "")?.groupValues?.get(1)?.let { id ->
            val slug = Focus.slugDe(id)
            Focus.lembrarAluno(this, url ?: "")
            CursoApi.registrarCurso(this, slug)
            CursoApi.selecionar(this, slug)
            CursoApi.salvarCabecalhos(this, emptyMap(), SiteOpcoes.uaCelular(this))
        }
        // Direção Concursos: aluno.direcaoconcursos.com.br/course/{curso}/...
        Regex("aluno\\.direcaoconcursos\\.com\\.br/course/([0-9a-f]{24})").find(url ?: "")?.groupValues?.get(1)?.let { id ->
            val slug = Direcao.slugDe(id)
            CursoApi.registrarCurso(this, slug)
            CursoApi.selecionar(this, slug)
            CursoApi.salvarCabecalhos(this, emptyMap(), SiteOpcoes.uaCelular(this))
        }
        // Estratégia Concursos: .../app/dashboard/cursos/{id}/...
        Regex("estrategiaconcursos\\.com\\.br/app/dashboard/cursos/(\\d+)").find(url ?: "")?.groupValues?.get(1)?.let { id ->
            CursoApi.registrarCurso(this, "ec-$id")
            CursoApi.selecionar(this, "ec-$id")
        }
        // VK Vídeo: login da página (para as listas de gravação nas Playlists)
        if (VkInvestigacao.eh(url ?: "")) {
            val u = url ?: ""
            CursoApi.salvarCabecalhos(this, emptyMap(), SiteOpcoes.uaCelular(this))
            webView.evaluateJavascript("JSON.stringify(window.__mpVkTok||{})") { bruto ->
                runCatching {
                    val o = JSONObject(JSONTokener(bruto).nextValue() as String)
                    val tok = o.optString("t")
                    val uid = o.optString("uid").ifBlank { Vk.usuario(this) ?: "" }
                    if (tok.isNotBlank()) Vk.guardarToken(this, tok, o.optLong("ttl"), uid)
                    if (uid.isNotBlank() && uid != "0") {
                        val slug = "vk-$uid"
                        val novo = CursoApi.cursos(this).none { it.first == slug }
                        CursoApi.registrarCurso(this, slug, "VK Vídeo")
                        if (novo || u.contains("/playlist/") || u.contains("my_albums")) CursoApi.selecionar(this, slug)
                    }
                }
            }
        }
        // OK.ru: a conta logada (para os álbuns de vídeo nas Playlists e o envio)
        if (Regex("^https://(m\\.)?ok\\.ru/").containsMatchIn(url ?: "")) {
            val u = url ?: ""
            CursoApi.salvarCabecalhos(this, emptyMap(), SiteOpcoes.uaCelular(this))
            webView.evaluateJavascript("(function(){var h=document.documentElement.innerHTML;" +
                "var m=h.match(/data-user-id=\"(\\d{5,})\"/)||h.match(/currentUserId(?:&quot;|\")\\s*:\\s*(?:&quot;|\")(\\d{5,})/)||h.match(/\\/profile\\/(\\d{5,})\\?st\\.cmd=userPage/);" +
                "return m?m[1]:'';})()") { bruto ->
                val uid = runCatching { JSONTokener(bruto).nextValue() as? String }.getOrNull().orEmpty()
                if (uid.isNotBlank()) {
                    Ok.guardarUsuario(this, uid)
                    val slug = Ok.slugDe(uid)
                    val novo = CursoApi.cursos(this).none { it.first == slug }
                    // aparece nas Playlists só quando a pessoa usa a parte de vídeos do site
                    if (novo && !u.contains("/video")) return@evaluateJavascript
                    CursoApi.registrarCurso(this, slug, "OK.ru")
                    if (novo || Regex("/video/(c\\d+|myAlbums)").containsMatchIn(u)) CursoApi.selecionar(this, slug)
                }
            }
        }
        // respostas do site que citam um vídeo "documento" pendente: mostram onde o site o busca
        val pendentes = CursoApi.docsPendentes(this)
        if (pendentes.isNotEmpty()) {
            val ids = JSONArray(pendentes.toList()).toString()
            val js = "(function(ids){var r=[];(window.__mpTodas||[]).forEach(function(t){" +
                "if(/\\/v3\\/mci\\/items\\//.test(t.url))return;" +
                "for(var i=0;i<ids.length;i++){var k=(t.texto||'').indexOf(ids[i]);" +
                "if(k>=0){r.push({url:t.url,id:ids[i],trecho:t.texto.slice(Math.max(0,k-300),k+900)});break;}}});" +
                "return JSON.stringify(r.slice(-5));})($ids)"
            webView.evaluateJavascript(js) { bruto ->
                runCatching {
                    val a = JSONArray(JSONTokener(bruto).nextValue() as String)
                    for (i in 0 until a.length()) a.optJSONObject(i)?.let { o ->
                        CursoApi.anotarResposta(this, o.optString("url"), o.optString("id"), o.optString("trecho"))
                    }
                }
            }
        }
        webView.evaluateJavascript("JSON.stringify({cj:window.__mpCab||{},ec:window.__mpCabEc||{}})") { bruto ->
            runCatching {
                val o = JSONObject(JSONTokener(bruto).nextValue() as String)
                val cabEst = if ((url ?: "").contains("vestibulares.estrategia.com")) "cab_vest" else "cab"
                listOf("cj" to cabEst, "ec" to "cab_ec").forEach { (k, chave) ->
                    val x = o.optJSONObject(k) ?: return@forEach
                    val m = HashMap<String, String>()
                    x.keys().forEach { n -> m[n] = x.optString(n) }
                    CursoApi.salvarCabecalhos(this, m, SiteOpcoes.uaCelular(this), chave)
                }
            }
        }
    }

    // ------------------------------------------------------------ investigação
    @Volatile private var investigando = false
    private val requisicoesInv = ArrayList<String>()
    private val principal = Handler(Looper.getMainLooper())
    private var conclusaoAgendada = false
    private val concluirInvestigacao = Runnable { concluirInvestigacao() }

    private lateinit var barra: BarraNavegacao

    private fun aviso(msg: String) = Ui.aviso(this, msg)

    private fun cookies(url: String) = CookieManager.getInstance().getCookie(url)

    private fun abrirDownloads() = BarraNavegacao.ir(this, R.id.nav_downloads)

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
        // login usado pelo site na API: guardado para as playlists funcionarem fora do site
        if (request.url.host == "api.estrategia.com") {
            // rotas com id (ex.: o vídeo de um "documento"): o app aprende onde o site busca cada coisa
            runCatching { CursoApi.anotarRotaApi(this, request.url) }
            // formato exato do pedido dos dados de uma seção (parâmetros que o site usa)
            if (Regex("^/v3/mci/items/[0-9a-f-]{36}/?$").matches(request.url.path ?: "")) {
                runCatching { CursoApi.salvarFormatoItem(this, request.url.encodedQuery) }
            }
            val agora = System.currentTimeMillis()
            // o login de cada site do Estratégia (Carreiras Jurídicas / Vestibulares) fica separado
            val chave = if (origemPagina.contains("vestibulares.estrategia.com")) "cab_vest" else "cab"
            if (agora - ultimoCab > 15_000 || chave != ultimaChaveCab) {
                ultimoCab = agora; ultimaChaveCab = chave
                runCatching { CursoApi.salvarCabecalhos(this, HashMap(request.requestHeaders), null, chave) }
            }
        }
        // login do Estratégia Concursos (guardado à parte: é outro sistema)
        if (request.url.host == "api.estrategiaconcursos.com.br" && request.requestHeaders.keys.any { it.equals("authorization", true) }) {
            runCatching { CursoApi.salvarCabecalhos(this, HashMap(request.requestHeaders), null, "cab_ec") }
        }
        // login do Gran Cursos: cabeçalhos que o site usa na API da jornada do aluno e nas páginas do aluno
        val hostGr = request.url.host ?: ""
        if (hostGr.endsWith("grancursosonline.com.br") && !request.isForMainFrame) {
            val chave = when { hostGr.startsWith("jornada-aluno-api.") -> "cab_gr"; hostGr == "www.grancursosonline.com.br" -> "cab_gr_www"; else -> null }
            val agora = System.currentTimeMillis()
            if (chave != null && request.requestHeaders.isNotEmpty() && agora - (ultimoCabGr[chave] ?: 0L) > 15_000) {
                ultimoCabGr[chave] = agora
                runCatching { CursoApi.salvarCabecalhos(this, HashMap(request.requestHeaders), null, chave) }
            }
        }
        // login do Direção Concursos: cabeçalhos que o site usa na API do aluno
        if (hostGr == "prod-api.direcaoconcursos.com.br" && !request.isForMainFrame && request.method != "OPTIONS") {
            val agora = System.currentTimeMillis()
            if (request.requestHeaders.isNotEmpty() && agora - (ultimoCabGr["cab_dc"] ?: 0L) > 15_000) {
                ultimoCabGr["cab_dc"] = agora
                runCatching { Direcao.guardarCabecalhos(this, HashMap(request.requestHeaders)) }
            }
        }
        if (investigando) {
            synchronized(requisicoesInv) { if (requisicoesInv.size < 6000) requisicoesInv += u }
            if (!conclusaoAgendada && (caminho.endsWith(".m3u8") || u.contains(".m3u8", true) || caminho.endsWith(".mp4"))) {
                conclusaoAgendada = true
                // deixa a aula tocar um pouco para registrar tudo
                principal.postDelayed(concluirInvestigacao, 15_000)
            }
        }
        // OK.ru: pedidos ao OK e aos servidores de vídeo/envio dele (sem os valores da query), para a investigação
        run {
            val h = (request.url.host ?: "").lowercase()
            if ((h.endsWith("ok.ru") || h.endsWith("mycdn.me") || h.endsWith("okcdn.ru") || h.endsWith("odnoklassniki.ru")) &&
                !Regex("\\.(js|css|png|jpe?g|gif|svg|webp|woff2?|ts|m4s)$").containsMatchIn(caminho)) synchronized(pedidosOk) {
                // cmd/a/st.cmd/st.m são nomes de ação (não segredo): ficam visíveis; o resto, mascarado
                val q = request.url.queryParameterNames.joinToString("&") { k ->
                    if (k in setOf("cmd", "a", "st.cmd", "st.m", "st.ft")) "$k=${request.url.getQueryParameter(k)?.take(40)}" else "$k=•" }
                val cab = request.requestHeaders.keys.filter { !it.startsWith("sec-ch", true) }.joinToString(", ")
                pedidosOk.addLast("${request.method} $h${request.url.path}${if (q.isNotEmpty()) "?$q" else ""} · cabeçalhos: $cab")
                while (pedidosOk.size > 150) pedidosOk.removeFirst()
            }
        }
        // Panda Video (player do Focus): pedidos do player, para a investigação (sem os valores da query)
        if ((request.url.host ?: "").contains("pandavideo", true) && !caminho.endsWith(".m4s") && !caminho.endsWith(".ts")) synchronized(pedidosPanda) {
            val q = request.url.queryParameterNames.joinToString("&") { "$it=•" }
            val h = request.requestHeaders.entries.joinToString(", ") { (k, v) ->
                if (k.equals("Referer", true) || k.equals("Origin", true)) "$k=${v.substringBefore('?')}" else k }
            pedidosPanda.addLast("${request.method} ${request.url.host}${request.url.path}${if (q.isNotEmpty()) "?$q" else ""} · cabeçalhos: $h")
            while (pedidosPanda.size > 80) pedidosPanda.removeFirst()
        }
        // pedido de qualquer servidor com o id de um vídeo "documento" que o app ainda não abre
        runCatching { CursoApi.anotarPedido(this, request.url) }
        val host = request.url.host
        if (host != null && !request.isForMainFrame) synchronized(recentes) {
            recentes.addLast(host + (request.url.path ?: ""))
            while (recentes.size > 600) recentes.removeFirst()
        }
        if (ehMidia && host != null) synchronized(cabecalhos) { cabecalhos[host] = HashMap(request.requestHeaders) }
    }

    private fun montarPedido(src: String, titulo: String) = JSONObject().apply {
            put("titulo", BaixarService.nomeSeguro(titulo))
            put("src", src)
            put("ua", SiteOpcoes.uaCelular(this@MainActivity))
            put("referer", webView.url ?: URL_INICIAL)
            put("m3u8", JSONArray(synchronized(m3u8Vistas) { m3u8Vistas.asReversed().toList() }))
            put("recentes", JSONArray(synchronized(recentes) { recentes.reversed().take(400) }))
            put("mpd", JSONArray(synchronized(mpdVistas) { mpdVistas.asReversed().toList() }))
            put("cabecalhos", JSONObject().also { o ->
                synchronized(cabecalhos) { cabecalhos.forEach { (h, m) -> o.put(h, JSONObject(m)) } }
            })
        }

    // ------------------------------------------------------------ qualidade fixa

    private val naoRepassar = setOf("range", "host", "connection", "accept-encoding", "content-length", "cookie", "if-range", "if-none-match", "if-modified-since")

    /**
     * Com uma qualidade escolhida, entrega ao player do site uma lista de
     * qualidades contendo só a resolução escolhida (a mais próxima, sem passar dela).
     */
    private fun aplicarQualidade(req: WebResourceRequest): WebResourceResponse? {
        val alvo = alvoAltura
        if (alvo <= 0 || req.method != "GET" || req.isForMainFrame) return null
        val u = req.url.toString()
        if (!u.contains(".m3u8", ignoreCase = true)) return null

        val c = URL(u).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000
            c.readTimeout = 20_000
            c.instanceFollowRedirects = true
            req.requestHeaders.forEach { (k, v) -> if (k.lowercase() !in naoRepassar) c.setRequestProperty(k, v) }
            cookies(u)?.let { c.setRequestProperty("Cookie", it) }
            if (c.responseCode !in 200..299) return null
            val txt = c.inputStream.use { String(it.readBytes()) }
            if (!txt.contains("#EXTM3U")) return null
            val final = c.url.toString()
            val novo = if (txt.contains("#EXT-X-STREAM-INF")) filtrarMaster(txt, final, alvo) else absolutizar(txt, final)

            val origem = req.requestHeaders.entries.firstOrNull { it.key.equals("Origin", true) }?.value
                ?: origemPagina
            val cab = mapOf(
                "Access-Control-Allow-Origin" to origem,
                "Access-Control-Allow-Credentials" to "true",
                "Cache-Control" to "no-cache"
            )
            return WebResourceResponse("application/vnd.apple.mpegurl", "utf-8", 200, "OK", cab,
                ByteArrayInputStream(novo.toByteArray()))
        } finally {
            c.disconnect()
        }
    }

    private fun absoluto(base: String, rel: String) = runCatching { URL(URL(base), rel).toString() }.getOrDefault(rel)

    /** Troca endereços relativos por absolutos (a lista pode ter vindo de um redirecionamento). */
    private fun absolutizar(txt: String, base: String): String = txt.lines().joinToString("\n") { linha ->
        val l = linha.trim()
        when {
            l.isEmpty() -> linha
            !l.startsWith("#") -> absoluto(base, l)
            l.contains("URI=\"") -> Regex("URI=\"([^\"]*)\"").replace(l) { m -> "URI=\"${absoluto(base, m.groupValues[1])}\"" }
            else -> linha
        }
    }

    private fun filtrarMaster(txt: String, base: String, alvo: Int): String {
        val linhas = txt.lines().map { it.trim() }
        data class V(val inf: String, val uri: String, val altura: Int)
        val vs = mutableListOf<V>()
        linhas.forEachIndexed { i, l ->
            if (l.startsWith("#EXT-X-STREAM-INF")) {
                val uri = linhas.drop(i + 1).firstOrNull { it.isNotEmpty() && !it.startsWith("#") } ?: return@forEachIndexed
                val alt = Regex("RESOLUTION=\\d+x(\\d+)").find(l)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                vs += V(l, uri, alt)
            }
        }
        if (vs.isEmpty() || vs.all { it.altura == 0 }) return absolutizar(txt, base)
        val escolhida = vs.filter { it.altura in 1..alvo }.maxByOrNull { it.altura }
            ?: vs.filter { it.altura > 0 }.minByOrNull { it.altura }!!
        val saida = StringBuilder()
        var pular = false
        for (l in linhas) {
            when {
                l.startsWith("#EXT-X-STREAM-INF") -> {
                    pular = l != escolhida.inf
                    if (!pular) saida.append(l).append('\n')
                }
                l.isNotEmpty() && !l.startsWith("#") -> {
                    if (!pular) saida.append(absoluto(base, l)).append('\n')
                    pular = false
                }
                l.contains("URI=\"") -> saida.append(
                    Regex("URI=\"([^\"]*)\"").replace(l) { m -> "URI=\"${absoluto(base, m.groupValues[1])}\"" }
                ).append('\n')
                else -> saida.append(l).append('\n')
            }
        }
        return saida.toString()
    }

    /** Recarrega a página registrando tudo; o relatório abre sozinho quando a aula tocar. */
    private fun iniciarInvestigacao() {
        synchronized(requisicoesInv) { requisicoesInv.clear() }
        investigando = true
        conclusaoAgendada = false
        principal.removeCallbacks(concluirInvestigacao)
        principal.postDelayed(concluirInvestigacao, 90_000) // limite
        webView.evaluateJavascript("window.__mp && window.__mp.fechar()", null)
        webView.reload()
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle("Investigando o vídeo")
            .setMessage("A página foi recarregada.\n\nDê play na aula e deixe tocar. Em uns 15 segundos o relatório abre sozinho.")
            .setPositiveButton("Ok", null)
            .show()
    }

    private fun concluirInvestigacao() {
        if (!investigando) return
        investigando = false
        principal.removeCallbacks(concluirInvestigacao)
        aviso("Analisando o vídeo… (leva alguns segundos)")
        val js = """
            (function(){
              var r = [];
              document.querySelectorAll('a[href],source[src],video[src],[data-src],[data-url],[download]').forEach(function(e){
                ['href','src','data-src','data-url'].forEach(function(k){
                  var v = e.getAttribute(k);
                  if (v && /mp4|m3u8|download|video/i.test(v)) {
                    try { r.push({fonte: 'página <' + e.tagName.toLowerCase() + '>', url: new URL(v, location.href).href}); } catch (x) {}
                  }
                });
              });
              var v = (window.__mp && window.__mp.video && window.__mp.video()) || document.querySelector('video');
              return JSON.stringify({
                textos: (window.__mpTextos || []).map(function(t){ return t.texto; }),
                achados: (window.__mpAchados || []).slice(0, 3000),
                dom: r,
                src: v ? (v.currentSrc || v.src || '') : '',
                titulo: document.title || ''
              });
            })()
        """.trimIndent()
        webView.evaluateJavascript(js) { bruto ->
            val texto = runCatching { JSONTokener(bruto).nextValue() as? String }.getOrNull() ?: "{}"
            val o = runCatching { JSONObject(texto) }.getOrElse { JSONObject() }
            val pedido = montarPedido(o.optString("src"), o.optString("titulo", "videoaula"))
            val pagina = webView.url ?: ""
            val reqs = synchronized(requisicoesInv) { requisicoesInv.toList() }
            Thread {
                runCatching { Investigacao.executar(pedido, pagina, reqs, texto) }
                    .onFailure { e -> Investigacao.relatorio = "Falha na investigação: ${e.message}" }
                runOnUiThread { startActivity(Intent(this, InvestigacaoActivity::class.java)) }
            }.start()
        }
    }

    // ------------------------------------------------------------ capítulo inteiro

    /** Automação na página: aperta "Carregar Anterior/Próximo" até ter o capítulo todo. */
    private val jsCarregarCapitulo = """
(function(){
  if (window.__mpCap && !window.__mpCap.fim) return 'rodando';
  var st = window.__mpCap = {fim:false, cancelar:false, fase:'', cliques:0, achado:0, alvo:0, msg:'',
                             inicio:(window.__mpTextos||[]).length, fimA:-1, marcas:[]};
  function seg(t){ var m = /(\d+)\s*h\s*(\d+)\s*min/i.exec(t) || /(\d+)\s*min/i.exec(t);
    if (!m) return 0; return m.length > 2 ? (+m[1])*3600 + (+m[2])*60 : (+m[1])*60; }
  function hms(s){ if (!s) return 0; var p = String(s).split(':').map(Number);
    return p.length === 3 ? p[0]*3600 + p[1]*60 + p[2] : p.length === 2 ? p[0]*60 + p[1] : (p[0]||0); }
  var ROT = /Tempo de v[ií]deo no cap[ií]tulo/i;
  function cartoes(){
    var n = 0;
    document.querySelectorAll('body *').forEach(function(e){
      var t = e.innerText || '';
      if (t.length > 150 || !ROT.test(t)) return;
      for (var i = 0; i < e.children.length; i++) if (ROT.test(e.children[i].innerText || '')) return;
      n++;
    });
    return n;
  }
  function alvo(){
    var cap = 0, menor = 1e9;
    document.querySelectorAll('body *').forEach(function(e){
      var t = (e.innerText || '').replace(/\s+/g,' ');
      if (t.length < 120 && ROT.test(t)) { var s = seg(t); if (s && t.length < menor) { menor = t.length; cap = s; } }
    });
    return cap;
  }
  function soma(){
    var vistos = {}, total = 0;
    function andar(o){
      if (!o || typeof o !== 'object') return;
      if (Array.isArray(o)) { o.forEach(andar); return; }
      var mp4 = (typeof o.data === 'string' && /\.mp4/i.test(o.data)) ? o.data : null;
      if (!mp4 && o.resolutions && typeof o.resolutions === 'object')
        for (var k in o.resolutions) { var v = o.resolutions[k]; if (typeof v === 'string' && /\.mp4/i.test(v)) { mp4 = v; break; } }
      if (mp4 && (o.video_duration || o.type === 'video')) {
        var c = mp4.split('?')[0];
        if (!vistos[c]) { vistos[c] = 1; total += hms(o.video_duration); }
        return;
      }
      for (var k2 in o) andar(o[k2]);
    }
    (window.__mpTextos || []).forEach(function(t){ try { andar(JSON.parse(t.texto)); } catch (e) {} });
    return total;
  }
  function botao(rx){
    var achado = null;
    document.querySelectorAll('button, a, [role=button], div, span').forEach(function(b){
      if (achado) return;
      var t = (b.innerText || '').trim();
      if (rx.test(t) && b.offsetParent !== null && b.children.length < 3) achado = b;
    });
    return achado;
  }
  function esperar(n, cb){
    var t0 = Date.now();
    var i = setInterval(function(){
      if (st.cancelar) { clearInterval(i); return fim('cancelado'); }
      if ((window.__mpTextos||[]).length > n || Date.now() - t0 > 9000) { clearInterval(i); setTimeout(cb, 700); }
    }, 300);
  }
  function tituloCapitulo(){
    var card = null, menor = 1e9;
    document.querySelectorAll('body *').forEach(function(e){
      var t = e.innerText || '';
      if (t.length < 150 && ROT.test(t) && t.length < menor) { menor = t.length; card = e; }
    });
    if (!card) return '';
    var tit = '';
    document.querySelectorAll('h1,h2,h3').forEach(function(h){
      if (h.compareDocumentPosition(card) & Node.DOCUMENT_POSITION_FOLLOWING) tit = h.innerText;
    });
    return (tit || '').replace(/\s+/g, ' ').trim();
  }
  function fim(m){ st.titulo = tituloCapitulo(); st.achado = soma(); st.alvo = st.alvo || alvo(); st.msg = m; if (st.fimA < 0) st.fimA = (window.__mpTextos||[]).length; st.fim = true; }
  function anterior(){
    st.fase = 'anterior';
    if (st.cancelar) return fim('cancelado');
    if (cartoes() > 0 || st.cliques >= 15) return proximo();
    var b = botao(/^Carregar Anterior$/i);
    if (!b) return proximo();
    var n = (window.__mpTextos||[]).length;
    st.marcas.push(n);
    b.scrollIntoView({block:'center'}); b.click(); st.cliques++;
    esperar(n, anterior);
  }
  function proximo(){
    if (st.fimA < 0) st.fimA = (window.__mpTextos||[]).length;
    st.fase = 'proximo';
    if (st.cancelar) return fim('cancelado');
    st.alvo = alvo(); st.achado = soma();
    if (st.alvo && st.achado >= st.alvo - Math.max(120, st.alvo / 30)) return fim('completo');
    if (cartoes() > 1) return fim('chegou ao próximo capítulo');
    if (st.cliques >= 60) return fim('limite de seções');
    var b = botao(/^Carregar Pr[oó]ximo$/i);
    if (!b) return fim('fim da página');
    var n = (window.__mpTextos||[]).length;
    b.scrollIntoView({block:'center'}); b.click(); st.cliques++;
    esperar(n, proximo);
  }
  st.alvo = alvo(); st.achado = soma();
  anterior();
  return 'ok';
})()
    """.trimIndent()

    /**
     * Carrega todas as seções do capítulo pelo próprio site (botões "Carregar
     * Anterior/Próximo"), somando o tempo até bater com o total do capítulo.
     */
    private fun baixarCapitulo() {
        webView.evaluateJavascript("window.__mp && window.__mp.fechar()", null)
        val msg = TextView(this).apply {
            val p = (20 * resources.displayMetrics.density).toInt()
            setPadding(p, p / 2, p, 0); textSize = 15f
            text = "Carregando as seções do capítulo…"
        }
        val janela = com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle("Capítulo inteiro")
            .setView(msg)
            .setNegativeButton("Parar") { _, _ -> webView.evaluateJavascript("window.__mpCap && (window.__mpCap.cancelar = true)", null) }
            .setCancelable(false)
            .show()
        webView.evaluateJavascript(jsCarregarCapitulo, null)
        val pergunta = "JSON.stringify(window.__mpCap || {})"
        lateinit var checar: Runnable
        checar = Runnable {
            if (isFinishing || isDestroyed) return@Runnable
            webView.evaluateJavascript(pergunta) { bruto ->
                val st = runCatching { JSONObject(JSONTokener(bruto).nextValue() as String) }.getOrElse { JSONObject() }
                val achado = st.optInt("achado")
                val alvo = st.optInt("alvo")
                msg.text = "Carregando as seções do capítulo…\n\n" +
                    "Seções carregadas: ${st.optInt("cliques")}\n" +
                    "Vídeos encontrados: ${Juntar.tempo(achado)}" + (if (alvo > 0) " de ${Juntar.tempo(alvo)}" else "")
                if (st.optBoolean("fim")) {
                    janela.dismiss()
                    if (st.optString("msg") != "cancelado") concluirCapitulo(st)
                } else principal.postDelayed(checar, 1000)
            }
        }
        principal.postDelayed(checar, 1200)
    }

    private fun concluirCapitulo(st: JSONObject) {
        webView.evaluateJavascript("JSON.stringify((window.__mpTextos||[]).map(function(t){return t.texto;}))") { bruto ->
            val textos = runCatching {
                val arr = JSONArray(JSONTokener(bruto).nextValue() as String)
                (0 until arr.length()).map { arr.getString(it) }
            }.getOrElse { emptyList() }
            val inicio = st.optInt("inicio").coerceIn(0, textos.size)
            val fimA = st.optInt("fimA", inicio).let { if (it < inicio) inicio else it }.coerceAtMost(textos.size)
            val marcas = st.optJSONArray("marcas")?.let { a -> (0 until a.length()).map { a.getInt(it) } }.orEmpty()
            // ordem: seções carregadas para trás (da mais antiga), as que já estavam, as carregadas para frente
            val lotesA = (marcas + fimA).zipWithNext().map { (x, y) -> textos.subList(x.coerceIn(0, textos.size), y.coerceIn(0, textos.size)) }
            val ordem = lotesA.asReversed().flatten() + textos.subList(0, inicio) + textos.subList(fimA, textos.size)
            val alvo = st.optInt("alvo")

            val vistos = HashSet<String>()
            val grupos = mutableListOf<Capitulo.Grupo>()
            var acumulado = 0
            for (t in ordem) {
                if (alvo > 0 && acumulado >= alvo - maxOf(120, alvo / 30)) break // já completou o capítulo
                val vids = Juntar.videosDaPagina(listOf(t)).filter { vistos.add(it.url.substringBefore('?')) }
                if (vids.isEmpty()) continue
                val o = runCatching { JSONObject(t) }.getOrNull()
                val dados = o?.optJSONObject("data") ?: o
                val tit = listOf("title", "name").map { dados?.optString(it).orEmpty() }.firstOrNull { it.isNotBlank() }
                grupos += Capitulo.Grupo(tit ?: "Seção ${grupos.size + 1}", vids)
                acumulado += vids.sumOf { it.duracao }
            }
            if (grupos.isEmpty()) {
                aviso("Não encontrei vídeos nesta página")
                return@evaluateJavascript
            }
            val titulo = st.optString("titulo").ifBlank { webView.title?.substringBefore(" | ")?.trim().orEmpty() }
            mostrarCapitulo(Capitulo.Resultado(titulo, grupos, ""), alvo, montarPedido("", ""))
        }
    }

    /** Tela de escolha dos vídeos do capítulo (layout próprio, tela cheia). */
    private fun mostrarCapitulo(r: Capitulo.Resultado, siteCap: Int, pedidoBase: JSONObject) {
        val den = resources.displayMetrics.density
        fun dp(v: Int) = (v * den).toInt()
        val corFundo = App.fundoSolido()
        val corCartao = Ui.cor(this, R.color.mp_superficie)
        val corLinha = Ui.cor(this, R.color.mp_linha)
        val corTexto = Ui.cor(this, R.color.mp_texto)
        val corSuave = Ui.cor(this, R.color.mp_texto2)
        val corDestaque = Ui.cor(this, R.color.mp_destaque)
        val corAlerta = Ui.cor(this, R.color.mp_alerta)
        val corOk = Ui.cor(this, R.color.mp_ok)
        val corSobre = Ui.cor(this, R.color.mp_sobre_destaque)
        fun fundo(cor: Int, raio: Int, borda: Int = 0, corBorda: Int = 0) =
            android.graphics.drawable.GradientDrawable().apply {
                setColor(cor); cornerRadius = dp(raio).toFloat()
                if (borda > 0) setStroke(dp(borda), corBorda)
            }
        fun texto(t: String, tam: Float, cor: Int, negrito: Boolean = false) = TextView(this).apply {
            text = t; textSize = tam; setTextColor(cor)
            if (negrito && tam >= Ui.TAMANHO_TITULO) Ui.titulo(this)
            else if (negrito) setTypeface(typeface, android.graphics.Typeface.BOLD)
        }

        // Seções com o mesmo título seguidas viram uma só.
        val grupos = mutableListOf<Pair<String, MutableList<VideoPagina>>>()
        r.grupos.forEach { g ->
            if (grupos.isNotEmpty() && grupos.last().first == g.titulo) grupos.last().second += g.videos
            else grupos += g.titulo to g.videos.toMutableList()
        }
        // Nome curto: tira "NN - <título da seção> - " e " - LDI".
        fun partes(nome: String, secao: String): Pair<String, String> {
            val m = Regex("^\\s*(\\d+)\\s*[-–.]\\s*(.*)$").find(nome)
            var num = m?.groupValues?.get(1) ?: ""
            var resto = m?.groupValues?.get(2) ?: nome
            if (secao.isNotBlank() && resto.startsWith(secao, ignoreCase = true))
                resto = resto.substring(secao.length).trimStart(' ', '-', '–', ':')
            resto = resto.replace(Regex("\\s*-\\s*LDI\\s*$", RegexOption.IGNORE_CASE), "").trim()
            if (resto.isBlank()) resto = nome
            return num to resto
        }

        val dlg = android.app.Dialog(this, R.style.Theme_MeuPlayer)
        val raiz = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setBackgroundColor(corFundo)
        }
        ViewCompat.setOnApplyWindowInsetsListener(raiz) { v, ins ->
            val b = ins.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(b.left, b.top, b.right, b.bottom); ins
        }

        // ---- topo
        val topo = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(4), dp(16), dp(4))
        }
        topo.addView(ImageButton(this).apply {
            setImageResource(R.drawable.ic_fechar)
            imageTintList = android.content.res.ColorStateList.valueOf(corTexto)
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            contentDescription = "Fechar"
            setOnClickListener { dlg.dismiss() }
        }, android.widget.LinearLayout.LayoutParams(dp(48), dp(48)))
        val cabecalho = android.widget.LinearLayout(this).apply { orientation = android.widget.LinearLayout.VERTICAL }
        cabecalho.addView(texto("Baixar capítulo", 13f, corSuave, true))
        cabecalho.addView(texto(r.titulo.ifBlank { "Capítulo" }, 18f, corTexto, true).apply {
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
        })
        topo.addView(cabecalho, android.widget.LinearLayout.LayoutParams(0, -2, 1f))
        raiz.addView(topo)

        val conteudo = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(16))
        }

        // ---- resumo
        val resumo = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            background = fundo(corCartao, 14)
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        val totalTxt = texto("", 30f, corTexto, true)
        val detalheTxt = texto("", 14f, corSuave)
        val statusTxt = texto("", 13f, corOk, true).apply { setPadding(dp(10), dp(5), dp(10), dp(5)) }
        val linhaStatus = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, 0)
        }
        linhaStatus.addView(statusTxt)
        val carregarMais = texto("Carregar o resto", 13f, corDestaque, true).apply {
            setPadding(dp(14), dp(5), dp(4), dp(5))
            setOnClickListener { dlg.dismiss(); baixarCapitulo() }
        }
        linhaStatus.addView(carregarMais)
        resumo.addView(totalTxt); resumo.addView(detalheTxt); resumo.addView(linhaStatus)
        conteudo.addView(resumo)

        val totalCap = r.duracao
        if (siteCap > 0) {
            val dif = siteCap - totalCap
            val completo = kotlin.math.abs(dif) <= maxOf(120, siteCap / 30) || dif < 0
            statusTxt.text = if (completo) "✓ Capítulo completo" else "Faltam ~${Juntar.tempo(dif)} de ${Juntar.tempo(siteCap)}"
            val c = if (completo) corOk else corAlerta
            statusTxt.setTextColor(c)
            statusTxt.background = fundo(android.graphics.Color.argb(40, android.graphics.Color.red(c), android.graphics.Color.green(c), android.graphics.Color.blue(c)), 12)
            carregarMais.visibility = if (completo) View.GONE else View.VISIBLE
        } else {
            linhaStatus.visibility = View.GONE
        }

        // ---- resolução diferente
        var modoDiferente = "ampliar"
        val cartaoRes = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            background = fundo(corCartao, 14, 1, corAlerta)
            setPadding(dp(16), dp(12), dp(16), dp(14))
            visibility = View.GONE
        }
        val resTitulo = texto("", 14f, corAlerta, true)
        val resAjuda = texto("", 12.5f, corSuave).apply { setPadding(0, dp(8), 0, 0) }
        val chips = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            setPadding(0, dp(10), 0, 0)
        }
        val modos = listOf(
            Triple("ampliar", "Ampliar", "Converte só esse vídeo para a resolução dos demais. Arquivo único, toca em qualquer player."),
            Triple("colar", "Colar", "Cola sem converter: cada trecho fica na resolução original. Alguns players podem falhar nesse trecho."),
            Triple("separar", "À parte", "Esse vídeo vai num arquivo separado; os demais ficam juntos.")
        )
        val chipViews = mutableListOf<TextView>()
        fun marcarModo(k: String) {
            modoDiferente = k
            modos.forEachIndexed { i, (chave, _, ajuda) ->
                val sel = chave == k
                chipViews[i].setTextColor(if (sel) corSobre else corTexto)
                chipViews[i].background = if (sel) fundo(corAlerta, 18) else fundo(android.graphics.Color.TRANSPARENT, 18, 1, corLinha)
                if (sel) resAjuda.text = ajuda
            }
        }
        modos.forEachIndexed { i, (k, rot, _) ->
            val c = texto(rot, 13f, corTexto, true).apply {
                gravity = android.view.Gravity.CENTER
                setPadding(dp(8), dp(8), dp(8), dp(8))
                setOnClickListener { marcarModo(k) }
            }
            chipViews += c
            chips.addView(c, android.widget.LinearLayout.LayoutParams(0, -2, 1f).apply { if (i > 0) leftMargin = dp(8) })
        }
        cartaoRes.addView(resTitulo); cartaoRes.addView(chips); cartaoRes.addView(resAjuda)
        marcarModo("ampliar")
        conteudo.addView(cartaoRes, android.widget.LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })

        // ---- lista
        val linhaLista = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(18), dp(4), dp(6))
        }
        linhaLista.addView(Ui.titulo(texto("Vídeos", 15f, corSuave)),
            android.widget.LinearLayout.LayoutParams(0, -2, 1f))
        val todos = texto("Desmarcar todos", 13f, corDestaque, true)
        linhaLista.addView(todos)
        conteudo.addView(linhaLista)

        val caixas = mutableListOf<Pair<android.widget.CheckBox, VideoPagina>>()
        val selos = HashMap<VideoPagina, TextView>()
        val cartaoLista = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            background = fundo(corCartao, 14)
            setPadding(0, dp(4), 0, dp(4))
        }
        val tint = android.content.res.ColorStateList.valueOf(corDestaque)
        grupos.forEachIndexed { gi, (titulo, vids) ->
            if (gi > 0) cartaoLista.addView(View(this).apply { setBackgroundColor(corLinha) },
                android.widget.LinearLayout.LayoutParams(-1, 1).apply { topMargin = dp(4) })
            cartaoLista.addView(texto(titulo, 13f, corSuave, true).apply { setPadding(dp(16), dp(12), dp(16), dp(4)) })
            vids.forEach { v ->
                val (num, nomeCurto) = partes(v.nome, titulo)
                val linha = android.widget.LinearLayout(this).apply {
                    orientation = android.widget.LinearLayout.HORIZONTAL
                    gravity = android.view.Gravity.CENTER_VERTICAL
                    setPadding(dp(6), dp(6), dp(16), dp(6))
                    isClickable = true
                    foreground = TypedValue().let { tv ->
                        theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true); getDrawable(tv.resourceId)
                    }
                }
                val cb = android.widget.CheckBox(this).apply { isChecked = true; buttonTintList = tint }
                linha.addView(cb)
                val bloco = android.widget.LinearLayout(this).apply { orientation = android.widget.LinearLayout.VERTICAL }
                bloco.addView(texto(if (num.isNotEmpty()) "$num · $nomeCurto" else nomeCurto, 14.5f, corTexto).apply {
                    maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END
                })
                val selo = texto("", 11f, corSobre, true).apply {
                    background = fundo(corAlerta, 6); setPadding(dp(6), dp(1), dp(6), dp(1)); visibility = View.GONE
                }
                bloco.addView(selo, android.widget.LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(4) })
                selos[v] = selo
                linha.addView(bloco, android.widget.LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(2) })
                linha.addView(texto(Juntar.tempo(v.duracao), 13f, corSuave).apply { setPadding(dp(12), 0, 0, 0) })
                linha.setOnClickListener { cb.isChecked = !cb.isChecked }
                caixas += cb to v
                cartaoLista.addView(linha)
            }
        }
        conteudo.addView(cartaoLista)
        raiz.addView(android.widget.ScrollView(this).apply { addView(conteudo) },
            android.widget.LinearLayout.LayoutParams(-1, 0, 1f))

        // ---- rodapé
        val rodape = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            setBackgroundColor(corCartao)
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        val porSecao = texto("Um por seção", 15f, corTexto, true).apply {
            gravity = android.view.Gravity.CENTER
            background = fundo(android.graphics.Color.TRANSPARENT, 24, 1, corLinha)
            setPadding(0, dp(13), 0, dp(13))
        }
        val umArquivo = texto("Baixar em 1 arquivo", 15f, corSobre, true).apply {
            gravity = android.view.Gravity.CENTER
            background = fundo(corDestaque, 24)
            setPadding(0, dp(13), 0, dp(13))
        }
        rodape.addView(porSecao, android.widget.LinearLayout.LayoutParams(0, -2, 1f))
        rodape.addView(umArquivo, android.widget.LinearLayout.LayoutParams(0, -2, 1.3f).apply { leftMargin = dp(10) })
        raiz.addView(View(this).apply { setBackgroundColor(corLinha) }, android.widget.LinearLayout.LayoutParams(-1, 1))
        raiz.addView(rodape)

        fun selecionados() = caixas.filter { it.first.isChecked }.map { it.second }
        fun atualizar() {
            val sel = selecionados()
            totalTxt.text = Juntar.tempo(sel.sumOf { it.duracao })
            val tam = HlsCliente.tamanhoTexto(sel.sumOf { it.tamanho })
            detalheTxt.text = "${sel.size} de ${caixas.size} vídeos" + (if (tam.isNotEmpty()) " · $tam" else "")
            todos.text = if (sel.size == caixas.size) "Desmarcar todos" else "Marcar todos"
            val ativo = sel.isNotEmpty()
            listOf(porSecao, umArquivo).forEach { it.alpha = if (ativo) 1f else 0.4f; it.isEnabled = ativo }
        }
        caixas.forEach { (cb, _) -> cb.setOnCheckedChangeListener { _, _ -> atualizar() } }
        todos.setOnClickListener {
            val marcar = selecionados().size != caixas.size
            caixas.forEach { it.first.isChecked = marcar }
        }
        atualizar()

        fun pedidoDe(videos: List<VideoPagina>, nome: String) = JSONObject(pedidoBase.toString()).apply {
            put("titulo", BaixarService.nomeSeguro(nome))
            put("juntar", JSONArray().also { a ->
                videos.forEach { v ->
                    a.put(JSONObject().put("url", v.url).put("nome", v.nome).put("duracao", v.duracao).put("tamanho", v.tamanho))
                }
            })
            put("qualidade", "Original · ${videos.size} vídeos juntos · ${Juntar.tempo(videos.sumOf { it.duracao })}")
            put("diferente", modoDiferente)
        }
        umArquivo.setOnClickListener {
            val sel = selecionados()
            if (sel.isEmpty()) return@setOnClickListener
            dlg.dismiss()
            pedirNotificacoes()
            iniciarDownload(pedidoDe(sel, r.titulo.ifBlank { grupos.first().first } + " (completo)"))
        }
        porSecao.setOnClickListener {
            pedirNotificacoes()
            var n = 0
            grupos.forEachIndexed { i, (titulo, vids) ->
                val sel = vids.filter { v -> caixas.any { it.second === v && it.first.isChecked } }
                if (sel.isNotEmpty()) {
                    BaixarService.iniciar(this, pedidoDe(sel, "%02d - %s".format(i + 1, titulo)))
                    n++
                }
            }
            if (n > 0) { dlg.dismiss(); aviso("$n downloads na fila — acompanhe em Meus downloads") }
        }

        dlg.setContentView(raiz)
        dlg.show()

        // Confere a resolução de cada vídeo (em segundo plano).
        Thread {
            val cliente = HlsCliente(pedidoBase) {}
            val pool = java.util.concurrent.Executors.newFixedThreadPool(6)
            val res = try {
                pool.invokeAll(caixas.map { (_, v) -> java.util.concurrent.Callable { v to cliente.resolucao(v.url) } }, 60,
                    java.util.concurrent.TimeUnit.SECONDS).mapNotNull { runCatching { it.get() }.getOrNull() }.toMap()
            } finally { pool.shutdownNow() }
            val principal = res.entries.filter { it.value != null }
                .groupBy { it.value!! }.maxByOrNull { (_, l) -> l.sumOf { it.key.duracao } }?.key
            runOnUiThread {
                if (!dlg.isShowing || principal == null) return@runOnUiThread
                var diferentes = 0
                res.forEach { (v, rv) ->
                    if (rv != null && rv != principal) {
                        diferentes++
                        selos[v]?.apply { text = "${rv.second}p · resolução diferente"; visibility = View.VISIBLE }
                    }
                }
                if (diferentes > 0) {
                    resTitulo.text = if (diferentes == 1) "1 vídeo em resolução menor (os demais: ${principal.first}×${principal.second})"
                        else "$diferentes vídeos em resolução menor (os demais: ${principal.first}×${principal.second})"
                    cartaoRes.visibility = View.VISIBLE
                }
            }
        }.start()
    }

    /** Totais de vídeo que o próprio site mostra (seções e capítulo), em segundos. */
    private val jsTotais = """
        (function(){
          function seg(t){ var m = /(\d+)\s*h\s*(\d+)\s*min/i.exec(t) || /(\d+)\s*min/i.exec(t);
            if (!m) return 0; return m.length > 2 ? (+m[1])*3600 + (+m[2])*60 : (+m[1])*60; }
          var hs = Array.prototype.slice.call(document.querySelectorAll('h1,h2,h3,h4'));
          var secoes = [], vistos = {};
          document.querySelectorAll('body *').forEach(function(e){
            if (e.children.length > 3) return;
            var t = (e.innerText || '').replace(/\s+/g,' ');
            var m = /Tempo de v[ií]deos?\s*:\s*([0-9hmin ]+)/i.exec(t);
            if (!m || t.length > 200) return;
            var s = seg(m[1]); if (!s) return;
            var titulo = '';
            hs.forEach(function(h){ if (h.compareDocumentPosition(e) & Node.DOCUMENT_POSITION_FOLLOWING) titulo = h.innerText; });
            titulo = (titulo || '').replace(/\s+/g,' ').trim();
            if (vistos[titulo + s]) return; vistos[titulo + s] = 1;
            secoes.push({titulo: titulo, seg: s});
          });
          // menor elemento que tem o rótulo E um tempo (o número fica junto do rótulo certo)
          var cap = 0, menor = 1e9;
          document.querySelectorAll('body *').forEach(function(e){
            var t = (e.innerText || '').replace(/\s+/g,' ');
            if (t.length < 120 && /Tempo de v[ií]deo no cap[ií]tulo/i.test(t)) {
              var s = seg(t); if (s && t.length < menor) { menor = t.length; cap = s; }
            }
          });
          return JSON.stringify({secoes: secoes, capitulo: cap});
        })()
    """.trimIndent()

    /** Rola a página até o fim (algumas vezes) para o site carregar todos os vídeos. */
    private fun carregarResto() {
        aviso("Carregando os vídeos da página…")
        webView.evaluateJavascript("""
            (function(){
              var n = 0, ultimo = -1, parado = 0;
              var t = setInterval(function(){
                window.scrollBy(0, window.innerHeight * 0.9);
                document.querySelectorAll('[class*=scroll], main, section').forEach(function(e){
                  if (e.scrollHeight > e.clientHeight + 50) e.scrollTop += e.clientHeight * 0.9;
                });
                var h = document.documentElement.scrollHeight + window.scrollY;
                if (h === ultimo) parado++; else parado = 0;
                ultimo = h;
                if (++n > 80 || parado > 6) clearInterval(t);
              }, 350);
            })()
        """.trimIndent(), null)
        principal.postDelayed({ escolherParaJuntar() }, 30_000)
    }

    /** Lista os vídeos originais citados na página para juntar num .mp4 só. */
    private fun escolherParaJuntar() {
        webView.evaluateJavascript("JSON.stringify({textos:(window.__mpTextos||[]).map(function(t){return t.texto;}), totais: $jsTotais})") { bruto ->
            val o = runCatching { JSONObject(JSONTokener(bruto).nextValue() as String) }.getOrElse { JSONObject() }
            val textos = o.optJSONArray("textos")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
            val totais = runCatching { JSONObject(o.optString("totais", "{}")) }.getOrElse { JSONObject() }
            val secoes = totais.optJSONArray("secoes")?.let { a ->
                (0 until a.length()).map { a.getJSONObject(it).let { s -> s.optString("titulo") to s.optInt("seg") } }
            }.orEmpty().filter { it.second > 0 }
            val capitulo = totais.optInt("capitulo")
            val vids = Juntar.videosDaPagina(textos)
            if (vids.isEmpty()) {
                com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                    .setTitle("Nenhum vídeo encontrado")
                    .setMessage("O site ainda não carregou os vídeos desta página.")
                    .setPositiveButton("Carregar o resto") { _, _ -> carregarResto() }
                    .setNegativeButton("Cancelar", null)
                    .show()
                return@evaluateJavascript
            }
            // Compara o que foi encontrado com o total que o site mostra.
            val achado = vids.sumOf { it.duracao }
            val referencias = secoes.map { it.first.ifBlank { "Seção" } to it.second } +
                (if (capitulo > 0) listOf("Capítulo inteiro" to capitulo) else emptyList())
            val conferencia = StringBuilder()
            if (referencias.isNotEmpty()) {
                conferencia.append("Encontrados: ${vids.size} vídeos · ${Juntar.tempo(achado)}\n")
                referencias.forEach { (t, seg) ->
                    val dif = seg - achado
                    val marca = when {
                        kotlin.math.abs(dif) <= maxOf(90, seg / 30) -> "✅ completo"
                        dif > 0 -> "⚠️ faltam ~${Juntar.tempo(dif)}"
                        else -> "ok"
                    }
                    conferencia.append("Site · ${t.take(45)}: ${Juntar.tempo(seg)}  $marca\n")
                }
            }
            val falta = referencias.isNotEmpty() && referencias.none { (_, seg) ->
                kotlin.math.abs(seg - achado) <= maxOf(90, seg / 30) || achado > seg
            }
            if (falta) {
                com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                    .setTitle("Faltam vídeos")
                    .setMessage(conferencia.toString() + "\nO site ainda não carregou todos os vídeos. Toque em \"Carregar o resto\" — o app rola a página sozinho e reabre a lista (uns 30 s).")
                    .setPositiveButton("Carregar o resto") { _, _ -> carregarResto() }
                    .setNeutralButton("Juntar assim mesmo") { _, _ -> listaParaJuntar(vids, conferencia.toString()) }
                    .setNegativeButton("Cancelar", null)
                    .show()
                return@evaluateJavascript
            }
            listaParaJuntar(vids, conferencia.toString())
        }
    }

    private fun listaParaJuntar(vids: List<VideoPagina>, conferencia: String) {
        run {
            val marcados = BooleanArray(vids.size) { true }
            fun titulo(): String {
                val sel = vids.filterIndexed { i, _ -> marcados[i] }
                return "Juntar ${sel.size} vídeos · ${Juntar.tempo(sel.sumOf { it.duracao })}" +
                    HlsCliente.tamanhoTexto(sel.sumOf { it.tamanho }).let { if (it.isEmpty()) "" else " · $it" }
            }
            val rotulos = vids.mapIndexed { i, v ->
                "${i + 1}. ${v.nome}  ·  ${Juntar.tempo(v.duracao)}" +
                    HlsCliente.tamanhoTexto(v.tamanho).let { if (it.isEmpty()) "" else " · $it" }
            }.toTypedArray()
            if (conferencia.isNotBlank()) Ui.aviso(this, conferencia.trim())
            val d = com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle(titulo())
                .setMultiChoiceItems(rotulos, marcados) { dlg, i, v ->
                    marcados[i] = v
                    (dlg as AlertDialog).setTitle(titulo())
                }
                .setPositiveButton("Continuar") { _, _ ->
                    val sel = vids.filterIndexed { i, _ -> marcados[i] }
                    if (sel.isEmpty()) { aviso("Marque pelo menos um vídeo"); return@setPositiveButton }
                    pedirNotificacoes()
                    val base = sel.first().nome.replace(Regex("^\\s*\\d+\\s*[-–.]\\s*"), "").trim()
                    val nome = if (sel.size > 1) "$base (completo)" else base
                    val pedido = montarPedido("", nome)
                    pedido.put("juntar", JSONArray().also { a ->
                        sel.forEach { v ->
                            a.put(JSONObject().put("url", v.url).put("nome", v.nome)
                                .put("duracao", v.duracao).put("tamanho", v.tamanho))
                        }
                    })
                    pedido.put("qualidade", "Original · ${sel.size} vídeos juntos · ${Juntar.tempo(sel.sumOf { it.duracao })}")
                    iniciarDownload(pedido)
                }
                .setNegativeButton("Cancelar", null)
                .create()
            d.show()
        }
    }

    private fun baixarVideo(src: String, titulo: String) {
        pedirNotificacoes()
        val pedido = montarPedido(src, titulo)
        val ehHls = src.substringBefore('?').lowercase().endsWith(".m3u8") ||
            (!src.startsWith("http") && synchronized(m3u8Vistas) { m3u8Vistas.isNotEmpty() })
        if (!ehHls) {
            iniciarDownload(pedido)
            return
        }
        // Lê as qualidades disponíveis (e o .mp4 completo citado nos dados da aula) e deixa escolher.
        val carregando = janelaCarregando("Verificando as qualidades…", "Lendo as versões disponíveis desta aula")
        webView.evaluateJavascript("JSON.stringify((window.__mpTextos||[]).map(function(t){return t.texto;}))") { bruto ->
            val textos = runCatching {
                val arr = JSONArray(JSONTokener(bruto).nextValue() as String)
                (0 until arr.length()).map { arr.getString(it) }
            }.getOrElse { emptyList() }
            Thread {
                val cliente = HlsCliente(pedido) {}
                val qualidades = runCatching { cliente.analisar() }.getOrNull()
                val mp4s = runCatching { cliente.mp4sAcessiveis(textos, qualidades.orEmpty()) }.getOrElse { emptyList() }
                runOnUiThread { carregando.dismiss(); mostrarQualidades(pedido, qualidades, mp4s) }
            }.start()
        }
    }

    /** Uma opção de download, com o que é preciso para comparar qualidade. */
    private class Opcao(
        val rotulo: String, val altura: Int, val taxa: Long, val original: Boolean, val aplicar: (JSONObject) -> Unit
    )

    /** Mostra as resoluções (com tamanho real e kbps) para escolher; a melhor vem marcada com ★. */
    private fun mostrarQualidades(
        pedido: JSONObject, qualidades: List<HlsCliente.Variante>?, mp4s: List<HlsCliente.Mp4Testado>
    ) {
        if (isFinishing || isDestroyed) return
        val opcoes = mutableListOf<Opcao>()
        mp4s.forEachIndexed { i, m ->
            val res = if (m.altura > 0) "${m.altura}p" else if (mp4s.size == 1) "Original" else "Original ${i + 1}"
            val taxa = m.taxa()
            val rot = "$res · Original (MP4 completo) · ${HlsCliente.tamanhoTexto(m.teste.tamanho)}"
            opcoes += Opcao(rot, m.altura, taxa, true) { p ->
                p.put("src", m.mp4.url).put("qualidade", "$res MP4")
                p.remove("variante")
            }
        }
        qualidades.orEmpty().forEach { v ->
            val tam = HlsCliente.tamanhoTexto(v.tamanhoEstimado())
            val taxa = v.taxa()
            val rot = v.rotulo() + " · cópia em pedaços" + (if (tam.isNotEmpty()) " · ${if (v.tamanhoReal > 0) "" else "~"}$tam" else "")
            opcoes += Opcao(rot, v.altura, taxa, false) { p -> escolher(p, v) }
        }
        if (opcoes.isEmpty()) { iniciarDownload(pedido); return }
        if (opcoes.size == 1) { opcoes[0].aplicar(pedido); iniciarDownload(pedido); return }
        // O MP4 é o arquivo original; as versões em pedaços são cópias feitas dele.
        // Na mesma resolução, o original vem primeiro.
        val ordenadas = opcoes.sortedWith(
            compareByDescending<Opcao> { it.altura }.thenByDescending { it.original }.thenByDescending { it.taxa }
        )
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle("Qualidade do download")
            .setItems(ordenadas.mapIndexed { i, o -> (if (i == 0) "★ " else "") + o.rotulo }.toTypedArray()) { _, i ->
                ordenadas[i].aplicar(pedido)
                iniciarDownload(pedido)
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    /** Janela com indicador de progresso, no lugar dos avisos "Verificando…". */
    private fun janelaCarregando(titulo: String, sub: String): androidx.appcompat.app.AlertDialog {
        val corpo = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(Ui.dp(context, 24f), Ui.dp(context, 8f), Ui.dp(context, 24f), Ui.dp(context, 8f))
        }
        corpo.addView(Ui.texto(this, sub, 14f, R.color.mp_texto2))
        corpo.addView(com.google.android.material.progressindicator.LinearProgressIndicator(this).apply {
            isIndeterminate = true
            trackCornerRadius = Ui.dp(context, 4f)
        }, android.widget.LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(this@MainActivity, 18f) })
        return com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle(titulo)
            .setView(corpo)
            .setCancelable(true)
            .show()
    }

    private fun escolher(pedido: JSONObject, v: HlsCliente.Variante) {
        pedido.put("variante", v.url)
        pedido.put("audio", v.audio ?: "")
        pedido.put("qualidade", v.rotulo())
    }

    /** Pergunta o nome (já preenchido com o título da aula) e inicia o download. */
    private fun iniciarDownload(pedido: JSONObject, info: String? = null, outras: (() -> Unit)? = null) {
        val campo = android.widget.EditText(this).apply {
            setText(pedido.optString("titulo", "videoaula"))
            setSelectAllOnFocus(true)
            isSingleLine = true
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
        }
        val margem = (20 * resources.displayMetrics.density).toInt()
        val caixa = FrameLayout(this).apply {
            setPadding(margem, margem / 2, margem, 0)
            addView(campo)
        }
        val construtor = com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle("Nome do download")
            .setView(caixa)
            .setPositiveButton("Baixar") { _, _ ->
                val nome = BaixarService.nomeSeguro(campo.text.toString())
                pedido.put("titulo", nome)
                BaixarService.iniciar(this, pedido)
                Ui.aviso(this, "Download iniciado", "Ver") { abrirDownloads() }
            }
            .setNegativeButton("Cancelar", null)
        if (outras != null) construtor.setNeutralButton("Outra qualidade") { _, _ -> outras() }
        val dialogo = construtor.create()
        campo.setOnEditorActionListener { _, _, _ ->
            dialogo.getButton(AlertDialog.BUTTON_POSITIVE)?.performClick(); true
        }
        dialogo.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dialogo.show()
        campo.requestFocus()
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

    /** Página que falhou por falta de internet (reaberta sozinha quando a rede voltar). */
    @Volatile private var urlSemRede: String? = null
    private var vigiaRede: android.net.ConnectivityManager.NetworkCallback? = null

    private fun vigiarRede() {
        val cm = getSystemService(android.net.ConnectivityManager::class.java) ?: return
        val cb = object : android.net.ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: android.net.Network) {
                val u = urlSemRede ?: return
                principal.postDelayed({
                    if (isDestroyed || urlSemRede != u) return@postDelayed
                    urlSemRede = null
                    webView.loadUrl(u)
                }, 1500)   // dá um tempo para a conexão firmar
            }
        }
        if (runCatching { cm.registerDefaultNetworkCallback(cb) }.isSuccess) vigiaRede = cb
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        alvoAltura = getSharedPreferences("player", MODE_PRIVATE).getInt("qualidade", 0)
        Midia.comando = { c, arg ->
            runOnUiThread {
                if (!isDestroyed) webView.evaluateJavascript(
                    "window.__mp && window.__mp.comando(${JSONObject.quote(c)}, $arg)", null)
            }
        }

        webView = findViewById(R.id.webView)
        progress = findViewById(R.id.progress)

        configurarBarras()
        configurarWebView()
        // barra de navegador no topo (endereço, recarregar, menu); a área do status acompanha a cor dela
        val corTopo = Ui.cor(this, R.color.mp_superficie)
        findViewById<FrameLayout>(R.id.root).setBackgroundColor(corTopo)
        // ícones da barra de status legíveis no tema claro e no escuro
        // nos temas de vidro a cor do topo é um véu translúcido (branco a 10%): conta a cor que
        // aparece de fato, sobre o fundo do tema — antes dava "claro" e os ícones ficavam escuros sobre escuro
        val corVista = androidx.core.graphics.ColorUtils.compositeColors(corTopo, App.brilho.solido or 0xFF000000.toInt())
        val claro = androidx.core.graphics.ColorUtils.calculateLuminance(corVista) > 0.5
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = claro; isAppearanceLightNavigationBars = claro
        }
        barraSite = BarraSite(this, webView, findViewById(R.id.topoSite), findViewById(R.id.areaWeb), { menuSite() }) { aberto ->
            // painel de favoritos/atalhos aberto: a barra de baixo e o "Baixar" saem da frente
            painelSiteAberto = aberto; atualizarBarra()
        }
        configurarToqueLongo()
        configurarVoltar()
        vigiarRede()
        barra = BarraNavegacao(this, findViewById(R.id.root), R.id.nav_aulas, considerarBarrasDoSistema = false, fixa = false)
        webView.setOnScrollChangeListener { _, _, y, _, oy ->
            if (!playerAberto && customView == null) { barra.rolou(y - oy); barraSite.rolou(y - oy, y) }
        }
        configurarPuxar()
        webView.setOnTouchListener { _, ev ->
            if (ev.actionMasked == android.view.MotionEvent.ACTION_DOWN) dedoEm = ev.downTime
            if (ev.actionMasked == android.view.MotionEvent.ACTION_UP) ultimoToqueWeb = System.currentTimeMillis()
            false
        }
        // "Baixar" aparece junto com o menu (só no site, onde há vídeo para baixar)
        val fab = com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton(this).apply {
            text = "Baixar"; isAllCaps = false
            setIconResource(R.drawable.ms_baixar)
            contentDescription = "Baixar vídeos desta página"
            setOnClickListener { acaoBaixar() }
        }
        (findViewById<FrameLayout>(R.id.root)).addView(fab, FrameLayout.LayoutParams(-2, -2, android.view.Gravity.BOTTOM or android.view.Gravity.END).apply {
            setMargins(0, 0, Ui.dp(this@MainActivity, 16f), Ui.dp(this@MainActivity, 92f))
        })
        barra.extra = fab
        intent?.let { tratarAcao(it) }

        val ui = getSharedPreferences("ui", MODE_PRIVATE)
        if (ui.getBoolean("motorVoltarInicio", false)) {
            // a página anterior derrubava o motor: não a reabre
            ui.edit().remove("motorVoltarInicio").apply()
            webView.loadUrl(URL_INICIAL)
            principal.postDelayed({ aviso("A página anterior travava o site; voltei ao início") }, 800)
        } else if (savedInstanceState != null && webView.restoreState(savedInstanceState) != null) {
            // página e histórico restaurados
        } else if (savedInstanceState != null) {
            webView.loadUrl(ui.getString("ultimaPagina", null) ?: URL_INICIAL)
        } else {
            // Reabre na última página visitada.
            val ultima = getSharedPreferences("ui", MODE_PRIVATE).getString("ultimaPagina", null)
            webView.loadUrl(ultima ?: URL_INICIAL)
        }
    }

    private fun configurarBarras() {
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root)) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            insets
        }
        WindowInsetsControllerCompat(window, window.decorView).apply {
            // fundo preto atrás das barras: ícones claros nos dois temas
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configurarWebView() {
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
            textZoom = MenuSite.zoomTexto(this@MainActivity)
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
                if (Midia.estado != null) {
                    Midia.estado = null
                    PlayerService.atualizar(this@MainActivity)
                }
                if (::barraSite.isInitialized) barraSite.aoComecar(url)
                bloqueados = 0
                if (playerAberto) {
                    playerAberto = false
                    if (::barraSite.isInitialized) barraSite.visivel(true)
                    sairTelaCheia()
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }

            override fun shouldInterceptRequest(
                view: WebView?, request: WebResourceRequest?
            ): WebResourceResponse? {
                if (request == null) return null
                // anúncios: resposta vazia (a página segue sem eles)
                if (!request.isForMainFrame && SiteOpcoes.bloquear(this@MainActivity) && SiteOpcoes.ehAnuncio(request.url.host)) {
                    bloqueados++
                    return SiteOpcoes.vazio()
                }
                runCatching { registrarRequisicao(request) }
                return runCatching { aplicarQualidade(request) }.getOrNull()
            }

            // O Android encerrou o motor da página (falta de memória): recria a tela em vez de fechar o app.
            override fun onRenderProcessGone(view: WebView?, detail: android.webkit.RenderProcessGoneDetail?): Boolean {
                Registro.erro(applicationContext, "Site", "O Android encerrou o motor da página (" +
                    (if (Build.VERSION.SDK_INT >= 26 && detail?.didCrash() == true) "falha interna" else "falta de memória") + "); tela recriada")
                val ui = getSharedPreferences("ui", MODE_PRIVATE)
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
                if (::barraSite.isInitialized) barraSite.aoMudarEndereco(url)
                if (url != null && (url.startsWith("https://") || url.startsWith("http://"))) {
                    getSharedPreferences("ui", MODE_PRIVATE).edit().putString("ultimaPagina", url).apply()
                    guardarAcesso(url)
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                if (::barraSite.isInitialized) barraSite.aoTerminar(url)
                principal.postDelayed({ guardarAcesso(webView.url) }, 4000)
                principal.postDelayed({ MenuSite.registrar(this@MainActivity, webView.url, webView.title) }, 1500)
                if (SiteOpcoes.computador(this@MainActivity)) view?.evaluateJavascript("window.__mpComputador=true", null)
                view?.evaluateJavascript(injectJs, null)
                if ((url ?: "").contains("qconcursos.com", true)) view?.evaluateJavascript(JS_MATERIAIS_QC, null)
                if (::puxar.isInitialized) puxar.isRefreshing = false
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

            override fun onReceivedError(
                view: WebView?, request: WebResourceRequest?, error: WebResourceError?
            ) {
                if (request?.isForMainFrame != true) return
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
                val texto = css(Ui.cor(this@MainActivity, R.color.mp_texto))
                val texto2 = css(Ui.cor(this@MainActivity, R.color.mp_texto2))
                val destaque = css(Ui.cor(this@MainActivity, R.color.mp_destaque))
                val sobre = css(Ui.cor(this@MainActivity, R.color.mp_sobre_destaque))
                val botao = css(App.brilho.superficieSolida)
                val linha = css(Ui.cor(this@MainActivity, R.color.mp_linha))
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
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                if (::barraSite.isInitialized) barraSite.aoProgresso(newProgress)
            }

            // janela nova (window.open / link "_blank"): com toque da pessoa abre aqui mesmo; sozinha é pop-up e fica bloqueada
            override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: android.os.Message?): Boolean {
                val msg = resultMsg ?: return false
                // sem toque nos últimos segundos = pop-up (o site abre sozinho); com toque recente, é a pessoa
                val tocouAgora = System.currentTimeMillis() - ultimoToqueWeb < 5000
                if (!isUserGesture && !tocouAgora && SiteOpcoes.bloquear(this@MainActivity)) {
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
                val temp = WebView(this@MainActivity)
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
                if (::barraSite.isInitialized) barraSite.aoIcone(icon)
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
                catch (e: Exception) { escolhaArquivo = null; Ui.aviso(this@MainActivity, "Não há app para escolher arquivos neste celular"); false }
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

    private fun configurarVoltar() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    ::barraSite.isInitialized && barraSite.voltar() -> {}
                    customView != null -> chromeClient.onHideCustomView()
                    playerAberto -> webView.evaluateJavascript(
                        "window.__mp && window.__mp.fechar()", null
                    )
                    webView.canGoBack() -> webView.goBack()
                    else -> BarraNavegacao.ir(this@MainActivity, R.id.nav_playlists)
                }
            }
        })
    }

    private fun atualizarBarra() {
        if (!::barra.isInitialized) return
        barra.bloqueada = playerAberto || customView != null || painelSiteAberto
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        tratarAcao(intent)
    }

    /** Volta para a página inicial do Estratégia (o link de entrada do app). */
    fun irParaInicio() {
        if (playerAberto) webView.evaluateJavascript("window.__mp && window.__mp.fechar()", null)
        webView.loadUrl(URL_INICIAL)
        Ui.aviso(this, "Página inicial do Estratégia")
    }

    /** Puxar a página para baixo (estando no topo) recarrega. */
    private fun configurarPuxar() {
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

    fun aplicarPuxar() { if (::puxar.isInitialized) puxar.isEnabled = SiteOpcoes.puxar(this) }

    /** Versão para computador: navegador de PC e página no tamanho de tela de PC (com zoom). */
    fun aplicarModoComputador(recarregar: Boolean = true) {
        val pc = SiteOpcoes.computador(this)
        webView.settings.apply {
            userAgentString = if (pc) SiteOpcoes.uaComputador(this@MainActivity) else null
            useWideViewPort = pc
            loadWithOverviewMode = pc
            setSupportZoom(pc)
            builtInZoomControls = pc
            displayZoomControls = false
        }
        if (recarregar) webView.reload()
    }

    /** Modo escuro ligado/desligado na hora, sem recarregar. */
    fun aplicarModoEscuro() {
        val js = if (SiteOpcoes.escuro(this))
            "try{localStorage.removeItem('__mpEscuroNao')}catch(e){};window.__mpEscuro=0;" + SiteOpcoes.JS_ESCURO
        else "window.__mpEscuroTirar&&window.__mpEscuroTirar();window.__mpEscuro=0;"
        webView.evaluateJavascript(js, null)
    }

    fun barraSiteAtual() = barraSite

    /** "Localizar na página" (menu do site). */
    fun localizarNaPagina() {
        if (playerAberto) return
        barraSite.localizar()
    }

    /** Segurar um link: abrir, copiar, enviar, abrir no navegador ou salvar nos favoritos. */
    private fun configurarToqueLongo() {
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

    private fun menuLink(url: String) {
        if (playerAberto || !(url.startsWith("http://") || url.startsWith("https://"))) return
        val folha = com.google.android.material.bottomsheet.BottomSheetDialog(this)
        val corpo = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, Ui.dp(this@MainActivity, 4f), 0, Ui.dp(this@MainActivity, 16f)) }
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
            l.addView(android.widget.ImageView(this).apply {
                setImageResource(icone); imageTintList = android.content.res.ColorStateList.valueOf(Ui.cor(this@MainActivity, R.color.mp_icone))
            }, LinearLayout.LayoutParams(d(22), d(22)))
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
    fun menuSite() {
        MenuSite(this, webView).mostrar()
    }

    /** Ações pedidas por outras telas (ex.: aba Baixar, Ajustes > Investigar). */
    private fun tratarAcao(i: Intent) {
        val acao = i.getStringExtra("acao") ?: return
        i.removeExtra("acao")
        principal.postDelayed({
            when (acao) {
                "baixar" -> acaoBaixar()
                "inicio" -> irParaInicio()
                "abrir" -> i.getStringExtra("url")?.let { u -> if (playerAberto) webView.evaluateJavascript("window.__mp && window.__mp.fechar()", null); webView.loadUrl(u) }
                "investigar" -> if (VkInvestigacao.eh(webView.url ?: "")) investigarVk() else iniciarInvestigacao()
                "investigar_curso" -> investigarCurso()
                "investigar_concluir" -> iniciarInvestigacaoConcluir()
            }
        }, 300)
    }

    // ------------------------------------------------------------ investigação "aula concluída"

    private var avisoConcluir: com.google.android.material.snackbar.Snackbar? = null

    /**
     * Grava o que o site envia quando você marca/desmarca uma aula como assistida
     * (e o que ele responde sobre o progresso), para o app aprender a fazer o mesmo.
     */
    private fun iniciarInvestigacaoConcluir() {
        webView.evaluateJavascript("(window.__mpEscritas||[]).length=0;" +
            "try{sessionStorage.removeItem('mpEsc');sessionStorage.setItem('mpInvIni',String(Date.now()))}catch(e){}", null)
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle("Investigar \"aula concluída\"")
            .setMessage("1. Abra no site a página de uma aula.\n\n" +
                "2. Marque UMA aula como concluída — no Carreiras Jurídicas é a caixinha \"Concluído\" ao lado do item no menu de aulas. Espere 2 segundos.\n\n" +
                "3. Desmarque a mesma aula.\n\n" +
                "4. Toque em \"Gerar relatório\" na barra de baixo e me mande o relatório.\n\n" +
                "Se a página recarregar no meio, tudo bem: o registro continua.")
            .setPositiveButton("Começar", null)
            .show()
        avisoConcluir?.dismiss()
        avisoConcluir = com.google.android.material.snackbar.Snackbar.make(webView,
            "Investigando: marque e desmarque uma aula", com.google.android.material.snackbar.Snackbar.LENGTH_INDEFINITE)
            .setAction("Gerar relatório") { concluirInvestigacaoConcluir() }
            .apply {
                setBackgroundTint(App.brilho.superficieSolida)
                setTextColor(Ui.cor(this@MainActivity, R.color.mp_texto))
                setActionTextColor(Ui.corAcaoAviso(this@MainActivity))
                show()
            }
    }

    private fun concluirInvestigacaoConcluir() {
        avisoConcluir = null
        val js = "JSON.stringify({escritas:window.__mpEscritas||[],progresso:window.__mpProgresso||[],url:location.href,titulo:document.title,ini:+(function(){try{return sessionStorage.getItem('mpInvIni')}catch(e){return 0}})()||0," +
            "botoes:Array.prototype.slice.call(document.querySelectorAll('button,[role=checkbox],input[type=checkbox],[class*=check],[class*=watch],[class*=assist],[class*=conclu],[class*=complet]'))" +
            ".filter(function(e){var t=(e.innerText||e.getAttribute('aria-label')||e.getAttribute('title')||e.className||'')+'';return /assist|conclu|complet|watch|visto|marcar/i.test(t);})" +
            ".slice(0,15).map(function(e){return e.tagName.toLowerCase()+' | '+((e.innerText||'').trim().slice(0,60))+' | aria='+(e.getAttribute('aria-label')||'')+' | class='+String(e.className||'').slice(0,120);})})"
        webView.evaluateJavascript(js) { bruto ->
            val texto = runCatching { JSONTokener(bruto).nextValue() as? String }.getOrNull() ?: "{}"
            val o = runCatching { JSONObject(texto) }.getOrElse { JSONObject() }
            val sb = StringBuilder()
            sb.append("INVESTIGAÇÃO — AULA CONCLUÍDA\n")
            sb.append("Meu Player ").append(versaoApp(this)).append(" · ").append(java.util.Date()).append('\n')
            sb.append("Página: ").append(o.optString("url")).append('\n')
            sb.append("Título: ").append(o.optString("titulo")).append("\n\n")
            val ini = o.optLong("ini")
            val esc = o.optJSONArray("escritas") ?: org.json.JSONArray()
            val prog = o.optJSONArray("progresso") ?: org.json.JSONArray()
            fun seg(t: Long) = if (ini > 0 && t > 0) "+%.1fs".format((t - ini) / 1000.0) else ""
            sb.append("== PEDIDOS QUE GRAVAM ALGO (").append(esc.length()).append(") ==\n")
            if (esc.length() == 0) sb.append("Nenhum. Confira se marcou/desmarcou a aula depois de tocar em Começar.\n")
            for (i in 0 until esc.length()) {
                val e = esc.optJSONObject(i) ?: continue
                sb.append("\n#").append(i + 1).append(' ').append(seg(e.optLong("quando"))).append('\n')
                sb.append(e.optString("metodo")).append(' ').append(e.optString("url")).append('\n')
                sb.append("status: ").append(e.optInt("status")).append('\n')
                val cab = e.optJSONArray("cabecalhos")
                if (cab != null && cab.length() > 0) sb.append("cabeçalhos (só os nomes): ").append((0 until cab.length()).joinToString(", ") { cab.optString(it) }).append('\n')
                sb.append("enviado: ").append(e.optString("corpo").ifBlank { "(vazio)" }).append('\n')
                sb.append("resposta: ").append(e.optString("resposta").ifBlank { "(vazia)" }).append('\n')
            }
            sb.append("\n== RESPOSTAS SOBRE PROGRESSO (").append(prog.length()).append(") ==\n")
            for (i in 0 until minOf(prog.length(), 25)) {
                val e = prog.optJSONObject(i) ?: continue
                sb.append("\n").append(seg(e.optLong("quando"))).append(" GET ").append(e.optString("url")).append('\n')
                sb.append(e.optString("texto").take(1500)).append('\n')
            }
            val bt = o.optJSONArray("botoes")
            sb.append("\n== BOTÕES/CAIXAS DE \"ASSISTIDO\" NA PÁGINA ==\n")
            if (bt == null || bt.length() == 0) sb.append("Nenhum encontrado.\n")
            else for (i in 0 until bt.length()) sb.append("- ").append(bt.optString(i)).append('\n')
            // tokens de acesso NÃO entram no relatório (só os nomes dos cabeçalhos)
            Investigacao.relatorio = sb.toString()
            startActivity(Intent(this, InvestigacaoActivity::class.java))
        }
    }

    /** Relatório do índice do curso (para montar as playlists). */
    private fun investigarCurso() {
        if ((webView.url ?: "").contains("qconcursos", true)) { investigarQconcursos(); return }
        if (VkInvestigacao.eh(webView.url ?: "")) { investigarVk(); return }
        if (FocusInvestigacao.eh(webView.url ?: "")) { investigarFocus(); return }
        if (OkInvestigacao.eh(webView.url ?: "")) { investigarOk(); return }
        val carregando = janelaCarregando("Investigando o curso…", "Lendo o índice e os dados que o site carregou")
        webView.evaluateJavascript("JSON.stringify({api:(window.__mpApi||[]).map(function(a){return [a.url,a.texto];})," +
            "todas:(window.__mpTodas||[]).map(function(a){return [a.url,a.tamanho,a.texto];}),cab:Object.keys(window.__mpCab||{})})") { bruto ->
            val o = runCatching { JSONObject(JSONTokener(bruto).nextValue() as String) }.getOrNull()
            val api = runCatching {
                val a = o!!.getJSONArray("api")
                (0 until a.length()).map { a.getJSONArray(it).let { p -> p.getString(0) to p.getString(1) } }
            }.getOrElse { emptyList() }
            val todas = runCatching {
                val a = o!!.getJSONArray("todas")
                (0 until a.length()).map { a.getJSONArray(it).let { p -> Triple(p.getString(0), p.getInt(1), p.getString(2)) } }
            }.getOrElse { emptyList() }
            val cab = runCatching { o!!.getJSONArray("cab").let { a -> (0 until a.length()).map { a.getString(it) } } }.getOrElse { emptyList() }
            val caminhos = synchronized(recentes) { recentes.toList() }
            val pagina = webView.url ?: ""
            Thread {
                runCatching { Investigacao.executarCurso(api, caminhos, pagina, todas, cab) }
                    .onFailure { e -> Investigacao.relatorio = "Falha na investigação do curso: ${e.message}" }
                runOnUiThread {
                    carregando.dismiss()
                    startActivity(Intent(this, InvestigacaoActivity::class.java))
                }
            }.start()
        }
    }

    /** OK.ru: pedidos da página e do app, dados do player e links de vídeos/listas (sem códigos de acesso). */
    private fun investigarOk() {
        val carregando = janelaCarregando("Investigando o OK.ru…", "Lendo a página, os álbuns, o player e os pedidos")
        val pagina = webView.url ?: ""
        webView.evaluateJavascript(OkInvestigacao.JS_SONDA, null)
        val inicio = System.currentTimeMillis()
        fun concluir(sonda: String?) = webView.evaluateJavascript(OkInvestigacao.JS) { bruto ->
            Thread {
                val nativos = synchronized(pedidosOk) { pedidosOk.toList() }
                Investigacao.relatorio = runCatching { OkInvestigacao.executar(pagina, bruto, nativos, sonda) }
                    .getOrElse { e -> "INVESTIGAÇÃO — OK.RU\nFalhou: ${e.javaClass.simpleName}: ${e.message}" }
                runOnUiThread {
                    carregando.dismiss()
                    startActivity(Intent(this, InvestigacaoActivity::class.java))
                }
            }.start()
        }
        fun esperar() {
            webView.evaluateJavascript(OkInvestigacao.JS_SONDA_LER) { s ->
                val pronto = runCatching { JSONObject(JSONTokener(s).nextValue() as String).optBoolean("pronto") }.getOrDefault(false)
                if (!pronto && System.currentTimeMillis() - inicio < 25_000) webView.postDelayed({ esperar() }, 700) else concluir(s)
            }
        }
        webView.postDelayed({ esperar() }, 900)
    }

    /** Focus Concursos: pede o JSON do curso pela página e procura a aula aberta e o vídeo. */
    private fun investigarFocus() {
        val carregando = janelaCarregando("Investigando o Focus Concursos…", "Lendo o curso, a aula e o player")
        webView.evaluateJavascript(FocusInvestigacao.JS_INICIAR, null)
        val pagina = webView.url ?: ""
        val inicio = System.currentTimeMillis()
        fun ler() {
            webView.evaluateJavascript(FocusInvestigacao.JS_LER) { bruto ->
                val pronto = runCatching { JSONObject(JSONTokener(bruto).nextValue() as String).optBoolean("pronto") }.getOrDefault(false)
                if (!pronto && System.currentTimeMillis() - inicio < 25_000) { webView.postDelayed({ ler() }, 600); return@evaluateJavascript }
                Thread {
                    val panda = synchronized(pedidosPanda) { pedidosPanda.toList() }
                    Investigacao.relatorio = runCatching { FocusInvestigacao.executar(pagina, bruto, panda) }
                        .getOrElse { e -> "INVESTIGAÇÃO — FOCUS CONCURSOS\nFalhou: ${e.javaClass.simpleName}: ${e.message}" }
                    runOnUiThread {
                        carregando.dismiss()
                        startActivity(Intent(this, InvestigacaoActivity::class.java))
                    }
                }.start()
            }
        }
        webView.postDelayed({ ler() }, 800)
    }

    /** VK Vídeo: lê as chamadas da API que a página fez (sem o código de acesso). */
    private fun investigarVk() {
        val carregando = janelaCarregando("Investigando o VK Vídeo…", "Lendo as listas e os vídeos que a página carregou")
        webView.evaluateJavascript(VkInvestigacao.JS) { bruto ->
            val (chamadas, midia, dom) = VkInvestigacao.ler(bruto)
            val pagina = webView.url ?: ""
            Thread {
                Investigacao.relatorio = runCatching { VkInvestigacao.executar(this, pagina, chamadas, midia, dom) }
                    .getOrElse { e -> "INVESTIGAÇÃO — VK VÍDEO\nFalhou: ${e.javaClass.simpleName}: ${e.message}" }
                runOnUiThread {
                    carregando.dismiss()
                    startActivity(Intent(this, InvestigacaoActivity::class.java))
                }
            }.start()
        }
    }

    /** Qconcursos: lê os dados da página (formato turbo-stream) e o vídeo que estiver tocando. */
    private fun investigarQconcursos() {
        val carregando = janelaCarregando("Investigando o Qconcursos…", "Lendo os dados do curso e do vídeo")
        val js = "JSON.stringify({qc:(window.__mpQc||[]).map(function(a){return [a.url,a.texto];})," +
            "midia:(window.__mpMidia||[]).concat((window.__mpAchados||[]).map(function(a){return a.url;}))," +
            "dom:Array.prototype.slice.call(document.querySelectorAll('video,source,iframe,[data-plyr-provider],[data-plyr-embed-id],.plyr')).slice(0,25).map(function(e){" +
            "return e.tagName.toLowerCase()+' src='+(e.currentSrc||e.src||'')+' provider='+(e.getAttribute('data-plyr-provider')||'')+' embed='+(e.getAttribute('data-plyr-embed-id')||'')+' class='+String(e.className||'').slice(0,80);})})"
        webView.evaluateJavascript(js) { bruto ->
            val o = runCatching { JSONObject(JSONTokener(bruto).nextValue() as String) }.getOrElse { JSONObject() }
            val qc = runCatching { o.getJSONArray("qc").let { a -> (0 until a.length()).map { a.getJSONArray(it).let { p -> p.getString(0) to p.getString(1) } } } }.getOrElse { emptyList() }
            val midia = runCatching { o.getJSONArray("midia").let { a -> (0 until a.length()).map { a.getString(it) } } }.getOrElse { emptyList() }
            val dom = runCatching { o.getJSONArray("dom").let { a -> (0 until a.length()).map { a.getString(it) } } }.getOrElse { emptyList() }
            val pagina = webView.url ?: ""
            Thread {
                Investigacao.relatorio = runCatching { QcInvestigacao.executar(this, pagina, qc, midia, dom) }
                    .getOrElse { e -> "INVESTIGAÇÃO DO CURSO — QCONCURSOS\nFalhou: ${e.javaClass.simpleName}: ${e.message}" }
                runOnUiThread {
                    carregando.dismiss()
                    startActivity(Intent(this, InvestigacaoActivity::class.java))
                }
            }.start()
        }
    }

    /** Aba "Baixar": painel com as formas de baixar os vídeos desta página. */
    fun acaoBaixar() {
        val folha = com.google.android.material.bottomsheet.BottomSheetDialog(this)
        val corpo = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(Ui.dp(context, 8f), Ui.dp(context, 4f), Ui.dp(context, 8f), Ui.dp(context, 24f))
        }
        corpo.addView(Ui.texto(this, "Baixar", 20f, R.color.mp_texto, true).apply {
            setPadding(Ui.dp(context, 16f), Ui.dp(context, 4f), 0, Ui.dp(context, 2f))
        })
        corpo.addView(Ui.texto(this, "Os vídeos são baixados no arquivo original, sem perda de qualidade.", 13f, R.color.mp_texto2).apply {
            setPadding(Ui.dp(context, 16f), 0, Ui.dp(context, 16f), Ui.dp(context, 12f))
        })
        fun opcao(icone: Int, titulo: String, sub: String, acao: () -> Unit) {
            val linha = android.widget.LinearLayout(this).apply {
                orientation = android.widget.LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(Ui.dp(context, 16f), Ui.dp(context, 12f), Ui.dp(context, 16f), Ui.dp(context, 12f))
                background = TypedValue().let { tv -> theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true); getDrawable(tv.resourceId) }
                setOnClickListener { folha.dismiss(); acao() }
            }
            val ic = android.widget.ImageView(this).apply {
                setImageResource(icone)
                imageTintList = android.content.res.ColorStateList.valueOf(Ui.cor(context, R.color.mp_destaque))
                background = Ui.fundo(Ui.cor(context, R.color.mp_destaque_suave), Ui.dp(context, 14f).toFloat())
                setPadding(Ui.dp(context, 10f), Ui.dp(context, 10f), Ui.dp(context, 10f), Ui.dp(context, 10f))
            }
            linha.addView(ic, android.widget.LinearLayout.LayoutParams(Ui.dp(this, 44f), Ui.dp(this, 44f)))
            val textos = android.widget.LinearLayout(this).apply { orientation = android.widget.LinearLayout.VERTICAL }
            textos.addView(Ui.texto(this, titulo, 16f, R.color.mp_texto, true))
            textos.addView(Ui.texto(this, sub, 13f, R.color.mp_texto2))
            linha.addView(textos, android.widget.LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = Ui.dp(this@MainActivity, 14f) })
            corpo.addView(linha)
        }
        opcao(R.drawable.ms_biblioteca, "Capítulo inteiro", "Carrega todas as seções do capítulo e junta os vídeos") { baixarCapitulo() }
        opcao(R.drawable.ms_baixar, "Vídeos já carregados", "Só o que está aberto nesta página agora") { escolherParaJuntar() }
        opcao(R.drawable.ms_video, "Vídeo que está tocando", "Abra o vídeo e toque no botão de download do player") {
            aviso("Dê play no vídeo e toque no ícone de download no topo do player")
        }
        folha.setContentView(corpo)
        folha.show()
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
        runCatching { guardarAcesso(webView.url) }
        // Com uma aula aberta, a WebView segue ativa (áudio com a tela desligada).
        if (Midia.estado == null) webView.onPause()
        CookieManager.getInstance().flush()
    }

    override fun onResume() {
        super.onResume()
        webView.onResume()
        if (::barra.isInitialized && !playerAberto) barra.aoVoltar()
    }

    override fun onDestroy() {
        principal.removeCallbacksAndMessages(null)
        vigiaRede?.let { cb -> runCatching { getSystemService(android.net.ConnectivityManager::class.java)?.unregisterNetworkCallback(cb) } }
        vigiaRede = null
        Midia.comando = null
        Midia.estado = null
        PlayerService.atualizar(this)
        webView.apply {
            stopLoading()
            (parent as? ViewGroup)?.removeView(this)
            destroy()
        }
        super.onDestroy()
    }
}


/**
 * Qconcursos, materiais de apoio: lê da página os vídeos (id do Proteus + título) e manda ao app.
 * Lista (filtro por professor etc.): todos os cartões, inclusive os que aparecem ao rolar.
 * Página de um vídeo: só o vídeo principal, guardado na playlist do professor dele.
 */
private const val JS_MATERIAIS_QC = """
(function(){
  if (window.__mpMaQc) return; window.__mpMaQc = 1;
  var RX = /proteus\.grupoq\.io\/videos\/([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})\//i;
  function txt(e){ return ((e && (e.innerText || e.textContent)) || '').replace(/\s+/g,' ').trim(); }
  function idDe(el){
    var s = [el.currentSrc, el.src, el.getAttribute('data-src'), el.getAttribute('srcset'), el.getAttribute('style'), el.getAttribute('poster')].join(' ');
    var m = RX.exec(s); return m ? m[1].toLowerCase() : null;
  }
  var ultimo = '';
  function coletar(){
    var p = location.pathname;
    if (p.indexOf('/materiais-de-apoio') < 0) return;
    var unico = /\/materiais-de-apoio\/[^\/?#]+/.test(p);
    var autor = null, autorNome = '';
    var q = new URLSearchParams(location.search);
    q.forEach(function(v, k){ if (/by_author/.test(k) && !autor) autor = v; });
    var vids = [];
    if (unico) {
      var v = document.querySelector('video');
      var id = v && idDe(v);
      if (!id) return;
      var a = document.querySelector('a[href*="by_author"]');
      if (a) { var m = /by_author(?:%5B%5D|\[\])?=(\d+)/.exec(a.getAttribute('href')); if (m) { autor = m[1]; autorNome = txt(a); } }
      var t = txt(document.querySelector('h1')) || document.title.split('|')[0].trim();
      vids.push({id: id, t: t});
    } else {
      var vistos = {};
      document.querySelectorAll('img, source, [data-src], [style*="proteus"]').forEach(function(el){
        var id = idDe(el); if (!id || vistos[id]) return;
        var card = el.closest('a[href*="materiais-de-apoio/"]'), p2 = el;
        for (var i = 0; !card && i < 7 && p2; i++) { p2 = p2.parentElement; if (p2 && p2.querySelector('a[href*="materiais-de-apoio/"]')) card = p2; }
        var t = '';
        if (card) {
          var h = card.querySelector('h1,h2,h3,h4,h5,[class*="title" i]');
          t = txt(h) || (card.getAttribute && card.getAttribute('title')) || '';
          if (!t) { var l = card.matches && card.matches('a') ? card : card.querySelector('a[href*="materiais-de-apoio/"]'); t = (l && (l.getAttribute('title') || txt(l))) || ''; }
        }
        if (!t) t = el.getAttribute('alt') || '';
        vistos[id] = 1; vids.push({id: id, t: t.split('\n')[0].slice(0, 200)});
      });
      if (autor) { var f = document.querySelector('h1'); autorNome = ''; }
    }
    if (!vids.length) return;
    var nome = txt(document.querySelector('h1')) || document.title.split('|')[0].trim();
    var dados = JSON.stringify({videos: vids, autorId: autor || '', autorNome: autorNome, lista: !unico, busca: location.search, nome: nome});
    if (dados === ultimo) return; ultimo = dados;
    try { MeuPlayerApp.materiaisQc(dados); } catch (e) {}
  }
  var t = null;
  function depois(){ clearTimeout(t); t = setTimeout(coletar, 1500); }
  depois();
  try { new MutationObserver(depois).observe(document.documentElement, {childList: true, subtree: true}); } catch (e) {}
  var href = location.href;
  setInterval(function(){ if (location.href !== href) { href = location.href; ultimo = ''; depois(); } }, 1500);
})();
"""
