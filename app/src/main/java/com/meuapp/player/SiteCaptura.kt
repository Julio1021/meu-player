package com.meuapp.player

import android.Manifest
import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.ContentValues
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONTokener
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.ImageButton
import android.util.TypedValue
import kotlin.math.abs
import java.io.ByteArrayInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.*
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

// Aba Site: captura dos vídeos e do login (cabeçalhos), qualidade e investigações dos sites.
// Funções da MainActivity separadas por assunto (o estado continua na Activity).

/**
 * Estratégia OAB: assim que o curso é visto, o app lê por trás a lista de capítulos e os vídeos do capítulo aberto,
 * direto do servidor (a página chega pronta e quase não faz pedidos que dê para aproveitar). A lista com mais de 12 h (ou
 * 5 min, se veio capítulo sem aula) é lida de novo. Só texto, sem baixar vídeo. Falhou (sem conta aberta, sem internet)? A próxima página tenta outra vez.
 */
private fun MainActivity.lerCursoOab(slug: String, url: String) {
    val rx = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
    val vistos = (rx.findAll(url.substringBefore('?')).map { it.value }.toList().asReversed() +
        synchronized(recentes) { recentes.toList() }.asReversed().flatMap { p -> rx.findAll(p.lowercase()).map { it.value } }).distinct()
    val app = applicationContext
    if (!lendoIndice.add("lendo:$slug")) return   // uma leitura por vez
    Thread {
        try {
            val idade = CursoApi.idadeIndice(app, slug)
            fun comVideo(i: IndiceCurso) = i.capitulos.count { it.itensComVideo.isNotEmpty() }
            val antes = if (idade == null) null else runCatching { CursoApi.indice(app, slug, atualizar = false) }.getOrNull()
            // lista com capítulo sem aula: confere de novo a cada 5 min de uso (o site pode ter liberado o resto)
            val falta = antes == null || antes.capitulos.any { it.itens.isEmpty() }
            val ind = if (antes != null && idade != null && idade < (if (falta) 5 * 60_000L else 12 * 3_600_000L)) antes
                else CursoApi.indice(app, slug, atualizar = true)
            val n = comVideo(ind); val vazios = ind.capitulos.count { it.itens.isEmpty() }
            if (ind.capitulos.isNotEmpty() && (antes == null || n > comVideo(antes))) runOnUiThread {
                val resto = if (vazios > 0) "\n$vazios vieram do site sem nenhuma aula" else ""
                if (!isDestroyed) Toast.makeText(app, "Curso do OAB nas Playlists: $n de ${ind.capitulos.size} capítulos com vídeo$resto", Toast.LENGTH_LONG).show()
            }
            val cap = vistos.firstNotNullOfOrNull { id -> ind.capitulos.firstOrNull { c -> c.chapterId.equals(id, true) || c.itens.any { it.first.equals(id, true) } } }
            if (cap != null && cap.itensComVideo.isNotEmpty() && lendoIndice.add("cap:$slug/${cap.chapterId}"))
                runCatching { CursoApi.secoes(app, slug, cap, atualizar = false) { _, _ -> } }.onFailure { lendoIndice.remove("cap:$slug/${cap.chapterId}") }
        } catch (e: Throwable) {
            if (lendoIndice.add("falhou:$slug")) Registro.erro(app, "Estratégia OAB", "não li a lista do curso: ${Registro.semSegredos(e.message ?: e.javaClass.simpleName)}")
        } finally { lendoIndice.remove("lendo:$slug") }
    }.start()
}

/**
 * Pacote do Estratégia Concursos aberto na aba Site: espera a página montar a lista de matérias (os links param de
 * aumentar) e a guarda por trás. Só lê a página e, uma vez a cada 10 min, a lista em texto do servidor.
 */
private fun MainActivity.lerPacoteEc(id: String) {
    val lendo = "pacote:$id"
    if (!lendoIndice.add(lendo)) return   // já está lendo esta página
    val app = applicationContext
    val js = runCatching { assets.open("pacote.js").bufferedReader().use { it.readText() } }.getOrNull() ?: run { lendoIndice.remove(lendo); return }
    val inicio = android.os.SystemClock.elapsedRealtime()
    var ultimo = -1; var iguais = 0
    fun concluir(bruto: String?) {
        val agora = android.os.SystemClock.elapsedRealtime()
        val comServidor = agora - (ultimoCabGr["pacote:$id"] ?: -600_000L) >= 600_000L
        if (comServidor) ultimoCabGr["pacote:$id"] = agora
        val pedidos = synchronized(pedidosEc) { pedidosEc.toList() }
        Thread {
            val r = runCatching { EcPacote.registrar(app, id, bruto, pedidos, comServidor) }
            r.exceptionOrNull()?.let { Registro.erro(app, "Pacote do Estratégia", "não guardei o pacote $id", it) }
            val (antes, n) = r.getOrDefault(0 to 0)
            runOnUiThread {
                lendoIndice.remove(lendo)
                if (isDestroyed || EcPacote.idDaUrl(webView.url) != id) return@runOnUiThread
                if (n > 0) CursoApi.selecionar(this, EcPacote.slugDe(id))
                if (n > antes) Toast.makeText(app, "Pacote reconhecido: $n ${if (n == 1) "matéria" else "matérias"} nas Playlists", Toast.LENGTH_LONG).show()
                else if (n == 0 && lendoIndice.add("vazio:$id")) {
                    Registro.erro(app, "Pacote do Estratégia", "a página do pacote $id abriu sem nenhuma matéria que o app reconheça")
                    Toast.makeText(app, "Não achei as matérias deste pacote. Use \"Investigar o curso\" e me mande o relatório.", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }
    fun passo() {
        if (isDestroyed || EcPacote.idDaUrl(webView.url) != id) { lendoIndice.remove(lendo); return }
        webView.evaluateJavascript(js) { r ->
            val bruto = runCatching { JSONTokener(r).nextValue() as? String }.getOrNull()
            val n = EcPacote.daPagina(bruto).materias.size
            if (n == ultimo) iguais++ else { ultimo = n; iguais = 0 }
            if ((n > 0 && iguais >= 2) || android.os.SystemClock.elapsedRealtime() - inicio > 22_000) concluir(bruto)
            else principal.postDelayed({ passo() }, 900)
        }
    }
    passo()
}

/** Guarda o curso aberto e o login que o site usa (para as playlists). */
internal fun MainActivity.guardarAcesso(url: String?) {
    // TeraBox: o site e o navegador usados (para as playlists pedirem as pastas do mesmo jeito)
    if (TeraboxInvestigacao.eh(url ?: "")) Terabox.lembrarSite(this, url ?: "", webView.settings.userAgentString)
    SiteEstrategia.cursoDaUrl(url)?.let { (site, slug) ->
        CursoApi.marcarSite(this, slug, site)
        // Militares: já lê a lista de capítulos por trás (o curso abre pronto e com o nome certo nas Playlists)
        if (site == SiteEstrategia.MIL && lendoIndice.add(slug)) {
            val app = applicationContext
            principal.postDelayed({ Thread {
                val ok = runCatching { if (CursoApi.idadeIndice(app, slug) == null) CursoApi.indice(app, slug, atualizar = false) }.isSuccess
                if (!ok) lendoIndice.remove(slug)   // sem login ou sem internet: tenta na próxima página
            }.start() }, 5_000)
        }
        if (site == SiteEstrategia.OAB) lerCursoOab(slug, url.orEmpty())
        CursoApi.registrarCurso(this, slug)
        CursoApi.selecionar(this, slug)
    }
    // Qconcursos: elite.qconcursos.com/cursos/{curso}/...
    Regex("elite\\.qconcursos\\.com/cursos/([a-z0-9-]+-\\d+)").find(url ?: "")?.groupValues?.get(1)?.let { c ->
        CursoApi.registrarCurso(this, "qc-$c")
        CursoApi.selecionar(this, "qc-$c")
        CursoApi.salvarCabecalhos(this, emptyMap(), SiteOpcoes.uaCelular(this))
    }
    // Gran Cursos: .../aluno/curso/video/codigo/{curso}/... ou .../sala-de-aula/.../co/{curso}
    Regex("grancursosonline\\.com\\.br/aluno/[^?#]*?/(?:codigo|co)/([^/?#]+)").find(url ?: "")?.groupValues?.get(1)?.let { bruto ->
        val id = android.net.Uri.decode(bruto)
        if (Gran.codigoValido(id)) {
            val slug = Gran.slugDe(id)
            CursoApi.registrarCurso(this, slug)
            CursoApi.selecionar(this, slug)
            CursoApi.salvarCabecalhos(this, emptyMap(), SiteOpcoes.uaCelular(this))
        }
    }
    // Focus Concursos: .../aluno/{aluno}/concursos/meus-cursos/{curso}/...
    Regex("focusconcursos\\.com\\.br/aluno/[^/]+/concursos/meus-cursos/([0-9a-f]{24})").find(url ?: "")?.groupValues?.get(1)?.let { id ->
        val slug = Focus.slugDe(id)
        Focus.lembrarAluno(this, url ?: "")
        CursoApi.registrarCurso(this, slug)
        CursoApi.selecionar(this, slug)
        CursoApi.salvarCabecalhos(this, emptyMap(), SiteOpcoes.uaCelular(this))
    }
    // Direção Concursos: aluno.direcaoconcursos.com.br/course/{curso}/...
    Regex("aluno\\.direcaoconcursos\\.com\\.br/course/([0-9a-f]{24})").find(url ?: "")?.groupValues?.get(1)?.let { id ->
        val slug = Direcao.slugDe(id)
        CursoApi.registrarCurso(this, slug)
        CursoApi.selecionar(this, slug)
        CursoApi.salvarCabecalhos(this, emptyMap(), SiteOpcoes.uaCelular(this))
    }
    // Estratégia Concursos: .../app/dashboard/cursos/{id}/...
    Regex("estrategiaconcursos\\.com\\.br/app/dashboard/cursos/(\\d+)").find(url ?: "")?.groupValues?.get(1)?.let { id ->
        CursoApi.registrarCurso(this, "ec-$id")
        CursoApi.selecionar(this, "ec-$id")
    }
    // Estratégia Concursos, pacote inteiro: .../app/dashboard/pacote/{id}
    EcPacote.idDaUrl(url)?.let { id ->
        val slug = EcPacote.slugDe(id)
        if (CursoApi.cursos(this).any { it.first == slug }) { CursoApi.registrarCurso(this, slug); CursoApi.selecionar(this, slug) }
        lerPacoteEc(id)
    }
    // VK Vídeo: login da página (para as listas de gravação nas Playlists)
    if (VkInvestigacao.eh(url ?: "")) {
        val u = url ?: ""
        CursoApi.salvarCabecalhos(this, emptyMap(), SiteOpcoes.uaCelular(this))
        webView.evaluateJavascript("JSON.stringify(window.__mpVkTok||{})") { bruto ->
            runCatching {
                val o = JSONObject(JSONTokener(bruto).nextValue() as String)
                val tok = o.optString("t")
                val uid = o.optString("uid").ifBlank { Vk.usuario(this) ?: "" }
                if (tok.isNotBlank()) Vk.guardarToken(this, tok, o.optLong("ttl"), uid)
                if (uid.isNotBlank() && uid != "0") {
                    val slug = "vk-$uid"
                    val novo = CursoApi.cursos(this).none { it.first == slug }
                    CursoApi.registrarCurso(this, slug, "VK Vídeo")
                    if (novo || u.contains("/playlist/") || u.contains("my_albums")) CursoApi.selecionar(this, slug)
                    // playlist da própria conta recém-criada: a lista de playlists é lida de novo
                    Vk.listaDaUrl(u)?.let { (donoLista, album) -> Vk.notarListaAberta(applicationContext, uid, donoLista, album) }
                }
            }
        }
    }
    // VK: o app confirma a conta direto com o VK (não depende do script da página, que falha em
    // celular lento ou com navegador antigo); de novo depois de 10 e 25 s, para páginas demoradas
    if (VkInvestigacao.eh(url ?: "")) reconhecerVk(tentativa = 0)
    // OK.ru: a conta logada (para os álbuns de vídeo nas Playlists e o envio)
    if (Regex("^https://(m\\.)?ok\\.ru/").containsMatchIn(url ?: "")) {
        val u = url ?: ""
        CursoApi.salvarCabecalhos(this, emptyMap(), SiteOpcoes.uaCelular(this))
        webView.evaluateJavascript("(function(){var h=document.documentElement.innerHTML;" +
            "var m=h.match(/data-user-id=\"(\\d{5,})\"/)||h.match(/currentUserId(?:&quot;|\")\\s*:\\s*(?:&quot;|\")(\\d{5,})/)||h.match(/\\/profile\\/(\\d{5,})\\?st\\.cmd=userPage/);" +
            "return m?m[1]:'';})()") { bruto ->
            val uid = runCatching { JSONTokener(bruto).nextValue() as? String }.getOrNull().orEmpty()
            if (uid.isNotBlank()) {
                Ok.guardarUsuario(this, uid)
                val slug = Ok.slugDe(uid)
                val novo = CursoApi.cursos(this).none { it.first == slug }
                // aparece nas Playlists só quando a pessoa usa a parte de vídeos do site
                if (novo && !u.contains("/video")) return@evaluateJavascript
                CursoApi.registrarCurso(this, slug, "OK.ru")
                if (novo || Regex("/video/(c\\d+|myAlbums)").containsMatchIn(u)) CursoApi.selecionar(this, slug)
            }
        }
        // o app confirma a conta direto com o OK.ru (não depende da página carregada no celular)
        if (u.contains("/video")) Ok.marcarInteresse(applicationContext)
        reconhecerOk(tentativa = 0, registrar = u.contains("/video") || Ok.temInteresse(applicationContext))
    }
    // respostas do site que citam um vídeo "documento" pendente: mostram onde o site o busca
    val pendentes = CursoApi.docsPendentes(this)
    if (pendentes.isNotEmpty()) {
        val ids = JSONArray(pendentes.toList()).toString()
        val js = "(function(ids){var r=[];(window.__mpTodas||[]).forEach(function(t){" +
            "if(/\\/v3\\/mci\\/items\\//.test(t.url))return;" +
            "for(var i=0;i<ids.length;i++){var k=(t.texto||'').indexOf(ids[i]);" +
            "if(k>=0){r.push({url:t.url,id:ids[i],trecho:t.texto.slice(Math.max(0,k-300),k+900)});break;}}});" +
            "return JSON.stringify(r.slice(-5));})($ids)"
        webView.evaluateJavascript(js) { bruto ->
            runCatching {
                val a = JSONArray(JSONTokener(bruto).nextValue() as String)
                for (i in 0 until a.length()) a.optJSONObject(i)?.let { o ->
                    CursoApi.anotarResposta(this, o.optString("url"), o.optString("id"), o.optString("trecho"))
                }
            }
        }
    }
    webView.evaluateJavascript("JSON.stringify({cj:window.__mpCab||{},ec:window.__mpCabEc||{}})") { bruto ->
        runCatching {
            val o = JSONObject(JSONTokener(bruto).nextValue() as String)
            val vertical = o.optJSONObject("cj")?.let { c -> c.keys().asSequence().firstOrNull { it.equals("x-vertical", true) }?.let { c.optString(it) } }
            val cabEst = SiteEstrategia.doLogin(vertical, null, url).chave
            listOf("cj" to cabEst, "ec" to "cab_ec").forEach { (k, chave) ->
                val x = o.optJSONObject(k) ?: return@forEach
                val m = HashMap<String, String>()
                x.keys().forEach { n -> m[n] = x.optString(n) }
                CursoApi.salvarCabecalhos(this, m, SiteOpcoes.uaCelular(this), chave)
            }
        }
    }
}

internal fun MainActivity.registrarRequisicao(request: WebResourceRequest) {
    val u = request.url.toString()
    val caminho = (request.url.path ?: "").lowercase()
    if (request.method == "GET" && !request.isForMainFrame && TeraboxInvestigacao.eh(u)) synchronized(pedidosTb) {
        pedidosTb.addLast(u); while (pedidosTb.size > 150) pedidosTb.removeFirst()
        runCatching { Terabox.lembrarPedido(applicationContext, u) }
    }
    when {
        caminho.endsWith(".m3u8") || u.contains(".m3u8", true) -> lembrar(m3u8Vistas, u)
        caminho.endsWith(".mpd") -> lembrar(mpdVistas, u)
    }
    val ehMidia = listOf(".m3u8", ".mpd", ".ts", ".m4s", ".mp4", ".key", ".aac", ".m4a", ".m4v")
        .any { caminho.endsWith(it) } || u.contains(".m3u8", true)
    // login usado pelo site na API: guardado para as playlists funcionarem fora do site
    if (request.url.host == "api.estrategia.com") {
        // rotas com id (ex.: o vídeo de um "documento"): o app aprende onde o site busca cada coisa
        runCatching { CursoApi.anotarRotaApi(this, request.url) }
        // formato exato do pedido dos dados de uma seção (parâmetros que o site usa)
        if (Regex("^/v3/mci/items/[0-9a-f-]{36}/?$").matches(request.url.path ?: "")) {
            runCatching { CursoApi.salvarFormatoItem(this, request.url.encodedQuery) }
        }
        val agora = System.currentTimeMillis()
        // o login de cada site do Estratégia (Carreiras Jurídicas / Vestibulares / Militares / OAB) fica separado
        fun cab(n: String) = request.requestHeaders.entries.firstOrNull { it.key.equals(n, true) }?.value
        val chave = SiteEstrategia.doLogin(cab("x-vertical"), cab("Origin") ?: cab("Referer"), origemPagina).chave
        if (SiteEstrategia.levaLogin(request.method, request.requestHeaders.keys) && (agora - ultimoCab > 15_000 || chave != ultimaChaveCab)) {
            ultimoCab = agora; ultimaChaveCab = chave
            runCatching { CursoApi.salvarCabecalhos(this, HashMap(request.requestHeaders), null, chave) }
        }
    }
    // Estratégia Concursos: o que a página pede ao servidor (é assim que se acha a lista de um pacote)
    if (request.method == "GET" && !request.isForMainFrame && request.url.scheme == "https" &&
        (request.url.host == "api.estrategiaconcursos.com.br" || (request.url.host == "www.estrategiaconcursos.com.br" && caminho.contains("/api/")))
    ) synchronized(pedidosEc) { pedidosEc.remove(u); pedidosEc.addLast(u); while (pedidosEc.size > 60) pedidosEc.removeFirst() }
    // login do Estratégia Concursos (guardado à parte: é outro sistema)
    if (request.url.host == "api.estrategiaconcursos.com.br" && request.requestHeaders.keys.any { it.equals("authorization", true) }) {
        runCatching { CursoApi.salvarCabecalhos(this, HashMap(request.requestHeaders), null, "cab_ec") }
    }
    // login do Gran Cursos: cabeçalhos que o site usa na API da jornada do aluno e nas páginas do aluno
    val hostGr = request.url.host ?: ""
    if (hostGr.endsWith("grancursosonline.com.br") && !request.isForMainFrame) {
        val chave = when { hostGr.startsWith("jornada-aluno-api.") -> "cab_gr"; hostGr == "www.grancursosonline.com.br" -> "cab_gr_www"; else -> null }
        val agora = System.currentTimeMillis()
        if (chave != null && request.requestHeaders.isNotEmpty() && agora - (ultimoCabGr[chave] ?: 0L) > 15_000) {
            ultimoCabGr[chave] = agora
            runCatching { CursoApi.salvarCabecalhos(this, HashMap(request.requestHeaders), null, chave) }
        }
    }
    // login do Direção Concursos: cabeçalhos que o site usa na API do aluno
    if (hostGr == "prod-api.direcaoconcursos.com.br" && !request.isForMainFrame && request.method != "OPTIONS") {
        val agora = System.currentTimeMillis()
        if (request.requestHeaders.isNotEmpty() && agora - (ultimoCabGr["cab_dc"] ?: 0L) > 15_000) {
            ultimoCabGr["cab_dc"] = agora
            runCatching { Direcao.guardarCabecalhos(this, HashMap(request.requestHeaders)) }
        }
    }
    if (investigando) {
        synchronized(requisicoesInv) { if (requisicoesInv.size < 6000) requisicoesInv += u }
        if (!conclusaoAgendada && (caminho.endsWith(".m3u8") || u.contains(".m3u8", true) || caminho.endsWith(".mp4"))) {
            conclusaoAgendada = true
            // deixa a aula tocar um pouco para registrar tudo
            principal.postDelayed(concluirInvestigacao, 15_000)
        }
    }
    // OK.ru: pedidos ao OK e aos servidores de vídeo/envio dele (sem os valores da query), para a investigação
    run {
        val h = (request.url.host ?: "").lowercase()
        if ((h.endsWith("ok.ru") || h.endsWith("mycdn.me") || h.endsWith("okcdn.ru") || h.endsWith("odnoklassniki.ru")) &&
            !Regex("\\.(js|css|png|jpe?g|gif|svg|webp|woff2?|ts|m4s)$").containsMatchIn(caminho)) synchronized(pedidosOk) {
            // cmd/a/st.cmd/st.m são nomes de ação (não segredo): ficam visíveis; o resto, mascarado
            val q = request.url.queryParameterNames.joinToString("&") { k ->
                if (k in setOf("cmd", "a", "st.cmd", "st.m", "st.ft")) "$k=${request.url.getQueryParameter(k)?.take(40)}" else "$k=•" }
            val cab = request.requestHeaders.keys.filter { !it.startsWith("sec-ch", true) }.joinToString(", ")
            pedidosOk.addLast("${request.method} $h${request.url.path}${if (q.isNotEmpty()) "?$q" else ""} · cabeçalhos: $cab")
            while (pedidosOk.size > 150) pedidosOk.removeFirst()
        }
    }
    // Panda Video (player do Focus): pedidos do player, para a investigação (sem os valores da query)
    if ((request.url.host ?: "").contains("pandavideo", true) && !caminho.endsWith(".m4s") && !caminho.endsWith(".ts")) synchronized(pedidosPanda) {
        val q = request.url.queryParameterNames.joinToString("&") { "$it=•" }
        val h = request.requestHeaders.entries.joinToString(", ") { (k, v) ->
            if (k.equals("Referer", true) || k.equals("Origin", true)) "$k=${v.substringBefore('?')}" else k }
        pedidosPanda.addLast("${request.method} ${request.url.host}${request.url.path}${if (q.isNotEmpty()) "?$q" else ""} · cabeçalhos: $h")
        while (pedidosPanda.size > 80) pedidosPanda.removeFirst()
    }
    // pedido de qualquer servidor com o id de um vídeo "documento" que o app ainda não abre
    runCatching { CursoApi.anotarPedido(this, request.url) }
    val host = request.url.host
    if (host != null && !request.isForMainFrame) synchronized(recentes) {
        recentes.addLast(host + (request.url.path ?: ""))
        while (recentes.size > 600) recentes.removeFirst()
    }
    if (ehMidia && host != null) synchronized(cabecalhos) { cabecalhos[host] = HashMap(request.requestHeaders) }
}

internal fun MainActivity.montarPedido(src: String, titulo: String) = JSONObject().apply {
        put("titulo", BaixarService.nomeSeguro(titulo))
        put("src", src)
        put("ua", SiteOpcoes.uaCelular(this@montarPedido))
        put("referer", webView.url ?: MainActivity.URL_INICIAL)
        put("m3u8", JSONArray(synchronized(m3u8Vistas) { m3u8Vistas.asReversed().toList() }))
        put("recentes", JSONArray(synchronized(recentes) { recentes.reversed().take(400) }))
        put("mpd", JSONArray(synchronized(mpdVistas) { mpdVistas.asReversed().toList() }))
        put("cabecalhos", JSONObject().also { o ->
            synchronized(cabecalhos) { cabecalhos.forEach { (h, m) -> o.put(h, JSONObject(m)) } }
        })
    }

/**
 * Com uma qualidade escolhida, entrega ao player do site uma lista de
 * qualidades contendo só a resolução escolhida (a mais próxima, sem passar dela).
 */
internal fun MainActivity.aplicarQualidade(req: WebResourceRequest): WebResourceResponse? {
    val alvo = alvoAltura
    if (alvo <= 0 || req.method != "GET" || req.isForMainFrame) return null
    val u = req.url.toString()
    if (!u.contains(".m3u8", ignoreCase = true)) return null

    val c = URL(u).openConnection() as HttpURLConnection
    try {
        c.connectTimeout = 15_000
        c.readTimeout = 20_000
        c.instanceFollowRedirects = true
        req.requestHeaders.forEach { (k, v) -> if (k.lowercase() !in naoRepassar) c.setRequestProperty(k, v) }
        cookies(u)?.let { c.setRequestProperty("Cookie", it) }
        if (c.responseCode !in 200..299) return null
        val txt = c.inputStream.use { String(it.readBytes()) }
        if (!txt.contains("#EXTM3U")) return null
        val final = c.url.toString()
        val novo = if (txt.contains("#EXT-X-STREAM-INF")) filtrarMaster(txt, final, alvo) else absolutizar(txt, final)

        val origem = req.requestHeaders.entries.firstOrNull { it.key.equals("Origin", true) }?.value
            ?: origemPagina
        val cab = mapOf(
            "Access-Control-Allow-Origin" to origem,
            "Access-Control-Allow-Credentials" to "true",
            "Cache-Control" to "no-cache"
        )
        return WebResourceResponse("application/vnd.apple.mpegurl", "utf-8", 200, "OK", cab,
            ByteArrayInputStream(novo.toByteArray()))
    } finally {
        c.disconnect()
    }
}

internal fun MainActivity.absoluto(base: String, rel: String) = runCatching { URL(URL(base), rel).toString() }.getOrDefault(rel)

/** Troca endereços relativos por absolutos (a lista pode ter vindo de um redirecionamento). */
internal fun MainActivity.absolutizar(txt: String, base: String): String = txt.lines().joinToString("\n") { linha ->
    val l = linha.trim()
    when {
        l.isEmpty() -> linha
        !l.startsWith("#") -> absoluto(base, l)
        l.contains("URI=\"") -> Regex("URI=\"([^\"]*)\"").replace(l) { m -> "URI=\"${absoluto(base, m.groupValues[1])}\"" }
        else -> linha
    }
}

internal fun MainActivity.filtrarMaster(txt: String, base: String, alvo: Int): String {
    val linhas = txt.lines().map { it.trim() }
    data class V(val inf: String, val uri: String, val altura: Int)
    val vs = mutableListOf<V>()
    linhas.forEachIndexed { i, l ->
        if (l.startsWith("#EXT-X-STREAM-INF")) {
            val uri = linhas.drop(i + 1).firstOrNull { it.isNotEmpty() && !it.startsWith("#") } ?: return@forEachIndexed
            val alt = Regex("RESOLUTION=\\d+x(\\d+)").find(l)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            vs += V(l, uri, alt)
        }
    }
    if (vs.isEmpty() || vs.all { it.altura == 0 }) return absolutizar(txt, base)
    val escolhida = vs.filter { it.altura in 1..alvo }.maxByOrNull { it.altura }
        ?: vs.filter { it.altura > 0 }.minByOrNull { it.altura }!!
    val saida = StringBuilder()
    var pular = false
    for (l in linhas) {
        when {
            l.startsWith("#EXT-X-STREAM-INF") -> {
                pular = l != escolhida.inf
                if (!pular) saida.append(l).append('\n')
            }
            l.isNotEmpty() && !l.startsWith("#") -> {
                if (!pular) saida.append(absoluto(base, l)).append('\n')
                pular = false
            }
            l.contains("URI=\"") -> saida.append(
                Regex("URI=\"([^\"]*)\"").replace(l) { m -> "URI=\"${absoluto(base, m.groupValues[1])}\"" }
            ).append('\n')
            else -> saida.append(l).append('\n')
        }
    }
    return saida.toString()
}

/** Recarrega a página registrando tudo; o relatório abre sozinho quando a aula tocar. */
internal fun MainActivity.iniciarInvestigacao() {
    synchronized(requisicoesInv) { requisicoesInv.clear() }
    investigando = true
    conclusaoAgendada = false
    principal.removeCallbacks(concluirInvestigacao)
    principal.postDelayed(concluirInvestigacao, 90_000) // limite
    webView.evaluateJavascript("window.__mp && window.__mp.fechar()", null)
    webView.reload()
    Janela(this)
        .setTitle("Investigando o vídeo")
        .setMessage("A página foi recarregada.\n\nDê play na aula e deixe tocar. Em uns 15 segundos o relatório abre sozinho.")
        .setPositiveButton("Ok", null)
        .show()
}

internal fun MainActivity.concluirInvestigacao() {
    if (!investigando) return
    investigando = false
    principal.removeCallbacks(concluirInvestigacao)
    aviso("Analisando o vídeo… (leva alguns segundos)")
    val js = """
            (function(){
              var r = [];
              document.querySelectorAll('a[href],source[src],video[src],[data-src],[data-url],[download]').forEach(function(e){
                ['href','src','data-src','data-url'].forEach(function(k){
                  var v = e.getAttribute(k);
                  if (v && /mp4|m3u8|download|video/i.test(v)) {
                    try { r.push({fonte: 'página <' + e.tagName.toLowerCase() + '>', url: new URL(v, location.href).href}); } catch (x) {}
                  }
                });
              });
              var v = (window.__mp && window.__mp.video && window.__mp.video()) || document.querySelector('video');
              return JSON.stringify({
                textos: (window.__mpTextos || []).map(function(t){ return t.texto; }),
                achados: (window.__mpAchados || []).slice(0, 3000),
                dom: r,
                src: v ? (v.currentSrc || v.src || '') : '',
                titulo: document.title || ''
              });
            })()
        """.trimIndent()
    webView.evaluateJavascript(js) { bruto ->
        val texto = runCatching { JSONTokener(bruto).nextValue() as? String }.getOrNull() ?: "{}"
        val o = runCatching { JSONObject(texto) }.getOrElse { JSONObject() }
        val pedido = montarPedido(o.optString("src"), o.optString("titulo", "videoaula"))
        val pagina = webView.url ?: ""
        val reqs = synchronized(requisicoesInv) { requisicoesInv.toList() }
        Thread {
            runCatching { Investigacao.executar(pedido, pagina, reqs, texto) }
                .onFailure { e -> Investigacao.relatorio = "Falha na investigação: ${e.message}" }
            runOnUiThread { startActivity(Intent(this, InvestigacaoActivity::class.java)) }
        }.start()
    }
}

/**
 * Grava o que o site envia quando você marca/desmarca uma aula como assistida
 * (e o que ele responde sobre o progresso), para o app aprender a fazer o mesmo.
 */
internal fun MainActivity.iniciarInvestigacaoConcluir() {
    webView.evaluateJavascript("(window.__mpEscritas||[]).length=0;" +
        "try{sessionStorage.removeItem('mpEsc');sessionStorage.setItem('mpInvIni',String(Date.now()))}catch(e){}", null)
    Janela(this)
        .setTitle("Investigar \"aula concluída\"")
        .setMessage("1. Abra no site a página de uma aula.\n\n" +
            "2. Marque UMA aula como concluída — no Carreiras Jurídicas é a caixinha \"Concluído\" ao lado do item no menu de aulas. Espere 2 segundos.\n\n" +
            "3. Desmarque a mesma aula.\n\n" +
            "4. Toque em \"Gerar relatório\" na barra de baixo e me mande o relatório.\n\n" +
            "Se a página recarregar no meio, tudo bem: o registro continua.")
        .setPositiveButton("Começar", null)
        .show()
    avisoConcluir?.dismiss()
    avisoConcluir = com.google.android.material.snackbar.Snackbar.make(webView,
        "Investigando: marque e desmarque uma aula", com.google.android.material.snackbar.Snackbar.LENGTH_INDEFINITE)
        .setAction("Gerar relatório") { concluirInvestigacaoConcluir() }
        .apply {
            Ui.vestirAviso(this)
            setTextColor(Ui.cor(this@iniciarInvestigacaoConcluir, R.color.mp_texto))
            setActionTextColor(Ui.corAcaoAviso(this@iniciarInvestigacaoConcluir))
            show()
        }
}

internal fun MainActivity.concluirInvestigacaoConcluir() {
    avisoConcluir = null
    val js = "JSON.stringify({escritas:window.__mpEscritas||[],progresso:window.__mpProgresso||[],url:location.href,titulo:document.title,ini:+(function(){try{return sessionStorage.getItem('mpInvIni')}catch(e){return 0}})()||0," +
        "botoes:Array.prototype.slice.call(document.querySelectorAll('button,[role=checkbox],input[type=checkbox],[class*=check],[class*=watch],[class*=assist],[class*=conclu],[class*=complet]'))" +
        ".filter(function(e){var t=(e.innerText||e.getAttribute('aria-label')||e.getAttribute('title')||e.className||'')+'';return /assist|conclu|complet|watch|visto|marcar/i.test(t);})" +
        ".slice(0,15).map(function(e){return e.tagName.toLowerCase()+' | '+((e.innerText||'').trim().slice(0,60))+' | aria='+(e.getAttribute('aria-label')||'')+' | class='+String(e.className||'').slice(0,120);})})"
    webView.evaluateJavascript(js) { bruto ->
        val texto = runCatching { JSONTokener(bruto).nextValue() as? String }.getOrNull() ?: "{}"
        val o = runCatching { JSONObject(texto) }.getOrElse { JSONObject() }
        val sb = StringBuilder()
        sb.append("INVESTIGAÇÃO — AULA CONCLUÍDA\n")
        sb.append("Meu Player ").append(versaoApp(this)).append(" · ").append(java.util.Date()).append('\n')
        sb.append("Página: ").append(o.optString("url")).append('\n')
        sb.append("Título: ").append(o.optString("titulo")).append("\n\n")
        val ini = o.optLong("ini")
        val esc = o.optJSONArray("escritas") ?: org.json.JSONArray()
        val prog = o.optJSONArray("progresso") ?: org.json.JSONArray()
        fun seg(t: Long) = if (ini > 0 && t > 0) "+%.1fs".format((t - ini) / 1000.0) else ""
        sb.append("== PEDIDOS QUE GRAVAM ALGO (").append(esc.length()).append(") ==\n")
        if (esc.length() == 0) sb.append("Nenhum. Confira se marcou/desmarcou a aula depois de tocar em Começar.\n")
        for (i in 0 until esc.length()) {
            val e = esc.optJSONObject(i) ?: continue
            sb.append("\n#").append(i + 1).append(' ').append(seg(e.optLong("quando"))).append('\n')
            sb.append(e.optString("metodo")).append(' ').append(e.optString("url")).append('\n')
            sb.append("status: ").append(e.optInt("status")).append('\n')
            val cab = e.optJSONArray("cabecalhos")
            if (cab != null && cab.length() > 0) sb.append("cabeçalhos (só os nomes): ").append((0 until cab.length()).joinToString(", ") { cab.optString(it) }).append('\n')
            sb.append("enviado: ").append(e.optString("corpo").ifBlank { "(vazio)" }).append('\n')
            sb.append("resposta: ").append(e.optString("resposta").ifBlank { "(vazia)" }).append('\n')
        }
        sb.append("\n== RESPOSTAS SOBRE PROGRESSO (").append(prog.length()).append(") ==\n")
        for (i in 0 until minOf(prog.length(), 25)) {
            val e = prog.optJSONObject(i) ?: continue
            sb.append("\n").append(seg(e.optLong("quando"))).append(" GET ").append(e.optString("url")).append('\n')
            sb.append(e.optString("texto").take(1500)).append('\n')
        }
        val bt = o.optJSONArray("botoes")
        sb.append("\n== BOTÕES/CAIXAS DE \"ASSISTIDO\" NA PÁGINA ==\n")
        if (bt == null || bt.length() == 0) sb.append("Nenhum encontrado.\n")
        else for (i in 0 until bt.length()) sb.append("- ").append(bt.optString(i)).append('\n')
        // tokens de acesso NÃO entram no relatório (só os nomes dos cabeçalhos)
        Investigacao.relatorio = sb.toString()
        startActivity(Intent(this, InvestigacaoActivity::class.java))
    }
}

/** Relatório do índice do curso (para montar as playlists). */
internal fun MainActivity.investigarCurso() {
    if ((webView.url ?: "").contains("qconcursos", true)) { investigarQconcursos(); return }
    if (VkInvestigacao.eh(webView.url ?: "")) { investigarVk(); return }
    if (FocusInvestigacao.eh(webView.url ?: "")) { investigarFocus(); return }
    if (OkInvestigacao.eh(webView.url ?: "")) { investigarOk(); return }
    if (TeraboxInvestigacao.eh(webView.url ?: "")) { investigarTerabox(); return }
    val carregando = janelaCarregando("Investigando o curso…", "Lendo o índice e os dados que o site carregou")
    // pacote do Estratégia Concursos: o que a leitura das Playlists vê nesta página
    val pacote = EcPacote.idDaUrl(webView.url)
    val jsPacote = if (pacote == null) "null" else runCatching { assets.open("pacote.js").bufferedReader().use { it.readText().trim() } }.getOrDefault("null")
    webView.evaluateJavascript("JSON.stringify({pacote:$jsPacote,api:(window.__mpApi||[]).map(function(a){return [a.url,a.texto];})," +
        "todas:(window.__mpTodas||[]).map(function(a){return [a.url,a.tamanho,a.texto];}),cab:Object.keys(window.__mpCab||{}).concat(Object.keys(window.__mpCabEc||{}))})") { bruto ->
        val o = runCatching { JSONObject(JSONTokener(bruto).nextValue() as String) }.getOrNull()
        val api = runCatching {
            val a = o!!.getJSONArray("api")
            (0 until a.length()).map { a.getJSONArray(it).let { p -> p.getString(0) to p.getString(1) } }
        }.getOrElse { emptyList() }
        val todas = runCatching {
            val a = o!!.getJSONArray("todas")
            (0 until a.length()).map { a.getJSONArray(it).let { p -> Triple(p.getString(0), p.getInt(1), p.getString(2)) } }
        }.getOrElse { emptyList() }
        val cab = runCatching { o!!.getJSONArray("cab").let { a -> (0 until a.length()).map { a.getString(it) } } }.getOrElse { emptyList() }
        val caminhos = synchronized(recentes) { recentes.toList() }
        val pagina = webView.url ?: ""
        val doPacote = o?.optString("pacote")
        val pedidosDoSite = synchronized(pedidosEc) { pedidosEc.toList() }
        Thread {
            runCatching {
                if (pacote != null) {
                    val t = EcPacote.testar(applicationContext, pacote, doPacote, pedidosDoSite)
                    Investigacao.executarCurso(api, caminhos, pagina, todas, cab, t)
                    return@runCatching
                }
                // sites LDI do Estratégia: testa direto no servidor, como as playlists (não depende do que a página guardou)
                val item = caminhos.asReversed().firstNotNullOfOrNull { Regex("/items/([0-9a-f-]{36})").find(it)?.groupValues?.get(1) }
                val teste = SiteEstrategia.cursoDaUrl(pagina)?.let { (_, slug) -> CursoApi.testarLdi(applicationContext, slug, item) }
                Investigacao.executarCurso(api + teste?.second.orEmpty(), caminhos, pagina, todas, cab, teste?.first.orEmpty())
            }
                .onFailure { e -> Investigacao.relatorio = "Falha na investigação do curso: ${e.message}" }
            runOnUiThread {
                carregando.dismiss()
                startActivity(Intent(this, InvestigacaoActivity::class.java))
            }
        }.start()
    }
}

/** OK.ru: pedidos da página e do app, dados do player e links de vídeos/listas (sem códigos de acesso). */
internal fun MainActivity.investigarOk() {
    val carregando = janelaCarregando("Investigando o OK.ru…", "Lendo a página, os álbuns, o player e os pedidos")
    val pagina = webView.url ?: ""
    webView.evaluateJavascript(OkInvestigacao.JS_SONDA, null)
    val inicio = System.currentTimeMillis()
    fun concluir(sonda: String?) = webView.evaluateJavascript(OkInvestigacao.JS) { bruto ->
        Thread {
            val nativos = synchronized(pedidosOk) { pedidosOk.toList() }
            Investigacao.relatorio = runCatching { OkInvestigacao.executar(pagina, bruto, nativos, sonda) }
                .getOrElse { e -> "INVESTIGAÇÃO — OK.RU\nFalhou: ${e.javaClass.simpleName}: ${e.message}" }
            runOnUiThread {
                carregando.dismiss()
                startActivity(Intent(this, InvestigacaoActivity::class.java))
            }
        }.start()
    }
    fun esperar() {
        webView.evaluateJavascript(OkInvestigacao.JS_SONDA_LER) { s ->
            val pronto = runCatching { JSONObject(JSONTokener(s).nextValue() as String).optBoolean("pronto") }.getOrDefault(false)
            if (!pronto && System.currentTimeMillis() - inicio < 25_000) webView.postDelayed({ esperar() }, 700) else concluir(s)
        }
    }
    webView.postDelayed({ esperar() }, 900)
}

/** TeraBox: a pasta aberta vira playlist (com confirmação, progresso e Cancelar). Só lê; nada muda na conta. */
internal fun MainActivity.criarPlaylistTerabox(url: String?) {
    if (isDestroyed || isFinishing) return
    val pasta = Terabox.pastaDaUrl(url)
    fun janela() = Janela(this)
    if (pasta == null) {
        janela().setTitle("Entre numa pasta").setMessage("Abra no TeraBox a pasta com as aulas (a de um curso ou matéria) e toque de novo.").setPositiveButton("Ok", null).show()
        return
    }
    Terabox.lembrarSite(this, url!!, webView.settings.userAgentString)
    val nome = Terabox.nomeDe(pasta)
    fun abrir(slug: String) { CursoApi.selecionar(this, slug); BarraNavegacao.ir(this, R.id.nav_playlists) }
    fun ler() {
        val cancelado = java.util.concurrent.atomic.AtomicBoolean(false)
        val d = janela().setTitle("Lendo \"${nome.take(60)}\"").setMessage("Abrindo a pasta…").setCancelable(false)
            .setNegativeButton("Cancelar") { _, _ -> cancelado.set(true) }.show()
        Thread {
            val r = runCatching { Terabox.criar(applicationContext, pasta, { cancelado.get() }) { pastas, videos ->
                runOnUiThread { if (d.isShowing) d.setMessage("$pastas ${if (pastas == 1) "pasta lida" else "pastas lidas"}  ·  $videos ${if (videos == 1) "vídeo" else "vídeos"}") }
            } }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (d.isShowing) d.dismiss()
                if (cancelado.get()) return@runOnUiThread
                r.onSuccess { c ->
                    val caps = c.indice.capitulos.size
                    janela().setTitle("Playlist pronta")
                        .setMessage("\"${c.indice.nome}\"\n${c.videos} ${if (c.videos == 1) "vídeo" else "vídeos"} em $caps ${if (caps == 1) "capítulo" else "capítulos"}." +
                            if (c.falhas > 0) "\n\n${c.falhas} ${if (c.falhas == 1) "pasta não respondeu" else "pastas não responderam"}. Atualize a playlist mais tarde para completar." else "")
                        .setPositiveButton("Abrir a playlist") { _, _ -> abrir(c.indice.slug) }
                        .setNegativeButton("Continuar aqui", null).show()
                }
                r.onFailure { e ->
                    if (e !is SemLogin) Registro.erro(applicationContext, "TeraBox", "não criou a playlist", e)
                    janela().setTitle("Não deu para criar a playlist").setMessage(e.message ?: "Erro desconhecido.").setPositiveButton("Ok", null).show()
                }
            }
        }.start()
    }
    if (Terabox.existe(this, pasta)) janela().setTitle("\"${nome.take(60)}\" já é uma playlist")
        .setMessage("Atualizar lê a pasta de novo e acrescenta as aulas novas.")
        .setPositiveButton("Abrir") { _, _ -> abrir(Terabox.slugDe(pasta)) }
        .setNeutralButton("Atualizar") { _, _ -> ler() }
        .setNegativeButton("Cancelar", null).show()
    else janela().setTitle("Criar playlist de \"${nome.take(60)}\"?")
        .setMessage("O app vai ler os vídeos desta pasta e das pastas de dentro. Ele só lê: nada muda no TeraBox. Pastas grandes podem levar alguns minutos.")
        .setPositiveButton("Criar") { _, _ -> ler() }
        .setNegativeButton("Cancelar", null).show()
}

/** TeraBox: como o site lista a pasta aberta e entrega um vídeo (só leitura, sem links nem login no relatório). */
internal fun MainActivity.investigarTerabox() {
    val carregando = janelaCarregando("Investigando o TeraBox…", "Lendo a pasta aberta e um vídeo dela (não muda nada na conta)")
    val pagina = webView.url ?: ""
    val vistos = synchronized(pedidosTb) { pedidosTb.toList() }
    webView.evaluateJavascript(TeraboxInvestigacao.js(assets.open("terabox_sonda.js").bufferedReader().use { it.readText() }, vistos), null)
    val inicio = System.currentTimeMillis()
    fun esperar() {
        webView.evaluateJavascript(TeraboxInvestigacao.JS_LER) { s ->
            val pronto = runCatching { JSONObject(JSONTokener(s).nextValue() as String).optBoolean("pronto") }.getOrDefault(false)
            if (!pronto && System.currentTimeMillis() - inicio < 60_000) { webView.postDelayed({ esperar() }, 700); return@evaluateJavascript }
            Investigacao.relatorio = runCatching { TeraboxInvestigacao.executar(pagina, s) }
                .getOrElse { e -> "INVESTIGAÇÃO — TERABOX\nFalhou: ${e.javaClass.simpleName}: ${e.message}" }
            carregando.dismiss()
            if (!isDestroyed) startActivity(Intent(this, InvestigacaoActivity::class.java))
        }
    }
    webView.postDelayed({ esperar() }, 900)
}

/** Focus Concursos: pede o JSON do curso pela página e procura a aula aberta e o vídeo. */
internal fun MainActivity.investigarFocus() {
    val carregando = janelaCarregando("Investigando o Focus Concursos…", "Lendo o curso, a aula e o player")
    webView.evaluateJavascript(FocusInvestigacao.JS_INICIAR, null)
    val pagina = webView.url ?: ""
    val inicio = System.currentTimeMillis()
    fun ler() {
        webView.evaluateJavascript(FocusInvestigacao.JS_LER) { bruto ->
            val pronto = runCatching { JSONObject(JSONTokener(bruto).nextValue() as String).optBoolean("pronto") }.getOrDefault(false)
            if (!pronto && System.currentTimeMillis() - inicio < 25_000) { webView.postDelayed({ ler() }, 600); return@evaluateJavascript }
            Thread {
                val panda = synchronized(pedidosPanda) { pedidosPanda.toList() }
                Investigacao.relatorio = runCatching { FocusInvestigacao.executar(pagina, bruto, panda) }
                    .getOrElse { e -> "INVESTIGAÇÃO — FOCUS CONCURSOS\nFalhou: ${e.javaClass.simpleName}: ${e.message}" }
                runOnUiThread {
                    carregando.dismiss()
                    startActivity(Intent(this, InvestigacaoActivity::class.java))
                }
            }.start()
        }
    }
    webView.postDelayed({ ler() }, 800)
}

/** VK Vídeo: lê as chamadas da API que a página fez (sem o código de acesso). */
internal fun MainActivity.investigarVk() {
    val carregando = janelaCarregando("Investigando o VK Vídeo…", "Lendo as listas e os vídeos que a página carregou")
    webView.evaluateJavascript(VkInvestigacao.JS) { bruto ->
        val (chamadas, midia, dom) = VkInvestigacao.ler(bruto)
        val pagina = webView.url ?: ""
        Thread {
            Investigacao.relatorio = runCatching { VkInvestigacao.executar(this, pagina, chamadas, midia, dom) }
                .getOrElse { e -> "INVESTIGAÇÃO — VK VÍDEO\nFalhou: ${e.javaClass.simpleName}: ${e.message}" }
            runOnUiThread {
                carregando.dismiss()
                startActivity(Intent(this, InvestigacaoActivity::class.java))
            }
        }.start()
    }
}

/** Qconcursos: lê os dados da página (formato turbo-stream) e o vídeo que estiver tocando. */
internal fun MainActivity.investigarQconcursos() {
    val carregando = janelaCarregando("Investigando o Qconcursos…", "Lendo os dados do curso e do vídeo")
    val js = "JSON.stringify({qc:(window.__mpQc||[]).map(function(a){return [a.url,a.texto];})," +
        "midia:(window.__mpMidia||[]).concat((window.__mpAchados||[]).map(function(a){return a.url;}))," +
        "dom:Array.prototype.slice.call(document.querySelectorAll('video,source,iframe,[data-plyr-provider],[data-plyr-embed-id],.plyr')).slice(0,25).map(function(e){" +
        "return e.tagName.toLowerCase()+' src='+(e.currentSrc||e.src||'')+' provider='+(e.getAttribute('data-plyr-provider')||'')+' embed='+(e.getAttribute('data-plyr-embed-id')||'')+' class='+String(e.className||'').slice(0,80);})})"
    webView.evaluateJavascript(js) { bruto ->
        val o = runCatching { JSONObject(JSONTokener(bruto).nextValue() as String) }.getOrElse { JSONObject() }
        val qc = runCatching { o.getJSONArray("qc").let { a -> (0 until a.length()).map { a.getJSONArray(it).let { p -> p.getString(0) to p.getString(1) } } } }.getOrElse { emptyList() }
        val midia = runCatching { o.getJSONArray("midia").let { a -> (0 until a.length()).map { a.getString(it) } } }.getOrElse { emptyList() }
        val dom = runCatching { o.getJSONArray("dom").let { a -> (0 until a.length()).map { a.getString(it) } } }.getOrElse { emptyList() }
        val pagina = webView.url ?: ""
        Thread {
            Investigacao.relatorio = runCatching { QcInvestigacao.executar(this, pagina, qc, midia, dom) }
                .getOrElse { e -> "INVESTIGAÇÃO DO CURSO — QCONCURSOS\nFalhou: ${e.javaClass.simpleName}: ${e.message}" }
            runOnUiThread {
                carregando.dismiss()
                startActivity(Intent(this, InvestigacaoActivity::class.java))
            }
        }.start()
    }
}

/** Reconhece a conta do VK pelo login da aba Site; avisa uma vez quando as playlists passam a aparecer. */
internal fun MainActivity.reconhecerVk(tentativa: Int) {
    val app = applicationContext
    Thread {
        val r = runCatching { Vk.reconhecer(app) }.getOrNull()
        runOnUiThread {
            if (isDestroyed) return@runOnUiThread
            if (r != null) {
                if (r.second) CursoApi.selecionar(this, "vk-${r.first}")
                if (Vk.primeiroAviso(app)) Ui.aviso(this, "VK conectado: suas playlists já aparecem em Playlists")
            } else if (tentativa < 2) {
                // página do VK ainda aberta: tenta de novo (celular lento, login terminando)
                principal.postDelayed({
                    if (!isDestroyed && VkInvestigacao.eh(webView.url ?: "")) reconhecerVk(tentativa + 1)
                }, if (tentativa == 0) 10_000L else 25_000L)
            }
        }
    }.start()
}

/** Reconhece a conta do OK.ru pelo login da aba Site; avisa uma vez quando os álbuns passam a aparecer. */
internal fun MainActivity.reconhecerOk(tentativa: Int, registrar: Boolean) {
    val app = applicationContext
    Thread {
        val r = runCatching { Ok.reconhecer(app, registrar) }.getOrNull()
        runOnUiThread {
            if (isDestroyed) return@runOnUiThread
            if (r != null) {
                if (registrar && r.second) {
                    CursoApi.selecionar(this, Ok.slugDe(r.first))
                    if (Ok.primeiroAviso(app)) Ui.aviso(this, "OK.ru conectado: seus álbuns de vídeo já aparecem em Playlists")
                }
            } else if (tentativa < 2) {
                principal.postDelayed({
                    if (!isDestroyed && Regex("^https://(m\\.)?ok\\.ru/").containsMatchIn(webView.url ?: "")) reconhecerOk(tentativa + 1, registrar)
                }, if (tentativa == 0) 10_000L else 25_000L)
            }
        }
    }.start()
}
