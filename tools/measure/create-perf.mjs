#!/usr/bin/env node
/**
 * Measures the journeys the Create and editor features are judged on, over a synthetic library or
 * the real one, on a physical device:
 *
 *   1. select 9 photos -> Create -> Collage -> pan a photo -> change format/template -> Save
 *   2. open a real photo -> Adjust panel -> drag Exposure -> discard
 *   3. select all -> Create -> Collection -> name -> create -> Undo
 *
 * It reads `dumpsys gfxinfo` (frame timing) and `dumpsys meminfo` (PSS) for each bucket and writes
 * a Markdown table plus the raw dumps next to it.
 *
 * Safety: the owner's phone is a daily device, not a bench. The script refuses to start while
 * another app is in the foreground, while the screen is asleep, or while the keyguard is up,
 * unless `--force` is passed. It never changes device-global state and never touches owner photos:
 * the library is the app's own synthetic source, scoped to the benchmark package.
 *
 * Usage:
 *   node tools/measure/create-perf.mjs --plan
 *   node tools/measure/create-perf.mjs --install
 *   node tools/measure/create-perf.mjs --device 51031VDAQ0008S --seed 3000
 *
 * The first run of a freshly installed benchmark package needs a human: finish onboarding and
 * grant photo access once. After that, this command is repeatable.
 */
import { spawnSync } from "node:child_process";
import { existsSync, mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const APP_DIR = resolve(dirname(fileURLToPath(import.meta.url)), "../..");
const LUMA = join(APP_DIR, "tools/automation/luma.mjs");
const APK = join(APP_DIR, "app/build/outputs/apk/benchmark/app-benchmark.apk");

const opts = parseArgs(process.argv.slice(2));
const DEVICE = opts.device ?? (opts.selfTest ? null : firstDevice());
const PKG = opts.package;
const PHOTO_LABEL = "Photo";

main().catch((error) => {
  fail(error instanceof Error ? error.message : String(error));
});

async function main() {
  heading();
  if (opts.selfTest) {
    selfTest();
    return;
  }
  preflight();
  if (opts.plan) {
    printPlan();
    return;
  }

  if (opts.install) installBenchmark();
  requireInstalled();

  const outDir = join(APP_DIR, "tools/measure/out", stamp());
  mkdirSync(outDir, { recursive: true });

  await seed(opts.seed);
  await waitForApp();
  await openAll();
  await waitPhotos(9);
  const libraryCount = await assertSeedOnly();
  await settle(1_000);

  const collage = await measureCollage(outDir);
  const editor = await measureEditor(outDir);
  const collection = await measureCollection(outDir);

  const summary = {
    measuredAt: new Date().toISOString(),
    device: {
      serial: DEVICE,
      model: adbOut(["shell", "getprop", "ro.product.model"]),
      api: adbOut(["shell", "getprop", "ro.build.version.sdk"]),
    },
    package: PKG,
    seed: opts.seed,
    libraryCount,
    collage,
    editor,
    collection,
  };
  writeFileSync(join(outDir, "summary.json"), `${JSON.stringify(summary, null, 2)}\n`);
  const markdown = renderMarkdown(summary);
  writeFileSync(join(outDir, "summary.md"), markdown);
  process.stdout.write(`\n${markdown}\n`);
  process.stdout.write(`raw dumps: ${outDir}\n`);
}

// ---------------------------------------------------------------- scenarios

async function measureCollage(outDir) {
  step("Collage: select 9 -> Create -> Collage");
  await openAll();
  await waitPhotos(9);
  await resetGfx();

  const openStart = Date.now();
  await selectPhotos(9);
  await clickText("Create", "the Create tile");
  await clickText("Collage", "the Collage card");
  await waitText(/Photo 1 of 9/, 30_000, "the 9-slot canvas");
  const openMs = Date.now() - openStart;
  await settle(700);
  const open = await snapshot(outDir, "collage-open");

  step("Collage: change format and template");
  await resetGfx();
  await clickText("Format", "the Format tool");
  await clickText("4:5", "the 4:5 format");
  await clickText("Layout", "the Layout tool");
  await clickText("Hero", "the Hero style");
  // Framing is opened by the first gesture, by design; the pan runs after the tool choices so the
  // context does not replace the rail mid-journey.
  step("Collage: pan (the framing context opens)");
  await swipeCanvas(0.62, 0.38);
  await swipeCanvas(0.38, 0.62);
  await settle(500);
  const edit = await snapshot(outDir, "collage-edit");

  step("Collage: save");
  await resetGfx();
  const saveStart = Date.now();
  await clickText("Save", "the Save button");
  await waitText(/Saved .*Pictures\/Gallery/, 120_000, "the saved snackbar");
  const saveMs = Date.now() - saveStart;
  const save = await snapshot(outDir, "collage-save");

  step("Collage: leave the editor");
  await luma(["open", "all"]);
  await waitPhotos(6);

  // The 9-photo open bucket above is polluted by the harness's own work: one long press, eight
  // selection taps and a sheet animation all land inside the window. This bucket opens the same
  // route straight from the grid, so it measures the screen's own composition and nothing else.
  step("Collage: open the route directly (8 photos, no selection)");
  const routeIds = (await lumaJson(["library", "--count", "8"]))
    .items.filter((item) => item.kind === "image")
    .slice(0, 8)
    .map((item) => item.id)
    .join(",");
  await luma(["open", "all"]);
  await settle(400);
  await resetGfx();
  const routeStart = Date.now();
  await luma(["open", `collage?ids=${routeIds}`]);
  await settle(1500);
  const routeMs = Date.now() - routeStart;
  const route = await snapshot(outDir, "collage-route-open");
  await luma(["open", "all"]);
  await waitPhotos(6);

  return {
    openMs,
    saveMs,
    routeMs,
    buckets: { open, edit, save, route },
  };
}

async function measureEditor(outDir) {
  step("Editor: open a real photo, then Adjust");
  const items = (await lumaJson(["library", "--count", "12"])).items ?? [];
  // A synthetic fixture has no file behind it; the editor would fail with "can't be opened".
  const photo = items.find(
    (item) => item.kind === "image" && !String(item.uri ?? "").startsWith("luma-synthetic:"),
  );
  if (!photo) {
    warn("no real photo available for the editor bucket; skipping it (seed-only profile)");
    return null;
  }
  await openAll();
  await settle(400);
  await resetGfx();
  const openStart = Date.now();
  await luma(["open", `editor?id=${photo.id}`]);
  await waitText(/^(Frame|Look|Adjust|Markup)$/, 60_000, "the editor screen");
  const openMs = Date.now() - openStart;
  await settle(800);
  const open = await snapshot(outDir, "editor-open");

  step("Editor: the Adjust panel (chips, live value, slider)");
  await resetGfx();
  await clickText("Adjust", "the Adjust tool");
  await waitText(/^Exposure$/, 15_000, "the Adjust panel");
  await settle(300);
  const adjust = await snapshot(outDir, "editor-adjust");

  step("Editor: drag the Exposure slider");
  await resetGfx();
  const slider = await waitFor(
    async () => {
      // The slider's own label row is wide; the chip with the same text is not.
      const nodes = await ui();
      return nodes.find(
        (node) =>
          node.text === "Exposure" && node.bounds && node.bounds[2] - node.bounds[0] > 400,
      );
    },
    10_000,
    "the Exposure slider label",
  );
  const [left, top, right, bottom] = slider.bounds;
  const y = Math.round(bottom + (bottom - top));
  const before = await sliderValue(slider);
  await adb([
    "shell",
    "input",
    "swipe",
    String(Math.round((left + right) / 2)),
    String(y),
    String(Math.round(left + (right - left) * 0.82)),
    String(y),
    "420",
  ]);
  await settle(400);
  const after = await sliderValue(slider);
  if (before != null && after != null && before === after && before === "0") {
    // A swallowed drag is worse than a slow one: it would record an empty bucket and look fast.
    warn("the Exposure drag did not move the value; the drag bucket is not a real measurement");
  }
  const drag = await snapshot(outDir, "editor-adjust-drag");

  step("Editor: close and discard, leaving no draft");
  await clickText("Close editor", "the editor close control");
  // The discard confirmation is a Dialog window: the Compose semantics provider only walks the
  // activity decor, so this one surface is driven through UiAutomator (as the collection dialog is).
  await tapWindowText("Discard", "the discard confirmation", 4_000).catch(() => null);
  await waitText(/^All$/, 15_000, "the grid after leaving the editor");
  await waitPhotos(2);

  return { openMs, buckets: { open, adjust, drag } };
}

async function measureCollection(outDir) {
  if (opts.seed === 0 && !opts.writeCollection) {
    // Select-all on a real library is the owner's whole 20k+ catalog: a collection that big is a
    // real write burst (even though it is undone). The synthetic profile still measures the 3,000
    // member write; a real-library run needs an explicit opt-in for this one journey.
    warn(
      "skipping the collection write: seed 0 means select-all would cover the real library " +
        "(pass --write-collection to measure it anyway)",
    );
    return null;
  }
  step(`Collection: select all -> Create -> Collection`);
  await openAll();
  await waitPhotos(9);
  await resetGfx();

  await longClickFirstPhoto();
  await waitText(/selected/, 10_000, "the selection sheet");
  await clickText("Select all", "Select all");
  await waitText(/^All /, 120_000, "the select-all count");

  const writeStart = Date.now();
  await clickText("Create", "the Create tile");
  await clickText("Collection", "the Collection card");
  // The naming dialog lives in its own window; the Compose semantics provider only sees the
  // activity. Drive that one surface with UiAutomator instead of blinding the whole harness.
  await fillCollectionName("Benchmark", outDir);
  await waitText(/^Created /, 240_000, "the created snackbar");
  const writeMs = Date.now() - writeStart;
  const created = await snapshot(outDir, "collection-create");

  // Undo is the snackbar's own token: it removes the arrangement, never a photo. Leaving 3,000
  // membership rows behind every run would slowly poison the next measurement.
  step("Collection: undo the write");
  try {
    await clickText("Undo", "Undo");
    await settle(500);
  } catch (error) {
    warn(
      "the Undo action was already gone; the benchmark collection stays in the catalog " +
        `(${error instanceof Error ? error.message : error})`,
    );
  }

  return { writeMs, bucket: created };
}

// ---------------------------------------------------------------- journeys

async function selectPhotos(count) {
  const photos = await waitFor(
    async () => photoNodes(await ui()).filter((node) => node.clickable && node.enabled),
   60_000,
    "clickable photo tiles",
  );
  if (photos.length < count) {
    throw new Error(
      `only ${photos.length} photo tiles are composed; need ${count}. The seeded grid is ` +
        "too small or the first-run overlay is still up.",
    );
  }
  // Selection mode is entered by a real long press; a later tap adds a photo.
  await beginSelection(photos[0]);
  await waitText(/selected/, 10_000, "the selection sheet");
  let selected = 1;
  while (selected < count) {
    const tree = await ui();
    const next = photoNodes(tree).find(
      (node) => node.clickable && node.enabled && !node.selected && node.nodeId !== photos[0].nodeId,
    );
    if (!next) {
      throw new Error(`selection stalled at ${selected} of ${count} photos`);
    }
    await luma(["act", String(next.nodeId)]);
    selected++;
    await settle(120);
  }
  await waitText(new RegExp(`^${count} selected`), 10_000, `${count} selected`);
}

async function longClickFirstPhoto() {
  const photos = await waitFor(
    async () => photoNodes(await ui()).filter((node) => node.clickable && node.enabled),
    60_000,
    "clickable photo tiles",
  );
  await beginSelection(photos[0]);
}

/**
 * Selection mode starts with a *real* long press: the tile exposes click semantics, not a
 * long-click action, so the automation node path cannot start it. Try the semantic action first and
 * fall back to a 900 ms hold at the tile's live bounds.
 */
async function beginSelection(tile) {
  try {
    const result = await lumaJson(["act", String(tile.nodeId), "--action", "longClick"]);
    if (result.ok !== false) return;
  } catch {
    // fall through to the touch hold
  }
  const [left, top, right, bottom] = tile.bounds;
  const x = Math.round((left + right) / 2);
  const y = Math.round((top + bottom) / 2);
  // A same-point `input swipe` sends a move event, which can cancel the press before the
  // long-press timeout; an explicit DOWN … UP pair holds without moving. On the release build the
  // swipe fallback never entered selection, and this does.
  await adb(["shell", "input", "motionevent", "DOWN", `${x}`, `${y}`]);
  await sleep(850);
  await adb(["shell", "input", "motionevent", "UP", `${x}`, `${y}`]);
  await settle(400);
}

async function swipeCanvas(fromFraction, toFraction) {
  const [width, height] = screenSize();
  const y = Math.round(height * 0.34);
  await adb([
    "shell",
    "input",
    "swipe",
    String(Math.round(width * fromFraction)),
    String(y),
    String(Math.round(width * toFraction)),
    String(y),
    "260",
  ]);
  await settle(120);
}

function photoNodes(nodes) {
  return nodes.filter(
    (node) => (node.desc === PHOTO_LABEL || node.text === PHOTO_LABEL) && node.bounds,
  );
}

// ---------------------------------------------------------------- ui helpers

async function ui() {
  const data = await lumaJson(["ui"]);
  return data.tree?.nodes ?? [];
}

/** The signed readout beside a slider's label row ("0", "+48"), or null when absent. */
async function sliderValue(labelNode) {
  const labelY = labelNode.bounds[1];
  const nodes = await ui();
  const value = nodes
    .filter(
      (node) =>
        /^[+-]?\d+$/.test((node.text ?? "").trim()) &&
        node.bounds &&
        Math.abs(node.bounds[1] - labelY) < 24,
    )
    .sort((a, b) => b.bounds[0] - a.bounds[0])[0];
  return value?.text ?? null;
}

async function clickText(text, what = text) {
  const target = await waitFor(
    async () => findClickableText(await ui(), text),
    15_000,
    what,
  );
  const result = await lumaJson(["act", String(target.nodeId)]);
  if (result.ok === false) throw new Error(`could not activate ${what}`);
}

/**
 * A label is often a child of the node that owns the click. Pick the clickable node with the
 * smallest area that contains the label's bounds, so a sheet card is not confused with its title.
 */
function findClickableText(nodes, text) {
  const labels = nodes.filter(
    (node) =>
      labelMatches(node.text, text) ||
      labelMatches(node.desc, text) ||
      node.tag === text,
  );
  if (!labels.length) return null;
  for (const label of labels) {
    if (label.clickable && label.enabled) return label;
  }
  const candidates = nodes.filter(
    (node) =>
      node.clickable &&
      node.enabled &&
      node.bounds &&
      labels.some((label) => contains(node.bounds, label.bounds)),
  );
  if (!candidates.length) return null;
  return candidates.sort((a, b) => area(a.bounds) - area(b.bounds))[0];
}

/**
 * Compose merges a row's title and supporting line into one text node ("Collage Turn 2–9 photos…").
 * A label match is therefore the whole value or its first line/word, never a substring.
 */
function labelMatches(value, text) {
  if (!value) return false;
  return value === text || value.startsWith(`${text} `) || value.startsWith(`${text}\n`);
}

function contains(outer, inner) {
  return (
    inner &&
    outer[0] <= inner[0] + 2 &&
    outer[1] <= inner[1] + 2 &&
    outer[2] >= inner[2] - 2 &&
    outer[3] >= inner[3] - 2
  );
}

function area(bounds) {
  return (bounds[2] - bounds[0]) * (bounds[3] - bounds[1]);
}

async function waitText(pattern, timeoutMs, what) {
  return waitFor(
    async () =>
      (await ui()).find(
        (node) => pattern.test(node.text ?? "") || pattern.test(node.desc ?? ""),
      ),
    timeoutMs,
    what,
  );
}

/**
 * The collection naming dialog is a Dialog window: the Compose semantics provider only walks the
 * activity decor, so the harness reads that one surface through UiAutomator. Everything else stays
 * on the typed semantics path.
 */
async function fillCollectionName(name, outDir) {
  const xmlPath = join(outDir, "collection-dialog.xml");
  let nodes = [];
  let field = null;
  for (let attempt = 0; attempt < 10 && !field; attempt++) {
    adb(["shell", "uiautomator", "dump", "/sdcard/luma-window.xml"]);
    adb(["pull", "/sdcard/luma-window.xml", xmlPath]);
    if (existsSync(xmlPath)) {
      nodes = parseUiNodes(readFileSync(xmlPath, "utf8"));
      field = nodes.find((node) => (node.class ?? "").includes("EditText"));
    }
    if (!field) await sleep(300);
  }
  if (!field) throw new Error("collection name field is absent from the dialog window");
  await tapUiNode(field);
  await sleep(200);
  await adb(["shell", "input", "text", name.replace(/\s+/g, "%s")]);
  await sleep(400);
  // Compose text fields can ignore injected key events (the field is focused, the IME is up, and
  // the text stays empty). Try explicit letter key events, then fail fast: waiting out the
  // "Created" timeout on an empty name looks like a write failure when it is a tooling one.
  const typedName = async () =>
    (await readDialogFieldText(outDir)).toLowerCase().includes(name.toLowerCase().slice(0, 4));
  if (!(await typedName())) {
    for (const ch of name.toUpperCase()) {
      if (ch >= "A" && ch <= "Z") {
        await adb(["shell", "input", "keyevent", String(29 + ch.charCodeAt(0) - 65)]);
      }
    }
    await sleep(400);
    if (!(await readDialogFieldText(outDir))) {
      throw new Error(
        "the collection dialog ignored injected text (field focused, still empty); " +
          "typing via adb does not reach Compose text fields",
      );
    }
  }
  // Hide the IME before reading bounds. Tapping the button while the keyboard is up can land on the
  // scrim once the IME animates away — the dialog moves down, the tap hits nothing, the dialog
  // closes and no collection is created. Back closes the IME first when one is showing.
  if (adbOut(["shell", "dumpsys", "input_method"]).includes("mInputShown=true")) {
    adb(["shell", "input", "keyevent", "4"]);
    await sleep(350);
  }
  // Read fresh bounds after the IME settles; the confirm button may have moved up.
  adb(["shell", "uiautomator", "dump", "/sdcard/luma-window.xml"]);
  adb(["pull", "/sdcard/luma-window.xml", xmlPath]);
  const after = parseUiNodes(readFileSync(xmlPath, "utf8"));
  const confirm = after.find((node) => (node.text ?? "") === "Create collection");
  if (!confirm) throw new Error("Create collection button is absent from the dialog window");
  await tapUiNode(confirm);
}

/** The dialog's current name text, or "" when it is empty or unreadable. */
async function readDialogFieldText(outDir) {
  const xmlPath = join(outDir, "collection-dialog.xml");
  adb(["shell", "uiautomator", "dump", "/sdcard/luma-window.xml"]);
  adb(["pull", "/sdcard/luma-window.xml", xmlPath]);
  if (!existsSync(xmlPath)) return "";
  const nodes = parseUiNodes(readFileSync(xmlPath, "utf8"));
  const field = nodes.find((node) => (node.class ?? "").includes("EditText"));
  return (field?.text ?? "").trim();
}

function parseUiNodes(xml) {
  const nodes = [];
  const nodeRe = /<node\b([^>]*)\/?>/g;
  let match;
  while ((match = nodeRe.exec(xml))) {
    const attrs = {};
    const attrRe = /([\w-]+)="([^"]*)"/g;
    let attr;
    while ((attr = attrRe.exec(match[1]))) attrs[attr[1]] = attr[2];
    const bounds = /\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]/.exec(attrs.bounds ?? "");
    if (bounds) {
      nodes.push({
        ...attrs,
        bounds: [Number(bounds[1]), Number(bounds[2]), Number(bounds[3]), Number(bounds[4])],
      });
    }
  }
  return nodes;
}

async function tapUiNode(node) {
  const [left, top, right, bottom] = node.bounds;
  await adb([
    "shell",
    "input",
    "tap",
    `${Math.round((left + right) / 2)}`,
    `${Math.round((top + bottom) / 2)}`,
  ]);
}

/**
 * A Dialog lives in its own window, so the Compose semantics tree of the activity does not contain
 * it. Dump the window with UiAutomator and tap the named control by its bounds.
 */async function tapWindowText(text, what = text, timeoutMs = 5_000) {
  const xmlPath = join(tmpdir(), "luma-window.xml");
  const deadline = Date.now() + timeoutMs;
  while (Date.now() < deadline) {
    adb(["shell", "rm", "-f", "/sdcard/luma-window.xml"]);
    adb(["shell", "uiautomator", "dump", "/sdcard/luma-window.xml"]);
    adb(["pull", "/sdcard/luma-window.xml", xmlPath]);
    if (existsSync(xmlPath)) {
      const nodes = parseUiNodes(readFileSync(xmlPath, "utf8"));
      const target = nodes.find(
        (node) => (node.text ?? "") === text || (node["content-desc"] ?? "") === text,
      );
      if (target) {
        await tapUiNode(target);
        return;
      }
    }
    await sleep(300);
  }
  throw new Error(`${what} ("${text}") did not appear in the window`);
}

async function waitPhotos(count) {
  try {
    await waitFor(
      async () => (photoNodes(await ui()).length >= count ? true : null),
      opts.seed >= 1_000 ? 180_000 : 60_000,
      `at least ${count} seeded photos`,
    );
  } catch (error) {
    throw new Error(
      `${error instanceof Error ? error.message : error}\n` +
        "A fresh benchmark install shows first-run onboarding over the grid: finish it once " +
        "(it is fine to decline full photo access). If the permission panel is still showing, " +
        "open the app once and choose \"Selected photos\" with none selected, then rerun.",
    );
  }
}

async function openAll() {
  await luma(["open", "all"]);
  await settle(250);
}

/**
 * The only reliable privacy gate: the catalog total must equal the seed. A permission check is not
 * enough — on the Pixel 9, granting READ_MEDIA_VISUAL_USER_SELECTED surfaced "All photos" and the
 * benchmark catalog held 21,940 owner photos beside the 3,000 synthetic ones.
 */
async function assertSeedOnly() {
  const nodes = await ui();
  const total = libraryTotal(nodes);
  if (total == null) {
    fail(
      "could not read the library count (the All title is absent). The grid is probably hidden by " +
        "the permission panel; a profile prepared for measurement needs photo access, and this " +
        "command will refuse if that access includes real photos.",
    );
  }
  if (total === opts.seed) return total;
  if (!opts.allowRealMedia) {
    fail(
      `the catalog holds ${total.toLocaleString()} items, not the ${opts.seed.toLocaleString()} ` +
        "seeded ones. Refusing to measure over the owner's library.\n" +
        "Use a device/profile whose photo access contains no personal photos, or pass " +
        "--allow-real-media if the owner has agreed to a metadata-only run.",
    );
  }
  warn(
    `measuring over ${total.toLocaleString()} catalog items (${opts.allowRealMedia ? "allowed by flag" : ""})`,
  );
  return total;
}

/** The All title ("24,954 photos") is the authoritative catalog size the guard compares. */
function libraryTotal(nodes) {
  const title = nodes.find((node) => /^[\d,]+\s+photos?$/i.test((node.text ?? "").trim()));
  return title ? Number(title.text.replace(/[^\d]/g, "")) : null;
}

// ---------------------------------------------------------------- measurement

async function resetGfx() {
  await adb(["shell", "dumpsys", "gfxinfo", PKG, "reset"]);
}

async function snapshot(outDir, name) {
  const gfxText = await adbOut(["shell", "dumpsys", "gfxinfo", PKG]);
  const frameStats = await adbOut(["shell", "dumpsys", "gfxinfo", PKG, "framestats"]);
  const memText = await adbOut(["shell", "dumpsys", "meminfo", PKG]);
  writeFileSync(join(outDir, `${name}-gfxinfo.txt`), gfxText);
  writeFileSync(join(outDir, `${name}-framestats.txt`), frameStats);
  writeFileSync(join(outDir, `${name}-meminfo.txt`), memText);
  return { gfx: parseGfx(gfxText), pssKb: parsePss(memText) };
}

function parseGfx(text) {
  const number = (pattern) => {
    const match = text.match(pattern);
    return match ? Number(match[1]) : null;
  };
  const percent = (pattern) => {
    const match = text.match(pattern);
    return match ? Number(match[1]) : null;
  };
  return {
    frames: number(/Total frames rendered:\s*(\d+)/),
    janky: number(/Janky frames[^:]*:\s*(\d+)/),
    jankyPercent: percent(/Janky frames[^:]*:\s*\d+\s*\(([\d.]+)%\)/),
    p50: number(/50th percentile:\s*(\d+)ms/),
    p90: number(/90th percentile:\s*(\d+)ms/),
    p95: number(/95th percentile:\s*(\d+)ms/),
    p99: number(/99th percentile:\s*(\d+)ms/),
    missedVsync: number(/Number Missed Vsync:\s*(\d+)/),
    slowUiThread: number(/Number Slow UI thread:\s*(\d+)/),
    slowBitmapUpload: number(/Number Slow bitmap uploads:\s*(\d+)/),
  };
}

function parsePss(text) {
  const total = text.match(/TOTAL PSS:\s*(\d+)/);
  if (total) return Number(total[1]);
  const legacy = text.match(/^\s*TOTAL\s+(\d+)/m);
  return legacy ? Number(legacy[1]) : null;
}

// ---------------------------------------------------------------- device

function preflight() {
  const window = adbOut(["shell", "dumpsys", "window"]);
  const focus = window.match(/mCurrentFocus=Window\{\S+ \S+ ([^/}\s]+)/)?.[1] ?? "unknown";
  const ownFocus = focus === PKG;
  const home = [
    "com.google.android.apps.nexuslauncher",
    "com.android.launcher3",
    "com.android.systemui",
  ].includes(focus);
  const awake = /mWakefulness=Awake/.test(adbOut(["shell", "dumpsys", "power"]));
  const locked =
    /mDreamingLockscreen=true|isStatusBarKeyguard=true|mShowingLockscreen=true/.test(window);

  process.stdout.write(
    `device   ${DEVICE}\n` +
      `focus    ${focus}${ownFocus ? " (target)" : ""}\n` +
      `screen   ${awake ? "awake" : "asleep"}${locked ? ", keyguard up" : ""}\n`,
  );

  if (!ownFocus && !home && !opts.force) {
    fail(
      `another app is in the foreground (${focus}). The owner's phone must not be taken over.\n` +
        "Ask for a free window, or pass --force to override deliberately.",
    );
  }
  if (!awake && !opts.force) {
    fail("the screen is asleep; wake the phone and leave it idle, or pass --force.");
  }
  if (locked && !opts.force) {
    fail("the keyguard is up; unlock the phone, or pass --force to have the script try.");
  }
  if (opts.force) {
    if (!awake) adb(["shell", "input", "keyevent", "KEYCODE_WAKEUP"]);
    if (locked) {
      adb(["shell", "wm", "dismiss-keyguard"]);
      adb(["shell", "input", "keyevent", "82"]);
    }
  }
}

function printPlan() {
  process.stdout.write(
    `
Plan for ${PKG} (seed ${opts.seed}):
  1. install ${opts.install ? "the benchmark APK" : "(skipped; pass --install to install)"}
  2. force-stop, launch with --ei luma.seedSynthetic ${opts.seed}, open All
  3. collage: select 9, Create -> Collage, pan, 4:5, Hero, Save; gfxinfo + meminfo per bucket
  4. collection: select all, Create -> Collection, name it, create, Undo
  5. write tools/measure/out/<stamp>/summary.{json,md} and the raw dumps

Nothing was installed, launched or changed by --plan.
`,
  );
}

function installBenchmark() {
  step(`installing ${APK}`);
  // No `-g`: the synthetic seed fills the grid (mediaCount > 0) without any photo permission, and
  // granting access would let select-all include the owner's real library.
  const result = spawnSync("adb", adbPrefix().concat(["install", "-r", APK]), {
    encoding: "utf8",
    timeout: 300_000,
  });
  if (result.status !== 0 || !/Success/i.test(result.stdout ?? "")) {
    fail(`install failed: ${(result.stderr || result.stdout || "").trim()}`);
  }
  process.stdout.write("installed\n");
}

function requireInstalled() {
  const path = adb(["shell", "pm", "path", PKG]);
  if (path.status !== 0 || !path.stdout.includes("package:")) {
    fail(
      `${PKG} is not installed. Run once with --install; then finish the app's first-run ` +
        "onboarding on the device (declining photo access is fine and preferred).",
    );
  }
  // The synthetic seed fills the grid even with no photo permission (mediaCount > 0 wins over the
  // Permission mode). If the package *can* read the owner's library, select-all would include their
  // real photos, so refuse by default rather than quietly measuring over owner data.
  const dump = adbOut(["shell", "dumpsys", "package", PKG]);
  const realAccess = /(READ_MEDIA_IMAGES|READ_MEDIA_VIDEO|READ_EXTERNAL_STORAGE): granted=true/.test(
    dump,
  );
  if (realAccess && !opts.allowRealMedia) {
    fail(
      `${PKG} can read the whole photo library, so select-all would include the owner's real ` +
        "photos.\nRevoke its Photos permission in Settings (the synthetic seed needs none), or " +
        "pass --allow-real-media if measuring over real photos is genuinely intended.",
    );
  }
  if (realAccess) {
    warn("full photo access is granted; the run will mix the owner's library with the synthetic seed");
  }
}

async function seed(count) {
  step(`seeding ${count} synthetic photos`);
  // Never grant a media permission here. `pm grant READ_MEDIA_VISUAL_USER_SELECTED` was tried on
  // the Pixel 9 and the system reported "All photos": the benchmark catalog then held 21,940 owner
  // photos plus the 3,000 synthetic ones. The grid needs *some* access to replace the permission
  // panel, so a run must be over a profile the owner has prepared, and the count guard below is
  // what refuses owner data.
  adb(["shell", "am", "force-stop", PKG]);
  if (count === 0) {
    // No synthetic rows to replace, so the clear-then-seed double launch buys nothing. One launch
    // keeps a slow device (and the owner's phone) from starting twice for the same result.
    const started = adb(["shell", "am", "start", "-W", "-n", `${PKG}/app.luma.app.MainActivity`]);
    if (started.status !== 0) {
      fail(`could not launch ${PKG}: ${(started.stderr || started.stdout).trim()}`);
    }
    return;
  }
  // A reseed over an existing catalog can keep a stale paging key: the count says 3,000 while the
  // grid renders placeholders. Clear the synthetic library in one launch first, then seed.
  adb(["shell", "am", "start", "-W", "-n", `${PKG}/app.luma.app.MainActivity`]);
  await sleep(1_500);
  adb(["shell", "am", "force-stop", PKG]);
  const start = adb([
    "shell",
    "am",
    "start",
    "-W",
    "-n",
    `${PKG}/app.luma.app.MainActivity`,
    "--ei",
    "luma.seedSynthetic",
    String(count),
  ]);
  if (start.status !== 0) {
    fail(`could not launch ${PKG}: ${(start.stderr || start.stdout).trim()}`);
  }
}

async function waitForApp() {
  await waitFor(
    async () => {
      const ping = await lumaJson(["ping"]);
      return ping.uiAttached && ping.appVisible ? ping : null;
    },
    60_000,
    "the app window",
  );
}

// ---------------------------------------------------------------- plumbing

function adbPrefix() {
  return DEVICE ? ["-s", DEVICE] : [];
}

function adb(args) {
  return spawnSync("adb", adbPrefix().concat(args), {
    encoding: "utf8",
    timeout: 120_000,
    maxBuffer: 32 * 1024 * 1024,
  });
}

function adbOut(args) {
  const result = adb(args);
  if (result.error) fail(`adb failed: ${result.error.message}`);
  if (result.status !== 0) {
    fail(`adb ${args.join(" ")} failed: ${(result.stderr || result.stdout || "").trim()}`);
  }
  return (result.stdout ?? "").trim();
}

async function lumaJson(args) {
  const result = spawnSync(
    process.execPath,
    [LUMA, "-s", DEVICE, "-p", PKG, "--json", ...args],
    { encoding: "utf8", timeout: 60_000 },
  );
  const text = (result.stdout ?? "").trim();
  if (result.status !== 0) {
    throw new Error(`luma ${args.join(" ")} failed: ${(result.stderr || text).trim()}`);
  }
  try {
    return JSON.parse(text);
  } catch {
    throw new Error(`luma ${args.join(" ")} did not answer JSON: ${text.slice(0, 300)}`);
  }
}

async function luma(args) {
  const result = spawnSync(
    process.execPath,
    [LUMA, "-s", DEVICE, "-p", PKG, ...args],
    { encoding: "utf8", timeout: 60_000 },
  );
  if (result.status !== 0) {
    throw new Error(`luma ${args.join(" ")} failed: ${(result.stderr || result.stdout).trim()}`);
  }
}

async function waitFor(probe, timeoutMs, what) {
  const deadline = Date.now() + timeoutMs;
  let last = null;
  while (Date.now() < deadline) {
    try {
      last = await probe();
      if (last) return last;
    } catch (error) {
      last = error;
    }
    await sleep(250);
  }
  const detail = last instanceof Error ? `: ${last.message}` : "";
  throw new Error(`timed out after ${Math.round(timeoutMs / 1000)}s waiting for ${what}${detail}`);
}

function screenSize() {
  const text = adbOut(["shell", "wm", "size"]);
  const override = text.match(/Override size:\s*(\d+)x(\d+)/);
  const physical = text.match(/(\d+)x(\d+)/);
  const size = override ?? physical;
  return size ? [Number(size[1]), Number(size[2])] : [1080, 2400];
}

function firstDevice() {
  const result = spawnSync("adb", ["devices"], { encoding: "utf8" });
  const devices = (result.stdout ?? "")
    .split(/\r?\n/)
    .slice(1)
    .map((line) => line.trim().split(/\s+/))
    .filter((parts) => parts[1] === "device")
    .map((parts) => parts[0]);
  if (!devices.length) fail("no adb device is connected");
  return devices[0];
}

function parseArgs(argv) {
  const out = {
    device: null,
    package: "app.luma.gallery",
    seed: 3000,
    install: false,
    force: false,
    plan: false,
    selfTest: false,
    allowRealMedia: false,
    writeCollection: false,
  };
  for (let i = 0; i < argv.length; i++) {
    const arg = argv[i];
    const take = () => argv[++i] ?? "";
    if (arg === "-s" || arg === "--device") out.device = take();
    else if (arg === "-p" || arg === "--package") out.package = take();
    else if (arg === "--seed") {
      // 0 is meaningful: clear the synthetic rows and measure the real library (with --allow-real-media).
      const value = Number(take());
      if (Number.isFinite(value) && value >= 0) out.seed = value;
    }
    else if (arg === "--install") out.install = true;
    else if (arg === "--force") out.force = true;
    else if (arg === "--plan") out.plan = true;
    else if (arg === "--self-test") out.selfTest = true;
    else if (arg === "--allow-real-media") out.allowRealMedia = true;
    else if (arg === "--write-collection") out.writeCollection = true;
    else if (arg === "-h" || arg === "--help") {
      process.stdout.write(helpText());
      process.exit(0);
    } else fail(`unknown argument '${arg}'`);
  }
  return out;
}

function helpText() {
  return `create-perf - measure Create on a physical device

  --plan             print what would run, touch nothing
  --self-test        verify the gfxinfo/meminfo parsers and hit-testing; no device needed
  --install          install app/build/outputs/apk/benchmark/app-benchmark.apk (no permissions)
  -s, --device <id>  adb serial (default: the only connected device)
  -p, --package <id> target package (default app.luma.gallery, the benchmark build)
  --seed <n>         synthetic photos to seed (default 3000; 0 measures the real library)
  --allow-real-media permit a run over the owner's real photos (off by default)
  --write-collection with --seed 0, still measure the select-all collection write (it would cover
                     the whole real library; off by default)
  --force            run even if another app is in front / the screen is asleep

Refuses to start while another app is in the foreground. Read-only until --install or a run.
`;
}

/** Parses a real `dumpsys gfxinfo` tail, a real `dumpsys meminfo` tail and a label/parent pair. */
function selfTest() {
  const gfx = parseGfx(`Graphics info for pid 1234 [app.luma.gallery]:

Total frames rendered: 120
Janky frames: 9 (7.50%)
Janky frames (legacy): 10 (8.33%)
50th percentile: 4ms
90th percentile: 11ms
95th percentile: 16ms
99th percentile: 33ms
Number Missed Vsync: 2
Number Slow UI thread: 1
Number Slow bitmap uploads: 0
`);
  expect("frames", gfx.frames, 120);
  expect("janky", gfx.janky, 9);
  expect("jankyPercent", gfx.jankyPercent, 7.5);
  expect("p50", gfx.p50, 4);
  expect("p90", gfx.p90, 11);
  expect("p95", gfx.p95, 16);
  expect("p99", gfx.p99, 33);
  expect("missedVsync", gfx.missedVsync, 2);

  expect(
    "pss",
    parsePss(`
App Summary
                       Pss(KB)
                       ------
  TOTAL PSS:          192665            TOTAL RSS:  292640      SWAP PSS: 0
`),
    192665,
  );
  expect(
    "legacy pss",
    parsePss(`
                   Pss  Private  Private
  TOTAL          152001    140000     1200
`),
    152001,
  );

  const nodes = [
    { nodeId: 1, text: "Collage", bounds: [10, 10, 120, 40], clickable: false, enabled: true },
    { nodeId: 2, text: null, bounds: [0, 0, 220, 200], clickable: true, enabled: true },
    { nodeId: 3, text: null, bounds: [0, 0, 400, 600], clickable: true, enabled: true },
    { nodeId: 4, text: "Collage", bounds: [10, 10, 120, 40], clickable: true, enabled: true },
  ];
  expect("clickable label wins", findClickableText(nodes, "Collage").nodeId, 4);
  expect(
    "smallest containing parent",
    findClickableText(nodes.filter((n) => n.nodeId !== 4), "Collage").nodeId,
    2,
  );
  expect("no match", findClickableText(nodes, "Save"), null);
  // Compose merges a row's title with its supporting line; exact matching missed the Create rows.
  expect("merged title matches", labelMatches("Collage Turn 2–9 photos into one image", "Collage"), true);
  expect("merged support matches", labelMatches("Collection Photos stay where they are", "Collection"), true);
  expect("case-sensitive", labelMatches("Add to collection", "Collection"), false);
  expect("substring is not a label", labelMatches("Collage Turn", "Coll"), false);

  // The privacy gate reads the real All title, formatting and all.
  expect("library total", libraryTotal([{ text: "24,954 photos" }]), 24954);
  expect("library total 3k", libraryTotal([{ text: "3,000 photos" }]), 3000);
  expect("library total absent", libraryTotal([{ text: "Show my photos" }]), null);

  process.stdout.write("self-test: all checks passed (no device touched)\n");
}

function expect(name, actual, expected) {
  const ok = Object.is(actual, expected);
  process.stdout.write(`  ${ok ? "ok  " : "FAIL"} ${name} = ${JSON.stringify(actual)}\n`);
  if (!ok) fail(`self-test failed: ${name} expected ${JSON.stringify(expected)}`);
}

function renderMarkdown(summary) {
  const rows = [];
  const add = (name, bucket, wallMs = null) => {
    const g = bucket.gfx;
    rows.push(
      `| ${name} | ${wallMs ?? "-"} | ${g.frames ?? "-"} | ${g.jankyPercent ?? "-"}% | ` +
        `${g.p50 ?? "-"} | ${g.p90 ?? "-"} | ${g.p95 ?? "-"} | ${g.p99 ?? "-"} | ` +
        `${bucket.pssKb ?? "-"} |`,
    );
  };
  add("Collage open (9 photos)", summary.collage.buckets.open, summary.collage.openMs);
  add("Collage route open (8 photos)", summary.collage.buckets.route, summary.collage.routeMs);
  add("Collage edit (pan/format/style)", summary.collage.buckets.edit);
  add("Collage save (export + publish)", summary.collage.buckets.save, summary.collage.saveMs);
  if (summary.editor) {
    add("Editor open (real photo)", summary.editor.buckets.open, summary.editor.openMs);
    add("Editor Adjust panel", summary.editor.buckets.adjust);
    add("Editor slider drag", summary.editor.buckets.drag);
  }
  if (summary.collection) {
    add(
      `Collection write (${Number(summary.libraryCount).toLocaleString()})`,
      summary.collection.bucket,
      summary.collection.writeMs,
    );
  }

  return `### Create on ${summary.device.model} (API ${summary.device.api})

| Journey | Wall ms | Frames | Janky | p50 ms | p90 ms | p95 ms | p99 ms | PSS KB |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
${rows.join("\n")}

- Package \`${summary.package}\`, benchmark build, ${summary.libraryCount ?? "?"} catalog items (seed ${summary.seed}).
- Wall time is the full journey including 250 ms automation polling, so it is an upper bound.
- Frame percentiles are \`dumpsys gfxinfo\` over the bucket, not macrobenchmark FrameTimingMetric.
${
  summary.seed === 0
    ? "- This run used the real library with the owner's permission: the collage and editor journeys read the selected photos; no original was modified. The collection write is skipped unless `--write-collection` was passed."
    : "- Undo is offered after the write; if the snackbar had expired the benchmark collection stays in the app's own catalog. No owner photo is read; re-seeding or clearing app data removes it."
}
`;
}

// ---------------------------------------------------------------- output

function step(text) {
  process.stdout.write(`\n> ${text}\n`);
}

function warn(text) {
  process.stdout.write(`  ! ${text}\n`);
}

function heading() {
  process.stdout.write("create-perf - Create performance measurement\n");
}

function stamp() {
  return new Date().toISOString().replace(/[:.]/g, "-");
}

function sleep(ms) {
  return new Promise((done) => setTimeout(done, ms));
}

/** Let the UI reach a still frame. Never touches gfxinfo: a reset would erase the bucket. */
async function settle(ms) {
  await sleep(ms);
}

function fail(message) {
  process.stderr.write(`create-perf: ${message}\n`);
  process.exit(1);
}
