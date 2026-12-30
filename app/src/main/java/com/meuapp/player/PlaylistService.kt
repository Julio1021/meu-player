package com.meuapp.player

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.media3.common.MimeTypes
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/** Playlist que está tocando (montada pela tela do capítulo, no mesmo processo). */
object PlaylistAtual {
    var slug = ""
    var chapterId = ""
    var nomeCapitulo = ""
    val itens = LinkedHashMap<String, MediaItem>()      // mediaId -> item completo, na melhor qualidade
    val secaoDe = HashMap<String, String>()             // mediaId -> título da seção
    val economica = HashMap<String, String>()           // mediaId -> endereço que gasta menos dados (até 480p)
    val minima = HashMap<String, String>()              // mediaId -> endereço da menor qualidade (144p/240p)
    val duracoes = HashMap<String, Int>()               // mediaId -> duração em segundos (0 = ainda não se sabe)
    val melhor = HashMap<String, String>()              // mediaId -> fonte que deu a maior imagem (conferida tocando)
    val fontes = HashMap<String, List<Pair<String, String>>>() // mediaId -> (rótulo, endereço) de todas as fontes
    var secoes: List<Secao> = emptyList()               // seções da playlist (para baixar um vídeo pelo player)

    /** Rótulo da fonte que já se mostrou maior neste curso (ex.: "720p", "em partes"), para começar por ela. */
    fun fontePreferida(ctx: android.content.Context, slug: String): String? =
        ctx.getSharedPreferences("fonte_max", android.content.Context.MODE_PRIVATE).getString("r:$slug", null)

    /**
     * Endereço a tocar no lugar do principal para a qualidade pedida; null = o principal (que já é a
     * melhor). Testada em QualidadeTest.
     */
    internal fun alvo(id: String, modo: String): String? = when (modo) {
        Qualidade.ECO -> economica[id]
        Qualidade.MIN -> minima[id] ?: economica[id]
        else -> melhor[id]
    }

    /** VK: o vídeo mudou de nome. Atualiza a playlist na memória e devolve o nome curto (o que o player mostra). */
    fun trocarNome(id: String, novo: String): String {
        val curto = Nomes.curto(novo, secaoDe[id].orEmpty())
        itens[id]?.let { itens[id] = comTitulo(it, curto) }
        secoes = Vk.comNomesNovos(secoes, listOf(id to novo))
        return curto
    }

    /** O mesmo item com outro título (mesmo endereço: o player não recomeça). */
    fun comTitulo(m: MediaItem, titulo: String): MediaItem =
        m.buildUpon().setMediaMetadata(m.mediaMetadata.buildUpon().setTitle(titulo).setDisplayTitle(titulo).build()).build()

    /** O item na qualidade pedida (baixados tocam sempre do aparelho). */
    fun item(id: String, modo: String): MediaItem? {
        val base = itens[id] ?: return null
        val alvo = alvo(id, modo) ?: return base
        return base.buildUpon().setUri(alvo)
            .setMimeType(if (CursoApi.ehHls(alvo)) MimeTypes.APPLICATION_M3U8 else null)
            .build()
    }
}

/**
 * Qualidade dos vídeos: automática (máxima no Wi-Fi; nos dados móveis, econômica
 * ou economia máxima, à escolha), sempre máxima, sempre econômica (até 480p) ou
 * sempre economia máxima (a menor que o site tiver, 144p/240p). A escolha fica salva.
 */
object Qualidade {
    const val AUTO = "auto"
    const val MAX = "max"
    const val ECO = "eco"
    const val MIN = "min"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("player", Context.MODE_PRIVATE)
    fun modo(ctx: Context) = prefs(ctx).getString("qualidade_playlist", AUTO) ?: AUTO
    fun definir(ctx: Context, m: String) = prefs(ctx).edit().putString("qualidade_playlist", m).apply()

    /**
     * Rede medida informada pelo aviso de troca de rede (a rede padrão nova), com o horário.
     * Logo depois da troca o Android ainda pode responder pela rede antiga; o aviso já traz a nova.
     */
    @Volatile var medidaAvisada: Boolean? = null
    @Volatile var medidaAvisadaEm = 0L

    /** Dados móveis (ou Wi-Fi limitado, como o roteador do celular). */
    fun redeMedida(ctx: Context): Boolean {
        medidaAvisada?.takeIf { System.currentTimeMillis() - medidaAvisadaEm < 10_000 }?.let { return it }
        return runCatching { ctx.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered }.getOrDefault(false)
    }

    /** No modo automático, o que usar nos dados móveis: [ECO] ou [MIN]. */
    fun nosDados(ctx: Context) = if (prefs(ctx).getString("qualidade_dados", ECO) == MIN) MIN else ECO
    fun definirNosDados(ctx: Context, m: String) = prefs(ctx).edit().putString("qualidade_dados", m).apply()

    fun efetiva(ctx: Context) = modo(ctx).let { m -> if (m == AUTO) efetiva(m, redeMedida(ctx), nosDados(ctx)) else efetiva(m, false, ECO) }

    /**
     * A regra (testada em QualidadeTest): o modo escolhido vale como está; no automático,
     * Wi-Fi comum = máxima, rede medida (dados móveis) = o que foi escolhido para os dados.
     */
    fun efetiva(modo: String, redeMedida: Boolean, nosDados: String) = when (modo) {
        MAX -> MAX
        ECO -> ECO
        MIN -> MIN
        else -> if (redeMedida) nosDados else MAX
    }

    /** Qual variante de um vídeo em partes baixar (lista da melhor para a pior). Testada em QualidadeTest. */
    fun variante(vs: List<HlsCliente.Variante>, nivel: String): HlsCliente.Variante = when (nivel) {
        ECO -> vs.firstOrNull { it.altura in 1..480 } ?: vs.last()   // econômica: a melhor até 480p
        MIN -> vs.last()                                              // economia máxima: a menor
        else -> vs.first()                                            // máxima
    }

    /** Gasta menos que a máxima (econômica ou economia máxima). */
    fun economiza(m: String) = m == ECO || m == MIN

    fun nome(m: String) = when (m) {
        ECO -> "Econômica"
        MIN -> "Economia máxima"
        AUTO -> "Automática"
        else -> "Máxima"
    }

    /** Sigla do botão do player: HD, SD ou Mín. */
    fun sigla(m: String) = when (m) { ECO -> "SD"; MIN -> "Mín"; else -> "HD" }

    /** Texto curto: "Auto · Máxima", "Econômica", "Economia máxima"… */
    fun rotulo(ctx: Context): String {
        val ef = nome(efetiva(ctx))
        return if (modo(ctx) == AUTO) "Auto · $ef" else ef
    }

    /** Opções do menu (mesma ordem em Ajustes e no player). */
    val modos = arrayOf(AUTO, MAX, ECO, MIN)
    fun descricoes(ctx: Context) = arrayOf(
        "Automática — máxima no Wi-Fi, ${if (nosDados(ctx) == MIN) "economia máxima" else "econômica"} nos dados móveis",
        "Sempre a melhor qualidade (mesmo nos dados móveis)",
        "Econômica — até 480p (gasta bem menos dados)",
        "Economia máxima — a menor que houver, 144p (gasta o mínimo)"
    )

    /** Pergunta o que usar nos dados móveis no modo automático; [depois] roda ao escolher. */
    fun escolherNosDados(ctx: Context, depois: () -> Unit) {
        val opcoes = arrayOf(ECO, MIN)
        Janela(ctx)
            .setTitle("Automática: nos dados móveis")
            .setSingleChoiceItems(arrayOf("Econômica — até 480p", "Economia máxima — a menor (144p)"), opcoes.indexOf(nosDados(ctx))) { d, i ->
                definirNosDados(ctx, opcoes[i])
                d.dismiss()
                depois()
            }
            .setNegativeButton("Fechar", null)
            .show()
    }

    /** Qualidade escolhida por último para baixar (máxima, econômica ou economia máxima). */
    fun paraBaixar(ctx: Context): String {
        val p = prefs(ctx)
        p.getString("baixar_qualidade", null)?.let { return if (it == ECO || it == MIN) it else MAX }
        return if (p.getBoolean("baixar_economica", false)) ECO else MAX   // escolha da versão anterior
    }
    fun definirParaBaixar(ctx: Context, m: String) = prefs(ctx).edit().putString("baixar_qualidade", m).apply()

    /** Bytes por segundo aproximados (para estimar o tamanho dos downloads). */
    fun bytesPorSegundo(m: String) = when (m) { ECO -> 50_000L; MIN -> 20_000L; else -> 130_000L }
}

/**
 * Toca a playlist em segundo plano: notificação, tela de bloqueio, fone e
 * Bluetooth (anterior/próximo pulam de vídeo). Guarda a posição e marca como
 * concluído o vídeo que termina.
 */
@OptIn(UnstableApi::class)
class PlaylistService : MediaSessionService() {

    companion object {
        /** Serviço rodando (mesmo processo): a tela do player pede a troca de qualidade por aqui. */
        @Volatile var instancia: PlaylistService? = null

        /** Tela do player aberta e visível (fora da janela flutuante): ela mostra o "A seguir". */
        @Volatile var telaAtiva = false

        /** O último fim de vídeo foi parada do timer "fim desta aula" (a tela não deve seguir). */
        @Volatile var parouPeloTimer = false

        /** O usuário tocou em "Cancelar" no "A seguir": fica pausado no fim. */
        @Volatile var aSeguirCancelado = false

        /** Marca o começo pedido pela tela do player. */
        const val DA_TELA = "da_tela"
    }

    private var sessao: MediaSession? = null
    private var modoAplicado: String? = null
    private var redeCallback: ConnectivityManager.NetworkCallback? = null
    private val handler = Handler(Looper.getMainLooper())
    private var anterior: String? = null

    /** Margem de pré-carregamento em uso (lida na thread do player; muda com a rede e os Ajustes). */
    @Volatile private var alvoPrecargaMs = 120_000L
    fun atualizarPrecarga() { alvoPrecargaMs = Precarga.atualMs(this) }

    // ---- retomada automática depois de uma falha de rede/servidor (link vencido, troca de rede…)
    private var tentativas = 0
    private val esperas = longArrayOf(1_500, 3_000, 6_000, 12_000, 20_000, 30_000)
    private val retomar = Runnable {
        val p = sessao?.player ?: return@Runnable
        if (p.playerError == null) return@Runnable
        // 1ª tentativa: o mesmo link (queda de conexão). Da 2ª em diante: link novo do VK
        // (trocar de rede já pede outro sozinho, pois o link vale só para o IP de quem pediu)
        // Exceção, só no VK: o celular tem internet, mas aquele servidor de vídeo não atende
        // (ConnectException) — insistir no mesmo link é esperar à toa; pede link novo (outro servidor) já.
        if (tentativas >= 2 || servidorVkFora(p) || (vk5xx > 0 && vk5xxId == p.currentMediaItem?.mediaId)) p.currentMediaItem?.let { Vk.esquecer(it.mediaId); Vk.esquecer(it.localConfiguration?.uri?.toString())
            Gran.esquecer(it.mediaId); Gran.esquecer(it.localConfiguration?.uri?.toString())
            Focus.esquecer(it.mediaId)
            Direcao.esquecer(it.mediaId)
            Ok.esquecer(it.mediaId); Ok.esquecer(it.localConfiguration?.uri?.toString())
            PcloudCurso.esquecer(it.mediaId)
            Terabox.esquecer(it.mediaId) }
        p.prepare()   // continua do mesmo ponto, tocando se estava tocando
    }
    private val zerarTentativas = Runnable { tentativas = 0 }

    // ---- VK: aula com o vídeo em partes quebrado no servidor (erro 500–599 repetido).
    // Para de insistir e a tela oferece: tentar de novo, tocar pelo arquivo (.mp4) ou pular.
    // Nada muda nas aulas que tocam normalmente.
    @Volatile var vkComDefeito: String? = null
        private set
    private var vk5xx = 0
    private var vk5xxId: String? = null

    /** Código do erro de servidor (500–599) do VK neste erro, ou null. */
    private fun erroServidorVk(e: androidx.media3.common.PlaybackException, p: Player): Int? {
        if (p.currentMediaItem?.mediaId?.startsWith("vk-") != true) return null
        return generateSequence<Throwable>(e) { it.cause }.take(8)
            .filterIsInstance<androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException>()
            .firstOrNull { it.responseCode in 500..599 }?.responseCode
    }

    /** A aula atual do VK está tocando pelo vídeo em partes (HLS)? */
    fun vkEmPartes(): Boolean =
        sessao?.player?.currentMediaItem?.localConfiguration?.uri?.toString()?.let { Vk.ehPseudo(it) && it.endsWith(".m3u8") } == true

    /** VK: vídeo renomeado fora do player. Se ele está na playlist que toca, troca o nome lá, sem parar. */
    fun trocarNome(id: String, titulo: String) {
        val p = sessao?.player ?: return
        val i = (0 until p.mediaItemCount).firstOrNull { p.getMediaItemAt(it).mediaId == id } ?: return
        p.replaceMediaItem(i, PlaylistAtual.comTitulo(p.getMediaItemAt(i), titulo))
    }

    // ---- TeraBox: aula que ele ainda está preparando. Enquanto a tela está aberta, confere a cada
    // 30 s e começa sozinha quando fica pronta. A pessoa também pode tocar só a parte pronta, ou o original.
    @Volatile var tbEspera: Terabox.Preparando? = null
        private set
    @Volatile private var idAtual: String? = null
    @Volatile var fimDeParteEm = 0L
        private set
    private var tbDesde = 0L
    /** Vai começar pela parte pronta: a tela não mostra o aviso de espera. */
    @Volatile var tbComecando = false
        private set
    private val tbConferir = object : Runnable {
        override fun run() {
            val p = sessao?.player ?: return
            if (tbEspera == null || p.playerError == null) return
            // com a tela apagada, só confere no Wi-Fi (para quem está ouvindo)
            if (!telaAtiva && Qualidade.redeMedida(this@PlaylistService)) { handler.postDelayed(this, 30_000); return }
            Terabox.esquecer(p.currentMediaItem?.mediaId)
            p.prepare()
        }
    }

    private fun esperarTerabox(e: Terabox.Preparando, erro: androidx.media3.common.PlaybackException, p: Player) {
        handler.removeCallbacks(retomar); handler.removeCallbacks(zerarTentativas); handler.removeCallbacks(tbConferir)
        encerrarRecuperacao()
        val primeira = tbEspera?.id != e.id
        if (primeira) {
            tbDesde = System.currentTimeMillis()
            ErrosPlayer.anotar(this, p, erro, 1, !telaAtiva, true)
        }
        if (primeira || tbEspera?.prontos != e.prontos) Registro.info(this, "TeraBox", "vídeo ${e.id}: em preparo, ${e.prontos} de ${e.total} s prontos · ${e.detalhe}")
        tbEspera = e
        // já há pelo menos 3 min à frente do ponto atual: começa por eles, e o resto entra sozinho
        val pos = (p.currentPosition / 1000).toInt()
        if (Terabox.comecaSozinha(e.prontos, pos)) {
            if (primeira && telaAtiva) android.widget.Toast.makeText(this, "Tocando o que já está pronto (${e.prontos / 60} min). O resto entra sozinho.", android.widget.Toast.LENGTH_LONG).show()
            tbComecando = true
            Terabox.aceitarParte("tb-${e.id}", pos + 30)
            handler.post { p.prepare() }
            return
        }
        tbComecando = false
        val espera = System.currentTimeMillis() - tbDesde
        if (espera < 3 * 3600_000L) handler.postDelayed(tbConferir, if (espera < 30 * 60_000L) 30_000L else 120_000L)
    }

    /** Confere já se a aula do TeraBox ficou pronta. */
    fun conferirTerabox() {
        val p = sessao?.player ?: return
        handler.removeCallbacks(tbConferir)
        tbDesde = System.currentTimeMillis()
        Terabox.esquecer(p.currentMediaItem?.mediaId)
        p.prepare(); p.play()
    }

    /** Toca a parte da aula que já está pronta (a partir do ponto atual). */
    fun tocarParteTerabox() {
        val p = sessao?.player ?: return
        val id = p.currentMediaItem?.mediaId ?: return
        Terabox.aceitarParte(id, (p.currentPosition / 1000).toInt() + 30)
        conferirTerabox()
    }

    /** Terminou a parte pronta: segue do mesmo ponto quando houver mais 2 min (ou a aula inteira). */
    private fun continuarTerabox(p: Player, id: String) {
        fimDeParteEm = System.currentTimeMillis()
        salvar()
        Terabox.aceitarParte(id, (p.currentPosition / 1000).toInt() + 120)
        val u = PlaylistAtual.item(id, Qualidade.efetiva(this))?.localConfiguration?.uri?.toString() ?: return
        trocarEndereco(p, Terabox.renovado(u), MimeTypes.APPLICATION_M3U8, tocar = true)
    }

   // ---- TeraBox tocando o original: se travar, não abrir ou o celular não souber decodificar, volta
    // sozinho para o vídeo em partes, no mesmo ponto
    private var tbPulouEm = 0L
    private val tbTravadas = ArrayList<Long>()
    @Volatile private var tocandoOriginal = false   // lido pela linha de carregamento do player
    private val tbDemorou = Runnable {
        val p = sessao?.player ?: return@Runnable
        if (p.playbackState == Player.STATE_BUFFERING && p.playWhenReady) voltarParaPartes("demorou demais para carregar")
    }
    private fun noOriginal() = Terabox.ehOriginal(sessao?.player?.currentMediaItem?.localConfiguration?.uri?.toString())

    private fun vigiarOriginal(estado: Int) {
        handler.removeCallbacks(tbDemorou)
        if (!noOriginal() || estado != Player.STATE_BUFFERING) return
        handler.postDelayed(tbDemorou, 60_000)
        val agora = System.currentTimeMillis()
        if (agora - tbPulouEm < 5_000 || sessao?.player?.playWhenReady != true) return   // carregar depois de abrir ou pular é normal
        tbTravadas.removeAll { agora - it > 300_000 }; tbTravadas += agora
        if (tbTravadas.size >= 5) handler.post { voltarParaPartes("travou 5 vezes em 5 minutos") }
    }

    private fun voltarParaPartes(motivo: String, detalhe: String = ""): Boolean {
        val p = sessao?.player ?: return false
        val id = p.currentMediaItem?.mediaId ?: return false
        if (!noOriginal()) return false
        handler.removeCallbacks(tbDemorou); handler.removeCallbacks(retomar)
        tbTravadas.clear(); tentativas = 0; encerrarRecuperacao()
        Terabox.desistirDoOriginal(id, motivo + detalhe)
        Registro.info(this, "TeraBox", "original: $motivo$detalhe — voltou ao vídeo em partes")
        if (telaAtiva) android.widget.Toast.makeText(this, "O original $motivo. Voltei para o vídeo em partes", android.widget.Toast.LENGTH_LONG).show()
        val u = PlaylistAtual.item(id, Qualidade.efetiva(this))?.localConfiguration?.uri?.toString() ?: return false
        trocarEndereco(p, u, MimeTypes.APPLICATION_M3U8, tocar = p.playWhenReady)
        return true
    }

    /** Erro com o original tocando: true = já resolvido aqui (voltou para as partes). */
    private fun erroNoOriginal(e: androidx.media3.common.PlaybackException): Boolean {
        if (!noOriginal()) return false
        if (Qualidade.redeMedida(this)) { aplicarQualidade(); if (!noOriginal()) return true }
        // queda de internet ou link vencido: as primeiras tentativas são as normais (com link novo)
        val codigo = generateSequence<Throwable>(e) { it.cause }.take(8)
            .filterIsInstance<androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException>().firstOrNull()?.responseCode
        if (codigo != null && tentativas == 0) { Terabox.esquecer(sessao?.player?.currentMediaItem?.mediaId); return false }
        if (faltaRede(e) && tentativas < 3) return false
        val causa = generateSequence<Throwable>(e) { it.cause }.take(8).last()
        return voltarParaPartes(if (e.errorCode in 3000..5999) "não é compatível com este celular" else "não abriu",
            " (" + (codigo?.let { "HTTP $it" } ?: Registro.semSegredos("${e.errorCodeName} · ${causa.message.orEmpty().substringBefore("http").take(100)}")) + ")")
    }

    /** Toca o arquivo original da aula atual (só no Wi-Fi; a tela já mostrou o tamanho e perguntou). */
    fun tocarOriginalTerabox() {
        val p = sessao?.player ?: return
        val u = p.currentMediaItem?.localConfiguration?.uri?.toString()?.takeIf { Terabox.ehPseudo(it) } ?: return
        handler.removeCallbacks(tbConferir); tbEspera = null
        tentativas = 0; tbTravadas.clear()
        Registro.info(this, "TeraBox", "tocando o arquivo original, a pedido (Wi-Fi)")
        trocarEndereco(p, Terabox.enderecoOriginal(u), null, tocar = true)
    }

    private fun trocarEndereco(p: Player, u: String, tipo: String?, tocar: Boolean) {
        val atual = p.currentMediaItem ?: return
        val i = p.currentMediaItemIndex
        val pos = p.currentPosition.coerceAtLeast(0)
        p.replaceMediaItem(i, atual.buildUpon().setUri(u).setMimeType(tipo).build())
        p.seekTo(i, pos); p.prepare(); p.playWhenReady = tocar
    }

    /** TeraBox: pede de novo a aula atual na maior qualidade, no mesmo ponto. */
    fun renovarTerabox() {
        val p = sessao?.player ?: return
        val atual = p.currentMediaItem ?: return
        val u = atual.localConfiguration?.uri?.toString()?.takeIf { Terabox.ehPseudo(it) } ?: return
        val i = p.currentMediaItemIndex
        val pos = p.currentPosition.coerceAtLeast(0)
        val tocava = p.playWhenReady
        p.replaceMediaItem(i, atual.buildUpon().setUri(Terabox.renovado(u)).build())
        p.seekTo(i, pos); p.prepare(); p.playWhenReady = tocava
    }

    /** Botão "Tentar de novo" da aula com defeito: link novo do VK. */
    fun tentarDeNovoVk() {
        val p = sessao?.player ?: return
        vkComDefeito = null; vk5xx = 0; tentativas = 0
        p.currentMediaItem?.let { Vk.esquecer(it.mediaId); Vk.esquecer(it.localConfiguration?.uri?.toString()) }
        p.prepare(); p.play()
    }

    /**
     * Botão "Tocar pelo arquivo": troca só esta aula para o .mp4 do VK, no mesmo ponto.
     * Nos dados móveis, a menor qualidade da aula (gasta igual ou menos que o vídeo em partes);
     * no Wi-Fi, a qualidade escolhida no app. O player continua puxando aos poucos (pré-carga normal).
     */
    fun tocarVkPeloArquivo(): Boolean {
        val p = sessao?.player ?: return false
        val atual = p.currentMediaItem ?: return false
        val chave = atual.mediaId.takeIf { it.startsWith("vk-") }?.removePrefix("vk-") ?: return false
        val dados = Qualidade.redeMedida(this)
        val q = if (dados) "min" else when (Qualidade.efetiva(this)) { Qualidade.MIN -> "min"; Qualidade.ECO -> "eco"; else -> "max" }
        val novo = "https://vkvideo.ru/mp/$chave/$q.mp4"
        vkComDefeito = null; vk5xx = 0; vk5xxId = atual.mediaId; tentativas = 0
        Registro.info(this, "VK", "vídeo $chave: tocando pelo arquivo .mp4 (" +
            (if (q == "min") "menor qualidade" else if (q == "eco") "até 480p" else "melhor qualidade") + (if (dados) ", dados móveis" else ", Wi-Fi") + ")")
        val i = p.currentMediaItemIndex
        val pos = p.currentPosition.coerceAtLeast(0)
        p.replaceMediaItem(i, atual.buildUpon().setUri(novo).setMimeType(MimeTypes.VIDEO_MP4).build())
        p.seekTo(i, pos)
        p.prepare()
        p.playWhenReady = true
        return true
    }

    // ---- enquanto tenta retomar, o serviço fica em 1º plano e a CPU acordada.
    // Sem isso, na falha o Media3 tira o serviço do 1º plano (player parado) e o Android corta a
    // internet do app em 2º plano — todas as tentativas seguintes davam "Unable to resolve host"
    // (EAI_NODATA) até desistir, mesmo com o sinal de volta. Falta de rede espera até 10 min.
    private var recuperando = false
    private var recuperandoDesde = 0L
    private var redeBloqueada = false
    private var avisouEspera = false
    private var travaRecuperacao: android.os.PowerManager.WakeLock? = null
    private val ESPERA_REDE_MAX = 10 * 60_000L
    private val ESPERA_REDE_INTERVALO = 30_000L

    private fun comecarRecuperacao() {
        if (!recuperando) { recuperando = true; recuperandoDesde = System.currentTimeMillis(); avisouEspera = false }
        runCatching {
            val t = travaRecuperacao ?: (getSystemService(POWER_SERVICE) as android.os.PowerManager)
                .newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "MeuPlayer:retomar").apply { setReferenceCounted(false) }
                .also { travaRecuperacao = it }
            t.acquire(ESPERA_REDE_MAX + 60_000L)
        }
        sessao?.let { s -> runCatching { onUpdateNotification(s, true) } }
    }

    private fun encerrarRecuperacao() {
        if (!recuperando && travaRecuperacao?.isHeld != true) return
        recuperando = false
        runCatching { travaRecuperacao?.takeIf { it.isHeld }?.release() }
        // devolve ao Media3 a decisão normal (tocando: 1º plano; parado: pode sair)
        sessao?.let { s ->
            val p = s.player
            runCatching { onUpdateNotification(s, p.playWhenReady && (p.playbackState == Player.STATE_READY || p.playbackState == Player.STATE_BUFFERING)) }
        }
    }

    override fun onUpdateNotification(session: MediaSession, startInForegroundRequired: Boolean) {
        super.onUpdateNotification(session, startInForegroundRequired || recuperando)
    }

    /** mediaId -> (fonte -> altura vista) nesta sessão do player. */
    private val alturasVistas = HashMap<String, LinkedHashMap<String, Int>>()

    private fun prefsFonte() = getSharedPreferences("fonte_max", MODE_PRIVATE)

    private fun conferirMaxima(vs: androidx.media3.common.VideoSize) {
        val p = sessao?.player ?: return
        val item = p.currentMediaItem ?: return
        val id = item.mediaId
        val slug = PlaylistAtual.slug
        val plat = Plataforma.de(slug)
        if (plat != Plataforma.CJ && plat != Plataforma.EV && plat != Plataforma.EM && plat != Plataforma.EO) return
        if (Qualidade.efetiva(this) != Qualidade.MAX) return
        val altura = minOf(vs.width, vs.height)
        if (altura <= 0) return
        val uri = item.localConfiguration?.uri?.toString() ?: return
        if (!uri.startsWith("http")) return   // baixado: toca do celular
        val vistas = alturasVistas.getOrPut(id) { LinkedHashMap() }
        if (vistas.containsKey(uri)) return
        vistas[uri] = altura
        // todas as fontes do vídeo, com o rótulo que o site dá (o rótulo nem sempre é a altura real)
        val fontes = PlaylistAtual.fontes[id].orEmpty().ifEmpty {
            listOfNotNull(PlaylistAtual.itens[id]?.localConfiguration?.uri?.toString()?.let { "principal" to it },
                PlaylistAtual.economica[id]?.let { "econômica" to it }, PlaylistAtual.minima[id]?.let { "mínima" to it })
        }.distinctBy { it.second }
        fun rotulo(u: String) = fontes.firstOrNull { it.second == u }?.first ?: if (CursoApi.ehHls(u)) "em partes" else "arquivo"
        // já conhecida a maior altura deste curso: basta alcançá-la; senão, confere todas as fontes
        val alvo = prefsFonte().getInt("a:$slug", 0)
        val bastou = alvo > 0 && altura >= alvo
        val proxima = if (bastou) null else fontes.map { it.second }.firstOrNull { it !in vistas }
        if (proxima != null) {
            if (vistas.size == 1) Registro.info(this, "Player", "máxima: \"${item.mediaMetadata.title ?: id}\" — conferindo ${fontes.size} fontes do site")
            trocarFonte(p, item, proxima)
            return
        }
        val (melhorUri, melhorAlt) = vistas.maxByOrNull { it.value }!!.toPair()
        PlaylistAtual.melhor[id] = melhorUri
        if (vistas.size > 1) {
            Registro.info(this, "Player", "máxima: " + vistas.entries.joinToString(" · ") { "fonte \"${rotulo(it.key)}\" = ${it.value}p" } +
                " → usando \"${rotulo(melhorUri)}\" (${melhorAlt}p)")
        }
        // lembra para as próximas aulas do curso: começa já pela fonte maior
        if (melhorAlt >= alvo) prefsFonte().edit().putString("r:$slug", rotulo(melhorUri)).putInt("a:$slug", melhorAlt).apply()
        if (melhorUri != uri) trocarFonte(p, item, melhorUri)
    }

    private fun trocarFonte(p: Player, item: MediaItem, novo: String) {
        val i = p.currentMediaItemIndex
        val pos = p.currentPosition.coerceAtLeast(0)
        val tocava = p.playWhenReady
        p.replaceMediaItem(i, item.buildUpon().setUri(novo)
            .setMimeType(if (CursoApi.ehHls(novo)) MimeTypes.APPLICATION_M3U8 else null).build())
        p.seekTo(i, pos); p.prepare(); p.playWhenReady = tocava
    }

    /** Falha por falta de internet (sem sinal, DNS, rede bloqueada) — não é defeito do vídeo nem do servidor. */
    private fun faltaRede(e: androidx.media3.common.PlaybackException): Boolean =
        e.errorCode == androidx.media3.common.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
        e.errorCode == androidx.media3.common.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ||
        generateSequence<Throwable>(e) { it.cause }.take(8).any {
            it is java.net.UnknownHostException || it is java.net.ConnectException || it is java.net.SocketTimeoutException ||
            it is java.net.NoRouteToHostException || (it.message ?: "").contains("sem conexão", true)
        }

    /** O servidor de vídeo do VK não aceitou a conexão, com a internet do celular funcionando. */
    private fun servidorVkFora(p: Player): Boolean {
        val e = p.playerError ?: return false
        if (p.currentMediaItem?.mediaId?.startsWith("vk-") != true) return false
        if (e.errorCode != androidx.media3.common.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED) return false
        val conexaoRecusada = generateSequence<Throwable>(e) { it.cause }.take(8).any { it is java.net.ConnectException }
        if (!conexaoRecusada) return false
        // sem internet de verdade (sem sinal, troca de rede): aí o link novo também falharia
        return runCatching {
            val cm = getSystemService(ConnectivityManager::class.java)
            cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
        }.getOrDefault(false)
    }

    /** Falhas de rede, servidor ou arquivo truncado: vale tentar de novo. Defeito do vídeo/aparelho: não. */
    private fun recuperavel(e: androidx.media3.common.PlaybackException) =
        e.errorCode in 2000..2999 || e.errorCode in 1000..1004 || e.errorCode == 3001 || e.errorCode == 3002

    /**
     * TeraBox: a próxima aula da fila ainda em preparo não pode interromper a que está tocando;
     * espera a vez dela para avisar. (Roda na linha de carregamento do player.)
     */
    private fun destinoTerabox(u: String): AbrirVideo.Destino {
        val id = Terabox.mediaIdDe(u)
        while (true) {
            try { return AbrirVideo.destino(this, u) } catch (e: java.io.IOException) {
                if (id == idAtual || (e !is Terabox.Preparando && e !is Terabox.TrocarParaOriginal && !Terabox.ehOriginal(u))) throw e
                try { while (id != idAtual) Thread.sleep(500) } catch (x: InterruptedException) { Thread.currentThread().interrupt(); throw java.io.InterruptedIOException() }
            }
        }
    }

    private val salvarPeriodico = object : Runnable {
        override fun run() {
            salvar()
            vigia?.amostrar()
            handler.postDelayed(this, 5000)
        }
    }

    override fun onCreate() {
        super.onCreate()
        // cada pedido de vídeo/legenda leva o login atual do site
        val http = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(20_000)
            .setReadTimeoutMs(30_000)
        // o link "materiais/sign" leva o login e devolve o arquivo; o arquivo vai sem o login
        // a troca de endereço vem antes da escolha da fonte: assim o endereço final pode ser
        // um arquivo local, um "data:" (lista do pCloud já com endereços completos) ou internet
        val fonte = ResolvingDataSource.Factory(DefaultDataSource.Factory(this, http)) { spec ->
            // a regra de cada site fica em AbrirVideo (a mesma que a Saúde dos sites usa para testar)
            val u = spec.uri.toString()
            val d = if (Terabox.ehPseudo(u)) destinoTerabox(u) else AbrirVideo.destino(this, u)
            when {
                d.url == u && d.cabecalhos.isEmpty() -> spec
                d.url == u -> spec.withAdditionalHeaders(d.cabecalhos)
                d.cabecalhos.isEmpty() -> spec.withUri(android.net.Uri.parse(d.url))
                else -> spec.withUri(android.net.Uri.parse(d.url)).withAdditionalHeaders(
                    // original do TeraBox: sempre pede como trecho (o começo também), como na conferência que deu certo
                    if (Terabox.ehOriginal(u) && spec.position == 0L && spec.length == C.LENGTH_UNSET.toLong()) d.cabecalhos + ("Range" to "bytes=0-") else d.cabecalhos)
            }
        }

        // margem de pré-carregamento ajustável (Ajustes): carrega até 2, 5 ou 10 min à frente
        // e volta a carregar quando cai à metade; perto do fim, o começo do próximo vídeo
        // já vem junto. Começa a tocar com 1,5 s carregado.
        atualizarPrecarga()
        val carga = CargaAjustavel({ tocandoOriginal }) { alvoPrecargaMs }
        val player = ExoPlayer.Builder(this, Silencio.pecas(this))
            .setLoadControl(carga)
            .setMediaSourceFactory(DefaultMediaSourceFactory(FocusFonte.Fabrica(this, fonte)))
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build(), true
            )
            .setHandleAudioBecomingNoisy(true)
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        // pausa no fim de cada vídeo: com a tela aberta aparece o "A seguir" (7 s);
        // em segundo plano, o serviço passa para o próximo na hora
        player.pauseAtEndOfMediaItems = true
        // pular silêncios (desligado: o som passa direto)
        player.skipSilenceEnabled = Silencio.ligado(this)
        motor = player
        registerReceiver(object : android.content.BroadcastReceiver() { override fun onReceive(c: android.content.Context, i: Intent) {
            Silencio.ligar(c, i.getIntExtra("on", 0) == 1); player.setPlaybackSpeed(i.getFloatExtra("vel", 1f)); player.seekTo(i.getIntExtra("ir", 0).toLong())
            handler.post(object : Runnable { override fun run() {
                val d = player.videoDecoderCounters
                android.util.Log.i("SIL", "${android.os.SystemClock.elapsedRealtime()} ${player.currentPosition} ${if (player.isPlaying) 1 else 0} ${if (player.skipSilenceEnabled) 1 else 0} ${player.playbackParameters.speed} ${Silencio.naAulaMs()} ${d?.renderedOutputBufferCount} ${d?.droppedBufferCount}")
                handler.postDelayed(this, 40) } })
        } }, android.content.IntentFilter("SILTESTE"))
        registerReceiver(object : android.content.BroadcastReceiver() { var log = false; override fun onReceive(c: android.content.Context, i: Intent) {
            TesteV.antigo = i.getIntExtra("antigo", 0) == 1; TesteV.vigia = i.getIntExtra("vigia", 0) == 1
            Silencio.ligar(c, i.getIntExtra("sil", 0) == 1)
            val dur = i.getIntExtra("dur", 95) * 1000L
            if (!log) { log = true; player.addAnalyticsListener(androidx.media3.exoplayer.util.EventLogger("VELEV")) }
            val lista = if (i.getIntExtra("lentas", 0) == 2) listOf(.95f, .9f, 1f, .85f, .95f, 1.25f, .8f, .95f, .9f, 1.5f) else if (i.getIntExtra("lentas", 0) == 1) (10..60 step 1).map { it / 20f } + listOf(.8f, .85f, .9f, .95f, .9f, .95f, .85f, .95f) else listOf(1f, 1.05f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f, 1.1f, 1.35f)
            val nome = i.getStringExtra("nome")!!; val r = java.util.Random(5); var trocas = 0; var presos = 0; var presoEm = 0L
            player.seekTo(0); player.setPlaybackSpeed(1f); player.play()
            var ult = player.currentPosition; var desde = android.os.SystemClock.elapsedRealtime(); val t0 = desde
            var proxima = desde + 3000
            handler.post(object : Runnable { override fun run() {
                val a = android.os.SystemClock.elapsedRealtime(); val p = player.currentPosition
                if (kotlin.math.abs(p - ult) > 60) { if (a - desde > 1200) android.util.Log.i("VEL", "pausa de ${a - desde} ms em $p"); if (p < ult - 60 && p > 1000) android.util.Log.i("VEL", "RECUOU $ult -> $p"); ult = p; desde = a }
                if (p > 235_000) { player.seekTo(0); ult = 0; desde = a }
                if (a - desde > (if (TesteV.vigia) 20_000 else 5_000)) { presos++; android.util.Log.i("VEL", "PRESO $nome vel=${player.playbackParameters.speed} estado=${player.playbackState} tocando=${player.isPlaying} pos=$p buf=${player.totalBufferedDuration} carregando=${player.isLoading} erro=${player.playerError}")
                    presoEm = a; desde = a + 12_000 }
                if (presoEm > 0 && kotlin.math.abs(p - ult) <= 60 && a - presoEm > 12_000) { android.util.Log.i("VEL", "NAO VOLTOU SOZINHO em 12 s estado=${player.playbackState} buf=${player.totalBufferedDuration}"); presoEm = 0; player.seekTo(p + 1); desde = a; proxima = a + 1500 }
                if (presoEm > 0 && a > presoEm && desde <= a && a - desde < 200) { android.util.Log.i("VEL", "voltou sozinho em ${5000 + a - presoEm} ms"); presoEm = 0 }
                if (a >= proxima && a - desde < 400) {
                    // às vezes um arrasto da barra (várias seguidas), às vezes um toque só
                    player.setPlaybackSpeed(lista[r.nextInt(lista.size)]); trocas++
                    proxima = a + (if (r.nextInt(3) == 0) 60 else 300 + r.nextInt(1200))
                }
                if (a - t0 < dur) handler.postDelayed(this, 30) else { player.setPlaybackSpeed(1f); android.util.Log.i("VEL", "FIM $nome trocas=$trocas presos=$presos") }
            } })
        } }, android.content.IntentFilter("VELTESTE"))
        vigia = VigiaVelocidade(player) { Registro.info(this, "Player", it) }.also { player.addListener(it) }
        // velocidade escolhida antes (fica salva entre as aulas)
        Velocidade.para(this, PlaylistAtual.slug).takeIf { it != 1f }?.let { player.setPlaybackSpeed(it) }

        // pCloud: pediu qualidade menor e chegou grande → o pCloud ignorou o tamanho; pede de outro jeito
        player.addListener(object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) {
                val p = sessao?.player ?: return
                val item = p.currentMediaItem ?: return
                val u = item.localConfiguration?.uri?.toString() ?: return
                if (!PcloudCurso.ehPseudo(u)) return
                if (PcloudCurso.conferirTamanho(this@PlaylistService, u, videoSize.width, videoSize.height)) {
                    val i = p.currentMediaItemIndex
                    val pos = p.currentPosition.coerceAtLeast(0)
                    val tocava = p.playWhenReady
                    // endereço com marca nova: o player carrega de novo (e pede o link de novo)
                    val novo = u.substringBefore('?') + "?r=" + System.currentTimeMillis() % 100000
                    p.replaceMediaItem(i, item.buildUpon().setUri(novo).build())
                    p.seekTo(i, pos); p.prepare(); p.playWhenReady = tocava
                }
            }
        })
        // Estratégia (CJ / Vestibulares): o site oferece o mesmo vídeo como arquivo e "em partes";
        // qual dos dois tem a imagem maior muda de curso para curso. Na máxima, confere a altura
        // real tocando: se veio abaixo de 720p, experimenta a outra fonte e fica com a maior.
        player.addListener(object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) {
                runCatching { conferirMaxima(videoSize) }
            }
        })
        player.addListener(object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (playWhenReady || reason != Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) return
                // TeraBox, aula ainda em preparo: acabou só a parte pronta — não conta como concluída
                player.currentMediaItem?.mediaId?.let { id ->
                    if (Terabox.duracaoVerdadeira(id) != null && !Terabox.ehOriginal(player.currentMediaItem?.localConfiguration?.uri?.toString())) { continuarTerabox(player, id); return }
                }
                // terminou o vídeo: concluído
                salvar()
                player.currentMediaItem?.mediaId?.let { Progresso.marcar(this@PlaylistService, it, true) }
                aSeguirCancelado = false
                handler.removeCallbacks(seguranca)
                when {
                    // repetir este vídeo: volta ao começo dele (o timer "fim desta aula" ainda vale)
                    player.repeatMode == Player.REPEAT_MODE_ONE && !timerFimDaAula -> { player.seekTo(player.currentMediaItemIndex, 0); player.play() }
                    // timer "fim desta aula": fica pausado
                    timerFimDaAula -> { desligarTimer(); parouPeloTimer = true }
                    !telaAtiva -> if (player.hasNextMediaItem()) { player.seekToNextMediaItem(); player.play() }
                    // a tela mostra o "A seguir"; se ela não responder (fechou no meio), segue sozinho
                    player.hasNextMediaItem() -> { indiceNoFim = player.currentMediaItemIndex; handler.postDelayed(seguranca, 9000) }
                }
            }

            override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
                // terminou sozinho e passou para o próximo: o anterior está concluído
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) anterior?.takeIf { Terabox.duracaoVerdadeira(it) == null }?.let { Progresso.marcar(this@PlaylistService, it, true) }
                if (anterior != item?.mediaId) Silencio.novaAula()
                anterior = item?.mediaId
                idAtual = item?.mediaId
                tocandoOriginal = Terabox.ehOriginal(item?.localConfiguration?.uri?.toString())
                tbPulouEm = System.currentTimeMillis(); tbTravadas.clear()
                if (tbEspera != null && item?.mediaId != "tb-${tbEspera?.id}") { tbEspera = null; tbComecando = false; handler.removeCallbacks(tbConferir) }
                tentativas = 0
                vkComDefeito = null; vk5xx = 0; vk5xxId = null
                item?.mediaId?.let { Progresso.ultimo(this@PlaylistService, PlaylistAtual.slug, PlaylistAtual.chapterId, it) }
                adiantar(player)
                aplicarControles()
            }

            override fun onPlaybackStateChanged(state: Int) {
                vigiarOriginal(state)
                if (state == Player.STATE_READY && tbEspera != null) { tbEspera = null; tbComecando = false; handler.removeCallbacks(tbConferir) }
                if (state == Player.STATE_ENDED) player.currentMediaItem?.mediaId?.takeIf { Terabox.duracaoVerdadeira(it) == null }?.let { Progresso.marcar(this@PlaylistService, it, true) }
                // voltou a carregar/tocar depois de uma falha: a recuperação deu certo
                if (recuperando && player.playerError == null && (state == Player.STATE_READY || state == Player.STATE_ENDED)) {
                    if (avisouEspera) Registro.info(this@PlaylistService, "Player", "a conexão voltou — aula retomada de onde parou")
                    encerrarRecuperacao()
                }
            }

            override fun onPositionDiscontinuity(a: Player.PositionInfo, b: Player.PositionInfo, reason: Int) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK) tbPulouEm = System.currentTimeMillis()
            }
            // original num formato que o celular não toca (só imagem ou só som): volta para as partes
            override fun onTracksChanged(t: androidx.media3.common.Tracks) {
                if (noOriginal() && listOf(C.TRACK_TYPE_VIDEO, C.TRACK_TYPE_AUDIO).any { t.containsType(it) && !t.isTypeSupported(it, /* allowExceedsCapabilities= */ true) })
                    handler.post { voltarParaPartes("não é compatível com este celular") }
            }
            override fun onPlaybackParametersChanged(pp: androidx.media3.common.PlaybackParameters) { aplicarControles() }
            override fun onRepeatModeChanged(modo: Int) { aplicarControles() }

            override fun onIsPlayingChanged(tocando: Boolean) {
                salvar()
                // tocou 30 s seguidos depois de uma falha: zera a contagem de tentativas
                handler.removeCallbacks(zerarTentativas)
                if (tocando && tentativas > 0) handler.postDelayed(zerarTentativas, 30_000)
            }

            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                // pCloud: a qualidade menor "em partes" não deu certo → troca para o arquivo convertido, no mesmo ponto
                val causas = generateSequence(error as Throwable) { it.cause }.take(8).toList()
                // pCloud: sem versão pronta → conversão em partes; partes falharam → arquivo (no mesmo ponto)
                if (causas.any { it is PcloudCurso.TrocarParaPartes } && trocarItemPcloud(PcloudCurso::partesUrl)) return
                if (causas.any { it is PcloudCurso.TrocarParaArquivo } && trocarItemPcloud(PcloudCurso::semPartesUrl)) return
                // pCloud: só existe o original e está nos dados móveis → a tela pergunta antes de gastar
                if (causas.any { it is PcloudCurso.SoOriginal || it is PcloudCurso.SemChaveSite }) {
                    ErrosPlayer.anotar(this@PlaylistService, player, error, tentativas + 1, !telaAtiva, false)
                    return
                }
                // TeraBox: em partes não há 720p para esta aula → o original assume, no mesmo ponto
                if (causas.any { it is Terabox.TrocarParaOriginal }) {
                    val u = player.currentMediaItem?.localConfiguration?.uri?.toString()
                    if (Terabox.ehPseudo(u) && !Terabox.ehOriginal(u)) { tbEspera = null; trocarEndereco(player, Terabox.enderecoOriginal(u!!), null, tocar = player.playWhenReady); return }
                }
                if (erroNoOriginal(error)) return
                causas.filterIsInstance<Terabox.Preparando>().firstOrNull()?.let { esperarTerabox(it, error, player); return }
                erroServidorVk(error, player)?.let { codigo ->
                    val id = player.currentMediaItem?.mediaId
                    if (vk5xxId != id) { vk5xxId = id; vk5xx = 0 }
                    vk5xx++
                    if (vk5xx >= 2) {
                        vkComDefeito = id
                        ErrosPlayer.anotar(this@PlaylistService, player, error, tentativas + 1, !telaAtiva, false)
                        Registro.info(this@PlaylistService, "VK", "vídeo ${id?.removePrefix("vk-")}: erro $codigo no servidor do VK " +
                            "(${if (vkEmPartes()) "vídeo em partes" else "arquivo .mp4"}) — parou de insistir; a tela oferece tentar de novo, tocar pelo arquivo ou pular")
                        handler.removeCallbacks(retomar)
                        handler.removeCallbacks(zerarTentativas)
                        encerrarRecuperacao()
                        return
                    }
                }
                if (!recuperando) recuperandoDesde = System.currentTimeMillis()
                val semRede = faltaRede(error)
                // falta de internet: depois das 6 tentativas rápidas, continua esperando a rede (até 10 min)
                val esperandoRede = semRede && tentativas >= esperas.size &&
                    System.currentTimeMillis() - recuperandoDesde < ESPERA_REDE_MAX
                val retoma = recuperavel(error) && (tentativas < esperas.size || esperandoRede)
                // na espera longa não anota cada tentativa (encheria o registro): só a 1ª e o fim
                if (!esperandoRede || !avisouEspera) ErrosPlayer.anotar(this@PlaylistService, player, error, tentativas + 1, !telaAtiva, retoma)
                if (esperandoRede && !avisouEspera) {
                    avisouEspera = true
                    Registro.info(this@PlaylistService, "Player", "sem internet para o app" +
                        (if (redeBloqueada) " (o Android bloqueou a rede do app)" else "") +
                        " — esperando a conexão voltar para continuar (até 10 min)")
                }
                handler.removeCallbacks(zerarTentativas)
                if (!retoma) { encerrarRecuperacao(); return }
                comecarRecuperacao()
                handler.removeCallbacks(retomar)
                handler.postDelayed(retomar, if (tentativas < esperas.size) esperas[tentativas] else ESPERA_REDE_INTERVALO)
                tentativas++
            }
        })

        val abrir = PendingIntent.getActivity(
            this, 7, Intent(this, PlaylistPlayerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        sessao = MediaSession.Builder(this, player)
            .setId("playlist")
            .setSessionActivity(abrir)
            .setCallback(object : MediaSession.Callback {
                // notificação/tela de bloqueio: botões extras escolhidos em Ajustes
                override fun onConnect(s: MediaSession, c: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
                    if (!s.isMediaNotificationController(c)) return super.onConnect(s, c)
                    return MediaSession.ConnectionResult.AcceptedResultBuilder(s)
                        .setAvailableSessionCommands(comandosSessao())
                        .setAvailablePlayerCommands(comandosPlayer())
                        .setCustomLayout(ControlesNotif.layout(this@PlaylistService, s.player))
                        .build()
                }

                override fun onCustomCommand(
                    s: MediaSession, c: MediaSession.ControllerInfo, comando: androidx.media3.session.SessionCommand, args: android.os.Bundle
                ): ListenableFuture<androidx.media3.session.SessionResult> {
                    executar(comando.customAction)
                    return Futures.immediateFuture(androidx.media3.session.SessionResult(androidx.media3.session.SessionResult.RESULT_SUCCESS))
                }

                // trava do player ligada e tela apagada: o botão do fone acende a tela (não pausa)
                override fun onMediaButtonEvent(s: MediaSession, c: MediaSession.ControllerInfo, intent: Intent): Boolean {
                    if (Despertar.deveAcender(this@PlaylistService)) {
                        val ev = if (android.os.Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT, android.view.KeyEvent::class.java)
                            else @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT)
                        if (ev == null || ev.action == android.view.KeyEvent.ACTION_DOWN) Despertar.acender(this@PlaylistService)
                        return true
                    }
                    return super.onMediaButtonEvent(s, c, intent)
                }

                // os itens chegam sem o endereço: completa com a playlist montada na tela
                override fun onAddMediaItems(
                    s: MediaSession, c: MediaSession.ControllerInfo, itens: MutableList<MediaItem>
                ): ListenableFuture<MutableList<MediaItem>> {
                    val modo = Qualidade.efetiva(this@PlaylistService)
                    modoAplicado = modo
                    limitarResolucao(player, modo)
                    return Futures.immediateFuture(itens.map { PlaylistAtual.item(it.mediaId, modo) ?: it }.toMutableList())
                }
            })
            .build()
        handler.postDelayed(salvarPeriodico, 5000)
        instancia = this
        // coruja do app como ícone pequeno da notificação
        runCatching {
            setMediaNotificationProvider(
                androidx.media3.session.DefaultMediaNotificationProvider.Builder(this).build().apply { setSmallIcon(R.drawable.ms_coruja) }
            )
        }
        // trocou de Wi-Fi para dados móveis (ou o contrário): ajusta a qualidade no modo automático
        runCatching {
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(n: Network, caps: NetworkCapabilities) {
                    // é a rede padrão nova: vale o que ela diz, mesmo que o Android ainda não tenha trocado
                    Qualidade.medidaAvisada = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
                    Qualidade.medidaAvisadaEm = System.currentTimeMillis()
                    handler.post { aplicarQualidade(); atualizarPrecarga() }
                    // confere de novo depois que a troca assenta (Wi-Fi caindo devagar, dados subindo)
                    handler.removeCallbacks(reconferirQualidade); handler.postDelayed(reconferirQualidade, 3_000)
                }
                override fun onLost(n: Network) { Qualidade.medidaAvisada = null; handler.post { aplicarQualidade(); atualizarPrecarga() } }
                // a internet voltou: se o vídeo parou por falta de rede, retoma já
                override fun onAvailable(n: Network) {
                    handler.post {
                        val p = sessao?.player ?: return@post
                        if (p.playerError != null && recuperando) { handler.removeCallbacks(retomar); handler.postDelayed(retomar, 800) }
                    }
                }
                // o Android bloqueia/libera a internet do app (economia de bateria/dados em 2º plano)
                override fun onBlockedStatusChanged(n: Network, bloqueada: Boolean) {
                    handler.post {
                        if (bloqueada == redeBloqueada) return@post
                        redeBloqueada = bloqueada
                        val p = sessao?.player ?: return@post
                        if (bloqueada && p.playWhenReady)
                            Registro.info(this@PlaylistService, "Player", "o Android bloqueou a internet do app" + if (!telaAtiva) " em 2º plano" else "")
                        if (!bloqueada && p.playerError != null && recuperando) { handler.removeCallbacks(retomar); handler.postDelayed(retomar, 800) }
                    }
                }
            }
            getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(cb)
            redeCallback = cb
        }
    }

    private val rede = java.util.concurrent.Executors.newSingleThreadExecutor()

    private var indiceNoFim = -1
    /** Rede de segurança do "A seguir": passa para o próximo se ninguém cancelou nem seguiu. */
    private val seguranca = Runnable {
        val p = sessao?.player ?: return@Runnable
        if (!aSeguirCancelado && !p.playWhenReady && p.currentMediaItemIndex == indiceNoFim && p.hasNextMediaItem()) {
            p.seekToNextMediaItem(); p.play()
        }
    }

    // ------------------------------------------------------------ timer de suspensão

    /** Hora (relógio do aparelho desde o boot) em que a aula pausa; 0 = desligado. */
    private var timerFim = 0L
    /** Pausa ao terminar o vídeo atual. */
    var timerFimDaAula = false
        private set

    private val tique = object : Runnable {
        override fun run() {
            val p = sessao?.player ?: return
            if (timerFim == 0L) return
            val falta = timerFim - android.os.SystemClock.elapsedRealtime()
            when {
                falta <= 0 -> {
                    p.pause()
                    p.volume = 1f
                    timerFim = 0L
                    salvar()
                    return
                }
                // últimos 10 s: o som vai abaixando aos poucos
                falta < 10_000 -> p.volume = (falta / 10_000f).coerceIn(0.05f, 1f)
                else -> if (p.volume != 1f) p.volume = 1f
            }
            handler.postDelayed(this, 500)
        }
    }

    /** Liga o timer: [minutos] > 0, ou fim da aula atual ([fimDaAula]). */
    fun definirTimer(minutos: Int, fimDaAula: Boolean = false) {
        desligarTimer()
        if (sessao?.player == null) return
        if (fimDaAula) {
            timerFimDaAula = true
        } else if (minutos > 0) {
            timerFim = android.os.SystemClock.elapsedRealtime() + minutos * 60_000L
            timerDuracao = minutos * 60_000L
            handler.post(tique)
        }
    }

    fun desligarTimer() {
        handler.removeCallbacks(tique)
        timerFim = 0L
        timerFimDaAula = false
        sessao?.player?.volume = 1f
    }

    /** Duração total do timer por tempo (para o anel do ícone mostrar quanto falta). */
    var timerDuracao = 0L
        private set

    /** Mais [minutos] no timer por tempo (ou liga com esse tempo, se estiver desligado). */
    fun estenderTimer(minutos: Int) {
        val r = timerRestante()
        if (r == null || timerFimDaAula) { definirTimer(minutos); return }
        timerFim += minutos * 60_000L
        timerDuracao = r + minutos * 60_000L
        sessao?.player?.volume = 1f
    }

    /** Milissegundos até pausar (null = timer por tempo desligado). */
    fun timerRestante(): Long? = if (timerFim == 0L) null else (timerFim - android.os.SystemClock.elapsedRealtime()).coerceAtLeast(0)

    /**
     * Libera já os links dos próximos vídeos (o link assinado faz uma ida ao
     * servidor): na hora da troca, o próximo vídeo começa sem essa espera.
     */
    private fun adiantar(p: Player) {
        val i = p.currentMediaItemIndex
        val proximos = (i..(i + 2)).filter { it in 0 until p.mediaItemCount }
            .mapNotNull { p.getMediaItemAt(it).localConfiguration?.uri?.toString() }
        rede.execute {
            proximos.forEach { u ->
                runCatching {
                    when {
                        u.contains("/materiais/sign/") -> CursoApi.comCurso(PlaylistAtual.slug) { CursoApi.enderecoFinal(this, u) }
                        u.contains("cdn.estrategiaconcursos.com.br") -> CursoApi.urlFresca(this, u)
                        Vk.ehPseudo(u) -> Vk.resolver(this, u)
                        Ok.ehPseudo(u) -> Ok.resolver(this, u)
                        Gran.ehPseudo(u) -> Gran.resolver(this, u)
                        Focus.ehPseudo(u) -> Focus.listaReal(this, u)
                        Direcao.ehPseudo(u) -> Direcao.resolver(this, u)
                        Terabox.ehOriginal(u) -> Terabox.originalParaPlayer(this, u)
                        Terabox.ehPseudo(u) -> try { Terabox.listaParaPlayer(this, u) } catch (e: Terabox.TrocarParaOriginal) {
                            // a próxima aula já fica no original (a troca de aula não passa por um erro)
                            handler.post { trocarFuturoTerabox(u) }
                            Terabox.originalParaPlayer(this, Terabox.enderecoOriginal(u))
                        }
                        PcloudCurso.ehPseudo(u) -> try { PcloudCurso.resolver(this, u) } catch (e: PcloudCurso.TrocarParaPartes) {
                            // o próximo vídeo do pCloud não tem versão pronta: já deixa ele "em partes"
                            // (assim a troca de vídeo não passa por um erro)
                            handler.post { trocarItemPcloudFuturo(u) }
                        }
                        else -> Unit
                    }
                }
            }
        }
    }

    /** TeraBox: uma aula da fila (não a atual) passa a tocar pelo original. */
    private fun trocarFuturoTerabox(u: String) {
        val p = sessao?.player ?: return
        val i = (0 until p.mediaItemCount).firstOrNull { p.getMediaItemAt(it).localConfiguration?.uri?.toString() == u } ?: return
        if (i == p.currentMediaItemIndex) return
        p.replaceMediaItem(i, p.getMediaItemAt(i).buildUpon().setUri(Terabox.enderecoOriginal(u)).setMimeType(null).build())
    }

    /** Troca um vídeo da fila (não o atual) do pCloud para a conversão em partes. */
    private fun trocarItemPcloudFuturo(u: String) {
        val p = sessao?.player ?: return
        val i = (0 until p.mediaItemCount).firstOrNull { p.getMediaItemAt(it).localConfiguration?.uri?.toString() == u } ?: return
        if (i == p.currentMediaItemIndex) return
        val item = p.getMediaItemAt(i)
        val novo = PcloudCurso.partesUrl(u)
        PlaylistAtual.economica[item.mediaId]?.let { PlaylistAtual.economica[item.mediaId] = PcloudCurso.partesUrl(it) }
        PlaylistAtual.minima[item.mediaId]?.let { PlaylistAtual.minima[item.mediaId] = PcloudCurso.partesUrl(it) }
        p.replaceMediaItem(i, item.buildUpon().setUri(novo).setMimeType(androidx.media3.common.MimeTypes.APPLICATION_M3U8).build())
    }

    /** Troca o endereço do vídeo atual do pCloud (arquivo ⇄ em partes), sem perder o ponto. */
    private fun trocarItemPcloud(troca: (String) -> String): Boolean {
        val p = sessao?.player ?: return false
        val atual = p.currentMediaItem ?: return false
        val u = atual.localConfiguration?.uri?.toString() ?: return false
        val novo = troca(u)
        if (novo == u) return false
        val id = atual.mediaId
        // as próximas trocas de qualidade deste vídeo já usam o novo endereço
        PlaylistAtual.economica[id]?.let { PlaylistAtual.economica[id] = troca(it) }
        PlaylistAtual.minima[id]?.let { PlaylistAtual.minima[id] = troca(it) }
        val i = p.currentMediaItemIndex
        val pos = p.currentPosition.coerceAtLeast(0)
        val tocava = p.playWhenReady
        p.replaceMediaItem(i, atual.buildUpon().setUri(novo)
            .setMimeType(if (PcloudCurso.ehLista(novo)) androidx.media3.common.MimeTypes.APPLICATION_M3U8 else null).build())
        p.seekTo(i, pos)
        p.prepare()
        p.playWhenReady = tocava
        return true
    }

    /**
     * No vídeo em partes (HLS, que traz várias qualidades), "econômica" limita a
     * 480p e "economia máxima" a 144p — se o site não tiver 144p, o player fica
     * na menor que houver.
     */
    private fun limitarResolucao(p: Player, modo: String) {
        val b = p.trackSelectionParameters.buildUpon()
        when (modo) {
            // até 480p; o teto de taxa vale também para listas HLS que não informam a resolução
            // (sem ele o player escolhia a maior pela velocidade da internet)
            Qualidade.ECO -> b.setMaxVideoSize(854, 480).setMaxVideoBitrate(1_600_000).setForceHighestSupportedBitrate(false).setForceLowestBitrate(false)
            // a menor que houver: em vídeo em partes (HLS) cujo menor é 240p/360p, o limite de 144p
            // sozinho não basta — força a qualidade de menor consumo
            Qualidade.MIN -> b.setMaxVideoSize(256, 144).setMaxVideoBitrate(Int.MAX_VALUE).setForceHighestSupportedBitrate(false).setForceLowestBitrate(true)
            // máxima: sempre a maior qualidade, sem descer quando a internet oscila
            else -> b.clearVideoSizeConstraints().setMaxVideoBitrate(Int.MAX_VALUE).setForceLowestBitrate(false).setForceHighestSupportedBitrate(true)
        }
        p.trackSelectionParameters = b.build()
    }

    private val reconferirQualidade = Runnable { aplicarQualidade(); atualizarPrecarga() }

    /**
     * Aplica a qualidade atual (escolha salva + rede) à playlist, sem perder a posição.
     * Sempre confere os endereços das aulas (não só quando o modo muda): uma playlist montada
     * depois ainda pode estar na qualidade de antes.
     */
    private var dadosAntes = false

    /** Ligou/desligou "original no Wi-Fi": aplica já, no mesmo ponto da aula. */
    fun trocarOriginalTerabox() = aplicarQualidade(forcar = true)

    fun aplicarQualidade(forcar: Boolean = false) {
        val p = sessao?.player ?: return
        val modo = Qualidade.efetiva(this)
        val trocouModo = modo != modoAplicado
        modoAplicado = modo
        limitarResolucao(p, modo)
        if (p.mediaItemCount == 0) return
        val dados = Qualidade.redeMedida(this)
        val voltouWifi = dadosAntes && !dados && modo == Qualidade.MAX && !trocouModo
        dadosAntes = dados
        val novos = (0 until p.mediaItemCount).map { i -> p.getMediaItemAt(i).let { a ->
            val n = PlaylistAtual.item(a.mediaId, modo) ?: a
            val u = n.localConfiguration?.uri?.toString()
            if (voltouWifi && Terabox.ehPseudo(u)) return@let n.buildUpon().setUri(Terabox.renovado(u!!)).build()
            if (Terabox.manter(a.localConfiguration?.uri?.toString(), n.localConfiguration?.uri?.toString(), dados, trocouModo || forcar)) a else n
        } }
        val mudou = novos.indices.any { novos[it].localConfiguration?.uri != p.getMediaItemAt(it).localConfiguration?.uri }
        if (trocouModo) Registro.info(this, "Player", "qualidade: ${Qualidade.nome(modo)}" +
            (if (Qualidade.modo(this) == Qualidade.AUTO) " (automática, ${if (Qualidade.redeMedida(this)) "dados móveis" else "Wi-Fi"})" else "") +
            (if (mudou) " · aulas trocadas para essa qualidade" else ""))
        if (!mudou) return
        val idx = p.currentMediaItemIndex
        val pos = p.currentPosition
        val tocar = p.playWhenReady
        p.setMediaItems(novos, idx, pos)
        p.prepare()
        p.playWhenReady = tocar
    }

    private fun comandosSessao() = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
        .apply { ControlesNotif.comandos.forEach { add(it) } }.build()

    /** Sem "anterior/próximo" (escolha em Ajustes): os botões extras ocupam esses lugares. */
    private fun comandosPlayer(): Player.Commands {
        val base = MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS
        if (ControlesNotif.navegacao(this)) return base
        return base.buildUpon().removeAll(
            Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
            Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM
        ).build()
    }

    /** Reaplica botões e comandos na notificação (mudou o estado ou a escolha em Ajustes). */
    fun aplicarControles() {
        handler.post {
            val s = sessao ?: return@post
            val c = s.mediaNotificationControllerInfo ?: return@post
            runCatching {
                s.setAvailableCommands(c, comandosSessao(), comandosPlayer())
                s.setCustomLayout(c, ControlesNotif.layout(this, s.player))
            }
        }
    }

    /** Ação de um botão extra da notificação. */
    private fun executar(acao: String) {
        val p = sessao?.player ?: return
        when (ControlesNotif.Botao.de(acao)) {
            ControlesNotif.Botao.VOLTAR10 -> p.seekTo((p.currentPosition - 10_000).coerceAtLeast(0))
            ControlesNotif.Botao.AVANCAR10 -> {
                val d = p.duration
                p.seekTo(if (d > 0) (p.currentPosition + 10_000).coerceAtMost(d - 500) else p.currentPosition + 10_000)
            }
            ControlesNotif.Botao.VELOCIDADE -> {
                val v = ControlesNotif.proximaVelocidade(p.playbackParameters.speed)
                p.setPlaybackSpeed(v)
                Velocidade.salvar(this, PlaylistAtual.slug, v)
            }
            ControlesNotif.Botao.CONCLUIR -> p.currentMediaItem?.mediaId?.let { id ->
                Progresso.marcar(this, id, !Progresso.de(this, id).concluido)
            }
            ControlesNotif.Botao.REPETIR -> p.repeatMode = if (p.repeatMode == Player.REPEAT_MODE_ONE) Player.REPEAT_MODE_OFF else Player.REPEAT_MODE_ONE
            ControlesNotif.Botao.FECHAR -> { salvar(); p.pause(); p.stop(); stopSelf() }
            else -> {}
        }
        aplicarControles()
    }

    /** O player de verdade (a sessão só mostra a parte comum a todos os players). */
    private var motor: ExoPlayer? = null
    private var vigia: VigiaVelocidade? = null

    /** Ligou ou desligou "Pular silêncios": vale na hora, sem parar a aula. */
    fun aplicarSilencio() { motor?.skipSilenceEnabled = Silencio.ligado(this) }

    private fun salvar() {
        Silencio.guardar(this)
        val p = sessao?.player ?: return
        val id = p.currentMediaItem?.mediaId ?: return
        // aula do TeraBox pela metade: vale a duração verdadeira (senão contaria como concluída)
        val dur = Terabox.duracaoVerdadeira(id)?.takeIf { it > 0 } ?: p.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L
        if (p.playbackState == Player.STATE_ENDED) return
        Progresso.posicao(this, id, p.currentPosition, dur)
    }

    /**
     * A tela do player fechou e pediu para encerrar (ou o serviço já acabou). O Media3 monta a notificação por trás:
     * uma atrasada ainda pedia o 1º plano depois disso, o Android abria outro serviço só para ela, ninguém mostrava a
     * notificação, e dez segundos depois ele derrubava o app (abrir uma aula e voltar antes de ela carregar).
     */
    @Volatile internal var encerrando = false

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // só um começo de verdade (a tela do player, o botão do fone) desfaz o encerramento: o próprio Media3 também
        // chama este serviço, e uma chamada dele pode chegar depois do pedido para encerrar
        if (intent?.getBooleanExtra(DA_TELA, false) == true || intent?.action == Intent.ACTION_MEDIA_BUTTON) encerrando = false
        return super.onStartCommand(intent, flags, startId)
    }

    @androidx.annotation.RequiresApi(26)
    override fun startForegroundService(service: Intent?): android.content.ComponentName? =
        if (encerrando && service?.component?.className == PlaylistService::class.java.name) null
        else super.startForegroundService(service)

    override fun onGetSession(info: MediaSession.ControllerInfo): MediaSession? = sessao

    override fun onTaskRemoved(rootIntent: Intent?) {
        val p = sessao?.player
        if (p == null || !p.playWhenReady || p.mediaItemCount == 0) {
            salvar()
            stopSelf()
        }
    }

    override fun onDestroy() {
        encerrando = true
        instancia = null
        vigia?.parar()
        recuperando = false
        runCatching { travaRecuperacao?.takeIf { it.isHeld }?.release() }
        rede.shutdownNow()
        handler.removeCallbacks(reconferirQualidade)
        redeCallback?.let { cb -> runCatching { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(cb) } }
        handler.removeCallbacksAndMessages(null)
        salvar()
        sessao?.run {
            player.release()
            release()
        }
        sessao = null
        super.onDestroy()
    }
}
