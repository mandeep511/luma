# Highlight video, collage and cinematic depth

[← index](../README.md) · [references](../references.md) · related: [editing-and-covers](editing-and-covers.md), [annual-recap](annual-recap.md)

**Definition.** Turning a memory into a rendered artifact — a timed sequence, a styled video, a collage — and the local seams that make it possible offline.

## Trigger

User action (export/share/create) or an explicitly generated "featured video" memory type (`63 FEATURED_VIDEO`, `64 FEATURED_CREATION`, Snapchat `SUPERCUTS_STORY_*`).

## Data

| Need | Photos | Snapchat |
|---|---|---|
| Item order | `memories_content.ranking` | `memories_snap_entry_order.snap_order` |
| Per-item duration | `memories_content.duration REAL NOT NULL DEFAULT 5.0`; page-level `duration_secs` | `memories_snap.duration` |
| Per-item effect | `memories_content.effect_render_instruction BLOB`; page-level same | Snapdoc / live render |
| Global style | `MemoryCardTemplate(id=…)`, `MemoryCardSkottieModel(templateId=…)` | featured-story type |
| Audio | `memories.music_track_id`, `memories_music_evicted_tracks`, `MemoriesMusicSettingStore` | `MemoriesRecapBadge`, snap audio |

The default 5.0-second duration is an actual schema default, not an assumption.

## Mechanics

### Local seam
Photos has an explicit local creation path:

- `LocalCinematicsCreationTask` with `y(Context) → task`, `b(Context) → Executor`, `e(Context) → something`, `f(Exception)` (G4).
- `NativeCinematicsRenderer` and `CinematicPhotoEditorActivity` in the same dex family.
- Client-side story rendering: `MemoryCardV1RenderInstruction(templateId=…)`, `EffectRenderInstructionFeature`, `should_handle_skottie_memory`, `MEMORIES_SKOTTIE_VIDEO_EXPORT`, `MEMORIES_SKOTTIE_VIDEO_IN_MEDIA_STORE_CHECK`.

So the client both *renders* (Skottie/Lottie template + font) and *exports* (to MediaStore), with prefetch of render configs, fonts and templates (`MEMORIES_PREFETCH_RENDER_CONFIGS`, `MEMORIES_PREFETCH_GERWIG_{FONTS,TEMPLATES}`).

### Export pipeline
| Stage | Evidence |
|---|---|
| Build | `CREATE_MEMORY_VIDEO`, `PhotosCreateMemoryVideo` RPC (server-assisted variant) |
| Render | `RENDER_MEMORY_VIDEO`, `Movie`/export graph |
| Cache | `memory_video_share_cache`, `MEMORY_VIDEO_SHARING_GENERATION`, `video_share_cache_preparation_{latency,counter}` |
| Result | `ExportedMemoryVideo`, `MEMORY_VIDEO_SHARING_SHARE` |

Both a client render and a server render exist. A local-only implementation should not depend on the RPC.

### Music
`memories.music_track_id` per story, `MEMORIES_MUSIC_SETTING`, `memories_music_setting.pb`, `memories_music_evicted_tracks(track_url, eviction_timestamp_ms)` — i.e. a cached track store with eviction. `mute_music_in_memory_video` and `memory_contains_music` show mute is per export and that music presence is a stored property.

### Depth / parallax
The only depth evidence is **capture-side**: `memories_snap.depth_id`, `spectacles_metadata_redirect_uri`, `spectacles_secondary_metadata_redirect_uri` (Snapchat Spectacles). `NativeCinematicsRenderer` implies depth-aware rendering for supported captures; no photo-to-depth model, checkpoint or inference call was recovered.

Therefore: a still-photo parallax claim is not supported by this evidence. Luma's deterministic pan/zoom is honest; a reconstructed-depth version is a separate capability with its own model and license review.

## UI

- Progress + cancellation during render; Snapchat has `StoryGenerationProgressFragment`.
- Preview is cheaper than final export; Photos separates `PREVIEW_...` from export strings.
- Source aspect ratio and mute are user-visible.

## Privacy

Export is where a memory leaves the app. Re-run the policy gate on every exported item and on the cover; do not export a member that became hidden after the story was generated. Music licensing and template licensing are separate obligations from photo privacy.

## References

[G4](../references.md#photos) · [G10](../references.md#photos) · [G18](../references.md#photos) · [S7](../references.md#snapchat)

## Confidence

High that the local creation task, render instructions, duration defaults and export path exist (D for schema/body signatures, I for the wider set). Low for frame rate, resolution, codec, depth quality and any claim of "3D".

## Luma notes

- Ship deterministic collage/sequence animation first: ordered items, fixed durations from the model, one transition family, hardware encoder, cancellable.
- Persist render intent (`effect_render_instruction`-like) alongside membership so a re-render is reproducible.
- Keep audio optional and muteable; never bundle unlicensed music.
- Treat depth/parallax as a separate slice with a model card, license check and device benchmark.

## Unknown

- Which renderer actually produced shipped videos (Skottie templates vs native cinematics vs server).
- Whether the 5.0 s default is used by the shipped carousel or only as a column default.
- Export resolution/bitrate and whether HDR is preserved.
- The depth model (if any) behind `NativeCinematicsRenderer`.
