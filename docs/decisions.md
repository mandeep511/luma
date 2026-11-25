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

## D21. Background indexing is quiet; only an explicit "Finish now" is a foreground service (9 Oct)

- **Decision:** background indexing runs through WorkManager in its allowed windows (charging, or battery at or above the user threshold once the first index is done, device idle) and does not start a foreground service. Only when the user taps "Finish now" (or starts an equivalent explicit long run) does it run as a `mediaProcessing` foreground service with the progress notification specified in `design/notifications.md` §5.1. Design: `architecture/ml-runtime.md` §4.4, §15 D2.
- **Amended 11 November 2026 (user direction):** "quiet" still means no sound, no heads-up and no interruption, but leaving the app must not make analysis look stalled. While a WorkManager window is actually running, Gallery posts a low-importance, determinate `understanding` progress notification when the app is not visible, and removes it when the app returns or the work pauses. This is a normal ongoing notification, not an FGS: a background worker cannot promote itself to an FGS on Android 12+ without expedited quota, and the work already runs under WorkManager. The only FGS remains Finish now. Notification permission is asked in context (enabling Understand my photos, or starting Finish now), never at first launch; declining still lets work run, with progress confined to the app.
- **Alternatives:** an always-on foreground service with a quiet notification (the original wording of ml-runtime D2); no foreground path at all; no background notification.
- **Why:** a permanent notification for work the user did not ask to watch is noise, and it contradicts "never a silent permanent scanner" and the calm brief. Visible progress is available exactly when the user asks for it — which includes leaving the app while analysis is running. The earlier D2 text and the notifications and first-run specs disagreed; all now follow this entry.

## D22. The first full index waits for a charger; top-ups may use battery (9 Oct)

- **Decision:** the first full index runs only while charging. After it completes, top-up and incremental indexing may also run on battery at or above the user threshold (default 50%, battery saver off, thermal at most moderate). The first-run copy, the Photo understanding setting and the Finish now notification say so.
- **Alternatives:** index on battery from the first run above 50%; charging only forever.
- **Why:** on a library of tens of thousands of photos the first pass would take a fresh install from full to the threshold on day one. After it, work per new photo is tiny, so battery top-ups are cheap and keep search current without a charger.

## D23. The monthly spending cap offer pre-selects $5.00 (9 Oct)

- **Decision:** the first-use offer of a monthly cap for online generation pre-selects $5.00, so accepting is one tap. The person can pick another amount or decline, and it is never silently on. Design: `architecture/generation-providers.md` §4.4, DG8; `design/settings.md` §2.4.
- **Alternatives:** a blank offer; no offer (no limit by default).
- **Why:** a blank offer invites skipping, and a sensible default protects spend without taking choice away. Refines D19.

## D24. Generation uploads cutouts and the chosen reference only (9 Oct)

- **Decision:** generation uploads garment cutouts, plus the user's chosen reference photo only when it is included in that request. Original library photos are never uploaded. `architecture/generation-providers.md` §4.1 and DG4 now state this; D11 is superseded by D20.
- **Alternatives:** leave DG4 and the §4.1 mock saying "cutouts and the original photo".
- **Why:** the docs contradicted D20. One current statement of the upload set removes the privacy ambiguity.

## D25. Limited photo access shows one witty, dismissible invitation card (9 Oct)

- **Decision:** when the user grants only "Select photos" (Android 14+), All shows the subtitle "48 photos you chose · Show more" and, after the last selected photo, a single card that invites them to allow all photos: **That's the whole guest list** / Gallery can see the 48 photos you invited. Allow all photos and the rest can join too. One primary action (Allow all photos, which re-requests permission or opens Android settings) and a quiet Not now. Not now swaps the card for the plain end-of-selection note, and the card does not return for 30 days, only at the end of the grid, at most 3 times. No status line above the grid. Spec: `design/first-run.md` §7 and `design/empty-edge-states.md` `access_limited`; prototypes `design/explorations/first-run` and `design/explorations/states`.
- **Alternatives:** a status line above the grid (the earlier `access_limited` design); a dismissible card at the top of the grid; a one-time dialog; a persistent banner; alternate copy lines kept in first-run.md §7 for a copy test.
- **Why:** the founder asked for a witty, polite card that asks for full access. Placing it where the person runs out of photos asks at the moment of need, adds no chrome above the photos, and cannot nag, because it exists only when scrolled to and it retires. The voice follows Plate/Ink (a smile, never guilt, and the honest fact that Gallery sees only what was invited).

## D26. Motion is "the lens": critically damped springs and de-clicked detents (9 Oct)

- **Decision:** Gallery's motion language is the lens. Every spring is critically damped (no bounce), direct manipulation is 1:1 and never smoothed, snap points are de-clicked detents that bend content gain while the finger stays put, and arrivals come into focus. Details and tokens: `design/motion.md`.
- **Alternatives:** the light table (magnets and lift shadows), surface tension (cling and release on an underdamped spring).
- **Why:** both alternatives measured worse in the prototype: the magnet moved the thumb 32px away from the finger, the release popped 13px, and lift depends on shadows that do not exist in the dark theme. The lens costs nothing at runtime and reuses the image pipeline's progressive loading.

## D27. Phone grid densities are 3 / 4 / 5 / 7, default 3 (9 Oct)

- **Decision:** pinch steps through 3, 4, 5 and 7 columns on phones; 2 is available only in the View sheet. The spec's default stays 3 equal square columns.
- **Alternatives:** 2 / 3 / 4 / 6 (`design-system.md`, `adaptive-layouts.md` §4.1).
- **Why:** the motion design interpolates every visible tile between neighbouring layouts, and 7 gives the dense overview the date lens needs. `design-system.md` and `adaptive-layouts.md` still list 2 / 3 / 4 / 6 and should be aligned by their owners.

## D28. Settings is six rooms plus About, with a status sentence on top (9 Oct)

- **Decision:** Appearance, Library, Editing & sharing, AI & search, Wardrobe, Privacy & data, then About. The root reads as a short status report with live summaries, search finds any setting, and deep links open the exact row. Diagnostics hides behind seven taps on Version (Labs). `design/settings.md` §1.
- **Alternatives:** a long grouped list; a search-first flat page; context-only entry points.
- **Why:** the only layout that is obvious to a newcomer, auditable for privacy and spend, and still calm.

## D29. Empty and edge states use the Plate voice (9 Oct)

- **Decision:** a state uses the surface's own geometry (hairline frames in the real grid cells) and the person's ghosted photos, with copy low and left-aligned; Ink (type only) is the fallback. Each state takes the lightest surface that can carry its action (status line, tile state, panel, snackbar, sheet). `design/empty-edge-states.md`.
- **Alternatives:** Ink everywhere; Line (a bronze drawing above centred copy).
- **Why:** no layout jump from empty to full, honesty on the items (an ejected card dims its own photos), and nothing that reads as a generic empty-state kit.

## D30. Viewer details tell the photo's story; notifications are opt-in and quiet (9 Oct)

- **Decision:** swiping up opens a sheet that starts with a fact-built sentence and labels every fact with its source; AI info shows positive provenance with tiers and never a verdict (`design/viewer-details.md`). Notifications use eight silent channels, are never requested at first launch, and the permission is asked once in context (`design/notifications.md`).
- **Alternatives:** a key/value ledger; labels drawn over the photo; asking for notification permission at install.
- **Why:** the brief asks the app to tell the photo's story, not dump EXIF; absence of a signal proves nothing, so no "Not AI" claim; a quiet app earns the permission later.

## D31. You is pinned first; AI folder scope is a reversible preference, not a delete (25 Nov)

- **Decision:** the person marked "This is me" is ordered first in People, kept even at zero photos, and labelled "You" when unnamed. Every folder starts included in on-device AI indexing; a switch in People > Indexed folders removes a folder's photos from Search/People/AI and stops new analysis while keeping every vector, face, name and correction. Turning it back on restores results without re-embedding. Library, Folders and the viewer still show the photos.
- **Alternatives:** a full-width "You" hero card (duplicates the first cell and competes with photos); camera-folder-only default (silently drops existing People/Search coverage on upgrade); deleting vectors on opt-out (slow and lossy re-add); a Settings-only scope list with no counts (the user cannot see what a switch hides).
- **Why:** identity deserves one obvious place, and an AI privacy choice must be cheap to reverse. A folder preference is one small row, while the derived evidence stays durable, so the default can be inclusive without trapping the user. Contract: [design/index-scope.md](design/index-scope.md).
