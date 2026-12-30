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
import com.google.android.material.materialswitch.MaterialSwitch
import java.io.File

/** Ajustes: nuvem, reprodução, downloads, site, aparência e sobre (diagnóstico numa folha). */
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
        rolagem = RolagemVidro(this).apply {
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
        val c = CaixaCartao(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.cartao(this@AjustesActivity, 20f)
            setPadding(0, dp(4), 0, dp(4))
        }
        corpo.addView(c)
        return c
    }

    private fun divisor(c: LinearLayout) = c.addView(View(this).apply { background = Ui.linha(this@AjustesActivity) },
        LinearLayout.LayoutParams(-1, if (VidroProfundo.ligado) 3 else 1).apply { setMargins(dp(16), 0, dp(16), 0) })

    private fun linha(c: LinearLayout, icone: Int?, titulo: String, sub: String?, direita: View? = null,
                      tingir: Boolean = true, aoTocar: (() -> Unit)? = null) {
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
            if (tingir) {
                imageTintList = android.content.res.ColorStateList.valueOf(cor(R.color.mp_icone))
                background = Ui.rebaixo(this@AjustesActivity, cor(R.color.mp_icone_fundo), dp(12).toFloat())
                setPadding(dp(8), dp(8), dp(8), dp(8))
            } else setPadding(dp(3), dp(3), dp(3), dp(3))
        }, LinearLayout.LayoutParams(dp(38), dp(38)).apply { rightMargin = dp(14) })
        else l.addView(View(this), LinearLayout.LayoutParams(dp(38), 1).apply { rightMargin = dp(14) })
        val t = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        t.addView(Ui.texto(this, titulo, 15.5f, R.color.mp_texto, true))
        if (sub != null) t.addView(Ui.texto(this, sub, 13f, R.color.mp_texto2).apply { setPadding(0, dp(2), 0, 0) })
        l.addView(t, LinearLayout.LayoutParams(0, -2, 1f))
        if (direita != null) l.addView(direita, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(12) })
        else if (aoTocar != null) l.addView(ImageView(this).apply {
            // seta discreta: mostra que a linha abre algo
            setImageResource(R.drawable.ms_chevron)
            imageTintList = android.content.res.ColorStateList.valueOf(cor(R.color.mp_texto2))
            alpha = 0.6f
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(20), dp(20)).apply { leftMargin = dp(8) })
        c.addView(l)
    }

    private fun interruptor(marcado: Boolean, habilitado: Boolean, ao: (Boolean) -> Unit) = MaterialSwitch(this).apply {
        isChecked = marcado
        isEnabled = habilitado
        setOnCheckedChangeListener { _, v -> ao(v) }
    }

    // ------------------------------------------------------------ qualidade

    private fun escolherQualidade() {
        Janela(this)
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

    private fun testarEnvioVk() {
        val espera = Janela(this)
            .setTitle("Testando o envio ao VK…")
            .setMessage("Pedindo ao VK um endereço de envio e criando uma lista de teste (apagadas em seguida).")
            .setCancelable(false)
            .show()
        Thread {
            val txt = runCatching { Vk.testarEnvio(this) }.getOrElse { "Falhou: ${it.javaClass.simpleName}: ${it.message}" }
            runOnUiThread {
                espera.dismiss()
                if (isDestroyed) return@runOnUiThread
                Janela(this)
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

    /** O relatório único (Registro): ver, copiar, compartilhar ou limpar. */
    private fun mostrarRelatorio() {
        val espera = Janela(this).setMessage("Montando o relatório…").setCancelable(false).show()
        Thread {
            val txt = runCatching { Registro.relatorio(applicationContext) }.getOrElse { "Não consegui montar o relatório: ${it.message}" }
            runOnUiThread {
                espera.dismiss()
                if (isDestroyed) return@runOnUiThread
                val corpo = TextView(this).apply {
                    text = txt
                    setTextIsSelectable(true)
                    textSize = 11.5f
                    typeface = android.graphics.Typeface.MONOSPACE
                    setTextColor(cor(R.color.mp_texto))
                    setPadding(dp(22), dp(8), dp(22), dp(8))
                }
                Janela(this)
                    .setTitle("Relatório do app")
                    .setView(RolagemVidro(this).apply { addView(corpo) })
                    .setPositiveButton("Copiar") { _, _ ->
                        getSystemService(android.content.ClipboardManager::class.java)
                            .setPrimaryClip(android.content.ClipData.newPlainText("Relatório do Meu Player", txt))
                        Ui.aviso(this, "Relatório copiado")
                    }
                    .setNeutralButton("Compartilhar") { _, _ ->
                        runCatching {
                            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                                .putExtra(Intent.EXTRA_SUBJECT, "Relatório do Meu Player ${versaoApp(this)}")
                                .putExtra(Intent.EXTRA_TEXT, txt), "Enviar o relatório"))
                        }
                    }
                    .setNegativeButton("Limpar") { _, _ ->
                        Janela(this)
                            .setTitle("Limpar os registros?")
                            .setMessage("Apaga o registro de erros, as falhas do player e o diagnóstico do YouTube. Os downloads não são afetados.")
                            .setPositiveButton("Limpar") { _, _ -> Registro.limpar(this); Ui.aviso(this, "Registros limpos"); montar() }
                            .setNegativeButton("Cancelar", null)
                            .show()
                    }
                    .show()
            }
        }.start()
    }

    private fun mostrarErros() {
        val txt = ErrosPlayer.texto(this)
        Janela(this)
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
        Janela(this)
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
        Janela(this)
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
        Janela(this)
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

        // Nuvem: um toque abre tudo do serviço (conta, envio automático, lista, liberar espaço)
        val nuvem = secao("Nuvem")
        linha(nuvem, R.drawable.ms_nuvem, "pCloud", PainelNuvem.resumoPcloud(this)) {
            PainelNuvem.pcloud(this, { loginPcloud.launch(Intent(this, PcloudLoginActivity::class.java)) }) { montar() }
        }
        divisor(nuvem)
        linha(nuvem, R.drawable.logo_vk, "VK Vídeo", PainelNuvem.resumoVk(this), tingir = false) {
            PainelNuvem.vk(this) { montar() }
        }

        // Reprodução
        val rep = secao("Reprodução")
        val modo = Qualidade.modo(this)
        linha(rep, R.drawable.ms_qualidade, "Qualidade ao assistir",
            if (modo == Qualidade.AUTO) "Automática  ·  máxima no Wi-Fi, ${Qualidade.nome(Qualidade.nosDados(this)).lowercase()} nos dados"
            else Qualidade.descricoes(this)[Qualidade.modos.indexOf(modo)].substringBefore(" (")) { escolherQualidade() }
        if (modo == Qualidade.AUTO) {
            divisor(rep)
            linha(rep, R.drawable.ms_dados, "Nos dados móveis", Qualidade.nome(Qualidade.nosDados(this)) +
                if (Qualidade.nosDados(this) == Qualidade.MIN) "  ·  144p" else "  ·  até 480p") {
                Qualidade.escolherNosDados(this) { PlaylistService.instancia?.aplicarQualidade(); montar() }
            }
        }
        divisor(rep)
        linha(rep, R.drawable.ms_avancar, "Pré-carregar à frente",
            "${Precarga.minutos(Precarga.wifi(this))} min no Wi-Fi  ·  ${Precarga.minutos(Precarga.dados(this))} min nos dados") {
            Janela(this)
                .setTitle("Pré-carregar à frente")
                .setItems(arrayOf("No Wi-Fi  ·  ${Precarga.nome(Precarga.wifi(this))}",
                    "Nos dados móveis  ·  ${Precarga.nome(Precarga.dados(this))}")) { _, i -> escolherPrecarga(i == 1) }
                .setNegativeButton("Fechar", null)
                .show()
        }
        divisor(rep)
        val poupado = Silencio.totalMs(this)
        linha(rep, R.drawable.ms_silencio, "Pular silêncios",
            "Encurta as pausas do professor  ·  intensidade no botão de velocidade do player" +
                if (poupado >= 60_000) "\nJá poupou ${Silencio.tempo(poupado)}" else "",
            interruptor(Silencio.ligado(this), true) { Silencio.ligar(this, it) })
        divisor(rep)
        linha(rep, R.drawable.ms_play, "Botões da notificação", ControlesNotif.nomeConjunto(this) + "  ·  tela de bloqueio") { escolherControles() }
        divisor(rep)
        linha(rep, R.drawable.ms_proximo, "Anterior e próximo", "Sem eles, os botões extras ficam no lugar",
            interruptor(ControlesNotif.navegacao(this), true) { ControlesNotif.definir(this, nav = it) })
        divisor(rep)
        linha(rep, R.drawable.ms_coruja, "Coruja na troca de vídeo",
            "Corujinha animada no anel colorido da contagem de 7 s. Desligada: o anel simples de antes",
            interruptor(CorujaPref.ligada(this), true) { CorujaPref.definir(this, it) })

        // Downloads
        val baixar = secao("Downloads")
        val nb = Qualidade.paraBaixar(this)
        val vkForca = VkEnvio.auto(this) && VkEnvio.conectado(this) || OkEnvio.auto(this) && OkEnvio.conectado(this)
        linha(baixar, R.drawable.ms_baixar, "Qualidade ao baixar", if (vkForca) "Melhor qualidade  ·  sempre, enquanto o envio ao VK/OK.ru estiver ligado"
            else (if (nb == Qualidade.MAX) "Melhor qualidade" else Qualidade.nome(nb))) {
            if (vkForca) Ui.aviso(this, "Com o envio ao VK/OK.ru ligado, os downloads de cursos vêm sempre na melhor qualidade")
            else escolherParaBaixar()
        }
        divisor(baixar)
        linha(baixar, R.drawable.ms_wifi, "Baixar só no Wi-Fi", "Nos dados móveis, as aulas esperam o Wi-Fi e baixam sozinhas quando conectar (também com o app fechado)",
            interruptor(SoWifi.ligado(this), true) { SoWifi.definir(this, it) })
        divisor(baixar)
        linha(baixar, R.drawable.ms_documento, "Nome do arquivo: só número e título", "Ex.: \"001 - Princípios e Fontes\"  ·  vale para os próximos downloads",
            interruptor(BaixarCapitulo.nomeCurto(this), true) { BaixarCapitulo.definirNomeCurto(this, it) })
        divisor(baixar)
        val itens = Downloads.lista(this)
        val noCel = itens.filter { it.status == Downloads.CONCLUIDO && it.uri != null }
        linha(baixar, R.drawable.ms_biblioteca, "Aulas no celular",
            "${noCel.size} ${if (noCel.size == 1) "aula" else "aulas"}  ·  ${tamanho(noCel.sumOf { it.tamanho })}") {
            BarraNavegacao.ir(this, R.id.nav_downloads)
        }
        divisor(baixar)
        val pastaMini = File(filesDir, "miniaturas")
        val miniBytes = pastaMini.listFiles()?.sumOf { it.length() } ?: 0L
        linha(baixar, R.drawable.ms_imagem, "Miniaturas", "${tamanho(miniBytes)}  ·  são refeitas quando preciso",
            Ui.texto(this, "Limpar", 13.5f, R.color.mp_texto, true).apply {
                // botão em pílula, no mesmo tom dos ícones das linhas
                background = Ui.lamina(this@AjustesActivity, cor(R.color.mp_icone_fundo), dp(18).toFloat())
                foreground = TypedValue().let { tv -> theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true); getDrawable(tv.resourceId) }
                VidroProfundo.tocavel(this)
                setPadding(dp(16), dp(8), dp(16), dp(8))
                isClickable = true
                isEnabled = miniBytes > 0
                alpha = if (miniBytes > 0) 1f else 0.45f
                contentDescription = "Limpar as miniaturas"
                setOnClickListener { pastaMini.deleteRecursively(); montar(); Ui.aviso(this@AjustesActivity, "Miniaturas apagadas") }
            })

        // Estratégia Concursos
        val site = secao("Estratégia Concursos")
        linha(site, R.drawable.ms_check_circulo, "Sincronizar concluídas com o site",
            "O que você conclui no app marca no site, e vice-versa",
            interruptor(SyncSite.ativo(this), true) { SyncSite.definir(this, it) })
        divisor(site)
        linha(site, R.drawable.ms_baixar, "Baixar vídeos da página aberta", "Capítulo inteiro ou só o que está carregado") {
            startActivity(Intent(this, MainActivity::class.java).putExtra("acao", "baixar")
                .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
        }

        // Aparência
        val aparencia = secao("Aparência")
        val temaAtual = Temas.lista.firstOrNull { it.id == App.tema(this) } ?: Temas.lista.first()
        linha(aparencia, R.drawable.ms_ajustes, "Tema", temaAtual.nome + "  ·  " + temaAtual.desc,
            Temas.amostra(this, temaAtual, 26)) { escolherTema() }
        divisor(aparencia)
        if (VidroProfundo.ligado) {
            linha(aparencia, R.drawable.ms_luz, "A luz acompanha o celular",
                "As luzes do fundo andam um pouco quando você inclina o aparelho. Gasta um pouco mais de bateria",
                interruptor(LuzViva.ligada(this), true) { v -> LuzViva.definir(this, v) })
            divisor(aparencia)
        }
        val icone = IconeApp.atual(this)
        linha(aparencia, R.drawable.ms_coruja, "Ícone do app", IconeApp.nome(icone) + if (IconeApp.pendente(this) != null) "  ·  muda ao sair do app" else "",
            FrameLayout(this).apply {
                addView(ImageView(this@AjustesActivity).apply { setImageResource(IconeApp.imagem(icone)) },
                    FrameLayout.LayoutParams(dp(30), dp(30)))
            }) { escolherIcone() }

        divisor(aparencia)
        linha(aparencia, R.drawable.ms_playlist, "Mostrar a barra de baixo",
            if (MenuLateral.barraDeBaixo(this)) "Nas abas principais (some ao rolar). A alça na borda esquerda fica em todas as telas"
            else "Desligada: só a alça na borda esquerda, em todas as telas",
            interruptor(MenuLateral.barraDeBaixo(this), true) { v ->
                MenuLateral.definirBarra(this, v)
                barra.aoVoltar()          // aplica nesta tela na hora
                corpo.post { montar() }
            })

        divisor(aparencia)
        linha(aparencia, R.drawable.ms_playlist, "Alça mais visível",
            "Alça do menu (borda esquerda) mais larga e com uma setinha, para achar fácil em qualquer site",
            interruptor(MenuLateral.alcaGrande(this), true) { v ->
                MenuLateral.definirAlcaGrande(this, v)
                barra.aplicarVisualAlca()  // aplica nesta tela na hora (nas outras, ao voltar a elas)
            })

        // Sobre
        val sobre = secao("Sobre")
        linha(sobre, R.drawable.ms_info, "Meu Player", "Versão ${versaoApp(this)}")
        divisor(sobre)
        linha(sobre, R.drawable.ms_check_circulo, "Saúde dos sites", Saude.resumo(this)) {
            startActivity(Intent(this, SaudeActivity::class.java))
        }
        divisor(sobre)
        val nErros = Registro.errosRecentes(this)
        linha(sobre, R.drawable.ms_video, "Diagnóstico",
            (if (nErros == 0) "Nenhum erro nas últimas 24 h" else "$nErros erro${if (nErros == 1) "" else "s"} nas últimas 24 h") + "  ·  relatório e testes") {
            diagnostico()
        }
        divisor(sobre)
        linha(sobre, R.drawable.ms_abrir_fora, "Projeto no GitHub", "github.com/Julio1021/meu-player") {
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/Julio1021/meu-player"))) }
        }
        // ao abrir a tela, as seções entram em cascata (só a primeira vez; mudar um ajuste não anima)
        if (!animouEntrada) { animouEntrada = true; Ui.entrada(corpo, desde = 1) }
    }

    private var animouEntrada = false

    /** Ferramentas de diagnóstico juntas numa folha (usadas só para investigar problemas). */
    private fun diagnostico() {
        val folha = Folha(this)
        val c = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(6), 0, dp(20)) }
        c.addView(Ui.texto(this, "Diagnóstico", 18f, R.color.mp_texto, true).apply { setPadding(dp(22), dp(4), dp(22), dp(2)) })
        c.addView(Ui.texto(this, "Relatórios para investigar problemas. Toque, veja e copie.", 12.5f, R.color.mp_texto2)
            .apply { setPadding(dp(22), 0, dp(22), dp(6)) })
        fun abrir(acao: String) {
            folha.dismiss()
            startActivity(Intent(this, MainActivity::class.java).putExtra("acao", acao).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
        }
        linha(c, R.drawable.ms_copiar, "Relatório completo", "Tudo num texto só, sem senhas: copie e me envie quando algo der errado") {
            folha.dismiss(); mostrarRelatorio()
        }
        val nErros = ErrosPlayer.quantos(this)
        linha(c, R.drawable.ms_play, "Falhas do player", if (nErros == 0) "Nenhuma registrada"
            else "$nErros registrada${if (nErros == 1) "" else "s"}") { folha.dismiss(); mostrarErros() }
        linha(c, R.drawable.ms_youtube, "2º plano do YouTube", "Registro do Voltar no player do YouTube") { folha.dismiss(); mostrarLogFundo() }
        linha(c, R.drawable.logo_vk, "Testar envio ao VK", "Confere se dá para mandar ao VK (não envia nada)", tingir = false) { folha.dismiss(); testarEnvioVk() }
        linha(c, R.drawable.ms_aulas, "Investigar o curso", "Relatório do índice do curso (para as playlists)") { abrir("investigar_curso") }
        linha(c, R.drawable.ms_video, "Investigar o vídeo da página aberta", "Relatório técnico do player do site") { abrir("investigar") }
        linha(c, R.drawable.ms_check_circulo, "Investigar \"aula concluída\"", "Para sincronizar o assistido com o site") { abrir("investigar_concluir") }
        folha.setOnDismissListener { if (!isDestroyed) montar() }
        folha.setContentView(ScrollView(this).apply { addView(c) })
        folha.show()
    }

    private fun tamanho(b: Long) = HlsCliente.tamanhoTexto(b).ifEmpty { "0 MB" }

    /** Folha com os temas: amostra, nome, descrição e o escolhido marcado. */
    private fun escolherTema() {
        val folha = Folha(this)
        val lista = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(6), 0, dp(20)) }
        lista.addView(Ui.texto(this, "Tema", 18f, R.color.mp_texto, true).apply { setPadding(dp(22), dp(4), dp(22), dp(8)) })
        val atual = App.tema(this)
        var grupo = ""
        Temas.lista.forEach { t ->
            // separa os temas claros dos escuros
            val g = when {
                t.id == App.TEMA_SISTEMA -> ""
                t.id == App.TEMA_CORUJA || t.id == App.TEMA_CORUJA_PRATA || t.id == App.TEMA_CORUJA_VERDE -> "Da coruja"
                t.claro -> "Claros"; else -> "Escuros"
            }
            if (g != grupo && g.isNotEmpty()) lista.addView(Ui.rotulo(this, g).apply { setPadding(dp(22), dp(14), dp(22), dp(4)) })
            grupo = g
            val l = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(22), dp(12), dp(18), dp(12))
                // o tema escolhido fica marcado com o destaque do tema, não só com o ✓
                if (t.id == atual) {
                    background = if (VidroProfundo.ligado) LinhaAcesa(resources.displayMetrics.density, 0f, 16f)
                        else Ui.fundo(Ui.corAtivo(this@AjustesActivity), dp(14).toFloat())
                    foreground = TypedValue().let { tv -> theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true); getDrawable(tv.resourceId) }
                } else {
                    background = TypedValue().let { tv -> theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true); getDrawable(tv.resourceId) }
                }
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
            lista.addView(l, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(10), dp(2), dp(10), dp(2)) })
        }
        folha.setContentView(ScrollView(this).apply { addView(lista) })
        folha.show()
    }

    /** Conjunto de botões da notificação: os prontos ou um personalizado (dois botões). */
    private fun escolherControles() {
        val c = ControlesNotif.conjuntos
        val atual = c.indexOfFirst { it.second == ControlesNotif.extra1(this) && it.third == ControlesNotif.extra2(this) }
        val nomes = c.map { it.first } + "Personalizar…"
        Janela(this)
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
        Janela(this)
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
        val opcoes = IconeApp.TODOS.map { it to (IconeApp.nome(it) to IconeApp.imagem(it)) }
        val folha = Folha(this)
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
                        Ui.aviso(this@AjustesActivity, "Pronto: o ícone novo aparece quando você sair do app")
                        window.decorView.post { if (!isFinishing && !isDestroyed) recreate() }
                    }
                }
            }
            l.addView(ImageView(this).apply {
                setImageResource(par.second)
                // recortado em círculo, como na tela inicial
                outlineProvider = object : android.view.ViewOutlineProvider() {
                    override fun getOutline(v: View, o: android.graphics.Outline) { o.setOval(0, 0, v.width, v.height) }
                }
                clipToOutline = true
            }, LinearLayout.LayoutParams(dp(44), dp(44)))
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
