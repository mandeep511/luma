#!/usr/bin/env python
"""Write contact sheets so the ground truth is what the files actually show, not their titles.

  python -I experiments/video_embedding_20261115/contact_sheet.py
"""
from __future__ import annotations

import json
from pathlib import Path

import cv2
from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parents[2]
D = ROOT / "data" / "video-embed-2026-11-15"


def sheet(paths, out, cols, cell=(260, 200), label_h=18):
    rows = (len(paths) + cols - 1) // cols
    W, H = cols * cell[0], rows * (cell[1] + label_h)
    canvas = Image.new("RGB", (W, H), (24, 24, 24))
    draw = ImageDraw.Draw(canvas)
    for i, (label, im) in enumerate(paths):
        im = im.copy()
        im.thumbnail(cell)
        x, y = (i % cols) * cell[0], (i // cols) * (cell[1] + label_h)
        canvas.paste(im, (x + (cell[0] - im.width) // 2, y + label_h))
        draw.text((x + 4, y + 3), label, fill=(255, 220, 120))
    canvas.save(out, "PNG")
    print(out, canvas.size)


def main():
    man = json.loads((D / "manifest.json").read_text())
    imgs = [(f"{i:02d} {e['slug']}", Image.open(D / e["file"]).convert("RGB"))
            for i, e in enumerate(man["images"])]
    sheet(imgs, D / "sheet_images.png", cols=6)

    rows = []
    for e in man["videos"]:
        cap = cv2.VideoCapture(str(D / e["file"]))
        fps = cap.get(cv2.CAP_PROP_FPS) or 25
        frames = []
        for k in range(5):
            cap.set(cv2.CAP_PROP_POS_FRAMES, int(k * fps))
            ok, fr = cap.read()
            if ok:
                frames.append((f"{e['slug']} t={k}s", Image.fromarray(cv2.cvtColor(fr, cv2.COLOR_BGR2RGB))))
        cap.release()
        print(e["slug"], "decoded", len(frames), "frames, fps", round(fps, 2))
        rows.extend(frames)
    sheet(rows, D / "sheet_videos.png", cols=5, cell=(240, 180))


if __name__ == "__main__":
    main()
