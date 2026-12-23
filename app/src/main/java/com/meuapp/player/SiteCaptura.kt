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

/** Guarda o curso aberto e o login que o site usa (para as playlists). */
internal fun MainActivity.guardarAcesso(
    url: String?,
    // onde ler a página: o navegador do celular (padrão) ou o navegador moderno (versão compatível)
    avaliar: (String, (String) -> Unit) -> Unit = { js, cb -> webView.evaluateJavascript(js) { cb(it ?: "null") } }
) {
    Regex("(cj|vestibulares)\\.estrategia\\.com/ldi/([^/?#]+)").find(url ?: "")?.groupValues?.let { g ->
        val slug = g[2]
        if (g[1] == "vestibulares") CursoApi.marcarVest(this, slug)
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
    // VK Vídeo: login da página (para as listas de gravação nas Playlists)
    if (VkInvestigacao.eh(url ?: "")) {
        val u = url ?: ""
        CursoApi.salvarCabecalhos(this, emptyMap(), SiteOpcoes.uaCelular(this))
        avaliar("JSON.stringify(window.__mpVkTok||{})") { bruto ->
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
        avaliar("(function(){var h=document.documentElement.innerHTML;" +
            "var m=h.match(/data-user-id=\"(\\d{5,})\"/)||h.match(/currentUserId(?:&quot;|\")\\s*:\\s*(?:&quot;|\")(\\d{5,})/)||h.match(/\\/profile\\/(\\d{5,})\\?st\\.cmd=userPage/);" +
            "return m?m[1]:'';})()") { bruto ->
            val uid = runCatching { JSONTokener(bruto).nextValue() as? String }.getOrNull().orEmpty()
            if (uid.isNotBlank()) {
                Ok.guardarUsuario(this, uid)
                val slug = Ok.slugDe(uid)
                val novo = CursoApi.cursos(this).none { it.first == slug }
                // aparece nas Playlists só quando a pessoa usa a parte de vídeos do site
                if (novo && !u.contains("/video")) return@avaliar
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
        avaliar(js) { bruto ->
            runCatching {
                val a = JSONArray(JSONTokener(bruto).nextValue() as String)
                for (i in 0 until a.length()) a.optJSONObject(i)?.let { o ->
                    CursoApi.anotarResposta(this, o.optString("url"), o.optString("id"), o.optString("trecho"))
                }
            }
        }
    }
    avaliar("JSON.stringify({cj:window.__mpCab||{},ec:window.__mpCabEc||{}})") { bruto ->
        runCatching {
            val o = JSONObject(JSONTokener(bruto).nextValue() as String)
            val cabEst = if ((url ?: "").contains("vestibulares.estrategia.com")) "cab_vest" else "cab"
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
        // o login de cada site do Estratégia (Carreiras Jurídicas / Vestibulares) fica separado
        val chave = if (origemPagina.contains("vestibulares.estrategia.com")) "cab_vest" else "cab"
        if (agora - ultimoCab > 15_000 || chave != ultimaChaveCab) {
            ultimoCab = agora; ultimaChaveCab = chave
            runCatching { CursoApi.salvarCabecalhos(this, HashMap(request.requestHeaders), null, chave) }
        }
    }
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
    com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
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
    com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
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
            setBackgroundTint(App.brilho.superficieSolida)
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
    val carregando = janelaCarregando("Investigando o curso…", "Lendo o índice e os dados que o site carregou")
    webView.evaluateJavascript("JSON.stringify({api:(window.__mpApi||[]).map(function(a){return [a.url,a.texto];})," +
        "todas:(window.__mpTodas||[]).map(function(a){return [a.url,a.tamanho,a.texto];}),cab:Object.keys(window.__mpCab||{})})") { bruto ->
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
        Thread {
            runCatching { Investigacao.executarCurso(api, caminhos, pagina, todas, cab) }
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
                    if (!isDestroyed && VkInvestigacao.eh(paginaAtual())) reconhecerVk(tentativa + 1)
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
                    if (!isDestroyed && Regex("^https://(m\\.)?ok\\.ru/").containsMatchIn(paginaAtual())) reconhecerOk(tentativa + 1, registrar)
                }, if (tentativa == 0) 10_000L else 25_000L)
            }
        }
    }.start()
}


/** Endereço da página aberta na aba Site (no navegador moderno, quando ele está no lugar). */
internal fun MainActivity.paginaAtual(): String = motorModerno?.url?.takeIf { it.isNotBlank() } ?: webView.url.orEmpty()

/** Pedido visto pelo navegador moderno, no formato do navegador do celular (mesmo tratamento). */
internal class PedidoModerno(
    private val endereco: String, private val metodo: String, private val principal: Boolean, private val cab: Map<String, String>
) : WebResourceRequest {
    private val uri = Uri.parse(endereco)
    override fun getUrl(): Uri = uri
    override fun isForMainFrame() = principal
    override fun isRedirect() = false
    override fun hasGesture() = false
    override fun getMethod() = metodo
    override fun getRequestHeaders(): Map<String, String> = cab
}

/**
 * Versão compatível: o login feito no navegador moderno vale para o app todo. A ponte entrega os
 * pedidos e as páginas dos sites do app; aqui eles têm o MESMO tratamento da aba Site antiga.
 */
internal fun MainActivity.escutarNavegadorModerno(): OuvinteModerno? {
    val ponte = NavegadorModerno.ponte ?: return null
    if (!NavegadorModerno.disponivel(this)) return null
    val avaliar: (String, (String) -> Unit) -> Unit = { js, cb -> ponte.avaliar(js, cb) }
    val verificadoEm = HashMap<String, Long>()
    val avisados = HashSet<String>()
    val chave = NavegadorModerno::semDetalhes

    /** Confere se a página registrou um curso; [resposta] = aviso pedido pelo botão do menu. */
    fun conferir(u: String, antes: Set<String>, desde: Long, resposta: Boolean) {
        if (isDestroyed) return
        val topo = CursoApi.cursos(this).firstOrNull()
        val reconhecido = topo != null && CursoApi.quandoUsado(this, topo.first) >= desde
        val nome = topo?.second?.takeIf { it.isNotBlank() && it != topo.first }
        if (reconhecido && topo!!.first !in antes && avisados.add(topo.first))
            Ui.aviso(this, if (nome != null) "Curso adicionado às Playlists: $nome" else "Curso adicionado às Playlists")
        else if (resposta) Ui.aviso(this, when {
            reconhecido -> "Já está nas Playlists" + (nome?.let { ": $it" } ?: "")
            else -> "Esta página não foi reconhecida como curso: ${NavegadorModerno.resumo(u)}"
        })
    }

    /** Lê o login e o curso da página aberta (como a aba Site antiga). */
    fun ler(u: String, resposta: Boolean) {
        val agora = System.currentTimeMillis()
        NavegadorModerno.contar(this, "diag_conferencias")
        val antes = CursoApi.cursos(this).map { it.first }.toSet()
        runCatching { guardarAcesso(u, avaliar) }.onFailure { e ->
            NavegadorModerno.diag(this, "diag_erro", "${e.javaClass.simpleName}: ${e.message}".take(120))
        }
        // o que ESTA página registrou (lido na hora: outra conferência pode registrar outro curso logo depois)
        val topo = CursoApi.cursos(this).firstOrNull()
        val desta = topo?.takeIf { CursoApi.quandoUsado(this, it.first) >= agora }?.first
        NavegadorModerno.anotarPagina(this, u, desta)
        // parte da leitura volta depois (VK, OK.ru): confere em seguida e de novo um pouco depois
        principal.postDelayed({ conferir(u, antes, agora, resposta) }, if (resposta) 2_500 else 1_500)
        if (!resposta) principal.postDelayed({ conferir(u, antes, agora, false) }, 6_000)
    }

    /**
     * Conferência automática, só se a mesma página continua aberta. Compara sem o que vem depois do
     * "?" e do "#": as páginas de aula mudam isso o tempo todo (posição do vídeo, marcadores).
     */
    fun verificar(u: String) {
        if (isDestroyed) return
        val atual = NavegadorModerno.ultimaPagina
        if (chave(atual) != chave(u)) { NavegadorModerno.contar(this, "diag_canceladas"); return }
        val agora = System.currentTimeMillis()
        if (agora - (verificadoEm[chave(u)] ?: 0L) < 2_500) return
        verificadoEm[chave(u)] = agora
        ler(atual, resposta = false)
    }

    // botão "Adicionar este curso às Playlists" do menu do navegador moderno
    conferirCursoAgora = {
        val u = motorModerno?.url?.takeIf { it.startsWith("http") } ?: NavegadorModerno.ultimaPagina
        if (u.isBlank()) Ui.aviso(this, "Abra a página de uma aula primeiro")
        else { NavegadorModerno.ultimaPagina = u; ler(u, resposta = true) }
    }

    val o = OuvinteModerno(
        pedido = { u, metodo, principal, cab -> runCatching { registrarRequisicao(PedidoModerno(u, metodo, principal, cab)) } },
        ponte = { metodo, dados ->
            runCatching {
                when (metodo) {
                    "direcaoPedido" -> Ponte().direcaoPedido(dados)
                    "materiaisQc" -> Ponte().materiaisQc(dados)
                }
            }
        },
        // o endereço mudou — inclusive sem recarregar a página (sites como o Gran trocam de tela assim)
        endereco = { u ->
            NavegadorModerno.ultimaPagina = u
            NavegadorModerno.contar(this, "diag_trocas")
            NavegadorModerno.diag(this, "diag_ultima", NavegadorModerno.resumo(u))
            runCatching { URL(u).let { origemPagina = "${it.protocol}://${it.host}" } }
            listOf(1_500L, 6_000L).forEach { t -> principal.postDelayed({ verificar(u) }, t) }
        },
        // a página terminou de carregar: como a aba Site antiga, lê aos 4, 10 e 25 s
        pagina = { u ->
            NavegadorModerno.contar(this, "diag_carregadas")
            listOf(4_000L, 10_000L, 25_000L).forEach { t -> principal.postDelayed({ verificar(u) }, t) }
            if (u.contains("qconcursos.com", true)) principal.postDelayed({ ponte.executar(JS_MATERIAIS_QC) }, 1500)
        }
    )
    ponte.escutar(o)
    return o
}
