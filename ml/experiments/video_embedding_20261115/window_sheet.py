#!/usr/bin/env python
"""Second look: the exact 0-10 s @ 1 fps window the experiment uses, to fix ground truth."""
from __future__ import annotations

import json
from pathlib import Path

import cv2
from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parents[2]
D = ROOT / "data" / "video-embed-2026-11-15"


def main():
    man = json.loads((D / "manifest.json").read_text())
    rows = []
    for e in man["videos"]:
        cap = cv2.VideoCapture(str(D / e["file"]))
        fps = cap.get(cv2.CAP_PROP_FPS) or 25
        for k in range(10):
            cap.set(cv2.CAP_PROP_POS_FRAMES, int(k * fps))
            ok, fr = cap.read()
            if not ok:
                break
            rows.append((f"{e['slug']} {k}s", Image.fromarray(cv2.cvtColor(fr, cv2.COLOR_BGR2RGB))))
        cap.release()

    cell = (200, 150)
    lh = 16
    cols = 10
    for part in range(0, len(rows), 40):
        chunk = rows[part:part + 40]
        n = (len(chunk) + cols - 1) // cols
        canvas = Image.new("RGB", (cols * cell[0], n * (cell[1] + lh)), (20, 20, 20))
        dr = ImageDraw.Draw(canvas)
        for i, (lab, im) in enumerate(chunk):
            im.thumbnail(cell)
            x, y = (i % cols) * cell[0], (i // cols) * (cell[1] + lh)
            canvas.paste(im, (x, y + lh))
            dr.text((x + 3, y + 2), lab, fill=(255, 230, 140))
        out = D / f"sheet_window_{part // 40}.png"
        canvas.save(out)
        print(out, canvas.size)


if __name__ == "__main__":
    main()
