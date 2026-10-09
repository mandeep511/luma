# Wardrobe & outfits research — 7 October 2026

## Product thesis

A gallery has a unique advantage over a dedicated closet app: the work of photographing the wardrobe has partly happened already. The winning feature is **a wardrobe that assembles from photos you already took**, with truthful, effortless correction. Image generation is a presentation option, not the data foundation. Every garment and outfit retains its real photographic evidence.

Wardrobe is an optional space inside Explore, pinned only after activation. It should not become an always-present top-level tab competing with All and Folders. Initial discovery is explicitly started by the user; no surprise face-based clothing inventory.

## Competitive reality — this base concept already exists

Google Photos already documents Wardrobe: identifying clothes from the photo library, item categories, saved outfits and virtual try-on. It requires Face Groups and selecting oneself; rollout eligibility includes India, Brazil and US, and more than 1,000 self photos unless AI Pro/Ultra subscribed. Its documented build scans the last four years. Therefore automatic gallery-derived wardrobe and try-on are **not original feature inventions**. Official current source: https://support.google.com/photos/answer/17125315

Our proposed differentiation needs to be practical: start from a handful of selected photos, manual mode without face identity, user-chosen history/folders, local control, explicit evidence and synthetic provenance, easy merge/split corrections, exact-pixel collages before generation, traditional-clothing coverage, and pin-and-swap/capsule planning. The Google help article does not establish whether its implementation lacks all these capabilities; these are intended product advantages to validate through hands-on comparison, not asserted competitor defects.

## Real pains, evidence, and implications

| Observed pain | Evidence | Product implication |
|---|---|---|
| Entering every item feels like homework | Reddit users discuss batching photography and adding details later; one Whering thread describes photographing compartment by compartment | Seed from existing photos; first session should deliver a usable small wardrobe without requiring total inventory |
| Background removal and photo import consume effort | Reddit closet-app comparison and background-removal thread | Extract candidates automatically; expose tiny direct mask correction instead of modal metadata forms |
| AI alters color, cuts, or garment details | Acloset Play Store user reviews explicitly complain about altered bottoms and wrong colors | Default to photographic cutout; synthetic catalog image is optional and visibly labeled |
| Users need visual arrangement and type sorting | Reddit manual-wardrobe thread complains about automatic upload-order placement | Stable user ordering, category sorting, saved visual collections; never reorder silently after indexing |
| Outfit combinations provide value even without stylist AI | Long-term Reddit Stylebook users describe outfit tracking/planning | Ship exact-item collage and real outfit history before generative try-on |
| Promotional replies contaminate recommendation threads | Recent Reddit wardrobe-app thread itself calls out suspicious delayed bot endorsements | Treat anecdotes as qualitative needs, not comparative rankings or prevalence evidence |

These are individual anecdotes and reviews, not representative measurement. Technical recommendations below are grounded in official papers/docs; forum material only motivates user needs.

Sources:
- https://www.reddit.com/r/femalefashionadvice/comments/fejcyo/
- https://www.reddit.com/r/whering/comments/1tvwg0l/anyone_intimidated_by_uploading_all_their_items/
- https://www.reddit.com/r/femalefashionadvice/comments/n4ubfn/a_quick_review_of_every_virtual_closet_app_my/
- https://www.reddit.com/r/capsulewardrobe/comments/1aiyqhj/remove_background/
- https://play.google.com/store/apps/details?hl=en_CA&id=com.looko.acloset
- https://www.reddit.com/r/femalefashionadvice/comments/1pt21gi/digital_wardrobe_tracking_without_an_app/
- https://www.reddit.com/r/femalefashionadvice/comments/17d9if9/what_ive_learned_after_2100_days_of_using_a/
- https://www.reddit.com/r/femalefashionadvice/comments/1s242ng/digital_wardrobe_apps/

## Required distinctions before engineering

1. **YOLO is an architecture family, not automatically a face or garment recognizer.** Standard COCO class lists contain person and a few accessories; there are no general shirt, trousers, or face classes. Use garment-specialized weights/training and face-specialized detection. https://docs.ultralytics.com/datasets/detect/coco/
2. **Semantic similarity is different from identity.** EmbeddingGemma 2 unifies text/image/audio/video retrieval. Its documented role does not establish biometric face recognition or exact garment-instance identification. Use it for candidate retrieval and description search; dedicated identity embeddings and garment verification are separate. https://ai.google.dev/gemma/docs/embeddinggemma/model_card_2 ; https://arxiv.org/abs/1801.07698
3. **A person bounding box does not attribute garments reliably.** Intersecting boxes can put a friend's clothes into the user's closet. Associate face→person instance using geometry/pose, then garments→that person's mask/body parts; abstain on overlaps, mirrors, crowds, or occlusion. This association pipeline is a proposed implementation requiring evaluation.
4. **A worn garment cutout is not a ghost mannequin image.** Removing background preserves visible pixels; reconstructing hidden sleeves, backs, drape, or a flat garment is an inverse virtual try-on problem. TEMU-VTOFF explicitly studies product-style extraction from worn clothing. Hidden regions are unobserved, so the result is a synthetic interpretation. https://arxiv.org/abs/2505.21062
5. **Ordinary text-to-image generation is not virtual try-on.** Reference conditioning, masks and spatial control are needed to preserve actual items. IDM-VTON studies garment-detail fidelity; CatVTON provides an efficiency reference, but its GPU-oriented published memory requirement is not proof of practical phone deployment. Both repositories describe noncommercial licensing; neither is a ready default commercial dependency. https://github.com/yisol/IDM-VTON ; https://github.com/Zheng-Chong/CatVTON/
6. **Dataset coverage matters.** DeepFashion2's 13 categories provide useful clothing-instance masks, landmarks and retrieval pairs, but do not cover a complete Indian/global wardrobe (for example footwear and traditional clothing need additional coverage). Avoid forcing a sari, dupatta or kurta into a visually misleading Western category. https://github.com/switchablenorms/DeepFashion2

## Wardrobe discovery flow

**Entry:** a small Create wardrobe action under Collections. Explain in plain language: select yourself or manually select photos; the app will suggest clothes seen in those photos. Existing People clustering may nominate a face, but never assumes which person is the user. Multi-profile wardrobes are optional later. Manual mode must work without face indexing.

**Scope:** choose folders and time range; default to recent camera photos rather than every downloaded image. Exclude locked/hidden folders by default. Offer local discovery separately from cloud generation. A fashion inspiration screenshot is not evidence of ownership; it becomes an explicitly labeled inspiration item only when requested.

**First useful result:** deliver a small candidate tray incrementally. Each tile shows a truthful cropped garment and a tiny source image when selected. Actions: Add, Same as…, Not mine, Not clothing. The user can add a batch, but uncertain person attribution is held back. Don't demand brand, size, price, tags, or laundry state during onboarding.

**After activation:** a quiet badge inside Wardrobe says “3 possible additions,” not an interrupting notification. Reviewing is optional. No automatic assertion that every visible garment is owned or still available.

**Identity corrections:** Not mine changes the attribution relationship and preserves a negative constraint; it must not delete the photo or rename the face cluster. A face-cluster merge should flag affected wardrobe candidates for reevaluation while leaving user-confirmed items intact.

## Data foundation and deduplication

Maintain separate entities: SourceAsset, PersonInstance, GarmentObservation (mask/crop/category/confidence/model version), WardrobeItem (user-confirmed inventory identity), Outfit (set of item IDs), OutfitObservation (real photo evidence), GeneratedRender (derived image and settings). One item can have many observations. Deleting a render is not deleting the item; removing a wardrobe item is not deleting source photos.

Exact file hashes deduplicate media, not clothes. Garment matching combines masked visual embeddings, category, texture/logo cues, and color-normalization information. EmbeddingGemma 2 is useful for semantic candidate retrieval, but two plain black shirts are not proven identical. Use a conservative same-item suggestion and one-tap “different items” constraints. Never merge clothes solely from color or co-occurrence. Version the index and retain user constraints across rebuilds.

Prefer a multi-observation item card: front, back, and worn views can expose distinguishing details. Picking the clearest source automatically is useful, but the user can pin a cover. Do not hallucinate the back of a garment into its inventory truth. Distinguish “seen together in photo” from “matches well together” and “worn on a date” from “owned now.” A borrowed or sold garment can be labeled without deleting its memories.

## Source-truth visual design

Three representations, with clear provenance:
- **Original:** photographic source crop or full photo, always available.
- **Cutout:** only visible source pixels with editable mask; default wardrobe cover.
- **Studio preview:** optional generated flat-lay/ghost-man mannequin image, marked generated. Offer press-and-hold comparison with source. The label remains visible when sharing an interpretation.

Item detail prioritizes image and “Use in outfit.” Secondary reveal contains source photos, edit mask, category/color, merge/split, owned/borrowed/retired state. Source chips make verification fast. Mask refinement uses add/remove strokes and a magnified touch loupe; a single undo stream and reset prevent dead ends. Generative controls only appear after choosing Studio preview or Preview outfit.

## Outfit composition: make exact pixels useful first

The outfit builder opens a clean canvas with a bottom item tray. Slot-based selection (top, bottom, shoes, layer, accessory) is available without constraining dresses, traditional combinations, or user-defined layers. Chips at the tray edge switch categories; search is inside the tray. One-hand tap placement is the primary operation; dragging is an optional refinement.

An outfit is a reusable set of real inventory IDs, with an exact-cutout collage available instantly. Swap one selected piece without rebuilding the outfit; pin the rest. A save action accepts a title/collection optionally rather than blocking on forms. “Seen together” opens actual photos wearing those pieces. This is evidence, not an AI approximation.

Generation runs as an optional preview action. Keep the exact collage onscreen while it processes. A user can choose neutral mannequin or their separately consented reference image. Synthetic appearance does not predict fit, body measurements, physical drape, warmth or availability. Failed/canceled/offline generation leaves the exact outfit usable. Preserve selection and allow continuing to another outfit.

## Creative proposals ranked by benefit and cost

All following ideas are product hypotheses; user testing and device benchmarks are required.

| Priority | Idea | Benefit | Cost / dependency | Unobtrusive placement |
|---|---|---|---|---|
| P0 | Wardrobe from existing memories | Removes setup burden | High: attribution + garment masks + review | Opt-in Collection |
| P0 | Item evidence timeline | See exactly how a piece looked and what it was worn with | Medium after identity matching | Item detail source strip |
| P0 | One-piece swap, rest pinned | Makes outfit exploration useful immediately | Low/medium: exact collage | Selected item action |
| P0 | Same-item / different-item correction | Prevents dozens of duplicate black-shirt cards | Medium | Candidate sheet |
| P1 | “Build around this” | Suggest three outfits using selected piece and only confirmed items | Medium: retrieval/rules initially | Item action |
| P1 | “Find my version” | Map an inspiration outfit to similar items already owned | Medium/high; semantic retrieval + category matching | Share-to-wardrobe or search |
| P1 | Trip capsule | Pick outfits, deduplicate packing items, show reusable combinations | Low/medium without weather | Outfit Collection action |
| P1 | Outfit archaeology | “What did I wear to that wedding?” finds real look, then resolves its items | Medium: timeline/search + attribution | Search results to Wardrobe |
| P1 | Missing evidence helper | Ask for one clear photo only when a garment is heavily occluded | Medium | Item source-quality hint |
| P1 | Compatibility by lived history | “You wore this with…” helps rediscover actual combinations | Medium; real observation graph | Item detail |
| P2 | Optional availability states | Exclude laundry/borrowed/retired pieces from suggestions | Low, requires user upkeep | Item secondary actions |
| P2 | Studio preview | Gorgeous catalog presentation | High fidelity/compute/license risk | Item display mode |
| P2 | Personal virtual try-on | Visualize a combination on a chosen reference | Very high; fidelity, pose, memory | Outfit preview |
| P2 | Forgotten-piece resurfacing | “Not seen in recent photos” helps rotation | Medium; absence is not proof of non-use | Wardrobe filter, no guilt nudges |

Do not lead with wear counts or cost-per-wear inferred from gallery: people don't photograph every wearing, and a photo can be captured or imported long after the event. Label observed dates precisely. Do not automatically recommend purchases, infer gender, judge bodies, or infer clothing ownership from strangers.

## Performance, states and consent

Discovery is incremental and resumable; metadata and cached thumbnails render without models loaded. Index only candidate photos containing the selected person or manually supplied images, then load garment segmentation in a bounded worker. Persist masks/crops/embeddings, avoiding inference during scrolling. Yield under thermal pressure and pause while crop/edit interactions run. Prefer a small first batch over waiting for the whole library. Quantization success is measured against garment/color/detail correctness as well as speed; LoRA fine-tuning is not a guaranteed repair for quantization degradation.

States: not activated → scope chosen → scanning with useful partial results → candidates ready → confirmed wardrobe. Errors expose retry on only affected assets, not a global rescan. Show paused reason (battery/heat), missing model download, permission reduction, unavailable SD card, missing source, and empty candidates. A missing source preserves cached item and notes its evidence is unavailable. Stopping discovery or clearing AI data must not remove photos.

Cloud generation uses an explicit preview of uploads: only selected garment crops/reference image, plus provider and cost if relevant. Generation consent is separate from local face/wardrobe indexing. Faces not needed for a neutral mannequin should be removed from uploads. Biometric embeddings remain local, encrypted, and purgeable; never send the entire library for a style suggestion. Store a reproducible generation record and derived provenance; don’t insert generated images back into discovery as evidence of clothing ownership.

## Validation gates

Evaluate separate quantities: self attribution precision, mask quality, exact-item merge precision/recall, category coverage, garment color/logo/shape preservation, reviewer effort, memory, energy, thermal behavior, and latency by phone tier. Test crowd photos, mirrors, children, twins, loose layers, dark clothes, patterned garments, sari/dupatta/kurta, borrowed outfits, old source deletion, and external-storage loss. Default abstention is better than confidently importing someone else's garment. Require high precision before automatically suggesting same-item merges; threshold values must come from a labeled evaluation set, not intuition.

Compare first usable wardrobe time and corrections per confirmed item against photographing items manually. A stunning render that changes a shirt is a failure. A fast exact collage is a useful successful result even without generation.
