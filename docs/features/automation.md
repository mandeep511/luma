# Automation (`:app`, `core:common`, `core:designsystem`)

Status: automation v1 is implemented on `main` (uncommitted lane at the time this doc was
written). Every screen reachable by the Navigation 3 back stack is addressable by a stable route,
every registered control has a stable id and a production callback, and any remaining visible
Compose control can be found and activated through its own semantics. The `luma` CLI wraps both
transports.

## 1. Why it exists

The owner's 27 November instruction made automation and accessibility first-class: an agent must
be able to navigate, read and act on Gallery from `adb`/a terminal without guessing pixels. The
same surface helps TalkBack, UiAutomator and Macrobenchmark because test tags become Android
resource ids and every action is a real semantics action.

Three rules keep it honest:

- **Address the screen, not coordinates.** Routes resolve to the app's own `NavKey`s.
- **Invoke the production action.** A registered node's callback is the same lambda the finger
  runs; a semantics action is the same one a screen reader runs. No synthetic taps on stale
  bounds.
- **Never expose media or private state.** The provider has no query/insert/update/delete
  surface, and only `adb shell`, root or Gallery itself may call it.

## 2. The two transports

### ContentProvider (`<applicationId>.automation`)

`adb shell content call` is synchronous and returns a typed `Bundle`, which is what an agent can
reliably parse. The payload and response are base64url-wrapped JSON so shell quoting can never
corrupt them.

```bash
adb shell content call \
  --uri content://app.luma.gallery.debug.automation/command \
  --method ping
```

The provider is exported because adb's shell process must reach it. `AutomationRuntime.handle`
checks `Binder.getCallingUid()` and accepts only the shell (2000), root (0) or Gallery's own uid.
A normal app on the phone is rejected. There is no read or write surface for the catalog.

### Deep links and launch extras

MainActivity accepts `luma://` VIEW intents and `--es luma.route`:

```bash
adb shell am start -a android.intent.action.VIEW -d 'luma://viewer/42?origin=all'
adb shell am start -n app.luma.gallery.debug/app.luma.app.MainActivity \
  --es luma.route 'settings?highlight=ai.faces' --es luma.mode reset
```

`MainActivity` honours a route only when `getLaunchedFromPackage()` is `com.android.shell`,
`root`, or Gallery itself. The exported filter is therefore an adb door, not a way for a random
app to steer the UI.

## 3. The command vocabulary

| Method | Payload | Answer |
|---|---|---|
| `ping` | — | app/package/version, current route, node count, whether the UI is attached |
| `manifest` | — | every screen with an example, every command, every stable tag |
| `state` | — | screen id, canonical route, back stack, args, `mediaId` when a viewer is settled |
| `navigate` | `{route}` or `{screen, ...args}`, `mode: push\|replace\|reset` | accepted request id; poll `state` |
| `back` | — | whether a destination was popped |
| `root` | `{index 0..2}` or `{name: all\|folders\|explore}` | root selection accepted |
| `act` | `{id}` / `{tag}`, optional `{action, text}` | `via: node` or `via: semantics` |
| `tree` | — | registered nodes: id, label, role, enabled, actionable, window bounds |
| `library` | `{offset, count, sort}` | catalog ids (and names/types/dates) to open with `viewer/<id>` |
| `semantics` | — | full merged Compose semantics tree (tag/text/desc/role/actions/bounds) |
| `semantics.act` | `{id, action, text?}` | find a semantic node and run click/longClick/scroll/setText |
| `events` | `{since}` | automation trace lines (also mirrored to logcat `LumaAutomation`) |
| `settings.list` | `{q?, values?}` | settings registry rows |
| `settings.get` | `{id}` | typed current value |
| `settings.set` | `{id, value}` | typed write; lists are comma-separated |
| `index.status` | — | phase, searchable/total, percent, wait reason, per-space coverage |
| `index.finish` / `pause` / `resume` | — | drive the indexing control and return the outcome |

`navigate` defaults to `reset`: `[all, target]` (or just `[all]` for `all`), so Back always returns
to the library root. `push` preserves the current task; `replace` swaps the top entry.

## 4. Routes

Canonical form: `screen[/id][?key=value]`, with an optional `luma://` or `luma://open/` prefix.

| Screen | Example | Notes |
|---|---|---|
| All / Folders / Explore | `all`, `folders`, `explore` | roots; `folders?scope=collections` |
| Folder / collection | `folder/12`, `collection/7` | `folders/12` and `collections/7` are accepted aliases |
| Search | `search?q=beach` | opens a committed text query; bare `search` is empty |
| Find similar | `find-similar/42` | image-to-image for a photo |
| Documents / Things | `documents`, `things` | AI spaces |
| People / person | `people`, `person/3` | the People space and one person |
| Tag faces | `tag-face/42` | face naming task |
| Viewer | `viewer/42?origin=all` | `origin=all\|locked\|documents\|single\|folder:<id>\|collection:<id>\|person:<id>\|search:<text>`; `details`, `selecting`, `sort=taken\|added\|modified` |
| Editor | `editor/42`, `video-editor/42` | |
| Collage | `collage?ids=1,2,3` | at least two ids |
| Memories | `memories`, `memories-person/<id>`, `memories-story/<id>` | |
| Wardrobe | `wardrobe`, `wardrobe-setup`, `wardrobe-review`, `wardrobe-item/4`, `outfit/3?preview=true`, `outfit-builder?items=1,2`, `reference-picker?camera=true`, `trip-capsule?outfits=1,2` | |
| Settings | `settings?highlight=ai.faces` | `highlight` is a registry row id; `from` names the back pill; `apply=id=token` applies a deep-link change |
| Library tasks | `recently-deleted`, `sources`, `privacy`, `locked`, `diagnostics` | |

`state` reports the canonical form, so a client never has to remember which spelling it sent.
The full, current list is `luma manifest`.

## 5. Stable control ids

`AutomationTag` in `core:common` is the contract. Current ids include:

- roots: `dock.all`, `dock.folders`, `dock.explore`, `dock.search`
- shared chrome: `header.settings`, `screen.back` (roots have no `header.title` node: the dock's
  selected tab identifies the page; screen identity also comes from the published route stack)
- All: `all.viewOptions`, `all_grid`
- viewer: `viewer.back`, `viewer.title`, `viewer.favourite`, `viewer.share`, `viewer.edit`,
  `viewer.more`, `viewer.next`, `viewer.previous`, `viewer.details`
- search: `search.field`, `search-results`
- settings: `settings.search`, `settings.room.<roomId>`
- people: `people.person.<id>` (helper id for future rows)

`Modifier.lumaNode(id, label, role, enabled, onClick)` registers a node:

- `id` becomes the Compose test tag. The app enables `testTagsAsResourceId` on the root, so
  UiAutomator sees `By.res("dock.folders")`.
- `onClick` is the production action, invoked directly by the provider. Coordinates are only a
  fallback (`tree` reports the latest window bounds).
- registration lives and dies with the composition; duplicate ids from cached roots prefer the
  most recently placed visible instance.

For gestures or hardware-only verbs, `AutomationAction(id, label) { ... }` registers a one-dp
invisible node. The viewer uses it for next/previous/details, so an agent can page a photo
without a swipe.

## 6. Semantics fallback (any visible control)

`AutomationSemantics` reads Compose's merged `SemanticsOwner` directly on the main thread. It
does **not** go through the platform accessibility provider (that path was slow enough to starve
the frame budget). For each node it reports:

- test tag, text, content description, role
- clickable/long-clickable/editable/scrollable/enabled/selected/checkable+checked/heading
- screen bounds and available actions

`act`/`semantics.act` finds by tag, exact text, merged-row prefix (`"Group faces …"`), content
description, role or node id, then invokes the Compose `OnClick`, `OnLongClick`, `SetText` or
`ScrollBy` action. This is how a settings row with no explicit node is still controllable:

```bash
luma act "Group faces"          # toggles the row through its own OnClick
luma type "faces" --into settings.search
luma scroll backward
```

## 7. CLI

`tools/automation/luma.mjs` (wrapper `tools/automation/luma.cmd`, root `luma.cmd`) uses Node only.

```bash
luma doctor
luma manifest
luma open "viewer/42?origin=all"
luma act dock.folders
luma tree
luma ui
luma find "Group faces"
luma settings get ai.faces
luma settings set ai.faces true
luma index status
luma shot artifacts/screen.png
luma demo
```

Global flags: `-s <device>`, `-p <package>`, `--json`, `--timeout <ms>`.

`doctor` checks adb, the device, the installed package, the provider and the current route. On a
cold or displaced app the CLI starts a fresh task (never clears app data) and waits for the
host to attach. `open` uses the provider, not a remote-shell-quoted URI, so route arguments are
safe.

## 8. Accessibility dividends

- Every tagged control picks up a resource id, so UiAutomator and Macrobenchmark stop matching
  localized English copy.
- Icon-only controls carry labels; dock items expose `Role.Tab`, the viewer actions expose
  button roles and enabled state.
- The viewer's custom accessibility actions (next/previous/zoom/fit/details/chrome) remain; the
  automation actions mirror them for non-accessibility clients.
- The settings provider exposes typed values, so a screen reader's row is also a machine-readable
  setting.

## 9. Adding automation to a new feature

1. Add a stable id to `AutomationTag` (or a helper such as `settingsRoom(id)`), never a label.
2. On the real control, add `.lumaNode(id, label, role = "button", onClick = onClick)`. Pass the
   **same** callback the UI uses. Omit `onClick` on non-interactive nodes.
3. For a gesture-only verb, add `AutomationAction(id, label) { ... }` inside the screen.
4. If the feature adds a screen, add its route to `AutomationRoutes.screens`, resolve it in
   `AutomationRoutes.resolve`, describe it in `describe`, and add a row to `SCREEN_CATALOG`.
5. Add a route parse/resolve test in `AutomationRouteTest`. For a new control, verify it appears
   in `luma tree` and that `luma act <id>` performs the action on the emulator.
6. Do not add a second transport or a second tag vocabulary. The provider and the CLI are the
   only contract.

## 10. Limitations and deliberate choices

- The provider is disabled for third-party apps by UID. A debug build is the intended automation
  target; release builds still answer adb shell because the owner uses adb on their own device.
- Dialogs and popups in a separate Compose window are not part of the main semantics owner. A
  control that must be automatable inside a dialog should be registered with `lumaNode` on its
  own content, or exposed as an app-level action.
- `tree` may include nodes from a cached root underneath the top screen (All stays composed under
  a viewer). Use `state.screen` to choose the surface; ids are namespaced (`viewer.*`, `dock.*`).
- The semantics traversal is capped at 300 nodes and 60 levels to keep the main thread bounded.
- No automation surface can bypass the Locked door or Android consent dialogs. `navigate` to
  `locked` still needs the biometric/vault flow; media writes still need the same consent
  handshake as a finger.
- Never install or run mutating commands against the owner's daily phone for testing. Use an
  emulator; the phone is read-only unless the owner asks otherwise.
