package com.meuapp.player

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Build
import android.view.View

/** Navegador moderno embutido numa tela (aba Site ou tela própria). Implementado só na versão compatível. */
interface MotorModerno {
    val view: View
    val url: String
    fun abrir(url: String)
    /** Volta uma página (ou sai da tela cheia). false = não havia para onde voltar. */
    fun voltar(): Boolean
    fun fechar()
}

/** O que o motor avisa a quem o mostra. */
class OuvinteMotor(
    val rolou: (Int) -> Unit = {},
    val telaCheia: (Boolean) -> Unit = {},
    /** Tocou em "Usar o navegador do celular" (só na aba Site). */
    val desligar: (() -> Unit)? = null,
    /** Tocou no X (só na tela própria). */
    val fecharTela: (() -> Unit)? = null,
    /** Tocou em "Adicionar este curso às Playlists" (só na aba Site). */
    val adicionarCurso: (() -> Unit)? = null,
)

/**
 * Navegador moderno embutido (GeckoView, o motor do Firefox) — só na versão "compatível" do app
 * (meu-player-compat.apk), feita para celulares com navegador interno antigo que o fabricante não
 * deixa atualizar. A versão normal não tem esse motor: aqui tudo devolve "não disponível".
 */
object NavegadorModerno {
    private const val TELA = "com.meuapp.player.GeckoActivity"
    private const val MOTOR = "com.meuapp.player.GeckoMotor"

    /** Esta instalação traz o navegador moderno e o celular consegue rodá-lo (Android 8+, 64 bits). */
    fun disponivel(ctx: Context): Boolean = runCatching {
        Build.VERSION.SDK_INT >= 26 && Build.SUPPORTED_ABIS.any { it == "arm64-v8a" } && Class.forName(MOTOR) != null
    }.getOrDefault(false)

    /** Última página aberta no navegador moderno (para ler o login só se ela ainda estiver aberta). */
    @Volatile var ultimaPagina: String = ""

    /** Sites do app e páginas que parecem de curso/aula (para a Saúde mostrar se foram reconhecidas). */
    private val SITE_APP = Regex("(^|\\.)(estrategia\\.com|estrategiaconcursos\\.com\\.br|grancursosonline\\.com\\.br|focusconcursos\\.com\\.br|direcaoconcursos\\.com\\.br|qconcursos\\.com|vk\\.com|vkvideo\\.ru|ok\\.ru)$", RegexOption.IGNORE_CASE)
    private val PARECE_CURSO = Regex("/(aluno|ldi|curso|cursos|course|aula|aulas|sala-de-aula|video|playlist|my_albums)(/|$)", RegexOption.IGNORE_CASE)

    /** Endereço sem o que vem depois do "?" e do "#" (a mesma página, mesmo com a posição do vídeo mudando). */
    fun semDetalhes(u: String): String = u.substringBefore('#').substringBefore('?').trimEnd('/')

    /** site/caminho, sem "?" (para mostrar e para o relatório, sem códigos de acesso). */
    fun resumo(u: String): String = runCatching {
        android.net.Uri.parse(u).let { (it.host ?: "").removePrefix("www.") + it.path.orEmpty().take(90) }
    }.getOrDefault(u.substringBefore('?').take(90))

    // ---- diagnóstico (Saúde dos sites): contadores desde que o app abriu e o último valor de cada etapa
    private val contadores = java.util.concurrent.ConcurrentHashMap<String, Int>()
    fun contar(ctx: Context, chave: String) {
        val n = (contadores[chave] ?: 0) + 1
        contadores[chave] = n
        if (n <= 3 || n % 10 == 0) prefs(ctx).edit().putInt(chave, n).apply()
    }
    fun diag(ctx: Context, chave: String, valor: String) = prefs(ctx).edit().putString(chave, valor).apply()
    fun numero(ctx: Context, chave: String): Int = contadores[chave] ?: prefs(ctx).getInt(chave, 0)

    /** Anota as últimas páginas de curso abertas no navegador moderno e se viraram curso nas Playlists. */
    fun anotarPagina(ctx: Context, url: String, slug: String?) {
        runCatching {
            val u = android.net.Uri.parse(url)
            val host = u.host ?: return
            val caminho = u.path.orEmpty()
            if (!SITE_APP.containsMatchIn(host) || (slug == null && !PARECE_CURSO.containsMatchIn(caminho))) return
            val linha = host.removePrefix("www.") + caminho.take(90) + " → " + (if (slug != null) "reconhecida ($slug)" else "não reconhecida")
            val a = org.json.JSONArray(prefs(ctx).getString("paginas_curso", "[]"))
            val lista = (0 until a.length()).map { a.optString(it) }.filter { it.substringBefore(" → ") != linha.substringBefore(" → ") }
            val nova = org.json.JSONArray().put(linha).also { j -> lista.take(4).forEach { j.put(it) } }
            prefs(ctx).edit().putString("paginas_curso", nova.toString()).apply()
        }
    }

    /** As últimas páginas de curso abertas (para a Saúde). */
    fun paginasCurso(ctx: Context): List<String> = runCatching {
        val a = org.json.JSONArray(prefs(ctx).getString("paginas_curso", "[]")); (0 until a.length()).map { a.optString(it) }
    }.getOrDefault(emptyList())

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("navegador_moderno", Context.MODE_PRIVATE)

    /** A aba Site usa o navegador moderno (celular com navegador antigo + versão compatível; dá para desligar). */
    fun naAba(ctx: Context): Boolean = disponivel(ctx) && CompatSite.precisa(ctx) && prefs(ctx).getBoolean("na_aba", true)
    fun definirNaAba(ctx: Context, v: Boolean) = prefs(ctx).edit().putBoolean("na_aba", v).apply()

    /** Cria o motor para pôr numa tela. null = não disponível ou não abriu (a tela segue com o navegador do celular). */
    fun criar(act: Activity, ouvinte: OuvinteMotor): MotorModerno? = runCatching {
        if (!disponivel(act)) return null
        Class.forName(MOTOR).getConstructor(Activity::class.java, OuvinteMotor::class.java).newInstance(act, ouvinte) as MotorModerno
    }.onFailure { Registro.erro(act, "Navegador moderno", "não abriu: ${it.javaClass.simpleName}: ${it.cause?.message ?: it.message}") }.getOrNull()

    /** A ponte do login (null na versão normal). */
    val ponte: PonteModerna? by lazy {
        runCatching { Class.forName("com.meuapp.player.GeckoPonte").getField("INSTANCE").get(null) as PonteModerna }.getOrNull()
    }

    /** Abre o endereço no navegador moderno, numa tela própria. Devolve false se não deu (versão normal do app). */
    fun abrir(ctx: Context, url: String?): Boolean = runCatching {
        if (!disponivel(ctx)) return false
        ctx.startActivity(Intent().setClassName(ctx, TELA).putExtra("url", url?.takeIf { it.isNotBlank() })
            .apply { if (ctx !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
        true
    }.getOrDefault(false)
}

/** O que a ponte do navegador moderno entrega à tela principal (login, pedidos e páginas dos sites do app). */
class OuvinteModerno(
    val pedido: (url: String, metodo: String, principal: Boolean, cabecalhos: Map<String, String>) -> Unit,
    val ponte: (metodo: String, dados: String) -> Unit,
    val endereco: (String) -> Unit,
    val pagina: (String) -> Unit,
)

/** Ponte do navegador moderno (só na versão compatível). */
interface PonteModerna {
    fun escutar(o: OuvinteModerno)
    fun pararDeEscutar(o: OuvinteModerno)
    /** Avalia uma expressão na página aberta; resultado em JSON (como evaluateJavascript). */
    fun avaliar(js: String, cb: (String) -> Unit)
    fun executar(js: String)
}
