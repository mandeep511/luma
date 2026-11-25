"""Contact sheets for every unowned two-photo People cluster.

8 pairs per sheet, two crops per pair. Read-only; photos pulled from the phone once into
a caller-supplied cache. Output is for manual review.
"""
import argparse
import os
import pathlib
import sqlite3
import subprocess

os.environ.setdefault("OPENBLAS_NUM_THREADS", "1")
import numpy as np
from PIL import Image, ImageDraw, ImageFont, ImageOps

ADB = r"C:\Projects\android-stuff\gallery-app\.toolchain\android-sdk\platform-tools\adb.exe"
SERIAL = "51031VDAQ0008S"
TILE = 180
COLS = 4
FONT = ImageFont.truetype("C:/Windows/Fonts/segoeui.ttf", 12)
FONT_B = ImageFont.truetype("C:/Windows/Fonts/segoeuib.ttf", 15)


def fetch(row, cache):
    target = cache / f"{row['media_id']}.img"
    if target.exists() and target.stat().st_size > 0:
        return target
    rel = (row["relative_path"] or "").strip("/")
    remote = f"/sdcard/{rel}/{row['display_name']}" if rel else None
    if not remote:
        return None
    p = subprocess.run(
        [ADB, "-s", SERIAL, "exec-out", "cat", remote],
        stdout=subprocess.PIPE,
        stderr=subprocess.DEVNULL,
    )
    if p.returncode != 0 or len(p.stdout) < 1024:
        return None
    target.write_bytes(p.stdout)
    return target


def crop(img, row):
    w, h = img.size
    l, t, r, b = row["box_l"], row["box_t"], row["box_r"], row["box_b"]
    fw, fh = (r - l) * w, (b - t) * h
    cx, cy = (l + r) / 2 * w, (t + b) / 2 * h
    side = max(fw, fh) * 2.0
    return img.crop(
        (max(0, int(cx - side / 2)), max(0, int(cy - side / 2)),
         min(w, int(cx + side / 2)), min(h, int(cy + side / 2)))
    ).resize((TILE, TILE), Image.LANCZOS)


def main():
    p = argparse.ArgumentParser()
    p.add_argument("catalog")
    p.add_argument("out")
    p.add_argument("--per-sheet", type=int, default=8)
    a = p.parse_args()
    out = pathlib.Path(a.out)
    out.mkdir(parents=True, exist_ok=True)
    cache = out / "photos"
    cache.mkdir(exist_ok=True)
    db = sqlite3.connect(f"file:{pathlib.Path(a.catalog).resolve().as_posix()}?mode=ro", uri=True)
    db.row_factory = sqlite3.Row
    rows = [dict(r) for r in db.execute("""
        select f.id,f.media_id,f.cluster_id,f.quality,f.box_l,f.box_t,f.box_r,f.box_b,
               m.display_name,m.relative_path,m.day_taken
        from faces f join media m on m.id=f.media_id
        where f.cluster_id is not null and f.person_id is null and f.size_px>=40
          and m.accessible=1 and m.hidden=0
        order by f.cluster_id,f.quality desc,f.id""")]
    clusters = {}
    for r in rows:
        clusters.setdefault(int(r["cluster_id"]), []).append(r)
    pairs = []
    for cid, faces in clusters.items():
        by_photo = {}
        for f in faces:
            by_photo.setdefault(f["media_id"], f)
        if len(by_photo) < 2:
            continue
        picks = sorted(by_photo.values(), key=lambda f: -(f["quality"] or 0))[:2]
        pairs.append((cid, picks))
    pairs.sort()
    print("pairs", len(pairs))
    for sheet_idx in range(0, len(pairs), a.per_sheet):
        batch = pairs[sheet_idx:sheet_idx + a.per_sheet]
        rows_n = (len(batch) + (COLS // 2) - 1) // (COLS // 2)
        canvas = Image.new("RGB", (COLS * TILE, rows_n * (TILE + 36) + 6), (24, 24, 24))
        draw = ImageDraw.Draw(canvas)
        for n, (cid, picks) in enumerate(batch):
            row = n // (COLS // 2)
            col = (n % (COLS // 2)) * 2
            for k, face in enumerate(picks):
                x = (col + k) * TILE
                y = row * (TILE + 36)
                path = fetch(face, cache)
                if path is None:
                    draw.rectangle([x, y, x + TILE - 2, y + TILE - 2], fill=(45, 45, 45))
                    continue
                try:
                    img = ImageOps.exif_transpose(Image.open(path)).convert("RGB")
                    canvas.paste(crop(img, face), (x, y))
                except Exception:
                    continue
                draw.text((x + 2, y + TILE + 1),
                          f"f{face['id']} m{face['media_id']} q{face['quality'] or 0:.2f}",
                          font=FONT, fill=(210, 210, 210))
            draw.text(((col) * TILE + 2, row * (TILE + 36) + TILE + 17),
                      f"cluster {cid}  d{picks[0]['day_taken']}",
                      font=FONT, fill=(160, 200, 160))
        path = out / f"pairs-{sheet_idx // a.per_sheet:02d}.jpg"
        canvas.save(path, quality=90)
        print("wrote", path)


if __name__ == "__main__":
    main()
