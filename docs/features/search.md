# Search and Explore (`:feature:search`)

## 1. What it does
AI Search ([spec 06](../spec.md), [mock 06](../../design/mocks/06-semantic-search.png)): one focused surface for text and example-image ("find similar") search. Exact, metadata and OCR results come first and semantic results stream in. Scope is editable, evidence shows on long press, filters include "AI-generated", and coverage is honest. The module also hosts the Explore root ([spec 05](../spec.md), [mock 05](../../design/mocks/05-explore.png)): pinned spaces, Edit, and Add a space.

## 2. Entry points
| API | File |
|---|---|
| `SearchRoute`, `SearchQueryRoute(text)`, `DocumentsRoute`, `ThingsRoute`, `FindSimilarRoute(mediaId, l,t,r,b)`, `ExploreRoute` | `SearchNavigation.kt` |
| `SearchScreen(onOpenMedia, entry, onBack, onImageQuery, origin)`, `DocumentsScreen`, `ThingsScreen`, `ExploreScreen(onOpenSpace, dock)` | `SearchNavigation.kt` |
| `SearchViewModel`, `ExploreViewModel`, `ThingsViewModel` | `SearchViewModels.kt` |
| `SearchController`, `SearchEntry`, `SearchMode` (testable state, no Android) | `state/SearchController.kt` |
| `SearchOrigin` (dock circle bounds), `SearchContent` (stateless, for tests) | `ui/SearchContent.kt` |
| `ExploreController`, `ExploreContent` | `explore/` |
| Ports `SearchPeopleDirectory`, `PreviewLookup`; stand-in bindings | `data/SearchPorts.kt`, `data/SearchBindings.kt` |

## 3. How it works
```
field/chips/sheets ─edit─▶ SearchController ─queries: MutableStateFlow<SearchQuery>─┐
                                                                     collectLatest │ (supersedes)
SearchRepository.search(q) ─Coarse → Refined* → Final (≤4 Hz)─▶ run(): ResultMerge ─▶ hits / phase / running
   observeCoverage ─▶ coverage     suggestions(text) ─flatMapLatest─▶ suggestions
Final + empty ─▶ Reformulator.candidates ─▶ parallel searches ─▶ reformulations (+ Closest)
UI: QueryField(text) · ScopeRow(scope, suggestions) · StatusSlot(running | coverage)
    · SearchBody(mode) ─▶ ResultsGrid(hits) | IdlePanel | NoResultsPanel | NotReadyPanel
    · EvidenceSheet · FiltersSheet · CoverageSheet
```
- `SearchMode` is the one coarse value the screen switches on: Idle, Searching, Results, NoResults or NotReady. NotReady means the index is partial or unavailable, so the screen never claims there is no such photo.
- `ResultMerge`: untouched results take the incoming order (one FLIP through `animateItem`). Once touched, shown hits keep their slots, new ones append, and the refined order waits behind "Show refined results".
- `Reformulator` follows the [empty-edge-states.md](../design/empty-edge-states.md) `search_no_results` rules: widen the date or drop a person, drop the least informative term, add one synonym. Back restores the original query (`history`).
- Explore: `ExploreRow.of(spaces)` makes People, Wardrobe and LiveCollection full-width rows and pairs the other spaces. Preview ids resolve to `PreviewRef` once each through `PreviewLookup`.
- Motion ([motion.md](../design/motion.md) §e and §g): `SearchContent` draws the circle-to-field container transform (pill plus glass) behind the content, all in draw. `ThinkingSparkle` dims its petals while running and plays the glint once per landed result. `SearchHairline` steps through the phases on `drift`.

## 4. Decisions & why
| Decision | Why | Rejected |
|---|---|---|
| No debounce: `MutableStateFlow` plus `collectLatest` | Conflation plus cancellation means one query owns delivery, and coarse results show on the first frame they exist | A 150–250ms debounce, which adds latency to every query |
| Old results stay until the new query's first snapshot | Typing never flashes an empty grid | Clearing on every keystroke |
| Scope-only queries (a person chip, Favourites) run | A person chip alone is a valid search; dropping its only scope never submits a blank fallback query | Following `SearchQuery.isEmpty`, which ignores the scope (contract TODO) |
| Cells take primitives and look hits up by id on click | Refinements change score and evidence; cells still skip | Passing `SearchHit` (every refine would recompose every cell) |
| Thumbnail key uses rotation 0 | Shares the All grid's cache entries, so a result is often a memory hit | `orientationDegrees`, which caches a second copy |
| Thinking lives in the coverage slot | Fixed 48dp slot, so the grid never shifts | A separate row or spinner |
| Ports for People and previews | The module builds and runs before `PeopleRepository` is bound | Depending on an unbound interface |
| Per-space coverage from one repository stream | Visual/Text/People each read their own `SearchSpaceCoverage` (counts, queue depth, model presence, consent) instead of one aggregate repeated three times | Three ad-hoc counts in the sheet |
| A skip is never a result | `indexed`/`understood` counts committed results only; scheduling completeness may include intentional skips | Counting `Skipped` as done (the 10 November bug) |
| Explore lives here | contracts.md: "until it gets its own module" | A new module now |
| Object labels are a literal search path beside FTS | `media_objects` is an indexed table; a query whose text equals a label the photo has returns it immediately with `SearchEvidence.Thing`, and semantic hits still append unchanged | A second FTS column, which would mix "dog" with OCR text and could match labels the photo does not have |
| Documents is `SearchScope(hasText = true)`, not a query string | The old `SearchQueryRoute("Documents")` searched for the literal word; the scope joins `media_text` for the current revision and ≥40 characters | A hidden text query or a fake collection |
| Things is a real space | Labels are counted per photo, previewed, and open their photos through a normal object search | A dead card or an "Unavailable" row |
| A changed revision invalidates text and objects in SQL | `media_analysis_revision` deletes both and clears `media_fts.ocr`, so a changed file never answers with its old contents while re-analysis runs | Waiting for the next result page to overwrite |

## 5. Performance contracts
- **Keystroke:** recomposes `QueryField` and, when suggestions change, `ScopeRow`. Never the screen, the grid or cells. Test: `SearchRecompositionTest`.
- **Coverage tick:** recomposes the two coverage leaves (line and open sheet) and the ring's fraction is read in draw. The screen, grid and cells must not recompose. Test: same file.
- **Refined snapshot:** only cells whose id, uri or revision changed recompose. Placement animates through `animateItem` (draw and placement, no relayout of other items).
- **Petals, hairline, glint and morph:** state is read only in draw or `graphicsLayer`. Paths and brushes are cached per size, and the frame loops allocate nothing.
- **Threading:** controller writes run on the main scope. Repositories are main-safe, and the touched merge runs on `cpu` (Default). There is no I/O or decoding in composition.
- **Lazy lists:** keys are media id (grid), chip keys (scope row) or space id (Explore), with constant `contentType`s.

## 6. How to extend
- **A scope chip (for example Place):** add the field to `SearchScope` (core model), a setter in `SearchController`, an `item(key=…)` in `ScopeRow`, a section in `FiltersSheet`, and handling in `SearchController.merge`.
- **An evidence kind:** add the `SearchEvidence` subtype (core model), a branch in `EvidenceRow` (`ui/EvidenceSheet.kt`) and a string.
- **A new literal catalog path:** add a narrow DAO query next to `ObjectDao.hits`, a `SearchEngine` method that builds scope SQL with `ScopeSql.build`, and merge it into the `Coarse` phase in `CatalogSearchRepository.search` so it lands with the other catalog facts.
- **A reformulation rule:** add a `ReformulationKind` and its logic in `Reformulator.candidates`, a label in `reformulationLabel`, then extend `ReformulatorTest`.
- **An Explore space kind:** add it to `ExploreSpaceKind`, then update `kindTitle`, `kindSupporting`, `kindIcon` and the preview branch in `SpaceCard`, `ExploreRow.isFullWidth` if it's wide, and the `onOpenSpace` mapping in `:app`. Collections (and its empty-space setup) maps to `FoldersRoute(FoldersScope.Collections)` pushed above Explore, never to the physical Folders tab.
- **A status line state (Paused, Downloading):** add a `CoverageLine` case, map it in `CoverageStatus`, and add the [first-run.md §9.4](../design/first-run.md) copy.

## 7. Wiring
See [feature/search/WIRING.md](../../feature/search/WIRING.md): routes, the `onOpenSpace` mapping, the origin bounds for the morph, the viewer find-similar hand-off, and the stand-in DI bindings to delete when `:core:data` lands.

## 8. Gotchas & TODOs
- Stand-in bindings (`FakeSearchRepositoryBinding` and others) cause a duplicate-binding error once real ones exist, so delete them in the same change.
- The fake library's URIs (`content://media/…/10000+`) don't exist on a device, so tiles show placeholders until the real repository lands.
- `SearchQuery.isEmpty` ignores the scope. The repository must treat scope-only queries as metadata searches (TODO contract).
- TODO contract: OCR-only reformulation ("Text in photos: …") needs a modality on `SearchQuery`. "Closest" uses the first reformulation's top hits, because the result has no below-floor hits field.
- TODO: the IME composing span is not stripped (`LumaSearchField` takes a `String`). Supersession bounds the cost.
- TODO: Paused, Waiting and Downloading coverage copy needs `IndexingStatusSource`. Today the slot shows Learning, Queued, Done or Unavailable; the sheet distinguishes model missing, waiting, queued, indexing, complete, failed and intentionally resolved.
- TODO: editing sources and folders in Filters needs a sources list. A find-similar source that is inaccessible isn't detected yet. Telemetry `search.reformulate[kind]` is not yet recorded.
- TODO: Explore People previews need `PeopleRepository`, and Documents shows a 2×2 grid rather than the mock's fanned cards.
- Results aren't passed to the viewer as a collection: the viewer pages the whole library.

## 9. Coverage truth (11 November 2026)

`SearchRepository.observeCoverage()` is the single readiness stream for the line under the field,
the Coverage sheet and Settings (through the shared `IndexingStatus`). It combines catalog facts
(visible photos, committed image vectors, text rows) with the runtime's durable `Coverage` per
space and the consent settings the indexer actually obeys. It emits at most once per second.

One vocabulary, never mixed:

| Fact | Source | May be shown as |
|---|---|---|
| **Declared** | model catalog / pin | "needs a download" |
| **Downloaded** | verified `.ok` marker on disk (`ModelPresence.OnDisk`) | "Model on this phone" |
| **Loaded** | residency level above `OnDisk` | internal only; never "indexed" |
| **Indexed** | committed vector/text/face rows (`SearchSpaceCoverage.indexed`) | "N of M searchable" |
| **Useful** | an indexed result the query actually returns | result grid only |

`Skipped` work (a gate resolved it without a result, or the model was absent) is never `indexed`.
`SearchCoverage` still carries the aggregate `total/visualIndexed/textIndexed/facesIndexed` for
compatibility, but the sheet reads `SearchCoverage.space(IndexSpace.Visual/Text/Faces)`:

- **Visual** — committed image vectors; queue depth from the ledger; verified search pack.
- **Text** — committed OCR rows; `supported = false` when no OCR executor exists on this build.
- **People** — committed face results; `consented = false` reads "Face grouping is off", not a
  broken count. The model missing is a separate, later state.

When the pack is verified but no vectors are committed while work is queued, both the line and the
sheet say "Model on this phone · N queued" rather than "0 of N" looking stalled or complete. If the
only remaining rows are skips from when the model was absent, the sheet says "resuming". A previous
pass that skipped work because the model was absent is re-armed by the runtime
(`rearmSkippedWork`), so those photos become searchable without re-enumerating the library.

## 10. Tests
`feature/search/src/test/` (JVM, Robolectric for UI). Run `./gradlew :feature:search:testDebugUnitTest`. Record or verify goldens with `:feature:search:recordRoborazziDebug` and `verifyRoborazziDebug` (written to `src/test/snapshots/search/`).
| Test | Covers |
|---|---|
| `state/StateLogicTest` | `ResultMerge`, `Reformulator`, `CoverageLine` (learning/queued/done/unavailable), per-space `coverageRows`, date presets and labels, petal timing |
| `state/SearchControllerTest` | supersession (≤1 active search), touched freeze, reformulations and Back, NotReady vs NoResults, scope-only, find similar, suggestions, live coverage |
| `explore/ExploreControllerTest` | row pairing, preview resolution, add, move and remove |
| `ui/SearchRecompositionTest` | a coverage tick and a keystroke recompose no screen, grid or cell |
| `ui/SearchScreenshotTest` | idle, scoped results, not ready, no results, model missing, evidence, filters, similar, Explore (plus edit), light and dark |

## Integration update (9 October 2026)

App registers Explore, text-query and find-similar routes and connects root tab 2. Production DI uses core/data Search/Explore repositories, PeopleRepositoryDirectory and CatalogPreviewLookup. Image-query picking and circle-origin transform are still unwired.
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

## 11 November 2026 — device truth

On a Pixel 11 Pro with 13,779 photos the Coverage sheet shows differentiated states (Visual "Model
on this phone · N queued", Text "Not available on this build", People consent/pack state) and
collapses the keyboard when it opens. The first real index run produced 42+ committed vectors, so
the numbers move from 0. Remaining: full index and a real text-query result; live collection
neighbors; per-space ETA.
