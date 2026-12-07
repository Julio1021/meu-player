package com.meuapp.player

import android.annotation.SuppressLint
import android.graphics.Color
import android.os.Bundle
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/** Login no site oficial do pCloud; ao tocar em "Permitir", guarda o acesso e fecha. */
class PcloudLoginActivity : AppCompatActivity() {

    private var concluindo = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val raiz = FrameLayout(this).apply { setBackgroundColor(Color.WHITE) }
        ViewCompat.setOnApplyWindowInsetsListener(raiz) { v, ins ->
            val b = ins.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            ins
        }
        val web = WebView(this)
        val carregando = ProgressBar(this)
        raiz.addView(web)
        raiz.addView(carregando, FrameLayout.LayoutParams(-2, -2, android.view.Gravity.CENTER))
        setContentView(raiz)
        title = "Conectar ao pCloud"

        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val u = request?.url?.toString() ?: return false
                if (u.startsWith(Pcloud.RETORNO)) {
                    concluir(u)
                    return true
                }
                return false
            }

            // motor da página encerrado pelo Android: fecha só esta tela (sem derrubar o app)
            override fun onRenderProcessGone(view: WebView?, detail: android.webkit.RenderProcessGoneDetail?): Boolean {
                Registro.erro(applicationContext, "pCloud", "O motor da página de login foi encerrado; tela fechada")
                runCatching { (view?.parent as? android.view.ViewGroup)?.removeView(view); view?.destroy() }
                if (!isFinishing) { Toast.makeText(this@PcloudLoginActivity, "A página de login fechou. Tente de novo.", Toast.LENGTH_LONG).show(); finish() }
                return true
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                carregando.visibility = android.view.View.GONE
                if (url != null && url.startsWith(Pcloud.RETORNO)) concluir(url)
            }
        }
        web.loadUrl(Pcloud.urlLogin())
    }

    private fun concluir(link: String) {
        if (concluindo) return
        concluindo = true
        Thread {
            val erro = runCatching { Pcloud.concluirLogin(applicationContext, link) }.exceptionOrNull()
            runOnUiThread {
                if (erro == null) {
                    Toast.makeText(this, "pCloud conectado", Toast.LENGTH_SHORT).show()
                    setResult(RESULT_OK)
                } else {
                    Toast.makeText(this, erro.message ?: "Falha no login", Toast.LENGTH_LONG).show()
                }
                finish()
            }
        }.start()
    }
}
