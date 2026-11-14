# Implementation plan

[← index](../README.md) · [data model](data-model.md) · [open questions](open-questions.md)

Ordered slices. Each slice is shippable alone; later slices must not be required for an earlier one to be useful. Existing seams are named from the current repository, not invented.

## Slice 0 — policy and eligibility (P0)

**Depends on:** nothing. **Touches:** `core/database` (`MediaEntity` already has `accessible`, `hidden`, `date_taken`, `sort_taken`, `date_source`, `day_taken`, `revision`), a new memories policy repository.

| Acceptance | Test |
|---|---|
| A suppressed photo never appears in membership, cover, count, notification or export | enumerate every read path; policy asserted per path |
| Suppression is reversible and never deletes originals | block then unblock; original untouched |
| Date-range suppression composes (overlap) | one photo in two ranges; removing one keeps it hidden |
| Person block removes the subject, not the story | hide a person in a two-person memory |

Do **not** add a second visibility system; extend the existing one.

## Slice 1 — dates and stable story records (P0)

**Depends on:** slice 0. **Touches:** `MediaDateResolver`, timeline SQL/indexes, `CatalogCollectionsRepository` patterns.

| Acceptance | Test |
|---|---|
| Anniversary uses capture-local day, with provenance recorded | imported file with preserved EXIF but new mtime; DST boundary; zone change |
| At most one daily card; deterministic tie-break | two candidates for one day |
| Feb 29 and year boundaries have a documented, tested policy | leap year, empty prior year |
| Sparse library produces a labelled state, not an invented anniversary | 3 photos total |

Story rows are persisted, not recomputed per frame.

## Slice 2 — job and coverage infrastructure (P0)

**Depends on:** slices 0–1. **Touches:** existing indexing/scheduler budget and coverage models.

| Acceptance | Test |
|---|---|
| Cancel/restart yields the same eligible set, no duplicates | kill mid-run |
| Metadata-only memory exists before ML indexing completes | fresh install, index pending |
| Foreground scrolling stays responsive during generation | frame timing on device |
| Not-ready is distinguishable from no-matches | coverage surface |

## Slice 3 — place/event browse (P1)

**Depends on:** slice 2. **Touches:** `CatalogExploreRepository`, search `SearchScope`/`ScopeSql`, `place_name`, offline gazetteer. The current Places card is an explanation sheet, not a grouped browser.

| Acceptance | Test |
|---|---|
| Place list/count/preview actually queries places | no keyword fake |
| No fabricated coordinates; unknown place stays unknown | EXIF stripped |
| A location-free event still works | `LOCATIONLESS_TRIPS` analogue |

## Slice 4 — person chronology (P1)

**Depends on:** slices 0, 2. **Touches:** `CatalogPeopleRepository`, `PeopleRepository`, `PeopleDao`, corrections/constraints.

| Acceptance | Test |
|---|---|
| Merge/split/name/representative corrections persist and change memories | correction then regenerate |
| A person blocked later disappears from every derived output | block after generation |
| No automatic cross-year merge to fill a timeline | lookalike pair |

## Slice 5 — stacks and theme providers (P1)

**Depends on:** slices 0, 2. **Touches:** `CatalogSearchRepository` find-similar/embedding evidence, bounded candidate indexes.

| Acceptance | Test |
|---|---|
| Exact, burst and semantic relations are separate and never transitively merged | duplicate + similar chain |
| Changing cover and unstacking are reversible | undo path |
| No automatic delete | count originals before/after |

## Slice 6 — editable stories and export (P2)

**Depends on:** slices 1, 5. **Touches:** collections/navigation, media viewer/share flows, renderer capability, licensed audio.

| Acceptance | Test |
|---|---|
| Remove/reorder/title/cover persist across restart and regeneration | edit → restart → regenerate |
| Viewer returns to the exact originating photo | deep scroll then back |
| Export is user initiated, cancellable, never mutates originals | cancel mid-render; hash originals |

## Slice 7 — generation and collaboration (P3)

**Depends on:** slice 6. Grounded titles or any external service need explicit product/privacy review, model/licence evidence and performance tests.

| Acceptance | Test |
|---|---|
| No implied upload consent; local-only baseline remains useful | airplane mode |
| Generative failure preserves user edits and factual titles | force failure |

## Cross-slice requirements

| Requirement | Detail |
|---|---|
| Continuity | date, photo, selection and scroll survive round trips |
| Determinism | ranking and grouping are pure functions of a catalog snapshot |
| Revisions | `generation_revision`, `catalog_revision`, `policy_revision`, `model_revision` recorded per story |
| Bounded work | cap SQL pages, candidate heaps, decoded bitmaps and render buffers |
| Honesty | not-ready, empty, suppressed and expired are four distinct states |

## Verification needs

| Need | Why |
|---|---|
| Physical Pixel 9 (Tensor G4), `benchmark` build | ranking/grouping latency, jank, thermal behaviour; debug builds are not evidence |
| 1k / 10k / 100k synthetic libraries | candidate generation and pagination bounds |
| DST + zone-change fixture set | capture-day correctness |
| Two hidden ranges over one photo | refcount semantics |
| Partial media access + revoked URI | policy at read time |
| Lookalike/sibling face set | person precision (separate workstream) |

## What not to claim

- No parity with Google Photos or Snapchat, in features or quality.
- No proprietary formula: none of the ranking weights, cooldowns, thresholds or theme taxonomies were recovered.
- No "AI that understands your life": titles are grounded text from selected media or deterministic labels.
- No claim that a recovered table is the current production path.
