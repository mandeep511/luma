# People grouping loading state — 22 November 2026

Owner complaint: a People regroup can run for a long time, but the screen looked blank or stale.
This pass gives the rebuild one calm, truthful state on the People page and on Explore's People
space card. It adds no percentage, countdown, ETA, or invented progress.

Lane: calm utility state, not an editorial moment. Dials stay at the project defaults
**VARIANCE 5 / MOTION 4 / DENSITY 7**.

## Real signals used

| Signal | Source | What it means here |
|---|---|---|
| `FaceLearning.regrouping` | `core/data/.../people/CatalogPeopleRepository.kt:93`, set true at `:135` and false in `finally` at `:288`; combined into `FaceLearning` at `:377` | A stored-vector rebuild is actually running. |
| `FaceLearning.learned` | Same `observeFaceLearning()` flow; catalog aggregate over faces with a vector or a manual tag | The real count of learned faces. Shown only when it is positive; never inferred from groups or photos. |
| `PeopleList.loaded` | `feature/people/.../model/PeopleRootModel.kt:45` (starts as `PeopleList.Loading`) | Whether a list already exists. Existing list → inline lead. No list yet → full state panel. |
| `PeopleStage.Regrouping` | `feature/people/.../model/PeopleStages.kt:42`, returned before every other stage at `:77` | The page-level presentation state; it now carries the learned-face count. |
| `ExplorePeopleGrouping` | New pure mapper over the same `FaceLearning`; fed by `SearchPeopleDirectory.observeFaceLearning()` at `feature/search/.../data/SearchPorts.kt:36` and the real adapter at `:55` | The Explore card follows the same rebuild, with the same real count. |

`PeopleStages.kt:77` remains the single owner of stage priority: `regrouping` outranks detection
and learning, so a rebuild is never described as ordinary scanning.

## Surfaces found

| Surface | File | Before | After |
|---|---|---|---|
| People page, list present | `feature/people/.../ui/PeopleRoot.kt:287` (status row), `:715` (regrouping branch) | A compact glyph line reading only “Rebuilding people groups”; the grid stayed on screen but the state had no support line. | A non-blocking lead above the existing grid: indeterminate bronze ring, “Rebuilding people”, then one real-count body line. The stale grid remains fully usable. |
| People page, no list yet | `PeopleRoot.kt:383` (full-page branch), `:677` (`RegroupingPanel`) | Full-page panel with the old generic body. | Same panel, same placement, with the real learned-face count and the same honest supporting line. |
| People page, no people and a rebuild running | `PeopleRoot.kt:342` (empty-grid branch), `:287` | The empty panel could say “No one appears often enough yet” while a rebuild was in fact running. | The rebuild panel is shown instead, and the status row is suppressed for an empty grid so the message is not repeated. |
| Explore → People space card | `feature/search/.../explore/ExploreContent.kt:244` (caption), `:283` (preview fade), `:310` (caption copy) | Three avatars with no caption, indistinguishable from a settled card. | The last groups stay visible at 68 % opacity, with a caption: “Rebuilding people · 6,976 learned faces”, or “Rebuilding people · showing earlier groups” when no positive count is reported. Tap-to-open is unchanged. |
| Search results → People strip | `feature/search/.../ui/ResultsGrid.kt:172`, `:264` | Shows the last person shortcuts with no rebuild note. | **Unchanged.** This task explicitly forbids touching search; the strip is mapped here as the remaining surface. It does not lie, but it cannot yet say a rebuild is running. |

## State matrix

| Regrouping | `PeopleList.loaded` | Grid has people | People page | Explore People card |
|---|---|---|---|---|
| false | any | any | Existing detection/learning/up-to-date status, unchanged | Normal preview, no caption |
| true | false | — | Full `LumaStatePanel` (`Partial`, `CoverFrames`, lower-start) | Card may not exist yet; no invented card is added |
| true | true | yes | Inline `LumaStatusLine` + supporting line above the grid | Last groups faded; caption says rebuilding |
| true | true | no | Full rebuild panel; no duplicate status row | Card may not exist; no invented card is added |

There is no determinate progress for a rebuild. `PeopleStage.fraction()` intentionally returns
`1f` for `Regrouping`, and the new UI does not call it.

## Exact copy

People page and full panel:

- Title: `Rebuilding people`
- With a real count:
  - one: `Grouping %1$s learned face. This can take a while; photos, names and corrections stay untouched.`
  - other: `Grouping %1$s learned faces. This can take a while; photos, names and corrections stay untouched.`
- Without a positive count:
  `Grouping the faces learned on this phone. This can take a while; photos, names and corrections stay untouched.`

Explore People card:

- With a real count:
  - one: `Rebuilding people · %1$s learned face`
  - other: `Rebuilding people · %1$s learned faces`
- Without a positive count: `Rebuilding people · showing earlier groups`

Strings: `feature/people/src/main/res/values/strings.xml:226-231` and
`feature/search/src/main/res/values/strings.xml:255-259`.

## Deliberate wording choices

- **“Learned faces”, not “faces found”.** The repository regroups vectors; `learned` is the count of
  faces with a vector or a user tag. It is the closest real count already surfaced to this screen.
  The exact `regroupComparableCount` is a DAO-only number and is not invented here.
- **“This can take a while.”** No duration, percentage, or completion estimate is claimed.
- **“Photos, names and corrections stay untouched.”** The rebuild keeps user identities and
  corrections (`PeopleIdentityContinuity` and the constraint snapshot in the repository). It only
  replaces automatic cluster evidence.
- **“Showing earlier groups”** on Explore is literal: the existing preview is the last committed
  directory, faded to mark it as prior state rather than current truth.

## Tests

- `feature/people/src/test/.../model/PeopleStagesTest.kt`: regrouping outranks other stages and
  carries the learned count.
- `feature/people/src/test/.../model/PeopleRegroupingTest.kt`: the two placements, plus omitting
  zero/invalid counts.
- `feature/search/src/test/.../explore/ExplorePeopleGroupingTest.kt`: idle state, real count during
  a rebuild, zero count omitted.

No Gradle invocation was run in this pass, as instructed; verification is by inspection and these
focused unit tests are ready for the single final build.
