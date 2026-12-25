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
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors


// Player da playlist: lista de vídeos, renomear, atalhos "Topo" e "Tocando agora".
// Funções da PlaylistPlayerActivity separadas por assunto (o estado continua na Activity).

/** Monta as linhas da playlist (seções, vídeos, concluídos, tocando agora). */
internal fun PlaylistPlayerActivity.montarLinhas(destino: LinearLayout, aoTocar: () -> Unit): View? {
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
            background = Ui.cartaoLista(this@montarLinhas, temAtual)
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
            background = if (atual) Ui.fundo(Ui.corAtivo(this@montarLinhas), 0f) else fundoToque(false)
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
            val rotulo = t.getChildAt(0) as? TextView
            MaterialAlertDialogBuilder(this)
                .setTitle(item.mediaMetadata.title?.toString()?.take(80) ?: "Aula")
                .setItems(arrayOf("Renomear", "Consertar esta aula no VK")) { _, op ->
                    if (op == 0) renomearVideo(i, rotulo) else consertarAulaVk(item)
                }
                .show()
            true
        }
        if (atual) linhaAtual = linha
        caixa.addView(linha)
      }
    }
    destino.addView(View(this), LinearLayout.LayoutParams(-1, dp(16)))
    return linhaAtual
}

/** Posição de uma linha (que fica dentro do cartão da seção) em relação à lista. */
internal fun PlaylistPlayerActivity.topoNaLista(v: View, lista: View): Int {
    var y = 0; var atual: View? = v
    while (atual != null && atual !== lista) { y += atual.top; atual = atual.parent as? View }
    return y
}

/** VK: muda o nome do vídeo na conta e na playlist, sem parar o que está tocando. */
internal fun PlaylistPlayerActivity.renomearVideo(indice: Int, rotulo: TextView?) {
    val c = controle ?: return
    if (indice !in 0 until c.mediaItemCount) return
    val item = c.getMediaItemAt(indice)
    val atual = item.mediaMetadata.title?.toString().orEmpty()
    // número da posição na lista, com zeros conforme o tamanho dela ("5", "05", "005")
    val numero = numeroDaPosicao(indice + 1, c.mediaItemCount)
    val prefixo = "$numero - "
    val prefs = getSharedPreferences("ui", android.content.Context.MODE_PRIVATE)
    val comNumero = prefs.getBoolean("renomear_numero", true)
    // o assunto: o nome sem um número antigo na frente ("15 - Assunto" → "Assunto")
    val assunto = semNumeroNaFrente(atual)
    val campo = com.google.android.material.textfield.TextInputEditText(this).apply {
        val inicial = if (comNumero) assunto else atual
        setText(inicial); setSelection(0, inicial.length)   // tudo selecionado: digitar já troca
        setSingleLine(); imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
        inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        filters = arrayOf(android.text.InputFilter.LengthFilter(128))
    }
    val moldura = com.google.android.material.textfield.TextInputLayout(this).apply {
        hint = if (comNumero) "Assunto" else "Nome do vídeo"
        endIconMode = com.google.android.material.textfield.TextInputLayout.END_ICON_CLEAR_TEXT
        prefixText = if (comNumero) prefixo else null
        addView(campo)
    }
    val numeroCaixa = com.google.android.material.checkbox.MaterialCheckBox(this).apply {
        text = "Colocar o número da posição ($numero)"
        isChecked = comNumero
        setOnCheckedChangeListener { _, sim ->
            prefs.edit().putBoolean("renomear_numero", sim).apply()
            val txt = campo.text?.toString().orEmpty()
            moldura.prefixText = if (sim) prefixo else null
            moldura.hint = if (sim) "Assunto" else "Nome do vídeo"
            // ao ligar, um número já digitado na frente sai (o da posição entra no lugar)
            if (sim) semNumeroNaFrente(txt).let { if (it != txt) { campo.setText(it); campo.setSelection(it.length) } }
        }
    }
    val caixa = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(6), dp(20), 0)
        addView(moldura, LinearLayout.LayoutParams(-1, -2))
        addView(numeroCaixa, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(4) })
    }
    val d = com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
        .setTitle("Renomear vídeo ${indice + 1} de ${c.mediaItemCount}")
        .setMessage("O nome muda também no VK.")
        .setView(caixa)
        .setPositiveButton("Salvar", null)
        .setNegativeButton("Cancelar", null)
        .create()
    fun salvar() {
        val digitado = campo.text?.toString().orEmpty().replace(Regex("\\s+"), " ").trim()
        if (digitado.isEmpty()) { moldura.error = if (numeroCaixa.isChecked) "Digite o assunto" else "Digite um nome"; return }
        // com o número: "15 - Assunto" (um número digitado na frente é trocado pelo da posição)
        val novo = (if (numeroCaixa.isChecked) prefixo + semNumeroNaFrente(digitado) else digitado).take(128)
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
        campo.setSelection(0, campo.text?.length ?: 0)
        d.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
    }
    d.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
    d.show()
}

/** Número da posição com zeros pelo tamanho da lista: 5 (até 9), 05 (até 99), 005 (100 ou mais). */
internal fun numeroDaPosicao(posicao: Int, total: Int): String =
    posicao.toString().padStart(total.coerceAtLeast(posicao).toString().length, '0')

/**
 * Tira um número de posição da frente do nome: "15 - Assunto", "015 – Assunto", "7) Assunto",
 * "3. Assunto" → "Assunto". Não mexe em "Aula 04.5 - …" nem em "05.1 - …" (número com ponto e dígito).
 */
internal fun semNumeroNaFrente(nome: String): String {
    val t = nome.trim()
    val m = Regex("^\\d{1,4}\\s*(?:[-–—)]|\\.(?=\\s))\\s*").find(t) ?: return t
    val resto = t.substring(m.range.last + 1).trim()
    return resto.ifEmpty { t }
}

internal fun PlaylistPlayerActivity.montarAtalhosLista(moldura: FrameLayout) {
    val destaque = cor(R.color.mp_destaque)
    atalhoAtual = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(14), 0, dp(16), 0)
        // cor sólida do tema (igual ao botão de topo): nada da lista aparece por trás
        background = Ui.fundo(destaque or 0xFF000000.toInt(), dp(22).toFloat())
        foreground = Ui.toqueSobre(destaque, dp(22).toFloat())
        elevation = dp(6).toFloat()
        contentDescription = "Ir para a aula que está tocando"
        addView(ImageView(this@montarAtalhosLista).apply {
            setImageResource(R.drawable.ms_play); imageTintList = ColorStateList.valueOf(cor(R.color.mp_sobre_destaque))
        }, LinearLayout.LayoutParams(dp(18), dp(18)))
        addView(TextView(this@montarAtalhosLista).apply {
            text = "Tocando agora"; textSize = 13.5f; setTextColor(cor(R.color.mp_sobre_destaque)); setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(6), 0, 0, 0)
        })
        setOnClickListener { irParaAtual() }
    }
    // voltar ao topo: tocar sobe a lista; segurar 1,8 s fecha um anel em volta e trava a tela
    atalhoTopo = BotaoSegurar(this, R.drawable.ms_topo, cor(R.color.mp_sobre_destaque)).apply {
        background = Ui.fundo(destaque or 0xFF000000.toInt(), dp(24).toFloat())
        foreground = Ui.toqueSobre(destaque, dp(24).toFloat())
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
internal fun PlaylistPlayerActivity.atualizarAtalhos() {
    if (!temAtalhos) return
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

internal fun PlaylistPlayerActivity.mostrarAtalho(v: View, mostrar: Boolean) {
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

internal fun PlaylistPlayerActivity.irParaAtual() {
    val l = linhaAtualInline ?: return
    atalhoAtual.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
    painel.smoothScrollTo(0, (topoNaLista(l, listaInline) + listaInline.top - dp(140)).coerceAtLeast(0))
}

internal fun PlaylistPlayerActivity.montarListaInline() {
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
internal fun PlaylistPlayerActivity.mostrarLista() {
    val c = controle ?: return
    val folha = BottomSheetDialog(this)
    val lista = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(4), 0, dp(24)) }
    lista.addView(Ui.texto(this, PlaylistAtual.nomeCapitulo.ifBlank { "Playlist" }, 18f, R.color.mp_texto, true).apply {
        if (PlaylistAtual.slug.isNotBlank()) {
            setCompoundDrawablesRelative(Plataforma.logoTexto(this@mostrarLista, PlaylistAtual.slug, 22), null, null, null)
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


/**
 * VK: a aula está com o vídeo em partes quebrado no servidor. Explica o conserto (reenviar ao VK,
 * só no Wi-Fi) e põe na fila. Nada é apagado sem perguntar.
 */
internal fun PlaylistPlayerActivity.consertarAulaVk(item: androidx.media3.common.MediaItem) {
    val id = item.mediaId
    VkConserto.impedimento(this, id, PlaylistAtual.slug, PlaylistAtual.chapterId)?.let { motivo ->
        MaterialAlertDialogBuilder(this).setTitle("Consertar esta aula no VK").setMessage(motivo).setPositiveButton("Ok", null).show()
        return
    }
    VkConserto.obter(this, id.removePrefix("vk-"))?.let { t ->
        MaterialAlertDialogBuilder(this).setTitle("Já está sendo consertada")
            .setMessage("Agora: ${VkConserto.nomeFase(t.optString("f"))}. Acompanhe pela notificação.")
            .setPositiveButton("Ok", null).show()
        return
    }
    val titulo = item.mediaMetadata.title?.toString().orEmpty()
    val dur = PlaylistAtual.duracoes[id] ?: 0
    MaterialAlertDialogBuilder(this)
        .setTitle("Consertar esta aula no VK")
        .setMessage("O VK só refaz o vídeo em partes de uma aula quando ela é enviada de novo. O app vai:\n\n" +
            "1. Baixar o arquivo da aula na melhor qualidade\n" +
            "2. Enviar de novo ao VK (privado, mesmo nome, mesma lista)\n" +
            "3. Esperar o VK preparar e conferir se toca\n" +
            "4. Pôr na mesma posição da lista, com o progresso da aula\n\n" +
            "Baixar e enviar só acontecem no Wi-Fi: nos dados móveis, ele espera. " +
            (if (dur > 0) "A aula tem ${Nomes.tempo(dur)}; o gasto é o tamanho dela duas vezes (baixar e enviar). " else "O gasto é o tamanho da aula duas vezes (baixar e enviar). ") +
            "Acompanhe pela notificação.\n\nNo fim, o app pergunta se pode apagar o vídeo antigo. Antes disso, nada é apagado.")
        .setPositiveButton("Consertar") { _, _ ->
            VkConserto.pedir(this, id, titulo, PlaylistAtual.slug, PlaylistAtual.chapterId, dur)
            Ui.aviso(this, if (SoWifi.naWifi(this)) "Conserto começou — acompanhe pela notificação" else "Conserto na fila — começa quando o celular estiver no Wi-Fi")
        }
        .setNegativeButton("Cancelar", null)
        .show()
}
