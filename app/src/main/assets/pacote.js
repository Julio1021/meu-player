(function () {
  // Página de um pacote do Estratégia Concursos: as matérias são os links /app/dashboard/cursos/{número}.
  var RX = /\/app\/dashboard\/cursos\/(\d+)/;
  var TITULOS = 'h1,h2,h3,h4,h5,h6,[class*="title" i],[class*="titulo" i],[class*="nome" i],[class*="name" i]';
  var FORA = 'nav,aside,footer,[role="navigation"]';
  var BOTAO = /^(acessar|abrir|ver|entrar|continuar|iniciar|come[cç]ar|estudar|assistir|ir para|detalhes|saiba mais|visualizar|baixar)\b.{0,24}$/i;
  var NUMERO = /^(\d+([.,]\d+)?\s*(%|aulas?|v[ií]deos?|pdfs?|horas?|h|min)?(\s+(conclu|dispon|assist|de)\S*.*)?|novo|dispon[ií]vel|em andamento|conclu[ií]d[oa]|progresso|cursos?|aulas?|mat[eé]rias?|favorit\S*)$/i;
  var GERAL = /^(meus cursos|cursos|pacotes?|cursos do pacote|mat[eé]rias|disciplinas|dashboard|in[ií]cio|[aá]rea do aluno|ol[aá]([\s,!].*)?|bem[- ]vind.*|minhas matr[ií]culas|matr[ií]culas|filtr.*|buscar?.*|notifica.*|menu|carregando.*)$/i;
  function limpa(t) { return String(t || '').replace(/\s+/g, ' ').trim(); }
  function serve(t) { return t.length >= 3 && t.length <= 220 && !BOTAO.test(t) && !NUMERO.test(t); }
  function idDe(a) { var m = RX.exec(a.href || a.getAttribute('href') || ''); return m ? m[1] : null; }
  function textoDe(el) {
    // o título do cartão; sem ele, o primeiro texto que não seja botão nem contagem
    var hs = el.querySelectorAll(TITULOS), i, t;
    for (i = 0; i < hs.length; i++) { t = limpa(hs[i].textContent); if (serve(t)) return t; }
    var w = document.createTreeWalker(el, 4, null, false), n;
    while ((n = w.nextNode())) {
      if (/^(SCRIPT|STYLE)$/.test(n.parentNode.nodeName)) continue;
      t = limpa(n.nodeValue); if (serve(t)) return t;
    }
    return '';
  }
  function soDele(el, id) {
    var l = el.querySelectorAll('a[href]');
    for (var i = 0; i < l.length; i++) { var o = idDe(l[i]); if (o && o !== id) return false; }
    return true;
  }
  function nomeDe(a, id) {
    var t = textoDe(a); if (t) return t;
    t = limpa(a.getAttribute('aria-label') || a.title); if (serve(t)) return t;
    for (var p = a.parentElement, k = 0; p && p !== document.body && k < 7 && soDele(p, id); p = p.parentElement, k++) {
      t = textoDe(p); if (t) return t;
    }
    return '';
  }
  var ordem = [], nomes = {}, fora = 0, links = document.querySelectorAll('a[href]');
  for (var i = 0; i < links.length; i++) {
    var id = idDe(links[i]); if (!id) continue;
    if (links[i].closest(FORA)) { fora++; continue; }
    if (!(id in nomes)) { ordem.push(id); nomes[id] = ''; }
    if (!nomes[id]) nomes[id] = nomeDe(links[i], id);
  }
  function titulo() {
    var hs = document.querySelectorAll('h1,h2,h3');
    for (var i = 0; i < hs.length; i++) {
      var h = hs[i], t = limpa(h.textContent);
      if (h.closest(FORA) || h.closest('a') || h.querySelector('a[href*="/dashboard/cursos/"]') || GERAL.test(t) || !serve(t)) continue;
      var materia = false; for (var k in nomes) if (nomes[k] === t) materia = true;
      if (!materia) return t;
    }
    var d = limpa(document.title).split(/\s+[|–-]\s+Estrat[eé]gia/i)[0];
    return GERAL.test(d) || /^estrat[eé]gia/i.test(d) ? '' : d;
  }
  var resp = (window.__mpTodas || []).filter(function (r) {
    return /estrategiaconcursos/i.test(r.url) && /"(cursos|disciplinas|materias)"/i.test(r.texto || '');
  }).slice(-6).map(function (r) { return [r.url, r.texto]; });
  return JSON.stringify({ nome: titulo(), materias: ordem.map(function (id) { return { id: id, nome: nomes[id] }; }), fora: fora,
    resp: resp, pronta: document.readyState });
})()
