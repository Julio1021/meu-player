package com.meuapp.player

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Lista dos vídeos baixados, com andamento, falhas (com detalhes) e reprodução offline. */
class DownloadsActivity : AppCompatActivity() {

    private lateinit var lista: LinearLayout
    private val handler = Handler(Looper.getMainLooper())
    private var assinatura = ""
    private val atualizar = object : Runnable {
        override fun run() {
            montar()
            handler.postDelayed(this, 1000)
        }
    }

    private fun dp(v: Int) = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics
    ).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.parseColor("#161616")

        val raiz = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#101010"))
        }
        ViewCompat.setOnApplyWindowInsetsListener(raiz) { v, ins ->
            val b = ins.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            ins
        }

        val topo = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#161616"))
            setPadding(dp(4), dp(4), dp(16), dp(4))
        }
        topo.addView(ImageButton(this).apply {
            setImageResource(R.drawable.ic_voltar)
            setBackgroundColor(Color.TRANSPARENT)
            contentDescription = "Voltar"
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        topo.addView(TextView(this).apply {
            text = "Meus downloads"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(8), 0, 0, 0)
        })
        raiz.addView(topo, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        lista = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        raiz.addView(ScrollView(this).apply { addView(lista) }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        setContentView(raiz)
    }

    override fun onResume() {
        super.onResume()
        assinatura = ""
        handler.post(atualizar)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(atualizar)
    }

    private fun montar() {
        val itens = Downloads.lista(this)
        // Só redesenha se algo mudou (evita piscar).
        val nova = itens.joinToString { "${it.id}${it.status}${it.progresso}${it.interrompido()}" }
        if (nova == assinatura) return
        assinatura = nova
        lista.removeAllViews()

        if (itens.isEmpty()) {
            lista.addView(TextView(this).apply {
                text = "Nenhum download ainda.\n\nAbra uma aula, dê play e toque no botão de download (seta para baixo) no topo do player."
                setTextColor(Color.parseColor("#9E9E9E"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                gravity = Gravity.CENTER
                setPadding(dp(32), dp(80), dp(32), dp(32))
            })
            return
        }
        itens.forEach { lista.addView(linha(it)) }
    }

    private fun linha(it: Downloads.Item): View {
        val caixa = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            isClickable = true
            background = GradientDrawable().apply { setColor(Color.parseColor("#101010")) }
            foreground = obterRipple()
        }
        caixa.addView(TextView(this).apply {
            text = it.titulo
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })
        val (txt, cor) = when {
            it.status == Downloads.CONCLUIDO ->
                "Concluído · " + (qualidade(it)?.let { q -> "$q · " } ?: "") +
                    "${tamanho(it.tamanho)} · ${data(it.criado)}" to "#81C784"
            it.status == Downloads.FALHOU ->
                "Falhou — toque para ver o motivo" to "#E57373"
            it.interrompido() ->
                "Interrompido — toque para tentar de novo" to "#FFB74D"
            else -> (if (it.progresso > 0) "Baixando… ${it.progresso}%" else "Preparando…") to "#64B5F6"
        }
        caixa.addView(TextView(this).apply {
            text = txt
            setTextColor(Color.parseColor(cor))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(0, dp(4), 0, 0)
        })
        if (it.status == Downloads.BAIXANDO && !it.interrompido()) {
            caixa.addView(ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100
                progress = it.progresso
                isIndeterminate = it.progresso <= 0
            }, LinearLayout.LayoutParams(MATCH_PARENT, dp(10)).apply { topMargin = dp(8) })
        }
        if (it.status == Downloads.CONCLUIDO && it.posicao > 5000) {
            caixa.addView(TextView(this).apply {
                text = "Parou em ${tempo(it.posicao)}"
                setTextColor(Color.parseColor("#9E9E9E"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            })
        }

        val id = it.id
        caixa.setOnClickListener { aoTocar(id) }
        caixa.setOnLongClickListener { opcoes(id); true }

        val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        wrap.addView(caixa)
        wrap.addView(View(this).apply { setBackgroundColor(Color.parseColor("#262626")) },
            LinearLayout.LayoutParams(MATCH_PARENT, 1))
        return wrap
    }

    private fun obterRipple() = TypedValue().let {
        theme.resolveAttribute(android.R.attr.selectableItemBackground, it, true)
        getDrawable(it.resourceId)
    }

    private fun aoTocar(id: String) {
        val it = Downloads.obter(this, id) ?: return
        when {
            it.status == Downloads.CONCLUIDO ->
                startActivity(Intent(this, OfflinePlayerActivity::class.java).putExtra("id", id))
            it.status == Downloads.FALHOU || it.interrompido() -> mostrarFalha(it)
            else -> AlertDialog.Builder(this)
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
        val d = AlertDialog.Builder(this)
            .setTitle(it.titulo)
            .setMessage(msg)
            .setNeutralButton("Copiar detalhes") { _, _ ->
                val cm = getSystemService(ClipboardManager::class.java)
                cm.setPrimaryClip(ClipData.newPlainText("Detalhes do download", "${it.titulo}\n$msg"))
                Toast.makeText(this, "Detalhes copiados", Toast.LENGTH_SHORT).show()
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
            acoes += "Abrir em outro app" to { abrirFora(it) }
            acoes += "Ver detalhes técnicos" to { mostrarDetalhes(it) }
        }
        acoes += "Excluir" to { confirmarExcluir(it) }
        AlertDialog.Builder(this)
            .setTitle(it.titulo)
            .setItems(acoes.map { a -> a.first }.toTypedArray()) { _, i -> acoes[i].second() }
            .show()
    }

    private fun mostrarDetalhes(it: Downloads.Item) {
        val txt = it.detalhes ?: "Sem detalhes."
        AlertDialog.Builder(this)
            .setTitle(it.titulo)
            .setMessage(txt)
            .setPositiveButton("Fechar", null)
            .setNeutralButton("Copiar") { _, _ ->
                getSystemService(ClipboardManager::class.java)
                    .setPrimaryClip(ClipData.newPlainText("Detalhes do download", "${it.titulo}\n$txt"))
                Toast.makeText(this, "Detalhes copiados", Toast.LENGTH_SHORT).show()
            }
            .show().findViewById<TextView>(android.R.id.message)?.setTextIsSelectable(true)
    }

    private fun abrirFora(it: Downloads.Item) {
        val u = it.uri ?: return
        if (u.startsWith("file:")) {
            Toast.makeText(this, "Disponível só no Android 10 ou superior", Toast.LENGTH_SHORT).show()
            return
        }
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(u), "video/*")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        }.onFailure { Toast.makeText(this, "Nenhum app de vídeo encontrado", Toast.LENGTH_SHORT).show() }
    }

    private fun confirmarExcluir(it: Downloads.Item) {
        AlertDialog.Builder(this)
            .setTitle("Excluir download?")
            .setMessage(if (it.status == Downloads.CONCLUIDO) "O vídeo será apagado do celular." else it.titulo)
            .setPositiveButton("Excluir") { _, _ ->
                if (it.status == Downloads.BAIXANDO) BaixarService.cancelar(it.id)
                it.uri?.let { u -> apagarArquivo(u) }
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
        it.pedido?.let { p -> runCatching { JSONObject(p).optString("qualidade") }.getOrNull() }?.ifEmpty { null }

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
