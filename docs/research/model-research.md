# Gallery model research

Research date: 7 October 2026. Current official documentation, publisher model cards and original repositories were checked. This is a model selection proposal, not a claim that models were downloaded, quantized or benchmarked in this workspace. File sizes and publisher measurements are distinguished from our estimates. Pin artifact revisions and hashes when implementation begins.

## The requested embedding model exists—and it is the right direction

**Use `google/embeddinggemma-2`, announced 6 October 2026.** Do not replace it with Gemini Embedding 2 (a separate hosted API) or the older text-only `google/embeddinggemma-300m`.

Google's current docs identify EmbeddingGemma 2 as Apache 2.0, Gemma 4 based, multimodal, 740M parameters, shared 768-dimensional output, and 8,192-token context. It supports images, text, video and audio; Matryoshka outputs support 128/256/512/768 dimensions. [Official documentation](https://ai.google.dev/gemma/docs/embeddinggemma), [model card](https://ai.google.dev/gemma/docs/embeddinggemma/model_card_2), [weights](https://huggingface.co/google/embeddinggemma-2).

Its modular architecture offers text 270M, text+vision 440M, text+audio 570M, full 740M. All share a compatible vector space. The developer guide recommends 256D for constrained storage; it reports roughly 95% retained image/video/speech retrieval quality at 256D, falling to roughly 75% at 128D. These are publisher benchmark summaries, not gallery-specific accuracy. [Dated developer guide](https://developers.googleblog.com/en/embeddinggemma-2-the-developer-guide/).

### Android package to evaluate first

`litert-community/embeddinggemma-2-text-vision-440m-litert-lm` is the preferred gallery artifact. Publisher download size: **388 MB**; text backbone INT4 QAT, vision encoder INT8 QAT. Published S26 Ultra text+vision latency: **119 ms GPU**, **175 ms CPU**; CPU memory: **427 MB GPU backend**, **694 MB CPU backend**. Accelerator memory is excluded. The measurements use short signatures, averages of five iterations and second-load caches. They are not universal end-to-end gallery performance.

Text-only package is 165 MB; full package 485 MB. LiteRT-LM supports Android/Kotlin. [Artifact, configuration and benchmark methodology](https://huggingface.co/litert-community/embeddinggemma-2-text-vision-440m-litert-lm), [LiteRT-LM integration](https://ai.google.dev/edge/litert-lm).

**Recommendation:** use the 440M package with on-demand vision loading; store normalized 256D initially, benchmark 512D for clothing detail and difficult visual queries. For 100,000 images, 256D FP16 vectors alone occupy 51.2 MB decimal; 768D FP32 occupy 307.2 MB. Metadata, index graph, region crops and alignment add overhead. These are arithmetic estimates. INT8 vector storage needs measured recall validation and appropriate scale handling.

Do not keep whole-library vectors and full image bitmaps resident. Index in bounded work batches; cancel or yield indexing while the gallery is touched; load only visible thumbnails. Query embeddings are fast enough to make a search feel immediate, but image indexing is background work. Two-pass indexing can index recently opened photos first, then the remaining accessible library on power/idle constraints. Preserve index version, model checksum, crop kind and media revision. Do not mix vector spaces across upgrades without migration.

### What embeddings can and cannot establish

Good candidates: natural-language visual search, query-by-image, region similarity, scene discovery, semantic collections, video moment retrieval and wardrobe candidate matching. They do **not** prove identity, exact duplicate bytes, purchase ownership, garment identity or scene facts. Add EXIF/database filters for dates, cryptographic hashes for byte duplicates, OCR for literal text, and dedicated face recognition for people. Semantic similarity may rank two similar shirts together while confusing separate physical items.

## YOLO selection

**Start the general object benchmark with `yolo26n.pt`**, compare `yolo26n-seg.pt` only when useful masks justify its overhead. Official YOLO26 supports detection, instance/semantic segmentation, pose and other tasks. The fused nano detector is 2.4M parameters and 5.5B FLOPs at 640px. Published 38.9ms CPU ONNX and 1.7ms T4 TensorRT values are desktop/server measurements, not Android. [Official architecture and model table](https://docs.ultralytics.com/models/yolo26), [original paper](https://arxiv.org/abs/2606.03748).

## Segmentation

A SAM-family promptable segmentation model supplies tap-to-select masks (point-to-find, garment cutouts, redaction regions) alongside YOLO and EmbeddingGemma 2. Variant selection is in `segmentation.md`.

| Purpose | Proposed candidate | What must change or be evaluated |
|---|---|---|
| General objects and subject boxes | YOLO26n | COCO80 pretrained; run selected smaller input sizes and measure missed small subjects |
| Person silhouette, object-specific search | YOLO26n-seg | Masks are COCO classes; no generic garment or face specialization |
| Face boxes and alignment landmarks | Dedicated face-and-landmark nano YOLO checkpoint/custom training; benchmark against MediaPipe BlazeFace or YuNet | General COCO person boxes are not face detections; no verified publisher YOLO26 face checkpoint selected |
| Clothing item extraction | Custom nano instance segmenter with garment taxonomy | Needs item masks, wearer association and clothing-specific training; cannot use COCO weights unchanged |
| Person/garment association | Person detection + optional pose model | Associate each face to person instance, then garment masks; ask user on ambiguity |

COCO includes person, handbag, tie, suitcase and other objects, but no generic face, shirt, trousers or dress classes. [Official class list](https://docs.ultralytics.com/datasets/detect/coco). Community face forks exist, but are not automatically trustworthy commercial artifacts: inspect checkpoint provenance, evaluation and license. A newly named fork is not evidence of superiority.

YOLO26n raw fused weight arithmetic is ~4.8 MB FP16 or ~2.4 MB INT8, before export overhead, retained training branches and runtime tensors. This is an estimate, **not** the measured downloadable `.pt` size or peak RAM. Test LiteRT/ONNX export parity before choosing Android accelerator. INT8 calibration needs real gallery images, including small faces, low light and screenshots.

Ultralytics states AGPL-3.0 or Enterprise licensing applies to its code/models and derivatives; a proprietary app cannot simply assume permissive use after exporting a checkpoint. Decide open-source obligations versus an Enterprise license before committing. [Publisher licensing policy](https://www.ultralytics.com/license). This is a product dependency, not a reason to abandon YOLO exploration.

## People: dedicated identity pipeline

Face crop → landmarks/alignment → quality gate → identity vector → conservative clustering → user merge/split. Offer “not the same person,” exclude a face, and erase people indexes. Children aging, occlusion, siblings, blur and profile views require evaluation. Avoid guessing names or sensitive attributes.

InsightFace's `buffalo_sc` is a **16 MB** pack combining SCRFD-500MF and MobileFaceNet@WebFace600K; larger `buffalo_l` is 326 MB. However, published pretrained packs are **noncommercial research only** despite MIT code. Evaluate them as research baselines; do not ship by assuming code license covers weights. [Model zoo](https://github.com/deepinsight/insightface/blob/master/python-package/docs/model_zoo.md), [official license statements](https://github.com/deepinsight/insightface).

Commercial candidate to investigate: OpenCV Zoo `face_recognition_sface_2021dec.onnx` plus YuNet. The SFace directory explicitly uses Apache 2.0; training-data/commercial provenance still deserves review rather than overclaiming blanket clearance. No handset speed or weight-size measurement was made here. [Publisher SFace README](https://github.com/opencv/opencv_zoo/blob/main/models/face_recognition_sface/README.md), [recent provenance question](https://github.com/opencv/opencv_zoo/issues/313). [MediaPipe face detection](https://developers.google.com/edge/mediapipe/solutions/vision/face_detector) is a detection alternative, not identity recognition.

## Wardrobe requires several distinct tasks

1. User chooses which already confirmed person represents them.
2. Detect that person's instance and attributable clothes; ambiguous group photos need confirmation.
3. Segment garments, preserve source crops and editable masks.
4. Find potential same-item photos using multimodal embeddings; verify through local feature/detail matching and user confirmation.
5. Render a faithful cutout first; optionally generate a reconstructed ghost mannequin image.
6. Build an outfit board using original cutouts; optionally request a generative arrangement or try-on preview.

**Ghost mannequin reconstruction is not background removal.** Hidden shirt fronts, sleeve backs, folds and occluded logos require inferred pixels. A beautiful image may be the wrong garment. Keep the real crop as evidence, label reconstruction and provide side-by-side inspection. Try-on is another task again: placing a photographed garment on a person requires geometry, pose, masking and conditioning.

DeepFashion2 is useful as a research taxonomy and instance retrieval benchmark: 13 garment classes, masks, landmarks, occlusion and consumer/shop pairing. It does not cover all shoes, bags, jewelry or local attire. Dataset access/usage terms must be checked before commercial training; no commercial clearance was verified. [Original repository](https://github.com/switchablenorms/DeepFashion2).

For matting, BiRefNet is a research candidate with MIT-labeled repository/weights and lightweight variants. Background/foreground separation is not garment-specific parsing; validate export, memory and fine edges. [Publisher repository](https://github.com/ZhengPeng7/BiRefNet), [publisher checkpoint](https://huggingface.co/ZhengPeng7/BiRefNet).

## Small contemporary image models

| Candidate | Verified scope | License / platform reality | Decision |
|---|---|---|---|
| `black-forest-labs/FLUX.2-klein-4B` | 4B, four-step generation, image editing and multi-reference conditioning | Apache 2.0; publisher quotes ~13GB VRAM on consumer GPUs; official API available | Best compact server/self-hosted editing experiment for wardrobe reconstruction; benchmark fidelity |
| `black-forest-labs/FLUX.2-klein-base-4B` | Base counterpart for adaptation | Apache 2.0; separate tuning/runtime validation needed | Investigate if garment-specific LoRA training is justified |
| `Tongyi-MAI/Z-Image-Turbo` | 6B text-to-image, eight steps | Apache 2.0; local Android conversion proof exists but huge | Optional handset generation R&D, not the default wardrobe pipeline |
| Z-Image-Edit | Official repository advertises planned editing variant | Model zoo still lists “to be released” | Do not promise a downloadable released edit model |
| `yisol/IDM-VTON` | Image-conditioned virtual try-on reference | Code/checkpoints CC BY-NC-SA 4.0; SDXL plus parsing/pose dependencies | Research baseline only; not cleared commercial default |

[FLUX.2 klein publisher card](https://huggingface.co/black-forest-labs/FLUX.2-klein-4B), [base card](https://huggingface.co/black-forest-labs/FLUX.2-klein-base-4B), [Z-Image original repository](https://github.com/Tongyi-MAI/Z-Image), [IDM-VTON original repository](https://github.com/yisol/IDM-VTON).

### What quantized Android image generation actually means

The LiteRT-community Z-Image conversion reports a real 256px output on Pixel 8a (8GB), INT8 chunked graphs. It lists ~3.5GB text encoder, six ~866MB DiT chunks plus other graphs; sequential residency bounds graph loading, but total download is still multi-GB. The card reports INT4 severe degradation and INT8 fidelity to its FP32 reference. It is a community conversion claim, not Tongyi's production Android support.

Its classic GPU benchmark has a representative five-layer chunk at 660ms, with six chunks per pass; loading/compilation, refiners, text encoding and decoder add cost. No useful interactive end-to-end high-resolution editing latency was verified. Quantization fidelity to base output does not establish garment fidelity. [Conversion, graphs and measurement methodology](https://huggingface.co/litert-community/Z-Image-Turbo-LiteRT).

For FLUX4B, 4-bit transformer weight arithmetic is ~2GB, 8-bit ~4GB; text encoder/VAE, activations, image conditioning and workspace add overhead. Do not treat this arithmetic as an Android memory measurement. No verified official handset editing benchmark was found.

**Recommended architecture:** local indexing, similarity, masks and outfit collage; explicit per-action optional API or user-operated server for reconstruction/try-on. Experimental downloaded generation belongs behind device eligibility and measured thermal/RAM checks. Never block the image viewer on generation. Originals and crops should not leave the phone without a deliberate generation action.

### LoRA is task adaptation—not a quantization repair switch

A garment-extraction LoRA could learn a catalog photographic style or improve a demonstrated reconstruction task, given rights-cleared paired training data and evaluation. It cannot recover unobserved logos, restore precision universally lost by quantization, or make an unsupported mobile operator run. First compare BF16/FP16, INT8 and INT4 using identical seeds/inputs; choose a stable quantization and calibration scheme. Then evaluate whether a separate task-trained adapter improves results. Verify adapter support, merge order and quantize-after-merge versus runtime adapter quality.

## Benchmarks required before committing

Use 4/6GB low-memory phone, 8GB mainstream phone and modern flagship; include first load, hot repeated query, thermal sustained run and background app switching. Report peak RSS/PSS **and accelerator allocations**, download/storage, battery cost per 1,000 indexed photos, cancellation latency, ANRs and dropped frames during indexing. Measure end-to-end decode + inference + database commit rather than neural invocation alone.

Use an authorized evaluation set containing screenshots, receipts, Indian multilingual text, bursts, night photos, group photos, children aging, similar outfits, detailed prints, occluded clothes and non-Western attire. Measure face false merges separately from recall; garment wrong-owner errors separately from mask IoU; search text→image relevance; exact garment consistency and logo preservation independently of aesthetic preference. All deletion/cleanup decisions remain reviewable; semantic models must never silently delete originals.

## Follow-up model inventory after feature discovery

Likely additions: on-device ML Kit OCR for literal screenshot/receipt search; hash/perceptual-image comparison for duplicates; image-quality metrics for blur/exposure; optional matting and pose; optional face embeddings. [Official Android OCR integration](https://developers.google.com/ml-kit/vision/text-recognition/v2/android). Avoid loading a vision-language generator just to produce features deterministic metadata or compact models can supply. Every additional model needs a measured product benefit and a separate license/artifact review.

### Follow-up: inverse try-on discovered during feature research

**TEMU-VTOFF** is more directly aligned to ghost wardrobe extraction than ordinary try-on. The ICLR 2026 paper introduces a dual-DiT method conditioned on images, text and garment masks to produce standardized garment product images from worn clothes. Original arXiv submission 27 May 2025; revision 21 February 2026. [Original paper](https://arxiv.org/abs/2505.21062), [authors' repository](https://github.com/davidelobba/TEMU-VTOFF).

The author's checkpoint `davidelobba/TEMU-VTOFF` is labeled **CC BY-NC 4.0**, based on Stable Diffusion 3 Medium, with an 8.09GB repository containing `transformer` and `transformer_vton`. HF's 2B label must not be mistaken for the total pipeline footprint: two networks plus text encoders and VAE matter. No Android inference or quantization measurement was verified. [Author model card](https://huggingface.co/davidelobba/TEMU-VTOFF), [artifact inventory](https://huggingface.co/davidelobba/TEMU-VTOFF/tree/main).

Recommendation: use it as a rights-permitted research benchmark for garment fidelity and as inspiration for a commercially licensed/rights-cleared extraction pipeline. It is not a cleared proprietary deployment package or a proven small mobile model. Compare it against FLUX2klein multi-reference edits on the same occlusion/print/cut evaluation set; publish failures alongside successes.
