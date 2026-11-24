"""Person-level near-neighbour report (read-only).

For every pair of people that share a measurable neighbourhood, report:
  centroid, strongest face pair, evidence photos on each side at .62, shared photos,
  same-photo contradictions, and whether the pair is each person's best match.

The output is a triage list, not a verdict. Visual sheets decide.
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
        select f.id,f.media_id,f.person_id,f.cluster_id,f.quality,f.embedding,
               f.embedding_producer,f.embedding_revision,m.revision media_revision,
               m.accessible,m.hidden,m.day_taken
        from faces f join media m on m.id=f.media_id
        where f.embedding is not null and f.assignment between 0 and 3
          and m.accessible=1 and m.hidden=0 order by f.id""")]
    persons = {
        int(r["id"]): dict(name=(r["name"] or "").strip(), hidden=int(r["hidden"]))
        for r in db.execute("select id,name,hidden from persons")
    }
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
    p.add_argument("--top", type=int, default=3)
    args = p.parse_args()
    faces, x, persons = load(args.catalog)
    groups = {}
    for i, f in enumerate(faces):
        if f["person_id"] is not None:
            groups.setdefault(int(f["person_id"]), []).append(i)
    ids = sorted(groups)
    cents = {}
    for pid in ids:
        c = x[groups[pid]].astype(np.float64).sum(axis=0)
        n = np.linalg.norm(c)
        cents[pid] = (c / n).astype(np.float32)

    rows = []
    for ai, a in enumerate(ids):
        scored = []
        for b in ids:
            if a == b:
                continue
            cs = float(cents[a] @ cents[b])
            if cs < .30:
                continue
            ia, ib = groups[a], groups[b]
            sim = x[ia] @ x[ib].T
            mx = float(sim.max())
            ia_idx, ib_idx = np.where(sim >= .62)
            ev_a = len({faces[ia[i]]["media_id"] for i in ia_idx})
            ev_b = len({faces[ib[j]]["media_id"] for j in ib_idx})
            shared = {faces[i]["media_id"] for i in ia} & {faces[j]["media_id"] for j in ib}
            conflicts = 0
            for m in shared:
                sa = [i for i in ia if faces[i]["media_id"] == m]
                sb = [j for j in ib if faces[j]["media_id"] == m]
                if float((x[sa] @ x[sb].T).min()) < .50:
                    conflicts += 1
            scored.append(
                dict(
                    other=b,
                    name=persons.get(b, {}).get("name", ""),
                    centroid=round(cs, 3),
                    max_cross=round(mx, 3),
                    photos_a=len({faces[i]["media_id"] for i in ia}),
                    photos_b=len({faces[j]["media_id"] for j in ib}),
                    evidence_a=ev_a,
                    evidence_b=ev_b,
                    shared=len(shared),
                    conflicts=conflicts,
                )
            )
        scored.sort(key=lambda z: (-z["centroid"], -z["max_cross"]))
        rows.append(
            dict(
                id=a,
                name=persons.get(a, {}).get("name", ""),
                faces=len(groups[a]),
                photos=len({faces[i]["media_id"] for i in groups[a]}),
                neighbours=scored[: args.top],
            )
        )
    out = dict(faces=len(faces), people=len(ids), rows=rows)
    text = json.dumps(out, indent=1)
    if args.output:
        pathlib.Path(args.output).write_text(text, encoding="utf-8")
        print("wrote", args.output)
    # print the strongest small-to-large asymmetries
    print(f"{'A':>5} {'nameA':>12} {'phA':>4} {'B':>5} {'nameB':>12} {'phB':>4} {'cent':>5} {'max':>5} {'evA':>3} {'evB':>3} {'shr':>3}")
    flat = []
    for r in rows:
        for n in r["neighbours"]:
            if n["centroid"] >= .55 and n["max_cross"] >= .60:
                flat.append((r, n))
    flat.sort(key=lambda z: -(z[1]["centroid"]))
    for r, n in flat[:60]:
        print(
            f"{r['id']:>5} {r['name'][:12]:>12} {r['photos']:>4} {n['other']:>5} {n['name'][:12]:>12}"
            f" {n['photos_b']:>4} {n['centroid']:>5.2f} {n['max_cross']:>5.2f}"
            f" {n['evidence_a']:>3} {n['evidence_b']:>3} {n['shared']:>3}"
        )


if __name__ == "__main__":
    main()
