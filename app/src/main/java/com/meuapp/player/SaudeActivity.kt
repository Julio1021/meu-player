package com.meuapp.player

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Outline
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.progressindicator.LinearProgressIndicator

/**
 * Saúde dos sites: um toque testa de verdade cada site, conta e o celular, e mostra em linguagem
 * simples o que está funcionando, o que precisa de atenção e o que fazer.
 */
class SaudeActivity : AppCompatActivity() {

    private lateinit var corpo: LinearLayout
    private lateinit var lista: LinearLayout
    private lateinit var resumoIcone: TextView
    private lateinit var resumoTitulo: TextView
    private lateinit var resumoSub: TextView
    private lateinit var botaoTestar: MaterialButton
    private lateinit var barra: LinearProgressIndicator

    private var alvos: List<Saude.Alvo> = emptyList()
    private val resultados = LinkedHashMap<String, Saude.Resultado>()
    private val testando = HashSet<String>()
    private val cartoes = HashMap<String, LinearLayout>()
    private var total = 0
    private var feitos = 0
    private val principal = Handler(Looper.getMainLooper())
    /** Teste começado nesta tela (até o fim do último resultado). */
    private var meuTeste = false

    private fun dp(v: Int) = Ui.dp(this, v.toFloat())
    private fun cor(id: Int) = Ui.cor(this, id)

    // cores fixas dos estados: as mesmas em todos os temas (verde, âmbar, vermelho)
    private fun corDe(e: Saude.Estado?) = when (e) {
        Saude.Estado.OK -> 0xFF2FA36B.toInt()
        Saude.Estado.AVISO -> 0xFFE09B12.toInt()
        Saude.Estado.FALHA -> 0xFFE0524F.toInt()
        else -> cor(R.color.mp_texto2)
    }
    private fun sinal(e: Saude.Estado?) = when (e) {
        Saude.Estado.OK -> "✓"; Saude.Estado.AVISO -> "!"; Saude.Estado.FALHA -> "✕"; Saude.Estado.PULADO -> "–"; else -> "?"
    }
    private fun nomeEstado(e: Saude.Estado?) = when (e) {
        Saude.Estado.OK -> "Funcionando"; Saude.Estado.AVISO -> "Atenção"; Saude.Estado.FALHA -> "Problema"
        Saude.Estado.PULADO -> "Não testado"; else -> "Não testado"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val raiz = FrameLayout(this).apply { setBackgroundColor(cor(R.color.mp_fundo)) }
        corpo = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(40))
        }
        val rolagem = RolagemVidro(this).apply { addView(corpo); isFillViewport = true }
        Ui.margensDoSistema(rolagem, topo = true, baixo = true)
        raiz.addView(rolagem, FrameLayout.LayoutParams(-1, -1))
        setContentView(raiz)
        montar()
    }

    override fun onResume() {
        super.onResume()
        alvos = runCatching { Saude.alvos(this) }.getOrDefault(emptyList())
        resultados.clear()
        resultados.putAll(Saude.ultimos(this, alvos))
        montarCartoes()
        atualizarResumo()
        // um teste começado antes (tela fechada no meio) continua: acompanha até terminar
        if (Saude.rodando && !meuTeste) acompanhar()
    }

    override fun onDestroy() {
        principal.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    // ------------------------------------------------------------ tela

    private fun montar() {
        // topo: voltar + título
        val topo = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        topo.addView(ImageButton(this).apply {
            setImageResource(R.drawable.ms_voltar)
            imageTintList = android.content.res.ColorStateList.valueOf(cor(R.color.mp_texto))
            background = if (VidroProfundo.ligado) VidroProfundo.botao(this@SaudeActivity, dp(21).toFloat())
            else android.util.TypedValue().let { tv ->
                theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true); getDrawable(tv.resourceId) }
            contentDescription = "Voltar"
            setOnClickListener { finish() }
            VidroProfundo.tocavel(this)
        }, if (VidroProfundo.ligado) LinearLayout.LayoutParams(dp(42), dp(42)).apply { rightMargin = dp(12) }
            else LinearLayout.LayoutParams(dp(44), dp(44)).apply { rightMargin = dp(4) })
        topo.addView(Ui.texto(this, "Saúde dos sites", 26f, R.color.mp_texto, true), LinearLayout.LayoutParams(0, -2, 1f))
        corpo.addView(topo)
        corpo.addView(Ui.texto(this, "Testa de verdade, com o seu login, cada site que você usa: a lista de aulas, os vídeos, " +
            "abrir o vídeo como o player abre e a qualidade máxima. Não muda nada nos seus cursos.", 13.5f, R.color.mp_texto2)
            .apply { setPadding(dp(6), dp(4), dp(6), dp(14)) })

        // resumo geral + botão
        val cartao = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.cartao(this@SaudeActivity, 22f)
            setPadding(dp(18), dp(18), dp(18), dp(16))
        }
        val linha = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        resumoIcone = TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = 26f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        linha.addView(resumoIcone, LinearLayout.LayoutParams(dp(56), dp(56)).apply { rightMargin = dp(14) })
        val textos = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        resumoTitulo = Ui.texto(this, "", 19f, R.color.mp_texto, true)
        resumoSub = Ui.texto(this, "", 13f, R.color.mp_texto2).apply { setPadding(0, dp(2), 0, 0) }
        textos.addView(resumoTitulo); textos.addView(resumoSub)
        linha.addView(textos, LinearLayout.LayoutParams(0, -2, 1f))
        cartao.addView(linha)
        barra = LinearProgressIndicator(this).apply { visibility = View.GONE; max = 100 }
        cartao.addView(barra, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
        botaoTestar = MaterialButton(this).apply {
            text = "Testar agora"
            textSize = 15f
            cornerRadius = dp(14)
            setOnClickListener { testar(alvos) }
        }
        cartao.addView(botaoTestar, LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(14) })
        corpo.addView(cartao)

        lista = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        corpo.addView(lista, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })

        corpo.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Copiar relatório"
            cornerRadius = dp(14)
            setOnClickListener { copiarRelatorio() }
        }, LinearLayout.LayoutParams(-1, dp(50)).apply { topMargin = dp(18) })
        corpo.addView(Ui.texto(this, "O relatório não leva senhas nem links do seu login.", 12f, R.color.mp_texto2)
            .apply { gravity = Gravity.CENTER; setPadding(0, dp(8), 0, 0) })
    }

    private fun montarCartoes() {
        lista.removeAllViews()
        cartoes.clear()
        alvos.forEach { a ->
            val c = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            cartoes[a.chave] = c
            lista.addView(c, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
            preencher(a)
        }
    }

    /** Monta (ou refaz) o cartão de um alvo com o estado atual. */
    private fun preencher(a: Saude.Alvo) {
        val c = cartoes[a.chave] ?: return
        c.removeAllViews()
        c.background = Ui.cartao(this, 20f)
        c.setPadding(dp(16), dp(14), dp(16), dp(10))
        val r = resultados[a.chave]
        val emTeste = a.chave in testando
        val estado = if (emTeste) null else r?.estado

        // cabeçalho: logotipo, nome, curso e o estado
        val cab = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        cab.addView(logo(a.logo), LinearLayout.LayoutParams(dp(40), dp(40)).apply { rightMargin = dp(12) })
        val t = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        t.addView(Ui.texto(this, a.titulo, 15.5f, R.color.mp_texto, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        t.addView(Ui.texto(this, a.sub, 12.5f, R.color.mp_texto2).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        cab.addView(t, LinearLayout.LayoutParams(0, -2, 1f))
        val chip = Ui.texto(this, if (emTeste) "Testando…" else if (r == null) "Não testado" else nomeEstado(estado), 12f, R.color.mp_texto, true).apply {
            val k = if (emTeste) cor(R.color.mp_destaque) else corDe(estado)
            setTextColor(k)
            background = Ui.fundo((k and 0x00FFFFFF) or 0x24000000, dp(10).toFloat())
            setPadding(dp(10), dp(5), dp(10), dp(5))
        }
        cab.addView(chip, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8) })
        c.addView(cab)
        c.contentDescription = "${a.titulo}: ${if (emTeste) "testando" else nomeEstado(estado)}"

        // etapas
        if (emTeste) {
            c.addView(Ui.texto(this, "Testando… pode levar até ${if (a.limiteSeg >= 60) "${a.limiteSeg / 60} min" else "${a.limiteSeg} s"}.", 13f, R.color.mp_texto2)
                .apply { setPadding(dp(52), dp(8), 0, dp(6)) })
        } else if (r == null) {
            c.addView(Ui.texto(this, "Toque em \"Testar agora\" para conferir.", 13f, R.color.mp_texto2).apply { setPadding(dp(52), dp(8), 0, dp(6)) })
        } else {
            r.etapas.forEach { e -> c.addView(etapa(e)) }
            c.addView(Ui.texto(this, "Testado ${Saude.quandoTexto(r.quando)}" + if (r.ms >= 1000) " · ${r.ms / 1000} s" else "", 11.5f, R.color.mp_texto2)
                .apply { setPadding(dp(52), dp(8), 0, 0) })
        }

        // ações
        val acoes = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END or Gravity.CENTER_VERTICAL }
        val loginVencido = r?.etapas?.any { it.estado == Saude.Estado.FALHA && (it.dica ?: "").contains("aba Site") } == true
        if (!emTeste && a.slug != null && loginVencido) acoes.addView(botaoTexto("Abrir o site") { abrirSite(a.slug) })
        if (!emTeste) acoes.addView(botaoTexto(if (r == null) "Testar" else "Testar de novo") { testar(listOfNotNull(alvos.firstOrNull { it.chave == "internet" }, a).distinct()) })
        c.addView(acoes, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
    }

    private fun etapa(e: Saude.Etapa): View {
        val l = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(10), 0, 0) }
        val k = corDe(e.estado)
        l.addView(TextView(this).apply {
            text = sinal(e.estado)
            gravity = Gravity.CENTER
            textSize = 11f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(k)
            background = Ui.fundo((k and 0x00FFFFFF) or 0x2A000000, dp(10).toFloat())
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(20), dp(20)).apply { leftMargin = dp(10); rightMargin = dp(22); topMargin = dp(1) })
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(Ui.texto(this, e.nome, 14f, R.color.mp_texto, true))
        col.addView(Ui.texto(this, e.detalhe, 13f, R.color.mp_texto2).apply { setPadding(0, dp(1), 0, 0) })
        e.dica?.let { d ->
            col.addView(Ui.texto(this, android.text.SpannableStringBuilder().apply {
                append("O que fazer: ", android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0)
                append(d)
            }, 13f, R.color.mp_texto).apply {
                background = Ui.fundo((k and 0x00FFFFFF) or 0x1C000000, dp(12).toFloat())
                setPadding(dp(12), dp(9), dp(12), dp(9))
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        }
        l.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
        l.contentDescription = "${e.nome}: ${nomeEstado(e.estado)}. ${e.detalhe}" + (e.dica?.let { ". O que fazer: $it" } ?: "")
        return l
    }

    private fun logo(id: Int): View = ImageView(this).apply {
        setImageResource(id)
        val vetor = resources.getResourceEntryName(id).startsWith("ms_")
        if (vetor) {
            imageTintList = android.content.res.ColorStateList.valueOf(cor(R.color.mp_icone))
            background = Ui.rebaixo(this@SaudeActivity, cor(R.color.mp_icone_fundo), dp(12).toFloat())
            setPadding(dp(9), dp(9), dp(9), dp(9))
        } else {
            scaleType = ImageView.ScaleType.CENTER_CROP
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, dp(11).toFloat()) }
            }
            clipToOutline = true
        }
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private fun botaoTexto(t: String, ao: () -> Unit) =
        MaterialButton(this, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
            text = t
            textSize = 13.5f
            minimumHeight = dp(44)
            setOnClickListener { ao() }
        }

    // ------------------------------------------------------------ resumo

    private fun atualizarResumo() {
        val rodando = Saude.rodando || meuTeste
        val rs = alvos.mapNotNull { resultados[it.chave] }
        val estado = when {
            rodando || rs.isEmpty() -> null
            else -> Saude.pior(rs.map { it.estado })
        }
        val prob = rs.count { it.estado == Saude.Estado.FALHA }
        val aten = rs.count { it.estado == Saude.Estado.AVISO }
        resumoTitulo.text = when {
            rodando -> "Testando…"
            rs.isEmpty() -> "Ainda não testado"
            prob > 0 -> if (prob == 1) "1 item com problema" else "$prob itens com problema"
            aten > 0 -> if (aten == 1) "1 item pedindo atenção" else "$aten itens pedindo atenção"
            else -> "Tudo funcionando"
        }
        resumoSub.text = when {
            rodando && total > 0 -> "$feitos de $total testados"
            rodando -> "Conferindo cada site com o seu login"
            rs.isEmpty() -> "Toque em \"Testar agora\": leva de 30 s a 2 min"
            else -> "Último teste ${Saude.quandoTexto(rs.maxOf { it.quando })}" +
                (if (rs.size < alvos.size) " · ${alvos.size - rs.size} ainda não testado${if (alvos.size - rs.size == 1) "" else "s"}" else "")
        }
        val k = if (rodando) cor(R.color.mp_destaque) else corDe(estado)
        resumoIcone.text = if (rodando) "…" else sinal(estado)
        resumoIcone.setTextColor(k)
        resumoIcone.background = Ui.rebaixo(this, (k and 0x00FFFFFF) or 0x26000000, dp(28).toFloat())
        botaoTestar.isEnabled = !rodando
        botaoTestar.text = if (rodando) "Testando…" else if (rs.isEmpty()) "Testar agora" else "Testar tudo de novo"
        barra.visibility = if (rodando) View.VISIBLE else View.GONE
        if (rodando) {
            if (total > 0) { barra.isIndeterminate = false; barra.setProgressCompat(feitos * 100 / total, true) }
            else barra.isIndeterminate = true
        }
    }

    // ------------------------------------------------------------ testar

    private fun testar(quais: List<Saude.Alvo>) {
        if (Saude.rodando || meuTeste || quais.isEmpty()) return
        meuTeste = true
        total = quais.size; feitos = 0
        testando.clear(); testando.addAll(quais.map { it.chave })
        quais.forEach { preencher(it) }
        Thread {
            val comecou = Saude.rodar(applicationContext, quais, aoComecar = { }, aoTerminar = { r ->
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    feitos++
                    testando.remove(r.chave)
                    resultados[r.chave] = r
                    alvos.firstOrNull { it.chave == r.chave }?.let { preencher(it) }
                    atualizarResumo()
                }
            })
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                meuTeste = false
                testando.clear()
                alvos.forEach { preencher(it) }
                atualizarResumo()
                if (comecou) anunciar()
                else { Ui.aviso(this, "Já tem um teste rodando: acompanhando"); acompanhar() }
            }
        }.start()
        atualizarResumo()
    }

    /** Teste começado antes de abrir a tela: relê os resultados guardados até terminar. */
    private fun acompanhar() {
        testando.clear()
        atualizarResumo()
        principal.postDelayed(object : Runnable {
            override fun run() {
                if (isDestroyed) return
                resultados.clear(); resultados.putAll(Saude.ultimos(this@SaudeActivity, alvos))
                alvos.forEach { preencher(it) }
                atualizarResumo()
                if (Saude.rodando) principal.postDelayed(this, 1500)
            }
        }, 1500)
    }

    /** Leitor de tela: diz o resultado geral ao terminar. */
    private fun anunciar() {
        resumoTitulo.announceForAccessibility("Teste concluído: ${resumoTitulo.text}")
    }

    private fun abrirSite(slug: String) {
        runCatching {
            startActivity(Intent(this, MainActivity::class.java).putExtra("acao", "abrir")
                .putExtra("url", CursoApi.urlDoCurso(slug)).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
        }
    }

    private fun copiarRelatorio() {
        val rs = alvos.mapNotNull { resultados[it.chave] }
        if (rs.isEmpty()) { Ui.aviso(this, "Teste primeiro: ainda não há resultado para copiar"); return }
        val txt = Saude.relatorio(this, rs)
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Saúde dos sites", txt))
        Ui.aviso(this, "Relatório copiado")
    }
}
