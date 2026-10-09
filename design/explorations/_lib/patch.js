/* Update-in-place for prototypes (CLAUDE.md, "Performance rules": never rebuild a container with innerHTML).
 *
 *   patch(el, html)   morphs el's children to match html. Unchanged nodes are kept; only text nodes and
 *                     attributes that differ are written, so a ticking number touches one text node and a
 *                     progress bar touches one style attribute. Focus, scroll and running CSS transitions
 *                     survive. Children keyed by data-key, data-k or id keep their identity when they reorder.
 *   put(el, html)     the same, but returns at once when html equals what el last received. Use it for
 *                     render functions that run on a timer and own their container outright.
 *   text(el, s)       sets textContent only when it differs.
 *
 * The html string is parsed into an inert <template>, never into the live document.
 */
(function (root) {
  const keyOf = (n) => (n.nodeType === 1 ? n.getAttribute('data-key') || n.getAttribute('data-k') || n.id || null : null);

  function morphNode(a, b) {
    if (a.nodeType !== 1) { if (a.nodeValue !== b.nodeValue) a.nodeValue = b.nodeValue; return; }
    const ba = b.attributes;
    for (let i = 0; i < ba.length; i++) { const { name, value } = ba[i]; if (a.getAttribute(name) !== value) a.setAttribute(name, value); }
    for (let i = a.attributes.length - 1; i >= 0; i--) { const n = a.attributes[i].name; if (!b.hasAttribute(n)) a.removeAttribute(n); }
    if (a.nodeName === 'INPUT' || a.nodeName === 'TEXTAREA') { const v = b.getAttribute('value') ?? ''; if (a.value !== v && document.activeElement !== a) a.value = v; }
    morphChildren(a, b);
  }

  function morphChildren(a, b) {
    let ac = a.firstChild;
    for (let bc = b.firstChild; bc; ) {
      const bn = bc.nextSibling, k = keyOf(bc);
      let match = null;
      if (k) { for (let x = ac; x; x = x.nextSibling) if (x.nodeName === bc.nodeName && keyOf(x) === k) { match = x; break; } }
      else if (ac && !keyOf(ac) && ac.nodeType === bc.nodeType && ac.nodeName === bc.nodeName) match = ac;
      if (match) { if (match !== ac) a.insertBefore(match, ac); morphNode(match, bc); ac = match.nextSibling; }
      else a.insertBefore(bc, ac);
      bc = bn;
    }
    while (ac) { const an = ac.nextSibling; a.removeChild(ac); ac = an; }
  }

  const tpl = document.createElement('template');
  function patch(el, html) {
    tpl.innerHTML = html; // perf-lint: ok parses into an inert template, not the live DOM
    morphChildren(el, tpl.content);
    tpl.innerHTML = ''; // perf-lint: ok
    return el;
  }
  const last = new WeakMap();
  function put(el, html) { if (last.get(el) === html) return el; last.set(el, html); return patch(el, html); }
  function text(el, s) { s = String(s); if (el.textContent !== s) el.textContent = s; return el; }

  root.LumaPatch = { patch, put, text };
})(window);
