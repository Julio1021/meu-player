package com.meuapp.navegador

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Bundle
import android.util.Log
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
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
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
import org.mozilla.geckoview.WebRequestError
import org.mozilla.geckoview.WebResponse

/**
 * Navegador Moderno: app separado (motor do Firefox) que o Meu Player abre para os sites que o
 * navegador interno do celular não consegue mostrar (ex.: o Gran num WebView antigo).
 * O Meu Player manda o endereço (extra "url"); o botão da esquerda volta ao Meu Player.
 */
class NavegadorActivity : AppCompatActivity() {
    companion object {
        const val MEU_PLAYER = "com.meuapp.player"
        const val INICIAL = "https://www.google.com/"
    }

    private val act get() = this
    private lateinit var gecko: GeckoView
    private lateinit var endereco: EditText
    private lateinit var progresso: ProgressBar
    private lateinit var barra: LinearLayout
    private var sessao: GeckoSession? = null
    private var podeVoltar = false
    private var telaCheia = false
    private var urlAtual = ""
    private val prefs by lazy { getSharedPreferences("navegador", MODE_PRIVATE) }

    private fun dp(v: Int) = (v * resources.displayMetrics.density + 0.5f).toInt()
    private fun cor(id: Int) = ContextCompat.getColor(this, id)
    private fun aviso(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()
    private fun redondo(c: Int, r: Int) = GradientDrawable().apply { setColor(c); cornerRadius = r.toFloat() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val raiz = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(cor(R.color.fundo)) }
        barra = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(cor(R.color.barra)); setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        barra.addView(botao(R.drawable.ms_voltar, "Voltar ao Meu Player") { voltarAoMeuPlayer() }, LinearLayout.LayoutParams(dp(44), dp(44)))
        endereco = EditText(this).apply {
            setSingleLine(); textSize = 14f
            setTextColor(cor(R.color.texto)); setHintTextColor(cor(R.color.texto2))
            hint = "Endereço ou pesquisa"
            background = redondo(cor(R.color.campo), dp(20))
            setPadding(dp(14), dp(8), dp(14), dp(8))
            imeOptions = EditorInfo.IME_ACTION_GO
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
            setSelectAllOnFocus(true)
            setOnEditorActionListener { _, acao, ev ->
                if (acao == EditorInfo.IME_ACTION_GO || ev?.keyCode == KeyEvent.KEYCODE_ENTER) { irPara(text.toString()); true } else false
            }
        }
        barra.addView(endereco, LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginStart = dp(6); marginEnd = dp(4) })
        barra.addView(botao(R.drawable.ms_atualizar, "Recarregar") { sessao?.reload() }, LinearLayout.LayoutParams(dp(44), dp(44)))
        barra.addView(botao(R.drawable.ms_mais_opcoes, "Mais opções") { v -> menu(v) }, LinearLayout.LayoutParams(dp(44), dp(44)))
        raiz.addView(barra, LinearLayout.LayoutParams(-1, -2))
        progresso = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100; progressTintList = ColorStateList.valueOf(cor(R.color.destaque)); visibility = View.INVISIBLE
        }
        raiz.addView(progresso, LinearLayout.LayoutParams(-1, dp(3)))
        gecko = GeckoView(this)
        raiz.addView(gecko, LinearLayout.LayoutParams(-1, 0, 1f))
        // margens das barras do sistema (topo e baixo)
        ViewCompat.setOnApplyWindowInsetsListener(raiz) { v, ins ->
            val b = ins.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(0, if (telaCheia) 0 else b.top, 0, if (telaCheia) 0 else b.bottom); ins
        }
        setContentView(raiz)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    telaCheia -> sessao?.exitFullScreen()
                    podeVoltar -> sessao?.goBack()
                    else -> voltarAoMeuPlayer()
                }
            }
        })

        try { abrirSessao() } catch (e: Throwable) {
            Log.w("Navegador", "o motor não abriu", e)
            AlertDialog.Builder(this).setTitle("Navegador Moderno")
                .setMessage("O navegador não conseguiu abrir neste celular (${e.javaClass.simpleName}).")
                .setPositiveButton("OK") { _, _ -> finish() }.setOnCancelListener { finish() }.show()
            return
        }
        irPara(pedido(intent) ?: prefs.getString("ultima", null) ?: INICIAL)
    }

    /** O Meu Player abriu de novo com outro endereço (a tela já estava aberta). */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pedido(intent)?.let { irPara(it) }
    }

    private fun pedido(i: Intent?): String? = i?.getStringExtra("url")?.takeIf { it.isNotBlank() } ?: i?.dataString?.takeIf { it.startsWith("http") }

    /** Volta ao Meu Player: se foi ele que abriu, só fecha esta tela; senão abre o Meu Player. */
    private fun voltarAoMeuPlayer() {
        val abriuPeloPlayer = callingPackage == MEU_PLAYER || intent?.getBooleanExtra("do_meu_player", false) == true
        if (!abriuPeloPlayer) packageManager.getLaunchIntentForPackage(MEU_PLAYER)?.let { runCatching { startActivity(it) } }
        finish()
    }

    private fun botao(icone: Int, nome: String, f: (View) -> Unit) = ImageButton(this).apply {
        setImageResource(icone); contentDescription = nome
        imageTintList = ColorStateList.valueOf(cor(R.color.icone))
        background = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), null, redondo(0xFFFFFFFF.toInt(), dp(22)))
        setOnClickListener { f(it) }
    }

    private fun menu(ancora: View) {
        val p = PopupMenu(this, ancora)
        p.menu.add(0, 1, 0, "Copiar endereço")
        p.menu.add(0, 2, 1, "Compartilhar")
        p.menu.add(0, 3, 2, "Página inicial (Google)")
        if (packageManager.getLaunchIntentForPackage(MEU_PLAYER) != null) p.menu.add(0, 4, 3, "Abrir o Meu Player")
        p.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> { (getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)?.setPrimaryClip(ClipData.newPlainText("endereço", urlAtual)); aviso("Endereço copiado") }
                2 -> runCatching { startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, urlAtual), "Compartilhar")) }
                3 -> irPara(INICIAL)
                4 -> packageManager.getLaunchIntentForPackage(MEU_PLAYER)?.let { runCatching { startActivity(it) } }
            }
            true
        }
        p.show()
    }

    private fun abrirSessao() {
        val runtime = GeckoRuntime.getDefault(applicationContext)
        val s = GeckoSession(GeckoSessionSettings.Builder().userAgentMode(GeckoSessionSettings.USER_AGENT_MODE_MOBILE).build())
        s.navigationDelegate = navegacao
        s.progressDelegate = andamento
        s.contentDelegate = conteudo
        s.promptDelegate = Perguntas()
        s.permissionDelegate = permissoes
        s.open(runtime)
        gecko.setSession(s)
        sessao = s
    }

    /** Texto da barra: endereço (com ou sem https://) ou pesquisa no Google. */
    private fun irPara(t: String) {
        val texto = t.trim(); if (texto.isEmpty()) return
        val url = when {
            Regex("^(?i)(https?|about|file|data):").containsMatchIn(texto) -> texto
            !texto.contains(' ') && Regex("^[\\w-]+(\\.[\\w-]+)+(:\\d+)?(/.*)?$").matches(texto) -> "https://$texto"
            else -> "https://www.google.com/search?q=" + Uri.encode(texto)
        }
        (getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)?.hideSoftInputFromWindow(endereco.windowToken, 0)
        endereco.clearFocus()
        sessao?.loadUri(url)
    }

    private fun fechar() {
        runCatching { gecko.releaseSession(); sessao?.close() }
        sessao = null
    }

    private fun anotar(t: String, erro: Boolean = false) { if (erro) Log.w("Navegador", t) else Log.i("Navegador", t) }
    private fun resumo(u: String) = runCatching { Uri.parse(u).let { (it.host ?: "") + (it.path ?: "").take(40) } }.getOrDefault(u.take(60))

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
            if (esquema in setOf("http", "https", "about", "data", "blob", "file", "moz-extension", "resource", "javascript")) {
                // link que abriria outra janela (resultado de pesquisa, target=_blank): abre nesta mesma
                if (request.target == GeckoSession.NavigationDelegate.TARGET_WINDOW_NEW && (esquema == "http" || esquema == "https")) {
                    anotar("abrindo na mesma janela: ${resumo(u)}")
                    gecko.post { session.loadUri(u) }
                    return GeckoResult.fromValue(AllowOrDeny.DENY)
                }
                return GeckoResult.fromValue(AllowOrDeny.ALLOW)
            }
            runCatching {
                val i = if (esquema == "intent") Intent.parseUri(u, Intent.URI_INTENT_SCHEME) else Intent(Intent.ACTION_VIEW, Uri.parse(u))
                i.addCategory(Intent.CATEGORY_BROWSABLE); i.component = null; i.selector = null
                startActivity(i)
            }
            return GeckoResult.fromValue(AllowOrDeny.DENY)
        }

        /** Link que abriria outra janela (target=_blank, login em janela): abre nesta mesma. */
        override fun onNewSession(session: GeckoSession, uri: String): GeckoResult<GeckoSession>? {
            // o motor não deixa carregar dentro deste aviso: carrega logo depois, nesta mesma janela
            if (uri.startsWith("http")) gecko.post { session.loadUri(uri) }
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
        override fun onPageStop(session: GeckoSession, success: Boolean) { progresso.visibility = View.INVISIBLE }
    }

    private val conteudo = object : GeckoSession.ContentDelegate {
        override fun onFullScreen(session: GeckoSession, fullScreen: Boolean) { modoTelaCheia(fullScreen) }

        /** Arquivo para baixar: ainda não (fica para uma próxima etapa). */
        override fun onExternalResponse(session: GeckoSession, response: WebResponse) {
            aviso("Para baixar, use o Meu Player")
            runCatching { response.body?.close() }
        }

        /** O motor da página caiu (falta de memória): abre de novo no mesmo endereço. */
        override fun onCrash(session: GeckoSession) { reabrir() }
        override fun onKill(session: GeckoSession) { reabrir() }
    }

    private fun reabrir() {
        val volta = urlAtual
        fechar()
        runCatching { abrirSessao() }.onFailure { Log.w("Navegador", "não reabriu: ${it.message}") }
        if (volta.isNotBlank()) sessao?.loadUri(volta)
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


    override fun onDestroy() {
        fechar()
        super.onDestroy()
    }
}
