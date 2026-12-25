package com.meuapp.player

import android.content.Context
import android.net.Uri
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Envio dos vídeos baixados para o VK Vídeo, como o envio ao pCloud: cada aula
 * baixada de um curso vai, privada ("só eu"), para uma lista de gravação.
 *
 * Destino: uma lista por capítulo (padrão), uma por curso ou uma lista fixa.
 * As listas são criadas sozinhas (privadas) e os vídeos entram na ordem da aula.
 * Fluxo do VK: video.save (reserva + endereço) → arquivo para o endereço → lista.
 */
object VkEnvio {
    const val POR_CAPITULO = "capitulo"
    const val POR_CURSO = "curso"
    const val FIXA = "fixa"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("vk_envio", Context.MODE_PRIVATE)

    fun auto(ctx: Context) = prefs(ctx).getBoolean("auto", false)
    fun soWifi(ctx: Context) = prefs(ctx).getBoolean("wifi", true)
    fun apagar(ctx: Context) = prefs(ctx).getBoolean("apagar", false)
    fun destino(ctx: Context) = prefs(ctx).getString("destino", POR_CAPITULO) ?: POR_CAPITULO
    fun listaFixa(ctx: Context): Pair<String, String>? {
        val id = prefs(ctx).getString("fixa_id", null) ?: return null
        return id to (prefs(ctx).getString("fixa_nome", null) ?: "Lista $id")
    }

    fun definir(ctx: Context, auto: Boolean = this.auto(ctx), soWifi: Boolean = this.soWifi(ctx), apagar: Boolean = this.apagar(ctx)) =
        prefs(ctx).edit().putBoolean("auto", auto).putBoolean("wifi", soWifi).putBoolean("apagar", apagar).apply()

    fun definirDestino(ctx: Context, destino: String, fixa: Pair<String, String>? = null) {
        val e = prefs(ctx).edit().putString("destino", destino)
        if (fixa != null) e.putString("fixa_id", fixa.first).putString("fixa_nome", fixa.second)
        e.apply()
    }

    fun conectado(ctx: Context) = Vk.usuario(ctx) != null

    /**
     * Com o envio ao VK ligado, os downloads de cursos vêm sempre na melhor
     * qualidade: o VK guarda o arquivo como chegou (nunca melhora depois).
     */
    fun exigeMelhor(ctx: Context, slug: String) = auto(ctx) && conectado(ctx) && !Vk.eh(slug) && !YtSite.eh(slug)

    /** Pode enviar agora (rede)? */
    fun redeOk(ctx: Context) = !soWifi(ctx) || !Qualidade.redeMedida(ctx)

    /** Esta aula vale enviar? (as do próprio VK e do YouTube, não) */
    fun cabe(item: Downloads.Item): Boolean {
        val slug = pedido(item)?.optString("playlist_slug").orEmpty()
        return !Vk.eh(slug) && !Ok.eh(slug) && !YtSite.eh(slug)
    }

    private fun pedido(item: Downloads.Item) = item.pedido?.let { runCatching { JSONObject(it) }.getOrNull() }

    // ---------------------------------------------------------------- listas

    /** Nome da lista de destino desta aula (null = lista fixa). */
    private fun nomeLista(ctx: Context, item: Downloads.Item): String {
        val p = pedido(item)
        val slug = p?.optString("playlist_slug").orEmpty()
        val curso = CursoApi.cursos(ctx).firstOrNull { it.first == slug }?.second?.trim()?.takeIf { it.isNotBlank() }
            ?: p?.optString("origem_nome")?.takeIf { slug.startsWith("arquivo-") && it.isNotBlank() }
            ?: Plataforma.de(slug).nome
        val cap = p?.optString("playlist_nome").orEmpty().trim()
        val nome = when {
            slug.isBlank() -> "Meu Player · avulsos"
            destino(ctx) == POR_CURSO || cap.isBlank() -> curso
            else -> "$curso · $cap"
        }
        return nome.take(120)
    }

    /** Lista do VK para esta aula: a fixa, ou a que o app criou (cria se ainda não existir). */
    private fun listaPara(ctx: Context, item: Downloads.Item): Pair<String, String> {
        if (destino(ctx) == FIXA) listaFixa(ctx)?.let { return it }
        val nome = nomeLista(ctx, item)
        val chave = "lista:" + nome.lowercase()
        prefs(ctx).getString(chave, null)?.let { return it to nome }
        // já existe uma lista com esse nome na conta? usa ela
        runCatching {
            val dono = Vk.usuario(ctx) ?: throw java.io.IOException("Entre no VK Vídeo pela aba Site.")
            var off = 0
            while (off < 1000) {
                val r = Vk.chamar(ctx, "video.getAlbums", mapOf("owner_id" to dono, "count" to "100", "offset" to "$off", "need_system" to "0"))
                    .optJSONObject("response") ?: break
                val its = r.optJSONArray("items") ?: break
                for (i in 0 until its.length()) {
                    val a = its.optJSONObject(i) ?: continue
                    if (a.optString("title").trim().equals(nome, ignoreCase = true)) {
                        val id = a.optLong("id").toString()
                        prefs(ctx).edit().putString(chave, id).apply()
                        return id to nome
                    }
                }
                off += its.length()
                if (its.length() == 0 || off >= r.optInt("count")) break
            }
        }
        val r = Vk.chamar(ctx, "video.addAlbum", mapOf("title" to nome, "privacy" to "only_me"))
        val id = (r.optJSONObject("response")?.optLong("album_id") ?: r.optLong("response")).takeIf { it > 0 }
            ?: throw IOException("O VK não criou a lista \"$nome\".")
        prefs(ctx).edit().putString(chave, id.toString()).apply()
        return id.toString() to nome
    }

    private fun esquecerLista(ctx: Context, item: Downloads.Item) {
        prefs(ctx).edit().remove("lista:" + nomeLista(ctx, item).lowercase()).apply()
    }

    // ---------------------------------------------------------------- envio

    /** [pendente]: o VK ainda estava processando o vídeo e a entrada na lista ficou para daqui a pouco. */
    class Resultado(val chave: String, val lista: String, val pendente: Boolean = false)

    /**
     * Envia o arquivo [uri] da aula [item] e põe na lista certa. Devolve "dono_id"
     * do vídeo no VK. Rodar fora da thread principal.
     */
    fun enviar(ctx: Context, item: Downloads.Item, uri: Uri, progresso: (Int) -> Unit, cancelado: () -> Boolean): Resultado {
        val dono = Vk.usuario(ctx) ?: throw IOException("Entre no VK Vídeo pela aba Site primeiro.")
        val tamanho = ctx.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize }
            ?: throw IOException("O arquivo não está mais no celular.")
        val (lista, nomeLista) = listaPara(ctx, item)

        // 1) reserva o vídeo (privado) e pega o endereço de envio
        val r = Vk.chamar(ctx, "video.save", mapOf(
            "name" to item.titulo.take(120), "description" to "Enviado pelo Meu Player",
            "privacy_view" to "only_me", "privacy_comment" to "only_me", "is_private" to "1",
            "wallpost" to "0", "no_comments" to "1", "album_id" to lista
        )).optJSONObject("response") ?: throw IOException("O VK não deu o endereço de envio.")
        val url = r.optString("upload_url").takeIf { it.startsWith("http") } ?: throw IOException("O VK não deu o endereço de envio.")
        val vid = r.optLong("video_id")
        val vdono = r.optLong("owner_id").takeIf { it != 0L }?.toString() ?: dono

        // 2) manda o arquivo
        try {
            subir(ctx, url, uri, nomeArquivo(item), tamanho, progresso, cancelado)
        } catch (e: Exception) {
            // envio falhou: apaga a reserva para não deixar vídeo vazio na conta
            runCatching { Vk.chamar(ctx, "video.delete", mapOf("video_id" to "$vid", "owner_id" to vdono)) }
            throw e
        }

        // 3) garante que está na lista. O album_id do video.save quase sempre já resolve; logo depois
        // do envio o VK ainda está processando o vídeo e o addToAlbum responde "erro 10" (falha
        // interna) — então primeiro confere, e só se não estiver tenta pôr. Não deu: fica anotado
        // e o app põe na lista na próxima oportunidade (próximo envio ou volta da rede).
        var pendente = false
        if (estaNaLista(ctx, dono, vdono, vid, lista) != true) {
            val naLista = runCatching {
                Vk.chamar(ctx, "video.addToAlbum", mapOf("target_id" to dono, "album_ids" to lista, "owner_id" to vdono, "video_id" to "$vid"),
                    insistir = 2, anotar = false)
            }
            naLista.exceptionOrNull()?.let { e ->
                // lista apagada no VK: cria de novo e tenta mais uma vez
                if (destino(ctx) != FIXA && (e.message ?: "").contains("album", true)) {
                    esquecerLista(ctx, item)
                    val nova = runCatching { listaPara(ctx, item).first }.getOrNull()
                    if (nova != null && runCatching {
                            Vk.chamar(ctx, "video.addToAlbum", mapOf("target_id" to dono, "album_ids" to nova, "owner_id" to vdono, "video_id" to "$vid"))
                        }.isFailure) { anotarFaltaLista(ctx, "${vdono}_$vid", nova); pendente = true }
                } else if (estaNaLista(ctx, dono, vdono, vid, lista) != true) {
                    anotarFaltaLista(ctx, "${vdono}_$vid", lista); pendente = true
                }
            }
        }
        val ultimo = prefs(ctx).getString("ultimo:$lista", null)
        if (ultimo != null) runCatching {
            val (od, ov) = ultimo.split('_', limit = 2)
            Vk.chamar(ctx, "video.reorderVideos", mapOf("target_id" to dono, "album_id" to lista,
                "owner_id" to vdono, "video_id" to "$vid", "after_owner_id" to od, "after_video_id" to ov))
        }
        prefs(ctx).edit().putString("ultimo:$lista", "${vdono}_$vid").apply()
        // aproveita: põe na lista os de envios anteriores que ficaram de fora (já processados a esta altura)
        runCatching { conferirFaltaLista(ctx, exceto = "${vdono}_$vid") }
        return Resultado("${vdono}_$vid", nomeLista, pendente)
    }

    // ---------------------------------------------------------------- vídeos que ainda não entraram na lista

    /** O vídeo já está na lista? null = o VK não respondeu (não dá para saber). */
    private fun estaNaLista(ctx: Context, dono: String, vdono: String, vid: Long, lista: String): Boolean? = runCatching {
        val r = Vk.chamar(ctx, "video.getAlbumsByVideo", mapOf("target_id" to dono, "owner_id" to vdono, "video_id" to "$vid"),
            insistir = 2, anotar = false).opt("response")
        val arr = (r as? org.json.JSONArray) ?: (r as? org.json.JSONObject)?.optJSONArray("items") ?: return@runCatching null
        (0 until arr.length()).any { i ->
            val x = arr.opt(i)
            ((x as? org.json.JSONObject)?.optLong("id")?.toString() ?: x?.toString()) == lista
        }
    }.getOrNull()

    private fun faltam(ctx: Context) = runCatching { org.json.JSONObject(prefs(ctx).getString("faltaLista", "{}")!!) }
        .getOrElse { org.json.JSONObject() }

    private fun anotarFaltaLista(ctx: Context, chave: String, lista: String) = synchronized(this) {
        val f = faltam(ctx)
        f.put(chave, org.json.JSONObject().put("l", lista).put("n", 0))
        prefs(ctx).edit().putString("faltaLista", f.toString()).apply()
    }

    /** Quantos vídeos enviados ainda esperam entrar na lista. */
    fun quantosForaDaLista(ctx: Context) = faltam(ctx).length()

    /**
     * Põe na lista os vídeos que o VK recusou logo depois do envio (ainda processando).
     * Confere antes de pôr; desiste de um vídeo depois de 6 rodadas sem sucesso (e avisa no registro).
     */
    fun conferirFaltaLista(ctx: Context, exceto: String? = null) {
        val dono = Vk.usuario(ctx) ?: return
        val f = synchronized(this) { faltam(ctx) }
        if (f.length() == 0) return
        val resolvidos = ArrayList<String>()
        val desistidos = ArrayList<String>()
        for (chave in f.keys().asSequence().toList()) {
            if (chave == exceto) continue
            val o = f.optJSONObject(chave) ?: continue
            val lista = o.optString("l")
            val (vdono, vidS) = chave.split('_', limit = 2).let { (it.getOrNull(0) ?: "") to (it.getOrNull(1) ?: "") }
            val vid = vidS.toLongOrNull() ?: continue
            val ok = estaNaLista(ctx, dono, vdono, vid, lista) == true || runCatching {
                Vk.chamar(ctx, "video.addToAlbum", mapOf("target_id" to dono, "album_ids" to lista, "owner_id" to vdono, "video_id" to "$vid"),
                    insistir = 2, anotar = false)
            }.isSuccess || estaNaLista(ctx, dono, vdono, vid, lista) == true
            if (ok) resolvidos += chave
            else if (o.optInt("n") + 1 >= 6) desistidos += chave
            else o.put("n", o.optInt("n") + 1)
            Thread.sleep(340)
        }
        synchronized(this) {
            val atual = faltam(ctx)
            for (k in resolvidos + desistidos) atual.remove(k)
            for (k in f.keys()) if (k !in resolvidos && k !in desistidos && atual.has(k)) atual.put(k, f.optJSONObject(k))
            prefs(ctx).edit().putString("faltaLista", atual.toString()).apply()
        }
        if (resolvidos.isNotEmpty()) Registro.info(ctx, "VK", "${resolvidos.size} vídeo(s) enviado(s) antes entraram na lista agora")
        if (desistidos.isNotEmpty()) Registro.erro(ctx, "VK", "${desistidos.size} vídeo(s) enviado(s) não entraram na lista depois de várias tentativas — " +
            "estão na sua conta do VK, em \"Meus vídeos\"; ponha na lista por lá")
    }

    private fun nomeArquivo(item: Downloads.Item) = BaixarService.nomeSeguro(item.titulo) + ".mp4"

    internal fun subir(ctx: Context, url: String, uri: Uri, nome: String, tamanho: Long,
                      progresso: (Int) -> Unit, cancelado: () -> Boolean) {
        val limite = "----MeuPlayerVk" + System.currentTimeMillis()
        val cabeca = ("--$limite\r\nContent-Disposition: form-data; name=\"video_file\"; filename=\"" +
            nome.replace("\"", "'") + "\"\r\nContent-Type: video/mp4\r\n\r\n").toByteArray()
        val pe = "\r\n--$limite--\r\n".toByteArray()
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 20_000
            c.readTimeout = 15 * 60_000
            c.doOutput = true
            c.requestMethod = "POST"
            c.setRequestProperty("Content-Type", "multipart/form-data; boundary=$limite")
            c.setFixedLengthStreamingMode(cabeca.size + tamanho + pe.size)
            c.outputStream.use { out ->
                out.write(cabeca)
                val inp: InputStream = ctx.contentResolver.openInputStream(uri) ?: throw IOException("O arquivo não está mais no celular.")
                inp.use {
                    val buf = ByteArray(256 * 1024)
                    var enviados = 0L
                    var ultima = 0L
                    while (true) {
                        if (cancelado()) throw IOException("cancelado")
                        val n = it.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        enviados += n
                        val agora = System.currentTimeMillis()
                        if (agora - ultima > 1000) {
                            ultima = agora
                            progresso(if (tamanho > 0) (enviados * 100 / tamanho).toInt().coerceAtMost(99) else 0)
                        }
                    }
                }
                out.write(pe)
            }
            val code = c.responseCode
            val txt = (if (code in 200..299) c.inputStream else c.errorStream)?.use { String(it.readBytes()) }.orEmpty()
            if (code !in 200..299) throw IOException("O VK recusou o arquivo (HTTP $code) ${txt.take(160)}")
            // resposta típica: {"size":…,"video_id":…} — erro vem como {"error":…}
            val j = runCatching { JSONObject(txt) }.getOrNull()
            if (j?.has("error") == true) throw IOException("O VK recusou o arquivo: ${j.opt("error").toString().take(160)}")
            progresso(100)
        } finally {
            c.disconnect()
        }
    }

    /** Link para tocar um vídeo que só está no VK (o arquivo já saiu do celular). */
    fun linkParaTocar(ctx: Context, chave: String): String =
        Vk.resolver(ctx, "https://vkvideo.ru/mp/$chave/max.mp4")

    // ---------------------------------------------------------------- ordenar uma lista

    /** Vídeos de uma lista, na ordem em que o VK devolve: (dono, id, título). */
    /**
     * Todos os vídeos de uma lista, na ordem em que o VK os mostra. Vai de 50 em 50 (ou 20) e só para
     * numa página vazia ou sem nada novo — o "count" da resposta às vezes vem menor que a lista.
     */
    internal fun videosDaLista(ctx: Context, dono: String, lista: String): List<Triple<Long, Long, String>> {
        val r0 = ArrayList<Triple<Long, Long, String>>()
        val vistos = HashSet<String>()
        var off = 0
        var informado = -1
        var lote = 50
        while (off < 5000) {
            // o mesmo método que o app usa para abrir a lista (o video.get devolve só parte dela)
            fun pedir() = Vk.chamar(ctx, "video.getFromAlbum", mapOf("owner_id" to dono, "album_id" to lista,
                "count" to "$lote", "offset" to "$off", "extended" to "0")).optJSONObject("response")
            val r = (try { pedir() } catch (e: SemLogin) { throw e } catch (e: java.io.IOException) {
                if (lote == 20) throw e; lote = 20; pedir() }) ?: break
            if (informado < 0) informado = r.optInt("count", -1)
            val its = r.optJSONArray("items") ?: break
            var novos = 0
            for (i in 0 until its.length()) its.optJSONObject(i)?.let { it.optJSONObject("video") ?: it }?.let { v ->
                if (v.optLong("id") != 0L && vistos.add("${v.optLong("owner_id")}_${v.optLong("id")}")) {
                    r0 += Triple(v.optLong("owner_id"), v.optLong("id"), v.optString("title").trim()); novos++
                }
            }
            if (its.length() == 0 || novos == 0) break
            off += its.length()
            Thread.sleep(340)
        }
        Registro.info(ctx, "VK", "lista $lista: ${r0.size} vídeos lidos (VK informou $informado)")
        return r0
    }

    /** Quantos vídeos a própria lista diz ter (para conferir se a leitura veio completa). */
    internal fun tamanhoDaLista(ctx: Context, dono: String, lista: String): Int = runCatching {
        Vk.chamar(ctx, "video.getAlbumById", mapOf("owner_id" to dono, "album_id" to lista))
            .optJSONObject("response")?.optInt("count", -1) ?: -1
    }.getOrDefault(-1)

    /** Resultado da ordenação: vídeos da lista, quantos refeitos e se a conferência final bateu. */
    class Ordenacao(val total: Int, val refeitos: Int, val conferiu: Boolean, val jaEstava: Boolean, val foraDoLugar: Int = refeitos)

    /**
     * Quantos do começo da ordem desejada precisam ser refeitos. Refazer põe o vídeo no topo, então
     * os que não mexem ficam embaixo, na ordem em que já estão: o maior final da ordem desejada que
     * já aparece nessa sequência na lista fica parado. Pega esse final de trás para frente
     * (o jeito guloso acha o maior) — é o mínimo possível de vídeos a mexer.
     */
    internal fun <T> quantosMover(atual: List<T>, desejada: List<T>): Int {
        var j = atual.size - 1
        var i = desejada.size - 1
        while (i >= 0) {
            while (j >= 0 && atual[j] != desejada[i]) j--
            if (j < 0) break
            i--; j--
        }
        return i + 1
    }

    /**
     * Põe os vídeos de uma lista do VK em ordem pelo nome (ordem natural: "Aula 2" antes de
     * "Aula 10"). O app do VK mostra a lista pela data em que cada vídeo entrou nela (o mais
     * novo em cima), então o jeito que funciona em todo lugar é refazer a inclusão: tira e
     * põe de novo cada vídeo, do último para o primeiro — assim o primeiro fica em cima.
     * Nada é apagado: o vídeo continua na conta, só sai e volta para a lista. No fim, confere.
     * Só mexe nos que estão fora do lugar: os que já estão em sequência certa no fim da lista ficam parados.
     */
    fun ordenarLista(ctx: Context, lista: String, crescente: Boolean, progresso: (Int, Int) -> Unit, parar: () -> Boolean): Ordenacao {
        val dono = Vk.usuario(ctx) ?: throw java.io.IOException("Entre no VK Vídeo pela aba Site.")
        val atual = videosDaLista(ctx, dono, lista)
        val tamanho = tamanhoDaLista(ctx, dono, lista)
        // leitura incompleta: ordenar só uma parte embaralharia o resto — melhor não mexer
        if (tamanho > atual.size) {
            Registro.erro(ctx, "VK", "lista $lista: li ${atual.size} de $tamanho vídeos — ordenação cancelada")
            throw java.io.IOException("O VK devolveu só ${atual.size} dos $tamanho vídeos desta lista, então não mexi em nada. Tente de novo em alguns minutos.")
        }
        val desejada = atual.sortedWith(compareBy(PcloudCurso.ordemNatural) { it.third }).let { if (crescente) it else it.reversed() }
        if (atual.size < 2 || desejada == atual) return Ordenacao(atual.size, 0, true, true)
        // só os do começo que estão fora do lugar; os do fim que já estão em sequência certa ficam parados
        val mover = quantosMover(atual.map { it.second to it.first }, desejada.map { it.second to it.first })
        val aRefazer = desejada.take(mover)
        Registro.info(ctx, "VK", "lista $lista: ${atual.size} vídeos, $mover fora do lugar (${atual.size - mover} ficam parados)")
        // do último para o primeiro: cada um entra no topo, empurrando os anteriores para baixo
        var feitos = 0
        for ((n, v) in aRefazer.reversed().withIndex()) {
            if (parar()) break
            progresso(n + 1, aRefazer.size)
            val p = mapOf("target_id" to dono, "album_id" to lista, "owner_id" to "${v.first}", "video_id" to "${v.second}")
            Vk.chamar(ctx, "video.removeFromAlbum", p)
            Thread.sleep(340)
            try {
                Vk.chamar(ctx, "video.addToAlbum", p)
            } catch (e: Exception) {
                // não deixa o vídeo fora da lista: tenta de novo uma vez antes de desistir
                Thread.sleep(1500)
                Vk.chamar(ctx, "video.addToAlbum", p)
            }
            feitos++
            Thread.sleep(340)   // o VK limita os pedidos por segundo
        }
        val depois = runCatching { videosDaLista(ctx, dono, lista) }.getOrDefault(emptyList())
        val conferiu = depois.map { it.second } == desejada.map { it.second }
        Registro.info(ctx, "VK", "lista $lista ordenada pelo nome: ${atual.size} vídeos, $feitos de $mover refeitos · conferência: " +
            if (conferiu) "em ordem" else "ordem diferente (primeiros: ${depois.take(3).joinToString { it.third.take(30) }})")
        return Ordenacao(atual.size, feitos, conferiu, false, mover)
    }

    /** Aulas esperando Wi-Fi (ou cujo envio foi interrompido): manda agora, se a rede permitir. */
    fun retomarPendentes(ctx: Context) {
        if (!conectado(ctx) || !redeOk(ctx)) return
        // vídeos enviados que o VK ainda não tinha posto na lista (fora da thread principal)
        if (quantosForaDaLista(ctx) > 0) Thread { runCatching { conferirFaltaLista(ctx) } }.start()
        // com o envio automático desligado, só os que foram pedidos (ex.: vídeos do Drive "enviar ao VK")
        Downloads.lista(ctx).filter { it.status == Downloads.CONCLUIDO && it.uri != null &&
            (it.vk == "aguardando" || it.vkParado()) && (auto(ctx) || pedido(it)?.optBoolean("enviar_vk") == true) }
            .forEach { BaixarService.enviarVk(ctx, it.id) }
    }
}
