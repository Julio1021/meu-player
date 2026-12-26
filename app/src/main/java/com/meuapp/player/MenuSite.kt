package com.meuapp.player

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.WebView
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import org.json.JSONArray
import org.json.JSONObject

/**
 * Menu da aba Site: barra de endereço (qualquer link ou pesquisa), navegação,
 * atalhos, favoritos e páginas recentes.
 */
class MenuSite(private val act: AppCompatActivity, private val web: WebView) {

    companion object {
        private const val MAX_RECENTES = 30
        private val ATALHOS = listOf(
            Triple("Carreiras Jurídicas", "https://cj.estrategia.com", R.drawable.ms_inicio),
            Triple("Estratégia Vestibulares", "https://vestibulares.estrategia.com", R.drawable.ms_inicio),
            Triple("Estratégia Militares", SiteEstrategia.MIL.url, R.drawable.ms_inicio),
            Triple("Estratégia Concursos", "https://www.estrategiaconcursos.com.br/app/dashboard/cursos", R.drawable.ms_aulas),
            Triple("YouTube", "https://m.youtube.com", R.drawable.ms_youtube),
            Triple("Google", "https://www.google.com", R.drawable.ms_buscar)
        )

        private fun prefs(ctx: Context) = ctx.getSharedPreferences("site", Context.MODE_PRIVATE)
        private fun lerLista(ctx: Context, k: String): MutableList<Pair<String, String>> = runCatching {
            val a = JSONArray(prefs(ctx).getString(k, "[]"))
            (0 until a.length()).map { a.getJSONObject(it).let { o -> o.getString("u") to o.optString("t") } }.toMutableList()
        }.getOrDefault(mutableListOf())
        private fun gravarLista(ctx: Context, k: String, l: List<Pair<String, String>>) {
            prefs(ctx).edit().putString(k, JSONArray().apply { l.forEach { (u, t) -> put(JSONObject().put("u", u).put("t", t)) } }.toString()).apply()
        }

        /** Guarda a página visitada nas recentes (chamado quando a página termina de carregar). */
        fun registrar(ctx: Context, url: String?, titulo: String?) {
            if (url.isNullOrBlank() || !url.startsWith("http") || url.contains("/login", true)) return
            val l = lerLista(ctx, "recentes")
            val t = titulo?.takeIf { it.isNotBlank() && !it.startsWith("http") } ?: ""
            val h = hostDe(url)
            // sem repetidas: mesmo endereço, ou mesmo título no mesmo site (várias páginas do mesmo curso)
            l.removeAll { it.first.trimEnd('/') == url.trimEnd('/') || (t.isNotEmpty() && it.second == t && hostDe(it.first) == h) }
            l.add(0, url to t)
            gravarLista(ctx, "recentes", l.take(MAX_RECENTES))
        }

        fun favoritos(ctx: Context): List<Pair<String, String>> = lerLista(ctx, "favoritos")
        fun recentes(ctx: Context): List<Pair<String, String>> = lerLista(ctx, "recentes")
        fun atalhos() = ATALHOS
        fun desfavoritar(ctx: Context, url: String) =
            gravarLista(ctx, "favoritos", lerLista(ctx, "favoritos").filterNot { it.first.trimEnd('/') == url.trimEnd('/') })
        fun renomearFavorito(ctx: Context, url: String, nome: String) =
            gravarLista(ctx, "favoritos", lerLista(ctx, "favoritos").map { if (it.first.trimEnd('/') == url.trimEnd('/')) it.first to nome else it })
        fun tirarRecente(ctx: Context, url: String) =
            gravarLista(ctx, "recentes", lerLista(ctx, "recentes").filterNot { it.first.trimEnd('/') == url.trimEnd('/') })

        /** Caixa para dar outro nome a um favorito; [depois] roda depois de salvar. */
        fun renomearComDialogo(act: AppCompatActivity, url: String, nome: String, depois: () -> Unit) {
            val dp = { v: Int -> Ui.dp(act, v.toFloat()) }
            val caixa = EditText(act).apply {
                setText(nome); setSelection(text.length); isSingleLine = true
                setTextColor(Ui.cor(act, R.color.mp_texto)); hint = "Nome do favorito"
                imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            }
            val moldura = android.widget.FrameLayout(act).apply { setPadding(dp(22), dp(6), dp(22), 0); addView(caixa) }
            val d = com.google.android.material.dialog.MaterialAlertDialogBuilder(act)
                .setTitle("Renomear favorito").setView(moldura)
                .setPositiveButton("Salvar") { _, _ ->
                    val novo = caixa.text.toString().trim()
                    if (novo.isNotEmpty() && novo != nome) { renomearFavorito(act, url, novo); depois() }
                }
                .setNegativeButton("Cancelar", null).show()
            caixa.setOnEditorActionListener { _, _, _ -> d.getButton(android.content.DialogInterface.BUTTON_POSITIVE)?.performClick(); true }
            caixa.requestFocus()
            caixa.postDelayed({ act.getSystemService(InputMethodManager::class.java)?.showSoftInput(caixa, InputMethodManager.SHOW_IMPLICIT) }, 150)
        }

        fun favoritar(ctx: Context, url: String, titulo: String?) {
            val l = lerLista(ctx, "favoritos")
            if (l.none { it.first.trimEnd('/') == url.trimEnd('/') }) { l.add(0, url to (titulo ?: hostDe(url))); gravarLista(ctx, "favoritos", l) }
        }

        /** Tamanho do texto das páginas (100 = normal). */
        fun zoomTexto(ctx: Context) = prefs(ctx).getInt("zoomTexto", 100)
        fun definirZoomTexto(ctx: Context, z: Int) = prefs(ctx).edit().putInt("zoomTexto", z).apply()

        private fun hostDe(u: String) = runCatching { Uri.parse(u).host?.removePrefix("www.") }.getOrNull() ?: u

        /** Texto digitado → endereço: link, domínio ("site.com") ou pesquisa no Google. */
        fun endereco(texto: String): String {
            val t = texto.trim()
            if (t.startsWith("http://", true) || t.startsWith("https://", true)) return t
            val pareceDominio = !t.contains(' ') && Regex("^[\\w-]+(\\.[\\w-]+)+(:\\d+)?(/.*)?$").matches(t)
            return if (pareceDominio) "https://$t" else "https://www.google.com/search?q=" + Uri.encode(t)
        }
    }

    private val folha = BottomSheetDialog(act)
    private fun dp(v: Int) = Ui.dp(act, v.toFloat())
    private fun cor(id: Int) = Ui.cor(act, id)
    private fun toque(semBorda: Boolean = false) = TypedValue().let { tv ->
        act.theme.resolveAttribute(if (semBorda) android.R.attr.selectableItemBackgroundBorderless else android.R.attr.selectableItemBackground, tv, true)
        act.getDrawable(tv.resourceId)
    }
    private fun host(u: String) = runCatching { Uri.parse(u).host?.removePrefix("www.") }.getOrNull() ?: u

    /** Folha em tela cheia (do topo ao fim da tela). */
    private fun abrirFolha(corpo: View) {
        folha.setContentView(ScrollView(act).apply { addView(corpo); isFillViewport = true })
        folha.setOnShowListener {
            folha.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)?.let { b ->
                b.layoutParams = b.layoutParams.apply { height = android.view.ViewGroup.LayoutParams.MATCH_PARENT }
            }
            folha.behavior.state = BottomSheetBehavior.STATE_EXPANDED
            folha.behavior.skipCollapsed = true
        }
        folha.show()
    }

    /** Cabeçalho das telas do menu: título, subtítulo e fechar. */
    private fun cabecalho(corpo: LinearLayout, titulo: String, sub: String?, icone: android.graphics.Bitmap? = null) {
        val cab = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(20), dp(4), dp(8), dp(10)) }
        if (icone != null) cab.addView(ImageView(act).apply { setImageBitmap(icone) }, LinearLayout.LayoutParams(dp(24), dp(24)).apply { rightMargin = dp(12) })
        val tx = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        tx.addView(Ui.texto(act, titulo, 18f, R.color.mp_texto, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        if (!sub.isNullOrBlank()) tx.addView(Ui.texto(act, sub, 12.5f, R.color.mp_texto2).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        cab.addView(tx, LinearLayout.LayoutParams(0, -2, 1f))
        cab.addView(ImageButton(act).apply {
            setImageResource(R.drawable.ic_fechar); imageTintList = ColorStateList.valueOf(cor(R.color.mp_texto2))
            background = toque(true); contentDescription = "Fechar"
            setOnClickListener { folha.dismiss() }
        }, LinearLayout.LayoutParams(dp(44), dp(44)))
        corpo.addView(cab)
    }

    private fun divisor(corpo: LinearLayout) = corpo.addView(View(act).apply { setBackgroundColor(cor(R.color.mp_linha)) },
        LinearLayout.LayoutParams(-1, dp(1)).apply { setMargins(0, dp(6), 0, dp(6)) })

    private fun secao(corpo: LinearLayout, nome: String) = corpo.addView(Ui.texto(act, nome, 12.5f, R.color.mp_texto2, true).apply {
        setPadding(dp(22), dp(10), dp(22), dp(4))
    })

    /** Linha do menu: ícone, nome (e explicação) e, à direita, o que vier (chave, número…). */
    private fun item(corpo: LinearLayout, icone: Int, nome: String, sub: String? = null, direita: View? = null, f: (() -> Unit)?): LinearLayout {
        val l = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(22), dp(12), dp(16), dp(12)); minimumHeight = dp(54)
            if (f != null) { background = toque(); isClickable = true; setOnClickListener { f() } }
            contentDescription = nome
        }
        l.addView(ImageView(act).apply { setImageResource(icone); imageTintList = ColorStateList.valueOf(cor(R.color.mp_icone)) },
            LinearLayout.LayoutParams(dp(22), dp(22)))
        val tx = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), 0, dp(10), 0) }
        tx.addView(Ui.texto(act, nome, 15f, R.color.mp_texto))
        if (!sub.isNullOrBlank()) tx.addView(Ui.texto(act, sub, 12f, R.color.mp_texto2).apply { setPadding(0, dp(1), 0, 0) })
        l.addView(tx, LinearLayout.LayoutParams(0, -2, 1f))
        if (direita != null) l.addView(direita)
        corpo.addView(l)
        return l
    }

    /** Linha com chave liga/desliga (tocar na linha também alterna). */
    private fun chave(corpo: LinearLayout, icone: Int, nome: String, sub: String?, ligado: Boolean, mudou: (Boolean) -> Unit) {
        val sw = com.google.android.material.materialswitch.MaterialSwitch(act).apply {
            isChecked = ligado
            setOnCheckedChangeListener { _, v -> mudou(v) }
        }
        item(corpo, icone, nome, sub, sw) { sw.isChecked = !sw.isChecked }
    }

    /**
     * Menu do navegador em tela cheia: ícones da página no topo (voltar, avançar, favoritar,
     * enviar, copiar), as ferramentas e os ajustes do navegador numa lista com nomes inteiros.
     */
    fun mostrar() {
        val principal = act as? MainActivity
        val corpo = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(4), 0, dp(28)) }
        val atual = principal?.barraSiteAtual()?.urlAtual?.takeIf { it.isNotBlank() } ?: web.url.orEmpty()
        val titulo = web.title?.takeIf { it.isNotBlank() && !it.startsWith("http") && !it.startsWith("data:") }
        cabecalho(corpo, titulo ?: host(atual).ifBlank { "Site" }, host(atual).takeIf { titulo != null }, web.favicon)

        // ---- ícones da página
        val favs = lerLista(act, "favoritos")
        val salvo = favs.any { it.first.trimEnd('/') == atual.trimEnd('/') }
        val icones = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(8), 0, dp(8), dp(4)) }
        fun icone(ic: Int, nome: String, ativo: Boolean, destaque: Boolean = false, f: () -> Unit) {
            icones.addView(ImageButton(act).apply {
                setImageResource(ic)
                imageTintList = ColorStateList.valueOf(cor(if (destaque) R.color.mp_destaque else R.color.mp_icone))
                background = toque(true); contentDescription = nome; isEnabled = ativo; alpha = if (ativo) 1f else 0.3f
                if (android.os.Build.VERSION.SDK_INT >= 26) tooltipText = nome
                setOnClickListener { f() }
            }, LinearLayout.LayoutParams(0, dp(52), 1f))
        }
        icone(R.drawable.ms_voltar, "Voltar", web.canGoBack()) { folha.dismiss(); web.goBack() }
        icone(R.drawable.ms_avancar, "Avançar", web.canGoForward()) { folha.dismiss(); web.goForward() }
        icone(if (salvo) R.drawable.ms_estrela else R.drawable.ms_estrela_vazia, if (salvo) "Tirar dos favoritos" else "Salvar nos favoritos",
            atual.startsWith("http"), destaque = salvo) {
            if (salvo) desfavoritar(act, atual) else favoritar(act, atual, titulo)
            Ui.aviso(act, if (salvo) "Tirada dos favoritos" else "Salva nos favoritos"); folha.dismiss()
        }
        icone(R.drawable.ms_compartilhar, "Enviar link", atual.startsWith("http")) {
            folha.dismiss()
            act.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, atual), "Enviar link"))
        }
        icone(R.drawable.ms_copiar, "Copiar link", atual.startsWith("http")) {
            act.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Link", atual))
            folha.dismiss(); Ui.aviso(act, "Link copiado")
        }
        corpo.addView(icones)
        divisor(corpo)

        // ---- esta página
        secao(corpo, "Esta página")
        if (principal != null) {
            item(corpo, R.drawable.ms_baixar, "Baixar vídeos desta página") { folha.dismiss(); principal.acaoBaixar() }
            if (TeraboxInvestigacao.eh(web.url.orEmpty())) item(corpo, R.drawable.ms_playlist, "Criar playlist desta pasta", "As aulas do TeraBox no player do app") {
                val u = web.url; folha.dismiss(); principal.criarPlaylistTerabox(u)
            }
            item(corpo, R.drawable.ms_buscar, "Localizar na página") { folha.dismiss(); principal.localizarNaPagina() }
        }
        // texto: − 100% +
        val passos = intArrayOf(85, 100, 115, 130, 150, 175)
        val valor = Ui.texto(act, "${zoomTexto(act)}%", 14f, R.color.mp_destaque, true).apply { gravity = Gravity.CENTER; minWidth = dp(56) }
        fun mudarTexto(d: Int) {
            val i = (passos.indexOfFirst { it >= zoomTexto(act) }.takeIf { it >= 0 } ?: 1) + d
            val z = passos[i.coerceIn(0, passos.size - 1)]
            definirZoomTexto(act, z); web.settings.textZoom = z; valor.text = "$z%"
        }
        fun botaoTexto(t: String, d: Int) = TextView(act).apply {
            text = t; textSize = 18f; gravity = Gravity.CENTER; setTextColor(cor(R.color.mp_texto))
            background = Ui.fundo(cor(R.color.mp_superficie2), dp(18).toFloat()); isClickable = true; foreground = toque(true)
            contentDescription = if (d < 0) "Diminuir texto" else "Aumentar texto"
            setOnClickListener { mudarTexto(d) }
        }
        val ajuste = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        ajuste.addView(botaoTexto("−", -1), LinearLayout.LayoutParams(dp(38), dp(36)))
        ajuste.addView(valor)
        ajuste.addView(botaoTexto("+", 1), LinearLayout.LayoutParams(dp(38), dp(36)))
        item(corpo, R.drawable.ms_documento, "Tamanho do texto", null, ajuste, null)
        divisor(corpo)

        // ---- ajustes do navegador
        secao(corpo, "Navegador")
        chave(corpo, R.drawable.ms_timer, "Páginas no modo escuro", "Escurece sites claros (fotos e vídeos ficam normais)", SiteOpcoes.escuro(act)) {
            SiteOpcoes.definir(act, "escuro", it); principal?.aplicarModoEscuro()
        }
        chave(corpo, R.drawable.ms_video, "Versão para computador", "Mostra o site como no PC (com zoom)", SiteOpcoes.computador(act)) {
            SiteOpcoes.definir(act, "computador", it); principal?.aplicarModoComputador(); folha.dismiss()
        }
        if (CompatSite.precisa(act)) chave(corpo, R.drawable.ms_documento, "Modo compatível",
            "Converte o visual dos sites modernos para o navegador antigo deste celular", CompatSite.ligado(act)) {
            CompatSite.definir(act, it); principal?.webView?.reload()
        }
        if (NavegadorModerno.mostrar(act)) item(corpo, R.drawable.ms_abrir_fora, "Abrir no Navegador Moderno",
            if (NavegadorModerno.instalado(act)) "Para sites que não abrem direito aqui (app separado, motor do Firefox)"
            else "Para sites que não abrem direito aqui — toque para instalar") {
            folha.dismiss(); NavegadorModerno.abrir(act, atual)
        }
        val n = principal?.bloqueados ?: 0
        chave(corpo, R.drawable.ms_ocultar, "Bloquear pop-ups e anúncios",
            if (n > 0) "$n bloqueado${if (n == 1) "" else "s"} nesta página" else "Janelas que abrem sozinhas e propagandas", SiteOpcoes.bloquear(act)) {
            SiteOpcoes.definir(act, "bloquear", it)
        }
        chave(corpo, R.drawable.ms_atualizar, "Puxar para recarregar", "Arraste a página para baixo, estando no topo", SiteOpcoes.puxar(act)) {
            SiteOpcoes.definir(act, "puxar", it); principal?.aplicarPuxar()
        }
        chave(corpo, R.drawable.ms_topo, "Esconder a barra ao rolar", "Mais espaço para a página; volta ao rolar para cima", SiteOpcoes.esconderBarra(act)) {
            SiteOpcoes.definir(act, "esconderBarra", it); if (!it) principal?.barraSiteAtual()?.mostrarBarra()
        }
        divisor(corpo)

        // ---- seus sites
        secao(corpo, "Seus sites")
        item(corpo, R.drawable.ms_estrela_vazia, "Favoritos", if (favs.isEmpty()) "Nenhum ainda — toque na ☆ lá em cima" else "${favs.size} salvo${if (favs.size == 1) "" else "s"}") {
            folha.dismiss(); MenuSite(act, web).mostrarFavoritos()
        }
        item(corpo, R.drawable.ms_historico, "Histórico") { folha.dismiss(); MenuSite(act, web).mostrarHistorico() }
        if (principal != null) item(corpo, R.drawable.ms_inicio, "Página inicial", "Estratégia Carreiras Jurídicas") { folha.dismiss(); principal.irParaInicio() }
        item(corpo, R.drawable.ms_abrir_fora, "Abrir no navegador do celular") {
            folha.dismiss(); runCatching { act.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(atual))) }
        }
        abrirFolha(corpo)
    }

    /** Favoritos em tela cheia (tirar um a um). */
    fun mostrarFavoritos() {
        val corpo = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(4), 0, dp(18)) }
        cabecalho(corpo, "Favoritos", null)
        val favs = lerLista(act, "favoritos")
        if (favs.isEmpty()) corpo.addView(Ui.texto(act, "Nenhum favorito ainda. Numa página, toque na barra de endereço e depois na ☆ (ou use a ☆ deste menu).", 14f, R.color.mp_texto2).apply {
            setPadding(dp(22), dp(8), dp(22), dp(8))
        })
        else {
            corpo.addView(Ui.texto(act, "Toque no lápis para mudar o nome que aparece no painel de endereço.", 12.5f, R.color.mp_texto2).apply {
                setPadding(dp(22), 0, dp(22), dp(10))
            })
            corpo.addView(listaPaginas(favs, R.drawable.ms_estrela, renomear = { u, t ->
                MenuSite.renomearComDialogo(act, u, t) { folha.dismiss(); MenuSite(act, web).mostrarFavoritos() }
            }) { u ->
                desfavoritar(act, u); folha.dismiss(); MenuSite(act, web).mostrarFavoritos()
            })
        }
        abrirFolha(corpo)
    }

    /** Histórico completo das páginas recentes (com remover uma a uma). */
    fun mostrarHistorico() {
        val corpo = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(4), 0, dp(18)) }
        cabecalho(corpo, "Histórico", null)
        val rec = lerLista(act, "recentes")
        if (rec.isNotEmpty()) corpo.addView(Ui.texto(act, "Limpar tudo", 13.5f, R.color.mp_destaque, true).apply {
            setPadding(dp(22), dp(2), dp(22), dp(10)); background = toque(); isClickable = true
            setOnClickListener {
                com.google.android.material.dialog.MaterialAlertDialogBuilder(act)
                    .setTitle("Limpar o histórico?").setMessage("As ${rec.size} páginas recentes saem da lista. Os favoritos ficam.")
                    .setPositiveButton("Limpar") { _, _ -> gravarLista(act, "recentes", emptyList()); Ui.aviso(act, "Histórico apagado"); folha.dismiss() }
                    .setNegativeButton("Cancelar", null).show()
            }
        })
        if (rec.isEmpty()) corpo.addView(Ui.texto(act, "Nenhuma página visitada ainda.", 14f, R.color.mp_texto2).apply { setPadding(dp(22), dp(8), dp(22), dp(8)) })
        else corpo.addView(listaPaginas(rec, R.drawable.ms_historico) { u ->
            gravarLista(act, "recentes", lerLista(act, "recentes").filterNot { it.first == u })
            folha.dismiss(); mostrarHistorico()
        })
        abrirFolha(corpo)
    }

    /** Cartão com páginas (favoritos/recentes); [remover] mostra o "x" de cada uma. */
    private fun listaPaginas(
        l: List<Pair<String, String>>, icone: Int,
        renomear: ((String, String) -> Unit)? = null, remover: ((String) -> Unit)?
    ): View {
        val cartao = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.cartaoLista(act); clipToOutline = true
        }
        l.forEachIndexed { i, (u, t) ->
            if (i > 0) cartao.addView(Ui.divisorLista(act))
            val linha = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(9), dp(4), dp(9)); background = toque(); isClickable = true
                setOnClickListener { abrir(u) }
            }
            linha.addView(ImageView(act).apply { setImageResource(icone); imageTintList = ColorStateList.valueOf(cor(R.color.mp_icone)) },
                LinearLayout.LayoutParams(dp(18), dp(18)))
            val tx = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, dp(6), 0) }
            tx.addView(Ui.texto(act, t.ifBlank { host(u) }, 13.5f, R.color.mp_texto).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
            tx.addView(Ui.texto(act, host(u), 11.5f, R.color.mp_texto2).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
            linha.addView(tx, LinearLayout.LayoutParams(0, -2, 1f))
            if (renomear != null) linha.addView(ImageButton(act).apply {
                setImageResource(R.drawable.ms_editar); imageTintList = ColorStateList.valueOf(cor(R.color.mp_texto2))
                background = toque(true); contentDescription = "Renomear"
                setOnClickListener { renomear(u, t.ifBlank { host(u) }) }
            }, LinearLayout.LayoutParams(dp(40), dp(40)))
            if (remover != null) linha.addView(ImageButton(act).apply {
                setImageResource(R.drawable.ic_fechar); imageTintList = ColorStateList.valueOf(cor(R.color.mp_texto2))
                background = toque(true); contentDescription = "Remover"
                setOnClickListener { remover(u) }
            }, LinearLayout.LayoutParams(dp(40), dp(40)))
            else linha.addView(View(act), LinearLayout.LayoutParams(dp(10), 1))
            cartao.addView(linha)
        }
        return LinearLayout(act).apply {
            setPadding(dp(14), 0, dp(14), 0)
            addView(cartao, LinearLayout.LayoutParams(-1, -2))
        }
    }

    private fun abrir(url: String) {
        folha.dismiss()
        web.loadUrl(url)
    }

    private fun teclado(v: View) {
        v.post { act.getSystemService(InputMethodManager::class.java)?.showSoftInput(v, InputMethodManager.SHOW_IMPLICIT) }
    }
}
