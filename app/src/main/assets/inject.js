/*
 * Meu Player — player próprio em tela cheia para os vídeos do site.
 *
 * Quando um vídeo da página começa a tocar, ele é levado para dentro de um
 * player isolado (Shadow DOM: o CSS do site não interfere e vice-versa).
 * Ao fechar, o vídeo volta exatamente para onde estava, pausado.
 *
 * Gestos: toque = mostra/oculta controles · toque duplo nas laterais = ±10 s
 * (toques seguidos acumulam) · toque duplo no meio = play/pausa ·
 * segurar = 2x enquanto estiver pressionado.
 */
(function () {
  'use strict';
  if (window.__mp) return;

  var App = window.MeuPlayerApp;
  function app(metodo, arg) {
    try {
      if (App && typeof App[metodo] === 'function') {
        if (arg === undefined) App[metodo](); else App[metodo](arg);
      }
    } catch (e) {}
  }

  var VELS = [0.5, 0.75, 1, 1.25, 1.5, 1.75, 2];
  function lerVel() {
    try {
      var v = parseFloat(localStorage.getItem('mp_vel'));
      return VELS.indexOf(v) >= 0 ? v : 1;
    } catch (e) { return 1; }
  }
  function salvarVel(v) { try { localStorage.setItem('mp_vel', String(v)); } catch (e) {} }

  function svg(d, extra) {
    return '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="' + d + '"/>' + (extra || '') + '</svg>';
  }
  var P_REPLAY = 'M12 5V1L7 6l5 5V7c3.31 0 6 2.69 6 6s-2.69 6-6 6-6-2.69-6-6H4c0 4.42 3.58 8 8 8s8-3.58 8-8-3.58-8-8-8z';
  var DEZ = '<text x="12" y="16.2" text-anchor="middle" font-size="6.5" font-weight="700" fill="#fff" font-family="sans-serif">10</text>';
  var IC = {
    play: svg('M8 5v14l11-7z'),
    pausa: svg('M6 19h4V5H6v14zm8-14v14h4V5h-4z'),
    repetir: svg(P_REPLAY),
    voltar: svg(P_REPLAY, DEZ),
    avancar: '<svg viewBox="0 0 24 24" aria-hidden="true"><g transform="translate(24 0) scale(-1 1)"><path d="' + P_REPLAY + '"/></g>' + DEZ + '</svg>',
    fechar: svg('M20 11H7.83l5.59-5.59L12 4l-8 8 8 8 1.41-1.41L7.83 13H20v-2z'),
    girar: svg('M16.48 2.52c3.27 1.55 5.61 4.72 5.97 8.48h1.5C23.44 4.84 18.29 0 12 0l-.66.03 3.81 3.81 1.33-1.32zm-6.25-.77c-.59-.59-1.54-.59-2.12 0L1.75 8.11c-.59.59-.59 1.54 0 2.12l12.02 12.02c.59.59 1.54.59 2.12 0l6.36-6.36c.59-.59.59-1.54 0-2.12L10.23 1.75zm4.6 19.44L2.81 9.17l6.36-6.36 12.02 12.02-6.36 6.36zm-7.31.29C4.25 19.94 1.91 16.76 1.55 13H.05C.56 19.16 5.71 24 12 24l.66-.03-3.81-3.81-1.33 1.32z'),
    baixar: svg('M5 20h14v-2H5v2zM19 9h-4V3H9v6H5l7 7 7-7z'),
    ajuste: svg('M19 12h-2v3h-3v2h5v-5zM7 9h3V7H5v5h2V9zm14-6H3c-1.1 0-2 .9-2 2v14c0 1.1.9 2 2 2h18c1.1 0 2-.9 2-2V5c0-1.1-.9-2-2-2zm0 16.01H3V4.99h18v14.02z')
  };

  var CSS = [
    ':host{all:initial}',
    '*{box-sizing:border-box;margin:0;padding:0;-webkit-tap-highlight-color:transparent;font-family:Roboto,system-ui,sans-serif}',
    '.mp{position:absolute;top:0;left:0;right:0;bottom:0;background:#000;color:#fff;overflow:hidden;user-select:none;-webkit-user-select:none;touch-action:none;overscroll-behavior:none}',
    '.palco{position:absolute;top:0;left:0;right:0;bottom:0;display:flex;align-items:center;justify-content:center}',
    '.palco video{width:100%!important;height:100%!important;max-width:none!important;max-height:none!important;object-fit:contain!important;background:#000!important;position:static!important;transform:none!important;display:block!important;opacity:1!important;visibility:visible!important;margin:0!important;border:0!important}',
    '.mp.preencher .palco video{object-fit:cover!important}',
    '.toque{position:absolute;top:0;left:0;right:0;bottom:0}',
    '.ui{position:absolute;top:0;left:0;right:0;bottom:0;pointer-events:none;opacity:1;transition:opacity .2s}',
    '.ui.oculta{opacity:0}',
    '.ui.oculta *{pointer-events:none!important}',
    'button{pointer-events:auto;background:none;border:0;color:#fff;display:inline-flex;align-items:center;justify-content:center;border-radius:50%;cursor:pointer;outline:none}',
    'button:active{background:rgba(255,255,255,.18)}',
    'button svg{fill:#fff;display:block}',
    '.topo{position:absolute;top:0;left:0;right:0;display:flex;align-items:center;gap:2px;padding:6px 16px 28px 6px;background:linear-gradient(rgba(0,0,0,.75),rgba(0,0,0,0))}',
    '.ic{width:46px;height:46px;flex:none}',
    '.ic svg{width:26px;height:26px}',
    '.titulo{flex:1;min-width:0;font-size:15px;font-weight:500;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;padding:0 6px}',
    '.res{flex:none;height:28px;font-size:12px;font-weight:700;padding:0 8px;border:1.5px solid rgba(255,255,255,.85);border-radius:6px;margin:0 6px;letter-spacing:.3px}','.res.fixa{border-color:#3ea6ff;color:#3ea6ff}','.vel{flex:none;height:34px;padding:0 14px;border-radius:17px;font-size:14px;font-weight:600;background:rgba(255,255,255,.14);margin-left:4px}',
    '.centro{position:absolute;top:50%;left:50%;transform:translate(-50%,-50%);display:flex;align-items:center;gap:44px}',
    '.seek{width:58px;height:58px}',
    '.seek svg{width:38px;height:38px}',
    '.play{width:76px;height:76px;background:rgba(0,0,0,.45)}',
    '.play svg{width:46px;height:46px}',
    '.mp.carregando .play{visibility:hidden}',
    '.base{position:absolute;left:0;right:0;bottom:0;display:flex;align-items:center;gap:8px;padding:28px 10px 8px 16px;background:linear-gradient(rgba(0,0,0,0),rgba(0,0,0,.8))}',
    '.tempo{flex:none;font-size:13px;font-variant-numeric:tabular-nums;min-width:42px;text-align:center}',
    'input.barra{-webkit-appearance:none;appearance:none;flex:1;min-width:0;height:32px;background:transparent;pointer-events:auto;outline:none}',
    'input.barra::-webkit-slider-runnable-track{height:4px;border-radius:2px;background:linear-gradient(to right,#3ea6ff 0,#3ea6ff var(--p,0%),rgba(255,255,255,.6) var(--p,0%),rgba(255,255,255,.6) var(--b,0%),rgba(255,255,255,.25) var(--b,0%))}',
    'input.barra::-webkit-slider-thumb{-webkit-appearance:none;width:16px;height:16px;border-radius:50%;background:#3ea6ff;margin-top:-6px;border:0}',
    'input.barra:active::-webkit-slider-thumb{transform:scale(1.3)}',
    '.flash{position:absolute;top:0;bottom:0;width:36%;display:flex;align-items:center;justify-content:center;font-size:16px;font-weight:600;background:rgba(255,255,255,.1);opacity:0;transition:opacity .25s;pointer-events:none}',
    '.flash.on{opacity:1}',
    '.esq{left:0;border-radius:0 50% 50% 0/0 50% 50% 0}',
    '.dir{right:0;border-radius:50% 0 0 50%/50% 0 0 50%}',
    '.turbo{position:absolute;top:18px;left:50%;transform:translateX(-50%);background:rgba(0,0,0,.65);padding:6px 16px;border-radius:16px;font-size:14px;font-weight:600;display:none;pointer-events:none}',
    '.turbo.on{display:block}',
    '.load{position:absolute;top:50%;left:50%;width:56px;height:56px;margin:-28px 0 0 -28px;border:4px solid rgba(255,255,255,.25);border-top-color:#fff;border-radius:50%;animation:gira .9s linear infinite;display:none;pointer-events:none}',
    '.mp.carregando .load{display:block}',
    '@keyframes gira{to{transform:rotate(360deg)}}',
    '.menu{position:absolute;top:0;left:0;right:0;bottom:0;background:rgba(0,0,0,.55);display:none;align-items:center;justify-content:center}',
    '.menu.on{display:flex}',
    '.caixa{background:#212121;border-radius:14px;padding:8px;min-width:220px;max-height:90%;overflow:auto}',
    '.caixa h4{font-size:13px;font-weight:500;color:#aaa;padding:8px 14px 6px}',
    '.op{display:flex;width:100%;height:44px;border-radius:8px;justify-content:flex-start;padding:0 14px;font-size:16px}',
    '.op.sel{color:#3ea6ff;font-weight:700}'
  ].join('');

  var HTML =
    '<div class="mp">' +
      '<div class="palco"></div>' +
      '<div class="toque"></div>' +
      '<div class="flash esq"></div><div class="flash dir"></div>' +
      '<div class="turbo">2x ▶▶</div>' +
      '<div class="load"></div>' +
      '<div class="ui">' +
        '<div class="topo">' +
          '<button class="ic fechar" aria-label="Fechar">' + IC.fechar + '</button>' +
          '<div class="titulo"></div>' +
          '<button class="res" aria-label="Qualidade">…</button>' +
          '<button class="ic baixar" aria-label="Baixar vídeo">' + IC.baixar + '</button>' +
          '<button class="ic ajuste" aria-label="Preencher tela">' + IC.ajuste + '</button>' +
          '<button class="vel" aria-label="Velocidade">1x</button>' +
        '</div>' +
        '<div class="centro">' +
          '<button class="seek volta" aria-label="Voltar 10 segundos">' + IC.voltar + '</button>' +
          '<button class="play" aria-label="Reproduzir">' + IC.play + '</button>' +
          '<button class="seek avanca" aria-label="Avançar 10 segundos">' + IC.avancar + '</button>' +
        '</div>' +
        '<div class="base">' +
          '<span class="tempo atual">0:00</span>' +
          '<input class="barra" type="range" min="0" max="1000" step="1" value="0">' +
          '<span class="tempo total">0:00</span>' +
          '<button class="ic girar" aria-label="Girar tela">' + IC.girar + '</button>' +
        '</div>' +
      '</div>' +
      '<div class="menu"><div class="caixa"><h4 class="menutit">Velocidade</h4><div class="opcoes"></div></div></div>' +
    '</div>';

  var host = null, $ = {};
  var video = null, marcador = null, estiloOrig = null, controlsOrig = false, overflowOrig = '';
  var aberto = false, paisagem = true, arrastando = false, turbo = false, velAntesTurbo = 1;
  var timerUi = null, timerToque = null, timerTurbo = null, timerFlash = null;
  var ultimoToque = 0, ultimoLado = null, seqAte = 0, acc = 0, accLado = null;
  var ouvintes = [];

  function fmt(s) {
    if (!isFinite(s) || s < 0) s = 0;
    s = Math.floor(s);
    var h = Math.floor(s / 3600), m = Math.floor(s % 3600 / 60), x = s % 60;
    var mm = h ? (m < 10 ? '0' : '') + m : String(m);
    return (h ? h + ':' : '') + mm + ':' + (x < 10 ? '0' : '') + x;
  }
  function fmtVel(v) { return String(v).replace('.', ','); }
  function dur() { var d = video ? video.duration : 0; return isFinite(d) && d > 0 ? d : 0; }

  function montar() {
    if (host && host.isConnected) return;
    host = document.createElement('div');
    host.setAttribute('data-meu-player', '');
    host.style.cssText = 'all:initial;position:fixed;top:0;left:0;right:0;bottom:0;z-index:2147483647;display:none;';
    var sr = host.attachShadow({ mode: 'closed' });
    sr.innerHTML = '<style>' + CSS + '</style>' + HTML;
    ['mp', 'palco', 'toque', 'ui', 'titulo', 'fechar', 'ajuste', 'vel', 'volta', 'play', 'avanca',
     'baixar', 'res', 'atual', 'barra', 'total', 'girar', 'esq', 'dir', 'turbo', 'menu', 'opcoes', 'menutit'
    ].forEach(function (c) { $[c] = sr.querySelector('.' + c); });
    document.documentElement.appendChild(host);
    ligarUi();
  }

  /* ---------- controles ---------- */

  function ligarUi() {
    $.fechar.onclick = fechar;
    $.play.onclick = function () { alternar(); agendarOcultar(); };
    $.volta.onclick = function () { pular(-10, false); agendarOcultar(); };
    $.avanca.onclick = function () { pular(10, false); agendarOcultar(); };
    $.vel.onclick = abrirMenu;
    $.res.onclick = abrirQualidades;
    $.menu.onclick = function (e) { if (e.target === $.menu) fecharMenu(); };
    $.baixar.onclick = function () {
      if (!video) return;
      try {
        if (App && App.baixarVideo) App.baixarVideo(video.currentSrc || video.src || '', $.titulo.textContent || document.title || 'videoaula');
      } catch (e) {}
      agendarOcultar();
    };
    $.ajuste.onclick = function () { $.mp.classList.toggle('preencher'); agendarOcultar(); };
    $.girar.onclick = function () { paisagem = !paisagem; app('girar', paisagem); agendarOcultar(); };

    $.barra.addEventListener('input', function () {
      arrastando = true;
      mostrarUi(true);
      $.atual.textContent = fmt($.barra.value / 1000 * dur());
      $.barra.style.setProperty('--p', ($.barra.value / 10) + '%');
    });
    $.barra.addEventListener('change', function () {
      if (video && dur()) video.currentTime = $.barra.value / 1000 * dur();
      arrastando = false;
      agendarOcultar();
    });

    $.toque.addEventListener('pointerdown', function () {
      clearTimeout(timerTurbo);
      timerTurbo = setTimeout(function () {
        if (!video || video.paused) return;
        turbo = true;
        velAntesTurbo = video.playbackRate;
        video.playbackRate = 2;
        $.turbo.classList.add('on');
      }, 500);
    });
    $.toque.addEventListener('pointercancel', fimTurbo);
    $.toque.addEventListener('pointerup', function (e) {
      var eraTurbo = turbo;
      fimTurbo();
      if (eraTurbo || !video) return;

      var r = $.toque.getBoundingClientRect();
      var x = (e.clientX - r.left) / r.width;
      var lado = x < 0.35 ? 'esq' : (x > 0.65 ? 'dir' : 'meio');
      var agora = Date.now();
      var duplo = agora - ultimoToque < 300 && lado === ultimoLado;

      if (lado !== 'meio' && (duplo || (agora < seqAte && lado === accLado))) {
        clearTimeout(timerToque);
        pular(lado === 'esq' ? -10 : 10, true);
        seqAte = agora + 700;
        ultimoToque = 0;
        return;
      }
      if (lado === 'meio' && duplo) {
        clearTimeout(timerToque);
        alternar();
        ultimoToque = 0;
        return;
      }
      ultimoToque = agora;
      ultimoLado = lado;
      clearTimeout(timerToque);
      timerToque = setTimeout(alternarUi, 300);
    });
  }

  function fimTurbo() {
    clearTimeout(timerTurbo);
    if (turbo) {
      turbo = false;
      if (video) video.playbackRate = velAntesTurbo;
      $.turbo.classList.remove('on');
    }
  }

  function alternar() {
    if (!video) return;
    if (video.paused || video.ended) {
      var p = video.play();
      if (p && p.catch) p.catch(function () {});
    } else {
      video.pause();
    }
  }

  function pular(s, comFlash) {
    if (!video) return;
    var d = dur(), t = video.currentTime + s;
    if (d) t = Math.min(t, d - 0.25);
    video.currentTime = Math.max(0, t);
    if (comFlash) {
      var lado = s < 0 ? 'esq' : 'dir';
      acc = (accLado === lado && $[lado].classList.contains('on')) ? acc + Math.abs(s) : Math.abs(s);
      accLado = lado;
      $.esq.classList.remove('on');
      $.dir.classList.remove('on');
      $[lado].textContent = lado === 'esq' ? '« ' + acc + ' s' : acc + ' s »';
      $[lado].classList.add('on');
      clearTimeout(timerUi);
      $.ui.classList.add('oculta');
      clearTimeout(timerFlash);
      timerFlash = setTimeout(function () { $[lado].classList.remove('on'); }, 650);
    }
    atualizarTempo();
  }

  function mostrarUi(fixo) {
    $.ui.classList.remove('oculta');
    clearTimeout(timerUi);
    if (!fixo) agendarOcultar();
  }
  function ocultarUi() {
    if (!video || video.paused || arrastando || $.menu.classList.contains('on')) return;
    $.ui.classList.add('oculta');
  }
  function agendarOcultar() {
    clearTimeout(timerUi);
    timerUi = setTimeout(ocultarUi, 3000);
  }
  function alternarUi() {
    if ($.ui.classList.contains('oculta')) mostrarUi();
    else { clearTimeout(timerUi); $.ui.classList.add('oculta'); if (video && video.paused) mostrarUi(true); }
  }

  function menu(titulo, itens) {
    $.menutit.textContent = titulo;
    $.opcoes.innerHTML = '';
    itens.forEach(function (it) {
      var b = document.createElement('button');
      b.className = 'op' + (it.sel ? ' sel' : '');
      b.textContent = it.rotulo;
      if (it.acao) b.onclick = function () { fecharMenu(); it.acao(); };
      else b.disabled = true;
      $.opcoes.appendChild(b);
    });
    $.menu.classList.add('on');
    mostrarUi(true);
  }

  function abrirMenu() {
    var atual = video ? video.playbackRate : 1;
    menu('Velocidade', VELS.map(function (v) {
      return {
        rotulo: v === 1 ? 'Normal' : fmtVel(v) + 'x',
        sel: Math.abs(v - atual) < 0.01,
        acao: function () { if (video) video.playbackRate = v; }
      };
    }));
  }

  /* ---------- qualidade ---------- */

  var alvoQualidade = 0; // 0 = automática

  function abrirQualidades() {
    if (!video) return;
    if (!App || typeof App.listarQualidades !== 'function') return;
    menu('Qualidade', [{ rotulo: 'Carregando…' }]);
    try { App.listarQualidades(video.currentSrc || video.src || '', $.titulo.textContent || ''); } catch (e) {}
  }

  // Chamado pelo app com a lista de qualidades: [{altura, largura, rotulo}], alvo atual.
  function receberQualidades(lista, alvo) {
    alvoQualidade = alvo || 0;
    if (!$.menu.classList.contains('on')) return;
    if (!lista || !lista.length) {
      menu('Qualidade', [{ rotulo: 'Este vídeo tem uma qualidade só' }]);
      return;
    }
    var itens = [{
      rotulo: 'Automática',
      sel: !alvoQualidade,
      acao: function () { trocarQualidade(0); }
    }];
    lista.forEach(function (q) {
      itens.push({
        rotulo: q.rotulo,
        sel: alvoQualidade === q.altura,
        acao: function () { trocarQualidade(q.altura); }
      });
    });
    menu('Qualidade', itens);
  }

  // A qualidade é aplicada recarregando a página e voltando ao mesmo ponto do vídeo.
  function trocarQualidade(altura) {
    if (!video || altura === alvoQualidade) return;
    // posição do vídeo na página (ele está dentro do player, então usamos o marcador)
    var pos = 0;
    if (marcador) {
      var todos = document.querySelectorAll('video');
      for (var i = 0; i < todos.length; i++) {
        if (todos[i].compareDocumentPosition(marcador) & Node.DOCUMENT_POSITION_PRECEDING) pos++;
      }
    }
    try {
      sessionStorage.setItem('mp_retomar', JSON.stringify({
        href: location.href, t: video.currentTime || 0, idx: pos, ts: Date.now()
      }));
    } catch (e) {}
    try { App.definirQualidade(altura); } catch (e) {}
    fechar();
    location.reload();
  }

  // Depois de recarregar: volta ao vídeo e ao ponto onde estava.
  function retomar() {
    var dado = null;
    try {
      dado = JSON.parse(sessionStorage.getItem('mp_retomar') || 'null');
      sessionStorage.removeItem('mp_retomar');
    } catch (e) {}
    if (!dado || dado.href !== location.href || Date.now() - dado.ts > 120000) return;
    var tentativas = 0, avisou = false;
    var timer = setInterval(function () {
      var v = document.querySelectorAll('video')[dado.idx];
      if (++tentativas > 60) { clearInterval(timer); return; }
      if (!v) return;
      clearInterval(timer);
      var posicionar = function () {
        try { if (dado.t > 1 && Math.abs(v.currentTime - dado.t) > 2) v.currentTime = dado.t; } catch (e) {}
      };
      v.addEventListener('loadedmetadata', posicionar, { once: true });
      v.addEventListener('play', function () { if (v.readyState >= 1) posicionar(); }, { once: true });
      if (v.readyState >= 1) posicionar();
      var p = v.play();
      if (p && p.catch) p.catch(function () {
        if (!avisou) { avisou = true; app('aviso', 'Toque no play para continuar de onde parou'); }
      });
    }, 500);
  }

  function fecharMenu() {
    if (!$.menu) return;
    $.menu.classList.remove('on');
    agendarOcultar();
  }

  /* ---------- estado do vídeo ---------- */

  function atualizarTempo() {
    if (!video) return;
    var d = dur(), t = video.currentTime || 0;
    $.total.textContent = fmt(d);
    if (!arrastando) {
      $.atual.textContent = fmt(t);
      var p = d ? t / d * 100 : 0;
      $.barra.value = Math.round(p * 10);
      $.barra.style.setProperty('--p', p + '%');
    }
    var b = 0, br = video.buffered;
    for (var i = 0; br && i < br.length; i++) {
      if (br.start(i) <= t + 0.5 && br.end(i) >= t) { b = br.end(i); break; }
    }
    $.barra.style.setProperty('--b', (d ? b / d * 100 : 0) + '%');
  }

  /* ---------- reprodução em segundo plano (notificação) ---------- */

  var ultimoRelato = 0;
  function relatar(forcar) {
    if (!video || !App || typeof App.estadoMidia !== 'function') return;
    var agora = Date.now();
    if (!forcar && agora - ultimoRelato < 5000) return;
    ultimoRelato = agora;
    try {
      App.estadoMidia(JSON.stringify({
        tocando: !video.paused && !video.ended,
        pos: Math.round((video.currentTime || 0) * 1000),
        dur: Math.round(dur() * 1000),
        vel: video.playbackRate || 1,
        titulo: $.titulo.textContent || document.title || 'Aula'
      }));
    } catch (e) {}
  }

  function comando(c, arg) {
    if (!video) return;
    if (c === 'play') { var p = video.play(); if (p && p.catch) p.catch(function () {}); }
    else if (c === 'pause') video.pause();
    else if (c === 'toggle') alternar();
    else if (c === 'rew') pular(-10, false);
    else if (c === 'ff') pular(10, false);
    else if (c === 'seek') { video.currentTime = Math.max(0, (arg || 0) / 1000); }
    relatar(true);
  }

  function onEstado() {
    if (!video) return;
    relatar(true);
    var parado = video.paused || video.ended;
    $.play.innerHTML = video.ended ? IC.repetir : (parado ? IC.play : IC.pausa);
    $.play.setAttribute('aria-label', parado ? 'Reproduzir' : 'Pausar');
    app('telaLigada', !parado);
    if (parado) { carregando(false); mostrarUi(true); } else agendarOcultar();
  }

  function carregando(sim) { $.mp.classList.toggle('carregando', !!sim); }

  function atualizarRes() {
    if (!video) return;
    var h = video.videoHeight, w = video.videoWidth;
    var lado = Math.min(w, h);
    $.res.textContent = h ? (lado >= 2000 ? '4K' : lado + 'p') : 'Auto';
    $.res.classList.toggle('fixa', !!alvoQualidade);
    $.res.title = w && h ? w + '×' + h : '';
  }

  function atualizarVel() {
    if (!video) return;
    var v = video.playbackRate;
    $.vel.textContent = fmtVel(v) + 'x';
    if (!turbo && VELS.indexOf(v) >= 0) salvarVel(v);
  }

  function ligar(v) {
    var h = {
      play: onEstado, pause: onEstado, ended: onEstado,
      timeupdate: function () { atualizarTempo(); relatar(false); },
      progress: atualizarTempo,
      durationchange: atualizarTempo,
      loadedmetadata: function () { atualizarTempo(); atualizarRes(); },
      waiting: function () { carregando(true); },
      seeking: function () { if (!video.paused) carregando(true); },
      playing: function () { carregando(false); },
      canplay: function () { carregando(false); },
      seeked: function () { carregando(false); relatar(true); },
      ratechange: function () { atualizarVel(); relatar(true); },
      resize: atualizarRes
    };
    Object.keys(h).forEach(function (k) {
      v.addEventListener(k, h[k]);
      ouvintes.push([k, h[k]]);
    });
  }
  function desligar(v) {
    ouvintes.forEach(function (o) { v.removeEventListener(o[0], o[1]); });
    ouvintes = [];
  }

  function tituloPara(no) {
    var hs = document.querySelectorAll('h1,h2,h3,h4'), t = '';
    for (var i = 0; i < hs.length; i++) {
      if (hs[i].compareDocumentPosition(no) & Node.DOCUMENT_POSITION_FOLLOWING) t = hs[i].textContent;
    }
    return (t || document.title || '').replace(/\s+/g, ' ').trim();
  }

  /* ---------- abrir / fechar ---------- */

  function abrir(v) {
    if (aberto || !v || !v.parentNode) return;
    montar();
    aberto = true;
    video = v;

    marcador = document.createComment('meu-player');
    v.parentNode.insertBefore(marcador, v);
    $.titulo.textContent = tituloPara(marcador);

    estiloOrig = v.getAttribute('style');
    controlsOrig = v.controls;
    v.controls = false;
    v.removeAttribute('style');
    v.setAttribute('playsinline', '');
    $.palco.appendChild(v); // mover não interrompe a reprodução

    $.mp.classList.remove('preencher');
    host.style.display = 'block';
    overflowOrig = document.documentElement.style.overflow;
    document.documentElement.style.overflow = 'hidden';

    ligar(v);
    var vel = lerVel();
    if (Math.abs(v.playbackRate - vel) > 0.01) v.playbackRate = vel;

    paisagem = !(v.videoWidth && v.videoHeight > v.videoWidth);
    app('playerAberto', true);
    if (!paisagem) app('girar', false);

    onEstado();
    atualizarTempo();
    atualizarVel();
    atualizarRes();
    mostrarUi();
  }

  function fechar() {
    if (!aberto) return;
    fimTurbo();
    fecharMenu();
    clearTimeout(timerUi);
    clearTimeout(timerToque);
    aberto = false;

    var v = video;
    video = null;
    desligar(v);
    try { v.pause(); } catch (e) {}
    v.controls = controlsOrig;
    if (estiloOrig === null) v.removeAttribute('style'); else v.setAttribute('style', estiloOrig);
    if (marcador && marcador.parentNode) marcador.parentNode.replaceChild(v, marcador);
    else if (v.parentNode) v.parentNode.removeChild(v);
    marcador = null;

    host.style.display = 'none';
    carregando(false);
    document.documentElement.style.overflow = overflowOrig;
    app('telaLigada', false);
    app('playerAberto', false);
    try { if (App && App.estadoMidia) App.estadoMidia('{"fechado":true}'); } catch (e) {}
  }

  // A página sempre se considera visível: assim o site não pausa a aula
  // quando a tela apaga ou o app vai para segundo plano.
  (function sempreVisivel() {
    try {
      Object.defineProperty(document, 'hidden', { configurable: true, get: function () { return false; } });
      Object.defineProperty(document, 'visibilityState', { configurable: true, get: function () { return 'visible'; } });
      Object.defineProperty(document, 'webkitHidden', { configurable: true, get: function () { return false; } });
      ['visibilitychange', 'webkitvisibilitychange', 'pagehide', 'blur'].forEach(function (ev) {
        window.addEventListener(ev, function (e) {
          if (aberto) e.stopImmediatePropagation();
        }, true);
      });
    } catch (e) {}
  })();

  // Avisa o app quando a página (ou uma área interna dela) rola: mostra a barra de navegação.
  (function avisarRolagem() {
    var ultimo = 0;
    function rolou() {
      var agora = Date.now();
      if (aberto || agora - ultimo < 350) return;
      ultimo = agora;
      app('rolou');
    }
    window.addEventListener('scroll', rolou, { passive: true, capture: true });
    document.addEventListener('scroll', rolou, { passive: true, capture: true });
    window.addEventListener('wheel', rolou, { passive: true });
  })();

  // Trava o zoom da página: com zoom a tela "anda" e sai do enquadramento.
  (function travarZoom() {
    try {
      var conteudo = 'width=device-width, initial-scale=1, maximum-scale=1, user-scalable=no, viewport-fit=cover';
      var m = document.querySelector('meta[name="viewport"]');
      if (!m) {
        m = document.createElement('meta');
        m.name = 'viewport';
        (document.head || document.documentElement).appendChild(m);
      }
      if (m.content !== conteudo) m.content = conteudo;
      document.documentElement.style.overflowX = 'hidden';
    } catch (e) {}
  })();

  // Abre o player sempre que um vídeo da página começar a tocar.
  // (Eventos de mídia não borbulham, mas passam pela fase de captura.)
  document.addEventListener('play', function (e) {
    var v = e.target;
    if (aberto || !v || v.tagName !== 'VIDEO') return;
    abrir(v);
  }, true);

  try { alvoQualidade = (App && App.qualidadeAtual) ? (App.qualidadeAtual() | 0) : 0; } catch (e) {}
  retomar();

  window.__mp = {
    abrir: abrir,
    fechar: fechar,
    qualidades: receberQualidades,
    comando: comando,
    video: function () { return video; },
    aberto: function () { return aberto; }
  };
})();
