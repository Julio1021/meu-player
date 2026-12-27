package com.meuapp.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

/** Tradução do bloco static das classes para navegador interno antigo (login do pCloud em branco). */
class JsCompatTest {
    @Test fun `bloco do leitor de PDF do pCloud`() = assertEquals(
        "class A{static #in=!1;static #mp0=(()=>{g&&(this.#in=!0),this.x=(e)=>{try{return{a:1}}catch{return!1}}})();static b(){}}",
        JsCompat.converter("class A{static #in=!1;static{g&&(this.#in=!0),this.x=(e)=>{try{return{a:1}}catch{return!1}}}static b(){}}"))

    @Test fun `dois blocos, com espaco e quebra de linha`() = assertEquals(
        "class A {\n static #mp0=(()=>{ a() })();\n static #mp1=(()=>{ b() })(); }",
        JsCompat.converter("class A {\n static { a() }\n static\n{ b() } }"))

    @Test fun `chaves em texto, crase, comentario e regex nao confundem`() {
        val miolo = "{a=\"}\";b='\\'}';c=`}\${x({y:`}`})}`;/* } */ // }\nd=/[/}]\\/}/g;e=f/2/g;}"
        assertEquals("class A{static #mp0=(()=>$miolo)();z(){}}", JsCompat.converter("class A{static${miolo}z(){}}"))
    }

    @Test fun `sem bloco static devolve o mesmo texto`() {
        for (s in listOf("", "class A{static b(){return 1}static c={}}", "var css='position:static{'", "class A{static{sem fim", "nstatic{}"))
            assertSame(s, JsCompat.converter(s))
    }
}
