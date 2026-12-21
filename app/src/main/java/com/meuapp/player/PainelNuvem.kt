package com.meuapp.player

import android.app.Activity
import android.content.res.ColorStateList
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch

/**
 * Folhas de ajuste do pCloud e do VK, usadas em Downloads e em Ajustes:
 * conta, envio automático, para onde vai e liberar espaço — tudo num lugar só.
 */
object PainelNuvem {

    private fun dp(a: Activity, v: Int) = Ui.dp(a, v.toFloat())

    /** Folha com cabeçalho (logo/ícone + nome + conta) e linhas; [aoFechar] é chamado ao sair. */
    private fun folha(a: Activity, icone: Int, tingir: Boolean, nome: String, conta: String,
                      aoFechar: () -> Unit, montar: (BottomSheetDialog, LinearLayout) -> Unit) {
        val f = BottomSheetDialog(a)
        val lista = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(a, 6), 0, dp(a, 22)) }
        val cab = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(a, 22), dp(a, 6), dp(a, 22), dp(a, 10))
        }
        cab.addView(ImageView(a).apply {
            setImageResource(icone)
            if (tingir) imageTintList = ColorStateList.valueOf(Ui.cor(a, R.color.mp_destaque))
        }, LinearLayout.LayoutParams(dp(a, 34), dp(a, 34)))
        val t = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(a, 14), 0, 0, 0) }
        t.addView(Ui.texto(a, nome, 19f, R.color.mp_texto, true))
        t.addView(Ui.texto(a, conta, 13f, R.color.mp_texto2))
        cab.addView(t, LinearLayout.LayoutParams(0, -2, 1f))
        lista.addView(cab)
        montar(f, lista)
        f.setContentView(ScrollView(a).apply { addView(lista) })
        f.setOnDismissListener { aoFechar() }
        f.show()
    }

    private fun linha(a: Activity, c: LinearLayout, titulo: String, sub: String?, direita: View? = null, aoTocar: (() -> Unit)? = null) {
        val l = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(a, 22), dp(a, 12), dp(a, 18), dp(a, 12))
            if (aoTocar != null) {
                isClickable = true
                background = TypedValue().let { tv -> a.theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true); a.getDrawable(tv.resourceId) }
                setOnClickListener { aoTocar() }
            }
        }
        val t = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        t.addView(Ui.texto(a, titulo, 15.5f, R.color.mp_texto, true))
        if (sub != null) t.addView(Ui.texto(a, sub, 13f, R.color.mp_texto2).apply { setPadding(0, dp(a, 2), 0, 0) })
        l.addView(t, LinearLayout.LayoutParams(0, -2, 1f))
        if (direita != null) l.addView(direita, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(a, 12) })
        else if (aoTocar != null) l.addView(ImageView(a).apply {
            setImageResource(R.drawable.ms_chevron)
            imageTintList = ColorStateList.valueOf(Ui.cor(a, R.color.mp_texto2))
        }, LinearLayout.LayoutParams(dp(a, 20), dp(a, 20)).apply { leftMargin = dp(a, 12) })
        c.addView(l)
    }

    private fun interruptor(a: Activity, marcado: Boolean, habilitado: Boolean, ao: (Boolean) -> Unit) = MaterialSwitch(a).apply {
        isChecked = marcado
        isEnabled = habilitado
        setOnCheckedChangeListener { _, v -> ao(v) }
    }

    private fun botao(a: Activity, texto: String, cheio: Boolean, ao: () -> Unit) = MaterialButton(a, null,
        if (cheio) com.google.android.material.R.attr.materialButtonStyle
        else com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
        text = texto; isAllCaps = false
        setOnClickListener { ao() }
    }

    // ------------------------------------------------------------ resumos (para chips e linhas)

    fun resumoPcloud(a: Activity): String = when {
        !Pcloud.conectado(a) -> "Não conectado"
        Pcloud.auto(a) -> "Envio automático" + if (Pcloud.apagar(a)) " · libera espaço" else ""
        else -> "Conectado · envio manual"
    }

    fun resumoVk(a: Activity): String = when {
        !VkEnvio.conectado(a) -> "Não conectado"
        VkEnvio.auto(a) -> "Envio automático" + (if (VkEnvio.soWifi(a)) " · só Wi-Fi" else "") + if (VkEnvio.apagar(a)) " · libera espaço" else ""
        else -> "Conectado · envio manual"
    }

    // ------------------------------------------------------------ pCloud

    fun pcloud(a: Activity, conectar: () -> Unit, aoMudar: () -> Unit) {
        val ok = Pcloud.conectado(a)
        folha(a, R.drawable.ms_nuvem, true, "pCloud",
            if (ok) (Pcloud.email(a) ?: "Conectado") else "Não conectado", aoMudar) { f, c ->
            if (!ok) {
                c.addView(Ui.texto(a, "Conecte sua conta para guardar as aulas baixadas na pasta \"${Pcloud.PASTA}\". " +
                    "O login é no site oficial do pCloud; sua senha não passa pelo app.", 13.5f, R.color.mp_texto2)
                    .apply { setPadding(dp(a, 22), 0, dp(a, 22), dp(a, 12)) })
                c.addView(botao(a, "Conectar o pCloud", true) { f.dismiss(); conectar() },
                    LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(a, 22), 0, dp(a, 22), 0) })
                return@folha
            }
            linha(a, c, "Enviar automaticamente", "Toda aula baixada vai para o pCloud",
                interruptor(a, Pcloud.auto(a), true) { Pcloud.definir(a, it, Pcloud.apagar(a)) })
            linha(a, c, "Liberar espaço depois de enviar", "Apaga do celular; a aula toca direto do pCloud",
                interruptor(a, Pcloud.apagar(a), true) { Pcloud.definir(a, Pcloud.auto(a), it) })
            // conversão de vídeo (qualidade menor nas pastas do pCloud): pede o login do site uma vez
            val conv = Pcloud.temChaveSite(a)
            linha(a, c, "Qualidade menor nas aulas", if (conv) "Liberada: o pCloud converte os vídeos (gasta menos internet)"
                else "Toque para entrar uma vez no site do pCloud e liberar") {
                f.dismiss()
                a.startActivity(android.content.Intent(a, PcloudLoginActivity::class.java).putExtra("site", true))
            }
            linha(a, c, "Desconectar", "Os vídeos que já estão no pCloud continuam lá") {
                MaterialAlertDialogBuilder(a)
                    .setTitle("Desconectar o pCloud?")
                    .setMessage("Os vídeos que já estão no pCloud continuam lá.")
                    .setPositiveButton("Desconectar") { _, _ -> Pcloud.desconectar(a); f.dismiss() }
                    .setNegativeButton("Cancelar", null)
                    .show()
            }
        }
    }

    // ------------------------------------------------------------ OK.ru

    fun resumoOk(a: Activity): String = when {
        !OkEnvio.conectado(a) -> "Não conectado"
        OkEnvio.auto(a) -> "Envio automático" + (if (OkEnvio.soWifi(a)) " · só Wi-Fi" else "") + if (OkEnvio.apagar(a)) " · libera espaço" else ""
        else -> "Conectado · envio manual"
    }

    fun ok(a: Activity, aoMudar: () -> Unit) {
        val con = OkEnvio.conectado(a)
        folha(a, R.drawable.logo_ok, false, "OK.ru",
            if (con) "Conta ${Ok.usuario(a)}  ·  pelo login da aba Site" else "Não conectado", aoMudar) { f, c ->
            if (!con) {
                c.addView(Ui.texto(a, "Entre no OK.ru pela aba Site e abra a página de vídeos (Vídeo › Meus vídeos). " +
                    "Depois, seus álbuns aparecem nas Playlists e as aulas baixadas podem ir para eles.", 13.5f, R.color.mp_texto2)
                    .apply { setPadding(dp(a, 22), 0, dp(a, 22), dp(a, 12)) })
                c.addView(botao(a, "Abrir a aba Site", true) { f.dismiss(); BarraNavegacao.ir(a, R.id.nav_aulas) },
                    LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(a, 22), 0, dp(a, 22), 0) })
                return@folha
            }
            lateinit var destino: android.widget.TextView
            linha(a, c, "Enviar automaticamente", "Toda aula baixada vai para o OK.ru — sempre na melhor qualidade",
                interruptor(a, OkEnvio.auto(a), true) { OkEnvio.definir(a, auto = it) })
            linha(a, c, "Para qual álbum", textoDestinoOk(a)) { escolherDestinoOk(a) { destino.text = textoDestinoOk(a) } }
            destino = ((c.getChildAt(c.childCount - 1) as LinearLayout).getChildAt(0) as LinearLayout).getChildAt(1) as android.widget.TextView
            linha(a, c, "Só no Wi-Fi", "Nos dados móveis, espera o Wi-Fi para enviar",
                interruptor(a, OkEnvio.soWifi(a), true) { OkEnvio.definir(a, soWifi = it) })
            linha(a, c, "Liberar espaço depois de enviar", "Apaga do celular quando todos os destinos ligados já receberam",
                interruptor(a, OkEnvio.apagar(a), true) { OkEnvio.definir(a, apagar = it) })
            c.addView(Ui.texto(a, "Os vídeos entram sem publicar (só você vê, na sua conta) e com o nome da aula. " +
                "O OK.ru não deixa o app criar álbuns: crie no site o álbum com o nome do curso ou do capítulo, " +
                "ou escolha um álbum fixo acima.", 12.5f, R.color.mp_texto2)
                .apply { setPadding(dp(a, 22), dp(a, 4), dp(a, 22), 0) })
        }
    }

    private fun textoDestinoOk(a: Activity): String {
        val fixo = OkEnvio.albumFixo(a)?.second
        return when (OkEnvio.destino(a)) {
            OkEnvio.FIXO -> "Sempre em \"${fixo ?: "?"}\""
            else -> "O álbum com o nome do capítulo ou do curso" + (fixo?.let { "; senão \"$it\"" } ?: "; senão só em Meus vídeos")
        }
    }

    private fun escolherDestinoOk(a: Activity, pronto: () -> Unit) {
        val opcoes = arrayOf("O álbum com o nome do capítulo ou do curso (se existir)", "Sempre um álbum que eu escolher…")
        val chaves = arrayOf(OkEnvio.POR_NOME, OkEnvio.FIXO)
        MaterialAlertDialogBuilder(a)
            .setTitle("Enviar para qual álbum do OK.ru")
            .setSingleChoiceItems(opcoes, chaves.indexOf(OkEnvio.destino(a))) { d, i ->
                d.dismiss()
                // nos dois casos dá para escolher o álbum fixo (no primeiro, é o reserva)
                escolherAlbumOk(a, obrigatorio = chaves[i] == OkEnvio.FIXO) { fixo ->
                    OkEnvio.definirDestino(a, chaves[i], fixo); pronto()
                }
            }
            .setNegativeButton("Fechar", null)
            .show()
    }

    private fun escolherAlbumOk(a: Activity, obrigatorio: Boolean, pronto: (Pair<String, String>?) -> Unit) {
        Ui.aviso(a, "Lendo seus álbuns do OK.ru…")
        Thread {
            val r = runCatching { Ok.albuns(a) }
            a.runOnUiThread {
                if (a.isDestroyed) return@runOnUiThread
                r.onSuccess { todos ->
                    if (todos.isEmpty()) { Ui.aviso(a, "Nenhum álbum encontrado: crie um no site do OK.ru"); if (!obrigatorio) pronto(null); return@onSuccess }
                    val nomes = todos.map { if (it.qtd >= 0) "${it.titulo}  ·  ${it.qtd} vídeos" else it.titulo }.toTypedArray()
                    val d = MaterialAlertDialogBuilder(a)
                        .setTitle(if (obrigatorio) "Escolha o álbum" else "Álbum reserva (quando não houver um com o nome)")
                        .setItems(nomes) { _, i -> pronto(todos[i].id to todos[i].titulo) }
                        .setNegativeButton("Cancelar", null)
                    if (!obrigatorio) d.setNeutralButton("Nenhum (Meus vídeos)") { _, _ ->
                        a.getSharedPreferences("ok_envio", android.content.Context.MODE_PRIVATE).edit().remove("fixo_id").remove("fixo_nome").apply()
                        pronto(null)
                    }
                    d.show()
                }.onFailure { Ui.aviso(a, "Não consegui ler os álbuns: ${it.message}") }
            }
        }.start()
    }

    // ------------------------------------------------------------ VK

    fun vk(a: Activity, aoMudar: () -> Unit) {
        val ok = VkEnvio.conectado(a)
        folha(a, R.drawable.logo_vk, false, "VK Vídeo",
            if (ok) "Conta ${Vk.usuario(a)}  ·  pelo login da aba Site" else "Não conectado", aoMudar) { f, c ->
            if (!ok) {
                c.addView(Ui.texto(a, "Entre no VK Vídeo pela aba Site. Depois, as aulas baixadas podem ir, privadas, " +
                    "para listas suas no VK.", 13.5f, R.color.mp_texto2)
                    .apply { setPadding(dp(a, 22), 0, dp(a, 22), dp(a, 12)) })
                c.addView(botao(a, "Abrir a aba Site", true) { f.dismiss(); BarraNavegacao.ir(a, R.id.nav_aulas) },
                    LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(a, 22), 0, dp(a, 22), 0) })
                return@folha
            }
            lateinit var destino: android.widget.TextView
            linha(a, c, "Enviar automaticamente", "Toda aula baixada vai para o VK — sempre na melhor qualidade",
                interruptor(a, VkEnvio.auto(a), true) { VkEnvio.definir(a, auto = it) })
            linha(a, c, "Para qual lista", textoDestino(a)) { escolherDestino(a) { destino.text = textoDestino(a) } }
            destino = ((c.getChildAt(c.childCount - 1) as LinearLayout).getChildAt(0) as LinearLayout).getChildAt(1) as android.widget.TextView
            linha(a, c, "Só no Wi-Fi", "Nos dados móveis, espera o Wi-Fi para enviar",
                interruptor(a, VkEnvio.soWifi(a), true) { VkEnvio.definir(a, soWifi = it) })
            linha(a, c, "Liberar espaço depois de enviar", "Apaga do celular; a aula toca direto do VK",
                interruptor(a, VkEnvio.apagar(a), true) { VkEnvio.definir(a, apagar = it) })
            linha(a, c, "Ordenar uma lista pelo nome", "Põe os vídeos de uma lista sua em ordem (Aula 01, Aula 02…)") {
                f.dismiss(); ordenarLista(a)
            }
        }
    }

    /** Escolhe uma lista do VK e põe os vídeos dela em ordem pelo nome. */
    private fun ordenarLista(a: Activity) {
        lerListas(a) { todas ->
            MaterialAlertDialogBuilder(a)
                .setTitle("Qual lista ordenar?")
                .setItems(todas.map { (id, t) -> qtdListas[id]?.let { "$t  ·  $it vídeos" } ?: t }.toTypedArray()) { _, i ->
                    val (id, nome) = todas[i]
                    MaterialAlertDialogBuilder(a)
                        .setTitle("Ordenar \"$nome\"")
                        .setMessage("Os vídeos ficam em ordem pelo nome — os números contam pelo valor (Aula 2 antes de Aula 10). " +
                            "Nada é apagado nem reenviado: cada vídeo sai e volta para a lista na ordem certa (uns 2 por segundo).")
                        .setPositiveButton("Crescente (01 → 99)") { _, _ -> executarOrdenacao(a, id, nome, true) }
                        .setNeutralButton("Decrescente") { _, _ -> executarOrdenacao(a, id, nome, false) }
                        .setNegativeButton("Cancelar", null)
                        .show()
                }
                .setNegativeButton("Cancelar", null)
                .show()
        }
    }

    private fun executarOrdenacao(a: Activity, lista: String, nome: String, crescente: Boolean) {
        var parar = false
        val texto = Ui.texto(a, "Lendo a lista…", 14f, R.color.mp_texto2).apply { setPadding(dp(a, 24), dp(a, 8), dp(a, 24), 0) }
        val barra = com.google.android.material.progressindicator.LinearProgressIndicator(a).apply { isIndeterminate = true }
        val caixa = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            addView(texto)
            addView(barra, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(a, 24), dp(a, 14), dp(a, 24), 0) })
        }
        val d = MaterialAlertDialogBuilder(a)
            .setTitle("Ordenando \"$nome\"")
            .setView(caixa)
            .setCancelable(false)
            .setNegativeButton("Parar") { _, _ -> parar = true }
            .show()
        Thread {
            val r = runCatching {
                VkEnvio.ordenarLista(a, lista, crescente, { feito, total ->
                    a.runOnUiThread {
                        barra.isIndeterminate = false; barra.max = total; barra.setProgressCompat(feito, true)
                        texto.text = "Reposicionando $feito de $total fora do lugar…"
                    }
                }, { parar })
            }
            a.runOnUiThread {
                if (a.isDestroyed) return@runOnUiThread
                runCatching { d.dismiss() }
                r.onSuccess { o ->
                    Vk.esquecerListas(a)
                    val msg = when {
                        o.jaEstava -> "\"$nome\" já estava em ordem pelo nome (${o.total} vídeos)."
                        parar -> "Parado no meio: ${o.refeitos} de ${o.foraDoLugar} vídeos fora do lugar já reposicionados. Rode de novo para terminar (só falta o resto)."
                        o.conferiu -> "Pronto: \"$nome\" está em ordem (${o.total} vídeos" +
                            (if (o.foraDoLugar < o.total) "; só ${o.foraDoLugar} estavam fora do lugar e precisaram mudar" else "") +
                            "). Se o app do VK ainda mostrar a ordem antiga, puxe a lista para atualizar."
                        else -> "Os ${o.refeitos} vídeos foram reposicionados, mas na conferência o VK ainda devolveu outra ordem. " +
                            "Pode levar alguns minutos para aparecer; se não mudar, me mande o Relatório completo."
                    }
                    MaterialAlertDialogBuilder(a).setTitle("Ordenar lista").setMessage(msg).setPositiveButton("Ok", null).show()
                }.onFailure { MaterialAlertDialogBuilder(a).setTitle("Não consegui ordenar").setMessage(it.message ?: "Erro desconhecido").setPositiveButton("Ok", null).show() }
            }
        }.start()
    }

    private fun textoDestino(a: Activity) = when (VkEnvio.destino(a)) {
        VkEnvio.POR_CURSO -> "Uma lista por curso (criada sozinha)"
        VkEnvio.FIXA -> "Sempre em \"${VkEnvio.listaFixa(a)?.second ?: "?"}\""
        else -> "Uma lista por capítulo: \"Curso · Capítulo\""
    }

    private fun escolherDestino(a: Activity, pronto: () -> Unit) {
        val opcoes = arrayOf("Uma lista por capítulo (\"Curso · Capítulo\")", "Uma lista por curso", "Uma lista que eu escolher…")
        val chaves = arrayOf(VkEnvio.POR_CAPITULO, VkEnvio.POR_CURSO, VkEnvio.FIXA)
        MaterialAlertDialogBuilder(a)
            .setTitle("Enviar para qual lista do VK")
            .setSingleChoiceItems(opcoes, chaves.indexOf(VkEnvio.destino(a))) { d, i ->
                d.dismiss()
                if (chaves[i] == VkEnvio.FIXA) escolherLista(a, pronto) else { VkEnvio.definirDestino(a, chaves[i]); pronto() }
            }
            .setNegativeButton("Fechar", null)
            .show()
    }

    /** Lê as listas da conta e deixa escolher uma (as novas aulas vão sempre para ela). */
    private fun escolherLista(a: Activity, pronto: () -> Unit) {
        lerListas(a) { todas ->
            MaterialAlertDialogBuilder(a)
                .setTitle("Escolha a lista")
                .setItems(todas.map { it.second }.toTypedArray()) { _, i ->
                    VkEnvio.definirDestino(a, VkEnvio.FIXA, todas[i]); pronto()
                }
                .setNegativeButton("Cancelar", null)
                .show()
        }
    }

    /** Listas de vídeos da conta do VK: (id, nome). */
    /** Quantos vídeos cada lista tem (da última leitura), para mostrar na escolha. */
    private val qtdListas = java.util.concurrent.ConcurrentHashMap<String, Int>()

    private fun lerListas(a: Activity, aoLer: (List<Pair<String, String>>) -> Unit) {
        Ui.aviso(a, "Lendo suas listas do VK…")
        Thread {
            val r = runCatching {
                val dono = Vk.usuario(a) ?: throw java.io.IOException("entre no VK Vídeo pela aba Site")
                val todas = ArrayList<Pair<String, String>>()
                var off = 0
                while (off < 1000) {
                    val resp = Vk.chamar(a, "video.getAlbums", mapOf("owner_id" to dono, "count" to "100", "offset" to "$off", "need_system" to "0", "extended" to "1"))
                        .optJSONObject("response") ?: break
                    val its = resp.optJSONArray("items") ?: break
                    for (i in 0 until its.length()) its.optJSONObject(i)?.let { x ->
                        todas += x.optLong("id").toString() to x.optString("title")
                        if (x.has("count")) qtdListas[x.optLong("id").toString()] = x.optInt("count")
                    }
                    off += its.length()
                    if (its.length() == 0 || off >= resp.optInt("count")) break
                }
                todas
            }
            a.runOnUiThread {
                if (a.isDestroyed) return@runOnUiThread
                r.onSuccess { todas ->
                    if (todas.isEmpty()) { Ui.aviso(a, "Nenhuma lista encontrada"); return@onSuccess }
                    aoLer(todas)
                }.onFailure { Ui.aviso(a, "Não consegui ler as listas: ${it.message}") }
            }
        }.start()
    }
}
