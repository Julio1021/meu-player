package com.meuapp.player

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat

/**
 * Preparar as aulas do TeraBox antes de assistir. O TeraBox só converte um vídeo para "em partes" quando
 * alguém pede; aqui o app faz esse pedido com antecedência (só a lista de partes, nunca o vídeo) e vai
 * conferindo. Só no Wi-Fi, poucas aulas por vez, e para se o TeraBox começar a recusar.
 */
object TeraPreparo {
    class Aula(val id: String, val nome: String, val url: String)

    sealed class Resposta {
        object Pronta : Resposta()
        class Preparando(val prontos: Int) : Resposta()
        class Recusada(val motivo: String) : Resposta()
        /** Não adianta continuar com as outras (login vencido). */
        class Parar(val motivo: String) : Resposta()
        object SemInternet : Resposta()
    }

    /** Situação para a tela e a notificação. */
    class Andamento(val prontas: Int, val total: Int, val agora: String, val recado: String = "")
    class Fim(val prontas: Int, val falhas: Int, val motivo: String?)

    /**
     * O trabalho em si, sem Android (testado em TeraPreparoTest): até [juntas] aulas convertendo ao mesmo
     * tempo; confere cada uma a cada 30 s; a que não anda em 15 min volta para o fim da fila (até 2 vezes).
     */
    class Motor(
        private val sondar: (Aula) -> Resposta, private val dormir: (Long) -> Unit, private val agora: () -> Long,
        private val wifi: () -> Boolean, private val parar: () -> Boolean, private val limiteMs: Long,
        private val aviso: (Andamento) -> Unit = {}, private val juntas: Int = 2, private val novas: () -> List<Aula> = { emptyList() }
    ) {
        private class Ativa(val aula: Aula, var vista: Long, var prontos: Int, var andou: Long)

        fun rodar(aulas: List<Aula>, jaProntas: Int = 0): Fim {
            val fila = ArrayDeque(aulas); val ativas = ArrayList<Ativa>(); val voltas = HashMap<String, Int>()
            var prontas = jaProntas; var total = jaProntas + aulas.size; var falhas = 0; var recusasSeguidas = 0; var semNet = 0
            val inicio = agora()
            fun avisar(recado: String = "") = aviso(Andamento(prontas, total, ativas.firstOrNull()?.aula?.nome ?: fila.firstOrNull()?.nome.orEmpty(), recado))
            while (true) {
                novas().let { if (it.isNotEmpty()) { fila.addAll(it); total += it.size } }
                if (fila.isEmpty() && ativas.isEmpty()) return Fim(prontas, falhas, null)
                if (parar()) return Fim(prontas, falhas, "parado")
                if (agora() - inicio > limiteMs) return Fim(prontas, falhas, "tempo")
                if (!wifi()) { avisar("Esperando o Wi-Fi"); dormir(15_000); continue }
                // primeiro as que já estão convertendo e é hora de conferir; depois uma nova, se couber
                val velha = ativas.firstOrNull { agora() - it.vista >= 30_000 }
                val aula = velha?.aula ?: if (ativas.size < juntas) fila.removeFirstOrNull() else null
                if (aula == null) { avisar(); dormir(3_000); continue }
                val r = sondar(aula)
                if (r !is Resposta.SemInternet) semNet = 0
                when (r) {
                    is Resposta.Pronta -> { prontas++; recusasSeguidas = 0; ativas.removeAll { it.aula.id == aula.id } }
                    is Resposta.Preparando -> {
                        recusasSeguidas = 0
                        val a = velha ?: Ativa(aula, agora(), r.prontos, agora()).also { ativas += it }
                        a.vista = agora()
                        if (r.prontos > a.prontos) { a.prontos = r.prontos; a.andou = agora() }
                        else if (agora() - a.andou > 15 * 60_000L) {
                            ativas.remove(a)
                            val n = (voltas[aula.id] ?: 0) + 1; voltas[aula.id] = n
                            if (n <= 2) fila.addLast(aula) else falhas++
                        }
                    }
                    is Resposta.Recusada -> {
                        falhas++; ativas.removeAll { it.aula.id == aula.id }
                        if (++recusasSeguidas >= 3) return Fim(prontas, falhas, r.motivo)
                    }
                    is Resposta.Parar -> return Fim(prontas, falhas, r.motivo)
                    is Resposta.SemInternet -> {
                        if (velha == null) fila.addFirst(aula) else velha.vista = agora()
                        if (++semNet >= 20) return Fim(prontas, falhas, "a internet falhou várias vezes")
                        avisar("Sem internet; tentando de novo"); dormir(15_000); continue
                    }
                }
                avisar()
                dormir(2_000)   // devagar: um pedido a cada 2 segundos
            }
        }
    }

    // ---------------------------------------------------------------- aulas que se sabe prontas

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("terabox_prontas", Context.MODE_PRIVATE)
    fun marcarPronta(ctx: Context, mediaId: String) { if (!prefs(ctx).contains(mediaId)) prefs(ctx).edit().putBoolean(mediaId, true).apply() }
    fun esquecerPronta(ctx: Context, mediaId: String) { if (prefs(ctx).contains(mediaId)) prefs(ctx).edit().remove(mediaId).apply() }
    fun pronta(ctx: Context, mediaId: String) = prefs(ctx).contains(mediaId)

    fun aulas(videos: List<VideoAula>) = videos.map { Aula(it.id, it.nome, it.url) }

    // ---------------------------------------------------------------- por trás, ao abrir um capítulo

    @Volatile private var porTras: Thread? = null
    @Volatile private var vez = 0

    /** Abriu um capítulo: já pede as próximas [videos] (até 5 ainda não prontas), por no máximo 20 min. */
    fun adiantar(ctx: Context, videos: List<VideoAula>) {
        val app = ctx.applicationContext
        if (Qualidade.redeMedida(app) || TeraPreparoService.rodando) return
        val alvo = aulas(videos).filter { !pronta(app, it.id) }.take(5)
        if (alvo.isEmpty()) return
        val minha = ++vez   // um capítulo por vez: o mais novo substitui o anterior
        porTras = Thread({
            runCatching {
                Motor({ Terabox.sondarPreparo(app, it) }, { Thread.sleep(it) }, System::currentTimeMillis, { !Qualidade.redeMedida(app) },
                    { vez != minha || TeraPreparoService.rodando }, 20 * 60_000L).rodar(alvo)
            }.onSuccess { f -> if (f.motivo == null || f.falhas > 0) Registro.info(app, "TeraBox", "adiantadas ${f.prontas} de ${alvo.size} aulas" + (f.motivo?.let { " · $it" } ?: "")) }
        }, "terabox-adiantar").apply { isDaemon = true; start() }
    }

    // ---------------------------------------------------------------- matéria inteira (serviço com notificação)

    /** Aulas pedidas e ainda não entregues ao serviço. */
    private val pedidas = ArrayList<Aula>()
    private val vistas = HashSet<String>()
    @Volatile var andamento: Andamento? = null
    @Volatile var parar = false

    internal fun retirarPedidas(): List<Aula> = synchronized(pedidas) { pedidas.toList().also { pedidas.clear() } }
    internal fun terminou() = synchronized(pedidas) { vistas.clear(); pedidas.clear(); andamento = null }

    /** Pede para preparar [aulas]; se já estiver rodando, entram no fim da fila. Devolve quantas entraram. */
    fun preparar(ctx: Context, aulas: List<Aula>): Int {
        val n = synchronized(pedidas) { aulas.filter { !pronta(ctx, it.id) && vistas.add(it.id) }.also { pedidas += it }.size }
        if (n == 0) return 0
        parar = false
        val i = Intent(ctx, TeraPreparoService::class.java)
        if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
        return n
    }
}

/** Prepara a matéria inteira com o app fechado: notificação com "12 de 30 prontas" e botão Parar. */
class TeraPreparoService : Service() {
    companion object {
        private const val CANAL = "preparo_terabox"
        private const val ID = 74_21
        @Volatile var rodando = false
    }

    private val nm by lazy { getSystemService(NotificationManager::class.java) }
    private var trava: android.os.PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel(CANAL, "Preparo de aulas do TeraBox", NotificationManager.IMPORTANCE_LOW))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.getBooleanExtra("parar", false) == true) TeraPreparo.parar = true
        ServiceCompat.startForeground(this, ID, notif(TeraPreparo.andamento, null),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0)
        if (!rodando) { rodando = true; Thread({ trabalhar() }, "terabox-preparo").start() }
        return START_NOT_STICKY
    }

    private fun trabalhar() {
        var fim: TeraPreparo.Fim? = null
        try {
            trava = getSystemService(android.os.PowerManager::class.java)
                .newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "MeuPlayer:terabox-preparo").apply { acquire(6 * 3600_000L) }
            fim = TeraPreparo.Motor({ Terabox.sondarPreparo(this, it) }, { Thread.sleep(it) }, System::currentTimeMillis,
                { !Qualidade.redeMedida(this) }, { TeraPreparo.parar }, 6 * 3600_000L,
                { a -> val antes = TeraPreparo.andamento; TeraPreparo.andamento = a
                    if (antes == null || antes.prontas != a.prontas || antes.agora != a.agora || antes.recado != a.recado || antes.total != a.total) nm.notify(ID, notif(a, null)) },
                novas = { TeraPreparo.retirarPedidas() }).rodar(emptyList())
            Registro.info(this, "TeraBox", "preparo: ${fim.prontas} prontas, ${fim.falhas} sem sucesso" + (fim.motivo?.let { " · $it" } ?: ""))
        } catch (e: Throwable) { Registro.erro(this, "TeraBox", "preparo das aulas parou", e) }
        finally {
            runCatching { trava?.takeIf { it.isHeld }?.release() }
            TeraPreparo.terminou()
            rodando = false
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            // resultado (a não ser que a própria pessoa tenha parado)
            fim?.takeIf { it.motivo != "parado" && it.prontas + it.falhas > 0 }?.let { runCatching { nm.notify(ID + 1, notif(null, it)) } }
            stopSelf()
        }
    }

    private fun notif(a: TeraPreparo.Andamento?, fim: TeraPreparo.Fim?): Notification {
        val abrir = PendingIntent.getActivity(this, 0, Intent(this, PlaylistsActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val b = NotificationCompat.Builder(this, CANAL).setSmallIcon(R.drawable.ms_nuvem).setContentIntent(abrir).setOnlyAlertOnce(true)
        if (fim != null) {
            val n = "${fim.prontas} ${if (fim.prontas == 1) "aula pronta" else "aulas prontas"}"
            val resto = when (fim.motivo) { null -> ""; "tempo" -> " · parei depois de 6 horas; peça de novo para continuar"; else -> " · parei: ${fim.motivo}" }
            val t = n + (if (fim.falhas > 0) " · ${fim.falhas} não deram certo" else "") + resto
            return b.setContentTitle("Aulas do TeraBox preparadas").setContentText(t).setStyle(NotificationCompat.BigTextStyle().bigText(t)).setAutoCancel(true).build()
        }
        val parar = PendingIntent.getService(this, 1, Intent(this, TeraPreparoService::class.java).putExtra("parar", true), PendingIntent.FLAG_IMMUTABLE)
        return b.setContentTitle(if (a == null) "Preparando aulas do TeraBox" else "TeraBox: ${a.prontas} de ${a.total} aulas prontas")
            .setContentText(a?.recado?.takeIf { it.isNotBlank() } ?: a?.agora.orEmpty())
            .setProgress(a?.total ?: 0, a?.prontas ?: 0, a == null).setOngoing(true).addAction(R.drawable.ic_fechar, "Parar", parar).build()
    }
}
