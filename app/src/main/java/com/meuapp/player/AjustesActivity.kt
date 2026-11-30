package com.meuapp.player

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import java.io.File

/** Ajustes: pCloud, aparência, ferramentas, armazenamento e versão. */
class AjustesActivity : AppCompatActivity() {

    private lateinit var barra: BarraNavegacao
    private lateinit var rolagem: ScrollView
    private lateinit var corpo: LinearLayout

    private val loginPcloud = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == RESULT_OK) {
            if (!Pcloud.configurou(this)) Pcloud.definir(this, auto = true, apagar = false)
            montar()
            Ui.aviso(this, "pCloud conectado")
        }
    }

    private fun dp(v: Int) = Ui.dp(this, v.toFloat())
    private fun cor(id: Int) = Ui.cor(this, id)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val raiz = FrameLayout(this).apply { setBackgroundColor(cor(R.color.mp_fundo)) }
        corpo = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(18), dp(16), dp(130))
        }
        rolagem = ScrollView(this).apply {
            addView(corpo)
            setOnScrollChangeListener { _, _, y, _, oy -> barra.rolou(y - oy) }
        }
        Ui.margensDoSistema(rolagem, topo = true, baixo = false)
        raiz.addView(rolagem, FrameLayout.LayoutParams(-1, -1))
        barra = BarraNavegacao(this, raiz, R.id.nav_ajustes)
        setContentView(raiz)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_UP && ::rolagem.isInitialized &&
            !rolagem.canScrollVertically(1) && !rolagem.canScrollVertically(-1)) barra.mostrar()
        return super.dispatchTouchEvent(ev)
    }

    override fun onResume() {
        super.onResume()
        montar()
        barra.aoVoltar()
    }

    // ------------------------------------------------------------ peças

    private fun secao(titulo: String): LinearLayout {
        corpo.addView(Ui.rotulo(this, titulo).apply { setPadding(dp(6), dp(18), 0, dp(8)) })
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.cartao(this@AjustesActivity, 20f)
            setPadding(0, dp(4), 0, dp(4))
        }
        corpo.addView(c)
        return c
    }

    private fun divisor(c: LinearLayout) = c.addView(View(this).apply { setBackgroundColor(cor(R.color.mp_linha)) },
        LinearLayout.LayoutParams(-1, 1).apply { setMargins(dp(16), 0, dp(16), 0) })

    private fun linha(c: LinearLayout, icone: Int?, titulo: String, sub: String?, direita: View? = null, aoTocar: (() -> Unit)? = null) {
        val l = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(13), dp(16), dp(13))
            if (aoTocar != null) {
                isClickable = true
                background = TypedValue().let { tv -> theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true); getDrawable(tv.resourceId) }
                setOnClickListener { aoTocar() }
            }
        }
        if (icone != null) l.addView(ImageView(this).apply {
            setImageResource(icone)
            imageTintList = android.content.res.ColorStateList.valueOf(cor(R.color.mp_destaque))
            background = Ui.fundo(cor(R.color.mp_destaque_suave), dp(12).toFloat())
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }, LinearLayout.LayoutParams(dp(38), dp(38)).apply { rightMargin = dp(14) })
        val t = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        t.addView(Ui.texto(this, titulo, 15.5f, R.color.mp_texto, true))
        if (sub != null) t.addView(Ui.texto(this, sub, 13f, R.color.mp_texto2).apply { setPadding(0, dp(2), 0, 0) })
        l.addView(t, LinearLayout.LayoutParams(0, -2, 1f))
        if (direita != null) l.addView(direita, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(12) })
        c.addView(l)
    }

    private fun interruptor(marcado: Boolean, habilitado: Boolean, ao: (Boolean) -> Unit) = MaterialSwitch(this).apply {
        isChecked = marcado
        isEnabled = habilitado
        setOnCheckedChangeListener { _, v -> ao(v) }
    }

    // ------------------------------------------------------------ tela

    private fun montar() {
        corpo.removeAllViews()
        corpo.addView(Ui.texto(this, "Ajustes", 28f, R.color.mp_texto, true).apply { setPadding(dp(4), 0, 0, dp(2)) })

        // pCloud
        val nuvem = secao("pCloud")
        val conectado = Pcloud.conectado(this)
        val botao = MaterialButton(this, null, if (conectado) com.google.android.material.R.attr.materialButtonOutlinedStyle
            else com.google.android.material.R.attr.materialButtonStyle).apply {
            text = if (conectado) "Desconectar" else "Conectar"
            isAllCaps = false
            setOnClickListener {
                if (conectado) MaterialAlertDialogBuilder(this@AjustesActivity)
                    .setTitle("Desconectar o pCloud?")
                    .setMessage("Os vídeos que já estão no pCloud continuam lá.")
                    .setPositiveButton("Desconectar") { _, _ -> Pcloud.desconectar(this@AjustesActivity); montar() }
                    .setNegativeButton("Cancelar", null)
                    .show()
                else loginPcloud.launch(Intent(this@AjustesActivity, PcloudLoginActivity::class.java))
            }
        }
        linha(nuvem, R.drawable.ms_nuvem, if (conectado) "Conectado" else "Não conectado",
            if (conectado) (Pcloud.email(this) ?: "Conta do pCloud") else "Salve as aulas baixadas na pasta ${Pcloud.PASTA}", botao)
        divisor(nuvem)
        linha(nuvem, null, "Enviar automaticamente", "Toda aula baixada vai para o pCloud",
            interruptor(Pcloud.auto(this), conectado) { Pcloud.definir(this, it, Pcloud.apagar(this)) })
        divisor(nuvem)
        linha(nuvem, null, "Liberar espaço depois de enviar", "Apaga do celular; a aula toca direto do pCloud",
            interruptor(Pcloud.apagar(this), conectado) { Pcloud.definir(this, Pcloud.auto(this), it) })

        // Aparência
        val aparencia = secao("Aparência")
        val grupo = MaterialButtonToggleGroup(this).apply {
            isSingleSelection = true
            isSelectionRequired = true
        }
        val opcoes = listOf(App.TEMA_SISTEMA to "Sistema", App.TEMA_CLARO to "Lavanda", App.TEMA_ESCURO to "Escuro", App.TEMA_VIDRO to "Vidro")
        val ids = HashMap<Int, Int>()
        opcoes.forEach { (t, rot) ->
            val b = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                id = View.generateViewId(); text = rot; isAllCaps = false
            }
            ids[b.id] = t
            grupo.addView(b, LinearLayout.LayoutParams(0, -2, 1f))
            if (App.tema(this) == t) grupo.check(b.id)
        }
        grupo.addOnButtonCheckedListener { _, idB, marcado ->
            if (marcado) ids[idB]?.let { t ->
                if (t != App.tema(this)) {
                    App.definirTema(this, t)
                    // o Vidro (e a volta dele) usa o mesmo modo escuro: refaz a tela na hora
                    grupo.post { if (!isFinishing && !isDestroyed && !isChangingConfigurations) recreate() }
                }
            }
        }
        linha(aparencia, R.drawable.ms_ajustes, "Tema", "As telas do app seguem o tema escolhido")
        aparencia.addView(grupo, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(16), 0, dp(16), dp(14)) })

        // ícone do app na tela inicial
        divisor(aparencia)
        linha(aparencia, R.drawable.ms_coruja, "Ícone do app", "A tela inicial do celular pode levar alguns segundos para mudar")
        val icones = MaterialButtonToggleGroup(this).apply { isSingleSelection = true; isSelectionRequired = true }
        val idIcone = HashMap<Int, String>()
        listOf(IconeApp.ROXO to ("Roxa" to R.mipmap.ic_coruja_roxa), IconeApp.DOURADO to ("Dourada" to R.mipmap.ic_coruja_dourada)).forEach { (n, par) ->
            val b = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                id = View.generateViewId(); text = par.first; isAllCaps = false
                setIconResource(par.second); iconTint = null; iconSize = dp(28)
            }
            idIcone[b.id] = n
            icones.addView(b, LinearLayout.LayoutParams(0, dp(56), 1f))
            if (IconeApp.atual(this) == n) icones.check(b.id)
        }
        icones.addOnButtonCheckedListener { _, idB, marcado ->
            if (marcado) idIcone[idB]?.let { n ->
                if (n != IconeApp.atual(this)) {
                    IconeApp.definir(this, n)
                    Ui.aviso(this, "Ícone trocado para a coruja ${if (n == IconeApp.ROXO) "roxa" else "dourada"}")
                }
            }
        }
        aparencia.addView(icones, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(16), 0, dp(16), dp(14)) })

        // Ferramentas
        val ferr = secao("Ferramentas")
        linha(ferr, R.drawable.ms_baixar, "Baixar vídeos da página aberta", "Capítulo inteiro ou só o que está carregado") {
            startActivity(Intent(this, MainActivity::class.java).putExtra("acao", "baixar")
                .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
        }
        divisor(ferr)
        linha(ferr, R.drawable.ms_aulas, "Investigar o curso", "Relatório do índice do curso (para as playlists)") {
            startActivity(Intent(this, MainActivity::class.java).putExtra("acao", "investigar_curso")
                .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
        }
        divisor(ferr)
        linha(ferr, R.drawable.ms_video, "Investigar o vídeo da página aberta", "Relatório técnico (para diagnosticar problemas)") {
            startActivity(Intent(this, MainActivity::class.java).putExtra("acao", "investigar")
                .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
        }

        // Armazenamento
        val arm = secao("Armazenamento")
        val itens = Downloads.lista(this)
        val noCel = itens.filter { it.status == Downloads.CONCLUIDO && it.uri != null }
        linha(arm, R.drawable.ms_biblioteca, "Aulas no celular",
            "${noCel.size} ${if (noCel.size == 1) "aula" else "aulas"} · ${tamanho(noCel.sumOf { it.tamanho })}") {
            BarraNavegacao.ir(this, R.id.nav_downloads)
        }
        divisor(arm)
        val pastaMini = File(filesDir, "miniaturas")
        val miniBytes = pastaMini.listFiles()?.sumOf { it.length() } ?: 0L
        linha(arm, null, "Miniaturas", "${tamanho(miniBytes)} · são refeitas quando preciso",
            MaterialButton(this, null, androidx.appcompat.R.attr.borderlessButtonStyle).apply {
                text = "Limpar"; isAllCaps = false
                setOnClickListener { pastaMini.deleteRecursively(); montar(); Ui.aviso(this@AjustesActivity, "Miniaturas apagadas") }
            })

        // Sobre
        val sobre = secao("Sobre")
        linha(sobre, null, "Meu Player", "Versão ${versaoApp(this)}")
        divisor(sobre)
        linha(sobre, null, "Projeto no GitHub", "github.com/Julio1021/meu-player") {
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/Julio1021/meu-player"))) }
        }
    }

    private fun tamanho(b: Long) = HlsCliente.tamanhoTexto(b).ifEmpty { "0 MB" }
}
