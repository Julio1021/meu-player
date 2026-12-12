package com.meuapp.player

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Paint
import android.os.Bundle
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.text.HtmlCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.CircularProgressIndicator
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/**
 * Questões de um filtro no visual do app (só leitura). O app abre a página do filtro numa
 * página invisível (com o login do site), lê as questões do HTML e guarda no aparelho.
 * Responder continua no site: cada questão tem um botão que abre a página dela.
 *
 * Como o site monta cada questão (investigação de 12/12/2026): div.js-question com
 * data-question-id / data-question-code; .q-question-info (ano, banca, órgão, prova);
 * .q-question-enunciation; input.js-question-answer (A–E) + .js-alternative-content.
 * O gabarito não vem na página (só depois de Responder no site).
 */
object QuestoesLeitura {
    class Alternativa(val letra: String, val texto: String)
    class Questao(
        val id: String, val codigo: String, val indice: String, val assuntos: List<String>,
        val ano: String, val banca: String, val orgao: String, val prova: String,
        val enunciado: String, val alternativas: List<Alternativa>, val comentarios: Int, val temImagem: Boolean
    ) {
        val urlSite get() = "https://www.qconcursos.com/questoes-de-concursos/questoes/$codigo"
    }

    class Lote(val questoes: List<Questao>, val total: String, val quando: Long)

    /** Lê as questões da página aberta. Tira imagens e tabelas do texto (avisa que existem). */
    const val JS_LER = """(function(){
function limpo(el){if(!el)return {h:'',img:false};var c=el.cloneNode(true);var img=c.querySelectorAll('img,table,iframe,svg,video').length>0;
c.querySelectorAll('img,table,iframe,svg,video,script,style,input,button,i.q-icon').forEach(function(x){x.remove();});
return {h:c.innerHTML.replace(/\s{2,}/g,' ').trim(),img:img};}
function txt(el){return el?(el.innerText||el.textContent||'').replace(/\s+/g,' ').trim():'';}
var R={questoes:[],total:''};
try{var t=(document.body&&document.body.innerText)||'';var m=t.match(/(\d{1,3}(?:[.\s]\d{3})+|\d+)\s+quest(?:ões|oes|ão|ao)\b/i);R.total=m?m[1].replace(/\s/g,'.'):'';}catch(e){}
var lista=document.querySelectorAll('div.js-question[data-question-id]');
for(var i=0;i<lista.length;i++){var q=lista[i];try{
var o={id:q.getAttribute('data-question-id')||'',codigo:q.getAttribute('data-question-code')||'',comentarios:parseInt(q.getAttribute('data-comments-count')||'0')||0};
o.indice=txt(q.querySelector('.js-question-index'));
o.assuntos=[].slice.call(q.querySelectorAll('.q-question-breadcrumb a')).map(function(a){return txt(a).replace(/[,\s]+$/,'');}).filter(function(s){return s;});
o.ano='';o.banca='';o.orgao='';o.prova='';
[].slice.call(q.querySelectorAll('.q-question-info > span')).forEach(function(s){var st=s.querySelector('strong');if(!st)return;var r=txt(st).replace(':','').toLowerCase();var v=txt(s).replace(txt(st),'').replace(/\|\s*$/,'').trim();
if(r.indexOf('ano')===0)o.ano=v;else if(r.indexOf('banca')===0)o.banca=v;else if(r.indexOf('órg')===0||r.indexOf('org')===0)o.orgao=v;else if(r.indexOf('prova')===0)o.prova=v;});
var en=limpo(q.querySelector('.q-question-enunciation'));o.enunciado=en.h;o.img=en.img;
var assoc=q.querySelector('.q-question-text, .js-question-text');if(assoc){var a=limpo(assoc);if(a.h){o.enunciado=a.h+'<br><br>'+o.enunciado;}o.img=o.img||a.img;}
o.alternativas=[];
[].slice.call(q.querySelectorAll('input.js-question-answer')).forEach(function(inp){var lab=inp.closest('label')||inp.parentNode;var c=limpo(lab&&lab.querySelector('.js-alternative-content'));
o.alternativas.push({letra:inp.value||'',texto:c.h});if(c.img)o.img=true;});
if(o.id)R.questoes.push(o);}catch(e){}}
return JSON.stringify(R);
})()"""

    fun ler(json: JSONObject): List<Questao> {
        val a = json.optJSONArray("questoes") ?: return emptyList()
        return (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optString("id").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val alts = o.optJSONArray("alternativas")?.let { aa ->
                (0 until aa.length()).mapNotNull { j -> aa.optJSONObject(j)?.let { Alternativa(it.optString("letra"), it.optString("texto")) } }
            }.orEmpty()
            val ass = o.optJSONArray("assuntos")?.let { aa -> (0 until aa.length()).map { aa.optString(it) } }.orEmpty()
            Questao(id, o.optString("codigo"), o.optString("indice"), ass, o.optString("ano"), o.optString("banca"),
                o.optString("orgao"), o.optString("prova"), o.optString("enunciado"), alts, o.optInt("comentarios"), o.optBoolean("img"))
        }
    }

    // ---------------------------------------------------------------- guardado no aparelho

    private fun arquivo(ctx: Context, filtro: String) =
        java.io.File(java.io.File(ctx.filesDir, "questoes").apply { mkdirs() }, filtro.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".json")

    fun cache(ctx: Context, filtro: String): Lote? = runCatching {
        val o = JSONObject(arquivo(ctx, filtro).readText())
        Lote(ler(o), o.optString("total"), o.optLong("quando"))
    }.getOrNull()

    fun guardar(ctx: Context, filtro: String, questoes: JSONArray, total: String) {
        val o = JSONObject().put("questoes", questoes).put("total", total).put("quando", System.currentTimeMillis())
        val f = arquivo(ctx, filtro)
        val tmp = java.io.File(f.path + ".tmp"); tmp.writeText(o.toString()); tmp.renameTo(f)
    }

    fun apagarCache(ctx: Context, filtro: String) { runCatching { arquivo(ctx, filtro).delete() } }

    // ---------------------------------------------------------------- marcação e riscos (só no app)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("questoes_marcas", Context.MODE_PRIVATE)
    fun marcada(ctx: Context, id: String) = prefs(ctx).getString("m_$id", null)
    fun marcar(ctx: Context, id: String, letra: String?) =
        prefs(ctx).edit().apply { if (letra == null) remove("m_$id") else putString("m_$id", letra) }.apply()
    fun riscadas(ctx: Context, id: String): Set<String> = prefs(ctx).getString("r_$id", "")!!.map { it.toString() }.toSet()
    fun riscar(ctx: Context, id: String, letra: String) {
        val s = riscadas(ctx, id).toMutableSet()
        if (!s.add(letra)) s.remove(letra)
        prefs(ctx).edit().putString("r_$id", s.sorted().joinToString("")).apply()
    }

    /** Endereço da página seguinte do filtro (page=N). */
    fun comPagina(url: String, pagina: Int): String {
        val base = Questoes.semPagina(url)
        if (pagina <= 1) return base
        return base + (if (base.contains('?')) "&" else "?") + "page=$pagina"
    }
}

/** As questões de um filtro, em cartões no visual do app. */
class QuestoesListaActivity : AppCompatActivity() {

    private lateinit var corpo: LinearLayout
    private lateinit var rolagem: ScrollView
    private lateinit var leitor: WebView
    private lateinit var barra: BarraNavegacao
    private var filtro: Questoes.Filtro? = null
    private var questoes: List<QuestoesLeitura.Questao> = emptyList()
    private var brutas = JSONArray()
    private var total = ""
    private var quando = 0L
    private var carregando = false
    private var erro: String? = null
    private var pagina = 1
    private var temMais = false
    private var tentativa = 0

    private fun dp(v: Int) = Ui.dp(this, v.toFloat())
    private fun cor(id: Int) = Ui.cor(this, id)
    private fun ripple() = TypedValue().let { tv -> theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true); getDrawable(tv.resourceId) }
    private fun semBorda() = TypedValue().let { tv -> theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true); getDrawable(tv.resourceId) }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        filtro = Questoes.de(this, intent.getStringExtra("filtro")) ?: run { finish(); return }
        val raiz = FrameLayout(this).apply { setBackgroundColor(cor(R.color.mp_fundo)) }
        // página invisível que lê as questões do site (com o login dele)
        leitor = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            alpha = 0f
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        CookieManager.getInstance().apply { setAcceptCookie(true); setAcceptThirdPartyCookies(leitor, true) }
        leitor.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, req: WebResourceRequest?) = req?.url?.scheme.let { it != "https" && it != "http" }
            override fun onPageFinished(view: WebView?, url: String?) { if (carregando) leitor.postDelayed({ lerPagina() }, 900) }
        }
        raiz.addView(leitor, FrameLayout.LayoutParams(dp(2), dp(2)))
        corpo = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(48)) }
        rolagem = ScrollView(this).apply { addView(corpo) }
        Ui.margensDoSistema(rolagem, topo = true, baixo = true)
        raiz.addView(rolagem, FrameLayout.LayoutParams(-1, -1))
        setContentView(raiz)
        barra = BarraNavegacao(this, raiz, R.id.nav_playlists, soAlca = true, principal = false)
        rolagem.setOnScrollChangeListener { _, _, y, _, oy -> barra.rolou(y - oy) }

        QuestoesLeitura.cache(this, filtro!!.id)?.let { c ->
            questoes = c.questoes; total = c.total; quando = c.quando
        }
        montar()
        // da internet quando não há nada guardado ou o guardado tem mais de 6 h
        if (questoes.isEmpty() || System.currentTimeMillis() - quando > 6 * 3600_000L) atualizar()
    }

    override fun onResume() {
        super.onResume()
        if (::barra.isInitialized) barra.aoVoltar()
        if (::corpo.isInitialized && !carregando) montar() // marcações podem ter mudado
    }

    override fun onPause() {
        super.onPause()
        CookieManager.getInstance().flush()
    }

    override fun onDestroy() {
        if (::leitor.isInitialized) runCatching { leitor.stopLoading(); (leitor.parent as? android.view.ViewGroup)?.removeView(leitor); leitor.destroy() }
        super.onDestroy()
    }

    private val limite = Runnable { if (carregando) falhou("O site demorou demais para responder.") }

    private fun atualizar() {
        pagina = 1; brutas = JSONArray(); carregarPagina()
    }

    private fun carregarPagina() {
        val f = filtro ?: return
        carregando = true; erro = null; tentativa = 0
        montar()
        leitor.removeCallbacks(limite)
        leitor.postDelayed(limite, 45_000)
        leitor.loadUrl(QuestoesLeitura.comPagina(f.url, pagina))
    }

    private fun lerPagina() {
        if (!carregando || isDestroyed) return
        leitor.evaluateJavascript(QuestoesLeitura.JS_LER) { r ->
            if (!carregando || isDestroyed) return@evaluateJavascript
            val o = runCatching { JSONObject(JSONTokener(r ?: "").nextValue() as String) }.getOrNull()
            val lidas = o?.optJSONArray("questoes") ?: JSONArray()
            if (lidas.length() == 0) {
                // a página pode ainda estar montando: tenta mais uma vez
                if (tentativa++ < 1) { leitor.postDelayed({ lerPagina() }, 2500); return@evaluateJavascript }
                if (pagina > 1) { temMais = false; terminar(); return@evaluateJavascript }
                falhou(if (Questoes.ehQconcursos(leitor.url)) "Não achei questões na página. Abra no site para ver se pede login."
                    else "O site levou para outra página (talvez peça login). Abra no site e entre.")
                return@evaluateJavascript
            }
            // página seguinte que repete as mesmas questões: acabou
            val vistas = (0 until brutas.length()).mapNotNull { brutas.optJSONObject(it)?.optString("id") }.toSet()
            var novas = 0
            for (i in 0 until lidas.length()) lidas.optJSONObject(i)?.let { q -> if (q.optString("id") !in vistas) { brutas.put(q); novas++ } }
            if (o?.optString("total").orEmpty().isNotBlank()) total = o!!.optString("total")
            val totalNum = total.replace(".", "").toIntOrNull()
            temMais = novas > 0 && (if (totalNum != null) brutas.length() < totalNum else lidas.length() >= 20)
            terminar()
        }
    }

    private fun terminar() {
        leitor.removeCallbacks(limite)
        carregando = false
        val f = filtro ?: return
        runCatching { QuestoesLeitura.guardar(this, f.id, brutas, total) }
        if (total.isNotBlank()) Questoes.definirTotal(this, f.id, total)
        questoes = QuestoesLeitura.ler(JSONObject().put("questoes", brutas))
        quando = System.currentTimeMillis()
        leitor.loadUrl("about:blank")
        montar()
    }

    private fun falhou(msg: String) {
        leitor.removeCallbacks(limite)
        carregando = false
        erro = msg
        montar()
    }

    // ------------------------------------------------------------ tela

    private fun montar() {
        val f = filtro ?: return
        corpo.removeAllViews()
        val cab = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        cab.addView(ImageButton(this).apply {
            setImageResource(R.drawable.ms_voltar); imageTintList = ColorStateList.valueOf(cor(R.color.mp_texto))
            background = semBorda(); contentDescription = "Voltar"; setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(dp(44), dp(44)).apply { leftMargin = -dp(8) })
        cab.addView(Ui.texto(this, f.nome, 22f, R.color.mp_texto, true).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END },
            LinearLayout.LayoutParams(0, -2, 1f))
        cab.addView(if (carregando) CircularProgressIndicator(this).apply { isIndeterminate = true; indicatorSize = dp(22); trackThickness = dp(3) }
        else ImageButton(this).apply {
            setImageResource(R.drawable.ms_atualizar); imageTintList = ColorStateList.valueOf(cor(R.color.mp_texto2))
            background = semBorda(); contentDescription = "Atualizar"; setOnClickListener { atualizar() }
        }, LinearLayout.LayoutParams(dp(44), dp(44)))
        cab.addView(ImageButton(this).apply {
            setImageResource(R.drawable.ms_abrir_fora); imageTintList = ColorStateList.valueOf(cor(R.color.mp_texto2))
            background = semBorda(); contentDescription = "Abrir no site"; setOnClickListener { abrirSite(f.url) }
        }, LinearLayout.LayoutParams(dp(44), dp(44)))
        corpo.addView(cab)

        val marcadas = questoes.count { QuestoesLeitura.marcada(this, it.id) != null }
        val sub = listOfNotNull(
            if (total.isNotBlank()) "$total questões" else if (questoes.isNotEmpty()) "${questoes.size} questões" else null,
            if (questoes.isNotEmpty()) "$marcadas marcadas" else null,
            when { carregando -> "atualizando…"; quando > 0 -> "lidas ${quandoTexto(quando)}"; else -> null }
        ).joinToString("  ·  ")
        if (sub.isNotBlank()) corpo.addView(Ui.texto(this, sub, 13f, R.color.mp_texto2).apply { setPadding(dp(2), 0, 0, dp(6)) })
        corpo.addView(Ui.texto(this, "Toque para marcar sua resposta e segure para riscar uma alternativa. " +
            "Para conferir o gabarito, use \"Responder no site\".", 12.5f, R.color.mp_texto2).apply {
            setPadding(dp(2), 0, 0, dp(12)); setLineSpacing(0f, 1.1f)
        })

        erro?.let { msg ->
            val c = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = Ui.fundo(cor(R.color.mp_alerta_suave), dp(18).toFloat())
                setPadding(dp(16), dp(14), dp(16), dp(14))
            }
            c.addView(Ui.texto(this, "Não consegui ler as questões", 15f, R.color.mp_texto, true))
            c.addView(Ui.texto(this, msg, 13f, R.color.mp_texto2).apply { setPadding(0, dp(4), 0, dp(8)) })
            val bt = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            bt.addView(MaterialButton(this).apply { text = "Tentar de novo"; isAllCaps = false; setOnClickListener { atualizar() } })
            bt.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = "Abrir no site"; isAllCaps = false; setOnClickListener { abrirSite(f.url) }
            }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8) })
            c.addView(bt)
            corpo.addView(c, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })
        }

        if (questoes.isEmpty()) {
            if (carregando) repeat(3) { corpo.addView(Esqueleto.bloco(this, 220f, 20f).apply { (layoutParams as? LinearLayout.LayoutParams)?.bottomMargin = dp(12) }) }
            return
        }
        questoes.forEachIndexed { i, q -> corpo.addView(cartao(q, i + 1), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) }) }
        if (temMais && !carregando) corpo.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Carregar mais questões"; isAllCaps = false
            setOnClickListener { pagina++; carregarPagina() }
        }, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(4) })
    }

    private fun estilizado(t: String): CharSequence = HtmlCompat.fromHtml(t, HtmlCompat.FROM_HTML_MODE_COMPACT).let { s ->
        // tira espaços e quebras sobrando no fim
        var fim = s.length
        while (fim > 0 && s[fim - 1].isWhitespace()) fim--
        s.subSequence(0, fim)
    }

    private fun cartao(q: QuestoesLeitura.Questao, n: Int): View {
        val marcada = QuestoesLeitura.marcada(this, q.id)
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.cartao(this@QuestoesListaActivity, 20f).apply { Ui.contornoLista(this@QuestoesListaActivity, this, marcada != null) }
            setPadding(dp(16), dp(14), dp(16), dp(12))
        }
        // topo: número, código e ano/banca
        val topo = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        topo.addView(Ui.texto(this, q.indice.ifBlank { "$n" }, 13f, R.color.mp_destaque, true).apply {
            gravity = Gravity.CENTER
            background = Ui.fundo(cor(R.color.mp_destaque_suave), dp(14).toFloat())
            minWidth = dp(28); setPadding(dp(8), dp(3), dp(8), dp(3))
        })
        topo.addView(Ui.texto(this, "Q${q.id}", 13f, R.color.mp_texto2, true).apply { setPadding(dp(8), 0, 0, 0) }, LinearLayout.LayoutParams(0, -2, 1f))
        topo.addView(Ui.texto(this, listOf(q.ano, q.banca).filter { it.isNotBlank() }.joinToString(" · "), 13f, R.color.mp_destaque, true))
        c.addView(topo)
        if (q.assuntos.isNotEmpty()) c.addView(Ui.texto(this, q.assuntos.distinct().joinToString(" › "), 12.5f, R.color.mp_texto2).apply {
            maxLines = 2; ellipsize = TextUtils.TruncateAt.END; setPadding(0, dp(8), 0, 0)
        })
        val prova = listOf(q.orgao, q.prova).filter { it.isNotBlank() }.joinToString(" · ")
        if (prova.isNotBlank()) c.addView(Ui.texto(this, prova, 12f, R.color.mp_texto2).apply {
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPadding(0, dp(2), 0, 0)
        })
        c.addView(TextView(this).apply {
            text = estilizado(q.enunciado)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            setTextColor(cor(R.color.mp_texto))
            setLineSpacing(0f, 1.18f)
            setTextIsSelectable(false)
            setPadding(0, dp(12), 0, dp(10))
        })
        if (q.temImagem) c.addView(Ui.selo(this, "Tem imagem ou tabela: veja no site", R.color.mp_texto, R.color.mp_alerta_suave),
            LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(8) })

        val riscadas = QuestoesLeitura.riscadas(this, q.id)
        q.alternativas.forEach { a ->
            val escolhida = a.letra == marcada
            val riscada = a.letra in riscadas
            val linha = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.TOP
                setPadding(dp(8), dp(9), dp(8), dp(9))
                background = if (escolhida) Ui.fundo(cor(R.color.mp_destaque_suave), dp(14).toFloat()) else null
                isClickable = true; foreground = ripple()
                contentDescription = "Alternativa ${a.letra}" + (if (escolhida) ", marcada" else "") + (if (riscada) ", riscada" else "")
                setOnClickListener {
                    QuestoesLeitura.marcar(this@QuestoesListaActivity, q.id, if (escolhida) null else a.letra)
                    trocar(c, q, n)
                }
                setOnLongClickListener {
                    performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                    QuestoesLeitura.riscar(this@QuestoesListaActivity, q.id, a.letra)
                    trocar(c, q, n); true
                }
            }
            linha.addView(Ui.texto(this, a.letra, 14f, if (escolhida) R.color.mp_fundo else R.color.mp_destaque, true).apply {
                gravity = Gravity.CENTER
                background = if (escolhida) Ui.fundo(cor(R.color.mp_destaque), dp(14).toFloat())
                    else Ui.fundo(0, dp(14).toFloat(), dp(2), (cor(R.color.mp_destaque) and 0x00FFFFFF) or 0x66000000)
            }, LinearLayout.LayoutParams(dp(28), dp(28)))
            linha.addView(TextView(this).apply {
                text = estilizado(a.texto)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                setTextColor(cor(R.color.mp_texto))
                setLineSpacing(0f, 1.12f)
                setPadding(dp(12), dp(3), 0, 0)
                if (riscada) { paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG; alpha = 0.45f }
            }, LinearLayout.LayoutParams(0, -2, 1f))
            c.addView(linha, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(2) })
        }

        val bt = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(8), 0, 0) }
        bt.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Responder no site"; isAllCaps = false
            setOnClickListener { abrirSite(q.urlSite) }
        })
        if (q.comentarios > 0) bt.addView(MaterialButton(this, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
            text = "Comentários (${q.comentarios})"; isAllCaps = false
            setOnClickListener { abrirSite(q.urlSite) }
        }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(4) })
        c.addView(bt)
        return c
    }

    /** Refaz só o cartão tocado (sem rolar a lista). */
    private fun trocar(antigo: View, q: QuestoesLeitura.Questao, n: Int) {
        val i = corpo.indexOfChild(antigo)
        if (i < 0) { montar(); return }
        val lp = antigo.layoutParams
        corpo.removeViewAt(i)
        corpo.addView(cartao(q, n), i, lp)
    }

    private fun abrirSite(url: String) {
        startActivity(Intent(this, QuestoesPaginaActivity::class.java).putExtra("url", url).putExtra("visual", true)
            .apply { if (url == filtro?.url) putExtra("filtro", filtro?.id) })
    }

    private fun quandoTexto(t: Long): String {
        val min = (System.currentTimeMillis() - t) / 60_000
        return when {
            min < 1 -> "agora"
            min < 60 -> "há $min min"
            min < 24 * 60 -> "há ${min / 60} h"
            else -> "há ${min / (24 * 60)} dias"
        }
    }
}
