#!/usr/bin/env python
"""Inspect / benchmark the Google Photos face assets extracted for the 2026-11-13 teardown.

These files are the ones Google Photos 7.56.0 downloads at runtime from
https://www.gstatic.com/photos_facenet/ into `filesDir/facenet_assets`. They are **not** in the APK.
SHA-1 values below are the checksums pinned in the build (Phenotype flags 2667-2675, `byhk`).

  python -I ml/scripts/bench_google_face.py --fetch --dry-run     # sizes only, nothing written
  python -I ml/scripts/bench_google_face.py --fetch --yes         # download + verify into ml/models/google-face
  python -I ml/scripts/bench_google_face.py --inspect             # tensor shapes / ops / quantisation
  python -I ml/scripts/bench_google_face.py --bench --images D:/samples --out ml/out/google-face

WHAT RUNS: `fssd_25_8bit_v1.tflite` (face SSD, 320x320 uint8) is a normal TFLite flatbuffer and runs here.
WHAT DOES NOT: `facenet_mobile_v1_8bits_tfmini_external_weights.data` is only the *weights*; the graph is
built in native C++ (`libnative.so`, tfmini), so there is no runnable graph in the download. Likewise the
four `*.emd` quality classifiers use a private container. This script reports their headers and stops.

Licence: Google proprietary, no redistribution. Extracted for local evaluation only; never bundle into an APK.
"""
import argparse
import hashlib
import json
import sys
import time
import urllib.request
from pathlib import Path

BASE_URL = "https://www.gstatic.com/photos_facenet/"
# file name -> (sha1 pinned in the 7.56.0 build, role)
ASSETS = {
    "fssd_25_8bit_v1.tflite": ("471b5b4cddcb8e9142869ded9a7897dca0fe76c1", "MobileNetV1 + SSDLite face detector, 320x320 uint8"),
    "facenet_mobile_v1_8bits_tfmini_external_weights.data": ("35899421058d85a46aebc2bb351a020c86f892c8", "FaceNet MobileNetV1 8-bit weights (graph is native code)"),
    "BCLblurred_100.emd": ("139db740fe15b06b3c962a1b218ab613da2012f8", "blurred-face classifier"),
    "BCLfrontalgaze_200.emd": ("80dcf9ab003fb1547f532b225cb0d43f81694347", "frontal-gaze classifier"),
    "BCLnonhuman_100.emd": ("9a554cc4c7a39234d9aeb3763e8a0b0e2ce233bd", "non-human (drawing/statue) classifier"),
    "BCLunderexposed_200.emd": ("53e34dd9a0e86a4d62fcc4c28c70412b31190613", "underexposed-face classifier"),
}

DEFAULT_DIR = Path(__file__).resolve().parents[1] / "models" / "google-face"


def sha1(path: Path) -> str:
    h = hashlib.sha1()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def cmd_fetch(out: Path, dry_run: bool, yes: bool) -> int:
    out.mkdir(parents=True, exist_ok=True)
    for name, (want, role) in ASSETS.items():
        dst = out / name
        if dst.exists() and sha1(dst) == want:
            print(f"ok       {name:54s} {dst.stat().st_size:>9d}  {role}")
            continue
        if dry_run:
            req = urllib.request.Request(BASE_URL + name, method="HEAD")
            try:
                with urllib.request.urlopen(req, timeout=30) as r:
                    size = int(r.headers.get("Content-Length", -1))
            except Exception as e:  # noqa: BLE001 - report and continue
                size = -1
                print(f"head-fail {name}: {e}", file=sys.stderr)
            print(f"would-get {name:54s} {size:>9d}  {role}")
            continue
        if not yes:
            print("refusing to download without --yes", file=sys.stderr)
            return 2
        tmp = dst.with_suffix(dst.suffix + ".part")
        urllib.request.urlretrieve(BASE_URL + name, tmp)
        if sha1(tmp) != want:
            tmp.unlink()
            print(f"SHA-1 MISMATCH {name}", file=sys.stderr)
            return 1
        tmp.replace(dst)
        print(f"fetched  {name:54s} {dst.stat().st_size:>9d}  sha1 ok")
    return 0


def cmd_inspect(out: Path) -> int:
    from ai_edge_litert.interpreter import Interpreter  # local import: only needed here

    model = out / "fssd_25_8bit_v1.tflite"
    if not model.exists():
        print(f"missing {model}; run --fetch --yes first", file=sys.stderr)
        return 2
    it = Interpreter(model_path=str(model))
    it.allocate_tensors()
    print("== input")
    for d in it.get_input_details():
        print(f"   {d['name']} {list(d['shape'])} {d['dtype'].__name__} quant={d['quantization']}")
    print("== outputs (raw, undecoded: 16 regressors + class logits per anchor, BlazeFace style)")
    for d in it.get_output_details():
        print(f"   {d['name'].split('/')[1]:14s} {list(d['shape'])} {d['dtype'].__name__} quant={d['quantization']}")
    ops = {}
    for op in it._get_ops_details():
        ops[op["op_name"]] = ops.get(op["op_name"], 0) + 1
    print("== ops", json.dumps(ops, sort_keys=True))
    print("== weights blob (graph is native C++, not runnable here)")
    for name in ("facenet_mobile_v1_8bits_tfmini_external_weights.data", "BCLnonhuman_100.emd"):
        p = out / name
        if not p.exists():
            continue
        b = p.read_bytes()
        head = b[:48].split(b"\x00")[0].decode("ascii", "replace")
        print(f"   {name:54s} {len(b):>9d}  header={head!r}")
    return 0


def cmd_bench(images: Path, out: Path, model_dir: Path, threads: int) -> int:
    import numpy as np
    from PIL import Image
    from ai_edge_litert.interpreter import Interpreter

    model = model_dir / "fssd_25_8bit_v1.tflite"
    if not model.exists() or not images.is_dir():
        print("need --images DIR and a fetched model", file=sys.stderr)
        return 2
    exts = {".jpg", ".jpeg", ".png", ".webp", ".bmp"}
    files = sorted(p for p in images.rglob("*") if p.suffix.lower() in exts)[:200]
    if not files:
        print("no images", file=sys.stderr)
        return 2
    it = Interpreter(model_path=str(model), num_threads=threads)
    it.allocate_tensors()
    inp = it.get_input_details()[0]
    outs = [d for d in it.get_output_details() if "ClassPredictor" in d["name"]]

    def prep(p):
        im = Image.open(p).convert("RGB").resize((320, 320), Image.BILINEAR)
        a = np.asarray(im).astype(np.float32)
        # input quantisation is (scale 1/128, zp 128) -> [-1, 1)
        return np.clip(np.round(a / 127.5 - 1.0) * 128 + 128, 0, 255).astype(np.uint8)[None, ...]

    for _ in range(5):
        it.set_tensor(inp["index"], prep(files[0]))
        it.invoke()
    rows, lat = [], []
    for p in files:
        q = prep(p)
        t0 = time.perf_counter()
        it.set_tensor(inp["index"], q)
        it.invoke()
        lat.append((time.perf_counter() - t0) * 1000)
        peak = max(
            float(((it.get_tensor(d["index"]).astype(np.float32) - d["quantization"][1]) * d["quantization"][0]).max())
            for d in outs
        )
        rows.append({"image": str(p), "max_face_logit": round(peak, 3)})
    summary = {
        "model": str(model),
        "threads": threads,
        "images": len(files),
        "mean_ms": round(float(np.mean(lat)), 2),
        "p50_ms": round(float(np.percentile(lat, 50)), 2),
        "min_ms": round(float(np.min(lat)), 2),
        "max_ms": round(float(np.max(lat)), 2),
        "note": "class logits are undecoded (no anchor proto); use for ranking only, not as detections",
        "per_image": rows,
    }
    out.mkdir(parents=True, exist_ok=True)
    dst = out / "google_face_fssd_latency.json"
    dst.write_text(json.dumps(summary, indent=2), encoding="utf-8")
    print(json.dumps({k: v for k, v in summary.items() if k != "per_image"}, indent=2))
    print("wrote", dst)
    return 0


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--model-dir", type=Path, default=DEFAULT_DIR)
    ap.add_argument("--fetch", action="store_true")
    ap.add_argument("--dry-run", action="store_true")
    ap.add_argument("--yes", action="store_true")
    ap.add_argument("--inspect", action="store_true")
    ap.add_argument("--bench", action="store_true")
    ap.add_argument("--images", type=Path)
    ap.add_argument("--out", type=Path, default=Path(__file__).resolve().parents[1] / "out")
    ap.add_argument("--threads", type=int, default=4)
    a = ap.parse_args()
    rc = 0
    if a.fetch:
        rc |= cmd_fetch(a.model_dir, a.dry_run, a.yes)
    if a.inspect:
        rc |= cmd_inspect(a.model_dir)
    if a.bench:
        if a.images is None:
            print("--bench needs --images", file=sys.stderr)
            return 2
        rc |= cmd_bench(a.images, a.out, a.model_dir, a.threads)
    if not (a.fetch or a.inspect or a.bench):
        ap.print_help()
    return rc


if __name__ == "__main__":
    raise SystemExit(main())
