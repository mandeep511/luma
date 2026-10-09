/* Gallery settings prototype. Renders from registry.js. No dependencies.
 *
 * Performance contract (CLAUDE.md "Performance rules"):
 *  - A screen is built once per navigation (route change). After that nothing rebuilds a container.
 *  - Every change calls requestRefresh(): one coalesced pass per frame that updates only bound leaves
 *    ([data-bind] -> textContent, [data-show] -> hidden, [data-sw] -> class/aria, seg thumbs -> transform),
 *    and only when the value actually differs.
 *  - Search pre-renders one row per setting once; typing only toggles `hidden` and CSS `order` (stable keys),
 *    and marks matches with the CSS Custom Highlight API (no DOM writes).
 *  - Async rows (Test connection, measuring storage) are pre-rendered and revealed/updated in place.
 *  - Motion is transform and opacity only.
 */
(() => {
  "use strict";
  const R = window.GalleryRegistry;
  const { PAGES, BY, SETTINGS, money } = R;
  const $ = (s, el = document) => el.querySelector(s);
  const $$ = (s, el = document) => Array.from(el.querySelectorAll(s));
  const esc = (t) => String(t == null ? "" : t).replace(/[&<>"]/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;" })[c]);
  const fmt = (n) => Number(n).toLocaleString("en-US");

  /* ------------------------------------------------------------ icons */
  const P = {
    back: '<path d="M15 5l-7 7 7 7"/>',
    chev: '<path d="M9.5 6l6 6-6 6"/>',
    close: '<path d="M6.5 6.5l11 11M17.5 6.5l-11 11"/>',
    search: '<circle cx="11" cy="11" r="6.5"/><path d="M16 16l4.5 4.5"/>',
    more: '<circle cx="12" cy="5.5" r=".9" fill="currentColor"/><circle cx="12" cy="12" r=".9" fill="currentColor"/><circle cx="12" cy="18.5" r=".9" fill="currentColor"/>',
    appearance: '<circle cx="12" cy="12" r="8.5"/><path d="M12 3.5a8.5 8.5 0 0 1 0 17z" fill="currentColor" stroke="none"/>',
    library: '<rect x="3.5" y="6" width="17" height="13.5" rx="2.5"/><path d="M7 3.5h10M7 16l3.2-3.6 2.8 2.8 1.8-1.8 2.7 2.6"/>',
    editing: '<path d="M7 3v13.5a.5.5 0 0 0 .5.5H21M3 7h13.5a.5.5 0 0 1 .5.5V21"/>',
    ai: '<path d="M11 3.5l1.7 4.8 4.8 1.7-4.8 1.7L11 16.5l-1.7-4.8L4.5 10l4.8-1.7z"/><path d="M18 14.5l.8 2 2 .8-2 .8-.8 2-.8-2-2-.8 2-.8z"/>',
    wardrobe: '<path d="M10 6.2a2 2 0 1 1 2.6 1.9c-.4.1-.6.5-.6.9v.8l8 5.6a1.4 1.4 0 0 1-.8 2.6H4.8a1.4 1.4 0 0 1-.8-2.6L12 9.8"/>',
    privacy: '<path d="M12 3.2l7.3 2.9v5.4c0 4.4-3 8.1-7.3 9.3-4.3-1.2-7.3-4.9-7.3-9.3V6.1z"/><path d="M9 12.2l2.1 2.1 4-4.1"/>',
    about: '<circle cx="12" cy="12" r="8.5"/><path d="M12 11v5.2M12 7.7v.2"/>',
    ext: '<path d="M14 4h6v6M20 4l-8.5 8.5M18 14v4.5a1.5 1.5 0 0 1-1.5 1.5h-11A1.5 1.5 0 0 1 4 18.5v-11A1.5 1.5 0 0 1 5.5 6H10"/>',
    drag: '<circle cx="9" cy="7" r="1" fill="currentColor"/><circle cx="15" cy="7" r="1" fill="currentColor"/><circle cx="9" cy="12" r="1" fill="currentColor"/><circle cx="15" cy="12" r="1" fill="currentColor"/><circle cx="9" cy="17" r="1" fill="currentColor"/><circle cx="15" cy="17" r="1" fill="currentColor"/>',
    check: '<path d="M5 12.5l4.5 4.5L19 7"/>',
    plus: '<path d="M12 5v14M5 12h14"/>',
    minus: '<path d="M6 12h12"/>',
    lock: '<rect x="5" y="10.5" width="14" height="9.5" rx="2.2"/><path d="M8.2 10.5V8a3.8 3.8 0 0 1 7.6 0v2.5"/>',
    unlock: '<rect x="5" y="10.5" width="14" height="9.5" rx="2.2"/><path d="M8.2 10.5V8a3.8 3.8 0 0 1 7.3-1.5"/>',
    bolt: '<path d="M13 3L6 13.5h5.2L10.5 21 18 10.5h-5.3z"/>',
    wifi: '<path d="M3.5 9.5a12 12 0 0 1 17 0M6.5 12.6a7.6 7.6 0 0 1 11 0M9.4 15.6a3.4 3.4 0 0 1 5.2 0"/><circle cx="12" cy="18.6" r=".8" fill="currentColor"/>',
    alert: '<circle cx="12" cy="12" r="8.5"/><path d="M12 7.6v5.2M12 16.2v.2"/>',
    bang: '<path d="M12 7.5v5.5M12 16.5v.2"/>',
    trash: '<path d="M4.5 7h15M10 7V5h4v2M6.5 7l1 12.5a1 1 0 0 0 1 .9h7a1 1 0 0 0 1-.9l1-12.5"/>',
    folder: '<path d="M3.5 7.5a2 2 0 0 1 2-2h4l2 2h7a2 2 0 0 1 2 2v7.5a2 2 0 0 1-2 2h-13a2 2 0 0 1-2-2z"/>',
    eye: '<path d="M2.8 12s3.4-6 9.2-6 9.2 6 9.2 6-3.4 6-9.2 6-9.2-6-9.2-6z"/><circle cx="12" cy="12" r="2.6"/>',
    person: '<circle cx="12" cy="8" r="3.4"/><path d="M5.5 20c.9-3.8 3.6-5.6 6.5-5.6s5.6 1.8 6.5 5.6"/>',
    bell: '<path d="M6.5 16.5V11a5.5 5.5 0 0 1 11 0v5.5l1.5 1.5H5z"/><path d="M10 20a2 2 0 0 0 4 0"/>',
    reset: '<path d="M4.5 12a7.5 7.5 0 1 0 2.2-5.3M4.5 4.5v3.8h3.8"/>',
    phone: '<rect x="7" y="3" width="10" height="18" rx="2.2"/><path d="M11 17.8h2"/>',
    cloud: '<path d="M7.5 18.5a4 4 0 0 1-.6-8 5.5 5.5 0 0 1 10.6 1.3 3.4 3.4 0 0 1-.5 6.7z"/>',
  };
  const ic = (n, cls = "") => `<svg class="i ${cls}" viewBox="0 0 24 24" aria-hidden="true">${P[n] || ""}</svg>`;

  /* ------------------------------------------------------------ state */
  const STORED = ["switch", "seg", "choice", "money", "battery", "grid", "list", "text", "secret"];
  const NOCHG = new Set(["ai.faces", "ai.this_is_me", "wardrobe.person", "reference.delete_previews"]);
  const prefs = { sysDark: !!(window.matchMedia && window.matchMedia("(prefers-color-scheme: dark)").matches), dir: "A" };
  let St, UI;
  function resetState() {
    St = R.initialState();
    St.folders.push("Camera exports"); St.foldersOn = { Scans: true, "Camera exports": false };
    St.excludedOn = { "Telegram Stickers": true, "Screen recordings": true };
    UI = {
      stack: [{ page: "root", params: {} }], more: {}, measured: false,
      outcome: "success", eligible: false, charging: false, reduce: false, labs: false, taps: 0, battery: 78,
      stor: { thumbs: 1300, models: 431, previews: 96, saved: 22, index: 21, diag: 2.1, trash: 1200, trashItems: 38 },
      add: null, faceCount: 14, resetRows: {},
    };
  }

  const val = (k) => St.values[k];
  const isStored = (s) => !!s && STORED.includes(s.t) && s.k in St.values;
  const defOf = (s) => (s.d === undefined ? null : s.d);
  function isChanged(s) {
    if (!isStored(s) || ["list", "text", "secret"].includes(s.t) || NOCHG.has(s.k)) return false;
    return JSON.stringify(St.values[s.k]) !== JSON.stringify(defOf(s));
  }
  const changedAll = () => SETTINGS.filter(isChanged);
  function optLabel(s, v) {
    if (s.t === "money") return money(v);
    if (s.t === "switch") return v ? "On" : "Off";
    if (s.t === "battery") return "Above " + v + "%";
    if (s.t === "grid") return v + " per row";
    const o = (s.o || []).find((x) => x[0] === v);
    return o ? o[1] : String(v);
  }

  const PAGE_OF = {};
  Object.entries(PAGES).forEach(([pid, p]) => (p.sections || []).forEach((sec) => sec.keys.forEach((k) => { if (!PAGE_OF[k]) PAGE_OF[k] = pid; })));
  SETTINGS.forEach((s) => {
    if (PAGE_OF[s.k]) return;
    if (s.k.startsWith("provider.")) PAGE_OF[s.k] = "provider";
    else if (s.k.startsWith("reference.")) PAGE_OF[s.k] = "reference";
    else if (s.k.startsWith("storage.")) PAGE_OF[s.k] = "storage";
    else if (s.k === "gen.ask_above" || s.k === "gen.monthly_cap") PAGE_OF[s.k] = "gen";
  });
  function ancestors(pid) { const out = []; let p = pid; while (p && p !== "root") { out.unshift(p); p = PAGES[p] && PAGES[p].parent; } return out; }
  const prov = (id) => St.providers.find((p) => p.id === id);
  const remotes = () => St.providers.filter((p) => p.kind !== "local");
  function pageTitle(pid, params) { if (pid === "provider") return (prov(params && params.id) || { name: "Provider" }).name; return PAGES[pid] ? PAGES[pid].title : pid; }
  function pathLabel(pid) { return ancestors(pid).map((p) => pageTitle(p, { id: "openrouter" })).join(" › "); }
  function pageChanged(pid) {
    if (SETTINGS.some((s) => PAGE_OF[s.k] === pid && isChanged(s))) return true;
    return Object.entries(PAGES).some(([c, p]) => p.parent === pid && pageChanged(c));
  }
  const preferRemoteEff = () => !UI.eligible || val("gen.prefer_remote");

  /* ------------------------------------------------------------ binding: show / text */
  function disabledReason(s) {
    if (!s) return null;
    if (s.avail) return s.avail;
    if (s.k === "gen.prefer_remote" && !UI.eligible) return "This phone can't make previews itself (needs 12 GB of memory), so online providers are used.";
    if (s.k === "reference.include_default" && !St.ref.full) return "Add a full-body photo first";
    return null;
  }
  function subOf(s) {
    const v = St.values[s.k];
    const dis = disabledReason(s);
    if (dis && s.t === "switch") return dis;
    if (typeof s.sub === "function") return s.sub(v, St);
    if (s.sub) return s.sub;
    if (s.t === "choice" || s.t === "money") return optLabel(s, v);
    return "";
  }
  const shownOn = (s) => (s.k === "gen.prefer_remote" && !UI.eligible ? true : !!val(s.k));
  const leftToIndex = () => St.index.total - St.index.done;
  const waiting = () => !UI.charging && (val("ai.charging_only") || UI.battery <= val("ai.battery_floor"));
  const gb = (mb) => (mb >= 1000 ? (mb / 1000).toFixed(1) + " GB" : mb >= 10 ? Math.round(mb) + " MB" : mb.toFixed(1) + " MB");
  const storTotal = () => { const t = UI.stor; return t.thumbs + t.models + t.previews + t.saved + t.index + t.diag; };

  const SHOW = {
    none: () => false,
    "gen.on": () => !!val("gen.enabled"), "gen.off": () => !val("gen.enabled"),
    "und.on": () => !!val("ai.understand_enabled"), "und.off": () => !val("ai.understand_enabled"),
    measured: () => UI.measured, unmeasured: () => !UI.measured,
    trashAny: () => UI.stor.trash > 0,
    refAny: () => !!(St.ref.full || St.ref.face || St.ref.angle), refNone: () => !(St.ref.full || St.ref.face || St.ref.angle),
    noFull: () => !St.ref.full && !!(St.ref.face || St.ref.angle),
    chgAny: () => changedAll().length > 0, chgNone: () => changedAll().length === 0,
    glWait: () => !!val("ai.understand_enabled") && leftToIndex() > 0 && waiting(),
    glCap: () => !!val("gen.monthly_cap") && St.spent / val("gen.monthly_cap") >= 0.8,
    capSet: () => val("gen.monthly_cap") != null, capNone: () => val("gen.monthly_cap") == null,
    elig: () => UI.eligible, inelig: () => !UI.eligible,
    labs: () => UI.labs, exclNone: () => !Object.values(St.excludedOn).some(Boolean),
  };
  function show(name) {
    const i = name.indexOf(":");
    if (i < 0) return SHOW[name] ? SHOW[name]() : true;
    const kind = name.slice(0, i), arg = name.slice(i + 1);
    switch (kind) {
      case "chg": return isChanged(BY[arg]);
      case "anychg": return arg.split(",").some((k) => isChanged(BY[k]));
      case "pchg": return pageChanged(arg);
      case "hassub": return !!subOf(BY[arg]);
      case "excl": return !!St.excludedOn[arg];
      case "folder": return !!St.foldersOn[arg];
      case "slot": return !!St.ref[arg];
      case "noslot": return !St.ref[arg];
      case "theme": return val("appearance.theme") === arg;
      case "pkey": { const p = prov(arg); return !!(p && p.err && p.status === "bad"); }
      case "rowreset": return !UI.resetRows[arg];
    }
    return true;
  }
  const BIND = {
    "gl:a": () => (!val("ai.understand_enabled") ? "Photo understanding is off." : "Search is ready."),
    "gl:b": () => {
      if (!val("ai.understand_enabled")) return " Search finds dates, places and folders.";
      const left = leftToIndex();
      if (!left) return " Every photo is understood.";
      return waiting() ? ` ${fmt(St.index.done)} photos understood; ${fmt(left)} wait for a charger.` : ` ${fmt(St.index.done)} photos understood, ${fmt(left)} more today.`;
    },
    "gl:chg": () => { const n = changedAll().length; return `${n} ${n === 1 ? "setting" : "settings"} changed from default`; },
    "root:appearance": () => `${optLabel(BY["appearance.theme"], val("appearance.theme"))} · ${val("appearance.grid_columns")} per row`,
    "root:library": () => `${2 + Object.values(St.foldersOn).filter(Boolean).length} sources · trash keeps ${val("library.trash_days")} days`,
    "root:editing": () => `Keeps originals · ${val("share.remove_location") ? "removes location when sharing" : "keeps location when sharing"}`,
    "root:ai": () => (val("ai.understand_enabled") ? `Search ready · ${fmt(St.index.done)} photos indexed` : "Photo understanding is off"),
    "root:wardrobe": () => (val("gen.enabled") ? `${(remotes()[0] || { name: "No provider" }).name} · ${money(St.spent)} of ${money(val("gen.monthly_cap"))} this month` : "Previews off"),
    "root:privacy": () => (val("privacy.diagnostics") === "off" ? "Diagnostics off" : St.collector.ok ? "Diagnostics also go to your collector" : `Diagnostics stay on this phone · ${UI.stor.diag} MB`),
    "root:about": () => "Version 0.1.0",
    "ai:h": () => (val("ai.understand_enabled") ? "Search is ready" : "Search basics only"),
    "ai:n": () => `${fmt(St.index.done)} of ${fmt(St.index.total)} photos understood`,
    "ai:l": () => (!val("ai.understand_enabled") ? "Photo understanding is off" : waiting() ? `${fmt(leftToIndex())} left · waiting for a charger` : `${fmt(leftToIndex())} left · working when you're not using Gallery`),
    "batt:a": () => (val("ai.charging_only") ? "Waits for a charger." : `After the first pass, keeps going until ${val("ai.battery_floor")}%,`),
    "batt:b": () => (val("ai.charging_only") ? " Turn off Only while charging to use the battery too." : " then waits for a charger."),
    "batt:est": () => {
      const v = val("ai.battery_floor"), left = fmt(leftToIndex());
      if (UI.charging) return `Charging now, so it's working. ${left} photos left, about 6 minutes.`;
      if (val("ai.charging_only")) return `${left} photos wait for the next charge.`;
      if (UI.battery > v) return `Now ${UI.battery}%. The last ${left} photos finish in about 6 minutes.`;
      return `Now ${UI.battery}%, below ${v}%. ${left} photos wait for a charger.`;
    },
    "batt:now": () => `Now ${UI.battery}%`,
    "spend:ask": () => money(val("gen.ask_above")),
    "spend:cap": () => money(val("gen.monthly_cap")),
    "spend:cap2": () => `${money(St.spent)} spent this month · resets 1 Nov · counted on this phone`,
    "where:a": () => { const first = remotes().find((p) => p.enabled); return preferRemoteEff() ? `Online first, with ${first ? first.name : "your provider"}` : "This phone first"; },
    "where:b": () => (!UI.eligible ? "This phone can't make previews itself, so online providers are used." : preferRemoteEff() ? "Preferred in settings. Previews cost money and need a connection." : "Free and private. About 3 minutes each, and it uses battery."),
    "stor:head": () => (UI.measured ? "Gallery uses " + gb(storTotal()) : "Measuring…"),
    "stor:priv": () => `Gallery uses ${gb(storTotal())} · Trash holds ${gb(UI.stor.trash)}`,
    "stor:trash": () => `Trash · ${UI.stor.trashItems} items`,
    "chg:lead": () => { const n = changedAll().length; return n === 1 ? "One setting differs from how Gallery set things up." : `${n} settings differ from how Gallery set things up.`; },
    "chg:all": () => `Reset all ${changedAll().length}`,
    "coll:ep": () => St.collector.endpoint || "Not set",
    "coll:hd": () => (St.collector.headers ? "1 header · hidden" : "None"),
    "dsc:privacy.diagnostics": () => segDesc(BY["privacy.diagnostics"]),
  };
  const PF = {
    key: (p) => (p.key ? p.key : p.network === "lan" ? "None · not needed on your network" : "Not set"),
    keyact: (p) => (p.key ? "Replace" : "Add"),
    base: (p) => p.base,
    model: (p) => p.model,
    cap: (p) => (p.cap ? money(p.cap) + " a month" : "Uses your overall limit (" + money(val("gen.monthly_cap")) + ")"),
    checked: (p) => `Last checked ${p.checked || "never"}. Never generates an image.`,
    status: (p) => provStatus(p)[1],
  };
  function bind(name) {
    if (BIND[name]) return BIND[name]();
    const i = name.indexOf(":"), kind = name.slice(0, i), arg = name.slice(i + 1);
    if (kind === "sub") return subOf(BY[arg]);
    if (kind === "rv") return optLabel(BY[arg], val(arg));
    if (kind === "sz") return gb(UI.stor[arg]);
    if (kind === "pst") { const p = prov(arg); return p ? provStatus(p)[1] : ""; }
    if (kind === "pnum") return String(remotes().findIndex((p) => p.id === arg) + 1);
    if (kind === "pf") { const j = arg.lastIndexOf("."); const p = prov(arg.slice(0, j)); return p && PF[arg.slice(j + 1)] ? PF[arg.slice(j + 1)](p) : ""; }
    if (kind === "slotd") return St.ref[arg] ? St.ref[arg].date : "";
    return "";
  }

  /* ------------------------------------------------------------ markup helpers */
  const S = (name) => `data-show="${name}"${show(name) ? "" : " hidden"}`;
  const B = (name, tag = "span", attrs = "") => `<${tag} data-bind="${name}" ${attrs}>${esc(bind(name))}</${tag}>`;
  const dot = (name) => `<span class="chg" ${S(name)} role="img" aria-label="Changed from default"></span>`;
  const lb = (s, chgName) => `<div class="lb">${dot(chgName || "chg:" + s.k)}${esc(s.l)}</div>`;
  const sb = (s) => `<div class="sb" data-bind="sub:${s.k}" ${S("hassub:" + s.k)}>${esc(subOf(s))}</div>`;
  const tx = (s, chgName) => `<div class="tx">${lb(s, chgName)}${sb(s)}</div>`;
  const sw = (key, on) => `<span class="switch ${on ? "on" : ""}" ${key ? `data-sw="${key}"` : ""} aria-hidden="true"><i></i></span>`;
  const HUES = [[204, 28, 62], [32, 42, 70], [96, 18, 54], [18, 34, 58], [190, 20, 44], [40, 30, 82], [150, 14, 60], [24, 22, 40], [210, 16, 74], [8, 30, 66], [60, 24, 66], [180, 12, 34]];
  const photo = (i) => { const h = HUES[i % HUES.length]; return `linear-gradient(150deg, hsl(${h[0]} ${h[1]}% ${h[2] + 8}%), hsl(${(h[0] + 18) % 360} ${h[1] + 6}% ${h[2] - 10}%))`; };

  /* ------------------------------------------------------------ refresh: the only update path after a screen is built */
  let refreshQueued = false;
  const nextFrame = (fn) => (document.hidden ? setTimeout(fn, 16) : requestAnimationFrame(fn)); // rAF never fires in a hidden tab
  function requestRefresh() { if (refreshQueued) return; refreshQueued = true; nextFrame(refresh); }
  function setText(el, t) { if (el.textContent !== t) el.textContent = t; }
  function setHidden(el, h) { if (el && el.hidden !== h) el.hidden = h; }
  function setAttr(el, a, v) { if (el.getAttribute(a) !== v) el.setAttribute(a, v); }
  function setTransform(el, tr) { if (el.style.transform !== tr) el.style.transform = tr; }
  function refresh() {
    refreshQueued = false;
    const vp = $("#vp");
    applyTheme();
    $$("[data-show]", vp).forEach((el) => setHidden(el, !show(el.dataset.show)));
    $$("[data-bind]", vp).forEach((el) => setText(el, bind(el.dataset.bind)));
    $$("[data-sw]", vp).forEach((el) => {
      const s = BY[el.dataset.sw]; if (!s) return;
      const on = shownOn(s); if (el.classList.contains("on") !== on) el.classList.toggle("on", on);
      const host = el.matches("[role=switch]") ? el : el.closest("[role=switch]"); if (host) setAttr(host, "aria-checked", String(on));
      const row = el.closest(".row[data-key]");
      if (row && row.dataset.key === s.k) { const dis = !!disabledReason(s); if (row.classList.contains("dis") !== dis) row.classList.toggle("dis", dis); setAttr(row, "aria-disabled", String(dis)); }
    });
    $$("[data-seg]", vp).forEach((g) => {
      const s = BY[g.dataset.seg], idx = Math.max(0, s.o.findIndex((o) => o[0] === val(s.k)));
      const th = g.querySelector(".thumb"); if (th) setTransform(th, `translateX(${idx * 100}%)`);
      $$("[role=radio]", g).forEach((b, j) => setAttr(b, "aria-checked", String(j === idx)));
    });
    $$("[data-gridpv]", vp).forEach((g) => setAttr(g, "data-n", String(val("appearance.grid_columns"))));
    $$("[data-batt]", vp).forEach(syncBattery);
    $$("[data-ring]", vp).forEach((r) => setAttr(r, "stroke-dashoffset", String(Number(r.dataset.c) * (1 - St.index.done / St.index.total))));
    $$("[data-meter]", vp).forEach((m) => { const cap = val("gen.monthly_cap"); setTransform(m, `scaleX(${cap ? Math.min(1, St.spent / cap) : 0})`); });
    $$("[data-seg-size]", vp).forEach((i) => { const g = String(Math.max(UI.stor[i.dataset.segSize], 0.0001)); if (i.style.flexGrow !== g) i.style.flexGrow = g; });
    $$("[data-needm]", vp).forEach((b) => { if (!b.dataset.busy && b.disabled === UI.measured) b.disabled = !UI.measured; });
    $$("[data-pdot]", vp).forEach((d) => { const p = prov(d.dataset.pdot); if (p) { const c = "st-dot " + provStatus(p)[0]; if (d.className !== c) d.className = c; } });
    $$("[data-pswitch]", vp).forEach((el) => { const p = prov(el.dataset.pswitch); if (!p) return; const s = el.querySelector(".switch"); if (s.classList.contains("on") !== p.enabled) s.classList.toggle("on", p.enabled); setAttr(el, "aria-checked", String(p.enabled)); });
    $$(".prov[data-id]", vp).forEach((r) => { const p = prov(r.dataset.id); if (!p) { setHidden(r, true); return; } const off = p.kind === "local" ? !UI.eligible : !p.enabled; if (r.classList.contains("off") !== off) r.classList.toggle("off", off); });
    syncProviderOrder(vp);
  }

  /* ------------------------------------------------------------ theme + chrome */
  function applyTheme() {
    const t = val("appearance.theme");
    const dark = t === "dark" || (t === "system" && prefs.sysDark);
    const root = document.documentElement;
    if (root.classList.contains("dark") !== dark) root.classList.toggle("dark", dark);
    const red = UI.reduce || val("appearance.motion") === "reduced";
    if (root.classList.contains("reduce") !== red) root.classList.toggle("reduce", red);
    setHidden($("#sb-bolt"), !UI.charging);
    setText($("#sb-pct"), UI.battery + "%");
  }

  /* ------------------------------------------------------------ navigation: the only place a screen is built */
  const cur = () => UI.stack[UI.stack.length - 1];
  function go(page, params = {}) { UI.stack.push({ page, params }); render("push"); }
  function back() { closeOverlays(); if (UI.stack.length > 1) { UI.stack.pop(); render("pop"); } }
  function deep(page, params) { UI.stack.push({ page, params: Object.assign({ deep: true }, params) }); render("push"); }

  function render(kind) {
    applyTheme();
    const vp = $("#vp");
    const e = cur();
    const tpl = document.createElement("template");
    tpl.innerHTML = e.page === "caller" ? CALLERS[e.params.id].html() : screenHTML(e);
    const scr = tpl.content.firstElementChild;
    if (kind) scr.classList.add(kind);
    $$(".scr", vp).forEach((n) => n.remove());
    vp.prepend(scr);
    const content = scr.querySelector(".content");
    if (content) {
      if (e.scroll) content.scrollTop = e.scroll;
      const bar = scr.querySelector(".appbar");
      let lifted = null;
      const onScroll = () => { e.scroll = content.scrollTop; const l = content.scrollTop > 36; if (bar && l !== lifted) { lifted = l; bar.classList.toggle("lifted", l); } };
      content.addEventListener("scroll", onScroll, { passive: true }); onScroll();
    }
    mount(scr);
    if (e.params && e.params.hl && !e.params.hlDone) {
      e.params.hlDone = true;
      requestAnimationFrame(() => {
        const t = scr.querySelector(`[data-key="${e.params.hl}"]`);
        if (!t || !content) return;
        const top = t.getBoundingClientRect().top - content.getBoundingClientRect().top + content.scrollTop - content.clientHeight / 2 + t.offsetHeight / 2; // perf-lint: ok reads before writes, once per deep-link highlight
        content.scrollTo({ top: Math.max(0, top), behavior: UI.reduce ? "auto" : "smooth" });
        setTimeout(() => { t.classList.add("hl"); if (t.tabIndex >= 0) t.focus({ preventScroll: true }); }, UI.reduce ? 0 : 260);
        setTimeout(() => t.classList.remove("hl"), 3200);
      });
    }
    if (e.params && e.params.onShow) { const f = e.params.onShow; e.params.onShow = null; setTimeout(f, 380); }
    if (e.page === "storage" && !UI.measured) setTimeout(() => { UI.measured = true; requestRefresh(); }, 1400);
    if (e.page === "root" && UI.focusSearch) { UI.focusSearch = false; $("#q", scr).focus(); }
  }

  function screenHTML(e) {
    if (e.page === "root") return rootHTML();
    const Pg = PAGES[e.page];
    const title = pageTitle(e.page, e.params);
    const hasStored = SETTINGS.some((s) => PAGE_OF[s.k] === e.page && isStored(s));
    const body = Pg.dynamic ? DYN[e.page](e) : sectionsHTML(e.page, Pg, e);
    return `<section class="scr" data-page="${e.page}">
      <header class="appbar">
        <button class="ib" data-act="back" aria-label="${e.params.deep ? "Back to " + esc(e.params.from) : "Back"}">${ic("back")}</button>
        <div class="ttl" aria-hidden="true">${esc(title)}</div>
        ${hasStored ? `<button class="ib" data-act="pagemenu" aria-label="More options">${ic("more")}</button>` : ""}
      </header>
      <div class="content">
        ${e.page === "storage" ? "" : `<h1 class="h1">${esc(title)}</h1>`}
        ${e.params.deep ? crumbHTML(e.page) : ""}
        ${Pg.lead && !Pg.dynamic ? `<p class="lead">${esc(Pg.lead)}</p>` : ""}
        ${body}
      </div>
      ${e.params.deep ? `<button class="ret" data-act="back">${ic("back", "s")}Back to ${esc(e.params.from)}</button>` : ""}
    </section>`;
  }
  function crumbHTML(pid) {
    const a = ancestors(pid).slice(0, -1);
    return `<nav class="crumb" aria-label="Where this is in Settings"><span>In</span> <button data-act="crumb" data-page="root">Settings</button>${a.map((p) => ` › <button data-act="crumb" data-page="${p}">${esc(pageTitle(p))}</button>`).join("")}</nav>`;
  }

  const MASTER = {
    gen: ["gen.on", "gen.off", "AI previews are off. Collages, cutouts and the rest of Wardrobe still work. Your providers and limits are kept."],
    "ai.understanding": ["und.on", "und.off", "Nothing new is read. Search still finds dates, places, folders and what's already understood."],
  };
  function sectionsHTML(pid, Pg, e) {
    const secHTML = (sec) => {
      const keys = sec.keys.filter((k) => BY[k]);
      if (!keys.length) return "";
      if (sec.more) {
        const open = !!(UI.more[pid] || (e.params.hl && keys.includes(e.params.hl)));
        return `<button class="more-h" data-act="more" aria-expanded="${open}">${ic("chev", "s")}<span>${esc(sec.t)}</span>${dot("anychg:" + keys.join(","))}<span class="more-n" ${open ? "hidden" : ""}>${keys.length} settings</span></button>
          <div ${open ? "" : "hidden"}>${keys.map((k) => rowHTML(BY[k])).join("")}</div>`;
      }
      return `${sec.t ? `<h2 class="sec-t">${esc(sec.t)}</h2>` : `<div class="sec-gap"></div>`}${keys.map((k) => rowHTML(BY[k])).join("")}${sec.foot ? `<p class="foot">${esc(sec.foot)}</p>` : ""}`;
    };
    const M = MASTER[pid];
    if (!M) return Pg.sections.map(secHTML).join("");
    const [first, ...rest] = Pg.sections;
    return secHTML(first) + `<p class="foot" style="margin-top:12px" ${S(M[1])}>${esc(M[2])}</p><div ${S(M[0])}>${rest.map(secHTML).join("")}</div>`;
  }

  /* ------------------------------------------------------------ rows */
  const linkRow = (s) => `<div class="row" data-key="${s.k}" data-act="link" data-link="${s.link}" ${s.target ? `data-target="${s.target}"` : ""} role="button" tabindex="0">${tx(s, "pchg:" + s.link)}<span class="tr">${ic("chev")}</span></div>`;
  function segDesc(s) { return (s.o.find((o) => o[0] === val(s.k)) || [])[2] || ""; }
  function segHTML(s) {
    const v = val(s.k), n = s.o.length, idx = Math.max(0, s.o.findIndex((o) => o[0] === v));
    return `<div class="seg" role="radiogroup" aria-label="${esc(s.l)}" data-seg="${s.k}"><span class="thumb" style="width:calc((100% - 6px) / ${n});transform:translateX(${idx * 100}%)"></span>${s.o.map((o, i) => `<button role="radio" aria-checked="${i === idx}" data-act="seg" data-key="${s.k}" data-i="${i}">${esc(o[1])}</button>`).join("")}</div>`;
  }
  function rowHTML(s) {
    if (!s) return "";
    if (s.k === "about.labs") return `<div ${S("labs")}>${linkRow(s)}</div>`;
    if (s.t === "block") return BLOCKS[s.k] ? BLOCKS[s.k]() : "";
    if (s.k === "appearance.theme") return themeRow(s);
    if (s.t === "grid") return gridRow(s);
    if (s.t === "battery") return batteryRow(s);
    if (s.t === "list") return LISTS[s.k] ? LISTS[s.k](s) : "";
    switch (s.t) {
      case "switch": { const dis = !!disabledReason(s); return `<div class="row ${dis ? "dis" : ""}" data-key="${s.k}" data-act="toggle" role="switch" aria-checked="${shownOn(s)}" aria-disabled="${dis}" tabindex="0">${tx(s)}${sw(s.k, shownOn(s))}</div>`; }
      case "seg": return `<div class="row stack" data-key="${s.k}">${tx(s)}${segHTML(s)}${s.k === "privacy.diagnostics" ? B("dsc:" + s.k, "div", 'class="seg-desc"') : ""}</div>`;
      case "choice": case "money": return `<div class="row" data-key="${s.k}" data-act="choice" role="button" aria-haspopup="dialog" tabindex="0">${tx(s)}</div>`;
      case "link": return linkRow(s);
      case "action": return `<div class="row" data-key="${s.k}" data-act="action" role="button" tabindex="0">${tx(s, "none")}</div>`;
      case "danger": return `<div class="row danger" data-key="${s.k}" data-act="danger" role="button" tabindex="0">${tx(s, "none")}</div>`;
      case "system": return `<div class="row" data-key="${s.k}" data-act="action" role="button" tabindex="0">${tx(s, "none")}<span class="tr" style="gap:6px;color:var(--accent);font:500 14px/20px var(--font-sans)">${esc(s.action)}${ic("ext", "s")}</span></div>`;
      case "info": return `<div class="row" data-key="${s.k}" style="cursor:default;align-items:flex-start"><span class="tr" style="padding-top:2px">${ic("about", "s")}</span><div class="tx"><div class="sb" style="margin:0">${esc(subOf(s))}</div></div></div>`;
      case "text": case "secret": return `<div class="row" data-key="${s.k}" data-act="text" role="button" tabindex="0"><div class="tx">${lb(s, "none")}${B(s.k === "collector.endpoint" ? "coll:ep" : "coll:hd", "div", 'class="sb"')}</div></div>`;
    }
    return "";
  }

  /* Theme picker (LumaThemePicker) */
  function themePv(kind) {
    const L = { bg: "#F6F2EB", bar: "#DDD3C5", a: "#D9BE96", b: "#BFA88C", c: "#8FA3A6" };
    const D = { bg: "#12100D", bar: "#332D27", a: "#6B5238", b: "#463A2E", c: "#3E5052" };
    const c = kind === "dark" ? D : L;
    const bg = kind === "system" ? `linear-gradient(135deg, ${L.bg} 0 50%, ${D.bg} 50% 100%)` : c.bg;
    const tiles = [0, 1, 2, 3, 4, 5].map((i) => { const col = i % 3, row = Math.floor(i / 3); const cc = kind === "system" && i >= 3 ? D : c; return `<b style="left:${10 + col * 28}%;top:${30 + row * 22}%;background:${[cc.a, cc.b, cc.c][(i + row) % 3]}"></b>`; }).join("");
    return `<span class="pv" style="background:${bg}"><i style="top:11%;background:${c.bar};width:46%;right:auto"></i>${tiles}<span class="ck" ${S("theme:" + kind)}>${ic("check", "s")}</span></span>`;
  }
  function themeRow(s) {
    return `<div class="row stack" data-key="${s.k}"><div class="sb" ${S("chg:" + s.k)}><span class="chg"></span>Changed from Match Android</div><div class="themes" role="radiogroup" aria-label="Theme" data-seg="${s.k}">${s.o.map((o, i) => `<button class="th" role="radio" aria-checked="${o[0] === val(s.k)}" data-act="seg" data-key="${s.k}" data-i="${i}">${themePv(o[0])}<span>${esc(o[1])}</span></button>`).join("")}</div></div>`;
  }

  /* Grid density (LumaGridDensityPicker): 20 tiles built once; the column count is one attribute */
  function gridRow(s) {
    const tiles = Array.from({ length: 20 }, (_, i) => `<i class="photo" style="background:${photo(i * 5 + 3)}"></i>`).join("");
    return `<div class="row stack" data-key="${s.k}">${tx(s)}<div class="gridpv" data-gridpv data-n="${val(s.k)}" aria-hidden="true">${tiles}</div>${segHTML(s)}</div>`;
  }

  /* Battery threshold (LumaBatteryThreshold): fill and handle move by transform only */
  function batteryRow(s) {
    const v = val(s.k), off = !!val("ai.charging_only"), nowRight = UI.battery > 70;
    return `<div class="row stack" data-key="${s.k}">
      <div class="tx">${lb(s)}</div>
      <div class="batt-wrap ${off ? "off" : ""}">
        <p class="batt-say">${B("batt:a")}${B("batt:b", "span", 'class="m"')}</p>
        <div class="batt" data-batt role="slider" tabindex="${off ? -1 : 0}" aria-label="${esc(s.l)}" aria-valuemin="20" aria-valuemax="90" aria-valuenow="${v}" aria-valuetext="Keeps going above ${v} percent" aria-disabled="${off}">
          <div class="batt-body"><div class="z-wait"></div><div class="z-floor"></div><div class="z-work" style="transform:translateX(${v}%)"></div>
            <div class="batt-now" style="left:${UI.battery}%"><span style="${nowRight ? "left:auto;right:6px" : ""}">${B("batt:now")}</span></div></div>
          <div class="batt-nub"></div>
          <div class="batt-h" style="transform:translateX(${v}%)"><b class="tab">${v}</b></div>
        </div>
        <div class="batt-ticks" aria-hidden="true">${[0, 20, 50, 80, 100].map((t) => `<span style="left:${t}%;${t === 0 ? "transform:none" : t === 100 ? "transform:translateX(-100%)" : ""}">${t}%</span>`).join("")}</div>
        <div class="batt-legend" aria-hidden="true"><span><i style="background:repeating-linear-gradient(135deg, var(--outline) 0 1.5px, transparent 1.5px 4px)"></i>Waits for a charger</span><span><i style="background:var(--sand);box-shadow:inset 0 0 0 1px var(--selection-stroke)"></i>Keeps going</span></div>
        ${B("batt:est", "p", 'class="batt-est"')}
      </div></div>`;
  }
  function syncBattery(el) {
    const v = val("ai.battery_floor"), off = !!val("ai.charging_only"), tr = `translateX(${v}%)`;
    setTransform(el.querySelector(".batt-h"), tr); setTransform(el.querySelector(".z-work"), tr);
    setText(el.querySelector(".batt-h b"), String(v));
    setAttr(el, "aria-valuenow", String(v)); setAttr(el, "aria-valuetext", "Keeps going above " + v + " percent");
    setAttr(el, "aria-disabled", String(off)); if (el.tabIndex !== (off ? -1 : 0)) el.tabIndex = off ? -1 : 0;
    const w = el.closest(".batt-wrap"); if (w.classList.contains("off") !== off) w.classList.toggle("off", off);
  }
  const TICK = [{ transform: "scale(1)" }, { transform: "scale(1.2)" }, { transform: "scale(1)" }];
  function mountBattery(scr) {
    const el = scr.querySelector("[data-batt]"); if (!el) return;
    const knob = el.querySelector(".batt-h b");
    const set = (pct) => {
      if (val("ai.charging_only")) return;
      const v = Math.max(20, Math.min(90, Math.round(pct / 10) * 10));
      if (v === val("ai.battery_floor")) return;
      St.values["ai.battery_floor"] = v;
      if (!document.documentElement.classList.contains("reduce")) knob.animate(TICK, { duration: 140, easing: "cubic-bezier(0.2, 0, 0, 1)" }); // Web Animations: no reflow, no class toggle
      if (navigator.vibrate && val("appearance.haptics")) try { navigator.vibrate(4); } catch (_) { /* no-op */ }
      requestRefresh();
    };
    let left = 0, width = 1;
    el.addEventListener("pointerdown", (ev) => {
      if (val("ai.charging_only")) return;
      const r = el.getBoundingClientRect(); left = r.left; width = r.width; // measured once per gesture, not per move
      el.setPointerCapture(ev.pointerId); el.classList.add("drag"); set(((ev.clientX - left) / width) * 100);
      const mv = (m) => set(((m.clientX - left) / width) * 100);
      const up = () => { el.classList.remove("drag"); el.removeEventListener("pointermove", mv); el.removeEventListener("pointerup", up); el.removeEventListener("pointercancel", up); };
      el.addEventListener("pointermove", mv); el.addEventListener("pointerup", up); el.addEventListener("pointercancel", up);
    });
    el.addEventListener("keydown", (k) => {
      const v = val("ai.battery_floor"); let n = null;
      if (k.key === "ArrowRight" || k.key === "ArrowUp") n = v + 10; if (k.key === "ArrowLeft" || k.key === "ArrowDown") n = v - 10;
      if (k.key === "Home") n = 20; if (k.key === "End") n = 90;
      if (n != null) { k.preventDefault(); set(n); }
    });
  }

  /* ------------------------------------------------------------ lists: every possible row built once, shown or hidden */
  const FOLDER_SUB = { Scans: "Documents › Scans · 214 photos", "Camera exports": "USB drive › DCIM · 1,086 photos" };
  const EXCL_SUB = { "Telegram Stickers": "Internal › Telegram · 2,310 images", "Screen recordings": "Internal › Movies · 41 videos" };
  const LISTS = {
    "library.connected_folders": () => St.folders.map((f) => `<div class="row" data-key="library.connected_folders" ${S("folder:" + f)}><span class="tr">${ic("folder")}</span><div class="tx"><div class="lb">${esc(f)}</div><div class="sb">${FOLDER_SUB[f]}</div></div><button class="ib" data-act="unfolder" data-name="${esc(f)}" aria-label="Disconnect ${esc(f)}">${ic("close", "s")}</button></div>`).join(""),
    "library.excluded_list": () => Object.keys(St.excludedOn).map((f) => `<div class="row" data-key="library.excluded_list" ${S("excl:" + f)}><span class="tr">${ic("folder")}</span><div class="tx"><div class="lb">${esc(f)}</div><div class="sb">${EXCL_SUB[f]}</div></div><button class="btn txt sm" data-act="unexclude" data-name="${esc(f)}">Show again</button></div>`).join("")
      + `<div class="empty" ${S("exclNone")}><h3>No excluded folders</h3><p>To hide a folder, open its menu in Folders and choose Exclude.</p></div>`,
    "edit.pinned_ratios": (s) => `<div class="row" data-key="${s.k}" data-act="ratios" role="button" tabindex="0">${tx(s, "none")}</div>`,
    "ai.hidden_people": (s) => `<div class="row" data-key="${s.k}" data-act="hidden" role="button" tabindex="0">${tx(s, "none")}<span class="tr">${ic("chev")}</span></div>`,
    "gen.providers": () => `<div data-providers>${St.providers.map(provRowHTML).join("")}</div>`,
  };

  /* ------------------------------------------------------------ blocks */
  function ring(size = 56) {
    const r = size / 2 - 4, c = 2 * Math.PI * r, h = size / 2;
    return `<svg class="ring" width="${size}" height="${size}" viewBox="0 0 ${size} ${size}" aria-hidden="true"><circle cx="${h}" cy="${h}" r="${r}" fill="none" stroke="var(--divider)" stroke-width="4"/><circle data-ring data-c="${c}" cx="${h}" cy="${h}" r="${r}" fill="none" stroke="var(--accent)" stroke-width="4" stroke-linecap="round" stroke-dasharray="${c}" stroke-dashoffset="${c * (1 - St.index.done / St.index.total)}" transform="rotate(-90 ${h} ${h})"/></svg>`;
  }
  const STOR = [["thumbs", "var(--accent)"], ["models", "var(--secondary)"], ["previews", "var(--selection-stroke)"], ["saved", "var(--outline)"], ["index", "var(--success)"], ["diag", "var(--content)"]];
  const storSegs = () => STOR.map((x) => `<i data-seg-size="${x[0]}" style="flex-grow:${Math.max(UI.stor[x[0]], 0.0001)};background:${x[1]}"></i>`).join("");
  const BLOCKS = {
    "ai.status": () => `<div class="ready" data-key="ai.status">${ring()}<div>${B("ai:h", "h2")}${B("ai:n", "p", 'class="tab"')}${B("ai:l", "p", 'class="tab"')}</div></div>`,
    "privacy.promise": () => `<div style="margin:12px 16px 0" data-key="privacy.promise"><p style="font:var(--type-section);margin:0">Your photos stay on this phone.</p>
      <p class="lead" style="margin:8px 0 0">Gallery goes online only for three things you start yourself:</p>
      <div style="margin-top:8px">${[["cloud", "Previews you ask for", "Sent to the provider you choose"], ["ai", "Models you download", "They never send anything back"], ["bell", "Diagnostics to your own collector", "Only if you set one up"]].map((x) => `<div class="row" style="cursor:default;min-height:52px;padding-left:16px;padding-right:0;margin:0 -16px"><span class="tr">${ic(x[0], "s")}</span><div class="tx"><div class="lb" style="font-size:15px">${x[1]}</div><div class="sb" style="margin:0">${x[2]}</div></div></div>`).join("")}</div></div>`,
    "privacy.storage": () => `<div class="row" data-key="privacy.storage" data-act="link" data-link="storage" role="button" tabindex="0"><div class="tx"><div class="lb">Storage & cache</div>${B("stor:priv", "div", 'class="sb tab"')}<div class="sbarx" style="margin:10px 0 2px;height:8px">${storSegs()}</div></div><span class="tr">${ic("chev")}</span></div>`,
    "gen.where": () => `<div class="row" data-key="gen.where" style="cursor:default"><span class="tr">${ic("cloud")}</span><div class="tx">${B("where:a", "div", 'class="lb"')}${B("where:b", "div", 'class="sb"')}</div></div>`,
    "gen.spend": () => `<div class="spend" data-key="gen.spend">
        <p data-key="gen.ask_above" class="hang">${dot("chg:gen.ask_above")}Ask me before a preview costs more than <button class="vchip tab" data-act="choice" data-key="gen.ask_above" aria-label="Ask threshold. Change">${B("spend:ask")}</button>.</p>
        <p data-key="gen.monthly_cap" class="hang">${dot("chg:gen.monthly_cap")}<span ${S("capSet")}>Stop for the month at <button class="vchip tab" data-act="choice" data-key="gen.monthly_cap" aria-label="Monthly limit. Change">${B("spend:cap")}</button>.</span><span ${S("capNone")}>No monthly limit. <button class="vchip" data-act="choice" data-key="gen.monthly_cap">Set one</button></span></p>
        <div class="meter" ${S("capSet")} role="progressbar" aria-label="Spent this month"><i data-meter style="transform:scaleX(${val("gen.monthly_cap") ? Math.min(1, St.spent / val("gen.monthly_cap")) : 0})"></i></div>
        ${B("spend:cap2", "p", 'class="cap tab"')}</div>`,
    "ai.models_list": () => [["EmbeddingGemma 2", "Search by words and by example images", "388 MB", "Gemma terms"], ["YOLO26n", "Finds things in photos", "6 MB", "AGPL-3.0"], ["Face detection and matching", "YuNet and SFace", "12 MB", "Apache 2.0"], ["Text reading", "ML Kit, Latin and Devanagari", "18 MB", "ML Kit terms"], ["Segmentation", "EdgeTAM, for cutouts and touch selection", "7 MB", "Apache 2.0"]]
      .map((m) => `<div class="row" style="cursor:default"><div class="tx"><div class="lb">${m[0]}</div><div class="sb">${m[1]} · ${m[3]}</div></div><span class="size tab">${m[2]}</span></div>`).join("") + `<p class="foot">Removing models frees space; they download again when a feature needs them. Manage it in Storage & cache.</p>`,
    "gen.activity_list": () => [["Beach evening · on you", "OpenRouter · gemini-3.1-flash-image", "$0.04 · 18 s", "Today 10:24"], ["Linen shirt · ghost mannequin", "OpenRouter · gemini-3.1-flash-image", "$0.04 · 21 s", "Yesterday 19:02"], ["Diwali dinner · flat-lay", "Home server · flux.2-klein-4b", "Free · 44 s", "6 Oct"], ["Cancelled · Indigo kurta", "OpenRouter", "No charge", "5 Oct"]]
      .map((a) => `<div class="row" style="cursor:default;align-items:flex-start;padding-top:12px;padding-bottom:12px"><div class="tx"><div class="lb">${a[0]}</div><div class="sb">${a[1]}</div><div class="sb">${a[2]} · sent 3 cutouts${a[0].includes("on you") ? " and your reference" : ""}</div></div><span class="val">${a[3]}</span></div>`).join("") + `<div class="sec-gap"></div><div class="row danger" data-act="danger" data-key="gen.activity_clear" role="button" tabindex="0"><div class="tx"><div class="lb">Delete activity</div></div></div>`,
  };

  /* Providers (LumaReorderList): rows built once; order is synced by moving existing nodes */
  function provStatus(p) {
    if (p.kind === "local") return UI.eligible ? ["ready", "Ready · free · about 3 min · uses battery"] : ["none", "Can't make previews (needs 12 GB of memory)"];
    if (!p.enabled) return ["offline", "Turned off"];
    if (p.status === "ready") return ["ready", `${p.model.split("/").pop()} · Ready${p.balance ? " · " + p.balance : ""}`];
    if (p.status === "offline") return ["offline", `${p.base.replace(/^https?:\/\//, "").split("/")[0]} · Offline now`];
    if (p.status === "bad") return ["bad", "Key rejected · tap to fix"];
    return ["offline", "Not tested yet"];
  }
  function provRowHTML(p) {
    if (p.kind === "local") return `<div class="prov" data-act="provider" data-id="phone" role="button" tabindex="0"><span class="num" aria-hidden="true">${ic("phone", "s")}</span><div class="tx"><div class="lb">This phone</div><div class="sb"><span data-pdot="phone" class="st-dot ${provStatus(p)[0]}"></span>${B("pst:phone")}</div></div><span class="hdl" aria-hidden="true"></span></div>`;
    return `<div class="prov" data-key="gen.providers" data-act="provider" data-id="${p.id}" role="button" tabindex="0">
      <span class="num tab" aria-hidden="true">${B("pnum:" + p.id)}</span><div class="tx"><div class="lb">${esc(p.name)}${p.network === "lan" ? `<span class="tag">not encrypted</span>` : ""}</div><div class="sb"><span data-pdot="${p.id}" class="st-dot ${provStatus(p)[0]}"></span>${B("pst:" + p.id)}</div></div>
      <button class="hdl" data-act="drag" data-id="${p.id}" aria-label="Reorder ${esc(p.name)}. Use arrow keys.">${ic("drag")}</button></div>`;
  }
  function syncProviderOrder(vp) {
    const box = $("[data-providers]", vp); if (!box) return;
    const ids = remotes().map((p) => p.id), want = preferRemoteEff() ? ids.concat("phone") : ["phone"].concat(ids);
    const have = $$(".prov", box).map((r) => r.dataset.id).filter((id) => want.includes(id));
    if (want.join() === have.join()) return;
    want.forEach((id) => { const r = box.querySelector(`.prov[data-id="${id}"]`); if (r) box.appendChild(r); }); // moves nodes; nothing is rebuilt
  }
  function bindHandle(h) {
    const id = h.dataset.id;
    const move = (dir) => { const L = remotes(); const i = L.findIndex((p) => p.id === id), j = i + dir; if (j < 0 || j >= L.length) return; const all = St.providers; const a = all.indexOf(L[i]), b = all.indexOf(L[j]); [all[a], all[b]] = [all[b], all[a]]; requestRefresh(); announce(`${L[i].name} moved to position ${j + 1}`); };
    h.addEventListener("keydown", (k) => { if (k.key === "ArrowUp") { k.preventDefault(); move(-1); } if (k.key === "ArrowDown") { k.preventDefault(); move(1); } });
    h.addEventListener("pointerdown", (ev) => {
      ev.preventDefault(); ev.stopPropagation();
      const row = h.closest(".prov"), y0 = ev.clientY; row.classList.add("dragging"); h.setPointerCapture(ev.pointerId);
      let raf = 0, y = y0;
      const mv = (m) => { y = m.clientY; if (!raf) raf = requestAnimationFrame(() => { raf = 0; row.style.transform = `translateY(${y - y0}px) scale(1.02)`; }); };
      const up = (u) => { h.removeEventListener("pointermove", mv); h.removeEventListener("pointerup", up); cancelAnimationFrame(raf); raf = 0; row.classList.remove("dragging"); row.style.transform = ""; const steps = Math.round((u.clientY - y0) / 72); for (let i = 0; i < Math.abs(steps); i++) move(Math.sign(steps)); };
      h.addEventListener("pointermove", mv); h.addEventListener("pointerup", up);
    });
    h.addEventListener("click", (c) => c.stopPropagation());
  }

  /* ------------------------------------------------------------ check sequence: rows pre-rendered, updated in place */
  function checksHTML(n, id) {
    return `<div class="checks" data-checks="${id}" aria-live="polite" hidden>${Array.from({ length: n }, (_, i) => `<div class="ck-row" data-ck="${i}"><span class="ck-ic">${ic("check", "s ok-i")}<svg class="i s bad-i" viewBox="0 0 24 24" aria-hidden="true">${P.bang}</svg></span><div class="ck-t pend"><span class="ck-l"></span><small class="ck-s" hidden></small><span class="ck-x" hidden></span><div class="badges" hidden></div></div></div>`).join("")}</div>`;
  }
  function runChecks(box, steps, done) {
    box.hidden = false;
    const rows = $$(".ck-row", box);
    rows.forEach((r, i) => { r.hidden = i >= steps.length; r.querySelector(".ck-ic").className = "ck-ic"; r.querySelector(".ck-t").className = "ck-t pend"; if (steps[i]) setText(r.querySelector(".ck-l"), steps[i].run); r.querySelector(".ck-s").hidden = true; r.querySelector(".ck-x").hidden = true; r.querySelector(".badges").hidden = true; });
    let i = 0;
    const next = () => {
      if (i >= steps.length) { done && done(true); return; }
      const row = rows[i], s = steps[i];
      row.querySelector(".ck-ic").className = "ck-ic run"; row.querySelector(".ck-t").className = "ck-t";
      setTimeout(() => {
        const r = s.result();
        row.querySelector(".ck-ic").className = "ck-ic " + r.kind;
        setText(row.querySelector(".ck-l"), r.text);
        const sm = row.querySelector(".ck-s"); sm.hidden = !r.small; if (r.small) setText(sm, r.small);
        const x = row.querySelector(".ck-x");
        if (r.extra) { if (x.dataset.built !== r.extra) { x.innerHTML = r.extra; /* perf-lint: ok built once */ x.dataset.built = r.extra; } x.hidden = false; } // one small leaf, built only when first revealed
        const bd = row.querySelector(".badges");
        if (r.badges) { if (!bd.childElementCount) /* perf-lint: ok built once */ bd.innerHTML = r.badges.map((b) => `<span class="badge">${esc(b)}</span>`).join(""); bd.hidden = false; }
        if (r.kind === "fail") { for (let j = i + 1; j < rows.length; j++) rows[j].hidden = true; done && done(false, r); return; }
        i++; next();
      }, UI.reduce ? 250 : 650);
    };
    next();
  }
  function providerSteps(kind, host, outcome, custom) {
    return [
      { run: `Reaching ${host}…`, result: () => (outcome === "reach" ? { kind: "fail", text: `Can't reach ${host}`, small: "Check the address, or try again on another network." } : { kind: "ok", text: `Reached ${host}` }) },
      { run: "Checking the key…", result: () => (outcome === "key" ? { kind: "fail", text: "Key rejected", small: "Paste the key again, or make a new one with the provider." } : { kind: "ok", text: "Key accepted" }) },
      { run: kind === "openrouter" ? "Checking your balance…" : "Checking your account…", result: () => (kind !== "openrouter" ? { kind: "ok", text: kind === "openai" && !custom ? "Account found" : "Nothing to check", small: kind === "openai" && !custom ? "OpenAI asks you to verify your organisation before images work. If it hasn't, the first preview will say so." : "" } : outcome === "credit" ? { kind: "warn", text: "$0.40 remaining", small: "OpenRouter needs more than $1.00 for paid previews.", extra: `<a class="alink" href="https://openrouter.ai/settings/credits" target="_blank" rel="noopener">Add credit ${ic("ext", "s")}</a>` } : { kind: "ok", text: "$2.31 remaining" }) },
      { run: "Checking what it can do…", result: () => (custom ? { kind: "warn", text: "Makes images", small: "Can't tell yet whether it accepts several images.", extra: `<button class="tlink" style="padding:6px 0" data-act="paidprobe">Run a $0.01 test with sample images</button>` } : { kind: "ok", text: "Ready for outfit previews", badges: ["Makes images", "Edits images", "Several images"] }) },
    ];
  }

  /* ------------------------------------------------------------ dynamic pages */
  const DYN = {};
  DYN.provider = (e) => {
    const p = prov(e.params.id);
    if (!p) return `<p class="lead">This provider was removed.</p>`;
    if (p.kind === "local") {
      return `<p class="lead" ${S("elig")}>Makes previews on this phone. Free and private; about 3 minutes each, and it uses battery.</p>
        <p class="lead" ${S("inelig")}>This phone can't make previews itself. It needs 12 GB of memory and a passing speed check, which Gallery runs once.</p>
        <div class="sec-gap"></div><div ${S("elig")}><div class="row" data-key="provider.enabled" data-act="ptoggle" data-pswitch="phone" data-id="phone" role="switch" aria-checked="${p.enabled}" tabindex="0"><div class="tx"><div class="lb">Use this phone</div><div class="sb">Model: Z-Image Turbo, experimental</div></div>${sw("", p.enabled)}</div></div>
        <div class="row dis" ${S("inelig")}><div class="tx"><div class="lb">Speed check</div><div class="sb">Didn't pass on this phone · checked 2 Oct</div></div></div>`;
    }
    const id = p.id, https = p.base.startsWith("https://"), preset = p.kind !== "openai" || p.base.includes("api.openai.com");
    return `<p class="lead"><span data-pdot="${id}" class="st-dot ${provStatus(p)[0]}"></span>${B("pf:" + id + ".status")}</p>
      <h2 class="sec-t">Connection</h2>
      <div class="row" data-key="provider.base_url" ${preset ? 'style="cursor:default"' : 'data-act="ptext" data-field="base" role="button" tabindex="0"'}><div class="tx"><div class="lb">Address</div>${B("pf:" + id + ".base", "div", 'class="sb"')}</div><span class="tr" style="gap:6px;font:var(--type-caption)">${ic(https ? "lock" : "unlock", "s")}${https ? "Encrypted" : "Not encrypted"}</span></div>
      ${p.network === "lan" ? `<div class="row" data-key="provider.cleartext_ok" style="cursor:default"><div class="tx"><div class="lb">Server on my network</div><div class="sb">You confirmed it's yours on 2 Oct. Traffic isn't encrypted, so use it only at home.</div></div></div>` : ""}
      <div class="row" data-key="provider.api_key" data-act="ptext" data-field="key" role="button" tabindex="0"><div class="tx"><div class="lb">API key</div>${B("pf:" + id + ".key", "div", 'class="sb"')}<div class="inline-err" ${S("pkey:" + id)}>${ic("alert", "s")}<span>OpenRouter rejected this key at 14:02. Replace it, then test again.</span></div></div><span class="tr" style="color:var(--accent);font:500 14px/20px var(--font-sans)">${B("pf:" + id + ".keyact")}</span></div>
      <div class="row" data-key="provider.test" data-act="ptest" data-id="${id}" role="button" tabindex="0"><div class="tx"><div class="lb">Test connection</div>${B("pf:" + id + ".checked", "div", 'class="sb"')}</div></div>
      ${checksHTML(4, "p")}
      <h2 class="sec-t">Model</h2>
      <div class="row" data-key="provider.model" data-act="pmodel" data-id="${id}" role="button" tabindex="0"><div class="tx">${B("pf:" + id + ".model", "div", 'class="lb"')}<div class="badges"><span class="badge">Edits images</span><span class="badge">Several images</span><span class="badge">${p.kind === "openrouter" ? "about $0.04" : "Free"}</span></div></div><span class="tr">${ic("chev")}</span></div>
      <h2 class="sec-t">Limits</h2>
      <div class="row" data-key="provider.monthly_cap" data-act="pcap" data-id="${id}" role="button" tabindex="0"><div class="tx"><div class="lb">Limit for this provider</div>${B("pf:" + id + ".cap", "div", 'class="sb"')}</div></div>
      <div class="row" data-key="provider.enabled" data-act="ptoggle" data-pswitch="${id}" data-id="${id}" role="switch" aria-checked="${p.enabled}" tabindex="0"><div class="tx"><div class="lb">Use this provider</div><div class="sb">Off keeps it here without trying it</div></div>${sw("", p.enabled)}</div>
      <div class="sec-gap"></div>
      <div class="row danger" data-key="provider.remove" data-act="danger" data-id="${id}" role="button" tabindex="0"><div class="tx"><div class="lb">Remove provider</div><div class="sb">Deletes its key from this phone. Saved previews stay.</div></div></div>`;
  };

  const figure = (hue) => `<div class="ph photo" style="background:linear-gradient(170deg, hsl(${hue} 30% 78%), hsl(${hue + 14} 26% 60%))"><svg viewBox="0 0 60 80" style="position:absolute;inset:0;width:100%;height:100%" aria-hidden="true"><circle cx="30" cy="20" r="7" fill="hsl(${hue} 22% 38%)" opacity=".75"/><path d="M18 76c0-22 4-40 12-40s12 18 12 40z" fill="hsl(${hue} 22% 38%)" opacity=".6"/></svg>`;
  const SLOT_NAME = { full: "Full body", face: "Face close-up", angle: "Second angle" };
  DYN.reference = () => {
    const slot = (key, req) => `<div class="slot">
        <div class="slot-v" ${S("slot:" + key)}>${figure(key === "face" ? 32 : key === "angle" ? 40 : 24)}<span class="qbadge">${key === "face" ? "Face clear" : "Head to toe"}</span></div><div class="sl">${SLOT_NAME[key]}</div>${B("slotd:" + key, "div", 'class="sd"')}
          <div class="sa"><button data-act="refreplace" data-slot="${key}">Replace</button><button data-act="refremove" data-slot="${key}">Remove</button></div></div>
        <div class="slot-v" ${S("noslot:" + key)}><button class="ph empty" data-act="refadd" data-slot="${key}" aria-label="Add ${SLOT_NAME[key]}">${ic("plus")}</button><div class="sl">${SLOT_NAME[key]}</div><div class="sd">${req ? "Required" : "Optional"}</div></div></div>`;
    return `<div ${S("refNone")}><div class="empty-ref"><div class="fig">${ic("person")}</div><h2>No reference yet</h2>
        <p>Add a photo of you to see outfits on you. It's optional: collages, cutouts and flat-lays work without it.</p>
        <button class="btn pri" data-act="refadd" data-slot="full">${ic("plus", "s")}Add a reference</button></div></div>
      <div ${S("refAny")}><p class="lead">Used only when you choose to see an outfit on you.</p>
      <div class="slots" data-key="reference.slots">${slot("full", true)}${slot("face")}${slot("angle")}</div>
      <p class="foot" style="color:var(--error)" ${S("noFull")}>Outfits can't be shown on you without a full-body photo.</p>
      <div class="sec-gap"></div>
      ${rowHTML(BY["reference.include_default"])}${rowHTML(BY["reference.update_after"])}${rowHTML(BY["reference.uploaded"])}
      <div class="lockline">${ic("lock", "s")}<span>Stored privately on this phone, encrypted, and not backed up. Your original photos aren't changed or linked.</span></div>
      <div class="sec-gap"></div>${rowHTML(BY["reference.remove"])}</div>`;
  };

  DYN.storage = () => {
    const sz = (k) => `<span class="size tab" data-bind="sz:${k}" ${S("measured")}>${esc(gb(UI.stor[k]))}</span><span class="skel" style="width:44px" aria-hidden="true" ${S("unmeasured")}></span>`;
    const act = (what, label) => `<button class="btn txt sm" data-act="saction" data-what="${what}" data-needm ${UI.measured ? "" : "disabled"}>${label}</button>`;
    const row = (key, name, color, help, a) => `<div class="row" data-key="${key}" style="cursor:default"><span class="sw-i" style="background:${color}"></span><div class="tx"><div class="lb">${name}</div><div class="sb">${help}</div></div><div class="szcol">${sz(a[0])}${a[1] ? act(a[0], a[1]) : ""}</div></div>`;
    return `<div class="stor-h">${B("stor:head", "h1", 'class="h1 tab" style="margin:4px 0 0" aria-live="polite"')}<p>Your photos aren't counted here. They belong to their folders, not to Gallery.</p></div>
      <div class="sbarx-wrap"><div class="sbarx" aria-hidden="true" ${S("measured")}>${storSegs()}</div><span class="skel sbar-skel" aria-hidden="true" ${S("unmeasured")}></span></div>
      <h2 class="sec-t">What Gallery keeps</h2>
      ${row("storage.clear_thumbs", "Thumbnails", "var(--accent)", "Rebuilt as you scroll", ["thumbs", "Clear"])}
      ${row("storage.remove_models", "Models", "var(--secondary)", "Download again when a feature needs them", ["models", "Remove"])}
      ${row("storage.clear_previews", "Unsaved previews", "var(--selection-stroke)", "Previews you didn't save", ["previews", "Clear"])}
      ${row("storage.saved", "Saved previews", "var(--outline)", "Kept until you delete them in Wardrobe", ["saved", ""])}
      ${row("storage.rebuild_index", "Search and face index", "var(--success)", "Rebuilding takes about 2 hours while charging", ["index", "Rebuild"])}
      ${row("storage.diag", "Diagnostics", "var(--content)", "Never more than 8 MB", ["diag", ""])}
      <h2 class="sec-t">Still on this phone</h2>
      <div class="row" data-key="storage.empty_trash" style="cursor:default"><span class="sw-i" style="box-shadow:inset 0 0 0 1.5px var(--outline)"></span><div class="tx">${B("stor:trash", "div", 'class="lb tab"')}<div class="sb">Deleted photos use space until Trash empties itself</div></div><div class="szcol">${sz("trash")}<button class="btn txt sm" style="color:var(--error)" data-act="danger" data-key="storage.empty_trash" data-needm ${UI.measured ? "" : "disabled"} ${S("trashAny")}>Empty</button></div></div>
      <h2 class="sec-t">Limits</h2>${rowHTML(BY["storage.thumb_cap"])}${rowHTML(BY["storage.preview_cap"])}
      <p class="foot">Clearing never removes your photos.</p>`;
  };

  DYN["about.licenses"] = () => {
    const g = (t, rows) => `<h2 class="sec-t">${t}</h2>` + rows.map((r) => `<div class="row" data-act="license" data-name="${esc(r[0])}" data-lic="${esc(r[2])}" role="button" tabindex="0"><div class="tx"><div class="lb">${r[0]}</div><div class="sb">${r[1]} · ${r[2]}</div></div><span class="tr">${ic("chev")}</span></div>`).join("");
    return `<p class="lead">Gallery is built on work other people share. Each one keeps its own terms.</p>` +
      g("Fonts", [["Newsreader", "Production Type", "SIL Open Font License 1.1"], ["Figtree", "Erik Kennedy", "SIL Open Font License 1.1"]]) +
      g("Models", [["EmbeddingGemma 2", "Google", "Gemma Terms of Use"], ["YOLO26n", "Ultralytics", "AGPL-3.0"], ["YuNet and SFace", "OpenCV Zoo", "Apache 2.0"], ["EdgeTAM", "Meta", "Apache 2.0"], ["ML Kit text recognition", "Google", "ML Kit Terms"]]) +
      g("Code", [["AndroidX and Jetpack Compose", "Google", "Apache 2.0"], ["LiteRT", "Google", "Apache 2.0"], ["OkHttp", "Square", "Apache 2.0"], ["Tink", "Google", "Apache 2.0"], ["c2pa-android", "Content Authenticity Initiative", "Apache 2.0 or MIT"]]);
  };

  DYN.changed = () => {
    UI.resetRows = {};
    return `<div class="empty" ${S("chgNone")}><h3>Nothing changed</h3><p>Every setting is as Gallery set it up.</p></div>
      <div ${S("chgAny")}>${B("chg:lead", "p", 'class="lead"')}<div class="sec-gap"></div>` +
      changedAll().map((s) => `<div class="row" data-key="${s.k}" data-act="gotokey" role="button" tabindex="0" style="align-items:flex-start;padding-top:12px;padding-bottom:12px" ${S("rowreset:" + s.k)}><div class="tx"><div class="res-crumb">${esc(pathLabel(PAGE_OF[s.k]))}</div><div class="lb">${esc(s.l)}</div><div class="sb">Now ${B("rv:" + s.k)} · default ${esc(optLabel(s, defOf(s)))}</div></div><button class="btn sec sm" data-act="reset" data-key="${s.k}" aria-label="Reset ${esc(s.l)} to ${esc(optLabel(s, defOf(s)))}">Reset</button></div>`).join("") +
      `<div class="sec-gap"></div><div class="row danger" data-act="danger" data-key="about.reset_all" role="button" tabindex="0"><div class="tx">${B("chg:all", "div", 'class="lb"')}</div></div></div>`;
  };

  /* ------------------------------------------------------------ root (three directions) */
  const GROUPS = ["appearance", "library", "editing", "ai", "wardrobe", "privacy"];
  const groupRow = (pid) => `<div class="row" data-act="link" data-link="${pid}" data-key="group.${pid}" role="button" tabindex="0"><span class="well">${ic(PAGES[pid].icon)}</span><div class="tx"><div class="lb">${esc(PAGES[pid].title)}</div><div class="sb">${dot("pchg:" + pid)}${B("root:" + pid)}</div></div></div>`;
  const glance = () => `<div class="glance" aria-live="polite"><p>${B("gl:a")}${B("gl:b", "span", 'class="m tab"')}</p><div class="acts">
      <button class="tlink" data-act="link" data-link="changed" ${S("chgAny")}>${B("gl:chg")}</button>
      <button class="tlink" data-act="gotokey" data-key="ai.battery_floor" ${S("glWait")}>Change when it works</button>
      <button class="tlink" data-act="gotokey" data-key="gen.monthly_cap" ${S("glCap")}>Close to your preview limit</button></div></div>`;
  function rootBody() {
    if (prefs.dir === "B") return rootB();
    if (prefs.dir === "C") return rootC();
    return `${glance()}<div class="root-groups">${GROUPS.map(groupRow).join("")}</div><div class="sec-gap"></div>${groupRow("about")}`;
  }
  function rootB() {
    const az = SETTINGS.filter((x) => x.l && PAGE_OF[x.k] && !["info", "block"].includes(x.t) && !x.k.startsWith("provider.") && !x.k.startsWith("xlink") && !x.k.startsWith("labs") && x.k !== "about.labs").sort((a, b) => a.l.localeCompare(b.l));
    let last = "", out = "";
    az.forEach((x) => { const L = x.l[0].toUpperCase(); if (L !== last) { out += `<div class="az-l">${L}</div>`; last = L; } const showV = isStored(x) && !["list", "text", "secret"].includes(x.t); out += `<div class="row" data-act="gotokey" data-key="${x.k}" role="button" tabindex="0" style="min-height:48px"><div class="tx"><div class="lb" style="font-size:15px">${esc(x.l)}</div></div>${showV ? B("rv:" + x.k, "span", 'class="val"') : ""}</div>`; });
    const g = BY["appearance.grid_columns"];
    return `<h2 class="sec-t">Essentials</h2><div class="ess">${rowHTML(BY["appearance.theme"])}<div class="row stack" data-key="appearance.grid_columns">${tx(g)}${segHTML(g)}</div>${rowHTML(BY["ai.charging_only"])}${rowHTML(BY["privacy.diagnostics"])}${BLOCKS["gen.where"]()}</div>
      <h2 class="sec-t">Everything else, A to Z</h2>${out}`;
  }
  function rootC() {
    const place = (title, body, link, key) => `<div class="place" data-act="${key ? "gotokey" : "link"}" ${key ? `data-key="${key}"` : `data-link="${link}"`} role="button" tabindex="0"><h3>${title}</h3><p>${body}</p><div class="go">Open in Settings</div></div>`;
    return `<p class="lead" style="margin-top:20px">Most settings live where you use them. This page is the map, and the one place for the rest.</p><div class="sec-gap"></div>
      ${place("In All", "Photos per row, thumbnail shape, sort and sources are in View options, above the grid.", "appearance", "appearance.grid_columns")}
      ${place("When you edit or share", "Export format, crop guides and what sharing removes appear in the editor and in Share safely.", "editing")}
      ${place("Next to Create preview", "Providers, spending and your reference photo sit with Wardrobe previews.", "wardrobe")}
      <h2 class="sec-t">Only here</h2>${["ai", "privacy", "library"].map(groupRow).join("")}${groupRow("about")}`;
  }
  function rootHTML() {
    return `<section class="scr" data-page="root"><div class="content">
      <div class="root-head"><h1 class="display">Settings</h1></div>
      <div class="search" role="search">${ic("search")}<input id="q" type="search" placeholder="Search settings" aria-label="Search settings" autocomplete="off" enterkeyhint="search"><button class="ib" data-act="clearq" aria-label="Clear search" hidden>${ic("close", "s")}</button></div>
      <div id="root-body">${rootBody()}<p class="ver" style="padding-top:16px">Gallery 0.1.0</p></div>
      ${resultsShell()}
    </div></section>`;
  }

  /* ------------------------------------------------------------ search: one row per item built once, filtered with stable keys */
  const STOP = new Set("the a an to my me i of for in on is it how do does can change turn set setting settings make where what when use using want stop please".split(" "));
  let ITEMS = null;
  function searchItems() {
    if (ITEMS) return ITEMS;
    const items = SETTINGS.filter((s) => s.l && PAGE_OF[s.k] && !(s.t === "block" && !s.syn) && !s.k.startsWith("xlink") && s.k !== "reference.delete_previews")
      .map((s) => Object.assign({}, s, { sid: s.k, labs: s.k.startsWith("labs") }));
    const pages = Object.entries(PAGES).filter(([id]) => !["root", "provider", "changed"].includes(id)).map(([id, p]) => ({ sid: "page:" + id, k: "page:" + id, l: p.title, t: "page", page: id, syn: [], labs: id === "labs" }));
    ITEMS = items.concat(pages);
    ITEMS.forEach((it) => { // lowercase haystacks computed once, not per keystroke
      it._label = it.l.toLowerCase(); it._syn = (it.syn || []).join(" | ").toLowerCase();
      it._opts = (it.o || []).map((o) => String(o[1] || "")).join(" ").toLowerCase();
      it._sub = typeof it.sub === "string" ? it.sub.toLowerCase() : ""; it._why = (it.why || "").toLowerCase();
      it._path = it.t === "page" ? "" : pathLabel(PAGE_OF[it.k]).toLowerCase();
    });
    return ITEMS;
  }
  function resultsShell() {
    const rows = searchItems().map((it) => {
      if (it.t === "page") return `<div class="row" data-sid="${it.sid}" data-act="link" data-link="${it.page}" role="button" tabindex="0" hidden><div class="tx"><div class="res-crumb">${esc(pathLabel(PAGES[it.page].parent) || "Settings")}</div><div class="lb rl">${esc(it.l)}</div></div><span class="tr">${ic("chev")}</span></div>`;
      const showV = isStored(it) && !["list", "text", "secret", "switch"].includes(it.t);
      const trailing = it.t === "switch" && !it.avail ? `<span class="switch ${val(it.k) ? "on" : ""}" data-act="toggle" data-key="${it.k}" data-sw="${it.k}" role="switch" aria-checked="${!!val(it.k)}" aria-label="${esc(it.l)}" tabindex="0"><i></i></span>` : "";
      return `<div class="row" data-sid="${it.sid}" data-act="gotokey" data-key="${it.k}" role="button" tabindex="0" hidden><div class="tx"><div class="res-crumb">${esc(pathLabel(PAGE_OF[it.k]))}</div><div class="lb rl">${esc(it.l)}</div>${showV ? B("rv:" + it.k, "div", 'class="sb"') : ""}</div>${trailing}</div>`;
    }).join("");
    return `<div id="results" hidden><div class="res-h tab" aria-live="polite" id="res-n"></div><div class="res-list" id="res-list">${rows}</div>
      <div class="empty" id="res-none" hidden><h3>No setting matches “<span id="res-q"></span>”</h3><p>Try a simpler word, like one of these.</p><div class="chips">${["battery", "dark", "location", "API key", "storage"].map((w) => `<button class="chip" data-act="suggest" data-q="${w}">${w}</button>`).join("")}</div></div></div>`;
  }
  const reCache = new Map();
  const escRe = (t) => t.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
  const wordRe = (t) => { let r = reCache.get(t); if (!r) { r = new RegExp("(^|[^a-z0-9])" + escRe(t)); reCache.set(t, r); } return r; };
  function score(it, toks, q) {
    let sc = 0, hits = 0;
    for (const t of toks) {
      const re = wordRe(t); let h = 0;
      if (it._label.startsWith(t)) h = 12; else if (re.test(it._label)) h = 9; else if (it._label.includes(t)) h = 5;
      if (h < 7 && re.test(it._syn)) h = 7;
      if (h < 4 && re.test(it._opts)) h = 4;
      if (h < 2 && (re.test(it._path) || re.test(it._sub) || re.test(it._why))) h = 2;
      if (h) hits++; sc += h;
    }
    if (it._label.includes(q) || it._syn.includes(q)) sc += 10;
    return hits ? sc + hits * 3 + (it.t === "page" ? 1 : 0) : 0;
  }
  let searchRaf = 0, lastQ = null;
  function scheduleSearch() { if (!searchRaf) searchRaf = nextFrame(runSearch); }
  function runSearch() {
    searchRaf = 0;
    const scr = $("#vp .scr[data-page=root]"); if (!scr) return;
    const raw = $("#q", scr).value, q = raw.trim().toLowerCase();
    if (q === lastQ) return; lastQ = q;
    const active = !!q;
    setHidden($("#root-body", scr), active); setHidden($("#results", scr), !active); setHidden($("[data-act=clearq]", scr), !raw);
    const list = $("#res-list", scr);
    const toks = q.split(/[^a-z0-9.%$:]+/).filter((t) => t && !STOP.has(t));
    const ranked = active && toks.length ? searchItems().filter((it) => UI.labs || !it.labs).map((it) => [it, score(it, toks, q)]).filter((r) => r[1] > 0).sort((a, b) => b[1] - a[1] || (a[0].i || 999) - (b[0].i || 999)).slice(0, 12) : [];
    const rank = new Map(ranked.map((r, i) => [r[0].sid, i]));
    for (const row of list.children) { const r = rank.get(row.dataset.sid); setHidden(row, r === undefined); if (r !== undefined && row.style.order !== String(r)) row.style.order = String(r); }
    setText($("#res-n", scr), ranked.length ? `${ranked.length} ${ranked.length === 1 ? "result" : "results"}` : "");
    setHidden($("#res-none", scr), !active || ranked.length > 0); setText($("#res-q", scr), raw.trim());
    highlight(list, toks, rank);
  }
  function highlight(list, toks, rank) {
    if (!(window.CSS && CSS.highlights && window.Highlight)) return;
    const hl = new Highlight();
    if (rank.size) for (const row of list.children) {
      if (row.hidden) continue;
      const node = row.querySelector(".rl").firstChild; if (!node) continue;
      const text = node.data.toLowerCase();
      for (const t of toks) {
        if (t.length < 2) continue;
        const re = new RegExp("(^|[^a-z0-9])(" + escRe(t) + ")", "g"); let m;
        while ((m = re.exec(text))) { const start = m.index + m[1].length; const r = new Range(); r.setStart(node, start); r.setEnd(node, start + m[2].length); hl.add(r); }
      }
    }
    CSS.highlights.set("q", hl);
  }

  /* ------------------------------------------------------------ overlays: a sheet is a new surface, built once when it opens */
  let lastFocus = null;
  function closeOverlays() { $$(".scrim, .sheet, .dlg-wrap", $("#vp")).forEach((n) => n.remove()); }
  function openSheet({ title, sub = "", body, acts = "", label }) {
    closeSheet(true);
    lastFocus = document.activeElement;
    const vp = $("#vp");
    const scrim = document.createElement("div"); scrim.className = "scrim"; scrim.dataset.act = "closesheet";
    const sh = document.createElement("div"); sh.className = "sheet"; sh.setAttribute("role", "dialog"); sh.setAttribute("aria-modal", "true"); sh.setAttribute("aria-label", label || title);
    sh.innerHTML = `<div class="handle" aria-hidden="true"></div>${title ? `<h2>${esc(title)}</h2>` : ""}${sub ? `<p class="sh-sub">${sub}</p>` : ""}<div class="sh-body">${body}</div>${acts ? `<div class="sh-acts">${acts}</div>` : ""}`;
    vp.append(scrim, sh);
    requestAnimationFrame(() => { scrim.classList.add("show"); sh.classList.add("show"); const f = sh.querySelector("[aria-checked='true'], input:not([readonly]), button, [tabindex='0']"); f && f.focus({ preventScroll: true }); });
    return sh;
  }
  function closeSheet(instant) {
    const sh = $("#vp .sheet"), sc = $("#vp .scrim"); if (!sh) return;
    if (instant) { sh.remove(); sc && sc.remove(); return; }
    sh.classList.remove("show"); sh.classList.add("hide"); sc && sc.classList.remove("show");
    setTimeout(() => { sh.remove(); sc && sc.remove(); }, 220);
    if (lastFocus && document.body.contains(lastFocus)) lastFocus.focus({ preventScroll: true });
  }
  function confirmDlg({ title, body, confirm, destructive = true, check, icon = "trash" }) {
    return new Promise((res) => {
      lastFocus = document.activeElement;
      const w = document.createElement("div"); w.className = "dlg-wrap";
      let checked = check ? !!check.on : false;
      w.innerHTML = `<div class="scrim show" style="position:absolute"></div><div class="dlg" role="alertdialog" aria-modal="true" aria-labelledby="dlg-t">
        ${destructive ? `<div class="iw">${ic(icon)}</div>` : ""}<h3 id="dlg-t">${esc(title)}</h3><p>${body}</p>
        ${check ? `<div class="dchk" role="checkbox" aria-checked="${checked}" tabindex="0" data-c><span class="box">${ic("check", "s")}</span><span>${esc(check.label)}</span></div>` : ""}
        <div class="acts"><button class="btn sec" data-r="0">Cancel</button><button class="btn ${destructive ? "dest" : "pri"}" data-r="1">${esc(confirm)}</button></div></div>`;
      $("#vp").append(w);
      requestAnimationFrame(() => { w.querySelector(".dlg").classList.add("show"); w.querySelector('[data-r="0"]').focus(); });
      const c = w.querySelector("[data-c]");
      const flip = () => { checked = !checked; c.setAttribute("aria-checked", String(checked)); };
      if (c) { c.addEventListener("click", flip); c.addEventListener("keydown", (k) => { if (k.key === " " || k.key === "Enter") { k.preventDefault(); flip(); } }); }
      w.addEventListener("click", (ev) => { const b = ev.target.closest("[data-r]"); if (!b) return; w.remove(); if (lastFocus && document.body.contains(lastFocus)) lastFocus.focus(); res(b.dataset.r === "1" ? { checked } : null); });
      w.addEventListener("keydown", (k) => { if (k.key === "Escape") { w.remove(); res(null); } });
    });
  }
  let snackT;
  function snack(text, undo) {
    $$("#vp .snack").forEach((n) => n.remove()); clearTimeout(snackT);
    const s = document.createElement("div"); s.className = "snack"; s.setAttribute("role", "status");
    s.innerHTML = `<span class="st">${esc(text)}</span>${undo ? `<button class="btn txt sm" data-undo>Undo</button>` : ""}`;
    $("#vp").append(s); requestAnimationFrame(() => s.classList.add("show"));
    if (undo) s.querySelector("[data-undo]").addEventListener("click", () => { undo(); requestRefresh(); s.remove(); });
    snackT = setTimeout(() => { s.classList.remove("show"); setTimeout(() => s.remove(), 200); }, 6000);
  }
  function announce(t) { let a = $("#sr-live"); if (!a) { a = document.createElement("div"); a.id = "sr-live"; a.className = "sr"; a.setAttribute("aria-live", "polite"); document.body.append(a); } a.textContent = t; }

  function choiceSheet(s) {
    const v = val(s.k);
    const opts = s.o.map((o, i) => `<div class="opt" role="radio" tabindex="0" aria-checked="${o[0] === v}" data-act="pick" data-key="${s.k}" data-i="${i}"><span class="radio" aria-hidden="true"></span><div><div class="ol">${esc(o[1] || optLabel(s, o[0]))}${o[0] === defOf(s) ? `<span class="def">Default</span>` : ""}</div>${o[2] ? `<div class="od">${esc(o[2])}</div>` : ""}</div></div>`).join("");
    openSheet({ title: s.l, sub: s.why ? esc(s.why) : "", body: `<div role="radiogroup" aria-label="${esc(s.l)}">${opts}</div>` });
  }
  function moneySheet(s, onSave, current) {
    let v = current !== undefined ? current : val(s.k);
    const step = s.k === "gen.ask_above" ? 0.05 : 1;
    const presets = s.k === "gen.ask_above" ? [0.1, 0.25, 0.5, 1] : [null, 2, 5, 10, 20];
    const sh = openSheet({
      title: s.k === "gen.ask_above" ? "Ask before a preview costs more than" : s.l,
      sub: s.k === "gen.ask_above" ? "Previews below this go ahead without asking. Above it, you see the price first." : "Previews pause when you reach it. Nothing is charged past it.",
      body: `<div style="padding:8px 24px 4px"><div style="display:flex;align-items:center;justify-content:space-between;gap:12px">
          <button class="ib" data-m="-" aria-label="Less" style="box-shadow:inset 0 0 0 1px var(--outline)">${ic("minus")}</button>
          <output data-mv class="tab" style="font:var(--type-display);min-width:5ch;text-align:center">${money(v)}</output>
          <button class="ib" data-m="+" aria-label="More" style="box-shadow:inset 0 0 0 1px var(--outline)">${ic("plus")}</button></div>
          <div class="chips" style="margin-top:16px" role="radiogroup" aria-label="Presets">${presets.map((p) => `<button class="chip" role="radio" aria-checked="${p === v}" data-mp="${p}">${p === null ? "No limit" : money(p)}${p === defOf(s) ? " · default" : ""}</button>`).join("")}</div></div>`,
      acts: `<button class="btn sec" data-act="closesheet">Cancel</button><button class="btn pri" data-msave>Save</button>`,
    });
    const out = sh.querySelector("[data-mv]");
    const upd = () => { setText(out, money(v)); sh.querySelectorAll("[data-mp]").forEach((b) => setAttr(b, "aria-checked", String(b.dataset.mp === String(v)))); };
    sh.addEventListener("click", (ev) => {
      const m = ev.target.closest("[data-m]"), p = ev.target.closest("[data-mp]");
      if (m) { const base = v == null ? 0 : v; v = Math.max(step, Math.round((base + (m.dataset.m === "+" ? step : -step)) * 100) / 100); upd(); }
      if (p) { v = p.dataset.mp === "null" ? null : Number(p.dataset.mp); upd(); }
      if (ev.target.closest("[data-msave]")) { (onSave || ((x) => { St.values[s.k] = x; }))(v); closeSheet(); requestRefresh(); }
    });
  }
  function fieldSheet({ title, label, value = "", secret, placeholder = "", help = "", onSave, validate }) {
    const sh = openSheet({
      title,
      body: `<div class="field"><label for="fs">${esc(label)}</label><div class="inp"><input id="fs" ${secret ? 'type="password"' : 'type="text"'} value="${esc(value)}" placeholder="${esc(placeholder)}" autocomplete="off" spellcheck="false">${secret ? `<button class="ib" data-show-pw aria-label="Show">${ic("eye", "s")}</button>` : ""}</div><div class="help">${esc(help)}</div><div class="err" data-err></div></div>`,
      acts: `<button class="btn sec" data-act="closesheet">Cancel</button><button class="btn pri" data-fsave>Save</button>`,
    });
    const inp = sh.querySelector("#fs");
    setTimeout(() => inp.focus(), 60);
    sh.addEventListener("click", (ev) => {
      if (ev.target.closest("[data-show-pw]")) inp.type = inp.type === "password" ? "text" : "password";
      if (ev.target.closest("[data-fsave]")) { const e = validate && validate(inp.value.trim()); if (e) { setText(sh.querySelector("[data-err]"), e); return; } onSave(inp.value.trim()); closeSheet(); requestRefresh(); }
    });
  }

  /* add provider: one form, every field built once; format changes only toggle visibility and values */
  const FORMATS = [["openai", "OpenAI-compatible"], ["openrouter", "OpenRouter"], ["gemini", "Gemini"]];
  const SCHEMA = {
    openai: ["Your server should accept <code>POST /images/generations</code> and <code>POST /images/edits</code> (multipart <code>image[]</code>) and return <code>b64_json</code>.", "OpenAI Images guide", "https://developers.openai.com/api/docs/guides/image-generation"],
    openrouter: ["Uses the OpenRouter Images API. Gallery checks which inputs each model accepts before sending anything.", "OpenRouter image docs", "https://openrouter.ai/docs/guides/overview/multimodal/image-generation"],
    gemini: ["Uses Gemini's <code>generateContent</code> with images sent inline. Up to 14 references, depending on the model.", "Gemini image generation", "https://ai.google.dev/gemini-api/docs/image-generation"],
  };
  const BASE = { openrouter: "https://openrouter.ai/api/v1", gemini: "https://generativelanguage.googleapis.com/v1beta", openaiPreset: "https://api.openai.com/v1" };
  function netClass(url) {
    const m = /^(https?):\/\/([^/:]+)/i.exec(url || ""); if (!m) return { ok: false, err: url ? "Enter an address that starts with https://" : "" };
    const scheme = m[1].toLowerCase(), host = m[2];
    const local = /^(localhost|127\.0\.0\.1|\[::1\])$/i.test(host);
    const lan = /^(10\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.|100\.(6[4-9]|[7-9]\d|1[01]\d|12[0-7])\.)/.test(host) || /\.local$/i.test(host);
    if (scheme === "https") return { ok: true, cls: "https", host };
    if (local) return { ok: true, cls: "localhost", host };
    if (lan) return { ok: true, cls: "lan", host };
    return { ok: false, err: "Use https:// for servers on the internet. Plain http:// works only on your own network.", host };
  }
  function addState() {
    const A = UI.add, custom = A.fmt === "openai" && A.preset === "custom";
    const url = A.fmt === "openai" ? (custom ? A.url : BASE.openaiPreset) : BASE[A.fmt];
    const nc = netClass(url), keyOptional = custom && (nc.cls === "lan" || nc.cls === "localhost");
    return { A, custom, url, nc, keyOptional, canTest: nc.ok && (!!A.key || keyOptional) && (nc.cls !== "lan" || A.lanOk) };
  }
  function addProviderSheet() {
    UI.add = { fmt: "openrouter", preset: "openai", name: "", url: "", key: "", edits: false, several: false, lanOk: false, tested: false };
    const box = (attr, label, sub) => `<div class="row" ${attr} role="checkbox" aria-checked="false" tabindex="0" style="padding:4px 24px"><span class="box">${ic("check", "s")}</span><div class="tx"><div class="lb" style="font-size:15px">${label}</div>${sub ? `<div class="sb">${sub}</div>` : ""}</div></div>`;
    const body = `
      <div style="padding:4px 24px 8px"><div class="seg" role="radiogroup" aria-label="API format" data-afseg><span class="thumb" style="width:calc((100% - 6px) / 3);transform:translateX(100%)"></span>${FORMATS.map((f) => `<button role="radio" aria-checked="${f[0] === "openrouter"}" data-af="${f[0]}">${f[1]}</button>`).join("")}</div></div>
      ${FORMATS.map((f) => `<div class="note" data-afshow="${f[0]}" ${f[0] === "openrouter" ? "" : "hidden"}>${SCHEMA[f[0]][0]}<br><a href="${SCHEMA[f[0]][2]}" target="_blank" rel="noopener">${SCHEMA[f[0]][1]} ${ic("ext", "s")}</a></div>`).join("")}
      <div style="padding:4px 24px" data-afshow="openai" hidden><div class="chips" role="radiogroup" aria-label="Server">${[["openai", "OpenAI"], ["custom", "My own server"]].map((p) => `<button class="chip" role="radio" aria-checked="${p[0] === "openai"}" data-ap="${p[0]}">${p[1]}</button>`).join("")}</div></div>
      <div class="field" data-custom hidden><label for="a-name">Name</label><div class="inp"><input id="a-name" data-af-in="name" placeholder="Home server"></div></div>
      <div class="field"><label for="a-url">Address</label><div class="inp"><input id="a-url" data-af-in="url" value="${BASE.openrouter}" readonly placeholder="http://192.168.1.20:8188/v1" spellcheck="false"></div><div class="help" data-urlhelp>Encrypted</div><div class="err" data-urlerr hidden></div></div>
      <div class="lan" data-lan hidden><div style="font:500 14px/20px var(--font-sans)">This is a server on your network</div><div class="seg-desc" style="margin-top:2px">It isn't encrypted, so anyone on the same Wi-Fi could see what's sent. Gallery asks once.</div><div class="dchk" role="checkbox" aria-checked="false" tabindex="0" data-alan><span class="box">${ic("check", "s")}</span><span>It's mine. Use it without encryption.</span></div></div>
      <div class="field"><label for="a-key" data-keylabel>API key</label><div class="inp"><input id="a-key" type="password" data-af-in="key" placeholder="sk-or-v1-…" autocomplete="off" spellcheck="false"><button class="ib" data-akshow aria-label="Show key">${ic("eye", "s")}</button></div><div class="help">Stored encrypted on this phone. Never in backups or logs.</div></div>
      <div data-custom hidden>${box('data-acb="edits"', "Server edits images")}${box('data-acb="several"', "Accepts several images", "Outfits need it")}</div>
      <div style="margin:4px 8px">${checksHTML(4, "add")}</div>`;
    const sh = openSheet({ title: "Add provider", body, acts: `<button class="btn sec" data-atest disabled>Test connection</button><button class="btn pri" data-asave disabled>Add provider</button>` });
    bindAdd(sh);
  }
  function syncAdd(sh) {
    const { A, custom, url, nc, keyOptional, canTest } = addState();
    setTransform(sh.querySelector("[data-afseg] .thumb"), `translateX(${FORMATS.findIndex((f) => f[0] === A.fmt) * 100}%)`);
    $$("[data-af]", sh).forEach((b) => setAttr(b, "aria-checked", String(b.dataset.af === A.fmt)));
    $$("[data-afshow]", sh).forEach((n) => setHidden(n, n.dataset.afshow !== A.fmt));
    $$("[data-ap]", sh).forEach((b) => setAttr(b, "aria-checked", String(b.dataset.ap === A.preset)));
    $$("[data-custom]", sh).forEach((n) => setHidden(n, !custom));
    const u = sh.querySelector("#a-url");
    if (custom) { if (u.readOnly) { u.readOnly = false; u.value = A.url; } } else { if (!u.readOnly) u.readOnly = true; if (u.value !== url) u.value = url; }
    const err = custom && nc.err;
    setHidden(sh.querySelector("[data-urlerr]"), !err); setText(sh.querySelector("[data-urlerr]"), err || "");
    setHidden(sh.querySelector("[data-urlhelp]"), !!err);
    setText(sh.querySelector("[data-urlhelp]"), nc.cls === "https" ? "Encrypted" : nc.cls === "localhost" ? "This phone · not encrypted, stays on the phone" : nc.cls === "lan" ? "Your network · not encrypted" : "");
    setHidden(sh.querySelector("[data-lan]"), nc.cls !== "lan");
    setAttr(sh.querySelector("[data-alan]"), "aria-checked", String(A.lanOk));
    $$("[data-acb]", sh).forEach((r) => setAttr(r, "aria-checked", String(!!A[r.dataset.acb])));
    setText(sh.querySelector("[data-keylabel]"), keyOptional ? "API key (optional)" : "API key");
    setAttr(sh.querySelector("#a-key"), "placeholder", A.fmt === "openrouter" ? "sk-or-v1-…" : A.fmt === "gemini" ? "From Google AI Studio" : "sk-…");
    const t = sh.querySelector("[data-atest]"); if (!t.dataset.busy) t.disabled = !canTest;
    sh.querySelector("[data-asave]").disabled = !A.tested;
  }
  function bindAdd(sh) {
    let raf = 0;
    const sync = () => { if (!raf) raf = requestAnimationFrame(() => { raf = 0; syncAdd(sh); }); };
    sh.addEventListener("input", (ev) => { const f = ev.target.dataset.afIn; if (!f || ev.target.readOnly) return; UI.add[f] = ev.target.value; UI.add.tested = false; sync(); });
    sh.addEventListener("click", (ev) => {
      const A = UI.add, t = ev.target;
      const af = t.closest("[data-af]"); if (af) { A.fmt = af.dataset.af; A.tested = false; sync(); return; }
      const ap = t.closest("[data-ap]"); if (ap) { A.preset = ap.dataset.ap; A.tested = false; sync(); return; }
      if (t.closest("[data-alan]")) { A.lanOk = !A.lanOk; sync(); return; }
      const cb = t.closest("[data-acb]"); if (cb) { A[cb.dataset.acb] = !A[cb.dataset.acb]; sync(); return; }
      if (t.closest("[data-akshow]")) { const k = sh.querySelector("#a-key"); k.type = k.type === "password" ? "text" : "password"; return; }
      const tb = t.closest("[data-atest]");
      if (tb) {
        const { custom, nc } = addState();
        tb.disabled = true; tb.dataset.busy = "1";
        runChecks(sh.querySelector('[data-checks="add"]'), providerSteps(A.fmt, nc.host, UI.outcome, custom), (ok) => { A.tested = ok; delete tb.dataset.busy; setText(tb, ok ? "Test again" : "Try again"); sync(); });
        return;
      }
      if (t.closest("[data-asave]")) {
        const { custom, url, nc } = addState();
        const name = A.fmt === "openai" && !custom ? "OpenAI" : custom ? A.name || "My server" : FORMATS.find((f) => f[0] === A.fmt)[1];
        const p = { id: "p" + Date.now(), name, kind: A.fmt, base: url, key: A.key ? A.key.slice(0, 6) + "••••••••" + A.key.slice(-4) : "", model: A.fmt === "gemini" ? "gemini-3.1-flash-image" : A.fmt === "openrouter" ? "google/gemini-3.1-flash-image" : custom ? "default" : "gpt-image-2", status: "ready", network: nc.cls, enabled: true, checked: "Just now", balance: A.fmt === "openrouter" ? "$2.31 left" : "" };
        St.providers.splice(St.providers.findIndex((x) => x.kind === "local"), 0, p);
        const list = $("#vp [data-providers]");
        if (list) { list.insertAdjacentHTML("beforeend", provRowHTML(p)); const h = list.querySelector(`.hdl[data-id="${p.id}"]`); if (h) bindHandle(h); } // one new node; nothing rebuilt // perf-lint: ok adds the one new provider row
        UI.add = null; closeSheet(); requestRefresh(); snack(`Added ${p.name}. It's tried after your other providers.`);
      }
    });
    sh.addEventListener("keydown", (k) => { if ((k.key === " " || k.key === "Enter") && k.target.matches("[data-alan],[data-acb]")) { k.preventDefault(); k.target.click(); } });
  }

  function disclosureSheet() {
    const inc = val("reference.include_default") && St.ref.full;
    const th = (bg, label) => `<div style="display:grid;gap:4px;justify-items:center;font:var(--type-caption);color:var(--secondary)"><span class="photo" style="width:64px;height:64px;border-radius:10px;background:${bg};box-shadow:inset 0 0 0 1px var(--divider)"></span>${label}</div>`;
    openSheet({
      title: "What gets uploaded",
      body: `<div style="display:flex;gap:10px;padding:8px 24px 12px">${th(photo(2), "Shirt")}${th(photo(4), "Jeans")}${th(photo(7), "Sandals")}${inc ? th("linear-gradient(170deg, hsl(24 30% 78%), hsl(38 26% 60%))", "You") : ""}</div>
        ${[["What", `The item cutouts${inc ? ", and your reference photo when you include it" : ""}. Resized to ${val("gen.upload_size")} px, with no location, camera details or file names.`], ["To whom", "Only the provider you choose for that preview. They may keep it under their own policy, which Gallery shows before your first preview with them."], ["Why", "The reference lets the preview show the outfit on you. Without it, only the clothes are sent."], ["Never", "Other photos, the photos the clothes came from, album names, people's names, places or text from your library."]].map((r) => `<div class="row" style="cursor:default;align-items:flex-start;padding:10px 24px"><div class="tx"><div class="lb" style="font-size:15px">${r[0]}</div><div class="sb">${r[1]}</div></div></div>`).join("")}`,
      acts: `<button class="btn pri" data-act="closesheet">Done</button>`,
    });
  }

  /* model sheet: all options built once; filters toggle hidden and CSS order (stable keys) */
  function modelSheet(p) {
    const models = p.kind === "openrouter"
      ? [["google/gemini-3.1-flash-image", ["Edits images", "Several images"], 0.04, "~20 s", true], ["openai/gpt-image-2", ["Edits images", "Several images"], 0.17, "~45 s"], ["black-forest-labs/flux.2-pro", ["Edits images", "Several images"], 0.06, "~25 s"], ["bytedance-seed/seedream-4.5", ["Edits images", "Several images"], 0.03, "~30 s"], ["stability/sd-3.5-large", ["Text only"], 0.07, "~15 s", false, "Can't use your clothes, only words"]]
      : [[p.model, ["Edits images", "Several images"], 0, "~40 s", true]];
    const F = { edits: false, several: false, cheap: false };
    const sh = openSheet({
      title: "Model",
      body: `<div class="chips" style="padding:4px 24px 8px">${[["edits", "Edits images"], ["several", "Several images"], ["cheap", "Cheapest first"]].map((c) => `<button class="chip" aria-pressed="false" data-mf="${c[0]}">${c[1]}</button>`).join("")}</div>
        <div role="radiogroup" aria-label="Model" style="display:flex;flex-direction:column">${models.map((m, i) => `<div class="opt" role="radio" tabindex="0" data-mi="${i}" aria-checked="${m[0] === p.model}" ${m[5] ? 'aria-disabled="true" style="opacity:.6;cursor:default"' : `data-mpick="${esc(m[0])}"`}><span class="radio" aria-hidden="true"></span><div><div class="ol" style="font-size:15px">${esc(m[0])}</div><div class="od">${m[2] ? "about " + money(m[2]) : "Free"} · ${m[3]}${m[4] ? " · Recommended for outfit previews" : ""}${m[5] ? " · " + m[5] : ""}</div><div class="badges">${m[1].map((b) => `<span class="badge">${b}</span>`).join("")}</div></div></div>`).join("")}</div>`,
    });
    const order = models.map((m, i) => i).sort((a, b) => models[a][2] - models[b][2]);
    sh.addEventListener("click", (ev) => {
      const f = ev.target.closest("[data-mf]");
      if (f) {
        F[f.dataset.mf] = !F[f.dataset.mf]; f.classList.toggle("on", F[f.dataset.mf]); setAttr(f, "aria-pressed", String(F[f.dataset.mf]));
        $$("[data-mi]", sh).forEach((o) => { const m = models[Number(o.dataset.mi)]; setHidden(o, (F.edits && !m[1].includes("Edits images")) || (F.several && !m[1].includes("Several images"))); o.style.order = F.cheap ? String(order.indexOf(Number(o.dataset.mi))) : ""; });
        return;
      }
      const m = ev.target.closest("[data-mpick]"); if (m) { p.model = m.dataset.mpick; $$("[data-mi]", sh).forEach((o) => setAttr(o, "aria-checked", String(o === m))); closeSheet(); requestRefresh(); }
    });
  }

  function rowMenu(s) {
    const chg = isChanged(s);
    openSheet({
      title: s.l,
      sub: `Now ${esc(optLabel(s, val(s.k)))} · default ${esc(optLabel(s, defOf(s)))}`,
      body: `${s.why ? `<p class="lead" style="margin:0 24px 8px">${esc(s.why)}</p>` : ""}
        <div class="opt" role="button" tabindex="0" ${chg ? 'data-act="reset" data-key="' + s.k + '"' : 'aria-disabled="true" style="opacity:.5;cursor:default"'}><span class="tr">${ic("reset")}</span><div><div class="ol">Reset to default</div><div class="od">${chg ? "Back to " + esc(optLabel(s, defOf(s))) : "Already the default"}</div></div></div>`,
    });
  }
  function pageMenu(pid) {
    const list = SETTINGS.filter((s) => PAGE_OF[s.k] === pid && isChanged(s));
    openSheet({
      title: pageTitle(pid, cur().params),
      body: `<div class="opt" role="button" tabindex="0" ${list.length ? `data-act="resetpage" data-page="${pid}"` : 'aria-disabled="true" style="opacity:.5;cursor:default"'}><span class="tr">${ic("reset")}</span><div><div class="ol">Reset this page</div><div class="od">${list.length ? list.map((s) => esc(s.l)).join(", ") : "Nothing here is changed"}</div></div></div>
        <div class="opt" role="button" tabindex="0" data-act="tosearch"><span class="tr">${ic("search")}</span><div><div class="ol">Search settings</div></div></div>`,
    });
  }

  /* ------------------------------------------------------------ callers (deep-link sources, simplified surfaces) */
  const tiles3 = () => `<div style="display:grid;grid-template-columns:repeat(3,1fr);gap:10px;padding:12px 16px">${[1, 4, 7].map((i, n) => `<div style="display:grid;gap:6px"><span class="photo" style="aspect-ratio:1;border-radius:12px;background:${photo(i)}"></span><span style="font:var(--type-caption);color:var(--secondary)">${["Linen shirt", "Indigo jeans", "Tan sandals"][n]}</span></div>`).join("")}</div>`;
  const callerFrame = (title, body, serif = true) => `<section class="scr caller" data-page="caller"><header class="appbar"><button class="ib" data-act="back" aria-label="Back">${ic("back")}</button><div class="ttl" style="opacity:1;transform:none;${serif ? "font:var(--type-title)" : ""}">${title}</div></header><div class="content" style="padding-bottom:24px"><p class="cap-l">Elsewhere in Gallery. Tap the shortcut to land on the setting.</p>${body}</div></section>`;
  const CALLERS = {
    queued: { label: "Queued preview chip › Change", sub: "Lands on Send queued previews", html: () => callerFrame("Beach evening", `${tiles3()}<div style="padding:8px 16px"><span class="chipq">${ic("wifi", "s")}Preview queued · waits for Wi-Fi<button class="btn txt sm" data-act="trigger" data-id="queued">Change</button></span></div><p class="foot" style="margin-top:12px">The collage is saved. The preview sends when you're on Wi-Fi.</p>`), go: () => deep("gen", { hl: "gen.queue_network", from: "Beach evening" }) },
    notif: { label: "Indexing notification › Only while charging", sub: "Applies it, then shows where it lives", html: () => callerFrame("Notifications", `<div class="notif"><div class="nh">${ic("ai", "s")}Gallery · now</div><div class="nt">Understanding your photos</div><div class="nb">312 left · keeps going on battery above ${val("ai.battery_floor")}%</div><div class="na"><button class="btn txt sm">Pause</button><button class="btn txt sm" data-act="trigger" data-id="notif">Only while charging</button></div></div>`, false), go: () => { const was = val("ai.charging_only"); St.values["ai.charging_only"] = true; deep("ai.understanding", { hl: "ai.charging_only", from: "Notifications", onShow: () => snack("Now works only while charging", () => { St.values["ai.charging_only"] = was; }) }); } },
    key: { label: "Generation choice › Key rejected", sub: "Lands on the provider's API key", html: () => callerFrame("Create preview", `<div class="card" style="margin-top:16px"><div style="display:flex;gap:10px;align-items:flex-start;color:var(--error)">${ic("alert")}<div style="color:var(--content)"><h3>OpenRouter rejected the key.</h3><p>Nothing was sent. Your collage is saved.</p></div></div><div style="display:flex;gap:8px;flex-wrap:wrap"><button class="btn pri" data-act="trigger" data-id="key">Open provider settings</button><button class="btn sec">Cancel</button></div></div>`), go: () => { const p = prov("openrouter"); if (p) { p.status = "bad"; p.err = true; } deep("provider", { id: "openrouter", hl: "provider.api_key", from: "Create preview" }); } },
    cost: { label: "Cost check › Change limit", sub: "Lands on the ask threshold", html: () => callerFrame("Create preview", `<div class="card" style="margin-top:16px"><h3>This preview costs about $0.38</h3><p>That's more than ${money(val("gen.ask_above"))}, so Gallery is checking with you first.</p><div style="display:flex;gap:8px;flex-wrap:wrap"><button class="btn pri">Generate anyway</button><button class="btn sec" data-act="trigger" data-id="cost">Change limit</button></div></div>`), go: () => deep("gen", { hl: "gen.ask_above", from: "Create preview" }) },
    refsheet: { label: "Reference sheet › Manage in settings", sub: "Lands on Reference photo (screen 23)", html: () => callerFrame("New outfit", `${tiles3()}<div class="card"><div style="display:flex;gap:12px;align-items:center;margin-bottom:8px"><span class="photo" style="width:44px;height:44px;border-radius:50%;background:linear-gradient(170deg,hsl(24 30% 78%),hsl(38 26% 60%))"></span><div><div style="font:500 16px/22px var(--font-sans)">You · reference</div><div class="seg-desc">Full body · 12 Mar 2026</div></div></div><button class="btn txt sm" style="padding:0">Change</button><button class="btn txt sm">What's uploaded</button><br><button class="btn sec" style="margin-top:8px" data-act="trigger" data-id="refsheet">Manage in settings</button></div>`), go: () => deep("reference", { hl: "reference.include_default", from: "New outfit" }) },
    allview: { label: "All › View options › More", sub: "Lands on Photos per row", html: () => callerFrame("All", `<div style="display:grid;grid-template-columns:repeat(${val("appearance.grid_columns")},1fr);gap:4px;padding:0 8px">${Array.from({ length: val("appearance.grid_columns") * 3 }, (_, i) => `<span class="photo" style="aspect-ratio:1;border-radius:8px;background:${photo(i)}"></span>`).join("")}</div><div class="card"><h3>View options</h3><p>${val("appearance.grid_columns")} per row · ${optLabel(BY["library.sort"], val("library.sort"))} · all sources</p><button class="btn sec" data-act="trigger" data-id="allview">More in Settings</button></div>`), go: () => deep("appearance", { hl: "appearance.grid_columns", from: "All" }) },
    aiinfo: { label: "Viewer › Details › AI info", sub: "Lands on Mark AI images in the grid", html: () => callerFrame("Details", `<div class="card"><h3>AI info</h3><p>Made with AI. Content Credentials from OpenAI, signature valid. Tool: ChatGPT. Signed 3 Oct 2026.</p><button class="btn txt sm" style="padding:0">Show evidence</button><br><button class="btn sec" style="margin-top:8px" data-act="trigger" data-id="aiinfo">AI info settings</button></div>`), go: () => deep("ai.provenance", { hl: "ai.prov_marker", from: "Details" }) },
    coverage: { label: "Search › coverage line", sub: "Lands on the battery threshold", html: () => callerFrame("Search", `<div class="search" style="margin-top:4px">${ic("search")}<span style="color:var(--content)">Asha in a white shirt at the beach</span></div><div class="row" style="cursor:default"><div class="tx"><div class="lb tab" style="font-size:15px">${fmt(St.index.done)} of ${fmt(St.index.total)} photos searched</div><div class="sb">The rest wait for a charger</div></div><button class="btn txt sm" data-act="trigger" data-id="coverage">Change</button></div>`), go: () => deep("ai.understanding", { hl: "ai.battery_floor", from: "Search" }) },
  };

  /* ------------------------------------------------------------ mount */
  function mount(scr) {
    mountBattery(scr);
    $$(".hdl[data-id]", scr).forEach(bindHandle);
    const q = scr.querySelector("#q");
    if (q) {
      lastQ = null;
      q.addEventListener("input", scheduleSearch);
      q.addEventListener("keydown", (k) => { if (k.key === "Escape") { q.value = ""; scheduleSearch(); } if (k.key === "Enter") { const f = $("#res-list > .row:not([hidden])", scr); if (f) f.click(); } });
    }
  }

  /* ------------------------------------------------------------ events */
  let pressT = null, suppress = false;
  const phone = $("#phone");
  const longPressable = (row) => { const s = row && BY[row.dataset.key]; return s && isStored(s) && !["list", "text", "secret"].includes(s.t) ? s : null; };
  phone.addEventListener("pointerdown", (ev) => {
    const row = ev.target.closest(".row[data-key]");
    if (!row || ev.target.closest(".seg, .batt, .switch[data-act], button, .themes")) return;
    const s = longPressable(row); if (!s) return;
    pressT = setTimeout(() => { suppress = true; rowMenu(s); }, 520); // perf-lint: ok one long-press opens one sheet; openSheet() removes any previous sheet
  });
  ["pointerup", "pointercancel", "pointerleave"].forEach((t) => phone.addEventListener(t, () => clearTimeout(pressT)));
  phone.addEventListener("pointermove", () => clearTimeout(pressT), { passive: true });
  phone.addEventListener("contextmenu", (ev) => { const s = longPressable(ev.target.closest(".row[data-key]")); if (s) { ev.preventDefault(); rowMenu(s); } });
  phone.addEventListener("keydown", (k) => {
    if (k.key === "Escape") { if ($("#vp .sheet")) closeSheet(); else if (cur().page !== "root") back(); return; }
    if ((k.key === "Enter" || k.key === " ") && k.target.matches("[role=button], [role=switch], [role=radio].opt, .row[data-act]") && !k.target.matches("input, button")) { k.preventDefault(); k.target.click(); }
  });

  phone.addEventListener("click", async (ev) => {
    if (suppress) { suppress = false; ev.preventDefault(); return; }
    const el = ev.target.closest("[data-act]"); if (!el || !phone.contains(el)) return;
    const act = el.dataset.act, k = el.dataset.key, s = BY[k];
    switch (act) {
      case "back": back(); break;
      case "closesheet": closeSheet(); break;
      case "crumb": { const anc = el.dataset.page === "root" ? [] : ancestors(el.dataset.page); const ci = UI.stack.findIndex((x) => x.page === "caller"); UI.stack = ci >= 0 ? UI.stack.slice(0, ci + 1).concat({ page: "root", params: {} }) : [{ page: "root", params: {} }]; anc.forEach((p) => UI.stack.push({ page: p, params: {} })); render("pop"); break; }
      case "link": closeSheet(true); go(el.dataset.link, el.dataset.target ? { hl: el.dataset.target } : {}); break;
      case "gotokey": { const pg = PAGE_OF[k]; if (!pg) break; const anc = ancestors(pg); UI.stack = [{ page: "root", params: {} }].concat(anc.slice(0, -1).map((p) => ({ page: p, params: {} }))); go(pg, Object.assign({ hl: k }, pg === "provider" ? { id: "openrouter" } : {})); break; }
      case "toggle": {
        if (el.getAttribute("aria-disabled") === "true" || disabledReason(s)) break;
        St.values[k] = !val(k);
        if (k === "appearance.haptics" && val(k) && navigator.vibrate) try { navigator.vibrate(6); } catch (_) { /* no-op */ }
        announce(`${s.l} ${val(k) ? "on" : "off"}`); requestRefresh();
        break;
      }
      case "seg": St.values[k] = s.o[Number(el.dataset.i)][0]; requestRefresh(); break;
      case "choice": if (s.t === "money") moneySheet(s); else choiceSheet(s); break;
      case "pick": { St.values[k] = s.o[Number(el.dataset.i)][0]; $$("[data-act=pick]", el.parentElement).forEach((o) => setAttr(o, "aria-checked", String(o === el))); requestRefresh(); setTimeout(closeSheet, 160); break; }
      case "reset": { const old = val(k); St.values[k] = JSON.parse(JSON.stringify(defOf(s))); if (cur().page === "changed") UI.resetRows[k] = true; closeSheet(true); requestRefresh(); snack(`${s.l} reset to ${optLabel(s, defOf(s))}`, () => { St.values[k] = old; delete UI.resetRows[k]; }); break; }
      case "resetpage": { const pid = el.dataset.page; const snap = JSON.stringify(St.values); const list = SETTINGS.filter((x) => PAGE_OF[x.k] === pid && isChanged(x)); list.forEach((x) => (St.values[x.k] = JSON.parse(JSON.stringify(defOf(x))))); closeSheet(true); requestRefresh(); snack(`Reset ${list.length} ${list.length === 1 ? "setting" : "settings"}`, () => { St.values = JSON.parse(snap); }); break; }
      case "tosearch": closeSheet(true); UI.stack = [{ page: "root", params: {} }]; UI.focusSearch = true; render("pop"); break;
      case "pagemenu": pageMenu(cur().page); break;
      case "more": { const open = el.getAttribute("aria-expanded") !== "true"; UI.more[cur().page] = open; setAttr(el, "aria-expanded", String(open)); setHidden(el.nextElementSibling, !open); setHidden(el.querySelector(".more-n"), open); break; }
      case "clearq": { const q = $("#q"); q.value = ""; scheduleSearch(); q.focus(); break; }
      case "suggest": { const q = $("#q"); q.value = el.dataset.q; scheduleSearch(); q.focus(); break; }
      case "action": doAction(k, el); break;
      case "danger": doDanger(k, el); break;
      case "text": {
        if (k === "collector.endpoint") fieldSheet({ title: "Collector address", label: "Address", value: St.collector.endpoint, placeholder: "https://otel.example.net:4318", help: "OTLP over HTTP. Gallery sends to /v1/metrics and /v1/logs.", validate: (v) => { if (!v) return ""; const n = netClass(v); return n.ok ? "" : n.err; }, onSave: (v) => { St.collector.endpoint = v; St.collector.host = v ? netClass(v).host : ""; St.collector.ok = false; } });
        if (k === "collector.headers") fieldSheet({ title: "Headers", label: "Header", secret: true, value: St.collector.headers || "", placeholder: "Authorization: Bearer …", help: "Stored encrypted on this phone.", onSave: (v) => { St.collector.headers = v; } });
        break;
      }
      case "trigger": CALLERS[el.dataset.id].go(); break;
      case "provider": if (ev.target.closest(".hdl")) break; go("provider", { id: el.dataset.id }); break;
      case "ptoggle": { const p = prov(el.dataset.id); p.enabled = !p.enabled; requestRefresh(); break; }
      case "ptest": { const p = prov(el.dataset.id); if (el.dataset.busy) break; el.dataset.busy = "1"; const host = netClass(p.base).host; runChecks($('#vp [data-checks="p"]'), providerSteps(p.kind, host, UI.outcome, p.kind === "openai" && !p.base.includes("api.openai.com")), (ok, r) => { delete el.dataset.busy; p.checked = "Just now"; p.status = ok ? "ready" : r && r.text === "Key rejected" ? "bad" : "offline"; p.err = !ok && p.status === "bad"; requestRefresh(); }); break; }
      case "ptext": { const p = prov(cur().params.id); if (el.dataset.field === "key") fieldSheet({ title: p.key ? "Replace API key" : "Add API key", label: "API key", secret: true, placeholder: p.kind === "openrouter" ? "sk-or-v1-…" : "Paste your key", help: "Gallery never reads your clipboard on its own. Stored encrypted; never in backups or logs.", onSave: (v) => { if (v) { p.key = v.slice(0, 6) + "••••••••" + v.slice(-4); p.status = "untested"; p.err = false; } } }); else fieldSheet({ title: "Address", label: "Address", value: p.base, help: "https:// on the internet; http:// only on your network.", validate: (v) => (netClass(v).ok ? "" : netClass(v).err), onSave: (v) => { p.base = v; p.network = netClass(v).cls; p.status = "untested"; } }); break; }
      case "pmodel": modelSheet(prov(el.dataset.id)); break;
      case "pcap": { const p = prov(el.dataset.id); moneySheet(Object.assign({}, BY["provider.monthly_cap"], { k: "provider.monthly_cap", l: "Limit for " + p.name }), (v) => { p.cap = v; }, p.cap || null); break; }
      case "paidprobe": confirmDlg({ title: "Run a $0.01 test?", body: "Gallery sends two small built-in sample images, never your photos, to see whether this server combines several images. Your provider may charge about $0.01.", confirm: "Run test", destructive: false }).then((r) => r && snack("Several images: works. Saved for this server.")); break;
      case "ratios": { const all = ["4:5", "3:2", "16:9", "9:16", "5:4", "2:1"]; const cur0 = val("edit.pinned_ratios"); const sh = openSheet({ title: "Pinned ratios", sub: "Pinned ratios appear first in Crop, after Free, Original, 1:1 and 4:3.", body: `<div class="chips" style="padding:8px 24px">${all.map((r) => `<button class="chip ${cur0.includes(r) ? "on" : ""}" aria-pressed="${cur0.includes(r)}" data-ratio="${r}">${r}</button>`).join("")}</div>`, acts: `<button class="btn pri" data-act="closesheet">Done</button>` }); sh.addEventListener("click", (e2) => { const b = e2.target.closest("[data-ratio]"); if (!b) return; const list = val("edit.pinned_ratios"); const r = b.dataset.ratio; St.values["edit.pinned_ratios"] = list.includes(r) ? list.filter((x) => x !== r) : list.concat(r); b.classList.toggle("on"); setAttr(b, "aria-pressed", String(b.classList.contains("on"))); requestRefresh(); }); break; }
      case "hidden": { const sh = openSheet({ title: "Hidden people", sub: "Hidden people don't appear in People or search suggestions. Their photos stay in All.", body: val("ai.hidden_people").map((n, i) => `<div class="row" style="padding:8px 24px"><span class="photo" style="width:40px;height:40px;border-radius:50%;background:${photo(i + 3)}"></span><div class="tx"><div class="lb">${esc(n)}</div></div><button class="btn txt sm" data-unhide="${esc(n)}">Show</button></div>`).join("") || `<p class="lead" style="margin:0 24px 16px">No hidden people.</p>`, acts: `<button class="btn pri" data-act="closesheet">Done</button>` }); sh.addEventListener("click", (e2) => { const b = e2.target.closest("[data-unhide]"); if (!b) return; St.values["ai.hidden_people"] = val("ai.hidden_people").filter((x) => x !== b.dataset.unhide); b.closest(".row").hidden = true; requestRefresh(); }); break; }
      case "unexclude": { const n = el.dataset.name; St.excludedOn[n] = false; requestRefresh(); snack(`${n} is back in All`, () => { St.excludedOn[n] = true; }); break; }
      case "unfolder": { const n = el.dataset.name; const r = await confirmDlg({ title: `Disconnect ${n}?`, body: "Its photos leave Gallery. The files stay where they are.", confirm: "Disconnect", icon: "folder" }); if (r) { St.foldersOn[n] = false; requestRefresh(); snack(`Disconnected ${n}`, () => { St.foldersOn[n] = true; }); } break; }
      case "refadd": { const slot = el.dataset.slot; snack("The reference picker opens here (screen 22)"); setTimeout(() => { St.ref[slot] = { date: "9 Oct 2026", hue: 24 }; requestRefresh(); snack(`${SLOT_NAME[slot]} added`); }, 900); break; }
      case "refreplace": snack("The reference picker opens here (screen 22)"); break;
      case "refremove": { const slot = el.dataset.slot, old = St.ref[slot]; St.ref[slot] = null; requestRefresh(); snack(`${SLOT_NAME[slot]} removed`, () => { St.ref[slot] = old; }); break; }
      case "saction": doStorage(el.dataset.what, el); break;
      case "license": openSheet({ title: el.dataset.name, sub: esc(el.dataset.lic), body: `<p class="lead" style="margin:0 24px 16px">${el.dataset.lic.includes("Font") ? "Free to use, change and share with Gallery. The fonts can't be sold on their own." : el.dataset.lic.includes("AGPL") ? "Shared under a copyleft license. Its source and changes stay available to everyone who uses it." : "Used under the terms set by its publisher."} The full text ships with the app.</p>`, acts: `<button class="btn sec" data-act="closesheet">Close</button><button class="btn pri" data-act="closesheet">Read full text</button>` }); break;
    }
  });

  async function doAction(k, el) {
    const A = {
      "library.trash_open": () => snack("Opens Trash"),
      "library.add_folder": () => { snack("Android's folder picker opens"); setTimeout(() => { St.foldersOn["Camera exports"] = true; requestRefresh(); snack("Connected Camera exports", () => { St.foldersOn["Camera exports"] = false; }); }, 900); },
      "library.recovery": () => snack("Opens Sources and recovery (screen 18)"),
      "library.photo_access": () => snack("Opens Android's photo access screen"),
      "ai.finish_now": () => snack(UI.charging ? "Finishing now. The notification shows progress and Pause." : "Plug in your phone to finish now."),
      "gen.add_provider": () => addProviderSheet(),
      "gen.disclosure": () => disclosureSheet(),
      "reference.uploaded": () => disclosureSheet(),
      "privacy.export_file": () => snack("Saved gallery-diagnostics-2026-10-09.lumatel"),
      "privacy.clear_searches": () => snack("Cleared 12 recent searches", () => {}),
      "collector.test": () => {
        if (!St.collector.endpoint) { snack("Add an address first"); return; }
        if (el.dataset.busy) return; el.dataset.busy = "1";
        if (!el.nextElementSibling || !el.nextElementSibling.matches("[data-checks]")) el.insertAdjacentHTML("afterend", checksHTML(3, "coll")); // built once, then reused // perf-lint: ok built once, then reused
        runChecks(el.nextElementSibling, [{ run: `Reaching ${St.collector.host}…`, result: () => (UI.outcome === "reach" ? { kind: "fail", text: `Can't reach ${St.collector.host}`, small: "Check the address and port." } : { kind: "ok", text: `Reached ${St.collector.host}` }) }, { run: "Sending an empty batch…", result: () => (UI.outcome === "key" ? { kind: "fail", text: "The collector refused it", small: "Check the headers, for example the token." } : { kind: "ok", text: "Accepted" }) }, { run: "Scheduling…", result: () => ({ kind: "ok", text: "Ready", small: "The first batch sends on Wi-Fi within 6 hours." }) }], (ok) => { delete el.dataset.busy; St.collector.ok = ok; requestRefresh(); });
      },
      "collector.reset_id": async () => { const r = await confirmDlg({ title: "Reset install ID?", body: "Your collector will see this phone as a new device. Nothing else changes.", confirm: "Reset ID", destructive: false }); if (r) snack("Install ID reset"); },
      "about.version": () => { if (UI.labs) { snack("Labs is already on"); return; } UI.taps++; if (UI.taps >= 7) { UI.labs = true; requestRefresh(); snack("Labs is on. You'll find it below."); } else if (UI.taps >= 3) snack(`${7 - UI.taps} more ${7 - UI.taps === 1 ? "tap" : "taps"} to open Labs`); },
      "labs.diagnostics": () => snack("Opens Diagnostics (telemetry.md §12)"),
      "labs.hide": () => { UI.labs = false; UI.taps = 0; back(); },
    };
    (A[k] || (() => snack("Prototype: " + (BY[k] ? BY[k].l : k))))();
  }

  async function doDanger(k, el) {
    const D = {
      "ai.delete_faces": { title: "Delete face data?", body: `Face groups and names for ${UI.faceCount} people are deleted from this phone. Photos stay. Grouping can start again later, but names must be added again.`, confirm: "Delete face data", then: () => { St.values["ai.faces"] = false; UI.faceCount = 0; snack("Deleted face data"); } },
      "privacy.delete_diagnostics": { title: "Delete diagnostics data?", body: `${UI.stor.diag} MB recorded since 2 Sep is deleted. Recording starts again unless Diagnostics data is Off.`, confirm: "Delete", then: () => { UI.stor.diag = 0.1; snack("Deleted diagnostics data"); } },
      "provider.remove": { title: `Remove ${(prov(el.dataset.id) || {}).name}?`, body: "Its key is deleted from this phone. Previews you saved stay, with their labels.", confirm: "Remove provider", then: () => { const i = St.providers.findIndex((p) => p.id === el.dataset.id); const [p] = St.providers.splice(i, 1); back(); snack(`Removed ${p.name}`, () => { St.providers.splice(i, 0, p); const r = $(`#vp .prov[data-id="${p.id}"]`); if (r) r.hidden = false; }); } },
      "reference.remove": { title: "Remove your reference?", body: "Gallery deletes its private copy. Providers that already received it keep theirs under their own policy.", check: { label: "Also delete 2 previews made on you" }, confirm: "Remove reference", then: (r) => { const old = JSON.parse(JSON.stringify(St.ref)); St.ref = { full: null, face: null, angle: null }; snack(r.checked ? "Reference and 2 previews removed" : "Reference removed", () => { St.ref = old; }); } },
      "collector.remove": { title: "Stop sending diagnostics?", body: "The address and headers are deleted. Diagnostics stay on this phone.", confirm: "Stop and remove", then: () => { St.collector = { endpoint: "", host: "", ok: false }; back(); snack("Stopped sending to your collector"); } },
      "storage.remove_models": { title: "Remove downloaded models?", body: "Search, People and text reading pause until the models download again (431 MB, on Wi-Fi).", confirm: "Remove models", then: () => { UI.stor.models = 0; snack("Removed models. They download again when needed."); } },
      "storage.empty_trash": { title: `Delete ${UI.stor.trashItems} items permanently?`, body: `This can't be undone. ${gb(UI.stor.trash)} is freed.`, confirm: "Delete permanently", then: () => { UI.stor.trash = 0; UI.stor.trashItems = 0; snack("Trash emptied"); } },
      "gen.activity_clear": { title: "Delete activity?", body: "The record of what was sent is deleted from this phone. Previews and spending totals stay.", confirm: "Delete activity", then: () => snack("Deleted activity") },
      "about.reset_all": { title: "Reset all settings?", body: `${changedAll().length} changed ${changedAll().length === 1 ? "setting goes" : "settings go"} back to how Gallery set them up. Photos, folders, people, providers and your reference stay.`, confirm: "Reset settings", icon: "reset", then: () => { const snap = JSON.stringify(St.values); const n = changedAll().length; changedAll().forEach((x) => (St.values[x.k] = JSON.parse(JSON.stringify(defOf(x))))); snack(`Reset ${n} ${n === 1 ? "setting" : "settings"}`, () => { St.values = JSON.parse(snap); }); } },
    };
    const d = D[k]; if (!d) return;
    const r = await confirmDlg(d); if (r) { d.then(r); requestRefresh(); }
  }

  function doStorage(what, el) {
    const t = UI.stor;
    if (what === "models") { doDanger("storage.remove_models", el); return; }
    if (what === "index") { confirmDlg({ title: "Rebuild search index?", body: "Search keeps working with what's there now. The new index builds over about 2 hours while charging.", confirm: "Rebuild", destructive: false }).then((r) => r && snack("Rebuilding while charging")); return; }
    const before = t[what], label = el.textContent;
    el.disabled = true; el.dataset.busy = "1"; setText(el, "Clearing…");
    setTimeout(() => { t[what] = what === "thumbs" ? 4 : 0; delete el.dataset.busy; setText(el, label); requestRefresh(); snack(`Cleared ${gb(before)}`); }, UI.reduce ? 200 : 900);
  }

  /* ------------------------------------------------------------ panel (outside the phone) */
  function seg(el, opts, curV, on) {
    const n = opts.length, idx = opts.findIndex((o) => o[0] === curV);
    el.innerHTML = `<span class="thumb" style="width:calc((100% - 6px) / ${n});transform:translateX(${idx * 100}%)"></span>` + opts.map((o, i) => `<button role="radio" aria-checked="${i === idx}" data-i="${i}">${o[1]}</button>`).join("");
    el.onclick = (ev) => { const b = ev.target.closest("button"); if (!b) return; const i = Number(b.dataset.i); setTransform(el.querySelector(".thumb"), `translateX(${i * 100}%)`); $$("button", el).forEach((x, j) => setAttr(x, "aria-checked", String(j === i))); on(opts[i][0]); };
  }
  const DIRS = {
    A: "<b>A · Studio (recommended).</b> Six plain-language rooms plus About. The root reads like a status report, every row says what is true now, and search reaches every setting.",
    B: "<b>B · Essentials + index.</b> Five controls on the root, then every setting A to Z. Fastest for the five; everything else becomes a long, flat list where related settings drift apart.",
    C: "<b>C · Map.</b> Settings mostly live in context (View options, editor, Wardrobe); this page is a map plus the few global rooms. Calm, but you must already know where a behaviour lives.",
  };
  function panelInit() {
    seg($("#p-theme"), [["light", "Light"], ["dark", "Dark"]], prefs.sysDark ? "dark" : "light", (v) => { prefs.sysDark = v === "dark"; requestRefresh(); });
    seg($("#p-dir"), [["A", "A · Studio"], ["B", "B · Essentials"], ["C", "C · Map"]], prefs.dir, (v) => { prefs.dir = v; $("#p-dirnote").innerHTML = DIRS[v]; closeOverlays(); UI.stack = [{ page: "root", params: {} }]; render("fade"); });
    $("#p-dirnote").innerHTML = DIRS[prefs.dir];
    $("#p-links").innerHTML = Object.entries(CALLERS).map(([id, c]) => `<button class="pbtn" data-call="${id}">${ic("chev", "s")}<span>${esc(c.label)}<small>${esc(c.sub)}</small></span></button>`).join("");
    $("#p-links").onclick = (ev) => { const b = ev.target.closest("[data-call]"); if (!b) return; closeOverlays(); UI.stack = [{ page: "root", params: {} }, { page: "caller", params: { id: b.dataset.call } }]; render("fade"); };
    $("#p-outcome").onchange = (e) => (UI.outcome = e.target.value);
    $("#p-elig").onchange = (e) => { UI.eligible = e.target.checked; requestRefresh(); };
    $("#p-charge").onchange = (e) => { UI.charging = e.target.checked; requestRefresh(); };
    $("#p-reduce").onchange = (e) => { UI.reduce = e.target.checked; requestRefresh(); };
    $("#p-reset").onclick = () => { resetState(); ITEMS = null; $("#p-outcome").value = "success"; $("#p-elig").checked = false; $("#p-charge").checked = false; $("#p-reduce").checked = false; closeOverlays(); render("fade"); };
  }

  resetState();
  panelInit();
  render("fade");
})();
