package com.meuapp.player

import android.content.Context
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock

/**
 * Mexer na ordem de uma lista do VK sem perder nenhum vídeo.
 *
 * O VK só muda a posição tirando o vídeo da lista e pondo de volta (ele entra no topo). Às vezes o VK
 * responde que pôs e o vídeo não volta. Por isso, aqui:
 *  1. cada vídeo é anotado no aparelho ANTES de sair da lista;
 *  2. a volta é insistida e, no fim, a lista inteira é relida e comparada com a de antes;
 *  3. quem não voltou é posto de novo, no lugar certo, e tudo é conferido outra vez;
 *  4. o que ainda ficar de fora (ou o app fechar no meio) continua anotado e volta sozinho depois.
 * Nada aqui apaga vídeo da conta: só tira e põe em lista.
 */
object VkLista {
    /** [chave] = "dono_id" no VK. */
    data class Video(val chave: String, val titulo: String)

    /** O que é preciso do VK (trocado por um VK de mentira nos testes). */
    internal interface Acesso {
        /** Os vídeos na ordem em que o VK mostra a lista. */
        fun ler(): List<Video>
        /** Quantos vídeos a lista diz ter (-1 = não se sabe). */
        fun tamanho(): Int
        fun tirar(v: Video)
        /** Põe no topo da lista; erro = o VK recusou. */
        fun por(v: Video, tentativa: Int)
        /** null = o VK não respondeu. */
        fun estaNaLista(v: Video): Boolean?
        fun anotar(v: Video)
        fun desanotar(vs: Collection<Video>)
        fun esperar(ms: Long)
    }

    /** A leitura da lista veio pela metade: mexer só numa parte embaralharia o resto. */
    class LeituraIncompleta(lidos: Int, total: Int) :
        IOException("O VK devolveu só $lidos dos $total vídeos desta lista, então não mexi em nada. Tente de novo em alguns minutos.")

    class Resultado internal constructor(
        /** A lista como o VK mostrou na última leitura. */
        val lista: List<Video>,
        /** Quantos estavam fora do lugar no começo. */
        val foraDoLugar: Int,
        val refeitos: Int,
        /** Todos na lista e na ordem pedida, conferido na leitura final. */
        val conferiu: Boolean,
        val jaEstava: Boolean = false,
        /** A pessoa parou no meio. */
        val parado: Boolean = false,
        /** Falha de conexão (ou do VK) interrompeu. */
        val interrompido: Boolean = false,
        /** Saíram da lista, não tinham voltado, e foram postos de novo. */
        val repostos: List<Video> = emptyList(),
        /** Ainda fora da lista (ficam anotados: o app tenta de novo depois). */
        val fora: List<Video> = emptyList(),
        /** Não deu para reler a lista no fim. */
        val semConferir: Boolean = false)

    private const val RODADAS = 5
    private const val POUCOS = 15

    /**
     * Deixa a lista na ordem dada por [ordenar], com todos os vídeos que ela tinha e mais os de
     * [incluir]. Só mexe no mínimo de vídeos. Rodar fora da thread principal.
     */
    internal fun arrumar(ac: Acesso, incluir: List<Video> = emptyList(), dizer: (String, Int, Int) -> Unit = { _, _, _ -> },
                         parar: () -> Boolean = { false }, ordenar: (List<Video>) -> List<Video>): Resultado {
        fun chaves(l: List<Video>) = l.map { it.chave }
        fun emOrdem(l: List<Video>) = chaves(ordenar(l)) == chaves(l)
        dizer("Lendo a lista…", 0, 0)
        val inicial = ac.ler()
        val tinha = inicial.associateBy { it.chave }
        val alvo = LinkedHashMap(tinha).apply { incluir.forEach { putIfAbsent(it.chave, it) } }
        ac.tamanho().let { if (it > alvo.size) throw LeituraIncompleta(inicial.size, it) }
        if (alvo.size == tinha.size && emOrdem(inicial)) return Resultado(inicial, 0, 0, conferiu = true, jaEstava = true)

        var atual = inicial
        var foraDoLugar = 0
        var refeitos = 0
        var parado = false
        var falhou = false
        var lido = true
        var ultimoMover = Int.MAX_VALUE
        val perdidos = LinkedHashMap<String, Video>()
        fun ausentes(devem: Collection<Video>) = atual.mapTo(HashSet()) { it.chave }.let { p -> devem.filter { it.chave !in p } }

        for (rodada in 1..RODADAS) {
            val presentes = atual.mapTo(HashSet()) { it.chave }
            val faltam = ausentes(alvo.values)
            val desejada = ordenar(atual + faltam)
            // refazer põe no topo: do último para o primeiro, só o começo que está fora do lugar
            val mover = VkEnvio.quantosMover(chaves(atual), chaves(desejada))
            if (rodada == 1) foraDoLugar = mover
            if (mover == 0) break
            // ninguém falta e insistir não melhorou: é o VK mostrando outra ordem, não adianta repetir
            if (faltam.isEmpty() && mover >= ultimoMover) break
            ultimoMover = mover
            val fila = desejada.take(mover).reversed()
            for ((n, v) in fila.withIndex()) {
                if (parar()) { parado = true; break }
                dizer(if (rodada == 1) "Reposicionando ${n + 1} de ${fila.size} fora do lugar…"
                    else "Corrigindo os que não voltaram: ${n + 1} de ${fila.size}…", n + 1, fila.size)
                ac.anotar(v)   // antes de tirar: se algo der errado daqui em diante, ele não se perde
                val voltou = try {
                    if (v.chave in presentes || (v.chave in tinha && ac.estaNaLista(v) == true)) {
                        ac.tirar(v)
                        ac.esperar(if (rodada == 1) 500 else 1500)
                    }
                    porDeVolta(ac, v)
                } catch (e: SemLogin) { throw e } catch (e: Exception) { false }
                if (!voltou) { falhou = true; break }   // sem conexão: não tira mais ninguém
                refeitos++
                ac.esperar(340)   // o VK limita os pedidos por segundo
            }
            ac.esperar(1500)
            dizer("Conferindo a lista…", 0, 0)
            var l = lerCompleto(ac, if (parado) tinha.keys else alvo.keys)
            // todos lá, mas a ordem nova ainda não apareceu: dá um tempo antes de concluir
            if (l != null && !parado && !falhou && l.size >= alvo.size && !emOrdem(l)) {
                ac.esperar(2500)
                l = lerCompleto(ac, alvo.keys) ?: l
            }
            if (l == null) { lido = false; break }
            atual = l
            ausentes(tinha.values).forEach { perdidos[it.chave] = it }
            if (parado || falhou) break
        }

        // última garantia: quem ainda está fora volta para a lista, mesmo que fique no topo
        val devem = if (parado) tinha.values else alvo.values
        for (t in 1..3) {
            if (!lido) break
            val fora = ausentes(devem)
            if (fora.isEmpty()) break
            dizer("Pondo de volta ${fora.size} ${if (fora.size == 1) "vídeo" else "vídeos"}…", 0, 0)
            ac.esperar(2000L * t)
            for (v in fora.asReversed()) {
                ac.anotar(v)
                try {
                    if (ac.estaNaLista(v) == true) { if (t == 1) continue; ac.tirar(v); ac.esperar(1500) }
                    porDeVolta(ac, v)
                } catch (e: SemLogin) { throw e } catch (e: Exception) { /* a próxima volta tenta de novo */ }
                ac.esperar(340)
            }
            ac.esperar(1500)
            val l = lerCompleto(ac, devem.map { it.chave })
            if (l == null) lido = false else atual = l
        }

        if (!lido) return Resultado(atual, foraDoLugar, refeitos, conferiu = false, parado = parado, interrompido = falhou, semConferir = true)
        val fora = ausentes(devem).filter { ac.estaNaLista(it) != true }
        val ausentesAgora = fora.mapTo(HashSet()) { it.chave }
        ac.desanotar(alvo.values.filter { it.chave !in ausentesAgora })
        return Resultado(atual, foraDoLugar, refeitos,
            conferiu = ausentes(alvo.values).isEmpty() && emOrdem(atual),
            parado = parado, interrompido = falhou,
            repostos = perdidos.values.filter { it.chave !in ausentesAgora }, fora = fora)
    }

    /** Insiste em pôr o vídeo na lista (esperando cada vez mais). false = não deu. */
    private fun porDeVolta(ac: Acesso, v: Video): Boolean {
        for ((t, espera) in longArrayOf(1000, 2500, 5000, 0).withIndex()) {
            try { ac.por(v, t); return true } catch (e: SemLogin) { throw e } catch (e: Exception) { if (espera > 0) ac.esperar(espera) }
        }
        return ac.estaNaLista(v) == true
    }

    /**
     * Relê a lista até aparecerem todos os [quero] (o VK pode demorar a mostrar), no máximo 3 vezes.
     * null = não deu para ler inteira, então não dá para concluir quem falta.
     */
    private fun lerCompleto(ac: Acesso, quero: Collection<String>): List<Video>? {
        var ultima: List<Video>? = null
        for (t in 0 until 3) {
            if (t > 0) ac.esperar(2500)
            val l = (try { ac.ler() } catch (e: SemLogin) { throw e } catch (e: Exception) { null }) ?: continue
            val tem = l.mapTo(HashSet()) { it.chave }
            if (quero.all { it in tem }) return l
            ultima = l
        }
        // poucos ausentes: são conferidos um a um; muitos, com o contador do VK maior: a leitura veio cortada
        return ultima?.takeIf { l -> val tem = l.mapTo(HashSet()) { it.chave }; quero.count { it !in tem } <= POUCOS || ac.tamanho() <= l.size }
    }

    // ---------------------------------------------------------------- o VK de verdade

    /** Uma operação por vez: duas mexendo na mesma lista se atrapalhariam. */
    private val trava = ReentrantLock()

    private class AcessoVk(val ctx: Context, val eu: String, val donoLista: String, val album: String) : Acesso {
        private fun params(v: Video) = mapOf("target_id" to eu, "owner_id" to v.chave.substringBeforeLast('_'), "video_id" to v.chave.substringAfterLast('_'))

        override fun ler() = VkEnvio.videosDaLista(ctx, donoLista, album).map { Video("${it.first}_${it.second}", it.third) }
        override fun tamanho() = VkEnvio.tamanhoDaLista(ctx, donoLista, album)
        override fun tirar(v: Video) {
            val p = params(v) + ("album_id" to album)
            try { Vk.chamar(ctx, "video.removeFromAlbum", p) } catch (e: SemLogin) { throw e } catch (e: IOException) {
                Thread.sleep(1500); Vk.chamar(ctx, "video.removeFromAlbum", p)
            }
        }
        override fun por(v: Video, tentativa: Int) {
            // o VK aceita os dois jeitos; alterna quando um não resolve
            val p = params(v) + (if (tentativa % 2 == 0) "album_id" to album else "album_ids" to album)
            val r = try { Vk.chamar(ctx, "video.addToAlbum", p) } catch (e: IOException) {
                // 800 = "já está na lista": a saída ainda não tinha valido; tira de novo e deixa a próxima tentativa pôr
                if ("VK: 800 " in e.message.orEmpty()) runCatching { tirar(v) }
                throw e
            }.opt("response")
            val recusou = r == false || (r as? Number)?.toInt() == 0 ||
                (r as? JSONObject)?.let { it.has("success") && !it.optBoolean("success") && it.optInt("success") != 1 } == true
            if (recusou) {
                Registro.info(ctx, "VK", "addToAlbum: o VK respondeu sem pôr o vídeo ${v.chave} (${r.toString().take(80)})")
                throw IOException("O VK não aceitou o vídeo na lista.")
            }
        }
        override fun estaNaLista(v: Video) = VkEnvio.estaNaLista(ctx, eu, v.chave.substringBeforeLast('_'), v.chave.substringAfterLast('_').toLongOrNull() ?: 0L, album)
        override fun anotar(v: Video) = VkLista.anotar(ctx, album, v)
        override fun desanotar(vs: Collection<Video>) = VkLista.desanotar(ctx, album, vs.map { it.chave })
        override fun esperar(ms: Long) = Thread.sleep(ms)
    }

    /**
     * [arrumar] numa lista da conta. [esperar]: se outra arrumação estiver rodando, espera ela terminar
     * (senão, avisa com um erro).
     */
    internal fun arrumarLista(ctx: Context, donoLista: String, album: String, incluir: List<Video> = emptyList(), esperar: Boolean = false,
                              dizer: (String, Int, Int) -> Unit, parar: () -> Boolean, ordenar: (List<Video>) -> List<Video>): Resultado {
        val eu = Vk.usuario(ctx) ?: throw IOException("Entre no VK Vídeo pela aba Site.")
        if (esperar) trava.lock()
        else if (!trava.tryLock(8, TimeUnit.SECONDS)) throw IOException("O app já está arrumando uma lista do VK. Espere terminar e tente de novo.")
        try {
            val r = arrumar(AcessoVk(ctx, eu, donoLista, album), incluir, dizer, parar, ordenar)
            fun nomes(l: List<Video>) = l.take(8).joinToString("; ") { it.titulo.take(60) }
            val linha = "lista $album: ${r.lista.size} vídeos, ${r.foraDoLugar} fora do lugar, ${r.refeitos} refeitos · conferência: " + when {
                r.jaEstava -> "já estava em ordem"
                r.semConferir -> "não deu para reler a lista"
                r.conferiu -> "completa e em ordem"
                else -> "ordem diferente"
            } + (if (r.parado) " · parado pela pessoa" else "") + (if (r.interrompido) " · interrompido por falha" else "") +
                (if (r.repostos.isNotEmpty()) " · postos de volta: ${nomes(r.repostos)}" else "")
            Registro.info(ctx, "VK", linha)
            if (r.fora.isNotEmpty()) Registro.erro(ctx, "VK", "lista $album: ${r.fora.size} vídeo(s) ainda fora da lista (continuam na conta): ${nomes(r.fora)}")
            return r
        } finally { trava.unlock() }
    }

    /** Põe uma lista da conta em ordem pelo nome (números pelo valor), com todos os vídeos dela e os de [incluir]. */
    fun ordenar(ctx: Context, album: String, crescente: Boolean, incluir: List<Video> = emptyList(),
                dizer: (String, Int, Int) -> Unit, parar: () -> Boolean): Resultado {
        val eu = Vk.usuario(ctx) ?: throw IOException("Entre no VK Vídeo pela aba Site.")
        return arrumarLista(ctx, eu, album, incluir, dizer = dizer, parar = parar) { l -> porNome(l, crescente) }
    }

    internal fun porNome(l: List<Video>, crescente: Boolean) =
        compareBy<Video, String>(PcloudCurso.ordemNatural) { it.titulo }.let { c -> l.sortedWith(if (crescente) c else c.reversed()) }

    // ---------------------------------------------------------------- vídeos anotados (saíram e podem não ter voltado)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("vk_lista", Context.MODE_PRIVATE)

    @Synchronized
    private fun diario(ctx: Context) = runCatching { JSONObject(prefs(ctx).getString("fora", "{}")!!) }.getOrElse { JSONObject() }

    @Synchronized
    private fun mudarDiario(ctx: Context, f: (JSONObject) -> Unit) {
        val d = diario(ctx)
        f(d)
        // na hora (commit): a anotação tem de estar gravada antes de o vídeo sair da lista
        prefs(ctx).edit().putString("fora", d.toString()).commit()
    }

    private fun anotar(ctx: Context, album: String, v: Video) = mudarDiario(ctx) {
        it.put("$album|${v.chave}", JSONObject().put("l", album).put("k", v.chave).put("t", v.titulo.take(NumeroVideo.MAX_NOME)).put("n", 0))
    }

    internal fun desanotar(ctx: Context, album: String, chaves: Collection<String>) {
        if (chaves.isEmpty() || diario(ctx).length() == 0) return
        mudarDiario(ctx) { d -> chaves.forEach { d.remove("$album|$it") } }
    }

    private fun anotados(ctx: Context): List<JSONObject> = diario(ctx).let { d -> d.keys().asSequence().toList().mapNotNull { d.optJSONObject(it) } }

    /**
     * Ao abrir o app: põe de volta quem saiu da lista e não voltou (app fechado ou internet caída no
     * meio). Confere antes de pôr. [pronto] recebe, na mesma thread, quantos voltaram.
     */
    fun retomar(ctx: Context, pronto: (Int) -> Unit = {}) {
        if (diario(ctx).length() == 0 || trava.isLocked) return
        val app = ctx.applicationContext
        val eu = Vk.usuario(app) ?: return
        Thread({
            if (!trava.tryLock()) return@Thread
            var voltaram = 0
            val listas = HashSet<String>()
            try {
                for (o in anotados(app)) {
                    val album = o.optString("l")
                    val v = Video(o.optString("k"), o.optString("t"))
                    val ac = AcessoVk(app, eu, eu, album)
                    val esta = ac.estaNaLista(v) ?: break   // sem resposta do VK: fica para a próxima
                    if (esta) { desanotar(app, album, listOf(v.chave)); Thread.sleep(340); continue }
                    if (porDeVolta(ac, v) && ac.estaNaLista(v) != false) {
                        voltaram++; listas += album
                        desanotar(app, album, listOf(v.chave))
                        Registro.info(app, "VK", "lista $album: \"${v.titulo.take(60)}\" tinha ficado de fora e voltou")
                    } else {
                        val n = o.optInt("n") + 1
                        val apagado = runCatching { Vk.lerVideo(app, v.chave) }.let { it.isSuccess && it.getOrNull() == null }
                        if (apagado || n >= 10) {
                            desanotar(app, album, listOf(v.chave))
                            Registro.erro(app, "VK", "lista $album: \"${v.titulo.take(60)}\" não voltou para a lista — " +
                                if (apagado) "o vídeo não existe mais na conta" else "procure em \"Meus vídeos\" no VK")
                        } else mudarDiario(app) { d -> d.optJSONObject("$album|${v.chave}")?.put("n", n) }
                    }
                    Thread.sleep(340)
                }
            } catch (e: Exception) {
                Registro.info(app, "VK", "listas: não deu para conferir os vídeos anotados agora (${e.javaClass.simpleName})")
            } finally { trava.unlock() }
            if (voltaram > 0) { listas.forEach { Vk.relerLista(app, it) }; pronto(voltaram) }
        }, "vk-lista-retomar").start()
    }

    // ---------------------------------------------------------------- procurar na conta os que faltam

    /** Vídeo da conta com um número que falta na lista. [semLista] = conferido que não está em nenhuma outra. */
    class Achado(val video: Video, val numero: Int?, val duracao: Int, val semLista: Boolean)

    /** [emOutras] = número → quantos vídeos com ele estão em outras listas (não entram nos achados). */
    class Busca(val lista: List<Video>, val faltam: List<Int>, val achados: List<Achado>, val vistos: Int, val emOutras: Map<Int, Int> = emptyMap()) {
        /** Números que faltam e não têm nenhum vídeo achado. */
        val naoAchados get() = faltam.filter { n -> achados.none { it.numero == n } }
    }

    /**
     * Procura na conta os vídeos que têm os números que faltam na lista (ex.: 002 e 012) e não estão em
     * nenhuma outra lista. Só procura: não muda nada. Rodar fora da thread principal.
     */
    fun procurar(ctx: Context, album: String, dizer: (String, Int, Int) -> Unit, parar: () -> Boolean): Busca {
        val eu = Vk.usuario(ctx) ?: throw IOException("Entre no VK Vídeo pela aba Site.")
        dizer("Lendo a lista…", 0, 0)
        val ac = AcessoVk(ctx, eu, eu, album)
        val lista = ac.ler()
        ac.tamanho().let { if (it > lista.size + POUCOS) throw LeituraIncompleta(lista.size, it) }
        val naLista = lista.mapTo(HashSet()) { it.chave }
        val faltam = NumeroVideo.faltando(lista.map { it.titulo }, 30)
        val achados = LinkedHashMap<String, Achado>()
        val olhados = HashSet<String>()
        val emOutras = HashMap<Int, Int>()

        fun olhar(v: JSONObject, qualquerNumero: Boolean = false) {
            val dono = v.optLong("owner_id").toString()
            val id = v.optLong("id")
            val chave = "${dono}_$id"
            if (id == 0L || dono != eu || chave in naLista || !olhados.add(chave)) return
            val titulo = v.optString("title").trim()
            val n = NumeroVideo.valor(titulo)
            if (!qualquerNumero && n !in faltam) return
            val listas = VkEnvio.listasDoVideo(ctx, eu, dono, id)
            Thread.sleep(340)
            // o mesmo número em outra lista é outra aula; as listas do sistema (número negativo) não contam
            if (listas != null && listas.any { it != album && (it.toLongOrNull() ?: 0L) > 0L }) { if (n != null) emOutras[n] = (emOutras[n] ?: 0) + 1; return }
            achados[chave] = Achado(Video(chave, titulo), n, v.optInt("duration"), listas != null)
        }
        fun completo() = faltam.all { n -> achados.values.any { it.numero == n } }

        // 1) os que o app anotou ao tirar desta lista
        for (o in anotados(ctx).filter { it.optString("l") == album && it.optString("k") !in naLista })
            runCatching { Vk.lerVideo(ctx, o.optString("k")) }.getOrNull()?.let { olhar(it, qualquerNumero = true) }
        if (faltam.isEmpty()) return Busca(lista, faltam, achados.values.toList(), olhados.size)
        // 2) os que este aparelho enviou
        if (!completo()) Downloads.lista(ctx).filter { it.vkVideo != null && NumeroVideo.valor(it.titulo) in faltam }.map { it.vkVideo!! }
            .distinct().take(20).forEach { k -> if (!parar()) runCatching { Vk.lerVideo(ctx, k) }.getOrNull()?.let { olhar(it) } }

        // 3) todos os vídeos da conta, dos mais novos para os mais antigos; para quando achar todos
        var vistos = 0
        fun paginas(metodo: String, extra: Map<String, String>, lote: Int) {
            var off = 0
            val chaves = HashSet<String>()
            while (off < 15_000 && !parar() && !completo()) {
                val its = Vk.chamar(ctx, metodo, extra + mapOf("owner_id" to eu, "count" to "$lote", "offset" to "$off"))
                    .optJSONObject("response")?.optJSONArray("items") ?: break
                var novos = 0
                for (i in 0 until its.length()) {
                    val v = its.optJSONObject(i)?.let { it.optJSONObject("video") ?: it } ?: continue
                    if (chaves.add("${v.optLong("owner_id")}_${v.optLong("id")}")) { novos++; vistos++ }
                    olhar(v)
                }
                if (its.length() == 0 || novos == 0) break
                off += its.length()
                dizer("Procurando na sua conta… $vistos vídeos vistos" + (if (achados.isEmpty()) "" else " · ${achados.size} achado(s)"), 0, 0)
                Thread.sleep(340)
            }
        }
        val erro = runCatching { paginas("video.get", emptyMap(), 100) }.exceptionOrNull()
        if (erro is SemLogin) throw erro
        // 4) o que ainda faltar: as listas do sistema ("Enviados", "Adicionados")
        if (!completo() && !parar()) {
            val sistema = runCatching {
                Vk.chamar(ctx, "video.getAlbums", mapOf("owner_id" to eu, "count" to "100", "need_system" to "1"), insistir = 2, anotar = false)
                    .optJSONObject("response")?.optJSONArray("items")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optLong("id") } }
            }.getOrNull().orEmpty().filter { it < 0 }
            for (id in sistema) runCatching { paginas("video.getFromAlbum", mapOf("album_id" to "$id", "extended" to "0"), 50) }
            if (sistema.isEmpty() && erro != null) throw erro
        }
        Registro.info(ctx, "VK", "lista $album: faltam os números ${faltam.joinToString()} · $vistos vídeos da conta vistos · achados: " +
            achados.values.joinToString("; ") { it.video.titulo.take(50) }.ifEmpty { "nenhum" })
        return Busca(lista, faltam, achados.values.toList(), vistos, emOutras)
    }

    // ---------------------------------------------------------------- textos

    private fun nomes(l: List<Video>) = l.take(12).joinToString("\n") { "• ${it.titulo.take(90)}" } + if (l.size > 12) "\n…e mais ${l.size - 12}" else ""

    /** O que aconteceu, em palavras, para mostrar no fim. */
    internal fun texto(nome: String, r: Resultado): String {
        val total = "${r.lista.size} ${if (r.lista.size == 1) "vídeo" else "vídeos"}"
        val base = when {
            r.jaEstava -> "\"$nome\" já estava em ordem pelo nome ($total)."
            r.semConferir -> "Não consegui reler \"$nome\" no fim para conferir (internet ou VK instável). " +
                "Os vídeos mexidos ficaram anotados: o app confere e põe de volta sozinho quando você abrir as Playlists."
            r.conferiu -> "Pronto: \"$nome\" está em ordem ($total" +
                (if (r.foraDoLugar < r.lista.size) "; só ${r.foraDoLugar} precisaram mudar de lugar" else "") +
                "). Conferi no fim: nenhum vídeo ficou de fora."
            r.parado -> "Parado no meio: ${r.refeitos} de ${r.foraDoLugar} vídeos fora do lugar já reposicionados. Rode de novo para terminar (só falta o resto)."
            r.interrompido -> "A conexão com o VK falhou no meio: ${r.refeitos} de ${r.foraDoLugar} vídeos reposicionados. Rode de novo para terminar."
            r.fora.isNotEmpty() -> "A ordem de \"$nome\" ficou incompleta."
            else -> "Todos os vídeos estão na lista ($total), mas o VK ainda mostra outra ordem. " +
                "Pode levar alguns minutos para aparecer; se não mudar, rode de novo."
        }
        return base +
            (if (r.repostos.isNotEmpty()) "\n\nO VK tinha deixado de fora e eu pus de volta:\n" + nomes(r.repostos) else "") +
            (if (r.fora.isNotEmpty()) "\n\nAinda fora da lista (continuam na sua conta do VK):\n" + nomes(r.fora) +
                "\n\nO app tenta pôr de volta sozinho quando você abrir as Playlists." else "")
    }
}
