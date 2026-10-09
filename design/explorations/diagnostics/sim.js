/* Synthetic engine for the Diagnostics prototype. Everything here is fake data shaped like the real
   metric catalog (docs/architecture/telemetry.md). Metric names appear in comments. */
(function () {
  const G = (window.G = window.G || {});
  function mulberry32(a) { return function () { a |= 0; a = (a + 0x6d2b79f5) | 0; let t = Math.imul(a ^ (a >>> 15), 1 | a); t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t; return ((t ^ (t >>> 14)) >>> 0) / 4294967296; }; }
  const rnd = mulberry32(20261009);
  const randn = () => { let u = 0, v = 0; while (!u) u = rnd(); while (!v) v = rnd(); return Math.sqrt(-2 * Math.log(u)) * Math.cos(2 * Math.PI * v); };
  G.rnd = rnd; G.randn = randn; G.seeded = mulberry32;
  const erf = (x) => { const s = Math.sign(x); x = Math.abs(x); const t = 1 / (1 + 0.3275911 * x); const y = 1 - (((((1.061405429 * t - 1.453152027) * t) + 1.421413741) * t - 0.284496736) * t + 0.254829592) * t * Math.exp(-x * x); return s * y; };
  const cdfLn = (x, med, sg) => (x <= 0 ? 0 : 0.5 * (1 + erf(Math.log(x / med) / (sg * Math.SQRT2))));

  /* ---------- enums (match telemetry.md) ---------- */
  G.SCREENS = ['All', 'Date scrub', 'Folders', 'Explore', 'Search', 'People', 'Viewer', 'Editor', 'Wardrobe', 'Sources', 'Other'];
  G.MODES = ['Scroll', 'Fling', 'Scrub', 'Pinch', 'Drag'];
  G.CLASSES = [
    { id: 'C0', name: 'Interactive' }, { id: 'C1', name: 'Visible' }, { id: 'C2', name: 'Speculative' },
    { id: 'C3', name: 'Bulk' }, { id: 'C4', name: 'Opportunistic' },
  ];
  G.LANES = ['gpu', 'npu', 'cpu-big', 'cpu-little', 'decode', 'net'];

  /* ---------- frame histograms: log-linear, 8 sub-buckets per octave, 2 ms .. 64 ms (40 buckets) ---------- */
  const NB = 40, LO = 2;
  G.HIST = { NB, LO, edge: (i) => LO * Math.pow(2, i / 8) };
  G.bucketOf = (ms) => Math.max(0, Math.min(NB - 1, Math.floor(8 * Math.log2(ms / LO))));
  // [median ms at 120 Hz, tail probability, tail median multiplier]
  const SCREEN_P = {
    'All': [4.5, 0.0025, 2.4], 'Date scrub': [4.9, 0.003, 2.4], 'Folders': [4.4, 0.0015, 2.2], 'Explore': [4.8, 0.003, 2.3],
    'Search': [4.7, 0.0025, 2.2], 'People': [4.9, 0.0035, 2.3], 'Viewer': [4.2, 0.0018, 2.4], 'Editor': [5.3, 0.007, 2.5],
    'Wardrobe': [5.6, 0.012, 2.5], 'Sources': [4.0, 0.001, 2.0], 'Other': [4.3, 0.002, 2.1],
  };
  G.SCREEN_P = SCREEN_P;
  const MODE_M = { Scroll: 1, Fling: 1.02, Scrub: 1.06, Pinch: 1.12, Drag: 1.07 };
  const SIG = 0.2;
  const MODE_N = { Scroll: 61200, Fling: 34800, Scrub: 12700, Pinch: 5300, Drag: 8900 };
  G.acc = {};
  G.SCREENS.forEach((s) => {
    G.acc[s] = {};
    G.MODES.forEach((m) => {
      const [med0, tail, tm] = SCREEN_P[s], med = med0 * MODE_M[m];
      let n = MODE_N[m] * (s === 'All' ? 1 : s === 'Date scrub' ? 0.5 : s === 'Viewer' ? 0.45 : 0.22);
      if (m === 'Scrub' && s !== 'Date scrub' && s !== 'All') n *= 0.1;
      const a = new Float64Array(NB);
      for (let i = 0; i < NB; i++) {
        const lo = G.HIST.edge(i), hi = G.HIST.edge(i + 1);
        const body = cdfLn(hi, med, SIG) - cdfLn(lo, med, SIG), tl = cdfLn(hi, med * tm, 0.4) - cdfLn(lo, med * tm, 0.4);
        a[i] = n * ((1 - tail) * body + tail * tl) * (0.94 + 0.12 * rnd());
      }
      G.acc[s][m] = a;
    });
  });
  G.pctl = (counts, q) => {
    let tot = 0; counts.forEach((c) => (tot += c));
    let run = 0;
    for (let i = 0; i < counts.length; i++) { run += counts[i]; if (run >= q * tot) return Math.sqrt(G.HIST.edge(i) * G.HIST.edge(i + 1)); }
    return G.HIST.edge(counts.length);
  };
  G.sumHist = (screen, modes) => { const out = new Float64Array(NB); (modes || G.MODES).forEach((m) => G.acc[screen][m].forEach((c, i) => (out[i] += c))); return out; };
  G.frameStats = (screen, modes, deadline) => {
    const h = G.sumHist(screen, modes); let tot = 0, missed = 0;
    h.forEach((c, i) => {
      tot += c; const lo = G.HIST.edge(i), hi = G.HIST.edge(i + 1);
      if (lo >= deadline) missed += c; else if (hi > deadline) missed += (c * (hi - deadline)) / (hi - lo);
    });
    const ov = (q) => Math.max(0, G.pctl(h, q) - deadline);
    return { hist: h, total: tot, missedPct: (100 * missed) / tot, p50: G.pctl(h, 0.5), p95: G.pctl(h, 0.95), p99: G.pctl(h, 0.99), o50: ov(0.5), o95: ov(0.95), o99: ov(0.99) };
  };

  /* ---------- live state ---------- */
  const S = (G.S = {
    t: 0, refreshHz: 120, deadline: 1000 / 120,
    mode: 'Idle', screen: 'All', gov: 'Still', Q: 30, duty: 0.8,
    thermal: 0.41, thermalTarget: 0.41, battery: 78, charging: false, powerSave: false,
    frames: [], modeLog: [], quanta: [], preempts: [], seq: 0, jobSeq: 41800,
    queue: { C0: 0, C1: 12, C2: 3, C3: 41233, C4: 0 },
    mem: { ui: { rss: 214, java: 61, native: 74, pss: 188 }, ml: { rss: 668, native: 603, java: 17 }, avail: 3120, budget: 700 },
    spec: { hit: 412, waste: 71 }, blame: { gpu: 0, npu: 2, 'cpu-big': 1, 'cpu-little': 0, decode: 0 },
    thermalHist: [], scenario: null, scnUntil: 0, searchAt: -99,
    index: { embed: [38214, 52806], faces: [9120, 52806], ocr: [21877, 52806], rate: 187 },
    res: [
      { slot: 'gemma-tv', role: 'Embeddings', state: 5, mb: 431, lane: 'npu' },
      { slot: 'text-enc', role: 'Query text', state: 2, mb: 96, lane: 'cpu-big' },
      { slot: 'yolo-det', role: 'Detector', state: 3, mb: 18, lane: 'npu' },
      { slot: 'face-emb', role: 'Face embeddings', state: 2, mb: 24, lane: 'cpu-little' },
      { slot: 'edge-sam', role: 'Segmentation', state: 2, mb: 31, lane: 'gpu' },
      { slot: 'ocr-lite', role: 'Text in photos', state: 1, mb: 12, lane: 'cpu-little' },
    ],
    recent: [], tiers: { memory: 0.684, disk: 0.231, provider: 0.058, decode: 0.027 },
  });
  G.RES_LABEL = ['Absent', 'On disk', 'Mapped', 'Prepared', 'On accelerator', 'Hot'];

  /* Interaction script: a plausible session, 14.9 s loop. Scenario buttons override. */
  const SCRIPT = [['Idle', 2.6], ['Scroll', 2.2], ['Fling', 1.6], ['Idle', 2.4], ['Scrub', 1.8], ['Idle', 2.2], ['Pinch', 0.9], ['Idle', 1.3]];
  const CYCLE = SCRIPT.reduce((a, b) => a + b[1], 0);
  function scriptMode(sec) { let x = sec % CYCLE; for (const [m, d] of SCRIPT) { if (x < d) return m; x -= d; } return 'Idle'; }

  G.scenario = (name) => {
    const now = S.t / 1000;
    if (S.scenario === name) { S.scnUntil = now; return; }
    S.scenario = name; S.scnUntil = now + (name === 'thermal' ? 75 : name === 'squeeze' ? 40 : name === 'search' ? 9 : 14);
    if (name === 'search') S.searchAt = now;
    if (name === 'squeeze') S.mem.avail = 1380;
    if (name === 'thermal') S.thermalTarget = 0.93;
  };

  const ACCEL = { gpu: 'GPU, frame-gap slot', npu: 'NPU', 'cpu-big': 'CPU big, 2 threads', 'cpu-little': 'CPU little, nice +10', decode: 'ImageDecoder', net: 'Net lane' };
  G.accelName = (l) => ACCEL[l];
  const laneFree = {}; G.LANES.forEach((l) => (laneFree[l] = 0));
  const duty = { win: 0, used: 0 };
  const TASKS = {
    C3: [['npu', 'embed.image', 'gemma-tv', 8, 27], ['cpu-little', 'face.embed', 'face-emb', 4, 18], ['cpu-little', 'ocr.page', 'ocr-lite', 2, 21], ['decode', 'decode', null, 1, 14]],
    C1: [['npu', 'embed.image', 'gemma-tv', 2, 9], ['cpu-big', 'detect.boxes', 'yolo-det', 1, 11], ['decode', 'decode', null, 1, 7]],
    C2: [['npu', 'segment.encode', 'edge-sam', 1, 24], ['cpu-little', 'embed.text', 'text-enc', 1, 8]],
    C0: [['gpu', 'embed.text', 'text-enc', 1, 13], ['cpu-big', 'ann.similar', 'gemma-tv', 1, 6], ['npu', 'segment.decode', 'edge-sam', 1, 10]],
  };
  function emit(q) { q.id = ++S.seq; S.quanta.push(q); if (S.quanta.length > 2048) S.quanta.shift(); }

  /* Advance the simulation by dtMs (called every 250 ms; internally 5 ms steps). */
  G.step = (dtMs) => {
    const steps = Math.round(dtMs / 5);
    for (let k = 0; k < steps; k++) {
      S.t += 5; const now = S.t, sec = now / 1000, prevGov = S.gov;
      if (S.scenario && sec > S.scnUntil) { if (S.scenario === 'thermal') S.thermalTarget = 0.41; if (S.scenario === 'squeeze') S.mem.avail = 3120; S.scenario = null; }
      let m = scriptMode(sec);
      if (S.scenario === 'scroll') m = 'Scroll'; else if (S.scenario === 'fling') m = Math.floor(sec) % 3 === 2 ? 'Idle' : 'Fling'; else if (S.scenario === 'index' || S.scenario === 'search') m = 'Idle';
      if (!S.modeLog.length || S.modeLog[S.modeLog.length - 1].gov !== (m === 'Idle' ? 'Still' : 'Gesture')) { S.modeLog.push({ t: now, gov: m === 'Idle' ? 'Still' : 'Gesture' }); if (S.modeLog.length > 400) S.modeLog.shift(); }
      S.mode = m; S.screen = m === 'Scrub' ? 'Date scrub' : m === 'Pinch' ? 'Viewer' : 'All';
      S.gov = m === 'Idle' ? 'Still' : 'Gesture'; S.Q = S.gov === 'Gesture' ? 0 : 30;
      S.thermal += (S.thermalTarget - S.thermal) * 0.0012 + (rnd() - 0.5) * 0.0004;
      S.duty = Math.max(0, Math.min(1, 1 - (S.thermal - 0.5) / 0.35)) * (S.charging ? 1 : 0.5) * (S.powerSave ? 0 : 1);
      if (S.thermal > 0.85) S.duty = 0;
      if (S.scenario === 'index') S.duty = Math.max(S.duty, 0.9);
      // text encoder climbs the residency ladder on a search press
      const te = S.res[1];
      if (S.scenario === 'search') { const e = sec - S.searchAt; te.state = e < 0.15 ? 2 : e < 0.5 ? 3 : e < 1.1 ? 4 : 5; te.mb = te.state >= 4 ? 118 : 96; }
      else if (te.state > 2 && sec > S.searchAt + 14) { te.state = 2; te.mb = 96; }
      // preemption marker when Still -> Gesture
      if (S.gov === 'Gesture' && prevGov === 'Still') {
        G.LANES.forEach((l) => {
          const last = [...S.quanta].reverse().find((q) => q.lane === l);
          if (last && last.cls >= 2 && last.t1 > now) S.preempts.push({ t: last.t1, lane: l, us: Math.round((last.t1 - now) * 1000 + 900 + rnd() * 900), cls: last.cls });
        });
        if (S.preempts.length > 80) S.preempts.shift();
      }
      // frames (a frame is only produced while something moves)
      if (S.mode !== 'Idle') {
        const fp = 1000 / S.refreshHz;
        if (Math.floor(now / fp) !== Math.floor((now - 5) / fp)) {
          const [med0, tail, tm] = SCREEN_P[S.screen], therm = 1 + Math.max(0, S.thermal - 0.75) * 1.4;
          let tot = med0 * MODE_M[S.mode] * therm * Math.exp(SIG * randn());
          if (rnd() < tail * (S.thermal > 0.85 ? 3 : 1)) tot = med0 * tm * Math.exp(0.4 * randn());
          S.frames.push({ ov: Math.max(0, tot - S.deadline), tot, ctx: S.mode, t: now }); if (S.frames.length > 600) S.frames.shift();
          G.acc[S.screen][S.mode][G.bucketOf(tot)] += 2.4;
          if (S.screen !== 'All') G.acc['All'][S.mode][G.bucketOf(tot)] += 2.4;
        }
      }
      if (now - duty.win >= 1000) { duty.win = now; duty.used = 0; }
      // each idle lane asks the Conductor for its next quantum
      G.LANES.forEach((lane) => {
        if (laneFree[lane] > now || lane === 'net') return;
        let cls = -1, task = null; const r = rnd();
        if (S.scenario === 'search' && lane === 'gpu' && r < 0.05 && S.gov !== 'Gesture') { cls = 0; task = TASKS.C0[0]; }
        else if (S.gov === 'Gesture') { if (r < 0.004 && lane === 'cpu-big') { cls = 0; task = TASKS.C0[1]; } }
        else if (r < 0.05 && (lane === 'npu' || lane === 'cpu-big' || lane === 'decode')) { cls = 1; task = TASKS.C1.find((x) => x[0] === lane); }
        else if (r < 0.085 && (lane === 'npu' || lane === 'cpu-little') && S.thermal < 0.85) { cls = 2; task = TASKS.C2.find((x) => x[0] === lane); }
        else if (S.duty > 0 && duty.used < S.duty * 1000 * 3 && (lane === 'npu' || lane === 'cpu-little' || lane === 'decode')) { const c = TASKS.C3.filter((x) => x[0] === lane); cls = 3; task = c[Math.floor(rnd() * c.length)]; }
        if (cls < 0 || !task) return;
        const [ln, name, slot, batch, base] = task, dur = Math.max(1.2, base * (0.85 + 0.35 * rnd()) * (S.thermal > 0.75 ? 1.18 : 1)), jid = ++S.jobSeq;
        emit({ lane: ln, cls, task: name, slot, batch, t0: now, t1: now + dur, dur, job: jid, accel: ACCEL[ln], pred: base });
        laneFree[ln] = now + dur + (cls === 3 ? 2 + rnd() * 4 : 1); if (cls === 3) duty.used += dur;
        if (cls === 3 && rnd() < 0.2) S.queue.C3 -= batch;
        if (cls === 2) { if (rnd() < 0.85) S.spec.hit++; else S.spec.waste++; }
        if (rnd() < 0.22 || !S.recent.length) {
          S.recent.unshift({ job: jid, cls, task: name, slot: slot || '-', lane: ln, wait: Math.round([1.8, 14, 120, 2400, 0][cls] * (0.5 + rnd())), e2e: Math.round(dur * [1, 1.4, 1.4, 3, 1][cls] * 1000), out: rnd() < 0.985 ? 'ok' : 'retry' });
          if (S.recent.length > 8) S.recent.pop();
        }
      });
    }
    // slow gauges, once per tick
    S.queue.C0 = S.scenario === 'search' ? Math.round(rnd() * 2) : 0;
    S.queue.C1 = Math.round(S.gov === 'Gesture' ? 9 + rnd() * 12 : 4 + rnd() * 9); S.queue.C2 = Math.round(1 + rnd() * 5);
    S.mem.ui.rss += (rnd() - 0.5) * 0.9; S.mem.ui.java += (rnd() - 0.5) * 0.3; S.mem.ui.native += (rnd() - 0.5) * 0.4;
    S.mem.budget = Math.round(Math.min(700, (S.mem.avail - 500 - 200) * 0.9));
    S.mem.ml.rss += ((S.scenario === 'squeeze' ? 560 : 668) - S.mem.ml.rss) * 0.05 + (rnd() - 0.5) * 2;
    S.thermalHist.push(S.thermal); if (S.thermalHist.length > 240) S.thermalHist.shift();
    if (S.duty > 0.2 && S.gov === 'Still') S.index.embed[0] += Math.round(1 + rnd() * 3);
    S.res[0].state = S.scenario === 'squeeze' ? 2 : 5; S.res[2].state = S.scenario === 'squeeze' ? 2 : 3;
    S.tiers.memory = Math.max(0.5, Math.min(0.9, S.tiers.memory + (rnd() - 0.5) * 0.004));
    S.tiers.decode = Math.max(0.01, 1 - S.tiers.memory - S.tiers.disk - S.tiers.provider);
  };
  for (let i = 0; i < 64; i++) G.step(250); // seed history so every chart is alive on load
})();
