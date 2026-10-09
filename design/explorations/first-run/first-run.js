/* Gallery first-run prototype. Plain JS, no dependencies. 1 CSS px == 1 dp.
 *
 * Performance contract (CLAUDE.md "Performance rules", docs/design/first-run.md §11):
 *  1. DOM is constructed once, at load (static markup in index.html; the grid, wall, picker, chips and flyers here).
 *  2. Events only toggle `hidden`/classes, write attributes, or write text nodes. No innerHTML after load.
 *  3. Live values (progress, counts) write only their own text node, with tabular figures, at most 4x/s.
 *  4. Motion is transform and opacity only (CSS + WAAPI). Progress bars are scaleX; the ring's dashoffset is an
 *     attribute written at 4 Hz, never transitioned.
 */
(() => {
  'use strict';
  const $ = (s, r = document) => r.querySelector(s);
  const $$ = (s, r = document) => [...r.querySelectorAll(s)];
  const params = new URLSearchParams(location.search);
  const phone = $('#phone');

  /* ---------------- World state ---------------- */
  const S = {
    theme: params.get('theme') || (matchMedia('(prefers-color-scheme: dark)').matches ? 'dark' : 'light'),
    welcome: params.get('welcome') || 'salon',
    ai: params.get('ai') || 'ring',
    android: '14', net: 'wifi', power: 'charging', storage: 'ok', sd: 'on',
    motion: params.get('motion') || (matchMedia('(prefers-reduced-motion: reduce)').matches ? 'reduced' : 'full'),
    speed: 1, limCard: 'invite', limNot: 0, access: 'unasked', denials: 0, chosen: [], empty: false, placeholder: false,
    screen: 'intro', introStep: 'welcome', history: [], choreo: null, results: null, sysKind: 'first', openSheet: null,
  };
  const L = {};
  const L0 = { on: false, faces: false, phase: 'off', mb: 0, indexed: 0, block: null, pause: null, readyShown: false, doneShown: false,
    invited: false, mobileOk: false, userPaused: false, chargingOnly: true, threshold: 50, upgrade: false, gone: false, lineGone: false, finishNow: false };
  Object.assign(L, L0);
  const PACK_MB = 388, FULL_TOTAL = 8240;

  /* ---------------- Abstract photographs ---------------- */
  function rng(seed) { let a = seed >>> 0; return () => { a = (a + 0x6D2B79F5) | 0; let t = Math.imul(a ^ (a >>> 15), 1 | a); t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t; return ((t ^ (t >>> 14)) >>> 0) / 4294967296; }; }
  const SCENES = {
    sea(r) { const h = 28 + r() * 22, sx = 18 + r() * 64, hz = 44 + r() * 12;
      return `radial-gradient(circle at ${sx}% ${hz - 5}%, hsl(48 100% 94%) 0 3%, hsla(38,100%,76%,.55) 5%, transparent 24%),
        linear-gradient(180deg, hsl(${h - 12} 52% ${66 + r() * 8}%) 0%, hsl(${h + 4} 88% ${72 + r() * 6}%) ${hz - 1}%, hsl(${200 + r() * 14} 28% ${50 + r() * 8}%) ${hz}%, hsl(206 30% 40%) ${hz + 14}%, hsl(${32 + r() * 8} 42% ${60 + r() * 8}%) ${hz + 30}%, hsl(36 45% 76%) 100%)`; },
    night(r) { let dots = ''; for (let i = 0; i < 7; i++) { const x = r() * 100, y = 30 + r() * 55, hue = r() > .5 ? 36 + r() * 14 : 200 + r() * 20, s = 2 + r() * 4;
        dots += `radial-gradient(circle at ${x}% ${y}%, hsla(${hue},90%,72%,.85) 0 ${s}%, transparent ${s * 2.2}%),`; }
      return dots + `linear-gradient(180deg, hsl(${222 + r() * 16} 38% ${12 + r() * 6}%) 0%, hsl(${260 + r() * 20} 22% ${18 + r() * 6}%) 70%, hsl(28 30% 16%) 100%)`; },
    food(r) { const x = 35 + r() * 30, y = 40 + r() * 25, fh = r() > .5 ? 14 + r() * 22 : 70 + r() * 40;
      return `radial-gradient(ellipse 22% 20% at ${x}% ${y}%, hsl(${fh} 58% 44%) 0, hsl(${fh + 10} 50% 52%) 45%, transparent 100%),
        radial-gradient(ellipse 34% 32% at ${x}% ${y + 2}%, hsl(40 28% 93%) 0 60%, hsla(40,20%,80%,.6) 78%, transparent 100%),
        radial-gradient(ellipse 18% 16% at ${100 - x + 6}% ${y + 34}%, hsla(30,40%,88%,.85), transparent 100%),
        radial-gradient(ellipse 70% 50% at 20% 0%, hsla(40,80%,80%,.35), transparent 70%),
        linear-gradient(${120 + r() * 40}deg, hsl(26 38% ${34 + r() * 8}%), hsl(22 40% ${22 + r() * 8}%))`; },
    forest(r) { const g = 96 + r() * 30;
      return `linear-gradient(${104 + r() * 16}deg, transparent 38%, rgba(255,248,215,.28) 46%, transparent 56%),
        radial-gradient(ellipse 60% 40% at ${30 + r() * 40}% 20%, hsla(70,50%,88%,.8), transparent 70%),
        linear-gradient(180deg, hsl(${g - 20} 24% ${70 + r() * 8}%) 0%, hsl(${g} 32% ${42 + r() * 8}%) 42%, hsl(${g + 18} 38% ${20 + r() * 6}%) 100%)`; },
    mountain(r) { const sky = 205 + r() * 15;
      return `linear-gradient(to top right, hsl(${sky + 10} 16% ${34 + r() * 8}%) 49.6%, transparent 50%) 0 100%/62% 58% no-repeat,
        linear-gradient(to top left, hsl(${sky + 4} 14% ${44 + r() * 8}%) 49.6%, transparent 50%) 100% 100%/78% 76% no-repeat,
        linear-gradient(to top left, hsl(0 0% 96%) 49.6%, transparent 50%) 62% 24%/24% 22% no-repeat,
        linear-gradient(180deg, hsl(${sky} 55% ${70 + r() * 8}%), hsl(${sky - 10} 40% 88%))`; },
    doc(r) { return `repeating-linear-gradient(180deg, transparent 0 8px, rgba(50,52,60,.22) 8px 10px) 50% 62%/52% 44% no-repeat,
        linear-gradient(#3a3f4a, #3a3f4a) 26% 22%/30% 5% no-repeat,
        linear-gradient(hsl(36 10% 95%), hsl(40 14% 90%)) 50% 50%/70% 84% no-repeat,
        linear-gradient(${130 + r() * 30}deg, hsl(28 22% ${36 + r() * 10}%), hsl(24 24% ${26 + r() * 8}%))`; },
    interior(r) { const x = 20 + r() * 60;
      return `radial-gradient(ellipse 34% 30% at ${x}% 30%, hsla(40,100%,82%,.9), hsla(32,90%,60%,.25) 50%, transparent 80%),
        linear-gradient(180deg, hsl(28 30% ${30 + r() * 10}%) 0%, hsl(22 34% ${18 + r() * 6}%) 70%, hsl(20 30% 12%) 100%)`; },
    portrait(r) { const skin = `hsl(${22 + r() * 8} ${38 + r() * 12}% ${50 + r() * 16}%)`, hair = `hsl(${20 + r() * 10} 28% ${10 + r() * 10}%)`, cloth = r() > .5 ? 'hsl(36 28% 92%)' : `hsl(${r() * 360} 26% ${38 + r() * 20}%)`, bg = 20 + r() * 30, cx = 38 + r() * 24;
      return `radial-gradient(ellipse 11% 13% at ${cx}% 44%, ${skin} 0 55%, transparent 100%),
        radial-gradient(ellipse 17% 20% at ${cx}% 41%, ${hair} 0 50%, transparent 100%),
        radial-gradient(ellipse 34% 30% at ${cx}% 100%, ${cloth} 0 70%, transparent 100%),
        radial-gradient(circle at ${100 - cx}% 26%, hsla(44,100%,88%,.7), transparent 55%),
        linear-gradient(180deg, hsl(${bg} 55% ${74 + r() * 8}%), hsl(${bg + 8} 38% ${52 + r() * 8}%))`; },
  };
  const photo = (scene, seed) => SCENES[scene](rng(seed * 7919 + 13));
  const SECTIONS = [
    ['Today', null, ['interior', 'food', 'doc', 'interior', 'night', 'portrait']],
    ['Yesterday', null, ['forest', 'forest', 'portrait', 'food']],
    ['Sun 4 Oct', 'Bandra', ['sea', 'sea', 'portrait', 'night', 'night', 'food', 'portrait', 'sea', 'night']],
    ['27 Sep 2026', null, ['doc', 'doc', 'interior', 'portrait', 'food', 'forest']],
    ['24 Aug 2026', 'Goa', ['sea', 'sea', 'portrait', 'sea', 'portrait', 'food', 'sea', 'portrait', 'sea', 'sea', 'food', 'portrait']],
    ['23 Aug 2026', null, ['food', 'portrait', 'sea', 'sea', 'portrait', 'sea']],
    ['2 Aug 2026', 'Manali', ['mountain', 'mountain', 'forest', 'portrait', 'mountain', 'food', 'forest', 'mountain', 'portrait']],
    ['18 Jul 2026', null, ['interior', 'portrait', 'night', 'food', 'doc', 'interior']],
    ['30 Jun 2026', 'Pune', ['forest', 'portrait', 'sea', 'food', 'forest', 'interior', 'portrait', 'night', 'doc']],
  ];
  const DUR = { 4: '0:14', 13: '1:02', 31: '0:38', 50: '0:09' };
  const LIB = []; SECTIONS.forEach(([, , scenes], si) => scenes.forEach(sc => LIB.push({ id: LIB.length, sec: si, scene: sc, bg: photo(sc, LIB.length + 1), dur: DUR[LIB.length] || null })));
  const THINGS = [
    { k: 'Beaches', scene: 'sea', at: .06 }, { k: 'Food', scene: 'food', at: .1 }, { k: 'Documents', scene: 'doc', at: .14 },
    { k: 'Evenings in', scene: 'interior', at: .22 }, { k: 'City at night', scene: 'night', at: .3 }, { k: 'Mountains', scene: 'mountain', at: .42 },
    { k: 'Forests', scene: 'forest', at: .55 }, { k: 'Sunsets', scene: 'sea', at: .68 }, { k: 'Portraits', scene: 'portrait', at: .8 }];

  /* ---------------- Small helpers (all write-if-changed) ---------------- */
  const rm = () => S.motion === 'reduced';
  const wait = ms => new Promise(r => setTimeout(r, rm() ? Math.min(ms, 60) : ms));
  const total = () => S.access === 'full' ? (S.empty ? 0 : FULL_TOTAL) : S.access === 'partial' ? S.chosen.length : 0;
  const readyAt = () => { const t = total(); return t < 500 ? t : Math.min(2000, Math.ceil(t * 0.25)); };
  const frac = () => L.indexed / Math.max(total(), 1);
  function writeText(el, txt) { if (!el) return; const n = el.firstChild; if (n && n.nodeType === 3 && !n.nextSibling) { if (n.data !== txt) n.data = txt; } else if (el.textContent !== txt) el.textContent = txt; }
  function setNum(el, v) { if (!el) return; v = Math.round(v); if (el._v === v) return; el._v = v; writeText(el, v.toLocaleString('en-US')); }
  function setHidden(el, h) { if (el && el.hidden !== h) el.hidden = h; }
  function setAttr(el, k, v) { if (el.getAttribute(k) !== v) el.setAttribute(k, v); }
  function setScaleX(el, f) { const v = `scaleX(${Math.max(0, Math.min(1, f)).toFixed(3)})`; if (el._sx !== v) { el._sx = v; el.style.transform = v; } }
  function rectIn(el) { const p = phone.getBoundingClientRect(), r = el.getBoundingClientRect(), k = p.width / 412; return { x: (r.left - p.left) / k, y: (r.top - p.top) / k, w: r.width / k, h: r.height / k }; }
  let toastT; function toast(msg, ms = 3200) { writeText($('#toastText'), msg); $('#toast').classList.add('on'); clearTimeout(toastT); toastT = setTimeout(() => $('#toast').classList.remove('on'), ms); }
  function tel(name, ...dims) { console.debug('[telemetry]', name, ...dims); }   // event names + enum dims only

  /* ---------------- One-time construction ---------------- */
  const FRAMES = [[16, 24, 150, 196], [182, 0, 214, 144], [182, 160, 100, 100], [298, 160, 98, 132], [16, 236, 112, 84], [144, 276, 138, 176], [298, 308, 98, 98], [16, 336, 112, 116]];
  const el = (tag, cls, parent) => { const e = document.createElement(tag); if (cls) e.className = cls; if (parent) parent.appendChild(e); return e; };
  const wallPh = [];
  FRAMES.forEach(([x, y, w, h], i) => { const f = el('div', 'frame', $('#wall')); f.style.cssText = `left:${x}px;top:${y}px;width:${w}px;height:${h}px;--i:${i}`; wallPh.push(el('div', 'ph', el('div', 'mat', f))); });

  const tiles = [], secs = [];
  SECTIONS.forEach(([d, p], si) => {
    const sec = el('div', 'sec', $('#gridHost')); sec.dataset.sec = si; secs.push(sec);
    const h = el('div', 'dhead', sec), span = el('span', null, h); span.textContent = d;
    if (p) { const pl = el('span', 'place', span); pl.textContent = ` · ${p}`; }
    sec._grid = el('div', 'grid', sec);
  });
  LIB.forEach(it => {
    const t = el('div', 'tile', secs[it.sec]._grid); t.dataset.id = it.id; t.setAttribute('role', 'img'); t.setAttribute('aria-label', `${it.dur ? 'Video' : 'Photo'}, ${SECTIONS[it.sec][0]}`);
    el('div', 'ph', t).style.background = it.bg;
    if (it.dur) { const d = el('span', 'dur num', t); d.textContent = it.dur; }
    tiles.push(t);
  });
  const pickEls = LIB.map(it => { const d = el('div', null, $('#pgrid')); d.style.background = it.bg; d.dataset.id = it.id; return d; });

  const resGrids = {};
  [...new Set(LIB.map(x => x.scene))].forEach(sc => { const g = el('div', 'grid', $('#resGrids')); g.hidden = true; g.dataset.scene = sc; LIB.filter(x => x.scene === sc).forEach(it => el('div', 'ph', el('div', 'tile', g)).style.background = it.bg); resGrids[sc] = g; });
  const portraits = LIB.filter(x => x.scene === 'portrait');
  const peopleEls = [0, 1, 2, 3, 4].map(i => { const p = el('div', 'p', $('#people')); p.hidden = true; const im = el('i', null, p); im.style.background = portraits[i].bg; const s = el('span', 'num', p); s.textContent = 'Add name'; p._label = s; return p; });
  const sceneCount = c => LIB.filter(x => x.scene === c.scene).length * 97 * (c.k === 'Sunsets' ? .6 : 1);
  function makeChip(c, parent) { const b = el('button', 'chip', parent); b.dataset.k = c.k; b.dataset.scene = c.scene; el('i', null, b).style.background = LIB.find(x => x.scene === c.scene).bg; b.appendChild(document.createTextNode(c.k + ' ')); b._n = el('em', 'num', b); b.addEventListener('click', () => openResults(c)); return b; }
  const thingEls = THINGS.map(c => { const b = makeChip(c, $('#things')); b.hidden = true; return b; });
  THINGS.forEach(c => setNum(makeChip(c, $('#edChips'))._n, sceneCount(c)));
  const flyers = FRAMES.map(() => { const f = el('div', 'flyer', $('#flyers')); f._in = el('div', 'in', f); return f; });

  /* ---------------- Theme, fit ---------------- */
  function applyTheme() { document.documentElement.classList.toggle('dark', S.theme === 'dark'); document.documentElement.classList.toggle('rm', rm()); }
  function fit() { const st = $('#stage'), k = Math.max(0.2, Math.min((st.clientHeight - 32) / 935, (st.clientWidth - 32) / 432, 1)); $('#stageInner').style.transform = `translate(-50%, -50%) scale(${k})`; }

  /* ---------------- Screens ---------------- */
  function show(id, { instant = false, push = true } = {}) {
    if (push && S.screen && S.screen !== id) S.history.push(S.screen);
    S.screen = id;
    $$('.screen').forEach(s => { if (instant) s.classList.add('instant'); s.classList.toggle('on', s.id === 's-' + id || (id === 'intro' && S.placeholder && s.id === 's-all')); });
    if (instant) requestAnimationFrame(() => $$('.screen').forEach(s => s.classList.remove('instant')));
    $('#statusbar').classList.toggle('on-dark', id === 'home');
    if (id === 'search') renderSearch();
    if (id === 'home') renderHome();
    if (id === 'all') deliverPending();
  }
  function back() { show(S.history.pop() || 'all', { push: false }); }
  $$('[data-back]').forEach(b => b.addEventListener('click', back));
  $$('[data-privacy]').forEach(b => b.addEventListener('click', () => { closeSheet(); show('privacy'); }));

  /* ---------------- Intro ---------------- */
  function setIntroStep(step) {
    S.introStep = step;
    $$('.panel .step').forEach(s => {
      const on = s.dataset.step === step;
      if (on && s.hidden) { s.hidden = false; s.classList.add('entering'); requestAnimationFrame(() => requestAnimationFrame(() => s.classList.remove('entering'))); }
      else if (!on) setHidden(s, true);
    });
    $('#wall').classList.toggle('compact', step === 'access');
    $('#bigwrap').classList.toggle('compact', step === 'access');
    setHidden($('#choices14'), S.android !== '14'); setHidden($('#choices13'), S.android === '14');
    const h = $(`.panel .step[data-step="${step}"] h1, .panel .step[data-step="${step}"] h2`); if (h) setTimeout(() => h.focus({ preventScroll: true }), 50);
  }
  function startIntro(step = 'welcome') {
    const intro = $('#s-intro');
    intro.classList.remove('dir-salon', 'dir-spot', 'dir-contact', 'hung', 'lightson');
    intro.classList.add('dir-' + S.welcome);
    intro.style.opacity = '';
    wallPh.forEach(p => p.classList.remove('dev'));
    S.placeholder = S.welcome === 'contact';
    applyAccess();
    $('#dock').classList.add('hidden');
    show('intro', { instant: true, push: false }); S.history = [];
    setIntroStep(step);
    // Restart the CSS entrance without a forced reflow: re-add the classes two frames later.
    requestAnimationFrame(() => requestAnimationFrame(() => intro.classList.add('hung', 'lightson')));
  }
  $('#goAccess').addEventListener('click', () => setIntroStep('access'));
  $('#askAccess').addEventListener('click', () => openSys('first'));
  $('#notNow').addEventListener('click', () => { tel('onboarding.action', 'access', 'not_now'); S.access = 'none'; leaveIntro(); });
  $('#toPrivacy1').addEventListener('click', () => show('privacy'));
  $('#keepGo').addEventListener('click', () => setIntroStep('access'));
  $('#fresh').addEventListener('click', () => { Object.assign(L, L0); setIntroStep('access'); toast('Starting fresh. Gallery will ask about learning later.'); });
  function leaveIntro() { S.placeholder = false; applyAccess(); show('all', { push: false }); S.history = []; $('#dock').classList.remove('hidden'); }

  /* ---------------- Android permission dialog (static variants) ---------------- */
  function openSys(kind) {
    S.sysKind = kind;
    const id = S.android === '14' ? (kind === 'more' ? 'sys-more14' : 'sys-first14') : S.android === '13' ? 'sys-13' : 'sys-12';
    $('#sysScrim').classList.add('on'); $('#' + id).classList.add('on');
    tel('permission.prompt_shown', kind);
    setTimeout(() => $(`#${id} button`).focus(), 60);
  }
  function closeSys() { $$('.sysdlg.on').forEach(d => d.classList.remove('on')); $('#sysScrim').classList.remove('on'); }
  $$('.sysdlg button').forEach(b => b.addEventListener('click', () => { closeSys(); onPermission(b.dataset.r); }));
  function onPermission(r) {
    tel('permission.result', r);
    if (r === 'full') { S.access = 'full'; S.chosen = []; grant(); }
    else if (r === 'partial') openPicker();
    else if (r === 'deny') { S.denials++; S.access = S.denials >= 2 ? 'blocked' : 'denied'; if (S.screen === 'intro') leaveIntro(); else applyAccess(); }
  }

  /* ---------------- Android photo picker ---------------- */
  let pickSel = new Set();
  function openPicker() {
    pickSel = new Set(S.sysKind === 'more' ? S.chosen : []);
    pickEls.forEach(d => d.classList.toggle('sel', pickSel.has(+d.dataset.id)));
    setNum($('#pickCount'), pickSel.size);
    S.pickerFrom = S.screen; show('picker');
  }
  pickEls.forEach(d => d.addEventListener('click', () => { const id = +d.dataset.id; pickSel.has(id) ? pickSel.delete(id) : pickSel.add(id); d.classList.toggle('sel'); setNum($('#pickCount'), pickSel.size); }));
  $('#pickDone').addEventListener('click', () => {
    S.access = 'partial'; S.chosen = [...pickSel].sort((a, b) => a - b); S.history.pop();
    if (S.pickerFrom === 'intro') { show('intro', { push: false, instant: true }); grant(); }
    else { show('all', { push: false }); applyAccess(); developVisible(); scheduleInvite(); }
  });

  /* ---------------- Android Settings ---------------- */
  function openSettings() { $$('#s-sysset .opt').forEach(o => o.classList.toggle('sel', o.dataset.perm === 'denied')); show('sysset'); }
  $$('#s-sysset .opt').forEach(o => o.addEventListener('click', () => $$('#s-sysset .opt').forEach(x => x.classList.toggle('sel', x === o))));
  $('#sysBack').addEventListener('click', () => {
    const v = $('#s-sysset .opt.sel').dataset.perm;
    show('all', { push: false }); S.history = [];
    tel('permission.result_on_resume', v);
    if (v === 'full') { S.access = 'full'; S.denials = 0; }
    else if (v === 'partial') { S.access = 'partial'; S.chosen = LIB.filter((_, i) => i % 5 === 0).map(x => x.id); }
    else return;
    applyAccess(); developVisible(); scheduleInvite();
  });

  /* ---------------- All: apply access by toggling, never rebuilding ---------------- */
  function needState() {
    if (S.access === 'full') return S.empty ? 'empty' : null;
    if (S.access === 'partial') return S.chosen.length ? null : 'partial0';
    return S.access === 'unasked' ? 'none' : S.access;
  }
  function applyAccess() {
    const need = S.placeholder ? null : needState();
    $('#s-all').classList.toggle('unexposed', S.placeholder);
    setHidden($('#gridPh'), !S.placeholder);
    setHidden($('#gridHost'), S.placeholder || !!need);
    const chosen = new Set(S.chosen);
    if (!S.placeholder && !need) {
      const visible = id => S.access === 'full' || chosen.has(id);
      tiles.forEach(t => setHidden(t, !visible(+t.dataset.id)));
      secs.forEach((s, si) => setHidden(s, !LIB.some(it => it.sec === si && visible(it.id))));
    }
    const n = S.chosen.length;
    const endNote = !S.placeholder && S.access === 'partial' && !!n;
    setHidden($('#limCard'), !endNote || S.limCard !== 'invite');
    setHidden($('#placard'), !endNote || S.limCard === 'invite');
    setNum($('#lcN'), n); writeText($('#lcUnit'), n === 1 ? 'photo' : 'photos');
    setNum($('#plN'), n); writeText($('#plUnit'), n === 1 ? 'photo' : 'photos');
    setHidden($('#subFull'), S.placeholder || S.access !== 'full' || S.empty);
    setHidden($('#subSd'), S.sd !== 'on');
    setHidden($('#subPartial'), S.placeholder || S.access !== 'partial' || !n);
    setNum($('#subN'), n); writeText($('#subUnit'), n === 1 ? 'photo' : 'photos');
    setHidden($('#needs'), !need);
    $$('#needs [data-need]').forEach(d => setHidden(d, d.dataset.need !== need));
    updateAI();
  }
  $$('#needs [data-act]').forEach(b => b.addEventListener('click', () => {
    const a = b.dataset.act; tel('onboarding.action', 'needs', a);
    if (a === 'settings') openSettings(); else if (a === 'camera') toast('Opens the camera. New photos appear here by themselves.'); else if (a === 'folder') toast('Opens Android’s folder picker for a folder Gallery can’t see yet.');
    else openSys(a === 'more' ? 'more' : 'first');
  }));
  $('#morePhotos').addEventListener('click', () => openSys('more'));
  /* Access card: primary re-prompts (system dialog); "Not now" snoozes it for 30 days; the third Not now retires it */
  $('#lcAllow').addEventListener('click', () => { tel('permission.card_action', 'allow_all'); openSys('more'); });
  $('#lcLater').addEventListener('click', () => {
    S.limNot++; S.limCard = S.limNot >= 3 ? 'retired' : 'snoozed'; tel('permission.card_action', 'not_now', Math.min(S.limNot, 3));
    applyAccess(); syncControls();
  });
  $('#srcMore').addEventListener('click', () => openSys('more'));
  $('#srcLink').addEventListener('click', () => openSheet('sh-sources'));
  $('#addFolder').addEventListener('click', () => toast('Opens Android’s folder picker. Gallery only sees the folder you choose.'));
  const visibleTiles = () => tiles.filter(t => !t.hidden && !t.closest('.sec').hidden);

  /* ---------------- The instant first grid ---------------- */
  phone.addEventListener('pointerdown', e => { if (S.choreo && !e.target.closest('.sysdlg')) S.choreo.finish(); }, true);
  function developVisible() {
    const vt = visibleTiles();
    vt.forEach((t, i) => { t.style.setProperty('--d', Math.min(i * 22, 400) + 'ms'); t.classList.add('dev'); });
    setTimeout(() => vt.forEach(t => t.classList.remove('dev')), 1000);
  }
  async function grant() {
    if (S.screen !== 'intro') { applyAccess(); developVisible(); scheduleInvite(); return; }
    tel('first_grid.grant'); const t0 = performance.now();
    const intro = $('#s-intro');
    S.placeholder = false; applyAccess();
    const vt = visibleTiles();
    const firstN = S.welcome === 'salon' && !rm() ? Math.min(FRAMES.length, vt.length) : 0;
    let done = false;
    const anims = [];
    const cleanup = () => {
      if (done) return; done = true;
      anims.forEach(a => a.cancel()); flyers.forEach(f => f.classList.remove('on'));
      vt.forEach(t => t.classList.remove('wait', 'ghost', 'dev'));
      intro.classList.remove('on'); intro.style.opacity = '';
      $('#s-all').classList.add('on'); S.screen = 'all'; S.history = [];
      $('#dock').classList.remove('hidden'); S.choreo = null;
      tel('first_grid.viewport_complete_ms', Math.round(performance.now() - t0));
      scheduleInvite();
    };
    S.choreo = { finish: cleanup };
    vt.forEach((t, i) => t.classList.add(i < firstN ? 'ghost' : 'wait'));
    $('#s-all').classList.add('on');
    intro.style.transition = `opacity ${rm() ? 120 : 240}ms var(--ease-standard)`;
    const bgOf = t => LIB[+t.dataset.id].bg;
    const develop = (list, delayOf) => list.forEach((t, i) => { t.style.setProperty('--d', delayOf(t, i) + 'ms'); t.classList.replace('wait', 'dev'); });
    if (rm()) { intro.style.opacity = 0; vt.forEach(t => t.classList.remove('wait')); await wait(140); cleanup(); return; }
    if (S.welcome === 'salon') {
      for (let i = 0; i < firstN; i++) { wallPh[i].style.background = bgOf(vt[i]); wallPh[i].style.setProperty('--d', i * 40 + 'ms'); wallPh[i].classList.add('dev'); }
      await wait(560); if (done) return;
      for (let i = 0; i < firstN; i++) {   // the hang: transform only
        const from = rectIn(wallPh[i].parentNode), to = rectIn(vt[i]), f = flyers[i];
        const sx = from.w / to.w, sy = from.h / to.h, s = Math.max(sx, sy);
        f.style.width = to.w + 'px'; f.style.height = to.h + 'px'; f._in.style.background = bgOf(vt[i]); /* perf-lint: ok FLIP setup */
        f.classList.add('on');
        const opt = { duration: 420, delay: i * 18, easing: 'cubic-bezier(0.2, 0, 0, 1)', fill: 'both' };
        anims.push(f.animate([{ transform: `translate(${from.x}px, ${from.y}px) scale(${sx}, ${sy})` }, { transform: `translate(${to.x}px, ${to.y}px) scale(1, 1)` }], opt));
        anims.push(f._in.animate([{ transform: `scale(${s / sx}, ${s / sy})` }, { transform: 'scale(1, 1)' }], opt));
      }
      intro.style.opacity = 0;
      develop(vt.slice(firstN), (t, i) => Math.min(i * 22 + 160, 520));
      setTimeout(() => $('#dock').classList.remove('hidden'), 300);
      await wait(420 + firstN * 18 + 40); if (done) return;
      vt.slice(0, firstN).forEach(t => t.classList.remove('ghost'));
      flyers.forEach(f => f.classList.remove('on'));
      await wait(400); cleanup();
    } else if (S.welcome === 'spot') {
      intro.style.opacity = 0;
      const c0 = rectIn($('#gridHost'));
      develop(vt, t => { const r = rectIn(t); return Math.min(((r.x - c0.x) * 0.9 + (r.y - c0.y) * 0.6) * 0.9, 640); });
      setTimeout(() => $('#dock').classList.remove('hidden'), 300);
      await wait(900); cleanup();
    } else {
      intro.style.opacity = 0;
      develop(vt, (t, i) => Math.min(i * 24, 480));
      setTimeout(() => $('#dock').classList.remove('hidden'), 260);
      await wait(760); cleanup();
    }
  }

  /* ---------------- AI invitation ---------------- */
  let inviteT;
  function scheduleInvite() {
    clearTimeout(inviteT);
    if (L.on || L.invited || total() === 0) return;
    inviteT = setTimeout(() => { if (S.screen === 'all' && !L.on && !S.openSheet) { $('#callout').classList.add('on'); L.invited = true; tel('ai.invite_shown'); } }, rm() ? 800 : 2400);
  }
  $('#coLater').addEventListener('click', () => { $('#callout').classList.remove('on'); tel('ai.consent', 'search', 'later'); toast('Turn it on anytime from Search.'); });
  $('#coSetup').addEventListener('click', () => { $('#callout').classList.remove('on'); openLearn(); });

  /* ---------------- Sheets: static markup, opened by class ---------------- */
  function openSheet(id) {
    closeSheet(true);
    const s = $('#' + id); S.openSheet = id; s.scrollTop = 0; s.classList.add('on'); $('#scrim').classList.add('on');
    setTimeout(() => s.querySelector('h3').focus({ preventScroll: true }), 80);
  }
  function closeSheet(keepScrim) { if (S.openSheet) $('#' + S.openSheet).classList.remove('on'); S.openSheet = null; if (!keepScrim) $('#scrim').classList.remove('on'); }
  $('#scrim').addEventListener('click', () => closeSheet());
  function syncThreshold() { $$('[data-thr]').forEach(n => setNum(n, L.threshold)); $$('[data-thr-input]').forEach(i => { if (+i.value !== L.threshold) i.value = L.threshold; }); }
  $$('[data-thr-input]').forEach(i => i.addEventListener('input', () => { L.threshold = +i.value; syncThreshold(); }));
  function prepLearn() {
    const low = S.storage === 'low', sh = $('#sh-learn');
    $$('[data-dl]', sh).forEach(e => setHidden(e, (e.dataset.dl === 'low') !== low));
    $$('[data-net]', sh).forEach(e => setHidden(e, e.dataset.net !== S.net || (low && e.tagName === 'BUTTON')));
    syncThreshold();
  }
  function openLearn() { prepLearn(); tel('onboarding.step_viewed', 'ai_search'); openSheet('sh-learn'); }
  const turnOn = mobile => { L.on = true; if (mobile) L.mobileOk = true; tel('ai.consent', 'search', mobile ? 'on_mobile_data' : 'on'); tel('onboarding.step_viewed', 'ai_faces'); openSheet('sh-faces'); };
  $('#lnOn').addEventListener('click', () => turnOn(false));
  $('#lnOnLow').addEventListener('click', () => turnOn(false));
  $('#lnCell').addEventListener('click', () => turnOn(true));
  $('#lnStorage').addEventListener('click', () => toast('Opens Android storage settings. Gallery checks again when you come back.'));
  $('#lnLater').addEventListener('click', () => { closeSheet(); tel('ai.consent', 'search', 'later'); toast('Turn it on anytime from Search.'); });
  $('#fcNo').addEventListener('click', () => { L.faces = false; tel('ai.consent', 'faces', 'off'); startLearning(); });
  $('#fcYes').addEventListener('click', () => { L.faces = true; tel('ai.consent', 'faces', 'on'); startLearning(); });
  function startLearning() {
    closeSheet(); Object.assign(L, { phase: 'waiting', mb: 0, indexed: 0, readyShown: false, doneShown: false, gone: false, lineGone: false });
    tick(true);
    toast(L.block === 'offline' ? "The download starts when you're back online. Browse as usual." : L.block === 'wifi' ? 'The download starts on Wi-Fi. Browse as usual.' : L.block === 'storage' ? 'Learning starts when there’s room for the download.' : 'Downloading now. Keep browsing; nothing waits for it.');
  }
  function openStatus() {
    writeText($('#stWhy'), statusSentence());
    setHidden($('#stPause'), L.phase === 'done'); writeText($('#stPause'), L.userPaused ? 'Resume' : 'Pause');
    setHidden($('#stCell'), L.block !== 'wifi');
    const canFinish = !L.finishNow && ['learning', 'paused'].includes(L.phase) && !L.upgrade;
    setHidden($('#stFinish'), !canFinish); setHidden($('#stFinishNote'), !canFinish);
    $('#stFinish').disabled = S.power !== 'charging';
    writeText($('#stFinishNote'), S.power === 'charging' ? 'Shows progress in your notifications, with Pause. Runs only while charging.' : 'Finish now works while charging. Plug in to use it.');
    syncThreshold(); liveStatus(); openSheet('sh-status');
  }
  $('#stFinish').addEventListener('click', () => { if (S.notifAsked) { startFinish(); return; } tel('notification.preprompt_shown', 'understanding'); openSheet('sh-notif'); });
  $('#ntNo').addEventListener('click', () => { S.notifAsked = true; tel('notification.preprompt', 'not_now'); startFinish(); });
  $('#ntYes').addEventListener('click', () => { S.notifAsked = true; tel('notification.preprompt', 'continue'); startFinish(); });
  function startFinish() { closeSheet(); L.finishNow = true; tel('index.finish_now'); toast('Gallery will keep going while you\u2019re away, while charging.'); }
  $('#stPause').addEventListener('click', () => { L.userPaused = !L.userPaused; tel('ai.index_user', L.userPaused ? 'pause' : 'resume'); closeSheet(); tick(true); });
  $('#stCell').addEventListener('click', () => { L.mobileOk = true; closeSheet(); tick(true); });
  function openEdition() { setNum($('#edN'), total()); setHidden($('#edPeople'), !L.faces); setNum($('#edPN'), peopleCount()); openSheet('sh-edition'); }
  $('#edGo').addEventListener('click', () => { closeSheet(); show('search'); });
  $('#edLater').addEventListener('click', () => closeSheet());

  /* ---------------- AI simulation ---------------- */
  const peopleCount = () => Math.max(1, Math.round(14 * Math.min(1, frac() / .7)));
  const firstPass = () => !L.upgrade && L.phase !== 'done';   // the first full index always waits for a charger
  function eligible() {
    if (L.userPaused) return 'user';
    if (S.power === 'hot') return 'hot';
    if (S.power === 'saver') return 'saver';
    if (S.screen === 'home') {
      if ((L.chargingOnly || firstPass()) && S.power !== 'charging') return 'charging';
      if (S.power !== 'charging' && +S.power < L.threshold) return 'battery';
    }
    return null;
  }
  let lastLive = 0, lastPhase = '';
  function tick(force) {
    if (L.on && L.phase !== 'off' && L.phase !== 'done') {
      const t = total();
      if (L.phase === 'waiting' || L.phase === 'downloading') {
        L.block = S.storage === 'low' ? 'storage' : S.net === 'offline' ? 'offline' : (S.net === 'cell' && !L.mobileOk) ? 'wifi' : null;
        if (L.block) L.phase = 'waiting';
        else { if (L.phase === 'waiting') tel('ai.pack_download', 'started'); L.phase = 'downloading'; L.mb += 5.5 * S.speed; if (L.mb >= PACK_MB) { L.mb = PACK_MB; L.phase = 'learning'; tel('ai.pack_download', 'completed'); } }
      } else {
        L.pause = eligible(); L.phase = L.pause ? 'paused' : 'learning';
        if (!L.pause) {
          const before = L.indexed;
          L.indexed = Math.min(t, L.indexed + (S.screen === 'home' ? 14 : 9) * S.speed * (t < 500 ? 0.05 : 1));
          [.25, .5, .75].forEach(m => { if (before < t * m && L.indexed >= t * m) tel('index.coverage_milestone', m * 100); });
          if (!L.readyShown && L.indexed >= readyAt() && !L.upgrade) { L.readyShown = true; onReady(); }
          if (L.indexed >= t) { L.phase = 'done'; tel('index.coverage_milestone', 100); onDone(); }
        }
      }
    }
    // Live text at most ~4 Hz; a phase change applies at once.
    const now = performance.now();
    if (force === true || now - lastLive >= 250 || L.phase !== lastPhase) { lastLive = now; lastPhase = L.phase; liveAll(); }
  }
  setInterval(tick, 100);
  function liveAll() { updateAI(); if (S.screen === 'search') liveSearch(); if (S.screen === 'home') renderHome(); if (S.openSheet === 'sh-status') liveStatus(); }

  function shortStatus() {
    const pct = Math.floor(frac() * 100);
    switch (L.phase) {
      case 'waiting': return L.block === 'wifi' ? 'Waiting for Wi-Fi' : L.block === 'offline' ? 'Waiting for internet' : 'Waiting for space';
      case 'downloading': return `Downloading · ${Math.round(L.mb / PACK_MB * 100)}%`;
      case 'paused': return whyPaused().replace('.', '');
      case 'learning': return `Understanding · ${pct}%`;
      case 'done': return 'Your photos are ready to search';
      default: return '';
    }
  }
  const whyPaused = () => ({ user: 'Paused by you.', hot: 'Paused to keep your phone cool.', saver: 'Paused while battery saver is on.', battery: `Waiting for ${L.threshold}% battery.`, charging: 'Waiting for the charger.' }[L.pause] || '');
  function statusSentence() {
    switch (L.phase) {
      case 'waiting': return L.block === 'wifi' ? 'The 388 MB download starts on Wi-Fi.' : L.block === 'offline' ? "The 388 MB download starts when you're back online." : 'The download needs 420 MB free. There’s 260 MB free now.';
      case 'downloading': return 'Downloading the search pack. Dates, places and file names work now.';
      case 'paused': return whyPaused();
      case 'learning': return L.upgrade ? 'Improving search with the new model. Search works fully meanwhile.' : 'Newest photos first. Search already covers what is done.';
      case 'done': return 'Every photo is understood.';
      default: return '';
    }
  }

  function updateAI() {
    const btn = $('#aiBtn'), t = total();
    const ringOn = S.ai === 'ring' && L.on && L.phase !== 'off' && !L.upgrade;
    const cls = 'aisearch' + (ringOn ? ' st-' + (L.gone ? 'gone' : L.phase) : '') + (L.readyShown ? ' ready' : '');
    if (btn.className !== cls) btn.className = cls;
    if (ringOn) {
      setAttr($('#arcDl'), 'stroke-dashoffset', (182.2 * (1 - L.mb / PACK_MB)).toFixed(1));
      setAttr($('#arcLr'), 'stroke-dashoffset', (182.2 * (1 - (L.phase === 'done' ? 1 : frac()))).toFixed(1));
    }
    const st = shortStatus();
    setAttr(btn, 'aria-label', L.on && L.phase !== 'done' && st ? `Search. ${st}` : 'Search');
    const showLine = S.ai === 'line' && L.on && L.phase !== 'off' && !L.lineGone && ['full', 'partial'].includes(S.access);
    $('#learnline').classList.toggle('on', showLine);
    if (showLine) { writeText($('#llText'), L.readyShown && L.phase !== 'done' ? `Search is ready · ${st.toLowerCase()}` : st); liveBar($('#llBar')); }
  }
  function liveBar(bar) {
    const dl = L.phase === 'waiting' || L.phase === 'downloading';
    bar.classList.toggle('learning', !dl && L.phase !== 'paused'); bar.classList.toggle('paused', L.phase === 'paused');
    setScaleX(bar.children[0], L.mb / PACK_MB); setScaleX(bar.children[1], L.phase === 'done' ? 1 : frac());
  }
  $('#learnline').addEventListener('click', openStatus);
  function liveStatus() {
    const dl = L.phase === 'waiting' || L.phase === 'downloading';
    setNum($('#stN'), dl ? L.mb : Math.floor(L.indexed / 10) * 10); setNum($('#stT'), dl ? PACK_MB : total());
    writeText($('#stU'), dl ? 'MB' : 'photos'); liveBar($('#stBar'));
  }

  let pillT, pending = null;
  function pill(title, small, actLabel, act, ms = 6000) {
    if (S.screen !== 'all') { pending = () => pill(title, small, actLabel, act, ms); return; }
    writeText($('#pillTitle'), title); writeText($('#pillSmall'), small); setHidden($('#pillSmall'), !small); writeText($('#pillAct'), actLabel);
    $('#pillAct').onclick = () => { $('#pill').classList.remove('on'); act(); };
    $('#pill').classList.add('on'); clearTimeout(pillT); pillT = setTimeout(() => $('#pill').classList.remove('on'), ms);
  }
  function deliverPending() { if (pending) { const p = pending; pending = null; setTimeout(p, 400); } if (S.pendingEdition) { S.pendingEdition = false; setTimeout(openEdition, 500); } }
  function onReady() {
    tel('search.ready');
    if (S.ai === 'edition') return;
    if (S.ai === 'ring' && !rm()) $('#aiBtn').animate([{ transform: 'scale(1)' }, { transform: 'scale(1.07)', offset: 0.4 }, { transform: 'scale(1)' }], { duration: 700, easing: 'cubic-bezier(0.2, 0, 0, 1)' });   // WAAPI: no reflow to restart
    pill(`Search is ready for your newest ${readyAt().toLocaleString('en-US')} photos`, 'Still learning the rest. Try "beach at sunset".', 'Try it', () => show('search'));
  }
  function onDone() {
    if (L.doneShown) return; L.doneShown = true;
    if (S.ai === 'edition') { if (S.screen === 'all') openEdition(); else S.pendingEdition = true; return; }
    if (S.ai === 'line') setTimeout(() => { L.lineGone = true; updateAI(); }, 2400);
    if (S.ai === 'ring') setTimeout(() => { L.gone = true; updateAI(); }, 1400);
    pill('Your photos are ready to search', L.faces ? `All ${total().toLocaleString('en-US')} understood, including ${peopleCount()} people. Name them whenever you like.` : `All ${total().toLocaleString('en-US')} understood.`, 'Search', () => show('search'), 5000);
  }

  /* ---------------- Search: toggles + text nodes only ---------------- */
  $('#aiBtn').addEventListener('click', () => { $('#callout').classList.remove('on'); $('#pill').classList.remove('on'); S.results = null; $('#q').value = ''; show('search'); setTimeout(() => $('#q').focus({ preventScroll: true }), 300); });
  $$('[data-meta]').forEach(b => b.addEventListener('click', () => toast('Exact matches by date, place and folder work without learning.')));
  $('#cov').addEventListener('click', () => { const k = covKind(); if (k === 'noaccess') return; L.on ? openStatus() : openLearn(); });
  function covKind() {
    if (!['full', 'partial'].includes(S.access) || total() === 0) return 'noaccess';
    if (!L.on) return 'off';
    if (L.phase === 'waiting') return 'waiting-' + L.block;
    if (L.phase === 'paused') return 'paused';
    return L.phase + (L.upgrade && L.phase === 'learning' ? '-up' : '');
  }
  let covK = '', covEl = null;
  function applyCoverage() {
    const k = covKind(); if (k === covK) return; covK = k;
    $$('#cov [data-cov]').forEach(s => setHidden(s, s.dataset.cov !== k)); covEl = $(`#cov [data-cov="${k}"]`);
    $$('#cov [data-ic]').forEach(s => setHidden(s, s.dataset.ic !== (k === 'noaccess' ? 'lock' : k === 'paused' ? 'pause' : 'spark')));
    if (k === 'paused') writeText($('#cov [data-why]'), whyPaused());
  }
  function openResults(c) {
    closeSheet(); S.results = c; $('#q').value = c.k.toLowerCase(); tel('search.step', 'opened_suggestion');
    if (S.screen !== 'search') show('search'); else renderSearch();
  }
  function renderSearch() {   // on open and on user actions: only toggles
    covK = ''; applyCoverage();
    setHidden($('#sResults'), !S.results); setHidden($('#sBrowse'), !!S.results);
    Object.entries(resGrids).forEach(([sc, g]) => setHidden(g, !S.results || S.results.scene !== sc));
    liveSearch();
  }
  function liveSearch() {
    applyCoverage();
    const t = total(), f = frac();
    const vis = covEl;   // only the visible sentence's digits are written
    if (vis) { $$('[data-n="indexed"]', vis).forEach(n => setNum(n, Math.floor(L.indexed / 10) * 10)); $$('[data-n="total"]', vis).forEach(n => setNum(n, t)); $$('[data-n="mb"]', vis).forEach(n => setNum(n, L.mb)); }
    if (S.results) { setNum($('#resN'), sceneCount(S.results) * (L.phase === 'done' || !L.on ? 1 : Math.max(.05, f))); setHidden($('#resTail'), L.phase === 'done' || !L.on); return; }
    const showPeople = L.faces && L.on && f > .3;
    setHidden($('#sPeople'), !showPeople);
    if (showPeople) {
      const pc = peopleCount();
      peopleEls.forEach((p, i) => { if (i < Math.min(5, pc) && p.hidden) { p.hidden = false; if (!rm()) p.classList.add('in'); } });
      writeText(peopleEls[4]._label, pc > 5 ? `+${pc - 4}` : 'Add name');
    }
    const live = L.on && ['learning', 'paused', 'done'].includes(L.phase);
    let shown = 0;
    THINGS.forEach((c, i) => {
      const b = thingEls[i], on = live && (f >= c.at || L.upgrade);
      if (on) { shown++; if (b.hidden) { b.hidden = false; if (!rm()) b.classList.add('in'); } { const n = Math.max(3, sceneCount(c) * (L.upgrade ? 1 : Math.min(1, f))); setNum(b._n, n < 100 ? n : Math.round(n / 10) * 10); } }
    });
    setHidden($('#sThings'), !shown); setHidden($('#thingsEmpty'), !!shown || !L.on);
  }
  $('#q').addEventListener('keydown', e => { if (e.key === 'Enter') { const v = e.target.value.toLowerCase(); openResults(THINGS.find(c => v.includes(c.k.toLowerCase().slice(0, 4))) || THINGS[0]); } });
  $('#q').addEventListener('input', e => { if (!e.target.value && S.results) { S.results = null; renderSearch(); } });

  /* ---------------- Leaving the app: static shade ---------------- */
  $('#nPause').addEventListener('click', () => { L.userPaused = !L.userPaused; tel('notification.action', L.userPaused ? 'pause' : 'resume'); tick(true); });
  $('#nChg').addEventListener('click', () => { L.chargingOnly = !L.chargingOnly; tel('notification.action', 'charging_only'); tick(true); });
  function renderHome() {
    const on = L.on && L.finishNow && (L.phase === 'learning' || (L.phase === 'paused' && L.pause === 'user'));
    setHidden($('#nOn'), !on); setHidden($('#nOff'), on);
    if (on) {
      writeText($('#nTitle'), L.phase === 'paused' ? 'Photo understanding paused' : 'Understanding your photos');
      setNum($('#nN'), Math.floor(L.indexed / 10) * 10); setNum($('#nT'), total());
      writeText($('#nCond'), L.phase === 'paused' ? 'Resume here or from Explore.' : L.chargingOnly || firstPass() ? 'Runs only while charging.' : `Pauses below ${L.threshold}% battery.`);
      setScaleX($('#nBar'), frac());
      writeText($('#nPause'), L.userPaused ? 'Resume' : 'Pause'); writeText($('#nChg'), L.chargingOnly ? 'Also on battery' : 'Only while charging'); setHidden($('#nChg'), firstPass());
      writeText($('#homeReason'), 'Silent, low-priority foreground-service notification, posted only because you tapped Finish now. See docs/design/notifications.md.');
    } else {
      writeText($('#homeReason'), !L.on ? 'Photo understanding is off, so Gallery does nothing in the background.' : L.phase === 'done' ? 'Every photo is understood. Gallery runs nothing in the background.' : L.phase === 'paused' ? `Gallery isn't running: ${shortStatus().toLowerCase()}. No notification, no battery used.` : L.phase === 'waiting' ? `Waiting: ${shortStatus().toLowerCase()}.` : 'Gallery keeps going quietly in the background while charging or above your battery level. No notification: that appears only after Finish now.');
    }
  }
  $('#openG').addEventListener('click', () => { show('all', { push: false }); S.history = []; });

  /* ---------------- Controls ---------------- */
  function syncControls() { $$('.controls .seg').forEach(seg => $$('button', seg).forEach(b => setAttr(b, 'aria-pressed', String(b.dataset.v === String(S[seg.dataset.ctl]))))); }
  $$('.controls .seg').forEach(seg => seg.addEventListener('click', e => {
    const b = e.target.closest('button'); if (!b) return; const k = seg.dataset.ctl; S[k] = b.dataset.v; syncControls();
    if (k === 'theme' || k === 'motion') applyTheme();
    if (k === 'welcome' && S.screen === 'intro') startIntro(S.introStep);
    if (k === 'android' && S.screen === 'intro') setIntroStep(S.introStep);
    if (k === 'sd' || k === 'limCard') applyAccess();
    if (k === 'ai') { L.lineGone = false; updateAI(); }
    if (['net', 'storage', 'power'].includes(k)) { tick(true); if (S.openSheet === 'sh-learn') prepLearn(); }
  }));
  function reset() {
    Object.assign(L, L0);
    Object.assign(S, { limCard: 'invite', limNot: 0, access: 'unasked', denials: 0, chosen: [], empty: false, results: null, pendingEdition: false, placeholder: false, choreo: null });
    pending = null; closeSheet(); closeSys();
    ['#toast', '#callout', '#pill'].forEach(s => $(s).classList.remove('on'));
    $('#dock').classList.add('hidden'); flyers.forEach(f => f.classList.remove('on'));
    tiles.forEach(t => t.classList.remove('wait', 'ghost', 'dev'));
    [...peopleEls, ...thingEls].forEach(e => { e.hidden = true; e.classList.remove('in'); });
    covK = ''; syncControls();
  }
  function go(kind) {
    reset();
    if (kind === 'first') { startIntro('welcome'); return; }
    if (kind === 'reinstall') { L.faces = true; startIntro('back'); return; }
    $('#s-intro').classList.remove('on');
    S.access = 'full';
    if (kind === 'returning') Object.assign(L, { on: true, faces: true, phase: 'learning', mb: PACK_MB, indexed: 5200, readyShown: true, invited: true, finishNow: true });
    if (kind === 'upgrade') Object.assign(L, { on: true, faces: true, phase: 'learning', mb: PACK_MB, indexed: 3100, readyShown: true, invited: true, upgrade: true });
    if (kind === 'revoked') { S.access = 'revoked'; Object.assign(L, { on: true, faces: true, phase: 'done', mb: PACK_MB, indexed: FULL_TOTAL, readyShown: true, doneShown: true, invited: true, gone: true }); }
    if (kind === 'empty') { S.empty = true; L.invited = true; }
    applyAccess(); show('all', { instant: true, push: false }); S.history = [];
    $('#dock').classList.remove('hidden'); tick(true);
  }
  $$('[data-go]').forEach(b => b.addEventListener('click', () => go(b.dataset.go)));
  $$('[data-ff]').forEach(b => b.addEventListener('click', () => {
    const k = b.dataset.ff;
    if (k === 'speed') { S.speed = S.speed === 1 ? 4 : 1; setNum($('#speedV'), S.speed); return; }
    if (k === 'leave') { if (S.screen === 'home') { show('all', { push: false }); S.history = []; } else show('home'); return; }
    if (!L.on) { L.on = true; L.faces = true; }
    if (!['full', 'partial'].includes(S.access)) { S.access = 'full'; S.placeholder = false; applyAccess(); show('all', { push: false }); $('#dock').classList.remove('hidden'); }
    Object.assign(L, { mb: PACK_MB, phase: 'learning', upgrade: false, indexed: k === 'ready' ? readyAt() - 1 : total() - 1 });
    if (k === 'done') L.readyShown = true;
  }));

  /* ---------------- Boot ---------------- */
  if (params.get('embed')) document.body.classList.add('embed');
  applyTheme(); syncControls(); fit(); requestAnimationFrame(fit); new ResizeObserver(fit).observe($('#stage'));
  const start = params.get('start') || 'first';
  if (start === 'learning') { go('returning'); Object.assign(L, { indexed: S.ai === 'edition' ? 7000 : 900, readyShown: false }); tick(true); }
  else go(start);
  if (params.get('autoplay') === 'grant') setTimeout(() => { setIntroStep('access'); setTimeout(() => { S.access = 'full'; grant(); }, 1400); }, 2200);
})();
