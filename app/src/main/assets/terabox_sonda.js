/*
 * Investigação do TeraBox: só LÊ, pela própria página e com o login dela. Refaz o pedido que a página
 * usa para listar a pasta aberta e o que ela usa para tocar um vídeo, e resume o formato das respostas.
 * Não baixa, não envia, não muda nada. Nenhum endereço completo, login ou token sai daqui: dos
 * endereços ficam só servidor, caminho e nomes dos parâmetros.
 * VISTOS = endereços que o app viu a página pedir (os mais novos por último).
 */
(function (VISTOS) {
  var out = { pronto: false, passos: [] };
  window.__mpTb = out;
  var LIVRES = /^(type|order|desc|num|page|category|app_id|channel|clienttype|web|showempty|folder)$/;
  function lim(t, n) { t = String(t == null ? '' : t); return t.length > n ? t.slice(0, n) + '…' : t; }
  function url(u) { try { return new URL(u, location.href); } catch (e) { return null; } }
  function molde(u) {
    var x = url(u); if (!x) return '?';
    var p = []; x.searchParams.forEach(function (v, k) { p.push(k + '=' + (LIVRES.test(k) ? lim(v, 24) : '•••')); });
    return x.host + x.pathname + (p.length ? '?' + p.join('&') : '');
  }
  function pastaAberta() {
    var m = (location.search + '&' + location.hash).match(/[?&\/]path=([^&#]+)/);
    try { return m ? decodeURIComponent(m[1]) : '/'; } catch (e) { return '/'; }
  }
  var recursos = [];
  try { recursos = (performance.getEntriesByType('resource') || []).map(function (e) { return e.name; }); } catch (e) {}
  var todos = recursos.concat(VISTOS || []);
  function ultimo(rx) {
    for (var i = todos.length - 1; i >= 0; i--) { var x = url(todos[i]); if (x && x.origin === location.origin && rx.test(x.pathname)) return x; }
    return null;
  }
  function pegar(u) {
    var c = typeof AbortController !== 'undefined' ? new AbortController() : null;
    var t = setTimeout(function () { if (c) c.abort(); }, 12000);
    return fetch(u, { credentials: 'include', signal: c ? c.signal : undefined }).then(function (r) {
      return r.text().then(function (x) { clearTimeout(t); return { s: r.status, tipo: r.headers.get('content-type') || '', t: x }; });
    }).catch(function (e) { clearTimeout(t); return { s: 0, tipo: '', t: '', erro: String(e && e.message || e) }; });
  }
  function json(t) { try { return JSON.parse(t); } catch (e) { return null; } }

  function listar(dir) {
    var visto = ultimo(/\/api\/list$|\/share\/list$/);
    var u = visto ? new URL(visto.href) : url('/api/list?app_id=250528&web=1&channel=dubox&clienttype=0&num=100&page=1&order=name&desc=0&showempty=0');
    u.searchParams.set('dir', dir); u.searchParams.set('page', '1'); u.searchParams.set('num', '100');
    return pegar(u.href).then(function (r) {
      var j = json(r.t), l = j && (j.list || (j.data && j.data.list)) || [];
      out.passos.push({ passo: 'listar', pasta: dir, dePedidoDaPagina: !!visto, pedido: molde(u.href), http: r.s, erro: r.erro || '',
        errno: j ? j.errno : null, msg: j ? lim(j.errmsg || j.show_msg || '', 120) : lim(r.tipo, 60), chaves: j ? Object.keys(j) : [],
        total: l.length, pastas: l.filter(function (x) { return +x.isdir; }).length, videos: l.filter(function (x) { return +x.category === 1; }).length,
        chavesItem: l[0] ? Object.keys(l[0]) : [],
        itens: l.slice(0, 15).map(function (x) { return { n: lim(x.server_filename || x.filename, 90), d: +x.isdir, c: x.category, mb: Math.round((+x.size || 0) / 1048576), dur: x.duration }; }) });
      return l;
    });
  }
  // procura um vídeo: na pasta aberta e, se só houver pastas, nas primeiras de dentro (até 3 níveis)
  function acharVideo(dir, nivel) {
    return listar(dir).then(function (l) {
      var v = l.filter(function (x) { return +x.category === 1 && !+x.isdir; })[0];
      if (v) return v;
      var p = l.filter(function (x) { return +x.isdir; })[0];
      return p && nivel < 3 ? acharVideo(p.path, nivel + 1) : null;
    });
  }
  function resumirVideo(nome, u, r, daPagina) {
    var j = json(r.t), m3 = /^\s*#EXTM3U/.test(r.t), linhas = m3 ? r.t.split(/\r?\n/) : [];
    var ends = linhas.filter(function (x) { return x && x[0] !== '#'; });
    var soma = 0; linhas.forEach(function (x) { var m = x.match(/^#EXTINF:([\d.]+)/); if (m) soma += parseFloat(m[1]); });
    var chave = linhas.filter(function (x) { return /^#EXT-X-(SESSION-)?KEY/.test(x); })[0] || '';
    out.passos.push({ passo: 'video', video: lim(nome, 90), dePedidoDaPagina: daPagina, pedido: molde(u), http: r.s, erro: r.erro || '', tipo: lim(r.tipo, 60),
      m3u8: m3, errno: j ? j.errno : null, msg: j ? lim(j.errmsg || j.show_msg || '', 120) : '', chaves: j ? Object.keys(j) : [],
      partes: ends.length, segundos: Math.round(soma), qualidades: linhas.filter(function (x) { return /^#EXT-X-STREAM-INF/.test(x); }).map(function (x) { return lim((x.match(/RESOLUTION=\d+x\d+/) || [x.replace(/"[^"]*"/g, '"…"')])[0], 60); }),
      cifra: chave ? (chave.match(/METHOD=([A-Z0-9-]+)/) || [, '?'])[1] : 'nenhuma', fim: linhas.some(function (x) { return /^#EXT-X-ENDLIST/.test(x); }), parte: ends[0] ? molde(url(ends[0]) ? new URL(ends[0], u).href : ends[0]) : '' });
  }
  function terminar() {
    var vs = Array.prototype.slice.call(document.querySelectorAll('video')).slice(0, 4);
    out.player = vs.map(function (v) {
      var s = String(v.currentSrc || v.src || '');
      return { origem: !s ? '(vazio)' : /^blob:/.test(s) ? 'blob (montado pela página)' : molde(s), dur: Math.round(v.duration || 0), w: v.videoWidth, h: v.videoHeight, tocando: !v.paused };
    });
    var vis = {}; out.pedidos = [];
    todos.forEach(function (n) {
      var x = url(n); if (!x || /\.(js|css|woff2?|ttf|png|jpe?g|svg|webp|gif|ico)$/i.test(x.pathname)) return;
      if (/google|facebook|doubleclick|analytics|sentry|tiktok|bing|clarity/i.test(x.host)) return;
      var k = x.host + x.pathname.replace(/[0-9a-f]{16,}|\d{5,}/gi, '{id}');
      if (vis[k]) { vis[k].vezes++; return; }
      if (out.pedidos.length < 60) out.pedidos.push(vis[k] = { k: molde(n), vezes: 1 });
    });
    out.titulo = lim(document.title, 100);
    out.temJsToken = !!(window.jsToken || (window.locals && window.locals.jsToken) || /[?&]jsToken=/.test(todos.join(' ')));
    out.pronto = true;
  }

  acharVideo(pastaAberta(), 0).then(function (v) {
    var visto = ultimo(/\/(api|share)\/streaming/), fila = Promise.resolve();
    if (visto) fila = pegar(visto.href).then(function (r) { resumirVideo('(o que a página abriu)', visto.href, r, true); });
    return fila.then(function () {
      if (!v || !v.path) return null;
      var u = visto && /\/api\//.test(visto.pathname) ? new URL(visto.href) : url('/api/streaming?app_id=250528&web=1&channel=dubox&clienttype=0&type=M3U8_AUTO_480');
      u.searchParams.set('path', v.path);
      return pegar(u.href).then(function (r) { resumirVideo(v.server_filename, u.href, r, false); });
    });
  }).catch(function (e) { out.erro = String(e && e.message || e); }).then(terminar);
})
