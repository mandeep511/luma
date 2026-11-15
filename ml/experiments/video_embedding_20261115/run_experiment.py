#!/usr/bin/env python
"""One bounded experiment: can a single vector represent a whole video?

Model: google/embeddinggemma-2 (the real checkpoint the app's 440M bundle is carved from),
bf16 on the laptop GPU. See ./README.md and the research note for the honest caveats.

  ml/.venv/Scripts/python -I ml/experiments/video_embedding_20261115/run_experiment.py
  ml/.venv/Scripts/python -I .../run_experiment.py --reuse     # metrics only, reuse emb.npz

Writes results.json (raw numbers) and prints a markdown table for the research note.
"""
from __future__ import annotations

import argparse
import itertools
import json
import time
from pathlib import Path

import cv2
import numpy as np
import torch
from PIL import Image
from sklearn.cluster import AgglomerativeClustering, KMeans
from sklearn.decomposition import PCA
from sklearn.metrics import silhouette_score

HERE = Path(__file__).resolve().parent
ML = HERE.parents[1]
D = ML / "data" / "video-embed-2026-11-15"
MODEL = ML / "models" / "emb2-hf"
SEED = 0

WINDOW_S = 10.0        # every clip is evaluated on its first 10 s
N_FRAMES = 10          # frame-level reference index: 1 fps for 10 s
DEVICE = "cuda" if torch.cuda.is_available() else "cpu"


# ---------------------------------------------------------------- media / model
def clip_frames(path: Path, fps: float, duration: float) -> list[Image.Image]:
    cap = cv2.VideoCapture(str(path))
    if not cap.isOpened():
        raise RuntimeError(f"cannot decode {path}")
    out = []
    for t in np.arange(0.0, duration, 1.0 / fps):
        cap.set(cv2.CAP_PROP_POS_MSEC, float(t) * 1000.0)
        ok, fr = cap.read()
        if not ok:
            break
        out.append(Image.fromarray(cv2.cvtColor(fr, cv2.COLOR_BGR2RGB)))
    cap.release()
    if not out:
        raise RuntimeError(f"no frames decoded from {path}")
    return out


def load_model():
    from sentence_transformers import SentenceTransformer
    kw = {"torch_dtype": torch.bfloat16} if DEVICE == "cuda" else {}
    m = SentenceTransformer(str(MODEL), model_kwargs=kw, device=DEVICE)
    return m.eval()


def timed(fn, reps=3):
    fn()
    if DEVICE == "cuda":
        torch.cuda.synchronize()
    ts = []
    for _ in range(reps):
        t = time.perf_counter()
        fn()
        if DEVICE == "cuda":
            torch.cuda.synchronize()
        ts.append((time.perf_counter() - t) * 1000.0)
    return float(sorted(ts)[len(ts) // 2])


def unit(x: np.ndarray) -> np.ndarray:
    x = np.asarray(x, dtype=np.float32)
    n = np.linalg.norm(x, axis=-1, keepdims=True)
    return x / np.maximum(n, 1e-12)


# ---------------------------------------------------------------- embedding pass
def embed_all() -> dict:
    man = json.loads((D / "manifest.json").read_text(encoding="utf-8"))
    lab = json.loads((HERE / "labels.json").read_text(encoding="utf-8"))
    model = load_model()

    imgs = [Image.open(D / e["file"]).convert("RGB") for e in man["images"]]
    assert len(imgs) == len(lab["images"]), "manifest/labels image count mismatch"

    text = lambda s, p="SearchQuery": model.encode(s, prompt_name=p, normalize_embeddings=True)
    enc_img = lambda xs: model.encode(xs, batch_size=8, normalize_embeddings=True)

    t = {}
    t["image_280_per_image"] = timed(lambda: enc_img(imgs[:1]))
    t["image_280_batch8_per_image"] = timed(lambda: enc_img(imgs[:8])) / 8.0
    t["text_per_query"] = timed(lambda: text(lab["text_image_queries"][0]["q"]))

    print("embedding 33 images + 33 crops")
    img_emb = unit(enc_img(imgs))
    crops = []
    for im in imgs:
        w, h = im.size
        s = 0.7
        crops.append(im.crop((int(w*(1-s)/2), int(h*(1-s)/2), int(w*(1+s)/2), int(h*(1+s)/2))))
    crop_emb = unit(enc_img(crops))

    print("embedding text")
    captions = unit(model.encode([c["caption"] for c in lab["images"]], prompt_name="Document",
                                 batch_size=16, normalize_embeddings=True))
    t_img_q = unit(model.encode([q["q"] for q in lab["text_image_queries"]],
                                prompt_name="SearchQuery", batch_size=16, normalize_embeddings=True))
    clip_desc = unit(model.encode([c["description"] for c in lab["clips"]], prompt_name="Document",
                                  batch_size=8, normalize_embeddings=True))
    clip_para = unit(model.encode([c["paraphrase"] for c in lab["clips"]],
                                  prompt_name="SearchQuery", batch_size=8, normalize_embeddings=True))
    scene_q = unit(model.encode([c["scene_query"] for c in lab["clips"]],
                                prompt_name="SearchQuery", batch_size=8, normalize_embeddings=True))
    temp_q = unit(model.encode([c["temporal_query"] for c in lab["clips"]],
                               prompt_name="SearchQuery", batch_size=8, normalize_embeddings=True))

    print("embedding clip frames (10 @ 1 fps, individually)")
    frame_emb, native = [], {}
    per_clip_frames = {}
    for c in lab["clips"]:
        entry = next(e for e in man["videos"] if e["slug"] == c["slug"])
        path = D / entry["file"]
        fr = clip_frames(path, fps=1.0, duration=WINDOW_S)
        per_clip_frames[c["slug"]] = fr
        fe = unit(enc_img(fr))
        frame_emb.append(fe)
    frame_emb = np.stack(frame_emb)                       # (clips, frames, 768)

    print("native <|video|> pass at 0.5 / 1 / 2 fps")
    for tag, fps in (("native_fps0.5", 0.5), ("native_fps1", 1.0), ("native_fps2", 2.0)):
        vecs, times = [], []
        for c in lab["clips"]:
            fr = clip_frames(D / next(e["file"] for e in man["videos"] if e["slug"] == c["slug"]),
                             fps=fps, duration=WINDOW_S)
            meta = {"fps": fps, "total_num_frames": len(fr),
                    "duration": len(fr) / fps, "frames_indices": list(range(len(fr)))}
            payload = {"video": {"array": [np.array(f) for f in fr], "video_metadata": meta}}
            times.append(timed(lambda p=payload: model.encode(p, normalize_embeddings=True), reps=2))
            vecs.append(np.ravel(model.encode(payload, normalize_embeddings=True)))
        native[tag] = unit(np.stack(vecs))
        t[f"{tag}_per_video"] = float(np.median(times))
        t[f"{tag}_frames"] = len(fr)

    # single-image cost of the same vision encoder at 140 tokens, taken from the video pass
    t["video_140_per_frame"] = t["native_fps1_per_video"] / 10.0

    print("interleaved text+video")
    inter, inter_ok = [], []
    for c in lab["clips"]:
        fr = per_clip_frames[c["slug"]][:8]
        try:
            v = model.encode({"text": c["description"], "video": fr}, normalize_embeddings=True)
            inter.append(np.ravel(v)); inter_ok.append(True)
        except Exception as e:  # noqa: BLE001 - record, never silently substitute
            print("   interleave failed:", c["slug"], type(e).__name__, str(e)[:120])
            inter.append(np.zeros(768, np.float32)); inter_ok.append(False)
    inter = unit(np.stack(inter))

    np.savez_compressed(
        HERE / "emb.npz",
        img_emb=img_emb, crop_emb=crop_emb, frame_emb=frame_emb,
        captions=captions, t_img_q=t_img_q, clip_desc=clip_desc, clip_para=clip_para,
        scene_q=scene_q, temp_q=temp_q, interleaved=inter,
        **{k: v for k, v in native.items()},
    )
    meta = {"timings_ms": t, "interleave_ok": inter_ok, "device": DEVICE,
            "gpu": torch.cuda.get_device_name(0) if DEVICE == "cuda" else "cpu",
            "dtype": "bfloat16" if DEVICE == "cuda" else "float32",
            "window_s": WINDOW_S, "n_frames": N_FRAMES,
            "versions": {"torch": torch.__version__, "cuda": torch.version.cuda,
                         "transformers": __import__("transformers").__version__,
                         "sentence_transformers": __import__("sentence_transformers").__version__}}
    (HERE / "emb_meta.json").write_text(json.dumps(meta, indent=2), encoding="utf-8")
    print("timings", json.dumps(meta["timings_ms"], indent=2))
    return {"meta": meta, **{k: v for k, v in np.load(HERE / "emb.npz").items()}}


# ---------------------------------------------------------------- pooling
def pool_variants(frame_emb: np.ndarray) -> dict[str, np.ndarray]:
    C, F, _ = frame_emb.shape
    idx8 = np.linspace(0, F - 1, 8).round().astype(int)
    f8 = frame_emb[:, idx8]
    idx4 = np.linspace(0, F - 1, 4).round().astype(int)

    out = {}
    out["first_frame"] = unit(frame_emb[:, 0])
    out["mean_4"] = unit(frame_emb[:, idx4].mean(1))
    out["mean_8"] = unit(f8.mean(1))

    n = len(idx8)
    w = 1.0 + 2.0 * (1.0 - np.abs(np.arange(n) - (n - 1) / 2) / ((n - 1) / 2))
    out["wmean_8_mid_up"] = unit((f8 * w[None, :, None]).sum(1) / w.sum())

    out["max_8"] = unit(f8.max(1))

    # temporal descriptor: [mean || std] -> PCA to the model dim. With 7 clips and 1536
    # features this is not identifiable; reported with that caveat plus a dual-score
    # diagnostic that needs no fitting.
    z = np.concatenate([f8.mean(1), f8.std(1)], axis=1)
    k = min(768, C - 1)
    pca = PCA(n_components=k, random_state=SEED).fit(z)
    out["pca_mean_std_8"] = unit(pca.transform(z).astype(np.float32))
    return out, {"pca_components": int(k), "pca_explained_var": float(pca.explained_variance_ratio_.sum())}, pca


def ranks(scores: np.ndarray, target: int) -> int:
    """1-based rank of `target` in a 1-D score vector (ties count as better)."""
    return 1 + int((scores > scores[target]).sum())


def retrieval_report(q: np.ndarray, vectors: np.ndarray, name: str) -> dict:
    s = q @ vectors.T
    rs = [ranks(s[i], i % s.shape[1]) for i in range(len(q))]
    return {"strategy": name, "recall@1": float(np.mean([r <= 1 for r in rs])),
            "recall@3": float(np.mean([r <= 3 for r in rs])),
            "mrr": float(np.mean([1.0 / r for r in rs])), "ranks": rs}


# ---------------------------------------------------------------- main
def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--reuse", action="store_true")
    a = ap.parse_args()

    if a.reuse and (HERE / "emb.npz").exists():
        e = dict(np.load(HERE / "emb.npz"))
        meta = json.loads((HERE / "emb_meta.json").read_text())
    else:
        e = embed_all()
        meta = e.pop("meta")

    lab = json.loads((HERE / "labels.json").read_text(encoding="utf-8"))
    img = e["img_emb"]; cap = e["captions"]
    frame = e["frame_emb"]
    C = len(lab["clips"])
    R: dict = {"meta": meta, "n_images": int(len(img)), "n_clips": C,
               "chance_recall1": 1.0 / C, "chance_recall3": 3.0 / C}

    # ---- 1. baselines
    def recall_at(mat, targets, k):
        s = mat
        hit = 0
        for i, t in enumerate(targets):
            order = np.argsort(-s[i])
            hit += int(t in order[:k])
        return hit / len(targets)

    tq = e["t_img_q"]; targets = [q["target"] for q in lab["text_image_queries"]]
    R["baselines"] = {
        "text_to_image_recall@5": recall_at(tq @ img.T, targets, 5),
        "text_to_image_recall@1": recall_at(tq @ img.T, targets, 1),
        "text_to_text_recall@5": recall_at(tq @ cap.T, targets, 5),
        "text_to_text_recall@1": recall_at(tq @ cap.T, targets, 1),
        "image_to_image_crop_top1": recall_at(e["crop_emb"] @ img.T, list(range(len(img))), 1),
        "n_image_queries": len(targets), "n_image_candidates": int(len(img)),
    }

    # ---- 2/3. pooling vs frame-level reference
    pooled, pca_info, pca = pool_variants(frame)
    R["pca_temporal"] = pca_info
    strategies = {k: v for k, v in pooled.items() if k != "pca_mean_std_8"}
    for tag in ("native_fps1", "native_fps0.5", "native_fps2"):
        strategies[tag] = unit(e[tag])
    pca_vec = pooled["pca_mean_std_8"]

    def pca_queries(q: np.ndarray) -> np.ndarray:
        # a text query carries no temporal variance, so its std block is zero; the fitted
        # linear map is still applied. This is an approximation, not a trained projection.
        return unit(pca.transform(np.concatenate([q, np.zeros_like(q)], axis=1)).astype(np.float32))

    # frame-level reference: video score = best frame score (max over the 10 frame vectors)
    def frame_scores(q):
        return np.array([[float((q[i] * frame[j]).sum(1).max()) for j in range(C)] for i in range(len(q))])

    rows = []
    for split, q in (("scene", e["scene_q"]), ("temporal", e["temp_q"]),
                     ("all", np.concatenate([e["scene_q"], e["temp_q"]]))):
        ref = frame_scores(q)
        ref_r = [ranks(ref[i], i % C) for i in range(len(q))]
        row = {"split": split, "frame_max_reference": {
            "recall@1": float(np.mean([r <= 1 for r in ref_r])),
            "recall@3": float(np.mean([r <= 3 for r in ref_r])),
            "mrr": float(np.mean([1 / r for r in ref_r]))}}
        per = []
        for name, vec in strategies.items():
            per.append(retrieval_report(q, vec, name))
        per.append(retrieval_report(pca_queries(q), pca_vec, "pca_mean_std_8"))
        for rep in per:
            deltas = [rep["ranks"][i] - ref_r[i] for i in range(len(q))]
            rep["rank_delta_vs_frame_max"] = float(np.mean(deltas))
        row["strategies"] = per
        rows.append(row)
    R["retrieval"] = rows

    # ---- harder pool: 33 stills + 7 clips, one relevant clip per query. At 7 candidates most
    # strategies saturate, so this is where a usable pooled vector has to prove it outranks
    # semantically adjacent stills.
    def pool40(q, clip_vec):
        return np.concatenate([q @ img.T, q @ clip_vec.T], axis=1)

    def margin_top1_top2(S):
        part = np.sort(S, axis=1)[:, -2:]
        return float(np.mean(part[:, 1] - part[:, 0]))

    hard = []
    for split, q in (("scene", e["scene_q"]), ("temporal", e["temp_q"]),
                     ("all", np.concatenate([e["scene_q"], e["temp_q"]]))):
        ref40 = np.concatenate([q @ img.T, frame_scores(q)], axis=1)
        rr = [ranks(ref40[i], 33 + i % C) for i in range(len(q))]
        row = {"split": split,
               "frame_max_reference": {"recall@1": float(np.mean([r <= 1 for r in rr])),
                                       "recall@3": float(np.mean([r <= 3 for r in rr])),
                                       "mrr": float(np.mean([1 / r for r in rr])),
                                       "margin": margin_top1_top2(ref40)},
               "strategies": []}
        for name, vec in strategies.items():
            S = pool40(q, vec)
            r = [ranks(S[i], 33 + i % C) for i in range(len(q))]
            row["strategies"].append({
                "strategy": name,
                "recall@1": float(np.mean([x <= 1 for x in r])),
                "recall@3": float(np.mean([x <= 3 for x in r])),
                "mrr": float(np.mean([1 / x for x in r])),
                "margin": margin_top1_top2(S),
            })
        hard.append(row)
    R["retrieval_pool40"] = hard

    # ---- image -> video: a cropped still from the middle of the clip
    p = HERE / "img2video.npz"
    if p.exists():
        qs = np.load(p)["query"]
        i2v = {}
        for name, vec in strategies.items():
            S = qs @ vec.T
            r = [ranks(S[i], i) for i in range(len(qs))]
            S40 = np.concatenate([qs @ img.T, S], axis=1)
            r40 = [ranks(S40[i], 33 + i) for i in range(len(qs))]
            i2v[name] = {"recall@1_pool7": float(np.mean([x <= 1 for x in r])),
                         "recall@1_pool40": float(np.mean([x <= 1 for x in r40]))}
        R["image_to_video"] = {"query": "70% centre crop of the frame at t=5 s of each clip",
                               "note": "the crop is a different view, but t=5 s is inside the "
                                       "frame indices; overlap disclosed, not removed",
                               "per_strategy": i2v}


    # does temporal variance add anything? dual score (mean, std as two vectors)
    sd = unit(frame[:, np.linspace(0, frame.shape[1] - 1, 8).round().astype(int)].std(1))
    mean8 = strategies["mean_8"]
    dq = np.concatenate([e["scene_q"], e["temp_q"]])
    d_sc = 0.5 * (dq @ mean8.T) + 0.5 * (dq @ sd.T)
    d_ref = frame_scores(dq)
    d_ranks = [ranks(d_sc[i], i % C) for i in range(len(dq))]
    d_refr = [ranks(d_ref[i], i % C) for i in range(len(dq))]
    R["mean_plus_std_dual"] = {
        "recall@1": float(np.mean([r <= 1 for r in d_ranks])),
        "recall@3": float(np.mean([r <= 3 for r in d_ranks])),
        "mrr": float(np.mean([1 / r for r in d_ranks])),
        "rank_delta_vs_frame_max": float(np.mean([d_ranks[i] - d_refr[i] for i in range(len(dq))])),
        "note": "not a single vector: scores mean and std separately; diagnostic only",
    }

    # ---- interleaving
    desc2clip = [float((e["clip_desc"][i] * strategies["native_fps1"][i]).sum()) for i in range(C)]
    plain = retrieval_report(e["clip_para"], strategies["native_fps1"], "plain_video")
    fused = retrieval_report(e["clip_para"], unit(e["interleaved"]), "interleaved_desc_plus_video")
    R["interleaving"] = {"paraphrase_to_plain_video": plain,
                         "paraphrase_to_interleaved": fused,
                         "mean_cos_desc_vs_plain_video": float(np.mean(desc2clip)),
                         "interleave_ok": meta.get("interleave_ok")}

    # ---- clustering
    def cluster_report(vecs, labels, tag):
        out = {"tag": tag, "n": int(len(vecs))}
        for name, model in (("kmeans", KMeans(n_clusters=min(11, len(vecs)), n_init=10, random_state=SEED)),
                            ("agglomerative", AgglomerativeClustering(n_clusters=min(11, len(vecs)),
                                                                      metric="cosine", linkage="average"))):
            lab_ = model.fit_predict(vecs)
            out[name] = {"silhouette_cosine": float(silhouette_score(vecs, lab_, metric="cosine")),
                         "labels": lab_.tolist()}
        return out

    vid_mean8 = strategies["mean_8"]
    fam = [c["family"] for c in lab["clips"]]
    img_fam = [c["family"] for c in lab["images"]]
    combined = np.vstack([img, vid_mean8])
    R["clustering"] = {
        "images_only": cluster_report(img, img_fam, "images"),
        "combined_k11": cluster_report(combined, img_fam + fam, "images+pooled_video"),
    }
    nn = []
    for j in range(C):
        s = img @ vid_mean8[j]
        order = np.argsort(-s)[:3]
        nn.append({"clip": lab["clips"][j]["name"], "family": fam[j],
                   "expected_image_families": lab["clips"][j]["expected_image_families"],
                   "top3": [{"i": int(i), "family": img_fam[i], "cos": round(float(s[i]), 4)} for i in order],
                   "hit": bool(any(img_fam[i] in lab["clips"][j]["expected_image_families"] for i in order[:1]))})
    R["clustering"]["video_neighbours"] = nn
    R["clustering"]["video_stranded_count"] = int(sum(not r["hit"] for r in nn))

    def pair_cos(m):
        S = m @ m.T
        iu = np.triu_indices(len(m), 1)
        return {"min": float(S[iu].min()), "mean": float(S[iu].mean()), "max": float(S[iu].max())}
    R["collapse"] = {"video_mean8_pairs": pair_cos(vid_mean8), "image_pairs": pair_cos(img)}

    # ---- cost model
    t = meta["timings_ms"]
    per_frame = t["image_280_batch8_per_image"]
    R["cost"] = {
        "measured_ms_per_image_280tok_single": t["image_280_per_image"],
        "measured_ms_per_image_280tok_batch8": t["image_280_batch8_per_image"],
        "measured_ms_per_video_frame_140tok": t["video_140_per_frame"],
        "measured_ms_per_text": t["text_per_query"],
        "measured_ms_per_native_video_10f": t["native_fps1_per_video"],
        "measured_ms_per_native_video_20f": t["native_fps2_per_video"],
        "ratio_140_over_280_tokens": t["video_140_per_frame"] / t["image_280_batch8_per_image"],
    }

    (HERE / "results.json").write_text(json.dumps(R, indent=2), encoding="utf-8")

    # ---- markdown for the note
    print("\n### baselines")
    for k, v in R["baselines"].items():
        print(f"- {k}: {v:.3f}" if isinstance(v, float) else f"- {k}: {v}")
    print("\n| split | strategy | R@1 | R@3 | MRR | rank delta vs frame-max |")
    print("|---|---|---|---|---|---|")
    for row in rows:
        f = row["frame_max_reference"]
        print(f"| {row['split']} | **frame-max reference** | {f['recall@1']:.3f} | {f['recall@3']:.3f} | {f['mrr']:.3f} | 0 |")
        for s in row["strategies"]:
            print(f"| {row['split']} | {s['strategy']} | {s['recall@1']:.3f} | {s['recall@3']:.3f} | "
                  f"{s['mrr']:.3f} | {s['rank_delta_vs_frame_max']:+.2f} |")

    print("\n| split | strategy | R@1/40 | R@3/40 | MRR | margin top1-top2 |")
    print("|---|---|---|---|---|---|")
    for row in R["retrieval_pool40"]:
        f = row["frame_max_reference"]
        print(f"| {row['split']} | **frame-max reference** | {f['recall@1']:.3f} | {f['recall@3']:.3f} | "
              f"{f['mrr']:.3f} | {f['margin']:.4f} |")
        for s in row["strategies"]:
            print(f"| {row['split']} | {s['strategy']} | {s['recall@1']:.3f} | {s['recall@3']:.3f} | "
                  f"{s['mrr']:.3f} | {s['margin']:.4f} |")

    if "image_to_video" in R:
        print("\nimage->video (cropped still at 5 s):")
        for k, v in R["image_to_video"]["per_strategy"].items():
            print(f"- {k}: R@1 pool7 {v['recall@1_pool7']:.3f}  R@1 pool40 {v['recall@1_pool40']:.3f}")
    print("\nclustering silhouette:",
          json.dumps({"images_only": R["clustering"]["images_only"]["kmeans"]["silhouette_cosine"],
                      "images_only_agglo": R["clustering"]["images_only"]["agglomerative"]["silhouette_cosine"],
                      "combined_kmeans": R["clustering"]["combined_k11"]["kmeans"]["silhouette_cosine"],
                      "combined_agglo": R["clustering"]["combined_k11"]["agglomerative"]["silhouette_cosine"],
                      "video_stranded": R["clustering"]["video_stranded_count"]}, indent=1))
    print("collapse:", json.dumps(R["collapse"], indent=1))
    print("\ncost:", json.dumps(R["cost"], indent=1))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
