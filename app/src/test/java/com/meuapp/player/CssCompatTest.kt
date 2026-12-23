package com.meuapp.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Modo compatível: o visual moderno (Tailwind 4 e parecidos) convertido para navegador antigo. */
class CssCompatTest {
    private fun c(css: String) = CssCompat.converter(css)

    @Test
    fun cssSimplesFicaIgual() {
        assertEquals(".a{color:red;margin:0}", c(".a { color: red; margin: 0 }").replace(": ", ":").replace("; ", ";"))
    }

    @Test
    fun camadasSomemMasOConteudoFica() {
        val r = c("@layer theme, base, utilities; @layer base { *, ::before { box-sizing: border-box } } @layer utilities { .flex { display: flex } }")
        assertFalse(r.contains("@layer"))
        assertTrue(r.contains("*, ::before{box-sizing: border-box}") || r.contains("*, ::before{box-sizing:border-box}"))
        assertTrue(r.contains(".flex{display: flex}") || r.contains(".flex{display:flex}"))
        // a ordem é mantida: base antes de utilities
        assertTrue(r.indexOf("box-sizing") < r.indexOf("display"))
    }

    @Test
    fun aninhamentoViraRegrasNormais() {
        val r = c(".btn { color: red; &:hover { color: blue } & .icone { width: 1rem } .x & { margin: 0 } > span { gap: 0 } }")
        assertTrue(r, r.contains(".btn{color: red}"))
        assertTrue(r, r.contains(".btn:hover{color: blue}"))
        assertTrue(r, r.contains(".btn .icone{width: 1rem}"))
        assertTrue(r, r.contains(".x .btn{margin: 0}"))
        assertTrue(r, r.contains(".btn > span{gap: 0}"))
        assertFalse(r.contains("&"))
    }

    @Test
    fun variantesDoTailwind4() {
        // md:flex e hover:bg-… como o Tailwind 4 gera
        val r = c(".md\\:flex { @media (width >= 48rem) { display: flex; } }" +
            ".hover\\:bg-azul { &:hover { @media (hover: hover) { background-color: oklch(62.3% 0.214 259.815); } } }")
        assertTrue(r, r.contains("@media (min-width: 48rem){.md\\:flex{display: flex}}"))
        assertTrue(r, r.contains("@media (hover: hover){.hover\\:bg-azul:hover{background-color: rgb("))
        assertFalse(r.contains("oklch"))
    }

    @Test
    fun seletorComVirgulaNoPaiUsaIs() {
        assertEquals(":is(.a,.b):hover", CssCompat.resolverSeletor("&:hover", ".a,.b"))
        assertEquals(".a p,.a li", CssCompat.resolverSeletor("p, li", ".a"))
        // "&" dentro de atributo não é o pai
        assertEquals(".a [data-x=\"&\"]", CssCompat.resolverSeletor("[data-x=\"&\"]", ".a"))
    }

    @Test
    fun mediaComFaixa() {
        assertEquals("(min-width: 40rem)", CssCompat.mediaAntiga("(width >= 40rem)"))
        assertEquals("(max-width: 39.99rem)", CssCompat.mediaAntiga("(width < 40rem)"))
        assertEquals("(max-width: 767.98px)", CssCompat.mediaAntiga("(width < 768px)"))
        assertEquals("(max-height: 30em)", CssCompat.mediaAntiga("(height <= 30em)"))
        assertEquals("(min-width: 40rem)", CssCompat.mediaAntiga("(40rem <= width)"))
        assertEquals("(prefers-color-scheme: dark)", CssCompat.mediaAntiga("(prefers-color-scheme: dark)"))
    }

    @Test
    fun coresOklchViramRgb() {
        assertEquals("rgb(255,255,255)", CssCompat.oklch("100% 0 0"))
        assertEquals("rgb(0,0,0)", CssCompat.oklch("0% 0 0"))
        // azul-500 do Tailwind 4 ≈ #2b7fff
        val azul = CssCompat.oklch("62.3% 0.214 259.815")!!
        val (r, g, b) = Regex("rgb\\((\\d+),(\\d+),(\\d+)\\)").find(azul)!!.destructured
        assertTrue(azul, r.toInt() in 35..55 && g.toInt() in 120..135 && b.toInt() in 245..255)
        assertEquals("rgba(255,255,255,0.5)", CssCompat.oklch("1 0 0 / 50%"))
        // com variável não dá para converter: fica como está
        assertEquals(null, CssCompat.oklch("var(--l) 0.1 200"))
    }

    @Test
    fun variaveisDoTemaConvertidas() {
        val r = c(":root, :host { --color-red-500: oklch(63.7% 0.237 25.331); --spacing: .25rem }")
        assertFalse(r.contains("oklch"))
        assertTrue(r.contains("--color-red-500: rgb("))
    }

    @Test
    fun colorMixComCoresConhecidas() {
        assertEquals("rgba(0,0,0,0.5)", CssCompat.colorMix("in oklab, black 50%, transparent"))
        assertEquals("rgb(128,128,128)", CssCompat.colorMix("in srgb, #000 50%, #fff"))
        // com variável do tema
        val r = c(":root{--color-black:#000} .bg-black\\/50{background-color:color-mix(in oklab, var(--color-black) 50%, transparent)}")
        assertTrue(r, r.contains("background-color:rgba(0,0,0,0.5)"))
        // cor desconhecida (currentColor): fica como está
        assertEquals(null, CssCompat.colorMix("in oklab, currentColor 50%, transparent"))
    }

    @Test
    fun suportesComAlternativaFicam() {
        // o Tailwind 4 põe a cor simples antes e a moderna num @supports: o navegador antigo usa a simples
        val r = c(".x { background-color: #00000080; @supports (color: color-mix(in lab, red, red)) { background-color: color-mix(in oklab, red 50%, blue); } }")
        assertTrue(r, r.contains(".x{background-color: #00000080}"))
        assertTrue(r, r.contains("@supports (color: color-mix(in lab, red, red)){.x{background-color: "))
    }

    @Test
    fun unidadesDeTelaNovas() {
        val r = c(".h-dvh { height: 100dvh } .min-h-svh { min-height: 100svh }")
        assertTrue(r, r.contains("height: 100vh"))
        assertTrue(r, r.contains("min-height: 100vh"))
    }

    @Test
    fun translateEScaleViramTransform() {
        val r = c(".t { translate: var(--tw-translate-x) var(--tw-translate-y); }")
        assertTrue(r, r.contains("transform:translate(var(--tw-translate-x),var(--tw-translate-y))"))
        val s = c(".s { scale: 1.05 1.05 }")
        assertTrue(s, s.contains("transform:scale(1.05,1.05)"))
        // com transform próprio, não mexe
        assertFalse(c(".u { translate: 1px; transform: rotate(1deg) }").contains("translate(1px)"))
    }

    @Test
    fun keyframesEFontesFicamComoEstao() {
        val r = c("@keyframes spin { to { transform: rotate(360deg) } } @font-face { font-family: X; src: url(a.woff2) }")
        assertTrue(r, r.contains("@keyframes spin{to{transform: rotate(360deg)}}"))
        assertTrue(r, r.contains("@font-face{font-family: X;src: url(a.woff2)}"))
    }

    @Test
    fun textosComentariosEUrlNaoQuebram() {
        val r = c("/* {comentário} */ .a::before { content: \"a{b};c\" } .b { background: url(data:image/svg+xml;base64,AAA=) }")
        assertTrue(r, r.contains("content: \"a{b};c\""))
        assertTrue(r, r.contains("url(data:image/svg+xml;base64,AAA=)"))
        assertFalse(r.contains("comentário"))
    }

    @Test
    fun startingStyleSome() {
        val r = c(".d { opacity: 1; @starting-style { opacity: 0 } }")
        assertTrue(r, r.contains(".d{opacity: 1}"))
        assertFalse(r.contains("starting-style"))
    }

    @Test
    fun importFicaNoTopo() {
        assertTrue(c("@import url(x.css); .a{b:c}").startsWith("@import url(x.css);"))
    }

    @Test
    fun cssQuebradoNaoDerrubaNada() {
        // chave sobrando, sem fechar etc.: devolve algo (nunca uma exceção)
        c(".a { color: red; } } .b { color: blue")
        c("")
        c("@media (width >= 1px) { .x { &:hover { a: b")
    }

    @Test
    fun exemploRealDoTailwind4() {
        val css = """
            @layer properties{@supports (((-webkit-hyphens:none)) and (not (margin-trim:inline))) or ((-moz-orient:inline) and (not (color:rgb(from red r g b)))){*,:before,:after,::backdrop{--tw-border-style:solid}}}
            @layer theme{:root,:host{--color-white:#fff;--color-gray-900:oklch(21% .034 264.665);--breakpoint-md:48rem}}
            @layer utilities{.container{width:100%;@media (width>=40rem){max-width:40rem}@media (width>=48rem){max-width:48rem}}
            .bg-gray-900{background-color:var(--color-gray-900)}
            .text-white\/80{color:#fffc;@supports (color:color-mix(in lab, red, red)){color:color-mix(in oklab,var(--color-white)80%,transparent)}}
            .md\:hidden{@media (width>=48rem){display:none}}}
        """.trimIndent()
        val r = c(css)
        assertFalse(r, r.contains("@layer"))
        assertFalse(r, r.contains("oklch"))
        assertFalse(r, r.contains("&"))
        assertTrue(r, r.contains(".container{width:100%}"))
        assertTrue(r, r.contains("@media (min-width: 40rem){.container{max-width:40rem}}"))
        assertTrue(r, r.contains("@media (min-width: 48rem){.md\\:hidden{display:none}}"))
        assertTrue(r, r.contains(".text-white\\/80{color:#fffc}"))
        assertTrue(r, r.contains("--color-gray-900:rgb("))
    }
}
