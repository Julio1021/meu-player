package com.meuapp.player

/**
 * O número na frente do nome dos vídeos do VK ("011 - Assunto"): ler, formatar, achar repetidos,
 * os que faltam na lista e se o vídeo está no lugar do número dele. Contas puras (testadas).
 */
internal object NumeroVideo {
    /** "15 - Assunto", "015 – Assunto", "7) Assunto", "3. Assunto". Não pega "05.1 - …" nem "2024 em revisão". */
    private val NA_FRENTE = Regex("^(\\d{1,4})\\s*(?:[-–—)]|\\.(?=\\s))\\s*")

    /** Tamanho máximo do nome no VK. */
    const val MAX_NOME = 128

    /** O número como está escrito no nome (null = sem número) e o resto. */
    data class Partes(val numero: String?, val assunto: String)

    fun separar(nome: String): Partes {
        val t = limpar(nome)
        val m = NA_FRENTE.find(t) ?: return Partes(null, t)
        val resto = t.substring(m.range.last + 1).trim()
        return if (resto.isEmpty()) Partes(null, t) else Partes(m.groupValues[1], resto)   // só o número: é o nome
    }

    fun limpar(s: String) = s.replace(Regex("\\s+"), " ").trim()

    fun valor(nome: String): Int? = separar(nome).numero?.toIntOrNull()

    /**
     * Com quantos dígitos escrever o número: o que a lista já usa ("001" mesmo com 60 vídeos),
     * nunca menos que o tamanho da lista pede (134 vídeos = 3 dígitos).
     */
    fun digitos(nomes: List<String>): Int {
        val pelaLista = nomes.size.coerceAtLeast(1).toString().length
        val usados = nomes.mapNotNull { separar(it).numero?.length }
        val comum = usados.groupingBy { it }.eachCount().maxWithOrNull(compareBy({ it.value }, { it.key }))?.key ?: 0
        return maxOf(pelaLista, comum)
    }

    /** "2" → "002"; vazio → "" (sem número). */
    fun formatar(digitado: String, digitos: Int): String {
        val n = digitado.filter(Char::isDigit).toIntOrNull() ?: return ""
        return n.toString().padStart(digitos, '0')
    }

    /** Nome completo: "002 - Assunto" ou só o assunto. */
    fun montar(numero: String, assunto: String): String =
        ((if (numero.isEmpty()) "" else "$numero - ") + limpar(assunto)).take(MAX_NOME).trim()

    /** Posição (0…) de outro vídeo da lista que já usa este número, ou null. */
    fun repetidoEm(nomes: List<String>, indice: Int, numero: Int): Int? =
        nomes.indices.firstOrNull { it != indice && valor(nomes[it]) == numero }

    /**
     * Números pulados na numeração da lista. Vazio quando a lista
     * não está numerada em sequência ou falta coisa demais para ser só um buraco.
     */
    fun faltando(nomes: List<String>, maximo: Int = 12): List<Int> {
        // maior trecho seguido: um "2024 - Revisão" solto no meio não conta como fim da numeração
        val trechos = ArrayList<MutableList<Int>>()
        nomes.mapNotNull { valor(it) }.filter { it > 0 }.distinct().sorted().forEach { n ->
            if (trechos.isEmpty() || n - trechos.last().last() > maximo + 1) trechos += mutableListOf(n) else trechos.last() += n
        }
        val usados = trechos.maxByOrNull { it.size } ?: return emptyList()
        if (usados.size < 3 || usados.size * 2 < nomes.size) return emptyList()
        val inicio = if (usados.first() <= 10) 1 else usados.first()
        val faltam = (inicio..usados.last()) - usados.toSet()
        return if (faltam.size > maximo) emptyList() else faltam
    }

    /**
     * O vídeo na posição [indice] fica fora do lugar com o número [numero]? Compara com os vizinhos
     * numerados mais próximos (não com a posição: numa lista com um vídeo faltando, o "011" está
     * certo mesmo sendo o 10º). Lista em ordem decrescente também conta como em ordem.
     */
    fun foraDoLugar(nomes: List<String>, indice: Int, numero: Int): Boolean {
        val outros = nomes.mapIndexedNotNull { i, n -> if (i == indice) null else valor(n)?.let { i to it } }
        val antes = outros.lastOrNull { it.first < indice }?.second
        val depois = outros.firstOrNull { it.first > indice }?.second
        return if (decrescente(nomes.filterIndexed { i, _ -> i != indice })) (antes != null && antes < numero) || (depois != null && depois > numero)
            else (antes != null && antes > numero) || (depois != null && depois < numero)
    }

    /** A numeração da lista vai do maior para o menor? */
    fun decrescente(nomes: List<String>): Boolean {
        val pares = nomes.mapNotNull { valor(it) }.zipWithNext()
        return pares.count { (a, b) -> a > b } > pares.count { (a, b) -> a < b }
    }

    /** Número para um vídeo sem número: o seguinte ao [ultimo] salvo, se couber ali; senão, o da posição. */
    fun sugerir(nomes: List<String>, indice: Int, ultimo: Int?): Int {
        val seguinte = ultimo?.plus(1) ?: return indice + 1
        return if (repetidoEm(nomes, indice, seguinte) == null && !foraDoLugar(nomes, indice, seguinte)) seguinte else indice + 1
    }

    /** A maior parte da lista tem número na frente? */
    fun numerada(nomes: List<String>) = nomes.size > 1 && nomes.count { valor(it) != null } * 2 > nomes.size

    /** O que mostrar na frente do vídeo numa lista numerada: o número dele ("003") ou "s/nº". */
    fun etiqueta(nome: String) = separar(nome).numero ?: "s/nº"
}
