# EmbeddingGemma 2 acceleration delivery and evidence

> **Historical delivery record.** Current authority is
> [`research/embedding-acceleration/`](../research/embedding-acceleration/README.md): state → config →
> failures. The per-session cosine qualification and CPU-default behaviour described below were
> superseded by persisted qualification and the merged GPU space on 16 November; read this for the
> 13 November evidence, not for the current setting.

Date: 13 November 2026. Source: shared dirty tree on `cf3a764d4e4fd631c30119f027198f800b455d29`.
This note covers the acceleration work; the later real-photo search investigation is a separate
ongoing scope. Existing unrelated changes were retained. No release or push was performed.

## Delivered behavior

- Default Auto chooses the portable 440M model on GPU where supported, with CPU recovery. An
  explicit saved CPU choice still wins. Text and image backends are resolved separately.
- Arm64 Tensor G5/G6 on Android 16+ additionally download their exact official 440M AOT TPU
  artifact in Search. Both portable and targeted weights remain available. This is not TPU
  enablement for Tensor G4 or delivery of Qualcomm/MediaTek proprietary runtime dependencies.
- NPU admission validates exact SoC, vendor, Android/ABI and matching packaged dispatch library.
  A verified catalog identity supplies missing target metadata in official AOT containers; a
  matching filename is insufficient. Failed AOT execution switches files before CPU recovery.
- Initial accelerated text/image outputs are compared with portable CPU at full width and the
  indexed leading 256 dimensions, each with cosine >=0.995. Empty/zero/non-finite outputs fail.
  Rejected accelerators stay rejected across residency reopen for the same request. Qualification
  and recovery never deliberately keep two native engines alive.
- GPU/NPU quanta request their actual accelerator lane, rather than pretending GPU work can be
  admitted as CPU. Bulk image preparation uses a rendezvous prefetch: at most one future image,
  ordered results/WAL writes, cancellation/checkpoint cleanup before lease release.
- Cold image qualification has its own cost key. Recording its CPU baseline and reinitialization
  as ordinary warm inference previously made the governor reject every later image. Warm timing
  now learns independently. The compute watchdog does not bound initialization or cold qualification.
- Interactive model loads obey class admission rather than requiring a background bulk window.
  A full scheduler run exposed that pre-existing load-rule defect. The face-consent simulation
  fixture also needed registered fake face models before its DAG could resume those streams.
- OOM while preparing a CPU reference, restoring acceleration, or opening a fallback CPU engine
  leaves a recoverable slot instead of an eternally Hot slot with a missing engine.

Implementation: `SemanticAccelerators.kt`, `EmbeddingBackend.kt`, `Slots.kt`, `ModelSlot.kt`, the
model catalog, host probe/default, `EmbeddingPrefetch.kt`, `EmbeddingLanes.kt`,
`EmbeddingCostKeys.kt`, semantic executors, and `Conductor.kt`. Google Tensor runtime libraries use
the official 2.3.0 Maven dependency. Native extraction is enabled for dispatch-by-directory loading.

## Verification

The initial behavioral RED run executed 30 tests with 17 expected failures. Later regressions
reproduced incorrect stored-prefix qualification, repeated rejected-TPU loading, memory-recovery
holes and cold-cost poisoning before the corresponding fixes. Assertions were preserved; two
coroutine checkpoint tests were corrected to compare type/message rather than object identity,
because coroutine stacktrace recovery can copy exceptions.

Final scope before the subsequent search diagnostic hook:

| Suite | Tests | Failures/errors/skips |
|---|---:|---:|
| `:core:ml:testDebugUnitTest` | 156 | 0 / 0 / 0 |
| `:core:ml-scheduler:test` | 70 | 0 / 0 / 0 |
| `:app:testDebugUnitTest` | 103 | 0 / 0 / 0 |
| Total | 329 | 0 / 0 / 0 |

Reproduce with the repository Android environment and one Gradle process:

```powershell
. ./tools/android-env.ps1
./gradlew.bat :core:ml:testDebugUnitTest :core:ml-scheduler:test :app:assembleDebug :app:testDebugUnitTest :app:lintDebug '-Pkotlin.compiler.execution.strategy=in-process' --no-daemon --max-workers=2 --console=plain
```

Compilation, tests and APK assembly succeeded. The combined command exits nonzero because
`:app:lintDebug` still reports three pre-existing errors and 123 warnings: notification permission
handling in `MlNotifications.kt`, configuration-aware snackbar resource access in
`AiAwakeningLayer.kt`, and a composition-time initial StateFlow read in `AiRows.kt`. The newly
introduced SoC API guard lint error was fixed; do not suppress the remaining checks or report lint
as green. Focused Kotlin formatting and diff whitespace checks were performed.

APK before the later debug-only search hook: `app/build/outputs/apk/debug/app-debug.apk`,
203,694,197 bytes, SHA-256 `c94190b06d97bffa55b6dc03c3890e1229ac0df504053e81867c5dda50612d4d`.
It contains the Google Tensor dispatch/compiler libraries. Installation on Pixel 9 succeeded.
The later diagnostic APK is a different artifact and is not covered by this SHA.

## Pixel 9 observations

Device: Pixel 9 / tokay, serial `51031VDAQ0008S`, Tensor G4, API 37, arm64. The app selected Auto
with GPU for text and vision, and completed real image embeddings with 768-D output. The portable
model remains the correct path: the mere presence of the Tensor dispatch library does not make a
G4 phone eligible for G5/G6 compiled bytes.

- Initial installed-engine bake-off on three identical inputs: CPU 16,622 ms/photo, GPU 2,250
  ms/photo, approximately 7.4x for those measured inference calls. CPU/GPU prefix cosines were
  .9973/.9965/.9970. The debug diagnostic's extra mean >=.999 criterion failed; every sample
  passed the architecture's >=.995 per-vector criterion. Do not hide the stricter diagnostic result.
- The new automatic path passed initial text parity: full .99963885, stored-prefix .99969313.
  One observed image passed full .99613631, stored-prefix .99675057.
- Cold checks are material: observed text qualification 6.3–10.8 seconds and image qualification
  16.1–23.2 seconds, separate from ordinary inference. After cold-cost isolation, multiple later
  images progressed, rather than stopping after the first.
- A captured later log sample paired 25 warm image invokes/completions averaging about 951 ms.
  These are different photos from the paired bake-off and cannot establish a 17x speedup. They
  are debug-build smoke observations, not a benchmark-build thermal or full-index measurement.

No physical G5/G6 TPU inference, 30-minute sustained thermal run, full 23k index, held-out semantic
retrieval-quality evaluation, or broad device compatibility claim is established by this session.
Numeric compatibility checks are safeguards, not proof that search finds the user's intended image.

## Follow-up ownership

The user subsequently reported irrelevant results for "black tshirt". The search agent owns a
separate local real-photo experiment and debug-only vector-dump hook. Keep its findings and final
artifact identity separate from the acceleration smoke evidence above. No private photo or DB
should be committed. See `docs/development/semantic-search-debug-2026-11-13.md` when available.

Face experiments and Google Gallery reverse engineering are documented separately; none of the
small public-image experiments proves exponential accuracy improvement or Google Photos parity.
