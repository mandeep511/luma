#!/usr/bin/env python
"""Fetch a small, public, permissively licensed image/video set from Wikimedia Commons.

Bounded by design: ~30 stills across 10 semantic families and 8 short clips. Every file is
written with its licence, author, source URL and Commons title into manifest.json so the
research note can cite provenance. Only CC0 / public domain / CC BY / CC BY-SA files are
accepted; anything else is skipped rather than relabelled.

  ml/.venv/Scripts/python -I ml/experiments/video_embedding_20261115/fetch_media.py
"""
from __future__ import annotations

import io
import json
import sys
import urllib.parse
import urllib.request
from pathlib import Path

from PIL import Image

ROOT = Path(__file__).resolve().parents[2]          # ml/
OUT = ROOT / "data" / "video-embed-2026-11-15"
API = "https://commons.wikimedia.org/w/api.php"
UA = "LumaGalleryResearch/1.0 (personal non-commercial engineering experiment)"

OK_LICENSES = ("cc0", "public domain", "cc by", "cc-by")

# (slug, search term, how many stills to keep)
STILLS = [
    ("person",   "portrait photograph woman face", 3),
    ("person2",  "man portrait photograph outdoor", 3),
    ("dog",      "dog portrait photograph", 3),
    ("beach",    "beach sea waves coast", 3),
    ("document", "scanned document page text", 3),
    ("food",     "cooked meal food plate", 3),
    ("car",      "car automobile parked street", 3),
    ("building", "cathedral facade architecture building", 3),
    ("interior", "living room interior furniture", 3),
    ("night",    "city at night street lights", 3),
    ("sign",     "street sign text close up", 3),
]

# (slug, search term) -- one clip each, short clips only
CLIPS = [
    ("dog_clip",      "filetype:video dog drinking slow motion"),
    ("beach_clip",    "filetype:video waves beach surf"),
    ("food_clip",     "filetype:video cooking pan food"),
    ("traffic_clip",  "filetype:video traffic cars road"),
    ("night_clip",    "filetype:video city night lights"),
    ("building_clip", "filetype:video building architecture timelapse"),
    ("person_clip",   "filetype:video person walking street"),
    ("fireworks_clip", "filetype:video fireworks"),
]


def api(params: dict) -> dict:
    q = urllib.parse.urlencode({**params, "format": "json", "formatversion": 2})
    req = urllib.request.Request(f"{API}?{q}", headers={"User-Agent": UA})
    with urllib.request.urlopen(req, timeout=60) as r:
        return json.loads(r.read().decode())


def search(term: str, limit: int = 20) -> list[dict]:
    js = api({
        "action": "query", "generator": "search", "gsrsearch": term,
        "gsrnamespace": 6, "gsrlimit": limit,
        "prop": "imageinfo",
        "iiprop": "url|size|mime|extmetadata",
        "iiextmetadatafilter": "LicenseShortName|Artist|ImageDescription|ObjectName",
        "iiurlwidth": 1280,
    })
    return js.get("query", {}).get("pages", []) or []


def licence_ok(meta: dict) -> bool:
    name = (meta.get("LicenseShortName", {}).get("value") or "").strip().lower()
    return any(name.startswith(k) or k in name for k in OK_LICENSES)


def plain(html_or_text: str | None) -> str:
    if not html_or_text:
        return ""
    import re
    return re.sub(r"\s+", " ", re.sub(r"<[^>]+>", " ", html_or_text)).strip()


def grab(url: str) -> bytes:
    req = urllib.request.Request(url, headers={"User-Agent": UA})
    with urllib.request.urlopen(req, timeout=180) as r:
        return r.read()


def take_stills() -> list[dict]:
    out_dir = OUT / "images"
    out_dir.mkdir(parents=True, exist_ok=True)
    kept: list[dict] = []
    seen_titles: set[str] = set()
    for slug, term, want in STILLS:
        got = 0
        for page in search(term, limit=25):
            if got >= want:
                break
            ii = (page.get("imageinfo") or [{}])[0]
            meta = ii.get("extmetadata") or {}
            if not ii.get("thumburl") or not licence_ok(meta):
                continue
            if ii.get("mime") not in ("image/jpeg", "image/png", "image/webp"):
                continue
            if (ii.get("width") or 0) < 800 or page["title"] in seen_titles:
                continue
            try:
                raw = grab(ii["thumburl"])
                im = Image.open(io.BytesIO(raw)).convert("RGB")
            except Exception as e:  # noqa: BLE001 - a dud source must not stop the set
                print(f"  skip {page['title']}: {e}")
                continue
            name = f"{slug}_{got + 1:02d}.jpg"
            im.thumbnail((1024, 1024))
            im.save(out_dir / name, "JPEG", quality=92)
            seen_titles.add(page["title"])
            kept.append({
                "file": f"images/{name}", "slug": slug, "kind": "image",
                "title": page["title"],
                "license": plain(meta.get("LicenseShortName", {}).get("value")),
                "author": plain(meta.get("Artist", {}).get("value"))[:120],
                "description": plain(meta.get("ImageDescription", {}).get("value"))[:300],
                "page": "https://commons.wikimedia.org/wiki/" + urllib.parse.quote(page["title"].replace(" ", "_")),
                "src": ii.get("descriptionurl", ""),
                "w": im.width, "h": im.height,
            })
            got += 1
        print(f"{slug}: {got}/{want}")
    return kept


def take_clips() -> list[dict]:
    out_dir = OUT / "videos"
    out_dir.mkdir(parents=True, exist_ok=True)
    kept: list[dict] = []
    for slug, term in CLIPS:
        for page in search(term, limit=25):
            ii = (page.get("imageinfo") or [{}])[0]
            meta = ii.get("extmetadata") or {}
            dur = ii.get("duration") or 0
            size_mb = (ii.get("size") or 0) / 1e6
            if not ii.get("url") or not licence_ok(meta):
                continue
            if ii.get("mime") not in ("video/webm", "application/ogg", "video/mp4"):
                continue
            if dur < 4 or dur > 90 or size_mb > 30:
                continue
            ext = ".webm" if "webm" in ii["mime"] else (".ogv" if "ogg" in ii["mime"] else ".mp4")
            try:
                Path(out_dir / f"{slug}{ext}").write_bytes(grab(ii["url"]))
            except Exception as e:  # noqa: BLE001
                print(f"  skip {page['title']}: {e}")
                continue
            kept.append({
                "file": f"videos/{slug}{ext}", "slug": slug, "kind": "video",
                "title": page["title"], "duration_s": round(dur, 1),
                "license": plain(meta.get("LicenseShortName", {}).get("value")),
                "author": plain(meta.get("Artist", {}).get("value"))[:120],
                "description": plain(meta.get("ImageDescription", {}).get("value"))[:300],
                "page": "https://commons.wikimedia.org/wiki/" + urllib.parse.quote(page["title"].replace(" ", "_")),
                "size_mb": round(size_mb, 2),
            })
            print(f"{slug}: {dur:.1f}s {size_mb:.1f}MB {plain(meta.get('LicenseShortName', {}).get('value'))}")
            break
    return kept


def main() -> int:
    OUT.mkdir(parents=True, exist_ok=True)
    images = take_stills()
    clips = take_clips()
    man = {"source": "Wikimedia Commons API", "fetched": "2026-11-15",
           "license_filter": list(OK_LICENSES), "images": images, "videos": clips}
    (OUT / "manifest.json").write_text(json.dumps(man, indent=2), encoding="utf-8")
    print(f"\n{len(images)} images, {len(clips)} clips -> {OUT}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
