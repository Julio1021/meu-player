package com.meuapp.player

import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.net.Uri
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.WebView
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.progressindicator.LinearProgressIndicator

/**
 * Barra de navegador da aba Site: endereço sempre à vista (site + cadeado/ícone do site),
 * recarregar/parar, menu ⋮, barra de progresso fina, sugestões ao digitar
 * (favoritos, recentes, atalhos, pesquisa) e "Localizar na página".
 */
class BarraSite(
    private val act: AppCompatActivity,
    private val web: WebView,
    private val topo: FrameLayout,
    private val areaWeb: FrameLayout,
    private val abrirMenu: () -> Unit,
    /** O painel de favoritos/atalhos abriu (true) ou fechou (false): a tela esconde a barra de baixo e o "Baixar". */
    private val aoPainel: (Boolean) -> Unit = {}
) {
    private fun dp(v: Int) = Ui.dp(act, v.toFloat())
    private fun cor(id: Int) = Ui.cor(act, id)
    private fun toque(semBorda: Boolean = true) = TypedValue().let { tv ->
        act.theme.resolveAttribute(if (semBorda) android.R.attr.selectableItemBackgroundBorderless else android.R.attr.selectableItemBackground, tv, true)
        act.getDrawable(tv.resourceId)
    }
    private fun botao(icone: Int, descricao: String, f: () -> Unit) = ImageButton(act).apply {
        setImageResource(icone); imageTintList = ColorStateList.valueOf(cor(R.color.mp_icone))
        background = toque(); contentDescription = descricao; setPadding(dp(8), dp(8), dp(8), dp(8))
        scaleType = ImageView.ScaleType.FIT_CENTER
        setOnClickListener { f() }
    }

    /** Endereço atual de verdade (a página de erro não tem endereço próprio). */
    var urlAtual: String = ""
        private set
    private var carregando = false
    private val icones = HashMap<String, Bitmap>()

    private val raiz = LinearLayout(act).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(10), dp(6), dp(4), dp(6))
        setBackgroundColor(cor(R.color.mp_superficie))
    }
    private val pilula = LinearLayout(act).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        background = Ui.fundo(cor(R.color.mp_superficie2), dp(22).toFloat())
        setPadding(dp(12), 0, dp(2), 0)
    }
    private val icone = ImageView(act).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
    private val campo = EditText(act).apply {
        hint = "Pesquise ou digite um endereço"
        textSize = 14.5f; isSingleLine = true; background = null
        setTextColor(cor(R.color.mp_texto)); setHintTextColor(cor(R.color.mp_texto2))
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        setSelectAllOnFocus(true)
        setPadding(dp(8), dp(9), dp(4), dp(9))
        contentDescription = "Endereço ou pesquisa"
        ellipsize = TextUtils.TruncateAt.END
        // só recebe o foco quando tocado (senão o Android o escolhe sozinho ao abrir a tela e sobe o teclado)
        isFocusable = false; isFocusableInTouchMode = false
    }
    private val recarregar = botao(R.drawable.ms_atualizar, "Recarregar") { acaoDireita() }
    private val menu = botao(R.drawable.ms_mais_opcoes, "Menu do site") { abrirMenu() }
    private val progresso = LinearProgressIndicator(act).apply {
        max = 100; trackThickness = dp(2); trackCornerRadius = 0; isIndeterminate = false
        setIndicatorColor(cor(R.color.mp_destaque)); trackColor = 0x00000000
        visibility = View.INVISIBLE
    }

    // sugestões (por cima da página enquanto digita). O painel é opaco, com o fundo do tema:
    // nos temas de vidro a cor de fundo é transparente, e a página aparecia por baixo do texto.
    private var folgaTeclado = 0
    private val sugestoes = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(4), 0, dp(32)) }
    private val painel = ScrollView(act).apply {
        background = App.brilho.fundo(act); visibility = View.GONE; isFillViewport = true
        isClickable = true; isFocusable = false
        overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        addView(sugestoes)
    }

    // localizar na página
    private val barraBusca = LinearLayout(act).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(10), dp(6), dp(4), dp(6)); setBackgroundColor(cor(R.color.mp_superficie))
        visibility = View.GONE
    }
    private val campoBusca = EditText(act).apply {
        hint = "Localizar na página"; textSize = 14.5f; isSingleLine = true
        setTextColor(cor(R.color.mp_texto)); setHintTextColor(cor(R.color.mp_texto2))
        background = Ui.fundo(cor(R.color.mp_superficie2), dp(22).toFloat())
        setPadding(dp(16), dp(9), dp(12), dp(9))
        imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
    }
    private val contagem = Ui.texto(act, "", 12.5f, R.color.mp_texto2).apply { setPadding(dp(8), 0, dp(2), 0) }

    init {
        pilula.addView(icone, LinearLayout.LayoutParams(dp(16), dp(16)))
        pilula.addView(campo, LinearLayout.LayoutParams(0, -2, 1f))
        pilula.addView(recarregar, LinearLayout.LayoutParams(dp(38), dp(38)))
        raiz.addView(pilula, LinearLayout.LayoutParams(0, dp(42), 1f))
        raiz.addView(menu, LinearLayout.LayoutParams(dp(42), dp(42)))
        topo.addView(raiz, FrameLayout.LayoutParams(-1, -2))
        barraBusca.addView(campoBusca, LinearLayout.LayoutParams(0, -2, 1f))
        barraBusca.addView(contagem)
        barraBusca.addView(botao(R.drawable.ms_expandir, "Anterior") { web.findNext(false) }.apply { rotation = 180f }, LinearLayout.LayoutParams(dp(40), dp(40)))
        barraBusca.addView(botao(R.drawable.ms_expandir, "Próximo") { web.findNext(true) }, LinearLayout.LayoutParams(dp(40), dp(40)))
        barraBusca.addView(botao(R.drawable.ic_fechar, "Fechar busca") { fecharLocalizar() }, LinearLayout.LayoutParams(dp(40), dp(40)))
        topo.addView(barraBusca, FrameLayout.LayoutParams(-1, -1))
        topo.addView(progresso, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        areaWeb.addView(painel, FrameLayout.LayoutParams(-1, -1))
        sugestoes.isClickable = true
        sugestoes.setOnClickListener { sairEdicao() }   // tocar fora das sugestões: volta à página
        // o fim da lista fica acima do teclado (a tela não encolhe com ele)
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(painel) { _, ins ->
            val ime = ins.getInsets(androidx.core.view.WindowInsetsCompat.Type.ime()).bottom
            val sis = ins.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars()).bottom
            val f = (ime - sis).coerceAtLeast(0)
            if (f != folgaTeclado) { folgaTeclado = f; sugestoes.setPadding(0, dp(4), 0, dp(32) + f) }
            ins
        }
        // rolar a lista com o dedo baixa o teclado (como no Chrome); o campo continua aberto
        painel.setOnScrollChangeListener { _, _, y, _, oy ->
            if (y - oy > dp(12) && campo.hasFocus() &&
                androidx.core.view.ViewCompat.getRootWindowInsets(painel)?.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime()) == true)
                esconderTeclado(campo)
        }

        campo.setOnTouchListener { _, ev ->
            if (ev.action == android.view.MotionEvent.ACTION_UP && !campo.isFocusable) {
                campo.isFocusable = true; campo.isFocusableInTouchMode = true; campo.requestFocus()
            }
            false
        }
        campo.setOnFocusChangeListener { _, foco -> if (foco) comecarEdicao() else terminarEdicao() }
        campo.setOnEditorActionListener { _, a, ev ->
            if (a == EditorInfo.IME_ACTION_GO || ev?.keyCode == KeyEvent.KEYCODE_ENTER) { ir(campo.text.toString()); true } else false
        }
        campo.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(e: Editable?) { if (campo.hasFocus()) montarSugestoes(e?.toString().orEmpty()) }
        })
        campoBusca.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(e: Editable?) {
                val q = e?.toString().orEmpty()
                if (q.isEmpty()) { web.clearMatches(); contagem.text = "" } else web.findAllAsync(q)
            }
        })
        campoBusca.setOnEditorActionListener { _, _, _ -> web.findNext(true); esconderTeclado(campoBusca); true }
        web.setFindListener { atual, total, _ ->
            contagem.text = if (campoBusca.text.isEmpty()) "" else if (total == 0) "0/0" else "${atual + 1}/$total"
        }
        mostrarEndereco()
    }

    // ---------------------------------------------------------------- estado da página

    fun aoComecar(url: String?) {
        if (url != null && url.startsWith("http")) urlAtual = url
        if (escondida) mostrarBarra()
        carregando = true
        atualizarBotao()
        mostrarEndereco()
    }

    fun aoTerminar(url: String?) {
        if (url != null && url.startsWith("http")) urlAtual = url
        carregando = false
        atualizarBotao()
        mostrarEndereco()
    }

    /** Navegação interna do site (sem recarregar). */
    fun aoMudarEndereco(url: String?) {
        if (url != null && url.startsWith("http")) { urlAtual = url; mostrarEndereco() }
    }

    fun aoProgresso(p: Int) {
        progresso.visibility = if (p in 1..99) View.VISIBLE else View.INVISIBLE
        progresso.setProgressCompat(p, true)
        if (p >= 100 && carregando) { carregando = false; atualizarBotao() }
    }

    fun aoIcone(bmp: Bitmap?) {
        val h = host(urlAtual)
        if (bmp != null && h.isNotEmpty()) {
            icones[h] = bmp
            if (!campo.hasFocus()) mostrarIcone()
            // guarda no celular para os blocos da página inicial
            Thread { runCatching {
                val f = java.io.File(pastaIcones(), "$h.png")
                if (!f.exists() || System.currentTimeMillis() - f.lastModified() > 7 * 86_400_000L)
                    f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            } }.start()
        }
    }

    private fun pastaIcones() = java.io.File(act.filesDir, "favicons").apply { mkdirs() }

    /** Ícone guardado de um site (memória ou arquivo). */
    private fun iconeDe(h: String): Bitmap? = icones[h] ?: runCatching {
        val f = java.io.File(pastaIcones(), "$h.png")
        if (f.exists()) android.graphics.BitmapFactory.decodeFile(f.path)?.also { icones[h] = it } else null
    }.getOrNull()

    /** Esconde a barra (player em tela cheia) ou mostra de novo. */
    fun visivel(v: Boolean) {
        coluna()?.let { c -> c.animate().cancel(); c.translationY = 0f; alturaNormal(c) }
        escondida = false; acumulado = 0
        topo.visibility = if (v) View.VISIBLE else View.GONE
        if (!v) { if (campo.hasFocus()) sairEdicao(); fecharLocalizar() }
    }

    // ---------------------------------------------------------------- some ao rolar

    private var escondida = false
    private var acumulado = 0
    private var alturaBarra = 0
    private fun coluna() = topo.parent as? LinearLayout
    private fun alturaNormal(c: LinearLayout) {
        val lp = c.layoutParams
        if (lp.height != android.view.ViewGroup.LayoutParams.MATCH_PARENT) { lp.height = android.view.ViewGroup.LayoutParams.MATCH_PARENT; c.layoutParams = lp }
    }

    /**
     * A página rolou [dy] (posição [y]): descendo, a barra sobe e some; subindo (ou no topo), volta.
     * A página não muda de tamanho durante a animação (sem "pulos"): a coluna cresce antes e volta depois.
     */
    fun rolou(dy: Int, y: Int) {
        if (!SiteOpcoes.esconderBarra(act) || campo.hasFocus() || barraBusca.visibility == View.VISIBLE) return
        if (topo.visibility == View.GONE && !escondida) return   // player aberto
        if (y <= 0) { if (escondida) mostrarBarra(); return }
        acumulado = if ((dy > 0) == (acumulado > 0)) acumulado + dy else dy
        if (acumulado > dp(40) && !escondida && y > topo.height) esconderBarra()
        else if (acumulado < -dp(30) && escondida) mostrarBarra()
    }

    private fun esconderBarra() {
        val c = coluna() ?: return
        val h = topo.height.takeIf { it > 0 } ?: return
        alturaBarra = h; escondida = true; acumulado = 0
        c.animate().cancel()
        c.layoutParams = c.layoutParams.apply { height = c.height + h }
        c.animate().translationY(-h.toFloat()).setDuration(170).withEndAction {
            if (!escondida) return@withEndAction
            topo.visibility = View.GONE
            c.translationY = 0f
            alturaNormal(c)
        }.start()
    }

    fun mostrarBarra() {
        val c = coluna() ?: return
        if (!escondida && topo.visibility == View.VISIBLE && c.translationY == 0f) return
        escondida = false; acumulado = 0
        c.animate().cancel()
        if (topo.visibility == View.GONE) {
            val h = alturaBarra.takeIf { it > 0 } ?: dp(54)
            c.layoutParams = c.layoutParams.apply { height = c.height + h }
            topo.visibility = View.VISIBLE
            c.translationY = -h.toFloat()
        }
        c.animate().translationY(0f).setDuration(170).withEndAction { if (!escondida) alturaNormal(c) }.start()
    }

    /** Volta (botão do Android): fecha primeiro a edição do endereço ou a busca. Devolve true se tratou. */
    fun voltar(): Boolean {
        if (campo.hasFocus()) { sairEdicao(); esconderTeclado(campo); return true }
        if (barraBusca.visibility == View.VISIBLE) { fecharLocalizar(); return true }
        return false
    }

    // ---------------------------------------------------------------- endereço

    private fun host(u: String) = runCatching { Uri.parse(u).host?.removePrefix("www.")?.removePrefix("m.") }.getOrNull().orEmpty()

    private fun mostrarEndereco() {
        if (campo.hasFocus()) return
        val h = host(urlAtual)
        campo.setText(pesquisaDe(urlAtual) ?: if (h.isNotEmpty()) h else urlAtual)
        mostrarIcone()
    }

    /** O que foi pesquisado, numa página de resultados do Google (para mostrar na barra, como no Chrome). */
    private fun pesquisaDe(u: String): String? = runCatching {
        val uri = Uri.parse(u)
        if (uri.host?.contains("google.") == true && uri.path == "/search") uri.getQueryParameter("q")?.takeIf { it.isNotBlank() } else null
    }.getOrNull()

    private fun mostrarIcone() {
        val bmp = iconeDe(host(urlAtual))
        if (bmp != null) { icone.imageTintList = null; icone.setImageBitmap(bmp); icone.contentDescription = "Site"; return }
        val seguro = urlAtual.startsWith("https://")
        icone.setImageResource(if (seguro) R.drawable.ms_cadeado else R.drawable.ms_cadeado_aberto)
        icone.imageTintList = ColorStateList.valueOf(cor(if (seguro) R.color.mp_texto2 else R.color.mp_alerta))
        icone.contentDescription = if (seguro) "Conexão segura" else "Conexão não segura"
    }

    private fun atualizarBotao() {
        if (campo.hasFocus()) return
        recarregar.setImageResource(if (carregando) R.drawable.ic_fechar else R.drawable.ms_atualizar)
        recarregar.contentDescription = if (carregando) "Parar" else "Recarregar"
    }

    private fun acaoDireita() {
        when {
            campo.hasFocus() -> { campo.setText(""); montarSugestoes("") }
            carregando -> { web.stopLoading(); carregando = false; progresso.visibility = View.INVISIBLE; atualizarBotao() }
            else -> web.reload()
        }
    }

    private fun comecarEdicao() {
        campo.setText(urlAtual)
        // tudo selecionado, mas mostrando o começo do endereço (o cursor fica no início)
        campo.setSelection(campo.text.length, 0)
        icone.setImageResource(R.drawable.ms_buscar); icone.imageTintList = ColorStateList.valueOf(cor(R.color.mp_texto2))
        recarregar.setImageResource(R.drawable.ic_fechar); recarregar.contentDescription = "Limpar"
        menu.visibility = View.GONE
        montarSugestoes("")
        painel.visibility = View.VISIBLE
        painel.alpha = 0f; painel.animate().alpha(1f).setDuration(120).start()
        painel.scrollTo(0, 0)
        aoPainel(true)
        campo.post { act.getSystemService(InputMethodManager::class.java)?.showSoftInput(campo, InputMethodManager.SHOW_IMPLICIT) }
    }

    /** Sai da edição devolvendo o foco à página (sem o campo pegar o foco de volta). */
    private fun sairEdicao() {
        if (!campo.isFocusable) return
        campo.isFocusableInTouchMode = false; campo.isFocusable = false
        web.requestFocus()
    }

    private fun terminarEdicao() {
        painel.animate().cancel(); painel.alpha = 1f
        painel.visibility = View.GONE
        aoPainel(false)
        menu.visibility = View.VISIBLE
        esconderTeclado(campo)
        mostrarEndereco()
        atualizarBotao()
    }

    private fun ir(texto: String) {
        val t = texto.trim()
        if (t.isEmpty()) return
        abrir(MenuSite.endereco(t))
    }

    private fun abrir(url: String) {
        sairEdicao()
        urlAtual = url
        mostrarEndereco()
        web.loadUrl(url)
        web.requestFocus()
    }

    private fun esconderTeclado(v: View) {
        act.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(v.windowToken, 0)
    }

    private fun semAcento(t: String) = java.text.Normalizer.normalize(t.lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}"), "")

    /** Primeira parte do título, sem o nome do site ("Aula 3 - Estratégia" → "Aula 3"), para os blocos. */
    private fun nomeCurto(t: String, h: String): String {
        val limpo = t.trim()
        if (limpo.isEmpty()) return h
        val parte = limpo.split(" - ", " | ", " – ", " — ", " · ").first().trim()
        return if (parte.length >= 3) parte else limpo
    }

    /** Título da página aberta agora (sem os endereços que o WebView devolve quando não há título). */
    private fun tituloAtual(): String? = web.title?.takeIf { it.isNotBlank() && !it.startsWith("http") && !it.startsWith("data:") && !it.startsWith("about:") }

    /** Título de uma seção do painel, com uma ação opcional à direita ("Ver todos", "Histórico"). */
    private fun secao(titulo: String, acao: String? = null, f: (() -> Unit)? = null) {
        val l = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(22), dp(18), dp(10), dp(8))
        }
        l.addView(Ui.rotulo(act, titulo), LinearLayout.LayoutParams(0, -2, 1f))
        if (acao != null && f != null) l.addView(Ui.texto(act, acao, 13.5f, R.color.mp_destaque, true).apply {
            setPadding(dp(12), dp(6), dp(12), dp(6)); background = toque(false); isClickable = true
            minHeight = dp(36); gravity = Gravity.CENTER_VERTICAL
            setOnClickListener { f() }
        })
        sugestoes.addView(l)
    }

    /** Cartão do tema (o mesmo das listas do app) que agrupa os itens de uma seção. */
    private fun cartao(): LinearLayout {
        val c = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.cartaoLista(act); clipToOutline = true
        }
        sugestoes.addView(c, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(14), 0, dp(14), 0) })
        return c
    }

    /** Lista de sugestões: pesquisar/abrir o digitado, favoritos, recentes e atalhos que combinam. */
    private fun montarSugestoes(digitado: String) {
        sugestoes.removeAllViews()
        val q = digitado.trim()
        val vazio = q.isEmpty() || q == urlAtual
        val qn = semAcento(q)
        val favs = MenuSite.favoritos(act)
        val recs = MenuSite.recentes(act)
        val atalhos = MenuSite.atalhos().map { (n, u, _) -> u to n }
        if (vazio) { paginaInicial(favs, atalhos, recs); return }

        // digitando: primeiro o que vai acontecer ao tocar em "ir"
        val destino = MenuSite.endereco(q)
        val pesquisa = destino.startsWith("https://www.google.com/search")
        val topo = cartao().apply { (layoutParams as LinearLayout.LayoutParams).topMargin = dp(10) }
        linha(topo, if (pesquisa) R.drawable.ms_buscar else R.drawable.ms_abrir_fora,
            if (pesquisa) "Pesquisar “$q”" else "Abrir $q", if (pesquisa) "Pesquisa Google" else host(destino), null) { abrir(destino) }

        fun combina(u: String, t: String) = semAcento(t).contains(qn) || u.lowercase().contains(qn)
        val vistos = HashSet<String>()
        fun grupo(titulo: String, l: List<Pair<String, String>>, ic: Int) {
            val f = l.filter { (u, t) -> combina(u, t) && vistos.add(u.trimEnd('/')) }.take(5)
            if (f.isEmpty()) return
            secao(titulo)
            val c = cartao()
            f.forEachIndexed { i, (u, t) ->
                if (i > 0) c.addView(Ui.divisorLista(act))
                linha(c, ic, t.ifBlank { host(u) }, host(u), u, icone = iconeDe(host(u))) { abrir(u) }
            }
        }
        grupo("Favoritos", favs, R.drawable.ms_estrela)
        grupo("Atalhos", atalhos, R.drawable.ms_inicio)
        grupo("Recentes", recs, R.drawable.ms_historico)
    }

    /** Painel sem nada digitado: esta página, favoritos, atalhos e recentes, cada um no seu cartão. */
    private fun paginaInicial(favs: List<Pair<String, String>>, atalhos: List<Pair<String, String>>, recs: List<Pair<String, String>>) {
        // ---- esta página: título, endereço e ações rápidas
        if (urlAtual.startsWith("http")) {
            val c = cartao().apply { (layoutParams as LinearLayout.LayoutParams).topMargin = dp(10) }
            val salvo = favs.any { it.first.trimEnd('/') == urlAtual.trimEnd('/') }
            val l = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(10), dp(4), dp(10))
            }
            val h = host(urlAtual)
            val bmp = iconeDe(h)
            l.addView(ImageView(act).apply {
                if (bmp != null) setImageBitmap(bmp)
                else { setImageResource(R.drawable.ms_cadeado); imageTintList = ColorStateList.valueOf(cor(R.color.mp_texto2)) }
                scaleType = ImageView.ScaleType.FIT_CENTER
            }, LinearLayout.LayoutParams(dp(20), dp(20)))
            val tx = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, dp(6), 0) }
            tx.addView(Ui.texto(act, "Esta página", 11.5f, R.color.mp_texto2, true))
            tx.addView(Ui.texto(act, tituloAtual() ?: h, 14.5f, R.color.mp_texto).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
            tx.addView(Ui.texto(act, h, 12f, R.color.mp_texto2).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
            l.addView(tx, LinearLayout.LayoutParams(0, -2, 1f))
            l.addView(botao(R.drawable.ms_copiar, "Copiar link") {
                act.getSystemService(android.content.ClipboardManager::class.java)
                    .setPrimaryClip(android.content.ClipData.newPlainText("Link", urlAtual))
                Ui.aviso(act, "Link copiado"); sairEdicao()
            }, LinearLayout.LayoutParams(dp(44), dp(44)))
            l.addView(botao(R.drawable.ms_compartilhar, "Enviar link") {
                val u = urlAtual; sairEdicao()
                act.startActivity(android.content.Intent.createChooser(android.content.Intent(android.content.Intent.ACTION_SEND)
                    .setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, u), "Enviar link"))
            }, LinearLayout.LayoutParams(dp(44), dp(44)))
            l.addView(botao(if (salvo) R.drawable.ms_estrela else R.drawable.ms_estrela_vazia,
                if (salvo) "Tirar dos favoritos" else "Salvar nos favoritos") {
                if (salvo) MenuSite.desfavoritar(act, urlAtual) else MenuSite.favoritar(act, urlAtual, tituloAtual())
                Ui.aviso(act, if (salvo) "Tirada dos favoritos" else "Salva nos favoritos")
                montarSugestoes("")
            }.apply { if (salvo) imageTintList = ColorStateList.valueOf(cor(R.color.mp_destaque)) },
                LinearLayout.LayoutParams(dp(44), dp(44)))
            c.addView(l)
        }

        // ---- favoritos (segurar: renomear ou tirar)
        val vistos = HashSet<String>()
        val f = favs.filter { vistos.add(it.first.trimEnd('/')) }
        if (f.isNotEmpty()) {
            secao("Favoritos", if (f.size > 8) "Ver todos (${f.size})" else "Organizar") {
                sairEdicao(); MenuSite(act, web).mostrarFavoritos()
            }
            grade(cartao(), f.take(8).map { Triple(it.first, it.second, true) })
        }

        // ---- atalhos (os que já estão nos favoritos não se repetem)
        val a = atalhos.filter { vistos.add(it.first.trimEnd('/')) }
        if (a.isNotEmpty()) {
            secao("Atalhos")
            val c = cartao()
            grade(c, a.map { Triple(it.first, it.second, false) })
            if (f.isEmpty()) c.addView(Ui.texto(act, "Para guardar uma página aqui, toque na ☆ do cartão “Esta página” (ou no menu ⋮).",
                12f, R.color.mp_texto2).apply { setPadding(dp(16), 0, dp(16), dp(12)) })
        }

        // ---- recentes (segurar: copiar ou tirar do histórico)
        val r = recs.filterNot { it.first.trimEnd('/') == urlAtual.trimEnd('/') }.take(8)
        if (r.isNotEmpty()) {
            secao("Recentes", "Histórico") { sairEdicao(); MenuSite(act, web).mostrarHistorico() }
            val c = cartao()
            r.forEachIndexed { i, (u, t) ->
                if (i > 0) c.addView(Ui.divisorLista(act))
                linha(c, R.drawable.ms_historico, t.ifBlank { host(u) }, host(u), u, icone = iconeDe(host(u)),
                    segurar = { opcoesRecente(u, t) }) { abrir(u) }
            }
        }
    }

    /** Grade de blocos (4 por linha) com o ícone do site e o nome. Segurar um favorito: renomear ou tirar. */
    private fun grade(card: LinearLayout, itens: List<Triple<String, String, Boolean>>) {
        card.setPadding(dp(6), dp(8), dp(6), dp(6))
        itens.chunked(4).forEach { fila ->
            val l = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
            fila.forEach { (u, t, fav) ->
                val h = host(u)
                val nome = nomeCurto(t, h)
                val bloco = LinearLayout(act).apply {
                    orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(dp(4), dp(8), dp(4), dp(8)); background = toque(false); isClickable = true
                    contentDescription = t.ifBlank { h }
                    if (android.os.Build.VERSION.SDK_INT >= 26) tooltipText = t.ifBlank { h }
                    setOnClickListener { abrir(u) }
                    if (fav) setOnLongClickListener { opcoesFavorito(u, t.ifBlank { h }); true }
                }
                val quadro = FrameLayout(act).apply { background = Ui.fundo(cor(R.color.mp_icone_fundo), dp(14).toFloat()) }
                val bmp = iconeDe(h)
                if (bmp != null) quadro.addView(ImageView(act).apply { setImageBitmap(bmp); scaleType = ImageView.ScaleType.FIT_CENTER },
                    FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER))
                else quadro.addView(Ui.texto(act, nome.trim().take(1).uppercase(), 19f, R.color.mp_icone, true).apply { gravity = Gravity.CENTER },
                    FrameLayout.LayoutParams(-1, -1))
                bloco.addView(quadro, LinearLayout.LayoutParams(dp(48), dp(48)))
                bloco.addView(Ui.texto(act, nome, 12f, R.color.mp_texto).apply {
                    maxLines = 2; ellipsize = TextUtils.TruncateAt.END; gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(0, dp(6), 0, 0); setLineSpacing(0f, 0.95f)
                }, LinearLayout.LayoutParams(-1, -2))
                l.addView(bloco, LinearLayout.LayoutParams(0, -2, 1f))
            }
            repeat(4 - fila.size) { l.addView(View(act), LinearLayout.LayoutParams(0, 1, 1f)) }
            card.addView(l)
        }
    }

    /** Segurar um favorito: abrir, renomear ou tirar dos favoritos. */
    private fun opcoesFavorito(u: String, nome: String) {
        com.google.android.material.dialog.MaterialAlertDialogBuilder(act)
            .setTitle(nome)
            .setItems(arrayOf("Abrir", "Renomear", "Copiar link", "Tirar dos favoritos")) { _, i ->
                when (i) {
                    0 -> abrir(u)
                    1 -> MenuSite.renomearComDialogo(act, u, nome) { if (campo.hasFocus()) montarSugestoes("") }
                    2 -> {
                        act.getSystemService(android.content.ClipboardManager::class.java)
                            .setPrimaryClip(android.content.ClipData.newPlainText("Link", u))
                        Ui.aviso(act, "Link copiado")
                    }
                    else -> { MenuSite.desfavoritar(act, u); Ui.aviso(act, "Tirada dos favoritos"); if (campo.hasFocus()) montarSugestoes("") }
                }
            }.show()
    }

    /** Segurar uma página recente: copiar o link ou tirar do histórico. */
    private fun opcoesRecente(u: String, t: String) {
        com.google.android.material.dialog.MaterialAlertDialogBuilder(act)
            .setTitle(t.ifBlank { host(u) })
            .setItems(arrayOf("Abrir", "Copiar link", "Tirar do histórico")) { _, i ->
                when (i) {
                    0 -> abrir(u)
                    1 -> {
                        act.getSystemService(android.content.ClipboardManager::class.java)
                            .setPrimaryClip(android.content.ClipData.newPlainText("Link", u))
                        Ui.aviso(act, "Link copiado")
                    }
                    else -> { MenuSite.tirarRecente(act, u); if (campo.hasFocus()) montarSugestoes("") }
                }
            }.show()
    }

    /** Uma linha de página: ícone do site (ou [ic]), título e site; a seta põe o endereço no campo para editar. */
    private fun linha(
        card: LinearLayout, ic: Int, titulo: String, sub: String, preencher: String?,
        icone: Bitmap? = null, segurar: (() -> Unit)? = null, f: () -> Unit
    ) {
        val l = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(10), dp(4), dp(10)); background = toque(false); isClickable = true
            minimumHeight = dp(56)
            setOnClickListener { f() }
            if (segurar != null) setOnLongClickListener { segurar(); true }
        }
        l.addView(ImageView(act).apply {
            if (icone != null) setImageBitmap(icone)
            else { setImageResource(ic); imageTintList = ColorStateList.valueOf(cor(R.color.mp_texto2)) }
            scaleType = ImageView.ScaleType.FIT_CENTER
        }, LinearLayout.LayoutParams(dp(20), dp(20)))
        val tx = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, dp(6), 0) }
        tx.addView(Ui.texto(act, titulo, 14.5f, R.color.mp_texto).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        if (sub.isNotBlank()) tx.addView(Ui.texto(act, sub, 12f, R.color.mp_texto2).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        l.addView(tx, LinearLayout.LayoutParams(0, -2, 1f))
        // seta "↖": põe o endereço no campo para editar antes de abrir
        if (preencher != null) l.addView(botao(R.drawable.ms_preencher, "Editar este endereço") {
            campo.setText(preencher); campo.setSelection(campo.text.length)
        }.apply { imageTintList = ColorStateList.valueOf(cor(R.color.mp_texto2)); setPadding(dp(12), dp(12), dp(12), dp(12)) },
            LinearLayout.LayoutParams(dp(44), dp(44)))
        else l.addView(View(act), LinearLayout.LayoutParams(dp(12), 1))
        card.addView(l)
    }

    // ---------------------------------------------------------------- localizar na página

    fun localizar() {
        if (escondida) mostrarBarra()
        if (campo.hasFocus()) sairEdicao()
        barraBusca.visibility = View.VISIBLE
        raiz.visibility = View.INVISIBLE
        campoBusca.requestFocus()
        campoBusca.post { act.getSystemService(InputMethodManager::class.java)?.showSoftInput(campoBusca, InputMethodManager.SHOW_IMPLICIT) }
    }

    private fun fecharLocalizar() {
        if (barraBusca.visibility != View.VISIBLE) return
        esconderTeclado(campoBusca)
        campoBusca.setText("")
        web.clearMatches()
        barraBusca.visibility = View.GONE
        raiz.visibility = View.VISIBLE
    }
}
