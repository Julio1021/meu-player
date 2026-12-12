package com.meuapp.player

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.LinearProgressIndicator
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/**
 * Questões do Qconcursos: filtros salvos (ex.: "Direito Administrativo – Cespe") que abrem
 * a página de questões do site dentro do app, com o login do próprio site.
 *
 * Tudo aqui é separado do resto do app: não usa a aba Site, os cursos, o player nem os
 * downloads. Os filtros ficam nas preferências "questoes".
 */
object Questoes {
    /** Página de questões do site, onde se monta o filtro. */
    const val INICIO = "https://www.qconcursos.com/questoes-de-concursos/questoes"

    class Filtro(val id: String, val nome: String, val url: String, val ultima: String?,
                 val quando: Long, val total: String?)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("questoes", Context.MODE_PRIVATE)

    private fun ler(ctx: Context): JSONArray =
        runCatching { JSONArray(prefs(ctx).getString("filtros", "[]")) }.getOrElse { JSONArray() }

    private fun gravar(ctx: Context, a: JSONArray) = prefs(ctx).edit().putString("filtros", a.toString()).apply()

    fun lista(ctx: Context): List<Filtro> {
        val a = ler(ctx)
        return (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val url = o.optString("url").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            Filtro(o.optString("id").ifBlank { "f$i" }, o.optString("nome").ifBlank { "Filtro ${i + 1}" }, url,
                o.optString("ultima").takeIf { it.isNotBlank() }, o.optLong("quando"),
                o.optString("total").takeIf { it.isNotBlank() })
        }
    }

    fun de(ctx: Context, id: String?) = id?.let { i -> lista(ctx).firstOrNull { it.id == i } }

    /** Mesmo endereço (sem a página e o "#")? Para não salvar o mesmo filtro duas vezes. */
    fun mesmoFiltro(a: String, b: String) = chave(a) == chave(b)

    private fun chave(u: String): String {
        val sem = u.substringBefore('#').trimEnd('/')
        val base = sem.substringBefore('?')
        val q = sem.substringAfter('?', "").split('&').filter { it.isNotBlank() && !it.startsWith("page=") }.sorted()
        return base + "?" + q.joinToString("&")
    }

    /** O endereço do filtro sem a página (?page=N) e sem o "#": abre do começo. */
    fun semPagina(url: String) = url.substringBefore('#')
        .replace(Regex("([?&])page=\\d+(&|$)")) { m -> if (m.groupValues[2] == "&") m.groupValues[1] else "" }
        .trimEnd('?', '&')

    /** Página do Qconcursos (qualquer parte do site). */
    fun ehQconcursos(url: String?) = runCatching { Uri.parse(url ?: "").host.orEmpty() }.getOrDefault("")
        .let { it == "qconcursos.com" || it.endsWith(".qconcursos.com") }

    /** Parece uma página de questões (com ou sem filtro)? */
    fun ehPaginaDeQuestoes(url: String?) = ehQconcursos(url) && (url ?: "").contains("/questoes", ignoreCase = true)

    fun adicionar(ctx: Context, nome: String, url: String): String {
        val a = ler(ctx)
        val id = "f" + System.currentTimeMillis()
        a.put(JSONObject().put("id", id).put("nome", nome.trim()).put("url", url).put("quando", 0L))
        gravar(ctx, a)
        return id
    }

    private fun alterar(ctx: Context, id: String, mudar: (JSONObject) -> Unit) {
        val a = ler(ctx)
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            if (o.optString("id") == id) { mudar(o); gravar(ctx, a); return }
        }
    }

    fun renomear(ctx: Context, id: String, nome: String) = alterar(ctx, id) { it.put("nome", nome.trim()) }

    /** Onde parou (para continuar da mesma página) e quando abriu por último. */
    fun marcarVisita(ctx: Context, id: String, ultima: String?) = alterar(ctx, id) {
        it.put("quando", System.currentTimeMillis())
        if (ultima != null) it.put("ultima", ultima) else it.remove("ultima")
    }

    fun definirTotal(ctx: Context, id: String, total: String) = alterar(ctx, id) { it.put("total", total) }

    fun apagar(ctx: Context, id: String) {
        val a = ler(ctx); val n = JSONArray()
        for (i in 0 until a.length()) a.optJSONObject(i)?.let { if (it.optString("id") != id) n.put(it) }
        gravar(ctx, n)
    }

    fun mover(ctx: Context, id: String, delta: Int) {
        val itens = ler(ctx).let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }.toMutableList()
        val i = itens.indexOfFirst { it.optString("id") == id }
        val j = i + delta
        if (i < 0 || j !in itens.indices) return
        val t = itens[i]; itens[i] = itens[j]; itens[j] = t
        gravar(ctx, JSONArray().apply { itens.forEach { put(it) } })
    }

    /** Tenta achar na página o total de questões do filtro (ex.: "1.234 questões"). */
    const val JS_TOTAL = """(function(){try{
var t=(document.body&&document.body.innerText)||'';
var m=t.match(/(\d{1,3}(?:[.\s]\d{3})+|\d+)\s+quest(?:ões|oes|ão|ao)\b/i);
return m?m[1].replace(/\s/g,'.'):'';
}catch(e){return ''}})()"""

    /**
     * Investigação da página de questões: estrutura, blocos de questão, pedidos que a página
     * fez e dados embutidos. Não lê cookies, senhas nem o conteúdo de campos ocultos.
     */
    const val JS_INVESTIGAR = """(function(){
var R={};
try{R.url=location.href;R.titulo=document.title;}catch(e){}
function curto(s,n){s=String(s||'');return s.length>n?s.slice(0,n)+'…['+s.length+' car.]':s;}
function limpo(el){try{var c=el.cloneNode(true);
c.querySelectorAll('input[type=hidden],input[type=password],script,style,svg').forEach(function(x){x.remove();});
c.querySelectorAll('[value]').forEach(function(x){if(x.type!=='radio'&&x.type!=='checkbox')x.setAttribute('value','…');});
return c.outerHTML.replace(/\s{2,}/g,' ');}catch(e){return 'erro: '+e;}}
try{
var sel=['[data-question-id]','[data-question]','.q-question-item','.js-question-item','.question-item','[id^=question]','article[class*=question]','div[class*=question-item]','[class*=QuestionItem]','[class*=question-card]'];
R.seletores={};sel.forEach(function(s){try{R.seletores[s]=document.querySelectorAll(s).length;}catch(e){R.seletores[s]='erro';}});
var achado=null,usado='';for(var i=0;i<sel.length&&!achado;i++){try{var el=document.querySelector(sel[i]);if(el){achado=el;usado=sel[i];}}catch(e){}}
if(!achado){var l=document.querySelectorAll('[class*=question],[class*=questao],[class*=Question]');
for(var j=0;j<l.length;j++){if((l[j].innerText||'').length>150){achado=l[j];usado='[class*=question] (texto longo)';break;}}}
R.bloco_seletor=usado;R.bloco_html=achado?curto(limpo(achado),9000):'';
R.bloco_texto=achado?curto(achado.innerText,1500):'';
}catch(e){R.erro_bloco=String(e);}
try{var cont={};document.querySelectorAll('[class]').forEach(function(el){String(el.className&&el.className.baseVal!==undefined?el.className.baseVal:el.className).split(/\s+/).forEach(function(c){if(/quest|altern|answer|respo|option|filtr|filter|pagin|coment|gabar|resolv|correct|wrong/i.test(c))cont[c]=(cont[c]||0)+1;});});
R.classes=Object.keys(cont).sort(function(a,b){return cont[b]-cont[a];}).slice(0,70).map(function(k){return k+' ×'+cont[k];});}catch(e){}
try{R.formularios=[].slice.call(document.forms).slice(0,15).map(function(f){return (f.method||'get').toUpperCase()+' '+(f.getAttribute('action')||'(sem action)')+' · campos: '+[].slice.call(f.elements).filter(function(x){return x.name&&x.type!=='hidden'&&x.type!=='password';}).map(function(x){return x.name+'('+x.type+')';}).slice(0,20).join(', ');});}catch(e){}
try{R.pedidos=performance.getEntriesByType('resource').filter(function(r){return r.initiatorType==='xmlhttprequest'||r.initiatorType==='fetch'||/json|api|graphql|\.data/i.test(r.name);}).map(function(r){return r.initiatorType+' '+curto(r.name,260);}).slice(-80);}catch(e){}
try{R.links_paginas=[].slice.call(document.querySelectorAll('a[href*="page="],a[rel=next],a[rel=prev]')).slice(0,12).map(function(a){return curto(a.getAttribute('href'),200);});}catch(e){}
try{R.links_questao=[].slice.call(document.querySelectorAll('a[href*="/questoes/"]')).slice(0,12).map(function(a){return curto(a.getAttribute('href'),200)+' · '+curto((a.innerText||'').trim(),60);});}catch(e){}
try{R.scripts=[].slice.call(document.scripts).map(function(s){return s.src?('src '+curto(s.src,200)):(s.type||'inline')+' '+s.text.length+' car.: '+curto(s.text.replace(/\s+/g,' '),300);}).filter(function(x){return /src |quest|__|json|state|props|data/i.test(x);}).slice(0,30);}catch(e){}
try{var g=['__NEXT_DATA__','__NUXT__','__INITIAL_STATE__','__APOLLO_STATE__','__remixContext','__reactRouterContext','gon','App','dataLayer'];
R.globais={};g.forEach(function(k){try{if(window[k]!==undefined){var v=window[k];var s='';try{s=JSON.stringify(v);}catch(e){s=String(v);}R.globais[k]=curto(s,600);}}catch(e){}});}catch(e){}
try{R.meta=[].slice.call(document.querySelectorAll('meta[name],meta[property]')).filter(function(m){return !/csrf|token/i.test(m.getAttribute('name')||'');}).slice(0,20).map(function(m){return (m.getAttribute('name')||m.getAttribute('property'))+' = '+curto(m.getAttribute('content'),120);});}catch(e){}
try{var t=(document.body&&document.body.innerText)||'';var m=t.match(/.{0,60}\d+\s+quest(?:ões|ão)\b.{0,60}/i);R.total_texto=m?m[0]:'';R.tamanho_texto=t.length;}catch(e){}
try{R.iframes=[].slice.call(document.querySelectorAll('iframe')).map(function(f){return curto(f.src,160);}).slice(0,8);}catch(e){}
return JSON.stringify(R);
})()"""

    /** Monta o relatório legível a partir do que a página devolveu. */
    fun relatorio(ctx: Context, nome: String?, resultado: String?): String {
        val sb = StringBuilder("INVESTIGAÇÃO DAS QUESTÕES (Qconcursos)\n")
        sb.append("Meu Player ").append(versaoApp(ctx)).append(" · ").append(java.util.Date()).append('\n')
        if (nome != null) sb.append("Filtro: ").append(nome).append('\n')
        val o = runCatching {
            val txt = JSONTokener(resultado ?: "").nextValue() as? String ?: error("resposta vazia da página")
            JSONObject(txt)
        }.getOrElse { e -> sb.append("\n✗ Não consegui ler a página: ").append(e.message).append('\n'); return sb.toString() }
        fun linha(t: String, v: String?) { if (!v.isNullOrBlank()) sb.append(t).append(": ").append(v).append('\n') }
        fun lista(titulo: String, a: JSONArray?) {
            sb.append("\n── ").append(titulo).append(" ──\n")
            if (a == null || a.length() == 0) { sb.append("(nenhum)\n"); return }
            for (i in 0 until a.length()) sb.append("  • ").append(a.optString(i)).append('\n')
        }
        fun mapa(titulo: String, m: JSONObject?) {
            sb.append("\n── ").append(titulo).append(" ──\n")
            if (m == null || m.length() == 0) { sb.append("(nenhum)\n"); return }
            m.keys().forEach { k -> sb.append("  ").append(k).append(" = ").append(m.optString(k)).append('\n') }
        }
        linha("Página", o.optString("url"))
        linha("Título", o.optString("titulo"))
        linha("Total na página", o.optString("total_texto"))
        linha("Tamanho do texto da página", o.optString("tamanho_texto"))
        mapa("Quantos elementos por seletor", o.optJSONObject("seletores"))
        sb.append("\n── Primeira questão (").append(o.optString("bloco_seletor").ifBlank { "não achei" }).append(") ──\n")
        sb.append("Texto:\n").append(o.optString("bloco_texto").ifBlank { "(vazio)" }).append("\n\nHTML:\n")
            .append(o.optString("bloco_html").ifBlank { "(vazio)" }).append('\n')
        lista("Classes ligadas a questões", o.optJSONArray("classes"))
        lista("Formulários", o.optJSONArray("formularios"))
        lista("Pedidos que a página fez (fetch/XHR/JSON)", o.optJSONArray("pedidos"))
        lista("Links de páginas", o.optJSONArray("links_paginas"))
        lista("Links de questões", o.optJSONArray("links_questao"))
        lista("Scripts", o.optJSONArray("scripts"))
        mapa("Dados globais da página", o.optJSONObject("globais"))
        lista("Meta", o.optJSONArray("meta"))
        lista("Iframes", o.optJSONArray("iframes"))
        linha("\nErro", o.optString("erro_bloco"))
        sb.append("\n(Não inclui cookies, senhas nem campos ocultos.)\n")
        return sb.toString()
    }

    fun abrirInvestigacao(ctx: Context, texto: String) {
        Investigacao.relatorio = texto
        Investigacao.encontrados = emptyList()
        Investigacao.mp4s = emptyList()
        Investigacao.pedido = null
        ctx.startActivity(Intent(ctx, InvestigacaoActivity::class.java))
    }
}

/** Aba Questões: a lista dos filtros salvos, no visual das Playlists. */
class QuestoesActivity : AppCompatActivity() {

    private lateinit var barra: BarraNavegacao
    private lateinit var rolagem: ScrollView
    private lateinit var corpo: LinearLayout

    private fun dp(v: Int) = Ui.dp(this, v.toFloat())
    private fun cor(id: Int) = Ui.cor(this, id)
    private fun ripple() = TypedValue().let { tv -> theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true); getDrawable(tv.resourceId) }
    private fun semBorda() = TypedValue().let { tv -> theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true); getDrawable(tv.resourceId) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val raiz = FrameLayout(this).apply { setBackgroundColor(cor(R.color.mp_fundo)) }
        corpo = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(60))
        }
        rolagem = ScrollView(this).apply { addView(corpo) }
        Ui.margensDoSistema(rolagem, topo = true, baixo = true)
        raiz.addView(rolagem, FrameLayout.LayoutParams(-1, -1))
        setContentView(raiz)
        // como as telas internas: só a alça (a barra de baixo do Android tem no máximo 5 botões)
        barra = BarraNavegacao(this, raiz, R.id.nav_playlists, soAlca = true, principal = false)
        rolagem.setOnScrollChangeListener { _, _, y, _, oy -> barra.rolou(y - oy) }
    }

    override fun onResume() {
        super.onResume()
        if (::barra.isInitialized) barra.aoVoltar()
        montar()
    }

    private fun montar() {
        corpo.removeAllViews()
        val cab = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        cab.addView(ImageButton(this).apply {
            setImageResource(R.drawable.ms_voltar)
            imageTintList = ColorStateList.valueOf(cor(R.color.mp_texto))
            background = semBorda()
            contentDescription = "Voltar"
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(dp(44), dp(44)).apply { leftMargin = -dp(8) })
        cab.addView(Ui.texto(this, "Questões", 28f, R.color.mp_texto, true), LinearLayout.LayoutParams(0, -2, 1f))
        cab.addView(ImageButton(this).apply {
            setImageResource(R.drawable.ms_adicionar)
            imageTintList = ColorStateList.valueOf(cor(R.color.mp_destaque))
            background = semBorda()
            contentDescription = "Novo filtro"
            setOnClickListener { novoFiltro() }
        }, LinearLayout.LayoutParams(dp(44), dp(44)))
        corpo.addView(cab)
        corpo.addView(Ui.texto(this, "Qconcursos · seus filtros salvos", 13f, R.color.mp_texto2).apply {
            setPadding(dp(2), 0, 0, dp(14))
        })

        val filtros = Questoes.lista(this)
        if (filtros.isEmpty()) { vazio(); return }

        corpo.addView(Ui.rotulo(this, "Filtros").apply { setPadding(dp(4), 0, 0, dp(8)) })
        filtros.forEachIndexed { i, f ->
            corpo.addView(cartao(f, i + 1, i, filtros.size), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        }
        corpo.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Novo filtro"; isAllCaps = false
            setIconResource(R.drawable.ms_adicionar)
            setOnClickListener { novoFiltro() }
        }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(6); gravity = Gravity.CENTER_HORIZONTAL })
    }

    private fun vazio() {
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.cartao(this@QuestoesActivity, 20f)
            setPadding(dp(18), dp(18), dp(18), dp(18))
        }
        c.addView(Ui.texto(this, "Nenhum filtro ainda", 17f, R.color.mp_texto, true))
        c.addView(Ui.texto(this, "Toque em \"Montar um filtro\", escolha no site a disciplina, a banca, o ano e o que mais quiser, " +
            "e depois toque na estrela lá em cima para salvar. O filtro aparece aqui.", 13.5f, R.color.mp_texto2).apply {
            setPadding(0, dp(6), 0, dp(12)); setLineSpacing(0f, 1.15f)
        })
        c.addView(MaterialButton(this).apply {
            text = "Montar um filtro"; isAllCaps = false
            setOnClickListener { novoFiltro() }
        })
        corpo.addView(c, LinearLayout.LayoutParams(-1, -2))
    }

    private fun quando(t: Long): String {
        if (t <= 0) return "ainda não aberto"
        val min = (System.currentTimeMillis() - t) / 60_000
        return when {
            min < 1 -> "aberto agora"
            min < 60 -> "aberto há $min min"
            min < 24 * 60 -> "aberto há ${min / 60} h"
            min < 48 * 60 -> "aberto ontem"
            else -> "aberto há ${min / (24 * 60)} dias"
        }
    }

    private fun cartao(f: Questoes.Filtro, n: Int, pos: Int, total: Int): View {
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = Ui.cartao(this@QuestoesActivity, 20f).apply { Ui.contornoLista(this@QuestoesActivity, this, false) }
            setPadding(dp(14), dp(14), dp(14), dp(14))
            isClickable = true
            foreground = ripple()
            contentDescription = "${f.nome}. Toque para abrir as questões"
            setOnClickListener { abrirLista(f) }
            setOnLongClickListener { performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS); opcoes(f, pos, total); true }
        }
        Ui.afundar(c)
        val anel = FrameLayout(this).apply { background = Ui.fundo(cor(R.color.mp_destaque_suave), dp(23).toFloat()) }
        anel.addView(Ui.texto(this, "$n", 15f, R.color.mp_destaque, true).apply { gravity = Gravity.CENTER },
            FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        c.addView(anel, LinearLayout.LayoutParams(dp(46), dp(46)))
        val t = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, 0, 0) }
        t.addView(Ui.texto(this, f.nome, 16f, R.color.mp_texto, true).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END })
        val meta = listOfNotNull(f.total?.let { "$it questões" }, quando(f.quando),
            if ((f.ultima ?: "").contains("page=")) "no site, de onde parou" else null)
            .joinToString("  ·  ")
        t.addView(Ui.texto(this, meta, 13f, R.color.mp_texto2).apply { setPadding(0, dp(3), 0, 0) })
        c.addView(t, LinearLayout.LayoutParams(0, -2, 1f))
        c.addView(ImageView(this).apply {
            setImageResource(R.drawable.ms_mais_opcoes); imageTintList = ColorStateList.valueOf(cor(R.color.mp_texto2))
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = semBorda()
            contentDescription = "Opções de ${f.nome}"
            setOnClickListener { opcoes(f, pos, total) }
        }, LinearLayout.LayoutParams(dp(40), dp(40)).apply { leftMargin = dp(2); rightMargin = -dp(8) })
        return c
    }

    private fun opcoes(f: Questoes.Filtro, pos: Int, total: Int) {
        val itens = ArrayList<Pair<String, () -> Unit>>()
        itens += "Abrir no site (de onde parou)" to { abrir(f, doComeco = false) }
        itens += "Abrir no site do começo" to { abrir(f, doComeco = true) }
        itens += "Renomear" to { renomear(f) }
        if (pos > 0) itens += "Mover para cima" to { Questoes.mover(this, f.id, -1); montar() }
        if (pos < total - 1) itens += "Mover para baixo" to { Questoes.mover(this, f.id, 1); montar() }
        itens += "Apagar" to {
            MaterialAlertDialogBuilder(this).setTitle("Apagar \"${f.nome}\"?")
                .setMessage("Só some daqui do app. Nada muda no site do Qconcursos.")
                .setPositiveButton("Apagar") { _, _ -> Questoes.apagar(this, f.id); QuestoesLeitura.apagarCache(this, f.id); montar() }
                .setNegativeButton("Cancelar", null).show()
        }
        MaterialAlertDialogBuilder(this).setTitle(f.nome)
            .setItems(itens.map { it.first }.toTypedArray()) { _, i -> itens[i].second() }
            .show()
    }

    private fun renomear(f: Questoes.Filtro) {
        val campo = EditText(this).apply { setText(f.nome); setSelection(text.length); setSingleLine() }
        val caixa = FrameLayout(this).apply { setPadding(dp(22), dp(8), dp(22), 0); addView(campo) }
        MaterialAlertDialogBuilder(this).setTitle("Nome do filtro").setView(caixa)
            .setPositiveButton("Salvar") { _, _ -> campo.text.toString().trim().takeIf { it.isNotEmpty() }?.let { Questoes.renomear(this, f.id, it); montar() } }
            .setNegativeButton("Cancelar", null).show()
    }

    private fun novoFiltro() {
        startActivity(Intent(this, QuestoesPaginaActivity::class.java).putExtra("url", Questoes.INICIO))
    }

    /** Toque no cartão: as questões no visual do app (QuestoesLista.kt). */
    private fun abrirLista(f: Questoes.Filtro) {
        startActivity(Intent(this, QuestoesListaActivity::class.java).putExtra("filtro", f.id))
    }

    private fun abrir(f: Questoes.Filtro, doComeco: Boolean) {
        startActivity(Intent(this, QuestoesPaginaActivity::class.java)
            .putExtra("filtro", f.id)
            .putExtra("visual", true)
            .putExtra("url", if (doComeco) f.url else f.ultima ?: f.url))
    }
}

/**
 * As questões abertas dentro do app: a página do próprio Qconcursos, com o login do site.
 * Estrela: salva o filtro que está na tela. Menu: investigar a página, atualizar, abrir fora.
 */
class QuestoesPaginaActivity : AppCompatActivity() {

    private lateinit var web: WebView
    private lateinit var carga: LinearProgressIndicator
    private lateinit var tituloTx: TextView
    private var filtroId: String? = null
    private var investigarAoCarregar = false
    private var investigando = false
    /** Visual do app por cima da página (QuestoesVisual.kt). Só quando aberto de um filtro ou questão. */
    private var visual = false

    private fun dp(v: Int) = Ui.dp(this, v.toFloat())
    private fun cor(id: Int) = Ui.cor(this, id)
    private fun semBorda() = TypedValue().let { tv -> theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true); getDrawable(tv.resourceId) }

    private fun botao(icone: Int, desc: String, corId: Int = R.color.mp_texto, aoTocar: () -> Unit) = ImageButton(this).apply {
        setImageResource(icone)
        imageTintList = ColorStateList.valueOf(cor(corId))
        background = semBorda()
        contentDescription = desc
        setOnClickListener { aoTocar() }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        filtroId = intent.getStringExtra("filtro")
        investigarAoCarregar = intent.getBooleanExtra("investigar", false)
        visual = intent.getBooleanExtra("visual", false) && !investigarAoCarregar
        val url = intent.getStringExtra("url")?.takeIf { it.startsWith("https://") } ?: Questoes.INICIO

        val raiz = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(cor(R.color.mp_fundo)) }
        Ui.margensDoSistema(raiz, topo = true, baixo = true)
        val topo = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(2), dp(4), dp(2))
        }
        topo.addView(botao(R.drawable.ms_voltar, "Voltar") { finish() }, LinearLayout.LayoutParams(dp(44), dp(44)))
        tituloTx = Ui.texto(this, Questoes.de(this, filtroId)?.nome ?: "Montar filtro", 17f, R.color.mp_texto, true).apply {
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPadding(dp(4), 0, dp(4), 0)
        }
        topo.addView(tituloTx, LinearLayout.LayoutParams(0, -2, 1f))
        topo.addView(botao(R.drawable.ms_estrela_vazia, "Salvar este filtro", R.color.mp_destaque) { salvarFiltro() }, LinearLayout.LayoutParams(dp(44), dp(44)))
        topo.addView(botao(R.drawable.ms_mais_opcoes, "Mais opções") { menu() }, LinearLayout.LayoutParams(dp(44), dp(44)))
        raiz.addView(topo, LinearLayout.LayoutParams(-1, -2))
        carga = LinearProgressIndicator(this).apply { isIndeterminate = true; visibility = View.GONE }
        raiz.addView(carga, LinearLayout.LayoutParams(-1, dp(3)))

        web = WebView(this)
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            loadWithOverviewMode = true
            useWideViewPort = true
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
        }
        CookieManager.getInstance().apply { setAcceptCookie(true); setAcceptThirdPartyCookies(web, true) }
        web.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, p: Int) { carga.visibility = if (p in 1..99) View.VISIBLE else View.GONE }
        }
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, req: WebResourceRequest?): Boolean {
                val u = req?.url ?: return false
                val esquema = u.scheme.orEmpty()
                if (esquema == "https" || esquema == "http") return false
                // links que não são de página (mailto:, intent:): abrem fora, se houver app
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, u)) }
                return true
            }
            override fun onPageStarted(view: WebView?, u: String?, favicon: Bitmap?) { carga.visibility = View.VISIBLE }
            // o site troca de página sem recarregar (turbolinks): aplica o visual de novo
            override fun doUpdateVisitedHistory(view: WebView?, u: String?, isReload: Boolean) {
                if (visual) web.postDelayed({ aplicarVisual(web.url) }, 800)
            }
            override fun onPageFinished(view: WebView?, u: String?) {
                carga.visibility = View.GONE
                lerTotal(u)
                aplicarVisual(u)
                if (investigarAoCarregar) { investigarAoCarregar = false; web.postDelayed({ investigar() }, 2500) }
            }
        }
        raiz.addView(web, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(raiz)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { if (web.canGoBack()) web.goBack() else finish() }
        })

        if (savedInstanceState != null) web.restoreState(savedInstanceState)
        if (web.url == null) web.loadUrl(url)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (::web.isInitialized) web.saveState(outState)
    }

    override fun onPause() {
        super.onPause()
        // guarda onde parou (mesmo filtro, outra página) e o login do site
        filtroId?.let { id ->
            val f = Questoes.de(this, id)
            val atual = web.url
            if (f != null) Questoes.marcarVisita(this, id, atual?.takeIf { Questoes.ehPaginaDeQuestoes(it) && Questoes.mesmoFiltro(it, f.url) })
        }
        CookieManager.getInstance().flush()
    }

    override fun onDestroy() {
        if (::web.isInitialized) runCatching { (web.parent as? android.view.ViewGroup)?.removeView(web); web.destroy() }
        super.onDestroy()
    }

    private fun aplicarVisual(u: String?) {
        if (!visual || isFinishing || isDestroyed || !Questoes.ehPaginaDeQuestoes(u)) return
        QuestoesVisual.aplicar(web, this) { r ->
            // a página pode ainda estar montando as questões: tenta mais uma vez
            if (r == "sem" && visual && !isDestroyed) web.postDelayed({ if (visual && !isDestroyed) QuestoesVisual.aplicar(web, this) }, 1500)
        }
    }

    /** Total de questões do filtro, se a página mostrar (só para o cartão da lista). */
    private fun lerTotal(u: String?) {
        val id = filtroId ?: return
        val f = Questoes.de(this, id) ?: return
        if (u == null || !Questoes.mesmoFiltro(u, f.url)) return
        web.evaluateJavascript(Questoes.JS_TOTAL) { r ->
            val t = runCatching { JSONTokener(r ?: "").nextValue() as? String }.getOrNull()
            if (!t.isNullOrBlank()) Questoes.definirTotal(this, id, t)
        }
    }

    private fun salvarFiltro() {
        val url = web.url
        if (url.isNullOrBlank() || !Questoes.ehQconcursos(url)) {
            Ui.aviso(this, "Abra uma página de questões do Qconcursos para salvar o filtro"); return
        }
        Questoes.lista(this).firstOrNull { Questoes.mesmoFiltro(it.url, url) }?.let {
            Ui.aviso(this, "Este filtro já está salvo: ${it.nome}"); return
        }
        val sugestao = web.title.orEmpty().substringBefore(" - ").substringBefore(" | ").trim().take(60)
        val campo = EditText(this).apply {
            hint = "Ex.: Direito Administrativo – Cespe"
            setText(if (sugestao.contains("Qconcursos", true)) "" else sugestao)
            setSelection(text.length); setSingleLine()
        }
        val caixa = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(22), dp(8), dp(22), 0) }
        if (!Questoes.ehPaginaDeQuestoes(url)) caixa.addView(Ui.texto(this,
            "Esta página não parece uma lista de questões. Dá para salvar assim mesmo.", 13f, R.color.mp_texto2).apply { setPadding(0, 0, 0, dp(6)) })
        caixa.addView(campo)
        MaterialAlertDialogBuilder(this).setTitle("Salvar filtro").setView(caixa)
            .setPositiveButton("Salvar") { _, _ ->
                val nome = campo.text.toString().trim().ifEmpty { "Filtro ${Questoes.lista(this).size + 1}" }
                // salva o filtro sem a página (?page=N), para abrir do começo
                filtroId = Questoes.adicionar(this, nome, Questoes.semPagina(url))
                tituloTx.text = nome
                lerTotal(url)
                Ui.aviso(this, "Salvo na aba Questões: $nome")
            }
            .setNegativeButton("Cancelar", null).show()
    }

    private fun menu() {
        val itens = listOf(if (visual) "Mostrar o site completo" else "Usar o visual do app",
            "Investigar esta página", "Atualizar", "Página inicial de questões", "Abrir no navegador")
        MaterialAlertDialogBuilder(this).setItems(itens.toTypedArray()) { _, i ->
            when (i) {
                0 -> { visual = !visual; web.reload() }
                1 -> investigar()
                2 -> web.reload()
                3 -> web.loadUrl(Questoes.INICIO)
                4 -> runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(web.url ?: Questoes.INICIO))) }
            }
        }.show()
    }

    /** Relatório da página (para eu ver como o site entrega as questões). */
    private fun investigar() {
        if (investigando) return
        investigando = true
        Ui.aviso(this, "Investigando a página…")
        web.evaluateJavascript(Questoes.JS_INVESTIGAR) { r ->
            investigando = false
            if (isFinishing || isDestroyed) return@evaluateJavascript
            val texto = runCatching { Questoes.relatorio(this, Questoes.de(this, filtroId)?.nome, r) }
                .getOrElse { e -> "INVESTIGAÇÃO DAS QUESTÕES (Qconcursos)\nFalhou: ${e.message}" }
            Questoes.abrirInvestigacao(this, texto)
        }
    }
}
