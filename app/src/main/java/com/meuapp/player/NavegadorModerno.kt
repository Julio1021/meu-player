package com.meuapp.player

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.appcompat.app.AlertDialog

/**
 * Navegador Moderno: app separado (motor do Firefox), feito para os sites que o navegador interno
 * de um celular antigo não consegue mostrar. Fica fora do Meu Player para ele continuar pequeno.
 * O Meu Player só o abre, já no endereço da página (menu da aba Site › Abrir no Navegador Moderno).
 */
object NavegadorModerno {
    const val PACOTE = "com.meuapp.navegador"
    private const val TELA = "com.meuapp.navegador.NavegadorActivity"
    const val LINK = "https://github.com/Julio1021/meu-player/releases/latest/download/navegador-moderno.apk"

    /** O app Navegador Moderno está instalado neste celular. */
    fun instalado(ctx: Context): Boolean =
        runCatching { ctx.packageManager.getPackageInfo(PACOTE, 0); true }.getOrDefault(false)

    /** Mostrar a opção no menu: celular com navegador interno antigo, ou o app já instalado. */
    fun mostrar(ctx: Context): Boolean = instalado(ctx) || CompatSite.precisa(ctx)

    /** Abre o endereço no Navegador Moderno; se ele não estiver instalado, oferece o link para baixar. */
    fun abrir(act: Activity, url: String?) {
        if (instalado(act)) {
            val ok = runCatching {
                act.startActivity(Intent("com.meuapp.navegador.ABRIR").setClassName(PACOTE, TELA)
                    .putExtra("url", url?.takeIf { it.isNotBlank() }).putExtra("do_meu_player", true))
            }.isSuccess
            if (ok) return
        }
        AlertDialog.Builder(act).setTitle("Navegador Moderno")
            .setMessage("Para abrir sites que o navegador deste celular não mostra direito, instale o app " +
                "Navegador Moderno (motor do Firefox, uns 95 MB). Depois é só voltar aqui e tocar de novo.")
            .setPositiveButton("Baixar") { _, _ -> runCatching { act.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(LINK))) } }
            .setNegativeButton("Agora não", null).show()
    }
}
