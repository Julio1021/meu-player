package com.meuapp.player

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout

/**
 * Janela de renomear vídeo do VK, a mesma no player e na tela da playlist.
 * Número e assunto em campos separados: o número que o vídeo já tem é mantido; sem número, sugere um.
 * Avisa número repetido, mostra os que faltam na lista e se vai precisar ordenar. "Salvar e próximo"
 * segue para o vídeo de baixo sem fechar nem baixar o teclado. Se o VK recusar, o que foi digitado fica.
 *
 * [ids] e [nomesDaLista] são a lista inteira, na ordem, com os nomes completos (com o número).
 */
internal class RenomearVk(
    private val act: Activity,
    private val slug: String,
    private val chapterId: String,
    private val nomeLista: String,
    private val ids: List<String>,
    nomesDaLista: List<String>,
    /** Cada nome já trocado no VK (na linha principal). */
    private val aoRenomear: (id: String, novo: String) -> Unit,
    /** A janela fechou; quantos foram renomeados. */
    private val aoFechar: (Int) -> Unit = {},
    /** A lista foi ordenada a partir do aviso. */
    private val aoOrdenar: () -> Unit = {}
) {
    private val nomes = nomesDaLista.mapTo(ArrayList()) { NumeroVideo.limpar(it) }
    private val digitos = NumeroVideo.digitos(nomes)
    private val prefs = act.getSharedPreferences("ui", Context.MODE_PRIVATE)

    private var indice = 0
    private var partes = NumeroVideo.Partes(null, "")
    private var numeroInicial = ""
    /** Número do último vídeo por que passou com "próximo" (o seguinte continua a contagem). */
    private var ultimoNumero: Int? = null
    private val salvos = LinkedHashSet<Int>()
    private var salvando = false
    private var montando = false

    private lateinit var janela: AlertDialog
    private lateinit var detalhe: TextView
    private lateinit var campoNumero: TextInputEditText
    private lateinit var campo: TextInputEditText
    private lateinit var moldura: TextInputLayout
    private lateinit var usarPosicao: MaterialButton
    private lateinit var faixaFaltam: HorizontalScrollView
    private lateinit var linhaFaltam: LinearLayout
    private lateinit var previa: TextView
    private lateinit var alerta: TextView
    private lateinit var btProximo: MaterialButton
    private lateinit var btSalvar: MaterialButton

    private fun dp(v: Int) = Ui.dp(act, v.toFloat())
    private fun cor(id: Int) = Ui.cor(act, id)

    private fun impedimento(id: String): String? {
        val eu = Vk.usuario(act) ?: return "Entre no VK Vídeo pela aba Site primeiro."
        return if (id.removePrefix("vk-").substringBeforeLast('_') == eu) null
            else "Só dá para renomear vídeos enviados pela sua conta. Este é de outro canal."
    }

    fun abrir(i: Int) {
        if (i !in ids.indices || i !in nomes.indices) return
        impedimento(ids[i])?.let {
            MaterialAlertDialogBuilder(act).setTitle("Renomear").setMessage(it).setPositiveButton("Ok", null).show()
            return
        }
        janela = MaterialAlertDialogBuilder(act)
            .setView(montar())
            // janela mais larga: os títulos do VK são compridos
            .setBackgroundInsetStart(dp(8)).setBackgroundInsetEnd(dp(8))
            .setBackgroundInsetTop(dp(8)).setBackgroundInsetBottom(dp(8))
            .create()
        janela.setCanceledOnTouchOutside(false)   // um toque fora não joga fora o que foi digitado
        janela.setOnDismissListener { aoFechar(salvos.size); avisar() }
        val teclado = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        janela.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE or teclado)
        janela.setOnShowListener { focar() }
        carregar(i)
        janela.show()
        janela.window?.setLayout(minOf(act.resources.displayMetrics.widthPixels, dp(560)), WindowManager.LayoutParams.WRAP_CONTENT)
    }

    // ---------------------------------------------------------------- visual

    private fun montar(): View {
        // cabeçalho: nome da janela, qual vídeo da lista e fechar
        val cab = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val textos = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        textos.addView(Ui.texto(act, "Renomear vídeo", 18f, R.color.mp_texto, true))
        detalhe = Ui.texto(act, "", 12.5f, R.color.mp_texto2).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        textos.addView(detalhe)
        cab.addView(textos, LinearLayout.LayoutParams(0, -2, 1f))
        cab.addView(ImageButton(act).apply {
            setImageResource(R.drawable.ic_fechar); imageTintList = ColorStateList.valueOf(cor(R.color.mp_texto2))
            background = TypedValue().let { tv -> act.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true); act.getDrawable(tv.resourceId) }
            contentDescription = "Fechar sem salvar"
            setOnClickListener { janela.dismiss() }
        }, LinearLayout.LayoutParams(dp(44), dp(44)))

        // enquanto salva, o teclado continua aberto mas não muda os campos
        val travado = InputFilter { _, _, _, dest, ini, fim -> if (salvando) dest.subSequence(ini, fim) else null }
        campoNumero = TextInputEditText(act).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            filters = arrayOf(InputFilter.LengthFilter(4), travado)
            imeOptions = EditorInfo.IME_ACTION_NEXT
            setSelectAllOnFocus(true)
        }
        usarPosicao = MaterialButton(act, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
            isAllCaps = false; setTextColor(cor(R.color.mp_destaque)); setPadding(dp(8), 0, dp(8), 0)
            setOnClickListener { if (!salvando) porNumero(daPosicao()) }
        }
        val linhaNumero = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(TextInputLayout(act).apply { hint = "Nº"; addView(campoNumero) }, LinearLayout.LayoutParams(dp(92), -2))
            addView(usarPosicao, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(8) })
        }
        linhaFaltam = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        faixaFaltam = HorizontalScrollView(act).apply { isHorizontalScrollBarEnabled = false; addView(linhaFaltam) }
        campo = TextInputEditText(act).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            filters = arrayOf(InputFilter.LengthFilter(NumeroVideo.MAX_NOME), travado)
            imeOptions = EditorInfo.IME_ACTION_DONE
            setHorizontallyScrolling(false); maxLines = 4   // nome comprido aparece inteiro, e "Concluir" continua no teclado
            setOnEditorActionListener { _, a, _ -> if (a == EditorInfo.IME_ACTION_DONE) { salvar(false); true } else false }
        }
        moldura = TextInputLayout(act).apply { hint = "Assunto"; addView(campo) }
        previa = Ui.texto(act, "", 12.5f, R.color.mp_texto2).apply { setPadding(dp(4), dp(8), dp(4), 0); maxLines = 3; ellipsize = TextUtils.TruncateAt.END }
        alerta = Ui.texto(act, "", 13f, R.color.mp_alerta).apply {
            setPadding(dp(4), dp(6), dp(4), 0); visibility = View.GONE
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        val vigia = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun afterTextChanged(s: Editable?) { if (!montando) conferir() }
        }
        campoNumero.addTextChangedListener(vigia)
        campo.addTextChangedListener(vigia)

        val meio = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL; setPadding(0, dp(6), 0, dp(4))
            addView(linhaNumero, LinearLayout.LayoutParams(-1, -2))
            addView(faixaFaltam, LinearLayout.LayoutParams(-1, -2))
            addView(moldura, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
            addView(previa); addView(alerta)
        }
        // botões fora da rolagem: ficam sempre à vista, logo acima do teclado
        fun botao(estilo: Int, ao: () -> Unit) = MaterialButton(act, null, estilo).apply {
            isAllCaps = false; maxLines = 1; setPadding(dp(8), 0, dp(8), 0)
            androidx.core.widget.TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(this, 10, 15, 1, TypedValue.COMPLEX_UNIT_SP)
            setOnClickListener { ao() }
        }
        btProximo = botao(com.google.android.material.R.attr.materialButtonOutlinedStyle) { salvar(true) }
        btSalvar = botao(com.google.android.material.R.attr.materialButtonStyle) { salvar(false) }.apply { text = "Salvar" }
        val botoes = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(8), 0, 0)
            addView(btProximo, LinearLayout.LayoutParams(0, dp(50), 1.35f).apply { rightMargin = dp(10) })
            addView(btSalvar, LinearLayout.LayoutParams(0, dp(50), 1f))
        }
        return LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(14), dp(20), dp(12)); clipToPadding = false
            addView(cab, LinearLayout.LayoutParams(-1, -2).apply { rightMargin = -dp(10) })
            addView(ScrollView(act).apply { isVerticalFadingEdgeEnabled = true; addView(meio) }, LinearLayout.LayoutParams(-1, -2, 1f))
            addView(botoes, LinearLayout.LayoutParams(-1, -2))
        }
    }

    // ---------------------------------------------------------------- um vídeo

    private fun daPosicao() = NumeroVideo.formatar("${indice + 1}", digitos)
    private fun porNumero(n: String) { campoNumero.setText(n); campoNumero.setSelection(campoNumero.text?.length ?: 0) }

    /** O próximo vídeo da lista que dá para renomear, ou null. */
    private fun seguinte(): Int? = (indice + 1 until ids.size).firstOrNull { impedimento(ids[it]) == null }

    /** O número sugerido precisa de atenção? (já usado por outro vídeo ou fora da sequência) */
    private fun conflito() = numeroInicial.toIntOrNull()?.let {
        NumeroVideo.repetidoEm(nomes, indice, it) != null || NumeroVideo.foraDoLugar(nomes, indice, it)
    } == true

    private fun carregar(i: Int) {
        indice = i
        partes = NumeroVideo.separar(nomes[i])
        // o número do próprio vídeo; sem número, o sugerido (ou nenhum, se a pessoa costuma deixar sem)
        numeroInicial = partes.numero ?: if (prefs.getBoolean("renomear_numero", true))
            NumeroVideo.formatar("${NumeroVideo.sugerir(nomes, i, ultimoNumero)}", digitos) else ""
        montando = true
        campoNumero.setText(numeroInicial)
        campo.setText(partes.assunto)
        montando = false
        moldura.error = null
        detalhe.text = "${i + 1} de ${ids.size}  ·  muda também no VK"
        btProximo.visibility = if (seguinte() == null) View.GONE else View.VISIBLE

        // números pulados na lista: um toque preenche (só para quem está sem número certo)
        linhaFaltam.removeAllViews()
        val faltam = if (partes.numero == null || conflito()) NumeroVideo.faltando(nomes) else emptyList()
        faixaFaltam.visibility = if (faltam.isEmpty()) View.GONE else View.VISIBLE
        if (faltam.isNotEmpty()) {
            linhaFaltam.addView(Ui.texto(act, if (faltam.size == 1) "Falta na lista" else "Faltam na lista", 12.5f, R.color.mp_texto2).apply { setPadding(dp(4), 0, dp(10), 0) })
            faltam.forEach { n ->
                val txt = NumeroVideo.formatar("$n", digitos)
                linhaFaltam.addView(Chip(act).apply {
                    text = txt; contentDescription = "Usar o número $txt"
                    isCheckable = false
                    chipBackgroundColor = ColorStateList.valueOf(cor(R.color.mp_destaque_suave))
                    setTextColor(cor(R.color.mp_destaque))
                    chipStrokeWidth = 0f
                    setOnClickListener { if (!salvando) porNumero(txt) }
                }, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(8) })
            }
        }
        conferir()
    }

    /** Número a conferir: começa nele; senão, no assunto (tudo selecionado: digitar já troca). */
    private fun focar() {
        if (partes.numero == null && conflito()) { campoNumero.requestFocus(); campoNumero.selectAll() }
        else { campo.requestFocus(); campo.setSelection(0, campo.text?.length ?: 0) }
    }

    private fun numeroAgora() = NumeroVideo.formatar(campoNumero.text?.toString().orEmpty(), digitos)

    /** Número e assunto finais (um número colado na frente do assunto vale, se o campo Nº não foi mexido). */
    private fun resultado(): Pair<String, String> {
        val digitado = NumeroVideo.limpar(campo.text?.toString().orEmpty())
        val p = NumeroVideo.separar(digitado)
        val mexeuNoNumero = campoNumero.text?.toString().orEmpty() != numeroInicial
        // assunto que já começava com número ("011 - 3. Requisitos"): faz parte do assunto
        val colado = p.numero != null && NumeroVideo.separar(partes.assunto).numero == null
        return when {
            !colado -> numeroAgora() to digitado
            mexeuNoNumero && numeroAgora().isNotEmpty() -> numeroAgora() to p.assunto
            else -> NumeroVideo.formatar(p.numero!!, digitos) to p.assunto
        }
    }

    private fun conferir() {
        val (numero, assunto) = resultado()
        val novo = if (assunto.isEmpty()) "" else NumeroVideo.montar(numero, assunto)
        val mudou = novo != nomes[indice]
        if (assunto.isNotEmpty()) moldura.error = null
        previa.text = when { novo.isEmpty() -> ""; mudou -> "Vai ficar: $novo"; else -> "Nada mudou neste vídeo" }
        usarPosicao.text = "Usar a posição (${daPosicao()})"
        usarPosicao.visibility = if (numero == daPosicao()) View.INVISIBLE else View.VISIBLE
        btProximo.text = if (mudou) "Salvar e próximo" else "Próximo"
        val n = numero.toIntOrNull()
        val repetido = n?.let { NumeroVideo.repetidoEm(nomes, indice, it) }
        avisarNaJanela(when {
            repetido != null -> "O $numero já está em: ${NumeroVideo.separar(nomes[repetido]).assunto.take(70)}"
            n != null && NumeroVideo.foraDoLugar(nomes, indice, n) ->
                "Este vídeo está na posição ${indice + 1} da lista. No fim, toque em \"Ordenar lista\" para ele ir ao lugar do $numero."
            else -> null
        })
    }

    private fun avisarNaJanela(txt: String?, erro: Boolean = false) {
        alerta.setTextColor(cor(if (erro) R.color.mp_erro else R.color.mp_alerta))
        alerta.text = txt.orEmpty()
        alerta.visibility = if (txt == null) View.GONE else View.VISIBLE
        // letra grande ou tela baixa: rola até o erro aparecer
        if (erro) alerta.post { alerta.requestRectangleOnScreen(android.graphics.Rect(0, 0, alerta.width, alerta.height), false) }
    }

    // ---------------------------------------------------------------- salvar

    private fun salvar(irAoProximo: Boolean) {
        if (salvando) return
        val (numero, assunto) = resultado()
        if (assunto.isEmpty()) { moldura.error = "Digite o assunto"; campo.requestFocus(); return }
        val novo = NumeroVideo.montar(numero, assunto)
        val n = numero.toIntOrNull()
        val repetido = if (n == null || n == partes.numero?.toIntOrNull()) null else NumeroVideo.repetidoEm(nomes, indice, n)
        if (repetido == null) { gravar(n, novo, irAoProximo); return }
        MaterialAlertDialogBuilder(act)
            .setTitle("O número $numero já está em uso")
            .setMessage("Ele está em \"${nomes[repetido].take(90)}\" (posição ${repetido + 1}). Com dois vídeos de mesmo número, a ordem entre eles fica pelo nome.")
            .setPositiveButton("Corrigir") { _, _ -> campoNumero.requestFocus() }
            .setNegativeButton("Salvar assim mesmo") { _, _ -> gravar(n, novo, irAoProximo) }
            .show()
    }

    private fun gravar(numero: Int?, novo: String, irAoProximo: Boolean) {
        // lembra se a pessoa costuma pôr número (só conta quando o vídeo não tinha)
        if (partes.numero == null) prefs.edit().putBoolean("renomear_numero", numero != null).apply()
        if (novo == nomes[indice]) { ultimoNumero = numero; seguir(irAoProximo); return }
        val i = indice
        val id = ids[i]
        ocupar(true)
        Thread {
            val r = runCatching { Vk.renomear(act.applicationContext, id, novo) }
            act.runOnUiThread {
                if (act.isDestroyed) return@runOnUiThread
                ocupar(false)
                r.onSuccess {
                    nomes[i] = novo
                    salvos += i
                    ultimoNumero = numero
                    aoRenomear(id, novo)
                    if (janela.isShowing) seguir(irAoProximo) else avisar()   // fechou enquanto salvava
                }.onFailure { e ->
                    val msg = "Não consegui renomear: ${e.message ?: "erro desconhecido"}"
                    if (janela.isShowing) avisarNaJanela("$msg\nO que você digitou continua aqui.", erro = true)
                    else Ui.aviso(act, msg)
                }
            }
        }.start()
    }

    private fun seguir(irAoProximo: Boolean) {
        val prox = if (irAoProximo) seguinte() else null
        if (prox == null) janela.dismiss() else { carregar(prox); focar() }
    }

    private fun ocupar(sim: Boolean) {
        salvando = sim
        btSalvar.isEnabled = !sim; btProximo.isEnabled = !sim; usarPosicao.isEnabled = !sim
        btSalvar.text = if (sim) "Salvando…" else "Salvar"
    }

    /** Ao fechar: o que mudou e, se algum ficou fora do lugar, o atalho para ordenar. */
    private fun avisar() {
        if (salvos.isEmpty() || act.isDestroyed) return
        val fora = salvos.any { i -> NumeroVideo.valor(nomes[i])?.let { NumeroVideo.foraDoLugar(nomes, i, it) } == true }
        val album = if (fora) Vk.listaPropria(act, slug, chapterId) else null
        val msg = if (salvos.size == 1) "Renomeado: ${nomes[salvos.first()].take(if (album != null) 60 else 120)}" else "${salvos.size} vídeos renomeados"
        if (album == null) Ui.aviso(act, msg)
        else Ui.aviso(act, msg, "Ordenar lista") { PainelNuvem.confirmarOrdenacao(act, album, nomeLista.ifBlank { "esta lista" }, aoOrdenar) }
    }

    init { require(ids.size == nomes.size) { "lista de ids e nomes diferente" } }
}

/** Menu de um vídeo do VK (segurar o dedo nele), o mesmo no player e na tela da playlist. */
internal object MenuVideoVk {
    fun abrir(act: Activity, nome: String, detalhe: String, renomear: () -> Unit, consertar: () -> Unit) {
        fun dp(v: Int) = Ui.dp(act, v.toFloat())
        val folha = BottomSheetDialog(act)
        val v = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(8), dp(12), dp(8), dp(22)) }
        v.addView(Ui.texto(act, nome, 17f, R.color.mp_texto, true).apply {
            maxLines = 4; ellipsize = TextUtils.TruncateAt.END; setPadding(dp(16), dp(6), dp(16), 0)
        })
        v.addView(Ui.texto(act, detalhe, 12.5f, R.color.mp_texto2).apply { setPadding(dp(16), dp(3), dp(16), dp(8)) })
        fun linha(icone: Int, titulo: String, sub: String, f: () -> Unit) {
            val l = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(16), dp(11), dp(16), dp(11)); minimumHeight = dp(56)
                isClickable = true
                background = TypedValue().let { tv -> act.theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true); act.getDrawable(tv.resourceId) }
                setOnClickListener { folha.dismiss(); f() }
            }
            l.addView(ImageView(act).apply { setImageResource(icone); imageTintList = ColorStateList.valueOf(Ui.cor(act, R.color.mp_icone)) },
                LinearLayout.LayoutParams(dp(22), dp(22)).apply { rightMargin = dp(16) })
            l.addView(LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                addView(Ui.texto(act, titulo, 15.5f, R.color.mp_texto))
                addView(Ui.texto(act, sub, 12.5f, R.color.mp_texto2).apply { setPadding(0, dp(1), 0, 0) })
            }, LinearLayout.LayoutParams(0, -2, 1f))
            v.addView(l)
        }
        linha(R.drawable.ms_editar, "Renomear", "Número e assunto; muda também no VK", renomear)
        linha(R.drawable.ms_atualizar, "Consertar esta aula no VK", "Para aula que dá erro ao tocar: reenvia o vídeo", consertar)
        folha.setContentView(ScrollView(act).apply { addView(v) })
        folha.behavior.skipCollapsed = true
        folha.behavior.state = BottomSheetBehavior.STATE_EXPANDED   // deitado, abre inteira
        folha.show()
    }

    /**
     * A aula está com o vídeo em partes quebrado no servidor do VK. Explica o conserto (reenviar ao VK, só
     * no Wi-Fi) e põe na fila. Nada é apagado sem perguntar. [nome] = nome completo, com o número:
     * é com ele que o vídeo é reenviado.
     */
    fun consertar(act: Activity, id: String, nome: String, slug: String, chapterId: String, duracao: Int) {
        VkConserto.impedimento(act, id, slug, chapterId)?.let { motivo ->
            MaterialAlertDialogBuilder(act).setTitle("Consertar esta aula no VK").setMessage(motivo).setPositiveButton("Ok", null).show()
            return
        }
        VkConserto.obter(act, id.removePrefix("vk-"))?.let { t ->
            MaterialAlertDialogBuilder(act).setTitle("Já está sendo consertada")
                .setMessage("Agora: ${VkConserto.nomeFase(t.optString("f"))}. Acompanhe pela notificação.")
                .setPositiveButton("Ok", null).show()
            return
        }
        MaterialAlertDialogBuilder(act)
            .setTitle("Consertar esta aula no VK")
            .setMessage("O VK só refaz o vídeo em partes de uma aula quando ela é enviada de novo. O app vai:\n\n" +
                "1. Baixar o arquivo da aula na melhor qualidade\n" +
                "2. Enviar de novo ao VK (privado, mesmo nome, mesma lista)\n" +
                "3. Esperar o VK preparar e conferir se toca\n" +
                "4. Pôr na mesma posição da lista, com o progresso da aula\n\n" +
                "Baixar e enviar só acontecem no Wi-Fi: nos dados móveis, ele espera. " +
                (if (duracao > 0) "A aula tem ${Nomes.tempo(duracao)}; o gasto é o tamanho dela duas vezes (baixar e enviar). " else "O gasto é o tamanho da aula duas vezes (baixar e enviar). ") +
                "Acompanhe pela notificação.\n\nNo fim, o app pergunta se pode apagar o vídeo antigo. Antes disso, nada é apagado.")
            .setPositiveButton("Consertar") { _, _ ->
                VkConserto.pedir(act, id, nome, slug, chapterId, duracao)
                Ui.aviso(act, if (SoWifi.naWifi(act)) "Conserto começou — acompanhe pela notificação" else "Conserto na fila — começa quando o celular estiver no Wi-Fi")
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }
}
