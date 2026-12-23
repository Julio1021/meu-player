package com.meuapp.player

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Build
import android.view.View

/** Navegador moderno embutido numa tela (aba Site ou tela própria). Implementado só na versão compatível. */
interface MotorModerno {
    val view: View
    val url: String
    fun abrir(url: String)
    /** Volta uma página (ou sai da tela cheia). false = não havia para onde voltar. */
    fun voltar(): Boolean
    fun fechar()
}

/** O que o motor avisa a quem o mostra. */
class OuvinteMotor(
    val rolou: (Int) -> Unit = {},
    val telaCheia: (Boolean) -> Unit = {},
    /** Tocou em "Usar o navegador do celular" (só na aba Site). */
    val desligar: (() -> Unit)? = null,
    /** Tocou no X (só na tela própria). */
    val fecharTela: (() -> Unit)? = null,
)

/**
 * Navegador moderno embutido (GeckoView, o motor do Firefox) — só na versão "compatível" do app
 * (meu-player-compat.apk), feita para celulares com navegador interno antigo que o fabricante não
 * deixa atualizar. A versão normal não tem esse motor: aqui tudo devolve "não disponível".
 */
object NavegadorModerno {
    private const val TELA = "com.meuapp.player.GeckoActivity"
    private const val MOTOR = "com.meuapp.player.GeckoMotor"

    /** Esta instalação traz o navegador moderno e o celular consegue rodá-lo (Android 8+, 64 bits). */
    fun disponivel(ctx: Context): Boolean = runCatching {
        Build.VERSION.SDK_INT >= 26 && Build.SUPPORTED_ABIS.any { it == "arm64-v8a" } && Class.forName(MOTOR) != null
    }.getOrDefault(false)

    /** Última página aberta no navegador moderno (para ler o login só se ela ainda estiver aberta). */
    @Volatile var ultimaPagina: String = ""

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("navegador_moderno", Context.MODE_PRIVATE)

    /** A aba Site usa o navegador moderno (celular com navegador antigo + versão compatível; dá para desligar). */
    fun naAba(ctx: Context): Boolean = disponivel(ctx) && CompatSite.precisa(ctx) && prefs(ctx).getBoolean("na_aba", true)
    fun definirNaAba(ctx: Context, v: Boolean) = prefs(ctx).edit().putBoolean("na_aba", v).apply()

    /** Cria o motor para pôr numa tela. null = não disponível ou não abriu (a tela segue com o navegador do celular). */
    fun criar(act: Activity, ouvinte: OuvinteMotor): MotorModerno? = runCatching {
        if (!disponivel(act)) return null
        Class.forName(MOTOR).getConstructor(Activity::class.java, OuvinteMotor::class.java).newInstance(act, ouvinte) as MotorModerno
    }.onFailure { Registro.erro(act, "Navegador moderno", "não abriu: ${it.javaClass.simpleName}: ${it.cause?.message ?: it.message}") }.getOrNull()

    /** A ponte do login (null na versão normal). */
    val ponte: PonteModerna? by lazy {
        runCatching { Class.forName("com.meuapp.player.GeckoPonte").getField("INSTANCE").get(null) as PonteModerna }.getOrNull()
    }

    /** Abre o endereço no navegador moderno, numa tela própria. Devolve false se não deu (versão normal do app). */
    fun abrir(ctx: Context, url: String?): Boolean = runCatching {
        if (!disponivel(ctx)) return false
        ctx.startActivity(Intent().setClassName(ctx, TELA).putExtra("url", url?.takeIf { it.isNotBlank() })
            .apply { if (ctx !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
        true
    }.getOrDefault(false)
}

/** O que a ponte do navegador moderno entrega à tela principal (login, pedidos e páginas dos sites do app). */
class OuvinteModerno(
    val pedido: (url: String, metodo: String, principal: Boolean, cabecalhos: Map<String, String>) -> Unit,
    val ponte: (metodo: String, dados: String) -> Unit,
    val endereco: (String) -> Unit,
    val pagina: (String) -> Unit,
)

/** Ponte do navegador moderno (só na versão compatível). */
interface PonteModerna {
    fun escutar(o: OuvinteModerno)
    fun pararDeEscutar(o: OuvinteModerno)
    /** Avalia uma expressão na página aberta; resultado em JSON (como evaluateJavascript). */
    fun avaliar(js: String, cb: (String) -> Unit)
    fun executar(js: String)
}
