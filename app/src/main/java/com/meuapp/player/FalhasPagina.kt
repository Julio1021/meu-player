package com.meuapp.player

import android.content.Context
import android.net.http.SslError
import org.json.JSONArray
import org.json.JSONObject

/**
 * O que não carregou nas páginas da aba Site (um arquivo de visual, uma imagem, um script):
 * qual servidor e por quê. Mostrado na Saúde dos sites — é assim que se descobre, por exemplo,
 * que um site aparece "sem visual" porque o celular recusou o certificado do servidor dele.
 */
object FalhasPagina {
    class Falha(val quando: Long, val servidor: String, val pagina: String, val tipo: String, val detalhe: String)

    const val CERTIFICADO = "certificado"
    const val REDE = "rede"
    const val ERRO = "erro"
    /** Erro informado pela própria página (programação do site), ex.: "x.at is not a function". */
    const val PAGINA = "pagina"

    private const val MAX = 80
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("site_falhas", Context.MODE_PRIVATE)

    @Synchronized
    fun anotar(ctx: Context, servidor: String?, pagina: String?, tipo: String, detalhe: String) {
        val s = servidor?.takeIf { it.isNotBlank() } ?: return
        val agora = System.currentTimeMillis()
        val a = runCatching { JSONArray(prefs(ctx).getString("lista", "[]")) }.getOrDefault(JSONArray())
        // o mesmo servidor com o mesmo problema há pouco: só atualiza a hora (uma página pede dezenas de arquivos)
        for (i in a.length() - 1 downTo maxOf(0, a.length() - 10)) {
            val o = a.optJSONObject(i) ?: continue
            // erros da página: cada mensagem diferente conta (são eles que dizem o que falta no navegador)
            val mesmo = o.optString("s") == s && o.optString("k") == tipo && (tipo != PAGINA || o.optString("d") == detalhe.take(160))
            if (mesmo && agora - o.optLong("t") < 10 * 60_000L) {
                o.put("t", agora).put("p", pagina ?: o.optString("p")).put("n", o.optInt("n", 1) + 1)
                prefs(ctx).edit().putString("lista", a.toString()).apply()
                return
            }
        }
        a.put(JSONObject().put("t", agora).put("s", s).put("p", pagina ?: "").put("k", tipo).put("d", detalhe.take(160)).put("n", 1))
        val sobra = JSONArray(); val ini = maxOf(0, a.length() - MAX)
        for (i in ini until a.length()) sobra.put(a.get(i))
        prefs(ctx).edit().putString("lista", sobra.toString()).apply()
        if (tipo == CERTIFICADO) Registro.info(ctx, "Site", "certificado recusado: $s ($detalhe) na página $pagina")
    }

    /** Falhas das últimas [horas] horas, da mais nova para a mais antiga. */
    fun recentes(ctx: Context, horas: Int = 24): List<Falha> {
        val limite = System.currentTimeMillis() - horas * 3600_000L
        val a = runCatching { JSONArray(prefs(ctx).getString("lista", "[]")) }.getOrDefault(JSONArray())
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }.filter { it.optLong("t") >= limite }
            .map { Falha(it.optLong("t"), it.optString("s"), it.optString("p"), it.optString("k"), it.optString("d")) }
            .reversed()
    }

    private val RASTREADORES = listOf("googletagmanager.com", "google-analytics.com", "googleadservices.com", "doubleclick.net",
        "facebook.net", "facebook.com", "connect.facebook.net", "hotjar.com", "clarity.ms", "tiktok.com", "analytics.tiktok.com",
        "criteo.com", "taboola.com", "outbrain.com", "bing.com", "linkedin.com", "snap.licdn.com", "mc.yandex.ru", "top-fwz1.mail.ru",
        "googlesyndication.com", "adservice.google.com", "pinterest.com", "twitter.com", "ads-twitter.com", "segment.io", "mixpanel.com")

    /** Rastreador/anúncio: falha dele não atrapalha a página (e muitas vezes é o bloqueio de anúncios). */
    fun ehRastreador(servidor: String): Boolean =
        RASTREADORES.any { servidor == it || servidor.endsWith(".$it") } || SiteOpcoes.ehAnuncio(servidor)

    /** Motivo legível de um erro de certificado do navegador. */
    fun motivoSsl(e: SslError?): String = when (e?.primaryError) {
        SslError.SSL_UNTRUSTED -> "certificado de uma autoridade que o celular não conhece"
        SslError.SSL_EXPIRED -> "certificado vencido"
        SslError.SSL_IDMISMATCH -> "certificado de outro endereço"
        SslError.SSL_NOTYETVALID -> "certificado ainda não válido (confira a data do celular)"
        SslError.SSL_DATE_INVALID -> "data inválida (confira a data e a hora do celular)"
        else -> "certificado inválido"
    }
}
