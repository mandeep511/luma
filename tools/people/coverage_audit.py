"""Coverage audit: why faces are ungrouped, and what a better setup could recover.

Read-only over a catalog snapshot. Answers three questions with numbers:

1. Where do ungrouped faces sit relative to the people we already have?
   (If they are far from every person, attaching can never recover them.)
2. How many have *any* cross-photo partner? That is the hard ceiling on coverage
   for the current embedding model - a face with no partner cannot be grouped.
3. How much of the ungrouped pool forms multi-photo groups under a hub-resistant
   linkage (reciprocal kNN) instead of plain single-linkage union?

Usage:
  python tools/people/coverage_audit.py --db <catalog.db> [--min-px 40]
"""
import argparse
import sqlite3
from collections import defaultdict

import numpy as np

MIN_FACES = 3  # smallest person with a stable centroid


def load(db_path, min_px):
    db = sqlite3.connect(f"file:{db_path}?mode=ro", uri=True)
    db.row_factory = sqlite3.Row
    rows = [
        dict(r)
        for r in db.execute(
            "select f.id,f.media_id,f.person_id,f.assignment,f.ambiguous,f.size_px,"
            "f.quality,f.embedding from faces f "
            "where f.embedding is not null and f.size_px>=?",
            (min_px,),
        )
    ]
    db.close()
    vecs, meta = [], []
    for r in rows:
        v = np.frombuffer(r["embedding"], dtype=np.int8).astype(np.float32)
        n = np.linalg.norm(v)
        if n > 0:
            vecs.append(v / n)
            meta.append(r)
    return np.asarray(vecs, dtype=np.float32), meta


def components(adj):
    n = len(adj)
    seen = np.zeros(n, bool)
    out = []
    for s in range(n):
        if seen[s] or not adj[s].any():
            continue
        stack, comp = [s], []
        seen[s] = True
        while stack:
            i = stack.pop()
            comp.append(i)
            for j in np.where(adj[i] & ~seen)[0].tolist():
                seen[j] = True
                stack.append(j)
        out.append(comp)
    return out


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--db", required=True)
    p.add_argument("--min-px", type=int, default=40)
    a = p.parse_args()

    V, meta = load(a.db, a.min_px)
    n = len(meta)
    media = np.array([m["media_id"] for m in meta])
    person = np.array([-1 if m["person_id"] is None else m["person_id"] for m in meta])
    assigned = (person >= 0) & np.array([m["ambiguous"] == 0 for m in meta]) & np.isin(
        [m["assignment"] for m in meta], (1, 2, 3)
    )
    parked = (person < 0) & np.array([m["assignment"] != 5 for m in meta])
    print(f"faces {n} | assigned {assigned.sum()} | parked {parked.sum()}")

    # 1. distance to the people we already have
    by_person = defaultdict(list)
    for i in np.where(assigned)[0]:
        by_person[person[i]].append(i)
    keep = {pid: v for pid, v in by_person.items() if len(v) >= MIN_FACES}
    pids = list(keep)
    P = np.stack([V[keep[pid]].mean(axis=0) for pid in pids])
    P /= np.linalg.norm(P, axis=1, keepdims=True)
    col_of = {pid: k for k, pid in enumerate(pids)}
    # A face cannot match a person through a face on its own photo.
    persons_on_media = defaultdict(set)
    for pid in pids:
        for i in keep[pid]:
            persons_on_media[meta[i]["media_id"]].add(col_of[pid])
    best_person = np.full(n, -1.0, dtype=np.float32)
    for s in range(0, n, 512):
        e = min(s + 512, n)
        A = V[s:e] @ P.T
        for r, i in enumerate(range(s, e)):
            blocked = persons_on_media.get(meta[i]["media_id"])
            if blocked:
                A[r, list(blocked)] = -1.0
        best_person[s:e] = A.max(axis=1)

    # 2. any cross-photo partner at all -> the ceiling
    best_any = np.full(n, -1.0, dtype=np.float32)
    for s in range(0, n, 512):
        e = min(s + 512, n)
        S = V[s:e] @ V.T
        S[media[s:e, None] == media[None, :]] = -1.0
        best_any[s:e] = S.max(axis=1)

    pk = parked
    print("\n-- parked faces vs existing people (centroid of >= %d faces)" % MIN_FACES)
    for t in (0.40, 0.45, 0.50):
        print(f"  >= {t:.2f}: {int((best_person[pk] >= t).sum()):5d} could attach to a person")
    print("\n-- ceiling: parked faces with a cross-photo partner")
    for t in (0.35, 0.40, 0.45, 0.50):
        linked = int((best_any[pk] >= t).sum())
        print(
            f"  >= {t:.2f}: {linked:5d} ({100*linked/pk.sum():4.1f}%) -> "
            f"best case {assigned.sum()+linked} = "
            f"{100*(assigned.sum()+linked)/n:4.1f}% of all faces"
        )
    print(f"  no partner at .45: {int((best_any[pk] < 0.45).sum())} faces")

    # 3. recoverable structure in the parked pool
    idx = np.where(pk)[0]
    S = V[idx] @ V[idx].T
    med = media[idx]
    cross = med[:, None] != med[None, :]
    np.fill_diagonal(cross, False)
    print("\n-- parked pool structure (share of parked faces in a multi-photo group)")

    def report(tag, adj):
        comps = [g for g in components(adj) if len({med[i] for i in g}) >= 2]
        sizes = sorted((len(g) for g in comps), reverse=True)
        faces = sum(sizes)
        small = sum(s for s in sizes if s <= 60)
        print(
            f"  {tag:26s} {faces:5d} faces ({100*faces/len(idx):4.1f}%), "
            f"groups {len(comps):4d}, largest {sizes[:4]}, "
            f"{100*small/len(idx):4.1f}% in groups <= 60"
        )

    for t in (0.45, 0.50):
        report(f"plain union t={t:.2f}", cross & (S >= t))
    k = 5
    masked = np.where(cross, S, -1.0)
    nn = np.argpartition(-masked, k, axis=1)[:, :k]
    top = np.zeros_like(S, dtype=bool)
    top[np.repeat(np.arange(len(idx)), k), nn.ravel()] = True
    for t in (0.40, 0.45, 0.50):
        report(f"reciprocal kNN k={k} t={t:.2f}", top & top.T & (S >= t))


if __name__ == "__main__":
    main()
