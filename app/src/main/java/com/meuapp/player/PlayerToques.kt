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


// Player da playlist: dois toques para pular, segurar para 2x.
// Funções da PlaylistPlayerActivity separadas por assunto (o estado continua na Activity).

/** -1 = terço esquerdo, 1 = terço direito, 0 = meio (o meio fica com o player). */
internal fun PlaylistPlayerActivity.ladoDe(x: Float): Int {
    val w = vista.width.takeIf { it > 0 } ?: return 0
    return when { x < w * 0.38f -> -1; x > w * 0.62f -> 1; else -> 0 }
}

internal fun PlaylistPlayerActivity.montarToquesDuplos() {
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

internal fun PlaylistPlayerActivity.soltar2x() {
    if (!segurando2x) return
    controle?.setPlaybackSpeed(velAntes2x)
    // a mudança de volta chega pelo listener depois: só então deixa de ignorar
    pilula2x.visibility = View.GONE
    pilula2x.postDelayed({ segurando2x = false }, 400)
}

internal fun PlaylistPlayerActivity.cancelar2x() {
    vista.removeCallbacks(iniciar2x)
    soltar2x()
}

internal fun PlaylistPlayerActivity.pularPorToque(lado: Int) {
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
