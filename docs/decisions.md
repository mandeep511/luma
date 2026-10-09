# Decision log

Short ADR-style record of choices that had real alternatives. `spec.md` describes what Luma is; this file records why. Dates are 2026.

## D1. Native Kotlin + Jetpack Compose (7-9 Oct)

- **Decision:** native Android. Compose shell, Room/SQLite catalog, Paging, bounded cancellable image pipeline, MediaStore/SAF adapters, LiteRT for on-device models. The grid renderer sits behind an interface.
- **Alternatives:** React Native / Expo; Flutter; Views-only.
- **Why:** React Native/Expo rejected because every critical path is native anyway: media pipeline, region decoding, GPU edit, MediaStore, LiteRT inference, scheduling. It would add a second language and a bridge with no benefit for an Android-first app. Compose vs RecyclerView/custom-View grid is decided by benchmark, hence the renderer interface. iOS later via Kotlin Multiplatform for shared logic only (future direction, not scoped).

## D2. Pearl light theme, plus dark theme (7-9 Oct)

- **Decision:** warm light pearl/ivory, dark taupe, pale sand selection, bronze accent, editorial serif titles. The app ships light and dark; the dark theme is being designed.
- **Alternatives:** the first exploration used a warm charcoal identity (dark, thin sans). A light "pearl" candidate was initially rejected for duplicated top/bottom navigation and an oversized favourite tile, then revisited once the layout problems were fixed.
- **Why:** light pearl carried the photographs best in the refined screens. Seven generated concepts (three All variants, two refinements, two Wardrobe variants) were compared on density, date-control clarity, navigation and small-text readability. Dense three-column All and a two-column Wardrobe item grid won; hero banners, mosaics and fixed builders lost.

## D3. Navigation: All / Folders / Explore + AI Search circle (8 Oct)

- **Decision:** three permanent destinations in a compact floating dock, with a separate circular AI Search action. No search bar on root screens; Wardrobe, People, Documents live inside Explore.
- **Alternatives:** search at the top of every root screen; four tabs (All / Folders / Search / Spaces); a "Discover"/"Spaces" label; an AI tab or chat assistant.
- **Why:** fewer permanent controls, more photo area, no duplicated search. Search stays one tap away from every root. Explore is the single name for task spaces.

## D4. Crop parity (8 Oct)

- **Decision:** crop visibly keeps Freeform, Original, 1:1, 4:3, More, orientation swap, straighten/reset and Suggest frame.
- **Alternatives:** a trimmed rough layout that dropped Free and Suggest frame and swapped 4:3 for 4:5.
- **Why:** a parity audit of the 21-screen set (see `screen-specs/pearl-parity-audit.md`) found controls had disappeared silently; representation may change, features may not.

## D5. Embeddings: EmbeddingGemma 2 (6-7 Oct)

- **Decision:** `google/embeddinggemma-2` (440M LiteRT text+vision package evaluated first), 256D vectors initially, compare 512D.
- **Alternatives:** hosted Gemini Embedding; text-only EmbeddingGemma 300M.
- **Why:** on-device, multimodal, modular. The alternatives are hosted or text-only. Video search samples frames; audio needs a separate pack and transcript model. Details in `research/model-research.md`.

## D6. Segmentation joins the AI stack (9 Oct)

- **Decision:** a SAM-family promptable segmentation model sits beside YOLO and EmbeddingGemma 2 for tap-to-select masks, garment cutouts and redaction regions. Variant: `research/segmentation.md`.
- **Alternatives:** YOLO-seg masks only; background matting.
- **Why:** COCO YOLO has no clothing taxonomy and matting cannot separate layered clothes.

## D7. Generation is optional and unproven on-device (7 Oct)

- **Decision:** the exact cutout collage is the saved outfit. Generated previews are optional, labelled derivatives; remote use is explicit.
- **Alternatives:** local Z-Image-Turbo (multi-GB, no validated wardrobe editing), FLUX.2-klein-4B (about 13 GB GPU), TEMU-VTOFF (noncommercial).
- **Why:** none is phone-ready or cleared for distribution; the wardrobe must be useful with generation off.

## D8. Open source, personal non-commercial use (9 Oct)

- **Decision:** open-source, non-commercial project. Code is AGPL-3.0; model weights are downloaded separately and keep their own terms, including non-commercial ones.
- **Alternatives:** Apache-2.0 with permissive-only models (RF-DETR, SFace, MobileSAM).
- **Why:** frees model choice to quality and speed: Ultralytics YOLO26 (AGPL), InsightFace/ArcFace-class face embedders, EdgeSAM, RMBG-2.0 become usable. Each model's licence is still recorded in `ml/README.md`.

## D9. Precedence when sources disagree (9 Oct)

- **Decision:** spec text > `design/mocks/` > `design/system/` boards. Mocks are the current design; older layout descriptions were dropped rather than kept.
