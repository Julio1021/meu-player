package com.meuapp.player

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Chamado pelo Android logo depois que o app é atualizado. Garante que sobrou um
 * ícone na tela inicial (versões antigas tinham ícones que não existem mais) —
 * sem isso, quem estava com um ícone removido ficaria sem como abrir o app.
 */
class AtualizouReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        IconeApp.curar(ctx)
        Registro.info(ctx, "App", "atualizado para a versão ${versaoApp(ctx)}")
    }
}
