# Gallery specification

Source of truth for the product. Gallery is an open-source, native Android gallery (primarily personal use initially) with on-device AI. The product name is Gallery; Luma is the internal codename (package prefix `app.luma.*`, applicationId `app.luma.gallery`, code identifiers such as `LumaReferenceChip`). When sources disagree: this spec, then the design docs it links (`design/`), then `../design/mocks/`, then `../design/system/`. Rationale for each choice: `decisions.md`.

## Summary

- **Visual direction:** the pearl light theme (warm pearl/ivory, dark taupe, pale sand selection, restrained bronze; editorial serif titles/date groups and readable modern sans controls) plus the Umber night dark theme. The app ships both.
- **Motion:** the lens language (weighted, critically damped, de-clicked detents, focus as arrival): `design/motion.md`.
- **Screen coverage:** 21 mocked task families (`../design/mocks/`, interactive `../design/prototype/end-to-end-mock.html`), contracts 22-23 without mocks, and designed flows with HTML prototypes (first run, Settings, viewer details, notifications, diagnostics, empty states, adaptive layouts). All are indexed in `screen-specs/screen-index.json`. Crop visibly includes Freeform, Original, 1:1, 4:3, More/custom ratios, orientation swap, straightening/reset and Suggest frame.
- **Navigation:** All / Folders / Explore only; compact light floating root dock with a separate AI Search circle. Child tasks replace root browsing chrome with task controls.
- **Product contracts:** source evidence, reversible operations, conservative person/item review and explicit generated derivatives are integral.
- **Stack:** native Kotlin + Jetpack Compose; Room/SQLite catalog, Paging, bounded image pipeline, MediaStore/SAF adapters, LiteRT for on-device models. The grid renderer is behind an interface. iOS via Kotlin Multiplatform shared logic is a possible future direction.
- **AI stack:** EmbeddingGemma 2 (retrieval), YOLO (detection), SAM-family segmentation (EdgeTAM first; `research/segmentation.md`), OCR, face models. All run in a separate `:ml` process behind one scheduler (`architecture/ml-runtime.md`).
- **Background work:** quiet by default. Indexing runs through WorkManager and posts no notification; the first full index waits for a charger; only an explicit Finish now is a foreground service with a progress notification.
- **Privacy:** nothing leaves the phone unless the user starts it. Generation uploads garment cutouts plus the user's chosen reference photo when included; original library photos are never uploaded. Gallery adds no visible mark and no embedded metadata to generated images. Telemetry is local-only.
- **Targets:** numeric tokens, motion timings, performance budgets and model packs are starting targets, validated on physical devices during the build. Rationale for key choices: `decisions.md`.

## Design docs

Each area is specified in a design doc; this spec states the product contract and links out for detail. Prototypes run from `design/explorations/` (`README.md` explains how to preview).

| Area | Doc | Prototype (`design/explorations/`) |
|---|---|---|
| Motion: the lens, springs, haptics, reduced motion, 3/4/5/7 density | `design/motion.md` | `motion/` |
| First run: welcome, photo access, instant grid, limited access, AI awakening | `design/first-run.md` | `first-run/` |
| Settings: six rooms plus About, inventory, deep links | `design/settings.md` | `settings/` |
| Viewer details and AI info | `design/viewer-details.md` | `details/` |
| Notifications: channels, every notification, permission ask | `design/notifications.md` | `notifications/` |
| Empty and edge states: the Plate voice | `design/empty-edge-states.md` | `states/` |
| Adaptive layouts: landscape, tablets, foldables, pointer, keyboard | `design/adaptive-layouts.md` | `adaptive/` |
| Diagnostics screen (Labs) | `design/diagnostics.md` | `diagnostics/` |
| ML runtime: scheduler, residency, governor, `:ml` process | `architecture/ml-runtime.md` | none |
| Telemetry: metrics, storage, levels, exporter | `architecture/telemetry.md` | none |
| Generation providers: adapters, privacy, spend | `architecture/generation-providers.md` | none |
| Performance audit and regression guards | `architecture/performance-audit.md` | none |
| Segmentation model decision | `research/segmentation.md` | none |
| AI-image provenance signals | `research/ai-image-provenance.md` | none |
| Tokens and component boards | `design-tokens.md`, `design-system.md` | none |

## Visual and component rules

The seven landscape boards in `../design/system/` document the visual system; numeric tokens are in `design-tokens.md`. The boards are raster reference sheets, not native editable Figma component definitions or bundled font files.

Plain non-image backgrounds are the default. An optional static faint diagonal light motif is confined to the header; keep media and utility text readable. Avoid a continuous image backdrop or expensive real-time blur dependence. Maintain equal photo-grid columns, stable gutters, and coherent square covers. Photos carry most of the colour.

Root navigation is a small pearl pill plus a separate circular AI Search action; only the active destination needs its icon. Keep full interaction targets even when visible chrome is compact. Search uses an open query treatment with a fine baseline, removable person/date scope chips, image query, filters and coverage. Never replace utility access with decorative cards.

Primary actions use pale sand and dark text; secondary actions use a fine outline or quiet text treatment. Destructive actions are explicitly labelled and separately confirmed. The family includes buttons, icon actions, local segmented controls, removable chips, physical-folder cards, person tiles, item/source cards, sheets, dialogs, numeric fields, checks/radios/switches, progress, loading/empty states and Undo feedback.

Default, pressed, selected, focus, disabled and optional pointer-hover variants have distinct semantics. Colour alone must not communicate state. Serif is reserved for editorial titles and dates; item labels, controls, source names and status text use sans-serif.

### Components to build: reference

| Component | Job | Status |
|---|---|---|
| `LumaReferenceChip` (Avatar, Chip and Row variants) | Shows whether the user's reference photo is part of a generation, toggles it for this request, opens the reference sheet | To build |
| `LumaReferenceSheet` | Bottom sheet from the chip: change, retake, add, remove, manage in Settings, what is uploaded | To build |
| `LumaReferencePicker` | Gallery picker with suggestions, a reason per suggestion and quality badges; camera entry with framing guidance | To build |

Specified under "Your reference" in the Wardrobe section and in screens 19, 20, 22 and 23. They take semantic tokens only and hoist state like the rest of the family; none depends on a feature module.

### Colour tokens (light theme)

| Role | Value |
|---|---|
| Canvas | #F6F2EB |
| Surface | #FFFCF6 |
| Ink | #30261B |
| Muted | #786B5C |
| Bronze | #7A542E |
| Sand active fill | #EEDFCB |
| Line | #DDD3C5 |
| Success status | #586A48 |
| Error/destructive status | #9A423C |

These formalise the light theme; they are not exact raster pixel samples. Dark-theme tokens are defined with the dark design. Verify contrast for each foreground/background pairing during implementation. Status colours belong to status cues, not arbitrary decoration.

### Dimensions (starting values)

| Family | Starting specification |
|---|---|
| Typography | Display 32/36sp; date and title 18/24sp; control 16/20sp; body 14/20sp; caption 12/16sp |
| Spacing | 4dp base; 4, 8, 12, 16, 24, 32dp rhythm |
| Radii | Image 8dp; card 16dp; sheet 24dp; pills fully rounded |
| Core targets | At least 48dp where applicable; readable large-font reflow |
| Dock starting geometry | **60dp high** and **60dp minimum tab targets** (owner amendment, 25 November 2026: the 56dp dock read small in the hand). **26 November polish:** one floating capsule contains the three destinations and a distinct 60dp Search action after a short inset divider; destination bar at least 204dp. Reserve stable icon/label slots, and use accessible icons when labels cannot fit. Active pill **44dp**; press feedback deepens that pill behind its icon and label. The adaptive rail retains its separate Search circle. Adapt for font scaling and wider layouts |
| Photo grid | Phone default 3 equal square columns; 4dp gutters; 8dp outer inset. Pinch densities 3 / 4 / 5 / 7 on phones, with 2 offered only in the View sheet (`design/motion.md` §8b). Wider windows derive columns from tile size (`design/adaptive-layouts.md` §4) |
| Wardrobe grid | 2 equal square columns; 12dp gutters; 16dp outer inset |

Do not treat these as achieved measurements or force an undersized dock when text scaling needs more space. Keep system gesture insets and scrolling content clear of floating controls. On landscape phones and wide windows the dock stands up into a start-edge rail of the same material (`design/adaptive-layouts.md` §3).

### Motion: the lens

Gallery moves like a fine cinema lens: weighted and damped, never bouncy; snap points are de-clicked detents that thicken content around a boundary while the finger stays 1:1; arrivals come into focus (opacity plus a 1.5% settle, no travel). The finger always wins, every release hands its velocity to a critically damped spring, and any motion can be caught. Springs: `detent`, `lock`, `focus`, `carry`, `glide`, `drift`; non-spatial fades keep short tweens (press 90ms, reduced-motion fade 120ms). Reduced motion removes travel, scale and settle, keeps 120ms fades and never alters direct manipulation. Haptics confirm intent at thresholds, at most about 12 a second. Tokens, choreography for every signature moment, and the reduced-motion table: `design/motion.md`. All values are starting values to tune on a physical device at 120 Hz.


## Product specification

Feature, architecture, model and release-gate scope follows. Models and numerical performance goals are targets pending device qualification.

## Product intent

A photographic instrument: immediately responsive, spatially predictable, quietly intelligent. It should make a scattered personal library feel within reach, then turn selected images into useful things—searchable memories, readable documents, carefully framed pictures and a trustworthy wardrobe.

The signature is **continuity**. Enter a photo from October 2023, inspect its person, find a similar jacket, crop a source image and return: the original date, photo, selection and viewing position remain intact. This needs to be an architectural property, not an animation added at the end.

Craft has observable consequences: visible tiles accept taps while discovery continues; gestures never wait for inference; cropping preserves the finger's focal point; exported pixels match the preview; permission changes do not masquerade as lost photos. The visual system should be daring in its composition and typography while keeping these contracts familiar and understandable.

## Research coverage and evidence

Research covers All/timeline, Folders/organization, Viewer/editor, Search/people, Wardrobe/outfits, Android performance/storage, model selection and whole-gallery review, with a model follow-up pass. Reports are in `research/`; the original user brief is `brief.md`; decision rationale is in `decisions.md`.

Sources include official Android documentation, publisher model cards/repositories, gallery issue reports, Reddit and Android community forums. Forum anecdotes establish credible failure patterns, **not their prevalence**, competitor rankings or verified root causes. Proposals below are our synthesis and require user tests. Numerical budgets are proposed targets, not achieved measurements.

High-confidence constraints and findings:

- Android's sandbox prevents reading every other app's private storage. MediaStore plus explicitly connected eligible SAF sources gives broad legitimate coverage; partial grants and removable storage require explicit states. [1][2][3]
- A concrete Fossify report describes delayed folder taps with 30,000 images across hundreds of folders; it motivates large-library validation, not a diagnosis of that application's internals. [4]
- EmbeddingGemma 2 was released on 6 October 2026. Its multimodal, modular design meets the requested direction; the older EmbeddingGemma and hosted Gemini Embedding are separate choices. [5][6]
- Google Photos already documents wardrobe extraction and try-on; Ente already documents local semantic search and face recognition. These features must be differentiated through execution rather than invention claims. [7][8]
- General COCO YOLO weights do not supply a face or full clothing taxonomy. Detection, identity matching, segmentation and generated reconstruction are separate tasks. [9]

## Navigation and control hierarchy

**All · Folders · Explore** are the three permanent destinations. Root screens use the compact light floating All / Folders / Explore dock plus a separate circular AI Search entry. Do not repeat global Search at the top of these same screens. The dock names the current destination; a root does not repeat that name in display type. Its compact bar carries only what is true on that screen — the real count and the root's actions — so the photos remain the loudest thing. Child screens use a task app bar and contextual search where needed. Inside Explore, users can pin People, Things, Documents, Wardrobe and saved Collections; task-oriented spaces are internal modules, not extra permanent tabs.

| Surface | Always visible | Revealed by task | Secondary sheet |
|---|---|---|---|
| All | Photo grid, real count line, View options, floating three-destination dock and separate AI Search | Date feedback on scroll; date handle during scrub; selection actions after long press | Sort, density, source scope, filters, source health |
| Folders | Physical folder grid, Folders / Collections local switch, floating root dock and AI Search | Breadcrumbs in hierarchy; selected-file operation review | Source roots, display grouping, exclusions, storage tools |
| Explore | User-pinned useful spaces, Edit, floating root dock and AI Search | People corrections, wardrobe review, saved-query results | Index coverage, module visibility, model packs |
| Viewer | Photo, unobtrusive Share/Edit/Favorite/More chrome | Compare or object selection when requested | Details, sources, versions, relevant AI actions |
| Editor | Image canvas, Frame/Adjust/Markup modes, Done | Ratio controls in Frame; one adjustment slider; mask tools for selected mask | Custom ratios, precise values, export format/settings |
| Wardrobe | Items/Outfits local switch, photographic item grid | Candidate review, selected item actions, outfit tray | Source evidence, merge/split, availability, generation settings |

Settings is six rooms plus About, reached from the root chrome and by deep links from anywhere (`design/settings.md`). Diagnostics is hidden in Labs (`design/diagnostics.md` §2). Search opens a dedicated focused surface, not a chat assistant. AI Search is a distinct action after the divider in the horizontal dock, not a fourth permanent navigation destination; the adaptive rail keeps a separate Search circle. Utilities become visible when relevant; meaningful failures must stay discoverable rather than disappearing behind elegance.

Folders are real storage locations. Collections are references or saved queries. A task space presents those references for a job such as wardrobe or document retrieval. **Move file**, **Add to collection** and **Use in outfit** have different labels and outcomes.

## All: a stable photographic surface

Owner-approved interaction amendment, 3 December 2026: launch and restoration paint at rest.
Switching All / Folders / Explore keeps headers and dock stationary while only the incoming body
settles by a short opacity fade (no travel, no scale). AI Search retains a distinct directional child
transition. Reselect and child return do not replay an entrance; reduced motion keeps only a shorter
fade. See [motion and memories design](superpowers/specs/2026-12-03-motion-memories-design.md).

Memories are discoverable through a compact photographic shelf in All's scrolling header; Explore
keeps one quiet page-level row rather than a second shelf, so the page stays reachable when the
shelf is off or empty. Individual stories open from their own cover; See all opens the page. Use
eligible real stories beyond exact anniversaries, respect opt-out/hidden media, preserve title and
cover edits, and use varied photographic hierarchy on the Memories page. A horizontal drag that
begins over the shelf belongs to the shelf, never to the root page swipe. Story advance remains
manual; Share photo is an explicit platform chooser action. No fabricated social signals or
background inference on entry.

Freshness is a continuity contract: published camera photos, external edits/deletions and Gallery
actions must propagate without manual refresh. Continuous provider notifications cannot starve
sync; metadata enrichment yields to fresh-media reconciliation. Insertions retain the visible
photo and offset and wait only during direct manipulation. Deleted/hidden/unavailable media must
leave promptly even during gestures. Timing claims start at provider publication, not shutter press.

Use a uniform grid by default: predictable scanning, strong photo density and a steady date rhythm. Offer fit/full-aspect thumbnails and adjustable density in a View sheet; pinch-to-density anchors the item under the fingers. Natural-aspect layout is optional and must retain the same navigation contracts. No inference update may reshuffle the familiar grid.

Limited access (Android 14+ Select photos) never looks like missing photos: the subtitle reads "48 photos you chose · Show more", and after the last selected photo one "guest list" card ("That's the whole guest list") offers Allow all photos, with a quiet Not now that retires it for 30 days, at most 3 times. No status line above the grid (`design/first-run.md` §7, `design/empty-edge-states.md`). All empty, partial and error states follow the Plate voice and escalation ladder in `design/empty-edge-states.md`.

Sort semantics are explicit: **Taken, Added, Modified**, with stable identity tie-breaks. Details expose the timestamp source and fallback. Undated media should not acquire fabricated precision. New imports arriving during old-date browsing appear behind a quiet New items action; the user chooses when to update the current arrangement.

### The time lens

Physics and choreography: `design/motion.md` §3.5 and §8c. Ordinary touch drag/fling stays continuous. Date feedback follows the current section. An explicit rail drag reveals a finger-offset date pill and gives broad navigation across years. Pulling inward from the rail is an experimental way to reduce gain and land on a week/day. A date picker and previous/next period actions provide discoverable and accessible alternatives.

Only deliberate rail navigation gets weak, bounded assistance near a date boundary at low speed. Assistance immediately yields to the finger; no normal-fling snapping, no delayed jump to a distant section. Engineering experiments can start with a tiny capture window and critically damped settlement, then tune from measured overshoot and perceived control. Reduced motion removes decorative travel; it never slows direct input.

Month landmarks map monotonically to the actual library. Decide photo-count versus calendar-time scale explicitly; enormous empty years should not become blank travel. The date scale matches the active sort/filter. Filename ordering must not show a misleading capture-date rail.

### Selection, stacks and return

Long press activates selection, changes the existing chrome and shows actual file counts. Select all applies to the filtered result set, including unloaded pages. A collapsed burst explicitly distinguishes cover-only from all members. Metadata bursts and visually similar candidates are separate categories. Users can expand/unstack without destroying anything.

Pinch changes density continuously between 3, 4, 5 and 7 columns, anchored on the photo under the fingers and settling on the nearest stop. Grid-to-viewer continuity starts at the selected tile bounds and returns to its identity. Density changes, rotation, new indexing and process restoration use media ID plus local offset rather than fragile pixel positions. If the item disappears, return to a surviving neighbor. A temporary Back to where you were action makes deep date jumps reversible.

## Folders: turn storage complexity into understandable places

Default to the physical folder grid requested in the brief, with cached covers/counts. Allow hierarchy and search for heavy users; retain breadcrumbs and parent/root identity. Two folders called Camera need small parent/storage captions. SD media should be recognizable without a hidden Internal dropdown.

Pin folders, collapse presentation groups and save virtual collections **without moving files**. Presentation grouping can reduce hundreds of folders without changing disk structure. Show empty/missing/disconnected folders in an intentional source-management context; do not confuse an ejected card with deletion.

Separate clutter controls:

- **Exclude from view**: reversible app preference, with explicit effect on search/AI.
- **Hidden by .nomedia**: storage/index behavior affecting other apps, not encryption.
- **Locked**: an optional separately engineered encrypted space with cache/key/backup policy.

Moves use a capability-aware review: source, destination, actual count, name conflicts, available space and whether trash is supported. Cross-provider moves are copy → verify → permitted delete; a failure says Copied; original remains. Keep a durable operation history and retry only the failed subset.

Cleanup is finite and reviewable. First reconcile duplicate references to one physical file, then separately evaluate exact byte duplicates, near-duplicates, bursts, screenshots and large files. Never treat semantic resemblance as safe deletion. A quick review of ten groups with a real endpoint is better than an infinite guilt feed.

## Viewer and editor: precision without a control wall

Photo opening starts from the tile's exact drawn bounds without a decode hold. Media-tile press
feedback keeps those bounds fixed. Progressive image refinement runs independently of motion,
and the navigation host adds no second fade or scale to the viewer's own transition. Closing or
reversing during opening continues from the photo's currently displayed geometry.

Swiping up at fit scale opens details, "the photo's story": a fact-built sentence, an honest date with its source, place, people, things and text, and quiet expandable rows down to EXIF and edit recipe. AI info shows positive provenance with its tier (Verified, Recorded, Tagged, Unverified, You checked) and never says "Not AI" or "Real"; everything is computed on the phone and the only network actions are ones the user starts (`design/viewer-details.md`). The viewer fits the source image, promotes detail progressively, and preserves zoom/pan across data refreshes. Pinch keeps the source coordinate beneath its centroid. While zoomed, drag pans; paging requires deliberate movement beyond an edge. Tap toggles chrome. An accessible Fit control and explicit next/previous actions supplement gestures.

Compare two selected shots with synchronized framing, detail zoom and a Keep marker. Subject alignment can help similar compositions. Blur/eye-open signals are optional reasons, not an objective aesthetic verdict. RAW preview, RAW development, HDR, animated images, motion photos and videos each have tested capabilities; an embedded RAW preview must be described accurately.

### Crop studio

Frame opens a clean manipulation area above a distinct control area. Ratios: Free, Original, 1:1, 4:3, 3:2, 16:9, custom/pinned presets. Locked ratio constrains handles; orientation swap is explicit. Changing ratio retains focal center and as much content as possible, is interruptible and undoable. Handles, image panning, straighten dial and perspective controls must not compete for the same hit region.

Tapping an angle permits numeric entry. A restrained zero-degree detent can be disabled. Rule-of-thirds lines appear during manipulation or when pinned. Wallpaper mode can preview display crop and optional clock/icon safe regions. Tight crops expose real export resolution when relevant.

Suggest frame offers a few understandable candidates—Keep everyone, Subject, Composition—only if useful. The user applies one; AI never alters the crop just because a ratio changed. Detecting subjects, estimating horizons and finding document corners require appropriate methods. Generative extension is a separate action that marks invented regions.

Adjust shows one selected parameter at a time with a neutral-point slider. Markup prioritizes pen, text, arrow and solid redaction. Reset current and Reset all differ and remain undoable. Press-and-hold original has an explicit Compare alternative.

**Done** saves an original-preserving recipe. **Export copy** creates interoperable pixels. **Replace file** is a separately reviewed advanced operation. Other apps do not automatically understand our private recipe; uninstall/recovery limitations must be stated in the relevant settings. Preview and export share mathematical transforms and metadata/HDR policy.

Privacy sharing flattens crop and redaction; it omits hidden source pixels, originals, recipe history, alternate previews and unwanted metadata. Location removal changes the share copy rather than the original. A successful crop preview alone does not prove a secure export.

## AI feature portfolio

The release phases below are global priorities; local P0 labels in specialist reports mean a feature's own first usable version.

| Feature | What the user does | Intelligence / deterministic foundation | Placement | Global phase |
|---|---|---|---|---|
| Semantic search | Describe a memory in ordinary language | EmbeddingGemma 2 image/text vectors | Search | 2 |
| Exact screenshot/receipt search | Type a number, name or sentence | OCR + exact index; not embeddings alone | Search, Copy text in Viewer | 2 |
| Point-to-find | Select an object crop, find related photos | YOLO boxes/masks + region embeddings | Viewer contextual action | 2–3 |
| Search by examples | Choose More like this / Less like this | Query refinement and candidate reranking | Results context menu | Experimental |
| Saved live collection | Save a query with editable constraints | Metadata predicates + versioned semantic query | Explore | 2 |
| People groups | Browse a person, merge/split mistakes | Face detect/alignment + dedicated identity embeddings | Explore/People | 2 |
| Keep everyone crop | Choose a ratio without cutting important people | Face/person geometry; reviewed frame candidates | Frame | 2 |
| Burst comparison | Compare eye/subject detail in similar shots | Metadata, blur/exposure, optional eye-state signal | Compare | 2 |
| Protect details | Review faces/text to hide before sharing | Face detector, OCR/entity heuristics, barcode detection | Share sheet | 2 |
| Document extraction | Straighten, read, copy | Corner detection + perspective transform + OCR | Viewer | 2 |
| Source rescue | Find why an image is absent | Permission/source/filter diagnostics | Sources | 1 |
| Wardrobe candidates | Confirm clothes seen in chosen photos | Person attribution + fashion masks + visual retrieval | Explore/Wardrobe | 3 |
| Exact outfit board | Select garments, pin and swap one piece | Original cutout composition; no generation required | Wardrobe/Outfits | 3 |
| Outfit archaeology | Find the real look worn at an event | People/date search + garment observation graph | Search → Wardrobe | 3 |
| Find my version | Match inspiration to confirmed inventory | Category-constrained garment retrieval | Wardrobe | 3 |
| Trip capsule | Select outfits; obtain a deduplicated packing set | Inventory graph and user constraints | Outfit collection | 3 |
| Studio garment preview | Request optional catalog reconstruction | Image-conditioned edit / inverse try-off | Item display mode | Experimental |
| Generated outfit preview | Visualize a selected real item combination | Multi-reference edit / licensed try-on | Outfit preview | Experimental |
| Outfit on you | Optionally see the outfit worn by you, using your chosen reference photo | Multi-reference edit (garment cutouts + reference); capability-gated, flat-lay/ghost-mannequin fallback | Outfit preview, Generation choice | Experimental |
| Video moments | Describe a moment and seek the frame/time | Frame embeddings; optional audio modality | Search/video | Later |

Low-cost creative additions: temporary source lens in All; bookmarked date jumps; selected-subject comparisons; share-size presets; manually approved meaningful object collections; source-evidence strip for any generated derivative. These strengthen the same product rather than adding unrelated dashboards.

People names are user-provided. False face merges need persistent cannot-link constraints, editable clusters and removal of selected face observations. Semantic similarity is not identity. Excluded/locked sources cannot leak through search suggestions, faces, thumbnails or wardrobe candidates. Local indexing consent and deliberate cloud generation are separate controls.

## Wardrobe: a beautiful inventory with evidence

Start from a few selected photos or an explicitly chosen self face group; do not require a thousand self photos. Allow manual start without face recognition. Choose scope and process incrementally. A candidate tray supports Add, Same as, Not mine, Not clothing. Imported inspiration photos are not owned items by default.

Associate face → person instance → garments, abstaining on overlapping bodies, mirrors and crowds. Maintain observations separately from confirmed inventory items; two black shirts remain different until matching evidence or user confirmation supports a merge. One item can retain front/back/worn views and a chosen cover.

Three representations:

1. **Source**: actual photo evidence.
2. **Cutout**: visible source pixels and editable mask; default inventory cover.
3. **Studio preview**: generated reconstruction, labeled and linked to sources.

A garment worn on a body does not reveal its hidden back, seams or full drape. Ghost mannequin output invents missing pixels. Virtual try-on is a different conditioned synthesis problem. Neither guarantees physical fit. Exact outfit collages should be immediately useful even if generation fails, is canceled or is unavailable.

**Generated images.** Generation uploads garment cutouts, plus the reference photo only when it is included in that request; original library photos are never uploaded (`architecture/generation-providers.md` §3.4). A disclosure is shown once per provider, then a light per-request indicator. Gallery adds no visible mark and no embedded metadata (no C2PA, IPTC or XMP) to generated images; "Generated in Gallery" lives in the app database and the in-app AI info. Provider-embedded signals in returned bytes are left as returned. See `research/ai-image-provenance.md` §6.5 and `design/viewer-details.md` §6.

The outfit builder uses a canvas and a local item tray, selected categories, one-tap placement, Pin rest and Swap selected. Clothes can be Owned, Borrowed or Retired. “Seen in photos” is truthful; automatically counting every wear is not. Include Indian/global attire without forcing every garment into a Western taxonomy.

### Your reference (optional)

A reference lets a generated outfit show the user wearing the clothes. It is optional everywhere: the exact collage, cutouts and flat-lay or ghost-mannequin previews work without it, and nothing prompts for it twice after a skip.

| Aspect | Specification |
|---|---|
| What it is | One to three private photos of the user: a **full-body** photo with the face visible (required for "on you"), plus optional **face close-up** and a second full-body angle. Maximum three. |
| Choose from the gallery | Smart suggestions come from the user's own face group (the person chosen in setup or marked "This is me"). Ranked on-device: single person, face large and frontal, sharp, evenly lit, head to feet in frame, recent, enough resolution. Each suggestion states why: "Full body · facing camera · well lit · Aug 2026". Without face-recognition consent there are no suggestions; the picker is an ordinary gallery browse with the same quality checks (detection only, no identity). |
| Take a new one | A framing card before the camera: stand about two metres back, head to toe, even light, relaxed pose, one person. v1 uses the system camera with that card; an in-app guide overlay (silhouette) is later. The capture goes to app-private storage only and never appears in the gallery. |
| Quality checks (on-device, async) | Face visible and not covered; whole body in frame; one person (or the chosen person clearly dominant); minimum resolution (short edge 768 px for full body, 384 px face for a close-up); not heavily filtered. Results are gentle badges with a fix: "Crop to you", "Try a brighter photo", "Retake". Only no-person or unusably small images block; everything else is "Use anyway". |
| Storage | A re-encoded copy (JPEG, long edge up to 2048 px, no EXIF/GPS) in app-private `noBackupFilesDir`, encrypted at rest (Tink streaming AEAD under the Keystore-wrapped key used for provider keys). Originals are never modified, moved or linked by path. |
| Removal | Remove is a labelled destructive action with a short Undo (the file is purged after the snackbar). Removing offers "Also delete N previews made on you" (off by default). Deletion cannot recall what a provider already received; the copy says so plainly. |
| Consent and scope | The reference is used only in a generation the user starts with the reference included. It is never used by People, search, face matching, sharing, telemetry or any other feature. |
| Staleness | A reference older than the chosen interval (default 12 months, can be Never) or failing re-checks shows a quiet "Update?" state. Previews record the reference revision, so an older one is labelled "Made with an earlier reference" with a one-tap redo. |

**Where it is set.** (a) Wardrobe setup (screen 12): one quiet optional row, "Show outfits on you (optional)", Add or Skip; skipped is remembered. (b) Settings > Wardrobe > Reference photo (screen 23). (c) Inline anywhere it is used, through the reference chip and sheet (screens 16, 19, 20), without leaving the task: the sheet opens the picker (screen 22) and returns to the same place.

**Reference chip.** Compact avatar plus label ("You · reference" / "No reference"), an include switch for this generation, and a sheet. Long-press shows what would be uploaded.

| State | Look | Tap on body | Switch |
|---|---|---|---|
| None | Dashed outline avatar, "No reference" | Opens picker (or the setup card) | Absent |
| Set, included | Avatar, "You · reference" | Sheet | On |
| Set, excluded | Avatar dimmed, "Not included" | Sheet | Off |
| Needs update (old or low quality) | Avatar with a small bronze mark, "Update reference?" | Sheet opens on the reason and a fix | Still usable |
| Preparing / sending | Progress ring on avatar, "Sending reference…" (this is the per-request indicator for the reference) | Sheet (read-only while sending) | Disabled |
| Model can't use it | Avatar dimmed, "This model can't use a reference" | Sheet with "Choose another model" | Off, disabled |
| Unavailable (file or key lost) | Treated as None, one-line "Reference unavailable. Add it again." | Picker | Absent |

State is never colour alone: each state changes the label and the switch. The chip appears only where generation is enabled: the builder's AI row (avatar variant), Generation choice (row variant), the retry sheet and the preview details. It never shows on Collage, Items or the gallery.

**Generation behaviour.** Include on: an "on you" preview. Include off: a flat-lay for outfits and a ghost-mannequin image for single items. Default for a new generation comes from Settings (include when a usable reference exists); a changed choice is remembered per outfit for its retries. If the chosen provider and model cannot take the garments plus the reference, the app asks before degrading (screen 19 states); it never drops the reference silently. Details: `architecture/generation-providers.md` §2.8.

## Model choices and deployment policy

| Job | Initial choice | Deployment / qualification |
|---|---|---|
| Text/image retrieval | `google/embeddinggemma-2`; evaluate `litert-community/embeddinggemma-2-text-vision-440m-litert-lm` | 388 MB publisher download; INT4 text + INT8 vision QAT; local; 256D initially, compare 512D [6] |
| General object boxes | `yolo26n.pt` | Export/parity/INT8 calibration and physical-phone benchmark; YOLO26n-seg when masks pay for their cost [10] |
| Faces | Specialized face + landmark detector; YOLO specialization or YuNet/MediaPipe baseline | General COCO detector is insufficient; no verified ready-made publisher YOLO26 face checkpoint selected |
| Face identity | Evaluate SFace + YuNet; independently review weight/training provenance | Separate from semantic embeddings; licensed MobileFaceNet alternative; InsightFace standard pretrained packs are not a permissive shipping shortcut |
| Garment masks | Fashionpedia-fine-tuned detector (YOLO26) box-prompting EdgeTAM masks + wearer association | Rights-cleared data, regional clothing evaluation; background matting alone cannot separate layered clothes |
| Segmentation (point-to-find, cutouts, redaction regions) | EdgeTAM image mode (SAM 2.1 Hiera-Tiny as quality runner-up); BiRefNet_lite for one-tap subject lift; MediaPipe Interactive Segmenter as the no-NPU fallback (`research/segmentation.md`) | Runs through LiteRT; tap-prompted, on demand; gated by on-device benchmarks on the Pixel 9 first; SAM 3 is a desktop-side evaluator only |
| Literal text | On-device OCR, evaluate ML Kit Latin/Devanagari initially; Tesseract packs for evaluated non-GMS/other-script paths | Exact retrieval and document tools; readiness explicit; do not promise all Indian scripts |
| Garment reconstruction/editing | `black-forest-labs/FLUX.2-klein-4B` experiment | Apache 2.0; publisher roughly 13 GB GPU footprint; optional server/API initially, not assumed phone-ready [11] |
| Local image generation R&D | Z-Image-Turbo LiteRT INT8 community conversion | Real low-res handset proof, but multi-GB graphs, compile/load cost and no validated wardrobe editing; not default [12] |
| Inverse try-off baseline | TEMU-VTOFF | Directly relevant research, checkpoint noncommercial; no verified Android deployment |

Ultralytics offers AGPL/Enterprise terms; settle app distribution/licensing before adopting its weights in a proprietary product. Open-source code license does not automatically clear pretrained weights or training data. Publisher cards and package hashes need revision pinning when implementation begins.

The recommended **440M package lists text and images**, not native audio/video inputs. Initial video search decodes timestamped frames and embeds them as images. Native audio retrieval requires the larger audio-enabled/full pack; audio embeddings do not provide an exact speech transcript. ML Kit's document scanner is a GMS-downloaded hosted UI, not a ready headless corner detector for our crop canvas. Use a manual four-corner perspective tool first and evaluate a separate detector. Eye-state probabilities/landmarks can support review, but face tracking IDs are not identity and contour modes have multi-face limits.

Do **not** translate model-card latency into end-to-end search/indexing claims. The 440M card reports 119 ms GPU text+vision on S26 Ultra and CPU-resident memory 427 MB with accelerator allocations excluded, short signatures, five-iteration averages and second-load caches. App decoding, preprocessing, indexing and UI allocations add cost. [6]

Quantization experiments compare FP16/BF16 → INT8 → INT4 on the same authorized images/seeds. Score retrieval recall, face false merges, garment owner/mask/identity precision, logo/color/shape fidelity and energy, not merely attractive samples. LoRA is task adaptation; it does not automatically restore information lost to quantization. Rights-cleared training, adapter-runtime support and merge/quantize order require separate tests.

## Architecture that earns the speed ambition

Native Kotlin and Jetpack Compose. Room/SQLite catalog, Paging, bounded cancellable image loading, MediaStore/SAF adapters, LiteRT for models. ML runs in a separate `:ml` process from the start, so a model crash or out-of-memory kill never takes down the UI; a single-process mode remains a debug fallback. One scheduler enforces five invariants: inference never steals a frame, interactive work waits at most one quantum, no work is done twice or lost, memory is a budget, and the gallery is fully usable with zero models (`architecture/ml-runtime.md`). Feature modules depend only on core modules; telemetry and user preferences are core modules every feature may use. The grid renderer sits behind an interface so a RecyclerView/custom-View grid can replace the Compose grid if benchmarks on measured journeys require it. Kotlin Multiplatform for shared logic (enabling an iOS app) is a possible future direction, not in scope.

Separate metadata, EXIF, thumb cache, edit recipes, OCR, identity vectors and semantic vectors. Stable source/volume/item identities, asset revisions and model/preprocess hashes govern invalidation. Per-volume version/generation sync requires deletion reconciliation; a detached volume or reduced grant is not mass deletion. Cache source folder covers/counts rather than recursively scanning when opening Folders.

Visible/touched work wins over neighbor prefetch, which wins over bulk indexing. Provider thumbnails and cell-sized decoding populate a bounded memory LRU and disk cache. Full-viewer detail is progressive/region-based where supported; keep only bounded neighbors and one video decoder. No model invocation, hashing or export on the UI thread. Release idle models under memory pressure; include native/GPU memory in profiling.

At 100k images, 256D FP16 vectors alone are 51.2 MB decimal; 768D FP32 are 307.2 MB, excluding graph/metadata/crop overhead. A 12 MP RGBA decode is about 48 MB decimal. These arithmetic budgets explain why full-library bitmap/vector residency is unsuitable.

Bulk indexing is incremental and resumable, and quiet: it runs as WorkManager batches in its allowed windows and posts no notification. The first full index waits for a charger; afterwards top-ups also run on battery at or above the user's threshold (default 50%, battery saver off, thermal at most moderate). Recent and requested photos go first. Only the user's explicit Finish now runs a `mediaProcessing` foreground service with the progress notification in `design/notifications.md` §5.1. Notification permission is never asked at first launch. Pause under interaction, battery saver or measured severe thermal pressure. At moderate status, predictive thermal pressure paces C3 work by measured lane time; a forecast at or above the severe boundary also pauses it. Search shows its indexed coverage and keeps exact metadata/OCR results useful during partial indexing.

Telemetry is aggregate-only, allocation-free on the hot path and local: the release default level is Full, stored in a bounded 8 MiB area, with no user content recordable by construction. An exporter exists but is off unless configured. One `INTERNET`-declaring module holds all network code; network features degrade and self-heal at runtime rather than through a no-network flavour (`architecture/telemetry.md`, `architecture/generation-providers.md` §2.7). The performance rules in `CLAUDE.md` and the audit in `architecture/performance-audit.md` govern every hot path.

### Modules

`:app`; `:core:` common, model, database, media, imageloading, data, designsystem, ml, preferences, telemetry; `:feature:` all, folders, viewer, editor, search, people, wardrobe, settings, onboarding; `:baselineprofile`, `:benchmark`. Planned and not yet in `settings.gradle.kts`: `:core:generation-remote` (the only `INTERNET` module), `:core:telemetry-android`, `:core:telemetry-otlp`, `:feature:diagnostics`.

## State and accessibility contract

Every surface specifies resting, pressed, selected, focused, optional pointer hover, loading, partial, empty, unavailable, failed, canceled, undo and restored states. Failures retain useful existing content and expose retry at the smallest affected scope.

Touch targets are at least 48dp where applicable, even when chrome is visually small. Large fonts, localized ratios/date labels, RTL, TalkBack, switch access, keyboard, stylus, foldables and predictive back belong in the first slice. Layouts, pointer, keyboard and posture rules for larger windows: `design/adaptive-layouts.md`. Hover supplements visible actions. Use non-color selection indication and contrast checks; subdued must not mean unreadable. Reduced motion and disabled haptics retain full function.

Failure fixtures: partial/revoked grant; SD card removed; corrupt file; huge panorama/200 MP input; no space; source changed externally; killed process during move/export; offline generation; failed model download; index upgrade; face false merge; wrong wardrobe wearer; generated garment distortion. The outcome must stay understandable and recoverable.

## Roadmap and release gates

| Phase | Scope | Gate to proceed |
|---|---|---|
| 0 — measured vertical slice | First run and photo access, All, Folders, Viewer, source access, date navigation, state restoration | Useful visible tiles respond during discovery; benchmark 30k/100k libraries before extra polish |
| 1 — daily gallery | Reversible crop/edit/export, favorites/collections, safe moves, trash/recovery, source diagnostics | No source loss under fault injection; edit/operation recovery after process death; accessible core |
| 2 — local intelligence | EmbeddingGemma search, People corrections, OCR, compare, smart framing/privacy sharing | Core frame performance sustained while indexing; evaluated false matches and correction loops |
| 3 — wardrobe | Confirmed observations, masks, inventory corrections, exact outfits/capsules | Measured owner/item/mask accuracy; useful without generation |
| Experimental generation | Catalog reconstruction, conditioned outfits/try-on, optional eligible handset pack | License, total memory/energy, garment fidelity and real-phone latency verified independently |

Initial midrange targets: warm usable grid p95 <400 ms; cold useful viewport with existing catalog p95 <1 s; known warm folder metadata <150 ms; date target metadata <100 ms. Warm scrolling seeks p95 frame overrun ≤0 ms and <1% missed frames. These targets require ratification on named physical devices; cold decode/first discovery are separate conditions. Proposed non-AI PSS ceilings begin around 180 MiB entry / 250 MiB midrange, subject to actual renderer/format profiling.

Test release/R8 builds with Baseline Profiles, Macrobenchmark, Perfetto, memory/accelerator inspection, thermal/energy measurements and 20-minute interaction loops. The primary test device is a Google Pixel 9 (Tensor G4, 12 GB). Cover 4/6/8/12 GB devices, varied SoCs, 60/90/120 Hz, SD/SAF sources and contemporary Android versions. Compare against specified current competitor builds on identical datasets. A still mock cannot establish touch feel, accessibility, speed or memory management.

## Primary references

1. https://developer.android.com/training/data-storage/shared/media
2. https://developer.android.com/training/data-storage/shared/documents-files
3. https://developer.android.com/about/versions/14/changes/partial-photo-video-access
4. https://github.com/FossifyOrg/Gallery/issues/1092
5. https://blog.google/innovation-and-ai/technology/developers-tools/embeddinggemma-2/
6. https://huggingface.co/litert-community/embeddinggemma-2-text-vision-440m-litert-lm
7. https://support.google.com/photos/answer/17125315
8. https://ente.com/help/photos/getting-started/gallery-mode
9. https://docs.ultralytics.com/datasets/detect/coco/
10. https://docs.ultralytics.com/models/yolo26
11. https://huggingface.co/black-forest-labs/FLUX.2-klein-4B
12. https://huggingface.co/litert-community/Z-Image-Turbo-LiteRT

Detailed evidence, additional papers, model licenses and community links are in `research/`. Decision rationale is in `decisions.md`.


## Final screen-by-screen feature contracts

Screens 1-21 have mocks. Screens 22-23 are contracts without mocks. Flows designed after the mocks (first run, Settings, viewer details, notifications, diagnostics, empty states) are specified in their design docs and indexed with ids in `screen-specs/screen-index.json`.

### 01. All

Browse every accessible source in one stable timeline.

**Required visible features**

- Compact floating All / Folders / Explore dock; distinct AI Search action after an inset divider in the same shell (26 November 2026 amendment); one active destination only; content bottom inset lets final row scroll above dock.
- Compact All title and View options; no redundant search when dock AI Search is present
- Equal 3-column square grid with consistent gutters and discreet dates
- 24 Aug 2026 · Goa, followed by 23 Aug 2026
- Photo → Viewer; selection, Sources and date scrub available

**Behaviour and placement**

- One stable grid; view options reveal density, fit, sort and temporary source lenses.
- Search is global. No AI feed competes with the photos.
- New photos appear behind an explicit update action; Back restores the same photo and offset.

### 02. Date scrub

Find an older moment without fighting the scroll.

**Required visible features**

- Compact floating All / Folders / Explore dock; distinct AI Search action after an inset divider in the same shell (26 November 2026 amendment); one active destination only; content bottom inset lets final row scroll above dock.
- Same All grid and proportions as screen1
- Transient narrow right date rail, finger-clear full date bubble 24 Aug 2026
- Month Aug corresponds to visible August2026 photos
- Date picker accessible through bubble; release keeps visible anchor

**Behaviour and placement**

- The rail appears during scrolling; its date bubble stays clear of the finger.
- Only slow, deliberate rail movement gets weak date attraction. Normal flings remain free.
- A date picker and saved date jumps provide accessible alternatives.

### 03. Selection and organize

Act on a batch without filling the browsing screen with tools.

**Required visible features**

- Back or Cancel; no permanent root dock; preserve one matching Android frame and safe regions.
- 3 selected and exactly 3 checked tiles
- Share / Organize / Trash / More contextual toolbar
- Organize 3 photos sheet
- Add to collection: Keep photos where they are
- Move to folder: Change their storage location

**Behaviour and placement**

- Only selection mode replaces browsing chrome with batch actions.
- Add to collection is virtual; Move to folder changes storage. Selection counts include unloaded items.
- Move flow shows destination and capability-specific behavior; completion has Undo when supported.

### 04. Folders

Know where photos actually live.

**Required visible features**

- Compact floating All / Folders / Explore dock; distinct AI Search action after an inset divider in the same shell (26 November 2026 amendment); one active destination only; content bottom inset lets final row scroll above dock.
- Folders title; physical Folders / virtual Collections distinction
- Equal 2-column folder covers with quiet name/count/source labels
- Per-folder overflow; pin Camera Internal and Goa
- Offline Camera SD card remains listed as unavailable

**Behaviour and placement**

- A folder is a physical source location. A collection is an arrangement without moving files.
- Same-named folders show source/path details. Offline SD folders remain visible as unavailable.
- Folder actions reveal pin, rename display label, exclude and inspect source; exclusions never imply encryption.

### 05. Explore

Find helpful spaces without an AI dashboard.

**Required visible features**

- Compact floating All / Folders / Explore dock; distinct AI Search action after an inset divider in the same shell (26 November 2026 amendment); one active destination only; content bottom inset lets final row scroll above dock.
- Explore and Edit pinned spaces
- People preview Asha/Rohan/Meera; See all
- Wardrobe entry; Items and outfits
- Documents; Collections; Add a space
- Cleanup reachable through Add a space or compact menu

**Behaviour and placement**

- People and Wardrobe are task spaces, not new permanent navigation tabs.
- Pinned spaces are user-editable; unavailable or unconfigured spaces do not produce a dashboard of empty cards.
- Documents, Things, live Collections and Cleanup are discovered through Add a space.

### 06. Semantic search

Find a remembered scene with editable scope.

**Required visible features**

- Back or Cancel; no permanent root dock; preserve one matching Android frame and safe regions.
- Sleek editable query field with clear and image-query button
- Query Asha in a white shirt at the beach
- Editable Asha and Aug2026 scope chips plus Filter
- Indexed photos / Coverage; partial readiness distinct from no results
- Stable 3-column results opening Viewer

**Behaviour and placement**

- Text description and example image search share this entry point.
- Filters edit people, date, source and media type. Exact text/OCR matching sits alongside visual retrieval.
- Coverage opens separate readiness for visual search, text and people. No results distinguishes partial indexing.

### 07. People

Browse conservative, editable face groups.

**Required visible features**

- Back or Cancel; no permanent root dock; preserve one matching Android frame and safe regions.
- People title; search/options
- Review 4 matches entry
- Consistent 2-column person-cover grid
- Names/counts editable through options; reversible grouping controls
- "This is me" is always first and labelled You; options include Indexed folders, the reversible on-device AI folder scope, and Nearby photos, an off-by-default display-only inclusion of visually close photos from the same moments

**Behaviour and placement**

- Names and covers are user editable; identity remains separate from visual similarity.
- The person marked "This is me" stays first, is labelled You, and remains visible with 0 photos rather than disappearing.
- Indexed folders is a reversible per-folder AI scope: off stops new analysis and hides its photos from Search/People/AI; the photos stay in the library and stored vectors are kept for an instant re-add.
- Groups can be reviewed, merged, split or manually tagged when a detector missed a face.
- Nearby photos are evidence-led, display-only inclusions for moments where the person's face was not detected. They carry a quiet mark, are dismissable per photo with Undo, and never write a face, person or cluster assignment; the preference is off by default.
- Corrections are reversible and survive subsequent analysis; no inferred sensitive labels.

### 08. People corrections

Fix identity grouping without silently changing history.

**Required visible features**

- Back or Cancel; no permanent root dock; preserve one matching Android frame and safe regions.
- Review matches; Skip
- Actual two-person source photo; face of Meera selected visibly
- Move to a different person sheet
- Meera cover and Create person option
- Move to Meera; reversible result/Undo in interactive mock

**Behaviour and placement**

- Review one ambiguous observation at a time, with the actual face selected.
- Moving an observation is not merging entire identities. Whole-group merge/split uses its own review.
- Cancel returns to the same candidate; Undo restores the previous assignment.

### 09. Viewer

Enjoy the photograph and reveal useful actions at the subject.

**Required visible features**

- Back or Cancel; no permanent root dock; preserve one matching Android frame and safe regions.
- Large uninterrupted portrait; Back, date/source and overflow
- Share / Edit / Favorite / More
- Contextual selected shirt/object actions Find similar and Add to wardrobe
- Pure viewing restored on context dismissal; tap photo hides chrome

**Behaviour and placement**

- Tap photo to hide chrome. Zoom, swipe and Back preserve the viewing position.
- Point-to-find appears only after selecting an object; dismissing it restores pure viewing.
- More exposes details, copy text, document tools, compare burst, slideshow, wallpaper and file actions.

### 10. Crop

Reframe precisely while keeping creative control.

**Required visible features**

- Back or Cancel; no permanent root dock; preserve one matching Android frame and safe regions.
- Cancel / Frame / Done
- Large crop canvas with complete four handles, thirds lines and dimmed outside
- Frame / Adjust / Markup modes
- Visible Freeform, Original, 1:1, 4:3, More; 4:3 active
- Distinct orientation-swap control
- Straighten 0° with ruler and reset
- Suggest frame opens reviewable Keep everyone / Subject / Composition options
- Done preserves source through edit recipe; Export copy separate

**Behaviour and placement**

- Frame, Adjust and Markup are separate tool modes; controls never fight the canvas.
- Visible Freeform, Original, 1:1 and 4:3; More includes custom ratio, alongside orientation swap and straightening.
- Ratio selection preserves the focal center. More ratios opens 3:2, custom dimensions and pinned presets.
- Suggest frame previews Keep everyone / Subject / Composition. Done keeps the original; Export copy is separate.

### 11. Private share

Remove sensitive details only from the exported copy.

**Required visible features**

- Back or Cancel; no permanent root dock; preserve one matching Android frame and safe regions.
- Share safely
- Group photo: exactly two selected side faces masked; center Asha unmasked
- Hide selected faces toggle ON and Remove location toggle ON
- Changes apply to this shared copy
- More options: quality / size / metadata
- Share copy; masks adjustable before export

**Behaviour and placement**

- The preview makes exactly what will be shared visible. Masks remain adjustable.
- Location and selected redactions apply to a flattened share copy; originals remain available.
- More options holds quality, size and additional metadata choices. Review precedes the system share destination.

### 12. Wardrobe setup

Choose whose clothes and which photos to inspect.

**Required visible features**

- Back or Cancel; no permanent root dock; preserve one matching Android frame and safe regions.
- Your wardrobe / Whose clothes?
- Asha selected, Rohan alternative, Choose manually
- Photos to use: Goa · 86 photos; Change
- Review items before adding them
- Small truthful source examples; Find Asha’s items
- A quiet optional row, Show outfits on you (optional): Add / Skip. It sits below the source examples and never blocks Find Asha’s items

**Behaviour and placement**

- Start with one chosen person or a manual set. Select a source scope before analysis.
- Face recognition consent, optional remote image generation and the optional reference photo are three separate decisions. Add opens the reference picker (screen 22); Skip is remembered and the row then lives only in Settings.
- Dismissing setup leaves ordinary gallery browsing fully usable.

### 13. Wardrobe review

Confirm useful garments before building a wardrobe.

**Required visible features**

- Back or Cancel; no permanent root dock; preserve one matching Android frame and safe regions.
- Review items · 1 of 8
- Linen shirt candidate cutout and reachable actual source
- 24 Aug2026 · Goa / View photo
- Editable candidate name; ownership confirmation
- Add item, Same item, Not mine; Not clothing reachable via alternate menu

**Behaviour and placement**

- Source evidence stays reachable at every candidate. Add is deliberate ownership confirmation.
- Same item opens an existing-item picker; Not mine and Not clothing are separate dismissal reasons.
- Ambiguous people/garments are left for review; they are never silently assigned.

### 14. Wardrobe items

Browse real belongings with two clear local destinations.

**Required visible features**

- Back or Cancel; no permanent root dock; preserve one matching Android frame and safe regions.
- Wardrobe with Items / Outfits local destinations only
- Search / Filter / options quiet and reachable
- Equal 2-column six-cutout grid with names below
- Create outfit; selection tray only during selection
- Item opens detail; Outfits opens saved collage

**Behaviour and placement**

- Items and Outfits are the only persistent local destinations.
- Filters open category, Owned / Borrowed / Retired and source choices; garment labels stay quiet.
- Selection enters a temporary outfit tray. The grid has no permanent builder taking away browsing room.

### 15. Item detail

Keep real source evidence beside optional generated presentation.

**Required visible features**

- Back or Cancel; no permanent root dock; preserve one matching Android frame and safe regions.
- Linen shirt detail with overflow
- Source / Cutout / Studio representations; Cutout selected
- Studio explicitly Optional; generated result labelled
- Seen in 3 photos / View photos and exactly3 source thumbnails
- Use in outfit / Find similar
- Item details: Owned, Tops, Shirt, Linen

**Behaviour and placement**

- Source, Cutout and Studio are distinct representations; Cutout is the default.
- Studio opens generation-method choice and explicit crop-upload review where applicable.
- Generated reconstruction is labelled and linked to sources. Seen in photos is not a claim of wear frequency.

### 16. Outfit builder

Build immediately from faithful cutouts.

**Required visible features**

- Back or Cancel; no permanent root dock; preserve one matching Android frame and safe regions.
- New outfit and Save
- 3 items / Exact cutouts
- Large faithful collage of the same3 items
- Preview with AI optional; Swap jeans / Pin item
- When generation is enabled, the AI row carries the reference chip (Avatar variant) so the choice to show it on you is visible before the sheet
- Tray shows shirt pinned, jeans selected unpinned, sandals pinned; Add item
- Save available without generation

**Behaviour and placement**

- Faithful cutouts make the builder useful immediately, even with generation disabled.
- Select a garment to reveal Pin or Swap; Add opens inventory. Pin rest supports one-piece alternatives.
- Save remains available during optional generation. Cancel or failure preserves the collage and selected items.
- The chip is hidden when generation is off. No reference yet shows the None state only until the user skips it once; after that the row stays plain and the option lives in Generation choice and Settings.

### 17. Saved outfit

Review an exact outfit and choose optional creative preview.

**Required visible features**

- Back or Cancel; no permanent root dock; preserve one matching Android frame and safe regions.
- Beach evening · 3 items · Saved24Aug2026
- Collage / AI preview; Collage active
- Exact same3-item collage and source thumbnail strip
- Edit outfit
- Create a studio preview: Generated image; details may change
- Choose generation method

**Behaviour and placement**

- The exact collage is the saved collage; it is unrelated to the user's reference photo. AI preview is an optional derivative.
- Method selection explains local eligibility or server use; only selected references are sent after explicit choice.
- Generated previews retain a label and source links. Outfit collections expose trip capsule and packing views.

### 18. Sources and recovery

Understand partial access, paused analysis and safe recovery.

**Required visible features**

- Back or Cancel; no permanent root dock; preserve one matching Android frame and safe regions.
- Sources
- Internal storage:142GB available of256GB
- SD card unavailable; photos remain listed
- Photo access:Selected photos / Manage access
- Photo understanding:Paused to keep phone cool;4,200 of8,240 accessible photos / Resume when ready
- Recent file activity; Trash capability-specific recovery
- 3 photos moved to Goa / Undo

**Behaviour and placement**

- Partial permission, unavailable storage and paused analysis are different states.
- Resume is a low priority action; opening photos stays fast while understanding catches up.
- The first full index waits for a charger; afterwards top-ups may use battery above the user threshold. Finish now is the only foreground path and needs a charger during the first index.
- Recent file activity records moves and interrupted operations. Trash reflects the actual source recovery capability.

### 19. Generation choice

Choose how an optional preview is made.

> Note: `design/mocks/19-generation-choice.png` is outdated. It shows only "Only these 3 item cutouts will be uploaded. Your photo library stays on your phone." and has no reference row. The corrected copy and the reference row below win (D20).

**Required visible features**

- Back or Cancel; no permanent root dock; preserve one matching Android frame and safe regions.
- Create preview
- Review exactly3 item cutouts and their names
- Reference row (chip, Row variant) between the cutouts and the method list: avatar, "Show it on you", the line "Using your reference photo" and an include switch. No reference: "Add a reference to see it on you" with Add; the switch is absent
- On this phone unavailable on this device (disabled)
- Use online generation explicit selectable method
- Upload summary, written from the current choices:
  - Included: "These 3 item cutouts and your reference photo will be uploaded to OpenRouter. The rest of your library stays on your phone."
  - Excluded: "Only these 3 item cutouts will be uploaded. Your photo library stays on your phone." (the outdated mock's copy, now valid for this state)
- Result line under the switch: "On you" when included; "Flat-lay" (outfit) or "Ghost mannequin" (single item) when excluded
- Generate preview / Cancel

**Behaviour and placement**

- Only the chosen items and, if included, the reference photo are involved. Original library photos and other library photos are never uploaded. A detailed disclosure (what, to whom, why) is shown once per provider, and again once when the reference is first included for that provider (a new kind of data). Each later request shows only a small, expandable indicator of what is being sent (the chip's sending state and a status line), never a repeated blocking sheet.
- The chip opens the reference sheet (change, retake, add, remove, Manage in Settings > Wardrobe > Reference photo) and returns here with the choice intact.
- Capability states: the model takes garments plus reference: normal. It does not: the reference row shows "This model can't use a reference" and offers Choose another model, Make a flat-lay instead, or Cancel. The app asks; it never drops the reference silently, even with "Switch automatically" on (that setting covers provider failure, not changes to the result).
- Local availability is explicit. Remote generation requires a deliberate method choice and the one-time disclosure. When a provider fails the app asks before switching, unless the user turned on "Switch automatically" (off by default). Queued previews send on Wi-Fi only by default.
- Cancel keeps the saved collage; progress can be dismissed while the gallery remains usable.

### 20. Generated preview

Enjoy a derivative without mistaking it for the real wardrobe.

**Required visible features**

- Back or Cancel; no permanent root dock; preserve one matching Android frame and safe regions.
- Beach evening; Collage / AI preview activeAI
- Generated preview label on derivative
- Details may change. Fit is not guaranteed.
- Source items / View source items; exactly3 correct thumbnails
- For an on-you preview, the details line adds "On you · reference from 12 Mar 2026"; a preview made with an earlier reference says "Made with an earlier reference" with Redo with current
- Save preview and secondary Retry
- Collage returns to exact evidence

**Behaviour and placement**

- Generated image is a visible label, not hidden in an information menu.
- The exact collage and source item details stay one action away. Details may change and fit is not guaranteed.
- Retry is secondary; Save preview creates a derivative without replacing source photos or inventory evidence.
- Retry opens a small sheet with the reference chip (Row variant) so the user can retry with or without their reference. On-you and flat-lay previews keep the same label and source links; the reference is not a source item and is not listed among them.

### 21. Duplicate review

Review copies without confusing similarity with identity.

**Required visible features**

- Back or Cancel; no permanent root dock; preserve one matching Android frame and safe regions.
- Review copies: Exact copies / Similar shots distinct
- Set1 of6
- Exactly identical portrait in two source locations
- Camera · Internal selectedKeep, Downloads · Internal Copy
- Both3.8MB,3024×4032,24Aug2026,6:27pm
- Choose which file to keep
- Move1 copy to trash / Skip

**Behaviour and placement**

- Exact copies and Similar shots have distinct review modes; visual similarity never means safe deletion.
- The two source locations and chosen keeper are visible together. Review precedes trash.
- The product checks actual content and source capabilities; this mock does not demonstrate a duplicate algorithm.

### 22. Reference picker

Choose or take the photos used to show outfits on you.

> No mock yet. This contract is the source until one is drawn.

**Required visible features**

- Back or Cancel; no permanent root dock; preserve one matching Android frame and safe regions.
- Your reference; one-line purpose: "Used only when you choose to see an outfit on you."
- Suggested for you: up to six photos from the user's own face group, two groups (Full body, Face close-up), each tile with a reason line and a quality badge
- Choose from gallery; Take a photo (opens the framing card first)
- Selected slots: Full body (required), Face close-up, Second angle (optional); Replace and Remove per slot
- Gentle fixes per result: Crop to you, Retake, Use anyway
- Done (primary, enabled once a usable full-body photo is chosen)

**Behaviour and placement**

- Reached from screen 12, the reference chip sheet and Settings; returns to the caller with its state intact.
- Suggestions need face-recognition consent; without it the screen opens on the gallery browse and says why suggestions are absent.
- Quality checks run after the tiles appear; gestures never wait for them.
- Taking a photo saves to app-private storage, not the gallery.

### 23. Settings > Wardrobe > Reference photo

Manage the reference and its defaults in one place.

> No mock yet. This contract is the source until one is drawn.

**Required visible features**

- Back; Reference photo
- Slots with thumbnails: Full body, Face close-up, Second angle; Replace / Remove each; Add
- Include in previews by default (switch; on when a usable reference exists)
- Suggest updating after: Never / 6 / 12 / 24 months
- What gets uploaded: opens the disclosure summary (reference photo plus garment cutouts, only when included)
- Stored privately on this phone, encrypted, not backed up; Remove reference and, separately, "Also delete previews made on you"

**Behaviour and placement**

- A child of Settings > Wardrobe next to Image generation; reachable from the reference sheet with Manage in settings.
- No reference yet: one empty state with Add; nothing else is shown.
- Remove is separately confirmed and has Undo.
