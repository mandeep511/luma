# Gallery

Gallery is a native Android gallery being built as a photographic instrument: immediately responsive, spatially predictable and quietly intelligent. The goal is a beautifully crafted, memory-frugal library with useful on-device search, People, editing and Wardrobe features. Product name: **Gallery**; internal codename/package prefix: Luma (`app.luma.*`), application ID `app.luma.gallery`.

**Integration is unfinished. Implementation remains paused after the 26 October 2026 APK delivery; the 10 November work consolidates documentation and removes stale logs/checkpoints.** Read [Start here](docs/start-here.md) to understand the product, evidence, operating rules and next bounded task without chat history.

## Read by purpose

| Need | Entry point |
|---|---|
| Give a new agent a short continuation brief | [HANDOFF.md](HANDOFF.md) |
| Join or continue the project | [Start here](docs/start-here.md) |
| Know what actually works and what remains open | [Project state](docs/project-state.md) and [roadmap](docs/roadmap.md) |
| Work with the required taste, robustness and verification loop | [AGENTS.md](AGENTS.md), [craftsmanship standard](docs/quality-standard.md), [workflow](docs/development/workflow.md) |
| Understand the approved product and design | [Specification](docs/spec.md), [original brief](docs/brief.md), [design decisions](docs/decisions.md) |
| Prepare a Windows build environment | [Windows guide](docs/development/windows.md) |
| Find retained source provenance | [History guide](docs/history/README.md) |

## Product and implementation

The approved visual direction is pearl light and Umber night, with editorial serif titles, restrained bronze and the weighted, interruptible [lens motion language](docs/design/motion.md). Root browsing is All / Folders / Explore with a separate AI Search action. Continuity preserves the photo, date, selection and scroll position across tasks. Gestures never wait for inference; operations are reversible; AI results carry source evidence.

Kotlin and Jetpack Compose provide the native UI; Room/SQLite, Paging and bounded image loading support the catalog; MediaStore/SAF provide storage access; LiteRT and a separate `:ml` process support on-device models. Native feature implementations and infrastructure exist, with integration and real AI/result qualification still open. Model research and design discovery are already documented; start from those decisions rather than repeating discovery.

The latest delivered APK includes Settings access and durable Search setup. It does **not** establish completed AI, whole-app quality, device compatibility or performance targets. Important tested integration remains uncommitted: a fresh clone of the pre-consolidation source baseline `591490c` will not recreate that APK. [Project state](docs/project-state.md) distinguishes committed source, saved working-tree changes, packaged artifacts and evidence.

## Repository map

| Path | Responsibility |
|---|---|
| `docs/spec.md`, `docs/design/`, `docs/architecture/` | Desired product contracts and architecture |
| `docs/design-tokens.md`, `docs/design-system.md`, `docs/screen-specs/` | Semantic tokens, components, screen inventory and contracts |
| `docs/features/`, `docs/research/`, `docs/decisions.md` | Implementation notes, completed research and rationale |
| `design/mocks/`, `design/system/` | Approved screen PNGs and component boards |
| `design/prototype/`, `design/explorations/` | Reference prototypes with simulated behavior; not the native app |
| `app/`, `core/`, `feature/`, `build-logic/` | Application, shared infrastructure, features and Gradle conventions |
| `baselineprofile/`, `benchmark/`, `ml/` | Performance tooling and model experiments/registry |
| `docs/history/`, `docs/development/` | Provenance, current workflow, scoped handoffs and verification evidence |

The old charcoal review in `design/archive/` is superseded. The specification and its linked design contracts take precedence over raster references. Large design/model files use Git LFS; weights keep their own licenses. The repository is intended to become open source at v0.1; its project license remains undecided. Release signing is not configured, and the delivered debug APK is not a production release.

Build commands and host paths are in the [Windows guide](docs/development/windows.md). Performance claims require a physical device and benchmark build; Pixel 9 qualification is deferred. Preview the existing design explorations, if needed, with `python -m http.server 8765 --directory design/explorations` from the checkout root, then open a section such as `/motion/`. The self-contained 21-screen mock is `design/prototype/end-to-end-mock.html`; avoid reading its embedded images wholesale.
