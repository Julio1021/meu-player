package com.meuapp.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** O relatório pode ser compartilhado: nenhum segredo pode sair nele. */
class RegistroTest {

    @Test fun tiraTokenDeLink() {
        val s = Registro.semSegredos("GET https://api.pcloud.com/uploadfile?access_token=AbC123xyz&folderid=5")
        assertFalse(s.contains("AbC123xyz"))
        assertTrue(s.contains("folderid=5"))
    }

    @Test fun tiraTokenEmJson() {
        val s = Registro.semSegredos("{\"access_token\":\"vk1.a.segredo\",\"ttl\":900}")
        assertFalse(s.contains("vk1.a.segredo"))
        assertTrue(s.contains("ttl"))
    }

    @Test fun tiraBearerEAssinatura() {
        val s = Registro.semSegredos("Authorization: Bearer eyJhbGciOi.abc.def · https://cdn.x/v.mp4?sig=ff00aa&expires=9")
        assertFalse(s.contains("eyJhbGciOi"))
        assertFalse(s.contains("ff00aa"))
        assertTrue(s.contains("expires=9"))
    }

    @Test fun tiraSequenciasLongas() {
        val longa = "a".repeat(80)
        assertFalse(Registro.semSegredos("id=$longa").contains(longa))
    }

    @Test fun mantemTextoComum() {
        val t = "01/12 10:00:00 ✖ VK: envio de \"Aula 3\" falhou  [IOException: O VK recusou o arquivo (HTTP 500)]"
        assertEquals(t, Registro.semSegredos(t))
    }
}
