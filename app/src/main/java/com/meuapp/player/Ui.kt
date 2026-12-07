package com.meuapp.player

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.navigation.NavigationBarView
import com.google.android.material.snackbar.Snackbar

/** Nomes curtos dos vídeos (sem repetir o título da seção e o "- LDI"). */
object Nomes {
    /** (número, nome curto) — ex.: "02 - Princípio da Legalidade - Análise do Art. 150 - LDI" → ("02", "Análise do Art. 150"). */
    fun partes(nome: String, secao: String): Pair<String, String> {
        val m = Regex("^\\s*(\\d+)\\s*[-–.]\\s*(.*)$").find(nome)
        val num = m?.groupValues?.get(1) ?: ""
        var resto = (m?.groupValues?.get(2) ?: nome).trim()
        // marcas de formato no fim do nome ("- LDI", "- Regular")
        val marca = Regex("\\s*[-–]\\s*(LDI|Regular)\\s*$", RegexOption.IGNORE_CASE)
        while (marca.containsMatchIn(resto)) resto = resto.replace(marca, "").trim()
        // o nome da seção já aparece no cabeçalho
        val s = secao.trim()
        if (s.isNotBlank() && resto.startsWith(s, ignoreCase = true)) resto = resto.substring(s.length).trimStart(' ', '-', '–', ':').trim()
        // só sobrou o nome da seção: é o vídeo de abertura do tema
        if (resto.isBlank()) resto = "Introdução"
        return num to resto
    }

    fun curto(nome: String, secao: String) = partes(nome, secao).second

    fun tempo(seg: Int): String {
        val h = seg / 3600; val m = seg % 3600 / 60; val s = seg % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    }

    /** "4h33" / "35 min" */
    fun duracaoCurta(seg: Int): String {
        val h = seg / 3600; val m = (seg % 3600 + 30) / 60
        return when { h > 0 && m > 0 -> "${h}h%02d".format(m); h > 0 -> "${h}h"; else -> "$m min" }
    }
}

/**
 * Esqueleto de carregamento: blocos cinza que "respiram" no formato do
 * conteúdo, no lugar de "Carregando…".
 */
object Esqueleto {
    fun bloco(ctx: android.content.Context, alturaDp: Float, raioDp: Float = 16f, larguraDp: Float = -1f): View =
        View(ctx).apply {
            background = Ui.fundo(Ui.cor(ctx, R.color.mp_superficie2), Ui.dp(ctx, raioDp).toFloat())
            layoutParams = android.widget.LinearLayout.LayoutParams(
                if (larguraDp < 0) -1 else Ui.dp(ctx, larguraDp), Ui.dp(ctx, alturaDp))
            android.animation.ObjectAnimator.ofFloat(this, "alpha", 1f, 0.45f).apply {
                duration = 750; repeatMode = android.animation.ValueAnimator.REVERSE
                repeatCount = android.animation.ValueAnimator.INFINITE
                interpolator = android.view.animation.AccelerateDecelerateInterpolator()
                start()
            }
        }

    /** Uma linha de lista: círculo + duas linhas de texto. */
    fun linha(ctx: android.content.Context): View = android.widget.LinearLayout(ctx).apply {
        orientation = android.widget.LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, Ui.dp(ctx, 8f), 0, Ui.dp(ctx, 8f))
        addView(bloco(ctx, 40f, 20f, 40f))
        addView(android.widget.LinearLayout(ctx).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(Ui.dp(ctx, 12f), 0, 0, 0)
            addView(bloco(ctx, 14f, 7f))
            addView(bloco(ctx, 11f, 6f, 150f).apply { (layoutParams as android.widget.LinearLayout.LayoutParams).topMargin = Ui.dp(ctx, 8f) })
        }, android.widget.LinearLayout.LayoutParams(0, -2, 1f))
    }
}

/** Barra de tempo do player em vermelho (como no YouTube). */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
fun barraVermelha(v: androidx.media3.ui.PlayerView) {
    val b = v.findViewById<View>(androidx.media3.ui.R.id.exo_progress) as? androidx.media3.ui.DefaultTimeBar ?: return
    b.setPlayedColor(0xFFFF1E2D.toInt())
    b.setScrubberColor(0xFFFF1E2D.toInt())
    b.setBufferedColor(0x66FFFFFF)
    b.setUnplayedColor(0x33FFFFFF)
}

/** Cores e peças visuais comuns a todas as telas (seguem o tema claro/escuro). */
object Ui {
    fun cor(ctx: Context, id: Int): Int {
        App.corDoTema(id)?.let { return it }
        // ícones: no tema que não define cor própria para eles, seguem o destaque do tema
        if (id == R.color.mp_icone) return cor(ctx, R.color.mp_destaque)
        if (id == R.color.mp_icone_fundo) return cor(ctx, R.color.mp_destaque_suave)
        return ContextCompat.getColor(ctx, id)
    }
    fun dp(ctx: Context, v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, ctx.resources.displayMetrics).toInt()

    fun fundo(cor: Int, raio: Float, borda: Int = 0, corBorda: Int = 0) = GradientDrawable().apply {
        setColor(cor); cornerRadius = raio
        if (borda > 0) setStroke(borda, corBorda)
    }

    /** Cartão de vidro do tema (reflexo no alto, translúcido embaixo, borda clara). */
    fun cartao(ctx: Context, raioDp: Float = 16f): GradientDrawable =
        App.brilho.cartao(dp(ctx, raioDp).toFloat(), dp(ctx, 1f))

    /**
     * Cartão de lista de vídeos (player e capítulo): contorno de 2dp na cor de destaque
     * do tema a 30%; com o vídeo atual dentro, contorno de destaque cheio e mais grosso.
     */
    fun cartaoLista(ctx: Context, destacado: Boolean = false): GradientDrawable =
        cartao(ctx, 16f).apply { contornoLista(ctx, this, destacado) }

    fun contornoLista(ctx: Context, g: GradientDrawable, destacado: Boolean) {
        val d = cor(ctx, R.color.mp_destaque)
        if (destacado) g.setStroke(dp(ctx, 2.5f), d) else g.setStroke(dp(ctx, 2f), (d and 0x00FFFFFF) or 0x4D000000)
    }

    /** Linha que separa os vídeos dentro do cartão de lista. */
    fun divisorLista(ctx: Context) = android.view.View(ctx).apply {
        setBackgroundColor(cor(ctx, R.color.mp_linha))
        layoutParams = android.widget.LinearLayout.LayoutParams(-1, dp(ctx, 1.5f).coerceAtLeast(2))
    }

    /** Cartão principal da tela, na cor principal do tema. */
    fun cartaoDestaque(ctx: Context, raioDp: Float = 20f): GradientDrawable =
        App.brilho.cartaoDestaque(dp(ctx, raioDp).toFloat(), dp(ctx, 1f))

    fun texto(ctx: Context, t: CharSequence, sp: Float, corId: Int, negrito: Boolean = false) = TextView(ctx).apply {
        text = t
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        setTextColor(cor(ctx, corId))
        if (negrito) setTypeface(typeface, android.graphics.Typeface.BOLD)
    }

    /** Rótulo pequeno em maiúsculas (cabeçalho de seção). */
    /** Faz o cartão/botão "afundar" de leve ao toque. */
    fun afundar(v: View): View {
        runCatching { v.stateListAnimator = android.animation.AnimatorInflater.loadStateListAnimator(v.context, R.animator.afundar) }
        return v
    }

    /** Rótulo de seção: em maiúsculas, na cor do tema. */
    fun rotulo(ctx: Context, t: String) = texto(ctx, t.uppercase(), 11.5f, R.color.mp_destaque, true).apply {
        letterSpacing = 0.08f
    }

    /** Selo arredondado colorido (ex.: "No pCloud", "360p"). */
    fun selo(ctx: Context, t: String, corId: Int, fundoId: Int) = texto(ctx, t, 11.5f, corId, true).apply {
        background = fundo(cor(ctx, fundoId), dp(ctx, 10f).toFloat())
        setPadding(dp(ctx, 8f), dp(ctx, 3f), dp(ctx, 8f), dp(ctx, 3f))
    }

    /** Aviso de rodapé (com ação opcional), acima da barra de navegação. */
    fun aviso(act: Activity, msg: String, acao: String? = null, aoTocar: (() -> Unit)? = null) {
        val raiz = act.findViewById<View>(android.R.id.content) ?: return
        val s = Snackbar.make(raiz, msg, if (acao != null) 5000 else Snackbar.LENGTH_LONG)
        if (acao != null && aoTocar != null) s.setAction(acao) { aoTocar() }
        s.setBackgroundTint(App.brilho.superficieSolida)
        s.setTextColor(cor(act, R.color.mp_texto))
        s.setActionTextColor(cor(act, R.color.mp_destaque))
        s.show()
    }

    /** Aplica as margens das barras do sistema como espaçamento interno. */
    fun margensDoSistema(v: View, topo: Boolean = true, baixo: Boolean = true) {
        ViewCompat.setOnApplyWindowInsetsListener(v) { view, ins ->
            val b = ins.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(b.left, if (topo) b.top else 0, b.right, if (baixo) b.bottom else 0)
            ins
        }
    }
}

/**
 * Barra de navegação flutuante.
 * - Telas do app ([fixa] = true): fica sempre à vista; some ao rolar para baixo e
 *   volta ao rolar para cima (ou ao chegar no fim da lista).
 * - Site ([fixa] = false): discreta; aparece ao rolar para cima ou ao tocar no
 *   puxador, e some sozinha depois de alguns segundos sem uso.
 */
class BarraNavegacao(
    private val act: Activity, raiz: FrameLayout, private val atual: Int,
    private val considerarBarrasDoSistema: Boolean = true,
    private val fixa: Boolean = true
) {

    val view: BottomNavigationView = BottomNavigationView(act)
    private val handler = Handler(Looper.getMainLooper())
    private var visivel = false
    private var ignorar = false
    private val puxador: View? = if (fixa) null else View(act)

    /** Botão que aparece e some junto com a barra (ex.: "Baixar" no site). */
    var extra: View? = null
        set(v) { field = v; v?.let { if (!visivel) { it.alpha = 0f; it.translationY = Ui.dp(act, 24f).toFloat(); it.visibility = View.INVISIBLE } } }

    /** Quando true (ex.: player aberto), a barra não aparece. */
    var bloqueada = false
        set(v) {
            field = v
            if (v) ocultar(true) else if (fixa) mostrar()
            atualizarPuxador()
        }

    private val esconder = Runnable { ocultar() }

    init {
        view.inflateMenu(R.menu.navegacao)
        view.labelVisibilityMode = NavigationBarView.LABEL_VISIBILITY_LABELED
        // vidro: leve reflexo no alto e borda na cor do tema (visível nos claros)
        view.background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Ui.cor(act, R.color.mp_nav), Ui.cor(act, R.color.mp_nav))).apply {
            cornerRadius = Ui.dp(act, 28f).toFloat()
            setStroke(Ui.dp(act, 1f), if (App.brilho.escuro) 0x38FFFFFF else ((Ui.cor(act, R.color.mp_destaque) and 0x00FFFFFF) or 0x4D000000))
        }
        view.elevation = Ui.dp(act, 8f).toFloat()
        view.itemActiveIndicatorColor = android.content.res.ColorStateList.valueOf(Ui.cor(act, R.color.mp_destaque_suave))
        // cores: ativo em destaque, inativos discretos
        val estados = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        val cores = android.content.res.ColorStateList(estados, intArrayOf(Ui.cor(act, R.color.mp_destaque), Ui.cor(act, R.color.mp_texto2)))
        view.itemIconTintList = cores
        view.itemTextColor = cores
        view.itemIconSize = Ui.dp(act, 22f)
        // mais baixa que o padrão (80dp)
        runCatching { view.itemPaddingTop = Ui.dp(act, 8f); view.itemPaddingBottom = Ui.dp(act, 10f) }
        val m = Ui.dp(act, 12f)
        val lp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(act, 66f), Gravity.BOTTOM)
            .apply { setMargins(m, 0, m, m) }
        raiz.addView(view, lp)

        // puxador (só no site): tracinho no rodapé que mostra a barra
        puxador?.let { p ->
            val alvo = FrameLayout(act).apply {
                addView(p, FrameLayout.LayoutParams(Ui.dp(act, 40f), Ui.dp(act, 5f), Gravity.CENTER))
                contentDescription = "Mostrar o menu"
                setOnClickListener { mostrar() }
                setOnTouchListener { v, e ->
                    if (e.actionMasked == MotionEvent.ACTION_MOVE || e.actionMasked == MotionEvent.ACTION_UP) mostrar()
                    false
                }
            }
            p.background = Ui.fundo(Ui.cor(act, R.color.mp_texto2), Ui.dp(act, 3f).toFloat())
            p.alpha = 0.55f
            raiz.addView(alvo, FrameLayout.LayoutParams(Ui.dp(act, 96f), Ui.dp(act, 22f), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        }

        // a barra fica acima da barra de gestos do sistema
        ViewCompat.setOnApplyWindowInsetsListener(view) { v, ins ->
            val b = ins.getInsets(WindowInsetsCompat.Type.systemBars())
            val base = if (considerarBarrasDoSistema) b.bottom else 0
            (v.layoutParams as FrameLayout.LayoutParams).bottomMargin = m + base
            v.setPadding(0, 0, 0, 0)
            v.requestLayout()
            (puxador?.parent as? View)?.let { a -> (a.layoutParams as FrameLayout.LayoutParams).bottomMargin = base + Ui.dp(act, 2f); a.requestLayout() }
            ins
        }
        selecionar(atual)
        view.setOnItemSelectedListener { item ->
            if (ignorar) return@setOnItemSelectedListener true
            mostrar()
            if (item.itemId != atual) ir(act, item.itemId)
            true
        }
        view.setOnItemReselectedListener { item ->
            // tocar de novo em "Site": menu com a página inicial do Estratégia
            if (item.itemId == R.id.nav_aulas && act is MainActivity) act.menuSite()
        }
        // segurar "Site" (de qualquer tela): vai direto para a página inicial
        view.post {
            view.findViewById<View>(R.id.nav_aulas)?.setOnLongClickListener {
                if (act is MainActivity) act.irParaInicio()
                else {
                    act.startActivity(android.content.Intent(act, MainActivity::class.java)
                        .putExtra("acao", "inicio").addFlags(android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
                    @Suppress("DEPRECATION") act.overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
                }
                true
            }
        }
        // tocar na barra mantém ela visível
        view.setOnTouchListener { _, e -> if (e.actionMasked == MotionEvent.ACTION_DOWN) mostrar(); false }
        view.visibility = View.INVISIBLE
        view.post {
            view.translationY = view.height * 1.6f
            view.alpha = 0f
            view.visibility = View.VISIBLE
            if (fixa) mostrar()
            atualizarPuxador()
        }
    }

    /** Ao voltar para a tela: marca a aba certa e mostra a barra. */
    fun aoVoltar() { selecionar(atual); mostrar(2200) }

    fun selecionar(id: Int) {
        ignorar = true
        view.selectedItemId = id
        ignorar = false
    }

    /** A tela rolou [dy] (positivo = para baixo). */
    fun rolou(dy: Int) {
        if (dy < -6) mostrar() else if (dy > 12) ocultar()
    }

    /** Mostra a barra; no site, ela some sozinha após [ms] sem atividade. */
    fun mostrar(ms: Long = 3000) {
        if (bloqueada) return
        if (!visivel) {
            visivel = true
            view.animate().translationY(0f).alpha(1f).setDuration(220).setInterpolator(DecelerateInterpolator()).start()
            extra?.let { e -> e.visibility = View.VISIBLE; e.animate().translationY(0f).alpha(1f).setDuration(220).start() }
            atualizarPuxador()
        }
        handler.removeCallbacks(esconder)
        if (!fixa) handler.postDelayed(esconder, ms)
    }

    fun ocultar(imediato: Boolean = false) {
        handler.removeCallbacks(esconder)
        if (!visivel && !imediato) return
        visivel = false
        val alvo = (view.height + Ui.dp(act, 40f)).toFloat()
        if (imediato) { view.translationY = alvo; view.alpha = 0f }
        else view.animate().translationY(alvo).alpha(0f).setDuration(200).start()
        extra?.let { e ->
            if (imediato) { e.alpha = 0f; e.visibility = View.INVISIBLE }
            else e.animate().alpha(0f).translationY(Ui.dp(act, 24f).toFloat()).setDuration(180).withEndAction { if (!visivel) e.visibility = View.INVISIBLE }.start()
        }
        atualizarPuxador()
    }

    private fun atualizarPuxador() {
        val p = (puxador?.parent as? View) ?: return
        val mostrar = !visivel && !bloqueada
        p.animate().alpha(if (mostrar) 1f else 0f).setDuration(180).start()
        p.isClickable = mostrar
    }

    companion object {
        /** Navega entre as telas principais sem empilhar cópias. */
        fun ir(act: Activity, id: Int) {
            val destino = when (id) {
                R.id.nav_playlists -> Intent(act, PlaylistsActivity::class.java)
                R.id.nav_aulas -> Intent(act, MainActivity::class.java)
                R.id.nav_youtube -> Intent(act, YoutubeActivity::class.java)
                R.id.nav_baixar -> Intent(act, MainActivity::class.java).putExtra("acao", "baixar")
                R.id.nav_downloads -> Intent(act, DownloadsActivity::class.java)
                R.id.nav_ajustes -> Intent(act, AjustesActivity::class.java)
                else -> return
            }
            if (act is MainActivity && id == R.id.nav_baixar) { act.acaoBaixar(); return }
            destino.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            act.startActivity(destino)
            @Suppress("DEPRECATION")
            act.overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
        }
    }
}
