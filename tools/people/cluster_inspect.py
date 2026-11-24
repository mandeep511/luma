"""Read-only cluster inventory and overlap audit for the live Luma catalog.

Nothing here writes to the catalog. Inputs contain private biometric vectors; keep the
database and outputs outside Git (this tool only prints aggregate numbers and ids).

What it measures, per cluster (not per person):
  - face count, distinct-photo count, cohesion (mean cross-photo cosine)
  - centroid, nearest other cluster, nearest person centroid, nearest single face
  - how many members have a stronger external neighbour than their own group
  - split structure at several cosine edges (are two identities fused?)
  - same-photo contradictions (two faces on one photo claimed by different groups)

Clusters are the unit the refiner publishes. A person may own several clusters.
"""
import argparse
import collections
import json
import os
import pathlib
import sqlite3

os.environ.setdefault("OPENBLAS_NUM_THREADS", "1")
import numpy as np


def load(db_path, include_hidden=False):
    db = sqlite3.connect(f"file:{pathlib.Path(db_path).resolve().as_posix()}?mode=ro", uri=True)
    db.row_factory = sqlite3.Row
    q = """
        select f.id, f.media_id, f.person_id, f.cluster_id, f.assignment, f.ambiguous,
               f.quality, f.size_px, f.embedding, f.embedding_producer, f.embedding_revision,
               m.revision as media_revision, m.accessible, m.hidden, m.date_taken,
               m.day_taken, m.relative_path, m.kind
        from faces f join media m on m.id = f.media_id
        where f.embedding is not null and f.assignment between 0 and 3
    """
    if not include_hidden:
        q += " and m.accessible = 1 and m.hidden = 0"
    rows = [dict(r) for r in db.execute(q)]
    persons = {
        int(r["id"]): dict(
            id=int(r["id"]),
            name=(r["name"] or "").strip(),
            hidden=int(r["hidden"]),
            photo_count=int(r["photo_count"]),
        )
        for r in db.execute("select id,name,hidden,photo_count from persons")
    }
    clusters = {
        int(r["id"]): dict(
            id=int(r["id"]), person_id=r["person_id"], face_count=int(r["face_count"])
        )
        for r in db.execute("select id,person_id,face_count from face_clusters")
    }
    db.close()

    keep, vectors, stale = [], [], 0
    for r in rows:
        if r["embedding_producer"] is None:
            stale += 1
            continue
        if r["embedding_revision"] != r["media_revision"]:
            stale += 1
            continue
        if r["size_px"] < 40:
            stale += 1
            continue
        v = np.frombuffer(r["embedding"], dtype=np.int8).astype(np.float32)
        if not v.size:
            stale += 1
            continue
        n = float(np.linalg.norm(v))
        if not np.isfinite(n) or n <= 1e-6:
            stale += 1
            continue
        keep.append(r)
        vectors.append(v / n)
    x = np.asarray(vectors, dtype=np.float32)
    return keep, x, persons, clusters, stale


def cohesion(x, idx):
    """Exact mean cosine over cross-photo ordered pairs (same formula as the refiner)."""
    if len(idx) < 2:
        return 1.0
    v = x[idx].astype(np.float64)
    media = np.asarray([rows[i]["media_id"] for i in idx])
    total = v.sum(axis=0)
    num = float(total @ total)
    for m in np.unique(media):
        photo = v[media == m].sum(axis=0)
        num -= float(photo @ photo)
    counts = np.array([int((media == m).sum()) for m in np.unique(media)], dtype=np.float64)
    den = float(len(idx)) ** 2 - float((counts**2).sum())
    return 1.0 if den == 0 else num / den


def centroid(x, idx):
    c = x[idx].astype(np.float64).sum(axis=0)
    n = np.linalg.norm(c)
    return (c / n).astype(np.float32) if n > 0 else c.astype(np.float32)


def pct(a, q):
    return float(np.quantile(a, q)) if len(a) else float("nan")


def pick(idx, n, rows):
    """Highest-quality, one per photo, at most n."""
    order = sorted(idx, key=lambda i: (-(rows[i]["quality"] or 0.0), rows[i]["id"]))
    out, seen = [], set()
    for i in order:
        if rows[i]["media_id"] in seen:
            continue
        out.append(i)
        seen.add(rows[i]["media_id"])
        if len(out) == n:
            break
    return out


def components(sim, members, edge):
    parent = list(range(len(members)))

    def root(a):
        while parent[a] != a:
            parent[a] = parent[parent[a]]
            a = parent[a]
        return a

    for a in range(len(members)):
        for b in range(a + 1, len(members)):
            if rows[members[a]]["media_id"] == rows[members[b]]["media_id"]:
                continue
            if sim[a, b] >= edge:
                ra, rb = root(a), root(b)
                if ra != rb:
                    parent[max(ra, rb)] = min(ra, rb)
    groups = collections.defaultdict(list)
    for a in range(len(members)):
        groups[root(a)].append(members[a])
    return sorted((v for v in groups.values()), key=len, reverse=True)


def main():
    p = argparse.ArgumentParser()
    p.add_argument("catalog")
    p.add_argument("--output")
    p.add_argument("--top", type=int, default=60)
    args = p.parse_args()
    global rows
    rows, x, persons, clusters, stale = load(args.catalog)
    print(f"faces={len(rows)} vectors={x.shape} stale_or_ineligible={stale}")
    print("assignment counts:", dict(collections.Counter(r["assignment"] for r in rows)))
    print("ambiguous:", sum(1 for r in rows if r["ambiguous"]))

    by_cluster = collections.defaultdict(list)
    for i, r in enumerate(rows):
        if r["cluster_id"] is not None:
            by_cluster[int(r["cluster_id"])].append(i)
    by_person = collections.defaultdict(list)
    for i, r in enumerate(rows):
        if r["person_id"] is not None:
            by_person[int(r["person_id"])].append(i)

    cl_cent = {c: centroid(x, idx) for c, idx in by_cluster.items()}
    pe_cent = {p: centroid(x, idx) for p, idx in by_person.items()}
    cl_ids = sorted(cl_cent)
    pe_ids = sorted(pe_cent)
    cl_mat = np.asarray([cl_cent[c] for c in cl_ids], dtype=np.float32)
    pe_mat = np.asarray([pe_cent[p] for p in pe_ids], dtype=np.float32)
    cl_sim = cl_mat @ cl_mat.T
    pe_sim = pe_mat @ pe_mat.T

    report = {"faces": len(rows), "clusters": [], "persons": [], "findings": []}

    for a, c in enumerate(cl_ids):
        idx = by_cluster[c]
        photos = {rows[i]["media_id"] for i in idx}
        owner = next((rows[i]["person_id"] for i in idx if rows[i]["person_id"] is not None), None)
        rep = pick(idx, 12, rows)
        sim = x[rep].astype(np.float32) @ x[rep].astype(np.float32).T
        parts = components(sim, rep, .50)
        part_sizes = [len(g) for g in parts]
        # nearest other cluster / person centroid
        others = [(float(cl_sim[a, b]), cl_ids[b]) for b in range(len(cl_ids)) if b != a]
        nearest_cluster, nearest_cluster_id = max(others, default=(-1.0, -1))
        nearest_person, nearest_person_id = (-1.0, None)
        for b, p in enumerate(pe_ids):
            s = float(cl_mat[a] @ pe_mat[b])
            if s > nearest_person:
                nearest_person, nearest_person_id = s, p
        # how many members prefer an external cluster's centroid
        best_external = np.full(len(idx), -1.0, dtype=np.float32)
        for b in range(len(cl_ids)):
            if b == a:
                continue
            best_external = np.maximum(best_external, x[idx] @ cl_mat[b])
        prefer_external = int(((best_external - (x[idx] @ cl_cent[c])) > .04).sum())
        # same-photo contradiction inside the cluster
        conflict = 0
        for media in photos:
            members = [i for i in idx if rows[i]["media_id"] == media]
            if len(members) < 2:
                continue
            s = x[members].astype(np.float32) @ x[members].astype(np.float32).T
            np.fill_diagonal(s, 1.0)
            if float(s.min()) < .50:
                conflict += 1
        report["clusters"].append(
            dict(
                id=c,
                person=owner,
                person_name=persons.get(owner, {}).get("name") if owner else None,
                faces=len(idx),
                photos=len(photos),
                cohesion=round(cohesion(x, idx), 4),
                min_quality=round(min(float(rows[i]["quality"] or 0) for i in idx), 3),
                nearest_cluster=nearest_cluster_id,
                nearest_cluster_sim=round(nearest_cluster, 4),
                nearest_person=nearest_person_id,
                nearest_person_sim=round(nearest_person, 4),
                prefer_external=prefer_external,
                components_at_50=part_sizes[:6],
                same_photo_conflicts=conflict,
                db_face_count=clusters.get(c, {}).get("face_count"),
            )
        )

    for a, pid in enumerate(pe_ids):
        idx = by_person[pid]
        photos = {rows[i]["media_id"] for i in idx}
        others = [(float(pe_sim[a, b]), pe_ids[b]) for b in range(len(pe_ids)) if b != a]
        nearest, nid = max(others, default=(-1.0, None))
        report["persons"].append(
            dict(
                id=pid,
                name=persons.get(pid, {}).get("name"),
                hidden=persons.get(pid, {}).get("hidden"),
                faces=len(idx),
                photos=len(photos),
                cohesion=round(cohesion(x, idx), 4),
                nearest_person=nid,
                nearest_person_sim=round(nearest, 4),
                clusters=sorted({int(rows[i]["cluster_id"]) for i in idx if rows[i]["cluster_id"]}),
            )
        )

    # Findings, each an inspectable condition rather than a judgement.
    F = report["findings"]
    for c in report["clusters"]:
        if c["person"] is None and c["photos"] >= 2 and c["nearest_person_sim"] >= .50:
            F.append(dict(kind="unowned_cluster_near_person", **c))
        if c["person"] is not None and c["photos"] <= 5 and c["nearest_person"] not in (None, c["person"]) and c["nearest_person_sim"] >= .55:
            F.append(dict(kind="small_cluster_near_other_person", **c))
        if c["cohesion"] < .40 and c["faces"] >= 4:
            F.append(dict(kind="low_cohesion", **c))
        if c["components_at_50"] and len(c["components_at_50"]) > 1 and c["components_at_50"][1] >= 2:
            F.append(dict(kind="splits_at_50", **c))
        if c["same_photo_conflicts"]:
            F.append(dict(kind="same_photo_conflict", **c))
        if c["prefer_external"] >= max(2, c["faces"] // 4):
            F.append(dict(kind="external_pull", **c))
        if c["db_face_count"] != c["faces"]:
            F.append(dict(kind="stale_cluster_count", **c))
    for p in report["persons"]:
        if p["nearest_person_sim"] >= .60 and p["id"] != p["nearest_person"]:
            F.append(dict(kind="person_overlap", **p))
        if p["faces"] <= 4 and p["nearest_person_sim"] >= .50:
            F.append(dict(kind="tiny_person_near_other", **p))

    kinds = collections.Counter(f["kind"] for f in F)
    print("findings:", dict(kinds))
    print(f"clusters={len(cl_ids)} persons_with_vectors={len(pe_ids)}")
    report["finding_counts"] = dict(kinds)
    text = json.dumps(report, indent=1, default=str)
    if args.output:
        pathlib.Path(args.output).write_text(text, encoding="utf-8")
        print("wrote", args.output)
    else:
        print(text[:4000])


if __name__ == "__main__":
    main()
