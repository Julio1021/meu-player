// Complementos para navegador interno antigo (ex.: WebView 91 travado pelo fabricante).
// Cada um só entra se o comando faltar; em navegador atualizado, nada muda.
(function () {
  'use strict';
  if (window.__mpComplementos) return;
  window.__mpComplementos = true;

  var adicionados = 0;
  function def(obj, nome, valor) {
    if (!obj || nome in obj) return;
    try { Object.defineProperty(obj, nome, { value: valor, writable: true, configurable: true, enumerable: false }); adicionados++; } catch (e) {}
  }
  function inteiro(n) { n = Math.trunc(+n) || 0; return n; }

  // .at() — Chrome 92 (o que quebrou o CJ)
  function at(i) {
    var o = Object(this), len = o.length >>> 0, k = inteiro(i);
    if (k < 0) k += len;
    return (k < 0 || k >= len) ? undefined : (typeof this === 'string' ? this.charAt(k) : o[k]);
  }
  def(Array.prototype, 'at', at);
  def(String.prototype, 'at', function (i) { return at.call(String(this), i); });

  // tipos de lista numérica (Uint8Array…): mesmo protótipo base
  var Tipada = typeof Uint8Array !== 'undefined' ? Object.getPrototypeOf(Uint8Array.prototype) : null;
  if (Tipada) def(Tipada, 'at', at);

  // Object.hasOwn — Chrome 93
  def(Object, 'hasOwn', function (o, p) {
    if (o == null) throw new TypeError('Cannot convert undefined or null to object');
    return Object.prototype.hasOwnProperty.call(Object(o), p);
  });

  // findLast / findLastIndex — Chrome 97
  function findLastIndex(fn, ctx) {
    var o = Object(this), i = (o.length >>> 0) - 1;
    for (; i >= 0; i--) if (fn.call(ctx, o[i], i, o)) return i;
    return -1;
  }
  function findLast(fn, ctx) { var i = findLastIndex.call(this, fn, ctx); return i < 0 ? undefined : Object(this)[i]; }
  def(Array.prototype, 'findLastIndex', findLastIndex);
  def(Array.prototype, 'findLast', findLast);
  if (Tipada) { def(Tipada, 'findLastIndex', findLastIndex); def(Tipada, 'findLast', findLast); }

  // cópias sem alterar a lista — Chrome 110
  def(Array.prototype, 'toReversed', function () { return Array.prototype.slice.call(this).reverse(); });
  def(Array.prototype, 'toSorted', function (fn) {
    if (fn !== undefined && typeof fn !== 'function') throw new TypeError('The comparison function must be either a function or undefined');
    return Array.prototype.slice.call(this).sort(fn);
  });
  def(Array.prototype, 'toSpliced', function () {
    var c = Array.prototype.slice.call(this); Array.prototype.splice.apply(c, arguments); return c;
  });
  def(Array.prototype, 'with', function (i, v) {
    var c = Array.prototype.slice.call(this), k = inteiro(i);
    if (k < 0) k += c.length;
    if (k < 0 || k >= c.length) throw new RangeError('Invalid index : ' + i);
    c[k] = v; return c;
  });

  // Object.groupBy / Map.groupBy — Chrome 117
  def(Object, 'groupBy', function (itens, fn) {
    var r = Object.create(null), i = 0;
    for (var it of itens) { var k = fn(it, i++); (r[k] || (r[k] = [])).push(it); }
    return r;
  });
  if (typeof Map !== 'undefined') def(Map, 'groupBy', function (itens, fn) {
    var r = new Map(), i = 0;
    for (var it of itens) { var k = fn(it, i++); if (!r.has(k)) r.set(k, []); r.get(k).push(it); }
    return r;
  });

  // Promise.withResolvers — Chrome 119
  def(Promise, 'withResolvers', function () {
    var a, b, p = new this(function (r, j) { a = r; b = j; });
    return { promise: p, resolve: a, reject: b };
  });

  // structuredClone — Chrome 98 (cópia profunda dos tipos comuns, com referências circulares)
  if (typeof window.structuredClone !== 'function') {
    def(window, 'structuredClone', function (valor) {
      var vistos = new Map();
      function copiar(v) {
        if (v === null || typeof v !== 'object') {
          if (typeof v === 'function' || typeof v === 'symbol') throw new DOMException('could not be cloned', 'DataCloneError');
          return v;
        }
        if (vistos.has(v)) return vistos.get(v);
        var r;
        if (v instanceof Date) r = new Date(v.getTime());
        else if (v instanceof RegExp) r = new RegExp(v.source, v.flags);
        else if (typeof Blob !== 'undefined' && v instanceof Blob) r = v;
        else if (v instanceof ArrayBuffer) r = v.slice(0);
        else if (ArrayBuffer.isView(v)) r = new v.constructor(v.buffer.slice(0), v.byteOffset, v.byteLength / (v.BYTES_PER_ELEMENT || 1));
        else if (v instanceof Map) { r = new Map(); vistos.set(v, r); v.forEach(function (x, k) { r.set(copiar(k), copiar(x)); }); return r; }
        else if (v instanceof Set) { r = new Set(); vistos.set(v, r); v.forEach(function (x) { r.add(copiar(x)); }); return r; }
        else if (v instanceof Error) { r = new v.constructor(v.message); r.name = v.name; if (v.stack) r.stack = v.stack; }
        else if (v instanceof Boolean || v instanceof Number || v instanceof String) r = Object(v.valueOf());
        else if (Array.isArray(v)) { r = new Array(v.length); vistos.set(v, r); for (var i = 0; i < v.length; i++) if (i in v) r[i] = copiar(v[i]); return r; }
        else if (typeof Node !== 'undefined' && v instanceof Node) throw new DOMException('could not be cloned', 'DataCloneError');
        else { r = {}; vistos.set(v, r); Object.keys(v).forEach(function (k) { r[k] = copiar(v[k]); }); return r; }
        vistos.set(v, r);
        return r;
      }
      return copiar(valor);
    });
  }

  // crypto.randomUUID — Chrome 92
  if (window.crypto && typeof crypto.getRandomValues === 'function' && typeof crypto.randomUUID !== 'function') {
    def(Object.getPrototypeOf(crypto), 'randomUUID', function () {
      var b = crypto.getRandomValues(new Uint8Array(16));
      b[6] = (b[6] & 0x0f) | 0x40; b[8] = (b[8] & 0x3f) | 0x80;
      var h = Array.prototype.map.call(b, function (x) { return (x + 256).toString(16).slice(1); }).join('');
      return h.slice(0, 8) + '-' + h.slice(8, 12) + '-' + h.slice(12, 16) + '-' + h.slice(16, 20) + '-' + h.slice(20);
    });
  }

  // AbortSignal.timeout (Chrome 103) e AbortSignal.any (Chrome 116)
  if (typeof AbortSignal !== 'undefined' && typeof AbortController !== 'undefined') {
    def(AbortSignal, 'timeout', function (ms) {
      var c = new AbortController();
      setTimeout(function () { try { c.abort(new DOMException('signal timed out', 'TimeoutError')); } catch (e) { c.abort(); } }, ms);
      return c.signal;
    });
    def(AbortSignal, 'any', function (sinais) {
      var c = new AbortController();
      for (var s of sinais) {
        if (s.aborted) { c.abort(s.reason); return c.signal; }
        s.addEventListener('abort', function (ev) { if (!c.signal.aborted) c.abort(ev.target.reason); }, { once: true });
      }
      return c.signal;
    });
    if (!('throwIfAborted' in AbortSignal.prototype)) def(AbortSignal.prototype, 'throwIfAborted', function () {
      if (this.aborted) throw (this.reason !== undefined ? this.reason : new DOMException('signal is aborted without reason', 'AbortError'));
    });
  }

  // operações de conjuntos — Chrome 122
  if (typeof Set !== 'undefined') {
    var S = Set.prototype;
    def(S, 'union', function (o) { var r = new Set(this); o.keys ? Array.from(o.keys()).forEach(function (x) { r.add(x); }) : o.forEach(function (x) { r.add(x); }); return r; });
    def(S, 'intersection', function (o) { var r = new Set(); this.forEach(function (x) { if (o.has(x)) r.add(x); }); return r; });
    def(S, 'difference', function (o) { var r = new Set(); this.forEach(function (x) { if (!o.has(x)) r.add(x); }); return r; });
    def(S, 'symmetricDifference', function (o) { var r = new Set(this), self = this; Array.from(o.keys()).forEach(function (x) { if (self.has(x)) r.delete(x); else r.add(x); }); return r; });
    def(S, 'isSubsetOf', function (o) { var ok = true; this.forEach(function (x) { if (!o.has(x)) ok = false; }); return ok; });
    def(S, 'isSupersetOf', function (o) { var self = this; return Array.from(o.keys()).every(function (x) { return self.has(x); }); });
    def(S, 'isDisjointFrom', function (o) { var ok = true; this.forEach(function (x) { if (o.has(x)) ok = false; }); return ok; });
  }

  // String.prototype.isWellFormed / toWellFormed — Chrome 111
  def(String.prototype, 'isWellFormed', function () { return !/[\uD800-\uDBFF](?![\uDC00-\uDFFF])|(^|[^\uD800-\uDBFF])[\uDC00-\uDFFF]/.test(String(this)); });
  def(String.prototype, 'toWellFormed', function () { return String(this).replace(/[\uD800-\uDBFF](?![\uDC00-\uDFFF])|([^\uD800-\uDBFF]|^)[\uDC00-\uDFFF]/g, function (m, a) { return a === undefined ? '\uFFFD' : a + '\uFFFD'; }); });

  // avisa o app que os complementos estão ativos nesta página (só a página principal, para a Saúde)
  try {
    if (window.top === window && window.MeuPlayerApp && MeuPlayerApp.complementosAtivos)
      MeuPlayerApp.complementosAtivos(String(location.host || ''), adicionados);
  } catch (e) {}
})();
