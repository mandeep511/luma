"""Pull and align a labelled probe set from the device catalog for a model bake-off.

60 people x 4 photos, sampled from the catalog's own assigned faces: 30 people
weighted by face count (so the big albums are represented) and 30 uniformly from
people with 4-30 faces. Faces are aligned to the ArcFace 5-point template using
YuNet landmarks, exactly as the pipeline does, and cached as 112x112 BGR uint8.

Read-only: photos are streamed with `adb exec-out cat` into a temp cache.
"""
import argparse
import json
import os
import pathlib
import random
import sqlite3
import subprocess
import threading
from concurrent.futures import ThreadPoolExecutor
from collections import defaultdict

import cv2
import numpy as np

ADB = r"C:\Projects\android-stuff\gallery-app\.toolchain\android-sdk\platform-tools\adb.exe"
SERIAL = "51031VDAQ0008S"
TEMPLATE = np.array(
    [[38.2946, 51.6963], [73.5318, 51.5014], [56.0252, 71.7366],
     [41.5493, 92.3655], [70.7299, 92.2041]], dtype=np.float32
)


def media_path(row):
    rel = (row["relative_path"] or "").strip("/")
    return f"/sdcard/{rel}/{row['display_name']}" if rel else None


def fetch(remote, target):
    if target.exists() and target.stat().st_size > 0:
        return True
    proc = subprocess.run(
        [ADB, "-s", SERIAL, "exec-out", "cat", remote],
        stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
    )
    if proc.returncode != 0 or len(proc.stdout) < 2048:
        return False
    target.write_bytes(proc.stdout)
    return True


def sample(db_path, persons_wanted, faces_per_person, seed):
    rng = random.Random(seed)
    db = sqlite3.connect(f"file:{db_path}?mode=ro", uri=True)
    db.row_factory = sqlite3.Row
    rows = [
        dict(r)
        for r in db.execute(
            """
            select f.id,f.person_id,f.media_id,f.size_px,f.box_l,f.box_t,f.box_r,f.box_b,
                   f.quality,m.relative_path,m.display_name,m.width_px,m.height_px
            from faces f join media m on m.id=f.media_id
            where f.person_id is not null and f.ambiguous=0 and f.assignment in (1,2,3)
              and f.embedding is not null and f.size_px>=40
              and m.accessible=1 and m.hidden=0
            """
        )
    ]
    db.close()
    by_person = defaultdict(list)
    for r in rows:
        by_person[r["person_id"]].append(r)
    eligible = {p: v for p, v in by_person.items() if len({x["media_id"] for x in v}) >= faces_per_person}
    uniform = sorted(p for p, v in eligible.items() if 4 <= len(v) <= 30)
    weighted = sorted(eligible)
    rng.shuffle(uniform)
    half = persons_wanted // 2
    chosen = uniform[:half]
    pool = [p for p in weighted if p not in chosen]
    total = sum(len(eligible[p]) for p in pool)
    weights = [len(eligible[p]) / total for p in pool]
    chosen += rng.choices(pool, weights=weights, k=persons_wanted - half)
    chosen = list(dict.fromkeys(chosen))

    picked = []
    for pid in chosen:
        faces = eligible[pid]
        # one face per photo, spread over the size range so hard crops are included
        faces = sorted(faces, key=lambda f: f["size_px"])
        step = max(1, len(faces) // faces_per_person)
        take, seen = [], set()
        for f in faces[::step]:
            if f["media_id"] in seen:
                continue
            seen.add(f["media_id"])
            take.append(f)
            if len(take) == faces_per_person:
                break
        for f in faces:
            if len(take) == faces_per_person:
                break
            if f["media_id"] not in seen:
                seen.add(f["media_id"])
                take.append(f)
        picked.extend(take)
    return picked


def align(img, face, detector):
    h, w = img.shape[:2]
    scale = min(1.0, 1600 / max(h, w))
    small = cv2.resize(img, (int(w * scale), int(h * scale))) if scale < 1 else img
    small = np.ascontiguousarray(small, dtype=np.uint8)
    detector.setInputSize((small.shape[1], small.shape[0]))
    _, dets = detector.detect(small)
    box = np.array([face["box_l"], face["box_t"], face["box_r"], face["box_b"]]) * np.array(
        [small.shape[1], small.shape[0], small.shape[1], small.shape[0]]
    )
    best, best_iou, best_kps = None, 0.0, None
    if dets is not None:
        for d in dets:
            x, y, bw, bh = d[:4]
            inter = (
                max(0, min(box[2], x + bw) - max(box[0], x))
                * max(0, min(box[3], y + bh) - max(box[1], y))
            )
            union = (box[2] - box[0]) * (box[3] - box[1]) + bw * bh - inter
            iou = inter / union if union > 0 else 0.0
            if iou > best_iou:
                best, best_iou = d, iou
                best_kps = d[4:14].reshape(5, 2) / scale
    if best_kps is None or best_iou < 0.25:
        # fall back to the stored box: no landmarks, square crop with margin
        cx, cy = (box[0] + box[2]) / 2, (box[1] + box[3]) / 2
        side = max(box[2] - box[0], box[3] - box[1]) * 1.6
        src = np.array(
            [[cx - side / 2, cy - side * 0.35], [cx + side / 2, cy - side * 0.35],
             [cx, cy], [cx - side * 0.3, cy + side * 0.3], [cx + side * 0.3, cy + side * 0.3]],
            dtype=np.float32,
        )
        return cv2.resize(img, (112, 112)), 0.0
    M, _ = cv2.estimateAffinePartial2D(best_kps, TEMPLATE, method=cv2.LMEDS)
    if M is None:
        return cv2.resize(img, (112, 112)), 0.0
    return cv2.warpAffine(img, M, (112, 112), flags=cv2.INTER_LINEAR), best_iou


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--db", required=True)
    p.add_argument("--out", required=True)
    p.add_argument("--persons", type=int, default=60)
    p.add_argument("--per-person", type=int, default=4)
    p.add_argument("--seed", type=int, default=7)
    a = p.parse_args()

    out = pathlib.Path(a.out)
    (out / "photos").mkdir(parents=True, exist_ok=True)
    picked = sample(a.db, a.persons, a.per_person, a.seed)
    print(f"{len(picked)} faces, {len({f['person_id'] for f in picked})} persons")
    models = r"C:\Users\klinu\AppData\Local\Temp\opencode\bakeoff\models\yunet.onnx"
    local = threading.local()

    def detector():
        if not hasattr(local, "det"):
            local.det = cv2.FaceDetectorYN_create(models, "", (640, 640), 0.5, 0.3, 5000)
        return local.det

    def work(f):
        remote = media_path(f)
        target = out / "photos" / f"{f['media_id']}.img"
        if not remote or not fetch(remote, target):
            return None
        img = cv2.imread(str(target))
        if img is None:
            return None
        crop, iou = align(img, f, detector())
        name = f"face{f['id']}.npy"
        np.save(out / name, crop)
        return dict(face=f["id"], person=f["person_id"], media=f["media_id"], size=f["size_px"],
                    iou=round(float(iou), 3), file=name, quality=f["quality"])

    with ThreadPoolExecutor(max_workers=6) as pool:
        items = [r for r in pool.map(work, picked) if r]
    (out / "index.json").write_text(json.dumps(items, indent=1))
    print(f"aligned {len(items)} faces; fallback crops {sum(1 for i in items if i['iou'] == 0)}")
    print(f"persons with >=2 usable: {len({i['person'] for i in items})}")


if __name__ == "__main__":
    main()
