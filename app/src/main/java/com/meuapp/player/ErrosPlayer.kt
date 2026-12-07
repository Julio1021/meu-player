package com.meuapp.player

import android.content.Context
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import org.json.JSONArray
import org.json.JSONObject

/**
 * Registro das falhas do player das playlists (as últimas 20), para entender
 * paradas que acontecem com o app em segundo plano. Fica em Ajustes → Ferramentas.
 */
object ErrosPlayer {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("erros_player", Context.MODE_PRIVATE)

    fun anotar(ctx: Context, p: Player, e: PlaybackException, tentativa: Int, segundoPlano: Boolean, retoma: Boolean) {
        runCatching {
            val causas = mutableListOf<String>()
            var c: Throwable? = e.cause
            while (c != null && causas.size < 4) {
                causas += "${c.javaClass.simpleName}: ${(c.message ?: "").take(160)}"
                c = c.cause
            }
            val item = p.currentMediaItem
            val o = JSONObject()
                .put("t", System.currentTimeMillis())
                .put("codigo", e.errorCodeName)
                .put("causas", JSONArray(causas))
                .put("video", item?.mediaMetadata?.title?.toString() ?: item?.mediaId ?: "?")
                .put("site", ControlesNotif.nomeSite(PlaylistAtual.slug))
                .put("posicao", p.currentPosition / 1000)
                .put("rede", if (Qualidade.redeMedida(ctx)) "dados móveis" else "Wi-Fi")
                .put("fundo", segundoPlano)
                .put("tentativa", tentativa)
                .put("retoma", retoma)
            val a = runCatching { JSONArray(prefs(ctx).getString("lista", "[]")) }.getOrElse { JSONArray() }
            val nova = JSONArray().put(o)
            for (i in 0 until minOf(a.length(), 19)) nova.put(a.get(i))
            prefs(ctx).edit().putString("lista", nova.toString()).apply()
            Registro.erro(ctx, "Player", "${e.errorCodeName} em \"${o.optString("video").take(60)}\" (${o.optString("site")})" +
                (if (segundoPlano) " em 2º plano" else "") + if (retoma) " · retomando (tentativa $tentativa)" else " · parou",
                e.cause)
        }
    }

    fun quantos(ctx: Context) = runCatching { JSONArray(prefs(ctx).getString("lista", "[]")).length() }.getOrDefault(0)

    fun texto(ctx: Context): String {
        val a = runCatching { JSONArray(prefs(ctx).getString("lista", "[]")) }.getOrElse { JSONArray() }
        if (a.length() == 0) return "Nenhuma falha registrada."
        val fmt = java.text.SimpleDateFormat("dd/MM HH:mm:ss", java.util.Locale("pt", "BR"))
        val sb = StringBuilder("Meu Player ${versaoApp(ctx)} — falhas do player (mais recente primeiro)\n")
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            sb.append("\n• ${fmt.format(java.util.Date(o.optLong("t")))} · ${o.optString("site")} · ${o.optString("video")}\n")
            sb.append("  ${o.optString("codigo")} aos ${o.optLong("posicao") / 60}min${o.optLong("posicao") % 60}s · ${o.optString("rede")}" +
                (if (o.optBoolean("fundo")) " · em segundo plano" else "") + "\n")
            o.optJSONArray("causas")?.let { c -> for (j in 0 until c.length()) sb.append("  ${c.optString(j)}\n") }
            sb.append(if (o.optBoolean("retoma")) "  → retomado sozinho (tentativa ${o.optInt("tentativa")})\n" else "  → parou (não deu para retomar)\n")
        }
        return sb.toString()
    }

    fun limpar(ctx: Context) = prefs(ctx).edit().remove("lista").apply()
}
