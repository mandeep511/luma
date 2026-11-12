# Model packs

The catalog and downloader live in `core/ml/.../models/ModelPacks.kt`. See [ML runtime](ml.md) for inference scheduling and [the runtime architecture](../architecture/ml-runtime.md) for the download contract.

## Availability and readiness

Search downloads the exact pinned EmbeddingGemma 2 text+vision 440M LiteRT-LM artifact: revision `e301f74d5551b0c2641bd5cb4652a76239d5c5f8`, 387,710,976 bytes, SHA-256 `92dcbea108899e5d6e30d919b0744f90d9967e80c67a4ab5503ac16d54f62eb0`. Its semantic slot requires only this artifact. Unpublished YOLO26n does not block semantic readiness.

MagicTouch is pinned (11 November 2026) to the immutable versioned MediaPipe path, never `/latest/`: `https://storage.googleapis.com/mediapipe-models/interactive_segmenter_v2/magic_touch/int8/1/interactive_segmentation.task`, 30,525,312 bytes, SHA-256 `38431bc66b883404e8397f74c3579404315b9b52b04a46c6346fe906a7309b03`. The editing pack is therefore fully published: EdgeTAM encoder/decoder + data, BiRefNet_lite fp16 and MagicTouch. No weights are committed.

The dead 5.5 MB YOLO placeholder (`ModelCatalog.ObjectDetector`, `url = null`) and the unused legacy `Yolo26Detector` slot were removed on 11 November 2026: nothing instantiated the slot, and the shipped objects pack is `RfDetrPins.pack`. The model decision's "replace it, do not keep a placeholder" item is closed.

`ModelPack.totalBytes` counts pinned downloadable artifacts only. Completion means all pinned artifacts in that pack have matching size and verification markers, with at least one pinned artifact present. It does not certify unavailable optional slots or successful model initialization/inference.

`ModelPackManager.snapshot(pack)` provides disk evidence: verified files plus bounded partial byte counts, actual downloadable total, readiness, and unavailable filenames. Call it on an I/O dispatcher and publish coarse updates. A complete partial file can report all bytes received while `ready` remains false; UI must not translate byte equality alone into model readiness. `FileSlot.diskLevel()` checks each slot's own files independently.

The [publisher card](https://huggingface.co/litert-community/embeddinggemma-2-text-vision-440m-litert-lm), checked 11 October 2026, describes the 440M text/image model and lists Apache-2.0. This card check does not establish device download, inference quality or measured app performance. The exact immutable artifact URL/hash still must be verified by the downloader on the device.

## Download and repair

`ModelDownloadWorker.enqueue(context, "search", allowMetered = false)` returns the WorkManager `Operation` for unique work named `luma-model-search`; its `result` acknowledges the durable enqueue. `request(packId, allowMetered)` builds the same input/constraints/backoff for the app transport and request tests. Downloads require available storage and Wi-Fi by default, without a charger constraint (the first full index retains its separate charger gate). Metered networking needs an explicit user choice. Enqueue follows approved consent, never opening a page alone. Partial files support HTTP range resume; final files receive a marker only after size and SHA-256 verification. WorkManager success does not imply a model has loaded.

A `.part` left at the exact pinned size is SHA-256 checked locally and atomically published without opening HTTP. A full partial with a bad hash or any oversized partial is deleted and returns `Corrupt`; `ModelDownloadWorker` maps that result to `Result.retry()`, so the next attempt starts without a range. A rejected shorter HTTP range (416) follows the same cleanup path instead of retrying the same offset forever. Cleanup failure returns an explicit network/storage error and never publishes or opens a bad range. Ordinary shorter partials retain range resume; servers that ignore ranges restart from zero.

Local recovery checks cancellation while hashing and before publication. It retains the verified partial if rename fails, allowing another local publish attempt. Download and recovery run on the worker/background lane; callers must keep disk work off main.

Diagnostics full `rehash` invalidates the trusted marker when bytes or size do not match, making that artifact eligible for download repair. Failed hash checks must never leave corrupted bytes trusted by the cheap readiness path. Downloaded storage and inference initialization are separate states.

## Verification

`ModelPackManagerTest` covers file/marker verification, unavailable artifacts, semantic readiness independent of unpublished YOLO, honest byte totals, complete partial files remaining unverified, and diagnostics invalidating corrupt markers. `magicTouchUsesTheImmutableVersionedPath` pins the exact `int8/1/` URL, 30,525,312 bytes and SHA-256, and rejects any `/latest/` path. `ModelPackSpecsTest.editingPackIsPublishedNowThatMagicTouchIsPinned` keeps the Settings row in step with the catalog. `ModelPackDownloadRecoveryTest` adds tiny temporary-file/fake-HTTP regressions for full-partial recovery, corrupt/oversized cleanup and clean retry, shorter resume, ignored/rejected ranges, cancellation, failed publication and whole-file hashing. Its internal constructor seam preserves the production `ModelPackManager(root)` entry point and real pinned catalog.

On 26 October 2026, controlled execution against the old downloader with fixture seams produced 10 tests and six expected failures; the original source was restored byte-for-byte before applying the fix. The formatted candidate passed the complete `:core:ml:testDebugUnitTest` suite: 27 tests (10 recovery, eight manager, two geometry and seven vector), zero failures/errors/skips. `:core:ml:compileDebugKotlin` and `:core:ml:lintDebug` passed in the same invocation; lint reported zero errors and 10 warnings in existing module code. The exact existing `ModelsTest.kt` was subsequently scoped-formatted; only wrapping and an optional trailing comma changed, with behavior preserved.

These tests use no real model artifact or network. They establish downloader/readiness behavior, not device inference, whole-app readiness, measured performance or real provider download qualification.
