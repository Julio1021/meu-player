package com.meuapp.player

import org.junit.Assert.assertEquals
import org.junit.Test

/** Ordem das playlists de cada curso: original, minha ordem, recentes e A–Z. */
class OrdemCapsTest {
    private fun cap(id: String, nome: String) = CapituloCurso(id, nome, 0, emptyList(), emptySet(), estimativa = 0)
    private val caps = listOf(cap("a", "Aula 10"), cap("b", "aula 2"), cap("c", "Ética"), cap("d", "Aula 1"), cap("e", "Apresentação"))
    private fun cfg(modo: String, manual: List<String> = emptyList()) = OrdemCaps.Config(modo, manual.toMutableList(), mutableListOf(), mutableSetOf())
    private fun ids(l: List<CapituloCurso>) = l.map { it.chapterId }

    @Test
    fun originalMantemAOrdemDoSite() {
        assertEquals(listOf("a", "b", "c", "d", "e"), ids(OrdemCaps.ordenar(caps, cfg(OrdemCaps.ORIGINAL), emptyMap())))
    }

    @Test
    fun azEmOrdemNaturalIgnorandoAcentoEMaiuscula() {
        // "Aula 2" antes de "Aula 10"; "Ética" junto do "E", não depois do "Z"
        assertEquals(listOf("Apresentação", "Aula 1", "aula 2", "Aula 10", "Ética"),
            OrdemCaps.ordenar(caps, cfg(OrdemCaps.AZ), emptyMap()).map { it.nome })
    }

    @Test
    fun minhaOrdemComCapitulosNovosNoFim() {
        // a ordem salva tem um capítulo que o site tirou ("x"): é ignorado; os não ordenados vão para o fim
        val r = OrdemCaps.ordenar(caps, cfg(OrdemCaps.MANUAL, listOf("c", "x", "a")), emptyMap())
        assertEquals(listOf("c", "a", "b", "d", "e"), ids(r))
    }

    @Test
    fun recentesPrimeiroEEmpateNaOrdemDoSite() {
        val r = OrdemCaps.ordenar(caps, cfg(OrdemCaps.RECENTES), mapOf("d" to 300L, "b" to 100L))
        assertEquals(listOf("d", "b", "a", "c", "e"), ids(r))
    }

    @Test
    fun manualCompletaNaoRepete() {
        assertEquals(listOf("b", "a", "c", "d", "e"), OrdemCaps.manualCompleta(cfg(OrdemCaps.MANUAL, listOf("b", "b", "a")), caps))
    }
}
