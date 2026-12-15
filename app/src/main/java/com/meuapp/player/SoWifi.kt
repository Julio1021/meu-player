package com.meuapp.player

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import androidx.core.app.NotificationCompat
import org.json.JSONObject

/**
 * "Baixar só no Wi-Fi" (ligado por padrão).
 *
 * Pedido nos dados móveis → a aula fica "Aguardando Wi-Fi" (não falha nem some) e a fila
 * começa sozinha quando o Wi-Fi volta: com o app aberto, na hora; com ele fechado, por um
 * agendamento do Android que só roda em rede não cobrada. Se o Wi-Fi cai no meio, o download
 * espera alguns minutos pelo Wi-Fi e, se não voltar, para e guarda o que já baixou.
 *
 * "Rede cobrada" é como o Android marca a rede: dados móveis e, em geral, o roteador de outro
 * celular — contam como dados, para não gastar o pacote sem querer.
 *
 * Exceção: um pedido com "dados": true (botão "Baixar agora pelos dados") baixa em qualquer rede.
 */
object SoWifi {
    private const val JOB = 73_01
    private const val CANAL = "downloads"
    private const val NOTIF = 73_02

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("downloads", Context.MODE_PRIVATE)

    fun ligado(ctx: Context) = prefs(ctx).getBoolean("so_wifi", true)
    fun definir(ctx: Context, v: Boolean) {
        prefs(ctx).edit().putBoolean("so_wifi", v).apply()
        Registro.info(ctx, "Download", "baixar só no Wi-Fi: " + if (v) "ligado" else "desligado")
        // desligou: o que estava esperando o Wi-Fi já pode ir
        if (!v) retomar(ctx, deFundo = false)
    }

    /** Este pedido pode usar os dados móveis? */
    fun liberado(p: JSONObject?) = p?.optBoolean("dados") == true

    /** Conectado numa rede que não é cobrada (Wi-Fi, cabo)? */
    fun naWifi(ctx: Context): Boolean = runCatching {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }.getOrDefault(true)   // sem como saber: não trava os downloads

    /** Nos dados móveis agora (com internet, mas cobrada)? Para avisar nas telas de baixar. */
    fun nosDados(ctx: Context): Boolean = runCatching {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }.getOrDefault(false)

    /** Este pedido usa internet? (arquivo do próprio celular não usa; do Google Drive, sim) */
    fun usaInternet(p: JSONObject?): Boolean {
        val src = p?.optString("src").orEmpty()
        if (!src.startsWith("content://") && !src.startsWith("file://")) return true
        return src.contains("com.google.android.apps.docs") || src.contains("drive", ignoreCase = true)
    }

    /** Com a opção ligada, este pedido teria que esperar o Wi-Fi agora? */
    fun deveEsperar(ctx: Context, p: JSONObject?) = ligado(ctx) && !liberado(p) && usaInternet(p) && !naWifi(ctx)

    /** As telas de baixar avisam e oferecem "Baixar agora pelos dados"? */
    fun perguntar(ctx: Context) = ligado(ctx) && !naWifi(ctx)

    fun aguardando(ctx: Context) = Downloads.lista(ctx).filter { it.status == Downloads.AGUARDANDO_WIFI }

    // ---------------------------------------------------------------- volta do Wi-Fi

    /** Pede ao Android para avisar quando houver Wi-Fi (também com o app fechado). */
    fun agendar(ctx: Context) = runCatching {
        val js = ctx.getSystemService(JobScheduler::class.java)
        if (js.getPendingJob(JOB) != null) return@runCatching
        js.schedule(JobInfo.Builder(JOB, ComponentName(ctx, EsperaWifiJob::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
            .setPersisted(true)
            .build())
    }.onFailure { Registro.erro(ctx, "Download", "não consegui agendar a espera do Wi-Fi", it) }

    private fun desagendar(ctx: Context) = runCatching { ctx.getSystemService(JobScheduler::class.java).cancel(JOB) }

    /**
     * Começa os que esperavam o Wi-Fi (se já houver Wi-Fi ou a opção estiver desligada).
     * [deFundo]: chamado com o app fechado — se o Android não deixar começar daí, avisa
     * numa notificação e espera um toque.
     */
    fun retomar(ctx: Context, deFundo: Boolean): Int {
        val lista = aguardando(ctx)
        if (lista.isEmpty()) { desagendar(ctx); limparAviso(ctx); return 0 }
        if (ligado(ctx) && !naWifi(ctx)) { agendar(ctx); return 0 }
        Registro.info(ctx, "Download", "Wi-Fi conectado: começando ${lista.size} download(s) que esperavam" + if (deFundo) " (app fechado)" else "")
        val n = BaixarService.tentarDeNovo(ctx, lista, deFundo)
        val sobraram = aguardando(ctx).size
        if (sobraram > 0 && deFundo) avisarToque(ctx, sobraram) else limparAviso(ctx)
        if (sobraram == 0) desagendar(ctx)
        return n
    }

    /** Baixa agora mesmo pelos dados (só estes pedidos; a opção continua ligada). */
    fun liberarAgora(ctx: Context, itens: List<Downloads.Item>): Int {
        val alvo = itens.filter { it.status == Downloads.AGUARDANDO_WIFI && it.pedido != null }
        alvo.forEach { d ->
            val p = runCatching { JSONObject(d.pedido!!) }.getOrNull() ?: return@forEach
            p.put("dados", true)
            Downloads.alterar(ctx, d.id) { it.pedido = p.toString() }
        }
        if (alvo.isNotEmpty()) Registro.info(ctx, "Download", "baixar agora pelos dados: ${alvo.size} aula(s)")
        val n = BaixarService.tentarDeNovo(ctx, alvo.mapNotNull { Downloads.obter(ctx, it.id) })
        if (aguardando(ctx).isEmpty()) { desagendar(ctx); limparAviso(ctx) }
        return n
    }

    private fun avisarToque(ctx: Context, n: Int) = runCatching {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel(CANAL, "Downloads", NotificationManager.IMPORTANCE_LOW))
        val abrir = PendingIntent.getActivity(ctx, NOTIF,
            Intent(ctx, DownloadsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        nm.notify(NOTIF, NotificationCompat.Builder(ctx, CANAL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Wi-Fi conectado")
            .setContentText(if (n == 1) "1 aula esperando — toque para baixar" else "$n aulas esperando — toque para baixar")
            .setContentIntent(abrir).setAutoCancel(true).build())
    }

    private fun limparAviso(ctx: Context) = runCatching { ctx.getSystemService(NotificationManager::class.java).cancel(NOTIF) }
}

/** Roda quando há rede não cobrada (Wi-Fi), mesmo com o app fechado: começa a fila que esperava. */
class EsperaWifiJob : JobService() {
    override fun onStartJob(params: JobParameters?): Boolean {
        Thread {
            runCatching { SoWifi.retomar(applicationContext, deFundo = true) }
                .onFailure { Registro.erro(applicationContext, "Download", "retomar no Wi-Fi", it) }
            jobFinished(params, false)
        }.start()
        return true
    }
    override fun onStopJob(params: JobParameters?) = false
}
