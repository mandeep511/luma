"""Gallery-21 detector-geometry screen: stretch vs letterbox, buffalo_l.

Inputs are user photos, so this script takes a folder and a labels JSON; neither is committed.
It replicates the app's normalized mapping (not Android Canvas pixels) and reports detection match
IoU, same/different cosine distributions, and the 0.45 pair decisions for each geometry.
"""
import argparse
import itertools
import json
import math
from pathlib import Path

import cv2
import numpy as np
import onnxruntime as ort

TEMPLATE = np.array(
    [[38.2946, 51.6963], [73.5318, 51.5014], [56.0252, 71.7366],
     [41.5493, 92.3655], [70.7299, 92.2041]], np.float32)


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


def decode(path, cap):
    im = cv2.imread(str(path), cv2.IMREAD_COLOR)
    h, w = im.shape[:2]
    k = min(1.0, cap / max(h, w))
    return cv2.resize(im, (round(w * k), round(h * k)), interpolation=cv2.INTER_LINEAR)


def detect(detector, im, mode):
    h, w = im.shape[:2]
    if mode == "letterbox":
        s = 640.0 / max(h, w)
        nw, nh = round(w * s), round(h * s)
        px, py = (640 - nw) // 2, (640 - nh) // 2
        canvas = np.full((640, 640, 3), 114, np.uint8)
        canvas[py:py + nh, px:px + nw] = cv2.resize(im, (nw, nh))
        sx, sy = nw / w, nh / h
    else:
        canvas = cv2.resize(im, (640, 640))
        px = py = 0
        sx, sy = 640.0 / w, 640.0 / h
    detector.setInputSize((640, 640))
    _, faces = detector.detect(canvas)
    if faces is None:
        return []
    out = []
    for f in faces:
        box = ((f[0] - px) / sx / w, (f[1] - py) / sy / h,
               (f[0] + f[2] - px) / sx / w, (f[1] + f[3] - py) / sy / h)
        lm = np.array(f[4:14], np.float32).reshape(5, 2)
        # Detector pixels -> displayed-image pixels -> normalized (the app's contract).
        lm[:, 0] = ((lm[:, 0] - px) / sx) / w
        lm[:, 1] = ((lm[:, 1] - py) / sy) / h
        out.append((box, lm, float(f[-1])))
    return out


def embed(sess, key, im, lm):
    m = umeyama(lm, TEMPLATE)
    crop = cv2.warpAffine(im, m, (112, 112), flags=cv2.INTER_LINEAR,
                          borderMode=cv2.BORDER_REPLICATE)
    rgb = cv2.cvtColor(crop, cv2.COLOR_BGR2RGB)
    x = ((rgb.astype(np.float32) - 127.5) / 127.5).transpose(2, 0, 1)[None]
    v = sess.run(None, {key: x})[0].ravel().astype(np.float64)
    return v / np.linalg.norm(v)


def stats(V, labels, same_photo):
    by_person = {}
    for fid, pid in labels.items():
        if fid in V:
            by_person.setdefault(pid, []).append(fid)
    same = [float(V[a] @ V[b]) for ids in by_person.values() for a, b in itertools.combinations(ids, 2)]
    diff = [float(V[a] @ V[b]) for x, y in itertools.combinations(by_person, 2)
            for a in by_person[x] for b in by_person[y]]
    photo = []
    for ids in same_photo.values():
        for a, b in itertools.combinations(ids, 2):
            if a in V and b in V:
                photo.append(float(V[a] @ V[b]))

    def q(s, p):
        s = sorted(s)
        return round(s[max(0, min(len(s) - 1, math.ceil(p * len(s)) - 1))], 4) if s else None

    return {
        "same_n": len(same), "same_p05": q(same, .05), "same_p50": q(same, .5),
        "same_p95": q(same, .95),
        "different_n": len(diff), "different_p50": q(diff, .5),
        "different_p95": q(diff, .95), "different_max": round(max(diff), 4) if diff else None,
        "same_photo_n": len(photo), "same_photo_p95": q(photo, .95),
        "same_photo_max": round(max(photo), 4) if photo else None,
        "tar_at_045": round(sum(1 for s in same if s >= 0.45) / len(same), 4) if same else None,
        "negative_at_045": sum(1 for s in diff + photo if s >= 0.45),
    }


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--photos", type=Path, required=True)
    ap.add_argument("--labels", type=Path, required=True,
                    help='{"faces":[{"id":1,"media":"a.jpg","person":7,'
                         '"box":[l,t,r,b],"same_photo":1}...]}')
    ap.add_argument("--yunet", type=Path, required=True)
    ap.add_argument("--arcface", type=Path, required=True)
    ap.add_argument("--out", type=Path, default=Path("letterbox_gallery21.json"))
    args = ap.parse_args()

    data = json.loads(args.labels.read_text())
    faces = data["faces"]
    detector = cv2.FaceDetectorYN.create(str(args.yunet), "", (640, 640), 0.6, 0.3, 5000)
    sess = ort.InferenceSession(str(args.arcface), providers=["CPUExecutionProvider"])
    key = sess.get_inputs()[0].name

    report = {"description": "desktop screen, app mapping replicated, not Android Canvas parity",
              "modes": {}}
    for mode in ("stretch", "letterbox"):
        detect_img = {p.name: decode(p, 1280) for p in args.photos.glob("*")}
        embed_img = {p.name: decode(p, 1600) for p in args.photos.glob("*")}
        vectors, labels, matches, same_photo = {}, {}, [], {}
        for face in faces:
            name = face["media"]
            found = detect(detector, detect_img[name], mode) if name in detect_img else []
            best, best_iou = None, 0.0
            for box, lm, score in found:
                v = float(iou(box, face["box"]))
                if v > best_iou:
                    best, best_iou = (box, lm), v
            matches.append({"id": face["id"], "media": name, "iou": round(best_iou, 4),
                            "found": best is not None and best_iou >= 0.3})
            if best is None or best_iou < 0.3:
                continue
            lm = best[1].copy()
            lm[:, 0] *= embed_img[name].shape[1]
            lm[:, 1] *= embed_img[name].shape[0]
            vectors[face["id"]] = embed(sess, key, embed_img[name], lm)
            labels[face["id"]] = face["person"]
            same_photo.setdefault(face["same_photo"], []).append(face["id"])
        report["modes"][mode] = {
            "recall": round(sum(1 for m in matches if m["found"]) / len(matches), 4),
            "min_iou": round(float(min(m["iou"] for m in matches)), 4),
            "matches": matches,
            **stats(vectors, labels, same_photo),
        }
    print(json.dumps(report, indent=2))
    args.out.write_text(json.dumps(report, indent=2))


if __name__ == "__main__":
    main()
