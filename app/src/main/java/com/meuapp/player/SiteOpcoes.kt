package com.meuapp.player

import android.content.Context
import android.webkit.WebResourceResponse
import android.webkit.WebSettings

/**
 * Opções de navegador da aba Site: páginas no modo escuro, versão para computador,
 * bloqueio de pop-ups e anúncios, puxar para recarregar e barra que se esconde ao rolar.
 */
object SiteOpcoes {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("site", Context.MODE_PRIVATE)

    fun escuro(ctx: Context) = prefs(ctx).getBoolean("escuro", false)
    fun computador(ctx: Context) = prefs(ctx).getBoolean("computador", false)
    fun bloquear(ctx: Context) = prefs(ctx).getBoolean("bloquear", true)
    fun puxar(ctx: Context) = prefs(ctx).getBoolean("puxar", true)
    fun esconderBarra(ctx: Context) = prefs(ctx).getBoolean("esconderBarra", true)
    fun definir(ctx: Context, chave: String, v: Boolean) = prefs(ctx).edit().putBoolean(chave, v).apply()

    /** Navegador de celular (o padrão do Android): é o que vai para os cursos e downloads, mesmo no modo computador. */
    fun uaCelular(ctx: Context): String = runCatching { WebSettings.getDefaultUserAgent(ctx) }.getOrDefault("Mozilla/5.0")

    /** Mesmo Chrome, como se fosse um computador (Linux). */
    fun uaComputador(ctx: Context): String {
        val versao = Regex("Chrome/([\\d.]+)").find(uaCelular(ctx))?.groupValues?.get(1) ?: "130.0.0.0"
        return "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$versao Safari/537.36"
    }

    // ---------------------------------------------------------------- anúncios

    /**
     * Endereços só de anúncio (servidores de propaganda e redes de anúncios). Nada dos sites
     * de estudo nem dos vídeos: medição de audiência e login ficam de fora para não quebrar páginas.
     */
    private val ANUNCIOS = listOf(
        "doubleclick.net", "googlesyndication.com", "googleadservices.com", "adservice.google.com",
        "pagead2.googlesyndication.com", "tpc.googlesyndication.com", "imasdk.googleapis.com",
        "amazon-adsystem.com", "adnxs.com", "adsrvr.org", "criteo.com", "criteo.net", "pubmatic.com",
        "rubiconproject.com", "openx.net", "taboola.com", "outbrain.com", "smartadserver.com",
        "adform.net", "yieldmo.com", "media.net", "moatads.com", "33across.com", "sharethrough.com",
        "teads.tv", "adsafeprotected.com", "popads.net", "popcash.net", "propellerads.com",
        "adsterra.com", "exoclick.com", "juicyads.com", "trafficjunky.net", "mgid.com",
        "revcontent.com", "zedo.com", "adcolony.com", "unityads.unity3d.com", "applovin.com",
        "an.yandex.ru", "yandexadexchange.net", "adfox.ru", "ads.adfox.ru", "adriver.ru",
        "ad.mail.ru", "ads.vk.com", "ad.vk.com"
    )

    fun ehAnuncio(host: String?): Boolean {
        val h = host?.lowercase() ?: return false
        return ANUNCIOS.any { h == it || h.endsWith(".$it") }
    }

    /** Resposta vazia (no lugar do anúncio). */
    fun vazio() = WebResourceResponse("text/plain", "utf-8", 204, "No Content",
        mapOf("Access-Control-Allow-Origin" to "*"), java.io.ByteArrayInputStream(ByteArray(0)))

    // ---------------------------------------------------------------- modo escuro

    /**
     * Antes da página aparecer: inverte as cores de páginas claras (fotos e vídeos voltam ao normal).
     * Página que já é escura fica como está — e o site é lembrado para não piscar da próxima vez.
     */
    const val JS_ESCURO = """(function(){
  try { if (!window.MeuPlayerApp || !MeuPlayerApp.modoEscuro || !MeuPlayerApp.modoEscuro()) return; } catch(e) { return; }
  if (window.__mpEscuro) return; window.__mpEscuro = 1;
  var chave = '__mpEscuroNao';
  try { if (localStorage.getItem(chave) === '1') return; } catch(e) {}
  var css = 'html{filter:invert(.92) hue-rotate(180deg)!important;background:#fff!important}' +
    'img,video,picture,canvas,iframe,embed,object,svg image,[style*="background-image"],[data-meu-player]{filter:invert(1) hue-rotate(180deg)!important}';
  function por(){
    var el = document.getElementById('__mpEscuroCss');
    if (el) return;
    el = document.createElement('style'); el.id = '__mpEscuroCss'; el.textContent = css;
    (document.head || document.documentElement).appendChild(el);
  }
  window.__mpEscuroTirar = function(){ var el = document.getElementById('__mpEscuroCss'); if (el) el.remove(); };
  window.__mpEscuroPor = por;
  if (document.documentElement) por();
  function conferir(){
    try {
      // cor de fundo de verdade da página (sem o filtro): escura → tira a inversão
      var alvo = document.body || document.documentElement, c = getComputedStyle(alvo).backgroundColor;
      if (!c || c === 'rgba(0, 0, 0, 0)' || c === 'transparent') c = getComputedStyle(document.documentElement).backgroundColor;
      var m = String(c).match(/\d+(\.\d+)?/g);
      if (!m) return;
      var a = m.length > 3 ? +m[3] : 1;
      if (a < 0.1) return;
      var lum = (0.299 * m[0] + 0.587 * m[1] + 0.114 * m[2]) / 255;
      if (lum < 0.45) { window.__mpEscuroTirar(); try { localStorage.setItem(chave, '1'); } catch(e) {} }
    } catch(e) {}
  }
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', conferir); else conferir();
})();"""
}
