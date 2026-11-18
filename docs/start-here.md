# Start here: continue Gallery without chat

**Implementation is active.** `main` (through `d1a3fe0`, catalog schema 10) carries the 16 November
GPU-space merge, the consolidated wave (`a397450`), and the 18–19 November passes: the clean People
regroup (`ccd2b7d`, device-qualified), the coverage-popup truth fix (`c6a40c2`), the W9 certify fix
(`948de76`, device-proven), and the delete-reseed healing (`74897ff`, device-proven). One pinned
embedding space is the runtime contract, and the GPU path has device evidence (Pixel 9: 32–50
images/min, query during the drain 0.3–1.0 s). Open: the bigger agent's People-convergence /
cutout / GPU-share lane (behind the owner's labelling session), the W-defect queue in
[open work](development/open-work.md), the full 23k index, the labelled retrieval gate, the
30-minute away drain, a signed multi-device APK, lint and benchmarks. Read
[project state](project-state.md) for exact limits; [the intent audit](development/user-intent-audit.md)
carries the owner's words and their disposition.

For the short copy-ready continuation brief, use [HANDOFF.md](../HANDOFF.md).

## First five minutes

1. Read [project state](project-state.md) and the [open-work queue](development/open-work.md): what
   changed, what is committed, and what remains unverified — the queue is the single live list of
   what is not done.
2. Read [AGENTS.md](../AGENTS.md), the [taste skill](../.agents/skills/taste/SKILL.md) (required before
   non-trivial work), the [workflow](development/workflow.md) and the
   [craftsmanship standard](quality-standard.md) before changing anything. The current operating
   model is owner-coordinated: a bigger agent owns People convergence, cutouts and cross-feature GPU
   sharing; smaller lanes stand down while it works.
3. Check current Git state and preserve other people's work. Follow the
   [curation and verification rules](development/workflow.md) and keep commits in verified logical
   groups on `main`, the default integration point.

A clean clone of `HEAD` reproduces the current source. Historical evidence names older HEADs
(`591490c`, `2e02172`, `faad4c6`, `35f24f3`); treat any document narrating them as current as
stale.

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

Follow the current lane in [HANDOFF.md](../HANDOFF.md) rather than rebuilding delivered work (the
Settings AI adapter, durable Search setup and the merged GPU-space runtime are in place). The latest
user instruction (U35) permits multiple independent feature builders in parallel, each with clear
file ownership, dependency coordination and isolation for overlapping work. Review frozen batches
independently and batch broader checks. On this low-memory Windows host, keep one Gradle invocation
at a time. Use the [taste skill](../.agents/skills/taste/SKILL.md) for native Kotlin/Compose work;
ignore its inapplicable web directions. Record exact scope, outcome and limitations separately for
compilation, tests, lint, runtime/visual checks and physical performance.

The 26 October evidence (36 focused AI setup tests, a separate 12-test Settings access scope) is
historical scoping, recorded in the [verification ledger](development/verification-ledger.md); the
Settings AI adapter and the Viewer whole-image action have since been delivered within their
bounded scope.
