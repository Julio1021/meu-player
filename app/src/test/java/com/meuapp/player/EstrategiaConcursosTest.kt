package com.meuapp.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** Pedidos ao Estratégia Concursos: o link novo do vídeo vem do mesmo pedido da primeira vez,
 *  e o login guardado é sempre o que o site usa agora. */
class EstrategiaConcursosTest {

    @Test fun renovacaoUsaOMesmoPedidoDaAula() {
        // no Concursos cada aula é um capítulo com um único item de mesmo id:
        // abrir a aula pede urlAulaEc(id do item) e renovar o link pede urlAulaEc(id do capítulo)
        val aula = "2289426"
        val cap = CapituloCurso(aula, "Aula 03", 0, listOf(aula to "Aula 03"), setOf(aula), emptyMap(), 0)
        assertEquals(CursoApi.urlAulaEc(cap.itens.single().first), CursoApi.urlAulaEc(cap.chapterId))
        assertEquals("https://api.estrategiaconcursos.com.br/api/aluno/aula/2289426", CursoApi.urlAulaEc(aula))
    }

    @Test fun loginNovoTiraSessaoAntiga() {
        val antigos = mapOf("Authorization" to "Bearer velho", "Session" to "s-velha", "Personificado" to "123",
            "sec-ch-ua" to "\"Chrome\"", "Content-type" to "application/json")
        val novos = mapOf("authorization" to "Bearer novo", "Content-Type" to "application/json")
        val r = CursoApi.mesclarCabecalhos(antigos, novos, trocarLogin = true)
        assertEquals("Bearer novo", r["authorization"])
        assertFalse(r.containsKey("Authorization"))
        assertFalse(r.containsKey("Session"))
        assertFalse(r.containsKey("Personificado"))
        assertEquals("\"Chrome\"", r["sec-ch-ua"])
        assertFalse(r.containsKey("Content-type"))
        assertEquals("application/json", r["Content-Type"])
    }

    @Test fun semLoginNovoNadaSai() {
        val antigos = mapOf("Authorization" to "Bearer a", "Session" to "s")
        val r = CursoApi.mesclarCabecalhos(antigos, mapOf("sec-ch-ua-mobile" to "?1"), trocarLogin = true)
        assertEquals("s", r["Session"])
        assertEquals("Bearer a", r["Authorization"])
    }

    @Test fun pedidoAvulsoSoAcrescenta() {
        val antigos = mapOf("Authorization" to "Bearer a", "Session" to "s")
        val r = CursoApi.mesclarCabecalhos(antigos, mapOf("Authorization" to "Bearer b", "Cookie" to "x"), trocarLogin = false)
        assertEquals("s", r["Session"])
        assertEquals("Bearer b", r["Authorization"])
        assertFalse(r.containsKey("Cookie"))
    }
}
