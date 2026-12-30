package com.meuapp.player

import android.content.Context
import android.webkit.CookieManager
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Vídeo de uma seção do curso. */
data class VideoAula(
    val id: String, val nome: String, val url: String, val duracao: Int, val tamanho: Long, val legenda: String?,
    val economica: String? = null,  // versão que gasta menos dados: até 480p (ou HLS adaptativo)
    val minima: String? = null,     // a menor qualidade que houver (144p/240p, ou HLS adaptativo)
    val tocar: String? = null,      // endereço preferido para assistir (VK: vídeo em partes/HLS); null = [url]
    val fontes: List<Pair<String, String>> = emptyList()  // Estratégia: todas as fontes do vídeo (rótulo do site, endereço)
)

/** Seção (item) de um capítulo, com seus vídeos. */
data class Secao(val itemId: String, val titulo: String, val videos: List<VideoAula>)

/** Capítulo do índice do curso. */
data class CapituloCurso(
    val chapterId: String, val nome: String, val ordem: Int,
    val itens: List<Pair<String, String>>, // (item_id, título) das seções
    val itensComVideo: Set<String>,          // seções que têm vídeo (pelo índice)
    val tiposPorItem: Map<String, String> = emptyMap(), // contagem por tipo (diagnóstico)
    val estimativa: Int,                     // segundos de vídeo informados pelo site (0 = desconhecido)
    val descricao: String = ""               // assunto da aula (Estratégia Concursos)
)

data class IndiceCurso(val slug: String, val id: String, val nome: String, val capitulos: List<CapituloCurso>)

/** Erro de acesso: o login do site precisa ser renovado. */
class SemLogin(msg: String) : IOException(msg)

/**
 * Acesso aos dados do curso (os mesmos que o site usa), com o login salvo do
 * site e cache em disco para abrir na hora e funcionar sem internet.
 */
object CursoApi {
    private const val API = "https://api.estrategia.com"
    private const val EC_API = "https://api.estrategiaconcursos.com.br"

    /** Curso do Estratégia Concursos (slug "ec-<id>"); os demais são do Carreiras Jurídicas (LDI). */
    fun ehConcursos(slug: String) = slug.startsWith("ec-")
    private fun idEc(slug: String) = slug.removePrefix("ec-")
    private val ignorar = setOf("range", "host", "connection", "accept-encoding", "content-length", "cookie",
        "if-none-match", "if-modified-since", "accept")

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("curso", Context.MODE_PRIVATE).also { carregarVest(it) }

    // ------------------------------------------------------------ Estratégia Vestibulares
    // Mesmo sistema do Carreiras Jurídicas (api.estrategia.com, cursos "LDI"), em outro site:
    // vestibulares.estrategia.com. O login (cabeçalhos, com o x-vertical) é guardado à parte,
    // e cada pedido à API usa o do site do curso — reconhecido pelo endereço (slug, ids do
    // índice do curso ou o caminho "/vestibulares/" dos vídeos), sem misturar os dois sites.
    const val SITE_CJ = "https://cj.estrategia.com"
    const val SITE_VEST = "https://vestibulares.estrategia.com"
    @Volatile private var vestSlugs: Set<String>? = null
    @Volatile private var vestIds: Set<String> = emptySet()
    // Estratégia Militares (militares.estrategia.com): mesmo sistema, também com login próprio
    @Volatile private var milSlugs: Set<String> = emptySet()
    @Volatile private var milIds: Set<String> = emptySet()
    // Estratégia OAB (oab.estrategia.com): idem
    @Volatile private var oabSlugs: Set<String> = emptySet()
    @Volatile private var oabIds: Set<String> = emptySet()

    private fun carregarVest(p: android.content.SharedPreferences) {
        if (vestSlugs != null) return
        synchronized(this) {
            if (vestSlugs != null) return
            vestIds = HashSet(p.getStringSet("vest_ids", emptySet()) ?: emptySet())
            milIds = HashSet(p.getStringSet("mil_ids", emptySet()) ?: emptySet())
            milSlugs = HashSet(p.getStringSet("mil", emptySet()) ?: emptySet())
            oabIds = HashSet(p.getStringSet("oab_ids", emptySet()) ?: emptySet())
            oabSlugs = HashSet(p.getStringSet("oab", emptySet()) ?: emptySet())
            separarLogin(p, "milit", SiteEstrategia.MIL)
            separarLogin(p, "oab", SiteEstrategia.OAB)
            vestSlugs = HashSet(p.getStringSet("vest", emptySet()) ?: emptySet())
        }
    }

    /** Curso do Estratégia Vestibulares? (só reconhece depois de [iniciar] ou de qualquer uso do CursoApi). */
    fun ehVest(slug: String) = vestSlugs?.contains(slug) == true

    /** Carrega a lista de cursos do Vestibulares (chamado ao abrir o app). */
    fun iniciar(ctx: Context) { prefs(ctx) }

    @Synchronized
    fun marcarVest(ctx: Context, slug: String) {
        val p = prefs(ctx)
        val atual = vestSlugs ?: emptySet()
        if (slug in atual) return
        vestSlugs = atual + slug
        p.edit().putStringSet("vest", HashSet(vestSlugs!!)).apply()
    }

    /** Guarda os ids do índice de um curso do Vestibulares (para reconhecer os pedidos dele). */
    @Synchronized
    private fun anotarIdsVest(ctx: Context, texto: String) {
        val novos = UUID_RX.findAll(texto).map { it.value.lowercase() }.toSet()
        if (vestIds.containsAll(novos)) return
        vestIds = vestIds + novos
        prefs(ctx).edit().putStringSet("vest_ids", HashSet(vestIds)).apply()
    }

    /** Curso do Estratégia Militares? */
    fun ehMil(slug: String) = slug in milSlugs

    /** Curso do Estratégia OAB? */
    fun ehOab(slug: String) = slug in oabSlugs

    /** Curso aberto na aba Site: guarda de qual site do Estratégia ele é (vale o último em que foi aberto). */
    @Synchronized
    fun marcarSite(ctx: Context, slug: String, site: SiteEstrategia) {
        val p = prefs(ctx)
        if (site == SiteEstrategia.VEST) marcarVest(ctx, slug)
        val novo = if (site == SiteEstrategia.MIL) milSlugs + slug else milSlugs - slug
        if (novo != milSlugs) { milSlugs = novo; p.edit().putStringSet("mil", HashSet(novo)).apply() }
        val oab = if (site == SiteEstrategia.OAB) oabSlugs + slug else oabSlugs - slug
        if (oab != oabSlugs) { oabSlugs = oab; p.edit().putStringSet("oab", HashSet(oab)).apply() }
    }

    @Synchronized
    private fun anotarIdsMil(ctx: Context, texto: String) {
        val novos = UUID_RX.findAll(texto).map { it.value.lowercase() }.toSet()
        if (milIds.containsAll(novos)) return
        milIds = milIds + novos
        prefs(ctx).edit().putStringSet("mil_ids", HashSet(milIds)).apply()
    }

    @Synchronized
    private fun anotarIdsOab(ctx: Context, texto: String) {
        val novos = UUID_RX.findAll(texto).map { it.value.lowercase() }.toSet()
        if (oabIds.containsAll(novos)) return
        oabIds = oabIds + novos
        prefs(ctx).edit().putStringSet("oab_ids", HashSet(oabIds)).apply()
    }

    /**
     * Antes do Militares (e do OAB) ser reconhecido, abrir o site dele gravava o login no lugar do Carreiras Jurídicas.
     * Se foi o que aconteceu, o login vai para o lugar certo e o do CJ deixa de se dizer "militares"/"oab"
     * (o valor certo volta na próxima vez que um curso do CJ for aberto na aba Site).
     */
    private fun separarLogin(p: android.content.SharedPreferences, vertical: String, site: SiteEstrategia) {
        runCatching {
            val o = JSONObject(p.getString("cab", null) ?: return)
            val k = o.keys().asSequence().firstOrNull { it.equals("x-vertical", true) } ?: return
            if (!o.optString(k).contains(vertical, true)) return
            val e = p.edit()
            if (!p.contains(site.chave)) e.putString(site.chave, o.toString())
            o.remove(k)
            e.putString("cab", o.toString()).apply()
        }
    }

    // De qual curso são os pedidos feitos nesta linha de execução (cada curso usa o login do site dele)
    private val cursoDaVez = ThreadLocal<String?>()
    fun <T> comCurso(slug: String?, f: () -> T): T {
        val antes = cursoDaVez.get()
        cursoDaVez.set(slug?.takeIf { it.isNotBlank() } ?: antes)
        try { return f() } finally { cursoDaVez.set(antes) }
    }

    private fun siteDoPedido(url: String): SiteEstrategia {
        val c = cursoDaVez.get()
        val curso = if (c == null) null else siteDoSlug(c)
        return SiteEstrategia.doPedido(url, curso, vestSlugs.orEmpty(), vestIds, milSlugs, milIds, oabSlugs, oabIds)
    }

    // ------------------------------------------------------------ cursos e login

    /** Guarda o curso visitado no site (o mais recente fica primeiro). */
    @Synchronized
    fun registrarCurso(ctx: Context, slug: String, nome: String? = null) {
        val a = runCatching { JSONArray(prefs(ctx).getString("cursos", "[]")) }.getOrElse { JSONArray() }
        val lista = (0 until a.length()).mapNotNull { a.optJSONObject(it) }.toMutableList()
        val existente = lista.firstOrNull { it.optString("slug") == slug }
        lista.removeAll { it.optString("slug") == slug }
        lista.add(0, JSONObject().put("slug", slug).put("nome", nome?.takeIf { it.isNotBlank() } ?: existente?.optString("nome")?.takeIf { it.isNotBlank() } ?: slug)
            .put("t", System.currentTimeMillis()))
        // ficam os 30 mais recentes; os pacotes e as matérias dentro deles não tiram a vaga dos outros cursos
        val doPacote = EcPacote.materiasDe(ctx, lista.map { it.optString("slug") })
        val ficam = (lista.filter { o -> o.optString("slug").let { it !in doPacote && !EcPacote.eh(it) } }.take(30) +
            lista.filter { o -> o.optString("slug").let { it in doPacote || EcPacote.eh(it) } }.take(300)).toSet()
        prefs(ctx).edit().putString("cursos", JSONArray().apply { lista.forEach { if (it in ficam) put(it) } }.toString()).apply()
    }

    /** Leitura de um endereço do Estratégia Concursos com o login da conta (lista de um pacote). */
    internal fun lerEc(ctx: Context, url: String): String {
        if (!Regex("^https://(api|www)\\.estrategiaconcursos\\.com\\.br/").containsMatchIn(url)) throw IOException("Endereço inesperado.")
        return get(ctx, url)
    }

    /** Tira o pacote e as matérias dele da lista (progresso e downloads ficam). */
    @Synchronized
    fun removerPacote(ctx: Context, slug: String) {
        val dele = EcPacote.materiasDe(ctx, listOf(slug)) + slug
        val outros = EcPacote.materiasDe(ctx, cursos(ctx).map { it.first }.filter { it != slug })
        dele.filter { it !in outros }.forEach { removerCurso(ctx, it) }
        EcPacote.apagar(ctx, slug)
    }

    /** A lista de cursos como está (ordem e "usado por último"), para voltar depois de um teste. */
    fun fotoCursos(ctx: Context): String = prefs(ctx).getString("cursos", "[]") ?: "[]"

    /**
     * Volta a ordem e as datas de uso da [foto], mantendo os nomes novos que o teste descobriu e os
     * cursos que entraram nesse meio tempo (no começo, como cursos novos).
     */
    @Synchronized
    fun voltarOrdemCursos(ctx: Context, foto: String) {
        runCatching {
            val antes = JSONArray(foto)
            val agora = JSONArray(fotoCursos(ctx))
            val atuais = (0 until agora.length()).mapNotNull { agora.optJSONObject(it) }.associateBy { it.optString("slug") }
            val vistos = HashSet<String>()
            val saida = JSONArray()
            // os que apareceram durante o teste (o Júlio abriu um curso novo) ficam na frente
            (0 until agora.length()).mapNotNull { agora.optJSONObject(it) }
                .filter { o -> (0 until antes.length()).none { antes.optJSONObject(it)?.optString("slug") == o.optString("slug") } }
                .forEach { if (vistos.add(it.optString("slug"))) saida.put(it) }
            for (i in 0 until antes.length()) {
                val o = antes.optJSONObject(i) ?: continue
                val slug = o.optString("slug")
                if (!vistos.add(slug)) continue
                val nomeNovo = atuais[slug]?.optString("nome")?.takeIf { it.isNotBlank() && it != slug }
                saida.put(JSONObject(o.toString()).apply { if (nomeNovo != null) put("nome", nomeNovo) })
            }
            prefs(ctx).edit().putString("cursos", saida.toString()).apply()
        }
    }

    /** Quando o curso foi usado por último (0 = desconhecido). */
    fun quandoUsado(ctx: Context, slug: String): Long = runCatching {
        val a = JSONArray(prefs(ctx).getString("cursos", "[]"))
        val dele = if (EcPacote.eh(slug)) EcPacote.materiasDe(ctx, listOf(slug)) else emptySet()   // pacote: ele ou uma matéria dele
        (0 until a.length()).map { a.getJSONObject(it) }.filter { o -> o.optString("slug").let { it == slug || it in dele } }.maxOfOrNull { it.optLong("t") } ?: 0L
    }.getOrDefault(0L)

    /** Tira o curso da lista (os dados guardados ficam; abrir de novo no site o traz de volta). */
    @Synchronized
    fun removerCurso(ctx: Context, slug: String) {
        val a = runCatching { JSONArray(prefs(ctx).getString("cursos", "[]")) }.getOrElse { JSONArray() }
        val lista = (0 until a.length()).mapNotNull { a.optJSONObject(it) }.filter { it.optString("slug") != slug }
        val e = prefs(ctx).edit().putString("cursos", JSONArray().apply { lista.forEach { put(it) } }.toString())
        if (prefs(ctx).getString("selecionado", null) == slug) e.remove("selecionado")
        e.apply()
    }

    /** Progresso do curso pelos capítulos já abertos: (concluídos, vídeos conhecidos). */
    fun progressoCurso(ctx: Context, slug: String): Pair<Int, Int> = runCatching {
        if (EcPacote.eh(slug)) return@runCatching EcPacote.materiasDe(ctx, listOf(slug)).map { progressoCurso(ctx, it) }
            .let { l -> l.sumOf { it.first } to l.sumOf { it.second } }
        val ids = HashSet<String>()
        pasta(ctx, slug).listFiles { f -> f.name.startsWith("resumo2_") }?.forEach { f ->
            runCatching { JSONObject(f.readText()).optJSONArray("ids") }.getOrNull()?.let { a -> for (i in 0 until a.length()) ids += a.getString(i) }
        }
        ids.count { Progresso.de(ctx, it).concluido } to ids.size
    }.getOrDefault(0 to 0)

    fun cursos(ctx: Context): List<Pair<String, String>> = runCatching {
        val a = JSONArray(prefs(ctx).getString("cursos", "[]"))
        (0 until a.length()).map { a.getJSONObject(it).let { o -> o.getString("slug") to o.optString("nome") } }
    }.getOrDefault(emptyList())

    fun cursoAtual(ctx: Context): String? = prefs(ctx).getString("selecionado", null)?.takeIf { s -> cursos(ctx).any { it.first == s } }
        ?: cursos(ctx).firstOrNull()?.first

    fun selecionar(ctx: Context, slug: String) = prefs(ctx).edit().putString("selecionado", slug).apply()

    /** Endereço do curso no site (para "Abrir no site"). */
    fun urlDoCurso(slug: String): String = when {
        Qc.ehMaterial(slug) -> Qc.urlMaterial(slug)
        Qc.eh(slug) -> "${Qc.SITE}/cursos/${Qc.curso(slug)}/central-de-preparacao"
        Gran.eh(slug) -> Gran.urlDoCurso(slug)
        Focus.eh(slug) -> Focus.urlDoCurso(slug)
        Direcao.eh(slug) -> Direcao.urlDoCurso(slug)
        PcloudCurso.eh(slug) -> PcloudCurso.urlDoCurso(slug)
        Terabox.eh(slug) -> Terabox.urlDoCurso(slug)
        Vk.eh(slug) -> "${Vk.SITE}/my_albums"
        Ok.eh(slug) -> "${Ok.SITE}/video/myAlbums"
        YtSite.eh(slug) -> "${YtSite.SITE}/feed/playlists"
        EcPacote.eh(slug) -> EcPacote.urlDoPacote(slug)
        ehConcursos(slug) -> "https://www.estrategiaconcursos.com.br/app/dashboard/cursos/${slug.removePrefix("ec-")}"
        ehOab(slug) -> "${SiteEstrategia.OAB.url}/ldi/$slug"
        ehMil(slug) -> "${SiteEstrategia.MIL.url}/ldi/$slug"
        ehVest(slug) -> "$SITE_VEST/ldi/$slug"
        else -> "$SITE_CJ/ldi/$slug"
    }

    /** Cabeçalhos de acesso que o site usa na API (salvos quando o site é aberto). */
    fun salvarCabecalhos(ctx: Context, novos: Map<String, String>, ua: String?, chave: String = "cab") {
        if (novos.isEmpty() && ua == null) return
        val o = runCatching { JSONObject(prefs(ctx).getString(chave, "{}")) }.getOrElse { JSONObject() }
        var mudou = false
        novos.forEach { (k, v) ->
            if (k.lowercase() in ignorar || v.isBlank() || SiteEstrategia.ehDoNavegador(k)) return@forEach
            // "authorization" e "Authorization" são o mesmo: o valor antigo não pode ficar junto do novo
            o.keys().asSequence().filter { it != k && it.equals(k, true) }.toList().forEach { o.remove(it); mudou = true }
            if (o.optString(k) != v) { o.put(k, v); mudou = true }
        }
        val e = prefs(ctx).edit()
        if (mudou) e.putString(chave, o.toString())
        if (ua != null) e.putString("ua", ua)
        e.apply()
    }

    // ------------------------------------------------------------ vídeos "meus documentos"

    private val UUID_RX = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}", RegexOption.IGNORE_CASE)

    /**
     * O site agora guarda alguns vídeos como "documentos" (bloco videoMyDocuments, que traz
     * só o id do documento em data.value). A aba Site anota aqui os endereços da API que
     * levam um id assim, para o app aprender onde o site busca esse vídeo.
     */
    fun anotarRotaApi(ctx: Context, url: android.net.Uri) {
        val caminho = url.path ?: return
        if (!UUID_RX.containsMatchIn(caminho) || caminho.startsWith("/v3/mci/items/")) return
        val modelo = url.scheme + "://" + url.host + UUID_RX.replace(caminho, "{id}") +
            (url.encodedQuery?.let { q -> "?" + UUID_RX.replace(q, "{id}") } ?: "")
        val p = prefs(ctx)
        val vistas = (p.getString("rotas_api", "") ?: "").split('\n').filter { it.isNotBlank() }.toMutableList()
        if (modelo in vistas) return
        vistas.add(0, modelo)
        val e = p.edit().putString("rotas_api", vistas.take(40).joinToString("\n"))
        // rota com "document" no caminho: é a melhor candidata para o vídeo
        if (caminho.contains("document", true)) e.putString("rota_doc", modelo)
        e.apply()
    }

    // Ids de documentos de vídeo que o app ainda não conseguiu abrir: a aba Site fica de olho neles.
    @Volatile private var pendentesMem: Set<String>? = null

    fun docsPendentes(ctx: Context): Set<String> = pendentesMem
        ?: (prefs(ctx).getString("docs_pendentes", "") ?: "").split(',').filter { UUID_RX.matches(it) }.toSet().also { pendentesMem = it }

    private fun marcarPendente(ctx: Context, id: String, pendente: Boolean) {
        val atual = docsPendentes(ctx)
        val novo = if (pendente) (listOf(id) + atual).distinct().take(40).toSet() else atual - id
        if (novo == atual) return
        pendentesMem = novo
        prefs(ctx).edit().putString("docs_pendentes", novo.joinToString(",")).apply()
    }

    /** Modelo de endereço trocando o id do documento por {id}. */
    private fun modeloCom(url: String, id: String) = url.replace(id, "{id}", ignoreCase = true)

    /**
     * Qualquer pedido da aba Site (de qualquer servidor) que leve o id de um documento
     * pendente: é ali que o site busca o vídeo. Vira a rota preferida.
     */
    fun anotarPedido(ctx: Context, url: android.net.Uri) {
        val pend = docsPendentes(ctx)
        if (pend.isEmpty()) return
        val u = url.toString()
        if (u.contains("/v3/mci/items/")) return      // de onde o id vem, não para onde vai
        val id = pend.firstOrNull { u.contains(it, true) } ?: return
        val modelo = modeloCom(u, id)
        val p = prefs(ctx)
        if (p.getString("rota_doc_vista", null) == modelo) return
        val vistas = (p.getString("rotas_api", "") ?: "").split('\n').filter { it.isNotBlank() && it != modelo }
        p.edit().putString("rota_doc_vista", modelo).putString("rotas_api", (listOf(modelo) + vistas).take(40).joinToString("\n")).apply()
        rotaFalhouEm = 0L
    }

    /** Uma resposta recebida pela aba Site cita o id de um documento pendente (anotada para o diagnóstico). */
    fun anotarResposta(ctx: Context, url: String, id: String, trecho: String) {
        if (url.contains("/v3/mci/items/")) return
        val e = prefs(ctx).edit().putString("resposta_doc", Registro.semSegredos("$url\n${trecho.take(900)}"))
        if (id.isNotBlank() && url.contains(id, true)) { e.putString("rota_doc_vista", modeloCom(url, id)); rotaFalhouEm = 0L }
        e.apply()
    }

    /** Endereços que podem trazer o vídeo de um documento (o aprendido no site vem primeiro). */
    private fun rotasDoc(ctx: Context): List<String> {
        val p = prefs(ctx)
        val aprendida = listOfNotNull(p.getString("rota_ok", null), p.getString("rota_doc_vista", null), p.getString("rota_doc", null))
        val vistas = (p.getString("rotas_api", "") ?: "").split('\n')
            .filter { it.contains("document", true) || it.contains("video", true) || it.contains("media", true) || it.contains("file", true) }
        val palpites = listOf("v3/mci/my_documents", "v3/mci/my-documents", "v3/my_documents", "v3/my-documents",
            "v3/mci/documents", "v3/documents", "v2/my_documents", "v2/my-documents", "v3/mci/videos", "v3/videos")
            .map { "$API/$it/{id}" }
        return (aprendida + vistas + palpites).distinct()
    }

    @Volatile private var rotaFalhouEm = 0L

    /** Primeiro objeto com um endereço de vídeo (mp4, m3u8 ou link assinado do site). */
    private fun objetoComVideo(x: Any?, prof: Int = 0): JSONObject? {
        if (prof > 8) return null
        fun video(u: String) = ehMp4(u) || ehHls(u) || (u.startsWith("http") && u.contains("/materiais/sign/"))
        when (x) {
            is JSONObject -> {
                val direto = x.keys().asSequence().any { k -> (x.opt(k) as? String)?.let(::video) == true }
                val porRes = x.optJSONObject("resolutions")?.let { r -> r.keys().asSequence().any { k -> video(r.optString(k)) } } == true
                if (direto || porRes) return x
                for (k in x.keys()) objetoComVideo(x.opt(k), prof + 1)?.let { return it }
            }
            is JSONArray -> for (i in 0 until x.length()) objetoComVideo(x.opt(i), prof + 1)?.let { return it }
        }
        return null
    }

    /**
     * Busca o vídeo de um documento ([id] = data.value do bloco) e devolve no formato
     * "resolved" que o app já sabe ler, ou null. [log] recebe o que foi tentado.
     */
    private val descobrindo = Any()

    private fun resolverDocumento(ctx: Context, id: String, log: MutableList<String>): JSONObject? =
        if (prefs(ctx).getString("rota_ok", null) != null) tentarRotas(ctx, id, log)
        // sem rota conhecida: uma seção por vez descobre (as outras esperam e usam o resultado)
        else synchronized(descobrindo) { tentarRotas(ctx, id, log) }

    private fun tentarRotas(ctx: Context, id: String, log: MutableList<String>): JSONObject? {
        val rotas = rotasDoc(ctx)
        val conhecida = prefs(ctx).getString("rota_ok", null)
        // sem rota que já funcionou e os palpites falharam há pouco: não insiste a cada seção
        if (conhecida == null && System.currentTimeMillis() - rotaFalhouEm < 10 * 60_000L) {
            log += "não tentei de novo: as rotas falharam há menos de 10 min (${prefs(ctx).getString("doc_falha", "")})"
            return null
        }
        for (modelo in if (conhecida != null) listOf(conhecida) else rotas) {
            val url = modelo.replace("{id}", id)
            val txt = try { get(ctx, url) } catch (e: SemLogin) { throw e } catch (e: Exception) {
                log += "${modelo.removePrefix(API)} → ${e.message?.take(40)}"; continue
            }
            val o = runCatching { JSONTokener(txt).nextValue() }.getOrNull()
            // página (ex.: player embutido) em vez de JSON: procura o endereço do vídeo no texto
            val achado = objetoComVideo(o) ?: if (o !is JSONObject && o !is JSONArray)
                Regex("https?://[^\\s\"'<>]+?\\.(?:mp4|m3u8)[^\\s\"'<>]*").find(txt.replace("\\/", "/"))?.value?.let { JSONObject().put("data", it) }
                else null
            if (achado == null) { log += "${modelo.removePrefix(API)} → sem vídeo na resposta (${txt.take(120)})"; continue }
            if (modelo != conhecida) prefs(ctx).edit().putString("rota_ok", modelo).apply()
            val r = JSONObject(achado.toString())
            r.put("type", "video")
            if (r.optString("id").isBlank()) r.put("id", id)
            // endereço principal em "data" (onde o leitor procura), se veio com outro nome
            if (!ehMp4(r.optString("data")) && !ehHls(r.optString("data"))) {
                r.keys().asSequence().map { r.optString(it) }.firstOrNull { ehMp4(it) || ehHls(it) || it.contains("/materiais/sign/") }
                    ?.let { r.put("data", it) }
            }
            if (r.optString("name").isBlank()) listOf("title", "original_name", "file_name", "filename")
                .firstNotNullOfOrNull { k -> r.optString(k).takeIf { it.isNotBlank() } }?.let { r.put("name", it) }
            if (r.optString("video_duration").isBlank()) listOf("duration", "duracao", "length")
                .firstNotNullOfOrNull { k -> r.opt(k)?.toString()?.takeIf { it.isNotBlank() && it != "null" } }?.let { r.put("video_duration", it) }
            return r
        }
        if (conhecida == null) {
            rotaFalhouEm = System.currentTimeMillis()
            prefs(ctx).edit().putString("doc_falha", log.takeLast(12).joinToString(" | ").take(1500)).apply()
        } else if (log.lastOrNull()?.let { it.contains("HTTP 4") || it.contains("sem vídeo") } == true) {
            // a rota que funcionava deixou de existir (não é só a internet falhando): descobre de novo
            prefs(ctx).edit().remove("rota_ok").apply()
            return resolverDocumento(ctx, id, log)
        }
        return null
    }

    /** Vídeo de um bloco pela rota de navegação do site (/v3/mci/blocks/{bloco}/navigation). */
    private fun pelaNavegacao(ctx: Context, blocoId: String, log: MutableList<String>): JSONObject? {
        if (!UUID_RX.matches(blocoId)) return null
        val txt = try { get(ctx, "$API/v3/mci/blocks/$blocoId/navigation") } catch (e: SemLogin) { throw e } catch (e: Exception) {
            log += "navegação → ${e.message?.take(60)}"; return null
        }
        val bloco = runCatching { JSONObject(txt).optJSONObject("data") }.getOrNull()
        val res = bloco?.optJSONObject("data")?.optJSONObject("resolved") ?: bloco?.optJSONObject("simple_data")?.optJSONObject("resolved")
        if (res == null) { log += "navegação → sem o vídeo (${txt.take(100)})"; return null }
        if (res.optString("type").isBlank()) res.put("type", "video")
        return res
    }

    /** Completa os blocos "videoMyDocuments" de uma resposta com o vídeo de cada documento. */
    private fun completarDocumentos(ctx: Context, json: JSONObject) {
        val subs = json.optJSONObject("data")?.optJSONArray("sub_blocks") ?: return
        for (i in 0 until subs.length()) {
            val sb = subs.optJSONObject(i) ?: continue
            val dados = sb.optJSONObject("data") ?: continue
            if (dados.optJSONObject("resolved") != null || !sb.optString("type").contains("video", true)) continue
            val id = dados.optString("value").takeIf { UUID_RX.matches(it) } ?: continue
            val tentativas = mutableListOf<String>()
            // o site abre o vídeo pela "navegação" do bloco, que já traz o vídeo completo (data.resolved)
            val res = pelaNavegacao(ctx, sb.optString("id"), tentativas) ?: resolverDocumento(ctx, id, tentativas)
            marcarPendente(ctx, id, res == null)
            if (res != null) {
                // o título do bloco (quando o site preenche) vale mais que o nome do arquivo
                dados.optString("title").takeIf { it.isNotBlank() }?.let { res.put("name", it) }
                dados.put("resolved", res)
            } else dados.put("mp_tentativas", tentativas.take(12).joinToString(" | "))
        }
    }

    /** Rotas da API vistas na aba Site (para o diagnóstico). */
    fun rotasVistas(ctx: Context): String {
        val p = prefs(ctx)
        return listOfNotNull(
            p.getString("rota_ok", null)?.let { "rota que funcionou: $it" },
            p.getString("rota_doc_vista", null)?.let { "rota vista no site com o id do vídeo: $it" },
            p.getString("doc_falha", null)?.let { "última tentativa: $it" },
            p.getString("resposta_doc", null)?.let { "resposta do site que cita o vídeo: $it" },
            (p.getString("rotas_api", "") ?: "").ifBlank { "nenhuma rota anotada ainda" }
        ).joinToString("\n")
    }

    /** Parâmetros que o site usa ao pedir os dados de uma seção (ex.: page=1&per_page=30). */
    fun salvarFormatoItem(ctx: Context, query: String?) {
        val q = query ?: ""
        if (prefs(ctx).getString("item_query", null) != q) prefs(ctx).edit().putString("item_query", q).apply()
    }

    /**
     * Endereço de uma página dos dados de uma seção. Usa os parâmetros do site,
     * sem os que prendem a resposta a um bloco específico (load_until_block_id),
     * que faziam o servidor devolver sempre a mesma página.
     */
    private fun urlItem(ctx: Context, itemId: String, pagina: Int?, soVideos: Boolean = true): String {
        val params = LinkedHashMap<String, String>()
        params["page"] = (pagina ?: 1).toString()
        params["order"] = "asc"
        params["per_page"] = "30"
        params["view_mode"] = "complete"
        params["should_load_metadata"] = "true"
        params["video_only"] = soVideos.toString()
        params["text_only"] = "false"
        params["question_only"] = "false"
        params["cast_only"] = "false"
        params["attachment_only"] = "false"
        return "$API/v3/mci/items/$itemId?" + params.entries.joinToString("&") { "${it.key}=${it.value}" }
    }

    /** Cabeçalhos para pedir um endereço do site (API ou arquivo de vídeo). */
    fun cabecalhosPara(ctx: Context, url: String): Map<String, String> {
        val m = LinkedHashMap<String, String>()
        val host = runCatching { URL(url).host }.getOrDefault("")
        if (host.endsWith("estrategia.com")) {
            val site = siteDoPedido(url)
            val p = prefs(ctx)
            // login do site do curso; sem ele ainda, o de outro site (mesma conta do Estratégia)
            val chave = when {
                p.contains(site.chave) -> site.chave
                site == SiteEstrategia.CJ && p.contains("cab_vest") -> "cab_vest"
                else -> "cab"
            }
            runCatching { JSONObject(p.getString(chave, "{}")) }.getOrNull()?.let { o ->
                o.keys().forEach { k -> if (!SiteEstrategia.ehDoNavegador(k)) m[k] = o.optString(k) }
            }
            // de qual site é o pedido: o servidor recusa sem isto (o login em si também vai no cookie da conta)
            val kv = m.keys.firstOrNull { it.equals("x-vertical", true) }
            if (kv == null) m["x-vertical"] = site.vertical
            else if (site == SiteEstrategia.OAB || (site == SiteEstrategia.MIL && chave != site.chave)) m[kv] = site.vertical
            if (site == SiteEstrategia.OAB && m.keys.none { it.equals("x-requester-id", true) }) m["x-requester-id"] = "front-student"
            m["Origin"] = site.url
            m["Referer"] = "${site.url}/"
        } else if (host == "api.estrategiaconcursos.com.br") {
            runCatching { JSONObject(prefs(ctx).getString("cab_ec", "{}")) }.getOrNull()?.let { o ->
                o.keys().forEach { k -> m[k] = o.optString(k) }
            }
            m["Origin"] = "https://www.estrategiaconcursos.com.br"
            m["Referer"] = "https://www.estrategiaconcursos.com.br/"
        }
        if (host.endsWith("qconcursos.com") || host.endsWith("grupoq.io")) return Qc.cabecalhos(ctx, url, prefs(ctx).getString("ua", null))
        if (host.endsWith("grancursosonline.com.br")) {
            // login da API do Gran: o que o site usou na API (jornada do aluno) ou nas páginas do aluno
            val chave = when { host.startsWith("jornada-aluno-api.") -> "cab_gr"; host == "www.grancursosonline.com.br" -> "cab_gr_www"; else -> null }
            val salvos = chave?.let { k -> runCatching { JSONObject(prefs(ctx).getString(k, null) ?: "{}") }.getOrNull() }
                ?.let { o -> o.keys().asSequence().associateWith { o.optString(it) } }.orEmpty()
            return Gran.cabecalhos(ctx, url, prefs(ctx).getString("ua", null), salvos)
        }
        if (host == "ok.ru" || host.endsWith(".ok.ru") || host.endsWith("mycdn.me")) return Ok.cabecalhos(ctx)
        if (Vk.ehHostVideo(host) || host.endsWith("vkvideo.ru")) return Vk.cabecalhos(ctx)
        if (host.endsWith("focusconcursos.com.br") || Focus.ehHostVideo(host)) return Focus.cabecalhos(ctx, url)
        if (Direcao.ehHost(host)) return Direcao.cabecalhos(ctx, url)
        prefs(ctx).getString("ua", null)?.let { m["User-Agent"] = it }
        CookieManager.getInstance().getCookie(url)?.let { m["Cookie"] = it }
        return m
    }

    private fun get(ctx: Context, url: String): String = try { pedir(ctx, url) } catch (e: SemLogin) {
        // OAB: o acesso guardado pode ter vencido com a conta ainda aberta no site: tenta só com a sessão dela
        if (!url.startsWith(API) || siteDoPedido(url) != SiteEstrategia.OAB) throw e
        val r = pedir(ctx, url) { it.equals("authorization", true) }
        usarSoSessaoOab(ctx)
        r
    }

    private fun pedir(ctx: Context, url: String, sem: (String) -> Boolean = { false }): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            cabecalhosPara(ctx, url).forEach { (k, v) -> if (!sem(k)) c.setRequestProperty(k, v) }
            c.setRequestProperty("Accept", "application/json")
            val code = c.responseCode
            if (code == 401 || code == 403) throw SemLogin("O site pediu login de novo (HTTP $code).")
            if (code !in 200..299) {
                val corpo = runCatching { c.errorStream?.use { String(it.readBytes()).take(160) } }.getOrNull()
                throw IOException("HTTP $code${if (corpo.isNullOrBlank()) "" else ": $corpo"}")
            }
            return c.inputStream.use { String(it.readBytes()) }
        } finally {
            c.disconnect()
        }
    }

    // ------------------------------------------------------------ cache

    private fun pasta(ctx: Context, slug: String) = File(File(ctx.filesDir, "cursos"), slug).apply { mkdirs() }
    private fun ler(f: File) = if (f.exists()) runCatching { f.readText() }.getOrNull() else null
    private fun gravar(f: File, t: String) { f.parentFile?.mkdirs(); val tmp = File(f.path + ".tmp"); tmp.writeText(t); tmp.renameTo(f) }

    // ------------------------------------------------------------ índice

    /** Índice do curso: do cache (rápido) ou da internet ([atualizar]). */
    /** Índices já lidos (o arquivo do curso pode ter vários MB): reabrir a tela é instantâneo. */
    private val memIndice = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, IndiceCurso>>()

    /** Idade (ms) do índice salvo no aparelho; null se ainda não há. */
    fun idadeIndice(ctx: Context, slug: String): Long? =
        File(pasta(ctx, slug), "indice.json").takeIf { it.exists() }?.let { System.currentTimeMillis() - it.lastModified() }

    fun indice(ctx: Context, slug: String, atualizar: Boolean): IndiceCurso {
        val arq = File(pasta(ctx, slug), "indice.json")
        if (!atualizar) memIndice[slug]?.let { (t, ind) -> if (arq.lastModified() == t) return ind }
        val ind = when {
            Qc.eh(slug) -> Qc.indice(ctx, slug, atualizar)
            Gran.eh(slug) -> Gran.indice(ctx, slug, atualizar)
            Focus.eh(slug) -> Focus.indice(ctx, slug, atualizar)
            Direcao.eh(slug) -> Direcao.indice(ctx, slug, atualizar)
            PcloudCurso.eh(slug) -> PcloudCurso.indice(ctx, slug, atualizar)
            Terabox.eh(slug) -> Terabox.indice(ctx, slug, atualizar)
            Vk.eh(slug) -> Vk.indice(ctx, slug, atualizar)
            Ok.eh(slug) -> Ok.indice(ctx, slug, atualizar)
            YtSite.eh(slug) -> YtSite.indice(ctx, slug, atualizar)
            EcPacote.eh(slug) -> EcPacote.indice(ctx, slug, atualizar)
            ehConcursos(slug) -> indiceEc(ctx, slug, atualizar)
            else -> indiceCj(ctx, slug, atualizar)
        }
        memIndice[slug] = arq.lastModified() to ind
        return ind
    }

    private fun indiceCj(ctx: Context, slug: String, atualizar: Boolean): IndiceCurso = comCurso(slug) { lerIndiceCj(ctx, slug, atualizar) }

    /** O que a última leitura da lista do OAB encontrou, de cada jeito (para o relatório). */
    @Volatile private var leituraOab = ""

    /**
     * Lista de capítulos do OAB. O site abre o curso só com a sessão da conta; o acesso guardado pode enxergar menos.
     * Veio capítulo sem nenhuma aula? Lê também só com a sessão e fica com a lista mais completa.
     */
    private fun tocOab(ctx: Context, slug: String): String {
        val url = "$API/v3/mci/courses/slug/$slug/cached-toc"
        val a = get(ctx, url)
        val na = ListaOab.contar(a)
        leituraOab = "acesso guardado: $na"
        if (na.vazios == 0 || cabecalhosPara(ctx, url).keys.none { it.equals("authorization", true) }) return a
        val b = try { pedir(ctx, url) { it.equals("authorization", true) } } catch (e: Exception) {
            leituraOab += " · só a sessão da conta: ${Registro.semSegredos(e.message ?: e.javaClass.simpleName)}"; return a
        }
        val nb = ListaOab.contar(b)
        leituraOab += " · só a sessão da conta: $nb"
        if (nb.secoes <= na.secoes) return a
        usarSoSessaoOab(ctx)   // os vídeos também passam a ser lidos com o acesso que enxerga mais
        return b
    }

    private fun usarSoSessaoOab(ctx: Context) = prefs(ctx).edit().putString(SiteEstrategia.OAB.chave,
        JSONObject().put("x-vertical", SiteEstrategia.OAB.vertical).put("x-requester-id", "front-student").toString()).apply()

    private fun lerIndiceCj(ctx: Context, slug: String, atualizar: Boolean): IndiceCurso {
        val fToc = File(pasta(ctx, slug), "indice.json")
        val fEst = File(pasta(ctx, slug), "estimativas.json")
        var toc = if (atualizar) null else ler(fToc)
        if (toc == null) {
            toc = if (ehOab(slug)) tocOab(ctx, slug) else get(ctx, "$API/v3/mci/courses/slug/$slug/cached-toc")
            gravar(fToc, toc)
        }
        if (ehOab(slug)) anotarIdsOab(ctx, toc) else if (ehMil(slug)) anotarIdsMil(ctx, toc) else if (ehVest(slug)) anotarIdsVest(ctx, toc)
        val raiz = JSONObject(toc).optJSONObject("data") ?: throw IOException("Índice do curso em formato inesperado.")
        val id = raiz.optString("id")
        var est = if (atualizar) null else ler(fEst)
        if (est == null && id.isNotBlank()) {
            est = runCatching { get(ctx, "$API/v3/mci/courses/$id/estimate_durations") }.getOrNull()
            est?.let { gravar(fEst, it) }
        }
        val estimativas = runCatching { JSONObject(est ?: "{}").optJSONObject("data")?.optJSONObject("chapters") }.getOrNull()

        val caps = raiz.optJSONArray("chapters") ?: JSONArray()
        val lista = (0 until caps.length()).map { i ->
            val c = caps.getJSONObject(i)
            val chapterId = c.optString("chapter_id").ifBlank { c.optString("id") }
            val its = c.optJSONArray("items") ?: JSONArray()
            val itens = mutableListOf<Pair<String, String>>()
            val comVideo = HashSet<String>()
            val tipos = HashMap<String, String>()
            for (j in 0 until its.length()) {
                val it = its.getJSONObject(j)
                val itemId = it.optString("item_id").ifBlank { it.optString("id") }
                itens += itemId to it.optString("title").ifBlank { it.optString("name") }.trim()
                val cont = it.optJSONObject("block_type_count")
                tipos[itemId] = cont?.toString() ?: "-"
                // sem a contagem por tipo, considera que pode ter vídeo
                if (cont == null || cont.keys().asSequence().any { k -> k.contains("video", true) && cont.optInt(k) > 0 }) comVideo += itemId
            }
            val seg = estimativas?.optJSONObject(chapterId)?.optJSONObject("complete")?.optInt("video_estimate_seconds") ?: 0
            CapituloCurso(chapterId, c.optString("name").trim(), c.optInt("order_index", i), itens, comVideo, tipos, seg)
        }.sortedBy { it.ordem }
        val nome = raiz.optString("name").trim()
        registrarCurso(ctx, slug, nome)
        return IndiceCurso(slug, id, nome, lista)
    }

    // ------------------------------------------------------------ Estratégia Concursos
    // Curso → aulas (viram os "capítulos") → vídeos. Os links dos vídeos vêm assinados
    // e vencem: por isso os dados de uma aula são renovados depois de um tempo.

    private fun indiceEc(ctx: Context, slug: String, atualizar: Boolean): IndiceCurso {
        val f = File(pasta(ctx, slug), "indice.json")
        var txt = if (atualizar) null else ler(f)
        if (txt == null) {
            txt = get(ctx, "$EC_API/api/aluno/curso/${idEc(slug)}")
            gravar(f, txt)
        }
        val d = JSONObject(txt).optJSONObject("data") ?: throw IOException("Curso em formato inesperado.")
        val aulas = d.optJSONArray("aulas") ?: JSONArray()
        val caps = (0 until aulas.length()).mapNotNull { i ->
            val a = aulas.optJSONObject(i) ?: return@mapNotNull null
            val id = a.opt("id")?.toString()?.takeIf { it.isNotBlank() && it != "null" } ?: return@mapNotNull null
            val nomeOriginal = a.optString("nome").trim()
            val nomeAula = nomeOriginal.replace(Regex("\\s*\\(Prof[^)]*\\)\\s*", RegexOption.IGNORE_CASE), " ").trim()
            val assunto = a.optString("conteudo").trim().removeSuffix(".").let { if (it == "null") "" else it }
            val desc = (if (!a.optBoolean("is_disponivel", true)) "Ainda não liberada · " else "") + assunto
            CapituloCurso(id, nomeAula.ifBlank { "Aula ${i + 1}" }, i, listOf(id to nomeOriginal.ifBlank { "Vídeos" }),
                setOf(id), emptyMap(), 0, desc)
        }
        val nome = d.optString("nome").trim()
        registrarCurso(ctx, slug, nome)
        return IndiceCurso(slug, idEc(slug), nome, caps)
    }

    private fun baixarAulaEc(ctx: Context, aulaId: String) = get(ctx, "$EC_API/api/aluno/aula/$aulaId")

    private fun coletarMp4(x: Any?, saida: MutableList<String>) {
        when (x) {
            is JSONObject -> x.keys().forEach { k -> coletarMp4(x.opt(k), saida) }
            is JSONArray -> for (i in 0 until x.length()) coletarMp4(x.opt(i), saida)
            is String -> if (ehMp4(x)) saida += x
        }
    }

    private fun qualidadeUrl(u: String) = Regex("[_/-](\\d{3,4})p[._/]").find(u.substringBefore('?'))?.groupValues?.get(1)?.toIntOrNull() ?: 0

    /** Primeira lista de objetos que citam .mp4 (se "videos" não estiver onde se espera). */
    private fun acharListaDeVideos(x: Any?): JSONArray? {
        when (x) {
            is JSONArray -> {
                val temMp4 = (0 until x.length()).any { i -> x.optJSONObject(i)?.let { o -> mutableListOf<String>().also { coletarMp4(o, it) }.isNotEmpty() } == true }
                if (temMp4) return x
                for (i in 0 until x.length()) acharListaDeVideos(x.opt(i))?.let { return it }
            }
            is JSONObject -> x.keys().forEach { k -> acharListaDeVideos(x.opt(k))?.let { return it } }
        }
        return null
    }

    private fun duracaoEc(v: JSONObject): Int {
        for (k in v.keys()) {
            val kl = k.lowercase()
            if (!(kl.contains("dura") || kl.contains("tempo") || kl == "length" || kl.contains("segundos") || kl.contains("seconds"))) continue
            val x = v.opt(k)
            val s = x?.toString().orEmpty()
            if (s.contains(':')) return hms(s)
            val n = s.toDoubleOrNull()?.toInt() ?: continue
            if (n > 0) return if (kl.contains("min")) n * 60 else n
        }
        return 0
    }

    private fun nomeEc(v: JSONObject, ordem: Int) = listOf("titulo", "nome", "title", "name", "assunto", "descricao")
        .firstNotNullOfOrNull { k -> v.optString(k).trim().takeIf { it.isNotBlank() && it != "null" && !it.startsWith("http") } }
        ?: "Vídeo ${ordem + 1}"

    private fun listaEc(json: String): JSONArray {
        val o = JSONObject(json)
        val d = o.optJSONObject("data") ?: o
        return d.optJSONArray("videos")?.takeIf { it.length() > 0 } ?: acharListaDeVideos(d) ?: JSONArray()
    }

    private fun videosEc(json: String): Pair<String, List<VideoAula>> {
        val d = JSONObject(json).let { it.optJSONObject("data") ?: it }
        val arr = listaEc(json)
        val r = mutableListOf<VideoAula>()
        val vistos = HashSet<String>()
        for (i in 0 until arr.length()) {
            val v = arr.optJSONObject(i) ?: continue
            val urls = mutableListOf<String>(); coletarMp4(v, urls)
            val melhor = urls.maxByOrNull { qualidadeUrl(it) } ?: continue
            val bruto = v.opt("id")?.toString()?.takeIf { it.isNotBlank() && it != "null" }
                ?: Regex("/video/(\\d+)/").find(melhor)?.groupValues?.get(1) ?: melhor.substringBefore('?')
            val id = "ec-$bruto"
            if (!vistos.add(id)) continue
            val legenda = mutableListOf<String>().also { l ->
                fun busca(x: Any?) { when (x) {
                    is JSONObject -> x.keys().forEach { k -> busca(x.opt(k)) }
                    is JSONArray -> for (j in 0 until x.length()) busca(x.opt(j))
                    is String -> if (x.startsWith("http") && Regex("\\.(vtt|srt)$", RegexOption.IGNORE_CASE).containsMatchIn(x.substringBefore('?'))) l += x
                } }
                busca(v)
            }.firstOrNull()
            val comAltura = urls.filter { qualidadeUrl(it) > 0 }
            // econômica: a melhor até 480p (ou a menor); economia máxima: a menor de todas
            val menor = comAltura.minByOrNull { qualidadeUrl(it) }?.takeIf { it != melhor }
            val eco = comAltura.filter { qualidadeUrl(it) <= 480 }.maxByOrNull { qualidadeUrl(it) }?.takeIf { it != melhor } ?: menor
            r += VideoAula(id, nomeEc(v, r.size), melhor, duracaoEc(v), 0L, legenda, eco, menor)
        }
        return d.optString("nome").trim() to r
    }

    private fun descreverEc(json: String): String = runCatching {
        val arr = listaEc(json)
        val linhas = (0 until arr.length()).map { i ->
            val v = arr.optJSONObject(i) ?: return@map "     #$i ?"
            val urls = mutableListOf<String>(); coletarMp4(v, urls)
            "     #$i id=${v.opt("id")} \"${nomeEc(v, i).take(50)}\" ${duracaoEc(v)}s · ${urls.size} mp4 (${urls.map { qualidadeUrl(it) }.distinct().joinToString("/")}p)" +
                if (i == 0) "\n       chaves: ${v.keys().asSequence().joinToString(",")}" else ""
        }
        "vídeos na aula: ${arr.length()}\n" + linhas.joinToString("\n")
    }.getOrElse { "não é JSON: ${json.take(80)}" }

    // Duração: o Concursos não informa nos dados da aula; é lida do cabeçalho do
    // próprio arquivo (poucos KB) e guardada, para não ler de novo.

    private fun u32(b: ByteArray, i: Int): Long =
        ((b[i].toLong() and 0xff) shl 24) or ((b[i + 1].toLong() and 0xff) shl 16) or ((b[i + 2].toLong() and 0xff) shl 8) or (b[i + 3].toLong() and 0xff)

    private fun duracaoMvhd(b: ByteArray): Int {
        val alvo = "mvhd".toByteArray()
        var i = 0
        while (i + 4 <= b.size) {
            if (b[i] == alvo[0] && b[i + 1] == alvo[1] && b[i + 2] == alvo[2] && b[i + 3] == alvo[3]) {
                val p = i + 4
                if (p + 32 > b.size) return 0
                val v1 = b[p].toInt() == 1
                val escala = if (v1) u32(b, p + 20) else u32(b, p + 12)
                val dur = if (v1) (u32(b, p + 24) shl 32) or u32(b, p + 28) else u32(b, p + 16)
                return if (escala > 0) (dur / escala).toInt() else 0
            }
            i++
        }
        return 0
    }

    private fun faixa(url: String, de: Long, ate: Long): Pair<ByteArray, Long> {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 10_000; c.readTimeout = 15_000
            c.setRequestProperty("Range", "bytes=$de-$ate")
            val total = c.getHeaderField("Content-Range")?.substringAfter('/')?.toLongOrNull() ?: -1L
            val b = c.inputStream.use { it.readBytes() }
            return b to total
        } finally { c.disconnect() }
    }

    /** Duração (s) lida do cabeçalho do .mp4: começo do arquivo e, se preciso, o fim. */
    private fun duracaoDoArquivo(ctx: Context, link: String): Int = runCatching {
        val url = when {
            link.contains("/materiais/sign/") -> enderecoFinal(ctx, link)
            Gran.ehPseudo(link) -> Gran.resolver(ctx, link)
            Direcao.ehPseudo(link) -> Direcao.resolver(ctx, link)
            PcloudCurso.ehPseudo(link) -> PcloudCurso.resolver(ctx, link)
            else -> link
        }
        val (ini, total) = faixa(url, 0, 64 * 1024 - 1)
        duracaoMvhd(ini).takeIf { it > 0 }
            ?: if (total > 64 * 1024) duracaoMvhd(faixa(url, (total - 1024 * 1024).coerceAtLeast(0), total - 1).first) else 0
    }.getOrDefault(0)

    /** Aplica as durações já descobertas (sem internet). */
    private fun duracoesSalvas(ctx: Context, slug: String, videos: List<VideoAula>): List<VideoAula> {
        val salvas = runCatching { JSONObject(ler(File(pasta(ctx, slug), "duracoes.json")) ?: "{}") }.getOrElse { JSONObject() }
        return videos.map { v ->
            if (v.duracao > 0) return@map v
            val d = salvas.optInt(v.id).takeIf { it > 0 } ?: (Progresso.de(ctx, v.id).duracao / 1000).toInt()
            if (d > 0) v.copy(duracao = d) else v
        }
    }

    /**
     * Descobre as durações que faltam (em segundo plano, depois que a lista já
     * apareceu). Devolve as seções atualizadas, ou null se nada mudou.
     */
    fun completarDuracoesDoCapitulo(ctx: Context, slug: String, secoes: List<Secao>): List<Secao>? {
        if (YtSite.eh(slug) || Terabox.eh(slug)) return null   // a duração vem da página / do player
        if (secoes.none { s -> s.videos.any { it.duracao == 0 } }) return null
        val novas = secoes.map { s -> s.copy(videos = completarDuracoes(ctx, slug, s.videos)) }
        return novas.takeIf { it != secoes }
    }

    /** Completa as durações que faltam (lendo os arquivos em paralelo) e guarda. */
    private fun completarDuracoes(ctx: Context, slug: String, videos: List<VideoAula>): List<VideoAula> {
        val f = File(pasta(ctx, slug), "duracoes.json")
        val salvas = synchronized(this) { runCatching { JSONObject(ler(f) ?: "{}") }.getOrElse { JSONObject() } }
        val faltam = videos.filter { it.duracao == 0 && salvas.optInt(it.id) == 0 }
        if (faltam.isNotEmpty()) {
            val pool = Executors.newFixedThreadPool(6)
            try {
                val lidas = pool.invokeAll(faltam.map { v -> Callable { v.id to comCurso(slug) { duracaoDoArquivo(ctx, (v.economica?.takeIf(::ehMp4)) ?: v.url) } } }, 60, TimeUnit.SECONDS)
                    .mapNotNull { runCatching { it.get() }.getOrNull() }
                synchronized(this) {
                    val atual = runCatching { JSONObject(ler(f) ?: "{}") }.getOrElse { JSONObject() }
                    lidas.forEach { (id, d) -> if (d > 0) { atual.put(id, d); salvas.put(id, d) } }
                    gravar(f, atual.toString())
                }
            } finally { pool.shutdownNow() }
        }
        return videos.map { v -> if (v.duracao == 0 && salvas.optInt(v.id) > 0) v.copy(duracao = salvas.optInt(v.id)) else v }
    }

    /** Links já renovados (o link assinado do Concursos vence depois de um tempo). */
    private val renovados = java.util.concurrent.ConcurrentHashMap<String, String>()

    private fun venceu(u: String): Boolean {
        val exp = Regex("[?&]Expires=(\\d+)").find(u)?.groupValues?.get(1)?.toLongOrNull() ?: return false
        return exp * 1000 < System.currentTimeMillis() + 120_000
    }

    /**
     * Endereço válido de um vídeo do Concursos: se o link venceu, busca a aula de novo
     * e usa o link novo do mesmo vídeo, na mesma qualidade.
     */
    fun urlFresca(ctx: Context, url: String): String = renovarLink(ctx, PlaylistAtual.slug, PlaylistAtual.chapterId, url)

    /** Link válido de um vídeo do Concursos da aula [aula] (busca a aula de novo se o link venceu). */
    fun renovarLink(ctx: Context, slug: String, aula: String, url: String): String {
        if (!url.contains("cdn.estrategiaconcursos.com.br") || !venceu(url)) return url
        val chave = url.substringBefore('?')
        renovados[chave]?.takeIf { !venceu(it) }?.let { return it }
        if (!ehConcursos(slug) || aula.isBlank()) return url
        val txt = baixarAulaEc(ctx, aula)
        gravar(File(File(pasta(ctx, slug), "itens2"), "$aula.json"), txt)
        val todos = mutableListOf<String>(); coletarMp4(JSONObject(txt), todos)
        todos.forEach { u -> renovados[u.substringBefore('?')] = u }
        return renovados[chave] ?: url
    }

    // ------------------------------------------------------------ vídeos

    /** "hh:mm:ss", "mm:ss" ou segundos, aceitando fração ("00:07:42.63" = 462 s). */
    internal fun hms(s: String?): Int {
        val p = (s ?: "").trim().split(':').map { it.trim().replace(',', '.').toDoubleOrNull() }
        if (p.isEmpty() || p.any { it == null }) return 0
        val v = p.map { it!! }
        return when (v.size) {
            3 -> (v[0] * 3600 + v[1] * 60 + v[2]).toInt()
            2 -> (v[0] * 60 + v[1]).toInt()
            1 -> v[0].toInt()
            else -> 0
        }
    }

    fun ehMp4(u: String?) = u != null && u.startsWith("http") && u.substringBefore('#').substringBefore('?').lowercase().endsWith(".mp4")

    /**
     * Marca de vídeo em partes (HLS) num link que não termina em ".m3u8" — ex.: o link assinado
     * do site ("materiais/sign/…") que o site informa no campo "m3u8". Vai depois do "#", então
     * nunca é enviada ao servidor; serve só para o app saber o formato.
     */
    const val MARCA_HLS = "#mp-hls"

    fun ehHls(u: String?) = u != null && u.startsWith("http") &&
        (u.endsWith(MARCA_HLS) || u.substringBefore('#').substringBefore('?').lowercase().endsWith(".m3u8"))

    fun marcarHls(u: String) = if (ehHls(u) || u.contains('#')) u else u + MARCA_HLS

    private fun ehAssinado(u: String) = u.startsWith("http") && u.contains("/materiais/sign/")

    /** Avalia um bloco: o vídeo (se houver) e o motivo, para o diagnóstico. */
    internal fun avaliar(sb: JSONObject, ordem: Int): Pair<VideoAula?, String> {
        val res = sb.optJSONObject("data")?.optJSONObject("resolved")
            ?: sb.optJSONObject("simple_data")?.optJSONObject("resolved")
        val tipo = sb.optString("type") + "/" + (res?.optString("type")?.ifBlank { "-" } ?: "sem resolved")
        if (sb.has("is_active") && !sb.optBoolean("is_active", true)) return null to "$tipo inativo"
        if (res == null) {
            if (!sb.optString("type").contains("video", true)) return null to tipo
            // formato novo de vídeo (ex.: "videoMyDocuments"): procura o vídeo em qualquer campo do bloco
            procurarVideo(sb, ordem)?.let { v -> return v to "$tipo → achado em outro campo \"${v.nome.take(40)}\"" }
            val chaves = sb.keys().asSequence().joinToString(",")
            sb.optJSONObject("data")?.optString("mp_tentativas")?.takeIf { it.isNotBlank() }?.let { t ->
                return null to "$tipo · documento ${sb.optJSONObject("data")?.optString("value")} · não achei o vídeo: $t"
            }
            val dados = Registro.semSegredos((sb.optJSONObject("data") ?: sb.optJSONObject("simple_data"))?.toString()?.take(600) ?: "-")
            return null to "$tipo · chaves=$chaves · data=$dados"
        }
        if (res.optString("type") != "video" && !sb.optString("type").contains("video", true)) return null to tipo
        val rs = res.optJSONObject("resolutions")
        val chaves = rs?.keys()?.asSequence()?.toList().orEmpty()
        // cada qualidade pelo NOME do campo ("720p", "480p"… = arquivo; "m3u8"/"hls" = em partes),
        // não só pelo fim do endereço: no link assinado do site ("materiais/sign/…") o endereço
        // pode não terminar em .mp4/.m3u8 — antes, nesse caso, sobrava só a qualidade máxima.
        fun chaveHls(k: String) = k.contains("m3u8", true) || k.contains("hls", true)
        val hlsCru = chaves.firstOrNull { k -> chaveHls(k) && rs!!.optString(k).startsWith("http") }?.let { rs!!.optString(it) }
        val porAltura = rs?.let { r ->
            chaves.mapNotNull { k ->
                val u = r.optString(k)
                val h = Regex("(\\d{3,4})").find(k)?.value?.toIntOrNull() ?: 0
                if (h > 0 && !chaveHls(k) && !ehHls(u) && (ehMp4(u) || ehAssinado(u))) h to u else null
            }
        }.orEmpty()
        val dados = res.optString("data")
        val dadosArquivo = dados.takeIf { ehMp4(it) || (ehAssinado(it) && !ehHls(it) && it != hlsCru) }
        // a maior pelo nome do campo vem antes do "data" (que às vezes é uma versão menor do vídeo)
        val mp4 = porAltura.maxByOrNull { it.first }?.second ?: dados.takeIf(::ehMp4) ?: dadosArquivo
        val hls = dados.takeIf(::ehHls) ?: chaves.firstNotNullOfOrNull { k -> rs?.optString(k)?.takeIf(::ehHls) } ?: hlsCru?.let(::marcarHls)
        val url = mp4 ?: hls
        val nome = res.optString("name").trim()
        if (url == null) {
            return null to "$tipo \"${nome.take(40)}\" sem endereço (data=${dados.substringBefore('?').takeLast(12).ifBlank { "vazio" }} res=$chaves)"
        }
        // econômica: a melhor até 480p; economia máxima: a menor de todas
        val ecoMp4 = porAltura.filter { it.first <= 480 }.maxByOrNull { it.first }?.second
        val minMp4 = porAltura.minByOrNull { it.first }?.second
        return VideoAula(
            id = res.optString("id").ifBlank { url.substringBefore('?') },
            nome = nome.ifBlank { "Vídeo ${ordem + 1}" },
            url = url,
            duracao = hms(res.optString("video_duration")),
            tamanho = res.optLong("file_size"),
            legenda = res.optString("captions").takeIf { it.startsWith("http") },
            economica = (ecoMp4 ?: hls)?.takeIf { it != url },
            minima = (minMp4?.takeIf { it != url } ?: hls)?.takeIf { it != url },
            // para a máxima conferir tocando qual entrega a imagem maior (os rótulos do site nem sempre batem)
            fontes = (porAltura.sortedByDescending { it.first }.map { "${it.first}p" to it.second } +
                listOfNotNull(dadosArquivo?.let { "data" to it }, hls?.let { "em partes" to it }))
                .distinctBy { it.second.removeSuffix(MARCA_HLS) }
        ) to "$tipo \"${nome.take(40)}\" ${res.optString("video_duration")} ${if (mp4 != null) "mp4" else "hls"} · qualidades: " +
            (porAltura.map { it.first }.distinct().sortedDescending().map { "${it}p" } + listOfNotNull(hls?.let { "em partes (HLS)" })).joinToString().ifBlank { "só uma" }
    }

    /**
     * Vídeo num bloco fora do formato conhecido: varre todos os campos atrás de um
     * endereço de vídeo (mp4, m3u8 ou o link assinado do site), da duração e do nome.
     */
    private fun procurarVideo(sb: JSONObject, ordem: Int): VideoAula? {
        val campos = mutableListOf<Pair<String, Any?>>()   // (nome do campo, valor)
        fun andar(x: Any?, chave: String, prof: Int) {
            if (prof > 8 || campos.size > 400) return
            when (x) {
                is JSONObject -> x.keys().forEach { k -> andar(x.opt(k), k, prof + 1) }
                is JSONArray -> for (i in 0 until x.length()) andar(x.opt(i), chave, prof + 1)
                else -> campos += chave to x
            }
        }
        andar(sb, "", 0)
        val textos = campos.mapNotNull { (k, v) -> (v as? String)?.let { k.lowercase() to it } }
        fun video(u: String) = ehMp4(u) || ehHls(u) || (u.startsWith("http") && u.contains("/materiais/sign/"))
        val urls = textos.filter { video(it.second) }.map { it.second }.distinct()
        if (urls.isEmpty()) return null
        // prefere o mp4 de maior resolução indicada no nome do campo ou no endereço
        fun altura(u: String) = Regex("(\\d{3,4})p").find(u)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        // campo "m3u8"/"hls" com link assinado (sem .m3u8 no fim): é o vídeo em partes
        val hlsCru = textos.firstOrNull { (k, v) -> (k.contains("m3u8") || k.contains("hls")) && v.startsWith("http") && !ehMp4(v) }?.second
        val url = urls.filter(::ehMp4).maxByOrNull(::altura) ?: urls.firstOrNull { it.contains("/materiais/sign/") && it != hlsCru }
            ?: urls.first()
        val duracao = campos.firstNotNullOfOrNull { (k, v) ->
            if (!k.contains("duration", true) && !k.contains("duracao", true)) null
            else when (v) { is Number -> v.toInt().takeIf { it > 0 }; is String -> hms(v).takeIf { it > 0 }; else -> null }
        } ?: 0
        val nome = listOf("name", "title", "original_name", "file_name", "filename").firstNotNullOfOrNull { n ->
            textos.firstOrNull { it.first == n && it.second.isNotBlank() && !it.second.startsWith("http") }?.second?.trim()
        }.orEmpty()
        val hls = urls.firstOrNull(::ehHls) ?: hlsCru?.takeIf { it != url }?.let(::marcarHls)
        return VideoAula(
            id = sb.optString("id").ifBlank { url.substringBefore('?') },
            nome = nome.ifBlank { "Vídeo ${ordem + 1}" },
            url = url,
            duracao = duracao,
            tamanho = campos.firstNotNullOfOrNull { (k, v) -> if (k == "file_size" || k == "size") (v as? Number)?.toLong() else null } ?: 0L,
            legenda = textos.firstOrNull { it.first.contains("caption") && it.second.startsWith("http") }?.second,
            economica = hls?.takeIf { it != url },
            minima = hls?.takeIf { it != url }
        )
    }

    /** Resumo do conteúdo de uma resposta (para o diagnóstico): um bloco por linha. */
    private fun descrever(json: String): String = runCatching {
        val o = JSONObject(json)
        val d = o.optJSONObject("data")
        val subs = d?.optJSONArray("sub_blocks") ?: return@runCatching "sem sub_blocks · chaves=${o.keys().asSequence().joinToString(",")}"
        val linhas = (0 until subs.length()).map { i ->
            val sb = subs.optJSONObject(i) ?: return@map "     #$i ?"
            val (v, motivo) = avaliar(sb, i)
            "     #$i ${if (v != null) "✔" else "·"} $motivo"
        }
        "meta=${o.optJSONObject("meta")}\n" + linhas.joinToString("\n")
    }.getOrElse { "não é JSON: ${json.take(80)}" }

    /** Vídeos de uma resposta /items/{id}, na ordem (sem repetidos). */
    private fun videosDe(json: String): Pair<String, List<VideoAula>> {
        val o = JSONObject(json)
        val d = o.optJSONObject("data") ?: o
        val titulo = d.optString("title").ifBlank { d.optString("name") }.trim()
        val subs = d.optJSONArray("sub_blocks") ?: JSONArray()
        val r = mutableListOf<VideoAula>()
        val vistos = HashSet<String>()
        for (i in 0 until subs.length()) {
            val sb = subs.optJSONObject(i) ?: continue
            val idBloco = sb.optString("id")
            if (idBloco.isNotBlank() && !vistos.add("b:$idBloco")) continue
            val v = avaliar(sb, r.size).first ?: continue
            if (!vistos.add("v:${v.id}") || !vistos.add("u:" + v.url.substringBefore('?'))) continue
            r += v
        }
        return titulo to r
    }

    /** Endereços já liberados pelo site (o link assinado vale por pouco tempo). */
    private val liberados = java.util.concurrent.ConcurrentHashMap<String, Pair<String, Long>>()

    /**
     * Endereço final de um vídeo do site: o link "materiais/sign" pede o login e
     * redireciona para o arquivo; o arquivo em si não aceita o login junto.
     */
    fun enderecoFinal(ctx: Context, url: String): String {
        if (!url.contains("/materiais/sign/")) return url
        liberados[url]?.let { (u, t) -> if (System.currentTimeMillis() - t < 10 * 60_000) return u }
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000; c.readTimeout = 20_000
            c.instanceFollowRedirects = true
            cabecalhosPara(ctx, url).forEach { (k, v) -> c.setRequestProperty(k, v) }
            c.setRequestProperty("Range", "bytes=0-0")
            val code = c.responseCode
            if (code == 401 || code == 403) throw SemLogin("O site recusou o vídeo (HTTP $code). Abra o site para renovar o login.")
            var final = c.url.toString()
            if ((c.contentType ?: "").contains("json")) {
                val txt = c.inputStream.use { String(it.readBytes()) }
                // a resposta pode trazer mais de um link (uma qualidade por link): fica com o maior
                val links = Regex("\"(https?://[^\"]+)\"").findAll(txt).map { it.groupValues[1].replace("\\/", "/") }.distinct().toList()
                fun altura(u: String) = Regex("(?<![0-9])(2160|1440|1080|720|540|480|360|240|144)p?(?![0-9])").findAll(u.substringBefore('?'))
                    .mapNotNull { it.groupValues[1].toIntOrNull() }.maxOrNull() ?: 0
                val escolhido = if (links.size > 1) links.maxByOrNull(::altura)?.takeIf { altura(it) > 0 } ?: links.first() else links.firstOrNull()
                escolhido?.let { final = it }
                if (links.size > 1) Registro.info(ctx, "Estratégia", "link assinado devolveu ${links.size} endereços; escolhido o de " +
                    (altura(final).takeIf { it > 0 }?.let { "${it}p" } ?: "qualidade não informada") + " · " + Registro.semSegredos(txt.take(300)))
            }
            liberados[url] = final to System.currentTimeMillis()
            return final
        } finally {
            c.disconnect()
        }
    }

    /** Tamanho do arquivo em bytes (pede só 1 byte e lê o total); 0 = não deu para saber. */
    fun tamanhoRemoto(ctx: Context, url: String): Long {
        val final = enderecoFinal(ctx, url)
        val c = URL(final).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000; c.readTimeout = 20_000
            c.instanceFollowRedirects = true
            if (final == url) cabecalhosPara(ctx, url).forEach { (k, v) -> c.setRequestProperty(k, v) }
            c.setRequestProperty("Range", "bytes=0-0")
            if (c.responseCode !in 200..299) return 0
            c.getHeaderField("Content-Range")?.substringAfterLast('/')?.toLongOrNull()?.let { return it }
            return c.contentLengthLong.takeIf { c.responseCode == 200 } ?: 0
        } finally { c.disconnect() }
    }

    /** Respostas de um item (com páginas, se houver mais de 30 blocos). */
    private fun baixarItem(ctx: Context, itemId: String): String {
        // primeiro só os vídeos (poucas páginas); se o servidor não filtrar, a seção inteira
        val soVideos = baixarPaginas(ctx, itemId, true)
        val temVideo = soVideos.optJSONObject("data")?.optJSONArray("sub_blocks")?.let { a ->
            (0 until a.length()).any { i -> a.optJSONObject(i)?.optString("type")?.contains("video", true) == true }
        } ?: false
        val r = if (temVideo) soVideos else baixarPaginas(ctx, itemId, false)
        runCatching { completarDocumentos(ctx, r) }.onFailure { if (it is SemLogin) throw it }
        return r.toString()
    }

    /**
     * Dados de uma seção. O site passou a pedir por um endereço novo (/bff/…); o de sempre (/v3/…) continua
     * sendo o primeiro, e o novo só entra se ele deixar de responder.
     */
    private fun lerItem(ctx: Context, url: String): String = try { get(ctx, url) } catch (e: SemLogin) { throw e } catch (e: IOException) {
        if (!Regex("^HTTP (400|404|405|410|5\\d\\d)").containsMatchIn(e.message.orEmpty())) throw e
        val novo = runCatching { get(ctx, url.replace("$API/v3/mci/items/", "$API/bff/mci/items/")) }.getOrNull()
            ?.takeIf { t -> runCatching { JSONObject(t).optJSONObject("data")?.has("sub_blocks") == true }.getOrDefault(false) } ?: throw e
        novo
    }

    /** Junta todas as páginas de uma seção (para quando a página se repete ou acaba). */
    private fun baixarPaginas(ctx: Context, itemId: String, soVideos: Boolean): JSONObject {
        val primeira = JSONObject(lerItem(ctx, urlItem(ctx, itemId, 1, soVideos)))
        val meta = primeira.optJSONObject("meta")
        val total = meta?.optInt("total") ?: 0
        val porPagina = meta?.optInt("per_page")?.takeIf { it > 0 } ?: 30
        val dados = primeira.optJSONObject("data") ?: return primeira
        val subs = dados.optJSONArray("sub_blocks") ?: JSONArray().also { dados.put("sub_blocks", it) }
        fun chave(b: Any?): String = (b as? JSONObject)?.let { o ->
            o.optString("id").ifBlank { o.optJSONObject("data")?.optJSONObject("resolved")?.optString("id").orEmpty() }
                .ifBlank { o.toString().hashCode().toString() }
        } ?: b.toString()
        val vistos = HashSet<String>().apply { for (i in 0 until subs.length()) add(chave(subs.opt(i))) }
        val paginas = ((total + porPagina - 1) / porPagina).coerceIn(1, 60)
        for (pagina in 2..paginas) {
            val prox = JSONObject(lerItem(ctx, urlItem(ctx, itemId, pagina, soVideos)))
            val mais = prox.optJSONObject("data")?.optJSONArray("sub_blocks") ?: break
            if (mais.length() == 0) break
            var novos = 0
            for (i in 0 until mais.length()) if (vistos.add(chave(mais.opt(i)))) { subs.put(mais.get(i)); novos++ }
            if (novos == 0) break   // o servidor repetiu a mesma página: acabou
        }
        meta?.put("paginas_lidas", paginas)
        return primeira
    }

    // ------------------------------------------------------------ investigação dos nomes

    private fun textos(x: Any?, saida: MutableList<String>, limite: Int = 40) {
        if (saida.size >= limite) return
        when (x) {
            is JSONObject -> {
                x.optString("text").takeIf { it.isNotBlank() }?.let { saida += it }
                x.keys().forEach { k -> if (k != "text") textos(x.opt(k), saida, limite) }
            }
            is JSONArray -> for (i in 0 until x.length()) textos(x.opt(i), saida, limite)
            is String -> if (x.contains('<') && x.contains('>')) {
                Regex("<[^>]+>").replace(x, " ").replace(Regex("\\s+"), " ").trim().takeIf { it.isNotBlank() }?.let { saida += it }
            }
        }
    }

    /** Títulos (heading) dentro de um bloco de texto: tiptap (JSON) ou HTML. */
    private fun titulosDe(x: Any?, saida: MutableList<String>) {
        when (x) {
            is JSONObject -> {
                if (x.optString("type").contains("heading", true)) {
                    val t = mutableListOf<String>(); textos(x.optJSONArray("content"), t)
                    if (t.isNotEmpty()) saida += "H${x.optJSONObject("attrs")?.optInt("level") ?: "?"}: " + t.joinToString(" ")
                }
                x.keys().forEach { k -> titulosDe(x.opt(k), saida) }
            }
            is JSONArray -> for (i in 0 until x.length()) titulosDe(x.opt(i), saida)
            is String -> Regex("<h([1-6])[^>]*>(.*?)</h\\1>", RegexOption.DOT_MATCHES_ALL).findAll(x).forEach { m ->
                saida += "H${m.groupValues[1]}: " + Regex("<[^>]+>").replace(m.groupValues[2], "").trim()
            }
        }
    }

    /**
     * Relatório para descobrir como o site chama cada vídeo: campos do bloco,
     * títulos e texto que aparecem antes dele, e a navegação do site.
     */
    fun investigarNomes(ctx: Context, cap: CapituloCurso, progresso: (String) -> Unit): String {
        val r = StringBuilder("INVESTIGAÇÃO DOS NOMES DOS VÍDEOS\nCapítulo: ${cap.nome} (${cap.chapterId})\n")
        val alvo = cap.itens.filter { it.first in cap.itensComVideo }.take(3)
        var navegacaoFeita = false
        var estruturaFeita = false
        alvo.forEachIndexed { n, (itemId, titulo) ->
            progresso("Seção ${n + 1} de ${alvo.size}…")
            r.append("\n═══ ${titulo.trim()} [$itemId] ═══\n")
            val o = runCatching { baixarPaginas(ctx, itemId, false) }.getOrElse { e -> r.append("ERRO: ${e.message}\n"); return@forEachIndexed }
            val d = o.optJSONObject("data")
            r.append("item: title=\"${d?.optString("title")}\" name=\"${d?.optString("name")}\" · meta=${o.optJSONObject("meta")}\n")
            val subs = d?.optJSONArray("sub_blocks") ?: JSONArray()
            var ultTitulos = listOf<String>()
            var ultTexto = ""
            for (i in 0 until subs.length()) {
                val sb = subs.optJSONObject(i) ?: continue
                val tipo = sb.optString("type")
                if (!estruturaFeita && tipo == "tiptap") {
                    estruturaFeita = true
                    r.append("── estrutura de um bloco de texto (#$i) ──\n")
                    r.append("chaves: ${sb.keys().asSequence().joinToString(",")}\n")
                    r.append("data: ${sb.optJSONObject("data")?.toString()?.take(700)}\n")
                    r.append("sub_block_content: ${sb.optString("sub_block_content").take(300)}\n")
                }
                if (!tipo.contains("video", true)) {
                    val tt = mutableListOf<String>(); titulosDe(sb, tt)
                    if (tt.isNotEmpty()) ultTitulos = tt.takeLast(3)
                    val tx = mutableListOf<String>(); textos(sb.optJSONObject("data") ?: sb.optJSONObject("simple_data"), tx, 6)
                    tx.joinToString(" ").trim().takeIf { it.isNotBlank() }?.let { ultTexto = it }
                    continue
                }
                val res = sb.optJSONObject("data")?.optJSONObject("resolved")
                r.append("\n▶ #$i bloco=${sb.optString("id")}\n")
                r.append("   name=\"${res?.optString("name")}\" · original=\"${res?.optString("original_name")}\" · ${res?.optString("video_duration")}\n")
                r.append("   data.title=\"${sb.optJSONObject("data")?.optString("title")}\" · simple.title=\"${sb.optJSONObject("simple_data")?.optString("title")}\" · sub_block_content=\"${sb.optString("sub_block_content").take(120)}\"\n")
                r.append("   títulos antes: ${ultTitulos.joinToString("  |  ").ifBlank { "nenhum" }}\n")
                r.append("   texto antes: \"${ultTexto.takeLast(160)}\"\n")
                val outros = sb.keys().asSequence().filter { k -> k.contains("title", true) || k.contains("name", true) || k.contains("label", true) }
                    .map { k -> "$k=${sb.opt(k)}" }.toList()
                if (outros.isNotEmpty()) r.append("   outros campos: ${outros.joinToString(" · ").take(300)}\n")
                if (!navegacaoFeita) {
                    navegacaoFeita = true
                    val nav = runCatching { get(ctx, "$API/v3/mci/blocks/${sb.optString("id")}/navigation") }.getOrElse { e -> "ERRO: ${e.message}" }
                    r.append("   navegação do site: ${nav.take(2500)}\n")
                }
            }
        }
        return r.toString()
    }

    private fun siteDoSlug(slug: String) = if (ehOab(slug)) SiteEstrategia.OAB else if (ehMil(slug)) SiteEstrategia.MIL else if (ehVest(slug)) SiteEstrategia.VEST else SiteEstrategia.CJ

    /**
     * "Investigar o curso" nos sites LDI do Estratégia: lê o índice e uma aula direto do servidor, do jeito
     * que as playlists leem, e conta o que deu certo. Devolve o texto e as respostas (para o esboço).
     */
    fun testarLdi(ctx: Context, slug: String, itemId: String?): Pair<String, List<Pair<String, String>>> {
        val sb = StringBuilder(); val respostas = ArrayList<Pair<String, String>>()
        fun l(t: String) { sb.append(t).append('\n') }
        val site = siteDoSlug(slug)
        val cab = comCurso(slug) { cabecalhosPara(ctx, API) }
        l("Site: ${site.url.removePrefix("https://")} · curso: $slug")
        l("Login próprio deste site: ${if (prefs(ctx).contains(site.chave)) "sim" else "não (usando o de outro site do Estratégia)"}")
        l("Cabeçalhos: ${cab.keys.joinToString()} · x-vertical: ${cab.entries.firstOrNull { it.key.equals("x-vertical", true) }?.value ?: "nenhum"}")
        l("Conta aberta no site (sessão): ${if (CookieManager.getInstance().getCookie(API).orEmpty().contains("__Secure-SID=")) "sim" else "não — entre na conta pela aba Site"}")
        val ind = try { indice(ctx, slug, atualizar = true) } catch (e: Throwable) {
            l("❌ Lista de capítulos: ${e.message ?: e.javaClass.simpleName}"); return sb.toString() to respostas
        }
        ler(File(pasta(ctx, slug), "indice.json"))?.let { respostas += "$API/v3/mci/courses/slug/$slug/cached-toc" to it }
        l("✅ Lista de capítulos: \"${ind.nome}\" · ${ind.capitulos.size} capítulos · ${ind.capitulos.sumOf { it.itensComVideo.size }} seções com vídeo")
        val aberto = ind.capitulos.firstOrNull { c -> itemId != null && c.itens.any { it.first == itemId } }
        if (ehOab(slug)) l("   Lida de cada jeito — $leituraOab")
        val semAula = ind.capitulos.filter { it.itens.isEmpty() }
        if (semAula.isNotEmpty()) l("⚠️ ${semAula.size} de ${ind.capitulos.size} capítulos vieram do site só com o nome, sem nenhuma aula: ${semAula.joinToString { "\"${it.nome}\"" }.take(700)}")
        val soTexto = ind.capitulos.filter { it.itens.isNotEmpty() && it.itensComVideo.isEmpty() }
        if (soTexto.isNotEmpty()) l("   só texto, não aparecem nas Playlists: ${soTexto.joinToString { "\"${it.nome}\"" }.take(300)}")
        if (aberto != null && aberto.itensComVideo.isEmpty()) l("ℹ️ O capítulo aberto (\"${aberto.nome}\") não tem vídeo no site; testei outro.")
        val cap = aberto?.takeIf { it.itensComVideo.isNotEmpty() }
            ?: ind.capitulos.firstOrNull { it.itensComVideo.isNotEmpty() } ?: ind.capitulos.firstOrNull()
        if (cap == null) { l("❌ O curso não tem capítulos"); return sb.toString() to respostas }
        try {
            val vs = secoes(ctx, slug, cap, atualizar = true) { _, _ -> }.flatMap { it.videos }
            l((if (vs.isEmpty()) "❌ " else "✅ ") + "Vídeos de \"${cap.nome}\": ${vs.size}")
            vs.take(5).forEach { v -> l("   ${v.nome.take(80)} · ${v.duracao / 60} min · ${v.fontes.size.coerceAtLeast(1)} fontes · ${if (ehHls(v.url)) "em partes" else "arquivo"}") }
            if (vs.isEmpty()) l(Registro.semSegredos(diagnostico.take(6000)))
            // o último passo: o arquivo do primeiro vídeo responde com o login deste site?
            vs.firstOrNull()?.let { v ->
                val r = runCatching { comCurso(slug) { if (ehHls(v.url)) -1L.also { enderecoFinal(ctx, v.url.removeSuffix(MARCA_HLS)) } else tamanhoRemoto(ctx, v.url) } }
                l(r.fold({ t -> if (t > 0) "✅ Abrir o vídeo: arquivo de ${HlsCliente.tamanhoTexto(t)}" else if (t < 0) "✅ Abrir o vídeo: liberado (em partes)" else "⚠️ Abrir o vídeo: respondeu sem dizer o tamanho" },
                    { e -> "❌ Abrir o vídeo: ${Registro.semSegredos(e.message ?: e.javaClass.simpleName)}" }))
            }
        } catch (e: Throwable) { l("❌ Vídeos de \"${cap.nome}\": ${e.message ?: e.javaClass.simpleName}") }
        (itemId?.takeIf { id -> cap.itens.any { it.first == id } } ?: cap.itensComVideo.firstOrNull())?.let { id ->
            ler(File(File(pasta(ctx, slug), "itens2"), "$id.json"))?.let { respostas += "$API/v3/mci/items/$id" to it }
        }
        return sb.toString() to respostas
    }

    /** Diagnóstico da última carga de capítulo (para copiar e enviar). */
    @Volatile var diagnostico: String = ""

    /**
     * Seções do capítulo com os vídeos (cache primeiro; [atualizar] busca de novo).
     * [progresso] recebe (feitos, total) durante o carregamento.
     */
    fun secoes(ctx: Context, slug: String, cap: CapituloCurso, atualizar: Boolean, progresso: (Int, Int) -> Unit): List<Secao> {
        val log = StringBuilder()
        log.append("Capítulo: ${cap.nome} (${cap.chapterId}) · seções: ${cap.itens.size} · com vídeo pelo índice: ${cap.itensComVideo.size}\n")
        log.append("Tempo de vídeo pelo site: ${cap.estimativa / 60} min\n")
        if (Qc.eh(slug) || Vk.eh(slug) || Ok.eh(slug) || YtSite.eh(slug) || Gran.eh(slug) || Focus.eh(slug) || Direcao.eh(slug) || PcloudCurso.eh(slug) || Terabox.eh(slug)) {
            val r = when {
                Terabox.eh(slug) -> Terabox.secoes(ctx, slug, cap, rede = true, atualizar = atualizar, log = log)
                Focus.eh(slug) -> Focus.secoes(ctx, slug, cap, rede = true, atualizar = atualizar, log = log)
                Direcao.eh(slug) -> Direcao.secoes(ctx, slug, cap, rede = true, atualizar = atualizar, log = log)
                PcloudCurso.eh(slug) -> PcloudCurso.secoes(ctx, slug, cap, rede = true, atualizar = atualizar, log = log)
                Gran.eh(slug) -> Gran.secoes(ctx, slug, cap, rede = true, atualizar = atualizar, log = log)
                Vk.eh(slug) -> Vk.secoes(ctx, slug, cap, rede = true, atualizar = atualizar, progresso = progresso, log = log)
                Ok.eh(slug) -> Ok.secoes(ctx, slug, cap, rede = true, atualizar = atualizar, log = log)
                YtSite.eh(slug) -> YtSite.secoes(ctx, slug, cap, rede = true, atualizar = atualizar, log = log)
                else -> Qc.secoes(ctx, slug, cap, rede = true, atualizar = atualizar, progresso = progresso, log = log)
            }
            val achados = r.flatMap { it.videos }
            log.append("Resultado: ${achados.size} vídeos · ${achados.sumOf { it.duracao } / 60} min\n")
            diagnostico = log.toString()
            if (r.isNotEmpty()) salvarResumo(ctx, slug, cap.chapterId, r)
            return r
        }
        if (ehConcursos(slug)) log.append("Estratégia Concursos · aula ${cap.chapterId} · cabeçalhos salvos: ${cabecalhosPara(ctx, "$EC_API/").keys.joinToString()}\n")
        else log.append("Pedido: ${urlItem(ctx, "{id}", 1)} · site: ${siteDoSlug(slug).name} · cabeçalhos salvos: ${comCurso(slug) { cabecalhosPara(ctx, API) }.keys.joinToString()}\n")
        // todas as seções (o índice às vezes não marca uma seção que tem vídeo): nenhum vídeo fica de fora
        if (atualizar) rotaFalhouEm = 0L
        val r = carregarSecoes(ctx, slug, cap, cap.itens, atualizar, progresso, log)
        val achados = r.flatMap { it.videos }
        log.append("Resultado: ${achados.size} vídeos · ${achados.sumOf { it.duracao } / 60} min\n")
        if (achados.isEmpty() && !ehConcursos(slug)) log.append("Rotas da API vistas no site:\n${Registro.semSegredos(rotasVistas(ctx))}\n")
        diagnostico = log.toString()
        if (r.isNotEmpty()) salvarResumo(ctx, slug, cap.chapterId, r)
        else File(pasta(ctx, slug), "resumo2_${cap.chapterId}.json").delete()
        return r
    }

    private fun carregarSecoes(
        ctx: Context, slug: String, cap: CapituloCurso, alvo: List<Pair<String, String>>, atualizar: Boolean,
        progresso: (Int, Int) -> Unit, log: StringBuilder
    ): List<Secao> {
        val dir = File(pasta(ctx, slug), "itens2")
        val ec = ehConcursos(slug)
        val feitos = java.util.concurrent.atomic.AtomicInteger(0)
        var semLogin: SemLogin? = null
        val linhas = java.util.concurrent.ConcurrentHashMap<String, String>()
        val pool = Executors.newFixedThreadPool(5)
        val res = try {
            pool.invokeAll(alvo.map { (itemId, tituloIndice) ->
                Callable {
                    val f = File(dir, "$itemId.json")
                    var origem = "cache"
                    // Concursos: os links vencem; dados com mais de 50 min são buscados de novo
                    // Concursos: dados com mais de 12 h são buscados de novo (links vencidos são renovados ao tocar)
                    val velho = ec && f.exists() && System.currentTimeMillis() - f.lastModified() > 12 * 3600_000L
                    // seção guardada com vídeos "documento" ainda sem endereço: busca de novo
                    val semDoc = { t: String -> !ec && t.contains("videoMyDocuments") && (t.contains("\"mp_tentativas\"") || !t.contains("\"resolved\"")) }
                    val txt = (if (atualizar || velho) null else ler(f)?.takeUnless(semDoc)) ?: try {
                        origem = "internet"
                        comCurso(slug) { if (ec) baixarAulaEc(ctx, itemId) else baixarItem(ctx, itemId) }.also { gravar(f, it) }
                    } catch (e: SemLogin) {
                        semLogin = e; origem = "SEM LOGIN (${e.message})"; ler(f)
                    } catch (e: Exception) {
                        origem = "ERRO ${e.javaClass.simpleName}: ${e.message}"; ler(f)
                    }
                    progresso(feitos.incrementAndGet(), alvo.size)
                    // concluídos/posição do site ↔ app (Estratégia Concursos)
                    if (ec && txt != null) runCatching { SyncSite.aulaEc(ctx, itemId, txt, fresco = origem == "internet") }
                    val sec = txt?.let { t -> runCatching { if (ec) videosEc(t) else videosDe(t) }.onFailure { e -> origem += " · leitura falhou: ${e.message}" }.getOrNull() }
                    linhas[itemId] = "• ${tituloIndice.take(50)} [$itemId] tipos=${cap.tiposPorItem[itemId]}\n   $origem · " +
                        (if (txt == null) "sem resposta" else "${txt.length / 1024} KB · ${sec?.second?.size ?: 0} vídeos · ${if (ec) descreverEc(txt) else descrever(txt)}")
                    sec?.let { (t, v) ->
                        if (ec) Secao(itemId, "Vídeos", duracoesSalvas(ctx, slug, v))
                        else Secao(itemId, tituloIndice.ifBlank { t }, duracoesSalvas(ctx, slug, v))
                    }
                }
            }, 120, TimeUnit.SECONDS).map { runCatching { it.get() }.getOrNull() }
        } finally {
            pool.shutdownNow()
        }
        alvo.forEach { (id, _) -> linhas[id]?.let { log.append(it).append('\n') } }
        val secoes = res.filterNotNull().filter { it.videos.isNotEmpty() }
        if (secoes.isEmpty()) semLogin?.let { throw it }
        return secoes
    }

    /** Seções já guardadas no aparelho (sem internet; para o cartão "Continuar assistindo"). */
    fun secoesSalvas(ctx: Context, slug: String, cap: CapituloCurso): List<Secao>? {
        if (Terabox.eh(slug)) return runCatching { Terabox.secoes(ctx, slug, cap, rede = false, atualizar = false, log = StringBuilder()) }
            .getOrNull()?.takeIf { it.isNotEmpty() }
        if (YtSite.eh(slug)) return runCatching { YtSite.secoes(ctx, slug, cap, rede = false, atualizar = false, log = StringBuilder()) }
            .getOrNull()?.takeIf { it.isNotEmpty() }
        if (Vk.eh(slug)) return runCatching { Vk.secoes(ctx, slug, cap, rede = false, atualizar = false, progresso = { _, _ -> }, log = StringBuilder()) }
            .getOrNull()?.takeIf { it.isNotEmpty() }
        if (Ok.eh(slug)) return runCatching { Ok.secoes(ctx, slug, cap, rede = false, atualizar = false, log = StringBuilder()) }
            .getOrNull()?.takeIf { it.isNotEmpty() }
        if (Qc.eh(slug)) return runCatching { Qc.secoes(ctx, slug, cap, rede = false, atualizar = false, progresso = { _, _ -> }, log = StringBuilder()) }
            .getOrNull()?.takeIf { it.isNotEmpty() }
        if (Gran.eh(slug)) return runCatching { Gran.secoes(ctx, slug, cap, rede = false, atualizar = false, log = StringBuilder()) }
            .getOrNull()?.takeIf { it.isNotEmpty() }
        if (Focus.eh(slug)) return runCatching { Focus.secoes(ctx, slug, cap, rede = false, atualizar = false, log = StringBuilder()) }
            .getOrNull()?.takeIf { it.isNotEmpty() }
        if (Direcao.eh(slug)) return runCatching { Direcao.secoes(ctx, slug, cap, rede = false, atualizar = false, log = StringBuilder()) }
            .getOrNull()?.takeIf { it.isNotEmpty() }
        if (PcloudCurso.eh(slug)) return runCatching { PcloudCurso.secoes(ctx, slug, cap, rede = false, atualizar = false, log = StringBuilder()) }
            .getOrNull()?.takeIf { it.isNotEmpty() }
        val ec = ehConcursos(slug)
        val dir = File(pasta(ctx, slug), "itens2")
        val duracoes = runCatching { JSONObject(ler(File(pasta(ctx, slug), "duracoes.json")) ?: "{}") }.getOrElse { JSONObject() }
        val r = cap.itens.mapNotNull { (id, titulo) ->
            val t = ler(File(dir, "$id.json")) ?: return@mapNotNull null
            val (tt, v) = runCatching { if (ec) videosEc(t) else videosDe(t) }.getOrNull() ?: return@mapNotNull null
            val vs = v.map { x -> if (x.duracao == 0 && duracoes.optInt(x.id) > 0) x.copy(duracao = duracoes.optInt(x.id)) else x }
            Secao(id, if (ec) "Vídeos" else titulo.ifBlank { tt }, vs).takeIf { vs.isNotEmpty() }
        }
        return r.takeIf { it.isNotEmpty() }
    }

    /** Guarda o resumo (quantidade e duração) mostrado no cartão do capítulo. */
    fun salvarResumo(ctx: Context, slug: String, chapterId: String, secoes: List<Secao>) {
        runCatching {
            val todos = secoes.flatMap { it.videos }
            gravar(File(pasta(ctx, slug), "resumo2_$chapterId.json"), JSONObject()
                .put("videos", todos.size).put("duracao", todos.sumOf { it.duracao })
                .put("ids", JSONArray(todos.map { it.id })).toString())
        }
    }

    /** Resumo salvo de um capítulo já aberto: (quantidade, duração, ids dos vídeos). */
    fun resumo(ctx: Context, slug: String, chapterId: String): Triple<Int, Int, List<String>>? = runCatching {
        val o = JSONObject(ler(File(pasta(ctx, slug), "resumo2_$chapterId.json")) ?: return null)
        val a = o.optJSONArray("ids") ?: JSONArray()
        Triple(o.optInt("videos"), o.optInt("duracao"), (0 until a.length()).map { a.getString(it) })
    }.getOrNull()?.takeIf { it.first > 0 }

    /** Legenda guardada no aparelho (baixada em segundo plano), ou null. */
    fun legendaLocal(ctx: Context, video: VideoAula): File? {
        val f = File(File(ctx.filesDir, "legendas"), "${video.id}.vtt")
        return if (f.exists() && f.length() > 0) f else null
    }

    /** Baixa as legendas que faltam (para não depender da internet na hora de tocar). */
    fun baixarLegendas(ctx: Context, videos: List<VideoAula>) {
        val dir = File(ctx.filesDir, "legendas").apply { mkdirs() }
        // Gran: o endereço da legenda vem da sala de aula de cada vídeo (lida em paralelo)
        Gran.baixarLegendas(ctx, videos.filter { Gran.ehPseudo(it.legenda) && legendaLocal(ctx, it) == null }.take(80), dir) { f, t -> gravar(f, t) }
        // pCloud: .srt/.vtt com o mesmo nome do vídeo
        PcloudCurso.baixarLegendas(ctx, videos.filter { PcloudCurso.ehPseudo(it.legenda) && legendaLocal(ctx, it) == null }.take(80), dir) { f, t -> gravar(f, t) }
        videos.filter { it.legenda != null && !Gran.ehPseudo(it.legenda) && !PcloudCurso.ehPseudo(it.legenda) && legendaLocal(ctx, it) == null }.take(80).forEach { v ->
            runCatching {
                val c = URL(v.legenda).openConnection() as HttpURLConnection
                try {
                    c.connectTimeout = 10_000; c.readTimeout = 20_000
                    cabecalhosPara(ctx, v.legenda!!).forEach { (k, x) -> c.setRequestProperty(k, x) }
                    if (c.responseCode in 200..299) {
                        val t = c.inputStream.use { String(it.readBytes()) }
                        if (t.trimStart().startsWith("WEBVTT")) gravar(File(dir, "${v.id}.vtt"), t)
                    }
                } finally { c.disconnect() }
            }
        }
    }

    /** Arquivo baixado deste vídeo (se houver), para tocar sem internet. */
    fun arquivoLocal(ctx: Context, video: VideoAula): String? {
        val chaves = listOfNotNull(video.url, video.economica, video.minima).map { it.substringBefore('?') }.toSet()
        return Downloads.lista(ctx).firstOrNull { d ->
            d.status == Downloads.CONCLUIDO && d.uri != null &&
                runCatching { JSONObject(d.pedido ?: "{}").let { p ->
                    p.optString("video_id") == video.id || p.optString("src").substringBefore('?') in chaves
                } }.getOrDefault(false)
        }?.uri
    }
}

/** Progresso local de cada vídeo: posição, concluído e o último assistido. */
object Progresso {
    class Estado(var posicao: Long = 0, var duracao: Long = 0, var concluido: Boolean = false, var quando: Long = 0)

    private var cache: JSONObject? = null
    private fun arquivo(ctx: Context) = File(ctx.filesDir, "progresso.json")

    @Synchronized
    private fun dados(ctx: Context): JSONObject {
        cache?.let { return it }
        val o = runCatching { JSONObject(arquivo(ctx).readText()) }.getOrElse { JSONObject() }
        cache = o
        return o
    }

    @Synchronized
    private fun salvar(ctx: Context) {
        val f = arquivo(ctx)
        val tmp = File(f.path + ".tmp")
        tmp.writeText(dados(ctx).toString())
        tmp.renameTo(f)
    }

    @Synchronized
    fun de(ctx: Context, videoId: String): Estado {
        val o = dados(ctx).optJSONObject("v")?.optJSONObject(videoId) ?: return Estado()
        return Estado(o.optLong("p"), o.optLong("d"), o.optBoolean("ok"), o.optLong("t"))
    }

    @Synchronized
    private fun por(ctx: Context, videoId: String, e: Estado) {
        val d = dados(ctx)
        val v = d.optJSONObject("v") ?: JSONObject().also { d.put("v", it) }
        v.put(videoId, JSONObject().put("p", e.posicao).put("d", e.duracao).put("ok", e.concluido).put("t", e.quando))
    }

    /**
     * Guarda a posição; a partir de 95% do vídeo conta como concluído.
     * [doSite] = a mudança veio do site (não é enviada de volta para ele).
     */
    @Synchronized
    fun posicao(ctx: Context, videoId: String, pos: Long, dur: Long, doSite: Boolean = false) {
        val e = de(ctx, videoId)
        val antes = e.concluido
        e.posicao = pos; if (dur > 0) e.duracao = dur; e.quando = System.currentTimeMillis()
        if (dur > 0 && pos >= dur * 95 / 100) e.concluido = true
        por(ctx, videoId, e)
        salvar(ctx)
        if (!doSite) {
            SyncSite.aoPosicao(ctx, videoId, pos)
            if (!antes && e.concluido) SyncSite.aoMarcar(ctx, videoId, true)
        }
    }

    /** Passa o progresso de um vídeo para outro (ex.: aula reenviada ao VK com outro número). */
    @Synchronized
    fun copiar(ctx: Context, de: String, para: String) {
        val v = dados(ctx).optJSONObject("v")?.optJSONObject(de) ?: return
        val e = Estado(v.optLong("p"), v.optLong("d"), v.optBoolean("ok"), v.optLong("t"))
        por(ctx, para, e)
        salvar(ctx)
    }

    @Synchronized
    fun marcar(ctx: Context, videoId: String, concluido: Boolean, doSite: Boolean = false) {
        val e = de(ctx, videoId)
        val mudou = e.concluido != concluido
        e.concluido = concluido
        if (!concluido && e.duracao > 0 && e.posicao >= e.duracao * 95 / 100) e.posicao = 0
        e.quando = System.currentTimeMillis()
        por(ctx, videoId, e)
        salvar(ctx)
        if (!doSite && mudou) SyncSite.aoMarcar(ctx, videoId, concluido)
    }

    /**
     * Dias seguidos de estudo (com algum vídeo assistido ou concluído), contando
     * até hoje — ou até ontem, se hoje ainda não teve aula.
     */
    @Synchronized
    fun diasSeguidos(ctx: Context): Int {
        val v = dados(ctx).optJSONObject("v") ?: return 0
        val cal = java.util.Calendar.getInstance()
        fun dia(t: Long): Int { cal.timeInMillis = t; return cal.get(java.util.Calendar.YEAR) * 1000 + cal.get(java.util.Calendar.DAY_OF_YEAR) }
        val dias = HashSet<Int>()
        v.keys().forEach { k -> v.optJSONObject(k)?.optLong("t")?.takeIf { it > 0 }?.let { dias += dia(it) } }
        var t = System.currentTimeMillis()
        if (dia(t) !in dias) t -= 86_400_000L
        var n = 0
        while (dia(t) in dias) { n++; t -= 86_400_000L }
        return n
    }

    /** Último vídeo assistido: (curso, capítulo, vídeo). */
    @Synchronized
    fun ultimo(ctx: Context, slug: String, chapterId: String, videoId: String) {
        dados(ctx).put("ultimo_$slug", JSONObject().put("cap", chapterId).put("video", videoId).put("t", System.currentTimeMillis()))
        salvar(ctx)
    }

    @Synchronized
    fun ultimo(ctx: Context, slug: String): Pair<String, String>? =
        dados(ctx).optJSONObject("ultimo_$slug")?.let { it.optString("cap") to it.optString("video") }
}
