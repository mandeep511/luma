#!/usr/bin/env node
/**
 * `luma` — drive Gallery from a terminal.
 *
 * It speaks two transports, both first-class in the app:
 *  - `adb shell content call` against `<applicationId>.automation` for synchronous commands
 *    (click, tree, settings, indexing) with a JSON answer;
 *  - `am start` with `luma://<route>` for opening a destination, cold or warm.
 *
 * No UI coordinates are needed for the primary path. The accessibility fallback
 * (`act` -> semantics, `find`) covers controls that are not registered individually.
 *
 * Usage: `node tools/automation/luma.mjs help`
 */
import { spawnSync } from "node:child_process";
import { writeFileSync, mkdirSync } from "node:fs";
import { dirname, resolve } from "node:path";

const APP_ID = "app.luma.gallery";
const DEBUG_ID = "app.luma.gallery.debug";
const ACTIVITY = "app.luma.app.MainActivity";

const argv = process.argv.slice(2);
const flags = { device: null, package: null, json: false, timeout: 15000 };
const positional = [];
for (let i = 0; i < argv.length; i++) {
  const arg = argv[i];
  const take = () => argv[++i] ?? "";
  if (arg === "-s" || arg === "--device") flags.device = take();
  else if (arg === "-p" || arg === "--package") flags.package = take();
  else if (arg === "--json") flags.json = true;
  else if (arg === "--timeout") flags.timeout = Number(take()) || flags.timeout;
  else if (arg === "-h" || arg === "--help") positional.push("help");
  else positional.push(arg);
}

const command = (positional[0] ?? "help").toLowerCase();
const rest = positional.slice(1);

function adb(args, { encoding = "utf8", timeout = 60000 } = {}) {
  const full = flags.device ? ["-s", flags.device, ...args] : args;
  return spawnSync("adb", full, { encoding, timeout, maxBuffer: 16 * 1024 * 1024 });
}

function fail(message, code = 1) {
  process.stderr.write(`luma: ${message}\n`);
  process.exit(code);
}

function adbOut(args) {
  const result = adb(args);
  if (result.error) fail(`cannot run adb: ${result.error.message}`);
  if (result.status !== 0) {
    const detail = (result.stderr || result.stdout || "").trim();
    fail(`adb ${args.join(" ")} failed${detail ? `: ${detail}` : ""}`);
  }
  return (result.stdout || "").trim();
}

function pickDevice() {
  const lines = adbOut(["devices"]).split(/\r?\n/).slice(1);
  const devices = lines
    .map((line) => line.trim().split(/\s+/))
    .filter((parts) => parts[1] === "device")
    .map((parts) => parts[0]);
  if (!devices.length) fail("no adb device is connected");
  if (!flags.device) flags.device = devices[0];
  return flags.device;
}

function resolvePackage() {
  if (flags.package) return flags.package;
  const listed = adbOut(["shell", "pm", "list", "packages", APP_ID]);
  const packages = listed
    .split(/\r?\n/)
    .map((line) => line.replace(/^package:/, "").trim())
    .filter(Boolean);
  flags.package = packages.includes(DEBUG_ID)
    ? DEBUG_ID
    : packages.includes(APP_ID)
      ? APP_ID
      : DEBUG_ID;
  return flags.package;
}

function authority() {
  return `${resolvePackage()}.automation`;
}

function encodeArg(value) {
  const json = JSON.stringify(value ?? {});
  return "b64:" + Buffer.from(json, "utf8").toString("base64url");
}

function decodeResult(raw) {
  const text = String(raw ?? "");
  const match = text.match(/result=(b64:[A-Za-z0-9_-]+)/);
  if (!match) return null;
  const json = Buffer.from(match[1].slice(4), "base64url").toString("utf8");
  return JSON.parse(json);
}

async function call(method, payload = {}, { retries = 1 } = {}) {
  for (let attempt = 0; attempt <= retries; attempt++) {
    const result = adb([
      "shell",
      "content",
      "call",
      "--uri",
      `content://${authority()}/command`,
      "--method",
      method,
      "--arg",
      encodeArg(payload),
    ]);
    const text = `${result.stdout || ""}\n${result.stderr || ""}`;
    if (result.error) fail(`cannot run adb: ${result.error.message}`);
    const data = decodeResult(text);
    if (data) {
      if (data.ok === false) {
        const error = new Error(data.error || data.errorCode || "command failed");
        error.payload = data;
        throw error;
      }
      return data;
    }
    if (/not found|Unknown URI|Unable to find|SecurityException/i.test(text)) {
      if (attempt === 0) {
        ensureApp();
        continue;
      }
      fail(
        `the automation provider was not found for ${resolvePackage()}.\n` +
          `Install the debug build: ./gradlew :app:installDebug\n${text.trim()}`,
      );
    }
    const errorMatch = text.match(/error=([^,}\]]+)/);
    if (/ok=false/.test(text) && errorMatch) {
      const error = new Error(errorMatch[1].trim());
      error.payload = { ok: false, error: errorMatch[1].trim() };
      throw error;
    }
    if (/forbidden/i.test(text)) {
      fail("the app refused this caller; only adb shell, root or the app itself may automate it");
    }
    if (attempt === 0) {
      ensureApp();
      continue;
    }
    fail(`unexpected content-call output:\n${text.trim()}`);
  }
  fail("command failed");
}

function pingOrNull() {
  const result = adb([
    "shell",
    "content",
    "call",
    "--uri",
    `content://${authority()}/command`,
    "--method",
    "ping",
  ]);
  if (result.error || result.status !== 0) return null;
  try {
    return decodeResult(result.stdout);
  } catch {
    return null;
  }
}

function ensureApp() {
  const pkg = resolvePackage();
  const ping = pingOrNull();
  if (ping?.uiAttached && ping?.appVisible) return;
  const deadline = Date.now() + Math.max(flags.timeout, 45000);
  // A different activity can sit on top of Gallery's task (for example the system photo
  // viewer). A plain start then reports "delivered to top" while Gallery is still hidden, so a
  // cold or displaced app gets a fresh task. Data is never cleared. Do not use `-W`: the system's
  // own process-start timeout can kill a slow debug cold start before it composes.
  if (!ping?.uiAttached) {
    adb([
      "shell",
      "am",
      "start",
      "-f",
      "0x10008000",
      "-n",
      `${pkg}/${ACTIVITY}`,
    ]);
  } else {
    adb(["shell", "am", "start", "-n", `${pkg}/${ACTIVITY}`]);
  }
  while (Date.now() < deadline) {
    const current = pingOrNull();
    if (current?.uiAttached) return;
    sleep(250);
  }
  fail(
    `Gallery started but its automation host did not attach. Check: adb logcat -s LumaAutomation\n` +
      `package ${pkg}`,
  );
}

function startDeepLink(route, mode = "reset") {
  const pkg = resolvePackage();
  const result = adb([
    "shell",
    "am",
    "start",
    "-a",
    "android.intent.action.VIEW",
    "-d",
    `luma://${route}`,
    "--es",
    "luma.mode",
    mode,
    "-n",
    `${pkg}/${ACTIVITY}`,
  ]);
  const text = `${result.stdout || ""}${result.stderr || ""}`;
  if (result.status !== 0 || /Error|Exception/.test(text)) {
    fail(`could not launch ${route}: ${text.trim()}`);
  }
}

function sleep(ms) {
  Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, ms);
}

function routeSpec(input) {
  let text = String(input ?? "").trim();
  if (!text) fail("a route is required, for example: viewer/42?origin=all");
  if (text.startsWith("luma://")) text = text.slice("luma://".length);
  if (text.startsWith("open/")) text = text.slice("open/".length);
  const [path, query = ""] = text.split("?");
  const segments = path.split("/").filter(Boolean);
  const screen = (segments.shift() ?? "").toLowerCase();
  const args = {};
  if (segments.length && screen !== "settings") args.id = segments[0];
  if (screen === "settings" && segments.length) args.highlight = segments.join("/");
  for (const pair of query.split("&")) {
    if (!pair) continue;
    const at = pair.indexOf("=");
    const key = decodeURIComponent(at >= 0 ? pair.slice(0, at) : pair);
    const value = at >= 0 ? decodeURIComponent(pair.slice(at + 1)) : "";
    if (value) args[key] = value;
  }
  return { screen, args, canonical: text };
}

function matchesRoute(state, spec) {
  if (!state || state.screen !== spec.screen) return false;
  const wantedId = spec.args.id;
  if (wantedId && String(state.args?.id ?? "") !== String(wantedId)) return false;
  return true;
}

async function waitFor(predicate, description, timeoutMs = flags.timeout) {
  const deadline = Date.now() + timeoutMs;
  let last = null;
  while (Date.now() < deadline) {
    try {
      last = await call("state");
      if (predicate(last)) return last;
    } catch {
      /* app may be restarting; keep waiting */
    }
    sleep(120);
  }
  fail(`timed out waiting for ${description}. last state: ${JSON.stringify(last)}`);
}

function printJson(value) {
  process.stdout.write(JSON.stringify(value, null, 2) + "\n");
}

function stateSummary(state) {
  const stack = (state.stack || []).map((entry) => entry.route).join(" > ");
  const lines = [
    `screen:  ${state.screen}`,
    `route:   ${state.route}`,
    `stack:   ${stack}`,
    `nodes:   ${state.nodes}`,
    `back:    ${state.canGoBack ? "yes" : "no"}`,
    `attached:${state.uiAttached ? " yes" : " no"}`,
  ];
  if (state.args && Object.keys(state.args).length) {
    lines.push(`args:    ${JSON.stringify(state.args)}`);
  }
  if (state.mediaId != null) lines.push(`photo:   ${state.mediaId}`);
  return lines.join("\n");
}

function printTree(tree) {
  for (const node of tree.nodes || []) {
    const bounds = node.bounds ? node.bounds.map((v) => Math.round(v)).join(",") : "-";
    const bits = [
      node.id.padEnd(28),
      (node.role || "").padEnd(8),
      node.actionable ? "act" : "   ",
      node.enabled ? "on " : "off",
      bounds.padEnd(20),
      node.label || "",
    ];
    process.stdout.write(bits.join(" ") + "\n");
  }
}

function printSemantics(tree) {
  for (const node of tree.nodes || []) {
    const indent = "  ".repeat(Math.min(node.depth, 12));
    const label = node.tag || node.text || node.desc || node.className || "";
    const actions = (node.actions || []).join(",");
    const bounds = (node.bounds || []).map((v) => Math.round(v)).join(",");
    if (!label && !actions) continue;
    process.stdout.write(
      `${indent}${label}${node.tag && node.text ? ` "${node.text}"` : ""}` +
        `${actions ? ` [${actions}]` : ""}${bounds ? ` {${bounds}}` : ""}\n`,
    );
  }
}

async function openRoute(route, mode) {
  pickDevice();
  resolvePackage();
  const spec = routeSpec(route);
  // Bring the activity forward (cold or warm), then drive the same queue the deep link uses. This
  // avoids remote-shell quoting entirely and makes open/ push deterministic.
  ensureApp();
  const response = await call("navigate", { route: spec.canonical, mode });
  const state = await waitFor(
    (s) => matchesRoute(s, spec),
    `${spec.screen}${spec.args.id ? `/${spec.args.id}` : ""}`,
  );
  return { response, state };
}

function screenshot(path) {
  const target = resolve(
    path || `luma-${new Date().toISOString().replace(/[:.]/g, "-")}.png`,
  );
  mkdirSync(dirname(target), { recursive: true });
  const shot = adb(["exec-out", "screencap", "-p"], { encoding: "buffer" });
  if (shot.status !== 0 || !shot.stdout?.length) fail("screencap failed");
  writeFileSync(target, shot.stdout);
  return target;
}

function help() {
  process.stdout.write(`luma — Gallery automation CLI

Global flags: -s <device>  -p <package>  --json  --timeout <ms>

  luma doctor                     check adb, device, app and provider
  luma ping                       app/package/version and current route
  luma manifest                   every route, command and stable control id
  luma state [--json]             current screen, route, stack, node count
  luma open <route> [--push|--replace]   open deterministically (reset by default)
  luma push <route>               push above the current screen
  luma root all|folders|explore   select a root destination
  luma back                       pop one destination
  luma act <id> [--action click|longClick|scrollForward|scrollBackward|setText] [--text <text>]
                                  run a control action (id may be a control id or a semantics node id)
  luma click <id>                 alias for act
  luma tree [--json]              registered controls with ids/bounds
  luma ui [--json]                full accessibility tree (tags/text/bounds)
  luma find <text>                print semantic nodes matching text/tag
  luma library [--count N] [--offset N] [--sort taken|added|modified]
                                  catalog ids to open in the viewer
  luma type <text> [--into <id>]  set text through accessibility (default search.field)
  luma scroll <forward|backward> [--id <id>]
  luma wait <screen|tag>          wait for a screen or registered control
  luma events [--since N]         automation trace
  luma settings list [query]      settings registry
  luma settings get <id>          current typed value
  luma settings set <id> <value>  persist a typed value
  luma index status|start|pause|finish
  luma shot [path]                screenshot to disk
  luma demo                       navigable tour with state at every stop

Routes: ${"all, folders, folders?scope=collections, folder/<id>, collection/<id>, explore, search?q=…, viewer/<id>?origin=all, person/<id>, people, settings?highlight=<setting>, memories, wardrobe, documents, things, recently-deleted, sources, diagnostics, locked, editor/<id>, collage?ids=1,2"}

Examples:
  luma open viewer/42?origin=all
  luma open settings?highlight=ai.faces
  luma act dock.folders
  luma tree
  luma settings set appearance.theme dark
`);
}

async function main() {
  if (command === "help") return help();

  if (command === "doctor") {
    pickDevice();
    const pkg = resolvePackage();
    let ping = null;
    let error = null;
    try {
      ping = await call("ping", {}, { retries: 0 });
    } catch (e) {
      error = e.message;
    }
    const report = {
      device: flags.device,
      package: pkg,
      installed: adb(["shell", "pm", "path", pkg]).status === 0,
      provider: `${pkg}.automation`,
      ping,
      error,
      android: adbOut(["shell", "getprop", "ro.build.version.release"]),
    };
    if (flags.json) printJson(report);
    else {
      process.stdout.write(
        `device:   ${report.device}\n` +
          `package:  ${report.package}${report.installed ? "" : "  (not installed)"}\n` +
          `provider: ${report.provider}\n` +
          `android:  ${report.android}\n` +
          `provider: ${ping ? "ready at " + ping.state : `NOT READY (${error})`}\n`,
      );
    }
    return;
  }

  pickDevice();
  resolvePackage();

  const needsUi = new Set([
    "open",
    "push",
    "root",
    "back",
    "act",
    "click",
    "tree",
    "ui",
    "find",
    "type",
    "scroll",
    "wait",
    "shot",
    "demo",
  ]);
  if (needsUi.has(command)) ensureApp();

  switch (command) {
    case "ping":
    case "manifest":
    case "events": {
      const payload = command === "events" ? { since: Number(rest[0] ?? 0) } : {};
      const data = await call(command, payload);
      if (flags.json) printJson(data);
      else if (command === "ping") {
        process.stdout.write(
          `${data.app} ${data.versionName} (${data.buildType}) on ${data.device}\n` +
            `package ${data.package} · automation v${data.automationVersion} · ${data.nodes} nodes\n` +
            `route   ${data.state}\n`,
        );
      } else if (command === "manifest") {
        process.stdout.write(
          `${data.app} automation v${data.automationVersion}\n` +
            `route scheme: ${data.routeScheme}\n` +
            `provider:     ${data.providerAuthority}\n\n` +
            `screens:\n${data.screens
              .map((s) => `  ${s.example.padEnd(38)} ${s.note}`)
              .join("\n")}\n\n` +
            `commands:\n${Object.entries(data.commands)
              .map(([k, v]) => `  ${k.padEnd(18)} ${v}`)
              .join("\n")}\n`,
        );
      } else {
        for (const e of data.events) {
          process.stdout.write(`${String(e.seq).padStart(4)} ${e.type.padEnd(10)} ${e.message}\n`);
        }
      }
      return;
    }

    case "state": {
      const data = await call("state");
      if (flags.json) printJson(data);
      else process.stdout.write(stateSummary(data) + "\n");
      return;
    }

    case "open":
    case "push": {
      const route = rest[0];
      if (!route) fail(`usage: luma ${command} <route>`);
      const mode = command === "push" ? "push" : rest.includes("--push") ? "push" : "reset";
      const { state } = await openRoute(route, mode);
      if (flags.json) printJson(state);
      else process.stdout.write(stateSummary(state) + "\n");
      return;
    }

    case "root": {
      const name = (rest[0] ?? "").toLowerCase();
      const index = { all: 0, folders: 1, explore: 2 }[name];
      if (index === undefined) fail("usage: luma root all|folders|explore");
      await call("root", { index });
      const state = await waitFor((s) => s.screen === name, name);
      if (flags.json) printJson(state);
      else process.stdout.write(stateSummary(state) + "\n");
      return;
    }

    case "back": {
      const before = await call("state");
      const result = await call("back");
      if (result.changed === false) {
        if (flags.json) printJson(before);
        else process.stdout.write(stateSummary(before) + "\n(at root; nothing to pop)\n");
        return;
      }
      const state = await waitFor(
        (s) => s.sequence !== before.sequence,
        "the previous screen",
      );
      if (flags.json) printJson(state);
      else process.stdout.write(stateSummary(state) + "\n");
      return;
    }

    case "act":
    case "click": {
      const id = rest[0];
      if (!id) fail("usage: luma act <control-id|node-id> [--action <action>] [--text <text>]");
      const textAt = rest.indexOf("--text");
      const text = textAt >= 0 ? rest[textAt + 1] : undefined;
      const actionAt = rest.indexOf("--action");
      const explicit = actionAt >= 0 ? rest[actionAt + 1] : undefined;
      // `setText` implies its payload; every other action is passed through as asked, so a
      // long press (selection mode) or a programmatic scroll is expressible without coordinates.
      const payload =
        text !== undefined
          ? { id, action: explicit ?? "setText", text }
          : explicit
            ? { id, action: explicit }
            : { id };
      const data = await call("act", payload);
      if (flags.json) printJson(data);
      else
        process.stdout.write(
          `acted ${data.id ?? id} via ${data.via ?? "node"}${data.ok === false ? " (not performed)" : ""}\n`,
        );
      return;
    }

    case "tree": {
      const data = await call("tree");
      if (flags.json) printJson(data);
      else printTree(data);
      return;
    }

    case "library": {
      let count = 20;
      let offset = 0;
      let sort = "taken";
      for (let i = 0; i < rest.length; i++) {
        if (rest[i] === "--count") count = Number(rest[++i]) || count;
        else if (rest[i] === "--offset") offset = Number(rest[++i]) || 0;
        else if (rest[i] === "--sort") sort = rest[++i] || sort;
      }
      const data = await call("library", { count, offset, sort });
      if (flags.json) printJson(data);
      else {
        process.stdout.write(`${data.total} ${data.sort} items\n`);
        for (const item of data.items) {
          const date = item.sortKey ? new Date(item.sortKey).toISOString().slice(0, 10) : "-";
          process.stdout.write(
            `${String(item.id).padStart(8)}  ${item.kind.padEnd(5)} ${date}  ${item.name}\n`,
          );
        }
      }
      return;
    }

    case "ui": {
      const data = await call("semantics");
      if (flags.json) printJson(data);
      else printSemantics(data.tree);
      return;
    }

    case "find": {
      const needle = rest.join(" ").toLowerCase();
      if (!needle) fail("usage: luma find <text|tag>");
      const data = await call("semantics");
      const matches = (data.tree.nodes || []).filter((n) =>
        [n.tag, n.text, n.desc, n.className].some((v) => v && v.toLowerCase().includes(needle)),
      );
      if (flags.json) printJson({ matches });
      else if (!matches.length) process.stdout.write("no match\n");
      else printSemantics({ nodes: matches });
      return;
    }

    case "type": {
      const text = rest.filter((arg) => arg !== "--into").join(" ");
      const at = rest.indexOf("--into");
      const id = at >= 0 ? rest[at + 1] : "search.field";
      const value = at >= 0 ? rest.slice(0, at).join(" ") : text;
      if (!value) fail("usage: luma type <text> [--into <control-id>]");
      const data = await call("semantics.act", {
        id,
        action: "setText",
        text: value,
      });
      if (flags.json) printJson(data);
      else process.stdout.write(`set ${id} = ${JSON.stringify(value)}\n`);
      return;
    }

    case "scroll": {
      const direction = (rest[0] ?? "forward").toLowerCase();
      const action = direction.startsWith("back") ? "scrollBackward" : "scrollForward";
      const at = rest.indexOf("--id");
      const id = at >= 0 ? rest[at + 1] : undefined;
      const data = await call("semantics.act", id ? { id, action } : { action });
      if (flags.json) printJson(data);
      else process.stdout.write(`${action} ${data.ok === false ? "not performed" : "ok"}\n`);
      return;
    }

    case "wait": {
      const target = rest[0];
      if (!target) fail("usage: luma wait <screen|control-id|text>");
      const deadline = Date.now() + flags.timeout;
      let lastSemantics = 0;
      while (Date.now() < deadline) {
        const state = await call("state").catch(() => null);
        if (state?.screen === target) {
          process.stdout.write(stateSummary(state) + "\n");
          return;
        }
        const tree = await call("tree").catch(() => null);
        if ((tree?.nodes || []).some((n) => n.id === target)) {
          const node = tree.nodes.find((n) => n.id === target);
          process.stdout.write(`found ${node.id}${node.label ? ` (${node.label})` : ""}\n`);
          return;
        }
        // Fall back to the accessibility semantics tree for visible labels and text.
        if (Date.now() - lastSemantics > 700) {
          lastSemantics = Date.now();
          const ui = await call("semantics").catch(() => null);
          const hit = (ui?.tree?.nodes || []).find(
            (n) =>
              n.tag === target ||
              n.text === target ||
              n.desc === target ||
              (n.text && n.text.toLowerCase().startsWith(target.toLowerCase() + " ")),
          );
          if (hit) {
            process.stdout.write(
              `found ${hit.tag || hit.text || hit.desc}${hit.actions ? ` [${hit.actions.join(",")}]` : ""}\n`,
            );
            return;
          }
        }
        sleep(150);
      }
      fail(`timed out waiting for ${target}`);
      return;
    }

    case "settings": {
      const sub = (rest[0] ?? "list").toLowerCase();
      if (sub === "list") {
        const q = rest.slice(1).join(" ");
        const data = await call("settings.list", q ? { q } : {});
        if (flags.json) printJson(data);
        else {
          for (const s of data.settings) {
            process.stdout.write(
              `${s.id.padEnd(38)} ${s.type.padEnd(9)} ${s.page.padEnd(10)} ${s.label}\n`,
            );
          }
        }
        return;
      }
      if (sub === "get") {
        const id = rest[1];
        if (!id) fail("usage: luma settings get <id>");
        const data = await call("settings.get", { id });
        if (flags.json) printJson(data);
        else process.stdout.write(`${data.id} = ${JSON.stringify(data.value)}\n`);
        return;
      }
      if (sub === "set") {
        const id = rest[1];
        const value = rest.slice(2).join(" ");
        if (!id || !value) fail("usage: luma settings set <id> <value>");
        const data = await call("settings.set", { id, value });
        if (flags.json) printJson(data);
        else process.stdout.write(`${data.id} = ${JSON.stringify(data.value)}\n`);
        return;
      }
      fail("usage: luma settings list|get|set");
      return;
    }

    case "index": {
      const sub = (rest[0] ?? "status").toLowerCase();
      if (sub === "status") {
        const data = await call("index.status");
        if (flags.json) printJson(data);
        else {
          const eta = data.etaMinutes == null ? "unknown" : `${data.etaMinutes}m`;
          process.stdout.write(
            `phase ${data.phase} · ${data.searchable}/${data.total} (${data.percent}%)` +
              `${data.waitingFor ? ` · waiting for ${data.waitingFor}` : ""} · eta ${eta}\n`,
          );
        }
        return;
      }
      if (sub === "start" || sub === "resume") {
        const data = await call("index.resume");
        if (flags.json) printJson(data);
        else process.stdout.write(`resume: ${data.ok ? "accepted" : "refused"}\n`);
        return;
      }
      if (sub === "pause" || sub === "finish") {
        const data = await call(`index.${sub}`);
        if (flags.json) printJson(data);
        else process.stdout.write(`${sub}: ${data.ok ? "accepted" : "refused"}\n`);
        return;
      }
      fail("usage: luma index status|start|pause|finish");
      return;
    }

    case "shot": {
      const path = screenshot(rest[0]);
      process.stdout.write(`${path}\n`);
      return;
    }

    case "demo": {
      // A deterministic, agent-readable tour. Every stop prints the route the app really reached.
      const stops = [
        ["root", "all"],
        ["root", "folders"],
        ["root", "explore"],
        ["open", "settings?highlight=ai.faces"],
        ["open", "people"],
        ["open", "recently-deleted"],
        ["open", "all"],
      ];
      for (const [kind, value] of stops) {
        let state;
        if (kind === "root") {
          await call("root", { index: { all: 0, folders: 1, explore: 2 }[value] });
          state = await waitFor((s) => s.screen === value, value);
        } else {
          ({ state } = await openRoute(value, "reset"));
        }
        process.stdout.write(`• ${value.padEnd(32)} -> ${state.route}\n`);
      }
      const shot = screenshot(rest[0]);
      process.stdout.write(`screenshot: ${shot}\n`);
      return;
    }

    default:
      help();
      fail(`unknown command: ${command}`, 2);
  }
}

main().catch((error) => {
  if (flags.json && error.payload) printJson(error.payload);
  else fail(error.message || String(error));
});
