package com.meuapp.player

import android.Manifest
import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.ContentValues
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONTokener
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.ImageButton
import android.util.TypedValue
import kotlin.math.abs
import java.io.ByteArrayInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.*
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

// Aba Site: baixar o vídeo da página (qualidades, download, Downloads do Android).
// Funções da MainActivity separadas por assunto (o estado continua na Activity).

internal fun MainActivity.baixarVideo(src: String, titulo: String) {
    pedirNotificacoes()
    val pedido = montarPedido(src, titulo)
    val ehHls = src.substringBefore('?').lowercase().endsWith(".m3u8") ||
        (!src.startsWith("http") && synchronized(m3u8Vistas) { m3u8Vistas.isNotEmpty() })
    if (!ehHls) {
        iniciarDownload(pedido)
        return
    }
    // Lê as qualidades disponíveis (e o .mp4 completo citado nos dados da aula) e deixa escolher.
    val carregando = janelaCarregando("Verificando as qualidades…", "Lendo as versões disponíveis desta aula")
    webView.evaluateJavascript("JSON.stringify((window.__mpTextos||[]).map(function(t){return t.texto;}))") { bruto ->
        val textos = runCatching {
            val arr = JSONArray(JSONTokener(bruto).nextValue() as String)
            (0 until arr.length()).map { arr.getString(it) }
        }.getOrElse { emptyList() }
        Thread {
            val cliente = HlsCliente(pedido) {}
            val qualidades = runCatching { cliente.analisar() }.getOrNull()
            val mp4s = runCatching { cliente.mp4sAcessiveis(textos, qualidades.orEmpty()) }.getOrElse { emptyList() }
            runOnUiThread { carregando.dismiss(); mostrarQualidades(pedido, qualidades, mp4s) }
        }.start()
    }
}

/** Mostra as resoluções (com tamanho real e kbps) para escolher; a melhor vem marcada com ★. */
internal fun MainActivity.mostrarQualidades(
    pedido: JSONObject, qualidades: List<HlsCliente.Variante>?, mp4s: List<HlsCliente.Mp4Testado>
) {
    if (isFinishing || isDestroyed) return
    val opcoes = mutableListOf<MainActivity.Opcao>()
    mp4s.forEachIndexed { i, m ->
        val res = if (m.altura > 0) "${m.altura}p" else if (mp4s.size == 1) "Original" else "Original ${i + 1}"
        val taxa = m.taxa()
        val rot = "$res · Original (MP4 completo) · ${HlsCliente.tamanhoTexto(m.teste.tamanho)}"
        opcoes += MainActivity.Opcao(rot, m.altura, taxa, true) { p ->
            p.put("src", m.mp4.url).put("qualidade", "$res MP4")
            p.remove("variante")
        }
    }
    qualidades.orEmpty().forEach { v ->
        val tam = HlsCliente.tamanhoTexto(v.tamanhoEstimado())
        val taxa = v.taxa()
        val rot = v.rotulo() + " · cópia em pedaços" + (if (tam.isNotEmpty()) " · ${if (v.tamanhoReal > 0) "" else "~"}$tam" else "")
        opcoes += MainActivity.Opcao(rot, v.altura, taxa, false) { p -> escolher(p, v) }
    }
    if (opcoes.isEmpty()) { iniciarDownload(pedido); return }
    if (opcoes.size == 1) { opcoes[0].aplicar(pedido); iniciarDownload(pedido); return }
    // O MP4 é o arquivo original; as versões em pedaços são cópias feitas dele.
    // Na mesma resolução, o original vem primeiro.
    val ordenadas = opcoes.sortedWith(
        compareByDescending<MainActivity.Opcao> { it.altura }.thenByDescending { it.original }.thenByDescending { it.taxa }
    )
    com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
        .setTitle("Qualidade do download")
        .setItems(ordenadas.mapIndexed { i, o -> (if (i == 0) "★ " else "") + o.rotulo }.toTypedArray()) { _, i ->
            ordenadas[i].aplicar(pedido)
            iniciarDownload(pedido)
        }
        .setNegativeButton("Cancelar", null)
        .show()
}

/** Janela com indicador de progresso, no lugar dos avisos "Verificando…". */
internal fun MainActivity.janelaCarregando(titulo: String, sub: String): androidx.appcompat.app.AlertDialog {
    val corpo = android.widget.LinearLayout(this).apply {
        orientation = android.widget.LinearLayout.VERTICAL
        setPadding(Ui.dp(context, 24f), Ui.dp(context, 8f), Ui.dp(context, 24f), Ui.dp(context, 8f))
    }
    corpo.addView(Ui.texto(this, sub, 14f, R.color.mp_texto2))
    corpo.addView(com.google.android.material.progressindicator.LinearProgressIndicator(this).apply {
        isIndeterminate = true
        trackCornerRadius = Ui.dp(context, 4f)
    }, android.widget.LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(this@janelaCarregando, 18f) })
    return com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
        .setTitle(titulo)
        .setView(corpo)
        .setCancelable(true)
        .show()
}

internal fun MainActivity.escolher(pedido: JSONObject, v: HlsCliente.Variante) {
    pedido.put("variante", v.url)
    pedido.put("audio", v.audio ?: "")
    pedido.put("qualidade", v.rotulo())
}

/** Pergunta o nome (já preenchido com o título da aula) e inicia o download. */
internal fun MainActivity.iniciarDownload(pedido: JSONObject, info: String? = null, outras: (() -> Unit)? = null) {
    val campo = android.widget.EditText(this).apply {
        setText(pedido.optString("titulo", "videoaula"))
        setSelectAllOnFocus(true)
        isSingleLine = true
        imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
    }
    val margem = (20 * resources.displayMetrics.density).toInt()
    val caixa = FrameLayout(this).apply {
        setPadding(margem, margem / 2, margem, 0)
        addView(campo)
    }
    val construtor = com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
        .setTitle("Nome do download")
        .setView(caixa)
        .setPositiveButton("Baixar") { _, _ ->
            val nome = BaixarService.nomeSeguro(campo.text.toString())
            pedido.put("titulo", nome)
            BaixarService.iniciar(this, pedido)
            Ui.aviso(this, "Download iniciado", "Ver") { abrirDownloads() }
        }
        .setNegativeButton("Cancelar", null)
    if (outras != null) construtor.setNeutralButton("Outra qualidade") { _, _ -> outras() }
    val dialogo = construtor.create()
    campo.setOnEditorActionListener { _, _, _ ->
        dialogo.getButton(AlertDialog.BUTTON_POSITIVE)?.performClick(); true
    }
    dialogo.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
    dialogo.show()
    campo.requestFocus()
}

internal fun MainActivity.baixarComDownloadManager(
    url: String, ua: String, nome: String, mime: String, pasta: String, subpasta: String = ""
) {
    try {
        val req = DownloadManager.Request(Uri.parse(url)).apply {
            setMimeType(mime)
            cookies(url)?.let { addRequestHeader("Cookie", it) }
            addRequestHeader("User-Agent", ua)
            webView.url?.let { addRequestHeader("Referer", it) }
            setTitle(nome)
            setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            if (Build.VERSION.SDK_INT >= 29) setDestinationInExternalPublicDir(pasta, subpasta + nome)
            else setDestinationInExternalFilesDir(this@baixarComDownloadManager, pasta, nome)
        }
        (getSystemService(android.content.Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(req)
        aviso("Baixando: $nome")
    } catch (e: Exception) {
        aviso("Não foi possível iniciar o download")
    }
}

internal fun MainActivity.salvarEmDownloads(nome: String, mime: String, bytes: ByteArray) {
    if (Build.VERSION.SDK_INT >= 29) {
        val cv = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, nome)
            put(MediaStore.Downloads.MIME_TYPE, mime)
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
        }
        val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv)
            ?: throw IllegalStateException("sem destino")
        contentResolver.openOutputStream(uri)!!.use { it.write(bytes) }
    } else {
        val dir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)!!
        File(dir, nome).writeBytes(bytes)
    }
}

/** Downloads disparados pelo próprio site (PDFs, materiais etc.). */
internal fun MainActivity.aoBaixarDoSite(url: String, ua: String, disposicao: String?, mime: String?) {
    val nome = URLUtil.guessFileName(url, disposicao, mime)
    if (url.startsWith("blob:") || url.startsWith("data:")) {
        val js = """
                (function(){
                  fetch(${JSONObject.quote(url)}).then(function(r){return r.blob();}).then(function(b){
                    var fr = new FileReader();
                    fr.onload = function(){
                      MeuPlayerApp.salvarArquivo(${JSONObject.quote(nome)}, b.type || ${JSONObject.quote(mime ?: "")},
                        String(fr.result).split(',')[1] || '');
                    };
                    fr.readAsDataURL(b);
                  }).catch(function(){ MeuPlayerApp.aviso('Não foi possível baixar o arquivo'); });
                })();
            """
        webView.evaluateJavascript(js, null)
        return
    }
    baixarComDownloadManager(url, ua, nome, mime ?: "application/octet-stream", Environment.DIRECTORY_DOWNLOADS)
}

/** Aba "Baixar": painel com as formas de baixar os vídeos desta página. */
fun MainActivity.acaoBaixar() {
    val folha = com.google.android.material.bottomsheet.BottomSheetDialog(this)
    val corpo = android.widget.LinearLayout(this).apply {
        orientation = android.widget.LinearLayout.VERTICAL
        setPadding(Ui.dp(context, 8f), Ui.dp(context, 4f), Ui.dp(context, 8f), Ui.dp(context, 24f))
    }
    corpo.addView(Ui.texto(this, "Baixar", 20f, R.color.mp_texto, true).apply {
        setPadding(Ui.dp(context, 16f), Ui.dp(context, 4f), 0, Ui.dp(context, 2f))
    })
    corpo.addView(Ui.texto(this, "Os vídeos são baixados no arquivo original, sem perda de qualidade.", 13f, R.color.mp_texto2).apply {
        setPadding(Ui.dp(context, 16f), 0, Ui.dp(context, 16f), Ui.dp(context, 12f))
    })
    fun opcao(icone: Int, titulo: String, sub: String, acao: () -> Unit) {
        val linha = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(Ui.dp(context, 16f), Ui.dp(context, 12f), Ui.dp(context, 16f), Ui.dp(context, 12f))
            background = TypedValue().let { tv -> theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true); getDrawable(tv.resourceId) }
            setOnClickListener { folha.dismiss(); acao() }
        }
        val ic = android.widget.ImageView(this).apply {
            setImageResource(icone)
            imageTintList = android.content.res.ColorStateList.valueOf(Ui.cor(context, R.color.mp_destaque))
            background = Ui.fundo(Ui.cor(context, R.color.mp_destaque_suave), Ui.dp(context, 14f).toFloat())
            setPadding(Ui.dp(context, 10f), Ui.dp(context, 10f), Ui.dp(context, 10f), Ui.dp(context, 10f))
        }
        linha.addView(ic, android.widget.LinearLayout.LayoutParams(Ui.dp(this, 44f), Ui.dp(this, 44f)))
        val textos = android.widget.LinearLayout(this).apply { orientation = android.widget.LinearLayout.VERTICAL }
        textos.addView(Ui.texto(this, titulo, 16f, R.color.mp_texto, true))
        textos.addView(Ui.texto(this, sub, 13f, R.color.mp_texto2))
        linha.addView(textos, android.widget.LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = Ui.dp(this@acaoBaixar, 14f) })
        corpo.addView(linha)
    }
    opcao(R.drawable.ms_biblioteca, "Capítulo inteiro", "Carrega todas as seções do capítulo e junta os vídeos") { baixarCapitulo() }
    opcao(R.drawable.ms_baixar, "Vídeos já carregados", "Só o que está aberto nesta página agora") { escolherParaJuntar() }
    opcao(R.drawable.ms_video, "Vídeo que está tocando", "Abra o vídeo e toque no botão de download do player") {
        aviso("Dê play no vídeo e toque no ícone de download no topo do player")
    }
    folha.setContentView(corpo)
    folha.show()
}
