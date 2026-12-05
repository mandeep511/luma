# Empty and edge states

Prototype: `design/explorations/states/index.html`. The Catalog tab has every state, with Simulate buttons for the live ones. The Directions tab compares three visual voices. Pearl light and Umber night are both included.

This spec extends `LumaStatePanel`, `LumaPartialNotice`, `LumaSnackbar` and `LumaMediaTile` from `docs/design-system.md` §7. It does not fork them. Everything here uses existing semantic tokens. New API is marked **(new)**.

## 1. Voice decision

Three directions were built and compared on the same four moments: no photos, SD card removed, search with no results, and a failed export.

| Direction | What it is | Verdict |
|---|---|---|
| A. Ink | Typography only. Large Newsreader line, one sentence, the action. | Kept as the copy voice, and as the fallback where there is no geometry to borrow (Trash, export, settings-like screens). |
| B. Line | Single-weight bronze line drawing above centred copy. | Rejected. It adds a second illustrative language next to the photos, reads as a generic "empty-state kit", and its centred poster layout puts the action out of thumb reach. |
| **C. Plate** | The surface's own geometry (hairline frames in the real grid cells) and the person's own photos (cached thumbnails, ghosted) are the material. Copy sits low and left-aligned. | **Chosen.** |

Why Plate:

1. **No layout jump.** The frames are the actual lazy-grid cells (3 columns, 4dp gutter, 8dp inset, 8dp radius). The first photo lands in the first frame, so going from empty to full moves nothing. This honours the spec's "visible tiles accept taps while discovery continues".
2. **Honesty lives on the items.** An ejected card dims its own photos in place, so nothing vanishes and nothing can look deleted ("permission changes do not masquerade as lost photos").
3. **The photos stay the colour.** The only marks are the `divider` hairline, ghosted real thumbnails and serif type. No cartoon, no character, no apology.
4. **Reachable.** Copy and actions sit in the lower third, left-aligned on the 24dp text margin, never as a dead-centre poster.

### Voice rules (copy)

- **The headline states what is true now**, in the interface's voice, never a person's. Use "Gallery can't see your photos right now", not "Oops!".
- **The body sentence says what still works or what was kept.** Always include the reassurance the situation needs: "Nothing was deleted", "Your collage is saved", "The file is unchanged".
- **One primary action, named for its outcome.** It uses the same verb through the flow ("Retry 2" produces "Exported 14 of 14").
- **Use real numbers** with tabular figures and en-GB grouping: "1,630 photos", "148 of 312 MB".
- Never blame. Never say "error", "failed to", "invalid" or "something went wrong". Never say "deleted" unless the item was deleted.
- Sentence case. No exclamation marks. No emoji.

## 2. Surfaces: the escalation ladder

A state always uses the **lightest surface that can still carry its action**. Each step up is justified only when the one below cannot hold the information.

| Level | Component | Use when | Never |
|---|---|---|---|
| 1 Status line | `LumaStatusLine` **(new; generalises `LumaPartialNotice`)** | Something is in progress or partially available, and content is still useful. | Block content. Stack more than one per screen (merge them, see §6). |
| 2 Tile state | `LumaMediaTile(state = …)` **(new parameter)** | One item differs: unavailable source, unreadable, restricted. | Remove the item from the timeline. |
| 3 Panel | `LumaStatePanel` (extended) | The whole surface has nothing usable to show. | Appear over real content. |
| 4 Snackbar | `LumaSnackbar` (existing error tone) | The result of an operation the user just ran. | Hold a decision. |
| 5 Sheet | `LumaBottomSheet` | A decision with consequences is needed before continuing (space, download size, provider). | Report status. |

Dialogs are reserved for destructive confirmation (existing rule).

## 3. Component extensions

### 3.1 `LumaStatePanel` (extended, source-compatible)

```kotlin
fun LumaStatePanel(
    kind: LumaStateKind,
    title: String,
    modifier: Modifier = Modifier,
    body: String? = null,
    icon: ImageVector = defaultIcon(kind),
    action: (@Composable () -> Unit)? = null,
    // new, all defaulted so current call sites keep today's look:
    secondaryAction: (@Composable () -> Unit)? = null,
    material: LumaStateMaterial = LumaStateMaterial.IconWell,   // IconWell = today's 64dp well
    placement: LumaStatePlacement = LumaStatePlacement.Centered,  // Centered = today
)

sealed interface LumaStateMaterial {
    data object IconWell : LumaStateMaterial                       // compact inline panels, side panes
    data object None : LumaStateMaterial                           // Ink fallback
    data class Frames(val cells: Int, val columns: Int, val shape: FrameShape, val emphasiseFirst: Boolean = false) : LumaStateMaterial
    data class SingleFrame(val aspect: Float) : LumaStateMaterial  // reference photo 3:4
}
enum class FrameShape { GridTile /* 8dp */, Cover /* 16dp, 2-col person/wardrobe */ }
enum class LumaStatePlacement { Centered, LowerStart }
```

The full-screen states in this catalogue use `LowerStart`. `Centered` stays for compact contexts: cards, side panes at Medium width and wider, and the list pane in list-detail.

### 3.2 `LumaStatusLine` (new; `LumaPartialNotice` becomes a preset of it)

```kotlin
fun LumaStatusLine(
    text: AnnotatedString,                  // bold span = the number or the noun that matters
    modifier: Modifier = Modifier,
    lead: LumaStatusLead,                   // Progress(fraction, tone) | Glyph(icon) | ErrorGlyph(icon)
    action: (@Composable () -> Unit)? = null, // LumaTextButton, accent colour
    onDismiss: (() -> Unit)? = null,
)
```

- 40dp minimum height, 16dp horizontal padding and 10dp gap. The lead is an 18dp ring or a 28dp sand well with a 16dp glyph. The text is body 14/20 in `contentSecondary`, and the bold span uses `content` Medium.
- The ring is `success` for indexing progress and `accent` for downloads and loading (bronze means "acquiring"; green means "learning"). An error uses an `error`-tinted glyph in a neutral well (design-system conflict #5: status colour tints only the glyph).
- When the progress line finishes, it cross-fades its text to the done copy and auto-dismisses after 4s. Under reduced motion it fades only.

### 3.3 `LumaMediaTile(state)`

| `LumaTileState` | Draw | Semantics |
|---|---|---|
| `Normal` | as today | |
| `SourceUnavailable(source)` | Cached thumbnail with a `canvas` veil at 60% over it (66% dark), drawn by the tile's draw node with no extra layer. The veil both dims and desaturates, and its alpha is the only animated value. Plus a 22dp `surface` badge with a 14dp source glyph, bottom-start, 6dp inset | "On SD card, unavailable" appended to the content description |
| `Unreadable(name)` | `surface` fill, 1dp `divider` inner stroke, centred 24dp `File` glyph in `contentSecondary`, file name in caption, ellipsised | "Can't be opened" |
| `Faint` | 72% alpha (search "Closest" matches: still openable) | as normal |
| `Frame` | No image: a 1dp `divider` inner stroke only. `selectionStroke` when it is the emphasised first frame | Hidden from accessibility (decorative) |

The node snaps between states on lazy reuse, as today. A state change on a visible tile animates only the veil alpha and the badge alpha, over 180ms (120ms under reduced motion). Both are read in `draw`, so the tile is invalidated but never re-laid-out or recomposed. When a card is ejected or reinserted, only the affected tiles' state changes (a `Long` source-ID set is compared per tile). The grid does not get a new list.

### 3.4 Performance contract (non-negotiable; see `CLAUDE.md` "Performance rules")

The prototype follows the same rules. Every live value updates only its own text node or attribute, and a `MutationObserver` audit shows no container rebuilds on any timer (see the self-audit at the end).

| Concern | Compose rule |
|---|---|
| Progress values (sync, indexing, clustering, download, region loading) | Expose them as `State<Float>` / `State<Int>` from the ViewModel, already **quantised to the visible step**: 1% for a ring, 1 unit for a count shown, emitted at most **4 Hz** (`sample(250.milliseconds)` on the flow). The ring reads the fraction in a `drawWithCache`/`onDrawBehind` lambda (`progress: () -> Float`), so moving it is draw-only. |
| Counts in text ("3,412 of 12,584") | A dedicated leaf `LumaCountText(value: () -> Int)` reads the state; only that `BasicText` recomposes. Use tabular figures (`fontFeatureSettings = "tnum"`) and a fixed minimum width measured for the widest value of the total, so the line never shifts. The surrounding line, panel and screen don't read the value and don't recompose. |
| Done transition (progress line to done copy) | One `Crossfade`/alpha swap of the leaf text, keyed on a boolean `isDone`, using `derivedStateOf { value >= total }`. It is not keyed on the number. |
| Tiles filling frames during `first_sync` / `people_clustering` | The grid is the real `LazyVerticalGrid` with stable keys (media ID, or `"frame-$i"` for placeholders) and `contentType` (`Media` / `Frame`). An arriving photo replaces the placeholder at the same index. Its fade is a `graphicsLayer { alpha }` animation inside the tile's node. Nothing else in the grid recomposes. |
| Live results appending (`search_not_ready`) | Results append to the end of a stable keyed list. Items above are never re-keyed, so there's no reflow above the fold. New items fade in with alpha only. |
| Snackbar, status line, explain card and sheet swaps | The host holds the current message as one immutable value. Changing it replaces that one slot; the screen content is not a reader of it. |
| Panels (`LumaStatePanel`) | Static. The frames use `Modifier.drawWithCache` (stroke paths cached per size). The fade mask is one `BlendMode.DstIn` gradient on a single `graphicsLayer(compositingStrategy = Offscreen)`. |
| Viewer progressive detail (`huge_media`) | The sharp tiles fade in with an alpha per region tile. The pill ring is draw-only. Nothing on the main thread decodes (region decoding runs on the decode dispatcher). |
| Panorama position strip | The viewport rectangle is drawn in `onDraw` from the pan offset read in the draw lambda. It is never a laid-out child that moves. |
| Motion | Only alpha and translation (`graphicsLayer`) animate. Width, height, padding and colour do not animate during these states; the ring's sweep is a draw parameter, not a layout one. |
| Verification | Layout Inspector recomposition counts must be 0 for the screen root and 1 per tick for the leaf, during a 30-second `first_sync` on the benchmark build. A Macrobenchmark `FirstSyncBenchmark` asserts no frame overrun while progress ticks. |

## 4. Layout (Plate, phone 412 × 915)

- **Frames:** the surface's own grid geometry. All, Folder and Search use 3 columns, gutter 4, inset 8, radius 8. People and Wardrobe use 2 columns, gutter 12, inset 16, radius 16. The frames are masked with a vertical alpha gradient (100% at the top, 65% at 40%, 0% at 78%), so they dissolve into the copy without a hard edge.
- **Copy block:** 24dp start and end margins. Its bottom edge sits 92dp above the window bottom when the dock is present (dock 52 + offset 12 + gap 28) and 40dp above when it isn't. The headline is `headline` 26/32 Newsreader with a maximum of 15em and balanced wrapping. The body follows 8dp below: `body` 14/20, `contentSecondary`, maximum 34ch. The actions follow 20dp below that.
- **Actions:** the primary is the sand `LumaButton`, 48dp high. The secondary is a `LumaTextButton` (quiet, content colour) on the same row with a 4dp gap. The row wraps at large font scales, and the secondary goes onto its own line, still start-aligned.
- **Root header during a state:** the subtitle carries the state in a few words ("No photos yet", "12,584 photos waiting"). It doubles as the live progress line during first sync.
- **Font scale 1.3–2.0:** the copy block grows upward. The frames are clipped from the top (and the mask moves with them), so the actions never go below the fold. At 2.0 the frames disappear entirely and the panel becomes Ink.
- **Larger windows:** see `adaptive-layouts.md` §6. The copy block keeps a 560dp maximum width and stays start-aligned within the content pane.

## 5. State catalogue

Telemetry for every row is `ui.state_shown[state × surface]` (counter) and `ui.state_action[state × action]` (counter, `action ∈ {primary, secondary, dismiss, auto}`), plus `ui.state_dwell_us[state]` (histogram, time until the state resolves). `state` and `surface` are enums named exactly as in the ID column. The telemetry column lists any additional existing metric (`architecture/telemetry.md`). There are no IDs, paths, names or query text in any dimension.

The prototype covers the 26 required states. These rows are specified here only: `access_limited_none`, `folder_all_hidden`, `file_unsupported`, `index_upgrading`, `low_storage_global`, `export_interrupted`, `move_interrupted`, `filters_empty`, `thermal_paused`.

| ID | Trigger | Surface | Copy (exact) | Primary / secondary | Material | Extra telemetry |
|---|---|---|---|---|---|---|
| `library_empty` | Full access granted; MediaStore 0 items; no connected folders | All · Panel `LowerStart` · dock stays · subtitle "No photos yet" | **The first photo goes here** / Photos you take or save on this phone appear here by themselves. Photos on an SD card or in another app's folder can be added too. | **Open camera** (`ACTION_IMAGE_CAPTURE` chooser) / Add a folder (SAF tree picker) | Plate: 12 grid frames, first in `selectionStroke` | — |
| `first_sync` | First catalogue build in progress | All · subtitle becomes a status line · tiles fill frames top-down in date order | Gathering photos · **3,412 of 12,584**. When done it cross-fades to "12,584 photos". | — / — (nothing to do; tiles are tappable immediately) | Plate: frames fill in place | `sync.run_us[full]`, `startup.fully_drawn_us` |
| `access_limited` | Android 14+ partial grant (`READ_MEDIA_VISUAL_USER_SELECTED` only), 1 or more items chosen | All · subtitle "48 photos you chose · Show more" · one **access card** after the last tile (Plate: hairline, bronze bar, serif title; no status line above the grid) | Card: **That's the whole guest list** / Gallery can see the 48 photos you invited. Allow all photos and the rest can join too. Caption: Fine either way. The rest stay untouched on your phone. After Not now, the plain note: **That's everything you've shared** / Gallery can see the 48 photos you picked. The rest are still on your phone, untouched. | **Allow all photos** (system permission dialog; Android settings if the system won't ask) / **Not now** (snoozes the card 30 days; the subtitle keeps Show more for the picker) | Real photos only. No ghosts: we must not imply hidden photos we can't see. | `permission.card_shown`, `permission.card_action[allow_all \| not_now]`, `permission.card_outcome[full \| partial \| keep \| settings \| no_dialog]` |
| `access_limited_none` | Partial grant with 0 selected | All · Panel | **No photos shared with Gallery yet** / Gallery sees only the photos you pick. Pick some now, or allow access to all photos. | **Pick photos** / Allow all photos | Plate: frames | — |
| `access_revoked` | Media permission removed while the catalogue exists | All · Panel · subtitle "12,584 photos waiting" · cached thumbnails **not** drawn (privacy follows the grant) | **Gallery can't see your photos right now** / Photo access was turned off in Android settings. Nothing was deleted. Your collections, edits and people come back with access. | **Turn on photo access** (permission request, or app settings if permanently denied) / Why Gallery asks (sheet) | Plate: frames, no thumbnails | `sync.scope_change[revoked]` |
| `source_unavailable` | Volume detached; items keep identity and are never tombstoned | Tile state on every affected item, plus one status line on All. Folders card captioned "Unavailable" (mock 04). Viewer shows the cached preview with a note. | Line: **SD card removed** · 1,630 photos stay listed. Viewer note: **On the SD card** / This is the saved preview. Reconnect the card to see full detail, edit or share. On reinsert: **SD card back** · 1,630 photos available (auto-dismiss 4s). | Line: **Hide** (temporary source lens, not an exclusion) / Viewer: Open Sources | Ghost thumbnails + SD badge | `sync.volume[detached]` |
| `folder_empty` | Physical folder with 0 media (other files may exist) | Folder screen · Panel · task bar | **Nothing in Receipts** / Downloads/Receipts has no photos or videos. Its other files are untouched. | **Move photos here** (opens selection-into-folder picker) / Hide this folder (display exclusion) | Plate: 9 frames | — |
| `folder_all_hidden` | Folder's media hidden by `.nomedia` or a Gallery exclusion | Folder screen · Panel | **Hidden from the gallery** / A .nomedia file tells apps to skip this folder. The photos are still on your phone, not encrypted. | **Show in Gallery** (Gallery-side override) / What .nomedia does | Plate: frames | — |
| `file_corrupt` | Decoder fails on a truncated or bad file | Tile `Unreadable` · Viewer on dark stage | Tile: file name. Viewer: **This photo can't be opened** / IMG_2214.HEIC ends early (1.2 of 3.4 MB), so there is nothing past that point to show. The file is unchanged. | **Open with another app** / Details · Share file · Trash in the bar | File-glyph tile; never a broken-image icon | `error.raised[decode × truncated]` |
| `file_unsupported` | Format not decodable and no embedded preview (for example CR3) | Same as above | **Gallery can't show CR3 raw files yet** / The file is fine. Another app can open it, and Gallery keeps it in your timeline. | **Open with another app** / Details | Same | `error.raised[decode × unsupported]` |
| `huge_media` | Over 50 MP, or aspect over 4:1 | Viewer · pill top-end under the bar · gone on completion | Pill: Loading full detail · 200 MP. If the memory ceiling forces a cap, Details says "Showing at 50 MP to stay smooth". | — / — (gestures never wait; region tiles load under the viewport only) | The photo; panorama gets a position strip (thumbnail with a viewport outline) | `viewer.detail_ready_us[mp_bucket]` |
| `trash_empty` | Trash 0 items across sources | Trash · Ink | **Trash is empty** / Photos you trash stay here for 30 days, then go for good. Photos on an SD card use that card's own trash. | — / Recent file activity (outline) | Ink | — |
| `search_no_results` | Index complete; no result above the relevance floor | Search · headline in place of results · reformulation chips · "Closest" matches | **No photos of {query} {scope}** (for example "…of a red umbrella in Goa") / These searches do find something: then chips with counts | **Chips** (tap applies the reformulation and keeps the original as Back) / Closest matches (faint, openable) | Plate: nearest real matches at 72% | `search.reformulate[kind]` |
| `search_not_ready` | Visual index coverage under 100% | Search · status line under the chips · results append below the fold without reflow | Visual search covers **4,200 of 8,240** photos (51%). With zero results so far: **No matches in the 4,200 photos learned so far** / Dates, places and text in photos already search all 8,240. | — (results update themselves) / Speed up (opens Photo understanding) | Ring (`success`) | `ml.index_coverage` gauge |
| `search_visual_pending` | Exact/text results are already on screen; the visual phase is still admitted, loading, busy or stopped | Search · the existing status slot, never a new banner; the grid keeps its results and height | Cold model: **Loading the visual model · exact matches shown**; while a no-hit query is still running, **Loading the visual model on this phone**, **Visual search is busy · still looking** when the model is resident but admission is busy with indexing, or the preparing/reconnecting/paused/rebuilding line; if it ends first, **Preparing visual search** (body: Visual search is loading on this phone. Dates, places and text already search everything; visual results will appear here automatically.) or **Visual search is busy** (body: The visual model is sharing the phone with indexing. Exact matches were searched; try again when the encoder is free.). Working: **Exact matches · still looking for visual matches**. Stopped: **Visual search is busy · exact matches shown**, **Visual search took too long · exact matches shown**, **Visual search couldn't finish · exact matches shown**, **Search hit a problem · results shown are partial**, **Visual search needs a download**, or **Photo understanding is off**. | **Try again** only for a ready model or a real failure / **Open Settings** (off, missing pack) or **Details** (loading, paused, rebuilding, coverage) | Sparkle while working or loading; alert glyph when stopped; never an indeterminate ring | `search.visual[...]` |
| `index_upgrading` | New embedding model; re-index running | Search · status line | Updating visual search · **22%**. Results use the previous index until then. | — / — | Ring | `ml.job[reindex × …]` |
| `faces_off` | People opened, face consent off (default) | People · Panel | **Group photos by who's in them** / Gallery can recognise faces on this phone to group them. Face data stays on the phone, and you can delete it at any time. | **Turn on face groups** / Not now | Plate: 4 cover frames, 2 columns | `consent.change[faces]` |
| `people_none` | Consent on, analysis complete, no group of 3 or more | People · Panel | **No one appears often enough yet** / A group forms when someone is in at least 3 photos. You can also name a face yourself. | **Name a face** / People settings | Plate: cover frames | — |
| `people_clustering` | Face pass under 100% | People · status line · groups fill frames as they form | Grouping faces · **2,180 of 8,240** photos. Before the first group: "The first groups appear after a few hundred photos." | — / Pause (overflow) | Plate: covers fill frames | — |
| `wardrobe_empty` | No wearer chosen, no items | Wardrobe · Panel | **A wardrobe from photos you already have** / Choose which person is you. Gallery finds the clothes you wear and adds nothing until you review it. | **Choose who you are** / How it works | Plate: 2-column item frames | — |
| `no_reference` | Settings › Wardrobe › Reference photo, none set (spec line 786) | Reference screen · single 3:4 frame · nothing else | **No reference photo** / A full-length photo of you lets previews show outfits on you. It stays private and never appears in your gallery. | **Add reference photo** / — | Plate: one 3:4 frame, 16dp radius, 220dp wide | — |
| `offline` | No validated network. Only online generation and downloads care; there is **no global offline banner** because everything else is local. | Generation choice and queued items · status line | **Offline** · online previews wait for a connection. Queued item: Queued · sends on Wi-Fi | **Queue preview** / Keep the collage | Line | — |
| `provider_failing` | 5xx, 429 or timeout after the retry budget | Generation card in place of the preview · saved collage stays visible behind | **OpenRouter isn't responding** / It timed out twice in 60 seconds. Your collage is saved and nothing else was sent. While retrying: **Trying OpenRouter again** / Waiting for a reply. | **Try again** / Use another model (asks before switching, per spec) | Plate: the user's collage at 38% | `error.raised[provider × timeout]` |
| `model_missing` | Visual search pack not installed | Search below the field · status line, then a sheet on demand | Line: Visual search needs a **312 MB** download. Dates, places and text in photos already work. Sheet: **Download visual search** / 312 MB, installed once. Searching by description runs on this phone; your photos are never uploaded. | **Download on Wi-Fi** / Use mobile data | Line + sheet | `ml.pack[missing]` |
| `model_downloading` | Pack download running (resumable, chunk-verified) | Same line; mirrored in Sources › Photo understanding | Downloading visual search · **148 of 312 MB**. Paused: Paused at **148 of 312 MB**. Done: **Visual search is ready** | **Pause / Resume** / — | Ring (`accent`) | `ml.pack_download_us` |
| `model_failed` | Interrupted, or hash mismatch | Same line · error glyph | Interrupted: **Download stopped at 148 of 312 MB.** It continues from there. Verify failed: **The download didn't verify, so it wasn't installed.** | **Resume** / **Download again (312 MB)** | Line | `error.raised[ml_pack × interrupted/verify]` |
| `low_storage` | Free space below the operation's need | Sheet before the operation · two-segment bar (free vs needed) | **Not enough space to export** / These 14 copies need about 46 MB. 18 MB is free. Caption: Smaller copies are 2,048 px on the long edge, about 9 MB in total. | **Free up space** (Cleanup › duplicates first, then Android storage) / Export smaller | Sheet | `editor.export[fail × no_space]` |
| `low_storage_global` | Under 500 MB free | Sources row + Photo understanding auto-pauses | Storage almost full · **410 MB** free. Photo understanding is paused until there's room. | **Free up space** / — | Line | `ml.q_mode` |
| `export_failed` | One or more items in an export or copy failed; successes kept | Snackbar, error tone, thumbnail stack | **Exported 12 of 14** / 2 couldn't be exported. Details sheet: "Original unavailable (1) · Not enough space (1)". After retry: **Exported 14 of 14** / Saved to Pictures/Gallery | **Retry 2** / Details | Snackbar | `editor.export[fail × reason]` |
| `export_interrupted` | Process died mid-export (operation journal) | Snackbar on next launch, plus Sources › Recent file activity | **Export stopped at 9 of 14** / The 9 finished copies are saved. | **Finish 5** / Details | Snackbar | `error.recovered[export × resume]` |
| `selection_inert` | Every selected item lacks the capability | Selection mode · unavailable actions stay in place at 55% and explain themselves on tap · **Add to collection always works** | Title: 3 selected · on removed SD card. On tap: These 3 photos are on the SD card, which is removed. Reconnect it to share or trash them. / You can still add them to a collection. | **Collection** / explanation card | Ghost tiles + toolbar | `ui.disabled_tap[action]` |
| `edits_restored` | Process killed while editing; recipe, tool, ratio, angle, zoom and scroll persisted on every change | Editor reopens exactly as left · card under the app bar for 6s (scaled by the accessibility timeout) | **Your edits were kept** / Restored from 9:41 · 4:3, 2.5° | — (continue) / **Start over** (undoable) | The edit itself | `editor.recovered_after_death` |
| `move_interrupted` | Process died mid-move | Sources › Recent file activity row and a one-time snackbar | **Move to Goa stopped after 3 of 8** / The 3 moved photos are in Goa. The other 5 haven't changed. | **Finish moving 5** / Details | Snackbar + row | `error.recovered[move × resume]` |
| `source_changed` | Viewed item moved or removed by another app | Viewer · cached photo at 50% · note card | **This photo was moved or removed by another app** / Gallery didn't change it. If it was moved, it will appear in its new folder. | **Next photo** / Recent file activity | The cached photo | `sync.items[deleted]` |
| `filters_empty` | Active view options or lenses hide everything | Current surface · Panel (Ink) | **Nothing matches these filters** / Videos only · SD card hides all 12,584 photos. | **Clear filters** / Edit filters | Ink | — |
| `thermal_paused` | Thermal governor pauses analysis (mock 18) | Sources › Photo understanding (existing) and the search status line | Paused to keep your phone cool · **4,200 of 8,240** photos searchable | **Resume when ready** (low priority) / — | Line | `ml.thermal_ms` |

### Search reformulation rules (`search_no_results`)

Candidates are computed in the background as soon as the main query returns empty. Only candidates with **at least one result** are shown, each with its count. There are at most four chips, in this order:

1. **Drop the narrowest scope chip** (place, then date, then person). Label: "Without Goa".
2. **Drop the least informative term** by IDF over the caption vocabulary ("red umbrella" becomes "umbrella").
3. **One synonym or hypernym** from the on-device lexicon ("umbrella" becomes "parasol").
4. **Switch modality** to exact text and OCR: "Text in photos: umbrella".
5. A widened date (±1 month) replaces 1 when the scope was a date.

Tapping a chip applies it, keeps the original query in Back history, and records `search.reformulate[drop_scope | drop_term | synonym | ocr | widen_date]`. If no candidate returns anything, the chips row is replaced by one line, "Try describing a colour, a place or who was there", and the Closest strip still shows.

## 6. Precedence and combination

When several states apply to one surface, show the highest of these and fold the rest into Sources:

`access_revoked` > `library_empty` > `access_limited_none` > `filters_empty` > `first_sync` > `source_unavailable` (line) > `access_limited` (end-of-selection card; it sits after the last tile and never competes for the status line).

Only one status line per screen. When two apply, they merge into one line with the more urgent lead, and both facts are written into the text, for example "**SD card removed** · indexing 51%". The line's action follows the more urgent fact.

## 7. Motion, haptics and accessibility

- **Motion:** a state entering a screen cross-fades over 180ms (`ease-standard`) with no travel. A frame filling with a photo fades over 260ms in place. Snackbars use 200/160 (existing). Sheets use 240 (existing). Reduced motion gives 120ms fades and the ring updates without animating its stroke.
- **Haptics:** there are no haptics on states appearing. `Confirm` fires when a retry succeeds and `Reject` when a retry fails again (existing `LumaHaptics`). Disabled-action taps in `selection_inert` fire no haptic; they show an explanation.
- **TalkBack order:** headline (heading), body, primary, secondary. Frames are decorative and skipped. A ghost tile announces "{date}, on SD card, unavailable". Status lines are polite live regions that announce at most once every 10s while progress runs, and they announce the done copy once.
- **Targets:** every action is at least 48dp. Text actions inside lines have 48dp-tall touch bounds even though they look 20dp tall.
- **Contrast:** ghost tiles are supplementary, never the only cue. The badge and the content description carry the state. Body copy is `contentSecondary` (4.64:1 light, 5.52:1 dark).
- **Font scale:** see §4.

## 8. Edge cases

- **The card comes back during the viewer note:** the full image streams in and the note leaves with a 180ms fade. The zoom position is kept.
- **Permission granted again while the panel is showing:** the frames fill without a screen change, and the subtitle runs `first_sync` copy only if a re-scan is needed.
- **Access card dismissal.** Not now swaps the card for the plain end-of-selection note in place (180ms cross-fade, 120ms under reduced motion) and records `dismissedAtEpochDay` and `dismissCount`. The card is composed only at the end of the grid, so it appears only when the person scrolls there. It does not return for 30 days, returns at most once more after that each time, and retires after the third dismissal (the plain note remains; Settings › Sources › Photo access always offers Allow all photos). Choosing Keep current selection in the system dialog counts as a dismissal. Granting all photos removes it for good. Full spec, counters and copy alternates: `first-run.md` §7.
- **Access card at font scale 2.0.** The actions stack in one start-aligned column (48dp each), the bronze bar stretches with the text, and the card stays inside one screen. In dark mode only semantic tokens are used (`content`, `contentSecondary`, `sand`, `selectionStroke`, `divider`), so nothing changes but the palette.
- **Access card TalkBack.** Title is a heading, then body, caption, "Allow all photos, button, opens Android's photo access choices", "Not now, button, hides this note for 30 days". No live region.
- **Limited access when only videos were picked:** the copy says "48 items you chose", never "photos".
- **Offline during a model download:** `model_failed` "interrupted" copy appears after 15s without bytes, not immediately. Reconnecting resumes automatically, and the line goes back to `model_downloading`.
- **Very long folder and file names** are ellipsised in the middle ("Downloads/…/Receipts") in titles, and wrapped in the body sentence.
- **Numbers that change while the screen is read** (indexing) update at most twice a second and never reflow the line: tabular figures and a reserved width.

## 9. Prototype performance audit

A `MutationObserver` was attached to the phone for about 1 second per live state (timers at 2.6–3.8 Hz, all ≤ 4 Hz):

| State | Mutations | Container rebuilds |
|---|---|---|
| `first_sync` | 8: ring `stroke-dashoffset`, count text, arriving tile class and style | 0 |
| `search_not_ready` | 7: ring, count and percent text, appended result tiles | 0 |
| `people_clustering` | 5: ring, count, arriving cover | 0 |
| `model_downloading` | 6: ring, MB text | 0 |
| `huge_media` | 3: ring only (the sharp layer then fades by opacity) | 0 |
| `source_unavailable` reinsert | 16: class and `aria-label` on the 7 affected tiles, plus 2 line toggles | 0 |

Event handlers (retry, pause, sheet, explanation, reformulation) replace only their own element. A full screen render happens only when a different state is picked from the catalogue, which is the prototype's equivalent of navigation. CSS transitions are limited to `transform` and `opacity`. The ring's sweep is a stepped attribute with no transition, the storage bar uses `scaleX`, and the panorama pan uses `translateX`.
