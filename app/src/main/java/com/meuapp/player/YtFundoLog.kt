package com.meuapp.player

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Registro leve do 2º plano do YouTube, para diagnosticar no aparelho real.
 *
 * Cada vez que o usuário aperta Voltar no player (e quando a tela é destruída),
 * grava uma linha em `filesDir/yt_fundo_log.txt` com a decisão tomada. Assim dá
 * para confirmar se o Voltar decidiu "continuar" e mesmo assim pausou (a WebView
 * pausou — problema de tela/janela) ou se a decisão foi "fechar" (2º plano
 * desligado, pausa explícita ou sem vídeo).
 *
 * Para ver: Ajustes > Sobre > "Diagnóstico do 2º plano do YouTube" (ver e copiar).
 * Só guarda as últimas 50 linhas.
 */
object YtFundoLog {
    private const val ARQUIVO = "yt_fundo_log.txt"
    const val MAX_LINHAS = 120

    /** Gravação fora da tela (ler e regravar o arquivo na thread principal dava travadinhas). */
    private val disco = java.util.concurrent.Executors.newSingleThreadExecutor()

    fun registrar(
        ctx: Context, evento: String, estado: Int, tocando: Boolean,
        fundoLigado: Boolean, continuar: Boolean, ativo: Boolean, servicoLigado: Boolean
    ) {
        val hora = SimpleDateFormat("dd/MM HH:mm:ss", Locale("pt", "BR")).format(Date())
        val linha = "$hora $evento estado=$estado tocando=$tocando fundo=$fundoLigado continuar=$continuar ativo=$ativo servico=$servicoLigado"
        val dir = ctx.applicationContext.filesDir
        disco.execute { runCatching {
            val f = File(dir, ARQUIVO)
            val atuais = if (f.exists()) f.readLines() else emptyList()
            f.writeText((limitar(atuais + linha)).joinToString("\n") + "\n")
        } }
    }

    /** Linha livre (ex.: mudanças de estado do player, retomadas automáticas). */
    fun evento(ctx: Context, texto: String) {
        val hora = SimpleDateFormat("dd/MM HH:mm:ss", Locale("pt", "BR")).format(Date())
        val dir = ctx.applicationContext.filesDir
        disco.execute { runCatching {
            val f = File(dir, ARQUIVO)
            val atuais = if (f.exists()) f.readLines() else emptyList()
            f.writeText((limitar(atuais + "$hora $texto")).joinToString("\n") + "\n")
        } }
    }

    fun texto(ctx: Context): String = runCatching {
        val f = File(ctx.filesDir, ARQUIVO)
        if (!f.exists() || f.readText().isBlank()) "Nenhum registro ainda.\n\nDê play num vídeo do YouTube e aperte Voltar — a decisão fica registrada aqui."
        else f.readText().trim()
    }.getOrDefault("Não consegui ler o registro.")

    fun limpar(ctx: Context) {
        runCatching { File(ctx.filesDir, ARQUIVO).delete() }
    }

    /** Puro e testável: fica só com as últimas [max] linhas. */
    fun limitar(linhas: List<String>, max: Int = MAX_LINHAS): List<String> =
        if (linhas.size <= max) linhas else linhas.takeLast(max)
}
