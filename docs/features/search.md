# Search and Explore (`:feature:search`)

## Reading coverage (13 December 2026)

Visual counts photos with a vector for the active model revision. The denominator is
visible, accessible photos. Text, People and Objects keep two independent measures.
The bar tracks successful photo checks. Matches count distinct photos with current
evidence. A photo with zero faces still advances detection. Face learning has its own
denominator in [People](people.md).

Keep OCR available for offline searches across receipts, screenshots and photographed
documents. Image embeddings support visual queries independently. On a device allowing
one heavy model at a time, OCR detection and recognition share a residency group because
recognition requires the detector lease to remain open. Each stage still consumes its own
memory budget. When profiling, compare committed photos per minute and energy per
completed photo with the same corpus, battery state and thermal conditions. A loaded
GPU delegate alone establishes neither throughput nor energy savings.

For intermittent empty results, capture the debug log immediately with
`adb logcat -d -s LumaSearch`. Compare exact, semantic and final UI lines for one
attempt, including unavailable reason and shown count. Zero exact hits during
the coarse phase do not establish a final miss. Avoid sharing raw query logs.

## Reliability contract — updated 4 December 2026

Literal results remain available while visual search prepares. Query encoding survives the short
visual-phase deadline even when the encoder is already resident: runtime admission can still be
busy. The current query follows completion automatically, including independent colour/garment
encodes; a gateway admission timeout receives bounded automatic recovery. A newer query sharing
an older admission wait subsequently encodes its own text. Query caches are keyed by normalized
text and vector space, and publication/consent are checked again before ranking.

The controller keeps the 4.5-second limit for a silent/stalled stream, but permits explicitly
reported preparation or runtime-busy recovery to continue within a 65-second hard window.
Encoder readiness does not clear a query's Preparing reason; only a later result does. This
prevents the surface from saying no matches while its visual request is still waiting.

The same truth is visible when exact/text hits already exist. The status slot replaces the coverage
sentence with one quiet line: **Exact matches · still looking for visual matches** while the query
is alive. If the visual model has not reported ready, the line is **Loading the visual model · exact
matches shown** and offers **Details**; a cold model is never presented as a failed search. When the
model becomes ready the current query is retried automatically, once per ready edge, so the user is
not asked to tap through a model load. A genuinely stopped search says **Visual search is busy ·
exact matches shown**, **Visual search couldn't finish · exact matches shown**, **Visual search
needs a download** or **Photo understanding is off**, with **Try again**, **Open Settings** or
**Details**. The results are never hidden, dimmed or pushed down for this; the note takes the status
slot that already owns query state. `visualNotice` is the pure decision and `VisualSearchStatus`
renders it. A plain completed search falls through to the ordinary coverage line, so the note cannot
become permanent chrome.

When there are no results at all, the same distinction appears in the status slot while the query is
still alive: **Loading the visual model on this phone** (with a live **· Ns** counter) and
**Details**, **Visual search is busy · still looking** when the model is resident but admission is
busy with indexing, or the matching preparing/reconnecting/paused/rebuilding line. A cold load can
legitimately take tens of seconds on first use; the interactive encode budget is 60 s so the first
load finishes once instead of being cut off and restarted. The timer is the proof that the wait is
alive, and Details shows the real index counts. While a search is active, bulk yields before taking
the embedding engine (100 ms) so it cannot hold the GPU lane while waiting for the engine and block
the query's lane grant; the yield releases claimed rows at their original rank. Ordinary indexing
keeps its blocking queue-order contract. The search hint warms the encoder only to **Prepared**
(query-ready), not Hot, so the optional warm-up cannot sit on the GPU lane ahead of the first
query. The active search is also exempt from the visible-GPU frame-gap rule while the UI is
`Animating`: otherwise its own loading sparkle/timer would keep the governor Animating forever and
starve a ~200 ms encode that can never fit one frame gap. Gestures keep the strict rule. It never claims to be searching the whole library
while nothing is moving. A recovery re-run is named **Retrying visual search · still looking**, so
the retry is visible rather than silent. Search is also a C0 request in the ML runtime: it stops the
current indexing batch at its next item boundary, blocks new claims, and is served after at most one
in-flight native invoke. A normal batch yields within 2s; a batch still holding the engine (a bulk
model load or admission wait) is cancelled, and the loop releases every claimed item to `Queued`
with its original `rank`, so the query never pushes work to the back or makes it repeat.
`InteractiveWork` carries that fact before Conductor admission. If the query ends before the model
is ready, the full state panel reads
**Preparing visual search** with the loading body and a **Details** action, not a premature **Try
again**. The panel switches to the retry action only when the model is ready or the runtime reported
a real failure.

Collection scope, conservative plural object labels and whole-token document matching are covered
by the reliability tests. Input changes are retried and completed duplicate results are republished
for newly discovered owners, so a new duplicate does not wait indefinitely behind a passed cursor.
Implementation, tests and current installed-device evidence: [queue recovery](../development/queue-recovery-2026-12-04.md)
and [verification ledger](../development/verification-ledger.md). These lifecycle guarantees do not
replace broader retrieval-relevance qualification.

## 1. What it does
AI Search ([spec 06](../spec.md), [mock 06](../../design/mocks/06-semantic-search.png)): one focused surface for text and example-image ("find similar") search. Exact, metadata and OCR results come first and semantic results stream in. Scope is editable, long press selects results (with "Why this matched" on the selection bar), filters include "AI-generated", and coverage is honest. When the query is about a person, a quiet people strip sits above the results: real cover media, the user's name, and the catalog's photo count, tapping through to that person's existing People page. A calm, per-query "Hide people" toggle removes face-matched photos while keeping literal and semantic hits, so "what is this person wearing" works; hiding every face result is its own named state, not "no results". Image search can be narrowed to a region with a non-destructive editor (draw, move, resize, clear) that never zooms or rescales the photo. The module also hosts the Explore root ([spec 05](../spec.md), [mock 05](../../design/mocks/05-explore.png)): pinned spaces, Edit for pin and order, and a Spaces sheet that turns each space on or off in one gesture (a setup kind is chosen before its task opens, so a removed People card always has a way back), plus the Documents space with its own calm empty state. Places is not a text query: the catalog has place names, but no grouped browse view, so its card explains that instead of searching for the word "Places".

Explore has two honest non-content states. Before the first catalog answer it says “Opening Explore” with one real indeterminate line, never a header over a blank surface and never fake cards. When the list is genuinely empty it says spaces appear as Gallery indexes photos and offers “Add a space” immediately, so a first run does not look broken. The dock already names Explore, so the page has no display title: a compact bar carries Settings and Edit, and the spaces start immediately below it. The whole Explore page arrives with the shared `Modifier.lumaPageArrival()` (the final 8% of opacity over 160 ms, opacity only: nothing on the page moves): it is a space you enter, unlike All, which is the anchor.

Explore's spaces and Add a space list share one catalog snapshot in `CatalogExploreRepository`.
An invalidation arriving during a query requests one trailing refresh instead of cancelling the
current pass; continuous indexing therefore cannot keep restarting a slow first answer. The
application-scope owner observes only while subscribed, retains the last answer across absences
up to five seconds, then stops and expires its replay. Media access/revision changes, semantic
document labels, faces, collection members and cutouts invalidate the same snapshot as their
owning tables. `ExploreSnapshotTest` exercises slow refresh under sustained invalidations,
shared work, short-return replay and idle expiry; physical frame-time qualification is separate.

## 2. Entry points
| API | File |
|---|---|
| `SearchRoute`, `SearchQueryRoute(text)`, `DocumentsRoute`, `ThingsRoute`, `FindSimilarRoute(mediaId, l,t,r,b)`, `ExploreRoute` | `SearchNavigation.kt` |
| `SearchScreen(onOpenMedia, entry, onBack, onImageQuery, origin, onOpenSettings, onOpenPerson, beforeMoveToLocked)`, `DocumentsScreen(onOpenMedia, onBack, onImageQuery, onOpenSettings, beforeMoveToLocked)`, `ThingsScreen`, `ExploreScreen(onOpenSpace, dock, onOpenSettings, onOpenSearch)` | `SearchNavigation.kt` |
| `SearchViewModel` (adds `previews: PreviewLookup` for people covers and the region stage), `ExploreViewModel`, `ThingsViewModel` | `SearchViewModels.kt` |
| `SearchController`, `SearchEntry`, `SearchMode` (`Idle/Searching/Results/NoResults/NotReady/PeopleHidden`, testable state, no Android) | `state/SearchController.kt` |
| `PeopleInSearch`, `PersonMatch`, `matchingPeople`, `personQuery`, `overlayPerson`, `applyFaceScope`, `peopleInResults` (pure person composition and face policy) | `state/PeopleInSearch.kt` |
| `RegionMath`, `RegionHandle`, `fit`, `move`, `resize`, `handleAt` (pure normalized region math) | `state/RegionMath.kt` |
| `RegionSheet` (region editor over the current image query) | `ui/RegionSheet.kt` |
| `PeopleStrip`, `PeopleHiddenPanel`, `ResultActions.onOpenPerson`, `ResultActions.previews` | `ui/ResultsGrid.kt`, `ui/SearchStates.kt` |
| Selection: `SearchController.selection` / `removeHits`, `SearchSelectionLayer` (top/bottom bars, receipt, confirm) | `state/SearchController.kt`, `ui/SearchSelection.kt` |
| `PhotoActionSession` (Share/Move to Locked/Trash through the one runner), `LumaPhotoFeedbackEffect`, `LumaConsentEffect` | `core/data/action/PhotoActionSession.kt`, `core/designsystem/component` |
| `CoverageLine`, `CoverageSpace`, `CoverageMeasure`, `coverageMeasure`, `CoverageRowState`, `coverageRows` | `state/Coverage.kt` |
| `DocumentsEmptyState`, `documentsEmptyState` (pure, Visual-space readiness) | `state/DocumentsState.kt` |
| `SearchOrigin` (dock circle bounds), `SearchSurface` (Search/Documents), `SearchContent` (stateless, for tests) | `ui/SearchContent.kt` |
| `DocumentsEmptyPanel` (Documents empty surface) | `ui/SearchStates.kt` |
| `ExploreController`, `ExploreRow`, `SpaceTap`, `spaceTap`, `SpaceEntry`, `spaceEntry`, `spaceRoute`, `ExploreContent` | `explore/` |
| Ports `SearchPeopleDirectory`, `PreviewLookup`; stand-in bindings | `data/SearchPorts.kt`, `data/SearchBindings.kt` |

## 3. How it works
```
field/chips/sheets ─edit─▶ SearchController ─queries: MutableStateFlow<SearchQuery>─┐
                                                                     collectLatest │ (supersedes)
SearchRepository.search(q) ─Coarse → Refined* → Final (≤4 Hz)─▶ run(): ResultMerge ─▶ hits / phase / running
   observeCoverage ─▶ coverage     suggestions(text) ─flatMapLatest─▶ suggestions
Final + empty ─▶ Reformulator.candidates ─▶ parallel searches ─▶ reformulations (+ Closest)
UI: QueryField(text) · ScopeRow(scope, suggestions) · StatusSlot(visual note | running | coverage)
    · SearchBody(mode, surface) ─▶ ResultsGrid(hits) | IdlePanel | NoResultsPanel | NotReadyPanel
       | DocumentsEmptyPanel (Documents, no cards)
    · EvidenceSheet · FiltersSheet · CoverageSheet · PlacesSheet (Explore)
```
- **People in search.** `PeopleInSearch.matchingPeople` matches a user-typed name as a whole token sequence (case- and diacritic-insensitive) against the visible People directory. An exact name is already a filter-only query in `SearchEngine.plan`; a longer phrase ("Asha in a red shirt") keeps its value terms and runs one companion `SearchQuery(text = remainder, scope.people = {Asha})`. Primary and person streams run together inside the same query bound. `overlayPerson` keeps primary order and appends new person photos, adding `SearchEvidence.Person` so "Why this matched" and the face scope are honest. The strip also shows people whose face evidence appears in the delivered results, so an image or scene query can still carry a face shortcut. `peopleInResults` only projects real directory rows; an unknown person id is never invented.
- **Hide people.** `applyFaceScope(hits, hide)` strips `SearchEvidence.Person` and
  `SearchEvidence.PersonInPhoto` from every hit and drops the hits whose only evidence was a
  face. A mixed hit (person + visual/text) stays with its non-person evidence, so "what is this
  person wearing" keeps the semantic answer while the person-only matches disappear. The choice
  is kept in `faceScopeByQuery: Map<SearchQuery, Boolean>`; returning to the same query restores
  it. A query whose person-only hits were all hidden enters `SearchMode.PeopleHidden`, whose
  panel says what happened and offers **Show people**. The toggle is shown when either a
  face-matched result or a people strip exists, so it is never a dead control.
- **People in the results (presence).** After the visible list lands, `SearchController` asks
  `SearchPeopleDirectory.peopleIn(top 24 media)` once, bounded at 900 ms, and attaches
  `SearchEvidence.PersonInPhoto` to those rows. This is information about a photo, never a
  reason it matched: it is what makes the people strip work for an **image query** and for any
  visual result ("this is the person in the photos that look like this"). Hiding people removes
  the annotation and leaves the photo. The lookup is one catalog query over the faces table; it
  never scans vectors and never triggers a second search.
- **Find similar in the viewer.** `PhotoAction.FindSimilar` ("Find similar") is offered for a
  still in the library. It pushes `FindSimilarRoute(mediaId)`, warms the encoder before the
  picker (so the picked photo is not answered with a cold `Preparing`), and reuses the same
  `ImageQuery` path. Nothing about encoding or ranking is duplicated.
- **Region search.** `FindSimilarRoute`/the viewer still hand off an `ImageQuery(mediaId, region?)`. The active image chip opens `RegionSheet` through the **Select part** filter chip. The stage is fitted once from the media item's displayed aspect; dragging maps pointers to normalized image space and edits a `NormBox`. `RegionMath.fit` pads the drag's bounding shape, enforces a usable minimum and snaps to `[0,1]`; `move`/`resize` clamp and preserve a minimum. The photo never zooms, scales or re-measures during a gesture; only the overlay draw invalidates. Releasing settles the band once on `LumaSprings.glide` (`from -> fitted`), skipped under reduced motion. Clear, Whole photo and Use this part are always visible; the region is applied through the existing `ImageQuery(mediaId, NormBox)` path and never rewrites encoding or ranking.
- `SearchMode` is the one coarse value the screen switches on: Idle, Searching, Results, NoResults, NotReady or PeopleHidden. NotReady means the index is partial or unavailable, so the screen never claims there is no such photo.
- `ResultMerge`: untouched results take the incoming order (one FLIP through `animateItem`). Once touched, shown hits keep their slots, new ones append, and the refined order waits behind "Show refined results".
- `Reformulator` follows the [empty-edge-states.md](../design/empty-edge-states.md) `search_no_results` rules: widen the date or drop a person, drop the least informative term, add one synonym. Back restores the original query (`history`).
- Explore: `ExploreRow.of(spaces)` makes People, Wardrobe and LiveCollection full-width rows and pairs the other spaces. Preview ids resolve to `PreviewRef` once each through `PreviewLookup`. While the catalog is rebuilding face groups, the People card keeps its last groups faded and captions them "Rebuilding people · N learned faces" (or "· showing earlier groups" when no positive count is reported), using the real `FaceLearning` rebuild signal; the card remains tappable.
- Places: `spaceTap(Places)` returns `ExplainPlaces`, so the card opens `PlacesSheet` instead of calling `onOpenSpace`. The sheet names the count the catalog really holds (`ExploreSpace.count`, distinct `media_metadata.place_name`) and says grouped browsing is not built; the optional "Search by place name" action appears only when `:app` wires `onOpenSearch` to `SearchRoute`. Typing a place name is already a real search: `media_fts.place` is matched by `SearchEngine.textHits`.
- Documents: `DocumentsScreen` starts `SearchEntry.Scope(SearchScope(hasText = true))` with `autoFocus = false` (a browsing space never raises the keyboard). With no cards and no typed query, `DocumentsEmptyPanel` reads `documentsEmptyState(coverage)`: consent off, missing visual pack, still looking, or none found. Readiness is the **Visual** space because `media_documents` is written by the document classifier over image vectors; OCR rows are not the trigger. A typed query, find-similar or any extra filter inside Documents falls back to the ordinary `NoResultsPanel`/`NotReadyPanel`, so a real no-match is never hidden behind a space state. Long press enters result selection here too; "Why this matched" is the single-selection bar action (and a TalkBack custom action).
- Coverage follows the measures above. A row with no reported total omits its count.
- Motion ([motion.md](../design/motion.md) §e and §g): `SearchContent` draws the circle-to-field container transform (pill plus glass) behind the content, all in draw. `ThinkingSparkle` dims its petals while running and plays the glint once per landed result. `SearchHairline` steps through the phases on `drift`.

Collection-name matches apply the same scope and visibility SQL as the other metadata sources,
before the bounded member limit. A Favorites, date, person or folder filter cannot admit unrelated
collection members or let the first unfiltered members crowd out a valid match. Document-label
fallback requires a whole query token: `uniform` and `paperweight` do not imply `form` or `paper`.
Cold unindexed-image and region queries also own their first encode on the application scope.
Their stream waits for the existing preparation and refines once; replacing a query cannot cancel
the model load. The one prepared image result is keyed by source revision, region and vector space
and consumed when delivered, so a later edit cannot reuse it.

Object labels retain whole-label matching while normalizing ordinary plurals and sibilant `-es`
forms such as `benches` and `buses`; `dog` still cannot borrow a `hot dog` detection.

The bounded fuzzy candidate query still requires an exact four-character anchor. An edit inside
that anchor can prevent a real one-edit match from reaching the ranker. Widening this to short
substring scans can crowd the bounded candidate set on a large library; a vocabulary-indexed
candidate source and real-library timing are still needed before claiming general typo tolerance.

## 4. Decisions & why
| Decision | Why | Rejected |
|---|---|---|
| No debounce: `MutableStateFlow` plus `collectLatest` | Conflation plus cancellation means one query owns delivery, and coarse results show on the first frame they exist | A 150–250ms debounce, which adds latency to every query |
| Old results stay until the new query's first snapshot | Typing never flashes an empty grid | Clearing on every keystroke |
| Scope-only queries (a person chip, Favourites) run | A person chip alone is a valid search; dropping its only scope never submits a blank fallback query | Following `SearchQuery.isEmpty`, which ignores the scope (contract TODO) |
| Cells take primitives and look hits up by id on click | Refinements change score and evidence; cells still skip | Passing `SearchHit` (every refine would recompose every cell) |
| Thumbnail key uses rotation 0 | Shares the All grid's cache entries, so a result is often a memory hit | `orientationDegrees`, which caches a second copy |
| Thinking lives in the coverage slot | 48dp minimum, so the grid does not shift for normal counts; the slot grows only when the coverage sentence must wrap instead of ellipsizing | A separate row or spinner, or a permanently taller slot |
| A visual delay is named in the same slot, with results still visible | Exact hits are already useful; the user needs to know more visual matches may still arrive, not a banner or a modal over the grid. The slot is the one owner of query state, and the action is right where the claim is | Hiding or dimming results, a full-width warning card, a toast, or a second status row that competes with the coverage line |
| Ports for People and previews | The module builds and runs before `PeopleRepository` is bound | Depending on an unbound interface |
| Per-space coverage from one repository stream | Visual/Text/People each read their own `SearchSpaceCoverage` (counts, queue depth, model presence, consent) instead of one aggregate repeated three times | Three ad-hoc counts in the sheet |
| A skip is never a result | `indexed` counts committed results only; scheduling completeness may include intentional skips | Counting `Skipped` as done (the 10 November bug) |
| A zero-count space opens its own screen | The screen's empty state explains readiness; Settings is a setup action, not the destination for a space that already exists | Routing Documents/Things to Settings because their count is 0 |
| Explore lives here | contracts.md: "until it gets its own module" | A new module now |
| Removing a space is a switch, not a dismiss | The Spaces sheet lists every space with one On/Off switch; a setup kind is added before its task opens, so a removed People card can always be turned back on | A bare × on the card with no path back (the 26 November report) |
| Object labels are a literal search path beside FTS | `media_objects` is an indexed table; a query whose text equals a label the photo has returns it immediately with `SearchEvidence.Thing`, and semantic hits still append unchanged | A second FTS column, which would mix "dog" with OCR text and could match labels the photo does not have |
| Documents is `SearchScope(hasText = true)`, not a query string | The old `SearchQueryRoute("Documents")` searched for the literal word; the scope now joins `media_documents` for the current revision. Labels (v4) come from existing Gemma image vectors scored against two sharp positives (printed page; receipt/note/whiteboard/sign) and three specific negatives (screens/app UI, portraits/selfies/groups, scenes/food/products), with a 0.05 margin and a hard veto when a detected face covers ≥2% of the frame. OCR text alone never creates a Documents card | A hidden text query, an OCR-length threshold, or a fake collection |
| Things is a real space | Labels are counted per photo, previewed, and open their photos through a normal object search | A dead card or an "Unavailable" row |
| Places explains instead of running a literal query | `media_metadata.place_name` (distinct names, from the offline gazetteer) and `media_fts.place` are real, but there is no place field in `SearchScope` and no grouped place listing in `ExploreRepository`. A literal `SearchQueryRoute("Places")` returned noise and claimed a browse view that does not exist. The card now opens `PlacesSheet`, which states the real count and what is missing, and points at typing a place name (which the FTS path really matches) | Keeping the literal query, a fake place grid, or silently deleting a card whose data exists |
| Each coverage row names its measure | Checks drive scan progress and matches describe live evidence | Treating photos without faces as unfinished work |
| Documents readiness is the Visual space | `media_documents` is written by the document classifier over committed image vectors; OCR rows are not the trigger. `documentsEmptyState` therefore reads consent, model presence, queue depth and committed vectors from Visual, and a typed query falls back to the ordinary no-result help | Reading Text coverage (a supported=false text space could wrongly say "no documents") or claiming a document total the catalog does not expose |
| A changed revision invalidates text and objects in SQL | `media_analysis_revision` deletes both and clears `media_fts.ocr`, so a changed file never answers with its old contents while re-analysis runs | Waiting for the next result page to overwrite |
| Person matches are composed as a second scoped query, not by rewriting the user's query | The primary query must keep every literal and semantic hit; the face stream is additive and can be hidden without changing ranking. Exact names already take the engine's filter-only path | Replacing "Asha red shirt" with a person filter, which loses non-person matches and makes the toggle unable to keep literal hits |
| Hiding people filters evidence, not results by id | A photo that also matched visually or literally is not person-only; stripping its `Person` evidence gives the honest answer while a person-only hit disappears | Dropping every photo of the person, including one the query independently matched |
| The face choice belongs to the query, not Settings | The same person can be the subject of one search and clothing of the next; Back/Recent restores the choice without a global mode | A persistent "people off" preference that silently changes every search |
| The people strip is a grid header, not screen chrome | It scrolls away with results and cannot push the status line or filters; it reuses the real cover media and photo count | A fixed row that steals height and shifts every result |
| Region editing never zooms the photo | The user's mental map of the photo stays stable; normalized points remain meaningful while handles move | A crop/zoom canvas whose coordinate system changes under the finger |
| Region apply is explicit | Drawing is non-destructive and editable; Clear and Whole photo stay one tap away | Rerunning the query on every handle move |
| A missing cover shows initials or the person glyph | Never generate or borrow a face; the placeholder is from the design system and is labelled | A stock avatar or a different person's crop |

## 5. Performance contracts
- **Keystroke:** recomposes `QueryField` and, when suggestions change, `ScopeRow`. Never the screen, the grid or cells. Test: `SearchRecompositionTest`.
- **Coverage tick:** recomposes the two coverage leaves (the line row and the open sheet) and the ring's fraction is read in draw. The line row is the smallest composable that carries the wrapping sentence; the screen, grid and cells must not recompose. Test: same file.
- **Refined snapshot:** only cells whose id, uri or revision changed recompose. Placement animates through `animateItem` (draw and placement, no relayout of other items).
- **Petals, hairline, glint and morph:** state is read only in draw or `graphicsLayer`. Paths and brushes are cached per size, and the frame loops allocate nothing.
- **People strip:** appears only with a person match or face evidence. `PeopleInSearch` runs once per delivered phase or edit on the caller's dispatcher (short lists); the strip itself composes only when the match list changes. Cover media resolves lazily through `PreviewLookup` (bounded to four visible people) and draws in the existing thumbnail pipeline; a missing cover never triggers a generated image.
- **Face scope:** a toggle re-applies `applyFaceScope` to the already-delivered list. It performs no query, no I/O and no DB work; the grid recomposes because its list changed, while cells still skip on unchanged primitives.
- **Person companion query:** at most two named people turn into face-scoped searches per query, inside the same 4.5 s bound as the primary. A failing or slow face stream is logged and dropped; it can never hold the surface or hide primary results.
- **Region editor:** the stage size and image scale are fixed for the whole edit. `RegionDraft` fields are snapshot floats read only in the Canvas draw lambda, so a pointer move invalidates draw and not composition or layout. `RegionMath` allocates one `NormBox` per pointer sample (not per frame); drawing allocates nothing per frame. The settle animation is one `animate` on a float, cancelled synchronously by the next gesture.
- **Threading:** controller writes run on the main scope. Repositories are main-safe, and the touched merge runs on `cpu` (Default). There is no I/O or decoding in composition.
- **Lazy lists:** keys are media id (grid), chip keys (scope row) or space id (Explore), with constant `contentType`s.
- **Documents empty state:** `DocumentsEmptyPanel` reads `coverage` through `derivedStateOf` inside the panel, so a coverage tick recomposes that panel only. It is composed only when there are no hits; a typed query recomposes the panel that already shows the query. The grid and cells are not involved.
- **Places sheet:** one `explaining` value in `ExploreController`; opening it runs no search, resolves no thumbnail and recomposes no card. The sheet is not in the lazy list, so rows keep their keys.
- **Coverage sheet:** the three cards read their own row; the count format is resolved once per card composition and the number is read in the card's leaf text, so a tick never rebuilds the sheet. The sheet scrolls at large font scales instead of clipping.

## 6. How to extend
- **A new person signal:** add it to `PeopleInSearch` as a pure function over the directory and delivered hits, then feed it through `SearchController.refreshPeople`. Keep the strip's input a `PersonMatch` list so nobody invents a cover or count.
- **A new face scope:** extend `applyFaceScope` and its test first; the state machine (`SearchMode.PeopleHidden`) and the ScopeRow chip follow.
- **A new region gesture:** add it to `RegionMath` (normalized, pure) with a test, then call it from `RegionSheet`'s pointer loop. Never add a second image transform while editing.
- **A real Place scope (replacing the Places explanation):** add `place`/`city` to `SearchScope` (core model), a setter in `SearchController`, an `item(key=…)` in `ScopeRow`, a section in `FiltersSheet`, handling in `SearchController.merge`, and a `ScopeSql` clause over `media_metadata.place_name` (or a `place` table) in `:core:data`. For a browse view, add a place listing to `ExploreRepository` (name + count + previews), a `PlacesRoute`/`PlacesScreen`, and map `SpaceTap.ExplainPlaces` to that route in `:app`; keep the explanation as the setup state when the listing is empty. Do not restore `SearchQueryRoute("Places")`.
- **An evidence kind:** add the `SearchEvidence` subtype (core model), a branch in `EvidenceRow` (`ui/EvidenceSheet.kt`) and a string.
- **A new literal catalog path:** add a narrow DAO query next to `ObjectDao.hits`, a `SearchEngine` method that builds scope SQL with `ScopeSql.build`, and merge it into the `Coarse` phase in `CatalogSearchRepository.search` so it lands with the other catalog facts.
- **A reformulation rule:** add a `ReformulationKind` and its logic in `Reformulator.candidates`, a label in `reformulationLabel`, then extend `ReformulatorTest`.
- **An Explore space kind:** add it to `ExploreSpaceKind`, then update `kindTitle`, `kindSupporting`, `kindIcon` and the preview branch in `SpaceCard`, `ExploreRow.isFullWidth` if it's wide, `spaceTap` if it has no browse view, and the `onOpenSpace` mapping in `:app`. Collections (and its empty-space setup) maps to `FoldersRoute(FoldersScope.Collections)` pushed above Explore, never to the physical Folders tab.
- **A Documents empty state:** add a `DocumentsEmptyState` case, map it in `documentsEmptyState`, then add its title/body/kind branch in `DocumentsEmptyPanel` (`ui/SearchStates.kt`) and a test in `DocumentsStateTest`.
- **A status line state (Paused, Downloading):** add a `CoverageLine` case, map it in `CoverageStatus`, and add the [first-run.md §9.4](../design/first-run.md) copy.

## 7. Wiring
See [feature/search/WIRING.md](../../feature/search/WIRING.md): routes, the `onOpenSpace` mapping, the origin bounds for the morph, the viewer find-similar hand-off, and the stand-in DI bindings to delete when `:core:data` lands.

Four callbacks are optional and default to null, so the feature builds and explains without them:
`ExploreScreen(onOpenSearch = { backStack.add(SearchRoute) })` enables the Places sheet's "Search by
place name" action; `DocumentsScreen(onOpenSettings = { … })` enables its consent/model action and
the Coverage "Open Settings" action (the `:app` Documents entry passes it); and
`SearchScreen(onOpenSettings = { … })` enables the same Coverage action on the plain Search surface;
`:app` passes it for `SearchRoute`, `SearchQueryRoute` and `FindSimilarRoute`, opening
`SettingsRoute(highlightKey = "ai.understand_enabled", from = "Search")`.
`SearchScreen(onOpenPerson = { id -> backStack.add(PersonRoute(id.value)) })` is wired in all three
`:app` Search entries, so a people-strip avatar opens the existing People page. `SearchViewModel`
takes `PreviewLookup` (already bound as `SearchPreviewLookup`) for covers and the region stage; a
null previews port leaves initials in the strip and shows the region editor's unavailable state.

## 8. Gotchas & TODOs
- **People compose only when the face index has real rows.** A named query that exactly matches a person but returns no face evidence shows the ordinary state, never a People strip or a "Hide people" toggle. There is no fallback that fabricates faces or counts.
- **The companion face query is a second repository search.** It is capped at two named people and shares the primary query's 4.5 s bound. If the runtime cannot answer it, the primary results still land; do not turn a failed face stream into a `NotReady` reason.
- **`faceScopeByQuery` is session state.** It deliberately is not persisted to Settings. A configuration change keeps it because the controller survives via the ViewModel; a process death starts every query shown.
- **The region editor uses the media item's displayed aspect.** If `PreviewRef.widthPx/heightPx` are missing it uses a portrait stage; the image is `FillBounds`, so a wrong aspect would stretch the preview while normalized selection remains proportional. The encoder receives the original normalized box, never screen pixels.
- **The region stage does not zoom.** Do not add pinch/pan or a layout-changing crop there without re-deriving the pointer mapping and testing `RegionMath` against the drawn rect.
- Stand-in bindings (`FakeSearchRepositoryBinding` and others) cause a duplicate-binding error once real ones exist, so delete them in the same change.
- The fake library's URIs (`content://media/…/10000+`) don't exist on a device, so tiles show placeholders until the real repository lands.
- `SearchQuery.isEmpty` ignores the scope. The repository must treat scope-only queries as metadata searches (TODO contract).
- TODO contract: OCR-only reformulation ("Text in photos: …") needs a modality on `SearchQuery`. "Closest" uses the first reformulation's top hits, because the result has no below-floor hits field.
- TODO: the IME composing span is not stripped (`LumaSearchField` takes a `String`). Supersession bounds the cost.
- TODO: Paused, Waiting and Downloading coverage copy needs `IndexingStatusSource`. Today the slot shows Learning, Queued, Done or Unavailable; the sheet distinguishes model missing, waiting, queued, indexing, complete, failed and intentionally resolved.
- TODO: editing sources and folders in Filters needs a sources list. A find-similar source that is inaccessible isn't detected yet. Telemetry `search.reformulate[kind]` is not yet recorded.
- TODO: Explore People previews need `PeopleRepository`, and Documents shows a 2×2 grid rather than the mock's fanned cards.
- Results aren't passed to the viewer as a collection: the viewer pages the whole library.
- **Result selection (26 November 2026).** Search results support long-press and drag multi-select.
  The top bar replaces the query field (same viewport, same scroll) with the count, Select all /
  Deselect all and the close control. The bottom bar carries the normal photo actions — **Share**
  (with the location receipt), **Move to Locked** (through the host's first-use explainer) and
  **Trash** (confirm, then Undo) — plus the two search-specific actions for a single result:
  **Why this matched** and **Find similar**. Long press no longer opens evidence directly; evidence
  stays a TalkBack custom action and the single-selection bar action. Every result tile carries the
  subdued `LumaTileExpandButton` while selecting, so any result can be opened without losing the
  selection. Trashed rows leave the visible snapshot at once; Undo re-runs the current ranked query
  so they return in their real places. A new query clears the selection.
- Search **Explore** still has no multi-select; the card surface is a navigator, not a photo grid.
- `:app` still has `else -> SearchQueryRoute(space.title)` for unhandled space kinds. Places never reaches it now (`spaceTap` intercepts the card), but the fallback should be deleted so a future kind cannot regress into a literal title query.
- The Places sheet's "Search by place name" action and the Documents "Open Settings" action are wired in `:app`; `SearchScreen(onOpenSettings)` is wired for `SearchRoute`, `SearchQueryRoute` and `FindSimilarRoute`, so the Coverage action is available on plain Search too (see §7). The stale "get things done" note below is historical.
- The Coverage sheet's three counts measure different things (photos searchable, photos with text, photos with faces). They are not comparable to each other and must never be summed or averaged.

## 9. Coverage truth (11 November 2026; Faces evidence corrected 18 November 2026)

`SearchRepository.observeCoverage()` is the single readiness stream for the line under the field,
the Coverage sheet and Settings (through the shared `IndexingStatus`). It combines catalog facts
(visible photos, committed image vectors, text rows, **photos with face rows**) with the runtime's
durable `Coverage` per space and the consent settings the indexer actually obeys. It emits at most
once per second.

One vocabulary, never mixed:

| Fact | Source | May be shown as |
|---|---|---|
| **Declared** | model catalog / pin | "needs a download" |
| **Downloaded** | verified `.ok` marker on disk (`ModelPresence.OnDisk`) | "Model on this phone" |
| **Loaded** | residency level above `OnDisk` | internal only; never "indexed" |
| **Indexed** | committed vector/text rows; for People, **current face rows** (`SearchSpaceCoverage.indexed`) | Visual: "N of M photos searchable"; Text: "Text found in N of M photos"; People: "Faces found in N of M photos" |
| **Useful** | an indexed result the query actually returns | result grid only |

`Skipped` work (a gate resolved it without a result, or the model was absent) is never `indexed`.
`SearchCoverage` still carries the aggregate `total/visualIndexed/textIndexed/facesIndexed` for
compatibility, but the sheet reads `SearchCoverage.space(IndexSpace.Visual/Text/Faces)`:

- **Visual** — committed image vectors; queue depth from the ledger; verified search pack.
- **Text** — committed OCR rows; `supported = false` when no OCR executor exists on this build.
- **People** — **photos with current face rows** (`SearchDao.observeFacePhotoCount`), queue depth
  and failures from the ledger; `consented = false` reads "Face grouping is off", not a broken
  count. The model missing is a separate, later state.

Each row is labelled by what it measures (`coverageMeasure` in `state/Coverage.kt`):

| Row | Measure | Count line | Never |
|---|---|---|---|
| Visual | `PhotosSearchable` | "N of M photos searchable" | — (this is the canonical number) |
| Text | `PhotosWithText` | "Text found in N of M photos" | "searchable", "understood", "checked" |
| People | `PhotosWithFaces` | "Faces found in N of M photos" | "searchable", "understood", "checked" |

**Why People reads the catalog, not the ledger (18 November 2026).** The owner deleted all People
data from Explore → People ("Delete face data") and the Coverage sheet still said "3,612 of N
photos checked for faces". Root cause: `buildCoverage` mapped the Faces row's `indexed` from the
ML ledger's `done` rows, which prove a scan was scheduled and never decrement, so they kept
claiming photos over an empty `faces` table. The count now reads `COUNT(DISTINCT media_id)` over
visible media, so it falls to zero with the purge — and the wording names the evidence ("faces
found"), never a scan history ("checked"), because history cannot prove what is on the phone now.
Reproduced end-to-end in `core/data/…/search/FaceCoverageTruthTest` through the real
`CatalogPeopleRepository.setConsent(Declined, purge = true)`. A scan that settles with **zero**
face rows can no longer claim "The rest have no faces" (unknowable after a purge); the copy says
"No face data on this phone" (`CoverageCopy.ResolvedNone`), which is true both after a genuine
zero-find pass and after a deletion.

The line under the field is `CoverageLine.of`, which reads **Visual only**: Text and People counts
can never make it say done. The sheet's status copy follows the same rule ("Every photo is
searchable" only for Visual; "Text/Faces found in every photo" for the others). A row with no
reported total shows no count at all rather than "0 of 0".

When the pack is verified but no vectors are committed while work is queued, both the line and the
sheet say "Model on this phone · N queued" rather than "0 of N" looking stalled or complete. If the
only remaining rows are skips from when the model was absent, the sheet says "resuming". A previous
pass that skipped work because the model was absent is re-armed by the runtime
(`rearmSkippedWork`), so those photos become searchable without re-enumerating the library.

## 10. Tests
`feature/search/src/test/` (JVM, Robolectric for UI). Run `./gradlew :feature:search:testDebugUnitTest`. Record or verify goldens with `:feature:search:recordRoborazziDebug` and `verifyRoborazziDebug` (written to `src/test/snapshots/search/`).
| Test | Covers |
|---|---|
| `state/StateLogicTest` | `ResultMerge`, `Reformulator`, `CoverageLine` (learning/queued/done/unavailable, Visual-only top line), per-space `coverageRows`, `coverageMeasure` (Visual/Text/People never conflated), People consent/pack/queued/indexing/done states, date presets and labels, petal timing |
| `state/DocumentsStateTest` | `documentsEmptyState`: loading, queued/partial still looking, complete none found, consent off, missing visual pack, and Text never driving Documents |
| `state/SearchControllerTest` | supersession (≤1 active search), touched freeze, reformulations and Back, NotReady vs NoResults, scope-only, find similar, suggestions, live coverage; person-name companion queries; hiding people removes face-only hits while keeping text/visual hits; per-query face choice; `PeopleHidden` |
| `state/PeopleInSearchTest` | whole-token/diacritic name matching; remainder query composition; stable overlay order plus `Person` evidence; the face-scope contract (person-only removed, mixed keeps non-person evidence); real-directory-only result people |
| `state/RegionMathTest` | padded/snapped fit, minimum size, bounded move, edge/corner resize, handle hit order, area and usability |
| `explore/ExploreControllerTest` | row pairing, preview resolution, add, move and remove; Places explains instead of opening a literal query; adding Places does not open setup; Documents/Things add and open their own screen instead of Settings |
| `ui/SearchRecompositionTest` | a coverage tick and a keystroke recompose no screen, grid or cell |
| `ui/SearchEmptyStateTest` | the shared state material is copy-only (never `Frames`); a NotReady result renders the state panel and no results grid |
| `ui/SearchVisualStatusTest` | exact results keep their grid while the status slot names the visual phase; busy/missing/working decisions and their actions; no inline note without hits |
| `ui/SearchScreenshotTest` | idle, scoped results, not ready, no results, model missing, evidence, filters, similar, Explore (plus edit), light and dark |

## Integration update (9 October 2026)

App registers Explore, text-query and find-similar routes and connects root tab 2. Production DI uses core/data Search/Explore repositories, PeopleRepositoryDirectory and CatalogPreviewLookup. Circle-origin transform is wired; image-query picking is wired through `FindSimilarRoute`/the viewer hand-off.
Validation: source wiring applied; awaiting first full assembleDebug and device checks. No performance targets are claimed as measured.

Search close callbacks read rememberUpdatedState through the Compose getValue delegate.


## Blank reformulation correction (11 October 2026)

Reformulation candidates with no text and the default scope are discarded. A person-only scope remains a valid query; dropping its only person cannot become an unfiltered library search. Build 23 passed all 35 Search tests, including the direct regression.

## Empty Explore setup (11 October 2026, awaiting verification)

An empty fresh catalog still omits data-free dashboard cards. Add a space now offers People, Wardrobe, Documents and Collections even when their hidden default configuration rows were already seeded. Choosing an empty kind closes the sheet and opens its owning setup/consent task (People, Wardrobe setup, Folders collections, or Photo understanding settings for Documents); it does not fabricate a card or count. Populated kinds remain added normally. Things/Cleanup remain unavailable until their result sources exist. Regression tests: `ExploreSetupTest` over the real catalog and `ExploreControllerTest.emptySpaceChoiceOpensSetupWithoutCreatingSyntheticCard`.

## Collections opens the Collections scope (10 November 2026)

Both `onOpenSpace` and `onSetupSpace` for `ExploreSpaceKind.Collections` now push
`FoldersRoute(FoldersScope.Collections)` in `:app` (a separate entry above Explore), so the user
lands on the Folders root's Collections tab rather than tab 0. Back returns to Explore, the physical
Folders entry underneath keeps its own tab/scroll, and no fourth dock tab was added. Regression
tests: `RootNavigationTest` in `:app`.

## 21 November 2026 — image search no longer requires a stored vector

The owner's text search was healthy in the same build, but "Similar to this photo" returned
"Dates, places and file names work now" with a source photo outside the 7,143 already embedded.
`SearchEngine` used `FlatVectorIndex.vectorOf(id)` for a whole-image query and gave up with
`IndexNotStarted` when the photo had no committed vector; region queries always failed because
`CoreMlGateway.embedRegion` was a stub.

Now `MlTask.EmbedImage` (wire12) encodes the example photo — whole frame or a `NormRect` region —
with the query role in `:ml`, and `CoreMlGateway.embedRegion` maps its reasons honestly. The catalog
still owns ranking, visibility and scope (the returned vector is scanned by `FlatVectorIndex`), so
no second corpus or ranker appears. The coarse preview stays stored-vector-only (it must emit
synchronously); the final phase is bounded by the semantic deadline, waits a bounded slice for a
cold shared slot and reports `Preparing` rather than killing the load, and a photo that cannot be
decoded reports `ReferenceUnavailable` instead of the misleading "No similar photos found yet".
`CoreMlGateway.embedText/embedRegion` also bound the client await at 8 s so a stuck `:ml` admission
returns `RuntimeBusy` instead of hanging a caller.

Regression: `SemanticPreparationTest.anUnindexedExamplePhotoIsEncodedAtQueryTime` (source photo has
no vector; the query still returns the stored neighbour) and the wire round-trip. Device
qualification pending on the next installed build.

## 11 November 2026 — device truth

On a Pixel 11 Pro with 13,779 photos the Coverage sheet shows differentiated states (Visual "Model
on this phone · N queued", Text "Not available on this build", People consent/pack state) and
collapses the keyboard when it opens. The first real index run produced 42+ committed vectors, so
the numbers move from 0. Remaining: full index and a real text-query result; live collection
neighbors; per-space ETA.

## 12 November 2026 — Places, coverage measures, Documents state

Three truth fixes in `:feature:search` (no `:app`, core or database change):

1. **Places no longer lies.** The card is intercepted by `spaceTap(Places) == ExplainPlaces` and
   opens `PlacesSheet`, which states the real distinct place-name count and says grouped browsing
   is not built. It never calls `onOpenSpace`, so the `:app` fallback
   `SearchQueryRoute(space.title)` is unreachable for Places. The sheet's "Search by place name"
   action is optional (`onOpenSearch`, unwired in `:app`); the text still tells the user to type a
   place name, which the existing `media_fts.place` path matches.
2. **Coverage rows name their measure.** `CoverageMeasure`/`coverageMeasure` distinguish
   "photos searchable" (Visual), "photos checked for text" (Text) and "photos checked for faces"
   (People). The sheet's counts and status lines follow that split; "Every photo is searchable" is
   Visual-only. The line under the field still reads `CoverageLine.of` (Visual only). A coverage
   row with no total shows no count, not "0 of 0". The sheet scrolls at large font scales.
3. **Documents has a calm, honest empty state.** `documentsEmptyState` reads the Visual space
   (documents come from image vectors, not OCR rows) and distinguishes loading, still looking,
   none found, consent off and missing pack. `DocumentsScreen` opens without focus or keyboard,
   its field reads "Search documents", result tiles are labelled "Document", and long press enters
   selection (evidence is the single-selection bar action). A typed query, find-similar or
   any extra filter falls back to the ordinary no-result help. "Open Settings" is optional
   (`onOpenSettings`; `:app` passes it on Search and Documents); Coverage is always available.

Small polish in the same change: Filters and Evidence sheets clear focus and hide the keyboard
(like Coverage already did); Add-a-space and Places sheets scroll. All copy uses semantic tokens
and both themes.

Tests: `DocumentsStateTest`, `StateLogicTest.topLineReadsVisualOnly_neverFacesOrText` and
`eachRowNamesTheMeasureItCounts`, `ExploreControllerTest.placesExplainsInsteadOfOpeningALiteralQuery`
and `addingPlacesAddsTheCardRatherThanOpeningSetup`. Existing screenshot goldens do not include the
Coverage sheet, the Places sheet or the Documents empty state, so no golden was re-recorded.

Still needs a device walk: a Places card on a catalog with real `place_name` rows (open the sheet,
read the count, confirm no search runs); Documents with zero cards while visual indexing is
partial, then complete, then with consent off/missing pack; the single-selection "Why this matched"
action from a Documents tile; Coverage sheet at font scale 2.0 in both themes; and keyboard
dismissal from Filters and Evidence. The optional `:app` callbacks and the unreachable
`else -> SearchQueryRoute(space.title)` fallback are still open wiring items.

## 12 November 2026 — emulator walk fixes

The emulator walk in `validation/emulator-2026-11-12/` found the following Search defects (plus
the Explore → Documents hijack reported in screenshot 36). All fixes stay inside `:feature:search`;
no `:app`, core or database change.

1. **People coverage no longer contradicts People consent.** `coverageRow` checks consent first,
   then a missing pack, then a missing executor. The runtime removes a DAG node when its weights are
   absent, so a consented People row can report `supported = false` even though the app ships face
   grouping. A shipped space (`Visual`, `People`) with consent on and no runnable executor now maps
   to `ModelMissing` ("Model not downloaded"), never `NotSupported` ("Not available on this build").
   Text keeps `NotSupported` because OCR may genuinely not ship. The Coverage card offers
   "Open Settings" when `onOpenSettings` is wired. The canonical Visual "photos searchable" line is
   unchanged.
2. **Empty, error and not-ready states are copy only.** `SEARCH_STATE_MATERIAL` is
   `LumaStateMaterial.None` and is shared by `NotReadyPanel`, `DocumentsEmptyPanel` and the Explore
   empty state. The old `Frames(cells = 9)` / `Frames(cells = 4)` material drew blank outlined
   cells that read as a loading skeleton and pushed the real message to the bottom. A state panel
   never renders placeholder cells. `NoResultsPanel` still shows real, faint "Closest" matches, as
   the empty-edge-states spec requires; those are data, not placeholders.
3. **Text wraps instead of clipping.** The coverage sentence uses a local `CoverageStatusRow`
   (the design-system status row is single-line), so "Visual search needs a download. Dates, places
   and text work now" wraps and the 48dp minimum keeps short states unchanged. `SearchContent`
   applies `imePadding()`, so a not-ready/no-result panel stays above the keyboard. The Filters
   sheet now has a fixed footer outside its scroll area and `imePadding()`; Reset and Done are
   reachable on open at every font scale.
4. **Explore opens the honest destination, not Settings.** `spaceEntry(kind)` decides what "Add a
   space" does: People and Wardrobe open their consent/setup task, Collections opens the Folders
   Collections scope (`Setup`); Documents and Things are added and then opened on their own screen
   (`AddAndOpen`), whose empty state is the honest destination even at zero results; Places, Cleanup
   and saved searches are only added (`AddOnly`). `spaceRoute` builds a route descriptor with no
   invented count or previews. This removes the zero-count hijack that sent Explore → Documents to
   Settings → AI & search and hid `DocumentsEmptyPanel`.

Tests: `StateLogicTest.peopleConsentOnMissingPackReadsModelMissingNotUnsupported`,
`textWithoutAnExecutorStillReadsUnsupported`, `peopleConsentOffWinsOverAMissingPack`,
`peopleStatesDistinguishQueuedIndexingAndDone`; `ExploreControllerTest.documentsAndThingsOpenTheirOwnScreen_evenAtZero`;
`ui/SearchEmptyStateTest` (copy-only material, NotReady panel with no results grid).

Still needs an emulator/device re-check: People consent on + pack absent (row reads "Model not
downloaded", and the action opens Settings because `:app` now passes `onOpenSettings` to
`SearchScreen`); "beach" with the
keyboard up (message visible, no ghost cells); Filters on open (Reset and Done visible); Explore →
Documents with zero results (opens the space, not Settings; Things follows the same rule when it is
offered); both themes and font scale 2.0. The screenshot goldens for `not_ready`, Documents, Explore
empty and Filters change and need re-recording.

Out of scope in this change:

- **AI invite tail (F10)** lives in `:feature:onboarding` (`ai/InvitationCallout.kt`) and is
  positioned by `:app`; it is not part of `:feature:search`.
- **People's empty-state frames (F4)** live in `:feature:people`; the shared component is unchanged,
  so that module must switch to `LumaStateMaterial.None` (or an icon well) separately.
- **`SearchScreen`'s `onOpenSettings`** is wired in `:app` for `SearchRoute`,
  `SearchQueryRoute` and `FindSimilarRoute`, so the Coverage and inline visual-state actions open
  Settings with the understanding row highlighted. The "Model not downloaded" copy is fixed even
  when the host passes null; Coverage remains the fallback action.

## 13 November 2026 — suggestion identity (audit #1)

`SearchSuggestion` now carries `id`, the suggestion's own identity: `person:<id>` for a person,
`recent:<query_key>` for a recent, `place:` / `thing:` / `collection:` + the normalised label for
the catalog label rows, and `date:` + the typed phrase. `ScopeRow` keys by `s.id`, never by
`(kind, label)`. Two people named Sam, or two recents with the same text but a different scope, now
render as two chips instead of throwing a duplicate-key `IllegalArgumentException` at measure time.
Tapping is unchanged: `applySuggestion` still reads kind, query and label.

Tests: `ui/SuggestionRowTest.sameLabelSuggestionsRenderWithTheirOwnKeys` composes `ScopeRow` with two
`Person/Sam` suggestions that have different ids and asserts both chips exist.

## 13 November 2026 — semantic ranking truth

`black tshirt` on a real 23,477-photo library returned unrelated photos, worse on scroll. The full
evidence and numbers are in
[search-embedding-diagnosis-2026-11-13.md](../development/search-embedding-diagnosis-2026-11-13.md).
The three code defects fixed here:

1. **Query instruction.** `EmbeddingGemmaSlot.QUERY_PREFIX` is now the model-card query prefix
   `task: search result | query: `, not the undocumented `task: search query | text: `.
2. **Candidate loss.** `FlatVectorIndex` now computes an exact cosine over **every** resident vector,
   with each vector's decoded norm cached at refresh. The old 500-candidate sign-bit prefilter
   dropped 127 of the owner's 627 vectors, including up to 6 of the exact top 20. Hamming order is
   now only the coarse preview for an image query.
3. **Noise tail.** `SearchEngine.semanticFloor(top)` stops the visible semantic list at
   `max(0.08, 0.92 × top)` — the existing *Strong* band. Before, the 0.08 absolute floor filled all
   200 slots for every query, and hit #200 was below the corpus's median pairwise similarity.

The results grid now ends with an honest footer: `SearchController.hasVisualResults` plus
`resultsEnd(CoverageLine, …)` say "Strongest matches among N of M photos searchable" with the
Coverage action when the visual index is partial, and nothing for a literal/metadata list. The
footer reads coverage in its own item, so a coverage tick never recomposes the grid or cells.

Not fixed here (needs data or a later model step): 97.4 % of the library had no vector at diagnosis
time (`embed.image`: 22,350 pending), uniformly black frames rank as "black", screenshots/chat images
still enter the visual ranker because the indexer's `texty` fact never reaches the catalog, and the
model ranks a teal t-shirt 0.0025 above a real black top for "black tshirt". The debug-only
`app.luma.debug.SEARCH_PROBE` broadcast dumps the real query vector and full score list for the next
device evaluation.

Tests: `CatalogV2Test.smallCorpusIsRerankedExactlyWithoutPrefilterLoss`,
`CatalogV2Test.semanticFloorKeepsTheStrongBandNotAFixedCutoff`, `FlatVectorRankingTest`, and
`ResultsEndTest` in `feature/search/src/test/.../state/StateLogicTest.kt`.

## 14 November 2026 - Documents pages, Explore uses the root scaffold

Opening a photo in the Documents space used to reach the viewer as `ViewerOrigin.Single` because
`:app` did not map `DocumentsRoute`; swiping did nothing. It now opens `ViewerOrigin.Documents`, a
durable catalog scope (current-revision document labels, in timeline order), so the viewer pages
exactly the documents the grid showed. Relevance-ranked text search and Things stay single: they
have no durable ordered context (a frozen result order belongs to the search pipeline).
`ExploreContent` no longer reads `WindowInsets.navigationBars` or places the dock itself; it uses
`LumaRootScaffold` (dock, clearance, safe horizontal insets) like All and Folders, which also gives
it the active-tab reselect and the shared root swipe.

## 14 November 2026 — bounded semantics, exact-first, colour+garment

The 14 November device pass found two separate failures behind one "search is broken" report.

**Exact results were already immediate; the final phase held the surface.** `aadhar` has two
accessible filename matches (`aadhar_1.jpg`, `aadhar_2.jpg`) and they render as soon as the coarse
phase runs. The status slot kept saying "Looking through 23,499 photos" only because the final
semantic phase was waiting behind the embedding runtime: logcat showed continuous 64 KB image
embeddings of 6.4–8.5 s each and a 6.7 s text invoke while the bulk index stream was active. The
Documents scope also hid the exact hits because those files are not in `media_documents`.

Fixes:

1. `SearchEngine.semanticHits` wraps the final phase in a **2.5 s deadline**. A timeout returns the
   coarse hits plus `SearchUnavailable.RuntimeBusy`, so the status says what was still searched
   instead of spinning forever. Supersession also reports `RuntimeBusy`; a restart, thermal
   throttle or missing pack keeps its own precise reason. The surface itself has a **4.5 s total
   bound**, a query waits at most **1.5 s** for an engine held by indexing, and a cold encoder gets
   **1.8 s** of preparation before the status turns to `Preparing`.
2. `textHits` runs the exact FTS query **without the Documents scope filter**. A file named
   `aadhar_1.jpg` is evidence a human can inspect even when the semantic document classifier did
   not label it. Semantic/object hits still honour the scope.
3. The embedding request remains `Priority.Interactive`; the remaining wait is one non-interruptible
   native image invoke, not scheduler starvation. The deadline bounds the user-visible effect.

**`black tshirt` over-matches because one embedding does not bind colour to garment.** On the
owner's 1,050-vector index the top full-phrase scores are nearly tied (0.7267 … 0.6881). Scoring the
same stored vectors against `black` and `t-shirt` separately separates them:

| evidence | full | black ratio | t-shirt ratio | kept |
|---|---|---|---|---|
| black t-shirt (964) | 0.7267 | 0.921 | 0.944 | yes |
| black t-shirt (992) | 0.7242 | 0.920 | 0.925 | yes |
| teal t-shirt (1012) | 0.7011 | 0.858 | 0.998 | no |
| black object (602) | 0.6881 | 1.000 | 0.856 | no |
| yellow/teal (547) | 0.6907 | 0.856 | 0.923 | no |

`SearchAttributes` conservatively parses one colour + one garment (`black tshirt`, `black t-shirt`,
`red dress`, `white t shirt`); ambiguous phrases (`black and white shirt`, `shirt and jeans`) stay
on the single-embedding path. `AttributeRanker` normalizes each attribute against its own best
candidate, requires **both** ratios ≥ 0.90, and ranks by the minimum ratio. Hybrid hits carry
`Visual` plus `Metadata("Matched", "black t-shirt")` evidence. The candidate set is the full-phrase
top 600, still resident-only; there is no catalog-wide scan.

The viewer pager uses `SearchRepository.lastResult`: the exact final ordered hits the grid just
displayed, keyed by the library mutation. A replay after a deadline can legitimately degrade to a
different list, so a swipe must not silently switch orders; a media change still invalidates the
snapshot and replays.

The debug `SEARCH_PROBE` now writes the query dimension/norm, active space model, and the component
ratios for the top 20 candidates. Device evidence is in `validation/search-2026-11-14/` and
[search-device-2026-11-14.md](../development/search-device-2026-11-14.md).

Remaining known quality limit: screenshots and chat images still enter the visual ranker because
the indexer's `texty` fact does not reach the catalog; a screenshot of a black t-shirt can therefore
rank alongside the photo.

## 15 November 2026 — hybrid lexical + semantic ranker

Search is now a fusion of independent candidate sources, not a literal list with vectors appended.

**Sources and trust.** File name `1.0`, exact OCR `0.9` (`1.0` when the item is a document),
metadata `0.8` (document labels, collection names and their ordered members, object labels, place,
filter-only rows), path `0.35`, semantic `0.8`. Exact matches
use the source weight, prefixes `0.85×`, fuzzy `0.6×`. Path-only hits can never outrank a name or
OCR hit; generic path tokens (`DCIM`, `Camera`, `Pictures`, `WhatsApp`, `Scan`, `Exports`, …) are
ignored.

**Fusion.** `HybridRanker` uses weighted reciprocal-rank fusion:
`score = Σ weight × kindFactor / (60 + rank)`, multiplied by `0.5 + 0.5 × tokenCoverage`. It never
sums raw bm25/cosine scores. Exact lexical rows get a small additive boost, and the final order is
score desc, media id asc. That makes pagination stable and lets the viewer page the exact final
snapshot (`SearchRepository.lastResult`).

**Fuzzy.** Only tokens of at least 5 characters participate. Exact → prefix → fuzzy; fuzzy allows
edit distance 1 below 9 characters and 2 at 9 or more. A bounded candidate query uses the first four
characters as a `LIKE` anchor over file name, path and OCR text, verifies the edit distance in
Kotlin, and runs only when the exact/prefix phase found fewer than 5 rows. Results are cached per
(token, scope) with the catalog stamp, capped at 32 entries and 200 candidates; there is no
per-keystroke catalog scan. Fuzzy hits carry `Spelling: fuzzy match` evidence and rank below exact.

**OCR eligibility.** `AssetRef.likelyText` is set from specific file-name/path tokens (`scan`,
`aadhar`, `aadhaar`, `receipt`, `invoice`, `certificate`, `document`, …), travels over the wire and
through the durable `ml_asset` ledger (ml DB v3, additive migration), and admits OCR even when the
visual `texty` probe is below its cosine threshold. Generic camera/chat paths stay on the probe.
The printed "Aadhaar" text then reaches `media_text`/`media_fts` and the exact OCR source.

**Evidence.** Name → `File name`, OCR → `Text in photo` (snippet + ranges), path → `Folder`,
metadata → `Thing`/`Place`/`Metadata`, fuzzy → `Spelling`, semantic → `Visual` (+ `Matched` for the
colour/garment hybrid). A hit can carry several sources; fusion keeps all evidence.

Tests: `HybridRankerTest` (source order, coverage, ties, semantic merge),
`HybridSearchTest` (`aadhaar` → single-a filename and OCR, exact first, Documents scope,
no broad `harprertaadhar` false positive, path below name, collection-name and document-label
sources), `TextHintsTest` (scan OCR admission, camera/chat rejection). `:core:data`, `:feature:search`, `:feature:viewer` and `:app` pass. The
`:core:ml-scheduler` failures once called "pre-existing timing" were a real load-admission deadlock,
fixed on 15 November (next section); the later 13 November acceleration run recorded that suite green
(70/0), and the 16 November merge reconciled the remaining fixtures.

## 15 November 2026 — residency is not encode time (semantic search never worked)

Device evidence (Pixel 9, debug): every text query ended `hits=0 unavailable=RuntimeBusy ms≈2503`,
and coverage stayed at 1,051 of 23,509. Not one query was ever embedded.

**Root cause.** `Governor.admitsLoad` admitted a model load only when a bulk window was open (or the
app was hidden). Search on a foreground phone opens no bulk window, so neither the `SearchLikely`
warm nor the query's own `acquire` could climb the encoder from `OnDisk` to `Hot`. The hint's C1 load
quantum sat unadmitted, and the query sat there too until `SearchEngine`'s 2.5 s deadline cancelled
it — which is why the state was always `RuntimeBusy` and the next keystroke restarted the same dead
load. The same gate was the real cause of four `ConductorSimulationTest` failures reported as
"timing": `interactiveStartsWithinOneBulkQuantum`, `identicalTasksCoalesceAndInheritTheUrgentClass`,
`newerJobWithSameKeySupersedesOlder` and `searchLikelyHintWarmsTheTextEncoder` all waited forever or
observed `OnDisk` for exactly this reason.

**Fix — loading is infrastructure, encoding is not.**

1. `Governor.admitsLoad(lane, cls, hinted)` admits an interactive (C0), visible (C1) or hinted load
   outside a bulk window, subject to the existing thermal and lane-ban limits. Bulk loads still wait
   for a window, so background work cannot pull models in at will.
2. `MlGateway.textEncoderState()` (`Ready`/`Preparing`/`Missing`) reads the published residency of
   `embedder.semantic`; `MlRuntime` publishes a level change as soon as a Load quantum commits.
   `SearchEngine.semanticHits` gates on it **before** the 2.5 s deadline, so the deadline covers the
   text encode and the ANN query only.
3. A cold encoder starts the query's own encode on the application scope (no supersession key), so
   neither the deadline nor the next keystroke can cancel the load. The query waits up to 1.8 s for a
   running warm, then reports `SearchUnavailable.Preparing`; the detached encode finishes and the
   next query uses it. A build with anticipation hints switched off converges through the same path.
4. `CoreMlGateway` keeps the `SearchLikely` lease for 30 s and renews it on repeated focus instead of
   letting a 3 s fire-and-forget hint cancel a cold load halfway.
   `SearchController.onSearchFocus()` calls `prewarm()` from the query field's focus state as well as
   on screen entry.
5. `SearchEngine` keeps an LRU of 64 normalized query vectors, so a repeated query (or a
   colour/garment attribute) never crosses the binder twice.
6. `SearchUnavailable.Preparing` is not an error: `SearchStatus` shows an indeterminate working ring
   and "Preparing visual search", and the not-ready panel uses the same calm title instead of "no
   results". No reformulation is queued while the encoder loads.

Behaviour preserved: lexical results stream first; semantic-only hits still append; a genuine
supersession and the 2.5 s encode deadline report `RuntimeBusy`. Runtime restart reports
`Restarting`; thermal/power refusal reports `Throttled`; an actual `MlResult.Failed` reports
`RuntimeError` (the merged runtime's honest failure reason) and logs its error code without query
content. A detached warm that throws reports `RuntimeFailure`. The scheduler logs the exception at
its source. These states have separate calm copy; an internal failure never masquerades as busy.
A detached cold encode returns its failure to the waiting query as soon as it completes. It cannot
leave the caller polling `Preparing` after the load has already failed. The next query retries the
warm rather than caching failure. No spinner outlives the final phase.

Tests: `SemanticPreparationTest` (a cold load reports `Preparing`, the load completes after the query
returned, the second query fits the deadline; a throttled runtime surfaces `Throttled` under 1 s

**Follow-up (15 November, `query-warm`): the load lock was the remaining latch, and `RuntimeBusy`
was dishonest.**

1. `MlRuntime.ScopeImpl.acquire` held the per-model load lock while it waited for Conductor
   admission. With no bulk window open on a visible phone (and the thermal gate refusing C3 at
   `headroom > 0.85`), a bulk `embed.image` climb parked inside that lock forever, so the C0 load a
   query needs could never start. Device evidence (Pixel 9, thermal status 1, charging, forecast
   0.855–0.976): `no open line at all`, the encoder stuck at `Mapped`, `wait=Thermal` in the status
   line, and `embedText` returning a generic busy reason. The thermal reading was *not* stale — it
   was sampled every second — the bulk climb simply could not be admitted.
2. Fix: bulk climbs park on the governor's own `loadRefusal` before taking the lock; `NoRoom` waits
   outside the lock; a text query targets `Prepared` (engine open) rather than `Hot` (warm-up paid),
   so a tight budget cannot turn a working encoder into permanent `Preparing`; a bulk load that loses
   its window mid-climb is bounded to 1.5 s and retries. Frame-overrun lane bans now expire after
   10 s instead of requiring a scroll cycle that a user who stops touching the screen never provides.
3. `TextEncoderState.Ready` means "this query can encode now" (level ≥ `Prepared`), not "warm-up
   paid".
4. Honesty: `:ml` logs the real failure (`task failed <task>: <class>: <message>`) and sends the class
   and message over the binder; `CoreMlGateway.embedText` maps `MlResult.Failed` to
   `SearchUnavailable.RuntimeError` and logs the code/message. `Restarting`, `Throttled` and
   `Superseded`/`RuntimeBusy` stay distinct contention reasons (the merged gateway preserves the more
   precise `Restarting`/`Throttled` split), and a detached warm that throws reports `RuntimeFailure`.
   `SearchStatus` says "Visual search hit a problem. Showing exact matches now", and no reformulation
   is queued while any unavailable reason is set.

Device proof after the fix: `load start model=embedder.semantic OnDisk->Mapped class=C0`,
`load committed ... level=Prepared class=C0`, `EmbeddingGemma.open text=Cpu vision=Cpu`, then
`semantic hits=8 unavailable=null ms=231`, and a probe with `scan=600`, `ui=8`,
`uihit=965,0.92439806`.

Tests: `SemanticPreparationTest` (a cold load reports `Preparing`, the load completes after the query
returned, the second query fits the deadline; a throttled runtime surfaces `Throttled` under 1 s
with lexical hits intact; repeats encode once), `ConductorSimulationTest`
`searchLikelyHintWarmsTheTextEncoder` (foreground, no bulk window: the hint reaches `Hot` and a
following `EmbedText` pays no second load), `CoreMlGatewayUnderstandingTest` (one lease + renew,
residency → state, consent off, restarting), `CoverageLineTest` (Preparing is the calm line).
`:core:data`, `:feature:search`, `:core:ml`, `:core:ml-scheduler` and `:app:compileDebugKotlin` are
green on the integration branch.

Not verifiable on this host: the real cold-load timing on a Pixel 9 and whether the focus warm lands
before the first keystroke in practice. The device log to check is the search probe plus
`EmbeddingGemma.open`; the expected sequence is `Preparing` at most once, then a semantic `hits>0`.

Automatic query reformulations run only after a successful semantic phase with no hits. Preparing,
failed, throttled, restarting or missing encoders cannot assess a new wording; these states do not
queue additional embedding requests. `SearchControllerTest` covers the real result-stream path.

The preparation gate bypasses detached startup only for an explicitly `Ready` encoder. A
`Missing` snapshot may mean the ML service has not connected or published residency yet; letting
it bypass preparation would put service startup and a cold load back inside the encode deadline.
Actual absent packs/restarts still surface their completed unavailable result immediately.
`SemanticPreparationTest.disconnectedStartupLoadIsDetachedBeforeTheEncodeDeadline` pins this race.

Cold query completion now refines the current stream automatically. `SearchEngine.semanticUpdates`
emits `Preparing` while the detached encode runs; `CatalogSearchRepository` publishes that as
`Refined`, preserving lexical hits and the active search state. It awaits the existing preparation
once (at most 60 seconds), then publishes `Final` semantic hits or the actual failure. Cancellation
stops this subscription without cancelling the application-scoped load. Failures never trigger an
automatic retry loop. The ordinary encode/ANN phase still has its separate 2.5-second deadline.

`MlGateway.semanticSearchEnabled()` gates every semantic path, including cached text and stored
example-image vectors, before ranking. Revoking understanding cannot keep serving an old cached
vector. Query cache keys normalize case, diacritics and repeated whitespace, so a retyped or
re-cased query never re-encodes; the model still receives the planner's original text.

## 15 November 2026 - one pinned vector space, and honest "rebuilding"

> Runtime shape and invariants are owned by
> [`05-design.md`](../research/embedding-acceleration/05-design.md); this section records the
> search-facing behaviour and its evidence.

Semantic ranking can now be withheld on purpose. The corpus has a persisted identity
(`producer|backend|model|prep|dims`) in `<noBackupFilesDir>/space/space.txt`; while it is
`Rebuilding` (a migration into the GPU space is draining) or `Paused` (the accelerator went away),
**no semantic phase runs at all** - exact text, OCR, file-name and metadata results are complete and
still shown. Two spaces are never ranked together, in either direction: the query vector must belong
to the active space, and the mmap index header must match it.

What the user sees:

- `SearchUnavailable.Rebuilding` -> the status slot says "Rebuilding the visual index. Dates, places
  and text work now" with the calm working ring (not the alert mark), and the not-ready panel repeats
  it instead of claiming there is no such photo. `Preparing` (cold encoder) and `RuntimeBusy`
  (genuine contention) keep their existing copy and precedence.
- Nothing else changed: lexical results are still first, semantic hits still append below the
  existing list, and a superseded or timed-out query still leaves the exact list untouched.

Internals worth knowing when touching this path:

- Query-vector caches (the runtime's and `SearchEngine`'s 64-entry LRU) are keyed by the space
  marker and cleared when it changes, so a CPU-space vector can never be reused against a GPU corpus.
- `media_vectors` now has one row per `(media_id, model)` (schema v8, migration 7 -> 8). The adopted
  CPU space keeps the legacy store id, so the ~1,051 existing vectors stay searchable until the GPU
  space is published; after publication they remain on disk, tagged, as rollback insurance. Dropping
  them is the explicit `FlatVectorIndex.deleteInactive()`, never a side effect.
- `CoreMlGateway.semanticSpace()` reads that record (1 s cache, fail-closed to `Rebuilding` on a
  corrupt file) and `semanticSpaceUpdates()` lets `MlResultsBridge` activate a completed migration.

Tests (same commit): `VectorSpaceTest`, `SpaceGateTest`, `SpaceGateRollbackTest`,
`MigrationProgressTest`, `SpaceJournalFileTest`, `VectorSpaceStoreTest`, `LedgerReseedTest`
(`:core:ml-scheduler`), `EmbeddingRoleSwitchTest`, `VectorIndexSpaceTest`,
`SpacePausedOnAcceleratorLossTest`, `SpaceVersionTokenTest` (`:core:ml`), `VectorSpaceTaggingTest`,
`CatalogVectorMigrationTest`, `SpaceRollbackTest`, `SpaceJournalFailClosedTest` (`:core:data`).
Merged into `main` on 16 November. Device verification of query preemption exists; a full-corpus drain
and the recall gate are still pending.

## 16 November 2026 - a query preempts indexing, and every search terminates

> Pipeline, invariants and the engine rules are owned by
> [`05-design.md`](../research/embedding-acceleration/05-design.md); this section is the search
> surface's record of the same change.

Two defects, one root cause each. Both were fixed on `gpu-index` and merged into `main`; the
preemption half is device-verified on build `2026-11-16 00:09:20`.

### 1. A query during a drain was treated as "semantic unavailable"

The index role held the single engine and the query role built a *different* one (`vision=Cpu`), so
the first query of every search paid a measured 4.9 s close+reopen (plus another to resume
indexing) and missed the 2.5 s semantic deadline. The corpus was never the problem.

Shipped invariants:

- **One engine, one shape.** `BackendPlan.pinnedTo(role)` is now the identity: both roles resolve to
  the same shape, so a text query encodes on the corpus producer's engine. A genuine shape change
  (a CPU corpus whose query must be produced on CPU, or a debug override) still reopens, never with
  two engines alive.
- **One fair invoke mutex** (`EmbeddingPriority`). A query announces itself, then takes a fair
  `ReentrantLock` with a hard wait of `EmbeddingGemmaSlot.QUERY_ENGINE_WAIT_MILLIS` (1.5 s); past
  that it answers with what is already embedded (`UnavailableReason.Throttled` -> `RuntimeBusy`).
- **The yield point is the item boundary** (`QueryYield`, polled by `EmbedImageExecutor` before each
  item's decode/invoke, and before a batch starts). An item already invoked is persisted and kept; an
  item never started is never appended, and the runtime releases it (`commit` releases every claimed
  item without an outcome) so the ledger re-claims it later. A native invoke is never cancelled.
- **Bounded yielding:** the bulk side waits for a query at most `QueryYield.yieldNanos` (8 s), so a
  burst of queries can delay a batch but never stop the drain. Repeated queries are the risk case and
  the flag is cleared in a `finally`, so it cannot latch.
- **The `synchronized(model)` wrappers around embedding calls are gone**: they queued a query behind
  an in-flight invoke on an unfair JVM monitor, which is what made the wait unbounded in practice.
- Residency warm-up runs on the bulk side of the mutex, so a query winning the engine for 200 ms can
  never turn a healthy `stepUp` into a "not prepared" checkpoint.

Device evidence (Pixel 9, drain active, 2,047 rows):

```
LumaIndex: EmbeddingGemma.query preempted indexing: waitedMs=735 encodeMs=239 totalMs=974
           shape=text=gpu,vision=gpu role=Query openedNow=false
LumaSearch: semantic q="kissing" hits=44 unavailable=null ms=290
LumaSearch: ui query done q="kissing" hits=44 phase=Final mode=Results unavailable=null ms=345
```

### 2. The spinner had no terminal state

`SearchController.run` was `running = true; collect {...}; running = false` with no bound and no
`finally`, and the `queries.collectLatest { run(it) }` coroutine had no handler: one exception inside
`repository.search` (a runtime restart mid-query is enough) killed the collector for the rest of the
session and left `running = true` and `phase = null` forever. Separately, a cold encoder left
`unavailable = Preparing` on screen until the *next* keystroke, and the coverage slot drew an
**indeterminate** ring for it - a spinner with no end.

Shipped invariants:

- **Every query reaches a terminal state** within `TOTAL_BOUND_MS` (4.5 s): results, a calm
  not-ready/no-results panel, or `SearchUnavailable.TimedOut` ("Search took too long"). The bound is
  applied with `withTimeoutOrNull` around the whole flow; `finishQuietly` sets `phase = Final` and
  keeps whatever arrived (lexical hits stay on screen).
- **Per-phase bounds:** coverage 1.2 s (it is cosmetic: the footer and the sheet), lexical/metadata
  2 s, semantic 2.5 s (existing deadline). A coarse timeout is reported as `TimedOut`, never as "no
  such photo".
- **The collector is supervised:** it catches a failing query, lands a terminal state, and
  re-subscribes after 250 ms. A query can no longer disable search for the session.
- **A superseded request just stops.** `collectLatest` cancels the previous `run`; the cancellation
  path rethrows without touching the visible state, because the new query already owns it. Nothing
  is marked terminal for a query that was replaced.
- **Transients expire.** `unavailableNow` drops a stale `Preparing` as soon as the encoder reports
  ready, and `observeEncoderReady()` triggers one retry of the same query (edge-triggered, once per
  query), so the user gets the visual results without retyping. (This half is unit-tested; the
  installed build predates it.)
- **The coverage ring is always determinate** (`progress = visualIndexed / total`). It reads as
  progress and cannot animate without an end.
- **The footer is the corpus, quietly:** with results on screen the line reads
  "Searched 1,885 of 23,550 - indexing continues"; idle it reads "1,918 of 23,550 photos searchable".
  `RuntimeBusy` no longer produces "Visual search is busy. Showing exact matches now" - that string is
  gone.

### Deliberately not done

- `detect.obj` timing / the 31 s item: defect D1, another agent.
- Ranker relevance (dark non-garment images passing the colour+garment band), OCR/attribute weights.
- Storage width, document token budgets, `EmbeddingPrep` budgets.
- A drain-throughput pass (~32 photos/min with batch=8 and 1.0 s invokes; the gap is claim/load
  churn, not the invoke).

Tests: `QueryPreemptionTest`, `PreemptedBatchTest` (`:core:ml`), plus updated
`EmbeddingRoleSwitchTest`, `EmbeddingConfigTest`, `EmbeddingConfigOverrideTest`.

## 18 November 2026 - the drain starved behind the face climb (two days, ~100 items)

Device evidence (Pixel 9, build `a9707c1`, windows healthy): `luma-index-charging` opened 9-minute
windows day and night and each closed `decision=continue reason=window-limit remaining=63473`, yet
the ledger moved ~100 rows in two days and the vector count went **down two**. Inside a window:

```
LumaIndex: load start model=embedder.face Mapped->Prepared class=C3 hinted=false   ← every ~1.5 s
LumaIndex: perf bulk node=detect.face items=20 perMin=29 batch=16                  ← detection fine
LumaIndex: perf cpu-stages stage=bulk.embed.image.claim n=1 p50=586               ← one claim, no invoke
LumaIndex: acquire no-room model=detector.face needMb=1 budgetMb=614 target=Hot -> waiting
(then four minutes of thermal samples and nothing else)
```

**Root cause 1 - an eviction war the budget could never admit.** The measured residency budget was
614 MB; `embedder.semantic` accounts 525-612 MB at `Prepared`/above and `embedder.face` 360 MB. They
cannot coexist, so every `face.embed` climb evicted the semantic engine the moment `embed.image`
released its per-batch lease, and every `embed.image` climb evicted the face model back. Both slots
load on `Lane.CpuBig`, so each climb also queued behind the other's multi-second engine open.

**Root cause 2 - the spin and the silent freeze.** A bulk load that the governor admits but the
Conductor cannot grant (its lane is busy) times out after `BULK_LOAD_ADMISSION_MILLIS` (1.5 s),
re-checks the governor - which says "admitted" - and re-enters immediately: the `load start` spin,
from every waiting stream. Worse, `ScopeImpl.acquire` kept the model **pin** while parked on
`NoRoom` (`residency.changed.first { … }`), and `lowestVictim` skips pinned models, so once every
loop parked, no eviction was possible anywhere and the whole residency system froze silently - only
the 1 Hz budget bump woke it, and each retry hit the same `NoRoom` without logging.

**Fix (on `wave/2026-11-16`).**

1. **Drain priority is explicit.** `ModelDescriptor.priority` (default 0; `embedder.semantic` is 1).
   A *bulk* climb may not evict - or, in single-heavy mode, step down - a higher-priority model that
   is pinned or has queued bulk work (`setBulkInterest`, fed by the claim counts). It parks with
   `NoRoom(reason=drain-priority(embedder.semantic))` instead. Interactive (C0/C1) climbs ignore the
   rule: a user-visible load always wins. When the embed drain finishes (no queued rows, no pin),
   the protection lifts and the other models may take the memory.
2. **A parked climb holds no pin.** `acquire` drops the pin while waiting on a reservation and
   re-pins on every retry, so a sleeping climber can never make every eviction impossible.
3. **A load that cannot be admitted parks once, logged, and caps its retries.** An admission timeout
   backs off `BULK_LOAD_RETRY_MILLIS` (2 s) with a `load deferred … (admission timeout: lane busy)`
   line; after `BULK_LOAD_DEFER_LIMIT` (8) consecutive deferrals the batch is released
   (`load parked … -> release batch`) and the loop stays off the claim queue for
   `LOAD_PARK_BACKOFF_MILLIS` (60 s) via `CheckpointRequested(backoffMillis)`. The spin and the
   freeze are both structurally gone.
4. The `NoRoom` park line now carries the reason (`reason=drain-priority(…)` / `pinned(…)` /
   `no-victim`), so "no room" always says *why*. In single-heavy mode the pin case is also
   priority-ordered: a climb that outranks the pinned holder asks it to checkpoint at its next item
   (the holder's batch ends in seconds) and waits — a *transient* `pinned(…)` wait never burns the
   park budget — while a climb outranked by the holder parks. This is what keeps the drain's engine
   from queueing behind a lower-priority model's long batch (detect.obj runs 8-30 s batches and
   re-pins immediately, which held the one heavy slot for whole windows).

5. **The drain climbs to `Prepared`, not `Hot`.** `EmbedImageExecutor` acquired the semantic slot
   with the default target `Hot` (warm-up paid); under the collapsed budget the last 87 MB step was
   `no-victim`, and the drain parked with the engine *open*. Acquire now targets `Prepared` (the
   same lesson the 16 November query fix learned); the first invoke pays the setup the warm-up
   would have paid.

Tests: `ResidencyManagerTest.bulkClimbParksBehindTheDrainEngineWhileBulkWorkIsQueued`,
`singleHeavyParksALowerPriorityClimbBehindTheDrainEngine`,
`singleHeavyPinnedVictimYieldsToTheHigherPriorityClimb`, `interactiveClimbsIgnoreDrainPriority`
(`:core:ml-scheduler`).

The 48 "running" ledger rows are the stuck claims of this stall: `claim` re-claims lease-expired
running rows (`expiredLeasesAreReclaimed`), so they recovered as soon as the loops stopped parking.
The launch-reset re-embed damage (every completed row re-embedding an already-vectorised photo) is
recovered by the existing `app.luma.debug.CERTIFY_VECTORS` broadcast, not by this change.

**19 November 2026 — the measured consequence, and the owner's time-share.** With a ~20k-row
`embed.image` drain behind thermal gates, this policy left `face.embed` parked for ~22 h: ArcFace
can never climb while the semantic engine holds the 614 MB budget. The owner chose time-share —
faces get scheduled lane time while the drain runs. The lane-share floor and its contract live in
[ml.md](ml.md) §4 ("The face-lane share"); implemented on `fix/face-timeshare`.


## 21 November 2026 - people in search, a face scope, and region search

Search now uses the on-device People groups it already had:

- **People strip.** A query that names a person, or whose delivered hits carry face evidence, gets a quiet full-span strip above the results. Each cell is the person's real cover media (through `PreviewLookup` and the shared thumbnail pipeline), the user's name, and the catalog's photo count. A missing cover shows design-system initials or the person glyph; no face is generated or borrowed. Tapping opens the existing `PersonRoute` from all three `:app` Search entries.
- **Person-aware composition.** An exact name still uses `SearchEngine.plan`'s filter-only path. A longer phrase runs the primary query plus at most two companion `SearchQuery(text = remainder, scope.people = {person})` streams in the same 4.5 s bound. `PeopleInSearch.overlayPerson` keeps primary order, appends new person photos and adds `SearchEvidence.Person`; each extra hit maps to its companion query so the viewer pages the list the user saw.
- **Hide people.** The ScopeRow chip is shown only when delivered hits really carry face evidence. It filters the already-delivered list: person-only hits leave, mixed hits keep their visual/text evidence and lose the person line. The choice is stored per `SearchQuery` in controller state (not Settings). If every face-only result was hidden, `SearchMode.PeopleHidden` says so and offers **Show people**; it never says "no photos".
- **Region search.** The image-query chip opens `RegionSheet`. The photo is fitted once and never zooms or re-measures while editing. Drag on empty space draws a region; `RegionMath.fit` pads the bounding shape, enforces an 8% minimum and snaps to the image. Drag inside moves; corners and edges resize; Clear and Whole photo are buttons. Release settles the band once on `LumaSprings.glide`, skipped under reduced motion. Apply feeds the existing `ImageQuery(mediaId, NormBox)` path; `SearchEngine`/`CoreMlGateway` image encoding was not changed.
- **States.** Loading, unavailable reference, no region, selected region, hidden people and empty results are explicit; the region editor's stage carries a content description and selected/empty state for screen readers.

Tests: `PeopleInSearchTest`, `RegionMathTest`, and the new `SearchControllerTest` cases (`:feature:search:testDebugUnitTest`: 94 tests, 0 failures). Device walk, screenshots and a real-library performance measurement remain for the main agent.

Explore observation follows the screen's STARTED lifecycle. Stopping cancels all four observation
children and pending preview lookup, while preserving loaded rows and resolved references in its
retained ViewModel. Resuming reconciles live results; user-initiated writes keep their own scope.

**Viewer hand-off (25 November 2026).** `ResultsGrid` registers a `LazyPhotoGridTarget` with the
`LocalPhotoGridTarget` holder for its search entry. Opening a result flies from its tile to fit;
`indexOf` accounts for the people strip when it is shown, and reads the current (possibly refined)
hit list at call time, so a settle follows the right row even after a rerank.

**Person matching is indexed (25 November 2026).** `PeopleInSearch.NameIndex` normalizes each
person's name once when the people directory changes. `SearchController.refreshPeople` and person
query preparation reuse it, so typing a query no longer re-runs `Normalizer` and two regexes over
every named person while face indexing is also updating counts.
