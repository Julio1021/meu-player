package com.meuapp.player

import android.content.ClipboardManager
import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.LinearProgressIndicator
import java.util.concurrent.Executors

/** Aba "YouTube": playlists adicionadas pelo link, na ordem que o usuário escolher. */
class YoutubeActivity : AppCompatActivity() {

    private lateinit var barra: BarraNavegacao
    private lateinit var lista: RecyclerView
    private lateinit var resumo: TextView
    private lateinit var dica: TextView
    private lateinit var vazio: View
    private lateinit var carregando: LinearProgressIndicator
    private val adaptador = Adaptador()
    private var itens = mutableListOf<YtPlaylist>()
    private val rede = Executors.newSingleThreadExecutor()
    private var buscando = 0

    private fun dp(v: Int) = Ui.dp(this, v.toFloat())
    private fun cor(id: Int) = Ui.cor(this, id)
    private fun toque(semBorda: Boolean = false) = TypedValue().let { tv ->
        theme.resolveAttribute(if (semBorda) android.R.attr.selectableItemBackgroundBorderless else android.R.attr.selectableItemBackground, tv, true)
        getDrawable(tv.resourceId)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val raiz = FrameLayout(this).apply { setBackgroundColor(cor(R.color.mp_fundo)) }
        val conteudo = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        Ui.margensDoSistema(conteudo, topo = true, baixo = false)

        // ---- cabeçalho
        val cab = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(18), dp(16), dp(4))
        }
        val titulos = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titulos.addView(Ui.texto(this, "YouTube", 28f, R.color.mp_texto, true))
        resumo = Ui.texto(this, "", 13.5f, R.color.mp_texto2)
        titulos.addView(resumo)
        cab.addView(titulos, LinearLayout.LayoutParams(0, -2, 1f))
        cab.addView(botaoAdicionar())
        conteudo.addView(cab)
        dica = Ui.texto(this, "Segure e arraste um cartão para mudar a ordem", 12.5f, R.color.mp_texto2).apply {
            setPadding(dp(20), 0, dp(20), dp(4))
        }
        conteudo.addView(dica)
        carregando = LinearProgressIndicator(this).apply {
            isIndeterminate = true; trackThickness = dp(3); trackCornerRadius = dp(2)
            setIndicatorColor(cor(R.color.mp_destaque)); trackColor = 0
            visibility = View.INVISIBLE
        }
        conteudo.addView(carregando, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(20), dp(4), dp(20), 0) })

        // ---- lista
        val area = FrameLayout(this)
        lista = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@YoutubeActivity)
            adapter = adaptador
            clipToPadding = false
            setPadding(0, dp(4), 0, dp(120))
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                    barra.rolou(dy)
                    if (!rv.canScrollVertically(1)) barra.mostrar()
                }
            })
        }
        area.addView(lista, FrameLayout.LayoutParams(-1, -1))
        vazio = montarVazio()
        area.addView(vazio, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
        conteudo.addView(area, LinearLayout.LayoutParams(-1, 0, 1f))
        raiz.addView(conteudo, FrameLayout.LayoutParams(-1, -1))

        // arrastar para reordenar
        ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0) {
            override fun onMove(rv: RecyclerView, de: RecyclerView.ViewHolder, para: RecyclerView.ViewHolder): Boolean {
                val a = de.bindingAdapterPosition; val b = para.bindingAdapterPosition
                if (a < 0 || b < 0) return false
                itens.add(b, itens.removeAt(a))
                adaptador.notifyItemMoved(a, b)
                return true
            }
            override fun onSwiped(vh: RecyclerView.ViewHolder, direcao: Int) {}
            override fun onSelectedChanged(vh: RecyclerView.ViewHolder?, estado: Int) {
                super.onSelectedChanged(vh, estado)
                if (estado == ItemTouchHelper.ACTION_STATE_DRAG) vh?.itemView?.animate()?.scaleX(1.03f)?.scaleY(1.03f)?.alpha(0.92f)?.setDuration(120)?.start()
            }
            override fun clearView(rv: RecyclerView, vh: RecyclerView.ViewHolder) {
                super.clearView(rv, vh)
                vh.itemView.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(120).start()
                guardarOrdem()
            }
        }).attachToRecyclerView(lista)

        setContentView(raiz)
        barra = BarraNavegacao(this, raiz, R.id.nav_youtube)
        recarregar()
        intent?.let { receberLink(it) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receberLink(intent)
    }

    override fun onResume() {
        super.onResume()
        barra.aoVoltar()
        recarregar()
        atualizarAntigas()
    }

    /** Link compartilhado do app do YouTube ("Compartilhar → Meu Player"). */
    private fun receberLink(i: Intent) {
        val t = i.getStringExtra(Intent.EXTRA_TEXT) ?: i.dataString ?: return
        i.removeExtra(Intent.EXTRA_TEXT); i.data = null
        YouTube.idDoLink(t)?.let { adicionar(it) }
    }

    private fun recarregar() {
        itens = YouTube.lista(this)
        adaptador.notifyDataSetChanged()
        val n = itens.size
        val videos = itens.sumOf { it.videos.size }
        val feitos = itens.sumOf { p -> p.videos.count { Progresso.de(this, YouTube.chave(it.id)).concluido } }
        resumo.text = if (n == 0) "Suas playlists do YouTube, pelo link"
            else "$n ${if (n == 1) "playlist" else "playlists"}  ·  $feitos de $videos vídeos concluídos"
        dica.visibility = if (n > 1) View.VISIBLE else View.GONE
        vazio.visibility = if (n == 0) View.VISIBLE else View.GONE
    }

    private fun guardarOrdem() {
        val atual = YouTube.lista(this).associateBy { it.id }
        YouTube.salvar(this, itens.mapNotNull { atual[it.id] ?: it })
    }

    // ---------- adicionar / atualizar

    private fun botaoAdicionar() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(12), dp(9), dp(16), dp(9))
        background = Ui.fundo(cor(R.color.mp_destaque), dp(22).toFloat())
        foreground = Ui.toqueSobre(cor(R.color.mp_destaque), dp(22).toFloat())
        isClickable = true
        contentDescription = "Adicionar playlist"
        addView(ImageView(this@YoutubeActivity).apply {
            setImageResource(R.drawable.ms_adicionar); imageTintList = ColorStateList.valueOf(cor(R.color.mp_sobre_destaque))
        }, LinearLayout.LayoutParams(dp(20), dp(20)))
        addView(Ui.texto(this@YoutubeActivity, "Adicionar", 14f, R.color.mp_sobre_destaque, true).apply { setPadding(dp(6), 0, 0, 0) })
        setOnClickListener { pedirLink() }
        Ui.afundar(this)
    }

    private fun montarVazio() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(dp(32), dp(56), dp(32), dp(24))
        addView(FrameLayout(this@YoutubeActivity).apply {
            background = Ui.fundo(cor(R.color.mp_icone_fundo), dp(40).toFloat())
            addView(ImageView(this@YoutubeActivity).apply {
                setImageResource(R.drawable.ms_youtube); imageTintList = ColorStateList.valueOf(cor(R.color.mp_icone))
            }, FrameLayout.LayoutParams(dp(38), dp(38), Gravity.CENTER))
        }, LinearLayout.LayoutParams(dp(80), dp(80)))
        addView(Ui.texto(this@YoutubeActivity, "Adicione sua primeira playlist", 18f, R.color.mp_texto, true).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(16), 0, dp(6))
        })
        addView(Ui.texto(this@YoutubeActivity,
            "Cole o link de uma playlist pública ou não listada. Você também pode compartilhar a playlist do app do YouTube direto para o Meu Player.",
            14f, R.color.mp_texto2).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.15f) })
        addView(botaoAdicionar(), LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(20) })
    }

    private fun pedirLink() {
        val campo = EditText(this).apply {
            hint = "https://www.youtube.com/playlist?list=…"
            inputType = InputType.TYPE_TEXT_VARIATION_URI
            isSingleLine = true
            // já traz o link copiado, se houver um de playlist
            runCatching {
                val cb = getSystemService(ClipboardManager::class.java)
                val t = cb.primaryClip?.getItemAt(0)?.coerceToText(this@YoutubeActivity)?.toString().orEmpty()
                if (YouTube.idDoLink(t) != null) { setText(t.trim()); selectAll() }
            }
        }
        val caixa = FrameLayout(this).apply { setPadding(dp(22), dp(8), dp(22), 0); addView(campo) }
        val d = MaterialAlertDialogBuilder(this)
            .setTitle("Adicionar playlist")
            .setMessage("Cole o link da playlist do YouTube (pública ou não listada).")
            .setView(caixa)
            .setPositiveButton("Adicionar", null)
            .setNegativeButton("Cancelar", null)
            .show()
        d.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val id = YouTube.idDoLink(campo.text.toString())
            if (id == null) { campo.error = "Esse link não é de uma playlist (precisa ter \"list=\")"; return@setOnClickListener }
            d.dismiss()
            adicionar(id)
        }
    }

    private fun adicionar(id: String) {
        val existente = itens.firstOrNull { it.id == id }
        if (existente != null) Ui.aviso(this, "Essa playlist já está aqui — atualizando os vídeos")
        else Ui.aviso(this, "Lendo a playlist…")
        buscar(id, silencioso = false)
    }

    private fun buscar(id: String, silencioso: Boolean) {
        buscando++; carregando.visibility = View.VISIBLE
        rede.execute {
            val r = runCatching { YouTube.buscar(id) }
            runOnUiThread {
                buscando--; if (buscando == 0) carregando.visibility = View.INVISIBLE
                if (isFinishing || isDestroyed) return@runOnUiThread
                r.onSuccess { nova ->
                    val antiga = YouTube.de(this, id)
                    if (antiga != null) nova.nome = antiga.nome   // mantém o nome que o usuário deu
                    YouTube.atualizar(this, nova)
                    recarregar()
                    if (!silencioso) {
                        val novos = nova.videos.size - (antiga?.videos?.size ?: 0)
                        Ui.aviso(this, when {
                            antiga == null -> "\"${nova.nome}\" adicionada  ·  ${nova.videos.size} vídeos"
                            novos > 0 -> "$novos ${if (novos == 1) "vídeo novo" else "vídeos novos"}"
                            else -> "Playlist em dia"
                        })
                        if (antiga == null) lista.post { lista.smoothScrollToPosition((itens.size - 1).coerceAtLeast(0)) }
                    }
                }.onFailure { e ->
                    if (!silencioso) MaterialAlertDialogBuilder(this)
                        .setTitle("Não consegui ler a playlist")
                        .setMessage((e as? YouTube.Falha)?.message ?: "Confira a internet e tente de novo.")
                        .setPositiveButton("Tentar de novo") { _, _ -> buscar(id, false) }
                        .setNegativeButton("Fechar", null)
                        .show()
                }
            }
        }
    }

    /** Ao abrir a aba: atualiza em silêncio as playlists lidas há mais de 6 horas (pega vídeos novos). */
    private fun atualizarAntigas() {
        val agora = System.currentTimeMillis()
        itens.filter { agora - it.atualizada > 6 * 3600_000L }.forEach { buscar(it.id, silencioso = true) }
    }

    // ---------- menu de cada playlist

    private fun opcoes(p: YtPlaylist, pos: Int) {
        val acoes = mutableListOf<Pair<String, () -> Unit>>()
        acoes += "Renomear" to { renomear(p) }
        acoes += "Atualizar vídeos" to { Ui.aviso(this, "Atualizando…"); buscar(p.id, false) }
        if (pos > 0) acoes += "Mover para cima" to { mover(pos, pos - 1) }
        if (pos < itens.size - 1) acoes += "Mover para baixo" to { mover(pos, pos + 1) }
        acoes += "Marcar todos como não assistidos" to {
            p.videos.forEach { Progresso.marcar(this, YouTube.chave(it.id), false); Progresso.posicao(this, YouTube.chave(it.id), 0, 0) }
            recarregar()
        }
        acoes += "Abrir no YouTube" to {
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/playlist?list=${p.id}"))) }
        }
        acoes += "Remover" to { remover(p) }
        MaterialAlertDialogBuilder(this)
            .setTitle(p.nome)
            .setItems(acoes.map { it.first }.toTypedArray()) { _, i -> acoes[i].second() }
            .show()
    }

    private fun mover(de: Int, para: Int) {
        if (de !in itens.indices || para !in itens.indices) return
        itens.add(para, itens.removeAt(de))
        adaptador.notifyItemMoved(de, para)
        guardarOrdem()
    }

    private fun renomear(p: YtPlaylist) {
        val campo = EditText(this).apply { setText(p.nome); setSelection(text.length); isSingleLine = true }
        MaterialAlertDialogBuilder(this)
            .setTitle("Renomear")
            .setView(FrameLayout(this).apply { setPadding(dp(22), dp(8), dp(22), 0); addView(campo) })
            .setPositiveButton("Salvar") { _, _ ->
                val nome = campo.text.toString().trim()
                if (nome.isNotEmpty()) { YouTube.de(this, p.id)?.let { it.nome = nome; YouTube.atualizar(this, it) }; recarregar() }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun remover(p: YtPlaylist) {
        MaterialAlertDialogBuilder(this)
            .setTitle("Remover \"${p.nome}\"?")
            .setMessage("A playlist sai do app. Os vídeos continuam no YouTube.")
            .setPositiveButton("Remover") { _, _ ->
                val l = YouTube.lista(this)
                val i = l.indexOfFirst { it.id == p.id }
                if (i < 0) return@setPositiveButton
                val removida = l.removeAt(i)
                YouTube.salvar(this, l)
                recarregar()
                Ui.aviso(this, "Playlist removida", "Desfazer") {
                    val l2 = YouTube.lista(this); l2.add(i.coerceAtMost(l2.size), removida); YouTube.salvar(this, l2); recarregar()
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    // ---------- cartões

    private inner class Vh(v: View) : RecyclerView.ViewHolder(v) {
        val mini: ImageView = v.findViewWithTag("mini")
        val qtd: TextView = v.findViewWithTag("qtd")
        val nome: TextView = v.findViewWithTag("nome")
        val info: TextView = v.findViewWithTag("info")
        val seguir: TextView = v.findViewWithTag("seguir")
        val prog: LinearProgressIndicator = v.findViewWithTag("prog")
        val mais: ImageButton = v.findViewWithTag("mais")
    }

    private inner class Adaptador : RecyclerView.Adapter<Vh>() {
        override fun getItemCount() = itens.size

        override fun onCreateViewHolder(parent: ViewGroup, tipo: Int): Vh {
            val ctx = this@YoutubeActivity
            val cartao = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = Ui.cartaoLista(ctx)
                foreground = toque()
                isClickable = true
                setPadding(dp(10), dp(10), dp(2), dp(10))
                layoutParams = RecyclerView.LayoutParams(-1, -2).apply { setMargins(dp(14), dp(6), dp(14), dp(6)) }
            }
            Ui.afundar(cartao)
            // miniatura 16:9 com o número de vídeos
            val quadro = FrameLayout(ctx).apply {
                background = Ui.fundo(cor(R.color.mp_miniatura), dp(10).toFloat())
                clipToOutline = true
            }
            quadro.addView(ImageView(ctx).apply { tag = "mini"; scaleType = ImageView.ScaleType.CENTER_CROP }, FrameLayout.LayoutParams(-1, -1))
            quadro.addView(TextView(ctx).apply {
                tag = "qtd"; textSize = 11f; setTextColor(0xFFFFFFFF.toInt()); setTypeface(typeface, android.graphics.Typeface.BOLD)
                background = Ui.fundo(0xCC000000.toInt(), dp(6).toFloat())
                setPadding(dp(6), dp(1), dp(6), dp(1))
            }, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, dp(5), dp(5)) })
            cartao.addView(quadro, LinearLayout.LayoutParams(dp(118), dp(66)))
            val textos = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, dp(4), 0) }
            textos.addView(Ui.texto(ctx, "", 15.5f, R.color.mp_texto, true).apply { tag = "nome"; maxLines = 2; ellipsize = TextUtils.TruncateAt.END })
            textos.addView(Ui.texto(ctx, "", 12.5f, R.color.mp_texto2).apply { tag = "info"; setPadding(0, dp(2), 0, 0) })
            textos.addView(Ui.texto(ctx, "", 12.5f, R.color.mp_destaque).apply { tag = "seguir"; maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
            textos.addView(LinearProgressIndicator(ctx).apply {
                tag = "prog"; max = 1000; trackThickness = dp(4); trackCornerRadius = dp(2)
                setIndicatorColor(cor(R.color.mp_destaque)); trackColor = cor(R.color.mp_superficie2)
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(7) })
            cartao.addView(textos, LinearLayout.LayoutParams(0, -2, 1f))
            cartao.addView(ImageButton(ctx).apply {
                tag = "mais"; setImageResource(R.drawable.ms_mais_opcoes)
                imageTintList = ColorStateList.valueOf(cor(R.color.mp_texto2))
                background = toque(true); contentDescription = "Opções"
            }, LinearLayout.LayoutParams(dp(40), dp(48)))
            return Vh(cartao)
        }

        override fun onBindViewHolder(h: Vh, pos: Int) {
            val p = itens[pos]
            val ctx = this@YoutubeActivity
            val estados = p.videos.map { Progresso.de(ctx, YouTube.chave(it.id)) }
            val feitos = estados.count { it.concluido }
            val total = p.duracaoTotal
            val visto = p.videos.indices.sumOf { i ->
                val e = estados[i]; val d = p.videos[i].duracao
                if (e.concluido) d else (e.posicao / 1000).toInt().coerceAtMost(d)
            }
            h.nome.text = p.nome
            h.qtd.text = "${p.videos.size} vídeos"
            h.info.text = listOfNotNull("$feitos de ${p.videos.size} concluídos", if (total > 0) Nomes.duracaoCurta(total) else null).joinToString("  ·  ")
            h.prog.progress = if (total > 0) visto * 1000 / total else if (p.videos.isNotEmpty()) feitos * 1000 / p.videos.size else 0
            val proximo = YtPlayerActivity.inicio(ctx, p)
            val ultimo = YouTube.ultimoVideo(ctx, p.id)
            h.seguir.text = when {
                p.videos.isNotEmpty() && feitos == p.videos.size -> "Concluída  ·  toque para rever"
                ultimo != null && proximo != null -> "Continuar: ${proximo.titulo}"
                else -> "Começar: ${p.videos.firstOrNull()?.titulo.orEmpty()}"
            }
            h.seguir.setTextColor(cor(if (p.videos.isNotEmpty() && feitos == p.videos.size) R.color.mp_ok else R.color.mp_destaque))
            (proximo ?: p.videos.firstOrNull())?.let { YouTube.miniatura(h.mini, it.id) }
            h.itemView.setOnClickListener { YtPlayerActivity.abrir(ctx, p.id) }
            h.mais.setOnClickListener { val i = h.bindingAdapterPosition; if (i >= 0) opcoes(itens[i], i) }
        }
    }
}
