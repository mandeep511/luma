#!/usr/bin/env python
"""Download model weights into ml/models/<name>/ (never run without user approval).

Usage (run with the venv python, isolated mode):
  python -I ml/scripts/download_models.py --list
  python -I ml/scripts/download_models.py --dry-run emb-hf yunet     # sizes only, downloads nothing
  python -I ml/scripts/download_models.py --yes emb-hf yunet         # actually download
  python -I ml/scripts/download_models.py --yes --out D:/models emb-litert-440m

Gated repos: set HF_TOKEN in the environment (or run `hf auth login` yourself) after accepting the
licence on the model page in a browser. The token is never printed or stored by this script.
None of the registry repos below were gated when checked (2026-10-09).
"""
import argparse, fnmatch, json, os, sys
from pathlib import Path

# name -> (repo_id, allow_patterns or None, priority, approx_MB, license, note)
REGISTRY = {
    "emb-hf":          ("google/embeddinggemma-2", None, 1, 1530, "Apache-2.0", "BF16 safetensors reference, 768d + Matryoshka"),
    "yolo26":          ("Ultralytics/YOLO26", ["yolo26n.pt", "yolo26s.pt", "yolo26n-seg.pt"], 1, 32, "AGPL-3.0", "experiment only"),
    "yunet":           ("opencv/face_detection_yunet", ["*.onnx", "LICENSE"], 1, 0.5, "MIT (verify LICENSE)", "face boxes + 5 landmarks"),
    "emb-litert-440m": ("litert-community/embeddinggemma-2-text-vision-440m-litert-lm", ["embeddinggemma-2-text-vision-440m.litertlm", "README.md"], 2, 388, "Apache-2.0", "generic CPU/GPU build; per-SoC NPU builds are 447-798MB each, skipped"),
    "rfdetr-nano":     ("litert-community/RF-DETR-Nano-LiteRT", None, 2, 57, "Apache-2.0", "two fp16 tflite graphs, 384x384, COCO-91"),
    "sface":           ("opencv/face_recognition_sface", ["*.onnx", "LICENSE"], 2, 49, "Apache-2.0 (verify LICENSE + training-data provenance)", "128d face embedding"),
    "insightface-buffalo": ("immich-app/buffalo_l", ["detection/model.onnx", "recognition/model.onnx", "README.md"], 1, 191, "InsightFace non-commercial (personal use OK)", "SCRFD-10G det 17MB + ArcFace R50 (w600k) 174MB ONNX"),
    "edgeface":        ("Idiap/EdgeFace-Base", ["edgeface_base.pt", "edgeface_base_checksum.txt"], 3, 73, "CC BY-NC-SA 4.0 (personal use OK)", "pickle .pt; needs Idiap GitHub backbone code; compare vs ArcFace"),
    "emb-onnx-q4":    ("onnx-community/embeddinggemma-2-ONNX", ["onnx/model_q4.*", "onnx/vision_encoder_q4.*", "*.json", "tokenizer*"], 3, 285, "Apache-2.0", "INT4 text + vision for onnxruntime"),
    "emb-litert-270m": ("litert-community/embeddinggemma-2-text-270m-litert-lm", ["embeddinggemma-2-text-270m.litertlm"], 3, 165, "Apache-2.0", "text-only fallback"),
    "mp-blazeface":    ("URL", None, 3, 1, "unverified model-card licence", "https://storage.googleapis.com/mediapipe-models/face_detector/blaze_face_short_range/float16/latest/blaze_face_short_range.tflite"),
}


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("names", nargs="*", help="registry names (see --list)")
    ap.add_argument("--list", action="store_true")
    ap.add_argument("--dry-run", action="store_true", help="query HF for file sizes only")
    ap.add_argument("--yes", action="store_true", help="required to actually download")
    ap.add_argument("--out", type=Path, default=Path(__file__).resolve().parents[1] / "models")
    ap.add_argument("--revision", default=None, help="pin a commit sha (recorded in manifest)")
    a = ap.parse_args()

    if a.list or not a.names:
        for k, (repo, _, p, mb, lic, note) in sorted(REGISTRY.items(), key=lambda kv: kv[1][2]):
            print(f"P{p} {k:16} ~{mb:>6} MB  {lic:30} {repo if repo != 'URL' else note}")
        return 0
    bad = [n for n in a.names if n not in REGISTRY]
    if bad:
        print("unknown:", bad, file=sys.stderr)
        return 2
    if not a.dry_run and not a.yes:
        print("Refusing to download without --yes (use --dry-run to preview).", file=sys.stderr)
        return 2

    from huggingface_hub import HfApi, snapshot_download
    token = os.environ.get("HF_TOKEN")  # optional; never printed
    api = HfApi(token=token)
    a.out.mkdir(parents=True, exist_ok=True)
    manifest_p = a.out / "manifest.json"
    manifest = json.loads(manifest_p.read_text()) if manifest_p.exists() else {}

    for n in a.names:
        repo, pats, _, _, lic, note = REGISTRY[n]
        if repo == "URL":
            dest = a.out / n
            if a.dry_run:
                print(f"[dry] {n}: {note} -> {dest}")
                continue
            import urllib.request
            dest.mkdir(exist_ok=True)
            f = dest / Path(note).name
            urllib.request.urlretrieve(note, f)  # fixed https URL from the registry above
            manifest[n] = {"url": note, "file": str(f)}
            print("ok", f)
            continue
        info = api.model_info(repo, revision=a.revision, files_metadata=True)
        gated = getattr(info, "gated", False)
        files = [s for s in info.siblings if not pats or any(fnmatch.fnmatch(s.rfilename, p) for p in pats)]
        total = sum((s.size or 0) for s in files)
        print(f"{n}: {repo}@{info.sha[:10]} gated={gated} license={lic} files={len(files)} total={total / 1e6:.1f} MB")
        if gated and not token:
            print("  gated repo: accept the licence on the model page, then set HF_TOKEN. Skipping.", file=sys.stderr)
            continue
        if a.dry_run:
            for s in files:
                print(f"   {s.size or 0:>12}  {s.rfilename}")
            continue
        path = snapshot_download(repo, revision=info.sha, allow_patterns=pats, local_dir=a.out / n, token=token)
        manifest[n] = {"repo": repo, "sha": info.sha, "license": lic, "path": str(path)}
        print("  ->", path)
    if not a.dry_run:
        manifest_p.write_text(json.dumps(manifest, indent=2))
    return 0


if __name__ == "__main__":
    sys.exit(main())
