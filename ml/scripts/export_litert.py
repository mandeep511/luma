#!/usr/bin/env python
"""Export / convert detectors to LiteRT (.tflite). Needs the DEFERRED export deps (tensorflow, onnx2tf...).

  # Ultralytics YOLO -> tflite (AGPL; output inherits AGPL unless you hold an Enterprise licence)
  python -I ml/scripts/export_litert.py yolo --weights ml/models/yolo26/yolo26n.pt --i-accept-agpl --precision fp16
  python -I ml/scripts/export_litert.py yolo --weights ... --i-accept-agpl --precision int8 --calib-dir D:/samples
      (writes ml/out/export/calib.yaml -- INT8 calibration stub; use 100-500 representative images)
  # RF-DETR (Apache-2.0): prefer prebuilt litert-community/RF-DETR-Nano-LiteRT
  python -I ml/scripts/export_litert.py rfdetr-info
Check outputs with ai_edge_litert (Linux/WSL) or on the phone.
"""
import argparse, shutil, sys
from pathlib import Path


def calib_yaml(calib_dir: Path, out: Path, names):
    out.parent.mkdir(parents=True, exist_ok=True)
    # Ultralytics int8 calibration reads the val split of a dataset yaml; point both splits at the folder.
    lines = [f"path: {calib_dir.resolve().as_posix()}", "train: .", "val: .", "names:"]
    lines += [f"  {i}: {n}" for i, n in enumerate(names)]
    out.write_text("\n".join(lines) + "\n")
    return out


def main():
    ap = argparse.ArgumentParser()
    sp = ap.add_subparsers(dest="cmd", required=True)
    y = sp.add_parser("yolo")
    y.add_argument("--weights", type=Path, required=True)
    y.add_argument("--precision", choices=["fp32", "fp16", "int8"], default="fp16")
    y.add_argument("--imgsz", type=int, default=640)
    y.add_argument("--calib-dir", type=Path)
    y.add_argument("--out-dir", type=Path, default=Path("ml/out/export"))
    y.add_argument("--i-accept-agpl", action="store_true", help="acknowledge AGPL-3.0 on weights + export")
    sp.add_parser("rfdetr-info")
    a = ap.parse_args()

    if a.cmd == "rfdetr-info":
        print("RF-DETR Nano/Small: Apache-2.0. Prebuilt LiteRT: litert-community/RF-DETR-Nano-LiteRT "
              "(graphA 48.6MB + graphB 7.6MB fp16, 384x384, split graph; host does top-300 gather + NMS).\n"
              "Own fine-tune: pip install rfdetr (deferred) -> export ONNX -> ai-edge-torch/onnx2tf. "
              "DETR decoders quantise poorly: validate recall before trusting INT8.")
        return 0
    if not a.i_accept_agpl:
        print("Ultralytics weights and exports are AGPL-3.0. Re-run with --i-accept-agpl (experiments only).", file=sys.stderr)
        return 2
    from ultralytics import YOLO
    m = YOLO(str(a.weights))
    kw = dict(format="tflite", imgsz=a.imgsz, half=a.precision == "fp16", int8=a.precision == "int8")
    if a.precision == "int8":
        if not a.calib_dir:
            print("--calib-dir required for int8", file=sys.stderr)
            return 2
        kw["data"] = str(calib_yaml(a.calib_dir, a.out_dir / "calib.yaml", m.names.values()))
    p = Path(m.export(**kw))
    a.out_dir.mkdir(parents=True, exist_ok=True)
    dest = a.out_dir / p.name
    if p.is_dir():
        shutil.copytree(p, dest, dirs_exist_ok=True)
    else:
        shutil.copy2(p, dest)
    print("exported ->", dest)
    return 0


if __name__ == "__main__":
    sys.exit(main())
