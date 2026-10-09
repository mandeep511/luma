/* Chart primitives for the Diagnostics prototype. SVG strings for slow charts, Canvas for the two live ones.
   Rules from the dataviz skill: bars <= 24 thick with a 4 px rounded data end and a square baseline, 2 px lines,
   markers >= 8 px with a 2 px surface ring, 2 px surface gaps between touching fills, hairline recessive grid,
   text wears text tokens (never the series colour), one axis per chart. */
(function () {
  const G = (window.G = window.G || {});
  const esc = (s) => String(s).replace(/&/g, '&amp;').replace(/"/g, '&quot;').replace(/</g, '&lt;');
  const tip = (...lines) => `data-tip="${esc(lines.join('|'))}"`;
  G.esc = esc; G.tip = tip;
  G.fmtN = (v) => Math.round(v).toLocaleString('en-US');
  G.f1 = (v) => v.toFixed(1);

  const ICON = {
    ok: '<svg viewBox="0 0 14 14"><circle cx="7" cy="7" r="6" fill="currentColor"/><path d="M4.2 7.2l1.9 1.9 3.7-3.9" fill="none" stroke="var(--canvas)" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round"/></svg>',
    near: '<svg viewBox="0 0 14 14"><circle cx="7" cy="7" r="5.2" fill="none" stroke="currentColor" stroke-width="1.6"/><path d="M7 1.8a5.2 5.2 0 0 1 0 10.4z" fill="currentColor"/></svg>',
    over: '<svg viewBox="0 0 14 14"><path d="M7 1.4L13 12H1z" fill="currentColor" stroke="currentColor" stroke-width="1.4" stroke-linejoin="round"/><path d="M7 5.4v3M7 10v.2" stroke="var(--canvas)" stroke-width="1.5" stroke-linecap="round"/></svg>',
  };
  /* Status is never colour alone: shape (check / half / triangle) plus a word. */
  G.status = (kind, text) => `<span class="st ${kind}">${ICON[kind]}<span>${text}</span></span>`;
  G.statusIcon = (kind) => `<span class="st ${kind}" aria-hidden="true">${ICON[kind]}</span>`;

  // right end rounded, left (baseline) square
  const hbar = (x, y, w, h, r = 4) => (w <= r ? `M${x} ${y}h${Math.max(w, 0.5)}v${h}h-${Math.max(w, 0.5)}z` : `M${x} ${y}h${w - r}a${r} ${r} 0 0 1 ${r} ${r}v${h - 2 * r}a${r} ${r} 0 0 1 -${r} ${r}h-${w - r}z`);
  // top rounded, bottom (baseline) square
  const vbar = (x, y, w, h, r = 3) => (h <= r ? `M${x} ${y + h}v-${Math.max(h, 0.5)}h${w}v${Math.max(h, 0.5)}z` : `M${x} ${y + h}v-${h - r}a${r} ${r} 0 0 1 ${r} -${r}h${w - 2 * r}a${r} ${r} 0 0 1 ${r} ${r}v${h - r}z`);
  G.hbar = hbar; G.vbar = vbar;

  /* Horizontal meter with optional target ticks and zone shading. value/max in the same unit. */
  G.meter = ({ v, max, ticks = [], fill = 'var(--accent)', zones = [], h = 8, w = 380, tipText = '', labelFmt = (x) => x }) => {
    const x = (val) => Math.max(0, Math.min(w, (val / max) * w));
    const th = ticks.length ? 16 : 0;
    let s = `<svg class="ch" viewBox="0 0 ${w} ${h + th}" role="img" ${tipText ? tip(...tipText.split('|')) : ''}><rect x="0" y="0" width="${w}" height="${h}" rx="${h / 2}" fill="var(--track)"/>`;
    zones.forEach((z) => (s += `<rect x="${x(z.from)}" y="0" width="${x(z.to) - x(z.from)}" height="${h}" fill="${z.fill}"/>`));
    if (v > 0) s += `<path d="${hbar(0, 0, Math.max(x(v), 3), h, h / 2)}" fill="${fill}"/>`;
    ticks.forEach((t) => {
      const tx = Math.min(w - 0.5, x(t.v)); const anchor = tx > w - 50 ? 'end' : tx < 30 ? 'start' : 'middle';
      s += `<rect x="${tx - 1}" y="-2" width="2" height="${h + 4}" fill="var(--content)" opacity=".75"/><text x="${tx}" y="${h + 13}" text-anchor="${anchor}">${t.label}</text>`;
    });
    return s + '</svg>';
  };

  /* Small line/area chart. pts = numbers. opts: min,max,ref (reference line value), refLabel, h, w, labels(i)->string, fmt */
  G.spark = (pts, o = {}) => {
    const w = o.w || 380, h = o.h || 56, pad = o.pad == null ? 6 : o.pad, n = pts.length;
    const mn = o.min != null ? o.min : Math.min(...pts), mx = o.max != null ? o.max : Math.max(...pts) || 1;
    const X = (i) => pad + (i / Math.max(1, n - 1)) * (w - 2 * pad - (o.rightPad || 0));
    const Y = (v) => h - pad - ((Math.min(Math.max(v, mn), mx) - mn) / (mx - mn || 1)) * (h - 2 * pad);
    let d = '', a = '';
    pts.forEach((p, i) => (d += (i ? 'L' : 'M') + X(i).toFixed(1) + ' ' + Y(p).toFixed(1)));
    a = d + `L${X(n - 1).toFixed(1)} ${h - pad}L${X(0).toFixed(1)} ${h - pad}z`;
    let s = `<svg class="ch" viewBox="0 0 ${w} ${h}" role="img" aria-label="${esc(o.aria || 'trend')}">`;
    (o.zones || []).forEach((z) => (s += `<rect x="0" y="${Y(z.to)}" width="${w}" height="${Math.max(0, Y(z.from) - Y(z.to))}" fill="${z.fill}"/>`));
    s += `<line class="grid" x1="0" x2="${w}" y1="${h - pad}" y2="${h - pad}"/>`;
    (o.refs || []).forEach((r) => (s += `<line class="grid" x1="0" x2="${w}" y1="${Y(r.v)}" y2="${Y(r.v)}"/><text x="${w}" y="${Y(r.v) - 3}" text-anchor="end">${r.label}</text>`));
    s += `<path d="${a}" fill="var(--accent)" opacity=".10"/><path d="${d}" fill="none" stroke="var(--accent)" stroke-width="2" stroke-linejoin="round" stroke-linecap="round"/>`;
    const step = Math.max(1, Math.floor(n / 40));
    if (o.labels) for (let i = 0; i < n; i += step) s += `<rect x="${X(i) - (w / n) / 2}" y="0" width="${w / n}" height="${h}" fill="transparent" ${tip(o.labels(i), (o.fmt || G.f1)(pts[i]))}/>`;
    s += `<circle cx="${X(n - 1)}" cy="${Y(pts[n - 1])}" r="4" fill="var(--accent)" stroke="var(--surface)" stroke-width="2"/>`;
    return s + '</svg>';
  };

  /* Horizontal range bars: p50 tick + p95 bar, one row per label. rows=[{label,p50,p95,sub}] */
  G.rangeBars = (rows, o = {}) => {
    const w = 380, lw = o.lw || 76, rw = 64, rh = 30, max = o.max || Math.max(...rows.map((r) => r.p95)) * 1.1, pw = w - lw - rw;
    let s = `<svg class="ch" viewBox="0 0 ${w} ${rows.length * rh + 18}" role="img">`;
    const ticks = o.ticks || [0, max / 2, max];
    ticks.forEach((t) => { const x = lw + (t / max) * pw; s += `<line class="grid" x1="${x}" x2="${x}" y1="0" y2="${rows.length * rh}"/><text x="${x}" y="${rows.length * rh + 13}" text-anchor="${t === 0 ? 'start' : 'middle'}">${Math.round(t)}${t === ticks[ticks.length - 1] ? ' ' + (o.unit || 'ms') : ''}</text>`; });
    rows.forEach((r, i) => {
      const y = i * rh, cy = y + rh / 2, w95 = (r.p95 / max) * pw, x50 = lw + (r.p50 / max) * pw;
      s += `<g ${tip(r.label, `p50 ${G.f1(r.p50)} ${o.unit || 'ms'}`, `p95 ${G.f1(r.p95)} ${o.unit || 'ms'}`)}><rect x="0" y="${y}" width="${w}" height="${rh}" fill="transparent"/><text class="s" x="0" y="${cy + 4}" style="fill:var(--content)">${r.label}</text>`;
      s += `<path d="${hbar(lw, cy - 5, w95, 10, 4)}" fill="var(--bar)"/><rect x="${x50 - 1}" y="${cy - 8}" width="3" height="16" rx="1" fill="var(--accent)" stroke="var(--surface)" stroke-width="1"/>`;
      s += `<text class="b" x="${w}" y="${cy + 4}" text-anchor="end">${G.f1(r.p95)}</text></g>`;
    });
    return s + '</svg>';
  };

  /* Stacked 100% bar with 2 px surface gaps, direct labels when they fit, legend below by caller. segs=[{label,v,fill,ink}] */
  G.stack = (segs, o = {}) => {
    const w = 380, h = o.h || 28, tot = segs.reduce((a, b) => a + b.v, 0), gap = 2; let x = 0, s = `<svg class="ch" viewBox="0 0 ${w} ${h}" role="img">`;
    segs.forEach((g, i) => {
      const sw = Math.max(0, (g.v / tot) * w - (i < segs.length - 1 ? gap : 0));
      const first = i === 0, last = i === segs.length - 1;
      s += `<g ${tip(g.label, (o.fmt || ((v) => (100 * v / tot).toFixed(1) + '%'))(g.v), g.sub || '')}><path d="${first && last ? hbar(0, 0, sw, h, 4) : last ? hbar(x, 0, sw, h, 4) : `M${x} 0h${sw}v${h}h-${sw}z`}" fill="${g.fill}"/>`;
      if (sw > 54) s += `<text x="${x + 8}" y="${h / 2 + 4}" style="fill:${g.ink || 'var(--content)'};font-weight:600;font-size:12px">${o.inline ? o.inline(g, tot) : ''}</text>`;
      s += '</g>'; x += sw + gap;
    });
    return s + '</svg>';
  };

  /* ---------- canvas helpers ---------- */
  G.fit = (c, w, h) => {
    const d = Math.min(3, window.devicePixelRatio || 1); const W = w || c.parentElement.clientWidth || 380, H = h || c.parentElement.clientHeight || 100;
    if (c.width !== Math.round(W * d) || c.height !== Math.round(H * d)) { c.width = Math.round(W * d); c.height = Math.round(H * d); c.style.width = W + 'px'; c.style.height = H + 'px'; }
    const x = c.getContext('2d'); x.setTransform(d, 0, 0, d, 0, 0); return { x, W, H };
  };
  G.col = {};
  G.readColors = () => {
    const cs = getComputedStyle(document.documentElement), g = (n) => cs.getPropertyValue(n).trim();
    ['--surface', '--canvas', '--content', '--secondary', '--accent', '--error', '--divider', '--outline', '--bar', '--grid', '--track', '--c0', '--c1', '--c2', '--c3', '--c4', '--c-ink-0', '--c-ink-1', '--c-ink-2', '--c-ink-3', '--c-ink-4', '--n2', '--n4', '--n5', '--n6', '--err-tint', '--success'].forEach((k) => (G.col[k.slice(2)] = g(k)));
    // canvas can't resolve color-mix() strings in all engines; resolve through a probe element
    const probe = document.createElement('i'); probe.style.display = 'none'; document.body.appendChild(probe);
    ['bar', 'grid', 'track', 'n2', 'n4', 'n5', 'n6', 'err-tint'].forEach((k) => { probe.style.color = G.col[k]; G.col[k] = getComputedStyle(probe).color; });
    probe.remove();
    const pc = document.createElement('canvas'); pc.width = pc.height = 6; const px = pc.getContext('2d'); px.strokeStyle = 'rgba(0,0,0,.35)'; px.lineWidth = 1.2; px.beginPath(); px.moveTo(-1, 7); px.lineTo(7, -1); px.stroke(); G.hatchCanvas = pc;
    const pe = document.createElement('canvas'); pe.width = pe.height = 6; const ex = pe.getContext('2d'); ex.strokeStyle = G.col.error; ex.globalAlpha = 0.55; ex.lineWidth = 1.2; ex.beginPath(); ex.moveTo(-1, 7); ex.lineTo(7, -1); ex.stroke(); G.hatchErr = pe;
  };

  /* Frame strip: one bar per frame (height = frame total time, 0..24 ms). Used in the header ribbon and the Frames tab. */
  G.drawStrip = (c, frames, dl, opts = {}) => {
    const { x, W, H } = G.fit(c, c.parentElement.clientWidth, opts.h || c.parentElement.clientHeight); x.clearRect(0, 0, W, H); const C = G.col, max = opts.max || 24, base = H - (opts.pad || 1), n = 600, bw = W / n;
    x.fillStyle = C.grid; x.fillRect(0, base - (dl / max) * (base - 2), W, 1);
    if (opts.dl2) x.fillRect(0, base - ((2 * dl) / max) * (base - 2), W, 1);
    const off = n - frames.length;
    for (let i = 0; i < frames.length; i++) {
      const f = frames[i], h = Math.max(1, (Math.min(f.tot, max) / max) * (base - 2)); x.fillStyle = f.tot > dl ? C.error : C.bar;
      x.fillRect((off + i) * bw, base - h, Math.max(0.8, bw - (bw > 1.6 ? 0.6 : 0)), h);
    }
  };
})();
