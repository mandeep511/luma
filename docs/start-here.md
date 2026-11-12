# Start here: continue Gallery without chat

**Implementation is active.** The working tree is clean and the current checkpoint is the
12–13 November interaction pass. The AI wave (`faad4c6`) and the interaction fixes
(`c710469`…`c268b8f`: long-press, whole-frame thumbnails, id-anchored pager, selection/expand
viewer, video letterbox) are committed; the app assembles, the focused suites pass, and an emulator
walk recorded 68 screenshots with no app crash or ANR. Open: the 30-minute background-index run on a
physical phone, GPU parity, the full 23k index, post-RGB face quality, result relevance, a signed
multi-device APK, lint and benchmarks. See [project state](project-state.md) for exact limits and
[the interaction audit](development/ux-audit-2026-11-12.md) for what the last pass found.

For the short copy-ready continuation brief, use [HANDOFF.md](../HANDOFF.md).

## First five minutes

1. Read [project state](project-state.md): what is committed, what the delivered APK contains and what remains unverified. The tree is clean; only the git-ignored `validation/` evidence lives outside it.
2. Read the [roadmap](roadmap.md): the next bounded task and the ordered open work. The current lanes are (a) proving background indexing in a 30+ minute away run (the freezer fix is in), (b) GPU parity for embeddings after the LiteRT-LM/OpenCL plumbing fix, (c) face quality after the ArcFace RGB correction, and (d) device-checking the interaction pass on real photos.
3. Read [AGENTS.md](../AGENTS.md), the [workflow](development/workflow.md) and [craftsmanship standard](quality-standard.md) before changing anything. Check current Git state and preserve other people's work.

The pre-consolidation baseline `591490c` is historical; the AI wave and the interaction pass are committed on top of `2e02172`. A clean clone of `HEAD` does reproduce the current source. Follow the [curation and verification rules](development/workflow.md) and keep commits in verified logical groups.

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
