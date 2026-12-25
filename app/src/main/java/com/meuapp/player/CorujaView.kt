package com.meuapp.player

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.os.Build
import android.provider.Settings
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** Liga/desliga a coruja da troca de vídeo (Ajustes › Reprodução). */
object CorujaPref {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("ui", Context.MODE_PRIVATE)
    fun ligada(ctx: Context) = prefs(ctx).getBoolean("coruja_transicao", true)
    fun definir(ctx: Context, v: Boolean) = prefs(ctx).edit().putBoolean("coruja_transicao", v).apply()
}

/**
 * Movimentos da coruja em função do tempo (s) e do progresso da contagem (0..1).
 * Contas puras, sem Android, para poder testar.
 */
object CorujaMov {
    /** Quanto os olhos estão abertos (1 = abertos, 0 = fechados): uma piscada a cada segundo da contagem. */
    fun olhos(t: Float): Float {
        val f = ((t % 1f) + 1f) % 1f
        return when {
            f < 0.07f -> 1f - f / 0.07f
            f < 0.14f -> (f - 0.07f) / 0.07f
            else -> 1f
        }.coerceIn(0f, 1f)
    }

    /** Inclinação do corpo, em graus (balança devagar de um lado para o outro). */
    fun inclinacao(t: Float): Float = (5.0 * sin(2 * PI * t / 2.6)).toFloat()

    /** Deslocamento do rosto para o lado (parece virar a cabeça), em unidades do desenho. */
    fun rosto(t: Float): Float = (0.9 * sin(2 * PI * t / 2.6 + 0.6)).toFloat()

    /** Início do "voo" no fim da contagem. */
    const val INICIO_FINAL = 0.84f

    /** Abertura das asas (0 = dobradas, 1 = bem abertas): duas batidas no fim da contagem. */
    fun asas(p: Float): Float {
        if (p < INICIO_FINAL || p > 1f) return 0f
        val f = (p - INICIO_FINAL) / (1f - INICIO_FINAL)
        return abs(sin(f * 2.0 * PI)).toFloat().coerceIn(0f, 1f)
    }

    /** Altura do pulinho no fim (0 = no galho, 1 = no alto). */
    fun pulo(p: Float): Float {
        if (p < INICIO_FINAL || p > 1f) return 0f
        val f = (p - INICIO_FINAL) / (1f - INICIO_FINAL)
        return sin(f * PI).toFloat().coerceIn(0f, 1f)
    }

    /** Brilho de cada estrelinha em volta do anel (0..1), cada uma no seu ritmo. */
    fun estrela(t: Float, i: Int): Float = (0.5 + 0.5 * sin(2 * PI * (t / 1.4 + i * 0.23))).toFloat().coerceIn(0f, 1f)

    /** Quanto o confete já se espalhou (0..1) no fim da contagem. */
    fun confete(p: Float): Float =
        if (p < INICIO_FINAL) 0f else ((p - INICIO_FINAL) / (1f - INICIO_FINAL)).coerceIn(0f, 1f)
}

/**
 * Coruja da tela "A seguir": anel colorido da contagem de 5 s com uma coruja no meio.
 * Pisca a cada segundo, balança, bate as asas e pula no fim; no fim do capítulo, fica feliz com confete.
 * Desenhada no próprio app (sem imagens), num espaço de 80×80 unidades.
 */
class CorujaView(ctx: Context, private val destaque: Int) : View(ctx) {

    enum class Modo { CONTANDO, FESTA }

    var modo = Modo.CONTANDO
        set(v) { field = v; inicio = System.nanoTime(); invalidate() }

    /** Progresso da contagem, de 0 a 1. */
    var progresso = 0f
        set(v) { field = v.coerceIn(0f, 1f); if (!animando) invalidate() }

    private var inicio = System.nanoTime()
    private var relogio: ValueAnimator? = null
    private val animando get() = relogio?.isRunning == true

    private val tinta = Paint(Paint.ANTI_ALIAS_FLAG)
    private val traco = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val oval = RectF()
    private val caminho = Path()

    // cores do anel: do destaque do tema passando por rosa, laranja, amarelo e verde
    private val coresAnel = intArrayOf(destaque, 0xFFFF5FA2.toInt(), 0xFFFF9F43.toInt(), 0xFFFFD93D.toInt(), 0xFF4ADE80.toInt(), destaque)
    private val coresFesta = intArrayOf(destaque, 0xFFFF5FA2.toInt(), 0xFFFFD93D.toInt(), 0xFF4ADE80.toInt(), 0xFF5AC8FA.toInt(), 0xFFB388FF.toInt())

    private val sombraAnel = SweepGradient(40f, 40f, coresAnel, null).apply {
        setLocalMatrix(Matrix().apply { setRotate(-90f, 40f, 40f) })
    }
    private val halo = RadialGradient(40f, 40f, 36f, intArrayOf(androidx.core.graphics.ColorUtils.setAlphaComponent(destaque, 70), androidx.core.graphics.ColorUtils.setAlphaComponent(destaque, 22), androidx.core.graphics.ColorUtils.setAlphaComponent(destaque, 0)), floatArrayOf(0f, 0.7f, 1f), Shader.TileMode.CLAMP)
    private val corpoShader = RadialGradient(36f, 32f, 34f, intArrayOf(0xFFA87650.toInt(), 0xFF8B5E3C.toInt(), 0xFF5E3C22.toInt()), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
    private val barrigaShader = RadialGradient(38f, 46f, 14f, 0xFFFBF1DE.toInt(), 0xFFDCC39A.toInt(), Shader.TileMode.CLAMP)
    private val galhoShader = LinearGradient(0f, 62f, 0f, 67f, 0xFF7A5232.toInt(), 0xFF4A2F1A.toInt(), Shader.TileMode.CLAMP)
    private val asaShader = LinearGradient(0f, 38f, 0f, 61f, 0xFF7A5030.toInt(), 0xFF4F321C.toInt(), Shader.TileMode.CLAMP)
    private val tufoShader = LinearGradient(0f, 30f, 0f, 16f, 0xFF7C5333.toInt(), 0xFF5C3B22.toInt(), Shader.TileMode.CLAMP)
    private val bicoShader = LinearGradient(38f, 36f, 42f, 41f, 0xFFFFC35A.toInt(), 0xFFD9821E.toInt(), Shader.TileMode.CLAMP)
    private val pesShader = LinearGradient(0f, 61f, 0f, 64.5f, 0xFFFFB648.toInt(), 0xFFD07A1C.toInt(), Shader.TileMode.CLAMP)
    private val discos = floatArrayOf(34.3f, 45.7f).map {
        RadialGradient(it, 33f, 8.4f, intArrayOf(0xFFF6E8CC.toInt(), 0xFFE5CFA6.toInt(), 0xFFC9A774.toInt()), floatArrayOf(0f, 0.8f, 1f), Shader.TileMode.CLAMP)
    }
    private val olhoBorda = escurecer(destaque, 0.55f)
    private val irises = floatArrayOf(34.3f, 45.7f).map {
        RadialGradient(it, 34.2f, 5.3f, intArrayOf(clarear(destaque, 0.35f), destaque, olhoBorda), floatArrayOf(0f, 0.7f, 1f), Shader.TileMode.CLAMP)
    }

    private val corpo = Path().apply {
        moveTo(40f, 21f); cubicTo(54f, 21f, 58f, 33f, 57f, 46f); cubicTo(56f, 57f, 49f, 62.5f, 40f, 62.5f)
        cubicTo(31f, 62.5f, 24f, 57f, 23f, 46f); cubicTo(22f, 33f, 26f, 21f, 40f, 21f); close()
    }
    private val galho = Path().apply {
        moveTo(20f, 63f); cubicTo(30f, 61.5f, 50f, 61.5f, 61f, 63.5f); lineTo(60.5f, 66.5f)
        cubicTo(48f, 65f, 32f, 65f, 20.5f, 66.5f); close()
    }
    private val sobrancelha = Path().apply {
        moveTo(31f, 25.8f); cubicTo(36f, 25.3f, 38.5f, 28f, 40f, 30.5f); cubicTo(41.5f, 28f, 44f, 25.3f, 49f, 25.8f)
        cubicTo(45f, 27.4f, 42f, 29f, 40f, 33f); cubicTo(38f, 29f, 35f, 27.4f, 31f, 25.8f); close()
    }
    private val bico = Path().apply {
        moveTo(38f, 36.7f); cubicTo(39.2f, 36f, 40.8f, 36f, 42f, 36.7f); cubicTo(41.6f, 38.6f, 40.8f, 40.4f, 40f, 41.6f)
        cubicTo(39.2f, 40.4f, 38.4f, 38.6f, 38f, 36.7f); close()
    }
    private fun tufo(l: Float) = Path().apply {
        moveTo(40 + l * 8, 24f); cubicTo(40 + l * 12, 21f, 40 + l * 14, 19f, 40 + l * 15.5f, 15.5f)
        cubicTo(40 + l * 16.5f, 20f, 40 + l * 16.5f, 25f, 40 + l * 15, 30f); close()
    }
    private val tufos = listOf(tufo(-1f), tufo(1f))
    private fun asa(l: Float): Path {
        val x0 = 40 + l * 15.8f
        return Path().apply {
            moveTo(x0 - l * 0.5f, 36.5f); cubicTo(x0 + l * 5.5f, 42f, x0 + l * 4.8f, 53f, x0 - l * 0.5f, 61f)
            cubicTo(x0 - l * 5, 55f, x0 - l * 5, 44f, x0 - l * 0.5f, 36.5f); close()
        }
    }
    private val asas = listOf(asa(-1f), asa(1f))

    init {
        contentDescription = "Contagem para o próximo vídeo"
    }

    // ---- relógio da animação: só roda enquanto a coruja aparece na tela
    private fun animacoesLigadas(): Boolean =
        if (Build.VERSION.SDK_INT >= 26) ValueAnimator.areAnimatorsEnabled()
        else runCatching { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f }.getOrDefault(true)

    private fun ligarRelogio() {
        if (relogio != null || !animacoesLigadas()) return
        relogio = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1000; repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { invalidate() }
            start()
        }
    }

    private fun desligarRelogio() { relogio?.cancel(); relogio = null }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible) { inicio = System.nanoTime(); ligarRelogio() } else desligarRelogio()
    }

    override fun onDetachedFromWindow() { desligarRelogio(); super.onDetachedFromWindow() }

    // ---- desenho
    override fun onDraw(canvas: Canvas) {
        val lado = min(width, height).toFloat()
        if (lado <= 0f) return
        val vivo = animando
        val t = if (vivo) (System.nanoTime() - inicio) / 1e9f else 0f
        val festa = modo == Modo.FESTA
        val p = if (festa) 1f else progresso

        canvas.save()
        canvas.translate((width - lado) / 2f, (height - lado) / 2f)
        canvas.scale(lado / 80f, lado / 80f)

        // brilho colorido atrás de tudo
        tinta.shader = halo; canvas.drawCircle(40f, 40f, 36f, tinta); tinta.shader = null
        desenharAnel(canvas, p)
        if (vivo) desenharEstrelas(canvas, t)

        // corpo da coruja (com pulinho e balanço)
        val pulo = if (festa) (if (vivo) abs(sin(t * PI / 0.9)).toFloat() * 0.35f else 0f) else if (vivo) CorujaMov.pulo(p) else 0f
        val abre = if (festa) 0f else if (vivo) CorujaMov.asas(p) else 0f
        val inclina = if (vivo) CorujaMov.inclinacao(t) * (if (festa) 1.2f else 1f) else 0f
        val rosto = if (vivo) CorujaMov.rosto(t) else 0f
        val olhos = if (vivo && !festa) CorujaMov.olhos(t) else 1f

        desenharGalho(canvas, pulo)
        canvas.save()
        canvas.translate(0f, -pulo * 3.2f)
        canvas.rotate(inclina, 40f, 62f)
        desenharCoruja(canvas, abre, rosto, olhos, festa)
        canvas.restore()

        val conf = if (festa) (if (vivo) (t % 1.6f) / 1.6f else 0f) else if (vivo) CorujaMov.confete(p) else 0f
        if (conf > 0f) desenharConfete(canvas, conf, festa)
        canvas.restore()
    }

    private fun desenharAnel(c: Canvas, p: Float) {
        oval.set(10f, 10f, 70f, 70f)
        traco.shader = null; traco.strokeWidth = 3.4f; traco.color = 0x2EFFFFFF
        c.drawArc(oval, 0f, 360f, false, traco)
        if (p <= 0f) return
        traco.shader = sombraAnel
        c.drawArc(oval, -90f, 360f * p, false, traco)
        traco.shader = null
        // pontinha brilhante que corre em volta
        val a = Math.toRadians((-90f + 360f * p).toDouble())
        val x = 40f + 30f * cos(a).toFloat(); val y = 40f + 30f * sin(a).toFloat()
        tinta.color = 0x55FFFFFF; c.drawCircle(x, y, 3.6f, tinta)
        tinta.color = Color.WHITE; c.drawCircle(x, y, 2.2f, tinta)
    }

    private fun desenharEstrelas(c: Canvas, t: Float) {
        val pos = floatArrayOf(-58f, 18f, 92f, 152f, 215f)
        for ((i, ang) in pos.withIndex()) {
            val b = CorujaMov.estrela(t, i)
            if (b < 0.08f) continue
            val a = Math.toRadians(ang.toDouble())
            val r = 35.8f
            estrela(c, 40f + r * cos(a).toFloat(), 40f + r * sin(a).toFloat(), 1.1f + 1.3f * b,
                androidx.core.graphics.ColorUtils.setAlphaComponent(coresFesta[(i + 1) % coresFesta.size], (90 + 165 * b).toInt()))
        }
    }

    private fun estrela(c: Canvas, x: Float, y: Float, r: Float, cor: Int) {
        caminho.reset()
        caminho.moveTo(x, y - r)
        caminho.quadTo(x, y, x + r, y); caminho.quadTo(x, y, x, y + r)
        caminho.quadTo(x, y, x - r, y); caminho.quadTo(x, y, x, y - r); caminho.close()
        tinta.color = cor; c.drawPath(caminho, tinta)
    }

    private fun desenharConfete(c: Canvas, f: Float, festa: Boolean) {
        val alfa = ((1f - f) * 255).toInt().coerceIn(0, 255)
        if (alfa == 0) return
        for (i in 0 until 16) {
            val ang = Math.toRadians((i * 22.5 + 8 * (i % 3)).toDouble())
            val r = 24f + f * (if (festa) 14f else 15f) + (i % 4) * 1.2f
            val x = 40f + r * cos(ang).toFloat(); val y = 40f + r * sin(ang).toFloat() + f * f * 3f
            tinta.color = androidx.core.graphics.ColorUtils.setAlphaComponent(coresFesta[i % coresFesta.size], alfa)
            if (i % 2 == 0) c.drawCircle(x, y, 1.1f, tinta)
            else { c.save(); c.rotate(i * 37f + f * 220f, x, y); c.drawRect(x - 1.3f, y - 0.6f, x + 1.3f, y + 0.6f, tinta); c.restore() }
        }
    }

    private fun desenharGalho(c: Canvas, pulo: Float) {
        tinta.shader = galhoShader; c.drawPath(galho, tinta); tinta.shader = null
        traco.strokeWidth = 0.5f; traco.color = 0x993A2414.toInt()
        for (x in floatArrayOf(27f, 46f, 53f)) c.drawLine(x, 63.6f, x + 3f, 64.6f, traco)
        tinta.color = 0xFF5F8F3A.toInt()
        elipse(c, 58f, 61.5f, 2.6f, 1.2f); elipse(c, 22.5f, 62f, 2.2f, 1f)
        // sombra da coruja no galho (diminui no pulinho)
        tinta.color = Color.argb((90 * (1f - pulo * 0.6f)).toInt(), 0, 0, 0)
        elipse(c, 40f, 63.6f, 11f * (1f - pulo * 0.3f), 1.5f)
    }

    private fun desenharCoruja(c: Canvas, abertura: Float, rosto: Float, olhos: Float, feliz: Boolean) {
        // cauda e tufos atrás do corpo
        tinta.color = 0xFF5A3820.toInt()
        caminho.reset(); caminho.moveTo(36f, 60f); caminho.lineTo(40f, 66.5f); caminho.lineTo(44f, 60f); caminho.close()
        c.drawPath(caminho, tinta)
        tinta.shader = tufoShader; tufos.forEach { c.drawPath(it, tinta) }
        tinta.shader = corpoShader; c.drawPath(corpo, tinta); tinta.shader = null

        // pintinhas da cabeça
        tinta.color = 0xB35C3B22.toInt()
        for ((x, y) in listOf(33f to 23.6f, 37f to 22.6f, 41f to 22.4f, 45f to 23f, 48f to 24.2f, 35.5f to 25.4f, 43f to 24.8f))
            elipse(c, x, y, 0.7f, 0.45f)

        // barriga com penas em escama
        c.save()
        caminho.reset(); caminho.addOval(RectF(29.5f, 39f, 50.5f, 62f), Path.Direction.CW); c.clipPath(caminho)
        tinta.shader = barrigaShader; c.drawRect(29f, 38f, 51f, 63f, tinta); tinta.shader = null
        traco.strokeWidth = 0.75f
        for ((linha, y) in floatArrayOf(43.5f, 47f, 50.5f, 54f, 57.5f, 61f).withIndex()) {
            val off = if (linha % 2 == 0) 0f else 2.1f
            for (k in -3..3) {
                val x = 40f + k * 4.2f + off
                traco.color = 0xD9A9845A.toInt()
                oval.set(x - 1.8f, y - 1.8f, x + 1.8f, y + 1.8f); c.drawArc(oval, 18f, 144f, false, traco)
                tinta.color = 0xE68A6440.toInt(); elipse(c, x, y + 1.3f, 0.38f, 0.5f)
            }
        }
        c.restore()

        // asas (abrem no fim da contagem, girando no ombro)
        for ((i, l) in floatArrayOf(-1f, 1f).withIndex()) {
            val x0 = 40 + l * 15.8f
            c.save()
            c.rotate(l * 38f * abertura, x0 - l * 0.5f, 37.5f)
            tinta.shader = asaShader; c.drawPath(asas[i], tinta); tinta.shader = null
            traco.color = 0xE63F2816.toInt(); traco.strokeWidth = 0.6f
            for ((y, w) in listOf(52f to 3.2f, 55.3f to 2.8f, 58.3f to 2.2f)) {
                caminho.reset(); caminho.moveTo(x0 - l * 3.4f, y - 2.5f)
                caminho.cubicTo(x0 - l * 1f, y - 0.5f, x0 + l * 1.2f, y + 0.6f, x0 + l * w * 0.6f, y + 2.2f)
                c.drawPath(caminho, traco)
            }
            tinta.color = 0xBFD8B98C.toInt()
            for ((dx, dy) in listOf(0.5f to 42f, -1.2f to 45.5f, 1.3f to 46.8f, -0.2f to 49.8f)) elipse(c, x0 + l * dx, dy, 0.75f, 0.5f)
            c.restore()
        }

        // rosto (vira um pouquinho para os lados)
        c.save(); c.translate(rosto, 0f)
        for ((i, x) in floatArrayOf(34.3f, 45.7f).withIndex()) { tinta.shader = discos[i]; elipse(c, x, 33.2f, 8.2f, 7.8f) }
        tinta.shader = null
        tinta.color = 0xFF6B4529.toInt(); c.drawPath(sobrancelha, tinta)
        for ((i, x) in floatArrayOf(34.3f, 45.7f).withIndex()) {
            if (feliz) olhoFeliz(c, x) else olho(c, x, i, olhos)
        }
        tinta.shader = bicoShader; c.drawPath(bico, tinta); tinta.shader = null
        tinta.color = 0x73FFFFFF; elipse(c, 39.4f, 37.4f, 0.6f, 0.35f)
        if (feliz) { // bochechas coradas
            tinta.color = 0x66FF7A9A; elipse(c, 29.2f, 38.2f, 2f, 1.1f); elipse(c, 50.8f, 38.2f, 2f, 1.1f)
        }
        c.restore()

        // garras no galho
        for (x in floatArrayOf(35.8f, 44.2f)) for (dx in floatArrayOf(-1.7f, 0f, 1.7f)) {
            tinta.shader = pesShader; elipse(c, x + dx, 62.6f, 0.95f, 1.5f); tinta.shader = null
            tinta.color = 0xFF2A1A0C.toInt(); c.drawCircle(x + dx, 64.1f, 0.45f, tinta)
        }
    }

    private fun olho(c: Canvas, x: Float, i: Int, aberto: Float) {
        tinta.color = 0xFF3D2614.toInt(); c.drawCircle(x, 33.3f, 5.9f, tinta)
        if (aberto < 0.15f) { // piscando: pálpebra fechada
            traco.color = 0xFF3D2614.toInt(); traco.strokeWidth = 1.1f
            oval.set(x - 3.6f, 31.5f, x + 3.6f, 35.5f); c.drawArc(oval, 10f, 160f, false, traco)
            return
        }
        c.save()
        c.scale(1f, aberto, x, 33.3f)
        tinta.shader = irises[i]; c.drawCircle(x, 33.3f, 5.2f, tinta); tinta.shader = null
        tinta.color = 0xFF120B04.toInt(); c.drawCircle(x, 33.5f, 2.8f, tinta)
        tinta.color = 0xF2FFFFFF.toInt(); c.drawCircle(x + 1.3f, 32f, 1.15f, tinta)
        tinta.color = 0x8CFFFFFF.toInt(); c.drawCircle(x - 1.5f, 35.1f, 0.55f, tinta)
        c.restore()
    }

    /** Olhinhos "^ ^" de felicidade (fim do capítulo). */
    private fun olhoFeliz(c: Canvas, x: Float) {
        tinta.color = 0xFF3D2614.toInt(); c.drawCircle(x, 33.3f, 5.9f, tinta)
        tinta.color = clarear(destaque, 0.2f); c.drawCircle(x, 33.3f, 5.2f, tinta)
        traco.color = 0xFF2A1A0C.toInt(); traco.strokeWidth = 1.3f
        oval.set(x - 2.8f, 32.2f, x + 2.8f, 37.4f); c.drawArc(oval, 200f, 140f, false, traco)
    }

    private fun elipse(c: Canvas, x: Float, y: Float, rx: Float, ry: Float) {
        oval.set(x - rx, y - ry, x + rx, y + ry); c.drawOval(oval, tinta)
    }

    private companion object {
        fun clarear(cor: Int, f: Float) = Color.rgb(
            (Color.red(cor) + (255 - Color.red(cor)) * f).toInt(),
            (Color.green(cor) + (255 - Color.green(cor)) * f).toInt(),
            (Color.blue(cor) + (255 - Color.blue(cor)) * f).toInt())
        fun escurecer(cor: Int, f: Float) = Color.rgb(
            (Color.red(cor) * f).toInt(), (Color.green(cor) * f).toInt(), (Color.blue(cor) * f).toInt())
    }
}
