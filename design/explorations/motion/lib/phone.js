/* Product chrome shared by the motion prototypes. Depends on lens.js. */
(function () {
  const Phone = {};
  Phone.chrome = function (phone) { phone.insertAdjacentHTML('afterbegin', Lens.statusBar()); };

  /**
   * Root dock with a gliding pill. The pill's two edges are separate springs: the leading edge
   * uses `lock` (stiffer), the trailing edge `focus`, so the pill stretches a few dp toward the
   * destination and contracts as it lands. No overshoot: both are critically damped.
   */
  Phone.dock = function (row, active, onChange, onSearch) {
    const tabs = [['All', 'image'], ['Folders', 'folder'], ['Explore', 'explore']];
    row.innerHTML = `<nav class="dock" aria-label="Destinations"><span class="pill"></span>${tabs.map(([t, i]) => `<button data-t="${t}" ${t === active ? 'aria-current="page"' : ''}>${Lens.icon(i)}${t}</button>`).join('')}</nav>
      <button class="ai-circle" aria-label="AI Search">${Lens.icon('search')}${Lens.sparkle('sparkle')}</button>`;
    const dock = row.querySelector('.dock'), pill = row.querySelector('.pill');
    pill.innerHTML = '<i class="cap l"></i><i class="mid"></i><i class="cap r"></i>';
    const capL = pill.children[0], mid = pill.children[1], capR = pill.children[2];
    let L = 0, R = 0;
    // transform-only: two 20dp end caps translate, a 1px middle scales on X. No width animation.
    const draw = () => {
      const w = Math.max(40, R - L);
      capL.style.transform = `translateX(${L}px)`;
      capR.style.transform = `translateX(${L + w - 20}px)`;
      mid.style.transform = `translateX(${L + 20}px) scaleX(${w - 40 + 0.5})`;
    };
    const lead = Lens.spring(0, 'lock', (x) => { if (dir > 0) R = x; else L = x; draw(); });
    const trail = Lens.spring(0, 'focus', (x) => { if (dir > 0) L = x; else R = x; draw(); });
    let dir = 1, current = active;
    // button bounds are measured once at boot and on resize; place() only reads this cache
    const B = {};
    const measure = () => dock.querySelectorAll('button').forEach((b) => { B[b.dataset.t] = { l: b.offsetLeft, r: b.offsetLeft + b.offsetWidth }; }); /* perf-lint: ok on boot and resize only */
    measure(); new ResizeObserver(() => { measure(); place(current, false); }).observe(dock);
    function bounds(t) { return B[t]; }
    function place(t, animate) {
      const b = bounds(t);
      if (!animate || Lens.reduced) { L = b.l; R = b.r; lead.set(dir > 0 ? R : L); trail.set(dir > 0 ? L : R); draw(); return; }
      const nd = b.l > L ? 1 : -1;
      if (nd !== dir) { dir = nd; lead.set(dir > 0 ? R : L); trail.set(dir > 0 ? L : R); }
      lead.to(dir > 0 ? b.r : b.l); trail.to(dir > 0 ? b.l : b.r);
    }
    requestAnimationFrame(() => place(active, false));
    dock.addEventListener('click', (e) => {
      const b = e.target.closest('button'); if (!b) return;
      const t = b.dataset.t;
      if (t === current) { onChange && onChange(t, true); return; }
      dock.querySelectorAll('button').forEach((x) => x.toggleAttribute('aria-current', x === b));
      dock.querySelector('[aria-current]').setAttribute('aria-current', 'page');
      current = t; place(t, true); onChange && onChange(t, false);
    });
    row.querySelector('.ai-circle').addEventListener('click', (e) => onSearch && onSearch(e.currentTarget));
    return { place, el: row };
  };

  /** Snackbar with focus-spring entry from 16dp below. */
  Phone.snackbar = function (phone) {
    const el = document.createElement('div'); el.className = 'snack'; el.setAttribute('role', 'status');
    el.innerHTML = '<span class="stack ph"></span><span class="msg"></span><button class="act">Undo</button>';
    phone.appendChild(el);
    const s = Lens.spring(0, 'focus', (v) => { el.style.opacity = v; el.style.transform = `translateY(${(1 - v) * 16}px)`; el.style.pointerEvents = v > 0.5 ? 'auto' : 'none'; });
    let timer = 0, onUndo = null;
    el.querySelector('.act').addEventListener('click', () => { hide(); onUndo && onUndo(); });
    function show(msg, bg, undo) {
      el.querySelector('.msg').textContent = msg; el.querySelector('.stack').style.background = bg || ''; onUndo = undo;
      if (Lens.reduced) s.set(1); else s.to(1, { role: 'focus' });
      clearTimeout(timer); timer = setTimeout(hide, 6000 / Lens.timeScale);
    }
    function hide() { clearTimeout(timer); if (Lens.reduced) s.set(0); else s.to(0, { role: 'carry' }); }
    return { show, hide };
  };
  window.Phone = Phone;
})();
