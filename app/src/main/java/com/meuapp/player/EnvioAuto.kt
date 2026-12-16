package com.meuapp.player

import android.app.Activity
import android.content.Context
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * Chave geral do envio automático (pCloud, VK e OK.ru).
 * Desligar: guarda quais estavam ligados e desliga todos.
 * Ligar: volta exatamente os que estavam ligados; sem lembrança, pergunta quais.
 * As escolhas de cada destino (álbum, Wi-Fi, liberar espaço) não mudam.
 */
object EnvioAuto {
    private const val PCLOUD = "pCloud"
    private const val VK = "VK"
    private const val OK = "OK.ru"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("envio_auto", Context.MODE_PRIVATE)

    /** Destinos conectados, na ordem da tela. */
    fun conectados(ctx: Context) = listOfNotNull(
        PCLOUD.takeIf { Pcloud.conectado(ctx) }, VK.takeIf { VkEnvio.conectado(ctx) }, OK.takeIf { OkEnvio.conectado(ctx) })

    /** Destinos com envio automático ligado agora. */
    fun ligados(ctx: Context) = listOfNotNull(
        PCLOUD.takeIf { Pcloud.conectado(ctx) && Pcloud.auto(ctx) },
        VK.takeIf { VkEnvio.conectado(ctx) && VkEnvio.auto(ctx) },
        OK.takeIf { OkEnvio.conectado(ctx) && OkEnvio.auto(ctx) })

    private fun definir(ctx: Context, nome: String, auto: Boolean) = when (nome) {
        PCLOUD -> Pcloud.definir(ctx, auto, Pcloud.apagar(ctx))
        VK -> VkEnvio.definir(ctx, auto = auto)
        else -> OkEnvio.definir(ctx, auto = auto)
    }

    fun alternar(a: Activity, ligar: Boolean, pronto: () -> Unit) {
        if (!ligar) {
            val antes = ligados(a)
            if (antes.isNotEmpty()) prefs(a).edit().putString("antes", antes.joinToString("|")).apply()
            conectados(a).forEach { definir(a, it, false) }
            Registro.info(a, "Envio", "envio automático desligado para todos (estavam: ${antes.joinToString(", ").ifEmpty { "nenhum" }})")
            Ui.aviso(a, "Envio automático desligado")
            pronto(); return
        }
        val disponiveis = conectados(a)
        if (disponiveis.isEmpty()) { Ui.aviso(a, "Conecte um destino primeiro"); pronto(); return }
        val lembrados = prefs(a).getString("antes", null)?.split("|")?.filter { it in disponiveis }.orEmpty()
        fun aplicar(escolhidos: List<String>) {
            if (escolhidos.isEmpty()) { pronto(); return }
            escolhidos.forEach { definir(a, it, true) }
            // destino ligado por aqui também deve voltar a enviar o que esperava o Wi-Fi
            VkEnvio.retomarPendentes(a); OkEnvio.retomarPendentes(a)
            Registro.info(a, "Envio", "envio automático ligado: ${escolhidos.joinToString(", ")}")
            Ui.aviso(a, "Envio automático ligado: " + escolhidos.joinToString(", "))
            pronto()
        }
        // só um destino, ou lembra quais estavam ligados: liga direto
        if (disponiveis.size == 1) { aplicar(disponiveis); return }
        if (lembrados.isNotEmpty()) { aplicar(lembrados); return }
        val marcados = BooleanArray(disponiveis.size) { true }
        MaterialAlertDialogBuilder(a)
            .setTitle("Enviar automaticamente para")
            .setMultiChoiceItems(disponiveis.toTypedArray(), marcados) { _, i, m -> marcados[i] = m }
            .setPositiveButton("Ligar") { _, _ -> aplicar(disponiveis.filterIndexed { i, _ -> marcados[i] }) }
            .setNegativeButton("Cancelar") { _, _ -> pronto() }
            .setOnCancelListener { pronto() }
            .show()
    }
}
