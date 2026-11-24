"""Pairwise cluster evidence from the live catalog (read-only).

For every pair of clusters, measure:
  - centroid cosine
  - best cross-photo face pair and its two photos
  - how many distinct photos on each side have a face >= .62 to the other cluster
  - how many members' best external match is this pair vs their own group
  - shared photos and same-photo contradictions
  - whether the pairing is the mutual best for both clusters

The point is to distinguish "same identity split across clusters" (symmetric, many photos,
no contradiction) from "lookalike family members" (asymmetric, few photos, or contradicted by
a shared photo).
"""
import argparse
import json
import math
import os
import pathlib
import sqlite3

os.environ.setdefault("OPENBLAS_NUM_THREADS", "1")
import numpy as np


def load(db_path):
    db = sqlite3.connect(f"file:{pathlib.Path(db_path).resolve().as_posix()}?mode=ro", uri=True)
    db.row_factory = sqlite3.Row
    rows = [dict(r) for r in db.execute("""
        select f.id,f.media_id,f.person_id,f.cluster_id,f.assignment,f.ambiguous,f.quality,
               f.size_px,f.embedding,f.embedding_producer,f.embedding_revision,
               m.revision media_revision,m.accessible,m.hidden,m.day_taken
        from faces f join media m on m.id=f.media_id
        where f.embedding is not null and f.assignment between 0 and 3
          and m.accessible=1 and m.hidden=0
        order by f.id""")]
    persons = {int(r["id"]): (r["name"] or "").strip() for r in db.execute("select id,name from persons")}
    db.close()
    keep, vecs = [], []
    for r in rows:
        if not r["embedding_producer"] or r["embedding_revision"] != r["media_revision"]:
            continue
        if r["size_px"] < 40:
            continue
        v = np.frombuffer(r["embedding"], dtype=np.int8).astype(np.float32)
        n = float(np.linalg.norm(v))
        if n <= 1e-6:
            continue
        keep.append(r)
        vecs.append(v / n)
    return keep, np.asarray(vecs, dtype=np.float32), persons


def main():
    p = argparse.ArgumentParser()
    p.add_argument("catalog")
    p.add_argument("--output")
    p.add_argument("--min-centroid", type=float, default=0.40)
    p.add_argument("--min-max", type=float, default=0.62)
    args = p.parse_args()
    faces, x, persons = load(args.catalog)
    groups = {}
    for i, f in enumerate(faces):
        if f["cluster_id"] is not None:
            groups.setdefault(int(f["cluster_id"]), []).append(i)

    def centroid(idx):
        c = x[idx].astype(np.float64).sum(axis=0)
        n = np.linalg.norm(c)
        return (c / n).astype(np.float32)

    ids = sorted(groups)
    cents = {c: centroid(groups[c]) for c in ids}
    # Per-cluster best external score, for symmetry.
    best_ext = {}
    for c in ids:
        best_ext[c] = (-1.0, None)
    pairs = []
    for ai, a in enumerate(ids):
        for b in ids[ai + 1:]:
            ca, cb = cents[a], cents[b]
            cs = float(ca @ cb)
            if cs < args.min_centroid:
                continue
            ia, ib = groups[a], groups[b]
            sim = x[ia] @ x[ib].T
            mx = float(sim.max())
            if mx < args.min_max:
                continue
            pa, pb = np.unravel_index(int(sim.argmax()), sim.shape)
            # Cross evidence at .62, distinct photos.
            rows_a, cols_b = np.where(sim >= .62)
            photos_a = {faces[ia[i]]["media_id"] for i in rows_a}
            photos_b = {faces[ib[j]]["media_id"] for j in cols_b}
            # Asymmetry: per-face best external.
            best_a = sim.max(axis=1)
            best_b = sim.max(axis=0)
            top_a = np.sort(best_a)[-min(6, len(best_a)):]
            top_b = np.sort(best_b)[-min(6, len(best_b)):]
            # Shared photos: same photo in both clusters.
            media_a = {}
            for i in ia:
                media_a.setdefault(faces[i]["media_id"], []).append(i)
            media_b = {}
            for j in ib:
                media_b.setdefault(faces[j]["media_id"], []).append(j)
            shared = set(media_a) & set(media_b)
            contradictions = 0
            for m in shared:
                s = x[media_a[m]] @ x[media_b[m]].T
                if float(s.min()) < .50:
                    contradictions += 1
            pair = dict(
                a=a,
                b=b,
                person_a=next((faces[i]["person_id"] for i in ia if faces[i]["person_id"]), None),
                person_b=next((faces[i]["person_id"] for i in ib if faces[i]["person_id"]), None),
                faces_a=len(ia),
                faces_b=len(ib),
                photos_a=len({faces[i]["media_id"] for i in ia}),
                photos_b=len({faces[i]["media_id"] for i in ib}),
                centroid=round(cs, 4),
                max_cross=round(mx, 4),
                max_photos=[int(faces[ia[pa]]["media_id"]), int(faces[ib[pb]]["media_id"])],
                evidence_photos_a=len(photos_a),
                evidence_photos_b=len(photos_b),
                top6_a=[round(float(v), 3) for v in top_a],
                top6_b=[round(float(v), 3) for v in top_b],
                shared_photos=len(shared),
                same_photo_conflicts=contradictions,
                day_a=[int(faces[i]["day_taken"]) for i in ia[:1]],
                day_b=[int(faces[i]["day_taken"]) for i in ib[:1]],
            )
            if cs > best_ext[a][0]:
                best_ext[a] = (cs, b)
            if cs > best_ext[b][0]:
                best_ext[b] = (cs, a)
            pairs.append(pair)
    for pr in pairs:
        pr["mutual_best"] = best_ext.get(pr["a"], (0, None))[1] == pr["b"] and best_ext.get(
            pr["b"], (0, None)
        )[1] == pr["a"]
        pa, pb = pr["person_a"], pr["person_b"]
        pr["person_a_name"] = persons.get(pa, "") if pa else None
        pr["person_b_name"] = persons.get(pb, "") if pb else None
    pairs.sort(key=lambda z: (-(z["centroid"]), -z["max_cross"]))
    out = dict(faces=len(faces), clusters=len(ids), pairs=pairs)
    text = json.dumps(out, indent=1)
    if args.output:
        pathlib.Path(args.output).write_text(text, encoding="utf-8")
        print("wrote", args.output, "pairs", len(pairs))
    # Console summary: the strongest, most symmetric pairs.
    print(f"{'A':>18} {'B':>18} {'c':>5} {'max':>5} {'phA':>4} {'phB':>4} {'evA':>4} {'evB':>4} {'shared':>5} {'mut':>4}  persons")
    for pr in pairs[:40]:
        print(
            f"{pr['a']:>18} {pr['b']:>18} {pr['centroid']:>5.2f} {pr['max_cross']:>5.2f}"
            f" {pr['photos_a']:>4} {pr['photos_b']:>4} {pr['evidence_photos_a']:>4}"
            f" {pr['evidence_photos_b']:>4} {pr['shared_photos']:>5}"
            f" {str(pr['mutual_best'])[0]:>4}  {pr['person_a']}/{pr['person_b']}"
        )


if __name__ == "__main__":
    main()
