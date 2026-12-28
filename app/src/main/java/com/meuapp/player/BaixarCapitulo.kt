package com.meuapp.player

import android.content.Context
import android.os.Environment
import android.os.StatFs
import org.json.JSONArray
import org.json.JSONObject

/**
 * Baixar um capítulo inteiro pela playlist: cada vídeo de cada seção entra na
 * fila de downloads (um por vez), com nome em ordem e ligado ao vídeo da
 * playlist — depois a playlist toca do celular.
 */
object BaixarCapitulo {

    /** Situação de um vídeo do capítulo na fila de downloads. */
    enum class Situacao { NAO_BAIXADO, NA_FILA, BAIXANDO, BAIXADO, FALHOU }

    class Estado(val situacao: Situacao, val progresso: Int = 0, val item: Downloads.Item? = null)

    /** Um vídeo do capítulo, com a seção e a posição (para o nome do arquivo). */
    class Entrada(val secao: Secao, val video: VideoAula, val ordem: Int)

    fun entradas(secoes: List<Secao>): List<Entrada> {
        var n = 0
        return secoes.flatMap { s -> s.videos.map { v -> Entrada(s, v, ++n) } }
    }

    /** O download (mais recente) ligado a cada vídeo. */
    fun estados(ctx: Context, videos: List<VideoAula>): Map<String, Estado> {
        val lista = Downloads.lista(ctx)
        val porVideo = HashMap<String, Downloads.Item>()
        val porLink = HashMap<String, Downloads.Item>()
        lista.forEach { d ->
            val p = runCatching { JSONObject(d.pedido ?: "{}") }.getOrNull() ?: return@forEach
            p.optString("video_id").takeIf { it.isNotBlank() }?.let { porVideo.putIfAbsent(it, d) }
            p.optString("src").takeIf { it.isNotBlank() }?.let { porLink.putIfAbsent(it.substringBefore('?'), d) }
        }
        return videos.associate { v ->
            val d = porVideo[v.id] ?: listOfNotNull(v.url, v.economica, v.minima).firstNotNullOfOrNull { porLink[it.substringBefore('?')] }
            v.id to when {
                d == null -> Estado(Situacao.NAO_BAIXADO)
                d.status == Downloads.CONCLUIDO && d.uri != null -> Estado(Situacao.BAIXADO, 100, d)
                d.status == Downloads.CONCLUIDO -> Estado(Situacao.NAO_BAIXADO, 0, d)   // foi só para a nuvem / apagado
                d.status == Downloads.FALHOU || d.interrompido() -> Estado(Situacao.FALHOU, 0, d)
                d.status == Downloads.AGUARDANDO_WIFI -> Estado(Situacao.NA_FILA, d.progresso, d)
                d.progresso > 0 -> Estado(Situacao.BAIXANDO, d.progresso, d)
                else -> Estado(Situacao.NA_FILA, 0, d)
            }
        }
    }

    /**
     * Link do vídeo para baixar na qualidade [nivel] (Qualidade.MAX/ECO/MIN).
     * Prefere o arquivo .mp4 da qualidade; senão o vídeo em partes (HLS), do qual
     * o download pega a qualidade certa (ver "nivel" no pedido).
     */
    fun link(v: VideoAula, nivel: String): String {
        fun util(u: String?) = u?.takeIf { CursoApi.ehMp4(it) || CursoApi.ehHls(it) }
        return when (nivel) {
            Qualidade.ECO -> util(v.economica) ?: v.url
            Qualidade.MIN -> v.minima?.takeIf(CursoApi::ehMp4) ?: util(v.minima) ?: link(v, Qualidade.ECO)
            else -> v.url
        }
    }

    /** Dá para baixar este vídeo numa qualidade menor que a máxima? */
    fun temMenor(v: VideoAula, nivel: String): Boolean = when (nivel) {
        Qualidade.MAX -> true
        else -> link(v, nivel) != v.url || CursoApi.ehHls(v.url)
    }

    /** Tamanho aproximado em bytes (quando o site não informa, estima pela duração). */
    fun tamanho(v: VideoAula, nivel: String): Long {
        val efetivo = if (nivel != Qualidade.MAX && temMenor(v, nivel)) nivel else Qualidade.MAX
        if (efetivo == Qualidade.MAX && v.tamanho > 0) return v.tamanho
        return v.duracao * Qualidade.bytesPorSegundo(efetivo)   // ~1 Mbps (720p) / ~0,4 Mbps (480p) / ~0,16 Mbps (144p)
    }

    fun espacoLivre(): Long = runCatching {
        StatFs(Environment.getExternalStorageDirectory().path).availableBytes
    }.getOrDefault(-1L)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("player", Context.MODE_PRIVATE)

    /** Ajuste "Nome do arquivo": só número e título ("001 - Princípios e Fontes"). Ligado por padrão. */
    fun nomeCurto(ctx: Context) = prefs(ctx).getBoolean("baixar_nome_curto", true)
    fun definirNomeCurto(ctx: Context, v: Boolean) = prefs(ctx).edit().putBoolean("baixar_nome_curto", v).apply()

    /** Tamanho máximo do nome do arquivo (sem a extensão); o mesmo corte de [BaixarService.nomeSeguro]. */
    private const val MAX_NOME = 90

    /** Título que é só "Parte I", "Aula 2", "Vídeo 03", "Bloco" ou só um número. */
    private val PARTE = Regex(
        "^(?:(?:parte|aula|videoaula|v[ií]deo|bloco|m[oó]dulo|cap[ií]tulo)(?:\\s*[-–.:ºª°]?\\s*(?:n[ºo°.]?\\s*)?([0-9]{1,3}|[ivxlc]{1,6}))?|([0-9]{1,3}))\\.?$",
        RegexOption.IGNORE_CASE)

    /** "Continuação", "Continuação 2". */
    private val CONTINUACAO = Regex("^continua[cç][aã]o(?:\\s*[-–.:]?\\s*([0-9]{1,3}|[ivxlc]{1,6}))?\\.?$", RegexOption.IGNORE_CASE)

    /** Só a fração: "1/5", "(2/5)", "3 / 5". */
    private val FRACAO = Regex("^\\(?\\s*(\\d{1,3})\\s*/\\s*(\\d{1,3})\\s*\\)?\\.?$")

    /** Palavra e fração no fim: "Questões 5/5", "Questões - (5/5)". Não pega "Lei 8.112/90". */
    private val FRACAO_FIM = Regex("^(.*?)[\\s\\-–:,(]*(?<![\\d.,])(\\d{1,3})\\s*/\\s*(\\d{1,3})\\s*\\)?\\.?$")

    /** Fração e palavra: "5/5 - Questões", "(5/5) Questões". */
    private val FRACAO_INICIO = Regex("^\\(?\\s*(\\d{1,3})\\s*/\\s*(\\d{1,3})\\s*\\)?[\\s\\-–:.]+(.+)$")

    /** Palavra que não diz nada junto da fração ("Parte 1/5", "Aula 2/3"). */
    private val ROTULO_VAZIO = Regex("^(?:parte|aula|videoaula|v[ií]deo|bloco)$", RegexOption.IGNORE_CASE)

    private fun romano(s: String): Int? {
        val v = mapOf('i' to 1, 'v' to 5, 'x' to 10, 'l' to 50, 'c' to 100)
        var total = 0; var antes = 0
        for (ch in s.lowercase().reversed()) {
            val n = v[ch] ?: return null
            if (n < antes) total -= n else { total += n; antes = n }
        }
        return total.takeIf { it > 0 }
    }

    private fun numero(s: String?): Int? = s?.takeIf { it.isNotBlank() }?.let { it.toIntOrNull() ?: romano(it) }

    /**
     * Vídeo sem nome próprio: o número da parte, a palavra do tipo que vai entre parênteses
     * ("Questões") e, quando o texto antes da fração é um assunto de verdade ("Bens Públicos - 1/6"),
     * esse assunto, que passa a ser o nome principal.
     */
    class Generico(val parte: Int?, val rotulo: String?, val assunto: String? = null)

    /** Palavras que dizem o tipo da aula, não o assunto: ficam entre parênteses. */
    private val TIPO = Regex(
        "^(?:(?:quest(?:ão|ões|ao|oes)|exerc[ií]cios?|resolu[cç](?:ão|ões|ao|oes)|revis(?:ão|ões|ao|oes)|simulados?|" +
            "continua[cç][aã]o|aula ao vivo)(?![\\p{L}\\d]).*|teoria|pr[aá]tica|aprofundamento|intensivo|reta final|live)$",
        RegexOption.IGNORE_CASE)

    /** Sigla curta toda em maiúsculas ("LGPD", "CF88", "LIA"). Sem IGNORE_CASE de propósito. */
    private val SIGLA = Regex("^(?=[A-Z0-9]*[A-Z])[A-Z0-9]{2,8}$")

    /** "LGPD - Vídeo 4": a sigla na frente de um nome que é só um pedaço. */
    private val SIGLA_NA_FRENTE = Regex("^((?=[A-Z0-9]*[A-Z])[A-Z0-9]{2,8})\\s*[-–:]\\s*(.+)$")

    /**
     * Nome que é só um pedaço com rótulo do site: "Capítulo I - parte 1", "Capítulo II", "Vídeo 4",
     * "Módulo 2", "Bloco 3", "Aula 5 (parte 2)". "Parte 2" e número sozinho ficam com [PARTE].
     */
    private val FRAGMENTO = Regex(
        "^(cap[ií]tulo|v[ií]deo|videoaula|aula|bloco|m[oó]dulo)\\s*[-–.:ºª°]?\\s*(?:n[ºo°.]?\\s*)?([0-9]{1,3}|[ivxlc]{1,6})" +
            "(?:\\s*[-–:,]?\\s*\\(?\\s*(?:parte|pt\\.?)\\s*([0-9]{1,3}|[ivxlc]{1,6})\\s*\\)?)?\\.?$",
        RegexOption.IGNORE_CASE)

    private val PALAVRA_FRAGMENTO = mapOf(
        "capitulo" to "Capítulo", "video" to "Vídeo", "videoaula" to "Videoaula",
        "aula" to "Aula", "bloco" to "Bloco", "modulo" to "Módulo")

    /** "capítulo i - parte 1" → "Capítulo I - Parte 1"; null se o nome não é só um pedaço. */
    fun fragmento(nome: String): String? {
        var n = nome.trim().replace(Regex("\\s+"), " ")
        SIGLA_NA_FRENTE.matchEntire(n)?.let { n = it.groupValues[2].trim() }
        val m = FRAGMENTO.matchEntire(n) ?: return null
        val chave = m.groupValues[1].lowercase()
            .replace('í', 'i').replace('ó', 'o')
        val palavra = PALAVRA_FRAGMENTO[chave] ?: return null
        fun num(x: String) = if (x.all(Char::isDigit)) x else x.uppercase()
        val sub = m.groupValues[3].takeIf { it.isNotEmpty() }?.let { " - Parte " + num(it) } ?: ""
        return "$palavra ${num(m.groupValues[2])}$sub"
    }

    /** "LGPD - 1/4", "LGPD - Parte 2": tira a sigla para o resto ser lido como genérico. */
    private fun semSigla(nome: String): String {
        val n = nome.trim()
        val m = SIGLA_NA_FRENTE.matchEntire(n) ?: return n
        val resto = m.groupValues[2].trim()
        return if (generico(resto) != null) resto else n
    }

    private val INDICE_INICIO = Regex("^(\\d{1,3})(?:\\.\\d{1,3})*\\.?\\s*[-–.)]?\\s+(?=\\p{L})")
    private val LEI_NO_FIM = Regex("\\s*\\((?:lei|decreto|lc|ec|emenda|medida provis[oó]ria|mp)(?![\\p{L}])[^)]*\\)$", RegexOption.IGNORE_CASE)

    /**
     * Título da seção como assunto: sem o número do índice ("18 Lei Geral…" → "Lei Geral…"),
     * sem os subtópicos que o Direção lista no título ("Bens públicos 15.1 Conceito 15.2…" →
     * "Bens públicos") e sem "(Lei nº 13.709/2018)" no fim quando o título já é o nome da lei.
     */
    fun tituloLimpo(titulo: String): String {
        val original = titulo.trim().replace(Regex("\\s+"), " ")
        var t = original
        INDICE_INICIO.find(t)?.let { m ->
            val n = m.groupValues[1]
            t = t.substring(m.range.last + 1)
            // subtópicos do mesmo índice dentro do título: " 15.1 Conceito"
            Regex("\\s" + Regex.escape(n) + "\\.\\d{1,3}(?:\\.\\d{1,3})*\\.?\\s+(?=\\p{L})").find(t)?.let { sub ->
                if (sub.range.first >= 3) t = t.substring(0, sub.range.first)
            }
        }
        LEI_NO_FIM.find(t)?.let { m ->
            val antes = t.substring(0, m.range.first).trim()
            if (antes.split(' ').size >= 3) t = antes
        }
        t = t.trim().trimEnd(' ', '-', '–', ',', ';', ':')
        return t.ifBlank { original }
    }

    /** O nome do vídeo é genérico ("1/5", "Questões 5/5", "Parte II", "3")? */
    fun generico(nome: String): Generico? {
        val n = nome.trim().replace(Regex("\\s+"), " ")
        if (n.isEmpty()) return null
        PARTE.matchEntire(n)?.let { m -> return Generico(numero(m.groupValues[1]) ?: numero(m.groupValues[2]), null) }
        CONTINUACAO.matchEntire(n)?.let { m -> return Generico(numero(m.groupValues[1]), "Continuação") }
        fun fracao(num: String, den: String, palavra: String?): Generico? {
            val a = num.toIntOrNull() ?: return null; val b = den.toIntOrNull() ?: return null
            if (a < 1 || b < 2 || a > b) return null   // "112/90" (lei) não é parte
            val p = palavra?.trim()?.trim('-', '–', ':', ',', '(', ')', '.')?.trim()
            val txt = p?.takeIf { it.isNotEmpty() && !ROTULO_VAZIO.matches(it) && it.any(Char::isLetter) }
                ?: return Generico(a, null)
            // "Aula 2 - 1/3" ou "Questões 5/5": é rótulo; "Bens Públicos - 1/6": é o assunto do vídeo
            if (SIGLA.matches(txt)) return Generico(a, null)   // "LGPD - 1/4": a sigla repete o assunto
            val ehTipo = TIPO.matches(txt) || PARTE.matches(txt) || txt.split(' ').size > 12
            return if (ehTipo) Generico(a, cortar(txt, 30)) else Generico(a, null, txt)
        }
        FRACAO.matchEntire(n)?.let { m -> return fracao(m.groupValues[1], m.groupValues[2], null) }
        FRACAO_INICIO.matchEntire(n)?.let { m -> fracao(m.groupValues[1], m.groupValues[2], m.groupValues[3])?.let { return it } }
        FRACAO_FIM.matchEntire(n)?.let { m -> fracao(m.groupValues[2], m.groupValues[3], m.groupValues[1])?.let { return it } }
        return null
    }

    /** Corta num espaço (sem deixar "-", "," ou "(" pendurado no fim). */
    private fun cortar(s: String, max: Int): String {
        val t = s.trim()
        if (t.length <= max) return t
        val c = t.take(max)
        val espaco = c.lastIndexOf(' ')
        val r = if (espaco >= max * 6 / 10) c.take(espaco) else c
        return r.trimEnd(' ', '-', '–', ',', ';', ':', '.', '(', '|', '/').ifBlank { c }
    }

    /** Sem caracteres que o Android/Windows não aceitam em nome de arquivo, sem espaços repetidos. */
    private fun limpo(s: String) = s.replace(Regex("(?<=\\d)\\s*/\\s*(?=\\d)"), "-").replace(Regex("[\\\\/:*?\"<>|\\n\\r\\t]"), " ").replace(Regex("\\s+"), " ").trim()

    /** Assunto de um vídeo genérico: o título da seção; se ele também for genérico ("Aula 2"), com o capítulo na frente. */
    fun assunto(capitulo: String, secao: String): String {
        val s = tituloLimpo(secao); val c = capitulo.trim()
        return when {
            s.isBlank() -> c
            (PARTE.matches(s) || generico(s) != null) && c.isNotBlank() && !c.equals(s, true) -> "$c - $s"
            else -> s
        }
    }

    /** Dígitos do número: 3 (001, 002…), ou mais a partir de 1000 vídeos — fica em ordem na pasta e no VK. */
    fun digitos(total: Int) = total.toString().length.coerceAtLeast(3)

    /** Nome de um vídeo dentro da seção: o próprio ou o assunto + "Parte NN" (com a palavra entre parênteses). */
    private class NomeVideo(val corpo: String, val parte: String?)

    /**
     * Nomes dos vídeos de uma seção. "1/5", "Parte 2", "3" viram "Assunto - Parte 01";
     * "Questões 5/5" vira "Assunto - Parte 05 (Questões)". A parte é o número que o site
     * dá (senão, a posição na seção). Vídeos com o mesmo nome na seção também ganham "Parte NN".
     */
    private fun nomesDaSecao(capitulo: String, secao: Secao, manterTema: Boolean): List<NomeVideo> {
        val assunto = assunto(capitulo, secao.titulo)
        val qtd = secao.videos.size
        val digParte = maxOf(2, qtd.toString().length)
        fun parte(n: Int, rotulo: String?) = "Parte ${n.toString().padStart(digParte, '0')}" + (rotulo?.let { " ($it)" } ?: "")
        val base = secao.videos.mapIndexed { i, v ->
            // sem o título da seção na frente (para achar "1/5") e, com várias seções no nome curto,
            // o nome como vem (o tema da seção não se perde)
            val semSecao = Nomes.curto(v.nome, secao.titulo).let { c ->
                // título com índice ("20 Lei 8.112/90"): o nome do vídeo pode repetir só o título limpo
                // (e só quando vem separado: "Lei 8.112/90 - Art. 5", não "…propriedade privada")
                val t = tituloLimpo(secao.titulo)
                if (c == Nomes.curto(v.nome, "") && c.startsWith(t, true) &&
                    Regex("^\\s*[-–:]").containsMatchIn(c.substring(t.length))) Nomes.curto(v.nome, t) else c
            }
            val curto = if (manterTema) Nomes.curto(v.nome, "") else semSecao
            // o nome era o próprio título da seção ("Introdução" saiu de Nomes.partes)
            val eraOAssunto = semSecao == "Introdução" && !v.nome.contains("introdu", ignoreCase = true)
            // só um pedaço com rótulo do site ("Capítulo I - parte 1", "LGPD - Vídeo 4"): assunto + rótulo
            val f = if (eraOAssunto) null else fragmento(semSecao) ?: fragmento(curto)
            val g = if (eraOAssunto || f != null) null
                else generico(semSigla(semSecao)) ?: generico(semSigla(curto))
            when {
                f != null -> NomeVideo(assunto, f)
                g?.assunto != null -> NomeVideo(g.assunto, parte(g.parte ?: (i + 1), null))
                g != null -> NomeVideo(assunto, parte(g.parte ?: (i + 1), g.rotulo))
                eraOAssunto -> NomeVideo(tituloLimpo(secao.titulo).ifBlank { assunto }, null)
                else -> NomeVideo(curto, null)
            }
        }
        // nomes repetidos na seção (sem parte): numera pela ordem
        val repetidos = base.filter { it.parte == null }.groupBy { it.corpo.lowercase() }.filterValues { it.size > 1 }
        val vistos = HashMap<String, Int>()
        return base.map { nv ->
            val k = nv.corpo.lowercase()
            if (nv.parte != null || k !in repetidos) nv
            else { val i = (vistos[k] ?: 0) + 1; vistos[k] = i; NomeVideo(nv.corpo, parte(i, null)) }
        }
    }

    /** "NNN - corpo - Parte 05 (Questões)" em até 90 caracteres; corta o corpo, nunca o número nem a parte. */
    private fun montar(prefixo: String, corpo: String, parte: String?): String {
        val p = limpo(prefixo); val fim = parte?.let { " - " + limpo(it) } ?: ""
        val cabe = (MAX_NOME - p.length - 3 - fim.length).coerceAtLeast(20)
        val c = cortar(limpo(corpo), cabe).ifBlank { "videoaula" }
        return BaixarService.nomeSeguro("$p - $c$fim")
    }

    /**
     * Nomes dos arquivos de um capítulo, na ordem da lista, numerados a partir de [primeiro]
     * até [total] sem recomeçar por seção: "006 - Principais Dispositivos Constitucionais - Parte 01".
     * Curto (padrão): só número e nome. Completo: capítulo, número, seção (se houver várias) e nome.
     */
    fun titulos(capitulo: String, secoes: List<Secao>, primeiro: Int, total: Int, curto: Boolean): List<String> {
        val dig = digitos(total)
        val varias = secoes.size > 1
        var n = primeiro - 1
        return secoes.flatMap { sec ->
            nomesDaSecao(capitulo, sec, manterTema = curto && varias).map { nv ->
                val num = (++n).toString().padStart(dig, '0')
                if (curto) montar(num, nv.corpo, nv.parte)
                else {
                    val cap = cortar(limpo(capitulo), 30)
                    val secTxt = if (varias) " - " + cortar(limpo(tituloLimpo(sec.titulo)), 30) else ""
                    // com a seção no nome, o vídeo genérico fica só "Parte 01"
                    val repeteSecao = nv.corpo.equals(assunto(capitulo, sec.titulo), true) ||
                        nv.corpo.equals(tituloLimpo(sec.titulo), true)
                    if (varias && nv.parte != null && repeteSecao) montar("$cap - $num$secTxt", nv.parte, null)
                    else montar("$cap - $num$secTxt", nv.corpo, nv.parte)
                }
            }
        }
    }

    /** Um vídeo a pôr na fila: de qual capítulo, a posição (para a ordem na tela) e o nome do arquivo. */
    class Pedido(val cap: CapituloCurso, val video: VideoAula, val ordem: Int, val total: Int, val titulo: String)

    /**
     * Coloca na fila os vídeos que ainda não estão no celular nem na fila
     * (e de novo os que falharam). Devolve quantos entraram.
     */
    fun enfileirar(ctx: Context, slug: String, cap: CapituloCurso, secoes: List<Secao>, nivelPedido: String, apenas: Set<String>? = null,
                   pelosDados: Boolean = false): Int {
        val todas = entradas(secoes)
        val nomes = titulos(cap.nome, secoes, 1, todas.size, nomeCurto(ctx))
        val pedidos = todas.mapIndexedNotNull { i, e ->
            if (apenas != null && e.video.id !in apenas) null
            else Pedido(cap, e.video, e.ordem, todas.size, nomes[i])
        }
        return enfileirarPedidos(ctx, slug, pedidos, nivelPedido, pelosDados)
    }

    /**
     * A matéria inteira (vários capítulos), numerada em sequência do primeiro ao último vídeo:
     * "001 - Apresentação da Disciplina", "002 - Princípios", "003 - Empregado e Empregador - Parte 01"…
     * O número é a posição do vídeo na matéria — baixando de novo depois, não muda nem repete.
     */
    fun pedidosMateria(caps: List<Pair<CapituloCurso, List<Secao>>>): List<Pedido> {
        val total = caps.sumOf { (_, ss) -> ss.sumOf { it.videos.size } }
        var n = 0
        return caps.flatMap { (cap, ss) ->
            val tit = titulos(cap.nome, ss, n + 1, total, curto = true)
            ss.flatMap { it.videos }.mapIndexed { i, v -> Pedido(cap, v, ++n, total, tit[i]) }
        }
    }

    /** [pelosDados]: baixar agora mesmo nos dados móveis ("Baixar só no Wi-Fi" ligado). */
    fun enfileirarPedidos(ctx: Context, slug: String, pedidos: List<Pedido>, nivelPedido: String, pelosDados: Boolean = false): Int {
        if (Terabox.eh(slug)) return 0   // só para assistir
        // envio ao VK ligado: sempre a melhor qualidade (vale para todos os caminhos de download)
        val nivel = if (VkEnvio.exigeMelhor(ctx, slug) || OkEnvio.exigeMelhor(ctx, slug)) Qualidade.MAX else nivelPedido
        val est = estados(ctx, pedidos.map { it.video })
        val cabecalhos = JSONObject()
        val base = System.currentTimeMillis()
        val referer = when {
            Qc.eh(slug) -> "${Qc.SITE}/"
            Gran.eh(slug) -> "${Gran.SITE}/"
            Focus.eh(slug) -> "${Focus.SITE}/"
            Direcao.eh(slug) -> "${Direcao.SITE}/"
            PcloudCurso.eh(slug) -> "https://my.pcloud.com/"
            Vk.eh(slug) -> "${Vk.SITE}/"
            Ok.eh(slug) -> "${Ok.SITE}/"
            CursoApi.ehConcursos(slug) -> "https://www.estrategiaconcursos.com.br/"
            CursoApi.ehOab(slug) -> "${SiteEstrategia.OAB.url}/"
            CursoApi.ehMil(slug) -> "${SiteEstrategia.MIL.url}/"
            CursoApi.ehVest(slug) -> "${CursoApi.SITE_VEST}/"
            else -> "${CursoApi.SITE_CJ}/"
        }
        var n = 0
        pedidos.forEach { e ->
            val s = est[e.video.id]
            // já esperando o Wi-Fi e agora pediu pelos dados: libera esse mesmo
            if (pelosDados && s?.item?.status == Downloads.AGUARDANDO_WIFI) { n += SoWifi.liberarAgora(ctx, listOfNotNull(s.item)); return@forEach }
            if (s?.situacao == Situacao.BAIXADO || s?.situacao == Situacao.NA_FILA || s?.situacao == Situacao.BAIXANDO) return@forEach
            var src = link(e.video, nivel)
            // máxima no Estratégia: a fonte que já se mostrou maior neste curso (conferida no player)
            val preferida = if (nivel == Qualidade.MAX && e.video.fontes.size > 1) PlaylistAtual.fontePreferida(ctx, slug) else null
            if (preferida != null) e.video.fontes.firstOrNull { it.first == preferida }?.second?.let { src = it }
            val host = runCatching { java.net.URL(src).host }.getOrNull()
            if (host != null && !cabecalhos.has(host)) cabecalhos.put(host, JSONObject(CursoApi.comCurso(slug) { CursoApi.cabecalhosPara(ctx, src) } as Map<*, *>))
            val pedido = JSONObject()
                .put("titulo", e.titulo)
                .put("src", src)
                .put("referer", referer)
                .put("cabecalhos", cabecalhos)
                .put("video_id", e.video.id)
                .put("playlist_slug", slug)
                .put("playlist_capitulo", e.cap.chapterId)
                .put("playlist_nome", e.cap.nome)
                .put("qualidade", when (nivel) { Qualidade.ECO -> "economica"; Qualidade.MIN -> "minima"; else -> "maxima" })
                .put("nivel", nivel)
            if (nivel == Qualidade.MAX && e.video.fontes.size > 1) {
                pedido.put("fontes", JSONArray().apply { e.video.fontes.forEach { (r, u) -> put(JSONArray().put(r).put(u)) } })
                if (preferida != null) pedido.put("fonte_aprendida", preferida)
            }
            CursoApi.cabecalhosPara(ctx, src)["User-Agent"]?.let { pedido.put("ua", it) }
            if (pelosDados) pedido.put("dados", true)
            // tenta de novo no mesmo item quando tinha falhado
            val id = BaixarService.iniciar(ctx, pedido, s?.item?.takeIf { s.situacao == Situacao.FALHOU }?.id)
            // ordem certa na tela de Downloads (do primeiro ao último)
            Downloads.alterar(ctx, id) { it.criado = base + (e.total - e.ordem) }
            n++
        }
        return n
    }

    /** Texto para as telas de baixar quando estiver nos dados móveis com "Baixar só no Wi-Fi" ligado. */
    fun avisoDados(ctx: Context): String? = if (SoWifi.perguntar(ctx))
        "Você está nos dados móveis: os vídeos entram na fila e baixam quando conectar no Wi-Fi " +
            "(também com o app fechado). Para baixar já, toque em \"Agora pelos dados\"." else null

    /** Cancela os downloads deste capítulo que ainda não terminaram. */
    fun cancelar(ctx: Context, videos: List<VideoAula>): Int {
        var n = 0
        estados(ctx, videos).values.forEach { s ->
            val d = s.item ?: return@forEach
            if (s.situacao == Situacao.NA_FILA || s.situacao == Situacao.BAIXANDO) {
                BaixarService.cancelar(d.id)
                if (d.id !in BaixarService.ativos) Downloads.remover(ctx, d.id)
                n++
            }
        }
        return n
    }
}
