package com.meuapp.player

import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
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
    /** Seções abertas/fechadas pelo usuário (vale enquanto a tela estiver aberta). */
    private val abertas = HashMap<String, Boolean>()
    /** Seções longas em que o usuário pediu "mostrar todos". */
    private val mostrarTudo = HashSet<String>()
    private var rolouParaAtual = false
    /** Lista do VK numerada: mostra o número do nome ("003") em vez da posição. */
    private var numerada = false
    /** Vídeo → linha dele na tela (renomear troca só ela). */
    private val linhas = HashMap<String, View>()
    /** Renomeações e ordenações do VK que esta tela já mostra. */
    private var nomesVistos = Vk.renomeados.size
    private var ordemVista = Vk.ordenacoes
    /** Situação dos downloads dos vídeos (lida uma vez por montagem da tela). */
    private var dl: Map<String, BaixarCapitulo.Estado> = emptyMap()
    private val atualizador = Runnable { if (!isDestroyed && secoes != null) montar() }
    private lateinit var rolagem: ScrollView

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
        rolagem = RolagemVidro(this).apply { addView(corpo) }
        Ui.margensDoSistema(rolagem, topo = true, baixo = true)
        raiz.addView(rolagem, FrameLayout.LayoutParams(-1, -1))
        setContentView(raiz)
        // menu: só a alça (a seção atual, Playlists, leva de volta à lista de capítulos)
        barra = BarraNavegacao(this, raiz, R.id.nav_playlists, soAlca = true, principal = false)
        rolagem.setOnScrollChangeListener { _, _, y, _, oy -> barra.rolou(y - oy) }
        carregar(atualizar = false)
    }

    private lateinit var barra: BarraNavegacao
    /** A entrada em cascata e o anel enchendo acontecem uma vez por abertura da tela. */
    private var animouEntrada = false

    override fun onResume() {
        super.onResume()
        if (::barra.isInitialized) barra.aoVoltar()
        // VK: vídeo renomeado no player aparece com o nome novo (também na lista de títulos copiada)
        val nomes = Vk.renomeados.toList()
        if (nomes.size > nomesVistos) { secoes = secoes?.let { Vk.comNomesNovos(it, nomes.drop(nomesVistos)) }; nomesVistos = nomes.size }
        // lista do VK reordenada pelo app: relê a ordem nova
        if (secoes != null && ordemVista != Vk.ordenacoes && Vk.eh(slug)) { ordemVista = Vk.ordenacoes; carregar(atualizar = false) }
        else if (secoes != null) montar() // atualiza concluídas, posições e downloads
    }

    override fun onPause() {
        super.onPause()
        corpo.removeCallbacks(atualizador)
    }

    private fun carregar(atualizar: Boolean) {
        erro = null
        montar()
        Thread {
            try {
                val ind = CursoApi.indice(this, slug, atualizar = false)
                val c = ind.capitulos.firstOrNull { it.chapterId == capId } ?: throw IllegalStateException("Capítulo não encontrado.")
                runOnUiThread { if (!isDestroyed) { cap = c; montar() } }
                val s = CursoApi.secoes(this, slug, c, atualizar) { feitos, total ->
                    runOnUiThread {
                        progressoTxt?.text = "Carregando as seções… $feitos de $total"
                        progressoBarra?.apply { isIndeterminate = false; max = total; progress = feitos }
                    }
                }
                runOnUiThread { if (!isDestroyed) { secoes = s; montar() } }
                // TeraBox: já pede as próximas aulas, para estarem convertidas quando chegar a vez delas
                if (Terabox.eh(slug)) {
                    val vs = s.flatMap { it.videos }
                    val i = vs.indexOfFirst { it.id == proximo(vs) }.coerceAtLeast(0)
                    TeraPreparo.adiantar(this, vs.drop(i).filter { !Progresso.de(this, it.id).concluido })
                }
                // durações que faltam (Concursos): descobertas por trás, depois que a lista já apareceu
                CursoApi.completarDuracoesDoCapitulo(this, slug, s)?.let { novas ->
                    CursoApi.salvarResumo(this, slug, c.chapterId, novas)
                    runOnUiThread { if (!isDestroyed) { secoes = novas; montar() } }
                }
                CursoApi.comCurso(slug) { CursoApi.baixarLegendas(this, s.flatMap { it.videos }) }
            } catch (e: Exception) {
                if (e !is SemLogin) Registro.erro(applicationContext, "Capítulo", "não carregou o capítulo", e)
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    erro = if (e is SemLogin) "Entre no site para carregar os vídeos (abra a aba Site e espere carregar)."
                        else e.message ?: "Não consegui carregar o capítulo."
                    montar()
                }
            }
        }.start()
    }

    /** A lista do VK mudou de ordem por aqui: relê. */
    private fun relerOrdem() { if (!isDestroyed) { ordemVista = Vk.ordenacoes; carregar(atualizar = false) } }

    private fun montar() {
        corpo.removeCallbacks(atualizador)
        corpo.removeAllViews()
        linhas.clear()
        numerada = Vk.eh(slug) && NumeroVideo.numerada(secoes.orEmpty().flatMap { it.videos }.map { it.nome })
        progressoTxt = null; progressoBarra = null

        // barra de cima
        val profundo = VidroProfundo.ligado
        val topo = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        fun icone(id: Int, desc: String, acao: () -> Unit) = ImageButton(this).apply {
            setImageResource(id)
            imageTintList = ColorStateList.valueOf(cor(R.color.mp_texto))
            background = if (profundo) VidroProfundo.botao(this@CapituloActivity, dp(22).toFloat())
                else TypedValue().let { tv -> theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true); getDrawable(tv.resourceId) }
            contentDescription = desc
            setOnClickListener { acao() }
            VidroProfundo.tocavel(this)
        }
        // os botões de vidro têm corpo: ganham um respiro entre eles
        fun lugar(primeiro: Boolean = false) = if (profundo) LinearLayout.LayoutParams(dp(42), dp(42)).apply { if (!primeiro) leftMargin = dp(8) }
            else LinearLayout.LayoutParams(dp(44), dp(44))
        topo.addView(icone(R.drawable.ms_voltar, "Voltar") { finish() }, lugar(primeiro = true))
        // de qual curso/site é o capítulo: logotipo + nome do curso
        val nomeCursoTopo = CursoApi.cursos(this).firstOrNull { it.first == slug }?.second?.takeIf { it.isNotBlank() && it != slug && !it.startsWith("ec-") && !it.startsWith("qc-") && !it.startsWith("gr-") && !it.startsWith("pc-") }
        val origem = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(if (profundo) 12 else 2), 0, dp(8), 0) }
        origem.addView(Plataforma.selo(this, slug, 22), LinearLayout.LayoutParams(dp(22), dp(22)))
        origem.addView(Ui.texto(this, nomeCursoTopo ?: Plataforma.de(slug).nome, 13f, R.color.mp_texto2).apply {
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPadding(dp(8), 0, 0, 0)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        topo.addView(origem, LinearLayout.LayoutParams(0, -2, 1f))
        if (secoes != null) topo.addView(icone(R.drawable.ms_atualizar, "Atualizar") { carregar(atualizar = true) }, lugar())
        if (secoes?.any { it.videos.isNotEmpty() } == true) {
            lateinit var mais: ImageButton
            mais = icone(R.drawable.ms_mais_opcoes, "Mais opções") {
                android.widget.PopupMenu(this, mais).apply {
                    menu.add(0, 1, 0, "Copiar lista de títulos")
                    // lista da própria conta no VK: ordenar e recuperar daqui mesmo
                    val lista = Vk.listaPropria(this@CapituloActivity, slug, capId)
                    val nome = cap?.nome?.takeIf { it.isNotBlank() } ?: "esta lista"
                    if (lista != null) {
                        menu.add(0, 2, 1, "Ordenar lista pelo nome")
                        menu.add(0, 3, 2, "Recuperar vídeos que saíram da lista")
                    }
                    setOnMenuItemClickListener {
                        when (it.itemId) {
                            1 -> copiarTitulos()
                            2 -> PainelNuvem.confirmarOrdenacao(this@CapituloActivity, lista!!, nome, ::relerOrdem)
                            3 -> PainelNuvem.procurarQueFaltam(this@CapituloActivity, lista!!, nome, ::relerOrdem)
                        }
                        true
                    }
                }.show()
            }
            topo.addView(mais, lugar())
        }
        corpo.addView(topo, LinearLayout.LayoutParams(-1, -2).apply { if (profundo) bottomMargin = dp(8) else leftMargin = -dp(8) })

        val c = cap
        val s = secoes
        if (s.isNullOrEmpty() || s.all { it.videos.isEmpty() }) {
            corpo.addView(Ui.texto(this, c?.nome ?: "Capítulo", 22f, R.color.mp_texto, true).apply { setPadding(dp(2), dp(4), 0, dp(4)) })
            c?.descricao?.takeIf { it.isNotBlank() }?.let { d ->
                corpo.addView(Ui.texto(this, d, 15f, R.color.mp_texto2).apply { setPadding(dp(2), 0, 0, dp(8)) })
            }
        }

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
            // esqueleto no formato da tela, com a contagem das seções embaixo
            val numeros = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(8), 0, 0) }
            repeat(3) { i -> numeros.addView(Esqueleto.bloco(this, 58f, 14f), LinearLayout.LayoutParams(0, dp(58), 1f).apply { if (i > 0) leftMargin = dp(8) }) }
            corpo.addView(numeros)
            corpo.addView(Esqueleto.bloco(this, 58f, 26f).apply { (layoutParams as LinearLayout.LayoutParams).topMargin = dp(14) })
            progressoTxt = Ui.texto(this, "Carregando as seções…", 13f, R.color.mp_texto2).apply { setPadding(dp(2), dp(14), 0, dp(6)) }
            corpo.addView(progressoTxt)
            progressoBarra = LinearProgressIndicator(this).apply { isIndeterminate = true; trackCornerRadius = dp(4); trackThickness = dp(3) }
            corpo.addView(progressoBarra)
            corpo.addView(Esqueleto.bloco(this, 14f, 7f, 160f).apply { (layoutParams as LinearLayout.LayoutParams).topMargin = dp(18) })
            repeat(6) { corpo.addView(Esqueleto.linha(this)) }
            return
        }

        val videos = s.flatMap { it.videos }
        if (videos.isEmpty()) {
            val c2 = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = Ui.cartaoAviso(this@CapituloActivity, R.color.mp_alerta_suave, 18f)
                setPadding(dp(16), dp(14), dp(16), dp(14))
            }
            c2.addView(Ui.texto(this, if (c?.itensComVideo?.isEmpty() == true && !Terabox.eh(slug)) "Este capítulo não tem vídeos" else "Não encontrei os vídeos deste capítulo", 16f, R.color.mp_texto, true))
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
        montarLista(c, s, videos)
        if ((PcloudCurso.eh(slug) || Focus.eh(slug) || Direcao.eh(slug)) && c != null) montarMateriais(c)

        // conferência: vídeos achados x tempo informado pelo site
        corpo.addView(MaterialButton(this, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
            text = "Algo errado na lista? Copiar diagnóstico"; isAllCaps = false; textSize = 13f
            setOnClickListener {
                getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(
                    android.content.ClipData.newPlainText("Diagnóstico", "Meu Player ${versaoApp(context)}\n" + CursoApi.diagnostico))
                Ui.aviso(this@CapituloActivity, "Diagnóstico copiado")
            }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18) })
        if (!CursoApi.ehConcursos(slug) && !Qc.eh(slug) && !Vk.eh(slug) && !Ok.eh(slug) && !YtSite.eh(slug) && !Gran.eh(slug) && !Focus.eh(slug) && !Direcao.eh(slug) && !PcloudCurso.eh(slug) && !Terabox.eh(slug)) corpo.addView(MaterialButton(this, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
            text = "Investigar os nomes dos vídeos"; isAllCaps = false; textSize = 13f
            setOnClickListener { investigarNomes() }
        }, LinearLayout.LayoutParams(-1, -2))
    }

    /** PDFs do capítulo (pasta do pCloud ou anexos das aulas do Focus): abrem no leitor de PDF do celular. */
    private fun montarMateriais(c: CapituloCurso) {
        // (nome, tamanho, como pegar o link): pCloud pede o link na hora; Focus já tem o endereço
        val lista: List<Triple<String, Long, () -> String>> = if (Focus.eh(slug))
            Focus.materiais(this, slug, c).map { (aula, u) ->
                val arq = android.net.Uri.decode(u.substringBefore('?').substringAfterLast('/')).substringBeforeLast('.')
                Triple("$aula · $arq", 0L, { u })
            }
        else if (Direcao.eh(slug))
            Direcao.materiais(this, slug, c).map { (nome, u) -> Triple(nome, 0L, { Direcao.linkSlide(this, u) }) }
        else PcloudCurso.materiais(this, slug, c.chapterId).map { (nome, id, bytes) -> Triple(nome, bytes, { PcloudCurso.linkMaterial(this, id) }) }
        if (lista.isEmpty()) return
        corpo.addView(Ui.texto(this, "Materiais  ·  ${lista.size}", 16f, R.color.mp_texto, true).apply {
            setPadding(dp(2), dp(22), 0, dp(8))
        })
        val cartao = CaixaCartao(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.cartaoLista(this@CapituloActivity).apply { cornerRadius = dp(16).toFloat() }
            clipToOutline = !VidroProfundo.ligado
        }
        lista.forEachIndexed { i, (nome, bytes, link) ->
            if (i > 0) cartao.addView(Ui.divisorLista(this))
            val linha = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12)); isClickable = true
                background = TypedValue().let { tv -> theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true); getDrawable(tv.resourceId) }
                contentDescription = "Abrir $nome"
            }
            linha.addView(ImageView(this).apply {
                setImageResource(R.drawable.ms_documento); imageTintList = ColorStateList.valueOf(cor(R.color.mp_erro))
            }, LinearLayout.LayoutParams(dp(24), dp(24)))
            val tx = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, 0, 0) }
            tx.addView(Ui.texto(this, nome, 14.5f, R.color.mp_texto).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END })
            if (bytes > 0) tx.addView(Ui.texto(this, "PDF · " + if (bytes >= 1048576) "%.1f MB".format(bytes / 1048576.0) else "${(bytes / 1024).coerceAtLeast(1)} KB",
                12f, R.color.mp_texto2))
            linha.addView(tx, LinearLayout.LayoutParams(0, -2, 1f))
            linha.setOnClickListener {
                Ui.aviso(this, "Abrindo o PDF…")
                Thread {
                    val r = runCatching { link() }
                    runOnUiThread {
                        if (isDestroyed) return@runOnUiThread
                        r.onSuccess { u ->
                            val uri = android.net.Uri.parse(u)
                            runCatching { startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/pdf")) }
                                .recoverCatching { startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                                .onFailure { Ui.aviso(this, "Nenhum app para abrir PDF") }
                        }
                        r.onFailure { e -> Ui.aviso(this, e.message ?: "Não consegui abrir o PDF") }
                    }
                }.start()
            }
            cartao.addView(linha)
        }
        corpo.addView(cartao)
    }

    /** Cabeçalho (anel, números, Continuar) e as seções recolhíveis. */
    private fun montarLista(c: CapituloCurso?, s: List<Secao>, videos: List<VideoAula>) {
        val estado = videos.associate { it.id to Progresso.de(this, it.id) }
        val feitos = videos.count { estado[it.id]?.concluido == true }
        val total = videos.sumOf { it.duracao }
        val falta = videos.sumOf { v ->
            val e = estado[v.id]
            if (e?.concluido == true) 0 else (v.duracao - ((e?.posicao ?: 0) / 1000).toInt()).coerceAtLeast(0)
        }
        val terminou = feitos == videos.size
        val comecou = videos.any { estado[it.id]?.let { e -> e.concluido || e.posicao > 5000 } == true }
        val pct = if (videos.isEmpty()) 0 else feitos * 100 / videos.size
        val alvo = proximo(videos)
        val vAlvo = videos.firstOrNull { it.id == alvo }
        val secAlvo = s.firstOrNull { sec -> sec.videos.any { it.id == alvo } }
        val ultimo = Progresso.ultimo(this, slug)?.takeIf { it.first == capId }?.second
        dl = BaixarCapitulo.estados(this, videos)

        // anel de progresso + nome
        val heroi = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(4), 0, dp(14)) }
        val anel = FrameLayout(this)
        val animarAnel = !animouEntrada
        val alvoAnel = if (terminou) 100 else pct.coerceAtLeast(if (feitos > 0) 2 else 0)
        if (VidroProfundo.ligado) anel.addView(AnelVidro(this, 8f, 5.5f, cor(if (terminou) R.color.mp_ok else R.color.mp_destaque)).apply {
            definir(alvoAnel / 100f, animarAnel, 180)
        }, FrameLayout.LayoutParams(-1, -1))
        else anel.addView(com.google.android.material.progressindicator.CircularProgressIndicator(this).apply {
            isIndeterminate = false; max = 100
            // na primeira vez, o anel enche até o progresso
            if (animarAnel && alvoAnel > 0) { progress = 0; postDelayed({ setProgressCompat(alvoAnel, true) }, 180) } else progress = alvoAnel
            indicatorSize = dp(66); trackThickness = dp(6); trackCornerRadius = dp(3)
            setIndicatorColor(cor(if (terminou) R.color.mp_ok else R.color.mp_destaque))
            trackColor = cor(R.color.mp_superficie2)
        }, FrameLayout.LayoutParams(dp(66), dp(66), Gravity.CENTER))
        if (terminou) anel.addView(ImageView(this).apply {
            setImageResource(R.drawable.ms_check); imageTintList = ColorStateList.valueOf(cor(R.color.mp_ok))
        }, FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER))
        else anel.addView(Ui.texto(this, "$pct%", 15f, R.color.mp_texto, true).apply { gravity = Gravity.CENTER },
            FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        heroi.addView(anel, Ui.lugarAnel(this, 66f))
        val nomes = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, 0, 0) }
        nomes.addView(Ui.texto(this, c?.nome ?: "Capítulo", 22f, R.color.mp_texto, true).apply { maxLines = 3; ellipsize = TextUtils.TruncateAt.END })
        // descrição que é só "7 vídeos" repete o quadro de números: no lugar, quantos já foram vistos
        val soContagem = c?.descricao?.let { Regex("^\\s*\\d+\\s+v[ií]deos?\\s*$", RegexOption.IGNORE_CASE).matches(it) } == true
        val sub = c?.descricao?.takeIf { it.isNotBlank() && !soContagem }
            ?: listOfNotNull(
                if (s.size > 1) "${s.size} seções" else null,
                if (videos.isNotEmpty()) (if (terminou) "tudo visto" else "$feitos de ${videos.size} concluídos") else null
            ).joinToString("  ·  ").ifEmpty { null }
        sub?.let { nomes.addView(Ui.texto(this, it, 13.5f, R.color.mp_texto2).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END; setPadding(0, dp(2), 0, 0) }) }
        heroi.addView(nomes, LinearLayout.LayoutParams(0, -2, 1f))
        // segurar o nome da playlist: copiar a lista de títulos
        heroi.setOnLongClickListener { copiarTitulos(); true }
        corpo.addView(heroi)

        // números: vídeos, total e quanto falta
        val numeros = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun numero(valor: String, rotulo: String, destaque: Boolean = false) = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            // mesmo cartão das outras telas (no Constância, branco como os quadros da tela de Playlists)
            background = Ui.cartao(this@CapituloActivity, 16f)
            setPadding(dp(6), dp(12), dp(6), dp(12))
            addView(Ui.texto(this@CapituloActivity, valor, 17f, R.color.mp_destaque, true).apply { gravity = Gravity.CENTER })
            addView(Ui.texto(this@CapituloActivity, rotulo, 12f, R.color.mp_texto2).apply { gravity = Gravity.CENTER })
        }
        numeros.addView(numero("${videos.size}", if (videos.size == 1) "vídeo" else "vídeos"), LinearLayout.LayoutParams(0, -2, 1f))
        numeros.addView(numero(if (total > 0) Nomes.duracaoCurta(total) else "—", "no total"),
            LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(8) })
        numeros.addView(numero(if (terminou) "pronto" else if (total > 0) Nomes.duracaoCurta(falta) else "${videos.size - feitos}",
            if (terminou) "tudo visto" else if (total > 0) "faltam" else "faltam vídeos", destaque = !terminou),
            LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(8) })
        corpo.addView(numeros)

        // Continuar: um botão só, dizendo de onde retoma
        val botao = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = Ui.cheio(this@CapituloActivity, cor(R.color.mp_destaque), dp(26).toFloat())
            foreground = Ui.toqueSobre(cor(R.color.mp_destaque), dp(26).toFloat())
            setPadding(dp(18), dp(10), dp(18), dp(10))
            minimumHeight = dp(58)
            isClickable = true
            contentDescription = "Continuar"
            setOnClickListener { if (terminou) tocar(videos.firstOrNull()?.id, doZero = true) else tocar(alvo) }
        }
        Ui.afundar(botao)
        botao.addView(ImageView(this).apply {
            setImageResource(if (terminou) R.drawable.ms_atualizar else R.drawable.ms_play)
            imageTintList = ColorStateList.valueOf(cor(R.color.mp_sobre_destaque))
        }, LinearLayout.LayoutParams(dp(26), dp(26)))
        val bt = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, 0, 0) }
        val retomar = alvo?.let { estado[it] }?.let { !it.concluido && it.posicao > 5000 } == true
        bt.addView(Ui.texto(this, when { terminou -> "Rever do início"; !comecou -> "Começar"; else -> "Continuar" }, 16f, R.color.mp_sobre_destaque, true))
        if (!terminou && vAlvo != null && secAlvo != null) {
            val n = secAlvo.videos.indexOf(vAlvo) + 1
            val onde = (if (s.size > 1) secAlvo.titulo.trim() + "  ·  " else "") + (if (numerada) "${NumeroVideo.etiqueta(vAlvo.nome)}  ·  " else "$n. ") + Nomes.curto(vAlvo.nome, secAlvo.titulo) +
                (if (retomar) "  ·  de ${Nomes.tempo(((estado[alvo]?.posicao ?: 0) / 1000).toInt())}" else "")
            bt.addView(Ui.texto(this, onde, 13f, R.color.mp_sobre_destaque).apply { alpha = 0.85f; maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        }
        botao.addView(bt, LinearLayout.LayoutParams(0, -2, 1f))
        corpo.addView(botao, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
        if (comecou && !terminou) corpo.addView(MaterialButton(this, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
            text = "Começar do início"; isAllCaps = false; textSize = 13.5f
            setOnClickListener { tocar(videos.firstOrNull()?.id, doZero = true) }
        }, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL })
        else corpo.addView(View(this), LinearLayout.LayoutParams(1, dp(8)))

        // baixar o capítulo inteiro
        // TeraBox: por enquanto só assiste
        // YouTube não deixa baixar (o botão do player leva ao app do YouTube, que baixa com o Premium)
        if (c != null && !YtSite.eh(slug) && !Terabox.eh(slug)) montarBaixar(c, s, videos)

        // seções: recolhíveis, com contador; só a seção de onde você continua começa aberta
        var cabecalhoAlvo: View? = null
        val controles = ArrayList<Triple<String, View, ImageView>>()   // (seção, conteúdo, seta)
        val secaoInicial = if (comecou) secAlvo else s.firstOrNull()
        fun abertaPadrao(sec: Secao) = abertas[sec.itemId] ?: (s.size == 1 || sec === secaoInicial)
        if (s.size > 1) {
            val barra = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(4), dp(18), 0, dp(2))
            }
            barra.addView(Ui.texto(this, "Vídeos", 17f, R.color.mp_texto, true))
            barra.addView(Ui.texto(this, "  ·  ${s.size} seções", 13f, R.color.mp_texto2), LinearLayout.LayoutParams(0, -2, 1f))
            val todas = s.all { abertaPadrao(it) }
            barra.addView(TextView(this).apply {
                text = if (todas) "Recolher tudo" else "Expandir tudo"
                textSize = 13f; setTextColor(Ui.corLamina(this@CapituloActivity, R.color.mp_destaque)); setTypeface(typeface, android.graphics.Typeface.BOLD)
                background = Ui.lamina(this@CapituloActivity, cor(R.color.mp_destaque_suave), dp(14).toFloat())
                setPadding(dp(12), dp(6), dp(12), dp(6))
                contentDescription = text
                VidroProfundo.tocavel(this)
                setOnClickListener {
                    val abrir = text == "Expandir tudo"
                    controles.forEach { (id, conteudo, seta) ->
                        abertas[id] = abrir
                        conteudo.visibility = if (abrir) View.VISIBLE else View.GONE
                        seta.animate().rotation(if (abrir) 180f else 0f).setDuration(180).start()
                    }
                    text = if (abrir) "Recolher tudo" else "Expandir tudo"
                }
            })
            corpo.addView(barra)
        }
        s.forEach { sec ->
            val total2 = sec.videos.size
            val ok = sec.videos.count { estado[it.id]?.concluido == true }
            val completa = total2 > 0 && ok == total2
            val aberta = abertaPadrao(sec)
            val bloco = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutTransition = android.animation.LayoutTransition().apply { enableTransitionType(android.animation.LayoutTransition.CHANGING) }
            }
            val cab = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(4), dp(14), dp(2), dp(8))
            }
            if (completa) cab.addView(ImageView(this).apply {
                setImageResource(R.drawable.ms_check_circulo); imageTintList = ColorStateList.valueOf(cor(R.color.mp_ok))
            }, LinearLayout.LayoutParams(dp(18), dp(18)).apply { rightMargin = dp(8) })
            cab.addView(Ui.texto(this, sec.titulo.trim(), 15f, if (completa) R.color.mp_texto2 else R.color.mp_texto, true).apply {
                maxLines = 2; ellipsize = TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(0, -2, 1f))
            val dur = sec.videos.sumOf { it.duracao }
            cab.addView(Ui.texto(this, "$ok/$total2" + (if (dur > 0) "  ·  ${Nomes.duracaoCurta(dur)}" else ""), 12.5f,
                if (completa) R.color.mp_ok else R.color.mp_texto2).apply { setPadding(dp(8), 0, dp(2), 0) })
            val seta = ImageView(this).apply {
                setImageResource(R.drawable.ms_expandir)
                imageTintList = ColorStateList.valueOf(cor(R.color.mp_texto2))
                rotation = if (aberta) 180f else 0f
            }
            // mesmo visual da lista do player: contorno grosso, linhas inteiras e o último assistido em destaque
            val temUltimo = sec.videos.any { it.id == ultimo }
            val cartao = CaixaCartao(this).apply {
                orientation = LinearLayout.VERTICAL
                // no Vidro Profundo quem acende é a linha, não o cartão inteiro
                background = Ui.cartaoLista(this@CapituloActivity, temUltimo && !VidroProfundo.ligado)
                clipToOutline = !VidroProfundo.ligado
                visibility = if (aberta) View.VISIBLE else View.GONE
            }
            // seção muito longa: mostra o começo (e até o último assistido) e um "mostrar todos"
            val idxUlt = sec.videos.indexOfFirst { it.id == ultimo }
            val limite = if (sec.videos.size > 20 && !mostrarTudo.contains(sec.itemId)) maxOf(12, idxUlt + 4) else sec.videos.size
            sec.videos.forEachIndexed { i, v ->
                if (i >= limite) return@forEachIndexed
                if (i > 0) cartao.addView(Ui.divisorLista(this))
                cartao.addView(linhaVideo(sec, v, v.id == ultimo))
            }
            if (limite < sec.videos.size) {
                cartao.addView(Ui.divisorLista(this))
                cartao.addView(TextView(this).apply {
                    text = "Mostrar todos os ${sec.videos.size} vídeos  (+${sec.videos.size - limite})"
                    textSize = 14f; gravity = Gravity.CENTER
                    setTextColor(cor(R.color.mp_destaque)); setTypeface(typeface, android.graphics.Typeface.BOLD)
                    setPadding(dp(14), dp(14), dp(14), dp(14))
                    background = TypedValue().let { tv -> theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true); getDrawable(tv.resourceId) }
                    setOnClickListener { mostrarTudo += sec.itemId; montar() }
                })
            }
            if (s.size > 1) {
                cab.addView(seta, LinearLayout.LayoutParams(dp(22), dp(22)))
                cab.background = TypedValue().let { tv -> theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true); getDrawable(tv.resourceId) }
                cab.contentDescription = "${sec.titulo}: $ok de $total2 concluídos"
                controles += Triple(sec.itemId, cartao, seta)
                cab.setOnClickListener {
                    val abrir = cartao.visibility != View.VISIBLE
                    abertas[sec.itemId] = abrir
                    cartao.visibility = if (abrir) View.VISIBLE else View.GONE
                    seta.animate().rotation(if (abrir) 180f else 0f).setDuration(180).start()
                }
            }
            bloco.addView(cab)
            // VK: ensina o gesto até a pessoa usar uma vez
            if (s.size == 1 && Vk.eh(slug) && getSharedPreferences("ui", MODE_PRIVATE).getBoolean("dica_segurar_vk", true))
                bloco.addView(Ui.texto(this, "Segure o dedo num vídeo para renomear", 12.5f, R.color.mp_texto2).apply { setPadding(dp(4), 0, dp(4), dp(8)) })
            bloco.addView(cartao)
            corpo.addView(bloco)
            if (sec === secAlvo && comecou) cabecalhoAlvo = bloco
        }

        // primeira vez com a lista: os blocos entram em cascata (a barra de cima fica parada)
        if (!animouEntrada) { animouEntrada = true; Ui.entrada(corpo, desde = 1) }

        // primeira vez: rola até a seção atual, se ela estiver lá embaixo
        if (!rolouParaAtual) {
            rolouParaAtual = true
            cabecalhoAlvo?.let { v -> rolagem.post { if (v.top > rolagem.height * 0.6) rolagem.smoothScrollTo(0, (v.top - dp(12)).coerceAtLeast(0)) } }
        }
    }

    // ------------------------------------------------------------ baixar o capítulo

    private fun tamanhoTexto(b: Long): String = when {
        b >= 1_000_000_000L -> "%.1f GB".format(b / 1_000_000_000.0).replace('.', ',')
        b >= 1_000_000L -> "${b / 1_000_000} MB"
        else -> "${(b / 1000).coerceAtLeast(1)} KB"
    }

    private fun prefs() = getSharedPreferences("player", MODE_PRIVATE)

    private fun montarBaixar(c: CapituloCurso, s: List<Secao>, videos: List<VideoAula>) {
        val est = dl.values
        val baixados = est.count { it.situacao == BaixarCapitulo.Situacao.BAIXADO }
        val fila = est.count { it.situacao == BaixarCapitulo.Situacao.NA_FILA || it.situacao == BaixarCapitulo.Situacao.BAIXANDO }
        val falhas = est.count { it.situacao == BaixarCapitulo.Situacao.FALHOU }
        val total = videos.size
        val caixa = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.cartaoLista(this@CapituloActivity)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            isClickable = true
            foreground = TypedValue().let { tv -> theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true); getDrawable(tv.resourceId) }
        }
        val linha = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val tudo = baixados == total
        val ic = ImageView(this).apply {
            setImageResource(if (tudo) R.drawable.ms_check_circulo else R.drawable.ms_baixar)
            imageTintList = ColorStateList.valueOf(cor(if (tudo) R.color.mp_ok else if (falhas > 0 && fila == 0) R.color.mp_alerta else R.color.mp_destaque))
        }
        linha.addView(ic, Ui.casaIcone(linha, ic, LinearLayout.LayoutParams(dp(24), dp(24)), folga = false))
        val textos = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, 0, 0) }
        val esperandoWifi = est.count { it.item?.status == Downloads.AGUARDANDO_WIFI }
        val (titulo, detalhe) = when {
            fila > 0 && esperandoWifi == fila -> "Esperando o Wi-Fi" to "$baixados de $total no celular  ·  $fila baixam quando conectar no Wi-Fi"
            fila > 0 -> "Baixando o capítulo" to "$baixados de $total no celular  ·  $fila na fila" + (if (falhas > 0) "  ·  $falhas falharam" else "")
            tudo -> "Capítulo baixado" to "Os $total vídeos tocam do celular, sem internet"
            falhas > 0 -> "Baixar de novo $falhas que falharam" to "$baixados de $total já estão no celular"
            baixados > 0 -> "Baixar o restante do capítulo" to "$baixados de $total já estão no celular"
            else -> "Baixar o capítulo" to "$total vídeos, para assistir sem internet"
        }
        textos.addView(Ui.texto(this, titulo, 15f, R.color.mp_texto, true))
        textos.addView(Ui.texto(this, detalhe, 12.5f, R.color.mp_texto2).apply { setPadding(0, dp(2), 0, 0) })
        linha.addView(textos, LinearLayout.LayoutParams(0, -2, 1f))
        caixa.addView(linha)
        if (fila > 0 || (baixados in 1 until total)) {
            val atual = est.firstOrNull { it.situacao == BaixarCapitulo.Situacao.BAIXANDO }?.progresso ?: 0
            caixa.addView(LinearProgressIndicator(this).apply {
                max = total * 100; progress = baixados * 100 + atual
                trackThickness = dp(4); trackCornerRadius = dp(2)
                setIndicatorColor(cor(R.color.mp_destaque)); trackColor = Ui.trilho(this@CapituloActivity)
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        }
        Ui.afundar(caixa)
        caixa.setOnClickListener {
            when {
                fila > 0 -> opcoesFila(videos)
                tudo -> BarraNavegacao.ir(this, R.id.nav_downloads)
                falhas > 0 && baixados + falhas == total -> {
                    val n = BaixarCapitulo.enfileirar(this, slug, c, s, Qualidade.MAX)
                    Ui.aviso(this, "$n ${if (n == 1) "vídeo voltou" else "vídeos voltaram"} para a fila")
                    montar()
                }
                else -> confirmarBaixar(c, s, videos)
            }
        }
        corpo.addView(caixa, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4); bottomMargin = dp(4) })
        // enquanto baixa, a tela se atualiza sozinha
        if (fila > 0) corpo.postDelayed(atualizador, 2500)
    }

    private fun opcoesFila(videos: List<VideoAula>) {
        Janela(this)
            .setTitle("Baixando o capítulo")
            .setItems(arrayOf("Ver em Downloads", "Cancelar os que faltam")) { _, i ->
                if (i == 0) BarraNavegacao.ir(this, R.id.nav_downloads)
                else {
                    val n = BaixarCapitulo.cancelar(this, videos)
                    Ui.aviso(this, "$n ${if (n == 1) "download cancelado" else "downloads cancelados"}")
                    corpo.postDelayed({ if (!isDestroyed) montar() }, 600)
                }
            }
            .setNegativeButton("Fechar", null)
            .show()
    }

    /** Confirmação: todos os vídeos identificados, qualidade, tamanho e espaço livre. */
    private fun confirmarBaixar(c: CapituloCurso, s: List<Secao>, videos: List<VideoAula>) {
        val faltam = videos.filter { dl[it.id]?.situacao != BaixarCapitulo.Situacao.BAIXADO }
        val jaTem = videos.size - faltam.size
        val ecoPossivel = faltam.count { BaixarCapitulo.temMenor(it, Qualidade.ECO) }
        val minPossivel = faltam.count { BaixarCapitulo.temMenor(it, Qualidade.MIN) }
        val duracao = faltam.sumOf { it.duracao }
        val tamMax = faltam.sumOf { BaixarCapitulo.tamanho(it, Qualidade.MAX) }
        val tamEco = faltam.sumOf { BaixarCapitulo.tamanho(it, Qualidade.ECO) }
        val tamMin = faltam.sumOf { BaixarCapitulo.tamanho(it, Qualidade.MIN) }
        val livre = BaixarCapitulo.espacoLivre()

        val v = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(22), dp(6), dp(22), 0) }
        val secoesTxt = if (s.size > 1) " em ${s.size} seções" else ""
        v.addView(Ui.texto(this, "Todos os ${videos.size} vídeos do capítulo foram identificados$secoesTxt.", 14f, R.color.mp_texto))
        if (jaTem > 0) v.addView(Ui.texto(this, "$jaTem já ${if (jaTem == 1) "está" else "estão"} no celular e não ${if (jaTem == 1) "será baixado" else "serão baixados"} de novo.", 13.5f, R.color.mp_texto2).apply { setPadding(0, dp(6), 0, 0) })
        v.addView(Ui.texto(this, "Vão para a fila: ${faltam.size} ${if (faltam.size == 1) "vídeo" else "vídeos"}" +
            (if (duracao > 0) "  ·  ${Nomes.duracaoCurta(duracao)}" else ""), 14f, R.color.mp_texto, true).apply { setPadding(0, dp(10), 0, dp(6)) })

        val grupo = android.widget.RadioGroup(this)
        val rMax = com.google.android.material.radiobutton.MaterialRadioButton(this).apply {
            id = View.generateViewId(); text = "Melhor qualidade  ·  cerca de ${tamanhoTexto(tamMax)}"
        }
        val rEco = com.google.android.material.radiobutton.MaterialRadioButton(this).apply {
            id = View.generateViewId()
            text = "Econômica (até 480p)  ·  cerca de ${tamanhoTexto(tamEco)}"
            isEnabled = ecoPossivel > 0
        }
        val rMin = com.google.android.material.radiobutton.MaterialRadioButton(this).apply {
            id = View.generateViewId()
            text = "Economia máxima (144p)  ·  cerca de ${tamanhoTexto(tamMin)}"
            isEnabled = minPossivel > 0
        }
        grupo.addView(rMax); grupo.addView(rEco); grupo.addView(rMin)
        val vkExige = VkEnvio.exigeMelhor(this, slug) || OkEnvio.exigeMelhor(this, slug)
        if (vkExige) { rEco.isEnabled = false; rMin.isEnabled = false }
        // baixar o capítulo (a matéria) vem sempre marcado na melhor qualidade; dá para trocar aqui
        grupo.check(rMax.id)
        v.addView(grupo)
        if (vkExige) v.addView(Ui.texto(this, "Envio à nuvem de vídeo ligado (VK/OK.ru): baixa sempre na melhor qualidade, para a cópia lá não sair ruim.",
            12.5f, R.color.mp_destaque).apply { setPadding(0, dp(2), 0, dp(2)) })
        val nota = Ui.texto(this, "", 12.5f, R.color.mp_texto2).apply { setPadding(0, dp(2), 0, 0) }
        v.addView(nota)
        fun atualizarNota() {
            val (possiveis, nome) = when (grupo.checkedRadioButtonId) {
                rEco.id -> ecoPossivel to "econômica"
                rMin.id -> minPossivel to "economia máxima"
                else -> -1 to ""
            }
            nota.text = when {
                ecoPossivel == 0 && minPossivel == 0 -> "Este capítulo só tem a melhor qualidade para baixar."
                possiveis in 1 until faltam.size -> "Na $nome, ${faltam.size - possiveis} vídeo(s) só existem na melhor qualidade e virão assim."
                grupo.checkedRadioButtonId == rMin.id -> "Vem a menor qualidade que o site tiver (144p; se não houver, 240p ou 360p)."
                else -> ""
            }
            nota.visibility = if (nota.text.isEmpty()) View.GONE else View.VISIBLE
        }
        atualizarNota()

        val aviso = Ui.texto(this, "", 13f, R.color.mp_texto2).apply { setPadding(0, dp(10), 0, 0) }
        fun atualizarEspaco() {
            val precisa = when (grupo.checkedRadioButtonId) { rEco.id -> tamEco; rMin.id -> tamMin; else -> tamMax }
            aviso.text = if (livre < 0) "Os vídeos baixam um por vez, também com o app fechado."
            else if (precisa > livre) "Espaço livre: ${tamanhoTexto(livre)} — pode não caber tudo. Escolha uma qualidade menor ou libere espaço."
            else "Espaço livre: ${tamanhoTexto(livre)}. Os vídeos baixam um por vez, também com o app fechado."
            aviso.setTextColor(cor(if (livre in 0 until precisa) R.color.mp_erro else R.color.mp_texto2))
        }
        atualizarEspaco()
        grupo.setOnCheckedChangeListener { _, _ -> atualizarEspaco(); atualizarNota() }
        v.addView(aviso)
        if (Pcloud.conectado(this) && Pcloud.auto(this)) v.addView(Ui.texto(this,
            "Envio automático para o pCloud ligado: cada vídeo vai para a nuvem ao terminar.", 12.5f, R.color.mp_texto2).apply { setPadding(0, dp(6), 0, 0) })
        if (VkEnvio.auto(this) && VkEnvio.conectado(this) && !Vk.eh(slug)) v.addView(Ui.texto(this,
            "Envio ao VK ligado: cada vídeo vai, privado, para uma lista sua" + (if (VkEnvio.soWifi(this)) " (no Wi-Fi)." else "."),
            12.5f, R.color.mp_texto2).apply { setPadding(0, dp(6), 0, 0) })
        if (OkEnvio.auto(this) && OkEnvio.conectado(this) && !Ok.eh(slug)) v.addView(Ui.texto(this,
            "Envio ao OK.ru ligado: cada vídeo vai, sem publicar, para um álbum seu" + (if (OkEnvio.soWifi(this)) " (no Wi-Fi)." else "."),
            12.5f, R.color.mp_texto2).apply { setPadding(0, dp(6), 0, 0) })

        val dados = BaixarCapitulo.avisoDados(this)
        dados?.let { v.addView(Ui.texto(this, it, 12.5f, R.color.mp_alerta).apply { setPadding(0, dp(8), 0, 0) }) }
        fun baixar(pelosDados: Boolean) {
            val nivel = when (grupo.checkedRadioButtonId) { rEco.id -> Qualidade.ECO; rMin.id -> Qualidade.MIN; else -> Qualidade.MAX }
            // com o VK forçando a melhor, não troca a escolha salva de quem desligar o envio depois
            if (!vkExige) Qualidade.definirParaBaixar(this, nivel)
            val n = BaixarCapitulo.enfileirar(this, slug, c, s, nivel, pelosDados = pelosDados)
            Ui.aviso(this, "$n ${if (n == 1) "vídeo entrou" else "vídeos entraram"} na fila" +
                if (dados != null && !pelosDados) " — baixa no Wi-Fi" else " de downloads")
            montar()
        }
        Janela(this)
            .setTitle("Baixar o capítulo")
            .setView(v)
            .setPositiveButton(if (dados != null) "No Wi-Fi" else "Baixar ${faltam.size}") { _, _ -> baixar(false) }
            .apply { if (dados != null) setNeutralButton("Agora pelos dados") { _, _ -> baixar(true) } }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    /** Lê o conteúdo completo de algumas seções e monta o relatório dos nomes. */
    private fun investigarNomes() {
        val c = cap ?: return
        val janela = Janela(this)
            .setTitle("Investigando os nomes")
            .setMessage("Lendo o conteúdo das seções…")
            .setCancelable(false)
            .show()
        Thread {
            val rel = runCatching {
                CursoApi.comCurso(slug) { CursoApi.investigarNomes(this, c) { msg -> runOnUiThread { janela.setMessage(msg) } } }
            }.getOrElse { e -> "ERRO: ${e.javaClass.simpleName}: ${e.message}" }
            val texto = "Meu Player ${versaoApp(this)}\n$rel"
            runOnUiThread {
                janela.dismiss()
                if (isFinishing) return@runOnUiThread
                getSystemService(android.content.ClipboardManager::class.java)
                    .setPrimaryClip(android.content.ClipData.newPlainText("Investigação", texto))
                Janela(this)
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
        val pos = (sec.videos.indexOf(v) + 1).toString()  // posição na seção (o número do nome é o da aula do curso)
        val num = if (numerada) NumeroVideo.etiqueta(v.nome) else pos
        val l = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(9), dp(14), dp(9))
            isClickable = true
            val toque = TypedValue().let { tv -> theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true); getDrawable(tv.resourceId) }
            if (ultimo) { background = Ui.linhaAtual(this@CapituloActivity); foreground = toque } else background = toque
            setOnClickListener { tocar(v.id) }
            if (Vk.eh(slug)) setOnLongClickListener { menuVideo(sec, v); true }
        }
        linhas[v.id] = l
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
        // o número da posição, discreto; some quando o nome já começa com ele ("1 · Parte 01" vira "Parte 01")
        val repete = num.isNotEmpty() && Regex("^(parte|aula|v[ií]deo|bloco)?\\s*0*${num.toIntOrNull() ?: pos}\\b", RegexOption.IGNORE_CASE).containsMatchIn(curto)
        val rotuloVideo: CharSequence = if (num.isEmpty() || repete) curto else android.text.SpannableString("$num  ·  $curto").apply {
            if (!ultimo) setSpan(android.text.style.ForegroundColorSpan(cor(R.color.mp_texto2)), 0, num.length + 3, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        t.addView(Ui.texto(this, rotuloVideo, 15f,
            if (ultimo) R.color.mp_destaque else if (e.concluido) R.color.mp_texto2 else R.color.mp_texto, ultimo).apply {
            maxLines = 2; ellipsize = TextUtils.TruncateAt.END
        })
        val partes = mutableListOf<String>()
        if (ultimo) partes += "Último assistido"
        if (!e.concluido && e.posicao > 5000) partes += "parou em ${Nomes.tempo((e.posicao / 1000).toInt())}"
        val d = dl[v.id]
        when (d?.situacao) {
            BaixarCapitulo.Situacao.BAIXADO -> partes += "baixado"
            BaixarCapitulo.Situacao.BAIXANDO -> partes += "baixando ${d.progresso}%"
            BaixarCapitulo.Situacao.NA_FILA -> partes += if (d?.item?.status == Downloads.AGUARDANDO_WIFI) "aguardando Wi-Fi" else "na fila"
            BaixarCapitulo.Situacao.FALHOU -> partes += "download falhou"
            else -> {}
        }
        if (partes.isNotEmpty()) t.addView(Ui.texto(this, partes.joinToString("  ·  "), 12.5f,
            when {
                ultimo -> R.color.mp_destaque
                d?.situacao == BaixarCapitulo.Situacao.FALHOU -> R.color.mp_erro
                else -> R.color.mp_texto2
            }))
        if (!e.concluido && e.posicao > 5000 && v.duracao > 0) t.addView(LinearProgressIndicator(this).apply {
            max = v.duracao; progress = (e.posicao / 1000).toInt().coerceAtMost(v.duracao)
            trackThickness = dp(3); trackCornerRadius = dp(2)
            setIndicatorColor(cor(R.color.mp_destaque)); trackColor = Ui.trilho(this@CapituloActivity)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        l.addView(t, LinearLayout.LayoutParams(0, -2, 1f))
        // duração: sempre que conhecida (a do site, a descoberta ou a medida ao tocar)
        val dur = v.duracao.takeIf { it > 0 } ?: (e.duracao / 1000).toInt()
        l.addView(Ui.texto(this, if (dur > 0) Nomes.tempo(dur) else "", 13f, if (ultimo) R.color.mp_destaque else R.color.mp_texto2))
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

    // ---------------------------------------------------------------- VK: segurar um vídeo

    private fun menuVideo(sec: Secao, v: VideoAula) {
        // já descobriu o gesto: a dica some na próxima vez
        getSharedPreferences("ui", MODE_PRIVATE).edit().putBoolean("dica_segurar_vk", false).apply()
        MenuVideoVk.abrir(this, v.nome, listOfNotNull("${sec.videos.indexOf(v) + 1} de ${sec.videos.size}",
            if (v.duracao > 0) Nomes.tempo(v.duracao) else null).joinToString("  ·  "),
            renomear = { renomear(v.id) },
            consertar = { MenuVideoVk.consertar(this, v.id, v.nome, slug, capId, v.duracao) })
    }

    private fun renomear(id: String) {
        val videos = secoes.orEmpty().flatMap { it.videos }
        RenomearVk(this, slug, capId, cap?.nome.orEmpty(), videos.map { it.id }, videos.map { it.nome },
            aoRenomear = { qual, novo ->
                nomesVistos = Vk.renomeados.size
                secoes = secoes?.let { Vk.comNomesNovos(it, listOf(qual to novo)) }
                // a mesma playlist aberta no player (ou tocando em segundo plano) muda junto, sem parar
                if (qual in PlaylistAtual.itens) PlaylistAtual.trocarNome(qual, novo).let { PlaylistService.instancia?.trocarNome(qual, it) }
                trocarLinha(qual)
            },
            aoFechar = { n -> if (n > 0) montar() },   // "Continuar" pode mostrar o nome antigo
            aoOrdenar = ::relerOrdem).abrir(videos.indexOfFirst { it.id == id })
    }

    /** Refaz só a linha de um vídeo (a lista não sai do lugar). */
    private fun trocarLinha(id: String) {
        val velha = linhas[id] ?: return
        val pai = velha.parent as? LinearLayout ?: return
        val sec = secoes?.firstOrNull { s -> s.videos.any { it.id == id } } ?: return
        val ultimo = Progresso.ultimo(this, slug)?.takeIf { it.first == capId }?.second
        val onde = pai.indexOfChild(velha)
        pai.removeViewAt(onde)
        pai.addView(linhaVideo(sec, sec.videos.first { it.id == id }, id == ultimo), onde)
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

    /** Lista de títulos desta playlist (na ordem do app), para copiar ou salvar. */
    private fun copiarTitulos() {
        val s = secoes?.filter { it.videos.isNotEmpty() } ?: return
        val nome = cap?.nome?.takeIf { it.isNotBlank() } ?: "Playlist"
        val curso = CursoApi.cursos(this).firstOrNull { it.first == slug }?.second
            ?.takeIf { it.isNotBlank() && it != slug && !it.startsWith("ec-") && !it.startsWith("qc-") && !it.startsWith("gr-") && !it.startsWith("pc-") }
        val origem = Plataforma.de(slug).nome + (curso?.takeIf { it != nome }?.let { " · $it" } ?: "")
        val texto = ListaTitulos.texto(nome, origem, s.map { sec -> ListaTitulos.Parte(sec.titulo, sec.videos.map { it.nome to it.duracao }) })
        ListaTitulos.mostrar(this, nome, texto, s.sumOf { it.videos.size })
    }

}
