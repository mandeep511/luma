# Recaps: weekend, week and month

[← index](../README.md) · [references](../references.md) · related: [on-this-day](on-this-day.md), [resurfacing](resurfacing.md), [annual-recap](annual-recap.md)

**Definition.** A recent-window story — Photos "weekend recap" and "best of month", Snapchat weekend/ weekly/monthly recaps.

## Trigger

| App | Window | Evidence |
|---|---|---|
| Photos | Weekend: start **Friday**, end `start + 2 days` (Sunday) | G7 |
| Photos | Best of month: start day 1, end `start.plusMonths(1).minusDays(1)` | G7 |
| Photos | On-device types 78 / 79 (weekend / best-of-month), 56 for the server best-of-month | G8 |
| Snapchat | `WEEKEND_RECAP_STORY(67)`, `MONTHLY_FEATURED_STORY(2)`, `WEEKLY_FLASHBACK_STORY(32)`, `CAMERA_ROLL_WEEKLY/MONTHLY_FLASHBACK_STORY(38/45)` | S6 |

Photos enforces the window in a constructor and throws if violated:

```
BEST_OF_MONTH: start date is not the first of the month → IllegalStateException
WEEKEND_RECAP: start date is not a Friday → IllegalStateException
```

That is stronger than a comment: an invalid recap candidate cannot be constructed.

## Data

Same day-bucket / membership sources as [on-this-day](on-this-day.md). Photos additionally has `memories_subheader_type`, `subtype`, `relevance_type` and `ranking_value` on the story row (G10) — enough to label a recap without a separate table.

## Mechanics

### Candidates
Photos builds one local candidate per window, then assigns `ranking_value`:

| Candidate type | ranking_value |
|---|---|
| N_YEARS_AGO | 0 |
| WEEKEND_RECAP | 1 |
| BEST_OF_MONTH | 2 |

Ordering (`ranking_value DESC`) therefore prefers best-of-month over weekend over anniversary in the on-device path. This is an on-device candidate preference, not the carousel order.

### Filtering
Eligibility predicate only (G11). A recap is not required to have a minimum number of days — no count gate was found in the constructor.

### Ranking / selection
- Photos: the monthly grid emits **one entry per `YearMonth`**; if several memories map to the same month, a predicate/filter pair (`apfa`) reduces them before merge (G12).
- Snapchat: not recovered.

### Diversity / regeneration
Photos has an explicit `regeneration_state` column and a `RegenerateMemoryOptimisticAction` path plus `RegenMemoryGraph`/`RegenMemoryOA` and `RECAP_MEMORIES_FOR_COLLECTIONS_TAB` (strings). Regeneration is a first-class, optimistic mutation — not a silent recompute.

## UI

- Card title/subtitle come from the story row; Photos has `MemoryTitleCardContainer` and `MemoriesCarouselMixin` first/full load states.
- `BestOfMonthSetupActivity` and `RecapSetupActivity` exist as setup/promo surfaces (G5).
- Snapchat recaps appear as featured stories (`FeaturedStoryView`, `FeaturedStoryCarouselRecyclerView`).

## Privacy

Recaps inherit the standard gate. Because a recap aggregates a whole weekend, one suppressed member must not remove the card — only the member. No "whole card suppressed" rule was recovered.

## References

[G7](../references.md#photos) · [G8](../references.md#photos) · [G10](../references.md#photos) · [G11](../references.md#photos) · [G12](../references.md#photos) · [G5](../references.md#photos) · [S1](../references.md#snapchat) · [S6](../references.md#snapchat) · [S10](../references.md#snapchat)

## Confidence

High for Photos window arithmetic and ranking values (D, from the constructor body). Medium for the "one per month" merge (D body, comparator/predicate internals unknown). Low for Snapchat selection and for any regeneration cadence.

## Luma notes

Copy the invariants, not the constants: define a window type that **validates its own bounds** (weekend = Fri..Sun, month = 1st..last, anniversary = single day) and refuse to build an invalid candidate. Keep `ranking_value` as an integer the UI can explain.

Do not claim Google's weekend choice is "the weekend you were most active" — the recovered rule is only a Friday start. Any activity-based weekend selection would be our own (P).

## Unknown

- Why *this* weekend/month was chosen from the available ones (server-side for Photos; not recovered).
- Whether a month with no content yields nothing or a partial card.
- Snapchat weekly/monthly window boundaries.
- Regeneration triggers (time, library change, user action) and whether manual edits survive.
