# Themed and semantic memories

[← index](../README.md) · [references](../references.md) · related: [people-over-years](people-over-years.md), [trips-and-places](trips-and-places.md), [editing-and-covers](editing-and-covers.md)

**Definition.** A memory built around a concept — beach, food, hiking, a hobby — rather than a date, person or place.

## Trigger

| App | Type | Evidence |
|---|---|---|
| Photos | `54 ACTIVITIES_AND_HOBBIES`, `55 DELIGHTFUL_THEMES`, `71 MEMORIES_MINER`, `74 OCEAN`, `76 STORY_STUDIO` | G8 |
| Photos | `ACTIVITIES_AND_HOBBIES_MEMORY`, `DELIGHTFUL_THEMES_MEMORY`, `MEMORIES_ACTIVITIES_AND_HOBBIES`, `MEMORIES_DELIGHTFUL_THEMES` | G5, strings |
| Snapchat | `37 ACTIVITIES_AND_HOBBIES`, `38 DELIGHTFUL_THEMES`, `50 GUMBALL_MINER` | G9 |
| Snapchat | `MEMORIES_CR_FS_VISUAL_TAGGING`, `visual_tags BLOB` in the camera-roll index, `MEMORIES_SEARCH_CONFIDENCE_MAP_CONFIG` | S5, S10 |

## Data

| Signal | Where | Notes |
|---|---|---|
| Content labels with confidence | Photos `local_ica_label(dedup_key, model, version, mid, confidence, failed)` | per-media, per-model, per-version; failure is recorded, so a theme can distinguish "no label" from "label failed" |
| Scenery description | Photos title prompt's moment summary (`description of scenery`) | generated, not a stored label (G17) |
| Visual tags | Snapchat `CameraRollMetadataIndex.visual_tags BLOB`, `tiny_clip_captions BLOB` | produced by camera-roll tagging jobs (S5) |
| Embeddings / search | Photos `search_clusters`, `search_results(dedup_key, capture_day, …)`; Snapchat `EmbeddingPersistDurableJob`, `MemoriesEmbeddingService` | theme retrieval can reuse the search index |
| Crop saliency | Photos `local_saliency_result(dedup_key, …)` | cover framing, not theme |

Two separate gates exist in Photos' per-media tables:

```
local_image_safety(dedup_key, model, version, search_safety_failed, reminiscing_safety_failed, failed)
local_ica_label   (dedup_key, model, version, mid, confidence, failed)
```

`reminiscing_safety_failed` is explicitly a **memories-only** safety verdict, distinct from `search_safety_failed`. A photo can be searchable but not resurfaced.

## Mechanics

### Candidates
- Server render types for the shipped themes; client `MEMORIES_MINER` and `STORY_STUDIO` suggest a generation/mining surface rather than one fixed theme list.
- Snapchat tags the camera roll at scan time (`visual_tags`), so a theme story can be assembled from metadata without re-analysing media.

### Filtering
- A theme candidate must pass general eligibility (G11) **and** the reminiscing safety verdict; a failed/absent label is not a positive label.
- Multi-photo support: a theme card is a set, but no minimum count was recovered. Luma should require ≥ 3 credible photos and otherwise fall back to a neutral title or no card (P).

### Ranking / selection
No theme score was recovered. `local_ica_label.confidence` is the only per-label confidence in the client, and it is per model version.

### Diversity
No rule preventing two consecutive theme cards from the same label. Snapchat has `MEMORIES_SEARCH_CONFIDENCE_MAP_CONFIG` but its contents are server config.

## UI

- Theme card with a neutral or specific title; Photos has `MemoryTitleCardContainer` and a title-suggestion store (G10, G17).
- Search and memories share clusters, so tapping a theme can open an equivalent search result set.

## Privacy

- A theme can leak more than a photo: "beach 2019" implies travel. Apply the same suppression gate and avoid place names when the place is suppressed.
- Never surface a theme built from a `reminiscing_safety_failed` item, even if other items in the set are fine — drop the item, and drop the card if too few remain.

## References

[G8](../references.md#photos) · [G9](../references.md#snapchat) · [G11](../references.md#photos) · [G17](../references.md#photos) · [S5](../references.md#snapchat) · [S10](../references.md#snapchat)

## Confidence

High that label+safety tables exist with those exact columns (D literals). Medium that themes are gated on them (naming plus a use site in curation classes). Low for any theme taxonomy, confidence threshold, or minimum photo count.

## Luma notes

- Reuse the existing search embedding index; add a `reminiscing_ok` verdict rather than a second labeling pass.
- `SearchScope`/`ScopeSql` plus text/image embedding evidence (and optional OCR) is enough to start; no new upload path.
- Store `(label, confidence, model_version, failed)` so a model upgrade can invalidate only affected cards.
- Neutral titles when confidence is low; never assert "hiking" from a green image.

## Unknown

- The actual theme taxonomy and per-theme thresholds.
- Whether `mid` is a Google-internal label id with a public mapping (it is not in the APK).
- Whether Snapchat's `visual_tags` are produced on-device or uploaded.
- Whether a theme memory may mix years by default.
