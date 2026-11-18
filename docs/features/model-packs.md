# Model packs

The catalog and downloader live in `core/ml/.../models/ModelPacks.kt`. See [ML runtime](ml.md) for inference scheduling and [the runtime architecture](../architecture/ml-runtime.md) for the download contract.

## Availability and readiness

Search downloads the exact pinned EmbeddingGemma 2 text+vision 440M LiteRT-LM artifact: revision `e301f74d5551b0c2641bd5cb4652a76239d5c5f8`, 387,710,976 bytes, SHA-256 `92dcbea108899e5d6e30d919b0744f90d9967e80c67a4ab5503ac16d54f62eb0`. Its semantic slot requires only this artifact. Unpublished YOLO26n does not block semantic readiness.

On arm64 Tensor G5/G6 with Android API 36+, the Search pack also includes the matching official
440M TPU file from revision `538e6574db281b4fe17993a3212f10c73bd678c6`. Pins live in
`SemanticAccelerators.kt`: G5 is 559,418,036 bytes (`96cdbae7...e818d758`), G6 is 513,166,004 bytes
(`40e98aee...a910668`). Unsupported devices download only the portable bundle. The slot can continue
using portable weights before the optional targeted file verifies. Pack progress/total includes all
selected files, and deleting Search deletes both targeted and portable artifacts.

The Google Tensor dispatch/compiler bridge is packaged through the official LiteRT 2.3.0 Maven
runtime. Native library extraction is enabled because LiteRT-LM loads dispatch libraries from
`nativeLibraryDir`. Targeted bundles omit outer-header backend/SoC constraints, so the host supplies
their catalog target only after size/hash-marker/path verification. Wrong SoC/vendor/OS or missing
dispatch falls back to portable weights, as do initial text/image parity failures. See
[runtime behavior](ml.md#automatic-semantic-acceleration-13-november-2026).

## People pack: buffalo_l ArcFace R50 (13 November 2026)

The people pack now carries InsightFace **buffalo_l** recognition instead of buffalo_s. Same mirror and
export layout as before (`immich-app/buffalo_l`, `recognition/model.onnx`), same 512-D output, same
112×112 RGB `(x−127.5)/127.5` preprocessing and the same ONNX Runtime CPU path, so this is a drop-in
model swap rather than a new pipeline. It is **16× larger** than the MobileFaceNet it replaces.

| Field | Value |
|---|---|
| Model | InsightFace buffalo_l recognition, ArcFace R50 @ WebFace600K (`w600k_r50.onnx` in the pack) |
| Repository / revision | `immich-app/buffalo_l` @ `d09715916a0778919a770c343533641e250b8699` |
| Path | `recognition/model.onnx` |
| URL | `https://huggingface.co/immich-app/buffalo_l/resolve/d09715916a0778919a770c343533641e250b8699/recognition/model.onnx` |
| Bytes | 174,383,860 |
| SHA-256 (LFS oid) | `4c06341c33c2ca1f86781dab0e829f88ad5b64be9fba56e56bc9ebdefc619e43` |
| Graph | opset 11; input `input.1` `[None,3,112,112]` fp32; output `683` `[1,512]` fp32 |
| Licence | InsightFace model-zoo terms: **non-commercial research only** (code MIT, weights separate) |
| Detector | unchanged YuNet 2023mar, 232,589 bytes, SHA-256 `8f2383e4…52fa4` |

The revision and LFS oid were read from the mirror's tree API and the downloaded bytes were hashed
locally (SHA-256 above) on 13 November 2026; the on-device downloader verifies the same hash and size
before the marker is written. `ModelCatalog.FaceEmbedder` is the single pin; the Settings row derives
its byte total from the catalog, so the People pack is now 174,616,449 bytes.

**Download honesty.** A 174 MB pack can fail on a phone with little free space. `ModelPackManager`
returns `NoSpace(needed, available)` before writing when `free < needed + 64 MB`, and a partial
download keeps its `.part` for range resume. The slot reads `Absent` until the marker and size match,
so `face.embed` is not in the DAG, the People page returns no new records, and the existing
"model missing" state is what the user sees. No fallback embedding space is used at runtime: a
different 512-D model must never be compared with this one.

**Rollback.** Reverting is a one-line catalog edit: restore
`recognition/model.onnx` from `immich-app/buffalo_s` @ `0ff1751885575e62e084dff70549ce24a11fa5dc`,
13,616,099 bytes, SHA-256 `9cc6e4a75f0e2bf0b1aed94578f144d15175f357bdc05e815e5c4a02b319eb4f`, plus the
slot's producer string and the consumer's `AnalysisVersions` constant. That is a re-embed, not a
mixed-space fallback. buffalo_s is deliberately **not** shipped beside buffalo_l: two 512-D spaces
need separate thresholds and separate cluster graphs.

MagicTouch is pinned (11 November 2026) to the immutable versioned MediaPipe path, never `/latest/`: `https://storage.googleapis.com/mediapipe-models/interactive_segmenter_v2/magic_touch/int8/1/interactive_segmentation.task`, 30,525,312 bytes, SHA-256 `38431bc66b883404e8397f74c3579404315b9b52b04a46c6346fe906a7309b03`. The editing pack is therefore fully published: EdgeTAM encoder/decoder + data, ormbg (the 16 November matte swap for BiRefNet_lite) and MagicTouch. No weights are committed.

The dead 5.5 MB YOLO placeholder (`ModelCatalog.ObjectDetector`, `url = null`) and the unused legacy `Yolo26Detector` slot were removed on 11 November 2026: nothing instantiated the slot, and the shipped objects pack is `RfDetrPins.pack`. The model decision's "replace it, do not keep a placeholder" item is closed.

`ModelPack.totalBytes` counts pinned downloadable artifacts only. Completion means all pinned artifacts in that pack have matching size and verification markers, with at least one pinned artifact present. It does not certify unavailable optional slots or successful model initialization/inference.

`ModelPackManager.snapshot(pack)` provides disk evidence: verified files plus bounded partial byte counts, actual downloadable total, readiness, and unavailable filenames. Call it on an I/O dispatcher and publish coarse updates. A complete partial file can report all bytes received while `ready` remains false; UI must not translate byte equality alone into model readiness. `FileSlot.diskLevel()` checks each slot's own files independently.

The [publisher card](https://huggingface.co/litert-community/embeddinggemma-2-text-vision-440m-litert-lm), checked 11 October 2026, describes the 440M text/image model and lists Apache-2.0. This card check does not establish device download, inference quality or measured app performance. The exact immutable artifact URL/hash still must be verified by the downloader on the device.

## Download and repair

`ModelDownloadWorker.enqueue(context, "search", allowMetered = false)` returns the WorkManager `Operation` for unique work named `luma-model-search`; its `result` acknowledges the durable enqueue. `request(packId, allowMetered)` builds the same input/constraints/backoff for the app transport and request tests. Downloads require Wi-Fi by default, without a charger constraint (the first full index retains its separate charger gate). Metered networking needs an explicit user choice. Enqueue follows approved consent, never opening a page alone. Partial files support HTTP range resume; final files receive a marker only after size and SHA-256 verification. WorkManager success does not imply a model has loaded.

**Failure honesty (the 16 November ormbg incident).** The phone sat at 100 % storage; the editing-pack update never ran, nothing retried for two days, and the long-press cutout said "Cutout cancelled." Two mechanisms made that possible, and both are gone:

- `NoSpace` used to map to `Result.failure` — a terminal record nothing ever looked at again. It now maps to `Result.retry()`: the unique work stays alive and re-measures with bounded exponential backoff (30 s initial, WorkManager-capped growth), so space is a **condition**, not a failure. The pre-flight refuses *before* creating anything, so a doomed download leaves no directory and no `.part`.
- The OS `setRequiresStorageNotLow` constraint was removed: at 100 % storage it parked the work forever in a queue whose row could only say "Waiting to start." The gate is the pre-flight's own numbers (`remaining bytes + ModelPackManager.SPACE_HEADROOM_BYTES`, one owner of that number), which the Settings row and the health pass both read.

`resultFor(r, attempt)` is the one honest mapping from a download outcome to a WorkManager result, tested where it lives: space and transient network errors stay armed (`retry`); a file that still fails SHA-256 after `MAX_CORRUPT_ATTEMPTS` lands as a terminal failure with a "Try again" action; an unpublished pack was never downloadable.

**The health pass** (`app/settings/PackHealth.kt`) is the piece that was missing entirely: a periodic, charging-constrained WorkManager pass (`luma-pack-health`, every 6 h) plus one quiet pass at app start, which find packs that are wanted but not on this phone and re-arm exactly those. Conditions, not hope:

- **Space:** re-arms only when measured free space covers `ModelPackManager.spaceNeeded(pack)`; while it does not, the pass does nothing and the Settings row states the live numbers.
- **Network:** a re-armed record keeps its own unmetered/metered constraint — connectivity re-arms it, WorkManager's job.
- **Charger:** the periodic pass itself only runs while charging; downloads keep their no-charger policy.
- **Backoff reset:** a record parked in backoff whose condition has cleared is cancelled and re-inserted so its next attempt is now, not the backoff's tail.

Consent stays authoritative. A pack is "wanted" only with durable evidence: the search pack follows photo-understanding consent (the same persisted key the setup coordinator owns — a mirrored read, never a second policy); the TPU accelerator follows the portable pack, unmetered only; every other pack counts as wanted only via a live or attempted-but-not-cancelled work record, or files of that pack already on disk (an update to a pack the user owns rides that consent — the ormbg case). A record the user cancelled is a withdrawal; only a consent tap re-arms it. Every arm goes through the same `WorkDownloadQueue.ensure` (unique `luma-model-<pack>`, KEEP) a consent tap uses, so the pass is idempotent: two passes, one worker, never a second copy.

A `.part` left at the exact pinned size is SHA-256 checked locally and atomically published without opening HTTP. A full partial with a bad hash or any oversized partial is deleted and returns `Corrupt`; `ModelDownloadWorker` maps that result to `Result.retry()`, so the next attempt starts without a range. A rejected shorter HTTP range (416) follows the same cleanup path instead of retrying the same offset forever. Cleanup failure returns an explicit network/storage error and never publishes or opens a bad range. Ordinary shorter partials retain range resume; servers that ignore ranges restart from zero.

**One copy per pinned version.** The live root is `filesDir/models`, and `enqueue` uses unique work named `luma-model-<pack>` with `ExistingWorkPolicy.KEEP`, so a repeat consent tap or a retry joins the existing download rather than starting a second one. A file whose `.ok` marker names the pinned hash is never downloaded again; a marker from an older revision makes the file eligible for repair (the old bytes are discarded, not appended to). Updates intentionally use a separate `models-next` shadow that is promoted only after it verifies, and the shadow is deleted after promotion. There is no per-run or per-process model directory: diagnostics, Settings and the workers all construct `ModelPackManager` over that one root.

Host scripts follow the same rule. `ml/scripts/download_models.py` fetches each Hugging Face file once into the shared `ml/.model-cache/` (repo + resolved commit + path) and hard-links it into `ml/models/<name>/` (copy only across volumes); `--out` changes and deleted `ml/models` trees reuse the cache. `bench_google_face.py` verifies an existing file and writes downloads through `.part`, and the 13 November face experiment's `fetch.py` skips files it already has.

Local recovery checks cancellation while hashing and before publication. It retains the verified partial if rename fails, allowing another local publish attempt. Download and recovery run on the worker/background lane; callers must keep disk work off main.

Diagnostics full `rehash` invalidates the trusted marker when bytes or size do not match, making that artifact eligible for download repair. Failed hash checks must never leave corrupted bytes trusted by the cheap readiness path. Downloaded storage and inference initialization are separate states.

## Verification

`ModelPackManagerTest` covers file/marker verification, unavailable artifacts, semantic readiness independent of unpublished YOLO, honest byte totals, complete partial files remaining unverified, and diagnostics invalidating corrupt markers. `magicTouchUsesTheImmutableVersionedPath` pins the exact `int8/1/` URL, 30,525,312 bytes and SHA-256, and rejects any `/latest/` path. `ModelPackSpecsTest.editingPackIsPublishedNowThatMagicTouchIsPinned` keeps the Settings row in step with the catalog. `ModelPackDownloadRecoveryTest` adds tiny temporary-file/fake-HTTP regressions for full-partial recovery, corrupt/oversized cleanup and clean retry, shorter resume, ignored/rejected ranges, cancellation, failed publication and whole-file hashing. Its internal constructor seam preserves the production `ModelPackManager(root)` entry point and real pinned catalog.

On 26 October 2026, controlled execution against the old downloader with fixture seams produced 10 tests and six expected failures; the original source was restored byte-for-byte before applying the fix. The formatted candidate passed the complete `:core:ml:testDebugUnitTest` suite: 27 tests (10 recovery, eight manager, two geometry and seven vector), zero failures/errors/skips. `:core:ml:compileDebugKotlin` and `:core:ml:lintDebug` passed in the same invocation; lint reported zero errors and 10 warnings in existing module code. The exact existing `ModelsTest.kt` was subsequently scoped-formatted; only wrapping and an optional trailing comma changed, with behavior preserved.

These tests use no real model artifact or network, and no catalog-sized fixture. `ModelsTest`, `EmbeddingBackendTest` and `EmbeddingAccelerationTest` use `TestFs`'s kilobyte artifact with a matching SHA-256 and inject it (`ModelPackManager(root, catalog, …)`, `EmbeddingGemmaSlot(portableArtifact = …)`); before 14 November 2026 they created a zeroed file of the pinned 387,710,976 bytes and left it in `%TEMP%`, which allocated hundreds of megabytes per test run. The convention plugins now point `java.io.tmpdir` at `build/test-tmp` and clear it around each test task, so `clean` always reclaims it. They establish downloader/readiness behavior, not device inference, whole-app readiness, measured performance or real provider download qualification.

**Lifecycle tests (18 November 2026, host-side).** `ModelPackSpacePreflightTest` injects the space probe and pins the gate as arithmetic: under `remaining + headroom` the download refuses and touches nothing (not even the pack directory), at the boundary it proceeds, and `spaceNeeded` is remaining bytes plus the stated headroom. `SearchWorkMappingTest`/`WorkManagerSearchDownloadTest` pin the worker contract: no storage-not-low constraint, exponential 30 s backoff, and `resultFor`'s condition-vs-failure mapping. `PackHealthTest` covers the decision core (space-failure stays down while short and arms when clear, backoff never resets while the condition persists, network is WorkManager's constraint, consent off arms nothing, a cancellation is a withdrawal, an update arms as a shadow) and, over real WorkManager rows, the incident itself: an owned pack with a stale marker arms exactly one shadow worker across two passes, and consent-off search is never armed. `SettingsAiTruthTest` keeps the rows honest: a space shortage is `WaitingSpace` with live measured numbers, never "Trying again", and a cleared condition hands the record's own words back. `CoreMlGatewayCutoutTest` pins the pre-flight: both cutout slots measured `Absent` (while connected) is `CutoutAvailability.ModelMissing`; anything less certain stays `Ready`. `CutoutControllerTest`/`CutoutOverlayTest` pin the consuming surface: the missing-model refusal is named and lands before any runtime roundtrip, and the row carries a working "Set up" jump that other failures never grow. Device acceptance remains open and is recorded with the pack-lifecycle handoff.
