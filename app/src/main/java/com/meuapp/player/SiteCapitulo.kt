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

// Aba Site: baixar um capítulo inteiro, carregar a lista toda e juntar vídeos.
// Funções da MainActivity separadas por assunto (o estado continua na Activity).

/**
 * Carrega todas as seções do capítulo pelo próprio site (botões "Carregar
 * Anterior/Próximo"), somando o tempo até bater com o total do capítulo.
 */
internal fun MainActivity.baixarCapitulo() {
    webView.evaluateJavascript("window.__mp && window.__mp.fechar()", null)
    val msg = TextView(this).apply {
        val p = (20 * resources.displayMetrics.density).toInt()
        setPadding(p, p / 2, p, 0); textSize = 15f
        text = "Carregando as seções do capítulo…"
    }
    val janela = Janela(this)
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

internal fun MainActivity.concluirCapitulo(st: JSONObject) {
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
internal fun MainActivity.mostrarCapitulo(r: Capitulo.Resultado, siteCap: Int, pedidoBase: JSONObject) {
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
    // no Vidro Profundo o cenário é o fundo da janela inteira: continua por trás do relógio e dos botões do sistema
    if (VidroProfundo.ligado) dlg.window?.setBackgroundDrawable(CenaVidro(this))
    val raiz = android.widget.LinearLayout(this).apply {
        orientation = android.widget.LinearLayout.VERTICAL
        if (!VidroProfundo.ligado) setBackgroundColor(corFundo)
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
        background = if (VidroProfundo.ligado) Ui.cartao(context, 16f) else fundo(corCartao, 14)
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
        background = if (VidroProfundo.ligado) Ui.cartao(context, 16f).apply { setStroke(1, corAlerta) } else fundo(corCartao, 14, 1, corAlerta)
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
            chipViews[i].background = if (sel) (if (VidroProfundo.ligado) VidroProfundo.gema(this, corAlerta, dp(18).toFloat()) else fundo(corAlerta, 18))
                else if (VidroProfundo.ligado) VidroProfundo.botao(this, dp(18).toFloat()) else fundo(android.graphics.Color.TRANSPARENT, 18, 1, corLinha)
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
        background = if (VidroProfundo.ligado) Ui.cartao(context, 16f) else fundo(corCartao, 14)
        setPadding(0, dp(4), 0, dp(4))
    }
    val tint = android.content.res.ColorStateList.valueOf(corDestaque)
    grupos.forEachIndexed { gi, (titulo, vids) ->
        if (gi > 0) cartaoLista.addView(View(this).apply { background = Ui.linha(context, 14f) },
            android.widget.LinearLayout.LayoutParams(-1, if (VidroProfundo.ligado) 3 else 1).apply { topMargin = dp(4) })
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
    raiz.addView(RolagemVidro(this).apply { addView(conteudo) },
        android.widget.LinearLayout.LayoutParams(-1, 0, 1f))

    // ---- rodapé
    val rodape = android.widget.LinearLayout(this).apply {
        orientation = android.widget.LinearLayout.HORIZONTAL
        if (!VidroProfundo.ligado) setBackgroundColor(corCartao)
        setPadding(dp(16), dp(12), dp(16), dp(12))
    }
    val porSecao = texto("Um por seção", 15f, corTexto, true).apply {
        gravity = android.view.Gravity.CENTER
        background = if (VidroProfundo.ligado) VidroProfundo.botao(context, dp(24).toFloat()) else fundo(android.graphics.Color.TRANSPARENT, 24, 1, corLinha)
        VidroProfundo.tocavel(this)
        setPadding(0, dp(13), 0, dp(13))
    }
    val umArquivo = texto("Baixar em 1 arquivo", 15f, corSobre, true).apply {
        gravity = android.view.Gravity.CENTER
        background = Ui.cheio(context, corDestaque, dp(24).toFloat())
        VidroProfundo.tocavel(this)
        setPadding(0, dp(13), 0, dp(13))
    }
    rodape.addView(porSecao, android.widget.LinearLayout.LayoutParams(0, -2, 1f))
    rodape.addView(umArquivo, android.widget.LinearLayout.LayoutParams(0, -2, 1.3f).apply { leftMargin = dp(10) })
    if (!VidroProfundo.ligado) raiz.addView(View(this).apply { setBackgroundColor(corLinha) }, android.widget.LinearLayout.LayoutParams(-1, 1))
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

/** Rola a página até o fim (algumas vezes) para o site carregar todos os vídeos. */
internal fun MainActivity.carregarResto() {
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
internal fun MainActivity.escolherParaJuntar() {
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
            Janela(this)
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
            Janela(this)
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

internal fun MainActivity.listaParaJuntar(vids: List<VideoPagina>, conferencia: String) {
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
        val d = Janela(this)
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
