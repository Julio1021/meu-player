package com.meuapp.player

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.MutableContextWrapper
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient

/**
 * O "motor" do player do YouTube: a página com o player oficial e toda a lógica
 * (playlist, sequência, repetir, timer, velocidade, progresso, notificação).
 * Fica vivo fora da tela: ao voltar para as playlists o vídeo continua, e a tela
 * do player só se conecta a ele de novo quando é aberta.
 */
@SuppressLint("StaticFieldLeak")
object YtMotor {
    private const val BASE = "https://com.meuapp.player/"

    /**
     * Roda antes dos scripts de cada página/quadro (inclusive o player do YouTube):
     * a página sempre se vê "visível", para o player não pausar fora da tela.
     */
    private const val SEMPRE_VISIVEL = """(function(){try{
var P=Document.prototype;
var vr=Object.getOwnPropertyDescriptor(P,'visibilityState');
window.__mpVisReal=function(){try{return vr.get.call(document)}catch(e){return '?'}};
Object.defineProperty(P,'hidden',{get:function(){return false},configurable:true});
Object.defineProperty(P,'webkitHidden',{get:function(){return false},configurable:true});
Object.defineProperty(P,'visibilityState',{get:function(){return 'visible'},configurable:true});
Object.defineProperty(P,'webkitVisibilityState',{get:function(){return 'visible'},configurable:true});
P.hasFocus=function(){return true};
var b=function(e){e.stopImmediatePropagation()};
['visibilitychange','webkitvisibilitychange'].forEach(function(t){document.addEventListener(t,b,true);window.addEventListener(t,b,true)});
['blur','pagehide','freeze'].forEach(function(t){window.addEventListener(t,b,true)});
}catch(e){}})();
(function(){try{
if(!/(^|\.)youtube(-nocookie)?\.com$/.test(location.hostname))return;
var alvo=null,ultima='',aplicado='',ordem=['tiny','small','medium','large','hd720','hd1080','hd1440','hd2160','highres'];
function niveis(p){try{return(p.getAvailableQualityLevels()||[]).filter(function(q){return q&&q!=='auto'})}catch(e){return[]}}
function escolher(p){var n=niveis(p);if(!n.length)return null;
 if(alvo==='max')return n[0];
 if(alvo==='min')return n[n.length-1];
 if(alvo==='eco'){for(var i=0;i<n.length;i++){if(ordem.indexOf(n[i])<=ordem.indexOf('large'))return n[i]}return n[n.length-1]}
 return null}
function aplicar(){var p=document.getElementById('movie_player');if(!p||!p.getPlaybackQuality)return;
 var vid='';try{vid=(p.getVideoData()||{}).video_id||''}catch(e){}
 var chave=vid+'|'+alvo;
 /* uma vez por vídeo e escolha: forçar de novo a cada volta recarregava o buffer (travadinhas) */
 if(alvo&&vid&&chave!==aplicado){var q=escolher(p);
  if(q){try{if(p.getPlaybackQuality()!==q){if(p.setPlaybackQualityRange)p.setPlaybackQualityRange(q,q);if(p.setPlaybackQuality)p.setPlaybackQuality(q)}}catch(e){}aplicado=chave}}
 try{var at=p.getPlaybackQuality();if(at&&at!==ultima){ultima=at;if(window.Android&&Android.qualidade)Android.qualidade(at)}}catch(e){}}
window.addEventListener('message',function(e){try{var d=e.data;if(typeof d==='string'&&d.indexOf('mpQ:')===0){alvo=d.slice(4);aplicar()}}catch(x){}});
setInterval(aplicar,2000);
}catch(e){}})();
(function(){try{
if(!/(^|\.)youtube(-nocookie)?\.com$/.test(location.hostname))return;
/* Com o 2º plano ligado, só para o vídeo quem pediu: você (toque no player), o app
   (botão, notificação, fone, timer) ou o fim do vídeo. Pausas internas do player ao
   bloquear a tela ou sair do app são ignoradas — e anotadas no diagnóstico. */
var segurar=false,livreAte=0,orig=HTMLMediaElement.prototype.pause;
window.addEventListener('message',function(e){try{var d=e.data;
 if(d==='mpPausaOk')livreAte=Date.now()+3000;
 else if(d==='mpSegurar:1')segurar=true;else if(d==='mpSegurar:0')segurar=false;}catch(x){}});
/* pausa que não passou por pause(): veio do próprio Android/navegador (anota como a página estava) */
document.addEventListener('pause',function(e){try{var v=e.target;if(!v||v.ended)return;
 setTimeout(function(){try{parent.postMessage('mpPausaNativa:página '+(window.__mpVisReal?window.__mpVisReal():'?')+(document.hasFocus&&document.hasFocus()?'':' sem foco'),'*')}catch(x){}},0)}catch(x){}},true);
HTMLMediaElement.prototype.pause=function(){
 var gesto=false;try{gesto=!!(navigator.userActivation&&navigator.userActivation.isActive)}catch(x){}
 if(!segurar||gesto||Date.now()<livreAte||this.ended||!this.currentSrc)return orig.apply(this,arguments);
 try{parent.postMessage('mpBloqueei:'+String((new Error()).stack||'').replace(/\s+/g,' ').slice(0,500),'*')}catch(x){}
};
}catch(e){}})();"""

    /** A tela do player (quando aberta). */
    interface Tela {
        fun atualizar()                                   // textos, ações e lista
        fun erro(codigo: Int?)                            // null = esconde o aviso
        fun aviso(msg: String)
        fun telaCheia(v: View?, cb: WebChromeClient.CustomViewCallback?)
    }

    @Volatile var tela: Tela? = null
    private var app: Context? = null
    private var envolto: MutableContextWrapper? = null
    var web: WebView? = null
        private set

    var playlist: YtPlaylist? = null
        private set
    var indice = 0
        private set
    val atual get() = playlist?.videos?.getOrNull(indice)

    private var pronto = false
    var tocando = false
        private set
    /** Último estado do IFrame (-1 = nenhum ainda). Estados 3 e 5 não mudam [tocando]. */
    var estadoAtual = YtFundoDecisao.ESTADO_NAO_INICIADO
        private set
    var posAtual = 0.0
        private set
    var durAtual = 0.0
        private set
    private var tiques = 0
    var velocidade = 1f
        private set
    var repetir = 0                  // 0 desligado · 1 este vídeo · 2 a playlist
        private set
    var timerFim = 0L                // hora em que o timer pausa (0 = desligado)
        private set
    var timerFimDoVideo = false
        private set
    var erroCodigo: Int? = null
        private set

    private val handler = Handler(Looper.getMainLooper())

    private fun prefs() = app!!.getSharedPreferences("player", Context.MODE_PRIVATE)
    fun fundoLigado(ctx: Context) = ctx.getSharedPreferences("player", Context.MODE_PRIVATE).getBoolean("yt_fundo", true)
    private fun fundo() = app?.let { fundoLigado(it) } ?: true

    /** Há um vídeo carregado (tocando ou pausado)? */
    fun ativo() = web != null && playlist != null

    /** Tocando agora ou carregando para tocar (o flag [tocando] sozinho mente no buffering). */
    val tocandoOuCarregando get() = YtFundoDecisao.tocandoOuCarregando(tocando, estadoAtual)

    /** O usuário pausou de propósito (estado 2). Buffering não é pausa. */
    val pausadoPeloUsuario get() = YtFundoDecisao.pausadoPeloUsuario(estadoAtual, tocando)

    /**
     * Mantém o vídeo em segundo plano ao sair da tela? 2º plano ligado +
     * vídeo carregado, sem pausa explícita — mesmo que [tocando] ainda
     * esteja false (carregando ou antes do primeiro estado do IFrame).
     */
    fun continuarEmFundo(): Boolean =
        YtFundoDecisao.decidirContinuar(fundo(), ativo(), estadoAtual, pausadoPeloUsuario,
            semNadaParaTocar = terminouPlaylist || erroCodigo != null)

    /** A playlist chegou ao fim (sem repetir) e nada mais vai tocar. */
    private var terminouPlaylist = false

    /**
     * Com o player fora da tela, a página do vídeo fica "hospedada" — invisível,
     * 1 pixel — dentro da tela do app que estiver aberta. O navegador do Android
     * pausa a mídia de uma página que fica sem tela; assim ela nunca fica.
     * A tela do player, ao abrir, pega a página de volta ([webPara]).
     */
    /** Tela onde a página está agora (player ou hospedeira) e a última tela que apareceu. */
    private var hospede: java.lang.ref.WeakReference<android.app.Activity>? = null
    private var retomada: java.lang.ref.WeakReference<android.app.Activity>? = null

    private fun viva(a: android.app.Activity?) = a != null && !a.isFinishing && !a.isDestroyed

    /** Chamado pelo App a cada tela que aparece. */
    fun retomou(a: android.app.Activity) {
        retomada = java.lang.ref.WeakReference(a)
        hospedar(a)
    }

    /**
     * Leva a página para [a] só quando precisa: se ela já está numa tela viva
     * (mesmo parada, por baixo de outra), fica onde está — cada mudança de tela
     * recria a imagem do vídeo e dá uma travadinha. Muda quando a tela atual é
     * o player que está fechando, ou quando a página está sem tela.
     */
    fun hospedar(a: android.app.Activity) {
        val w = web ?: return
        if (a is YtPlayerActivity || tela != null || !ativo() || !fundo()) return
        val atual = hospede?.get()
        if (w.parent != null && w.isAttachedToWindow && viva(atual) && atual !is YtPlayerActivity) return
        mover(w, a)
    }

    private const val CAIXA_FUNDO = "mp_caixa_fundo"

    /** Tira a página de onde está (e a caixinha de 2º plano que a guardava, se for o caso). */
    private fun tirarDoLugar(w: WebView) {
        val pai = w.parent as? ViewGroup ?: return
        pai.removeView(w)
        if (pai.tag == CAIXA_FUNDO) (pai.parent as? ViewGroup)?.removeView(pai)
    }

    private fun mover(w: WebView, a: android.app.Activity) {
        val raiz = a.findViewById<ViewGroup>(android.R.id.content) ?: return
        hospede = java.lang.ref.WeakReference(a)
        if (w.parent === raiz || (w.parent as? View)?.parent === raiz) return
        envolto?.setBaseContext(a)
        tirarDoLugar(w)
        w.alpha = 0f
        w.isFocusable = false
        w.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        val caixa = CaixaSempreVisivel(a).apply { tag = CAIXA_FUNDO; alpha = 0f; isFocusable = false }
        caixa.addView(w, android.widget.FrameLayout.LayoutParams(1, 1))
        raiz.addView(caixa, 0, android.widget.FrameLayout.LayoutParams(1, 1))
        app?.let { YtFundoLog.registrar(it, "hospedado:${a.javaClass.simpleName}", estadoAtual, tocando, fundo(), continuarEmFundo(), ativo(), YtFundoService.estaLigado()) }
    }

    /**
     * A tela que tem a página vai ser destruída: a página passa para a tela que
     * está aparecendo (sem ficar sem tela, sem pausar). Sem nenhuma tela viva
     * (saiu do app pelo Voltar), solta.
     */
    fun hospedeSaindo(a: android.app.Activity) {
        val w = web ?: return
        if (hospede?.get() !== a) return
        val prox = retomada?.get()
        if (tela == null && ativo() && fundo() && prox !== a && viva(prox) && prox !is YtPlayerActivity) { mover(w, prox!!); return }
        app?.let { YtFundoLog.registrar(it, "sem-hospede:${a.javaClass.simpleName}", estadoAtual, tocando, fundo(), continuarEmFundo(), ativo(), YtFundoService.estaLigado()) }
        tirarDoLugar(w)
        hospede = null
        app?.let { envolto?.setBaseContext(it) }
    }

    // ---------------------------------------------------------------- página

    /** A página do player, pronta para pôr na tela [ctx] (criada na primeira vez). */
    fun webPara(ctx: Context): WebView {
        val w = web ?: criar(ctx)
        (ctx as? android.app.Activity)?.let { hospede = java.lang.ref.WeakReference(it) }
        envolto?.setBaseContext(ctx)
        tirarDoLugar(w)
        // volta a ser visível (pode ter estado hospedada, invisível, em outra tela)
        w.alpha = 1f
        w.isFocusable = true
        w.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        return w
    }

    /** A tela fechou: a página continua viva (sem prender a tela antiga). */
    fun soltar(w: WebView?) {
        w?.let { tirarDoLugar(it) }
        app?.let { envolto?.setBaseContext(it) }
    }

    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
    private fun criar(ctx: Context): WebView {
        app = ctx.applicationContext
        velocidade = prefs().getFloat("yt_velocidade", 1f)
        repetir = prefs().getInt("yt_repetir", 0)
        val e = MutableContextWrapper(ctx)
        envolto = e
        val w = object : WebView(e) {
            // fora da tela, a página continua se vendo visível (senão o player para)
            override fun onWindowVisibilityChanged(visibility: Int) {
                super.onWindowVisibilityChanged(if (fundo()) View.VISIBLE else visibility)
            }
            // bloquear a tela com o player aberto também "esconde" a página por estes caminhos
            override fun onVisibilityChanged(changedView: View, visibility: Int) {
                super.onVisibilityChanged(changedView, if (fundo() && changedView !== this) View.VISIBLE else visibility)
            }
            override fun onVisibilityAggregated(isVisible: Boolean) {
                super.onVisibilityAggregated(isVisible || fundo())
            }
            // tela apagando: o Android avisa a página por estes caminhos também
            override fun onScreenStateChanged(screenState: Int) {
                super.onScreenStateChanged(if (fundo()) View.SCREEN_STATE_ON else screenState)
            }
            @Suppress("DEPRECATION")
            override fun onDisplayHint(hint: Int) {
                super.onDisplayHint(if (fundo()) View.VISIBLE else hint)
            }
            override fun isShown(): Boolean = super.isShown() || (fundo() && isAttachedToWindow)
        }.apply {
            setBackgroundColor(Color.BLACK)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            addJavascriptInterface(Ponte(), "Android")
            webViewClient = object : WebViewClient() {
                // O Android encerrou o motor das páginas (falta de memória, quase sempre em 2º plano).
                // Sem isto o app inteiro fecharia: recria a página e continua de onde parou.
                override fun onRenderProcessGone(v: WebView, d: android.webkit.RenderProcessGoneDetail?): Boolean {
                    val falha = android.os.Build.VERSION.SDK_INT >= 26 && d?.didCrash() == true
                    app?.let { Registro.erro(it, "YouTube", "O Android encerrou o motor da página (" +
                        (if (falha) "falha interna" else "falta de memória") + "); recriando o player") }
                    handler.post { renascer(v) }
                    return true
                }

                override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                    val u = r.url.toString()
                    if (u.startsWith(BASE)) return false
                    // toque no logo/título do YouTube: abre fora, sem sair da playlist
                    if (r.isForMainFrame) { runCatching { app?.startActivity(Intent(Intent.ACTION_VIEW, r.url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }; return true }
                    return false
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                    tela?.telaCheia(view, callback) ?: callback.onCustomViewHidden()
                }
                override fun onHideCustomView() { tela?.telaCheia(null, null) }
            }
        }
        if (androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.DOCUMENT_START_SCRIPT))
            runCatching { androidx.webkit.WebViewCompat.addDocumentStartJavaScript(w, SEMPRE_VISIVEL, setOf("*")) }
        web = w
        pronto = false
        w.loadDataWithBaseURL(BASE, html(), "text/html", "UTF-8", null)
        handler.removeCallbacks(relogio)
        handler.post(relogio)
        // botões da notificação (segundo plano / tela de bloqueio)
        YtFundoService.comando = { a -> handler.post { comando(a) } }
        return w
    }

    /** Pausar quando o vídeo voltar a tocar depois de [renascer] (estava pausado antes). */
    private var pausarAoVoltar = false

    /** Troca a página que morreu por uma nova, no mesmo lugar, retomando o vídeo atual. */
    private fun renascer(morta: WebView) {
        val pai = morta.parent as? ViewGroup
        val pos = pai?.indexOfChild(morta) ?: -1
        val lp = morta.layoutParams
        val alfa = morta.alpha
        pai?.removeView(morta)
        runCatching { morta.destroy() }
        if (web !== morta) return                 // já era uma página antiga
        val ctx = app ?: return
        guardar()
        pausarAoVoltar = !tocando
        web = null
        pronto = false
        if (playlist == null) return              // nada tocando: a próxima abertura cria outra
        val dono = (pai?.context as? android.app.Activity)?.takeIf { viva(it) } ?: hospede?.get()?.takeIf { viva(it) }
        val nova = criar(dono ?: ctx)
        if (pai != null) {
            nova.alpha = alfa
            if (alfa == 0f) { nova.isFocusable = false; nova.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS }
            pai.addView(nova, pos.coerceIn(0, pai.childCount), lp)
        }
        tela?.aviso("O Android reiniciou o player; continuando de onde parou")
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
function quadro(){var f=document.getElementById('p');return f&&f.contentWindow}
function pausar(){try{quadro().postMessage('mpPausaOk','*')}catch(x){}try{player.pauseVideo()}catch(x){}}
function segurar(v){try{quadro().postMessage('mpSegurar:'+(v?1:0),'*')}catch(x){}}
window.addEventListener('message',function(e){try{var d=e.data;if(typeof d!=='string')return;
 if(d.indexOf('mpBloqueei:')===0)Android.log('segurei uma pausa que ninguém pediu · '+d.slice(11));
 else if(d.indexOf('mpPausaNativa:')===0){Android.log('vídeo pausou · '+d.slice(14));Android.pausaNativa(d.slice(14))}}catch(x){}});
function retomar(){try{player.playVideo()}catch(x){}}
function irPara(s){try{player.seekTo(s,true);player.playVideo()}catch(x){}}
function posicionar(s){try{player.seekTo(s,true)}catch(x){}}
function qualidade(q){try{var f=document.getElementById('p');if(f&&f.contentWindow)f.contentWindow.postMessage('mpQ:'+q,'*')}catch(x){}}
</script>
<script src="https://www.youtube.com/iframe_api"></script>
</body></html>
""".trimIndent()

    fun js(c: String) {
        if (c.startsWith("pausar")) pausaPedidaEm = System.currentTimeMillis()
        web?.evaluateJavascript(c, null)
    }

    /** Chamadas do player (vêm de outra thread: tudo é repassado para a principal). */
    private class Ponte {
        @JavascriptInterface fun pronto() { handler.post { YtMotor.pronto = true; tocarAtual(); aplicarQualidade(forcar = true); avisarSegurar() } }
        @JavascriptInterface fun estado(s: Int) { handler.post { aoMudarEstado(s) } }
        @JavascriptInterface fun erro(c: Int) { handler.post { aoErro(c) } }
        @JavascriptInterface fun taxa(t: Double) {
            handler.post {
                val v = t.toFloat()
                if (v > 0 && v != velocidade) { velocidade = v; prefs().edit().putFloat("yt_velocidade", v).apply(); tela?.atualizar() }
            }
        }
        @JavascriptInterface fun tempo(pos: Double, dur: Double) { handler.post { aoTempo(pos, dur) } }
        /** Avisos do player para o diagnóstico (ex.: uma pausa segurada). */
        @JavascriptInterface fun log(t: String) { handler.post { anotar(t.take(600)) } }
        /** O navegador pausou o vídeo por achar a página escondida (bloqueio, outra tela). */
        @JavascriptInterface fun pausaNativa(como: String) { handler.post { if (como.contains("hidden")) aoEsconderPagina("o Android escondeu a página") } }
        /** Qualidade que o player do YouTube está usando agora (vem de dentro do player). */
        @JavascriptInterface fun qualidade(q: String) { handler.post { qualidadeAtual = nomeQualidade(q); tela?.atualizar() } }
    }

    /** Resolução tocando agora (ex.: "720p"); null = ainda não se sabe. */
    var qualidadeAtual: String? = null
        private set
    private var qAplicada: String? = null

    private fun nomeQualidade(q: String) = when (q) {
        "tiny" -> "144p"; "small" -> "240p"; "medium" -> "360p"; "large" -> "480p"
        "hd720" -> "720p"; "hd1080" -> "1080p"; "hd1440" -> "1440p"; "hd2160" -> "2160p"; "highres" -> "4K"
        else -> null
    }

    /**
     * Qualidade das playlists (Ajustes / botão Qualidade) aplicada ao YouTube:
     * máxima, econômica (até 480p) ou economia máxima (a menor). No automático,
     * segue a rede (Wi-Fi / dados móveis).
     */
    /** Diz ao player se deve ignorar pausas que ninguém pediu (só com o 2º plano ligado). */
    fun avisarSegurar() = js("segurar(${fundo()})")

    fun aplicarQualidade(forcar: Boolean = false) {
        val ctx = app ?: return
        val q = when (Qualidade.efetiva(ctx)) { Qualidade.ECO -> "eco"; Qualidade.MIN -> "min"; else -> "max" }
        if (!forcar && q == qAplicada) return
        qAplicada = q
        js("qualidade('$q')")
    }

    // ---------------------------------------------------------------- reprodução

    /**
     * Abre [p] no vídeo [videoId] (ou de onde parou). Se já é o vídeo que está
     * carregado, não recomeça. Devolve false se a playlist estiver vazia.
     */
    fun abrir(ctx: Context, p: YtPlaylist, videoId: String?): Boolean {
        if (p.videos.isEmpty()) return false
        app = ctx.applicationContext
        val idAtual = atual?.id
        val mesmo = playlist?.id == p.id && web != null && idAtual != null && (videoId == null || videoId == idAtual)
        if (mesmo) {
            // mesmo vídeo já carregado: só atualiza a lista (pode ter mudado) sem recomeçar
            val i = p.videos.indexOfFirst { it.id == idAtual }
            if (i >= 0) { playlist = p; indice = i; return true }
        }
        guardar()
        pausarAoVoltar = false
        playlist = p
        val alvo = videoId?.let { id -> p.videos.firstOrNull { it.id == id } } ?: YtPlayerActivity.inicio(ctx, p)
        indice = p.videos.indexOf(alvo).coerceAtLeast(0)
        if (web != null) tocarAtual()
        return true
    }

    fun irPara(i: Int) {
        val p = playlist ?: return
        if (i !in p.videos.indices) return
        pausarAoVoltar = false
        if (i == indice) { js("retomar()"); return }
        guardar()
        indice = i
        tocarAtual()
    }

    private fun tocarAtual() {
        val ctx = app ?: return
        val p = playlist ?: return
        val v = atual ?: return
        erroCodigo = null
        // novo vídeo carregando: o estado do anterior (ex.: pausado) não vale mais
        estadoAtual = YtFundoDecisao.ESTADO_NAO_INICIADO
        terminouPlaylist = false
        tela?.erro(null)
        val e = Progresso.de(ctx, YouTube.chave(v.id))
        val dur = if (e.duracao > 0) e.duracao else v.duracao * 1000L
        val ini = if (!e.concluido && e.posicao > 5000 && (dur == 0L || e.posicao < dur * 95 / 100)) e.posicao / 1000 else 0
        posAtual = ini.toDouble(); durAtual = v.duracao.toDouble(); tiques = 0
        YouTube.marcarUltimo(ctx, p.id, v.id)
        // "Continuar assistindo" das Playlists (YouTube como curso)
        Progresso.ultimo(ctx, YtSite.SLUG, p.id, YouTube.chave(v.id))
        fimTratado = null
        tempoEm = System.currentTimeMillis()
        carregouEm = System.currentTimeMillis()
        anotar("carregando \"${v.titulo.take(40)}\" (${indice + 1} de ${p.videos.size})")
        if (pronto) js("carregar('${v.id}',$ini)")
        tela?.atualizar()
        notificar()
    }

    // ------------------------------------------------------------ manter tocando com a tela apagada

    /**
     * Com a tela apagada, o Android põe o processador e o Wi-Fi para dormir; a página do
     * YouTube (ao contrário do player do app) não pede para ficar acordada e o vídeo
     * para quando o que já estava carregado acaba. Enquanto o vídeo toca, o app segura
     * o processador e o Wi-Fi acordados (o mesmo que o player das playlists faz).
     */
    private var travaCpu: android.os.PowerManager.WakeLock? = null
    private var travaWifi: android.net.wifi.WifiManager.WifiLock? = null

    @Suppress("DEPRECATION")
    private fun manterAcordado(sim: Boolean) {
        val ctx = app ?: return
        // O motor da página (processo separado) perde a prioridade quando a página some
        // da tela — bloqueio, outra tela, 2º plano. No Android 14 ele é então congelado
        // (o vídeo pausa e fica "carregando" até a tela acender) ou encerrado por falta
        // de memória. Enquanto toca, a página mantém a prioridade mesmo fora da tela.
        if (android.os.Build.VERSION.SDK_INT >= 26) runCatching {
            web?.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, !sim)
        }
        runCatching {
            if (sim) {
                val cpu = travaCpu ?: (ctx.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager)
                    .newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "MeuPlayer:youtube").apply { setReferenceCounted(false) }
                    .also { travaCpu = it }
                cpu.acquire(4 * 60 * 60_000L)       // renovado a cada play; solta sozinho se algo der errado
                val wifi = travaWifi ?: (ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as? android.net.wifi.WifiManager)
                    ?.createWifiLock(if (android.os.Build.VERSION.SDK_INT >= 29) android.net.wifi.WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                        else android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF, "MeuPlayer:youtube")
                    ?.apply { setReferenceCounted(false) }?.also { travaWifi = it }
                if (wifi?.isHeld == false) wifi.acquire()
            } else {
                travaCpu?.takeIf { it.isHeld }?.release()
                travaWifi?.takeIf { it.isHeld }?.release()
            }
        }.onFailure { Registro.erro(ctx, "YouTube", "não consegui manter o celular acordado", it) }
    }

    /** Última pausa pedida pelo app (botão, notificação, fone, timer): o resto é pausa "sozinha". */
    private var pausaPedidaEm = 0L
    /** Última pausa que ninguém pediu (pode ter sido o bloqueio da tela). */
    private var pausaSozinhaEm = 0L
    /** Última atualização de tempo vinda da página (para notar um vídeo que acabou sem avisar). */
    private var tempoEm = 0L
    /** Vídeo cujo fim já foi tratado (evita pular dois de uma vez). */
    private var fimTratado: String? = null
    private var retomadasAuto = 0
    private var retomadasDesde = 0L

    private fun anotar(t: String) { app?.let { YtFundoLog.evento(it, t) } }

    private fun nomeEstado(s: Int) = when (s) {
        -1 -> "não iniciado"; 0 -> "terminou"; 1 -> "tocando"; 2 -> "pausado"; 3 -> "carregando"; 5 -> "na fila"; else -> "$s"
    }

    private fun aoMudarEstado(s: Int) {
        val agora = System.currentTimeMillis()
        // acordado tocando e também na troca de vídeo (fim → próximo carregando): só solta na pausa
        manterAcordado(s != 2)
        if (s == 1) vigiarTela()
        val sozinha = s == 2 && tocando && agora - pausaPedidaEm > 3000
        anotar("estado: ${nomeEstado(s)}" + (if (sozinha) " (ninguém pediu)" else "") +
            " · tela ${if (telaLigada()) "acesa" else "apagada"} · ${posAtual.toInt()}s de ${durAtual.toInt()}s")
        when (s) {
            1 -> if (pausarAoVoltar) { pausarAoVoltar = false; js("pausar()") } else {
                estadoAtual = s; tocando = true; js("taxa($velocidade)"); aplicarQualidade(forcar = true); avisarSegurar(); erroCodigo = null; tela?.erro(null) }
            2 -> {
                estadoAtual = s; tocando = false; guardar()
                if (sozinha) {
                    pausaSozinhaEm = agora
                    // pausou com a tela já apagada (ou apagando agora): foi o bloqueio, não você
                    if (!telaLigada() || agora - telaApagouEm < 1500) retomarSozinho("a página pausou ao bloquear a tela")
                }
            }
            0 -> { estadoAtual = s; tocando = false; tratarFim("o vídeo terminou") }
            // carregando (3) ou na fila (5): não muda [tocando] — o vídeo não foi pausado
            3 -> { estadoAtual = s }
            // vídeo seguinte só "na fila" (a página não deu o play sozinha): dá o play
            5 -> { estadoAtual = s; if (!pausarAoVoltar && agora - pausaPedidaEm > 3000) retomarSozinho("o próximo vídeo ficou parado na fila") }
        }
        notificar()
        tela?.atualizar()
    }

    /** Dá o play de novo (com trava contra repetir sem fim). */
    private fun retomarSozinho(motivo: String) {
        if (!fundo() && tela == null) return
        val agora = System.currentTimeMillis()
        if (agora - retomadasDesde > 10 * 60_000L) { retomadasDesde = agora; retomadasAuto = 0 }
        if (++retomadasAuto > 30) { if (retomadasAuto == 31) anotar("parei de retomar sozinho: muitas vezes em 10 min ($motivo)"); return }
        anotar("retomei: $motivo")
        js("retomar()")
    }

    /** Fim do vídeo (pelo aviso da página ou percebido pelo tempo): passa para o próximo, uma vez só. */
    private fun tratarFim(motivo: String) {
        val id = atual?.id ?: return
        if (fimTratado == id) return
        fimTratado = id
        anotar("fim: $motivo → próximo")
        aoTerminar()
    }

    /**
     * O Android marcou a página como escondida (tela bloqueada, outra tela por cima) e o
     * navegador pausou o vídeo. Com o 2º plano ligado, a página é dada como visível de
     * novo (onResume recalcula a visibilidade com os valores que o app fornece) e o
     * vídeo continua — com novas tentativas, porque o aviso pode chegar mais de uma vez.
     */
    private var recuperandoDesde = 0L

    fun aoEsconderPagina(motivo: String) {
        if (!fundo() || web == null || playlist == null || terminouPlaylist) return
        val agora = System.currentTimeMillis()
        if (agora - pausaPedidaEm < 4000) return            // a pausa foi pedida
        if (agora - recuperandoDesde < 5000) return          // já há uma recuperação em andamento
        recuperandoDesde = agora
        reafirmarVisivel()
        for (atraso in longArrayOf(250, 1500)) handler.postDelayed({
            if (estadoAtual != 1 && System.currentTimeMillis() - pausaPedidaEm > 4000 && fundo() && playlist != null) {
                reafirmarVisivel()
                retomarSozinho(motivo)
            }
        }, atraso)
    }

    /** Com o 2º plano ligado e um vídeo carregado, a página não deve ser dada como escondida. */
    fun manterVisivel() = fundo() && ativo()

    /** Página "visível" de novo para o navegador (sem mexer no que toca). */
    fun reafirmarVisivel() {
        if (!fundo()) return
        web?.let { w -> runCatching { w.onResume(); w.resumeTimers() } }
    }

    /** Uma tela do app parou (bloqueio, Início, outra tela): se ela mostrava a página, reafirma a visibilidade. */
    fun aoPararTela(a: android.app.Activity) {
        val w = web ?: return
        if (!fundo() || (w.context as? MutableContextWrapper)?.baseContext !== a) return
        reafirmarVisivel()
        handler.postDelayed({ reafirmarVisivel() }, 400)
        if (tocando) handler.postDelayed({ if (estadoAtual != 1) aoEsconderPagina("a tela do app parou") }, 900)
    }

    /** Quando a tela apagou pela última vez (bloqueio). */
    @Volatile private var telaApagouEm = 0L
    private var vigiaTela: android.content.BroadcastReceiver? = null

    private fun vigiarTela() {
        val ctx = app ?: return
        if (vigiaTela != null) return
        val r = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: Context, i: android.content.Intent) {
                if (i.action != android.content.Intent.ACTION_SCREEN_OFF) return
                val agora = System.currentTimeMillis()
                telaApagouEm = agora
                if (fundo()) web?.let { w ->
                    anotar("tela apagou · janela ${if (w.windowVisibility == View.VISIBLE) "visível" else "oculta"} · tocando=$tocando")
                    runCatching { w.onResume(); w.resumeTimers() }
                }
                if (!tocando && agora - pausaSozinhaEm < 3000) aoEsconderPagina("a página pausou ao bloquear a tela")
                // a página pausou um instante antes do aviso de tela apagada chegar: foi o bloqueio
                if (!tocando && estadoAtual == 2 && agora - pausaSozinhaEm < 1500) retomarSozinho("a página pausou ao bloquear a tela")
            }
        }
        runCatching {
            androidx.core.content.ContextCompat.registerReceiver(ctx, r, android.content.IntentFilter(android.content.Intent.ACTION_SCREEN_OFF),
                androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
            vigiaTela = r
        }
    }

    /**
     * Vigia (a cada segundo, fora da página): com a tela apagada a página às vezes não
     * avisa que o vídeo acabou, ou não dá o play no seguinte. Aqui isso é percebido e resolvido.
     */
    private fun vigiarReproducao() {
        val v = atual ?: return
        val agora = System.currentTimeMillis()
        // tocando, chegou ao fim e a página parou de mandar o tempo: acabou sem avisar
        if (estadoAtual == 1 && durAtual > 0 && posAtual >= durAtual - 1.5 && agora - tempoEm > 2500 && fimTratado != v.id)
            tratarFim("chegou ao fim sem aviso da página")
        // vídeo novo que não começou em 8 s (sem pausa pedida): dá o play
        if (carregouEm > 0 && agora - carregouEm in 8000..9000 && estadoAtual != 1 && estadoAtual != 2 && agora - pausaPedidaEm > 8000)
            retomarSozinho("o próximo vídeo não começou sozinho")
    }

    private var carregouEm = 0L

    private fun telaLigada() = runCatching {
        (app?.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager)?.isInteractive != false
    }.getOrDefault(true)

    private fun aoTempo(pos: Double, dur: Double) {
        if (pos <= 0 && dur <= 0) return
        val ctx = app ?: return
        if (pos != posAtual) tempoEm = System.currentTimeMillis()
        posAtual = pos
        if (dur > 0 && durAtual.toInt() != dur.toInt()) {
            durAtual = dur
            val p = playlist
            atual?.let { if (p != null) YouTube.anotarDuracao(ctx, p.id, it.id, dur.toInt()); it.duracao = dur.toInt() }
        }
        if (tocando && ++tiques % 5 == 0) guardar()
        if (fundo()) notificar(ligar = false)
    }

    fun guardar() {
        val ctx = app ?: return
        val v = atual ?: return
        if (durAtual <= 0 || posAtual <= 0) return
        val chave = YouTube.chave(v.id)
        val antes = Progresso.de(ctx, chave).concluido
        Progresso.posicao(ctx, chave, (posAtual * 1000).toLong(), (durAtual * 1000).toLong())
        if (!antes && Progresso.de(ctx, chave).concluido) tela?.atualizar()
    }

    private fun aoTerminar() {
        val ctx = app ?: return
        val v = atual ?: return
        Progresso.marcar(ctx, YouTube.chave(v.id), true)
        if (durAtual > 0) Progresso.posicao(ctx, YouTube.chave(v.id), (durAtual * 1000).toLong(), (durAtual * 1000).toLong())
        if (timerFimDoVideo) {
            timerFimDoVideo = false
            // parou de vez no fim do vídeo: solta o celular para dormir (o estado "terminou" o mantinha acordado)
            manterAcordado(false)
            tela?.aviso("Timer: pausado no fim do vídeo")
            tela?.atualizar()
            return
        }
        if (repetir == 1) { anotar("repetir este vídeo está ligado: recomeçando"); fimTratado = null; js("irPara(0)"); return }
        proximo(manual = false)
    }

    fun proximo(manual: Boolean) {
        val p = playlist ?: return
        val n = p.videos.size
        val prox = when {
            indice + 1 < n -> indice + 1
            repetir == 2 || manual -> 0
            else -> -1
        }
        if (prox < 0) {
            terminouPlaylist = true
            manterAcordado(false)       // nada mais vai tocar
            tela?.atualizar(); tela?.aviso("Fim da playlist")
            // fora da tela e sem mais nada para tocar: fecha tudo (some a notificação)
            if (tela == null) encerrar()
            return
        }
        guardar()
        indice = prox
        if (!manual) tela?.aviso("A seguir: ${atual?.titulo}")
        tocarAtual()
    }

    fun anterior() {
        guardar()
        if (posAtual > 5) js("irPara(0)") else { indice = (indice - 1).coerceAtLeast(0); tocarAtual() }
    }

    private fun aoErro(codigo: Int) {
        app?.let { Registro.erro(it, "YouTube", "erro $codigo do player em \"${atual?.titulo?.take(60) ?: "?"}\"") }
        guardar()
        erroCodigo = codigo
        tela?.erro(codigo)
        // vídeo parado no erro: não há o que tocar, então o celular pode dormir (antes ficava acordado até 4 h)
        manterAcordado(false)
    }

    // ---------------------------------------------------------------- ajustes

    fun definirVelocidade(v: Float) {
        velocidade = v
        prefs().edit().putFloat("yt_velocidade", v).apply()
        js("taxa($v)")
        notificar(ligar = false)
    }

    fun alternarRepetir(): Int {
        repetir = (repetir + 1) % 3
        prefs().edit().putInt("yt_repetir", repetir).apply()
        notificar(ligar = false)
        return repetir
    }

    /** -2 desliga · -1 fim deste vídeo · minutos. */
    fun definirTimer(v: Int) {
        when (v) {
            -2 -> { timerFim = 0; timerFimDoVideo = false }
            -1 -> { timerFim = 0; timerFimDoVideo = true }
            else -> { timerFimDoVideo = false; timerFim = System.currentTimeMillis() + v * 60_000L }
        }
    }

    private var voltasRelogio = 0
    private val relogio = object : Runnable {
        override fun run() {
            // mudou a rede (Wi-Fi ↔ dados) no modo automático: ajusta a qualidade
            // (confere a cada 10 s — perguntar a rede ao sistema todo segundo pesa)
            if (pronto && ++voltasRelogio % 10 == 0) aplicarQualidade()
            if (pronto) vigiarReproducao()
            if (timerFim > 0) {
                if (System.currentTimeMillis() >= timerFim) {
                    timerFim = 0
                    pausaPedidaEm = System.currentTimeMillis()
                    js("pausar()")
                    tela?.aviso("Timer: vídeo pausado")
                }
                tela?.atualizar()
            }
            handler.postDelayed(this, 1000)
        }
    }

    // ---------------------------------------------------------------- notificação

    /** Notificação e tela de bloqueio: acompanha vídeo, estado e posição. */
    fun notificar(ligar: Boolean = true) {
        val ctx = app ?: return
        if (!fundo()) { YtFundoService.parar(ctx); return }
        val p = playlist ?: return
        val v = atual ?: return
        // liga o serviço em foreground quando o vídeo deve continuar fora da tela,
        // mesmo antes do primeiro estado do IFrame (tocando ainda false)
        if (ligar && continuarEmFundo()) YtFundoService.ligar(ctx)
        YtFundoService.atualizar(v.id, v.titulo, "${indice + 1} de ${p.videos.size}  ·  ${p.nome}", tocando,
            (posAtual * 1000).toLong(), (if (durAtual > 0) durAtual else v.duracao.toDouble()).times(1000).toLong(),
            indice > 0, indice + 1 < p.videos.size || repetir == 2, velocidade)
    }

    private fun comando(a: String) {
        when (a) {
            YtFundoService.TOCAR -> { pausarAoVoltar = false; js("retomar()") }
            YtFundoService.PAUSAR -> { pausaPedidaEm = System.currentTimeMillis(); js("pausar()"); guardar() }
            YtFundoService.PROXIMO -> proximo(manual = true)
            YtFundoService.ANTERIOR -> anterior()
            YtFundoService.FECHAR -> { pausaPedidaEm = System.currentTimeMillis(); if (tela != null) { js("pausar()"); guardar() } else encerrar() }
            else -> if (a.startsWith(YtFundoService.IR_PARA)) a.removePrefix(YtFundoService.IR_PARA).toLongOrNull()?.let { s ->
                js(if (tocando) "irPara($s)" else "posicionar($s)")
                posAtual = s.toDouble()
            }
        }
    }

    /** Fecha tudo: guarda a posição, para o vídeo, tira a notificação e libera a página. */
    fun encerrar() {
        guardar()
        manterAcordado(false)
        handler.removeCallbacks(relogio)
        app?.let { YtFundoService.parar(it) }
        YtFundoService.comando = null
        web?.let { w ->
            (w.parent as? ViewGroup)?.removeView(w)
            runCatching { w.stopLoading(); w.loadUrl("about:blank"); w.destroy() }
        }
        web = null
        pronto = false
        tocando = false
        estadoAtual = YtFundoDecisao.ESTADO_NAO_INICIADO
        terminouPlaylist = false
        playlist = null
        qAplicada = null; qualidadeAtual = null
        timerFim = 0; timerFimDoVideo = false
        erroCodigo = null
        pausarAoVoltar = false
    }
}


/**
 * Caixa onde o vídeo do YouTube aparece (normal e em tela cheia). Com o 2º plano
 * ligado, não repassa ao vídeo os avisos de "escondido" que o Android manda ao
 * bloquear a tela ou sair (janela oculta, tela apagada, vista escondida).
 * Em tela cheia o vídeo não fica na página, e sim numa vista à parte do navegador;
 * sem esta caixa, bloquear a tela em tela cheia pausava o vídeo.
 */
class CaixaSempreVisivel(ctx: Context) : android.widget.FrameLayout(ctx) {
    private fun manter() = YtMotor.manterVisivel()
    override fun dispatchWindowVisibilityChanged(visibility: Int) =
        super.dispatchWindowVisibilityChanged(if (manter()) View.VISIBLE else visibility)
    override fun dispatchVisibilityChanged(changedView: View, visibility: Int) =
        super.dispatchVisibilityChanged(changedView, if (manter() && changedView !== this) View.VISIBLE else visibility)
    @Suppress("DEPRECATION")
    override fun dispatchDisplayHint(hint: Int) =
        super.dispatchDisplayHint(if (manter()) View.VISIBLE else hint)
}
