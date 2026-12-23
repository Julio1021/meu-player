package com.meuapp.player

import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ProgressBar
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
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

/**
 * Navegador moderno (GeckoView, o motor do Firefox) — só na versão compatível do app.
 * Etapa 1: navegar e entrar nos sites (o login fica guardado neste navegador).
 * Não mexe na aba Site nem no navegador interno do celular.
 */
class GeckoActivity : AppCompatActivity() {
    private lateinit var gecko: GeckoView
    private lateinit var endereco: EditText
    private lateinit var progresso: ProgressBar
    private lateinit var barra: LinearLayout
    private var sessao: GeckoSession? = null
    private var podeVoltar = false
    private var telaCheia = false
    private var urlAtual: String = ""

    private fun dp(v: Int) = Ui.dp(this, v.toFloat())
    private fun cor(id: Int) = Ui.cor(this, id)
    private val prefs by lazy { getSharedPreferences("navegador_moderno", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val raiz = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(cor(R.color.mp_fundo)) }

        barra = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        barra.addView(botao(R.drawable.ic_fechar, "Fechar o navegador moderno") { finish() }, LinearLayout.LayoutParams(dp(44), dp(44)))
        endereco = EditText(this).apply {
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
        barra.addView(endereco, LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginStart = dp(4); marginEnd = dp(4) })
        barra.addView(botao(R.drawable.ms_atualizar, "Recarregar") { sessao?.reload() }, LinearLayout.LayoutParams(dp(44), dp(44)))
        raiz.addView(barra, LinearLayout.LayoutParams(-1, -2))

        progresso = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100; progressTintList = ColorStateList.valueOf(cor(R.color.mp_destaque)); visibility = View.INVISIBLE
        }
        raiz.addView(progresso, LinearLayout.LayoutParams(-1, dp(3)))

        gecko = GeckoView(this)
        raiz.addView(gecko, LinearLayout.LayoutParams(-1, 0, 1f))
        Ui.margensDoSistema(raiz, topo = true, baixo = true)
        setContentView(raiz)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    telaCheia -> sessao?.exitFullScreen()
                    podeVoltar -> sessao?.goBack()
                    else -> finish()
                }
            }
        })

        if (!abrirSessao()) return
        val pedido = intent.getStringExtra("url")?.takeIf { it.isNotBlank() }
        irPara(pedido ?: prefs.getString("ultima", null) ?: "https://www.google.com/")
    }

    private fun botao(icone: Int, nome: String, f: () -> Unit) = ImageButton(this).apply {
        setImageResource(icone); contentDescription = nome
        imageTintList = ColorStateList.valueOf(cor(R.color.mp_icone))
        background = Ui.toqueSobre(0, dp(22).toFloat())
        setOnClickListener { f() }
    }

    /** Liga o motor e a aba. Se o motor não abrir neste celular, avisa e fecha (o app segue normal). */
    private fun abrirSessao(): Boolean {
        val runtime = try { GeckoRuntime.getDefault(applicationContext) } catch (e: Throwable) {
            Registro.erro(this, "Navegador moderno", "o motor não abriu: ${e.javaClass.simpleName}: ${e.message}")
            AlertDialog.Builder(this).setTitle("Navegador moderno")
                .setMessage("O navegador moderno não conseguiu abrir neste celular.")
                .setPositiveButton("OK") { _, _ -> finish() }.setOnCancelListener { finish() }.show()
            return false
        }
        val s = GeckoSession(GeckoSessionSettings.Builder()
            .userAgentMode(GeckoSessionSettings.USER_AGENT_MODE_MOBILE)
            .build())
        s.navigationDelegate = navegacao
        s.progressDelegate = andamento
        s.contentDelegate = conteudo
        s.promptDelegate = Perguntas()
        s.permissionDelegate = permissoes
        s.open(runtime)
        gecko.setSession(s)
        sessao = s
        return true
    }

    /** Texto da barra: endereço (com ou sem https://) ou pesquisa no Google. */
    private fun irPara(t: String) {
        val texto = t.trim(); if (texto.isEmpty()) return
        val url = when {
            Regex("^(?i)(https?|about|file|data):").containsMatchIn(texto) -> texto
            !texto.contains(' ') && Regex("^[\\w-]+(\\.[\\w-]+)+(:\\d+)?(/.*)?$").matches(texto) -> "https://$texto"
            else -> "https://www.google.com/search?q=" + Uri.encode(texto)
        }
        esconderTeclado()
        endereco.clearFocus()
        sessao?.loadUri(url)
    }

    private fun esconderTeclado() {
        (getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager)?.hideSoftInputFromWindow(endereco.windowToken, 0)
    }

    // ---------------------------------------------------------------- navegação

    private val navegacao = object : GeckoSession.NavigationDelegate {
        override fun onLocationChange(session: GeckoSession, url: String?, perms: MutableList<ContentPermission>, hasUserGesture: Boolean) {
            urlAtual = url.orEmpty()
            if (!endereco.hasFocus()) endereco.setText(urlAtual)
            if (urlAtual.startsWith("http")) prefs.edit().putString("ultima", urlAtual).apply()
        }

        override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) { podeVoltar = canGoBack }

        /** Links de app (intent:, mailto:, tel:, market:…) abrem fora; páginas comuns seguem aqui. */
        override fun onLoadRequest(session: GeckoSession, request: GeckoSession.NavigationDelegate.LoadRequest): GeckoResult<AllowOrDeny>? {
            val u = request.uri
            val esquema = u.substringBefore(':').lowercase()
            if (esquema in setOf("http", "https", "about", "data", "blob", "file", "moz-extension", "resource", "javascript")) return GeckoResult.fromValue(AllowOrDeny.ALLOW)
            runCatching {
                val i = if (esquema == "intent") Intent.parseUri(u, Intent.URI_INTENT_SCHEME) else Intent(Intent.ACTION_VIEW, Uri.parse(u))
                i.addCategory(Intent.CATEGORY_BROWSABLE); i.component = null; i.selector = null
                startActivity(i)
            }
            return GeckoResult.fromValue(AllowOrDeny.DENY)
        }

        /** Link que abriria outra janela (target=_blank, login em janela): abre nesta mesma. */
        override fun onNewSession(session: GeckoSession, uri: String): GeckoResult<GeckoSession>? {
            session.loadUri(uri)
            return null
        }
    }

    private val andamento = object : GeckoSession.ProgressDelegate {
        override fun onPageStart(session: GeckoSession, url: String) {
            progresso.progress = 5; progresso.visibility = View.VISIBLE
        }
        override fun onProgressChange(session: GeckoSession, progress: Int) {
            progresso.progress = progress
            progresso.visibility = if (progress in 1..99) View.VISIBLE else View.INVISIBLE
        }
        override fun onPageStop(session: GeckoSession, success: Boolean) { progresso.visibility = View.INVISIBLE }
    }

    private val conteudo = object : GeckoSession.ContentDelegate {
        override fun onFullScreen(session: GeckoSession, fullScreen: Boolean) { modoTelaCheia(fullScreen) }

        /** Arquivo para baixar: nesta etapa ainda não (fica para a próxima). */
        override fun onExternalResponse(session: GeckoSession, response: WebResponse) {
            Ui.aviso(this@GeckoActivity, "Baixar arquivos pelo navegador moderno chega na próxima etapa")
            runCatching { response.body?.close() }
        }

        /** O motor da página caiu (falta de memória): abre de novo no mesmo endereço. */
        override fun onCrash(session: GeckoSession) { reabrir() }
        override fun onKill(session: GeckoSession) { reabrir() }
    }

    private fun reabrir() {
        val volta = urlAtual
        runCatching { gecko.releaseSession(); sessao?.close() }
        sessao = null
        if (abrirSessao() && volta.isNotBlank()) sessao?.loadUri(volta)
    }

    private fun modoTelaCheia(sim: Boolean) {
        telaCheia = sim
        barra.visibility = if (sim) View.GONE else View.VISIBLE
        progresso.visibility = if (sim) View.GONE else View.INVISIBLE
        val c = WindowCompat.getInsetsController(window, window.decorView)
        if (sim) {
            c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            c.hide(WindowInsetsCompat.Type.systemBars())
        } else c.show(WindowInsetsCompat.Type.systemBars())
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
            AlertDialog.Builder(this@GeckoActivity).setTitle(prompt.title).setMessage(prompt.message)
                .setPositiveButton("OK") { _, _ -> }
                .setOnDismissListener { if (!prompt.isComplete) r.complete(prompt.dismiss()) }.show()
            return r
        }

        override fun onButtonPrompt(session: GeckoSession, prompt: PromptDelegate.ButtonPrompt): GeckoResult<PromptDelegate.PromptResponse>? {
            val r = GeckoResult<PromptDelegate.PromptResponse>()
            var feito = false
            AlertDialog.Builder(this@GeckoActivity).setTitle(prompt.title).setMessage(prompt.message)
                .setPositiveButton("OK") { _, _ -> feito = true; r.complete(prompt.confirm(PromptDelegate.ButtonPrompt.Type.POSITIVE)) }
                .setNegativeButton("Cancelar") { _, _ -> feito = true; r.complete(prompt.confirm(PromptDelegate.ButtonPrompt.Type.NEGATIVE)) }
                .setOnDismissListener { if (!feito) r.complete(prompt.dismiss()) }.show()
            return r
        }

        override fun onTextPrompt(session: GeckoSession, prompt: PromptDelegate.TextPrompt): GeckoResult<PromptDelegate.PromptResponse>? {
            val r = GeckoResult<PromptDelegate.PromptResponse>()
            var feito = false
            val campo = EditText(this@GeckoActivity).apply { setText(prompt.defaultValue.orEmpty()); setSingleLine() }
            AlertDialog.Builder(this@GeckoActivity).setTitle(prompt.title ?: prompt.message).setMessage(if (prompt.title != null) prompt.message else null)
                .setView(FrameLayout(this@GeckoActivity).apply { setPadding(dp(20), 0, dp(20), 0); addView(campo) })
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
            val b = AlertDialog.Builder(this@GeckoActivity).setTitle(prompt.title)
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

    override fun onDestroy() {
        runCatching { gecko.releaseSession(); sessao?.close() }
        sessao = null
        super.onDestroy()
    }
}
