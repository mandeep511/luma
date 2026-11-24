"""Screen every cluster pair for cross-photo evidence, cheaply then exactly.

Stage 1: eight highest-quality representatives per cluster, one per photo.
Stage 2: for pairs whose representative max is >= --screen, compute the full matrix and
report evidence photos, centroid, shared photos and contradictions.

This catches profile fragments whose centroids are diluted by hard angles, without an O(n^2)
scan over every face.
"""
import argparse
import json
import os
import pathlib
import sqlite3

os.environ.setdefault("OPENBLAS_NUM_THREADS", "1")
import numpy as np


def load(db_path):
    db = sqlite3.connect(f"file:{pathlib.Path(db_path).resolve().as_posix()}?mode=ro", uri=True)
    db.row_factory = sqlite3.Row
    rows = [dict(r) for r in db.execute("""
        select f.id,f.media_id,f.person_id,f.cluster_id,f.assignment,f.quality,f.embedding,
               f.embedding_producer,f.embedding_revision,m.revision media_revision,
               m.accessible,m.hidden,m.day_taken
        from faces f join media m on m.id=f.media_id
        where f.embedding is not null and f.assignment between 0 and 3
          and m.accessible=1 and m.hidden=0 order by f.id""")]
    persons = {int(r["id"]): (r["name"] or "").strip() for r in db.execute("select id,name from persons")}
    db.close()
    keep, vecs = [], []
    for r in rows:
        if not r["embedding_producer"] or r["embedding_revision"] != r["media_revision"]:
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
    p.add_argument("--screen", type=float, default=0.60)
    p.add_argument("--evidence", type=int, default=2)
    args = p.parse_args()
    faces, x, persons = load(args.catalog)
    groups = {}
    for i, f in enumerate(faces):
        if f["cluster_id"] is not None:
            groups.setdefault(int(f["cluster_id"]), []).append(i)
    ids = sorted(groups)
    reps = {}
    for c in ids:
        idx = groups[c]
        by_photo = {}
        for i in idx:
            m = faces[i]["media_id"]
            if m not in by_photo or (faces[i]["quality"] or 0) > (faces[by_photo[m]]["quality"] or 0):
                by_photo[m] = i
        pool = sorted(by_photo.values(), key=lambda i: -(faces[i]["quality"] or 0))
        reps[c] = pool[:8]
    flat = [(c, i) for c in ids for i in reps[c]]
    mat = np.asarray([x[i] for _, i in flat], dtype=np.float32)
    sim = mat @ mat.T
    owner = {}
    for c, i in flat:
        owner.setdefault(c, set()).add(i)
    start = {}
    at = 0
    for c in ids:
        start[c] = at
        at += len(reps[c])
    pairs = []
    for ai, a in enumerate(ids):
        sa = start[a]
        for b in ids[ai + 1:]:
            sb = start[b]
            block = sim[sa:sa + len(reps[a]), sb:sb + len(reps[b])]
            screen = float(block.max())
            if screen < args.screen:
                continue
            ia, ib = groups[a], groups[b]
            full = x[ia] @ x[ib].T
            mx = float(full.max())
            if mx < args.screen:
                continue
            pos = np.where(full >= .62)
            ev_a = len({faces[ia[i]]["media_id"] for i in pos[0]})
            ev_b = len({faces[ib[j]]["media_id"] for j in pos[1]})
            if min(ev_a, ev_b) < args.evidence:
                continue
            ca = x[ia].sum(0)
            cb = x[ib].sum(0)
            ca /= np.linalg.norm(ca)
            cb /= np.linalg.norm(cb)
            shared = {faces[i]["media_id"] for i in ia} & {faces[j]["media_id"] for j in ib}
            conflicts = 0
            for m in shared:
                la = [i for i in ia if faces[i]["media_id"] == m]
                lb = [j for j in ib if faces[j]["media_id"] == m]
                if float((x[la] @ x[lb].T).min()) < .50:
                    conflicts += 1
            pa = next((faces[i]["person_id"] for i in ia if faces[i]["person_id"]), None)
            pb = next((faces[j]["person_id"] for j in ib if faces[j]["person_id"]), None)
            pairs.append(dict(
                a=a, b=b, person_a=pa, person_b=pb,
                name_a=persons.get(pa, ""), name_b=persons.get(pb, ""),
                photos_a=len({faces[i]["media_id"] for i in ia}),
                photos_b=len({faces[j]["media_id"] for j in ib}),
                centroid=round(float(ca @ cb), 3),
                max_cross=round(mx, 3),
                evidence_a=ev_a, evidence_b=ev_b,
                shared=len(shared), conflicts=conflicts,
            ))
    pairs.sort(key=lambda z: (-z["max_cross"], -min(z["evidence_a"], z["evidence_b"])))
    out = dict(faces=len(faces), clusters=len(ids), pairs=pairs)
    if args.output:
        pathlib.Path(args.output).write_text(json.dumps(out, indent=1), encoding="utf-8")
        print("wrote", args.output)
    print(f"{'A':>18} {'B':>18} {'max':>5} {'cent':>5} {'phA':>4} {'phB':>4} {'evA':>3} {'evB':>3} {'shr':>3} {'con':>3}  persons")
    for r in pairs[:80]:
        print(
            f"{r['a']:>18} {r['b']:>18} {r['max_cross']:>5.2f} {r['centroid']:>5.2f}"
            f" {r['photos_a']:>4} {r['photos_b']:>4} {r['evidence_a']:>3} {r['evidence_b']:>3}"
            f" {r['shared']:>3} {r['conflicts']:>3}  {r['person_a']}/{r['person_b']}"
        )


if __name__ == "__main__":
    main()
