package com.meuapp.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** OK.ru: o número da conta logada lido na página (para reconhecer a conta em qualquer celular). */
class OkContaTest {

    @Test
    fun achaAContaPelosSinaisDaPagina() {
        assertEquals("586254716913", Ok.contaNaPagina("<div class=\"toolbar\" data-user-id=\"586254716913\">"))
        assertEquals("586254716913", Ok.contaNaPagina("{&quot;currentUserId&quot;:&quot;586254716913&quot;,&quot;x&quot;:1}"))
        assertEquals("586254716913", Ok.contaNaPagina("var c={\"currentUserId\": \"586254716913\"};"))
        assertEquals("586254716913", Ok.contaNaPagina("<a href=\"/profile/586254716913?st.cmd=userPage\">Eu</a>"))
    }

    @Test
    fun paginaDeVisitanteNaoTemConta() {
        assertNull(Ok.contaNaPagina("<html class=\"anonym\"><body>Entrar</body></html>"))
        assertNull(Ok.contaNaPagina("data-user-id=\"12\""))   // número curto demais não é conta
    }
}
