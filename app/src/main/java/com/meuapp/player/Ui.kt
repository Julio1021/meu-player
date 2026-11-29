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

/** Cores e peças visuais comuns a todas as telas (seguem o tema claro/escuro). */
object Ui {
    fun cor(ctx: Context, id: Int) = ContextCompat.getColor(ctx, id)
    fun dp(ctx: Context, v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, ctx.resources.displayMetrics).toInt()

    fun fundo(cor: Int, raio: Float, borda: Int = 0, corBorda: Int = 0) = GradientDrawable().apply {
        setColor(cor); cornerRadius = raio
        if (borda > 0) setStroke(borda, corBorda)
    }

    fun cartao(ctx: Context, raioDp: Float = 16f) =
        fundo(cor(ctx, R.color.mp_superficie), dp(ctx, raioDp).toFloat(), dp(ctx, 1f), cor(ctx, R.color.mp_linha))

    fun texto(ctx: Context, t: CharSequence, sp: Float, corId: Int, negrito: Boolean = false) = TextView(ctx).apply {
        text = t
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        setTextColor(cor(ctx, corId))
        if (negrito) setTypeface(typeface, android.graphics.Typeface.BOLD)
    }

    /** Rótulo pequeno em maiúsculas (cabeçalho de seção). */
    fun rotulo(ctx: Context, t: String) = texto(ctx, t.uppercase(), 11.5f, R.color.mp_texto2, true).apply {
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
        s.setBackgroundTint(cor(act, R.color.mp_superficie2))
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
 * Barra de navegação flutuante e discreta: aparece quando a tela rola (ou ao
 * abrir a tela) e some sozinha depois de alguns segundos sem atividade.
 */
class BarraNavegacao(
    private val act: Activity, raiz: FrameLayout, private val atual: Int,
    private val considerarBarrasDoSistema: Boolean = true
) {

    val view: BottomNavigationView = BottomNavigationView(act)
    private val handler = Handler(Looper.getMainLooper())
    private var visivel = false
    private var ignorar = false

    /** Quando true (ex.: player aberto), a barra não aparece. */
    var bloqueada = false
        set(v) { field = v; if (v) ocultar(true) }

    private val esconder = Runnable { ocultar() }

    init {
        view.inflateMenu(R.menu.navegacao)
        view.labelVisibilityMode = NavigationBarView.LABEL_VISIBILITY_LABELED
        view.background = act.getDrawable(R.drawable.fundo_nav)
        view.elevation = Ui.dp(act, 8f).toFloat()
        view.itemActiveIndicatorColor = android.content.res.ColorStateList.valueOf(Ui.cor(act, R.color.mp_destaque_suave))
        val m = Ui.dp(act, 14f)
        val lp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM).apply { setMargins(m, 0, m, m) }
        raiz.addView(view, lp)
        // a barra fica acima da barra de gestos do sistema
        ViewCompat.setOnApplyWindowInsetsListener(view) { v, ins ->
            val b = ins.getInsets(WindowInsetsCompat.Type.systemBars())
            (v.layoutParams as FrameLayout.LayoutParams).bottomMargin = m + if (considerarBarrasDoSistema) b.bottom else 0
            v.setPadding(0, 0, 0, 0)
            v.requestLayout()
            ins
        }
        selecionar(atual)
        view.setOnItemSelectedListener { item ->
            if (ignorar) return@setOnItemSelectedListener true
            mostrar()
            if (item.itemId != atual || item.itemId == R.id.nav_baixar) ir(act, item.itemId)
            item.itemId != R.id.nav_baixar
        }
        view.setOnItemReselectedListener { item -> if (item.itemId == R.id.nav_baixar) ir(act, item.itemId) }
        // tocar na barra mantém ela visível
        view.setOnTouchListener { _, e -> if (e.actionMasked == MotionEvent.ACTION_DOWN) mostrar(); false }
        view.visibility = View.INVISIBLE
        view.post {
            view.translationY = view.height * 1.6f
            view.alpha = 0f
            view.visibility = View.VISIBLE
        }
    }

    /** Ao voltar para a tela: marca a aba certa e mostra a barra por um instante. */
    fun aoVoltar() { selecionar(atual); mostrar(2200) }

    fun selecionar(id: Int) {
        ignorar = true
        view.selectedItemId = id
        ignorar = false
    }

    /** Mostra a barra e agenda para sumir após [ms] sem atividade. */
    fun mostrar(ms: Long = 2800) {
        if (bloqueada) return
        if (!visivel) {
            visivel = true
            view.animate().translationY(0f).alpha(1f).setDuration(240).setInterpolator(DecelerateInterpolator()).start()
        }
        handler.removeCallbacks(esconder)
        handler.postDelayed(esconder, ms)
    }

    fun ocultar(imediato: Boolean = false) {
        handler.removeCallbacks(esconder)
        if (!visivel && !imediato) return
        visivel = false
        val alvo = (view.height + Ui.dp(act, 40f)).toFloat()
        if (imediato) { view.translationY = alvo; view.alpha = 0f }
        else view.animate().translationY(alvo).alpha(0f).setDuration(220).start()
    }

    companion object {
        /** Navega entre as telas principais sem empilhar cópias. */
        fun ir(act: Activity, id: Int) {
            val destino = when (id) {
                R.id.nav_aulas -> Intent(act, MainActivity::class.java)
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
