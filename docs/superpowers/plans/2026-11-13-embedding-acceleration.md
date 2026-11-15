# Embedding acceleration implementation plan

> Execute the approved research proposal using bounded workers and one shared Gradle invocation at a time.

**Goal:** Automatically use official EmbeddingGemma 2 hardware acceleration where compatible, retain a verified portable fallback, and evaluate face accuracy with reproducible experiments.

**Architecture:** Keep the existing 440M semantic slot and artifact downloader. Add device-specific official 440M TPU artifacts alongside the portable bundle in the same search pack. Reject incompatible vendor/SoC/OS combinations. Validate initial accelerated outputs against portable CPU outputs before trusting a session. Overlap bounded image preparation and inference through the existing scheduler.

**Spec:** `docs/research/embedding-acceleration-face-accuracy-2026-11-13.md`, followed by the user's explicit instruction to implement on 13 November.

## Constraints and ownership

- Preserve pre-existing dirty source changes. Parent owns ModelPacks, Slots, MlHost, dependencies and docs. Backend worker owns EmbeddingBackend and its tests. Pipeline worker owns semantic bulk loop/helper/tests. Artifact worker owns new device-selection file/tests. Face experiment worker owns new experiment scripts and report only.
- Keep user images local; no uploads. Model weights stay out of Git. Use pinned publisher revisions and hashes.
- One Gradle process; parent coordinates red/green tests and device work.
- Keep UI, consent, charger, thermal, bounded-memory and native-call lifecycle contracts.

## Tasks

- [ ] Add tests for wrong SoC/vendor/OS rejection and capability-safe fallback; observe failure; implement resolver changes.
- [ ] Add exact official artifact pins and deterministic device selection tests, then wire targeted downloads and runtime libraries.
- [ ] Test targeted-engine failure and numeric drift; select portable file during fallback and protect index output validity. Enable automatic selection by default.
- [ ] Test bounded preparation/inference overlap, cancellation, order and decode failure; wire through admitted scheduler quanta.
- [ ] Run scoped ML/app suites and assemble; inspect APK runtime libraries; install on available Pixel 9 and exercise real GPU inference/parity.
- [ ] Run feasible local face model/preprocessing experiments; report measured results separately from expected identity accuracy.
- [ ] Independent source review, fix findings, update feature docs and verification evidence.

## Review focus

Wrong model for device; missing vendor runtimes; NPU-only file incorrectly opened on CPU; native timeout racing teardown; non-finite or numerically divergent vectors; model-space mixing; cancellation leaking prepared images; unbounded decode backlog; accelerators contending with UI; third-party weight terms mistaken for source-code terms.
