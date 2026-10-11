# Current orchestration — 11 October 2026

Resumed by the user's explicit instruction after the usage reset. This is the live coordination record; historical handoffs remain preserved. Read AGENTS.md and docs/quality-standard.md before building or reviewing. Canonical docs/spec.md overrides the archived blueprint.

## Goal and subgoals

Ship the native Gallery app with deliberate pearl/Umber design, interruptible lens motion, bounded memory and fast large-library browsing. All, Folders, Explore/Search, People, Viewer/Editor and Wardrobe must work through production data and real models. Preserve privacy, source evidence, reversible operations and continuity. Validate actual device behavior and use benchmark builds for performance claims.

1. Finish current integration and correctness: lifecycle-safe image-vector ingestion; cancellable catalog-ID pickers; origin-scoped Viewer paging; first-grid/onboarding/Explore wiring.
2. Make useful AI real: pinned model packs and qualified inference, image/text retrieval, face clustering, garment/segmentation pipeline. Existing compiled runtime is not proof of usable AI.
3. Complete task flows: People review, Wardrobe setup/reference/items/outfits, Editor export/markup/HDR and remaining host actions, without silent no-op controls.
4. Independently verify bounded batches: separate compilation, tests, lint, physical runtime and benchmark performance feedback. Return defects to the owning builder, retest, then commit exact verified groups.
5. Keep reusable evidence, checkpoints, agent ownership and commits current. Preserve unfinished integration and formatter changes; no push requested.

## Active agent roster

| Agent | Responsibility | Boundary |
|---|---|---|
| root | Orchestrate and resolve ownership/dependencies | No major implementation |
| usage_watch_resumed | Usage-only monitoring, small model | No repository reads, code, builds or tests |
| ml_lifecycle_finish | Source revision invalidation and monotonic vector sequence lifecycle | ML/data paths coordinated with Viewer owner |
| model_pack_ready | Model pack readiness and honest unavailable/download behavior | Real weights/inference require evidence |
| onboarding_explore_complete | First-grid, AI awakening and Explore entry completeness | Coordinate shared navigation before edits |
| viewer_origin_paging | Bounded origin-scoped Viewer neighbors | No unrelated All fallback or whole-library materialization |
| picker_host_finish | Finish picker UI/host integration | Coordinate app/navigation and All ownership |
| physical_device_quality | Connected-device nonmutating runtime review and APK delivery | Preserve personal media; debug smoke is not benchmark evidence |
| independent_validation_cycle | Sole Gradle verification and independent review | One Gradle invocation; separate compile/test/lint/runtime/performance feedback |
| editor_export_quality | Editor/imaging export and quality | Coordinate shared model types; no source-photo mutation |
| people_clustering_slice | Production People clustering and review | Own People paths; coordinate shared data/ML seams |
| verified_commit_curator | Exact staging, review, verified commits and this status record | No feature code, Gradle or ADB |

Effective session capacity now reports 101 slots including root. Available slots do not remove shared-file dependencies or Gradle/memory limits. Add independent owners when the coordinator resolves their file boundaries.

## Saved evidence at resumption

HEAD: 25bc5ff. Recent verified groups: 9b52b32 telemetry quota/idle/restart, bd95858 quality instructions and AGENTS migration, 25bc5ff picker broker. Previous pause interrupted build43 after fresh ML12, scheduler39 and data53 reports with zero failures; All rerun, full tests and lint were incomplete. These are historical evidence, not a fresh resumed gate.

Pixel9 previously received build40 APK and Downloads/Luma-latest.apk, SHA256 167EC9273840ACADEED5F7942339C067163B8D392BF1600B2A2AFE6F53F7AD2E. It predates current ML changes. Dark-theme All/Explore/Search/image-picker were observed; cancel/return and Wardrobe remain to verify. Consult independent-verification-2026-10-11.md and catalog-picker-build40-handoff-2026-10-11.md.

## Commit and feedback ledger

No new source commit at resumption. Builders freeze exact paths when ready; independent verifier supplies fresh scope/evidence; curator reviews exact diff and dependencies before staging. Never sweep-stage hundreds of formatter changes or partially edited shared files. Record each resulting commit and its evidence here.

## Pending after active batches

People clustering and Editor export/markup/HDR now have dedicated active owners. Remaining beyond those batches: garment owner/mask/vector pipeline; compare/copies/add-collection host actions; actual provider generation; pinned model inference/quality; physical-device benchmark/profile qualification. Start dedicated owners once dependency and path ownership are explicit. The original feature discovery is complete and should not restart.
