package com.meuapp.player

/**
 * Tradução de JavaScript novo para navegador interno antigo (ex.: WebView 91 travado pelo fabricante).
 *
 * O bloco `static { … }` dentro de uma classe (Chrome 94) é erro de escrita nos anteriores: o arquivo INTEIRO deixa de
 * valer, e nenhum complemento resolve. É o que deixava em branco o login do pCloud (o leitor de PDF deles usa um).
 * Vira um campo privado com o mesmo efeito, na mesma ordem e com o mesmo `this`: `static #mp0=(()=>{ … })();`
 *
 * Puro Kotlin (testado em JsCompatTest). Na dúvida, o trecho fica como estava.
 */
object JsCompat {
    private val INICIO = Regex("static\\s*\\{")

    /** O texto convertido, ou o próprio texto se não havia nada para converter. */
    fun converter(js: String): String {
        var i = 0
        var n = 0
        var sb: StringBuilder? = null
        while (true) {
            // (busca simples primeiro: o arquivo pode ter mais de 10 MB)
            val m = js.indexOf("static", i).takeIf { it >= 0 }?.let { INICIO.find(js, it) } ?: break
            val abre = m.range.last
            val fim = if (comecaMembro(js, m.range.first)) fechamento(js, abre) else -1
            val s = sb ?: StringBuilder(js.length + 64).also { sb = it }
            if (fim < 0) { s.append(js, i, abre + 1); i = abre + 1; continue }
            s.append(js, i, m.range.first).append("static #mp").append(n++).append("=(()=>").append(js, abre, fim + 1).append(")();")
            i = fim + 1
        }
        return if (n == 0) js else sb!!.append(js, i, js.length).toString()
    }

    /** Antes de um membro de classe só vem o começo da classe ou o fim do membro anterior. */
    private fun comecaMembro(s: String, em: Int): Boolean {
        var k = em - 1
        while (k >= 0 && s[k].isWhitespace()) k--
        return k >= 0 && (s[k] == '{' || s[k] == '}' || s[k] == ';' || (s[k] == '/' && k > 0 && s[k - 1] == '*'))
    }

    /** Posição da chave que fecha a de [abre], pulando textos, comentários e expressões regulares; -1 se não achar. */
    private fun fechamento(s: String, abre: Int): Int {
        var nivel = 0
        var i = abre
        while (i < s.length) {
            when (val c = s[i]) {
                '{' -> nivel++
                '}' -> if (--nivel == 0) return i
                '"', '\'' -> i = fimDoTexto(s, i, c)
                '`' -> i = fimDoModelo(s, i)
                '/' -> i = when {
                    s.startsWith("//", i) -> s.indexOf('\n', i)
                    s.startsWith("/*", i) -> s.indexOf("*/", i + 2).let { if (it < 0) -1 else it + 1 }
                    comecaRegex(s, i) -> fimDaRegex(s, i)
                    else -> i
                }
            }
            if (i < 0) return -1
            i++
        }
        return -1
    }

    private fun fimDoTexto(s: String, em: Int, aspas: Char): Int {
        var i = em + 1
        while (i < s.length) { if (s[i] == '\\') i++ else if (s[i] == aspas) return i; i++ }
        return -1
    }

    /** Fim de um texto entre crases, que pode ter código dentro de `${ }`. */
    private fun fimDoModelo(s: String, em: Int): Int {
        var i = em + 1
        while (i < s.length) {
            if (s[i] == '\\') i++
            else if (s[i] == '`') return i
            else if (s.startsWith("\${", i)) { i = fechamento(s, i + 1); if (i < 0) return -1 }
            i++
        }
        return -1
    }

    private fun comecaRegex(s: String, em: Int): Boolean {
        var k = em - 1
        while (k >= 0 && s[k].isWhitespace()) k--
        if (k < 0 || s[k] in "(,=:[!&|?{};+-*%~^<>") return true
        var p = k
        while (p >= 0 && (s[p].isLetterOrDigit() || s[p] == '_' || s[p] == '$' || s[p] == '.')) p--
        return s.substring(p + 1, k + 1) in setOf("return", "typeof", "case", "in", "of", "void", "delete", "do", "else", "throw")
    }

    private fun fimDaRegex(s: String, em: Int): Int {
        var i = em + 1
        var classe = false
        while (i < s.length) {
            when (s[i]) {
                '\\' -> i++
                '[' -> classe = true
                ']' -> classe = false
                '\n' -> return -1
                '/' -> if (!classe) return i
            }
            i++
        }
        return -1
    }
}
