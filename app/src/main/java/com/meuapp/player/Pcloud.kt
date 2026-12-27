package com.meuapp.player

import android.content.Context
import android.net.Uri
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Conta do pCloud: login pelo site oficial (OAuth, funciona com verificação em
 * duas etapas), envio de arquivos para a pasta /Meu Player e link para tocar.
 */
object Pcloud {

    /** App cadastrado no pCloud (o mesmo do player-pcloud). */
    const val CLIENT_ID = "raVzkVA4chb"
    const val RETORNO = "pace-pcloud://oauth"
    const val PASTA = "/Meu Player"

    fun urlLogin(): String = "https://my.pcloud.com/oauth2/authorize?client_id=$CLIENT_ID" +
        "&response_type=token&redirect_uri=" + URLEncoder.encode(RETORNO, "UTF-8")

    /** Endereço do login para abrir fora do app: leva uma senha de uso único, conferida na volta ([voltaValida]). */
    fun urlLoginFora(ctx: Context): String {
        val estado = java.util.UUID.randomUUID().toString().replace("-", "")
        prefs(ctx).edit().putString("estado", estado).putLong("estado_em", System.currentTimeMillis()).apply()
        return urlLogin() + "&state=" + estado
    }

    /** A volta do navegador é de um login que este app pediu há pouco (e só vale uma vez): outro app não conecta outra conta. */
    fun voltaValida(ctx: Context, link: String): Boolean {
        val p = prefs(ctx)
        val estado = p.getString("estado", null) ?: return false
        val valida = System.currentTimeMillis() - p.getLong("estado_em", 0) in 0..3_600_000L && estadoDoLink(link) == estado
        if (valida) p.edit().remove("estado").remove("estado_em").apply()
        return valida
    }

    internal fun estadoDoLink(link: String): String? =
        if (!link.startsWith(RETORNO)) null else Regex("[#?&]state=([^&#]+)").find(link)?.groupValues?.get(1)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("pcloud", Context.MODE_PRIVATE)

    fun conectado(ctx: Context) = prefs(ctx).getString("token", null) != null
    fun email(ctx: Context) = prefs(ctx).getString("email", null)
    fun auto(ctx: Context) = prefs(ctx).getBoolean("auto", true)
    fun apagar(ctx: Context) = prefs(ctx).getBoolean("apagar", false)
    fun configurou(ctx: Context) = prefs(ctx).getBoolean("configurou", false)

    fun definir(ctx: Context, auto: Boolean, apagar: Boolean) {
        prefs(ctx).edit().putBoolean("auto", auto).putBoolean("apagar", apagar).putBoolean("configurou", true).apply()
    }

    fun desconectar(ctx: Context) {
        prefs(ctx).edit().remove("token").remove("host").remove("email").remove("pasta")
            .remove("auth_site").remove("host_site").apply()
    }

    private fun host(ctx: Context) = prefs(ctx).getString("host", "api.pcloud.com")!!
    private fun token(ctx: Context) = prefs(ctx).getString("token", null) ?: throw IOException("Conecte o pCloud primeiro.")

    /** Lê o retorno do login: "pace-pcloud://oauth#access_token=...&hostname=...". Rodar fora da thread principal. */
    fun concluirLogin(ctx: Context, link: String) {
        val frag = link.substringAfter('#', link.substringAfter('?', ""))
        val p = frag.split('&').mapNotNull {
            val i = it.indexOf('=')
            if (i > 0) it.substring(0, i) to Uri.decode(it.substring(i + 1)) else null
        }.toMap()
        p["error"]?.let { throw IOException("O pCloud recusou o acesso ($it).") }
        val t = p["access_token"] ?: throw IOException("O pCloud não devolveu o acesso. Tente de novo.")
        var h = p["hostname"]
        if (h == null || !h.endsWith("pcloud.com")) h = if (p["locationid"] == "2") "eapi.pcloud.com" else "api.pcloud.com"
        var ultimo: Exception? = null
        for (x in listOf(h, if (h == "api.pcloud.com") "eapi.pcloud.com" else "api.pcloud.com")) {
            try {
                val r = chamar(x, "userinfo", mapOf("access_token" to t))
                prefs(ctx).edit().putString("token", t).putString("host", x)
                    .putString("email", r.optString("email")).remove("pasta").apply()
                return
            } catch (e: Exception) { ultimo = e }
        }
        throw IOException("Não consegui confirmar o login no pCloud (${ultimo?.message}).")
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun chamar(host: String, metodo: String, params: Map<String, String>): JSONObject {
        val q = params.entries.joinToString("&") { "${it.key}=${enc(it.value)}" }
        val c = URL("https://$host/$metodo?$q").openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 20_000
            c.readTimeout = 30_000
            val txt = (if (c.responseCode in 200..299) c.inputStream else c.errorStream)?.use { String(it.readBytes()) }
                ?: throw IOException("pCloud sem resposta (HTTP ${c.responseCode})")
            return verificar(JSONObject(txt))
        } finally {
            c.disconnect()
        }
    }

    /** O pCloud pediu login (acesso vencido ou sem permissão para o método). */
    class Sessao(msg: String) : IOException(msg)

    private fun verificar(r: JSONObject): JSONObject {
        val res = r.optInt("result", -1)
        if (res in setOf(1000, 2000, 2094, 2095)) throw Sessao("O login do pCloud expirou. Conecte de novo em Meus downloads.")
        if (res != 0) {
            val msg = when (res) {
                1000, 2000, 2094, 2095 -> "O login do pCloud expirou. Conecte de novo em Meus downloads."
                2008 -> "Seu pCloud está sem espaço."
                else -> "pCloud: ${r.optString("error", "erro $res")}"
            }
            throw IOException(msg)
        }
        return r
    }

    private fun chamar(ctx: Context, metodo: String, params: Map<String, String> = emptyMap()) =
        chamar(host(ctx), metodo, params + ("access_token" to token(ctx)))

    private fun pastaId(ctx: Context): Long {
        val salvo = prefs(ctx).getLong("pasta", -1)
        if (salvo >= 0) return salvo
        val r = chamar(ctx, "createfolderifnotexists", mapOf("path" to PASTA))
        val id = r.getJSONObject("metadata").getLong("folderid")
        prefs(ctx).edit().putLong("pasta", id).apply()
        return id
    }

    /** Envia o arquivo e devolve o id dele no pCloud. Rodar fora da thread principal. */
    fun enviar(ctx: Context, uri: Uri, nome: String, progresso: (Int) -> Unit, cancelado: () -> Boolean): Long {
        val tamanho = ctx.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize }
            ?: throw IOException("Arquivo não encontrado no celular.")
        val pasta = try { pastaId(ctx) } catch (e: IOException) {
            // pasta pode ter sido apagada no pCloud: tenta recriar
            prefs(ctx).edit().remove("pasta").apply(); pastaId(ctx)
        }
        val limite = "----MeuPlayer" + System.currentTimeMillis()
        val cabeca = ("--$limite\r\nContent-Disposition: form-data; name=\"file\"; filename=\"" +
            nome.replace("\"", "'") + "\"\r\nContent-Type: application/octet-stream\r\n\r\n").toByteArray()
        val pe = "\r\n--$limite--\r\n".toByteArray()

        val url = "https://${host(ctx)}/uploadfile?access_token=${enc(token(ctx))}&folderid=$pasta" +
            "&nopartial=1&renameifexists=1"
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 20_000
            c.readTimeout = 10 * 60_000
            c.doOutput = true
            c.requestMethod = "POST"
            c.setRequestProperty("Content-Type", "multipart/form-data; boundary=$limite")
            c.setFixedLengthStreamingMode(cabeca.size + tamanho + pe.size)
            c.outputStream.use { out ->
                out.write(cabeca)
                val inp: InputStream = ctx.contentResolver.openInputStream(uri) ?: throw IOException("Arquivo não encontrado no celular.")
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
                            progresso(if (tamanho > 0) (enviados * 100 / tamanho).toInt() else 0)
                        }
                    }
                }
                out.write(pe)
            }
            val txt = (if (c.responseCode in 200..299) c.inputStream else c.errorStream)?.use { String(it.readBytes()) }
                ?: throw IOException("pCloud sem resposta (HTTP ${c.responseCode})")
            val r = verificar(JSONObject(txt))
            val meta = r.getJSONArray("metadata").getJSONObject(0)
            return meta.getLong("fileid")
        } finally {
            c.disconnect()
        }
    }

    /** Renomeia um arquivo no pCloud. Rodar fora da thread principal. */
    fun renomear(ctx: Context, fileid: Long, nome: String) {
        chamar(ctx, "renamefile", mapOf("fileid" to fileid.toString(), "toname" to nome))
    }

    // ---------------------------------------------------------------- chave do site (conversão de vídeo)

    /**
     * O acesso do login pelo app (OAuth) não inclui a conversão de vídeo do pCloud
     * (gethlslink/getvideolink respondem "login necessário"). A chave de sessão do site
     * ("auth", cookie pcauth de my.pcloud.com) tem o mesmo acesso do site — inclusive a conversão.
     */
    class PrecisaSite : IOException("Para converter vídeos, o pCloud pede para entrar uma vez no site dele.")

    fun temChaveSite(ctx: Context) = prefs(ctx).getString("auth_site", null) != null

    /** Confere a chave no pCloud (EUA ou Europa) e guarda. Rodar fora da thread principal. */
    fun entrarComChaveDoSite(ctx: Context, chave: String, hostVisto: String? = null): Boolean {
        val hosts = listOfNotNull(hostVisto?.takeIf { it.endsWith("pcloud.com") && "api" in it }, host(ctx), "api.pcloud.com", "eapi.pcloud.com").distinct()
        for (h in hosts) {
            val ok = runCatching { chamar(h, "userinfo", mapOf("auth" to chave)) }.getOrNull() ?: continue
            prefs(ctx).edit().putString("auth_site", chave).putString("host_site", h).apply()
            if (email(ctx) == null) prefs(ctx).edit().putString("email", ok.optString("email")).apply()
            Registro.info(ctx, "pCloud", "conversão de vídeo liberada (login do site)")
            return true
        }
        return false
    }

    /** Tenta a chave que o site deixou nos cookies do app (quem já entrou no site pelo app). */
    fun chaveDosCookies(ctx: Context): Boolean {
        val cm = android.webkit.CookieManager.getInstance()
        val vistos = listOf("https://my.pcloud.com", "https://www.pcloud.com", "https://pcloud.com", "https://e.pcloud.com")
            .mapNotNull { cm.getCookie(it) }
            .flatMap { ck -> Regex("(?:^|;\\s*)pcauth=([^;]+)").findAll(ck).map { Uri.decode(it.groupValues[1]) }.toList() }
            .distinct()
        return vistos.any { entrarComChaveDoSite(ctx, it) }
    }

    /**
     * Métodos de conversão de vídeo: com a chave do site; sem ela, tenta pelo acesso do
     * app e, se o pCloud pedir login, avisa que é preciso entrar no site ([PrecisaSite]).
     */
    fun apiConversao(ctx: Context, metodo: String, params: Map<String, String>): JSONObject {
        fun pelaChave(): JSONObject? {
            val chave = prefs(ctx).getString("auth_site", null) ?: return null
            val h = prefs(ctx).getString("host_site", null) ?: host(ctx)
            return try {
                chamar(h, metodo, params + ("auth" to chave))
            } catch (e: Sessao) {
                // a sessão do site acabou: esquece a chave
                prefs(ctx).edit().remove("auth_site").remove("host_site").apply()
                Registro.info(ctx, "pCloud", "o login do site expirou; a conversão pede entrar de novo")
                null
            }
        }
        pelaChave()?.let { return it }
        return try {
            chamar(ctx, metodo, params)
        } catch (e: Sessao) {
            // quem já entrou no site pelo app: usa a chave dos cookies, sem pedir nada
            if (chaveDosCookies(ctx)) pelaChave()?.let { return it }
            throw PrecisaSite()
        }
    }

    /** Chamada à API com o login salvo (leitura das pastas dos cursos). Rodar fora da thread principal. */
    fun api(ctx: Context, metodo: String, params: Map<String, String> = emptyMap()) = chamar(ctx, metodo, params)

    /** Link temporário para tocar o arquivo direto do pCloud. Rodar fora da thread principal. */
    fun link(ctx: Context, fileid: Long): String {
        val r = chamar(ctx, "getfilelink", mapOf("fileid" to fileid.toString()))
        val hosts = r.getJSONArray("hosts")
        return "https://" + hosts.getString(0) + r.getString("path")
    }
}
