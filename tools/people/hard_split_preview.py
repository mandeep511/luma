"""Experimental complete-linkage triage for small clusters (read-only).

NOT a production rule. It flags a cluster that has no cross-photo face at `--edge` (default .72)
between two substantial components. The 25 November audit rejected using this as an automatic
split: person 1806 is one man across two occasions and the rule cut him in two, while it did
correctly separate person 1852's two women. It is retained to find review candidates, not to
change grouping.
"""
import argparse
import os
import pathlib
import sqlite3

os.environ.setdefault("OPENBLAS_NUM_THREADS", "1")
import numpy as np


def main():
    p = argparse.ArgumentParser()
    p.add_argument("catalog")
    p.add_argument("--edge", type=float, default=0.72)
    p.add_argument("--max-faces", type=int, default=12)
    p.add_argument("--min-photos", type=int, default=3)
    a = p.parse_args()
    db = sqlite3.connect(f"file:{pathlib.Path(a.catalog).resolve().as_posix()}?mode=ro", uri=True)
    db.row_factory = sqlite3.Row
    rows = [dict(r) for r in db.execute("""
        select f.id,f.media_id,f.person_id,f.cluster_id,f.quality,f.size_px,f.embedding,
               f.embedding_producer,f.embedding_revision,m.revision media_revision,
               m.accessible,m.hidden
        from faces f join media m on m.id=f.media_id
        where f.embedding is not null and f.assignment between 1 and 3 and f.ambiguous=0
          and m.accessible=1 and m.hidden=0 order by f.id""")]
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
    x = np.asarray(vecs, dtype=np.float32)
    groups = {}
    for i, r in enumerate(keep):
        if r["cluster_id"] is not None:
            groups.setdefault(int(r["cluster_id"]), []).append(i)

    for cid, idx in sorted(groups.items(), key=lambda kv: len(kv[1])):
        if len(idx) > a.max_faces:
            continue
        parent = list(range(len(idx)))

        def root(v):
            while parent[v] != v:
                parent[v] = parent[parent[v]]
                v = parent[v]
            return v

        for i in range(len(idx)):
            for j in range(i + 1, len(idx)):
                if keep[idx[i]]["media_id"] == keep[idx[j]]["media_id"]:
                    continue
                if float(x[idx[i]] @ x[idx[j]]) < a.edge:
                    continue
                ri, rj = root(i), root(j)
                if ri != rj:
                    parent[max(ri, rj)] = min(ri, rj)
        comp = {}
        for i in range(len(idx)):
            comp.setdefault(root(i), []).append(idx[i])
        parts = list(comp.values())
        substantial = [q for q in parts if len({keep[i]["media_id"] for i in q}) >= a.min_photos]
        if len(substantial) < 2:
            continue
        person = next((keep[i]["person_id"] for i in idx if keep[i]["person_id"]), None)
        print(
            f"cluster={cid} person={person} faces={len(idx)} "
            f"parts={[len(q) for q in parts]} photos={[len({keep[i]['media_id'] for i in q}) for q in parts]}"
        )
        for n, q in enumerate(parts):
            ids = ",".join(str(keep[i]["id"]) for i in q)
            print(f"  part{n} faces={ids}")


if __name__ == "__main__":
    main()
