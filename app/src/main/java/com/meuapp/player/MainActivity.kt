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
    // Partes desta tela em arquivos próprios (extensões desta Activity): SiteNavegador.kt, SiteCaptura.kt,
    // SiteBaixar.kt e SiteCapitulo.kt. O estado (campos), a Ponte do JavaScript e o ciclo da tela ficam aqui.

    // "lateinit" só pode ser conferido aqui dentro: as partes de fora usam estes
    internal val temBarraSite get() = ::barraSite.isInitialized
    internal val temPuxar get() = ::puxar.isInitialized
    internal val temBarra get() = ::barra.isInitialized
    /** Resposta pendente do campo "escolher arquivo" da página. */
    internal var escolhaArquivo: ValueCallback<Array<Uri>>? = null
    internal val seletorArquivo = registerForActivityResult(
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
        internal const val URL_INICIAL = "https://cj.estrategia.com"
    }

    internal lateinit var webView: WebView
    internal lateinit var progress: ProgressBar
    internal lateinit var barraSite: BarraSite
    /** O painel de favoritos/atalhos da barra de endereço está aberto. */
    internal var painelSiteAberto = false
    internal lateinit var chromeClient: WebChromeClient
    internal var customView: View? = null
    internal var customViewCallback: WebChromeClient.CustomViewCallback? = null

    internal val injectJs: String by lazy {
        assets.open("inject.js").bufferedReader().use { it.readText() }
    }

    /** A área tocada da página está no topo (sem rolagem interna para cima)? Informado pelo inject.js. */
    @Volatile internal var paginaNoTopo = true
    internal var ultimoToqueWeb = 0L
    /** Quando a página respondeu "no topo?" e quando o dedo encostou (a resposta tem de ser deste toque). */
    @Volatile internal var noTopoEm = 0L
    @Volatile internal var dedoEm = 0L
    internal lateinit var puxar: androidx.swiperefreshlayout.widget.SwipeRefreshLayout
    /** Anúncios bloqueados nesta página (mostrado no menu). */
    @Volatile var bloqueados = 0
        internal set

    /** true enquanto o player próprio (inject.js) estiver aberto em tela cheia */
    internal var playerAberto = false

    /** Ponte chamada pelo inject.js (window.MeuPlayerApp). */
    /**
     * Menu do ⋮ de um vídeo do Qconcursos (aba Site): mostra se ele já está numa playlist e deixa
     * adicioná-lo a uma playlist de materiais (a última usada primeiro) ou a uma nova, com o nome da página.
     */
    internal fun menuVideoQc(id: String, tituloLido: String, pagina: String, caminho: String) {
        if (isDestroyed || isFinishing) return
        val nomePagina = pagina.ifBlank { "Vídeos do Qconcursos" }.take(70)
        val titulo = tituloLido.ifBlank { "$nomePagina – vídeo" }
        val onde = runCatching { Qc.playlistsComVideo(this, id) }.getOrDefault(emptyList())
        val itens = ArrayList<Pair<String, () -> Unit>>()
        onde.forEach { (slug, nome) ->
            itens += "✓ Já está em: $nome" to { CursoApi.selecionar(this, slug); BarraNavegacao.ir(this, R.id.nav_playlists) }
        }
        itens += (if (onde.isEmpty()) "Adicionar à playlist…" else "Adicionar a outra playlist…") to {
            escolherPlaylistQc(id, titulo, nomePagina, caminho, onde.map { it.first }.toSet())
        }
        Janela(this)
            .setTitle(titulo.take(120))
            .setItems(itens.map { it.first }.toTypedArray()) { _, i -> itens[i].second() }
            .setNegativeButton("Fechar", null)
            .show()
    }

    private fun escolherPlaylistQc(id: String, titulo: String, nomePagina: String, caminho: String, jaEm: Set<String>) {
        // a última playlist usada vem primeiro (a lista de cursos já está nessa ordem)
        val existentes = CursoApi.cursos(this).filter { Qc.ehMaterial(it.first) && it.first !in jaEm }
        val opcoes = existentes.map { it.second.ifBlank { it.first } } + "+ Nova playlist: $nomePagina"
        Janela(this)
            .setTitle("Adicionar a qual playlist?")
            .setItems(opcoes.toTypedArray()) { _, i ->
                val (chave, nome, nomeMostrado) = if (i < existentes.size)
                    Triple(existentes[i].first.removePrefix("qc-ma-"), "", existentes[i].second)
                else ("pagina-" + Integer.toHexString(caminho.hashCode())).let { Triple(it, "$nomePagina — Qconcursos", "$nomePagina — Qconcursos") }
                Thread {
                    runCatching { Qc.guardarMateriais(applicationContext, chave, nome, listOf(id to titulo), "$nomePagina — Qconcursos") }
                        .onSuccess { (slug, n) ->
                            CursoApi.selecionar(applicationContext, slug)
                            CursoApi.salvarCabecalhos(applicationContext, emptyMap(), SiteOpcoes.uaCelular(applicationContext))
                            runOnUiThread { aviso(if (n > 0) "Adicionado a \"${nomeMostrado.take(50)}\"" else "Já estava em \"${nomeMostrado.take(50)}\"") }
                        }
                        .onFailure { e ->
                            Registro.erro(applicationContext, "Qconcursos", "não adicionou o vídeo à playlist", e)
                            runOnUiThread { aviso("Não deu para adicionar: ${e.message}") }
                        }
                }.start()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    inner class Ponte {
        /** A página avisou que os complementos para navegador antigo estão ativos (para a Saúde). */
        @JavascriptInterface
        fun complementosAtivos(site: String?, adicionados: Int) {
            val s = site?.takeIf { it.isNotBlank() }?.take(80) ?: return
            CompatSite.complementosAtivos[s] = adicionados
        }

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

        /** TeraBox: tocou em "Criar playlist" na página de uma pasta. */
        @JavascriptInterface
        fun teraboxPlaylist(url: String) {
            if (TeraboxInvestigacao.eh(origemPagina)) runOnUiThread { criarPlaylistTerabox(url) }
        }

        /** Qconcursos: o botão ⋮ de um vídeo de página de disciplina/assunto foi tocado. */
        @JavascriptInterface
        fun qcVideoMenu(json: String) {
            val o = runCatching { JSONObject(json) }.getOrNull() ?: return
            val id = o.optString("id").lowercase().takeIf { it.length == 36 } ?: return
            runOnUiThread { menuVideoQc(id, o.optString("t").trim(), o.optString("pagina").trim(), o.optString("caminho")) }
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
    internal val m3u8Vistas = ArrayList<String>()
    internal val mpdVistas = ArrayList<String>()

    /** Cabeçalhos que o site usou nas requisições de vídeo, por servidor. */
    internal val cabecalhos = HashMap<String, Map<String, String>>()

    /** Últimas requisições da página (host + caminho), para saber qual vídeo está tocando. */
    internal val recentes = ArrayDeque<String>()
    internal val pedidosPanda = ArrayDeque<String>()
    internal val pedidosOk = ArrayDeque<String>()
    /** Endereços que a página do TeraBox pediu (só na memória, para a investigação). */
    internal val pedidosTb = ArrayDeque<String>()

    /** Endereços que o Estratégia Concursos pediu ao servidor dele (só na memória, para achar a lista de um pacote). */
    internal val pedidosEc = ArrayDeque<String>()

    /** Altura (ex.: 720) da qualidade fixada pelo usuário; 0 = automática. */
    @Volatile internal var alvoAltura = 0

    /** Origem da página atual (lida fora da thread principal, então guardada aqui). */
    @Volatile internal var origemPagina = "https://cj.estrategia.com"

    @Volatile internal var ultimoCab = 0L
    @Volatile internal var ultimaChaveCab = "cab"
    /** Cursos cuja lista de capítulos já foi lida (ou está sendo) por trás. */
    internal val lendoIndice: MutableSet<String> = java.util.Collections.synchronizedSet(HashSet<String>())
    internal val ultimoCabGr = java.util.concurrent.ConcurrentHashMap<String, Long>()


    // ------------------------------------------------------------ investigação
    @Volatile internal var investigando = false
    internal val requisicoesInv = ArrayList<String>()
    internal val principal = Handler(Looper.getMainLooper())
    internal var conclusaoAgendada = false
    internal val concluirInvestigacao = Runnable { concluirInvestigacao() }

    internal lateinit var barra: BarraNavegacao

    internal fun aviso(msg: String) = Ui.aviso(this, msg)

    internal fun cookies(url: String) = CookieManager.getInstance().getCookie(url)

    internal fun abrirDownloads() = BarraNavegacao.ir(this, R.id.nav_downloads)

    internal fun pedirNotificacoes() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
    }

    internal fun lembrar(lista: ArrayList<String>, u: String) = synchronized(lista) {
        lista.remove(u)
        lista.add(u)
        while (lista.size > 30) lista.removeAt(0)
    }



    // ------------------------------------------------------------ qualidade fixa

    internal val naoRepassar = setOf("range", "host", "connection", "accept-encoding", "content-length", "cookie", "if-range", "if-none-match", "if-modified-since")







    // ------------------------------------------------------------ capítulo inteiro

    /** Automação na página: aperta "Carregar Anterior/Próximo" até ter o capítulo todo. */
    internal val jsCarregarCapitulo = """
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




    /** Totais de vídeo que o próprio site mostra (seções e capítulo), em segundos. */
    internal val jsTotais = """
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





    /** Uma opção de download, com o que é preciso para comparar qualidade. */
    internal class Opcao(
        val rotulo: String, val altura: Int, val taxa: Long, val original: Boolean, val aplicar: (JSONObject) -> Unit
    )








    /** Página que falhou por falta de internet (reaberta sozinha quando a rede voltar). */
    @Volatile internal var urlSemRede: String? = null
    internal var vigiaRede: android.net.ConnectivityManager.NetworkCallback? = null

    internal fun vigiarRede() {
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

    internal fun configurarBarras() {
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




    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        tratarAcao(intent)
    }












    // ------------------------------------------------------------ investigação "aula concluída"

    internal var avisoConcluir: com.google.android.material.snackbar.Snackbar? = null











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
internal const val JS_MATERIAIS_QC = """
(function(){
  if (window.__mpMaQc) return; window.__mpMaQc = 1;
  var RX = /proteus\.grupoq\.io\/videos\/([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})\//i;
  function txt(e){ return ((e && (e.innerText || e.textContent)) || '').replace(/\s+/g,' ').trim(); }
  function idDe(el){
    var s = [el.currentSrc, el.src, el.getAttribute('data-src'), el.getAttribute('srcset'), el.getAttribute('style'), el.getAttribute('poster')].join(' ');
    var m = RX.exec(s); return m ? m[1].toLowerCase() : null;
  }
  var ultimo = '';
  // título de um vídeo solto: o cabeçalho do bloco que tem só esse vídeo
  function tituloSolto(el){
    var p = el;
    for (var i = 0; i < 10 && p; i++) {
      p = p.parentElement; if (!p || p === document.body) break;
      if (p.querySelectorAll('video').length > 1) break;
      var h = p.querySelector('h1,h2,h3,h4,h5,h6,[class*="title" i],[class*="titulo" i]');
      if (h && !h.contains(el)) { var t = txt(h); if (t && t.length <= 200) return t; }
    }
    return '';
  }
  // páginas de disciplina/assunto (www.qconcursos.com): um botão ⋮ em cada vídeo para pôr numa playlist
  function botoes(){
    if (location.hostname.indexOf('www.qconcursos.com') < 0) return;
    var pagina = txt(document.querySelector('h1')) || document.title.split('|')[0].trim();
    document.querySelectorAll('video').forEach(function(v){
      var id = idDe(v);
      if (!id) { var s = v.querySelector('source'); id = s && idDe(s); }
      if (!id) return;
      var caixa = v.closest('.plyr') || v.parentElement;
      if (!caixa) return;
      var b = caixa.querySelector(':scope > .mp-qc-menu');
      if (b) { b.setAttribute('data-id', id); return; }
      try { if (getComputedStyle(caixa).position === 'static') caixa.style.position = 'relative'; } catch (e) {}
      b = document.createElement('div');
      b.className = 'mp-qc-menu';
      b.setAttribute('data-id', id);
      b.setAttribute('role', 'button');
      b.setAttribute('aria-label', 'Opções do Meu Player: adicionar à playlist');
      b.textContent = '\u22EE';
      b.style.cssText = 'position:absolute;top:8px;right:8px;z-index:2147483000;width:38px;height:38px;border-radius:19px;' +
        'background:rgba(0,0,0,.55);color:#fff;font:700 24px/38px sans-serif;text-align:center;cursor:pointer;' +
        'box-shadow:0 1px 4px rgba(0,0,0,.4);-webkit-tap-highlight-color:transparent;user-select:none';
      var parar = function(e){ e.stopPropagation(); };
      ['pointerdown','mousedown','touchstart','touchend','mouseup'].forEach(function(n){ b.addEventListener(n, parar, true); });
      b.addEventListener('click', function(e){
        e.preventDefault(); e.stopPropagation();
        var t = tituloSolto(v).split('\n')[0].slice(0, 200);
        try { MeuPlayerApp.qcVideoMenu(JSON.stringify({id: b.getAttribute('data-id'), t: t, pagina: pagina, caminho: location.pathname})); } catch (x) {}
      }, true);
      caixa.appendChild(b);
    });
  }
  function coletar(){
    var p = location.pathname;
    if (p.indexOf('/materiais-de-apoio') < 0) { botoes(); return; }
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
