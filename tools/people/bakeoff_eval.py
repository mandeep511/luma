"""Evaluate embedding models on our own aligned probes.

For each model/preprocessing: pairwise verification (AUC, TAR at fixed FAR) and
leave-one-out rank-1 against person centroids, plus the gain from flip TTA.
The preprocessing variant is selected by data, not guessed: the right convention
gives much higher flip self-consistency and verification separation.
"""
import argparse
import itertools
import json
import pathlib

import cv2
import numpy as np
import onnxruntime as ort

MEAN = np.array([0.5, 0.5, 0.5], dtype=np.float32)
STD = np.array([0.5, 0.5, 0.5], dtype=np.float32)


def prep(crop_bgr, mode):
    if mode == "bgr127":
        x = crop_bgr.astype(np.float32)
        x = (x - 127.5) / 127.5
        return x.transpose(2, 0, 1)
    if mode == "rgb127":
        x = crop_bgr[:, :, ::-1].astype(np.float32)
        x = (x - 127.5) / 127.5
        return x.transpose(2, 0, 1)
    if mode == "rgb5":
        x = crop_bgr[:, :, ::-1].astype(np.float32) / 255.0
        x = (x - MEAN) / STD
        return x.transpose(2, 0, 1)
    if mode == "bgr5":
        x = crop_bgr.astype(np.float32) / 255.0
        x = (x - MEAN) / STD
        return x.transpose(2, 0, 1)
    raise ValueError(mode)


def embed(session, crops, mode, flip):
    inp = session.get_inputs()[0].name
    out = session.get_outputs()[0].name
    vecs = []
    for s in range(0, len(crops), 16):
        batch = []
        for c in crops[s:s + 16]:
            img = cv2.flip(c, 1) if flip else c
            batch.append(prep(img, mode))
        X = np.stack(batch)
        vecs.append(session.run([out], {inp: X})[0].astype(np.float32))
    v = np.concatenate(vecs, axis=0)
    return v / np.linalg.norm(v, axis=1, keepdims=True)


def metrics(E, labels):
    S = E @ E.T
    n = len(labels)
    iu = np.triu_indices(n, 1)
    s = S[iu]
    same = labels[iu[0]] == labels[iu[1]]
    pos, neg = s[same], s[~same]
    order = np.argsort(s)
    ranks = np.empty(len(s), dtype=np.int64)
    ranks[order] = np.arange(1, len(s) + 1)
    auc = (ranks[same].sum() - same.sum() * (same.sum() + 1) / 2) / (same.sum() * (~same).sum())
    out = {"auc": round(float(auc), 4), "pos_median": round(float(np.median(pos)), 4),
           "neg_p99": round(float(np.percentile(neg, 99)), 4), "pairs": int(len(s))}
    for far, tag in ((1e-2, "1e-2"), (1e-3, "1e-3")):
        thr = float(np.quantile(neg, 1 - far))
        out[f"tar@{tag}"] = round(float((pos >= thr).mean()), 4)
    return out, (pos, neg)


def stratified(E, labels, sizes):
    """Same-person separation by face size: the parked pool is 40-80 px."""
    S = E @ E.T
    n = len(labels)
    out = []
    for lo, hi in ((40, 56), (56, 80), (80, 10_000)):
        ii, jj = np.triu_indices(n, 1)
        tiny = np.minimum(sizes[ii], sizes[jj])
        keep = (tiny >= lo) & (tiny < hi)
        s = S[ii, jj][keep]
        same = (labels[ii] == labels[jj])[keep]
        pos, neg = s[same], s[~same]
        if len(pos) < 10 or len(neg) < 100:
            continue
        thr = float(np.quantile(neg, 0.999))
        sample_neg = neg if len(neg) <= 20000 else np.random.default_rng(0).choice(neg, 20000, replace=False)
        sample_pos = pos if len(pos) <= 4000 else np.random.default_rng(0).choice(pos, 4000, replace=False)
        auc = float((sample_pos[:, None] > sample_neg[None, :]).mean())
        out.append({
            "min_px": f"{lo}-{hi if hi < 10000 else 'max'}",
            "same_pairs": int(len(pos)),
            "auc": round(auc, 4),
            "tar@1e-3": round(float((pos >= thr).mean()), 4),
            "pos_median": round(float(np.median(pos)), 4),
        })
    return out


def rank1(E, labels):
    persons = np.unique(labels)
    centers = {}
    for p in persons:
        c = E[labels == p].mean(axis=0)
        centers[p] = c / np.linalg.norm(c)
    keys = list(centers)
    C = np.stack([centers[p] for p in keys])
    hits = 0
    for i in range(len(labels)):
        scores = C @ E[i]
        hits += int(keys[int(np.argmax(scores))] == labels[i])
    return hits / len(labels)


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--data", required=True)
    p.add_argument("--models", default="w600k_r50.onnx,lvface_t.onnx")
    a = p.parse_args()
    root = pathlib.Path(a.data)
    index = json.loads((root / "index.json").read_text())
    crops = [np.load(root / r["file"]) for r in index]
    labels = np.array([r["person"] for r in index])
    sizes = np.array([r["size"] for r in index])
    print(f"{len(crops)} crops, {len(set(labels))} persons, median face {np.median(sizes):.0f}px")

    model_dir = pathlib.Path(a.models).parent if pathlib.Path(a.models).parent.exists() else None
    results = {}
    for name in a.models.split(","):
        path = pathlib.Path(name)
        if not path.exists():
            path = pathlib.Path(r"C:\Users\klinu\AppData\Local\Temp\opencode\bakeoff\models") / name
        sess = ort.InferenceSession(str(path), providers=["CPUExecutionProvider"])
        for mode in ("bgr127", "rgb127", "rgb5", "bgr5"):
            E = embed(sess, crops, mode, False)
            Ef = embed(sess, crops, mode, True)
            self_cos = float(np.mean(np.sum(E * Ef, axis=1)))
            m, _ = metrics(E, labels)
            results[f"{name}:{mode}"] = {"flip_cos": round(self_cos, 4), **m,
                                        "rank1": round(rank1(E, labels), 4),
                                        "by_size": stratified(E, labels, sizes)}
            print(f"{name:16s} {mode:7s} flip {self_cos:.3f} auc {m['auc']:.3f} "
                  f"tar@1e-2 {m['tar@1e-2']:.3f} tar@1e-3 {m['tar@1e-3']:.3f} "
                  f"rank1 {results[f'{name}:{mode}']['rank1']:.3f}")

        # best mode for this model, then flip TTA on it
        best = max((k for k in results if k.startswith(name)), key=lambda k: results[k]["tar@1e-3"])
        mode = best.split(":")[1]
        E = embed(sess, crops, mode, False)
        Ef = embed(sess, crops, mode, True)
        T = (E + Ef) / 2
        T /= np.linalg.norm(T, axis=1, keepdims=True)
        tta, _ = metrics(T, labels)
        results[f"{name}:{mode}+flipTTA"] = {**tta, "rank1": round(rank1(T, labels), 4),
                                            "by_size": stratified(T, labels, sizes)}
        print(f"   +flipTTA {mode}: auc {tta['auc']:.3f} tar@1e-2 {tta['tar@1e-2']:.3f} "
              f"tar@1e-3 {tta['tar@1e-3']:.3f} "
              f"rank1 {results[f'{name}:{mode}+flipTTA']['rank1']:.3f}")
        for row in results[f"{name}:{mode}+flipTTA"]["by_size"]:
            print(f"     size {row['min_px']:>6s} same {row['same_pairs']:4d} "
                  f"auc {row['auc']:.3f} tar@1e-3 {row['tar@1e-3']:.3f}")

    (root / "eval.json").write_text(json.dumps(results, indent=1))
    print(f"\nwrote {root / 'eval.json'}")


if __name__ == "__main__":
    main()
