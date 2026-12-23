/*
 * Roda em cada página do navegador moderno, antes dos scripts do site:
 *  - põe o espião do app na página (o mesmo da aba Site: espiao.js, em MP_ESPIAO) e a "ponte"
 *    window.MeuPlayerApp que ele usa (Direção, Qconcursos);
 *  - avalia na página o que o app pedir (como o navegador antigo fazia), devolvendo em JSON.
 */
(function () {
  if (window.__mpPagina) return; window.__mpPagina = true;
  var raiz = document.documentElement;
  function injetar(codigo) {
    try {
      var s = document.createElement('script');
      s.textContent = codigo;
      (document.head || document.documentElement).appendChild(s);
      s.remove();
    } catch (e) {}
  }
  var PONTE = "(function(){if(window.MeuPlayerApp)return;" +
    "function ev(m,a){try{document.dispatchEvent(new CustomEvent('mp-ponte',{detail:JSON.stringify({m:m,a:a})}));}catch(e){}}" +
    "window.MeuPlayerApp={direcaoPedido:function(j){ev('direcaoPedido',String(j));},materiaisQc:function(j){ev('materiaisQc',String(j));}," +
    "aviso:function(){},playerAberto:function(){}};})();";
  injetar(PONTE + '\n' + (typeof MP_ESPIAO === 'string' ? MP_ESPIAO : '') +
    "\n;try{document.documentElement.setAttribute('data-mp-espiao','1');}catch(e){}");
  var espiaoOk = raiz && raiz.getAttribute('data-mp-espiao') === '1';
  if (raiz) raiz.removeAttribute('data-mp-espiao');

  var porta = null;
  try { porta = browser.runtime.connect({ name: 'pagina' }); } catch (e) { return; }
  try { porta.postMessage({ tipo: 'espiao', ok: !!espiaoOk, site: location.hostname }); } catch (e) {}

  document.addEventListener('mp-ponte', function (e) {
    try { var d = JSON.parse(String(e.detail)); porta.postMessage({ tipo: 'ponte', metodo: String(d.m), dados: String(d.a) }); } catch (x) {}
  });

  porta.onMessage.addListener(function (m) {
    try {
      if (m.tipo === 'executar') { injetar(String(m.js)); return; }
      if (m.tipo !== 'avaliar') return;
      var chave = 'data-mpres-' + m.id, r = document.documentElement;
      injetar("try{document.documentElement.setAttribute('" + chave + "',JSON.stringify((" + m.js + "\n)));}" +
        "catch(e){document.documentElement.setAttribute('" + chave + "','null');}");
      var v = r.getAttribute(chave); r.removeAttribute(chave);
      porta.postMessage({ tipo: 'resultado', id: m.id, valor: v == null ? 'null' : v });
    } catch (e) { try { porta.postMessage({ tipo: 'resultado', id: m.id, valor: 'null' }); } catch (x) {} }
  });
})();
