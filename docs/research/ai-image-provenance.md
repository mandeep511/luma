# AI-image provenance: detection signals and Gallery design

Status: research, 9 October 2026. Nothing here is built. Facts are tagged **[V]** verified in a source fetched this session, **[S]** reported by secondary or press sources only (primary page blocked or unavailable), **[K]** background knowledge not re-checked today, **[?]** unverified or conflicting. Re-check **[S]/[K]/[?]** rows before code depends on them. Read with `../architecture/ml-runtime.md` (scheduler, DAG, ledger), `../architecture/generation-providers.md` (Gallery's own generated images) and `../spec.md` (viewer Details).

## 1. Summary

- **No single signal answers "is this AI-generated?".** Every reliable signal only proves *positive* provenance from a cooperating generator. Absence proves nothing. Gallery shows evidence and its strength, never a verdict on "real".
- **On-device today:** C2PA manifest read and signature validation (c2pa-android), IPTC/XMP `DigitalSourceType` and EXIF/XMP generator tags (own parser), and an optional open classifier (weak, not recommended as a label).
- **Needs a remote service or is closed:** SynthID. Google opened the SynthID Detector web portal to everyone on 7 Oct 2026, but it is upload-only, quota-limited, with no public API. The Google Cloud detection API is a trusted-partner preview. There is no offline SynthID detector.
- **OpenAI** now embeds C2PA *and* a SynthID watermark in ChatGPT, Codex and API images (announced May 2026), so one detector covers Google, OpenAI, NVIDIA and Kakao, but only Google holds it.
- **Open watermark decoders exist** (Adobe TrustMark MIT, Meta Video Seal/PixelSeal MIT) but detect only images marked with *that exact system*. No major image generator is confirmed to use them for AI labeling, so they add little to a gallery today.
- **C2PA survives only when the file is untouched.** Social apps, screenshots and most re-encodes strip it. SynthID is designed to survive those, which is why the two are complementary, and why Gallery can only see SynthID through the user.

## 2. Invisible watermarks

| System | Who uses it for AI images | Public detector? | Open weights/code, license | Mobile-feasible for Gallery | Source |
|---|---|---|---|---|---|
| **Google SynthID (image)** | Google (Gemini/Imagen/Nano Banana, Photos Magic Editor edits [S]); since May 2026 also OpenAI, NVIDIA, Kakao; Apple announced as upcoming [S] | **Web only:** synthid.com, opened to all 7 Oct 2026, English, images/video/audio, daily quota enforced via 24 h upload signature, ToS forbids scraping and quota evasion, binary "watermark detected / not detected", uploaded media deleted after result. **Gemini app** can also check an uploaded image for Google SynthID. **No public API.** | **No.** Detector and keys are held by Google DeepMind and are not an open standard. SynthID-Text was open-sourced (text only, irrelevant here) [K] | **No** on-device. Remote only, and only through Google's own UI | [Unite.ai on 7 Oct launch](https://www.unite.ai/google-opens-synthid-detector-globally-with-partner-ai-content-checks/) [S], [Google: Gemini app verification](https://blog.google/innovation-and-ai/products/ai-image-verification-gemini-app/) [V], [C2PA Viewer: adopters, detector not open](https://c2paviewer.com/articles/openai-google-c2pa-synthid-2026) [S] |
| **Google Cloud Content Detection API** | Business customers | **Preview, trusted partners only** (Shutterstock, Snap, Canva and others); REST, JPEG/PNG/WebP; early-access request form; described as ML analysis of pixel artifacts, i.e. possibly a classifier, not only a SynthID reader. Status after May 2026 unconfirmed | No | Remote; a hobby app is unlikely to qualify. Apply only if the user wants, treat as optional future | [InfoQ](https://www.infoq.com/news/2026/05/google-synthid-content-detection/) [V] |
| **OpenAI** | ChatGPT, Codex, API images: **C2PA + SynthID** since May 2026 (before that, C2PA only [K]) | **Verify** research-preview website (upload; looks for OpenAI SynthID or trusted OpenAI C2PA manifest). No API reported | Closed | No. Same constraint as SynthID | [PetaPixel](https://petapixel.com/2026/05/20/openai-gets-serious-about-detecting-fake-images/) [V as reporting]; OpenAI primary page `openai.com/research/verify/` returned 403, so [S] |
| **Adobe TrustMark** | Adobe "durable Content Credentials" soft binding; not an AI-generation label per se | Yes, you run it yourself | **MIT.** Python (PyTorch), Rust and JS decoders (ONNX). Variants (Q/P) are not interchangeable | **Feasible** (ONNX decode, small model) but finds only TrustMark-marked images; low yield | [CAI TrustMark docs](https://opensource.contentauthenticity.org/docs/trustmark-intro), [Rust](https://opensource.contentauthenticity.org/docs/trustmark/rust), [JS](https://opensource.contentauthenticity.org/docs/trustmark/js/) [V via search]; `github.com/adobe/trustmark` README fetch failed (503) |
| **Meta Video Seal / PixelSeal / ChunkySeal / AudioSeal / Watermark Anything** | Research releases. Meta's production image mark for its own models is reported as proprietary ("Content Seal") [?] | Detection needs no key in the repo example, but decodes only content embedded by the same open model | Repo states **MIT** for model and code; PixelSeal (Dec 2025) covers images and video; ChunkySeal 1024-bit capacity. TorchScript only, no ONNX/LiteRT export documented, no size given | Possible after conversion work; low yield, since nothing mainstream is known to embed these | [facebookresearch/videoseal](https://github.com/facebookresearch/videoseal) [V], [Pixel Seal](https://ai.meta.com/research/publications/pixel-seal-adversarial-only-training-for-invisible-image-and-video-watermarking/) [S] |
| **Stable Signature (Meta)** | Research; decoder is tied to a fine-tuned generator | Per-model | Research code [K] | No | [K] |
| **Microsoft, Digimarc, Steg.AI, IMATAG** | Microsoft attaches C2PA in Designer/Azure OpenAI [K]; others are commercial watermark vendors | Vendor APIs / paid SDKs | Closed | No, and not integrable for a hobby app | [K] |
| **Midjourney, Stability, Black Forest Labs, ByteDance** | No credible primary source found for invisible watermarks. Hosted Stability API reportedly adds C2PA; local SD/Flux installs add none [?] | n/a | n/a | n/a | [Search results were SEO blogs; no primary source] |

**Terms for a third-party app.** Automating synthid.com or Verify (headless upload, scraping, multiple accounts) violates the quota and anti-scraping terms and uploads the user's private photos to a third party. Gallery must not do it. The acceptable pattern is **user-initiated hand-off**: share/Open-with the image to the Gemini app, or open synthid.com in a browser, with a clear "this uploads the photo to Google" notice, and let the user record the outcome as a manual, user-attested note.

## 3. Provenance metadata

| Signal | Who writes it | On-device read | Strength | Notes |
|---|---|---|---|---|
| **C2PA Content Credentials** (signed manifest, JUMBF in JPEG APP11, PNG caBX, HEIF/AVIF boxes, WebP, MP4) | OpenAI (since 2024 [K]; now conformant [S]), Google (Nano Banana Pro images in Gemini app, Vertex AI, Ads [V]), Adobe Firefly [K], Microsoft [K], **Pixel 10 Camera** (every photo, hardware-backed, C2PA Assurance Level 2, with on-device timestamps), **Samsung Galaxy S25** (AI-edited photos only: Generative Edit, Sketch to Image, Portrait Studio and similar) | **c2pa-android** (Kotlin/JNI over c2pa-rs): Apache-2.0 or MIT, minSdk 28, JitPack `com.github.contentauth:c2pa-android:1.0.0`, `C2PA.readFile(path)` or `Reader.fromStream(mime, stream).json()`. Trust-list and offline-validation config is **not documented in the README**, so confirm in the API reference and c2pa-rs `Settings` (trust anchors, OCSP, timestamp). README mentions building against unreleased c2pa-rs, so treat as young | **Highest** when signature validates and signer is on a trust list. A valid but untrusted signer is "signed, signer unknown" | Metadata is lost on re-encode/screenshot/social upload. Midjourney C2PA support is [?] |
| **IPTC `Iptc4xmpExt:DigitalSourceType`** (XMP) | Many tools incl. Google Photos AI edits [S], reportedly Midjourney [?] | Own XMP packet parser (cheap) | Unsigned, trivially forged or stripped. Evidence, not proof | Values (vocabulary `http://cv.iptc.org/newscodes/digitalsourcetype/`): `trainedAlgorithmicMedia` (fully AI), `compositeWithTrainedAlgorithmicMedia` (partly AI), `algorithmicMedia`, `digitalCapture`, `computationalCapture` (phone computational photo, **not** AI-generated). URIs [K]; the IPTC guide fetch truncated before them, verify against `cv.iptc.org` |
| **XMP / EXIF / PNG text chunks** | Local tools: A1111/ComfyUI/InvokeAI write `parameters`, `prompt`/`workflow` PNG text chunks; EXIF `Software`, `ImageDescription`, `UserComment`; XMP `CreatorTool` | Own parser | Weak-to-medium: a `parameters` chunk with sampler/seed strongly implies local SD generation but is user-removable | Cheap and high yield for hobbyist libraries |
| **Android platform** | Pixel/Samsung camera apps and Google Photos write credentials | No Android 16 platform C2PA API found. Google's own guidance is a sample app (`c2pa-android-example`), not an OS API | n/a | Google Photos shows credential info for Pixel 10 captures and AI edits; exact UI strings unverified, test on a Pixel 10 |

Sources: [CAI c2pa-android](https://opensource.contentauthenticity.org/docs/c2pa-android), [contentauth/c2pa-android README](https://github.com/contentauth/c2pa-android) [V], [Google Pixel/Android C2PA blog](https://blog.google/security/pixel-android-trusted-images-c2pa-content-credentials/) [S], [Android Authority on Galaxy S25](https://www.androidauthority.com/galaxy-s25-content-credentials-3523256) [S], [IPTC photo metadata guide](https://www.iptc.org/std/photometadata/documentation/userguide/) [V partial].

## 4. Classifier / heuristic detection

| Item | Finding |
|---|---|
| Generalization | Detectors trained on some generators fail on others. A zero-shot study of 16 methods (23 pretrained variants, 12 datasets, 2.6 M images, 291 generators, fixed 0.5 threshold) found about a 37-point gap between best and worst; the best, **Community-Forensics**, averages about 75% accuracy; SAFE ranges from about 3% to 99.8% by dataset; frequency-domain and CNNSpot baselines average about 37.5%. Commercial generators (Flux Dev, Firefly v4, Midjourney v7) were hardest at roughly 18-30% accuracy. [arXiv 2602.07814](https://arxiv.org/html/2602.07814v1) [V] |
| Robustness | The paper does not test compression or resizing. NTIRE 2026 shows top teams above 0.97 robust ROC-AUC, but one entry drops from 0.995 clean to 0.83 under transforms. [NTIRE 2026](https://openaccess.thecvf.com/content/CVPR2026W/NTIRE/papers/Gushchin_NTIRE_2026_Challenge_on_Robust_AI-Generated_Image_Detection_in_the_CVPRW_2026_paper.pdf), [CVPR 2026 prototypes](https://openaccess.thecvf.com/content/CVPR2026/papers/Qin_Scaling_Up_AI-Generated_Image_Detection_with_Generator-Aware_Prototypes_CVPR_2026_paper.pdf) [V via search] |
| False positives | No source reports per-class error on real phone photos. Heavily processed real photos (HDR, beauty filters, screenshots, upscaled scans) are the expected false-positive population [K]. Unknown, so assume non-trivial |
| Size/mobile | Most detectors are CLIP-ViT-class (tens to hundreds of MB) or small CNNs; sizes not reported in the studies. Convertible to LiteRT, but would need a measured benchmark in the ml-runtime slot system. No weights were downloaded or tested here |
| **Recommendation** | **Do not ship in v1.** If added later: slot `detector.aigen`, **opt-in, off by default**, C4 only, run on the original-resolution decode (not the thumbnail, since resampling destroys the traces they rely on), shown only as "No credentials found; some visual patterns resemble AI images" in Details at the lowest tier, **never** a badge on the grid, **never** a filter default, and calibrated on the user's own library so the false-positive rate is measured before enabling. A negative classifier result writes nothing user-visible |

## 5. What survives

| Operation | C2PA manifest | IPTC/XMP/EXIF tags | SynthID (pixel watermark) | Classifier |
|---|---|---|---|---|
| Copy/move/rename | Yes | Yes | Yes | Yes |
| Lossless transfer (SAF, cable, Drive file) | Yes | Yes | Yes | Yes |
| Re-save by Gallery editor/export | **Lost** (hard binding breaks; Gallery does not re-sign) | Lost unless copied | Mostly yes | Degrades |
| Resize / crop / recompress | Lost | Usually lost | Designed to survive; vendor benchmark 99.72% TPR at 0.1% FPR across transformations [S]; 300 recompress/resize iterations still detected in one test [S] | Degrades |
| Screenshot | Lost (no manifest in a screenshot) | Lost | Designed to survive [S] | Degrades |
| Instagram/WhatsApp/X upload and re-download | Stripped by 7 of 8 platforms in a Washington Post test [S]; WhatsApp business flow kept it [?] | Stripped | Expected to survive, but no controlled platform test found [?] | Degrades |
| Re-run through another AI model | Lost | Lost | Lost | Unreliable |

Implication: a screenshot or social-media copy of a Gemini or ChatGPT image has **no readable signal on device**. Only the SynthID portal can flag it, via user hand-off.

## 6. Design for Gallery

### 6.1 Signal precedence and states

Gallery's own generated images are known first-hand from the database (§6.5) and never go through detection. For everything else, precedence (highest wins; lower signals never override a higher one, they only add detail):

1. Signed **C2PA**, validated, with `digitalSourceType` in the actions or assertions
2. **Invisible watermark** result (today only user-attested SynthID; later a decoder if a generator adopts an open one)
3. **Metadata tags**: IPTC DigitalSourceType, generator PNG text chunks, EXIF/XMP software strings
4. **Classifier** (if ever enabled)

| State (stored enum) | Trigger | Grid cue | Details panel wording (calm, evidence-first) |
|---|---|---|---|
| `AI_LUMA` | Database record: Gallery generated this image (§6.5) | Same glyph as `AI_VERIFIED` | "Generated in Gallery with {provider} · {model} on {date}. Recorded by Gallery, not stored in the file." |
| `AI_VERIFIED` | Valid C2PA, source type `trainedAlgorithmicMedia` | Small quiet glyph, on grid optional per setting | "Made with AI. Content Credentials from {issuer}, signature valid. Tool: {generator}. Signed {date}." |
| `AI_EDITED` | Valid C2PA with AI edit action, or `compositeWithTrainedAlgorithmicMedia` | Same glyph, edited variant | "Edited with AI. {tool} changed parts of this photo. See edit history." |
| `AI_WATERMARK_USER` | User recorded a SynthID/Verify positive | Glyph | "SynthID watermark detected (you checked this on {date} using {Google/OpenAI}). Gallery cannot verify this itself." |
| `AI_TAGGED` | Unsigned IPTC/XMP/EXIF/PNG-chunk claims AI | Glyph, lighter | "Labelled as AI-generated by the file's metadata ({field}: {value}). Metadata is not signed and can be edited." |
| `CAMERA_CREDENTIALED` | Valid C2PA from a camera claim (Pixel 10, Leica etc.), no AI action | None on grid | "Captured by {device}. Content Credentials valid. No AI edits recorded." |
| `LIKELY_AI_CLASSIFIER` (optional) | Classifier above calibrated threshold, nothing above | None on grid | "No credentials found. Visual patterns resemble AI-generated images. This is an estimate and can be wrong." |
| `SIGNED_UNTRUSTED` | Manifest parses, signer not on trust list or validation failed | Glyph, outline style | "Has Content Credentials, but the signer could not be verified." (Validation failures say what failed.) |
| `NO_SIGNALS` (default) | Nothing found | None | "No provenance information found. This does not mean the image is real or unedited." Never "Not AI". |

Rules: one line of summary plus "Show evidence" disclosure listing each signal, its source, validity, confidence tier (Verified / Tagged / Estimated) and a checked-at date with detector version. No percentages for anything except the classifier, and even there prefer words. Never red, never warnings; use the neutral tokens from `../design-tokens.md` provenance tags. Details is the home (viewer info sheet); the grid glyph is a setting, default off except `AI_LUMA`, `AI_VERIFIED` and `AI_EDITED`.

"Check with Google/OpenAI" action in Details (for `NO_SIGNALS` and `AI_TAGGED`): sheet explains the photo will be uploaded to that service, then hands off through the share intent or browser. The user may then tap "Mark as checked: watermark found / not found". Not-found is stored but shown as "You checked on {date}: no SynthID watermark found" and does not change the state.

### 6.2 Indexing job (fits `ml-runtime.md`)

- New DAG node `prov.meta` (not an ML model, so no residency cost, no model lane). Input: the file, not the decode. It sits beside `fp` because both only need file I/O.
- **Cheap pass for every image (C3 Bulk, plus C1 for viewer neighbours and C0 on opening Details):** walk the container structure only (JPEG marker segments up to SOS, PNG chunks before IDAT, ISO-BMFF boxes). Look for XMP, EXIF and a JUMBF/C2PA marker, and PNG text chunks. Do not assume the first 64 KB of the fingerprint read is enough, since manifests can be larger. Cost target: sub-millisecond to a few ms per file; **verify on device**.
- **Gate:** only if a C2PA marker is present run the full c2pa-android `Reader` (signature validation, CPU, tens of ms **[?], measure**), on a CPU-little lane in C3, with the result stored. Everything else completes from the cheap pass.
- **Opportunistic, C4:** classifier node (if enabled, decoding at original resolution, maintenance window only); re-validation when the trust list changes.
- `node_key = H(prov.meta, parser_version, c2pa_lib_version, trust_list_version, fp)`. A trust-list or library update invalidates only validity, not parsed claims (early-cutoff: unchanged output keeps downstream keys).
- Files without a head-readable manifest because the image is a downscaled thumbnail are never analysed from thumbnails. The node always reads the original via MediaStore/SAF. No network access in this job, ever. The remote hand-off exists only as an explicit user action.
- Provenance of **edited versions in Gallery**: Gallery writes no manifest on export, so it stores lineage in the DB (`origin_asset_fp`, inherited state "Based on an image with Content Credentials") so the original's evidence is not silently dropped.

### 6.3 Database (Room, new migration)

Table `ai_provenance`, one row per content fingerprint (survives moves; keyed like other ML results):

| Column | Type | Notes |
|---|---|---|
| `fp` | blob PK | content fingerprint from ml-runtime §3.3 |
| `state` | int enum | the states above |
| `evidence_mask` | int bitset | C2PA, IPTC, XMP, EXIF, PNG_TEXT, WM_USER, CLASSIFIER |
| `c2pa_status` | int | none, valid_trusted, valid_untrusted, invalid, unsupported |
| `source_type` | text | IPTC URI suffix, e.g. `trainedAlgorithmicMedia` |
| `generator` | text | e.g. "ChatGPT (OpenAI)", "Gemini (Google)", "Pixel Camera" |
| `issuer` | text | C2PA signer common name |
| `claim_time` | long | signed or timestamped time, if any |
| `manifest_json` | text/blob | trimmed manifest for the Details view (cap size, e.g. 64 KB) |
| `classifier_score` | real null | only if slot enabled |
| `user_check` | int + `user_check_at` + `user_check_service` | user-attested SynthID/Verify result |
| `parser_ver`, `trust_ver`, `checked_at` | | invalidation |
| `skip_reason` | text null | per ml-runtime ledger convention |

Indexes: `(state)` for the filter; a partial index on `state IN (AI_*)`. Add a `generated_render.provenance` link for Gallery's own images (they are `AI_LUMA` by construction).

### 6.4 Search and filter

- Filter chip **"AI-generated"** in Search/Explore filters with sub-options: Made with AI, Edited with AI, Has Content Credentials. It matches states `AI_VERIFIED, AI_EDITED, AI_WATERMARK_USER, AI_TAGGED`. `LIKELY_AI_CLASSIFIER` is excluded unless the user flips "Include estimates".
- Natural-language search ("AI images") maps to the same filter, not to embeddings, so results show their evidence tier.
- Empty state: "Only images that carry credentials or labels can be found. Screenshots and shared copies often lose them."

### 6.5 Gallery's own generated images

Gallery adds **no visible mark and no embedded metadata** to generated images: no C2PA manifest, and no IPTC or XMP written by Gallery (`generation-providers.md`, G7). The file Gallery saves, exports or shares contains exactly the bytes the provider returned.

1. **Database only.** Gallery records "generated by Gallery" (provider, model, settings, source items, time) in its own database (`generated_render`, linked from `ai_provenance`, state `AI_LUMA`). It appears through the in-app AI-info indicator and Details (§6.1), not in the file.
2. **Provider signals are left as returned.** If the provider embeds a signal Gallery does not control, such as SynthID in the pixels or a C2PA manifest in the returned bytes, Gallery neither adds to it nor strips it. Details can say the provider's signal is present when Gallery's reader finds it. Any lossy re-encode would damage a pixel watermark, so Gallery does not re-encode generated results.
3. **Consequence.** Once a generated image leaves Gallery, only the provider's own signals identify it. This is an accepted trade-off for a personal, non-commercial app; the in-app record is the only Gallery-specific provenance.
4. EU AI Act transparency obligations reportedly apply from August 2026 and do not mandate C2PA specifically [?]. Gallery is personal and non-commercial, so this is not a design driver.

### 6.6 Phasing

| Phase | Scope |
|---|---|
| P1 | `prov.meta` cheap pass (XMP/EXIF/PNG text/IPTC), `ai_provenance` table, Details row, filter, `AI_LUMA` state for own images from the database |
| P1.5 | c2pa-android read and validation with a bundled trust list (decide on offline trust refresh), states `AI_VERIFIED`, `AI_EDITED`, `CAMERA_CREDENTIALED`, `SIGNED_UNTRUSTED` |
| P2 | User hand-off to synthid.com / Gemini / Verify with attested result |
| Later, only if measured | Classifier slot, opt-in; TrustMark decoder if a real corpus shows hits; Google Cloud API only if access is granted and the user opts into remote checks |

## 7. Open items to verify before building

1. OpenAI Verify primary page and exact date SynthID went live in API images (page returned 403; relying on press).
2. synthid.com quota number and ToS wording for any app-assisted flow (article gave none).
3. c2pa-android: trust-list configuration API, offline validation behaviour, validation cost, APK size per ABI, stability of the 1.0.0 JitPack artifact.
4. Which generators besides OpenAI/Google really emit C2PA today (Midjourney, Flux, Stability, Microsoft): no primary source obtained.
5. Google Photos "AI info" UI text and what it reads: not confirmed; test on a Pixel 10.
6. Meta production watermark ("Content Seal") and whether any open decoder reads it.
7. IPTC vocabulary URIs and the XMP property name against `cv.iptc.org`.
8. Any classifier: measured false-positive rate on the user's own library before enabling.
