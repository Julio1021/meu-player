package com.meuapp.player

/**
 * Sites do Estratégia que usam o mesmo sistema (api.estrategia.com, cursos "LDI"). A conta é a mesma,
 * mas cada um tem o seu login guardado à parte ([chave]), porque o pedido diz de qual site é (x-vertical).
 */
enum class SiteEstrategia(val chave: String, val url: String) {
    CJ("cab", "https://cj.estrategia.com"),
    VEST("cab_vest", "https://vestibulares.estrategia.com"),
    MIL("cab_mil", "https://militares.estrategia.com");

    companion object {
        /** Curso aberto numa página "/ldi/…" destes sites: (site, curso). Testada. */
        fun cursoDaUrl(url: String?): Pair<SiteEstrategia, String>? =
            Regex("^https?://(cj|vestibulares|militares)\\.estrategia\\.com/ldi/([^/?#]+)").find(url ?: "")?.let { m ->
                when (m.groupValues[1]) { "vestibulares" -> VEST; "militares" -> MIL; else -> CJ } to m.groupValues[2]
            }

        /**
         * De qual site é o login visto num pedido: o que o próprio pedido diz (x-vertical), depois a página
         * que o fez ([origem]) e, por fim, a página aberta. Testada.
         */
        fun doLogin(vertical: String?, origem: String?, pagina: String?): SiteEstrategia {
            val v = vertical.orEmpty().lowercase()
            if ("milit" in v) return MIL
            if ("vestib" in v) return VEST
            val o = origem?.takeIf { "estrategia.com" in it } ?: pagina.orEmpty()
            return when { "militares.estrategia.com" in o -> MIL; "vestibulares.estrategia.com" in o -> VEST; else -> CJ }
        }

        /** Só do navegador, sem o login: guardados, atrapalhariam os pedidos do app. */
        private val DO_NAVEGADOR = setOf("access-control-request-method", "access-control-request-headers", "alt-used")
        fun ehDoNavegador(nome: String) = nome.lowercase() in DO_NAVEGADOR

        /**
         * Pedido que leva o login? O navegador manda antes um pedido de consulta (OPTIONS), sem login:
         * guardar esse fazia o app perder o verdadeiro, que vem logo depois. Testada.
         */
        fun levaLogin(metodo: String?, cabecalhos: Collection<String>) =
            !metodo.equals("OPTIONS", true) && cabecalhos.none { it.equals("access-control-request-method", true) }

        /**
         * Nome curto dos cursos do Militares, com a matéria na frente:
         * "5 - Curso Interativo EsPCEx - História - Prof.ª Ale Lopes" → "História - EsPCEx - Prof.ª Ale Lopes".
         * Aceita também o nome tirado do endereço (antes de o curso carregar). Fora do padrão, fica como está. Testada.
         */
        fun nomeCurto(nome: String): String {
            Regex("^\\d*-?curso-interativo-([a-z0-9]+)-(.+?)(?:-prof(?:-?a)?-(.+))?$").find(nome)?.let { m ->
                fun bonito(t: String) = t.split('-').filter { it.isNotBlank() }.joinToString(" ") { p -> p.replaceFirstChar { it.uppercase() } }
                val (concurso, materia, prof) = m.destructured
                return listOf(bonito(materia), concurso.uppercase(), bonito(prof)).filter { it.isNotBlank() }.joinToString(" - ")
            }
            val partes = nome.trim().split(Regex("\\s+[-–—]\\s+")).map { it.trim() }.filter { it.isNotBlank() }
                .let { if (it.size > 1 && it.first().all(Char::isDigit)) it.drop(1) else it }
            val i = partes.indexOfFirst { it.startsWith("Curso Interativo", true) }
            if (i < 0) return nome
            val concurso = partes[i].substring("Curso Interativo".length).trim()
            val prof = partes.filter { it.startsWith("Prof", true) }
            val materia = partes.filterIndexed { k, p -> k != i && p !in prof }
            if (materia.isEmpty()) return nome
            return (materia + listOf(concurso).filter { it.isNotBlank() } + prof).joinToString(" - ")
        }

        private val ID = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}", RegexOption.IGNORE_CASE)

        /**
         * Site de um pedido à API. [curso] = de qual site é o curso em uso (null = não se sabe): decide sozinho
         * o Militares, porque os sites podem ter capítulos em comum, com os mesmos ids. Testada.
         */
        fun doPedido(url: String, curso: SiteEstrategia?, slugsVest: Set<String>, idsVest: Set<String>, slugsMil: Set<String>, idsMil: Set<String>): SiteEstrategia {
            val slug = Regex("/courses/slug/([^/?#]+)").find(url)?.groupValues?.get(1)
            if (slug != null && slug in slugsMil) return MIL
            if (slug == null && curso == MIL) return MIL
            val ids = ID.findAll(url).map { it.value.lowercase() }.toList()
            if (curso == null && slug == null && ("/militares/" in url || ids.any { it in idsMil && it !in idsVest })) return MIL
            if ("/vestibulares/" in url || (slug != null && slug in slugsVest) || ids.any { it in idsVest }) return VEST
            return CJ
        }
    }
}
