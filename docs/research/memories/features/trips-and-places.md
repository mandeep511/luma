# Trips, places and map footsteps

[← index](../README.md) · [references](../references.md) · related: [themed-memories](themed-memories.md), [resurfacing](resurfacing.md), [privacy](privacy-and-suppression.md)

**Definition.** A story scoped to a trip or a place, or a map-based browse of memories at a location.

## Trigger

| App | Type | Evidence |
|---|---|---|
| Photos | `24 RECENT_TRIPS`, `57 TRIPS_GRID`, `61 LOCATIONLESS_TRIPS`, `70 LOCATION`, `30 MOVIE_TRIP` | G8 |
| Photos | `RECENT_TRIP_MEMORY_CONTENT_AVAILABLE`, `ANNIVERSARY_TRIP_MEMORY_AVAILABLE`, client flags `memories.trips_show`, `memories.events_show` | G5, strings |
| Snapchat | `3 TRIPS_TO_FEATURED_STORY`, `29 FLASHBACK_TRIP_STORY`, `48 PLACE_FLASHBACK_STORY`, `35 OUTINGS_FEATURED_STORY`, `36 TOP_DESTINATIONS_FEATURED_STORY` | S6 |
| Snapchat | `FootstepsMemoriesBackfillDurableJob` + map stream, place-pivot UI | S9 |

The existence of a `LOCATIONLESS_TRIPS` type is itself the useful finding: a trip memory is allowed to have **no location data**.

## Data

| App | Source | Notes |
|---|---|---|
| Photos | Server-side places/trips; story rows carry only type + membership | No local gazetteer or geo-clusterer recovered |
| Snapchat | `CameraRollMetadataIndex.latitude/longitude` per camera-roll item, plus `has_location` on `memories_snap` | Coordinates are captured per item, not a visit history |
| Snapchat | Map service `/snapchat.maps.footsteps.Footsteps/StreamMemories` | Place groups are server-produced |

Neither app stores a location-history visit for memories. A photo's capture position is not the same as "the user was here".

## Mechanics

### Candidates
- Photos: server render types. The client only groups and renders.
- Snapchat: camera-roll scan → metadata index (lat/long, creation date, batches) → Footsteps backfill → server stream of memories per place/area; map UI requests `fetchMemoriesInArea`.

### Filtering
The general eligibility predicate (G11). Location adds a second gate in Luma's design: only show a place name when coordinates exist and a name can be resolved offline.

### Ranking / selection
Not recovered for either app. No "trip score", minimum day count, or distance threshold was found in the APK.

### Diversity
Not recovered. No cap on the number of place cards, and no rule preventing consecutive trips from the same region.

## UI

| Surface | App | Evidence |
|---|---|---|
| Trips grid | Photos | render type 57, `MEMORIES_TRIPS_GRID` |
| Place card in carousel | Photos | render type 70/24 |
| Map layer with memory pins | Snapchat | `MemoriesMapLayerComponent`, `MapMemoriesProviderComponent` |
| Place pivot / footsteps tray | Snapchat | `onPlaceTap`, `onFootstepsPivotTap`, `MapFootstepsTrayComponent` |
| Trip movie | Photos | render type 30 `MOVIE_TRIP` |

## Privacy

- Coordinates are sensitive: Photos' title prompt explicitly forbids reading raw coordinates back to the user and requires resolving them to a place name (G17). That is a product rule worth copying.
- A map browse reveals where a person has been. Luma should default to an in-app place list without a map, and require an explicit action for any map surface.
- Snapchat's place groups are server data; Luma must not synthesize a visit history from photo gaps.

## References

[G8](../references.md#photos) · [G17](../references.md#photos) · [S5](../references.md#snapchat) · [S6](../references.md#snapchat) · [S7](../references.md#snapchat) · [S9](../references.md#snapchat)

## Confidence

High that Photos trips/places are server render types (I/D inventory, no local detection). High for Snapchat's table columns and job/stream names (D/I). Low for every selection rule.

## Luma notes

Implement in two layers: (1) a metadata-only "place" scope over existing EXIF + `place_name`, which works offline today; (2) an optional trip grouping that uses time gaps + a coarse distance jump, and is allowed to fall back to `LOCATIONLESS_TRIPS`.

Never label a place "home", "work", or a celebration without user input. Prefer "Trips" / "Places" over inferred life events.

## Unknown

- Photos' trip boundary rule (days away, distance from home, country change).
- Snapchat's minimum items for a place story and whether Footsteps requires background location.
- Whether either app excludes precise home coordinates from shared/exported stories.
