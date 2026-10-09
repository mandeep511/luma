# Shared contracts

The domain types live in `:core:model` (`app.luma.core.model`, pure JVM, deeply immutable). The repository and service interfaces live in `:core:data` under `app.luma.core.data.api` (interfaces only). Features depend on these contracts and never on each other or on the ML runtime directly. Implementations contribute their binding beside the implementation with `@ContributesBinding(AppScope::class)`, and the implementing module must be a direct dependency of `:app`.

## Rules for every interface

- **Threading.** Every `suspend` function is main-safe: the implementation moves to IO or Default itself. Flows do their work upstream (`flowOn`) and are safe to collect on Main. No I/O, decoding, hashing, DB access, inference or JSON parsing runs on the main thread.
- **Flows** are cold and `distinctUntilChanged`. Each emission is a complete immutable snapshot, never a delta. Collect them in the smallest composable that reads the value.
- **Live values** (progress, coverage, indexing) change in coarse steps, at most about 4 Hz.
- **Commands** return `Outcome<T>` with `LumaError` for expected failures. Cancellation always propagates.
- **Reversible operations** return an `UndoToken`, which goes back to the same repository's `undo`.
- **Paging** is keyset: `after` is the last item of the previous page.
- **MediaStore consent:** when a write needs the user's consent, the method returns `WriteAttempt.NeedsConsent(intentSender, ticket)`. The screen launches the sender and then calls `onConsentResult`.
- **Collections:** model types use read-only `List`/`Set`, because `:core:model` has no kotlinx-collections-immutable. A list a producer hands out is never mutated afterwards.
- **Privacy:** excluded and locked sources never show up in results, counts, covers, suggestions, faces or wardrobe candidates.

## Library (folders, collections, favorites, trash)

| Interface | Implemented in | Consumed by |
|---|---|---|
| `FoldersRepository` (supersedes `app.luma.core.data.FolderRepository`) | `:core:data` (catalog + folder prefs) | `:feature:folders`, `:feature:all` (move/copy), `:feature:viewer` |
| `CollectionsRepository` | `:core:data` | `:feature:folders` (Collections), `:feature:search` (save live collection), `:feature:viewer` |
| `FavoritesRepository` | `:core:data` | `:feature:all`, `:feature:viewer`, `:feature:folders` |
| `TrashRepository` | `:core:data` over `:core:media` (MediaStore `IS_TRASHED`) | `:feature:all`, `:feature:viewer`, `:feature:folders`, `:feature:settings` |
| Types: `FolderSummary`, `MediaCollection`, `CollectionId`, `Favorite`, `TrashItem`, `MovePlan`, `MoveEvent`, `UndoToken` | `:core:model` | all of the above |

## Viewer details and editing

| Interface | Implemented in | Consumed by |
|---|---|---|
| `MediaDetailsRepository` | `:core:data` (catalog first, then EXIF via `:core:media`) | `:feature:viewer` |
| `EditRepository` | `:core:data` (Room + recipe JSON codec, discriminator `op`) | `:feature:editor`, `:feature:viewer` (Edits row, revert) |
| `ExportService` | `:feature:editor` (export renderer shares the preview math) | `:feature:editor`, `:feature:viewer` (Export copy, private share) |
| Types: `MediaDetails`, `DateDetails`, `DetailDateSource`, `EditRecipe`, `EditNode`, `NormRect`, `RecipeState`, `ExportOptions`, `ExportedCopy` | `:core:model` | the editor maps `app.luma.core.model.EditRecipe` to and from its internal `feature.editor.recipe.EditRecipe` by node and parameter name |

## Search and Explore

| Interface | Implemented in | Consumed by |
|---|---|---|
| `SearchRepository` (`search(query): Flow<SearchResult>`: Coarse, then Refined, then Final) | `:core:data`, which calls the `Ml` client in `:core:ml` | `:feature:search`, `:feature:viewer` (point-to-find), `:feature:folders` (live collections) |
| `ExploreRepository` | `:core:data` | `:feature:search` (Explore root lives with Search until it gets its own module) |
| Types: `SearchQuery`, `SearchScope`, `SearchResult`, `SearchHit`, `SearchEvidence`, `SearchCoverage`, `ExploreSpace` | `:core:model` | |

## People

| Interface | Implemented in | Consumed by |
|---|---|---|
| `PeopleRepository` (clusters, rename, merge, split, not-this-person, tag, consent) | `:core:data` (constraints in Room); detection, embeddings and clustering in `:core:ml` | `:feature:people`, `:feature:viewer` (Details People row), `:feature:search` (scope chips), `:feature:onboarding` (consent) |
| Types: `Person`, `Face`, `FaceCluster`, `FaceQuality`, `FaceAssignment`, `PersonCorrection`, `FaceGroupingConsent`, `NormBox` | `:core:model` | |

## Wardrobe and generation

| Interface | Implemented in | Consumed by |
|---|---|---|
| `WardrobeRepository` | `:core:data`; detection, masks and retrieval in `:core:ml` | `:feature:wardrobe`, `:feature:viewer` (Add to wardrobe) |
| `ReferencePhotoStore` (encrypted, no backup) | `:core:data` | `:feature:wardrobe`, `:feature:settings` (Wardrobe > Reference photo); pixels only through `GenerationService` |
| `GenerationService` (provider chain, `Flow<GenEvent>`) | `:core:data` for now (adapters: OpenAI-compatible, OpenRouter, Gemini, on-device); may move to `:core:generation` without changing the interface | `:feature:wardrobe`, `:feature:settings` (providers, Test connection) |
| Types: `WardrobeItem`, `GarmentCategory`, `GarmentObservation`, `Outfit`, `ReferencePhoto`, `ProviderConfig`, `ApiFormat`, `GenerationRequest`, `GenPlan`, `GenEvent`, `GenerationResult`, `GenError` | `:core:model` | |

## Provenance, indexing, settings

| Interface | Implemented in | Consumed by |
|---|---|---|
| `ProvenanceRepository` (`AiInfoState`, including `AI_LUMA`) | `:core:data` (metadata pass; C2PA later) | `:feature:viewer` (AI info), `:feature:all` (grid glyph), `:feature:search` (AI filter) |
| `IndexingStatusSource` (`StateFlow<IndexingStatus>`, coarse, at most 4 Hz) and `IndexingControl` | `:core:data` over the `:core:ml` durable progress | `:feature:settings`, `:feature:search` (Coverage), `:feature:onboarding` (AI awakening), `:app` (Finish now) |
| `SettingsStore` | `:core:preferences` (already exists, `app.luma.core.preferences.SettingsStore`); `:core:data` does not wrap it | every feature that reads settings, one narrow `StateFlow` per key |
| `SecretStore` | `:core:preferences` | `GenerationService` implementation only |
| Existing `TimelineRepository`, `MediaRepository`, `LibrarySync` (`app.luma.core.data`) | `:core:data` | `:feature:all`, `:feature:viewer`, `:app` |

## Stability

Changing a contract means changing every implementer and consumer, so add members instead of changing existing ones. New model types follow the immutability rule in `compose-stability.conf`.
