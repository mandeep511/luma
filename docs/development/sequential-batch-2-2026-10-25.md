# Sequential batch 2 — 25 October 2026

Latest user instruction: keep completing one feature after another; test after multiple completed implementations. This overrides the earlier per-feature commit-before-next rule. Craftsmanship, privacy and bounded-work requirements remain in AGENTS.md, docs/quality-standard.md and the canonical specification.

Only one feature implementation owner runs at a time. First freeze picker revocation safety; next freeze Wardrobe reference Skip persistence. Then independently review and run targeted broker/catalog-validator and Wardrobe preference tests plus affected compilation; broaden to appropriate integration/build/lint once the source batch is coherent. Do not claim a whole-app pass or commit unverified changes. Preserve all parked work. Serialize Gradle.

## Feature 1: picker revocation safety

Owner: picker_revocation_batch_oct25. Complete the intentionally missing validator call in CatalogPhotoPickerBroker. Validate explicit selected photo IDs outside its lock, recheck request/token after suspension, reject the entire selection if access changed, and ensure cancellation/stale completion cannot resolve a newer request. Add barrier-based race regressions and update the picker callback to launch suspend completion. Existing build47 broker revocation RED is documented; fresh tests will run with the batch. Scope: broker/tests, validator only if needed, picker callback hunk and All feature documentation.

Status: source frozen; fresh batch verification pending. Report and hashes: .runtime/sequential-oct25/batch-2/picker/ . No commit yet.

## Feature 2: Wardrobe reference Skip persistence

Do not launch its builder until Feature 1 is frozen. Close the saved ReferenceSetupPersistenceTest failure: Skip must survive recreated preferences and clear correctly, using the existing typed preference store rather than process-only state. Own only SettingsWardrobePrefs, one InternalKeys entry if necessary, its regression and Wardrobe behavior documentation. Do not mix in outfit-save races, interactive crop, garment inference or capsule schemas.

Status: source frozen. Verifier follows both implementations, using exact frozen paths and tests. Independent review then logical commits; no push. User has deferred physical-device work.

## Previously closed feature

Editor fail-closed redaction export: commit48fa313. Documentation and sequential recall: a76faac. Fresh Editor compilation/tests/lint passed; 142 executed, one existing skip, 13 redaction cases green, lint zero errors/21 warnings. This batch does not re-run unchanged Editor gates without a reason.
## Frozen batch handoff at usage pause

Both implementations finished sequentially and are UNVERIFIED, UNCOMMITTED source candidates. No Gradle or device commands ran in this batch. At the standing usage threshold, five-hour usage reached90%, weekly37%; monitor stopped. No feature builder remains active.

Picker owner: picker_revocation_batch_oct25. Four edited paths: CatalogPhotoPickerBroker.kt, CatalogPhotoPickerBrokerTest.kt, picker onSelected callback hunk in LumaNavDisplay.kt, docs/features/all.md. Completion is suspend, validates outside lock, rechecks request identity/token, rejects partial/malformed output, releases the matching pending request on validation cancellation before propagating it. Existing invalid-input rejection semantics retained. Thirteen broker tests are pending; validator implementation and two Room tests are unchanged dependencies, also pending fresh execution. Report, before copies, worker diffs and SHA256: `.runtime/sequential-oct25/batch-2/picker/batch-report.md`, `source-hashes.json`. Never stage unrelated navigation/host changes from the broad dirty tree.

Wardrobe owner: wardrobe_skip_batch_oct25. Four edited paths are enumerated in `.runtime/sequential-oct25/batch-2/wardrobe/source-ready.json` and `.txt`: SettingsWardrobePrefs, one InternalKeys false-default Boolean, ReferenceSetupPersistenceTest and the narrow Wardrobe behavior documentation. Skip uses the existing observed typed preference; regression covers recreating preferences after Skip and after clear. Historical build47 RED independently confirmed. Fresh tests/compile/lint/review remain pending. Before copies and worker-only diffs are saved. Do not mix unrelated outfit-builder changes.

NEXT ACTION: dispatch one independent batch verifier/reviewer, no new feature builder. Read AGENTS/quality standard, both frozen reports and hashes; format only relevant Kotlin, run targeted app CatalogPhotoPickerBrokerTest (13), core:data CatalogPhotoSelectionValidatorTest (2), feature:wardrobe ReferenceSetupPersistenceTest, and affected compilation. Then run appropriate combined integration/build/lint once coherent. Inspect failures and send concrete feedback to the responsible original owner; preserve correct assertions and all unrelated source. Review both task contracts and concurrency/persistence tests independently. Commit only scoped verified logical groups, with shared-file hunk/dependency care. Do not rerun unchanged Editor gates without a reason. No device work unless the user resumes it.

Toolchain: JBR21 at C:/Program Files/Android/Android Studio/jbr; workspace GRADLE_USER_HOME ../.gradle-local and SDK ../.toolchain/android-sdk; one Gradle invocation, max-workers2, --no-daemon avoids the restricted old-daemon issue encountered earlier. Focused Spotless is a property: spotlessKotlin -PspotlessIdeHook=<owned absolute Kotlin paths>, not a task named spotlessIdeHook. Parent has runtime/test archives; current actual checkout is this app directory. No push.
