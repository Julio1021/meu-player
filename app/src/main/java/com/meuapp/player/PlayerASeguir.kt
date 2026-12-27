@file:OptIn(UnstableApi::class)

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


// Player da playlist: cartão "A seguir", fim do vídeo e do capítulo, painel de erro.
// Funções da PlaylistPlayerActivity separadas por assunto (o estado continua na Activity).

// ------------------------------------------------------------ "A seguir"

internal fun PlaylistPlayerActivity.montarASeguir() {
    aSeguir = FrameLayout(this).apply {
        setBackgroundColor(Color.parseColor("#D9000000"))
        visibility = View.GONE
        isClickable = true   // não deixa o toque passar para o player
    }
    // tudo centralizado: rótulo, [botão] coruja [botão], título, detalhes e (na tela grande) os botões embaixo
    val caixa = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(dp(14), dp(6), dp(14), dp(6))
    }
    aSeguirRotulo = TextView(this).apply {
        textSize = 12.5f; setTypeface(typeface, Typeface.BOLD); isAllCaps = true; letterSpacing = 0.08f
        setTextColor(Color.parseColor("#B3FFFFFF")); gravity = Gravity.CENTER
    }
    caixa.addView(aSeguirRotulo)
    aSeguirMeio = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        setPadding(0, dp(4), 0, dp(4))
    }
    aSeguirCentro = FrameLayout(this).apply {
        isClickable = true; isFocusable = true
        setOnClickListener { acaoASeguir() }
    }
    aSeguirAnel = com.google.android.material.progressindicator.CircularProgressIndicator(this).apply {
        isIndeterminate = false; max = 1000; progress = 0
        indicatorSize = dp(58); trackThickness = dp(4)
        setIndicatorColor(Color.WHITE); trackColor = Color.parseColor("#40FFFFFF")
    }
    aSeguirCentro.addView(aSeguirAnel, FrameLayout.LayoutParams(dp(58), dp(58), Gravity.CENTER))
    aSeguirIcone = ImageView(this).apply {
        imageTintList = ColorStateList.valueOf(Color.WHITE)
    }
    aSeguirCentro.addView(aSeguirIcone, FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER))
    aSeguirCoruja = CorujaView(this, Ui.cor(this, R.color.mp_destaque)).apply { visibility = View.GONE }
    aSeguirCentro.addView(aSeguirCoruja, FrameLayout.LayoutParams(-1, -1))
    aSeguirMeio.addView(aSeguirCentro, LinearLayout.LayoutParams(dp(58), dp(58)))
    caixa.addView(aSeguirMeio, LinearLayout.LayoutParams(-1, -2))
    aSeguirTitulo = TextView(this).apply {
        setTextColor(Color.WHITE); textSize = 16f; setTypeface(typeface, Typeface.BOLD)
        maxLines = 2; ellipsize = TextUtils.TruncateAt.END; gravity = Gravity.CENTER
    }
    aSeguirSub = TextView(this).apply {
        setTextColor(Color.parseColor("#B3FFFFFF")); textSize = 12.5f; gravity = Gravity.CENTER
        maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPadding(0, dp(2), 0, 0)
    }
    caixa.addView(aSeguirTitulo, LinearLayout.LayoutParams(-1, -2))
    caixa.addView(aSeguirSub, LinearLayout.LayoutParams(-1, -2))
    aSeguirBotoes = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
    caixa.addView(aSeguirBotoes, LinearLayout.LayoutParams(-1, -2))
    fun botao(acao: () -> Unit) = TextView(this).apply {
        setTextColor(Color.WHITE); textSize = 14f; setTypeface(typeface, Typeface.BOLD)
        setPadding(dp(14), dp(9), dp(14), dp(9)); maxLines = 1; gravity = Gravity.CENTER
        background = Ui.fundo(Color.parseColor("#33FFFFFF"), dp(18).toFloat())
        setOnClickListener { acao() }
    }
    aSeguirCancelar = botao { cancelarASeguir() }
    aSeguirAcao = botao { acaoASeguir() }
    aSeguir.addView(caixa, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
    areaVideo.addView(aSeguir, FrameLayout.LayoutParams(-1, -1))
    organizarASeguir()
    // girou a tela / entrou em tela cheia com o cartão aberto: reorganiza
    aSeguir.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
        if (bottom - top != oldBottom - oldTop && aSeguir.visibility == View.VISIBLE) aSeguir.post { organizarASeguir() }
    }
}

/**
 * Arruma o cartão "A seguir" conforme o espaço:
 * área baixa (celular em pé) = botões dos lados da coruja; área alta (tela cheia) = coruja maior e botões embaixo.
 */
internal fun PlaylistPlayerActivity.organizarASeguir() {
    if (!temASeguir) return
    val coruja = CorujaPref.ligada(this)
    val densidade = resources.displayMetrics.density
    val alturaDp = (if (areaVideo.height > 0) areaVideo.height else resources.displayMetrics.heightPixels) / densidade
    val alto = alturaDp >= 300
    val tam = when {
        !coruja -> 58
        alto -> (alturaDp - 140).toInt().coerceIn(140, 240)
        else -> (alturaDp - 84).toInt().coerceIn(72, 130)
    }
    aSeguirCoruja.visibility = if (coruja) View.VISIBLE else View.GONE
    aSeguirAnel.visibility = if (coruja) View.GONE else View.VISIBLE
    aSeguirIcone.visibility = if (coruja) View.GONE else View.VISIBLE
    aSeguirCentro.layoutParams = (aSeguirCentro.layoutParams as LinearLayout.LayoutParams).apply { width = dp(tam); height = dp(tam) }
    aSeguirTitulo.textSize = if (alto) 18f else 15f
    aSeguirTitulo.maxLines = if (alto) 2 else 1   // na área baixa, sobra espaço para a coruja maior
    aSeguirMeio.setPadding(0, dp(if (alto) 6 else 2), 0, dp(if (alto) 6 else 2))
    // tira os botões de onde estão e põe no lugar certo
    for (b in listOf(aSeguirCancelar, aSeguirAcao)) (b.parent as? android.view.ViewGroup)?.removeView(b)
    val margem = dp(if (alto) 10 else 12)
    for (b in listOf(aSeguirCancelar, aSeguirAcao)) {
        b.maxLines = if (alto) 1 else 2
        b.textSize = if (alto) 14.5f else 13.5f
        b.setPadding(dp(if (alto) 18 else 10), dp(9), dp(if (alto) 18 else 10), dp(9))
    }
    if (alto) {
        aSeguirBotoes.visibility = View.VISIBLE
        aSeguirBotoes.setPadding(0, dp(14), 0, 0)
        aSeguirBotoes.addView(aSeguirCancelar, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = margem / 2 })
        aSeguirBotoes.addView(aSeguirAcao, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = margem / 2 })
    } else {
        aSeguirBotoes.visibility = View.GONE
        aSeguirMeio.addView(aSeguirCancelar, 0, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = margem })
        aSeguirMeio.addView(aSeguirAcao, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = margem })
    }
}

/** O vídeo terminou (o player pausou no fim): mostra o próximo ou o fim do capítulo. */
internal fun PlaylistPlayerActivity.fimDoVideo() {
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
    aSeguirCoruja.modo = CorujaView.Modo.CONTANDO
    aSeguirCoruja.progresso = 0f
    aSeguirAcao.text = "Assistir agora"
    aSeguirCancelar.text = "Cancelar"
    exibirASeguir()
    contagem?.cancel()
    contagem = android.animation.ValueAnimator.ofInt(0, 1000).apply {
        duration = 7000   // contagem de 7 s
        interpolator = android.view.animation.LinearInterpolator()
        addUpdateListener { val v = it.animatedValue as Int; aSeguirAnel.progress = v; aSeguirCoruja.progresso = v / 1000f }
        addListener(object : android.animation.AnimatorListenerAdapter() {
            private var cancelada = false
            override fun onAnimationCancel(a: android.animation.Animator) { cancelada = true }
            override fun onAnimationEnd(a: android.animation.Animator) { if (!cancelada) acaoASeguir() }
        })
        start()
    }
}

internal fun PlaylistPlayerActivity.mostrarFimDoCapitulo() {
    val c = controle ?: return
    val ids = (0 until c.mediaItemCount).map { c.getMediaItemAt(it).mediaId }
    val feitos = ids.count { Progresso.de(this, it).concluido }
    fimDoCapitulo = true
    aSeguirRotulo.text = "Fim do capítulo"
    aSeguirTitulo.text = PlaylistAtual.nomeCapitulo.ifBlank { "Capítulo concluído" }
    aSeguirSub.text = "$feitos de ${ids.size} vídeos concluídos"
    aSeguirIcone.setImageResource(R.drawable.ms_check)
    aSeguirAnel.progress = 1000
    aSeguirCoruja.modo = CorujaView.Modo.FESTA
    aSeguirCoruja.progresso = 1f
    aSeguirAcao.text = "Voltar ao capítulo"
    aSeguirCancelar.text = "Rever do início"
    exibirASeguir()
}

internal fun PlaylistPlayerActivity.exibirASeguir() {
    vista.hideController()
    vista.useController = false
    organizarASeguir()
    topo.animate().alpha(0f).setDuration(150).start()
    aSeguir.alpha = 0f
    aSeguir.visibility = View.VISIBLE
    aSeguir.animate().alpha(1f).setDuration(220).start()
}

/** Toque principal: assistir o próximo agora, ou voltar ao capítulo no fim. */
internal fun PlaylistPlayerActivity.acaoASeguir() {
    val c = controle
    val fim = fimDoCapitulo
    esconderASeguir()
    if (fim) { finish(); return }
    if (c != null && c.hasNextMediaItem()) { c.seekToNextMediaItem(); c.play() }
}

/** "Cancelar" (fica pausado no fim) ou, no fim do capítulo, "Rever do início". */
internal fun PlaylistPlayerActivity.cancelarASeguir() {
    val fim = fimDoCapitulo
    PlaylistService.aSeguirCancelado = true
    esconderASeguir()
    val c = controle ?: return
    if (fim) { c.seekTo(0, 0); c.play() } else vista.showController()
}

internal fun PlaylistPlayerActivity.esconderASeguir() {
    contagem?.cancel()
    contagem = null
    fimDoCapitulo = false
    if (!temASeguir || aSeguir.visibility != View.VISIBLE) return
    aSeguir.visibility = View.GONE
    vista.useController = !emPip && !travado
    if (!emPip) topo.animate().alpha(1f).setDuration(150).start()
}

internal fun PlaylistPlayerActivity.montarErro() {
    erroPainel = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(dp(20), dp(16), dp(20), dp(12))
        // opaco e acima dos controles do vídeo: antes os botões apareciam por trás do texto
        background = Ui.fundo(Color.parseColor("#FA1B2129"), dp(18).toFloat(), dp(1), 0x26FFFFFF)
        elevation = dp(10).toFloat()
        visibility = View.GONE
    }
    erroTitulo = TextView(this).apply {
        text = "Não consegui tocar este vídeo"
        setTextColor(Color.WHITE); textSize = 15f; setTypeface(typeface, Typeface.BOLD); gravity = Gravity.CENTER
    }
    erroPainel.addView(erroTitulo)
    erroTxt = TextView(this).apply {
        setTextColor(Color.parseColor("#CCFFFFFF")); textSize = 12f; gravity = Gravity.CENTER
        setPadding(0, dp(4), 0, dp(10)); maxLines = 6; ellipsize = TextUtils.TruncateAt.END
    }
    erroPainel.addView(erroTxt)
    val acoes = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
    // celular estreito: letra e folgas um pouco menores, para os três botões caberem inteiros ("Pular" sumia)
    val estreito = resources.configuration.smallestScreenWidthDp.let { if (it < 345) 2 else if (it < 385) 1 else 0 }
    if (estreito > 0) erroPainel.setPadding(dp(14), dp(16), dp(14), dp(12))
    val vao = dp(if (estreito > 0) 6 else 8)
    fun acao(txt: String, principal: Boolean = false, f: () -> Unit) = TextView(this).apply {
        // "Tentar de novo" em destaque (branco); os outros, discretos
        text = txt; setTextColor(if (principal) Color.parseColor("#14181F") else Color.WHITE); textSize = 13.5f - estreito; setTypeface(typeface, Typeface.BOLD); maxLines = 1
        setPadding(dp(14 - 3 * estreito), dp(9), dp(14 - 3 * estreito), dp(9))
        background = Ui.fundo(if (principal) Color.WHITE else Color.parseColor("#2EFFFFFF"), dp(18).toFloat())
        isClickable = true
        setOnClickListener { f() }
    }
    acoes.addView(acao("Tentar de novo", principal = true) {
        erroPainel.visibility = View.GONE
        val s = PlaylistService.instancia
        if (erroVkDefeito && s != null) s.tentarDeNovoVk() else if (s?.tbEspera != null) s.conferirTerabox() else controle?.run { prepare(); play() }
    })
    // aula do VK com defeito no vídeo em partes: só troca se a pessoa pedir
    erroBtnArquivo = acao("Tocar pelo arquivo") {
        erroPainel.visibility = View.GONE
        if (PlaylistService.instancia?.tocarVkPeloArquivo() != true) Ui.aviso(this, "Não deu para trocar para o arquivo")
    }.apply { visibility = View.GONE }
    acoes.addView(erroBtnArquivo, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = vao })
    erroBtnCopiar = acao("Copiar detalhes") {
        getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(
            android.content.ClipData.newPlainText("Erro", "Meu Player ${versaoApp(this)}\n${erroTitulo.text}\n${erroTxt.text}\n${PlaylistService.instancia?.tbEspera?.let { it.detalhe + "\n" }.orEmpty()}${controle?.currentMediaItem?.localConfiguration?.uri}"))
        Ui.aviso(this, "Detalhes copiados")
    }
    acoes.addView(erroBtnCopiar, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = vao })
    acoes.addView(acao("Pular") {
        erroPainel.visibility = View.GONE
        controle?.run { if (hasNextMediaItem()) { seekToNextMediaItem(); prepare(); play() } }
    }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = vao })
    erroPainel.addView(acoes)
    // aula do VK com defeito: o conserto de verdade (reenviar ao VK, só no Wi-Fi)
    erroBtnConsertar = TextView(this).apply {
        text = "Consertar esta aula no VK"
        setTextColor(Color.WHITE); textSize = 13f; setTypeface(typeface, Typeface.BOLD); gravity = Gravity.CENTER
        paintFlags = paintFlags or android.graphics.Paint.UNDERLINE_TEXT_FLAG
        setPadding(dp(12), dp(12), dp(12), dp(4))
        visibility = View.GONE
        setOnClickListener { controle?.currentMediaItem?.let { consertarAulaVk(it) } }
    }
    erroPainel.addView(erroBtnConsertar)
    // TeraBox ainda preparando: tocar o que já saiu, ou o arquivo original (só no Wi-Fi, com o tamanho na pergunta)
    fun link(t: String, f: () -> Unit) = TextView(this).apply {
        text = t; setTextColor(Color.WHITE); textSize = 13f; setTypeface(typeface, Typeface.BOLD); gravity = Gravity.CENTER
        paintFlags = paintFlags or android.graphics.Paint.UNDERLINE_TEXT_FLAG
        setPadding(dp(8), dp(12), dp(8), dp(4))
        setOnClickListener { f() }
    }
    erroLinkParte = link("Tocar os minutos prontos") { erroPainel.visibility = View.GONE; PlaylistService.instancia?.tocarParteTerabox() }
    erroLinksTb = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; visibility = View.GONE
        addView(erroLinkParte)
        addView(link("Tocar o original…") { perguntarOriginalTerabox() })
    }
    erroPainel.addView(erroLinksTb)
    areaVideo.addView(erroPainel, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER).apply { (dp(if (estreito > 0) 8 else 16)).let { setMargins(it, 0, it, 0) } })
}
