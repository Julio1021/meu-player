package com.meuapp.player

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TeraboxInvestigacaoTest {
    @Test fun reconheceSoOTerabox() {
        listOf("https://www.terabox.com/main?category=all", "https://terabox.app/x", "https://dm.1024terabox.com/s", "https://www.1024tera.com/")
            .forEach { assertTrue(it, TeraboxInvestigacao.eh(it)) }
        listOf("https://vkvideo.ru/", "https://ok.ru/video/1", "https://x.com/?u=https://www.terabox.com/", "https://terabox.com.golpe.net/", "")
            .forEach { assertFalse(it, TeraboxInvestigacao.eh(it)) }
    }

    @Test fun mascaraOQueEscapar() {
        val r = TeraboxInvestigacao.limpo("d.terabox.com/a?sign=ABC123&num=100&jsToken=XYZ&dp-logid=99&order=name")
        listOf("ABC123", "XYZ", "=99").forEach { assertFalse(r, r.contains(it)) }
        assertTrue(r, r.contains("num=100") && r.contains("order=name"))
    }

    @Test fun relatorioMostraPastaEVideoSemCodigos() {
        val dados = """{"pronto":true,"temJsToken":true,"passos":[
          {"passo":"listar","pasta":"/ESFCEX","pedido":"www.terabox.com/api/list?num=100&jsToken=SEGREDO","http":200,"errno":0,"total":2,"pastas":1,"videos":1,
           "chavesItem":["path","isdir"],"itens":[{"n":"01 - Aula.mp4","d":0,"c":1,"mb":86,"dur":0},{"n":"Direito","d":1,"c":6,"mb":0}]},
          {"passo":"video","video":"01 - Aula.mp4","pedido":"www.terabox.com/api/streaming?type=M3U8_AUTO_480&sign=SEGREDO","http":200,"errno":null,"m3u8":true,"partes":12,"segundos":120,"cifra":"nenhuma","fim":true,"parte":"v.x.com/a?sign=SEGREDO"}],
          "player":[],"pedidos":[{"k":"www.terabox.com/api/list?jsToken=SEGREDO","vezes":2}]}"""
        val r = TeraboxInvestigacao.executar("https://www.terabox.com/main?path=%2Fx&jsToken=SEGREDO", JSONObject.quote(JSONObject(dados).toString()))
        assertFalse(r, r.contains("SEGREDO"))
        listOf("✅ Ler a pasta", "✅ Achar vídeos", "✅ Obter o vídeo", "🎬 01 - Aula.mp4", "📁 Direito", "12 partes").forEach { assertTrue("$it\n$r", r.contains(it)) }
    }

    @Test fun semRespostaAvisaEmVezDeFalhar() {
        assertTrue(TeraboxInvestigacao.executar("https://www.terabox.com/", null).contains("não terminou de responder"))
    }

    @Test fun enderecosEntramComoTextoNoCodigo() {
        assertEquals("(function(v){})([\"a\\\"b\"]);", TeraboxInvestigacao.js("(function(v){})\n", listOf("a\"b")))
    }
}
