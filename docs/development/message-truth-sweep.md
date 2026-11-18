# Message-truth sweep (18 November 2026)

Every user-facing count or status message that claims state, with its exact data path and a
verdict. Written for the owner's report ("deleted all People data; the coverage popup still said
3,612 of N photos checked") and extended to every surface that names a number. Evidence labels
follow the quality standard: MEASURED / DOCUMENTED / INFERRED / UNMEASURED.

Verdicts: **TRUE** (grounded in a live query), **STALE-PRONE** (can outlive the data it describes),
**FIXED** (this pass), **ROUTED** (needs another lane's contract; recorded, not half-fixed).

## The reported bug

See [features/search.md §9](../features/search.md). Data path, DOCUMENTED from code:
`SearchSheets.CoverageCard.countLabel` renders the count line for every row state →
`CoverageRow.indexed` → `SearchSpaceCoverage(Faces).indexed` →
`CatalogSearchRepository.buildCoverage` mapped it from `runtime.coverage(Faces).done` →
`RoomWorkLedger.coverage` (`COUNT` of ledger rows in done states — never decremented by a purge).
The owner's delete action (`CatalogPeopleRepository.setConsent(Declined, purge = true)`) empties
`faces`/`face_clusters`/`persons`/`face_constraints` and leaves the ledger claiming 3,612 photos.
Fixed by counting live face rows (`SearchDao.observeFacePhotoCount`) and renaming the measure to
the evidence ("Faces found in N of M photos"). Reproduced end-to-end — gate counts below are
MEASURED on this host.

## The sweep

| # | Surface | Copy | Code → data source | Verdict |
|---|---|---|---|---|
| 1a | Coverage sheet, People count line | "Faces found in %1$s of %2$s photos" | `SearchSheets` → `coverageRow` → `SearchSpaceCoverage(Faces).indexed` → `SearchDao.observeFacePhotoCount` (live `faces` rows over visible media) | **FIXED** (was ledger `done`, STALE-PRONE: the reported bug) |
| 1b | Coverage sheet, Text count line | "Text found in %1$s of %2$s photos" | same path → `observeTextCount` (live `media_text`, current revision) | **FIXED** (number was already live; "checked" copy overclaimed scanning — same lie, weaker) |
| 1c | Coverage sheet, People resolved copy | "The rest have no faces" / zero-evidence: "No face data on this phone" | `CoverageCopy.ResolvedNone` when `indexed == 0` | **FIXED** ("the rest have no faces" claimed per-photo knowledge after a purge) |
| 1d | Coverage sheet, complete/partial copy | "Faces/Text found in every photo", "…found so far" | `Coverage.kt` copy states | **FIXED** (was "checked", the same overclaim) |
| 1e | Coverage sheet, Visual row | "%1$s of %2$s photos searchable" | `observeActiveImageVectorCount` (active-space catalog vectors) | **TRUE** |
| 1f | Line under the search field | "N of M photos searchable" / "Searched N of M" | `CoverageLine.of` — Visual only | **TRUE** (never reads Faces/Text; asserted in `StateLogicTest`) |
| 1g | Results-grid footer | "Strongest matches among N of M photos searchable" | `ResultsEnd` ← Visual coverage | **TRUE** |
| 1h | Unused string `search_coverage_indexed` ("Indexed photos") | — | never referenced | **FIXED** (deleted; dead copy is how generic claims come back) |
| 2a | People stage line | "Finding faces · N of M photos" | `PeopleStages.peopleStage` ← `StatusPeopleIndexing` ← `IndexingStatus.spaces(Faces).done` ← ledger | **TRUE while a pass runs; STALE-PRONE only in the purge-then-re-consent sequence. ROUTED to the People lane** (below) |
| 2b | People stage found/learned | "N faces found · M learned" | `observeFaceLearning` (live `faces` table) | **TRUE** |
| 2c | People group photo counts | "%s photos" | `persons.photo_count`, maintained by catalog triggers | **TRUE** (People lifecycle pass) |
| 2d | "Rebuilding-people status line" | — | **No such copy exists on People yet**; the only "Rebuilding" string is the Visual-index one (`search_coverage_rebuilding`, honest). The regroup lane will add one; it must be evidence-based like everything above | N/A — noted for that lane |
| 2e | Delete dialog | "This deletes face groups, names and corrections on this phone. Your photos aren't touched." | matches `setConsent(Declined, purge=true)` (constraints = corrections, all purged) | **TRUE** |
| 3a | Settings → AI readiness count | "N of M photos searchable" / "Nothing searchable yet" / "Every photo is searchable" | `AppSettingsFacts` passes `coverage.visualIndexed` → `toFacts` | **TRUE** (same number Search shows; asserted in `SettingsAiTruthTest`, `AppSettingsFactsTest`) |
| 3b | Settings → AI people row | "On · N people" / "Off" | live `observePeople` | **TRUE** |
| 3c | Settings → delete-faces row | "Removes face groups and names for N people. Photos stay." | live people list | **TRUE** |
| 3d | Settings → AI waits ("waits for a charger", battery floor, storage) | `progressClause` | runtime wait reason + battery/storage facts | **STALE-PRONE without connectivity**: a disconnected runtime can still name a wait — **W7, ROUTED** (recorded contract change, `RuntimeConnected` on the shared status) |
| 3e | Settings → storage facts | "X available on this device · Y total" | measured device storage, re-measured on resume | **TRUE** (host cannot verify device numbers — UNMEASURED on device by design) |
| 4 | Background-indexing notification counts | searchable/total (or no numbers) | `IndexProgressRelay` → `IndexProgressFeed` → `runtimeNotice`: app-process catalog vectors; omits numbers when the feed is empty | **TRUE**. `processing` is modelled but never published (W6): the copy omits it rather than substituting the ledger — do not fake. Scheduling semantics owned by the drain lane; only the numbers' honesty audited |
| 5 | Onboarding status line | "Understanding N of M photos" | `progressOf` ← `IndexingStatus.spaces(Visual).done` = catalog searchable | **TRUE** ("understood" wording stays reserved to Visual, per the 11 November copy split) |
| 6a | Explore People space | "N people" card, hidden at zero | `CatalogExploreRepository.availability()` — live `persons` count; purge removes the card | **TRUE** (People lifecycle pass) |
| 6b | Explore Documents/Things/Places counts | "N photos" | live catalog counts, current revision | **TRUE** |
| 6c | People empty state | "No one appears often enough yet" | shown when no person has photo_count > 0 | **INFERRED TRUE** — faces may exist ungrouped, and the copy says exactly that ("A group forms when…"); device walk pending |
| 6d | Viewer details People panel | "People appear once Gallery scans this photo. N of M photos scanned for people." | `DetailsCopy.peoplePanel` ← `PeopleFacts.NotIndexed` ← `IndexingStatus.spaces(Faces).done` ← ledger | **STALE-PRONE in the purge-then-re-consent sequence; TRUE in the owner's exact sequence** (consent off → panel reads "Face grouping is off"). **ROUTED: W5's durable per-photo checked marker** |

## Routed items, with the exact seam

1. **`MlIndexing.build` Faces `SpaceCoverage.done` reads the ledger** (`core/data/…/indexing/MlIndexing.kt:128`).
   Two consumers give it different meanings and only one is wrong to change today:
   `StatusPeopleIndexing` → `PeopleStages.Scanning` uses it as *pass progress* (a ledger count is
   correct there while a pass runs, and consent-off removes the row so the owner's sequence shows
   nothing); `RepositoryViewerDetailsSource` → `DetailsMapper.peopleFacts` uses it as *knowledge*
   ("scanned", and `NoneFound` = "No people found" when `done >= total`). Switching the shared field
   to catalog face rows would freeze the People stage line below total forever — a contract change
   across `PeopleStages.kt`/`PeopleRoot.kt`, files the People regroup lane is editing uncommitted
   right now. The honest terminal fix is W5's recorded separate task: a durable per-photo
   face-analysis marker; with it, the Viewer can say "this photo was checked" truthfully after any
   purge. Not half-fixed here.
2. **The purge does not clear the face node's ledger rows** (`CatalogPeopleRepository.setConsent`
   purges four catalog tables; `RoomWorkLedger` untouched). Consequence: after purge + re-consent
   the runtime believes the face pass is already complete, so no re-detection ever runs — the
   coverage row honestly reads zero forever. That re-arm behavior belongs to the People/regroup
   lane (its versioned rebuild must reseed the ledger); the messaging side now tells the truth
   about it either way.
3. **W6** (`processing` never published) and **W7** (runtime connectivity on the shared status)
   remain as recorded in [open-work](open-work.md); no change here — the copy omits rather than
   fakes, which is the required behavior until each contract lands.
4. **The indexing notification's scheduling semantics** are the drain lane's; the audit found its
   numbers honest (app-process catalog vectors, omitted when unknown).

## Ownership and conflicts

Files touched here that overlap the People regroup lane's uncommitted set: **none** — the fix
deliberately lives in `SearchDao.kt` (not `PeopleDao.kt`), `CatalogSearchRepository.kt`,
`Coverage.kt`, `SearchSheets.kt` and the search `strings.xml`. `PeopleStages.kt`, `PeopleRoot.kt`,
`CatalogPeopleRepository.kt`, `PeopleDao.kt` and people `strings.xml` were **read, not edited**.
The one shared file this pass edits that the regroup lane may also touch is
`docs/development/open-work.md` (W5 row updated).

## Gates (MEASURED, host, one Gradle invocation at a time)

| Gate | Result |
|---|---|
| `:feature:search:testDebugUnitTest` | BUILD SUCCESSFUL — includes the new `ResolvedNone`, live-count-line and measure-name assertions |
| `:core:data:testDebugUnitTest` | BUILD SUCCESSFUL — includes `FaceCoverageTruthTest` (owner's sequence, distinct-photo count, invisible-photo exclusion) |
| `:feature:people:testDebugUnitTest`, `:app:testDebugUnitTest` | combined verification run — see the commit message for counts |
