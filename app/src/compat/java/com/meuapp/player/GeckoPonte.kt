package com.meuapp.player

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import org.json.JSONArray
import org.json.JSONObject
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.WebExtension
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Ponte entre o navegador moderno (GeckoView) e o resto do app — só na versão compatível.
 * Uma extensão embutida (assets/mp_gecko) manda, dos sites que o app usa:
 *  - os cookies → guardados no navegador do app (CookieManager), o mesmo que a aba Site antiga usa;
 *  - os pedidos (cabeçalhos de login) → o mesmo tratamento da aba Site antiga (registrarRequisicao);
 *  - o que o espião da página entrega (Direção, Qconcursos).
 * Assim as Playlists funcionam com o login feito no navegador moderno, como sempre funcionaram.
 */
object GeckoPonte : PonteModerna {
    private const val EXT_URI = "resource://android/assets/mp_gecko/"

    private val ui = Handler(Looper.getMainLooper())
    private var iniciada = false
    private var pronta = false
    private val aoFicarPronta = ArrayList<() -> Unit>()
    private var porta: WebExtension.Port? = null
    private var ouvinte: OuvinteModerno? = null
    private var seq = 0
    private val pendentes = HashMap<Int, (String) -> Unit>()
    private var app: Context? = null

    /** Quem recebe os pedidos e as páginas (a tela principal do app). */
    override fun escutar(o: OuvinteModerno) { ouvinte = o }
    override fun pararDeEscutar(o: OuvinteModerno) { if (ouvinte === o) ouvinte = null }

    /** Instala a extensão (uma vez). [depois] roda quando ela estiver pronta (ou em até 4 s). */
    fun iniciar(ctx: Context, runtime: GeckoRuntime, depois: () -> Unit) {
        app = ctx.applicationContext
        if (pronta) { depois(); return }
        aoFicarPronta += depois
        if (iniciada) return
        iniciada = true
        ui.postDelayed({ liberar() }, 4000)   // não deixa a página esperando se algo demorar
        estado("ext_estado", "instalando")
        runCatching {
            // installBuiltIn (e não ensureBuiltIn): instala a versão desta atualização do app sempre,
            // em vez de manter uma versão antiga já instalada
            runtime.webExtensionController.installBuiltIn(EXT_URI).accept({ ext ->
                if (ext == null) estado("ext_estado", "erro: o motor não devolveu a extensão")
                else {
                    ext.setMessageDelegate(mensagens, "meuplayer")
                    estado("ext_estado", "instalada (${ext.metaData.version})")
                }
                ui.post { liberar() }
            }, { e ->
                estado("ext_estado", "erro: ${e?.javaClass?.simpleName}: ${e?.message}".take(160))
                Registro.erro(ctx, "Navegador moderno", "a ponte do login não instalou: ${e?.message}")
                ui.post { liberar() }
            })
        }.onFailure {
            estado("ext_estado", "erro: ${it.javaClass.simpleName}: ${it.message}".take(160))
            Registro.erro(ctx, "Navegador moderno", "a ponte do login não instalou: ${it.message}"); liberar()
        }
    }

    /** Situação da ponte, para a Saúde dos sites. */
    private fun estado(chave: String, valor: String) {
        app?.getSharedPreferences("navegador_moderno", Context.MODE_PRIVATE)?.edit()?.putString(chave, valor)?.apply()
    }
    private var mensagensRecebidas = 0

    private fun liberar() {
        if (pronta) return
        pronta = true
        val l = ArrayList(aoFicarPronta); aoFicarPronta.clear()
        l.forEach { runCatching { it() } }
    }

    /** Avalia [js] (uma expressão) na página aberta; devolve o resultado em JSON, como o navegador antigo. */
    override fun avaliar(js: String, cb: (String) -> Unit) {
        val p = porta
        if (p == null) { cb("null"); return }
        val id = ++seq
        pendentes[id] = cb
        runCatching { p.postMessage(JSONObject().put("tipo", "avaliar").put("id", id).put("js", js)) }
            .onFailure { pendentes.remove(id)?.invoke("null"); return }
        ui.postDelayed({ pendentes.remove(id)?.invoke("null") }, 5000)
    }

    /** Roda [js] na página aberta (sem resultado). */
    override fun executar(js: String) {
        runCatching { porta?.postMessage(JSONObject().put("tipo", "executar").put("js", js)) }
    }

    fun sincronizar() { runCatching { porta?.postMessage(JSONObject().put("tipo", "sincronizar")) } }

    /** Avisos das telas com o navegador moderno. */
    fun mudouEndereco(url: String) {
        val o = ouvinte
        if (o == null) { semOuvinte(); return }
        runCatching { o.endereco(url) }.onFailure { e -> estado("diag_erro", "endereço: ${e.javaClass.simpleName}: ${e.message}".take(120)) }
    }
    fun paginaCarregada(url: String) {
        val o = ouvinte
        if (o == null) semOuvinte()
        else runCatching { o.pagina(url) }.onFailure { e -> estado("diag_erro", "página: ${e.javaClass.simpleName}: ${e.message}".take(120)) }
        sincronizar()
    }
    /** A tela principal não estava escutando (para a Saúde). */
    private fun semOuvinte() {
        val p = app?.getSharedPreferences("navegador_moderno", Context.MODE_PRIVATE) ?: return
        p.edit().putInt("diag_sem_ouvinte", p.getInt("diag_sem_ouvinte", 0) + 1).apply()
    }

    // ---------------------------------------------------------------- mensagens da extensão

    private val mensagens = object : WebExtension.MessageDelegate {
        override fun onConnect(port: WebExtension.Port) {
            porta = port
            app?.getSharedPreferences("navegador_moderno", Context.MODE_PRIVATE)?.edit()
                ?.putLong("ext_conectou_em", System.currentTimeMillis())?.apply()
            port.setDelegate(object : WebExtension.PortDelegate {
                override fun onPortMessage(message: Any, port: WebExtension.Port) {
                    val m = message as? JSONObject ?: return
                    ui.post { runCatching { tratar(m) }.onFailure { e -> app?.let { Registro.erro(it, "Navegador moderno", "ponte: ${e.message}") } } }
                }
                override fun onDisconnect(port: WebExtension.Port) { if (porta === port) porta = null }
            })
        }
    }

    private fun tratar(m: JSONObject) {
        mensagensRecebidas++
        if (mensagensRecebidas == 1 || mensagensRecebidas % 50 == 0)
            app?.getSharedPreferences("navegador_moderno", Context.MODE_PRIVATE)?.edit()?.putInt("ext_msgs", mensagensRecebidas)?.apply()
        when (m.optString("tipo")) {
            "oi" -> {
                val f = m.optJSONArray("falhas")
                estado("ext_falhas", if (f == null || f.length() == 0) "" else (0 until f.length()).joinToString("; ") { f.optString(it) }.take(200))
            }
            "aviso" -> estado("ext_aviso", m.optString("texto").take(160))
            "pedido" -> {
                val o = ouvinte ?: return
                val cab = HashMap<String, String>()
                m.optJSONObject("cab")?.let { c -> c.keys().forEach { k -> cab[k] = c.optString(k) } }
                o.pedido(m.optString("url"), m.optString("metodo", "GET"), m.optBoolean("principal"), cab)
            }
            "cookies" -> guardarCookies(m.optJSONArray("lista") ?: JSONArray(), m.optBoolean("completo"))
            "resultado" -> pendentes.remove(m.optInt("id"))?.invoke(m.optString("valor", "null"))
            "ponte" -> ouvinte?.ponte?.invoke(m.optString("metodo"), m.optString("dados"))
            "espiao" -> app?.getSharedPreferences("navegador_moderno", Context.MODE_PRIVATE)?.edit()
                ?.putBoolean("espiao_ok", m.optBoolean("ok"))?.putString("espiao_site", m.optString("site"))?.apply()
        }
    }

    // ---------------------------------------------------------------- cookies → navegador do app

    /**
     * Cookies de proteção contra robôs (Akamai, Cloudflare, PerimeterX, DataDome, Imperva): não são
     * login — são a "impressão digital" de cada navegador. Os do navegador moderno, usados pelo app
     * (outro navegador), fazem o site recusar os pedidos (ex.: Gran respondendo HTTP 429). Ficam de fora.
     */
    private val ROBO = Regex("^(_abck|bm_sz|ak_bmsc|bm_sv|bm_mi|bm_so|bm_ss|bm_s|bm_lso|sbsd|sbsd_o|__cf_bm|cf_clearance|_cfuvid|" +
        "_px\\d?|_pxhd|_pxvid|_pxff_.*|pxcts|datadome|reese84|incap_ses_.*|visid_incap_.*|nlbi_.*)$", RegexOption.IGNORE_CASE)
    fun ehRobo(nome: String) = ROBO.matches(nome)

    private val formatoData = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US).apply { timeZone = TimeZone.getTimeZone("GMT") }

    private var robosLimpos = 0
    private val limpouRobosSalvo by lazy { app?.getSharedPreferences("navegador_moderno", Context.MODE_PRIVATE)?.getBoolean("robos_limpos", false) ?: false }
    private var limpouRobosAgora = false
    private var limpouRobos: Boolean
        get() = limpouRobosAgora || limpouRobosSalvo
        set(v) { limpouRobosAgora = v }

    private fun guardarCookies(lista: JSONArray, completo: Boolean) {
        val cm = CookieManager.getInstance()
        val sites = HashSet<String>()
        var n = 0
        for (i in 0 until lista.length()) {
            val c = lista.optJSONObject(i) ?: continue
            val nome = c.optString("nome"); if (nome.isEmpty()) continue
            val dominio = c.optString("dominio").trim(); if (dominio.isEmpty()) continue
            val host = dominio.removePrefix(".")
            val caminho = c.optString("caminho", "/").ifBlank { "/" }
            val url = "https://$host$caminho"
            if (ehRobo(nome)) {
                // uma vez: apaga os que versões anteriores já tinham copiado do navegador moderno
                if (!limpouRobos) runCatching {
                    cm.setCookie(url, "$nome=; Path=$caminho" + (if (!c.optBoolean("soHost")) "; Domain=$dominio" else "") +
                        "; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT" + (if (c.optBoolean("seguro")) "; Secure" else ""))
                    robosLimpos++
                }
                continue
            }
            val sb = StringBuilder("$nome=${c.optString("valor")}; Path=$caminho")
            if (!c.optBoolean("soHost")) sb.append("; Domain=$dominio")
            if (c.optBoolean("removido")) sb.append("; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT")
            else if (!c.optBoolean("sessao") && c.optDouble("expira", 0.0) > 0)
                sb.append("; Expires=").append(formatoData.format(Date((c.optDouble("expira") * 1000).toLong())))
            if (c.optBoolean("seguro")) sb.append("; Secure")
            if (c.optBoolean("soHttp")) sb.append("; HttpOnly")
            when (c.optString("mesmoSite")) {
                "no_restriction" -> if (c.optBoolean("seguro")) sb.append("; SameSite=None")
                "lax" -> sb.append("; SameSite=Lax")
                "strict" -> sb.append("; SameSite=Strict")
            }
            runCatching { cm.setCookie(url, sb.toString()); n++; sites += base(host) }
        }
        if (!limpouRobos && completo) {
            limpouRobos = true
            app?.getSharedPreferences("navegador_moderno", Context.MODE_PRIVATE)?.edit()?.putBoolean("robos_limpos", true)
                ?.putInt("robos_limpos_n", robosLimpos)?.apply()
        }
        runCatching { cm.flush() }
        if (n > 0) app?.getSharedPreferences("navegador_moderno", Context.MODE_PRIVATE)?.edit()?.apply {
            putLong("sinc_em", System.currentTimeMillis())
            if (completo) putString("sinc_sites", sites.sorted().joinToString(", ")).putInt("sinc_n", n)
        }?.apply()
    }

    private fun base(host: String) = host.split('.').takeLast(if (host.endsWith(".com.br")) 3 else 2).joinToString(".")
}
