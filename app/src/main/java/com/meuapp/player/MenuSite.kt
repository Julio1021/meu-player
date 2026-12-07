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
        private const val MAX_RECENTES = 8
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
            l.removeAll { it.first.trimEnd('/') == url.trimEnd('/') }
            l.add(0, url to (titulo?.takeIf { it.isNotBlank() && !it.startsWith("http") } ?: ""))
            gravarLista(ctx, "recentes", l.take(MAX_RECENTES))
        }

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

    fun mostrar() {
        val corpo = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(4), 0, dp(24)) }
        val atual = web.url.orEmpty()

        // ---- página atual
        val cab = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(22), 0, dp(22), dp(10)) }
        cab.addView(Ui.texto(act, web.title?.takeIf { it.isNotBlank() && !it.startsWith("http") } ?: "Site", 17f, R.color.mp_texto, true).apply {
            maxLines = 2; ellipsize = TextUtils.TruncateAt.END
        })
        if (atual.isNotBlank()) cab.addView(Ui.texto(act, host(atual), 12.5f, R.color.mp_texto2).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        corpo.addView(cab)

        // ---- barra de endereço
        val barraEnd = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = Ui.fundo(cor(R.color.mp_superficie2), dp(16).toFloat(), dp(2), (cor(R.color.mp_destaque) and 0x00FFFFFF) or 0x4D000000)
            setPadding(dp(12), 0, dp(4), 0)
        }
        barraEnd.addView(ImageView(act).apply {
            setImageResource(R.drawable.ms_buscar); imageTintList = ColorStateList.valueOf(cor(R.color.mp_texto2))
        }, LinearLayout.LayoutParams(dp(20), dp(20)))
        val campo = EditText(act).apply {
            setText(atual)
            hint = "Digite um link ou pesquise"
            textSize = 15f
            setTextColor(cor(R.color.mp_texto)); setHintTextColor(cor(R.color.mp_texto2))
            background = null
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            imeOptions = EditorInfo.IME_ACTION_GO
            setSelectAllOnFocus(true)
            setPadding(dp(10), dp(13), dp(6), dp(13))
        }
        fun ir() {
            val t = campo.text.toString()
            if (t.isBlank()) return
            abrir(endereco(t))
        }
        campo.setOnEditorActionListener { _, acao, ev ->
            if (acao == EditorInfo.IME_ACTION_GO || ev?.keyCode == KeyEvent.KEYCODE_ENTER) { ir(); true } else false
        }
        barraEnd.addView(campo, LinearLayout.LayoutParams(0, -2, 1f))
        barraEnd.addView(ImageButton(act).apply {
            setImageResource(R.drawable.ic_fechar); imageTintList = ColorStateList.valueOf(cor(R.color.mp_texto2))
            background = toque(true); contentDescription = "Limpar"
            setOnClickListener { campo.setText(""); campo.requestFocus(); teclado(campo) }
        }, LinearLayout.LayoutParams(dp(40), dp(40)))
        barraEnd.addView(TextView(act).apply {
            text = "Ir"; textSize = 14f; gravity = Gravity.CENTER
            setTextColor(cor(R.color.mp_sobre_destaque)); setTypeface(typeface, android.graphics.Typeface.BOLD)
            background = Ui.fundo(cor(R.color.mp_destaque), dp(12).toFloat())
            setPadding(dp(16), dp(9), dp(16), dp(9))
            setOnClickListener { ir() }
        })
        corpo.addView(barraEnd, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(16), 0, dp(16), dp(14)) })

        // ---- ações
        val acoes = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(8), 0, dp(8), dp(6)) }
        fun acao(icone: Int, nome: String, ativo: Boolean = true, f: () -> Unit) {
            val cx = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                setPadding(0, dp(6), 0, dp(6)); background = toque(); isClickable = ativo; alpha = if (ativo) 1f else 0.4f
                contentDescription = nome
                setOnClickListener { if (ativo) f() }
            }
            val circ = android.widget.FrameLayout(act).apply { background = Ui.fundo(cor(R.color.mp_icone_fundo), dp(21).toFloat()) }
            circ.addView(ImageView(act).apply { setImageResource(icone); imageTintList = ColorStateList.valueOf(cor(R.color.mp_icone)) },
                android.widget.FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
            cx.addView(circ, LinearLayout.LayoutParams(dp(42), dp(42)))
            cx.addView(TextView(act).apply {
                text = nome; textSize = 11f; gravity = Gravity.CENTER; setTextColor(cor(R.color.mp_texto2)); maxLines = 1
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
            acoes.addView(cx, LinearLayout.LayoutParams(0, -2, 1f))
        }
        acao(R.drawable.ms_voltar, "Voltar", web.canGoBack()) { folha.dismiss(); web.goBack() }
        acao(R.drawable.ms_avancar, "Avançar", web.canGoForward()) { folha.dismiss(); web.goForward() }
        acao(R.drawable.ms_atualizar, "Recarregar") { folha.dismiss(); web.reload() }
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

        // ---- atalhos
        corpo.addView(Ui.rotulo(act, "Atalhos").apply { setPadding(dp(22), dp(12), dp(22), dp(8)) })
        val chips = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(16), 0, dp(16), 0) }
        ATALHOS.forEach { (nome, url, icone) ->
            chips.addView(LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                background = Ui.cartaoLista(act).apply { cornerRadius = dp(20).toFloat() }
                foreground = toque(); isClickable = true
                setPadding(dp(12), dp(10), dp(14), dp(10))
                addView(ImageView(act).apply { setImageResource(icone); imageTintList = ColorStateList.valueOf(cor(R.color.mp_icone)) },
                    LinearLayout.LayoutParams(dp(18), dp(18)))
                addView(Ui.texto(act, nome, 13.5f, R.color.mp_texto, true).apply { setPadding(dp(7), 0, 0, 0) })
                setOnClickListener { abrir(url) }
            }, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(8) })
        }
        corpo.addView(HorizontalScrollView(act).apply { isHorizontalScrollBarEnabled = false; addView(chips) })

        // ---- favoritos
        val favs = lerLista(act, "favoritos")
        val salvo = favs.any { it.first.trimEnd('/') == atual.trimEnd('/') }
        val cabFav = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(22), dp(18), dp(12), dp(6))
        }
        cabFav.addView(Ui.rotulo(act, "Favoritos"), LinearLayout.LayoutParams(0, -2, 1f))
        if (atual.startsWith("http")) cabFav.addView(LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(6), dp(10), dp(6)); background = toque(); isClickable = true
            addView(ImageView(act).apply {
                setImageResource(if (salvo) R.drawable.ms_estrela else R.drawable.ms_estrela_vazia)
                imageTintList = ColorStateList.valueOf(cor(R.color.mp_destaque))
            }, LinearLayout.LayoutParams(dp(18), dp(18)))
            addView(Ui.texto(act, if (salvo) "Remover esta página" else "Salvar esta página", 13f, R.color.mp_destaque, true).apply { setPadding(dp(6), 0, 0, 0) })
            setOnClickListener {
                val l = lerLista(act, "favoritos")
                if (salvo) l.removeAll { it.first.trimEnd('/') == atual.trimEnd('/') }
                else l.add(0, atual to (web.title?.takeIf { t -> t.isNotBlank() && !t.startsWith("http") } ?: host(atual)))
                gravarLista(act, "favoritos", l)
                Ui.aviso(act, if (salvo) "Removida dos favoritos" else "Salva nos favoritos")
                folha.dismiss(); mostrar()
            }
        })
        corpo.addView(cabFav)
        if (favs.isEmpty()) corpo.addView(Ui.texto(act, "Toque em \"Salvar esta página\" para guardar as páginas que você mais usa.", 13f, R.color.mp_texto2).apply {
            setPadding(dp(22), 0, dp(22), dp(4))
        }) else corpo.addView(listaPaginas(favs, R.drawable.ms_estrela) { u ->
            gravarLista(act, "favoritos", lerLista(act, "favoritos").filterNot { it.first == u })
            folha.dismiss(); mostrar()
        })

        // ---- recentes
        val rec = lerLista(act, "recentes").filterNot { it.first.trimEnd('/') == atual.trimEnd('/') }.take(6)
        if (rec.isNotEmpty()) {
            val cabRec = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(22), dp(18), dp(12), dp(6))
            }
            cabRec.addView(Ui.rotulo(act, "Recentes"), LinearLayout.LayoutParams(0, -2, 1f))
            cabRec.addView(Ui.texto(act, "Limpar", 13f, R.color.mp_destaque, true).apply {
                setPadding(dp(10), dp(6), dp(10), dp(6)); background = toque(); isClickable = true
                setOnClickListener { gravarLista(act, "recentes", emptyList()); folha.dismiss(); mostrar() }
            })
            corpo.addView(cabRec)
            corpo.addView(listaPaginas(rec, R.drawable.ms_timer, null))
        }

        folha.setContentView(ScrollView(act).apply { addView(corpo) })
        folha.setOnShowListener {
            folha.behavior.state = BottomSheetBehavior.STATE_EXPANDED
            folha.behavior.skipCollapsed = true
        }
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
                setPadding(dp(14), dp(12), dp(4), dp(12)); background = toque(); isClickable = true
                setOnClickListener { abrir(u) }
            }
            linha.addView(ImageView(act).apply { setImageResource(icone); imageTintList = ColorStateList.valueOf(cor(R.color.mp_icone)) },
                LinearLayout.LayoutParams(dp(18), dp(18)))
            val tx = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, dp(6), 0) }
            tx.addView(Ui.texto(act, t.ifBlank { host(u) }, 14f, R.color.mp_texto).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
            tx.addView(Ui.texto(act, host(u), 12f, R.color.mp_texto2).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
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
