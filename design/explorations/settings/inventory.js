#!/usr/bin/env node
/* Prints the settings inventory as Markdown from registry.js.
 * Usage: node design/explorations/settings/inventory.js            -> table
 *        node design/explorations/settings/inventory.js --counts   -> counts only
 */
"use strict";
const { PAGES, SETTINGS, money } = require("./registry.js");

const STORED = ["switch", "seg", "choice", "money", "battery", "grid", "list", "text", "secret"];
const ACTIONS = ["action", "danger", "system"];

const pageOf = {};
for (const [pid, p] of Object.entries(PAGES)) for (const sec of p.sections || []) for (const k of sec.keys) if (!pageOf[k]) pageOf[k] = pid;
for (const s of SETTINGS) {
  if (pageOf[s.k]) continue;
  if (s.k.startsWith("provider.")) pageOf[s.k] = "provider";
  else if (s.k.startsWith("reference.")) pageOf[s.k] = "reference";
  else if (s.k.startsWith("storage.")) pageOf[s.k] = "storage";
  else if (s.k === "gen.ask_above" || s.k === "gen.monthly_cap") pageOf[s.k] = "gen";
}
const title = (pid) => (pid === "provider" ? "‹Provider›" : PAGES[pid] ? PAGES[pid].title : pid);
const path = (pid) => { const out = []; let p = pid; while (p && p !== "root") { out.unshift(title(p)); p = PAGES[p] && PAGES[p].parent; } return out.join(" › "); };
const optLabel = (s, v) => {
  if (s.t === "money") return money(v);
  if (s.t === "switch") return v ? "On" : "Off";
  if (s.t === "battery") return "Above " + v + "%";
  if (s.t === "grid") return v + " per row";
  if (s.t === "list") return Array.isArray(v) && v.length ? v.join(", ") : "None";
  if (s.t === "text" || s.t === "secret") return v ? String(v) : "Empty";
  const o = (s.o || []).find((x) => x[0] === v);
  return o ? o[1] : v == null ? "Not set" : String(v);
};
const cell = (t) => String(t == null ? "" : t).replace(/\|/g, "\\|").replace(/\n/g, " ");

const stored = SETTINGS.filter((s) => STORED.includes(s.t));
const actions = SETTINGS.filter((s) => ACTIONS.includes(s.t));
const links = SETTINGS.filter((s) => s.t === "link");

if (process.argv.includes("--counts")) {
  const perGroup = {};
  for (const s of stored) { const top = path(pageOf[s.k]).split(" › ")[0] || "?"; perGroup[top] = (perGroup[top] || 0) + 1; }
  console.log(JSON.stringify({ stored: stored.length, actions: actions.length, links: links.length, total: SETTINGS.length, perGroup }, null, 2));
  process.exit(0);
}

const rows = [];
rows.push("| Key | Label | Where | Control | Default | Options | Deep-linked from | Component |");
rows.push("|---|---|---|---|---|---|---|---|");
for (const s of SETTINGS) {
  if (!STORED.includes(s.t) && !ACTIONS.includes(s.t)) continue;
  const control = { switch: "Switch", seg: "Segmented", choice: "Sheet (radio)", money: "Money sheet", battery: "Battery threshold", grid: "Grid density", list: "List", text: "Text field", secret: "Secret field", action: "Action", danger: "Destructive action", system: "Opens Android" }[s.t];
  const opts = s.o ? s.o.map((o) => optLabel(s, o[0])).join(" / ") : "";
  const def = ACTIONS.includes(s.t) ? "—" : optLabel(s, s.d === undefined ? null : s.d);
  rows.push(`| \`${s.k}\` | ${cell(s.l)} | ${cell(path(pageOf[s.k]))} | ${control} | ${cell(def)} | ${cell(opts)} | ${cell((s.from || []).join("; "))} | ${s.comp ? "`" + s.comp + "`" + (s.newComp ? " (new)" : "") : ""} |`);
}
console.log(rows.join("\n"));
