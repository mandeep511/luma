# Development workflow

Roles below can be filled by independent human contributors when agent tools are unavailable. Windows paths are local setup guidance; contributors on another platform use equivalent compatible tooling and record their environment. No private assistant skill or particular agent model is a prerequisite for contributing.

Read [start here](../start-here.md), [project state](../project-state.md), [roadmap](../roadmap.md), [AGENTS.md](../../AGENTS.md) and [quality standard](../quality-standard.md) before accepting work. This is the current execution procedure, reconciled through latest [U35](user-intent-audit.md#u35), which permits parallel subagents across independent features and supersedes U24–U26's one-builder limit. Retain U25's efficient batching and U26's independent-review overlap. Historical checkpoint queues do not override it. The 10 November documentation/cleanup task does **not** resume implementation paused by [U33](user-intent-audit.md#u33). [U36](user-intent-audit.md#u36) authorizes removal of stale build logs and operational pause/resume material while preserving the old migration ZIP and unique useful work.

## 1. Establish authority and the active task

Apply the latest explicit user change to the active task, then repository instructions and source context. `docs/spec.md` is the canonical product contract; its linked design/architecture docs, screen contracts, mocks, component boards and decision/research evidence explain it in that order. Reconcile a newer explicit user product change into the spec and affected contracts rather than silently preserving a contradictory older statement. The immutable [original brief](../brief.md) preserves ambition, not an instruction to restore rejected proposals. The [intent audit](user-intent-audit.md) identifies current, superseded and historical requests.

Read the affected `docs/features/` document and its source before assigning a slice. The [creative brief](../../design/explorations/CREATIVE_BRIEF.md), [motion](../design/motion.md), [adaptive layouts](../design/adaptive-layouts.md) and [empty/edge states](../design/empty-edge-states.md) explain taste and behavior. Use the approved pearl/Umber native system; extend it with deliberate creative judgment when something is actually open. Inspiration concerns how designers reason about problems, not copying a person's past decisions, claiming their identity, reopening approved designs or promising competitor superiority. Historical creative-agent prompts to create HTML prototypes or use a fixed author identity are not current implementation instructions. U35 invites relevant taste/UI/UX skills: apply their design judgment to native Android, and ignore web-specific HTML/JS/CSS scaffolding or implementation mandates that conflict with Kotlin/Compose.

At a pause, only finish the expressly authorized bounded delivery/checkpoint. A usage reset or monitoring notification never resumes code, tests, builds or agents. Resume requires the user's explicit instruction. A request for status or documentation can be completed while implementation stays paused. See [U08–U09](user-intent-audit.md#u08), [U20–U23](user-intent-audit.md#u20), [U33–U34](user-intent-audit.md#u33).

## 2. Inspect the actual checkout and preserve mixed work

Use [Windows setup](windows.md) for verified local tool paths and environment; recheck availability rather than installing/upgrading tools by assumption. Establish the repository root, current branch/HEAD, tracked/untracked changes, running Gradle processes and available device before implementation. Read the latest ledger and frozen handoff. Historical green evidence applies to its named source/build only.

The inherited tree contains mixed work. Before touching a shared path, record its current bytes/hash and diff, and preserve a before-copy outside normal source. Define owned paths **and hunks**, dependencies, forbidden neighboring work and expected outputs. Keep credentials, personal media, downloaded weights and bulky logs out of normal Git. Preserve others' useful changes; do not reset/stash/checkout, mass-stage or format to manufacture a clean tree. U36 authorizes bounded stale-material cleanup; it supersedes older blanket preservation of obsolete pause/resume files and logs, not protection of unique source/recovery work. Give every collaborator this ownership boundary and the quality standard. Do not repurpose an existing unrelated agent; create an appropriate bounded role when delegation is available ([U15–U17](user-intent-audit.md#u15)).

Formatting must be scoped. Use the current project's focused Spotless hook, `spotlessKotlin -PspotlessIdeHook=<owned absolute Kotlin paths>`, with the wrapper/environment from Windows setup; inspect resulting hunks. The historical full-tree formatter instruction is not permission to rewrite hundreds of unrelated files in this mixed tree. A documentation-only correction does not need Gradle or Kotlin formatting.

Distinguish **HEAD**, the tested working tree and the delivered APK. If a test passes with uncommitted dependencies, a commit of one leaf alone does not reproduce that result. Review dependency hunks, curate a coherent verified group or explicitly verify an isolated candidate with its prerequisites. Do not park essential integration indefinitely to preserve artificial small commits; do not sweep the tree into one commit. Record remaining mixed changes honestly and never describe HEAD as clean, tested or equivalent to an APK without evidence. See [project state](../project-state.md) for current facts.

## 3. Define one complete bounded task

The orchestrator chooses the next [roadmap](../roadmap.md) slice using current dependencies and user value. Assign independent features in parallel under U35, with one bounded owner per feature; make each slice small enough to review and broad enough to work through its real entry point. A task card records:

| Field | Required content |
|---|---|
| User outcome | Concrete trigger, useful result and exact scope; canonical screen/feature/spec links. |
| Ownership | Source/test/doc paths and shared hunks; frozen dependencies; separate builder/reviewer/Gradle roles. |
| Wiring | Reachable navigation entry, production DI binding, actual backend/model/repository/data path and persistence. A disconnected composable is incomplete. |
| State and continuity | Loading/partial/empty/missing/error/retry, permissions and revocation, cancel/Back/origin, photo/date/selection/scroll preservation and process recreation. |
| Robustness | Stale result rejection, concurrent/cancel/new-request races, bounded resource ownership, failure cleanup, durable restart and no duplicated/lost work. |
| Performance and privacy | Hot-path budget/measurement plan, lifecycle cancellation, consent/source boundaries, background power/thermal policy and upload review where relevant. |
| Acceptance evidence | Focused regressions that catch the real defect, integration binding check, real-flow route and explicit limits; commands and expected observations. |
| Completion report | Exact change/dependencies, docs updated, evidence, remaining gaps and next action; no feature-wide claim beyond the slice. |

These are implementation interpretations of the [quality standard](../quality-standard.md), [spec](../spec.md) and [U29/U30](user-intent-audit.md#u29), not additional direct user quotations. Apply relevant fields proportionally. Do not write tests for trivial reversible copy-only edits, tests that merely mirror implementation, or ritual RED/GREEN exercises without a meaningful behavior regression. Changed behavior needs checks that would detect a real failure. A known historical failure may establish the defect; repeat or broaden only when source changes or uncertainty justify it.

## 4. Build independent features in parallel; coordinate verification

Latest U35 allows **parallel bounded feature builders** for independent features. Give each explicit non-overlapping paths/hunks and isolated worktrees/checkouts where needed; shared APIs/dependencies require an agreed contract and integration owner before changes. Do not let multiple builders edit the same shared file. When a feature/batch is frozen with paths/hashes/dependencies, an independent agent reviews and tests it while independent implementation proceeds. The earlier U24–U26 one-builder limit is historical. Main chat orchestrates scope, conflicts, source freezes, failures and evidence rather than taking over major feature work ([U05](user-intent-audit.md#u05), [U10](user-intent-audit.md#u10), [U16](user-intent-audit.md#u16)). No permanent slot count or model name follows from historical capacity requests.

Broader compilation/test/lint is batched after multiple coherent implementations (U25), with focused feedback when needed. Before any gate that compiles shared dependencies, coordinate a coherent freeze: either all relevant sources stop changing or the verifier uses a reproducible isolated snapshot. Record which candidate was checked. Do not run Gradle against a moving shared dependency tree and call it frozen verification. **On the known low-memory shared host, only one Gradle invocation may run at a time**, with an explicit owner; APK work uses the same serialization rule. Check actual host resources before changing that local constraint. Separate well-provisioned isolated build environments may run independently only with safe resource budgets and reproducible candidates; parallel source work does not itself justify concurrent shared-host builds.

Independent review reports separately on spec/quality correctness, compilation, tests, lint, real runtime/visual behavior and physical performance. Give the responsible builder actionable findings with reproduction, path and failed assertion/observation. Fix the cause, retain correct assertions, then run focused regression and affected integration gates. Coordinate review fixes with the owning builder and current dependency contract; do not let independent workers silently collide. Repeat when evidence shows a defect; skip redundant full reruns without new changes or unresolved concerns. [U17/U19](user-intent-audit.md#u17) require the independent test stage, not endless testing as a substitute for product progress.

## 5. Prove the production journey

Use the [Windows guide](windows.md) for invocation/environment and current [verification ledger](../project-state.md) links for prior results. Select focused Gradle module/test tasks for the actual dependency boundary, then the appropriate combined integration gates. The repository's broad gate is `assembleDebug testDebugUnitTest :app:lintDebug`; its exact scope and outcome must be recorded rather than assumed from a narrower green suite. Partial/interrupted runs remain incomplete. Do not run broad gates for documentation consolidation.

A test using a fake gateway can prove state/race/error handling but cannot prove the production binding is real. Check the app's production DI/module dependencies, real adapters and persisted output; exercise the route through the installed build when device work is available. Keep host assertions useful when a device is deferred ([U23](user-intent-audit.md#u23)), and name the missing runtime qualification explicitly.

Prioritize these user-reported failures ([U29/U30](user-intent-audit.md#u29)) in actual flows:

- Enter Settings from normal browsing, change a relevant preference, return to the caller with its state intact; verify re-entry/restart behavior.
- Accept AI setup, observe an actual authorized pack transfer or a truthful actionable reason it cannot start; handle network/storage/cancel/retry/restart without silent no-ops.
- Verify bytes/hash and native runtime load; run image understanding on authorized real input; persist results; expose usable search/source evidence. Exercise Understand image now, cancellation, partial coverage and Back.
- Follow connected All/Folders/Explore/Search/Viewer/People/Wardrobe tasks, including selected-photo picker return/cancel and scoped viewer return to the correct photo/date/anchor.

**Declared, pinned, downloaded, verified, loadable, indexed and useful are different states.** A download test does not prove inference; native loading does not prove semantic quality; a Settings screen does not prove discoverability. “No results” must distinguish partial coverage, unavailable models and actual empty retrieval. Show truthful model/charger/thermal/consent/pause/error reasons at the smallest affected scope; never fake completion, arbitrary IDs or production sample output. Respect reduced motion, large text, accessibility, themes and source revocation in applicable journeys. [First-run](../design/first-run.md), [Settings](../design/settings.md) and [runtime](../architecture/ml-runtime.md) provide detailed contracts.

## 6. Pin artifacts and qualify model behavior

Use the spec's swappable model slots and existing registry/catalog. Before enabling a downloadable production artifact, record upstream repository and immutable revision, exact filename/size/SHA-256, runtime/backend/signatures, preprocessing/tokenizer/vector dimensions, quantization, device eligibility, license and weight/data provenance. Verify integrity before atomic publication. Tie result invalidation to asset revision, model and preprocessing identity; a changed artifact must not silently reuse incompatible vectors. Never put weights in normal Git. Preserve pinned identities unless deliberately reviewed and requalified.

Model-card numbers, old research snapshots and an experiment README are historical evidence, not current native compatibility, distribution clearance or measured app performance. App-code license, weights, conversion, adapters and training data have separate terms. Personal/noncommercial experiment acceptance does not resolve shipping/distribution obligations. Resolve conflicting historical statements through the canonical spec and recorded decisions before shipping. Model selection alone is not a working download/load path; locally eligible generation remains experimental until qualified. See [spec model policy](../spec.md#model-choices-and-deployment-policy) and [research](../research/model-research.md).

Validate quality on representative authorized inputs and failures: retrieval relevance, false face merges, garment owner/identity/mask fidelity and generated garment changes. Compare quantization choices against the same baseline; LoRA is not assumed to restore quantization loss. Background work yields to interaction, follows first-index charger/consent/thermal policy and survives cancellation/restart. Diagnostics are local, aggregate and content-free by construction ([telemetry](../architecture/telemetry.md), [diagnostics](../design/diagnostics.md)); do not export media, query content, secrets or personal paths into evidence.

Generation sends only selected garment cutouts and the chosen reference when explicitly included, with the approved provider disclosure/choice. Never upload original library photos or silently drop a required reference/switch providers. Keep exact local collages useful; generated derivatives retain source links and the prescribed in-app label. Export follows the spec's no-visible-mark/no-embedded-metadata rule. See [generation providers](../architecture/generation-providers.md).

## 7. Deliver a truthful APK and logical commits

Fresh delivery responds to [U27–U29](user-intent-audit.md#u27): identify source HEAD **and** relevant uncommitted candidate, exact build command/time, filename, size/SHA-256, package/version/signing/build type, min/target SDK, packaged ABIs and known device/runtime limits. Compare with an identified previous artifact: say what behavior changed, what was fixed and what is still absent. If the prior APK cannot be identified, state the comparison limit. Rebuilding unchanged source is not new feature progress.

Packaging checks (including native alignment) and emulator install are distinct from multiple-device qualification. Document OS/API, ABI, SoC/RAM, graphics/runtime backend, source types, refresh rate and exercised flows in a compatibility matrix. A packaged 32-bit ABI does not prove every AI runtime/model supports 32-bit. Physical performance claims require the benchmark build type, named device/workload and actual traces/metrics; debug smoke, screenshots, publisher claims and test counts cannot prove speed or smoothness. Use the spec's targets as targets until measured, including large-library and thermal/indexing interaction.

Commit only verified coherent logical source/test/doc/dependency groups when implementation is authorized. Review exact staged paths/hunks and diff; preserve unrelated work. Do not assume push permission from instructions to commit. Record commit identity against the tested candidate and delivery source. This documentation task changes no app source and runs no app build/test gates.

## 8. Maintain current handoff and portable evidence

Update feature behavior/API/wiring documentation with the change. Maintain [project state](../project-state.md), [roadmap](../roadmap.md), [HANDOFF.md](../../HANDOFF.md) and the portable verification ledger when status changes. Do not create another dated RESUME file, pause archive or redundant checkpoint; consolidate reusable information into these current documents. The handoff contains:

1. Active task and explicit pause/resume scope; next bounded action and why it is next.
2. Branch/HEAD plus dirty-tree/dependency distinction; owned paths/hunks and frozen hashes or before-copy locations.
3. Implemented behavior versus missing production wiring/runtime/quality qualification.
4. Exact reproducible commands, environment/tool versions and expected outputs; pass/fail/skips and independent findings/fixes.
5. Build/APK identity, compatibility limits, real flows exercised and deferred device/performance work.
6. Portable evidence index and unresolved blockers; relevant ownership, unique unfinished output and next action, without stale agent-ID queues.

Summarize durable evidence in tracked documents or a portable handoff package. Raw build logs and operational snapshots are disposable after their meaningful command/results/scope and artifact identities have been consolidated. Do not leave ignored `.runtime/` artifacts as the only proof a newcomer needs. Avoid committing secrets, personal media or unnecessary bulk outputs. Link evidence rather than claiming a historical file proves today's tree. [Project state](../project-state.md), [roadmap](../roadmap.md) and [start here](../start-here.md) provide the durable entry point.

## 9. Keep the repository current

Under [U36](user-intent-audit.md#u36), remove obsolete build logs, superseded pause/resume archives and stale operational clutter after consolidating unique useful information. Preserve original migration/transfer ZIPs and bundles, LFS originals, toolchain, source and the latest delivered APK, plus the immutable brief, requirements/research/design context, current chat history/intent audit, portable verification evidence, useful tooling and unique uncommitted recovery patches/candidate tests. Age or an ignored path alone does not make an artifact disposable. Inspect candidates and preserve unique recovery content before deletion; verify resolved targets remain within the intended cleanup directory, then update affected links and the cleanup inventory.

A current handoff describes what to do next and what evidence exists; it should not carry expired quota rules, old reset schedules or obsolete agent queues. U35 explicitly removes the previous session's usage restrictions from the new-agent handoff. The usage-only boundary remains historical provenance in the intent audit, not a new contributor prerequisite. Documentation/cleanup work does not itself resume app implementation.
