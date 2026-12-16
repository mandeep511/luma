# Gallery interaction atlas

## Gallery checks on API 36

| Viewer at default size | Viewer at 140% | View options at 140% |
|---|---|---|
| <img src="gallery-checks/atlasMore.png" width="210" alt="Viewer with two quick actions"> | <img src="gallery-checks/atlasBigMore.png" width="210" alt="Quick actions become rows and the wallpaper action wraps"> | <img src="gallery-checks/atlasReturn.png" width="210" alt="Three columns selected after returning from the viewer"> |

On a 720 × 1600 emulator at 280 dpi with synthetic media, switch from four
columns to three, dismiss the sheet, open a photo, go Back and reopen View
options. The choice should persist. With the first-run search invitation
eligible, wait for it to appear on the grid before opening the sheet. Confirm
the sheet owns the whole interaction and sort controls stay unobstructed.

Use the [32 reference screens](reference-board.md) alongside [adaptive layouts](adaptive-layouts.md),
[motion](motion.md) and the [design system](../design-system.md). The examples below are design
decisions to evaluate against the current product contract. They do not promise new capabilities.

## Begin with what a person is keeping track of

Try this sentence before picking components. “While I change **this**, I still need to see
**that**, and if I back out I expect **this state**.” A person deciding which frame to send
needs adjacent candidates. A person deciding who should see it needs the payload and privacy
consequences. The work changed even though the photo stayed the same.

Sketch a direct manipulation, a contextual command and a route that eliminates a step.
Pick the smallest route that still explains the consequence. Borrow a mechanism from
outside the category. Try Notes disclosure for metadata, Files locations for destinations,
or a video playhead for comparing a burst. Keep the surprising move only if someone can
discover the ordinary route, predict the outcome and reverse it.

## Pick a surface by what must stay live

| Intention | First choice | When it grows | Exit |
|---|---|---|---|
| Change one visible property | Inline control beside its value | Numeric entry for precision | Cancel restores the pre-drag value |
| Run a short command on one item | Anchored menu when the trigger and subject fit | A bounded sheet when reach, text size or rows demand it | Return focus to the invoking item |
| Keep picking while considering actions | Nonmodal bottom panel with a stable action row | Reveal a destination or creation tray in place | Touching the grid folds the tray and the tap still selects |
| Choose a destination | Recent destinations plus a route to all | Searchable list with a visible selection summary | Back restores the prior scope and query |
| Decide what leaves the library | Modal review with a visual payload and accurate facts | Scroll the facts, keep confirmation reachable | Cancelling the chooser retains selection |
| Browse unfamiliar tools | Group by intended result. Offer plain-language lookup for a long tail | One result opens the real control already focused | Back returns to query, position and draft |
| Confirm an irreversible action | Name the exact item, count and consequence | Explain recovery or its absence | Safe dismissal changes nothing |

Never use the same surface shape as a substitute for deciding which job it performs.
Group by what a tap does. Use a check for a persistent choice, a value for a setting,
and a chevron for a destination. A button that executes immediately needs no chevron.
If only one option is available and its consequence is obvious, remove the intermediate menu.
Show a disabled action when the reason gives the person a route to enable it. Retire placeholders.

## Small layouts carry a lot of meaning

- **Density.** Show the same footprint divided into the available column counts. Put the
  number directly below each diagram. Preview in the real grid. Opening a chooser must
  leave the scroll anchor and persisted choice alone.
- **Sort.** Put the current key next to the alternatives. Let the explanation follow
  the active choice. Avoid a paragraph describing states the user is not in.
- **Viewer.** Keep a recognisable part of the image exposed. Details can show dimensions
  and size before opening the full record. Separate everyday actions, external handoffs
  and removal. Never pass a protected original to an external viewer.
- **Swatches.** A colour is data. Mark selection with an outline and a named accessible
  state. Keep the three scales aligned. Separate neutral from minimum. Reserve value
  width for the widest signed number. A change of band should not move the scale.
- **Timeline.** A cut, a title and a soundtrack need the same clock. Keep one playhead
  and one time-to-pixel mapping. Show handles where editing happens. Change the commands
  when the target changes. When nothing is selected, offer creation. Do not show a track
  the render pipeline cannot reproduce.
- **Matte surfaces.** Study the difference between Edits' canvas, panel and active item.
  Try one continuous tonal field and a single selected mark before adding borders.
  Reserve saturation for the content, selection or consequence. Use existing semantic
  colours in both themes. Keep large preview areas neutral for colour judgement.

## Connect the routes

| Journey | State to carry | Test the difficult branch |
|---|---|---|
| Search → select → inspect → return | Query, result position, checked IDs and order | A file disappears while the viewer is open |
| Selection → Create → collection or collage | Explicit order, scope and eligibility | Select all with exclusions. Explain any limit before entering |
| Viewer → text → copy or edit | Media revision and selected region | Index result arrives after paging. Reject stale results |
| Viewer → Edit → save copy → Share | Original identity, draft, actual output URI | Cancel export, retry, open saved output, verify share targets the copy |
| Reel → add audio → picker → preview | Position, prior mix, grant and loop semantics | Cancel, deny access, replace track, undo, reopen draft |
| Review → system chooser → return | Reviewed IDs, size and known or unknown location state | Recipient cancellation gives no false success toast |
| Locked → protected share → return | Explicit consent and restricted access | Keep previews private and never offer an unrestricted URI shortcut |

These journeys are review cases. Check actual feature availability before exposing a link.
When a path ends in a picker, dialog or another app, write its cancellation route first.

## Movement, interruption and cost

1. Draw the finger-down point and the resting destination. Lock the axis after touch slop.
   A handle wins over background scrubbing. A scrolling list hands excess downward travel
   to the panel only at its leading edge. A new drag cancels the previous settle.
2. Measure a panel against the usable window after insets, keyboard and type scaling.
   Prefer a low resting position when people need to keep selecting. Preserve visible rows
   above the fold. Keep the bottom item reachable. Place modal sheets at a bounded root.
3. Keep the object steady through contact. Release may change the layout once. Reuse
   measured bounds during motion. Avoid remeasuring a media grid on every pointer update.
   With reduced motion, preserve the same result, focus and state without the travel.
4. Coalesce scrubs to display cadence, issue the exact final seek and record one undo per
   continuous edit. Cancel abandoned previews. Reuse indexed facts and bounded thumbnails.
   Keep inference, decode and export off the input path. Never schedule analysis because
   a row appeared. When an optional model is unavailable, keep manual editing available.
5. Test the first use, repeated use, interruption and re-entry. Measure input-to-visible
   response, frame time distribution, missed frames, allocations, codec overlap and idle
   activity. Compare the same fixture on the same build type and device. Record battery
   or thermal conclusions only with suitable hardware evidence.

## Review at hand size

Use 320 dp and a typical phone, a short landscape window, large fonts, dark and light,
TalkBack and reduced motion. Try a panorama, a portrait, a screenshot, a video without
audio, one item, a large selection and no results. Check thumb reach, 48 dp targets,
focus order, accessible names, contrast, a repeated action and the last row under the IME.
Capture rest, contact and recovery. A still can demonstrate layout. A gesture needs a
trace or repeated interaction. A speed claim needs measurements.

## How to extend the board

Record the app, platform, route, state, source, transferable mechanism and a test.
Prefer adjacent states of the same interaction. Use public examples or a demo project.
Exclude personal libraries, people from the owner's library, destinations, maps, messages
and notifications. Keep private captures outside version control. Never package reference
images into the app. Replace weaker examples as the collection grows.
