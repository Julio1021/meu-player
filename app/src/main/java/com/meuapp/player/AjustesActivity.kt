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
            imageTintList = android.content.res.ColorStateList.valueOf(cor(R.color.mp_icone))
            background = Ui.fundo(cor(R.color.mp_icone_fundo), dp(12).toFloat())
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

    // ------------------------------------------------------------ qualidade

    private fun escolherQualidade() {
        MaterialAlertDialogBuilder(this)
            .setTitle("Qualidade ao assistir")
            .setSingleChoiceItems(Qualidade.descricoes(this), Qualidade.modos.indexOf(Qualidade.modo(this))) { d, i ->
                Qualidade.definir(this, Qualidade.modos[i])
                PlaylistService.instancia?.aplicarQualidade()
                d.dismiss()
                montar()
            }
            .setNegativeButton("Fechar", null)
            .show()
    }

    private fun escolherDestinoVk() {
        val opcoes = arrayOf("Uma lista por capítulo (\"Curso · Capítulo\")", "Uma lista por curso", "Uma lista que eu escolher…")
        val chaves = arrayOf(VkEnvio.POR_CAPITULO, VkEnvio.POR_CURSO, VkEnvio.FIXA)
        MaterialAlertDialogBuilder(this)
            .setTitle("Enviar para qual lista do VK")
            .setSingleChoiceItems(opcoes, chaves.indexOf(VkEnvio.destino(this))) { d, i ->
                d.dismiss()
                if (chaves[i] == VkEnvio.FIXA) escolherListaVk() else { VkEnvio.definirDestino(this, chaves[i]); montar() }
            }
            .setNegativeButton("Fechar", null)
            .show()
    }

    /** Lê as listas da conta e deixa escolher uma (as novas aulas vão sempre para ela). */
    private fun escolherListaVk() {
        Ui.aviso(this, "Lendo suas listas do VK…")
        Thread {
            val r = runCatching {
                val dono = Vk.usuario(this)!!
                val todas = ArrayList<Pair<String, String>>()
                var off = 0
                while (off < 1000) {
                    val resp = Vk.chamar(this, "video.getAlbums", mapOf("owner_id" to dono, "count" to "100", "offset" to "$off", "need_system" to "0"))
                        .optJSONObject("response") ?: break
                    val its = resp.optJSONArray("items") ?: break
                    for (i in 0 until its.length()) its.optJSONObject(i)?.let { a -> todas += a.optLong("id").toString() to a.optString("title") }
                    off += its.length()
                    if (its.length() == 0 || off >= resp.optInt("count")) break
                }
                todas
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                r.onSuccess { todas ->
                    if (todas.isEmpty()) { Ui.aviso(this, "Nenhuma lista encontrada"); return@onSuccess }
                    MaterialAlertDialogBuilder(this)
                        .setTitle("Escolha a lista")
                        .setItems(todas.map { it.second }.toTypedArray()) { _, i ->
                            VkEnvio.definirDestino(this, VkEnvio.FIXA, todas[i]); montar()
                        }
                        .setNegativeButton("Cancelar", null)
                        .show()
                }.onFailure { Ui.aviso(this, "Não consegui ler as listas: ${it.message}") }
            }
        }.start()
    }

    private fun testarEnvioVk() {
        val espera = MaterialAlertDialogBuilder(this)
            .setTitle("Testando o envio ao VK…")
            .setMessage("Pedindo ao VK um endereço de envio e criando uma lista de teste (apagadas em seguida).")
            .setCancelable(false)
            .show()
        Thread {
            val txt = runCatching { Vk.testarEnvio(this) }.getOrElse { "Falhou: ${it.javaClass.simpleName}: ${it.message}" }
            runOnUiThread {
                espera.dismiss()
                if (isDestroyed) return@runOnUiThread
                MaterialAlertDialogBuilder(this)
                    .setTitle("Teste de envio ao VK")
                    .setMessage(txt)
                    .setPositiveButton("Copiar") { _, _ ->
                        getSystemService(android.content.ClipboardManager::class.java)
                            .setPrimaryClip(android.content.ClipData.newPlainText("Teste de envio ao VK", txt))
                        Ui.aviso(this, "Copiado")
                    }
                    .setNegativeButton("Fechar", null)
                    .show()
            }
        }.start()
    }

    private fun mostrarErros() {
        val txt = ErrosPlayer.texto(this)
        MaterialAlertDialogBuilder(this)
            .setTitle("Falhas do player")
            .setMessage(txt)
            .setPositiveButton("Copiar") { _, _ ->
                getSystemService(android.content.ClipboardManager::class.java)
                    .setPrimaryClip(android.content.ClipData.newPlainText("Falhas do player", txt))
                Ui.aviso(this, "Copiado")
            }
            .setNeutralButton("Limpar") { _, _ -> ErrosPlayer.limpar(this); montar() }
            .setNegativeButton("Fechar", null)
            .show()
    }

    /** Registro do Voltar no player do YouTube (v10.5): ver e copiar, como em "Falhas do player". */
    private fun mostrarLogFundo() {
        val txt = YtFundoLog.texto(this)
        MaterialAlertDialogBuilder(this)
            .setTitle("2º plano do YouTube")
            .setMessage(txt)
            .setPositiveButton("Copiar") { _, _ ->
                getSystemService(android.content.ClipboardManager::class.java)
                    .setPrimaryClip(android.content.ClipData.newPlainText("2º plano do YouTube", txt))
                Ui.aviso(this, "Copiado")
            }
            .setNeutralButton("Limpar") { _, _ -> YtFundoLog.limpar(this); montar() }
            .setNegativeButton("Fechar", null)
            .show()
    }

    private fun escolherPrecarga(dadosMoveis: Boolean) {
        val atual = if (dadosMoveis) Precarga.dados(this) else Precarga.wifi(this)
        MaterialAlertDialogBuilder(this)
            .setTitle(if (dadosMoveis) "Pré-carregar nos dados móveis" else "Pré-carregar no Wi-Fi")
            .setSingleChoiceItems(Precarga.descricoes, Precarga.opcoes.indexOf(atual)) { d, i ->
                Precarga.definir(this, dadosMoveis, Precarga.opcoes[i])
                PlaylistService.instancia?.atualizarPrecarga()
                d.dismiss()
                montar()
            }
            .setNegativeButton("Fechar", null)
            .show()
    }

    private fun escolherParaBaixar() {
        val niveis = arrayOf(Qualidade.MAX, Qualidade.ECO, Qualidade.MIN)
        MaterialAlertDialogBuilder(this)
            .setTitle("Qualidade ao baixar")
            .setSingleChoiceItems(arrayOf("Melhor qualidade", "Econômica — até 480p", "Economia máxima — a menor (144p)"),
                niveis.indexOf(Qualidade.paraBaixar(this))) { d, i ->
                Qualidade.definirParaBaixar(this, niveis[i])
                d.dismiss()
                montar()
            }
            .setNegativeButton("Fechar", null)
            .show()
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

        // VK Vídeo: envio automático dos downloads (como o pCloud)
        val vkSec = secao("VK Vídeo")
        val vkOk = VkEnvio.conectado(this)
        linha(vkSec, R.drawable.ms_nuvem, if (vkOk) "Conectado" else "Não conectado",
            if (vkOk) "Conta ${Vk.usuario(this)}  ·  pelo login da aba Site" else "Entre no VK Vídeo pela aba Site")
        divisor(vkSec)
        linha(vkSec, null, "Enviar downloads ao VK", "Cada aula baixada vai, privada, para uma lista sua — sempre na melhor qualidade",
            interruptor(VkEnvio.auto(this), vkOk) { VkEnvio.definir(this, auto = it); montar() })
        divisor(vkSec)
        linha(vkSec, null, "Para qual lista", when (VkEnvio.destino(this)) {
            VkEnvio.POR_CURSO -> "Uma lista por curso (criada sozinha)"
            VkEnvio.FIXA -> "Sempre em \"${VkEnvio.listaFixa(this)?.second ?: "?"}\""
            else -> "Uma lista por capítulo: \"Curso · Capítulo\" (criada sozinha)"
        }) { if (vkOk) escolherDestinoVk() else Ui.aviso(this, "Entre no VK Vídeo pela aba Site primeiro") }
        divisor(vkSec)
        linha(vkSec, null, "Só no Wi-Fi", "Nos dados móveis, espera o Wi-Fi para enviar",
            interruptor(VkEnvio.soWifi(this), vkOk) { VkEnvio.definir(this, soWifi = it) })
        divisor(vkSec)
        linha(vkSec, null, "Liberar espaço depois de enviar", "Apaga do celular; a aula toca direto do VK",
            interruptor(VkEnvio.apagar(this), vkOk) { VkEnvio.definir(this, apagar = it) })

        // Aparência
        val aparencia = secao("Aparência")
        val temaAtual = Temas.lista.firstOrNull { it.id == App.tema(this) } ?: Temas.lista.first()
        linha(aparencia, R.drawable.ms_ajustes, "Tema", temaAtual.nome + "  ·  " + temaAtual.desc,
            Temas.amostra(this, temaAtual, 26)) { escolherTema() }
        divisor(aparencia)
        val roxo = IconeApp.atual(this) == IconeApp.ROXO
        linha(aparencia, R.drawable.ms_coruja, "Ícone do app", (if (roxo) "Coruja roxa" else "Coruja dourada") + if (IconeApp.pendente(this) != null) "  ·  muda ao sair do app" else "",
            FrameLayout(this).apply {
                addView(ImageView(this@AjustesActivity).apply { setImageResource(if (roxo) R.mipmap.ic_coruja_roxa else R.mipmap.ic_coruja_dourada) },
                    FrameLayout.LayoutParams(dp(30), dp(30)))
            }) { escolherIcone() }

        // Qualidade dos vídeos das playlists
        val video = secao("Qualidade dos vídeos")
        val modo = Qualidade.modo(this)
        linha(video, R.drawable.ms_qualidade, "Ao assistir",
            if (modo == Qualidade.AUTO) "Automática  ·  máxima no Wi-Fi, ${Qualidade.nome(Qualidade.nosDados(this)).lowercase()} nos dados"
            else Qualidade.descricoes(this)[Qualidade.modos.indexOf(modo)].substringBefore(" (")) { escolherQualidade() }
        divisor(video)
        linha(video, null, "Automática nos dados móveis", Qualidade.nome(Qualidade.nosDados(this)) +
            if (Qualidade.nosDados(this) == Qualidade.MIN) "  ·  144p" else "  ·  até 480p") {
            Qualidade.escolherNosDados(this) { PlaylistService.instancia?.aplicarQualidade(); montar() }
        }
        divisor(video)
        linha(video, R.drawable.ms_avancar, "Pré-carregar no Wi-Fi", Precarga.nome(Precarga.wifi(this)) + " à frente") { escolherPrecarga(false) }
        divisor(video)
        linha(video, null, "Pré-carregar nos dados móveis", Precarga.nome(Precarga.dados(this)) + " à frente") { escolherPrecarga(true) }
        divisor(video)
        val nb = Qualidade.paraBaixar(this)
        val vkForca = VkEnvio.auto(this) && VkEnvio.conectado(this)
        linha(video, R.drawable.ms_baixar, "Ao baixar", if (vkForca) "Melhor qualidade  ·  sempre, enquanto o envio ao VK estiver ligado"
            else (if (nb == Qualidade.MAX) "Melhor qualidade" else Qualidade.nome(nb)) + "  ·  usada no botão Baixar do player") {
            if (vkForca) Ui.aviso(this, "Com o envio ao VK ligado, os downloads de cursos vêm sempre na melhor qualidade")
            else escolherParaBaixar()
        }

        // Ferramentas
        // Notificação e tela de bloqueio
        val notif = secao("Notificação e tela de bloqueio")
        linha(notif, R.drawable.ms_play, "Botões extras", ControlesNotif.nomeConjunto(this)) { escolherControles() }
        divisor(notif)
        linha(notif, null, "Anterior e próximo", "Sem eles, os botões extras ficam no lugar",
            interruptor(ControlesNotif.navegacao(this), true) { ControlesNotif.definir(this, nav = it) })

        val ferr = secao("Ferramentas")
        linha(ferr, R.drawable.ms_check_circulo, "Sincronizar concluídas com o site",
            "Estratégia Concursos: o que você conclui no app marca no site, e vice-versa",
            interruptor(SyncSite.ativo(this), true) { SyncSite.definir(this, it) })
        divisor(ferr)
        linha(ferr, R.drawable.ms_baixar, "Baixar vídeos da página aberta", "Capítulo inteiro ou só o que está carregado") {
            startActivity(Intent(this, MainActivity::class.java).putExtra("acao", "baixar")
                .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
        }
        divisor(ferr)
        val nErros = ErrosPlayer.quantos(this)
        linha(ferr, R.drawable.ms_play, "Falhas do player", if (nErros == 0) "Nenhuma registrada"
            else "$nErros registrada${if (nErros == 1) "" else "s"}  ·  toque para ver e copiar") { mostrarErros() }
        divisor(ferr)
        linha(ferr, R.drawable.ms_nuvem, "Testar envio ao VK", "Confere se dá para mandar os downloads ao VK (não envia nada)") { testarEnvioVk() }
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
        divisor(ferr)
        linha(ferr, R.drawable.ms_check_circulo, "Investigar \"aula concluída\"", "Para sincronizar o assistido com o site") {
            startActivity(Intent(this, MainActivity::class.java).putExtra("acao", "investigar_concluir")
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
        divisor(sobre)
        linha(sobre, null, "Diagnóstico do 2º plano do YouTube", "Registro do Voltar  ·  toque para ver e copiar") { mostrarLogFundo() }
    }

    private fun tamanho(b: Long) = HlsCliente.tamanhoTexto(b).ifEmpty { "0 MB" }

    /** Folha com os temas: amostra, nome, descrição e o escolhido marcado. */
    private fun escolherTema() {
        val folha = com.google.android.material.bottomsheet.BottomSheetDialog(this)
        val lista = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(6), 0, dp(20)) }
        lista.addView(Ui.texto(this, "Tema", 18f, R.color.mp_texto, true).apply { setPadding(dp(22), dp(4), dp(22), dp(8)) })
        val atual = App.tema(this)
        var grupo = ""
        Temas.lista.forEach { t ->
            // separa os temas claros dos escuros
            val g = when { t.id == App.TEMA_SISTEMA -> ""; t.claro -> "Claros"; else -> "Escuros" }
            if (g != grupo && g.isNotEmpty()) lista.addView(Ui.rotulo(this, g).apply { setPadding(dp(22), dp(14), dp(22), dp(4)) })
            grupo = g
            val l = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(22), dp(10), dp(18), dp(10))
                background = TypedValue().let { tv -> theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true); getDrawable(tv.resourceId) }
                isClickable = true
                contentDescription = "Tema ${t.nome}"
                setOnClickListener {
                    folha.dismiss()
                    if (t.id != App.tema(this@AjustesActivity)) {
                        App.definirTema(this@AjustesActivity, t.id)
                        // temas no mesmo modo (claro/escuro) não refazem a tela sozinhos
                        window.decorView.post { if (!isFinishing && !isDestroyed && !isChangingConfigurations) recreate() }
                    }
                }
            }
            l.addView(Temas.amostra(this, t, 34))
            val tx = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, dp(8), 0) }
            tx.addView(Ui.texto(this, t.nome, 15f, R.color.mp_texto, t.id == atual))
            tx.addView(Ui.texto(this, t.desc, 12.5f, R.color.mp_texto2))
            l.addView(tx, LinearLayout.LayoutParams(0, -2, 1f))
            if (t.id == atual) l.addView(ImageView(this).apply {
                setImageResource(R.drawable.ms_check); imageTintList = android.content.res.ColorStateList.valueOf(cor(R.color.mp_destaque))
            }, LinearLayout.LayoutParams(dp(22), dp(22)))
            lista.addView(l)
        }
        folha.setContentView(ScrollView(this).apply { addView(lista) })
        folha.show()
    }

    /** Conjunto de botões da notificação: os prontos ou um personalizado (dois botões). */
    private fun escolherControles() {
        val c = ControlesNotif.conjuntos
        val atual = c.indexOfFirst { it.second == ControlesNotif.extra1(this) && it.third == ControlesNotif.extra2(this) }
        val nomes = c.map { it.first } + "Personalizar…"
        MaterialAlertDialogBuilder(this)
            .setTitle("Botões extras")
            .setSingleChoiceItems(nomes.toTypedArray(), if (atual >= 0) atual else c.size) { d, i ->
                d.dismiss()
                if (i < c.size) {
                    ControlesNotif.definir(this, c[i].second, c[i].third)
                    Ui.aviso(this, "Notificação: ${c[i].first.lowercase()}")
                    recreate()
                } else personalizarControles(1)
            }
            .setNegativeButton("Fechar", null)
            .show()
    }

    private fun personalizarControles(qual: Int, primeiro: ControlesNotif.Botao? = null) {
        val opcoes = ControlesNotif.Botao.values()
        val atual = if (qual == 1) ControlesNotif.extra1(this) else ControlesNotif.extra2(this)
        MaterialAlertDialogBuilder(this)
            .setTitle(if (qual == 1) "Primeiro botão extra" else "Segundo botão extra")
            .setSingleChoiceItems(opcoes.map { it.nome }.toTypedArray(), opcoes.indexOf(atual)) { d, i ->
                d.dismiss()
                if (qual == 1) personalizarControles(2, opcoes[i])
                else {
                    ControlesNotif.definir(this, primeiro ?: ControlesNotif.extra1(this), opcoes[i])
                    Ui.aviso(this, "Botões da notificação salvos")
                    recreate()
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun escolherIcone() {
        val opcoes = listOf(IconeApp.ROXO to ("Coruja roxa" to R.mipmap.ic_coruja_roxa), IconeApp.DOURADO to ("Coruja dourada" to R.mipmap.ic_coruja_dourada))
        val folha = com.google.android.material.bottomsheet.BottomSheetDialog(this)
        val lista = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(6), 0, dp(20)) }
        lista.addView(Ui.texto(this, "Ícone do app", 18f, R.color.mp_texto, true).apply { setPadding(dp(22), dp(4), dp(22), dp(2)) })
        lista.addView(Ui.texto(this, "O ícone muda quando você sair do app. Se ele sumir da tela inicial, arraste de novo a partir da gaveta de apps.", 12.5f, R.color.mp_texto2).apply { setPadding(dp(22), 0, dp(22), dp(8)) })
        val atual = IconeApp.atual(this)
        opcoes.forEach { (n, par) ->
            val l = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(22), dp(10), dp(18), dp(10))
                background = TypedValue().let { tv -> theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true); getDrawable(tv.resourceId) }
                isClickable = true
                setOnClickListener {
                    folha.dismiss()
                    if (n != IconeApp.atual(this@AjustesActivity)) {
                        IconeApp.definir(this@AjustesActivity, n)
                        Ui.aviso(this@AjustesActivity, "Pronto: a ${par.first.lowercase()} aparece quando você sair do app")
                        window.decorView.post { if (!isFinishing && !isDestroyed) recreate() }
                    }
                }
            }
            l.addView(ImageView(this).apply { setImageResource(par.second) }, LinearLayout.LayoutParams(dp(40), dp(40)))
            l.addView(Ui.texto(this, par.first, 15f, R.color.mp_texto, n == atual).apply { setPadding(dp(14), 0, 0, 0) }, LinearLayout.LayoutParams(0, -2, 1f))
            if (n == atual) l.addView(ImageView(this).apply {
                setImageResource(R.drawable.ms_check); imageTintList = android.content.res.ColorStateList.valueOf(cor(R.color.mp_destaque))
            }, LinearLayout.LayoutParams(dp(22), dp(22)))
            lista.addView(l)
        }
        folha.setContentView(lista)
        folha.show()
    }
}
