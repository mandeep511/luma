"""Read-only ambiguity audit for the current People catalog.

For every ambiguous, visible, current-vector face (size >= 40), find the best matching
person and count independent supporting photos on both sides. Reports the strong misses
that a regeneration or an attachment rule should recover, and the unowned two-photo
clusters with their best person match.

No image reads and no writes. Private ids only.
"""
import argparse
import json
import os
import pathlib
import sqlite3

os.environ.setdefault("OPENBLAS_NUM_THREADS", "1")
import numpy as np


def main():
    p = argparse.ArgumentParser()
    p.add_argument("catalog")
    p.add_argument("--output")
    p.add_argument("--top", type=int, default=80)
    a = p.parse_args()
    db = sqlite3.connect(f"file:{pathlib.Path(a.catalog).resolve().as_posix()}?mode=ro", uri=True)
    db.row_factory = sqlite3.Row
    rows = [dict(r) for r in db.execute("""
        select f.id,f.media_id,f.person_id,f.cluster_id,f.assignment,f.ambiguous,f.quality,
               f.size_px,f.embedding,f.embedding_producer,f.embedding_revision,
               m.revision media_revision,m.accessible,m.hidden,m.day_taken
        from faces f join media m on m.id=f.media_id
        where m.accessible=1 and m.hidden=0
        order by f.id""")]
    persons = {int(r["id"]): (r["name"] or "").strip() for r in db.execute("select id,name from persons")}
    db.close()
    vecs, faces = [], []
    for r in rows:
        if not r["embedding"] or not r["embedding_producer"]:
            continue
        if r["embedding_revision"] != r["media_revision"] or r["size_px"] < 40:
            continue
        v = np.frombuffer(r["embedding"], dtype=np.int8).astype(np.float32)
        n = float(np.linalg.norm(v))
        if n <= 1e-6:
            continue
        vecs.append(v / n)
        faces.append(r)
    x = np.asarray(vecs, dtype=np.float32)
    by_person = {}
    for i, f in enumerate(faces):
        if f["person_id"] is not None:
            by_person.setdefault(int(f["person_id"]), []).append(i)
    amb = [i for i, f in enumerate(faces) if f["ambiguous"]]
    print(f"eligible={len(faces)} ambiguous_eligible={len(amb)} people={len(by_person)}")

    hist = {t: 0 for t in (.50, .55, .58, .60, .62, .65, .68, .72)}
    findings = []
    for i in amb:
        f = faces[i]
        best = -1.0
        best_pid = None
        best_support = 0
        second = -1.0
        for pid, idx in by_person.items():
            sim = x[idx] @ x[i]
            m = float(sim.max())
            if m > best:
                second = best
                best = m
                best_pid = pid
                best_support = len({faces[idx[j]]["media_id"] for j in np.flatnonzero(sim >= .55)})
            elif m > second:
                second = m
        if best < .50:
            continue
        for t in hist:
            if best >= t:
                hist[t] += 1
        if best >= .55:
            findings.append(
                dict(
                    face=f["id"],
                    media=f["media_id"],
                    day=f["day_taken"],
                    quality=round(f["quality"] or 0, 3),
                    size=f["size_px"],
                    person=best_pid,
                    person_name=persons.get(best_pid, ""),
                    best=round(best, 3),
                    margin=round(best - second, 3),
                    support_photos=best_support,
                )
            )
    findings.sort(key=lambda z: (-z["best"], -z["support_photos"]))
    print("ambiguous with person best >= threshold:", hist)
    print(
        "ambiguous best>=.55:",
        len(findings),
        "with >=2 supporting photos:",
        sum(1 for f in findings if f["support_photos"] >= 2),
        "with best>=.68 and >=2:",
        sum(1 for f in findings if f["best"] >= .68 and f["support_photos"] >= 2),
    )
    print(
        f"{'face':>8} {'media':>6} {'q':>5} {'px':>3} {'person':>7} {'best':>5} {'marg':>5}"
        f" {'supp':>4} {'name':>12}"
    )
    for f in findings[: a.top]:
        print(
            f"{f['face']:>8} {f['media']:>6} {f['quality']:>5.2f} {f['size']:>3}"
            f" {f['person']:>7} {f['best']:>5.3f} {f['margin']:>5.3f}"
            f" {f['support_photos']:>4} {f['person_name'][:12]:>12}"
        )

    # Unowned two-photo clusters: best person match and intra-pair similarity.
    clusters = {}
    for i, f in enumerate(faces):
        if f["cluster_id"] is not None and f["person_id"] is None:
            clusters.setdefault(int(f["cluster_id"]), []).append(i)
    pair_summary = []
    for cid, idx in clusters.items():
        if len({faces[i]["media_id"] for i in idx}) < 2:
            continue
        best = -1.0
        pid = None
        for p, pidx in by_person.items():
            s = float((x[idx] @ x[pidx].T).max())
            if s > best:
                best, pid = s, p
        intra = float((x[idx] @ x[idx].T).max())
        pair_summary.append(
            dict(
                cluster=cid,
                faces=[faces[i]["id"] for i in idx],
                best_person=pid,
                best=round(best, 3),
                intra=round(intra, 3),
            )
        )
    pair_summary.sort(key=lambda z: -z["best"])
    print("unowned pairs:", len(pair_summary), "best person max:", max(z["best"] for z in pair_summary))
    for z in pair_summary[:20]:
        print(z)
    out = dict(
        eligible=len(faces),
        ambiguous=len(amb),
        thresholds=hist,
        findings=findings,
        pairs=pair_summary,
    )
    if a.output:
        pathlib.Path(a.output).write_text(json.dumps(out, indent=1), encoding="utf-8")
        print("wrote", a.output)


if __name__ == "__main__":
    main()
