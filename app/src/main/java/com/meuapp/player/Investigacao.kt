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
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.button.MaterialButton
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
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

    private val UUID_RX = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")

    /** Esboço curto de uma resposta (sem e-mail nem documento da conta). */
    fun resumoJson(txt: String): String {
        val raiz = runCatching { JSONTokener(txt).nextValue() }.getOrNull()?.takeIf { it is JSONObject || it is JSONArray } ?: return "(não é JSON)"
        val sb = StringBuilder()
        esboco(if (raiz is JSONArray) JSONObject().put("lista", raiz) else raiz, sb, "      ", 0, intArrayOf(70))
        return "estrutura:\n" + sb.toString().trimEnd().replace(Regex("[\\w.+-]+@[\\w.-]+"), "•••").replace(Regex("\\b\\d{3}\\.?\\d{3}\\.?\\d{3}-?\\d{2}\\b"), "•••")
    }

    /** Esboço da estrutura de um JSON: chaves, tipos, tamanhos e exemplos (sem despejar tudo). */
    private fun esboco(no: Any?, sb: StringBuilder, recuo: String, prof: Int, limite: IntArray) {
        if (limite[0] <= 0) return
        fun l(t: String) { if (limite[0]-- > 0) sb.append(recuo).append(t).append('\n') }
        when (no) {
            is JSONObject -> {
                if (prof > 9) { l("{…}"); return }
                no.keys().forEach { k ->
                    when (val v = no.opt(k)) {
                        is JSONObject -> { l("$k: {${v.length()} chaves}"); esboco(v, sb, "$recuo  ", prof + 1, limite) }
                        is JSONArray -> {
                            l("$k: [${v.length()} itens]")
                            if (v.length() > 0) {
                                val p = v.opt(0)
                                if (p is JSONObject || p is JSONArray) {
                                    sb.append(recuo).append("  [0]:\n")
                                    esboco(p, sb, "$recuo    ", prof + 1, limite)
                                    if (v.length() > 1 && p is JSONObject && v.opt(1) is JSONObject) {
                                        val k1 = p.keys().asSequence().toSet()
                                        val k2 = (v.opt(1) as JSONObject).keys().asSequence().toSet()
                                        if (k1 != k2) l("  (o item [1] tem outras chaves: ${(k2 - k1).joinToString()})")
                                    }
                                } else l("  ex.: ${curto(p.toString(), 70)}")
                            }
                        }
                        is String -> l("$k = \"${curto(v, 70)}\"")
                        null, JSONObject.NULL -> l("$k = null")
                        else -> l("$k = $v")
                    }
                }
            }
            is JSONArray -> { l("[${no.length()} itens]"); if (no.length() > 0) esboco(no.opt(0), sb, "$recuo  ", prof + 1, limite) }
            else -> l(curto(no.toString(), 70))
        }
    }

    /** Caminhos (ex.: data.chapters[2].items[5].id) onde um valor aparece. */
    private fun caminhosDe(no: Any?, alvo: String, cam: String, r: MutableList<String>) {
        if (r.size >= 6) return
        when (no) {
            is JSONObject -> no.keys().forEach { k ->
                val v = no.opt(k)
                if (v is String && v == alvo) r += "$cam.$k" else caminhosDe(v, alvo, "$cam.$k", r)
            }
            is JSONArray -> for (i in 0 until no.length()) {
                val v = no.opt(i)
                if (v is String && v == alvo) r += "$cam[$i]" else caminhosDe(v, alvo, "$cam[$i]", r)
            }
        }
    }

    /** Objetos com título e id (prováveis capítulos/seções), com o caminho de cada um. */
    private fun titulados(no: Any?, cam: String, r: MutableList<String>) {
        if (r.size >= 120) return
        when (no) {
            is JSONObject -> {
                val t = listOf("title", "name", "titulo", "nome", "label").firstNotNullOfOrNull { k -> no.optString(k).takeIf { it.isNotBlank() && it.length < 160 } }
                val id = listOf("id", "uuid", "slug").firstNotNullOfOrNull { k -> no.optString(k).takeIf { it.isNotBlank() } }
                if (t != null) r += "${cam.ifEmpty { "(raiz)" }}  ·  \"$t\"" + (id?.let { "  ·  id=$it" } ?: "")
                no.keys().forEach { k -> titulados(no.opt(k), "$cam.$k", r) }
            }
            is JSONArray -> for (i in 0 until no.length()) titulados(no.opt(i), "$cam[$i]", r)
        }
    }

    /** Relatório do índice do curso (para montar as playlists). Rodar fora da thread principal. */
    fun executarCurso(
        api: List<Pair<String, String>>, caminhos: List<String>, pagina: String,
        todas: List<Triple<String, Int, String>> = emptyList(), cabecalhos: List<String> = emptyList(), direto: String = ""
    ): String {
        encontrados = emptyList(); mp4s = emptyList(); pedido = null
        val sb = StringBuilder()
        fun l(s: String = "") { sb.append(s).append('\n') }
        l("INVESTIGAÇÃO DO CURSO — Meu Player")
        l(SimpleDateFormat("dd/MM/yyyy HH:mm", Locale("pt", "BR")).format(Date()))
        l("Página: ${curto(pagina, 200)}")
        val capId = caminhos.asReversed().firstNotNullOfOrNull { Regex("/chapters?/(${UUID_RX.pattern})").find(it)?.groupValues?.get(1) }
        val itemId = caminhos.asReversed().firstNotNullOfOrNull { Regex("/items/(${UUID_RX.pattern})").find(it)?.groupValues?.get(1) }
        val cursoId = caminhos.asReversed().firstNotNullOfOrNull { Regex("/courses/(${UUID_RX.pattern})").find(it)?.groupValues?.get(1) }
        l("Curso aberto: ${cursoId ?: "?"}")
        l("Capítulo aberto: ${capId ?: "?"}")
        l("Item aberto: ${itemId ?: "?"}")
        l()

        if (direto.isNotBlank()) { l("═══ TESTE DIRETO (como as playlists leem) ═══"); l(direto) }

        l("═══ 1. RESPOSTAS DO CURSO GUARDADAS (${api.size}) ═══")
        api.groupBy { semQuery(it.first).replace(UUID_RX, "{id}") }.forEach { (modelo, lista) ->
            l("${lista.size}× $modelo  (${lista.maxOf { it.second.length } / 1024} KB máx.)")
        }
        l()

        val toc = api.lastOrNull { it.first.contains("cached-toc") }
        l("═══ 2. ÍNDICE DO CURSO (cached-toc) ═══")
        if (toc == null && EcPacote.idDaUrl(pagina) != null) l("(não existe em pacote: veja o teste direto)")
        else if (toc == null) {
            l("❌ Não carregado. Abra a página do curso (com a lista de capítulos) e rode de novo.")
        } else {
            l("Endereço: ${curto(semQuery(toc.first), 160)} · ${toc.second.length / 1024} KB")
            val raiz = runCatching { JSONTokener(toc.second).nextValue() }.getOrNull()
            if (raiz == null) l("❌ Não é JSON válido.") else {
                l("Ids diferentes no índice: ${UUID_RX.findAll(toc.second).map { it.value }.toSet().size}")
                listOf("capítulo aberto" to capId, "item aberto" to itemId).forEach { (nome, id) ->
                    if (id == null) return@forEach
                    val r = mutableListOf<String>(); caminhosDe(raiz, id, "", r)
                    l("Onde aparece o $nome: " + if (r.isEmpty()) "não aparece" else r.joinToString("  |  "))
                }
                l()
                l("── Estrutura ──")
                esboco(raiz, sb, "", 0, intArrayOf(450))
                l()
                l("── Títulos encontrados (caminho · título · id) ──")
                val t = mutableListOf<String>(); titulados(raiz, "", t)
                t.forEach { l(it) }
                if (t.size >= 120) l("…(mais títulos omitidos)")
            }
        }
        l()

        l("═══ 3. DADOS DE UM ITEM (/v3/mci/items/…) ═══")
        val item = api.lastOrNull { Regex("/items/${UUID_RX.pattern}/?$").containsMatchIn(semQuery(it.first)) }
        if (item == null) l("(nenhum)") else {
            l(curto(semQuery(item.first), 160))
            runCatching { JSONTokener(item.second).nextValue() }.getOrNull()?.let { esboco(it, sb, "", 0, intArrayOf(220)) }
        }
        l()

        l("═══ 4. OUTRAS RESPOSTAS (navegação, capítulos, cursos) ═══")
        api.filter { !it.first.contains("cached-toc") && !Regex("/items/${UUID_RX.pattern}/?$").containsMatchIn(semQuery(it.first)) }
            .distinctBy { semQuery(it.first).replace(UUID_RX, "{id}") }
            .take(8)
            .forEach { (u, t) ->
                l("── ${curto(semQuery(u), 150)} · ${t.length / 1024} KB")
                runCatching { JSONTokener(t).nextValue() }.getOrNull()?.let { esboco(it, sb, "  ", 0, intArrayOf(60)) }
            }
        l()

        // Outras plataformas (ex.: Estratégia Concursos): tudo o que o site carregou
        l("═══ 5. TODAS AS RESPOSTAS DO SITE (${todas.size}) ═══")
        l("Cabeçalhos de acesso vistos: ${cabecalhos.joinToString().ifBlank { "nenhum" }}")
        val modelo = { u: String -> semQuery(u).replace(UUID_RX, "{id}").replace(Regex("/\\d{3,}"), "/{n}") }
        val grupos = todas.groupBy { modelo(it.first) }
        grupos.forEach { (m, lista) -> l("${lista.size}× ${curto(m, 150)}  (${lista.maxOf { it.second } / 1024} KB máx.)") }
        l()
        val interesse = Regex("curso|aula|video|vídeo|modulo|módulo|lesson|course|playlist|capitulo|topic|track|conteudo|material", RegexOption.IGNORE_CASE)
        val escolhidos = grupos.values.map { it.last() }
            .sortedWith(compareByDescending<Triple<String, Int, String>> { interesse.containsMatchIn(semQuery(it.first)) }.thenByDescending { it.second })
            .take(10)
        escolhidos.forEach { (u, tam, t) ->
            l("── ${curto(u, 220)} · ${tam / 1024} KB${if (tam > t.length) " (cortado)" else ""}")
            val raiz = runCatching { JSONTokener(t).nextValue() }.getOrNull()
            if (raiz == null) l("  (JSON cortado; início: ${curto(t.replace(Regex("\\s+"), " "), 400)})")
            else esboco(raiz, sb, "  ", 0, intArrayOf(90))
            l()
        }

        relatorio = sb.toString()
        return relatorio
    }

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

    /** Salva o relatório (e os dados completos, se houver) na pasta Download do celular. */
    private fun salvarArquivos() {
        val carimbo = java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US).format(java.util.Date())
        val salvos = ArrayList<String>()
        fun salvar(nome: String, mime: String, texto: String) {
            runCatching {
                if (android.os.Build.VERSION.SDK_INT >= 29) {
                    val v = android.content.ContentValues().apply {
                        put(android.provider.MediaStore.Downloads.DISPLAY_NAME, nome)
                        put(android.provider.MediaStore.Downloads.MIME_TYPE, mime)
                    }
                    val uri = contentResolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, v) ?: error("sem acesso")
                    contentResolver.openOutputStream(uri)!!.use { it.write(texto.toByteArray()) }
                } else {
                    val dir = getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS)!!
                    java.io.File(dir, nome).writeText(texto)
                }
                salvos += nome
            }
        }
        salvar("investigacao-$carimbo.txt", "text/plain", Investigacao.relatorio)
        if (Investigacao.relatorio.contains("QCONCURSOS")) QcInvestigacao.anexo?.let { salvar("qconcursos-$carimbo.json", "application/json", it) }
        if (Investigacao.relatorio.startsWith("INVESTIGAÇÃO — VK")) VkInvestigacao.anexo?.let { salvar("vk-$carimbo.json", "application/json", it) }
        Toast.makeText(this, if (salvos.isEmpty()) "Não consegui salvar" else "Salvo em Download: ${salvos.joinToString(" e ")}", Toast.LENGTH_LONG).show()
    }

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
        val vidro = VidroProfundo.ligado
        val topo = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            if (vidro) setPadding(dp(16), dp(10), dp(16), 0) else {
                setBackgroundColor(Ui.cor(this@InvestigacaoActivity, R.color.mp_superficie))
                setPadding(dp(4), dp(4), dp(12), dp(4))
            }
        }
        topo.addView(ImageButton(this).apply {
            setImageResource(if (vidro) R.drawable.ms_voltar else R.drawable.ic_voltar)
            imageTintList = android.content.res.ColorStateList.valueOf(Ui.cor(this@InvestigacaoActivity, R.color.mp_texto))
            if (vidro) background = VidroProfundo.botao(context, dp(21).toFloat()) else setBackgroundColor(Color.TRANSPARENT)
            contentDescription = "Voltar"
            setOnClickListener { finish() }
            VidroProfundo.tocavel(this)
        }, if (vidro) LinearLayout.LayoutParams(dp(42), dp(42)).apply { rightMargin = dp(12) } else LinearLayout.LayoutParams(dp(48), dp(48)))
        val titulo = if (Investigacao.relatorio.startsWith("INVESTIGAÇÃO DO CURSO")) "Investigação do curso" else "Investigação do vídeo"
        topo.addView(if (vidro) Ui.texto(this, titulo, 22f, R.color.mp_texto, true) else TextView(this).apply {
            text = titulo
            setTextColor(Ui.cor(this@InvestigacaoActivity, R.color.mp_texto))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            typeface = Typeface.DEFAULT_BOLD
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        // no Vidro Profundo os botões são peças de vidro e ficam numa linha só deles, embaixo do título
        val salvar = (if (vidro) MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle) else Button(this)).apply {
            text = "Salvar"
            setOnClickListener { salvarArquivos() }
        }
        val copiar = (if (vidro) MaterialButton(this) else Button(this)).apply {
            text = "Copiar"
            setOnClickListener {
                getSystemService(ClipboardManager::class.java)
                    .setPrimaryClip(ClipData.newPlainText("Investigação", Investigacao.relatorio))
                Toast.makeText(this@InvestigacaoActivity, "Relatório copiado", Toast.LENGTH_SHORT).show()
            }
        }
        if (!vidro) { topo.addView(salvar); topo.addView(copiar) }
        raiz.addView(topo, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        if (vidro) raiz.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
            addView(copiar, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { rightMargin = dp(10) })
            addView(salvar, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        val corpo = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(24))
        }
        Investigacao.encontrados.forEach { t ->
            corpo.addView((if (vidro) MaterialButton(this) else Button(this)).apply {
                text = "Baixar MP4 completo · ${if (t.altura > 0) "${t.altura}p · " else ""}${HlsCliente.tamanhoTexto(t.tamanho)}"
                isAllCaps = false
                if (!vidro) {
                    setTextColor(Color.WHITE)
                    background = GradientDrawable().apply { cornerRadius = dp(22).toFloat(); setColor(Ui.cor(this@InvestigacaoActivity, R.color.mp_destaque)) }
                }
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
        raiz.addView(RolagemVidro(this).apply { addView(corpo) }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        setContentView(raiz)
    }
}
