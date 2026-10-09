#!/usr/bin/env python
"""Run a detector over a folder; save boxes JSON + crops; report latency (CPU).

  # YOLO (Ultralytics .pt/.onnx/.tflite) -- AGPL, experiment only
  python -I ml/scripts/bench_detection.py --backend ultralytics --model ml/models/yolo26/yolo26n.pt \
      --images D:/samples --out ml/out/det_yolo26n --imgsz 640 --conf 0.25
  # YuNet faces (OpenCV Zoo ONNX)
  python -I ml/scripts/bench_detection.py --backend yunet \
      --model ml/models/yunet/face_detection_yunet_2023mar.onnx --images D:/samples --out ml/out/det_yunet

Outputs: <out>/boxes.json, <out>/crops/<image>_<i>_<label>.jpg, latency summary. Never modifies inputs.
"""
import argparse, json, sys, time
from pathlib import Path
import numpy as np

EXT = {".jpg", ".jpeg", ".png", ".webp", ".bmp"}


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--backend", choices=["ultralytics", "yunet"], required=True)
    ap.add_argument("--model", type=Path, required=True)
    ap.add_argument("--images", type=Path, required=True)
    ap.add_argument("--out", type=Path, required=True)
    ap.add_argument("--imgsz", type=int, default=640)
    ap.add_argument("--conf", type=float, default=0.25)
    ap.add_argument("--max-images", type=int, default=200)
    ap.add_argument("--no-crops", action="store_true")
    a = ap.parse_args()
    import cv2
    imgs = sorted(p for p in a.images.rglob("*") if p.suffix.lower() in EXT)[: a.max_images]
    if not imgs:
        print("no images", file=sys.stderr)
        return 2
    crops = a.out / "crops"
    crops.mkdir(parents=True, exist_ok=True)

    if a.backend == "ultralytics":
        from ultralytics import YOLO
        m = YOLO(str(a.model))
        names = m.names

        def run(img):
            r = m.predict(img, imgsz=a.imgsz, conf=a.conf, device="cpu", verbose=False)[0]
            return [(names[int(c)], float(s), b.tolist(), None) for b, s, c in zip(r.boxes.xyxy, r.boxes.conf, r.boxes.cls)]
    else:
        det = cv2.FaceDetectorYN.create(str(a.model), "", (320, 320), a.conf, 0.3, 5000)

        def run(img):
            h, w = img.shape[:2]
            det.setInputSize((w, h))
            _, f = det.detect(img)
            out = []
            for r in (f if f is not None else []):
                x, y, bw, bh = r[:4]
                out.append(("face", float(r[14]), [x, y, x + bw, y + bh], r[4:14].reshape(5, 2).tolist()))
            return out

    first = cv2.imread(str(imgs[0]))
    run(first)  # warmup
    lat, result = [], {}
    for p in imgs:
        img = cv2.imread(str(p))
        if img is None:
            continue
        t = time.perf_counter()
        dets = run(img)
        lat.append((time.perf_counter() - t) * 1000)
        result[p.name] = [{"label": l, "score": round(s, 4), "xyxy": [round(v, 1) for v in b], "landmarks": lm} for l, s, b, lm in dets]
        if not a.no_crops:
            for i, (l, s, b, _) in enumerate(dets):
                x1, y1, x2, y2 = [max(0, int(v)) for v in b]
                if x2 > x1 and y2 > y1:
                    cv2.imwrite(str(crops / f"{p.stem}_{i}_{l}.jpg"), img[y1:y2, x1:x2])
    summ = {"model": str(a.model), "n": len(lat), "ms_p50": float(np.percentile(lat, 50)),
            "ms_p95": float(np.percentile(lat, 95)), "total_boxes": sum(len(v) for v in result.values())}
    (a.out / "boxes.json").write_text(json.dumps({"summary": summ, "results": result}, indent=1))
    print(json.dumps(summ, indent=1))
    return 0


if __name__ == "__main__":
    sys.exit(main())
