/* Diagnostics prototype UI. Slots update at their own rate; hidden tabs do not update at all
   (the production screen follows the same rule, see docs/design/diagnostics.md section 7). */
(function () {
  const G = window.G, S = G.S, $ = (s, r = document) => r.querySelector(s), $$ = (s, r = document) => [...r.querySelectorAll(s)];
  const { status, meter, spark, rangeBars, stack, tip, f1, fmtN } = G;
  // Slots never rebuild: put() skips identical HTML and otherwise patches only the text nodes and attributes that changed.
  const { put, text } = window.LumaPatch; // text() writes textContent only when it differs

  /* ---------------- state ---------------- */
  const st = { tab: 'overview', range: 'live', screen: 'All', mode: 'All', logY: true, win: 10, frozen: false, frozenT: 0, level: 'Full', dbgUntil: 0, proc: 'Both', histTable: false, deleted: false, captures: 1, capState: 'idle', exportState: 'idle', labsTaps: 0, labsOn: false, wall: false };
  const RANGES = {
    live: { label: 'Live', n: 60, unit: 's', tier: 'memory', mult: 1, jit: 1 }, '1h': { label: '1 h', n: 60, unit: 'min', tier: 'minute', mult: 0.04, jit: 0.9 },
    '24h': { label: '24 h', n: 48, unit: 'h', tier: 'minute', mult: 0.35, jit: 1.08 }, '7d': { label: '7 d', n: 56, unit: 'h', tier: 'minute', mult: 1, jit: 1 },
    '30d': { label: '30 d', n: 30, unit: 'd', tier: 'hour', mult: 3.8, jit: 0.97 }, '1y': { label: '1 y', n: 52, unit: 'wk', tier: 'day', mult: 41, jit: 1.22 },
  };
  const R = () => RANGES[st.range];
  const live = () => st.range === 'live';
  const DL = () => S.deadline;
  const tl = (i, n) => (live() ? `${n - i} s ago` : `${n - i} ${R().unit} ago`);
  const seeded = (k) => G.seeded([...k].reduce((a, c) => (a * 31 + c.charCodeAt(0)) | 0, 7) + st.range.length * 977);
  const series = (key, n, base, noise, drift = 0) => { const r = seeded(key); let v = base; return Array.from({ length: n }, (_, i) => { v = base + (v - base) * 0.6 + (r() - 0.5) * noise + drift * (i / n - 0.5); return Math.max(0, v); }); };

  /* ---------------- slot registry ---------------- */
  const slots = [];
  function slot(id, tab, ms, fn) { const el = $(`[data-slot="${id}"]`); if (!el) { console.warn('missing slot', id); return; } slots.push({ id, tab, ms, fn, el, next: 0 }); }
  function run(sl, force) { if (!force && sl.el.dataset.hold === '1') return; sl.fn(sl.el); }
  function tick(force) {
    const now = performance.now();
    slots.forEach((sl) => { if (!st.wall && sl.tab !== st.tab) return; if (!force && now < sl.next) return; sl.next = now + sl.ms; run(sl, force); });
  }
  const refreshAll = () => { slots.forEach((s) => (s.next = 0)); tick(true); drawHeader(); drawStripTab(); drawTimeline(true); };

  /* ---------------- theme, tabs, ranges ---------------- */
  const root = document.documentElement;
  function setTheme(dark) { root.classList.toggle('dark', dark); $('#themeBtn').textContent = dark ? 'Dark' : 'Light'; $('#themeBtn').setAttribute('aria-pressed', dark); G.readColors(); refreshAll(); }
  $('#themeBtn').onclick = () => setTheme(!root.classList.contains('dark'));
  $('#wallBtn').onclick = (e) => { st.wall = !st.wall; $('#stage').classList.toggle('wall', st.wall); e.currentTarget.setAttribute('aria-pressed', st.wall); setTimeout(refreshAll, 30); };
  function setTab(t) {
    st.tab = t; $$('#seg button').forEach((b) => b.setAttribute('aria-selected', b.dataset.tab === t));
    $$('.panel').forEach((p) => (p.hidden = p.dataset.tab !== t)); moveThumb(); $('#scroll').scrollTop = 0; refreshAll();
  }
  function moveThumb() { const b = $(`#seg button[aria-selected="true"]`), th = $('#segThumb'); const w = b.offsetWidth, l = b.offsetLeft; th.style.width = w + 'px'; th.style.transform = `translateX(${l - 3}px)`; /* perf-lint: ok reads first, then writes; runs on tab change and resize only */ }
  $('#seg').onclick = (e) => { const b = e.target.closest('button[data-tab]'); if (b) setTab(b.dataset.tab); };
  $('#ranges').onclick = (e) => { const b = e.target.closest('[data-r]'); if (!b) return; st.range = b.dataset.r; $$('#ranges .chip').forEach((c) => c.setAttribute('aria-pressed', c === b)); $('#liveTxt').textContent = live() ? 'Live' : R().label; $('#liveDot').classList.toggle('off', !live()); $('#liveDot').classList.toggle('pulse', live()); refreshAll(); };
  let resizeQueued = false; // coalesce resize bursts to one refresh per frame
  window.addEventListener('resize', () => { if (resizeQueued) return; resizeQueued = true; requestAnimationFrame(() => { resizeQueued = false; moveThumb(); refreshAll(); }); }, { passive: true });

  /* ---------------- tooltip + hold-while-touching ---------------- */
  const tipEl = $('#tip');
  document.addEventListener('pointerover', (e) => { const s = e.target.closest('[data-slot]'); if (s && e.pointerType === 'mouse') s.dataset.hold = '1'; });
  document.addEventListener('pointerout', (e) => { const s = e.target.closest('[data-slot]'); if (s && !s.contains(e.relatedTarget)) { delete s.dataset.hold; tipEl.classList.remove('show'); } });
  document.addEventListener('pointerdown', (e) => { const s = e.target.closest('[data-slot]'); if (s && e.pointerType !== 'mouse') s.dataset.hold = '1'; showTip(e); });
  document.addEventListener('pointerup', (e) => { if (e.pointerType !== 'mouse') setTimeout(() => $$('[data-hold]').forEach((s) => delete s.dataset.hold), 1500); });
  document.addEventListener('pointermove', showTip);
  function showTip(e) {
    const t = e.target.closest && e.target.closest('[data-tip]'); if (!t) { if (!e.target.closest('#tl')) tipEl.classList.remove('show'); return; }
    place(t.dataset.tip, e);
  }
  function place(txt, e) {
    const [h, ...rest] = txt.split('|'); put(tipEl, `<b>${h}</b>${rest.filter(Boolean).join('<br>')}`); tipEl.classList.add('show');
    const w = tipEl.offsetWidth, hh = tipEl.offsetHeight; /* perf-lint: ok put() leaves the tip clean when its text is unchanged, so this read is free */ let x = e.clientX + 14, y = e.clientY - hh - 12; if (x + w > innerWidth - 8) x = e.clientX - w - 14; if (y < 8) y = e.clientY + 18; tipEl.style.transform = `translate(${x}px, ${y}px)`; /* moved with transform: no layout per pointer move */
  }

  /* ---------------- shared bits ---------------- */
  const U = (v, u) => `${v}<small>${u}</small>`;
  const kv = (l, n, u) => `<div class="kv"><div class="l">${l}</div><div class="n">${n}${u ? `<small>${u}</small>` : ''}</div></div>`;
  const mibs = (v) => (v >= 1 ? v.toFixed(2) : v.toFixed(2)) + ' MiB';
  const lvl = (kind, text) => status(kind, text);
  const chipRow = (items, sel, attr, wrap) => `<div class="chips" style="padding:0;${wrap ? 'flex-wrap:wrap' : ''}">${items.map(([k, l]) => `<button class="chip quiet" ${attr}="${k}" aria-pressed="${k === sel}">${l}</button>`).join('')}</div>`;
  const kind = (v, near, over) => (v >= over ? 'over' : v >= near ? 'near' : 'ok');

  /* ================= OVERVIEW ================= */
  function frameStatsView(screen, modes) { const s = G.frameStats(screen, modes, DL()); const j = R().jit; s.missedPct *= j; s.o99 = s.o99 * j; return s; }
  slot('ov-hero', 'overview', 1000, (el) => {
    const s = frameStatsView('All', null), k = kind(s.missedPct, 0.7, 1); text($('[data-slot="ov-hero-meta"]'), `${fmtN(s.total * R().mult * (live() ? 1 : 1))} frames, ${live() ? 'this session' : R().label}`);
    const trend = series('missed', 40, s.missedPct, 0.35);
    put(el, `<div class="hero"><div><div class="cap">Missed frames, every screen</div><div class="big num">${s.missedPct.toFixed(2)}<small>%</small></div></div>
      <div style="text-align:right;max-width:150px">${lvl(k === 'ok' ? 'ok' : k, k === 'ok' ? 'Under the 1% target' : k === 'near' ? 'Close to the 1% target' : 'Over the 1% target')}<div style="margin-top:8px;opacity:.95">${spark(trend, { w: 150, h: 36, pad: 4, min: 0, max: 2, aria: 'missed frames trend', labels: (i) => tl(i, 40), fmt: (v) => v.toFixed(2) + '%' })}</div></div></div>
      <div style="margin-top:16px">${meter({ v: Math.min(s.missedPct, 2), max: 2, ticks: [{ v: 1, label: 'target 1%' }], fill: k === 'over' ? 'var(--error)' : 'var(--accent)', tipText: `Missed frames|${s.missedPct.toFixed(2)}% of ${fmtN(s.total)}` })}</div>
      <div class="kvs">${kv('Overrun p50', f1(s.o50), 'ms')}${kv('Overrun p95', f1(s.o95), 'ms')}${kv('Overrun p99', f1(s.o99), 'ms')}</div>
      <div class="sec-note">Overrun is how far a frame ran past its ${f1(DL())} ms deadline, never below zero. <b>0.0</b> is the goal. Diagnostics frames are tagged separately and never counted here.</div>`);
  });
  slot('ov-screens', 'overview', 1500, (el) => {
    const rows = G.SCREENS.filter((s) => s !== 'All').map((s) => ({ s, ...frameStatsView(s, null) })).sort((a, b) => b.missedPct - a.missedPct).slice(0, 8);
    put(el, `<table class="tbl"><thead><tr><th>Screen</th><th>p50</th><th>p95</th><th>p99</th><th>Missed</th><th></th></tr></thead><tbody>${rows.map((r) => { const k = kind(r.missedPct, 0.7, 1); return `<tr class="${k === 'over' ? 'hl' : ''}" ${tip(r.s, `p50 ${f1(r.o50)} ms, p95 ${f1(r.o95)} ms, p99 ${f1(r.o99)} ms`, `${r.missedPct.toFixed(2)}% missed of ${fmtN(r.total)} frames`)}><td>${r.s}</td><td class="${r.o50 ? '' : 'mut'}">${f1(r.o50)}</td><td class="${r.o95 ? '' : 'mut'}">${f1(r.o95)}</td><td>${f1(r.o99)}</td><td>${r.missedPct.toFixed(2)}%</td><td class="st">${G.statusIcon(k)}</td></tr>`; }).join('')}</tbody></table>
    <div class="sec-note">Sorted by missed frames. A triangle and a shaded row mark screens over the 1% target. Screens under 0.7% are not listed past the top eight.</div>`);
  });
  slot('ov-start', 'overview', 4000, (el) => {
    const j = R().jit; const rows = [['Cold', 612, 842 * j, 1000, 'cold'], ['Warm', 188, 311 * j, 400, 'warm']];
    put(el, rows.map(([n, p50, p95, tg]) => { const max = tg * 1.5, k = kind(p95 / tg, 0.85, 1); return `<div class="bul"><div class="nm">${n}</div><div>${meter({ v: p95, max, ticks: [{ v: tg, label: `target ${tg >= 1000 ? '1 s' : tg + ' ms'}` }], h: 8, fill: k === 'over' ? 'var(--error)' : 'var(--accent)', tipText: `${n} start|p50 ${Math.round(p50)} ms|p95 ${Math.round(p95)} ms|target ${tg} ms` }).replace('</svg>', `<rect x="${(p50 / max) * 380 - 1.5}" y="-3" width="3" height="14" rx="1" fill="var(--content)" stroke="var(--surface)" stroke-width="1"/></svg>`)}</div><div class="vl">${Math.round(p95)} ms<small>p50 ${Math.round(p50)}</small></div></div>`; }).join('') +
      `<div class="kvs c2" style="margin-top:12px">${kv('First frame p95', '391', 'ms')}${kv('Fully drawn p95', '702', 'ms')}</div><div class="sec-note">Compiled with the shipped baseline profile. 19 cold, 64 warm, 133 hot starts in 7 days.</div>`);
  });
  slot('ov-mem', 'overview', 1000, (el) => {
    const u = S.mem.ui, m = S.mem.ml, pssT = 250, over = m.rss > S.mem.budget; const ok = kind(u.pss / pssT, 0.9, 1), mk = kind(m.rss / S.mem.budget, 0.9, 1.0001);
    const seg = [{ label: 'Java', v: u.java, fill: 'var(--n2)', sub: 'rss split' }, { label: 'Native', v: u.native, fill: 'var(--n3)' }, { label: 'Graphics and code', v: u.rss - u.java - u.native, fill: 'var(--n4)' }];
    put(el, `<div class="row3" style="border:0"><div><div class="t">UI process</div><div class="s">${G.fmtN(u.rss)} MiB resident, ${fmtN(u.pss)} MiB PSS of a ${pssT} MiB ceiling</div></div>${lvl(ok, ok === 'ok' ? 'Within budget' : ok === 'near' ? 'Near ceiling' : 'Over')}</div>
      ${stack(seg, { h: 14, fmt: (v) => v.toFixed(0) + ' MiB' })}
      <div class="legend"><span><i style="background:var(--n2)"></i>Java <b>${u.java.toFixed(0)}</b></span><span><i style="background:var(--n3)"></i>Native <b>${u.native.toFixed(0)}</b></span><span><i style="background:var(--n4)"></i>Graphics and code <b>${(u.rss - u.java - u.native).toFixed(0)}</b></span></div>
      <div class="row3" style="margin-top:12px"><div><div class="t">:ml process</div><div class="s">${fmtN(m.rss)} MiB resident of a ${S.mem.budget} MiB ML budget${S.scenario === 'squeeze' ? ', squeezed by available memory' : ''}</div></div>${lvl(mk === 'over' ? 'over' : mk, mk === 'ok' ? 'Within budget' : mk === 'near' ? 'Near budget' : 'Over budget')}</div>
      ${meter({ v: m.rss, max: 800, ticks: [{ v: S.mem.budget, label: `ML budget ${S.mem.budget}` }], fill: mk === 'over' ? 'var(--error)' : 'var(--accent)', tipText: `:ml resident|${fmtN(m.rss)} MiB of ${S.mem.budget} MiB` })}
      <div class="sec-note">ML budget is the smaller of the device tier cap and what the system can spare, times the low-memory penalty (currently <b>1.0</b>, the last kill was 31 h ago).</div>`);
  });
  function thermalHTML(h, big) {
    const t = S.thermal, th = S.thermalHist.slice(-240), k = t > 0.85 ? 'over' : t > 0.5 ? 'near' : 'ok';
    const zones = [{ from: 0.85, to: 1, fill: 'var(--err-tint)' }];
    const sp = spark(th.filter((_, i) => i % 4 === 0), { w: 380, h: 96, min: 0, max: 1, refs: [{ v: 0.5, label: 'bulk duty cycle starts' }, { v: 0.85, label: 'bulk off' }], zones, labels: (i) => tl(i, 60), fmt: (v) => v.toFixed(2), aria: 'thermal headroom' });
    return `<div class="hero" style="align-items:center"><div><div class="cap">Thermal headroom used</div><div style="font:600 32px/36px var(--font-num);letter-spacing:-.02em" class="num">${t.toFixed(2)}</div></div><div style="text-align:right">${lvl(k, k === 'ok' ? 'Cool, bulk work free' : k === 'near' ? 'Warm, bulk throttled' : 'Hot, bulk off')}<div class="cap" style="margin-top:4px">Bulk duty cycle <b class="num" style="color:var(--content)">${S.duty.toFixed(2)}</b></div></div></div>${sp}
      <div class="kvs c4" style="margin-top:12px">${kv('Battery', S.battery, '%')}${kv('Charging', S.charging ? 'Yes' : 'No')}${kv('Power saver', S.powerSave ? 'On' : 'Off')}${kv('Governor', S.gov === 'Gesture' ? 'Gesture' : 'Still')}</div>`;
  }
  slot('ov-therm', 'overview', 1000, (el) => { text($('[data-slot="ov-therm-meta"]'), 'getThermalHeadroom, 1 Hz'); put(el, thermalHTML()); });
  slot('ml-therm', 'ml', 1000, (el) => (put(el, thermalHTML())));
  slot('ov-index', 'overview', 2000, (el) => {
    const rows = [['Embeddings', S.index.embed], ['Faces', S.index.faces], ['Text in photos', S.index.ocr]];
    text($('[data-slot="ov-index-meta"]'), `${S.index.rate} photos a minute`);
    put(el, rows.map(([n, [a, b]]) => `<div style="margin-bottom:12px"><div class="row3" style="border:0;min-height:28px"><div class="t">${n}</div><div class="v">${fmtN(a)} <span class="mut" style="color:var(--secondary);font-weight:400">of ${fmtN(b)}</span></div></div>${meter({ v: a, max: b, h: 6, tipText: `${n}|${(100 * a / b).toFixed(1)}% indexed` })}</div>`).join('') +
      `<div class="row3"><div><div class="t">${S.gov === 'Gesture' ? 'Paused while you touch the screen' : S.duty < 0.05 ? 'Paused: the phone is warm' : `Running at ${Math.round(S.duty * 100)}% duty`}</div><div class="s">Bulk work only runs when frames are not at stake. Maintenance waits for charging and a dark screen.</div></div>${lvl(S.gov === 'Gesture' || S.duty < 0.05 ? 'near' : 'ok', S.gov === 'Gesture' ? 'Yielding' : S.duty < 0.05 ? 'Cooling' : 'Working')}</div>`);
  });
  slot('ov-exits', 'overview', 5000, (el) => {
    const E = exitsFor('7d'); const g = (k) => E.rows.find((r) => r.key === k).total;
    put(el, `<div class="kvs c4">${kv('Crashes', g('crash') + g('native'))}${kv('ANRs', g('anr'))}${kv('Memory kills', g('lmk'))}${kv('Background freezes', g('freezer'))}</div>
    <div class="sec-note">${g('anr') === 0 ? '<b>No ANRs</b> this week.' : ''} One memory kill took only :ml. The UI kept running. <button class="chip quiet" style="height:28px" data-goto="errors">Open Errors</button></div>`);
  });
  slot('ov-foot', 'overview', 4000, (el) => {
    const tot = tiersNow().reduce((a, b) => a + b.mb, 0);
    put(el, `<div class="row3" style="border:0"><div><div class="t">Recording level: ${st.level}</div><div class="s">${mibs(tot)} of 8 MiB on disk. Nothing leaves this device.</div></div><button class="chip" data-goto="storage">Change</button></div>`);
  });

  /* ================= FRAMES ================= */
  slot('fr-filter', 'frames', 500, (el) => {
    put(el, `<div class="cap" style="margin-bottom:6px">Screen</div>${chipRow(G.SCREENS.map((s) => [s, s]), st.screen, 'data-screen')}<div class="cap" style="margin:8px 0 6px">Interaction</div>${chipRow([['All', 'All modes'], ...G.MODES.map((m) => [m, m])], st.mode, 'data-mode')}`);
  });
  document.addEventListener('click', (e) => {
    const t = e.target; let c;
    if ((c = t.closest('[data-screen]'))) { st.screen = c.dataset.screen; refreshAll(); }
    else if ((c = t.closest('[data-mode]'))) { st.mode = c.dataset.mode; refreshAll(); }
    else if ((c = t.closest('[data-yax]'))) { st.logY = c.dataset.yax === 'log'; refreshAll(); }
    else if ((c = t.closest('[data-goto]'))) setTab(c.dataset.goto);
    else if ((c = t.closest('[data-proc]'))) { st.proc = c.dataset.proc; refreshAll(); }
    else if (t.closest('[data-histtable]')) { st.histTable = !st.histTable; refreshAll(); }
    else if ((c = t.closest('[data-crash]'))) openCrash(+c.dataset.crash);
    else if (t.closest('[data-golive]')) $('#ranges [data-r="live"]').click();
  });
  const modesSel = () => (st.mode === 'All' ? null : [st.mode]);
  slot('fr-strip', 'frames', 250, (el) => {
    if (!live()) { put(el, `<div class="empty"><div class="t">The strip shows right now</div><div class="s">The last 600 frames live in memory only. Switch to Live to watch them arrive.</div><div><button class="btn sm ghost" data-golive style="margin-top:12px">Go to Live</button></div></div>`); return; }
    if (!el.querySelector('canvas')) put(el, `<div style="position:relative;height:72px"><canvas id="stripC"></canvas></div><div class="legend" style="margin-top:8px"><span><i style="background:var(--bar)"></i>Inside the deadline</span><span><i style="background:var(--error)"></i>Missed</span><span>Line: ${f1(DL())} ms at ${S.refreshHz} Hz</span></div><div class="sec-note" id="stripNote"></div>`);
    drawStripTab();
  });
  function drawStripTab() { const c = $('#stripC'); if (c && live() && (st.wall || st.tab === 'frames')) { G.drawStrip(c, S.frames, DL(), { max: 16, pad: 2 }); const n = S.frames.filter((f) => f.tot > DL()).length; const el = $('#stripNote'); if (el) put(el, S.mode === 'Idle' ? '<b>No frames while the screen is still.</b> Nothing is redrawn, so nothing is measured.' : `<b>${n}</b> of ${S.frames.length} frames missed. Mode: ${S.mode}.`); } }
  slot('fr-hist', 'frames', 1000, (el) => {
    const s = frameStatsView(st.screen, modesSel()), N = G.HIST.NB, W = 380, H = 196, top = 18, bh = 130, x0 = 2, bw = (W - 4) / N;
    const hist = s.hist.map((c) => c * R().mult), mx = Math.max(...hist, 1);
    text($('[data-slot="fr-hist-meta"]'), `${st.screen}, ${st.mode === 'All' ? 'all modes' : st.mode}`);
    const Y = (c) => (c <= 0 ? 0 : st.logY ? (Math.log10(c + 1) / Math.log10(mx + 1)) * bh : (c / mx) * bh);
    const X = (ms) => x0 + (8 * Math.log2(ms / G.HIST.LO)) * bw;
    if (st.histTable) {
      put(el, `<table class="tblview"><thead><tr><th>Bucket, ms</th><th>Frames</th><th>Share</th></tr></thead><tbody>${hist.map((c, i) => (c > 0.5 ? `<tr><td>${G.HIST.edge(i).toFixed(1)} to ${G.HIST.edge(i + 1).toFixed(1)}</td><td>${fmtN(c)}</td><td>${((100 * c) / hist.reduce((a, b) => a + b, 0)).toFixed(2)}%</td></tr>` : '')).join('')}</tbody></table><button class="chip quiet" style="margin-top:12px" data-histtable>Show chart</button>`); return;
    }
    let svg = `<svg class="ch" viewBox="0 0 ${W} ${H}" role="img" aria-label="Frame time histogram">`;
    [0.25, 0.5, 0.75, 1].forEach((f) => (svg += `<line class="grid" x1="0" x2="${W}" y1="${top + bh - f * bh}" y2="${top + bh - f * bh}"/>`));
    const tot = hist.reduce((a, b) => a + b, 0);
    hist.forEach((c, i) => {
      const lo = G.HIST.edge(i), hi = G.HIST.edge(i + 1), h = Y(c), over = hi > DL() && lo >= DL() - 0.3, x = x0 + i * bw + 1;
      svg += `<g ${tip(`${lo.toFixed(1)} to ${hi.toFixed(1)} ms`, `${fmtN(c)} frames, ${((100 * c) / tot).toFixed(2)}%`, over ? 'Past the deadline' : 'Inside the deadline')}><rect x="${x - 1}" y="${top}" width="${bw}" height="${bh}" fill="transparent"/>${h > 0 ? `<path d="${G.vbar(x, top + bh - h, bw - 2, Math.max(h, 1), 2.5)}" fill="${over ? 'url(#hatchErr)' : 'var(--bar)'}"/>` : ''}</g>`;
    });
    svg += `<line class="axis" x1="0" x2="${W}" y1="${top + bh}" y2="${top + bh}"/>`;
    [2, 4, 8, 16, 32, 64].forEach((m) => { if (m <= 64) { const x = X(m); svg += `<text x="${Math.min(x, W - 8)}" y="${top + bh + 14}" text-anchor="${m === 2 ? 'start' : m === 64 ? 'end' : 'middle'}">${m} ms</text>`; } });
    const dx = X(DL()); svg += `<line x1="${dx}" x2="${dx}" y1="${top - 2}" y2="${top + bh}" stroke="var(--error)" stroke-width="1.5"/><text x="${dx}" y="${top + bh + 30}" text-anchor="middle" style="fill:var(--error)">deadline ${f1(DL())} ms</text>`;
    const marker = (v, lab, strong) => { const x = X(Math.max(v, 2)), ly = lab === 'p50' ? top + 12 : top - 4; svg += `<line x1="${x}" x2="${x}" y1="${top + 6}" y2="${top + bh}" stroke="${strong ? 'var(--accent)' : 'var(--secondary)'}" stroke-width="${strong ? 2 : 1}"/><circle cx="${x}" cy="${top + 6}" r="4" fill="${strong ? 'var(--accent)' : 'var(--secondary)'}" stroke="var(--surface)" stroke-width="2"/><text class="${strong ? 'b' : ''}" x="${x + (lab === 'p99' ? 7 : -7)}" y="${ly}" text-anchor="${lab === 'p99' ? 'start' : 'end'}">${lab}</text>`; };
    marker(s.p50, 'p50', false); marker(s.p95, 'p95', true); marker(s.p99, 'p99', false);
    svg += '</svg>';
    put(el, svg + `<div class="kvs c4">${kv('p50', f1(s.p50), 'ms')}${kv('p95', f1(s.p95), 'ms')}${kv('p99', f1(s.p99), 'ms')}${kv('Missed', s.missedPct.toFixed(2), '%')}</div><div class="sec-note">Buckets are 12.5% wide steps on a log axis, as recorded. Counts are ${st.logY ? 'logarithmic so the slow tail stays visible' : 'linear'}. <button class="chip quiet" style="height:28px" data-yax="${st.logY ? 'lin' : 'log'}">${st.logY ? 'Use linear' : 'Use log'}</button> <button class="chip quiet" style="height:28px" data-histtable>View as table</button></div>`);
  });
  slot('fr-multi', 'frames', 2000, (el) => {
    const items = [['Scroll', G.frameStats('All', ['Scroll'], DL()).p95, 'mode'], ['Scrub', G.frameStats('Date scrub', ['Scrub'], DL()).p95, 'mode'], ['Viewer', G.frameStats('Viewer', null, DL()).p95, 'screen'], ['Editor', G.frameStats('Editor', null, DL()).p95, 'screen']];
    put(el, `<div style="display:grid;grid-template-columns:1fr 1fr;gap:16px 16px">${items.map(([n, v, k]) => { const pts = series('m' + n, live() ? 30 : Math.min(R().n, 40), v, 0.9).map((x, i, a) => (i === a.length - 1 ? v : x)); const over = v > DL();
      return `<div><div class="row3" style="border:0;min-height:28px"><div><span class="t">${n}</span> <span class="cap">${k}</span></div><div class="v">${f1(v)}<span class="cap"> ms</span></div></div>${spark(pts, { w: 182, h: 72, pad: 6, min: 2, max: 14, refs: [{ v: DL(), label: f1(DL()) }], rightPad: 24, labels: (i) => tl(i, pts.length), fmt: (x) => x.toFixed(1) + ' ms', aria: n + ' p95 frame time' })}</div>`; }).join('')}</div><div class="sec-note">Each plot spans 2 to 14 ms. The line is the frame deadline. Viewer and Editor are screens, Scroll and Scrub are interaction modes.</div>`);
  });
  slot('fr-phase', 'frames', 4000, (el) => {
    const ph = [['Input', 0.4], ['Anim', 1.1], ['Layout', 2.3], ['Draw', 3.1], ['Sync', 0.9], ['Swap', 0.6]], tot = ph.reduce((a, b) => a + b[1], 0), top = ph.reduce((a, b) => (b[1] > a[1] ? b : a));
    const fills = ['var(--n5)', 'var(--n4)', 'var(--n3)', 'var(--n2)', 'var(--n4)', 'var(--n5)'];
    put(el, stack(ph.map(([l, v], i) => ({ label: l, v, fill: i === 3 ? 'var(--accent)' : fills[i], sub: 'average on frames that missed' })), { h: 22, fmt: (v) => f1(v) + ' ms' }) +
      `<div class="legend">${ph.map(([l, v]) => `<span>${l} <b>${f1(v)}</b></span>`).join('')}</div><div class="sec-note">Average ${f1(tot)} ms across missed frames. <b>${top[0]}</b> is the largest share. The 3 most recent frames past twice the deadline, newest first:</div>
      <table class="tbl" style="margin-top:8px"><tbody><tr><td>11:38:12</td><td class="mut" style="text-align:left">Wardrobe, Drag</td><td>19.4 ms</td></tr><tr><td>11:21:47</td><td class="mut" style="text-align:left">Editor, Pinch</td><td>18.1 ms</td></tr><tr><td>10:56:03</td><td class="mut" style="text-align:left">People, Scroll</td><td>17.6 ms</td></tr></tbody></table>`);
  });

  /* ================= MEDIA ================= */
  slot('md-tiers', 'media', 1500, (el) => {
    const t = S.tiers, hit = t.memory + t.disk; text($('[data-slot="md-tiers-meta"]'), `${fmtN(412880 * R().mult)} lookups`);
    const seg = [['Memory', t.memory, 'var(--n1)', 'var(--canvas)'], ['Disk', t.disk, 'var(--n3)', 'var(--canvas)'], ['Provider', t.provider, 'var(--n4)', 'var(--content)'], ['Decode', t.decode, 'var(--accent)', 'var(--canvas)']];
    put(el, `<div class="hero" style="align-items:flex-end"><div><div class="cap">Served without decoding</div><div class="big num" style="font-size:40px;line-height:44px">${(100 * hit).toFixed(1)}<small>%</small></div></div><div style="width:150px">${spark(series('hit', 40, 100 * hit, 3), { w: 150, h: 36, pad: 4, min: 80, max: 100, labels: (i) => tl(i, 40), fmt: (v) => v.toFixed(1) + '%' })}</div></div>
    <div style="margin-top:16px">${stack(seg.map(([l, v, f, ink]) => ({ label: l, v, fill: f, ink })), { h: 26, inline: (g, tot) => `${g.label} ${(100 * g.v / tot).toFixed(1)}%` })}</div>
    <div class="legend">${seg.map(([l, v, f]) => `<span><i style="background:${f}"></i>${l} <b>${(100 * v).toFixed(1)}%</b></span>`).join('')}</div><div class="sec-note">Memory is a peek on the main thread. A decode costs frames you cannot see, so its share is the number to keep small.</div>`);
  });
  slot('md-decode', 'media', 4000, (el) => {
    const j = 1; put(el, rangeBars([['Jpeg', 3.1, 7.9], ['Heif', 6.8, 17.4], ['Png', 4.4, 11], ['Webp', 3.6, 9.1], ['Avif', 9.5, 26.8], ['Gif', 5.2, 14.1], ['Video poster', 12.3, 31], ['Other', 4.9, 12]].map(([label, p50, p95]) => ({ label, p50: p50 * j, p95: p95 * j })), { max: 35, ticks: [0, 10, 20, 30] }));
  });
  slot('md-queue', 'media', 1000, (el) => {
    const g = S.gov === 'Gesture', rows = [['Visible', g ? 14 : 6, 9.2], ['Near', g ? 22 : 9, 31], ['Prefetch', g ? 31 : 17, 118], ['Background', 3, 540]];
    put(el, `<table class="tbl"><thead><tr><th>Priority</th><th>In flight</th><th></th><th>Wait p95</th></tr></thead><tbody>${rows.map(([n, d, w]) => `<tr ${tip(n, `${d} requests in flight`, `wait p95 ${w} ms`)}><td>${n}</td><td>${d}</td><td style="width:110px"><svg class="ch" viewBox="0 0 100 10"><rect width="100" height="10" rx="5" fill="var(--track)"/><path d="${G.hbar(0, 0, Math.max(4, d * 2.6), 10, 5)}" fill="var(--bar-strong)"/></svg></td><td>${w} ms</td></tr>`).join('')}</tbody></table><div class="sec-note">Visible work always waits least. Prefetch rises while you scroll and drains on settle.</div>`);
  });
  slot('md-cache', 'media', 3000, (el) => {
    const rows = [['Thumbnail memory', 87.4 + Math.sin(S.t / 3000) * 1.2, 128, 'MiB'], ['Thumbnail disk', 391, 512, 'MiB'], ['Placeholder colours', 2.1, 8, 'MiB']];
    put(el, rows.map(([n, v, m, u]) => { const k = kind(v / m, 0.9, 1); return `<div style="margin-bottom:12px"><div class="row3" style="border:0;min-height:28px"><div class="t">${n}</div><div class="v">${v.toFixed(1)} <span style="color:var(--secondary);font-weight:400">of ${m} ${u}</span></div></div>${meter({ v, max: m, h: 6, fill: k === 'ok' ? 'var(--accent)' : 'var(--error)', tipText: `${n}|${(100 * v / m).toFixed(0)}% of budget` })}</div>`; }).join(''));
  });
  slot('md-db', 'media', 4000, (el) => {
    const rows = [['GRID_PAGE_BY_DATE', 3.2], ['DATE_INDEX_JUMP', 2.6], ['FOLDER_COUNTS', 2.1], ['PERSON_COVERS', 1.7], ['SEARCH_FTS_MERGE', 1.4]];
    put(el, rangeBars(rows.map(([label, p95]) => ({ label: label.replace(/_/g, ' ').toLowerCase().replace(/^./, (c) => c.toUpperCase()), p50: p95 * 0.42, p95 })), { max: 4, lw: 128, ticks: [0, 1, 2, 3, 4] }) +
      `<div class="kvs c4" style="margin-top:8px">${kv('Main thread queries', 0)}${kv('WAL', '2.1', 'MiB')}${kv('Database', '148', 'MiB')}${kv('Checkpoint p95', '11', 'ms')}</div><div class="sec-note">${status('ok', 'No main-thread queries')} A single one is a bug and would be listed here by id.</div>`);
  });
  slot('md-sync', 'media', 4000, (el) => {
    put(el, `<div class="kvs c4">${kv('Incremental', 31)}${kv('Full', 1)}${kv('Seen to shown', '212', 'ms')}${kv('Generation lag', 0)}</div>
    <table class="tbl" style="margin-top:12px"><thead><tr><th>Folder walk p95</th><th>Time</th></tr></thead><tbody><tr><td>Device storage</td><td>1.8 s</td></tr><tr><td>SD card</td><td>4.4 s</td></tr><tr><td>Cloud provider</td><td>0.9 s</td></tr></tbody></table><div class="sec-note">Added 1,204, updated 311, deleted 27 this week. Seen to shown is the time from a MediaStore change to a visible tile.</div>`);
  });

  /* ================= ML ================= */
  slot('ml-head', 'ml', 1000, (el) => {
    const used = S.res.reduce((a, r) => a + (r.state >= 2 ? r.mb : 0), 0) + 31; const bud = S.mem.budget;
    text($('[data-slot="ml-head-meta"]'), 'merged from :ml');
    put(el, `<div class="kvs c4">${kv('Mode', S.gov === 'Gesture' ? 'Gesture' : 'Still')}${kv('Quantum', S.Q === 0 ? 'C0 only' : S.Q, S.Q === 0 ? '' : 'ms')}${kv('Thermal', S.thermal.toFixed(2))}${kv('Duty', S.duty.toFixed(2))}</div>
    <div class="row3" style="margin-top:12px"><div><div class="t">Memory budget</div><div class="s">${Math.round(used)} MiB used of ${bud}</div></div>${lvl(kind(used / bud, 0.9, 1), used / bud >= 1 ? 'Over budget' : used / bud >= 0.9 ? 'Tight' : 'Comfortable')}</div>${meter({ v: used, max: 800, ticks: [{ v: bud, label: `budget ${bud}` }], tipText: `Resident ML memory|${Math.round(used)} of ${bud} MiB` })}`);
  });
  // lane timeline: static DOM
  const LANE_H = 22, FR_H = 30, MODE_H = 12, TL_H = G.LANES.length * LANE_H + FR_H + MODE_H + 12;
  $('#laneNames').innerHTML = G.LANES.map((l) => `<div style="height:${LANE_H}px">${l}</div>`).join('') + `<div style="height:${FR_H + 6}px;align-items:flex-end">frames</div><div style="height:${MODE_H + 6}px;align-items:flex-end">governor</div>`; // perf-lint: ok built once at boot
  $('#tlLegend').innerHTML = G.CLASSES.map((c, i) => `<span><span class="badge b${i}">C${i}</span>${c.name}</span>`).join('') + `<span style="display:inline-flex;align-items:center;gap:6px"><svg width="12" height="12" viewBox="0 0 12 12"><path d="M1 1h10L6 8z" fill="var(--content)"/></svg>Preemption</span>`; // perf-lint: ok built once at boot
  $('#tlCtl').onclick = (e) => { const b = e.target.closest('[data-win]'); if (b) { st.win = +b.dataset.win; $$('#tlCtl [data-win]').forEach((c) => c.setAttribute('aria-pressed', c === b)); $('#tlAxis').firstElementChild.textContent = st.win >= 1 ? `${st.win} s ago` : `${st.win * 1000} ms ago`; drawTimeline(true); } else if (e.target.closest('#freezeBtn')) { st.frozen = !st.frozen; st.frozenT = S.t; $('#freezeBtn').setAttribute('aria-pressed', st.frozen); $('#freezeBtn').textContent = st.frozen ? 'Frozen' : 'Freeze'; drawTimeline(true); } };
  let tlView = null, tlHold = false, tlAnim = null;
  function drawTimeline(force) {
    const wrap = $('#tl'), c = $('#tlC'); if (!wrap || !(st.wall || st.tab === 'ml')) return; if ((st.frozen || tlHold) && !force) return;
    const plotW = wrap.clientWidth || 300, /* perf-lint: ok read before any write this tick */ pps = plotW / st.win, slack = 0.25 * pps, Tms = st.frozen ? st.frozenT : S.t, T = Tms / 1000, tStart = T - st.win - 0.25;
    const { x, W, H } = G.fit(c, Math.ceil(plotW + slack), TL_H); x.clearRect(0, 0, W, H); const C = G.col; if (!wrap.style.height) wrap.style.height = TL_H + 'px'; /* perf-lint: ok constant, written once */
    const X = (t) => (t - tStart) * pps; // t in seconds
    // grid
    const gs = st.win >= 10 ? 1 : st.win >= 2 ? 0.25 : 0.05; x.fillStyle = C.grid; for (let t = Math.ceil(tStart / gs) * gs; t < T; t += gs) x.fillRect(Math.round(X(t)), 0, 1, G.LANES.length * LANE_H);
    G.LANES.forEach((l, i) => { x.fillStyle = C.track; x.fillRect(0, i * LANE_H + 3, W, LANE_H - 6); });
    const hatch = x.createPattern(G.hatchCanvas, 'repeat');
    S.quanta.forEach((q) => {
      const t0 = q.t0 / 1000, t1 = q.t1 / 1000; if (t1 < tStart || t0 > T) return; const li = G.LANES.indexOf(q.lane), xx = X(t0), w = Math.max(1, (t1 - t0) * pps - (pps > 80 ? 1 : 0.4)), y = li * LANE_H + 3;
      x.fillStyle = C['c' + q.cls]; x.fillRect(xx, y, w, LANE_H - 6); if (q.cls === 2 && w > 2) { x.fillStyle = hatch; x.fillRect(xx, y, w, LANE_H - 6); }
      if (w >= 12) { x.fillStyle = C['c-ink-' + q.cls]; x.font = '600 10px Figtree, system-ui'; x.textBaseline = 'middle'; x.fillText('C' + q.cls, xx + 3, y + (LANE_H - 6) / 2 + 0.5); }
    });
    S.preempts.forEach((p) => { const t = p.t / 1000; if (t < tStart || t > T) return; const li = G.LANES.indexOf(p.lane), xx = X(t); x.fillStyle = C.content; x.fillRect(xx - 0.5, li * LANE_H, 1.5, LANE_H); x.beginPath(); x.moveTo(xx - 4, li * LANE_H - 1); x.lineTo(xx + 5, li * LANE_H - 1); x.lineTo(xx + 0.5, li * LANE_H + 6); x.fill(); });
    // frames row
    const fy = G.LANES.length * LANE_H + 8, dl = DL(); x.fillStyle = C.grid; x.fillRect(0, fy + FR_H - (dl / 24) * FR_H, W, 1);
    S.frames.forEach((f) => { const t = f.t / 1000; if (t < tStart || t > T) return; const h = Math.max(1, (Math.min(f.tot, 24) / 24) * FR_H); x.fillStyle = f.tot > dl ? C.error : C.bar; x.fillRect(X(t), fy + FR_H - h, Math.max(1, pps / 120 - 0.3), h); });
    // governor row
    const my = fy + FR_H + 6; x.fillStyle = C.track; x.fillRect(0, my, W, MODE_H);
    for (let i = 0; i < S.modeLog.length; i++) { const a = S.modeLog[i], b = S.modeLog[i + 1], t0 = a.t / 1000, t1 = b ? b.t / 1000 : T; if (t1 < tStart || t0 > T || a.gov !== 'Gesture') continue; x.fillStyle = C.n2; x.fillRect(X(t0), my, Math.max(1, (t1 - t0) * pps), MODE_H); if ((t1 - t0) * pps > 54) { x.fillStyle = C.canvas; x.font = '500 10px Figtree, system-ui'; x.textBaseline = 'middle'; x.fillText('Gesture', X(t0) + 4, my + MODE_H / 2 + 0.5); } }
    tlView = { tStart, pps, T, at: performance.now(), plotW };
    // Restart the 250 ms glide with the Web Animations API: no forced reflow, runs on the compositor.
    if (tlAnim) tlAnim.cancel(); tlAnim = null; c.style.transform = `translateX(${-slack}px)`; if (!st.frozen) tlAnim = c.animate([{ transform: 'translateX(0)' }, { transform: `translateX(${-slack}px)` }], { duration: 250, easing: 'linear' });
    text($('[data-slot="ml-tl-meta"]'), `${st.win >= 1 ? st.win + ' s' : st.win * 1000 + ' ms'} window, ${st.frozen ? 'frozen' : '4 Hz'}`);
  }
  $('#tl').addEventListener('pointerdown', () => { tlHold = true; }); window.addEventListener('pointerup', () => { tlHold = false; });
  $('#tl').addEventListener('pointermove', (e) => {
    if (!tlView) return; const r = e.currentTarget.getBoundingClientRect(), /* perf-lint: ok read-only handler, no writes before it */ mx = e.clientX - r.left, my = e.clientY - r.top, el = Math.min(0.25, (performance.now() - tlView.at) / 1000), left = tlView.tStart + (st.frozen ? 0.25 : el), t = left + mx / tlView.pps;
    const li = Math.floor(my / LANE_H); if (li < 0 || li >= G.LANES.length) { tipEl.classList.remove('show'); return; }
    const tol = 5 / tlView.pps; const q = S.quanta.find((q) => q.lane === G.LANES[li] && t >= q.t0 / 1000 - tol && t <= q.t1 / 1000 + tol); if (!q) { tipEl.classList.remove('show'); return; }
    place(`C${q.cls} ${G.CLASSES[q.cls].name}, ${q.task}|${q.slot ? 'Model ' + q.slot + ', ' : ''}batch ${q.batch}|${q.accel}|${q.dur.toFixed(1)} ms, predicted ${q.pred} ms|Job #${fmtN(q.job)}${q.cls === 2 ? '|Speculative: may be wasted' : ''}`, e);
  });
  $('#tl').addEventListener('pointerleave', () => tipEl.classList.remove('show'));

  slot('ml-queue', 'ml', 1000, (el) => {
    const q = S.queue, W = 380, rows = G.CLASSES.map((c, i) => [c.id, c.name, q[c.id], i]);
    const mx = Math.log10(50000); let svg = `<svg class="ch" viewBox="0 0 ${W} ${rows.length * 30 + 4}" role="img">`;
    rows.forEach(([id, nm, v, i]) => { const y = i * 30, w = v > 0 ? Math.max(4, (Math.log10(v + 1) / mx) * (W - 200)) : 0; svg += `<g ${tip(`${id} ${nm}`, `${fmtN(v)} waiting`)}><rect x="0" y="${y}" width="${W}" height="30" fill="transparent"/><foreignObject x="0" y="${y + 4}" width="130" height="22"><div xmlns="http://www.w3.org/1999/xhtml" style="font:500 14px/22px Figtree,system-ui;color:var(--content);white-space:nowrap"><span class="badge b${i}">${id}</span>${nm}</div></foreignObject>`; if (w) svg += `<path d="${G.hbar(136, y + 9, w, 12, 4)}" fill="var(--c${i})"/>`; svg += `<text class="b" x="${W}" y="${y + 19}" text-anchor="end">${id === 'C4' ? 'paused' : fmtN(v)}</text></g>`; });
    put(el, svg + `</svg><div class="sec-note">Bars are logarithmic. <b>C4</b> waits for charging, a dark screen and a cool phone. ${S.gov === 'Gesture' ? 'C1 grows while you touch and drains on settle.' : ''}</div>`);
  });
  slot('ml-res', 'ml', 1000, (el) => {
    const used = S.res.reduce((a, r) => a + (r.state >= 2 ? r.mb : 0), 0); text($('[data-slot="ml-res-meta"]'), `${Math.round(used)} of ${S.mem.budget} MiB`);
    put(el, S.res.map((r) => `<div class="res" ${tip(r.slot, G.RES_LABEL[r.state], `${r.mb} MiB, preferred lane ${r.lane}`)}><div><div class="t">${r.slot}</div><div class="s">${r.role}, ${r.lane}</div></div><div style="text-align:right"><div class="ladder" role="img" aria-label="${G.RES_LABEL[r.state]}">${[1, 2, 3, 4, 5].map((n) => `<i class="${r.state >= n ? 'on' : ''}"></i>`).join('')}</div><div class="s" style="margin-top:4px">${G.RES_LABEL[r.state]}</div></div><div class="v">${r.state >= 2 ? r.mb : r.state === 1 ? '0' : '-'}<span class="cap"> MiB</span></div></div>`).join('') +
      `<div class="sec-note">Notches climb from On disk through Mapped, Prepared and On accelerator to Hot. Mapped weights cost almost nothing and are the last thing evicted. <b>Press search</b> in the controls to watch the text encoder warm up.</div>`);
  });
  slot('ml-spec', 'ml', 1500, (el) => {
    const h = S.spec.hit, w = S.spec.waste, rate = h / (h + w), waste = 100 * (1 - rate), pre = S.preempts.slice(-30).map((p) => p.us / 1000).sort((a, b) => a - b), p50 = pre.length ? pre[Math.floor(pre.length * 0.5)] : 6.1, p99 = pre.length ? pre[Math.min(pre.length - 1, Math.floor(pre.length * 0.99))] : 11;
    put(el, `<div class="kvs"><div class="kv"><div class="l">Speculation hit rate</div><div class="n">${(100 * rate).toFixed(1)}<small>%</small></div></div><div class="kv"><div class="l">Wasted work</div><div class="n">${waste.toFixed(1)}<small>% of C2</small></div></div><div class="kv"><div class="l">Waste budget</div><div class="n">20<small>%</small></div></div></div>
      <div style="margin-top:12px">${meter({ v: waste, max: 30, ticks: [{ v: 20, label: 'budget 20%' }], fill: waste > 20 ? 'var(--error)' : 'var(--accent)', tipText: `C2 waste|${waste.toFixed(1)}% of speculative work` })}</div>
      <div class="kvs c4" style="margin-top:16px">${kv('Preempt p50', f1(p50), 'ms')}${kv('Preempt p99', f1(p99), 'ms')}${kv('Overruns', 3, 'per 1k')}${kv('Quarantined', 0)}</div>
      <div class="sec-note">Preemption is touch-down to the last background quantum ending. It must stay under the <b>30 ms</b> Still quantum. Overruns blamed: NPU 2, CPU big 1.</div>`);
  });
  slot('ml-invoke', 'ml', 5000, (el) => {
    const rows = [['gemma-tv', 'NPU', 24.1, 31.0, 'b8'], ['gemma-tv', 'GPU', 31.4, 44.2, 'b8'], ['text-enc', 'CPU big', 11.8, 14.9, 'b1'], ['yolo-det', 'NPU', 8.2, 10.6, 'b1'], ['face-emb', 'CPU little', 16.4, 22.8, 'b4'], ['edge-sam', 'GPU', 22.7, 29.3, 'b1'], ['ocr-lite', 'CPU little', 19.8, 26.4, 'b2']];
    put(el, `<table class="tbl"><thead><tr><th>Model</th><th>Lane</th><th>p50</th><th>p95</th></tr></thead><tbody>${rows.map(([m, l, a, b, bt]) => `<tr ${tip(m + ' on ' + l, `batch ${bt.slice(1)}`, `p50 ${a} ms, p95 ${b} ms`)}><td>${m}</td><td class="mut" style="text-align:left;padding-left:12px">${l}</td><td>${f1(a)}</td><td>${f1(b)}</td></tr>`).join('')}</tbody></table><div class="sec-note">From the latest calibration. A lane that was fast but numerically wrong is disabled and does not appear.</div>`);
  });
  slot('ml-recent', 'ml', 1500, (el) => {
    put(el, `<div class="jobs">${S.recent.slice(0, 6).map((j) => `<div class="j"><div><div class="t"><span class="badge b${j.cls}">C${j.cls}</span>${j.task}</div><div class="s">${j.slot === '-' ? 'no model' : j.slot} on ${G.accelName(j.lane)}, waited ${j.wait} ms</div></div><div class="v">${(j.e2e / 1000).toFixed(1)} ms<div class="s" style="font-weight:400">#${fmtN(j.job)}</div></div></div>`).join('')}</div>`);
  });

  /* ================= ERRORS ================= */
  const REASONS = [['crash', 'Crash'], ['native', 'Native crash'], ['anr', 'Not responding'], ['lmk', 'Killed for memory'], ['freezer', 'Frozen in background'], ['excess', 'Excessive resource use'], ['user', 'Closed by you']];
  const BASE = { '1h': [0, 0, 0, 0, 0, 0, 0], '24h': [0, 0, 0, 0, 1, 0, 3], '7d': [2, 1, 0, 1, 6, 0, 14], '30d': [5, 2, 1, 3, 22, 0, 61], '1y': [19, 7, 3, 11, 140, 1, 430] };
  const PROCS = { crash: [1, 1], native: [0, 1], anr: [0, 0], lmk: [0, 1], freezer: [5, 1], excess: [0, 0], user: [14, 0] };
  function exitsFor(rk) { const b = BASE[rk === 'live' ? '1h' : rk]; return { rows: REASONS.map(([key, label], i) => ({ key, label, total: b[i], ui: Math.round(b[i] * (PROCS[key][0] / ((PROCS[key][0] + PROCS[key][1]) || 1))), buckets: spreadN(key + rk, b[i], rk === 'live' ? 1 : Math.min(RANGES[rk].n, 28)) })) }; }
  function spreadN(k, n, buckets) { const r = seeded(k), a = new Array(buckets).fill(0); for (let i = 0; i < n; i++) a[Math.floor(r() * buckets)]++; return a; }
  slot('er-proc', 'errors', 500, (el) => (put(el, chipRow([['Both', 'UI and :ml'], ['UI', 'UI process'], ['ml', ':ml process']], st.proc, 'data-proc') + `<div class="sec-note">An :ml death never ends the UI session. Both processes are merged by time and series name.</div>`)));
  slot('er-exits', 'errors', 2000, (el) => {
    const E = exitsFor(st.range), tot = E.rows.reduce((a, r) => a + (st.proc === 'UI' ? r.ui : st.proc === 'ml' ? r.total - r.ui : r.total), 0), f = (r) => (st.proc === 'UI' ? r.ui : st.proc === 'ml' ? r.total - r.ui : r.total);
    text($('[data-slot="er-exits-meta"]'), R().label);
    if (!E.rows.some((r) => f(r) > 0 && r.key !== 'user' && r.key !== 'freezer') && (live() || st.range === '1h')) { put(el, `<div class="empty"><div class="t">Nothing has stopped in the last hour</div><div class="s">The UI and :ml processes have both run clean since 07:26. Pick a longer range to see earlier exits.</div></div>`); return; }
    put(el, E.rows.map((r) => { const v = f(r), serious = ['crash', 'native', 'anr', 'lmk'].includes(r.key), mx = Math.max(1, ...r.buckets), bw = 160 / r.buckets.length;
      return `<div class="row3" ${tip(r.label, `${v} in ${R().label}`, `UI ${r.ui}, :ml ${r.total - r.ui}`)}><div><div class="t">${r.label}</div><div class="s">${r.key === 'freezer' ? 'Expected: the system froze the cached app' : r.key === 'user' ? 'Expected: swiped away or stopped' : r.key === 'lmk' ? 'Feeds the ML memory penalty' : r.key === 'anr' ? 'Main thread blocked 5 s' : 'Reported on next start'}</div></div>
      <div style="display:flex;align-items:center;gap:12px"><svg class="ch" style="width:80px" viewBox="0 0 160 24">${r.buckets.map((c, i) => (c ? `<path d="${G.vbar(i * bw + 0.5, 24 - 3 - (c / mx) * 19, Math.max(2, bw - 1.5), (c / mx) * 19 + 1, 1.5)}" fill="${serious ? 'var(--error)' : 'var(--bar-strong)'}"/>` : '')).join('')}<line class="grid" x1="0" x2="160" y1="23.5" y2="23.5"/></svg><div class="v" style="width:36px;${serious && v ? 'color:var(--error)' : ''}">${v}</div></div></div>`; }).join('') + `<div class="sec-note">${fmtN(tot)} exits in ${R().label}. Red marks the four kinds that are never expected.</div>`);
  });
  const CRASHES = [
    { id: 0, kind: 'Crash', proc: 'ml', when: 'Yesterday 22:14', sev: 'crash', title: 'IllegalStateException', where: 'LiteRtLane.invoke', min: '7d', body: `java.lang.IllegalStateException\n  at app.luma.ml.backend.LiteRtLane.invoke(LiteRtLane.kt:212)\n  at app.luma.ml.conductor.Conductor.runQuantum(Conductor.kt:341)\n  at app.luma.ml.conductor.Conductor.loop(Conductor.kt:118)\n  at kotlinx.coroutines.DispatchedTask.run(DispatchedTask.kt:108)\n\nCaused by: java.lang.IllegalArgumentException\n  at app.luma.ml.backend.TensorPool.acquire(TensorPool.kt:77)`, note: 'Message dropped. In flight: embed.image on gemma-tv, batch 8. The job was quarantined after the second attempt.' },
    { id: 1, kind: 'Native crash', proc: 'ml', when: 'Tue 03:41', sev: 'native', title: 'SIGSEGV in GPU delegate', where: 'libtflite_gpu_delegate.so', min: '7d', body: `signal 11 (SIGSEGV), code 1 (SEGV_MAPERR), fault addr 0x0\n  #00 pc 0x00000000003a91c4  libtflite_gpu_delegate.so\n  #01 pc 0x00000000003a8f40  libtflite_gpu_delegate.so\n  #02 pc 0x0000000000118a2c  liblitert_jni.so\n  #03 pc 0x0000000000007b10  <anonymous:Conductor>`, note: 'Only :ml died. The GPU lane is now banned for edge-sam until the next calibration, and the UI never noticed.' },
    { id: 2, kind: 'Crash', proc: 'UI', when: 'Mon 18:02', sev: 'crash', title: 'UninitializedPropertyAccessException', where: 'WardrobeBoardState', min: '7d', body: `kotlin.UninitializedPropertyAccessException\n  at app.luma.feature.wardrobe.WardrobeBoardState.getLayout(WardrobeBoardState.kt:64)\n  at app.luma.feature.wardrobe.BoardCanvasKt.BoardCanvas(BoardCanvas.kt:131)\n  at androidx.compose.runtime.ComposerImpl.recompose(Composer.kt:3812)`, note: 'Message dropped. Recovered: the editor reopened the board from the last saved state.' },
    { id: 3, kind: 'Not responding', proc: 'UI', when: '19 Sep 14:20', sev: 'anr', title: 'Input dispatch timed out', where: 'Viewer', min: '30d', body: `"main" prio=5 tid=1 Blocked\n  at app.luma.core.imageloading.RegionDecoder.awaitTile(RegionDecoder.kt:96)\n  at app.luma.feature.viewer.ZoomState.onGesture(ZoomState.kt:210)\n  at androidx.compose.ui.input.pointer.SuspendingPointerInputFilter.dispatch(SuspendingPointerInputFilter.kt:402)\n  (28 more frames kept, other threads removed)`, note: 'Paths were stripped. Fixed in 1.0.0 (398) by moving the tile wait off the main thread.' },
    { id: 4, kind: 'Killed for memory', proc: 'ml', when: 'Wed 11:20', sev: 'lmk', title: '782 MiB at death', where: 'Cached, background', min: '7d', body: `reason LOW_MEMORY, importance CACHED\npss at death 782 MiB, rss 801 MiB\nML resident at death: gemma-tv Hot, yolo-det Prepared`, note: 'The ML budget was cut to 70% for 24 hours. That penalty ended 31 hours ago.' },
  ];
  const order = ['live', '1h', '24h', '7d', '30d', '1y'];
  slot('er-list', 'errors', 2000, (el) => {
    const idx = order.indexOf(st.range), items = CRASHES.filter((c) => (c.min === '7d' ? idx >= 3 : idx >= 4)).filter((c) => (st.proc === 'Both' ? true : st.proc === 'UI' ? c.proc === 'UI' : c.proc === 'ml'));
    if (!items.length || st.deleted) { put(el, `<div class="empty"><div class="t">${st.deleted ? 'Telemetry was deleted' : 'No crashes or ANRs here'}</div><div class="s">${st.deleted ? 'New reports will appear after the next problem.' : 'Nothing to show for this range and process. The 7 d range includes four reports.'}</div></div>`); return; }
    put(el, items.map((c) => `<button class="row3" style="width:100%;text-align:left" data-crash="${c.id}"><div><div class="t">${c.kind}, ${c.proc === 'ml' ? ':ml' : 'UI'}</div><div class="s">${c.title}. ${c.where}. ${c.when}</div></div><div>${G.statusIcon(c.sev === 'lmk' ? 'near' : 'over')}</div></button>`).join(''));
  });
  slot('er-dom', 'errors', 3000, (el) => {
    const m = Math.max(0.0, R().mult), rows = [['Thumbnail', 'Corrupt file', 31, 'skip', 31, 3], ['ML', 'Delegate failed', 7, 'fallback', 7, 18], ['Sync', 'Folder unavailable', 4, 'retry', 4, 940], ['ML', 'Timed out', 3, 'retry', 2, 410], ['Export', 'No space', 2, 'degrade', 1, 62]];
    if (live() || st.range === '1h') { put(el, `<div class="empty"><div class="t">No errors raised</div><div class="s">Raised errors and the recoveries that followed appear here, with the strategy that worked.</div></div>`); return; }
    const k = st.range === '24h' ? 0.3 : st.range === '30d' ? 3.6 : st.range === '1y' ? 39 : 1;
    put(el, `<table class="tbl"><thead><tr><th>Domain, code</th><th>Raised</th><th>Recovered</th><th>p95</th></tr></thead><tbody>${rows.map(([d, c, n, s, r, p]) => { const nn = Math.max(1, Math.round(n * k)), rr = Math.round(r * k); return `<tr ${tip(`${d}, ${c}`, `${nn} raised, ${rr} recovered by ${s}`)}><td style="max-width:150px">${d}, ${c.toLowerCase()}</td><td>${nn}</td><td>${Math.round((100 * rr) / nn)}% <span class="mut">${s}</span></td><td>${p} ms</td></tr>`; }).join('')}</tbody></table>`);
  });

  /* ================= STORAGE ================= */
  const TIERS = [['Minute', 0.78, 'var(--n1)', '7 days'], ['Hour', 0.61, 'var(--n2)', '90 days'], ['Day', 0.34, 'var(--n3)', '400 days'], ['Events', 0.52, 'var(--n4)', '30 days or 1 MiB'], ['ML process', 0.43, 'var(--n5)', 'same rules'], ['Crash, dictionary', 0.21, 'var(--n6)', 'last 8 reports']];
  const tiersNow = () => TIERS.map(([n, mb, f, ret]) => ({ n, mb: st.deleted ? (n === 'Crash, dictionary' ? 0.016 : 0) : mb + (n === 'Minute' ? Math.sin(S.t / 9000) * 0.01 : 0), f, ret }));
  slot('st-budget', 'storage', 2000, (el) => {
    const T = tiersNow(), tot = T.reduce((a, b) => a + b.mb, 0), W = 380;
    let x = 0; let svg = `<svg class="ch" viewBox="0 0 ${W} 40" role="img"><rect x="0" y="10" width="${W}" height="14" rx="7" fill="var(--track)"/>`;
    T.forEach((t, i) => { const w = Math.max(0, (t.mb / 8) * W - 2); if (t.mb <= 0) return; svg += `<g ${tip(t.n, mibs(t.mb), 'Keeps ' + t.ret)}><path d="${i === 0 ? `M${x} 10h${w}v14h-${w}z` : `M${x} 10h${w}v14h-${w}z`}" fill="${t.f}"/></g>`; x += w + 2; });
    svg += `<rect x="${(7 / 8) * W - 1}" y="4" width="2" height="26" fill="var(--content)" opacity=".7"/><text x="${(7 / 8) * W - 4}" y="38" text-anchor="end">cleanup target 7</text><text x="${W}" y="38" text-anchor="end">8 MiB</text></svg>`;
    put(el, `<div class="hero" style="align-items:flex-end"><div><div class="cap">Used</div><div class="big num" style="font-size:40px;line-height:44px">${tot.toFixed(2)}<small>MiB</small></div></div><div style="text-align:right">${status(tot > 7 ? 'over' : 'ok', tot > 7 ? 'Cleaning up' : 'Well inside the cap')}<div class="cap" style="margin-top:4px">${Math.round(100 * tot / 8)}% of the cap</div></div></div><div style="margin-top:12px">${svg}</div>
    <table class="tbl" style="margin-top:8px"><tbody>${T.map((t) => `<tr><td><i style="display:inline-block;width:10px;height:10px;border-radius:3px;background:${t.f};margin-right:8px"></i>${t.n}</td><td>${mibs(t.mb)}</td><td class="mut">${t.ret}</td></tr>`).join('')}</tbody></table><div class="sec-note">Stored in the app's private folder and excluded from backup. Over the cap, the oldest low-value data goes first: debug ring, sampled events, then the minute, hour and day tiers. Error and exit reports are protected up to 512 KiB.</div>`);
  });
  slot('st-caches', 'storage', 4000, (el) => {
    const rows = [['Thumbnail disk cache', '391 MiB', 'of 512 MiB'], ['Vector index', '69 MiB', '52,806 photos: 1.7 binary, 13.5 int8, 54 fp16'], ['Model files', '612 MiB', '6 models, mapped on use'], ['Compile caches', '44 MiB', 'cleared on system update'], ['Trace captures', `${st.captures === 1 ? '18' : '30'} MiB`, `${st.captures} of 2 files, removed after 3 days`], ['Free on this device', '41.6 GiB', 'telemetry pauses below 200 MiB']];
    put(el, rows.map(([n, v, s]) => `<div class="row3"><div><div class="t">${n}</div><div class="s">${s}</div></div><div class="v">${v}</div></div>`).join(''));
  });
  slot('st-level', 'storage', 1000, (el) => {
    const left = st.level === 'Debug' ? Math.max(0, Math.round((st.dbgUntil - performance.now()) / 1000)) : 0, mm = String(Math.floor(left / 60)).padStart(2, '0') + ':' + String(left % 60).padStart(2, '0');
    const desc = { Off: 'Nothing is recorded or kept. Each record call returns after one field check.', Basic: 'Counters and core histograms: startup, frames by screen, thumbnails, ML end to end. Plus exits and errors.', Full: 'Everything in the catalog, sampled spans, janky frame phases and the ML lane timeline. The default.', Debug: `Full plus raw per-frame and per-quantum records and trace counters.${left ? ` Returns to Full in ${mm}.` : ''}` };
    put(el, `<div class="lvl" role="radiogroup" aria-label="Recording level">${['Off', 'Basic', 'Full', 'Debug'].map((l) => `<button role="radio" aria-checked="${l === st.level}" data-level="${l}">${l}</button>`).join('')}</div><div class="sec-note" style="font-size:14px;line-height:20px;color:var(--content)">${desc[st.level]}</div><div class="sec-note">Debug can only be chosen here. The ${st.level === 'Debug' ? 'raw ring takes 2 MiB' : 'screen shows the same numbers at every level that records them'}.</div>`);
  });
  slot('st-actions', 'storage', 400, (el) => {
    const cap = st.capState, exp = st.exportState, full = st.captures >= 2 && cap === 'idle';
    put(el, `<div class="actions">
      <div class="arow"><div><div class="t">Export bundle</div><div class="s">A .lumatel file with segments, events and a summary. No photos, paths or faces.</div></div>${exp === 'busy' ? '<div class="shim" style="width:96px"></div>' : '<button class="btn sm" data-act="export">Export</button>'}</div>
      <div class="arow"><div><div class="t">Capture trace</div><div class="s">${cap === 'busy' ? 'Capturing 10 s of frames, ML lanes and memory. Use the app now.' : cap === 'done' ? 'Saved a 12 MiB trace for Perfetto. It deletes itself in 3 days.' : full ? 'Two traces are stored. Delete one in Files to capture another.' : 'Records a system trace for 10 s. Needs Android 15 or later.'}</div>${cap === 'busy' ? `<div style="width:200px;margin-top:8px">${meter({ v: Math.min(10, (performance.now() - (st.capStart || 0)) / 1000), max: 10, h: 6 })}</div>` : ''}</div>${cap === 'busy' ? '<div class="spin"></div>' : `<button class="btn sm ${full ? '' : ''}" data-act="capture" ${full ? 'disabled' : ''}>${cap === 'done' ? 'Capture again' : 'Capture'}</button>`}</div>
      <div class="arow"><div><div class="t">Exporter</div><div class="s">Send hourly summaries to your own collector. Off until you set one up.</div></div><button class="btn sm ghost" data-act="exporter">Set up</button></div>
      <div class="arow"><div><div class="t">Delete telemetry</div><div class="s">Removes ${mibs(tiersNow().reduce((a, b) => a + b.mb, 0))} of history and crash reports from this device. Counting starts again from zero.</div></div><button class="btn sm danger" data-act="delete" ${st.deleted ? 'disabled' : ''}>Delete</button></div></div>`);
  });
  document.addEventListener('click', (e) => {
    const lv = e.target.closest('[data-level]'); if (lv) { const l = lv.dataset.level; if (l === 'Off') return dialog('Turn recording off?', 'Gallery stops measuring. What is already stored stays until you delete it. Smoothness figures on this screen will stop updating.', 'Turn off', () => { st.level = 'Off'; tick(true); }); st.level = l; if (l === 'Debug') st.dbgUntil = performance.now() + 30 * 60 * 1000; tick(true); toast(`Recording level is ${l}`); return; }
    const a = e.target.closest('[data-act]'); if (!a) return; const k = a.dataset.act;
    if (k === 'export') { st.exportState = 'busy'; tick(true); setTimeout(() => { st.exportState = 'idle'; tick(true); toast('Saved gallery-2026-10-09.lumatel, 2.4 MiB'); }, 1300); }
    else if (k === 'capture') { st.capState = 'busy'; st.capStart = performance.now(); const iv = setInterval(() => tick(true), 500); setTimeout(() => { clearInterval(iv); st.capState = 'done'; st.captures = 2; tick(true); toast('Trace saved, 12 MiB'); }, 10000); tick(true); }
    else if (k === 'delete') dialog('Delete all telemetry?', 'This removes 2.9 MiB of history and every crash report on this device. It cannot be undone.', 'Delete', () => { st.deleted = true; tick(true); toast('Telemetry deleted'); }, true);
    else if (k === 'exporter') openExporter();
  });

  /* ================= sheets, dialogs, toasts ================= */
  const sheet = $('#sheet'), scrim = $('#scrim');
  function openSheet(html) { $('#sheetBody').innerHTML = html; sheet.classList.add('show'); scrim.classList.add('show'); } // perf-lint: ok one-shot mount when a sheet or dialog opens
  function closeSheet() { sheet.classList.remove('show'); scrim.classList.remove('show'); $('#dialog').classList.remove('show'); }
  scrim.onclick = closeSheet; document.addEventListener('keydown', (e) => { if (e.key === 'Escape') closeSheet(); });
  function openCrash(id) { const c = CRASHES.find((x) => x.id === id); openSheet(`<h4>${c.kind}, ${c.proc === 'ml' ? ':ml' : 'UI'}</h4><div class="cap">${c.title}. ${c.when}</div><pre>${G.esc(c.body)}</pre><div class="sec-note" style="margin-bottom:16px">${c.note}</div><div style="display:flex;gap:8px;justify-content:flex-end"><button class="btn sm ghost" id="shClose">Close</button><button class="btn sm" id="shShare">Share report</button></div>`); $('#shClose').onclick = closeSheet; $('#shShare').onclick = () => { closeSheet(); toast('Shared a scrubbed report'); }; }
  function openExporter() {
    openSheet(`<h4>Exporter</h4><div class="cap" style="margin-bottom:16px">Hourly summaries and error events only. Never the minute tier.</div><label class="cap" for="ep">Endpoint</label><input id="ep" value="http://192.168.1.40:4318" style="width:100%;height:48px;margin-top:8px;border-radius:12px;border:1px solid var(--outline);background:transparent;color:var(--content);font:var(--type-body);padding:0 12px"><div class="sec-note" id="epMsg">Collectors on your own network can use plain http after one confirmation.</div><div style="display:flex;gap:8px;justify-content:flex-end;margin-top:16px"><button class="btn sm ghost" id="shClose">Close</button><button class="btn sm" id="epTest">Test connection</button></div>`);
    $('#shClose').onclick = closeSheet; $('#epTest').onclick = () => { const v = $('#ep').value, m = $('#epMsg'); if (!/^https?:\/\/.+/.test(v)) { m.innerHTML = `<span style="color:var(--error)">Enter an address that starts with https:// or http://</span>`; return; } m.innerHTML = '<div class="shim"></div>'; setTimeout(() => { m.innerHTML = v.startsWith('https') ? status('ok', 'Connected in 38 ms. Exports start after this test.') : `${status('over', 'This endpoint uses plain http')}<br>Confirm it once to continue. Data sent: hourly summaries only.`; }, 900); }; // perf-lint: ok one-shot mount when a sheet or dialog opens
  }
  function dialog(title, body, cta, fn, destructive) { $('#dialogBody').innerHTML = `<h4>${title}</h4><p>${body}</p><div class="acts"><button class="btn sm ghost" id="dCancel">Cancel</button><button class="btn sm ${destructive ? 'danger' : ''}" id="dOk">${cta}</button></div>`; scrim.classList.add('show'); $('#dialog').classList.add('show'); $('#dCancel').onclick = closeSheet; $('#dOk').onclick = () => { closeSheet(); fn(); }; } // perf-lint: ok one-shot mount when a sheet or dialog opens
  let toastT; function toast(msg, which = '#toast2') { const t = $(which); t.textContent = msg; t.classList.add('show'); clearTimeout(toastT); toastT = setTimeout(() => t.classList.remove('show'), 2400); }

  /* ================= header ribbon ================= */
  function drawHeader() { const c = $('#ribbonC'); G.drawStrip(c, S.frames, DL(), { max: 16, pad: 1, h: 26 }); text($('#ribbonL'), S.mode === 'Idle' ? 'Still, no frames' : `${S.mode}, ${S.refreshHz} Hz`); }

  /* ================= entry flow ================= */
  function showEntry() { $('#settings').hidden = false; $('#dx').hidden = true; st.labsTaps = 0; st.labsOn = false; $('#labs').hidden = true; $('#openDx').hidden = true; $('#labsSw').setAttribute('aria-checked', false); $('#verSub').textContent = '1.0.0 (412)'; }
  $('#entryBtn').onclick = showEntry; $('#dxBack').onclick = showEntry; $('#aboutBack').onclick = () => toast('Settings', '#toast');
  $('#verRow').onclick = () => {
    if (st.labsOn) return; st.labsTaps++; const left = 7 - st.labsTaps; const ph = $('#phone'); ph.animate([{ transform: 'none' }, { transform: 'translateX(-1.5px)', offset: 0.25 }, { transform: 'translateX(1.5px)', offset: 0.75 }, { transform: 'none' }], { duration: 160, easing: 'linear' }); /* same as .shake, without a forced reflow */
    if (left <= 0) { st.labsOn = true; $('#labs').hidden = false; toast('Labs unlocked', '#toast'); }
    else if (st.labsTaps >= 3) toast(`${left} more tap${left > 1 ? 's' : ''} to unlock Labs`, '#toast');
  };
  $('#labsSw').onclick = (e) => { const on = e.currentTarget.getAttribute('aria-checked') !== 'true'; e.currentTarget.setAttribute('aria-checked', on); $('#openDx').hidden = !on; };
  $('#openDx').onclick = () => { $('#settings').hidden = true; $('#dx').hidden = false; setTimeout(() => { moveThumb(); refreshAll(); }, 20); };

  /* ================= scenarios ================= */
  const HINTS = { scroll: 'Scrolling the library. The governor flips to Gesture, bulk work parks at the next quantum, and a preemption marker appears on each lane that was busy.', fling: 'Flinging, with rests in between. Bulk work resumes in the gaps after 250 ms of stillness.', search: 'A finger on the search button. The text encoder climbs the residency ladder and C0 jobs run on the GPU in frame gaps.', index: 'No interaction. Bulk work runs at high duty on the NPU, CPU little and decode lanes.', thermal: 'The phone heats up. Duty cycle falls, then bulk and speculative work switch off past 0.85. Frames are protected first.', squeeze: 'Available memory drops. The ML budget shrinks and models step down to Mapped.' };
  $('#scn').onclick = (e) => { const b = e.target.closest('[data-scn]'); if (!b) return; const k = b.dataset.scn; G.scenario(k); $$('#scn .pill').forEach((p) => p.classList.toggle('on', S.scenario === p.dataset.scn)); $('#scnHint').textContent = HINTS[k]; if (['scroll', 'fling'].includes(k)) setTab('frames'); else if (['search', 'index', 'thermal'].includes(k)) setTab('ml'); else if (k === 'squeeze') setTab('overview'); };

  /* ================= main loop ================= */
  function boot() {
    const q = new URLSearchParams(location.search); // ?tab=ml&range=24h&theme=light&wall=1&scn=thermal  (for review links and screenshots)
    if (q.get('theme') === 'light') { root.classList.remove('dark'); $('#themeBtn').textContent = 'Light'; $('#themeBtn').setAttribute('aria-pressed', false); }
    if (q.get('wall')) { st.wall = true; $('#stage').classList.add('wall'); $('#wallBtn').setAttribute('aria-pressed', true); }
    if (q.get('range') && RANGES[q.get('range')]) $(`#ranges [data-r="${q.get('range')}"]`).click();
    if (q.get('scn')) G.scenario(q.get('scn'));
    if (q.get('tab')) { st.tab = q.get('tab'); $$('#seg button').forEach((b) => b.setAttribute('aria-selected', b.dataset.tab === st.tab)); $$('.panel').forEach((p) => (p.hidden = p.dataset.tab !== st.tab)); }
    if (q.get('only')) $$('.panel').forEach((p) => { if (p.dataset.tab !== q.get('only')) p.style.display = 'none'; });
    G.readColors(); $('#dx').hidden = false; moveThumb();
    $('#tlAxis').firstElementChild.textContent = '10 s ago';
    refreshAll();
    let last = performance.now();
    setInterval(() => { // 4 Hz data tick. In production this is the only timer Diagnostics owns.
      const now = performance.now(); G.step(Math.min(500, Math.round((now - last) / 5) * 5) || 250); last = now;
      if (document.hidden) return;
      S.battery = 78 - Math.floor(S.t / 600000); text($('#clock'), new Date().toLocaleTimeString([], { hour: 'numeric', minute: '2-digit' }).replace(/ ?[AP]M/, ''));
      drawHeader(); drawStripTab(); drawTimeline(); tick(false);
    }, 250);
  }
  boot();
})();
