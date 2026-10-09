# Decision log

Short ADR-style record of choices that had real alternatives. `spec.md` describes what Gallery is; this file records why. Dates are 2026.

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

- **Decision:** open-source, non-commercial project. Model weights are downloaded separately and keep their own terms, including non-commercial ones. The code license is deferred (D15).
- **Alternatives:** permissive-only models (RF-DETR, SFace, MobileSAM) with an Apache-2.0 code license.
- **Why:** frees model choice to quality and speed: Ultralytics YOLO26 (AGPL), InsightFace/ArcFace-class face embedders, EdgeSAM, RMBG-2.0 become usable. Each model's licence is still recorded in `ml/README.md`.

## D9. Precedence when sources disagree (9 Oct)

- **Decision:** spec text > `design/mocks/` > `design/system/` boards. Mocks are the current design; older layout descriptions were dropped rather than kept.

## D10. One network module, no no-network flavour; features self-heal (9 Oct)

- **Decision:** all network code lives in `:core:generation-remote`, the only module that declares `INTERNET`. There is no separate no-network build flavour. Network-dependent features degrade gracefully at runtime and self-heal: each detects network or provider unavailability, shows a calm state, and retries or resumes when possible. Plain HTTP is allowed to localhost and LAN endpoints after a one-time confirmation per provider; public hosts use HTTPS. Details: `architecture/generation-providers.md` §2.7, §3.2.
- **Alternatives:** a `noNetwork` flavour omitting the module and permission; HTTPS-only.
- **Why:** one build to test and ship, and the permission is shared anyway by model downloads and the optional telemetry exporter. Self-hosters commonly run plain-HTTP servers on a LAN.

## D11. Generation uploads the original photo; disclose once, then a light indicator (9 Oct)

- **Decision:** generation needs the original photo (face/body reference) as well as the cutouts. A detailed disclosure (what is uploaded, to whom, why) is shown once per provider. Every later request shows only a small, tasteful indicator of what is being sent, expandable on tap. If the indicator would clutter the UI, a lighter mechanism (a status line in progress, details behind long-press) is used rather than adding chrome.
- **Alternatives:** cutouts only with the original as a per-request opt-in; a blocking disclosure sheet on every request.
- **Why:** cutouts alone cannot reproduce the wearer, so fidelity needs the original. Repeating a blocking sheet trains users to dismiss it and bloats the UI.

## D12. No embedded provenance on generated images (9 Oct)

- **Decision:** Gallery adds no visible mark and no embedded metadata to generated images: no C2PA manifest, no IPTC/XMP written by the app. "Generated by Gallery" is tracked only in the app database and shown through the in-app AI-info indicator and details. Provider-embedded signals in returned bytes (a provider's SynthID or C2PA) are left as returned: the app neither adds nor strips them. See `research/ai-image-provenance.md` §6.5.
- **Alternatives:** C2PA manifest plus IPTC/XMP on every save and export; a visible mark.
- **Why:** simpler, no signing key or trust-list problem, and no re-encode that could damage a provider watermark. Cost: once an image leaves the app, only the provider's own signals identify it.

## D13. Gemini native API from the start (9 Oct)

- **Decision:** the MVP supports Gemini's native API (up to 14 reference images) alongside OpenAI-compatible and OpenRouter. Provider setup uses a compact segmented toggle to choose the API format (OpenAI-compatible / OpenRouter / Gemini), with a schema note and link to the expected API shape.
- **Alternatives:** Gemini only through OpenRouter until a later phase.
- **Why:** best-documented multi-reference editing, which outfit previews depend on.

## D14. Telemetry levels, storage and retention (9 Oct)

- **Decision:** release default level is Full (local-only); custom compact segment files; 8 MiB cap with minute 7 d / hour 90 d / day 400 d / events 30 d; ProfilingManager captures only in debug or via an explicit button, in a separate 32 MB / 3-day area; FrameMetrics directly in release and JankStats debug only; a counting-only StrictMode listener in release at Full; the exporter is off unless configured, shares the one `INTERNET` permission, and uses HTTPS (plain HTTP to localhost/LAN after a one-time confirmation). Details: `architecture/telemetry.md` §15.
- **Alternatives:** Basic by default; SQLite storage; an export-only flavour; HTTPS-only exporter.
- **Why:** the Full level is cheap (about 0.5 MB RAM, a few MB disk) and gives field truth about regressions; the transport rule matches D10.

## D15. License deferred (9 Oct)

- **Decision:** no license for now; the `LICENSE` file is removed. License: not chosen yet (repo is private until v0.1, then public). Model weights keep their own terms. Ultralytics YOLO is AGPL-3.0, which is a consideration when a license is chosen.
- **Alternatives:** AGPL-3.0-only now.
- **Why:** the choice depends on which models ship, and nothing is published before v0.1.

## D16. Google Pixel 9 is the reference device (9 Oct)

- **Decision:** the primary test device is a Google Pixel 9 (Tensor G4, 12 GB). Qualcomm NPU figures do not apply to it; validate the LiteRT GPU delegate and Google's Tensor NPU path first, and treat a Snapdragon device as a second vendor.
- **Alternatives:** a Snapdragon flagship as the primary device.
- **Why:** it is the device in hand, and 12 GB makes it eligible for local generation experiments.

## D17. Product name Gallery; Luma is the internal codename (9 Oct)

- **Decision:** the user-facing product name is "Gallery". "Luma" remains only the internal codename: package and namespace prefix (`app.luma.*`), applicationId `app.luma.gallery`, and code identifiers.
- **Alternatives:** shipping under "Gallery".
- **Why:** a plain descriptive name for the product; renaming packages would be churn with no user benefit.

## D18. ML runs in a separate process from the start (9 Oct)

- **Decision:** the ML/AI runtime runs in a separate OS process (`:ml`) from the start, so model crashes and out-of-memory kills never take down the UI. A single-process mode stays available as a debug/fallback switch. Design: `architecture/ml-runtime.md` §12.
- **Alternatives:** ship single-process and decide from benchmark data later.
- **Why:** crash and memory isolation is the point of the boundary, and designing it in from the start is cheaper than retrofitting it. B11 still measures the cost.

## D19. Other generation provider defaults (9 Oct)

- **Decision:** OpenAI-compatible and OpenRouter ship with Gemini (D13); on provider failure the app asks, and on-device to remote always asks, unless the setting "Switch automatically" (off by default) is on; the offline queue sends on Wi-Fi only by default, with a status indicator that links to the setting; the app asks before a generation estimated above $0.25 and offers a monthly cap on first use, both user-changeable; API keys use Android Keystore + Tink.
- **Alternatives:** silent fallback; any-network queue; no spend prompts; raw Keystore AES-GCM.
- **Why:** data location and spend never change without the user knowing. Details: `architecture/generation-providers.md` §7.

## D20. An optional, private reference photo replaces upload of the source photo (9 Oct)

- **Decision:** generated outfits can show the user wearing the clothes, using an explicit reference (one to three private photos, full body required) that the user sets in Wardrobe setup, Settings > Wardrobe > Reference photo, or inline from the reference chip wherever it is used. Each generation includes or excludes it: included gives an "on you" preview, excluded gives a flat-lay (outfit) or ghost mannequin (item). The reference is stored encrypted in app-private `noBackupFilesDir`, excluded from backup, removable with Undo, and used by no other feature. This revises D11: the source photo a garment came from is no longer uploaded; the upload set is the garment cutouts plus the reference only when included. The disclosure-once-then-light-indicator pattern stays, and the first inclusion of the reference for a provider re-opens the disclosure once. A model that cannot take garments plus reference triggers a fallback ladder that ends in asking, never in silently dropping the reference. The outdated text in `design/mocks/19-generation-choice.png` (cutouts-only) is superseded by the corrected copy in spec screen 19; new contracts 22, 23 and the reference chip are in `docs/screen-specs/`.
- **Alternatives:** keep uploading the garment's source photo as the face/body reference (implicit, mixed quality, uploads photos the user did not choose for this); a single global "use my photo" setting with no per-request choice; storing the reference as a pointer to a library photo (breaks if the photo is moved or deleted, and would expose the original).
- **Why:** it makes the person image a deliberate choice instead of a side effect, improves fidelity with a photo picked for it, keeps the rest of the library off the wire, and keeps the exact collage and flat-lay useful for anyone who skips it. Cost: setup and a small private store to maintain; an on-you preview needs a multi-reference-capable model. Details: spec "Your reference", `architecture/generation-providers.md` §2.8, §3.4.
