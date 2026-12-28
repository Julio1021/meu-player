package com.meuapp.player

import com.meuapp.player.SiteEstrategia.CJ
import com.meuapp.player.SiteEstrategia.MIL
import com.meuapp.player.SiteEstrategia.OAB
import com.meuapp.player.SiteEstrategia.VEST
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SitesEstrategiaTest {
    private val a = "3f6d56da-5600-4137-993c-66b5bef3070d"
    private val b = "d8df30d1-9647-48c2-8645-46dd9fc216b8"
    private val api = "https://api.estrategia.com/v3/mci"
    private fun site(url: String, curso: SiteEstrategia?, idsVest: Set<String> = emptySet(), idsMil: Set<String> = emptySet()) =
        SiteEstrategia.doPedido(url, curso, setOf("bio"), idsVest, setOf("afa"), idsMil)

    @Test fun reconheceOCursoAberto() {
        assertEquals(MIL to "5-curso-interativo-afa-portugues-prof-a-fabiola-soares",
            SiteEstrategia.cursoDaUrl("https://militares.estrategia.com/ldi/5-curso-interativo-afa-portugues-prof-a-fabiola-soares"))
        assertEquals(MIL to "afa", SiteEstrategia.cursoDaUrl("https://militares.estrategia.com/ldi/afa/chapters/$a?x=1"))
        assertEquals(CJ to "da", SiteEstrategia.cursoDaUrl("https://cj.estrategia.com/ldi/da#x"))
        assertEquals(VEST to "bio", SiteEstrategia.cursoDaUrl("https://vestibulares.estrategia.com/ldi/bio"))
        listOf("https://militares.estrategia.com/", "https://outro.com/?u=https://militares.estrategia.com/ldi/x", null).forEach { assertNull(SiteEstrategia.cursoDaUrl(it)) }
    }

    @Test fun loginVaiParaOSiteCerto() {
        assertEquals(MIL, SiteEstrategia.doLogin("militares", null, "https://cj.estrategia.com"))
        assertEquals(MIL, SiteEstrategia.doLogin(null, "https://militares.estrategia.com", "https://cj.estrategia.com"))
        // pedido atrasado do CJ, com a página do Militares já abrindo
        assertEquals(CJ, SiteEstrategia.doLogin(null, "https://cj.estrategia.com/", "https://militares.estrategia.com"))
        assertEquals(VEST, SiteEstrategia.doLogin(null, null, "https://vestibulares.estrategia.com"))
        assertEquals(CJ, SiteEstrategia.doLogin(null, null, "https://cj.estrategia.com"))
        assertEquals(CJ, SiteEstrategia.doLogin("carreiras-juridicas", null, null))
    }

    @Test fun cursoDoMilitaresUsaOLoginDele() {
        assertEquals(MIL, site("$api/courses/slug/afa/cached-toc", null))
        assertEquals(MIL, site("$api/items/$a?page=1", MIL))
        assertEquals(MIL, site("$api/blocks/$b/navigation", MIL))
        assertEquals("vídeo emprestado do Vestibulares", MIL, site("https://api.estrategia.com/x/vestibulares/v.mp4", MIL, idsVest = setOf(a)))
        assertEquals(MIL, site("$api/items/$a", null, idsMil = setOf(a)))
    }

    @Test fun capituloEmComumNaoTrocaOLoginDosOutros() {
        assertEquals(CJ, site("$api/items/$a", CJ, idsMil = setOf(a)))
        assertEquals(VEST, site("$api/items/$a", VEST, idsVest = setOf(a), idsMil = setOf(a)))
        assertEquals(CJ, site("https://api.estrategia.com/x/militares/v.mp4", CJ))
        assertEquals("o endereço diz o curso", CJ, site("$api/courses/slug/da/cached-toc", MIL))
    }

    @Test fun cjEVestibularesComoAntes() {
        assertEquals(CJ, site("$api/items/$a", null)); assertEquals(CJ, site("https://api.estrategia.com", null))
        assertEquals(VEST, site("$api/items/$a", null, idsVest = setOf(a)))
        assertEquals(VEST, site("$api/courses/slug/bio/cached-toc", null))
        assertEquals(VEST, site("https://api.estrategia.com/x/vestibulares/v.mp4", CJ))
    }

    @Test fun nomeComAMateriaNaFrente() {
        assertEquals("História - EsPCEx - Prof.ª Ale Lopes", SiteEstrategia.nomeCurto("5 - Curso Interativo EsPCEx - História - Prof.ª Ale Lopes"))
        assertEquals("Portugues - AFA - Fabiola Soares", SiteEstrategia.nomeCurto("5-curso-interativo-afa-portugues-prof-a-fabiola-soares"))
        assertEquals("Historia - ESPCEX - Ale Lopes", SiteEstrategia.nomeCurto("5-curso-interativo-espcex-historia-prof-a-ale-lopes"))
        assertEquals("Matemática - Álgebra - EEAR", SiteEstrategia.nomeCurto("Curso Interativo EEAR - Matemática - Álgebra"))
        listOf("Redação para a AFA", "5 - Curso Interativo EsPCEx", "simulado-afa-2026").forEach { assertEquals(it, SiteEstrategia.nomeCurto(it)) }
    }

    @Test fun oabReconhecidoEComLoginProprio() {
        val s = "direito-do-trabalho-para-a-1a-fase-do-exame-de-ordem-oab-pre-edital"
        assertEquals(OAB to s, SiteEstrategia.cursoDaUrl("https://oab.estrategia.com/ldi/$s/?from_id=dbd9bc59&from_type=goal&fbclid=x"))
        listOf("https://oab.estrategia.com/ldi/my-highlights", "https://oab.estrategia.com/cursos").forEach { assertNull(SiteEstrategia.cursoDaUrl(it)) }
        assertEquals(OAB, SiteEstrategia.doLogin("oab", null, "https://cj.estrategia.com"))
        assertEquals(OAB, SiteEstrategia.doLogin(null, "https://oab.estrategia.com/", "https://cj.estrategia.com"))
        assertEquals(CJ, SiteEstrategia.doLogin("carreiras-juridicas", "https://cj.estrategia.com/", "https://oab.estrategia.com"))
        fun oab(url: String, curso: SiteEstrategia?) = SiteEstrategia.doPedido(url, curso, setOf("bio"), emptySet(), setOf("afa"), emptySet(), setOf(s), setOf(a))
        assertEquals(OAB, oab("$api/courses/slug/$s/cached-toc", null)); assertEquals(OAB, oab("$api/items/$b", OAB)); assertEquals(OAB, oab("$api/items/$a", null))
        assertEquals("capítulo em comum: vale o curso", CJ, oab("$api/items/$a", CJ))
        assertEquals(MIL, oab("$api/courses/slug/afa/cached-toc", OAB))
    }

    @Test fun contaOsCapitulosQueVieramSemAula() {
        val toc = """{"data":{"chapters":[{"name":"A","items":[{"id":"1"}]},{"name":"B","items":[]},{"name":"C","items":null},{"name":"D","items":[{"id":"2"},{"id":"3"}]}]}}"""
        assertEquals(ListaOab.Conta(4, 2, 3), ListaOab.contar(toc))
        assertEquals(ListaOab.Conta(0, 0, 0), ListaOab.contar("<html>"))
    }

    @Test fun nomeDoCursoDoOab() {
        val certo = "Direito do Trabalho - 1ª fase - Pré-edital"
        assertEquals(certo, SiteEstrategia.nomeCurtoOab("Direito do Trabalho para a 1ª Fase do Exame de Ordem (OAB) - Pré-Edital"))
        assertEquals(certo, SiteEstrategia.nomeCurtoOab("direito-do-trabalho-para-a-1a-fase-do-exame-de-ordem-oab-pre-edital"))
        assertEquals("Ética - 1ª fase - 46º Exame", SiteEstrategia.nomeCurtoOab("Ética - 1ª Fase - OAB 46º Exame"))
        listOf("Direito Civil", "Simulados OAB 2026").forEach { assertEquals(it, SiteEstrategia.nomeCurtoOab(it)) }
    }

    @Test fun consultaDoNavegadorNaoEhLogin() {
        assertEquals(false, SiteEstrategia.levaLogin("OPTIONS", listOf("Origin")))
        assertEquals(false, SiteEstrategia.levaLogin("GET", listOf("Origin", "Access-Control-Request-Method")))
        assertEquals(true, SiteEstrategia.levaLogin("GET", listOf("authorization", "x-vertical")))
        assertEquals(true, SiteEstrategia.ehDoNavegador("Alt-Used")); assertEquals(false, SiteEstrategia.ehDoNavegador("x-requester-id"))
    }
}
