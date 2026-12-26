package com.meuapp.player

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.progressindicator.CircularProgressIndicator
import com.google.android.material.progressindicator.LinearProgressIndicator
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Biblioteca de aulas baixadas: miniaturas, onde parou, filtros e status do pCloud. */
class DownloadsActivity : AppCompatActivity() {

    private lateinit var lista: RecyclerView
    private val adaptador = Adaptador()
    private lateinit var resumo: TextView

    // ---------------------------------------------------------------- vídeos do Drive / do celular

    /** Seletor do Android: no menu dele, "Drive" mostra o Google Drive (vários vídeos de uma vez). */
    private val seletor = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            // acesso guardado: "Tentar de novo" funciona mesmo depois de fechar o app
            uris.forEach { u -> runCatching { contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION) } }
            confirmarArquivos(uris)
        }
    }

    private fun escolherArquivos() {
        Ui.aviso(this, "Toque em ☰ e escolha \"Drive\" para ver o Google Drive")
        runCatching { seletor.launch(arrayOf("video/*")) }.onFailure { Ui.aviso(this, "Não consegui abrir o seletor de arquivos") }
    }

    private class Arquivo(val uri: Uri, val nome: String, val bytes: Long, val mime: String?)

    private fun lerArquivo(u: Uri): Arquivo {
        var nome = u.lastPathSegment?.substringAfterLast('/') ?: "video.mp4"
        var bytes = -1L
        runCatching {
            contentResolver.query(u, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME, android.provider.OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    c.getString(0)?.takeIf { it.isNotBlank() }?.let { nome = it }
                    if (!c.isNull(1)) bytes = c.getLong(1)
                }
            }
        }
        return Arquivo(u, nome, bytes, runCatching { contentResolver.getType(u) }.getOrNull())
    }

    /** Confere os vídeos escolhidos e pergunta: copiar e enviar ao VK, ou só copiar. */
    private fun confirmarArquivos(uris: List<Uri>) {
        Thread {
            val arqs = uris.map { lerArquivo(it) }
            runOnUiThread { if (!isDestroyed) perguntarEnvio(arqs) }
        }.start()
    }

    private fun tamanhoTexto(b: Long) = when {
        b >= 1073741824 -> "%.1f GB".format(b / 1073741824.0)
        b >= 1048576 -> "${b / 1048576} MB"
        else -> "${(b / 1024).coerceAtLeast(1)} KB"
    }

    private fun perguntarEnvio(arqs: List<Arquivo>) {
        if (arqs.isEmpty()) return
        val doDrive = arqs.any { it.uri.authority?.contains("com.google.android.apps.docs") == true }
        val total = arqs.sumOf { it.bytes.coerceAtLeast(0) }
        val n = arqs.size
        val vkOk = VkEnvio.conectado(this)
        val msg = buildString {
            append(if (n == 1) "\"${PcloudCurso.limpar(arqs[0].nome)}\"" else "$n vídeos")
            if (total > 0) append(" · ${tamanhoTexto(total)}")
            append("\n\nO app copia ${if (doDrive) "do Google Drive" else "o arquivo"} para o celular e, se você quiser, envia ao VK")
            append(if (VkEnvio.apagar(this@DownloadsActivity)) " — depois de enviado, a cópia sai do celular." else ".")
            if (Qualidade.redeMedida(this@DownloadsActivity)) {
                if (doDrive && SoWifi.ligado(this@DownloadsActivity)) append("\n\nVocê está nos dados móveis: a cópia do Drive espera o Wi-Fi (\"Baixar só no Wi-Fi\" ligado). Para copiar já, toque na aula na lista.")
                else if (doDrive && total > 0) append("\n\nVocê está nos dados móveis: copiar do Drive usa ${tamanhoTexto(total)} de internet.")
                if (VkEnvio.soWifi(this@DownloadsActivity)) append("\nO envio ao VK começa quando você conectar no Wi-Fi.")
            }
            if (!vkOk) append("\n\nO VK não está conectado: conecte para enviar.")
        }
        val prefs = getSharedPreferences("arquivos", MODE_PRIVATE)
        // vários vídeos: ordem pelo nome (Aula 01, Aula 02… — números pelo valor: 2 antes de 10)
        val emOrdem = com.google.android.material.checkbox.MaterialCheckBox(this).apply {
            text = "Enviar em ordem pelo nome (Aula 01, Aula 02…)"
            isChecked = prefs.getBoolean("ordem_nome", true)
        }
        fun ordenados(): List<Arquivo> =
            if (n > 1 && emOrdem.isChecked) arqs.sortedWith(compareBy(PcloudCurso.ordemNatural) { it.nome }) else arqs

        // ---- renomear (em sequência, com vários): escreve o primeiro nome, o app completa o resto
        val renomear = com.google.android.material.checkbox.MaterialCheckBox(this).apply {
            text = if (n == 1) "Renomear o vídeo" else "Renomear em sequência"
            isChecked = prefs.getBoolean("renomear", false)
        }
        val numerarFim = com.google.android.material.materialswitch.MaterialSwitch(this).apply {
            text = "Numerar também a Parte (o número do fim)"
            isChecked = prefs.getBoolean("numerar_fim", true)
            setTextColor(cor(R.color.mp_texto2)); textSize = 13.5f
        }
        // sugestão: o nome seguinte ao último lote (ex.: depois de "008 - … - Parte 04" vem "009 - … - Parte 05")
        val sugestao = prefs.getString("ultimo_nome", null)?.let { SequenciaNomes.seguinte(it, prefs.getBoolean("numerar_fim", true)) }.orEmpty()
        val campo = com.google.android.material.textfield.TextInputEditText(this).apply {
            setText(sugestao)
            isSingleLine = true
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
        }
        val moldura = com.google.android.material.textfield.TextInputLayout(this).apply {
            hint = if (n == 1) "Novo nome" else "Nome do 1º vídeo"
            helperText = if (n == 1) null else "Ex.: 005 - Organização Administrativa - Parte 01"
            endIconMode = com.google.android.material.textfield.TextInputLayout.END_ICON_CLEAR_TEXT
            addView(campo)
        }
        /** Nomes trocados à mão na prévia (posição → nome). */
        val trocados = HashMap<Int, String>()
        val previa = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(6), 0, 0) }
        val areaNome = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(6), 0, 0) }
        areaNome.addView(moldura)
        if (n > 1) areaNome.addView(numerarFim, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        areaNome.addView(previa)

        fun nomesFinais(): List<String>? {
            val primeiro = campo.text?.toString()?.trim().orEmpty()
            if (!renomear.isChecked || primeiro.isEmpty()) return null
            if (n == 1) return listOf(trocados[0] ?: primeiro)
            return ordenados().indices.map { i -> trocados[i] ?: SequenciaNomes.nome(primeiro, i, numerarFim.isChecked) }
        }
        lateinit var montarPrevia: () -> Unit
        montarPrevia = {
            previa.removeAllViews()
            areaNome.visibility = if (renomear.isChecked) View.VISIBLE else View.GONE
            val nomes = nomesFinais()
            if (nomes != null) {
                previa.addView(Ui.texto(this, if (n == 1) "Vai ficar:" else "Como vai ficar (toque num nome para mudar só ele):", 12.5f, R.color.mp_texto2).apply {
                    setPadding(0, dp(6), 0, dp(4))
                })
                ordenados().forEachIndexed { i, a ->
                    val linha = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(dp(10), dp(7), dp(10), dp(7))
                        background = Ui.fundo(cor(R.color.mp_superficie2), dp(10).toFloat())
                        isClickable = true
                        foreground = TypedValue().let { tv -> theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true); getDrawable(tv.resourceId) }
                        setOnClickListener {
                            val ed = com.google.android.material.textfield.TextInputEditText(this@DownloadsActivity).apply { setText(nomes[i]); isSingleLine = true; setSelection(text?.length ?: 0) }
                            val m = com.google.android.material.textfield.TextInputLayout(this@DownloadsActivity).apply {
                                hint = "Nome deste vídeo"; setPadding(dp(20), dp(8), dp(20), 0); addView(ed)
                            }
                            com.google.android.material.dialog.MaterialAlertDialogBuilder(this@DownloadsActivity)
                                .setTitle(PcloudCurso.limpar(a.nome)).setView(m)
                                .setPositiveButton("OK") { _, _ ->
                                    val t = ed.text?.toString()?.trim().orEmpty()
                                    if (t.isEmpty()) trocados.remove(i) else trocados[i] = t
                                    montarPrevia()
                                }
                                .apply { if (trocados.containsKey(i)) setNeutralButton("Voltar ao automático") { _, _ -> trocados.remove(i); montarPrevia() } }
                                .setNegativeButton("Cancelar", null).show()
                        }
                    }
                    linha.addView(Ui.texto(this, PcloudCurso.limpar(a.nome), 11.5f, R.color.mp_texto2).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.MIDDLE })
                    linha.addView(Ui.texto(this, "→ " + nomes[i] + if (trocados.containsKey(i)) "  ✎" else "", 13.5f, R.color.mp_texto, true))
                    previa.addView(linha, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
                }
                // nomes repetidos (ex.: sem número para aumentar): avisa
                if (nomes.toSet().size < nomes.size)
                    previa.addView(Ui.texto(this, "Há nomes repetidos: confira os números.", 12.5f, R.color.mp_alerta, true).apply { setPadding(0, dp(6), 0, 0) })
            }
        }
        campo.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) { montarPrevia() }
        })
        renomear.setOnCheckedChangeListener { _, ligado ->
            montarPrevia()
            if (ligado) campo.post { campo.requestFocus(); campo.setSelection(campo.text?.length ?: 0)
                (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).showSoftInput(campo, 0) }
        }
        numerarFim.setOnCheckedChangeListener { _, _ -> montarPrevia() }
        emOrdem.setOnCheckedChangeListener { _, _ -> trocados.clear(); montarPrevia() }
        montarPrevia()

        val corpo = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(4), dp(24), dp(8)) }
        // o texto explicativo vai dentro da mesma rolagem (antes era rolagem separada e,
        // com a prévia grande, os botões de confirmar ficavam para fora da tela)
        corpo.addView(Ui.texto(this, msg, 14.5f, R.color.mp_texto2).apply { setPadding(0, 0, 0, dp(10)); setLineSpacing(0f, 1.15f) })
        if (n > 1) corpo.addView(emOrdem)
        corpo.addView(renomear)
        corpo.addView(areaNome)
        // rolagem com altura máxima: os botões (Cancelar / Só copiar / Copiar e enviar) ficam
        // sempre à vista, com qualquer quantidade de vídeos e com o teclado aberto
        val rolagem = object : android.widget.ScrollView(this) {
            override fun onMeasure(larg: Int, alt: Int) {
                val tela = resources.displayMetrics.heightPixels
                val visivel = android.graphics.Rect().also { rootView.getWindowVisibleDisplayFrame(it) }.height().takeIf { it > 0 } ?: tela
                val teto = (visivel * 0.58f).toInt()
                val limite = if (MeasureSpec.getMode(alt) == MeasureSpec.UNSPECIFIED) teto else minOf(teto, MeasureSpec.getSize(alt))
                super.onMeasure(larg, MeasureSpec.makeMeasureSpec(limite, MeasureSpec.AT_MOST))
            }
        }.apply {
            addView(corpo)
            isFillViewport = false
            isVerticalScrollBarEnabled = true
            // ao abrir/fechar o teclado, recalcula a altura
            var ultimaVisivel = 0
            viewTreeObserver.addOnGlobalLayoutListener {
                val v = android.graphics.Rect().also { r -> rootView.getWindowVisibleDisplayFrame(r) }.height()
                if (v != ultimaVisivel) { ultimaVisivel = v; post { requestLayout() } }
            }
        }

        fun confirmar(enviarVk: Boolean) {
            val lista = ordenados()
            val nomes = nomesFinais()
            prefs.edit().putBoolean("ordem_nome", emOrdem.isChecked).putBoolean("renomear", renomear.isChecked)
                .putBoolean("numerar_fim", numerarFim.isChecked)
                .apply { nomes?.lastOrNull()?.let { putString("ultimo_nome", it) } }.apply()
            adicionarArquivos(lista, doDrive, enviarVk, nomes)
        }
        val dialogo = com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle(if (n == 1) "Adicionar vídeo" else "Adicionar $n vídeos")
            .setView(rolagem)
            .setPositiveButton(if (vkOk) "Copiar e enviar ao VK" else "Conectar o VK") { _, _ ->
                if (vkOk) confirmar(enviarVk = true)
                else PainelNuvem.vk(this) { if (VkEnvio.conectado(this)) perguntarEnvio(arqs) }
            }
            .setNeutralButton("Só copiar") { _, _ -> confirmar(enviarVk = false) }
            .setNegativeButton("Cancelar", null)
            .show()
        // teclado aberto: a janela encolhe (e a rolagem junto) em vez de cobrir os botões
        dialogo.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    }

    /** Põe os vídeos na fila (na ordem em que foram escolhidos), num grupo "Google Drive"/"Do celular". */
    private fun adicionarArquivos(arqs: List<Arquivo>, doDrive: Boolean, enviarVk: Boolean, nomes: List<String>? = null) {
        val origem = if (doDrive) "Google Drive" else "Do celular"
        val slug = if (doDrive) "arquivo-drive" else "arquivo-celular"
        val base = System.currentTimeMillis()
        // o mesmo arquivo já está na lista: não duplica (se tinha falhado, tenta de novo no mesmo item)
        val existentes = Downloads.lista(this).associateBy { d -> runCatching { JSONObject(d.pedido ?: "{}").optString("src") }.getOrDefault("") }
        var repetidos = 0
        arqs.forEachIndexed { i, a ->
            val ja = existentes[a.uri.toString()]
            if (ja != null && ja.status != Downloads.FALHOU && !ja.interrompido()) { repetidos++; return@forEachIndexed }
            // renomeado: o novo nome vale para o título (VK, lista) e para o arquivo (mantém a extensão)
            val novo = nomes?.getOrNull(i)?.takeIf { it.isNotBlank() }
            val ext = a.nome.substringAfterLast('.', "").takeIf { it.isNotEmpty() && it.length <= 5 && novo != null && !novo.endsWith(".$it", true) }
            val nomeArq = (if (novo != null) novo + (ext?.let { ".$it" } ?: "") else a.nome).replace(Regex("[\\\\/:*?\"<>|]"), "_")
            val pedido = JSONObject()
                .put("titulo", novo ?: PcloudCurso.limpar(a.nome))
                .put("src", a.uri.toString())
                .put("nome_arquivo", nomeArq)
                .put("tamanho", a.bytes)
                .put("video_id", "arq-" + Integer.toHexString(a.uri.toString().hashCode()))
                .put("playlist_slug", slug)
                .put("playlist_capitulo", slug)
                .put("playlist_nome", origem)
                .put("origem_nome", origem)
                .put("enviar_vk", enviarVk)
            a.mime?.let { pedido.put("mime", it) }
            val id = BaixarService.iniciar(this, pedido, ja?.id)
            // ordem da escolha na tela (do primeiro ao último)
            Downloads.alterar(this, id) { it.criado = base + (arqs.size - i) }
        }
        assinatura = ""
        val novos = arqs.size - repetidos
        Ui.aviso(this, when {
            novos == 0 -> "Esses vídeos já estão na lista"
            novos == 1 -> "Copiando o vídeo" + if (repetidos > 0) " ($repetidos já estava na lista)" else ""
            else -> "$novos vídeos na fila" + if (repetidos > 0) " ($repetidos já estavam na lista)" else ""
        })
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        tratarCompartilhado(intent)
    }

    /** "Compartilhar → Meu Player" no Drive ou na galeria. */
    private fun tratarCompartilhado(i: Intent?) {
        i ?: return
        val uris = when (i.action) {
            Intent.ACTION_SEND -> listOfNotNull(androidx.core.content.IntentCompat.getParcelableExtra(i, Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE -> androidx.core.content.IntentCompat.getParcelableArrayListExtra(i, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else -> return
        }
        i.action = null   // não repete ao girar a tela
        if (uris.isNotEmpty()) confirmarArquivos(uris)
    }
    private lateinit var botaoTentar: MaterialButton
    private lateinit var avisoWifi: LinearLayout
    private lateinit var textoWifi: TextView
    private lateinit var botaoWifi: MaterialButton
    private lateinit var avisoFalhas: LinearLayout
    private lateinit var textoFalhas: TextView

    /** Downloads que dá para tentar de novo: falharam ou ficaram no meio. */
    private fun paraTentar() = Downloads.lista(this).filter {
        (it.status == Downloads.FALHOU || it.interrompido()) && it.pedido != null
    }
    private lateinit var cartaoPcloud: LinearLayout
    private lateinit var cartaoVk: LinearLayout
    private lateinit var cartaoOk: LinearLayout
    private lateinit var chaveEnvio: com.google.android.material.materialswitch.MaterialSwitch
    private lateinit var resumoEnvio: TextView
    private lateinit var rolagemFiltros: HorizontalScrollView
    private var pintandoChave = false
    private lateinit var vazio: View
    private lateinit var barra: BarraNavegacao
    private val chips = HashMap<String, Chip>()
    private var filtro = "todos"
    /** Grupos de capítulo abertos/fechados pelo usuário. */
    private val abertos = HashMap<String, Boolean>()

    private val loginPcloud = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { r ->
        if (r.resultCode == RESULT_OK) {
            if (!Pcloud.configurou(this)) Pcloud.definir(this, auto = true, apagar = false)
            Ui.aviso(this, "pCloud conectado")
            atualizarDestinos()
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var assinatura = ""
    private val atualizar = object : Runnable {
        override fun run() {
            montar()
            handler.postDelayed(this, 1000)
        }
    }

    private fun dp(v: Int) = Ui.dp(this, v.toFloat())
    private fun cor(id: Int) = Ui.cor(this, id)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val raiz = FrameLayout(this).apply { setBackgroundColor(cor(R.color.mp_fundo)) }
        val conteudo = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        Ui.margensDoSistema(conteudo, topo = true, baixo = false)

        // ---- cabeçalho
        val cab = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(18), dp(16), dp(6))
        }
        val titulos = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titulos.addView(Ui.texto(this, "Downloads", 28f, R.color.mp_texto, true))
        resumo = Ui.texto(this, "", 13.5f, R.color.mp_texto2)
        titulos.addView(resumo)
        cab.addView(titulos, LinearLayout.LayoutParams(0, -2, 1f))
        // falhas e interrompidos: faixa própria embaixo do título (no cabeçalho, o botão espremia o
        // título até virar uma coluna de letras); tenta tudo de novo num toque
        avisoFalhas = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = Ui.fundo(cor(R.color.mp_erro_suave), dp(14).toFloat())
            setPadding(dp(14), dp(4), dp(6), dp(4))
            visibility = View.GONE
        }
        textoFalhas = Ui.texto(this, "", 13.5f, R.color.mp_texto).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }
        avisoFalhas.addView(textoFalhas, LinearLayout.LayoutParams(0, -2, 1f))
        botaoTentar = MaterialButton(this, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
            text = "Tentar de novo"; isAllCaps = false; textSize = 13.5f
            setIconResource(R.drawable.ms_atualizar); iconSize = dp(18); iconPadding = dp(6)
            setOnClickListener {
                val n = BaixarService.tentarDeNovo(this@DownloadsActivity, paraTentar())
                assinatura = ""
                Ui.aviso(this@DownloadsActivity, if (n == 1) "Baixando de novo" else "$n downloads na fila de novo")
            }
        }
        avisoFalhas.addView(botaoTentar, LinearLayout.LayoutParams(-2, -2))
        // vídeos do Google Drive (ou do celular): copiar e enviar ao VK
        cab.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Drive"; isAllCaps = false; textSize = 13f
            setIconResource(R.drawable.ms_adicionar); iconSize = dp(18); iconPadding = dp(4)
            contentDescription = "Adicionar vídeos do Google Drive ou do celular"
            setOnClickListener { escolherArquivos() }
        }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6) })
        // ⋮ da tela: limpar todos os downloads de uma vez
        cab.addView(ImageButton(this).apply {
            setImageResource(R.drawable.ms_mais_opcoes)
            imageTintList = android.content.res.ColorStateList.valueOf(cor(R.color.mp_texto2))
            background = TypedValue().let { tv -> theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true); getDrawable(tv.resourceId) }
            contentDescription = "Mais opções"
            setOnClickListener {
                com.google.android.material.dialog.MaterialAlertDialogBuilder(this@DownloadsActivity)
                    .setItems(arrayOf("Limpar todos os downloads")) { _, _ -> limparTudo() }
                    .show()
            }
        }, LinearLayout.LayoutParams(dp(40), dp(44)).apply { marginStart = dp(2) })
        conteudo.addView(cab)
        conteudo.addView(avisoFalhas, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(16), dp(2), dp(16), dp(6)) })
        // esperando o Wi-Fi ("Baixar só no Wi-Fi"): faixa própria, com "agora pelos dados"
        avisoWifi = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = Ui.fundo(cor(R.color.mp_superficie2), dp(14).toFloat())
            setPadding(dp(14), dp(4), dp(6), dp(4))
            visibility = View.GONE
        }
        avisoWifi.addView(android.widget.ImageView(this).apply {
            setImageResource(R.drawable.ms_baixar)
            imageTintList = android.content.res.ColorStateList.valueOf(cor(R.color.mp_texto2))
        }, LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(10) })
        textoWifi = Ui.texto(this, "", 13.5f, R.color.mp_texto).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }
        avisoWifi.addView(textoWifi, LinearLayout.LayoutParams(0, -2, 1f))
        botaoWifi = MaterialButton(this, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
            isAllCaps = false; textSize = 13.5f
            setOnClickListener {
                val lista = SoWifi.aguardando(this@DownloadsActivity)
                if (SoWifi.naWifi(this@DownloadsActivity)) SoWifi.retomar(this@DownloadsActivity, deFundo = false)
                else confirmarPelosDados(lista)
                assinatura = ""
            }
        }
        avisoWifi.addView(botaoWifi, LinearLayout.LayoutParams(-2, -2))
        conteudo.addView(avisoWifi, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(16), dp(2), dp(16), dp(6)) })

        // ---- para onde vão as aulas: um cartão só — chave geral do envio automático + os três destinos
        val nuvem = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.cartao(this@DownloadsActivity, 18f)
            setPadding(dp(16), dp(12), dp(10), dp(8))
        }
        val topo = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val textos = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        textos.addView(Ui.texto(this, "Envio automático", 15.5f, R.color.mp_texto, true))
        resumoEnvio = Ui.texto(this, "", 12.5f, R.color.mp_texto2).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
        textos.addView(resumoEnvio)
        topo.addView(textos, LinearLayout.LayoutParams(0, -2, 1f))
        chaveEnvio = com.google.android.material.materialswitch.MaterialSwitch(this).apply {
            contentDescription = "Envio automático para todos os destinos"
            setOnCheckedChangeListener { _, marcado -> if (!pintandoChave) EnvioAuto.alternar(this@DownloadsActivity, marcado) { atualizarDestinos() } }
        }
        topo.addView(chaveEnvio, LinearLayout.LayoutParams(-2, -2))
        nuvem.addView(topo)
        nuvem.addView(View(this).apply { setBackgroundColor(cor(R.color.mp_linha)) },
            LinearLayout.LayoutParams(-1, dp(1)).apply { setMargins(0, dp(10), dp(6), dp(6)) })
        val destinos = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        cartaoPcloud = cartaoDestino(R.drawable.ms_nuvem, true, "pCloud") {
            PainelNuvem.pcloud(this, { loginPcloud.launch(Intent(this, PcloudLoginActivity::class.java)) }) { atualizarDestinos() }
        }
        cartaoVk = cartaoDestino(R.drawable.logo_vk, false, "VK") { PainelNuvem.vk(this) { atualizarDestinos() } }
        cartaoOk = cartaoDestino(R.drawable.logo_ok, false, "OK.ru") { PainelNuvem.ok(this) { atualizarDestinos() } }
        listOf(cartaoPcloud, cartaoVk, cartaoOk).forEach { destinos.addView(it, LinearLayout.LayoutParams(0, -2, 1f)) }
        nuvem.addView(destinos)
        conteudo.addView(nuvem, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(16), dp(6), dp(16), dp(12)) })

        // ---- filtros
        val grupo = ChipGroup(this).apply {
            isSingleSelection = true
            isSelectionRequired = true
            setPadding(dp(16), 0, dp(16), 0)
            chipSpacingHorizontal = dp(8)
        }
        rotulos.forEach { (k, rot) ->
            val c = Chip(this).apply {
                text = rot
                isCheckable = true
                isCheckedIconVisible = false
                isChecked = k == filtro
                chipCornerRadius = dp(18).toFloat()
                chipBackgroundColor = android.content.res.ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(Ui.corAtivo(this@DownloadsActivity), cor(R.color.mp_superficie))
                )
                setTextColor(android.content.res.ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(cor(R.color.mp_destaque), cor(R.color.mp_texto2))
                ))
                chipStrokeWidth = dp(1).toFloat()
                chipStrokeColor = android.content.res.ColorStateList.valueOf(cor(R.color.mp_linha))
                setOnCheckedChangeListener { _, marcado -> if (marcado) { filtro = k; assinatura = ""; montar() } }
            }
            chips[k] = c
            grupo.addView(c)
        }
        rolagemFiltros = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(grupo)
        }
        conteudo.addView(rolagemFiltros, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(4) })

        // ---- lista
        lista = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@DownloadsActivity)
            adapter = adaptador
            clipToPadding = false
            setPadding(0, dp(4), 0, dp(120))
            itemAnimator = null
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) { barra.rolou(dy) }
            })
        }
        val area = FrameLayout(this)
        area.addView(lista, FrameLayout.LayoutParams(-1, -1))
        vazio = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(40), 0, dp(40), dp(80))
            // mesmo desenho da tela vazia do YouTube: ícone num círculo na cor suave do tema
            addView(Ui.iconeVazio(this@DownloadsActivity, R.drawable.ms_biblioteca), LinearLayout.LayoutParams(dp(80), dp(80)))
            addView(Ui.texto(this@DownloadsActivity, "Nada por aqui", 18f, R.color.mp_texto, true).apply {
                gravity = Gravity.CENTER; setPadding(0, dp(16), 0, dp(6))
            })
            addView(Ui.texto(this@DownloadsActivity, "Abra uma aula e use a aba Baixar, ou o botão de download no player.",
                14f, R.color.mp_texto2).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.15f) })
            visibility = View.GONE
        }
        area.addView(vazio, FrameLayout.LayoutParams(-1, -1))
        conteudo.addView(area, LinearLayout.LayoutParams(-1, 0, 1f))

        raiz.addView(conteudo, FrameLayout.LayoutParams(-1, -1))
        barra = BarraNavegacao(this, raiz, R.id.nav_downloads)
        setContentView(raiz)
        tratarCompartilhado(intent)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        // lista curta (sem rolagem): um toque mostra a barra
        if (ev.actionMasked == MotionEvent.ACTION_UP && ::lista.isInitialized &&
            !lista.canScrollVertically(1) && !lista.canScrollVertically(-1)) barra.mostrar()
        return super.dispatchTouchEvent(ev)
    }

    override fun onResume() {
        super.onResume()
        // aulas esperando o Wi-Fi para ir ao VK: se já está no Wi-Fi, manda agora
        VkEnvio.retomarPendentes(this)
        VkLista.retomar(this) { n -> runOnUiThread { if (!isDestroyed) Ui.aviso(this,
            if (n == 1) "1 vídeo que tinha saído da lista do VK voltou" else "$n vídeos que tinham saído da lista do VK voltaram") } }
        OkEnvio.retomarPendentes(this)
        assinatura = ""
        barra.aoVoltar()
        atualizarDestinos()
        handler.post(atualizar)
    }

    /** Destino (pCloud/VK/OK.ru): logo com a bolinha de estado, nome e o modo de envio, um embaixo do outro. */
    private fun cartaoDestino(icone: Int, tingir: Boolean, nome: String, aoTocar: () -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(dp(4), dp(8), dp(4), dp(8))
        isClickable = true
        background = TypedValue().let { tv -> theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true); getDrawable(tv.resourceId) }
        setOnClickListener { aoTocar() }
        val logo = FrameLayout(this@DownloadsActivity)
        logo.addView(ImageView(this@DownloadsActivity).apply { setImageResource(icone); tag = tingir },
            FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER))
        // bolinha de estado no canto do logo (verde = automático)
        logo.addView(View(this@DownloadsActivity), FrameLayout.LayoutParams(dp(11), dp(11), Gravity.END or Gravity.TOP))
        addView(logo, LinearLayout.LayoutParams(dp(38), dp(36)))
        addView(Ui.texto(this@DownloadsActivity, nome, 14f, R.color.mp_texto, true).apply {
            maxLines = 1; gravity = Gravity.CENTER; setPadding(0, dp(4), 0, 0)
        }, LinearLayout.LayoutParams(-1, -2))
        addView(Ui.texto(this@DownloadsActivity, "", 11.5f, R.color.mp_texto2).apply {
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END; gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(-1, -2))
    }

    private fun atualizarDestinos() {
        fun pintar(c: LinearLayout, conectado: Boolean, automatico: Boolean) {
            val logo = c.getChildAt(0) as FrameLayout
            val ic = logo.getChildAt(0) as ImageView
            if (ic.tag == true) ic.imageTintList = android.content.res.ColorStateList.valueOf(cor(if (conectado) R.color.mp_ok else R.color.mp_texto2))
            ic.alpha = if (conectado) 1f else 0.45f
            val bolinha = logo.getChildAt(1)
            bolinha.visibility = if (conectado) View.VISIBLE else View.GONE
            bolinha.background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(cor(if (automatico) R.color.mp_ok else R.color.mp_texto2))
                setStroke(dp(2), cor(R.color.mp_superficie))
            }
            val sub = when { !conectado -> "Conectar"; automatico -> "Automático"; else -> "Manual" }
            (c.getChildAt(2) as TextView).apply {
                text = sub
                setTextColor(cor(when { !conectado -> R.color.mp_destaque; automatico -> R.color.mp_ok; else -> R.color.mp_texto2 }))
            }
            c.contentDescription = "${(c.getChildAt(1) as TextView).text}: $sub"
        }
        val pc = Pcloud.conectado(this); val vk = VkEnvio.conectado(this); val okc = OkEnvio.conectado(this)
        pintar(cartaoPcloud, pc, pc && Pcloud.auto(this))
        pintar(cartaoVk, vk, vk && VkEnvio.auto(this))
        pintar(cartaoOk, okc, okc && OkEnvio.auto(this))
        // chave geral
        val ligados = EnvioAuto.ligados(this)
        pintandoChave = true
        chaveEnvio.isChecked = ligados.isNotEmpty()
        chaveEnvio.isEnabled = pc || vk || okc
        pintandoChave = false
        resumoEnvio.text = when {
            !(pc || vk || okc) -> "Conecte um destino abaixo para enviar as aulas baixadas"
            ligados.isEmpty() -> "Desligado — as aulas ficam só no celular (dá para enviar à mão)"
            else -> "Cada aula baixada vai para " + ligados.joinToString(", ").replace(Regex(", ([^,]+)$"), " e $1")
        }
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(atualizar)
    }

    // ------------------------------------------------------------ dados

    private sealed class Linha {
        class Cabecalho(val texto: String) : Linha()
        class Aula(val item: Downloads.Item) : Linha()
        /** Capítulo baixado pela playlist: um grupo recolhível com o total. */
        class Grupo(val chave: String, val titulo: String, val sub: String, val aberto: Boolean, val itens: List<Downloads.Item>) : Linha()
    }

    /** Chave do capítulo (para vídeos baixados pela playlist), ou null para aulas avulsas. */
    private fun capituloDe(it: Downloads.Item): Pair<String, String>? = runCatching {
        val p = JSONObject(it.pedido ?: "{}")
        val cap = p.optString("playlist_capitulo")
        if (cap.isBlank()) null else ("${p.optString("playlist_slug")}|$cap") to p.optString("playlist_nome").ifBlank { "Capítulo" }
    }.getOrNull()

    private val rotulos = linkedMapOf("todos" to "Todos", "celular" to "No celular", "nuvem" to "No pCloud",
        "vk" to "No VK", "ok" to "No OK.ru", "andamento" to "Em andamento", "falhas" to "Com falha")

    private fun emAndamento(it: Downloads.Item) = it.status == Downloads.BAIXANDO && !it.interrompido() ||
        it.status == Downloads.AGUARDANDO_WIFI ||
        it.nuvem == "enviando" && !it.nuvemParada() || it.vk == "enviando" && !it.vkParado() || it.vk == "aguardando" ||
        it.ok == "enviando" && !it.okParado() || it.ok == "aguardando"

    private fun comFalha(it: Downloads.Item) = it.status == Downloads.FALHOU || it.interrompido() ||
        it.nuvem == "falhou" || it.nuvemParada() || it.vk == "falhou" || it.vkParado() || it.ok == "falhou" || it.okParado()

    private fun passa(it: Downloads.Item, f: String = filtro) = when (f) {
        "celular" -> it.status == Downloads.CONCLUIDO && it.uri != null
        "nuvem" -> it.nuvem == "ok"
        "vk" -> it.vk == "ok"
        "ok" -> it.ok == "ok"
        "andamento" -> emAndamento(it)
        "falhas" -> comFalha(it)
        else -> true
    }

    private fun periodo(t: Long): String {
        val c = Calendar.getInstance()
        fun inicioDia(dias: Int) = Calendar.getInstance().apply {
            add(Calendar.DAY_OF_YEAR, -dias); set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        c.timeInMillis = t
        return when {
            t >= inicioDia(0) -> "Hoje"
            t >= inicioDia(1) -> "Ontem"
            t >= inicioDia(7) -> "Últimos 7 dias"
            t >= inicioDia(30) -> "Últimos 30 dias"
            else -> "Mais antigos"
        }
    }

    private fun montar() {
        val todos = Downloads.lista(this)
        // um filtro que ficou vazio (ex.: terminou de baixar) volta para Todos
        if (filtro != "todos" && todos.none { passa(it) }) { filtro = "todos"; chips["todos"]?.isChecked = true }
        val itens = todos.filter { passa(it) }
        val nova = filtro + abertos.toString() + itens.joinToString {
            "${it.id}${it.status}${it.progresso}${it.interrompido()}${it.nuvem}${it.nuvemProgresso}${it.nuvemParada()}" +
                "${it.vk}${it.vkProgresso}${it.vkParado()}${it.ok}${it.okProgresso}${it.okParado()}" +
                "${it.uri}${it.observacao}${it.titulo}${it.posicao / 5000}${it.duracaoMs}"
        }
        if (nova == assinatura) return
        assinatura = nova

        val noCel = todos.filter { it.status == Downloads.CONCLUIDO && it.uri != null }
        val ocupa = noCel.sumOf { it.tamanho }
        resumo.text = if (todos.isEmpty()) "Suas aulas para assistir sem internet"
            else "${todos.size} ${if (todos.size == 1) "aula" else "aulas"}  ·  " +
                (if (ocupa > 0) "${tamanho(ocupa)} no celular" else "nada ocupando o celular")
        val tentaveis = todos.count { (it.status == Downloads.FALHOU || it.interrompido()) && it.pedido != null }
        textoFalhas.text = if (tentaveis == 1) "1 download falhou ou parou" else "$tentaveis downloads falharam ou pararam"
        avisoFalhas.visibility = if (tentaveis > 0) View.VISIBLE else View.GONE
        val esperando = todos.filter { it.status == Downloads.AGUARDANDO_WIFI }
        val wifiAgora = SoWifi.naWifi(this)
        textoWifi.text = (if (esperando.size == 1) "1 aula esperando o Wi-Fi" else "${esperando.size} aulas esperando o Wi-Fi") +
            (if (wifiAgora) "" else "\nBaixam sozinhas quando conectar")
        botaoWifi.text = if (wifiAgora) "Baixar agora" else "Agora pelos dados"
        avisoWifi.visibility = if (esperando.isNotEmpty()) View.VISIBLE else View.GONE
        // lista vazia: sem a fileira de filtros (só "Todos" ficava solto)
        rolagemFiltros.visibility = if (todos.isEmpty()) View.GONE else View.VISIBLE
        // só aparecem os filtros que têm algo (Todos sempre)
        chips.forEach { (k, c) ->
            val n = if (k == "todos") todos.size else todos.count { passa(it, k) }
            c.text = rotulos[k] + (if (n > 0) "  $n" else "")
            c.visibility = if (k == "todos" || n > 0) View.VISIBLE else View.GONE
            if (k == "falhas") c.setTextColor(android.content.res.ColorStateList.valueOf(cor(R.color.mp_erro)))
        }

        val linhas = mutableListOf<Linha>()
        // capítulos baixados pela playlist: agrupados, com total e recolhíveis
        val porCapitulo = LinkedHashMap<String, Pair<String, MutableList<Downloads.Item>>>()
        val avulsos = mutableListOf<Downloads.Item>()
        itens.forEach { d ->
            val c = capituloDe(d)
            if (c == null) avulsos += d else porCapitulo.getOrPut(c.first) { c.second to mutableListOf() }.second += d
        }
        if (porCapitulo.isNotEmpty()) {
            linhas += Linha.Cabecalho("Capítulos")
            porCapitulo.forEach { (chave, par) ->
                val (nome, lista) = par
                val ordem = lista.sortedByDescending { it.criado }   // do primeiro ao último vídeo
                val baixando = ordem.count { it.status == Downloads.BAIXANDO && !it.interrompido() }
                val falhas = ordem.count { it.status == Downloads.FALHOU || it.interrompido() }
                val esperandoWifi = ordem.count { it.status == Downloads.AGUARDANDO_WIFI }
                val noCelular = ordem.filter { it.status == Downloads.CONCLUIDO && it.uri != null }
                fun onde(n: Int, lugar: String) = when {
                    n == 0 -> null
                    n == ordem.size -> if (ordem.size == 1) lugar else "todos $lugar"
                    else -> "$n $lugar"
                }
                val sub = listOfNotNull(
                    "${ordem.size} ${if (ordem.size == 1) "vídeo" else "vídeos"}",
                    noCelular.sumOf { it.tamanho }.takeIf { it > 0 }?.let { tamanho(it) },
                    onde(ordem.count { it.vk == "ok" }, "no VK"),
                    onde(ordem.count { it.ok == "ok" }, "no OK.ru"),
                    onde(ordem.count { it.nuvem == "ok" }, "no pCloud"),
                    ordem.count { it.vk == "enviando" || it.nuvem == "enviando" || it.ok == "enviando" }.takeIf { it > 0 }?.let { "$it enviando" },
                    if (baixando > 0) "$baixando baixando" else null,
                    if (esperandoWifi > 0) "$esperandoWifi esperando Wi-Fi" else null,
                    if (falhas > 0) "$falhas falharam" else null
                ).joinToString("  ·  ")
                // fechado por padrão quando já terminou (lista mais limpa); aberto enquanto baixa
                val aberto = abertos[chave] ?: (baixando > 0 || falhas > 0 || esperandoWifi > 0)
                linhas += Linha.Grupo(chave, nome, sub, aberto, ordem)
                if (aberto) ordem.forEach { linhas += Linha.Aula(it) }
            }
        }
        var ultimo = ""
        avulsos.forEach {
            val p = periodo(it.criado)
            if (p != ultimo) { linhas += Linha.Cabecalho(p); ultimo = p }
            linhas += Linha.Aula(it)
        }
        adaptador.linhas = linhas
        adaptador.notifyDataSetChanged()
        vazio.visibility = if (itens.isEmpty()) View.VISIBLE else View.GONE
        (vazio as LinearLayout).getChildAt(1)?.let { (it as TextView).text = if (todos.isEmpty()) "Nada por aqui" else "Nenhuma aula neste filtro" }
    }

    // ------------------------------------------------------------ lista

    private inner class Adaptador : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        var linhas: List<Linha> = emptyList()
        override fun getItemCount() = linhas.size
        override fun getItemViewType(position: Int) = when (linhas[position]) {
            is Linha.Cabecalho -> 0
            is Linha.Grupo -> 2
            else -> 1
        }

        override fun onCreateViewHolder(parent: ViewGroup, tipo: Int): RecyclerView.ViewHolder = when (tipo) {
            0 -> object : RecyclerView.ViewHolder(Ui.rotulo(this@DownloadsActivity, "").apply {
                setPadding(dp(22), dp(16), dp(22), dp(6))
                layoutParams = RecyclerView.LayoutParams(-1, -2)
            }) {}
            2 -> CartaoGrupo()
            else -> CartaoAula(parent)
        }

        override fun onBindViewHolder(h: RecyclerView.ViewHolder, pos: Int) {
            when (val l = linhas[pos]) {
                is Linha.Cabecalho -> (h.itemView as TextView).text = l.texto
                is Linha.Aula -> (h as CartaoAula).ligar(l.item)
                is Linha.Grupo -> (h as CartaoGrupo).ligar(l)
            }
        }
    }

    /** Cabeçalho de um capítulo baixado: nome, total, abrir/fechar e opções. */
    private inner class CartaoGrupo : RecyclerView.ViewHolder(LinearLayout(this@DownloadsActivity)) {
        val caixa = itemView as LinearLayout
        val titulo: TextView
        val sub: TextView
        val seta: android.widget.ImageView
        init {
            caixa.orientation = LinearLayout.HORIZONTAL
            caixa.gravity = android.view.Gravity.CENTER_VERTICAL
            caixa.background = Ui.cartao(this@DownloadsActivity, 18f)
            caixa.setPadding(dp(14), dp(12), dp(6), dp(12))
            caixa.layoutParams = RecyclerView.LayoutParams(-1, -2).apply { setMargins(dp(16), dp(4), dp(16), dp(6)) }
            caixa.isClickable = true
            Ui.afundar(caixa)
            caixa.foreground = android.util.TypedValue().let { tv -> theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true); getDrawable(tv.resourceId) }
            val icone = android.widget.FrameLayout(this@DownloadsActivity).apply { background = Ui.fundo(cor(R.color.mp_destaque_suave), dp(20).toFloat()) }
            icone.addView(android.widget.ImageView(this@DownloadsActivity).apply {
                setImageResource(R.drawable.ms_playlist); imageTintList = android.content.res.ColorStateList.valueOf(cor(R.color.mp_destaque))
            }, android.widget.FrameLayout.LayoutParams(dp(22), dp(22), android.view.Gravity.CENTER))
            caixa.addView(icone, LinearLayout.LayoutParams(dp(40), dp(40)))
            val t = LinearLayout(this@DownloadsActivity).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, dp(6), 0) }
            titulo = Ui.texto(this@DownloadsActivity, "", 15f, R.color.mp_texto, true).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }
            sub = Ui.texto(this@DownloadsActivity, "", 12.5f, R.color.mp_texto2).apply { setPadding(0, dp(2), 0, 0) }
            t.addView(titulo); t.addView(sub)
            caixa.addView(t, LinearLayout.LayoutParams(0, -2, 1f))
            seta = android.widget.ImageView(this@DownloadsActivity).apply {
                setImageResource(R.drawable.ms_expandir); imageTintList = android.content.res.ColorStateList.valueOf(cor(R.color.mp_texto2))
            }
            caixa.addView(seta, LinearLayout.LayoutParams(dp(22), dp(22)))
        }
        fun ligar(g: Linha.Grupo) {
            titulo.text = g.titulo
            sub.text = g.sub
            seta.rotation = if (g.aberto) 180f else 0f
            caixa.contentDescription = "${g.titulo}: ${g.sub}"
            caixa.setOnClickListener { abertos[g.chave] = !g.aberto; assinatura = ""; montar() }
            caixa.setOnLongClickListener { opcoesGrupo(g); true }
            // botão de opções (apagar o capítulo do celular)
            if (caixa.childCount < 4) caixa.addView(android.widget.ImageButton(this@DownloadsActivity).apply {
                setImageResource(R.drawable.ms_mais); imageTintList = android.content.res.ColorStateList.valueOf(cor(R.color.mp_texto2))
                background = android.util.TypedValue().let { tv -> theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true); getDrawable(tv.resourceId) }
                contentDescription = "Opções do capítulo"
            }, LinearLayout.LayoutParams(dp(40), dp(40)))
            caixa.getChildAt(3).setOnClickListener { opcoesGrupo(g) }
        }
    }

    private inner class CartaoAula(parent: ViewGroup) : RecyclerView.ViewHolder(LinearLayout(parent.context)) {
        val card = itemView as LinearLayout
        val img = ImageView(this@DownloadsActivity).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        val semImagem = ImageView(this@DownloadsActivity).apply {
            setImageResource(R.drawable.ms_video)
            imageTintList = android.content.res.ColorStateList.valueOf(cor(R.color.mp_texto2))
            alpha = 0.55f
        }
        val duracao = TextView(this@DownloadsActivity).apply {
            setTextColor(Color.WHITE); textSize = 11f; setTypeface(typeface, Typeface.BOLD)
            background = Ui.fundo(Color.parseColor("#B3000000"), dp(6).toFloat())
            setPadding(dp(5), dp(1), dp(5), dp(1))
        }
        val visto = LinearProgressIndicator(this@DownloadsActivity).apply {
            max = 1000
            trackThickness = dp(3)
            setIndicatorColor(cor(R.color.mp_destaque))
            trackColor = Color.parseColor("#59000000")
        }
        val veu = View(this@DownloadsActivity).apply { setBackgroundColor(Color.parseColor("#99000000")) }
        val girando = CircularProgressIndicator(this@DownloadsActivity).apply {
            max = 100
            indicatorSize = dp(34)
            trackThickness = dp(3)
            setIndicatorColor(Color.WHITE)
            trackColor = Color.parseColor("#40FFFFFF")
        }
        val pct = TextView(this@DownloadsActivity).apply { setTextColor(Color.WHITE); textSize = 10f; setTypeface(typeface, Typeface.BOLD) }
        val titulo = Ui.texto(this@DownloadsActivity, "", 15f, R.color.mp_texto, true).apply {
            maxLines = 2; ellipsize = TextUtils.TruncateAt.END
        }
        val meta = Ui.texto(this@DownloadsActivity, "", 12.5f, R.color.mp_texto2).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        val selos = LinearLayout(this@DownloadsActivity).apply { orientation = LinearLayout.HORIZONTAL }
        val obs = Ui.texto(this@DownloadsActivity, "", 12f, R.color.mp_alerta).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
        val mais = ImageButton(this@DownloadsActivity).apply {
            setImageResource(R.drawable.ms_mais)
            imageTintList = android.content.res.ColorStateList.valueOf(cor(R.color.mp_texto2))
            background = TypedValue().let { tv -> theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true); getDrawable(tv.resourceId) }
            contentDescription = "Opções"
        }
        var id = ""

        init {
            card.orientation = LinearLayout.HORIZONTAL
            card.gravity = Gravity.CENTER_VERTICAL
            card.background = Ui.cartao(this@DownloadsActivity, 18f)
            card.setPadding(dp(10), dp(10), dp(4), dp(10))
            card.isClickable = true
            card.foreground = TypedValue().let { tv -> theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true); getDrawable(tv.resourceId) }
            card.layoutParams = RecyclerView.LayoutParams(-1, -2).apply { setMargins(dp(16), dp(5), dp(16), dp(5)) }

            val mini = FrameLayout(this@DownloadsActivity).apply {
                background = Ui.fundo(cor(R.color.mp_miniatura), dp(12).toFloat())
                outlineProvider = ViewOutlineProvider.BACKGROUND
                clipToOutline = true
            }
            mini.addView(img, FrameLayout.LayoutParams(-1, -1))
            mini.addView(semImagem, FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER))
            mini.addView(veu, FrameLayout.LayoutParams(-1, -1))
            mini.addView(girando, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
            mini.addView(pct, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
            mini.addView(duracao, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, dp(6), dp(7)) })
            mini.addView(visto, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
            card.addView(mini, LinearLayout.LayoutParams(dp(128), dp(72)))

            val info = LinearLayout(this@DownloadsActivity).apply { orientation = LinearLayout.VERTICAL }
            info.addView(titulo)
            info.addView(meta, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) })
            info.addView(selos, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(6) })
            info.addView(obs, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
            card.addView(info, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(12) })
            card.addView(mais, LinearLayout.LayoutParams(dp(40), dp(40)))

            card.setOnClickListener { aoTocar(id) }
            card.setOnLongClickListener { opcoes(id); true }
            mais.setOnClickListener { opcoes(id) }
        }

        fun ligar(it: Downloads.Item) {
            id = it.id
            titulo.text = it.titulo

            val bmp = Miniaturas.obter(this@DownloadsActivity, it.id)
            img.setImageBitmap(bmp)
            semImagem.visibility = if (bmp == null) View.VISIBLE else View.GONE
            if (bmp == null && it.status == Downloads.CONCLUIDO && it.uri != null)
                Miniaturas.gerar(this@DownloadsActivity, it) { runOnUiThread { assinatura = "" } }

            duracao.text = if (it.duracaoMs > 0) tempo(it.duracaoMs) else ""
            duracao.visibility = if (it.duracaoMs > 0 && it.status == Downloads.CONCLUIDO) View.VISIBLE else View.GONE
            val fracao = if (it.duracaoMs > 0) (it.posicao * 1000 / it.duracaoMs).toInt().coerceIn(0, 1000) else 0
            visto.visibility = if (fracao > 10 && it.status == Downloads.CONCLUIDO) View.VISIBLE else View.GONE
            visto.progress = fracao

            val baixando = it.status == Downloads.BAIXANDO && !it.interrompido()
            veu.visibility = if (baixando) View.VISIBLE else View.GONE
            girando.visibility = if (baixando) View.VISIBLE else View.GONE
            pct.visibility = if (baixando && it.progresso > 0) View.VISIBLE else View.GONE
            girando.isIndeterminate = it.progresso <= 0
            if (it.progresso > 0) girando.setProgressCompat(it.progresso, false)
            pct.text = "${it.progresso}%"

            meta.setTextColor(cor(R.color.mp_texto2))
            meta.text = when {
                it.status == Downloads.CONCLUIDO -> listOfNotNull(
                    qualidade(it)?.substringBefore(" · ")?.replace("Original", "Original"),
                    tamanho(it.tamanho).takeIf { _ -> it.tamanho > 0 },
                    data(it.criado)
                ).joinToString("  ·  ")
                it.status == Downloads.FALHOU -> { meta.setTextColor(cor(R.color.mp_erro)); "Falhou — toque para ver o motivo" }
                it.interrompido() -> { meta.setTextColor(cor(R.color.mp_alerta)); "Interrompido — toque para tentar de novo" }
                it.status == Downloads.AGUARDANDO_WIFI -> "Aguardando Wi-Fi" + (if (it.progresso > 0) "  ·  ${it.progresso}% já baixado" else "")
                it.progresso > 0 -> "Baixando · ${it.progresso}%"
                else -> "Preparando…"
            }

            selos.removeAllViews()
            fun selo(t: String, c: Int, f: Int) = selos.addView(Ui.selo(this@DownloadsActivity, t, c, f),
                LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(6) })
            when {
                it.nuvem == "ok" -> selo(if (it.uri == null) "Só no pCloud" else "No pCloud", R.color.mp_ok, R.color.mp_ok_suave)
                it.nuvemParada() -> selo("Envio interrompido", R.color.mp_alerta, R.color.mp_alerta_suave)
                it.nuvem == "enviando" -> selo("Enviando ${it.nuvemProgresso}%", R.color.mp_destaque, R.color.mp_destaque_suave)
                it.nuvem == "falhou" -> selo("Falha no envio", R.color.mp_erro, R.color.mp_erro_suave)
            }
            when {
                it.vk == "ok" -> selo(if (it.uri == null && it.nuvem != "ok") "Só no VK" else "No VK", R.color.mp_ok, R.color.mp_ok_suave)
                it.vkParado() -> selo("VK: envio interrompido", R.color.mp_alerta, R.color.mp_alerta_suave)
                it.vk == "enviando" -> selo("VK ${it.vkProgresso}%", R.color.mp_destaque, R.color.mp_destaque_suave)
                it.vk == "aguardando" -> selo("VK: aguardando Wi-Fi", R.color.mp_texto2, R.color.mp_superficie2)
                it.vk == "falhou" -> selo("VK: falhou", R.color.mp_erro, R.color.mp_erro_suave)
            }
            when {
                it.ok == "ok" -> selo(if (it.uri == null && it.nuvem != "ok" && it.vk != "ok") "Só no OK.ru" else "No OK.ru", R.color.mp_ok, R.color.mp_ok_suave)
                it.okParado() -> selo("OK.ru: envio interrompido", R.color.mp_alerta, R.color.mp_alerta_suave)
                it.ok == "enviando" -> selo("OK.ru ${it.okProgresso}%", R.color.mp_destaque, R.color.mp_destaque_suave)
                it.ok == "aguardando" -> selo("OK.ru: aguardando Wi-Fi", R.color.mp_texto2, R.color.mp_superficie2)
                it.ok == "falhou" -> selo("OK.ru: falhou", R.color.mp_erro, R.color.mp_erro_suave)
            }
            if (it.status == Downloads.CONCLUIDO && it.uri != null && it.nuvem != "ok" && it.vk != "ok" && it.ok != "ok")
                selo("No celular", R.color.mp_texto2, R.color.mp_superficie2)
            selos.visibility = if (selos.childCount > 0) View.VISIBLE else View.GONE

            obs.text = it.observacao ?: ""
            obs.visibility = if (it.observacao.isNullOrBlank()) View.GONE else View.VISIBLE
        }
    }

    private fun aoTocar(id: String) {
        val it = Downloads.obter(this, id) ?: return
        when {
            it.status == Downloads.CONCLUIDO ->
                startActivity(Intent(this, OfflinePlayerActivity::class.java).putExtra("id", id))
            it.status == Downloads.FALHOU || it.interrompido() -> mostrarFalha(it)
            it.status == Downloads.AGUARDANDO_WIFI -> com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle("Esperando o Wi-Fi")
                .setMessage("${it.titulo}\n\nBaixa sozinho quando você conectar no Wi-Fi, também com o app fechado." +
                    if (it.progresso > 0) " Continua dos ${it.progresso}% já baixados." else "")
                .setPositiveButton(if (SoWifi.naWifi(this)) "Baixar agora" else "Agora pelos dados") { _, _ ->
                    if (SoWifi.naWifi(this)) SoWifi.retomar(this, deFundo = false) else SoWifi.liberarAgora(this, listOf(it))
                    assinatura = ""
                }
                .setNeutralButton("Cancelar download") { _, _ -> Miniaturas.apagar(this, id); Downloads.remover(this, id); assinatura = ""; montar() }
                .setNegativeButton("Esperar", null)
                .show()
            else -> com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle("Download em andamento")
                .setMessage("${it.titulo}\n\n${it.progresso}% concluído.")
                .setPositiveButton("Continuar baixando", null)
                .setNegativeButton("Cancelar download") { _, _ -> BaixarService.cancelar(id) }
                .show()
        }
    }

    private fun mostrarFalha(it: Downloads.Item) {
        val msg = (it.erro ?: "O app foi fechado durante o download.") +
            (it.detalhes?.let { d -> "\n\nDetalhes técnicos:\n$d" } ?: "")
        val d = com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle(it.titulo)
            .setMessage(msg)
            .setNeutralButton("Copiar detalhes") { _, _ ->
                val cm = getSystemService(ClipboardManager::class.java)
                cm.setPrimaryClip(ClipData.newPlainText("Detalhes do download", "${it.titulo}\n$msg"))
                Ui.aviso(this@DownloadsActivity, "Detalhes copiados")
            }
            .setNegativeButton("Remover") { _, _ -> Downloads.remover(this, it.id); assinatura = "" }
        val pedido = it.pedido?.let { p -> runCatching { JSONObject(p) }.getOrNull() }
        if (pedido != null) {
            d.setPositiveButton("Tentar de novo") { _, _ ->
                BaixarService.iniciar(this, pedido, it.id)
                assinatura = ""
            }
        }
        d.show().findViewById<TextView>(android.R.id.message)?.setTextIsSelectable(true)
    }

    private fun opcoes(id: String) {
        val it = Downloads.obter(this, id) ?: return
        val acoes = mutableListOf<Pair<String, () -> Unit>>()
        if (it.status == Downloads.CONCLUIDO) {
            acoes += "Assistir" to { aoTocar(id) }
            if (it.uri != null) acoes += "Abrir em outro app" to { abrirFora(it) }
            val enviando = it.nuvem == "enviando" && !it.nuvemParada()
            if (it.uri != null && it.nuvem != "ok" && !enviando) {
                acoes += "Enviar para o pCloud" to {
                    if (Pcloud.conectado(this)) { BaixarService.enviarNuvem(this, id); assinatura = "" }
                    else loginPcloud.launch(Intent(this, PcloudLoginActivity::class.java))
                }
            }
            val enviandoVk = it.vk == "enviando" && !it.vkParado()
            if (it.uri != null && it.vk != "ok" && !enviandoVk && VkEnvio.cabe(it)) {
                acoes += "Enviar para o VK" to {
                    if (VkEnvio.conectado(this)) { BaixarService.enviarVk(this, id); assinatura = "" }
                    else Ui.aviso(this, "Entre no VK Vídeo pela aba Site primeiro")
                }
            }
            val enviandoOk = it.ok == "enviando" && !it.okParado()
            if (it.uri != null && it.ok != "ok" && !enviandoOk && OkEnvio.cabe(it)) {
                acoes += "Enviar para o OK.ru" to {
                    if (OkEnvio.conectado(this)) { BaixarService.enviarOk(this, id); assinatura = "" }
                    else PainelNuvem.ok(this) { atualizarDestinos() }
                }
            }
            if (it.ok == "falhou") acoes += "Ver o erro do OK.ru" to {
                com.google.android.material.dialog.MaterialAlertDialogBuilder(this).setTitle("Envio ao OK.ru")
                    .setMessage(it.okErro ?: "Erro desconhecido").setPositiveButton("Fechar", null).show()
            }
            if (it.vk == "falhou") acoes += "Ver o erro do VK" to {
                com.google.android.material.dialog.MaterialAlertDialogBuilder(this).setTitle("Envio ao VK")
                    .setMessage(it.vkErro ?: "Erro desconhecido").setPositiveButton("Fechar", null).show()
            }
            acoes += "Ver detalhes técnicos" to { mostrarDetalhes(it) }
        }
        if (it.status == Downloads.CONCLUIDO) acoes += "Renomear" to { renomear(it) }
        acoes += "Excluir" to { confirmarExcluir(it) }
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle(it.titulo)
            .setItems(acoes.map { a -> a.first }.toTypedArray()) { _, i -> acoes[i].second() }
            .show()
    }

    private fun renomear(it: Downloads.Item) {
        val campo = android.widget.EditText(this).apply {
            setText(it.titulo)
            setSelectAllOnFocus(true)
            isSingleLine = true
        }
        val caixa = android.widget.FrameLayout(this).apply {
            setPadding(dp(20), dp(10), dp(20), 0)
            addView(campo)
        }
        val d = com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle("Renomear")
            .setView(caixa)
            .setPositiveButton("Salvar") { _, _ ->
                val novo = BaixarService.nomeSeguro(campo.text.toString())
                if (novo == it.titulo) return@setPositiveButton
                Downloads.alterar(this, it.id) { x -> x.titulo = novo }
                assinatura = ""
                val ctx = applicationContext
                Thread {
                    // arquivo no celular (mantém a extensão)
                    val uri = it.uri?.let { u -> Uri.parse(u) }
                    var ext = ".ts"
                    if (uri != null) runCatching {
                        if (uri.scheme == "file") {
                            val f = File(uri.path!!)
                            ext = "." + f.extension
                            val nf = File(f.parentFile, novo + ext)
                            if (f.renameTo(nf)) Downloads.alterar(ctx, it.id) { x -> x.uri = Uri.fromFile(nf).toString() }
                        } else {
                            contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                                ?.use { c -> if (c.moveToFirst()) c.getString(0)?.substringAfterLast('.', "")?.let { e -> if (e.isNotEmpty()) ext = ".$e" } }
                            contentResolver.update(uri, android.content.ContentValues().apply {
                                put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, novo + ext)
                            }, null, null)
                        }
                    }
                    // cópia no pCloud
                    val erroNuvem = if (it.nuvem == "ok" && it.nuvemId > 0)
                        runCatching { Pcloud.renomear(ctx, it.nuvemId, novo + ext) }.exceptionOrNull() else null
                    runOnUiThread {
                        Ui.aviso(this, if (erroNuvem == null) "Renomeado" else "Renomeado no app; no pCloud falhou: ${erroNuvem.message}")
                    }
                }.start()
            }
            .setNegativeButton("Cancelar", null)
            .create()
        d.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        d.show()
        campo.requestFocus()
    }

    private fun mostrarDetalhes(it: Downloads.Item) {
        val txt = it.detalhes ?: "Sem detalhes."
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle(it.titulo)
            .setMessage(txt)
            .setPositiveButton("Fechar", null)
            .setNeutralButton("Copiar") { _, _ ->
                getSystemService(ClipboardManager::class.java)
                    .setPrimaryClip(ClipData.newPlainText("Detalhes do download", "${it.titulo}\n$txt"))
                Ui.aviso(this@DownloadsActivity, "Detalhes copiados")
            }
            .show().findViewById<TextView>(android.R.id.message)?.setTextIsSelectable(true)
    }

    private fun abrirFora(it: Downloads.Item) {
        val u = it.uri ?: return
        if (u.startsWith("file:")) {
            Ui.aviso(this@DownloadsActivity, "Disponível só no Android 10 ou superior")
            return
        }
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(u), "video/*")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        }.onFailure { Ui.aviso(this@DownloadsActivity, "Nenhum app de vídeo encontrado") }
    }

    /** Opções de um capítulo baixado: apagar todos os vídeos dele do celular. */
    private fun opcoesGrupo(g: Linha.Grupo) {
        val noCelular = g.itens.count { it.status == Downloads.CONCLUIDO && it.uri != null }
        val paraVk = g.itens.filter { it.status == Downloads.CONCLUIDO && it.uri != null && VkEnvio.cabe(it) &&
            it.vk != "ok" && !(it.vk == "enviando" && !it.vkParado()) }
        val paraOk = g.itens.filter { it.status == Downloads.CONCLUIDO && it.uri != null && OkEnvio.cabe(it) &&
            it.ok != "ok" && !(it.ok == "enviando" && !it.okParado()) }
        val paraPcloud = g.itens.filter { it.status == Downloads.CONCLUIDO && it.uri != null &&
            it.nuvem != "ok" && !(it.nuvem == "enviando" && !it.nuvemParada()) }
        val acoes = mutableListOf<Pair<String, () -> Unit>>()
        val esperandoWifi = g.itens.filter { it.status == Downloads.AGUARDANDO_WIFI }
        if (esperandoWifi.isNotEmpty()) acoes += (if (SoWifi.naWifi(this)) "Baixar agora (${esperandoWifi.size})" else "Baixar agora pelos dados (${esperandoWifi.size})") to {
            if (SoWifi.naWifi(this)) SoWifi.retomar(this, deFundo = false) else confirmarPelosDados(esperandoWifi)
            assinatura = ""
        }
        if (paraVk.isNotEmpty()) acoes += "Enviar ao VK (${paraVk.size})" to {
            if (!VkEnvio.conectado(this)) PainelNuvem.vk(this) { atualizarDestinos() }
            else { paraVk.forEach { BaixarService.enviarVk(this, it.id) }; assinatura = ""; Ui.aviso(this, "Enviando ao VK") }
        }
        if (paraOk.isNotEmpty()) acoes += "Enviar ao OK.ru (${paraOk.size})" to {
            if (!OkEnvio.conectado(this)) PainelNuvem.ok(this) { atualizarDestinos() }
            else { paraOk.forEach { BaixarService.enviarOk(this, it.id) }; assinatura = ""; Ui.aviso(this, "Enviando ao OK.ru") }
        }
        if (paraPcloud.isNotEmpty()) acoes += "Enviar ao pCloud (${paraPcloud.size})" to {
            if (!Pcloud.conectado(this)) loginPcloud.launch(Intent(this, PcloudLoginActivity::class.java))
            else { paraPcloud.forEach { BaixarService.enviarNuvem(this, it.id) }; assinatura = ""; Ui.aviso(this, "Enviando ao pCloud") }
        }
        acoes += "Apagar o capítulo do celular" to { apagarGrupo(g, noCelular) }
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle(g.titulo)
            .setItems(acoes.map { it.first }.toTypedArray()) { _, i -> acoes[i].second() }
            .setNegativeButton("Fechar", null)
            .show()
    }

    private fun apagarGrupo(g: Linha.Grupo, noCelular: Int) {
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle("Apagar o capítulo?")
            .setMessage("Os ${g.itens.size} vídeos saem desta lista" +
                (if (noCelular > 0) " e $noCelular ${if (noCelular == 1) "arquivo é apagado" else "arquivos são apagados"} do celular" else "") +
                ". Cópias no pCloud e no VK continuam lá. A playlist volta a tocar pela internet.")
            .setPositiveButton("Apagar") { _, _ ->
                g.itens.forEach { d ->
                    if (d.status == Downloads.BAIXANDO) BaixarService.cancelar(d.id)
                    d.uri?.let { u -> apagarArquivo(u) }
                    Miniaturas.apagar(this, d.id)
                    Downloads.remover(this, d.id)
                }
                abertos.remove(g.chave)
                assinatura = ""
                montar()
                Ui.aviso(this, "Capítulo apagado do celular")
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    /** Baixar já, pelos dados, as aulas que esperavam o Wi-Fi (mostra o quanto vai usar). */
    private fun confirmarPelosDados(lista: List<Downloads.Item>) {
        if (lista.isEmpty()) return
        val estimado = lista.sumOf { d -> runCatching { JSONObject(d.pedido ?: "{}").optLong("tamanho") }.getOrDefault(0L).coerceAtLeast(0) }
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle(if (lista.size == 1) "Baixar agora pelos dados?" else "Baixar ${lista.size} aulas pelos dados?")
            .setMessage("Usa a internet do seu pacote" + (if (estimado > 0) " (cerca de ${tamanho(estimado)})" else "") +
                ". Só estas aulas; a opção \"Baixar só no Wi-Fi\" continua ligada.")
            .setPositiveButton("Baixar agora") { _, _ ->
                val n = SoWifi.liberarAgora(this, lista)
                assinatura = ""
                Ui.aviso(this, if (n == 1) "Baixando pelos dados" else "$n aulas baixando pelos dados")
            }
            .setNegativeButton("Esperar o Wi-Fi", null)
            .show()
    }

    /** Tira todos os downloads da lista e apaga os arquivos do celular (cópias na nuvem ficam). */
    private fun limparTudo() {
        val todos = Downloads.lista(this)
        if (todos.isEmpty()) { Ui.aviso(this, "Não há downloads para limpar"); return }
        val noCelular = todos.filter { it.status == Downloads.CONCLUIDO && it.uri != null }
        val bytes = noCelular.sumOf { it.tamanho.coerceAtLeast(0) }
        val baixando = todos.count { it.status == Downloads.BAIXANDO && !it.interrompido() }
        // arquivo que ainda ia para a nuvem: some antes de chegar lá
        val semEnviar = todos.count { it.uri != null && (it.vk == "enviando" || it.vk == "aguardando" || it.nuvem == "enviando" ||
            it.ok == "enviando" || it.ok == "aguardando") }
        val msg = buildString {
            append("${todos.size} ${if (todos.size == 1) "download sai" else "downloads saem"} desta lista")
            if (noCelular.isNotEmpty()) append(" e ${noCelular.size} ${if (noCelular.size == 1) "arquivo é apagado" else "arquivos são apagados"} do celular" +
                (if (bytes > 0) " (libera ${tamanho(bytes)})" else ""))
            append(".")
            if (baixando > 0) append("\n\n$baixando ${if (baixando == 1) "download em andamento é cancelado" else "downloads em andamento são cancelados"}.")
            if (semEnviar > 0) append("\n\nAtenção: $semEnviar ${if (semEnviar == 1) "vídeo ainda não terminou de ir" else "vídeos ainda não terminaram de ir"} para a nuvem (VK, OK.ru ou pCloud) e não ${if (semEnviar == 1) "vai" else "vão"} mais.")
            append("\n\nO que já está no pCloud, no VK ou no OK.ru continua lá. Não dá para desfazer.")
        }
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle("Limpar todos os downloads?")
            .setMessage(msg)
            .setPositiveButton("Limpar tudo") { _, _ ->
                var apagados = 0
                todos.forEach { d ->
                    BaixarService.cancelar(d.id)   // para download e envio que estiverem rodando
                    d.uri?.let { u -> apagarArquivo(u); apagados++ }
                    Miniaturas.apagar(this, d.id)
                    Downloads.remover(this, d.id)
                }
                Registro.info(this, "Download", "limpar tudo: ${todos.size} downloads removidos ($apagados arquivos apagados)")
                abertos.clear()
                assinatura = ""
                montar()
                Ui.aviso(this, "Downloads limpos")
            }
            .setNegativeButton("Cancelar", null)
            .show()
            .getButton(android.content.DialogInterface.BUTTON_POSITIVE)?.setTextColor(cor(R.color.mp_erro))
    }

    private fun confirmarExcluir(it: Downloads.Item) {
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle("Excluir download?")
            .setMessage(when {
                it.status != Downloads.CONCLUIDO -> it.titulo
                it.nuvem == "ok" || it.vk == "ok" || it.ok == "ok" -> "O vídeo será apagado do celular e sai desta lista. A cópia ${when { it.vk == "ok" -> "no VK"; it.ok == "ok" -> "no OK.ru"; else -> "no pCloud" }} continua lá."
                else -> "O vídeo será apagado do celular."
            })
            .setPositiveButton("Excluir") { _, _ ->
                if (it.status == Downloads.BAIXANDO) BaixarService.cancelar(it.id)
                it.uri?.let { u -> apagarArquivo(u) }
                Miniaturas.apagar(this, it.id)
                Downloads.remover(this, it.id)
                assinatura = ""
                montar()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun apagarArquivo(u: String) {
        runCatching {
            val uri = Uri.parse(u)
            if (uri.scheme == "file") File(uri.path!!).delete()
            else if (Build.VERSION.SDK_INT >= 29) contentResolver.delete(uri, null, null)
        }
    }

    private fun qualidade(it: Downloads.Item): String? =
        it.pedido?.let { p -> runCatching { JSONObject(p).optString("qualidade") }.getOrNull() }?.ifEmpty { null }?.let { q ->
            when (q) { "maxima" -> "Melhor qualidade"; "economica" -> "Econômica"; "minima" -> "Economia máxima"; else -> q }
        }

    private fun tamanho(b: Long) = when {
        b >= 1L shl 30 -> String.format(Locale("pt", "BR"), "%.1f GB", b / 1073741824.0)
        b >= 1L shl 20 -> "${b / 1048576} MB"
        else -> "${b / 1024} KB"
    }

    private fun data(t: Long) = SimpleDateFormat("dd/MM HH:mm", Locale("pt", "BR")).format(Date(t))

    private fun tempo(ms: Long): String {
        val s = ms / 1000
        val h = s / 3600
        val m = s % 3600 / 60
        val x = s % 60
        return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, x)
        else String.format(Locale.ROOT, "%d:%02d", m, x)
    }
}
