package com.meuapp.player

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.View
import android.view.ViewGroup
import android.view.ViewParent
import android.view.ViewTreeObserver
import com.meuapp.player.ContasVidro.Receita
import com.meuapp.player.ContasVidro.Tipo
import java.lang.ref.WeakReference
import java.nio.IntBuffer
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Tema Vidro Profundo: o vidro com profundidade do app Carteira, nas telas do Meu Player.
 *
 * As luzes ficam paradas na tela, atrás de tudo: quando a lista rola, cada cartão passa por elas e o brilho
 * muda (ver [Palco]). As contas das peças estão em [ContasVidro]; aqui elas viram imagens guardadas, que a tela
 * só copia, e por isso o desenho é o mesmo em qualquer Android.
 *
 * A grossura e a sombra das peças são desenhadas FORA dos limites da vista. [Palco.entrar] solta o corte dos
 * pais dela (até quem rola a lista, que continua cortando por fora).
 *
 * São dois temas, o escuro e o [claro]; cada peça guarda, ao nascer, de qual deles ela é. Só eles passam por aqui: nos
 * outros, [ligado] é falso e as telas usam as peças de sempre.
 */
internal object VidroProfundo {

    /** O tema em uso é este (escuro ou claro)? As telas perguntam antes de trocar uma peça comum por uma de vidro. */
    val ligado: Boolean get() = App.brilho.profundo
    /** O tema em uso é o claro: vidro branco de beirada verde, com o botão principal preto. */
    val claro: Boolean get() = App.brilho.let { it.profundo && !it.escuro }

    const val LIMAO = 0xFFC2F23C.toInt()
    const val BRANCO = 0xFFF4F4F5.toInt()
    const val PRETO = 0xFF1B1C20.toInt()
    /** O que vai escrito sobre o branco e sobre o limão. */
    const val TINTA = 0xFF131416.toInt()
    /** O botão principal, o filtro escolhido e a alça do menu: branco no escuro, preto no claro. */
    val PRINCIPAL: Int get() = if (claro) PRETO else BRANCO
    /** O que vai escrito sobre uma peça de cor [cor]. */
    fun sobre(cor: Int) = if (cor == PRETO) Color.WHITE else TINTA

    /** Tinta do vidro dos botões redondos e das pílulas. */
    internal fun vidroBotao(claro: Boolean) = if (claro) 0xE6FFFFFF.toInt() else 0x8C2E3036.toInt()

    /**
     * No claro, as cores do texto são escuras para se ler bem no branco. Nas peças que acendem (o gel dos anéis e das
     * barras) elas voltam a brilhar. No escuro, a cor é a mesma.
     */
    fun gel(cor: Int): Int = if (!claro) cor else when (cor or 0xFF000000.toInt()) {
        LIMAO, 0xFF4D7C0F.toInt() -> 0xFF86C21F.toInt()
        0xFF15803D.toInt() -> 0xFF2FB362.toInt()
        0xFFB45309.toInt() -> 0xFFEE9A26.toInt()
        0xFFDC2626.toInt() -> 0xFFF0524F.toInt()
        else -> cor
    }

    /** Soma a cor da fonte à do fundo (luz). */
    internal val SOMA = PorterDuffXfermode(PorterDuff.Mode.ADD)

    // ------------------------------------------------------------------ fábrica de peças

    private fun dens(ctx: Context) = ctx.resources.displayMetrics.density

    /** Cartão. [raio] em pontos (como nos outros temas; a placa arredonda um pouco mais). */
    fun placa(ctx: Context, raio: Float, esp: Float = grossura(claro)): PlacaVidro = PlacaVidro(dens(ctx), raio, esp)

    /** Grossura dos cartões, em dp. */
    internal fun grossura(claro: Boolean) = if (claro) 5f else 4.5f

    /** Rebaixo: quadro de número, campo, casa de ícone. */
    fun poco(ctx: Context, raio: Float, forca: Int = 255): PecaVidro =
        PecaVidro(dens(ctx), Tipo.POCO, raio / dens(ctx), 0, 0f, 7f, 1f).apply { alpha = forca }

    /** O que vai por cima de uma imagem encaixada no cartão: a sombra da beirada e, no claro, o reflexo do vidro. */
    fun encaixe(ctx: Context, raio: Float): Drawable = if (claro) ImagemSobVidro(dens(ctx), raio)
        else PecaVidro(dens(ctx), Tipo.POCO, raio / dens(ctx), 0, 0f, 7f, 1f).apply { alpha = 150 }

    /** Peça cheia: o botão principal ([PRINCIPAL]) e o que está ligado ([LIMAO]). */
    fun gema(ctx: Context, cor: Int, raio: Float, esp: Float = 3f): PecaVidro =
        PecaVidro(dens(ctx), Tipo.GEMA, raio / dens(ctx), cor or 0xFF000000.toInt(), esp, 7f, if (cor == BRANCO || cor == PRETO) 0.8f else 1f)

    /** Lâmina pequena de vidro: botões redondos e pílulas secundárias. */
    fun botao(ctx: Context, raio: Float, esp: Float = 2.5f): PecaVidro =
        PecaVidro(dens(ctx), Tipo.BOTAO, raio / dens(ctx), vidroBotao(claro), esp, 5f, 0.7f)

    /**
     * A aba aberta, no menu de baixo e no lateral: bolha de vidro, como no menu do app Carteira. No claro ela é branca;
     * no escuro, um vidro fumê. Nunca uma peça preta ou branca inteira: quem diz a aba é o ícone na cor do tema.
     */
    fun bolha(ctx: Context, raio: Float): PecaVidro = PecaVidro(dens(ctx), Tipo.BOTAO, raio / dens(ctx),
        if (claro) 0xE6FFFFFF.toInt() else 0xCC4A4E56.toInt(), 2.5f, 5f, 0.9f, luzFixa = true)

    /** Onda de toque de um cartão de cantos [raio] (em pontos, como foi pedido para o cartão). [sobreClaro]: a peça é clara, a onda escurece. */
    fun onda(ctx: Context, raio: Float, sobreClaro: Boolean = claro): Drawable = android.graphics.drawable.RippleDrawable(
        android.content.res.ColorStateList.valueOf(if (claro) (if (sobreClaro) 0x17000000 else 0x33FFFFFF) else if (sobreClaro) 0x1F000000 else 0x1CFFFFFF), null,
        Ui.fundo(Color.WHITE, raio + PlacaVidro.MAIS_RAIO * dens(ctx)))

    // ------------------------------------------------------------------ o toque

    /** A peça que afunda na vista [v] (o fundo dela). */
    private fun pecaDe(v: View) = v.background as? Afunda

    /** Afunda a peça de [v] em [f] (0 = solta, 1 = até quase encostar): a face desce com o que está em cima dela. */
    private fun afundar(v: View, f: Float) {
        val p = pecaDe(v)
        val d = (p?.curso ?: 0f) * f
        p?.desce = d
        v.translationY = d
        v.setTag(R.id.afundado_vidro, f)      // fica na vista: o fundo pode ser trocado no meio do toque
    }

    /** Animação que leva a peça de onde ela está até [ate]. */
    private fun tecla(v: View, ate: Float) = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
        duration = if (ate > 0f) 90 else 320
        interpolator = if (ate > 0f) android.view.animation.DecelerateInterpolator() else android.view.animation.OvershootInterpolator(2.4f)
        val alvo = WeakReference(v)
        var de = 0f
        addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationStart(a: android.animation.Animator) {
                de = alvo.get()?.getTag(R.id.afundado_vidro) as? Float ?: 0f
            }
        })
        addUpdateListener { a -> if (de != ate) alvo.get()?.let { afundar(it, de + (ate - de) * a.animatedValue as Float) } }
    }

    /** Peça que recebe toque: afunda e mostra a onda no próprio formato. Nos outros temas não muda nada. */
    fun tocavel(v: View) {
        if (!ligado) return
        toque(v)
        when (val b = v.background) {
            is PlacaVidro -> v.foreground = onda(v.context, b.cornerRadius - PlacaVidro.MAIS_RAIO * dens(v.context), sobreClaro = b.claro)
            is PecaVidro -> v.foreground = onda(v.context, b.raioPx - PlacaVidro.MAIS_RAIO * dens(v.context), sobreClaro = b.clara)
        }
    }

    /** Faz a peça afundar no toque e voltar com um leve salto. */
    fun toque(v: View) {
        v.stateListAnimator = android.animation.StateListAnimator().apply {
            addState(intArrayOf(android.R.attr.state_pressed, android.R.attr.state_enabled), tecla(v, 1f))
            addState(intArrayOf(), tecla(v, 0f))
        }
    }

    // ------------------------------------------------------------------ imagens prontas

    /** Uma camada de uma peça: a imagem e as medidas das fatias. */
    internal class Camada(val bmp: Bitmap, val f: ContasVidro.Fatias)

    private data class Chave(val rc: Receita, val cima: Boolean, val w: Int, val h: Int, val dens: Float)

    private val prontas = object : LruCache<Chave, Camada>(40 * 1024 * 1024) {
        override fun sizeOf(k: Chave, v: Camada) = v.bmp.byteCount
    }

    private val forja = Executors.newFixedThreadPool(2) { r -> Thread(r, "vidro").apply { isDaemon = true } }
    /** Placas sendo calculadas por trás (as que falharam ficam aqui: não são pedidas de novo). */
    private val pedidas = HashSet<Chave>()
    private val principal = Handler(Looper.getMainLooper())
    private val chegou = Runnable { Palco.redesenharTudo() }

    /**
     * A camada de cima ou de baixo de uma peça com a face de [w]×[h] pontos, calculada só na primeira vez. As
     * peças pequenas saem na hora (um ou dois milésimos). As placas são grandes: são calculadas por trás, sem
     * segurar a tela, e até ficarem prontas (uma fração de segundo) vem null e a placa mostra só a face.
     */
    internal fun camada(rc: Receita, cima: Boolean, w: Int, h: Int, dens: Float): Camada? {
        val k = chave(rc, cima, w, h, dens) ?: return null
        prontas.get(k)?.let { return it }
        if (rc.tipo == Tipo.PLACA && Looper.myLooper() == Looper.getMainLooper()) { pedir(k); return null }
        return assar(k)?.also { prontas.put(k, it) }
    }

    /** Qual imagem serve para esta peça (null = nenhuma: não tem esta camada). */
    private fun chave(rc: Receita, cima: Boolean, w: Int, h: Int, dens: Float): Chave? {
        if (w <= 0 || h <= 0 || (!cima && rc.tipo == Tipo.POCO)) return null
        val canto = if (cima) ContasVidro.cantoFace(rc, dens) else ContasVidro.cantoBaixo(rc, dens)
        val placa = rc.tipo == Tipo.PLACA
        val bw = ContasVidro.tamanhoBase(w, canto, ContasVidro.meioLargura(rc), if (rc.temSaida) 96 else 0)
        val bh = when {
            placa -> ContasVidro.tamanhoBase(h, canto, 2, 0)
            rc.tipo == Tipo.POCO && h > ContasVidro.ALTO_POCO * dens -> ContasVidro.tamanhoBase(h, canto, ContasVidro.MEIO_POCO, 96)
            else -> h
        }
        return Chave(rc, cima, bw, bh, dens)
    }

    private fun pedir(k: Chave) {
        synchronized(pedidas) { if (!pedidas.add(k)) return }
        forja.execute {
            val c = prontas.get(k) ?: assar(k) ?: return@execute
            prontas.put(k, c)
            synchronized(pedidas) { pedidas.remove(k) }
            // as peças pequenas não esperam por isto: a tela faz a sua se precisar antes
            if (k.rc.tipo == Tipo.PLACA) { principal.removeCallbacks(chegou); principal.post(chegou) }
        }
    }

    // ---- adiantar: a tela mede tudo de uma vez, mas só desenha o que aparece. O que ficou mais para baixo é
    // calculado por trás logo depois do primeiro quadro, e a primeira rolagem já encontra tudo pronto.
    private class Adiantado(val rc: Receita, val w: Int, val h: Int, val dens: Float)
    /** Último tamanho de cada desenho (os que mudam de tamanho a cada quadro só contam quando param). */
    private val adiantar = LinkedHashMap<Any, Adiantado>()
    private val adiantarJa = Runnable {
        val lista = adiantar.values.toList(); adiantar.clear()
        for (a in lista) for (cima in booleanArrayOf(false, true)) chave(a.rc, cima, a.w, a.h, a.dens)?.let { if (prontas.get(it) == null) pedir(it) }
    }

    /** O desenho [d] ganhou o tamanho [w]×[h] e logo vai precisar das imagens dele. */
    internal fun vaiPrecisar(d: Any, rc: Receita, w: Int, h: Int, dens: Float) {
        if (w <= 0 || h <= 0 || Looper.myLooper() != Looper.getMainLooper()) return
        adiantar[d] = Adiantado(rc, w, h, dens)
        principal.removeCallbacks(adiantarJa); principal.postDelayed(adiantarJa, 120)
    }

    /** O mesmo para um círculo de progresso. */
    internal fun vaiPrecisarAnel(lado: Int, traco: Float, gel: Float, dens: Float, cor: Int, claro: Boolean) {
        if (lado > 0) principal.postDelayed({ forja.execute { runCatching { anel(lado, traco, dens, claro); anelGel(lado, traco, gel, dens, cor, claro) } } }, 120)
    }

    private fun assar(k: Chave): Camada? = try {
        val forno = ContasVidro.Forno(k.rc, k.w, k.h, k.dens)
        (if (k.cima) forno.face() else forno.porBaixo())?.let { f -> Camada(imagem(f.w, f.h, f.px), f.semPontos()) }
    } catch (e: OutOfMemoryError) { prontas.evictAll(); null }

    /** Pontos já multiplicados pelo alfa, na ordem de bytes do Bitmap. */
    internal fun imagem(w: Int, h: Int, px: IntArray): Bitmap =
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            density = Bitmap.DENSITY_NONE
            copyPixelsFromBuffer(IntBuffer.wrap(px))
            prepareToDraw()
        }

    /** O Android está sem memória e o app está por trás: solta as imagens (são refeitas quando preciso). */
    fun soltarMemoria() { prontas.evictAll(); anelPronto.evictAll() }

    private val anelPronto = LruCache<String, Bitmap>(12)

    /** O trilho de um círculo de progresso de [lado] pontos, com a faixa de [traco] dp. */
    internal fun anel(lado: Int, traco: Float, dens: Float, claro: Boolean) = anelGel(lado, traco, 0f, dens, 0, claro)

    /** O gel inteiro na cor [cor], de [gel] dp, no meio do trilho de [traco] dp (gel 0 = o próprio trilho). */
    internal fun anelGel(lado: Int, traco: Float, gel: Float, dens: Float, cor: Int, claro: Boolean): Bitmap? {
        if (lado <= 0) return null
        val k = "$lado|$traco|$gel|$cor|$claro"
        return anelPronto.get(k) ?: imagem(lado, lado,
            ContasVidro.Forno(Receita(Tipo.GEMA, 0f, 0f, 7f, cor, 1f, claro), lado, lado, dens).anel(traco, gel)).also { anelPronto.put(k, it) }
    }

    /**
     * Deixa prontas, por trás, as peças que quase toda tela usa: a primeira tela já abre com elas.
     * Chamado quando o app abre com este tema e quando ele é escolhido em Ajustes.
     */
    fun aquecer(ctx: Context) {
        val d = dens(ctx); val dm = ctx.resources.displayMetrics
        val larg = min(dm.widthPixels, dm.heightPixels)
        val cl = claro; val corGel = gel(LIMAO)
        fun dp(v: Float) = Ui.dp(ctx, v)
        cenaDaTela(dm.widthPixels, dm.heightPixels, cl)
        // cartões da tela inteira (o raio já somado do que a placa arredonda a mais) e as peças redondas
        for (r in floatArrayOf(30f, 24f, 22f, 20f)) forja.execute {
            val rc = PlacaVidro.receita(r, grossura(cl), 0, cl)
            camada(rc, false, larg - dp(32f), dp(300f), d); camada(rc, true, larg - dp(32f), dp(300f), d)
        }
        forja.execute {
            val rb = Receita(Tipo.BOTAO, 23f, 2.5f, 5f, vidroBotao(cl), 0.7f, cl)
            camada(rb, false, dp(46f), dp(46f), d); camada(rb, true, dp(46f), dp(46f), d)
            anel(dp(46f), 6f, d, cl); anelGel(dp(46f), 6f, 4f, d, corGel, cl)
        }
    }

    // ------------------------------------------------------------------ copiar as fatias

    private val de = Rect()
    private val para = Rect()
    /** Tinta comum das imagens e a que soma luz. */
    internal val copia = Paint(Paint.FILTER_BITMAP_FLAG)
    internal val copiaSoma = Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = SOMA }

    /** Copia uma camada para a face que vai de ([l], [t]) a ([r], [b]). [miolo] = desenha também o meio esticado nas duas direções. */
    internal fun copiar(c: Canvas, k: Camada, l: Int, t: Int, r: Int, b: Int, tinta: Paint, miolo: Boolean) {
        val f = k.f
        val sx1 = f.foraE + f.cantoX; val sx2 = sx1 + f.meioX
        val sy1 = f.foraC + f.cantoY; val sy2 = sy1 + f.meioY
        val x0 = l - f.foraE; val x3 = r + f.foraD
        val y0 = t - f.foraC; val y3 = b + f.foraB
        for (j in 0..2) {
            if (f.meioY == 0 && j > 0) break
            de.top = when (j) { 0 -> 0; 1 -> sy1; else -> sy2 }
            de.bottom = if (f.meioY == 0) f.h else when (j) { 0 -> sy1; 1 -> sy2; else -> f.h }
            para.top = when (j) { 0 -> y0; 1 -> t + f.cantoY; else -> b - f.cantoY }
            para.bottom = if (f.meioY == 0) y3 else when (j) { 0 -> t + f.cantoY; 1 -> b - f.cantoY; else -> y3 }
            for (i in 0..2) {
                if (f.meioX == 0 && i > 0) break
                if (i == 1 && j == 1 && !miolo) continue
                de.left = when (i) { 0 -> 0; 1 -> sx1; else -> sx2 }
                de.right = if (f.meioX == 0) f.w else when (i) { 0 -> sx1; 1 -> sx2; else -> f.w }
                para.left = when (i) { 0 -> x0; 1 -> l + f.cantoX; else -> r - f.cantoX }
                para.right = if (f.meioX == 0) x3 else when (i) { 0 -> l + f.cantoX; 1 -> r - f.cantoX; else -> x3 }
                if (para.width() > 0 && para.height() > 0) c.drawBitmap(k.bmp, de, para, tinta)
            }
        }
    }

    // ------------------------------------------------------------------ as luzes da cena

    /** Tamanho da janela do app (as luzes são presas a ela). */
    @Volatile private var telaW = 0
    @Volatile private var telaH = 0
    private class Cena { @Volatile var w = 0; @Volatile var h = 0; @Volatile var bmp: Bitmap? = null }
    private val cenaEscura = Cena()
    private val cenaClara = Cena()

    internal val larguraTela get() = max(telaW, 1)
    internal val alturaTela get() = max(telaH, 1)

    /** Muda a cada troca de imagem da cena: quem guarda um pincel dela confere por aqui. */
    @Volatile internal var versaoCena = 0
        private set

    /** Quanto as luzes saíram do lugar com a inclinação do celular (em pontos), se a opção estiver ligada. */
    internal var luzX = 0f
    internal var luzY = 0f

    /** A imagem das luzes para uma tela de [w]×[h] (refeita se a proporção mudar, ex.: girou). */
    internal fun cenaDaTela(w: Int, h: Int, claro: Boolean): Bitmap {
        val c = if (claro) cenaClara else cenaEscura
        val cw = 90; val ch = (cw * h.toFloat() / max(w, 1)).roundToInt().coerceIn(40, 260)
        c.bmp?.let { if (c.w == cw && c.h == ch && telaW == w && telaH == h) return it }
        synchronized(this) {
            val b = c.bmp?.takeIf { c.w == cw && c.h == ch } ?: imagem(cw, ch, ContasVidro.cena(cw, ch, claro)).also { c.bmp = it; c.w = cw; c.h = ch }
            telaW = w; telaH = h; versaoCena++
            return b
        }
    }

    internal fun garantirCena(v: View?, claro: Boolean): Bitmap {
        (if (claro) cenaClara else cenaEscura).bmp?.let { if (telaW > 0) return it }
        val dm = (v?.resources ?: android.content.res.Resources.getSystem()).displayMetrics
        return if (telaW > 0) cenaDaTela(telaW, telaH, claro) else cenaDaTela(dm.widthPixels, dm.heightPixels, claro)
    }

    /** Quanto o reflexo de janela dos cartões está fora do lugar, em dp (ver [passarReflexo]). */
    internal var reflexo = 0f
        private set

    /**
     * Ao abrir uma tela no claro, o reflexo atravessa os cartões e para no lugar dele, como quando se inclina um vidro.
     * (Com "remover animações" ligado no Android, ele já aparece parado.)
     */
    fun passarReflexo() {
        if (!claro) return
        android.animation.ValueAnimator.ofFloat(-230f, 0f).apply {
            duration = 1150; startDelay = 120
            interpolator = android.view.animation.DecelerateInterpolator(1.7f)
            addUpdateListener { reflexo = it.animatedValue as Float; Palco.redesenharTudo() }
            start()
        }
    }

    // ------------------------------------------------------------------ onde a peça está

    /** A vista em que [d] está desenhado (mesmo dentro de outro desenho, como a margem dos diálogos). */
    internal fun vistaDe(d: Drawable): View? {
        var c = d.callback; var n = 0
        while (c is Drawable && n++ < 5) c = c.callback
        return c as? View
    }

    private val lugarDaVez = IntArray(2)

    /** Posição da vista na tela (o resultado é reaproveitado: ler logo). */
    internal fun lugar(v: View?): IntArray {
        if (v == null) { lugarDaVez[0] = 0; lugarDaVez[1] = 0 } else v.getLocationOnScreen(lugarDaVez)
        return lugarDaVez
    }
}

/**
 * As vistas de vidro de uma janela. Quando algo rola ou muda de lugar, as que estão à vista se redesenham no mesmo
 * quadro, para a luz ficar parada na tela enquanto os cartões passam por ela. Fica guardado na própria janela.
 */
internal class Palco private constructor(private val raiz: View) : ViewTreeObserver.OnScrollChangedListener, ViewTreeObserver.OnPreDrawListener {

    private class Peca(v: View) { val vista = WeakReference(v); var x = Int.MIN_VALUE; var y = Int.MIN_VALUE }

    private val pecas = ArrayList<Peca>()
    private var escuta: ViewTreeObserver? = null
    private val xy = IntArray(2)

    override fun onScrollChanged() = passar(tudo = true)
    override fun onPreDraw(): Boolean { passar(tudo = false); return true }

    /** Redesenha as peças que estão na área visível da janela. */
    fun redesenhar() = passar(tudo = true)

    /** [tudo] falso: só as que mudaram de lugar desde a última vez (um cartão abriu e empurrou os de baixo). */
    private fun passar(tudo: Boolean) {
        val folga = raiz.resources.displayMetrics.density * 60f
        var i = 0
        while (i < pecas.size) {
            val p = pecas[i]
            val v = p.vista.get()
            if (v == null) { pecas.removeAt(i); continue }
            i++
            if (!v.isAttachedToWindow || v.visibility != View.VISIBLE) continue
            v.getLocationInWindow(xy)
            val mudou = xy[0] != p.x || xy[1] != p.y
            if (!tudo && !mudou) continue
            p.x = xy[0]; p.y = xy[1]
            if (xy[1] > raiz.height + folga || xy[1] + v.height < -folga) continue
            v.invalidate()
        }
    }

    private fun por(v: View) { if (pecas.none { it.vista.get() === v }) pecas += Peca(v) }

    /** Escuta a janela (um diálogo que fecha e abre de novo ganha outro observador). */
    private fun escutar() {
        val o = raiz.viewTreeObserver
        if (o === escuta || !o.isAlive) return
        o.addOnScrollChangedListener(this); o.addOnPreDrawListener(this)
        escuta = o
    }

    companion object {
        private val todos = ArrayList<WeakReference<Palco>>()

        /** Redesenha todas as janelas (uma placa ficou pronta ou a luz acompanhou o celular). */
        fun redesenharTudo() { todos.removeAll { it.get() == null }; todos.forEach { it.get()?.redesenhar() } }

        /** A peça desenhada em [v] entrou em cena: solta o corte dos pais ([solta]) e, se [luz], acompanha a rolagem. */
        fun entrar(v: View, luz: Boolean, solta: Boolean = true) {
            if (solta) {
                soltar(v)
                // a sombra passa dos limites: com transparência, o Android recortaria a peça num retângulo
                v.forceHasOverlappingRendering(false)
            }
            if (!luz || !v.isAttachedToWindow) return
            val r = v.rootView
            val p = r.getTag(R.id.palco_vidro) as? Palco ?: Palco(r).also {
                r.setTag(R.id.palco_vidro, it)
                todos += WeakReference(it)
            }
            p.escutar(); p.por(v)
        }

        private fun rolaNaVertical(v: View) = v is android.widget.ScrollView || v is androidx.core.widget.NestedScrollView ||
            v is androidx.recyclerview.widget.RecyclerView || v is android.widget.AbsListView

        /**
         * Os pais de [v] deixam de cortar o que passa dos limites dela, até quem rola a lista. Quem rola passa a
         * se cortar sozinho: o conteúdo não aparece por cima do cabeçalho nem dos vizinhos. [ateAJanela]: também os de
         * fora da tela do app, para o que fica solto por cima dela (o aviso de rodapé).
         */
        fun soltar(v: View, ateAJanela: Boolean = false) {
            var p: ViewParent? = v.parent
            while (p is ViewGroup) {
                if (p.id == android.R.id.content && !ateAJanela) return
                if (p.clipChildren) {
                    p.clipChildren = false
                    for (i in 0 until p.childCount) p.getChildAt(i).let { if (rolaNaVertical(it) || it is android.widget.HorizontalScrollView) segurar(it) }
                }
                if (rolaNaVertical(p)) { segurar(p); return }
                if (p is android.widget.HorizontalScrollView) segurar(p)
                if (p.clipToPadding) p.clipToPadding = false
                p = p.parent
            }
        }

        /** Quem rola se corta nos próprios limites (na fila que anda de lado, só dos lados: a sombra cai livre). */
        private fun segurar(v: View) {
            if (v.getTag(R.id.recorte_vidro) != null) return
            v.setTag(R.id.recorte_vidro, true)
            val folga = if (v is android.widget.HorizontalScrollView) Ui.dp(v.context, 28f) else 0
            fun cortar() { v.clipBounds = Rect(0, -folga, v.width, v.height + folga) }
            v.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob -> if (r - l != or - ol || b - t != ob - ot) cortar() }
            if (v.width > 0) cortar()
        }
    }
}

/** Peça que afunda no toque: a face desce [desce] pontos e a camada de baixo fica parada. */
internal interface Afunda {
    var desce: Float
    /** Até onde desce: quase encosta no fundo. */
    val curso: Float
}

/** Guarda em qual vista a peça está, para entrar em cena uma vez só. */
internal class Lugar {
    private var vista: WeakReference<View>? = null
    private var pai: WeakReference<ViewParent>? = null
    fun conferir(d: Drawable, luz: Boolean, solta: Boolean = true): View? = conferir(VidroProfundo.vistaDe(d), luz, solta)
    /** [solta] = a peça passa dos limites da vista (sombra, grossura): os pais dela não podem cortar. */
    fun conferir(v: View?, luz: Boolean, solta: Boolean = true): View? {
        v ?: return null
        val p = v.parent
        if (vista?.get() !== v || pai?.get() !== p || (luz && !entrou && v.isAttachedToWindow)) {
            Palco.entrar(v, luz, solta)
            entrou = v.isAttachedToWindow
            vista = WeakReference(v); pai = p?.let { WeakReference(it) }
        }
        return v
    }
    private var entrou = false
}

/**
 * A face de uma placa: o corpo (mais claro no alto), a luz da cena e o reflexo de janela em diagonal.
 * A luz e o reflexo são presos à tela: por isso precisa saber onde a placa está. No escuro eles somam luz; no [claro],
 * a luz é uma tinta sobre o branco e o reflexo, um véu branco.
 */
internal class FacePlaca(private val dens: Float, private val claro: Boolean) {
    private val corpo = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    private val luz = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG or Paint.FILTER_BITMAP_FLAG).apply { if (!claro) xfermode = VidroProfundo.SOMA }
    private val faixa = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply { if (!claro) xfermode = VidroProfundo.SOMA }
    private val veu = Paint(Paint.ANTI_ALIAS_FLAG)
    private val m = Matrix()
    private var versao = -1

    init {
        corpo.shader = LinearGradient(0f, 0f, 0f, 1f, if (claro) CORES_CLARAS else CORES, PARADAS, Shader.TileMode.CLAMP)
        val nx = 0.87f / dens; val ny = 0.50f / dens; val n2 = nx * nx + ny * ny
        faixa.shader = LinearGradient(nx * FAIXA_DE / n2, ny * FAIXA_DE / n2, nx * FAIXA_ATE / n2, ny * FAIXA_ATE / n2,
            FAIXA_CORES, FAIXA_PARADAS, Shader.TileMode.CLAMP)
    }

    /**
     * Pinta a face em [r]. ([tx], [ty]) = onde está, na tela, o ponto (0, 0) do desenho. [alfa] = quanto o corpo
     * cobre o que está atrás; [cor] = um véu de cor por cima (0 = nenhum).
     */
    fun pintar(c: Canvas, r: RectF, raio: Float, tx: Float, ty: Float, v: View?, alfa: Int = 255, cor: Int = 0) {
        m.setScale(1f, max(r.height(), 1f)); m.postTranslate(0f, r.top)
        corpo.shader.setLocalMatrix(m)
        corpo.alpha = alfa
        c.drawRoundRect(r, raio, raio, corpo)
        if (cor != 0) { veu.color = cor; c.drawRoundRect(r, raio, raio, veu) }
        // (no claro, um corpo que deixa ver através leva a luz e o reflexo na mesma medida)
        luzDaCena(c, r, raio, tx, ty, v, if (claro) LUZ_CLARA * alfa / 255f else LUZ)
        refletir(c, r, raio, tx, ty, if (claro) REFLEXO_CLARO * alfa / 255 else REFLEXO)
    }

    /** O reflexo de janela em [r], com a força [alfa] (0 a 255). */
    fun refletir(c: Canvas, r: RectF, raio: Float, tx: Float, ty: Float, alfa: Int) {
        faixa.alpha = alfa
        // uma faixa fina e, logo depois, uma larga que começa seca e some devagar; de um cartão para o do lado ela continua
        val w = VidroProfundo.larguraTela / dens
        val s0 = 0.87f * tx / dens - 0.50f * r.top / dens -
            (w * 0.42f + VidroProfundo.luzX / dens + (if (claro) VidroProfundo.reflexo else 0f) + ((ty + r.top) / VidroProfundo.alturaTela - 0.4f) * 130f)
        val nx = 0.87f / dens; val ny = 0.50f / dens; val n2 = nx * nx + ny * ny
        m.setTranslate(-nx * s0 / n2, -ny * s0 / n2)
        faixa.shader.setLocalMatrix(m)
        c.drawRoundRect(r, raio, raio, faixa)
    }

    /** Só a luz da cena, sobre o que já está pintado em [r]. */
    fun luzDaCena(c: Canvas, r: RectF, raio: Float, tx: Float, ty: Float, v: View?, forca: Float) {
        val b = VidroProfundo.garantirCena(v, claro)
        if (versao != VidroProfundo.versaoCena) { luz.shader = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP); versao = VidroProfundo.versaoCena }
        m.setScale(VidroProfundo.larguraTela / b.width.toFloat(), VidroProfundo.alturaTela / b.height.toFloat())
        m.postTranslate(VidroProfundo.luzX - tx, VidroProfundo.luzY - ty)
        luz.shader.setLocalMatrix(m)
        luz.alpha = (ContasVidro.PESO_CENA * 255f * forca).roundToInt()
        c.drawRoundRect(r, raio, raio, luz)
    }

    companion object {
        private val PARADAS = floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f)
        private fun cores(alto: FloatArray, baixo: FloatArray) = IntArray(5) { i ->
            val t = ContasVidro.suave(0f, 1f, PARADAS[i])
            fun k(n: Int) = ((alto[n] + (baixo[n] - alto[n]) * t) * 255f).roundToInt()
            Color.rgb(k(0), k(1), k(2))
        }
        private val CORES = cores(ContasVidro.CORPO_ALTO, ContasVidro.CORPO_BAIXO)
        private val CORES_CLARAS = cores(ContasVidro.CLARO_ALTO, ContasVidro.CLARO_BAIXO)
        /** Força da luz da cena nas placas: aparece ao rolar, sem tirar o grafite do vidro. */
        private const val LUZ = 0.70f
        internal const val LUZ_CLARA = 1.05f
        /** Força do reflexo de janela, de 0 a 255: na placa escura (soma luz) e na clara (véu branco). */
        private const val REFLEXO = 7
        private const val REFLEXO_CLARO = 128
        // o reflexo de janela, atravessado: posição em dp e quanto brilha
        private const val FAIXA_DE = -26f
        private const val FAIXA_ATE = 130f
        private val FAIXA = floatArrayOf(-26f, 0f, -24f, 0f, -22.5f, 0.55f, -14.5f, 0.55f, -13f, 0f, 0f, 0f, 1.5f, 1f,
            26f, 0.896f, 52f, 0.648f, 78f, 0.352f, 104f, 0.104f, 130f, 0f)
        private val FAIXA_PARADAS = FloatArray(FAIXA.size / 2) { (FAIXA[it * 2] - FAIXA_DE) / (FAIXA_ATE - FAIXA_DE) }
        private val FAIXA_CORES = IntArray(FAIXA.size / 2) { Color.argb((FAIXA[it * 2 + 1] * 255f).roundToInt(), 255, 255, 255) }
    }
}

/**
 * Cartão de vidro com grossura. É um GradientDrawable porque as telas mexem nos cantos e no contorno dos
 * cartões: o canto pedido ganha [MAIS_RAIO] dp, e um contorno de cor firme (o item atual da lista) vira a borda
 * do vidro acesa nessa cor; contornos discretos não precisam existir aqui, a própria borda já separa o cartão.
 */
internal class PlacaVidro(private val dens: Float, raio: Float, private val esp: Float = 4.5f,
                 /** Folha que sobe de baixo: só os cantos de cima aparecem e não há grossura. */
                 private val folha: Boolean = false) : GradientDrawable(), Afunda {

    /** Vidro do tema claro. */
    val claro = VidroProfundo.claro
    private val face = FacePlaca(dens, claro)
    private val lugar = Lugar()
    private val r = RectF()
    private val tintaContorno = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    /** Cor do contorno firme pedido pela tela (0 = nenhum): a da borda do vidro e a do fio em volta da face. */
    private var acesa = 0
    private var fio = 0
    /** Cor misturada ao corpo (0 = nenhuma): avisos. */
    var veu = 0
        set(v) { field = v; invalidateSelf() }

    override var desce = 0f
        set(v) { if (field != v) { field = v; invalidateSelf() } }
    override val curso get() = min(esp, 5f) * 0.8f * dens

    init { cornerRadius = raio }

    override fun setCornerRadius(radius: Float) = super.setCornerRadius(radius + MAIS_RAIO * dens)

    override fun setStroke(width: Int, color: Int) {
        val pedida = if (color ushr 24 >= 0xB0) color or 0xFF000000.toInt() else 0
        // no claro a cor pedida é a dos textos, escura: o vidro aceso leva o tom vivo dela, e o fio fica no meio do caminho
        val c = if (!claro || pedida == 0) pedida else if (pedida == 0xFF4D7C0F.toInt()) 0xFFB4E632.toInt() else VidroProfundo.gel(pedida)
        fio = if (claro) androidx.core.graphics.ColorUtils.blendARGB(c, pedida, 0.35f) else c
        if (c != acesa) { acesa = c; invalidateSelf() }
    }
    override fun setStroke(width: Int, colorStateList: android.content.res.ColorStateList?) = setStroke(width, colorStateList?.defaultColor ?: 0)
    override fun setStroke(width: Int, color: Int, dashWidth: Float, dashGap: Float) = setStroke(width, color)
    override fun setStroke(width: Int, colorStateList: android.content.res.ColorStateList?, dashWidth: Float, dashGap: Float) = setStroke(width, colorStateList)

    // na folha, os cantos de baixo ficam para fora da tela
    private fun fim(b: Rect) = if (folha) b.bottom + (cornerRadius + 8f * dens).roundToInt() else b.bottom
    private fun raioDe(w: Int, alto: Int) = min(cornerRadius, min(w, alto) / 2f)
    private fun receitaDe(w: Int, alto: Int) = receita(raioDe(w, alto) / dens, if (folha) 0f else esp, acesa, claro)

    override fun onBoundsChange(b: Rect) {
        super.onBoundsChange(b)
        val alto = fim(b) - b.top
        if (b.width() > 0 && alto > 0) VidroProfundo.vaiPrecisar(this, receitaDe(b.width(), alto), b.width(), alto, dens)
    }

    override fun draw(c: Canvas) {
        val b = bounds
        val w = b.width(); val h = b.height()
        if (w <= 0 || h <= 0) return
        val v = lugar.conferir(this, luz = true)
        val baixo = fim(b)
        val alto = baixo - b.top
        val raio = raioDe(w, alto)
        val rc = receitaDe(w, alto)
        val d = desce.roundToInt()
        if (!folha) VidroProfundo.camada(rc, false, w, alto, dens)?.let { VidroProfundo.copiar(c, it, b.left, b.top - d, b.right, baixo - d, VidroProfundo.copia, false) }
        r.set(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), baixo.toFloat())
        val p = VidroProfundo.lugar(v)
        face.pintar(c, r, raio, p[0].toFloat(), p[1].toFloat(), v,
            cor = if (veu != 0) veu else if (acesa != 0) (acesa and 0x00FFFFFF) or (if (claro) 0x21000000 else 0x0D000000) else 0)
        VidroProfundo.camada(rc, true, w, alto, dens)?.let { VidroProfundo.copiar(c, it, b.left, b.top, b.right, baixo, if (claro) VidroProfundo.copia else VidroProfundo.copiaSoma, false) }
        if (acesa != 0) {
            val t = 1.5f * dens
            tintaContorno.strokeWidth = t; tintaContorno.color = (fio and 0x00FFFFFF) or (if (claro) 0xDC000000.toInt() else 0x9E000000.toInt())
            r.inset(t / 2f, t / 2f)
            c.drawRoundRect(r, raio - t / 2f, raio - t / 2f, tintaContorno)
        }
    }

    // o desenho não usa o preenchimento do GradientDrawable: nada de sombra do Android por baixo
    override fun getOutline(outline: Outline) {
        val b = bounds
        if (b.isEmpty) return
        outline.setRoundRect(b, min(cornerRadius, min(b.width(), b.height()) / 2f))
        outline.alpha = 0f
    }

    companion object {
        const val MAIS_RAIO = 4f
        internal fun receita(raio: Float, esp: Float, acesa: Int, claro: Boolean) =
            Receita(Tipo.PLACA, (raio * 2f).roundToInt() / 2f, esp, 7f, if (acesa != 0) (acesa and 0x00FFFFFF) or 0x99000000.toInt() else 0, 1f, claro)
    }
}

/**
 * Peça pequena: rebaixo, gema ou botão de vidro. [raio] e [esp] em dp; [recuo] = quanto a face fica para dentro
 * dos limites em cima e embaixo, em pontos (os botões do Material têm essa folga).
 */
internal open class PecaVidro(private var dens: Float, private val tipo: Tipo, private val raio: Float, private val cor: Int,
                     private val esp: Float, private val bisel: Float, private val forca: Float,
                     /** Vidro do tema claro. */
                     private val claro: Boolean = VidroProfundo.claro,
                     /** A luz é sempre a do meio da tela, onde quer que a peça esteja: a bolha da aba aberta (só muda para os lados). */
                     private val luzFixa: Boolean = false,
                     /** Rebaixo sobre uma imagem: só a sombra da beirada (ver [Receita.semChao]). */
                     private val semChao: Boolean = false) : Drawable(), Afunda {

    protected var recuo = 0
    /** Raio dos cantos em pontos. */
    val raioPx get() = raio * dens
    /** Peça de cor clara (branca, limão ou vidro do tema claro): a onda de toque vai escura. */
    val clara get() = if (tipo == Tipo.GEMA) cor != VidroProfundo.PRETO else claro
    /** Onde a peça está na largura da tela, quando quem desenha sabe melhor que a vista. */
    internal var naTela = Float.NaN
    private val lugar = Lugar()
    private val tinta = Paint(Paint.FILTER_BITMAP_FLAG)
    private var luz: FacePlaca? = null
    private val r = RectF()

    override var desce = 0f
        set(v) { if (field != v) { field = v; invalidateSelf() } }
    override val curso get() = min(esp, 5f) * 0.8f * dens

    protected fun definirDensidade(d: Float) { dens = d }

    private fun raioDe(w: Int, h: Int) = min(raio * dens, min(w, h) / 2f)
    private fun receitaDe(w: Int, h: Int) = Receita(tipo, (raioDe(w, h) / dens * 2f).roundToInt() / 2f, esp, bisel, cor, forca, claro, semChao)

    override fun onBoundsChange(b: Rect) {
        super.onBoundsChange(b)
        val h = b.height() - 2 * recuo
        if (b.width() > 0 && h > 0) VidroProfundo.vaiPrecisar(this, receitaDe(b.width(), h), b.width(), h, dens)
    }

    override fun draw(c: Canvas) {
        val b = bounds
        val t = b.top + recuo; val baixo = b.bottom - recuo
        val w = b.width(); val h = baixo - t
        if (w <= 0 || h <= 0) return
        val tp = tipo
        // o rebaixo não passa dos limites da vista: não precisa soltar o corte dos pais
        val v = if (tp == Tipo.POCO) null else lugar.conferir(this, luz = tp == Tipo.BOTAO)
        val rp = raioDe(w, h)
        val rc = receitaDe(w, h)
        val d = desce.roundToInt()
        VidroProfundo.camada(rc, false, w, h, dens)?.let { VidroProfundo.copiar(c, it, b.left, t - d, b.right, baixo - d, tinta, false) }
        VidroProfundo.camada(rc, true, w, h, dens)?.let { VidroProfundo.copiar(c, it, b.left, t, b.right, baixo, tinta, true) }
        if (tp == Tipo.BOTAO) {
            val p = VidroProfundo.lugar(v)
            r.set(b.left.toFloat(), t.toFloat(), b.right.toFloat(), baixo.toFloat())
            val x = if (naTela.isNaN()) p[0].toFloat() else naTela
            val y = if (luzFixa) VidroProfundo.alturaTela * 0.45f - r.top else p[1].toFloat()
            (luz ?: FacePlaca(dens, claro).also { luz = it }).luzDaCena(c, r, rp, x, y, v, forca * (if (claro) FacePlaca.LUZ_CLARA else 1f) * tinta.alpha / 255f)
        }
    }

    override fun setAlpha(alpha: Int) { if (tinta.alpha != alpha) { tinta.alpha = alpha; invalidateSelf() } }
    override fun getAlpha() = tinta.alpha
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
    override fun getOutline(outline: Outline) {
        val b = bounds
        if (b.isEmpty) return
        outline.setRoundRect(b.left, b.top + recuo, b.right, max(b.bottom - recuo, b.top + recuo), min(raio * dens, min(b.width(), b.height()) / 2f))
        outline.alpha = 0f
    }
}

/**
 * Imagem encaixada num cartão claro: ela fica EMBAIXO da lâmina. A beirada do vidro faz sombra nela e o reflexo de janela
 * do cartão continua por cima, no mesmo lugar da tela. A imagem não é escurecida.
 */
internal class ImagemSobVidro(private val dens: Float, private val raio: Float) : Drawable() {
    private val beirada = PecaVidro(dens, Tipo.POCO, raio / dens, 0, 0f, 7f, 1f, claro = false, semChao = true).apply { alpha = 190 }
    private val face = FacePlaca(dens, true)
    private val lugar = Lugar()
    private val r = RectF()

    override fun draw(c: Canvas) {
        val b = bounds
        if (b.isEmpty) return
        // a imagem é cortada nos próprios limites: não mexe no corte dos pais, só acompanha a rolagem
        val p = VidroProfundo.lugar(lugar.conferir(this, luz = true, solta = false))
        r.set(b)
        face.refletir(c, r, raio, p[0].toFloat(), p[1].toFloat(), REFLEXO)
        beirada.bounds = b; beirada.draw(c)
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT

    private companion object { const val REFLEXO = 40 }
}

/**
 * O ambiente atrás do vidro: grafite (no claro, um cinza bem clarinho) com luzes verdes suaves, fixas na tela. É o fundo
 * das janelas (e do painel de endereço do Site, que mostra o pedaço dele que cairia naquele lugar da tela).
 */
internal class CenaVidro(ctx: Context) : Drawable() {
    private val claro = VidroProfundo.claro
    private val base = Paint(Paint.DITHER_FLAG).apply {
        shader = if (claro) LinearGradient(0f, 0f, 0f, 1f, 0xFFF0F1F2.toInt(), 0xFFE5E8E9.toInt(), Shader.TileMode.CLAMP)
            else LinearGradient(0f, 0f, 0f, 1f, 0xFF141518.toInt(), 0xFF0C0D0F.toInt(), Shader.TileMode.CLAMP)
    }
    private val luz = Paint(Paint.DITHER_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        if (!claro) xfermode = VidroProfundo.SOMA
        alpha = (ContasVidro.PESO_CENA * (if (claro) 1.15f else 0.70f) * 255f).roundToInt()
    }
    private val m = Matrix()
    private var versao = -1

    init { VidroProfundo.cenaDaTela(ctx.resources.displayMetrics.widthPixels, ctx.resources.displayMetrics.heightPixels, claro) }

    override fun draw(c: Canvas) {
        val b = bounds
        if (b.isEmpty) return
        val v = VidroProfundo.vistaDe(this)
        val janela = v == null || v === v.rootView
        // o fundo da janela inteira é quem diz o tamanho da tela para todas as peças
        val cena = if (janela) VidroProfundo.cenaDaTela(b.width(), b.height(), claro) else VidroProfundo.garantirCena(v, claro)
        var x = 0f; var y = 0f
        if (!janela) { val p = VidroProfundo.lugar(v); x = p[0].toFloat(); y = p[1].toFloat() }
        val w = VidroProfundo.larguraTela.toFloat(); val h = VidroProfundo.alturaTela.toFloat()
        m.setScale(1f, h); m.postTranslate(0f, -y)
        base.shader.setLocalMatrix(m)
        c.drawRect(b, base)
        if (versao != VidroProfundo.versaoCena) { luz.shader = BitmapShader(cena, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP); versao = VidroProfundo.versaoCena }
        m.setScale(w / cena.width, h / cena.height); m.postTranslate(VidroProfundo.luzX - x, VidroProfundo.luzY - y)
        luz.shader.setLocalMatrix(m)
        c.drawRect(b, luz)
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.OPAQUE
}

/** Divisão entre as linhas de um cartão: um sulco fino no vidro (sombra em cima, luz embaixo). [margem] em pontos. */
internal class SulcoVidro(private val margem: Int) : Drawable() {
    private val claro = VidroProfundo.claro
    private val p = Paint()
    override fun draw(c: Canvas) {
        val b = bounds
        if (b.width() <= 2 * margem || b.height() <= 0) return
        val meio = b.top + max(1, b.height() / 2)
        p.color = if (claro) 0x1C0B2A1C else 0x5C000000; c.drawRect((b.left + margem).toFloat(), b.top.toFloat(), (b.right - margem).toFloat(), meio.toFloat(), p)
        p.color = if (claro) 0xD9FFFFFF.toInt() else 0x17FFFFFF; c.drawRect((b.left + margem).toFloat(), meio.toFloat(), (b.right - margem).toFloat(), max(b.bottom, meio + 1).toFloat(), p)
    }
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/**
 * A linha escolhida de uma lista (o que está tocando, o tema em uso): véu e contorno limão, por dentro do cartão. No claro
 * é uma lâmina de vidro limão encaixada nele: mais cheia embaixo, com o fio de luz branca na quina de dentro.
 */
internal class LinhaAcesa(private val dens: Float, private val margem: Float = 6f, private val raio: Float = 15f) : Drawable() {
    private val claro = VidroProfundo.claro
    private val veu = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x1AC2F23C }
    private val fio = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0xBFC2F23C.toInt(); strokeWidth = 1.3f * dens }
    private val luz = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.2f * dens }
    private val r = RectF()

    override fun onBoundsChange(b: Rect) {
        super.onBoundsChange(b)
        if (!claro || b.isEmpty) return
        val t = b.top.toFloat(); val e = b.bottom.toFloat()
        veu.color = Color.WHITE; fio.color = Color.WHITE; luz.color = Color.WHITE
        veu.shader = LinearGradient(0f, t, 0f, e, 0x47C9F04F, 0x70BCEB3A, Shader.TileMode.CLAMP)
        fio.shader = LinearGradient(0f, t, 0f, e, 0xD9A3D33A.toInt(), 0xF07DB51B.toInt(), Shader.TileMode.CLAMP)
        luz.shader = LinearGradient(0f, t, 0f, e, intArrayOf(0xD9FFFFFF.toInt(), 0x26FFFFFF, 0x99FFFFFF.toInt()), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
    }

    override fun draw(c: Canvas) {
        val m = margem * dens
        r.set(bounds); r.inset(m, min(m, 3f * dens))
        if (r.width() <= 0f || r.height() <= 0f) return
        val rr = min(raio * dens, r.height() / 2f)
        c.drawRoundRect(r, rr, rr, veu)
        val t = fio.strokeWidth / 2f
        r.inset(t, t); c.drawRoundRect(r, rr - t, rr - t, fio)
        if (!claro) return
        val d = (fio.strokeWidth + luz.strokeWidth) / 2f
        r.inset(d, d); c.drawRoundRect(r, rr - t - d, rr - t - d, luz)
    }
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
