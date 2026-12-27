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
        if (s.isNotBlank() && repeteSecao(resto, s)) resto = resto.substring(s.length).trimStart(' ', '-', '–', ':').trim()
        // só sobrou o nome da seção: é o vídeo de abertura do tema
        if (resto.isBlank()) resto = "Introdução"
        return num to resto
    }

    /** Palavra de ligação logo depois: o nome continua a frase ("Bens Públicos em Espécie"), não repete a seção. */
    private val CONTINUA = Regex("^\\s+(?:e|em|de|do|da|dos|das|no|na|nos|nas|a|o|os|as|ao|aos|à|às|ou|com|sem|sob|sobre|para|por|pelo|pela|pelos|pelas|entre|contra|que|segundo|conforme)\\s")

    /** O nome repete o título da seção na frente, como rótulo? ("Bens Públicos - 1/6", "Bens Públicos Parte 2"). */
    internal fun repeteSecao(nome: String, secao: String): Boolean {
        if (secao.isEmpty() || !nome.startsWith(secao, ignoreCase = true)) return false
        val d = nome.substring(secao.length)
        if (d.isEmpty()) return true
        if (secao.last().isLetterOrDigit() && d[0].isLetterOrDigit()) return false          // "Ato" em "Atos…", "Aula 1" em "Aula 10"
        if (secao.last().isDigit() && Regex("^[.,/]\\d").containsMatchIn(d)) return false    // "Lei 8" em "Lei 8.112"
        return !CONTINUA.containsMatchIn(d)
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
    /** Fundo de algo ligado/selecionado: o destaque suave, ou a cor própria do tema
     *  (no Constância, o limão forte). */
    fun corAtivo(ctx: Context): Int = App.brilho.ativo ?: cor(ctx, R.color.mp_destaque_suave)
    fun dp(ctx: Context, v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, ctx.resources.displayMetrics).toInt()

    fun fundo(cor: Int, raio: Float, borda: Int = 0, corBorda: Int = 0) = GradientDrawable().apply {
        setColor(cor); cornerRadius = raio
        if (borda > 0) setStroke(borda, corBorda)
    }

    /** Cartão de vidro do tema (reflexo no alto, translúcido embaixo, borda clara). */
    fun cartao(ctx: Context, raioDp: Float = 16f): GradientDrawable =
        if (VidroProfundo.ligado) VidroProfundo.placa(ctx, dp(ctx, raioDp).toFloat())
        else App.brilho.cartao(dp(ctx, raioDp).toFloat(), dp(ctx, 1f))

    /**
     * Cartão de lista de vídeos (player e capítulo): contorno de 2dp na cor de destaque
     * do tema a 30%; com o vídeo atual dentro, contorno de destaque cheio e mais grosso.
     */
    fun cartaoLista(ctx: Context, destacado: Boolean = false): GradientDrawable =
        cartao(ctx, 16f).apply { contornoLista(ctx, this, destacado) }

    fun contornoLista(ctx: Context, g: GradientDrawable, destacado: Boolean) {
        val d = cor(ctx, R.color.mp_destaque)
        // tema com contorno próprio (Constância): fio fino neutro; o atual, fio escuro um pouco mais firme
        App.brilho.contornoLista?.let { fino ->
            if (destacado) g.setStroke(dp(ctx, 1.5f).coerceAtLeast(2), App.brilho.contornoListaAtual ?: d)
            else g.setStroke(dp(ctx, 1f).coerceAtLeast(1), fino)
            return
        }
        if (destacado) g.setStroke(dp(ctx, 2.5f), d) else g.setStroke(dp(ctx, 2f), (d and 0x00FFFFFF) or 0x4D000000)
    }

    /** Linha que separa os vídeos dentro do cartão de lista. */
    fun divisorLista(ctx: Context) = android.view.View(ctx).apply {
        background = linha(ctx, 14f)
        layoutParams = android.widget.LinearLayout.LayoutParams(-1, dp(ctx, 1.5f).coerceAtLeast(2))
    }

    /** Cartão principal da tela, na cor principal do tema. */
    fun cartaoDestaque(ctx: Context, raioDp: Float = 20f): android.graphics.drawable.Drawable =
        if (VidroProfundo.ligado) VidroProfundo.placa(ctx, dp(ctx, raioDp).toFloat())
        else App.brilho.cartaoDestaque(dp(ctx, raioDp).toFloat(), dp(ctx, 1f))

    // ---- peças que ganham forma no Vidro Profundo; nos outros temas, o fundo liso na cor pedida, como sempre

    /** Casa de ícone, quadro, campo, contador: rebaixo cavado no cartão. */
    internal fun rebaixo(ctx: Context, cor: Int, raio: Float): android.graphics.drawable.Drawable =
        if (VidroProfundo.ligado) VidroProfundo.poco(ctx, raio) else fundo(cor, raio)

    /** Botão principal (peça branca, ou preta no claro; por cima vai mp_sobre_destaque) ou algo ligado (peça limão; por cima, a tinta escura). */
    internal fun cheio(ctx: Context, cor: Int, raio: Float, ligado: Boolean = false): android.graphics.drawable.Drawable =
        if (VidroProfundo.ligado) VidroProfundo.gema(ctx, if (ligado) VidroProfundo.LIMAO else VidroProfundo.PRINCIPAL, raio) else fundo(cor, raio)

    /** Botão redondo ou pílula secundária: lâmina de vidro. */
    internal fun lamina(ctx: Context, cor: Int, raio: Float): android.graphics.drawable.Drawable =
        if (VidroProfundo.ligado) VidroProfundo.botao(ctx, raio) else fundo(cor, raio)

    /** Texto ou ícone sobre uma [lamina]: a cor do texto no Vidro Profundo (limão é só o que está ligado); senão, [corId]. */
    internal fun corLamina(ctx: Context, corId: Int): Int = cor(ctx, if (VidroProfundo.ligado) R.color.mp_texto else corId)

    /** Linha que separa itens de um cartão: sulco no vidro, ou a linha fina de sempre. [margemDp] só vale no sulco. */
    internal fun linha(ctx: Context, margemDp: Float = 0f): android.graphics.drawable.Drawable =
        if (VidroProfundo.ligado) SulcoVidro(dp(ctx, margemDp)) else android.graphics.drawable.ColorDrawable(cor(ctx, R.color.mp_linha))

    /** Cartão de aviso, na cor [corId]: placa tingida no Vidro Profundo; senão, o fundo liso nessa cor. */
    internal fun cartaoAviso(ctx: Context, corId: Int, raioDp: Float): android.graphics.drawable.Drawable {
        val raio = dp(ctx, raioDp).toFloat()
        return if (VidroProfundo.ligado) VidroProfundo.placa(ctx, raio, 3.5f).apply { veu = cor(ctx, corId) } else fundo(cor(ctx, corId), raio)
    }

    /** Fundo da linha escolhida dentro de um cartão (o vídeo tocando, o tema em uso). */
    internal fun linhaAtual(ctx: Context): android.graphics.drawable.Drawable =
        if (VidroProfundo.ligado) LinhaAcesa(ctx.resources.displayMetrics.density) else android.graphics.drawable.ColorDrawable(corAtivo(ctx))

    /** Trilho de uma barra de progresso fina: canaleta escura no Vidro Profundo; senão, [corId]. */
    internal fun trilho(ctx: Context, corId: Int = R.color.mp_superficie2): Int =
        if (VidroProfundo.claro) 0x2414281E else if (VidroProfundo.ligado) 0x80000000.toInt() else cor(ctx, corId)

    /** Cor de uma barra de progresso: a de [corId]; no Vidro Profundo claro, o tom vivo dela (a do texto é escura). */
    internal fun corBarra(ctx: Context, corId: Int = R.color.mp_destaque): Int = VidroProfundo.gel(cor(ctx, corId))

    /** Espaço entre cartões: no Vidro Profundo eles têm grossura e sombra, e pedem um respiro maior. */
    internal fun vao(ctx: Context, dpNormal: Float) = dp(ctx, if (VidroProfundo.ligado) dpNormal + 3f else dpNormal)

    /** Lugar do anel de progresso de [lado] dp numa linha: no Vidro Profundo a vista é um pouco maior, para o brilho caber. */
    internal fun lugarAnel(ctx: Context, lado: Float): android.widget.LinearLayout.LayoutParams {
        val f = if (VidroProfundo.ligado) AnelVidro.folga(ctx.resources.displayMetrics.density) else 0
        return android.widget.LinearLayout.LayoutParams(dp(ctx, lado) + 2 * f, dp(ctx, lado) + 2 * f).apply { if (f > 0) setMargins(-f, -f, -f, -f) }
    }

    /** Campo com moldura e título ([com.google.android.material.textfield.TextInputLayout]): no Vidro Profundo a moldura é a casa cavada. */
    internal fun <T : android.widget.EditText> emMoldura(campo: T): T {
        if (!VidroProfundo.ligado) return campo
        val m = dp(campo.context, 16f)
        campo.background = null; campo.setPadding(m, m, m, m)
        return campo
    }

    /** Ícone de uma linha de menu: no Vidro Profundo ele ganha uma casa cavada (e a linha, se [folga], menos espaço em cima e embaixo). */
    internal fun casaIcone(linha: View, icone: View, lp: android.widget.LinearLayout.LayoutParams, folga: Boolean = true): android.widget.LinearLayout.LayoutParams {
        if (!VidroProfundo.ligado) return lp
        val ctx = icone.context; val m = dp(ctx, 9f)
        icone.background = VidroProfundo.poco(ctx, dp(ctx, 12f).toFloat()); icone.setPadding(m, m, m, m)
        lp.width = dp(ctx, 38f); lp.height = lp.width
        if (lp.rightMargin > 0) lp.rightMargin = dp(ctx, 14f)
        if (folga) linha.setPadding(linha.paddingLeft, dp(ctx, 8f), linha.paddingRight, dp(ctx, 8f))
        return lp
    }

    /** Miniatura encaixada na placa: a sombra da beirada do vidro por cima da imagem de [quadro] (só no Vidro Profundo). */
    internal fun encaixar(quadro: FrameLayout, raio: Float) {
        if (VidroProfundo.ligado) quadro.addView(View(quadro.context).apply { background = VidroProfundo.encaixe(context, raio) }, FrameLayout.LayoutParams(-1, -1))
    }

    /** A marca "aula concluída" (ou por concluir) de uma linha: o círculo de sempre ou, no vidro claro, um furo com uma conta verde. */
    internal fun marcar(iv: android.widget.ImageView, feita: Boolean) {
        if (VidroProfundo.claro) {
            iv.imageTintList = null
            iv.setImageDrawable(MarcaVidro(iv.resources.displayMetrics.density, feita))
        } else {
            iv.setImageResource(if (feita) R.drawable.ms_check_circulo else R.drawable.ms_circulo)
            iv.imageTintList = android.content.res.ColorStateList.valueOf(cor(iv.context, if (feita) R.color.mp_ok else R.color.mp_texto2))
        }
    }

    /** Item apagado (concluído, oculto): no Vidro Profundo só o conteúdo apaga, a placa continua inteira. */
    internal fun esmaecer(v: View, alfa: Float) {
        if (VidroProfundo.ligado && v is ViewGroup) for (i in 0 until v.childCount) v.getChildAt(i).alpha = alfa else v.alpha = alfa
    }

    fun texto(ctx: Context, t: CharSequence, sp: Float, corId: Int, negrito: Boolean = false) = TextView(ctx).apply {
        text = t
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        setTextColor(cor(ctx, corId))
        // títulos (texto grande em negrito) usam a letra dos títulos; o resto, a do texto
        if (negrito && sp >= TAMANHO_TITULO) titulo(this)
        else if (negrito) setTypeface(typeface, android.graphics.Typeface.BOLD)
    }

    /** A partir deste tamanho (sp), texto em negrito vira título. */
    const val TAMANHO_TITULO = 17f

    private var letraTitulo: android.graphics.Typeface? = null
    private var letraTexto: android.graphics.Typeface? = null

    /** Bricolage Grotesque: a letra dos títulos. */
    fun fonteTitulo(ctx: Context): android.graphics.Typeface =
        letraTitulo ?: (runCatching { androidx.core.content.res.ResourcesCompat.getFont(ctx, R.font.titulo) }.getOrNull()
            ?: android.graphics.Typeface.DEFAULT_BOLD).also { letraTitulo = it }

    /** Figtree: a letra do texto (as telas já recebem pelo tema; aqui para quem cria a letra na mão). */
    fun fonteTexto(ctx: Context): android.graphics.Typeface =
        letraTexto ?: (runCatching { androidx.core.content.res.ResourcesCompat.getFont(ctx, R.font.corpo) }.getOrNull()
            ?: android.graphics.Typeface.DEFAULT).also { letraTexto = it }

    /** Põe o texto na letra dos títulos, em negrito. */
    fun <T : TextView> titulo(tv: T): T {
        tv.setTypeface(android.graphics.Typeface.create(fonteTitulo(tv.context), android.graphics.Typeface.BOLD))
        tv.letterSpacing = -0.01f
        return tv
    }

    /** Faz o cartão/botão "afundar" de leve ao toque. */
    fun afundar(v: View): View {
        if (VidroProfundo.ligado) { VidroProfundo.tocavel(v); return v }
        runCatching { v.stateListAnimator = android.animation.AnimatorInflater.loadStateListAnimator(v.context, R.animator.afundar) }
        return v
    }

    /**
     * Os blocos da tela entram em cascata (sobem de leve e aparecem). Para a primeira
     * montagem de uma tela; com "remover animações" do Android, aparecem na hora.
     */
    fun entrada(grupo: ViewGroup, desde: Int = 0, maximo: Int = 9) {
        val profundo = VidroProfundo.ligado
        val d = dp(grupo.context, if (profundo) 26f else 14f).toFloat()
        var n = 0
        // no Vidro Profundo os blocos depois do último da cascata vêm junto com ele, em vez de aparecer antes dos de cima
        val todos = if (profundo) maximo + 9 else maximo
        for (i in desde until grupo.childCount) {
            if (n >= todos) break
            val v = grupo.getChildAt(i) ?: continue
            if (v.visibility != View.VISIBLE) continue
            if (profundo) {
                // as placas vêm do fundo: de mais longe (menores) até encostar no lugar
                v.alpha = 0f; v.translationY = d; v.scaleX = 0.92f; v.scaleY = 0.92f
                v.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f).setStartDelay(55L * minOf(n, maximo - 1)).setDuration(420)
                    .setInterpolator(DecelerateInterpolator(2f)).start()
                n++
                continue
            }
            v.alpha = 0f; v.translationY = d
            v.animate().alpha(1f).translationY(0f).setStartDelay(45L * n).setDuration(320)
                .setInterpolator(DecelerateInterpolator(1.6f)).start()
            n++
        }
        VidroProfundo.passarReflexo()
    }

    /** Número que sobe de 0 até o valor (ex.: "0%" → "42%"), sem a linha pular de largura. */
    fun contar(tv: TextView, ate: Int, sufixo: String = "", ms: Long = 750) {
        val final = "$ate$sufixo"
        tv.text = final
        if (ate <= 0) return
        tv.minWidth = (tv.paint.measureText(final) + tv.paddingLeft + tv.paddingRight).toInt() + 1
        tv.text = "0$sufixo"
        android.animation.ValueAnimator.ofInt(0, ate).apply {
            duration = ms; startDelay = 120
            interpolator = DecelerateInterpolator(1.8f)
            addUpdateListener { tv.text = "${it.animatedValue}$sufixo" }
            start()
        }
    }

    /** Saudação da hora + a data de hoje (ex.: "Boa noite · sábado, 19 de dezembro"). */
    fun saudacao(): String {
        val agora = java.util.Calendar.getInstance()
        val h = agora.get(java.util.Calendar.HOUR_OF_DAY)
        val oi = when (h) { in 5..11 -> "Bom dia"; in 12..17 -> "Boa tarde"; else -> "Boa noite" }
        val data = runCatching {
            java.text.SimpleDateFormat("EEEE, d 'de' MMMM", java.util.Locale("pt", "BR")).format(agora.time)
        }.getOrDefault("")
        return if (data.isBlank()) oi else "$oi  ·  $data"
    }

    /** Ícone de tela vazia: dentro de um círculo na cor suave do tema. */
    fun iconeVazio(ctx: Context, icone: Int, tamanhoDp: Float = 80f): View = FrameLayout(ctx).apply {
        background = rebaixo(ctx, cor(ctx, R.color.mp_icone_fundo), dp(ctx, tamanhoDp / 2).toFloat())
        addView(android.widget.ImageView(ctx).apply {
            setImageResource(icone)
            imageTintList = android.content.res.ColorStateList.valueOf(cor(ctx, R.color.mp_icone))
        }, FrameLayout.LayoutParams(dp(ctx, tamanhoDp * 0.47f), dp(ctx, tamanhoDp * 0.47f), Gravity.CENTER))
    }

    /** Rótulo de seção: na letra dos títulos, na cor do tema (sem maiúsculas forçadas). */
    fun rotulo(ctx: Context, t: String) = titulo(texto(ctx, t, 15f, if (VidroProfundo.ligado) R.color.mp_texto else R.color.mp_destaque))

    /** Selo arredondado colorido (ex.: "No pCloud", "360p"). */
    fun selo(ctx: Context, t: String, corId: Int, fundoId: Int) = texto(ctx, t, 11.5f, corId, true).apply {
        background = fundo(cor(ctx, fundoId), dp(ctx, 10f).toFloat())
        setPadding(dp(ctx, 8f), dp(ctx, 3f), dp(ctx, 8f), dp(ctx, 3f))
    }

    /** Cor do botão de ação dos avisos: no Vidro Escuro o limão (branco sobre branco não se distinguia do texto). */
    fun corAcaoAviso(ctx: Context): Int =
        App.brilho.sobreAtivo?.takeIf { App.brilho.vidroVivo } ?: cor(ctx, R.color.mp_destaque)

    /**
     * Onda de toque para um botão com fundo [fundo] e cantos [raio]: escura sobre fundo claro
     * (o botão branco do Vidro Escuro não mostrava o toque) e clara sobre fundo escuro.
     */
    fun toqueSobre(fundo: Int, raio: Float): android.graphics.drawable.RippleDrawable {
        val claro = androidx.core.graphics.ColorUtils.calculateLuminance(fundo or 0xFF000000.toInt()) > 0.5
        return android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(if (claro) 0x24000000 else 0x40FFFFFF),
            null, fundo(android.graphics.Color.WHITE, raio))
    }

    /** Aviso de rodapé (com ação opcional), acima da barra de navegação. */
    fun aviso(act: Activity, msg: String, acao: String? = null, aoTocar: (() -> Unit)? = null) {
        val raiz = act.findViewById<View>(android.R.id.content) ?: return
        val s = Snackbar.make(raiz, msg, if (acao != null) 5000 else Snackbar.LENGTH_LONG)
        if (acao != null && aoTocar != null) s.setAction(acao) { aoTocar() }
        vestirAviso(s)
        s.setTextColor(cor(act, R.color.mp_texto))
        s.setActionTextColor(corAcaoAviso(act))
        s.show()
    }

    /** Fundo do aviso de rodapé: a superfície do tema, ou uma placa no Vidro Profundo. */
    internal fun vestirAviso(s: Snackbar) {
        if (VidroProfundo.ligado) s.view.apply {
            background = VidroProfundo.placa(context, dp(context, 14f).toFloat(), 3.5f); elevation = 0f
            // ele fica solto por cima da tela: a grossura e a sombra passam dos limites de quem o segura
            addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) = Palco.soltar(v, ateAJanela = true)
                override fun onViewDetachedFromWindow(v: View) {}
            })
        }
        else s.setBackgroundTint(App.brilho.superficieSolida)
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

/** Preferências do menu lateral (alça na borda esquerda). */
object MenuLateral {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("ui", Context.MODE_PRIVATE)

    /**
     * A alça fica em todas as telas; a barra de baixo (que some ao rolar) é opcional nas abas
     * principais. Quem tinha ligado "menu lateral em todas as telas" continua sem a barra.
     */
    fun barraDeBaixo(ctx: Context) = prefs(ctx).getBoolean("barra_baixo", !prefs(ctx).getBoolean("menu_lateral_todas", false))
    fun definirBarra(ctx: Context, v: Boolean) = prefs(ctx).edit().putBoolean("barra_baixo", v).apply()

    /** Dica "puxe ou toque na alça" já mostrada? */
    fun dicaVista(ctx: Context) = prefs(ctx).getBoolean("dica_alca", false)
    fun marcarDica(ctx: Context) = prefs(ctx).edit().putBoolean("dica_alca", true).apply()

    /** Altura da alça na tela (0 = topo, 1 = rodapé), escolhida arrastando. */
    fun posicao(ctx: Context) = prefs(ctx).getFloat("alca_y", 0.42f).coerceIn(0f, 1f)
    fun definirPosicao(ctx: Context, v: Float) = prefs(ctx).edit().putFloat("alca_y", v.coerceIn(0f, 1f)).apply()

    /** "Alça mais visível": mais larga e com uma setinha dentro. */
    fun alcaGrande(ctx: Context) = prefs(ctx).getBoolean("alca_grande", false)
    fun definirAlcaGrande(ctx: Context, v: Boolean) = prefs(ctx).edit().putBoolean("alca_grande", v).apply()
}

/**
 * Navegação entre as telas:
 * - Alça na borda esquerda, em todas as telas: um toque (ou puxar para a direita) abre o
 *   menu na vertical; arrastar para cima/baixo muda a altura (vale para todas as telas).
 * - Barra flutuante embaixo, nas abas principais (opcional): some ao rolar para baixo e
 *   volta ao rolar para cima. No Site ([fixa] = false) e nas telas internas ([soAlca]:
 *   capítulo, players) fica só a alça.
 * [principal]: false nas telas internas — tocar a seção atual no menu volta para a aba dela.
 * [limiteTopo]: altura mínima da alça (ex.: abaixo do vídeo nos players).
 */
class BarraNavegacao(
    private val act: Activity, private val raiz: FrameLayout, private val atual: Int,
    private val considerarBarrasDoSistema: Boolean = true,
    private val fixa: Boolean = true,
    private val soAlca: Boolean = false,
    private val principal: Boolean = true,
    private val limiteTopo: (() -> Int)? = null
) {

    val view: BottomNavigationView = BottomNavigationView(act)
    private val handler = Handler(Looper.getMainLooper())
    private var visivel = false
    private var ignorar = false

    /** Botão que aparece e some junto com a barra (ex.: "Baixar" no site). No menu lateral, vira um item do menu. */
    var extra: View? = null
        set(v) { field = v; v?.let { if (!visivel || lateral) { it.alpha = 0f; it.translationY = Ui.dp(act, 24f).toFloat(); it.visibility = View.INVISIBLE } } }

    /** Quando true (ex.: player aberto), nem a barra nem a alça aparecem. */
    var bloqueada = false
        set(v) {
            field = v
            if (v) { ocultar(true); fecharPainel(false) } else if (fixa && !lateral) mostrar()
            esconderDica()
            atualizarAlca()
        }

    private val esconder = Runnable { ocultar() }

    /** Sem a barra de baixo nesta tela (só a alça)? */
    private var lateral = false

    /** Teclado aberto: a alça sai do caminho. */
    private var teclado = false

    private fun dp(v: Float) = Ui.dp(act, v)

    private val alturaToque get() = dp(108f)

    /** Alça: área de toque estreita na borda esquerda, com um traço fino à vista. */
    private val alca = FrameLayout(act)
    private val traco = FrameLayout(act)
    private val setaAlca = android.widget.TextView(act)
    private val camada = FrameLayout(act)          // fundo escurecido + menu (aberto)
    private val painel = android.widget.LinearLayout(act)
    private var aberto = false

    private val voltarFecha = object : androidx.activity.OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = fecharPainel(true)
    }

    private val reacender = Runnable { if (!aberto) traco.animate().alpha(1f).setDuration(260).start() }

    /** Vidro Escuro: fundo de vidro de verdade da barra (null nos outros temas). O site
     *  (página da web por trás) fica só com a tinta, sem desfoque. */
    private val vidro: VidroVivo? = if (!App.brilho.vidroVivo) null else if (VidroProfundo.ligado) {
        PlacaViva(view, raiz, Ui.dp(act, 36f).toFloat(), permitirDesfoque = act !is MainActivity)
    } else (App.brilho.coresVidroVivo ?: Brilho.GRAFITE).let { k ->
        VidroVivo(
            view, raiz, FloatArray(8) { Ui.dp(act, 28f).toFloat() },
            tinta = k.tinta, tintaSemDesfoque = k.lisa,
            bordaAlto = k.bordaAlto, bordaBaixo = k.bordaBaixo, reflexo = k.reflexo,
            raioDesfoque = Ui.dp(act, 22f).toFloat(),
            permitirDesfoque = act !is MainActivity,
            corPilula = k.pilula, corPilulaBorda = k.pilulaBorda
        )
    }
    private var pilulaPosta = false

    /** Vidro Profundo: o fim da lista some no cenário antes de passar por baixo da barra (null nos outros temas e onde só há a alça). */
    private val nevoa: View? = if (VidroProfundo.ligado && fixa && !soAlca) NevoaVidro(act) else null

    /** Põe a pílula de vidro na aba [id] (a aberta, por padrão). */
    private fun posicionarPilula(animar: Boolean, id: Int = view.selectedItemId) {
        val v = vidro ?: return
        val menu = view.getChildAt(0) as? ViewGroup ?: return
        val item = menu.findViewById<View>(id) ?: return
        if (item.width <= 0 || item.height <= 0) return
        var x = item.left.toFloat(); var y = item.top.toFloat()
        var p = item.parent as? View
        while (p != null && p !== view) { x += p.left; y += p.top; p = p.parent as? View }
        if (VidroProfundo.ligado) {
            // Vidro Profundo: a bolha ocupa o lugar inteiro da aba, um pouco mais baixa que a barra (embaixo sobra
            // mais: é a grossura dela)
            val meia = minOf(item.width / 2f, dp(44f).toFloat())
            val cx = x + item.width / 2f
            v.moverPilula(android.graphics.RectF(cx - meia, dp(4f).toFloat(), cx + meia, view.height - dp(6f).toFloat()), animar && pilulaPosta)
            pilulaPosta = true
            return
        }
        // pílula em cápsula só atrás do ícone (como nos outros temas): mesmo tamanho em todas as
        // abas, centrada no ícone; o nome fica embaixo, fora dela
        var icone: View? = null
        fun acharIcone(g: View) { if (icone != null) return; if (g is android.widget.ImageView && g.visibility == View.VISIBLE && g.width > 0) icone = g else if (g is ViewGroup) for (i in 0 until g.childCount) acharIcone(g.getChildAt(i)) }
        acharIcone(item)
        val ic = icone ?: return
        var cy = ic.top + ic.height / 2f
        var q = ic.parent as? View
        while (q != null && q !== item) { cy += q.top; q = q.parent as? View }
        val cx = x + item.width / 2f
        cy += y
        // cápsula de 56×32dp, sempre DENTRO da barra: folga de 6dp de todas as bordas (no alto e,
        // nas abas das pontas, dos lados, onde a barra é arredondada). Se não couber, encolhe
        // mantendo-se centrada no ícone (nunca sai para fora nem invade o cartão de cima)
        val folga = dp(6f).toFloat()
        val meiaL0 = dp(28f).toFloat()
        val meiaA0 = dp(16f).toFloat()
        val meiaL = minOf(meiaL0, cx - folga, view.width - folga - cx)
        val topo = maxOf(cy - meiaA0, folga)
        val base = minOf(cy + meiaA0, view.height - folga)
        // continua simétrica em volta do ícone
        val meiaA = minOf(cy - topo, base - cy)
        val alvo = android.graphics.RectF(cx - meiaL, cy - meiaA, cx + meiaL, cy + meiaA)
        v.moverPilula(alvo, animar && pilulaPosta)
        pilulaPosta = true
    }

    init {
        view.inflateMenu(R.menu.navegacao)
        view.labelVisibilityMode = NavigationBarView.LABEL_VISIBILITY_LABELED
        if (vidro != null) {
            // Vidro Escuro: vidro de verdade (o que está atrás aparece desfocado) e a aba aberta
            // numa pílula de vidro mais clara, desenhada pelo próprio fundo
            view.background = vidro
            view.elevation = dp(6f).toFloat()
            view.itemActiveIndicatorColor = android.content.res.ColorStateList.valueOf(android.graphics.Color.TRANSPARENT)
            // nomes menores para caberem inteiros na pílula ("Downloads" ficava para fora)
            val estreita = act.resources.configuration.screenWidthDp < 380
            view.itemTextAppearanceActive = if (!VidroProfundo.ligado) R.style.VidroEscuro_Nav_Rotulo_Ativo
                else if (estreita) R.style.Profundo_Nav_Ativo_Estreito else R.style.Profundo_Nav_Ativo
            view.itemTextAppearanceInactive = if (!VidroProfundo.ligado) R.style.VidroEscuro_Nav_Rotulo
                else if (estreita) R.style.Profundo_Nav_Rotulo_Estreito else R.style.Profundo_Nav_Rotulo
            view.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or2, ob -> if (r - l != or2 - ol || b - t != ob - ot) view.post { posicionarPilula(false) } }
            raiz.viewTreeObserver.addOnGlobalLayoutListener { vidro.atualizar(); if (!pilulaPosta) posicionarPilula(false) }
        } else {
            // vidro: leve reflexo no alto e borda na cor do tema (visível nos claros)
            view.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Ui.cor(act, R.color.mp_nav), Ui.cor(act, R.color.mp_nav))).apply {
                cornerRadius = dp(28f).toFloat()
                setStroke(dp(1f), borda())
            }
            view.elevation = dp(8f).toFloat()
            view.itemActiveIndicatorColor = android.content.res.ColorStateList.valueOf(App.brilho.indicadorNav ?: Ui.cor(act, R.color.mp_destaque_suave))
        }
        // cores: ativo em destaque, inativos discretos
        val estados = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        val cores = android.content.res.ColorStateList(estados, intArrayOf(Ui.cor(act, R.color.mp_destaque), Ui.cor(act, R.color.mp_texto2)))
        view.itemIconTintList = cores
        // na bolha de vidro, o ícone leva a cor do tema e o nome, a do texto
        view.itemTextColor = if (!VidroProfundo.ligado) cores else
            android.content.res.ColorStateList(estados, intArrayOf(Ui.cor(act, R.color.mp_texto), Ui.cor(act, R.color.mp_texto2)))
        view.itemIconSize = dp(22f)
        // mais baixa que o padrão (80dp)
        // nos temas de vidro o ícone desce um pouco: a pílula (32dp) cabe inteira dentro da barra
        runCatching {
            if (VidroProfundo.ligado) { view.itemPaddingTop = dp(10f); view.itemPaddingBottom = dp(20f) }
            else if (vidro != null) { view.itemPaddingTop = dp(12f); view.itemPaddingBottom = dp(7f) }
            else { view.itemPaddingTop = dp(8f); view.itemPaddingBottom = dp(10f) }
        }
        val m = dp(12f)
        val lp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(if (VidroProfundo.ligado) 72f else 66f), Gravity.BOTTOM)
            .apply { setMargins(m, 0, m, m) }
        nevoa?.let { n ->
            n.alpha = 0f
            raiz.addView(n, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(NevoaVidro.ALTURA), Gravity.BOTTOM))
        }
        raiz.addView(view, lp)
        if (soAlca) view.visibility = View.GONE
        // (a bolha das abas das pontas não encosta na beirada da barra)
        val lados = if (VidroProfundo.ligado) dp(5f) else 0
        view.setPadding(lados, 0, lados, 0)

        // a barra fica acima da barra de gestos do sistema
        ViewCompat.setOnApplyWindowInsetsListener(view) { v, ins ->
            val b = ins.getInsets(WindowInsetsCompat.Type.systemBars())
            val base = if (considerarBarrasDoSistema) b.bottom else 0
            (v.layoutParams as FrameLayout.LayoutParams).bottomMargin = m + base
            v.setPadding(lados, 0, lados, 0)
            v.requestLayout()
            nevoa?.let { n -> n.layoutParams.height = dp(NevoaVidro.ALTURA) + base; n.requestLayout() }
            posicionarAlca()
            ins
        }
        selecionar(atual)
        view.setOnItemSelectedListener { item ->
            if (ignorar) return@setOnItemSelectedListener true
            mostrar()
            posicionarPilula(true, item.itemId)
            if (item.itemId != atual) ir(act, item.itemId)
            true
        }
        // tocar de novo em "Site" abre o menu do site; marcar a aba ao voltar para a tela (ignorar) não abre
        view.setOnItemReselectedListener { item -> if (!ignorar && item.itemId == R.id.nav_aulas) tocarSiteDeNovo() }
        // segurar "Site" (de qualquer tela): vai direto para a página inicial
        view.post { view.findViewById<View>(R.id.nav_aulas)?.setOnLongClickListener { segurarSite(); true } }
        // tocar na barra mantém ela visível
        view.setOnTouchListener { _, e -> if (e.actionMasked == MotionEvent.ACTION_DOWN) mostrar(); false }
        view.visibility = View.INVISIBLE

        criarAlca()
        // voltar com o menu lateral aberto: só fecha o menu
        (act as? androidx.activity.ComponentActivity)?.onBackPressedDispatcher?.addCallback(voltarFecha)

        view.post {
            view.translationY = view.height * 1.6f
            view.alpha = 0f
            visivel = false
            aplicarModo()
        }
    }

    private fun borda() = App.brilho.contornoNav ?: if (App.brilho.escuro) 0x38FFFFFF else ((Ui.cor(act, R.color.mp_destaque) and 0x00FFFFFF) or 0x4D000000)

    private fun tocarSiteDeNovo() { if (act is MainActivity) act.menuSite() }

    private fun segurarSite() {
        if (act is MainActivity) act.irParaInicio()
        else {
            act.startActivity(Intent(act, MainActivity::class.java)
                .putExtra("acao", "inicio").addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
            @Suppress("DEPRECATION") act.overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
        }
    }

    /** A alça fica sempre; a barra de baixo só nas abas principais e com a chave ligada. */
    private fun aplicarModo() {
        val novo = !fixa || soAlca || !MenuLateral.barraDeBaixo(act)
        val mudou = novo != lateral
        lateral = novo
        if (lateral) {
            handler.removeCallbacks(esconder)
            visivel = false
            view.animate().cancel()
            view.translationY = (view.height + dp(40f)).toFloat(); view.alpha = 0f
            view.visibility = View.GONE
            nevoa?.let { n -> n.animate().cancel(); n.alpha = 0f; n.visibility = View.GONE }
            extra?.let { e -> e.animate().cancel(); e.alpha = 0f; e.visibility = View.INVISIBLE }
        } else {
            fecharPainel(false)
            view.visibility = View.VISIBLE
            nevoa?.visibility = View.VISIBLE
            if (mudou || fixa) mostrar()
        }
        atualizarAlca()
    }

    /** Ao voltar para a tela: confere o formato (a chave pode ter mudado em outra tela), marca a aba e mostra. */
    /**
     * Visual da alça, visível em qualquer fundo (como a barrinha de gestos do Android): miolo na cor
     * do tema, sem transparência, com um aro escuro (aparece no branco) e um aro claro por fora
     * (aparece no escuro), mais uma sombra. "Alça mais visível" deixa mais larga, com uma seta "›".
     */
    fun aplicarVisualAlca() {
        val grande = MenuLateral.alcaGrande(act)
        val larg = if (grande) 16f else 10f
        val alt = if (grande) 84f else 72f
        // no Vidro Profundo escuro a alça é branca; no claro, um tubo de gel verde (nada do menu é preto)
        val gel = VidroProfundo.claro
        val miolo0 = if (gel) 0xFF9BD02F.toInt() else if (VidroProfundo.ligado) VidroProfundo.BRANCO else Ui.cor(act, R.color.mp_destaque)
        fun forma(cor: Int, raio: Float) = GradientDrawable().apply { shape = GradientDrawable.RECTANGLE; cornerRadius = raio; setColor(cor) }
        val raio = dp(larg / 2f).toFloat()
        val aroClaro = dp(1.2f).coerceAtLeast(1)
        val aroEscuro = dp(1.2f).coerceAtLeast(1)
        val camadas = android.graphics.drawable.LayerDrawable(if (gel) arrayOf(
            forma(0xE6FFFFFF.toInt(), raio),
            forma(0xFF4E7F12.toInt(), raio),
            GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,                    // redondo como um tubo: a luz vem da esquerda
                intArrayOf(0xFF7DB81B.toInt(), 0xFFA6DA38.toInt(), 0xFF8CC822.toInt(), 0xFF6CA315.toInt())).apply { cornerRadius = raio },
            forma(0xB3FFFFFF.toInt(), raio)                                              // o brilho comprido
        ) else arrayOf(
            forma(0xB3FFFFFF.toInt(), raio),                                             // aro claro (fundo escuro)
            forma(0xA6000000.toInt(), raio),                                             // aro escuro (fundo branco)
            forma(miolo0 or 0xFF000000.toInt(), raio)                                    // miolo, cor do tema
        ))
        camadas.setLayerInset(1, aroClaro, aroClaro, aroClaro, aroClaro)
        val miolo = aroClaro + aroEscuro
        camadas.setLayerInset(2, miolo, miolo, miolo, miolo)
        if (gel) {
            val brilho = miolo + dp(0.9f).coerceAtLeast(1)
            camadas.setLayerInset(3, brilho, miolo + dp(3f), dp(larg) - brilho - dp(1f).coerceAtLeast(1), miolo + dp(3f))
        }
        traco.background = camadas
        traco.outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, raio) }
        }
        traco.elevation = dp(3f).toFloat()
        (traco.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
            lp.width = dp(larg); lp.height = dp(alt); traco.layoutParams = lp
        }
        setaAlca.visibility = if (grande) View.VISIBLE else View.GONE
        if (grande) setaAlca.apply {
            text = "›"; gravity = Gravity.CENTER; includeFontPadding = false
            textSize = 17f; setTypeface(typeface, android.graphics.Typeface.BOLD)
            // seta legível sobre a cor do tema (escura se o tema for claro)
            val c = miolo0
            val luz = (0.299 * android.graphics.Color.red(c) + 0.587 * android.graphics.Color.green(c) + 0.114 * android.graphics.Color.blue(c)) / 255
            setTextColor(if (luz > 0.6) 0xE6000000.toInt() else 0xFFFFFFFF.toInt())
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
    }

    fun aoVoltar() {
        aplicarVisualAlca()
        selecionar(atual)
        aplicarModo()
        if (!lateral) mostrar(2200)
    }

    fun selecionar(id: Int) {
        ignorar = true
        view.selectedItemId = id
        ignorar = false
        posicionarPilula(false, id)
    }

    /** A tela rolou [dy] (positivo = para baixo). No menu lateral, a alça só fica mais discreta enquanto rola. */
    fun rolou(dy: Int) {
        if (dy != 0) esmaecerAlca()
        // o vidro mostra o que passa por trás dele
        if (dy != 0 && visivel) vidro?.atualizar()
        if (lateral) return
        if (dy < -6) mostrar() else if (dy > 12) ocultar()
    }

    /** Mostra a barra de baixo; no site, ela some sozinha após [ms] sem atividade. */
    fun mostrar(ms: Long = 3000) {
        if (bloqueada || lateral) return
        if (!visivel) {
            visivel = true
            view.animate().translationY(0f).alpha(1f).setDuration(220).setInterpolator(DecelerateInterpolator()).start()
            nevoa?.animate()?.alpha(1f)?.setDuration(260)?.start()
            extra?.let { e -> e.visibility = View.VISIBLE; e.animate().translationY(0f).alpha(1f).setDuration(220).start() }
        }
        handler.removeCallbacks(esconder)
        if (!fixa) handler.postDelayed(esconder, ms)
    }

    fun ocultar(imediato: Boolean = false) {
        handler.removeCallbacks(esconder)
        if (!visivel && !imediato) return
        visivel = false
        val alvo = (view.height + dp(40f)).toFloat()
        if (imediato) { view.translationY = alvo; view.alpha = 0f; nevoa?.let { n -> n.animate().cancel(); n.alpha = 0f } }
        else { view.animate().translationY(alvo).alpha(0f).setDuration(200).start(); nevoa?.animate()?.alpha(0f)?.setDuration(260)?.start() }
        extra?.let { e ->
            if (imediato) { e.alpha = 0f; e.visibility = View.INVISIBLE }
            else e.animate().alpha(0f).translationY(dp(24f).toFloat()).setDuration(180).withEndAction { if (!visivel) e.visibility = View.INVISIBLE }.start()
        }
    }

    // ================================================================ menu lateral

    private fun criarAlca() {
        traco.addView(setaAlca, FrameLayout.LayoutParams(-1, -1))
        alca.addView(traco, FrameLayout.LayoutParams(dp(10f), dp(72f), Gravity.START or Gravity.CENTER_VERTICAL)
            .apply { marginStart = dp(2f) })
        aplicarVisualAlca()
        alca.contentDescription = "Abrir o menu"
        alca.isClickable = true
        alca.isFocusable = true
        alca.setOnClickListener { abrirPainel() }
        ViewCompat.setAccessibilityDelegate(alca, object : androidx.core.view.AccessibilityDelegateCompat() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: androidx.core.view.accessibility.AccessibilityNodeInfoCompat) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = android.widget.Button::class.java.name
            }
        })
        raiz.addView(alca, FrameLayout.LayoutParams(dp(26f), alturaToque, Gravity.START or Gravity.TOP))
        // teclado aberto (ex.: digitando no Site): a alça sai do caminho
        ViewCompat.setOnApplyWindowInsetsListener(alca) { _, ins ->
            val t = ins.isVisible(WindowInsetsCompat.Type.ime())
            if (t != teclado) { teclado = t; atualizarAlca() }
            ins
        }
        alca.elevation = dp(6f).toFloat()      // acima da página e dos botões flutuantes
        alca.visibility = View.GONE

        // na borda esquerda, o Android usa o gesto de "voltar": a alça fica fora desse gesto
        alca.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            if (android.os.Build.VERSION.SDK_INT >= 29)
                ViewCompat.setSystemGestureExclusionRects(v, listOf(android.graphics.Rect(0, 0, v.width, v.height)))
        }
        raiz.addOnLayoutChangeListener { _, _, t, _, b, _, ot, _, ob -> if (b - t != ob - ot) posicionarAlca() }

        val toque = android.view.ViewConfiguration.get(act).scaledTouchSlop
        var x0 = 0f; var y0 = 0f; var topo0 = 0
        var modo = 0   // 0 = indefinido · 1 = arrastando na vertical · 2 = abriu
        alca.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    esconderDica()
                    x0 = e.rawX; y0 = e.rawY; modo = 0
                    topo0 = (v.layoutParams as FrameLayout.LayoutParams).topMargin
                    handler.removeCallbacks(reacender); traco.animate().cancel(); traco.alpha = 1f
                    traco.animate().scaleX(1.35f).setDuration(120).start()
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - x0; val dy = e.rawY - y0
                    if (modo == 0) {
                        if (dx > toque && dx > Math.abs(dy)) { modo = 2; abrirPainel() }
                        else if (Math.abs(dy) > toque && Math.abs(dy) > Math.abs(dx)) {
                            modo = 1; v.parent?.requestDisallowInterceptTouchEvent(true)
                        }
                    }
                    if (modo == 1) moverAlca(topo0 + dy.toInt())
                }
                MotionEvent.ACTION_UP -> {
                    traco.animate().scaleX(1f).setDuration(160).start()
                    if (modo == 1) salvarPosicao()
                    else if (modo == 0) v.performClick()
                }
                MotionEvent.ACTION_CANCEL -> {
                    traco.animate().scaleX(1f).setDuration(160).start()
                    if (modo == 1) salvarPosicao()
                }
            }
            true
        }

        // camada do menu aberto: fundo levemente escurecido; tocar fora fecha
        camada.setBackgroundColor(veu)
        camada.alpha = 0f
        if (VidroProfundo.ligado) camada.animate().setUpdateListener { velarFaixas() }
        camada.visibility = View.GONE
        camada.isClickable = true
        camada.setOnClickListener { fecharPainel(true) }
        raiz.addView(camada, FrameLayout.LayoutParams(-1, -1))
        camada.elevation = dp(16f).toFloat()

        painel.orientation = android.widget.LinearLayout.VERTICAL
        painel.gravity = Gravity.CENTER_HORIZONTAL
        val r = dp(24f).toFloat()
        val kv = App.brilho.coresVidroVivo ?: Brilho.GRAFITE
        painel.background = if (VidroProfundo.ligado) PlacaViva(painel, raiz, dp(28f).toFloat(), permitirDesfoque = act !is MainActivity)
        else if (App.brilho.vidroVivo) VidroVivo(
            painel, raiz, floatArrayOf(0f, 0f, r, r, r, r, 0f, 0f),
            tinta = kv.tintaPainel, tintaSemDesfoque = kv.lisaPainel,
            bordaAlto = kv.bordaAlto, bordaBaixo = kv.bordaBaixo, reflexo = kv.reflexo,
            raioDesfoque = dp(24f).toFloat(),
            permitirDesfoque = act !is MainActivity
        ) else GradientDrawable().apply {
            setColor(App.brilho.superficieSolida)
            cornerRadii = floatArrayOf(0f, 0f, r, r, r, r, 0f, 0f)
            setStroke(dp(1f), borda())
        }
        painel.elevation = dp(12f).toFloat()
        painel.setPadding(dp(6f), dp(10f), dp(6f), dp(8f))
        painel.isClickable = true        // toques no menu não fecham pela camada
        // arrastar o menu para a esquerda fecha
        var px0 = 0f
        painel.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> px0 = e.rawX
                MotionEvent.ACTION_MOVE -> painel.translationX = Math.min(0f, e.rawX - px0)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    if (painel.translationX < -dp(36f)) fecharPainel(true)
                    else painel.animate().translationX(0f).setDuration(160).start()
            }
            true
        }
        // Vidro Profundo: a placa do menu flutua, solta da borda da tela
        camada.addView(painel, FrameLayout.LayoutParams(dp(92f), -2, Gravity.START or Gravity.TOP).apply { if (VidroProfundo.ligado) marginStart = dp(8f) })
    }

    /** Recuos das barras do sistema (status em cima, gestos embaixo). */
    private val margemTopo get() = ViewCompat.getRootWindowInsets(raiz)?.getInsets(WindowInsetsCompat.Type.systemBars())?.top ?: 0
    private val margemBaixo get() = ViewCompat.getRootWindowInsets(raiz)?.getInsets(WindowInsetsCompat.Type.systemBars())?.bottom ?: 0

    private fun limitesAlca(): Pair<Int, Int> {
        val alto = raiz.height
        val min = maxOf(margemTopo + dp(56f), limiteTopo?.invoke() ?: 0)
        // com a barra de baixo, a alça não desce até ela
        val max = alto - margemBaixo - alturaToque - dp(if (lateral) 24f else 84f)
        return min to Math.max(min, max)
    }

    private fun moverAlca(topo: Int) {
        val (min, max) = limitesAlca()
        val lp = alca.layoutParams as FrameLayout.LayoutParams
        lp.topMargin = topo.coerceIn(min, max)
        alca.layoutParams = lp
    }

    private fun salvarPosicao() {
        val (min, max) = limitesAlca()
        val topo = (alca.layoutParams as FrameLayout.LayoutParams).topMargin
        MenuLateral.definirPosicao(act, if (max > min) (topo - min).toFloat() / (max - min) else 0.5f)
    }

    private fun posicionarAlca() {
        if (raiz.height == 0) return
        val (min, max) = limitesAlca()
        moverAlca(min + ((max - min) * MenuLateral.posicao(act)).toInt())
    }

    private fun atualizarAlca() {
        val mostrar = !bloqueada && !teclado
        alca.visibility = if (mostrar) View.VISIBLE else View.GONE
        if (mostrar) { posicionarAlca(); if (!aberto) traco.alpha = 1f; alca.post { mostrarDica() } }
        else esconderDica()
    }

    /** Reposiciona a alça (ex.: o vídeo do player mudou de tamanho). */
    fun reposicionar() { if (alca.visibility == View.VISIBLE) posicionarAlca() }

    // ---- dica de primeira vez: "Puxe ou toque na alça para abrir o menu"
    private var dica: android.widget.TextView? = null

    private fun mostrarDica() {
        if (dica != null || MenuLateral.dicaVista(act) || alca.visibility != View.VISIBLE || alca.height == 0) return
        MenuLateral.marcarDica(act)
        val d = Ui.texto(act, "Puxe ou toque na alça para abrir o menu", 13f, R.color.mp_sobre_destaque, true).apply {
            background = Ui.cheio(act, Ui.cor(act, R.color.mp_destaque), dp(14f).toFloat())
            setPadding(dp(12f), dp(8f), dp(14f), dp(8f))
            elevation = dp(10f).toFloat(); alpha = 0f; translationX = -dp(12f).toFloat()
            setOnClickListener { esconderDica() }
        }
        val lp = FrameLayout.LayoutParams(-2, -2, Gravity.START or Gravity.TOP).apply {
            marginStart = dp(30f)
            topMargin = (alca.layoutParams as FrameLayout.LayoutParams).topMargin + alturaToque / 2 - dp(18f)
        }
        raiz.addView(d, lp)
        dica = d
        d.animate().alpha(1f).translationX(0f).setDuration(260).start()
        traco.animate().scaleX(1.5f).setDuration(300).withEndAction { traco.animate().scaleX(1f).setDuration(300).start() }.start()
        handler.postDelayed({ esconderDica() }, 5000)
    }

    private fun esconderDica() {
        val d = dica ?: return
        dica = null
        d.animate().alpha(0f).setDuration(200).withEndAction { raiz.removeView(d) }.start()
    }

    /** Enquanto a página rola, a alça quase some; volta sozinha logo depois. */
    private fun esmaecerAlca() {
        if (aberto || alca.visibility != View.VISIBLE) return
        // ao rolar fica mais discreta, mas sem sumir em fundo branco
        if (traco.alpha > 0.5f) traco.animate().alpha(0.45f).setDuration(120).start()
        handler.removeCallbacks(reacender)
        handler.postDelayed(reacender, 700)
    }

    private fun item(icone: Int, titulo: String, ativo: Boolean, aoTocar: () -> Unit, aoSegurar: (() -> Unit)? = null): View {
        val profundo = VidroProfundo.ligado
        val corItem = Ui.cor(act, if (ativo) R.color.mp_destaque else R.color.mp_texto2)
        val caixa = android.widget.LinearLayout(act).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(6f), 0, dp(6f))
            isClickable = true; isFocusable = true
            contentDescription = titulo + if (ativo) ", aberta" else ""
            // Vidro Profundo: a tela aberta fica numa bolha de vidro, como na barra de baixo
            if (profundo) { if (ativo) background = VidroProfundo.bolha(act, dp(24f).toFloat()); foreground = VidroProfundo.onda(act, dp(20f).toFloat()) }
            else background = TypedValue().let { tv -> act.theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true); ContextCompat.getDrawable(act, tv.resourceId) }
            setOnClickListener { aoTocar() }
            if (aoSegurar != null) setOnLongClickListener { aoSegurar(); true }
        }
        val pilula = FrameLayout(act).apply {
            if (ativo && !profundo) background = Ui.fundo(Ui.corAtivo(act), dp(16f).toFloat())
        }
        pilula.addView(android.widget.ImageView(act).apply {
            setImageResource(icone)
            imageTintList = android.content.res.ColorStateList.valueOf(corItem)
        }, FrameLayout.LayoutParams(dp(22f), dp(22f), Gravity.CENTER))
        caixa.addView(pilula, android.widget.LinearLayout.LayoutParams(dp(56f), dp(32f)))
        caixa.addView(Ui.texto(act, titulo, 11.5f, if (ativo) R.color.mp_destaque else R.color.mp_texto2, ativo).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            setPadding(0, dp(3f), 0, 0)
            if (profundo && ativo) { setTextColor(Ui.cor(act, R.color.mp_texto)); setPadding(0, 0, 0, dp(1f)) }
        })
        return caixa
    }

    private fun montarPainel() {
        painel.removeAllViews()
        val menu = view.menu
        for (i in 0 until menu.size()) {
            val mi = menu.getItem(i)
            val id = mi.itemId
            val ativo = id == atual
            val icone = when (id) {
                R.id.nav_playlists -> R.drawable.ms_playlist
                R.id.nav_youtube -> R.drawable.ms_youtube
                R.id.nav_aulas -> R.drawable.ms_aulas
                R.id.nav_downloads -> R.drawable.ms_biblioteca
                else -> R.drawable.ms_ajustes
            }
            painel.addView(item(icone, mi.title.toString(), ativo, aoTocar = {
                fecharPainel(true)
                // tela interna (capítulo, player): a seção atual leva de volta para a aba dela
                if (!ativo || !principal) ir(act, id)
            }, aoSegurar = if (id == R.id.nav_aulas) ({ fecharPainel(true); segurarSite() }) else null),
                android.widget.LinearLayout.LayoutParams(-1, -2))
        }
        // no Site, "Baixar" (que flutuava sobre a página) mora aqui
        if (act is MainActivity) {
            painel.addView(View(act).apply { background = Ui.linha(act) },
                android.widget.LinearLayout.LayoutParams(dp(40f), Math.max(1, dp(1f))).apply { topMargin = dp(4f); bottomMargin = dp(4f) })
            painel.addView(item(R.drawable.ms_baixar, "Baixar", false, aoTocar = { fecharPainel(true); act.acaoBaixar() }),
                android.widget.LinearLayout.LayoutParams(-1, -2))
            // endereço, favoritos e recentes do Site (antes abriam ao tocar em "Site" de novo)
            painel.addView(item(R.drawable.ms_buscar, "Endereço", false, aoTocar = { fecharPainel(true); tocarSiteDeNovo() }),
                android.widget.LinearLayout.LayoutParams(-1, -2))
        }
        // chave: barra de baixo nas abas principais (a alça fica sempre)
        painel.addView(View(act).apply { background = Ui.linha(act) },
            android.widget.LinearLayout.LayoutParams(dp(40f), Math.max(1, dp(1f))).apply { topMargin = dp(6f); bottomMargin = dp(6f) })
        val chave = com.google.android.material.materialswitch.MaterialSwitch(act).apply {
            isChecked = MenuLateral.barraDeBaixo(act)
            scaleX = 0.82f; scaleY = 0.82f
            contentDescription = "Barra embaixo nas abas principais"
            setOnCheckedChangeListener { _, v ->
                MenuLateral.definirBarra(act, v)
                Ui.aviso(act, if (v) "Barra embaixo ligada (a alça continua)" else "Só a alça, sem a barra embaixo")
                if (fixa && !soAlca) handler.postDelayed({ fecharPainel(true); aplicarModo() }, 250)
            }
        }
        painel.addView(Ui.texto(act, "Barra\nembaixo", 10.5f, R.color.mp_texto2).apply {
            gravity = Gravity.CENTER
            setLineSpacing(0f, 0.95f)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            setOnClickListener { chave.toggle() }
        }, android.widget.LinearLayout.LayoutParams(-2, -2))
        painel.addView(chave, android.widget.LinearLayout.LayoutParams(-2, -2))
    }

    /** Quanto a tela escurece com o menu aberto. */
    private val veu get() = if (App.brilho.escuro) 0x66000000 else 0x33000000
    // as cores que as faixas do sistema tinham antes de o menu abrir
    private var faixaDeCima = 0
    private var faixaDeBaixo = 0

    /** As faixas do relógio e dos gestos ficam fora da tela do app: com o menu aberto, escurecem junto com ela (só no Vidro Profundo). */
    @Suppress("DEPRECATION")
    private fun velarFaixas() {
        val agora = ((veu ushr 24) * camada.alpha).toInt().coerceIn(0, 255) shl 24
        act.window.statusBarColor = androidx.core.graphics.ColorUtils.compositeColors(agora, faixaDeCima)
        act.window.navigationBarColor = androidx.core.graphics.ColorUtils.compositeColors(agora, faixaDeBaixo)
    }

    @Suppress("DEPRECATION")
    private fun abrirPainel() {
        if (aberto || bloqueada) return
        esconderDica()
        aberto = true
        if (camada.visibility != View.VISIBLE) { faixaDeCima = act.window.statusBarColor; faixaDeBaixo = act.window.navigationBarColor }
        voltarFecha.isEnabled = true
        handler.removeCallbacks(reacender)
        montarPainel()
        camada.visibility = View.VISIBLE
        // o menu se abre na altura da alça (sem sair da tela)
        painel.measure(View.MeasureSpec.makeMeasureSpec(dp(92f), View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
        val h = painel.measuredHeight
        val centro = (alca.layoutParams as FrameLayout.LayoutParams).topMargin + alturaToque / 2
        val min = margemTopo + dp(12f)
        val max = Math.max(min, raiz.height - margemBaixo - h - dp(12f))
        (painel.layoutParams as FrameLayout.LayoutParams).topMargin = (centro - h / 2).coerceIn(min, max)
        painel.requestLayout()
        painel.translationX = -dp(FORA).toFloat()
        painel.animate().translationX(0f).setDuration(220).setInterpolator(DecelerateInterpolator(1.6f)).start()
        camada.animate().alpha(1f).setDuration(200).start()
        traco.animate().alpha(0f).setDuration(120).start()
        painel.getChildAt(0)?.sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_VIEW_FOCUSED)
    }

    /** Quanto o menu anda para sair da tela (a placa do Vidro Profundo tem margem e sombra). */
    private val FORA = if (VidroProfundo.ligado) 130f else 100f

    private fun fecharPainel(animar: Boolean) {
        if (!aberto) return
        aberto = false
        voltarFecha.isEnabled = false
        val fim = Runnable { camada.visibility = View.GONE; painel.translationX = 0f; if (VidroProfundo.ligado) velarFaixas() }
        if (animar) {
            painel.animate().translationX(-dp(FORA).toFloat()).setDuration(180).start()
            camada.animate().alpha(0f).setDuration(180).withEndAction(fim).start()
        } else { camada.alpha = 0f; fim.run() }
        if (!bloqueada) traco.animate().alpha(1f).setDuration(220).start()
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
            // no vidro claro a aba nova aparece por cima da outra, que fica parada: as duas apagando juntas dariam uma piscada escura
            @Suppress("DEPRECATION")
            if (VidroProfundo.claro) act.overridePendingTransition(R.anim.vidro_aba_entra, R.anim.vidro_aba_fica)
            else act.overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
        }
    }
}
