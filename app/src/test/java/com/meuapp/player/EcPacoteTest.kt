package com.meuapp.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class EcPacoteTest {
    private val api = "https://api.estrategiaconcursos.com.br/api/aluno"
    private fun lido(vararg ids: Int, nome: String = "P", rota: String = "") = EcPacote.Lido(nome, ids.map { EcPacote.Materia("$it", "M$it") }, rota)

    @Test fun reconheceOEndereco() {
        assertEquals("224242", EcPacote.idDaUrl("https://www.estrategiaconcursos.com.br/app/dashboard/pacote/224242"))
        assertEquals("224242", EcPacote.idDaUrl("https://www.estrategiaconcursos.com.br/app/dashboard/pacote/224242/cursos?x=1"))
        listOf("https://www.estrategiaconcursos.com.br/app/dashboard/cursos/224242/aulas", "https://www.estrategiaconcursos.com.br/app/dashboard/pacote",
            "https://outro.com/?u=https://www.estrategiaconcursos.com.br/app/dashboard/pacote/1", null).forEach { assertNull(EcPacote.idDaUrl(it)) }
        assertEquals("https://www.estrategiaconcursos.com.br/app/dashboard/pacote/224242", EcPacote.urlDoPacote("ep-224242"))
    }

    @Test fun leAPagina() {
        val l = EcPacote.daPagina("""{"nome":" TRT ","materias":[{"id":"1","nome":"Português"},{"id":"1","nome":"x"},{"id":"a","nome":"y"},{"id":"2","nome":""}]}""")
        assertEquals(EcPacote.Lido("TRT", listOf(EcPacote.Materia("1", "Português"), EcPacote.Materia("2", ""))), l)
        listOf(null, "", "null", "<html>").forEach { assertEquals(0, EcPacote.daPagina(it).materias.size) }
    }

    @Test fun leOServidorEmVariosFormatos() {
        val certo = listOf(EcPacote.Materia("1", "Português"), EcPacote.Materia("2", "Direito"))
        val lista = """[{"id":1,"nome":"Português","professores":[{"id":77,"nome":"Prof"}],"materiais":[{"id":5,"nome":"PDF"}]},{"id":"2","titulo":"Direito"}]"""
        // o pacote pelo endereço
        assertEquals(EcPacote.Lido("TRT", certo, "$api/pacote/9"), EcPacote.doServidor("""{"data":{"id":555,"nome":"TRT","cursos":$lista}}""", "9", "$api/pacote/9"))
        // o pacote no meio da lista da conta
        val conta = """{"data":{"concursos":[{"id":8,"titulo":"Outro","cursos":[{"id":3,"nome":"Z"}]},{"id":9,"titulo":"TRT","cursos":$lista}]}}"""
        assertEquals(EcPacote.Lido("TRT", certo, "$api/curso"), EcPacote.doServidor(conta, "9", "$api/curso"))
        // matrícula com o curso dentro, em grupos
        val grupos = """{"data":{"id":9,"nome":"TRT","grupos":[{"cursos":[{"id":900,"curso":{"id":1,"nome":"Português"}}]},{"cursos":[{"id":901,"curso_id":2,"nome":"Direito"}]}]}}"""
        assertEquals(certo, EcPacote.doServidor(grupos, "9", "$api/x")?.materias)
        // não é deste pacote
        assertNull(EcPacote.doServidor(conta, "10", "$api/curso"))
        assertNull(EcPacote.doServidor("""{"data":{"id":9,"nome":"Aula","aulas":[{"id":1,"nome":"A"}]}}""", "9", "$api/curso/9"))
        assertNull(EcPacote.doServidor("""{"data":{"cursos":$lista}}""", "9", "$api/pacote/99"))
        assertNull(EcPacote.doServidor("<html>", "9", "$api/pacote/9"))
    }

    @Test fun servidorSoValeSeForAMesmaLista() {
        val pagina = lido(1, 2, 3, 4)
        assertSame(pagina, EcPacote.escolher(pagina, null))
        assertSame("números de outra coisa", pagina, EcPacote.escolher(pagina, lido(91, 92, 93, 94, rota = "r")))
        assertEquals(5, EcPacote.escolher(pagina, lido(1, 2, 3, 4, 5, rota = "r")).materias.size)
        assertEquals("P", EcPacote.escolher(lido(), lido(1, nome = "", rota = "r")).nome)
    }

    @Test fun leituraNovaNaoPerdeAsMaterias() {
        val antes = lido(1, 2, 3)
        // a página ainda montando mostra só duas, uma sem nome
        val r = EcPacote.juntar(antes, EcPacote.Lido("", listOf(EcPacote.Materia("2", ""), EcPacote.Materia("4", "M4"))))
        assertEquals(listOf("2", "4", "1", "3"), r.materias.map { it.id }); assertEquals("M2", r.materias[0].nome); assertEquals("P", r.nome)
        // a lista do servidor é completa: vale ela, e o endereço fica guardado
        val s = EcPacote.juntar(antes, lido(1, 2, rota = "r"))
        assertEquals(2, s.materias.size); assertEquals("r", EcPacote.juntar(s, lido(1, 2, 5)).rota)
        assertEquals("o nome do servidor fica", "P", EcPacote.juntar(s, lido(1, 2, nome = "Título da página")).nome)
    }

    @Test fun enderecosMaisProvaveisPrimeiro() {
        val p = listOf("$api/curso", "$api/perfil", "$api/pacote/9?x=1", "$api/aula/9", "$api/curso/7", "$api/pacotes/lista", "$api/9.js")
        assertEquals(listOf("$api/pacote/9?x=1", "$api/pacotes/lista", "$api/curso"), EcPacote.rotas(p, "9"))
    }
}
