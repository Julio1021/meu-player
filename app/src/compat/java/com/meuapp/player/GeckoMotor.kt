package com.meuapp.player

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ProgressBar
import androidx.appcompat.app.AlertDialog
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.PermissionDelegate.ContentPermission
import org.mozilla.geckoview.GeckoSession.PromptDelegate
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.WebResponse
import org.mozilla.geckoview.WebRequestError

/**
 * Navegador moderno (GeckoView, o motor do Firefox) — só na versão compatível do app.
 * Uma barra (endereço, recarregar, menu ou X) + a página. Usado na aba Site e na tela própria.
 * O construtor falha (e quem chamou segue com o navegador do celular) se o motor não abrir.
 */
class GeckoMotor(private val act: Activity, private val ouvinte: OuvinteMotor) : MotorModerno {
    private val gecko = GeckoView(act)
    private val endereco = EditText(act)
    private val progresso = ProgressBar(act, null, android.R.attr.progressBarStyleHorizontal)
    private val barra = LinearLayout(act)
    private var sessao: GeckoSession? = null
    private var podeVoltar = false
    private var telaCheia = false
    private var urlAtual = ""
    private var ultimoY = 0
    private var pronto = false
    private var aAbrir: String? = null
    private val prefs = act.getSharedPreferences("navegador_moderno", Context.MODE_PRIVATE)

    private fun dp(v: Int) = Ui.dp(act, v.toFloat())
    private fun cor(id: Int) = Ui.cor(act, id)

    override val view: View = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(cor(R.color.mp_fundo)) }
    override val url get() = urlAtual

    init {
        val raiz = view as LinearLayout
        barra.orientation = LinearLayout.HORIZONTAL; barra.gravity = Gravity.CENTER_VERTICAL
        barra.setBackgroundColor(cor(R.color.mp_superficie))
        barra.setPadding(dp(4), dp(4), dp(4), dp(4))
        ouvinte.fecharTela?.let { f -> barra.addView(botao(R.drawable.ic_fechar, "Fechar o navegador moderno") { f() }, LinearLayout.LayoutParams(dp(44), dp(44))) }
        endereco.apply {
            setSingleLine(); textSize = 14f
            setTextColor(cor(R.color.mp_texto)); setHintTextColor(cor(R.color.mp_texto2))
            hint = "Endereço ou pesquisa"
            background = Ui.fundo(cor(R.color.mp_superficie2), dp(20).toFloat())
            setPadding(dp(14), dp(8), dp(14), dp(8))
            imeOptions = EditorInfo.IME_ACTION_GO
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
            setSelectAllOnFocus(true)
            setOnEditorActionListener { _, acao, ev ->
                if (acao == EditorInfo.IME_ACTION_GO || ev?.keyCode == KeyEvent.KEYCODE_ENTER) { irPara(text.toString()); true } else false
            }
        }
        barra.addView(endereco, LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginStart = dp(8); marginEnd = dp(4) })
        barra.addView(botao(R.drawable.ms_atualizar, "Recarregar") { sessao?.reload() }, LinearLayout.LayoutParams(dp(44), dp(44)))
        barra.addView(botao(R.drawable.ms_mais_opcoes, "Mais opções") { v -> menu(v) }, LinearLayout.LayoutParams(dp(44), dp(44)))
        raiz.addView(barra, LinearLayout.LayoutParams(-1, -2))

        progresso.max = 100; progresso.progressTintList = ColorStateList.valueOf(cor(R.color.mp_destaque)); progresso.visibility = View.INVISIBLE
        raiz.addView(progresso, LinearLayout.LayoutParams(-1, dp(3)))
        raiz.addView(gecko, LinearLayout.LayoutParams(-1, 0, 1f))
        // a sessão só abre no fim da classe (último init), depois de os delegados existirem
    }

    /** Registro curto do que aconteceu na navegação (para o relatório da Saúde). */
    private fun anotar(t: String, erro: Boolean = false) {
        if (erro) Registro.erro(act, "Navegador moderno", t) else Registro.info(act, "Navegador moderno", t)
        if (erro) prefs.edit().putString("nav_erro", t).putLong("nav_erro_em", System.currentTimeMillis()).apply()
    }

    private fun resumo(u: String) = runCatching { Uri.parse(u).let { (it.host ?: "") + (it.path ?: "").take(40) } }.getOrDefault(u.take(60))

    private fun botao(icone: Int, nome: String, f: (View) -> Unit) = ImageButton(act).apply {
        setImageResource(icone); contentDescription = nome
        imageTintList = ColorStateList.valueOf(cor(R.color.mp_icone))
        background = Ui.toqueSobre(0, dp(22).toFloat())
        setOnClickListener { f(it) }
    }

    private fun menu(ancora: View) {
        val p = PopupMenu(act, ancora)
        if (ouvinte.adicionarCurso != null) p.menu.add(0, 4, 0, "Adicionar este curso às Playlists")
        p.menu.add(0, 1, 0, "Copiar endereço")
        p.menu.add(0, 2, 1, "Compartilhar")
        if (ouvinte.desligar != null) p.menu.add(0, 3, 2, "Usar o navegador do celular")
        p.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> { (act.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)?.setPrimaryClip(ClipData.newPlainText("endereço", urlAtual))
                    Ui.aviso(act, "Endereço copiado") }
                2 -> runCatching { act.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, urlAtual), "Compartilhar")) }
                3 -> ouvinte.desligar?.invoke()
                4 -> ouvinte.adicionarCurso?.invoke()
            }
            true
        }
        p.show()
    }

    private fun abrirSessao() {
        val runtime = GeckoRuntime.getDefault(act.applicationContext)
        val s = GeckoSession(GeckoSessionSettings.Builder().userAgentMode(GeckoSessionSettings.USER_AGENT_MODE_MOBILE).build())
        s.navigationDelegate = navegacao
        s.progressDelegate = andamento
        s.contentDelegate = conteudo
        s.promptDelegate = Perguntas()
        s.permissionDelegate = permissoes
        s.scrollDelegate = rolagem
        s.open(runtime)
        gecko.setSession(s)
        sessao = s
        // a primeira página espera a ponte do login ficar pronta (até 4 s), para nada escapar
        GeckoPonte.iniciar(act, runtime) {
            pronto = true
            aAbrir?.let { aAbrir = null; irPara(it) }
        }
    }

    override fun abrir(url: String) { if (pronto) irPara(url) else aAbrir = url }

    /** Texto da barra: endereço (com ou sem https://) ou pesquisa no Google. */
    private fun irPara(t: String) {
        val texto = t.trim(); if (texto.isEmpty()) return
        val url = when {
            Regex("^(?i)(https?|about|file|data):").containsMatchIn(texto) -> texto
            !texto.contains(' ') && Regex("^[\\w-]+(\\.[\\w-]+)+(:\\d+)?(/.*)?$").matches(texto) -> "https://$texto"
            else -> "https://www.google.com/search?q=" + Uri.encode(texto)
        }
        (act.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)?.hideSoftInputFromWindow(endereco.windowToken, 0)
        endereco.clearFocus()
        sessao?.loadUri(url)
    }

    override fun voltar(): Boolean = when {
        telaCheia -> { sessao?.exitFullScreen(); true }
        podeVoltar -> { sessao?.goBack(); true }
        else -> false
    }

    override fun fechar() {
        runCatching { gecko.releaseSession(); sessao?.close() }
        sessao = null
    }

    // ---------------------------------------------------------------- navegação

    private val navegacao = object : GeckoSession.NavigationDelegate {
        override fun onLocationChange(session: GeckoSession, url: String?, perms: MutableList<ContentPermission>, hasUserGesture: Boolean) {
            urlAtual = url.orEmpty()
            if (!endereco.hasFocus()) endereco.setText(urlAtual)
            if (urlAtual.startsWith("http")) prefs.edit().putString("ultima", urlAtual).apply()
            GeckoPonte.mudouEndereco(urlAtual)
        }

        override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) { podeVoltar = canGoBack }

        /** Links de app (intent:, mailto:, tel:, market:…) abrem fora; páginas comuns seguem aqui. */
        override fun onLoadRequest(session: GeckoSession, request: GeckoSession.NavigationDelegate.LoadRequest): GeckoResult<AllowOrDeny>? {
            val u = request.uri
            val esquema = u.substringBefore(':').lowercase()
            if (esquema in setOf("http", "https", "about", "data", "blob", "file", "moz-extension", "resource", "javascript")) {
                // link que abriria outra janela (resultado de pesquisa, target=_blank): abre nesta mesma
                if (request.target == GeckoSession.NavigationDelegate.TARGET_WINDOW_NEW && (esquema == "http" || esquema == "https")) {
                    anotar("abrindo na mesma janela: ${resumo(u)}")
                    view.post { session.loadUri(u) }
                    return GeckoResult.fromValue(AllowOrDeny.DENY)
                }
                return GeckoResult.fromValue(AllowOrDeny.ALLOW)
            }
            runCatching {
                val i = if (esquema == "intent") Intent.parseUri(u, Intent.URI_INTENT_SCHEME) else Intent(Intent.ACTION_VIEW, Uri.parse(u))
                i.addCategory(Intent.CATEGORY_BROWSABLE); i.component = null; i.selector = null
                act.startActivity(i)
            }
            return GeckoResult.fromValue(AllowOrDeny.DENY)
        }

        /** Link que abriria outra janela (target=_blank, login em janela): abre nesta mesma. */
        override fun onNewSession(session: GeckoSession, uri: String): GeckoResult<GeckoSession>? {
            // o motor não deixa carregar dentro deste aviso: carrega logo depois, nesta mesma janela
            if (uri.startsWith("http")) view.post { session.loadUri(uri) }
            return null
        }

        /** A página não abriu: mostra o motivo (sem isto a tela ficava parada, sem aviso). */
        override fun onLoadError(session: GeckoSession, uri: String?, error: WebRequestError): GeckoResult<String>? {
            val motivo = when (error.category) {
                WebRequestError.ERROR_CATEGORY_NETWORK -> "sem conexão com o site"
                WebRequestError.ERROR_CATEGORY_SECURITY -> "problema de segurança (certificado) no site"
                WebRequestError.ERROR_CATEGORY_URI -> "endereço inválido"
                WebRequestError.ERROR_CATEGORY_PROXY -> "problema de proxy"
                WebRequestError.ERROR_CATEGORY_CONTENT -> "conteúdo que não deu para mostrar"
                else -> "erro ${error.code}"
            }
            anotar("não abriu ${resumo(uri.orEmpty())}: $motivo (${error.code})", erro = true)
            val alvo = uri.orEmpty().replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;")
            val html = "<!DOCTYPE html><meta charset='utf-8'><meta name='viewport' content='width=device-width'>" +
                "<body style='font-family:sans-serif;padding:28px;color:#333'><h2>A página não abriu</h2><p>Motivo: $motivo.</p>" +
                "<p><a href=\"$alvo\" style='display:inline-block;padding:12px 18px;background:#1565c0;color:#fff;border-radius:22px;text-decoration:none'>Tentar de novo</a></p></body>"
            return GeckoResult.fromValue("data:text/html;base64," + android.util.Base64.encodeToString(html.toByteArray(), android.util.Base64.NO_WRAP))
        }
    }

    private val andamento = object : GeckoSession.ProgressDelegate {
        override fun onPageStart(session: GeckoSession, url: String) { progresso.progress = 5; progresso.visibility = View.VISIBLE }
        override fun onProgressChange(session: GeckoSession, progress: Int) {
            progresso.progress = progress
            progresso.visibility = if (progress in 1..99) View.VISIBLE else View.INVISIBLE
        }
        override fun onPageStop(session: GeckoSession, success: Boolean) {
            progresso.visibility = View.INVISIBLE
            if (success && urlAtual.startsWith("http")) GeckoPonte.paginaCarregada(urlAtual)
        }
    }

    private val rolagem = object : GeckoSession.ScrollDelegate {
        override fun onScrollChanged(session: GeckoSession, scrollX: Int, scrollY: Int) {
            val dy = scrollY - ultimoY; ultimoY = scrollY
            if (dy != 0) ouvinte.rolou(dy)
        }
    }

    private val conteudo = object : GeckoSession.ContentDelegate {
        override fun onFullScreen(session: GeckoSession, fullScreen: Boolean) { modoTelaCheia(fullScreen) }

        /** Arquivo para baixar: ainda não (fica para uma próxima etapa). */
        override fun onExternalResponse(session: GeckoSession, response: WebResponse) {
            Ui.aviso(act, "Baixar arquivos pelo navegador moderno chega numa próxima etapa")
            runCatching { response.body?.close() }
        }

        /** O motor da página caiu (falta de memória): abre de novo no mesmo endereço. */
        override fun onCrash(session: GeckoSession) { reabrir() }
        override fun onKill(session: GeckoSession) { reabrir() }
    }

    private fun reabrir() {
        val volta = urlAtual
        fechar()
        runCatching { abrirSessao() }.onFailure { Registro.erro(act, "Navegador moderno", "não reabriu: ${it.message}") }
        if (volta.isNotBlank()) sessao?.loadUri(volta)
    }

    private fun modoTelaCheia(sim: Boolean) {
        telaCheia = sim
        barra.visibility = if (sim) View.GONE else View.VISIBLE
        progresso.visibility = if (sim) View.GONE else View.INVISIBLE
        val c = WindowCompat.getInsetsController(act.window, act.window.decorView)
        if (sim) {
            c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            c.hide(WindowInsetsCompat.Type.systemBars())
        } else c.show(WindowInsetsCompat.Type.systemBars())
        ouvinte.telaCheia(sim)
    }

    // ---------------------------------------------------------------- permissões da página

    private val permissoes = object : GeckoSession.PermissionDelegate {
        override fun onContentPermissionRequest(session: GeckoSession, perm: ContentPermission): GeckoResult<Int>? {
            val sim = perm.permission == GeckoSession.PermissionDelegate.PERMISSION_AUTOPLAY_AUDIBLE ||
                perm.permission == GeckoSession.PermissionDelegate.PERMISSION_AUTOPLAY_INAUDIBLE ||
                perm.permission == GeckoSession.PermissionDelegate.PERMISSION_MEDIA_KEY_SYSTEM_ACCESS ||
                perm.permission == GeckoSession.PermissionDelegate.PERMISSION_PERSISTENT_STORAGE
            return GeckoResult.fromValue(if (sim) ContentPermission.VALUE_ALLOW else ContentPermission.VALUE_DENY)
        }
    }

    // ---------------------------------------------------------------- janelas da página (alertas, listas)

    private inner class Perguntas : PromptDelegate {
        override fun onAlertPrompt(session: GeckoSession, prompt: PromptDelegate.AlertPrompt): GeckoResult<PromptDelegate.PromptResponse>? {
            val r = GeckoResult<PromptDelegate.PromptResponse>()
            AlertDialog.Builder(act).setTitle(prompt.title).setMessage(prompt.message)
                .setPositiveButton("OK") { _, _ -> }
                .setOnDismissListener { if (!prompt.isComplete) r.complete(prompt.dismiss()) }.show()
            return r
        }

        override fun onButtonPrompt(session: GeckoSession, prompt: PromptDelegate.ButtonPrompt): GeckoResult<PromptDelegate.PromptResponse>? {
            val r = GeckoResult<PromptDelegate.PromptResponse>()
            var feito = false
            AlertDialog.Builder(act).setTitle(prompt.title).setMessage(prompt.message)
                .setPositiveButton("OK") { _, _ -> feito = true; r.complete(prompt.confirm(PromptDelegate.ButtonPrompt.Type.POSITIVE)) }
                .setNegativeButton("Cancelar") { _, _ -> feito = true; r.complete(prompt.confirm(PromptDelegate.ButtonPrompt.Type.NEGATIVE)) }
                .setOnDismissListener { if (!feito) r.complete(prompt.dismiss()) }.show()
            return r
        }

        override fun onTextPrompt(session: GeckoSession, prompt: PromptDelegate.TextPrompt): GeckoResult<PromptDelegate.PromptResponse>? {
            val r = GeckoResult<PromptDelegate.PromptResponse>()
            var feito = false
            val campo = EditText(act).apply { setText(prompt.defaultValue.orEmpty()); setSingleLine() }
            AlertDialog.Builder(act).setTitle(prompt.title ?: prompt.message).setMessage(if (prompt.title != null) prompt.message else null)
                .setView(FrameLayout(act).apply { setPadding(dp(20), 0, dp(20), 0); addView(campo) })
                .setPositiveButton("OK") { _, _ -> feito = true; r.complete(prompt.confirm(campo.text.toString())) }
                .setNegativeButton("Cancelar") { _, _ -> }
                .setOnDismissListener { if (!feito) r.complete(prompt.dismiss()) }.show()
            return r
        }

        /** Listas de escolha da página (<select>): sem isto, tocar numa lista não faria nada. */
        override fun onChoicePrompt(session: GeckoSession, prompt: PromptDelegate.ChoicePrompt): GeckoResult<PromptDelegate.PromptResponse>? {
            val r = GeckoResult<PromptDelegate.PromptResponse>()
            val itens = ArrayList<PromptDelegate.ChoicePrompt.Choice>()
            fun juntar(cs: Array<PromptDelegate.ChoicePrompt.Choice>?) {
                cs?.forEach { c -> if (c.items != null) juntar(c.items) else if (!c.separator) itens.add(c) }
            }
            juntar(prompt.choices)
            val nomes = itens.map { it.label }.toTypedArray()
            var feito = false
            val b = AlertDialog.Builder(act).setTitle(prompt.title)
            if (prompt.type == PromptDelegate.ChoicePrompt.Type.MULTIPLE) {
                val marcados = BooleanArray(itens.size) { itens[it].selected }
                b.setMultiChoiceItems(nomes, marcados) { _, i, v -> marcados[i] = v }
                    .setPositiveButton("OK") { _, _ ->
                        feito = true
                        r.complete(prompt.confirm(itens.filterIndexed { i, c -> marcados[i] && !c.disabled }.map { it.id }.toTypedArray()))
                    }
            } else {
                b.setSingleChoiceItems(nomes, itens.indexOfFirst { it.selected }) { d, i ->
                    if (itens[i].disabled) return@setSingleChoiceItems
                    feito = true; r.complete(prompt.confirm(itens[i])); d.dismiss()
                }
            }
            b.setOnDismissListener { if (!feito) r.complete(prompt.dismiss()) }.show()
            return r
        }
    }

    // Por último, de propósito: em Kotlin as propriedades são criadas na ordem em que aparecem.
    // Abrir a sessão antes daria a ela delegados vazios (sem aviso de troca de página, de
    // carregamento, de erro, de tela cheia…). Se o motor não abrir, a exceção sobe e quem chamou
    // segue com o navegador do celular.
    init { abrirSessao() }
}
