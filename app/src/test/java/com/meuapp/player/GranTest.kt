package com.meuapp.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GranTest {
    @Test
    fun codigoDoCursoVaiEVoltaDoSlug() {
        listOf("Okcvt5H31AQ=", "Qc+2N+xhCAA=", "ab/cd+ef/g==").forEach { id ->
            val slug = Gran.slugDe(id)
            assertTrue(Gran.eh(slug))
            assertFalse(slug.contains('/'))
            assertEquals(id, Gran.curso(slug))
        }
    }

    @Test
    fun reconheceCodigoValido() {
        assertTrue(Gran.codigoValido("Okcvt5H31AQ="))
        assertFalse(Gran.codigoValido("direito-administrativo"))
        assertFalse(Gran.codigoValido("abc"))
    }

    @Test
    fun legendaSrtViraVtt() {
        val srt = "1\r\n00:00:01,500 --> 00:00:03,000\r\nOlá\r\n"
        val vtt = Gran.paraVtt(srt)!!
        assertTrue(vtt.startsWith("WEBVTT"))
        assertTrue(vtt.contains("00:00:01.500 --> 00:00:03.000"))
        assertEquals("WEBVTT\n\n1\n", Gran.paraVtt("WEBVTT\n\n1\n"))
        assertNull(Gran.paraVtt("<html>login</html>"))
    }
}
