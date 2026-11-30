package com.meuapp.player

import android.content.res.ColorStateList
import android.os.Bundle
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.progressindicator.LinearProgressIndicator

/** Playlist de um capítulo: seções, vídeos, concluídas e "Continuar". */
class CapituloActivity : AppCompatActivity() {

    private lateinit var corpo: LinearLayout
    private lateinit var slug: String
    private lateinit var capId: String
    private var cap: CapituloCurso? = null
    private var secoes: List<Secao>? = null
    private var progressoTxt: TextView? = null
    private var progressoBarra: LinearProgressIndicator? = null
    private var erro: String? = null

    private fun dp(v: Int) = Ui.dp(this, v.toFloat())
    private fun cor(id: Int) = Ui.cor(this, id)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        slug = intent.getStringExtra("slug") ?: run { finish(); return }
        capId = intent.getStringExtra("capitulo") ?: run { finish(); return }
        val raiz = FrameLayout(this).apply { setBackgroundColor(cor(R.color.mp_fundo)) }
        corpo = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(40))
        }
        val rolagem = ScrollView(this).apply { addView(corpo) }
        Ui.margensDoSistema(rolagem, topo = true, baixo = true)
        raiz.addView(rolagem, FrameLayout.LayoutParams(-1, -1))
        setContentView(raiz)
        carregar(atualizar = false)
    }

    override fun onResume() {
        super.onResume()
        if (secoes != null) montar() // atualiza concluídas e posições
    }

    private fun carregar(atualizar: Boolean) {
        erro = null
        montar()
        Thread {
            try {
                val ind = CursoApi.indice(this, slug, atualizar = false)
                val c = ind.capitulos.firstOrNull { it.chapterId == capId } ?: throw IllegalStateException("Capítulo não encontrado.")
                runOnUiThread { cap = c; montar() }
                val s = CursoApi.secoes(this, slug, c, atualizar) { feitos, total ->
                    runOnUiThread {
                        progressoTxt?.text = "Carregando as seções… $feitos de $total"
                        progressoBarra?.apply { isIndeterminate = false; max = total; progress = feitos }
                    }
                }
                runOnUiThread { secoes = s; montar() }
                // durações que faltam (Concursos): descobertas por trás, depois que a lista já apareceu
                CursoApi.completarDuracoesDoCapitulo(this, slug, s)?.let { novas ->
                    CursoApi.salvarResumo(this, slug, c.chapterId, novas)
                    runOnUiThread { if (!isDestroyed) { secoes = novas; montar() } }
                }
                CursoApi.baixarLegendas(this, s.flatMap { it.videos })
            } catch (e: Exception) {
                runOnUiThread {
                    erro = if (e is SemLogin) "Entre no site para carregar os vídeos (abra a aba Site e espere carregar)."
                        else e.message ?: "Não consegui carregar o capítulo."
                    montar()
                }
            }
        }.start()
    }

    private fun montar() {
        corpo.removeAllViews()
        progressoTxt = null; progressoBarra = null

        // barra de cima
        val topo = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        fun icone(id: Int, desc: String, acao: () -> Unit) = ImageButton(this).apply {
            setImageResource(id)
            imageTintList = ColorStateList.valueOf(cor(R.color.mp_texto))
            background = TypedValue().let { tv -> theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true); getDrawable(tv.resourceId) }
            contentDescription = desc
            setOnClickListener { acao() }
        }
        topo.addView(icone(R.drawable.ms_voltar, "Voltar") { finish() }, LinearLayout.LayoutParams(dp(44), dp(44)))
        topo.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        if (secoes != null) topo.addView(icone(R.drawable.ms_atualizar, "Atualizar") { carregar(atualizar = true) }, LinearLayout.LayoutParams(dp(44), dp(44)))
        corpo.addView(topo, LinearLayout.LayoutParams(-1, -2).apply { leftMargin = -dp(8) })

        val c = cap
        corpo.addView(Ui.texto(this, c?.nome ?: "Capítulo", 26f, R.color.mp_texto, true).apply { setPadding(dp(2), dp(4), 0, dp(4)) })
        c?.descricao?.takeIf { it.isNotBlank() }?.let { d ->
            corpo.addView(Ui.texto(this, d, 15f, R.color.mp_texto2).apply { setPadding(dp(2), 0, 0, dp(8)) })
        }

        val s = secoes
        if (s == null) {
            if (erro != null) {
                corpo.addView(Ui.texto(this, erro!!, 14f, R.color.mp_erro).apply { setPadding(dp(2), dp(10), 0, dp(10)) })
                corpo.addView(MaterialButton(this).apply {
                    text = "Tentar de novo"; isAllCaps = false
                    setOnClickListener { carregar(atualizar = true) }
                })
                corpo.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                    text = "Copiar diagnóstico"; isAllCaps = false
                    setOnClickListener {
                        getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(
                            android.content.ClipData.newPlainText("Diagnóstico", "Meu Player ${versaoApp(context)}\n$erro\n" + CursoApi.diagnostico))
                        Ui.aviso(this@CapituloActivity, "Diagnóstico copiado")
                    }
                })
                return
            }
            progressoTxt = Ui.texto(this, "Carregando as seções…", 14f, R.color.mp_texto2).apply { setPadding(dp(2), dp(8), 0, dp(10)) }
            corpo.addView(progressoTxt)
            progressoBarra = LinearProgressIndicator(this).apply { isIndeterminate = true; trackCornerRadius = dp(4) }
            corpo.addView(progressoBarra)
            return
        }

        val videos = s.flatMap { it.videos }
        if (videos.isEmpty()) {
            val c2 = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = Ui.fundo(cor(R.color.mp_alerta_suave), dp(18).toFloat())
                setPadding(dp(16), dp(14), dp(16), dp(14))
            }
            c2.addView(Ui.texto(this, "Não encontrei os vídeos deste capítulo", 16f, R.color.mp_texto, true))
            c2.addView(Ui.texto(this, "Copie o diagnóstico e me envie para eu ajustar. Você também pode tentar de novo.",
                13.5f, R.color.mp_texto2).apply { setPadding(0, dp(4), 0, dp(10)) })
            val bs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            bs.addView(MaterialButton(this).apply {
                text = "Copiar diagnóstico"; isAllCaps = false
                setOnClickListener {
                    getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(
                        android.content.ClipData.newPlainText("Diagnóstico", "Meu Player ${versaoApp(context)}\n" + CursoApi.diagnostico))
                    Ui.aviso(this@CapituloActivity, "Diagnóstico copiado")
                }
            })
            bs.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = "Tentar de novo"; isAllCaps = false
                setOnClickListener { secoes = null; carregar(atualizar = true) }
            }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(10) })
            c2.addView(bs)
            corpo.addView(c2, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
            return
        }
        val feitos = videos.count { Progresso.de(this, it.id).concluido }
        val total = videos.sumOf { it.duracao }
        corpo.addView(Ui.texto(this, "${videos.size} vídeos  ·  ${Nomes.duracaoCurta(total)}  ·  $feitos concluídas", 14f, R.color.mp_texto2)
            .apply { setPadding(dp(2), 0, 0, dp(10)) })
        corpo.addView(LinearProgressIndicator(this).apply {
            max = videos.size.coerceAtLeast(1); progress = feitos
            trackThickness = dp(5); trackCornerRadius = dp(3)
            setIndicatorColor(cor(if (feitos == videos.size && feitos > 0) R.color.mp_ok else R.color.mp_destaque))
            trackColor = cor(R.color.mp_superficie2)
        })

        // botões principais
        val botoes = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(16), 0, dp(6)) }
        val alvo = proximo(videos)
        botoes.addView(MaterialButton(this).apply {
            text = if (alvo != null && alvo == videos.firstOrNull()?.id && Progresso.de(context, alvo).posicao < 5000) "Assistir" else "Continuar"
            isAllCaps = false; textSize = 15f
            setIconResource(R.drawable.ms_play)
            cornerRadius = dp(24)
            setOnClickListener { tocar(alvo) }
        }, LinearLayout.LayoutParams(0, dp(52), 1.3f))
        botoes.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Do início"; isAllCaps = false; textSize = 15f
            cornerRadius = dp(24)
            setOnClickListener { tocar(videos.firstOrNull()?.id, doZero = true) }
        }, LinearLayout.LayoutParams(0, dp(52), 1f).apply { leftMargin = dp(10) })
        corpo.addView(botoes)

        val ultimo = Progresso.ultimo(this, slug)?.takeIf { it.first == capId }?.second
        s.forEach { sec ->
            corpo.addView(Ui.rotulo(this, sec.titulo).apply { setPadding(dp(4), dp(18), dp(4), dp(8)) })
            val cartao = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = Ui.cartao(this@CapituloActivity, 18f)
                setPadding(0, dp(4), 0, dp(4))
            }
            sec.videos.forEachIndexed { i, v ->
                if (i > 0) cartao.addView(View(this).apply { setBackgroundColor(cor(R.color.mp_linha)) },
                    LinearLayout.LayoutParams(-1, 1).apply { setMargins(dp(60), 0, dp(14), 0) })
                cartao.addView(linhaVideo(sec, v, v.id == ultimo))
            }
            corpo.addView(cartao)
        }

        // conferência: vídeos achados x tempo informado pelo site
        corpo.addView(MaterialButton(this, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
            text = "Algo errado na lista? Copiar diagnóstico"; isAllCaps = false; textSize = 13f
            setOnClickListener {
                getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(
                    android.content.ClipData.newPlainText("Diagnóstico", "Meu Player ${versaoApp(context)}\n" + CursoApi.diagnostico))
                Ui.aviso(this@CapituloActivity, "Diagnóstico copiado")
            }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18) })
        if (!CursoApi.ehConcursos(slug)) corpo.addView(MaterialButton(this, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
            text = "Investigar os nomes dos vídeos"; isAllCaps = false; textSize = 13f
            setOnClickListener { investigarNomes() }
        }, LinearLayout.LayoutParams(-1, -2))
    }

    /** Lê o conteúdo completo de algumas seções e monta o relatório dos nomes. */
    private fun investigarNomes() {
        val c = cap ?: return
        val janela = com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle("Investigando os nomes")
            .setMessage("Lendo o conteúdo das seções…")
            .setCancelable(false)
            .show()
        Thread {
            val rel = runCatching {
                CursoApi.investigarNomes(this, c) { msg -> runOnUiThread { janela.setMessage(msg) } }
            }.getOrElse { e -> "ERRO: ${e.javaClass.simpleName}: ${e.message}" }
            val texto = "Meu Player ${versaoApp(this)}\n$rel"
            runOnUiThread {
                janela.dismiss()
                if (isFinishing) return@runOnUiThread
                getSystemService(android.content.ClipboardManager::class.java)
                    .setPrimaryClip(android.content.ClipData.newPlainText("Investigação", texto))
                com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                    .setTitle("Relatório copiado")
                    .setMessage("Cole aqui na conversa para eu ajustar os nomes.")
                    .setPositiveButton("Ok", null)
                    .show()
            }
        }.start()
    }

    private fun linhaVideo(sec: Secao, v: VideoAula, ultimo: Boolean): View {
        val e = Progresso.de(this, v.id)
        val curto = Nomes.curto(v.nome, sec.titulo)
        val num = (sec.videos.indexOf(v) + 1).toString()  // posição na seção (o número do nome é o da aula do curso)
        val l = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(8), dp(14), dp(8))
            isClickable = true
            background = TypedValue().let { tv -> theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true); getDrawable(tv.resourceId) }
            setOnClickListener { tocar(v.id) }
        }
        // botão "aula concluída"
        val marca = ImageButton(this).apply {
            fun pintar(ok: Boolean) {
                setImageResource(if (ok) R.drawable.ms_check_circulo else R.drawable.ms_circulo)
                imageTintList = ColorStateList.valueOf(cor(if (ok) R.color.mp_ok else R.color.mp_texto2))
            }
            pintar(e.concluido)
            background = TypedValue().let { tv -> theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true); getDrawable(tv.resourceId) }
            setPadding(dp(9), dp(9), dp(9), dp(9))
            contentDescription = "Aula concluída"
            setOnClickListener {
                val ok = !Progresso.de(context, v.id).concluido
                Progresso.marcar(context, v.id, ok)
                montar()
                Ui.aviso(this@CapituloActivity, if (ok) "Marcada como concluída" else "Marcada como não concluída")
            }
        }
        l.addView(marca, LinearLayout.LayoutParams(dp(44), dp(44)))

        val t = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(6), 0, dp(8), 0) }
        t.addView(Ui.texto(this, (if (num.isNotEmpty()) "$num · " else "") + curto, 15f,
            if (e.concluido) R.color.mp_texto2 else R.color.mp_texto, ultimo).apply {
            maxLines = 2; ellipsize = TextUtils.TruncateAt.END
        })
        val partes = mutableListOf<String>()
        if (ultimo) partes += "Último assistido"
        if (!e.concluido && e.posicao > 5000) partes += "parou em ${Nomes.tempo((e.posicao / 1000).toInt())}"
        if (CursoApi.arquivoLocal(this, v) != null) partes += "baixado"
        if (partes.isNotEmpty()) t.addView(Ui.texto(this, partes.joinToString("  ·  "), 12.5f,
            if (ultimo) R.color.mp_destaque else R.color.mp_texto2))
        if (!e.concluido && e.posicao > 5000 && v.duracao > 0) t.addView(LinearProgressIndicator(this).apply {
            max = v.duracao; progress = (e.posicao / 1000).toInt().coerceAtMost(v.duracao)
            trackThickness = dp(3); trackCornerRadius = dp(2)
            setIndicatorColor(cor(R.color.mp_destaque)); trackColor = cor(R.color.mp_superficie2)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        l.addView(t, LinearLayout.LayoutParams(0, -2, 1f))
        l.addView(Ui.texto(this, Nomes.tempo(v.duracao), 13f, R.color.mp_texto2))
        return l
    }

    /** Vídeo para "Continuar": o último assistido (se não terminou) ou o próximo não concluído. */
    private fun proximo(videos: List<VideoAula>): String? {
        val ultimo = Progresso.ultimo(this, slug)?.takeIf { it.first == capId }?.second
        val i = videos.indexOfFirst { it.id == ultimo }
        if (i >= 0) {
            if (!Progresso.de(this, videos[i].id).concluido) return videos[i].id
            videos.drop(i + 1).firstOrNull { !Progresso.de(this, it.id).concluido }?.let { return it.id }
        }
        return videos.firstOrNull { !Progresso.de(this, it.id).concluido }?.id ?: videos.firstOrNull()?.id
    }

    private fun tocar(videoId: String?, doZero: Boolean = false) {
        val c = cap ?: return
        val s = secoes ?: return
        if (doZero && videoId != null) {
            val e = Progresso.de(this, videoId)
            if (!e.concluido) Progresso.posicao(this, videoId, 0, e.duracao)
        }
        PlaylistPlayerActivity.tocar(this, slug, c.chapterId, c.nome, s, videoId)
    }
}
