# Memories research: index

Static analysis of Google Photos 8.0.0.1011730683 and Snapchat 14.31.0.56, done 2026-11-13, to design Gallery/Luma's rediscovery features. No implementation, no app-source change, no device data.

**Status:** research complete for the mechanics below. Nothing here is a shipped Luma behaviour. Nothing here is a parity claim.

## Reading order

| # | File | One-line purpose |
|---|---|---|
| 1 | [00-scope-and-method.md](00-scope-and-method.md) | APK identities, artifact paths, tools, what was and was not recovered |
| 2 | [references.md](references.md) | Evidence ledger G1–G19 / S1–S10, stable IDs, D/I/O/P labels |
| 3 | [01-google-photos.md](01-google-photos.md) | Photos architecture: type registries, SQL schema, query flags, provider |
| 4 | [02-snapchat.md](02-snapchat.md) | Snapchat architecture: Memories vs camera roll, flashback buckets, jobs |
| 5 | [features/on-this-day.md](features/on-this-day.md) | Anniversary candidates: day matching, windows, Feb 29, sparse libraries |
| 6 | [features/recaps.md](features/recaps.md) | Weekend/month recaps: Friday→Sunday, month bounds, regeneration |
| 7 | [features/trips-and-places.md](features/trips-and-places.md) | Trip/location memory types, Footsteps backfill, place naming |
| 8 | [features/similar-shots.md](features/similar-shots.md) | Duplicates, bursts, stacks, cover choice |
| 9 | [features/people-over-years.md](features/people-over-years.md) | Person/group/pet memories, subject joins, face-group hiding |
| 10 | [features/themed-memories.md](features/themed-memories.md) | Activity/theme memories, confidence, label evidence |
| 11 | [features/annual-recap.md](features/annual-recap.md) | Year recap types, counts, insight categories |
| 12 | [features/editing-and-covers.md](features/editing-and-covers.md) | Membership, covers, titles, pages, non-destructive edits |
| 13 | [features/resurfacing.md](features/resurfacing.md) | Read state, resume ranking, cooldowns, dedupe across cards |
| 14 | [features/notifications-and-widgets.md](features/notifications-and-widgets.md) | Notification pipeline, expiry, widget pinning, deep links |
| 15 | [features/privacy-and-suppression.md](features/privacy-and-suppression.md) | Hidden dates/people/creations, My Eyes Only, policy application |
| 16 | [features/creation-video.md](features/creation-video.md) | Local cinematic task, render instructions, export seams |
| 17 | [implementation/plan.md](implementation/plan.md) | Ordered slices, dependencies, acceptance criteria |
| 18 | [implementation/data-model.md](implementation/data-model.md) | Memory record, membership, revisions, policy application |
| 19 | [implementation/open-questions.md](implementation/open-questions.md) | Unknowns + cheapest experiment for each |

## Evidence labels

| Label | Meaning |
|---|---|
| **D** | Decompiled method body/constructor in the fingerprinted APK, or a string literal recovered from its DEX. |
| **I** | Class/method/string inventory only. Presence does not prove a live path or algorithm. |
| **O** | First-party documentation; UX-level, not this build's implementation. |
| **P** | Our proposal. Never presented as recovered behaviour. |

Confidence (per reference): **high** = exact body/literal plus a use site; **medium** = body or literal without a confirmed live path; **low** = single symbol, ambiguous owner.

## What this set is for

Read a feature file before designing that feature; read [implementation/plan.md](implementation/plan.md) before sequencing work. Reuse the *shape* of a pipeline (gating, bucketing, read-state), never the proprietary content (templates, prompt text as product copy, artwork, music).

## Ground rules carried from the handoff

- Neither APK yields a ranking formula, face-model architecture, or recognition benchmark. Do not claim parity.
- Server-curated memory types exist in the client only as render types; account flags can hide them entirely.
- APKs, decompiled dumps and extracted strings stay outside the repository (see [00-scope-and-method.md](00-scope-and-method.md)).
