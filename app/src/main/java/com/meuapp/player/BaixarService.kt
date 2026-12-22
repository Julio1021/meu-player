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
    // Partes deste serviço em arquivos próprios (extensões dele): BaixarEnvios.kt, BaixarArquivo.kt,
    // BaixarHls.kt e BaixarNotif.kt. A fila, o ciclo do serviço e o estado ficam aqui.

    companion object {
        internal const val CANAL = "downloads"
        internal const val ID_PROGRESSO = 1
        /** Nome da linha de execução da fila (o vigia de fechamentos sabe se o erro foi no download). */
        internal const val THREAD_FILA = "MeuPlayer-fila"
        internal val cancelados: MutableSet<String> = ConcurrentHashMap.newKeySet()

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
            if (!iniciarEnvio(ctx, id, "nuvem")) {
                ativos -= "nuvem:$id"
                Downloads.alterar(ctx, id) { it.nuvem = "falhou"; it.nuvemErro = NAO_DEIXOU_ENVIAR }
            }
        }

        internal const val NAO_DEIXOU_ENVIAR = "O Android não deixou começar o envio com o app fechado. Abra o app e tente de novo."

        /** Liga o serviço para um envio; false se o Android não deixou (app fora da tela, Android 12+). */
        internal fun iniciarEnvio(ctx: Context, id: String, tipo: String): Boolean = try {
            ContextCompat.startForegroundService(ctx,
                Intent(ctx, BaixarService::class.java).putExtra("id", id).putExtra(tipo, true))
            true
        } catch (e: Exception) {
            Registro.erro(ctx, "Envio", "não consegui iniciar o serviço para o envio ($tipo)", e)
            false
        }

        /** Envia uma aula já baixada para o VK. */
        fun enviarVk(ctx: Context, id: String) {
            Downloads.alterar(ctx, id) { it.vk = "enviando"; it.vkProgresso = 0; it.vkErro = null }
            ativos += "vk:$id"
            if (!iniciarEnvio(ctx, id, "vk")) {
                ativos -= "vk:$id"
                Downloads.alterar(ctx, id) { it.vk = "falhou"; it.vkErro = NAO_DEIXOU_ENVIAR }
            }
        }

        /** Envia uma aula já baixada para o OK.ru. */
        fun enviarOk(ctx: Context, id: String) {
            Downloads.alterar(ctx, id) { it.ok = "enviando"; it.okProgresso = 0; it.okErro = null }
            ativos += "ok:$id"
            if (!iniciarEnvio(ctx, id, "ok")) {
                ativos -= "ok:$id"
                Downloads.alterar(ctx, id) { it.ok = "falhou"; it.okErro = NAO_DEIXOU_ENVIAR }
            }
        }

        fun nomeSeguro(s: String): String =
            s.replace(Regex("[\\\\/:*?\"<>|\\n\\r\\t]"), " ")
                .replace(Regex("\\s+"), " ").trim().take(90).ifEmpty { "videoaula" }
    }

    internal open class Cancelado(m: String = "cancelado") : IOException(m)

    /** Saiu do Wi-Fi com "Baixar só no Wi-Fi" ligado: para e espera (o que já baixou fica guardado). */
    internal class EsperaWifi : Cancelado("esperando o Wi-Fi")

    internal class Tarefa(val id: String, val titulo: String, val p: JSONObject, val log: StringBuilder) {
        val ua: String = p.optString("ua")
        val referer: String = p.optString("referer")
        fun anota(s: String) { log.append(s).append('\n') }
    }

    internal val executor = Executors.newSingleThreadExecutor { r -> Thread(r, THREAD_FILA) }
    internal val pendentes = AtomicInteger(0)

    /**
     * Tarefas esperando ou rodando na fila, como "dl:<id>", "vk:<id>"… Quem foi apagado da lista
     * ou cancelado continua aqui até a vez dele (aí é descartado na hora), mas não conta como "na fila".
     */
    internal val naFila: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Cancelado ou apagado da lista: nem começa (sem preparar nada, sem internet). */
    internal fun descartado(id: String) = id in cancelados || Downloads.obter(this, id) == null

    /** Quantas tarefas ainda vão rodar de verdade (sem as apagadas que esperam a vez de sair). */
    internal fun aFazer(): Int {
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
    @Volatile internal var mortas = 0
    @Volatile internal var mortasEm = 0L

    /** Põe uma tarefa na fila contando e tirando da contagem quando termina (ou é descartada). */
    internal fun naFilaExecutar(chave: String, bloco: () -> Unit) {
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
    @Volatile internal var ultimoPedido = 0
    internal val nm by lazy { getSystemService(NotificationManager::class.java) }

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

    @Volatile internal var emDados = false
    internal val vigiaRede = object : android.net.ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(n: android.net.Network, caps: android.net.NetworkCapabilities) {
            emDados = !caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        }
        override fun onLost(n: android.net.Network) { emDados = !SoWifi.naWifi(this@BaixarService) }
    }

    /** Cancelou? Saiu do Wi-Fi (com a opção ligada)? Chamado ao longo do download. */
    internal fun checar(t: Tarefa) {
        if (t.id in cancelados) throw Cancelado()
        if (emDados && SoWifi.ligado(this) && !SoWifi.liberado(t.p) && SoWifi.usaInternet(t.p)) esperarWifi(t)
    }

    /**
     * Saiu do Wi-Fi no meio: espera alguns minutos (Wi-Fi que piscou, troca de cômodo);
     * se não voltar, para e deixa a aula "Aguardando Wi-Fi" — o agendamento continua sozinho.
     */
    internal fun esperarWifi(t: Tarefa) {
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

    internal fun instalarVigia() {
        vigiaInstalada = true
        val ctx = applicationContext
        val anterior = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { th, e ->
            runCatching {
                val pilha = e.stackTraceToString().lines().take(14).joinToString("\n")
                // erro no próprio download: falhou (tentar de novo sozinho repetiria o erro);
                // erro em outra parte do app: o download só foi interrompido e continua ao abrir o app
                val doDownload = th.name == THREAD_FILA
                ativos.toList().filter { ':' !in it }.forEach { id ->
                    Downloads.alterar(ctx, id) {
                        if (doDownload) {
                            it.status = Downloads.FALHOU
                            it.erro = "O app fechou durante o download (${e.javaClass.simpleName})."
                        }
                        it.detalhes = (it.detalhes ?: "") + "\nFECHAMENTO na thread ${th.name}" +
                            (if (doDownload) "" else " (fora do download: continua ao abrir o app)") + ":\n$pilha"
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

    internal fun executar(t: Tarefa) {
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
            val msg = when {
                e is Aviso -> e.message ?: "falha"
                (e.message ?: "").contains("ENOSPC", true) -> "O celular ficou sem espaço durante o download. Libere espaço e toque em \"Tentar de novo\"."
                else -> "Erro inesperado (${e.message ?: e.javaClass.simpleName})"
            }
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

    internal val principal = android.os.Handler(android.os.Looper.getMainLooper())

    /** Para o serviço — na thread principal, a mesma dos pedidos novos, para nunca cruzar com um que acabou de chegar. */
    internal fun encerrar() {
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
    internal var trava: android.os.PowerManager.WakeLock? = null
    internal var travaWifi: android.net.wifi.WifiManager.WifiLock? = null

    @Synchronized
    internal fun segurarAcordado(sim: Boolean) {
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
    @Volatile internal var esgotado = false

    override fun onTimeout(startId: Int, fgsType: Int) {
        esgotado = true
        Registro.info(this, "Download", "o Android pediu para pausar os downloads (tempo-limite); continuam ao abrir o app")
        executor.shutdownNow()
        segurarAcordado(false)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    // ---------------------------------------------------------------- escolha

    internal fun baixar(t: Tarefa): Pair<Uri, Long> {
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

    internal class Seg(val url: String, val chave: ByteArray?, val iv: ByteArray?, val seq: Long)

}

fun versaoApp(ctx: Context): String = runCatching {
    ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName
}.getOrNull() ?: "?"
