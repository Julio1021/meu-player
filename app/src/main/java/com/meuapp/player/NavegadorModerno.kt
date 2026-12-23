package com.meuapp.player

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Build
import android.view.View

/** Navegador moderno numa tela própria. Implementado só na versão compatível. */
interface MotorModerno {
    val view: View
    val url: String
    fun abrir(url: String)
    /** Volta uma página (ou sai da tela cheia). false = não havia para onde voltar. */
    fun voltar(): Boolean
    fun fechar()
}

/** O que o navegador moderno avisa à tela que o mostra. */
class OuvinteMotor(val fecharTela: () -> Unit)

/**
 * Navegador moderno embutido (GeckoView, o motor do Firefox) — só na versão "compatível" do app
 * (meu-player-compat.apk), para celulares com navegador interno antigo. Abre numa tela separada
 * (menu da aba Site › Abrir no navegador moderno) e não mexe em nada do resto do app.
 * Na versão normal não existe: aqui tudo devolve "não disponível".
 */
object NavegadorModerno {
    private const val TELA = "com.meuapp.player.GeckoActivity"
    private const val MOTOR = "com.meuapp.player.GeckoMotor"

    /** Esta instalação traz o navegador moderno e o celular consegue rodá-lo (Android 8+, 64 bits). */
    fun disponivel(ctx: Context): Boolean = runCatching {
        Build.VERSION.SDK_INT >= 26 && Build.SUPPORTED_ABIS.any { it == "arm64-v8a" } && Class.forName(MOTOR) != null
    }.getOrDefault(false)

    /** Cria o motor para a tela própria. null = não abriu. */
    fun criar(act: Activity, ouvinte: OuvinteMotor): MotorModerno? = runCatching {
        Class.forName(MOTOR).getConstructor(Activity::class.java, OuvinteMotor::class.java).newInstance(act, ouvinte) as MotorModerno
    }.onFailure { Registro.erro(act, "Navegador moderno", "não abriu: ${it.javaClass.simpleName}: ${it.cause?.message ?: it.message}") }.getOrNull()

    /** Abre o endereço no navegador moderno, numa tela própria. Devolve false se não deu (versão normal do app). */
    fun abrir(ctx: Context, url: String?): Boolean = runCatching {
        if (!disponivel(ctx)) return false
        ctx.startActivity(Intent().setClassName(ctx, TELA).putExtra("url", url?.takeIf { it.isNotBlank() })
            .apply { if (ctx !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
        true
    }.getOrDefault(false)
}
