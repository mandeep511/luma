# Face pipeline golden-test protocol

Goal: distinguish a real implementation error from a legitimate detector tradeoff by comparing the
Android stages against a pinned OpenCV/InsightFace reference on the **same pixels**. This exists
because the research note (13 November 2026) found a swapped-landmark failure mode that a
stage-by-stage dump would have caught immediately, while the letterbox question cannot be settled by
three correlated pairs.

Status (13 November 2026): the debug dump and the reference comparator are implemented; the pure
inverse mapping is covered by `LetterboxGeometryTest`. **No Android run has been executed yet** — the
Pixel was disconnected — so no Android/OpenCV parity claim is made and the tolerance values below are
proposed, not measured.

## What is dumped

`app.luma.debug.DUMP_FACE_STAGES` arms a one-shot capture for one asset. The next `detect.face` and
`face.embed` pass for that asset writes, under `files/face-stages/<assetId>/`:

| File | Contents |
|---|---|
| `decoded.ppm` | P6 RGB8 bitmap the detector received (long side 1280, never upscaled) |
| `detector.f32` | float32 little-endian NCHW BGR 0..255, `size²` per plane |
| `detector.txt` | detector size, geometry (`Stretch`/`Letterbox`), layout and byte order |
| `landmarks.txt` | largest face: score, raw detector pixels, mapped normalized box and landmarks, padding/scale |
| `embed-decoded.ppm` | P6 RGB8 bitmap the embed stage received (long side 1600) |
| `crop-<i>.ppm` | 112×112 RGB8 aligned crop (back-converted from the model tensor) |
| `arcface-<i>.f32` | float32 LE NCHW RGB `(x−127.5)/127.5`, the exact model input |
| `embedding-<i>.f32` | 512-D l2-normalized identity |
| `arcface-<i>.txt` | crop/tensor layout descriptor |

No images leave the device. Use a **public** sample (for example the images fetched by
`ml/experiments/face_accuracy_20261113/fetch.py`) imported into the gallery, pull the directory, and
delete it afterwards. The dump is gated to debuggable builds; release builds never register the
receiver.

## Protocol

1. Build/install the debug APK with the face model pack present.
2. Choose a public sample and note its catalog asset id (the same id used by `detect.face`).
3. Arm the dump (this is a debug-only dynamic receiver inside `:ml`):
   ```
   adb shell am broadcast -a app.luma.debug.DUMP_FACE_STAGES --el asset <assetId> -p app.luma.gallery.debug
   ```
4. Make that asset run detection and embedding. After a producer bump its rows are queued; otherwise
   arm it again after a forced re-analysis. The dump is one-shot and clears after the embed stage (or
   after a detector pass with no faces).
5. Select the geometry under test (default is the shipped stretch path):
   ```
   adb shell am broadcast -a app.luma.debug.SET_FACE_GEOMETRY --es geometry stretch -p app.luma.gallery.debug
   adb shell am broadcast -a app.luma.debug.SET_FACE_GEOMETRY --es geometry letterbox -p app.luma.gallery.debug
   ```
   The next `detect.face` uses it; the producer identity does not change, so this is an A/B screen,
   not an adoption.
6. Pull the dump:
   ```
   adb exec-out run-as app.luma.gallery.debug tar -C files -cf - face-stages/<assetId> > face-dump.tar
   ```
7. Compare against the reference:
   ```
   python ml/experiments/face_letterbox_20261113/compare_stage_dump.py <dumpdir> \
       --yunet yunet.onnx --arcface w600k_r50.onnx
   ```
8. Repeat for a landscape, a portrait, an EXIF-rotated, a border/small-face and a repeated-identity
   sample. Run both geometries and keep both reports.

## Proposed acceptance bands (not yet validated)

| Stage | Metric | Proposed band | Why |
|---|---|---|---|
| Detector | matched box IoU with the dump | ≥ 0.80 | Both should find the same face |
| Landmarks | raw max abs error on the 640 input | ≤ 2 px | Android Canvas filtering vs OpenCV resize can move a point slightly |
| Mapped coords | max abs error in normalized space | ≤ 2/640 | Inverse must be exact given the raw points |
| Crop | cosine of RGB8 pixels | ≥ 0.995 | Interpolation differences are small but real |
| Crop | mean absolute channel error | ≤ 4/255 | Same |
| Embedding | reference crop → dumped embedding cosine | ≥ 0.995 | Catches a channel/layout/normalization break |
| Embedding | dumped ArcFace tensor → dumped embedding | ≥ 0.999 | Catches a runtime/model mismatch independent of the crop |

If a band fails, the report names the failing stage. A detector/letterbox difference that fails only
the crop/embedding bands but passes recall is a crop-quality tradeoff, not a coordinate bug; a mapped
coordinate failure after raw landmarks match is an inverse-mapping bug.

## What is already verified locally

- `LetterboxGeometryTest` pins the inverse for landscape, portrait, padding, clamping and a square
  source. This is the class of error that changed.
- `GeometryTest.similarityRecoversAKnownTransform` pins the similarity equation.
- The 21-photo letterbox screen (`ml/experiments/face_letterbox_20261113/letterbox_screen.py`)
  reports the same threshold decisions under both geometries; see `docs/features/people.md`.

## What still needs a device

- Whether Android `Canvas`/`Bitmap` resampling matches OpenCV within the bands above.
- EXIF orientation and thumbnail consistency (the dump starts after decode, so it cannot test them).
- Real detector recall/missed faces by original face size, and the letterbox cost in the live runtime.
- The 21-photo screen is a desktop approximation of the app mapping, not Android pixel parity.
