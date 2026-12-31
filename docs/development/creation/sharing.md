# Review a share before choosing its destination

## What changed

The receipt gives a person one last chance to leave an item out without losing
the original grid selection. Tap a thumbnail, then the explicit exclusion action.
The next available preview fills the gap. Restore selection brings the original
batch back. Dismissing the receipt abandons the temporary changes.

The [Apple Photos share reference](../../design/reference-board.md) informed the
order of the content. The files come first, followed by their size and location
disclosure. Android handles destination selection.

## Where the behavior lives

- `core/designsystem/src/main/kotlin/app/luma/designsystem/component/LumaShareReceipt.kt`
  owns the preview strip, focus, restore, progress and failure states. Its strings
  live in `core/designsystem/src/main/res/values/strings_share_receipt.xml`.
- `feature/all/src/main/kotlin/app/luma/feature/all/AllSheets.kt` forwards
  callbacks from `AllNavigation.kt`. The parallel hosts are
  `feature/people/src/main/kotlin/app/luma/feature/people/ui/PersonDetail.kt`
  and `feature/search/src/main/kotlin/app/luma/feature/search/ui/SearchSelection.kt`.
  Each host captures original IDs and a temporary batch. It removes by media ID,
  preserving order, and replaces the receipt only if the request is still current.
- `core/data/src/main/kotlin/app/luma/core/data/library/CatalogShareFactsRepository.kt`
  supplies up to five previews in selection order. The extra count occupies its
  own slot. A revision rereads metadata totals for the actual remaining selection.
  Unknown location stays distinct from absent location. No original file is
  opened to compute the summary.

The chooser stays disabled during a revision or after an error. Retry the
revision or cancel. Removing the last item is unavailable. Locked never binds
thumbnails or offers exclusion or restore. Its existing protected-copy route
remains separate.

## Verification

Run `./gradlew.bat :core:designsystem:testDebugUnitTest --tests "*LumaShareReceiptTest*"`
and assemble the app. The tests cover exclusion, metadata refresh, restore,
failure and Locked boundaries. Confirm these manually on Android as well.

1. Select a photo and video with different location status in All, People and
   Search. Exclude one and check the count, size and warnings. Restore, exclude
   the other and verify that the chooser offers only the intended attachment.
2. Dismiss after tapping a preview and again during a slow refresh. The grid
   should retain its selection. Rotate, enlarge text and test TalkBack focus.
3. Try six or more items, a removed source and a Locked batch. Verify the
   overflow count and that no private thumbnail loads.

## Remaining work

The catalog bounds previews to five. Review later items in the grid until
there is a paged, identity-stable review surface. Measure repeated metadata
queries on large selections. Verify stale-source behavior between confirmation
and URI resolution. The receipt describes the original files and does not strip
location or flatten edits. A future privacy-copy action needs a validated export
pipeline and cleanup on cancellation. The editor's published-copy chooser is a
separate path.
