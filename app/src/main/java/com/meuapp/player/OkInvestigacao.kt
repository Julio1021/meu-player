package com.meuapp.player

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Investigação do OK.ru (Odnoklassniki), para o app montar as listas, tocar os vídeos e
 * enviar ao OK como faz com o VK. Junta:
 *  - os pedidos que a página fez (capturados pelo espiao.js, já sem códigos de acesso);
 *  - os pedidos vistos pelo app (inclusive o envio de arquivo, que a página não mostra);
 *  - o que está na tela: dados do player (data-options) e os links de vídeos e listas.
 * Nada de token, assinatura ou sessão no relatório: tudo sai mascarado (•••).
 */
object OkInvestigacao {
    fun eh(url: String) = Regex("""(^|\.)(ok\.ru|odnoklassniki\.ru)$""", RegexOption.IGNORE_CASE)
        .containsMatchIn(url.substringAfter("://").substringBefore('/').substringBefore(':'))

    /** JS: pedidos guardados + dados do player e links da página. */
    const val JS = """JSON.stringify((function(){
  function lim(t,n){t=String(t==null?'':t);return t.length>n?t.slice(0,n)+'…':t;}
  var opts=Array.prototype.slice.call(document.querySelectorAll('[data-options],[data-module]')).slice(0,40).map(function(e){
    return {tag:e.tagName.toLowerCase(),mod:e.getAttribute('data-module')||'',op:lim(e.getAttribute('data-options')||'',20000),cls:lim(e.className,80)};
  }).filter(function(o){return o.op||/video|movie|player|upload/i.test(o.mod);});
  var links=Array.prototype.slice.call(document.querySelectorAll('a[href]')).map(function(a){return a.getAttribute('href');})
    .filter(function(h){return /\/video\/|\/videoembed\/|\/live\/|\/movie|\/album|\/c\d+/i.test(h||'');});
  var vistos={},un=[];links.forEach(function(h){if(!vistos[h]){vistos[h]=1;un.push(h);}});
  var cards=[],vc={};Array.prototype.slice.call(document.querySelectorAll('a[href*="/video/"]')).forEach(function(a){
    var h=a.getAttribute('href')||'';var m=h.match(/\/video\/(\d{6,})/);if(!m||vc[m[1]]||cards.length>=25)return;vc[m[1]]=1;
    var c=a.closest('[data-id],[data-movie-id],[class*="card"],[class*="item"],li')||a;
    var at=Array.prototype.slice.call(c.attributes||[]).filter(function(x){return /^data-|^class$/.test(x.name);}).map(function(x){return x.name+'='+lim(x.value,90);}).join(' | ');
    cards.push({id:m[1],txt:lim(String(c.innerText||a.innerText||'').replace(/\s+/g,' ').trim(),140),attrs:lim(at,500),tag:c.tagName.toLowerCase(),
      dentroLista:!!a.closest('[data-module*="Album"],[class*="album"],[id*="album"],[data-l*="album"]')});});
  var pag=Array.prototype.slice.call(document.querySelectorAll('[data-module*="Pag"],[data-module*="Loader"],[data-module*="Scroll"],[class*="loader"],[data-loader-url],[data-next-url],[data-url]')).slice(0,12).map(function(e){
    return e.tagName.toLowerCase()+' mod='+(e.getAttribute('data-module')||'')+' '+Array.prototype.slice.call(e.attributes).filter(function(x){return /^data-/.test(x.name);}).map(function(x){return x.name+'='+lim(x.value,140);}).join(' | ');});
  var inputs=Array.prototype.slice.call(document.querySelectorAll('input[type=file],form[action]')).slice(0,10).map(function(e){
    return e.tagName.toLowerCase()+' '+(e.getAttribute('action')||'')+' '+(e.getAttribute('accept')||'')+' name='+(e.getAttribute('name')||'');});
  return {ok:(window.__mpOk||[]),opts:opts,links:un.slice(0,300),total:un.length,inputs:inputs,titulo:document.title,cards:cards,pag:pag};
})())"""

    private val SEGREDO = Regex("""((?:^|[?&])(?:[a-z._]*token|tkn|gwt[a-z]*|hash|sig|signature|sid|session[a-z_]*|secret|csrf|st\._aid|fsig|auth[a-z_]*)=)[^&"'\s]*""", RegexOption.IGNORE_CASE)
    private val SEGREDO_JSON = Regex(""""([a-zA-Z_]*[tT]oken|tkn|gwtHash|hash|sig|signature|sid|sessionKey|session_key|secret|csrf|fsig|authToken)"\s*:\s*"[^"]*"""")
    /** Segunda barreira: mesmo que algo escape do espiao.js, nada de código de acesso no relatório. */
    private fun limpo(t: String) = SEGREDO_JSON.replace(SEGREDO.replace(t, "$1•••")) { "\"${it.groupValues[1]}\":\"•••\"" }
        .replace(Regex("""[A-Za-z0-9_\-]{48,}"""), "•••")
    private fun curto(t: String, n: Int) = if (t.length > n) t.take(n) + "…" else t

    private fun esboco(no: Any?, sb: StringBuilder, recuo: String, prof: Int, limite: IntArray) {
        if (limite[0] <= 0) return
        fun l(t: String) { if (limite[0]-- > 0) sb.append(recuo).append(t).append('\n') }
        when (no) {
            is JSONObject -> {
                if (prof > 8) { l("{…}"); return }
                no.keys().forEach { k ->
                    when (val v = no.opt(k)) {
                        is JSONObject -> { l("$k: {${v.length()} chaves}"); esboco(v, sb, "$recuo  ", prof + 1, limite) }
                        is JSONArray -> { l("$k: [${v.length()} itens]"); if (v.length() > 0) esboco(v.opt(0), sb, "$recuo    ", prof + 1, limite) }
                        is String -> {
                            // metadados do player vêm como JSON dentro de texto: abre também
                            val dentro = v.trim().takeIf { it.startsWith("{") }?.let { runCatching { JSONObject(it) }.getOrNull() }
                            if (dentro != null) { l("$k: (JSON em texto) {${dentro.length()} chaves}"); esboco(dentro, sb, "$recuo  ", prof + 1, limite) }
                            else l("$k = \"${curto(limpo(v), 130)}\"")
                        }
                        null, JSONObject.NULL -> l("$k = null")
                        else -> l("$k = $v")
                    }
                }
            }
            is JSONArray -> { l("[${no.length()} itens]"); if (no.length() > 0) esboco(no.opt(0), sb, "$recuo  ", prof + 1, limite) }
            else -> l(curto(limpo(no.toString()), 130))
        }
    }

    private fun caminho(u: String) = runCatching { java.net.URL(u).let { it.host + it.path } }.getOrDefault(u.substringBefore('?'))
    private fun chavesQuery(u: String) = u.substringAfter('?', "").split('&').mapNotNull { it.substringBefore('=').takeIf { k -> k.isNotBlank() } }.distinct()

    fun executar(pagina: String, bruto: String?, nativos: List<String>): String {
        val sb = StringBuilder()
        fun l(s: String = "") { sb.append(s).append('\n') }
        l("INVESTIGAÇÃO — OK.RU · Meu Player")
        l(SimpleDateFormat("dd/MM/yyyy HH:mm", Locale("pt", "BR")).format(Date()))
        l("Página: ${curto(limpo(pagina), 200)}")
        val o = runCatching { JSONObject(JSONTokener(bruto).nextValue() as String) }.getOrElse { JSONObject() }
        l("Título: ${o.optString("titulo").take(120)}")
        l()

        l("═══ 1. DADOS DO PLAYER NA PÁGINA (data-options) ═══")
        val opts = o.optJSONArray("opts") ?: JSONArray()
        if (opts.length() == 0) l("(nenhum — abra um vídeo e rode de novo)")
        var mostrados = 0
        for (i in 0 until opts.length()) {
            val e = opts.optJSONObject(i) ?: continue
            val op = e.optString("op")
            val js = op.trim().takeIf { it.startsWith("{") }?.let { runCatching { JSONObject(it) }.getOrNull() }
            if (js == null && op.isBlank()) { l("• <${e.optString("tag")}> módulo=${e.optString("mod")}"); continue }
            if (mostrados >= 6) continue
            mostrados++
            l("• <${e.optString("tag")}> módulo=${e.optString("mod")} classe=${e.optString("cls").take(50)}")
            if (js != null) esboco(js, sb, "    ", 0, intArrayOf(140)) else l("    ${curto(limpo(op), 300)}")
        }
        l()

        l("═══ 2. LINKS DE VÍDEOS E LISTAS NA PÁGINA (${o.optInt("total")}) ═══")
        val links = o.optJSONArray("links") ?: JSONArray()
        val grupos = LinkedHashMap<String, MutableList<String>>()
        for (i in 0 until links.length()) {
            val h = links.optString(i)
            val modelo = h.substringBefore('?').replace(Regex("\\d{4,}"), "{n}")
            grupos.getOrPut(modelo) { mutableListOf() } += h
        }
        grupos.entries.sortedByDescending { it.value.size }.take(25).forEach { (m, hs) ->
            l("${hs.size}× $m   ex.: ${curto(limpo(hs.first()), 120)}")
        }
        l()

        l("═══ 2b. CARTÕES DE VÍDEO (como a lista mostra cada vídeo) ═══")
        val cards = o.optJSONArray("cards") ?: JSONArray()
        if (cards.length() == 0) l("(nenhum)")
        for (i in 0 until cards.length()) cards.optJSONObject(i)?.let { c ->
            l("• ${c.optString("id")} <${c.optString("tag")}>${if (c.optBoolean("dentroLista")) " [na lista]" else ""} · ${curto(limpo(c.optString("txt")), 140)}")
            if (i < 6) l("    ${curto(limpo(c.optString("attrs")), 500)}")
        }
        l()
        l("═══ 2c. CARREGAR MAIS / PÁGINAS ═══")
        val pag = o.optJSONArray("pag") ?: JSONArray()
        if (pag.length() == 0) l("(nenhum)")
        for (i in 0 until pag.length()) l("• ${curto(limpo(pag.optString(i)), 300)}")
        l()

        l("═══ 3. PEDIDOS DA PÁGINA AO OK.RU (fetch/XHR) ═══")
        val ok = o.optJSONArray("ok") ?: JSONArray()
        if (ok.length() == 0) l("(nenhum)")
        val porCaminho = LinkedHashMap<String, MutableList<JSONObject>>()
        for (i in 0 until ok.length()) ok.optJSONObject(i)?.let { c ->
            porCaminho.getOrPut(c.optString("metodo") + " " + caminho(c.optString("url")).replace(Regex("\\d{6,}"), "{n}")) { mutableListOf() } += c
        }
        porCaminho.forEach { (k, cs) ->
            val c = cs.last()
            l("── ${cs.size}× $k → HTTP ${c.optInt("status")} · ${c.optInt("tamanho") / 1024} KB")
            chavesQuery(c.optString("url")).takeIf { it.isNotEmpty() }?.let { l("   query: ${it.joinToString(", ").take(300)}") }
            c.optString("cab").takeIf { it.isNotBlank() }?.let { l("   cabeçalhos: ${curto(it, 300)}") }
            c.optString("corpo").takeIf { it.isNotBlank() }?.let { l("   corpo: ${curto(limpo(it), 400)}") }
            val t = c.optString("texto").trim()
            val raiz = runCatching { JSONTokener(t).nextValue() }.getOrNull()
            if (raiz is JSONObject || raiz is JSONArray) esboco(raiz, sb, "   ", 0, intArrayOf(40))
            else if (t.isNotBlank()) l("   resposta: ${curto(limpo(t.replace(Regex("\\s+"), " ")), 500)}")
        }
        l()

        l("═══ 4. PEDIDOS VISTOS PELO APP (inclui o envio de arquivo) ═══")
        if (nativos.isEmpty()) l("(nenhum)")
        nativos.distinct().takeLast(90).forEach { l("• ${curto(limpo(it), 260)}") }
        l()

        l("═══ 5. CAMPOS DE ENVIO NA PÁGINA ═══")
        val ins = o.optJSONArray("inputs") ?: JSONArray()
        if (ins.length() == 0) l("(nenhum)")
        for (i in 0 until ins.length()) l("• ${curto(limpo(ins.optString(i)), 200)}")
        return sb.toString()
    }
}
