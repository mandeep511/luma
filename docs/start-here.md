# Start here: continue Gallery without chat

**Implementation is active again (11 November 2026).** The 10 November documentation pause ended
when the user resumed feature work; the first device-qualified integration pass is recorded in the
[session record](development/session-2026-11-11.md). The current checkpoint is the 11 November
on-device pass: Settings AI/readiness, Explore→Collections, Viewer understanding, central insets,
natural Back, truthful Coverage, and a working CPU search index (42+ images embedded). Full tests,
lint, the full 13.7k index, result relevance, GPU/AI Core, progress UX and model management remain
open. See [project state](project-state.md) for exact limits.

For the short copy-ready continuation brief, use [HANDOFF.md](../HANDOFF.md).

## First five minutes

1. Read [project state](project-state.md): what is committed, what is only in the saved working tree, what the delivered APK contains and what remains unverified.
2. Read the [roadmap](roadmap.md): the next bounded task and the ordered open work. The current lanes are (a) the cached-app freezer blocking background indexing, (b) GPU parity for embeddings after the LiteRT-LM/OpenCL plumbing fix, and (c) face quality after the ArcFace RGB correction.
3. Read [AGENTS.md](../AGENTS.md), the [workflow](development/workflow.md) and [craftsmanship standard](quality-standard.md) before changing anything. Check current Git state and preserve other people's work.

The tested working tree contains substantial integration absent from the pre-consolidation source baseline `591490c`. A clean clone of that baseline does not reproduce the latest APK. Do not discard the dirty baseline or stage it wholesale; use the [curation and verification rules](development/workflow.md).

## Understand the product before changing it

Gallery aims to make a scattered personal library feel within reach through speed, continuity and carefully placed intelligence. Read the [original brief](brief.md), preserved verbatim, then the [canonical specification](spec.md). The brief's model ideas are motivation; later researched product, model and privacy decisions define implementation.

The approved direction is **pearl light + Umber night**, with photos carrying the color, compact root navigation, clear primary/utility hierarchy and editorial titles. Motion follows the [lens language](design/motion.md): weighted, damped, interruptible, with direct manipulation and reduced-motion support. Every flow preserves photo/date/selection/scroll context and earns its controls' space.

| Go deeper for… | Read |
|---|---|
| Why choices were made | [Decisions](decisions.md) and [completed specialist research](research/) |
| Screen coverage and edge cases | [Screen index](screen-specs/screen-index.json), [screen contracts](screen-specs/pearl-screen-contracts.json), [design docs](design/) |
| Visual references | [Approved screen mocks](../design/mocks/), [component boards](../design/system/), [tokens](design-tokens.md), [design system](design-system.md) |
| Runtime, privacy and performance architecture | [Architecture docs](architecture/) and [performance audit](architecture/performance-audit.md) |
| A particular module | [Feature docs](features/), then its affected source and tests |
| Windows preparation and prior environment evidence | [Windows guide](development/windows.md) |

Research, model selection, mocks and prototypes already exist. Reopen discovery only for a concrete unresolved question or a new authorized product change. Prototypes simulate interactions and cannot prove native behavior. The charcoal archive is obsolete.

## Know which document answers which question

| Question | Authority |
|---|---|
| What should the product do? | [Specification](spec.md), its linked design/architecture contracts, then mocks and component boards |
| What is actually implemented and verified? | [Project state](project-state.md), [verification ledger](development/verification-ledger.md), exact scoped artifacts/source |
| What is next? | [Roadmap](roadmap.md) and its current bounded handoff |
| How may we work? | Latest explicit user instruction, [AGENTS.md](../AGENTS.md), [workflow](development/workflow.md), [quality standard](quality-standard.md) |
| Where is retained instruction provenance? | [History guide](history/README.md) and [user-message audit](development/user-intent-audit.md) |

Desired specifications do not establish completion. An old plan's imperative wording does not resume work or override newer instructions. The maintained documents carry policy, state, scoped verification and the next task without chat, old logs or superseded checkpoint files. The latest cleanup instruction permits retiring stale build logs and pause/resume material after consolidation while protecting the original transfer ZIP; see [retained provenance](history/README.md).

## Continue safely when implementation resumes

Follow the Settings AI adapter handoff rather than rebuilding the already implemented durable Search setup. The latest user instruction (U35) permits multiple independent feature builders in parallel, each with clear file ownership, dependency coordination and isolation for overlapping work. Review frozen batches independently and batch broader checks. On this low-memory Windows host, keep one Gradle invocation at a time. Use relevant design/taste/UX skills for native Kotlin/Compose; ignore their inapplicable HTML, JavaScript and web-scaffolding directions. Record exact scope, outcome and limitations separately for compilation, tests, lint, runtime/visual checks and physical performance.

The 26 October evidence includes **36 focused AI setup tests** and a separate **12-test Settings access scope**. These are saved scoped results, not a whole-app or 10 November validation. The real Settings AI adapter and Viewer whole-image action remain open. See [project state](project-state.md) for the exact artifact identity and limits.
