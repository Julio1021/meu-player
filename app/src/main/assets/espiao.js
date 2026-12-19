/*
 * Roda antes dos scripts do site: lê as respostas que a página recebe
 * (fetch/XHR) e guarda links de vídeo/download citados nelas em
 * window.__mpAchados — usado pela "Investigação do vídeo".
 */
(function () {
  if (window.__mpAchados) return;
  var A = window.__mpAchados = [];
  // Respostas que citam .mp4 (ex.: dados da aula em /v3/mci/items/) ficam guardadas
  // inteiras para o app descobrir qual .mp4 é o vídeo que está tocando.
  var T = window.__mpTextos = [];
  // Respostas da API do curso (índice, itens, capítulos) e cabeçalhos de acesso
  // usados pelo site — para o app montar a lista de vídeos do capítulo.
  var API = window.__mpApi = [];
  var CAB = window.__mpCab = {};          // login do Carreiras Jurídicas (estrategia.com)
  var CABEC = window.__mpCabEc = {};      // login do Estratégia Concursos (outro sistema)
  // Todas as respostas JSON do site (qualquer plataforma) — para a investigação de cursos
  // de outras áreas (ex.: Estratégia Concursos, que usa outra API).
  var TODAS = window.__mpTodas = [];
  function guardarTodas(fonte, txt) {
    try {
      if (!txt || typeof txt !== 'string' || !/^\s*[\[{]/.test(txt)) return;
      var u = String(fonte || '');
      if (!u || /google|facebook|hotjar|clarity|sentry|analytics|doubleclick|tiktok|bing/i.test(u)) return;
      TODAS.push({ url: u, tamanho: txt.length, texto: txt.length > 60000 ? txt.slice(0, 60000) : txt });
      if (TODAS.length > 80) TODAS.shift();
    } catch (e) {}
  }
  // Qconcursos (React Router): respostas ".data" inteiras e pedidos de mídia
  var QC = window.__mpQc = [];
  var MID = window.__mpMidia = [];
  var MID_RX = /okcdn|vkuser|vkvd|vk-cdn|userapi\.com\/.*video|m3u8|\.mp4|\.mpd|\.ts(\?|$)|\.key(\?|$)|vimeo|panda|bunny|b-cdn|mediadelivery|videodelivery|cloudflarestream|jwplayer|wistia|youtube\.com\/embed|player\./i;
  function guardarQc(fonte, txt) {
    try {
      var u = String(fonte || '');
      if (!/qconcursos/i.test(u) || !/\.data(\?|$)/.test(u) || !txt) return;
      QC.push({ url: u, texto: txt.length > 8000000 ? txt.slice(0, 8000000) : txt });
      if (QC.length > 6) QC.shift();
    } catch (e) {}
  }
  function anotarMidia(u) {
    try { u = String(u || ''); if (MID_RX.test(u) && MID.indexOf(u) < 0) { MID.push(u); if (MID.length > 200) MID.shift(); } } catch (e) {}
  }
  try {
    new PerformanceObserver(function (l) { l.getEntries().forEach(function (e) { anotarMidia(e.name); }); })
      .observe({ type: 'resource', buffered: true });
  } catch (e) {}
  // VK Vídeo: chamadas da API (api.vkvideo.ru/method/...) com o código de acesso ESCONDIDO
  var VK = window.__mpVk = [];
  var SEGREDO_RX = /((?:^|[?&])(?:access_token|anonymous_token|refresh_token|auth_token|token|secret|password|pass|hash|device_id)=)[^&]*/gi;
  function semSegredo(t) {
    t = String(t == null ? '' : t);
    return t.replace(SEGREDO_RX, '$1•••')
      .replace(/("(?:access_token|anonymous_token|refresh_token|auth_token|token|secret|password|hash|device_id)"\s*:\s*")[^"]*"/gi, '$1•••"');
  }
  function guardarVk(metodo, url, corpo, status, txt) {
    try {
      var u = String(url || '');
      try { u = new URL(u, location.href).href; } catch (e) {}
      if (!/vkvideo\.ru|vk\.com|vk\.ru/i.test(u)) return;
      if (!/\/method\/|\/al_|act=|\.php/i.test(u)) return;
      var nome = (u.match(/\/method\/([A-Za-z0-9_.]+)/) || u.match(/\/(al_[a-z_]+\.php)/i) || [, u.split('?')[0].split('/').pop()])[1];
      txt = String(txt || '');
      // login para as playlists do app (fica só na memória da página; o relatório nunca o mostra)
      try {
        var tk = window.__mpVkTok = window.__mpVkTok || {};
        if (nome === 'video.getWebToken') {
          var w = JSON.parse(txt).response;
          if (w && w.token) { tk.t = w.token; tk.ttl = w.ttl || 0; if (w.user_id) tk.uid = String(w.user_id); }
        } else {
          var mt = String(corpo || '').match(/(?:^|&)access_token=([^&]+)/);
          if (mt && status === 200 && !/"error"/.test(txt.slice(0, 40))) {
            var dec = decodeURIComponent(mt[1]);
            if (dec !== tk.t) { tk.t = dec; tk.ttl = 0; }
          }
          var mu = String(corpo || '').match(/(?:^|&)viewer_id=(\d+)/);
          if (mu && !tk.uid) tk.uid = mu[1];
        }
      } catch (e) {}
      VK.push({ quando: Date.now(), nome: nome, metodo: metodo, url: semSegredo(u), corpo: semSegredo(limpar(corpo, 6000)), status: status,
        tamanho: txt.length, texto: semSegredo(txt.length > 1500000 ? txt.slice(0, 1500000) : txt) });
      if (VK.length > 80) VK.shift();
    } catch (e) {}
  }
  var API_RX = /cached-toc|\/v3\/mci\/(items|chapters?|blocks|courses)\//i;

  // "Aula concluída": pedidos que gravam algo no site (POST/PUT/PATCH/DELETE) e
  // respostas que falam de progresso — para o app aprender a marcar/ler o "assistido".
  // guardado também na sessão da aba: sobrevive se a página recarregar durante a investigação
  var ESC = window.__mpEscritas = (function () { try { return JSON.parse(sessionStorage.getItem('mpEsc') || '[]'); } catch (e) { return []; } })();
  var PROG = window.__mpProgresso = [];
  var PROG_RX = /watch|assist|conclu|complet|progress|visto|viewed|finish|status|done|check/i;
  function limpar(t, n) { t = String(t == null ? '' : t); return t.length > n ? t.slice(0, n) + '…' : t; }
  function corpoTexto(b) {
    try {
      if (b == null) return '';
      if (typeof b === 'string') return b;
      if (b instanceof URLSearchParams) return b.toString();
      if (typeof Blob !== 'undefined' && b instanceof Blob) return '[arquivo ' + b.size + ' bytes, ' + (b.type || '?') + ']';
      if (b instanceof ArrayBuffer) return '[dados ' + b.byteLength + ' bytes]';
      if (typeof FormData !== 'undefined' && b instanceof FormData) { var o = []; b.forEach(function (v, k) { o.push(k + '=' + v); }); return 'FormData: ' + o.join('&'); }
      return '[' + Object.prototype.toString.call(b) + ']';
    } catch (e) { return '?'; }
  }
  function nomesCab(h) {
    var n = [];
    try {
      if (!h) return n;
      if (typeof h.forEach === 'function' && !(h instanceof Array)) h.forEach(function (v, k) { n.push(k); });
      else if (h instanceof Array) h.forEach(function (p) { n.push(p[0]); });
      else n = Object.keys(h);
    } catch (e) {}
    return n;
  }
  function anotarEscrita(metodo, url, corpo, cab, status, resposta) {
    try {
      var u = String(url || '');
      if (/google|facebook|hotjar|clarity|sentry|analytics|doubleclick|tiktok|bing|segment|amplitude|mixpanel|intercom|zendesk|datadog|newrelic/i.test(u)) return;
      ESC.push({ quando: Date.now(), metodo: metodo, url: semSegredo(u), corpo: semSegredo(limpar(corpo, 3000)), cabecalhos: cab || [], status: status, resposta: semSegredo(limpar(resposta, 2500)) });
      if (ESC.length > 150) ESC.shift();
      try { sessionStorage.setItem('mpEsc', JSON.stringify(ESC.slice(-60))); } catch (e) {}
    } catch (e) {}
  }
  function anotarProgresso(url, txt) {
    try {
      var u = String(url || '');
      if (!txt || typeof txt !== 'string' || !/^\s*[\[{]/.test(txt)) return;
      if (/google|facebook|hotjar|clarity|sentry|analytics|linkedin|nr-data|segment/i.test(u)) return;
      if (!PROG_RX.test(u) && !/"[a-z_]*(watched|completed|complete|progress|viewed|visualiz|assistid|conclu|finished|done|checked)[a-z_]*"\s*:/i.test(txt)) return;
      PROG.push({ quando: Date.now(), url: u, texto: limpar(txt, 4000) });
      if (PROG.length > 60) PROG.shift();
    } catch (e) {}
  }

  function guardarApi(fonte, txt) {
    try {
      if (!txt || typeof txt !== 'string' || txt.length > 8000000) return;
      if (!API_RX.test(String(fonte || '')) || !/^\s*[\[{]/.test(txt)) return;
      API.push({ url: String(fonte), texto: txt });
      if (API.length > 60) API.shift();
    } catch (e) {}
  }

  function guardarCabecalho(url, nome, valor) {
    try {
      var u = String(url || '');
      try { u = new URL(u, location.href).href; } catch (e) {}
      var alvo = /estrategiaconcursos/i.test(u) ? CABEC : (/estrategia/i.test(u) ? CAB : null);
      if (!alvo) return;
      var n = String(nome).toLowerCase();
      if (/authorization|token|^x-|session|client|tenant|vertical|personificado/.test(n) && n !== 'x-requested-with') alvo[nome] = String(valor);
    } catch (e) {}
  }
  // OK.ru (Odnoklassniki): pedidos da página (listas, vídeos, envio) para a investigação,
  // sempre SEM códigos de acesso (tkn, gwt, hash, assinaturas…)
  var OK = window.__mpOk = [];
  var OK_SEGREDO = /((?:^|[?&])(?:[a-z._]*token|tkn|gwt[a-z]*|hash|sig|signature|sid|session[a-z_]*|secret|csrf|st\._aid|fsig|auth[a-z_]*)=)[^&]*/gi;
  function semSegredoOk(t) {
    t = String(t == null ? '' : t);
    return t.replace(OK_SEGREDO, '$1•••')
      .replace(/("(?:[a-zA-Z_]*[tT]oken|tkn|gwtHash|hash|sig|signature|sid|sessionKey|session_key|secret|csrf|fsig|authToken)"\s*:\s*")[^"]*"/g, '$1•••"')
      .replace(/(\b(?:tkn|gwtHash|token|sig)\s*[=:]\s*['"])[^'"]{6,}(['"])/gi, '$1•••$2');
  }
  function guardarOk(metodo, url, corpo, status, txt, cab) {
    try {
      var u = String(url || '');
      try { u = new URL(u, location.href).href; } catch (e) {}
      if (!/(^|\.)(ok\.ru|odnoklassniki\.ru|mycdn\.me|okcdn\.ru)(\/|:|$)/i.test(u.split('/')[2] + '/')) return;
      if (/\.(js|css|png|jpe?g|gif|svg|webp|woff2?|ts|m4s)(\?|$)/i.test(u.split('?')[0])) return;
      txt = String(txt || '');
      OK.push({ quando: Date.now(), metodo: metodo, url: semSegredoOk(u).slice(0, 600), corpo: semSegredoOk(limpar(corpo, 6000)),
        status: status, tamanho: txt.length, texto: semSegredoOk(txt.slice(0, 5000)), cab: (cab || []).join(', ') });
      if (OK.length > 120) OK.shift();
    } catch (e) {}
  }

  // Direção Concursos: como o site pede a aula aberta (/learning/content) e o login usado,
  // entregues ao app (só nesse site) para as playlists repetirem o mesmo pedido
  function valoresCab(h) {
    var o = {};
    try {
      if (!h) return o;
      var poe = function (k, v) { if (/authorization|token|^x-|session|client|tenant|api|key|content-type/i.test(String(k))) o[String(k)] = String(v); };
      if (typeof h.forEach === 'function' && !(h instanceof Array)) h.forEach(function (v, k) { poe(k, v); });
      else if (h instanceof Array) h.forEach(function (p) { poe(p[0], p[1]); });
      else Object.keys(h).forEach(function (k) { poe(k, h[k]); });
    } catch (e) {}
    return o;
  }
  function pedidoDirecao(metodo, url, corpo, cab, status) {
    try {
      if (!(status >= 200 && status < 300)) return;
      var u = String(url || '');
      try { u = new URL(u, location.href).href; } catch (e) {}
      if (!/^https:\/\/prod-api\.direcaoconcursos\.com\.br\/learning\/content\/?(\?|$)/.test(u)) return;
      var app = window.MeuPlayerApp;
      if (!app || !app.direcaoPedido) return;
      var c = cab || {}, tipo = '';
      Object.keys(c).forEach(function (k) { if (/^content-type$/i.test(k)) { tipo = c[k]; delete c[k]; } });
      app.direcaoPedido(JSON.stringify({ metodo: String(metodo || 'GET').toUpperCase(), url: u, corpo: corpoTexto(corpo),
        tipo: tipo, cab: c, pagina: location.href }));
    } catch (e) {}
  }

  var vistos = {};
  var RX = /https?:\/\/[^\s"'<>\\]+/g;
  var INTERESSE = /\.(mp4|m4v|mov|webm|mkv|m3u8|mpd)(\?|$)|download|video|stream|media/i;

  function analisar(fonte, txt) {
    guardarQc(fonte, txt);
    anotarMidia(fonte);
    guardarApi(fonte, txt);
    guardarTodas(fonte, txt);
    try {
      if (!txt || typeof txt !== 'string' || txt.length > 3000000) return;
      var limpo = txt.replace(/\\\//g, '/').replace(/\\u002F/gi, '/');
      if (/\.mp4/i.test(limpo) && /^\s*[\[{]/.test(txt)) {
        T.push({ fonte: String(fonte || ''), texto: txt });
        if (T.length > 600) T.shift();
      }
      var m = limpo.match(RX);
      if (!m) return;
      for (var i = 0; i < m.length && A.length < 3000; i++) {
        var u = m[i];
        if (!INTERESSE.test(u) || vistos[u]) continue;
        vistos[u] = 1;
        A.push({ fonte: String(fonte || ''), url: u });
      }
    } catch (e) {}
  }

  try {
    var of = window.fetch;
    if (of) {
      window.fetch = function () {
        var args = arguments;
        try {
          var u = typeof args[0] === 'string' ? args[0] : (args[0] && args[0].url);
          var h = (args[1] && args[1].headers) || (args[0] && args[0].headers);
          if (h) {
            if (typeof h.forEach === 'function' && !(h instanceof Array)) h.forEach(function (v, k) { guardarCabecalho(u, k, v); });
            else if (h instanceof Array) h.forEach(function (p) { guardarCabecalho(u, p[0], p[1]); });
            else Object.keys(h).forEach(function (k) { guardarCabecalho(u, k, h[k]); });
          }
        } catch (e) {}
        var metodo = 'GET', corpo = null, cab = [], u0 = '', cabV = {};
        try { u0 = typeof args[0] === 'string' ? args[0] : (args[0] && args[0].url) || ''; } catch (e) {}
        try {
          metodo = String((args[1] && args[1].method) || (args[0] && args[0].method) || 'GET').toUpperCase();
          corpo = args[1] && args[1].body;
          cab = nomesCab((args[1] && args[1].headers) || (args[0] && args[0].headers));
          cabV = valoresCab((args[1] && args[1].headers) || (args[0] && args[0].headers));
        } catch (e) {}
        return of.apply(this, args).then(function (r) {
          try { pedidoDirecao(metodo, r.url || u0, corpo, cabV, r.status); } catch (e) {}
          try {
            var ct = (r.headers && r.headers.get('content-type')) || '';
            var escrita = metodo !== 'GET' && metodo !== 'HEAD' && metodo !== 'OPTIONS';
            if (/json|text|javascript|xml|mpegurl/i.test(ct) || escrita || /vkvideo|vk\.com|ok\.ru/i.test(r.url || u0)) {
              r.clone().text().then(function (t) {
                analisar(r.url, t);
                anotarProgresso(r.url, t);
                guardarVk(metodo, r.url || u0, corpoTexto(corpo), r.status, t);
                guardarOk(metodo, r.url || u0, corpoTexto(corpo), r.status, t);
                if (escrita) anotarEscrita(metodo, r.url, corpoTexto(corpo), cab, r.status, t);
              }).catch(function () { if (escrita) anotarEscrita(metodo, r.url, corpoTexto(corpo), cab, r.status, ''); });
            }
          } catch (e) {}
          return r;
        });
      };
    }
  } catch (e) {}

  try {
    var P = XMLHttpRequest.prototype, abre = P.open, envia = P.send, poe = P.setRequestHeader;
    P.setRequestHeader = function (k, v) { (this.__mpCab = this.__mpCab || []).push(k); try { var cv = this.__mpCabV = this.__mpCabV || {}; var o1 = {}; o1[k] = v; var f1 = valoresCab(o1); Object.keys(f1).forEach(function (n) { cv[n] = f1[n]; }); } catch (e) {} guardarCabecalho(this.__mpUrl, k, v); return poe.apply(this, arguments); };
    P.open = function (m, u) { this.__mpUrl = u; this.__mpMetodo = String(m || 'GET').toUpperCase(); return abre.apply(this, arguments); };
    P.send = function (corpo) {
      var x = this;
      try {
        x.addEventListener('load', function () {
          try {
            var t = '';
            if (x.responseType === '' || x.responseType === 'text') t = x.responseText;
            else if (x.responseType === 'json') t = JSON.stringify(x.response);
            if (t) { analisar(x.__mpUrl, t); anotarProgresso(x.__mpUrl, t); }
            var m = x.__mpMetodo || 'GET';
            pedidoDirecao(m, x.responseURL || x.__mpUrl, corpo, x.__mpCabV, x.status);
            guardarVk(m, x.responseURL || x.__mpUrl, corpoTexto(corpo), x.status, t);
            guardarOk(m, x.responseURL || x.__mpUrl, corpoTexto(corpo), x.status, t, x.__mpCab);
            if (m !== 'GET' && m !== 'HEAD' && m !== 'OPTIONS') anotarEscrita(m, x.__mpUrl, corpoTexto(corpo), x.__mpCab || [], x.status, t);
          } catch (e) {}
        });
      } catch (e) {}
      return envia.apply(this, arguments);
    };
  } catch (e) {}
})();
