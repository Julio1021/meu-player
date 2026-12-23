package com.meuapp.player

import android.content.Context
import android.content.Intent
import android.os.Build

/**
 * Navegador moderno embutido (GeckoView, o motor do Firefox) — só na versão "compatível" do app
 * (meu-player-compat.apk), feita para celulares com navegador interno antigo que o fabricante não
 * deixa atualizar. A versão normal não tem esse motor: aqui tudo devolve "não disponível".
 */
object NavegadorModerno {
    private const val CLASSE = "com.meuapp.player.GeckoActivity"

    /** Esta instalação traz o navegador moderno e o celular consegue rodá-lo. */
    fun disponivel(ctx: Context): Boolean = runCatching {
        Build.VERSION.SDK_INT >= 26 &&
            Build.SUPPORTED_ABIS.any { it == "arm64-v8a" || it == "armeabi-v7a" } &&
            Class.forName(CLASSE) != null
    }.getOrDefault(false)

    /** Abre o endereço no navegador moderno. Devolve false se não deu (versão normal do app). */
    fun abrir(ctx: Context, url: String?): Boolean = runCatching {
        if (!disponivel(ctx)) return false
        ctx.startActivity(Intent().setClassName(ctx, CLASSE).putExtra("url", url?.takeIf { it.isNotBlank() })
            .apply { if (ctx !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
        true
    }.getOrDefault(false)
}
