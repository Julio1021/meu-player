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

    /** Login do pCloud (para escolher uma pasta como curso): ao voltar conectado, abre as pastas. */
    private val loginPcloud = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { r ->
        if (r.resultCode == RESULT_OK && Pcloud.conectado(this)) {
            if (!Pcloud.configurou(this)) Pcloud.definir(this, auto = true, apagar = false)
            escolherPastaPcloud()
        }
    }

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
        // primeira vez com o visual novo: um aviso, com volta ao tema de antes
        App.temaAntesDaCoruja(this)?.let { antes ->
            window.decorView.postDelayed({
                if (isFinishing || isDestroyed) return@postDelayed
                Ui.aviso(this, "Visual novo: tema Coruja, nas cores do seu ícone", "Voltar ao anterior") {
                    App.definirTema(this, antes)
                    window.decorView.post { if (!isFinishing && !isDestroyed && !isChangingConfigurations) recreate() }
                }
            }, 700)
        }
        // YouTube: entra em "Meus cursos" quando há playlists na aba YouTube
        YtSite.garantir(this)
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
            runOnUiThread { if (isDestroyed) return@runOnUiThread; if (doCache != null) indice = doCache; carregando = doCache == null; montar() }
            if (atualizar || doCache == null) {
                val r = runCatching { CursoApi.indice(this, slug, atualizar = true) }
                r.exceptionOrNull()?.takeIf { it !is SemLogin }?.let { Registro.erro(applicationContext, "Playlists", "não atualizou o curso $slug", it) }
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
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

        val cfg = OrdemCaps.ler(this, ind.slug)
        val linhaCap = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(14), 0, dp(6))
        }
        linhaCap.addView(Ui.rotulo(this, "Capítulos").apply { setPadding(dp(4), 0, 0, 0) }, LinearLayout.LayoutParams(0, -2, 1f))
        if (caps.size > 1) linhaCap.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = Ui.fundo(if (cfg.modo == OrdemCaps.ORIGINAL) cor(R.color.mp_superficie2) else cor(R.color.mp_destaque_suave), dp(16).toFloat())
            setPadding(dp(10), dp(6), dp(12), dp(6))
            isClickable = true; foreground = ripple()
            contentDescription = "Ordem dos capítulos: ${OrdemCaps.nome(cfg.modo)}. Toque para mudar"
            addView(ImageView(this@PlaylistsActivity).apply {
                setImageResource(R.drawable.ms_ordem); imageTintList = ColorStateList.valueOf(cor(R.color.mp_destaque))
            }, LinearLayout.LayoutParams(dp(18), dp(18)).apply { rightMargin = dp(6) })
            addView(Ui.texto(this@PlaylistsActivity, OrdemCaps.curto(cfg.modo), 13f, R.color.mp_destaque, true))
            setOnClickListener { escolherOrdem(ind, caps) }
        })
        corpo.addView(linhaCap)
        val recencia = if (cfg.modo == OrdemCaps.RECENTES) caps.associate { c ->
            c.chapterId to (dados[c.chapterId]?.first?.third.orEmpty().maxOfOrNull { Progresso.de(this, it).quando } ?: 0L)
        } else emptyMap()
        capsDoCurso = caps
        listaCapitulos(ind, caps, dados, cfg, recencia)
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
    private fun listaCapitulos(ind: IndiceCurso, todos: List<CapituloCurso>, dados: Map<String, Triple<Triple<Int, Int, List<String>>?, Int, Int>>,
                               cfg: OrdemCaps.Config, recencia: Map<String, Long>) {
        val atualCap = Progresso.ultimo(this, ind.slug)?.first
        // número de cada capítulo = posição no site (não muda com a ordem escolhida)
        val numero = todos.withIndex().associate { it.value.chapterId to it.index + 1 }
        val porId = todos.associateBy { it.chapterId }
        val fixadas = cfg.fixadas.mapNotNull { porId[it] }.distinctBy { it.chapterId }
        val idsFixadas = fixadas.map { it.chapterId }.toSet()
        val ocultas = todos.filter { it.chapterId in cfg.ocultas && it.chapterId !in idsFixadas }
        val caps = OrdemCaps.ordenar(todos, cfg, recencia).filter { it.chapterId !in idsFixadas && it.chapterId !in cfg.ocultas }
        var ocultasConteudo: LinearLayout? = null
        var ocultasSeta: ImageView? = null
        // Estratégia Carreiras Jurídicas: o curso é a matéria — um grupo só, com o ⋮ "Baixar a matéria inteira" (como no Gran)
        val cj = Plataforma.de(ind.slug) == Plataforma.CJ
        val materiaCj = nomeExibido(ind.slug, ind.nome).ifBlank { "Matéria" }
        fun grupoDe(c: CapituloCurso): String {
            if (cj) return materiaCj
            val d = c.descricao.substringBefore(" · ", "")
            return if (c.descricao.contains(" · ") && d.isNotBlank() && !d.first().isDigit()) d else ""
        }
        val cartoes = ArrayList<Pair<View, String>>()                 // (cartão, texto para a busca)
        val grupos = LinkedHashMap<String, Triple<View, LinearLayout, ImageView>>() // nome → (cabeçalho, conteúdo, seta)
        val membros = HashMap<String, MutableList<View>>()
        fun abertoPadrao(g: String, temAtual: Boolean) = gruposAbertos[g] ?: (temAtual || cj)

        // busca (cursos com muitos capítulos)
        if (todos.size > 10) {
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
                    // buscando: as ocultas também aparecem
                    ocultasConteudo?.let { oc ->
                        val abrir = q.isNotEmpty() || ocultasAbertas
                        oc.visibility = if (abrir) View.VISIBLE else View.GONE
                        ocultasSeta?.rotation = if (abrir) 180f else 0f
                    }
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

        // fixadas: sempre no topo, na ordem em que foram fixadas
        if (fixadas.isNotEmpty()) {
            corpo.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(4), dp(2), 0, dp(8))
                addView(ImageView(this@PlaylistsActivity).apply {
                    setImageResource(R.drawable.ms_fixar); imageTintList = ColorStateList.valueOf(cor(R.color.mp_destaque))
                }, LinearLayout.LayoutParams(dp(16), dp(16)).apply { rightMargin = dp(6) })
                addView(Ui.texto(this@PlaylistsActivity, "Fixadas", 13f, R.color.mp_destaque, true))
            })
            fixadas.forEach { cap ->
                val cartao = cartaoCapitulo(ind, cap, numero[cap.chapterId] ?: 0, dados[cap.chapterId], fixada = true)
                cartoes += cartao to semAcento(cap.nome + " " + cap.descricao)
                corpo.addView(cartao, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
            }
            if (caps.isNotEmpty()) corpo.addView(Ui.divisorLista(this), LinearLayout.LayoutParams(-1, dp(2)).apply { topMargin = dp(4); bottomMargin = dp(14) })
        }

        caps.forEachIndexed { _, cap ->
            val g = if (cfg.modo == OrdemCaps.ORIGINAL) grupoDe(cap) else ""   // fora da ordem do site, sem agrupar
            val cartao = cartaoCapitulo(ind, cap, numero[cap.chapterId] ?: 0, dados[cap.chapterId])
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
                    // ⋮ da matéria: baixar todos os capítulos dela, numerados em sequência
                    addView(ImageView(this@PlaylistsActivity).apply {
                        setImageResource(R.drawable.ms_mais_opcoes); imageTintList = ColorStateList.valueOf(cor(R.color.mp_texto2))
                        setPadding(dp(8), dp(8), dp(8), dp(8))
                        background = TypedValue().let { tv -> theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true); getDrawable(tv.resourceId) }
                        contentDescription = "Opções da matéria $g"
                        setOnClickListener { opcoesMateria(ind, g, doGrupo) }
                    }, LinearLayout.LayoutParams(dp(40), dp(40)).apply { rightMargin = dp(2) })
                    addView(seta, LinearLayout.LayoutParams(dp(24), dp(24)))
                    setOnLongClickListener { opcoesMateria(ind, g, doGrupo); true }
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

        // ocultas: no fim, recolhidas
        if (ocultas.isNotEmpty()) {
            val conteudo = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = if (ocultasAbertas) View.VISIBLE else View.GONE }
            val seta = ImageView(this).apply {
                setImageResource(R.drawable.ms_expandir); imageTintList = ColorStateList.valueOf(cor(R.color.mp_texto2))
                rotation = if (ocultasAbertas) 180f else 0f
            }
            corpo.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), dp(12), dp(8), dp(12))
                isClickable = true; foreground = ripple()
                addView(Ui.texto(this@PlaylistsActivity, "Ocultas (${ocultas.size})", 14f, R.color.mp_texto2, true), LinearLayout.LayoutParams(0, -2, 1f))
                addView(seta, LinearLayout.LayoutParams(dp(22), dp(22)))
                setOnClickListener {
                    ocultasAbertas = conteudo.visibility != View.VISIBLE
                    conteudo.visibility = if (ocultasAbertas) View.VISIBLE else View.GONE
                    seta.animate().rotation(if (ocultasAbertas) 180f else 0f).setDuration(180).start()
                }
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
            ocultas.forEach { cap ->
                val cartao = cartaoCapitulo(ind, cap, numero[cap.chapterId] ?: 0, dados[cap.chapterId]).apply { alpha = 0.6f }
                cartoes += cartao to semAcento(cap.nome + " " + cap.descricao)
                conteudo.addView(cartao, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
            }
            corpo.addView(conteudo)
            ocultasConteudo = conteudo; ocultasSeta = seta
        }
    }

    /** Lista "Ocultas" aberta (enquanto a tela estiver aberta). */
    private var ocultasAbertas = false

    /** Capítulos do curso aberto (para mover/organizar). */
    private var capsDoCurso: List<CapituloCurso> = emptyList()

    /** Remonta a tela mantendo a posição da rolagem. */
    private fun remontar() {
        val y = rolagem.scrollY
        montar()
        rolagem.post { rolagem.scrollTo(0, y) }
    }

    // ------------------------------------------------------------ ordem dos capítulos

    private fun escolherOrdem(ind: IndiceCurso, caps: List<CapituloCurso>) {
        val cfg = OrdemCaps.ler(this, ind.slug)
        val nomes = arrayOf(
            "Original do site",
            "Minha ordem — você organiza (botão ⋮ do capítulo ou Organizar)",
            "Assistidas recentemente — a última que você viu primeiro",
            "A–Z — pelo nome"
        )
        MaterialAlertDialogBuilder(this)
            .setTitle("Ordem dos capítulos")
            .setSingleChoiceItems(nomes, OrdemCaps.modos.indexOf(cfg.modo)) { d, i ->
                cfg.modo = OrdemCaps.modos[i]
                OrdemCaps.salvar(this, ind.slug, cfg)
                d.dismiss()
                montar()
                if (cfg.modo == OrdemCaps.MANUAL && cfg.manual.isEmpty())
                    Ui.aviso(this, "Use o botão ⋮ de um capítulo para mover, ou Organizar para arrastar")
            }
            .setNeutralButton("Organizar…") { _, _ -> organizar(ind, caps) }
            .setNegativeButton("Fechar", null)
            .show()
    }

    /** Opções ao tocar e segurar um capítulo. */
    private fun opcoesCapitulo(ind: IndiceCurso, cap: CapituloCurso) {
        val caps = capsDoCurso
        val cfg = OrdemCaps.ler(this, ind.slug)
        val id = cap.chapterId
        val fixada = id in cfg.fixadas
        val oculta = id in cfg.ocultas
        val acoes = ArrayList<Pair<String, () -> Unit>>()
        val icones = HashMap<String, Int>()
        acoes += "Abrir" to { abrirCapitulo(ind, cap) }
        acoes += (if (fixada) "Desafixar do topo" else "Fixar no topo") to {
            if (fixada) cfg.fixadas.remove(id) else { cfg.fixadas.remove(id); cfg.fixadas.add(0, id); cfg.ocultas.remove(id) }
            OrdemCaps.salvar(this, ind.slug, cfg)
            Ui.aviso(this, if (fixada) "Desafixado" else "Fixado no topo")
            remontar()
        }
        if (fixada) {
            val i = cfg.fixadas.indexOf(id)
            if (i > 0) acoes += "Subir entre as fixadas" to { cfg.fixadas.removeAt(i); cfg.fixadas.add(i - 1, id); OrdemCaps.salvar(this, ind.slug, cfg); remontar() }
            if (i in 0 until cfg.fixadas.size - 1) acoes += "Descer entre as fixadas" to { cfg.fixadas.removeAt(i); cfg.fixadas.add(i + 1, id); OrdemCaps.salvar(this, ind.slug, cfg); remontar() }
        } else if (!oculta) {
            acoes += "Mover para o topo" to { mover(ind, caps, id, 1) }
            acoes += "Mover para o fim" to { mover(ind, caps, id, Int.MAX_VALUE) }
            acoes += "Mover para a posição…" to { moverPosicao(ind, caps, id) }
        }
        acoes += "Organizar a ordem…" to { organizar(ind, caps) }
        acoes += (if (oculta) "Voltar a mostrar" else "Ocultar desta lista") to {
            if (oculta) cfg.ocultas.remove(id) else { cfg.ocultas.add(id); cfg.fixadas.remove(id) }
            OrdemCaps.salvar(this, ind.slug, cfg)
            Ui.aviso(this, if (oculta) "Voltou para a lista" else "Ocultado — fica em \"Ocultas\", no fim da lista")
            remontar()
        }
        icones["Abrir"] = R.drawable.ms_play
        icones["Desafixar do topo"] = R.drawable.ms_fixar; icones["Fixar no topo"] = R.drawable.ms_fixar
        icones["Subir entre as fixadas"] = R.drawable.ms_topo; icones["Descer entre as fixadas"] = R.drawable.ms_fim
        icones["Mover para o topo"] = R.drawable.ms_topo; icones["Mover para o fim"] = R.drawable.ms_fim
        icones["Mover para a posição…"] = R.drawable.ms_posicao; icones["Organizar a ordem…"] = R.drawable.ms_arrastar
        icones["Voltar a mostrar"] = R.drawable.ms_ocultar; icones["Ocultar desta lista"] = R.drawable.ms_ocultar

        val folha = com.google.android.material.bottomsheet.BottomSheetDialog(this)
        val v = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(8), dp(6), dp(8), dp(22)) }
        v.addView(Ui.texto(this, cap.nome, 17f, R.color.mp_texto, true).apply {
            maxLines = 2; ellipsize = TextUtils.TruncateAt.END; setPadding(dp(16), dp(6), dp(16), 0)
        })
        v.addView(Ui.texto(this, "Capítulo ${caps.indexOfFirst { it.chapterId == id } + 1} no site  ·  ordem: ${OrdemCaps.nome(cfg.modo)}" +
            (if (fixada) "  ·  fixado" else "") + (if (oculta) "  ·  oculto" else ""), 12.5f, R.color.mp_texto2).apply {
            setPadding(dp(16), dp(2), dp(16), dp(10))
        })
        acoes.forEach { (nome, f) ->
            val linha = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(16), dp(13), dp(16), dp(13))
                isClickable = true; background = ripple()
                setOnClickListener { folha.dismiss(); f() }
            }
            linha.addView(ImageView(this).apply {
                icones[nome]?.let { setImageResource(it) }
                imageTintList = ColorStateList.valueOf(cor(R.color.mp_destaque))
            }, LinearLayout.LayoutParams(dp(22), dp(22)).apply { rightMargin = dp(16) })
            linha.addView(Ui.texto(this, nome, 15.5f, R.color.mp_texto))
            v.addView(linha)
        }
        folha.setContentView(v)
        folha.show()
    }

    /** Capítulos que aparecem na lista principal (sem fixadas e ocultas), na ordem manual atual. */
    private fun visiveisManual(cfg: OrdemCaps.Config, caps: List<CapituloCurso>, baseAtual: List<String>): MutableList<String> =
        baseAtual.filter { it !in cfg.fixadas && it !in cfg.ocultas }.toMutableList()

    /**
     * Move [id] para a [pos]ição (1 = topo) da lista principal. Fora da "Minha ordem",
     * parte da ordem que está na tela e passa para "Minha ordem".
     */
    private fun mover(ind: IndiceCurso, caps: List<CapituloCurso>, id: String, pos: Int) {
        val cfg = OrdemCaps.ler(this, ind.slug)
        val recencia = if (cfg.modo == OrdemCaps.RECENTES) caps.associate { c ->
            c.chapterId to (CursoApi.resumo(this, ind.slug, c.chapterId)?.third.orEmpty().maxOfOrNull { Progresso.de(this, it).quando } ?: 0L)
        } else emptyMap()
        val base = OrdemCaps.ordenar(caps, cfg, recencia).map { it.chapterId }
        val v = visiveisManual(cfg, caps, base)
        v.remove(id)
        v.add((pos - 1).coerceIn(0, v.size), id)
        val resto = base.filter { it !in v }
        val mudouModo = cfg.modo != OrdemCaps.MANUAL
        cfg.manual.clear(); cfg.manual.addAll(v + resto)
        cfg.modo = OrdemCaps.MANUAL
        OrdemCaps.salvar(this, ind.slug, cfg)
        Ui.aviso(this, (if (pos <= 1) "Movido para o topo" else if (pos == Int.MAX_VALUE) "Movido para o fim" else "Movido para a posição ${minOf(pos, v.size)}") +
            if (mudouModo) " · ordem: Minha ordem" else "")
        if (pos <= 1) montar() else remontar()
    }

    private fun moverPosicao(ind: IndiceCurso, caps: List<CapituloCurso>, id: String) {
        val cfg = OrdemCaps.ler(this, ind.slug)
        val total = caps.count { it.chapterId !in cfg.fixadas && it.chapterId !in cfg.ocultas }
        val campo = android.widget.EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            hint = "1 a $total"
            setTextColor(cor(R.color.mp_texto)); setHintTextColor(cor(R.color.mp_texto2))
        }
        val caixa = FrameLayout(this).apply { setPadding(dp(22), dp(8), dp(22), 0); addView(campo) }
        MaterialAlertDialogBuilder(this)
            .setTitle("Mover para a posição")
            .setMessage("A lista tem $total capítulos. 1 = topo.")
            .setView(caixa)
            .setPositiveButton("Mover") { _, _ ->
                val n = campo.text.toString().trim().toIntOrNull()
                if (n == null || n < 1) Ui.aviso(this, "Digite um número de 1 a $total")
                else mover(ind, caps, id, n.coerceAtMost(total))
            }
            .setNegativeButton("Cancelar", null)
            .show()
        campo.requestFocus()
    }

    /** Tela de arrastar para organizar toda a ordem (vira "Minha ordem" ao salvar). */
    private fun organizar(ind: IndiceCurso, caps: List<CapituloCurso>) {
        val cfg = OrdemCaps.ler(this, ind.slug)
        val porId = caps.associateBy { it.chapterId }
        val numero = caps.withIndex().associate { it.value.chapterId to it.index + 1 }
        val recencia = if (cfg.modo == OrdemCaps.RECENTES) caps.associate { c ->
            c.chapterId to (CursoApi.resumo(this, ind.slug, c.chapterId)?.third.orEmpty().maxOfOrNull { Progresso.de(this, it).quando } ?: 0L)
        } else emptyMap()
        val base = OrdemCaps.ordenar(caps, cfg, recencia).map { it.chapterId }
        val itens = visiveisManual(cfg, caps, base)
        if (itens.size < 2) { Ui.aviso(this, "Não há capítulos suficientes para organizar"); return }

        lateinit var toque: androidx.recyclerview.widget.ItemTouchHelper
        val adaptador = object : androidx.recyclerview.widget.RecyclerView.Adapter<androidx.recyclerview.widget.RecyclerView.ViewHolder>() {
            override fun getItemCount() = itens.size
            override fun onCreateViewHolder(p: android.view.ViewGroup, t: Int): androidx.recyclerview.widget.RecyclerView.ViewHolder {
                val linha = LinearLayout(this@PlaylistsActivity).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(14), dp(12), dp(8), dp(12))
                    background = Ui.cartaoLista(this@PlaylistsActivity).apply { cornerRadius = dp(14).toFloat() }
                    layoutParams = androidx.recyclerview.widget.RecyclerView.LayoutParams(-1, -2).apply { bottomMargin = dp(6) }
                }
                linha.addView(Ui.texto(this@PlaylistsActivity, "", 13f, R.color.mp_destaque, true).apply { minWidth = dp(30); tag = "n" })
                linha.addView(Ui.texto(this@PlaylistsActivity, "", 14.5f, R.color.mp_texto, true).apply {
                    maxLines = 2; ellipsize = TextUtils.TruncateAt.END; tag = "t"
                }, LinearLayout.LayoutParams(0, -2, 1f))
                linha.addView(ImageView(this@PlaylistsActivity).apply {
                    setImageResource(R.drawable.ms_arrastar); imageTintList = ColorStateList.valueOf(cor(R.color.mp_texto2))
                    setPadding(dp(8), dp(8), dp(8), dp(8)); tag = "a"
                    contentDescription = "Arrastar"
                }, LinearLayout.LayoutParams(dp(40), dp(40)))
                return object : androidx.recyclerview.widget.RecyclerView.ViewHolder(linha) {}
            }
            override fun onBindViewHolder(h: androidx.recyclerview.widget.RecyclerView.ViewHolder, pos: Int) {
                val cap = porId[itens[pos]]
                h.itemView.findViewWithTag<TextView>("n").text = "${pos + 1}"
                h.itemView.findViewWithTag<TextView>("t").text = cap?.nome ?: itens[pos]
                h.itemView.findViewWithTag<ImageView>("a").setOnTouchListener { _, e ->
                    if (e.actionMasked == MotionEvent.ACTION_DOWN) toque.startDrag(h)
                    false
                }
            }
        }
        val lista = androidx.recyclerview.widget.RecyclerView(this).apply {
            layoutManager = androidx.recyclerview.widget.LinearLayoutManager(this@PlaylistsActivity)
            adapter = adaptador
            setPadding(dp(16), dp(4), dp(16), dp(4)); clipToPadding = false
        }
        toque = androidx.recyclerview.widget.ItemTouchHelper(object : androidx.recyclerview.widget.ItemTouchHelper.SimpleCallback(
            androidx.recyclerview.widget.ItemTouchHelper.UP or androidx.recyclerview.widget.ItemTouchHelper.DOWN, 0) {
            override fun onMove(rv: androidx.recyclerview.widget.RecyclerView, de: androidx.recyclerview.widget.RecyclerView.ViewHolder,
                                para: androidx.recyclerview.widget.RecyclerView.ViewHolder): Boolean {
                val a = de.bindingAdapterPosition; val b = para.bindingAdapterPosition
                if (a < 0 || b < 0) return false
                itens.add(b, itens.removeAt(a))
                adaptador.notifyItemMoved(a, b)
                return true
            }
            override fun onSwiped(vh: androidx.recyclerview.widget.RecyclerView.ViewHolder, direcao: Int) {}
            override fun clearView(rv: androidx.recyclerview.widget.RecyclerView, vh: androidx.recyclerview.widget.RecyclerView.ViewHolder) {
                super.clearView(rv, vh)
                adaptador.notifyItemRangeChanged(0, itens.size)   // renumera
            }
        })
        toque.attachToRecyclerView(lista)
        val altura = (resources.displayMetrics.heightPixels * 0.62f).toInt()
        val caixa = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(Ui.texto(this@PlaylistsActivity, "Arraste pelo ☰ ou segure um item. Fixadas e ocultas ficam de fora.", 13f, R.color.mp_texto2).apply {
                setPadding(dp(22), dp(2), dp(22), dp(8))
            })
            addView(lista, LinearLayout.LayoutParams(-1, altura))
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("Organizar capítulos")
            .setView(caixa)
            .setPositiveButton("Salvar") { _, _ ->
                val c = OrdemCaps.ler(this, ind.slug)
                val resto = base.filter { it !in itens }
                c.manual.clear(); c.manual.addAll(itens + resto)
                c.modo = OrdemCaps.MANUAL
                OrdemCaps.salvar(this, ind.slug, c)
                Ui.aviso(this, "Ordem salva · Minha ordem")
                montar()
            }
            .setNeutralButton("Ordem do site") { _, _ ->
                val c = OrdemCaps.ler(this, ind.slug)
                c.manual.clear(); c.modo = OrdemCaps.ORIGINAL
                OrdemCaps.salvar(this, ind.slug, c)
                Ui.aviso(this, "Voltou para a ordem original do site")
                montar()
            }
            .setNegativeButton("Cancelar", null)
            .show()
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
            background = Ui.cartaoDestaque(this@PlaylistsActivity, 26f)
            setPadding(dp(20), dp(18), dp(20), dp(18))
            clipToOutline = true
        }
        // número grande à esquerda (na letra dos títulos), o resumo ao lado
        val topoH = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM }
        topoH.addView(Ui.titulo(txt(if (total > 0) "$pct%" else "—", 52f, hc.barra)).apply {
            includeFontPadding = false; letterSpacing = -0.03f
        })
        val ladoH = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, 0, dp(6)) }
        ladoH.addView(txt("Progresso do curso", 13.5f, branco, true))
        ladoH.addView(txt(if (total > 0) "${Nomes.duracaoCurta(visto.toInt())} de ${Nomes.duracaoCurta(total.toInt())} assistidas" else "Abra os capítulos para medir o progresso",
            13f, suave).apply { setPadding(0, dp(2), 0, 0) })
        topoH.addView(ladoH, LinearLayout.LayoutParams(0, -2, 1f))
        h.addView(topoH, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })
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
                addView(Ui.titulo(txt(valor, 17f, branco)))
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
        c.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Usar uma pasta do pCloud"; isAllCaps = false
            setIconResource(R.drawable.ms_nuvem); iconPadding = dp(8)
            setOnClickListener { escolherPastaPcloud() }
        }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(6) })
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
    // ---- baixar a matéria inteira (vários capítulos), numerada do primeiro ao último vídeo

    private fun opcoesMateria(ind: IndiceCurso, nome: String, caps: List<CapituloCurso>) {
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle(nome)
            .setItems(arrayOf("Baixar a matéria inteira (${caps.size} capítulos)")) { _, _ -> prepararMateria(ind, nome, caps) }
            .show()
    }

    @Volatile private var preparandoMateria = false

    /** Lê a lista de vídeos de cada capítulo (do aparelho ou do site), com progresso e Cancelar. */
    private fun prepararMateria(ind: IndiceCurso, nome: String, caps: List<CapituloCurso>) {
        if (preparandoMateria) return
        preparandoMateria = true
        var cancelado = false
        val janela = com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle("Preparando \"${nome.take(60)}\"")
            .setMessage("Lendo os vídeos dos capítulos…")
            .setCancelable(false)
            .setNegativeButton("Cancelar") { _, _ -> cancelado = true }
            .show()
        Thread {
            val lidos = ArrayList<Pair<CapituloCurso, List<Secao>>>()
            val falharam = ArrayList<String>()
            caps.forEachIndexed { i, cap ->
                if (cancelado) return@forEachIndexed
                runOnUiThread { if (janela.isShowing) janela.setMessage("Lendo os vídeos · capítulo ${i + 1} de ${caps.size}\n${cap.nome.take(70)}") }
                runCatching { CursoApi.secoes(this, ind.slug, cap, false) { _, _ -> } }
                    .onSuccess { ss -> if (ss.any { it.videos.isNotEmpty() }) lidos += cap to ss else falharam += cap.nome }
                    .onFailure { e -> falharam += cap.nome; Registro.erro(this, "Download", "matéria: não leu o capítulo \"${cap.nome.take(50)}\"", e) }
            }
            runOnUiThread {
                preparandoMateria = false
                if (janela.isShowing) janela.dismiss()
                if (cancelado || isDestroyed) return@runOnUiThread
                if (lidos.isEmpty()) {
                    com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                        .setTitle("Não deu para baixar a matéria")
                        .setMessage("Não consegui ler os vídeos de nenhum capítulo. Confira a internet (ou o login do site, pela aba Site) e tente de novo.")
                        .setPositiveButton("Ok", null).show()
                    return@runOnUiThread
                }
                confirmarMateria(ind, nome, lidos, falharam)
            }
        }.start()
    }

    private fun confirmarMateria(ind: IndiceCurso, nome: String, lidos: List<Pair<CapituloCurso, List<Secao>>>, falharam: List<String>) {
        val pedidos = BaixarCapitulo.pedidosMateria(lidos)
        val est = BaixarCapitulo.estados(this, pedidos.map { it.video })
        val faltam = pedidos.filter { p ->
            est[p.video.id]?.situacao.let { it != BaixarCapitulo.Situacao.BAIXADO && it != BaixarCapitulo.Situacao.NA_FILA && it != BaixarCapitulo.Situacao.BAIXANDO }
        }
        val prontos = pedidos.size - faltam.size
        if (faltam.isEmpty()) {
            com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle(nome)
                .setMessage("Os ${pedidos.size} vídeos da matéria já estão no celular ou na fila de downloads.")
                .setPositiveButton("Ver Downloads") { _, _ -> BarraNavegacao.ir(this, R.id.nav_downloads) }
                .setNegativeButton("Fechar", null).show()
            return
        }
        val tam = faltam.sumOf { BaixarCapitulo.tamanho(it.video, Qualidade.MAX) }
        val livre = BaixarCapitulo.espacoLivre()
        fun gb(b: Long) = if (b >= 1L shl 30) "%.1f GB".format(java.util.Locale("pt", "BR"), b / (1024.0 * 1024 * 1024)) else "${b / (1024 * 1024)} MB"
        val v = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(6), dp(24), 0) }
        v.addView(Ui.texto(this, "${lidos.size} capítulos · ${pedidos.size} vídeos" + (if (tam > 0) " · ~${gb(tam)} na qualidade máxima" else ""),
            14f, R.color.mp_texto, true))
        if (livre >= 0) v.addView(Ui.texto(this, "Espaço livre: ${gb(livre)}" + (if (tam > livre) " — pode não caber tudo" else ""),
            13f, if (tam > livre) R.color.mp_erro else R.color.mp_texto2).apply { setPadding(0, dp(4), 0, 0) })
        if (prontos > 0) v.addView(Ui.texto(this, "Já no celular ou na fila: $prontos (ficam como estão)", 13f, R.color.mp_texto2).apply { setPadding(0, dp(2), 0, 0) })
        if (falharam.isNotEmpty()) v.addView(Ui.texto(this,
            "Não consegui ler ${falharam.size} capítulo(s), que ficam de fora: ${falharam.take(3).joinToString(", ") { it.take(40) }}" +
                (if (falharam.size > 3) "…" else ""), 13f, R.color.mp_erro).apply { setPadding(0, dp(4), 0, 0) })
        v.addView(Ui.texto(this, "Nomes em sequência:", 13f, R.color.mp_texto2).apply { setPadding(0, dp(10), 0, dp(2)) })
        val exemplos = (faltam.take(3).map { it.titulo } + (if (faltam.size > 4) listOf("…") else emptyList()) +
            (if (faltam.size > 3) listOf(faltam.last().titulo) else emptyList()))
        v.addView(Ui.texto(this, exemplos.joinToString("\n"), 13f, R.color.mp_texto).apply {
            typeface = android.graphics.Typeface.MONOSPACE; textSize = 12f
            background = Ui.fundo(cor(R.color.mp_superficie2), dp(10).toFloat()); setPadding(dp(10), dp(8), dp(10), dp(8))
        })
        val vkNota = when {
            VkEnvio.conectado(this) && VkEnvio.auto(this) && !Vk.eh(ind.slug) ->
                "Envio ao VK ligado: cada vídeo vai para a sua lista" + (if (VkEnvio.soWifi(this)) " (no Wi-Fi)." else ".")
            else -> null
        }
        v.addView(Ui.texto(this, "Sempre na qualidade máxima. Baixa um por vez, também com o app fechado." + (vkNota?.let { "\n$it" } ?: ""),
            12.5f, R.color.mp_texto2).apply { setPadding(0, dp(10), 0, 0) })
        val dados = BaixarCapitulo.avisoDados(this)
        dados?.let { v.addView(Ui.texto(this, it, 12.5f, R.color.mp_alerta).apply { setPadding(0, dp(8), 0, 0) }) }
        fun baixar(pelosDados: Boolean) {
            val n = BaixarCapitulo.enfileirarPedidos(this, ind.slug, faltam, Qualidade.MAX, pelosDados)
            Registro.info(this, "Download", "matéria \"${nome.take(60)}\": $n vídeos na fila (${lidos.size} capítulos)" + if (pelosDados) " · pelos dados" else "")
            Ui.aviso(this, "$n ${if (n == 1) "vídeo entrou" else "vídeos entraram"} na fila" +
                if (dados != null && !pelosDados) " — baixa no Wi-Fi" else " de downloads")
        }
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle("Baixar \"${nome.take(60)}\"")
            .setView(androidx.core.widget.NestedScrollView(this).apply { addView(v) })
            .setPositiveButton(if (dados != null) "No Wi-Fi" else "Baixar ${faltam.size}") { _, _ -> baixar(false) }
            .apply { if (dados != null) setNeutralButton("Agora pelos dados") { _, _ -> baixar(true) } }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun cartaoCapitulo(ind: IndiceCurso, cap: CapituloCurso, n: Int, d: Triple<Triple<Int, Int, List<String>>?, Int, Int>?, fixada: Boolean = false): View {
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
            // segurar: fixar, mover, organizar, ocultar (o mesmo do botão ⋮)
            setOnLongClickListener { performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS); opcoesCapitulo(ind, cap); true }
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
                CursoApi.ehConcursos(ind.slug) || Qc.eh(ind.slug) || Vk.eh(ind.slug) || Ok.eh(ind.slug) || YtSite.eh(ind.slug) || Gran.eh(ind.slug) || Focus.eh(ind.slug) || PcloudCurso.eh(ind.slug) -> "toque para ver os vídeos"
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
        if (fixada) c.addView(ImageView(this).apply {
            setImageResource(R.drawable.ms_fixar); imageTintList = ColorStateList.valueOf(cor(R.color.mp_destaque))
            contentDescription = "Fixado no topo"
        }, LinearLayout.LayoutParams(dp(18), dp(18)).apply { leftMargin = dp(8) })
        // botão ⋮ visível: fixar, mover, organizar, ocultar
        c.addView(ImageView(this).apply {
            setImageResource(R.drawable.ms_mais_opcoes); imageTintList = ColorStateList.valueOf(cor(R.color.mp_texto2))
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = TypedValue().let { tv -> theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true); getDrawable(tv.resourceId) }
            contentDescription = "Opções de ${cap.nome}: fixar, mover, organizar"
            setOnClickListener { opcoesCapitulo(ind, cap) }
        }, LinearLayout.LayoutParams(dp(40), dp(40)).apply { leftMargin = dp(2); rightMargin = -dp(8) })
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
        if (n.isNotBlank() && n != slug && !n.startsWith("ec-") && !n.startsWith("qc-") && !n.startsWith("gr-") && !n.startsWith("fc-") && !n.startsWith("pc-")) return n
        return when (Plataforma.de(slug)) {
            Plataforma.EC -> "Curso ${slug.removePrefix("ec-")}"
            Plataforma.VK -> "VK Vídeo"
            Plataforma.OK -> "OK.ru"
            Plataforma.YT -> "YouTube"
            Plataforma.GR -> "Curso do Gran"
            Plataforma.FC -> "Curso do Focus"
            Plataforma.PC -> "Pasta do pCloud"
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

    /** Nome curto da aula onde parou no curso (do índice e da lista salvos), ou null. */
    private fun aulaOndeParou(slug: String): String? {
        val (capId, videoId) = Progresso.ultimo(this, slug) ?: return null
        val ind = CursoApi.indice(this, slug, false)
        val cap = ind.capitulos.firstOrNull { it.chapterId == capId } ?: return null
        val secoes = CursoApi.secoesSalvas(this, slug, cap) ?: return cap.nome
        val sec = secoes.firstOrNull { s -> s.videos.any { it.id == videoId } } ?: return cap.nome
        val v = sec.videos.first { it.id == videoId }
        return Nomes.curto(v.nome, sec.titulo)
    }

    /** ▶ do "Continuar": abre o curso e volta direto à aula onde parou. */
    private fun continuarCurso(slug: String) {
        if (slug != CursoApi.cursoAtual(this)) { CursoApi.selecionar(this, slug); indice = null; erro = null; carregar(atualizar = false) }
        Thread {
            val r = runCatching {
                val (capId, videoId) = Progresso.ultimo(this, slug) ?: return@runCatching null
                val ind = CursoApi.indice(this, slug, false)
                val cap = ind.capitulos.firstOrNull { it.chapterId == capId } ?: return@runCatching null
                val secoes = CursoApi.secoesSalvas(this, slug, cap) ?: return@runCatching null
                Triple(cap, secoes, videoId)
            }.getOrNull()
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (r != null) PlaylistPlayerActivity.tocar(this, slug, r.first.chapterId, r.first.nome, r.second, r.third)
                else Ui.aviso(this, "Abra o capítulo para continuar")
            }
        }.start()
    }

    /** Folha "Meus cursos": "Continuar" (aula onde parou) e as plataformas numa lista enxuta. */
    private fun escolherCurso() {
        val folha = com.google.android.material.bottomsheet.BottomSheetDialog(this)
        val atual = CursoApi.cursoAtual(this)
        val todos = CursoApi.cursos(this).map { (sl, nome) ->
            val (f, t) = CursoApi.progressoCurso(this, sl)
            object { val slug = sl; val nome = nomeExibido(sl, nome); val plat = Plataforma.de(sl)
                     val pct = if (t > 0) f * 100 / t else -1; val usado = CursoApi.quandoUsado(this@PlaylistsActivity, sl) }
        }
        val corpoF = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(4), dp(14), dp(26)) }

        // título + lupa (o campo de busca só aparece ao tocar na lupa)
        val topo = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(6), 0, 0, dp(10)) }
        topo.addView(Ui.texto(this, "Meus cursos", 20f, R.color.mp_texto, true), LinearLayout.LayoutParams(0, -2, 1f))
        val lupa = ImageButton(this).apply {
            setImageResource(R.drawable.ms_buscar); imageTintList = ColorStateList.valueOf(cor(R.color.mp_texto2))
            background = TypedValue().let { tv -> theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true); getDrawable(tv.resourceId) }
            contentDescription = "Buscar curso"
        }
        topo.addView(lupa, LinearLayout.LayoutParams(dp(40), dp(40)))
        corpoF.addView(topo)
        val busca = android.widget.EditText(this).apply {
            hint = "Buscar curso ou site"; textSize = 15f; isSingleLine = true; background = null
            setTextColor(cor(R.color.mp_texto)); setHintTextColor(cor(R.color.mp_texto2))
            setPadding(dp(10), dp(11), dp(10), dp(11))
        }
        val caixaBusca = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = Ui.cartaoLista(this@PlaylistsActivity).apply { cornerRadius = dp(14).toFloat() }
            setPadding(dp(12), 0, dp(6), 0); visibility = View.GONE
            addView(ImageView(this@PlaylistsActivity).apply {
                setImageResource(R.drawable.ms_buscar); imageTintList = ColorStateList.valueOf(cor(R.color.mp_texto2))
            }, LinearLayout.LayoutParams(dp(20), dp(20)))
            addView(busca, LinearLayout.LayoutParams(0, -2, 1f))
        }
        corpoF.addView(caixaBusca, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        lupa.setOnClickListener {
            val abrir = caixaBusca.visibility != View.VISIBLE
            caixaBusca.visibility = if (abrir) View.VISIBLE else View.GONE
            if (abrir) {
                busca.requestFocus()
                getSystemService(android.view.inputmethod.InputMethodManager::class.java).showSoftInput(busca, 0)
            } else busca.setText("")
        }

        fun selecionarCurso(slug: String) {
            folha.dismiss()
            if (slug != atual) {
                CursoApi.selecionar(this, slug)
                indice = null; erro = null
                carregar(atualizar = false)
            }
        }

        // ---- Continuar: os cursos usados por último que têm uma aula começada (um toque no ▶ volta à aula)
        val paraContinuar = todos.filter { Progresso.ultimo(this, it.slug) != null }.sortedByDescending { it.usado }.take(2)
        val secaoContinuar = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        if (paraContinuar.isNotEmpty()) {
            secaoContinuar.addView(Ui.texto(this, "Continuar", 13f, R.color.mp_texto2, true).apply { setPadding(dp(6), 0, 0, dp(6)) })
            paraContinuar.forEach { c ->
                val sel = c.slug == atual
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    background = Ui.cartaoLista(this@PlaylistsActivity, sel).apply { cornerRadius = dp(16).toFloat() }
                    foreground = ripple(); isClickable = true
                    setPadding(dp(12), dp(11), dp(8), dp(11))
                    contentDescription = "Abrir ${c.nome}"
                    setOnClickListener { selecionarCurso(c.slug) }
                    setOnLongClickListener { opcoesCurso(c.slug, c.nome) { folha.dismiss() }; true }
                }
                card.addView(Plataforma.selo(this, c.slug, 40), LinearLayout.LayoutParams(dp(40), dp(40)))
                val tx = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, dp(8), 0) }
                tx.addView(Ui.texto(this, c.nome, 15f, if (sel) R.color.mp_destaque else R.color.mp_texto, true).apply {
                    maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                })
                val sub = Ui.texto(this, c.plat.nome + (if (c.pct >= 0) "  ·  ${c.pct}%" else ""), 12f, R.color.mp_texto2).apply {
                    maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPadding(0, dp(1), 0, 0)
                }
                tx.addView(sub)
                if (c.pct > 0) tx.addView(LinearProgressIndicator(this).apply {
                    max = 100; progress = c.pct; trackThickness = dp(3); trackCornerRadius = dp(2)
                    setIndicatorColor(cor(R.color.mp_destaque)); trackColor = cor(R.color.mp_superficie2)
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
                card.addView(tx, LinearLayout.LayoutParams(0, -2, 1f))
                card.addView(ImageButton(this).apply {
                    setImageResource(R.drawable.ms_play); imageTintList = ColorStateList.valueOf(cor(R.color.mp_sobre_destaque))
                    background = Ui.fundo(cor(R.color.mp_destaque), dp(22).toFloat())
                    setPadding(dp(10), dp(10), dp(10), dp(10)); scaleType = ImageView.ScaleType.FIT_CENTER
                    contentDescription = "Continuar a aula de ${c.nome}"
                    setOnClickListener { folha.dismiss(); continuarCurso(c.slug) }
                }, LinearLayout.LayoutParams(dp(44), dp(44)))
                secaoContinuar.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
                // nome da aula onde parou (do que está salvo)
                Thread {
                    val aula = runCatching { aulaOndeParou(c.slug) }.getOrNull()
                    if (aula != null) runOnUiThread { if (!isDestroyed) sub.text = "${c.plat.nome}  ·  $aula" }
                }.start()
            }
            corpoF.addView(secaoContinuar, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }

        /** Um grupo por site: (bloco do site, conteúdo expansível ou null, linhas com texto de busca). */
        class Grupo(val cartao: View, val conteudo: LinearLayout?, val seta: ImageView?, val linhas: List<Pair<View, String>>, val textoSite: String)
        val grupos = ArrayList<Grupo>()

        // ---- Plataformas: lista enxuta num cartão só (o site em uso primeiro, depois do mais usado ao menos)
        corpoF.addView(Ui.texto(this, "Plataformas", 13f, R.color.mp_texto2, true).apply { setPadding(dp(6), 0, 0, dp(6) ) })
        val lista = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.cartaoLista(this@PlaylistsActivity).apply { cornerRadius = dp(18).toFloat() }
            clipToOutline = true
        }
        val platAtual = todos.firstOrNull { it.slug == atual }?.plat
        todos.map { it.plat }.distinct()
            .sortedWith(compareByDescending<Plataforma> { it == platAtual }.thenByDescending { p -> todos.filter { it.plat == p }.maxOf { it.usado } })
            .forEach { plat ->
            val ordenados = todos.filter { it.plat == plat }.sortedByDescending { it.usado }
            val temAtual = ordenados.any { it.slug == atual }
            val unico = ordenados.size == 1
            val bloco = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            if (lista.childCount > 0) bloco.addView(Ui.divisorLista(this))
            val cab = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(10), dp(12), dp(10))
                isClickable = true; background = ripple()
            }
            cab.addView(Plataforma.selo(this, ordenados.first().slug, 32), LinearLayout.LayoutParams(dp(32), dp(32)))
            val tx = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, dp(8), 0) }
            tx.addView(Ui.texto(this, plat.nome, 15f, if (temAtual) R.color.mp_destaque else R.color.mp_texto, true).apply {
                maxLines = 2; ellipsize = TextUtils.TruncateAt.END
            })
            // um curso só, com nome próprio: aparece embaixo do site
            val unicoNome = ordenados.first().nome.takeIf { unico && semAcento(it) != semAcento(plat.nome) }
            val detalhe = when {
                unicoNome != null -> unicoNome + (ordenados.first().pct.takeIf { it >= 0 }?.let { "  ·  $it%" } ?: "")
                unico && ordenados.first().pct >= 0 -> "${ordenados.first().pct}% concluído"
                !unico -> "${ordenados.size} cursos"
                else -> null
            }
            if (detalhe != null) tx.addView(Ui.texto(this, detalhe, 12f, R.color.mp_texto2).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
            cab.addView(tx, LinearLayout.LayoutParams(0, -2, 1f))
            if (temAtual) cab.addView(ImageView(this).apply {
                setImageResource(R.drawable.ms_check); imageTintList = ColorStateList.valueOf(cor(R.color.mp_destaque))
                contentDescription = "Curso aberto agora"
            }, LinearLayout.LayoutParams(dp(18), dp(18)).apply { rightMargin = dp(8) })
            bloco.addView(cab)

            if (unico) {
                val c = ordenados.first()
                cab.addView(ImageView(this).apply {
                    setImageResource(R.drawable.ms_chevron); imageTintList = ColorStateList.valueOf(cor(R.color.mp_texto2))
                }, LinearLayout.LayoutParams(dp(18), dp(18)))
                cab.contentDescription = "${plat.nome}: ${c.nome}" + if (temAtual) ", aberto agora" else ""
                cab.setOnClickListener { selecionarCurso(c.slug) }
                cab.setOnLongClickListener { opcoesCurso(c.slug, c.nome) { folha.dismiss() }; true }
                grupos += Grupo(bloco, null, null, listOf(bloco to semAcento(c.nome)), semAcento(plat.nome + " " + plat.sigla))
            } else {
                val seta = ImageView(this).apply {
                    setImageResource(R.drawable.ms_expandir); imageTintList = ColorStateList.valueOf(cor(R.color.mp_texto2))
                    rotation = if (temAtual) 180f else 0f
                }
                cab.addView(seta, LinearLayout.LayoutParams(dp(20), dp(20)))
                val conteudo = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = if (temAtual) View.VISIBLE else View.GONE }
                val linhas = ArrayList<Pair<View, String>>()
                ordenados.forEach { c ->
                    val sel = c.slug == atual
                    val linha = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(56), dp(9), dp(14), dp(9))
                        if (sel) { setBackgroundColor(cor(R.color.mp_destaque_suave)); foreground = ripple() } else background = ripple()
                        isClickable = true; isLongClickable = true
                        contentDescription = c.nome + if (sel) ", aberto agora" else ""
                    }
                    val t2 = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                    t2.addView(Ui.texto(this, c.nome, 14f, if (sel) R.color.mp_destaque else R.color.mp_texto, sel).apply {
                        maxLines = 2; ellipsize = TextUtils.TruncateAt.END
                    })
                    t2.addView(Ui.texto(this, (if (c.pct >= 0) "${c.pct}%  ·  " else "") + quando(c.usado), 11.5f, R.color.mp_texto2))
                    linha.addView(t2, LinearLayout.LayoutParams(0, -2, 1f))
                    if (sel) linha.addView(ImageView(this).apply {
                        setImageResource(R.drawable.ms_check); imageTintList = ColorStateList.valueOf(cor(R.color.mp_destaque))
                    }, LinearLayout.LayoutParams(dp(18), dp(18)).apply { leftMargin = dp(8) })
                    linha.setOnClickListener { selecionarCurso(c.slug) }
                    linha.setOnLongClickListener { opcoesCurso(c.slug, c.nome) { folha.dismiss() }; true }
                    conteudo.addView(linha)
                    linhas += linha to semAcento(c.nome)
                }
                bloco.addView(conteudo)
                cab.contentDescription = "${plat.nome}, ${ordenados.size} cursos. Toque para ${if (temAtual) "recolher" else "ver"}"
                cab.setOnClickListener {
                    val abrir = conteudo.visibility != View.VISIBLE
                    conteudo.visibility = if (abrir) View.VISIBLE else View.GONE
                    seta.animate().rotation(if (abrir) 180f else 0f).setDuration(180).start()
                }
                grupos += Grupo(bloco, conteudo, seta, linhas, semAcento(plat.nome + " " + plat.sigla))
            }
            lista.addView(bloco)
        }
        corpoF.addView(lista, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

        // buscando: os sites se abrem e mostram só o que combina
        val abertosAntes = grupos.associateWith { it.conteudo?.visibility == View.VISIBLE }
        busca.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(a: CharSequence?, b: Int, c: Int, d: Int) {}
            override fun onTextChanged(a: CharSequence?, b: Int, c: Int, d: Int) {}
            override fun afterTextChanged(e: android.text.Editable?) {
                val q = semAcento(e?.toString().orEmpty().trim())
                secaoContinuar.visibility = if (q.isEmpty()) View.VISIBLE else View.GONE
                grupos.forEach { g ->
                    if (q.isEmpty()) {
                        g.cartao.visibility = View.VISIBLE
                        g.linhas.forEach { (v, _) -> if (v !== g.cartao) v.visibility = View.VISIBLE }
                        val abrir = abertosAntes[g] == true
                        g.conteudo?.visibility = if (abrir) View.VISIBLE else View.GONE
                        g.seta?.rotation = if (abrir) 180f else 0f
                        return@forEach
                    }
                    val doSite = g.textoSite.contains(q)
                    var algum = false
                    g.linhas.forEach { (v, t) ->
                        val ok = doSite || t.contains(q)
                        if (ok) algum = true
                        if (v !== g.cartao) v.visibility = if (ok) View.VISIBLE else View.GONE
                    }
                    g.cartao.visibility = if (algum) View.VISIBLE else View.GONE
                    if (algum) { g.conteudo?.visibility = View.VISIBLE; g.seta?.rotation = 180f }
                }
            }
        })

        // pasta do pCloud como curso
        corpoF.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Adicionar pasta do pCloud"; isAllCaps = false; textSize = 14f
            setIconResource(R.drawable.ms_nuvem); iconPadding = dp(8)
            setOnClickListener { folha.dismiss(); escolherPastaPcloud() }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        corpoF.addView(Ui.texto(this, "Para adicionar um curso de site, abra-o pela aba Site.", 12.5f, R.color.mp_texto2).apply {
            gravity = Gravity.CENTER; setPadding(dp(8), dp(10), dp(8), 0)
        })
        folha.setContentView(android.widget.ScrollView(this).apply { addView(corpoF) })
        folha.setOnShowListener {
            folha.behavior.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
            folha.behavior.skipCollapsed = true
        }
        folha.show()
    }

    /**
     * Escolher uma pasta do pCloud como curso: navega pelas pastas (mostrando quantos
     * vídeos há em cada uma) e lê a escolhida já organizada em capítulos.
     */
    private fun escolherPastaPcloud() {
        if (!Pcloud.conectado(this)) {
            MaterialAlertDialogBuilder(this)
                .setTitle("Conectar o pCloud")
                .setMessage("Entre na sua conta do pCloud para escolher a pasta com as aulas. É o mesmo login usado para enviar os downloads.")
                .setPositiveButton("Conectar") { _, _ -> loginPcloud.launch(Intent(this, PcloudLoginActivity::class.java)) }
                .setNegativeButton("Cancelar", null)
                .show()
            return
        }
        val folha = com.google.android.material.bottomsheet.BottomSheetDialog(this)
        val caixa = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(4), dp(14), dp(18)) }
        val topo = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val voltar = ImageButton(this).apply {
            setImageResource(R.drawable.ms_voltar); imageTintList = ColorStateList.valueOf(cor(R.color.mp_texto))
            background = TypedValue().let { tv -> theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true); getDrawable(tv.resourceId) }
            contentDescription = "Pasta de cima"
        }
        topo.addView(voltar, LinearLayout.LayoutParams(dp(40), dp(40)))
        val titulos = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(6), 0, 0, 0) }
        titulos.addView(Ui.texto(this, "Escolher pasta do pCloud", 18f, R.color.mp_texto, true))
        val caminho = Ui.texto(this, "", 12.5f, R.color.mp_texto2).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.START }
        titulos.addView(caminho)
        topo.addView(titulos, LinearLayout.LayoutParams(0, -2, 1f))
        caixa.addView(topo)
        val carregandoBarra = LinearProgressIndicator(this).apply { isIndeterminate = true; trackThickness = dp(3); trackCornerRadius = dp(2) }
        caixa.addView(carregandoBarra, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        val lista = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.cartaoLista(this@PlaylistsActivity).apply { cornerRadius = dp(16).toFloat() }
            clipToOutline = true
        }
        val rolar = ScrollView(this).apply { addView(lista) }
        caixa.addView(rolar, LinearLayout.LayoutParams(-1, dp(340)).apply { topMargin = dp(10) })
        val info = Ui.texto(this, "", 13f, R.color.mp_texto2).apply { setPadding(dp(4), dp(10), dp(4), dp(6)) }
        caixa.addView(info)
        val usar = MaterialButton(this).apply { isAllCaps = false; textSize = 15f; isEnabled = false }
        caixa.addView(usar, LinearLayout.LayoutParams(-1, -2))

        val pilha = ArrayList<PcloudCurso.Pasta>()
        var pedido = 0
        fun abrir(id: Long, empilhar: Boolean) {
            val este = ++pedido
            carregandoBarra.visibility = View.VISIBLE
            usar.isEnabled = false
            Thread {
                val r = runCatching { PcloudCurso.abrirPasta(this, id) }
                runOnUiThread {
                    if (isDestroyed || este != pedido || !folha.isShowing) return@runOnUiThread
                    carregandoBarra.visibility = View.GONE
                    r.onFailure { e ->
                        info.text = e.message ?: "Não consegui abrir a pasta."
                        info.setTextColor(cor(R.color.mp_erro))
                        if (pilha.isNotEmpty()) usar.isEnabled = pilha.last().id != 0L
                    }
                    r.onSuccess { p ->
                        if (empilhar) pilha += p else if (pilha.isNotEmpty()) pilha[pilha.size - 1] = p else pilha += p
                        caminho.text = pilha.joinToString(" / ") { it.nome }
                        voltar.isEnabled = pilha.size > 1; voltar.alpha = if (pilha.size > 1) 1f else 0.35f
                        lista.removeAllViews()
                        if (p.subpastas.isEmpty()) lista.addView(Ui.texto(this, "Sem pastas aqui dentro.", 14f, R.color.mp_texto2).apply {
                            setPadding(dp(16), dp(18), dp(16), dp(18))
                        })
                        p.subpastas.sortedWith(compareBy(PcloudCurso.ordemNatural) { it.second }).forEachIndexed { i, (fid, nome) ->
                            if (i > 0) lista.addView(Ui.divisorLista(this))
                            val linha = LinearLayout(this).apply {
                                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                                setPadding(dp(14), dp(13), dp(12), dp(13)); background = ripple(); isClickable = true
                                contentDescription = "Pasta $nome"
                                setOnClickListener { info.text = ""; abrir(fid, true) }
                            }
                            linha.addView(ImageView(this).apply {
                                setImageResource(R.drawable.ms_pasta); imageTintList = ColorStateList.valueOf(Plataforma.PC.cor)
                            }, LinearLayout.LayoutParams(dp(24), dp(24)))
                            linha.addView(Ui.texto(this, nome, 15f, R.color.mp_texto).apply {
                                maxLines = 2; ellipsize = TextUtils.TruncateAt.END; setPadding(dp(12), 0, dp(8), 0)
                            }, LinearLayout.LayoutParams(0, -2, 1f))
                            linha.addView(ImageView(this).apply {
                                setImageResource(R.drawable.ms_chevron); imageTintList = ColorStateList.valueOf(cor(R.color.mp_texto2))
                            }, LinearLayout.LayoutParams(dp(20), dp(20)))
                            lista.addView(linha)
                        }
                        rolar.scrollTo(0, 0)
                        info.setTextColor(cor(R.color.mp_texto2))
                        info.text = when {
                            p.id == 0L -> "Entre na pasta onde estão as aulas."
                            p.midias > 0 || p.subpastas.isNotEmpty() -> buildString {
                                append(if (p.midias == 1) "1 vídeo aqui" else "${p.midias} vídeos aqui")
                                if (p.subpastas.isNotEmpty()) append(" · ${p.subpastas.size} ${if (p.subpastas.size == 1) "pasta" else "pastas"} (viram capítulos)")
                                if (p.pdfs > 0) append(" · ${p.pdfs} PDF")
                            }
                            else -> "Pasta vazia."
                        }
                        usar.text = if (p.id == 0L) "Escolha uma pasta" else "Usar \"${p.nome.take(40)}\" como curso"
                        usar.isEnabled = p.id != 0L && (p.midias > 0 || p.subpastas.isNotEmpty())
                    }
                }
            }.start()
        }
        voltar.setOnClickListener {
            if (pilha.size > 1) { pilha.removeAt(pilha.size - 1); info.text = ""; abrir(pilha.last().id, false) }
        }
        usar.setOnClickListener {
            val p = pilha.lastOrNull() ?: return@setOnClickListener
            val slug = PcloudCurso.slugDe(p.id)
            usar.isEnabled = false; usar.text = "Lendo a pasta…"
            carregandoBarra.visibility = View.VISIBLE
            Thread {
                val r = runCatching { PcloudCurso.indice(this, slug, atualizar = true) }
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    carregandoBarra.visibility = View.GONE
                    r.onSuccess { ind ->
                        folha.dismiss()
                        CursoApi.selecionar(this, slug)
                        indice = null; erro = null
                        carregar(atualizar = false)
                        val v = ind.capitulos.size
                        Ui.aviso(this, "\"${ind.nome}\" adicionada · $v ${if (v == 1) "capítulo" else "capítulos"}")
                    }
                    r.onFailure { e ->
                        info.setTextColor(cor(R.color.mp_erro)); info.text = e.message ?: "Não consegui ler a pasta."
                        usar.isEnabled = true; usar.text = "Usar \"${p.nome.take(40)}\" como curso"
                    }
                }
            }.start()
        }
        folha.setContentView(caixa)
        folha.setOnShowListener {
            folha.behavior.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
            folha.behavior.skipCollapsed = true
        }
        folha.show()
        abrir(0L, true)
    }

    /** Opções de um curso (segurar na lista de cursos). */
    private fun opcoesCurso(slug: String, nome: String, fecharLista: () -> Unit) {
        val acoes = listOf<Pair<String, () -> Unit>>(
            "Atualizar os capítulos" to {
                fecharLista(); CursoApi.selecionar(this, slug); indice = null; erro = null; carregar(atualizar = true)
            },
            (if (PcloudCurso.eh(slug)) "Abrir no pCloud" else "Abrir no site") to {
                fecharLista()
                if (PcloudCurso.eh(slug)) runCatching {
                    // app do pCloud (se tiver) ou o navegador
                    startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(CursoApi.urlDoCurso(slug))))
                } else startActivity(Intent(this, MainActivity::class.java).putExtra("acao", "abrir").putExtra("url", CursoApi.urlDoCurso(slug))
                    .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
            },
            "Remover da lista" to {
                MaterialAlertDialogBuilder(this)
                    .setTitle("Remover \"$nome\"?")
                    .setMessage(if (PcloudCurso.eh(slug)) "A pasta sai da lista (nada é apagado no pCloud). O progresso e os downloads continuam guardados; escolher a pasta de novo a traz de volta."
                        else "O curso sai da lista. O progresso e os downloads continuam guardados; abrir o curso no site o traz de volta.")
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
            .setPositiveButton("Copiar relatório") { _, _ ->
                getSystemService(android.content.ClipboardManager::class.java)
                    .setPrimaryClip(android.content.ClipData.newPlainText("Erro", Registro.semSegredos(txt) + "\n\n" + Registro.relatorio(this)))
                Ui.aviso(this, "Detalhes copiados")
            }
            .setNegativeButton("Fechar", null)
            .show()
    }
}
