package com.meuapp.player

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Investigação do Focus Concursos (focusconcursos.com.br): a página do curso carrega um JSON
 * grande (/api/concursos/courses/{id}) com módulos e aulas. Aqui o app pede esse JSON inteiro
 * pela própria página (com o login dela), procura a aula aberta e tudo que pareça vídeo
 * (Vimeo, Panda, YouTube, .m3u8, .mp4…), e lista os iframes/vídeos da página.
 * Nada de código de acesso no relatório: tokens e assinaturas saem mascarados.
 */
object FocusInvestigacao {
    fun eh(url: String) = url.contains("focusconcursos.com.br", true) || url.contains("grupofocus.com.br", true)

    /** Começa a leitura (assíncrona); o resultado fica em window.__mpFocus (pronto=true). */
    const val JS_INICIAR = """(function(){
  var p=location.pathname, m=p.match(/meus-cursos\/([0-9a-f]{24})/), a=p.match(/aula\/([0-9a-f]{24})/);
  window.__mpFocus={pronto:false};
  function pegar(u){return fetch(u,{credentials:'include',headers:{'Accept':'application/json'}}).then(function(r){return r.text().then(function(t){return {u:u,s:r.status,t:t};});}).catch(function(e){return {u:u,s:0,t:String(e)};});}
  if(!m){window.__mpFocus={pronto:true,erro:'Abra a página de um curso (Meus cursos › curso) ou de uma aula.'};return;}
  var c=m[1], l=a?a[1]:null, pedidos=[pegar('/api/concursos/courses/'+c)];
  if(l){pedidos.push(pegar('/api/concursos/courses/'+c+'/lessons/'+l));pedidos.push(pegar('/api/concursos/lessons/'+l));pedidos.push(pegar('/api/concursos/courses/'+c+'/lessons/'+l+'/video'));}
  Promise.all(pedidos).then(function(rs){
    var re=/vimeo|panda|youtu|m3u8|\.mp4|bunny|mediadelivery|cloudfront|jwplayer|jwpcdn|wistia|vdocipher|player|video|stream|smartplayer|spalla|cdn/i;
    var dom=Array.prototype.slice.call(document.querySelectorAll('video,source,iframe,[data-video-id],[data-src]')).slice(0,30).map(function(e){
      return e.tagName.toLowerCase()+' src='+String(e.currentSrc||e.src||e.getAttribute('data-src')||'').slice(0,240)+' id='+String(e.id||e.getAttribute('data-video-id')||'').slice(0,60)+' class='+String(e.className||'').slice(0,60);});
    var rec=(performance.getEntriesByType('resource')||[]).map(function(e){return e.name;}).filter(function(n){return re.test(n)&&!/\.(js|css|woff2?|png|jpe?g|svg|webp|gif)(\?|$)/i.test(n);}).slice(-60);
    window.__mpFocus={pronto:true,curso:c,aula:l,respostas:rs,dom:dom,recursos:rec.concat((window.__mpMidia||[]).slice(-30))};
  });
})();"""

    const val JS_LER = "JSON.stringify(window.__mpFocus||{pronto:false})"

    private val SEGREDO_CHAVE = Regex("token|secret|signature|password|senha|hash|key|auth|cookie|session", RegexOption.IGNORE_CASE)
    private val VIDEO = Regex("vimeo|panda|youtu|m3u8|\\.mp4|bunny|mediadelivery|cloudfront|jwplayer|jwpcdn|wistia|vdocipher|smartplayer|spalla|embed|player", RegexOption.IGNORE_CASE)
    private val CHAVE_VIDEO = Regex("video|vimeo|panda|youtube|embed|player|stream|url|src|media|file|hls", RegexOption.IGNORE_CASE)

    private fun curto(t: String, n: Int) = if (t.length > n) t.take(n) + "…" else t
    /** Endereço sem a parte de assinatura (?…) e sem tokens no caminho. */
    private fun limpo(v: String): String {
        val s = if (v.startsWith("http")) v.substringBefore('?') + (if (v.contains('?')) "?•••" else "") else v
        return s.replace(Regex("eyJ[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_.-]+"), "•••jwt•••")
    }

    private fun esboco(no: Any?, sb: StringBuilder, recuo: String, prof: Int, limite: IntArray) {
        if (limite[0] <= 0) return
        fun l(t: String) { if (limite[0]-- > 0) sb.append(recuo).append(t).append('\n') }
        when (no) {
            is JSONObject -> {
                if (prof > 10) { l("{…}"); return }
                no.keys().forEach { k ->
                    when (val v = no.opt(k)) {
                        is JSONObject -> { l("$k: {${v.length()} chaves}"); esboco(v, sb, "$recuo  ", prof + 1, limite) }
                        is JSONArray -> {
                            l("$k: [${v.length()} itens]")
                            if (v.length() > 0) {
                                val p = v.opt(0)
                                if (p is JSONObject || p is JSONArray) { sb.append(recuo).append("  [0]:\n"); esboco(p, sb, "$recuo    ", prof + 1, limite) }
                                else l("  ex.: ${curto(limpo(p.toString()), 90)}")
                            }
                        }
                        is String -> l("$k = \"${if (SEGREDO_CHAVE.containsMatchIn(k) && v.length > 12) "•••" else curto(limpo(v), 110)}\"")
                        null, JSONObject.NULL -> l("$k = null")
                        else -> l("$k = $v")
                    }
                }
            }
            is JSONArray -> { l("[${no.length()} itens]"); if (no.length() > 0) esboco(no.opt(0), sb, "$recuo  ", prof + 1, limite) }
            else -> l(curto(limpo(no.toString()), 110))
        }
    }

    /** Objeto que tem o id [alvo] (em _id/id/lesson_id…), com o caminho até ele. */
    private fun achar(no: Any?, alvo: String, cam: String, r: MutableList<Pair<String, JSONObject>>) {
        if (r.size >= 4) return
        when (no) {
            is JSONObject -> {
                if (no.keys().asSequence().any { k -> no.opt(k) == alvo && k.contains("id", true) }) r += cam.ifEmpty { "(raiz)" } to no
                no.keys().forEach { k -> achar(no.opt(k), alvo, "$cam.$k", r) }
            }
            is JSONArray -> for (i in 0 until no.length()) achar(no.opt(i), alvo, "$cam[$i]", r)
        }
    }

    /** Valores que parecem vídeo (pelo conteúdo ou pelo nome da chave). */
    private fun pistas(no: Any?, cam: String, r: LinkedHashMap<String, String>) {
        if (r.size >= 60) return
        when (no) {
            is JSONObject -> no.keys().forEach { k ->
                val v = no.opt(k)
                if (v is String && v.isNotBlank() && (VIDEO.containsMatchIn(v) || (CHAVE_VIDEO.containsMatchIn(k) && v.length in 4..400))) {
                    val modelo = "$cam.$k".replace(Regex("\\[\\d+]"), "[]")
                    if (modelo !in r) r[modelo] = if (SEGREDO_CHAVE.containsMatchIn(k) && v.length > 12) "•••" else curto(limpo(v), 160)
                } else pistas(v, "$cam.$k", r)
            }
            is JSONArray -> for (i in 0 until no.length()) pistas(no.opt(i), "$cam[$i]", r)
        }
    }

    /** Listas de objetos com título (prováveis módulos/aulas): caminho-modelo, quantos e exemplo. */
    private fun listas(no: Any?, cam: String, r: LinkedHashMap<String, String>) {
        when (no) {
            is JSONObject -> no.keys().forEach { k -> listas(no.opt(k), "$cam.$k", r) }
            is JSONArray -> {
                val p = no.optJSONObject(0)
                val t = p?.let { o -> listOf("name", "title", "titulo", "nome").firstNotNullOfOrNull { o.optString(it).takeIf { s -> s.isNotBlank() } } }
                val modelo = cam.replace(Regex("\\[\\d+]"), "[]")
                if (t != null && modelo !in r) r[modelo] = "${no.length()} itens · ex.: \"${curto(t, 70)}\" · chaves: ${p.keys().asSequence().take(18).joinToString()}"
                for (i in 0 until no.length()) listas(no.opt(i), "$cam[$i]", r)
            }
        }
    }

    fun executar(pagina: String, bruto: String?, panda: List<String> = emptyList()): String {
        val sb = StringBuilder()
        fun l(s: String = "") { sb.append(s).append('\n') }
        l("INVESTIGAÇÃO — FOCUS CONCURSOS · Meu Player")
        l(SimpleDateFormat("dd/MM/yyyy HH:mm", Locale("pt", "BR")).format(Date()))
        l("Página: ${curto(pagina, 200)}")
        val o = runCatching { JSONObject(JSONTokener(bruto).nextValue() as String) }.getOrElse { JSONObject() }
        o.optString("erro").takeIf { it.isNotBlank() }?.let { l(); l("❌ $it"); return sb.toString() }
        if (!o.optBoolean("pronto")) { l(); l("❌ A página não respondeu a tempo. Espere ela carregar e rode de novo."); return sb.toString() }
        val aula = o.optString("aula").takeIf { it.isNotBlank() && it != "null" }
        l("Curso: ${o.optString("curso")} · Aula aberta: ${aula ?: "(nenhuma — abra uma aula para ver o vídeo)"}")
        l()

        val rs = o.optJSONArray("respostas") ?: JSONArray()
        var curso: Any? = null
        for (i in 0 until rs.length()) {
            val r = rs.optJSONObject(i) ?: continue
            val t = r.optString("t")
            l("── ${r.optString("u").replace(Regex("[0-9a-f]{24}"), "{id}")} → HTTP ${r.optInt("s")} · ${t.length / 1024} KB")
            val raiz = runCatching { JSONTokener(t).nextValue() }.getOrNull()
            if (i == 0) curso = raiz
            else if (r.optInt("s") in 200..299 && (raiz is JSONObject || raiz is JSONArray)) esboco(raiz, sb, "  ", 0, intArrayOf(120))
            else if (i > 0) l("  ${curto(t.replace(Regex("\\s+"), " "), 160)}")
        }
        l()

        if (curso == null) { l("❌ Não consegui ler o JSON do curso."); return sb.toString() }

        l("═══ 1. MÓDULOS E AULAS (listas com título) ═══")
        val ls = LinkedHashMap<String, String>(); listas(curso, "", ls)
        ls.entries.take(40).forEach { (k, v) -> l("$k  →  $v") }
        l()

        l("═══ 2. A AULA ABERTA DENTRO DO CURSO ═══")
        if (aula == null) l("(nenhuma aula aberta)") else {
            val ach = mutableListOf<Pair<String, JSONObject>>(); achar(curso, aula, "", ach)
            if (ach.isEmpty()) l("❌ O id da aula não aparece no JSON do curso (o vídeo deve vir de outro pedido).")
            ach.forEach { (cam, obj) ->
                l("Em $cam:"); esboco(obj, sb, "  ", 0, intArrayOf(160))
                obj.optJSONArray("providers")?.let { pv -> for (k in 0 until pv.length()) pv.optJSONObject(k)?.let { o ->
                    l("  provider[$k]: " + o.keys().asSequence().filter { it != "updated_at" && it != "created_at" }.joinToString(" · ") { "$it=${curto(limpo(o.optString(it)), 120)}" })
                } }
                l()
            }
        }
        l()

        l("═══ 3. VALORES QUE PARECEM VÍDEO (no curso) ═══")
        val pv = LinkedHashMap<String, String>(); pistas(curso, "", pv)
        if (pv.isEmpty()) l("(nenhum)") else pv.forEach { (k, v) -> l("$k = $v") }
        l()

        l("═══ 4. PLAYER NA PÁGINA (iframes, <video>) ═══")
        val dom = o.optJSONArray("dom") ?: JSONArray()
        if (dom.length() == 0) l("(nenhum — abra uma aula e deixe o vídeo começar)")
        for (i in 0 until dom.length()) l("• ${limpo(dom.optString(i))}")
        l()
        l("═══ 5. ENDEREÇOS DE VÍDEO/PLAYER QUE A PÁGINA CARREGOU ═══")
        val rec = o.optJSONArray("recursos") ?: JSONArray()
        val vistos = LinkedHashSet<String>()
        for (i in 0 until rec.length()) vistos += limpo(rec.optString(i))
        if (vistos.isEmpty()) l("(nenhum)") else vistos.forEach { l("• ${curto(it, 200)}") }
        l()

        l("═══ 5b. PEDIDOS DO PLAYER DO PANDA (chave, listas, config) ═══")
        if (panda.isEmpty()) l("(nenhum — dê play na aula e espere uns segundos)")
        panda.distinct().forEach { l("• ${curto(it, 260)}") }
        l()

        l("═══ 6. ESTRUTURA DO CURSO ═══")
        esboco(curso, sb, "", 0, intArrayOf(350))
        return sb.toString()
    }
}
