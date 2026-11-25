"""Read-only calibration for People "Nearby photos" (docs/research/people-nearby-2026-11-25.md).

Builds strong face anchors from a catalog snapshot, holds out every fifth face photo, and measures
how many held-out positives and sampled near-person negatives a time + whole-image-vector rule
accepts. Negatives are unlabelled, so the table is triage evidence, not ground truth.

Usage:
  python tools/people/nearby_moments.py path/to/luma-catalog.db
Requires numpy. The database is opened read-only; WAL must be beside it.
"""
import argparse
import os
import pathlib
import sqlite3

os.environ.setdefault("OPENBLAS_NUM_THREADS", "1")
import numpy as np


def load(db_path):
    db = sqlite3.connect(f"file:{pathlib.Path(db_path).resolve().as_posix()}?mode=ro", uri=True)
    db.row_factory = sqlite3.Row
    media = {
        int(r["id"]): dict(
            time=int(r["sort_taken"]),
            kind=int(r["kind"]),
            accessible=int(r["accessible"]),
            hidden=int(r["hidden"]),
        )
        for r in db.execute("select id,sort_taken,kind,accessible,hidden from media")
    }
    faces = {}
    for r in db.execute(
        "select media_id,person_id,assignment,quality,size_px,ambiguous from faces"
    ):
        faces.setdefault(int(r["media_id"]), []).append(dict(r))
    scales = None
    for r in db.execute("select scales from vector_spaces where space='image' and active=1"):
        scales = np.frombuffer(r["scales"], dtype="<f4").astype(np.float32)
    vectors = {}
    for r in db.execute(
        """select v.media_id,v.quant from media_vectors v
           join media m on m.id=v.media_id
           join kv_state k on k.`key`='ml.image.identity:'||m.id
             and k.value=v.model||':'||m.revision
           where v.space='image' and m.accessible=1 and m.hidden=0 and m.kind=0"""
    ):
        x = np.frombuffer(r["quant"], dtype=np.int8).astype(np.float32) * scales
        n = float(np.linalg.norm(x))
        if n > 0:
            vectors[int(r["media_id"])] = x / n
    db.close()
    return media, faces, vectors


def strong_anchor(faces, media_id, person_id, min_px, min_quality):
    for f in faces.get(media_id, ()):
        if f["person_id"] != person_id or f["assignment"] not in (1, 2, 3) or f["ambiguous"]:
            continue
        if f["assignment"] in (2, 3):
            return True
        if (f["quality"] or 0) >= min_quality and f["size_px"] >= min_px:
            return True
    return False


def main():
    p = argparse.ArgumentParser()
    p.add_argument("catalog")
    p.add_argument("--window", type=float, default=30)
    p.add_argument("--anchor-px", type=int, default=64)
    p.add_argument("--anchor-quality", type=float, default=.85)
    p.add_argument("--candidate-cap", type=int, default=500)
    args = p.parse_args()

    media, faces, vectors = load(args.catalog)
    dated = {m for m, v in media.items() if v["accessible"] == 1 and v["hidden"] == 0 and v["kind"] == 0 and v["time"] != -(2**63) and m in vectors}
    person_photos = {}
    for m in dated:
        for person in {f["person_id"] for f in faces.get(m, ()) if f["person_id"] is not None and f["assignment"] in (1, 2, 3)}:
            person_photos.setdefault(person, set()).add(m)
    by_time = sorted(dated, key=lambda m: media[m]["time"])
    times = np.array([media[m]["time"] for m in by_time], dtype=np.int64)
    window = int(args.window * 60_000)
    rng = np.random.default_rng(11)
    positives, negatives = [], []
    for person, photos in person_photos.items():
        if len(photos) < 20:
            continue
        anchors = sorted(
            (
                m
                for m in photos
                if m in vectors
                and strong_anchor(faces, m, person, args.anchor_px, args.anchor_quality)
            ),
            key=lambda m: media[m]["time"],
        )
        if len(anchors) < 2:
            continue
        anchor_times = np.array([media[m]["time"] for m in anchors], dtype=np.int64)
        anchor_vectors = np.stack([vectors[m] for m in anchors])
        ordered = sorted((m for m in photos if m in vectors), key=lambda m: media[m]["time"])
        for m in ordered[4::5]:
            t = media[m]["time"]
            i = np.searchsorted(anchor_times, t)
            lo, hi = max(0, i - 4), min(len(anchors), i + 4)
            if lo >= hi:
                continue
            gap = min(abs(int(anchor_times[j]) - t) for j in range(lo, hi)) / 60_000
            if gap > args.window:
                continue
            positives.append(float((anchor_vectors[lo:hi] @ vectors[m]).max()))
        sample = set()
        for m in anchors[:: max(1, len(anchors) // 120)]:
            a = np.searchsorted(times, media[m]["time"] - window, "left")
            b = np.searchsorted(times, media[m]["time"] + window, "right")
            sample.update(by_time[a:b])
        sample = [m for m in sample if m not in photos]
        rng.shuffle(sample)
        for m in sample[: args.candidate_cap]:
            t = media[m]["time"]
            i = np.searchsorted(anchor_times, t)
            lo, hi = max(0, i - 4), min(len(anchors), i + 4)
            if lo >= hi:
                continue
            gap = min(abs(int(anchor_times[j]) - t) for j in range(lo, hi)) / 60_000
            if gap > args.window:
                continue
            negatives.append(float((anchor_vectors[lo:hi] @ vectors[m]).max()))

    print(f"people evaluated={len(person_photos)} positives={len(positives)} negatives={len(negatives)}")
    print(f"{'threshold':>9} {'pos hit':>9} {'recall':>7} {'neg hit':>9} {'neg rate':>9} {'precision':>9}")
    for threshold in (.94, .95, .96, .97, .975, .98):
        tp = sum(1 for s in positives if s >= threshold)
        fp = sum(1 for s in negatives if s >= threshold)
        recall = tp / len(positives) if positives else 0
        rate = fp / len(negatives) if negatives else 0
        precision = tp / (tp + fp) if tp + fp else 0
        print(f"{threshold:>9.3f} {tp:>9} {recall:>7.3f} {fp:>9} {rate:>9.4f} {precision:>9.3f}")


if __name__ == "__main__":
    main()
