# Annual recap and stats

[← index](../README.md) · [references](../references.md) · related: [recaps](recaps.md), [editing-and-covers](editing-and-covers.md), [notifications-and-widgets](notifications-and-widgets.md)

**Definition.** A year-scoped recap — highlights plus headline counts/insights — and its variants.

## Trigger

| App | Type | Evidence |
|---|---|---|
| Photos | `69 MEMORIES_END_OF_YEAR`, `48 END_OF_YEAR` (story ids), `33 YEAR_IN_REVIEW`, `46 PHOTOBOOK_YEAR_IN_REVIEW` | G8, G9 |
| Photos | `END_OF_YEAR_MEMORY_AVAILABLE`, `END_OF_YEAR_MEMORY_AVAILABLE_RECAP_FALLBACK_BRONZE/SILVER`, `END_OF_YEAR_MEMORY_AVAILABLE_RECAP_LLM_NARRATED`, `END_OF_YEAR_MEMORY_AVAILABLE_RECAP_REMINDER` | strings |
| Snapchat | `0 YEAR_END_STORY`, `49 SNAPCHAT_RECAP_STORY` | S6 |
| Snapchat | `new_value_memories_monthly_recap`, `old_value_memories_monthly_recap` | strings |

`FALLBACK_BRONZE`/`SILVER` and `LLM_NARRATED` as separate availability intents is the strongest recovered statement about recap quality tiers: a year recap has at least three renderings, and the narrated one is optional.

## Data

| Stat family | Evidence |
|---|---|
| Colour | `END_OF_YEAR_MEMORY_INSIGHT_SNACKS_COLOR` |
| Persona | `END_OF_YEAR_MEMORY_INSIGHT_SNACKS_PERSONA` |
| Places | `…_PLACES` |
| Smiles | `…_SMILES` |
| Streaks | `…_STREAKS` |
| Top faces | `…_TOP_FACES` |
| Counts | `memories_carousel_schedule(date, memories_count)`, `memories_count_bucket`, `memories_item_count_bucket` |

Counts are logged in buckets, not exact numbers, in telemetry — but the local schedule table stores an exact `memories_count` per date.

## Mechanics

### Candidates
A year window over the same membership store; render type 69/48. Snapchat uses featured-story types 0/49. No separate schema for recap membership was found — a recap is an ordinary memory row with a year render type.

### Filtering
Eligibility predicate (G11) plus `date` window. A year recap cannot include items whose `render_start_time_ms` falls outside the year.

### Ranking / selection
- No recap-specific selection algorithm was recovered. `ranking_value` on the story row and `memories_content.ranking` inside it are the only ordering signals.
- The three tiers (`BRONZE`, `SILVER`, `LLM_NARRATED`) imply a server-side quality decision before the client ever renders.

### Diversity / honesty
Photos has `memories_carousel_schedule` to know whether a date has memories at all, and `no_memories_availability_comparison` / `no_server_memories_exposure` telemetry. Neither app exposes a "partial library" banner in the recovered strings — the client simply renders what the server sent. That means **partial-library honesty is ours to add**, not something to model on.

## UI

- Year-in-review card plus insight "snacks" (small stat tiles).
- Photos: `RecapShareActivity`, `RecapSetupActivity`, `MEMORIES_END_OF_YEAR` promo, `END_OF_YEAR_MEMORY_AVAILABLE_RECAP_REMINDER`.
- Snapchat: `SNAPCHAT_RECAP_STORY` and `MemoriesRecapBadgeControllerImpl` (badge, not just a card).

## Privacy

A recap aggregates the whole year, so one suppressed item must not leak through a stat ("top face 2019" naming a hidden person). Apply the policy to **stats and covers**, not only to the item list.

## References

[G8](../references.md#photos) · [G9](../references.md#snapchat) · [G10](../references.md#photos) · [G11](../references.md#photos) · [G5](../references.md#photos) · [S6](../references.md#snapchat)

## Confidence

High for the type inventory and insight categories (D literals/enums). Medium that a recap is a normal memory row (schema shape + type ids). Low for tiering, selection and any numeric claim.

## Luma notes

- Compute stats locally and deterministically from dated media; show coverage ("based on 1,842 of your photos, Jan–Nov").
- Keep two levels: exact counts in-app, bucketed counts in telemetry.
- Avoid persona/vibe claims. Colour and smile statistics are only acceptable when tied to visible counts and phrased as observations.
- Store a `generation_revision` so counts do not silently change under an edited recap.

## Unknown

- What "bronze/silver" actually changes (length, effects, music?).
- Which model narrates the LLM variant, and whether it uploads media.
- Whether Snapchat's recap is server-only.
- How a partial year (new install, partial access) is detected. No such symbol was found.
