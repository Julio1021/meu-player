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
  var API_RX = /cached-toc|\/v3\/mci\/(items|chapters?|blocks|courses)\//i;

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
      if (/authorization|token|^x-|session|client|tenant|vertical/.test(n) && n !== 'x-requested-with') alvo[nome] = String(valor);
    } catch (e) {}
  }
  var vistos = {};
  var RX = /https?:\/\/[^\s"'<>\\]+/g;
  var INTERESSE = /\.(mp4|m4v|mov|webm|mkv|m3u8|mpd)(\?|$)|download|video|stream|media/i;

  function analisar(fonte, txt) {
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
        return of.apply(this, args).then(function (r) {
          try {
            var ct = (r.headers && r.headers.get('content-type')) || '';
            if (/json|text|javascript|xml|mpegurl/i.test(ct)) {
              r.clone().text().then(function (t) { analisar(r.url, t); }).catch(function () {});
            }
          } catch (e) {}
          return r;
        });
      };
    }
  } catch (e) {}

  try {
    var P = XMLHttpRequest.prototype, abre = P.open, envia = P.send, poe = P.setRequestHeader;
    P.setRequestHeader = function (k, v) { guardarCabecalho(this.__mpUrl, k, v); return poe.apply(this, arguments); };
    P.open = function (m, u) { this.__mpUrl = u; return abre.apply(this, arguments); };
    P.send = function () {
      var x = this;
      try {
        x.addEventListener('load', function () {
          try {
            if (x.responseType === '' || x.responseType === 'text') analisar(x.__mpUrl, x.responseText);
            else if (x.responseType === 'json') analisar(x.__mpUrl, JSON.stringify(x.response));
          } catch (e) {}
        });
      } catch (e) {}
      return envia.apply(this, arguments);
    };
  } catch (e) {}
})();
