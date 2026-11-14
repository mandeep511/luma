# Viewer paging and thumbnail orientation — 14 November 2026

Status: implementation record for the paging/mirror sweep that followed
[`interaction-polish-2026-11-14.md`](interaction-polish-2026-11-14.md). The product contract remains
[`docs/spec.md`](../spec.md); this file records exactly which surfaces page, in what order, and the
bug classes the sweep closed.

The rule is simple: **a surface with a durable browsing order must page that order, and the page
window must be the same keyset the grid used.** A surface stays single only when it has no ordered
result set to return to; those cases are listed with a reason.

## 1. Surface × origin × pages

`Origin` is the `ViewerOrigin` the entry is opened with. `Pages?` means swiping moves through the
surface's own order, not the All timeline.

| Surface | Entry / wiring | Origin | Pages? | Order evidence |
|---|---|---|---|---|
| All (timeline) | `AllScreen` → `ViewerRoute(origin = All(sort))` | `All(sort)` | Yes | `ViewerNeighborsRepository` reads the active sort's key/day/id; `ViewerNeighborsTest.allSortsUseDayKeyIdAndCountIsBounded`. |
| All, selection expand | `openMediaInSelection` | `All(sort)` from the root entry | Yes | Same repository path. |
| Folders root list | `FoldersScreen` | — | n/a | The list opens folders/collections, not photos. |
| Folder detail, routed | `FolderDetailRoute` → `onOpenMediaWithSort` | `Folder(id, sort)` | Yes | `PageSql.folder` and the pager share the sort keys; `ViewerNeighborsTest.folderNeverLeaksOtherFoldersAndBothDirectionsRetainGridOrder`. |
| Folder detail, in-place (Expanded) | `FoldersScreen` → `onOpenMediaWithOrigin` | `Folder(id, sort)` | Yes | New wiring; the in-place grid reports its own origin instead of falling through to `Single`. |
| Collections, routed | `CollectionRoute` → `onOpenMediaWithSort` | `Collection(id, sort)` | Yes | `PageSql.members` and the pager share the member key per sort; `ViewerNeighborsTest.aCollectionPagesInItsActiveSortNotAlwaysTaken`. |
| Collections, in-place (Expanded) | `FoldersScreen` → `onOpenMediaWithOrigin` | `Collection(id, sort)` | Yes | Same as routed, with the in-place grid's live sort. |
| Documents | `DocumentsRoute` → `viewerOrigin()` | `Documents` | Yes | Current-revision document labels in timeline order; `ViewerNeighborsTest.documentsAndAPersonPageThroughTheirRealCatalogOrder`. |
| Person, routed | `PersonRoute` → explicit `Person(personId)` | `Person(id)` | Yes | Faces assignment 1–3, media deduped by `IN`; `ViewerNeighborsTest.aPersonPagePagesInExactlyTheGridsKeysetOrder`. |
| People, in-place person page | `PeopleScreen` page stack → `Person(personId)` | `Person(id)` | Yes | The callback now carries the shown `PersonId`, so the route-shaped `Single` fallback is not used. |
| Search results | `SearchScreen` / `SearchQueryRoute` → `Search(query)` | `Search(query)` | Yes | Ranked hits replayed from the same `SearchQuery`; `CatalogViewerMediaSourceTest.searchPagesTheRankedOrderNotTheCatalogOrder`. |
| Things | `ThingsScreen` opens a typed `SearchQueryRoute` | `Search(query)` | Yes | A thing label is a real text query, so it gets a ranked result set. |
| Places / typed Explore spaces | `ExploreRoute` → `SearchQueryRoute(title)` or `SearchRoute` | `Search(query)` | Yes | Same search surface; no date fallback. |
| Find similar | `FindSimilarRoute` → `SearchScreen` | `Search(image/region query)` | Yes | The ranked visual-result query is the origin. |
| Recently deleted | `RecentlyDeletedRoute` | — | n/a | Bulk restore/delete task; it does not open the viewer. |
| Memories / stories | `Memories*Route` | — | n/a | Memories stories are their own surface; they do not push `ViewerRoute`. |
| Wardrobe | `WardrobeRoute` → `openMedia` | `Single` | **No, deliberately** | A garment/outfit item is a task target, not a durable ordered photo browse; paging it would invent neighbours the user cannot return to. |
| Catalog photo picker | `CatalogPhotoPickRoute` | — | n/a | Selection task (`onOpenMedia = {}`); never opens the viewer. |
| Tag face / reference picker | `PeopleTagRoute`, `ReferencePickerRoute` | — | n/a | Single-item task surfaces. |

`ViewerOrigin.Single` is therefore the deliberate answer for task targets, not an accidental
fallback for a browsing surface. `RootNavigationTest.everyDurableBrowsingSurfaceOpensAPageableOrigin`
pins the route mapping; a bare `SearchRoute` is asserted to be `Single` because the screen passes the
exact ranked query explicitly.

### Query and library changes

- The origin stores the **full** ranked identity (`text`, example image/region, people, time,
  sources, folders, kinds, favorites, AI filters, text-only, more-like/less-like). Changing a filter
  after opening the viewer does not rewrite the opened origin; it creates a different origin only
  if the user opens a result again.
- `CatalogViewerMediaSource` caches the ranked page by `(query, catalog.lastMutation)`. A hidden,
  deleted or re-dated result invalidates the cache and re-runs the query; a result that is gone is
  skipped, and the remaining hits keep their rank.
- `SearchController.viewerQuery(id)` returns the query that produced the **displayed** hits, not the
  live field text. While the next query is running the previous grid remains tappable; its taps
  page the previous set. A Closest-strip hit pages that reformulation's own query.

## 2. Thumbnail mirror root cause (media 1422)

**Evidence.** Media 1422 (`PXL_20260923_160817470.jpg`, `DCIM/Camera/`, EXIF orientation **1**,
3648 × 2736, no edit recipe). The original pulled from the device has the man on the left and the
woman on the right. The app's cached 352 px thumbnail
(`8a613bdb1bd745af_352_f2.jpg`, revision 1392918, rotation 0, recipe 0) has the woman on the left.
The grid applies no mirror transform, and the viewer's full-image `ImageDecoder` shows the source
orientation, so the inversion happened in the thumbnail decode.

**Cause.** `ContentResolver.loadThumbnail` returned a mirrored provider thumbnail for this camera
file even though its EXIF orientation is normal. The app was drawing that provider bitmap directly.

**Fix.** Photos now decode locally with `BitmapFactory` + `ExifInterface` and apply the EXIF
transform exactly once (including mirror tags), sampled toward twice the cell size; videos keep
`ContentResolver.loadThumbnail` for the poster frame. Whole-frame sizing, the cache key and the
priority pipeline are unchanged. `ThumbnailDiskCache.FORMAT` is **3**, so old mirrored entries are
not looked up and age out instead of being served.

**Related consistency fix.** The viewer's full-res tile path uses `BitmapRegionDecoder` with
MediaStore orientation degrees, which cannot express EXIF mirror tags (2/4/5/7). Those four tags now
skip the tile path so the `ImageDecoder` preview (which honours the full tag) is shown instead of a
mirrored zoom.

**Tests.**

- `PlatformThumbnailDecoderTest.thePhotoDecoderKeepsTheSourcesLeftAndRight` (the reported case:
  left red, right blue).
- `PlatformThumbnailDecoderTest.anExifRotatedPhotoIsDecodedUpright` (rotation applied once).
- `PlatformThumbnailDecoderTest.anExifMirrorTagIsAppliedOnceSoSelfiesAreNotLeftRightFlipped`
  (mirror tag honoured, not doubled).
- `ExifOrientationTest.mirrorTagsAreRecognisedAndPureRotationsAreNot` (region-path fallback gate).

## 3. Bug-class ledger

| Class | Instances found | Status |
|---|---|---|
| Identity resolved from an index/label instead of an id | Search opened `Single`; Things/typed spaces had no ranked identity. | Fixed with `ViewerOrigin.Search(SearchQuery)` and full wire serialization. No timestamp/index keyset is used. |
| A single-page origin where a durable order exists | Search results; People in-place and routed person pages; Folders/Collections in-place at Expanded width; Collections ignored their active sort. | Fixed: Search, Person, Folder(sort), Collection(sort); Documents was already correct and is pinned by tests. |
| Orientation/mirror mismatch between decode paths | Provider `loadThumbnail` mirrored media 1422 while `ImageDecoder` did not; the region path could not express EXIF mirror tags. | Fixed: local photo decode + EXIF (thumbnails), full-EXIF preview, and region path abstains on mirror tags. Video posters remain the provider's contract. |
| Stale origin after a query/filter change | `viewerQuery()` used the live field text while the previous results were still shown. | Fixed: the shown query is recorded when a snapshot is published; `viewerQuery(id)` resolves the displayed set/reformulation. |
| Pager window/keyset not matching the grid order | Collection pager always used the taken order even when the grid sorted by Added/Modified; Person order was not verified against `PageSql.person`. | Fixed: `Collection(id, sort)` and matching SQL; parity tests for Person and all collection sorts. |
| Placeholder/thumbnail content differs from the final image | The cached thumbnail was mirrored; flipping it would keep the placeholder wrong until the full image landed. | Fixed at the source: the thumbnail now decodes the same oriented pixels as the viewer. Video posters are the only remaining provider-derived preview, deliberately. |

### Deliberately single

- **Wardrobe** items: a task target, not an ordered browse.
- **Catalog photo picker, Tag face, Reference picker**: single-item tasks; they never push a viewer
  entry or intentionally open with `Single`.
- **Memories and Recently deleted**: no viewer entry from these surfaces.

## 4. Verification

Run on this checkout:

- `:core:imageloading:testDebugUnitTest` (mirror/rotation/flip)
- `:core:data:testDebugUnitTest --tests app.luma.core.data.ViewerNeighborsTest` (sort/keyset parity)
- `:feature:viewer:testDebugUnitTest` (`CatalogViewerMediaSourceTest`, `ViewerOriginSerializerTest`,
  `ExifOrientationTest` and the existing viewer suites)
- `:feature:search:testDebugUnitTest`, `:feature:people:testDebugUnitTest`,
  `:feature:all:testDebugUnitTest`, `:app:testDebugUnitTest` (navigation origin mapping)

Installed-build checks remain open while the owner is using the Pixel: media 1422's grid tile and
viewer should now both show the man on the left; Search/People/Folders/Collections swipe should page
their own grid order; and a person page should page in the same order as the grid it came from.
