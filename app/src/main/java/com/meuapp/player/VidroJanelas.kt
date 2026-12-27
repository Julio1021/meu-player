package com.meuapp.player

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.animation.DecelerateInterpolator
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import kotlin.math.abs
import kotlin.math.max

/*
 * O que fica por cima das telas: diálogos e folhas. No tema Vidro Profundo eles são placas de vidro e a tela de trás
 * recua enquanto estão abertos; nos outros temas, são exatamente os do Material, como sempre.
 */

/** Diálogo do app. */
internal class Janela(ctx: Context) : MaterialAlertDialogBuilder(ctx) {
    init { if (VidroProfundo.ligado) setBackground(VidroProfundo.placa(ctx, Ui.dp(ctx, 24f).toFloat())) }

    override fun create(): androidx.appcompat.app.AlertDialog = super.create().also {
        it.window?.decorView?.let(::botoesInteiros)
        if (!VidroProfundo.ligado) return@also
        // o Android corta a janela no contorno do fundo: a grossura e a sombra da placa ficam fora dele
        it.window?.setClipToOutline(false)
        Recuo.ligarA(it.window, context)
    }

    /**
     * Botões que não cabem lado a lado ficam um embaixo do outro e, com um conteúdo comprido, o Android mostra só o primeiro
     * e um pedaço do segundo. Aqui eles aparecem inteiros: quem encolhe é o conteúdo, que rola.
     */
    private fun botoesInteiros(raiz: View) = raiz.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
        val painel = raiz.findViewById<View>(androidx.appcompat.R.id.buttonPanel) as? ViewGroup ?: return@addOnLayoutChangeListener
        val meio = listOf(androidx.appcompat.R.id.customPanel, androidx.appcompat.R.id.contentPanel)
            .firstNotNullOfOrNull { id -> raiz.findViewById<View>(id)?.takeIf { v -> v.visibility == View.VISIBLE && v.height > 0 } }?.height ?: 0
        val falta = (painel.getChildAt(0)?.height ?: 0) - painel.height
        val alvo = when {
            // sobrando pouco para o conteúdo (teclado aberto, celular deitado), fica como o Android faz
            falta > 0 && meio - falta >= Ui.dp(context, 120f) -> painel.height + falta
            falta <= 0 && painel.minimumHeight > 0 && meio < Ui.dp(context, 80f) -> 0
            else -> return@addOnLayoutChangeListener
        }
        if (painel.minimumHeight != alvo) painel.post { painel.minimumHeight = alvo }
    }
}

/** Folha que sobe de baixo. */
internal class Folha(ctx: Context) : BottomSheetDialog(ctx) {

    /** O conteúdo começa abaixo do puxador (o espaço vai nele: a folha refaz o próprio, por causa da barra de status). */
    override fun setContentView(view: View) {
        if (VidroProfundo.ligado) {
            view.setPadding(view.paddingLeft, view.paddingTop + Ui.dp(context, 18f), view.paddingRight, view.paddingBottom)
            // folha comprida: o que rola some aos poucos embaixo do puxador e no pé, em vez de um corte reto
            if (view is android.widget.ScrollView) { view.isVerticalFadingEdgeEnabled = true; view.setFadingEdgeLength(Ui.dp(context, 20f)) }
        }
        super.setContentView(view)
    }

    override fun onStart() {
        super.onStart()
        if (!VidroProfundo.ligado) return
        val f = findViewById<View>(com.google.android.material.R.id.design_bottom_sheet) ?: return
        if (f.background is PlacaVidro) return
        val d = context.resources.displayMetrics.density
        f.background = PlacaVidro(d, 26f * d, 0f, folha = true)
        f.foreground = PuxadorVidro(d) { f.paddingTop }
        Recuo.ligarA(window, context)
    }
}

/**
 * A tela de trás recua um pouco enquanto um diálogo ou uma folha está na frente. O cenário fica parado: quem recua são
 * os cartões, com o pé da tela preso no lugar (senão apareceria embaixo o corte de onde ela termina). Nunca nas telas de
 * vídeo nem no Site (página da web), que não devem ser redimensionados.
 */
internal object Recuo {
    private val abertas = WeakHashMap<Activity, Int>()

    fun atividade(ctx: Context?): Activity? {
        var c = ctx
        while (c is ContextWrapper) { if (c is Activity) return c; c = c.baseContext }
        return null
    }

    fun ligarA(janela: Window?, ctx: Context) {
        val a = atividade(ctx) ?: return
        if (a is MainActivity || a is PlaylistPlayerActivity || a is YtPlayerActivity || a is OfflinePlayerActivity) return
        val tela = WeakReference(a)
        janela?.decorView?.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { tela.get()?.let { mudar(it, 1) } }
            override fun onViewDetachedFromWindow(v: View) { tela.get()?.let { mudar(it, -1) } }
        })
    }

    private fun mudar(a: Activity, n: Int) {
        val antes = abertas[a] ?: 0
        val agora = max(0, antes + n)
        abertas[a] = agora
        if ((antes == 0) == (agora == 0)) return
        val v = a.findViewById<ViewGroup>(android.R.id.content)?.getChildAt(0) ?: return
        val e = if (agora > 0) 0.94f else 1f
        v.pivotX = v.width / 2f; v.pivotY = v.height.toFloat()
        v.animate().scaleX(e).scaleY(e).setDuration(if (agora > 0) 340 else 260).setInterpolator(DecelerateInterpolator(1.8f)).start()
    }
}

/**
 * "A luz acompanha o celular": as luzes do cenário andam um pouco com a inclinação, como um vidro na mão. Vem
 * desligada (o sensor gasta um pouco de bateria) e só vale no Vidro Profundo, fora das telas de vídeo.
 */
internal object LuzViva : SensorEventListener {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("ui", Context.MODE_PRIVATE)
    fun ligada(ctx: Context) = prefs(ctx).getBoolean("luz_inclinacao", false)

    fun definir(a: Activity, v: Boolean) {
        prefs(a).edit().putBoolean("luz_inclinacao", v).apply()
        if (v) aoAbrir(a) else { parar(); centrar(a) }
    }

    private var sensores: SensorManager? = null
    private var tela: WeakReference<Activity>? = null
    private var dens = 1f
    // posição de repouso: a de como a pessoa está segurando (acompanha devagar) e a luz, já suavizada
    private var temBase = false
    private var bx = 0f; private var by = 0f
    private var lx = 0f; private var ly = 0f

    fun aoAbrir(a: Activity) {
        if (!VidroProfundo.ligado || !ligada(a) || sensores != null) return
        if (a is PlaylistPlayerActivity || a is YtPlayerActivity || a is OfflinePlayerActivity) return
        runCatching {
            val sm = a.getSystemService(SensorManager::class.java) ?: return
            val s = sm.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
            dens = a.resources.displayMetrics.density
            temBase = false
            if (sm.registerListener(this, s, SensorManager.SENSOR_DELAY_GAME)) { sensores = sm; tela = WeakReference(a) }
        }
    }

    fun aoSair(a: Activity) { if (tela?.get() === a) parar() }

    private fun parar() { runCatching { sensores?.unregisterListener(this) }; sensores = null; tela = null }

    private fun centrar(a: Activity) {
        lx = 0f; ly = 0f; VidroProfundo.luzX = 0f; VidroProfundo.luzY = 0f
        Palco.redesenharTudo(); a.window?.decorView?.invalidate()
    }

    override fun onSensorChanged(e: SensorEvent) {
        val gx = e.values[0] / 9.81f; val gy = e.values[1] / 9.81f
        if (!temBase) { bx = gx; by = gy; temBase = true }
        bx += (gx - bx) * 0.006f; by += (gy - by) * 0.006f
        val max = 70f * dens
        lx += (((gx - bx) * 150f * dens).coerceIn(-max, max) - lx) * 0.12f
        ly += (((gy - by) * 150f * dens).coerceIn(-max, max) - ly) * 0.12f
        if (abs(lx - VidroProfundo.luzX) < 1f && abs(ly - VidroProfundo.luzY) < 1f) return
        VidroProfundo.luzX = lx; VidroProfundo.luzY = ly
        Palco.redesenharTudo()
        tela?.get()?.window?.decorView?.invalidate()
    }

    override fun onAccuracyChanged(s: Sensor?, n: Int) {}
}
