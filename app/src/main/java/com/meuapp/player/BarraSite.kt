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
    topo: FrameLayout,
    private val areaWeb: FrameLayout,
    private val abrirMenu: () -> Unit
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

    // sugestões (por cima da página enquanto digita)
    private val sugestoes = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(6), 0, dp(120)) }
    private val painel = ScrollView(act).apply {
        setBackgroundColor(cor(R.color.mp_fundo)); visibility = View.GONE; isFillViewport = true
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
        if (bmp != null && h.isNotEmpty()) { icones[h] = bmp; if (!campo.hasFocus()) mostrarIcone() }
    }

    /** Esconde a barra (player em tela cheia) ou mostra de novo. */
    fun visivel(v: Boolean) {
        val pai = raiz.parent as? View ?: return
        pai.visibility = if (v) View.VISIBLE else View.GONE
        if (!v) { if (campo.hasFocus()) sairEdicao(); fecharLocalizar() }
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
        campo.setText(if (h.isNotEmpty()) h else urlAtual)
        mostrarIcone()
    }

    private fun mostrarIcone() {
        val bmp = icones[host(urlAtual)]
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
        campo.selectAll()
        icone.setImageResource(R.drawable.ms_buscar); icone.imageTintList = ColorStateList.valueOf(cor(R.color.mp_texto2))
        recarregar.setImageResource(R.drawable.ic_fechar); recarregar.contentDescription = "Limpar"
        menu.visibility = View.GONE
        montarSugestoes("")
        painel.visibility = View.VISIBLE
        painel.scrollTo(0, 0)
        campo.post { act.getSystemService(InputMethodManager::class.java)?.showSoftInput(campo, InputMethodManager.SHOW_IMPLICIT) }
    }

    /** Sai da edição devolvendo o foco à página (sem o campo pegar o foco de volta). */
    private fun sairEdicao() {
        if (!campo.isFocusable) return
        campo.isFocusableInTouchMode = false; campo.isFocusable = false
        web.requestFocus()
    }

    private fun terminarEdicao() {
        painel.visibility = View.GONE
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

    /** Lista de sugestões: pesquisar/abrir o digitado, favoritos, recentes e atalhos que combinam. */
    private fun montarSugestoes(digitado: String) {
        sugestoes.removeAllViews()
        val q = digitado.trim()
        val vazio = q.isEmpty() || q == urlAtual
        val qn = semAcento(q)
        if (!vazio) {
            val destino = MenuSite.endereco(q)
            val pesquisa = destino.startsWith("https://www.google.com/search")
            linha(if (pesquisa) R.drawable.ms_buscar else R.drawable.ms_abrir_fora,
                if (pesquisa) "Pesquisar “$q”" else "Abrir $q", if (pesquisa) "Google" else host(destino), null) { abrir(destino) }
        }
        val favs = MenuSite.favoritos(act)
        val recs = MenuSite.recentes(act)
        val atalhos = MenuSite.atalhos().map { (n, u, _) -> u to n }
        fun combina(u: String, t: String) = vazio || semAcento(t).contains(qn) || u.lowercase().contains(qn)
        val vistos = HashSet<String>()
        fun grupo(titulo: String, l: List<Pair<String, String>>, ic: Int) {
            val f = l.filter { (u, t) -> combina(u, t) && vistos.add(u.trimEnd('/')) }.take(if (vazio) 8 else 5)
            if (f.isEmpty()) return
            sugestoes.addView(Ui.rotulo(act, titulo).apply { setPadding(dp(20), dp(14), dp(20), dp(4)) })
            f.forEach { (u, t) -> linha(ic, t.ifBlank { host(u) }, host(u), u) { abrir(u) } }
        }
        grupo("Favoritos", favs, R.drawable.ms_estrela)
        grupo("Atalhos", atalhos, R.drawable.ms_inicio)
        grupo("Recentes", recs, R.drawable.ms_historico)
        if (vazio && urlAtual.startsWith("http")) {
            // copiar o endereço atual sem precisar selecionar
            linha(R.drawable.ms_copiar, "Copiar endereço desta página", host(urlAtual), null) {
                act.getSystemService(android.content.ClipboardManager::class.java)
                    .setPrimaryClip(android.content.ClipData.newPlainText("Link", urlAtual))
                Ui.aviso(act, "Link copiado"); sairEdicao()
            }
        }
    }

    private fun linha(ic: Int, titulo: String, sub: String, preencher: String?, f: () -> Unit) {
        val l = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(10), dp(6), dp(10)); background = toque(false); isClickable = true
            setOnClickListener { f() }
        }
        l.addView(ImageView(act).apply { setImageResource(ic); imageTintList = ColorStateList.valueOf(cor(R.color.mp_icone)) },
            LinearLayout.LayoutParams(dp(20), dp(20)))
        val tx = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), 0, dp(6), 0) }
        tx.addView(Ui.texto(act, titulo, 14.5f, R.color.mp_texto).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        if (sub.isNotBlank()) tx.addView(Ui.texto(act, sub, 12f, R.color.mp_texto2).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        l.addView(tx, LinearLayout.LayoutParams(0, -2, 1f))
        // seta "↖": põe o endereço no campo para editar antes de abrir
        if (preencher != null) l.addView(botao(R.drawable.ms_editar, "Editar este endereço") {
            campo.setText(preencher); campo.setSelection(campo.text.length)
        }, LinearLayout.LayoutParams(dp(40), dp(40)))
        sugestoes.addView(l)
    }

    // ---------------------------------------------------------------- localizar na página

    fun localizar() {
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
