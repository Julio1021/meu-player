package com.meuapp.player

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Organizar a playlist do Qconcursos por matéria a partir do texto de organização. */
class QcOrganizacaoTest {
    private val texto = """
        Proposta de organização — Materiais de apoio · professor 104 (6 vídeos)
        Matéria > tema > vídeos em sequência (partes juntas e em ordem). "era" = posição atual na playlist.

        === Direito Administrativo (3 vídeos) ===

        01. Agentes públicos
           001 · Concurso Público - Parte 1 · 28:04   (era 001)
           002 · Concurso Público - Parte 2 · 12:06   (era 002)

        02. Processo administrativo
           003 · Dicas sobre Processo Administrativo - Lei nº 9.784 · 1:21:27   [conferir]   (era 999)

        === Direito Financeiro (2 vídeos) ===

        01. Despesa pública
           004 · Despesas com pessoal - Parte 01 · 25:38   (era 005)
           005 · Despesas com pessoal - Parte 02 · 19:56   (era 004)
           006 · Vídeo que não existe · 1:00
    """.trimIndent()

    private val original = listOf(
        Triple("a", "Concurso Público - Parte 1", 1684),
        Triple("b", "Concurso Público - Parte 2", 726),
        Triple("c", "Dicas sobre Processo Administrativo - Lei nº 9.784", 5383),   // 1:29:43
        Triple("d", "Despesas com pessoal - Parte 02", 1196),
        Triple("e", "Despesas com pessoal - Parte 01", 1538),
        Triple("f", "Dicas sobre Processo Administrativo - Lei nº 9.784", 4887),   // 1:21:27 (mesmo título)
        Triple("g", "Vídeo novo do professor", 600),
    )

    @Test
    fun leMateriasTemasEVideos() {
        val t = QcOrganizacao.ler(texto)
        assertEquals(listOf("Direito Administrativo", "Direito Administrativo", "Direito Financeiro"), t.map { it.materia })
        assertEquals(listOf("Agentes públicos", "Processo administrativo", "Despesa pública"), t.map { it.nome })
        val v = t[0].itens[0]
        assertEquals("Concurso Público - Parte 1", v.titulo); assertEquals(1, v.era); assertEquals("28:04", v.duracao)
        assertEquals("Dicas sobre Processo Administrativo - Lei nº 9.784", t[1].itens[0].titulo)
    }

    @Test
    fun casaPelaPosicaoTituloEDuracao() {
        val c = QcOrganizacao.casar(QcOrganizacao.ler(texto), original)
        assertEquals(listOf("a", "b"), c.temas[0].second)
        // posição errada (999) e título repetido: a duração escolhe o vídeo certo
        assertEquals(listOf("f"), c.temas[1].second)
        // "era" trocada não engana: a posição só vale se o título bater
        assertEquals(listOf("e", "d"), c.temas[2].second)
        assertEquals(listOf("Vídeo que não existe"), c.naoAchados)
        assertEquals(2, c.semLugar)   // c (a outra versão) e g (novo)
        assertEquals(listOf("Direito Administrativo", "Direito Financeiro"), c.materias)
    }

    @Test
    fun capitulosComMateriaESemLugarNoFim() {
        val c = QcOrganizacao.casar(QcOrganizacao.ler(texto), original)
        val videos = original.map { JSONObject().put("id", it.first).put("t", it.second) }
        val caps = QcOrganizacao.capitulos("autor-104", videos, QcOrganizacao.paraJson(c)) { id, t, v ->
            JSONObject().put("id", id).put("t", t).put("v", v)
        }
        assertEquals(4, caps.length())
        assertEquals("Direito Financeiro", caps.getJSONObject(2).getString("de"))
        assertEquals("ma-autor-104-o3", caps.getJSONObject(2).getString("id"))
        val sem = caps.getJSONObject(3)
        assertEquals(QcOrganizacao.SEM_MATERIA, sem.getString("de"))
        val ids = sem.getJSONArray("s").getJSONObject(0).getJSONArray("v").let { a -> (0 until a.length()).map { a.getJSONObject(it).getString("id") } }
        assertEquals(listOf("c", "g"), ids)
    }

    @Test
    fun cerquilhasTambemValem() {
        val t = QcOrganizacao.ler("# Ética\n## Código de Ética\nCódigo de Ética Caixa - Parte 01\nCódigo de Ética Caixa - Parte 02")
        assertEquals(1, t.size); assertEquals("Ética", t[0].materia); assertEquals(2, t[0].itens.size)
        assertNull(t[0].itens[0].era)
    }

    @Test
    fun semMateriaNaoLeNada() {
        assertEquals(0, QcOrganizacao.ler("001 · Algum vídeo · 10:00\nOutro").size)
        assertEquals(0, JSONArray().length())
    }
}
