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

    /**
     * Folha compacta: endereço, uma linha de ações e uma linha de atalhos/favoritos;
     * as recentes ficam recolhidas (3) com "Ver mais". Não abre o teclado sozinha.
     */
    fun mostrar() {
        val corpo = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 0, 0, dp(16)) }
        val atual = web.url.orEmpty()
        val titulo = web.title?.takeIf { it.isNotBlank() && !it.startsWith("http") }

        // ---- endereço (mostra o site atual; tocar seleciona tudo para digitar)
        val barraEnd = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = Ui.fundo(cor(R.color.mp_superficie2), dp(14).toFloat())
            setPadding(dp(12), 0, dp(4), 0)
        }
        barraEnd.addView(ImageView(act).apply {
            setImageResource(R.drawable.ms_buscar); imageTintList = ColorStateList.valueOf(cor(R.color.mp_texto2))
        }, LinearLayout.LayoutParams(dp(18), dp(18)))
        val campo = EditText(act).apply {
            setText(atual)
            hint = "Link ou pesquisa"
            textSize = 14f
            setTextColor(cor(R.color.mp_texto)); setHintTextColor(cor(R.color.mp_texto2))
            background = null
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            imeOptions = EditorInfo.IME_ACTION_GO
            setSelectAllOnFocus(true)
            setPadding(dp(8), dp(10), dp(6), dp(10))
            contentDescription = "Endereço ou pesquisa"
        }
        fun ir() {
            val t = campo.text.toString()
            if (t.isBlank() || t.trim() == atual) { folha.dismiss(); return }
            abrir(endereco(t))
        }
        campo.setOnEditorActionListener { _, acao, ev ->
            if (acao == EditorInfo.IME_ACTION_GO || ev?.keyCode == KeyEvent.KEYCODE_ENTER) { ir(); true } else false
        }
        barraEnd.addView(campo, LinearLayout.LayoutParams(0, -2, 1f))
        barraEnd.addView(ImageButton(act).apply {
            setImageResource(R.drawable.ic_fechar); imageTintList = ColorStateList.valueOf(cor(R.color.mp_texto2))
            background = toque(true); contentDescription = "Limpar e digitar"
            setOnClickListener { campo.setText(""); campo.requestFocus(); teclado(campo) }
        }, LinearLayout.LayoutParams(dp(36), dp(36)))
        barraEnd.addView(TextView(act).apply {
            text = "Ir"; textSize = 13.5f; gravity = Gravity.CENTER
            setTextColor(cor(R.color.mp_sobre_destaque)); setTypeface(typeface, android.graphics.Typeface.BOLD)
            background = Ui.fundo(cor(R.color.mp_destaque), dp(10).toFloat())
            setPadding(dp(14), dp(7), dp(14), dp(7))
            setOnClickListener { ir() }
        })
        corpo.addView(barraEnd, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(14), dp(2), dp(14), dp(6)) })
        if (titulo != null) corpo.addView(Ui.texto(act, titulo, 12f, R.color.mp_texto2).apply {
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPadding(dp(22), 0, dp(22), dp(4))
        })

        // ---- ações (ícones pequenos, numa linha)
        val favs = lerLista(act, "favoritos")
        val salvo = favs.any { it.first.trimEnd('/') == atual.trimEnd('/') }
        val acoes = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(6), dp(2), dp(6), dp(2)) }
        fun acao(icone: Int, nome: String, ativo: Boolean = true, destaque: Boolean = false, f: () -> Unit) {
            val cx = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                setPadding(0, dp(6), 0, dp(4)); background = toque(); isClickable = ativo; alpha = if (ativo) 1f else 0.35f
                contentDescription = nome
                setOnClickListener { if (ativo) f() }
            }
            cx.addView(ImageView(act).apply {
                setImageResource(icone); imageTintList = ColorStateList.valueOf(cor(if (destaque) R.color.mp_destaque else R.color.mp_icone))
            }, LinearLayout.LayoutParams(dp(22), dp(22)))
            cx.addView(TextView(act).apply {
                text = nome; textSize = 10.5f; gravity = Gravity.CENTER; setTextColor(cor(R.color.mp_texto2)); maxLines = 1
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) })
            acoes.addView(cx, LinearLayout.LayoutParams(0, -2, 1f))
        }
        acao(R.drawable.ms_voltar, "Voltar", web.canGoBack()) { folha.dismiss(); web.goBack() }
        acao(R.drawable.ms_avancar, "Avançar", web.canGoForward()) { folha.dismiss(); web.goForward() }
        acao(R.drawable.ms_atualizar, "Recarregar") { folha.dismiss(); web.reload() }
        acao(if (salvo) R.drawable.ms_estrela else R.drawable.ms_estrela_vazia, if (salvo) "Salva" else "Favoritar",
            atual.startsWith("http"), destaque = salvo) {
            val l = lerLista(act, "favoritos")
            if (salvo) l.removeAll { it.first.trimEnd('/') == atual.trimEnd('/') }
            else l.add(0, atual to (titulo ?: host(atual)))
            gravarLista(act, "favoritos", l)
            Ui.aviso(act, if (salvo) "Removida dos favoritos" else "Salva nos favoritos")
            folha.dismiss()
        }
        acao(R.drawable.ms_copiar, "Copiar", atual.isNotBlank()) {
            act.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Link", atual))
            folha.dismiss(); Ui.aviso(act, "Link copiado")
        }
        acao(R.drawable.ms_compartilhar, "Enviar", atual.isNotBlank()) {
            folha.dismiss()
            act.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, atual), "Enviar link"))
        }
        acao(R.drawable.ms_abrir_fora, "Navegador", atual.isNotBlank()) {
            folha.dismiss(); runCatching { act.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(atual))) }
        }
        corpo.addView(acoes)
        // segunda linha: ferramentas de navegador
        val principal = act as? MainActivity
        val acoes2 = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(6), 0, dp(6), dp(2)) }
        fun acao2(icone: Int, nome: String, f: () -> Unit) {
            val cx = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                setPadding(0, dp(6), 0, dp(4)); background = toque(); isClickable = true
                contentDescription = nome
                setOnClickListener { folha.dismiss(); f() }
            }
            cx.addView(ImageView(act).apply { setImageResource(icone); imageTintList = ColorStateList.valueOf(cor(R.color.mp_icone)) },
                LinearLayout.LayoutParams(dp(22), dp(22)))
            cx.addView(TextView(act).apply {
                text = nome; textSize = 10.5f; gravity = Gravity.CENTER; setTextColor(cor(R.color.mp_texto2)); maxLines = 1
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) })
            acoes2.addView(cx, LinearLayout.LayoutParams(0, -2, 1f))
        }
        if (principal != null) {
            acao2(R.drawable.ms_buscar, "Localizar") { principal.localizarNaPagina() }
            acao2(R.drawable.ms_documento, "Texto ${zoomTexto(act)}%") { escolherTexto() }
            acao2(R.drawable.ms_inicio, "Início") { principal.irParaInicio() }
            acao2(R.drawable.ms_baixar, "Baixar") { principal.acaoBaixar() }
            acao2(R.drawable.ms_historico, "Histórico") { MenuSite(act, web).mostrarHistorico() }
            corpo.addView(acoes2)
        }

        // ---- atalhos e favoritos numa linha só (segurar um favorito remove)
        val chips = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(14), dp(8), dp(14), dp(2)) }
        fun chip(nome: String, icone: Int, url: String, aoSegurar: (() -> Unit)?) {
            chips.addView(LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                background = Ui.fundo(cor(R.color.mp_superficie2), dp(16).toFloat())
                foreground = toque(); isClickable = true
                setPadding(dp(10), dp(7), dp(12), dp(7))
                contentDescription = nome
                addView(ImageView(act).apply { setImageResource(icone); imageTintList = ColorStateList.valueOf(cor(R.color.mp_icone)) },
                    LinearLayout.LayoutParams(dp(16), dp(16)))
                addView(Ui.texto(act, nome.take(28), 12.5f, R.color.mp_texto).apply { setPadding(dp(6), 0, 0, 0); maxLines = 1 })
                setOnClickListener { abrir(url) }
                if (aoSegurar != null) setOnLongClickListener { aoSegurar(); true }
            }, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(6) })
        }
        favs.forEach { (u, t) ->
            chip(t.ifBlank { host(u) }, R.drawable.ms_estrela, u) {
                gravarLista(act, "favoritos", lerLista(act, "favoritos").filterNot { it.first == u })
                Ui.aviso(act, "Removida dos favoritos"); folha.dismiss()
            }
        }
        ATALHOS.forEach { (nome, url, icone) -> chip(nome, icone, url, null) }
        corpo.addView(HorizontalScrollView(act).apply { isHorizontalScrollBarEnabled = false; addView(chips) })

        // ---- recentes: 3 à vista, o resto em "Ver mais"
        val rec = lerLista(act, "recentes").filterNot { it.first.trimEnd('/') == atual.trimEnd('/') }
            .distinctBy { (u, t) -> if (t.isBlank()) u else host(u) + "|" + t }.take(8)
        if (rec.isNotEmpty()) {
            val cabRec = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(22), dp(14), dp(10), dp(4))
            }
            cabRec.addView(Ui.rotulo(act, "Recentes"), LinearLayout.LayoutParams(0, -2, 1f))
            cabRec.addView(Ui.texto(act, "Limpar", 12.5f, R.color.mp_destaque, true).apply {
                setPadding(dp(10), dp(4), dp(10), dp(4)); background = toque(); isClickable = true
                setOnClickListener { gravarLista(act, "recentes", emptyList()); Ui.aviso(act, "Recentes apagadas"); folha.dismiss() }
            })
            corpo.addView(cabRec)
            val lista = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
            fun montar(todas: Boolean) {
                lista.removeAllViews()
                lista.addView(listaPaginas(if (todas) rec else rec.take(3), R.drawable.ms_historico, null))
                if (!todas && rec.size > 3) lista.addView(Ui.texto(act, "Ver mais ${rec.size - 3}", 12.5f, R.color.mp_destaque, true).apply {
                    gravity = Gravity.CENTER; setPadding(0, dp(10), 0, dp(4)); background = toque(); isClickable = true
                    setOnClickListener { montar(true) }
                })
            }
            montar(false)
            corpo.addView(lista)
        }

        folha.setContentView(ScrollView(act).apply { addView(corpo) })
        folha.setOnShowListener {
            folha.behavior.state = BottomSheetBehavior.STATE_EXPANDED
            folha.behavior.skipCollapsed = true
        }
        folha.show()
    }

    /** Tamanho do texto das páginas (as páginas ficam sem zoom; isto aumenta só as letras). */
    private fun escolherTexto() {
        val opcoes = intArrayOf(85, 100, 115, 130, 150)
        val atual = zoomTexto(act)
        com.google.android.material.dialog.MaterialAlertDialogBuilder(act)
            .setTitle("Tamanho do texto")
            .setSingleChoiceItems(opcoes.map { if (it == 100) "Normal (100%)" else "$it%" }.toTypedArray(), opcoes.indexOf(atual).coerceAtLeast(1)) { d, i ->
                definirZoomTexto(act, opcoes[i]); web.settings.textZoom = opcoes[i]; d.dismiss()
            }
            .setNegativeButton("Fechar", null)
            .show()
    }

    /** Histórico completo das páginas recentes (com remover uma a uma). */
    fun mostrarHistorico() {
        val corpo = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(4), 0, dp(18)) }
        val cab = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(22), 0, dp(10), dp(8)) }
        cab.addView(Ui.texto(act, "Histórico", 18f, R.color.mp_texto, true), LinearLayout.LayoutParams(0, -2, 1f))
        val rec = lerLista(act, "recentes")
        if (rec.isNotEmpty()) cab.addView(Ui.texto(act, "Limpar tudo", 13f, R.color.mp_destaque, true).apply {
            setPadding(dp(10), dp(6), dp(10), dp(6)); background = toque(); isClickable = true
            setOnClickListener { gravarLista(act, "recentes", emptyList()); Ui.aviso(act, "Histórico apagado"); folha.dismiss() }
        })
        corpo.addView(cab)
        if (rec.isEmpty()) corpo.addView(Ui.texto(act, "Nenhuma página visitada ainda.", 14f, R.color.mp_texto2).apply { setPadding(dp(22), dp(8), dp(22), dp(8)) })
        else corpo.addView(listaPaginas(rec, R.drawable.ms_historico) { u ->
            gravarLista(act, "recentes", lerLista(act, "recentes").filterNot { it.first == u })
            folha.dismiss(); mostrarHistorico()
        })
        folha.setContentView(ScrollView(act).apply { addView(corpo) })
        folha.setOnShowListener { folha.behavior.state = BottomSheetBehavior.STATE_EXPANDED; folha.behavior.skipCollapsed = true }
        folha.show()
    }

    /** Cartão com páginas (favoritos/recentes); [remover] mostra o "x" de cada uma. */
    private fun listaPaginas(l: List<Pair<String, String>>, icone: Int, remover: ((String) -> Unit)?): View {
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
