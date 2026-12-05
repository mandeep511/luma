# Gallery motion, memories and freshness implementation plan

Goal: ship the approved native motion/memories direction and fix demonstrated freshness delays.
Spec: ../specs/2026-12-03-motion-memories-design.md

Work on main per AGENTS.md. Preserve all existing dirty edits. One Gradle process at a time,
owned-file formatting only. No physical device interaction until an uncontested window exists.
Each lane reads Gallery Taste and quality-standard.md. Use focused regression tests before fixes.

## 1. Root motion (motion worker)
- Own navigation root activation/transition wiring, root scaffold and arrival primitive, root
  screen body seams in All/Folders/Explore, and focused motion tests/docs.
- Add regression coverage for initial/restored display at rest, user switch activation, reselect,
  child return, reduced movement and interrupted transitions.
- Implement explicit activation reason; apply body-only drawing transforms with stationary header.
- Preserve direct gesture tracking, page state, existing viewer flights and directional Search.
- Report owned files and test selectors; parent runs Gradle centrally.

## 2. Photographic memories (memories worker)
- Own feature/memories, its tests and feature doc. Do not edit app navigation or All source.
- Replace anniversary-only entry with reusable bounded photographic shelf, individual story
  actions and See all callback. Keep backwards-compatible call defaults or report required wiring.
- Improve page hierarchy and copy; preserve edits/suppression. Add user-initiated Share photo via
  existing sharing seam if locally available; report required app wiring otherwise.
- Cover mapping/privacy/empty-state regressions; provide screenshot selectors and parent wiring.

## 3. Freshness (parent)
- Own core/data sync and core/media observer, relevant sync tests/docs. Trace latency; reproduce
  scheduler starvation and metadata lock contention with focused tests.
- Replace unbounded quiet-period scheduling with bounded coalescing; preempt enrichment at safe
  batch boundaries without dropping trailing events or breaking grant semantics.
- Coordinate any All insert-publication change with motion worker rather than concurrent edits.

## 4. Integration and verification (parent, then independent reviewer)
- Wire shelf page/story callbacks after motion lane freezes navigation.
- Run failing/passing focused tests per lane, compile affected modules, assemble APK and scoped
  lint if feasible. Avoid duplicate broad reruns without a new reason.
- Review shared motion ownership, privacy removal precedence, stale bounds, late provider events,
  partial grants and camera bursts. Resolve actionable findings.
- Reconcile spec/motion/feature documentation. Report exact build/test/runtime/performance limits.

## Status (3 December 2026, after integration)

- Explore: the duplicate photographic shelf is removed. One `MemoriesExploreEntry` row is the page
  door; All alone owns the shelf. Verified on device and in the emulator capture.
- Root swipe: `Modifier.rootSwipeGuard()` claims horizontal drags over All's scrolling header and the
  shelf. Device-verified that the header, cards and gap no longer page, while the timeline still
  does. `RootSwipeGuardTest` pins both sides.
- Root titles: removed from All / Folders / Explore in favour of `LumaRootBar` (real count or
  actions). Decision D40; spec, feature docs, design/memories docs and automation tags reconciled.
- Freshness: bounded observer coalescing (250ms, trailing retained), EXIF preemption, resume
  reconciliation and anchor-preserving insert publication are implemented and covered by
  `MediaSyncSignalsTest`, `SourceSyncerTest` and `TimelinePublicationTest`.
- Memories: shared shelf, varied page, user titles, complete type switches, previous/next and Share
  photo are implemented; 71 module tests pass.
- Evidence: `:app:assembleDebug` green; All 145, Folders 107, Search 107, focused designsystem 18,
  memories 71, data sync 11 - all 0 failures. `:app:lintDebug` was green (0 errors) before the
  title-only layout change; the post-title rerun collided with another Gradle invocation and its
  partial report had 0 errors, so that gate is still owed alone. The physical phone was disconnected
  after the guard build, so the title APK is installed on the emulator only. No frame-performance
  claim is made here.
