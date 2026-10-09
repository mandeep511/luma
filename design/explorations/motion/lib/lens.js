/*
 * Lens: the motion kernel for Gallery prototypes.
 * - Analytic damped-spring solver (same parametrisation as Compose: unit mass, stiffness k, damping ratio z).
 * - Exponential decay for flings, velocity tracker (least squares over the last 100ms).
 * - One shared frame loop; a global time scale (slow motion) and a reduced-motion switch.
 * - Study toolbar: theme, reduced motion, 0.25x, haptics visualiser.
 * Classic script (works from file://). Exposes window.Lens.
 */
(function () {
  'use strict';

  // ---------- Tokens (mirror docs/design/motion.md, section 5) ----------
  const SPRINGS = {
    detent: { k: 2360, z: 1 },   // ~120ms  scrub settle, pinch level settle
    lock:   { k: 1400, z: 1 },   // ~155ms  selection lock, toggles, favourite
    focus:  { k: 900,  z: 1 },   // ~195ms  small chrome: pills, chips, bubble, dock pill
    carry:  { k: 600,  z: 1 },   // ~240ms  gesture hand-off: sheets, cancel-returns, paging
    glide:  { k: 380,  z: 1 },   // ~300ms  shared bounds, container transform, reflow
    drift:  { k: 160,  z: 1 },   // ~460ms  ambient: AI rerank, merge, develop reveal
  };
  const DIST = { breath: 0.985, lockRing: 1.18, pressScale: 0.975, dismissScaleMin: 0.7 };
  const PROJECTION_S = 0.18; // commit decisions use x + v * 0.18s

  const Lens = {
    SPRINGS, DIST, PROJECTION_S,
    timeScale: 1,
    reduced: false,
    hapticsOn: true,
    listeners: { reduced: [], theme: [] },
  };

  // ---------- Frame loop ----------
  // Lens.paused freezes physics; Lens.stepFrame() advances exactly one 120 Hz frame (8.33ms).
  // Lens.manual (tests) disables rAF entirely; drive it with Lens.advance(ms).
  const active = new Set();
  let last = 0, rafId = 0;
  Lens.frame = 0;
  function tickAll(dt, now) {
    Lens.frame++;
    for (const a of Array.from(active)) {
      if (a.tick(dt, now) === false) active.delete(a);
    }
  }
  function loop(now) {
    rafId = 0;
    if (Lens.paused || Lens.manual) { last = 0; return; }
    const dtReal = last ? Math.min((now - last) / 1000, 0.064) : 1 / 120;
    last = now;
    tickAll(dtReal * Lens.timeScale, now);
    if (active.size) rafId = requestAnimationFrame(loop);
    else last = 0;
  }
  function kick() { if (!rafId && !Lens.paused && !Lens.manual) rafId = requestAnimationFrame(loop); }
  function run(a) { active.add(a); kick(); }
  Lens.stepFrame = () => tickAll(1 / 120, performance.now());
  Lens.advance = (ms) => { const n = Math.round(ms / (1000 / 120)); for (let i = 0; i < n; i++) tickAll(1 / 120, performance.now()); };
  Lens.setPaused = (p) => { Lens.paused = p; if (!p) kick(); };
  Lens.run = run;
  Lens.stop = (a) => active.delete(a);
  /** Run fn(dt, now) every frame until it returns false. */
  Lens.ticker = (fn) => { const a = { tick: fn }; run(a); return a; };

  // ---------- Spring ----------
  class Spring {
    constructor(value = 0, role = 'glide', onUpdate = null) {
      this.x = value; this.target = value; this.v = 0;
      this.setRole(role);
      this.onUpdate = onUpdate; this.onRest = null;
      this.precision = 0.001; this.running = false;
    }
    setRole(role) {
      const r = typeof role === 'string' ? SPRINGS[role] : role;
      this.k = r.k; this.z = r.z; return this;
    }
    /** Retarget from the current value and velocity. Never restarts from zero. */
    to(target, opts = {}) {
      if (opts.role) this.setRole(opts.role);
      if (opts.velocity !== undefined) this.v = opts.velocity;
      // rest precision scales with the distance travelled (0.05% of it), never finer than 0.0005
      this.precision = opts.precision || this.fixedPrecision || Math.max(0.0005, Math.abs(target - this.x) * 0.0005, this.precision > 0.0005 ? 0 : 0);
      this.target = target;
      this.onRest = opts.onRest || null;
      if (Lens.reduced && !opts.keepInReduced) { this.set(target); this._rest(); return this; }
      if (!this.running) { this.running = true; run(this); }
      return this;
    }
    set(x) { this.x = x; this.target = x; this.v = 0; this.running = false; Lens.stop(this); this.onUpdate && this.onUpdate(x, 0); return this; }
    /** Catch: a finger landed on a moving object. Hold it where it is. */
    catch() { this.target = this.x; this.v = 0; this.running = false; Lens.stop(this); return this.x; }
    _rest() { const cb = this.onRest; this.onRest = null; cb && cb(this.x); }
    tick(dt) {
      const w = Math.sqrt(this.k), z = this.z;
      let d = this.x - this.target, v = this.v, nd, nv;
      if (Math.abs(z - 1) < 1e-3) {
        const e = Math.exp(-w * dt);
        nd = (d + (v + w * d) * dt) * e;
        nv = (v - w * (v + w * d) * dt) * e;
      } else {
        const wd = w * Math.sqrt(1 - z * z), e = Math.exp(-z * w * dt);
        const c = Math.cos(wd * dt), s = Math.sin(wd * dt);
        nd = e * (d * c + ((v + z * w * d) / wd) * s);
        nv = e * (v * c - ((w * w * d + z * w * v) / wd) * s);
      }
      this.x = this.target + nd; this.v = nv;
      const done = Math.abs(nd) < this.precision && Math.abs(nv) < this.precision * 10;
      if (done) { this.x = this.target; this.v = 0; }
      this.onUpdate && this.onUpdate(this.x, this.v);
      if (done) { this.running = false; this._rest(); return false; }
      return true;
    }
  }
  Lens.Spring = Spring;
  Lens.spring = (v, role, cb) => new Spring(v, role, cb);
  /** Settle time (to 2%) of a critically damped spring, in ms. */
  Lens.settleMs = (k) => Math.round(5.83 / Math.sqrt(k) * 1000);

  // ---------- Decay (fling) ----------
  /** Exponential decay: x(t) = x0 + v0*tau*(1 - e^(-t/tau)). tau 0.35s. */
  Lens.decay = function (x0, v0, onUpdate, onRest, tau = 0.35) {
    let x = x0, v = v0;
    const a = Lens.ticker((dt) => {
      const e = Math.exp(-dt / tau);
      x += v * tau * (1 - e); v *= e;
      const stop = onUpdate(x, v) === false || Math.abs(v) < 8;
      if (stop) { onRest && onRest(x, v); return false; }
      return true;
    });
    return { cancel: () => Lens.stop(a), get v() { return v; } };
  };
  Lens.project = (x, v) => x + v * PROJECTION_S;

  // ---------- Velocity tracker ----------
  class VelocityTracker {
    constructor() { this.s = []; }
    reset() { this.s.length = 0; }
    add(x, y, t = performance.now()) {
      this.s.push({ x, y, t });
      while (this.s.length > 2 && t - this.s[0].t > 100) this.s.shift();
    }
    /** px/s, least-squares slope over the window (robust to jittery last samples). */
    get() {
      const s = this.s; if (s.length < 2) return { x: 0, y: 0 };
      const t0 = s[s.length - 1].t;
      if (t0 - s[s.length - 2].t > 60) return { x: 0, y: 0 }; // finger stopped before lifting
      let n = 0, st = 0, sx = 0, sy = 0, stt = 0, stx = 0, sty = 0;
      for (const p of s) { const t = (p.t - t0) / 1000; n++; st += t; sx += p.x; sy += p.y; stt += t * t; stx += t * p.x; sty += t * p.y; }
      const den = n * stt - st * st; if (Math.abs(den) < 1e-9) return { x: 0, y: 0 };
      return { x: (n * stx - st * sx) / den, y: (n * sty - st * sy) / den };
    }
  }
  Lens.VelocityTracker = VelocityTracker;

  // ---------- Math helpers ----------
  Lens.lerp = (a, b, t) => a + (b - a) * t;
  Lens.clamp = (x, a, b) => Math.max(a, Math.min(b, x));
  Lens.smoothstep = (a, b, x) => { const t = Lens.clamp((x - a) / (b - a), 0, 1); return t * t * (3 - 2 * t); };
  Lens.lerpRect = (a, b, t) => ({ x: Lens.lerp(a.x, b.x, t), y: Lens.lerp(a.y, b.y, t), w: Lens.lerp(a.w, b.w, t), h: Lens.lerp(a.h, b.h, t) });
  /** Viscous edge: resistance past a limit. Returns displayed overshoot for raw overshoot d. */
  Lens.viscous = (d, L = 64) => (d * L) / (Math.abs(d) + L);
  /**
   * The de-clicked detent warp g(x) = x(1 - x^2)^2 on |x| < 1.
   * Gain f'(y) = 1 - s*D*(1 - x^2)(1 - 5x^2): minimum (1 - sD) at the boundary,
   * peak (1 + 0.8sD) at |x| = 0.77 to catch up, exactly 1 at the window edges. Monotonic for D < 1.
   */
  Lens.warp = (y, b, w, depth, s) => {
    const x = (y - b) / w; if (Math.abs(x) >= 1 || s <= 0) return y;
    const q = 1 - x * x; return y - s * depth * w * x * q * q;
  };
  Lens.warpGain = (x, depth, s) => (Math.abs(x) >= 1 ? 1 : 1 - s * depth * (1 - x * x) * (1 - 5 * x * x));

  // ---------- Haptics (visualised; vibrates on devices that support it) ----------
  const hapLastAny = { t: 0 };
  const hapLast = {};
  const VIB = { CLOCK_TICK: 4, SEGMENT_FREQUENT_TICK: 3, SEGMENT_TICK: 6, GESTURE_THRESHOLD_ACTIVATE: 8, GESTURE_THRESHOLD_DEACTIVATE: 5, LONG_PRESS: 14, TOGGLE_ON: 6, TOGGLE_OFF: 4, CONFIRM: 10, REJECT: [8, 40, 8], DRAG_START: 8 };
  /**
   * haptic(constant, {minGap}) -> boolean fired. Ticks are dropped within 50ms of any other
   * haptic and within minGap (default 80ms) of the same tick. Commits (CONFIRM, LONG_PRESS...) always fire.
   */
  Lens.haptic = function (constant, opts = {}) {
    const now = performance.now();
    const minGap = opts.minGap ?? (/TICK/.test(constant) ? 80 : 0);
    const isTick = /TICK/.test(constant);
    if (isTick && now - hapLastAny.t < 50 && !opts.force) return false; // ticks yield to anything that just fired
    if (minGap && now - (hapLast[constant] || 0) < minGap) return false;
    hapLast[constant] = now; hapLastAny.t = now;
    if (Lens.hapticsOn && navigator.vibrate && !opts.silent) { try { navigator.vibrate(VIB[constant] || 5); } catch (e) {} }
    const dot = document.querySelector('.lens-haptic .dot'), lab = document.querySelector('.lens-haptic .lab');
    if (dot) {
      const d = 260 / Lens.timeScale;
      dot.firstChild.animate([{ opacity: 1 }, { opacity: 0 }], { duration: d * 1.6, easing: 'ease-out' });
      if (!Lens.reduced) dot.lastChild.animate([{ transform: 'scale(1)', opacity: 0.6 }, { transform: 'scale(2.6)', opacity: 0 }], { duration: d, easing: 'ease-out' });
    }
    if (lab) lab.textContent = (Lens.hapticsOn ? '' : '(muted) ') + constant + (opts.why ? ', ' + opts.why : '');
    // fixed slots, shifted in place: no container rebuild, no layout shift
    const log = document.querySelector('.haplog');
    if (log) {
      if (!log._slots) { log._slots = []; for (let i = 0; i < 6; i++) { const r = document.createElement('div'); r.innerHTML = '<b></b> <span></span>'; log.appendChild(r); log._slots.push(r); } }
      const sl = log._slots;
      for (let i = sl.length - 1; i > 0; i--) { sl[i].firstChild.textContent = sl[i - 1].firstChild.textContent; sl[i].lastChild.textContent = sl[i - 1].lastChild.textContent; }
      sl[0].firstChild.textContent = constant; sl[0].lastChild.textContent = opts.why || '';
    }
    return true;
  };

  // ---------- Compositor-only shared-element drawing ----------
  /**
   * Draw a snapshot {clip, img, r} using transform only (no layout, no clip-path):
   * the clip element has a fixed base size (set once per photo with setBase) and is scaled
   * non-uniformly to the clip rect; the image inside is counter-scaled so the photo never
   * distorts. The only per-frame non-transform write is the corner radius, a paint-only value on
   * one small layer (Compose: graphicsLayer { shape; clip = true }, read in the draw phase).
   */
  Lens.paintSnap = function (clipEl, img, S) {
    const c = S.clip, sx = c.w / clipEl._w, sy = c.h / clipEl._h;
    clipEl.style.transform = `translate(${c.x}px, ${c.y}px) scale(${sx}, ${sy})`;
    const ix = (S.img.x - c.x) / sx, iy = (S.img.y - c.y) / sy;
    img.style.transform = `translate(${ix}px, ${iy}px) scale(${S.img.w / img._w / sx}, ${S.img.h / img._h / sy})`;
    const rr = `${(S.r / sx).toFixed(2)}px / ${(S.r / sy).toFixed(2)}px`;
    if (clipEl._r !== rr) { clipEl.style.borderRadius = rr; clipEl._r = rr; }
  };
  /** Set the layout size of an element once (per photo), never per frame. */
  Lens.setBase = function (el, w, h) { el._w = w; el._h = h; el.style.width = w + 'px'; el.style.height = h + 'px'; };

  /** Throttle text updates to about 4 Hz. Returns fn(el, text). */
  Lens.textThrottle = function (hz = 4) {
    const last = new WeakMap();
    return (el, text) => {
      const now = performance.now(), t = last.get(el) || 0;
      if (now - t < 1000 / hz && el.textContent !== '') return;
      if (el.textContent !== text) el.textContent = text;
      last.set(el, now);
    };
  };
  /** Build a readout once: rows [[key, label]]; returns {set(key, text)} updating only that dd. */
  Lens.readout = function (dl, rows, hz = 4) {
    const cells = {}, th = Lens.textThrottle(hz);
    rows.forEach(([k, label]) => { const dt = document.createElement('dt'), dd = document.createElement('dd'); dt.textContent = label; dd.textContent = '-'; dl.append(dt, dd); cells[k] = dd; });
    return { set: (k, text, now) => (now ? (cells[k].textContent = text) : th(cells[k], text)) };
  };

  // ---------- Phone fit & local coordinates ----------
  Lens.fitPhone = function (phone) {
    const wrap = phone.parentElement;
    function fit() {
      const avail = Math.min(window.innerHeight - 110, 915);
      const s = Math.min(1, avail / 915, (window.innerWidth - 32) / 412);
      phone.style.transform = s < 1 ? `scale(${s})` : '';
      wrap.style.width = 412 * s + 'px'; wrap.style.height = 915 * s + 'px';
      phone._scale = s;
    }
    fit(); window.addEventListener('resize', fit);
  };
  Lens.capture = (el, e) => { try { el.setPointerCapture(e.pointerId); } catch (_) {} };
  /** Pointer position in unscaled phone px. */
  Lens.local = function (e, phone) {
    const r = phone.getBoundingClientRect(), s = phone._scale || 1;
    return { x: (e.clientX - r.left) / s, y: (e.clientY - r.top) / s };
  };

  // ---------- Toolbar ----------
  Lens.mountBar = function (title) {
    const bar = document.createElement('header');
    bar.className = 'lens-bar';
    bar.innerHTML = `
      <a class="home" href="index.html">Gallery motion</a>
      <span class="title">${title}</span>
      <span class="spacer"></span>
      <button class="lens-toggle" data-k="dark" aria-pressed="false">Dark</button>
      <button class="lens-toggle" data-k="reduced" aria-pressed="false">Reduced motion</button>
      <button class="lens-toggle" data-k="slow" aria-pressed="false" title="Physics runs at a quarter speed. Release velocities are kept as measured, so you see exactly the 1x motion, slowed.">Slow 0.25x</button>
      <button class="lens-toggle" data-k="paused" aria-pressed="false" title="Freeze physics. Press . (full stop) or Next frame to advance one 120 Hz frame.">Pause</button>
      <button class="lens-toggle" data-step="1" title="Advance one 8.33ms frame">Next frame</button>
      <button class="lens-toggle" data-k="haptics" aria-pressed="true">Haptics</button>
      <span class="lens-haptic" aria-live="off"><span class="dot"><i class="core"></i><i class="pulse"></i></span><span class="lab">No haptic yet</span></span>`;
    document.body.prepend(bar);
    const q = new URLSearchParams(location.search);
    const state = {
      dark: q.has('dark') ? q.get('dark') === '1' : localStorage.getItem('lens.dark') === '1',
      reduced: localStorage.getItem('lens.reduced') !== null ? localStorage.getItem('lens.reduced') === '1' : matchMedia('(prefers-reduced-motion: reduce)').matches,
      slow: localStorage.getItem('lens.slow') === '1',
      haptics: localStorage.getItem('lens.haptics') !== '0',
      paused: false,
    };
    function apply() {
      document.documentElement.classList.toggle('dark', state.dark);
      Lens.reduced = state.reduced; Lens.timeScale = state.slow ? 0.25 : 1; Lens.hapticsOn = state.haptics;
      Lens.setPaused(state.paused);
      bar.querySelector('[data-step]').style.display = state.paused ? '' : 'none';
      document.documentElement.style.setProperty('--slow', state.slow ? 4 : 1);
      document.documentElement.classList.toggle('reduced', state.reduced);
      bar.querySelectorAll('.lens-toggle').forEach((b) => b.setAttribute('aria-pressed', String(!!state[b.dataset.k])));
    }
    bar.addEventListener('click', (e) => {
      const b = e.target.closest('.lens-toggle'); if (!b) return;
      if (b.dataset.step) { Lens.stepFrame(); return; }
      const k = b.dataset.k; state[k] = !state[k];
      if (k !== 'paused') localStorage.setItem('lens.' + k, state[k] ? '1' : '0');
      apply();
      if (k === 'reduced') Lens.listeners.reduced.forEach((f) => f(state.reduced));
      if (k === 'dark') Lens.listeners.theme.forEach((f) => f(state.dark));
    });
    apply();
    addEventListener('keydown', (e) => {
      if (e.target.closest && e.target.closest('input, textarea')) return;
      if (e.key === '.') { if (!state.paused) { state.paused = true; apply(); } Lens.stepFrame(); }
      if (e.key === 'p' || e.key === 'P') { state.paused = !state.paused; apply(); }
    });
  };
  Lens.onReduced = (f) => Lens.listeners.reduced.push(f);

  // ---------- Photo placeholders: abstract, deterministic, warm ----------
  /** mulberry32: small, fast, well-distributed for neighbouring seeds. */
  function rng(seed) {
    let a = (seed * 0x9E3779B1) >>> 0;
    return () => { a = (a + 0x6D2B79F5) >>> 0; let t = a; t = Math.imul(t ^ (t >>> 15), t | 1); t ^= t + Math.imul(t ^ (t >>> 7), t | 61); return ((t ^ (t >>> 14)) >>> 0) / 4294967296; };
  }
  Lens.rng = rng;
  const SCENES = [
    (r) => { // sunset over sea
      const sx = 20 + r() * 60, hz = 50 + r() * 14;
      return `radial-gradient(circle at ${sx}% ${hz - 8}%, #FFF1C9 0 3%, rgba(255,214,150,.9) 5%, rgba(255,190,130,0) 26%),
        linear-gradient(180deg, #E99F7C 0%, #F3C79A ${hz - 2}%, #C88B6E ${hz}%, #8E6E68 ${hz + 18}%, #D7B08C 100%)`;
    },
    (r) => { // palms at dusk
      const hz = 58 + r() * 10;
      return `radial-gradient(ellipse 30% 22% at ${10 + r() * 30}% ${hz - 30}%, #2F2A25 0 40%, rgba(47,42,37,0) 72%),
        radial-gradient(ellipse 24% 18% at ${60 + r() * 30}% ${hz - 34}%, #3A3129 0 40%, rgba(58,49,41,0) 72%),
        linear-gradient(180deg, #F0B98F 0%, #F6D7AE ${hz}%, #B9906F ${hz + 1}%, #E2C4A0 100%)`;
    },
    (r) => { // forest light
      return `radial-gradient(circle at ${30 + r() * 40}% 20%, rgba(232,226,160,.85) 0 8%, rgba(232,226,160,0) 38%),
        linear-gradient(160deg, #4A5A3E 0%, #6E7F54 45%, #2F3A2A 100%)`;
    },
    (r) => { // city night
      const a = 20 + r() * 60, b = 20 + r() * 60;
      return `radial-gradient(circle at ${a}% 62%, #F5BE77 0 2%, rgba(245,190,119,0) 9%),
        radial-gradient(circle at ${b}% 70%, #E9907A 0 2%, rgba(233,144,122,0) 8%),
        radial-gradient(circle at ${(a + b) / 2}% 55%, #F2D59B 0 1.5%, rgba(242,213,155,0) 7%),
        linear-gradient(180deg, #1F2232 0%, #3A3550 60%, #26222C 100%)`;
    },
    (r) => { // warm interior, lamp
      return `radial-gradient(circle at ${25 + r() * 50}% ${25 + r() * 30}%, #FFE2AE 0 6%, rgba(255,214,150,.4) 18%, rgba(255,214,150,0) 46%),
        linear-gradient(180deg, #7A4E36 0%, #A86F4C 55%, #4E3426 100%)`;
    },
    (r) => { // snow and pines
      const g = 62 + r() * 12;
      return `linear-gradient(180deg, rgba(0,0,0,0) ${g - 14}%, #4F5B52 ${g - 13}%, #4F5B52 ${g - 2}%, rgba(0,0,0,0) ${g - 1}%),
        linear-gradient(180deg, #CBD5DD 0%, #EEF0EE ${g}%, #F7F6F2 100%)`;
    },
    (r) => { // desert dunes
      const d = 48 + r() * 12;
      return `radial-gradient(ellipse 90% 40% at ${20 + r() * 40}% ${d + 30}%, #B9774A 0 50%, rgba(185,119,74,0) 52%),
        linear-gradient(180deg, #F2D2A6 0%, #E8B988 ${d}%, #D59A66 ${d + 1}%, #C98552 100%)`;
    },
    (r) => { // overcast coast
      const hz = 46 + r() * 10;
      return `linear-gradient(180deg, #C6CBCB 0%, #E2E0D8 ${hz}%, #8D989A ${hz + 1}%, #6C7A7E ${hz + 20}%, #CDBEA6 ${hz + 21}%, #D9CBB2 100%)`;
    },
    (r) => { // portrait bokeh: warm light balls behind a soft figure
      return `radial-gradient(ellipse 26% 30% at 50% 44%, #A9785E 0 55%, rgba(169,120,94,0) 70%),
        radial-gradient(ellipse 46% 34% at 50% 100%, #F3EEE6 0 60%, rgba(243,238,230,0) 72%),
        radial-gradient(circle at ${15 + r() * 20}% 25%, rgba(255,210,140,.8) 0 5%, rgba(255,210,140,0) 12%),
        radial-gradient(circle at ${70 + r() * 20}% 20%, rgba(255,200,130,.7) 0 6%, rgba(255,200,130,0) 14%),
        linear-gradient(180deg, #E8A87F 0%, #F1C9A0 60%, #CFA27F 100%)`;
    },
  ];
  /** CSS background for photo id. Deterministic. */
  Lens.photo = function (id, sceneHint) {
    const r = rng(id + 7);
    const pick = Math.floor(r() * SCENES.length);
    const scene = sceneHint ?? Lens.sceneOf[id] ?? pick;
    return SCENES[scene % SCENES.length](r);
  };
  /** Natural aspect for photo id (w/h). */
  Lens.aspect = function (id) {
    const r = rng(id * 13 + 3)();
    return r < 0.45 ? 3 / 4 : r < 0.75 ? 4 / 3 : r < 0.88 ? 9 / 16 : r < 0.95 ? 1 : 16 / 9;
  };

  // ---------- A believable library ----------
  const MONTHS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];
  Lens.MONTHS = MONTHS;
  Lens.sceneOf = {};
  const TRIPS = { '2026-7': 'Goa', '2025-11': 'Udaipur', '2025-4': 'Lisbon', '2024-9': 'Kyoto', '2024-1': 'Shimla', '2023-6': 'Copenhagen', '2022-12': 'Jaipur', '2021-10': 'Coorg', '2019-5': 'Pondicherry', '2018-8': 'Leh' };
  /**
   * Build days from Oct 2026 back to Jan 2016, newest first. Each day: {y, m, d, place, items:[ids]}.
   * scale: 1 is about 9k photos. Seeded, so every demo shows the same library.
   */
  Lens.library = function (scale = 1, fromYear = 2016) {
    const r = rng(42), days = []; let id = 1;
    for (let y = 2026; y >= fromYear; y--) {
      for (let m = 11; m >= 0; m--) {
        if (y === 2026 && m > 9) continue;
        const trip = TRIPS[`${y}-${m}`];
        const lastDay = y === 2026 && m === 9 ? 9 : new Date(y, m + 1, 0).getDate();
        for (let d = lastDay; d >= 1; d--) {
          const tripDay = trip && d >= 18 && d <= 26;
          const p = tripDay ? 0.95 : 0.22 + (y - 2016) * 0.02;
          if (r() > p) continue;
          const n = Math.max(1, Math.round((tripDay ? 14 + r() * 22 : 1 + r() * 7) * scale));
          // a day has a look: most of its photos share a scene, a few don't
          const dayScene = Math.floor(r() * 9);
          const items = []; for (let i = 0; i < n; i++) { Lens.sceneOf[id] = r() < 0.65 ? dayScene : Math.floor(r() * 9); items.push(id++); }
          days.push({ y, m, d, place: tripDay ? trip : (r() < 0.12 ? 'Pune' : ''), items });
        }
      }
    }
    return days;
  };
  Lens.fmtDay = (day) => `${day.d} ${MONTHS[day.m]} ${day.y}`;

  // ---------- Icons ----------
  const P = {
    back: '<path d="M19 12H5M11 6l-6 6 6 6"/>',
    more: '<circle cx="12" cy="5" r="1.2" fill="currentColor"/><circle cx="12" cy="12" r="1.2" fill="currentColor"/><circle cx="12" cy="19" r="1.2" fill="currentColor"/>',
    share: '<circle cx="18" cy="5" r="2.5"/><circle cx="6" cy="12" r="2.5"/><circle cx="18" cy="19" r="2.5"/><path d="M8.2 10.8l7.6-4.4M8.2 13.2l7.6 4.4"/>',
    edit: '<path d="M4 7h10M18 7h2M4 17h4M12 17h8"/><circle cx="16" cy="7" r="2"/><circle cx="10" cy="17" r="2"/>',
    heart: '<path d="M12 20s-7-4.4-7-10a4 4 0 0 1 7-2.6A4 4 0 0 1 19 10c0 5.6-7 10-7 10z"/>',
    trash: '<path d="M5 7h14M10 7V5h4v2M7 7l1 13h8l1-13"/>',
    close: '<path d="M6 6l12 12M18 6L6 18"/>',
    grid: '<rect x="4" y="4" width="6.5" height="6.5" rx="1.5"/><rect x="13.5" y="4" width="6.5" height="6.5" rx="1.5"/><rect x="4" y="13.5" width="6.5" height="6.5" rx="1.5"/><rect x="13.5" y="13.5" width="6.5" height="6.5" rx="1.5"/>',
    image: '<rect x="4" y="5" width="16" height="14" rx="2"/><path d="M4 16l5-5 4 4 2-2 5 5"/>',
    folder: '<path d="M3.5 7.5a2 2 0 0 1 2-2h4l2 2h7a2 2 0 0 1 2 2v7a2 2 0 0 1-2 2h-13a2 2 0 0 1-2-2z"/>',
    explore: '<circle cx="12" cy="12" r="8"/><path d="M15 9l-2 4-4 2 2-4z"/>',
    search: '<circle cx="11" cy="11" r="6"/><path d="M20 20l-4.5-4.5"/>',
    plus: '<path d="M12 5v14M5 12h14"/>',
    check: '<path d="M6 12.5l4 4 8-9"/>',
    folderMove: '<path d="M3.5 7.5a2 2 0 0 1 2-2h4l2 2h7a2 2 0 0 1 2 2v7a2 2 0 0 1-2 2h-13a2 2 0 0 1-2-2z"/><path d="M10 13h5M13 11l2 2-2 2"/>',
    people: '<circle cx="9" cy="9" r="3"/><circle cx="16.5" cy="10" r="2.4"/><path d="M3.5 19a5.5 5.5 0 0 1 11 0M14 15.4a4.5 4.5 0 0 1 6.5 3.6"/>',
    hanger: '<path d="M12 8a2 2 0 1 1 2-2c0 1.2-2 1.6-2 3l8.5 6a1.5 1.5 0 0 1-.9 2.7H4.4a1.5 1.5 0 0 1-.9-2.7L12 9"/>',
    doc: '<path d="M7 3.5h7l4 4V20a.5.5 0 0 1-.5.5h-10A.5.5 0 0 1 7 20z"/><path d="M14 3.5V8h4M9.5 12h5M9.5 15.5h5"/>',
    tag: '<path d="M4 12.5V5a1 1 0 0 1 1-1h7.5L20 11.5 12.5 19z"/><circle cx="8.5" cy="8.5" r="1.3"/>',
  };
  /** Four-point sparkle: the AI mark, drawn as four petals so each ray can animate. */
  Lens.SPARKLE = '<g class="spk"><path class="ray r1" transform="rotate(0 12 12)" d="M12 12 L9.7 9.7 C11 8.6 11.8 6.4 12 2.6 C12.2 6.4 13 8.6 14.3 9.7 Z"/><path class="ray r2" transform="rotate(90 12 12)" d="M12 12 L9.7 9.7 C11 8.6 11.8 6.4 12 2.6 C12.2 6.4 13 8.6 14.3 9.7 Z"/><path class="ray r3" transform="rotate(180 12 12)" d="M12 12 L9.7 9.7 C11 8.6 11.8 6.4 12 2.6 C12.2 6.4 13 8.6 14.3 9.7 Z"/><path class="ray r4" transform="rotate(270 12 12)" d="M12 12 L9.7 9.7 C11 8.6 11.8 6.4 12 2.6 C12.2 6.4 13 8.6 14.3 9.7 Z"/><circle cx="12" cy="12" r="2.4"/></g>';
  Lens.icon = (name, cls = 'ic') => `<svg class="${cls}" viewBox="0 0 24 24" aria-hidden="true">${P[name] || ''}</svg>`;
  Lens.sparkle = (cls = 'ic sparkle') => `<svg class="${cls}" viewBox="0 0 24 24" aria-hidden="true" style="fill:var(--accent);stroke:none">${Lens.SPARKLE}</svg>`;

  Lens.statusBar = () => `<div class="status"><span>9:30</span><span class="glyphs"><i></i><i></i></span></div><div class="gesture-bar"></div>`;

  window.Lens = Lens;
})();
