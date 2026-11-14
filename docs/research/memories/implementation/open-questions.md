# Open questions

[← index](../README.md) · [scope](../00-scope-and-method.md) · [plan](plan.md)

Every row is something this study could not recover. The "cheapest experiment" column is the next action, not a research wish.

## Highest value

| # | Question | Why it matters | Cheapest experiment |
|---|---|---|---|
| 1 | How are candidates *ranked* once windows exist? | Determines whether our ordering is defensible | Instrument our own candidate set against 200 human-rated cards; do not hunt for a Google formula |
| 2 | Feb 29 and "no prior year" policy | Correctness bug waiting in the anniversary path | Build a fixture library with 2020-02-29 and 2024-02-29; define and test a policy |
| 3 | Capture-date source and zone-change behaviour | Anniversary can slip a day | Reproduce with EXIF-preserved imports across a device-zone change; decide capture-local immutability |
| 4 | Minimum items per story/day | Prevents thin, embarrassing cards | Product decision from human-rated sets; start at 3 |
| 5 | Photos comparator `apqd.b` (which daily memory wins) | The only recovered per-day tie-break | If a device is available later: `--single-class apqd`; otherwise define our own deterministic key |

## Feature-level

| # | Question | Cheapest experiment |
|---|---|---|
| 6 | Weekend recap reason ("why this weekend") | Not needed for v1; use the most recent complete weekend and label it as such |
| 7 | Trip boundary (days, distance, country) | Build a 5-trip fixture; tune gaps on real data, not on guesses |
| 8 | Snapchat flashback minimum bucket count | Not recoverable from the APK; pick our own and document it |
| 9 | Whether Snapchat camera-roll flashbacks require cloud backup | Not testable statically; irrelevant to a local design |
| 10 | Theme taxonomy and confidence thresholds | Start with a closed list of 6 themes and an explicit confidence floor |
| 11 | Pet detection model/threshold | Separate detector; evaluate on a pet set before shipping any pet memory |
| 12 | Person time-partition rule (`TIME_PARTITIONED_*`) | Implement explicit year buckets with a per-year cap; no cross-year merge |
| 13 | Title `title_type` / `subheader_type` meanings | Enumerate our own source values; do not reuse the integers |
| 14 | Whether `media_curated_item_set` duplicates `memories_content` | Not blocking; store membership once |
| 15 | Chapter generation (auto vs manual) | Ship manual chapters only if needed; pages are a P2 concern |
| 16 | Export resolution/bitrate, HDR, codec | Benchmark on Pixel 9 with `benchmark` build; measure encode time and thermal |
| 17 | Whether a depth model exists behind `NativeCinematicsRenderer` | Treat as unavailable; if pursued, it is a new model + license review |
| 18 | Notification cadence, quiet hours, redaction | Product decision; no evidence exists, so no parity claim is possible |
| 19 | Whether dismissal per card or per story | Ours: per story, with a per-type backoff |
| 20 | Whether read state is per account or device | Ours: per account, with a device-local fallback |

## Known tooling limits

| Limit | Consequence |
|---|---|
| jadx single-class only; ~20 s (Photos) / ~40 s (Snapchat) per class | Batch deliberately; do not attempt a full Snapchat export |
| Snapchat methods beyond constructors were not recovered | Any Snapchat behavioural claim beyond schema/enums is I, not D |
| `feature-strings.json` truncates at the first newline | Use raw DEX string extraction for multi-line SQL |
| Photos duplicates blocks in the provider body (JADX warnings) | Branch-level provider semantics need smali confirmation |
| Server-side selection is opaque by design | Complete client decompilation would not settle it |
