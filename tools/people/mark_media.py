"""Draw stored face boxes on one photo for manual inspection (read-only)."""
import argparse
import io
import os
import pathlib
import sqlite3
import subprocess

import numpy as np
from PIL import Image, ImageDraw, ImageFont, ImageOps

ADB = r"C:\Projects\android-stuff\gallery-app\.toolchain\android-sdk\platform-tools\adb.exe"
SERIAL = "51031VDAQ0008S"


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--db", required=True)
    p.add_argument("--media", type=int, required=True)
    p.add_argument("--out", required=True)
    a = p.parse_args()
    db = sqlite3.connect(f"file:{pathlib.Path(a.db).resolve().as_posix()}?mode=ro", uri=True)
    db.row_factory = sqlite3.Row
    m = db.execute("select * from media where id=?", (a.media,)).fetchone()
    faces = list(db.execute("select * from faces where media_id=? order by id", (a.media,)))
    db.close()
    remote = "/sdcard/" + (m["relative_path"] or "").strip("/") + "/" + m["display_name"]
    proc = subprocess.run(
        [ADB, "-s", SERIAL, "exec-out", "cat", remote],
        stdout=subprocess.PIPE,
        stderr=subprocess.DEVNULL,
    )
    out = pathlib.Path(a.out)
    out.mkdir(parents=True, exist_ok=True)
    (out / "orig.img").write_bytes(proc.stdout)
    img = ImageOps.exif_transpose(Image.open(io.BytesIO(proc.stdout))).convert("RGB")
    draw = ImageDraw.Draw(img)
    w, h = img.size
    font = ImageFont.truetype("C:/Windows/Fonts/segoeuib.ttf", max(28, w // 50))
    for f in faces:
        box = [f["box_l"] * w, f["box_t"] * h, f["box_r"] * w, f["box_b"] * h]
        draw.rectangle(box, outline=(255, 32, 32), width=max(3, w // 400))
        label = f"p{f['person_id']} f{f['id']}"
        draw.text(
            (box[0] + 8, box[1] + 8),
            label,
            font=font,
            fill=(255, 255, 0),
            stroke_width=max(2, w // 900),
            stroke_fill=(0, 0, 0),
        )
    img.thumbnail((1400, 1900))
    img.save(out / f"marked-{a.media}.jpg", quality=90)
    print(out / f"marked-{a.media}.jpg", img.size, "faces", len(faces))


if __name__ == "__main__":
    main()
