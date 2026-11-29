package com.meuapp.player

import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import org.json.JSONArray
import org.json.JSONObject
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Resultado da investigação de uma página (guardado em memória para a tela de relatório). */
object Investigacao {
    var relatorio: String = ""
    var encontrados: List<HlsCliente.Teste> = emptyList()
    var mp4s: List<HlsCliente.Mp4Testado> = emptyList()
    var pedido: JSONObject? = null

    private val VIDEO = Regex("\\.(mp4|m4v|mov|webm|mkv)(\\?|$)", RegexOption.IGNORE_CASE)
    private val HLS = Regex("\\.m3u8(\\?|$)", RegexOption.IGNORE_CASE)
    private val SEG = Regex("\\.(ts|m4s|aac)(\\?|$)", RegexOption.IGNORE_CASE)
    private val DASH = Regex("\\.mpd(\\?|$)", RegexOption.IGNORE_CASE)

    private fun semQuery(u: String) = u.substringBefore('?').substringBefore('#')
    private fun curto(u: String, n: Int = 160) = if (u.length > n) u.take(n) + "…" else u

    /**
     * Monta o relatório. Rodar fora da thread principal (faz testes na rede).
     * [requisicoes]: endereços acessados pela página; [js]: JSON com "achados" (respostas do site) e "dom".
     */
    fun executar(pedido: JSONObject, pagina: String, requisicoes: List<String>, js: String?): String {
        this.pedido = pedido
        val sb = StringBuilder()
        fun l(s: String = "") { sb.append(s).append('\n') }

        val log = StringBuilder()
        val h = HlsCliente(pedido) { log.append(it).append('\n') }
        l("INVESTIGAÇÃO DE VÍDEO — Meu Player")
        l(SimpleDateFormat("dd/MM/yyyy HH:mm", Locale("pt", "BR")).format(Date()))
        l("Página: ${curto(pagina, 200)}")
        l("Requisições registradas: ${requisicoes.size}")
        l()

        // 1. Qualidades (HLS) e teste de arquivos completos
        val variantes = runCatching { h.analisar() }.getOrElse { e ->
            l("Não consegui ler a lista do vídeo: ${e.message}"); emptyList()
        }
        val textos = runCatching {
            val a = JSONObject(js ?: "{}").optJSONArray("textos") ?: JSONArray()
            (0 until a.length()).map { a.getString(it) }
        }.getOrElse { emptyList() }
        log.setLength(0)
        mp4s = runCatching { h.mp4sAcessiveis(textos, variantes) }.getOrElse { emptyList() }
        val logMp4 = log.toString()
        val todosMp4 = runCatching { h.testarTodosMp4(textos, variantes) }.getOrElse { emptyList() }
        val testes = if (variantes.isNotEmpty() && mp4s.isEmpty()) h.procurarInteiros(variantes) else emptyList()
        encontrados = (mp4s.map { it.teste } + testes.filter { it.encontrado }).distinctBy { it.url }
            .sortedByDescending { it.tamanho }

        l("═══ CONCLUSÃO ═══")
        if (encontrados.isNotEmpty()) {
            l("✅ ARQUIVO COMPLETO ENCONTRADO (${encontrados.size}):")
            encontrados.forEach { l("  • ${if (it.altura > 0) "${it.altura}p" else "?"} · ${HlsCliente.tamanhoTexto(it.tamanho)} · ${curto(it.url)}") }
            l("  → Aparecerá como opção \"MP4 completo\" ao baixar.")
        }

        // 2. Rede
        val vistosVideo = requisicoes.filter { VIDEO.containsMatchIn(semQuery(it) + "?") }.map(::semQuery).distinct()
        // 3. Respostas do site / página
        val achados = mutableListOf<Pair<String, String>>()
        val dom = mutableListOf<Pair<String, String>>()
        runCatching {
            val o = JSONObject(js ?: "{}")
            val a = o.optJSONArray("achados") ?: JSONArray()
            for (i in 0 until a.length()) a.getJSONObject(i).let { achados += it.optString("fonte") to it.optString("url") }
            val d = o.optJSONArray("dom") ?: JSONArray()
            for (i in 0 until d.length()) d.getJSONObject(i).let { dom += it.optString("fonte") to it.optString("url") }
        }
        val achadosVideo = achados.filter { VIDEO.containsMatchIn(semQuery(it.second) + "?") }.distinctBy { semQuery(it.second) }
        val achadosDownload = achados.filter { it.second.contains("download", true) }.distinctBy { semQuery(it.second) }

        if (encontrados.isEmpty()) {
            val pistas = vistosVideo.size + achadosVideo.size + dom.count { VIDEO.containsMatchIn(it.second) }
            if (pistas == 0) {
                l("❌ Nenhum arquivo completo. O site só entrega a aula em pedaços (HLS),")
                l("   e nenhuma resposta do site cita um .mp4. O app já junta os pedaços")
                l("   num arquivo único — esse é o caminho possível.")
            } else {
                l("⚠️ Nenhum dos nomes testados existe, mas há PISTAS abaixo (.mp4 citados).")
            }
        }
        l()

        l("═══ 0. MP4 CITADO NOS DADOS DA AULA ═══")
        l("Respostas guardadas com .mp4: ${textos.size}")
        if (logMp4.isBlank()) l("(nada)") else logMp4.lines().filter { it.isNotBlank() }.forEach { l(it) }
        if (mp4s.isNotEmpty()) l(if (mp4s.first().doVideoTocando) "→ Identificado como o vídeo que está tocando." else "→ Não deu para confirmar qual é o vídeo tocando; confira pelo tamanho.")
        l()
        l("═══ 0b. TODOS OS MP4 CITADOS (qualidade real) ═══")
        if (todosMp4.isEmpty()) l("(nenhum)")
        todosMp4.forEach { m ->
            val q = if (m.altura > 0) "${m.largura}×${m.altura}" else "?"
            l("${if (m.teste.encontrado) "✅" else "✗"} ${if (m.doVideoTocando) "[TOCANDO] " else ""}$q · " +
                "${HlsCliente.tamanhoTexto(m.teste.tamanho)} · ${m.duracao.toInt()} s · ${m.taxa() / 1000} kbps · HTTP ${m.teste.codigo}")
            l("   ${m.mp4.url}")
        }
        l("Comparação — em pedaços: " + variantes.joinToString { v ->
            "${v.rotulo()} ${HlsCliente.tamanhoTexto(v.tamanhoEstimado())} ${v.taxa() / 1000} kbps"
        })
        l()
        l("═══ 0c. TRECHO DOS DADOS DA AULA (vídeo tocando) ═══")
        val trecho = h.trechoJson
        if (trecho == null) l("(não identificado)") else l(if (trecho.length > 8000) trecho.take(8000) + "\n…(cortado)" else trecho)
        l()

        l("═══ 1. TESTE DIRETO NA PASTA DA AULA (${testes.size} endereços) ═══")
        if (variantes.isNotEmpty()) l("Qualidades em pedaços: " + variantes.joinToString { it.rotulo() })
        testes.sortedWith(compareByDescending<HlsCliente.Teste> { it.encontrado }.thenBy { it.codigo })
            .forEach { t ->
                val st = if (t.codigo < 0) t.tipo else "HTTP ${t.codigo}"
                l("${if (t.encontrado) "✅" else "✗"} $st ${if (t.tamanho > 0) HlsCliente.tamanhoTexto(t.tamanho) else ""} · ${curto(t.url)}")
            }
        l()

        l("═══ 2. ARQUIVOS DE VÍDEO ACESSADOS PELA PÁGINA ═══")
        if (vistosVideo.isEmpty()) l("(nenhum .mp4/.webm/.mov)") else vistosVideo.forEach { l("• ${curto(it)}") }
        val hls = requisicoes.filter { HLS.containsMatchIn(it) }.map(::semQuery).distinct()
        val segs = requisicoes.filter { SEG.containsMatchIn(semQuery(it) + "?") }
        val dash = requisicoes.filter { DASH.containsMatchIn(it) }.map(::semQuery).distinct()
        l("Listas HLS (.m3u8): ${hls.size}")
        hls.take(15).forEach { l("  • ${curto(it)}") }
        l("Pedaços (.ts/.m4s/.aac): ${segs.size}" + (segs.firstOrNull()?.let { " · ex.: ${curto(semQuery(it))}" } ?: ""))
        if (dash.isNotEmpty()) { l("DASH (.mpd): ${dash.size}"); dash.take(5).forEach { l("  • ${curto(it)}") } }
        l()

        l("═══ 3. LINKS CITADOS NAS RESPOSTAS DO SITE ═══")
        l("Respostas analisadas trouxeram ${achados.size} links de interesse.")
        if (achadosVideo.isNotEmpty()) {
            l("Arquivos de vídeo citados:")
            achadosVideo.take(30).forEach { l("  • ${curto(it.second)}  ← ${curto(semQuery(it.first), 90)}") }
        } else l("Nenhum .mp4 citado.")
        if (achadosDownload.isNotEmpty()) {
            l("Links com \"download\":")
            achadosDownload.take(20).forEach { l("  • ${curto(it.second)}  ← ${curto(semQuery(it.first), 90)}") }
        }
        l()

        l("═══ 4. LINKS NA PÁGINA (HTML) ═══")
        if (dom.isEmpty()) l("(nenhum link de vídeo/download no HTML)")
        dom.distinctBy { it.second }.take(30).forEach { l("• ${it.first}: ${curto(it.second)}") }
        l()

        l("═══ 5. CHAMADAS À API DO SITE ═══")
        val api = requisicoes.filter { u ->
            runCatching { URL(u).host }.getOrNull()?.let { it.startsWith("api.") || it.contains("api") } == true &&
                !HLS.containsMatchIn(u) && !SEG.containsMatchIn(semQuery(u) + "?")
        }.map { semQuery(it) }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }
        if (api.isEmpty()) l("(nenhuma)")
        api.take(60).forEach { l("${it.value}× ${curto(it.key)}") }

        relatorio = sb.toString()
        return relatorio
    }
}

/** Tela com o relatório da investigação. */
class InvestigacaoActivity : AppCompatActivity() {

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val raiz = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.cor(this@InvestigacaoActivity, R.color.mp_fundo))
        }
        ViewCompat.setOnApplyWindowInsetsListener(raiz) { v, ins ->
            val b = ins.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            ins
        }
        val topo = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Ui.cor(this@InvestigacaoActivity, R.color.mp_superficie))
            setPadding(dp(4), dp(4), dp(12), dp(4))
        }
        topo.addView(ImageButton(this).apply {
            setImageResource(R.drawable.ic_voltar)
            imageTintList = android.content.res.ColorStateList.valueOf(Ui.cor(this@InvestigacaoActivity, R.color.mp_texto))
            setBackgroundColor(Color.TRANSPARENT)
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        topo.addView(TextView(this).apply {
            text = "Investigação do vídeo"
            setTextColor(Ui.cor(this@InvestigacaoActivity, R.color.mp_texto))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            typeface = Typeface.DEFAULT_BOLD
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        topo.addView(Button(this).apply {
            text = "Copiar"
            setOnClickListener {
                getSystemService(ClipboardManager::class.java)
                    .setPrimaryClip(ClipData.newPlainText("Investigação", Investigacao.relatorio))
                Toast.makeText(this@InvestigacaoActivity, "Relatório copiado", Toast.LENGTH_SHORT).show()
            }
        })
        raiz.addView(topo, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        val corpo = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(24))
        }
        Investigacao.encontrados.forEach { t ->
            corpo.addView(Button(this).apply {
                text = "Baixar MP4 completo · ${if (t.altura > 0) "${t.altura}p · " else ""}${HlsCliente.tamanhoTexto(t.tamanho)}"
                isAllCaps = false
                setTextColor(Color.WHITE)
                background = GradientDrawable().apply { cornerRadius = dp(22).toFloat(); setColor(Ui.cor(this@InvestigacaoActivity, R.color.mp_destaque)) }
                setOnClickListener {
                    val p = Investigacao.pedido ?: return@setOnClickListener
                    val ped = JSONObject(p.toString()).put("src", t.url).put("qualidade", "${t.altura}p MP4")
                    ped.remove("variante")
                    BaixarService.iniciar(this@InvestigacaoActivity, ped)
                    Toast.makeText(this@InvestigacaoActivity, "Download iniciado — veja em Meus downloads", Toast.LENGTH_LONG).show()
                }
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(10) })
        }
        corpo.addView(TextView(this).apply {
            text = Investigacao.relatorio
            setTextColor(Ui.cor(this@InvestigacaoActivity, R.color.mp_texto))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
            setLineSpacing(0f, 1.15f)
        })
        raiz.addView(ScrollView(this).apply { addView(corpo) }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        setContentView(raiz)
    }
}
