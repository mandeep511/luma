# A person over the years: people, groups, pets

[← index](../README.md) · [references](../references.md) · related: [themed-memories](themed-memories.md), [privacy](privacy-and-suppression.md), [similar-shots](similar-shots.md)

**Definition.** A memory scoped to one person, a pair/group, or a pet, sampled across years or events.

## Trigger

| App | Type | Evidence |
|---|---|---|
| Photos | `50 SINGLE_PERSON`, `6 PEOPLE_GROUPS`, `7 PEOPLE_MACHINE`, `8 PEOPLE_MACHINE_DUETS` | G8 |
| Photos | `SINGLE_PERSON_MEMORY`, `SINGLE_PERSON_MEMORY_TIME_PARTITIONED_ANNIVERSARY`, `…_SEASONAL`, `PEOPLE_GROUP_MEMORY`, `PEOPLE_MACHINE_REDISCOVER_YOUR_MEMORIES(V2)` | G5, strings |
| Photos | Growth narratives: `10 BABY_GROWN_UP`, `15 DOG_GROWN_UP`, `31 PET_GROWN_UP`, `47 CAT_OVER_TIME`, `48 DOG_OVER_TIME`, `58 PHOTOBOOK_THEY_GROW_UP_SO_FAST` | G8 |
| Snapchat | `11 PEOPLE_GROUPS`, `12 PEOPLE_MACHINE`, `13 PEOPLE_MACHINE_DUETS`, `36 SINGLE_PERSON`, `29 CAT_OVER_TIME`, `30 DOG_OVER_TIME`, `32 RECENT_KID` | G9 |
| Snapchat | `FaceClusteringJob`, `MemTwoFaceTundraJob`, `MEMORIES_ANDROID_FACE_CLUSTERING`, `MEMORIES_FACE_TAGGING_ENABLED` | S2, S10 |

`TIME_PARTITIONED_ANNIVERSARY` / `…_SEASONAL` are the clearest recovered statement of *how* a person memory is scoped: the same person is partitioned by time, not sampled arbitrarily.

## Data

| Need | Photos | Snapchat |
|---|---|---|
| Person → memory link | `memories_subjects(memory_id, cluster_media_key)` FK to `memories._id`, joined to `search_clusters` | `memories_face_encoding`, `IMemoriesFaceClusterStore`, face-cluster tables |
| Face geometry | `LocalClusterFace(dedupKey, kernelId, clusteredFace, qualityScore)`, `LocalClusterMedia(dedupKey)` | not recovered |
| Cluster shape | `LocalClusterKernel(personClusterId, kernelId, kernelSize)` | not recovered |
| Cover | `cover_media_local_id` / alternative cover; `LocalFaceClusterCollectionCoverFeature(dedupKey=…)` | `highlighted_snap_ids` + `content_score` |

The kernel table matters: one person cluster owns several kernels, and each face is assigned to a kernel. That is a **multi-prototype** cluster — the mechanism that tolerates appearance drift without merging two people.

## Mechanics

### Candidates
- Photos joins `memories_subjects` only when the query asks for it (`hideShownLessFaceClusters`, G11). The memory row itself does not name the people; subjects are a separate relation, so a person can be removed from a story without rewriting it.
- Group memories (`PEOPLE_GROUPS`, `DUETS`) are distinct render types from single-person ones — a pair is not a filtered single-person story.

### Filtering
- Person hides are applied through the cluster join (G11), not by filtering media rows. The `memories.skip_hidden_face_check` client flag can bypass the check — a debug/compat switch, not a product behaviour.
- MEO/private entries are excluded from automatic memories (S7).
- Pet memories use separate render types and separate detectors; there is no evidence that human-face thresholds are reused for pets.

### Ranking / selection
- Face-crop quality exists per face (`qualityScore`) and the cluster query takes `MAX(qualityScore)` when picking a representative crop (classes6 literal). Cover selection is therefore crop-quality aware.
- Cross-year sampling: `TIME_PARTITIONED_*` naming is the only recovered evidence. No year-quota or per-decade rule was found.

### Diversity
No per-person cap recovered. The existence of `SINGLE_PERSON_MEMORY_TIME_PARTITIONED_SEASONAL` implies a seasonal partition could be used to avoid showing the same person with the same season every year.

## UI

| Surface | App |
|---|---|
| Person card with face-crop cover | Photos (`MemoriesCroppedFaceThumbnailUriHandler`) |
| Person timeline ("over the years") | Photos render 50 / PHOTOBOOK 47–49 |
| Face-group hiding list | Photos `MemoriesPeopleHidingActivity` (G3) |
| Guided person confirmation | Photos `guided_person_confirmation`, `guided_confirmation`, `GUIDED_*` render types |
| Shared/friends view | Snapchat `FriendshipFlashbacks*`, `PROFILE_FRIENDSHIP_FLASHBACK` |

## Privacy

A wrong person in an intimate memory is worse than a missing photo. Both apps treat person data as a first-class suppression axis, not a tag. Photos keeps a dedicated people-hiding activity and a per-memory subject table so a hide can remove a subject without destroying the story; Snapchat keeps face tagging behind its own flag.

Luma must keep names local, require user corrections for merges, and re-apply hides to covers and notifications — not only to membership.

## References

[G3](../references.md#photos) · [G5](../references.md#photos) · [G8](../references.md#photos) · [G9](../references.md#snapchat) · [G11](../references.md#photos) · [S2](../references.md#snapchat) · [S10](../references.md#snapchat)

## Confidence

High for the subject/cluster relation, multi-kernel clusters and crop-quality selection (D: schema + query literals). Medium for time partitioning (named types only). Low for merge/split policy, pet thresholds, and any accuracy claim.

## Luma notes

- Model: `memory_subject(memory_id, cluster_id, role)` + `face(cluster_id, kernel_id, media_id, quality)`. Reuse the existing People corrections; do not create a parallel identity system.
- Cover: prefer the highest-quality crop *of the scoped person*, then fall back to the whole photo. Record which was used so the UI can switch without recomputation.
- Sampling: explicit year buckets with a deterministic tie-break; abstain when a year has no confident face.

## Unknown

- Merge/split constraints and whether either app forbids cross-age merges automatically.
- Minimum faces per year for a person timeline.
- Whether Photos' `PEOPLE_MACHINE` and `PEOPLE_GROUPS` differ in consent model or only in clustering source.
- Pet detection model and thresholds (no evidence of a separate pet embedding in the client).
