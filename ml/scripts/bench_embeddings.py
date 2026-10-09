#!/usr/bin/env python
"""EmbeddingGemma 2 text+image benchmark and retrieval sanity check (CPU).

  python -I ml/scripts/bench_embeddings.py --model ml/models/emb-hf --images D:/samples \
      --queries "a dog on a beach" "receipt" "sunset" --dims 768 256 128 --out ml/out/emb.json

Optional --expect file.json: {"a dog on a beach": "IMG_0012", ...} (substring of expected filename)
-> top-1/top-5 hit rate per dimension. Without it, prints top results per query for eyeballing.
bfloat16 by default (float16 gives NaN/degraded output per the model card). Reads images only.
Note: this runs the HF safetensors reference model (sentence-transformers), not the .litertlm build;
the .litertlm file is for on-phone LiteRT-LM tests.
"""
import argparse, json, sys, time
from pathlib import Path
import numpy as np

EXT = {".jpg", ".jpeg", ".png", ".webp", ".bmp"}


def pct(xs, p):
    return float(np.percentile(xs, p)) if xs else 0.0


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--model", required=True, help="local dir or HF id (google/embeddinggemma-2)")
    ap.add_argument("--images", type=Path, required=True)
    ap.add_argument("--queries", nargs="+", required=True)
    ap.add_argument("--expect", type=Path)
    ap.add_argument("--dims", type=int, nargs="+", default=[768, 512, 256, 128])
    ap.add_argument("--dtype", choices=["bfloat16", "float32"], default="bfloat16")
    ap.add_argument("--max-images", type=int, default=200)
    ap.add_argument("--threads", type=int, default=0)
    ap.add_argument("--out", type=Path, default=Path("ml/out/embeddings.json"))
    a = ap.parse_args()

    import torch
    from sentence_transformers import SentenceTransformer
    if a.threads:
        torch.set_num_threads(a.threads)
    imgs = sorted(p for p in a.images.rglob("*") if p.suffix.lower() in EXT)[: a.max_images]
    if not imgs:
        print("no images found", file=sys.stderr)
        return 2

    t0 = time.perf_counter()
    # audio_config=None: load only text+vision (440M)
    model = SentenceTransformer(a.model, device="cpu",
                                model_kwargs={"torch_dtype": getattr(torch, a.dtype)},
                                config_kwargs={"audio_config": None})
    print(f"load: {time.perf_counter() - t0:.1f}s dtype={a.dtype} threads={torch.get_num_threads()}")

    def timed(fn):
        t = time.perf_counter()
        r = fn()
        return r, (time.perf_counter() - t) * 1000

    model.encode(a.queries[0], prompt_name="SearchQuery")  # warmup
    model.encode({"image": str(imgs[0])})
    q_lat, qv, i_lat, iv = [], [], [], []
    for q in a.queries:
        v, ms = timed(lambda: model.encode(q, prompt_name="SearchQuery", convert_to_numpy=True))
        q_lat.append(ms); qv.append(v)
    for p in imgs:
        v, ms = timed(lambda: model.encode({"image": str(p)}, convert_to_numpy=True))
        i_lat.append(ms); iv.append(v)
    qv, iv = np.stack(qv).astype(np.float32), np.stack(iv).astype(np.float32)
    print(f"text  latency ms p50={pct(q_lat, 50):.1f} p95={pct(q_lat, 95):.1f}")
    print(f"image latency ms p50={pct(i_lat, 50):.1f} p95={pct(i_lat, 95):.1f} ({len(imgs)} images)")

    def trunc(x, d):  # Matryoshka: truncate then re-normalise
        x = x[:, :d]
        return x / np.linalg.norm(x, axis=1, keepdims=True)

    expect = json.loads(a.expect.read_text()) if a.expect else {}
    report = {"n_images": len(imgs), "text_ms_p50": pct(q_lat, 50), "image_ms_p50": pct(i_lat, 50), "dims": {}}
    base = None
    for d in a.dims:
        S = trunc(qv, d) @ trunc(iv, d).T
        ranks = np.argsort(-S, axis=1)
        entry = {"bytes_per_vec_fp16": d * 2,
                 "top5": {q: [(imgs[j].name, round(float(S[qi, j]), 4)) for j in ranks[qi, :5]] for qi, q in enumerate(a.queries)}}
        if expect:
            h1 = h5 = n = 0
            for qi, q in enumerate(a.queries):
                if q in expect:
                    n += 1
                    names = [imgs[j].name for j in ranks[qi, :5]]
                    h1 += expect[q] in names[0]
                    h5 += any(expect[q] in x for x in names)
            entry.update(top1=h1 / max(n, 1), top5_rate=h5 / max(n, 1), n=n)
        if base is None:
            base = ranks[:, :5]
        entry["top5_overlap_vs_first_dim"] = float(np.mean([len(set(ranks[i, :5]) & set(base[i])) / 5 for i in range(len(a.queries))]))
        report["dims"][d] = entry
        extra = f" top1={entry['top1']:.2f} top5={entry['top5_rate']:.2f}" if expect else ""
        print(f"\n== dim {d} overlap vs {a.dims[0]}: {entry['top5_overlap_vs_first_dim']:.2f}{extra}")
        if not expect:
            for q, r in entry["top5"].items():
                print(f"  {q!r}: " + ", ".join(f"{n}({s})" for n, s in r[:3]))
    Sii = trunc(iv, a.dims[0]) @ trunc(iv, a.dims[0]).T
    nn = np.argsort(-Sii[0])[1:4]
    print("\nimage->image NN of", imgs[0].name, "->", [imgs[j].name for j in nn])
    a.out.parent.mkdir(parents=True, exist_ok=True)
    a.out.write_text(json.dumps(report, indent=2))
    print("wrote", a.out)
    return 0


if __name__ == "__main__":
    sys.exit(main())
