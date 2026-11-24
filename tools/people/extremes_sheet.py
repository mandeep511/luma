"""Sheet of the extremes of one person/cluster: lowest and highest cosine to the group centroid.

Useful for judging whether a large group is contaminated (low tail is someone else) or merely
has hard angles, and for comparing a small fragment against a large identity.
"""
import argparse
import json
import os
import pathlib
import sqlite3

os.environ.setdefault("OPENBLAS_NUM_THREADS", "1")
import numpy as np
from PIL import Image, ImageDraw, ImageFont, ImageOps

ADB = r"C:\Projects\android-stuff\gallery-app\.toolchain\android-sdk\platform-tools\adb.exe"
SERIAL = "51031VDAQ0008S"
TILE = 190
COLS = 4
FONT = ImageFont.truetype("C:/Windows/Fonts/segoeui.ttf", 12)
FONT_B = ImageFont.truetype("C:/Windows/Fonts/segoeuib.ttf", 15)


def load(db_path):
    db = sqlite3.connect(f"file:{pathlib.Path(db_path).resolve().as_posix()}?mode=ro", uri=True)
    db.row_factory = sqlite3.Row
    rows = [dict(r) for r in db.execute("""
        select f.id,f.media_id,f.person_id,f.cluster_id,f.quality,f.embedding,f.embedding_producer,
               f.embedding_revision,f.box_l,f.box_t,f.box_r,f.box_b,m.revision media_revision,
               m.accessible,m.hidden,m.day_taken,m.relative_path,m.display_name,m.orientation_degrees
        from faces f join media m on m.id=f.media_id
        where f.embedding is not null and f.assignment between 0 and 3
          and m.accessible=1 and m.hidden=0 order by f.id""")]
    db.close()
    keep, vecs = [], []
    for r in rows:
        if not r["embedding_producer"] or r["embedding_revision"] != r["media_revision"]:
            continue
        v = np.frombuffer(r["embedding"], dtype=np.int8).astype(np.float32)
        n = float(np.linalg.norm(v))
        if n <= 1e-6:
            continue
        keep.append(r)
        vecs.append(v / n)
    return keep, np.asarray(vecs, dtype=np.float32)


def fetch(row, photo_dir):
    target = photo_dir / f"{row['media_id']}.img"
    if target.exists() and target.stat().st_size > 0:
        return target
    rel = (row["relative_path"] or "").strip("/")
    remote = f"/sdcard/{rel}/{row['display_name']}" if rel else None
    if not remote:
        return None
    import subprocess

    p = subprocess.run([ADB, "-s", SERIAL, "exec-out", "cat", remote], stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
    if p.returncode != 0 or len(p.stdout) < 1024:
        return None
    target.write_bytes(p.stdout)
    return target


def crop(img, f):
    w, h = img.size
    l, t, r, b = f["box_l"], f["box_t"], f["box_r"], f["box_b"]
    fw, fh = (r - l) * w, (b - t) * h
    cx, cy = (l + r) / 2 * w, (t + b) / 2 * h
    side = max(fw, fh) * 1.9
    return img.crop(
        (max(0, int(cx - side / 2)), max(0, int(cy - side / 2)),
         min(w, int(cx + side / 2)), min(h, int(cy + side / 2)))
    ).resize((TILE, TILE), Image.LANCZOS)


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--db", required=True)
    p.add_argument("--out", required=True)
    p.add_argument("--person", type=int)
    p.add_argument("--cluster")
    p.add_argument("--n", type=int, default=12)
    a = p.parse_args()
    faces, vecs = load(a.db)
    if a.person:
        members = [i for i, f in enumerate(faces) if f["person_id"] == a.person and f["cluster_id"] is not None]
        label = f"person {a.person}"
    else:
        cid = int(a.cluster)
        members = [i for i, f in enumerate(faces) if f["cluster_id"] == cid]
        label = f"cluster {cid}"
    if not members:
        raise SystemExit("no members")
    c = vecs[members].sum(axis=0)
    c /= np.linalg.norm(c)
    cos = vecs[members] @ c
    order = np.argsort(cos)
    picks = list(members[i] for i in order[: a.n]) + list(members[i] for i in order[-a.n:])
    # one per photo, preserving order
    seen, uniq = set(), []
    for i in picks:
        if faces[i]["media_id"] in seen:
            continue
        seen.add(faces[i]["media_id"])
        uniq.append(i)
    out = pathlib.Path(a.out)
    out.mkdir(parents=True, exist_ok=True)
    photo_dir = out / "photos"
    photo_dir.mkdir(exist_ok=True)
    rows = (len(uniq) + COLS - 1) // COLS
    canvas = Image.new("RGB", (COLS * TILE, 54 + rows * (TILE + 34)), (24, 24, 24))
    d = ImageDraw.Draw(canvas)
    d.text((8, 8), f"{label}: low / high cosine to centroid", font=FONT_B, fill=(240, 240, 240))
    d.text((8, 30), f"{len(members)} faces · cohesion {float((vecs[members].sum(0) @ vecs[members].sum(0)) / (len(members)*(len(members)-1))):.3f}", font=FONT, fill=(170, 170, 170))
    for n, i in enumerate(uniq):
        f = faces[i]
        path = fetch(f, photo_dir)
        x, y = (n % COLS) * TILE, 54 + (n // COLS) * (TILE + 34)
        if path is None:
            d.rectangle([x, y, x + TILE - 2, y + TILE - 2], fill=(45, 45, 45))
            continue
        try:
            img = ImageOps.exif_transpose(Image.open(path)).convert("RGB")
            canvas.paste(crop(img, f), (x, y))
        except Exception:
            continue
        d.text((x + 2, y + TILE + 1), f"cos {float(cos[list(members).index(i)]):.2f} q{f['quality'] or 0:.2f}", font=FONT, fill=(220, 220, 220))
        d.text((x + 2, y + TILE + 15), f"f{f['id']} m{f['media_id']} d{f['day_taken']}", font=FONT, fill=(150, 150, 150))
    path = out / f"{label.replace(' ', '-')}-extremes.jpg"
    canvas.save(path, quality=90)
    print(path, "tiles", len(uniq))


if __name__ == "__main__":
    main()
