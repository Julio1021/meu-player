package com.meuapp.player

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

/**
 * Ícone do app na tela inicial: coruja roxa ou dourada (um "apelido" do lançador ativo por vez).
 *
 * A troca NÃO é feita com o app aberto: desligar o apelido que abriu o app faz o
 * sistema fechar as telas dele (e alguns celulares fecham o app inteiro), o que
 * deixava o app travado/sem abrir. A escolha fica guardada e é aplicada quando o
 * app vai para segundo plano (nenhuma tela visível).
 */
object IconeApp {
    const val ROXO = "IconeRoxo"
    const val DOURADO = "IconeDourado"
    private const val PREFS = "icone"
    private const val PENDENTE = "pendente"

    private fun comp(ctx: Context, nome: String) = ComponentName(ctx.packageName, "com.meuapp.player.$nome")
    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun ligado(ctx: Context, nome: String, padrao: Boolean): Boolean =
        when (ctx.packageManager.getComponentEnabledSetting(comp(ctx, nome))) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
            PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> padrao   // como está no manifesto
            else -> false
        }

    /** Ícone que está (ou vai ficar) na tela inicial. */
    fun atual(ctx: Context): String =
        pendente(ctx) ?: if (ligado(ctx, DOURADO, false)) DOURADO else ROXO

    fun pendente(ctx: Context): String? = prefs(ctx).getString(PENDENTE, null)

    /** Guarda a escolha; ela é aplicada quando o app sair da tela. */
    fun definir(ctx: Context, nome: String) {
        val emUso = if (ligado(ctx, DOURADO, false)) DOURADO else ROXO
        if (nome == emUso && !ligado(ctx, if (nome == ROXO) DOURADO else ROXO, nome == DOURADO)) {
            prefs(ctx).edit().remove(PENDENTE).apply()   // voltou para o que já está: nada a fazer
            return
        }
        prefs(ctx).edit().putString(PENDENTE, nome).apply()
    }

    /** Aplica a troca guardada (chamado com o app em segundo plano). */
    fun aplicarPendente(ctx: Context) {
        val nome = pendente(ctx) ?: return
        runCatching {
            val pm = ctx.packageManager
            val outro = if (nome == ROXO) DOURADO else ROXO
            // liga o novo antes de desligar o antigo: o app nunca fica sem ícone
            pm.setComponentEnabledSetting(comp(ctx, nome), PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
            pm.setComponentEnabledSetting(comp(ctx, outro), PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
        }
        prefs(ctx).edit().remove(PENDENTE).apply()
    }

    /**
     * Conserta estados quebrados de versões anteriores: nenhum ícone ligado
     * (o app sumiria da tela inicial) ou os dois ligados (ícone duplicado).
     */
    fun curar(ctx: Context) = runCatching {
        val pm = ctx.packageManager
        val roxo = ligado(ctx, ROXO, true)
        val dourado = ligado(ctx, DOURADO, false)
        when {
            !roxo && !dourado -> pm.setComponentEnabledSetting(comp(ctx, ROXO), PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
            roxo && dourado && pendente(ctx) == null -> prefs(ctx).edit().putString(PENDENTE, DOURADO).apply()
        }
    }
}
