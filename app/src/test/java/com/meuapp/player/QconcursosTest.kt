package com.meuapp.player

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Leitura das respostas do Qconcursos ("turbo-stream") e dos materiais de apoio. */
class QconcursosTest {

    @Test
    fun turboStreamViraJsonComum() {
        // objetos e listas apontam para outras posições; "_1" = a chave está na posição 1
        val txt = """[{"_1":2,"_3":4,"_8":9},"titulo","Aula 1","videos",[5],{"_6":7},"id","abc","quando",["D",1700000000000]]"""
        val r = TurboStream.decodificar(txt) as JSONObject
        assertEquals("Aula 1", r.getString("titulo"))
        val vs = r.getJSONArray("videos")
        assertEquals(1, vs.length())
        assertEquals("abc", vs.getJSONObject(0).getString("id"))
        assertEquals(1700000000000L, r.getLong("quando"))
    }

    @Test
    fun turboStreamComPartesQueChegamDepois() {
        val txt = "[{\"_1\":2},\"curso\",\"Direito\"]\nP7:[\"conteúdo tardio\"]"
        val r = TurboStream.decodificar(txt) as JSONObject
        assertEquals("Direito", r.getJSONObject("raiz").getString("curso"))
        assertEquals("conteúdo tardio", r.getJSONObject("promessas").getString("7"))
    }

    @Test
    fun turboStreamNaoTravaComCiclo() {
        val r = TurboStream.decodificar("""[{"_1":0},"eu"]""") as JSONObject
        assertEquals("[ciclo]", r.getString("eu"))
    }

    @Test
    fun turboStreamVazio() {
        assertEquals(null, TurboStream.decodificar("  \n "))
    }

    @Test
    fun turboStreamListaEMapa() {
        // "S" = conjunto (vira lista); "M" = mapa (pares chave/valor)
        val txt = """[{"_1":2,"_3":4},"tags",["S",5,6],"mapa",["M",5,6],"x","y"]"""
        val r = TurboStream.decodificar(txt) as JSONObject
        assertEquals(JSONArray(listOf("x", "y")).toString(), r.getJSONArray("tags").toString())
        assertEquals("y", r.getJSONObject("mapa").getString("x"))
    }

    @Test
    fun materiaisDeApoio() {
        assertTrue(Qc.ehMaterial("qc-ma-123"))
        assertFalse(Qc.ehMaterial("qc-456"))
        assertEquals("https://proteus.grupoq.io/videos/0f8fad5b-d9cb-469f-a165-70867728950e/levels.m3u8",
            Qc.linkMaterial("0f8fad5b-d9cb-469f-a165-70867728950e"))
        // o link do material é reconhecido como vídeo em partes
        assertTrue(CursoApi.ehHls(Qc.linkMaterial("x")))
    }

    @Test
    fun slugsDosSites() {
        assertTrue(Qc.eh("qc-123")); assertEquals("123", Qc.curso("qc-123"))
        assertTrue(Direcao.eh("dc-abc")); assertEquals("abc", Direcao.curso(Direcao.slugDe("abc")))
        assertTrue(Direcao.codigoValido("5f1a2b3c4d5e6f7a8b9c0d1e"))
        assertFalse(Direcao.codigoValido("curso-de-direito"))
        assertTrue(Direcao.ehHost("aluno.direcaoconcursos.com.br"))
        assertFalse(Direcao.ehHost("direcaoconcursos.com.br.golpe.com"))
        assertTrue(CursoApi.ehConcursos("ec-123"))
        assertTrue(PcloudCurso.eh(PcloudCurso.slugDe(42)))
    }
}
