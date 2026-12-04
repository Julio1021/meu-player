package com.meuapp.player

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Sincroniza o "assistido" e a posição dos vídeos com o site do Estratégia Concursos,
 * do mesmo jeito que o próprio site faz:
 *  - concluir/desmarcar: PUT /api/aluno/aula/{aula}/video/{video}/visualizar {"visualizado": true|false}
 *  - posição:            PUT /api/aluno/aula/{aula}/video/{video}/posicao {"posicao": segundos, "resolucao": "…"}
 * No sentido contrário, ao ler uma aula do site, o que estiver marcado lá aparece no app.
 */
object SyncSite {
    private const val EC_API = "https://api.estrategiaconcursos.com.br"
    private val rede = Executors.newSingleThreadExecutor()
    private val ultimaPosicao = ConcurrentHashMap<String, Long>()

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("sync_site", Context.MODE_PRIVATE)
    fun ativo(ctx: Context) = prefs(ctx).getBoolean("ativo", true)
    fun definir(ctx: Context, v: Boolean) = prefs(ctx).edit().putBoolean("ativo", v).apply()

    /** Aula (no site) de cada vídeo do Concursos: "ec-325755" → "2289395". */
    private fun aulaDe(ctx: Context, videoId: String): String? = prefs(ctx).getString("a_$videoId", null)

    private fun numero(videoId: String) = videoId.removePrefix("ec-").takeIf { it.isNotBlank() && it.all(Char::isDigit) }

    // ---------- app → site

    /** Chamado quando o app marca/desmarca um vídeo como concluído. */
    fun aoMarcar(ctx: Context, videoId: String, concluido: Boolean) {
        if (!videoId.startsWith("ec-") || !ativo(ctx)) return
        val aula = aulaDe(ctx, videoId) ?: return
        val video = numero(videoId) ?: return
        val app = ctx.applicationContext
        rede.execute { put(app, "$EC_API/api/aluno/aula/$aula/video/$video/visualizar", JSONObject().put("visualizado", concluido)) }
    }

    /** Chamado quando a posição muda (envia no máximo a cada 20 s de vídeo, como o site). */
    fun aoPosicao(ctx: Context, videoId: String, posMs: Long) {
        if (!videoId.startsWith("ec-") || !ativo(ctx)) return
        val seg = posMs / 1000
        val antes = ultimaPosicao[videoId]
        if (antes != null && kotlin.math.abs(seg - antes) < 20) return
        ultimaPosicao[videoId] = seg
        val aula = aulaDe(ctx, videoId) ?: return
        val video = numero(videoId) ?: return
        val app = ctx.applicationContext
        rede.execute { put(app, "$EC_API/api/aluno/aula/$aula/video/$video/posicao", JSONObject().put("posicao", seg).put("resolucao", "720p")) }
    }

    private fun put(ctx: Context, url: String, corpo: JSONObject) {
        runCatching {
            val c = URL(url).openConnection() as HttpURLConnection
            try {
                c.requestMethod = "PUT"; c.doOutput = true
                c.connectTimeout = 15_000; c.readTimeout = 20_000
                CursoApi.cabecalhosPara(ctx, url).forEach { (k, v) -> c.setRequestProperty(k, v) }
                c.setRequestProperty("Content-Type", "application/json")
                c.setRequestProperty("Accept", "application/json")
                c.outputStream.use { it.write(corpo.toString().toByteArray()) }
                c.responseCode   // 401/403: sem login no site — fica para a próxima vez
            } finally { c.disconnect() }
        }
    }

    // ---------- site → app

    /**
     * Lê os dados de uma aula do site: guarda a aula de cada vídeo e, se os dados
     * acabaram de vir da internet ([fresco]), traz para o app o que está marcado lá
     * (e manda para o site o que só está concluído no app).
     */
    fun aulaEc(ctx: Context, aula: String, json: String, fresco: Boolean) {
        val videos = runCatching { listaVideos(JSONObject(json)) }.getOrNull() ?: return
        val ed = prefs(ctx).edit()
        val estados = ArrayList<Triple<String, Boolean?, Long?>>()
        for (i in 0 until videos.length()) {
            val v = videos.optJSONObject(i) ?: continue
            val bruto = v.opt("id")?.toString()?.takeIf { it.isNotBlank() && it != "null" } ?: continue
            val id = "ec-$bruto"
            ed.putString("a_$id", aula)
            estados += Triple(id, visto(v), posicao(v))
        }
        ed.apply()
        if (!fresco || !ativo(ctx)) return
        for ((id, noSite, pos) in estados) {
            val local = Progresso.de(ctx, id)
            when {
                noSite == true && !local.concluido -> Progresso.marcar(ctx, id, true, doSite = true)
                noSite == false && local.concluido -> aoMarcar(ctx, id, true)
            }
            // o site parou mais adiante: continua de lá
            if (pos != null && pos > 5 && !local.concluido && noSite != true && pos * 1000 > local.posicao + 10_000)
                Progresso.posicao(ctx, id, pos * 1000, local.duracao, doSite = true)
        }
    }

    private fun listaVideos(o: JSONObject): JSONArray? {
        val d = o.optJSONObject("data") ?: o
        d.optJSONArray("videos")?.let { return it }
        var achado: JSONArray? = null
        fun andar(x: Any?) {
            if (achado != null) return
            when (x) {
                is JSONObject -> { x.optJSONArray("videos")?.let { achado = it; return }; x.keys().forEach { andar(x.opt(it)) } }
                is JSONArray -> for (i in 0 until x.length()) andar(x.opt(i))
            }
        }
        andar(d)
        return achado
    }

    /** "visualizado"/"assistido"/"watched" do vídeo no site, se o site informar. */
    private fun visto(v: JSONObject): Boolean? {
        for (k in v.keys()) {
            val kl = k.lowercase()
            if (!(kl.contains("visualiz") || kl.contains("assistid") || kl.contains("watched") || kl.contains("conclu"))) continue
            return when (val x = v.opt(k)) {
                is Boolean -> x
                is Number -> x.toInt() != 0
                is String -> x.equals("true", true) || x == "1" || x.equals("s", true) || x.equals("sim", true)
                else -> null
            }
        }
        return null
    }

    /** Posição (segundos) onde parou no site, se informada. */
    private fun posicao(v: JSONObject): Long? {
        for (k in v.keys()) {
            val kl = k.lowercase()
            if (kl != "posicao" && !kl.startsWith("posicao_") && kl != "position" && kl != "ultima_posicao") continue
            return v.opt(k)?.toString()?.toDoubleOrNull()?.toLong()
        }
        return null
    }
}
