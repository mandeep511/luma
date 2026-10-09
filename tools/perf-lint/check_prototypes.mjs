#!/usr/bin/env node
/*
 * perf-lint for HTML/JS/CSS design prototypes. No dependencies.
 *
 *   node tools/perf-lint/check_prototypes.mjs [paths...] [--strict] [--quiet]
 *
 * Default path: design/explorations. Exit code 1 when any error is found (or any warning with --strict).
 *
 * What it flags (see CLAUDE.md, "Performance rules"):
 *   E html-rebuild-hot     innerHTML / outerHTML / insertAdjacentHTML inside a timer, requestAnimationFrame,
 *                          observer, or high-frequency event (scroll, resize, input, pointermove, wheel...),
 *                          or inside any function reachable from one of those.
 *   W html-rebuild-event   the same inside a discrete event handler (click, keydown, change...).
 *   E css-layout-anim      a layout property (width, height, top, left, margin, padding, inset, ...) inside
 *                          @keyframes or a transition list. `transition: all` is a warning.
 *   W js-layout-anim       el.style.<layout prop> written inside a timer or frame callback.
 *   W layout-read-hot      offsetWidth / getBoundingClientRect / getComputedStyle ... inside a frame, timer
 *                          or high-frequency handler (layout thrash risk when mixed with writes).
 *   W forced-reflow        `void el.offsetWidth` restart trick (use el.animate() or a class swap on rAF).
 *   W interval-animation   setInterval with a delay < 100 ms (drive motion from requestAnimationFrame).
 *   W non-passive          scroll / wheel / touchstart / touchmove listener without { passive: true }.
 *   W dom-growth           append/appendChild/prepend/insertAdjacentElement in a timer with no removal nearby.
 *
 * Suppress one line with a trailing comment:   // perf-lint: ok <reason>
 * Treat a project function as a callback registrar (its function arguments run on a timer):
 *   // perf-lint: hot-registrar slot
 * The registrar names `slot`, `every`, `onTick` and `subscribe` are built in.
 */
import { readFileSync, readdirSync, statSync } from 'node:fs';
import { join, relative, extname } from 'node:path';

const args = process.argv.slice(2);
const strict = args.includes('--strict');
const quiet = args.includes('--quiet');
const roots = args.filter((a) => !a.startsWith('--'));
if (!roots.length) roots.push('design/explorations');

const HIGH_EVENTS = new Set(['scroll', 'resize', 'input', 'pointermove', 'mousemove', 'touchmove', 'wheel', 'drag', 'dragover', 'pointerrawupdate', 'mouseover', 'pointerover', 'selectionchange', 'timeupdate', 'progress', 'deviceorientation', 'devicemotion', 'message']);
const PASSIVE_EVENTS = new Set(['scroll', 'wheel', 'touchstart', 'touchmove', 'mousewheel']);
const LAYOUT_PROPS = /^(width|height|min-width|max-width|min-height|max-height|top|left|right|bottom|inset(-[a-z-]+)?|margin(-[a-z]+)?|padding(-[a-z]+)?|border(-[a-z]+)?-width|border-width|font-size|line-height|flex(-basis|-grow|-shrink)?|grid-template(-[a-z]+)?|gap|row-gap|column-gap|letter-spacing|word-spacing)$/;
const JS_LAYOUT = /\.style\.(width|height|top|left|right|bottom|margin\w*|padding\w*|minWidth|maxWidth|minHeight|maxHeight|fontSize|lineHeight|flexBasis|inset)\s*=(?!=)/g;
const LAYOUT_READ = /\.(offsetWidth|offsetHeight|offsetTop|offsetLeft|clientWidth|clientHeight|scrollWidth|scrollHeight|getBoundingClientRect\s*\(|getClientRects\s*\()|\bgetComputedStyle\s*\(/g;
const DEFAULT_REGISTRARS = ['slot', 'every', 'onTick', 'subscribe'];

const findings = [];
const add = (file, text, idx, sev, rule, msg) => {
  const { line, col } = pos(text, idx);
  const lineText = text.split('\n')[line - 1] || '';
  if (/perf-lint:\s*ok\b/.test(lineText)) return;
  findings.push({ file, line, col, sev, rule, msg });
};
function pos(text, idx) { let line = 1, last = -1; for (let i = 0; i < idx && i < text.length; i++) if (text.charCodeAt(i) === 10) { line++; last = i; } return { line, col: idx - last }; }

/* ---------- masking: blank out comments, strings and regex bodies, keep length and newlines ---------- */
function maskJs(src, start = 0, end = src.length, out) {
  const o = out || src.split('');
  const blank = (a, b) => { for (let k = a; k < b; k++) if (o[k] !== '\n') o[k] = ' '; };
  let i = start, prevSig = '';
  const tmplStack = [];
  while (i < end) {
    const c = src[i], n = src[i + 1];
    if (c === '/' && n === '/') { const j = src.indexOf('\n', i); const e = j < 0 || j > end ? end : j; blank(i, e); i = e; continue; }
    if (c === '/' && n === '*') { const j = src.indexOf('*/', i + 2); const e = j < 0 ? end : j + 2; blank(i, e); i = e; continue; }
    if (c === '"' || c === "'") { let j = i + 1; while (j < end && src[j] !== c && src[j] !== '\n') j += src[j] === '\\' ? 2 : 1; blank(i + 1, j); i = j + 1; prevSig = 'a'; continue; }
    if (c === '`' || (c === '}' && tmplStack.length && tmplStack[tmplStack.length - 1] === 0)) {
      if (c === '}') tmplStack.pop();
      let j = i + 1; const s = j;
      while (j < end && src[j] !== '`' && !(src[j] === '$' && src[j + 1] === '{')) j += src[j] === '\\' ? 2 : 1;
      blank(s, j);
      if (src[j] === '$') { tmplStack.push(0); i = j + 2; prevSig = '('; continue; }
      i = j + 1; prevSig = 'a'; continue;
    }
    if (c === '{' && tmplStack.length) tmplStack[tmplStack.length - 1]++;
    if (c === '}' && tmplStack.length) tmplStack[tmplStack.length - 1]--;
    if (c === '/' && (prevSig === '' || /[(,=:[!&|?{};+\-*%<>~^]/.test(prevSig))) { // regex literal
      let j = i + 1, cls = false;
      while (j < end && src[j] !== '\n') { if (src[j] === '\\') { j += 2; continue; } if (src[j] === '[') cls = true; else if (src[j] === ']') cls = false; else if (src[j] === '/' && !cls) break; j++; }
      blank(i + 1, j); i = j + 1; prevSig = 'a'; continue;
    }
    if (!/\s/.test(c)) { prevSig = /[\w$)\]]/.test(c) ? 'a' : c; if (/[\w$]/.test(c)) { const m = /^(return|typeof|case|do|else|in|of|new|delete|void|throw|yield|await)\b/.exec(src.slice(i, i + 7)); if (m && !/[\w$]/.test(src[i - 1] || '')) { prevSig = '('; i += m[0].length; continue; } } }
    i++;
  }
  return o;
}

function matchClose(code, openIdx) { // code[openIdx] is ( [ or {
  const open = code[openIdx], close = { '(': ')', '[': ']', '{': '}' }[open]; let d = 0;
  for (let i = openIdx; i < code.length; i++) { if (code[i] === open) d++; else if (code[i] === close && --d === 0) return i; }
  return code.length - 1;
}

/* ---------- per-unit analysis (a unit = one directory of prototype files) ---------- */
function analyzeUnit(files) {
  const units = files.map((f) => {
    const text = readFileSync(f, 'utf8');
    const ext = extname(f).toLowerCase();
    let code;
    if (ext === '.js' || ext === '.mjs') code = maskJs(text).join('');
    else if (ext === '.html' || ext === '.htm') {
      const o = text.split('').map((ch) => (ch === '\n' ? '\n' : ' '));
      const re = /<script\b([^>]*)>([\s\S]*?)<\/script>/gi; let m;
      while ((m = re.exec(text))) { if (/\bsrc=/.test(m[1])) continue; const s = m.index + m[0].indexOf('>') + 1, e = s + m[2].length; for (let k = s; k < e; k++) o[k] = text[k]; maskJs(text, s, e, o); }
      code = o.join('');
    } else code = '';
    return { file: f, text, ext, code };
  });

  // registrar directives
  const registrars = new Set(DEFAULT_REGISTRARS);
  for (const u of units) for (const m of u.text.matchAll(/perf-lint:\s*hot-registrar\s+([\w$, ]+)/g)) m[1].split(/[ ,]+/).filter(Boolean).forEach((n) => registrars.add(n));

  // function table (name -> [{unit, s, e}])
  const fns = new Map();
  const addFn = (name, u, s, e) => { if (!fns.has(name)) fns.set(name, []); fns.get(name).push({ u, s, e }); };
  for (const u of units) {
    const c = u.code;
    for (const m of c.matchAll(/\bfunction\s*\*?\s*([A-Za-z_$][\w$]*)\s*\(/g)) { const p = matchClose(c, m.index + m[0].length - 1); const b = c.indexOf('{', p); if (b > 0) addFn(m[1], u, b, matchClose(c, b)); }
    for (const m of c.matchAll(/\b(?:const|let|var)\s+([A-Za-z_$][\w$]*)\s*=\s*(?:async\s*)?(?:function\b[^(]*\(|\(|[A-Za-z_$][\w$]*\s*=>)/g)) {
      let i = m.index + m[0].length - 1;
      if (c[i] === '(') { i = matchClose(c, i) + 1; } else i = c.indexOf('=>', m.index);
      const arrow = c.slice(i, i + 40).match(/^\s*=>\s*/);
      if (!arrow && !/function/.test(m[0])) continue;
      let b = i + (arrow ? arrow[0].length : 0); while (/\s/.test(c[b])) b++;
      if (c[b] === '{') addFn(m[1], u, b, matchClose(c, b));
      else { let e = b, d = 0; while (e < c.length) { const ch = c[e]; if ('([{'.includes(ch)) d++; else if (')]}'.includes(ch)) { if (d === 0) break; d--; } else if ((ch === ';' || ch === '\n') && d === 0) break; e++; } addFn(m[1], u, b, e); }
    }
  }

  // hot spans: {u, s, e, level: 'high'|'low', why, frame}
  const spans = [];
  const hotNames = new Map(); // name -> {level, why}
  const markName = (n, level, why) => { const cur = hotNames.get(n); if (!cur || (cur.level === 'low' && level === 'high')) { hotNames.set(n, { level, why }); return true; } return false; };
  for (const u of units) {
    const c = u.code, t = u.text;
    const pushCallSpan = (m, level, why, frame) => {
      const open = m.index + m[0].length - 1; const close = matchClose(c, open);
      spans.push({ u, s: open, e: close, level, why, frame });
      const first = c.slice(open + 1, close).match(/^\s*([A-Za-z_$][\w$]*)\s*[,)]/); // setInterval(tick, 250)
      if (first) markName(first[1], level, why);
      return { open, close };
    };
    for (const m of c.matchAll(/\b(setInterval|setTimeout|requestAnimationFrame|requestIdleCallback)\s*\(/g)) {
      const { open, close } = pushCallSpan(m, 'high', m[1], m[1] === 'requestAnimationFrame');
      if (m[1] === 'setInterval') { const d = t.slice(open, close + 1).match(/,\s*(\d+)\s*\)\s*$/); if (d && +d[1] < 100) add(u.file, t, m.index, 'W', 'interval-animation', `setInterval every ${d[1]} ms; drive motion from requestAnimationFrame and throttle text to <= 4 Hz`); }
    }
    for (const m of c.matchAll(/\bnew\s+(ResizeObserver|IntersectionObserver|MutationObserver|PerformanceObserver)\s*\(/g)) pushCallSpan(m, 'high', m[1], false);
    for (const m of c.matchAll(/\.addEventListener\s*\(/g)) {
      const ev = (t.slice(m.index + m[0].length, m.index + m[0].length + 40).match(/^\s*['"`]([\w-]+)/) || [])[1] || '?';
      const level = HIGH_EVENTS.has(ev) ? 'high' : 'low';
      const { open, close } = pushCallSpan(m, level, `'${ev}' listener`, false);
      const tail = c.slice(open, close + 1);
      // second arg as a name: addEventListener('scroll', onScroll)
      const nm = tail.match(/^\(\s*\S+?\s*,\s*([A-Za-z_$][\w$]*)\s*[,)]/); if (nm) markName(nm[1], level, `'${ev}' listener`);
      if (PASSIVE_EVENTS.has(ev) && !/passive/.test(t.slice(open, close + 1))) add(u.file, t, m.index, 'W', 'non-passive', `'${ev}' listener without { passive: true }`);
    }
    for (const m of c.matchAll(/\.on([a-z]+)\s*=(?!=)\s*/g)) {
      const ev = m[1], level = HIGH_EVENTS.has(ev) ? 'high' : 'low';
      let b = m.index + m[0].length; const rest = c.slice(b, b + 200);
      const id = rest.match(/^([A-Za-z_$][\w$]*)\s*[;\n]/); if (id && id[1] !== 'function' && id[1] !== 'async') { markName(id[1], level, `on${ev}`); continue; }
      const arrow = c.indexOf('=>', b), fn = rest.match(/^(?:async\s*)?function\b/);
      let s = fn ? c.indexOf('{', b) : arrow; if (s < 0) continue; if (!fn) { s += 2; while (/\s/.test(c[s])) s++; }
      const e = c[s] === '{' ? matchClose(c, s) : (() => { let e = s, d = 0; while (e < c.length) { const ch = c[e]; if ('([{'.includes(ch)) d++; else if (')]}'.includes(ch)) { if (!d) break; d--; } else if ((ch === ';' || ch === '\n') && !d) break; e++; } return e; })();
      spans.push({ u, s, e, level, why: `on${ev}`, frame: false });
    }
    for (const r of registrars) for (const m of c.matchAll(new RegExp(`(?<![\\w$.])${r.replace(/\$/g, '\\$')}\\s*\\(`, 'g'))) {
      if (/function\s+$/.test(c.slice(Math.max(0, m.index - 12), m.index))) continue; // the declaration itself
      pushCallSpan(m, 'high', `${r}() callback`, false);
    }
    // inline handler attributes in HTML
    if (u.ext === '.html') for (const m of t.matchAll(/\son([a-z]+)\s*=\s*"([^"]*)"/g)) {
      const level = HIGH_EVENTS.has(m[1]) ? 'high' : 'low';
      if (/\.(innerHTML|outerHTML)\s*\+?=|insertAdjacentHTML/.test(m[2])) add(u.file, t, m.index, level === 'high' ? 'E' : 'W', level === 'high' ? 'html-rebuild-hot' : 'html-rebuild-event', `HTML rebuild in inline on${m[1]} handler`);
      for (const c2 of m[2].matchAll(/(?<![\w$.])([A-Za-z_$][\w$]*)\s*\(/g)) markName(c2[1], level, `inline on${m[1]}`);
    }
  }
  // propagate: spans -> called names -> function bodies -> spans (fixpoint)
  // a call on a line marked `perf-lint: ok` does not make its callee hot (e.g. a guarded one-time build)
  const okLine = (u, idx) => { const a = u.text.lastIndexOf('\n', idx) + 1, b = u.text.indexOf('\n', idx); return /perf-lint:\s*ok\b/.test(u.text.slice(a, b < 0 ? undefined : b)); };
  const callsIn = (u, s, e) => [...u.code.slice(s, e).matchAll(/(?<![\w$.])([A-Za-z_$][\w$]*)\s*\(/g)].filter((m) => fns.has(m[1]) && !okLine(u, s + m.index)).map((m) => m[1]);
  let changed = true;
  const seenSpan = new Set();
  while (changed) {
    changed = false;
    for (const sp of spans) { const key = `${sp.u.file}:${sp.s}:${sp.level}`; if (seenSpan.has(key)) continue; seenSpan.add(key); for (const n of callsIn(sp.u, sp.s, sp.e)) if (markName(n, sp.level, `${sp.why} -> ${n}()`)) changed = true; }
    for (const [n, h] of hotNames) for (const f of fns.get(n) || []) { const key = `${f.u.file}:${f.s}:${h.level}`; if (!seenSpan.has(key) && !spans.some((x) => x.u === f.u && x.s === f.s && x.level === h.level)) { spans.push({ u: f.u, s: f.s, e: f.e, level: h.level, why: h.why, frame: /requestAnimationFrame/.test(h.why) }); changed = true; } }
  }

  // rules over hot spans (deduplicate by position, keep the most severe context)
  const best = new Map();
  const note = (u, idx, sev, rule, msg) => { const k = `${u.file}:${idx}:${rule.replace(/-(hot|event)$/, '')}`; const cur = best.get(k); if (!cur || (cur.sev === 'W' && sev === 'E')) best.set(k, { u, idx, sev, rule, msg }); };
  for (const sp of spans) {
    const seg = sp.u.code.slice(sp.s, sp.e);
    for (const m of seg.matchAll(/\.(innerHTML|outerHTML)\s*\+?=(?!=)|\binsertAdjacentHTML\s*\(|\bdocument\.write\s*\(/g)) {
      const idx = sp.s + m.index;
      // filling an element created a moment ago (not yet in the document) is a build, not a rebuild
      const target = (sp.u.code.slice(Math.max(0, idx - 40), idx).match(/([A-Za-z_$][\w$]*)\s*$/) || [])[1];
      if (target && new RegExp(`\\b${target.replace(/\$/g, '\\$')}\\s*=\\s*document\\.createElement\\s*\\(`).test(sp.u.code.slice(Math.max(sp.s, idx - 400), idx))) continue;
      if (sp.level === 'high') note(sp.u, idx, 'E', 'html-rebuild-hot', `${m[0].replace(/[\s(=+]/g, '')} rebuild in a hot path (${sp.why}); update textContent/attributes of the leaf instead`);
      else note(sp.u, idx, 'W', 'html-rebuild-event', `${m[0].replace(/[\s(=+]/g, '')} rebuild in an event handler (${sp.why}); patch the changed leaf instead`);
    }
    if (sp.level === 'high') {
      for (const m of seg.matchAll(JS_LAYOUT)) note(sp.u, sp.s + m.index, 'W', 'js-layout-anim', `style.${m[1]} written in a hot path (${sp.why}); use transform/opacity`);
      if (!/^setTimeout|requestIdleCallback/.test(sp.why)) for (const m of seg.matchAll(LAYOUT_READ)) note(sp.u, sp.s + m.index, 'W', 'layout-read-hot', `${m[0].replace(/[\s(.]/g, '')} read in a hot path (${sp.why}); cache it or read before any write`);
      if (/setInterval|setTimeout/.test(sp.why) && /\.(append|appendChild|prepend|insertAdjacentElement|insertBefore)\s*\(/.test(seg) && !/\.(remove|removeChild|replaceChildren)\s*\(|\.children\.length|childElementCount|firstChild|lastChild/.test(seg)) {
        const m = seg.match(/\.(append|appendChild|prepend|insertAdjacentElement|insertBefore)\s*\(/); note(sp.u, sp.s + m.index, 'W', 'dom-growth', `DOM grows on a timer (${sp.why}) with no visible cap; trim old nodes`);
      }
    }
  }
  for (const u of units) for (const m of u.code.matchAll(/\bvoid\s+[\w$.\[\]()'"]+\.(offsetWidth|offsetHeight|clientWidth|scrollTop)\b/g)) note(u, m.index, 'W', 'forced-reflow', `forced reflow (${m[0].trim()}); restart animations with el.animate() or a rAF class swap`);
  for (const f of best.values()) add(f.u.file, f.u.text, f.idx, f.sev, f.rule, f.msg);

  // CSS checks on raw text (CSS files, <style> blocks, style attributes, JS strings)
  for (const u of units) {
    const t = u.text;
    for (const m of t.matchAll(/@keyframes\s+([\w-]+)\s*\{/g)) {
      const open = m.index + m[0].length - 1; let d = 0, e = open; for (; e < t.length; e++) { if (t[e] === '{') d++; else if (t[e] === '}' && --d === 0) break; }
      const body = t.slice(open, e);
      for (const p of body.matchAll(/([a-z-]+)\s*:/g)) if (LAYOUT_PROPS.test(p[1])) { add(u.file, t, open + p.index, 'E', 'css-layout-anim', `@keyframes ${m[1]} animates '${p[1]}' (layout); use transform/opacity`); }
    }
    for (const m of t.matchAll(/\btransition(-property)?\s*:\s*([^;"'`}{]+)/g)) {
      for (const part of m[2].split(',')) {
        const prop = part.trim().split(/\s+/)[0];
        if (!prop) continue;
        if (m[1] ? LAYOUT_PROPS.test(prop) : (LAYOUT_PROPS.test(prop) && !/^\d/.test(prop))) add(u.file, t, m.index, 'E', 'css-layout-anim', `transition on '${prop}' (layout); transition transform/opacity instead`);
        else if (prop === 'all') add(u.file, t, m.index, 'W', 'css-layout-anim', `'transition: all' can animate layout; list the properties`);
      }
    }
    for (const m of t.matchAll(/\.style\.transition\s*=\s*['"`]([^'"`]+)/g)) for (const part of m[1].split(',')) { const prop = part.trim().split(/\s+/)[0]; if (LAYOUT_PROPS.test(prop)) add(u.file, t, m.index, 'E', 'css-layout-anim', `style.transition on '${prop}' (layout)`); }
  }
}

/* ---------- walk ---------- */
const exts = new Set(['.html', '.htm', '.js', '.mjs', '.css']);
const byDir = new Map();
function walk(p) {
  const s = statSync(p);
  if (s.isDirectory()) { for (const n of readdirSync(p)) if (n !== 'node_modules' && !n.startsWith('.')) walk(join(p, n)); return; }
  if (!exts.has(extname(p).toLowerCase())) return;
  const dir = join(p, '..'); if (!byDir.has(dir)) byDir.set(dir, []); byDir.get(dir).push(p);
}
for (const r of roots) walk(r);
// a prototype's lib/ folder belongs to its parent unit, so registrars and functions resolve across it
for (const [dir, files] of [...byDir]) { if (/[\\/]lib$/.test(dir) && byDir.has(join(dir, '..'))) { byDir.get(join(dir, '..')).push(...files); byDir.delete(dir); } }
for (const files of byDir.values()) analyzeUnit(files);

findings.sort((a, b) => a.file.localeCompare(b.file) || a.line - b.line);
const errs = findings.filter((f) => f.sev === 'E').length, warns = findings.length - errs;
for (const f of findings) if (!quiet || f.sev === 'E') console.log(`${relative(process.cwd(), f.file).replace(/\\/g, '/')}:${f.line}:${f.col} ${f.sev === 'E' ? 'error' : 'warn '} ${f.rule}: ${f.msg}`);
console.log(`perf-lint: ${errs} error(s), ${warns} warning(s) in ${[...byDir.values()].flat().length} file(s)`);
process.exit(errs || (strict && warns) ? 1 : 0);
