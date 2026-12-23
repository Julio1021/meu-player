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


// Player da playlist: trava de toque (cadeado) na tela cheia.
// Funções da PlaylistPlayerActivity separadas por assunto (o estado continua na Activity).

internal fun PlaylistPlayerActivity.montarTrava() {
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
        addView(TextView(this@montarTrava).apply {
            text = "Toque para destravar"; textSize = 14f; setTypeface(typeface, Typeface.BOLD); setTextColor(Color.WHITE)
        })
        setOnClickListener { destravar() }
    }
    trava.addView(cadeado, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(36) })
    areaVideo.addView(trava, FrameLayout.LayoutParams(-1, -1))
}

internal fun PlaylistPlayerActivity.travar() {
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
internal fun PlaylistPlayerActivity.encaixarTrava() {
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

internal fun PlaylistPlayerActivity.mostrarCadeado() {
    if (!travado) return
    cadeado.visibility = View.VISIBLE
    cadeado.animate().cancel(); cadeado.alpha = 1f
    cadeado.removeCallbacks(esconderCadeado); cadeado.postDelayed(esconderCadeado, 2500)
}

/** Com a trava ligada, o botão do fone (com a tela apagada) só acende a tela de bloqueio. */
internal fun PlaylistPlayerActivity.sobreBloqueio(sim: Boolean) { Despertar.ativo = sim }

internal fun PlaylistPlayerActivity.destravar() {
    if (!travado || abrindo) return
    abrindo = true
    cadeado.removeCallbacks(esconderCadeado)
    cadeadoMeio.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
    cadeadoMeio.abrir { abrindo = false; destravarDeVez() }
}

internal fun PlaylistPlayerActivity.destravarDeVez() {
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
    if (temAtalhoTopo) atalhoTopo.reiniciar()
    botaoFoneSegurar?.reiniciar()
    painel.post { atualizarAtalhos() }
    if (!emPip) {
        topo.visibility = View.VISIBLE
        vista.useController = !(temASeguir && aSeguir.visibility == View.VISIBLE)
        if (vista.useController) vista.showController()
    }
}
