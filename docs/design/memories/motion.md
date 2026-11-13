# Memories: motion

Only the transitions that carry meaning. Everything uses the lens tokens in [`../motion.md`](../motion.md) §4; no new springs, no new durations. If a moment is not in this file, it does not animate.

The rule for this section: **the past does not perform.** No auto-carousel, no Ken Burns, no parallax loop, no confetti, no shimmer on a photo, no face morph, no count-up, no glow. Every motion below is either a spatial continuation (the card became the story) or a direct response to a finger.

## 1. Story open and close

The reference moment is the grid → viewer (`../motion.md` §8a), reduced to one object: the cover.

| Phase | Full motion | Token |
|---|---|---|
| Down on a card | Cover presses to 0.975 with a 6% warm wash, 90ms. The story preview decode starts now; it is cancelled if the touch becomes a scroll. | `PRESS` |
| Up | The decoded cover is promoted into the overlay at the card's exact rect, in this frame. One progress `p` runs from the card snapshot to the plate snapshot: bounds, image crop and radius all ride `p`. The card's text fades out over 90ms. | `glide` (~300ms) |
| p ≥ 0.55 | The caption band, top chrome and filmstrip fade in on `focus`, no travel. | `focus` (195ms) |
| Close | The reverse, from the current plate. For a card origin the page is already at the card, so nothing scrolls; the card's text fades in as the plate lands. For an All, widget or link origin there is no card: fade in place over 120ms. If the card no longer exists, lose focus in place (0.92 + fade) and show the page's new state. | `glide`, `lock` (155ms), `FADE_REDUCED` |
| Deep link / widget / All line (no source card) | The plate fades in over 120ms at its final bounds. No travel, no fake origin. | `FADE_REDUCED` |

There is no scrim: the story is a plate on canvas, so the page behind is never dimmed and the plate needs no backdrop. The story is an **overlay destination**, like the Viewer: Navigation 3 does not page-push it; the shared-bounds flight is the transition. Reduced motion: a 120ms crossfade at the plate; the card is untouched; the page is already in place.

## 2. Story paging, filmstrip, chrome

| Moment | Full motion | Token | Reduced |
|---|---|---|---|
| Swipe | Neighbours at ±(width + 24dp), 1:1 with the finger. Release uses position + 0.18 × velocity; lands on the next plate. No scale. | `carry` | Same direct drag; release snaps, 120ms crossfade between plates |
| Filmstrip jump, ≤2 pages | The pager scrolls across, 1:1 feel, one settle. | `carry` | 120ms fade |
| Filmstrip jump, >2 pages | **Cut:** the plate fades to 0, the pager jumps, the new plate fades in and develops. No long travel. | `focus` | 120ms fade |
| Tap to hide/show chrome | Top chrome, caption and filmstrip fade together; the plate does not move or resize. | `lock` out, `focus` in | 120ms fade |
| Counter | Updates its own text node on settle. No roll, no live region. | — | — |

The plate never scales for chrome. Hiding chrome gives the photo nothing new; it only removes the type around it.

## 3. Year scrub (person over years)

Applies the date-rail physics from [`../motion.md`](../motion.md) §8c to a single axis: years.

| Phase | Behaviour |
|---|---|
| Rest | The rail is invisible; a 3dp visual inside a 48dp hit area on the end edge. |
| Appears | On deliberate scroll or pointer hover, `focus` opacity; hides after 1500ms idle on `glide`. |
| Grab | Haptic `GESTURE_THRESHOLD_ACTIVATE`; the thumb widens to 8dp and turns bronze; the year bubble (sand, 56dp from the finger) fades in on `focus`. |
| Scrub | The thumb is at the finger. The list uses the de-clicked year detent: half-width 14dp, depth 0.90, capped at 0.35 × local spacing. The list is moved with `scrollToItem(yearIndex)` at most once per frame and only when the year index changes; decode requests are superseded. |
| Bubble | "2019 · 4 photos"; text changes at most 16 times a second with a 3dp roll in the direction of travel, 90ms decelerate. |
| Release | If `s > 0.5`, within half the window and at most 1.5 rows away, settle on `detent` (120ms). Otherwise stay. |
| Haptics | One `SEGMENT_TICK` per year crossed, ≥80ms apart, global cap ~12/s. |
| Reduced motion | Direct linear mapping, no warp, no settle. Ticks remain. The bubble text swaps without the roll. |

No horizontal travel, no fade of the whole timeline, no year "flip". The row's photo may swap after settle: if it is not loaded, the micro preview develops over 120ms. That is a load, not an effect.

## 4. Then-and-now wipe

The one comparison in the section, and it is entirely the finger's.

- **Drag:** 1:1, no smoothing, no lag, no assistance. The split hairline follows the finger; the two image halves are clipped in draw, so no layout, no recomposition.
- **Release:** if within 4% of 50%, settle to half on `detent` (120ms). Otherwise stay exactly where released. This is the only snap, and it is a de-clicked detent, not a magnet.
- **Haptic:** one `SEGMENT_TICK` when the split crosses 50% during a drag. Not per percent.
- **Toggle (Then / Now):** the split moves to 0% or 100% on `carry` (240ms) when the user chooses the accessible control; the wipe itself is the reveal, with no extra crossfade.
- **Reduced motion:** identical while dragging; no settle on release; the toggle is a 120ms fade instead of travel.
- **Never:** an intro sweep, a looping comparison, an auto-alternating "then/now", or a person version.

## 5. Cover, hide, undo

| Moment | Full motion | Token | Reduced |
|---|---|---|---|
| Choose a cover | The chosen thumbnail locks focus (ring 1.18 → 1, check in), the sheet closes, the card cover crossfades to the new one. No reorder, no FLIP. | `lock` (155ms), `focus` | Ring and cover appear at once; 120ms fade |
| Remove one photo | The photo loses focus in place inside the story (0.92 + fade); the filmstrip closes the gap with a FLIP; the caption count updates its own leaf. | `focus`, `glide` | Photos disappear; the strip jumps; snackbar fades |
| Hide a memory | The card loses focus (0.92 + fade); the cards below reflow with one FLIP, 10ms stagger, capped at 120ms; the snackbar enters 16dp above its rest on `focus`. | `focus`, `glide` | Cards disappear; neighbours jump; snackbar fades |
| Undo | The reverse: neighbours glide back, the card comes into focus (0.92 → 1), the restore lands in the same frame as the data. | `glide`, `focus` | 120ms fade |
| Not now | The card loses focus and reflows exactly like Hide, but the snackbar says "Not now · Undo". | same | same |

No dialog motion is added; the card sheet uses the existing sheet choreography (`../motion.md` §8d).

## 6. Arrival and loading

- A cover arrives by **developing**: the micro preview is shown immediately (soft, upscaled), then the decoded thumbnail crossfades over it in 120ms, opacity only. The card's text is already there; nothing moves.
- A card that arrives because a selection finished does **not** slide or stagger. If the page is already visible, new cards append below the fold; nothing reorders above the finger.
- The first-build status line's hairline advances on `drift` between determinate updates (at most 4 Hz), read in draw.
- Reduced motion: the preview swaps to the thumbnail after 120ms; the hairline steps.

## 7. Play (P1, off by default)

- 4s per photo, 180ms crossfade between plates. The caption band's hairline is a determinate progress read in draw.
- A touch anywhere pauses; the hairline stops at its value; the next touch resumes. Back stops and leaves.
- No music, no Ken Burns, no zoom, no pan, no transition variety.
- Reduced motion: 120ms crossfade; the hairline still advances because it is information, not decoration.
- The control is in the overflow ("Play" / "Pause"), not a permanent play button over the photo.

## 8. Never animated

| Not this | Why |
|---|---|
| Auto-advancing carousel or shelf | Content that moves without a finger is a feed. |
| Ken Burns, parallax, breathing covers | Decorative loops make the photo perform. |
| Confetti, particles, glow, gradient sweeps | Not the pearl/Umber language, and they date. |
| Face morph or aging blend | Turns a person into a before/after. |
| Count-up statistics in the annual recap | Numbers are facts, not a reveal. |
| Shimmer on photo surfaces | Photos develop; only text skeletons may shimmer elsewhere. |
| Page auto-scroll after a hide | The anchor holds; the user keeps their place. |
| A "new memories" badge pulsing | No badges. |
| Haptics on card appearance | Nothing happened that the user did. |

## 9. Haptics

| Moment | Haptic | Limit |
|---|---|---|
| Year crossed on the rail | `SEGMENT_TICK` (fallback `CLOCK_TICK`) | ≥80ms; cap ~12/s |
| Wipe crosses 50% | `SEGMENT_TICK` | once per crossing |
| Wipe settles to 50% | none | the position is visible |
| Cover chosen | `CONFIRM` | once |
| Memory hidden / removed | `CONFIRM` | once |
| Undo | none | the snackbar is the feedback |
| Story opened / closed | none | continuity is the feedback |
| Play starts | none | — |

Follows the system touch-feedback setting and Gallery's own switch. Turning haptics off removes nothing.

## 10. Performance

- Only `graphicsLayer` transform, alpha and clip animate. The wipe and the part-seen hairline are draw-phase reads. No width, height, padding or colour animation.
- One progress value owns the story open/close; the header/caption opacity is derived from it, not a second animation.
- The year scrub issues at most one `scrollToItem` per year crossed. The bubble text is coarse (16 Hz max) and updates its own node.
- Play uses one frame loop while running, reads progress in draw, and stops on pause/close. Nothing runs when the page is idle.
- No animation allocates: cached rects and paths, remembered bindings, no strings per frame.
- Verification: a recorded story open/close, a wipe drag and a year scrub on the benchmark build; expect 0 recompositions for the wipe and the cover, 1 caption leaf per settle, 1 year-label leaf per crossing.
