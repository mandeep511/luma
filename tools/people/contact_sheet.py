"""Build visual contact sheets for People clusters from the live catalog.

Read-only. Decodes the stored int8 vectors only to rank representatives and to print each
face's cosine to its group centroid; the sheet itself is the photo crop at the stored box.

Photos are read from the phone over adb (exec-out cat), cropped with Pillow and never written
back. Output goes to a caller-supplied temp directory.

Usage:
  python tools/people/contact_sheet.py --db <catalog.db> --out <dir> \
      --persons 620,706,705,703 --per-group 8
"""
import argparse
import json
import os
import pathlib
import sqlite3
import subprocess

os.environ.setdefault("OPENBLAS_NUM_THREADS", "1")
import numpy as np
from PIL import Image, ImageDraw, ImageFont, ImageOps

ADB = r"C:\Projects\android-stuff\gallery-app\.toolchain\android-sdk\platform-tools\adb.exe"
SERIAL = "51031VDAQ0008S"
TILE = 190
COLS = 4
FONT = ImageFont.truetype("C:/Windows/Fonts/segoeui.ttf", 12)
FONT_B = ImageFont.truetype("C:/Windows/Fonts/segoeuib.ttf", 15)


def resolve_photo(row):
    rel = (row["relative_path"] or "").strip("/")
    name = row["display_name"]
    return f"/sdcard/{rel}/{name}" if rel else None


def fetch(remote, cache_dir, media_id):
    target = cache_dir / f"{media_id}.img"
    if target.exists() and target.stat().st_size > 0:
        return target
    if not remote:
        return None
    proc = subprocess.run(
        [ADB, "-s", SERIAL, "exec-out", "cat", remote],
        stdout=subprocess.PIPE,
        stderr=subprocess.DEVNULL,
    )
    if proc.returncode != 0 or len(proc.stdout) < 1024:
        return None
    target.write_bytes(proc.stdout)
    return target


def crop_face(img, box, margin=0.45):
    w, h = img.size
    l, t, r, b = box
    fw, fh = (r - l) * w, (b - t) * h
    cx, cy = (l + r) / 2 * w, (t + b) / 2 * h
    side = max(fw, fh) * (1 + margin * 2)
    left = max(0, int(cx - side / 2))
    top = max(0, int(cy - side / 2))
    right = min(w, int(cx + side / 2))
    bottom = min(h, int(cy + side / 2))
    return img.crop((left, top, right, bottom)).resize((TILE, TILE), Image.LANCZOS)


def load(db_path):
    db = sqlite3.connect(f"file:{pathlib.Path(db_path).resolve().as_posix()}?mode=ro", uri=True)
    db.row_factory = sqlite3.Row
    faces = [dict(r) for r in db.execute("""
        select f.id,f.media_id,f.person_id,f.cluster_id,f.assignment,f.ambiguous,f.quality,
               f.size_px,f.embedding,f.embedding_producer,f.embedding_revision,
               f.box_l,f.box_t,f.box_r,f.box_b,
               m.revision media_revision,m.accessible,m.hidden,m.date_taken,m.day_taken,
               m.relative_path,m.display_name,m.width_px,m.height_px,m.orientation_degrees
        from faces f join media m on m.id=f.media_id
        where f.embedding is not null and f.assignment between 0 and 3
          and m.accessible=1 and m.hidden=0
        order by f.id""")]
    db.close()
    faces = [
        f
        for f in faces
        if f["embedding_producer"] and f["embedding_revision"] == f["media_revision"]
        and f["size_px"] >= 40
    ]
    vecs = []
    keep = []
    for f in faces:
        v = np.frombuffer(f["embedding"], dtype=np.int8).astype(np.float32)
        n = float(np.linalg.norm(v))
        if n <= 1e-6:
            continue
        keep.append(f)
        vecs.append(v / n)
    return keep, np.asarray(vecs, dtype=np.float32)


def representatives(faces, vecs, members, per_group, seed=0):
    """One face per photo, spread across time, highest quality first within each stratum."""
    by_photo = {}
    for i in members:
        f = faces[i]
        prev = by_photo.get(f["media_id"])
        if prev is None or (f["quality"] or 0) > (faces[prev]["quality"] or 0):
            by_photo[f["media_id"]] = i
    pool = list(by_photo.values())
    pool.sort(key=lambda i: (faces[i]["day_taken"], faces[i]["id"]))
    if len(pool) <= per_group:
        return pool
    # Even time samples so a long-running identity is not judged by one week.
    picks = np.linspace(0, len(pool) - 1, per_group).round().astype(int)
    out = [pool[i] for i in picks]
    seen = set(out)
    for i in sorted(pool, key=lambda i: -(faces[i]["quality"] or 0)):
        if len(out) >= per_group:
            break
        if i not in seen:
            out.append(i)
            seen.add(i)
    return out


def sheet(faces, vecs, members, title, out_path, photo_dir, per_group):
    centroid = vecs[members].sum(axis=0)
    centroid /= max(float(np.linalg.norm(centroid)), 1e-9)
    reps = representatives(faces, vecs, members, per_group)
    rows = (len(reps) + COLS - 1) // COLS
    head = 54
    canvas = Image.new("RGB", (COLS * TILE, head + rows * (TILE + 34)), (24, 24, 24))
    draw = ImageDraw.Draw(canvas)
    draw.text((8, 8), title, font=FONT_B, fill=(240, 240, 240))
    draw.text(
        (8, 30),
        f"{len(members)} faces / {len({faces[i]['media_id'] for i in members})} photos"
        f" · cohesion {cohesion(vecs, members):.3f}",
        font=FONT,
        fill=(170, 170, 170),
    )
    used = 0
    for n, i in enumerate(reps):
        f = faces[i]
        remote = resolve_photo(f)
        path = fetch(remote, photo_dir, f["media_id"])
        x = (n % COLS) * TILE
        y = head + (n // COLS) * (TILE + 34)
        if path is None:
            draw.rectangle([x, y, x + TILE - 2, y + TILE - 2], fill=(45, 45, 45))
            draw.text((x + 6, y + 8), "no photo", font=FONT, fill=(200, 120, 120))
            continue
        try:
            img = Image.open(path)
            img = ImageOps.exif_transpose(img).convert("RGB")
            img = crop_face(img, (f["box_l"], f["box_t"], f["box_r"], f["box_b"]))
        except Exception as exc:  # noqa: BLE001 - report, never crash the whole sheet
            draw.rectangle([x, y, x + TILE - 2, y + TILE - 2], fill=(45, 45, 45))
            draw.text((x + 6, y + 8), type(exc).__name__, font=FONT, fill=(200, 120, 120))
            continue
        canvas.paste(img, (x, y))
        score = float(vecs[i] @ centroid)
        used += 1
        draw.text((x + 2, y + TILE + 1), f"cos {score:.2f}  q{f['quality'] or 0:.2f}", font=FONT, fill=(220, 220, 220))
        day = f["day_taken"]
        draw.text((x + 2, y + TILE + 15), f"f{f['id']} m{f['media_id']} d{day}", font=FONT, fill=(150, 150, 150))
    canvas.save(out_path, quality=90)
    return used


def cohesion(x, idx):
    if len(idx) < 2:
        return 1.0
    v = x[idx].astype(np.float64)
    total = v.sum(axis=0)
    return float((total @ total) / (len(idx) * (len(idx) - 1)))


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--db", required=True)
    p.add_argument("--out", required=True)
    p.add_argument("--persons", default="")
    p.add_argument("--clusters", default="")
    p.add_argument("--per-group", type=int, default=8)
    a = p.parse_args()
    out = pathlib.Path(a.out)
    out.mkdir(parents=True, exist_ok=True)
    photo_dir = out / "photos"
    photo_dir.mkdir(exist_ok=True)
    faces, vecs = load(a.db)
    print(f"{len(faces)} vector faces")
    index = {}
    for i, f in enumerate(faces):
        index.setdefault(("p", f["person_id"]), []).append(i)
        index.setdefault(("c", f["cluster_id"]), []).append(i)

    manifest = []
    if a.persons:
        for pid in [int(v) for v in a.persons.split(",") if v]:
            members = list(index.get(("p", pid), []))
            if not members:
                print(f"person {pid}: no clustered faces")
                continue
            name = f"person-{pid}-{len(members)}"
            used = sheet(faces, vecs, members, f"Person {pid}", out / f"{name}.jpg", photo_dir, a.per_group)
            print(name, "tiles", used)
            manifest.append(dict(kind="person", id=pid, faces=len(members), sheet=f"{name}.jpg"))
    if a.clusters:
        for cid in [int(v) for v in a.clusters.split(",") if v]:
            members = index.get(("c", cid), [])
            if not members:
                print(f"cluster {cid}: no faces")
                continue
            name = f"cluster-{cid}-{len(members)}"
            used = sheet(faces, vecs, members, f"Cluster {cid}", out / f"{name}.jpg", photo_dir, a.per_group)
            print(name, "tiles", used)
            manifest.append(dict(kind="cluster", id=cid, faces=len(members), sheet=f"{name}.jpg"))
    (out / "manifest.json").write_text(json.dumps(manifest, indent=1), encoding="utf-8")


if __name__ == "__main__":
    main()
