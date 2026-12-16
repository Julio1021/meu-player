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
        campo.setText(if (h.isNotEmpty()) h else urlAtual)
        mostrarIcone()
    }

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
        if (vazio) {
            // página inicial: favoritos e atalhos em blocos com o ícone do site; depois as recentes
            blocos(favs, atalhos)
            val r = recs.filterNot { it.first.trimEnd('/') == urlAtual.trimEnd('/') }.take(6)
            if (r.isNotEmpty()) {
                sugestoes.addView(Ui.rotulo(act, "Recentes").apply { setPadding(dp(20), dp(14), dp(20), dp(4)) })
                r.forEach { (u, t) -> linha(R.drawable.ms_historico, t.ifBlank { host(u) }, host(u), u) { abrir(u) } }
            }
            if (urlAtual.startsWith("http")) linha(R.drawable.ms_copiar, "Copiar endereço desta página", host(urlAtual), null) {
                act.getSystemService(android.content.ClipboardManager::class.java)
                    .setPrimaryClip(android.content.ClipData.newPlainText("Link", urlAtual))
                Ui.aviso(act, "Link copiado"); sairEdicao()
            }
            return
        }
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

    }

    /** Grade de blocos (4 por linha): favoritos primeiro, depois os atalhos. Segurar um favorito tira dos favoritos. */
    private fun blocos(favs: List<Pair<String, String>>, atalhos: List<Pair<String, String>>) {
        val itens = (favs.map { Triple(it.first, it.second, true) } + atalhos.map { Triple(it.first, it.second, false) })
            .distinctBy { it.first.trimEnd('/') }.take(12)
        if (itens.isEmpty()) return
        sugestoes.addView(Ui.rotulo(act, if (favs.isEmpty()) "Atalhos" else "Favoritos e atalhos").apply { setPadding(dp(20), dp(10), dp(20), dp(8)) })
        itens.chunked(4).forEach { fila ->
            val l = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(10), 0, dp(10), dp(6)) }
            fila.forEach { (u, t, fav) ->
                val h = host(u)
                val bloco = LinearLayout(act).apply {
                    orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(dp(4), dp(8), dp(4), dp(6)); background = toque(false); isClickable = true
                    contentDescription = t.ifBlank { h }
                    setOnClickListener { abrir(u) }
                    if (fav) setOnLongClickListener {
                        com.google.android.material.dialog.MaterialAlertDialogBuilder(act)
                            .setTitle(t.ifBlank { h }).setMessage("Tirar dos favoritos?")
                            .setPositiveButton("Tirar") { _, _ -> MenuSite.desfavoritar(act, u); montarSugestoes("") }
                            .setNegativeButton("Cancelar", null).show()
                        true
                    }
                }
                val quadro = FrameLayout(act).apply { background = Ui.fundo(cor(R.color.mp_superficie2), dp(16).toFloat()) }
                val bmp = iconeDe(h)
                if (bmp != null) quadro.addView(ImageView(act).apply { setImageBitmap(bmp); scaleType = ImageView.ScaleType.FIT_CENTER },
                    FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER))
                else quadro.addView(Ui.texto(act, (t.ifBlank { h }).trim().take(1).uppercase(), 20f, R.color.mp_destaque, true).apply { gravity = Gravity.CENTER },
                    FrameLayout.LayoutParams(-1, -1))
                if (fav) quadro.addView(ImageView(act).apply {
                    setImageResource(R.drawable.ms_estrela); imageTintList = ColorStateList.valueOf(cor(R.color.mp_destaque))
                }, FrameLayout.LayoutParams(dp(12), dp(12), Gravity.END or Gravity.TOP).apply { setMargins(0, dp(4), dp(4), 0) })
                bloco.addView(quadro, LinearLayout.LayoutParams(dp(52), dp(52)))
                bloco.addView(Ui.texto(act, t.ifBlank { h }, 11.5f, R.color.mp_texto).apply {
                    maxLines = 2; ellipsize = TextUtils.TruncateAt.END; gravity = Gravity.CENTER; setPadding(0, dp(5), 0, 0)
                }, LinearLayout.LayoutParams(-1, -2))
                l.addView(bloco, LinearLayout.LayoutParams(0, -2, 1f))
            }
            repeat(4 - fila.size) { l.addView(View(act), LinearLayout.LayoutParams(0, 1, 1f)) }
            sugestoes.addView(l)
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
