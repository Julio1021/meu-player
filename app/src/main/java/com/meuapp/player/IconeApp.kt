package com.meuapp.player

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

/**
 * Ícone do app na tela inicial: coruja no play, azul ou cinza (um "apelido" do lançador ativo por vez).
 *
 * A troca NÃO é feita com o app aberto: desligar o apelido que abriu o app faz o
 * sistema fechar as telas dele (e alguns celulares fecham o app inteiro), o que
 * deixava o app travado/sem abrir. A escolha fica guardada e é aplicada quando o
 * app vai para segundo plano (nenhuma tela visível).
 */
object IconeApp {
    const val AZUL = "IconeAzul"
    const val CINZA = "IconeCinza"
    /** Todos os ícones (cada um é um "apelido" do lançador no manifesto). O azul é o padrão. */
    val TODOS = listOf(AZUL, CINZA)
    private const val PREFS = "icone"
    private const val PENDENTE = "pendente"

    private fun comp(ctx: Context, nome: String) = ComponentName(ctx.packageName, "com.meuapp.player.$nome")
    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun ligado(ctx: Context, nome: String): Boolean = runCatching {
        when (ctx.packageManager.getComponentEnabledSetting(comp(ctx, nome))) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
            PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> nome == AZUL   // como está no manifesto
            else -> false
        }
    }.getOrDefault(false)

    private fun ligados(ctx: Context) = TODOS.filter { ligado(ctx, it) }

    /** O que está na tela inicial agora. */
    private fun emUso(ctx: Context) = ligados(ctx).let { l -> l.firstOrNull { it != AZUL } ?: l.firstOrNull() ?: AZUL }

    /** Ícone que está (ou vai ficar) na tela inicial. */
    fun atual(ctx: Context): String = pendente(ctx) ?: emUso(ctx)

    /** Escolha que ainda não foi aplicada (só vale se for um ícone que existe nesta versão). */
    fun pendente(ctx: Context): String? = prefs(ctx).getString(PENDENTE, null)?.takeIf { it in TODOS }

    /** Guarda a escolha; ela é aplicada quando o app sair da tela. */
    fun definir(ctx: Context, nome: String) {
        if (nome !in TODOS) return
        if (ligados(ctx) == listOf(nome)) {
            prefs(ctx).edit().remove(PENDENTE).apply()   // voltou para o que já está: nada a fazer
            return
        }
        prefs(ctx).edit().putString(PENDENTE, nome).apply()
    }

    /** Aplica a troca guardada (chamado com o app em segundo plano). */
    fun aplicarPendente(ctx: Context) {
        val nome = pendente(ctx)
        if (nome == null) { prefs(ctx).edit().remove(PENDENTE).apply(); return }
        runCatching {
            val pm = ctx.packageManager
            // liga o novo antes de desligar os outros: o app nunca fica sem ícone
            pm.setComponentEnabledSetting(comp(ctx, nome), PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
            TODOS.filter { it != nome }.forEach {
                pm.setComponentEnabledSetting(comp(ctx, it), PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
            }
        }.onFailure { Registro.erro(ctx, "Ícone", "não consegui trocar o ícone para $nome", it) }
        prefs(ctx).edit().remove(PENDENTE).apply()
    }

    /**
     * Garante exatamente um ícone na tela inicial. Cobre quem vinha de versões com a
     * coruja roxa/dourada (que deixaram de existir): se nenhum dos atuais estiver
     * ligado, volta o azul; se os dois estiverem, fica o escolhido por último.
     */
    fun curar(ctx: Context) = runCatching {
        val l = ligados(ctx)
        when {
            l.isEmpty() -> {
                ctx.packageManager.setComponentEnabledSetting(comp(ctx, AZUL), PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
                Registro.info(ctx, "Ícone", "nenhum ícone ligado depois da atualização; voltou o azul")
            }
            l.size > 1 && pendente(ctx) == null -> prefs(ctx).edit().putString(PENDENTE, emUso(ctx)).apply()
        }
    }

    /** Nome e imagem de cada ícone (para Ajustes). */
    fun nome(n: String) = if (n == CINZA) "Coruja no play · cinza" else "Coruja no play · azul"

    fun imagem(n: String) = if (n == CINZA) R.mipmap.ic_coruja_cinza else R.mipmap.ic_coruja_azul
}
