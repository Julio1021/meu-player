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
  var vistos = {};
  var RX = /https?:\/\/[^\s"'<>\\]+/g;
  var INTERESSE = /\.(mp4|m4v|mov|webm|mkv|m3u8|mpd)(\?|$)|download|video|stream|media/i;

  function analisar(fonte, txt) {
    try {
      if (!txt || typeof txt !== 'string' || txt.length > 3000000) return;
      var limpo = txt.replace(/\\\//g, '/').replace(/\\u002F/gi, '/');
      if (/\.mp4/i.test(limpo) && /^\s*[\[{]/.test(txt)) {
        T.push({ fonte: String(fonte || ''), texto: txt });
        if (T.length > 12) T.shift();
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
    var P = XMLHttpRequest.prototype, abre = P.open, envia = P.send;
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
