# Google Gallery face pipeline: artifact-backed investigation

Date: 13 November 2026. User requested REA and reverse-engineering skills to test the hypothesis
that Google Gallery's smaller face model points to an alignment/parameter defect in our app.
Target is **Google Gallery**, package `com.google.android.apps.photosgo`, not Google Photos and
not Google AI Edge Gallery. No Google models, decompiled implementation, or proprietary assets
were copied into production. Analysis used local copies from the user's installed APK.

## Artifact and tool identity

| Item | Observed identity |
|---|---|
| Installed app | Gallery 1.9.4.930218541 release; versionCode 26154612 |
| Base APK | 16,002,782 bytes; SHA-256 `bab9206bbd925ae5b25b123a6f0f13c300e118d6bb50aafd123561c2ac1e7d7a` |
| Face recognizer asset | `assets/facenet_mobile_v1_8bits_tflite`, 1,798,856 bytes |
| Recognizer SHA-256 | `b647b9d62b361be9590797930de17ad55e8e1732a2eaa89f7d27783d03851cd2` |
| Face detector asset | `assets/fssd_25_8bit_v2.tflite`, 232,096 bytes; anchors asset also present |
| Native implementation | `lib/arm64-v8a/libnative.so`, 10,550,456 bytes |
| REA | official `morluto/rea`, npm `rea-agents` 6.9.0, task-local Node 24.22.1 |
| JADX provider | 0.7.1, verified JAR SHA `6e5eacf500b64292bfb73c49797c1958f6ee44646e43e868039ae7feb573ff75` |
| Native analysis | existing Ghidra installation, verified task-local JDK 25; bounded headless pass |

REA's shipped Android and native/artifact workflows were read and applied. The REA CLI was used
directly; no global MCP registration or user configuration was changed. Local evidence is under
parent-workspace `validation/google-gallery-re-20261113/`, intentionally outside tracked app code.
Full APKs and decompiled bodies remain local. Native analysis hit its 120-second auto-analysis
budget; selected functions were still decompiled afterward. Its incomplete coverage is a material
limit, especially where pseudocode shows unknown register values or incomplete prototypes.

## Confirmed model contract

Direct TFLite FlatBuffer inspection recovered:

| Property | Google Gallery recognizer | Our current recognizer |
|---|---|---|
| Input | `[1,128,128,3]`, UINT8 | `[1,3,112,112]`, FLOAT32 |
| Output | `[1,128]`, UINT8; tensor named `normalize/UnitNorm/truediv` | 512-D ArcFace R50 output |
| Input/output quantization | scale .0078125, zero-point 128 | RGB normalized to approximately [-1,1] |
| Asset bytes | ~1.8 MB | ~174.4 MB ONNX graph |

The file-size claim is true for these artifacts. It does not establish an equivalent parameter-count
ratio: quantization, graph representation and architecture differ. It also does not prove that the
smaller model alone is more accurate or that alignment is the only failure source. Its 128-pixel
FaceNet crop/template cannot simply replace our ArcFace 112-pixel training contract.

The FSSD detector declares UINT8 `[1,320,320,3]` input and multiscale box/class outputs. The package
also contains a separate `mobile_ica_8bit_v2.tflite`; the asset's presence is not evidence that it is
the face recognizer or a face landmark model.

## Observed recognition call chain

REA JNI evidence `rea-jni.json`:

- Exact class `com.google.android.apps.photosgo.face.facenet.FaceNetEmbedder` declares
  `nativeRecognizeFace(JLandroid/graphics/Bitmap;[B)[B`.
- The observed ARM64 export is
  `Java_com_google_android_apps_photosgo_face_facenet_FaceNetEmbedder_nativeRecognizeFace`,
  original ELF VA `0x598124`. Static matching is observed presence, not proof of runtime invocation.
- `rea-embedder-callers.json` finds one static using-node, `defpackage.das.a(Ljava/lang/Object;)Liof;`,
  with direct invoke at DEX code-unit offset 730 in `classes2.dex`.
- `rea-recognition-pipeline.json` decompiles that method. The relevant R8 merged-lambda branches
  are cases 8 and 9, not every unrelated branch of the same method.

Observed Java behavior in those branches:

1. Request a scaled image using a 1600 by 1600 bound and cache it by URI.
2. Convert the bitmap to ARGB_8888 and assert its maximum dimension is <=1600.
3. Decode the saved face protobuf, then call `defpackage.cvw.l(Lgrc;DD)Lgrc;` with the actual bitmap
   width and height.
4. Pass that adjusted face protobuf and bitmap to `nativeRecognizeFace`.
5. Store the returned embedding bytes plus bitmap dimensions and updated face data through the
   local result path. Recognition failure is caught and logged.

`rea-face-coordinates.json` contains the complete decompiled `cvw.l` body. It multiplies each
landmark x by width and y by height, preserves its type and other coordinate, and similarly scales
rectangle coordinates. This is evidence for converting normalized face geometry into the embedding
bitmap's pixel space. It is not itself evidence for Google's final model-space crop transform.

The method also contains a separate square crop with a vertical adjustment for a face-thumbnail
path (case 6). Do not mistake that UI crop for the native recognition crop or transplant it into
ArcFace preprocessing.

## Native observations and remaining boundary

The JNI pseudocode reads bitmap layout/pixels, parses the face protobuf, repacks rows when bitmap
stride differs from width times four, calls a native crop/recognition chain, and serializes the
result. Ghidra uses an image base offset of 0x100000 in this project:

| Ghidra address | Observed role / basis |
|---|---|
| `0x698124` | exported nativeRecognizeFace JNI wrapper |
| `0x6ca81c` | width/height/stride-sensitive bitmap row handling, observed memcpy branch |
| `0x6cafcc` | crop-related call between parsed face geometry and recognition; incomplete prototype |
| `0x698ba8` | embedding-related call and byte transformation loop; exact preprocessing needs deeper trace |
| `0x6cb09c` | detector-side pose/region geometry; calls a fitting helper and computes atan2f/center/scale quantities |
| `0x61fa18` | exported ClusterManager nativeClusterFaces JNI wrapper |

References are local `face-jni.c` and `jni-exports.json`. Labels above are analysis descriptions,
not recovered original symbol names for stripped internal functions. Pseudocode with undefined
register inputs must not be treated as an exact recovered algorithm.

Native strings identify Google face-region filtering, kernel assignment, cluster assignment,
`clusterer_dpvmf.cc`, `kernel_dpvmf.cc`, face templates and `FaceCropV8`. These establish compiled
components and useful next trace anchors. They do not establish the active DPvMF configuration,
clustering thresholds, a particular enabled feature, or a full execution path by themselves.

Unresolved: exact landmark semantic order, training template constants, final warp/interpolation
and pixel-center convention, crop padding/quality gates, detector rotation policy, full quantized
output packing, active cluster configuration and thresholds, and runtime confirmation of the
observed static paths. Continue from the selected wrappers rather than decompiling every function.

## What the local ArcFace experiment actually found

The Terra agent compared our current alignment equations and parameters with a reference on public
publisher-labeled samples, and tested parameter ablations. See
[the experiment report](face-experiments-2026-11-13.md) and its reproducible scripts/results.

- Our current similarity fit matched the reference transform on sampled landmarks to about
  1.8e-13 in desktop double precision. This does not establish Android Canvas pixel parity.
- Reintroducing the old swapped-eye/mouth correspondence caused 2/3 same-person pairs to fail
  and 2/3 different-person pairs to pass at pair threshold .57 on the tiny sanity set. The current
  source already corrects that ordering. This demonstrates a real failure mechanism; verify that
  old persisted detections/vectors were invalidated before judging the current model.
- Letterboxing detection improved same-person scores in that small sample, but only two
  identities and three dependent positive pairs were evaluated. Square-stretch coordinate inversion
  is algebraically correct; distorted landmark inference is a separate possible quality problem.
- RGB/BGR and half-pixel probes are sensitivity checks, not sufficient evidence for changing the
  trained preprocessing contract or declaring one model superior.

Recommended implementation gate: golden Android bitmap/EXIF/landmark/tensor/crop parity against
the published ArcFace preprocessing, stale-vector provenance audit, followed by broader labeled
detector/recognition/clustering evaluation. Keep a smaller licensed model as a measured candidate;
do not compensate for an unverified pipeline by increasing model size again.
