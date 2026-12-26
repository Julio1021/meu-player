package com.meuapp.player

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebSettings
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * VK Vídeo (vkvideo.ru): as "listas de gravação" da conta viram capítulos das Playlists.
 *
 * Acesso: a mesma API que o site usa (api.vkvideo.ru/method/...). O código de acesso
 * é pedido com o login do site (cookies da aba Site) e dura ~15 min; é renovado sozinho.
 *
 * Vídeos: o VK entrega cada vídeo em arquivo .mp4 único (várias qualidades) com link
 * assinado que vence e vale só para o IP de quem pediu. Por isso a playlist guarda um
 * endereço fixo do app (https://vkvideo.ru/mp/{dono}_{id}/max.mp4) que é trocado pelo
 * link atual na hora de tocar ou baixar (troca de Wi-Fi/4G não quebra nada).
 */
object Vk {
    private const val API = "https://api.vkvideo.ru/method"
    private const val APP = "52649896"
    private const val V = "5.291"
    const val SITE = "https://m.vkvideo.ru"

    fun eh(slug: String) = slug.startsWith("vk-")
    fun dono(slug: String) = slug.removePrefix("vk-")

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("vk", Context.MODE_PRIVATE)
    private fun ua(ctx: Context) = ctx.getSharedPreferences("curso", Context.MODE_PRIVATE).getString("ua", null)
        ?: runCatching { WebSettings.getDefaultUserAgent(ctx) }.getOrDefault("Mozilla/5.0")

    // ---------------------------------------------------------------- login

    /** Guarda o código de acesso visto na página (aba Site). [ttl] = validade em segundos desde 1970. */
    fun guardarToken(ctx: Context, token: String, ttl: Long, uid: String?) {
        if (token.length < 20) return
        val e = prefs(ctx).edit().putString("tok", token).putLong("ttl", if (ttl > 0) ttl else System.currentTimeMillis() / 1000 + 600)
        if (!uid.isNullOrBlank() && uid != "0") e.putString("uid", uid)
        e.apply()
    }

    fun usuario(ctx: Context): String? = prefs(ctx).getString("uid", null)

    // ---------------------------------------------------------------- reconhecer a conta

    /** Endereços cujo login (cookies da aba Site) serve para o VK reconhecer a conta. */
    private val ORIGENS_VK = listOf("https://vkvideo.ru", "https://m.vkvideo.ru", "https://vk.com", "https://m.vk.com", "https://id.vk.com", "https://login.vk.com")

    /** Há login do VK guardado no navegador do app (alguma vez entrou no VK pela aba Site)? */
    fun temLoginNoSite(): Boolean = runCatching {
        ORIGENS_VK.any { o -> !CookieManager.getInstance().getCookie(o).isNullOrBlank() }
    }.getOrDefault(false)

    /** true só na primeira vez que a conta é reconhecida (para avisar uma vez). */
    fun primeiroAviso(ctx: Context): Boolean {
        if (prefs(ctx).getBoolean("avisou_conta", false)) return false
        prefs(ctx).edit().putBoolean("avisou_conta", true).apply()
        return true
    }

    /** Motivo da última vez que o VK não reconheceu a conta (para a Saúde dos sites). */
    @Volatile var motivoSemConta: String? = null
        private set

    private val reconhecendo = java.util.concurrent.atomic.AtomicBoolean(false)
    @Volatile private var ultimaTentativa = 0L

    /**
     * Reconhece a conta do VK com o login da aba Site, perguntando direto ao VK — sem depender
     * do script da página, do tempo de carregamento nem da versão do navegador do celular.
     * Cria o curso "VK Vídeo" nas Playlists. Devolve (id da conta, se é novo no app) ou null.
     * [forcar] = pergunta mesmo se já reconhecida ou tentada há pouco. Chamar fora da linha principal.
     */
    fun reconhecer(ctx: Context, forcar: Boolean = false): Pair<String, Boolean>? {
        val uid0 = usuario(ctx)
        if (!forcar && uid0 != null && CursoApi.cursos(ctx).any { it.first == "vk-$uid0" }) return uid0 to false
        if (!forcar && System.currentTimeMillis() - ultimaTentativa < 8_000) return null
        if (!reconhecendo.compareAndSet(false, true)) return null
        try {
            ultimaTentativa = System.currentTimeMillis()
            runCatching { CookieManager.getInstance().flush() }
            // 1) login do vkvideo.ru (o normal); 2) o do vk.com (celular que recebeu a versão antiga do site)
            var uid: String? = null
            var motivo = "o VK não respondeu"
            for (extra in listOf(emptyList(), ORIGENS_VK)) {
                val r = try { chamarCru(ctx, "video.getWebToken", mapOf("app_id" to APP), null, comCookies = true, maisCookies = extra) }
                    catch (e: Exception) { motivo = "sem conexão com o VK (${e.javaClass.simpleName})"; continue }
                val resp = r.optJSONObject("response")
                val tok = resp?.optString("token").orEmpty()
                val id = resp?.optLong("user_id")?.takeIf { it > 0 }?.toString() ?: usuario(ctx)
                if (tok.length >= 20 && id != null) {
                    guardarToken(ctx, tok, resp!!.optLong("ttl"), id)
                    uid = id
                    break
                }
                motivo = r.optJSONObject("error")?.let { "o VK recusou o login (erro ${it.optInt("error_code")})" }
                    ?: "o VK não confirmou o login (entre na sua conta no VK Vídeo)"
            }
            if (uid == null) {
                motivoSemConta = motivo
                Registro.info(ctx, "VK", "não reconheci a conta pelo login do site: $motivo")
                return null
            }
            motivoSemConta = null
            val slug = "vk-$uid"
            val novo = CursoApi.cursos(ctx).none { it.first == slug }
            CursoApi.registrarCurso(ctx, slug, "VK Vídeo")
            if (novo) Registro.info(ctx, "VK", "conta reconhecida pelo login do site")
            return uid to novo
        } finally { reconhecendo.set(false) }
    }

    @Volatile private var falhouNovo = 0L

    /** Código de acesso válido (renovado com o login do site quando vence). */
    @Synchronized
    private fun token(ctx: Context, forcar: Boolean = false): String {
        val p = prefs(ctx)
        val agora = System.currentTimeMillis() / 1000
        if (!forcar) p.getString("tok", null)?.takeIf { p.getLong("ttl", 0) > agora + 60 }?.let { return it }
        // novo código com o login do site (cookies da aba Site)
        // sem rede (celular acordando, troca Wi-Fi/dados) não é login vencido: o player espera a rede e tenta de novo
        val r = try { chamarCru(ctx, "video.getWebToken", mapOf("app_id" to APP), null, comCookies = true) }
            catch (e: IOException) { throw IOException("VK: sem conexão para renovar o acesso (${e.javaClass.simpleName})", e) }
        val resp = r.optJSONObject("response")
        val tok = resp?.optString("token").orEmpty()
        if (tok.length >= 20) {
            guardarToken(ctx, tok, resp!!.optLong("ttl"), resp.optLong("user_id").takeIf { it > 0 }?.toString())
            return tok
        }
        falhouNovo = System.currentTimeMillis()
        Registro.info(ctx, "VK", "renovar o acesso: " + (r.optJSONObject("error")?.let { "erro ${it.optInt("error_code")} ${it.optString("error_msg").take(80)}" } ?: "resposta sem código"))
        throw SemLogin("Abra o VK Vídeo na aba Site (com login) e tente de novo.")
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun chamarCru(ctx: Context, metodo: String, params: Map<String, String>, tok: String?, comCookies: Boolean = false, base: String = API,
                          maisCookies: List<String> = emptyList()): JSONObject {
        val c = URL("$base/$metodo?v=$V&client_id=$APP&vk_platform=mvkvideo_android").openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000; c.readTimeout = 40_000
            c.requestMethod = "POST"; c.doOutput = true
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            c.setRequestProperty("Origin", SITE)
            c.setRequestProperty("Referer", "$SITE/")
            c.setRequestProperty("User-Agent", ua(ctx))
            c.setRequestProperty("Accept", "*/*")
            if (comCookies) {
                val ck = (listOf(base, SITE) + maisCookies).mapNotNull { CookieManager.getInstance().getCookie(it) }
                    .flatMap { it.split(';') }.map { it.trim() }.filter { it.isNotBlank() }.distinctBy { it.substringBefore('=') }
                if (ck.isNotEmpty()) c.setRequestProperty("Cookie", ck.joinToString("; "))
            }
            val corpo = (params + (if (tok != null) mapOf("access_token" to tok) else emptyMap()))
                .entries.joinToString("&") { "${enc(it.key)}=${enc(it.value)}" }
            c.outputStream.use { it.write(corpo.toByteArray()) }
            val code = c.responseCode
            if (code !in 200..299) throw IOException("VK: HTTP $code")
            return JSONObject(c.inputStream.use { String(it.readBytes()) })
        } finally { c.disconnect() }
    }

    /** Chama um método da API (renova o código e espera quando o VK pede calma). */
    fun chamar(ctx: Context, metodo: String, params: Map<String, String>, base: String = API, insistir: Int = 5, anotar: Boolean = true): JSONObject {
        var forcar = false
        var ultimo = 0
        repeat(insistir) { tentativa ->
            val r = chamarCru(ctx, metodo, params, token(ctx, forcar), base = base)
            val erro = r.optJSONObject("error") ?: return r
            when (erro.optInt("error_code")) {
                5 -> { if (forcar) { Registro.erro(ctx, "VK", "$metodo: o VK pediu login de novo"); throw SemLogin("O VK pediu login de novo. Abra o VK Vídeo na aba Site.") }; forcar = true }
                6, 9, 10 -> { ultimo = erro.optInt("error_code"); Thread.sleep(400L * (tentativa + 1)) }
                else -> {
                    Registro.info(ctx, "VK", "$metodo → erro ${erro.optInt("error_code")} ${erro.optString("error_msg").take(120)}")
                    throw IOException("VK: ${erro.optInt("error_code")} ${erro.optString("error_msg")}")
                }
            }
        }
        // chamada opcional (insistir < 5) não é falha de verdade: só anota
        val msg = "$metodo: sem resposta depois de $insistir tentativas (erro $ultimo)"
        if (!anotar) Unit else if (insistir < 5) Registro.info(ctx, "VK", msg) else Registro.erro(ctx, "VK", msg)
        throw IOException("VK não respondeu ($metodo).")
    }

    // ---------------------------------------------------------------- cache

    private fun pasta(ctx: Context, slug: String) = File(File(ctx.filesDir, "cursos"), slug).apply { mkdirs() }
    private fun gravar(f: File, t: String) { f.parentFile?.mkdirs(); val tmp = File(f.path + ".tmp"); tmp.writeText(t); tmp.renameTo(f) }
    private fun lerJson(f: File) = if (f.exists()) runCatching { JSONObject(f.readText()) }.getOrNull() else null

    // ---------------------------------------------------------------- listas (capítulos)

    /**
     * Código da lista no app: só o número para as listas da própria conta (como sempre foi) e
     * "dono_lista" para as de outra conta ou comunidade (ex.: "-220754053_2").
     */
    internal fun codigoLista(dono: String, donoLista: String, album: String) = if (donoLista == dono) album else "${donoLista}_$album"

    /** (dono da lista, número da lista) a partir do código do app. */
    internal fun partesLista(dono: String, codigo: String): Pair<String, String> =
        if ('_' in codigo) codigo.substringBeforeLast('_') to codigo.substringAfterLast('_') else dono to codigo

    /** Número da lista no VK se ela é da conta conectada (dá para ordenar e pôr vídeos), ou null. */
    fun listaPropria(ctx: Context, slug: String, chapterId: String): String? {
        if (!eh(slug)) return null
        val (donoLista, album) = partesLista(dono(slug), chapterId)
        return album.takeIf { donoLista == usuario(ctx) && (it.toLongOrNull() ?: 0L) > 0L }
    }

    /**
     * Endereço de uma playlist do VK aberto na aba Site → (dono, lista), ou null.
     * vkvideo.ru/playlist/-123_45 · vk.com/video/playlist/-123_45 · vk.com/videos-123?section=album_45
     */
    internal fun listaDaUrl(url: String): Pair<String, String>? {
        Regex("/playlist/(-?\\d+)_(\\d+)").find(url)?.let { return it.groupValues[1] to it.groupValues[2] }
        Regex("/videos(-?\\d+)\\?(?:[^#]*&)?section=album_(\\d+)").find(url)?.let { return it.groupValues[1] to it.groupValues[2] }
        return null
    }

    private fun listaDe(a: JSONObject, dono: String) = JSONObject()
        .put("id", codigoLista(dono, a.optLong("owner_id").toString(), a.optLong("id").toString()))
        .put("t", a.optString("title").trim())
        .put("n", a.optInt("count")).put("u", a.optLong("updated_time"))

    /**
     * Playlist da própria conta aberta na aba Site que ainda não está no app (acabou de ser
     * criada): a lista de playlists é lida de novo na próxima abertura. As de outras contas não entram.
     */
    fun notarListaAberta(ctx: Context, uid: String, donoLista: String, album: String) {
        if (donoLista != uid) return
        val fi = File(pasta(ctx, "vk-$uid"), "indice.json")
        val jaTem = lerJson(fi)?.optJSONArray("listas")?.let { l -> (0 until l.length()).any { l.optJSONObject(it)?.optString("id") == album } } ?: return
        if (!jaTem) fi.delete()
    }

    /** Tira da lista guardada as playlists de outras contas (entraram na versão 11.98). */
    private fun limparOutras(o: JSONObject, dono: String): JSONObject {
        val ls = o.optJSONArray("listas") ?: return o
        val so = JSONArray()
        for (i in 0 until ls.length()) ls.optJSONObject(i)?.takeIf { '_' !in it.optString("id") }?.let { so.put(it) }
        return if (so.length() == ls.length()) o else JSONObject(o.toString()).put("listas", so)
    }

    /** Todas as listas de gravação da própria conta (só as dela: as de outras contas ficam de fora). */
    private fun baixarListas(ctx: Context, dono: String): JSONArray {
        val saida = JSONArray()
        val vistos = HashSet<String>()
        fun add(a: JSONObject) {
            if (a.optLong("id") <= 0 || a.optLong("owner_id").toString() != dono) return
            val l = listaDe(a, dono)
            if (vistos.add(l.getString("id"))) saida.put(l)
        }
        // 1) método clássico, de 100 em 100
        val classico = runCatching {
            var off = 0
            while (true) {
                val r = chamar(ctx, "video.getAlbums", mapOf("owner_id" to dono, "count" to "100", "offset" to "$off", "need_system" to "0", "extended" to "1"))
                    .optJSONObject("response") ?: break
                val its = r.optJSONArray("items") ?: break
                for (i in 0 until its.length()) its.optJSONObject(i)?.let { x -> add(x) }
                off += its.length()
                if (its.length() == 0 || off >= r.optInt("count")) break
            }
            saida.length() > 0
        }.getOrDefault(false)
        // 2) o caminho do site (catálogo "Listas de gravação", página a página): completa o que o
        // método clássico não devolveu. Se o clássico já trouxe as listas, uma falha aqui não atrapalha.
        val pedido: JSONObject? = try {
            chamar(ctx, "catalog.getVideo", mapOf("owner_id" to "0", "need_blocks" to "1", "url" to "/my_albums"), insistir = if (classico) 2 else 5, anotar = !classico)
                .optJSONObject("response")
        } catch (e: SemLogin) { throw e } catch (e: IOException) { if (classico) return saida else throw e }
        val r = pedido ?: if (classico) return saida else throw IOException("VK: lista de gravações vazia.")
        r.optJSONArray("albums")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.let { x -> add(x) } }
        val sec = r.optJSONObject("catalog")?.optJSONArray("sections")?.optJSONObject(0)
        val secId = sec?.optString("id").orEmpty()
        var bloco = (0 until (sec?.optJSONArray("blocks")?.length() ?: 0)).mapNotNull { sec!!.getJSONArray("blocks").optJSONObject(it) }
            .firstOrNull { it.optString("data_type") == "albums" }
        var voltas = 0
        while (bloco != null && bloco.optString("next_from").isNotBlank() && voltas++ < 60) {
            val s = runCatching { chamar(ctx, "catalog.getSection", mapOf("section_id" to secId,
                "start_from" to "${bloco.optString("next_from")} ${bloco.optString("id")}", "count" to ""), insistir = if (classico) 2 else 5, anotar = !classico) }
                .getOrElse { e -> if (classico && e !is SemLogin) null else throw e }?.optJSONObject("response") ?: break
            val antes = saida.length()
            s.optJSONArray("albums")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.let { x -> add(x) } }
            val bs = s.optJSONObject("section")?.optJSONArray("blocks")
            bloco = (0 until (bs?.length() ?: 0)).mapNotNull { bs!!.optJSONObject(it) }.firstOrNull { it.optString("data_type") == "albums" }
            if (saida.length() == antes) break
        }
        if (saida.length() == 0) throw IOException("VK: nenhuma lista de gravação encontrada.")
        return saida
    }

    fun indice(ctx: Context, slug: String, atualizar: Boolean): IndiceCurso {
        val f = File(pasta(ctx, slug), "indice.json")
        prefs(ctx).takeIf { it.contains("extras") }?.edit()?.remove("extras")?.apply()   // da versão 11.98: só as playlists da conta
        var o = if (atualizar) null else lerJson(f)?.let { limparOutras(it, dono(slug)) }
        if (o == null) {
            o = JSONObject().put("listas", baixarListas(ctx, dono(slug)))
            gravar(f, o.toString())
        }
        val ls = o.optJSONArray("listas") ?: JSONArray()
        val caps = (0 until ls.length()).mapNotNull { i ->
            val l = ls.optJSONObject(i) ?: return@mapNotNull null
            val n = l.optInt("n")
            CapituloCurso(l.getString("id"), l.optString("t").ifBlank { "Lista ${i + 1}" }, i,
                listOf(l.getString("id") to "Vídeos"), setOf(l.getString("id")), emptyMap(), 0,
                "$n ${if (n == 1) "vídeo" else "vídeos"}")
        }
        CursoApi.registrarCurso(ctx, slug, "VK Vídeo")
        return IndiceCurso(slug, dono(slug), "VK Vídeo", caps)
    }

    // ---------------------------------------------------------------- vídeos

    /**
     * Arquivos (qualidade → link) por vídeo "dono_id", com a rede em que foram lidos:
     * o link vale só para o IP de quem pediu, então trocar de rede (Wi-Fi ↔ dados,
     * outro Wi-Fi) obriga a pedir de novo.
     */
    private class Arquivos(val rede: String, val f: JSONObject)
    private val arquivos = java.util.concurrent.ConcurrentHashMap<String, Arquivos>()
    @Volatile private var appCtx: Context? = null

    private fun redeAtual(): String = runCatching {
        val cm = appCtx?.getSystemService(android.net.ConnectivityManager::class.java)
        val n = cm?.activeNetwork
        val lp = cm?.getLinkProperties(n)
        "$n|" + lp?.linkAddresses?.joinToString(",") { it.address.hostAddress ?: "" }
    }.getOrDefault("?")

    private fun guardarArquivos(v: JSONObject) {
        val f = v.optJSONObject("files") ?: return
        arquivos["${v.optLong("owner_id")}_${v.optLong("id")}"] = Arquivos(redeAtual(), f)
    }

    /** Esquece o link guardado deste vídeo (endereço do app ou id "vk-dono_id"): o próximo uso pede um novo. */
    /**
     * Renomeia um vídeo no VK (só os vídeos da própria conta) e já troca o nome nas listas
     * guardadas no aparelho, para a playlist mostrar o nome novo sem baixar tudo de novo.
     * [mediaId] = "vk-{dono}_{id}".
     */
    fun renomear(ctx: Context, mediaId: String, nome: String) {
        appCtx = ctx.applicationContext
        val chave = mediaId.removePrefix("vk-")
        val dono = chave.substringBeforeLast('_')
        val id = chave.substringAfterLast('_')
        if (dono.isBlank() || id.isBlank()) throw IOException("Este vídeo não é do VK.")
        try {
            chamar(ctx, "video.edit", mapOf("owner_id" to dono, "video_id" to id, "name" to nome))
        } catch (e: SemLogin) { throw e } catch (e: IOException) {
            val m = e.message.orEmpty()
            // 15/27/203: sem permissão — em geral vídeo de outra conta, só adicionado à lista
            if (Regex("VK: (15|27|203|204) ").containsMatchIn(m) || Vk.usuario(ctx)?.let { it != dono } == true)
                throw IOException("Só dá para renomear vídeos enviados pela sua conta. Este é de outro canal.")
            throw e
        }
        File(ctx.filesDir, "cursos").listFiles()?.filter { it.name.startsWith("vk-") }?.forEach { d ->
            d.listFiles()?.filter { it.name.startsWith("lista_") && it.name.endsWith(".json") }?.forEach { f ->
                val o = lerJson(f) ?: return@forEach
                val vs = o.optJSONArray("v") ?: return@forEach
                var mudou = false
                for (i in 0 until vs.length()) vs.optJSONObject(i)?.let { v ->
                    if (v.optString("k") == chave) { v.put("t", nome); mudou = true }
                }
                if (mudou) { val idade = f.lastModified(); gravar(f, o.toString()); f.setLastModified(idade) }
            }
        }
        renomeados += mediaId to nome
        Registro.info(ctx, "VK", "vídeo $chave renomeado")
    }

    /** Renomeações desta sessão, na ordem (vídeo → nome novo): telas já abertas aplicam só as que ainda não viram. */
    internal val renomeados = java.util.concurrent.CopyOnWriteArrayList<Pair<String, String>>()
    /** Quantas vezes uma lista do VK foi reordenada nesta sessão (a playlist aberta relê a ordem). */
    @Volatile internal var ordenacoes = 0

    /** As mesmas seções com os nomes trocados. */
    internal fun comNomesNovos(secoes: List<Secao>, novos: List<Pair<String, String>>): List<Secao> {
        val m = novos.toMap()
        if (m.isEmpty() || secoes.none { s -> s.videos.any { it.id in m } }) return secoes
        return secoes.map { s -> s.copy(videos = s.videos.map { v -> m[v.id]?.let { v.copy(nome = it) } ?: v }) }
    }

    /** Uma lista da conta mudou no VK: a playlist dela é relida na próxima vez (sem internet, a guardada ainda abre). */
    fun relerLista(ctx: Context, album: String) {
        File(ctx.filesDir, "cursos").listFiles()?.filter { it.name.startsWith("vk-") }?.forEach { d ->
            File(d, "lista_$album.json").takeIf { it.exists() }?.setLastModified(1000L)
        }
        ordenacoes++
    }

    fun esquecer(u: String?) {
        val chave = when {
            u == null -> return
            ehPseudo(u) -> u.removePrefix("https://vkvideo.ru/mp/").substringBefore('/')
            u.startsWith("vk-") -> u.removePrefix("vk-")
            else -> return
        }
        arquivos.remove(chave)
    }

    /** Arquivo na qualidade pedida ("max", "eco", "min" ou "hls"). Testada em QualidadeSitesTest. */
    internal fun escolherArquivo(f: JSONObject, q: String): String? {
        if (q == "hls") return listOf("hls", "hls_ondemand", "hls_fmp4").firstNotNullOfOrNull { k -> f.optString(k).takeIf { it.startsWith("http") } }
        val qs = mp4s(f)
        if (qs.isEmpty()) return null
        val k = when (q) {
            "eco" -> qs.lastOrNull { (it.removePrefix("mp4_").toIntOrNull() ?: 0) <= 480 } ?: qs.first()  // a melhor até 480p
            "min" -> qs.first()                                                                            // a menor
            else -> qs.last()                                                                              // a maior
        }
        return f.optString(k)
    }

    private fun mp4s(f: JSONObject) = f.keys().asSequence().filter { it.startsWith("mp4_") && f.optString(it).startsWith("http") }
        .sortedBy { it.removePrefix("mp4_").toIntOrNull() ?: 0 }.toList()

    /** Endereço fixo do app para o vídeo (trocado pelo link atual ao tocar/baixar). */
    private fun pseudo(chave: String, q: String) = "https://vkvideo.ru/mp/$chave/$q.mp4"
    private fun pseudoHls(chave: String) = "https://vkvideo.ru/mp/$chave/hls.m3u8"
    fun ehPseudo(u: String) = u.startsWith("https://vkvideo.ru/mp/")

    private fun baixarLista(ctx: Context, dono: String, lista: String, progresso: (Int, Int) -> Unit): JSONArray {
        val saida = JSONArray()
        val vistos = HashSet<String>()
        var off = 0
        var total = -1
        var lote = 50
        while (true) {
            fun pedir() = chamar(ctx, "video.getFromAlbum", mapOf("owner_id" to dono, "album_id" to lista, "count" to "$lote",
                "offset" to "$off", "extended" to "0")).optJSONObject("response")
            // o site pede de 20 em 20; se o VK recusar 50, segue como o site
            val r = (try { pedir() } catch (e: SemLogin) { throw e } catch (e: IOException) { if (lote == 20) throw e; lote = 20; pedir() }) ?: break
            total = r.optInt("count", total)
            val its = r.optJSONArray("items") ?: break
            for (i in 0 until its.length()) {
                val it = its.optJSONObject(i) ?: continue
                val v = it.optJSONObject("video") ?: it
                val chave = "${v.optLong("owner_id")}_${v.optLong("id")}"
                if (v.optLong("id") == 0L || !vistos.add(chave)) continue
                guardarArquivos(v)
                val f = v.optJSONObject("files")
                val qs = if (f != null) mp4s(f) else emptyList()
                val hls = f?.optString("hls")?.takeIf { it.startsWith("http") } ?: f?.optString("hls_ondemand")?.takeIf { it.startsWith("http") }
                saida.put(JSONObject().put("k", chave).put("t", v.optString("title").trim()).put("d", v.optInt("duration"))
                    .put("q", JSONArray(qs)).put("h", hls ?: ""))
            }
            off += its.length()
            progresso(off.coerceAtMost(maxOf(total, off)), maxOf(total, off))
            if (its.length() == 0 || (total in 0..off)) break
        }
        return saida
    }

    fun secoes(ctx: Context, slug: String, cap: CapituloCurso, rede: Boolean, atualizar: Boolean,
               progresso: (Int, Int) -> Unit, log: StringBuilder): List<Secao> {
        appCtx = ctx.applicationContext
        val f = File(pasta(ctx, slug), "lista_${cap.chapterId}.json")
        var o = if (atualizar) null else lerJson(f)
        val velho = o == null || System.currentTimeMillis() - f.lastModified() > 6 * 3600_000L
        if (rede && (o == null || velho)) {
            o = try {
                partesLista(dono(slug), cap.chapterId).let { (donoLista, album) ->
                    JSONObject().put("v", baixarLista(ctx, donoLista, album, progresso)).also { gravar(f, it.toString()) }
                }
            } catch (e: Exception) {
                log.append("VK: ${e.javaClass.simpleName}: ${e.message}\n")
                o ?: throw e
            }
        }
        val vs = o?.optJSONArray("v") ?: return emptyList()
        log.append("VK Vídeo · lista ${cap.chapterId} · ${vs.length()} vídeos\n")
        val videos = (0 until vs.length()).mapNotNull { i ->
            val v = vs.optJSONObject(i) ?: return@mapNotNull null
            val k = v.getString("k")
            val qs = v.optJSONArray("q")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
            val alturas = qs.map { it.removePrefix("mp4_").toIntOrNull() ?: 0 }.sorted()
            val temHls = v.optString("h").startsWith("http")
            val hls = if (temHls) pseudoHls(k) else null
            // sem arquivo ainda (o VK está processando, ou o processamento falhou): a aula fica na
            // playlist assim mesmo — ao tocar, o app pede os arquivos de novo ao VK
            if (qs.isEmpty() && hls == null) {
                log.append("• sem arquivo no VK (processando?): ${v.optString("t").take(60)}\n")
                return@mapNotNull VideoAula("vk-$k", v.optString("t"), pseudo(k, "max"), v.optInt("d"), 0L, null, null, null, tocar = pseudoHls(k))
            }
            val url = if (qs.isNotEmpty()) pseudo(k, "max") else hls!!
            val topo = alturas.lastOrNull() ?: 0
            // econômica: um .mp4 até 480p menor que o máximo; senão o vídeo em partes (HLS) limitado a 480p
            val eco = if (alturas.any { it in 1..480 && it < topo }) pseudo(k, "eco") else hls?.takeIf { it != url }
            // economia máxima: o .mp4 de 144p/240p; senão o HLS na menor qualidade; senão a econômica
            val min = if (alturas.firstOrNull()?.let { it in 1..240 && it < topo } == true) pseudo(k, "min") else hls?.takeIf { it != url } ?: eco
            // assistir pelo vídeo em partes (HLS): pedidos curtos, sem conexão longa parada que o servidor
            // derruba e retoma no ponto errado (o .mp4 único corrompia a imagem depois de uns minutos);
            // a qualidade vem do limite do player. Baixar continua pelo .mp4 (arquivo único).
            VideoAula("vk-$k", v.optString("t"), url, v.optInt("d"), 0L, null, eco, min, tocar = hls)
        }
        return if (videos.isEmpty()) emptyList() else listOf(Secao(cap.chapterId, "Vídeos", videos))
    }

    /**
     * Troca o endereço fixo do app pelo link atual do VK (lê de novo quando
     * o link venceu, está perto de vencer ou foi lido há mais de 1 h).
     */
    fun resolver(ctx: Context, pseudo: String): String {
        appCtx = ctx.applicationContext
        val partes = pseudo.removePrefix("https://vkvideo.ru/mp/").split('/')
        val chave = partes.getOrNull(0) ?: return pseudo
        val q = partes.getOrNull(1)?.substringBefore('.') ?: "max"
        fun escolher(f: JSONObject): String? = escolherArquivo(f, q)
        fun valido(u: String?) = u != null && (Regex("[?&/]expires[=/](\\d+)").find(u)?.groupValues?.get(1)?.toLongOrNull()
            ?.let { e -> (if (e > 10_000_000_000L) e else e * 1000) > System.currentTimeMillis() + 10 * 60_000L } ?: true)
        // link guardado: vale enquanto não vencer e a rede (IP) for a mesma
        arquivos[chave]?.let { a ->
            if (a.rede == redeAtual()) escolher(a.f)?.takeIf { valido(it) }?.let { return it }
        }
        val r = runCatching {
            chamar(ctx, "video.getByIds", mapOf("videos" to chave, "video_fields" to "files"), base = "https://api.vk.ru/method")
        }.getOrNull()?.optJSONObject("response")?.optJSONArray("items")
            ?: chamar(ctx, "video.get", mapOf("videos" to chave)).optJSONObject("response")?.optJSONArray("items")
        val v = r?.optJSONObject(0) ?: throw IOException("VK: vídeo $chave não encontrado.")
        guardarArquivos(v)
        val f = v.optJSONObject("files")
        if (f == null || f.length() == 0) throw IOException("O VK ainda não liberou este vídeo (está processando ou o processamento falhou no VK). Tente mais tarde.")
        return escolher(f) ?: throw IOException("VK: vídeo sem arquivo nesta qualidade.")
    }

    /** Dados atuais de um vídeo "dono_id" no VK (título, duração, arquivos), ou null. Rodar fora da thread principal. */
    internal fun lerVideo(ctx: Context, chave: String): JSONObject? {
        appCtx = ctx.applicationContext
        val r = runCatching {
            chamar(ctx, "video.getByIds", mapOf("videos" to chave, "video_fields" to "files"), base = "https://api.vk.ru/method")
        }.getOrNull()?.optJSONObject("response")?.optJSONArray("items")
            ?: chamar(ctx, "video.get", mapOf("videos" to chave)).optJSONObject("response")?.optJSONArray("items")
        val v = r?.optJSONObject(0) ?: return null
        guardarArquivos(v)
        return v
    }

    /**
     * Troca, nas listas guardadas no aparelho, o vídeo [antiga] pelo [novo] (mesmo lugar e nome),
     * com os arquivos do novo. Assim a playlist já abre com a aula consertada, sem baixar tudo de novo.
     */
    internal fun trocarNaListaGuardada(ctx: Context, antiga: String, novo: JSONObject) {
        val chave = "${novo.optLong("owner_id")}_${novo.optLong("id")}"
        val f = novo.optJSONObject("files")
        val qs = if (f != null) mp4s(f) else emptyList()
        val hls = f?.optString("hls")?.takeIf { it.startsWith("http") } ?: f?.optString("hls_ondemand")?.takeIf { it.startsWith("http") }
        File(ctx.filesDir, "cursos").listFiles()?.filter { it.name.startsWith("vk-") }?.forEach { d ->
            d.listFiles()?.filter { it.name.startsWith("lista_") && it.name.endsWith(".json") }?.forEach { arq ->
                val o = lerJson(arq) ?: return@forEach
                val vs = o.optJSONArray("v") ?: return@forEach
                var mudou = false
                for (i in 0 until vs.length()) vs.optJSONObject(i)?.let { v ->
                    if (v.optString("k") == antiga) {
                        v.put("k", chave).put("q", JSONArray(qs)).put("h", hls ?: "")
                        if (novo.optInt("duration") > 0) v.put("d", novo.optInt("duration"))
                        mudou = true
                    }
                }
                if (mudou) { val idade = arq.lastModified(); gravar(arq, o.toString()); arq.setLastModified(idade) }
            }
        }
    }

    // ---------------------------------------------------------------- teste de envio

    /** Só o endereço, sem a assinatura (o relatório não guarda nada que dê acesso). */
    private fun semAssinatura(u: String) = u.substringBefore('?').let { if (it.length > 90) it.take(90) + "…" else it }

    private fun resumoErro(e: Throwable) = when (e) {
        is SemLogin -> "sem login (${e.message})"
        else -> "${e.javaClass.simpleName}: ${e.message}"
    }

    /**
     * Testa, sem enviar vídeo nenhum, se o acesso do app pode enviar vídeos e criar
     * listas no VK: pede um endereço de envio (video.save) e apaga a reserva na hora;
     * cria uma lista privada de teste e apaga. Devolve o relatório.
     */
    fun testarEnvio(ctx: Context): String {
        val sb = StringBuilder("TESTE DE ENVIO AO VK — Meu Player ${runCatching { versaoApp(ctx) }.getOrDefault("?")}\n")
        sb.append(java.text.SimpleDateFormat("dd/MM/yyyy HH:mm", java.util.Locale("pt", "BR")).format(java.util.Date())).append("\n\n")
        fun l(t: String) { sb.append(t).append('\n') }
        appCtx = ctx.applicationContext
        val dono = usuario(ctx)
        l("1. Login: " + (dono?.let { "ok (conta $it)" } ?: "não encontrado — abra o VK Vídeo na aba Site"))
        if (dono == null) return sb.toString()

        // 2. reservar um envio (sem mandar arquivo) e apagar a reserva
        var podeEnviar = false
        for (base in listOf(API, "https://api.vk.ru/method")) {
            val nome = if (base == API) "api.vkvideo.ru" else "api.vk.ru"
            try {
                val r = chamar(ctx, "video.save", mapOf("name" to "Teste do Meu Player (apagar)", "description" to "Teste automático — pode apagar",
                    "privacy_view" to "only_me", "privacy_comment" to "only_me", "is_private" to "1", "wallpost" to "0", "no_comments" to "1"), base = base)
                val resp = r.optJSONObject("response")
                val url = resp?.optString("upload_url").orEmpty()
                val vid = resp?.optLong("video_id") ?: 0L
                l("2. Endereço de envio ($nome): " + if (url.startsWith("http")) "OK  →  ${semAssinatura(url)}" else "veio sem endereço: ${resp?.toString()?.take(200)}")
                l("   campos da resposta: " + (resp?.keys()?.asSequence()?.joinToString(", ") ?: "—"))
                if (url.startsWith("http")) podeEnviar = true
                if (vid > 0) {
                    val del = runCatching { chamar(ctx, "video.delete", mapOf("video_id" to "$vid", "owner_id" to (resp?.optLong("owner_id")?.takeIf { it != 0L }?.toString() ?: dono)), base = base) }
                    l("   reserva de teste apagada: " + del.fold({ "ok" }, { "não (${resumoErro(it)}) — apague \"Teste do Meu Player\" no VK" }))
                }
                if (podeEnviar) break
            } catch (e: Exception) {
                l("2. Endereço de envio ($nome): RECUSADO — ${resumoErro(e)}")
            }
        }

        // 3. criar e apagar uma lista privada
        try {
            val r = chamar(ctx, "video.addAlbum", mapOf("title" to "Meu Player · teste (apagar)", "privacy" to "only_me"))
            val id = r.optJSONObject("response")?.optLong("album_id") ?: r.optLong("response")
            l("3. Criar lista privada: " + if (id > 0) "OK (lista $id)" else "resposta inesperada: ${r.toString().take(200)}")
            if (id > 0) {
                val del = runCatching { chamar(ctx, "video.deleteAlbum", mapOf("album_id" to "$id")) }
                l("   lista de teste apagada: " + del.fold({ "ok" }, { "não (${resumoErro(it)}) — apague \"Meu Player · teste\" no VK" }))
            }
        } catch (e: Exception) {
            l("3. Criar lista privada: RECUSADO — ${resumoErro(e)}")
        }

        // 4. ler as listas (para escolher o destino)
        l("4. Ler suas listas: " + runCatching {
            chamar(ctx, "video.getAlbums", mapOf("owner_id" to dono, "count" to "1")).optJSONObject("response")?.optInt("count")
        }.fold({ "ok ($it listas)" }, { "RECUSADO — ${resumoErro(it)}" }))

        l("")
        l(if (podeEnviar) "CONCLUSÃO: dá para enviar os downloads ao VK com o acesso atual."
          else "CONCLUSÃO: o acesso atual não permite enviar. Próximo passo: investigar o envio pelo site do VK.")
        return sb.toString()
    }

    /** Cabeçalhos para o servidor de vídeo do VK. */
    fun cabecalhos(ctx: Context): Map<String, String> = mapOf("User-Agent" to ua(ctx), "Referer" to "$SITE/", "Origin" to SITE)

    fun ehHostVideo(host: String) = host.endsWith("okcdn.ru") || host.endsWith("vkuser.net") || host.endsWith("userapi.com") || host.endsWith("vk-cdn.net")
}
