package com.meuapp.player

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TeraboxTest {
    private val adm = "/☆ESFCEX☆/02 - ESTRATÉGIA CONCURSOS/ADMINISTRAÇÃO"

    private fun desenho(raiz: String, vararg pastas: String) = Terabox.capitulos(raiz, pastas.toList())
        .map { c -> "${c.grupo}|${c.nome}: " + c.secoes.joinToString(", ") { it.titulo } }

    @Test fun pastaDeCimaViraCapituloEAulasViramSecoes() {
        assertEquals(listOf("ESTRATÉGIA CONCURSOS|ADMINISTRAÇÃO: AULA 0, AULA 2, AULA 10", "ESTRATÉGIA CONCURSOS|DIREITO: AULA 1"),
            desenho("/☆ESFCEX☆", "$adm/AULA 10", "$adm/AULA 2", "$adm/AULA 0", "/☆ESFCEX☆/02 - ESTRATÉGIA CONCURSOS/DIREITO/AULA 1"))
    }

    @Test fun pastaDaMateriaViraUmCapituloPorAula() =
        assertEquals(listOf("|AULA 0: AULA 0", "|AULA 1: AULA 1"), desenho(adm, "$adm/AULA 1", "$adm/AULA 0"))

    @Test fun pastaSoComVideos() = assertEquals(listOf("|AULA 0: AULA 0"), desenho("$adm/AULA 0", "$adm/AULA 0"))

    @Test fun videosSoltosMaisPastas() {
        assertEquals(listOf("|Vídeos da pasta: ESFCEX", "|A: Vídeos da pasta, B", "A|C: Vídeos da pasta, D"),
            desenho("/ESFCEX", "/ESFCEX", "/ESFCEX/A", "/ESFCEX/A/B", "/ESFCEX/A/C", "/ESFCEX/A/C/D"))
    }

    @Test fun nenhumaPastaSomeNemRepete() {
        val ps = listOf("/r", "/r/a", "/r/a/b/c", "/r/a/b/c/d", "/r/x/y", "/r/x/y/z", "/r/k/2", "/r/k/10", "/r/ab")
        val cs = Terabox.capitulos("/r", ps)
        assertEquals(ps.sorted(), cs.flatMap { it.secoes }.map { it.pasta }.sorted())
        assertEquals(cs.size, cs.map { it.id }.toSet().size)
        assertTrue(cs.none { it.grupo.firstOrNull()?.isDigit() == true })
    }

    @Test fun leListaComoOTeraboxManda() {
        val c = Terabox.conteudo(JSONArray("""[
          {"server_filename":"0 - Significado.pdf","path":"/a/0.pdf","isdir":0,"category":4,"size":2000000,"fs_id":1},
          {"server_filename":"01 - Parte 01.mp4","path":"/a/01 - Parte 01.mp4","isdir":0,"category":1,"size":296000000,"fs_id":903372036854775,"duration":3988523},
          {"server_filename":"sub","path":"/a/sub","isdir":1,"category":6,"fs_id":3}]"""))
        assertEquals(listOf("/a/sub"), c.pastas)
        assertEquals(1, c.videos.size)
        assertEquals(3988, c.videos[0].dur); assertEquals(903372036854775L, c.videos[0].id)
    }

    @Test fun pedidoUsaOFormatoDaPagina() {
        val m = "https://www.terabox.com/api/list?app_id=250528&jsToken=ABC&dp-logid=9&order=name&desc=0&dir=%2Fvelha&num=20&page=3&showempty=0"
        val u = Terabox.pedidoLista(m, "https://www.terabox.com", "/a b&c+d/ç", 2)
        assertTrue(u, u.contains("jsToken=ABC") && u.contains("dir=%2Fa%20b%26c%2Bd%2F%C3%A7") && u.contains("page=2") && u.contains("num=100"))
        assertFalse(u, u.contains("velha") || u.contains("num=20") || u.contains("page=3"))
        // outro site: não leva o código de um para o outro
        assertFalse(Terabox.pedidoLista(m, "https://dm.terabox.com", "/a", 1).contains("ABC"))
    }

    @Test fun pastaAbertaNoSite() {
        val b = "https://www.terabox.com/portuguese/main?category=all&path=%2F%E2%98%86ESFCEX%2F02%20-%20AULA"
        assertEquals("/☆ESFCEX/02 - AULA", Terabox.pastaDaUrl(b))
        assertEquals("/x/AULA 0", Terabox.pastaDaUrl("https://www.terabox.com/portuguese/play/video?path=%2Fx%2FAULA%200%2F01.mp4&t=-1"))
        assertNull(Terabox.pastaDaUrl("https://www.terabox.com/main?category=all&path=%2F"))
        assertNull(Terabox.pastaDaUrl("https://www.terabox.com/main"))
        assertNull(Terabox.pastaDaUrl("https://outro.com/main?path=%2Fa"))
    }

    @Test fun listaDePartes() {
        val p = Terabox.partes("#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"k.key\"\n#EXTINF:10.5,\nhttps://v4.freeterabox.com/a?x=1\n#EXTINF:5,\nb.ts\n#EXT-X-ENDLIST", "https://www.terabox.com/api/streaming?p=1")!!
        assertEquals(15, p.segundos); assertEquals(2, p.quantas); assertTrue(p.completa)
        assertTrue(p.texto, p.texto.contains("https://v4.freeterabox.com/a?x=1\n") && p.texto.contains("https://www.terabox.com/api/b.ts") && p.texto.contains("URI=\"https://www.terabox.com/api/k.key\""))
        assertNull(Terabox.partes("{\"errno\":31341}", "https://www.terabox.com/"))
        assertNull(Terabox.partes("#EXTM3U\n#EXT-X-ENDLIST", "https://www.terabox.com/"))
        assertFalse(Terabox.partes("#EXTM3U\n#EXTINF:5,\nhttps://a/b", "https://www.terabox.com/")!!.completa)
    }

    @Test fun nosDadosMoveisNuncaPassaDe480() {
        listOf("max", "eco", "min").forEach { q -> assertTrue(Terabox.alturas(q, dados = true).all { it <= 480 }) }
        assertEquals(1080, Terabox.alturas("max", dados = false).first())
        assertEquals(480, Terabox.alturas("max", dados = false, fora = setOf(1080, 720)).first())
    }

    @Test fun enderecoDoAppEhVideoEmPartes() {
        val u = "https://www.terabox.com/mp/123/max.m3u8?d=10&p=%2Fa.mp4"
        assertTrue(Terabox.ehPseudo(u) && CursoApi.ehHls(u) && !CursoApi.ehMp4(u))
        assertTrue(Terabox.eh(Terabox.slugDe(adm))); assertEquals(Terabox.slugDe(adm), Terabox.slugDe(adm))
        assertEquals(Plataforma.TB, Plataforma.de(Terabox.slugDe(adm)))
        assertTrue(Terabox.ehHostVideo("v4.freeterabox.com")); assertFalse(Terabox.ehHostVideo("vkvideo.ru"))
        assertNotNull(Terabox.nomeDe("/"))
    }

    @Test fun listaProntaOuAindaEmPreparo() {
        assertTrue(Terabox.pronta(5030, temFim = true, dur = 5030))
        assertTrue("sem a marca de fim, mas inteira", Terabox.pronta(5020, temFim = false, dur = 5030))
        assertFalse(Terabox.pronta(2400, temFim = false, dur = 5030))
        assertFalse("marca de fim numa parte só", Terabox.pronta(2400, temFim = true, dur = 5030))
        assertTrue(Terabox.pronta(30, temFim = true, dur = 0)); assertFalse(Terabox.pronta(30, temFim = false, dur = 0))
    }

    @Test fun originalSoNoWifi() {
        val u = "https://www.terabox.com/mp/123/max.m3u8?d=5030&p=%2Fa.mp4"
        val o = Terabox.enderecoOriginal("$u&r=55")
        assertEquals("https://www.terabox.com/mp/123/orig.mp4?d=5030&p=%2Fa.mp4", o)
        assertTrue(Terabox.ehOriginal(o) && !CursoApi.ehHls(o)); assertFalse(Terabox.ehOriginal(u))
        assertEquals("tb-123", Terabox.mediaIdDe(o))
        assertTrue(Terabox.manter(o, u, dados = false, trocouModo = false))
        assertFalse("nos dados móveis, sai do original", Terabox.manter(o, u, dados = true, trocouModo = false))
        assertFalse(Terabox.manter(o, u, dados = false, trocouModo = true))
        assertTrue(Terabox.manter("$u&r=9", u, dados = true, trocouModo = true))
        assertFalse(Terabox.manter("https://vkvideo.ru/mp/1/max.m3u8", u, dados = false, trocouModo = false))
    }

    @Test fun quandoTocaOOriginal() {
        assertTrue(Terabox.originalVale(Qualidade.MAX, dados = false, ligado = true, desistiuHa = null))
        listOf(Qualidade.MAX, Qualidade.ECO, Qualidade.MIN).forEach { assertFalse("nunca nos dados móveis", Terabox.originalVale(it, dados = true, ligado = true, desistiuHa = null)) }
        assertFalse(Terabox.originalVale(Qualidade.ECO, dados = false, ligado = true, desistiuHa = null))
        assertFalse(Terabox.originalVale(Qualidade.MAX, dados = false, ligado = false, desistiuHa = null))
        assertFalse("travou há pouco", Terabox.originalVale(Qualidade.MAX, dados = false, ligado = true, desistiuHa = 60_000))
        assertTrue(Terabox.originalVale(Qualidade.MAX, dados = false, ligado = true, desistiuHa = 3 * 3600_000L))
    }

    @Test fun pedidoDoSiteSemOQueEhDoVideo() {
        val x = Terabox.extrasDoVideo("https://www.terabox.com/api/streaming?app_id=250528&path=%2Fa.mp4&type=M3U8_AUTO_720&vip=2&jsToken=ABC")
        assertEquals("app_id=250528&vip=2&jsToken=ABC", x)
        assertEquals("", Terabox.extrasDoVideo("https://www.terabox.com/api/streaming"))
    }

    @Test fun trocaParaOOriginalNaoEhRepetidaPeloPlayer() {
        // FileNotFoundException: o player não insiste e o app troca na hora
        assertTrue((Terabox.TrocarParaOriginal("1") as Any) is java.io.FileNotFoundException)
        assertTrue((Terabox.Preparando("1", 0, 0, "") as Any) is java.io.FileNotFoundException)
    }

    @Test fun contaPremiumSoQuandoOTeraboxDiz() {
        assertEquals(true, Terabox.lerConta("{\"data\":{\"member_info\":{\"is_vip\":1,\"vip_left_time\":900,\"uname\":\"julio\"}}}").premium)
        val g = Terabox.lerConta("{\"data\":{\"is_vip\":0,\"vip_type\": \"0\",\"uk\":123456}}")
        assertEquals(false, g.premium); assertEquals("is_vip=0, vip_type=0", g.campos)
        assertNull(Terabox.lerConta("{\"errno\":-6}").premium)
        assertNull("pergunta, mas não é a situação da conta", Terabox.lerConta("{\"show_vip_ad\":1}").premium)
    }
}
