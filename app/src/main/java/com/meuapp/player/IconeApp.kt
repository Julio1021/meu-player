package com.meuapp.player

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

/** Ícone do app na tela inicial: coruja roxa ou dourada (um "apelido" do lançador ativo por vez). */
object IconeApp {
    const val ROXO = "IconeRoxo"
    const val DOURADO = "IconeDourado"

    private fun comp(ctx: Context, nome: String) = ComponentName(ctx.packageName, "com.meuapp.player.$nome")

    fun atual(ctx: Context): String =
        if (ctx.packageManager.getComponentEnabledSetting(comp(ctx, DOURADO)) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED) DOURADO else ROXO

    /** Troca o ícone; a tela inicial do celular pode levar alguns segundos para atualizar. */
    fun definir(ctx: Context, nome: String) {
        if (nome == atual(ctx)) return
        val pm = ctx.packageManager
        val outro = if (nome == ROXO) DOURADO else ROXO
        // liga o novo antes de desligar o antigo: o app nunca fica sem ícone
        pm.setComponentEnabledSetting(comp(ctx, nome), PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
        pm.setComponentEnabledSetting(comp(ctx, outro), PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
    }
}
