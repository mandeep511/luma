# Google Photos teardown: face detection, embedding and grouping

**Date:** 2026-11-13
**Scope:** analysis only. No Gallery/Luma source was modified, no Google model is wired into the app,
and nothing was uploaded. The only repo additions are this report, one benchmark script
(`ml/scripts/bench_google_face.py`) and the extracted weights under `ml/models/google-face/`
(git-ignored via `ml/models/`).
**Question:** how does Google Photos 7.56.0 do face detection, face embedding and people grouping, and
what of it should Luma adopt?

Companion doc: [google-photos-teardown-2026-11-13.md](google-photos-teardown-2026-11-13.md) covers the
image pipeline. This pass is faces only.

---

## 0. Answer in one page

1. **The face models are not in the APK.** Google Photos ships no face `.tflite`, no ML Kit face
   module and no MediaPipe face graph. On first use it downloads six blobs from
   `https://www.gstatic.com/photos_facenet/` into `filesDir/facenet_assets`, verifying SHA-1 hashes that
   are pinned in the build. Verified in this APK (URLs, file names, checksums) and by downloading all six
   and matching the hashes.
2. **Detection and grouping are split, and the split is the interesting part.** The people clusters you
   see (names, covers, "Same or different person?" suggestions, me-score, pets) are **server-side** and
   arrive as a paged sync into SQLite (`search_clusters`, `suggested_cluster_merge`). In parallel there
   is an on-device "ODFC" pipeline that fetches **128 px face crops for faces the server already located**,
   runs a **FaceNet MobileNetV1 8-bit** embedder locally, clusters locally with a native
   co-occurrence-aware kernel, and then **posts its result back to the server** for reconciliation.
3. **No face model is delivered by Play Services.** The manifest asks for `tflite_dynamite` (the TFLite
   *runtime*) and nothing face-related; `com.google.mlkit.*` and `com.google.android.gms.vision.*` have
   zero classes in this build. MediaPipe is present but is used for stabilisation/spotlight/enhancement,
   not faces.
4. **The local identity pipeline is: 320² uint8 MobileNetV1-SSD → 4 quality classifiers → 128² aligned
   crop → FaceNet MobileNetV1 int8 → 128-D (inferred) vector → native "kernel" clusterer with cannot-link
   repulsion.** The 1.75 MB weights blob is real; the graph itself is compiled into `libnative.so`
   (`tfmini`), so the blob alone cannot be executed outside the app.
5. **What Luma should take:** not the models. The transferable parts are the *quality-gate taxonomy*
   (blur / frontal-gaze / non-human / underexposed / face-size / landmark-confidence / unique-days
   before a person is shown), the *cannot-link on co-occurrence* constraint, the *incremental kernel*
   model (local cluster ↔ server person cluster mapping, tombstones), and the *human-in-the-loop merge
   review* with a hard cap of 10 suggestions per load.
6. **What Luma should not do:** chase a 512-D upgrade on the basis of this teardown (the on-device model
   is *smaller* than buffalo_s), and do not assume Google's threshold is recoverable from the APK — the
   clustering thresholds are compiled into `libnative.so` and the config proto returned by
   `nativeGetConfigBundle(2)` is empty in this build.

---

## 1. Artifact and method

| Item | Value |
| --- | --- |
| Analyzed build | `gphotos-7.56.0-bundle.apkm` (same artifact as the image-pipeline pass) |
| Base APK | 62,026,214 bytes, SHA-256 `DF53C393…C073F8` |
| versionName / code | **7.56.0.842383089** / 51048408 |
| Device used for cross-check | Pixel 9 (`tokay`), Google Photos **8.0.0.1011730683** (build 52642450) |
| Native lib | `lib/arm64-v8a/libnative.so`, 64,482,664 bytes (7.56) / 138,619,768 bytes (8.0.0 on device) |
| Dex | 8 dex, 60,218 classes; Google's own packages unobfuscated, support code in `defpackage` |
| Tools | `apktool`, `jadx 1.5.6`, `ripgrep`, `pyelftools` + `capstone` (ELF symbol/disassembly), `ai-edge-litert` (TFLite), `PIL`, `adb` |

Confidence labels: **[V]** verified in this build · **[P]** consistent with public documentation ·
**[I]** inferred from indirect evidence.

Method notes that matter for reproducing this:

- **Model discovery started from the loader, not from the filesystem.** `assets/` holds 176 files and
  exactly one `.tflite` (`suggested_actions/trigger_model_me.v2.27.0.tflite`, 857 KB, not face). There is
  no `res/raw`. The face models only appear once you read `defpackage.zdp` (the FaceSSD client) and
  `FaceNetMobileV1EightBitsExternalWeights`.
- **All six runtime assets were downloaded and hash-verified** against the checksums pinned in
  `defpackage.byhk` (Phenotype flags 2667–2675). Every SHA-1 matched, so these are byte-identical to what
  the app fetches.
- **`libnative.so` carries exported JNI symbols** (no `.symtab`, but `.dynsym` has 1,657 entries), so the
  FaceNet and clusterer entry points can be named and disassembled without Ghidra. Native analysis was
  string- and symbol-driven; no full decompilation was needed.
- **App data was not pulled.** `/data/user/0/com.google.android.apps.photos/files` is not readable without
  root; `ls` returns `Permission denied`. So the effective downloaded model set, the on-device DB and the
  computed clusters were not inspected. Everything below about *runtime state* is code inference.
- The installed 8.0.0 build was only used to confirm the pipeline still exists: `libnative.so` still
  contains `nativeRecognizeFaceFromThumbnail`, `nativeClusterFaces` and `facenet_mobile_v1_8bits`, and
  `pm list packages` shows **no** ML Kit / face module installed.

### 1.1 Reproduce

```bash
# what the app downloads, and from where
rg -n 'photos_facenet|fssd_25|facenet_mobile_v1' jadx-out/sources/defpackage/zd{k,p}.java

# the pinned hashes
cat jadx-out/sources/defpackage/byhk.java

# fetch + verify + inspect + benchmark (repo script, needs ai-edge-litert)
python -I ml/scripts/bench_google_face.py --fetch --yes
python -I ml/scripts/bench_google_face.py --inspect
python -I ml/scripts/bench_google_face.py --bench --images D:/faces --threads 4
```

---

## 2. Asset and model inventory

### 2.1 In the APK / splits (nothing face-specific)

| Path | Size | Kind | Role |
| --- | --- | --- | --- |
| `assets/suggested_actions/trigger_model_me.v2.27.0.tflite` | 857 KB | TFLite | "suggested actions" trigger; not face |
| `assets/*.binarypb` (`stabilize*`, `spotlight_precompute*`, `nixie_graph`, `enhance_graph_template`) | 1–26 KB | MediaPipe graphs | video stabilisation / editor; not face |
| `assets/awb_*` | 16–264 KB | raw LUT kernels | auto white balance |
| `assets/luts_v2/*.png`, `textures/`, `shaders/` | — | image/LUT | editor looks |
| `res/7Yz` | 4.8 MB | text | Adobe HDR gain-map patent licence, not a model |
| `lib/arm64-v8a/libnative.so` | **64.5 MB** (61.5 MiB) | ELF | **all face code**: FaceNet JNI, FaceSSD JNI, clusterer, plus a 5 MB embedded MediaPipe "pop" model |

There is no face `.tflite`, `.onnx`, `.pb` or `.task` anywhere in base or the config/density splits; there
is also no `res/raw` directory at all.

### 2.2 Downloaded at runtime (verified)

`defpackage.zdp` lists the exact six files; `defpackage.zdk` holds the base URL; `defpackage.wgl` maps
each name to its checksum getter; `defpackage.byhk` contains the checksums. `AssetDownloaderTask` writes
them to `filesDir/facenet_assets/<name>` with a `Checksum_<name>` sidecar and re-downloads on mismatch.

| File | Bytes | SHA-1 (pinned = downloaded) | Input / output | Dtype / quantisation | Likely role |
| --- | --- | --- | --- | --- | --- |
| `fssd_25_8bit_v1.tflite` | 389,928 | `471b5b4c…dca0fe76c1` | in `1×320×320×3`; 12 raw heads (`20²`,`10²`,`5²`,`3²`,`2²`,`1²`; 48/96/96/96/96/96 box + 3/6/6/6/6/6 class) | uint8, input scale `1/128` zp `128` (i.e. −1…1); per-head asymmetric uint8 outputs | Face SSD detector (MobileNetV1 + SSDLite, 34 CONV + 29 DEPTHWISE_CONV + 18 PAD = 82 ops, ~327 k params) |
| `facenet_mobile_v1_8bits_tfmini_external_weights.data` | 1,755,392 | `35899421…0c86f892c8` | graph not in file | 48-byte ASCII header `facenet_mobile_v1_8bits_external_weights_tfmini` + ~1.75 MB int8/int32 weight blob | FaceNet MobileNetV1 **8-bit weights only**; graph built in C++ |
| `BCLnonhuman_100.emd` | 113,149 | `9a554cc4…0e2ce233bd` | not TFLite | private container; ASCII tag `<nonhuman>`, layer dims incl. 768/2304/128/10 | non-human / drawing / statue rejection |
| `BCLunderexposed_200.emd` | 31,271 | `53e34dd9…31190613` | not TFLite | as above, tag `<underexposed>` | exposure gate |
| `BCLblurred_100.emd` | 15,975 | `139db740…da2012f8` | not TFLite | tag `<blurred>`, dims incl. 512/1536/128 | blur gate |
| `BCLfrontalgaze_200.emd` | 11,183 | `80dcf9ab…81694347` | not TFLite | tag `<frontalgaze>` | pose/frontality gate |

The four `.emd` blobs are passed as an array into
`nativeCreateFromOptionsAndFilesWithExternalWeights(options, classifiers[4], weightsPath)`, i.e. they are
loaded as part of the FaceSSD *client* (**[V]**) and applied somewhere inside the native detect/recognize
call (**[I]**, the call boundary is `nativeDetectFaces`, not per-classifier). Their container is not
TFLite: a common ~0x30-byte header, an ASCII class tag, then a private layer/dim table. They are small
enough to be heads over the detector's features or over the 128² crop; per-file sizes (11 KB–113 KB) fit
a tiny CNN or MLP.

### 2.3 Delivered by Google Play Services?

**No.** Manifest module declarations in this build:

```xml
<service android:name="com.google.android.gms.metadata.ModuleDependencies" …>
  <meta-data android:name="tflite_dynamite:3:required" android:value=""/>
  <meta-data android:name="tflite_gpu_dynamite:0:preferred" android:value=""/>
  <meta-data android:name="tflite_gpu_dynamite:222612000:required" android:value=""/>
</service>
```

That is the TFLite **runtime** only. Cross-checks:

- `rg` over `classlist.txt`: **0** classes under `com/google/mlkit/` or `com/google/android/gms/vision/`.
- No `com.google.mlkit.vision.face`, no `FaceDetectorOptions`, no `face_detection` task library.
- `pm list packages` on the device: no ML Kit / face / mediapipe module installed.
- `com.google.mediapipe.framework.*` exists but only `stabilizeimages` + graph plumbing is used
  (`Graph`, `Packet`, `GraphTextureFrame`); the face work does not go through it.

So: the TFLite interpreter may come from Play Services, but every face model and every line of face
logic is either in the APK's `libnative.so` or downloaded by the app itself.

### 2.4 Other face-adjacent downloads (editor, not People)

`defpackage.bylf` embeds base64 Phenotype configs with model manifests on `dl.google.com` /
`www.gstatic.com`. Face entries are all editor features: `face-sr-small/medium/trigger.tflite.enc`
(super-resolution), `facemesh_lite_468_2022_09_06.f16.tflite.enc`, `face_segmentation_xenoformer_xs_*.int8.tflite.enc`,
`faceretouch-assets/…`, plus kepler/spotlight graphs. Worth knowing they exist; irrelevant to grouping.

---

## 3. Where each stage actually runs

| Stage | Where | Evidence | Confidence |
| --- | --- | --- | --- |
| Face **detection** for people grouping | **Server** (for backed-up media) | The on-device extractor only ever processes faces that already have a server assignment: `augx.a()` builds a Fife `RemoteMediaModel(..., FACE_CROP)` request per `aspa` face id, requires a 128×128 `ARGB_8888` bitmap back, and returns `null` if the assignment set is empty ("FACE_EXTRACTION_START_NO_ASSIGNMENT"). Region geometry arrives as `btav`/`bszg` "region info" and is copied into the local face proto. | [V] code / [I] "server did it" |
| Face detection for the **local index** ("does this photo have faces?") | **Device** | `ahzj` = `FaceSSDMIModelWrapper`, model id `FACE_SSD_MODEL(8)`, requires a 256×256 bitmap, feeds `NativeFaceSsdDetector` → `buua{b:int, c:int, faces[]}`; used by the on-device MI model pipeline (`umh`). | [V] |
| Face **embedding** | **Device** | `FaceNetMobileV1EightBitsExternalWeights.nativeRecognizeFaceFromThumbnail(handle, bitmap)` called from `zdp.c()`; called per crop in `augx.a()`; `PfcDetectExtract` trace tag. | [V] |
| Face **quality gating** | **Device** | 4 `BCL*.emd` classifiers loaded into the detector client; `UNKNOWN_UNCLUSTERED_REASON` enum in `libnative.so` lists every gate. | [V] |
| On-device **clustering** | **Device**, native | `ClusterManager.nativeClusterFaces / nativeUpdateKernel / nativeClearKernelCooccurrences / nativeShouldRepelOnMediaItem`, all JNI into `libnative.so` (`photos/vision/clusters/portable/...` paths, `KernelCooccurrence` proto). | [V] |
| **People clusters, names, covers, merge suggestions, me-score, pets** | **Server**, synced to SQLite | `ResyncClustersTask` pages an RPC and logs "Error loading clusters from server"; table `search_clusters` carries `me_score`, `estimated_birth_time`, `is_pet_cluster`, `cover_item_refs`, `hide_reason`, `suggestion_type`; `suggested_cluster_merge` carries a server-computed `similarity` float. | [V] |
| On-device clustering **result** | Posted **back to the server** | After clustering, `augu.d()` issues `auhp` (an RPC whose payload is `bvlf`, the cluster result) with 3 retries; pipeline state enum has `SERVER_UPDATED(800)` and `KERNELS_UPDATED(900)`. | [V] |
| Enabling/gating of local clustering | **Server-controlled** + local pref | `aufp` checks `on_device_clustering_allowed` (local pref) **and** `PhotosCloudSettingsData.{e,f}` fetched from the cloud settings RPC, then refuses on `CLOUD_SETTINGS_FETCH_FAILURE / DISABLE / DISALLOWED`. | [V] |

**So the answer to "on-device or server-side?" is: both, in a specific order.** The authoritative people
graph is server-side. The client runs a privacy-shaped local re-computation over server-supplied crops and
uploads the result. That is not a fallback: it is a scheduled WorkManager job
(`OnDeviceFaceClusteringWork`, `ON_DEVICE_FACE_CLUSTERING_JOB`) with its own tables, its own state machine
and its own error-rate circuit breakers.

### 3.1 Why this reading and not "device-side grouping"

Three observations make "device-side People" untenable:

1. `suggested_cluster_merge` is filled from a synced proto (`asqm.b()` reads `btmx.{c,d,f}`) and stores a
   `similarity FLOAT`; the UI sorts by `similarity DESC` (`assa.a`) and shows at most **10** per load.
   A device would not receive similarity scores from a server if it computed them.
2. `search_clusters` is a cache of server rows (`cache_timestamp`), with server-only fields
   (`me_score`, `estimated_birth_time`, `is_pet_cluster`, `face_hiding_status`).
3. `ResyncClustersTask` pages clusters from an RPC and deletes local rows that the server no longer
   returns (`arrayList.remove(...)`), which is a mirror, not a local authority.

And two observations make "purely server-side" wrong too: the FaceNet weights are downloaded and executed
locally, and `nativeClusterFaces` is a real local clusterer with local kernel tables.

---

## 4. The identity pipeline, as far as it can be pinned

```
 server face regions ──► Fife FACE_CROP 128×128 ARGB_8888
                                   │
                                   ▼
        FaceNetThumbnailer::ExtractAlignedThumbnail(raw, w, h,
              center_x, center_y, crop.center_x, crop.center_y,
              crop.scale, crop.rotation)              ← alignment params travel with the region
                                   │
                                   ▼
        NativeFaceSsdDetector (index) / FaceNetMobileV1EightBits (identity)  (libnative.so, tfmini)
                                   │
                     int8 vector (bytes) → butq.p / pfc_face.face_template_vector BLOB
                                   │
              ┌────────────────────┴────────────────────┐
              ▼                                         ▼
   nativeClusterFaces(kernel)               POST result (bvlf) → server reconcile
```

### 4.1 Detector

| Property | Value | Confidence |
| --- | --- | --- |
| Model | `fssd_25_8bit_v1.tflite`, 390 KB, ~327 k params | [V] |
| Backbone | **MobileNetV1** (tensor prefix `MobilenetV1/`), SSDLite heads (`ProposalEncodingsGenerator/BoxPredictor_0…5`, depthwise 3×3 + 1×1) | [V] |
| Input | `1×320×320×3` uint8, quant `scale=1/128, zp=128` → real range [−1, 1) | [V] |
| Outputs | 6 levels × 2 tensors; box channels = 16 × class channels (48/3, 96/6), i.e. **16 regressors per anchor** (4 box + 6 keypoints ×2, BlazeFace-style) | [V] shapes, [I] interpretation |
| Anchors | Not in the model. Generated natively: `mobile_ssd::GenerateSsdAnchors(options_.anchor_generation_options(), &anchors_)`; no anchor `.pb` is shipped for `fssd` | [V] |
| Post-processing | Native (`detectFacesNative` returns a protobuf `buua{count, faces[]}` with rects, pose, confidence) | [V] |
| CPU requirement | `zds.a(cpuIndex)` refuses to create the detector when the CPU "does not support vector" — some Armv8 vector feature; most plausibly int8 dot-product (SDOT), since baseline NEON is mandatory on arm64 | [V] message / [I] which feature |
| Also used at | 256×256 for the "has faces" MI feature (`ahzj`), where a mismatch of size → `bqdw.a` (no result) | [V] |

### 4.2 Embedder

| Property | Value | Confidence |
| --- | --- | --- |
| Family | FaceNet **MobileNetV1**, 8-bit, "tfmini" build (`FaceNetMobile_v1_8BitsEmbedder`, `FaceNetMobileEmbedder`, `FaceNetEmbedder`, `TfFacenetEmbedder`, `ReneFaceNetEmbedder` all present as native type names) | [V] |
| Packaging | **weights only** (1.75 MB `…_tfmini_external_weights.data`); graph constructed in C++ (`java/com/google/android/libraries/vision/facenet/jni/facenet_mobile_v1_8bits_jni.cc`) | [V] |
| Input | pre-cropped, pre-aligned thumbnail: PFC path feeds **128×128** `ARGB_8888`; `FaceNetThumbnailer` can emit any configured width/height; the JNI also has `nativeRecognizeFace(Bitmap)` for full frames | [V] code / [I] model input size |
| Alignment | centre + scale + rotation per face (`face_crop_v8`), applied by `FaceNetThumbnailer::ExtractAlignedThumbnail` | [V] |
| Embedding dim | **128** (inferred: `zdp.c()` pads the returned `byte[]` **up to 148 bytes** when shorter, i.e. the common case is well under 148; 128 int8 = 128 B. Server models are `FACENET_V8/V9`, so the device model is not the same family as the cloud one) | [I] |
| Normalisation / quantisation | 8-bit; vector is stored as opaque `bytes` (`butq.p`) and as a SQLite BLOB (`pfc_face.face_template_vector`); no L2 normalisation is visible client-side, so it happens in the clusterer | [V] storage / [I] normalisation |
| Quality heads | 4 `BCL*.emd` classifiers run in the same client (`blurred`, `frontalgaze`, `nonhuman`, `underexposed`) | [V] |

**Not runnable outside the app.** The download is a weights blob for a graph that exists only as compiled
C++ in `libnative.so`. Extracting the graph would mean reconstructing MobileNetV1 layer-by-layer from
weights + disassembly — days of work for a model that is *older and smaller* than what Luma already ships.
This is why no embedding benchmark appears below.

### 4.3 Clusterer (the genuinely interesting part)

`ClusterManager` (real class name, `com.google.android.apps.photos.vision.clusters`) exposes five natives:

| Native | Meaning | Evidence |
| --- | --- | --- |
| `nativeUpdateKernel(byte[])` | incremental update of the similarity/kernel state from new faces | `augy` builds `bugi` from `PfcFace`s and stores the returned `bugj` |
| `nativeClusterFaces(byte[])` | one clustering pass | `augv` builds `bufu{config, old clusters, media+faces}` |
| `nativeClearKernelCooccurrences(byte[])` | reset the cannot-link bookkeeping | `augs` (phase 1) |
| `nativeShouldRepelOnMediaItem(config, item)` | **cannot-link test**: should these two clusters be pushed apart because they co-occur in one photo? | `augu.b()` sets `usedInRepelScore` from it |
| `nativeGetConfigBundle(int)` | returns the clusterer config proto | `bdwt`; **returns an empty `bufp` message in this build** → thresholds live in native code |

Native paths inside `libnative.so`:
`photos/vision/clusters/portable/clusterer/kernel_assignment_optimizer.cc`,
`photos/vision/clusters/portable/face_cluster/controller.cc`, `…/face_cluster/filter.cc`,
`photos/vision/clusters/face_grouping/face_region_filtering`, and protos
`photos_vision_clusters.portable.{KernelCooccurrence, ClearKernelCooccurrencesRequest/Result}`.

Two design ideas fall out of this, and they are the most transferable things in the whole teardown:

1. **Clusters are kernels, not centroids.** A kernel is a persistent object with an id, a set of faces,
   a mapping to a person cluster, and a state (`LIVE / PENDING / DELETED`) plus a tombstone log. Adding
   photos updates kernels incrementally instead of re-clustering the library.
2. **Co-occurrence is a hard negative.** `KernelCooccurrence` counts how often two kernels appear in the
   same photo; `nativeShouldRepelOnMediaItem` turns that into a repulsion decision. Two faces in one
   photo are almost never the same person, and Google spends real machinery on it ("Attempting to
   decrement cooccurrence count for invalid kernel", "Ended up with a negative cooccurrence count").

Local pipeline state machine (`asrp`, verified enum):

```
SKIPPED(100) → UNPROCESSED(200) → STARTED(300) → DETECTED_FACES(400) → EXTRACTED_FACES(500)
             → CLUSTERED_FACES(600) → SERVER_UPDATED(800) → KERNELS_UPDATED(900)
failures: CLUSTERING_FAILED(700) · CLUSTERING_BLOCKED(710) · PROCESSING_FAILED(1000) · DELETE_PENDING(1100)
```

Local SQLite (all verified DDL):

```sql
CREATE TABLE pfc_face (_id INTEGER PRIMARY KEY AUTOINCREMENT, face_media_key TEXT UNIQUE,
  photo_clustering_status_id INTEGER NOT NULL REFERENCES photo_clustering_status (_id) ON DELETE CASCADE,
  cluster_kernel_id INTEGER REFERENCES cluster_kernel (_id) ON DELETE SET NULL,
  face_proto BLOB, face_crop BLOB, face_template_vector BLOB, write_time_utc_ms INTEGER,
  detection_image_width INTEGER, detection_image_height INTEGER,
  used_in_repel_score INTEGER NOT NULL DEFAULT 0);

CREATE TABLE cluster_kernel (_id INTEGER PRIMARY KEY AUTOINCREMENT, kernel_media_key TEXT UNIQUE NOT NULL,
  search_cluster_id INTEGER REFERENCES search_clusters (_id) ON DELETE SET NULL,
  search_cluster_media_key TEXT NOT NULL,
  face_cluster_id INTEGER REFERENCES search_clusters (_id) ON DELETE SET NULL,
  face_cluster_media_key TEXT NOT NULL, kernel_proto BLOB,
  pending_state INTEGER NOT NULL DEFAULT 1);

CREATE TABLE photo_clustering_status (… detection_time_ms, extraction_time_ms, clustering_time_ms,
  source INTEGER NOT NULL, processing_state INTEGER NOT NULL, is_reclustering INTEGER …);
```

`cluster_kernel` is the bridge: every local kernel points at both a **server person cluster** and a
**server face cluster**, which is exactly what "reconcile" means here.

---

## 5. Grouping parameters and UX rules

### 5.1 What is recoverable, and what is not

The numeric similarity threshold is **not** in the APK. Three independent confirmations:

- `nativeGetConfigBundle(2)` returns `bufp`, whose protobuf message info is `"\u0004\u0000"` — **zero
  fields** in this build.
- No float literal at all in the 22 `aug*.java` PFC classes (`rg '[^0-9A-Za-z_](0\.[0-9]+|[1-9][0-9]*\.[0-9]+)f'` → 0
  hits). The only numeric constants in the local path are telemetry error rates (below) and the merge
  suggestion cap.
- The clusterer is C++ with `nativeGetConfigBundle` as the only config surface; the config is compiled in.

So the table below separates *rules that are proven to exist* from *values we do not have*.

### 5.2 Quality gates before a face may join a cluster

These are the strings of the `UNKNOWN_UNCLUSTERED_REASON` enum in `libnative.so` (one enum, all verified
present) — effectively Google's publishable spec of why a face is *not* grouped:

| Gate | Meaning |
| --- | --- |
| `FACE_DETECTION_CONFIDENCE_BELOW_THRESHOLD` | detector score too low |
| `LANDMARK_CONFIDENCE_BELOW_THRESHOLD` / `NO_LANDMARK_CONFIDENCE` | keypoints unreliable |
| `FACE_CROP_SMALLER_THAN_THRESHOLD` / `CLUSTER_FACE_SIZE_BELOW_THRESHOLD` / `CLUSTER_RELATIVE_FACE_SIZE_BELOW_THRESHOLD` | absolute **and** relative (to frame) minimum face size |
| `NON_HUMAN_PROBABILITY_ABOVE_THRESHOLD` / `CLUSTER_NON_HUMAN_SCORE_ABOVE_THRESHOLD` / `FACENET_V8_NON_HUMAN_PROBABILITY_ABOVE_THRESHOLD` / `FACENET_V9_…` | drawings, statues, mannequins (`IS_MANNEQUIN/IS_PAINTING/IS_SKETCH/IS_STATUE` exist as separate tags) |
| `PAN_ANGLE_ABOVE_THRESHOLD` / `TILT_ANGLE_…` / `ROLL_ANGLE_…` / `PAN_AND_TILT_ANGLE_ABOVE_THRESHOLD` | profile / rotated faces |
| `FACE_EMBEDDING_CONFIDENCE_BELOW_THRESHOLD` / `CLUSTER_EMBEDDING_CONFIDENCE_BELOW_THRESHOLD` / `CONFIDENCE_BELOW_THRESHOLD` | embedding-level confidence |
| `CLUSTER_SIZE_BELOW_MIN` | **minimum faces per person** |
| `CLUSTER_NUM_UNIQUE_DAYS_BELLOW_MIN` | **minimum distinct capture days** |
| `DUPLICATE_MEDIA_ITEM` | same shot uploaded twice |
| `PHOTO_WITH_SPATIAL_EDIT` | edited geometry |
| `VIDEO_ONLY_CLUSTER`, `NO_FACE_DATA`, `NO_PETNET_V1`, `NO_APPAREL_STARBURST_V6`, `APPAREL_NOT_IN_ME_CLUSTER` | media-type / feature-availability / apparel-model gates |
| `USER_REJECTED` | explicit "not this person" |

The two that matter most for Luma are `CLUSTER_SIZE_BELOW_MIN` and
`CLUSTER_NUM_UNIQUE_DAYS_BELLOW_MIN`: Google does not show a person from one event. The UI copy agrees —
*"To see face groups here, back up more photos of people or pets"*.

### 5.3 Merge review

| Rule | Value | Evidence |
| --- | --- | --- |
| Suggestion source | server, with `similarity` float | `suggested_cluster_merge.similarity`, sorted `DESC` |
| Suggestions per load | **≤ 10 per load** | `if (arrayList2.size() >= 10) break;` |
| Prompt | **"Same or different person?"** | `photos_search_explore_suggestedmerge_question_text_v2` |
| Answers | **Same** / **Different** / **Not sure** | `…_same_person_button_text`, `…_different_person_button_text`, `…_notsure_button_text` |
| Progress | "1 of N" | `…_eval_count` = `%1$d of %2$d` |
| Result toasts | "Merged" / "Not merged" / "Skipped" | `…_accepted_toast`, `…_dismiss_toast`, `…_skip_toast` |
| Filtering | suggestions whose two sides resolve to the same cluster are dropped; unloadable sides are dropped | `SuggestedMergeTask` |

### 5.4 Identity / "me" and pets

| Rule | Evidence |
| --- | --- |
| "Me" is a chosen cluster, with a per-cluster `me_score FLOAT` from the server | `search_clusters.me_score`; `ChooseMeClusterActivity`; strings *"Which one is you?"*, *"Tap on your face to personalize your experience"*, *"Not seeing you?"* |
| Onboarding asks you to name clusters in batches | *"Finding your people."*, *"Name more people"*, *"Want to easily search for these folks, too?"*, *"Skip all"* |
| Pets are clusters with `is_pet_cluster=1`, shown only if *"Show pets with people"* is on | `search_clusters.is_pet_cluster`, `photos_settings_faceclustering_advanced_pets_setting` |
| Age is estimated server-side | `search_clusters.estimated_birth_time` |
| Cover is a **server-ranked list**; the client takes the first ref that resolves locally | `search_clusters.cover_item_refs`; `aqad` loops the list and writes the first resolvable `cover_media_key`; user override via `SelectCoverPhotoMenuItem` (`aqfi`) |
| Cluster visibility / hiding | `visibility`, `hide_reason`, `face_hiding_status`; `ManagePeopleAndPetsActivity`, `photos_settings_faceclustering_face_recognition_off_dialog_*` (turning it off *"permanently delete[s]"* names) |

### 5.5 Operational guardrails (not similarity thresholds)

`augs` aborts clustering on error rate rather than on score. Defaults from `bypw` (Phenotype), mapped to
the getters actually used there:

| Getter | Flag | Default | Use |
| --- | --- | --- | --- |
| `bypu.a.jq().c()` | 2839 | **0.1** | "error rate exceeds clustering threshold" (failed/total, once >100 attempts) |
| `bypu.a.jq().a()` | 2840 | **0.01** | cluster-reset error-rate threshold |
| `bypu.a.jq().b()` | 2841 | **0.05** | "still pending reset" ratio that blocks reconciliation |

These are circuit breakers, not the assignment threshold. Do not read them as cosine values.

### 5.6 Server-side model taxonomy (from native enum strings)

The cloud stack names its own embedders and filters, which is the clearest statement of how much is
server-side:

```
FACENET_V7 · FACENET_V8 · FACENET_V9 · PERSONNET_V1/V4/V5 · PETNET_V1/V2 · PETSTORM_V1
STARBURST_V3_VISUAL · STARBURST_V3_SEMANTIC · EMBEDDING_EVAL_FEATURE_EMBEDDING
```

Plus a leaked training path: `/placer/prod/home/perfect-precision/facenet/model_data_v8/facenet_v8.imagemodel`.
`FACENET_V9` implies the cloud embedder has been retrained at least twice since the on-device v1.

---

## 6. Local benchmark: what actually ran

Command: `python -I ml/scripts/bench_google_face.py --bench --images <3 test images> --threads N`.
Host: AMD Ryzen 7 6800HS, Windows, XNNPACK CPU delegate, LiteRT. Test images: OpenCV `lena.jpg`,
`messi5.jpg` (faces) and `board.jpg` (no face). These are **desktop** numbers; a Tensor G4 core is
roughly 1.5–2.5× slower per thread for int8 conv, so treat them as a floor for a phone.

| Threads | mean | p50 | min | max |
| --- | --- | --- | --- | --- |
| 1 | 5.64 ms | 5.56 ms | 4.58 ms | 7.90 ms |
| 2 | 3.67 ms | 3.39 ms | 2.53 ms | 6.32 ms |
| 4 | **2.47 ms** | 2.41 ms | 1.97 ms | 3.42 ms |

(Runs vary with host load: a second batch measured 1.66 ms mean at 4 threads. The 4-thread figure is
1.7–2.5 ms.)

What this does and does not prove:

- **[V]** the detector runs as a normal int8 TFLite graph, 320² input, 82 ops, ~327 k params, and is fast
  enough to scan a whole library on a phone at roughly 10–20 ms/frame single-threaded.
- **[I]** it responds to faces: the face images raise the max class logit by ~2.5–4 nats over the
  non-face image (`lena` −0.68 vs `board` −4.22 / `messi5` −3.35). I could **not** turn that into boxes:
  the anchor generation config is not in the model and not in the APK, so there is no honest way to
  report precision/recall. I did not run Google's post-processing.
- **The embedder did not run**, for the packaging reason in §4.2. No embedding-dim, no per-face latency,
  no same/different separation from Google's model. Anyone who reports those numbers from this artifact
  without hooking the device is guessing.

Cheapest way to close that gap is in §8.

---

## 7. What Luma can adopt

Three buckets, because "usable" and "shippable" are different questions.

### 7.1 Architecture / technique we can act on (no Google code)

| # | Idea | Why it is worth it | Effort |
| --- | --- | --- | --- |
| 1 | **Publish a "why not grouped" reason per face** (the enum in §5.2) and store it next to the face row | Turns "why is this person missing?" into a supportable answer; makes every gate tunable independently; gives the People UI something honest to say. Luma has no equivalent today. | S |
| 2 | **Minimum distinct days, not just minimum photos** (`CLUSTER_NUM_UNIQUE_DAYS_BELLOW_MIN`) | Kills the "18 photos from one birthday" cluster without a high global threshold. Cheap, one `COUNT(DISTINCT date)` per candidate. | S |
| 3 | **Cannot-link on co-occurrence** — two faces in the same photo may not merge | Removes the worst class of false merges (twins/siblings in group shots) at almost zero cost, and is independent of embedding quality. Google implements it as `nativeShouldRepelOnMediaItem` + `KernelCooccurrence`; our research doc already proposes cannot-link (§5.3) — this is independent confirmation that it is worth the complexity. | S–M |
| 4 | **Incremental kernels instead of full re-clustering** | Google never recomputes the library: new faces update kernels, kernels map to person clusters, deletes leave tombstones. Our research doc already asks for incremental assignment (§5.3); Google's version adds the persistence layer (kernel ids, `LIVE/PENDING/DELETED`, tombstone log) that makes it survive merges and renames. | M–L |
| 5 | **Separate "face cluster" from "person cluster" with an explicit mapping table** | `cluster_kernel` maps every local cluster to *both* a server person cluster and a server face cluster. Locally the same split lets the unsupervised result and the user-named result evolve independently — merges/splits/renames don't invalidate embeddings, and a re-cluster doesn't lose names. | M |
| 6 | **Quality gate order: cheap → expensive** (size, blur, gaze, then embed) | `face_region_filtering` runs before embedding on device. Luma's documented gate is a single detection-score floor (research doc §6); adding size/blur/gaze before the embedder skips work for crops that can never cluster. | S |
| 7 | **Merge review with a hard budget and three answers** | 10 suggestions per review batch, Same/Different/Not sure, "N of M" progress. Prevents review fatigue and gives a labelled set for calibration — which is exactly what our research doc says we have never had. | S |
| 8 | **Align with an explicit crop template** (centre, scale, rotation travelled with the region) rather than re-deriving from the box | Google ships `face_crop_v8` params alongside each region; it makes client and server agree. Luma's alignment is already 5-point ArcFace; the transferable bit is storing the *alignment params* with the crop for reproducibility. | S |
| 9 | **Circuit-break on error rate** (0.1 fail ratio after 100 attempts; 0.01 on reset) | Stops a bad batch (corrupt media, bad model push) from chewing the whole queue; cheap counters. | S |
| 10 | **A "has faces" model separate from the detector** | Google runs a cheap 256² SSD purely to answer "any faces here?" for indexing/search, and keeps the accurate path for grouping. | S–M |

### 7.2 Usable locally for evaluation, not redistributable

| Asset | Can we run it? | Terms |
| --- | --- | --- |
| `fssd_25_8bit_v1.tflite` | **Yes**, plain TFLite (see §6) | Google proprietary, no licence grant. Local evaluation only. |
| 4 × `BCL*.emd` | Only inside the app (private container) | Same. |
| `facenet_mobile_v1_8bits_tfmini_external_weights.data` | **No** — weights only, graph is C++ | Same. |

Files live at `ml/models/google-face/` (ignored by `.gitignore:56 ml/models/`), provenance and hashes in
§2.2. They are untracked on purpose: do not force-add, do not ship, do not put in an APK. If this ever
leaves the owner's devices, all six must be deleted and only the techniques from §7.1 remain.

### 7.3 What not to copy

- **The four-tier cloud crop fetch.** Luma is local-first; downloading 128² crops per face only makes
  sense when the pixels are already in the cloud and the device has none.
- **Two parallel clustering systems.** Google can afford a server clusterer *and* a local one because the
  local one is a privacy/reconciliation path. Luma should have exactly one, on device.
- **Server-gated feature flags for a core feature.** `on_device_clustering_allowed` plus a cloud-settings
  fetch means the feature silently does nothing when a network call fails (`CLOUD_SETTINGS_FETCH_FAILURE`).
  Luma's People must work offline.

---

## 8. Comparison with our stack and the buffalo_l recommendation

| | **Luma today** | **buffalo_l (recommended in face-recognition-research)** | **Google Photos 7.56** |
| --- | --- | --- | --- |
| Detector | YuNet 2023mar, 75.8 k params, 640 square-stretched | SCRFD-10G_KPS, 640 | MobileNetV1-SSD (`fssd_25`), 320², ~327 k params, int8, SDOT required |
| Detector role | boxes + 5 landmarks → alignment | same | boxes/pose in the cloud for cloud media; on device only "has faces" + crop QA |
| Embedder | ArcFace `buffalo_s` (MobileFaceNet), **512-D**, 112² | ArcFace R50 `w600k_r50`, **512-D**, 112², 174 MB | FaceNet **MobileNetV1**, 8-bit, 1.75 MB, **128-D (inferred)**, 128² aligned crop |
| Embedding quality evidence | MR-ALL 71.9 / South Asian 73.4 | 91.3 / 93.2 | **none published**; older architecture than either of ours |
| Quantisation | fp32 | fp16 recommended | full int8 weights + int8 vector storage |
| Threshold | 0.57 centroid / 0.66 exemplar, 0.04 margin (uncalibrated) | same pipeline, needs recalibration | unknown; native, not in APK |
| Clustering | pairwise + agglomeration, full pass | same | incremental kernels + cannot-link co-occurrence + tombstones, local & server |
| Quality gating | detection score < 0.6 (per research doc) | same | `UNKNOWN_UNCLUSTERED_REASON` gate taxonomy (29 enum values: blur, gaze, non-human, exposure, size, days…), 4 dedicated models |
| Min evidence per person | not specified | not specified | `CLUSTER_SIZE_BELOW_MIN` + `CLUSTER_NUM_UNIQUE_DAYS_BELLOW_MIN` |
| Merge UX | not specified | not specified | "Same or different person?", Same/Different/Not sure, ≤10 per load |
| Model delivery | in APK/`ml/models` | in APK | **downloaded at runtime**, SHA-1 pinned |

The uncomfortable conclusion, and the reason this teardown is useful: **on paper Google's on-device embedder
is weaker than buffalo_s, and nowhere near buffalo_l** — a MobileNetV1-class, 128-D, int8 FaceNet from the
pre-ArcFace era, versus our MobileFaceNet-512 and the recommended R50-512. **[I]** until someone hooks the
JNI and measures it, but the parameter budget (1.75 MB of weights) and the model family make a different
conclusion implausible, and Google's own accuracy clearly lives in `FACENET_V8/V9` on the server.
Copying Google's *model* would be a downgrade. Copying their *pipeline discipline* is the win.

Concretely:

- Keep the buffalo_l recommendation in
  [face-recognition-research-2026-11-13.md](face-recognition-research-2026-11-13.md). Nothing here
  changes it; if anything this confirms that the differentiator at 20–50 k faces is gating and
  clustering, not the embedding alone.
- Adopt §7.1 items 1–3 **now** — they are independent of which embedder wins and they will make the
  buffalo_l migration easier to evaluate (each gate becomes a measurable bucket).
- Do **not** move to 128-D int8 because Google does. Our 2 KB/face fp32 budget is fine and int8 vector
  storage is listed in our research doc as unverified.

---

## 9. What we still cannot determine

| Unknown | Why | Cheapest experiment |
| --- | --- | --- |
| **Embedding dimension** (128 assumed) | the vector is an opaque `byte[]`; native graph only | Hook `FaceNetBitmap.nativeRecognizeFaceFromThumbnail` on the Pixel with Frida (`Java.perform` → `Implementation` returning `retval`, log `retval.length`), or log `butq.p` length; one photo, five minutes. Secondary: read `length(face_template_vector)` from `pfc_face` if the DB is ever pullable. |
| **Model input size** (160² vs 128²) | crop size ≠ model input; native resizes | Same hook: print the tensor shape passed to the interpreter, or dump the first conv's expected shape via `frida-trace -i 'tfmini*'` |
| **Numeric similarity threshold / merge margin** | compiled into `libnative.so`; `nativeGetConfigBundle` returns an empty proto | Run the clusterer with synthetic vectors. `nativeClusterFaces` takes a protobuf; build a request with two vectors at a chosen cosine and bisect the boundary. Needs a small arm64 harness or an on-device Frida call — the proto is fully mapped in §4.3. |
| **`CLUSTER_SIZE_BELOW_MIN` / `NUM_UNIQUE_DAYS` values** | native | Easier than the above: observe a small test library (or a test account) with 1, 2, 3 photos of one person on distinct days and note when the cluster appears. Pure UI observation, no root. |
| **Whether local ODFC ever runs on a normal account** | gated by `on_device_clustering_allowed` + cloud settings; no device data access | `adb shell dumpsys jobscheduler | grep -i odfc` after a week of use, and `dumpsys activity service com.google.android.apps.photos` for the flag. Or check `logcat -b events` for `ON_DEVICE_FACE_CLUSTERING_JOB`. |
| **How server embeddings are produced** (`FACENET_V8/V9`) | server-side; only enum names leak | Out of scope. No client artifact can answer it. |
| **Whether the 4 `BCL*.emd` run on the crop or on detector features** | private container, no decompiler for it | Only worth it if we want the exact quality model. The gate *taxonomy* is already enough to act on. |
| **Real phone latency** | benchmarked on x86 | `--bench` on-device via a throwaway harness, or accept 10–20 ms/frame single-thread estimate for 320² int8 on Tensor G4. |

The single cheapest high-value experiment is the **Frida hook on `nativeRecognizeFaceFromThumbnail`**: it
settles embedding dim, model input size and per-face latency in one run, on the owner's phone, with no
code changes to any app.

---

## Appendix A — symbol map

| Symbol | Identity | How proven |
| --- | --- | --- |
| `zdp` | `FaceNetFaceDetector` (`zdl` impl): creates FaceSSD client, exposes detect + embed | log tag literal `FaceNetFaceDetector`; JNI options assembly |
| `zdq`/`zds`/`zdn`/`zdo` | detector factory, CPU-feature predicate, checksum provider, checksum impl | `zds.a(i)` "cpu does not support vector" |
| `zdk` | base URL `https://www.gstatic.com/photos_facenet/` | literal |
| `byhk` | pinned SHA-1 table (Phenotype 2667–2675) | literal hashes, matched downloads |
| `wgl` | per-asset download + checksum dispatch (`AssetDownloaderTask`) | switch on exact file names |
| `augx` | `PfcDetectExtract` | trace tag literal; Fife `FACE_CROP` 128² |
| `augv` | `PfcCluster` | trace tag; `nativeClusterFaces` call |
| `augy` | `PfcUpdateKernel` | `nativeUpdateKernel` call |
| `augs`/`augt` | batched-pipeline phase workers | both implement `augr`; `augu` dispatches phases 0–3 through them |
| `augu` | batched pipeline (constraints → detect/extract → cluster → upload) | orchestration of the above |
| `auga`/`aufw`/`aufv` | media batch / **PfcFace** (`vector`, `usedInRepelScore`) | own `toString()` |
| `auhu` | `ClusteringSessFactory` (per-account session, mode `btky`) | log tag literal |
| `aufp` | `PfcConstraint` (cloud settings + local pref gate) | log tag literal |
| `auhp` | RPC posting `bvlf` (cluster result) with retries | `bqpi` impl, method `bvll.d` |
| `bdwt` | `ClusterManager` wrapper (`getConfigBundle(2)`) | log tag literal, `Odfc.*` trace names |
| `buua`/`butq`/`bugh`/`bufz`/`bugg` | detection result / Face (rect, pose, confidence, embedding bytes) / cluster face / face cluster / media item | protobuf field maps |
| `bvlf`/`bvld`/`bufu`/`bufv`/`bufp` | cluster result / cluster / cluster request / cluster response / (empty) config | protobuf field maps |
| `asrp`/`asrk`/`btky` | pipeline state / kernel state / reset mode | enums |
| `asqb`/`asqm`/`assa`/`assc` | cluster store / merge-suggestion store / merge sort order / schema | DDL + SQL literals |
| `ahzj`/`ahzi`/`ahxd` | `FaceSSDMIModelWrapper` / detector interface / MI model registry (`FACE_SSD_MODEL=8`) | log tag literal |
| `aqad`/`aqfi` | cover-ref resolution / `SelectCoverPhotoMenuItem` | log tag literal |
| `ajpr`/`abdh` | (from the image pass) grid request / grid tier selector | previous report |

## Appendix B — constants worth copying

```
detector input            320 x 320 x 3 uint8, scale 1/128, zp 128     fssd_25_8bit_v1.tflite
detector params           ~327 k, 82 ops, 390 KB int8                  this build
embedding crop            128 x 128 ARGB_8888 (Fife FACE_CROP)         augx
embedding vector          128-D int8 (inferred), stored as BLOB        zdp.c(), pfc_face
face gates                29 enum values                             UNKNOWN_UNCLUSTERED_REASON
cluster min evidence      CLUSTER_SIZE_BELOW_MIN, NUM_UNIQUE_DAYS…    native enum
merge suggestions         <= 10 per load, sorted by similarity DESC   SuggestedMergeTask, assa.a
merge answers             Same / Different / Not sure                  strings
error-rate circuit break  0.10 after 100 attempts; 0.01 reset; 0.05 blocking   bypu→bypw 2839/2840/2841
local job                 ON_DEVICE_FACE_CLUSTERING_JOB (WorkManager)  OnDeviceFaceClusteringWork
kernel states             UNKNOWN / LIVE / PENDING / DELETED            asrk
pipeline states           SKIPPED 100 … KERNELS_UPDATED 900             asrp
```
