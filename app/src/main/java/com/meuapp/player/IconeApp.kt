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
    const val AZUL = "IconeAzul"
    const val CINZA = "IconeCinza"
    /** Todos os ícones (cada um é um "apelido" do lançador no manifesto). O roxo é o padrão. */
    val TODOS = listOf(ROXO, DOURADO, AZUL, CINZA)
    private const val PREFS = "icone"
    private const val PENDENTE = "pendente"

    private fun comp(ctx: Context, nome: String) = ComponentName(ctx.packageName, "com.meuapp.player.$nome")
    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun ligado(ctx: Context, nome: String): Boolean =
        when (ctx.packageManager.getComponentEnabledSetting(comp(ctx, nome))) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
            PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> nome == ROXO   // como está no manifesto
            else -> false
        }

    private fun ligados(ctx: Context) = TODOS.filter { ligado(ctx, it) }

    /** O que está na tela inicial agora. */
    private fun emUso(ctx: Context) = ligados(ctx).let { l -> l.firstOrNull { it != ROXO } ?: l.firstOrNull() ?: ROXO }

    /** Ícone que está (ou vai ficar) na tela inicial. */
    fun atual(ctx: Context): String = pendente(ctx) ?: emUso(ctx)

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
        val nome = pendente(ctx) ?: return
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
     * Conserta estados quebrados de versões anteriores: nenhum ícone ligado
     * (o app sumiria da tela inicial) ou vários ligados (ícone duplicado).
     */
    fun curar(ctx: Context) = runCatching {
        val l = ligados(ctx)
        when {
            l.isEmpty() -> ctx.packageManager.setComponentEnabledSetting(comp(ctx, ROXO), PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
            l.size > 1 && pendente(ctx) == null -> prefs(ctx).edit().putString(PENDENTE, emUso(ctx)).apply()
        }
    }

    /** Nome e imagem de cada ícone (para Ajustes). */
    fun nome(n: String) = when (n) {
        DOURADO -> "Coruja dourada"
        AZUL -> "Coruja no play · azul"
        CINZA -> "Coruja no play · cinza"
        else -> "Coruja roxa"
    }

    fun imagem(n: String) = when (n) {
        DOURADO -> R.mipmap.ic_coruja_dourada
        AZUL -> R.mipmap.ic_coruja_azul
        CINZA -> R.mipmap.ic_coruja_cinza
        else -> R.mipmap.ic_coruja_roxa
    }
}
