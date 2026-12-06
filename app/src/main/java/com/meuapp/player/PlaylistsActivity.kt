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

        // curso atual: cartão com o selo do site, nome e progresso (toque para trocar)
        val cursos = CursoApi.cursos(this)
        if (slug != null) {
            val nomeCurso = nomeExibido(slug, indice?.nome ?: cursos.firstOrNull { it.first == slug }?.second)
            val plat = Plataforma.de(slug)
            val (feitos, conhecidos) = CursoApi.progressoCurso(this, slug)
            val chip = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = Ui.cartaoLista(this@PlaylistsActivity).apply { cornerRadius = dp(18).toFloat() }
                setPadding(dp(10), dp(9), dp(10), dp(9))
                isClickable = true; foreground = ripple()
                contentDescription = "Curso: $nomeCurso, ${plat.nome}. Toque para ver seus cursos"
                setOnClickListener { escolherCurso() }
            }
            chip.addView(Plataforma.selo(this, slug, 36), LinearLayout.LayoutParams(dp(36), dp(36)))
            val tx = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), 0, dp(6), 0) }
            tx.addView(Ui.texto(this, nomeCurso, 14.5f, R.color.mp_texto, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
            tx.addView(Ui.texto(this, plat.nome.removePrefix("Estratégia ").let { if (plat == Plataforma.EC) "Estratégia Concursos" else if (plat == Plataforma.CJ) "Carreiras Jurídicas" else it } +
                (if (conhecidos > 0) "  ·  ${feitos * 100 / conhecidos}% concluído" else ""), 12f, R.color.mp_texto2).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
            chip.addView(tx, LinearLayout.LayoutParams(0, -2, 1f))
            if (cursos.size > 1) chip.addView(Ui.texto(this, "${cursos.size}", 12f, R.color.mp_destaque, true).apply {
                background = Ui.fundo(cor(R.color.mp_destaque_suave), dp(10).toFloat()); setPadding(dp(7), dp(2), dp(7), dp(2))
            })
            chip.addView(ImageView(this).apply {
                setImageResource(R.drawable.ms_expandir); imageTintList = ColorStateList.valueOf(cor(R.color.mp_destaque))
            }, LinearLayout.LayoutParams(dp(22), dp(22)).apply { leftMargin = dp(4) })
            Ui.afundar(chip)
            corpo.addView(chip, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4); bottomMargin = dp(14) })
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
        listaCapitulos(ind, caps, dados)
        if (caps.isEmpty()) corpo.addView(Ui.texto(this, "Este curso não tem vídeos.", 14f, R.color.mp_texto2))
    }

    /** Disciplinas abertas/fechadas pelo usuário (vale enquanto a tela estiver aberta). */
    private val gruposAbertos = HashMap<String, Boolean>()

    private fun semAcento(t: String) = java.text.Normalizer.normalize(t, java.text.Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "").lowercase()

    /**
     * Cartões dos capítulos. Cursos grandes ganham busca; capítulos da mesma
     * disciplina (ex.: Qconcursos) ficam num grupo recolhível — só o grupo do
     * capítulo que você está assistindo começa aberto.
     */
    private fun listaCapitulos(ind: IndiceCurso, caps: List<CapituloCurso>, dados: Map<String, Triple<Triple<Int, Int, List<String>>?, Int, Int>>) {
        val atualCap = Progresso.ultimo(this, ind.slug)?.first
        fun grupoDe(c: CapituloCurso): String {
            val d = c.descricao.substringBefore(" · ", "")
            return if (c.descricao.contains(" · ") && d.isNotBlank() && !d.first().isDigit()) d else ""
        }
        val cartoes = ArrayList<Pair<View, String>>()                 // (cartão, texto para a busca)
        val grupos = LinkedHashMap<String, Triple<View, LinearLayout, ImageView>>() // nome → (cabeçalho, conteúdo, seta)
        val membros = HashMap<String, MutableList<View>>()
        fun abertoPadrao(g: String, temAtual: Boolean) = gruposAbertos[g] ?: temAtual

        // busca (cursos com muitos capítulos)
        if (caps.size > 10) {
            val busca = android.widget.EditText(this).apply {
                hint = "Buscar capítulo ou disciplina"
                textSize = 15f; isSingleLine = true
                setTextColor(cor(R.color.mp_texto)); setHintTextColor(cor(R.color.mp_texto2))
                background = null
                setPadding(dp(10), dp(12), dp(10), dp(12))
                imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
            }
            val caixa = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                background = Ui.cartaoLista(this@PlaylistsActivity).apply { cornerRadius = dp(16).toFloat() }
                setPadding(dp(12), 0, dp(6), 0)
                addView(ImageView(this@PlaylistsActivity).apply {
                    setImageResource(R.drawable.ms_buscar); imageTintList = ColorStateList.valueOf(cor(R.color.mp_texto2))
                }, LinearLayout.LayoutParams(dp(20), dp(20)))
                addView(busca, LinearLayout.LayoutParams(0, -2, 1f))
            }
            corpo.addView(caixa, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
            busca.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(a: CharSequence?, b: Int, c: Int, d: Int) {}
                override fun onTextChanged(a: CharSequence?, b: Int, c: Int, d: Int) {}
                override fun afterTextChanged(e: android.text.Editable?) {
                    val q = semAcento(e?.toString().orEmpty().trim())
                    cartoes.forEach { (v, t) -> v.visibility = if (q.isEmpty() || t.contains(q)) View.VISIBLE else View.GONE }
                    grupos.forEach { (g, x) ->
                        val (cab, conteudo, seta) = x
                        val algum = membros[g].orEmpty().any { it.visibility == View.VISIBLE }
                        cab.visibility = if (q.isEmpty() || algum || semAcento(g).contains(q)) View.VISIBLE else View.GONE
                        val abrir = if (q.isEmpty()) abertoPadrao(g, caps.any { grupoDe(it) == g && it.chapterId == atualCap }) else true
                        if (q.isNotEmpty() && semAcento(g).contains(q)) membros[g].orEmpty().forEach { it.visibility = View.VISIBLE }
                        conteudo.visibility = if (abrir) View.VISIBLE else View.GONE
                        seta.rotation = if (abrir) 180f else 0f
                    }
                }
            })
        }

        caps.forEachIndexed { i, cap ->
            val g = grupoDe(cap)
            val cartao = cartaoCapitulo(ind, cap, i + 1, dados[cap.chapterId])
            cartoes += cartao to semAcento(cap.nome + " " + cap.descricao)
            val lp = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) }
            if (g.isEmpty()) { corpo.addView(cartao, lp); return@forEachIndexed }
            val grupo = grupos.getOrPut(g) {
                val doGrupo = caps.filter { grupoDe(it) == g }
                val temAtual = doGrupo.any { it.chapterId == atualCap }
                val abre = abertoPadrao(g, temAtual)
                val nVideos = doGrupo.sumOf { dados[it.chapterId]?.first?.first ?: 0 }
                val feitos = doGrupo.sumOf { dados[it.chapterId]?.second ?: 0 }
                val conteudo = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    visibility = if (abre) View.VISIBLE else View.GONE
                    setPadding(dp(10), 0, 0, 0)
                }
                val seta = ImageView(this).apply {
                    setImageResource(R.drawable.ms_expandir); imageTintList = ColorStateList.valueOf(cor(R.color.mp_destaque))
                    rotation = if (abre) 180f else 0f
                }
                val cab = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    background = Ui.cartaoLista(this@PlaylistsActivity, temAtual)
                    foreground = TypedValue().let { tv -> theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true); getDrawable(tv.resourceId) }
                    setPadding(dp(16), dp(14), dp(14), dp(14))
                    isClickable = true
                    val tx = LinearLayout(this@PlaylistsActivity).apply { orientation = LinearLayout.VERTICAL }
                    tx.addView(Ui.texto(this@PlaylistsActivity, g, 16f, R.color.mp_texto, true))
                    tx.addView(Ui.texto(this@PlaylistsActivity, "${doGrupo.size} capítulos" +
                        (if (nVideos > 0) "  ·  $feitos de $nVideos vídeos" else ""), 12.5f, R.color.mp_texto2))
                    addView(tx, LinearLayout.LayoutParams(0, -2, 1f))
                    addView(seta, LinearLayout.LayoutParams(dp(24), dp(24)))
                    setOnClickListener {
                        val abrir = conteudo.visibility != View.VISIBLE
                        gruposAbertos[g] = abrir
                        conteudo.visibility = if (abrir) View.VISIBLE else View.GONE
                        seta.animate().rotation(if (abrir) 180f else 0f).setDuration(180).start()
                    }
                }
                Ui.afundar(cab)
                corpo.addView(cab, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
                corpo.addView(conteudo)
                Triple(cab, conteudo, seta)
            }
            grupo.second.addView(cartao, lp)
            membros.getOrPut(g) { mutableListOf() } += cartao
        }
    }

    /**
     * O resumo do curso vira o cartão principal, na cor do tema — número
     * grande, barra de progresso e dois quadros de vidro (faltam / dias seguidos).
     */
    private fun heroi(hc: Brilho.Heroi, pct: Int, total: Long, visto: Long, dias: Int) {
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
        heroi(App.brilho.heroi, pct, total, visto, dias)
    }

    private fun cartao(fundoId: Int = R.color.mp_superficie) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = if (fundoId == R.color.mp_superficie) Ui.cartao(this@PlaylistsActivity, 20f)
            else Ui.fundo(cor(fundoId), dp(20).toFloat(), dp(1), cor(R.color.mp_linha))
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
        // contorno como nas listas: cor do tema; o capítulo que você está assistindo ganha contorno cheio
        val atual = Progresso.ultimo(this, ind.slug)?.first == cap.chapterId && !completo
        val fundoCartao = Ui.cartao(this, 20f).apply {
            when {
                completo -> setStroke(dp(2), (cor(R.color.mp_ok) and 0x00FFFFFF) or 0x59000000)
                else -> Ui.contornoLista(this@PlaylistsActivity, this, atual)
            }
        }
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = fundoCartao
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
            trackColor = (cor(R.color.mp_destaque) and 0x00FFFFFF) or 0x2E000000
        }, FrameLayout.LayoutParams(dp(46), dp(46), Gravity.CENTER))
        if (completo) anel.addView(ImageView(this).apply {
            setImageResource(R.drawable.ms_check); imageTintList = ColorStateList.valueOf(cor(R.color.mp_ok))
        }, FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
        else anel.addView(Ui.texto(this, if (feitos > 0) "$pct%" else "$n", if (feitos > 0) 11.5f else 15f,
            if (feitos > 0) R.color.mp_texto else R.color.mp_destaque, true).apply { gravity = Gravity.CENTER },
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
                CursoApi.ehConcursos(ind.slug) || Qc.eh(ind.slug) || Vk.eh(ind.slug) -> "toque para ver os vídeos"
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

    /** Nome para mostrar (cursos ainda sem nome usam o código de forma legível). */
    private fun nomeExibido(slug: String, nome: String?): String {
        val n = nome?.trim().orEmpty()
        if (n.isNotBlank() && n != slug && !n.startsWith("ec-") && !n.startsWith("qc-")) return n
        return when (Plataforma.de(slug)) {
            Plataforma.EC -> "Curso ${slug.removePrefix("ec-")}"
            Plataforma.VK -> "VK Vídeo"
            else -> Qc.curso(slug).replace(Regex("-\\d+$"), "").split('-').filter { it.isNotBlank() }
                .joinToString(" ") { it.replaceFirstChar { c -> c.uppercase() } }
        }
    }

    private fun quando(t: Long): String {
        if (t <= 0) return "sem data"
        val dias = ((System.currentTimeMillis() - t) / 86_400_000L).toInt()
        val hoje = java.util.Calendar.getInstance()
        val c = java.util.Calendar.getInstance().apply { timeInMillis = t }
        return when {
            hoje.get(java.util.Calendar.YEAR) == c.get(java.util.Calendar.YEAR) && hoje.get(java.util.Calendar.DAY_OF_YEAR) == c.get(java.util.Calendar.DAY_OF_YEAR) -> "hoje"
            dias <= 1 -> "ontem"
            dias < 7 -> "há $dias dias"
            dias < 14 -> "semana passada"
            dias < 60 -> "há ${dias / 7} semanas"
            else -> "há ${dias / 30} meses"
        }
    }

    /** Folha "Meus cursos": agrupados por site, com selo, progresso e último uso. */
    private fun escolherCurso() {
        val folha = com.google.android.material.bottomsheet.BottomSheetDialog(this)
        val atual = CursoApi.cursoAtual(this)
        val todos = CursoApi.cursos(this).map { (sl, nome) ->
            val (f, t) = CursoApi.progressoCurso(this, sl)
            object { val slug = sl; val nome = nomeExibido(sl, nome); val plat = Plataforma.de(sl)
                     val pct = if (t > 0) f * 100 / t else -1; val usado = CursoApi.quandoUsado(this@PlaylistsActivity, sl) }
        }
        val corpoF = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(4), dp(14), dp(26)) }
        corpoF.addView(Ui.texto(this, "Meus cursos", 20f, R.color.mp_texto, true).apply { setPadding(dp(6), 0, 0, 0) })
        val sites = todos.map { it.plat }.distinct().size
        corpoF.addView(Ui.texto(this, "${todos.size} ${if (todos.size == 1) "curso" else "cursos"} em $sites ${if (sites == 1) "site" else "sites"}  ·  segure um curso para mais opções",
            12.5f, R.color.mp_texto2).apply { setPadding(dp(6), dp(2), 0, dp(10)) })

        val linhas = ArrayList<Pair<View, String>>()      // (linha, texto para busca)
        val extras = ArrayList<View>()                      // linhas escondidas atrás do "mostrar mais"
        val botoesMais = ArrayList<View>()
        val cabecalhos = ArrayList<Pair<View, List<View>>>()

        if (todos.size > 6) {
            val busca = android.widget.EditText(this).apply {
                hint = "Buscar curso"; textSize = 15f; isSingleLine = true; background = null
                setTextColor(cor(R.color.mp_texto)); setHintTextColor(cor(R.color.mp_texto2))
                setPadding(dp(10), dp(11), dp(10), dp(11))
            }
            corpoF.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                background = Ui.cartaoLista(this@PlaylistsActivity).apply { cornerRadius = dp(14).toFloat() }
                setPadding(dp(12), 0, dp(6), 0)
                addView(ImageView(this@PlaylistsActivity).apply {
                    setImageResource(R.drawable.ms_buscar); imageTintList = ColorStateList.valueOf(cor(R.color.mp_texto2))
                }, LinearLayout.LayoutParams(dp(20), dp(20)))
                addView(busca, LinearLayout.LayoutParams(0, -2, 1f))
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
            busca.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(a: CharSequence?, b: Int, c: Int, d: Int) {}
                override fun onTextChanged(a: CharSequence?, b: Int, c: Int, d: Int) {}
                override fun afterTextChanged(e: android.text.Editable?) {
                    val q = semAcento(e?.toString().orEmpty().trim())
                    linhas.forEach { (v, t) -> v.visibility = if ((q.isEmpty() && v !in extras) || (q.isNotEmpty() && t.contains(q))) View.VISIBLE else View.GONE }
                    botoesMais.forEach { it.visibility = if (q.isEmpty() && extras.any { x -> x.visibility == View.GONE }) View.VISIBLE else View.GONE }
                    cabecalhos.forEach { (cab, vs) -> cab.visibility = if (vs.any { it.visibility == View.VISIBLE }) View.VISIBLE else View.GONE }
                }
            })
        }

        // grupos por site, do usado mais recentemente para o menos
        todos.groupBy { it.plat }.entries.sortedByDescending { e -> e.value.maxOf { it.usado } }.forEach { (plat, lista) ->
            val ordenados = lista.sortedByDescending { it.usado }
            val cab = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(6), dp(14), 0, dp(7))
                addView(Plataforma.selo(this@PlaylistsActivity, ordenados.first().slug, 18), LinearLayout.LayoutParams(dp(18), dp(18)))
                addView(Ui.rotulo(this@PlaylistsActivity, "${plat.nome}  ·  ${lista.size}").apply { setPadding(dp(8), 0, 0, 0) })
            }
            corpoF.addView(cab)
            val cartao = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = Ui.cartaoLista(this@PlaylistsActivity, ordenados.any { it.slug == atual }); clipToOutline = true
            }
            val doGrupo = ArrayList<View>()
            ordenados.forEachIndexed { i, c ->
                val sel = c.slug == atual
                val linha = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    if (sel) { setBackgroundColor(cor(R.color.mp_destaque_suave)); foreground = ripple() } else background = ripple()
                    isClickable = true; isLongClickable = true
                    contentDescription = "${c.nome}, ${plat.nome}" + if (sel) ", selecionado" else ""
                }
                if (i > 0) linha.addView(Ui.divisorLista(this))
                val l = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(12), dp(11), dp(12), dp(11))
                }
                l.addView(Plataforma.selo(this, c.slug, 34), LinearLayout.LayoutParams(dp(34), dp(34)))
                val tx = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, dp(8), 0) }
                tx.addView(Ui.texto(this, c.nome, 14.5f, if (sel) R.color.mp_destaque else R.color.mp_texto, true).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END })
                tx.addView(Ui.texto(this, (if (c.pct >= 0) "${c.pct}% concluído  ·  " else "") + quando(c.usado), 12f, R.color.mp_texto2))
                if (c.pct > 0) tx.addView(LinearProgressIndicator(this).apply {
                    max = 100; progress = c.pct; trackThickness = dp(4); trackCornerRadius = dp(2)
                    setIndicatorColor(cor(R.color.mp_destaque)); trackColor = cor(R.color.mp_superficie2)
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5) })
                l.addView(tx, LinearLayout.LayoutParams(0, -2, 1f))
                if (sel) l.addView(ImageView(this).apply {
                    setImageResource(R.drawable.ms_check); imageTintList = ColorStateList.valueOf(cor(R.color.mp_destaque))
                }, LinearLayout.LayoutParams(dp(22), dp(22)))
                linha.addView(l)
                linha.setOnClickListener {
                    folha.dismiss()
                    if (!sel) {
                        CursoApi.selecionar(this, c.slug)
                        indice = null; erro = null
                        carregar(atualizar = false)
                    }
                }
                linha.setOnLongClickListener { opcoesCurso(c.slug, c.nome) { folha.dismiss() }; true }
                cartao.addView(linha)
                linhas += linha to semAcento(c.nome + " " + plat.nome + " " + plat.sigla)
                doGrupo += linha
                // até 3 por site (o selecionado sempre aparece)
                if (i >= 3 && !sel) { linha.visibility = View.GONE; extras += linha }
            }
            val escondidas = doGrupo.filter { it in extras }
            if (escondidas.isNotEmpty()) {
                val mais = TextView(this).apply {
                    text = "Mostrar mais ${escondidas.size}"
                    textSize = 13.5f; gravity = Gravity.CENTER
                    setTextColor(cor(R.color.mp_destaque)); setTypeface(typeface, android.graphics.Typeface.BOLD)
                    setPadding(dp(12), dp(12), dp(12), dp(12)); background = ripple()
                }
                mais.setOnClickListener { escondidas.forEach { it.visibility = View.VISIBLE; extras -= it }; mais.visibility = View.GONE }
                cartao.addView(Ui.divisorLista(this))
                cartao.addView(mais)
                botoesMais += mais
            }
            corpoF.addView(cartao)
            cabecalhos += cab to doGrupo
        }
        corpoF.addView(Ui.texto(this, "Para adicionar um curso, abra-o no site pela aba Site.", 12.5f, R.color.mp_texto2).apply {
            gravity = Gravity.CENTER; setPadding(dp(8), dp(16), dp(8), 0)
        })
        folha.setContentView(android.widget.ScrollView(this).apply { addView(corpoF) })
        folha.setOnShowListener {
            folha.behavior.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
            folha.behavior.skipCollapsed = true
        }
        folha.show()
    }

    /** Opções de um curso (segurar na lista de cursos). */
    private fun opcoesCurso(slug: String, nome: String, fecharLista: () -> Unit) {
        val acoes = listOf<Pair<String, () -> Unit>>(
            "Atualizar os capítulos" to {
                fecharLista(); CursoApi.selecionar(this, slug); indice = null; erro = null; carregar(atualizar = true)
            },
            "Abrir no site" to {
                fecharLista()
                startActivity(Intent(this, MainActivity::class.java).putExtra("acao", "abrir").putExtra("url", CursoApi.urlDoCurso(slug))
                    .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
            },
            "Remover da lista" to {
                MaterialAlertDialogBuilder(this)
                    .setTitle("Remover \"$nome\"?")
                    .setMessage("O curso sai da lista. O progresso e os downloads continuam guardados; abrir o curso no site o traz de volta.")
                    .setPositiveButton("Remover") { _, _ ->
                        fecharLista()
                        CursoApi.removerCurso(this, slug)
                        indice = null; erro = null
                        carregar(atualizar = false)
                        Ui.aviso(this, "Curso removido da lista")
                    }
                    .setNegativeButton("Cancelar", null)
                    .show()
            }
        )
        MaterialAlertDialogBuilder(this)
            .setTitle(nome)
            .setItems(acoes.map { it.first }.toTypedArray()) { _, i -> acoes[i].second() }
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
