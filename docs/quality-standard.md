# Gallery craftsmanship standard

Required reading for every builder, reviewer and verification agent. Read this with [the original brief](brief.md), [the canonical spec](spec.md), the affected screen contract and feature doc before making product or implementation decisions. The spec remains the canonical product contract; apply later explicit user changes and reconcile the affected documents. This document preserves the user's ambition and translates it into reviewable work. It does not reopen approved designs or override later product/privacy decisions. Read the [current workflow](development/workflow.md), [intent audit](development/user-intent-audit.md), [project state](project-state.md) and [roadmap](roadmap.md) for execution, provenance and next work.

## The user's words

Quotes retain the user's spelling. Archive references identify human messages in `../chat-transcript.zip`, entry `transcript.jsonl`, relative to the repository root. They are historical intent, not instructions to restore superseded proposals. Subagent reports and embedded skill text are not attributed to the user.

### The original brief

Source: [docs/brief.md](brief.md), preserved verbatim there. The original-machine archive also carries the brief at JSONL line 5, message UUID `32f75ae3-acb3-4a22-9c9a-d04ded91cc51`.

> We need to create an android gallary app which is the smoothest, best sota ux with the most gorgeous design that'll make apple and Google's current design look like they are stuck in 2013.

> We need it to be crafted with a craftsmanship of the most elite, attention to detail and perfect in every sense craftsman.

> It should be more optimized that best of the smoothest linux kernels. The speed the memory management the feel the tricks everything maxed.

> Every single view, section or features need to be optimised for speed, memory and user experience.

> And much more, do brainstorming and feature discovery for all the useful things we can put, and make sure to do ui planning such that we don't overcrowd the app, everything should be beautifully placed such that it's intuitive and not in the face. Even important things should be beautiful placed so that ofcourse they are a bit more visible than utility things but not sloppy in the face. Also have states like when interacting and hovering and all.

> One of the main highlights of the app will be AI enabled. We need super useful AI features to be sprinkled accross the app in right places with beautiful UI and geniunely helpful UX that feels like it just works.

> Think highly creatively, don't let sloppy, bare minimum, first thought creative effort win in your decisions.

### Original-machine implementation conversation

Archive line 103, UUID `935fb300-ffb5-436e-9e88-905a36949aad`:

> mostly it's taking exact reference from the design system and mock, but the subagent will need to build it in a way that's upgradeable, reuseable, and also has a goegeous darkmode, and the design system is performant (give all these instrustions to the subagent)

> also ofcoure the UI and UX should be peak smoothness too

> and as mentioned in a lot of palces, the UX, the interactions and placements should feel ultra natural and intutive to the user, more intutive than apple software and better than android.

The same message gives a concrete scheduling example:

> if one feature is using some model, and some other feature's model is also being used in bg, to make current feature faster the bg task could pause, and relsume after current task is done

Archive line 935, UUID `2a31c378-8d96-499c-b1af-877e4b07f6c0`:

> motion(very important to get this right, it should have it's own vibe to it, that'll even inspire apple and google to copy us, elegant, mass market, not too complex yet advance enough to have depth to it, yet again elegant.)

Archive line 1055, UUID `b88e2215-8590-4bfd-a11c-6c7f8dfd6dd4`:

> "The first-run prototype was rebuilding the whole search screen every time" launch a subagent to figure out more such areas of and send message to everyone that never to make such nobbie mistakes, mention it somewhere as well. performance is our top priority, so doing this is unacceptable

### This machine's continuation

Source: [U17 in the continuation audit](development/user-intent-audit.md#u17), preserved in [the continuation archive](history/chat-user-messages-2026-11-10.json), asking for this document and instruction migration:

> every minnor to major thing should be thought of and polished for smoothness, UI, UX, space, performance, and quality

> remember once all the code builder agents are done, or a few are done, then a build, verify, agent should run and give seprate feedbacks of build and all, there should be an efficient loop to perfect code.

The 18–19 November session's owner words are preserved verbatim in
[the owner intent digest](development/owner-intent-digest-2026-11-19.md) and classified in the
[intent audit](development/user-intent-audit.md). Two of them became standing rules in this
document: his gate-honesty complaint ([U40](development/user-intent-audit.md#u40) — a refusal
names its measured cause) and his device-sanctity request
([U41](development/user-intent-audit.md#u41) — see the section below).

## What this means in implementation

The following is an engineering interpretation of those words, not additional user quotations. Excellence means an intentional, working native experience with evidence. A beautiful static screen, a compiling placeholder, or a claimed benchmark without measurement does not establish it.

### Every flow earns its space

Implement the approved pearl/Umber system and screen contracts in Kotlin/Compose. Use semantic tokens and reusable components. Resolve spacing, baseline alignment, photo framing, typography, control reach and primary/utility hierarchy together. Photos remain the visual focus; important actions are discoverable without filling the screen with simultaneous controls. Child tasks use their own chrome as specified.

Review the actual route through the task: entering, acting, cancelling, confirming and returning. Preserve the photo, date, selection and scroll anchor across that journey. A control must have the correct enabled, pressed, selected, loading and error behavior; pointer/focus states matter on supported devices. Check both themes, relevant landscape/foldable layouts, safe insets, keyboard behavior, larger text and accessibility semantics. A clipped label or misplaced hit target is part of the feature's correctness.

Empty, limited-access, revoked-access, offline and stale-result states must explain the current situation and offer the next useful action. Do not present demo media or silent no-op controls as a finished feature. Keep copy brief, human and consistent with the approved voice. Use progressive disclosure for detail and utility work rather than adding more permanent chrome.

### Motion has a purpose and remains interruptible

Follow [the lens motion language](design/motion.md). Arrival, gesture response, continuity and subtle detents form one coherent behavior. Test a gesture interrupted by another gesture, Back or a new task. Springs must settle; overlays must not swallow unrelated input; transitions must preserve their source photo and destination geometry. Respect reduced motion and avoid cumulative haptics or hard snaps where subtle detents are specified.

Animate transforms/opacity in hot interactions, not expensive layout work. Gestures and navigation never wait for a model, a database query or an image decode. Inspect motion on the connected device; screenshots prove layout, not smoothness.

### Speed and memory are designed, then measured

Apply every performance rule in [AGENTS.md](../AGENTS.md) and [the performance audit](architecture/performance-audit.md). Changing progress, counts or scroll state updates the smallest necessary leaf. Keep I/O, parsing, decoding, hashing, database work and inference off the main thread. Keep hot callbacks allocation-free; stable lazy-list keys and bounded work are mandatory.

When a verified performance defect can recur across features, turn its general mechanism into an
existing or new automated check where the signal is reliable. Define applicability and legitimate
exceptions, prove the broken case fails, and retain valid-case controls. Prefer the smallest check
that protects real behavior. The [guard design policy](development/performance-gates.md#promoting-findings-into-checks)
covers false positives, meaningful tests, and justified local exceptions. Keep the assertion tied
to the user outcome when changing code or revising a rule.

Treat a large library as the normal case: paging/keyset queries rather than full materialization, bounded decode concurrency and caches, size-appropriate images, revision/orientation-aware keys and explicit cancellation. Release bitmaps, streams, model leases and jobs when their owner is gone. Background work yields to interactive work under the scheduler's policy; cancellation and process recovery must not lose or duplicate durable results.

For a changed hot path, record the appropriate benchmark or profiler evidence: frame distribution/jank, memory and allocations, time to useful content, query/decode/inference latency, and storage/battery impact where relevant. Use the budgets already specified in the design/architecture docs; do not invent impressive numbers. Use a physical device with the benchmark build type for performance claims and identify the device, OS, workload and build. A debug-device smoke test proves behavior, not target performance.

### AI must solve a task and keep the library trustworthy

Connect real models/results through the defined runtime and repository seams. Explain unavailable model packs and indexing readiness honestly. Search, People, segmentation and Wardrobe must lead to useful evidence-backed results, not arbitrary IDs, synthetic production samples or permanently empty streams masquerading as completion.

A declaration, downloaded pack, verified artifact, loadable native model, completed index and useful result are separate readiness states. Accepting setup must start the real permitted action or explain the specific blockage with a useful recovery. Missing/partial indexing must not appear as an empty successful search. Exercise the actual production DI/backend/repository path: fake-gateway tests alone cannot establish it.

An interactive AI operation must cancel promptly and recover cleanly; background indexing must obey consent, power, thermal and resource policies. Re-test policy changes during running work and after process restart. Show source photos, conservative person/item review and reversible corrections where specified. Judge model quality on representative images and failed cases as well as successful demos.

Follow the current privacy contract, including local-only telemetry and the exact generation upload boundary: garment cutouts plus the chosen reference when included, never original library photos. Keep disclosure clear and compact. Policy rejection, revoked access and missing input fail safely without silent uploads or fallback to a different provider. Generated-image presentation and export follow the canonical spec, including the no-visible-mark/no-embedded-metadata rule.

### The phone is the owner's, not the app's test bench

Device evidence is measured on the owner's daily phone, which keeps working as his phone between our sessions. Read device-global state freely (`settings get`, `dumpsys`, `pm path`); never modify it — no `settings put` in any namespace, no DND/zen, no notification or system toggles — outside the app's own sandboxed state. If verification genuinely needs a device-level change, propose it to the owner and let him decide; an invisible regression across the whole phone is never an acceptable testing convenience. (Incident: 18 November 2026, `heads_up_notifications_enabled=0` buried every heads-up notification for days; restored to `1`. Record: [AGENTS.md](../AGENTS.md).)

## The builder → verifier → fix loop

Latest [U35](development/user-intent-audit.md#u35) permits independent parallel feature builders and supersedes U24–U26's one-builder limit. Keep bounded ownership with non-overlapping paths/hunks, isolation where needed, agreed shared APIs and a coherent dependency freeze before compiling. Retain U25's batching of broader tests and U26's independent-review overlap. On the known low-memory shared host, only one Gradle invocation may run; reassess actual resources before relaxing that local constraint, and coordinate any isolated builds safely. Main orchestrates; fresh appropriate agents own bounded work where delegation is available, with equivalent independent human review when it is not. Every builder reads this document and the relevant contracts, preserves others' work, and returns a reviewable change with paths, production wiring, behavior, meaningful tests/evidence and remaining gaps. Compilation alone does not turn a placeholder into a completed feature.

When a useful batch is ready, an independent verification agent reviews the diff and runs the appropriate build/test/lint gates against that batch. Keep one Gradle invocation at a time in this workspace. Report separately: compilation, unit/integration tests, lint, visual/runtime behavior and device performance. Each report includes the exact command/build, outcome and scope; partial or interrupted runs remain incomplete.

Send specific failures to the responsible builder with a reproduction, failing assertion or screenshot and affected path. Fix the cause without weakening correct assertions or hiding the symptom. Run focused regression checks first, then the relevant integration gates. Repeat when evidence identifies a remaining defect; avoid redundant full runs when nothing changed. Commit verified changes in logical groups with their behavior/API docs, preserving unrelated work. Never push merely because a commit exists.

A batch is ready when its stated contracts work, applicable checks pass, the real user flow has been reviewed and material gaps are explicitly recorded. Keep unverified work distinguishable from verified work in handoffs. Ambitious quality is a reason to fix concrete defects and measure the result, not to claim perfection or endlessly restart design discovery.

## Latest user acceptance requirements

[U29](development/user-intent-audit.md#u29) reports that a delivered APK seemed unchanged, image setup did not begin downloading and Understand image now appeared ineffective. [U30](development/user-intent-audit.md#u30) reports no discoverable Settings entry and asks that all pages be connected with high UX, continuity and intuitiveness. These are user observations, not a diagnosed technical cause. They make real end-to-end outcomes the priority: reachable Settings, consent → actual download or actionable failure → verified load → durable understanding → useful source-backed result, and correct caller/Back restoration across connected pages. Screen presence and test counts do not establish completion.

For each changed task, review its real entry, production wiring/data source, useful result, cancel/error/retry behavior, partial/revoked permissions, concurrent/stale completion and restart recovery. Use focused meaningful behavior regressions and actual production-binding checks. Do not add tests for trivial reversible copy-only changes, mirror implementation with assertions, require a ritual RED/GREEN rerun, or repeat broad suites without a changed source or unresolved concern. Broader gates remain batched per the current workflow. Report what the specific evidence proves and what still requires an authorized device check.

[U27–U29](development/user-intent-audit.md#u27) require a fresh APK that works beyond one phone and an understandable changelog against the previous identified delivery. Tie every artifact to its exact source candidate, hash/package/version and limitations. Packaged ABIs and alignment do not establish all AI/runtime combinations, including 32-bit support. Maintain a concrete compatibility/flow qualification matrix; physical benchmark evidence is required for performance claims. Source HEAD, a tested dirty tree and an APK can differ: preserve that distinction, curate coherent verified dependencies and never claim clean/tested HEAD on evidence from a different working tree.

Keep diagnostics local, aggregate and content-free; pin model revision/hash/preprocessing/runtime contracts and record model/weight/data terms before enabling a shipping path. Old model cards and personal experiments do not clear distribution or prove current performance. Respect the spec's exact upload/reference/provider boundaries and license decisions. Preserve source evidence and the useful non-generative gallery/collage fallback.

The [workflow](development/workflow.md) defines bounded ownership, before-copies, scoped formatting, one Gradle owner, independent review/fix feedback, logical verified commits without assumed push permission, portable evidence and current handoffs. Preserve unrelated useful mixed work and unique recovery candidates. A local ignored log is not sufficient as the only durable evidence: record command, candidate, result scope and remaining limitations in tracked documentation or a portable evidence package. Latest U36 authorizes removing stale build logs and superseded pause/resume clutter once unique useful context is consolidated; retain the old migration ZIP, original brief, current requirements/history/evidence and unique recovery patches/candidate tests. [U33](development/user-intent-audit.md#u33) paused implementation; [U34](development/user-intent-audit.md#u34) authorizes documentation consolidation and does not resume it.

[U35](development/user-intent-audit.md#u35) also requests a short [new-agent handoff](../HANDOFF.md) carrying motivational user words, reading order, next work and parallel-feature instructions. It omits the prior agent's usage restrictions. Relevant taste/UI/UX skills inform native Kotlin/Compose decisions; web-specific HTML/JS/CSS/scaffolding instructions do not change the platform. The current phase remains documentation and handoff, not resumed app implementation.

For [U36 cleanup](development/user-intent-audit.md#u36), maintain project-state, roadmap, HANDOFF and the portable verification ledger rather than creating more dated pause/resume archives. Cleanup does not authorize deleting useful source, tests, tools or irreplaceable recovery information merely because it is old or uncommitted, and does not resume app implementation.
