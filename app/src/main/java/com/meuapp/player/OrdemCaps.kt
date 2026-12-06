package com.meuapp.player

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Organização dos capítulos (playlists) de cada curso, guardada no aparelho:
 * modo de ordem (original do site, minha ordem, assistidas recentemente, A–Z),
 * a ordem manual, as fixadas no topo e as ocultas. Capítulos novos que o site
 * acrescentar entram no fim da ordem manual, na ordem do site.
 */
object OrdemCaps {
    const val ORIGINAL = "original"
    const val MANUAL = "manual"
    const val RECENTES = "recentes"
    const val AZ = "az"
    val modos = arrayOf(ORIGINAL, MANUAL, RECENTES, AZ)

    fun nome(m: String) = when (m) {
        MANUAL -> "Minha ordem"
        RECENTES -> "Assistidas recentemente"
        AZ -> "A–Z"
        else -> "Original do site"
    }
    fun curto(m: String) = when (m) { MANUAL -> "Minha ordem"; RECENTES -> "Recentes"; AZ -> "A–Z"; else -> "Original" }

    class Config(var modo: String, val manual: MutableList<String>, val fixadas: MutableList<String>, val ocultas: MutableSet<String>)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("ordem_caps", Context.MODE_PRIVATE)

    private fun lista(a: JSONArray?) = (0 until (a?.length() ?: 0)).mapNotNull { a!!.optString(it).takeIf { s -> s.isNotBlank() } }

    fun ler(ctx: Context, slug: String): Config {
        val o = runCatching { JSONObject(prefs(ctx).getString(slug, "{}")!!) }.getOrElse { JSONObject() }
        return Config(o.optString("modo", ORIGINAL).takeIf { it in modos } ?: ORIGINAL,
            lista(o.optJSONArray("manual")).toMutableList(), lista(o.optJSONArray("fixadas")).toMutableList(),
            lista(o.optJSONArray("ocultas")).toMutableSet())
    }

    fun salvar(ctx: Context, slug: String, c: Config) {
        prefs(ctx).edit().putString(slug, JSONObject().put("modo", c.modo).put("manual", JSONArray(c.manual.distinct()))
            .put("fixadas", JSONArray(c.fixadas.distinct())).put("ocultas", JSONArray(c.ocultas.toList())).toString()).apply()
    }

    private fun semAcento(t: String) = java.text.Normalizer.normalize(t, java.text.Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "").lowercase()

    /** Comparação "natural": "Aula 2" antes de "Aula 10". */
    private val natural = Comparator<String> { a, b ->
        val ra = Regex("\\d+|\\D+").findAll(semAcento(a)).map { it.value }.toList()
        val rb = Regex("\\d+|\\D+").findAll(semAcento(b)).map { it.value }.toList()
        for (i in 0 until minOf(ra.size, rb.size)) {
            val x = ra[i]; val y = rb[i]
            val nx = x.toBigIntegerOrNull(); val ny = y.toBigIntegerOrNull()
            val r = if (nx != null && ny != null) nx.compareTo(ny) else x.compareTo(y)
            if (r != 0) return@Comparator r
        }
        ra.size - rb.size
    }

    /** Ordem manual completa: a salva (só ids que existem) + os capítulos novos no fim, na ordem do site. */
    fun manualCompleta(c: Config, caps: List<CapituloCurso>): List<String> {
        val existem = caps.map { it.chapterId }
        val set = existem.toSet()
        val salva = c.manual.filter { it in set }.distinct()
        return salva + existem.filter { it !in salva }
    }

    /** Capítulos na ordem do modo escolhido ([recencia]: id → momento em que foi assistido por último). */
    fun ordenar(caps: List<CapituloCurso>, c: Config, recencia: Map<String, Long>): List<CapituloCurso> = when (c.modo) {
        MANUAL -> manualCompleta(c, caps).let { ids -> val por = caps.associateBy { it.chapterId }; ids.mapNotNull { por[it] } }
        RECENTES -> caps.withIndex().sortedWith(compareByDescending<IndexedValue<CapituloCurso>> { recencia[it.value.chapterId] ?: 0L }
            .thenBy { it.index }).map { it.value }
        AZ -> caps.sortedWith(compareBy(natural) { it.nome })
        else -> caps
    }
}
