package com.meuapp.player

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * Tela do player das playlists do YouTube: usa o player oficial (incorporado) e
 * mantém as funções do app — lista em cartões, concluídos, "parou em", sequência
 * automática, repetir, velocidade, timer e 2º plano. O vídeo vive no [YtMotor]:
 * ao voltar para as playlists ele continua tocando, e esta tela só o exibe.
 *
 * v10.5: ao voltar com 2º plano ligado, esta tela NÃO é finalizada nem a WebView
 * é destacada. A tela fica viva na pilha, parada mas não destruída, com a WebView
 * ainda anexada à sua janela, e a lista vem para frente por cima dela. Na v10.4
 * o Voltar dava finish() e destacava a WebView (soltar()), e no aparelho real o
 * Chromium pausava a mídia sem janela — mesmo com 2º plano ligado e com o serviço
 * em foreground. A notificação traz o player de volta; fechar pela notificação
 * encerra o motor.
 */
class YtPlayerActivity : AppCompatActivity(), YtMotor.Tela {

    companion object {
        fun abrir(ctx: Context, listaId: String, videoId: String? = null) {
            ctx.startActivity(Intent(ctx, YtPlayerActivity::class.java).putExtra("lista", listaId).putExtra("video", videoId)
                .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                .apply { if (ctx !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
        }

        /** Onde começar: o último assistido (se não terminou) ou o próximo não concluído. */
        fun inicio(ctx: Context, p: YtPlaylist): YtVideo? {
            if (p.videos.isEmpty()) return null
            fun feito(v: YtVideo) = Progresso.de(ctx, YouTube.chave(v.id)).concluido
            val ult = YouTube.ultimoVideo(ctx, p.id)?.let { u -> p.videos.indexOfFirst { it.id == u } } ?: -1
            if (ult >= 0 && !feito(p.videos[ult])) return p.videos[ult]
            val depois = (ult + 1 until p.videos.size).firstOrNull { !feito(p.videos[it]) }
            if (depois != null) return p.videos[depois]
            return p.videos.firstOrNull { !feito(it) } ?: p.videos.first()
        }

        private val velocidades = listOf(0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)
    }

    private val m = YtMotor
    private val playlist get() = m.playlist!!
    private val indice get() = m.indice
    private val atual get() = m.atual

    private lateinit var raiz: LinearLayout
    private lateinit var espacoTopo: View
    private lateinit var areaVideo: FrameLayout
    private var web: WebView? = null
    private lateinit var painel: ScrollView
    private lateinit var titulo: TextView
    private lateinit var sub: TextView
    private lateinit var listaView: LinearLayout
    private lateinit var erroPainel: LinearLayout
    private lateinit var erroTexto: TextView
    private lateinit var telaCheia: FrameLayout
    private var vistaCheia: View? = null
    private var aoSairDaTelaCheia: WebChromeClient.CustomViewCallback? = null

    private class Acao(val circulo: FrameLayout, val icone: ImageView, val rotulo: TextView, val nome: String)
    private lateinit var resumoAtivos: TextView
    private lateinit var aConcluir: Acao
    private lateinit var aVelocidade: Acao
    private lateinit var aRepetir: Acao
    private lateinit var aTimer: Acao
    private lateinit var aFundo: Acao
    private lateinit var aQualidade: Acao

    private var linhaAtual: View? = null
    private var rolouParaAtual = false
    private var listaDe: String? = null      // "lista:vídeo" da última montagem (evita remontar à toa)
    private var concluidosDaLista = -1
    private var montada = false
    // v10.5: voltei para a lista com o vídeo tocando — esta tela ficou viva
    // abaixo da lista, parada mas não destruída
    private var emFundo = false

    private fun dp(v: Int) = Ui.dp(this, v.toFloat())
    private fun cor(id: Int) = Ui.cor(this, id)
    private fun prefs() = getSharedPreferences("player", MODE_PRIVATE)
    private fun fundoLigado() = YtMotor.fundoLigado(this)
    private fun toque(semBorda: Boolean = false) = TypedValue().let { tv ->
        theme.resolveAttribute(if (semBorda) android.R.attr.selectableItemBackgroundBorderless else android.R.attr.selectableItemBackground, tv, true)
        getDrawable(tv.resourceId)
    }

    /** Abre a playlist do pedido (ou continua a que está tocando, ex.: vindo da notificação). */
    private fun carregarPedido(i: Intent): Boolean {
        val id = i.getStringExtra("lista") ?: m.playlist?.id ?: return false
        val p = YouTube.de(this, id) ?: m.playlist?.takeIf { it.id == id } ?: return false
        return m.abrir(this, p, i.getStringExtra("video"))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!carregarPedido(intent)) { Ui.aviso(this, "Playlist vazia"); finish(); return }

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.BLACK

        val moldura = FrameLayout(this)
        raiz = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        espacoTopo = View(this).apply { setBackgroundColor(Color.BLACK) }
        raiz.addView(espacoTopo, LinearLayout.LayoutParams(-1, 0))

        // ---- vídeo (player oficial do YouTube, que vive no motor)
        areaVideo = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        val w = m.webPara(this)
        web = w
        areaVideo.addView(w, FrameLayout.LayoutParams(-1, -1))
        areaVideo.addView(ImageButton(this).apply {
            setImageResource(R.drawable.ms_voltar)
            imageTintList = ColorStateList.valueOf(Color.WHITE)
            background = Ui.fundo(0x66000000, dp(20).toFloat())
            contentDescription = "Voltar"
            setOnClickListener { sair() }
        }, FrameLayout.LayoutParams(dp(40), dp(40), Gravity.TOP or Gravity.START).apply { setMargins(dp(6), dp(6), 0, 0) })
        erroPainel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(0xF0000000.toInt())
            setPadding(dp(24), dp(12), dp(24), dp(12))
            visibility = View.GONE
            isClickable = true
        }
        erroTexto = TextView(this).apply { setTextColor(Color.WHITE); textSize = 14f; gravity = Gravity.CENTER }
        erroPainel.addView(erroTexto)
        val botoesErro = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; setPadding(0, dp(12), 0, 0) }
        fun botaoErro(t: String, f: () -> Unit) = TextView(this).apply {
            text = t; setTextColor(Color.WHITE); textSize = 13.5f; setTypeface(typeface, Typeface.BOLD)
            background = Ui.fundo(0x33FFFFFF, dp(18).toFloat()); setPadding(dp(14), dp(8), dp(14), dp(8))
            setOnClickListener { f() }
        }
        botoesErro.addView(botaoErro("Abrir no YouTube") { abrirNoYoutube() })
        botoesErro.addView(botaoErro("Próximo") { m.proximo(manual = true) }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(10) })
        erroPainel.addView(botoesErro)
        areaVideo.addView(erroPainel, FrameLayout.LayoutParams(-1, -1))
        raiz.addView(areaVideo, LinearLayout.LayoutParams(-1, alturaVideo()))

        // ---- painel: título, ações e lista
        val conteudo = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(12), 0, dp(24)) }
        titulo = Ui.texto(this, "", 17f, R.color.mp_texto, true).apply {
            setPadding(dp(18), 0, dp(18), 0); maxLines = 3; ellipsize = TextUtils.TruncateAt.END
        }
        sub = Ui.texto(this, "", 13f, R.color.mp_texto2).apply { setPadding(dp(18), dp(3), dp(18), 0); maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        conteudo.addView(titulo)
        conteudo.addView(sub)
        // abrir no app oficial: botão próprio, fora da fileira de funções
        conteudo.addView(TextView(this).apply {
            text = "Abrir no app do YouTube"
            textSize = 13f; setTypeface(typeface, Typeface.BOLD)
            setTextColor(cor(R.color.mp_destaque))
            setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ms_youtube, 0, 0, 0)
            compoundDrawablePadding = dp(6)
            compoundDrawableTintList = ColorStateList.valueOf(cor(R.color.mp_destaque))
            gravity = Gravity.CENTER_VERTICAL
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                setStroke(dp(1), (cor(R.color.mp_destaque) and 0x00FFFFFF) or 0x66000000)
            }
            foreground = toque()
            setPadding(dp(12), dp(7), dp(14), dp(7))
            setOnClickListener { abrirNoYoutube() }
        }, LinearLayout.LayoutParams(-2, -2).apply { setMargins(dp(18), dp(10), 0, 0) })

        val acoes = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(6), dp(14), dp(6), dp(2)) }
        fun acao(icone: Int, nome: String, f: () -> Unit): Acao {
            val i = ImageView(this).apply { setImageResource(icone) }
            val r = TextView(this).apply {
                text = nome; textSize = 11.5f; gravity = Gravity.CENTER
                maxLines = 2; ellipsize = TextUtils.TruncateAt.END
                setLineSpacing(0f, 0.95f)
            }
            val cx = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(2), dp(6), dp(2), dp(6))
                background = toque(); isClickable = true
                setOnClickListener { f() }
            }
            val circulo = FrameLayout(this)
            circulo.addView(i, FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
            cx.addView(circulo, LinearLayout.LayoutParams(dp(46), dp(46)))
            cx.addView(r, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
            acoes.addView(cx, LinearLayout.LayoutParams(0, -2, 1f))
            return Acao(circulo, i, r, nome)
        }
        aConcluir = acao(R.drawable.ms_check, "Concluir") { alternarConcluido() }
        aVelocidade = acao(R.drawable.ms_velocidade, "Velocidade") { escolherVelocidade() }
        aQualidade = acao(R.drawable.ms_qualidade, "Qualidade") { escolherQualidade() }
        aRepetir = acao(R.drawable.ms_repetir, "Repetir") { alternarRepetir() }
        aTimer = acao(R.drawable.ms_timer, "Timer") { escolherTimer() }
        aFundo = acao(R.drawable.ms_segundo_plano, "2º plano") { alternarFundo() }
        conteudo.addView(acoes)
        // o que está ligado agora, por extenso
        resumoAtivos = Ui.texto(this, "", 12.5f, R.color.mp_destaque, true).apply {
            gravity = Gravity.CENTER; setPadding(dp(18), dp(6), dp(18), 0)
        }
        conteudo.addView(resumoAtivos, LinearLayout.LayoutParams(-1, -2))
        listaView = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(10), 0, 0) }
        conteudo.addView(listaView)
        painel = ScrollView(this).apply { addView(conteudo); isFillViewport = true }
        raiz.addView(painel, LinearLayout.LayoutParams(-1, 0, 1f))

        moldura.addView(raiz, FrameLayout.LayoutParams(-1, -1))
        telaCheia = FrameLayout(this).apply { setBackgroundColor(Color.BLACK); visibility = View.GONE }
        moldura.addView(telaCheia, FrameLayout.LayoutParams(-1, -1))
        setContentView(moldura)

        ViewCompat.setOnApplyWindowInsetsListener(raiz) { _, ins ->
            val b = ins.getInsets(WindowInsetsCompat.Type.systemBars())
            espacoTopo.layoutParams.height = if (paisagem()) 0 else b.top
            espacoTopo.requestLayout()
            painel.setPadding(b.left, 0, b.right, b.bottom)
            ins
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (vistaCheia != null) { aoSairDaTelaCheia?.onCustomViewHidden(); sairTelaCheia() } else sair()
            }
        })

        m.tela = this
        montada = true
        atualizar()
        erro(m.erroCodigo)
        aplicarOrientacao()
    }

    // ---------- YtMotor.Tela

    override fun atualizar() {
        if (!montada || isDestroyed || m.playlist == null) return
        atualizarTextos()
        // a lista só é remontada quando muda o vídeo ou os concluídos
        montarLista(forcar = "${playlist.id}:${atual?.id}" != listaDe)
        atualizarAcoes()
    }

    override fun erro(codigo: Int?) {
        if (!montada) return
        if (codigo == null) { erroPainel.visibility = View.GONE; return }
        erroTexto.text = when (codigo) {
            101, 150 -> "Este vídeo não permite ser tocado fora do YouTube.\nNo YouTube Studio, ative \"Permitir incorporação\" no vídeo."
            100 -> "Este vídeo foi removido ou está privado."
            2 -> "Link de vídeo inválido."
            152, 153 -> "O YouTube recusou o player incorporado deste vídeo."
            else -> "Não foi possível tocar este vídeo (erro $codigo)."
        }
        erroPainel.visibility = View.VISIBLE
    }

    override fun aviso(msg: String) { if (montada && !isDestroyed) Ui.aviso(this, msg) }

    override fun telaCheia(v: View?, cb: WebChromeClient.CustomViewCallback?) {
        if (v != null && cb != null) entrarTelaCheia(v, cb) else sairTelaCheia()
    }

    // ---------- sair

    /**
     * Voltar — v10.5: com 2º plano ligado e vídeo carregado, a tela NÃO fecha e
     * o vídeo continua, como nas outras playlists; a notificação traz o player
     * de volta. Só fecha o player quando o usuário pausou de propósito, quando
     * o 2º plano está desligado ou quando não há vídeo.
     *
     * Por que não dar finish() aqui: na v10.4 o Voltar dava finish() e destacava
     * a WebView do motor (soltar()), e no aparelho real o Chromium pausava a
     * mídia sem janela — mesmo com 2º plano ligado (provado por prints na 10.4)
     * e mesmo com o serviço em foreground, que só mantém o processo, não a
     * WebView. Agora a tela fica viva na pilha, parada mas não destruída, com a
     * WebView ainda anexada à sua janela, e a lista vem para frente por cima
     * dela (YoutubeActivity é singleTop + REORDER_TO_FRONT, então não cria
     * cópia nem destrói o player). Voltar da lista traz o player de volta;
     * para fechar de vez, use o X da notificação ou pause + Voltar no player.
     *
     * Não decide pelo flag `tocando`: ele é false durante o carregamento
     * (buffering) e antes do primeiro estado do IFrame.
     */
    private fun sair() {
        val continuar = m.continuarEmFundo()
        if (continuar) {
            m.guardar()
            // serviço em foreground ANTES de sair da tela
            m.notificar()
            YtFundoLog.registrar(this, "voltar", m.estadoAtual, m.tocando, fundoLigado(), true, m.ativo(), YtFundoService.estaLigado())
            m.tela = null
            emFundo = true
            // sem finish(), sem soltar(web), sem web.onPause(): a tela fica viva
            // abaixo da lista, com a WebView anexada à sua janela
            startActivity(Intent(this, YoutubeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
        } else {
            YtFundoLog.registrar(this, "voltar-fechar", m.estadoAtual, m.tocando, fundoLigado(), false, m.ativo(), YtFundoService.estaLigado())
            m.encerrar()
            finish()
        }
    }

    private fun abrirNoYoutube() {
        val v = atual ?: return
        val t = m.posAtual.toInt()
        m.js("pausar()")
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/watch?v=${v.id}&list=${playlist.id}&t=${t}s"))) }
    }

    // ---------- ações

    private fun alternarConcluido() {
        val v = atual ?: return
        val ok = !Progresso.de(this, YouTube.chave(v.id)).concluido
        Progresso.marcar(this, YouTube.chave(v.id), ok)
        Ui.aviso(this, if (ok) "Vídeo marcado como concluído" else "Vídeo marcado como não concluído")
        montarLista(forcar = true); atualizarAcoes()
    }

    private fun nomeVelocidade(v: Float) = (if (v % 1f == 0f) v.toInt().toString() else v.toString().replace(".", ",")) + "x"

    private fun escolherVelocidade() {
        MaterialAlertDialogBuilder(this)
            .setTitle("Velocidade")
            .setSingleChoiceItems(velocidades.map { nomeVelocidade(it) + if (it == 1f) "  (normal)" else "" }.toTypedArray(),
                velocidades.indexOf(m.velocidade)) { d, i ->
                m.definirVelocidade(velocidades[i])
                atualizarAcoes()
                d.dismiss()
            }
            .setNegativeButton("Fechar", null)
            .show()
    }

    /** A mesma escolha de qualidade das outras playlists (fica salva para todas). */
    private fun escolherQualidade() {
        val rede = if (Qualidade.redeMedida(this)) "dados móveis" else "Wi-Fi"
        MaterialAlertDialogBuilder(this)
            .setTitle("Qualidade  ·  agora: ${Qualidade.nome(Qualidade.efetiva(this)).lowercase()} ($rede)")
            .setSingleChoiceItems(Qualidade.descricoes(this), Qualidade.modos.indexOf(Qualidade.modo(this))) { d, i ->
                Qualidade.definir(this, Qualidade.modos[i])
                m.aplicarQualidade(forcar = true)
                PlaylistService.instancia?.aplicarQualidade()
                d.dismiss()
                Ui.aviso(this, "Qualidade: ${Qualidade.rotulo(this)}")
                atualizarAcoes()
            }
            .setNeutralButton("Nos dados móveis…") { _, _ ->
                Qualidade.escolherNosDados(this) {
                    m.aplicarQualidade(forcar = true)
                    PlaylistService.instancia?.aplicarQualidade()
                    atualizarAcoes()
                    Ui.aviso(this, "Automática nos dados móveis: ${Qualidade.nome(Qualidade.nosDados(this)).lowercase()}")
                }
            }
            .setNegativeButton("Fechar", null)
            .show()
    }

    private fun alternarRepetir() {
        val r = m.alternarRepetir()
        Ui.aviso(this, when (r) { 1 -> "Repetir: este vídeo"; 2 -> "Repetir: a playlist inteira"; else -> "Repetir desligado" })
        atualizarAcoes()
    }

    private fun escolherTimer() {
        val ativo = m.timerFim > 0 || m.timerFimDoVideo
        val opcoes = (if (ativo) listOf("Desligar o timer" to -2) else emptyList()) + listOf(
            "15 minutos" to 15, "30 minutos" to 30, "45 minutos" to 45, "1 hora" to 60, "1 hora e meia" to 90, "Fim deste vídeo" to -1
        )
        MaterialAlertDialogBuilder(this)
            .setTitle("Timer de suspensão")
            .setItems(opcoes.map { it.first }.toTypedArray()) { _, i ->
                val (nome, v) = opcoes[i]
                m.definirTimer(v)
                Ui.aviso(this, when (v) {
                    -2 -> "Timer desligado"
                    -1 -> "Pausa quando este vídeo terminar"
                    else -> "Pausa em ${nome.lowercase()}"
                })
                atualizarAcoes()
            }
            .setNegativeButton("Fechar", null)
            .show()
    }

    private fun alternarFundo() {
        val ligar = !fundoLigado()
        prefs().edit().putBoolean("yt_fundo", ligar).apply()
        Ui.aviso(this, if (ligar) "Ao sair, o vídeo continua tocando (também com a tela desligada)"
            else "Ao sair, o vídeo pausa")
        m.notificar()
        atualizarAcoes()
    }

    /**
     * Ligado: círculo cheio na cor do tema, ícone branco e texto em negrito.
     * Desligado: só o contorno, ícone e texto apagados. Não tem como confundir.
     */
    private fun pinte(a: Acao, texto: String, ativa: Boolean, corAtiva: Int = R.color.mp_destaque) {
        val c = cor(corAtiva)
        a.rotulo.text = texto
        a.rotulo.setTextColor(if (ativa) c else cor(R.color.mp_texto2))
        a.rotulo.setTypeface(Typeface.DEFAULT, if (ativa) Typeface.BOLD else Typeface.NORMAL)
        a.icone.imageTintList = ColorStateList.valueOf(if (ativa) Color.WHITE else cor(R.color.mp_icone))
        a.circulo.background = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.OVAL
            if (ativa) setColor(c)
            else { setColor(Color.TRANSPARENT); setStroke(dp(1).coerceAtLeast(2), (cor(R.color.mp_texto2) and 0x00FFFFFF) or 0x59000000) }
        }
        (a.circulo.parent as? View)?.contentDescription = "${a.nome}: $texto, ${if (ativa) "ligado" else "desligado"}"
    }

    private fun atualizarAcoes() {
        val feito = atual?.let { Progresso.de(this, YouTube.chave(it.id)).concluido } == true
        pinte(aConcluir, if (feito) "Concluído" else "Concluir", feito, R.color.mp_ok)
        aConcluir.icone.setImageResource(if (feito) R.drawable.ms_check_circulo else R.drawable.ms_check)
        val vel = m.velocidade != 1f
        pinte(aVelocidade, if (vel) nomeVelocidade(m.velocidade) else "1x", vel)
        pinte(aRepetir, when (m.repetir) { 1 -> "Este vídeo"; 2 -> "Playlist"; else -> "Repetir" }, m.repetir != 0)
        val auto = Qualidade.modo(this) == Qualidade.AUTO
        val efetiva = Qualidade.efetiva(this)
        pinte(aQualidade, (if (auto) "Auto " else "") + (m.qualidadeAtual ?: Qualidade.sigla(efetiva)), !auto)
        val resta = if (m.timerFim > 0) ((m.timerFim - System.currentTimeMillis()) / 1000).coerceAtLeast(0) else -1
        pinte(aTimer, when {
            m.timerFimDoVideo -> "Fim do vídeo"
            resta >= 0 -> "%d:%02d".format(resta / 60, resta % 60)
            else -> "Timer"
        }, m.timerFimDoVideo || resta >= 0)
        pinte(aFundo, if (fundoLigado()) "2º plano" else "Pausa ao sair", fundoLigado())
        // resumo por extenso do que está ligado
        val ligados = listOfNotNull(
            if (vel) "Velocidade ${nomeVelocidade(m.velocidade)}" else null,
            if (efetiva != Qualidade.MAX) Qualidade.nome(efetiva) + (m.qualidadeAtual?.let { " ($it)" } ?: "") else null,
            when (m.repetir) { 1 -> "Repetindo este vídeo"; 2 -> "Repetindo a playlist"; else -> null },
            when { m.timerFimDoVideo -> "Pausa no fim deste vídeo"; resta >= 0 -> "Pausa em %d:%02d".format(resta / 60, resta % 60); else -> null },
            if (fundoLigado()) "Continua tocando fora do app" else "Pausa ao sair do app"
        )
        resumoAtivos.text = ligados.joinToString("  ·  ")
    }

    private fun atualizarTextos() {
        val v = atual ?: return
        titulo.text = v.titulo
        sub.text = "${indice + 1} de ${playlist.videos.size}  ·  ${playlist.nome}"
    }

    // ---------- lista (mesmo visual da lista do player)

    private fun montarLista(forcar: Boolean = false) {
        val feitos = playlist.videos.count { Progresso.de(this, YouTube.chave(it.id)).concluido }
        if (!forcar && feitos == concluidosDaLista) return
        concluidosDaLista = feitos
        val trocouVideo = listaDe != "${playlist.id}:${atual?.id}"
        listaDe = "${playlist.id}:${atual?.id}"
        listaView.removeAllViews()
        listaView.addView(Ui.texto(this, "Playlist  ·  $feitos de ${playlist.videos.size} concluídos", 13f, R.color.mp_texto2, true).apply {
            setPadding(dp(18), dp(4), dp(18), dp(2))
        })
        listaView.addView(Ui.rotulo(this, "Vídeos").apply { setPadding(dp(18), dp(10), dp(18), dp(7)) })
        val cartao = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.cartaoLista(this@YtPlayerActivity, destacado = true)
            clipToOutline = true
        }
        linhaAtual = null
        playlist.videos.forEachIndexed { i, v ->
            if (i > 0) cartao.addView(Ui.divisorLista(this))
            val linha = linhaVideo(i, v)
            if (i == indice) linhaAtual = linha
            cartao.addView(linha)
        }
        listaView.addView(cartao, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(14), 0, dp(14), dp(16)) })
        if (!rolouParaAtual || trocouVideo) { rolouParaAtual = true; rolarParaAtual() }
    }

    private fun rolarParaAtual() {
        painel.post {
            val l = linhaAtual ?: return@post
            var y = 0; var v: View? = l
            while (v != null && v !== painel) { y += v.top; v = v.parent as? View }
            painel.smoothScrollTo(0, (y - dp(140)).coerceAtLeast(0))
        }
    }

    private fun linhaVideo(i: Int, v: YtVideo): View {
        val e = Progresso.de(this, YouTube.chave(v.id))
        val eAtual = i == indice
        val l = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(7), dp(14), dp(7))
            if (eAtual) { setBackgroundColor(cor(R.color.mp_destaque_suave)); foreground = toque() } else background = toque()
            isClickable = true
            setOnClickListener { m.irPara(i) }
        }
        val marca = ImageButton(this).apply {
            setImageResource(if (e.concluido) R.drawable.ms_check_circulo else R.drawable.ms_circulo)
            imageTintList = ColorStateList.valueOf(cor(if (e.concluido) R.color.mp_ok else R.color.mp_texto2))
            background = toque(true)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            contentDescription = "Concluído"
            setOnClickListener {
                val ok = !Progresso.de(context, YouTube.chave(v.id)).concluido
                Progresso.marcar(context, YouTube.chave(v.id), ok)
                montarLista(forcar = true); atualizarAcoes()
            }
        }
        l.addView(marca, LinearLayout.LayoutParams(dp(40), dp(40)))
        val t = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(6), 0, 0, 0) }
        t.addView(Ui.texto(this, "${i + 1} · ${v.titulo}", 14.5f,
            if (eAtual) R.color.mp_destaque else if (e.concluido) R.color.mp_texto2 else R.color.mp_texto, eAtual).apply {
            maxLines = 2; ellipsize = TextUtils.TruncateAt.END
        })
        val restante = if (!e.concluido && e.posicao > 5000) "parou em ${Nomes.tempo((e.posicao / 1000).toInt())}" else null
        val meta = listOfNotNull(if (eAtual) "Tocando agora" else null, restante).joinToString("  ·  ")
        if (meta.isNotEmpty()) t.addView(Ui.texto(this, meta, 12f, R.color.mp_texto2))
        l.addView(t, LinearLayout.LayoutParams(0, -2, 1f))
        val dur = v.duracao.takeIf { it > 0 } ?: (e.duracao / 1000).toInt()
        if (dur > 0) l.addView(Ui.texto(this, Nomes.tempo(dur), 12.5f, if (eAtual) R.color.mp_destaque else R.color.mp_texto2).apply {
            setPadding(dp(8), 0, if (eAtual) dp(6) else 0, 0)
        })
        if (eAtual) l.addView(ImageView(this).apply {
            setImageResource(R.drawable.ms_play); imageTintList = ColorStateList.valueOf(cor(R.color.mp_destaque))
        }, LinearLayout.LayoutParams(dp(20), dp(20)))
        return l
    }

    // ---------- tela cheia e orientação

    private fun paisagem() = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    private fun alturaVideo() = resources.displayMetrics.widthPixels * 9 / 16

    private fun entrarTelaCheia(v: View, cb: WebChromeClient.CustomViewCallback) {
        if (vistaCheia != null) { cb.onCustomViewHidden(); return }
        vistaCheia = v; aoSairDaTelaCheia = cb
        telaCheia.addView(v, FrameLayout.LayoutParams(-1, -1))
        telaCheia.visibility = View.VISIBLE
        esconderBarras(true)
        requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    }

    private fun sairTelaCheia() {
        val v = vistaCheia ?: return
        telaCheia.removeView(v)
        telaCheia.visibility = View.GONE
        vistaCheia = null; aoSairDaTelaCheia = null
        requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        aplicarOrientacao()
    }

    private fun esconderBarras(esconder: Boolean) {
        val c = WindowInsetsControllerCompat(window, window.decorView)
        if (esconder) {
            c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            c.hide(WindowInsetsCompat.Type.systemBars())
        } else c.show(WindowInsetsCompat.Type.systemBars())
    }

    /** Deitado: o vídeo ocupa a tela; em pé: vídeo em cima e a lista embaixo. */
    private fun aplicarOrientacao() {
        val deitado = paisagem()
        painel.visibility = if (deitado) View.GONE else View.VISIBLE
        areaVideo.layoutParams = LinearLayout.LayoutParams(-1, if (deitado) 0 else alturaVideo(), if (deitado) 1f else 0f)
        espacoTopo.visibility = if (deitado) View.GONE else View.VISIBLE
        if (vistaCheia == null) esconderBarras(deitado)
        raiz.requestLayout()
        ViewCompat.requestApplyInsets(raiz)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (montada) aplicarOrientacao()
    }

    // ---------- ciclo de vida

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (!montada) return
        if (carregarPedido(intent)) atualizar()
    }

    override fun onResume() {
        super.onResume()
        if (!montada) return
        // voltei para o player (pela notificação ou pela lista) depois de estar em 2º plano
        val estavaEmFundo = emFundo
        emFundo = false
        m.tela = this
        // o motor foi encerrado enquanto eu estava em fundo (ex.: X da notificação):
        // não há mais vídeo para mostrar, então fecho esta tela em vez de mostrar um player vazio
        if (estavaEmFundo && !m.ativo()) { finish(); return }
        web?.onResume()
        atualizar()
        erro(m.erroCodigo)
    }

    override fun onPause() {
        if (montada && !isChangingConfigurations) {
            m.guardar()
            // 2º plano desligado: pausa ao sair (com ele ligado, continua e a notificação controla)
            if (!fundoLigado()) { m.js("pausar()"); web?.onPause() }
        }
        super.onPause()
    }

    override fun onDestroy() {
        if (montada) {
            if (vistaCheia != null) runCatching { aoSairDaTelaCheia?.onCustomViewHidden() }
            if (m.tela === this) m.tela = null
            // v10.5: o Voltar não dá mais finish(), então chegar aqui com o vídeo em
            // 2º plano significa que o sistema está destruindo a tela (ou o usuário
            // fechou o app). Não destacar a WebView aqui: destacar foi o que pausava
            // na v10.4. Só encerra quando a tela está mesmo terminando e a decisão
            // é fechar; no resto, registra para diagnosticar.
            if (isFinishing) {
                if (!m.continuarEmFundo()) m.encerrar()
                else {
                    YtFundoLog.registrar(this, "finish-com-continuar", m.estadoAtual, m.tocando, fundoLigado(), true, m.ativo(), YtFundoService.estaLigado())
                    m.encerrar()
                }
            } else {
                YtFundoLog.registrar(this, "destruida-pelo-sistema", m.estadoAtual, m.tocando, fundoLigado(), m.continuarEmFundo(), m.ativo(), YtFundoService.estaLigado())
            }
            web = null
        }
        super.onDestroy()
    }
}
