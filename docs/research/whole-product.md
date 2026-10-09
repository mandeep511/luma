# Whole-product research: a gallery that earns trust and feels immediate

Research date: 7 October 2026. This is a holistic product proposal, not a measured performance claim or an implementation. Sources are current where available; forum reports are anecdotes, not prevalence statistics. Specialist studies own models, All, folder mechanics, wardrobe, viewer/editing and Android implementation.

## Product thesis

**Every image is within reach; every action feels deliberate; intelligence quietly shortens the journey.**

Competing on the number of AI features is weak. A better product unites the reliability of a serious local file tool, the pleasure of a crafted photographic instrument, and the usefulness of a visual personal index. Its signature should be *continuity*: moving between time, folders, people, objects and editing never loses the photo, position, selection or user's understanding of where the original lives.

The ambition to beat kernels should translate into device-specific frame, latency, thermal and memory budgets. A gallery cannot outperform a Linux kernel in any meaningful like-for-like comparison. The compelling promise is observable: browsing remains responsive while 100,000 items are indexed, opening does not wait for AI, and the UI does not surprise users with moved, missing or overwritten files.

## Evidence-backed unmet needs

| Evidence | Product implication | Priority |
|---|---|---|
| Fossify issue #1092 reports a 30,000-image library split across hundreds of folders becoming unresponsive, including after refresh. This is an open report, not proof of root cause. [1] | A visible tile must be tappable before a full inventory finishes. Refresh is a delta update; never replace the current screen with a blocking scan. Include large hierarchical libraries in release gates. | P0 |
| Aves FAQ distinguishes metadata dates from weak filesystem dates and explains hidden paths, `.nomedia`, stale MediaStore entries and unsupported decoding. [2] | Missing-media diagnosis must be a real user feature. Preserve date provenance, expose scan scope, and distinguish inaccessible, missing and unsupported files. | P0 |
| A Reddit request wants albums without moving or copying files, and objects to unwanted AI. [3] | Separate physical **Folders** from virtual **Collections**. Intelligence can be off without degrading the gallery. Never require an AI onboarding ceremony. | P0 |
| Reddit users describe confusion about cloud deletion also deleting local images. [4] | Show storage location and exact deletion scope in the relevant action. Avoid importing cloud-account semantics into a local gallery. | P0 |
| Fossify reports/request threads cover same-timestamp ordering, changed dates on moving, and edit-original overwrite. [5][6][7] | Stable sort tie-breaks, predictable date handling and explicit save-copy/version semantics are craft fundamentals. | P0 |
| Android forums historically report slow opening and late thumbnails, while current GitHub reports show this remains relevant. [1][8] | Optimize useful pixels and input responsiveness, not splash animations. Historical forum reports are background only. | P0 |
| Reddit requests local OCR and people/object search. [9][10] | Exact text retrieval and private people browsing solve concrete daily needs, not just demo appeal. | P1 |

A crucial competitive correction: **Ente already has an account-free local gallery mode with on-device faces and natural-language search**, so those features alone are not a differentiator. Its current getting-started documentation says favorites, Ente albums, archive/hide and organization require an account. Its two gallery documentation pages disagree about preserving indexes on sign-up; do not repeat an unqualified persistence claim. [11]

**Google Photos already documents a wardrobe**: clothing cataloguing from a self face group, item organization, outfits and virtual try-on, with current rollout and eligibility limits. This directly overlaps the brief. Distinguish through local-first operation, manual control, transparent extraction, low-friction entry and original-photo provenance; do not claim invention. [12]

## Coherent information architecture

Use three durable destinations plus a separate AI Search action:

1. **All**: photos and videos across permitted connected sources. A stable chronology, scroll/date instrument and density control. This is the default and never becomes an algorithmic feed.
2. **Folders**: physical source locations; pinned folders, nesting and storage roots. Distinguish folders with identical names by secondary parent/storage label. Virtual collections appear in their own clearly labelled shelf rather than pretending to be directories.
3. **Explore**: user-pinned task spaces: people, wardrobe, receipts/documents, trips and saved searches. Empty modules are not promoted. A user can pin only what matters; the app ships without a wall of AI cards.

**AI Search** is a circular action beside the root dock that opens a full-screen search surface, not a chatbot tab. Suggestions reveal people and things only after indexing becomes useful. Three destinations keep permanent chrome minimal; wardrobe is never a primary tab.

**Folders ≠ Collections ≠ Spaces.** Folder operations affect storage. A collection is references and filters, no duplicate originals. A space is a task-oriented presentation over collections: wardrobe items/outfits, documents, trips. This distinction is explained once with plain copy and then expressed through consistent menus: **Move file**, **Add to collection**, **Open in wardrobe**.

## Progressive disclosure rules

- Resting grid: photography, date and navigation. No AI sparkle badges on every image.
- Selection: the existing chrome becomes a selection toolbar. Primary actions: share, add, delete. Move/copy and more remain reachable. Show item count and whether a collapsed stack has more members.
- Viewer: photo dominates. A compact action shelf carries share, edit, favorite, more; intelligence appears as a **Find similar** or **Use** action when relevant, with explicit task names.
- Editing: contextual tools and live preview, with an always-understandable save action. Crop ratio and lock state belong inside crop mode.
- Spaces: functional modules, not an endless discovery feed. User chooses which to pin.
- Hover exists for mouse/stylus previews and desktop mode, but no essential action is hover-only. Long press, keyboard focus and accessibility actions expose the same capabilities.
- Utility sheet: recover missing media, indexing, storage, privacy, trash, metadata repair. These are not equal-weight home-screen tiles.

## Original cross-surface opportunities

These proposals are hypotheses to validate, not claims that no competitor offers them.

### 1. The thread: never lose what you were doing — P0

Open a photo from All, inspect its people or folder, compare a similar image, then Back restores the original scroll anchor and query. Selections survive allowed navigation. A discreet breadcrumb explains the current filtered context. Edited derivatives remain connected to the original and restore correctly after process death. This single design system delivers more perceived polish than dozens of disconnected screens.

### 2. Source lens and rescue map — P0

The All filter sheet shows sources and health: Camera, WhatsApp, SD card, user-granted folders, and excluded paths. A missing photo workflow answers four questions: is it filtered, hidden, denied or genuinely absent? An unmounted SD card creates an offline source state, not a scary deletion or permanently broken thumbnail. **All means all media the app is authorized to access**, not arbitrary private app sandboxes. Respect hidden/vault scope unless explicitly included; never expose private media through semantic search or a thumbnail cache.

### 3. A working memory for screenshots — P1

Screenshot/document search combines OCR and visual similarity. Find the address someone sent, a booking QR, a serial number, the board from a meeting. Viewer actions are contextual and modest: Copy text, Open link, Show QR. Exact extracted text must remain inspectable; inferred document titles must be labelled suggestions. A small **Keep until...** user reminder can live in a document Space, but no model should invent legal/medical/financial facts or expiry dates. Sensitive extraction stays local. QR/link opening requires a deliberate action rather than background navigation.

### 4. Compare before choosing — P1

A burst or near-duplicate set opens as an anchored comparison session: synchronized zoom, face-detail comparison and a clear top pick. Image differences are user-visible. Blur/exposure/eye-open cues can assist but must not define personal aesthetic worth. Same-content duplicates, near-duplicates and visually similar images are different categories. Exact duplicate cleanup uses byte hashes; semantic embeddings cannot establish safe deletion. Never silently select every similar photo for deletion.

### 5. Share with intention — P1

Before export, offer a small useful privacy panel: remove location, omit filenames when possible, redact selected faces/visible text and choose size/format. Defaults are understandable and retained. Face detection suggests regions but user checks the preview; it is not a promise to find every sensitive detail. Compare original/export side by side. Preserve originals and do not alter source metadata when sharing. A temporary **Show only these** viewing session gives someone your phone without casually exposing the full library; describe this as constrained in-app browsing, not OS security.

### 6. Object journeys — P2

Tap a selected detected object, then Find this in my photos. Retrieve your bicycle across trips, a pet across years or the same garment in different photos. Allow an object to be named and pinned in Spaces. Association to a photo and person is evidence-backed, not automatic ownership inference. Bounding boxes enable region retrieval; embeddings shortlist; user confirmation turns a repeated object into a trusted entity. General embeddings are not face-recognition embeddings and visual similarity is not object identity.

### 7. Search that becomes a useful collection — P1

Start with 'beach sunset with Anya', refine through visible chips (person/date/folder/type), then save as a collection. Deterministic filters and semantic ranking remain separate. When the user edits the query, chips update transparently rather than being silently ignored. No-result state shows broadenable constraints and indexing coverage, not fabricated confidence. A search can run before full indexing and explicitly say **Searching 8,420 of 21,000 photos**. User correction should improve cluster assignments and saved rules without pretending to retrain a foundation model.

### 8. Wardrobe as an honest inventory — P2

Treat extracted items as candidates with **Seen in 6 photos** and original crops. Do not assert ownership from a photo, rental or friend's outfit. Deduplicate garments using evidence plus manual merge/split. Generated ghost-mannequin outputs are styled reconstructions, never the canonical factual garment. Catalog original segmentation/crop first; regeneration cannot fabricate unseen backs, logos or patterns as verified detail. Outfit mood boards work without generation. This creates a useful feature on modest devices before costly synthesis. Wardrobe outputs stay in a generated/derived Space and appear in All only if explicitly exported, avoiding self-indexing pollution.

### 9. Finite review instead of guilt-based decluttering — P2

A review session offers a bounded set such as ten duplicate groups and an achievable endpoint. Keep/move/archive/delete remain distinguishable and undoable. No red storage-pressure theatrics, streak punishment, preselected mass deletion or reminders the user did not request. An old screenshot can be important evidence; age is not proof of disposability.

## Performance and trust are product features

Browsing has absolute priority over indexing. AI is resumable background work with coverage status and pause controls, never a prerequisite for opening a folder. Start with recent/selected photos; expand when charging/idle under thermal constraints. Do not keep detection, search embedding, face embedding and generation models all resident. Generative jobs require capability gating and a truthful progress/cancel state.

Use a stable media identity, persistent local index, thumbnail size classes, visible-window work, cancelable decode, prefetch bounded by direction/velocity and a memory budget that includes native/GPU allocations. Stable item keys preserve position across changes. Tall panoramas, huge RAWs, videos, motion photos, malformed files and inaccessible sources must not take down the grid. Reference specialist Android work for implementation details and quantitative targets.

The benchmark suite should cover 1k/10k/100k mixed assets, hundreds/thousands of folders, SD card/SAF roots, low memory, thermal throttling, cold launch, repeated entry, long fling, rapid reversal, zoom, edit/share/move and interruption. Record frame percentiles, dropped-frame distribution, time-to-interactive, useful-thumbnail arrival, input latency, peak RSS/native/GPU allocation, battery/thermal outcomes and index throughput. Smoothness is verified on actual low/mid/high devices; an attractive mock is not proof.

Avoid needless real-time blur and full-screen shaders as default decoration. Motion should describe causality and retain spatial context. Strong typography, excellent photography, consistent light, spacing and micro-interaction timing can make restrained surfaces feel premium. Reduced motion uses direct transitions, date jumps do not force animated long journeys, and haptics have an off setting.

## Accessibility and states

At least 48dp interaction targets can surround visibly smaller controls; calm visual chrome must not shrink motor-accessible areas. [13] Text contrast, scalable type, TalkBack labels/order, selected/unselected semantics and logical keyboard focus belong in first implementation. Photo alt descriptions are explicitly AI-generated when applicable and can be disabled; a generated description must not declare uncertain identities.

Every important feature requires resting, pressed, focused, disabled, permission-limited, loading, partial-result, empty, failed, offline, canceled, undo and process-restored states. Do not replace an existing photo with a spinner while editing; keep the current preview until new pixels are ready. Crop snapping must remain optional and disengage predictably; precision controls supplement gestures.

## Phasing and hard priorities

**Phase 0 — Instrumented vertical slice:** All + Folders + Viewer, date scrub, source coverage, stable Back restoration, limited-permission flow. Test huge libraries before ornamental detail. Acceptance: no blocking complete scan, no lost position, visible controls always respond.

**Phase 1 — Credible daily gallery:** non-destructive crop/edit/export, collections, favorites, trash/undo, safe moves/copies and diagnostics; full accessibility. Acceptance: operations survive permission interruption, revoked access, process death and SD unmount without data loss.

**Phase 2 — Quiet local intelligence:** validated image/text retrieval, people clustering with manual merge/split, OCR, comparison and privacy export. Acceptance: core gallery remains excellent with all AI disabled; indexing does not harm interaction; measurable false matches and correction handling.

**Phase 3 — Wardrobe/object Spaces:** local candidate extraction and evidence-backed item management; outfit collages first. Generation is experimental/capability-gated after real-device latency, memory, fidelity and licensing validation. Acceptance: item fidelity beats a decorative hallucination; missing/unavailable synthesis never blocks the wardrobe.

**Defer:** default chat assistant, autonomous organization/mass deletion, always-on full-library generation, social feed, compulsory cloud account, infinite memory-feed promotions, elaborate default home dashboard. These add surface area and background cost before trust is earned.

## Sources

[1] Current large-library responsiveness report: https://github.com/FossifyOrg/Gallery/issues/1092 (opened 9 July 2026; fetched full issue).

[2] Current Aves FAQ (edited 22 September 2026): https://github.com/deckerst/aves/wiki/FAQ .

[3] Reddit album and unwanted-AI request (search retrieved; direct page unavailable): https://www.reddit.com/r/androidapps/comments/1wcpnwo/photo_gallery_with_albums_and_no_ai/ .

[4] Reddit local/cloud deletion confusion: https://www.reddit.com/r/androidapps/comments/1eh5pp6/ and https://www.reddit.com/r/androidapps/comments/1vn6htw/how_to_disconnect_google_photos_from_other/ .

[5] Same-date stable ordering request: https://github.com/FossifyOrg/Gallery/issues/1112 .

[6] Date change after moving report: https://github.com/FossifyOrg/Gallery/issues/140 .

[7] Edit overwrite report: https://github.com/FossifyOrg/Gallery/issues/793 .

[8] Historical Android user forums, context rather than current-device benchmarks: https://xdaforums.com/t/q-slow-gallery.2012658/ and https://forums.androidcentral.com/threads/gallery-app-very-slow.749102/ .

[9] Offline OCR/feature request: https://www.reddit.com/r/androidapps/comments/1uklq14/samsung_gallery_alternative/ .

[10] Offline people search discussion: https://www.reddit.com/r/androidapps/comments/1wgsgtu/gallery_app_with_best_face_search/ .

[11] Ente current primary gallery-mode description: https://ente.com/help/photos/getting-started/gallery-mode ; compare FAQ https://ente.com/help/photos/faq/gallery-mode ; on-device pipeline statement https://ente.com/help/photos/features/search-and-discovery/machine-learning .

[12] Google Photos current official wardrobe documentation: https://support.google.com/photos/answer/17125315 . Eligibility/rollout may change; no availability claim for a specific account.

[13] Android accessibility primary guidance: https://support.google.com/accessibility/android/answer/7101858 and https://developer.android.com/guide/topics/ui/accessibility/ .
