package com.meuapp.player

import android.content.ComponentName
import android.app.PictureInPictureParams
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.provider.Settings
import android.util.Rational
import androidx.core.app.NotificationManagerCompat
import com.google.android.material.button.MaterialButton
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.media3.ui.PlayerView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors

/** Player da playlist: sequência, concluída, lista, legenda e velocidade (toca em segundo plano). */
@OptIn(UnstableApi::class)
class PlaylistPlayerActivity : AppCompatActivity() {

    companion object {
        /**
         * Monta a playlist do capítulo e abre o player no vídeo [videoId]
         * (de onde parou, se ainda não terminou).
         */
        fun tocar(ctx: Context, slug: String, chapterId: String, nomeCapitulo: String, secoes: List<Secao>, videoId: String?,
                  tocarJa: Boolean = true) {
            // YouTube: toca no player do YouTube do app (o mesmo progresso)
            if (YtSite.eh(slug)) { YtPlayerActivity.abrir(ctx, chapterId, videoId?.let { YtSite.idVideo(it) }); return }
            PlaylistAtual.slug = slug
            PlaylistAtual.chapterId = chapterId
            PlaylistAtual.nomeCapitulo = nomeCapitulo
            PlaylistAtual.itens.clear()
            PlaylistAtual.secaoDe.clear()
            PlaylistAtual.economica.clear()
            PlaylistAtual.minima.clear()
            PlaylistAtual.melhor.clear()
            PlaylistAtual.fontes.clear()
            PlaylistAtual.duracoes.clear()
            PlaylistAtual.secoes = secoes
            // vídeos já baixados tocam do celular (lista de downloads lida uma vez só)
            val baixados = BaixarCapitulo.estados(ctx, secoes.flatMap { it.videos })
            // notificação / tela de bloqueio: capa com o logotipo do curso e "capítulo · site"
            val capa = ControlesNotif.capa(ctx, slug)
            val linhaDeBaixo = listOf(nomeCapitulo, ControlesNotif.nomeSite(slug)).filter { it.isNotBlank() }.joinToString("  ·  ")
            secoes.forEach { s ->
                s.videos.forEachIndexed { i, v ->
                    val curto = Nomes.curto(v.nome, s.titulo)
                    val num = (i + 1).toString()
                    val local = baixados[v.id]?.takeIf { it.situacao == BaixarCapitulo.Situacao.BAIXADO }?.item?.uri
                    val b = MediaItem.Builder()
                        .setMediaId(v.id)
                    val stream = v.tocar ?: v.url
                    b.setUri(local ?: stream)
                    if (local == null && CursoApi.ehHls(stream)) b.setMimeType(MimeTypes.APPLICATION_M3U8)
                    b
                        .setMediaMetadata(
                            MediaMetadata.Builder()
                                .setTitle(curto)
                                .setDisplayTitle(curto)
                                .setArtist(linhaDeBaixo)
                                .setSubtitle(s.titulo)
                                .setAlbumTitle(nomeCapitulo)
                                .setAlbumArtist(ControlesNotif.nomeSite(slug))
                                .setTrackNumber(num.toIntOrNull())
                                .apply { if (capa != null) setArtworkData(capa, MediaMetadata.PICTURE_TYPE_FRONT_COVER) }
                                .build()
                        )
                    CursoApi.legendaLocal(ctx, v)?.let { f ->
                        b.setSubtitleConfigurations(listOf(
                            MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(f))
                                .setMimeType(MimeTypes.TEXT_VTT).setLanguage("pt").setLabel("Português").build()
                        ))
                    }
                    PlaylistAtual.itens[v.id] = b.build()
                    // com HLS para assistir, a qualidade fica a cargo do limite do player (mesmo endereço)
                    if (local == null && v.tocar == null) {
                        v.economica?.let { PlaylistAtual.economica[v.id] = it }
                        v.minima?.let { PlaylistAtual.minima[v.id] = it }
                        if (v.fontes.size > 1) PlaylistAtual.fontes[v.id] = v.fontes
                        // neste curso uma fonte já se mostrou a maior: começa por ela
                        PlaylistAtual.fontePreferida(ctx, slug)?.let { r -> v.fontes.firstOrNull { it.first == r }?.second }
                            ?.takeIf { it != v.url }?.let { PlaylistAtual.melhor[v.id] = it }
                    }
                    PlaylistAtual.duracoes[v.id] = v.duracao
                    PlaylistAtual.secaoDe[v.id] = s.titulo
                }
            }
            val ids = PlaylistAtual.itens.keys.toList()
            val inicio = ids.indexOf(videoId).coerceAtLeast(0)
            val e = ids.getOrNull(inicio)?.let { Progresso.de(ctx, it) }
            val pos = if (e != null && !e.concluido && (e.duracao == 0L || e.posicao < e.duracao * 95 / 100)) e.posicao else 0L
            ctx.startActivity(Intent(ctx, PlaylistPlayerActivity::class.java)
                .putExtra("iniciar", true).putExtra("indice", inicio).putExtra("posicao", pos).putExtra("pausado", !tocarJa)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP))
        }
    }

    private var futuro: ListenableFuture<MediaController>? = null
    private var controle: MediaController? = null
    private lateinit var raiz: LinearLayout
    private lateinit var areaVideo: FrameLayout
    private lateinit var vista: PlayerView
    private lateinit var topo: LinearLayout
    private lateinit var textosTopo: LinearLayout
    private lateinit var titulo: TextView
    private lateinit var sub: TextView
    private lateinit var concluida: TextView
    private lateinit var botaoListaTopo: ImageButton
    private lateinit var painel: ScrollView
    private lateinit var pTitulo: TextView
    private lateinit var pSub: TextView
    /** Botão da fileira de ações abaixo do vídeo: ícone + nome curto. */
    private class Acao(val caixa: LinearLayout, val icone: ImageView, val rotulo: TextView)

    /** Nomes da fileira de ações (Concluir, 1x, Qualidade…), sempre no mesmo tamanho. */
    private val rotulosAcoes = ArrayList<TextView>()

    /** Põe todos os nomes das ações no mesmo tamanho: 12,5 sp, ou menos (até 9,5) se algum não couber. */
    private fun igualarRotulos() {
        val primeiro = rotulosAcoes.firstOrNull() ?: return
        val w = primeiro.width - primeiro.paddingLeft - primeiro.paddingRight
        if (w <= 0) return
        val dm = resources.displayMetrics
        val base = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 12.5f, dm)
        val medir = android.graphics.Paint(primeiro.paint)
        var fator = 1f
        rotulosAcoes.forEach { t ->
            medir.typeface = t.typeface; medir.textSize = base
            val precisa = medir.measureText(t.text.toString())
            if (precisa > w) fator = minOf(fator, w / precisa)
        }
        val sp = (12.5f * fator).coerceAtLeast(9.5f)
        rotulosAcoes.forEach { t -> if (kotlin.math.abs(t.textSize - android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, sp, dm)) > 0.5f) t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, sp) }
    }
    private lateinit var pFlutuar: Acao

    /** Ao sair do app: janela flutuante (true) ou só continuar tocando em segundo plano (false). */
    private fun flutuarAoSair() = getSharedPreferences("player", MODE_PRIVATE).getBoolean("flutuar_ao_sair", true)

    private fun pintarFlutuar() {
        if (!::pFlutuar.isInitialized) return
        val ligado = flutuarAoSair()
        pFlutuar.icone.setImageResource(if (ligado) R.drawable.ms_flutuar else R.drawable.ms_segundo_plano)
        pFlutuar.rotulo.text = if (ligado) "Flutuante" else "2º plano"
        pFlutuar.icone.imageTintList = ColorStateList.valueOf(cor(R.color.mp_icone))
        pFlutuar.caixa.contentDescription = if (ligado) "Ao sair: janela flutuante. Toque para só tocar em segundo plano"
            else "Ao sair: continua tocando em segundo plano. Toque para usar a janela flutuante"
    }

    private fun alternarFlutuar() {
        val novo = !flutuarAoSair()
        getSharedPreferences("player", MODE_PRIVATE).edit().putBoolean("flutuar_ao_sair", novo).apply()
        pintarFlutuar()
        atualizarPip()
        Ui.aviso(this, if (novo) "Ao sair do app, o vídeo vira uma janela flutuante"
            else "Ao sair do app, a aula continua tocando em segundo plano (controles na notificação)")
    }
    private lateinit var pConcluir: Acao
    private lateinit var pVelocidade: Acao
    private lateinit var pQualidade: Acao
    private lateinit var pTimer: Acao
    private lateinit var pBaixar: Acao
    private var tiques = 0
    private lateinit var chipTimer: LinearLayout
    private lateinit var luaTimer: IconeLua
    private lateinit var textoTimer: TextView
    private lateinit var cadeadoTopo: IconeCadeado
    private lateinit var chipVelocidade: TextView
    private var barra: BarraNavegacao? = null
    private lateinit var botaoTravar: FrameLayout
    private val relogio = object : Runnable {
        override fun run() { atualizarTimer(); vista.postDelayed(this, 1000) }
    }
    private lateinit var chipQualidade: TextView
    private lateinit var avisoNotif: LinearLayout
    private lateinit var listaInline: LinearLayout
    private lateinit var erroPainel: LinearLayout
    // "A seguir": cartão sobre o vídeo com contagem de 5 s ao fim de cada vídeo
    private lateinit var aSeguir: FrameLayout
    private lateinit var aSeguirRotulo: TextView
    private lateinit var aSeguirTitulo: TextView
    private lateinit var aSeguirSub: TextView
    private lateinit var aSeguirAnel: com.google.android.material.progressindicator.CircularProgressIndicator
    private lateinit var aSeguirIcone: ImageView
    private lateinit var aSeguirAcao: TextView
    private lateinit var aSeguirCancelar: TextView
    private var contagem: android.animation.ValueAnimator? = null
    private var fimDoCapitulo = false
    private lateinit var erroTxt: TextView
    private var insetTopo = 0
    private var insetBase = 0
    private var listaMontadaPara = -1
    /** Seções abertas/fechadas pelo usuário na lista (vale enquanto a tela estiver aberta). */
    private val secoesAbertas = HashMap<String, Boolean>()
    private var adiarLista = false
    private val refazerLista = Runnable { if (!isDestroyed) montarListaInline() }

    // Tela cheia pelo botão trava a orientação; ela destrava quando o celular
    // chega fisicamente na mesma posição (como no YouTube), para girar voltar a funcionar.
    private var travada = false
    private val sensor by lazy {
        object : android.view.OrientationEventListener(this) {
            override fun onOrientationChanged(g: Int) {
                if (!travada || g == ORIENTATION_UNKNOWN) return
                // com a rotação automática desligada no celular, a escolha do botão vale até sair da tela cheia
                val giroLigado = runCatching {
                    Settings.System.getInt(contentResolver, Settings.System.ACCELEROMETER_ROTATION) == 1
                }.getOrDefault(false)
                if (!giroLigado) return
                val retrato = g <= 20 || g >= 340
                val deitado = g in 65..115 || g in 245..295
                val pedido = requestedOrientation
                if ((pedido == ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT && retrato) ||
                    (pedido == ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE && deitado)) {
                    travada = false
                    requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_FULL_USER
                }
            }
        }
    }

    private fun orientar(o: Int) {
        travada = true
        requestedOrientation = o
    }

    override fun onResume() {
        super.onResume()
        barra?.aoVoltar()
        runCatching { if (sensor.canDetectOrientation()) sensor.enable() }
        // parou fora da tela esperando a resposta do "só tem o original" (pCloud)
        if (controle?.playerError != null) perguntarOriginalPcloud()
    }

    override fun onPause() {
        super.onPause()
        runCatching { sensor.disable() }
        if (::atalhoTopo.isInitialized) atalhoTopo.cancelar()
    }

    private fun dp(v: Int) = Ui.dp(this, v.toFloat())
    private fun cor(id: Int) = Ui.cor(this, id)
    private val emPip get() = Build.VERSION.SDK_INT >= 24 && isInPictureInPictureMode
    private val paisagem get() = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.BLACK
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_FULL_USER
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 3)

        raiz = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(cor(R.color.mp_fundo)) }

        // ---- vídeo
        areaVideo = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        topo = LinearLayout(this)
        vista = PlayerView(this).apply {
            setShowBuffering(PlayerView.SHOW_BUFFERING_ALWAYS)
            setShowSubtitleButton(true)
            setShowNextButton(true)
            setShowPreviousButton(true)
            // repetir: desligado → este vídeo → o capítulo inteiro
            setRepeatToggleModes(androidx.media3.common.util.RepeatModeUtil.REPEAT_TOGGLE_MODE_ONE or
                androidx.media3.common.util.RepeatModeUtil.REPEAT_TOGGLE_MODE_ALL)
            controllerShowTimeoutMs = 3500
            keepScreenOn = true
            setFullscreenButtonClickListener { cheia ->
                orientar(if (cheia) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT)
            }
            setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { v ->
                topo.animate().alpha(if (v == View.VISIBLE) 1f else 0f).setDuration(200).start()
                topo.isClickable = v == View.VISIBLE
            })
        }
        areaVideo.addView(vista, FrameLayout.LayoutParams(-1, -1))
        barraVermelha(vista)

        topo.apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(4), dp(8), dp(20))
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Color.parseColor("#99000000"), Color.TRANSPARENT))
        }
        fun botao(icone: Int, desc: String, acao: () -> Unit) = ImageButton(this).apply {
            setImageResource(icone)
            imageTintList = ColorStateList.valueOf(Color.WHITE)
            background = fundoToque(true)
            contentDescription = desc
            setOnClickListener { acao() }
        }
        topo.addView(botao(R.drawable.ms_voltar, "Voltar") { voltar() }, LinearLayout.LayoutParams(dp(44), dp(44)))
        textosTopo = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(6), 0, dp(6), 0) }
        titulo = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 16f; setTypeface(typeface, Typeface.BOLD)
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        }
        sub = TextView(this).apply {
            setTextColor(Color.parseColor("#CCFFFFFF")); textSize = 12.5f
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        }
        textosTopo.addView(titulo); textosTopo.addView(sub)
        topo.addView(textosTopo, LinearLayout.LayoutParams(0, -2, 1f))
        concluida = TextView(this).apply {
            textSize = 13f; setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER_VERTICAL
            compoundDrawablePadding = dp(6)
            setPadding(dp(12), 0, dp(14), 0)
            setOnClickListener { alternarConcluida() }
        }
        chipQualidade = TextView(this).apply {
            textSize = 12.5f; setTypeface(typeface, Typeface.BOLD); setTextColor(Color.WHITE)
            gravity = Gravity.CENTER; minWidth = dp(44)
            setPadding(dp(12), 0, dp(12), 0)
            background = Ui.fundo(Color.parseColor("#33FFFFFF"), dp(18).toFloat())
            setOnClickListener { escolherQualidade() }
        }
        chipVelocidade = TextView(this).apply {
            textSize = 12.5f; setTypeface(typeface, Typeface.BOLD); setTextColor(Color.WHITE)
            gravity = Gravity.CENTER; minWidth = dp(44)
            setPadding(dp(12), 0, dp(12), 0)
            background = Ui.fundo(Color.parseColor("#33FFFFFF"), dp(18).toFloat())
            contentDescription = "Velocidade"
            setOnClickListener { escolherVelocidade() }
        }
        // todos os botões do topo com a mesma altura, alinhados
        val ALT = dp(36)
        topo.addView(chipVelocidade, LinearLayout.LayoutParams(-2, ALT).apply { rightMargin = dp(8) })
        topo.addView(chipQualidade, LinearLayout.LayoutParams(-2, ALT).apply { rightMargin = dp(8) })
        // timer de suspensão: lua branca (anel do tempo que esvazia e estrelas que piscam) + tempo restante.
        // Tocar: escolher; segurar: +15 min (ou liga 15 min)
        chipTimer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(9), 0, dp(9), 0); minimumWidth = dp(44)
            background = Ui.fundo(Color.parseColor("#33FFFFFF"), dp(18).toFloat())
            contentDescription = "Timer de suspensão. Toque para escolher; segure para mais 15 minutos"
            setOnClickListener { escolherTimer() }
            setOnLongClickListener {
                val sv = PlaylistService.instancia ?: run { Ui.aviso(this@PlaylistPlayerActivity, "Comece a tocar uma aula primeiro"); return@setOnLongClickListener true }
                performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                val tinha = sv.timerRestante() != null && !sv.timerFimDaAula
                sv.estenderTimer(15)
                Ui.aviso(this@PlaylistPlayerActivity, if (tinha) "Mais 15 minutos no timer" else "A aula pausa em 15 minutos")
                atualizarTimer(); true
            }
        }
        luaTimer = IconeLua(this)
        chipTimer.addView(luaTimer, LinearLayout.LayoutParams(dp(26), dp(26)))
        textoTimer = TextView(this).apply {
            textSize = 12.5f; setTypeface(typeface, Typeface.BOLD); setTextColor(Color.WHITE)
            setPadding(dp(2), 0, dp(6), 0); visibility = View.GONE
            fontFeatureSettings = "tnum"   // números de largura igual: o chip não "dança" a cada segundo
        }
        chipTimer.addView(textoTimer, LinearLayout.LayoutParams(-2, -2))
        topo.addView(chipTimer, LinearLayout.LayoutParams(-2, ALT).apply { rightMargin = dp(8) })
        // travar: cadeado branco num círculo como os outros botões; ao tocar, a alça desce e fecha, e então trava
        cadeadoTopo = IconeCadeado(this)
        botaoTravar = FrameLayout(this).apply {
            background = Ui.fundo(Color.parseColor("#33FFFFFF"), dp(18).toFloat())
            foreground = android.graphics.drawable.RippleDrawable(ColorStateList.valueOf(Color.parseColor("#40FFFFFF")), null,
                Ui.fundo(Color.WHITE, dp(18).toFloat()))
            contentDescription = "Travar a tela (ignora toques)"
            isClickable = true; isFocusable = true
            addView(cadeadoTopo, FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
            setOnClickListener {
                if (travado) return@setOnClickListener
                performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                cadeadoTopo.balancar { travar() }
            }
        }
        topo.addView(botaoTravar, LinearLayout.LayoutParams(dp(44), ALT).apply { rightMargin = dp(8) })
        topo.addView(concluida, LinearLayout.LayoutParams(-2, ALT))
        botaoListaTopo = botao(R.drawable.ms_playlist, "Lista de vídeos") { mostrarLista() }
        topo.addView(botaoListaTopo, LinearLayout.LayoutParams(dp(44), dp(44)).apply { leftMargin = dp(6) })
        areaVideo.addView(topo, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
        montarErro()
        montarASeguir()
        montarToquesDuplos()
        montarTrava()
        raiz.addView(areaVideo, LinearLayout.LayoutParams(-1, 0))

        // ---- painel de baixo (retrato): título, concluir e a lista
        val conteudo = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(14), 0, dp(24)) }
        pTitulo = TextView(this).apply {
            setTextColor(cor(R.color.mp_texto)); textSize = 19f; Ui.titulo(this)
            setPadding(dp(18), 0, dp(18), dp(4))
        }
        pSub = TextView(this).apply { setTextColor(cor(R.color.mp_texto2)); textSize = 13.5f; setPadding(dp(18), 0, dp(18), 0) }
        conteudo.addView(pTitulo); conteudo.addView(pSub)
        // ações: todas à vista, num cartão de vidro do tema; ícone grande num círculo e nome curto
        val acoes = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(6), dp(14), dp(6), dp(12))
            background = Ui.cartao(this@PlaylistPlayerActivity, 26f)
            elevation = dp(2).toFloat()
            outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
        }
        fun acao(icone: Int, nome: String, f: () -> Unit): Acao {
            val i = ImageView(this).apply { setImageResource(icone); imageTintList = ColorStateList.valueOf(cor(R.color.mp_icone)) }
            val r = TextView(this).apply {
                text = nome; textSize = 12.5f; gravity = Gravity.CENTER
                setTextColor(cor(R.color.mp_texto2)); maxLines = 1
                // todos os nomes no mesmo tamanho; se um maior ("Auto 1080p") não couber, todos encolhem juntos
                addOnLayoutChangeListener { _, l, _, r2, _, ol, _, or2, _ -> if (r2 - l != or2 - ol) post { igualarRotulos() } }
            }
            rotulosAcoes += r
            val cx = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(1), dp(2), dp(1), dp(2))
                isClickable = true
                contentDescription = nome
                setOnClickListener { f() }
            }
            // ícone num círculo: suave quando desligado, preenchido na cor do tema quando ligado
            val circulo = FrameLayout(this).apply {
                background = Ui.fundo(circuloInativo(), dp(23).toFloat())
                foreground = android.graphics.drawable.RippleDrawable(
                    ColorStateList.valueOf((cor(R.color.mp_destaque) and 0x00FFFFFF) or 0x33000000), null,
                    Ui.fundo(Color.WHITE, dp(23).toFloat()))
            }
            circulo.addView(i, FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
            cx.addView(circulo, LinearLayout.LayoutParams(dp(46), dp(46)))
            cx.addView(r, LinearLayout.LayoutParams(-1, dp(20)).apply { topMargin = dp(7) })
            // toque: o círculo afunda de leve e volta
            cx.setOnTouchListener { _, ev ->
                when (ev.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> {
                        circulo.animate().scaleX(0.9f).scaleY(0.9f).setDuration(90).start()
                        circulo.foreground?.setHotspot(circulo.width / 2f, circulo.height / 2f); circulo.isPressed = true
                    }
                    android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                        circulo.animate().scaleX(1f).scaleY(1f).setDuration(160).setInterpolator(android.view.animation.OvershootInterpolator(2.5f)).start()
                        circulo.isPressed = false
                    }
                }
                false
            }
            acoes.addView(cx, LinearLayout.LayoutParams(0, -2, 1f))
            return Acao(cx, i, r)
        }
        pConcluir = acao(R.drawable.ms_check, "Concluir") { alternarConcluida() }
        pVelocidade = acao(R.drawable.ms_velocidade, "1x") { escolherVelocidade() }
        pQualidade = acao(R.drawable.ms_qualidade, "Qualidade") { escolherQualidade() }
        pTimer = acao(R.drawable.ms_timer, "Timer") { escolherTimer() }
        pBaixar = acao(R.drawable.ms_baixar, "Baixar") { baixarEste() }
        pFlutuar = acao(R.drawable.ms_flutuar, "Flutuante") { alternarFlutuar() }
        pintarFlutuar()
        conteudo.addView(acoes, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(12), dp(14), dp(12), dp(2)) })
        avisoNotif = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = Ui.fundo(cor(R.color.mp_alerta_suave), dp(14).toFloat())
            setPadding(dp(14), dp(10), dp(8), dp(10))
            visibility = View.GONE
        }
        avisoNotif.addView(Ui.texto(this, "As notificações do app estão desligadas: os controles não aparecem na barra.", 13f, R.color.mp_texto),
            LinearLayout.LayoutParams(0, -2, 1f))
        avisoNotif.addView(MaterialButton(this, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
            text = "Ativar"; isAllCaps = false
            setOnClickListener {
                // Android 8+: direto nas notificações do app; antes disso, na página do app
                val i = if (Build.VERSION.SDK_INT >= 26) Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                    else Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
                runCatching { startActivity(i) }.onFailure { Ui.aviso(this@PlaylistPlayerActivity, "Abra Configurações › Apps › Meu Player › Notificações") }
            }
        })
        conteudo.addView(avisoNotif, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(14), dp(10), dp(14), 0) })
        listaInline = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(10), 0, 0) }
        conteudo.addView(listaInline)
        painel = ScrollView(this).apply { addView(conteudo); isFillViewport = true }
        raiz.addView(painel, LinearLayout.LayoutParams(-1, 0, 1f))

        ViewCompat.setOnApplyWindowInsetsListener(raiz) { _, ins ->
            val b = ins.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            insetTopo = b.top; insetBase = b.bottom
            aplicarLayout(); ins
        }
        // moldura: o conteúdo e, por cima, a alça do menu (só com a tela em pé, abaixo do vídeo)
        moldura = FrameLayout(this)
        moldura.addView(raiz, FrameLayout.LayoutParams(-1, -1))
        setContentView(moldura)
        montarAtalhosLista(moldura)
        // voltar em tela cheia: sai da tela cheia; em retrato: fecha
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = voltar()
        })
        // depois do "voltar" do player: com o menu aberto, voltar só fecha o menu
        barra = BarraNavegacao(this, moldura, R.id.nav_playlists, soAlca = true, principal = false,
            limiteTopo = { areaVideo.bottom + dp(12) })
        aplicarLayout()
    }

    private fun fundoToque(redondo: Boolean) = TypedValue().let { tv ->
        theme.resolveAttribute(if (redondo) android.R.attr.selectableItemBackgroundBorderless else android.R.attr.selectableItemBackground, tv, true)
        getDrawable(tv.resourceId)
    }

    private fun voltar() {
        if (travado) { mostrarCadeado(); return }
        if (paisagem && !emPip) orientar(ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT) else finish()
    }


    /** Retrato: vídeo em cima e lista embaixo. Paisagem ou janela flutuante: só o vídeo. */
    private fun aplicarLayout() {
        if (!::raiz.isInitialized) return
        val cheia = paisagem || emPip
        val ctl = WindowInsetsControllerCompat(window, window.decorView)
        if (cheia) {
            ctl.hide(WindowInsetsCompat.Type.systemBars())
            ctl.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        } else {
            ctl.show(WindowInsetsCompat.Type.systemBars())
            ctl.isAppearanceLightStatusBars = false
        }
        raiz.setPadding(0, if (cheia) 0 else insetTopo, 0, 0)
        val largura = resources.displayMetrics.widthPixels
        areaVideo.layoutParams = (areaVideo.layoutParams as LinearLayout.LayoutParams).apply {
            if (cheia) { height = 0; weight = 1f } else { height = largura * 9 / 16; weight = 0f }
        }
        painel.visibility = if (cheia) View.GONE else View.VISIBLE
        painel.setPadding(0, 0, 0, insetBase)
        painel.post { atualizarAtalhos() }
        // em retrato o título fica no painel; no vídeo, só voltar
        textosTopo.visibility = if (cheia) View.VISIBLE else View.INVISIBLE
        concluida.visibility = if (cheia) View.VISIBLE else View.GONE
        chipQualidade.visibility = if (cheia) View.VISIBLE else View.GONE
        chipTimer.visibility = if (cheia) View.VISIBLE else View.GONE
        chipVelocidade.visibility = if (cheia) View.VISIBLE else View.GONE
        botaoTravar.visibility = if (cheia) View.VISIBLE else View.GONE
        // trava da tela cheia: virou para retrato ou janela flutuante, destrava.
        // trava feita em pé (botão de topo): só a janela flutuante destrava
        if (travado && (emPip || (!travaRetrato && !cheia))) destravarDeVez()
        // a lista sumiu (tela cheia ou janela flutuante): o segurar do botão de topo para
        if (cheia && ::atalhoTopo.isInitialized) atalhoTopo.cancelar()
        botaoListaTopo.visibility = if (cheia) View.VISIBLE else View.GONE
        topo.visibility = if (emPip || travado) View.GONE else View.VISIBLE
        vista.useController = !emPip && !travado
        vista.setFullscreenButtonState(paisagem)
        if (emPip) erroPainel.visibility = View.GONE
        // alça do menu: só com a tela em pé (some na tela cheia, na janela flutuante e travada)
        barra?.bloqueada = cheia || travado
        raiz.requestLayout()
        raiz.post { barra?.reposicionar() }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        aplicarLayout()
    }

    override fun onPictureInPictureModeChanged(pip: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(pip, newConfig)
        PlaylistService.telaAtiva = !pip && lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)
        if (pip) esconderASeguir()
        // fechou a janela flutuante (no X): pausa; os controles seguem na notificação
        if (!pip && !lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) controle?.pause()
        aplicarLayout()
    }

    // ---- janela flutuante (minimizar)
    private fun parametrosPip(): PictureInPictureParams? {
        if (Build.VERSION.SDK_INT < 26) return null
        val b = PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9))
        if (Build.VERSION.SDK_INT >= 31) b.setAutoEnterEnabled(controle?.isPlaying == true && flutuarAoSair()).setSeamlessResizeEnabled(true)
        return b.build()
    }

    private fun atualizarPip() {
        if (Build.VERSION.SDK_INT >= 26) runCatching { parametrosPip()?.let { setPictureInPictureParams(it) } }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // Android 12+ entra sozinho (auto-enter); antes disso, entra aqui
        if (Build.VERSION.SDK_INT in 26..30 && controle?.isPlaying == true && flutuarAoSair()) runCatching { parametrosPip()?.let { enterPictureInPictureMode(it) } }
    }

    override fun onStart() {
        super.onStart()
        // serviço iniciado (não só ligado): a aula continua ao sair da tela, com controles na notificação
        runCatching { startService(Intent(this, PlaylistService::class.java)) }
        avisoNotif.visibility = if (NotificationManagerCompat.from(this).areNotificationsEnabled()) View.GONE else View.VISIBLE
        atualizarQualidade()
        vista.removeCallbacks(relogio)
        vista.post(relogio)
        val token = SessionToken(this, ComponentName(this, PlaylistService::class.java))
        val f = MediaController.Builder(this, token).buildAsync()
        futuro = f
        f.addListener({
            // a tela saiu (onStop) antes de a conexão terminar: este controle já foi liberado
            if (futuro !== f || isDestroyed) return@addListener
            val c = runCatching { f.get() }.getOrNull() ?: return@addListener
            controle = c
            vista.player = c
            PlaylistService.telaAtiva = !emPip
            atualizarVelocidade()
            c.addListener(object : Player.Listener {
                override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                    if (playWhenReady) { esconderASeguir(); return }
                    if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) fimDoVideo()
                    atualizarTopo()
                }
                override fun onPlaybackParametersChanged(p: androidx.media3.common.PlaybackParameters) {
                    // mudou pela engrenagem do vídeo também: guarda para as próximas aulas
                    // (no curso, se ele tem velocidade própria; o 2x de segurar o dedo não conta)
                    if (!segurando2x) Velocidade.salvar(this@PlaylistPlayerActivity, PlaylistAtual.slug, p.speed)
                    atualizarVelocidade()
                }
                override fun onRepeatModeChanged(modo: Int) {
                    Ui.aviso(this@PlaylistPlayerActivity, when (modo) {
                        Player.REPEAT_MODE_ONE -> "Repetir: este vídeo"
                        Player.REPEAT_MODE_ALL -> "Repetir: o capítulo inteiro"
                        else -> "Repetição desligada"
                    })
                }
                override fun onPositionDiscontinuity(a: Player.PositionInfo, b: Player.PositionInfo, reason: Int) {
                    // voltou o vídeo (ou pulou) durante a contagem: cancela o "A seguir"
                    if (reason == Player.DISCONTINUITY_REASON_SEEK) esconderASeguir()
                }
                override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
                    esconderASeguir()
                    erroPainel.visibility = View.GONE
                    // a lista é refeita um pouco depois, para não pesar justo na troca de vídeo
                    adiarLista = true
                    atualizarTopo()
                    adiarLista = false
                    vista.removeCallbacks(refazerLista)
                    vista.postDelayed(refazerLista, 900)
                }
                override fun onPlaybackStateChanged(state: Int) {
                    if (state == Player.STATE_READY) erroPainel.visibility = View.GONE
                    // último vídeo terminado (o player pode ir direto para "fim")
                    if (state == Player.STATE_ENDED && !emPip && aSeguir.visibility != View.VISIBLE) {
                        listaMontadaPara = -1
                        mostrarFimDoCapitulo()
                    }
                    atualizarTopo()
                }
                override fun onIsPlayingChanged(isPlaying: Boolean) = atualizarPip()
                // resolução que está tocando de verdade (aparece no botão de qualidade)
                override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) = atualizarQualidade()
                override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                    if (perguntarOriginalPcloud()) return
                    // pCloud trocando de caminho (versão pronta ⇄ em partes): o serviço já continua sozinho
                    if (generateSequence(error as Throwable) { it.cause }.take(8).any { c ->
                            c is PcloudCurso.TrocarParaPartes || c is PcloudCurso.TrocarParaArquivo ||
                                (c.message ?: "").let { m -> m.startsWith("pCloud: sem versão pronta") || m.startsWith("pCloud: conversão em partes") }
                        }) return
                    var causa: Throwable? = error.cause
                    val partes = mutableListOf(error.errorCodeName)
                    while (causa != null && partes.size < 4) { causa.message?.let { partes += it.take(160) }; causa = causa.cause }
                    val volta = error.errorCode in 2000..2999 || error.errorCode in 1000..1004 || error.errorCode == 3001 || error.errorCode == 3002
                    erroTxt.text = partes.joinToString("\n") + if (volta) "\n\nTentando continuar sozinho…" else ""
                    if (!emPip) erroPainel.visibility = View.VISIBLE
                    vista.showController()
                }
            })
            if (intent.getBooleanExtra("iniciar", false) && PlaylistAtual.itens.isNotEmpty()) {
                intent.removeExtra("iniciar")
                c.setMediaItems(PlaylistAtual.itens.values.toList(), intent.getIntExtra("indice", 0), intent.getLongExtra("posicao", 0))
                aplicarVelocidadeDoCurso(c)
                c.prepare()
                if (!intent.getBooleanExtra("pausado", false)) c.play()
            } else if (c.mediaItemCount == 0) {
                // voltou depois de um tempo com a aula pausada: o Android encerrou o player em
                // segundo plano. Remonta a playlist parada no mesmo ponto, pronta para o play.
                restaurar(c)
            }
            listaMontadaPara = -1
            atualizarTopo()
            atualizarPip()
        }, MoreExecutors.directExecutor())
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val c = controle ?: return
        if (intent.getBooleanExtra("iniciar", false) && PlaylistAtual.itens.isNotEmpty()) {
            intent.removeExtra("iniciar")
            c.setMediaItems(PlaylistAtual.itens.values.toList(), intent.getIntExtra("indice", 0), intent.getLongExtra("posicao", 0))
                aplicarVelocidadeDoCurso(c)
            c.prepare()
            if (!intent.getBooleanExtra("pausado", false)) c.play()
            listaMontadaPara = -1
            atualizarTopo()
        }
    }

    /** Última aula aberta neste player (para remontar a playlist se o Android encerrar o player). */
    private fun guardarUltima() {
        val id = controle?.currentMediaItem?.mediaId ?: return
        if (PlaylistAtual.slug.isBlank()) return
        getSharedPreferences("player_ultimo", MODE_PRIVATE).edit()
            .putString("slug", PlaylistAtual.slug).putString("capitulo", PlaylistAtual.chapterId)
            .putString("nome", PlaylistAtual.nomeCapitulo).putString("id", id).apply()
    }

    private var restaurando = false

    /**
     * O player voltou vazio (serviço encerrado pelo Android com a aula pausada).
     * Com a playlist ainda na memória, remonta na hora; se o app inteiro foi fechado
     * pelo sistema, recarrega o capítulo (do que já está guardado no celular). Sempre pausado.
     */
    private fun restaurar(c: MediaController) {
        if (restaurando) return
        val ult = getSharedPreferences("player_ultimo", MODE_PRIVATE)
        val idSalvo = ult.getString("id", null)
        if (PlaylistAtual.itens.isNotEmpty()) {
            val ids = PlaylistAtual.itens.keys.toList()
            val i = ids.indexOf(idSalvo).coerceAtLeast(0)
            val e = Progresso.de(this, ids[i])
            val pos = if (!e.concluido && (e.duracao == 0L || e.posicao < e.duracao * 95 / 100)) e.posicao else 0L
            c.setMediaItems(PlaylistAtual.itens.values.toList(), i, pos)
            aplicarVelocidadeDoCurso(c)
            c.prepare()
            Registro.info(this, "Player", "playlist remontada depois de o Android encerrar o player (aula pausada)")
            return
        }
        val slug = ult.getString("slug", null)
        val capId = ult.getString("capitulo", null)
        if (slug == null || capId == null) { finish(); return }
        restaurando = true
        Ui.aviso(this, "Retomando a aula de onde parou…")
        Thread {
            val r = runCatching {
                val ind = CursoApi.indice(this, slug, atualizar = false)
                val cap = ind.capitulos.firstOrNull { it.chapterId == capId } ?: throw IllegalStateException("capítulo não encontrado")
                cap to CursoApi.secoes(this, slug, cap, false) { _, _ -> }
            }
            runOnUiThread {
                restaurando = false
                if (isDestroyed) return@runOnUiThread
                r.onSuccess { (cap, secoes) ->
                    Registro.info(this, "Player", "playlist recarregada depois de o Android fechar o app (aula pausada)")
                    tocar(this, slug, cap.chapterId, ult.getString("nome", null) ?: cap.nome, secoes, idSalvo, tocarJa = false)
                }.onFailure {
                    Registro.erro(this, "Player", "não consegui remontar a playlist ao voltar", it)
                    Ui.aviso(this, "Não consegui retomar esta aula. Abra-a de novo pela lista.")
                    finish()
                }
            }
        }.start()
    }

    override fun onStop() {
        super.onStop()
        if (::pilula2x.isInitialized) cancelar2x()
        guardarUltima()
        vista.removeCallbacks(relogio)
        PlaylistService.telaAtiva = false
        // saiu durante a contagem do "A seguir": em segundo plano segue para o próximo; fechando, só cancela
        if (contagem != null) {
            val c = controle
            esconderASeguir()
            if (!isFinishing && c != null && c.hasNextMediaItem()) { c.seekToNextMediaItem(); c.play() }
        }
        // saiu do player com a aula pausada: encerra o serviço (a posição já está salva)
        if (isFinishing) Despertar.ativo = false
        if (isFinishing && controle?.isPlaying != true) runCatching { stopService(Intent(this, PlaylistService::class.java)) }
        vista.player = null
        futuro?.let { MediaController.releaseFuture(it) }
        futuro = null
        controle = null
    }

    // ------------------------------------------------------------ "A seguir"

    private fun montarASeguir() {
        aSeguir = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#C8000000"))
            visibility = View.GONE
            isClickable = true   // não deixa o toque passar para o player
        }
        val caixa = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(10))
        }
        aSeguirRotulo = TextView(this).apply {
            textSize = 13f; setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.parseColor("#B3FFFFFF"))
        }
        caixa.addView(aSeguirRotulo)
        val linha = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(6))
            background = fundoToque(false)
            setOnClickListener { acaoASeguir() }
        }
        val anel = FrameLayout(this)
        aSeguirAnel = com.google.android.material.progressindicator.CircularProgressIndicator(this).apply {
            isIndeterminate = false; max = 1000; progress = 0
            indicatorSize = dp(58); trackThickness = dp(4)
            setIndicatorColor(Color.WHITE); trackColor = Color.parseColor("#40FFFFFF")
        }
        anel.addView(aSeguirAnel, FrameLayout.LayoutParams(dp(58), dp(58), Gravity.CENTER))
        aSeguirIcone = ImageView(this).apply {
            imageTintList = ColorStateList.valueOf(Color.WHITE)
        }
        anel.addView(aSeguirIcone, FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER))
        linha.addView(anel, LinearLayout.LayoutParams(dp(58), dp(58)))
        val textos = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, 0, 0) }
        aSeguirTitulo = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 16f; setTypeface(typeface, Typeface.BOLD)
            maxLines = 2; ellipsize = TextUtils.TruncateAt.END
        }
        aSeguirSub = TextView(this).apply {
            setTextColor(Color.parseColor("#B3FFFFFF")); textSize = 12.5f
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPadding(0, dp(2), 0, 0)
        }
        textos.addView(aSeguirTitulo); textos.addView(aSeguirSub)
        linha.addView(textos, LinearLayout.LayoutParams(0, -2, 1f))
        caixa.addView(linha)
        val botoes = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END }
        fun botao(acao: () -> Unit) = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 14f; setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(14), dp(9), dp(14), dp(9))
            background = Ui.fundo(Color.parseColor("#33FFFFFF"), dp(18).toFloat())
            setOnClickListener { acao() }
        }
        aSeguirCancelar = botao { cancelarASeguir() }
        aSeguirAcao = botao { acaoASeguir() }
        botoes.addView(aSeguirCancelar)
        botoes.addView(aSeguirAcao, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8) })
        caixa.addView(botoes)
        aSeguir.addView(caixa, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER).apply { setMargins(dp(8), 0, dp(8), 0) })
        areaVideo.addView(aSeguir, FrameLayout.LayoutParams(-1, -1))
    }

    /** O vídeo terminou (o player pausou no fim): mostra o próximo ou o fim do capítulo. */
    private fun fimDoVideo() {
        val c = controle ?: return
        // o timer "fim desta aula" pediu para parar aqui
        if (PlaylistService.parouPeloTimer) {
            PlaylistService.parouPeloTimer = false
            Ui.aviso(this, "Timer: aula pausada no fim do vídeo")
            return
        }
        // na janela flutuante (ou repetindo o vídeo), quem decide é o serviço
        if (emPip || c.repeatMode == Player.REPEAT_MODE_ONE) return
        listaMontadaPara = -1
        atualizarTopo()
        if (!c.hasNextMediaItem()) { mostrarFimDoCapitulo(); return }
        val prox = c.getMediaItemAt(c.nextMediaItemIndex)
        val secao = PlaylistAtual.secaoDe[prox.mediaId] ?: ""
        fimDoCapitulo = false
        aSeguirRotulo.text = "A seguir"
        aSeguirTitulo.text = prox.mediaMetadata.title ?: "Próximo vídeo"
        aSeguirSub.text = listOfNotNull(secao.ifBlank { null }, "${c.nextMediaItemIndex + 1} de ${c.mediaItemCount}").joinToString("  ·  ")
        aSeguirIcone.setImageResource(R.drawable.ms_play)
        aSeguirAnel.visibility = View.VISIBLE
        aSeguirAcao.text = "Assistir agora"
        aSeguirCancelar.text = "Cancelar"
        exibirASeguir()
        contagem?.cancel()
        contagem = android.animation.ValueAnimator.ofInt(0, 1000).apply {
            duration = 5000
            interpolator = android.view.animation.LinearInterpolator()
            addUpdateListener { aSeguirAnel.progress = it.animatedValue as Int }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                private var cancelada = false
                override fun onAnimationCancel(a: android.animation.Animator) { cancelada = true }
                override fun onAnimationEnd(a: android.animation.Animator) { if (!cancelada) acaoASeguir() }
            })
            start()
        }
    }

    private fun mostrarFimDoCapitulo() {
        val c = controle ?: return
        val ids = (0 until c.mediaItemCount).map { c.getMediaItemAt(it).mediaId }
        val feitos = ids.count { Progresso.de(this, it).concluido }
        fimDoCapitulo = true
        aSeguirRotulo.text = "Fim do capítulo"
        aSeguirTitulo.text = PlaylistAtual.nomeCapitulo.ifBlank { "Capítulo concluído" }
        aSeguirSub.text = "$feitos de ${ids.size} vídeos concluídos"
        aSeguirIcone.setImageResource(R.drawable.ms_check)
        aSeguirAnel.progress = 1000
        aSeguirAcao.text = "Voltar ao capítulo"
        aSeguirCancelar.text = "Rever do início"
        exibirASeguir()
    }

    private fun exibirASeguir() {
        vista.hideController()
        vista.useController = false
        topo.animate().alpha(0f).setDuration(150).start()
        aSeguir.alpha = 0f
        aSeguir.visibility = View.VISIBLE
        aSeguir.animate().alpha(1f).setDuration(220).start()
    }

    /** Toque principal: assistir o próximo agora, ou voltar ao capítulo no fim. */
    private fun acaoASeguir() {
        val c = controle
        val fim = fimDoCapitulo
        esconderASeguir()
        if (fim) { finish(); return }
        if (c != null && c.hasNextMediaItem()) { c.seekToNextMediaItem(); c.play() }
    }

    /** "Cancelar" (fica pausado no fim) ou, no fim do capítulo, "Rever do início". */
    private fun cancelarASeguir() {
        val fim = fimDoCapitulo
        PlaylistService.aSeguirCancelado = true
        esconderASeguir()
        val c = controle ?: return
        if (fim) { c.seekTo(0, 0); c.play() } else vista.showController()
    }

    private fun esconderASeguir() {
        contagem?.cancel()
        contagem = null
        fimDoCapitulo = false
        if (!::aSeguir.isInitialized || aSeguir.visibility != View.VISIBLE) return
        aSeguir.visibility = View.GONE
        vista.useController = !emPip && !travado
        if (!emPip) topo.animate().alpha(1f).setDuration(150).start()
    }

    private fun montarErro() {
        erroPainel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(20), dp(16), dp(20), dp(12))
            // opaco e acima dos controles do vídeo: antes os botões apareciam por trás do texto
            background = Ui.fundo(Color.parseColor("#FA1B2129"), dp(18).toFloat(), dp(1), 0x26FFFFFF)
            elevation = dp(10).toFloat()
            visibility = View.GONE
        }
        erroPainel.addView(TextView(this).apply {
            text = "Não consegui tocar este vídeo"
            setTextColor(Color.WHITE); textSize = 15f; setTypeface(typeface, Typeface.BOLD); gravity = Gravity.CENTER
        })
        erroTxt = TextView(this).apply {
            setTextColor(Color.parseColor("#CCFFFFFF")); textSize = 12f; gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(10)); maxLines = 4; ellipsize = TextUtils.TruncateAt.END
        }
        erroPainel.addView(erroTxt)
        val acoes = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        fun acao(txt: String, principal: Boolean = false, f: () -> Unit) = TextView(this).apply {
            // "Tentar de novo" em destaque (branco); os outros, discretos
            text = txt; setTextColor(if (principal) Color.parseColor("#14181F") else Color.WHITE); textSize = 13.5f; setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(14), dp(9), dp(14), dp(9))
            background = Ui.fundo(if (principal) Color.WHITE else Color.parseColor("#2EFFFFFF"), dp(18).toFloat())
            isClickable = true
            setOnClickListener { f() }
        }
        acoes.addView(acao("Tentar de novo", principal = true) { erroPainel.visibility = View.GONE; controle?.run { prepare(); play() } })
        acoes.addView(acao("Copiar detalhes") {
            getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(
                android.content.ClipData.newPlainText("Erro", "Meu Player ${versaoApp(this)}\n${erroTxt.text}\n${controle?.currentMediaItem?.localConfiguration?.uri}"))
            Ui.aviso(this, "Detalhes copiados")
        }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8) })
        acoes.addView(acao("Pular") {
            erroPainel.visibility = View.GONE
            controle?.run { if (hasNextMediaItem()) { seekToNextMediaItem(); prepare(); play() } }
        }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8) })
        erroPainel.addView(acoes)
        areaVideo.addView(erroPainel, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER).apply { setMargins(dp(16), 0, dp(16), 0) })
    }

    private fun atualizarTopo() {
        val c = controle ?: return
        val item = c.currentMediaItem ?: return
        val n = c.mediaItemCount
        val secao = PlaylistAtual.secaoDe[item.mediaId] ?: item.mediaMetadata.artist?.toString().orEmpty()
        titulo.text = item.mediaMetadata.title ?: ""
        sub.text = listOfNotNull(secao.ifBlank { null }, if (n > 0) "${c.currentMediaItemIndex + 1} de $n" else null).joinToString("  ·  ")
        pTitulo.text = item.mediaMetadata.title ?: ""
        if (Vk.eh(PlaylistAtual.slug) && pTitulo.compoundDrawablesRelative[2] == null) {
            // VK: tocar no nome renomeia o vídeo (os envios vêm como "Aula 01", "Aula 02"…)
            pTitulo.setCompoundDrawablesRelative(null, null, androidx.core.content.ContextCompat.getDrawable(this, R.drawable.ms_editar)?.mutate()?.apply {
                setBounds(0, 0, dp(18), dp(18)); setTint(cor(R.color.mp_texto2))
            }, null)
            pTitulo.compoundDrawablePadding = dp(8)
            pTitulo.background = fundoToque(false)
            pTitulo.contentDescription = "Renomear este vídeo"
            pTitulo.setOnClickListener { controle?.let { renomearVideo(it.currentMediaItemIndex, null) } }
        }
        pSub.text = listOfNotNull(PlaylistAtual.nomeCapitulo.ifBlank { null }, secao.ifBlank { null },
            if (n > 0) "${c.currentMediaItemIndex + 1} de $n" else null).joinToString("  ·  ")
        // logotipo do site do curso antes do nome do capítulo
        if (PlaylistAtual.slug.isNotBlank() && pSub.compoundDrawablesRelative[0] == null) {
            pSub.setCompoundDrawablesRelative(Plataforma.logoTexto(this, PlaylistAtual.slug, 24), null, null, null)
            pSub.compoundDrawablePadding = dp(10)
            pSub.gravity = Gravity.CENTER_VERTICAL
        }
        val ok = Progresso.de(this, item.mediaId).concluido
        concluida.text = if (ok) "Concluída" else "Concluir"
        concluida.setTextColor(if (ok) Color.parseColor("#04101F") else Color.WHITE)
        concluida.background = Ui.fundo(if (ok) Color.parseColor("#5BD08A") else Color.parseColor("#33FFFFFF"), dp(18).toFloat())
        concluida.setCompoundDrawablesRelativeWithIntrinsicBounds(getDrawable(R.drawable.ms_check)?.apply {
            setTint(if (ok) Color.parseColor("#04101F") else Color.WHITE); setBounds(0, 0, dp(18), dp(18))
        }, null, null, null)
        pinte(pConcluir, if (ok) "Concluída" else "Concluir", if (ok) R.drawable.ms_check_circulo else R.drawable.ms_check, ok, R.color.mp_ok)
        atualizarVelocidade()
        atualizarBaixar()
        atualizarQualidade()
        if (listaMontadaPara != c.currentMediaItemIndex && !adiarLista) montarListaInline()
    }

    /** Pinta uma ação: ativa fica na cor de destaque (ou na [corAtiva]). */
    private fun pinte(a: Acao, texto: String, icone: Int, ativa: Boolean, corAtiva: Int = R.color.mp_destaque) {
        a.rotulo.text = texto
        a.rotulo.post { igualarRotulos() }
        a.icone.setImageResource(icone)
        // tema com cor própria para "ligado" (Constância): círculo no limão forte, ícone preto
        val forte = App.brilho.ativo
        if (forte != null && ativa && corAtiva != R.color.mp_erro) {
            a.icone.imageTintList = ColorStateList.valueOf(App.brilho.sobreAtivo ?: cor(R.color.mp_texto))
            a.rotulo.setTextColor(cor(R.color.mp_texto))
            a.rotulo.setTypeface(Typeface.create(a.rotulo.typeface, Typeface.BOLD))
            (a.icone.parent as? View)?.background = Ui.fundo(forte, dp(23).toFloat())
            return
        }
        a.icone.imageTintList = ColorStateList.valueOf(cor(if (ativa) corAtiva else R.color.mp_icone))
        a.rotulo.setTextColor(cor(if (ativa) corAtiva else R.color.mp_texto2))
        a.rotulo.setTypeface(Typeface.create(a.rotulo.typeface, if (ativa) Typeface.BOLD else Typeface.NORMAL))
        (a.icone.parent as? View)?.background = Ui.fundo(
            if (ativa) (cor(corAtiva) and 0x00FFFFFF) or 0x38000000 else circuloInativo(), dp(23).toFloat())
    }

    /** Círculo de uma ação desligada: um véu leve da cor do tema (aparece no claro e no escuro). */
    private fun circuloInativo() = (cor(R.color.mp_destaque) and 0x00FFFFFF) or (if (App.brilho.escuro) 0x1F000000 else 0x12000000)

    // ---- velocidade (fica salva para as próximas aulas): 0,5x a 3x, de 0,05 em 0,05
    private val velocidades = floatArrayOf(0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 2.25f, 2.5f, 3f)
    private val VEL_MIN = 10   // em passos de 0,05 (10 = 0,5x)
    private val VEL_MAX = 60   // 3x

    private fun nomeVelocidade(v: Float) = ControlesNotif.nomeVelocidade(v)
    private fun passos(v: Float) = Math.round(v * 20f).coerceIn(VEL_MIN, VEL_MAX)

    private fun atualizarVelocidade() {
        val v = controle?.playbackParameters?.speed ?: Velocidade.para(this, PlaylistAtual.slug)
        pinte(pVelocidade, nomeVelocidade(v), R.drawable.ms_velocidade, v != 1f)
        if (::chipVelocidade.isInitialized) {
            chipVelocidade.text = nomeVelocidade(v)
            chipVelocidade.background = Ui.fundo(Color.parseColor(if (v != 1f) "#66FFFFFF" else "#33FFFFFF"), dp(16).toFloat())
        }
    }

    /** Ao abrir uma playlist: a velocidade do curso (se ele tem a sua) ou a geral. */
    private fun aplicarVelocidadeDoCurso(c: MediaController) {
        val v = Velocidade.para(this, PlaylistAtual.slug)
        if (kotlin.math.abs(c.playbackParameters.speed - v) > 0.001f) c.setPlaybackSpeed(v)
    }

    private fun definirVelocidade(passo: Int) {
        val v = passo.coerceIn(VEL_MIN, VEL_MAX) / 20f
        controle?.setPlaybackSpeed(v)
        Velocidade.salvar(this, PlaylistAtual.slug, v)
        atualizarVelocidade()
    }

    /**
     * Velocidade, num painel embaixo (o vídeo continua à vista): valor atual com a hora em que a
     * aula termina, −/+ 0,05 (segurando, repete), barra de 0,5x a 3x com marcas e vibração leve,
     * atalhos numa linha com a ★ favorita, e "Só neste curso". Muda na hora; fecha tocando fora.
     */
    private fun escolherVelocidade() {
        val c = controle ?: return
        var passo = passos(c.playbackParameters.speed)
        val slug = PlaylistAtual.slug
        val folha = BottomSheetDialog(this)
        val caixa = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(6), dp(18), dp(14)) }

        // linha 1: título · valor · quando termina
        val topoL = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        topoL.addView(Ui.texto(this, "Velocidade", 16f, R.color.mp_texto, true))
        val valor = Ui.texto(this, "", 24f, R.color.mp_texto, true).apply {
            setPadding(dp(14), 0, dp(8), 0)
            contentDescription = "Velocidade atual. Segure para guardar como favorita"
        }
        topoL.addView(valor)
        val fim = Ui.texto(this, "", 13f, R.color.mp_texto2).apply { gravity = Gravity.END; maxLines = 2 }
        topoL.addView(fim, LinearLayout.LayoutParams(0, -2, 1f))
        caixa.addView(topoL)

        // linha 2: −0,05  [barra com marcas]  +0,05
        val barra = com.google.android.material.slider.Slider(this).apply {
            valueFrom = VEL_MIN.toFloat(); valueTo = VEL_MAX.toFloat(); stepSize = 1f
            isTickVisible = false
            setLabelFormatter { nomeVelocidade(it / 20f) }
            contentDescription = "Velocidade"
        }
        val marcas = FrameLayout(this)
        val valoresMarca = intArrayOf(10, 20, 30, 40, 50, 60)   // 0,5x 1x 1,5x 2x 2,5x 3x
        val rotMarcas = valoresMarca.map { m ->
            Ui.texto(this, nomeVelocidade(m / 20f), 11.5f, R.color.mp_texto2).apply {
                setPadding(dp(4), dp(2), dp(4), dp(4))
                setOnClickListener { barra.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY); mudarPasso(m) { passo = it } }
            }.also { marcas.addView(it, FrameLayout.LayoutParams(-2, -2)) }
        }
        // marcas alinhadas à trilha da barra (posições calculadas depois do layout)
        fun posicionarMarcas() {
            val w = barra.width; if (w == 0) return
            val pad = barra.trackSidePadding
            rotMarcas.forEachIndexed { i, t ->
                val x = pad + (valoresMarca[i] - VEL_MIN) / (VEL_MAX - VEL_MIN).toFloat() * (w - 2 * pad)
                t.translationX = x - t.width / 2f
            }
        }
        val colBarra = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        colBarra.addView(barra, LinearLayout.LayoutParams(-1, -2))
        colBarra.addView(marcas, LinearLayout.LayoutParams(-1, -2).apply { topMargin = -dp(2) })
        barra.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> marcas.post { posicionarMarcas() } }

        val linha = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val menos = botaoAjuste("−0,05", "Diminuir 0,05") { mudarPasso(passo - 1) { passo = it } }
        val mais = botaoAjuste("+0,05", "Aumentar 0,05") { mudarPasso(passo + 1) { passo = it } }
        linha.addView(menos, LinearLayout.LayoutParams(-2, -2))
        linha.addView(colBarra, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(4), dp(6), dp(4), 0) })
        linha.addView(mais, LinearLayout.LayoutParams(-2, -2))
        caixa.addView(linha)

        // linha 3: atalhos numa linha (rola se não couber) + ★ favorita
        val atalhosL = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val atalhos = ArrayList<TextView>()
        fun chip(v: Float, fav: Boolean = false) = TextView(this).apply {
            text = (if (fav) "★ " else "") + nomeVelocidade(v); tag = v; textSize = 14f; gravity = Gravity.CENTER
            setTypeface(typeface, Typeface.BOLD); setPadding(dp(14), dp(8), dp(14), dp(8))
            contentDescription = if (fav) "Favorita, ${nomeVelocidade(v)}. Segure para tirar" else "${nomeVelocidade(v)}. Segure para guardar como favorita"
        }
        val rolagemAtalhos = android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false; addView(atalhosL)
        }
        caixa.addView(rolagemAtalhos, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        // linha 4: só neste curso
        val nomeCurso = runCatching { CursoApi.cursos(this).firstOrNull { it.first == slug }?.second }.getOrNull()?.takeIf { it.isNotBlank() && it != slug }
        val soCurso = com.google.android.material.materialswitch.MaterialSwitch(this).apply {
            text = "Só neste curso" + (nomeCurso?.let { " · ${it.take(40)}" } ?: "")
            textSize = 13.5f; setTextColor(cor(R.color.mp_texto2))
            isChecked = Velocidade.doCurso(this@PlaylistPlayerActivity, slug) != null
            isEnabled = slug.isNotBlank()
        }
        caixa.addView(soCurso, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })

        var mostrar: () -> Unit = {}
        fun montarAtalhos() {
            atalhosL.removeAllViews(); atalhos.clear()
            val fav = Velocidade.favorita(this)
            val lista = velocidades.toMutableList()
            fav?.let { f -> atalhosL.addView(chip(f, true).also { atalhos += it }) }
            lista.forEach { v -> atalhosL.addView(chip(v).also { atalhos += it }) }
            atalhos.forEach { t ->
                (t.layoutParams as? LinearLayout.LayoutParams ?: LinearLayout.LayoutParams(-2, -2)).let { lp ->
                    lp.setMargins(dp(3), dp(3), dp(3), dp(3)); t.layoutParams = lp
                }
                val v = t.tag as Float
                val ehFav = t.text.startsWith("★")
                t.setOnClickListener { mudarPasso(passos(v)) { passo = it } }
                t.setOnLongClickListener {
                    t.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                    if (ehFav) { Velocidade.definirFavorita(this, null); Ui.aviso(this, "Favorita removida") }
                    else { Velocidade.definirFavorita(this, v); Ui.aviso(this, "★ Favorita: ${nomeVelocidade(v)}") }
                    montarAtalhos(); mostrar(); true
                }
            }
        }
        montarAtalhos()

        mostrar = {
            val v = passo / 20f
            valor.text = nomeVelocidade(v)
            if (barra.value.toInt() != passo) barra.value = passo.toFloat()
            atalhos.forEach { t ->
                val sel = passos(t.tag as Float) == passo
                t.setTextColor(if (sel) cor(R.color.mp_sobre_destaque) else cor(R.color.mp_texto))
                t.background = Ui.fundo(if (sel) cor(R.color.mp_destaque) else cor(R.color.mp_superficie2), dp(16).toFloat())
            }
            // quando termina a aula nesta velocidade (e quanto ganha/perde em relação a 1x)
            val cc = controle
            val restante = cc?.let { k -> (k.duration - k.currentPosition).takeIf { k.duration > 0 && it > 0 } }
            fim.text = if (restante == null) "" else {
                val real = (restante / v).toLong()
                val hora = java.text.SimpleDateFormat("HH:mm", java.util.Locale("pt", "BR")).format(java.util.Date(System.currentTimeMillis() + real))
                val dif = ((restante - real) / 60_000L).toInt()
                "termina às $hora" + when {
                    dif >= 1 -> "\n−$dif min"
                    dif <= -1 -> "\n+${-dif} min"
                    else -> ""
                }
            }
        }
        velocidadeAoMudar = { p -> passo = p; mostrar() }
        valor.setOnLongClickListener {
            valor.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            Velocidade.definirFavorita(this, passo / 20f); Ui.aviso(this, "★ Favorita: ${nomeVelocidade(passo / 20f)}")
            montarAtalhos(); mostrar(); true
        }
        barra.addOnChangeListener { b, v, doUsuario ->
            if (!doUsuario) return@addOnChangeListener
            // vibração leve a cada 0,05; mais marcada nos valores redondos (1x, 1,25x, 1,5x…)
            val p = v.toInt()
            b.performHapticFeedback(if (p % 5 == 0) android.view.HapticFeedbackConstants.VIRTUAL_KEY else android.view.HapticFeedbackConstants.CLOCK_TICK)
            mudarPasso(p) { passo = it }
        }
        soCurso.setOnCheckedChangeListener { _, ligado ->
            val atual = passo / 20f
            Velocidade.definirNoCurso(this, slug, ligado, atual)
            if (!ligado) {
                // volta à velocidade geral
                mudarPasso(passos(Velocidade.geral(this))) { passo = it }
                Ui.aviso(this, "Este curso volta a usar a velocidade geral")
            } else Ui.aviso(this, "${nomeVelocidade(atual)} só neste curso")
        }
        mostrar()

        folha.setContentView(caixa)
        folha.behavior.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
        folha.behavior.skipCollapsed = true
        folha.setOnShowListener {
            // o vídeo continua visível: escurece pouco; em tela cheia, sem as barras do sistema
            folha.window?.setDimAmount(0.15f)
            if (paisagem) folha.window?.let { w ->
                WindowInsetsControllerCompat(w, w.decorView).apply {
                    hide(WindowInsetsCompat.Type.systemBars())
                    systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                }
            }
        }
        folha.setOnDismissListener { velocidadeAoMudar = null }
        folha.show()
    }

    /** Painel de velocidade aberto: avisa a mudança (para o painel acompanhar). */
    private var velocidadeAoMudar: ((Int) -> Unit)? = null

    private fun mudarPasso(p: Int, guardar: (Int) -> Unit) {
        val n = p.coerceIn(VEL_MIN, VEL_MAX)
        guardar(n)
        definirVelocidade(n)
        velocidadeAoMudar?.invoke(n)
    }

    /** Botão de ajuste fino: um toque muda 0,05; segurando, repete (cada vez mais rápido). */
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun botaoAjuste(txt: String, desc: String, passo: () -> Unit) =
        MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = txt; textSize = 14f; isAllCaps = false; contentDescription = desc
            minWidth = 0; minimumWidth = 0; setPadding(dp(12), 0, dp(12), 0)
            var repetiu = 0
            val repetir = object : Runnable {
                override fun run() {
                    repetiu++; passo()
                    performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                    postDelayed(this, if (repetiu < 6) 140L else 70L)
                }
            }
            setOnClickListener { passo() }   // toque simples (e leitor de tela)
            setOnTouchListener { v, ev ->
                when (ev.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> { repetiu = 0; v.postDelayed(repetir, 420) }
                    android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                        v.removeCallbacks(repetir)
                        // se já repetiu segurando, o "clique" do fim não soma mais um
                        if (repetiu > 0) { v.isPressed = false; return@setOnTouchListener true }
                    }
                }
                false
            }
        }

    // ---- dois toques: volta/avança 10 s (toques seguidos somam: 20 s, 30 s…)
    private lateinit var bolhaEsq: TextView
    private lateinit var bolhaDir: TextView
    private var ultimoToque = 0L
    private var ultimoLado = 0
    private var pularAte = 0L
    private var ladoSoma = 0
    private var soma = 0
    private var consumindo = false
    private var ladoToque = 0
    private val esconderBolhas = Runnable {
        listOf(bolhaEsq, bolhaDir).forEach { b -> b.animate().alpha(0f).setDuration(200).withEndAction { b.visibility = View.GONE }.start() }
        soma = 0
    }

    /** -1 = terço esquerdo, 1 = terço direito, 0 = meio (o meio fica com o player). */
    private fun ladoDe(x: Float): Int {
        val w = vista.width.takeIf { it > 0 } ?: return 0
        return when { x < w * 0.38f -> -1; x > w * 0.62f -> 1; else -> 0 }
    }

    private fun montarToquesDuplos() {
        fun bolha(g: Int) = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 15f; setTypeface(typeface, Typeface.BOLD); gravity = Gravity.CENTER
            background = Ui.fundo(Color.parseColor("#66000000"), dp(40).toFloat())
            setPadding(dp(18), dp(14), dp(18), dp(14))
            visibility = View.GONE; alpha = 0f
            layoutParams = FrameLayout.LayoutParams(-2, -2, g or Gravity.CENTER_VERTICAL).apply { leftMargin = dp(48); rightMargin = dp(48) }
        }
        bolhaEsq = bolha(Gravity.START); bolhaDir = bolha(Gravity.END)
        areaVideo.addView(bolhaEsq); areaVideo.addView(bolhaDir)
        val janela = android.view.ViewConfiguration.getDoubleTapTimeout().toLong()
        pilula2x = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 14f; setTypeface(typeface, Typeface.BOLD); gravity = Gravity.CENTER
            background = Ui.fundo(Color.parseColor("#99000000"), dp(20).toFloat())
            setPadding(dp(16), dp(8), dp(16), dp(8))
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(28) }
        }
        areaVideo.addView(pilula2x)
        val folga = android.view.ViewConfiguration.get(this).scaledTouchSlop
        vista.setOnTouchListener { _, ev ->
            if (emPip || travado || controle == null) { cancelar2x(); return@setOnTouchListener false }
            when (ev.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    val agora = android.os.SystemClock.uptimeMillis()
                    ladoToque = ladoDe(ev.x)
                    // segundo toque rápido no mesmo lado, ou mais toques logo depois de pular: soma
                    consumindo = ladoToque != 0 && ((agora < pularAte && ladoToque == ladoSoma) ||
                        (agora - ultimoToque < janela && ladoToque == ultimoLado))
                    ultimoToque = agora; ultimoLado = ladoToque
                    // tela cheia, tocando: segurar o dedo acelera para 2x enquanto segurar
                    if (!consumindo && paisagem && controle?.isPlaying == true) {
                        toqueX = ev.x; toqueY = ev.y
                        vista.postDelayed(iniciar2x, android.view.ViewConfiguration.getLongPressTimeout().toLong())
                    }
                    consumindo
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    if (!segurando2x && (kotlin.math.abs(ev.x - toqueX) > folga || kotlin.math.abs(ev.y - toqueY) > folga)) vista.removeCallbacks(iniciar2x)
                    consumindo || segurando2x
                }
                android.view.MotionEvent.ACTION_UP -> {
                    vista.removeCallbacks(iniciar2x)
                    when {
                        segurando2x -> { soltar2x(); true }   // não mostra os controles ao soltar
                        consumindo -> { consumindo = false; pularPorToque(ladoToque); ultimoToque = 0L; true }
                        else -> false
                    }
                }
                android.view.MotionEvent.ACTION_CANCEL -> {
                    vista.removeCallbacks(iniciar2x)
                    val c = consumindo || segurando2x
                    if (segurando2x) soltar2x()
                    consumindo = false; c
                }
                else -> consumindo || segurando2x
            }
        }
    }

    // ---- segurar o dedo no vídeo (tela cheia): 2x enquanto segurar, como no YouTube
    private lateinit var pilula2x: TextView
    private var segurando2x = false
    private var velAntes2x = 1f
    private var toqueX = 0f
    private var toqueY = 0f
    private val iniciar2x = Runnable {
        val c = controle ?: return@Runnable
        if (travado || emPip || !c.isPlaying) return@Runnable
        velAntes2x = c.playbackParameters.speed
        // já está em 2x ou mais: acelera um pouco além (até 3x)
        val alvo = if (velAntes2x < 1.99f) 2f else minOf(3f, velAntes2x + 0.5f)
        segurando2x = true
        c.setPlaybackSpeed(alvo)
        vista.hideController()
        vista.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
        pilula2x.text = "${nomeVelocidade(alvo)}  ▶▶"
        pilula2x.visibility = View.VISIBLE
    }

    private fun soltar2x() {
        if (!segurando2x) return
        controle?.setPlaybackSpeed(velAntes2x)
        // a mudança de volta chega pelo listener depois: só então deixa de ignorar
        pilula2x.visibility = View.GONE
        pilula2x.postDelayed({ segurando2x = false }, 400)
    }

    private fun cancelar2x() {
        vista.removeCallbacks(iniciar2x)
        soltar2x()
    }

    private fun pularPorToque(lado: Int) {
        val c = controle ?: return
        val agora = android.os.SystemClock.uptimeMillis()
        if (lado != ladoSoma || agora >= pularAte) soma = 0
        ladoSoma = lado
        soma += 10
        pularAte = agora + 700
        val dur = c.duration.takeIf { it > 0 } ?: Long.MAX_VALUE
        c.seekTo((c.currentPosition + lado * 10_000L).coerceIn(0L, dur))
        vista.hideController()
        val (mostra, esconde) = if (lado < 0) bolhaEsq to bolhaDir else bolhaDir to bolhaEsq
        esconde.visibility = View.GONE; esconde.alpha = 0f
        mostra.text = if (lado < 0) "«  $soma s" else "$soma s  »"
        mostra.contentDescription = if (lado < 0) "Voltou $soma segundos" else "Avançou $soma segundos"
        mostra.visibility = View.VISIBLE
        mostra.animate().cancel(); mostra.alpha = 1f
        mostra.removeCallbacks(esconderBolhas); mostra.postDelayed(esconderBolhas, 750)
    }

    // ---- trava de toque (tela cheia): ignora toques; o cadeado aparece ao tocar e destrava
    private var travado = false
    /** A trava foi ligada com o celular em pé (pelo botão de topo): cobre a tela inteira. */
    private var travaRetrato = false
    private var orientacaoAntesDaTrava = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    private var giroTravadoAntes = false
    private lateinit var moldura: FrameLayout
    private lateinit var trava: FrameLayout
    private lateinit var cadeado: LinearLayout
    private lateinit var cadeadoMeio: IconeCadeado
    private val esconderCadeado = Runnable { cadeado.animate().alpha(0f).setDuration(200).withEndAction { cadeado.visibility = View.GONE }.start() }

    private fun montarTrava() {
        trava = FrameLayout(this).apply {
            visibility = View.GONE
            isClickable = true; isFocusable = true
            setOnClickListener { mostrarCadeado() }
            contentDescription = "Tela travada. Toque para mostrar o cadeado"
        }
        cadeadoMeio = IconeCadeado(this)
        cadeado = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = Ui.fundo(Color.parseColor("#B3000000"), dp(26).toFloat())
            setPadding(dp(12), dp(8), dp(18), dp(8))
            visibility = View.GONE; alpha = 0f
            contentDescription = "Destravar a tela"
            addView(cadeadoMeio, LinearLayout.LayoutParams(dp(34), dp(34)).apply { rightMargin = dp(8) })
            addView(TextView(this@PlaylistPlayerActivity).apply {
                text = "Toque para destravar"; textSize = 14f; setTypeface(typeface, Typeface.BOLD); setTextColor(Color.WHITE)
            })
            setOnClickListener { destravar() }
        }
        trava.addView(cadeado, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(36) })
        areaVideo.addView(trava, FrameLayout.LayoutParams(-1, -1))
    }

    private fun travar() {
        if (emPip || travado) return
        travaRetrato = !paisagem
        encaixarTrava()
        if (travaRetrato) {
            // em pé, o celular fica em pé enquanto a trava estiver ligada (girar não destrava nem deixa toque passar)
            orientacaoAntesDaTrava = requestedOrientation
            giroTravadoAntes = travada
            travada = false
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LOCKED
        }
        travado = true
        barra?.bloqueada = true
        vista.hideController()
        vista.useController = false
        topo.visibility = View.GONE
        trava.visibility = View.VISIBLE
        sobreBloqueio(true)
        if (travaRetrato) atualizarAtalhos()
        Ui.aviso(this, "Tela travada: toques ignorados · o botão do fone acende a tela")
        mostrarCadeado()
        // o cadeado do meio chega aberto e fecha com o clique
        cadeadoMeio.abertura = 1f
        cadeadoMeio.postDelayed({ if (travado) { cadeadoMeio.fechar(); cadeadoMeio.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS) } }, 120)
    }

    /**
     * Tela cheia: a trava cobre o vídeo (como sempre foi). Em pé: cobre a tela inteira
     * (vídeo, lista e botões), por cima de tudo, com o cadeado acima da barra do sistema.
     */
    private fun encaixarTrava() {
        val alvo: android.view.ViewGroup = if (travaRetrato) moldura else areaVideo
        if (trava.parent !== alvo) {
            (trava.parent as? android.view.ViewGroup)?.removeView(trava)
            alvo.addView(trava, FrameLayout.LayoutParams(-1, -1))
        } else if (travaRetrato) trava.bringToFront()
        trava.translationZ = if (travaRetrato) dp(24).toFloat() else 0f
        (cadeado.layoutParams as FrameLayout.LayoutParams).let { lp ->
            // Em pé, o cadeado fica no meio da tela: o aviso de "Tela travada" aparece embaixo e não o cobre.
            lp.gravity = if (travaRetrato) Gravity.CENTER else Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            lp.bottomMargin = if (travaRetrato) 0 else dp(36)
            cadeado.layoutParams = lp
        }
        // Sobre a lista clara, o fundo translúcido deixaria o texto de trás aparecer: em pé ele fica opaco.
        cadeado.background = Ui.fundo(Color.parseColor(if (travaRetrato) "#FF161616" else "#B3000000"), dp(26).toFloat())
        cadeado.elevation = if (travaRetrato) dp(8).toFloat() else 0f
    }

    private fun mostrarCadeado() {
        if (!travado) return
        cadeado.visibility = View.VISIBLE
        cadeado.animate().cancel(); cadeado.alpha = 1f
        cadeado.removeCallbacks(esconderCadeado); cadeado.postDelayed(esconderCadeado, 2500)
    }

    /** Com a trava ligada, o botão do fone (com a tela apagada) só acende a tela de bloqueio. */
    private fun sobreBloqueio(sim: Boolean) { Despertar.ativo = sim }

    /** A alça sobe (abre) e então destrava; tocar de novo durante a animação não repete. */
    private var abrindo = false
    private fun destravar() {
        if (!travado || abrindo) return
        abrindo = true
        cadeado.removeCallbacks(esconderCadeado)
        cadeadoMeio.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
        cadeadoMeio.abrir { abrindo = false; destravarDeVez() }
    }

    private fun destravarDeVez() {
        if (!travado) return
        travado = false
        sobreBloqueio(false)
        cadeado.removeCallbacks(esconderCadeado)
        cadeado.visibility = View.GONE
        trava.visibility = View.GONE
        if (travaRetrato) {
            travaRetrato = false
            travada = giroTravadoAntes
            requestedOrientation = orientacaoAntesDaTrava
            encaixarTrava()
        }
        barra?.bloqueada = paisagem || emPip
        if (::atalhoTopo.isInitialized) atalhoTopo.reiniciar()
        painel.post { atualizarAtalhos() }
        if (!emPip) {
            topo.visibility = View.VISIBLE
            vista.useController = !(::aSeguir.isInitialized && aSeguir.visibility == View.VISIBLE)
            if (vista.useController) vista.showController()
        }
    }

    // ---- baixar este vídeo
    private fun estadoDownload(): BaixarCapitulo.Estado? {
        val id = controle?.currentMediaItem?.mediaId ?: return null
        val v = PlaylistAtual.secoes.flatMap { it.videos }.firstOrNull { it.id == id } ?: return null
        return BaixarCapitulo.estados(this, listOf(v))[id]
    }

    private fun atualizarBaixar() {
        val e = estadoDownload()
        when (e?.situacao) {
            BaixarCapitulo.Situacao.BAIXADO -> pinte(pBaixar, "Baixado", R.drawable.ms_check_circulo, true, R.color.mp_ok)
            BaixarCapitulo.Situacao.BAIXANDO -> pinte(pBaixar, "${e.progresso}%", R.drawable.ms_baixar, true)
            BaixarCapitulo.Situacao.NA_FILA -> pinte(pBaixar, if (e?.item?.status == Downloads.AGUARDANDO_WIFI) "No Wi-Fi" else "Na fila", R.drawable.ms_baixar, true)
            BaixarCapitulo.Situacao.FALHOU -> pinte(pBaixar, "Falhou", R.drawable.ms_baixar, true, R.color.mp_erro)
            else -> pinte(pBaixar, "Baixar", R.drawable.ms_baixar, false)
        }
    }

    private fun baixarEste() {
        val id = controle?.currentMediaItem?.mediaId ?: return
        val e = estadoDownload()
        when (e?.situacao) {
            BaixarCapitulo.Situacao.BAIXADO -> { Ui.aviso(this, "Este vídeo já está no celular"); return }
            BaixarCapitulo.Situacao.NA_FILA, BaixarCapitulo.Situacao.BAIXANDO -> {
                // esperando o Wi-Fi: oferece baixar já pelos dados
                if (e?.item?.status == Downloads.AGUARDANDO_WIFI) com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                    .setTitle("Esperando o Wi-Fi")
                    .setMessage("Este vídeo baixa quando você conectar no Wi-Fi.")
                    .setPositiveButton("Agora pelos dados") { _, _ -> SoWifi.liberarAgora(this, listOfNotNull(e?.item)); atualizarBaixar() }
                    .setNegativeButton("Esperar o Wi-Fi", null).show()
                else Ui.aviso(this, "Este vídeo já está baixando")
                return
            }
            else -> {}
        }
        // nos dados móveis com "só no Wi-Fi": pergunta antes
        BaixarCapitulo.avisoDados(this)?.let {
            com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle("Baixar este vídeo")
                .setMessage("Você está nos dados móveis. O vídeo pode esperar o Wi-Fi (baixa sozinho quando conectar) ou baixar agora pelos dados.")
                .setPositiveButton("No Wi-Fi") { _, _ -> baixarEsteAgora(id, false) }
                .setNeutralButton("Agora pelos dados") { _, _ -> baixarEsteAgora(id, true) }
                .setNegativeButton("Cancelar", null).show()
            return
        }
        baixarEsteAgora(id, false)
    }

    private fun baixarEsteAgora(id: String, pelosDados: Boolean) {
        val cap = CapituloCurso(PlaylistAtual.chapterId, PlaylistAtual.nomeCapitulo, 0, emptyList(), emptySet(), emptyMap(), 0)
        val nivel = if (VkEnvio.exigeMelhor(this, PlaylistAtual.slug) || OkEnvio.exigeMelhor(this, PlaylistAtual.slug)) Qualidade.MAX else Qualidade.paraBaixar(this)
        val n = BaixarCapitulo.enfileirar(this, PlaylistAtual.slug, cap, PlaylistAtual.secoes, nivel, apenas = setOf(id), pelosDados = pelosDados)
        if (n > 0 && SoWifi.perguntar(this) && !pelosDados) { Ui.aviso(this, "Na fila: baixa quando conectar no Wi-Fi"); atualizarBaixar(); return }
        Ui.aviso(this, if (n > 0) "Baixando este vídeo (${if (nivel == Qualidade.MAX) "melhor qualidade" else Qualidade.nome(nivel).lowercase()})" else "Não consegui baixar este vídeo")
        atualizarBaixar()
    }

    private fun atualizarTimer() {
        val s = PlaylistService.instancia
        val falta = s?.timerRestante()
        val txt = when {
            s?.timerFimDaAula == true -> "Fim da aula"
            falta != null -> { val seg = (falta / 1000).toInt(); "%d:%02d".format(seg / 60, seg % 60) }
            else -> null
        }
        pinte(pTimer, txt ?: "Timer", R.drawable.ms_timer, txt != null)
        // a cada 2 s, a situação do download deste vídeo
        if (++tiques % 2 == 0) atualizarBaixar()
        // lua: anel com o que falta (por tempo: do total; fim da aula: do vídeo atual)
        val fim = s?.timerFimDaAula == true
        luaTimer.ativo = txt != null
        luaTimer.fracao = when {
            falta != null && (s?.timerDuracao ?: 0L) > 0L -> falta.toFloat() / (s?.timerDuracao ?: 1L)
            fim -> controle?.let { k -> if (k.duration > 0) 1f - k.currentPosition.toFloat() / k.duration else 1f } ?: 1f
            else -> 1f
        }
        luaTimer.ultimoMinuto = (falta != null && falta < 60_000L) ||
            (fim && controle?.let { k -> k.duration > 0 && k.duration - k.currentPosition < 60_000L } == true)
        textoTimer.text = txt.orEmpty()
        textoTimer.visibility = if (txt == null) View.GONE else View.VISIBLE
    }

    /** Timer de suspensão: pausa depois de um tempo ou no fim da aula atual. */
    private fun escolherTimer() {
        val s = PlaylistService.instancia ?: run { Ui.aviso(this, "Comece a tocar uma aula primeiro"); return }
        val ativo = s.timerFimDaAula || s.timerRestante() != null
        val opcoes = (if (ativo) listOf("Desligar o timer" to -2) else emptyList()) + listOf(
            "15 minutos" to 15, "30 minutos" to 30, "45 minutos" to 45, "1 hora" to 60, "1 hora e meia" to 90, "Fim desta aula" to -1
        )
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle("Timer de suspensão")
            .setItems(opcoes.map { it.first }.toTypedArray()) { _, i ->
                val (nome, v) = opcoes[i]
                when (v) {
                    -2 -> { s.desligarTimer(); Ui.aviso(this, "Timer desligado") }
                    -1 -> { s.definirTimer(0, fimDaAula = true); Ui.aviso(this, "A aula pausa quando este vídeo terminar") }
                    else -> { s.definirTimer(v); Ui.aviso(this, "A aula pausa em ${nome.lowercase()}") }
                }
                atualizarTimer()
            }
            .setNegativeButton("Fechar", null)
            .show()
    }

    private var perguntando = false

    /** Login no site do pCloud (libera a conversão para qualidade menor): ao voltar, toca. */
    private val entrarSitePcloud = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { r ->
        if (r.resultCode == RESULT_OK && Pcloud.temChaveSite(this)) {
            PcloudCurso.aguardandoSite = null
            Ui.aviso(this, "Pronto: o pCloud vai converter os vídeos")
            controle?.let { it.prepare(); it.play() }
        }
    }

    /** A conversão do pCloud precisa do login do site: entrar (uma vez), tocar o original ou não. */
    private fun perguntarSitePcloud(c: MediaController, id: Long): Boolean {
        if (perguntando) return true
        perguntando = true
        erroPainel.visibility = View.GONE
        val gasto = PcloudCurso.mbPorHora(id)?.let { mb ->
            if (mb >= 1024) " (cerca de %.1f GB por hora)".format(mb / 1024.0) else " (cerca de $mb MB por hora)"
        } ?: ""
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle("Qualidade menor no pCloud")
            .setMessage("Para o pCloud converter os vídeos para uma qualidade menor (e gastar menos internet), entre na sua conta no site do pCloud, aqui dentro do app. É só uma vez.\n\nSem isso, este vídeo toca na qualidade original$gasto.")
            .setPositiveButton("Entrar no pCloud") { _, _ ->
                entrarSitePcloud.launch(Intent(this, PcloudLoginActivity::class.java).putExtra("site", true))
            }
            .setNeutralButton("Tocar o original") { _, _ -> PcloudCurso.liberarOriginal(this, id, false); c.prepare(); c.play() }
            .setNegativeButton("Agora não") { _, _ -> PcloudCurso.aguardandoSite = null }
            .setOnDismissListener { perguntando = false }
            .show()
        return true
    }

    /**
     * pCloud nos dados móveis: o vídeo só existe na qualidade original (o pCloud não
     * converteu). Pergunta antes de gastar — tocar este, sempre tocar, ou não.
     */
    private fun perguntarOriginalPcloud(): Boolean {
        val c = controle ?: return false
        PcloudCurso.aguardandoSite?.let { s -> if (c.currentMediaItem?.mediaId == "pc-$s") return perguntarSitePcloud(c, s) }
        val id = PcloudCurso.aguardando ?: return false
        if (c.currentMediaItem?.mediaId != "pc-$id") return false
        if (perguntando) return true
        perguntando = true
        erroPainel.visibility = View.GONE
        val gasto = PcloudCurso.mbPorHora(id)?.let { mb ->
            if (mb >= 1024) " (cerca de %.1f GB por hora)".format(mb / 1024.0) else " (cerca de $mb MB por hora)"
        } ?: ""
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle("Só tem a qualidade original")
            .setMessage("O pCloud não conseguiu uma versão menor deste vídeo agora. Tocar na qualidade original gasta mais internet$gasto.\n\nVocê está nos dados móveis.")
            .setPositiveButton("Tocar mesmo assim") { _, _ -> PcloudCurso.liberarOriginal(this, id, false); c.prepare(); c.play() }
            .setNeutralButton("Sempre tocar") { _, _ ->
                PcloudCurso.liberarOriginal(this, id, true); c.prepare(); c.play()
                Ui.aviso(this, "Ok: vídeos só com o original tocam sem perguntar")
            }
            .setNegativeButton("Agora não") { _, _ -> PcloudCurso.aguardando = null }
            .setOnDismissListener { perguntando = false }
            .show()
        return true
    }

    private fun atualizarQualidade() {
        val vs = controle?.videoSize
        val altura = if (vs != null && vs.width > 0 && vs.height > 0) minOf(vs.width, vs.height) else 0
        val sigla = Qualidade.sigla(Qualidade.efetiva(this))
        val auto = Qualidade.modo(this) == Qualidade.AUTO
        // botão (estreito): "Auto 720p" / "720p"; sem vídeo ainda: "Auto HD" / "HD"
        pinte(pQualidade, (if (auto) "Auto " else "") + (if (altura > 0) "${altura}p" else sigla), R.drawable.ms_qualidade, !auto)
        // tela cheia: "Auto · HD · 720p"
        chipQualidade.text = (if (auto) "Auto · " else "") + sigla + if (altura > 0) " · ${altura}p" else ""
        pQualidade.caixa.contentDescription = "Qualidade: ${Qualidade.rotulo(this)}" + if (altura > 0) ", tocando em ${altura}p" else ""
    }

    /** Escolha da qualidade: automática (Wi-Fi/dados móveis), máxima, econômica ou economia máxima. */
    private fun escolherQualidade() {
        val modos = Qualidade.modos
        val nomes = Qualidade.descricoes(this)
        val rede = if (Qualidade.redeMedida(this)) "dados móveis" else "Wi-Fi"
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle("Qualidade  ·  agora: ${Qualidade.nome(Qualidade.efetiva(this)).lowercase()} ($rede)")
            .setSingleChoiceItems(nomes, modos.indexOf(Qualidade.modo(this))) { d, i ->
                Qualidade.definir(this, modos[i])
                PlaylistService.instancia?.aplicarQualidade()
                atualizarQualidade()
                d.dismiss()
                Ui.aviso(this, "Qualidade: ${Qualidade.rotulo(this)}")
            }
            .setNeutralButton("Nos dados móveis…") { _, _ ->
                Qualidade.escolherNosDados(this) {
                    PlaylistService.instancia?.aplicarQualidade()
                    atualizarQualidade()
                    Ui.aviso(this, "Automática nos dados móveis: ${Qualidade.nome(Qualidade.nosDados(this)).lowercase()}")
                }
            }
            .setNegativeButton("Fechar", null)
            .show()
    }

    private fun alternarConcluida() {
        val id = controle?.currentMediaItem?.mediaId ?: return
        val ok = !Progresso.de(this, id).concluido
        Progresso.marcar(this, id, ok)
        PlaylistService.instancia?.aplicarControles()
        listaMontadaPara = -1
        atualizarTopo()
        Ui.aviso(this, if (ok) "Aula marcada como concluída" else "Aula marcada como não concluída")
    }

    /** Monta as linhas da playlist (seções, vídeos, concluídos, tocando agora). */
    private fun montarLinhas(destino: LinearLayout, aoTocar: () -> Unit): View? {
        val c = controle ?: return null
        var linhaAtual: View? = null
        // agrupa por seção (na ordem da playlist)
        val grupos = ArrayList<Pair<String, MutableList<Int>>>()
        for (i in 0 until c.mediaItemCount) {
            val item = c.getMediaItemAt(i)
            val secao = PlaylistAtual.secaoDe[item.mediaId] ?: item.mediaMetadata.artist?.toString().orEmpty()
            if (grupos.isEmpty() || grupos.last().first != secao) grupos += secao to mutableListOf(i)
            else grupos.last().second += i
        }
        // listas longas: só a seção do vídeo atual começa aberta
        val recolhivel = grupos.size > 1 && c.mediaItemCount > 15
        val cartoes = ArrayList<Triple<String, LinearLayout, ImageView>>()
        fun aberta(sec: String, temAtual: Boolean) = !recolhivel || (secoesAbertas[sec] ?: temAtual)
        if (recolhivel) {
            val barra = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(18), dp(6), dp(10), 0)
            }
            barra.addView(Ui.texto(this, "${grupos.size} seções", 12.5f, R.color.mp_texto2), LinearLayout.LayoutParams(0, -2, 1f))
            val todas = grupos.all { (sec, idx) -> aberta(sec, c.currentMediaItemIndex in idx) }
            barra.addView(TextView(this).apply {
                text = if (todas) "Recolher tudo" else "Expandir tudo"
                textSize = 13f; setTextColor(cor(R.color.mp_destaque)); setTypeface(typeface, android.graphics.Typeface.BOLD)
                background = Ui.fundo(cor(R.color.mp_destaque_suave), dp(14).toFloat())
                setPadding(dp(12), dp(6), dp(12), dp(6))
                setOnClickListener {
                    val abrir = text == "Expandir tudo"
                    cartoes.forEach { (sec, cx, seta) ->
                        secoesAbertas[sec] = abrir
                        cx.visibility = if (abrir) View.VISIBLE else View.GONE
                        seta.animate().rotation(if (abrir) 180f else 0f).setDuration(160).start()
                    }
                    text = if (abrir) "Recolher tudo" else "Expandir tudo"
                }
            })
            destino.addView(barra)
        }
        for ((secao, indices) in grupos) {
            val temAtual = c.currentMediaItemIndex in indices
            val abre = aberta(secao, temAtual)
            val cartao = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = Ui.cartaoLista(this@PlaylistPlayerActivity, temAtual)
                clipToOutline = true
                visibility = if (abre) View.VISIBLE else View.GONE
            }
            // seção única com nome genérico ("Vídeos" ou o próprio capítulo): o cabeçalho da lista já diz tudo
            val nomeRepetido = grupos.size == 1 && (secao.trim().equals("Vídeos", ignoreCase = true) ||
                secao.trim().equals(PlaylistAtual.nomeCapitulo.trim(), ignoreCase = true))
            val mostraCab = secao.isNotBlank() && !nomeRepetido
            if (mostraCab) {
                val feitos = indices.count { Progresso.de(this, c.getMediaItemAt(it).mediaId).concluido }
                val cab = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(18), dp(12), dp(14), dp(7))
                }
                cab.addView(Ui.rotulo(this, secao), LinearLayout.LayoutParams(0, -2, 1f))
                if (recolhivel) {
                    cab.addView(Ui.texto(this, "$feitos/${indices.size}", 12f, if (feitos == indices.size) R.color.mp_ok else R.color.mp_texto2)
                        .apply { setPadding(dp(8), 0, dp(4), 0) })
                    val seta = ImageView(this).apply {
                        setImageResource(R.drawable.ms_expandir); imageTintList = ColorStateList.valueOf(cor(R.color.mp_texto2))
                        rotation = if (abre) 180f else 0f
                    }
                    cab.addView(seta, LinearLayout.LayoutParams(dp(20), dp(20)))
                    cab.background = fundoToque(false)
                    cab.setOnClickListener {
                        val abrir = cartao.visibility != View.VISIBLE
                        secoesAbertas[secao] = abrir
                        cartao.visibility = if (abrir) View.VISIBLE else View.GONE
                        seta.animate().rotation(if (abrir) 180f else 0f).setDuration(160).start()
                    }
                    cartoes += Triple(secao, cartao, seta)
                }
                destino.addView(cab)
            }
            destino.addView(cartao, LinearLayout.LayoutParams(-1, -2).apply {
                setMargins(dp(14), if (!mostraCab) dp(10) else 0, dp(14), 0)
            })
          for ((pos, i) in indices.withIndex()) {
            val item = c.getMediaItemAt(i)
            if (pos > 0) cartao.addView(Ui.divisorLista(this))
            val atual = i == c.currentMediaItemIndex
            val caixa = cartao
            val e = Progresso.de(this, item.mediaId)
            val linha = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), dp(7), dp(14), dp(7))
                background = if (atual) Ui.fundo(Ui.corAtivo(this@PlaylistPlayerActivity), 0f) else fundoToque(false)
            }
            val marca = ImageButton(this).apply {
                setImageResource(if (e.concluido) R.drawable.ms_check_circulo else R.drawable.ms_circulo)
                imageTintList = ColorStateList.valueOf(cor(if (e.concluido) R.color.mp_ok else R.color.mp_texto2))
                background = fundoToque(true)
                setPadding(dp(8), dp(8), dp(8), dp(8))
                contentDescription = "Concluída"
                setOnClickListener {
                    val ok = !Progresso.de(context, item.mediaId).concluido
                    Progresso.marcar(context, item.mediaId, ok)
                    setImageResource(if (ok) R.drawable.ms_check_circulo else R.drawable.ms_circulo)
                    imageTintList = ColorStateList.valueOf(cor(if (ok) R.color.mp_ok else R.color.mp_texto2))
                    if (atual) { atualizarTopo() }
                }
            }
            linha.addView(marca, LinearLayout.LayoutParams(dp(40), dp(40)))
            val t = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(6), 0, 0, 0) }
            t.addView(Ui.texto(this, item.mediaMetadata.title?.toString() ?: "", 14.5f,
                if (atual) R.color.mp_destaque else if (e.concluido) R.color.mp_texto2 else R.color.mp_texto, atual).apply {
                maxLines = 2; ellipsize = TextUtils.TruncateAt.END
            })
            val restante = if (!e.concluido && e.posicao > 5000) "parou em ${Nomes.tempo((e.posicao / 1000).toInt())}" else null
            val meta = listOfNotNull(if (atual) "Tocando agora" else null, restante).joinToString("  ·  ")
            if (meta.isNotEmpty()) t.addView(Ui.texto(this, meta, 12f, R.color.mp_texto2))
            linha.addView(t, LinearLayout.LayoutParams(0, -2, 1f))
            // duração de cada vídeo: a da playlist ou a medida ao tocar
            val dur = (PlaylistAtual.duracoes[item.mediaId] ?: 0).takeIf { it > 0 } ?: (e.duracao / 1000).toInt()
            if (dur > 0) linha.addView(Ui.texto(this, Nomes.tempo(dur), 12.5f, if (atual) R.color.mp_destaque else R.color.mp_texto2).apply {
                setPadding(dp(8), 0, if (atual) dp(6) else 0, 0)
            })
            // o que está tocando: barrinhas que dançam (paradas quando pausado)
            if (atual) linha.addView(Equalizador(this, cor(R.color.mp_destaque)) { controle?.isPlaying == true },
                LinearLayout.LayoutParams(dp(16), dp(16)).apply { leftMargin = dp(2); rightMargin = dp(2) })
            linha.setOnClickListener {
                val p = Progresso.de(this, item.mediaId)
                val pos = if (!p.concluido && (p.duracao == 0L || p.posicao < p.duracao * 95 / 100)) p.posicao else 0L
                c.seekTo(i, pos)
                c.play()
                aoTocar()
            }
            if (Vk.eh(PlaylistAtual.slug)) linha.setOnLongClickListener {
                renomearVideo(i, t.getChildAt(0) as? TextView); true
            }
            if (atual) linhaAtual = linha
            caixa.addView(linha)
          }
        }
        destino.addView(View(this), LinearLayout.LayoutParams(-1, dp(16)))
        return linhaAtual
    }

    /** Posição de uma linha (que fica dentro do cartão da seção) em relação à lista. */
    private fun topoNaLista(v: View, lista: View): Int {
        var y = 0; var atual: View? = v
        while (atual != null && atual !== lista) { y += atual.top; atual = atual.parent as? View }
        return y
    }

    /** VK: muda o nome do vídeo na conta e na playlist, sem parar o que está tocando. */
    private fun renomearVideo(indice: Int, rotulo: TextView?) {
        val c = controle ?: return
        if (indice !in 0 until c.mediaItemCount) return
        val item = c.getMediaItemAt(indice)
        val atual = item.mediaMetadata.title?.toString().orEmpty()
        val campo = com.google.android.material.textfield.TextInputEditText(this).apply {
            setText(atual); setSelection(atual.length)
            setSingleLine(); imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            filters = arrayOf(android.text.InputFilter.LengthFilter(128))
        }
        val moldura = com.google.android.material.textfield.TextInputLayout(this).apply {
            hint = "Nome do vídeo"; setPadding(dp(20), dp(6), dp(20), 0)
            endIconMode = com.google.android.material.textfield.TextInputLayout.END_ICON_CLEAR_TEXT
            addView(campo)
        }
        val d = com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle("Renomear vídeo")
            .setMessage("O nome muda também no VK.")
            .setView(moldura)
            .setPositiveButton("Salvar", null)
            .setNegativeButton("Cancelar", null)
            .create()
        fun salvar() {
            val novo = campo.text?.toString().orEmpty().replace(Regex("\\s+"), " ").trim()
            if (novo.isEmpty()) { moldura.error = "Digite um nome"; return }
            d.dismiss()
            if (novo == atual) return
            val id = item.mediaId
            Thread {
                val r = runCatching { Vk.renomear(this, id, novo) }
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    r.onSuccess {
                        // troca só o nome do item (mesmo endereço: o player não recomeça)
                        val cc = controle
                        val pos = cc?.let { k -> (0 until k.mediaItemCount).firstOrNull { k.getMediaItemAt(it).mediaId == id } }
                        if (cc != null && pos != null) {
                            val velho = cc.getMediaItemAt(pos)
                            cc.replaceMediaItem(pos, velho.buildUpon()
                                .setMediaMetadata(velho.mediaMetadata.buildUpon().setTitle(novo).setDisplayTitle(novo).build()).build())
                        }
                        PlaylistAtual.itens[id]?.let { b ->
                            PlaylistAtual.itens[id] = b.buildUpon().setMediaMetadata(b.mediaMetadata.buildUpon().setTitle(novo).setDisplayTitle(novo).build()).build()
                        }
                        rotulo?.text = novo
                        listaMontadaPara = -1
                        painel.post { atualizarTopo(); montarListaInline() }
                        Ui.aviso(this, "Renomeado: $novo")
                    }.onFailure { e ->
                        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                            .setTitle("Não consegui renomear").setMessage(e.message ?: "Erro desconhecido")
                            .setPositiveButton("Ok", null).show()
                    }
                }
            }.start()
        }
        campo.setOnEditorActionListener { _, a, _ -> if (a == android.view.inputmethod.EditorInfo.IME_ACTION_DONE) { salvar(); true } else false }
        d.setOnShowListener {
            d.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener { salvar() }
            campo.requestFocus()
            d.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        }
        d.show()
    }

    // ---- atalhos da lista (retrato): voltar ao topo e ir à aula que está tocando
    private var linhaAtualInline: View? = null
    private lateinit var atalhos: LinearLayout
    private lateinit var atalhoTopo: BotaoSegurar
    private lateinit var atalhoAtual: LinearLayout

    private fun montarAtalhosLista(moldura: FrameLayout) {
        val destaque = cor(R.color.mp_destaque)
        atalhoAtual = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), 0, dp(16), 0)
            // cor sólida do tema (igual ao botão de topo): nada da lista aparece por trás
            background = Ui.fundo(destaque or 0xFF000000.toInt(), dp(22).toFloat())
            foreground = android.graphics.drawable.RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), null,
                Ui.fundo(Color.WHITE, dp(22).toFloat()))
            elevation = dp(6).toFloat()
            contentDescription = "Ir para a aula que está tocando"
            addView(ImageView(this@PlaylistPlayerActivity).apply {
                setImageResource(R.drawable.ms_play); imageTintList = ColorStateList.valueOf(cor(R.color.mp_sobre_destaque))
            }, LinearLayout.LayoutParams(dp(18), dp(18)))
            addView(TextView(this@PlaylistPlayerActivity).apply {
                text = "Tocando agora"; textSize = 13.5f; setTextColor(cor(R.color.mp_sobre_destaque)); setTypeface(typeface, Typeface.BOLD)
                setPadding(dp(6), 0, 0, 0)
            })
            setOnClickListener { irParaAtual() }
        }
        // voltar ao topo: tocar sobe a lista; segurar 1,8 s fecha um anel em volta e trava a tela
        atalhoTopo = BotaoSegurar(this, R.drawable.ms_topo, cor(R.color.mp_sobre_destaque)).apply {
            background = Ui.fundo(destaque or 0xFF000000.toInt(), dp(24).toFloat())
            foreground = android.graphics.drawable.RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), null, Ui.fundo(Color.WHITE, dp(24).toFloat()))
            elevation = dp(6).toFloat()
            contentDescription = "Voltar ao topo. Segure para travar a tela"
            duracaoMs = 1800L
            // anel na cor dos itens ligados do tema (limão no Constância); trilho bem suave
            corAnel = (App.brilho.ativo ?: destaque) or 0xFF000000.toInt()
            corTrilho = (destaque and 0x00FFFFFF) or 0x2E000000
            setOnClickListener {
                performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                painel.smoothScrollTo(0, 0)
            }
            aoComecar = { performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY) }
            aoMarcar = { performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK) }
            aoCompletar = {
                performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                travar()
                if (!travado) reiniciar()
            }
        }
        // leitor de tela: tocar duas vezes sobe; tocar duas vezes e segurar trava
        ViewCompat.replaceAccessibilityAction(atalhoTopo, androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_CLICK,
            "voltar ao topo") { _, _ -> atalhoTopo.performClick(); true }
        ViewCompat.replaceAccessibilityAction(atalhoTopo, androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_LONG_CLICK,
            "travar a tela") { _, _ -> travar(); true }
        atalhos = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            clipChildren = false; clipToPadding = false
            setPadding(dp(8), dp(8), dp(8), dp(8))   // espaço para a sombra
        }
        atalhos.addView(atalhoAtual, LinearLayout.LayoutParams(-2, dp(44)).apply { rightMargin = dp(10) })
        atalhos.addView(atalhoTopo, LinearLayout.LayoutParams(dp(48), dp(48)))
        listOf(atalhoAtual, atalhoTopo).forEach { it.visibility = View.GONE; it.alpha = 0f }
        moldura.addView(atalhos, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END))
        painel.setOnScrollChangeListener { _, _, _, _, _ -> atualizarAtalhos() }
    }

    /** Mostra/esconde os atalhos conforme a rolagem da lista. */
    private fun atualizarAtalhos() {
        if (!::atalhos.isInitialized) return
        (atalhos.layoutParams as FrameLayout.LayoutParams).let { lp ->
            val m = dp(10) + insetBase
            if (lp.bottomMargin != m || lp.rightMargin != dp(10)) { lp.bottomMargin = m; lp.rightMargin = dp(10); atalhos.layoutParams = lp }
        }
        val visivel = painel.visibility == View.VISIBLE && !travado
        val y = painel.scrollY
        // topo: depois que os botões de ação saem da tela; enquanto o dedo o segura, não some
        mostrarAtalho(atalhoTopo, atalhoTopo.segurando || (visivel && y > dp(360)))
        // tocando agora: só quando a aula atual não está à vista
        val l = linhaAtualInline
        val foraDaTela = l != null && l.isAttachedToWindow && run {
            val topo = topoNaLista(l, listaInline) + listaInline.top
            topo + l.height < y + dp(8) || topo > y + painel.height - painel.paddingBottom - dp(8)
        }
        mostrarAtalho(atalhoAtual, visivel && foraDaTela)
    }

    private fun mostrarAtalho(v: View, mostrar: Boolean) {
        val agora = v.visibility == View.VISIBLE && v.tag != "saindo"
        if (mostrar == agora) return
        v.animate().cancel()
        if (mostrar) {
            v.tag = null; v.visibility = View.VISIBLE
            v.translationY = dp(16).toFloat(); v.scaleX = 0.85f; v.scaleY = 0.85f
            v.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f).setDuration(220)
                .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
        } else {
            v.tag = "saindo"
            v.animate().alpha(0f).translationY(dp(16).toFloat()).scaleX(0.85f).scaleY(0.85f).setDuration(160)
                .withEndAction { if (v.tag == "saindo") { v.visibility = View.GONE; v.tag = null } }.start()
        }
    }

    private fun irParaAtual() {
        val l = linhaAtualInline ?: return
        atalhoAtual.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
        painel.smoothScrollTo(0, (topoNaLista(l, listaInline) + listaInline.top - dp(140)).coerceAtLeast(0))
    }

    private fun montarListaInline() {
        val c = controle ?: return
        listaMontadaPara = c.currentMediaItemIndex
        listaInline.removeAllViews()
        val ids = (0 until c.mediaItemCount).map { c.getMediaItemAt(it).mediaId }
        val feitos = ids.count { Progresso.de(this, it).concluido }
        // cabeçalho: título, quantos já foram e uma barrinha do quanto falta
        val tudo = ids.isNotEmpty() && feitos == ids.size
        val cabLista = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(10), dp(20), dp(2)) }
        val linhaCab = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        linhaCab.addView(Ui.rotulo(this, "Playlist do capítulo"), LinearLayout.LayoutParams(0, -2, 1f))
        linhaCab.addView(Ui.texto(this, if (tudo) "tudo visto" else "$feitos de ${ids.size} concluídas", 12.5f,
            if (tudo) R.color.mp_ok else R.color.mp_texto2, true))
        cabLista.addView(linhaCab)
        if (ids.isNotEmpty()) cabLista.addView(com.google.android.material.progressindicator.LinearProgressIndicator(this).apply {
            max = ids.size; progress = feitos
            trackThickness = dp(4); trackCornerRadius = dp(2)
            setIndicatorColor(cor(if (tudo) R.color.mp_ok else R.color.mp_destaque)); trackColor = cor(R.color.mp_superficie2)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        listaInline.addView(cabLista)
        val atual = montarLinhas(listaInline) { }
        linhaAtualInline = atual
        painel.post { atualizarAtalhos() }
        atual?.let { l -> painel.post { painel.smoothScrollTo(0, (topoNaLista(l, listaInline) + listaInline.top - dp(140)).coerceAtLeast(0)) } }
    }

    /** Lista em folha (tela cheia/paisagem). */
    private fun mostrarLista() {
        val c = controle ?: return
        val folha = BottomSheetDialog(this)
        val lista = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(4), 0, dp(24)) }
        lista.addView(Ui.texto(this, PlaylistAtual.nomeCapitulo.ifBlank { "Playlist" }, 18f, R.color.mp_texto, true).apply {
            if (PlaylistAtual.slug.isNotBlank()) {
                setCompoundDrawablesRelative(Plataforma.logoTexto(this@PlaylistPlayerActivity, PlaylistAtual.slug, 22), null, null, null)
                compoundDrawablePadding = dp(10); gravity = Gravity.CENTER_VERTICAL
            }
            setPadding(dp(20), dp(4), dp(20), dp(2))
        })
        val ids = (0 until c.mediaItemCount).map { c.getMediaItemAt(it).mediaId }
        val feitos = ids.count { Progresso.de(this, it).concluido }
        lista.addView(Ui.texto(this, "$feitos de ${ids.size} concluídas", 13f, R.color.mp_texto2).apply {
            setPadding(dp(20), 0, dp(20), dp(6))
        })
        val linhaAtual = montarLinhas(lista) { folha.dismiss() }
        val rolagem = ScrollView(this).apply { addView(lista) }
        folha.setContentView(rolagem)
        folha.behavior.peekHeight = (resources.displayMetrics.heightPixels * 0.6).toInt()
        folha.setOnDismissListener { listaMontadaPara = -1; atualizarTopo() }
        folha.show()
        linhaAtual?.let { l -> rolagem.post { rolagem.scrollTo(0, (topoNaLista(l, lista) - dp(120)).coerceAtLeast(0)) } }
    }
}
