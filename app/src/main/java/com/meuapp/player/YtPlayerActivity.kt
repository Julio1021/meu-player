package com.meuapp.player

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * Player das playlists do YouTube: usa o player oficial (incorporado) e mantém
 * as funções do app que o YouTube permite — lista em cartões, concluídos,
 * "parou em", sequência automática, repetir, velocidade e timer de suspensão.
 */
class YtPlayerActivity : AppCompatActivity() {

    companion object {
        fun abrir(ctx: Context, listaId: String, videoId: String? = null) {
            ctx.startActivity(Intent(ctx, YtPlayerActivity::class.java).putExtra("lista", listaId).putExtra("video", videoId)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }

        /** Onde começar: o último assistido (se não terminou) ou o próximo não concluído. */
        fun inicio(ctx: Context, p: YtPlaylist): YtVideo? {
            if (p.videos.isEmpty()) return null
            fun feito(v: YtVideo) = Progresso.de(ctx, YouTube.chave(v.id)).concluido
            val ult = YouTube.ultimoVideo(ctx, p.id)?.let { u -> p.videos.indexOfFirst { it.id == u } } ?: -1
            if (ult >= 0 && !feito(p.videos[ult])) return p.videos[ult]
            val depois = (ult + 1 until p.videos.size).firstOrNull { !feito(p.videos[it]) }
            if (depois != null) return p.videos[depois]
            return p.videos.firstOrNull { !feito(it) } ?: p.videos.first()
        }

        private val velocidades = listOf(0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)
        private const val BASE = "https://com.meuapp.player/"

        /**
         * Roda antes dos scripts de cada página/quadro (inclusive o player do YouTube):
         * a página sempre se vê "visível", para o player não pausar quando o app vai
         * para segundo plano ou a tela desliga.
         */
        private const val SEMPRE_VISIVEL = """(function(){try{
var P=Document.prototype;
Object.defineProperty(P,'hidden',{get:function(){return false},configurable:true});
Object.defineProperty(P,'webkitHidden',{get:function(){return false},configurable:true});
Object.defineProperty(P,'visibilityState',{get:function(){return 'visible'},configurable:true});
Object.defineProperty(P,'webkitVisibilityState',{get:function(){return 'visible'},configurable:true});
P.hasFocus=function(){return true};
var b=function(e){e.stopImmediatePropagation()};
['visibilitychange','webkitvisibilitychange'].forEach(function(t){document.addEventListener(t,b,true);window.addEventListener(t,b,true)});
['blur','pagehide','freeze'].forEach(function(t){window.addEventListener(t,b,true)});
}catch(e){}})();"""
    }

    private lateinit var playlist: YtPlaylist
    private var indice = 0
    private val atual get() = playlist.videos.getOrNull(indice)

    private lateinit var raiz: LinearLayout
    private lateinit var espacoTopo: View
    private lateinit var areaVideo: FrameLayout
    private lateinit var web: WebView
    private lateinit var painel: ScrollView
    private lateinit var titulo: TextView
    private lateinit var sub: TextView
    private lateinit var listaView: LinearLayout
    private lateinit var erroPainel: LinearLayout
    private lateinit var erroTexto: TextView
    private lateinit var telaCheia: FrameLayout
    private var vistaCheia: View? = null
    private var aoSairDaTelaCheia: WebChromeClient.CustomViewCallback? = null

    private class Acao(val icone: ImageView, val rotulo: TextView)
    private lateinit var aConcluir: Acao
    private lateinit var aVelocidade: Acao
    private lateinit var aRepetir: Acao
    private lateinit var aTimer: Acao

    private val handler = Handler(Looper.getMainLooper())
    private var pronto = false
    private var tocando = false
    private var posAtual = 0.0
    private var durAtual = 0.0
    private var tiques = 0
    private var velocidade = 1f
    private var repetir = 0              // 0 desligado · 1 este vídeo · 2 a playlist
    private var timerFim = 0L            // hora em que o timer pausa (0 = desligado)
    private var timerFimDoVideo = false
    private var linhaAtual: View? = null
    private var rolouParaAtual = false
    private lateinit var aFundo: Acao

    /** Continua tocando ao sair do app / com a tela desligada (escolha salva; padrão: ligado). */
    private fun fundoLigado() = prefs().getBoolean("yt_fundo", true)
    private var emPrimeiroPlano = true

    private fun dp(v: Int) = Ui.dp(this, v.toFloat())
    private fun cor(id: Int) = Ui.cor(this, id)
    private fun prefs() = getSharedPreferences("player", MODE_PRIVATE)
    private fun toque(semBorda: Boolean = false) = TypedValue().let { tv ->
        theme.resolveAttribute(if (semBorda) android.R.attr.selectableItemBackgroundBorderless else android.R.attr.selectableItemBackground, tv, true)
        getDrawable(tv.resourceId)
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val p = YouTube.de(this, intent.getStringExtra("lista") ?: "")
        if (p == null || p.videos.isEmpty()) { Ui.aviso(this, "Playlist vazia"); finish(); return }
        playlist = p
        val pedido = intent.getStringExtra("video")
        val alvo = pedido?.let { id -> p.videos.firstOrNull { it.id == id } } ?: inicio(this, p)
        indice = p.videos.indexOf(alvo).coerceAtLeast(0)
        velocidade = prefs().getFloat("yt_velocidade", 1f)
        repetir = prefs().getInt("yt_repetir", 0)

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.BLACK

        val moldura = FrameLayout(this)
        raiz = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        espacoTopo = View(this).apply { setBackgroundColor(Color.BLACK) }
        raiz.addView(espacoTopo, LinearLayout.LayoutParams(-1, 0))

        // ---- vídeo (player oficial do YouTube)
        areaVideo = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        web = object : WebView(this) {
            // em segundo plano, a página continua se vendo na tela (senão o player para)
            override fun onWindowVisibilityChanged(visibility: Int) {
                super.onWindowVisibilityChanged(if (fundoLigado()) View.VISIBLE else visibility)
            }
        }.apply {
            setBackgroundColor(Color.BLACK)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            addJavascriptInterface(Ponte(), "Android")
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                    val u = r.url.toString()
                    if (u.startsWith(BASE)) return false
                    // toque no logo/título do YouTube: abre fora, sem sair da playlist
                    if (r.isForMainFrame) { runCatching { startActivity(Intent(Intent.ACTION_VIEW, r.url)) }; return true }
                    return false
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onShowCustomView(view: View, callback: CustomViewCallback) = entrarTelaCheia(view, callback)
                override fun onHideCustomView() = sairTelaCheia()
            }
        }
        if (androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.DOCUMENT_START_SCRIPT))
            runCatching { androidx.webkit.WebViewCompat.addDocumentStartJavaScript(web, SEMPRE_VISIVEL, setOf("*")) }
        areaVideo.addView(web, FrameLayout.LayoutParams(-1, -1))
        areaVideo.addView(ImageButton(this).apply {
            setImageResource(R.drawable.ms_voltar)
            imageTintList = ColorStateList.valueOf(Color.WHITE)
            background = Ui.fundo(0x66000000, dp(20).toFloat())
            contentDescription = "Voltar"
            setOnClickListener { sair() }
        }, FrameLayout.LayoutParams(dp(40), dp(40), Gravity.TOP or Gravity.START).apply { setMargins(dp(6), dp(6), 0, 0) })
        erroPainel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(0xF0000000.toInt())
            setPadding(dp(24), dp(12), dp(24), dp(12))
            visibility = View.GONE
            isClickable = true
        }
        erroTexto = TextView(this).apply { setTextColor(Color.WHITE); textSize = 14f; gravity = Gravity.CENTER }
        erroPainel.addView(erroTexto)
        val botoesErro = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; setPadding(0, dp(12), 0, 0) }
        fun botaoErro(t: String, f: () -> Unit) = TextView(this).apply {
            text = t; setTextColor(Color.WHITE); textSize = 13.5f; setTypeface(typeface, Typeface.BOLD)
            background = Ui.fundo(0x33FFFFFF, dp(18).toFloat()); setPadding(dp(14), dp(8), dp(14), dp(8))
            setOnClickListener { f() }
        }
        botoesErro.addView(botaoErro("Abrir no YouTube") { abrirNoYoutube() })
        botoesErro.addView(botaoErro("Próximo") { proximo(manual = true) }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(10) })
        erroPainel.addView(botoesErro)
        areaVideo.addView(erroPainel, FrameLayout.LayoutParams(-1, -1))
        raiz.addView(areaVideo, LinearLayout.LayoutParams(-1, alturaVideo()))

        // ---- painel: título, ações e lista
        val conteudo = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(12), 0, dp(24)) }
        titulo = Ui.texto(this, "", 17f, R.color.mp_texto, true).apply {
            setPadding(dp(18), 0, dp(18), 0); maxLines = 3; ellipsize = TextUtils.TruncateAt.END
        }
        sub = Ui.texto(this, "", 13f, R.color.mp_texto2).apply { setPadding(dp(18), dp(3), dp(18), 0); maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        conteudo.addView(titulo)
        conteudo.addView(sub)
        val acoes = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(8), dp(12), dp(8), dp(4)) }
        fun acao(icone: Int, nome: String, f: () -> Unit): Acao {
            val i = ImageView(this).apply { setImageResource(icone); imageTintList = ColorStateList.valueOf(cor(R.color.mp_icone)) }
            val r = TextView(this).apply {
                text = nome; textSize = 11.5f; gravity = Gravity.CENTER
                setTextColor(cor(R.color.mp_texto2)); maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            }
            val cx = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                setPadding(dp(2), dp(8), dp(2), dp(8))
                background = toque(); isClickable = true; contentDescription = nome
                setOnClickListener { f() }
            }
            val circulo = FrameLayout(this).apply { background = Ui.fundo(cor(R.color.mp_superficie2), dp(21).toFloat()) }
            circulo.addView(i, FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
            cx.addView(circulo, LinearLayout.LayoutParams(dp(42), dp(42)))
            cx.addView(r, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5) })
            acoes.addView(cx, LinearLayout.LayoutParams(0, -2, 1f))
            return Acao(i, r)
        }
        aConcluir = acao(R.drawable.ms_check, "Concluir") { alternarConcluido() }
        aVelocidade = acao(R.drawable.ms_velocidade, "1x") { escolherVelocidade() }
        aRepetir = acao(R.drawable.ms_repetir, "Repetir") { alternarRepetir() }
        aTimer = acao(R.drawable.ms_timer, "Timer") { escolherTimer() }
        aFundo = acao(R.drawable.ms_segundo_plano, "2º plano") { alternarFundo() }
        acao(R.drawable.ms_youtube, "App YouTube") { abrirNoYoutube() }
        conteudo.addView(acoes)
        listaView = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(10), 0, 0) }
        conteudo.addView(listaView)
        painel = ScrollView(this).apply { addView(conteudo); isFillViewport = true }
        raiz.addView(painel, LinearLayout.LayoutParams(-1, 0, 1f))

        moldura.addView(raiz, FrameLayout.LayoutParams(-1, -1))
        telaCheia = FrameLayout(this).apply { setBackgroundColor(Color.BLACK); visibility = View.GONE }
        moldura.addView(telaCheia, FrameLayout.LayoutParams(-1, -1))
        setContentView(moldura)

        ViewCompat.setOnApplyWindowInsetsListener(raiz) { _, ins ->
            val b = ins.getInsets(WindowInsetsCompat.Type.systemBars())
            espacoTopo.layoutParams.height = if (paisagem()) 0 else b.top
            espacoTopo.requestLayout()
            painel.setPadding(b.left, 0, b.right, b.bottom)
            ins
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (vistaCheia != null) { aoSairDaTelaCheia?.onCustomViewHidden(); sairTelaCheia() } else sair()
            }
        })
        handler.post(relogio)
        // botões da notificação (segundo plano / tela de bloqueio)
        YtFundoService.comando = { a -> handler.post { comandoNotificacao(a) } }

        web.loadDataWithBaseURL(BASE, html(), "text/html", "UTF-8", null)
        atualizarTextos()
        montarLista()
        atualizarAcoes()
        aplicarOrientacao()
    }

    private fun html() = """
<!DOCTYPE html><html><head>
<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1">
<meta name="referrer" content="strict-origin-when-cross-origin">
<style>html,body{margin:0;padding:0;height:100%;background:#000;overflow:hidden}#p{position:absolute;top:0;left:0;width:100%;height:100%}</style>
</head><body><div id="p"></div>
<script>
var player=null;
function onYouTubeIframeAPIReady(){
  player=new YT.Player('p',{width:'100%',height:'100%',
    playerVars:{playsinline:1,rel:0,fs:1,autoplay:1,iv_load_policy:3,origin:'${BASE.trimEnd('/')}',hl:'pt-BR',cc_lang_pref:'pt'},
    events:{
      onReady:function(){Android.pronto()},
      onStateChange:function(e){Android.estado(e.data)},
      onError:function(e){Android.erro(e.data)},
      onPlaybackRateChange:function(e){Android.taxa(e.data)}
    }});
  setInterval(function(){try{if(player&&player.getCurrentTime){Android.tempo(player.getCurrentTime()||0,player.getDuration()||0)}}catch(x){}},1000);
}
function carregar(id,ini){player.loadVideoById({videoId:id,startSeconds:ini})}
function taxa(t){try{player.setPlaybackRate(t)}catch(x){}}
function pausar(){try{player.pauseVideo()}catch(x){}}
function retomar(){try{player.playVideo()}catch(x){}}
function irPara(s){try{player.seekTo(s,true);player.playVideo()}catch(x){}}
</script>
<script src="https://www.youtube.com/iframe_api"></script>
</body></html>
""".trimIndent()

    private fun js(c: String) { if (!isDestroyed && ::web.isInitialized) web.evaluateJavascript(c, null) }

    /** Chamadas do player (vêm de outra thread: tudo é repassado para a principal). */
    private inner class Ponte {
        @JavascriptInterface fun pronto() = handler.post { pronto = true; tocarAtual() }
        @JavascriptInterface fun estado(s: Int) = handler.post { aoMudarEstado(s) }
        @JavascriptInterface fun erro(c: Int) = handler.post { aoErro(c) }
        @JavascriptInterface fun taxa(t: Double) = handler.post {
            val v = t.toFloat()
            if (v > 0 && v != velocidade) { velocidade = v; prefs().edit().putFloat("yt_velocidade", v).apply(); atualizarAcoes() }
        }
        @JavascriptInterface fun tempo(pos: Double, dur: Double) = handler.post { aoTempo(pos, dur) }
    }

    // ---------- reprodução

    private fun tocarAtual() {
        val v = atual ?: return
        erroPainel.visibility = View.GONE
        val e = Progresso.de(this, YouTube.chave(v.id))
        val dur = if (e.duracao > 0) e.duracao else v.duracao * 1000L
        val ini = if (!e.concluido && e.posicao > 5000 && (dur == 0L || e.posicao < dur * 95 / 100)) e.posicao / 1000 else 0
        posAtual = ini.toDouble(); durAtual = v.duracao.toDouble(); tiques = 0
        YouTube.marcarUltimo(this, playlist.id, v.id)
        // "Continuar assistindo" das Playlists (YouTube como curso)
        Progresso.ultimo(this, YtSite.SLUG, playlist.id, YouTube.chave(v.id))
        if (pronto) js("carregar('${v.id}',$ini)")
        atualizarTextos(); montarLista(); atualizarAcoes()
    }

    private fun aoMudarEstado(s: Int) {
        when (s) {
            1 -> { // tocando
                tocando = true
                js("taxa($velocidade)")
                erroPainel.visibility = View.GONE
            }
            2 -> { tocando = false; guardar() }
            0 -> { tocando = false; aoTerminar() }
        }
        notificar()
    }

    /** Notificação e tela de bloqueio: liga com o player na tela e acompanha vídeo, estado e posição. */
    private fun notificar() {
        if (!fundoLigado()) { YtFundoService.parar(this); return }
        val v = atual ?: return
        if (emPrimeiroPlano) YtFundoService.ligar(this)
        YtFundoService.atualizar(v.id, v.titulo, "${indice + 1} de ${playlist.videos.size}  ·  ${playlist.nome}", tocando,
            (posAtual * 1000).toLong(), (if (durAtual > 0) durAtual else v.duracao.toDouble()).times(1000).toLong(),
            indice > 0, indice + 1 < playlist.videos.size || repetir == 2, velocidade)
    }

    private fun comandoNotificacao(a: String) {
        when (a) {
            YtFundoService.TOCAR -> js("retomar()")
            YtFundoService.PAUSAR -> { js("pausar()"); guardar() }
            YtFundoService.PROXIMO -> { guardar(); proximo(manual = true) }
            YtFundoService.ANTERIOR -> {
                guardar()
                if (posAtual > 5) js("irPara(0)") else { indice = (indice - 1).coerceAtLeast(0); tocarAtual() }
            }
            YtFundoService.FECHAR -> { js("pausar()"); guardar(); YtFundoService.parar(this); if (!emPrimeiroPlano) finish() }
            else -> if (a.startsWith(YtFundoService.IR_PARA)) a.removePrefix(YtFundoService.IR_PARA).toLongOrNull()?.let { s ->
                if (!tocando) js("try{player.seekTo($s,true)}catch(x){}") else js("irPara($s)")
                posAtual = s.toDouble()
            }
        }
    }

    /**
     * Voltar: tocando (com 2º plano ligado), o player fica aberto por trás e o vídeo
     * continua — volta-se para a tela de onde veio, como nas outras playlists.
     * Pausado (ou 2º plano desligado), fecha o player.
     */
    private fun sair() {
        if (tocando && fundoLigado()) {
            guardar()
            if (!moveTaskToBack(true)) finish()
        } else finish()
    }

    private fun alternarFundo() {
        val ligar = !fundoLigado()
        prefs().edit().putBoolean("yt_fundo", ligar).apply()
        Ui.aviso(this, if (ligar) "Ao sair do app, o vídeo continua tocando (também com a tela desligada)"
            else "Ao sair do app, o vídeo pausa")
        if (ligar) notificar() else YtFundoService.parar(this)
        atualizarAcoes()
    }

    private fun aoTempo(pos: Double, dur: Double) {
        if (pos <= 0 && dur <= 0) return
        posAtual = pos
        if (dur > 0) {
            if (durAtual.toInt() != dur.toInt()) {
                durAtual = dur
                atual?.let { YouTube.anotarDuracao(this, playlist.id, it.id, dur.toInt()); it.duracao = dur.toInt() }
            }
        }
        if (tocando && ++tiques % 5 == 0) guardar()
        // posição na notificação/tela de bloqueio (só manda de novo se desviou)
        if (fundoLigado()) atual?.let { v ->
            YtFundoService.atualizar(v.id, v.titulo, "${indice + 1} de ${playlist.videos.size}  ·  ${playlist.nome}", tocando,
                (pos * 1000).toLong(), (durAtual * 1000).toLong(), indice > 0, indice + 1 < playlist.videos.size || repetir == 2, velocidade)
        }
    }

    private fun guardar() {
        if (!::playlist.isInitialized) return
        val v = atual ?: return
        if (durAtual <= 0 || posAtual <= 0) return
        val antes = Progresso.de(this, YouTube.chave(v.id)).concluido
        Progresso.posicao(this, YouTube.chave(v.id), (posAtual * 1000).toLong(), (durAtual * 1000).toLong())
        if (!antes && Progresso.de(this, YouTube.chave(v.id)).concluido) { montarLista(); atualizarAcoes() }
    }

    private fun aoTerminar() {
        val v = atual ?: return
        Progresso.marcar(this, YouTube.chave(v.id), true)
        if (durAtual > 0) Progresso.posicao(this, YouTube.chave(v.id), (durAtual * 1000).toLong(), (durAtual * 1000).toLong())
        if (timerFimDoVideo) {
            timerFimDoVideo = false
            Ui.aviso(this, "Timer: pausado no fim do vídeo")
            montarLista(); atualizarAcoes()
            return
        }
        if (repetir == 1) { js("irPara(0)"); return }
        proximo(manual = false)
    }

    private fun proximo(manual: Boolean) {
        val n = playlist.videos.size
        val prox = when {
            indice + 1 < n -> indice + 1
            repetir == 2 || manual -> 0
            else -> -1
        }
        if (prox < 0) {
            montarLista(); atualizarAcoes()
            Ui.aviso(this, "Fim da playlist")
            return
        }
        indice = prox
        if (!manual) Ui.aviso(this, "A seguir: ${atual?.titulo}")
        tocarAtual()
        rolarParaAtual()
    }

    private fun aoErro(codigo: Int) {
        guardar()
        erroTexto.text = when (codigo) {
            101, 150 -> "Este vídeo não permite ser tocado fora do YouTube.\nNo YouTube Studio, ative \"Permitir incorporação\" no vídeo."
            100 -> "Este vídeo foi removido ou está privado."
            2 -> "Link de vídeo inválido."
            152, 153 -> "O YouTube recusou o player incorporado deste vídeo."
            else -> "Não foi possível tocar este vídeo (erro $codigo)."
        }
        erroPainel.visibility = View.VISIBLE
    }

    private fun abrirNoYoutube() {
        val v = atual ?: return
        val t = posAtual.toInt()
        js("pausar()")
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/watch?v=${v.id}&list=${playlist.id}&t=${t}s"))) }
    }

    // ---------- ações

    private fun alternarConcluido() {
        val v = atual ?: return
        val ok = !Progresso.de(this, YouTube.chave(v.id)).concluido
        Progresso.marcar(this, YouTube.chave(v.id), ok)
        Ui.aviso(this, if (ok) "Vídeo marcado como concluído" else "Vídeo marcado como não concluído")
        montarLista(); atualizarAcoes()
    }

    private fun nomeVelocidade(v: Float) = (if (v % 1f == 0f) v.toInt().toString() else v.toString().replace('.', ',')) + "x"

    private fun escolherVelocidade() {
        MaterialAlertDialogBuilder(this)
            .setTitle("Velocidade")
            .setSingleChoiceItems(velocidades.map { nomeVelocidade(it) + if (it == 1f) "  (normal)" else "" }.toTypedArray(),
                velocidades.indexOf(velocidade)) { d, i ->
                velocidade = velocidades[i]
                prefs().edit().putFloat("yt_velocidade", velocidade).apply()
                js("taxa($velocidade)")
                atualizarAcoes()
                d.dismiss()
            }
            .setNegativeButton("Fechar", null)
            .show()
    }

    private fun alternarRepetir() {
        repetir = (repetir + 1) % 3
        prefs().edit().putInt("yt_repetir", repetir).apply()
        Ui.aviso(this, when (repetir) { 1 -> "Repetir: este vídeo"; 2 -> "Repetir: a playlist inteira"; else -> "Repetir desligado" })
        atualizarAcoes()
    }

    private fun escolherTimer() {
        val ativo = timerFim > 0 || timerFimDoVideo
        val opcoes = (if (ativo) listOf("Desligar o timer" to -2) else emptyList()) + listOf(
            "15 minutos" to 15, "30 minutos" to 30, "45 minutos" to 45, "1 hora" to 60, "1 hora e meia" to 90, "Fim deste vídeo" to -1
        )
        MaterialAlertDialogBuilder(this)
            .setTitle("Timer de suspensão")
            .setItems(opcoes.map { it.first }.toTypedArray()) { _, i ->
                val (nome, v) = opcoes[i]
                when (v) {
                    -2 -> { timerFim = 0; timerFimDoVideo = false; Ui.aviso(this, "Timer desligado") }
                    -1 -> { timerFim = 0; timerFimDoVideo = true; Ui.aviso(this, "Pausa quando este vídeo terminar") }
                    else -> { timerFimDoVideo = false; timerFim = System.currentTimeMillis() + v * 60_000L; Ui.aviso(this, "Pausa em ${nome.lowercase()}") }
                }
                atualizarAcoes()
            }
            .setNegativeButton("Fechar", null)
            .show()
    }

    private val relogio = object : Runnable {
        override fun run() {
            if (timerFim > 0) {
                if (System.currentTimeMillis() >= timerFim) {
                    timerFim = 0
                    js("pausar()")
                    Ui.aviso(this@YtPlayerActivity, "Timer: vídeo pausado")
                }
                atualizarAcoes()
            }
            handler.postDelayed(this, 1000)
        }
    }

    private fun pinte(a: Acao, texto: String, ativa: Boolean, corAtiva: Int = R.color.mp_destaque) {
        a.rotulo.text = texto
        a.rotulo.setTextColor(cor(if (ativa) corAtiva else R.color.mp_texto2))
        a.icone.imageTintList = ColorStateList.valueOf(cor(if (ativa) corAtiva else R.color.mp_icone))
    }

    private fun atualizarAcoes() {
        val feito = atual?.let { Progresso.de(this, YouTube.chave(it.id)).concluido } == true
        pinte(aConcluir, if (feito) "Concluído" else "Concluir", feito, R.color.mp_ok)
        aConcluir.icone.setImageResource(if (feito) R.drawable.ms_check_circulo else R.drawable.ms_check)
        pinte(aVelocidade, nomeVelocidade(velocidade), velocidade != 1f)
        pinte(aRepetir, when (repetir) { 1 -> "Este vídeo"; 2 -> "Playlist"; else -> "Repetir" }, repetir != 0)
        pinte(aFundo, if (fundoLigado()) "2º plano" else "Pausa ao sair", fundoLigado())
        val resta = if (timerFim > 0) ((timerFim - System.currentTimeMillis()) / 1000).coerceAtLeast(0) else -1
        pinte(aTimer, when {
            timerFimDoVideo -> "Fim do vídeo"
            resta >= 0 -> "%d:%02d".format(resta / 60, resta % 60)
            else -> "Timer"
        }, timerFimDoVideo || resta >= 0)
    }

    private fun atualizarTextos() {
        val v = atual ?: return
        titulo.text = v.titulo
        sub.text = "${indice + 1} de ${playlist.videos.size}  ·  ${playlist.nome}"
        if (::aFundo.isInitialized) notificar()
    }

    // ---------- lista (mesmo visual da lista do player)

    private fun montarLista() {
        listaView.removeAllViews()
        val feitos = playlist.videos.count { Progresso.de(this, YouTube.chave(it.id)).concluido }
        listaView.addView(Ui.texto(this, "Playlist  ·  $feitos de ${playlist.videos.size} concluídos", 13f, R.color.mp_texto2, true).apply {
            setPadding(dp(18), dp(4), dp(18), dp(2))
        })
        listaView.addView(Ui.rotulo(this, "Vídeos").apply { setPadding(dp(18), dp(10), dp(18), dp(7)) })
        val cartao = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.cartaoLista(this@YtPlayerActivity, destacado = true)
            clipToOutline = true
        }
        linhaAtual = null
        playlist.videos.forEachIndexed { i, v ->
            if (i > 0) cartao.addView(Ui.divisorLista(this))
            val linha = linhaVideo(i, v)
            if (i == indice) linhaAtual = linha
            cartao.addView(linha)
        }
        listaView.addView(cartao, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(14), 0, dp(14), dp(16)) })
        if (!rolouParaAtual) { rolouParaAtual = true; rolarParaAtual() }
    }

    private fun rolarParaAtual() {
        painel.post {
            val l = linhaAtual ?: return@post
            var y = 0; var v: View? = l
            while (v != null && v !== painel) { y += v.top; v = v.parent as? View }
            painel.smoothScrollTo(0, (y - dp(140)).coerceAtLeast(0))
        }
    }

    private fun linhaVideo(i: Int, v: YtVideo): View {
        val e = Progresso.de(this, YouTube.chave(v.id))
        val eAtual = i == indice
        val l = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(7), dp(14), dp(7))
            if (eAtual) { setBackgroundColor(cor(R.color.mp_destaque_suave)); foreground = toque() } else background = toque()
            isClickable = true
            setOnClickListener {
                if (i == indice) { js("retomar()"); return@setOnClickListener }
                guardar()
                indice = i
                tocarAtual()
            }
        }
        val marca = ImageButton(this).apply {
            setImageResource(if (e.concluido) R.drawable.ms_check_circulo else R.drawable.ms_circulo)
            imageTintList = ColorStateList.valueOf(cor(if (e.concluido) R.color.mp_ok else R.color.mp_texto2))
            background = toque(true)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            contentDescription = "Concluído"
            setOnClickListener {
                val ok = !Progresso.de(context, YouTube.chave(v.id)).concluido
                Progresso.marcar(context, YouTube.chave(v.id), ok)
                montarLista(); atualizarAcoes()
            }
        }
        l.addView(marca, LinearLayout.LayoutParams(dp(40), dp(40)))
        val t = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(6), 0, 0, 0) }
        t.addView(Ui.texto(this, "${i + 1} · ${v.titulo}", 14.5f,
            if (eAtual) R.color.mp_destaque else if (e.concluido) R.color.mp_texto2 else R.color.mp_texto, eAtual).apply {
            maxLines = 2; ellipsize = TextUtils.TruncateAt.END
        })
        val restante = if (!e.concluido && e.posicao > 5000) "parou em ${Nomes.tempo((e.posicao / 1000).toInt())}" else null
        val meta = listOfNotNull(if (eAtual) "Tocando agora" else null, restante).joinToString("  ·  ")
        if (meta.isNotEmpty()) t.addView(Ui.texto(this, meta, 12f, R.color.mp_texto2))
        l.addView(t, LinearLayout.LayoutParams(0, -2, 1f))
        val dur = v.duracao.takeIf { it > 0 } ?: (e.duracao / 1000).toInt()
        if (dur > 0) l.addView(Ui.texto(this, Nomes.tempo(dur), 12.5f, if (eAtual) R.color.mp_destaque else R.color.mp_texto2).apply {
            setPadding(dp(8), 0, if (eAtual) dp(6) else 0, 0)
        })
        if (eAtual) l.addView(ImageView(this).apply {
            setImageResource(R.drawable.ms_play); imageTintList = ColorStateList.valueOf(cor(R.color.mp_destaque))
        }, LinearLayout.LayoutParams(dp(20), dp(20)))
        return l
    }

    // ---------- tela cheia e orientação

    private fun paisagem() = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    private fun alturaVideo() = resources.displayMetrics.widthPixels * 9 / 16

    private fun entrarTelaCheia(v: View, cb: WebChromeClient.CustomViewCallback) {
        if (vistaCheia != null) { cb.onCustomViewHidden(); return }
        vistaCheia = v; aoSairDaTelaCheia = cb
        telaCheia.addView(v, FrameLayout.LayoutParams(-1, -1))
        telaCheia.visibility = View.VISIBLE
        esconderBarras(true)
        requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    }

    private fun sairTelaCheia() {
        val v = vistaCheia ?: return
        telaCheia.removeView(v)
        telaCheia.visibility = View.GONE
        vistaCheia = null; aoSairDaTelaCheia = null
        requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        aplicarOrientacao()
    }

    private fun esconderBarras(esconder: Boolean) {
        val c = WindowInsetsControllerCompat(window, window.decorView)
        if (esconder) {
            c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            c.hide(WindowInsetsCompat.Type.systemBars())
        } else c.show(WindowInsetsCompat.Type.systemBars())
    }

    /** Deitado: o vídeo ocupa a tela; em pé: vídeo em cima e a lista embaixo. */
    private fun aplicarOrientacao() {
        val deitado = paisagem()
        painel.visibility = if (deitado) View.GONE else View.VISIBLE
        areaVideo.layoutParams = LinearLayout.LayoutParams(-1, if (deitado) 0 else alturaVideo(), if (deitado) 1f else 0f)
        espacoTopo.visibility = if (deitado) View.GONE else View.VISIBLE
        if (vistaCheia == null) esconderBarras(deitado)
        raiz.requestLayout()
        ViewCompat.requestApplyInsets(raiz)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        aplicarOrientacao()
    }

    // ---------- ciclo de vida

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val id = intent.getStringExtra("lista") ?: return
        val p = YouTube.de(this, id) ?: return
        // o mesmo vídeo que já está tocando (ex.: voltou pela lista): só traz o player, sem recomeçar
        val pedido0 = intent.getStringExtra("video")
        if (::playlist.isInitialized && p.id == playlist.id && (pedido0 == null || pedido0 == atual?.id)) return
        guardar()
        playlist = p
        val pedido = intent.getStringExtra("video")
        indice = p.videos.indexOf(pedido?.let { v -> p.videos.firstOrNull { it.id == v } } ?: inicio(this, p)).coerceAtLeast(0)
        rolouParaAtual = false
        tocarAtual()
    }

    override fun onResume() {
        super.onResume()
        emPrimeiroPlano = true
        if (::web.isInitialized) { web.onResume(); web.resumeTimers() }
    }

    override fun onPause() {
        emPrimeiroPlano = false
        if (::web.isInitialized && !isChangingConfigurations) {
            guardar()
            // 2º plano ligado: continua tocando (a notificação controla); desligado: pausa ao sair
            if (!fundoLigado()) { js("pausar()"); web.onPause() }
        }
        super.onPause()
    }

    override fun onDestroy() {
        if (::web.isInitialized && !isChangingConfigurations) guardar()
        YtFundoService.comando = null
        YtFundoService.parar(this)
        handler.removeCallbacksAndMessages(null)
        if (::web.isInitialized) {
            (web.parent as? android.view.ViewGroup)?.removeView(web)
            web.destroy()
        }
        super.onDestroy()
    }
}
