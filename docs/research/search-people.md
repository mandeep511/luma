# Search, People and live collections — specialist research

Research date: 7 October 2026. This is a proposal and acceptance plan, not measured production performance. Sources distinguish documented capabilities from anecdotal user reports. Read alongside the original brief and Android architecture report.

## Product thesis

The most valuable AI is a precise route to an existing photo. Let people describe a memory, point at a detail, or choose a person; return useful media with understandable reasons and preserve control when the model is uncertain. Search should feel like a small extension of browsing, not an assistant conversation.

Three layers matter: instant deterministic retrieval (date, file, folder, chosen person labels), exact text inside images (OCR), and approximate visual meaning (EmbeddingGemma 2). Never let a semantic result displace a strong exact match for a receipt number. Never interpret a text embedding as proof of a person's identity.

## Verified model correction

The requested model exists: official Google documentation now identifies **EmbeddingGemma 2**, announced **6 October 2026**, as a 740M multimodal model mapping text, images, audio and video into a shared 768-dimensional space. This is distinct from older text-only EmbeddingGemma and API-based Gemini Embedding 2. Official material also describes Matryoshka output sizes including 128/256/512/768 dimensions. Adopt it for full-image, selected-region and text retrieval, subject to export, quantization, quality and actual Android measurements. A launch-day announcement is not evidence of performance across midrange devices. [S1–S4]

Face detection requires a separate trained face detector; generic object detection weights need not detect faces. Person identity needs an **identity-trained face embedding** pipeline with alignment, quality gating and licensed weights. EmbeddingGemma semantic similarity can help retrieve clothing or scenes but must not become face identity clustering. Google's ML Kit explicitly says its face detection API does not recognize people. Immich documents detector → crop → separate facial-recognition model → indexed face embeddings. [S5–S6]

## What users demonstrably struggle with

| Evidence | Pain | Product response |
|---|---|---|
| Google Photos Reddit reports: groups missing, same person fragmented, two similar people merged, corrections seemingly ignored | Users cannot understand or repair indexing | Persistent face corrections; visible coverage; a separate low-confidence queue |
| Google Photos official help states merges cannot be undone; turning face groups off deletes groups, models and labels | A settings toggle or innocent merge loses work | Pause analysis and delete identity index are different commands; durable reversible merge log |
| Immich GitHub requests for splitting people and improving merge workflows | Large mistaken clusters are expensive to curate | Face-level split, batch assignment, original-cluster rollback and uncertain candidate review |
| Android Central/Samsung users report previously functional OCR search ceasing to work | An empty search looks indistinguishable from broken indexing | Exact-text coverage status; script-pack availability; original-image recheck |
| Imprint OSS Android project combines semantic retrieval, OCR and face clustering | Local hybrid search is plausible, not sufficient proof of robustness | Examine implementation ideas; build independent performance and accuracy tests |

These reports establish problem examples, not representative prevalence or controlled comparisons. [S7–S12]

## Prioritized feature matrix

P0 = credible first release; P1 = next layer after retrieval correctness; P2 = research with explicit quality gate.

| Priority | Feature and placement | Why it earns its place | Execution and restraint |
|---|---|---|---|
| P0 | Universal search, the AI Search circle beside the root dock on All/Folders/Explore | No hidden alternate entry point | Search sheet initially offers recent queries, People and dates; keyboard has clear focus |
| P0 | Natural-language image retrieval | “The bicycle beside a blue door” is easier than remembering filenames | Embed query; retrieve image vectors; rank approximate matches; no fictional captions |
| P0 | Exact words and numbers inside media | Receipts, exam notes, addresses and screenshots | OCR + full-text index; highlight matching text on detail; quote mode exposes literal matching |
| P0 | Person/date/folder/type filters | “Asha, beach, October, not screenshots” needs constraints | Structured chips; AND across chip types, OR within one multi-value type; visible semantics |
| P0 | People grouping with correction | Stable named groups turn scattered photos into a usable collection | Separate face identity model, reversible merge/split, private local labels |
| P0 | Search coverage and indexing controls | No more waiting blindly | Quiet status under search only when partial; details show text/vision/people separately |
| P0 | Similar to this photo | Search without naming the visual concept | Viewer action produces results with source thumbnail; exclude source; include originals on request |
| P1 | Point-to-find an object | The handbag in a busy photo is the target, not the scene | Tap recognized region or drag a crop; crop embedding; visible source outline; detector optional |
| P1 | Save a live search | A “family at the beach” collection updates without moving files | Save query definition, not copied photos; manual inclusions/exclusions are separate overrides |
| P1 | Best of this moment, person-aware | A technically sharp frame can still have the wrong expression | Compare a small near-duplicate set; clear eye/blur framing signals; never delete automatically |
| P1 | Share with privacy preview | Convenient sharing should not leak bystanders, location or screenshot details | Review selected redactions and metadata removal; exported copy only; unknown faces visible |
| P1 | People together / apart | Find two people together or one person's solo photos | Same-image face memberships; “Only these people” is a reviewed approximation, not a guarantee |
| P1 | Sequence neighbor recovery | One match often identifies the event, not the best frame | “Around this moment” opens adjacent capture times; explicit unknown/wrong date state |
| P2 | Object continuity across moments | Find the same suitcase, toy, bike or garment again | Crop retrieval + user-confirmed item identity; similarity does not establish exact sameness |
| P2 | Video moment search | Find the moment rather than scrub ten minutes | Keyframe/shot index with timestamps; deduplicate hits per video; separate coverage from photos |
| P2 | Editable memory query parser | Advanced date/person/place intent can save taps | Proposed chips preview before application; deterministic extraction first; no local LLM required initially |

### Creative combinations worth prototyping

1. **Memory narrowing**: broad query yields one row of useful refinements derived only from candidates (“Goa”, “2025”, “with Asha”). Selecting one adds a removable chip. Do not flood the screen with generated suggestions.
2. **Same thing, different moment**: point at a bike or clothing item; results retain the original region thumbnail and offer whole-image versus object focus. This unifies wardrobe and ordinary visual recall.
3. **The missing person repair**: a photo has no detected face but the user knows the person. They can manually tag that photo without inventing a face vector. Search returns it as “Added by you”; model clustering never overwrites this.
4. **Share the right frame**: after choosing a person, compare near-duplicate frames with their face in a synchronized detail strip. Main frame remains large; a short explanation such as “Eyes clearer” is available on tap.
5. **Find the readable original**: screenshots/photos of the same note cluster visually; exact-text match leads to the highest-resolution readable candidate and preserves alternatives. Do not silently replace user selection.
6. **Collections that explain themselves**: a saved collection header has one line of editable chips, for example “Asha · outdoors · Camera”. It remains comprehensible as the index evolves.

## Screen placement and interaction contract

### Search

Search takes over the existing media surface, retaining its grid density and return anchor. The first state is mostly whitespace, a calm search input and a compact People/recent query section. Suggestions disappear as results arrive. No persistent AI badge on every thumbnail.

Once typing begins, show exact/metadata matches immediately; semantic results arrive in the same stable surface after query debounce. Do not reorder tiles beneath a finger or reset the scroll when later ranking completes. A result-order refresh control may appear after interaction has begun. A compact “Words / Visual / All” switch is progressive, appearing when ambiguity matters, not on the empty screen.

Tap a result to view it. Back returns to query, filters and position. Long press selects; selection bar replaces navigation controls. Pointer hover adds subtle preview emphasis but every action remains available by tap, keyboard focus and accessibility actions. Enter submits; Escape/back restores previous surface; clear input is a real reachable control. Large text uses wrapping filter chips and maintains content space.

### People

Explore has a People entry with a compact familiar-face row. The People screen groups pinned/named people first and unnamed groups behind “Review”. It uses chosen cover photos with opt-in naming, not speculative labels. A person page contains media, search-within-person and an overflow for rename, cover, hide, correction and indexing controls.

“Hide person from suggestions” differs from “exclude person's photos from discovery”; group photos complicate the latter. Explain scope. Provide a user override to allow chosen images. Do not erase identity data simply because a person is hidden. No inferred relationship, race, health, sexuality, personality or age labels.

### Correction workbench

Show actual cropped face plus the whole photo context; two similar relatives cannot be resolved from tiny thumbnails. Selection supports “Same person”, “Different”, “Not sure”, “Assign to…” and “New person”. Never force a binary answer. Merge preview shows both source groups and count, with undo and history. Split preview highlights selected faces, not all faces in selected photos. Manual membership overrides persist across rescans. “Not this person” stores a negative constraint; it must not be repeatedly suggested after a model upgrade.

Retain a lightweight correction event journal. Changing model versions creates a staging index and migrates explicit person IDs/overrides before switching. Semantic vector and face vector namespaces stay separate. Two faces within the same image are a soft warning against merging, not a hard constraint: mirrors, collages and repeated exposures exist.

## Complete state checklist

| Surface | Required states and response |
|---|---|
| Search | Empty idle; focused; composing/IME; loading; partial exact results; partial semantic results; complete; zero matches; offline; permission revoked; corrupt item; canceled; reranking pending |
| Empty result | Show retained query and coverage. Offer loosen one filter or search exact words. Never claim no such photo if unindexed items remain |
| Index | Not enabled; model download; verifying download; ready; running; waiting for charging; thermal pause; low storage; failed items; excluded scope; up-to-date; model migration |
| People | Off; enabled and no scan; scanning; no faces found; unnamed groups; pinned/named; hidden; uncertain matches; manually tagged only; deleted group; restored group |
| Correction | No selection; selected faces; preview merge/split; saving; committed; undo; rollback conflict after further edits; source deleted; identity model changed |
| Similar search | Source chosen; region selected; preparing; no related result; whole-image fallback; source inaccessible; cancelable processing |
| Live collection | Saved; refreshing; changed definition preview; partial coverage; no members yet; excluded members; deleted source; stale model version |
| Share review | Original preview; redaction suggested; redaction manually moved; missed face; all faces checked; metadata stripped; exporting; failure; shared temporary URI expired |
| Compare | One candidate; several candidates; quality analysis unavailable; all similar; user pick; selected region too small; no automatic winner |

Accessibility: focus visible, labels announce active chip state and counts, TalkBack supports crop selection alternatives and correction lists, no meaning solely in color/haptics, reduce-motion disables animated morphs, all gesture routes have controls. Touch pressed states are quick and subtle; hover never gates essential information.

## Index and retrieval architecture

Metadata ingestion → independent per-asset jobs for vision, OCR, object regions and opt-in faces. Jobs have asset revision, model version, processed status and reason if skipped. Browse database stays useful without any AI model loaded. Photos deleted or permission revoked invalidate retrieval results promptly; searches resolve media access before opening.

Hybrid retrieval: hard scope filters first where practical, exact metadata and OCR candidates alongside ANN candidates, then calibrated fusion. Distances are not comparable across different encoders; normalize/rank channels separately. Retain why a hit appeared (“Text contains…”, “Named Asha”, “Visually similar”). Matching place names require actual geotag/user tag/local geocoding data; visual beach similarity cannot establish Goa.

Start with global image vectors and a small bounded number of crop vectors per asset. Do not embed every detector box in the entire library by default. Lazily embed the chosen crop, prioritize likely useful foreground objects, cap per-image regions and offer a deeper optional scan. Region weights and ANN overhead can exceed the image vector store rapidly.

Index storage illustration: 100,000 images × 256 dimensions × 2-byte FP16 ≈ **51.2 MB raw vectors**; 768 dimensions ≈ **153.6 MB**. These numbers exclude ANN structure, metadata, OCR, face/crop vectors and model weights. Quantized vectors and dimensional truncation need recall measurement; fewer dimensions do not guarantee equivalent retrieval quality. Disk-backed or memory-mapped index options must be benchmarked; avoid retaining all vectors as boxed Java floats.

## Performance contracts and test gates

These are proposed acceptance targets for a named midrange physical-device baseline, to be negotiated against measurements; not claims that the new model already meets them.

- Main gallery rendering has first priority. Analysis never runs synchronously on the UI thread and is paused/backpressured during fast scroll, decode bursts or thermal trouble.
- Search tap/pressed feedback reaches the next normal frame; metadata results target p95 ≤100 ms warm. Warm semantic first-page target p95 ≤350 ms, with cold-model loading measured separately and an honest state.
- Debounce semantic query ~150–250 ms; cancel stale requests; at most one latest query owns UI delivery. IME composition does not launch embeddings for every unfinished character.
- Cached repeated query returns without re-inference. Per-request vectors are released; result pages contain media IDs and thumbnails, never full-resolution decoded images.
- Face corrections commit locally immediately; cluster refinement is an asynchronous job. Global rescans are unnecessary for a single assignment.
- Benchmark 1k/10k/100k libraries, 60/90/120 Hz devices, process death, permission reduction, low RAM, hot device, SD removal, burst imports and index upgrades. Measure jank while indexing, resident memory high water, wake time, battery/thermal load, retrieval recall and correction stability.
- Retrieval evaluation includes exact invoice/phone number, Hindi/Marathi Devanagari screenshots, English-Hinglish queries, near-identical siblings, aging/occluded faces, tiny faces, crowded group photos, mirrors, scanned prints, collages and wrong timestamps.
- Best-photo suggestions evaluate blur/eyes/framing on user-selected people, not an aesthetic score of people. Redaction requires preview and manual controls; detection can miss faces or text.

## Additional models and unresolved gates

Need separate commercially usable face-recognition weights, face landmarks/alignment if absent from chosen detector, OCR script packs and optional blur/eye quality estimators. ML Kit Text Recognition v2 documents Latin, Devanagari, Chinese, Japanese and Korean script families; do not claim support for all Indian scripts. Its Android documentation offers bundled and downloaded variants, with different initialization/app size tradeoffs. [S13–S15]

No image generator, LLM or cloud service is required for the search/People MVP. EmbeddingGemma 2 Android artifact compatibility, actual RAM/latency and crop retrieval quality need physical proof. Licensing and delegate behavior need review before production. Face corrections must survive process death, re-indexing and model updates before People ships.

## Sources

S1. Google official model overview: https://ai.google.dev/gemma/docs/embeddinggemma (search verified Oct7; 740M, unified multimodal embeddings).
S2. Google official model card: https://ai.google.dev/gemma/docs/embeddinggemma/model_card_2 (search retrieval; full open unavailable during this pass).
S3. Google launch announcement: https://deepmind.google/blog/embeddinggemma-2-an-open-lightweight-multimodal-embedding-model/ (Oct6, retrieved official search).
S4. Google developer guide: https://developers.googleblog.com/embeddinggemma-2-the-developer-guide/ (Oct6, retrieved official search).
S5. ML Kit face detection capabilities: https://developers.google.com/ml-kit/vision/face-detection/ (explicit distinction from recognition).
S6. Immich facial recognition architecture and correction actions: https://docs.immich.app/features/facial-recognition/ (opened).
S7. Google Photos user report, wrongly grouped similar faces: https://www.reddit.com/r/googlephotos/comments/1nl2hkf/help_how_to_permanently_fix_wrongly_grouped/ (opened; anecdotal).
S8. Google Photos user report, delayed/new face grouping: https://www.reddit.com/r/googlephotos/comments/1w00o66/group_faces_doesnt_work/ (search; anecdotal).
S9. Google Photos official controls and destructive toggle/irreversible merge behavior: https://support.google.com/photos/answer/6128838?co=GENIE.Platform%3DAndroid (opened).
S10. Immich split-person request: https://github.com/immich-app/immich/discussions/7672 ; merge workflow request: https://github.com/immich-app/immich/discussions/30028 (retrieved search).
S11. Android Central OCR search report: https://forums.androidcentral.com/threads/samsung-gallery-text-search-doesnt-work-anymore.1066137/ (opened; anecdotal).
S12. Imprint Android OSS project: https://github.com/bhavya-x/Imprint (retrieved official repository search; zero stars in returned metadata, treat as implementation inspiration rather than established production baseline).
S13. ML Kit OCR capabilities/scripts: https://developers.google.com/ml-kit/vision/text-recognition/v2 (retrieved official search).
S14. Android OCR installation and image-quality guidance: https://developers.google.com/ml-kit/vision/text-recognition/v2/android (retrieved official search).
S15. OCR language support levels: https://developers.google.com/ml-kit/vision/text-recognition/v2/languages (retrieved official search).
