#!/usr/bin/env python
"""Attribution probe: is the native <|video|> gap caused by the video marker or by the 140-token
frame budget? Re-embeds the same 8 frames per clip through the IMAGE path at 140 soft tokens
(the video default) and re-scores the 40-candidate pool.
"""
from __future__ import annotations

import json
from pathlib import Path

import numpy as np
import torch

HERE = Path(__file__).resolve().parent
ML = HERE.parents[1]
D = ML / "data" / "video-embed-2026-11-15"


def unit(x):
    x = np.asarray(x, np.float32)
    return x / np.maximum(np.linalg.norm(x, axis=-1, keepdims=True), 1e-12)


def ranks(s, t):
    return 1 + int((s > s[t]).sum())


def main() -> int:
    from PIL import Image
    import cv2
    from sentence_transformers import SentenceTransformer

    man = json.loads((D / "manifest.json").read_text(encoding="utf-8"))
    lab = json.loads((HERE / "labels.json").read_text(encoding="utf-8"))
    m = SentenceTransformer(str(ML / "models" / "emb2-hf"),
                            model_kwargs={"torch_dtype": torch.bfloat16}, device="cuda").eval()
    e = np.load(HERE / "emb.npz")
    img = e["img_emb"]

    out = {}
    for tok in (140, 280):
        m[0].processor.image_processor.max_soft_tokens = tok
        vecs = []
        for c in lab["clips"]:
            path = D / next(x["file"] for x in man["videos"] if x["slug"] == c["slug"])
            cap = cv2.VideoCapture(str(path))
            fr = []
            for t in range(8):
                cap.set(cv2.CAP_PROP_POS_MSEC, float(t) * 1000.0)
                ok, f = cap.read()
                if ok:
                    fr.append(Image.fromarray(cv2.cvtColor(f, cv2.COLOR_BGR2RGB)))
            cap.release()
            vecs.append(unit(m.encode(fr, batch_size=8, normalize_embeddings=True)).mean(0))
        V = unit(np.stack(vecs))
        q = np.concatenate([e["scene_q"], e["temp_q"]])
        S = np.concatenate([q @ img.T, q @ V.T], axis=1)
        r = [ranks(S[i], 33 + i % len(lab["clips"])) for i in range(len(q))]
        out[f"mean8_imagepath_{tok}tok"] = {
            "recall@1_pool40": float(np.mean([x <= 1 for x in r])),
            "recall@3_pool40": float(np.mean([x <= 3 for x in r])),
            "mrr": float(np.mean([1 / x for x in r])),
            "ranks": r,
            "cos_vs_280": float(np.mean(np.sum(V * unit(np.load(HERE / "emb.npz")["frame_emb"][:, :8].mean(1)), 1))),
        }
        print(tok, out[f"mean8_imagepath_{tok}tok"])

    (HERE / "token_budget_probe.json").write_text(json.dumps(out, indent=2), encoding="utf-8")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
