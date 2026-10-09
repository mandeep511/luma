// Generates the Kotlin settings registry from the authoritative design inventory.
//   node core/preferences/generator/generate-registry.mjs
// Input:  design/explorations/settings/registry.js (PAGES + SETTINGS)
// Output: core/preferences/src/main/kotlin/app/luma/core/preferences/SettingsRegistryData.kt
//         core/preferences/src/main/kotlin/app/luma/core/preferences/SettingKeys.kt
// Mock state in registry.js (`v` values, people names, St.*) is ignored; dynamic pages get their
// sections from DYNAMIC_SECTIONS below. Re-run after editing registry.js; never hand-edit output.
import { createRequire } from "node:module";
import { writeFileSync } from "node:fs";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const here = dirname(fileURLToPath(import.meta.url));
const root = resolve(here, "../../..");
const require = createRequire(import.meta.url);
const R = require(resolve(root, "design/explorations/settings/registry.js"));
const outDir = resolve(here, "../src/main/kotlin/app/luma/core/preferences");

const TYPE = {
  switch: "Switch", seg: "Segmented", choice: "Choice", money: "Money", text: "Text",
  secret: "Secret", list: "List", battery: "Battery", grid: "Grid", link: "Link",
  action: "Action", danger: "Danger", info: "Info", block: "Block", system: "System",
};
const STORED = ["switch", "seg", "choice", "money", "text", "secret", "list", "battery", "grid"];

// Sections for pages that registry.js builds dynamically.
const DYNAMIC_SECTIONS = {
  provider: [
    { t: "Connection", keys: ["provider.name", "provider.base_url", "provider.cleartext_ok", "provider.trust_ca", "provider.api_key", "provider.test"] },
    { t: "Model", keys: ["provider.model", "provider.edits", "provider.several"] },
    { t: "Limits", keys: ["provider.monthly_cap", "provider.enabled"] },
    { t: "", keys: ["provider.remove"] },
  ],
  reference: [
    { t: "", keys: ["reference.slots"] },
    { t: "", keys: ["reference.include_default", "reference.update_after", "reference.uploaded"] },
    { t: "", keys: ["reference.remove"] },
  ],
  storage: [
    { t: "What Gallery keeps", keys: ["storage.clear_thumbs", "storage.remove_models", "storage.clear_previews", "storage.rebuild_index"] },
    { t: "Still on this phone", keys: ["storage.empty_trash"] },
    { t: "Limits", keys: ["storage.thumb_cap", "storage.preview_cap"], foot: "Clearing never removes your photos." },
  ],
};
const DYNAMIC_LEADS = {
  reference: "Used only when you choose to see an outfit on you.",
  storage: "Your photos aren't counted here. They belong to their folders, not to Gallery.",
};
// Settings drawn inside another row (a block or a dialog): deep links land on the anchor.
const ANCHORS = {
  "gen.ask_above": ["gen", "gen.spend"],
  "gen.monthly_cap": ["gen", "gen.spend"],
  "reference.delete_previews": ["reference", "reference.remove"],
};
// Personal data and consent: never "changed from default", never reset (§3.3).
const NOT_COUNTED = new Set([
  "library.connected_folders", "library.excluded_list", "edit.pinned_ratios", "ai.faces",
  "ai.this_is_me", "ai.hidden_people", "wardrobe.person", "gen.providers", "reference.slots",
  "collector.endpoint", "collector.headers",
]);
// Mock people names and models are runtime data, not options.
const RUNTIME_OPTIONS = new Set(["ai.this_is_me", "wardrobe.person", "provider.model"]);
const NULL = "\\u0000";

// Removed from the product after the design inventory was written.
//   ai.precision: the recall gate passed (256-D int8 keeps 99.3% of 768-D fp32 recall@20 against
//   97%), so 512-D is an internal fallback only, not a setting (settings.md section 10.5).
const REMOVED = new Set(["ai.precision"]);

// Consent defaults: no AI work runs before the person says yes in the onboarding consent sheets,
// which then write true. (ai.faces is already false in registry.js.)
const DEFAULT_OVERRIDES = { "ai.understand_enabled": false, "ai.faces": false };
for (const s of R.SETTINGS) if (s.k in DEFAULT_OVERRIDES) s.d = DEFAULT_OVERRIDES[s.k];
R.SETTINGS = R.SETTINGS.filter((s) => !REMOVED.has(s.k));

const pages = {};
for (const [id, p] of Object.entries(R.PAGES))
  pages[id] = p.sections ? { ...p, sections: p.sections.map((s) => ({ ...s, keys: s.keys.filter((k) => !REMOVED.has(k)) })) } : p;
for (const [id, secs] of Object.entries(DYNAMIC_SECTIONS))
  pages[id] = { ...pages[id], sections: secs, lead: pages[id].lead ?? DYNAMIC_LEADS[id] };

const pageOf = {};
const anchorOf = {};
for (const [pid, p] of Object.entries(pages))
  for (const s of p.sections || [])
    for (const k of s.keys) {
      if (pageOf[k]) throw new Error(`${k} on two pages`);
      pageOf[k] = pid;
    }
for (const [k, [p, a]] of Object.entries(ANCHORS)) { pageOf[k] = p; anchorOf[k] = a; }

const kstr = (s) => (s == null ? "null" : JSON.stringify(String(s)).replace(/\$/g, "\\$"));
// Tokens may hold the NULL sentinel, already escaped.
const ktok = (t) => (t === NULL ? `"${NULL}"` : kstr(t));
const list = (xs) => (xs && xs.length ? `persistentListOf(${xs.map(kstr).join(", ")})` : "persistentListOf()");
const ident = (id) => id.split(/[._]/).map((w) => w[0].toUpperCase() + w.slice(1)).join("");
const money = (n) => (n == null ? "No limit" : "$" + Number(n).toFixed(2));
const cents = (n) => (n == null ? null : Math.round(n * 100));

function tokenOf(s, v) {
  if (s.t === "money") return v == null ? NULL : String(cents(v));
  if (v === null) return NULL;
  return String(v);
}

function options(s) {
  if (!s.o || RUNTIME_OPTIONS.has(s.k)) {
    if (s.k === "ai.this_is_me") return [[NULL, "Not chosen", null]];
    if (s.k === "wardrobe.person") return [[NULL, "Not set", null], ["manual", "Chosen photos only", null]];
    return [];
  }
  return s.o.map(([v, l, d]) => {
    let label = l;
    if (label == null) label = s.t === "money" ? money(v) : s.t === "battery" ? `Above ${v}%` : String(v);
    if (s.t === "grid") label = `${v} per row`;
    return [tokenOf(s, v), label, d ?? null];
  });
}

function keyExpr(s) {
  const id = s.k;
  const opts = options(s);
  const optSet = opts.length && !RUNTIME_OPTIONS.has(id) ? `setOf(${opts.map((o) => ktok(o[0])).join(", ")})` : "null";
  switch (s.t) {
    case "switch": return ["Boolean", `SettingKey.boolean(${kstr(id)}, ${!!s.d})`];
    case "list": return ["ImmutableList<String>", `SettingKey.list(${kstr(id)})`];
    case "money": return ["Int?", `SettingKey.money(${kstr(id)}, ${cents(s.d)})`];
    case "text": case "secret":
      return ["String", `SettingKey.string(${kstr(id)}, ${kstr(id.startsWith("provider.") ? "" : s.d ?? "")})`];
    default: {
      if (id === "provider.model") return ["String", `SettingKey.string(${kstr(id)}, "")`];
      const vals = (s.o || []).map((o) => o[0]);
      const nullable = s.d == null || vals.includes(null);
      if (nullable)
        return ["String?", `SettingKey.nullableString(${kstr(id)}, ${s.d == null ? "null" : kstr(s.d)}, ${optSet})`];
      const numeric = vals.length && vals.every((v) => typeof v === "number") && typeof s.d === "number";
      if (numeric) {
        const range = s.t === "battery" ? `, range = ${Math.min(...vals)}..${Math.max(...vals)}` : "";
        return ["Int", `SettingKey.int(${kstr(id)}, ${s.d}, ${optSet}${range})`];
      }
      return ["String", `SettingKey.string(${kstr(id)}, ${kstr(s.d)}, ${optSet})`];
    }
  }
}

const header = `// GENERATED by core/preferences/generator/generate-registry.mjs from
// design/explorations/settings/registry.js. Do not edit; re-run the generator.
package app.luma.core.preferences
`;

const stored = R.SETTINGS.filter((s) => STORED.includes(s.t));

// ---- SettingKeys.kt
let keys = header + `
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

/** Every stored setting as a typed key. Per-provider templates are completed by [ProviderKeys]. */
object SettingKeys {
`;
for (const s of stored) {
  const [t, e] = keyExpr(s);
  keys += `    /** ${s.l.replace(/\*\//g, "")} */\n    val ${ident(s.k)}: SettingKey<${t}> = ${e}\n\n`;
}
keys += `    /** All stored keys, in registry order (per-provider templates included). */
    val all: ImmutableList<SettingKey<*>> =
        persistentListOf(${stored.map((s) => ident(s.k)).join(", ")})
}
`;
writeFileSync(resolve(outDir, "SettingKeys.kt"), keys);

// ---- SettingsRegistryData.kt
let data = header + `
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

internal val GeneratedPages: ImmutableList<SettingsPage> =
    persistentListOf(
`;
for (const [id, p] of Object.entries(pages)) {
  const secs = (p.sections || [])
    .map((s) => `                    SettingsSection(${kstr(s.t)}, ${list(s.keys)}, ${kstr(s.foot)}, ${!!s.more}),`)
    .join("\n");
  data += `        SettingsPage(
            id = ${kstr(id)},
            title = ${kstr(p.title)},
            parent = ${kstr(p.parent)},
            icon = ${kstr(p.icon)},
            lead = ${kstr(p.lead)},
            sections = persistentListOf(${secs ? "\n" + secs + "\n                " : ""}),
        ),
`;
}
data += `    )

internal val GeneratedDescriptors: ImmutableList<SettingDescriptor> =
    persistentListOf(
`;
for (const s of R.SETTINGS) {
  if (!pageOf[s.k]) throw new Error(`${s.k} has no page`);
  const isStored = stored.includes(s);
  const opts = options(s).map(([t, l, d]) => `SettingOption(${ktok(t)}, ${kstr(l)}, ${kstr(d)})`);
  data += `        SettingDescriptor(
            id = ${kstr(s.k)},
            label = ${kstr(s.l)},
            type = SettingType.${TYPE[s.t]},
            page = ${kstr(pageOf[s.k])},
            anchor = ${kstr(anchorOf[s.k])},
            subtitle = ${typeof s.sub === "string" ? kstr(s.sub) : "null"},
            dynamicSubtitle = ${typeof s.sub === "function"},
            options = persistentListOf(${opts.join(", ")}),
            synonyms = ${list(s.syn)},
            deepLinkedFrom = ${list(s.from)},
            why = ${kstr(s.why)},
            link = ${kstr(s.link)},
            linkTarget = ${kstr(s.target)},
            unavailable = ${kstr(s.avail)},
            hidden = ${!!s.hidden || s.k.startsWith("labs.")},
            perProvider = ${s.k.startsWith("provider.")},
            countsAsChanged = ${isStored && !NOT_COUNTED.has(s.k) && !s.k.startsWith("provider.") && s.t !== "secret"},
            actionLabel = ${kstr(s.action)},
            key = ${isStored ? "SettingKeys." + ident(s.k) : "null"},
        ),
`;
}
data += "    )\n";
writeFileSync(resolve(outDir, "SettingsRegistryData.kt"), data);
console.log(`pages ${Object.keys(pages).length}, entries ${R.SETTINGS.length}, stored ${stored.length}`);
