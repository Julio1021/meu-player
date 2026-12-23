package com.meuapp.player

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.ImageView
import kotlin.math.min

/**
 * Botão redondo de duas ações:
 * - toque rápido: o clique normal ([setOnClickListener]);
 * - segurar: depois de [inicioMs] um anel começa a se fechar em volta do botão, do topo no
 *   sentido horário, e o ícone vira um cadeado aberto cuja alça desce conforme o anel fecha.
 *   Com [duracaoMs] desde o toque, o anel completa e chama [aoCompletar].
 *   Soltar antes (ou arrastar o dedo para fora) faz o anel voltar suave, sem fazer nada.
 *
 * O tempo é contado pelo relógio, não por animador: com as animações do Android desligadas
 * o anel continua levando o tempo certo (não completa sozinho num instante).
 * O anel é desenhado fora do botão; o pai precisa de clipChildren = false e de espaço em volta.
 */
@SuppressLint("ViewConstructor")
class BotaoSegurar(ctx: Context, icone: Int, corIcone: Int) : FrameLayout(ctx) {

    /** Tempo total, do toque até travar. */
    var duracaoMs = 1800L
    /** Até aqui ainda é um toque rápido; depois disso o anel aparece. */
    var inicioMs = 300L
    var corAnel = corIcone
        set(v) { field = v; redesenhar() }
    var corTrilho = 0x33000000
        set(v) { field = v; redesenhar() }

    /** O anel começou a aparecer (vibração leve). */
    var aoComecar: (() -> Unit)? = null
    /** O anel passou de mais um terço (1, 2): vibração de marca, qualquer que seja o tempo. */
    var aoMarcar: ((Int) -> Unit)? = null
    /** O anel completou. Chame [reiniciar] quando o botão puder voltar ao normal. */
    var aoCompletar: (() -> Unit)? = null

    private enum class Estado { PARADO, ESPERANDO, SEGURANDO, VOLTANDO, COMPLETO }
    private var estado = Estado.PARADO

    /** O ícone do botão (para trocar a imagem ou a cor por fora). */
    val icone: ImageView get() = seta

    /** Dedo no botão, antes de completar: o botão não deve sumir agora. */
    val segurando get() = estado == Estado.ESPERANDO || estado == Estado.SEGURANDO

    private val seta = ImageView(ctx).apply {
        setImageResource(icone); imageTintList = ColorStateList.valueOf(corIcone)
    }
    private val cadeado = IconeCadeado(ctx).apply { cor = corIcone; abertura = 1f; alpha = 0f }

    private var tocouEm = 0L
    private var segurandoDesde = 0L
    private var voltandoDesde = 0L
    private var marcas = 0
    private var progresso = 0f      // 0..1: quanto do anel já fechou
    private var trilho = 0f         // 0..1: presença do anel (aparece e some)
    private var troca = 0f          // 0 = seta, 1 = cadeado
    private var pVolta = 0f; private var tVolta = 0f; private var cVolta = 0f

    private val folga = ViewConfiguration.get(ctx).scaledTouchSlop
    private val espessura = Ui.dp(ctx, 3.5f).toFloat()
    private val vao = Ui.dp(ctx, 3f).toFloat()
    private val tinta = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val arco = RectF()
    private val quadro = Runnable { passo() }

    init {
        isClickable = true; isFocusable = true
        setWillNotDraw(false)
        val lado = Ui.dp(ctx, 24f)
        addView(seta, LayoutParams(lado, lado, Gravity.CENTER))
        addView(cadeado, LayoutParams(Ui.dp(ctx, 22f), Ui.dp(ctx, 22f), Gravity.CENTER))
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!isEnabled) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (estado == Estado.COMPLETO) return true
                zerar()
                tocouEm = SystemClock.uptimeMillis(); marcas = 0
                estado = Estado.ESPERANDO
                drawableHotspotChanged(e.x, e.y); isPressed = true
                agendar()
            }
            MotionEvent.ACTION_MOVE -> {
                if (segurando) {
                    drawableHotspotChanged(e.x, e.y)
                    val fora = e.x < -folga || e.y < -folga || e.x > width + folga || e.y > height + folga
                    if (fora) cancelar()
                }
            }
            MotionEvent.ACTION_UP -> when (estado) {
                // soltou antes do anel aparecer: é um toque, faz o de sempre
                Estado.ESPERANDO -> { estado = Estado.PARADO; isPressed = false; removeCallbacks(quadro); performClick() }
                Estado.SEGURANDO -> cancelar()
                else -> {}
            }
            MotionEvent.ACTION_CANCEL -> cancelar()
        }
        return true
    }

    override fun performClick(): Boolean = super.performClick()

    /** Para o segurar em andamento: o anel volta suave e nada acontece. */
    fun cancelar() {
        when (estado) {
            Estado.ESPERANDO -> { estado = Estado.PARADO; isPressed = false; removeCallbacks(quadro) }
            Estado.SEGURANDO -> {
                estado = Estado.VOLTANDO; isPressed = false
                voltandoDesde = SystemClock.uptimeMillis()
                pVolta = progresso; tVolta = trilho; cVolta = troca
                agendar()
            }
            else -> {}
        }
    }

    /** Volta ao estado normal (seta, sem anel), sem animação. */
    fun reiniciar() {
        removeCallbacks(quadro)
        estado = Estado.PARADO; isPressed = false
        zerar()
    }

    private fun zerar() {
        progresso = 0f; trilho = 0f; troca = 0f
        cadeado.abertura = 1f
        aplicar()
    }

    private fun agendar() { removeCallbacks(quadro); postOnAnimation(quadro) }

    private fun passo() {
        val agora = SystemClock.uptimeMillis()
        val t = agora - tocouEm
        when (estado) {
            Estado.ESPERANDO -> if (t >= inicioMs) {
                estado = Estado.SEGURANDO; segurandoDesde = agora
                isPressed = false          // o anel passa a mostrar o toque; o botão não fica cinza
                aoComecar?.invoke()
            }
            Estado.SEGURANDO -> {
                val dentro = (agora - segurandoDesde).toFloat()
                progresso = ((t - inicioMs).toFloat() / (duracaoMs - inicioMs)).coerceIn(0f, 1f)
                trilho = min(1f, dentro / 160f)
                troca = min(1f, dentro / 200f)
                val s = (progresso * 3f).toInt()
                if (s > marcas && s < 3) { marcas = s; aoMarcar?.invoke(s) }
                if (t >= duracaoMs) { completar(); return }
            }
            Estado.VOLTANDO -> {
                val f = ((agora - voltandoDesde) / 280f).coerceIn(0f, 1f)
                val d = 1f - (1f - f) * (1f - f)      // desacelera no fim
                progresso = pVolta * (1f - d); trilho = tVolta * (1f - d); troca = cVolta * (1f - d)
                if (f >= 1f) { estado = Estado.PARADO; zerar(); return }
            }
            else -> return
        }
        aplicar()
        postOnAnimation(quadro)
    }

    private fun completar() {
        estado = Estado.COMPLETO
        progresso = 1f; trilho = 1f; troca = 1f
        isPressed = false
        aplicar()
        cadeado.fechar()
        aoCompletar?.invoke()
    }

    private fun aplicar() {
        seta.alpha = 1f - troca
        seta.scaleX = 1f - 0.4f * troca; seta.scaleY = seta.scaleX
        seta.translationY = -Ui.dp(context, 4f) * troca
        cadeado.alpha = troca
        cadeado.scaleX = 0.6f + 0.4f * troca; cadeado.scaleY = cadeado.scaleX
        // a alça desce conforme o anel fecha; o clique final (ao completar) a encaixa
        if (estado != Estado.COMPLETO) cadeado.abertura = 1f - 0.7f * progresso
        redesenhar()
    }

    /** O anel fica fora dos limites do botão: o pai também é redesenhado, senão sobra rastro. */
    private fun redesenhar() {
        invalidate()
        (parent as? View)?.invalidate()
    }

    override fun draw(c: Canvas) {
        super.draw(c)
        if (trilho <= 0f) return
        val cx = width / 2f; val cy = height / 2f
        val r = min(width, height) / 2f + vao + espessura / 2f
        arco.set(cx - r, cy - r, cx + r, cy + r)
        tinta.strokeWidth = espessura
        tinta.color = comAlfa(corTrilho, trilho)
        c.drawCircle(cx, cy, r, tinta)
        if (progresso > 0f) {
            tinta.color = comAlfa(corAnel, trilho)
            if (progresso >= 1f) c.drawCircle(cx, cy, r, tinta)
            else c.drawArc(arco, -90f, 360f * progresso, false, tinta)
        }
    }

    private fun comAlfa(cor: Int, f: Float): Int {
        val a = ((cor ushr 24) * f).toInt().coerceIn(0, 255)
        return (cor and 0x00FFFFFF) or (a shl 24)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(quadro)
        if (estado != Estado.COMPLETO) { estado = Estado.PARADO; zerar() }
        super.onDetachedFromWindow()
    }
}
