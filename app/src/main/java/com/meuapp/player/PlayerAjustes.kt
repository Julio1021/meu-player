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


// Player da playlist: velocidade, timer, qualidade, baixar este vídeo, pCloud e marcar como concluída.
// Funções da PlaylistPlayerActivity separadas por assunto (o estado continua na Activity).

internal fun PlaylistPlayerActivity.nomeVelocidade(v: Float) = ControlesNotif.nomeVelocidade(v)

internal fun PlaylistPlayerActivity.passos(v: Float) = Math.round(v * 20f).coerceIn(VEL_MIN, VEL_MAX)

internal fun PlaylistPlayerActivity.atualizarVelocidade() {
    val v = controle?.playbackParameters?.speed ?: Velocidade.para(this, PlaylistAtual.slug)
    // com "Pular silêncios" ligado o botão fica aceso, com o símbolo dele
    val silencio = Silencio.ligado(this)
    pinte(pVelocidade, nomeVelocidade(v), if (silencio) R.drawable.ms_silencio else R.drawable.ms_velocidade, v != 1f || silencio)
    (pVelocidade.icone.parent?.parent as? View)?.contentDescription = "Velocidade ${nomeVelocidade(v)}" + if (silencio) ", pulando silêncios" else ""
    if (temChipVelocidade) {
        chipVelocidade.text = nomeVelocidade(v)
        chipVelocidade.background = Ui.fundo(Color.parseColor(if (v != 1f || silencio) "#66FFFFFF" else "#33FFFFFF"), dp(16).toFloat())
    }
}

/** Ao abrir uma playlist: a velocidade do curso (se ele tem a sua) ou a geral. */
internal fun PlaylistPlayerActivity.aplicarVelocidadeDoCurso(c: MediaController) {
    val v = Velocidade.para(this, PlaylistAtual.slug)
    if (kotlin.math.abs(c.playbackParameters.speed - v) > 0.001f) c.setPlaybackSpeed(v)
}

internal fun PlaylistPlayerActivity.definirVelocidade(passo: Int) {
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
internal fun PlaylistPlayerActivity.escolherVelocidade() {
    val c = controle ?: return
    var passo = passos(c.playbackParameters.speed)
    val slug = PlaylistAtual.slug
    val folha = Folha(this)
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
    val barra = (if (VidroProfundo.claro) DeslizanteVidro(this) else com.google.android.material.slider.Slider(this)).apply {
        valueFrom = VEL_MIN.toFloat(); valueTo = VEL_MAX.toFloat(); stepSize = 1f
        isTickVisible = false
        if (VidroProfundo.ligado && !VidroProfundo.claro) setCustomThumbDrawable(cursorVidro(this@escolherVelocidade))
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
        if (VidroProfundo.ligado) VidroProfundo.toque(this)
    }
    val rolagemAtalhos = FilaVidro(this).apply { addView(atalhosL) }
    caixa.addView(rolagemAtalhos, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

    // linha 4: só neste curso
    val nomeCurso = runCatching { CursoApi.cursos(this).firstOrNull { it.first == slug }?.second }.getOrNull()?.takeIf { it.isNotBlank() && it != slug }
    val soCurso = com.google.android.material.materialswitch.MaterialSwitch(this).apply {
        text = "Só neste curso" + (nomeCurso?.let { " · ${it.take(40)}" } ?: "")
        textSize = 13.5f; setTextColor(cor(R.color.mp_texto2))
        isChecked = Velocidade.doCurso(this@escolherVelocidade, slug) != null
        isEnabled = slug.isNotBlank()
    }
    caixa.addView(soCurso, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })

    // linha 5: pular silêncios, com a intensidade
    val pararTempo = linhaSilencio(caixa)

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
            t.setTextColor(if (!sel) cor(R.color.mp_texto) else if (VidroProfundo.ligado) VidroProfundo.TINTA else cor(R.color.mp_sobre_destaque))
            t.background = if (!VidroProfundo.ligado) Ui.fundo(if (sel) cor(R.color.mp_destaque) else cor(R.color.mp_superficie2), dp(16).toFloat())
                else if (sel) VidroProfundo.gema(this, VidroProfundo.LIMAO, dp(17).toFloat()) else VidroProfundo.botao(this, dp(17).toFloat())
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

    // deitado (tela baixa) o painel rola; em pé cabe inteiro
    folha.setContentView(androidx.core.widget.NestedScrollView(this).apply { addView(caixa) })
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
    folha.setOnDismissListener { velocidadeAoMudar = null; pararTempo() }
    folha.show()
}

/** "Pular silêncios" no painel da velocidade: chave, intensidade e o tempo poupado. Devolve o que para o contador. */
private fun PlaylistPlayerActivity.linhaSilencio(caixa: LinearLayout): () -> Unit {
    caixa.addView(View(this).apply { background = Ui.linha(this@linhaSilencio) }, LinearLayout.LayoutParams(-1, dp(1)).apply { topMargin = dp(8); bottomMargin = dp(6) })
    val linha = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(48) }
    linha.addView(ImageView(this).apply {
        setImageResource(R.drawable.ms_silencio); imageTintList = ColorStateList.valueOf(cor(R.color.mp_texto2))
    }, LinearLayout.LayoutParams(dp(22), dp(22)).apply { rightMargin = dp(12) })
    val textos = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    textos.addView(Ui.texto(this, "Pular silêncios", 15f, R.color.mp_texto, true))
    val sub = Ui.texto(this, "", 12.5f, R.color.mp_texto2)
    textos.addView(sub)
    linha.addView(textos, LinearLayout.LayoutParams(0, -2, 1f))
    val chave = com.google.android.material.materialswitch.MaterialSwitch(this).apply {
        isChecked = Silencio.ligado(this@linhaSilencio); contentDescription = "Pular silêncios"
    }
    linha.addView(chave)
    linha.setOnClickListener { chave.toggle() }
    caixa.addView(linha)

    val niveis = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    val botoes = Silencio.niveis.mapIndexed { i, n ->
        TextView(this).apply {
            text = n.nome; textSize = 14f; gravity = Gravity.CENTER; setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(6), dp(9), dp(6), dp(9))
            if (VidroProfundo.ligado) VidroProfundo.toque(this)
            niveis.addView(this, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(3), dp(6), dp(3), dp(3)) })
            contentDescription = "Intensidade ${n.nome}: ${n.desc}"
            tag = i
        }
    }
    caixa.addView(niveis, LinearLayout.LayoutParams(-1, -2))

    fun mostrar() {
        val ligado = chave.isChecked; val atual = Silencio.nivel(this)
        val poupado = Silencio.naAulaMs()
        sub.text = if (!ligado) "Encurta as pausas do professor, sem mudar a voz"
            else Silencio.niveis[atual].desc + if (poupado >= 1000) "\nPoupou ${Silencio.tempo(poupado)} nesta aula" else ""
        niveis.visibility = if (ligado) View.VISIBLE else View.GONE
        botoes.forEach { t ->
            val sel = t.tag == atual
            t.isSelected = sel
            t.setTextColor(if (!sel) cor(R.color.mp_texto) else if (VidroProfundo.ligado) VidroProfundo.TINTA else cor(R.color.mp_sobre_destaque))
            t.background = if (!VidroProfundo.ligado) Ui.fundo(cor(if (sel) R.color.mp_destaque else R.color.mp_superficie2), dp(16).toFloat())
                else if (sel) VidroProfundo.gema(this, VidroProfundo.LIMAO, dp(17).toFloat()) else VidroProfundo.botao(this, dp(17).toFloat())
        }
    }
    botoes.forEach { t -> t.setOnClickListener {
        t.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
        Silencio.definirNivel(this, t.tag as Int); mostrar()
    } }
    chave.setOnCheckedChangeListener { _, sim ->
        chave.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
        Silencio.ligar(this, sim); atualizarVelocidade(); mostrar()
    }
    mostrar()
    // o tempo poupado sobe com o painel aberto
    val relogio = object : Runnable { override fun run() { if (chave.isChecked) mostrarTempo(sub); caixa.postDelayed(this, 1000) } }
    caixa.postDelayed(relogio, 1000)
    return { caixa.removeCallbacks(relogio) }
}

private fun PlaylistPlayerActivity.mostrarTempo(sub: TextView) {
    val p = Silencio.naAulaMs()
    if (p >= 1000) sub.text = Silencio.niveis[Silencio.nivel(this)].desc + "\nPoupou ${Silencio.tempo(p)} nesta aula"
}

internal fun PlaylistPlayerActivity.mudarPasso(p: Int, guardar: (Int) -> Unit) {
    val n = p.coerceIn(VEL_MIN, VEL_MAX)
    guardar(n)
    definirVelocidade(n)
    velocidadeAoMudar?.invoke(n)
}

/** Botão de ajuste fino: um toque muda 0,05; segurando, repete (cada vez mais rápido). */
@android.annotation.SuppressLint("ClickableViewAccessibility")
internal fun PlaylistPlayerActivity.botaoAjuste(txt: String, desc: String, passo: () -> Unit) =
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

// ---- baixar este vídeo
internal fun PlaylistPlayerActivity.estadoDownload(): BaixarCapitulo.Estado? {
    val id = controle?.currentMediaItem?.mediaId ?: return null
    val v = PlaylistAtual.secoes.flatMap { it.videos }.firstOrNull { it.id == id } ?: return null
    return BaixarCapitulo.estados(this, listOf(v))[id]
}

internal fun PlaylistPlayerActivity.atualizarBaixar() {
    val e = estadoDownload()
    when (e?.situacao) {
        BaixarCapitulo.Situacao.BAIXADO -> pinte(pBaixar, "Baixado", R.drawable.ms_check_circulo, true, R.color.mp_ok)
        BaixarCapitulo.Situacao.BAIXANDO -> pinte(pBaixar, "${e.progresso}%", R.drawable.ms_baixar, true)
        BaixarCapitulo.Situacao.NA_FILA -> pinte(pBaixar, if (e?.item?.status == Downloads.AGUARDANDO_WIFI) "No Wi-Fi" else "Na fila", R.drawable.ms_baixar, true)
        BaixarCapitulo.Situacao.FALHOU -> pinte(pBaixar, "Falhou", R.drawable.ms_baixar, true, R.color.mp_erro)
        else -> pinte(pBaixar, "Baixar", R.drawable.ms_baixar, false)
    }
}

internal fun PlaylistPlayerActivity.baixarEste() {
    if (Terabox.eh(PlaylistAtual.slug)) { Ui.aviso(this, "As aulas do TeraBox, por enquanto, são só para assistir"); return }
    val id = controle?.currentMediaItem?.mediaId ?: return
    val e = estadoDownload()
    when (e?.situacao) {
        BaixarCapitulo.Situacao.BAIXADO -> { Ui.aviso(this, "Este vídeo já está no celular"); return }
        BaixarCapitulo.Situacao.NA_FILA, BaixarCapitulo.Situacao.BAIXANDO -> {
            // esperando o Wi-Fi: oferece baixar já pelos dados
            if (e?.item?.status == Downloads.AGUARDANDO_WIFI) Janela(this)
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
        Janela(this)
            .setTitle("Baixar este vídeo")
            .setMessage("Você está nos dados móveis. O vídeo pode esperar o Wi-Fi (baixa sozinho quando conectar) ou baixar agora pelos dados.")
            .setPositiveButton("No Wi-Fi") { _, _ -> baixarEsteAgora(id, false) }
            .setNeutralButton("Agora pelos dados") { _, _ -> baixarEsteAgora(id, true) }
            .setNegativeButton("Cancelar", null).show()
        return
    }
    baixarEsteAgora(id, false)
}

internal fun PlaylistPlayerActivity.baixarEsteAgora(id: String, pelosDados: Boolean) {
    val cap = CapituloCurso(PlaylistAtual.chapterId, PlaylistAtual.nomeCapitulo, 0, emptyList(), emptySet(), emptyMap(), 0)
    val nivel = if (VkEnvio.exigeMelhor(this, PlaylistAtual.slug) || OkEnvio.exigeMelhor(this, PlaylistAtual.slug)) Qualidade.MAX else Qualidade.paraBaixar(this)
    val n = BaixarCapitulo.enfileirar(this, PlaylistAtual.slug, cap, PlaylistAtual.secoes, nivel, apenas = setOf(id), pelosDados = pelosDados)
    if (n > 0 && SoWifi.perguntar(this) && !pelosDados) { Ui.aviso(this, "Na fila: baixa quando conectar no Wi-Fi"); atualizarBaixar(); return }
    Ui.aviso(this, if (n > 0) "Baixando este vídeo (${if (nivel == Qualidade.MAX) "melhor qualidade" else Qualidade.nome(nivel).lowercase()})" else "Não consegui baixar este vídeo")
    atualizarBaixar()
}

internal fun PlaylistPlayerActivity.atualizarTimer() {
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
internal fun PlaylistPlayerActivity.escolherTimer() {
    val s = PlaylistService.instancia ?: run { Ui.aviso(this, "Comece a tocar uma aula primeiro"); return }
    val ativo = s.timerFimDaAula || s.timerRestante() != null
    val opcoes = (if (ativo) listOf("Desligar o timer" to -2) else emptyList()) + listOf(
        "15 minutos" to 15, "30 minutos" to 30, "45 minutos" to 45, "1 hora" to 60, "1 hora e meia" to 90, "Fim desta aula" to -1
    )
    Janela(this)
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

/** A conversão do pCloud precisa do login do site: entrar (uma vez), tocar o original ou não. */
internal fun PlaylistPlayerActivity.perguntarSitePcloud(c: MediaController, id: Long): Boolean {
    if (perguntando) return true
    perguntando = true
    erroPainel.visibility = View.GONE
    val gasto = PcloudCurso.mbPorHora(id)?.let { mb ->
        if (mb >= 1024) " (cerca de %.1f GB por hora)".format(mb / 1024.0) else " (cerca de $mb MB por hora)"
    } ?: ""
    Janela(this)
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
internal fun PlaylistPlayerActivity.perguntarOriginalPcloud(): Boolean {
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
    Janela(this)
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

internal fun PlaylistPlayerActivity.atualizarQualidade() {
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
internal fun PlaylistPlayerActivity.escolherQualidade() {
    val modos = Qualidade.modos
    // TeraBox: uma linha a mais, para comparar com o arquivo original
    val conferir = Terabox.eh(PlaylistAtual.slug)
    val nomes = Qualidade.descricoes(this).let { if (conferir) it + (if (Terabox.originalLigado(this)) "TeraBox, sem 720p em partes: usar o original no Wi-Fi (LIGADO)" else "TeraBox, sem 720p em partes: usar o original no Wi-Fi (desligado)") +
        "Conferir se esta aula está na melhor qualidade…" else it }
    val rede = if (Qualidade.redeMedida(this)) "dados móveis" else "Wi-Fi"
    Janela(this)
        .setTitle("Qualidade  ·  agora: ${Qualidade.nome(Qualidade.efetiva(this)).lowercase()} ($rede)")
        .setSingleChoiceItems(nomes, modos.indexOf(Qualidade.modo(this))) { d, i ->
            if (i == modos.size) {
                d.dismiss()
                val ligar = !Terabox.originalLigado(this)
                Terabox.definirOriginal(this, ligar)
                PlaylistService.instancia?.trocarOriginalTerabox()
                Ui.aviso(this, if (!ligar) "TeraBox: só vídeo em partes, na maior que a conta liberar"
                    else if (Qualidade.efetiva(this) != Qualidade.MAX || Qualidade.redeMedida(this)) "O original toca no Wi-Fi, na qualidade Automática ou Máxima" else "TeraBox: em partes se houver 720p; senão, o original")
                return@setSingleChoiceItems
            }
            if (i > modos.size) { d.dismiss(); conferirQualidadeTerabox(); return@setSingleChoiceItems }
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

/** TeraBox: tocar o arquivo original da aula — só no Wi-Fi, mostrando o tamanho antes. */
internal fun PlaylistPlayerActivity.perguntarOriginalTerabox() {
    val id = controle?.currentMediaItem?.mediaId ?: return
    val u = PlaylistAtual.itens[id]?.localConfiguration?.uri?.toString()?.takeIf { Terabox.ehPseudo(it) } ?: return
    fun janela() = Janela(this)
    if (Qualidade.redeMedida(this)) {
        janela().setTitle("Conecte ao Wi-Fi").setMessage("O arquivo original é grande e só toca no Wi-Fi.").setPositiveButton("Ok", null).show()
        return
    }
    val d = janela().setTitle("Abrindo o original…").setMessage("Conferindo o arquivo no TeraBox.").setNegativeButton("Cancelar", null).show()
    Thread {
        val r = runCatching { Terabox.abrirOriginal(applicationContext, u) }
        runOnUiThread {
            if (isDestroyed || !d.isShowing) return@runOnUiThread
            d.dismiss()
            if (controle?.currentMediaItem?.mediaId != id) return@runOnUiThread
            r.onFailure { e ->
                Registro.info(applicationContext, "TeraBox", "original não abriu: ${e.message}")
                janela().setTitle("Não deu para abrir o original").setMessage(e.message ?: "Erro desconhecido.").setPositiveButton("Ok", null).show()
            }
            r.onSuccess { (_, bytes) ->
                janela().setTitle("Tocar o arquivo original?")
                    .setMessage((if (bytes > 0) "Ele tem ${HlsCliente.tamanhoTexto(bytes)}. " else "") +
                        "O player carrega aos poucos, só no Wi-Fi. Se o Wi-Fi cair, o app volta ao vídeo em partes e não usa os dados móveis para o original.")
                    .setPositiveButton("Tocar") { _, _ -> erroPainel.visibility = View.GONE; PlaylistService.instancia?.tocarOriginalTerabox() }
                    .setNegativeButton("Cancelar", null).show()
            }
        }
    }.start()
}

/** TeraBox: a aula está na melhor qualidade? Compara o que toca, o que o site entrega e o arquivo original. */
internal fun PlaylistPlayerActivity.conferirQualidadeTerabox() {
    val id = controle?.currentMediaItem?.mediaId ?: return
    val u = PlaylistAtual.itens[id]?.localConfiguration?.uri?.toString()?.takeIf { Terabox.ehPseudo(it) } ?: return
    fun janela() = Janela(this)
    if (Qualidade.redeMedida(this)) {
        janela().setTitle("Conecte ao Wi-Fi").setMessage("A conferência só roda no Wi-Fi, para não gastar os dados móveis.").setPositiveButton("Ok", null).show()
        return
    }
    var cancelado = false
    val d = janela().setTitle("Conferindo a qualidade…").setMessage("Pedindo as qualidades maiores e lendo o começo do arquivo original. A aula continua tocando.")
        .setNegativeButton("Cancelar", null).setOnDismissListener { cancelado = true }.show()
    Thread {
        val r = runCatching { TeraboxQualidade.conferir(applicationContext, u) }
        runOnUiThread {
            if (isDestroyed || cancelado) return@runOnUiThread
            d.dismiss()
            // trocou de aula no meio: a altura na tela já é de outra
            if (controle?.currentMediaItem?.mediaId != id) { Ui.aviso(this, "A aula mudou durante a conferência. Confira de novo"); return@runOnUiThread }
            r.onFailure { e -> janela().setTitle("Não deu para conferir").setMessage(e.message ?: "Erro desconhecido.").setPositiveButton("Ok", null).show() }
            r.onSuccess { x ->
                val vs = controle?.videoSize
                val tocando = if (vs != null && vs.width > 0 && vs.height > 0) minOf(vs.width, vs.height) else 0
                val maxima = Qualidade.efetiva(this) == Qualidade.MAX
                val (titulo, texto) = TeraboxQualidade.texto(x, tocando, maxima)
                val naTela = Terabox.ehOriginal(controle?.currentMediaItem?.localConfiguration?.uri?.toString())
                val porque = Terabox.motivoSemOriginal(id)?.let { "\n\nO original já tentou tocar nesta aula, mas $it." }.orEmpty().takeIf { !naTela }.orEmpty()
                val j = janela().setTitle(titulo).setMessage(texto + porque).setNegativeButton("Fechar", null)
                    .setNeutralButton("Copiar") { _, _ ->
                        getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(
                            android.content.ClipData.newPlainText("Qualidade", "Meu Player ${versaoApp(this)} · TeraBox\n$titulo\n\n$texto$porque\n\nConta: ${x.conta?.campos.orEmpty()}\nPedido do site conhecido: ${if (Terabox.conhecePedidoDoSite(this)) "sim" else "não"} · tocando o ${if (Terabox.ehOriginal(controle?.currentMediaItem?.localConfiguration?.uri?.toString())) "original" else "vídeo em partes"}"))
                        Ui.aviso(this, "Copiado")
                    }
                if (maxima && TeraboxQualidade.veredito(tocando, x.melhor, x.original) == TeraboxQualidade.Veredito.HA_MAIOR)
                    j.setPositiveButton("Tocar na maior") { _, _ -> PlaylistService.instancia?.renovarTerabox() }
                else if (!naTela && maxima && x.original >= 600 && tocando in 1 until x.original * 95 / 100)
                    j.setPositiveButton("Tocar em ${x.original}p") { _, _ ->
                        Terabox.definirOriginal(this, true)   // também esquece a falha anterior
                        PlaylistService.instancia?.tocarOriginalTerabox()
                    }
                j.show()
            }
        }
    }.start()
}

internal fun PlaylistPlayerActivity.alternarConcluida() {
    val id = controle?.currentMediaItem?.mediaId ?: return
    val ok = !Progresso.de(this, id).concluido
    Progresso.marcar(this, id, ok)
    PlaylistService.instancia?.aplicarControles()
    listaMontadaPara = -1
    atualizarTopo()
    Ui.aviso(this, if (ok) "Aula marcada como concluída" else "Aula marcada como não concluída")
}
