package com.meuapp.player

import android.content.Context
import android.util.Base64
import android.webkit.WebView
import org.json.JSONObject

/**
 * Visual do app na página de questões do Qconcursos (para responder, ver gabarito e comentários).
 * Não muda nada no site: só esconde o que está em volta das questões (cabeçalho, filtros,
 * propagandas) e põe as cores, as letras e os cartões do app por cima. Janelas do site
 * (login, avisos) e a troca de página continuam aparecendo.
 *
 * Se a página não tiver questões (div.js-question), nada é aplicado.
 * No menu ⋮ da página dá para voltar ao site completo.
 */
object QuestoesVisual {

    private var fontes: String? = null

    /** Figtree (letra do texto do app) embutida, para a página usar a mesma letra. */
    private fun fontes(ctx: Context): String = fontes ?: runCatching {
        fun b64(id: Int) = ctx.resources.openRawResource(id).use { Base64.encodeToString(it.readBytes(), Base64.NO_WRAP) }
        "@font-face{font-family:'MpFigtree';font-weight:400;src:url(data:font/ttf;base64,${b64(R.font.figtree_regular)}) format('truetype')}" +
            "@font-face{font-family:'MpFigtree';font-weight:700;src:url(data:font/ttf;base64,${b64(R.font.figtree_bold)}) format('truetype')}"
    }.getOrDefault("").also { fontes = it }

    private fun rgba(c: Int) = "rgba(${(c shr 16) and 0xFF},${(c shr 8) and 0xFF},${c and 0xFF},${"%.3f".format(java.util.Locale.US, ((c ushr 24) and 0xFF) / 255f)})"
    private fun comAlfa(c: Int, a: Int) = (c and 0x00FFFFFF) or (a shl 24)

    fun css(ctx: Context): String {
        val fundo = rgba(Ui.cor(ctx, R.color.mp_fundo) or 0xFF000000.toInt())
        val sup = rgba(App.brilho.superficieSolida or 0xFF000000.toInt())
        val texto = rgba(Ui.cor(ctx, R.color.mp_texto))
        val texto2 = rgba(Ui.cor(ctx, R.color.mp_texto2))
        val d = Ui.cor(ctx, R.color.mp_destaque)
        val dest = rgba(d)
        val dest30 = rgba(comAlfa(d, 0x4D))
        val destSuave = rgba(comAlfa(d, 0x26))
        val sobre = rgba(Ui.cor(ctx, R.color.mp_sobre_destaque))
        val linha = rgba(Ui.cor(ctx, R.color.mp_linha))
        val ok = rgba(Ui.cor(ctx, R.color.mp_ok))
        val okSuave = rgba(comAlfa(Ui.cor(ctx, R.color.mp_ok), 0x26))
        val erro = rgba(Ui.cor(ctx, R.color.mp_erro))
        val erroSuave = rgba(comAlfa(Ui.cor(ctx, R.color.mp_erro), 0x26))
        val q = "div.js-question"
        return fontes(ctx) + """
.mp-oculto{display:none!important}
html,body{background:$fundo!important;color:$texto!important}
body{padding:12px 12px 48px!important;margin:0!important;min-width:0!important}
.mp-trilho{background:transparent!important;margin:0!important;padding:0!important;max-width:none!important;width:auto!important;
  min-width:0!important;float:none!important;border:0!important;box-shadow:none!important;position:static!important;transform:none!important}
$q{background:$sup!important;color:$texto!important;border:2px solid $dest30!important;border-radius:20px!important;
  padding:14px 16px 12px!important;margin:0 0 12px!important;box-shadow:none!important;overflow:hidden!important}
$q,$q *{font-family:'MpFigtree',system-ui,Roboto,sans-serif!important}
$q *{color:$texto!important;background-color:transparent!important;border-color:$linha!important;box-shadow:none!important}
$q a{color:$dest!important;text-decoration:none!important}
$q .dropdown-menu,$q [class*="dropdown-menu"],$q [class*="popover"],$q [class*="tooltip"]{background-color:$sup!important;border:1px solid $linha!important;border-radius:12px!important}
$q .q-question-breadcrumb,$q .q-question-breadcrumb *,$q .q-question-info,$q .q-question-info *{color:$texto2!important;font-size:13px!important}
$q .q-question-info strong{font-weight:700!important}
$q .q-id a,$q .js-question-index{color:$dest!important;font-weight:700!important}
$q .q-question-enunciation,$q .q-question-enunciation *{font-size:16px!important;line-height:1.5!important}
$q img{max-width:100%!important;height:auto!important;background:#fff!important;border-radius:8px!important}
$q table{max-width:100%!important;display:block!important;overflow-x:auto!important}
$q label.js-choose-alternative{display:flex!important;align-items:flex-start!important;gap:10px!important;border-radius:14px!important;
  padding:9px 8px!important;margin:2px 0!important;cursor:pointer}
$q label.js-choose-alternative:has(input:checked){background-color:$destSuave!important}
$q .q-option-item{display:inline-flex!important;align-items:center!important;justify-content:center!important;min-width:28px!important;
  height:28px!important;border-radius:14px!important;border:2px solid $dest30!important;color:$dest!important;font-weight:700!important;flex:none!important}
$q label.js-choose-alternative:has(input:checked) .q-option-item{background-color:$dest!important;border-color:$dest!important;color:$sobre!important}
$q .js-alternative-content,$q .js-alternative-content *{font-size:15px!important;line-height:1.45!important}
$q button,$q .btn{border-radius:22px!important}
$q .js-answer-btn{background-color:$dest!important;color:$sobre!important;border:0!important;padding:10px 22px!important;font-weight:700!important}
$q .js-answer-btn *{color:$sobre!important}
$q .js-answer-btn[disabled],$q .js-answer-btn.disabled{opacity:.45!important}
$q .js-response-correct{background-color:$okSuave!important;border-radius:14px!important}
$q .js-response-wrong{background-color:$erroSuave!important;border-radius:14px!important}
$q .js-response-correct,$q .js-response-correct *{color:$ok!important}
$q .js-response-wrong,$q .js-response-wrong *{color:$erro!important}
"""
    }

    /** Esconde o que está em volta das questões e põe o estilo. Devolve "ok", "ja" ou "sem". */
    private const val JS = """(function(css){
var q=document.querySelectorAll('div.js-question');
if(!q.length)return 'sem';
var st=document.getElementById('mp-visual-css');
if(st&&document.querySelector('.mp-trilho'))return 'ja';
if(!st){st=document.createElement('style');st.id='mp-visual-css';(document.head||document.documentElement).appendChild(st);}
st.textContent=css;
function anc(a,b){var s=[];for(var x=a;x;x=x.parentElement)s.push(x);for(var y=b;y;y=y.parentElement)if(s.indexOf(y)>=0)return y;return document.body;}
var c=q[0].parentElement;for(var i=1;i<q.length;i++)c=anc(c,q[i]);
var guarda=/modal|dialog|popup|toast|swal|alert|notif|paginat|pager|tooltip|dropdown|overlay|backdrop|loading|spinner/i;
function manter(el){
 if(/^(SCRIPT|STYLE|LINK|META|NOSCRIPT|TEMPLATE|HEAD)$/.test(el.tagName))return true;
 if(el.getAttribute('role')==='dialog'||el.getAttribute('aria-modal')==='true')return true;
 var n=(el.id||'')+' '+(typeof el.className==='string'?el.className:'');
 if(guarda.test(n))return true;
 if(el.querySelector&&el.querySelector('div.js-question,a[href*="page="],.pagination,[class*="paginat"]'))return true;
 return false;}
for(var n=c;n&&n!==document.documentElement;n=n.parentElement){
 var p=n.parentElement;if(!p)break;
 for(var j=0;j<p.children.length;j++){var s=p.children[j];if(s!==n&&!manter(s))s.classList.add('mp-oculto');}
 if(n!==document.body)n.classList.add('mp-trilho');}
for(var k=0;k<c.children.length;k++){var f=c.children[k];if(!manter(f))f.classList.add('mp-oculto');}
if(!window.__mpVisualOuvindo){window.__mpVisualOuvindo=true;
 var de=function(){setTimeout(function(){try{window.__mpVisualAplicar&&window.__mpVisualAplicar();}catch(e){}},300);};
 document.addEventListener('turbolinks:load',de);document.addEventListener('turbo:load',de);}
return 'ok';})"""

    fun aplicar(web: WebView, ctx: Context, aoFim: ((String) -> Unit)? = null) {
        val arg = JSONObject.quote(css(ctx))
        // guarda a função na página, para aplicar de novo quando o site trocar de página sem recarregar
        val js = "window.__mpVisualAplicar=function(){return $JS($arg);};window.__mpVisualAplicar();"
        web.evaluateJavascript(js) { r -> aoFim?.invoke(r?.trim('"') ?: "") }
    }
}
