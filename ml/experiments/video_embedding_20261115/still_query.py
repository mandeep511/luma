#!/usr/bin/env python
"""Cross-modal probe: use a cropped still from the MIDDLE of each clip as the query.

The clip vectors never see this crop (they see whole frames), so it asks the question the note
needs: does a text/video representation land close enough to a video that a still of a different
moment retrieves it? Writes img2video.npz, consumed by run_experiment.py.
"""
from __future__ import annotations

import json
from pathlib import Path

import cv2
import numpy as np
import torch
from PIL import Image

HERE = Path(__file__).resolve().parent
ML = HERE.parents[1]
D = ML / "data" / "video-embed-2026-11-15"


def main() -> int:
    from sentence_transformers import SentenceTransformer
    man = json.loads((D / "manifest.json").read_text(encoding="utf-8"))
    lab = json.loads((HERE / "labels.json").read_text(encoding="utf-8"))
    m = SentenceTransformer(str(ML / "models" / "emb2-hf"),
                            model_kwargs={"torch_dtype": torch.bfloat16}, device="cuda").eval()

    crops = []
    for c in lab["clips"]:
        path = D / next(e["file"] for e in man["videos"] if e["slug"] == c["slug"])
        cap = cv2.VideoCapture(str(path))
        cap.set(cv2.CAP_PROP_POS_MSEC, 5000.0)
        ok, fr = cap.read()
        cap.release()
        if not ok:
            raise RuntimeError(f"no 5 s frame in {path}")
        im = Image.fromarray(cv2.cvtColor(fr, cv2.COLOR_BGR2RGB))
        w, h = im.size
        s = 0.7
        crops.append(im.crop((int(w * (1 - s) / 2), int(h * (1 - s) / 2),
                              int(w * (1 + s) / 2), int(h * (1 + s) / 2))))
    v = m.encode(crops, batch_size=7, normalize_embeddings=True)
    v = v / np.linalg.norm(v, axis=1, keepdims=True)
    np.savez_compressed(HERE / "img2video.npz", query=v)
    print("wrote", HERE / "img2video.npz", v.shape)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
