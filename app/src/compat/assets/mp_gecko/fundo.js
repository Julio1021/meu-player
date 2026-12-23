/*
 * Ponte do navegador moderno (GeckoView) com o Meu Player.
 * Só os sites que o app usa: os pedidos (cabeçalhos de login) e os cookies deles vão para o app,
 * que guarda no mesmo lugar do navegador antigo — assim as Playlists funcionam como sempre.
 * Nada de outros sites (Google, bancos…) sai daqui.
 */
(function () {
  var SITES = /(^|\.)(estrategia\.com|estrategiaconcursos\.com\.br|grancursosonline\.com\.br|focusconcursos\.com\.br|direcaoconcursos\.com\.br|qconcursos\.com|vk\.com|vk\.ru|vkvideo\.ru|ok\.ru|youtube\.com)$/i;
  var FORA = /^(cookie|host|connection|content-length|accept-encoding|te|upgrade|proxy-.*)$/i;
  var porta = null, pagina = null, filaSinc = null, falhas = [];
  // cada parte liga separada: se uma falhar neste motor, as outras continuam (e o app fica sabendo)
  function parte(nome, f) { try { f(); } catch (e) { falhas.push(nome + ': ' + (e && e.message || e)); } }

  function hostDe(u) { try { return new URL(u).hostname; } catch (e) { return ''; } }
  function doApp(h) { return !!h && SITES.test(String(h).replace(/^\./, '')); }

  function conectar() {
    try {
      porta = browser.runtime.connectNative('meuplayer');
      porta.onMessage.addListener(doApp_msg);
      porta.onDisconnect.addListener(function () { porta = null; setTimeout(conectar, 2000); });
      porta.postMessage({ tipo: 'oi', falhas: falhas });
      sincronizar();
    } catch (e) { porta = null; setTimeout(conectar, 3000); }
  }
  function enviar(m) { try { if (!porta) conectar(); if (porta) porta.postMessage(m); } catch (e) {} }

  // ---- pedidos dos sites do app: cabeçalhos (sem cookie), como a aba Site antiga via
  parte('pedidos', function () { browser.webRequest.onBeforeSendHeaders.addListener(function (d) {
    try {
      var h = hostDe(d.url), doc = hostDe(d.documentUrl || d.originUrl || '');
      if (!doApp(h) && !doApp(doc)) return;
      var cab = {};
      (d.requestHeaders || []).forEach(function (x) { if (x && x.name && !FORA.test(x.name)) cab[x.name] = x.value || ''; });
      enviar({ tipo: 'pedido', url: d.url, metodo: d.method, principal: d.type === 'main_frame', cab: cab });
    } catch (e) {}
  }, { urls: ['<all_urls>'], types: ['main_frame', 'sub_frame', 'xmlhttprequest', 'media', 'other', 'object'] }, ['requestHeaders']); });

  // página de um site do app terminou de carregar: manda todos os cookies dele de novo
  parte('paginas', function () { browser.webRequest.onCompleted.addListener(function (d) {
    if (doApp(hostDe(d.url))) agendarSinc();
  }, { urls: ['<all_urls>'], types: ['main_frame'] }); });

  // ---- cookies
  function emTexto(c, removido) {
    return { nome: c.name, valor: c.value, dominio: c.domain, soHost: !!c.hostOnly, caminho: c.path || '/',
      seguro: !!c.secure, soHttp: !!c.httpOnly, sessao: !!c.session, expira: c.expirationDate || 0,
      mesmoSite: c.sameSite || '', removido: !!removido };
  }
  function sincronizar() {
    try {
      browser.cookies.getAll({}).then(function (cs) {
        var lista = cs.filter(function (c) { return doApp(c.domain); }).map(function (c) { return emTexto(c, false); });
        enviar({ tipo: 'cookies', completo: true, lista: lista });
      }, function (e) { enviar({ tipo: 'aviso', texto: 'cookies: ' + (e && e.message || e) }); });
    } catch (e) {}
  }
  function agendarSinc() { if (filaSinc) clearTimeout(filaSinc); filaSinc = setTimeout(function () { filaSinc = null; sincronizar(); }, 800); }
  parte('cookies', function () { browser.cookies.onChanged.addListener(function (i) {
    try {
      var c = i.cookie; if (!c || !doApp(c.domain)) return;
      if (i.removed && i.cause === 'overwrite') return;   // a troca chega logo em seguida como novo valor
      enviar({ tipo: 'cookies', completo: false, lista: [emTexto(c, i.removed)] });
    } catch (e) {}
  }); });

  // ---- páginas (script da página): avaliar código na página aberta e a "ponte" do espião
  parte('leitura', function () { browser.runtime.onConnect.addListener(function (p) {
    if (p.name !== 'pagina') return;
    pagina = p;
    p.onMessage.addListener(function (m) {
      pagina = p;
      if (m && (m.tipo === 'resultado' || m.tipo === 'ponte' || m.tipo === 'espiao')) enviar(m);
    });
    p.onDisconnect.addListener(function () { if (pagina === p) pagina = null; });
  }); });

  function doApp_msg(m) {
    try {
      if (!m) return;
      if (m.tipo === 'sincronizar') { sincronizar(); return; }
      if (m.tipo === 'avaliar' || m.tipo === 'executar') {
        if (pagina) pagina.postMessage(m);
        else if (m.tipo === 'avaliar') enviar({ tipo: 'resultado', id: m.id, valor: 'null' });
      }
    } catch (e) {}
  }

  conectar();
})();
