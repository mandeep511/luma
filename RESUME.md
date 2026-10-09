# Resume notes

Working notes for continuing on another machine. Updated as phases finish.

## Current phase: UI first
The UI is being built in Kotlin/Compose with fake data, verified with Roborazzi renders. App wiring and real data integration happen later, on the local machine with the Pixel 9.

## Must continue next (after the UI phase)
1. **AI runtime: not started, must be built.** The design is complete in `docs/architecture/ml-runtime.md`. The plan:
   - `:core:ml-scheduler`, a pure-JVM module (add it to `settings.gradle.kts`): scheduler, governor, residency manager, progress ledger, fake-model harness, public `Ml` API.
   - `:core:ml`: the separate `:ml` process service (AIDL), the WorkManager indexing worker, the shared-memory image handoff.
   - Model integrations: EmbeddingGemma 2, YOLO26, EdgeTAM, InsightFace.
   - Start with the fake-workload simulation tests (M0–M1).
2. App wiring: routes and DI for all features in `:app`. Feature agents left wiring notes in their reports and commits.
3. Real data integration for the viewer, editor, settings and onboarding (each currently uses interfaces and fakes).
4. On-device work on the Pixel 9: macrobenchmarks, baseline profiles, model latency (GPU and Tensor NPU).
