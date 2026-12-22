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
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors


// Player da playlist: cartão "A seguir", fim do vídeo e do capítulo, painel de erro.
// Funções da PlaylistPlayerActivity separadas por assunto (o estado continua na Activity).

// ------------------------------------------------------------ "A seguir"

internal fun PlaylistPlayerActivity.montarASeguir() {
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
    aSeguirAcao.text = "Voltar ao capítulo"
    aSeguirCancelar.text = "Rever do início"
    exibirASeguir()
}

internal fun PlaylistPlayerActivity.exibirASeguir() {
    vista.hideController()
    vista.useController = false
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
    if (!::aSeguir.isInitialized || aSeguir.visibility != View.VISIBLE) return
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
