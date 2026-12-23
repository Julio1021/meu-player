package com.meuapp.player

import org.junit.Assert.assertEquals
import org.junit.Test

/** Modo compatível 12.6: cópia convertida do visual, pedida com a marca e aplicada por cima. */
class CompatCopiaTest {
    @Test
    fun tiraSoAMarca() {
        assertEquals("https://a.com/x.css", CompatSite.semMarca("https://a.com/x.css?__mpcompat=1"))
        assertEquals("https://a.com/x.css?v=2", CompatSite.semMarca("https://a.com/x.css?v=2&__mpcompat=1"))
        assertEquals("https://a.com/x.css?v=2&b=3", CompatSite.semMarca("https://a.com/x.css?v=2&__mpcompat=1&b=3"))
    }

    @Test
    fun enderecosRelativosViramCompletos() {
        val base = "https://cdn.site.com/assets/dist/app.css"
        assertEquals("""a{background:url("https://cdn.site.com/assets/img/f.png")}""",
            CompatSite.enderecosCompletos("a{background:url(../img/f.png)}", base))
        assertEquals("""@font-face{src:url("https://cdn.site.com/assets/dist/f.woff2")}""",
            CompatSite.enderecosCompletos("@font-face{src:url('f.woff2')}", base))
        assertEquals("""@font-face{src:url("https://cdn.site.com/r.woff2")}""",
            CompatSite.enderecosCompletos("""@font-face{src:url("/r.woff2")}""", base))
    }

    @Test
    fun enderecosCompletosOuEspeciaisFicamIguais() {
        val base = "https://cdn.site.com/a.css"
        for (css in listOf("a{b:url(https://x.com/i.png)}", "a{b:url(data:image/png;base64,AAA)}",
            "a{b:url(//x.com/i.png)}", "a{b:url(#f)}"))
            assertEquals(css, CompatSite.enderecosCompletos(css, base))
    }
}
