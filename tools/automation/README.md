# `luma` — Gallery automation CLI

Drive Gallery from a terminal. Primary path: no coordinates, no UiAutomator selectors.

```bash
# from the app/ directory
./luma.cmd doctor
./luma.cmd open "viewer/42?origin=all"
./luma.cmd act viewer.next
./luma.cmd state
```

On macOS/Linux: `./tools/automation/luma ...`. Both just run `node tools/automation/luma.mjs`.
Requires Node 18+ and `adb` on `PATH`.

## Why it is fast and stable

- `luma open <route>` resolves the route through the app's own Navigation 3 keys.
- `luma act <id>` invokes the production callback registered by `Modifier.lumaNode`.
- `luma act "<visible text>"` falls back to the Compose semantics `OnClick` (the same action a
  screen reader runs).
- `luma tree`/`luma ui` read the live registry and the merged semantics tree, including bounds.
- `luma settings get/set` and `luma index` use typed app APIs, not the Settings UI.

The transport is the app's `<applicationId>.automation` ContentProvider. `adb shell` is
authorised; ordinary apps are not. See `docs/features/automation.md` for the security model.

## Common commands

| Command | What |
|---|---|
| `luma doctor` | adb, device, package, provider, current route |
| `luma manifest` | every route, command and stable id |
| `luma state` | screen, canonical route, back stack, settled `mediaId` |
| `luma open <route>` | deterministic reset to a screen |
| `luma push <route>` | push above the current screen |
| `luma root all\|folders\|explore` | select a root tab |
| `luma back` | pop one destination |
| `luma act <id>` / `luma click <id>` | run a registered control |
| `luma tree` | registered ids, labels, roles, bounds |
| `luma ui` | full Compose semantics tree |
| `luma find <text>` | find semantic nodes by text/tag |
| `luma library [--count N] [--offset N]` | list catalog photo ids to open |
| `luma type <text> --into settings.search` | set text through Compose `SetText` |
| `luma scroll forward\|backward` | scroll the first scrollable node |
| `luma wait <screen\|id\|text>` | wait for a route or control |
| `luma settings list\|get\|set` | typed settings |
| `luma index status\|start\|pause\|finish` | indexing control |
| `luma shot [path]` | screenshot to disk |
| `luma demo` | navigable tour with a state line per stop |

Add `--json` for machine-readable output. Use `-s <serial>` when more than one device is
connected and `-p <package>` to target a specific application id.

## Routes

`all`, `folders`, `folders?scope=collections`, `folder/<id>`, `collection/<id>`, `explore`,
`search?q=beach`, `find-similar/<id>`, `documents`, `things`, `people`, `person/<id>`,
`tag-face/<id>`, `viewer/<id>?origin=all`, `editor/<id>`, `video-editor/<id>`,
`collage?ids=1,2`, `memories`, `memories-person/<id>`, `memories-story/<id>`, `wardrobe`,
`wardrobe-setup`, `wardrobe-review`, `wardrobe-item/<id>`, `outfit/<id>?preview=true`,
`outfit-builder?items=1,2`, `reference-picker?camera=true`, `trip-capsule?outfits=1,2`,
`settings?highlight=ai.faces`, `recently-deleted`, `sources`, `privacy`, `locked`,
`diagnostics`.

The current list and examples come from the app itself: `luma manifest`.

## Agent recipe

```bash
luma root all
luma wait all_grid
luma act "Photo"                 # opens the first visible photo
luma state                       # screen=viewer, photo=<id>
luma act viewer.next
luma act viewer.details
luma back
luma act dock.folders
luma open "settings?highlight=ai.faces"
luma act "Group faces"           # toggles the setting through its own OnClick
luma settings get ai.faces
luma shot artifacts/tour.png
```

If a control has no stable id, `luma ui`/`luma find` shows its text and available actions; `luma
act "<label>"` uses the semantics action. Register a `lumaNode` in the app when a control deserves
a permanent id.
