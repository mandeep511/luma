"""Compare an Android face-stage dump with an OpenCV/InsightFace reference.

The dump is produced by `app.luma.debug.DUMP_FACE_STAGES` (see docs/development/face-golden-protocol.md).
This script is the reference half: it reads the exact decoded pixels the app persisted, re-runs the
detector under the recorded geometry, re-aligns the face, and compares landmarks, crop pixels and
the ArcFace embedding. It does not prove device Canvas/Bitmap parity for the *tensor*; it proves the
stages after the dump boundary agree with the pinned OpenCV/InsightFace conventions.
"""
import argparse
import json
import math
import sys
from pathlib import Path

import cv2
import numpy as np
import onnxruntime as ort

TEMPLATE = np.array(
    [[38.2946, 51.6963], [73.5318, 51.5014], [56.0252, 71.7366],
     [41.5493, 92.3655], [70.7299, 92.2041]], np.float32)


def read_ppm(path):
    with open(path, "rb") as f:
        assert f.readline().strip() == b"P6"
        line = f.readline()
        while line.startswith(b"#"):
            line = f.readline()
        w, h = map(int, line.split())
        assert int(f.readline()) == 255
        data = np.frombuffer(f.read(), np.uint8).reshape(h, w, 3)
    return data


def read_text_keys(path):
    out = {}
    for line in Path(path).read_text().splitlines():
        if "=" in line:
            k, v = line.split("=", 1)
            out[k.strip()] = v.strip()
    return out


def umeyama(src, dst):
    src = src.astype(np.float64)
    s = src.mean(0)
    d = dst.mean(0)
    p = src - s
    q = dst - d
    den = float((p * p).sum())
    a = float((p * q).sum()) / den
    b = float((p[:, 0] * q[:, 1] - p[:, 1] * q[:, 0]).sum()) / den
    return np.array([[a, -b, d[0] - a * s[0] + b * s[1]],
                     [b, a, d[1] - b * s[0] - a * s[1]]], np.float32)


def iou(a, b):
    l, t = max(a[0], b[0]), max(a[1], b[1])
    r, bo = min(a[2], b[2]), min(a[3], b[3])
    inter = max(0.0, r - l) * max(0.0, bo - t)
    ua = (a[2] - a[0]) * (a[3] - a[1]) + (b[2] - b[0]) * (b[3] - b[1]) - inter
    return inter / ua if ua > 0 else 0.0


def square_tensor(bgr, mode, meta):
    h, w = bgr.shape[:2]
    if mode == "letterbox":
        s = float(meta["scale"])
        nw, nh = round(w * s), round(h * s)
        px, py = int(float(meta["padX"])), int(float(meta["padY"]))
        canvas = np.full((640, 640, 3), 114, np.uint8)
        canvas[py:py + nh, px:px + nw] = cv2.resize(bgr, (nw, nh))
        return canvas
    return cv2.resize(bgr, (640, 640))


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("dump", type=Path)
    ap.add_argument("--yunet", type=Path, required=True)
    ap.add_argument("--arcface", type=Path, required=True)
    ap.add_argument("--landmark-px", type=float, default=2.0,
                    help="proposed max raw-landmark error on the 640 input")
    ap.add_argument("--crop-cosine", type=float, default=0.995,
                    help="proposed minimum cosine between reference and dumped crop")
    ap.add_argument("--embedding-cosine", type=float, default=0.995,
                    help="proposed minimum cosine between reference and dumped embedding")
    args = ap.parse_args()

    meta = read_text_keys(args.dump / "landmarks.txt")
    mode = meta["geometry"].lower()
    size = int(meta["size"])
    largest = int(meta["largestIndex"])
    raw_lm = np.array([float(v) for v in meta["rawLandmarks"].split(",")], np.float32)
    mapped_lm = np.array([float(v) for v in meta["mappedLandmarks"].split(",")], np.float32)
    mapped_box = np.array([float(v) for v in meta["mappedBox"].split(",")], np.float32)

    decoded = read_ppm(args.dump / "decoded.ppm")
    detector = cv2.FaceDetectorYN.create(str(args.yunet), "", (size, size), 0.0, 0.3, 5000)
    detector.setInputSize((size, size))
    _, faces = detector.detect(square_tensor(decoded, mode, meta))
    if faces is None:
        print("FAIL: reference detector found no face")
        return 2
    best, best_iou = None, -1.0
    for f in faces:
        box = (f[0] / size, f[1] / size, (f[0] + f[2]) / size, (f[1] + f[3]) / size)
        v = iou(box, mapped_box)
        if v > best_iou:
            best, best_iou = f, v
    if best is None:
        print("FAIL: no reference face matched the dumped box")
        return 2
    ref_raw = np.array(best[4:14], np.float32)
    raw_err = float(np.max(np.abs(ref_raw - raw_lm)))
    # Normalize the reference landmarks exactly as the app does for the recorded geometry.
    if mode == "letterbox":
        sx, sy = float(meta["scale"]), float(meta["scale"])
        px, py = float(meta["padX"]), float(meta["padY"])
        ref_mapped = np.empty_like(ref_raw)
        ref_mapped[0::2] = ((ref_raw[0::2] - px) / sx) / int(meta["srcW"])
        ref_mapped[1::2] = ((ref_raw[1::2] - py) / sy) / int(meta["srcH"])
    else:
        ref_mapped = ref_raw / size
    mapped_err = float(np.max(np.abs(ref_mapped - mapped_lm)))

    embed_decoded = read_ppm(args.dump / "embed-decoded.ppm")
    pts = mapped_lm.reshape(5, 2)
    pts[:, 0] *= embed_decoded.shape[1]
    pts[:, 1] *= embed_decoded.shape[0]
    m = umeyama(pts, TEMPLATE)
    ref_crop_bgr = cv2.warpAffine(embed_decoded, m, (112, 112), flags=cv2.INTER_LINEAR,
                                  borderMode=cv2.BORDER_REPLICATE)
    ref_crop = cv2.cvtColor(ref_crop_bgr, cv2.COLOR_BGR2RGB)
    crop = read_ppm(args.dump / f"crop-{largest}.ppm")
    a = ref_crop.astype(np.float64).ravel()
    b = crop.astype(np.float64).ravel()
    crop_cos = float(a @ b / (np.linalg.norm(a) * np.linalg.norm(b)))
    crop_mae = float(np.mean(np.abs(ref_crop.astype(np.int16) - crop.astype(np.int16))))

    sess = ort.InferenceSession(str(args.arcface), providers=["CPUExecutionProvider"])
    key = sess.get_inputs()[0].name

    def embed(rgb8):
        x = ((rgb8.astype(np.float32) - 127.5) / 127.5).transpose(2, 0, 1)[None]
        v = sess.run(None, {key: x})[0].ravel().astype(np.float64)
        return v / np.linalg.norm(v)

    ref_vec = embed(ref_crop)
    dumped_tensor = np.fromfile(args.dump / f"arcface-{largest}.f32", np.float32)
    v = sess.run(None, {key: dumped_tensor.reshape(1, 3, 112, 112)})[0].ravel()
    tensor_vec = (v / np.linalg.norm(v)).astype(np.float64)
    dumped_vec = np.fromfile(args.dump / f"embedding-{largest}.f32", np.float32)
    dumped_vec = dumped_vec / np.linalg.norm(dumped_vec)
    tensor_to_embed = float(tensor_vec @ dumped_vec.astype(np.float64))
    ref_to_embed = float(ref_vec @ dumped_vec.astype(np.float64))

    report = {
        "dump": str(args.dump), "geometry": mode, "largestIndex": largest,
        "matchedBoxIou": round(best_iou, 4),
        "rawLandmarkMaxAbsPx": round(raw_err, 4),
        "mappedLandmarkMaxAbs": round(mapped_err, 6),
        "cropMeanAbs": round(crop_mae, 3),
        "cropCosine": round(crop_cos, 6),
        "tensorToEmbeddingCosine": round(tensor_to_embed, 6),
        "referenceToEmbeddingCosine": round(ref_to_embed, 6),
    }
    failures = []
    if best_iou < 0.8:
        failures.append("detected box IoU < 0.8")
    if raw_err > args.landmark_px:
        failures.append(f"raw landmarks > {args.landmark_px}px")
    if crop_cos < args.crop_cosine:
        failures.append(f"crop cosine < {args.crop_cosine}")
    if ref_to_embed < args.embedding_cosine:
        failures.append(f"embedding cosine < {args.embedding_cosine}")
    if tensor_to_embed < 0.999:
        failures.append("dumped tensor does not reproduce the dumped embedding")
    report["failures"] = failures
    print(json.dumps(report, indent=2))
    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(main())
