# All / timeline research and interaction proposal

Research date: 7 October 2026. Original brief: `../brief.md`. Scope narrowed by parent to All / timeline, including grid, temporal navigation, search entry, selection, transitions and resource-aware behavior. Folder architecture and editing belong to separate workstreams.

## Product position

A gallery should make a large, messy library feel navigable without pretending the mess does not exist. The distinguishing idea is **a stable photographic surface with precise time navigation and honest coverage**. Elegance comes from reliable spatial memory, responsive direct manipulation and controls that appear when relevant. AI should improve finding and reviewing photographs; it must not continually rearrange the user's familiar grid.

The promise should be “all accessible photos and videos, across your connected sources.” Android does not allow an ordinary app to inspect every private app directory. “Every nook and corner” is an ambition for shared/user-granted media coverage, not a permission bypass. This matters directly to All's UX.

## Evidence and confidence

Community observations establish real problems, not their prevalence. Issue reports are not independent benchmarks or diagnoses. Repeated complaints justify validation work; official platform documentation establishes constraints.

| Finding | Evidence | Strength and limitation | Proposed requirement |
|---|---|---|---|
| A single label “Date” hides incompatible expectations: captured, imported, downloaded and modified | Aves #188; Samsung sorting threads; Reddit r/S23 complaint | Repeated qualitative signal across products, no representative sample | Explicit Taken / Added / Modified sorting, preserve source date and explain fallback |
| Large libraries can block even visible folder taps | Fossify #1092 reports 30,000 images and hundreds of folders, reproduced by reporter on two phones; reported tap delays 5 to >20 seconds | Specific reproducible user report, labeled needs-triage; cause unverified | Cached immediate interaction; no whole-library work on UI thread; 30k and 100k test corpora |
| Good nominal refresh rate does not guarantee natural scroll feel | Aves #800 choppy grid report; #123 maintainer discusses both physics fidelity and thumbnail loading | User report plus developer explanation, historical, not current comparative performance | Measure frame pacing and navigation accuracy separately; decouple decoding from scroll input |
| Users have different desired entry surfaces | Reddit organization thread asks for folders instead of all-images timeline | Anecdote, not evidence that default All is wrong | Remember user's start tab; first session defaults can remain All |
| Context resets undermine trust | Aves #2292 describes resume returning to configured home rather than current view | Recent issue report; not verified on our app | Preserve media anchor, tab, filters, density, selection and back stack where appropriate |
| Large collections need visible temporal/group landmarks | Aves #226 asks for scrollbar breadcrumbs to navigate large grouped collections | Feature request, not tested usability result | Date rail + date jump, optional temporal landmarks; verify against standard fast-scroll |
| AI promoted tiles / irregular grids can reduce scanning clarity | Reddit layout complaints; official Google docs describe configurable organization and stacks | Anecdotal reactions; layout varies by rollout/version | Equal-sized grid by default; feature promotion is optional outside baseline All |
| Stack behavior must make selection scope obvious | Google Photos docs explain photo stacks; community reports complain about locating an individual photo | Official feature behavior + anecdotes, no prevalence estimate | Distinguish one displayed item from a stack; allow inspect/unstack and explicit all-members selection |
| Partial photo permission means apparent missing photos may be access scope | Android 14 documentation | Official constraint | Visible limited-access state and “Choose more” action, never silently call the result complete |
| Multi-storage operations are not uniform | MediaStore / SAF docs | Official constraint | Source coverage view; unavailable sources retain recoverable state; operation capability per source |

## Screen anatomy: restrained and predictable

Top: compact title `All`, a small library/source count when meaningful, View options. Search is the separate AI Search circle beside the root dock, not a top-bar control. A lightweight second-line control shows `Taken · Newest` only when sorting deviates or while changing it; do not fill the screen with filter chips. Day sections have modest date typography and optional location only if known. Photo thumbnails dominate.

Bottom: compact floating root dock (All, Folders, Explore) with a separate AI Search circle; the grid scrolls clear of it. No persistent AI carousel on All. A tiny indexing status belongs inside Search / source status, not a giant spinner over the photograph grid. A low-noise `New items` affordance appears if new media arrives while the user is reading old items; applying it is explicit, so the grid cannot jump underneath a finger.

A stable square grid is the default. Offer 2 / 3 / 4 / 6 column modes depending on available width, plus an optional natural-aspect layout. Values are prototype candidates, not universal phone defaults. Density transition anchors the photograph under the pinch centroid; it never resets to top. Simultaneous pinch changes are not a reason to decode all thumbnails again. An accessible View sheet provides the same density options without a gesture.

Large-screen and foldable layout changes preserve item identity + fractional offset, then recompute columns. Do not preserve raw pixel scroll position, which becomes wrong when row packing changes. For screen reader use, prefer sufficient tile size and a switchable chronological list with full date and file labels.

## Temporal navigation: the date rail

The design problem is two distinct tasks: moving a long distance and landing precisely. Ordinary fling scrolling remains native, predictable and free. **Only explicit date-rail scrubbing receives magnetic assistance.** Do not attach mandatory snaps to every month header or normal scroll settle.

1. Rest: rail is a quiet narrow visual mark near the right edge, outside gesture-navigation exclusion conflicts. Its interactive region is substantially larger than its visual width. A date pill appears during scroll and fades after inactivity, respecting reduced motion.
2. Acquisition: touching the rail expands its handle without displacing the grid. A finger-offset date pill avoids occlusion. Light feedback confirms entering scrub mode; haptics can be disabled.
3. Coarse scrub: position maps to date sections represented in the actual library. The mapping must be monotonic and communicate whether scale is calendar-time or photo-count. Prefer photo-count position for direct viewport mapping; month ticks show temporal context. Huge empty spans are not blank-screen travel.
4. Precision: pulling the held finger inward from the rail reduces scrub gain, allowing month → week → day refinement. The mode label changes only when useful. This is an experimental proposal; users must also get a simple date picker.
5. Gentle assistance: as explicit drag speed becomes low near an anchor, add weak bounded attraction. Use hysteresis to prevent tremor-induced repeated snaps, immediately yield to movement away, and prohibit large post-release jumps. Candidate tuning must be derived from device prototypes, not arbitrary physics promises.
6. Release: land on the nearest currently indicated section, keep its date header visible, remove overlay. If users abandon the scrub gesture before commit, restore their previous viewport rather than leave an accidental far jump.
7. Date pill tap / accessible action: opens year → month calendar navigation, with only available sections emphasized. Provide previous/next period buttons and direct year/date entry.

All date navigation must honor active filters and sort semantics. When sorted by Added, rail labels Added dates; do not display capture dates for a different index. If sorted by filename or size, rail becomes alphabet/size navigation or hides temporal semantics. Header grouping remains independently explicit.

One-handed users may choose left-edge rail. TalkBack provides a named adjustable control, a value like “June 2024,” and discrete increase/decrease actions; never read every crossed date at fling speed. Keyboard exposes Page Up/Down, Home/End, previous/next day and jump-to-date. Stylus hover can preview the date but cannot be required to use it. Reduced-motion mode removes interpolated zoom and repeated spring movement while keeping direct manipulation responsive.

## Grid refinements that solve real tasks

- **Frozen spatial context:** newly indexed media is staged while browsing, with an explicit update action. Sort changes use the current photo as an anchor when it exists in the new ordering.
- **Time provenance:** selecting the sort label explains capture date, added-to-device date and file modified date with one example. A photo with missing capture time falls back using a documented order and exposes the chosen source in Details. A separate Undated group avoids fabricated certainty when all timestamps are unreliable. Bulk corrections require preview and reversibility, owned by editing workstream.
- **Optional compact sequences:** detect true camera burst groups from metadata where available; visual-similarity sets are separate suggestions. Show a stack count, permit expansion in place and allow “always show individually.” Never silently substitute an AI winner for every photo.
- **Selection with stack clarity:** stack tap opens members; long press presents explicit “cover only” or “all 8” meaning, rather than an ambiguous checkbox. Bulk deletion confirmation resolves actual file count.
- **Thumbnail crop respect:** default center crops may obscure faces or screenshot text. A subject-aware thumbnail crop can improve readability without altering originals. Always allow full-fit thumbnail mode, and never change crop positions as inference updates during a scroll. Evaluate screenshot legibility separately from portrait aesthetics.
- **Lightweight review lane:** after a burst/session is selected, offer Compare / Keep / Share in contextual actions. AI may nominate candidates with transparent reasons like blur; it cannot auto-delete. No permanent Cleanup button eating primary navigation space.
- **Return markers:** after deep date navigation, a temporary “Back to where you were” affordance preserves the former anchor. A Recent jumps history in the date sheet is useful to heavy libraries; hide it if unused.
- **Quiet privacy:** private/excluded sources must not leak through thumbnails, search suggestions or people tiles. Hiding is not encryption; any lock/vault feature needs a distinct accurate promise.

## Search entry and results contract

Search is the AI Search circle beside the root dock, reachable from every root screen without switching mental contexts. Opening it shows a field, recent searches, a small People row if enabled, and Date / Folder / Type scopes. No invitation to chat with a personality. The placeholder can teach one helpful example (“red jacket at the beach”), but user text is the primary element.

Natural language parses into removable chips when deterministic constraints are recognized: person, month, folder, video, screenshot. Semantic similarity and exact filename/OCR matches are labeled distinctly rather than blended into one inexplicable confidence ranking. “Text in image” requires OCR, not an unsupported assumption that generic embeddings can retrieve every receipt number.

Users may search within All or current selection/date scope. An image tile’s contextual “Find similar” opens search using the whole image, with an optional crop-to-subject for more precise retrieval. A pair of examples can refine results: More like this / Less like this; this is a proposal requiring evaluation, not a guaranteed metric-learning system.

When indexing is partial, show `Search covers 4,200 of 18,300 photos` and explain paused/charging status in the expanded sheet. Exact filename/date/folder queries should remain available immediately. No results offers remove constraints, inspect access scope and review unindexed media; it must not falsely say no such photo exists. Search history is locally clearable and private-source results cannot appear without unlocking. People names and machine-inferred labels stay editable.

## Selection, batch actions and gesture arbitration

Long press enters selection with a subtle checked tile, a selected-count title and a short contextual bottom toolbar: Share, Move/Organize, Trash, More. Actions absent from a source's capability are explained on use, rather than leaving a dead tap. “Select all” explicitly means all filtered results, not only visible or loaded cells.

Drag-select uses long-press then movement, with modest edge auto-scroll and a displayed count. Ordinary scrolling never starts selection. Range selection has an explicit first/last alternative for users unable to drag. Date header actions offer Select this day; with selected stacks show actual member count. Keyboard Shift selection ranges and Ctrl/Cmd+A have the same semantics. Stylus barrel buttons are optional shortcuts with a conventional fallback.

Selection is based on stable media identities, not grid positions; indexing or sorting cannot select a different photo under an existing checkbox. Show unavailable/deleted items separately if state changes mid-operation. Share resolves the final file set before opening Android share sheet. Cross-source Move must not pretend to be a cheap metadata update: copy, verify destination, then delete only if permitted, with recoverable progress. System consent dialogs for destructive or write operations remain part of the actual experience unless an appropriate granted media-management capability applies.

Selection remains after recoverable operation failure, with the failed subset identifiable. Successful deletion returns to the neighboring surviving item at the same viewport neighborhood and offers Undo where technically supported. Bulk confirmation includes number of actual files, affected stacks and whether deletion is trash or permanent.

## State inventory

| State | Visible behavior | Important invariant |
|---|---|---|
| First permission not yet granted | Small explanatory screen with Grant access; optional selected-photo path | No fake empty-library claim |
| Limited permission | Usable grid plus small Limited access affordance | No claim of complete scanning |
| First discovery | Show discovered items immediately; cancellable/pausable coverage detail | No blocking full-library progress gate |
| Background AI indexing | Grid unchanged; status within search | No thumbnail reorder or scroll regression |
| Thumb unavailable | Stable aspect placeholder, optional type glyph | No layout reflow |
| Decode corrupt/unsupported | Open details/retry/export alternative where possible | Broken item does not stall neighboring decode |
| Source offline / SD removed | Source status with reconnect action, cached results clearly unavailable | Never infer mass deletion from a detached volume |
| New items during old-date browse | New items affordance; apply on request | No viewport jump |
| Permission revoked | Recheck on resume; inaccessible results removed from usable views | No stale private thumbnails left visible |
| Fast fling | Coarse thumbs, day pill, limited prefetch | Input wins over inference / decoration |
| Scrub drag | Date preview and optional low-speed attraction | Continuous reversible direct manipulation |
| Selection | Count + contextual actions | Stable file identity, explicit stack semantics |
| No results | Explain scope/index state and offer constraint removal | Absence is not confused with incomplete indexing |
| Resume/process recreation | Restore anchor, density, sort, filter and navigational intent | Never return arbitrarily to top |

## Resource and interaction requirements

This is a UX contract, not a full architecture recommendation. The engineering team should use bounded viewport/pre-fetch loading, thumbnail decode sizes matched to cells, cancellation of offscreen jobs, stable identifiers and a bounded memory cache. Avoid full-size image decode in the grid, hundreds of skeleton animations, blur behind every floating surface and animated video previews by default. Background AI yields to scrolling, low battery, thermal pressure and active camera capture. Preserve useful cached lists across refresh rather than clearing and rescanning visibly.

Grid-to-viewer transition expands the selected tile from its actual bounds and returns to the same tile. If rotation, filter or deletion removed that tile, return to the nearest valid neighbor without a broken animation. Store only the state needed to rebuild a viewport; do not retain full-resolution viewer frames for every recently opened photo.

These are candidate acceptance gates to ratify on physical devices:

- Test 1k, 30k and 100k mixed libraries, with nested source coverage, RAW/HEIC/WebP, videos, undated media, denied/revoked permission and removable storage.
- Record cold launch to first usable grid, warm launch, folder-to-All return, tap-to-viewer response, memory peak and steady state, decode cancellation, frame-time percentiles and thermal behavior.
- Evaluate on low-memory midrange and 60/90/120 Hz devices; do not equate fps with responsiveness or low memory with quality.
- A/B standard scrollbar versus date rail for finding known dates and unknown visual targets; measure completion time, overshoot, accidental activation and perceived control. Include single-handed, motor-impaired and TalkBack users.
- A/B stable grid versus optional natural aspect grid for screenshot finding, identifying one image in a sequence, burst selection and general browsing.
- Compare magnetic assistance on/off at low scrub speed, and verify no interference with normal flings. A beautiful demo is insufficient.
- All touch actions have appropriately sized targets (Android guidance: 48dp), distinct focus/pressed/selected states, sufficient contrast and non-color selection feedback. Test large text, reduce motion, switch access, keyboard and foldable re-layout.

## Prioritized release proposal

**P0:** accessible All; transparent coverage; stable fast grid; explicit sort semantics; reliable date rail with date picker fallback; view state restoration; correct selection and trash; basic exact search; bounded resource behavior.

**P1:** optional metadata bursts, reversible smart sequences, semantic search with coverage, thumbnail crop improvements, range selection, keyboard/stylus refinements, recent date jumps.

**P2 experiments:** inward-pull precision scrubbing, weak date magnetism, example-based semantic refinement, temporal landmark density hints. Promote only after measured gains. No continuously animated timeline or automated rearrangement is required to feel sophisticated.

## Sources

1. Android media access / shared volumes / consent and trash: https://developer.android.com/training/data-storage/shared/media
2. Android SAF tree boundaries: https://developer.android.com/training/data-storage/shared/documents-files
3. Android partial photo access: https://developer.android.com/about/versions/14/changes/partial-photo-video-access
4. Android accessibility target guidance: https://developer.android.com/codelabs/basic-android-kotlin-compose-test-accessibility
5. Aves ambiguous date feature request #188: https://github.com/deckerst/aves/issues/188
6. Aves natural scrolling discussion #123: https://github.com/deckerst/aves/issues/123
7. Aves choppy grid report #800: https://github.com/deckerst/aves/issues/800
8. Aves resume context issue #2292: https://github.com/deckerst/aves/issues/2292
9. Aves temporal/group breadcrumbs proposal #226: https://github.com/deckerst/aves/issues/226
10. Fossify large-library input stalls #1092: https://github.com/FossifyOrg/Gallery/issues/1092
11. Fossify flat folders request #593 (background relevance only): https://github.com/FossifyOrg/Gallery/issues/593
12. Reddit organization preferences: https://www.reddit.com/r/androidapps/comments/1v5d35k/best_gallery_app_for_organization/
13. Reddit sort/date confusion: https://www.reddit.com/r/S23/comments/1d9myq0/
14. Samsung Community Recent ordering complaint: https://us.community.samsung.com/t5/Galaxy-S22/RECENT-folder-in-gallery-are-not-in-date-order/td-p/2562299
15. Google official grid organization and stacks: https://support.google.com/photos/answer/14169846?co=GENIE.Platform%3DAndroid&hl=en
16. Google official stack design description: https://blog.google/products-and-platforms/products/photos/google-photos-organization-updates-november-2023/
17. Reddit irregular-grid scanning complaints: https://www.reddit.com/r/googlephotos/comments/1rdv69v/new_layout_can_i_switch_it_back/
18. Google Community stack selection complaints: https://support.google.com/photos/thread/393867350/i-don-t-want-photos-to-stack-it-is-really-annoying?hl=en
19. Aves changelog documents gesture alternatives / retained selection: https://github.com/deckerst/aves/blob/develop/CHANGELOG.md
20. Ente official local gallery and on-device AI feature reference: https://ente.photos/help/photos/getting-started/gallery-mode
21. Ente official hybrid exact/semantic/people search reference: https://ente.com/help/photos/features/search-and-discovery/
22. ScrollTest research, supports separately measuring scroll speed/accuracy rather than guessing: https://arxiv.org/abs/2210.00735

Source caution: Ente gallery-mode documentation and FAQ surfaced inconsistent statements about preserving indexes on later account signup. No recommendation here relies on that transition. Several searches returned community posts with relative publication times; do not use those as exact release dates. Current competitor superiority is explicitly unestablished.
