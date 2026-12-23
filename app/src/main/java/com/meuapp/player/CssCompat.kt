package com.meuapp.player

import java.util.Locale
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Modo compatível: converte o visual (CSS) dos sites modernos para navegadores internos antigos
 * (ex.: o WebView 91 de fábrica, que o fabricante não deixa atualizar). Sites feitos com Tailwind 4
 * e parecidos usam recursos que esses navegadores não entendem — e o navegador antigo joga fora
 * a regra inteira, deixando a página "sem visual":
 *  - regras aninhadas (`.a { &:hover { … } }`) → viram regras normais (`.a:hover { … }`);
 *  - camadas (`@layer`) → o conteúdo fica, sem a camada;
 *  - `@media (width >= 40rem)` → `@media (min-width: 40rem)`;
 *  - cores `oklch()`/`oklab()` → `rgb()`; `color-mix()` com cores conhecidas → `rgba()`;
 *  - unidades `dvh`/`svh`/`lvh` → `vh`; `translate:`/`scale:`/`rotate:` → `transform:`.
 * Puro Kotlin (testado em CssCompatTest). Qualquer erro: devolve o CSS original.
 */
object CssCompat {

    // ------------------------------------------------------------ árvore

    private sealed class No
    private class Decl(val texto: String) : No()
    private class Bloco(val prelude: String, val filhos: List<No>) : No()
    private class Instrucao(val texto: String) : No()   // @import …; @layer a, b; @charset …;

    /** Converte; em qualquer problema devolve o original. */
    fun converter(css: String): String = try {
        val raiz = Leitor(css).lerBloco(topo = true)
        val vars = HashMap<String, String>()
        coletarVariaveis(raiz, vars)
        val out = StringBuilder(css.length)
        raiz.forEach { emitir(it, null, emptyList(), vars, out) }
        out.toString()
    } catch (e: Throwable) {
        css
    }

    // ------------------------------------------------------------ leitura

    private class Leitor(val s: String) {
        var i = 0

        /** Lê nós até "}" (ou o fim). */
        fun lerBloco(topo: Boolean = false): List<No> {
            val nos = ArrayList<No>()
            val buf = StringBuilder()
            var parenteses = 0
            var colchetes = 0
            while (i < s.length) {
                val c = s[i]
                when {
                    c == '/' && i + 1 < s.length && s[i + 1] == '*' -> {
                        val fim = s.indexOf("*/", i + 2)
                        i = if (fim < 0) s.length else fim + 2
                        continue
                    }
                    c == '"' || c == '\'' -> { lerTexto(c, buf); continue }
                    c == '\\' && i + 1 < s.length -> { buf.append(c).append(s[i + 1]); i += 2; continue }
                    c == '(' -> parenteses++
                    c == ')' -> if (parenteses > 0) parenteses--
                    c == '[' -> colchetes++
                    c == ']' -> if (colchetes > 0) colchetes--
                    c == '{' && parenteses == 0 && colchetes == 0 -> {
                        val prelude = buf.toString().trim(); buf.setLength(0)
                        i++
                        val filhos = lerBloco()
                        nos += Bloco(prelude, filhos)
                        continue
                    }
                    c == ';' && parenteses == 0 && colchetes == 0 -> {
                        adicionar(buf.toString(), nos); buf.setLength(0); i++; continue
                    }
                    c == '}' && parenteses == 0 && colchetes == 0 -> {
                        adicionar(buf.toString(), nos); buf.setLength(0); i++
                        if (!topo) return nos
                        continue   // "}" sobrando no topo: ignora (o navegador também)
                    }
                }
                buf.append(c); i++
            }
            adicionar(buf.toString(), nos)
            return nos
        }

        private fun lerTexto(aspas: Char, buf: StringBuilder) {
            buf.append(aspas); i++
            while (i < s.length) {
                val c = s[i]
                buf.append(c); i++
                if (c == '\\' && i < s.length) { buf.append(s[i]); i++; continue }
                if (c == aspas || c == '\n') return
            }
        }

        private fun adicionar(t: String, nos: MutableList<No>) {
            val x = t.trim()
            if (x.isEmpty()) return
            nos += if (x.startsWith("@")) Instrucao(x) else Decl(x)
        }
    }

    // ------------------------------------------------------------ variáveis globais (para color-mix)

    private fun coletarVariaveis(nos: List<No>, vars: MutableMap<String, String>) {
        for (n in nos) if (n is Bloco) {
            val p = n.prelude
            if (p.startsWith("@layer") || p.startsWith("@media") || p.startsWith("@supports")) { coletarVariaveis(n.filhos, vars); continue }
            if (p.startsWith("@")) continue
            val partes = dividirVirgulas(p).map { it.trim() }
            if (partes.any { it == ":root" || it == ":host" || it == "html" || it == ":where(:root)" })
                n.filhos.forEach { d ->
                    if (d is Decl && d.texto.startsWith("--")) {
                        val k = d.texto.substringBefore(':').trim()
                        vars[k] = trocarCores(d.texto.substringAfter(':').trim().removeSuffix("!important").trim())
                    }
                }
        }
    }

    // ------------------------------------------------------------ escrita (achatando)

    private val OPACOS = listOf("@keyframes", "@-webkit-keyframes", "@font-face", "@page", "@property",
        "@counter-style", "@font-feature-values", "@font-palette-values", "@view-transition")

    /**
     * Escreve [n] como CSS sem aninhamento. [pai] = seletor da regra de fora (ou null);
     * [envoltorios] = @media/@supports/@container que envolvem a regra.
     */
    private fun emitir(n: No, pai: String?, envoltorios: List<String>, vars: Map<String, String>, out: StringBuilder) {
        when (n) {
            is Instrucao -> {
                // "@layer a, b;" some; "@import"/"@charset"/"@namespace" ficam (só valem no topo)
                if (n.texto.startsWith("@layer")) return
                if (pai == null && envoltorios.isEmpty()) out.append(n.texto).append(';')
            }
            is Decl -> { /* declarações soltas são tratadas pela regra que as contém */ }
            is Bloco -> {
                val p = n.prelude
                val nome = if (p.startsWith("@")) p.substringBefore(' ').substringBefore('(').lowercase(Locale.ROOT) else ""
                when {
                    nome == "@layer" -> n.filhos.forEach { emitir(it, pai, envoltorios, vars, out) }
                    nome == "@starting-style" -> {}   // o navegador antigo não entende: some
                    nome == "@media" -> {
                        val e = envoltorios + ("@media " + mediaAntiga(p.removePrefix("@media").trim()))
                        emitirFilhos(n, pai, e, vars, out)
                    }
                    nome == "@supports" || nome == "@container" || nome == "@scope" || nome == "@document" ->
                        emitirFilhos(n, pai, envoltorios + p, vars, out)
                    nome.isNotEmpty() && OPACOS.any { nome == it } -> envolver(envoltorios, out) { escreverOpaco(n, vars, it) }
                    nome.isNotEmpty() -> envolver(envoltorios, out) { escreverOpaco(n, vars, it) }
                    else -> {
                        val seletor = resolverSeletor(p, pai)
                        val decls = n.filhos.filterIsInstance<Decl>().map { valor(it.texto, vars) }
                        if (decls.isNotEmpty()) envolver(envoltorios, out) { o ->
                            o.append(seletor).append('{').append(comTransform(decls).joinToString(";")).append('}')
                        }
                        n.filhos.filterIsInstance<Bloco>().forEach { emitir(it, seletor, envoltorios, vars, out) }
                    }
                }
            }
        }
    }

    /** Filhos de um @media/@supports: dentro de uma regra, as declarações diretas viram "pai { … }". */
    private fun emitirFilhos(n: Bloco, pai: String?, envoltorios: List<String>, vars: Map<String, String>, out: StringBuilder) {
        if (pai != null) {
            val decls = n.filhos.filterIsInstance<Decl>().map { valor(it.texto, vars) }
            if (decls.isNotEmpty()) envolver(envoltorios, out) { o ->
                o.append(pai).append('{').append(comTransform(decls).joinToString(";")).append('}')
            }
        }
        n.filhos.forEach { if (it !is Decl) emitir(it, pai, envoltorios, vars, out) }
    }

    private inline fun envolver(envoltorios: List<String>, out: StringBuilder, conteudo: (StringBuilder) -> Unit) {
        envoltorios.forEach { out.append(it).append('{') }
        conteudo(out)
        repeat(envoltorios.size) { out.append('}') }
    }

    /** @keyframes, @font-face…: como estão (só as cores e unidades convertidas). */
    private fun escreverOpaco(n: Bloco, vars: Map<String, String>, out: StringBuilder) {
        out.append(n.prelude).append('{')
        val decls = n.filhos.filterIsInstance<Decl>().map { valor(it.texto, vars) }
        out.append(decls.joinToString(";"))
        if (decls.isNotEmpty() && n.filhos.any { it is Bloco }) out.append(';')
        n.filhos.forEach { if (it is Bloco) escreverOpaco(it, vars, out) }
        out.append('}')
    }

    // ------------------------------------------------------------ seletores

    /** "&:hover" dentro de ".a" → ".a:hover"; "p" dentro de ".a" → ".a p"; listas com vírgula viram :is(). */
    internal fun resolverSeletor(filho: String, pai: String?): String {
        if (pai == null) return filho.replace("&", ":root")
        val paiUso = if (dividirVirgulas(pai).size > 1) ":is($pai)" else pai
        return dividirVirgulas(filho).joinToString(",") { parte ->
            val x = parte.trim()
            if (temE(x)) trocarE(x, paiUso) else "$paiUso $x"
        }
    }

    private fun temE(s: String): Boolean {
        var colchete = 0
        var aspas: Char? = null
        for (c in s) {
            if (aspas != null) { if (c == aspas) aspas = null; continue }
            when (c) { '"', '\'' -> aspas = c; '[' -> colchete++; ']' -> colchete--; '&' -> if (colchete == 0) return true }
        }
        return false
    }

    private fun trocarE(s: String, por: String): String {
        val sb = StringBuilder()
        var colchete = 0
        var aspas: Char? = null
        for (c in s) {
            if (aspas != null) { sb.append(c); if (c == aspas) aspas = null; continue }
            when (c) {
                '"', '\'' -> { aspas = c; sb.append(c) }
                '[' -> { colchete++; sb.append(c) }
                ']' -> { colchete--; sb.append(c) }
                '&' -> if (colchete == 0) sb.append(por) else sb.append(c)
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }

    /** Divide por vírgulas de fora de parênteses, colchetes e aspas. */
    internal fun dividirVirgulas(s: String): List<String> {
        val r = ArrayList<String>()
        var prof = 0
        var aspas: Char? = null
        var ini = 0
        for ((k, c) in s.withIndex()) {
            if (aspas != null) { if (c == aspas) aspas = null; continue }
            when (c) {
                '"', '\'' -> aspas = c
                '(', '[' -> prof++
                ')', ']' -> prof--
                ',' -> if (prof == 0) { r += s.substring(ini, k); ini = k + 1 }
            }
        }
        r += s.substring(ini)
        return r
    }

    // ------------------------------------------------------------ @media

    private val FAIXA = Regex("\\(\\s*(width|height|aspect-ratio)\\s*(>=|<=|>|<)\\s*([^)]+?)\\s*\\)")
    private val FAIXA_INVERTIDA = Regex("\\(\\s*([^()<>=]+?)\\s*(>=|<=|>|<)\\s*(width|height)\\s*\\)")

    /** "(width >= 40rem)" → "(min-width: 40rem)"; "(width < 40rem)" → "(max-width: 39.99rem)". */
    internal fun mediaAntiga(prelude: String): String {
        var p = FAIXA.replace(prelude) { m ->
            val (prop, op, v) = m.destructured
            faixa(prop, op, v.trim()) ?: m.value
        }
        p = FAIXA_INVERTIDA.replace(p) { m ->
            val (v, op, prop) = m.destructured
            val inverso = when (op) { ">=" -> "<="; "<=" -> ">="; ">" -> "<"; else -> ">" }
            faixa(prop, inverso, v.trim()) ?: m.value
        }
        return p
    }

    private fun faixa(prop: String, op: String, v: String): String? = when (op) {
        ">=" -> "(min-$prop: $v)"
        "<=" -> "(max-$prop: $v)"
        ">" -> "(min-$prop: ${ajustar(v, +1) ?: v})"
        "<" -> "(max-$prop: ${ajustar(v, -1) ?: v})"
        else -> null
    }

    /** Um pouquinho acima/abaixo do limite ("<40rem" vira "max-width: 39.99rem"). */
    private fun ajustar(v: String, sinal: Int): String? {
        val m = Regex("^(-?\\d*\\.?\\d+)([a-z%]*)$").find(v.trim()) ?: return null
        val n = m.groupValues[1].toDoubleOrNull() ?: return null
        val u = m.groupValues[2]
        val passo = if (u == "px" || u.isEmpty()) 0.02 else 0.01
        return numero(n + sinal * passo) + u
    }

    private fun numero(d: Double): String {
        val s = String.format(Locale.ROOT, "%.4f", d).trimEnd('0').trimEnd('.')
        return if (s == "-0") "0" else s
    }

    // ------------------------------------------------------------ valores

    private val UNIDADE_TELA = Regex("(?<=[\\d.])([dsl])v(h|w|min|max)\\b")

    /** Uma declaração com as cores e unidades novas trocadas. */
    private fun valor(decl: String, vars: Map<String, String>): String {
        if (!decl.contains(':')) return decl
        val prop = decl.substringBefore(':')
        var v = decl.substringAfter(':')
        v = trocarCores(v)
        if (v.contains("color-mix(", true)) v = trocarColorMix(v, vars)
        v = UNIDADE_TELA.replace(v) { "v" + it.groupValues[2] }
        return "$prop:$v"
    }

    /** "translate: a b" etc. → também um "transform" (o navegador antigo só conhece este). */
    private fun comTransform(decls: List<String>): List<String> {
        val props = decls.associate { it.substringBefore(':').trim().lowercase(Locale.ROOT) to it.substringAfter(':').trim() }
        if ("transform" in props) return decls
        val partes = ArrayList<String>()
        props["translate"]?.let { t -> semImportant(t)?.let { val a = separarEspacos(it); if (a.isNotEmpty() && it != "none")
            partes += if (a.size >= 3) "translate3d(${a[0]},${a[1]},${a[2]})" else "translate(${a.joinToString(",")})" } }
        props["rotate"]?.let { r -> semImportant(r)?.let { if (it != "none" && separarEspacos(it).size == 1) partes += "rotate($it)" } }
        props["scale"]?.let { s -> semImportant(s)?.let { val a = separarEspacos(it); if (a.isNotEmpty() && it != "none")
            partes += if (a.size >= 3) "scale3d(${a[0]},${a[1]},${a[2]})" else "scale(${a.joinToString(",")})" } }
        if (partes.isEmpty()) return decls
        val imp = listOf("translate", "rotate", "scale").any { props[it]?.endsWith("!important") == true }
        return decls + ("transform:" + partes.joinToString(" ") + if (imp) " !important" else "")
    }

    private fun semImportant(v: String) = v.removeSuffix("!important").trim().takeIf { it.isNotEmpty() }

    /** Divide por espaços de fora de parênteses ("var(--a) calc(1px + 2px)" → 2 partes). */
    private fun separarEspacos(s: String): List<String> {
        val r = ArrayList<String>()
        var prof = 0
        val b = StringBuilder()
        for (c in s.trim()) {
            when {
                c == '(' -> { prof++; b.append(c) }
                c == ')' -> { prof--; b.append(c) }
                c.isWhitespace() && prof == 0 -> { if (b.isNotEmpty()) { r += b.toString(); b.setLength(0) } }
                else -> b.append(c)
            }
        }
        if (b.isNotEmpty()) r += b.toString()
        return r
    }

    // ------------------------------------------------------------ cores

    private val OKLCH = Regex("(?i)\\boklch\\(([^()]*)\\)")
    private val OKLAB = Regex("(?i)\\boklab\\(([^()]*)\\)")

    internal fun trocarCores(v: String): String {
        var r = v
        if (r.contains("okl", true)) {
            r = OKLCH.replace(r) { m -> oklch(m.groupValues[1]) ?: m.value }
            r = OKLAB.replace(r) { m -> oklab(m.groupValues[1]) ?: m.value }
        }
        return r
    }

    /** Partes de uma cor: "L C H / A" → ([L, C, H], A). */
    private fun partesCor(s: String): Pair<List<String>, String?>? {
        val alfa = s.substringAfter('/', "").trim().takeIf { s.contains('/') }
        val base = s.substringBefore('/').trim().split(Regex("[\\s,]+")).filter { it.isNotEmpty() }
        if (base.size != 3) return null
        return base to alfa
    }

    private fun num(s: String, cem: Double): Double? = when {
        s.equals("none", true) -> 0.0
        s.endsWith("%") -> s.dropLast(1).toDoubleOrNull()?.let { it / 100 * cem }
        else -> s.toDoubleOrNull()
    }

    private fun alfa(s: String?): Double? = if (s == null) 1.0 else when {
        s.endsWith("%") -> s.dropLast(1).toDoubleOrNull()?.div(100)
        s.equals("none", true) -> 1.0
        else -> s.toDoubleOrNull()
    }

    private fun angulo(s: String): Double? = when {
        s.equals("none", true) -> 0.0
        s.endsWith("deg") -> s.dropLast(3).toDoubleOrNull()
        s.endsWith("grad") -> s.dropLast(4).toDoubleOrNull()?.times(0.9)
        s.endsWith("rad") -> s.dropLast(3).toDoubleOrNull()?.times(180 / Math.PI)
        s.endsWith("turn") -> s.dropLast(4).toDoubleOrNull()?.times(360)
        else -> s.toDoubleOrNull()
    }

    internal fun oklch(conteudo: String): String? {
        if (conteudo.contains("var(") || conteudo.contains("calc(")) return null
        val (p, a) = partesCor(conteudo) ?: return null
        val l = num(p[0], 1.0) ?: return null
        val c = num(p[1], 0.4) ?: return null
        val h = angulo(p[2]) ?: return null
        val al = alfa(a) ?: return null
        val rad = h * Math.PI / 180
        return deOklab(l, c * cos(rad), c * sin(rad), al)
    }

    internal fun oklab(conteudo: String): String? {
        if (conteudo.contains("var(") || conteudo.contains("calc(")) return null
        val (p, a) = partesCor(conteudo) ?: return null
        val l = num(p[0], 1.0) ?: return null
        val aa = num(p[1], 0.4) ?: return null
        val bb = num(p[2], 0.4) ?: return null
        val al = alfa(a) ?: return null
        return deOklab(l, aa, bb, al)
    }

    /** OKLab → sRGB (a conversão oficial de Björn Ottosson), com o resultado limitado a 0–255. */
    private fun deOklab(l: Double, a: Double, b: Double, alfa: Double): String {
        val r = rgbDeOklab(l, a, b)
        return textoRgb(r[0], r[1], r[2], alfa)
    }

    private fun rgbDeOklab(l: Double, a: Double, b: Double): DoubleArray {
        val l1 = (l + 0.3963377774 * a + 0.2158037573 * b).pow(3)
        val m1 = (l - 0.1055613458 * a - 0.0638541728 * b).pow(3)
        val s1 = (l - 0.0894841775 * a - 1.2914855480 * b).pow(3)
        val rl = 4.0767416621 * l1 - 3.3077115913 * m1 + 0.2309699292 * s1
        val gl = -1.2684380046 * l1 + 2.6097574011 * m1 - 0.3413193965 * s1
        val bl = -0.0041960863 * l1 - 0.7034186147 * m1 + 1.7076147010 * s1
        return doubleArrayOf(gama(rl), gama(gl), gama(bl))
    }

    private fun gama(x: Double): Double {
        val v = if (x <= 0.0031308) 12.92 * x else 1.055 * x.pow(1 / 2.4) - 0.055
        return (v * 255).coerceIn(0.0, 255.0)
    }

    private fun textoRgb(r: Double, g: Double, b: Double, alfa: Double): String {
        val (ri, gi, bi) = Triple(r.roundToInt(), g.roundToInt(), b.roundToInt())
        return if (alfa >= 0.9995) "rgb($ri,$gi,$bi)" else "rgba($ri,$gi,$bi,${numero(alfa.coerceIn(0.0, 1.0))})"
    }

    // ------------------------------------------------------------ color-mix

    private class Rgba(val r: Double, val g: Double, val b: Double, val a: Double)

    /** Cor simples → componentes (só as que dá para saber sem a página). */
    private fun lerCor(s0: String, vars: Map<String, String>, prof: Int = 0): Rgba? {
        val s = s0.trim()
        if (prof > 5) return null
        Regex("^var\\(\\s*(--[\\w-]+)\\s*(?:,\\s*(.+))?\\)$").find(s)?.let { m ->
            val v = vars[m.groupValues[1]] ?: m.groupValues[2].takeIf { it.isNotBlank() } ?: return null
            return lerCor(v, vars, prof + 1)
        }
        if (s.equals("transparent", true)) return Rgba(0.0, 0.0, 0.0, 0.0)
        if (s.equals("black", true)) return Rgba(0.0, 0.0, 0.0, 1.0)
        if (s.equals("white", true)) return Rgba(255.0, 255.0, 255.0, 1.0)
        if (s.startsWith("#")) {
            val h = s.drop(1)
            fun hx(t: String) = t.toIntOrNull(16)?.toDouble()
            return when (h.length) {
                3, 4 -> {
                    val c = h.map { "$it$it" }
                    Rgba(hx(c[0]) ?: return null, hx(c[1]) ?: return null, hx(c[2]) ?: return null, if (h.length == 4) (hx(c[3]) ?: return null) / 255 else 1.0)
                }
                6, 8 -> Rgba(hx(h.substring(0, 2)) ?: return null, hx(h.substring(2, 4)) ?: return null, hx(h.substring(4, 6)) ?: return null,
                    if (h.length == 8) (hx(h.substring(6, 8)) ?: return null) / 255 else 1.0)
                else -> null
            }
        }
        Regex("(?i)^rgba?\\(([^()]*)\\)$").find(s)?.let { m ->
            val alfaTxt = m.groupValues[1].substringAfter('/', "").trim().takeIf { m.groupValues[1].contains('/') }
            val ps = m.groupValues[1].substringBefore('/').split(Regex("[\\s,]+")).filter { it.isNotEmpty() }
            if (ps.size !in 3..4) return null
            fun canal(t: String) = if (t.endsWith("%")) t.dropLast(1).toDoubleOrNull()?.times(2.55) else t.toDoubleOrNull()
            val a = alfa(alfaTxt ?: ps.getOrNull(3)) ?: return null
            return Rgba(canal(ps[0]) ?: return null, canal(ps[1]) ?: return null, canal(ps[2]) ?: return null, a)
        }
        if (s.contains("okl", true)) {
            val t = trocarCores(s)
            if (t != s) return lerCor(t, vars, prof + 1)
        }
        return null
    }

    private fun trocarColorMix(v: String, vars: Map<String, String>): String {
        val sb = StringBuilder()
        var i = 0
        while (i < v.length) {
            val k = v.indexOf("color-mix(", i, ignoreCase = true)
            if (k < 0) { sb.append(v, i, v.length); break }
            sb.append(v, i, k)
            // acha o ")" que fecha
            var prof = 0; var j = k + "color-mix".length
            while (j < v.length) { if (v[j] == '(') prof++ else if (v[j] == ')') { prof--; if (prof == 0) break }; j++ }
            if (j >= v.length) { sb.append(v, k, v.length); break }
            val dentro = v.substring(k + "color-mix(".length, j)
            sb.append(colorMix(dentro, vars) ?: v.substring(k, j + 1))
            i = j + 1
        }
        return sb.toString()
    }

    /** "in oklab, C1 p1, C2 p2" → rgba (mistura em sRGB com transparência, boa aproximação). */
    internal fun colorMix(dentro: String, vars: Map<String, String> = emptyMap()): String? {
        val ps = dividirVirgulas(dentro).map { it.trim() }
        if (ps.size != 3 || !ps[0].startsWith("in ")) return null
        fun corEPct(t: String): Pair<Rgba, Double?>? {
            val m = Regex("^(.*?)(?:\\s+(\\d*\\.?\\d+)%)?$").find(t) ?: return null
            val cor = lerCor(m.groupValues[1], vars) ?: return null
            return cor to m.groupValues[2].takeIf { it.isNotEmpty() }?.toDoubleOrNull()?.div(100)
        }
        val (c1, p1x) = corEPct(ps[1]) ?: return null
        val (c2, p2x) = corEPct(ps[2]) ?: return null
        var p1 = p1x ?: p2x?.let { 1 - it } ?: 0.5
        var p2 = p2x ?: (1 - p1)
        val soma = p1 + p2
        if (soma <= 0) return null
        val fatorAlfa = if (soma < 1) soma else 1.0
        p1 /= soma; p2 /= soma
        // mistura com alfa pré-multiplicado (como o navegador faz)
        val a = c1.a * p1 + c2.a * p2
        if (a <= 0.0) return textoRgb(0.0, 0.0, 0.0, 0.0)
        val r = (c1.r * c1.a * p1 + c2.r * c2.a * p2) / a
        val g = (c1.g * c1.a * p1 + c2.g * c2.a * p2) / a
        val b = (c1.b * c1.a * p1 + c2.b * c2.a * p2) / a
        return textoRgb(r, g, b, a * fatorAlfa)
    }
}
