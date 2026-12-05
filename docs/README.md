# Luma docs

This is the project's memory. The README is the front door; these documents are what keeps the
work honest after the chat is gone.

## Start here

| Document | What it answers |
|---|---|
| [Start here](start-here.md) | The five-minute orientation: product, current state and the next task |
| [Project state](project-state.md) | What is committed, installed, measured and still open |
| [Roadmap](roadmap.md) | What the current priority actually is |
| [Open work](development/open-work.md) | The live queue of things that are not done |
| [Verification ledger](development/verification-ledger.md) | What was run, on what, and what it proved |

## Product and design

| Document | What it answers |
|---|---|
| [Specification](spec.md) | The product contract; wins when documents disagree |
| [Brief](brief.md) | The original intent, kept verbatim |
| [Decisions](decisions.md) | Why the product looks and behaves the way it does |
| [Design system](design-system.md) | Tokens, components and surface rules |
| [Motion](design/motion.md) | The lens language: springs, arrival, reduced motion |
| [Design docs](design/) | First run, Settings, viewer details, notifications, edge states, adaptive layouts |
| [Design mocks](../design/mocks) | The 21-screen visual direction |

## Implementation

| Document | What it answers |
|---|---|
| [Feature docs](features/) | One note per module: what it does, how it works, how to extend it |
| [Architecture](architecture/) | ML runtime, telemetry, generation, performance and root navigation |
| [Screen specs](screen-specs/) | The machine-readable screen index and contracts |
| [Research](research/) | Completed studies and evidence; not product source |

## Working on it

| Document | What it answers |
|---|---|
| [AGENTS.md](../AGENTS.md) | The operating contract and current authorization |
| [Workflow](development/workflow.md) | Branches, verification, commits and the shared-host rules |
| [Quality standard](quality-standard.md) | What "done" means here |
| [Windows guide](development/windows.md) | JDK, SDK, Gradle and the local toolchain |
| [Performance gates](development/performance-gates.md) | The checks that fail a bad frame-time change |
| [History](history/README.md) | Where retained provenance lives |

## Dated plans and reports

The `development/` and `superpowers/` folders carry dated work: session records, handoffs,
experiments and plans. They are useful evidence, not current instructions unless the maintained
docs link to them as current.

If you are new, read [start-here.md](start-here.md), then the feature doc for the part you want to
touch. Do not start by reading the whole tree.
