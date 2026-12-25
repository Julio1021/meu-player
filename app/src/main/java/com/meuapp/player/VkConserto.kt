package com.meuapp.player

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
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

/**
 * Conserto de uma aula do VK cujo vídeo em partes (HLS) ficou com defeito no servidor do VK.
 * O VK não refaz a conversão de um vídeo que já existe; só refaz quando o vídeo é enviado de novo.
 *
 * Passos (cada um retomável, mesmo se o app fechar):
 *  1. baixar  — o .mp4 da aula na melhor qualidade (só no Wi-Fi; continua de onde parou);
 *  2. enviar  — de novo ao VK, privado, mesmo nome, mesma lista (só no Wi-Fi);
 *  3. processar — espera o VK converter e confere se o vídeo em partes novo toca de verdade;
 *  4. posicionar — põe o vídeo novo na mesma posição da lista e passa o progresso da aula;
 *  5. decidir — pergunta se pode apagar o vídeo antigo (nada é apagado antes disso).
 * O relatório (Saúde) anota cada passo, sem links nem tokens.
 */
object VkConserto {
    const val BAIXAR = "baixar"
    const val ENVIAR = "enviar"
    const val PROCESSAR = "processar"
    const val POSICIONAR = "posicionar"
    const val DECIDIR = "decidir"

    /** Fases em que o serviço trabalha (as outras esperam a pessoa). */
    private val ativas = setOf(BAIXAR, ENVIAR, PROCESSAR, POSICIONAR)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("vk_conserto", Context.MODE_PRIVATE)

    internal fun pasta(ctx: Context) = File(ctx.filesDir, "conserto_vk").apply { mkdirs() }
    internal fun arquivo(ctx: Context, chave: String) = File(pasta(ctx), "${chave.replace(Regex("[^0-9_-]"), "")}.mp4")

    // ---------------------------------------------------------------- fila (guardada no aparelho)

    @Synchronized
    fun fila(ctx: Context): List<JSONObject> {
        val a = runCatching { JSONArray(prefs(ctx).getString("fila", "[]")) }.getOrElse { JSONArray() }
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }
    }

    @Synchronized
    private fun gravarFila(ctx: Context, l: List<JSONObject>) {
        prefs(ctx).edit().putString("fila", JSONArray(l).toString()).commit()
    }

    @Synchronized
    fun obter(ctx: Context, antiga: String): JSONObject? = fila(ctx).firstOrNull { it.optString("a") == antiga }

    /** Altera um pedido e grava na hora (o passo seguinte continua daí se o app fechar). */
    @Synchronized
    fun alterar(ctx: Context, antiga: String, f: (JSONObject) -> Unit): JSONObject? {
        val l = fila(ctx)
        val o = l.firstOrNull { it.optString("a") == antiga } ?: return null
        f(o)
        gravarFila(ctx, l)
        return o
    }

    @Synchronized
    fun remover(ctx: Context, antiga: String) {
        gravarFila(ctx, fila(ctx).filterNot { it.optString("a") == antiga })
        runCatching { arquivo(ctx, antiga).delete() }
    }

    @Synchronized
    internal fun proxima(ctx: Context): JSONObject? = fila(ctx).firstOrNull { it.optString("f") in ativas }

    fun pendentesDecisao(ctx: Context) = fila(ctx).filter { it.optString("f") == DECIDIR }

    fun emAndamento(ctx: Context, antiga: String) = obter(ctx, antiga)?.optString("f")?.let { it in ativas } == true

    fun nomeFase(f: String) = when (f) {
        BAIXAR -> "baixando a aula"
        ENVIAR -> "enviando ao VK"
        PROCESSAR -> "o VK está preparando o vídeo novo"
        POSICIONAR -> "pondo na mesma posição da lista"
        DECIDIR -> "pronto — falta decidir sobre o vídeo antigo"
        else -> f
    }

    // ---------------------------------------------------------------- pedir

    /** Por que esta aula não pode ser consertada, ou null se pode. */
    fun impedimento(ctx: Context, mediaId: String, slug: String, chapterId: String): String? {
        if (!mediaId.startsWith("vk-") || !Vk.eh(slug)) return "Só aulas do VK podem ser consertadas assim."
        val eu = Vk.usuario(ctx) ?: return "Entre no VK Vídeo pela aba Site primeiro."
        val chave = mediaId.removePrefix("vk-")
        if (chave.substringBeforeLast('_') != eu) return "Só dá para consertar vídeos enviados pela sua conta. Este é de outro canal."
        val (donoLista, _) = Vk.partesLista(Vk.dono(slug), chapterId)
        if (donoLista != eu) return "Esta lista é de outra conta: não dá para pôr o vídeo novo nela."
        return null
    }

    /** Entra na fila e começa (o serviço espera o Wi-Fi para baixar e enviar). */
    fun pedir(ctx: Context, mediaId: String, titulo: String, slug: String, chapterId: String, duracao: Int) {
        val antiga = mediaId.removePrefix("vk-")
        val (donoLista, album) = Vk.partesLista(Vk.dono(slug), chapterId)
        synchronized(this) {
            val l = fila(ctx).filterNot { it.optString("a") == antiga }
            gravarFila(ctx, l + JSONObject()
                .put("a", antiga).put("t", titulo.take(120)).put("dl", donoLista).put("al", album)
                .put("s", slug).put("c", chapterId).put("d", duracao).put("f", BAIXAR)
                .put("criado", System.currentTimeMillis()))
        }
        Registro.info(ctx, "VK", "conserto pedido: vídeo $antiga (lista $album)")
        iniciar(ctx)
    }

    fun iniciar(ctx: Context) {
        runCatching {
            ContextCompat.startForegroundService(ctx, Intent(ctx, ConsertoVkService::class.java))
        }.onFailure { Registro.erro(ctx, "VK", "conserto: não deu para iniciar o serviço", it) }
    }

    /** Ao abrir o app: continua um conserto interrompido (app fechado, Wi-Fi caiu…). */
    fun retomar(ctx: Context) {
        if (ConsertoVkService.rodando) return
        val p = proxima(ctx) ?: return
        // baixar/enviar precisam de Wi-Fi: sem ele, nem acorda o serviço (ele mesmo esperaria)
        if (p.optString("f") in setOf(BAIXAR, ENVIAR) && !SoWifi.naWifi(ctx)) return
        iniciar(ctx)
    }

    /** Apaga o vídeo antigo (com defeito) do VK. Rodar fora da thread principal. */
    fun apagarAntigo(ctx: Context, antiga: String) {
        val dono = antiga.substringBeforeLast('_')
        val id = antiga.substringAfterLast('_')
        Vk.chamar(ctx, "video.delete", mapOf("owner_id" to dono, "video_id" to id))
        Registro.info(ctx, "VK", "conserto: vídeo antigo $antiga apagado do VK")
        remover(ctx, antiga)
    }

    fun manterOsDois(ctx: Context, antiga: String) {
        Registro.info(ctx, "VK", "conserto: vídeo antigo $antiga mantido no VK")
        remover(ctx, antiga)
    }

    // ---------------------------------------------------------------- contas puras (testadas)

    /**
     * A lista como deve ficar: o vídeo novo logo antes do antigo (o antigo, se for apagado,
     * deixa o novo exatamente no lugar dele). null se o antigo não está mais na lista.
     */
    internal fun <T> ordemDesejada(atual: List<T>, nova: T, antiga: T): List<T>? {
        val sem = atual.filter { it != nova }
        val i = sem.indexOf(antiga)
        if (i < 0) return null
        return sem.take(i) + nova + sem.drop(i)
    }

    /** Tamanho total a partir do cabeçalho Content-Range ("bytes 100-199/1234"). */
    internal fun totalDoIntervalo(h: String?): Long? = h?.substringAfterLast('/')?.trim()?.toLongOrNull()

    /** Primeiro endereço (linha sem #) de uma lista m3u8, resolvido em relação a [base]. */
    internal fun primeiroEndereco(m3u8: String, base: String): String? {
        val linha = m3u8.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() && !it.startsWith("#") } ?: return null
        return runCatching { URL(URL(base), linha).toString() }.getOrNull()
    }

    /** A duração do vídeo novo bate com a do antigo (o envio veio inteiro)? */
    internal fun duracaoConfere(antiga: Int, nova: Int) = antiga <= 0 || nova <= 0 || kotlin.math.abs(antiga - nova) <= maxOf(3, antiga / 100)
}

/** Serviço em 1º plano que faz os consertos da fila, um de cada vez. */
class ConsertoVkService : Service() {
    companion object {
        const val CANAL = "conserto_vk"
        const val CANAL_AVISO = "conserto_vk_aviso"
        private const val ID = 74_11
        @Volatile var rodando = false
        @Volatile var cancelarPedido: String? = null
    }

    private class EsperarWifi : IOException("esperando Wi-Fi")
    private class Cancelado : IOException("cancelado")
    /** Falha que não adianta repetir (explicada para a pessoa). */
    private class Definitiva(msg: String) : IOException(msg)

    private val nm by lazy { getSystemService(NotificationManager::class.java) }
    private var trava: android.os.PowerManager.WakeLock? = null
    private var travaWifi: android.net.wifi.WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(NotificationChannel(CANAL, "Conserto de aulas do VK", NotificationManager.IMPORTANCE_LOW))
            nm.createNotificationChannel(NotificationChannel(CANAL_AVISO, "Conserto de aulas do VK (avisos)", NotificationManager.IMPORTANCE_DEFAULT))
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        intent?.getStringExtra("cancelar")?.let { cancelarPedido = it }
        val primeira = VkConserto.proxima(this)
        ServiceCompat.startForeground(this, ID,
            notif(primeira?.optString("t") ?: "Conserto de aula do VK", "Começando…", -1),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0)
        if (!rodando) {
            rodando = true
            Thread({ trabalhar() }, "conserto-vk").start()
        }
        return START_NOT_STICKY
    }

    private fun trabalhar() {
        segurar(true)
        try {
            while (true) {
                val t = VkConserto.proxima(this) ?: break
                if (!executar(t)) break
            }
        } finally {
            segurar(false)
            rodando = false
            cancelarPedido = null
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun segurar(sim: Boolean) {
        runCatching {
            if (sim) {
                trava = getSystemService(android.os.PowerManager::class.java)
                    .newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "MeuPlayer:conserto-vk").apply { acquire(4 * 3600_000L) }
                @Suppress("DEPRECATION")
                travaWifi = applicationContext.getSystemService(android.net.wifi.WifiManager::class.java)
                    .createWifiLock(android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF, "MeuPlayer:conserto-vk").apply { acquire() }
            } else {
                trava?.takeIf { it.isHeld }?.release(); trava = null
                travaWifi?.takeIf { it.isHeld }?.release(); travaWifi = null
            }
        }
    }

    // ---------------------------------------------------------------- um pedido

    /** Faz os passos de um pedido. false = parar o serviço (esperando Wi-Fi por muito tempo). */
    private fun executar(t0: JSONObject): Boolean {
        val antiga = t0.optString("a")
        var falhas = 0
        var esperaWifiDesde = 0L
        while (true) {
            val t = VkConserto.obter(this, antiga) ?: return true
            val fase = t.optString("f")
            if (fase !in setOf(VkConserto.BAIXAR, VkConserto.ENVIAR, VkConserto.PROCESSAR, VkConserto.POSICIONAR)) return true
            try {
                verCancelar(antiga)
                when (fase) {
                    VkConserto.BAIXAR -> { precisaWifi(); baixar(t) }
                    VkConserto.ENVIAR -> { precisaWifi(); enviar(t) }
                    VkConserto.PROCESSAR -> processar(t)
                    VkConserto.POSICIONAR -> posicionar(t)
                }
                falhas = 0; esperaWifiDesde = 0L
            } catch (e: EsperarWifi) {
                if (esperaWifiDesde == 0L) {
                    esperaWifiDesde = System.currentTimeMillis()
                    Registro.info(this, "VK", "conserto do vídeo $antiga: esperando Wi-Fi para continuar (${VkConserto.nomeFase(fase)})")
                }
                // 4 h sem Wi-Fi: para o serviço; continua quando o app abrir no Wi-Fi
                if (System.currentTimeMillis() - esperaWifiDesde > 4 * 3600_000L) {
                    avisar(t, "Conserto pausado", "Sem Wi-Fi. Continua quando você abrir o app no Wi-Fi.", false)
                    return false
                }
                mostrar(t.optString("t"), "Esperando Wi-Fi para continuar… (não usa os dados móveis)", -1)
                dormir(antiga, 30_000)
            } catch (e: Cancelado) {
                cancelar(antiga)
                return true
            } catch (e: Definitiva) {
                falhou(antiga, e.message ?: "falha")
                return true
            } catch (e: SemLogin) {
                falhou(antiga, "O VK pediu login de novo. Abra o VK Vídeo na aba Site e peça o conserto outra vez.")
                return true
            } catch (e: Exception) {
                falhas++
                Registro.info(this, "VK", "conserto do vídeo $antiga (${VkConserto.nomeFase(fase)}): tentativa $falhas falhou — " +
                    "${e.javaClass.simpleName}: ${(e.message ?: "").take(120)}")
                if (falhas >= 8) { falhou(antiga, "Não deu para continuar (${VkConserto.nomeFase(fase)}): ${e.message ?: e.javaClass.simpleName}"); return true }
                mostrar(t.optString("t"), "Problema na conexão — tentando de novo (${falhas} de 8)…", -1)
                runCatching { dormir(antiga, minOf(60_000L, 5_000L * falhas * falhas)) }.onFailure { if (it is Cancelado) { cancelar(antiga); return true } }
            }
        }
    }

    private fun precisaWifi() { if (!SoWifi.naWifi(this)) throw EsperarWifi() }

    private fun verCancelar(antiga: String) { if (cancelarPedido == antiga) throw Cancelado() }

    private fun dormir(antiga: String, ms: Long) {
        var falta = ms
        while (falta > 0) { verCancelar(antiga); Thread.sleep(minOf(1000L, falta)); falta -= 1000 }
    }

    // ---------------------------------------------------------------- 1. baixar

    private fun baixar(t: JSONObject) {
        val antiga = t.optString("a")
        val titulo = t.optString("t")
        val arq = VkConserto.arquivo(this, antiga)
        val url = Vk.resolver(this, "https://vkvideo.ru/mp/$antiga/max.mp4")
        var tem = if (arq.exists()) arq.length() else 0L
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 20_000; c.readTimeout = 60_000
            Vk.cabecalhos(this).forEach { (k, v) -> c.setRequestProperty(k, v) }
            if (tem > 0) c.setRequestProperty("Range", "bytes=$tem-")
            val code = c.responseCode
            var total: Long
            when (code) {
                206 -> total = VkConserto.totalDoIntervalo(c.getHeaderField("Content-Range")) ?: -1L
                200 -> { if (tem > 0) { arq.delete(); tem = 0 }; total = c.contentLengthLong }
                416 -> {
                    val tam = t.optLong("tam")
                    if (tam > 0 && tem >= tam) { pronto(antiga, arq); return }
                    arq.delete(); throw IOException("o VK recusou o pedaço pedido (416)")
                }
                else -> { Vk.esquecer("vk-$antiga"); throw IOException("o VK respondeu $code ao baixar a aula") }
            }
            if (total > 0) {
                VkConserto.alterar(this, antiga) { it.put("tam", total) }
                val livre = filesDir.usableSpace
                if (livre < (total - tem) + 80L * 1024 * 1024)
                    throw Definitiva("Falta espaço no celular para baixar a aula (precisa de uns ${(total - tem) / (1024 * 1024) + 80} MB livres).")
            }
            c.inputStream.use { inp ->
                FileOutputStream(arq, tem > 0).use { out ->
                    val buf = ByteArray(256 * 1024)
                    var ultima = 0L
                    while (true) {
                        val n = inp.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        tem += n
                        val agora = System.currentTimeMillis()
                        if (agora - ultima > 1000) {
                            ultima = agora
                            verCancelar(antiga)
                            if (!SoWifi.naWifi(this)) throw EsperarWifi()
                            val pct = if (total > 0) (tem * 100 / total).toInt() else -1
                            mostrar(titulo, "1 de 4 · Baixando a aula no Wi-Fi… " +
                                (if (total > 0) "${mb(tem)} de ${mb(total)}" else mb(tem)), pct)
                        }
                    }
                }
            }
            if (total > 0 && arq.length() != total) throw IOException("download incompleto (${arq.length()} de $total)")
            pronto(antiga, arq)
        } catch (e: IOException) {
            // o link do VK vale pouco tempo e só neste IP: o próximo pedido pega outro (continua do mesmo byte)
            if (e !is EsperarWifi && e !is Cancelado && e !is Definitiva) Vk.esquecer("vk-$antiga")
            throw e
        } finally {
            c.disconnect()
        }
    }

    private fun pronto(antiga: String, arq: File) {
        Registro.info(this, "VK", "conserto do vídeo $antiga: aula baixada (${mb(arq.length())})")
        VkConserto.alterar(this, antiga) { it.put("tam", arq.length()).put("f", VkConserto.ENVIAR) }
    }

    // ---------------------------------------------------------------- 2. enviar

    private fun enviar(t: JSONObject) {
        val antiga = t.optString("a")
        val titulo = t.optString("t")
        val arq = VkConserto.arquivo(this, antiga)
        if (!arq.exists() || arq.length() == 0L) {
            VkConserto.alterar(this, antiga) { it.put("f", VkConserto.BAIXAR) }
            return
        }
        val dono = Vk.usuario(this) ?: throw Definitiva("Entre no VK Vídeo pela aba Site primeiro.")
        // envio interrompido antes (app fechado): apaga a reserva vazia que ficou no VK
        t.optString("r").takeIf { it.isNotEmpty() }?.let { r ->
            runCatching { Vk.chamar(this, "video.delete", mapOf("owner_id" to r.substringBeforeLast('_'), "video_id" to r.substringAfterLast('_'))) }
            VkConserto.alterar(this, antiga) { it.remove("r") }
        }
        val album = t.optString("al")
        val r = Vk.chamar(this, "video.save", mapOf(
            "name" to titulo.take(120), "description" to "Reenviado pelo Meu Player (conserto da aula com defeito no VK)",
            "privacy_view" to "only_me", "privacy_comment" to "only_me", "is_private" to "1",
            "wallpost" to "0", "no_comments" to "1", "album_id" to album
        )).optJSONObject("response") ?: throw IOException("o VK não deu o endereço de envio")
        val url = r.optString("upload_url").takeIf { it.startsWith("http") } ?: throw IOException("o VK não deu o endereço de envio")
        val vid = r.optLong("video_id")
        val vdono = r.optLong("owner_id").takeIf { it != 0L }?.toString() ?: dono
        val reserva = "${vdono}_$vid"
        VkConserto.alterar(this, antiga) { it.put("r", reserva) }
        var semWifi = false
        try {
            VkEnvio.subir(this, url, Uri.fromFile(arq), BaixarService.nomeSeguro(titulo) + ".mp4", arq.length(), { pct ->
                mostrar(titulo, "2 de 4 · Enviando ao VK no Wi-Fi… $pct%", pct)
            }, {
                if (!SoWifi.naWifi(this)) semWifi = true
                cancelarPedido == antiga || semWifi
            })
        } catch (e: Exception) {
            // envio não terminou: apaga a reserva para não deixar vídeo vazio na conta
            runCatching { Vk.chamar(this, "video.delete", mapOf("owner_id" to vdono, "video_id" to "$vid")) }
            VkConserto.alterar(this, antiga) { it.remove("r") }
            if (cancelarPedido == antiga) throw Cancelado()
            if (semWifi) throw EsperarWifi()
            throw e
        }
        Registro.info(this, "VK", "conserto do vídeo $antiga: enviado de novo ao VK como $reserva")
        VkConserto.alterar(this, antiga) {
            it.remove("r"); it.put("n", reserva).put("f", VkConserto.PROCESSAR).put("desde", System.currentTimeMillis())
        }
    }

    // ---------------------------------------------------------------- 3. esperar o VK e conferir

    private fun processar(t: JSONObject) {
        val antiga = t.optString("a")
        val nova = t.optString("n")
        val titulo = t.optString("t")
        val desde = t.optLong("desde").takeIf { it > 0 } ?: System.currentTimeMillis()
        var falhasHls = 0
        var sumiu = 0
        while (true) {
            verCancelar(antiga)
            val min = ((System.currentTimeMillis() - desde) / 60_000).toInt()
            if (System.currentTimeMillis() - desde > 3 * 3600_000L)
                throw Definitiva("O VK não terminou de preparar o vídeo novo em 3 horas. Ele está na sua conta; tente consertar de novo mais tarde.")
            mostrar(titulo, "3 de 4 · O VK está preparando o vídeo novo… " + (if (min > 0) "($min min)" else "") +
                if (falhasHls > 0) " conferindo" else "", -1)
            val v = runCatching { Vk.lerVideo(this, nova) }.getOrElse { if (it is SemLogin) throw it; null }
            if (v == null) {
                if (++sumiu >= 6) throw Definitiva("O vídeo novo não aparece mais na sua conta do VK.")
                dormir(antiga, 20_000); continue
            }
            sumiu = 0
            val f = v.optJSONObject("files")
            val hls = f?.optString("hls")?.takeIf { it.startsWith("http") } ?: f?.optString("hls_ondemand")?.takeIf { it.startsWith("http") }
            if (hls != null) {
                val ok = testarHls(hls)
                if (ok) {
                    val d = v.optInt("duration")
                    if (!VkConserto.duracaoConfere(t.optInt("d"), d))
                        Registro.info(this, "VK", "conserto do vídeo $antiga: duração diferente (antes ${t.optInt("d")} s, agora $d s)")
                    Registro.info(this, "VK", "conserto do vídeo $antiga: o vídeo em partes novo ($nova) toca — conferido (lista, partes e 1º pedaço)")
                    VkConserto.alterar(this, antiga) { it.put("f", VkConserto.POSICIONAR) }
                    return
                }
                // o VK às vezes demora a pôr os pedaços no ar: confere de novo antes de concluir
                if (++falhasHls >= 6) {
                    runCatching { Vk.chamar(this, "video.delete", mapOf("owner_id" to nova.substringBeforeLast('_'), "video_id" to nova.substringAfterLast('_'))) }
                    Registro.erro(this, "VK", "conserto do vídeo $antiga: o VK converteu o vídeo novo também com defeito — vídeo novo apagado")
                    throw Definitiva("O VK converteu o vídeo novo também com defeito, então ele foi apagado. A aula continua tocando pelo arquivo.")
                }
                dormir(antiga, 60_000); continue
            }
            dormir(antiga, 20_000)
        }
    }

    /** O vídeo em partes toca de verdade? Confere a lista principal, a lista de partes e o 1º pedaço. */
    private fun testarHls(url: String): Boolean = runCatching {
        val (c1, mestre) = pegar(url) ?: return false
        if (c1 != 200 || !mestre.contains("#EXTM3U")) return false
        val (lista, urlLista) = if (mestre.contains("#EXTINF")) mestre to url else {
            val u = VkConserto.primeiroEndereco(mestre, url) ?: return false
            val (c2, txt) = pegar(u) ?: return false
            if (c2 != 200 || !txt.contains("#EXTINF")) return false
            txt to u
        }
        val pedaco = VkConserto.primeiroEndereco(lista, urlLista) ?: return false
        val (c3, _) = pegar(pedaco, soComeco = true) ?: return false
        c3 == 200 || c3 == 206
    }.getOrDefault(false)

    private fun pegar(url: String, soComeco: Boolean = false): Pair<Int, String>? {
        val c = URL(url).openConnection() as HttpURLConnection
        return try {
            c.connectTimeout = 15_000; c.readTimeout = 30_000
            Vk.cabecalhos(this).forEach { (k, v) -> c.setRequestProperty(k, v) }
            if (soComeco) c.setRequestProperty("Range", "bytes=0-65535")
            val code = c.responseCode
            val txt = if (soComeco || code !in 200..299) "" else c.inputStream.use { String(it.readBytes().let { b -> if (b.size > 2_000_000) b.copyOf(2_000_000) else b }) }
            if (soComeco && code in 200..299) runCatching { c.inputStream.use { it.read(ByteArray(8192)) } }
            code to txt
        } catch (e: IOException) { null } finally { c.disconnect() }
    }

    // ---------------------------------------------------------------- 4. mesma posição + progresso

    private fun posicionar(t: JSONObject) {
        val antiga = t.optString("a")
        val nova = t.optString("n")
        val titulo = t.optString("t")
        val donoLista = t.optString("dl")
        val album = t.optString("al")
        val eu = Vk.usuario(this) ?: throw Definitiva("Entre no VK Vídeo pela aba Site primeiro.")
        mostrar(titulo, "4 de 4 · Pondo na mesma posição da lista…", -1)
        fun ler() = VkEnvio.videosDaLista(this, donoLista, album).map { "${it.first}_${it.second}" }
        var atual = ler()
        // o vídeo novo ainda não entrou na lista (o VK estava processando): põe agora
        var tentativas = 0
        while (nova !in atual) {
            verCancelar(antiga)
            runCatching {
                Vk.chamar(this, "video.addToAlbum", mapOf("target_id" to eu, "album_ids" to album,
                    "owner_id" to nova.substringBeforeLast('_'), "video_id" to nova.substringAfterLast('_')), insistir = 2, anotar = false)
            }
            dormir(antiga, 3_000)
            atual = ler()
            if (nova in atual) break
            if (++tentativas >= 6) throw IOException("o VK ainda não aceitou o vídeo novo na lista")
            dormir(antiga, 20_000)
        }
        var mesmaPosicao = false
        val tamanho = VkEnvio.tamanhoDaLista(this, donoLista, album)
        val desejada = VkConserto.ordemDesejada(atual, nova, antiga)
        when {
            // leitura incompleta: mexer só numa parte embaralharia o resto — melhor não mexer
            tamanho > atual.size -> Registro.info(this, "VK", "conserto do vídeo $antiga: li ${atual.size} de $tamanho vídeos da lista — posição não ajustada")
            desejada == null -> Registro.info(this, "VK", "conserto do vídeo $antiga: o antigo não está mais na lista — o novo ficou onde o VK pôs")
            desejada == atual -> mesmaPosicao = true
            else -> {
                // refazer a inclusão põe o vídeo no topo; do último para o primeiro, só os que precisam (como "Ordenar lista")
                val mover = VkEnvio.quantosMover(atual, desejada)
                val aRefazer = desejada.take(mover)
                for ((n, k) in aRefazer.reversed().withIndex()) {
                    verCancelar(antiga)
                    mostrar(titulo, "4 de 4 · Pondo na mesma posição da lista… ${n + 1} de ${aRefazer.size}", (n + 1) * 100 / aRefazer.size)
                    val p = mapOf("target_id" to eu, "album_id" to album, "owner_id" to k.substringBeforeLast('_'), "video_id" to k.substringAfterLast('_'))
                    Vk.chamar(this, "video.removeFromAlbum", p)
                    Thread.sleep(340)
                    try { Vk.chamar(this, "video.addToAlbum", p) } catch (e: Exception) { Thread.sleep(1500); Vk.chamar(this, "video.addToAlbum", p) }
                    Thread.sleep(340)   // o VK limita os pedidos por segundo
                }
                val depois = runCatching { ler() }.getOrDefault(emptyList())
                mesmaPosicao = depois.indexOf(nova) >= 0 && depois.indexOf(nova) == depois.indexOf(antiga) - 1
                Registro.info(this, "VK", "conserto do vídeo $antiga: ${aRefazer.size} vídeo(s) refeitos na lista · posição " +
                    if (mesmaPosicao) "conferida" else "diferente da esperada")
            }
        }
        // a aula consertada leva junto o progresso (onde parou / concluída) e já aparece na playlist guardada
        Progresso.copiar(this, "vk-$antiga", "vk-$nova")
        runCatching { Vk.lerVideo(this, nova)?.let { Vk.trocarNaListaGuardada(this, antiga, it) } }
        runCatching { VkConserto.arquivo(this, antiga).delete() }
        VkConserto.alterar(this, antiga) { it.put("f", VkConserto.DECIDIR).put("pos", mesmaPosicao) }
        Registro.info(this, "VK", "conserto do vídeo $antiga: pronto (novo $nova)")
        avisar(t, "Aula consertada no VK ✓",
            "Toca normalmente de novo" + (if (mesmaPosicao) ", na mesma posição da lista" else "") + ". Toque para decidir sobre o vídeo antigo.", true)
    }

    // ---------------------------------------------------------------- fim: cancelado / falhou

    private fun cancelar(antiga: String) {
        val t = VkConserto.obter(this, antiga)
        cancelarPedido = null
        // vídeo novo já enviado (e ainda sem decisão): apaga, para não ficar repetido na conta
        (t?.optString("r")?.takeIf { it.isNotEmpty() } ?: t?.optString("n")?.takeIf { it.isNotEmpty() })?.let { k ->
            runCatching { Vk.chamar(this, "video.delete", mapOf("owner_id" to k.substringBeforeLast('_'), "video_id" to k.substringAfterLast('_'))) }
        }
        VkConserto.remover(this, antiga)
        Registro.info(this, "VK", "conserto do vídeo $antiga: cancelado")
        if (t != null) avisar(t, "Conserto cancelado", "Nada foi apagado do vídeo antigo.", false)
    }

    private fun falhou(antiga: String, msg: String) {
        val t = VkConserto.obter(this, antiga)
        t?.optString("r")?.takeIf { it.isNotEmpty() }?.let { k ->
            runCatching { Vk.chamar(this, "video.delete", mapOf("owner_id" to k.substringBeforeLast('_'), "video_id" to k.substringAfterLast('_'))) }
        }
        VkConserto.remover(this, antiga)
        Registro.erro(this, "VK", "conserto do vídeo $antiga não terminou: $msg")
        if (t != null) avisar(t, "Não deu para consertar a aula", msg, false)
    }

    // ---------------------------------------------------------------- notificações

    private fun mb(b: Long) = if (b >= 1024L * 1024 * 1024) String.format(java.util.Locale("pt", "BR"), "%.2f GB", b / 1073741824.0)
        else "${b / (1024 * 1024)} MB"

    private fun abrir(decidir: String? = null): PendingIntent {
        val i = Intent(this, PlaylistsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        if (decidir != null) i.putExtra("conserto_vk", decidir)
        return PendingIntent.getActivity(this, (decidir ?: "").hashCode() + 7411, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun notif(titulo: String, texto: String, pct: Int): Notification {
        val atual = VkConserto.proxima(this)?.optString("a")
        val b = NotificationCompat.Builder(this, CANAL)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("Consertando: $titulo")
            .setContentText(texto)
            .setStyle(NotificationCompat.BigTextStyle().bigText(texto))
            .setOngoing(true).setOnlyAlertOnce(true)
            .setContentIntent(abrir())
        if (pct in 0..100) b.setProgress(100, pct, false) else b.setProgress(0, 0, true)
        if (atual != null) b.addAction(0, "Cancelar", PendingIntent.getService(this, 7412,
            Intent(this, ConsertoVkService::class.java).putExtra("cancelar", atual),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        return b.build()
    }

    private var ultimaNotif = 0L
    private fun mostrar(titulo: String, texto: String, pct: Int) {
        val agora = System.currentTimeMillis()
        if (agora - ultimaNotif < 700) return
        ultimaNotif = agora
        runCatching { nm.notify(ID, notif(titulo, texto, pct)) }
    }

    private fun avisar(t: JSONObject, titulo: String, texto: String, decidir: Boolean) {
        runCatching {
            nm.notify(("conserto" + t.optString("a")).hashCode(), NotificationCompat.Builder(this, CANAL_AVISO)
                .setSmallIcon(if (decidir) android.R.drawable.stat_sys_upload_done else android.R.drawable.stat_notify_error)
                .setContentTitle(titulo)
                .setContentText(t.optString("t"))
                .setStyle(NotificationCompat.BigTextStyle().bigText("${t.optString("t")}\n$texto"))
                .setAutoCancel(true)
                .setContentIntent(abrir(if (decidir) t.optString("a") else null))
                .build())
        }
    }
}
