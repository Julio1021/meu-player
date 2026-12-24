package com.meuapp.player

import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer

/**
 * Organização de uma playlist de "materiais de apoio" do Qconcursos: matéria > tema > vídeos em
 * sequência. O site entrega as aulas de um professor misturadas; aqui elas são arrumadas a partir
 * de um texto (feito com a lista de títulos copiada do app):
 *
 *   === Direito Administrativo ===          (ou "# Direito Administrativo")  → matéria
 *   01. Atos administrativos                (ou "## Atos administrativos")   → tema (vira um capítulo)
 *      007 · Conceito e classificação dos atos administrativos · 16:45   (era 107)   → vídeo
 *
 * Cada vídeo é achado pela posição na lista original ("era 107", conferida pelo título), senão pelo
 * título + duração, senão só pelo título. A lista original nunca é apagada: dá para voltar à ordem
 * do site, e vídeos novos (ou sem lugar no texto) vão para "Sem matéria definida".
 */
object QcOrganizacao {

    /** Um vídeo pedido no texto: posição original (1 = primeiro), título e duração ("16:45"), se vierem. */
    data class Item(val era: Int?, val titulo: String, val duracao: String?)
    data class Tema(val materia: String, val nome: String, val itens: List<Item>)

    /** Resultado de casar o texto com a playlist. */
    data class Casamento(
        val temas: List<Pair<Tema, List<String>>>,   // tema e os ids dos vídeos, na ordem do texto
        val naoAchados: List<String>,                // títulos do texto que não estão na playlist
        val semLugar: Int                            // vídeos da playlist que o texto não citou
    ) {
        val colocados get() = temas.sumOf { it.second.size }
        val materias get() = temas.map { it.first.materia }.distinct()
    }

    const val SEM_MATERIA = "Sem matéria definida"

    private val MATERIA_IGUAIS = Regex("^={2,}\\s*(.+?)\\s*={2,}$")
    private val MATERIA_CERQUILHA = Regex("^#(?!#)\\s*(.+)$")
    private val TEMA_CERQUILHAS = Regex("^#{2,}\\s*(.+)$")
    private val TEMA_NUMERO = Regex("^(\\d{1,3})[.)]\\s+(\\S.*)$")
    private val CONTAGEM = Regex("\\s*\\(\\d+\\s+v[ií]deos?\\)\\s*$", RegexOption.IGNORE_CASE)
    private val ERA = Regex("\\(\\s*era\\s+(\\d+)\\s*\\)\\s*$", RegexOption.IGNORE_CASE)
    private val CONFERIR = Regex("\\s*\\[conferir]\\s*", RegexOption.IGNORE_CASE)
    private val NUMERO_NA_FRENTE = Regex("^\\d{1,4}\\s*·\\s*")
    private val DURACAO_NO_FIM = Regex("\\s*·\\s*(\\d{1,2}:\\d{2}(?::\\d{2})?)\\s*$")

    /** Lê o texto da organização. Linhas antes da primeira matéria (cabeçalho) são ignoradas. */
    fun ler(texto: String): List<Tema> {
        val temas = ArrayList<Tema>()
        var materia: String? = null
        var tema: String? = null
        var itens = ArrayList<Item>()
        fun fecharTema() {
            if (materia != null && itens.isNotEmpty()) temas += Tema(materia!!, tema ?: materia!!, itens.toList())
            itens = ArrayList()
        }
        texto.lineSequence().forEach { bruta ->
            val l = bruta.replace('\u00A0', ' ').trim()
            if (l.isEmpty()) return@forEach
            val ehVideo = l.contains(" · ") || ERA.containsMatchIn(l)
            val mat = if (ehVideo) null else (MATERIA_IGUAIS.find(l) ?: MATERIA_CERQUILHA.find(l))?.groupValues?.get(1)
            if (mat != null) {
                fecharTema(); materia = mat.replace(CONTAGEM, "").trim(); tema = null
                return@forEach
            }
            if (materia == null) return@forEach   // cabeçalho do texto
            val tem = if (ehVideo) null else (TEMA_CERQUILHAS.find(l)?.groupValues?.get(1) ?: TEMA_NUMERO.find(l)?.groupValues?.get(2))
            if (tem != null) {
                fecharTema(); tema = tem.replace(CONTAGEM, "").trim()
                return@forEach
            }
            // vídeo
            var t = l
            val era = ERA.find(t)?.groupValues?.get(1)?.toIntOrNull()
            t = t.replace(ERA, "").replace(CONFERIR, " ").trim()
            t = t.replace(NUMERO_NA_FRENTE, "")
            val dur = DURACAO_NO_FIM.find(t)?.groupValues?.get(1)
            t = t.replace(DURACAO_NO_FIM, "").trim()
            if (t.isNotEmpty()) itens += Item(era, t, dur)
        }
        fecharTema()
        return temas
    }

    /** Título comparável: sem acento, minúsculo, sem pontuação/traços, espaços únicos. */
    fun norm(t: String): String = Normalizer.normalize(t, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
        .lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()

    /** "16:45" / "1:29:33" → segundos. */
    fun segundos(d: String?): Int? {
        val p = d?.split(':')?.mapNotNull { it.toIntOrNull() } ?: return null
        return when (p.size) { 2 -> p[0] * 60 + p[1]; 3 -> p[0] * 3600 + p[1] * 60 + p[2]; else -> null }
    }

    /**
     * Casa os temas do texto com a playlist [original] (ids, títulos e durações em segundos, na ordem
     * do site). Cada vídeo entra uma vez só, no primeiro tema que o citar.
     */
    fun casar(temas: List<Tema>, original: List<Triple<String, String, Int>>): Casamento {
        val usados = HashSet<String>()
        val porTitulo = original.groupBy { norm(it.second) }
        val naoAchados = ArrayList<String>()
        val saida = temas.map { tema ->
            val ids = tema.itens.mapNotNull { item ->
                val alvo = norm(item.titulo)
                val dur = segundos(item.duracao)
                // 1) posição original, conferida pelo título
                val pelaPosicao = item.era?.let { original.getOrNull(it - 1) }?.takeIf { it.first !in usados && norm(it.second) == alvo }
                // 2) título + duração (±2 s)  3) só o título
                val achado = pelaPosicao
                    ?: porTitulo[alvo]?.firstOrNull { it.first !in usados && dur != null && it.third > 0 && kotlin.math.abs(it.third - dur) <= 2 }
                    ?: porTitulo[alvo]?.firstOrNull { it.first !in usados }
                if (achado == null) { naoAchados += item.titulo; null } else { usados += achado.first; achado.first }
            }
            tema to ids
        }.filter { it.second.isNotEmpty() }
        return Casamento(saida, naoAchados, original.count { it.first !in usados })
    }

    /** A organização guardada (para refazer os capítulos quando chegam vídeos novos). */
    fun paraJson(c: Casamento): JSONArray = JSONArray().apply {
        c.temas.forEach { (t, ids) -> put(JSONObject().put("de", t.materia).put("t", t.nome).put("ids", JSONArray(ids))) }
    }

    /**
     * Capítulos da playlist organizada: um por tema (matéria no "de", que agrupa na tela) e, no fim,
     * os vídeos que a organização não cita (novos ou sem lugar). [videos] = lista original (objetos do índice).
     */
    fun capitulos(chave: String, videos: List<JSONObject>, org: JSONArray, secao: (String, String, JSONArray) -> JSONObject): JSONArray {
        val porId = videos.associateBy { it.optString("id") }
        val usados = HashSet<String>()
        val caps = JSONArray()
        for (i in 0 until org.length()) {
            val o = org.optJSONObject(i) ?: continue
            val ids = o.optJSONArray("ids") ?: continue
            val v = JSONArray()
            for (j in 0 until ids.length()) {
                val id = ids.optString(j)
                val x = porId[id] ?: continue
                if (usados.add(id)) v.put(x)
            }
            if (v.length() == 0) continue
            val capId = "ma-$chave-o${i + 1}"
            val nome = o.optString("t").ifBlank { "Tema ${i + 1}" }
            caps.put(JSONObject().put("id", capId).put("t", nome).put("de", o.optString("de")).put("s", JSONArray().put(secao(capId, nome, v))))
        }
        val resto = JSONArray().apply { videos.filter { it.optString("id") !in usados }.forEach { put(it) } }
        if (resto.length() > 0) {
            val capId = "ma-$chave-osem"
            caps.put(JSONObject().put("id", capId).put("t", "Vídeos sem matéria definida").put("de", SEM_MATERIA)
                .put("s", JSONArray().put(secao(capId, "Vídeos sem matéria definida", resto))))
        }
        return caps
    }
}
