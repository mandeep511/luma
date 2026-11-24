"""Screen small clusters against large people for 'fragment adoption'.

A small cluster (<= small max photos) may be a fragment of a large person whose appearance
has many modes. The rule is deliberately asymmetric: it never merges two medium groups, which
is where lookalike family members live.

Conditions reported (the tool does not decide):
  support_small  distinct small photos with a face >= T to the large person
  support_large  distinct large photos with a face >= T to the small cluster
  max            strongest cross-photo cosine
  margin         best large person minus second-best large person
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
        select f.id,f.media_id,f.person_id,f.cluster_id,f.quality,f.size_px,f.embedding,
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
    p.add_argument("--small", type=int, default=15)
    p.add_argument("--large", type=int, default=30)
    p.add_argument("--t", type=float, default=0.55)
    p.add_argument("--min-support-small", type=int, default=2)
    p.add_argument("--min-support-large", type=int, default=3)
    p.add_argument("--min-max", type=float, default=0.60)
    args = p.parse_args()
    faces, x, persons = load(args.catalog)
    groups = {}
    for i, f in enumerate(faces):
        if f["person_id"] is not None:
            groups.setdefault(int(f["person_id"]), []).append(i)
    photos = {p: len({faces[i]["media_id"] for i in v}) for p, v in groups.items()}
    small = [p for p in groups if photos[p] <= args.small]
    large = [p for p in groups if photos[p] >= args.large]
    out = []
    for s in small:
        ia = groups[s]
        cand = []
        for l in large:
            if l == s:
                continue
            sim = x[ia] @ x[groups[l]].T
            mx = float(sim.max())
            pos = np.where(sim >= args.t)
            pos = [
                (i, j)
                for i, j in zip(*pos)
                if (faces[ia[i]]["quality"] or 0) >= .85
                and (faces[groups[l][j]]["quality"] or 0) >= .85
            ]
            ss = len({faces[ia[i]]["media_id"] for i, _ in pos})
            sl = len({faces[groups[l][j]]["media_id"] for _, j in pos})
            cand.append((mx, l, ss, sl))
        cand.sort(reverse=True)
        if not cand:
            continue
        mx, best, ss, sl = cand[0]
        second = cand[1][0] if len(cand) > 1 else -1.0
        if mx < args.min_max or ss < args.min_support_small or sl < args.min_support_large:
            continue
        if mx - second < .10:
            continue
        # exact cross-photo cohesion of the target, same identity as the refiner
        idx = groups[best]
        total = x[idx].astype(np.float64).sum(axis=0)
        num = float(total @ total)
        media = np.array([faces[i]["media_id"] for i in idx])
        for m in np.unique(media):
            photo = x[idx][media == m].astype(np.float64).sum(axis=0)
            num -= float(photo @ photo)
        counts = np.array([int((media == m).sum()) for m in np.unique(media)], dtype=np.float64)
        den = float(len(idx)) ** 2 - float((counts ** 2).sum())
        coh = 1.0 if den == 0 else num / den
        if coh < .42:
            continue
        out.append(dict(
            small=s, small_name=persons.get(s, ""), small_photos=photos[s],
            large=best, large_name=persons.get(best, ""), large_photos=photos[best],
            max_cross=round(mx, 3), margin=round(mx - second, 3),
            support_small=ss, support_large=sl,
            second=round(second, 3),
            target_cohesion=round(coh, 3),
        ))
    out.sort(key=lambda z: -z["max_cross"])
    if args.output:
        pathlib.Path(args.output).write_text(json.dumps(out, indent=1), encoding="utf-8")
    print(f"{'small':>6} {'ph':>3} {'name':>12} -> {'large':>6} {'ph':>4} {'name':>12} {'max':>5} {'marg':>5} {'sS':>3} {'sL':>3}")
    for r in out:
        print(f"{r['small']:>6} {r['small_photos']:>3} {r['small_name'][:12]:>12} -> {r['large']:>6}"
              f" {r['large_photos']:>4} {r['large_name'][:12]:>12} {r['max_cross']:>5.2f}"
              f" {r['margin']:>5.2f} {r['support_small']:>3} {r['support_large']:>3}")


if __name__ == "__main__":
    main()
