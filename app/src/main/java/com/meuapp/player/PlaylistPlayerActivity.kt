package com.meuapp.player

import android.content.ComponentName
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
        fun tocar(ctx: Context, slug: String, chapterId: String, nomeCapitulo: String, secoes: List<Secao>, videoId: String?) {
            PlaylistAtual.slug = slug
            PlaylistAtual.chapterId = chapterId
            PlaylistAtual.nomeCapitulo = nomeCapitulo
            PlaylistAtual.itens.clear()
            PlaylistAtual.secaoDe.clear()
            secoes.forEach { s ->
                s.videos.forEachIndexed { i, v ->
                    val curto = Nomes.curto(v.nome, s.titulo)
                    val num = (i + 1).toString()
                    val local = CursoApi.arquivoLocal(ctx, v)
                    val b = MediaItem.Builder()
                        .setMediaId(v.id)
                        .setUri(local ?: v.url)
                    if (local == null && v.url.substringBefore('?').endsWith(".m3u8", true)) b.setMimeType(MimeTypes.APPLICATION_M3U8)
                    b
                        .setMediaMetadata(
                            MediaMetadata.Builder()
                                .setTitle(curto)
                                .setDisplayTitle(curto)
                                .setArtist(s.titulo)
                                .setAlbumTitle(nomeCapitulo)
                                .setTrackNumber(num.toIntOrNull())
                                .build()
                        )
                    CursoApi.legendaLocal(ctx, v)?.let { f ->
                        b.setSubtitleConfigurations(listOf(
                            MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(f))
                                .setMimeType(MimeTypes.TEXT_VTT).setLanguage("pt").setLabel("Português").build()
                        ))
                    }
                    PlaylistAtual.itens[v.id] = b.build()
                    PlaylistAtual.secaoDe[v.id] = s.titulo
                }
            }
            val ids = PlaylistAtual.itens.keys.toList()
            val inicio = ids.indexOf(videoId).coerceAtLeast(0)
            val e = ids.getOrNull(inicio)?.let { Progresso.de(ctx, it) }
            val pos = if (e != null && !e.concluido && (e.duracao == 0L || e.posicao < e.duracao * 95 / 100)) e.posicao else 0L
            ctx.startActivity(Intent(ctx, PlaylistPlayerActivity::class.java)
                .putExtra("iniciar", true).putExtra("indice", inicio).putExtra("posicao", pos)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP))
        }
    }

    private var futuro: ListenableFuture<MediaController>? = null
    private var controle: MediaController? = null
    private lateinit var vista: PlayerView
    private lateinit var topo: LinearLayout
    private lateinit var titulo: TextView
    private lateinit var sub: TextView
    private lateinit var concluida: TextView
    private lateinit var erroPainel: LinearLayout
    private lateinit var erroTxt: TextView

    private fun dp(v: Int) = Ui.dp(this, v.toFloat())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_FULL_USER
        // controles na notificação e na tela de bloqueio
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 3)

        val raiz = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        topo = LinearLayout(this)
        vista = PlayerView(this).apply {
            setShowBuffering(PlayerView.SHOW_BUFFERING_ALWAYS)
            setShowSubtitleButton(true)
            setShowNextButton(true)
            setShowPreviousButton(true)
            controllerShowTimeoutMs = 3500
            keepScreenOn = true
            setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { v ->
                topo.animate().alpha(if (v == View.VISIBLE) 1f else 0f).setDuration(200).start()
                topo.isClickable = v == View.VISIBLE
            })
        }
        raiz.addView(vista, FrameLayout.LayoutParams(-1, -1))

        // barra de cima: voltar, título, concluída e lista
        topo.apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(8), dp(10), dp(24))
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor("#B3000000"), Color.TRANSPARENT)
            )
        }
        ViewCompat.setOnApplyWindowInsetsListener(topo) { v, ins ->
            val b = ins.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(dp(6) + b.left, dp(8) + b.top, dp(10) + b.right, dp(24)); ins
        }
        fun botao(icone: Int, desc: String, acao: () -> Unit) = ImageButton(this).apply {
            setImageResource(icone)
            imageTintList = ColorStateList.valueOf(Color.WHITE)
            background = TypedValue().let { tv -> theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true); getDrawable(tv.resourceId) }
            contentDescription = desc
            setOnClickListener { acao() }
        }
        topo.addView(botao(R.drawable.ms_voltar, "Voltar") { finish() }, LinearLayout.LayoutParams(dp(44), dp(44)))
        val textos = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(6), 0, dp(6), 0) }
        titulo = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 16f; setTypeface(typeface, Typeface.BOLD)
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        }
        sub = TextView(this).apply {
            setTextColor(Color.parseColor("#CCFFFFFF")); textSize = 12.5f
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        }
        textos.addView(titulo); textos.addView(sub)
        topo.addView(textos, LinearLayout.LayoutParams(0, -2, 1f))
        concluida = TextView(this).apply {
            textSize = 13f; setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER_VERTICAL
            compoundDrawablePadding = dp(6)
            setPadding(dp(12), dp(8), dp(14), dp(8))
            setOnClickListener { alternarConcluida() }
        }
        topo.addView(concluida)
        topo.addView(botao(R.drawable.ms_playlist, "Lista de vídeos") { mostrarLista() }, LinearLayout.LayoutParams(dp(44), dp(44)).apply { leftMargin = dp(6) })
        raiz.addView(topo, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))

        // aviso de erro (em vez de tela preta)
        erroPainel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(20), dp(18), dp(20), dp(14))
            background = Ui.fundo(Color.parseColor("#E6202833"), dp(18).toFloat())
            visibility = View.GONE
        }
        erroPainel.addView(TextView(this).apply {
            text = "Não consegui tocar este vídeo"
            setTextColor(Color.WHITE); textSize = 16f; setTypeface(typeface, Typeface.BOLD); gravity = Gravity.CENTER
        })
        erroTxt = TextView(this).apply {
            setTextColor(Color.parseColor("#CCFFFFFF")); textSize = 12.5f; gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, dp(12)); maxLines = 6; ellipsize = TextUtils.TruncateAt.END
        }
        erroPainel.addView(erroTxt)
        val acoes = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        fun acao(txt: String, f: () -> Unit) = TextView(this).apply {
            text = txt; setTextColor(Color.WHITE); textSize = 14f; setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(16), dp(10), dp(16), dp(10))
            background = Ui.fundo(Color.parseColor("#33FFFFFF"), dp(18).toFloat())
            setOnClickListener { f() }
        }
        acoes.addView(acao("Tentar de novo") {
            erroPainel.visibility = View.GONE
            controle?.run { prepare(); play() }
        })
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
        raiz.addView(erroPainel, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER).apply { setMargins(dp(24), 0, dp(24), 0) })
        setContentView(raiz)
    }

    override fun onStart() {
        super.onStart()
        val token = SessionToken(this, ComponentName(this, PlaylistService::class.java))
        val f = MediaController.Builder(this, token).buildAsync()
        futuro = f
        f.addListener({
            val c = runCatching { f.get() }.getOrNull() ?: return@addListener
            controle = c
            vista.player = c
            c.addListener(object : Player.Listener {
                override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
                    erroPainel.visibility = View.GONE
                    atualizarTopo()
                }
                override fun onPlaybackStateChanged(state: Int) {
                    if (state == Player.STATE_READY) erroPainel.visibility = View.GONE
                    atualizarTopo()
                }
                override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                    var causa: Throwable? = error.cause
                    val partes = mutableListOf(error.errorCodeName)
                    while (causa != null && partes.size < 4) { causa.message?.let { partes += it.take(160) }; causa = causa.cause }
                    erroTxt.text = partes.joinToString("\n")
                    erroPainel.visibility = View.VISIBLE
                    vista.showController()
                }
            })
            if (intent.getBooleanExtra("iniciar", false) && PlaylistAtual.itens.isNotEmpty()) {
                intent.removeExtra("iniciar")
                c.setMediaItems(PlaylistAtual.itens.values.toList(), intent.getIntExtra("indice", 0), intent.getLongExtra("posicao", 0))
                c.prepare()
                c.play()
            }
            atualizarTopo()
        }, MoreExecutors.directExecutor())
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val c = controle ?: return
        if (intent.getBooleanExtra("iniciar", false) && PlaylistAtual.itens.isNotEmpty()) {
            intent.removeExtra("iniciar")
            c.setMediaItems(PlaylistAtual.itens.values.toList(), intent.getIntExtra("indice", 0), intent.getLongExtra("posicao", 0))
            c.prepare()
            c.play()
        }
    }

    override fun onStop() {
        super.onStop()
        vista.player = null
        futuro?.let { MediaController.releaseFuture(it) }
        futuro = null
        controle = null
    }

    private fun atualizarTopo() {
        val c = controle ?: return
        val item = c.currentMediaItem ?: return
        titulo.text = item.mediaMetadata.title ?: ""
        val n = c.mediaItemCount
        sub.text = listOfNotNull(
            item.mediaMetadata.artist?.toString(),
            if (n > 0) "${c.currentMediaItemIndex + 1} de $n" else null
        ).joinToString("  ·  ")
        val ok = Progresso.de(this, item.mediaId).concluido
        concluida.text = if (ok) "Concluída" else "Concluir"
        concluida.setTextColor(if (ok) Color.parseColor("#04101F") else Color.WHITE)
        concluida.background = Ui.fundo(
            if (ok) Color.parseColor("#5BD08A") else Color.parseColor("#33FFFFFF"), dp(18).toFloat()
        )
        concluida.setCompoundDrawablesRelativeWithIntrinsicBounds(getDrawable(R.drawable.ms_check)?.apply {
            setTint(if (ok) Color.parseColor("#04101F") else Color.WHITE)
            setBounds(0, 0, dp(18), dp(18))
        }, null, null, null)
    }

    private fun alternarConcluida() {
        val id = controle?.currentMediaItem?.mediaId ?: return
        val ok = !Progresso.de(this, id).concluido
        Progresso.marcar(this, id, ok)
        atualizarTopo()
        Ui.aviso(this, if (ok) "Aula marcada como concluída" else "Aula marcada como não concluída")
    }

    /** Lista da playlist: seções, vídeos, concluídos e o que está tocando. */
    private fun mostrarLista() {
        val c = controle ?: return
        val folha = BottomSheetDialog(this)
        val lista = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(4), 0, dp(24)) }
        lista.addView(Ui.texto(this, PlaylistAtual.nomeCapitulo.ifBlank { "Playlist" }, 18f, R.color.mp_texto, true).apply {
            setPadding(dp(20), dp(4), dp(20), dp(2))
        })
        val ids = (0 until c.mediaItemCount).map { c.getMediaItemAt(it).mediaId }
        val feitos = ids.count { Progresso.de(this, it).concluido }
        lista.addView(Ui.texto(this, "$feitos de ${ids.size} concluídas", 13f, R.color.mp_texto2).apply {
            setPadding(dp(20), 0, dp(20), dp(10))
        })
        var secaoAnterior = ""
        var linhaAtual: View? = null
        for (i in 0 until c.mediaItemCount) {
            val item = c.getMediaItemAt(i)
            val secao = PlaylistAtual.secaoDe[item.mediaId] ?: item.mediaMetadata.artist?.toString().orEmpty()
            if (secao != secaoAnterior) {
                secaoAnterior = secao
                lista.addView(Ui.rotulo(this, secao).apply { setPadding(dp(20), dp(14), dp(20), dp(6)) })
            }
            val atual = i == c.currentMediaItemIndex
            val e = Progresso.de(this, item.mediaId)
            val linha = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(8), dp(16), dp(8))
                if (atual) background = Ui.fundo(Ui.cor(context, R.color.mp_destaque_suave), 0f)
                else background = TypedValue().let { tv -> theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true); getDrawable(tv.resourceId) }
            }
            val marca = ImageButton(this).apply {
                setImageResource(if (e.concluido) R.drawable.ms_check_circulo else R.drawable.ms_circulo)
                imageTintList = ColorStateList.valueOf(Ui.cor(context, if (e.concluido) R.color.mp_ok else R.color.mp_texto2))
                background = TypedValue().let { tv -> theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true); getDrawable(tv.resourceId) }
                setPadding(dp(8), dp(8), dp(8), dp(8))
                contentDescription = "Concluída"
                setOnClickListener {
                    val ok = !Progresso.de(context, item.mediaId).concluido
                    Progresso.marcar(context, item.mediaId, ok)
                    setImageResource(if (ok) R.drawable.ms_check_circulo else R.drawable.ms_circulo)
                    imageTintList = ColorStateList.valueOf(Ui.cor(context, if (ok) R.color.mp_ok else R.color.mp_texto2))
                    atualizarTopo()
                }
            }
            linha.addView(marca, LinearLayout.LayoutParams(dp(40), dp(40)))
            val t = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(6), 0, 0, 0) }
            t.addView(Ui.texto(this, item.mediaMetadata.title ?: "", 14.5f, if (atual) R.color.mp_destaque else R.color.mp_texto, atual).apply {
                maxLines = 2; ellipsize = TextUtils.TruncateAt.END
            })
            val restante = if (!e.concluido && e.posicao > 5000) "parou em ${Nomes.tempo((e.posicao / 1000).toInt())}" else null
            val meta = listOfNotNull(if (atual) "Tocando agora" else null, restante).joinToString("  ·  ")
            if (meta.isNotEmpty()) t.addView(Ui.texto(this, meta, 12f, R.color.mp_texto2))
            linha.addView(t, LinearLayout.LayoutParams(0, -2, 1f))
            if (atual) linha.addView(ImageView(this).apply {
                setImageResource(R.drawable.ms_play)
                imageTintList = ColorStateList.valueOf(Ui.cor(context, R.color.mp_destaque))
            }, LinearLayout.LayoutParams(dp(20), dp(20)))
            linha.setOnClickListener {
                val p = Progresso.de(this, item.mediaId)
                val pos = if (!p.concluido && (p.duracao == 0L || p.posicao < p.duracao * 95 / 100)) p.posicao else 0L
                c.seekTo(i, pos)
                c.play()
                folha.dismiss()
            }
            if (atual) linhaAtual = linha
            lista.addView(linha)
        }
        val rolagem = ScrollView(this).apply { addView(lista) }
        folha.setContentView(rolagem)
        folha.behavior.peekHeight = (resources.displayMetrics.heightPixels * 0.6).toInt()
        folha.show()
        linhaAtual?.let { l -> rolagem.post { rolagem.scrollTo(0, (l.top - dp(120)).coerceAtLeast(0)) } }
    }
}
