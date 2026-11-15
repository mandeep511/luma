# Model review — OCR, detection and cutout (11 November 2026)

Research was delegated to smaller search agents against Hugging Face task/trending charts and
community reports (Reddit where accessible, GitHub issues and independent benchmarks). This is a
selection review, not a device-performance claim. Exact mobile artifacts were preferred over VLM
leaderboards and model-card hype.

## Verdict

| Slot | Ship now | Why / next experiment |
|---|---|---|
| Objects | **Keep RF-DETR Nano LiteRT** | 48.4 COCO AP, Apache-2.0, pinned split graph already working. The meaningful speedup is enabling `litert-gpu` with a parity gate, not changing models. Optional fast-lane experiment: Arm YOLO26n int8w (3.35 MB, ~21 ms on one Arm core on Vivo X300, AGPL-3.0, ~8.4 AP lower). |
| OCR | **Keep PP-OCRv6 Small LiteRT** | Current, Apache-2.0, 18,710-token vocabulary covering zh, zh-Hant, en, ja and 46 Latin-script languages (no Devanagari), already producing searchable text. Medium is only ~2 points better for 4–5× compute; OCR VLMs are seconds per page and unsuitable for bulk indexing. |
| Interactive cutout | **Keep EdgeTAM** | Best practical interactive slot; add SAM 2.1 Hiera-Tiny LiteRT as an optional quality tier behind the same decoder contract. Do not replace with SAM 3/3.1 (size, latency and distribution constraints). |
| Subject matte | **Keep BiRefNet_lite for quality; add ormbg as a fast tier** | The user-visible quality win is wiring `prompt mask → crop → alpha refinement`, not a backbone swap. ormbg is Apache-2.0 with a real mobile export; BiRefNet-lite-512 is the cheaper candidate for the quality path. |

There is no PP-OCRv7 and no prebuilt LiteRT/YOLO replacement that is both materially more accurate
and a better fit for this app. Trending OCR/detection charts are dominated by multi-hundred-MB to
multi-GB VLMs that do not belong in background per-photo indexing.

## New optional pins (not downloaded or enabled)

| Artifact | Immutable URL | Bytes | SHA-256 |
|---|---|---|---|
| YOLO26n int8w LiteRT | `https://huggingface.co/Arm/yolo26n-int8w-litert/resolve/16a6e5cd473fb3ab01a418f14a1ea7bba07c70c4/yolo26n_conv_fc_f16_int8w.tflite` | 3,349,280 | `7e38138140fada47534e1a8b409f9a7f66913c4fd0d65fc374de9a160f677357` |
| ormbg LiteRT | `https://huggingface.co/litert-community/ormbg-LiteRT/resolve/8dfdacc4ebceafd4d55195fdbd3baf8470610518/ormbg.tflite` | 176,240,148 | `f6e359cf35c55e7bf216eb3141f6d76828667a5e8e67a929f53e9f7f38fae030` |
| SAM 2.1 Tiny encoder | `https://huggingface.co/litert-community/SAM2.1-Hiera-Tiny-Image-Encoder/resolve/d701df10082ef6bc9d5c47484070813578539df1/sam2_tiny_image_encoder_v2_fp16.tflite` | 80,278,528 | `9f87693052c7c9bee2271f86d947420d7409ef0c2bec36c1885335afab90f6be` |
| SAM 2.1 Tiny decoder | `https://huggingface.co/litert-community/SAM2.1-Hiera-Tiny-Mask-Decoder/resolve/049c2500a5f2c358f194dbc313eb20a68bc57222/sam2_tiny_mask_decoder_v2_fp16.tflite` | 16,968,160 | `80d668b19156c548f31a8c8eb3cc1da2127de36e24e96ef923467a1e54c99e76` |
| BiRefNet-lite 512 | `https://huggingface.co/studioludens/birefnet-lite-512/resolve/962e67969ec6acec9c19fab76acee4f5e22e990c/onnx/model_fp16.onnx` | 98,484,532 | `eff9216bb2f9d3f023d9c2b7196845a7485739ab1f231593633e4d2344ffc516` |

These are candidates only. Enabling one requires a pack/slot, preprocessing/postprocessing, a
bounded download/verify/load run and a quality comparison on this device. No model is declared
installed by being listed here.

## Evidence links

- [RF-DETR Nano LiteRT](https://huggingface.co/litert-community/RF-DETR-Nano-LiteRT) and
  [RF-DETR benchmarks](https://rfdetr.roboflow.com/latest/learn/benchmarks).
- [Arm YOLO26n int8w LiteRT](https://huggingface.co/Arm/yolo26n-int8w-litert).
- [PP-OCRv6 Small LiteRT](https://huggingface.co/litert-community/PP-OCRv6-Small-LiteRT) and
  [PP-OCRv6 release notes](https://huggingface.co/blog/PaddlePaddle/pp-ocrv6).
- [ormbg LiteRT](https://huggingface.co/litert-community/ormbg-LiteRT),
  [SAM 2.1 Tiny encoder](https://huggingface.co/litert-community/SAM2.1-Hiera-Tiny-Image-Encoder),
  [BiRefNet-lite-512](https://huggingface.co/studioludens/birefnet-lite-512).
- Community comparisons: [YOLO 11 vs YOLO 26](https://www.reddit.com/r/computervision/comments/1r8wahf/yolo_11_vs_yolo_26),
  [DetectionBench](https://www.reddit.com/r/computervision/comments/1vmi5ec/detectionbench_an_open_benchmark_comparing_yolo),
  [best open-source OCR in 2026](https://www.reddit.com/r/LocalLLaMA/comments/1sk6kst/what_is_the_best_open_source_ocr_in_2026).
  Reddit snippets were accessible for these threads; Twitter/X was not reliably retrievable and is
  not treated as evidence.

## Boundaries

- Hugging Face `image-segmentation`/`background-removal` charts still favor BiRefNet/RMBG. RMBG-2.0
  is excluded on device for size/RAM and Android stability reports, not because it is unfashionable.
- Vendor latency numbers are for other devices/runtimes. This Pixel's CPU/GPU/PowerVR parity and
  speed still require a local benchmark.
- Cutout is not considered a feature until a user can invoke it, see a mask and export/undo it.
  Adding weights alone would not make the feature connected.
