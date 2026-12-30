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

    /** Playlist do Qconcursos esperando o arquivo .txt da organização (escolhido no seletor de arquivos). */
    private var organizandoSlug: String? = null
    private val escolherOrganizacao = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri ->
        val slug = organizandoSlug ?: return@registerForActivityResult
        organizandoSlug = null
        if (uri == null) return@registerForActivityResult
        val texto = runCatching { contentResolver.openInputStream(uri)!!.use { String(it.readBytes()) } }.getOrNull()
        if (texto.isNullOrBlank()) Ui.aviso(this, "Não consegui ler o arquivo") else conferirOrganizacao(slug, texto)
    }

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
        rolagem = RolagemVidro(this).apply {
            addView(corpo)
            setOnScrollChangeListener { _, _, y, _, oy -> barra.rolou(y - oy) }
        }
        Ui.margensDoSistema(rolagem, topo = true, baixo = false)
        raiz.addView(rolagem, FrameLayout.LayoutParams(-1, -1))
        // antes da barra: com o painel dela aberto, o voltar é dele
        onBackPressedDispatcher.addCallback(this, voltarAoPacote)
        barra = BarraNavegacao(this, raiz, R.id.nav_playlists)
        setContentView(raiz)
    }

    /** Matéria aberta pelo pacote: o voltar do celular leva ao pacote (e não para fora do app). */
    private val voltarAoPacote = object : androidx.activity.OnBackPressedCallback(false) {
        override fun handleOnBackPressed() { pacoteAberto?.let { trocarCurso(it, voltando = true) } ?: run { isEnabled = false } }
    }
    private var pacoteAberto: String? = null
    private var rolagemPacote = 0

    private fun trocarCurso(slug: String, voltando: Boolean = false) {
        CursoApi.selecionar(this, slug)
        indice = null; erro = null; semLogin = false; pacoteAberto = null
        carregar(atualizar = false)
        val y = if (voltando) rolagemPacote else 0
        rolagem.scrollTo(0, 0)
        if (y > 0) rolagem.postDelayed({ if (!isDestroyed && CursoApi.cursoAtual(this) == slug) rolagem.scrollTo(0, y) }, 120)
    }

    private fun abrirMateria(pacote: String, m: EcPacote.Materia) {
        rolagemPacote = rolagem.scrollY
        CursoApi.registrarCurso(this, pacote)
        CursoApi.registrarCurso(this, m.slug, m.nome)
        trocarCurso(m.slug)
        pacoteAberto = pacote
        voltarAoPacote.isEnabled = true
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_UP && ::rolagem.isInitialized &&
            !rolagem.canScrollVertically(1) && !rolagem.canScrollVertically(-1)) barra.mostrar()
        return super.dispatchTouchEvent(ev)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }

    private var decidindoConserto = false

    /**
     * VK: a aula foi reenviada e o vídeo novo toca. Pergunta se pode apagar o antigo (com defeito).
     * [pedido] = o da notificação tocada; sem ele, o primeiro que estiver esperando decisão.
     */
    private fun decidirConsertoVk(pedido: String?) {
        if (decidindoConserto) return
        val pend = VkConserto.pendentesDecisao(this)
        val t = pend.firstOrNull { it.optString("a") == pedido } ?: pend.firstOrNull() ?: return
        intent?.removeExtra("conserto_vk")
        val antiga = t.optString("a")
        decidindoConserto = true
        Janela(this)
            .setTitle("Aula consertada no VK ✓")
            .setMessage("\"${t.optString("t")}\" foi enviada de novo e o vídeo novo toca normalmente" +
                (if (t.optBoolean("pos")) ", na mesma posição da lista" else "") + ". O progresso da aula veio junto.\n\n" +
                "O vídeo antigo, com defeito, ainda está na sua conta do VK. Quer apagar?")
            .setPositiveButton("Apagar o antigo") { _, _ ->
                Thread {
                    val r = runCatching { VkConserto.apagarAntigo(applicationContext, antiga) }
                    runOnUiThread {
                        if (isDestroyed) return@runOnUiThread
                        if (r.isSuccess) Ui.aviso(this, "Vídeo antigo apagado do VK")
                        else Ui.aviso(this, "Não deu para apagar agora: ${r.exceptionOrNull()?.message ?: "erro"}. Pergunto de novo depois.")
                    }
                }.start()
            }
            .setNegativeButton("Manter os dois") { _, _ -> VkConserto.manterOsDois(this, antiga) }
            .setNeutralButton("Depois", null)
            .setOnDismissListener { decidindoConserto = false }
            .show()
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
        // VK: conserto de aula interrompido continua; conserto pronto pergunta sobre o vídeo antigo
        VkConserto.retomar(this)
        VkLista.retomar(this) { n -> runOnUiThread { if (!isDestroyed) Ui.aviso(this,
            if (n == 1) "1 vídeo que tinha saído da lista do VK voltou" else "$n vídeos que tinham saído da lista do VK voltaram") } }
        window.decorView.postDelayed({ if (!isFinishing && !isDestroyed) decidirConsertoVk(intent?.getStringExtra("conserto_vk")) }, 400)
        // YouTube: entra em "Meus cursos" quando há playlists na aba YouTube
        YtSite.garantir(this)
        // VK: entrou no VK pela aba Site mas a conta ainda não apareceu (celular lento/antigo): tenta agora
        if (CursoApi.cursos(this).none { Vk.eh(it.first) } && Vk.temLoginNoSite()) Thread {
            val r = runCatching { Vk.reconhecer(applicationContext) }.getOrNull()
            if (r != null) runOnUiThread { if (!isDestroyed) montar() }
        }.start()
        // OK.ru: o mesmo, para quem já usou a parte de vídeos do OK.ru na aba Site
        if (CursoApi.cursos(this).none { Ok.eh(it.first) } && Ok.temInteresse(this) && Ok.temLoginNoSite()) Thread {
            val r = runCatching { Ok.reconhecer(applicationContext, registrar = true) }.getOrNull()
            if (r != null) runOnUiThread { if (!isDestroyed) montar() }
        }.start()
        // da internet só quando falta o índice, o login falhou ou ele tem mais de 6 h
        val slug = CursoApi.cursoAtual(this)
        val idade = slug?.let { CursoApi.idadeIndice(this, it) }
        // TeraBox: reler todas as pastas pode demorar — só quando a pessoa pede (Atualizar)
        val tb = slug != null && Terabox.eh(slug)
        if (tb && semLogin) { semLogin = false; erro = null }   // pode ter entrado no site agora
        carregar(atualizar = if (tb) idade == null else semLogin || idade == null || (indice == null && idade > 6 * 3600_000L))
    }

    /** Mostra o cache na hora e atualiza pela internet em seguida. */
    private fun carregar(atualizar: Boolean) {
        val slug = CursoApi.cursoAtual(this)
        if (slug == null) { montar(); return }
        if (indice?.slug != slug) indice = null
        Thread {
            val doCache = runCatching { CursoApi.indice(this, slug, atualizar = false) }.getOrNull()
            // com o índice salvo, a lista aparece na hora; a atualização roda por trás, sem travar a tela
            runOnUiThread { if (isDestroyed || CursoApi.cursoAtual(this) != slug) return@runOnUiThread; if (doCache != null) indice = doCache; carregando = doCache == null; montar() }
            if (atualizar || doCache == null) {
                val r = runCatching { CursoApi.indice(this, slug, atualizar = true) }
                r.exceptionOrNull()?.takeIf { it !is SemLogin }?.let { Registro.erro(applicationContext, "Playlists", "não atualizou o curso $slug", it) }
                runOnUiThread {
                    if (isDestroyed || CursoApi.cursoAtual(this) != slug) return@runOnUiThread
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
        val titulos = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titulos.addView(Ui.texto(this, "Playlists", 28f, R.color.mp_texto, true))
        // saudação da hora e a data de hoje, discreta
        titulos.addView(Ui.texto(this, Ui.saudacao(), 13f, R.color.mp_texto2).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        cab.addView(titulos, LinearLayout.LayoutParams(0, -2, 1f))
        if (slug != null) cab.addView(if (carregando) CircularProgressIndicator(this).apply {
            isIndeterminate = true; indicatorSize = dp(22); trackThickness = dp(3)
        } else ImageButton(this).apply {
            setImageResource(R.drawable.ms_atualizar)
            imageTintList = ColorStateList.valueOf(Ui.corLamina(this@PlaylistsActivity, R.color.mp_texto2))
            background = if (VidroProfundo.ligado) VidroProfundo.botao(this@PlaylistsActivity, dp(22).toFloat())
                else TypedValue().let { tv -> theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true); getDrawable(tv.resourceId) }
            contentDescription = "Atualizar"
            setOnClickListener { atualizarCurso(slug) }
            VidroProfundo.tocavel(this)
        }, LinearLayout.LayoutParams(dp(44), dp(44)))
        corpo.addView(cab)

        // curso atual: cartão com o selo do site, nome e progresso (toque para trocar)
        val todosCursos = CursoApi.cursos(this)
        val dentroDePacote = EcPacote.materiasDe(this, todosCursos.map { it.first })
        val cursos = todosCursos.filter { it.first !in dentroDePacote }
        val pacote = slug?.let { EcPacote.pacoteDe(this, it) }
        voltarAoPacote.isEnabled = pacoteAberto != null && slug != pacoteAberto && pacote != null
        if (pacote != null) corpo.addView(linhaPacote(pacote), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        if (slug != null) {
            val nomeCurso = nomeExibido(slug, indice?.nome?.takeIf { it.isNotBlank() } ?: todosCursos.firstOrNull { it.first == slug }?.second)
            val plat = Plataforma.de(slug)
            val (feitos, conhecidos) = CursoApi.progressoCurso(this, slug)
            val chip = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = Ui.cartaoLista(this@PlaylistsActivity).apply { cornerRadius = dp(18).toFloat() }
                setPadding(dp(10), dp(9), dp(10), dp(9))
                isClickable = true; foreground = ripple()
                contentDescription = "Curso: $nomeCurso, ${plat.nome}. Toque para ver seus cursos; segure para as opções do curso"
                setOnClickListener { escolherCurso() }
                setOnLongClickListener { opcoesCurso(slug, nomeCurso) {}; true }
            }
            chip.addView(Plataforma.selo(this, slug, 36), LinearLayout.LayoutParams(dp(36), dp(36)))
            val tx = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), 0, dp(6), 0) }
            tx.addView(Ui.texto(this, nomeCurso, 14.5f, R.color.mp_texto, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
            // site + vídeos concluídos (a porcentagem por tempo fica no cartão grande, sem dois números diferentes)
            val nomeSite = plat.nome.removePrefix("Estratégia ").let { if (plat == Plataforma.EC) "Estratégia Concursos" else if (plat == Plataforma.CJ) "Carreiras Jurídicas" else if (plat == Plataforma.EV || plat == Plataforma.EM || plat == Plataforma.EO) plat.nome else it }
            val subCurso = listOfNotNull(
                if (EcPacote.eh(slug)) "Pacote" + (indice?.capitulos?.size?.let { "  ·  $it ${if (it == 1) "matéria" else "matérias"}" } ?: "")
                    else nomeSite.takeIf { !it.equals(nomeCurso.trim(), ignoreCase = true) },
                if (conhecidos > 0) "$feitos de $conhecidos ${if (conhecidos == 1) "vídeo" else "vídeos"}" else null
            ).joinToString("  ·  ").ifEmpty { nomeSite }
            tx.addView(Ui.texto(this, subCurso, 12f, R.color.mp_texto2).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
            chip.addView(tx, LinearLayout.LayoutParams(0, -2, 1f))
            if (cursos.size > 1) chip.addView(Ui.texto(this, "${cursos.size}", 12f, R.color.mp_destaque, true).apply {
                background = Ui.rebaixo(this@PlaylistsActivity, cor(R.color.mp_destaque_suave), dp(10).toFloat()); setPadding(dp(7), dp(2), dp(7), dp(2))
            })
            chip.addView(ImageView(this).apply {
                setImageResource(R.drawable.ms_expandir); imageTintList = ColorStateList.valueOf(cor(R.color.mp_destaque))
            }, LinearLayout.LayoutParams(dp(22), dp(22)).apply { leftMargin = dp(4) })
            Ui.afundar(chip)
            corpo.addView(chip, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(if (VidroProfundo.ligado) 12 else 4); bottomMargin = Ui.vao(this@PlaylistsActivity, 14f) })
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

        // pacote do Estratégia Concursos: em vez de capítulos, as matérias dele
        if (EcPacote.eh(ind.slug)) {
            listaMaterias(ind.slug)
            if (!animouEntrada) { animouEntrada = true; Ui.entrada(corpo, desde = 1) }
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
            val doSite = cfg.modo == OrdemCaps.ORIGINAL
            background = if (doSite) Ui.lamina(this@PlaylistsActivity, cor(R.color.mp_superficie2), dp(16).toFloat())
                else Ui.cheio(this@PlaylistsActivity, Ui.corAtivo(this@PlaylistsActivity), dp(16).toFloat(), ligado = true)
            val corOrdem = if (!VidroProfundo.ligado) cor(R.color.mp_destaque) else if (doSite) cor(R.color.mp_texto) else VidroProfundo.TINTA
            setPadding(dp(10), dp(6), dp(12), dp(6))
            isClickable = true; foreground = ripple()
            contentDescription = "Ordem dos capítulos: ${OrdemCaps.nome(cfg.modo)}. Toque para mudar"
            addView(ImageView(this@PlaylistsActivity).apply {
                setImageResource(R.drawable.ms_ordem); imageTintList = ColorStateList.valueOf(corOrdem)
            }, LinearLayout.LayoutParams(dp(18), dp(18)).apply { rightMargin = dp(6) })
            addView(Ui.texto(this@PlaylistsActivity, OrdemCaps.curto(cfg.modo), 13f, R.color.mp_destaque, true).apply { setTextColor(corOrdem) })
            setOnClickListener { escolherOrdem(ind, caps) }
            VidroProfundo.tocavel(this)
        })
        corpo.addView(linhaCap)
        val recencia = if (cfg.modo == OrdemCaps.RECENTES) caps.associate { c ->
            c.chapterId to (dados[c.chapterId]?.first?.third.orEmpty().maxOfOrNull { Progresso.de(this, it).quando } ?: 0L)
        } else emptyMap()
        capsDoCurso = caps
        listaCapitulos(ind, caps, dados, cfg, recencia)
        if (caps.isEmpty()) corpo.addView(Ui.texto(this, "Este curso não tem vídeos.", 14f, R.color.mp_texto2))
        // primeira vez com o curso na tela: os blocos entram em cascata (o cabeçalho fica parado)
        if (!animouEntrada) { animouEntrada = true; Ui.entrada(corpo, desde = 1) }
    }

    /** A entrada em cascata e o número subindo acontecem uma vez por abertura da tela. */
    private var animouEntrada = false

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
        val cj = Plataforma.de(ind.slug).let { it == Plataforma.CJ || it == Plataforma.EV || it == Plataforma.EM || it == Plataforma.EO }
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
                background = if (VidroProfundo.ligado) VidroProfundo.poco(this@PlaylistsActivity, dp(18).toFloat())
                    else Ui.cartaoLista(this@PlaylistsActivity).apply { cornerRadius = dp(16).toFloat() }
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
                corpo.addView(cartao, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = Ui.vao(this@PlaylistsActivity, 10f) })
            }
            if (caps.isNotEmpty()) corpo.addView(Ui.divisorLista(this), LinearLayout.LayoutParams(-1, dp(2)).apply { topMargin = dp(4); bottomMargin = dp(14) })
        }

        caps.forEachIndexed { _, cap ->
            val g = if (cfg.modo == OrdemCaps.ORIGINAL) grupoDe(cap) else ""   // fora da ordem do site, sem agrupar
            val cartao = cartaoCapitulo(ind, cap, numero[cap.chapterId] ?: 0, dados[cap.chapterId])
            cartoes += cartao to semAcento(cap.nome + " " + cap.descricao)
            val lp = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = Ui.vao(this@PlaylistsActivity, 10f) }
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
                corpo.addView(cab, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = Ui.vao(this@PlaylistsActivity, 10f) })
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
                val cartao = cartaoCapitulo(ind, cap, numero[cap.chapterId] ?: 0, dados[cap.chapterId]).apply { Ui.esmaecer(this, 0.6f) }
                cartoes += cartao to semAcento(cap.nome + " " + cap.descricao)
                conteudo.addView(cartao, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = Ui.vao(this@PlaylistsActivity, 10f) })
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
        Janela(this)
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
        if (Terabox.eh(ind.slug)) { acoes += "Preparar as aulas" to { prepararTerabox(ind.slug, cap.nome, listOf(cap)) }; icones["Preparar as aulas"] = R.drawable.ms_nuvem }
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

        val folha = Folha(this)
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
            val ic = ImageView(this).apply {
                icones[nome]?.let { setImageResource(it) }
                imageTintList = ColorStateList.valueOf(cor(R.color.mp_destaque))
            }
            linha.addView(ic, Ui.casaIcone(linha, ic, LinearLayout.LayoutParams(dp(22), dp(22)).apply { rightMargin = dp(16) }))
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
        Janela(this)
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
                    background = if (VidroProfundo.ligado) VidroProfundo.placa(this@PlaylistsActivity, dp(12).toFloat(), 3f)
                        else Ui.cartaoLista(this@PlaylistsActivity).apply { cornerRadius = dp(14).toFloat() }
                    layoutParams = androidx.recyclerview.widget.RecyclerView.LayoutParams(-1, -2).apply { bottomMargin = dp(if (VidroProfundo.ligado) 9 else 6) }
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
        val lista = ListaVidro(this).apply {
            layoutManager = androidx.recyclerview.widget.LinearLayoutManager(this@PlaylistsActivity)
            adapter = adaptador
            // (no Vidro Profundo, embaixo do último fica o lugar da sombra dele)
            setPadding(dp(16), dp(4), dp(16), dp(if (VidroProfundo.ligado) 26 else 4)); clipToPadding = false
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
            // com o peso, a lista encolhe quando a janela não tem essa altura toda: senão os últimos ficam escondidos atrás dos botões
            addView(lista, LinearLayout.LayoutParams(-1, altura, 1f))
        }
        Janela(this)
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
            // em tela estreita o nome curto deixa os três botões numa linha só (empilhados, o "Cancelar" ficava cortado)
            .setNeutralButton(if (resources.configuration.screenWidthDp < 400) "Original" else "Ordem do site") { _, _ ->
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
    private fun heroi(hc: Brilho.Heroi, pct: Int, total: Long, visto: Long, dias: Int, animar: Boolean = false) {
        val branco = hc.texto
        val suave = hc.texto2
        fun txt(t: String, tam: Float, cor: Int, negrito: Boolean = false) = TextView(this).apply {
            text = t; textSize = tam; setTextColor(cor); if (negrito) setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        val h = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.cartaoDestaque(this@PlaylistsActivity, 26f)
            setPadding(dp(20), dp(18), dp(20), dp(18))
            clipToOutline = !VidroProfundo.ligado
        }
        // número grande à esquerda (na letra dos títulos), o resumo ao lado
        val topoH = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM }
        topoH.addView(Ui.titulo(txt(if (total > 0) "$pct%" else "—", 52f, hc.barra)).apply {
            includeFontPadding = false; letterSpacing = -0.03f
            // na primeira vez, o número sobe até o progresso
            if (animar && total > 0) Ui.contar(this, pct, "%")
        })
        val ladoH = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, 0, dp(6)) }
        ladoH.addView(txt("Progresso do curso", 13.5f, branco, true))
        ladoH.addView(txt(if (total > 0) "${Nomes.duracaoCurta(visto.toInt())} de ${Nomes.duracaoCurta(total.toInt())} assistidas" else "Abra os capítulos para medir o progresso",
            13f, suave).apply { setPadding(0, dp(2), 0, 0) })
        topoH.addView(ladoH, LinearLayout.LayoutParams(0, -2, 1f))
        h.addView(topoH, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })
        if (VidroProfundo.ligado) h.addView(TuboVidro(this).apply { definir(pct / 100f, animar, 150) }, LinearLayout.LayoutParams(-1, -2))
        else h.addView(LinearProgressIndicator(this).apply {
            max = 100
            trackThickness = dp(6); trackCornerRadius = dp(3)
            setIndicatorColor(hc.barra); trackColor = hc.trilho
            val alvo = pct.coerceIn(0, 100)
            if (animar && alvo > 0) { progress = 0; postDelayed({ setProgressCompat(alvo, true) }, 150) } else progress = alvo
        }, LinearLayout.LayoutParams(-1, -2))
        val quadros = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(14), 0, 0) }
        fun quadro(icone: Int, rotulo: String, valor: String, corIcone: Int) = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = if (VidroProfundo.ligado) VidroProfundo.poco(this@PlaylistsActivity, dp(18).toFloat())
                else Ui.fundo(hc.quadro, dp(18).toFloat(), dp(1), hc.quadroBorda)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            addView(ImageView(this@PlaylistsActivity).apply {
                setImageResource(icone); imageTintList = ColorStateList.valueOf(if (VidroProfundo.ligado) VidroProfundo.sobre(corIcone) else hc.icone)
                background = if (VidroProfundo.ligado) VidroProfundo.gema(this@PlaylistsActivity, corIcone, dp(11).toFloat())
                    else Ui.fundo(corIcone, dp(16).toFloat())
                setPadding(dp(7), dp(7), dp(7), dp(7))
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
        corpo.addView(h, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = Ui.vao(this@PlaylistsActivity, 14f) })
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
        heroi(App.brilho.heroi, pct, total, visto, dias, animar = !animouEntrada)
    }

    private fun cartao(fundoId: Int = R.color.mp_superficie) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = if (fundoId == R.color.mp_superficie) Ui.cartao(this@PlaylistsActivity, 20f)
            else if (VidroProfundo.ligado) VidroProfundo.placa(this@PlaylistsActivity, dp(20).toFloat()).apply { veu = cor(fundoId) }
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
        val profundo = VidroProfundo.ligado
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.cartao(this@PlaylistsActivity, 20f)
            // Vidro Profundo: a imagem fica encaixada na placa, como uma tela, e a barra vermelha vai dentro dela
            if (profundo) setPadding(dp(10), dp(10), dp(10), dp(10)) else clipToOutline = true
            isClickable = true
            foreground = ripple()
            contentDescription = "Continuar assistindo"
            setOnClickListener { abrirCapitulo(ind, cap) }
        }
        Ui.afundar(c)
        // imagem 16:9 (degradê até a cena do vídeo chegar)
        val quadro = FrameLayout(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(cor(R.color.mp_card_inicio), cor(R.color.mp_card_fim))).apply {
                if (profundo) cornerRadius = dp(16).toFloat()
            }
            if (profundo) clipToOutline = true
        }
        val imagem = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; alpha = 0f }
        quadro.addView(imagem, FrameLayout.LayoutParams(-1, -1))
        quadro.addView(View(this).apply { setBackgroundColor(0x2E000000) }, FrameLayout.LayoutParams(-1, -1))
        Ui.encaixar(quadro, dp(16).toFloat())
        quadro.addView(ImageView(this).apply {
            setImageResource(R.drawable.ms_play)
            imageTintList = ColorStateList.valueOf(0xFF1C1C1E.toInt())
            // sobre a imagem, sempre branco
            background = if (VidroProfundo.ligado) VidroProfundo.gema(this@PlaylistsActivity, VidroProfundo.BRANCO, dp(28).toFloat())
                else Ui.fundo(0xF2FFFFFF.toInt(), dp(28).toFloat())
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }, FrameLayout.LayoutParams(dp(56), dp(56), Gravity.CENTER))
        val restante = TextView(this).apply {
            textSize = 12f; setTextColor(0xFFFFFFFF.toInt()); setTypeface(typeface, android.graphics.Typeface.BOLD)
            background = Ui.fundo(0xB3000000.toInt(), dp(6).toFloat())
            setPadding(dp(7), dp(2), dp(7), dp(2))
            visibility = View.GONE
        }
        quadro.addView(restante, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, dp(10), dp(10)) })
        val larg = resources.displayMetrics.widthPixels - dp(if (profundo) 52 else 32)
        c.addView(quadro, LinearLayout.LayoutParams(-1, larg * 9 / 16))
        // barra vermelha do quanto já foi
        val barraProg = LinearProgressIndicator(this).apply {
            max = 1000; trackThickness = dp(3); trackCornerRadius = 0
            setIndicatorColor(0xFFFF1E2D.toInt()); trackColor = cor(R.color.mp_superficie2)
        }
        if (profundo) {
            barraProg.trackColor = 0x59FFFFFF
            quadro.addView(barraProg, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        } else c.addView(barraProg, LinearLayout.LayoutParams(-1, -2))
        val t = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            if (profundo) setPadding(dp(8), dp(12), dp(8), dp(6)) else setPadding(dp(16), dp(12), dp(16), dp(14))
        }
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

    /** TeraBox: pede a conversão das aulas de [caps] antes de assistir (só no Wi-Fi; não baixa os vídeos). */
    private fun prepararTerabox(slug: String, nome: String, caps: List<CapituloCurso>) {
        fun janela() = Janela(this)
        TeraPreparo.andamento?.takeIf { TeraPreparoService.rodando }?.let { a ->
            janela().setTitle("Preparo em andamento").setMessage("${a.prontas} de ${a.total} aulas prontas." + (if (a.recado.isNotBlank()) "\n${a.recado}." else "") +
                "\n\n\"Juntar\" põe as aulas de \"${nome.take(60)}\" no fim da fila.")
                .setPositiveButton("Juntar") { _, _ -> pedirPreparo(slug, caps) }
                .setNegativeButton("Fechar", null).setNeutralButton("Parar tudo") { _, _ -> TeraPreparo.parar = true; Ui.aviso(this, "Preparo parado") }.show()
            return
        }
        Thread {
            val vs = caps.flatMap { c -> CursoApi.secoesSalvas(this, slug, c).orEmpty().flatMap { it.videos } }.distinctBy { it.id }
            val prontas = vs.count { TeraPreparo.pronta(this, it.id) }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                val faltam = vs.size - prontas
                if (faltam == 0) { Ui.aviso(this, if (vs.isEmpty()) "Não achei aulas aqui. Atualize a playlist" else "Todas as ${vs.size} aulas já estão prontas"); return@runOnUiThread }
                janela().setTitle("Preparar \"${nome.take(60)}\"?")
                    .setMessage("$faltam ${if (faltam == 1) "aula" else "aulas"} para conferir" + (if (prontas > 0) " ($prontas já prontas)" else "") +
                        ".\n\nO app pede ao TeraBox para converter as aulas, duas por vez, e mostra o andamento na notificação. Não baixa os vídeos e só roda no Wi-Fi. Pode levar horas em matérias grandes; dá para sair do app.")
                    .setPositiveButton("Preparar") { _, _ -> pedirPreparo(slug, caps) }
                    .setNegativeButton("Cancelar", null).show()
            }
        }.start()
    }

    private fun pedirPreparo(slug: String, caps: List<CapituloCurso>) {
        Thread {
            val vs = caps.flatMap { c -> CursoApi.secoesSalvas(this, slug, c).orEmpty().flatMap { it.videos } }.distinctBy { it.id }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                val n = runCatching { TeraPreparo.preparar(applicationContext, TeraPreparo.aulas(vs)) }.getOrElse { Registro.erro(this, "TeraBox", "não começou o preparo", it); -1 }
                Ui.aviso(this, when { n < 0 -> "Não consegui começar o preparo"; n == 0 -> "Essas aulas já estão prontas ou na fila"
                    Qualidade.redeMedida(this) -> "Na fila: começa quando houver Wi-Fi"; else -> "Preparando $n ${if (n == 1) "aula" else "aulas"}. Veja o andamento na notificação" })
            }
        }.start()
    }

    private fun opcoesMateria(ind: IndiceCurso, nome: String, caps: List<CapituloCurso>) {
        if (Terabox.eh(ind.slug)) {
            Janela(this).setTitle(nome)
                .setItems(arrayOf("Preparar a matéria inteira (${caps.size} ${if (caps.size == 1) "capítulo" else "capítulos"})")) { _, _ -> prepararTerabox(ind.slug, nome, caps) }.show()
            return
        }
        Janela(this)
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
        val janela = Janela(this)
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
                    Janela(this)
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
            Janela(this)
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
            background = Ui.rebaixo(this@PlaylistsActivity, cor(R.color.mp_superficie2), dp(10).toFloat()); setPadding(dp(10), dp(8), dp(10), dp(8))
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
        Janela(this)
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
        c.addView(anelProgresso(completo, feitos, pct, n), Ui.lugarAnel(this, 46f))
        val t = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, 0, 0) }
        t.addView(Ui.texto(this, cap.nome, 16f, if (completo) R.color.mp_texto2 else R.color.mp_texto, true).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END })
        val soContagem = qtd > 0 && Regex("^\\s*\\d+\\s+v[ií]deos?\\s*$", RegexOption.IGNORE_CASE).matches(cap.descricao)
        if (cap.descricao.isNotBlank() && !soContagem) t.addView(Ui.texto(this, cap.descricao, 13.5f, R.color.mp_texto2).apply {
            maxLines = 2; ellipsize = TextUtils.TruncateAt.END; setPadding(0, dp(2), 0, 0)
        })
        val dur = resumo?.second?.takeIf { it > 0 } ?: cap.estimativa
        val falta = if (qtd > 0) (dur.toLong() * (qtd - feitos) / qtd).toInt() else dur
        val meta = listOfNotNull(
            when {
                completo -> "concluído"
                qtd > 0 && feitos > 0 -> "$feitos de $qtd vídeos"
                qtd > 0 -> if (qtd == 1) "1 vídeo" else "$qtd vídeos"
                CursoApi.ehConcursos(ind.slug) || Qc.eh(ind.slug) || Vk.eh(ind.slug) || Ok.eh(ind.slug) || YtSite.eh(ind.slug) || Gran.eh(ind.slug) || Focus.eh(ind.slug) || Direcao.eh(ind.slug) || PcloudCurso.eh(ind.slug) || Terabox.eh(ind.slug) -> "toque para ver os vídeos"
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
        if (completo) Ui.esmaecer(c, 0.72f)
        return c
    }

    /** Anel do cartão: número (não começado), porcentagem ou ✓. */
    private fun anelProgresso(completo: Boolean, feitos: Int, pct: Int, n: Int): View {
        val anel = FrameLayout(this)
        val alvoAnel = if (completo) 100 else if (feitos > 0) pct.coerceAtLeast(3) else 0
        if (VidroProfundo.ligado) anel.addView(AnelVidro(this, cor = cor(if (completo) R.color.mp_ok else R.color.mp_destaque)).apply {
            definir(alvoAnel / 100f, !animouEntrada, 260)
        }, FrameLayout.LayoutParams(-1, -1))
        else anel.addView(CircularProgressIndicator(this).apply {
            isIndeterminate = false; max = 100
            // na primeira vez, os anéis enchem junto com a entrada da tela
            if (!animouEntrada && alvoAnel > 0) { progress = 0; postDelayed({ setProgressCompat(alvoAnel, true) }, 260) } else progress = alvoAnel
            indicatorSize = dp(46); trackThickness = dp(4); trackCornerRadius = dp(2)
            setIndicatorColor(cor(if (completo) R.color.mp_ok else R.color.mp_destaque))
            trackColor = (cor(R.color.mp_destaque) and 0x00FFFFFF) or 0x2E000000
        }, FrameLayout.LayoutParams(dp(46), dp(46), Gravity.CENTER))
        if (completo) anel.addView(ImageView(this).apply {
            setImageResource(R.drawable.ms_check); imageTintList = ColorStateList.valueOf(cor(R.color.mp_ok))
        }, FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
        else anel.addView(Ui.texto(this, if (feitos > 0) "$pct%" else "$n", if (feitos > 0) 11.5f else 15f,
            if (feitos > 0) R.color.mp_texto else if (VidroProfundo.ligado) R.color.mp_texto2 else R.color.mp_destaque, true).apply { gravity = Gravity.CENTER },
            FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        return anel
    }

    // ------------------------------------------------------------ pacote do Estratégia Concursos

    /** Botão Atualizar. Pacote lido só pela página não tem de onde atualizar sozinho: avisa e oferece abrir o site. */
    private fun atualizarCurso(slug: String) {
        carregar(atualizar = true)
        if (EcPacote.eh(slug) && EcPacote.guardado(this, slug)?.rota.isNullOrBlank())
            Ui.aviso(this, "Para atualizar a lista, abra o pacote no site", "Abrir") { abrirNoSite(EcPacote.urlDoPacote(slug)) }
    }

    private fun abrirNoSite(url: String) = startActivity(Intent(this, MainActivity::class.java).putExtra("acao", "abrir").putExtra("url", url)
        .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))

    /** Dentro de uma matéria: de qual pacote ela é, com volta à lista. */
    private fun linhaPacote(pacote: String): View = LinearLayout(this).apply {
        val nome = nomeExibido(pacote, EcPacote.guardado(this@PlaylistsActivity, pacote)?.nome)
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(44); setPadding(dp(4), 0, dp(8), 0)
        isClickable = true; background = ripple()
        contentDescription = "Voltar às matérias do pacote $nome"
        addView(ImageView(this@PlaylistsActivity).apply {
            setImageResource(R.drawable.ms_voltar); imageTintList = ColorStateList.valueOf(cor(R.color.mp_destaque))
        }, LinearLayout.LayoutParams(dp(20), dp(20)).apply { rightMargin = dp(8) })
        addView(Ui.texto(this@PlaylistsActivity, nome, 13.5f, R.color.mp_destaque, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END },
            LinearLayout.LayoutParams(0, -2, 1f))
        setOnClickListener { trocarCurso(pacote, voltando = pacoteAberto == pacote) }
    }

    /** As matérias do pacote, na ordem do site; a última aberta ganha o contorno cheio. */
    private fun listaMaterias(pacote: String) {
        val ms = EcPacote.guardado(this, pacote)?.materias.orEmpty()
        val ultima = ms.map { it to CursoApi.quandoUsado(this, it.slug) }.filter { it.second > 0 }.maxByOrNull { it.second }?.first
        corpo.addView(Ui.rotulo(this, "Matérias").apply { setPadding(dp(4), dp(8), 0, dp(8)) })
        val cartoes = ArrayList<Pair<View, String>>()
        if (ms.size > 10) corpo.addView(caixaDeBusca("Buscar matéria") { q ->
            cartoes.forEach { (v, t) -> v.visibility = if (q.isEmpty() || t.contains(q)) View.VISIBLE else View.GONE }
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        ms.forEachIndexed { i, m ->
            val c = cartaoMateria(pacote, m, i + 1, m == ultima)
            cartoes += c to semAcento(m.nome)
            corpo.addView(c, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = Ui.vao(this@PlaylistsActivity, 10f) })
        }
    }

    private fun cartaoMateria(pacote: String, m: EcPacote.Materia, n: Int, ultima: Boolean): View {
        val (feitos, total) = CursoApi.progressoCurso(this, m.slug)
        val aulas = if (CursoApi.idadeIndice(this, m.slug) == null) 0
            else runCatching { CursoApi.indice(this, m.slug, atualizar = false).capitulos.size }.getOrDefault(0)
        // "vídeos conhecidos" são os das aulas já abertas: a matéria só conta como concluída com todas elas abertas
        val abertas = if (total == 0) 0 else runCatching {
            CursoApi.indice(this, m.slug, atualizar = false).capitulos.count { CursoApi.resumo(this, m.slug, it.chapterId) != null }
        }.getOrDefault(0)
        val completo = total > 0 && feitos == total && abertas >= aulas
        val pct = if (total > 0) (feitos * 100 / total).let { if (it == 100 && !completo) 99 else it } else 0
        val nome = EcPacote.nomeDa(m)
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = Ui.cartao(this@PlaylistsActivity, 20f).apply {
                if (completo) setStroke(dp(2), (cor(R.color.mp_ok) and 0x00FFFFFF) or 0x59000000)
                else Ui.contornoLista(this@PlaylistsActivity, this, ultima)
            }
            setPadding(dp(14), dp(14), dp(14), dp(14))
            isClickable = true; foreground = ripple()
            contentDescription = "Matéria: $nome" + if (ultima) ", última aberta" else ""
            setOnClickListener { abrirMateria(pacote, m) }
        }
        Ui.afundar(c)
        c.addView(anelProgresso(completo, feitos, pct, n), Ui.lugarAnel(this, 46f))
        val t = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, dp(6), 0) }
        t.addView(Ui.texto(this, nome, 16f, if (completo) R.color.mp_texto2 else R.color.mp_texto, true).apply { maxLines = 3; ellipsize = TextUtils.TruncateAt.END })
        val meta = listOfNotNull(
            if (aulas > 0) "$aulas ${if (aulas == 1) "aula" else "aulas"}" else "toque para ver as aulas",
            if (completo) "concluída" else if (feitos > 0) "$feitos ${if (feitos == 1) "vídeo visto" else "vídeos vistos"}" else null,
            if (ultima) "última aberta" else null
        ).joinToString("  ·  ")
        t.addView(Ui.texto(this, meta, 13f, if (completo) R.color.mp_ok else R.color.mp_texto2).apply { setPadding(0, dp(3), 0, 0) })
        c.addView(t, LinearLayout.LayoutParams(0, -2, 1f))
        c.addView(ImageView(this).apply {
            setImageResource(R.drawable.ms_chevron); imageTintList = ColorStateList.valueOf(cor(R.color.mp_texto2))
        }, LinearLayout.LayoutParams(dp(20), dp(20)))
        return c
    }

    /** Campo de busca no estilo da tela; [mudou] recebe o texto sem acento. */
    private fun caixaDeBusca(dica: String, mudou: (String) -> Unit): View {
        val busca = android.widget.EditText(this).apply {
            hint = dica; textSize = 15f; isSingleLine = true; background = null
            setTextColor(cor(R.color.mp_texto)); setHintTextColor(cor(R.color.mp_texto2))
            setPadding(dp(10), dp(12), dp(10), dp(12))
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
        }
        busca.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(a: CharSequence?, b: Int, c: Int, d: Int) {}
            override fun onTextChanged(a: CharSequence?, b: Int, c: Int, d: Int) {}
            override fun afterTextChanged(e: android.text.Editable?) = mudou(semAcento(e?.toString().orEmpty().trim()))
        })
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = if (VidroProfundo.ligado) VidroProfundo.poco(this@PlaylistsActivity, dp(18).toFloat())
                else Ui.cartaoLista(this@PlaylistsActivity).apply { cornerRadius = dp(16).toFloat() }
            setPadding(dp(12), 0, dp(6), 0)
            addView(ImageView(this@PlaylistsActivity).apply {
                setImageResource(R.drawable.ms_buscar); imageTintList = ColorStateList.valueOf(cor(R.color.mp_texto2))
            }, LinearLayout.LayoutParams(dp(20), dp(20)))
            addView(busca, LinearLayout.LayoutParams(0, -2, 1f))
        }
    }

    private fun abrirCapitulo(ind: IndiceCurso, cap: CapituloCurso) {
        startActivity(Intent(this, CapituloActivity::class.java)
            .putExtra("slug", ind.slug).putExtra("capitulo", cap.chapterId))
    }

    /** Nome para mostrar (cursos ainda sem nome usam o código de forma legível). */
    private fun nomeExibido(slug: String, nome: String?): String {
        val n = nome?.trim().orEmpty()
        if (EcPacote.eh(slug)) return n.takeIf { it.isNotBlank() && it != slug } ?: "Pacote ${slug.removePrefix("ep-")}"
        if (Plataforma.de(slug) == Plataforma.EM) SiteEstrategia.nomeCurto(n.ifBlank { slug }).let { if (it != slug) return it }
        if (Plataforma.de(slug) == Plataforma.EO) SiteEstrategia.nomeCurtoOab(n.ifBlank { slug }).let { if (it != slug) return it }
        if (n.isNotBlank() && n != slug && !n.startsWith("ec-") && !n.startsWith("qc-") && !n.startsWith("gr-") && !n.startsWith("fc-") && !n.startsWith("dc-") && !n.startsWith("pc-")) return n
        return when (Plataforma.de(slug)) {
            Plataforma.EC -> "Curso ${slug.removePrefix("ec-")}"
            Plataforma.VK -> "VK Vídeo"
            Plataforma.OK -> "OK.ru"
            Plataforma.YT -> "YouTube"
            Plataforma.GR -> "Curso do Gran"
            Plataforma.FC -> "Curso do Focus"
            Plataforma.DC -> "Curso do Direção"
            Plataforma.PC -> "Pasta do pCloud"
            Plataforma.TB -> "Pasta do TeraBox"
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
        val folha = Folha(this)
        val aberto = CursoApi.cursoAtual(this)
        // matéria de um pacote fica dentro dele: o cartão marcado é o do pacote
        val atual = aberto?.let { EcPacote.pacoteDe(this, it) } ?: aberto
        val registrados = CursoApi.cursos(this)
        val dentroDePacote = EcPacote.materiasDe(this, registrados.map { it.first })
        val todos = registrados.filter { it.first !in dentroDePacote }.map { (sl, nome) ->
            val (f, t) = CursoApi.progressoCurso(this, sl)
            object { val slug = sl; val nome = nomeExibido(sl, nome); val plat = Plataforma.de(sl)
                     val pct = if (t > 0) f * 100 / t else -1; val usado = CursoApi.quandoUsado(this@PlaylistsActivity, sl)
                     val materias = if (EcPacote.eh(sl)) EcPacote.guardado(this@PlaylistsActivity, sl)?.materias.orEmpty() else emptyList()
                     // a busca acha o pacote também pelo nome das matérias
                     val busca = semAcento((listOf(nomeExibido(sl, nome)) + materias.map { it.nome }).joinToString(" "))
                     val rotulo = if (materias.isEmpty()) "" else "Pacote com ${materias.size} ${if (materias.size == 1) "matéria" else "matérias"}  ·  " }
        }
        val corpoF = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(4), dp(14), dp(26)) }

        // título + lupa (o campo de busca só aparece ao tocar na lupa)
        val topo = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(6), 0, 0, dp(10)) }
        topo.addView(Ui.texto(this, "Meus cursos", 20f, R.color.mp_texto, true), LinearLayout.LayoutParams(0, -2, 1f))
        val lupa = ImageButton(this).apply {
            setImageResource(R.drawable.ms_buscar); imageTintList = ColorStateList.valueOf(Ui.corLamina(this@PlaylistsActivity, R.color.mp_texto2))
            background = if (VidroProfundo.ligado) VidroProfundo.botao(this@PlaylistsActivity, dp(20).toFloat())
                else TypedValue().let { tv -> theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true); getDrawable(tv.resourceId) }
            contentDescription = "Buscar curso"
            VidroProfundo.tocavel(this)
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
            background = if (VidroProfundo.ligado) VidroProfundo.poco(this@PlaylistsActivity, dp(18).toFloat())
                else Ui.cartaoLista(this@PlaylistsActivity).apply { cornerRadius = dp(14).toFloat() }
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
            if (slug != aberto) trocarCurso(slug)
        }

        /** Um grupo por site: (cartão do site, conteúdo expansível ou null, linhas com texto de busca, abrir/fechar). */
        class Grupo(val cartao: View, val conteudo: LinearLayout?, val seta: ImageView?, val linhas: List<Pair<View, String>>, val textoSite: String)
        val grupos = ArrayList<Grupo>()

        // sites do usado mais recentemente para o menos
        todos.groupBy { it.plat }.entries.sortedByDescending { e -> e.value.maxOf { it.usado } }.forEach { (plat, lista) ->
            val ordenados = lista.sortedByDescending { it.usado }
            val temAtual = ordenados.any { it.slug == atual }
            val unico = ordenados.size == 1
            val cartao = CaixaCartao(this).apply {
                orientation = LinearLayout.VERTICAL
                background = Ui.cartaoLista(this@PlaylistsActivity, temAtual && (unico || !VidroProfundo.ligado)).apply { cornerRadius = dp(18).toFloat() }
                clipToOutline = !VidroProfundo.ligado
            }
            // linha do site: logotipo + nome (+ quantidade e seta quando tem vários cursos)
            val cab = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(12), dp(14), dp(12))
                isClickable = true; background = ripple()
            }
            cab.addView(Plataforma.selo(this, ordenados.first().slug, 38), LinearLayout.LayoutParams(dp(38), dp(38)))
            val txSite = Ui.texto(this, plat.nome, 16.5f, if (temAtual) R.color.mp_destaque else R.color.mp_texto, true).apply {
                maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPadding(dp(14), 0, dp(8), 0)
            }
            if (unico && EcPacote.eh(ordenados.first().slug)) cab.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(txSite)
                addView(Ui.texto(this@PlaylistsActivity, ordenados.first().nome, 12.5f, R.color.mp_texto2).apply {
                    maxLines = 2; ellipsize = TextUtils.TruncateAt.END; setPadding(dp(14), dp(2), dp(8), 0)
                })
            }, LinearLayout.LayoutParams(0, -2, 1f))
            else cab.addView(txSite, LinearLayout.LayoutParams(0, -2, 1f))
            if (temAtual) cab.addView(ImageView(this).apply {
                setImageResource(R.drawable.ms_check); imageTintList = ColorStateList.valueOf(cor(R.color.mp_destaque))
                contentDescription = "Curso aberto agora"
            }, LinearLayout.LayoutParams(dp(20), dp(20)).apply { rightMargin = dp(8) })
            cartao.addView(cab)

            if (unico) {
                // um curso só: um toque abre direto; segurar mostra as opções
                val c = ordenados.first()
                cab.addView(ImageView(this).apply {
                    setImageResource(R.drawable.ms_chevron); imageTintList = ColorStateList.valueOf(cor(R.color.mp_texto2))
                }, LinearLayout.LayoutParams(dp(20), dp(20)))
                cab.contentDescription = "${plat.nome}: ${c.nome}" + if (temAtual) ", aberto agora" else ""
                cab.setOnClickListener { selecionarCurso(c.slug) }
                cab.setOnLongClickListener { opcoesCurso(c.slug, c.nome) { folha.dismiss() }; true }
                grupos += Grupo(cartao, null, null, listOf(cartao to c.busca), semAcento(plat.nome + " " + plat.sigla))
            } else {
                cab.addView(Ui.texto(this, "${ordenados.size}", 12.5f, R.color.mp_destaque, true).apply {
                    background = Ui.rebaixo(this@PlaylistsActivity, cor(R.color.mp_destaque_suave), dp(10).toFloat()); setPadding(dp(8), dp(2), dp(8), dp(2))
                }, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(8) })
                val seta = ImageView(this).apply {
                    setImageResource(R.drawable.ms_expandir); imageTintList = ColorStateList.valueOf(cor(R.color.mp_destaque))
                    rotation = if (temAtual) 180f else 0f
                }
                cab.addView(seta, LinearLayout.LayoutParams(dp(22), dp(22)))
                val conteudo = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = if (temAtual) View.VISIBLE else View.GONE }
                val linhas = ArrayList<Pair<View, String>>()
                ordenados.forEach { c ->
                    val sel = c.slug == atual
                    val linha = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        if (sel) { background = Ui.linhaAtual(this@PlaylistsActivity); foreground = ripple() } else background = ripple()
                        isClickable = true; isLongClickable = true
                        contentDescription = c.nome + if (sel) ", aberto agora" else ""
                    }
                    linha.addView(Ui.divisorLista(this))
                    val tx = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(11), dp(14), dp(11)) }
                    val l1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                    l1.addView(Ui.texto(this, c.nome, 14.5f, if (sel) R.color.mp_destaque else R.color.mp_texto, true).apply {
                        maxLines = 2; ellipsize = TextUtils.TruncateAt.END
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                    if (sel) l1.addView(ImageView(this).apply {
                        setImageResource(R.drawable.ms_check); imageTintList = ColorStateList.valueOf(cor(R.color.mp_destaque))
                    }, LinearLayout.LayoutParams(dp(20), dp(20)).apply { leftMargin = dp(8) })
                    tx.addView(l1)
                    tx.addView(Ui.texto(this, c.rotulo + (if (c.pct >= 0) "${c.pct}% concluído  ·  " else "") + quando(c.usado), 12f, R.color.mp_texto2).apply {
                        setPadding(0, dp(2), 0, 0)
                    })
                    if (c.pct > 0) tx.addView(LinearProgressIndicator(this).apply {
                        max = 100; progress = c.pct; trackThickness = dp(4); trackCornerRadius = dp(2)
                        setIndicatorColor(Ui.corBarra(this@PlaylistsActivity)); trackColor = Ui.trilho(this@PlaylistsActivity)
                    }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
                    linha.addView(tx)
                    linha.setOnClickListener { selecionarCurso(c.slug) }
                    linha.setOnLongClickListener { opcoesCurso(c.slug, c.nome) { folha.dismiss() }; true }
                    conteudo.addView(linha)
                    linhas += linha to c.busca
                }
                cartao.addView(conteudo)
                cab.contentDescription = "${plat.nome}, ${ordenados.size} cursos. Toque para ${if (temAtual) "recolher" else "ver"}"
                cab.setOnClickListener {
                    val abrir = conteudo.visibility != View.VISIBLE
                    conteudo.visibility = if (abrir) View.VISIBLE else View.GONE
                    seta.animate().rotation(if (abrir) 180f else 0f).setDuration(180).start()
                }
                grupos += Grupo(cartao, conteudo, seta, linhas, semAcento(plat.nome + " " + plat.sigla))
            }
            corpoF.addView(cartao, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = Ui.vao(this@PlaylistsActivity, 10f) })
        }

        // buscando: os sites se abrem e mostram só o que combina
        val abertosAntes = grupos.associateWith { it.conteudo?.visibility == View.VISIBLE }
        busca.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(a: CharSequence?, b: Int, c: Int, d: Int) {}
            override fun onTextChanged(a: CharSequence?, b: Int, c: Int, d: Int) {}
            override fun afterTextChanged(e: android.text.Editable?) {
                val q = semAcento(e?.toString().orEmpty().trim())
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
        corpoF.addView(Ui.texto(this, "Para adicionar um curso (ou pacote) de site, abra-o pela aba Site.", 12.5f, R.color.mp_texto2).apply {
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
            Janela(this)
                .setTitle("Conectar o pCloud")
                .setMessage("Entre na sua conta do pCloud para escolher a pasta com as aulas. É o mesmo login usado para enviar os downloads.")
                .setPositiveButton("Conectar") { _, _ -> loginPcloud.launch(Intent(this, PcloudLoginActivity::class.java)) }
                .setNegativeButton("Cancelar", null)
                .show()
            return
        }
        val folha = Folha(this)
        val caixa = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(4), dp(14), dp(18)) }
        val topo = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val voltar = ImageButton(this).apply {
            setImageResource(R.drawable.ms_voltar); imageTintList = ColorStateList.valueOf(cor(R.color.mp_texto))
            background = TypedValue().let { tv -> theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true); getDrawable(tv.resourceId) }
            contentDescription = "Pasta de cima"
            if (VidroProfundo.ligado) { background = VidroProfundo.botao(this@PlaylistsActivity, dp(20).toFloat()); VidroProfundo.tocavel(this) }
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
        val lista = CaixaCartao(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.cartaoLista(this@PlaylistsActivity).apply { cornerRadius = dp(16).toFloat() }
            clipToOutline = !VidroProfundo.ligado
        }
        val rolar = RolagemVidro(this).apply { addView(lista) }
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
        val ehPacote = EcPacote.eh(slug)
        val acoes = listOf<Pair<String, () -> Unit>>(
            (if (ehPacote) "Atualizar as matérias" else "Atualizar os capítulos") to {
                fecharLista(); CursoApi.selecionar(this, slug); indice = null; erro = null; atualizarCurso(slug)
            },
            (if (PcloudCurso.eh(slug)) "Abrir no pCloud" else "Abrir no site") to {
                fecharLista()
                if (PcloudCurso.eh(slug)) runCatching {
                    // app do pCloud (se tiver) ou o navegador
                    startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(CursoApi.urlDoCurso(slug))))
                } else startActivity(Intent(this, MainActivity::class.java).putExtra("acao", "abrir").putExtra("url", CursoApi.urlDoCurso(slug))
                    .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
            },
        ) + (if (!ehPacote) listOf<Pair<String, () -> Unit>>(
            "Copiar lista de títulos" to { fecharLista(); copiarTitulos(slug, nome) }
        ) else emptyList()) + (if (Terabox.eh(slug)) listOf<Pair<String, () -> Unit>>(
            "Preparar todas as aulas" to {
                fecharLista()
                Thread {
                    val caps = runCatching { CursoApi.indice(this, slug, atualizar = false).capitulos }.getOrDefault(emptyList())
                    runOnUiThread { if (!isDestroyed) prepararTerabox(slug, nome, caps) }
                }.start()
            }
        ) else emptyList()) + (if (Qc.ehMaterial(slug)) listOf<Pair<String, () -> Unit>>(
            "Organizar por matéria…" to { fecharLista(); pedirOrganizacao(slug) }
        ) + (if (Qc.organizada(this, slug)) listOf<Pair<String, () -> Unit>>(
            "Voltar à ordem do site" to { fecharLista(); voltarOrdemDoSite(slug, nome) }
        ) else emptyList()) else emptyList()) + (if (EcPacote.pacoteDe(this, slug) != null) emptyList() else listOf<Pair<String, () -> Unit>>(
            // (a matéria de um pacote sai junto com ele)
            "Remover da lista" to {
                Janela(this)
                    .setTitle("Remover \"$nome\"?")
                    .setMessage(if (ehPacote) "O pacote e as matérias dele saem da lista. O progresso e os downloads continuam guardados; abrir o pacote no site o traz de volta."
                        else if (PcloudCurso.eh(slug)) "A pasta sai da lista (nada é apagado no pCloud). O progresso e os downloads continuam guardados; escolher a pasta de novo a traz de volta."
                        else if (Terabox.eh(slug)) "A playlist sai da lista (nada é apagado no TeraBox). O progresso continua guardado; criar a playlist da mesma pasta de novo a traz de volta."
                        else "O curso sai da lista. O progresso e os downloads continuam guardados; abrir o curso no site o traz de volta.")
                    .setPositiveButton("Remover") { _, _ ->
                        fecharLista()
                        if (ehPacote) CursoApi.removerPacote(this, slug) else CursoApi.removerCurso(this, slug)
                        indice = null; erro = null
                        carregar(atualizar = false)
                        Ui.aviso(this, if (ehPacote) "Pacote removido da lista" else "Curso removido da lista")
                    }
                    .setNegativeButton("Cancelar", null)
                    .show()
            }
        ))
        Janela(this)
            .setTitle(nome)
            .setItems(acoes.map { it.first }.toTypedArray()) { _, i -> acoes[i].second() }
            .show()
    }

    /**
     * "Copiar lista de títulos": todos os vídeos da playlist em texto (posição, capítulo, título e
     * duração), na ordem atual — para conferir ou mandar para organizar. Sem links nem login.
     * Lê o que já está guardado no aparelho; capítulo ainda não aberto pode ser buscado no site.
     */
    private fun copiarTitulos(slug: String, nome: String) {
        val aviso = Janela(this).setTitle("Lendo a playlist…").setMessage("Começando…").setCancelable(false).show()
        Thread {
            val sb = StringBuilder()
            var total = 0
            var naoLidos = 0
            val erroGeral = runCatching {
                val ind = indice?.takeIf { it.slug == slug } ?: CursoApi.indice(this, slug, atualizar = false)
                val caps = ind.capitulos
                caps.forEachIndexed { i, cap ->
                    runOnUiThread { if (!isDestroyed) aviso.setMessage("Capítulo ${i + 1} de ${caps.size}\n${cap.nome}") }
                    val secs = runCatching { CursoApi.secoes(this, slug, cap, false) { _, _ -> } }.getOrElse { naoLidos++; emptyList() }
                    if (secs.sumOf { it.videos.size } == 0) return@forEachIndexed
                    sb.append('\n').append('[').append(cap.nome.trim()).append(']')
                    if (cap.descricao.isNotBlank()) sb.append(" — ").append(cap.descricao.trim())
                    sb.append('\n')
                    secs.forEach { sec ->
                        if (sec.videos.isEmpty()) return@forEach
                        val tituloSec = sec.titulo.trim()
                        if (secs.size > 1 && tituloSec.isNotBlank() && tituloSec != cap.nome.trim()) sb.append("  — ").append(tituloSec).append('\n')
                        sec.videos.forEach { v ->
                            total++
                            sb.append(String.format(java.util.Locale.ROOT, "%03d", total)).append(" · ").append(v.nome.replace('\n', ' ').trim())
                            if (v.duracao > 0) sb.append(" · ").append(duracaoTexto(v.duracao))
                            sb.append('\n')
                        }
                    }
                }
            }.exceptionOrNull()
            val cabecalho = "Playlist: $nome — ${Plataforma.de(slug).nome} ($total ${if (total == 1) "vídeo" else "vídeos"})\n" +
                (if (naoLidos > 0) "($naoLidos ${if (naoLidos == 1) "capítulo não pôde ser lido" else "capítulos não puderam ser lidos"})\n" else "")
            val texto = cabecalho + sb.toString()
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                aviso.dismiss()
                if (total == 0) {
                    Janela(this).setTitle("Nada para copiar")
                        .setMessage(erroGeral?.message?.let { "Não deu para ler a playlist: $it" } ?: "Esta playlist ainda não tem vídeos guardados. Abra um capítulo e tente de novo.")
                        .setPositiveButton("OK", null).show()
                    return@runOnUiThread
                }
                resultadoTitulos(slug, texto, total)
            }
        }.start()
    }

    // ---------------------------------------------------------------- organizar por matéria (Qconcursos)

    /** De onde vem o texto da organização: área de transferência ou arquivo .txt. */
    private fun pedirOrganizacao(slug: String) {
        Janela(this)
            .setTitle("Organizar por matéria")
            .setMessage("Use o texto de organização (matéria › tema › vídeos) que recebeu. " +
                "Antes de aplicar, o app mostra quantos vídeos encontrou. Dá para voltar à ordem do site quando quiser.")
            .setPositiveButton("Escolher arquivo .txt") { _, _ ->
                organizandoSlug = slug
                runCatching { escolherOrganizacao.launch(arrayOf("text/*", "application/octet-stream")) }
                    .onFailure { organizandoSlug = null; Ui.aviso(this, "Não deu para abrir os arquivos") }
            }
            .setNegativeButton("Colar texto copiado") { _, _ ->
                val txt = runCatching {
                    getSystemService(android.content.ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()
                }.getOrNull()
                if (txt.isNullOrBlank()) Ui.aviso(this, "Nada copiado. Copie o texto da organização e tente de novo.")
                else conferirOrganizacao(slug, txt)
            }
            .setNeutralButton("Cancelar", null)
            .show()
    }

    /** Mostra o que a organização faria (matérias, temas, vídeos achados e de fora) e aplica se confirmar. */
    private fun conferirOrganizacao(slug: String, texto: String) {
        Thread {
            val c = runCatching { Qc.previaOrganizacao(this, slug, texto) }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                val r = c.getOrNull()
                if (r == null || r.colocados == 0) {
                    Janela(this).setTitle("Não deu para organizar")
                        .setMessage(c.exceptionOrNull()?.message ?: ("Nenhum vídeo do texto foi encontrado nesta playlist. " +
                            "Confira se é o texto desta playlist (matérias com \"=== Nome ===\", temas numerados e os vídeos embaixo)."))
                        .setPositiveButton("OK", null).show()
                    return@runOnUiThread
                }
                val sb = StringBuilder()
                sb.append("${r.materias.size} ${if (r.materias.size == 1) "matéria" else "matérias"} · ${r.temas.size} temas · ${r.colocados} vídeos no lugar\n\n")
                r.materias.forEach { m ->
                    val ts = r.temas.filter { it.first.materia == m }
                    sb.append("• $m: ${ts.size} ${if (ts.size == 1) "tema" else "temas"}, ${ts.sumOf { it.second.size }} vídeos\n")
                }
                if (r.semLugar > 0) sb.append("\n${r.semLugar} ${if (r.semLugar == 1) "vídeo da playlist não está" else "vídeos da playlist não estão"} no texto: " +
                    "ficam no fim, em \"${QcOrganizacao.SEM_MATERIA}\".")
                if (r.naoAchados.isNotEmpty()) sb.append("\n\n${r.naoAchados.size} ${if (r.naoAchados.size == 1) "título do texto não foi encontrado" else "títulos do texto não foram encontrados"}:\n" +
                    r.naoAchados.take(5).joinToString("\n") { "– " + it.take(70) } + if (r.naoAchados.size > 5) "\n…" else "")
                Janela(this).setTitle("Organizar a playlist?")
                    .setMessage(sb.toString())
                    .setPositiveButton("Organizar") { _, _ ->
                        runCatching { Qc.aplicarOrganizacao(this, slug, r) }
                            .onSuccess {
                                Registro.info(this, "Playlists", "organizada por matéria: ${r.materias.size} matérias, ${r.temas.size} temas, ${r.colocados} vídeos, ${r.semLugar} sem lugar")
                                CursoApi.selecionar(this, slug); indice = null; erro = null; carregar(atualizar = false)
                                Ui.aviso(this, "Playlist organizada: ${r.materias.size} matérias, ${r.temas.size} temas")
                            }
                            .onFailure { Ui.aviso(this, "Não deu para organizar: ${it.message}") }
                    }
                    .setNegativeButton("Cancelar", null).show()
            }
        }.start()
    }

    private fun voltarOrdemDoSite(slug: String, nome: String) {
        Janela(this).setTitle("Voltar à ordem do site?")
            .setMessage("\"$nome\" volta a ser uma lista única, na ordem do site. O progresso e os downloads continuam. " +
                "Dá para organizar de novo depois.")
            .setPositiveButton("Voltar") { _, _ ->
                runCatching { Qc.voltarOrdemDoSite(this, slug) }
                    .onSuccess { CursoApi.selecionar(this, slug); indice = null; erro = null; carregar(atualizar = false); Ui.aviso(this, "Ordem do site de volta") }
                    .onFailure { Ui.aviso(this, "Não deu: ${it.message}") }
            }
            .setNegativeButton("Cancelar", null).show()
    }

    private fun duracaoTexto(s: Int) = if (s >= 3600) String.format(java.util.Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
        else String.format(java.util.Locale.ROOT, "%d:%02d", s / 60, s % 60)

    /** Lista pronta: copiar (listas comuns) ou salvar como .txt em Downloads (listas enormes). */
    private fun resultadoTitulos(slug: String, texto: String, total: Int) {
        val grande = texto.length > 400_000   // acima disso a área de transferência do Android pode recusar
        val d = Janela(this).setTitle("Lista de títulos ($total ${if (total == 1) "vídeo" else "vídeos"})")
            .setMessage(texto.lineSequence().take(8).joinToString("\n") + if (total > 6) "\n…" else "")
            .setNeutralButton("Fechar", null)
            .setNegativeButton("Salvar .txt") { _, _ -> salvarTitulos(slug, texto) }
        if (!grande) d.setPositiveButton("Copiar") { _, _ ->
            getSystemService(android.content.ClipboardManager::class.java)
                .setPrimaryClip(android.content.ClipData.newPlainText("Lista de títulos", texto))
            Ui.aviso(this, "Lista copiada ($total ${if (total == 1) "vídeo" else "vídeos"})")
        }
        d.show()
    }

    /** Salva a lista em Downloads (lista-de-titulos-<curso>.txt). */
    private fun salvarTitulos(slug: String, texto: String) {
        val arquivo = "lista-de-titulos-" + slug.replace(Regex("[^A-Za-z0-9_-]+"), "_").take(60) + ".txt"
        val ok = runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                val valores = android.content.ContentValues().apply {
                    put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, arquivo)
                    put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "text/plain")
                    put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS)
                }
                val uri = contentResolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, valores) ?: error("sem acesso a Downloads")
                contentResolver.openOutputStream(uri)!!.use { it.write(texto.toByteArray()) }
                "Downloads/$arquivo"
            } else {
                val f = java.io.File(getExternalFilesDir(null), arquivo)
                f.writeText(texto)
                f.path
            }
        }
        ok.onSuccess { Ui.aviso(this, "Salvo em $it") }
            .onFailure { Ui.aviso(this, "Não deu para salvar: ${it.message}") }
    }

    /** Se o app fechou sozinho da última vez, mostra o motivo para copiar e enviar. */
    private fun mostrarUltimoErro() {
        val f = java.io.File(filesDir, "ultimo_erro.txt")
        if (!f.exists()) return
        val txt = runCatching { f.readText() }.getOrDefault("")
        f.delete()
        if (txt.isBlank()) return
        Janela(this)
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
