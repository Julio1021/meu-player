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
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors

/** Player da playlist: sequência, concluída, lista, legenda e velocidade (toca em segundo plano). */
@OptIn(UnstableApi::class)
class PlaylistPlayerActivity : AppCompatActivity() {
    // Partes desta tela em arquivos próprios (extensões desta Activity): PlayerASeguir.kt, PlayerAjustes.kt,
    // PlayerToques.kt, PlayerTrava.kt e PlayerLista.kt. O estado (campos) fica todo aqui.

    // "lateinit" só pode ser conferido aqui dentro: as partes de fora usam estes
    internal val temASeguir get() = ::aSeguir.isInitialized
    internal val temChipVelocidade get() = ::chipVelocidade.isInitialized
    internal val temAtalhos get() = ::atalhos.isInitialized
    internal val temAtalhoTopo get() = ::atalhoTopo.isInitialized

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

    internal var futuro: ListenableFuture<MediaController>? = null
    internal var controle: MediaController? = null
    internal lateinit var raiz: LinearLayout
    internal lateinit var areaVideo: FrameLayout
    internal lateinit var vista: PlayerView
    internal lateinit var topo: LinearLayout
    internal lateinit var textosTopo: LinearLayout
    internal lateinit var titulo: TextView
    internal lateinit var sub: TextView
    internal lateinit var concluida: TextView
    internal lateinit var botaoListaTopo: ImageButton
    internal lateinit var painel: ScrollView
    internal lateinit var pTitulo: TextView
    internal lateinit var pSub: TextView
    /** Botão da fileira de ações abaixo do vídeo: ícone + nome curto. */
    internal class Acao(val caixa: LinearLayout, val icone: ImageView, val rotulo: TextView)

    /** Nomes da fileira de ações (Concluir, 1x, Qualidade…), sempre no mesmo tamanho. */
    internal val rotulosAcoes = ArrayList<TextView>()

    /** Põe todos os nomes das ações no mesmo tamanho: 12,5 sp, ou menos (até 9,5) se algum não couber. */
    internal fun igualarRotulos() {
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
    internal lateinit var pFlutuar: Acao
    /** O círculo do botão do fone, que trava a tela quando segurado. */
    internal var botaoFoneSegurar: BotaoSegurar? = null

    /** Ao sair do app: janela flutuante (true) ou só continuar tocando em segundo plano (false). */
    internal fun flutuarAoSair() = getSharedPreferences("player", MODE_PRIVATE).getBoolean("flutuar_ao_sair", true)

    internal fun pintarFlutuar() {
        if (!::pFlutuar.isInitialized) return
        val ligado = flutuarAoSair()
        pFlutuar.icone.setImageResource(if (ligado) R.drawable.ms_flutuar else R.drawable.ms_segundo_plano)
        pFlutuar.rotulo.text = if (ligado) "Flutuante" else "2º plano"
        pFlutuar.icone.imageTintList = ColorStateList.valueOf(Ui.corLamina(this, R.color.mp_icone))
        pFlutuar.caixa.contentDescription = (if (ligado) "Ao sair: janela flutuante. Toque para só tocar em segundo plano"
            else "Ao sair: continua tocando em segundo plano. Toque para usar a janela flutuante") + ". Segure para travar a tela"
        botaoFoneSegurar?.contentDescription = pFlutuar.caixa.contentDescription
    }

    internal fun alternarFlutuar() {
        val novo = !flutuarAoSair()
        getSharedPreferences("player", MODE_PRIVATE).edit().putBoolean("flutuar_ao_sair", novo).apply()
        pintarFlutuar()
        atualizarPip()
        Ui.aviso(this, if (novo) "Ao sair do app, o vídeo vira uma janela flutuante"
            else "Ao sair do app, a aula continua tocando em segundo plano (controles na notificação)")
    }
    internal lateinit var pConcluir: Acao
    internal lateinit var pVelocidade: Acao
    internal lateinit var pQualidade: Acao
    internal lateinit var pTimer: Acao
    internal lateinit var pBaixar: Acao
    internal var tiques = 0
    internal lateinit var chipTimer: LinearLayout
    internal lateinit var luaTimer: IconeLua
    internal lateinit var textoTimer: TextView
    internal lateinit var cadeadoTopo: IconeCadeado
    internal lateinit var chipVelocidade: TextView
    internal var barra: BarraNavegacao? = null
    internal lateinit var botaoTravar: FrameLayout
    internal val relogio = object : Runnable {
        override fun run() { atualizarTimer(); vista.postDelayed(this, 1000) }
    }
    internal lateinit var chipQualidade: TextView
    internal lateinit var avisoNotif: LinearLayout
    internal lateinit var listaInline: LinearLayout
    internal lateinit var erroPainel: LinearLayout
    // "A seguir": cartão sobre o vídeo com contagem de 7 s ao fim de cada vídeo
    internal lateinit var aSeguir: FrameLayout
    internal lateinit var aSeguirRotulo: TextView
    internal lateinit var aSeguirTitulo: TextView
    internal lateinit var aSeguirSub: TextView
    internal lateinit var aSeguirAnel: com.google.android.material.progressindicator.CircularProgressIndicator
    internal lateinit var aSeguirIcone: ImageView
    internal lateinit var aSeguirCoruja: CorujaView
    internal lateinit var aSeguirMeio: LinearLayout
    internal lateinit var aSeguirCentro: FrameLayout
    internal lateinit var aSeguirBotoes: LinearLayout
    internal lateinit var aSeguirAcao: TextView
    internal lateinit var aSeguirCancelar: TextView
    internal var contagem: android.animation.ValueAnimator? = null
    internal var fimDoCapitulo = false
    internal lateinit var erroTxt: TextView
    internal lateinit var erroTitulo: TextView
    internal lateinit var erroBtnArquivo: TextView
    internal lateinit var erroBtnCopiar: TextView
    internal lateinit var erroBtnConsertar: TextView
    internal var erroVkDefeito = false
    internal lateinit var erroLinksTb: LinearLayout
    internal lateinit var erroLinkParte: TextView
    internal var insetTopo = 0
    internal var insetBase = 0
    internal var listaMontadaPara = -1
    /** Seções abertas/fechadas pelo usuário na lista (vale enquanto a tela estiver aberta). */
    internal val secoesAbertas = HashMap<String, Boolean>()
    internal var adiarLista = false
    internal val refazerLista = Runnable { if (!isDestroyed) montarListaInline() }

    // Tela cheia pelo botão trava a orientação; ela destrava quando o celular
    // chega fisicamente na mesma posição (como no YouTube), para girar voltar a funcionar.
    internal var travada = false
    internal val sensor by lazy {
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

    internal fun orientar(o: Int) {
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
        botaoFoneSegurar?.cancelar()
    }

    internal fun dp(v: Int) = Ui.dp(this, v.toFloat())
    internal fun cor(id: Int) = Ui.cor(this, id)
    internal val emPip get() = Build.VERSION.SDK_INT >= 24 && isInPictureInPictureMode
    internal val paisagem get() = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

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
            // sombra só nos temas de cartão sólido: no vidro ela aparece através do cartão como mancha
            elevation = if (App.brilho is TemaVidro) 0f else dp(2).toFloat()
            outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
        }
        // segurar != null: o círculo também trava a tela quando segurado (anel em volta, como o botão de topo)
        val profundo = VidroProfundo.ligado
        val corAcao = Ui.corLamina(this, R.color.mp_icone)
        fun acao(icone: Int, nome: String, segurar: (() -> Unit)? = null, f: () -> Unit): Acao {
            val bs = segurar?.let { aoTravar ->
                BotaoSegurar(this, icone, corAcao).apply {
                    duracaoMs = 1800L
                    val destaque = cor(R.color.mp_destaque)
                    corAnel = (App.brilho.ativo ?: destaque) or 0xFF000000.toInt()
                    corTrilho = (destaque and 0x00FFFFFF) or 0x2E000000
                    setOnClickListener { f() }
                    aoComecar = { performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY) }
                    aoMarcar = { performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK) }
                    aoCompletar = {
                        performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                        aoTravar()
                        if (!travado) reiniciar()
                    }
                }
            }
            val i = bs?.icone ?: ImageView(this).apply { setImageResource(icone); imageTintList = ColorStateList.valueOf(corAcao) }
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
            val circulo = (bs ?: FrameLayout(this)).apply {
                background = Ui.lamina(this@PlaylistPlayerActivity, circuloInativo(), dp(23).toFloat())
                foreground = android.graphics.drawable.RippleDrawable(
                    ColorStateList.valueOf((cor(R.color.mp_destaque) and 0x00FFFFFF) or 0x33000000), null,
                    Ui.fundo(Color.WHITE, dp(23).toFloat()))
                if (profundo) VidroProfundo.toque(this)
            }
            if (bs == null) circulo.addView(i, FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
            else {
                cx.clipChildren = false; cx.clipToPadding = false; acoes.clipChildren = false; acoes.clipToPadding = false   // o anel fica fora do círculo
                // leitor de tela: tocar duas vezes faz o de sempre; tocar duas vezes e segurar trava
                ViewCompat.replaceAccessibilityAction(bs, androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_LONG_CLICK,
                    "travar a tela") { _, _ -> segurar?.invoke(); true }
            }
            cx.addView(circulo, LinearLayout.LayoutParams(dp(46), dp(46)))
            cx.addView(r, LinearLayout.LayoutParams(-1, dp(20)).apply { topMargin = dp(7) })
            // toque: o círculo afunda de leve e volta
            cx.setOnTouchListener { _, ev ->
                when (ev.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> {
                        // no Vidro Profundo a peça afunda (VidroProfundo.toque) em vez de encolher
                        if (!profundo) circulo.animate().scaleX(0.9f).scaleY(0.9f).setDuration(90).start()
                        circulo.foreground?.setHotspot(circulo.width / 2f, circulo.height / 2f); circulo.isPressed = true
                    }
                    android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                        if (!profundo) circulo.animate().scaleX(1f).scaleY(1f).setDuration(160).setInterpolator(android.view.animation.OvershootInterpolator(2.5f)).start()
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
        // segurar o botão do fone (2º plano / Flutuante) trava a tela
        pFlutuar = acao(R.drawable.ms_flutuar, "Flutuante", segurar = { travar() }) { alternarFlutuar() }
        botaoFoneSegurar = pFlutuar.icone.parent as? BotaoSegurar
        pintarFlutuar()
        conteudo.addView(acoes, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(12), dp(14), dp(12), dp(2)) })
        avisoNotif = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = Ui.cartaoAviso(this@PlaylistPlayerActivity, R.color.mp_alerta_suave, 14f)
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
        painel = RolagemVidro(this, alto = false).apply { addView(conteudo); isFillViewport = true }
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

    internal fun fundoToque(redondo: Boolean) = TypedValue().let { tv ->
        theme.resolveAttribute(if (redondo) android.R.attr.selectableItemBackgroundBorderless else android.R.attr.selectableItemBackground, tv, true)
        getDrawable(tv.resourceId)
    }

    internal fun voltar() {
        if (travado) { mostrarCadeado(); return }
        if (paisagem && !emPip) orientar(ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT) else finish()
    }

    /** Retrato: vídeo em cima e lista embaixo. Paisagem ou janela flutuante: só o vídeo. */
    internal fun aplicarLayout() {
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
        // vidro claro: em pé, os botões do sistema ficam sobre a lista branca; em tela cheia, sobre o vídeo
        if (VidroProfundo.claro) ctl.isAppearanceLightNavigationBars = !cheia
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
        if (cheia) botaoFoneSegurar?.cancelar()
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
    internal fun parametrosPip(): PictureInPictureParams? {
        if (Build.VERSION.SDK_INT < 26) return null
        val b = PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9))
        if (Build.VERSION.SDK_INT >= 31) b.setAutoEnterEnabled(controle?.isPlaying == true && flutuarAoSair()).setSeamlessResizeEnabled(true)
        return b.build()
    }

    internal fun atualizarPip() {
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
        runCatching { startService(Intent(this, PlaylistService::class.java).putExtra(PlaylistService.DA_TELA, true)) }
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
                    if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM &&
                        // TeraBox: acabou só a parte pronta (o serviço continua sozinho)
                        System.currentTimeMillis() - (PlaylistService.instancia?.fimDeParteEm ?: 0L) > 3_000) fimDoVideo()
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
                                (c.message ?: "").let { m -> m.startsWith("pCloud: sem versão pronta") || m.startsWith("pCloud: conversão em partes") || m.startsWith(Terabox.AVISO_ORIGINAL) }
                        }) return
                    var causa: Throwable? = error.cause
                    val partes = mutableListOf(error.errorCodeName)
                    while (causa != null && partes.size < 4) { causa.message?.let { partes += it.take(160) }; causa = causa.cause }
                    val volta = error.errorCode in 2000..2999 || error.errorCode in 1000..1004 || error.errorCode == 3001 || error.errorCode == 3002
                    // VK: a aula está com o vídeo em partes quebrado no servidor (o serviço já parou de insistir)
                    val svc = PlaylistService.instancia
                    erroVkDefeito = svc?.vkComDefeito != null && svc.vkComDefeito == controle?.currentMediaItem?.mediaId
                    val oferecerArquivo = erroVkDefeito && svc?.vkEmPartes() == true
                    erroTitulo.text = if (erroVkDefeito) "Esta aula está com defeito no VK" else "Não consegui tocar este vídeo"
                    erroBtnArquivo.visibility = if (oferecerArquivo) View.VISIBLE else View.GONE
                    erroBtnCopiar.visibility = if (oferecerArquivo) View.GONE else View.VISIBLE
                    erroBtnConsertar.visibility = if (erroVkDefeito) View.VISIBLE else View.GONE
                    // TeraBox ainda preparando a aula: aviso claro no lugar do erro técnico
                    if (svc?.tbEspera != null && svc.tbComecando) return   // TeraBox: já vai começar pela parte pronta
                    val tb = svc?.tbEspera?.takeIf { "tb-${it.id}" == controle?.currentMediaItem?.mediaId }
                    erroLinksTb.visibility = if (tb != null) View.VISIBLE else View.GONE
                    if (tb != null) {
                        val pos = ((controle?.currentPosition ?: 0L) / 1000).toInt()
                        erroTitulo.text = "O TeraBox está preparando esta aula"
                        erroLinkParte.visibility = if (tb.prontos >= pos + 60) View.VISIBLE else View.GONE
                        erroLinkParte.text = "Tocar os ${tb.prontos / 60} min prontos"
                        erroTxt.text = (if (tb.prontos > 0) "${tb.prontos / 60} de ${tb.total / 60} min prontos. " else "Ele ainda não disse quanto falta. ") +
                            (if (tb.prontos > 0 && pos > 0) "Continua sozinha quando sair mais." else "Começa sozinha com 3 min prontos.")
                    } else if (erroVkDefeito) {
                        val codigo = generateSequence(error as Throwable) { it.cause }.take(8)
                            .filterIsInstance<androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException>().firstOrNull()?.responseCode
                        erroTxt.text = "O servidor de vídeo do VK respondeu com erro" + (codigo?.let { " ($it)" } ?: "") +
                            " a esta aula. As outras aulas não são afetadas." +
                            if (oferecerArquivo) "\n\n\"Tocar pelo arquivo\" usa o .mp4 desta aula" +
                                (if (Qualidade.redeMedida(this@PlaylistPlayerActivity)) " na menor qualidade (dados móveis)." else ".") else ""
                    } else {
                        erroTxt.text = partes.joinToString("\n") + if (volta) "\n\nTentando continuar sozinho…" else ""
                    }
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
    internal fun guardarUltima() {
        val id = controle?.currentMediaItem?.mediaId ?: return
        if (PlaylistAtual.slug.isBlank()) return
        getSharedPreferences("player_ultimo", MODE_PRIVATE).edit()
            .putString("slug", PlaylistAtual.slug).putString("capitulo", PlaylistAtual.chapterId)
            .putString("nome", PlaylistAtual.nomeCapitulo).putString("id", id).apply()
    }

    internal var restaurando = false

    /**
     * O player voltou vazio (serviço encerrado pelo Android com a aula pausada).
     * Com a playlist ainda na memória, remonta na hora; se o app inteiro foi fechado
     * pelo sistema, recarrega o capítulo (do que já está guardado no celular). Sempre pausado.
     */
    internal fun restaurar(c: MediaController) {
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
        PlaylistService.telaAtiva = false; android.util.Log.w("PSERV", "tela onStop isFinishing=$isFinishing tocando=${controle?.isPlaying} inst=${PlaylistService.instancia?.hashCode()}")
        // saiu durante a contagem do "A seguir": em segundo plano segue para o próximo; fechando, só cancela
        if (contagem != null) {
            val c = controle
            esconderASeguir()
            if (!isFinishing && c != null && c.hasNextMediaItem()) { c.seekToNextMediaItem(); c.play() }
        }
        // saiu do player com a aula pausada: encerra o serviço (a posição já está salva)
        if (isFinishing) Despertar.ativo = false
        if (isFinishing && controle?.isPlaying != true) runCatching {
            PlaylistService.instancia?.encerrando = true
            stopService(Intent(this, PlaylistService::class.java))
        }
        vista.player = null
        futuro?.let { MediaController.releaseFuture(it) }
        futuro = null
        controle = null
    }

    internal fun atualizarTopo() {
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
        // seção com o mesmo nome do capítulo (ex.: playlist organizada por tema): o nome aparece uma vez só
        val secaoTxt = secao.takeIf { it.isNotBlank() && !it.trim().equals(PlaylistAtual.nomeCapitulo.trim(), ignoreCase = true) }
        pSub.text = listOfNotNull(PlaylistAtual.nomeCapitulo.ifBlank { null }, secaoTxt,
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
    internal fun pinte(a: Acao, texto: String, icone: Int, ativa: Boolean, corAtiva: Int = R.color.mp_destaque) {
        a.rotulo.text = texto
        a.rotulo.post { igualarRotulos() }
        a.icone.setImageResource(icone)
        // Vidro Profundo: ligado é uma peça limão com o ícone escuro; desligado, uma lâmina de vidro
        if (VidroProfundo.ligado) {
            val erro = ativa && corAtiva == R.color.mp_erro
            val aceso = ativa && !erro
            a.icone.imageTintList = ColorStateList.valueOf(if (aceso) VidroProfundo.TINTA else cor(if (erro) corAtiva else R.color.mp_texto))
            a.rotulo.setTextColor(cor(if (ativa) (if (erro) corAtiva else R.color.mp_destaque) else R.color.mp_texto2))
            a.rotulo.setTypeface(Typeface.create(a.rotulo.typeface, if (ativa) Typeface.BOLD else Typeface.NORMAL))
            (a.icone.parent as? View)?.background = if (aceso) VidroProfundo.gema(this, VidroProfundo.LIMAO, dp(23).toFloat())
                else VidroProfundo.botao(this, dp(23).toFloat())
            return
        }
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
    internal fun circuloInativo() = (cor(R.color.mp_destaque) and 0x00FFFFFF) or (if (App.brilho.escuro) 0x1F000000 else 0x12000000)

    // ---- velocidade (fica salva para as próximas aulas): 0,5x a 3x, de 0,05 em 0,05
    internal val velocidades = floatArrayOf(0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 2.25f, 2.5f, 3f)
    internal val VEL_MIN = 10   // em passos de 0,05 (10 = 0,5x)
    internal val VEL_MAX = 60   // 3x

    /** Painel de velocidade aberto: avisa a mudança (para o painel acompanhar). */
    internal var velocidadeAoMudar: ((Int) -> Unit)? = null

    // ---- dois toques: volta/avança 10 s (toques seguidos somam: 20 s, 30 s…)
    internal lateinit var bolhaEsq: TextView
    internal lateinit var bolhaDir: TextView
    internal var ultimoToque = 0L
    internal var ultimoLado = 0
    internal var pularAte = 0L
    internal var ladoSoma = 0
    internal var soma = 0
    internal var consumindo = false
    internal var ladoToque = 0
    internal val esconderBolhas = Runnable {
        listOf(bolhaEsq, bolhaDir).forEach { b -> b.animate().alpha(0f).setDuration(200).withEndAction { b.visibility = View.GONE }.start() }
        soma = 0
    }

    // ---- segurar o dedo no vídeo (tela cheia): 2x enquanto segurar, como no YouTube
    internal lateinit var pilula2x: TextView
    internal var segurando2x = false
    internal var velAntes2x = 1f
    internal var toqueX = 0f
    internal var toqueY = 0f
    internal val iniciar2x = Runnable {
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

    // ---- trava de toque (tela cheia): ignora toques; o cadeado aparece ao tocar e destrava
    internal var travado = false
    /** A trava foi ligada com o celular em pé (pelo botão de topo): cobre a tela inteira. */
    internal var travaRetrato = false
    internal var orientacaoAntesDaTrava = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    internal var giroTravadoAntes = false
    internal lateinit var moldura: FrameLayout
    internal lateinit var trava: FrameLayout
    internal lateinit var cadeado: LinearLayout
    internal lateinit var cadeadoMeio: IconeCadeado
    internal val esconderCadeado = Runnable { cadeado.animate().alpha(0f).setDuration(200).withEndAction { cadeado.visibility = View.GONE }.start() }

    /** A alça sobe (abre) e então destrava; tocar de novo durante a animação não repete. */
    internal var abrindo = false

    internal var perguntando = false

    /** Login no site do pCloud (libera a conversão para qualidade menor): ao voltar, toca. */
    internal val entrarSitePcloud = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { r ->
        if (r.resultCode == RESULT_OK && Pcloud.temChaveSite(this)) {
            PcloudCurso.aguardandoSite = null
            Ui.aviso(this, "Pronto: o pCloud vai converter os vídeos")
            controle?.let { it.prepare(); it.play() }
        }
    }

    // ---- atalhos da lista (retrato): voltar ao topo e ir à aula que está tocando
    internal var linhaAtualInline: View? = null
    internal lateinit var atalhos: LinearLayout
    internal lateinit var atalhoTopo: BotaoSegurar
    internal lateinit var atalhoAtual: LinearLayout

}
