package com.meuapp.player

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.CircularProgressIndicator
import com.google.android.material.progressindicator.LinearProgressIndicator

/** Tela inicial: "Continuar assistindo" e uma playlist por capítulo do curso. */
class PlaylistsActivity : AppCompatActivity() {

    private lateinit var barra: BarraNavegacao
    private lateinit var rolagem: ScrollView
    private lateinit var corpo: LinearLayout
    private var indice: IndiceCurso? = null
    private var carregando = false
    private var erro: String? = null
    private var semLogin = false

    private fun dp(v: Int) = Ui.dp(this, v.toFloat())
    private fun cor(id: Int) = Ui.cor(this, id)
    private fun ripple() = TypedValue().let { tv -> theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true); getDrawable(tv.resourceId) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mostrarUltimoErro()
        val raiz = FrameLayout(this).apply { setBackgroundColor(cor(R.color.mp_fundo)) }
        corpo = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(130))
        }
        rolagem = ScrollView(this).apply {
            addView(corpo)
            setOnScrollChangeListener { _, _, y, _, oy -> barra.rolou(y - oy) }
        }
        Ui.margensDoSistema(rolagem, topo = true, baixo = false)
        raiz.addView(rolagem, FrameLayout.LayoutParams(-1, -1))
        barra = BarraNavegacao(this, raiz, R.id.nav_playlists)
        setContentView(raiz)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_UP && ::rolagem.isInitialized &&
            !rolagem.canScrollVertically(1) && !rolagem.canScrollVertically(-1)) barra.mostrar()
        return super.dispatchTouchEvent(ev)
    }

    override fun onResume() {
        super.onResume()
        barra.aoVoltar()
        // da internet só quando falta o índice, o login falhou ou ele tem mais de 6 h
        val slug = CursoApi.cursoAtual(this)
        val idade = slug?.let { CursoApi.idadeIndice(this, it) }
        carregar(atualizar = semLogin || idade == null || (indice == null && idade > 6 * 3600_000L))
    }

    /** Mostra o cache na hora e atualiza pela internet em seguida. */
    private fun carregar(atualizar: Boolean) {
        val slug = CursoApi.cursoAtual(this)
        if (slug == null) { montar(); return }
        if (indice?.slug != slug) indice = null
        Thread {
            val doCache = runCatching { CursoApi.indice(this, slug, atualizar = false) }.getOrNull()
            // com o índice salvo, a lista aparece na hora; a atualização roda por trás, sem travar a tela
            runOnUiThread { if (doCache != null) indice = doCache; carregando = doCache == null; montar() }
            if (atualizar || doCache == null) {
                val r = runCatching { CursoApi.indice(this, slug, atualizar = true) }
                runOnUiThread {
                    carregando = false
                    r.onSuccess { indice = it; erro = null; semLogin = false }
                    r.onFailure { e -> semLogin = e is SemLogin; erro = e.message ?: "Não consegui atualizar o curso." }
                    montar()
                }
            }
        }.start()
    }

    // ------------------------------------------------------------ tela

    private fun montar() {
        corpo.removeAllViews()
        val slug = CursoApi.cursoAtual(this)

        // cabeçalho
        val cab = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val tit = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        tit.addView(Ui.texto(this, "Playlists", 28f, R.color.mp_texto, true))
        val cursos = CursoApi.cursos(this)
        val nomeCurso = indice?.nome ?: cursos.firstOrNull { it.first == slug }?.second ?: ""
        if (nomeCurso.isNotBlank()) tit.addView(Ui.texto(this, nomeCurso + if (cursos.size > 1) "  ▾" else "", 14f, R.color.mp_texto2).apply {
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            if (cursos.size > 1) setOnClickListener { escolherCurso() }
        })
        cab.addView(tit, LinearLayout.LayoutParams(0, -2, 1f))
        if (slug != null) cab.addView(if (carregando) CircularProgressIndicator(this).apply {
            isIndeterminate = true; indicatorSize = dp(22); trackThickness = dp(3)
        } else ImageButton(this).apply {
            setImageResource(R.drawable.ms_atualizar)
            imageTintList = ColorStateList.valueOf(cor(R.color.mp_texto2))
            background = TypedValue().let { tv -> theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true); getDrawable(tv.resourceId) }
            contentDescription = "Atualizar"
            setOnClickListener { carregar(atualizar = true) }
        }, LinearLayout.LayoutParams(dp(44), dp(44)))
        corpo.addView(cab, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })

        if (slug == null) { vazio(); return }

        // aviso de erro (sem esconder o que já está em cache)
        erro?.let { msg ->
            val c = cartao(R.color.mp_alerta_suave)
            c.addView(Ui.texto(this, if (semLogin) "Entre no site para atualizar" else "Sem conexão com o curso", 15f, R.color.mp_texto, true))
            c.addView(Ui.texto(this, if (semLogin) "Abra a aba Site uma vez e espere carregar. Depois volte aqui." else msg, 13f, R.color.mp_texto2).apply { setPadding(0, dp(4), 0, dp(8)) })
            c.addView(MaterialButton(this).apply {
                text = if (semLogin) "Abrir o site" else "Tentar de novo"; isAllCaps = false
                setOnClickListener { if (semLogin) BarraNavegacao.ir(this@PlaylistsActivity, R.id.nav_aulas) else carregar(true) }
            })
            corpo.addView(c, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })
        }

        val ind = indice
        if (ind == null) {
            if (carregando) corpo.addView(LinearProgressIndicator(this).apply { isIndeterminate = true; trackCornerRadius = dp(4) })
            return
        }

        continuar(ind)

        corpo.addView(Ui.rotulo(this, "Capítulos").apply { setPadding(dp(4), dp(18), 0, dp(8)) })
        var n = 0
        ind.capitulos.forEach { cap ->
            if (cap.itensComVideo.isEmpty()) return@forEach
            n++
            corpo.addView(cartaoCapitulo(ind, cap, n), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        }
        if (n == 0) corpo.addView(Ui.texto(this, "Este curso não tem vídeos.", 14f, R.color.mp_texto2))
    }

    private fun cartao(fundoId: Int = R.color.mp_superficie) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = Ui.fundo(cor(fundoId), dp(20).toFloat(), dp(1), cor(R.color.mp_linha))
        setPadding(dp(16), dp(14), dp(16), dp(14))
    }

    private fun vazio() {
        val c = cartao()
        c.gravity = Gravity.CENTER_HORIZONTAL
        c.setPadding(dp(24), dp(32), dp(24), dp(28))
        c.addView(ImageView(this).apply {
            setImageResource(R.drawable.ms_playlist)
            imageTintList = ColorStateList.valueOf(cor(R.color.mp_destaque))
        }, LinearLayout.LayoutParams(dp(52), dp(52)))
        c.addView(Ui.texto(this, "Suas playlists aparecem aqui", 18f, R.color.mp_texto, true).apply { gravity = Gravity.CENTER; setPadding(0, dp(14), 0, dp(6)) })
        c.addView(Ui.texto(this, "Abra o seu curso uma vez na aba Site. O app monta uma playlist para cada capítulo, e você assiste em sequência, até com a tela desligada.",
            14f, R.color.mp_texto2).apply { gravity = Gravity.CENTER })
        c.addView(MaterialButton(this).apply {
            text = "Abrir o site"; isAllCaps = false
            setOnClickListener { BarraNavegacao.ir(this@PlaylistsActivity, R.id.nav_aulas) }
        }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(18) })
        corpo.addView(c)
    }

    /** Cartão "Continuar assistindo" (último vídeo tocado neste curso). */
    private fun continuar(ind: IndiceCurso) {
        val (capId, videoId) = Progresso.ultimo(this, ind.slug) ?: return
        val cap = ind.capitulos.firstOrNull { it.chapterId == capId } ?: return
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(cor(R.color.mp_card_inicio), cor(R.color.mp_card_fim))).apply { cornerRadius = dp(22).toFloat() }
            setPadding(dp(18), dp(16), dp(14), dp(16))
            isClickable = true
            foreground = ripple()
            // enquanto os detalhes carregam, o toque já abre o capítulo
            setOnClickListener { abrirCapitulo(ind, cap) }
        }
        val t = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        t.addView(TextView(this).apply {
            text = "CONTINUAR ASSISTINDO"; textSize = 11.5f; letterSpacing = 0.08f
            setTextColor(0xCCFFFFFF.toInt()); setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        val nomeVideo = TextView(this).apply {
            text = cap.nome; textSize = 17f; setTextColor(0xFFFFFFFF.toInt()); setTypeface(typeface, android.graphics.Typeface.BOLD)
            maxLines = 2; ellipsize = TextUtils.TruncateAt.END; setPadding(0, dp(4), 0, dp(2))
        }
        t.addView(nomeVideo)
        val detalhe = TextView(this).apply { textSize = 13f; setTextColor(0xD9FFFFFF.toInt()); maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        t.addView(detalhe)
        val barraProg = LinearProgressIndicator(this).apply {
            max = 1000; trackThickness = dp(4); trackCornerRadius = dp(2)
            setIndicatorColor(0xFFFFFFFF.toInt()); trackColor = 0x40FFFFFF
        }
        t.addView(barraProg, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        c.addView(t, LinearLayout.LayoutParams(0, -2, 1f))
        c.addView(ImageView(this).apply {
            setImageResource(R.drawable.ms_play)
            imageTintList = ColorStateList.valueOf(cor(R.color.mp_card_inicio))
            background = Ui.fundo(0xFFFFFFFF.toInt(), dp(26).toFloat())
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }, LinearLayout.LayoutParams(dp(52), dp(52)).apply { leftMargin = dp(14) })
        corpo.addView(c)

        // detalhes do vídeo (do cache do capítulo)
        Thread {
            val secoes = runCatching { CursoApi.secoesSalvas(this, ind.slug, cap) }.getOrNull()
            val sec = secoes?.firstOrNull { s -> s.videos.any { it.id == videoId } }
            val v = sec?.videos?.firstOrNull { it.id == videoId }
            val e = Progresso.de(this, videoId)
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (v != null && sec != null) {
                    nomeVideo.text = Nomes.curto(v.nome, sec.titulo)
                    detalhe.text = "${cap.nome}  ·  " + (if (e.concluido) "concluída" else "parou em ${Nomes.tempo((e.posicao / 1000).toInt())}")
                }
                val dur = if (e.duracao > 0) e.duracao else (v?.duracao ?: 0) * 1000L
                barraProg.progress = if (dur > 0) (e.posicao * 1000 / dur).toInt().coerceIn(0, 1000) else 0
                c.setOnClickListener {
                    if (secoes != null) PlaylistPlayerActivity.tocar(this, ind.slug, cap.chapterId, cap.nome, secoes, videoId)
                    else abrirCapitulo(ind, cap)
                }
            }
        }.start()
    }

    private fun cartaoCapitulo(ind: IndiceCurso, cap: CapituloCurso, n: Int): View {
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = Ui.cartao(this@PlaylistsActivity, 20f)
            setPadding(dp(14), dp(14), dp(14), dp(14))
            isClickable = true
            foreground = ripple()
            setOnClickListener { abrirCapitulo(ind, cap) }
        }
        val resumo = CursoApi.resumo(this, ind.slug, cap.chapterId)
        val ids = resumo?.third.orEmpty()
        val feitos = ids.count { Progresso.de(this, it).concluido }
        val completo = ids.isNotEmpty() && feitos == ids.size

        c.addView(TextView(this).apply {
            text = if (completo) "✓" else "$n"
            textSize = 16f; gravity = Gravity.CENTER
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(cor(if (completo) R.color.mp_ok else R.color.mp_destaque))
            background = Ui.fundo(cor(if (completo) R.color.mp_ok_suave else R.color.mp_destaque_suave), dp(14).toFloat())
        }, LinearLayout.LayoutParams(dp(44), dp(44)))

        val t = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, 0, 0) }
        t.addView(Ui.texto(this, cap.nome, 16f, R.color.mp_texto, true).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END })
        if (cap.descricao.isNotBlank()) t.addView(Ui.texto(this, cap.descricao, 13.5f, R.color.mp_texto).apply {
            maxLines = 2; ellipsize = TextUtils.TruncateAt.END; setPadding(0, dp(2), 0, 0)
        })
        val secoesComVideo = cap.itensComVideo.size
        val dur = resumo?.second?.takeIf { it > 0 } ?: cap.estimativa
        val meta = listOfNotNull(
            resumo?.first?.let { "$it vídeos" } ?: if (CursoApi.ehConcursos(ind.slug)) "Toque para ver os vídeos" else "$secoesComVideo seções",
            dur.takeIf { it > 0 }?.let { Nomes.duracaoCurta(it) },
            if (ids.isNotEmpty() && feitos > 0) "$feitos concluídas" else null
        ).joinToString("  ·  ")
        t.addView(Ui.texto(this, meta, 13f, R.color.mp_texto2).apply { setPadding(0, dp(3), 0, 0) })
        if (ids.isNotEmpty() && feitos > 0) t.addView(LinearProgressIndicator(this).apply {
            max = ids.size; progress = feitos
            trackThickness = dp(4); trackCornerRadius = dp(2)
            setIndicatorColor(cor(if (completo) R.color.mp_ok else R.color.mp_destaque))
            trackColor = cor(R.color.mp_superficie2)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        c.addView(t, LinearLayout.LayoutParams(0, -2, 1f))
        return c
    }

    private fun abrirCapitulo(ind: IndiceCurso, cap: CapituloCurso) {
        startActivity(Intent(this, CapituloActivity::class.java)
            .putExtra("slug", ind.slug).putExtra("capitulo", cap.chapterId))
    }

    private fun escolherCurso() {
        val cursos = CursoApi.cursos(this)
        MaterialAlertDialogBuilder(this)
            .setTitle("Curso")
            .setItems(cursos.map { it.second }.toTypedArray()) { _, i ->
                CursoApi.selecionar(this, cursos[i].first)
                indice = null; erro = null
                carregar(atualizar = false)
            }
            .show()
    }

    /** Se o app fechou sozinho da última vez, mostra o motivo para copiar e enviar. */
    private fun mostrarUltimoErro() {
        val f = java.io.File(filesDir, "ultimo_erro.txt")
        if (!f.exists()) return
        val txt = runCatching { f.readText() }.getOrDefault("")
        f.delete()
        if (txt.isBlank()) return
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle("O app fechou sozinho da última vez")
            .setMessage("Copie os detalhes e me envie para eu corrigir.\n\n" + txt.lineSequence().take(4).joinToString("\n"))
            .setPositiveButton("Copiar detalhes") { _, _ ->
                getSystemService(android.content.ClipboardManager::class.java)
                    .setPrimaryClip(android.content.ClipData.newPlainText("Erro", txt))
                Ui.aviso(this, "Detalhes copiados")
            }
            .setNegativeButton("Fechar", null)
            .show()
    }
}
