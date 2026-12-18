# Creation and selection review · 16 December 2026

## Start here next session

The owner has **not accepted the editing menu**. The controls feel restrictive,
the assets and colors lack polish, and the layout falls short of Edits and Google
Photos. Start with a real mixed library on the emulator. Use [the reference
board](../design/reference-board.md) and [interaction atlas](../design/interaction-atlas.md).
Keep private screenshots out of Git. The earlier generated concepts were rejected.

Capture the same portrait, landscape and high-contrast scene before and after
each change. Record contact, drag, settle, cancel and return. Compare visible
picture area, thumb travel, number of taps and the amount of work lost on Back.

## First verification pass

- [ ] On the Pixel, check the latest **debug** package. Both Gallery packages
  exist. The phone is low on storage. Use ARM64 only and preserve user data.
  The local build command from app is `./gradlew.bat -I ../pixel-only.gradle :app:assembleDebug`
  on this machine. The init script is local and only filters native ABIs.
- [ ] Repeat the owner's expanded selection screenshot. Compare grid cell bounds
  before long press, after release, after adding a second item and after Back.
  Verify Memories stays in place, including after the shelf loads asynchronously.
  Swipe slowly past the top and fling both ways. No image should show through the
  gesture inset. Repeat with three-button navigation, large type, landscape and TalkBack.
- [ ] Compare swipe overview with direct Create and Add to. Exercise empty,
  populated, loading and failed collections, cover loading and name truncation.
  Verify the rail stays reachable on a very short screen and one Back collapses
  without losing selection. Test Search, People and Folders docks separately.
- [ ] Recheck all save sheets after the final padding pass. A synthetic two-photo
  Mosaic saved at 4096 × 4096 and reached Android's chooser before this pass.
  Nothing was sent. Reopen every media type, verify the output URI, test unavailable
  receivers and make sure sharing a copy never substitutes the original.

## Editor work in priority order

1. **Shared editing menu.** Compare the current rail against a media-first
   contextual inspector. Prototype directly in Compose. Keep the canvas stable
   as tools change. Make active tools, changed values, reset, compare, history and
   save visually distinct. Try matte surfaces, one restrained accent, optical
   alignment and purpose-drawn icons. Use real preview crops for looks and
   effects. Audit contrast, selected states, type scale and every clipped label.
   Avoid a long list of identical icon wells. Check photo and video side by side.
2. **Photo.** Walk quick fix, precise light and color, crop, straighten, markup,
   text and redaction. Check press-to-compare, slider fine control, undo grouping,
   saved presets, histogram, original versus copy, HDR and location controls.
   Validate flattened redactions and hidden pixels against actual exported files.
3. **Video and reels.** Walk trim, clip reorder, audio, captions, transitions,
   effects, motion and frame extraction. Check preview and exported timing on
   non-keyframe cuts, muted clips and variable frame rates. Test long projects,
   media permission loss, interrupted export, cancellation near completion and
   retry with low space. Audit crop and mirror coverage before extending them.
4. **Create and collage.** Design the mixed-selection route into a reel. Check
   whether each entry point preserves order and explains video exclusions.
   Exercise nine-photo replacement, swap, zoom, pan and rotation across process
   death. Verify discard baselines, adding or replacing assets, drag handles,
   template previews, borders, missing files and export parity.
5. **Sharing and menus.** Review viewer overflow, batch sharing, destination
   previews, location disclosure, Locked boundaries and return to the same
   selection. Compare all menus against the actual Google Photos paths. Test
   large selections and unavailable items without loading full originals.
6. **Performance and AI.** Measure frame times, allocations, thermal behavior
   and energy on device during scrub, pinch, preview and export with indexing
   active. Verify cancellation of stale suggestions, foreground priority,
   bounded decode and model residency, offline fallback and recovery. Run the
   remaining [indexing and device checks](open-work.md). Unit tests alone cannot
   establish smoothness or battery cost.

Record new evidence per journey in [the ledger](verification-ledger.md). Keep
visual acceptance separate from build and test results.
