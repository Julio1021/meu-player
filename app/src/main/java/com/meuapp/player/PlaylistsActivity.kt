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
        cab.addView(Ui.texto(this, "Playlists", 28f, R.color.mp_texto, true), LinearLayout.LayoutParams(0, -2, 1f))
        if (slug != null) cab.addView(if (carregando) CircularProgressIndicator(this).apply {
            isIndeterminate = true; indicatorSize = dp(22); trackThickness = dp(3)
        } else ImageButton(this).apply {
            setImageResource(R.drawable.ms_atualizar)
            imageTintList = ColorStateList.valueOf(cor(R.color.mp_texto2))
            background = TypedValue().let { tv -> theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true); getDrawable(tv.resourceId) }
            contentDescription = "Atualizar"
            setOnClickListener { carregar(atualizar = true) }
        }, LinearLayout.LayoutParams(dp(44), dp(44)))
        corpo.addView(cab)

        // curso: um "chip" (toque para trocar, quando há mais de um)
        val cursos = CursoApi.cursos(this)
        val nomeCurso = indice?.nome ?: cursos.firstOrNull { it.first == slug }?.second ?: ""
        if (nomeCurso.isNotBlank() && !nomeCurso.startsWith("ec-")) {
            val chip = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = Ui.fundo(cor(R.color.mp_destaque_suave), dp(16).toFloat())
                setPadding(dp(12), dp(6), dp(if (cursos.size > 1) 6 else 12), dp(6))
                if (cursos.size > 1) {
                    isClickable = true; foreground = ripple()
                    contentDescription = "Trocar de curso"
                    setOnClickListener { escolherCurso() }
                }
            }
            chip.addView(Ui.texto(this, (if (CursoApi.ehConcursos(slug ?: "")) "Concursos · " else "") + nomeCurso.trim(), 13.5f, R.color.mp_destaque, true).apply {
                maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(-2, -2).apply { weight = 1f })
            if (cursos.size > 1) chip.addView(ImageView(this).apply {
                setImageResource(R.drawable.ms_expandir); imageTintList = ColorStateList.valueOf(cor(R.color.mp_destaque))
            }, LinearLayout.LayoutParams(dp(20), dp(20)).apply { leftMargin = dp(4) })
            corpo.addView(chip, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(4); bottomMargin = dp(14) })
        } else corpo.addView(View(this), LinearLayout.LayoutParams(1, dp(10)))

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
            if (carregando) {
                // esqueleto no formato da tela enquanto o curso chega
                val linha = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                repeat(3) { i -> linha.addView(Esqueleto.bloco(this, 58f, 14f), LinearLayout.LayoutParams(0, dp(58), 1f).apply { if (i > 0) leftMargin = dp(8) }) }
                corpo.addView(linha)
                corpo.addView(Esqueleto.bloco(this, 230f, 20f).apply { (layoutParams as LinearLayout.LayoutParams).topMargin = dp(14) })
                corpo.addView(Esqueleto.bloco(this, 12f, 6f, 90f).apply { (layoutParams as LinearLayout.LayoutParams).topMargin = dp(22) })
                repeat(5) { corpo.addView(Esqueleto.linha(this)) }
            }
            return
        }

        // números da playlist: concluídos, baixados e o que falta (lidos uma vez só)
        val baixados = videosBaixados()
        val caps = ind.capitulos.filter { it.itensComVideo.isNotEmpty() || CursoApi.ehConcursos(ind.slug) }
        val dados = caps.associate { cap ->
            val r = CursoApi.resumo(this, ind.slug, cap.chapterId)
            val ids = r?.third.orEmpty()
            cap.chapterId to Triple(r, ids.count { Progresso.de(this, it).concluido }, ids.count { it in baixados })
        }
        resumoCurso(caps, dados)
        continuar(ind, caps)

        corpo.addView(Ui.rotulo(this, "Capítulos").apply { setPadding(dp(4), dp(20), 0, dp(8)) })
        caps.forEachIndexed { i, cap ->
            corpo.addView(cartaoCapitulo(ind, cap, i + 1, dados[cap.chapterId]),
                LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        }
        if (caps.isEmpty()) corpo.addView(Ui.texto(this, "Este curso não tem vídeos.", 14f, R.color.mp_texto2))
    }

    /**
     * Temas com cenário (Aurora, Eclipse): o resumo do curso vira o cartão principal — número
     * grande, barra de progresso e dois quadros de vidro (faltam / dias seguidos).
     */
    private fun heroiAurora(hc: Brilho.Heroi, pct: Int, total: Long, visto: Long, dias: Int) {
        val branco = hc.texto
        val suave = hc.texto2
        fun txt(t: String, tam: Float, cor: Int, negrito: Boolean = false) = TextView(this).apply {
            text = t; textSize = tam; setTextColor(cor); if (negrito) setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        val h = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = Ui.cartaoDestaque(this@PlaylistsActivity, 26f)
            setPadding(dp(18), dp(18), dp(18), dp(18))
            clipToOutline = true
        }
        h.addView(txt("Progresso do curso", 14f, suave))
        h.addView(txt(if (total > 0) "$pct%" else "—", 40f, branco, true).apply { setPadding(0, dp(2), 0, 0) })
        h.addView(txt(if (total > 0) "${Nomes.duracaoCurta(visto.toInt())} de ${Nomes.duracaoCurta(total.toInt())} assistidas" else "Abra os capítulos para medir o progresso",
            13.5f, suave).apply { setPadding(0, 0, 0, dp(12)) })
        h.addView(LinearProgressIndicator(this).apply {
            max = 100; progress = pct.coerceIn(0, 100)
            trackThickness = dp(6); trackCornerRadius = dp(3)
            setIndicatorColor(hc.barra); trackColor = hc.trilho
        }, LinearLayout.LayoutParams(-1, -2))
        val quadros = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(14), 0, 0) }
        fun quadro(icone: Int, rotulo: String, valor: String, corIcone: Int) = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = Ui.fundo(hc.quadro, dp(18).toFloat(), dp(1), hc.quadroBorda)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            addView(ImageView(this@PlaylistsActivity).apply {
                setImageResource(icone); imageTintList = ColorStateList.valueOf(hc.icone)
                background = Ui.fundo(corIcone, dp(16).toFloat()); setPadding(dp(7), dp(7), dp(7), dp(7))
            }, LinearLayout.LayoutParams(dp(32), dp(32)))
            addView(LinearLayout(this@PlaylistsActivity).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(10), 0, 0, 0)
                addView(txt(rotulo, 12.5f, suave))
                addView(txt(valor, 16.5f, branco, true))
            })
        }
        quadros.addView(quadro(R.drawable.ms_timer, "Faltam", if (total > 0) Nomes.duracaoCurta((total - visto).toInt()) else "—", hc.iconeFundo1),
            LinearLayout.LayoutParams(0, -2, 1f))
        quadros.addView(quadro(R.drawable.ms_check, "Seguidos", if (dias == 1) "1 dia" else "$dias dias", hc.iconeFundo2),
            LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(10) })
        h.addView(quadros, LinearLayout.LayoutParams(-1, -2))
        corpo.addView(h, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })
    }

    /** Ids dos vídeos que estão no celular (para "baixado" nos capítulos). */
    private fun videosBaixados(): Set<String> = Downloads.lista(this).mapNotNull { d ->
        if (d.status != Downloads.CONCLUIDO || d.uri == null) null
        else runCatching { org.json.JSONObject(d.pedido ?: "{}").optString("video_id") }.getOrNull()?.takeIf { it.isNotBlank() }
    }.toSet()

    /** Três números do curso: quanto já foi, quanto falta e os dias seguidos de estudo. */
    private fun resumoCurso(caps: List<CapituloCurso>, dados: Map<String, Triple<Triple<Int, Int, List<String>>?, Int, Int>>) {
        var total = 0L
        var visto = 0L
        caps.forEach { cap ->
            val (r, feitos, _) = dados[cap.chapterId] ?: return@forEach
            val dur = (r?.second?.takeIf { it > 0 } ?: cap.estimativa).toLong()
            total += dur
            val qtd = r?.first ?: 0
            if (qtd > 0) visto += dur * feitos / qtd
        }
        val pct = if (total > 0) (visto * 100 / total).toInt() else 0
        val dias = Progresso.diasSeguidos(this)
        App.brilho?.let { heroiAurora(it.heroi, pct, total, visto, dias); return }
        val linha = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun numero(valor: String, rotulo: String, destaque: Boolean = false) = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = Ui.fundo(cor(R.color.mp_destaque_suave), dp(14).toFloat())
            setPadding(dp(6), dp(10), dp(6), dp(10))
            addView(Ui.texto(this@PlaylistsActivity, valor, 17f, R.color.mp_destaque, true).apply { gravity = Gravity.CENTER })
            addView(Ui.texto(this@PlaylistsActivity, rotulo, 12f, R.color.mp_texto2).apply { gravity = Gravity.CENTER })
        }
        linha.addView(numero(if (total > 0) "$pct%" else "—", "do curso"), LinearLayout.LayoutParams(0, -2, 1f))
        linha.addView(numero(if (total > 0) Nomes.duracaoCurta((total - visto).toInt()) else "—", "faltam", destaque = true),
            LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(8) })
        linha.addView(numero(if (dias == 1) "1 dia" else "$dias dias", "seguidos"),
            LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(8) })
        corpo.addView(linha, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })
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

    /** Cartão "Continuar assistindo": imagem do ponto onde parou, barra vermelha e onde está. */
    private fun continuar(ind: IndiceCurso, caps: List<CapituloCurso>) {
        val (capId, videoId) = Progresso.ultimo(this, ind.slug) ?: return
        val cap = ind.capitulos.firstOrNull { it.chapterId == capId } ?: return
        val numCap = caps.indexOfFirst { it.chapterId == capId } + 1
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.cartao(this@PlaylistsActivity, 20f)
            clipToOutline = true
            isClickable = true
            foreground = ripple()
            contentDescription = "Continuar assistindo"
            setOnClickListener { abrirCapitulo(ind, cap) }
        }
        Ui.afundar(c)
        // imagem 16:9 (degradê até a cena do vídeo chegar)
        val quadro = FrameLayout(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(cor(R.color.mp_card_inicio), cor(R.color.mp_card_fim)))
        }
        val imagem = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; alpha = 0f }
        quadro.addView(imagem, FrameLayout.LayoutParams(-1, -1))
        quadro.addView(View(this).apply { setBackgroundColor(0x2E000000) }, FrameLayout.LayoutParams(-1, -1))
        quadro.addView(ImageView(this).apply {
            setImageResource(R.drawable.ms_play)
            imageTintList = ColorStateList.valueOf(0xFF1C1C1E.toInt())
            background = Ui.fundo(0xF2FFFFFF.toInt(), dp(28).toFloat())
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }, FrameLayout.LayoutParams(dp(56), dp(56), Gravity.CENTER))
        val restante = TextView(this).apply {
            textSize = 12f; setTextColor(0xFFFFFFFF.toInt()); setTypeface(typeface, android.graphics.Typeface.BOLD)
            background = Ui.fundo(0xB3000000.toInt(), dp(6).toFloat())
            setPadding(dp(7), dp(2), dp(7), dp(2))
            visibility = View.GONE
        }
        quadro.addView(restante, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, dp(10), dp(10)) })
        val larg = resources.displayMetrics.widthPixels - dp(32)
        c.addView(quadro, LinearLayout.LayoutParams(-1, larg * 9 / 16))
        // barra vermelha do quanto já foi
        val barraProg = LinearProgressIndicator(this).apply {
            max = 1000; trackThickness = dp(3); trackCornerRadius = 0
            setIndicatorColor(0xFFFF1E2D.toInt()); trackColor = cor(R.color.mp_superficie2)
        }
        c.addView(barraProg, LinearLayout.LayoutParams(-1, -2))
        val t = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(12), dp(16), dp(14)) }
        t.addView(Ui.texto(this, "Continuar assistindo", 12.5f, R.color.mp_destaque, true))
        val nomeVideo = Ui.texto(this, cap.nome, 17f, R.color.mp_texto, true).apply {
            maxLines = 2; ellipsize = TextUtils.TruncateAt.END; setPadding(0, dp(3), 0, dp(2))
        }
        t.addView(nomeVideo)
        val detalhe = Ui.texto(this, if (numCap > 0) "Cap. $numCap  ·  ${cap.nome}" else cap.nome, 13f, R.color.mp_texto2).apply {
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        }
        t.addView(detalhe)
        c.addView(t)
        corpo.addView(c)

        // detalhes do vídeo (do que está salvo) e a cena do ponto onde parou
        Thread {
            val secoes = runCatching { CursoApi.secoesSalvas(this, ind.slug, cap) }.getOrNull()
            val sec = secoes?.firstOrNull { s -> s.videos.any { it.id == videoId } }
            val v = sec?.videos?.firstOrNull { it.id == videoId }
            val e = Progresso.de(this, videoId)
            val dur = if (e.duracao > 0) e.duracao else (v?.duracao ?: 0) * 1000L
            val todos = secoes?.flatMap { it.videos }.orEmpty()
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (v != null && sec != null) {
                    nomeVideo.text = Nomes.curto(v.nome, sec.titulo)
                    val pos = todos.indexOf(v) + 1
                    detalhe.text = listOfNotNull(
                        if (numCap > 0) "Cap. $numCap" else null,
                        if (secoes.size > 1) sec.titulo.trim() else cap.nome,
                        if (pos > 0) "vídeo $pos de ${todos.size}" else null
                    ).joinToString("  ·  ")
                }
                barraProg.progress = if (dur > 0) (e.posicao * 1000 / dur).toInt().coerceIn(0, 1000) else 0
                if (dur > 0 && !e.concluido) {
                    restante.text = "faltam ${Nomes.tempo(((dur - e.posicao) / 1000).toInt().coerceAtLeast(0))}"
                    restante.visibility = View.VISIBLE
                }
                c.setOnClickListener {
                    if (secoes != null) PlaylistPlayerActivity.tocar(this, ind.slug, cap.chapterId, cap.nome, secoes, videoId)
                    else abrirCapitulo(ind, cap)
                }
            }
            if (v != null) Cena.carregar(this, ind.slug, cap.chapterId, v, e.posicao) { bmp ->
                runOnUiThread {
                    if (isDestroyed || bmp == null) return@runOnUiThread
                    imagem.setImageBitmap(bmp)
                    imagem.animate().alpha(1f).setDuration(250).start()
                }
            }
        }.start()
    }

    /** Capítulo: anel de progresso, nome, quanto falta e se já está baixado; concluídos ficam discretos. */
    private fun cartaoCapitulo(ind: IndiceCurso, cap: CapituloCurso, n: Int, d: Triple<Triple<Int, Int, List<String>>?, Int, Int>?): View {
        val resumo = d?.first
        val qtd = resumo?.first ?: 0
        val feitos = d?.second ?: 0
        val baixados = d?.third ?: 0
        val completo = qtd > 0 && feitos == qtd
        val pct = if (qtd > 0) feitos * 100 / qtd else 0
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = Ui.cartao(this@PlaylistsActivity, 20f)
            setPadding(dp(14), dp(14), dp(14), dp(14))
            isClickable = true
            foreground = ripple()
            setOnClickListener { abrirCapitulo(ind, cap) }
        }
        Ui.afundar(c)
        // anel: número (não começado), porcentagem ou ✓
        val anel = FrameLayout(this)
        anel.addView(CircularProgressIndicator(this).apply {
            isIndeterminate = false; max = 100
            progress = if (completo) 100 else if (feitos > 0) pct.coerceAtLeast(3) else 0
            indicatorSize = dp(46); trackThickness = dp(4); trackCornerRadius = dp(2)
            setIndicatorColor(cor(if (completo) R.color.mp_ok else R.color.mp_destaque))
            trackColor = cor(R.color.mp_superficie2)
        }, FrameLayout.LayoutParams(dp(46), dp(46), Gravity.CENTER))
        if (completo) anel.addView(ImageView(this).apply {
            setImageResource(R.drawable.ms_check); imageTintList = ColorStateList.valueOf(cor(R.color.mp_ok))
        }, FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
        else anel.addView(Ui.texto(this, if (feitos > 0) "$pct%" else "$n", if (feitos > 0) 11.5f else 15f,
            if (feitos > 0) R.color.mp_texto else R.color.mp_texto2, true).apply { gravity = Gravity.CENTER },
            FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        c.addView(anel, LinearLayout.LayoutParams(dp(46), dp(46)))

        val t = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, 0, 0) }
        t.addView(Ui.texto(this, cap.nome, 16f, if (completo) R.color.mp_texto2 else R.color.mp_texto, true).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END })
        if (cap.descricao.isNotBlank()) t.addView(Ui.texto(this, cap.descricao, 13.5f, R.color.mp_texto2).apply {
            maxLines = 2; ellipsize = TextUtils.TruncateAt.END; setPadding(0, dp(2), 0, 0)
        })
        val dur = resumo?.second?.takeIf { it > 0 } ?: cap.estimativa
        val falta = if (qtd > 0) (dur.toLong() * (qtd - feitos) / qtd).toInt() else dur
        val meta = listOfNotNull(
            when {
                completo -> "concluído"
                qtd > 0 && feitos > 0 -> "$feitos/$qtd"
                qtd > 0 -> "$qtd vídeos"
                CursoApi.ehConcursos(ind.slug) -> "toque para ver os vídeos"
                else -> "${cap.itensComVideo.size} seções"
            },
            when {
                dur <= 0 -> null
                completo -> Nomes.duracaoCurta(dur)
                feitos > 0 -> "faltam ${Nomes.duracaoCurta(falta)}"
                else -> Nomes.duracaoCurta(dur)
            },
            when {
                qtd > 0 && baixados == qtd -> "baixado"
                baixados > 0 -> "$baixados baixados"
                else -> null
            }
        ).joinToString("  ·  ")
        t.addView(Ui.texto(this, meta, 13f, if (completo) R.color.mp_ok else R.color.mp_texto2).apply { setPadding(0, dp(3), 0, 0) })
        c.addView(t, LinearLayout.LayoutParams(0, -2, 1f))
        if (qtd > 0 && baixados == qtd) c.addView(ImageView(this).apply {
            setImageResource(R.drawable.ms_baixar); imageTintList = ColorStateList.valueOf(cor(R.color.mp_texto2))
            contentDescription = "Baixado"
        }, LinearLayout.LayoutParams(dp(18), dp(18)).apply { leftMargin = dp(8) })
        if (completo) c.alpha = 0.72f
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
