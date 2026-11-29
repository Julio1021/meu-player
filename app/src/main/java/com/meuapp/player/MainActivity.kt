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
                        webView.evaluateJavascript(
                            "window.__mp && window.__mp.qualidades($lista, $alvoAltura)", null)
                    }
                }.start()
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

    /** Altura (ex.: 720) da qualidade fixada pelo usuário; 0 = automática. */
    @Volatile private var alvoAltura = 0

    /** Origem da página atual (lida fora da thread principal, então guardada aqui). */
    @Volatile private var origemPagina = "https://cj.estrategia.com"

    // ------------------------------------------------------------ investigação
    @Volatile private var investigando = false
    private val requisicoesInv = ArrayList<String>()
    private val principal = Handler(Looper.getMainLooper())
    private var conclusaoAgendada = false
    private val concluirInvestigacao = Runnable { concluirInvestigacao() }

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
        if (investigando) {
            synchronized(requisicoesInv) { if (requisicoesInv.size < 6000) requisicoesInv += u }
            if (!conclusaoAgendada && (caminho.endsWith(".m3u8") || u.contains(".m3u8", true) || caminho.endsWith(".mp4"))) {
                conclusaoAgendada = true
                // deixa a aula tocar um pouco para registrar tudo
                principal.postDelayed(concluirInvestigacao, 15_000)
            }
        }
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
            put("ua", webView.settings.userAgentString)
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
        AlertDialog.Builder(this)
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

    private fun menuBotao() {
        AlertDialog.Builder(this)
            .setItems(arrayOf(
                "Meus downloads",
                "Baixar o capítulo inteiro",
                "Juntar os vídeos carregados nesta página",
                "Investigar o vídeo desta página"
            )) { _, i ->
                when (i) {
                    0 -> abrirDownloads()
                    1 -> baixarCapitulo()
                    2 -> escolherParaJuntar()
                    else -> iniciarInvestigacao()
                }
            }
            .show()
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
  function fim(m){ st.achado = soma(); st.alvo = st.alvo || alvo(); st.msg = m; if (st.fimA < 0) st.fimA = (window.__mpTextos||[]).length; st.fim = true; }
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
        val janela = AlertDialog.Builder(this)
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
            val titulo = webView.title?.substringBefore(" | ")?.trim().orEmpty()
            mostrarCapitulo(Capitulo.Resultado(titulo, grupos, ""), alvo, montarPedido("", ""))
        }
    }

    private fun mostrarCapitulo(r: Capitulo.Resultado, siteCap: Int, pedidoBase: JSONObject) {
        val d = resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        var modoDiferente = "ampliar"
        val caixas = mutableListOf<Pair<android.widget.CheckBox, VideoPagina>>()
        val resumo = TextView(this).apply { textSize = 14f; setPadding(dp(20), dp(8), dp(20), dp(8)) }
        val lista = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(dp(12), 0, dp(12), dp(8))
        }
        fun atualizar() {
            val sel = caixas.filter { it.first.isChecked }.map { it.second }
            val dur = sel.sumOf { it.duracao }
            val tam = HlsCliente.tamanhoTexto(sel.sumOf { it.tamanho })
            val conf = if (siteCap > 0) {
                val dif = siteCap - r.duracao
                "\nSite: ${Juntar.tempo(siteCap)} · encontrados: ${Juntar.tempo(r.duracao)} " +
                    if (kotlin.math.abs(dif) <= maxOf(120, siteCap / 30)) "✅ completo" else if (dif > 0) "⚠️ faltam ~${Juntar.tempo(dif)}" else "✅"
            } else ""
            resumo.text = "Selecionados: ${sel.size} vídeos · ${Juntar.tempo(dur)}" + (if (tam.isNotEmpty()) " · $tam" else "") + conf
        }
        r.grupos.forEach { g ->
            lista.addView(TextView(this).apply {
                text = g.titulo
                textSize = 15f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setPadding(dp(4), dp(12), dp(4), dp(2))
            })
            g.videos.forEach { v ->
                val cb = android.widget.CheckBox(this).apply {
                    text = "${v.nome}  ·  ${Juntar.tempo(v.duracao)}"
                    isChecked = true
                    setOnCheckedChangeListener { _, _ -> atualizar() }
                }
                caixas += cb to v
                lista.addView(cb)
            }
        }
        val todos = android.widget.CheckBox(this).apply {
            text = "Marcar todos"
            isChecked = true
            setPadding(dp(4), 0, 0, 0)
            setOnCheckedChangeListener { _, m -> caixas.forEach { it.first.isChecked = m }; atualizar() }
        }
        val corpo = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            addView(resumo)
            addView(todos, android.widget.LinearLayout.LayoutParams(-1, -2).apply { leftMargin = dp(12) })
            addView(android.widget.ScrollView(this@MainActivity).apply { addView(lista) },
                android.widget.LinearLayout.LayoutParams(-1, (resources.displayMetrics.heightPixels * 0.45).toInt()))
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

        // Escolha para vídeos de resolução diferente (aparece só se houver algum).
        val opcoesModo = android.widget.RadioGroup(this).apply {
            orientation = android.widget.RadioGroup.VERTICAL
            setPadding(dp(16), 0, dp(16), dp(4))
            visibility = View.GONE
            listOf(
                "ampliar" to "Ampliar para a resolução dos demais (converte só esse vídeo)",
                "colar" to "Colar como está, sem converter (muda de resolução no meio)",
                "separar" to "Salvar esse vídeo num arquivo à parte"
            ).forEachIndexed { i, (k, rot) ->
                addView(android.widget.RadioButton(this@MainActivity).apply {
                    id = View.generateViewId(); text = rot; textSize = 13f; tag = k; isChecked = i == 0
                })
            }
            setOnCheckedChangeListener { g, idSel -> modoDiferente = g.findViewById<View>(idSel)?.tag as? String ?: "ampliar" }
        }
        // Confere a resolução de cada vídeo antes de baixar.
        val aviso = TextView(this).apply {
            textSize = 13f; setPadding(dp(20), 0, dp(20), dp(4))
            text = "Conferindo a resolução dos vídeos…"
        }
        corpo.addView(aviso, 1)
        corpo.addView(opcoesModo, 2)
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
                if (isFinishing || isDestroyed) return@runOnUiThread
                var diferentes = 0
                caixas.forEach { (cb, v) ->
                    val rv = res[v] ?: return@forEach
                    if (principal != null && rv != principal) {
                        diferentes++
                        cb.text = "${cb.text}\n⚠️ ${rv.first}×${rv.second} no site (os demais: ${principal.first}×${principal.second})"
                        cb.setTextColor(android.graphics.Color.parseColor("#FFB74D"))
                    }
                }
                if (diferentes > 0) opcoesModo.visibility = View.VISIBLE
                aviso.text = when {
                    principal == null -> "Não deu para conferir a resolução agora (será conferida ao juntar)."
                    diferentes == 0 -> "✅ Todos em ${principal.first}×${principal.second} — tudo num arquivo só, sem perda."
                    else -> "⚠️ $diferentes vídeo(s) em outra resolução no site. Os demais " +
                        "(${principal.first}×${principal.second}) não são mexidos. O que fazer com o diferente:"
                }
            }
        }.start()

        AlertDialog.Builder(this)
            .setTitle(r.titulo.ifBlank { "Capítulo" })
            .setView(corpo)
            .setPositiveButton("Um arquivo só") { _, _ ->
                val sel = caixas.filter { it.first.isChecked }.map { it.second }
                if (sel.isEmpty()) { aviso("Marque pelo menos um vídeo"); return@setPositiveButton }
                pedirNotificacoes()
                iniciarDownload(pedidoDe(sel, r.titulo.ifBlank { r.grupos.first().titulo } + " (completo)"))
            }
            .setNeutralButton("Um por seção") { _, _ ->
                pedirNotificacoes()
                var n = 0
                r.grupos.forEachIndexed { i, g ->
                    val sel = g.videos.filter { v -> caixas.any { it.second === v && it.first.isChecked } }
                    if (sel.isNotEmpty()) {
                        BaixarService.iniciar(this, pedidoDe(sel, "%02d - %s".format(i + 1, g.titulo)))
                        n++
                    }
                }
                aviso(if (n == 0) "Marque pelo menos um vídeo" else "$n downloads na fila — acompanhe em Meus downloads")
            }
            .setNegativeButton("Cancelar", null)
            .show()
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
                AlertDialog.Builder(this)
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
                AlertDialog.Builder(this)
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
            if (conferencia.isNotBlank()) Toast.makeText(this, conferencia.trim(), Toast.LENGTH_LONG).show()
            val d = AlertDialog.Builder(this)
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
        aviso("Verificando as qualidades disponíveis…")
        webView.evaluateJavascript("JSON.stringify((window.__mpTextos||[]).map(function(t){return t.texto;}))") { bruto ->
            val textos = runCatching {
                val arr = JSONArray(JSONTokener(bruto).nextValue() as String)
                (0 until arr.length()).map { arr.getString(it) }
            }.getOrElse { emptyList() }
            Thread {
                val cliente = HlsCliente(pedido) {}
                val qualidades = runCatching { cliente.analisar() }.getOrNull()
                val mp4s = runCatching { cliente.mp4sAcessiveis(textos, qualidades.orEmpty()) }.getOrElse { emptyList() }
                runOnUiThread { mostrarQualidades(pedido, qualidades, mp4s) }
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
        AlertDialog.Builder(this)
            .setTitle("Qualidade do download")
            .setItems(ordenadas.mapIndexed { i, o -> (if (i == 0) "★ " else "") + o.rotulo }.toTypedArray()) { _, i ->
                ordenadas[i].aplicar(pedido)
                iniciarDownload(pedido)
            }
            .setNegativeButton("Cancelar", null)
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
        val construtor = AlertDialog.Builder(this)
            .setTitle("Nome do download")
            .setView(caixa)
            .setPositiveButton("Baixar") { _, _ ->
                val nome = BaixarService.nomeSeguro(campo.text.toString())
                pedido.put("titulo", nome)
                BaixarService.iniciar(this, pedido)
                aviso("Download iniciado — acompanhe em Meus downloads")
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
        configurarVoltar()
        configurarBotaoDownloads()

        if (savedInstanceState != null) {
            webView.restoreState(savedInstanceState)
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
        // Lê as respostas do site (antes dos scripts dele) procurando links de vídeo/download.
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            runCatching {
                WebViewCompat.addDocumentStartJavaScript(
                    webView, assets.open("espiao.js").bufferedReader().use { it.readText() }, setOf("*")
                )
            }
        }
        webView.setDownloadListener { url, ua, disposicao, mime, _ ->
            aoBaixarDoSite(url, ua, disposicao, mime)
        }

        webView.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                super.onPageStarted(view, url, favicon)
                url?.let { u -> runCatching { URL(u).let { origemPagina = "${it.protocol}://${it.host}" } } }
                if (Midia.estado != null) {
                    Midia.estado = null
                    PlayerService.atualizar(this@MainActivity)
                }
                if (playerAberto) {
                    playerAberto = false
                    sairTelaCheia()
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }

            override fun shouldInterceptRequest(
                view: WebView?, request: WebResourceRequest?
            ): WebResourceResponse? {
                if (request == null) return null
                runCatching { registrarRequisicao(request) }
                return runCatching { aplicarQualidade(request) }.getOrNull()
            }

            // Chamado também na navegação interna do site (sem recarregar a página).
            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                super.doUpdateVisitedHistory(view, url, isReload)
                if (url != null && (url.startsWith("https://") || url.startsWith("http://"))) {
                    getSharedPreferences("ui", MODE_PRIVATE).edit().putString("ultimaPagina", url).apply()
                }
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
        var segurou = false
        val segurar = Runnable { segurou = true; botaoDownloads.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS); menuBotao() }
        botaoDownloads.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    x0 = e.rawX; y0 = e.rawY; tx0 = v.translationX; ty0 = v.translationY; arrastou = false
                    segurou = false
                    principal.postDelayed(segurar, 550)
                    v.alpha = 1f
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - x0
                    val dy = e.rawY - y0
                    if (arrastou || abs(dx) > slop || abs(dy) > slop) {
                        if (!arrastou) principal.removeCallbacks(segurar)
                        arrastou = true
                        val pai = v.parent as View
                        v.translationX = (tx0 + dx).coerceIn(-v.left.toFloat(), (pai.width - v.right).toFloat())
                        v.translationY = (ty0 + dy).coerceIn(-v.top.toFloat(), (pai.height - v.bottom).toFloat())
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    principal.removeCallbacks(segurar)
                    v.alpha = 0.85f
                    if (segurou) {
                        // já abriu o menu
                    } else if (arrastou) {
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
        // Com uma aula aberta, a WebView segue ativa (áudio com a tela desligada).
        if (Midia.estado == null) webView.onPause()
        CookieManager.getInstance().flush()
    }

    override fun onResume() {
        super.onResume()
        webView.onResume()
    }

    override fun onDestroy() {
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
