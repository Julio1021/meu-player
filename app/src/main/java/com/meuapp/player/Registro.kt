package com.meuapp.player

import android.content.Context
import android.os.Build
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Registro único do app: falhas e acontecimentos importantes de todas as partes
 * (downloads, envios ao pCloud/VK, player, YouTube, site, fechamentos inesperados).
 *
 * Fica em `filesDir/registro.txt` (as últimas [MAX] linhas). O [relatorio] junta
 * tudo o que ajuda a diagnosticar, sempre sem senhas, tokens ou links assinados.
 */
object Registro {
    private const val ARQUIVO = "registro.txt"
    const val MAX = 400

    private val disco = Executors.newSingleThreadExecutor()
    private fun hora() = SimpleDateFormat("dd/MM HH:mm:ss", Locale("pt", "BR")).format(Date())

    fun info(ctx: Context, area: String, msg: String) = anotar(ctx, "·", area, msg, null)

    fun erro(ctx: Context, area: String, msg: String, e: Throwable? = null) = anotar(ctx, "✖", area, msg, e)

    private fun anotar(ctx: Context, nivel: String, area: String, msg: String, e: Throwable?) {
        val linha = linha(nivel, area, msg, e)
        val dir = ctx.applicationContext.filesDir
        disco.execute { runCatching { acrescentar(File(dir, ARQUIVO), linha) } }
    }

    private fun linha(nivel: String, area: String, msg: String, e: Throwable?): String {
        val causa = e?.let { x ->
            val partes = mutableListOf<String>()
            var c: Throwable? = x
            while (c != null && partes.size < 3) { partes += "${c.javaClass.simpleName}: ${c.message ?: ""}".take(200); c = c.cause }
            "  [" + partes.joinToString(" ← ") + "]"
        } ?: ""
        return semSegredos("${hora()} $nivel $area: $msg$causa").replace('\n', ' ')
    }

    private fun acrescentar(f: File, linha: String) {
        val atuais = if (f.exists()) f.readLines() else emptyList()
        val todas = atuais + linha
        f.writeText((if (todas.size > MAX) todas.takeLast(MAX) else todas).joinToString("\n") + "\n")
    }

    /**
     * Fechamento inesperado: grava já, nesta thread (o processo vai morrer em seguida).
     * Chamado pelo vigia de erros do [App].
     */
    fun fechamento(ctx: Context, thread: String, e: Throwable) {
        runCatching {
            val pilha = e.stackTraceToString().lines().take(12).joinToString(" | ") { it.trim() }
            acrescentar(File(ctx.filesDir, ARQUIVO), linha("✖✖", "FECHOU", "o app fechou sozinho (thread $thread) · $pilha", null))
        }
    }

    /** Quantos erros nas últimas 24 h (para o resumo em Ajustes). */
    fun errosRecentes(ctx: Context): Int = runCatching {
        val f = File(ctx.filesDir, ARQUIVO)
        if (!f.exists()) return 0
        val fmt = SimpleDateFormat("dd/MM HH:mm:ss", Locale("pt", "BR"))
        val ano = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
        val limite = System.currentTimeMillis() - 24 * 3600_000L
        f.readLines().count { l ->
            if (!l.contains(" ✖")) return@count false
            val t = runCatching {
                val d = fmt.parse(l.take(14)) ?: return@runCatching 0L
                java.util.Calendar.getInstance().apply { time = d; set(java.util.Calendar.YEAR, ano) }.timeInMillis
            }.getOrDefault(0L)
            t >= limite
        }
    }.getOrDefault(0)

    fun texto(ctx: Context): String = runCatching {
        val f = File(ctx.filesDir, ARQUIVO)
        if (!f.exists() || f.length() == 0L) "" else f.readLines().reversed().joinToString("\n")
    }.getOrDefault("")

    fun limpar(ctx: Context) {
        disco.execute { runCatching { File(ctx.applicationContext.filesDir, ARQUIVO).delete() } }
        runCatching { File(ctx.filesDir, "ultimo_erro.txt").delete() }
        ErrosPlayer.limpar(ctx)
        YtFundoLog.limpar(ctx)
    }

    /** Tira tokens, senhas, cookies e assinaturas de links (relatórios podem ser compartilhados). */
    fun semSegredos(s: String): String = s
        .replace(Regex("(?i)bearer\\s+[A-Za-z0-9._~+/=\\-]+"), "Bearer •••")
        .replace(Regex("(?i)(?<![A-Za-z])(access_token|token|auth|authorization|sig|signature|sign|key|hash|secret|password|senha|cookie|sapisid[a-z]*|session[a-z_]*)(\"?\\s*[=:]\\s*\"?)(?!•)[^&\\s\"',;]+"), "$1$2•••")
        .replace(Regex("[A-Za-z0-9_\\-]{60,}"), "•••")

    // ---------------------------------------------------------------- relatório

    /** Tudo o que ajuda a entender um problema, num texto só (para copiar ou compartilhar). */
    fun relatorio(ctx: Context): String {
        val sb = StringBuilder()
        fun secao(t: String) { sb.append("\n━━ ").append(t).append(" ━━\n") }
        sb.append("Meu Player ${versaoApp(ctx)} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL}\n")
        sb.append("Gerado em ${hora()} · rede: ${if (Qualidade.redeMedida(ctx)) "dados móveis" else "Wi-Fi"}\n")
        val rt = Runtime.getRuntime()
        sb.append("Memória do app: ${(rt.totalMemory() - rt.freeMemory()) / 1048576} de ${rt.maxMemory() / 1048576} MB\n")

        secao("Ajustes")
        runCatching {
            sb.append("Qualidade ao assistir: ${Qualidade.nome(Qualidade.modo(ctx))} · nos dados: ${Qualidade.nome(Qualidade.nosDados(ctx))} · ao baixar: ${Qualidade.nome(Qualidade.paraBaixar(ctx))}\n")
            sb.append("Pré-carregar: ${Precarga.minutos(Precarga.wifi(ctx))} min no Wi-Fi, ${Precarga.minutos(Precarga.dados(ctx))} min nos dados\n")
            sb.append("pCloud: ${if (Pcloud.conectado(ctx)) "conectado · auto=${Pcloud.auto(ctx)} · apagar=${Pcloud.apagar(ctx)}" else "não conectado"}\n")
            sb.append("VK: ${if (VkEnvio.conectado(ctx)) "conectado · auto=${VkEnvio.auto(ctx)} · só Wi-Fi=${VkEnvio.soWifi(ctx)} · apagar=${VkEnvio.apagar(ctx)} · destino=${VkEnvio.destino(ctx)}" else "não conectado"}\n")
            sb.append("OK.ru: ${if (OkEnvio.conectado(ctx)) "conta ${Ok.usuario(ctx)} · auto=${OkEnvio.auto(ctx)} · só Wi-Fi=${OkEnvio.soWifi(ctx)} · apagar=${OkEnvio.apagar(ctx)} · destino=${OkEnvio.destino(ctx)}" else "não conectado"}\n")
            sb.append("YouTube: 2º plano=${YtMotor.fundoLigado(ctx)} · tocando agora=${YtMotor.ativo()}\n")
        }.onFailure { sb.append("(não consegui ler: ${it.message})\n") }

        secao("Downloads")
        runCatching {
            val l = Downloads.lista(ctx)
            fun n(f: (Downloads.Item) -> Boolean) = l.count(f)
            sb.append("${l.size} no total · ${n { it.status == Downloads.CONCLUIDO }} concluídos · ${n { it.status == Downloads.BAIXANDO }} baixando · " +
                "${n { it.status == Downloads.FALHOU || it.interrompido() }} com falha/interrompidos · ${n { it.status == Downloads.AGUARDANDO_WIFI }} esperando Wi-Fi" +
                " (só Wi-Fi: ${if (SoWifi.ligado(ctx)) "ligado" else "desligado"}, rede agora: ${if (SoWifi.naWifi(ctx)) "Wi-Fi" else "dados/sem rede"})\n")
            sb.append("pCloud: ${n { it.nuvem == "ok" }} ok · ${n { it.nuvem == "falhou" || it.nuvemParada() }} com falha · " +
                "VK: ${n { it.vk == "ok" }} ok · ${n { it.vk == "aguardando" }} aguardando · ${n { it.vk == "falhou" || it.vkParado() }} com falha\n")
            l.filter { it.status == Downloads.FALHOU || it.interrompido() || it.nuvem == "falhou" || it.vk == "falhou" || it.nuvemParada() || it.vkParado() }
                .take(10).forEach { d ->
                    sb.append("• ${d.titulo.take(70)}\n")
                    if (d.status == Downloads.FALHOU) sb.append("   download: ${d.erro}\n")
                    if (d.interrompido()) sb.append("   download: interrompido (o app fechou no meio)\n")
                    if (d.nuvem == "falhou") sb.append("   pCloud: ${d.nuvemErro}\n")
                    if (d.nuvemParada()) sb.append("   pCloud: envio interrompido\n")
                    if (d.vk == "falhou") sb.append("   VK: ${d.vkErro}\n")
                    if (d.vkParado()) sb.append("   VK: envio interrompido\n")
                }
        }

        runCatching { File(ctx.filesDir, "ultimo_erro.txt").takeIf { it.exists() }?.readText() }.getOrNull()?.let {
            secao("Último fechamento inesperado"); sb.append(it.trim()).append('\n')
        }

        secao("Registro (mais recente primeiro)")
        sb.append(texto(ctx).ifBlank { "Nada registrado." }).append('\n')

        secao("Falhas do player")
        sb.append(ErrosPlayer.texto(ctx).trim()).append('\n')

        secao("Player do YouTube (últimas linhas)")
        sb.append(YtFundoLog.texto(ctx).lines().takeLast(60).joinToString("\n")).append('\n')

        return semSegredos(sb.toString())
    }
}
