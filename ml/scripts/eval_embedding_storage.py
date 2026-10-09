#!/usr/bin/env python
"""Embedding-storage quality experiment (decision D4, docs/architecture/ml-runtime.md section 15). CPU only.

  python -I ml/scripts/eval_embedding_storage.py --dataset coco-val2017 --limit 2000 \
      --model ml/models/emb-hf --out ml/out/embedding-storage-2026-10-09.json

  python -I ml/scripts/eval_embedding_storage.py --images DIR --captions captions.json --limit 1000
      captions.json: {"<image file name>": ["caption", ...], ...}

Compares text->image retrieval of the native 768-D fp32 against Matryoshka-truncated (re-normalised, same dim
for queries and docs) and quantised variants: 512/256/128-D int8 (per-dimension scale from corpus stats, and
per-vector scale), 256-D fp16, and the 1-bit prefilter (256 sign bits, Hamming top-K, K in 200/500/1000)
followed by an int8 rerank. Queries stay fp32 against stored int8 docs (the on-device case); an int8-query
variant is also reported. Also image->image near-duplicate sanity (augmented copies -> source) and neighbour
overlap of quantised vs fp32 image->image lists. Times single-item encode latency on CPU.

Prompts per the model card: queries "SearchQuery" prefix; images are passed without any prefix.
float32 by default (bfloat16 works but is ~5-8x slower on CPUs without native bf16; float16 gives NaN/degraded output).
Image token budget defaults to 70 for CPU time (model default 280; the LiteRT build supports 70/140). Reads images only; --dataset downloads a small subset
into ml/data/ (gitignored) through the HF datasets-server rows API.
"""
import argparse, io, json, sys, time
from pathlib import Path
import numpy as np

EXT = {".jpg", ".jpeg", ".png", ".webp", ".bmp"}
DATASETS = {
    "coco-val2017": dict(
        repo="lmms-lab-encoder/COCO-Caption2017", config="default", split="val",
        revision="3bdd5827e243cc3084ac69a1111e69c3ab9193ff",
        license="Annotations CC BY 4.0; images Flickr (per-image CC licences, see COCO terms)",
        caption_field="answer", name_field="file_name"),
}
KS = (200, 500, 1000)
TARGET = 0.97
REPORT_K = (1, 5, 10, 20)


# ---------------------------------------------------------------- data
def download_dataset(key, limit, root):
    import requests
    ds = DATASETS[key]
    d = root / key
    img_dir = d / "images"
    img_dir.mkdir(parents=True, exist_ok=True)
    cap_file = d / "captions.json"
    caps = json.loads(cap_file.read_text()) if cap_file.exists() else {}
    if len(caps) >= limit and all((img_dir / n).exists() for n in list(caps)[:limit]):
        return img_dir, {n: caps[n] for n in list(caps)[:limit]}, ds
    s = requests.Session()
    off = 0
    while len(caps) < limit or off < limit:
        n = min(100, limit - off)
        if n <= 0:
            break
        for attempt in range(5):
            try:
                r = s.get("https://datasets-server.huggingface.co/rows", timeout=120, params=dict(
                    dataset=ds["repo"], config=ds["config"], split=ds["split"], offset=off, length=n))
                r.raise_for_status()
                rows = r.json()["rows"]
                break
            except Exception as e:
                print("  retry rows", off, e, file=sys.stderr)
                time.sleep(2 + 3 * attempt)
        else:
            raise RuntimeError("rows API failed")
        for row in rows:
            row = row["row"]
            name = row[ds["name_field"]]
            p = img_dir / name
            if not p.exists():
                for attempt in range(5):
                    try:
                        b = s.get(row["image"]["src"], timeout=120)
                        b.raise_for_status()
                        p.write_bytes(b.content)
                        break
                    except Exception as e:
                        print("  retry img", name, e, file=sys.stderr)
                        time.sleep(2 + 3 * attempt)
                else:
                    raise RuntimeError("image download failed " + name)
            caps[name] = [c.strip() for c in row[ds["caption_field"]]]
        off += len(rows)
        print(f"  downloaded {off}/{limit}", flush=True)
        if not rows:
            break
    cap_file.write_text(json.dumps(caps))
    (d / "SOURCE.json").write_text(json.dumps({k: ds[k] for k in ("repo", "revision", "license", "split")}, indent=1))
    return img_dir, {n: caps[n] for n in list(caps)[:limit]}, ds


# ---------------------------------------------------------------- vectors
def l2n(x):
    return x / np.linalg.norm(x, axis=1, keepdims=True)


def trunc(x, d):  # Matryoshka: truncate then re-normalise
    return l2n(x[:, :d])


def q_perdim(docs):
    """Symmetric int8, one scale per dimension from corpus stats (max abs). Returns codes, scales."""
    scale = np.abs(docs).max(axis=0) / 127.0
    scale[scale == 0] = 1.0
    return np.clip(np.rint(docs / scale), -127, 127).astype(np.int8), scale.astype(np.float32)


def q_pervec(docs):
    """Symmetric int8, one fp32 scale per vector (+4 B/item)."""
    scale = np.abs(docs).max(axis=1, keepdims=True) / 127.0
    scale[scale == 0] = 1.0
    return np.clip(np.rint(docs / scale), -127, 127).astype(np.int8), scale.astype(np.float32)


def sign_bits_pm1(x):
    return np.where(x >= 0, 1.0, -1.0).astype(np.float32)


# ---------------------------------------------------------------- metrics
def ranks_from_scores(S, gt):
    """S: (nq, nd) scores, gt: (nq,) index of the relevant doc -> 1-based rank (ties count in favour of doc)."""
    g = S[np.arange(len(gt)), gt][:, None]
    return (S > g).sum(axis=1) + 1


def metrics(ranks):
    r = np.asarray(ranks, dtype=np.float64)
    m = {f"recall@{k}": float((r <= k).mean()) for k in REPORT_K}
    m["mrr"] = float((1.0 / r).mean())
    return m


def score_chunks(fn, nq, bs=2048):
    return np.concatenate([fn(i, min(i + bs, nq)) for i in range(0, nq, bs)])


def eval_scores(Qf, gt, doc_fn):
    """doc_fn(qchunk) -> scores. Returns ranks."""
    out = []
    for i in range(0, len(Qf), 2048):
        S = doc_fn(Qf[i:i + 2048])
        out.append(ranks_from_scores(S, gt[i:i + 2048]))
    return np.concatenate(out)


def prefilter_ranks(Qf, gt, qbits, dbits, rerank_fn, K):
    """Hamming top-K on sign bits, then rerank candidates with rerank_fn scores. Returns (ranks, cand_recall)."""
    out, hit = [], []
    nd = dbits.shape[0]
    K = min(K, nd)
    nb = dbits.shape[1]
    for i in range(0, len(Qf), 1024):
        qs = slice(i, i + 1024)
        agree = qbits[qs] @ dbits.T            # = nb - 2*hamming; larger is closer
        cand = np.argpartition(-agree, K - 1, axis=1)[:, :K]
        S = rerank_fn(Qf[qs])
        mask = np.full(S.shape, -np.inf, dtype=np.float32)
        np.put_along_axis(mask, cand, np.take_along_axis(S, cand, axis=1), axis=1)
        g = gt[qs]
        inc = (cand == g[:, None]).any(axis=1)
        r = ranks_from_scores(mask, g)
        r = np.where(inc, r, nd + 1)
        out.append(r); hit.append(inc)
    return np.concatenate(out), float(np.concatenate(hit).mean())


def pct(xs, p):
    return float(np.percentile(xs, p)) if len(xs) else 0.0


# ---------------------------------------------------------------- main
def main():
    ap = argparse.ArgumentParser()
    g = ap.add_mutually_exclusive_group(required=True)
    g.add_argument("--dataset", choices=sorted(DATASETS))
    g.add_argument("--images", type=Path)
    ap.add_argument("--captions", type=Path, help="JSON {file name: [captions]} (with --images)")
    ap.add_argument("--data-root", type=Path, default=Path("ml/data"))
    ap.add_argument("--model", default="ml/models/emb-hf")
    ap.add_argument("--limit", type=int, default=2000)
    ap.add_argument("--dtype", choices=["bfloat16", "float32"], default="float32",
                    help="float32 default: bf16 is ~5-8x slower on CPUs without native bf16")
    ap.add_argument("--image-tokens", type=int, default=70, choices=[70, 140, 280, 560, 1120],
                    help="vision soft-token budget (model default 280; LiteRT build supports 70/140)")
    ap.add_argument("--captions-per-image", type=int, default=5)
    ap.add_argument("--threads", type=int, default=0)
    ap.add_argument("--batch", type=int, default=16)
    ap.add_argument("--dup-sample", type=int, default=200, help="images used for the near-duplicate test")
    ap.add_argument("--latency-sample", type=int, default=30)
    ap.add_argument("--cache", type=Path, help="npz cache of embeddings (reused if present)")
    ap.add_argument("--out", type=Path, default=Path("ml/out/embedding-storage.json"))
    a = ap.parse_args()

    if a.dataset:
        img_dir, caps, ds = download_dataset(a.dataset, a.limit, a.data_root)
        dsmeta = {"id": ds["repo"], "revision": ds["revision"], "license": ds["license"], "split": ds["split"]}
    else:
        if not a.captions:
            ap.error("--captions required with --images")
        img_dir, allc = a.images, json.loads(a.captions.read_text())
        caps = {n: allc[n] for n in sorted(allc) if (img_dir / n).exists()}
        caps = dict(list(caps.items())[: a.limit])
        dsmeta = {"id": str(a.images), "revision": None, "license": "user supplied", "split": None}
    names = list(caps)
    paths = [str(img_dir / n) for n in names]
    texts, gt = [], []
    for i, n in enumerate(names):
        for c in caps[n][: a.captions_per_image]:
            texts.append(c); gt.append(i)
    gt = np.array(gt)
    ni, nt = len(names), len(texts)
    print(f"{ni} images, {nt} captions ({dsmeta['id']})")

    import torch
    from sentence_transformers import SentenceTransformer
    if a.threads:
        torch.set_num_threads(a.threads)

    t0 = time.perf_counter()
    model = SentenceTransformer(a.model, device="cpu",
                                model_kwargs={"torch_dtype": getattr(torch, a.dtype)},
                                config_kwargs={"audio_config": None})  # text+vision only
    print(f"load {time.perf_counter() - t0:.1f}s dtype={a.dtype} threads={torch.get_num_threads()}")
    model[0].processor.image_processor.max_soft_tokens = a.image_tokens
    model[0].processor.image_seq_length = a.image_tokens
    rng = np.random.default_rng(0)

    def enc_text(xs, bs=64):
        return model.encode(xs, prompt_name="SearchQuery", batch_size=bs, convert_to_numpy=True).astype(np.float32)

    def enc_img(ps, bs=None):
        return model.encode([{"image": p} for p in ps], batch_size=bs or a.batch, convert_to_numpy=True).astype(np.float32)

    # --- latency (single item, after warm-up)
    enc_text(texts[:1]); enc_img(paths[:1])
    lat_t, lat_i = [], []
    for j in rng.choice(nt, min(a.latency_sample * 2, nt), replace=False):
        t = time.perf_counter(); enc_text([texts[j]], 1); lat_t.append((time.perf_counter() - t) * 1000)
    for j in rng.choice(ni, min(a.latency_sample, ni), replace=False):
        t = time.perf_counter(); enc_img([paths[j]], 1); lat_i.append((time.perf_counter() - t) * 1000)

    # --- bulk encode (cached)
    a.out.parent.mkdir(parents=True, exist_ok=True)
    cache = a.cache or (a.out.with_suffix(".emb.npz"))
    dup_idx = np.sort(rng.choice(ni, min(a.dup_sample, ni), replace=False))
    variants = ["resize50_jpeg40", "crop90", "bright_contrast"]
    if cache.exists():
        z = np.load(cache, allow_pickle=True)
        if list(z["names"]) == names and len(z["T"]) == nt:
            T, I, V = z["T"], z["I"], z["V"]
            print("loaded cached embeddings", cache)
        else:
            z = None
    else:
        z = None
    bulk = {}
    if z is None:
        t = time.perf_counter(); T = enc_text(texts); bulk["text_s"] = time.perf_counter() - t
        print(f"text {nt} in {bulk['text_s']:.0f}s", flush=True)
        t = time.perf_counter(); I = enc_img(paths); bulk["image_s"] = time.perf_counter() - t
        print(f"images {ni} in {bulk['image_s']:.0f}s", flush=True)
        # near-duplicate variants
        from PIL import Image, ImageEnhance
        vdir = Path(a.data_root) / "_variants"
        vdir.mkdir(parents=True, exist_ok=True)
        vpaths = []
        for v in variants:
            for j in dup_idx:
                im = Image.open(paths[j]).convert("RGB")
                if v == "resize50_jpeg40":
                    im = im.resize((max(1, im.width // 2), max(1, im.height // 2)))
                elif v == "crop90":
                    dw, dh = int(im.width * 0.05), int(im.height * 0.05)
                    im = im.crop((dw, dh, im.width - dw, im.height - dh))
                else:
                    im = ImageEnhance.Contrast(ImageEnhance.Brightness(im).enhance(1.25)).enhance(0.85)
                p = vdir / f"{v}_{names[j]}"
                im.save(p, quality=40 if v == "resize50_jpeg40" else 90)
                vpaths.append(str(p))
        V = enc_img(vpaths).reshape(len(variants), len(dup_idx), -1)
        np.savez(cache, names=np.array(names), T=T, I=I, V=V)
    bulk.setdefault("text_s", None); bulk.setdefault("image_s", None)

    # --- text -> image
    configs = {}  # name -> (bytes/item, ranks, extra)

    def add(name, nbytes, ranks, **extra):
        configs[name] = dict(bytes_per_item=nbytes, **metrics(ranks), **extra)

    Ifull, Tfull = l2n(I), l2n(T)
    for d in (768, 512, 256, 128):
        Id, Td = trunc(I, d), trunc(T, d)
        if d == 768:
            add("768-D fp32 (baseline)", 3072, eval_scores(Td, gt, lambda q: q @ Id.T))
        else:
            add(f"{d}-D fp32", d * 4, eval_scores(Td, gt, lambda q: q @ Id.T))
        if d == 768:
            add("768-D fp16", 1536, eval_scores(Td, gt, lambda q: q @ Id.astype(np.float16).astype(np.float32).T))
        if d in (512, 256):
            add(f"{d}-D fp16", d * 2, eval_scores(Td, gt, lambda q: q @ Id.astype(np.float16).astype(np.float32).T))
        if d in (768, 512, 256, 128):
            codes, sc = q_perdim(Id)
            deq = codes.astype(np.float32) * sc
            add(f"{d}-D int8 per-dim", d, eval_scores(Td, gt, lambda q: q @ deq.T))
            codes2, sc2 = q_pervec(Id)
            deq2 = codes2.astype(np.float32) * sc2
            add(f"{d}-D int8 per-vector", d + 4, eval_scores(Td, gt, lambda q: q @ deq2.T))
            # int8 query too (per-vector scale), integer dot
            qc, qs = q_pervec(Td)
            qdeq = qc.astype(np.float32) * qs
            add(f"{d}-D int8 per-dim, int8 query", d, eval_scores(qdeq, gt, lambda q: q @ deq.T))

    # --- 1-bit prefilter + int8 rerank (256-D)
    I256, T256 = trunc(I, 256), trunc(T, 256)
    codes, sc = q_perdim(I256)
    deq = codes.astype(np.float32) * sc
    dbits, qbits = sign_bits_pm1(I256), sign_bits_pm1(T256)
    add("256-D 1-bit only (Hamming)", 32, eval_scores(qbits, gt, lambda q: q @ dbits.T))
    for K in KS:
        r, cr = prefilter_ranks(T256, gt, qbits, dbits, lambda q: q @ deq.T, K)
        add(f"256-D 1-bit prefilter K={K} + int8 rerank", 288, r, candidate_recall=cr, K=K)

    # --- image -> image
    dup = {}
    for ci, (cname, ref) in enumerate([("768-D fp32", None), ("256-D int8 per-dim", 256), ("256-D fp16", "f16"),
                                       ("512-D int8 per-dim", 512), ("128-D int8 per-dim", 128)]):
        d = 768 if ref is None else (256 if ref == "f16" else ref)
        Id = trunc(I, d)
        if ref is None or ref == "f16":
            D = Id if ref is None else Id.astype(np.float16).astype(np.float32)
        else:
            c, s = q_perdim(Id); D = c.astype(np.float32) * s
        r1 = []; r5 = []
        for vi in range(len(variants)):
            Q = trunc(V[vi], d)
            S = Q @ D.T
            rk = ranks_from_scores(S, dup_idx)
            r1.append((rk <= 1).mean()); r5.append((rk <= 5).mean())
        # neighbour-list overlap vs fp32 (top-10 excl. self) over the sample
        base = trunc(I, 768)
        Sb = base[dup_idx] @ base.T; Sb[np.arange(len(dup_idx)), dup_idx] = -9
        Sq = trunc(I, d)[dup_idx] @ D.T; Sq[np.arange(len(dup_idx)), dup_idx] = -9
        tb = np.argsort(-Sb, axis=1)[:, :10]; tq = np.argsort(-Sq, axis=1)[:, :10]
        ov = float(np.mean([len(set(tb[i]) & set(tq[i])) / 10 for i in range(len(dup_idx))]))
        dup[cname] = dict(dup_recall_at1=float(np.mean(r1)), dup_recall_at5=float(np.mean(r5)), nn10_overlap_vs_fp32=ov)

    base = configs["768-D fp32 (baseline)"]
    for n, c in configs.items():
        c["ratio_vs_fp32"] = {k: (c[k] / base[k] if base[k] else None) for k in
                              ("recall@1", "recall@5", "recall@10", "recall@20", "mrr")}
        c["meets_97pct_at20"] = bool(c["ratio_vs_fp32"]["recall@20"] >= TARGET)

    report = {
        "date": time.strftime("%Y-%m-%d"),
        "dataset": dict(dsmeta, n_images=ni, n_captions=nt),
        "model": a.model, "dtype": a.dtype, "image_tokens": a.image_tokens, "threads": torch.get_num_threads(),
        "protocol": "text->image: every caption is a query, the one source image is the relevant doc; "
                    "SearchQuery prefix for text, no prefix for images; truncate then re-normalise; "
                    "queries fp32 vs stored docs unless noted; per-dim scale = corpus max|x|/127",
        "target": f"recall@20 >= {TARGET:.0%} of 768-D fp32",
        "latency_ms_single_item_cpu": {
            "text_p50": pct(lat_t, 50), "text_p95": pct(lat_t, 95),
            "image_p50": pct(lat_i, 50), "image_p95": pct(lat_i, 95)},
        "bulk_encode_s": bulk,
        "text_to_image": configs,
        "image_to_image": {"n_query_images": int(len(dup_idx)), "variants": variants, "configs": dup},
    }
    a.out.parent.mkdir(parents=True, exist_ok=True)
    a.out.write_text(json.dumps(report, indent=2))

    # --- markdown
    lines = [f"Dataset: {dsmeta['id']} @ {str(dsmeta['revision'])[:8]} ({ni} images, {nt} captions). "
             f"Target: recall@20 >= {TARGET:.0%} of fp32.", "",
             "| Representation | B/item | R@1 | R@5 | R@10 | R@20 | MRR | R@20 vs fp32 | OK |",
             "|---|---|---|---|---|---|---|---|---|"]
    for n, c in configs.items():
        extra = f" (cand. recall {c['candidate_recall']:.3f})" if "candidate_recall" in c else ""
        lines.append(f"| {n}{extra} | {c['bytes_per_item']} | {c['recall@1']:.3f} | {c['recall@5']:.3f} | "
                     f"{c['recall@10']:.3f} | {c['recall@20']:.3f} | {c['mrr']:.3f} | "
                     f"{c['ratio_vs_fp32']['recall@20']:.1%} | {'yes' if c['meets_97pct_at20'] else 'no'} |")
    lines += ["", "Image->image near-duplicate (source found among all originals; mean over 3 variants), "
                  "plus top-10 neighbour overlap vs 768-D fp32:", "",
              "| Representation | dup R@1 | dup R@5 | NN10 overlap |", "|---|---|---|---|"]
    for n, c in dup.items():
        lines.append(f"| {n} | {c['dup_recall_at1']:.3f} | {c['dup_recall_at5']:.3f} | {c['nn10_overlap_vs_fp32']:.3f} |")
    L = report["latency_ms_single_item_cpu"]
    lines += ["", f"CPU single-item encode ({a.dtype}, {a.image_tokens} image tokens, {torch.get_num_threads()} threads): text p50 {L['text_p50']:.0f} ms "
                  f"(p95 {L['text_p95']:.0f}), image p50 {L['image_p50']:.0f} ms (p95 {L['image_p95']:.0f})."]
    md = "\n".join(lines)
    a.out.with_suffix(".md").write_text(md)
    print("\n" + md)
    print("\nwrote", a.out)
    return 0


if __name__ == "__main__":
    sys.exit(main())
