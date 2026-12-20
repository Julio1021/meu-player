package com.meuapp.player

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.provider.MediaStore
import android.webkit.CookieManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Baixa videoaulas e salva como .mp4 na galeria (Filmes/Meu Player).
 * Aceita arquivo direto (.mp4) ou HLS (.m3u8) sem criptografia ou com AES-128.
 * Tudo fica registrado em [Downloads], inclusive o motivo detalhado de falhas.
 *
 * O "pedido" é um JSON: { titulo, src, ua, referer, m3u8:[...], mpd:[...],
 * cabecalhos:{ host:{ nome:valor } } } — m3u8/mpd do mais recente ao mais antigo.
 */
class BaixarService : Service() {

    companion object {
        private const val CANAL = "downloads"
        private const val ID_PROGRESSO = 1
        private val cancelados: MutableSet<String> = ConcurrentHashMap.newKeySet()

        /** Downloads realmente em execução neste processo (some se o app fechar). */
        val ativos: MutableSet<String> = ConcurrentHashMap.newKeySet()

        @Volatile private var vigiaInstalada = false

        fun iniciar(ctx: Context, pedido: JSONObject, idExistente: String? = null, deFundo: Boolean = false): String {
            val id = idExistente ?: UUID.randomUUID().toString()
            // "Baixar só no Wi-Fi": nos dados móveis a aula fica na fila, esperando o Wi-Fi
            val esperar = SoWifi.deveEsperar(ctx, pedido)
            if (!esperar) ativos += id
            Downloads.salvar(ctx, Downloads.Item(
                id = id,
                titulo = pedido.optString("titulo", "videoaula"),
                status = if (esperar) Downloads.AGUARDANDO_WIFI else Downloads.BAIXANDO,
                pedido = pedido.toString(),
                criado = Downloads.obter(ctx, id)?.criado ?: System.currentTimeMillis()
            ))
            if (esperar) { SoWifi.agendar(ctx); return id }
            val i = Intent(ctx, BaixarService::class.java).putExtra("id", id)
            try {
                ContextCompat.startForegroundService(ctx, i)
            } catch (e: Exception) {
                ativos -= id
                if (deFundo) {
                    // com o app fechado o Android pode não deixar começar: continua esperando (um toque no aviso começa)
                    Downloads.alterar(ctx, id) { it.status = Downloads.AGUARDANDO_WIFI }
                    return id
                }
                // o Android não deixou começar agora (app fora da tela): não fica "na fila" para sempre
                Downloads.alterar(ctx, id) {
                    it.status = Downloads.FALHOU
                    it.erro = "O Android não deixou começar o download com o app fechado. Toque em \"Tentar de novo\"."
                }
                Registro.erro(ctx, "Download", "não consegui iniciar o serviço de download", e)
            }
            return id
        }

        fun cancelar(id: String) { cancelados += id }

        @Volatile private var retomou = false

        /**
         * Downloads que ficaram no meio porque o Android fechou o app: continuam sozinhos
         * (uma vez por abertura do app, com ele na tela), na ordem em que foram pedidos.
         */
        fun retomarInterrompidos(ctx: Context) {
            if (retomou) return
            retomou = true
            val parados = Downloads.lista(ctx).filter { it.interrompido() && it.pedido != null }
            if (parados.isEmpty()) return
            Registro.info(ctx, "Download", "continuando ${parados.size} download(s) interrompido(s)")
            tentarDeNovo(ctx, parados)
        }

        /** Tenta de novo (na ordem em que foram pedidos); os diretos continuam de onde pararam. */
        fun tentarDeNovo(ctx: Context, itens: List<Downloads.Item>, deFundo: Boolean = false): Int {
            var n = 0
            // capítulos: do primeiro ao último vídeo (como na tela); avulsos: na ordem em que foram pedidos
            val (dePlaylist, avulsos) = itens.partition { d ->
                runCatching { JSONObject(d.pedido ?: "{}").optString("playlist_capitulo").isNotBlank() }.getOrDefault(false)
            }
            (dePlaylist.sortedByDescending { it.criado } + avulsos.sortedBy { it.criado }).forEach { d ->
                val p = d.pedido?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return@forEach
                runCatching { iniciar(ctx, p, d.id, deFundo); n++ }
                    .onFailure { Registro.erro(ctx, "Download", "não consegui recomeçar \"${d.titulo.take(60)}\"", it) }
            }
            return n
        }

        /** Envia uma aula já baixada para o pCloud. */
        fun enviarNuvem(ctx: Context, id: String) {
            Downloads.alterar(ctx, id) { it.nuvem = "enviando"; it.nuvemProgresso = 0; it.nuvemErro = null }
            ativos += "nuvem:$id"
            ContextCompat.startForegroundService(ctx,
                Intent(ctx, BaixarService::class.java).putExtra("id", id).putExtra("nuvem", true))
        }

        /** Envia uma aula já baixada para o VK. */
        fun enviarVk(ctx: Context, id: String) {
            Downloads.alterar(ctx, id) { it.vk = "enviando"; it.vkProgresso = 0; it.vkErro = null }
            ativos += "vk:$id"
            ContextCompat.startForegroundService(ctx,
                Intent(ctx, BaixarService::class.java).putExtra("id", id).putExtra("vk", true))
        }

        /** Envia uma aula já baixada para o OK.ru. */
        fun enviarOk(ctx: Context, id: String) {
            Downloads.alterar(ctx, id) { it.ok = "enviando"; it.okProgresso = 0; it.okErro = null }
            ativos += "ok:$id"
            ContextCompat.startForegroundService(ctx,
                Intent(ctx, BaixarService::class.java).putExtra("id", id).putExtra("ok", true))
        }

        fun nomeSeguro(s: String): String =
            s.replace(Regex("[\\\\/:*?\"<>|\\n\\r\\t]"), " ")
                .replace(Regex("\\s+"), " ").trim().take(90).ifEmpty { "videoaula" }
    }

    private open class Cancelado(m: String = "cancelado") : IOException(m)

    /** Saiu do Wi-Fi com "Baixar só no Wi-Fi" ligado: para e espera (o que já baixou fica guardado). */
    private class EsperaWifi : Cancelado("esperando o Wi-Fi")

    private class Tarefa(val id: String, val titulo: String, val p: JSONObject, val log: StringBuilder) {
        val ua: String = p.optString("ua")
        val referer: String = p.optString("referer")
        fun anota(s: String) { log.append(s).append('\n') }
    }

    private val executor = Executors.newSingleThreadExecutor()
    private val pendentes = AtomicInteger(0)

    /**
     * Tarefas esperando ou rodando na fila, como "dl:<id>", "vk:<id>"… Quem foi apagado da lista
     * ou cancelado continua aqui até a vez dele (aí é descartado na hora), mas não conta como "na fila".
     */
    private val naFila: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Cancelado ou apagado da lista: nem começa (sem preparar nada, sem internet). */
    private fun descartado(id: String) = id in cancelados || Downloads.obter(this, id) == null

    /** Quantas tarefas ainda vão rodar de verdade (sem as apagadas que esperam a vez de sair). */
    private fun aFazer(): Int {
        if (naFila.isEmpty()) return pendentes.get()
        // a barra de progresso pede isto a todo instante: confere a lista no máximo a cada meio segundo
        val agora = System.currentTimeMillis()
        if (agora - mortasEm > 500) {
            val existentes = Downloads.ids(this)
            mortas = naFila.count { c -> c.substringAfter(':').let { it in cancelados || it !in existentes } }
            mortasEm = agora
        }
        return (pendentes.get() - mortas).coerceAtLeast(0)
    }
    @Volatile private var mortas = 0
    @Volatile private var mortasEm = 0L

    /** Põe uma tarefa na fila contando e tirando da contagem quando termina (ou é descartada). */
    private fun naFilaExecutar(chave: String, bloco: () -> Unit) {
        naFila += chave
        pendentes.incrementAndGet()
        executor.execute {
            try { bloco() } finally {
                naFila.remove(chave)
                if (pendentes.decrementAndGet() == 0) encerrar()
            }
        }
    }
    /** Último pedido recebido: só para o serviço se não chegou outro depois (evita perder um pedido novo). */
    @Volatile private var ultimoPedido = 0
    private val nm by lazy { getSystemService(NotificationManager::class.java) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        // Se o app fechar por erro durante um download, registra o motivo nele.
        if (!vigiaInstalada) instalarVigia()
        // Limpa restos de downloads, menos o pedaço já baixado dos que falharam ou foram
        // interrompidos (até 3 dias): "Tentar de novo" continua de onde parou.
        val guardar = Downloads.lista(this).filter { it.status == Downloads.FALHOU || it.status == Downloads.BAIXANDO ||
            it.status == Downloads.AGUARDANDO_WIFI }.map { it.id }.toSet()
        cacheDir.listFiles()?.filter { it.name.startsWith("dl_") }?.forEach { d ->
            val id = d.name.removePrefix("dl_")
            val velho = System.currentTimeMillis() - d.lastModified() > 3 * 24 * 3600_000L
            if (id !in ativos && (id !in guardar || velho)) d.deleteRecursively()
        }
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel(CANAL, "Downloads", NotificationManager.IMPORTANCE_LOW)
            )
        }
        // "Baixar só no Wi-Fi": percebe na hora quando a rede vira dados móveis
        emDados = !SoWifi.naWifi(this)
        runCatching {
            getSystemService(android.net.ConnectivityManager::class.java).registerDefaultNetworkCallback(vigiaRede)
        }
    }

    @Volatile private var emDados = false
    private val vigiaRede = object : android.net.ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(n: android.net.Network, caps: android.net.NetworkCapabilities) {
            emDados = !caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        }
        override fun onLost(n: android.net.Network) { emDados = !SoWifi.naWifi(this@BaixarService) }
    }

    /** Cancelou? Saiu do Wi-Fi (com a opção ligada)? Chamado ao longo do download. */
    private fun checar(t: Tarefa) {
        if (t.id in cancelados) throw Cancelado()
        if (emDados && SoWifi.ligado(this) && !SoWifi.liberado(t.p) && SoWifi.usaInternet(t.p)) esperarWifi(t)
    }

    /**
     * Saiu do Wi-Fi no meio: espera alguns minutos (Wi-Fi que piscou, troca de cômodo);
     * se não voltar, para e deixa a aula "Aguardando Wi-Fi" — o agendamento continua sozinho.
     */
    private fun esperarWifi(t: Tarefa) {
        if (SoWifi.naWifi(this)) { emDados = false; return }
        t.anota("Saiu do Wi-Fi: esperando o Wi-Fi voltar (Baixar só no Wi-Fi)")
        nm.notify(ID_PROGRESSO, NotificationCompat.Builder(this, CANAL)
            .setSmallIcon(android.R.drawable.stat_sys_download).setContentTitle(t.titulo)
            .setContentText("Nos dados móveis — continua quando o Wi-Fi voltar")
            .setProgress(0, 0, true).setOngoing(true).setOnlyAlertOnce(true)
            .setContentIntent(abrirTela(null)).build())
        val limite = System.currentTimeMillis() + 5 * 60_000L
        while (System.currentTimeMillis() < limite) {
            if (t.id in cancelados) throw Cancelado()
            // desligou a opção ou liberou pelos dados enquanto esperava
            if (!SoWifi.ligado(this)) return
            if (SoWifi.liberado(Downloads.obter(this, t.id)?.pedido?.let { runCatching { JSONObject(it) }.getOrNull() })) { t.p.put("dados", true); return }
            if (SoWifi.naWifi(this)) { emDados = false; t.anota("Wi-Fi voltou"); return }
            Thread.sleep(2000)
        }
        throw EsperaWifi()
    }

    private fun instalarVigia() {
        vigiaInstalada = true
        val ctx = applicationContext
        val anterior = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { th, e ->
            runCatching {
                val pilha = e.stackTraceToString().lines().take(14).joinToString("\n")
                ativos.toList().forEach { id ->
                    Downloads.alterar(ctx, id) {
                        it.status = Downloads.FALHOU
                        it.erro = "O app fechou durante o download (${e.javaClass.simpleName})."
                        it.detalhes = (it.detalhes ?: "") + "\nFECHAMENTO na thread ${th.name}:\n$pilha"
                    }
                }
            }
            anterior?.uncaughtException(th, e)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ultimoPedido = startId
        val id = intent?.getStringExtra("id")
        val item = id?.let { Downloads.obter(this, it) }
        ServiceCompat.startForeground(
            this, ID_PROGRESSO, notifProgresso(item?.titulo ?: "Download", 0, 0),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        )
        segurarAcordado(true)
        if (intent?.getBooleanExtra("ok", false) == true && item != null) {
            naFilaExecutar("ok:${item.id}") {
                try { if (!descartado(item.id)) enviarOk(item.id) } finally { ativos.remove("ok:${item.id}") }
            }
            return START_NOT_STICKY
        }
        if (intent?.getBooleanExtra("vk", false) == true && item != null) {
            naFilaExecutar("vk:${item.id}") {
                try { if (!descartado(item.id)) enviarVk(item.id) } finally { ativos.remove("vk:${item.id}") }
            }
            return START_NOT_STICKY
        }
        if (intent?.getBooleanExtra("nuvem", false) == true && item != null) {
            naFilaExecutar("nuvem:${item.id}") {
                try { if (!descartado(item.id)) enviarNuvem(item.id) } finally { ativos.remove("nuvem:${item.id}") }
            }
            return START_NOT_STICKY
        }
        val pedido = item?.pedido?.let { runCatching { JSONObject(it) }.getOrNull() }
        if (item == null || pedido == null) {
            if (pendentes.get() == 0) encerrar()
            return START_NOT_STICKY
        }
        cancelados.remove(item.id)
        ativos += item.id
        naFilaExecutar("dl:${item.id}") { executar(Tarefa(item.id, item.titulo, pedido, StringBuilder())) }
        return START_NOT_STICKY
    }

    private fun executar(t: Tarefa) {
        // apagado ou cancelado enquanto esperava a vez: sai da fila na hora, sem preparar nada
        if (descartado(t.id)) {
            cancelados.remove(t.id)
            ativos.remove(t.id)
            Downloads.remover(this, t.id)
            Miniaturas.apagar(this, t.id)
            return
        }
        try {
            t.anota("Meu Player ${versaoApp(this)} · Android ${Build.VERSION.RELEASE} · ${Build.MODEL}")
            // estava na fila e a rede virou dados móveis: nem começa (espera o Wi-Fi)
            if (SoWifi.deveEsperar(this, t.p)) throw EsperaWifi()
            val (uri, tamanho) = baixar(t)
            Downloads.alterar(this, t.id) {
                it.status = Downloads.CONCLUIDO; it.progresso = 100
                it.uri = uri.toString(); it.tamanho = tamanho
                it.erro = null; it.detalhes = t.log.toString()
            }
            runCatching { Miniaturas.gerarAgora(this, t.id, uri) }
            // capítulo inteiro na fila: um aviso só, no fim (e não um por vídeo)
            val daPlaylist = t.p.optString("playlist_slug").isNotBlank()
            if (!daPlaylist) notifFim(t, "Download concluído — toque para assistir", true)
            else if (aFazer() <= 1) notifFim(Tarefa(t.id, t.p.optString("playlist_nome").ifBlank { "Capítulo" }, t.p, t.log),
                "Downloads do capítulo concluídos", true)
            // VK antes do pCloud: se o pCloud estiver para apagar do celular, o VK já recebeu
            Registro.info(this, "Download", "concluído: ${t.titulo.take(70)}")
            // um problema nos envios não pode marcar como falho um download que deu certo
            runCatching { depoisDeBaixar(t.id) }.onFailure { e -> Registro.erro(this, "Envio", "depois do download de \"${t.titulo.take(60)}\"", e) }
        } catch (e: EsperaWifi) {
            Downloads.alterar(this, t.id) {
                it.status = Downloads.AGUARDANDO_WIFI; it.erro = null
                it.detalhes = t.log.toString()
            }
            Registro.info(this, "Download", "esperando o Wi-Fi: ${t.titulo.take(70)}")
            SoWifi.agendar(this)
        } catch (e: Cancelado) {
            Downloads.remover(this, t.id)
        } catch (e: Throwable) {
            if (esgotado) { ativos.remove(t.id); return }
            t.anota("ERRO: ${e.javaClass.simpleName}: ${e.message}")
            e.stackTrace.take(4).forEach { t.anota("  em $it") }
            val msg = if (e is Aviso) (e.message ?: "falha") else "Erro inesperado (${e.message ?: e.javaClass.simpleName})"
            Downloads.alterar(this, t.id) {
                it.status = Downloads.FALHOU; it.erro = msg; it.detalhes = t.log.toString()
            }
            Registro.erro(this, "Download", "\"${t.titulo.take(60)}\": $msg", if (e is Aviso) null else e)
            notifFim(t, "Falhou: $msg", false)
        } finally {
            cancelados.remove(t.id)
            ativos.remove(t.id)
        }
    }

    private val principal = android.os.Handler(android.os.Looper.getMainLooper())

    /** Para o serviço — na thread principal, a mesma dos pedidos novos, para nunca cruzar com um que acabou de chegar. */
    private fun encerrar() {
        principal.post {
            // um pedido novo chegou enquanto este terminava: o serviço continua (e a fila não é perdida)
            if (pendentes.get() > 0) return@post
            segurarAcordado(false)
            if (stopSelfResult(ultimoPedido)) ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        }
    }

    override fun onDestroy() {
        runCatching { getSystemService(android.net.ConnectivityManager::class.java).unregisterNetworkCallback(vigiaRede) }
        executor.shutdownNow()
        segurarAcordado(false)
        super.onDestroy()
    }

    // ---- celular acordado enquanto baixa (com a tela apagada o Android desliga o processador e o Wi-Fi)
    private var trava: android.os.PowerManager.WakeLock? = null
    private var travaWifi: android.net.wifi.WifiManager.WifiLock? = null

    @Synchronized
    private fun segurarAcordado(sim: Boolean) {
        if (sim) {
            if (trava?.isHeld != true) trava = runCatching {
                getSystemService(android.os.PowerManager::class.java)
                    .newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "MeuPlayer:baixar")
                    .apply { setReferenceCounted(false); acquire(6 * 3600_000L) }
            }.getOrNull()
            if (travaWifi?.isHeld != true) travaWifi = runCatching {
                @Suppress("DEPRECATION")
                val modo = if (Build.VERSION.SDK_INT >= 29) android.net.wifi.WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                    else android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF
                (applicationContext.getSystemService(Context.WIFI_SERVICE) as android.net.wifi.WifiManager)
                    .createWifiLock(modo, "MeuPlayer:baixar").apply { setReferenceCounted(false); acquire() }
            }.getOrNull()
        } else {
            runCatching { trava?.takeIf { it.isHeld }?.release() }
            runCatching { travaWifi?.takeIf { it.isHeld }?.release() }
            trava = null; travaWifi = null
        }
    }

    /** O Android 15 limita o tempo de serviço de transferência: para sem marcar falha (continua ao abrir o app). */
    @Volatile private var esgotado = false

    override fun onTimeout(startId: Int, fgsType: Int) {
        esgotado = true
        Registro.info(this, "Download", "o Android pediu para pausar os downloads (tempo-limite); continuam ao abrir o app")
        executor.shutdownNow()
        segurarAcordado(false)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /** Envios automáticos ao terminar um download: VK (se ligado) e depois pCloud. */
    private fun depoisDeBaixar(id: String) {
        val item = Downloads.obter(this, id) ?: return
        val pedirVk = runCatching { JSONObject(item.pedido ?: "{}").optBoolean("enviar_vk") }.getOrDefault(false)
        if ((VkEnvio.auto(this) || pedirVk) && VkEnvio.conectado(this) && VkEnvio.cabe(item)) {
            if (VkEnvio.redeOk(this)) {
                Downloads.alterar(this, id) { it.vk = "enviando"; it.vkProgresso = 0; it.vkErro = null }
                ativos += "vk:$id"
                try { enviarVk(id) } finally { ativos.remove("vk:$id") }
            } else Downloads.alterar(this, id) { it.vk = "aguardando" }
        }
        val pedirOk = runCatching { JSONObject(item.pedido ?: "{}").optBoolean("enviar_ok") }.getOrDefault(false)
        if ((OkEnvio.auto(this) || pedirOk) && OkEnvio.conectado(this) && OkEnvio.cabe(item)) {
            if (OkEnvio.redeOk(this)) {
                Downloads.alterar(this, id) { it.ok = "enviando"; it.okProgresso = 0; it.okErro = null }
                ativos += "ok:$id"
                try { enviarOk(id) } finally { ativos.remove("ok:$id") }
            } else Downloads.alterar(this, id) { it.ok = "aguardando" }
        }
        // aula que já veio do pCloud não volta para lá (ficaria duplicada)
        val doPcloud = runCatching { PcloudCurso.eh(JSONObject(item.pedido ?: "{}").optString("playlist_slug")) }.getOrDefault(false)
        if (Pcloud.conectado(this) && Pcloud.auto(this) && !doPcloud) {
            // aguardando o Wi-Fi para o VK: o pCloud não pode apagar o arquivo antes
            val esperaVk = Downloads.obter(this, id).let { it?.vk == "aguardando" || it?.ok == "aguardando" }
            Downloads.alterar(this, id) { it.nuvem = "enviando"; it.nuvemProgresso = 0 }
            ativos += "nuvem:$id"
            try { enviarNuvem(id, podeApagar = !esperaVk) } finally { ativos.remove("nuvem:$id") }
        }
    }

    // ---------------------------------------------------------------- VK

    private fun enviarVk(id: String) {
        val item = Downloads.obter(this, id) ?: return
        val uri = item.uri?.let { Uri.parse(it) }
        if (uri == null) {
            Downloads.alterar(this, id) { it.vk = "falhou"; it.vkErro = "O arquivo não está mais no celular." }
            return
        }
        var ultima = 0L
        try {
            val r = VkEnvio.enviar(this, item, uri, { pct ->
                Downloads.alterar(this, id, gravarAgora = false) { it.vkProgresso = pct }
                val agora = System.currentTimeMillis()
                if (agora - ultima > 1000) {
                    ultima = agora
                    nm.notify(ID_PROGRESSO, NotificationCompat.Builder(this, CANAL)
                        .setSmallIcon(android.R.drawable.stat_sys_upload)
                        .setContentTitle(item.titulo)
                        .setContentText("Enviando para o VK… $pct%")
                        .setProgress(100, pct, false)
                        .setOngoing(true).setOnlyAlertOnce(true)
                        .setContentIntent(abrirTela(null))
                        .build())
                }
            }, { id in cancelados })
            // só apaga se o pCloud não precisar mais do arquivo (envio dele já feito ou desligado)
            val atual = Downloads.obter(this, id)
            val pcloudPendente = Pcloud.conectado(this) && Pcloud.auto(this) && atual?.nuvem != "ok"
            var apagou = false
            // o OK.ru ainda vai precisar do arquivo: não apaga
            if (VkEnvio.apagar(this) && !pcloudPendente && !OkEnvio.pendente(this, atual)) {
                apagou = runCatching {
                    if (uri.scheme == "file") File(uri.path!!).delete()
                    else contentResolver.delete(uri, null, null) > 0
                }.getOrDefault(false)
            }
            Registro.info(this, "VK", "enviado: \"${item.titulo.take(60)}\" → lista \"${r.lista}\"" +
                (if (r.pendente) " (o VK ainda está processando — entra na lista daqui a pouco)" else " (conferido na lista)") +
                if (apagou) " (apagado do celular)" else "")
            Downloads.alterar(this, id) {
                it.vk = "ok"; it.vkVideo = r.chave; it.vkLista = r.lista; it.vkProgresso = 100; it.vkErro = null
                if (apagou) it.uri = null
            }
            nm.notify(("vk" + id).hashCode(), NotificationCompat.Builder(this, CANAL)
                .setSmallIcon(android.R.drawable.stat_sys_upload_done)
                .setContentTitle(item.titulo)
                .setContentText("No VK, na lista \"${r.lista}\"" + if (apagou) " (removido do celular)" else "")
                .setContentIntent(abrirTela(null)).setAutoCancel(true).build())
        } catch (e: Exception) {
            Downloads.alterar(this, id) { it.vk = "falhou"; it.vkErro = e.message ?: e.javaClass.simpleName }
            Registro.erro(this, "VK", "envio de \"${item.titulo.take(60)}\" falhou", e)
            nm.notify(("vk" + id).hashCode(), NotificationCompat.Builder(this, CANAL)
                .setSmallIcon(android.R.drawable.stat_notify_error)
                .setContentTitle(item.titulo)
                .setContentText("Falha ao enviar para o VK: ${e.message}")
                .setContentIntent(abrirTela(null)).setAutoCancel(true).build())
        }
    }

    // ---------------------------------------------------------------- OK.ru

    private fun enviarOk(id: String) {
        val item = Downloads.obter(this, id) ?: return
        val uri = item.uri?.let { Uri.parse(it) }
        if (uri == null) {
            Downloads.alterar(this, id) { it.ok = "falhou"; it.okErro = "O arquivo não está mais no celular." }
            return
        }
        var ultima = 0L
        try {
            val r = OkEnvio.enviar(this, item, uri, { pct ->
                Downloads.alterar(this, id, gravarAgora = false) { it.okProgresso = pct }
                val agora = System.currentTimeMillis()
                if (agora - ultima > 1000) {
                    ultima = agora
                    nm.notify(ID_PROGRESSO, NotificationCompat.Builder(this, CANAL)
                        .setSmallIcon(android.R.drawable.stat_sys_upload)
                        .setContentTitle(item.titulo)
                        .setContentText("Enviando para o OK.ru… $pct%")
                        .setProgress(100, pct, false)
                        .setOngoing(true).setOnlyAlertOnce(true)
                        .setContentIntent(abrirTela(null))
                        .build())
                }
            }, { id in cancelados })
            Downloads.alterar(this, id) { it.ok = "ok"; it.okVideo = r.video; it.okAlbum = r.album; it.okProgresso = 100; it.okErro = null }
            // só apaga se ninguém mais precisa do arquivo (VK e pCloud já enviados ou desligados)
            val atual = Downloads.obter(this, id)
            val pedirVk = runCatching { JSONObject(atual?.pedido ?: "{}").optBoolean("enviar_vk") }.getOrDefault(false)
            val vkPendente = atual != null && atual.vk != "ok" && (VkEnvio.auto(this) || pedirVk || atual.vk != null) &&
                VkEnvio.conectado(this) && VkEnvio.cabe(atual)
            val doPcloud = runCatching { PcloudCurso.eh(JSONObject(atual?.pedido ?: "{}").optString("playlist_slug")) }.getOrDefault(false)
            val pcloudPendente = Pcloud.conectado(this) && Pcloud.auto(this) && atual?.nuvem != "ok" && !doPcloud
            var apagou = false
            if (OkEnvio.apagar(this) && !vkPendente && !pcloudPendente) {
                apagou = runCatching {
                    if (uri.scheme == "file") File(uri.path!!).delete()
                    else contentResolver.delete(uri, null, null) > 0
                }.getOrDefault(false)
                if (apagou) Downloads.alterar(this, id) { it.uri = null }
            }
            Registro.info(this, "OK.ru", "enviado: \"${item.titulo.take(60)}\" → \"${r.album}\" (vídeo ${r.video})" + if (apagou) " (apagado do celular)" else "")
            nm.notify(("ok" + id).hashCode(), NotificationCompat.Builder(this, CANAL)
                .setSmallIcon(android.R.drawable.stat_sys_upload_done)
                .setContentTitle(item.titulo)
                .setContentText("No OK.ru, em \"${r.album}\"" + if (apagou) " (removido do celular)" else "")
                .setContentIntent(abrirTela(null)).setAutoCancel(true).build())
        } catch (e: Exception) {
            Downloads.alterar(this, id) { it.ok = "falhou"; it.okErro = e.message ?: e.javaClass.simpleName }
            Registro.erro(this, "OK.ru", "envio de \"${item.titulo.take(60)}\" falhou", e)
            nm.notify(("ok" + id).hashCode(), NotificationCompat.Builder(this, CANAL)
                .setSmallIcon(android.R.drawable.stat_notify_error)
                .setContentTitle(item.titulo)
                .setContentText("Falha ao enviar para o OK.ru: ${e.message}")
                .setContentIntent(abrirTela(null)).setAutoCancel(true).build())
        }
    }

    // ---------------------------------------------------------------- pCloud

    private fun enviarNuvem(id: String, podeApagar: Boolean = true) {
        val item = Downloads.obter(this, id) ?: return
        val uri = item.uri?.let { Uri.parse(it) }
        if (uri == null) {
            Downloads.alterar(this, id) { it.nuvem = "falhou"; it.nuvemErro = "O arquivo não está mais no celular." }
            return
        }
        val nome = nomeSeguro(item.titulo) + if (ehMp4Nome(uri)) ".mp4" else ".ts"
        var ultima = 0L
        try {
            val fileId = Pcloud.enviar(this, uri, nomeArquivo(uri) ?: nome, { pct ->
                Downloads.alterar(this, id, gravarAgora = false) { it.nuvemProgresso = pct }
                val agora = System.currentTimeMillis()
                if (agora - ultima > 1000) {
                    ultima = agora
                    nm.notify(ID_PROGRESSO, NotificationCompat.Builder(this, CANAL)
                        .setSmallIcon(android.R.drawable.stat_sys_upload)
                        .setContentTitle(item.titulo)
                        .setContentText("Enviando para o pCloud… $pct%")
                        .setProgress(100, pct, false)
                        .setOngoing(true).setOnlyAlertOnce(true)
                        .setContentIntent(abrirTela(null))
                        .build())
                }
            }, { id in cancelados })
            var apagou = false
            // não apaga se o VK ainda vai precisar do arquivo (aguardando Wi-Fi ou enviando)
            val vkPendente = Downloads.obter(this, id)?.vk.let { it == "aguardando" || it == "enviando" } ||
                OkEnvio.pendente(this, Downloads.obter(this, id))
            // apaga se o pCloud pede, ou se o VK pedia e já recebeu (ele esperou o pCloud terminar)
            val apagarPeloVk = VkEnvio.apagar(this) && Downloads.obter(this, id)?.vk == "ok" ||
                OkEnvio.apagar(this) && Downloads.obter(this, id)?.ok == "ok"
            if ((Pcloud.apagar(this) || apagarPeloVk) && podeApagar && !vkPendente) {
                apagou = runCatching {
                    if (uri.scheme == "file") File(uri.path!!).delete()
                    else contentResolver.delete(uri, null, null) > 0
                }.getOrDefault(false)
            }
            Registro.info(this, "pCloud", "enviado: \"${item.titulo.take(60)}\"" + if (apagou) " (apagado do celular)" else "")
            Downloads.alterar(this, id) {
                it.nuvem = "ok"; it.nuvemId = fileId; it.nuvemProgresso = 100; it.nuvemErro = null
                if (apagou) it.uri = null
            }
            nm.notify(id.hashCode(), NotificationCompat.Builder(this, CANAL)
                .setSmallIcon(android.R.drawable.stat_sys_upload_done)
                .setContentTitle(item.titulo)
                .setContentText(if (apagou) "Salvo no pCloud (removido do celular)" else "Salvo no pCloud")
                .setContentIntent(abrirTela(null)).setAutoCancel(true).build())
        } catch (e: Exception) {
            Downloads.alterar(this, id) {
                it.nuvem = "falhou"; it.nuvemErro = e.message ?: e.javaClass.simpleName
            }
            Registro.erro(this, "pCloud", "envio de \"${item.titulo.take(60)}\" falhou", e)
            nm.notify(id.hashCode(), NotificationCompat.Builder(this, CANAL)
                .setSmallIcon(android.R.drawable.stat_notify_error)
                .setContentTitle(item.titulo)
                .setContentText("Falha ao enviar para o pCloud: ${e.message}")
                .setContentIntent(abrirTela(null)).setAutoCancel(true).build())
        }
    }

    private fun ehMp4Nome(uri: Uri) = (nomeArquivo(uri) ?: "").endsWith(".mp4")

    private fun nomeArquivo(uri: Uri): String? = runCatching {
        if (uri.scheme == "file") return@runCatching uri.lastPathSegment
        contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    // ---------------------------------------------------------------- escolha

    private fun baixar(t: Tarefa): Pair<Uri, Long> {
        // arquivo escolhido no celular ou no Google Drive (content://): copia para a galeria
        if (t.p.optString("src").startsWith("content://")) return copiarLocal(t, Uri.parse(t.p.optString("src")))
        // Focus Concursos: o endereço do app vira a lista HLS atual do Panda, com a origem que o Panda aceita
        val origemFocus = t.p.optString("src").takeIf { Focus.ehPseudo(it) }
        if (origemFocus != null) {
            t.p.put("src", Focus.listaReal(this, origemFocus)).put("referer", Focus.refererPanda(this))
            t.anota("Lista do Panda (Focus) obtida")
        }
        val h = HlsCliente(t.p) { t.anota(it) }
        var src = t.p.optString("src")
        // máxima com várias fontes do site (Estratégia) e nenhuma conferida ainda no player:
        // compara o tamanho dos arquivos e baixa o maior (o rótulo do site nem sempre é a qualidade real)
        if (t.p.optString("nivel") == Qualidade.MAX && t.p.has("fontes") && !t.p.has("fonte_aprendida") && !t.p.optBoolean("fonte_escolhida")) runCatching {
            val a = t.p.getJSONArray("fontes")
            val medidas = (0 until a.length()).mapNotNull { i ->
                val f = a.optJSONArray(i) ?: return@mapNotNull null
                val u = f.optString(1)
                if (CursoApi.ehHls(u)) return@mapNotNull null
                val tam = runCatching { CursoApi.tamanhoRemoto(this, u) }.getOrDefault(0L)
                Triple(f.optString(0), u, tam).takeIf { tam > 0 }
            }
            medidas.maxByOrNull { it.third }?.let { (r, u, tam) ->
                t.anota("Fontes do site: " + medidas.joinToString(" · ") { "${it.first} ${it.third / 1048576} MB" } + " → baixando \"$r\"")
                if (u != src) { src = u; t.p.put("src", u) }
                // guarda a escolha (se o download for retomado, continua do mesmo arquivo)
                t.p.put("fonte_escolhida", true)
                Registro.info(this, "Download", "máxima: \"${t.p.optString("titulo").take(50)}\" — " +
                    medidas.joinToString(" · ") { "${it.first} ${it.third / 1048576} MB" } + " → maior: \"$r\" (${tam / 1048576} MB)")
            }
        }
        val origem = origemFocus ?: src
        // vídeo da playlist do Concursos: o link assinado vence; renova antes de baixar
        val ecSlug = t.p.optString("playlist_slug")
        if (CursoApi.ehConcursos(ecSlug)) runCatching {
            val novo = CursoApi.renovarLink(this, ecSlug, t.p.optString("playlist_capitulo"), src)
            if (novo != src) { t.anota("Link do vídeo renovado"); src = novo; t.p.put("src", novo) }
        }
        // VK Vídeo: o endereço do app vira o link atual do arquivo .mp4
        if (Ok.ehPseudo(src)) {
            src = Ok.resolver(this, src); t.p.put("src", src); t.anota("Link do OK.ru obtido")
        }
        if (Vk.ehPseudo(src)) {
            src = Vk.resolver(this, src); t.p.put("src", src); t.anota("Link do VK obtido")
        }
        // Gran Cursos: o endereço do app vira o link atual do .mp4 na qualidade pedida
        if (Gran.ehPseudo(src)) {
            src = Gran.resolver(this, src); t.p.put("src", src); t.anota("Link do Gran obtido")
            runCatching { t.anota(Gran.explicar(this, origem, src)) }
        }
        // Direção Concursos: o endereço do app vira o link atual do vídeo (aula com cadeado não baixa)
        if (Direcao.ehPseudo(src)) {
            val hls = src.endsWith(".m3u8")
            src = Direcao.resolver(this, src).let { if (hls) CursoApi.marcarHls(it) else it }
            t.p.put("src", src).put("referer", "${Direcao.SITE}/"); t.anota("Link do Direção Concursos obtido")
        }
        if (PcloudCurso.ehPseudo(src)) {
            src = try { PcloudCurso.resolver(this, src, paraBaixar = true) }
                catch (e: PcloudCurso.TrocarParaArquivo) {
                    t.anota("pCloud: em partes indisponível, baixando o arquivo convertido")
                    PcloudCurso.resolver(this, PcloudCurso.semPartesUrl(src), paraBaixar = true)
                }
            t.p.put("src", src); t.anota("Link do pCloud obtido")
        }
        t.anota("Fonte do <video>: " + if (src.isEmpty()) "(vazia)" else h.curto(src))
        t.anota("Playlists HLS vistas: ${h.lista("m3u8").size} · DASH vistas: ${h.lista("mpd").size}")
        val hosts = t.p.optJSONObject("cabecalhos")?.keys()?.asSequence()?.joinToString()
        t.anota("Cabeçalhos capturados de: " + (hosts?.ifEmpty { null } ?: "nenhum"))

        // vídeo em partes por link assinado do site (sem ".m3u8" no fim): troca pelo endereço final da lista
        var srcHls = CursoApi.ehHls(src)
        if (srcHls && src.contains("/materiais/sign/")) runCatching {
            val f = CursoApi.enderecoFinal(this, src.removeSuffix(CursoApi.MARCA_HLS))
            if (f != src) { src = f; t.p.put("src", f); t.anota("Lista do vídeo liberada pelo site") }
        }
        if (srcHls) t.p.put("src_hls", true)
        val semQuery = src.substringBefore('#').substringBefore('?').lowercase()
        if (semQuery.endsWith(".m3u8")) srcHls = true
        val variante = t.p.optString("variante")
        val modoDireto = t.p.optJSONArray("juntar") == null && variante.isEmpty() &&
            src.startsWith("http") && !srcHls && !semQuery.endsWith(".mpd")
        // arquivo direto: o pedaço de uma tentativa anterior fica (continua de onde parou)
        val tmp = File(cacheDir, "dl_" + t.id).apply { if (!modoDireto) deleteRecursively(); mkdirs() }
        if (modoDireto) {
            // o pedaço guardado só vale para o mesmo vídeo na mesma qualidade
            val marca = File(tmp, "origem")
            val esta = origem.substringBefore('?') + "|" + t.p.optString("nivel")
            if (runCatching { marca.readText() }.getOrNull() != esta) {
                tmp.listFiles()?.forEach { it.delete() }
                runCatching { marca.writeText(esta) }
            } else if (File(tmp, "video").exists()) t.anota("Continuando de ${File(tmp, "video").length() / 1048576} MB já baixados")
        }
        var guardarPedaco = false
        try {
            t.p.optJSONArray("juntar")?.let { return juntarVideos(t, h, it, tmp) }
            return when {
                variante.isNotEmpty() -> hls(t, h, variante, t.p.optString("audio").ifEmpty { null }, tmp)
                modoDireto -> try {
                    direto(t, h, src, tmp) { linkNovo(t, origem) }
                } catch (e: EsperaWifi) { guardarPedaco = true; throw e
                } catch (e: Cancelado) { throw e } catch (e: Throwable) { guardarPedaco = true; throw e }
                h.lista("m3u8").isNotEmpty() || srcHls -> {
                    val vs = h.analisar()   // da melhor para a pior
                    // econômica: a melhor até 480p; economia máxima: a menor que houver
                    val v = when (t.p.optString("nivel")) {
                        Qualidade.ECO -> vs.firstOrNull { it.altura in 1..480 } ?: vs.last()
                        Qualidade.MIN -> vs.last()
                        else -> vs.first()
                    }
                    if (vs.size > 1) t.anota("Qualidade escolhida: ${v.rotulo()}")
                    hls(t, h, v.url, v.audio, tmp)
                }
                h.lista("mpd").isNotEmpty() -> throw Aviso("Este vídeo usa o formato DASH, que o app ainda não baixa.")
                else -> throw Aviso("Não achei o endereço do vídeo. Dê play, deixe tocar uns segundos e tente de novo.")
            }
        } finally {
            if (!guardarPedaco) tmp.deleteRecursively()
        }
    }

    /**
     * Vídeo escolhido no seletor do Android (Google Drive, Downloads, cartão…): o próprio
     * app de origem entrega o arquivo (o Drive baixa na hora); o app copia com progresso.
     */
    private fun copiarLocal(t: Tarefa, uri: Uri): Pair<Uri, Long> {
        t.anota("Modo: arquivo escolhido no celular/Drive")
        val cr = contentResolver
        val nome = t.p.optString("nome_arquivo").ifBlank { nomeSeguro(t.titulo) + ".mp4" }
        val mime = t.p.optString("mime").takeIf { it.startsWith("video/") } ?: runCatching { cr.getType(uri) }.getOrNull()
            ?.takeIf { it.startsWith("video/") } ?: "video/mp4"
        val total = t.p.optLong("tamanho", -1L).takeIf { it > 0 }
            ?: runCatching { cr.openAssetFileDescriptor(uri, "r")?.use { it.length } }.getOrNull()?.takeIf { it > 0 } ?: -1L
        if (total > 0) {
            val livre = runCatching { android.os.StatFs(cacheDir.path).availableBytes }.getOrDefault(Long.MAX_VALUE)
            if (livre < total * 2 + 50L * 1048576)
                throw Aviso("Falta espaço no celular: este vídeo precisa de uns ${(total * 2 + 50L * 1048576) / 1048576} MB livres (há ${livre / 1048576} MB).")
        }
        val tmp = File(cacheDir, "dl_" + t.id).apply { deleteRecursively(); mkdirs() }
        try {
            val dest = File(tmp, "video")
            val ent = try { cr.openInputStream(uri) } catch (e: SecurityException) {
                throw Aviso("O app perdeu o acesso a este arquivo. Escolha o vídeo de novo.")
            } catch (e: java.io.FileNotFoundException) {
                throw Aviso("O arquivo não foi encontrado (foi apagado ou movido?). Escolha de novo.")
            } ?: throw Aviso("Não consegui abrir o arquivo.")
            var lidos = 0L
            var ultima = 0L
            ent.use { inp ->
                FileOutputStream(dest).use { out ->
                    val buf = ByteArray(256 * 1024)
                    while (true) {
                        checar(t)
                        val n = inp.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        lidos += n
                        val agora = System.currentTimeMillis()
                        if (agora - ultima > 1000) {
                            ultima = agora
                            progresso(t, if (total > 0) (lidos * 100 / total).toInt().coerceAtMost(99) else 0,
                                if (total > 0) "${lidos / 1048576} de ${total / 1048576} MB" else "${lidos / 1048576} MB")
                        }
                    }
                }
            }
            if (lidos == 0L) throw Aviso("O arquivo veio vazio.")
            t.anota("Copiado: ${lidos / 1048576} MB")
            return salvarNaGaleria(dest, nome, mime)
        } finally {
            tmp.deleteRecursively()
        }
    }

    /** Pede de novo o link do vídeo (o anterior venceu): VK, Gran e Estratégia Concursos. */
    private fun linkNovo(t: Tarefa, origem: String): String? = runCatching {
        when {
            Ok.ehPseudo(origem) -> { Ok.esquecer(origem); Ok.resolver(this, origem) }
            Vk.ehPseudo(origem) -> { Vk.esquecer(origem); Vk.resolver(this, origem) }
            Gran.ehPseudo(origem) -> { Gran.esquecer(origem); Gran.resolver(this, origem) }
            Focus.ehPseudo(origem) -> { Focus.esquecer(origem); Focus.listaReal(this, origem) }
            Direcao.ehPseudo(origem) -> { Direcao.esquecer(origem); Direcao.resolver(this, origem) }
            PcloudCurso.ehPseudo(origem) -> { PcloudCurso.esquecer(origem); PcloudCurso.resolver(this, PcloudCurso.semPartesUrl(origem), paraBaixar = true) }
            CursoApi.ehConcursos(t.p.optString("playlist_slug")) ->
                CursoApi.renovarLink(this, t.p.optString("playlist_slug"), t.p.optString("playlist_capitulo"), origem)
            else -> null
        }
    }.onFailure { t.anota("Não consegui um link novo: ${it.message}") }.getOrNull()?.also { t.anota("Link do vídeo renovado") }

    // ---------------------------------------------------------------- rede

    private fun temInternet(): Boolean = runCatching {
        val cm = getSystemService(android.net.ConnectivityManager::class.java) ?: return true
        val n = cm.activeNetwork ?: return false
        cm.getNetworkCapabilities(n)?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }.getOrDefault(true)

    /** Sem internet: espera ela voltar (até 30 min), com aviso na notificação, e segue de onde parou. */
    private fun esperarRede(t: Tarefa) {
        // caiu porque saiu do Wi-Fi: com "Baixar só no Wi-Fi", não continua pelos dados
        if (SoWifi.ligado(this) && !SoWifi.liberado(t.p) && SoWifi.usaInternet(t.p) && SoWifi.nosDados(this)) { emDados = true; esperarWifi(t) }
        if (temInternet()) return
        t.anota("Sem internet: aguardando a conexão voltar")
        nm.notify(ID_PROGRESSO, NotificationCompat.Builder(this, CANAL)
            .setSmallIcon(android.R.drawable.stat_sys_download).setContentTitle(t.titulo)
            .setContentText("Sem internet — continua sozinho quando a conexão voltar")
            .setProgress(0, 0, true).setOngoing(true).setOnlyAlertOnce(true)
            .setContentIntent(abrirTela(null)).build())
        val limite = System.currentTimeMillis() + 30 * 60_000L
        while (!temInternet()) {
            if (t.id in cancelados) throw Cancelado()
            if (System.currentTimeMillis() > limite)
                throw Aviso("Ficou sem internet por 30 minutos. Toque em \"Tentar de novo\" — continua de onde parou.")
            Thread.sleep(3000)
        }
        t.anota("Internet voltou")
    }

    private fun getComRetentativa(h: HlsCliente, url: String, t: Tarefa): ByteArray {
        var erro: IOException? = null
        val esperas = longArrayOf(1, 2, 4, 8, 15, 30)
        repeat(esperas.size + 1) { n ->
            checar(t)
            try {
                return h.get(url, anotar = false)
            } catch (e: Aviso) {
                throw e
            } catch (e: IOException) {
                erro = e
                if (n == esperas.size) return@repeat
                esperarRede(t)
                Thread.sleep(esperas[n] * 1000)
            }
        }
        t.anota("Segmento falhou ${esperas.size + 1}x: ${h.curto(url)}")
        throw erro ?: IOException("falha de rede")
    }

    // ---------------------------------------------------------------- arquivo direto

    private fun direto(t: Tarefa, h: HlsCliente, url: String, tmp: File, renovar: () -> String?): Pair<Uri, Long> {
        t.anota("Modo: arquivo direto")
        val dest = File(tmp, "video")
        // velocidade média dos últimos ~10 s, para mostrar quanto falta
        val amostras = ArrayDeque<Pair<Long, Long>>()
        baixarArquivo(t, h, url, dest, renovar) { lidos, total ->
            val agora = System.currentTimeMillis()
            if (amostras.isNotEmpty() && lidos < amostras.last().second) amostras.clear()   // recomeçou
            amostras.addLast(agora to lidos)
            while (amostras.size > 2 && agora - amostras.first().first > 10_000) amostras.removeFirst()
            val (t0, b0) = amostras.first()
            val bps = if (agora - t0 >= 2000) (lidos - b0) * 1000 / (agora - t0) else 0L
            val extra = buildString {
                if (total > 0) append("${lidos / 1048576} de ${total / 1048576} MB")
                if (bps > 0) {
                    append(" · ").append(String.format(java.util.Locale("pt", "BR"), "%.1f MB/s", bps / 1048576.0))
                    if (total > lidos) {
                        val seg = (total - lidos) / bps
                        append(" · faltam ").append(if (seg >= 60) "${(seg + 30) / 60} min" else "$seg s")
                    }
                }
            }.ifBlank { null }
            progresso(t, if (total > 0) (lidos * 100 / total).toInt().coerceAtMost(99) else 0, extra)
        }
        anotarResolucao(t, dest)
        return salvarNaGaleria(dest, nomeSeguro(t.titulo) + ".mp4", "video/mp4")
    }

    /** Só para o diagnóstico: largura × altura lidas do próprio arquivo baixado. */
    private fun anotarResolucao(t: Tarefa, arquivo: File) {
        runCatching {
            val r = android.media.MediaMetadataRetriever()
            try {
                r.setDataSource(arquivo.path)
                val l = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                val a = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                val taxa = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull()
                t.anota("Resolução do arquivo baixado: ${l ?: "?"} × ${a ?: "?"}" +
                    (taxa?.takeIf { it > 0 }?.let { " · " + String.format(java.util.Locale("pt", "BR"), "%.1f Mbps", it / 1_000_000.0) } ?: ""))
            } finally { runCatching { r.release() } }
        }.onFailure { t.anota("Resolução do arquivo baixado: não consegui ler (${it.javaClass.simpleName})") }
    }

    /**
     * Baixa um arquivo continuando de onde parou: se a conexão cai, espera a internet
     * e pede só o que falta (Range); se o link vence (401/403/404/410), pede um novo.
     * O tamanho total fica anotado ao lado, para não emendar arquivos diferentes.
     */
    private fun baixarArquivo(t: Tarefa, h: HlsCliente, url: String, dest: File, renovar: (() -> String?)?,
                              aoAvancar: (Long, Long) -> Unit) {
        val anotado = File(dest.path + ".total")
        var link = url
        var falhas = 0
        var quedas = 0
        var renovacoes = 0
        var ultima = 0L
        var avisouEspaco = false
        while (true) {
            checar(t)
            val ja = if (dest.exists()) dest.length() else 0L
            val totalAnotado = runCatching { anotado.readText().trim().toLong() }.getOrDefault(-1L)
            if (ja > 0 && ja == totalAnotado) { t.anota("Arquivo já estava completo (${ja / 1048576} MB)"); return }
            val c = h.abrir(link)
            if (ja > 0) c.setRequestProperty("Range", "bytes=$ja-")
            var avancou = false
            try {
                val code = c.responseCode
                if (ja > 0 || falhas > 0) t.anota("GET (${ja / 1048576} MB já baixados) → HTTP $code")
                else t.anota("GET ${h.curto(link)} → HTTP $code · ${c.contentType} · ${c.contentLengthLong / 1048576} MB")
                if (code == 416 && ja > 0) {
                    // pediu além do fim: o pedaço guardado não confere — recomeça
                    dest.delete(); anotado.delete(); continue
                }
                if (code in setOf(401, 403, 404, 410) && renovar != null && renovacoes < 3) {
                    renovacoes++
                    val novo = renovar()
                    if (novo != null && novo.startsWith("http")) { link = novo; continue }
                }
                if (code == 401 || code == 403) throw Aviso("O servidor recusou o acesso ao vídeo (HTTP $code).")
                if (code == 404 || code == 410) throw Aviso("O vídeo não foi encontrado no servidor (HTTP $code).")
                if (code !in 200..299) throw IOException("servidor respondeu $code")
                val parcial = code == 206 && ja > 0
                val total = if (parcial) {
                    c.getHeaderField("Content-Range")?.substringAfter('/')?.trim()?.toLongOrNull() ?: -1L
                } else c.contentLengthLong
                if (!parcial && ja > 0) { t.anota("O servidor não continua downloads: recomeçando"); dest.delete() }
                if (parcial && totalAnotado > 0 && total > 0 && total != totalAnotado) {
                    t.anota("O arquivo no servidor mudou: recomeçando"); dest.delete(); anotado.delete(); continue
                }
                if (total > 0) anotado.writeText(total.toString())
                // espaço: o arquivo inteiro aqui e a cópia na galeria
                if (total > 0 && !avisouEspaco) {
                    avisouEspaco = true
                    val livre = runCatching { android.os.StatFs(cacheDir.path).availableBytes }.getOrDefault(Long.MAX_VALUE)
                    val falta = (total - (if (parcial) ja else 0L)) + total + 50L * 1048576
                    if (livre < falta) throw Aviso("Falta espaço no celular: este vídeo precisa de uns " +
                        "${falta / 1048576} MB livres (há ${livre / 1048576} MB).")
                }
                var lidos = if (parcial) ja else 0L
                c.inputStream.use { inp ->
                    FileOutputStream(dest, parcial).use { out ->
                        val buf = ByteArray(256 * 1024)
                        while (true) {
                            checar(t)
                            val n = inp.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            lidos += n
                            avancou = true
                            val agora = System.currentTimeMillis()
                            if (agora - ultima > 1000) { ultima = agora; aoAvancar(lidos, total) }
                        }
                    }
                }
                if (total > 0 && lidos < total) throw IOException("conexão caiu (${lidos / 1048576} de ${total / 1048576} MB)")
                aoAvancar(lidos, total)
                return
            } catch (e: Cancelado) {
                throw e
            } catch (e: Aviso) {
                throw e
            } catch (e: IOException) {
                if ((e.message ?: "").contains("ENOSPC", true)) throw Aviso("O celular ficou sem espaço durante o download.")
                // só conta como falha seguida quando nada avançou (queda no meio de um arquivo grande é normal)
                falhas = if (avancou) 1 else falhas + 1
                quedas++
                t.anota("Conexão interrompida (${e.javaClass.simpleName}: ${e.message}) · tentativa $falhas")
                if (falhas > 8 || quedas > 40) throw Aviso("A conexão caiu várias vezes. Toque em \"Tentar de novo\" — continua de onde parou.")
                esperarRede(t)
                Thread.sleep(minOf(30_000L, 1000L shl (falhas - 1).coerceAtMost(5)))
            } finally {
                c.disconnect()
            }
        }
    }

    // ---------------------------------------------------------------- juntar vídeos

    /** Baixa os originais e junta tudo num .mp4 só, sem recodificar. */
    private fun juntarVideos(t: Tarefa, h: HlsCliente, lista: org.json.JSONArray, tmp: File): Pair<Uri, Long> {
        val itens = (0 until lista.length()).map { lista.getJSONObject(it) }
        if (itens.isEmpty()) throw Aviso("Nenhum vídeo escolhido.")
        t.anota("Modo: juntar ${itens.size} vídeos")
        val pesos = itens.map { it.optLong("tamanho").coerceAtLeast(1) }
        val totalPeso = pesos.sum().toDouble()
        var feito = 0L
        val partes = mutableListOf<File>()
        val nomes = itens.map { it.optString("nome") }
        itens.forEachIndexed { i, o ->
            val url = o.getString("url")
            val dest = File(tmp, "parte_$i.mp4")
            t.anota("Parte ${i + 1}: ${nomes[i]}")
            try {
                baixarArquivo(t, h, url, dest, null) { lidos, total ->
                    val frac = if (total > 0) lidos.toDouble() / total else 0.0
                    progresso(t, (((feito + pesos[i] * frac) / totalPeso) * 95).toInt())
                }
            } catch (e: Aviso) {
                throw Aviso("\"${nomes[i].take(60)}\": ${e.message}")
            }
            if (!ehFmp4(dest)) throw Aviso("\"${nomes[i]}\" não veio como MP4.")
            feito += pesos[i]
            partes += dest
        }
        progresso(t, -1)

        // Agrupa por formato: só dá para colar sem recodificar vídeos do mesmo formato.
        val formatos = partes.map { runCatching { Juntar.formato(it) }.getOrElse { e ->
            throw Aviso("Não consegui ler um dos vídeos (${e.message}).")
        } }.toMutableList()
        val porFormato = LinkedHashMap<String, MutableList<Int>>()
        formatos.forEachIndexed { i, f -> porFormato.getOrPut(f.chave) { mutableListOf() } += i }
        // formato principal: o de maior duração somada
        val principal = porFormato.maxByOrNull { (_, idx) -> idx.sumOf { itens[it].optInt("duracao").coerceAtLeast(1) } }!!.key
        val fp = formatos[porFormato[principal]!!.first()]
        val separados = mutableListOf<Int>()
        val colados = mutableListOf<Int>()
        val observacoes = mutableListOf<String>()
        val modo = t.p.optString("diferente", "ampliar") // ampliar | colar | separar
        fun podeColar(i: Int) = formatos[i].semResolucao == fp.semResolucao
        fun colar(i: Int, motivo: String) {
            val curto = nomes[i].take(60)
            if (podeColar(i)) {
                colados += i
                observacoes += "⚠️ \"$curto\" colado em ${formatos[i].res}, sem converter$motivo — alguns players podem falhar nesse trecho"
                t.anota("Parte ${i + 1} colada como está (${formatos[i].res})")
            } else {
                separados += i
                observacoes += "⚠️ \"$curto\" (${formatos[i].res}, áudio diferente) salvo num arquivo à parte"
                t.anota("Parte ${i + 1}: áudio em outro formato, não dá para colar — arquivo à parte")
            }
        }

        // Vídeos em outro formato: converte só eles para o formato principal (os demais não são tocados).
        val diferentes = porFormato.filterKeys { it != principal }.values.flatten().sorted()
        if (diferentes.isNotEmpty()) {
            t.anota("Formato principal: ${fp.res} · diferentes: " + diferentes.joinToString { "${it + 1} (${formatos[it].res})" })
            // taxa de dados do principal (para a conversão não perder nitidez)
            val idxP = porFormato[principal]!!
            val bytes = idxP.sumOf { partes[it].length() }
            val seg = idxP.sumOf { itens[it].optInt("duracao") }.coerceAtLeast(1)
            val taxa = maxOf(1_500_000, (bytes * 8 / seg * 1.3).toInt())
            t.anota("Modo para resolução diferente: $modo")
            diferentes.forEach { i ->
                val f = formatos[i]
                val curto = nomes[i].take(60)
                if (modo == "colar") { colar(i, ""); return@forEach }
                if (modo == "separar") {
                    separados += i
                    observacoes += "⚠️ \"$curto\" (${f.res}) salvo num arquivo à parte"
                    return@forEach
                }
                Downloads.alterar(this, t.id) { it.observacao = "⚠️ Convertendo \"$curto\" (${f.res}) para ${fp.res}…" }
                nm.notify(ID_PROGRESSO, NotificationCompat.Builder(this, CANAL)
                    .setSmallIcon(android.R.drawable.stat_sys_download).setContentTitle(t.titulo)
                    .setContentText("Convertendo vídeo ${f.altura}p para ${fp.altura}p…")
                    .setProgress(100, 0, true).setOngoing(true).setOnlyAlertOnce(true).build())
                val convertido = File(tmp, "convertido_$i.mp4")
                try {
                    ConversorService.converter(this, partes[i], convertido, fp.largura, fp.altura, taxa,
                        fp.amostragem, fp.canais, f.canais, f.amostragem, { t.id in cancelados }) { pct ->
                        nm.notify(ID_PROGRESSO, NotificationCompat.Builder(this, CANAL)
                            .setSmallIcon(android.R.drawable.stat_sys_download).setContentTitle(t.titulo)
                            .setContentText("Convertendo vídeo ${f.altura}p para ${fp.altura}p… $pct%")
                            .setProgress(100, pct, false).setOngoing(true).setOnlyAlertOnce(true).build())
                    }
                    val novo = Juntar.formato(convertido)
                    if (novo.chave != principal) throw IOException("formato após conversão: ${novo.res} (${novo.chave})")
                    partes[i].delete()
                    partes[i] = convertido
                    formatos[i] = novo
                    observacoes += "⚠️ \"$curto\" é ${f.res} no site — ampliado para ${fp.res}"
                    t.anota("Parte ${i + 1} convertida de ${f.res} para ${fp.res} (taxa ${taxa / 1000} kbps)")
                } catch (e: Exception) {
                    checar(t)
                    t.anota("Conversão da parte ${i + 1} falhou: ${e.message}")
                    colar(i, " (a ampliação falhou)")
                }
            }
            Downloads.alterar(this, t.id) { it.observacao = observacoes.joinToString("\n") }
        }

        fun juntarGrupo(idx: List<Int>, destino: File): Long {
            if (idx.size == 1) { partes[idx[0]].copyTo(destino, overwrite = true); return itens[idx[0]].optLong("duracao") }
            return try {
                Juntar.juntar(idx.map { partes[it] }, idx.map { nomes[it] }, destino, { t.anota(it) }, { t.id in cancelados },
                    permitirResolucao = colados.isNotEmpty())
            } catch (e: Aviso) {
                throw e
            } catch (e: Exception) {
                t.anota("Junção falhou: ${e.javaClass.simpleName} ${e.message}")
                throw Aviso("Não consegui juntar os vídeos. Toque em \"Copiar detalhes\" e me envie.")
            }
        }

        // Plano B: o que não deu para converter vai num arquivo à parte.
        separados.forEach { i ->
            val extra = File(tmp, "extra_$i.mp4")
            partes[i].copyTo(extra, overwrite = true)
            val nomeExtra = nomes[i]
            val (uri, tam) = salvarNaGaleria(extra, nomeSeguro(nomeExtra) + ".mp4", "video/mp4")
            extra.delete()
            val idExtra = UUID.randomUUID().toString()
            Downloads.salvar(this, Downloads.Item(
                id = idExtra, titulo = nomeSeguro(nomeExtra), status = Downloads.CONCLUIDO, progresso = 100,
                uri = uri.toString(), tamanho = tam,
                pedido = JSONObject().put("qualidade", "Original · ${formatos[i].res}").toString(),
                observacao = "⚠️ Resolução diferente (${formatos[i].res}) — separado de \"${t.titulo}\"",
                detalhes = "Separado do download \"${t.titulo}\" por ter outra resolução (${formatos[i].res})."
            ))
            depoisDeBaixar(idExtra)
        }
        val grupos = mapOf(principal to partes.indices.filter { it !in separados }.toMutableList())
        progresso(t, -1)

        val idxPrincipal = grupos[principal]!!
        val saida = File(tmp, "juntado.mp4")
        val total = juntarGrupo(idxPrincipal, saida)
        val esperado = idxPrincipal.sumOf { itens[it].optInt("duracao") }
        if (esperado > 0) {
            val dif = kotlin.math.abs(total - esperado)
            t.anota(if (dif <= 3L * idxPrincipal.size + 5) "Conferência: ✅ ${total} s (site: ${esperado} s)"
                    else "Conferência: ⚠️ arquivo com ${total} s, site informa ${esperado} s")
        }
        partes.forEach { it.delete() }
        return salvarNaGaleria(saida, nomeSeguro(t.titulo) + ".mp4", "video/mp4")
    }

    // ---------------------------------------------------------------- HLS

    private fun hls(t: Tarefa, h: HlsCliente, videoPl: String, audioPl: String?, tmp: File): Pair<Uri, Long> {
        t.anota("Modo: HLS · vídeo ${h.curto(videoPl)}" + (if (audioPl != null) " · áudio separado ${h.curto(audioPl)}" else ""))
        val partes = mutableListOf<File>()
        val v = File(tmp, "video")
        baixarMidia(h, videoPl, v, t, if (audioPl != null) 0 to 85 else 0 to 100)
        partes += v
        if (audioPl != null) {
            val a = File(tmp, "audio")
            baixarMidia(h, audioPl, a, t, 85 to 100)
            partes += a
        }
        progresso(t, -1)
        val mp4 = File(tmp, "final.mp4")
        val nome = nomeSeguro(t.titulo)

        if (audioPl == null) {
            // Áudio e vídeo no mesmo arquivo: guarda como veio, sem converter
            // (a conversão para MP4 perdia o áudio ou derrubava o app).
            val bruto = partes.first()
            return if (ehFmp4(bruto)) salvarNaGaleria(bruto, "$nome.mp4", "video/mp4")
            else salvarTs(bruto, "$nome.ts")
        }

        // Áudio separado: junta as duas faixas.
        try {
            val faixas = remux(partes, mp4)
            t.anota("Faixas no MP4: $faixas (${mp4.length() / 1048576} MB)")
            if (faixas.none { it.startsWith("audio/") }) throw IOException("sem faixa de áudio")
            return salvarNaGaleria(mp4, "$nome.mp4", "video/mp4")
        } catch (e: Exception) {
            t.anota("Junção de áudio e vídeo falhou: ${e.javaClass.simpleName} ${e.message}")
            throw Aviso("Não consegui juntar o áudio com o vídeo. Toque em \"Copiar detalhes\" e me envie.")
        }
    }

    private class Seg(val url: String, val chave: ByteArray?, val iv: ByteArray?, val seq: Long)

    private fun baixarMidia(h: HlsCliente, urlPl: String, destino: File, t: Tarefa, faixa: Pair<Int, Int>) {
        // Focus (Panda): arquivo único lido por faixas e cifrado inteiro — o app decifra pedaço a pedaço
        if (Focus.ehHostVideo(runCatching { URL(urlPl).host }.getOrDefault(""))) return baixarMidiaFocus(urlPl, destino, t, faixa)
        val pl = try { h.lerPlaylist(urlPl) } catch (e: Aviso) { throw e } catch (e: IOException) {
            throw Aviso("A lista do vídeo veio em formato inválido.")
        }
        val txt = pl.txt
        val base = pl.url
        val chaves = HashMap<String, ByteArray>()
        var chave: ByteArray? = null
        var iv: ByteArray? = null
        var seq = 0L
        var mapa: String? = null
        val segs = ArrayList<Seg>()
        for (raw in txt.lines()) {
            val l = raw.trim()
            when {
                l.startsWith("#EXT-X-MEDIA-SEQUENCE:") -> seq = l.substringAfter(':').trim().toLongOrNull() ?: 0L
                l.startsWith("#EXT-X-KEY:") -> {
                    val a = h.atributos(l)
                    t.anota("Criptografia: ${a["METHOD"]} ${a["KEYFORMAT"] ?: ""}")
                    when (a["METHOD"]) {
                        null, "NONE" -> { chave = null; iv = null }
                        "AES-128" -> {
                            val u = h.resolver(base, a["URI"] ?: throw Aviso("Chave do vídeo sem endereço."))
                            chave = chaves.getOrPut(u) { h.get(u) }
                            iv = a["IV"]?.let { hex(it) }
                        }
                        else -> throw Aviso("Este vídeo é protegido contra download (${a["METHOD"]}).")
                    }
                }
                l.startsWith("#EXT-X-MAP:") -> mapa = h.atributos(l)["URI"]?.let { h.resolver(base, it) }
                l.startsWith("#EXT-X-BYTERANGE") -> throw Aviso("Formato de vídeo ainda não suportado (BYTERANGE).")
                l.isNotEmpty() && !l.startsWith("#") -> {
                    segs += Seg(h.resolver(base, l), chave, iv, seq)
                    seq++
                }
            }
        }
        if (segs.isEmpty()) throw Aviso("A lista do vídeo está vazia.")
        t.anota("Segmentos: ${segs.size} · primeiro: ${h.curto(segs.first().url)}")

        var ultima = 0L
        FileOutputStream(destino).use { out ->
            mapa?.let { out.write(h.get(it)) }
            segs.forEachIndexed { i, s ->
                checar(t)
                var b = getComRetentativa(h, s.url, t)
                val k = s.chave
                if (k != null) b = decifrar(b, k, s.iv ?: ivDaSequencia(s.seq))
                if (i == 0) t.anota("Início do 1º segmento: " + b.take(4).joinToString(" ") { "%02x".format(it) })
                out.write(semId3(b))
                val agora = System.currentTimeMillis()
                if (agora - ultima > 1000 || i == segs.size - 1) {
                    ultima = agora
                    progresso(t, faixa.first + (faixa.second - faixa.first) * (i + 1) / segs.size)
                }
            }
        }
    }

    private fun pedacoFocus(t: Tarefa, u: String, ini: Long, compr: Long): ByteArray {
        var tent = 0
        while (true) {
            try { return Focus.baixarPedaco(this, u, ini, compr) }
            catch (e: IOException) { if (++tent >= 4) throw e; esperarRede(t); Thread.sleep(1500L * tent) }
        }
    }

    private fun baixarMidiaFocus(urlPl: String, destino: File, t: Tarefa, faixa: Pair<Int, Int>) {
        val ps = Focus.pedacos(this, urlPl)
        if (ps.isEmpty()) throw Aviso("A lista do vídeo está vazia.")
        t.anota("Focus: ${ps.size} pedaços (decifrados pelo app)")
        var ultima = 0L
        FileOutputStream(destino).use { out ->
            ps.forEachIndexed { i, (u, ini, compr) ->
                checar(t)
                out.write(pedacoFocus(t, u, ini, compr))
                val agora = System.currentTimeMillis()
                if (agora - ultima > 1000 || i == ps.size - 1) {
                    ultima = agora
                    progresso(t, faixa.first + (faixa.second - faixa.first) * (i + 1) / ps.size)
                }
            }
        }
    }

    /** Segmentos de áudio puro (AAC) começam com uma etiqueta ID3 que atrapalha a junção. */
    private fun semId3(b: ByteArray): ByteArray {
        var ini = 0
        while (b.size - ini > 10 && b[ini] == 'I'.code.toByte() && b[ini + 1] == 'D'.code.toByte() && b[ini + 2] == '3'.code.toByte()) {
            val tam = ((b[ini + 6].toInt() and 0x7f) shl 21) or ((b[ini + 7].toInt() and 0x7f) shl 14) or
                ((b[ini + 8].toInt() and 0x7f) shl 7) or (b[ini + 9].toInt() and 0x7f)
            val rodape = if (b[ini + 5].toInt() and 0x10 != 0) 10 else 0
            ini += 10 + tam + rodape
        }
        return if (ini == 0 || ini >= b.size) b else b.copyOfRange(ini, b.size)
    }

    private fun hex(s: String): ByteArray {
        val h = s.removePrefix("0x").removePrefix("0X").padStart(32, '0')
        return ByteArray(16) { h.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }

    private fun ivDaSequencia(seq: Long) = ByteArray(16).also {
        for (i in 0 until 8) it[15 - i] = (seq ushr (8 * i)).toByte()
    }

    private fun decifrar(dados: ByteArray, chave: ByteArray, iv: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/CBC/PKCS5Padding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(chave, "AES"), IvParameterSpec(iv))
        return c.doFinal(dados)
    }

    // ---------------------------------------------------------------- conversão / gravação

    private fun ehFmp4(f: File): Boolean = f.inputStream().use {
        val b = ByteArray(8)
        it.read(b) == 8 && String(b, 4, 4, Charsets.ISO_8859_1) in setOf("ftyp", "styp", "moof")
    }

    /** Junta as faixas (vídeo e, se houver, áudio separado) num .mp4 sem recodificar. Retorna os tipos das faixas. */
    private fun remux(entradas: List<File>, saida: File): List<String> {
        val muxer = MediaMuxer(saida.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val exs = entradas.map { f -> MediaExtractor().apply { setDataSource(f.path) } }
        val tipos = mutableListOf<String>()
        try {
            val destino = HashMap<Pair<Int, Int>, Int>()
            var temVideo = false
            var temAudio = false
            exs.forEachIndexed { e, ex ->
                for (i in 0 until ex.trackCount) {
                    val fmt = ex.getTrackFormat(i)
                    val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                    val usar = when {
                        mime.startsWith("video/") && !temVideo -> { temVideo = true; true }
                        mime.startsWith("audio/") && !temAudio -> { temAudio = true; true }
                        else -> false
                    }
                    if (!usar) continue
                    ex.selectTrack(i)
                    destino[e to i] = muxer.addTrack(fmt)
                    tipos += mime
                }
            }
            if (!temVideo) throw IOException("sem faixa de vídeo")
            // Cada arquivo começa no zero (áudio AAC puro não tem relógio próprio).
            val bases = exs.map { it.sampleTime.coerceAtLeast(0) }
            muxer.start()
            val buf = ByteBuffer.allocate(8 * 1024 * 1024)
            val info = MediaCodec.BufferInfo()
            exs.forEachIndexed { e, ex ->
                while (true) {
                    val tr = ex.sampleTrackIndex
                    if (tr < 0) break
                    val n = ex.readSampleData(buf, 0)
                    if (n < 0) break
                    val m = destino[e to tr]
                    if (m != null) {
                        info.set(0, n, (ex.sampleTime - bases[e]).coerceAtLeast(0),
                            if (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0)
                                MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                        muxer.writeSampleData(m, buf, info)
                    }
                    ex.advance()
                }
            }
            muxer.stop()
            return tipos
        } finally {
            runCatching { muxer.release() }
            exs.forEach { runCatching { it.release() } }
        }
    }

    private fun salvarNaGaleria(arq: File, nome: String, mime: String): Pair<Uri, Long> {
        val tamanho = arq.length()
        if (Build.VERSION.SDK_INT >= 29) {
            val cv = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, nome)
                put(MediaStore.Video.Media.MIME_TYPE, mime)
                put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/Meu Player")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val uri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, cv)
                ?: throw Aviso("Não consegui gravar o vídeo na galeria.")
            try {
                val out = contentResolver.openOutputStream(uri) ?: throw Aviso("Não consegui gravar o vídeo na galeria.")
                out.use { o -> arq.inputStream().use { it.copyTo(o) } }
                cv.clear()
                cv.put(MediaStore.Video.Media.IS_PENDING, 0)
                contentResolver.update(uri, cv, null, null)
            } catch (e: Exception) {
                // não deixa um arquivo pela metade (e invisível) ocupando espaço
                runCatching { contentResolver.delete(uri, null, null) }
                if (e is java.io.IOException && (e.message ?: "").contains("ENOSPC", true)) throw Aviso("Sem espaço no celular para salvar o vídeo.")
                throw e
            }
            return uri to tamanho
        }
        val dir = File(getExternalFilesDir(Environment.DIRECTORY_MOVIES), "Meu Player").apply { mkdirs() }
        val f = File(dir, nome)
        arq.copyTo(f, overwrite = true)
        return Uri.fromFile(f) to tamanho
    }

    /** .ts vai para Downloads/Meu Player (a galeria do Android não aceita esse formato). */
    private fun salvarTs(arq: File, nome: String): Pair<Uri, Long> {
        val tamanho = arq.length()
        if (Build.VERSION.SDK_INT >= 29) {
            val cv = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, nome)
                put(MediaStore.Downloads.MIME_TYPE, "video/mp2t")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Meu Player")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv)
                ?: throw Aviso("Não consegui gravar o vídeo no celular.")
            try {
                val out = contentResolver.openOutputStream(uri) ?: throw Aviso("Não consegui gravar o vídeo no celular.")
                out.use { o -> arq.inputStream().use { it.copyTo(o) } }
                cv.clear()
                cv.put(MediaStore.Downloads.IS_PENDING, 0)
                contentResolver.update(uri, cv, null, null)
            } catch (e: Exception) {
                // não deixa um arquivo pela metade (e invisível) ocupando espaço
                runCatching { contentResolver.delete(uri, null, null) }
                if (e is java.io.IOException && (e.message ?: "").contains("ENOSPC", true)) throw Aviso("Sem espaço no celular para salvar o vídeo.")
                throw e
            }
            return uri to tamanho
        }
        val dir = File(getExternalFilesDir(Environment.DIRECTORY_MOVIES), "Meu Player").apply { mkdirs() }
        val f = File(dir, nome)
        arq.copyTo(f, overwrite = true)
        return Uri.fromFile(f) to tamanho
    }

    // ---------------------------------------------------------------- progresso / notificações

    @Volatile private var gravadoEm = 0L

    private fun progresso(t: Tarefa, pct: Int, extra: String? = null) {
        // a tela lê da memória; o arquivo da lista é regravado no máximo a cada 10 s (não a cada segundo)
        val agora = System.currentTimeMillis()
        val gravar = pct < 0 || agora - gravadoEm > 10_000
        if (gravar) gravadoEm = agora
        Downloads.alterar(this, t.id, gravarAgora = gravar) {
            if (pct >= 0) it.progresso = pct
            it.detalhes = t.log.toString()
        }
        nm.notify(ID_PROGRESSO, notifProgresso(t.titulo, pct, 100, extra))
    }

    private fun abrirTela(id: String?): PendingIntent {
        val i = if (id != null) Intent(this, OfflinePlayerActivity::class.java).putExtra("id", id)
        else Intent(this, DownloadsActivity::class.java)
        return PendingIntent.getActivity(
            this, id?.hashCode() ?: 0,
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    private fun notifProgresso(titulo: String, atual: Int, max: Int, extra: String? = null): Notification =
        NotificationCompat.Builder(this, CANAL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(titulo)
            .setContentText(
                when {
                    atual < 0 -> "Finalizando o arquivo…"
                    max > 0 && atual > 0 -> "Baixando… $atual%" + (extra?.let { " · $it" } ?: "")
                    else -> "Preparando download…"
                }
            )
            .setProgress(100, atual.coerceAtLeast(0), atual <= 0)
            // capítulo na fila: quantos ainda faltam depois deste
            .apply { (aFazer() - 1).takeIf { it > 0 }?.let { setSubText("mais $it na fila") } }
            .setContentIntent(abrirTela(null))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()

    private fun notifFim(t: Tarefa, texto: String, ok: Boolean) {
        val n = NotificationCompat.Builder(this, CANAL)
            .setSmallIcon(if (ok) android.R.drawable.stat_sys_download_done else android.R.drawable.stat_notify_error)
            .setContentTitle(t.titulo)
            .setContentText(texto)
            .setStyle(NotificationCompat.BigTextStyle().bigText(texto))
            .setContentIntent(abrirTela(if (ok) t.id else null))
            .setAutoCancel(true)
            .build()
        nm.notify(t.id.hashCode(), n)
    }
}

fun versaoApp(ctx: Context): String = runCatching {
    ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName
}.getOrNull() ?: "?"
