# Decision log

Short ADR-style record of choices that had real alternatives. `spec.md` describes what Gallery is; this file records why. Dates are 2026.

## D40. Roots do not repeat their destination name (3 Dec 2026)

- **Decision:** All, Folders and Explore use a compact root bar: the one true line worth keeping (the real count, when there is one) and the root's actions. The display-size page title is removed; Explore shows its actions alone. Child tasks keep their serif task bar because it names a destination the dock does not.
- **Alternatives:** keep the serif title (three identical labels competing with the dock that already names them); promote the count to a display numeral (the default "big number, small label" treatment, and the library size is not the subject); remove the count too (loses the one fact the bar can honestly carry).
- **Why:** the dock is the destination control, already selected and labelled; repeating it in display type is decoration that costs about 30dp of photo area on every root visit. With the title gone the photos and the first date header are the loudest thing on the page, which is the product. The count stays quiet and tabular, so a library that is still reading or partly granted can say so without becoming a headline.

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

## D32. Recently left pages stay warm; tasks do not (25 Nov 2026)

- **Decision:** a bounded cache keeps up to **8** recently left *browsable* destinations warm for **60 seconds**: the three roots, a folder, a collection, Recently deleted, Sources, People, Person, the three Memories pages, the wardrobe/outfit/item/capsule pages, Documents and Things. The same cache never composes an offscreen page; it only keeps its ViewModel, paging window and saveable scroll/selection. Viewers, editors, search, pickers, Settings and Locked are never cached: they own a task, a draft or a security boundary.
- **Alternatives:** keep retaining only the three roots (every child reloads and repaints on Back); retain every entry indefinitely (memory and stale-state risk); keep children composed offscreen (invisible observers and decode work).
- **Why:** the owner's complaint was that pages "repaint every time"; a folder, person or memory is a place someone returns to within a session, while a viewer is a moment. The cache is LRU + TTL bounded, and a warm page's ViewModel stops its own catalog observation on screen dispose (see `FolderDetailViewModel.onScreenHidden`), so warmth is not background work.

## D33. The dock grows to 60dp and its press is the pill, not a ripple (25 Nov 2026)

- **Decision:** the horizontal dock and AI Search circle are **60dp**, tab targets **60dp**, active sand pill **48dp**. The press indication is drawn *behind* the icon and label at the pill's own height and the item's width, not as a full-target wash over the content. The rail keeps its 52dp items.
- **Alternatives:** keep 56/44 (reported small in the hand); a Material ripple (a borrowed visual, and it tints the label); a full-height wash on the tab (reads as a flash and bleeds between destinations).
- **Why:** the destination is a physical pill; pressing it should deepen that pill. The larger target is still a compact floating chrome, and the active pill has room to breathe.

## D34. The grid under the viewer owns the shared-element target (25 Nov 2026)

- **Decision:** `:core:designsystem` defines `PhotoGridTarget` and a `LazyPhotoGridTarget` over a `LazyGridState` keyed by media id. Every browsable photo surface registers its target in a per-navigation-entry holder: All keeps `AllFirstGrid`; folder/collection detail, a person's photos and search results use the generic target. `:app` captures the tapped tile's rect on the event path and passes the target of the entry **directly under the viewer**; a viewer over an entry with no target fades.
- **Alternatives:** keep the All-only target and fade on every other surface (the product looked inferior exactly where most photos are opened); a global "current grid" handle (can fly a folder viewer to the hidden All grid); a rect cached when the route was built (stale after rotation, density, scroll or selection chrome).
- **Why:** the flight is only honest when both ends are the same laid-out tile. A per-entry target keeps features independent, survives the page cache, and lets a settled page follow its photo behind the overlay. The same target answers `isAtRest`, `ensureVisible` and the one-hole `setHidden`, so the viewer's existing `ViewerFlight` contract is unchanged.

## D35. The catalog's one writer is never held for a catalog-wide scan (26 Nov 2026)

- **Decision:** a delivery's write transaction contains only the rows that delivery changes. Catalog-wide work (duplicate-person reconciliation, three-table snapshots) runs either in `withReadTransaction` or after the commit. `ingestLocked` reconciles duplicates after its transaction; the regroup snapshot reads in a read transaction.
- **Alternatives:** raise Room's writer-acquire timeout (turns a crash into a multi-second stall and hides the real hold); keep the scan inline and accept crashes (three tombstones in one evening); drop the scan (duplicate people stay).
- **Why:** Room's invalidation-tracker refresh is itself a writer; a transaction that scans every person, constraint, face and visible face starves it past the 10 s acquire timeout, and the throw lands in Room's coroutine rather than ours, so it kills the process. Short delivery transactions keep the writer free for the tracker and for the next delivery, and the throttled scan still runs at the same cadence.

## D36. The opening tile is hidden by the viewer's first drawn frame, and the hold is 64 ms (26 Nov 2026)

- **Decision:** `ViewerContent` records the id to hide at open but writes the hole only from `ViewerPhoto`'s first drawn frame; a page that never draws pixels hides its tile when the flight ends. `ViewerMotion.hasTile` is **snapshot state**, so `open()` invalidates the photo layer in the same frame it fills the tile snapshot. The hold at the tile caps at 64 ms instead of 180 ms.
- **Alternatives:** keep hiding at `open()` (the grid's draw-only hide can beat the viewer's first pixels by a frame, which is the blink the owner reported on cold photos); hide one frame later unconditionally (arbitrary); remove the hold entirely (a cold nail can land 165 ms in, and the flight would start on the soft thumbnail); make the hold longer until the decode lands (measured 165 ms of frozen tile, which reads as lag).
- **Why:** device logs on a cold 3072x4080 photo showed `open` and `hole` at the same millisecond, the first flight draw 27 ms later, and the nail 165 ms in. The fix makes the two layers overlap by one identical frame (no hole can be seen) and starts the motion at 64 ms, with the nail developing over the moving photo - Google Photos' shape. A warm nail (3-4 frames) still releases the hold early, so warm opens keep starting sharp.
- **Second cause, found on device 26 November:** even after the hole moved to `onDrawn`, the layer did not invalidate when `open()` ran, because `hasTile`/the tile buffer were plain fields. The first visible tile frame then waited for the spring's first tick (one hold length), while the grid had already hidden its tile: `open` 23.384 -> `hole` 23.409 -> first tile frame 23.466 (a ~57 ms hole). Making `hasTile` snapshot state makes the layer draw the tile 9 ms after `open`, and the hole follows 84 ms later (measured: `open` 00.805, first tile frame 00.814, `hole` 00.898).
- **Third cause, the full-screen frame:** the pager can report `settledPage`/`currentPage` as 0 for a frame after the viewer opens on page 24 (a window that grows under the viewer resets the page count). While a page is not "current" the photo box skips `applyPhoto`, so it draws with the identity transform at alpha 1 - full screen - then snaps to the tile when the pager catches up. The opened page (`openingPage`, resolved from the window) is now forced current for the whole `Opening` phase. Device log before/after, page 1: `openingPage=1 settled=0 current=0 isCurrent=true` now, where the old code had `isCurrent=false`.

## D37. Every root owns a dock; one active root drives its springs (26 Nov 2026)

- **Decision:** each root scaffold composes its own `LumaRootDock` over the session-hoisted `LumaDockPillState`. Only the root on screen (`activeDockIndex`; a viewer delegates to the root beneath it) runs `follow`; the others draw from the same spring values in identical geometry. `LumaDockPillState` no longer stores a selected index - `follow(motion, index)` takes it.
- **Alternatives:** one `movableContentOf` dock gated to a single owner (the outgoing scene yields it in the same composition, before the incoming scene has composed and laid it out: the owner saw the dock vanish for a few frames on a tab switch); a host-level overlay dock (would float above child pages during push/pop, or be hidden under the opaque root).
- **Why:** the dock is inside the root page, so it travels correctly with push/pop and is covered by child pages, but a tab switch exchanges content in place. Giving each root its own instance means the incoming page always brings a dock; sharing the springs means the sand pill still glides between destinations, and a single active driver prevents three collectors fighting over the same Animatable.

## D47. An opening flight starts from the tile's current rect, not the tap-time capture (4 Dec 2026)

- **Decision:** `ViewerContent` computes the opening rect as `openingOrigin(live = returnTarget.boundsOf(id), captured = openingBounds)`; the live rect wins and the tap-time capture is the fallback. `openingOrigin` is a pure function in `feature/viewer/transition` and is unit tested.
- **Alternatives:** keep trusting the tap-time capture (the owner sees the photo jump out of the grid before the zoom - the grid's idle event fires on the same release as the tap, so a staged insert can publish and move the tapped tile between capture and the first flight frame); read the rect in composition (subscribes the viewer entry to every later grid scroll and can recompose it mid-flight); drop the capture entirely (a tile that has left the laid-out window - scrolled out or recycled - would then fade instead of flying, which is a regression for a restored viewer).
- **Why:** the capture exists to avoid a layout read during composition, not because a stale rect is acceptable. One imperative read inside the launch effect keeps that property and gives the flight the geometry the eye is looking at. `ViewerFlightTest` pins live-wins, capture-fallback, and the both-null fade.

## D46. A returning cover keeps its last pixels; only a different photo clears them (3 Dec 2026)

- **Decision:** `ThumbnailPainter.show(bitmap, alpha, identity)` is identity-aware. A re-bind of the same photo (same media id, revision, rotation, secure flag) that misses the memory cache - a new size bucket, an eviction, a page returning from behind another route - **keeps the pixels already on screen** and lets the sharper bucket replace them when it lands. A different photo, or an empty slot (`mediaId = 0`), clears them as before. `ThumbnailBinding.bind` passes the key on every publication, so the painter knows which photo it is holding.
- **Alternatives:** widen the memory cache so the returning bucket is always present (buys the same result with memory and still loses to a trim); draw a fresh skeleton until the load lands (the observed defect: covers blank for ~3 frames on every return to Folders, which the owner reads as "pages are not painted"); keep the last bitmap without identity (a recycled grid cell would flash the previous item while its decode runs).
- **Why:** the memory cache is sized for a scroll, not for a page's lifetime, so a returning page legitimately misses it. The painter already had the right pixels for that photo in hand and threw them away because `show(null)` meant "blank". Keeping them is free - one stretch of a bitmap the tile owns - and the tile scales to `dstSize` anyway, so the cover reads as the same photo that sharpens a beat later. `ThumbnailRepaintTest` pins the four cases: same photo + miss keeps pixels, different photo + miss clears, empty slot clears, sharp bucket replaces in place.

## D45. Library observation and staged inserts are process-owned and self-healing (3 Dec 2026)

- **Decision:** three guarantees, none of which depend on which screen is open.
  1. `LibrarySync.start()` is called from `LumaApplication.onCreate`, next to `thisIsMeSync.start()`. The All ViewModel keeps its own idempotent `sync.start()` for tests and fixtures.
  2. The sync worker survives a failing pass (a `try` around `runPass()` that logs), and the change observer re-registers itself after the flow ends or throws, with a 2 s backoff. Neither can silently stop noticing MediaStore.
  3. `AllViewModel.stageNewItems()` replaces the bare `newItemsPending = true`: it also runs a retry loop that calls `onGridIdle()` after 350 ms, backing off to 2 s, until the staged inserts publish. The retry respects the existing gesture gate (`publish(..., deferInsert = true)` never swaps geometry under a finger) and stops as soon as the flag clears.
- **Alternatives:** rely on `attach()`/`onGridIdle()` alone (measured incomplete: a retained root page does not re-attach and a grid the finger never touches again reports no idle event, so a staged screenshot waits for an unrelated event - the owner's "takes time to reflect"); start observation from `MainActivity` (still surface-coupled, and `onResume`'s `requestSync()` enqueues into a channel nobody drains if the worker never started); poll a full sync on a timer (burns CPU and competes with decode for a defect that is a missing callback, not a missing cadence).
- **Why:** every link in "screenshot -> catalog -> grid" is asynchronous, and each link could previously die or wait forever without a trace: the worker coroutine could end on an exception, the observer could stop delivering, and a pending insert could sit behind an idle callback that never arrives. Each failure looks identical to the owner - "a new photo shows up late" - and none of them is fixed by making the sync pass faster.

## D44. The page entrance is opacity-only; the grid-hosted title sits on the same margin (3 Dec 2026)

- **Decision:** `Modifier.lumaPageArrival` fades the body below the stationary header by the final **8% over 160 ms** (`LumaEasing.Standard`; `FADE_REDUCED` under reduced motion) and **never translates**. The header boundary is measured by `stationaryPageHeader()`, so the title, the Folders/Collections tabs and their selection rule stay exactly where they are. `RootPageArrivalTest` pins `liftFraction == 0f` at every progress. The fade is one canvas `drawRect` over the body (no graphics layer, no `saveLayer`, no recording), and `LumaPageArrivalTest` models the page on `LumaTheme.colors.canvas`, which is what makes that veil exact. Separately, `LumaRootHeader` gained `titleOffsetX`, and All passes `-OUTER_INSET` so its grid-hosted title starts on the same left margin as the fixed Folders/Explore headers.
- **Alternatives:** keep the 6 dp lift and only shorten it (the owner saw the Folders/Collections rule "start from below and move up" — on the first frames the header boundary is still unmeasured, so the lift moves the whole page, tabs and underline included); keep the lift and accept it as an entrance (it reads as a glitch on a page whose chrome includes a selected rule); fix the horizontal jump by insetting Folders/Explore by 8 dp instead (two pages wrong to match one).
- **Why:** a fade says "the new page is here" without moving anything the eye is tracking; motion on static chrome is the difference between an entrance and a wobble. 160 ms is one quick settle rather than a 200 ms performance. All's title lives inside the grid, so it inherited the grid's 8 dp `OUTER_INSET` on top of the header's screen margin, and every tab switch moved it sideways by 8 dp.

## D43. Ledger aggregates are cached; thermal beats do not rescan the library (27 Nov 2026)

- **Decision:** `MlRuntime.publishOnce(forceCounts)` reuses the last `WorkLedger.coverage`/`bulkRemaining` results unless a ledger-writing path marked them stale (`countsChanged()`), a 10 s safety window expired, or the caller asked for an on-demand refresh (the default, so `MlService` refreshes and tests stay exact). The publish loop passes `forceCounts = false`. Stale is set by enqueue, bulk commit, skip/requeue, forget, fingerprint seed, DAG rebuild and `notifyWorkQueued`; it is **not** set by `UiSignal` or thermal/power samples. The same invalidation also covers `blockedOnMissingModel()`, whose pending-count probe now re-evaluates when the ledger moves instead of every 5 s (30 s safety recheck).
- **Alternatives:** slow the publisher (a 1 Hz thermal beat still means ~30 aggregate queries a second); add an index (a `COUNT(*)` over the join is still proportional to the whole work table on every publish); keep publishing only when state changed (the thermal/memory fields genuinely change and are shown, so the publish must happen); pause indexing (does not touch the publisher, and this happens with consent off).
- **Why:** with the gallery open and idle, `:ml` burned **42 % of a CPU core** and read SQLite at **~56 MB/s** (`rchar` 20.9 GB in ~4 minutes) against a 31 MB `luma-ml.db`. The cause was structural: a 1 Hz thermal sample and power/memory signals marked the runtime dirty, and each publish ran coverage for five index spaces (~5 queries each, including a join and `assetCount`) plus a pending count per node. Caching turns those beats into a snapshot build with no SQL; the count only moves when the ledger does, which is exactly when the progress line should move. The safety refresh is a full sweep, so it is **deferred while the UI is animating** (it is never worth a frame) and runs at most once a minute; the write-triggered invalidation is exact and immediate. `PublishCountsCacheTest` pins both halves (passive publish reuses, `notifyWorkQueued` forces) and the full `:core:ml-scheduler` suite is **177 tests / 0 failures**.

## D42. The UI's frame evidence drives the ML governor (27 Nov 2026)

- **Decision:** the app feeds its single per-window `FrameCollector` callback into `MlGateway.signal`: every produced frame reports `UiSignal.FrameActivity` at most 10x/s, and every frame that misses its deadline reports `UiSignal.FrameOverrun(start = now - total, end = now)` at most 5x/s (`app/perf/MlFrameFeedback`). The collector invokes those listeners **independently of the telemetry level**, because the feedback is scheduler input, not recording.
- **Alternatives:** wire `ScrollStarted`/`ScrollSettled` and touch down/up from every list, rail and viewer (correct but everywhere at once, and animation-only frames still matter); pause `setBulkPaused` for the whole visible session (stops indexing instead of yielding, and fights Finish now); leave the signals unwired because the governor "defaults to Still" (measured: it does, and Still is the *most permissive* interactive mode - C3 bulk duty-cycled and C2 speculation allowed while the owner scrolled).
- **Why:** the governor, its AIMD and its frame-overrun blame were fully implemented and unit-tested, but nothing app-side ever sent a frame signal, so `mode()` sat at `Still` during use and bulk kept its full budget exactly when the UI needed the cores. Device proof: `am broadcast -a app.luma.debug.GOVERNOR_STATE` during a 2 s drag returned `mode=Still` before this change and `mode=Animating` after it, returning to `Still` ~250 ms after the drag. `Animating` makes C3 bulk inadmissible and stops C2 speculation (`Governor.kt`), which is the concrete form of "background work yields to the frame". Ten activity reports and five overrun windows a second cost microseconds on the signal thread and allocate nothing on a clean frame; `MlFrameFeedbackTest` pins the windows, the rate limits and the clean-frame silence.

## D41. A space arrives; the anchor does not (26 Nov 2026) - superseded by D44 (the lift was removed; the entrance is opacity-only)

- **Decision:** `Modifier.lumaPageArrival(key)` in `:core:designsystem` owns the entrance: 86% -> 100% alpha and 6dp -> 0 lift over **220 ms** (`LumaEasing.Standard`; 120 ms under reduced motion), read in `graphicsLayer` only. `LumaRootScaffold` applies it to its **content slot**, so the whole page - title, headers, scope tabs and list - arrives together, while the dock, snackbar, status fade and overlays stay still. **Folders** (keyed by its scope tab) and **Explore** use it. **All opts out (`arrivalKey = null`)**: it is the home anchor, returning to it is the dock pill's travel, and the grid is simply there.
- **Alternatives:** animate every root (motion on the most frequent transition, replaying a fade on the place the user started); animate the navigation scene (fights the 180ms page push and the viewer's own flight); apply it per grid/list (the owner saw Folders arrive only below its tabs and Explore only below its title); keep the 180ms spring (read as a finish, not an entrance).
- **Why:** consistency is one grammar, not uniformity. The spaces you enter (Folders, Explore) settle; the anchor you return to (All) is already present. That also matches the structure: All is pinned at the bottom of the back stack and effectively retained, so forcing it to re-arrive would be motion against the navigation model. The entrance starts on the page's **first placement**, not its first composition: a page that spends longer than 220 ms composing (Folders' 90-row estimate, Explore's first pass) would otherwise finish the entrance before its first painted frame and show nothing. `LumaPageArrivalTest` reads pixels to pin the 86% start and the fully opaque settle; the modifier order matters (the layer must wrap the painted content).

## D40. The date rail's drawing layer never enters the semantics tree (26 Nov 2026)

- **Decision:** `LumaDateScrubber`'s full-size drawing `Layout` carries **no** semantics modifier. The accessible rail is only the 48dp strip in `DateRail` (`monthYear` description plus the picker/month actions); the bubble carries its own click.
- **Alternatives:** `hideFromAccessibility()` on the drawing layer (also hides the bubble's own node); keep `contentDescription` and mark it `invisibleToUser` (still a full-size covering node); describe the whole layer only while scrubbing (the node still exists at rest, and TalkBack focus becomes grid-sized).
- **Why:** the modifier had `contentDescription = bubbleText()`, and at rest the bubble text is empty, so the layer exported as a **blank grid-sized node** at `[0,425][954,2151]`. Android then exported only the grid rows above and below that rectangle - the title plus 6 dock-covered tiles out of ~15 visible - which is also why the All journey could not tap a photo. Removing the modifier deletes the node; `AllScreenTest.noWideSilentSemanticsNodeCoversThePhotoGrid` fails with `Rect(0,252,1081,2191)` when the modifier is restored and passes without it.

## D39. Cached pages hold a store reference, and roots are session-retained (26 Nov 2026)

- **Decision:** `rememberPageCache` never expires or evicts the three roots (All, Folders, Explore). `rememberPinnedPageStores` takes one `ViewModelStoreProvider.acquireToken` per key the cache keeps and releases it only when that key leaves the cache; `LumaNavDisplay` decorates entries with `ViewModelStoreNavEntryDecorator(provider)` over that provider instead of the stock remembered decorator.
- **Alternatives:** rely on route retention alone (measured false: Navigation3's provider clears a store when its refcount reaches zero, and the host passes only `takeLast(activeKeys.size)` entries to `NavDisplay`, so every popped page is popped twice - once from the display, once from composition); compose retained pages under a hidden layer (keeps observers, prefetch and draw work alive for pages nobody sees); write a custom decorator (unnecessary once a token pins the store; the stock decorator's `clearKey` only removes at zero references).
- **Why:** the 60 s page cache was holding routes but not pages. `RootEntryCacheTest` with a 1.2 s uncomposed window showed a brand-new `FoldersViewModel` on return even though the key was still cached; the provider's `Entry` is reference-counted and `clearKey` only removes at `refCount <= 0`. With a pin, a tab round trip, a 1.2 s absence, and 14 competing child pages all return the same ViewModel; a child page whose TTL expires is still cleared. Roots stay because they are the three pages the dock can always return to and their ViewModels are catalog rows, not pixels.

## D38. A list row carries its cover coordinates; covers are never resolved lazily (26 Nov 2026)

- **Decision:** `Folder` and `MediaCollection` carry a `CoverImage(mediaId, uri, revision, rotationDegrees)` built by the query that lists them. `FolderDao.observeSummaries/observeSummary` and `LibraryDao`'s collection select join the cover's `media` row; `feature/folders` binds the thumbnail painter straight from that value. `CoverRefs` and its per-card `LaunchedEffect` resolve are deleted.
- **Alternatives:** a session-scoped `CoverRefs` cache (components are destroyed on root switches, so only a process-wide cache would survive; a cached revision goes stale after an in-place edit); resolve the cover id on the main thread from a warm cache (main-thread catalog read, and still no `uri`); keep the lazy resolve and cover the gap with a skeleton only (hides the wait but still pays a second round trip on every visit).
- **Why:** the owner saw the Folders page paint chrome plus **empty dark cover cards for ~3 frames (~100 ms)** on every visit. The rows arrived immediately but each card's cover resolved afterwards, one catalog trip per visible card, so covers always popped in. The listing query already touches the cover id; joining its `uri`/`revision`/orientation is one indexed lookup and makes the row authoritative, so the first frame can ask the pipeline for cached pixels. A cover that is expected but not yet decoded draws the shared `lumaSkeleton` sweep instead of a bare placeholder.
