# Motion: the lens

The motion language for Gallery. It covers the idea, the physics, the Compose tokens, haptics, reduced motion, performance rules, and frame-by-frame choreography for every signature moment.

Prototypes: `design/explorations/motion/index.html`. Every page has Dark, Reduced motion, Slow 0.25x, Pause and single-frame stepping (press `.`). The spring solver in `motion/lib/lens.js` uses the same parametrisation as Compose (unit mass, stiffness, damping ratio), so a value tuned there can be pasted into Kotlin.

Status: implemented for the root body switch, root arrival and shared dock (25 November-5 December
2026). The token changes in section 4 remain proposals unless a shipped component names them. All
numbers are starting values to tune on physical devices at 120 Hz; none of them are measurements.

## 3 December 2026: root body switching (approved amendment)

Root navigation has explicit activation events. Launch, restore, child return and reselect paint
at rest. A dock switch settles only the incoming body from +6dp and .92 alpha over 200ms; the root
header, local scope control and dock remain stationary. Folders / Collections uses the same body
arrival on a genuine scope change. Reduced motion uses opacity with zero travel; system animator
scale zero finishes immediately. These values are tuning inputs, not measured frame-performance
results. Search retains the directional child-page transition; viewer/story flights keep their
own animation owner. A root swipe commit does not add an arrival on top of the recognizer.

`PageArrivalRequest` is consumed once and never saved. `LumaRootScaffold` separates stationary
header and body drawing without changing lazy-list geometry; at rest it draws content once. This
amends the older blanket scale/no-travel entrance proposal below for root switching only.

---

## 1. The idea

**Gallery moves like a fine cinema lens.**

1. **Weighted and damped, never bouncy.** Like a focus ring turning in good grease, every motion carries the momentum your finger gave it and lands without a wobble.
2. **De-clicked detents.** Cinema lenses remove the aperture clicks so the ring turns smoothly, and the operator feels the stops instead of hearing them. Gallery's snap points work the same way. The content thickens around a boundary: it is drawn in, it lingers, then it lets go. The thing under your finger is never moved.
3. **Things arrive by coming into focus.** An entrance is opacity plus a 1.5% scale settle, with no travel. A photo that is still loading looks out of focus rather than grey. This is not an effect: a 32px cached preview really is upscaled and then replaced by the decoded thumbnail, and the crossfade between them is the focus pull.

### Why it is ownable

- Material owned paper and ink (the ripple). iOS owns glass and rubber (the rubber band). The lens belongs to photography, and this is the app where people keep their photographs.
- It is felt within a second, in the three places people touch most. The date rail lingers on a month without pulling your thumb. A photo opens from its exact tile and lands dead still. A cold photo resolves instead of popping in.
- It costs nothing at runtime. Focus reuses the image pipeline's own progressive loading. The detent is a pure function of finger position. There is no blur, no shadow animation and no particle system.
- It works the same in the light and dark themes. A shadow-based language (lift and lay) falls apart in the dark theme.

### Candidates considered (`00-candidates.html`)

| Idea | How snaps work | Verdict |
|---|---|---|
| **The lens** (chosen) | The gain warps under the finger. The content lingers at a boundary while the thumb stays exactly under the finger. | The finger always wins. Calm endings. Focus doubles as the loading state. |
| The light table (slides on a lit table) | Magnets pull the handle toward a tick. Press lifts with a shadow; drag carries mass and lag. | Rejected. Measured in the prototype: the magnet moves the thumb 32px away from the finger at capture, which is a hard snap. Lift depends on shadows, which don't exist in the dark theme. It is paper again. |
| Surface tension (water on glass) | The handle clings to a boundary, then breaks free and catches up on an underdamped spring. | Rejected. Cling-and-release is a snap with a pop: 13px in the prototype. A wobble is charming once and tiring by the hundredth time, and it pulls attention away from the photos. |

---

## 2. Principles

1. **The finger always wins.** Direct manipulation is 1:1 and is never smoothed, delayed, snapped or slowed, including under reduced motion. Assistance only bends how content responds, never where the finger is.
2. **Weight, not bounce.** Every spring is critically damped (ζ = 1). Visible overshoot comes only from momentum the user supplied, and it is never added.
3. **Velocity is honoured.** Every release hands its measured velocity to the next spring. Decisions (dismiss or stay, which stop, which density) use the projected position: position plus velocity × 0.18s.
4. **Everything can be caught.** A touch on a moving object holds it where it is, at its current value with zero velocity. No animation blocks input or queues behind another.
5. **Focus is arrival.** Entrances are opacity plus a 1.5% scale settle. Exits lose focus: opacity plus a scale to 99% or 92%. Screens never slide unless they are spatially adjacent.
6. **Quiet hands.** Haptics confirm intent at thresholds and boundaries. They run at about 12 a second at most, never once per row or per frame, and always follow the system setting.
7. **Photos never wait and never perform.** Gestures never wait for decoding or inference. The photo grid never animates for decoration, and nothing reshuffles under a finger.

---

## 3. Physics

### 3.1 Spring model

Unit mass, stiffness `k`, damping ratio `ζ = 1` (critical). The angular frequency is `ω = √k`, and the 2% settle time is about `5.83 / ω` (the same relation as `LumaScrubTokens.criticallyDampedStiffness`). The solver is analytic: each frame advances position and velocity in closed form from the current state, so a retarget never restarts and there is no integration drift.

| Role | k | ζ | 2% settle | Progress at 50 / 100 / 150ms | Used for |
|---|---|---|---|---|---|
| `detent` | 2360 | 1 | 120ms | 0.71 / 0.96 / 0.99 | scrub release settle, small corrections |
| `lock` | 1400 | 1 | 155ms | 0.56 / 0.89 / 0.98 | selection lock, toggles, favourites, quick exits |
| `focus` | 900 | 1 | 195ms | 0.44 / 0.80 / 0.94 | small arrivals: chips, pills, bubble offset, dock edge, segmented thumb, snackbar |
| `carry` | 600 | 1 | 240ms | 0.35 / 0.70 / 0.88 | gesture hand-offs: sheets, cancel-returns, paging, pinch release, crop ratio |
| `glide` | 380 | 1 | 300ms | 0.26 / 0.58 / 0.79 | shared bounds, container transforms, FLIP reflow, search circle |
| `drift` | 160 | 1 | 460ms | 0.12 / 0.36 / 0.58 | ambient AI moves: rerank, develop reveal, glint |

The rule of thumb: the bigger the object and the further it travels, the softer the spring. A 40dp pill uses `focus`, a full-screen photo uses `glide`. Never use a spring softer than `drift` for anything a user is waiting on.

Rest precision scales with distance: a spring rests when it is within 0.05% of the distance it travelled, and never finer than 0.0005 of a unit. Compose equivalent: `visibilityThreshold` set per type. Use `Spring.DefaultDisplacementThreshold` for progress, and `0.5.dp` or `0.5px` for positions.

### 3.2 Velocity hand-off

- **Tracker:** least squares over the last 100ms of samples (Compose `VelocityTracker`, the default `Lsq2` strategy). If the last two samples are more than 60ms apart, the velocity is zero: the finger stopped before it lifted.
- **Into a progress spring:** a shared element animates progress `p` from snapshot A to snapshot B. To convert finger velocity `v` (px/s) into progress velocity, project it onto the travel vector `d = centre(B) − centre(A)`:
  `vp = (v · d) / |d|²`, clamped to [−4, 10] progress/s.
- **Into a position spring:** pass `v` directly: `Animatable.animateTo(target, carry, initialVelocity = v)`.
- **Decisions:** `projected = x + v × 0.18s`. Thresholds compare the projected position, not the raw one. A gentle long drag and a short flick therefore both work.
- **Flings** (grid content only) use the platform spline decay: `rememberSplineBasedDecay`. The date rail never flings. Its momentum belongs to the content.

### 3.3 Interruptibility

1. Every animated value lives in one `Animatable` held by its owner, never in a fire-and-forget `animate*AsState`, for anything a finger can touch.
2. Pointer down on a moving object calls `stop()`. The value stays where it is, velocity becomes zero, and the gesture continues from there. Example: grab a photo mid-open and you are dragging it.
3. A new target retargets from the current value and velocity (`animateTo` from the running state). Never `snapTo(start)`.
4. Two specs never fight over one value. If a gesture takes over, the animation's coroutine is cancelled.
5. Navigation during a transition (back while opening, a tab tap while switching) is just a new target on the same spring.
6. Nothing disables input during a transition. Tiles under a closing viewer are tappable from the frame the photo lands.

### 3.4 How motion responds to finger velocity

| Speed | Response |
|---|---|
| Release velocity | Carried as the initial velocity. The same spring with more velocity arrives sooner. It does not get bouncier. |
| Projection | Commits use x + 0.18 v, so a flick dismisses from 20dp and a slow drag needs about 120dp. |
| Detent strength | `s = 1 − smoothstep(80, 240 dp/s, smoothed finger speed)`. Fast movement switches detents off completely. |
| Haptic density | Month ticks only below 400 dp/s when months aren't detentable. Years always tick. There is a global cap of about 12 per second. |
| Label granularity | Bubble shows the day below 150 dp/s, the month below 700 dp/s, and only the year above that. |
| Image fidelity | Above 2500 px/s, recycled tiles swap instantly, nothing decodes, and cold tiles show their micro preview. When the scroll settles, decoding runs outward from the centre and tiles develop over 120ms. |

Finger speed is low-passed with a 60ms time constant before it drives anything, so a single jittery sample can't toggle a state.

### 3.5 The de-clicked detent (the subtle snap)

This replaces the position-pull model in `LumaDateAttraction` (capture window, max pull, hysteresis). The new model is a stateless, monotonic warp of the mapping from finger to content around each boundary `b`:

```
x  = (y − b) / w                 // y = finger position on the rail, w = half-window
f(y) = y − s·D·w · x(1 − x²)²     for |x| < 1, otherwise f(y) = y
gain f'(y) = 1 − s·D·(1 − x²)(1 − 5x²)
```

- At the boundary the gain is `1 − sD`. With the month depth D = 0.85, the content moves at 15% of finger speed: it lingers.
- At |x| ≈ 0.77 the gain peaks at `1 + 0.8sD`, which is about 1.68: the content is drawn in, then catches up.
- At the window edge the gain is exactly 1, and the function is smooth there. Outside the window the mapping is untouched, so long-range positions stay exact and the thumb still maps to the true date.
- The warp is monotonic because D < 1. It never moves backwards and has no dead zone.
- It is a pure function of position. That means no hysteresis, no tremor ping-pong and no state to reset.
- The thumb is drawn at the finger. Only the content and the bubble use `f(y)`.
- When `s` changes while the finger is still, the content shifts by at most `Δs·D·w·0.29`, which is under a millimetre on the rail. In practice this is invisible.

Measured in `c-scrubber.html`: across 6dp of slow finger travel through a year boundary, the content stays within ±0.3dp of the boundary, then catches up within the next 8dp.

**Release settle:** if `s > 0.5`, the finger is within `w/2` of `b`, and the content distance to the boundary is at most 1.5 rows, the content settles onto the boundary with `detent` (120ms). The prototype measured a 77px settle. Otherwise the content stays exactly where it was released.

**Which boundaries:** take the finest level (day, month, year) whose neighbouring boundaries are at least 16dp apart *under the finger* (spacing divided by the current gain). In a ten-year library the coarse rail has year detents (about 64dp apart). Fine mode (pull inward) brings months and then days into play. For a one-year library, months are detentable straight away. A year start is also the start of a month and a day, so it always uses the year's stronger parameters.

The same warp gives pinch-to-density its de-clicked stops (section 8b) and should be used for the straighten 0° detent in the editor (section 5), so that one physical idea runs through the whole product.

---

## 4. Tokens (Compose)

Mapping onto `core/designsystem/theme/LumaMotion.kt`. **Change** marks a proposed difference from the current file.

### 4.1 Springs

| Token | Compose | Change vs current |
|---|---|---|
| `LumaSprings.detent` | `spring(1f, 2360f)` | Same as `scrub.settleSpec()` (120ms). Named, and also used by pinch stops. |
| `LumaSprings.lock` | `spring(1f, 1400f)` | **Replaces `selection = spring(0.75f, 900f)`.** No bounce (principle 2). Used by the ring and inset, toggles and favourites. |
| `LumaSprings.focus` | `spring(1f, 900f)` | **New.** Replaces `tab` (tween 180), `datePillIn` (tween 120) and `snackbarEnter` (tween 200). |
| `LumaSprings.carry` | `spring(1f, 600f)` | **Replaces `sheetSettle = spring(1f, MediumLow=400)` and `sheetEnter` (tween 240 Decelerate).** Programmatic sheet entry and drag release share one physics. Also replaces `ratioChange = spring(1f, 500f)`. |
| `LumaSprings.glide` | `spring(1f, 380f)` | Same as `sharedBounds()`, renamed. Also used for container transforms and reflow. |
| `LumaSprings.drift` | `spring(1f, 160f)` | **New.** AI rerank, develop reveal, glint. |
| Dock pill | leading edge `lock`, trailing edge `focus` | **Replaces `dockSwitch` (tween 180).** Two `Animatable<Dp>`s for the left and right edges. |

### 4.2 Tweens and durations (kept for non-spatial fades)

| Token | Value | Change |
|---|---|---|
| `PRESS` | 90ms `PressIn` | unchanged |
| `PRESS_RELEASE` | 150ms `Standard` | unchanged |
| `FADE_REDUCED` | 120ms `Standard` | unchanged. The reduced-motion stand-in for every spatial move. |
| `CROSSFADE` | 180ms | unchanged (scrim) |
| `EXIT_QUICK` | 90ms linear-out | **New.** Chrome out before a close, outgoing tab. |
| `DEVELOP` | 120ms `Decelerate` | **New.** Micro preview to grid thumbnail, opacity only. |
| `DEVELOP_VIEWER` | 200ms `AccelerateDecelerate` | The viewer's quality swap: the old layer fades **out** over the new one, never the reverse (Google Photos teardown 2026-11-13 §3.3). Reduced motion cuts. |
| `LONG_PRESS` | `ViewConfiguration.getLongPressTimeout()` (400ms default) | **New** token. Never hard-code it. |
| `DATE_RAIL_IDLE_HIDE` | 1500ms | unchanged |
| `SNACKBAR_UNDO_VISIBLE` | 6000ms × a11y timeout | unchanged |
| `SNACKBAR_OUT` | `carry` spring, opacity + 16dp | **Change** from tween 160 |
| `DATE_PILL_IN` / `OUT` | appear `focus`, hide `glide` (opacity) | **Change** from tweens 120 / 220 |
| `SHIMMER_PERIOD` | 1400ms | **Scope change:** never on photo tiles. Photos use develop. Shimmer stays for text and metadata skeletons only. |
| `SHEET` | removed for enter and exit | **Change:** `carry`. The reduced variant is `FADE_REDUCED`. |

### 4.3 Distances and factors

| Token | Value | Meaning |
|---|---|---|
| `breathIn` | 1.015 → 1 | Arriving screen, search content, generated image |
| `breathOut` | 1 → 0.99 (screens), 1 → 0.985 (receding background) | Leaving or receding |
| `exitScale` | 0.92 | Item losing focus (delete, merge absorb, coarse result dropped) |
| `pressScale` | 0.975 | Tile or card press, 90ms |
| `lockRingFrom` | 1.18 | Selection ring closes from 118% |
| `selectionInset` | 4dp | Selected tile inset (existing component token) |
| `dismissScaleMin` | 0.70 | Viewer at full dismissal drag (600dp) |
| `projectionTime` | 0.18s | Commit projection |
| `viscousEdge` | `d·L/(|d|+L)`: overscroll L = 64dp, sheet past full L = 32dp, rail past ends L = 24dp, pinch past 3 or 7 columns L = ¼ level | Resistance past a limit |
| `cutDistance` | 2 viewports | Never animate scroll further than this; cut and develop instead |

### 4.4 Scrub tokens (proposed `LumaScrubTokens` v2)

| Field | Value | Change |
|---|---|---|
| `detentHalfWidth` | year 14dp, month 10dp, day 8dp, capped at 0.35 × local spacing | **Replaces** `captureWindow = 8dp` |
| `detentDepth` | year 0.90, month 0.85, day 0.70 | **Replaces** `maxPull = 0.35` |
| `assistFadeStart` / `End` | 80 / 240 dp/s (smoothstep) | **Replaces** `maxAssistVelocity = 120dp/s` (a hard cut) |
| `minDetentSpacing` | 16dp under the finger | **New** |
| `speedSmoothing` | 60ms low-pass | **New** |
| `releaseHysteresis` | removed | **Removed:** the warp is stateless |
| `settleMillis` | 120ms (detent) | unchanged |
| `settleMaxDistance` | 1.5 rows | **New** |
| `fineGain` | 1 → ¼ over 48–96dp inward, ¼ → 1⁄16 over 140–190dp, interpolated in log space | **New** (formalises the spec's inward pull) |
| `bubbleFingerOffset` | 56dp active, 18dp passive, moved on `focus` | unchanged (56). The passive value is new. |
| `bubbleTextMaxRate` | 16 Hz | **New** |
| `hapticMinIntervalMillis` | 80ms | unchanged |
| `monthTickMaxSpeed` | 400 dp/s (when months aren't detentable) | **New** |

`LumaDateAttraction` becomes `LumaDetentWarp` (pure, unit-testable): `fun warp(y, b, w, depth, s): Float`, `fun gain(...)`, `fun shouldSettle(...)`. The existing unit tests change their expectations and keep their structure.

### 4.5 Sketch (for the designsystem owner; not applied)

```kotlin
@Immutable
object LumaSprings {
    fun <T> detent() = spring<T>(dampingRatio = 1f, stiffness = 2360f)
    fun <T> lock()   = spring<T>(dampingRatio = 1f, stiffness = 1400f)
    fun <T> focus()  = spring<T>(dampingRatio = 1f, stiffness = 900f)
    fun <T> carry()  = spring<T>(dampingRatio = 1f, stiffness = 600f)
    fun <T> glide()  = spring<T>(dampingRatio = 1f, stiffness = 380f)
    fun <T> drift()  = spring<T>(dampingRatio = 1f, stiffness = 160f)
}
// LumaMotion.reduced: every spatial spec above resolves to snap() for position/scale and
// tween(FADE_REDUCED) for opacity. Direct-manipulation values are never animated at all.
```

---

## 5. Haptic choreography

Rules: few, quiet, and only where intent needs confirming. A tick is dropped if any other haptic fired within the last 50ms, or the same tick within its minimum gap. Commits (`LONG_PRESS`, `CONFIRM`, `REJECT`) always fire. `View.performHapticFeedback` already honours the system touch-feedback setting, and Gallery's own switch sits on top of it. Turning haptics off never removes a function.

| Moment | API 34+ | Fallback | Limit |
|---|---|---|---|
| Rail acquired, scrub begins | `GESTURE_THRESHOLD_ACTIVATE` | `GESTURE_START` (30), else `CLOCK_TICK` | once per grab |
| Year boundary crossed (content, not finger) | `SEGMENT_TICK` | `CLOCK_TICK` | ≥ 80ms; wins over a month tick in the same window |
| Month boundary crossed | `SEGMENT_FREQUENT_TICK` | `CLOCK_TICK` | ≥ 80ms; only when months are detentable or speed < 400 dp/s |
| Day boundary crossed (fine mode) | `SEGMENT_FREQUENT_TICK` | `CLOCK_TICK` | ≥ 80ms |
| Scrub release settle, fine-mode stage change | none | none | The bubble caption says it |
| Pinch passes a density stop | `SEGMENT_TICK` | `CLOCK_TICK` | once per stop crossed |
| Viewer drag-to-dismiss: projected past the commit point | `GESTURE_THRESHOLD_ACTIVATE` | none | on each arm |
| … and back above it | `GESTURE_THRESHOLD_DEACTIVATE` | none | on each disarm |
| Predictive back | none | none | The system owns back feedback |
| Long press enters selection | `LONG_PRESS` | `LONG_PRESS` | once |
| Tap toggles a selection | `TOGGLE_ON` / `TOGGLE_OFF` | `CLOCK_TICK` | per tap |
| Drag-select reaches a new row | `SEGMENT_FREQUENT_TICK` | `CLOCK_TICK` | ≥ 50ms; per row, never per tile |
| Select all | `TOGGLE_ON` | `CLOCK_TICK` | once |
| Favourite on / off | `TOGGLE_ON` / `TOGGLE_OFF` | `CLOCK_TICK` | per action |
| Moved to trash, moved to folder, merged faces, added to wardrobe | `CONFIRM` (30+) | `CONTEXT_CLICK` | per commit |
| Undo | none | none | The snackbar is the feedback |
| Straighten reaches 0° (entering ±0.6°, approaching only) | `SEGMENT_TICK` | `CLOCK_TICK` | re-arms after leaving by 1.2° |
| Adjustment slider reaches neutral | `SEGMENT_TICK` | `CLOCK_TICK` | same re-arm rule |
| Drag of photos lifts (organise by drag) | `DRAG_START` (34) | `LONG_PRESS` | once |
| Drag enters a valid drop target | `SEGMENT_TICK` | `CLOCK_TICK` | ≥ 120ms per target |
| Drop accepted / refused | `CONFIRM` / `REJECT` | `CONTEXT_CLICK` / `LONG_PRESS` | once |
| AI results ready, wardrobe reveal, first-run complete | none | none | Calm by design |

Intensity: `HapticFeedbackConstants` don't take an amplitude, and that is intentional: OEM tuning comes for free. If device QA finds `SEGMENT_FREQUENT_TICK` too strong on some hardware, the optional upgrade on API 31+ is `VibrationEffect.startComposition()` with `PRIMITIVE_LOW_TICK` at scale 0.35 (months and days), `PRIMITIVE_TICK` at 0.6 (years and stops) and `PRIMITIVE_CLICK` at 0.7 (lock), gated on `Vibrator.arePrimitivesSupported`. That path needs `VIBRATE` and its own check of the haptic setting, so it is not the default.

The editor 0° detent uses the warp from 3.5 with angle as the coordinate (w = 0.6°, D = 0.8), instead of a capture window, so the dial lingers at zero rather than trapping. The existing `LumaDetentTokens.straightenWindowDegrees = 0.6f` becomes the half-width.

---

## 6. Reduced motion

Trigger: system "Remove animations" (`Settings.Global.ANIMATOR_DURATION_SCALE == 0`), or the app override. Reduced motion removes travel, scale and settle. It keeps short fades (120ms). It never slows or alters direct manipulation. Detents keep their haptics but lose the warp and the settle.

| Moment | Full motion | Reduced |
|---|---|---|
| Grid → viewer | glide shared bounds and crop, develop | Viewer fades in over 120ms at fit; tile untouched; preview swaps in without a fade |
| Viewer → grid | glide home with velocity | Fade out 120ms; the grid is already scrolled to the item |
| Drag to dismiss | follows finger, scales | Still follows the finger (direct). Release: fade instead of flying home |
| Pinch density | continuous interpolation, warp stops | Follows the fingers, with no warp. Release snaps to the nearest stop; a 120ms crossfade between layouts |
| Scrubber | warp, settle, bubble roll | Linear mapping, no settle, bubble text swaps. Ticks remain |
| Sheets | carry spring | 120ms fade at the target stop; drag still 1:1 |
| Predictive back | scale and translate preview | Opacity preview only (1 → 0.8) |
| Dock pill | two-edge springs | Jumps; the label colour crossfades in 120ms |
| Tab switch | rack focus | 120ms crossfade |
| Screen push / back | page push: one full screen from the logical end, the other page parallaxes a quarter width | 120ms cross-fade, no travel |
| AI Search circle | container transform | Search fades in 120ms; the circle stays put |
| Selection | lock ring, inset, ripple-out of empty rings | Ring, inset and check appear at once; empty rings appear together |
| Delete / undo | focus-out, FLIP glide | Items disappear, neighbours jump; the snackbar fades |
| AI thinking | petals dim in sequence | Static sparkle plus the determinate hairline |
| Glint, develop reveal | drift | None; the image swaps after a 120ms fade |
| First-run arrival | tiles develop | Tiles appear |

---

## 7. Performance rules

These follow `CLAUDE.md` "Performance rules (non-negotiable)".

### 7.1 Compose implementation contract

- **Draw-phase reads only.** Animated values are read inside `Modifier.graphicsLayer { }` (translation, scale, alpha, `shape` + `clip`), `Modifier.offset { }` (lambda form), `drawBehind` / `drawWithCache`, or a custom `Modifier.Node`'s `draw`. Reading an `Animatable.value` in composition is a defect.
- **No recomposition per frame.** Composables recompose on state *transitions* (opened, selected, density changed), never on animation ticks. Coarse derived values (the column-count label, bubble text at 16 Hz or less, counts at 4 Hz or less) go through `derivedStateOf` with stepping.
- **No layout per frame.** Nothing animates `width`, `height`, padding or `Modifier.layout` measurement during a gesture. Shared bounds use `SharedTransitionLayout` with `boundsTransform = glide`, rendered in the overlay, plus the clip shape on a `graphicsLayer`. The pinch transition is one draw node over the visible tiles (section 8b), not a `LazyVerticalGrid` relayout.
- **No allocation in frames.** Rects, paths and snapshot objects are reused (`MutableRect`, cached `Path`). Spring math is two `exp`/`cos` calls per value.
- **One loop.** Many values can animate on one `withFrameNanos` loop per screen, as `Lens` does, rather than one coroutine per tile. FLIP reflow of 30 tiles is one `Animatable<Float>` progress with per-tile deltas computed once.

### 7.2 Never animated during scroll or fling

- Thumbnail crossfades above 2500 px/s: recycled tiles swap instantly.
- Shimmer on photo tiles (removed entirely).
- Date headers, section reflow, FLIP, AI reranking of the visible grid.
- Bubble text roll faster than 16 Hz.
- Anything requiring layout, blur, shadows or path clipping on scrolling content.
- Decoding: decoding pauses above 2500 px/s, then resumes outward from the centre on settle.

### 7.3 Budgets at 120 Hz (8.33ms per frame)

| Work | Budget (p95, release build, physical device) |
|---|---|
| UI thread per scroll or gesture frame | ≤ 4ms, of which animation evaluation is ≤ 0.3ms |
| RenderThread per frame | ≤ 4ms |
| Input to first visible response (press, grab) | the next frame (≤ 8.3ms after the event is delivered) |
| Tap to the viewer's first frame of movement | same frame as the up event; preview decode starts on down |
| Pinch frame with 7 columns (about 112 tiles) | ≤ 3ms UI thread, draw only |
| Scrub frame | one `scrollToItem`-equivalent per frame at most, with decode requests superseded |

Gate these with Macrobenchmark `FrameTimingMetric` (`frameOverrunMs` p95 ≤ 0, p99 ≤ one refresh interval) on the journeys already listed in `docs/design-system.md` section 8. Add pinch density and drag-to-dismiss.

### 7.4 Prototype audit (what was checked)

- `node tools/perf-lint/check_prototypes.mjs design/explorations/motion`: **0 errors, 0 warnings.** Accepted one-offs carry `perf-lint: ok` notes: boot-time segment measurement, drag-start geometry cache, resize measurement.
- Runtime mutation audit: a headless harness replays scripted interactions (open, page, dismiss, scrub, fine scrub, far jump, pinch 3→7, sheet drag and back, dock and search, long-press, drag-select, trash and undo, AI search, merge, wardrobe) with a `MutationObserver` recording every changed style property:
  - **Per-frame writes are `transform` and `opacity` only.**
  - The one paint-only exception is the corner radius of a single shared-element layer while it flies. That is `border-radius` on the clip in the viewer and the search circle, and it mirrors the `graphicsLayer` shape in Compose.
  - `width` and `height` are written once per photo (base size), never per frame. Recycled grid tiles change `background` and `visibility` only.
  - `display` changes only once per committed delete or undo, before a FLIP.
- No `innerHTML` rebuild during any interaction. Readouts and logs update their own text nodes (4 Hz or less). Grid pools are built once.
- Hit-testing during drag-select uses geometry cached once at drag start. No layout reads inside frames. Animation restarts use `element.animate()`, not reflow.
- Develop (focus) is an opacity crossfade over a static soft layer. No animated `filter`. The CSS blur in the prototypes stands in for an upscaled 32px micro preview; there is no live blur in the app.

---

## 8. Choreography

F = frame at 120 Hz (8.33ms). Times run from the triggering event. Progress values come from the spring tables in 3.1.

### a. Grid → viewer and viewer → grid (`a-viewer.html`)

**Model.** The photo is always one *snapshot*: {clip rect, image rect, corner radius}. The open is `lerp(tileSnap, fitSnap, p)`. The tile snapshot is the tile's rect with the photo's centre crop (the image rect covers the tile); the fit snapshot is the full image fitted to the screen. Bounds, crop and corners all ride one progress `p` on `glide`.

| Time | Frame | What happens |
|---|---|---|
| down | F0 | A warm wash acknowledges the press (90ms); the photo keeps its exact bounds so the shared-element source never twitches. Preview warm-up currently starts on the committed tap; it must not delay motion. |
| up | F0 | The cached grid thumbnail is promoted into the overlay at the captured tile rect. Flight progress starts immediately, with no timer or decode-readiness wait. The source becomes a hole only after the overlay actually draws replacement pixels; an empty draw or completed motion cannot hide it. Viewer canvas opacity follows `p`. |
| 0–300ms | F0–F36 | `p` on glide: 0.26 at F6, 0.58 at F12, 0.79 at F18, 0.90 at F24, 0.98 at F36. The crop opens from square to full aspect while the bounds grow; corners go 8 → 0dp. |
| ~90–180ms | F11–F22 | Screen preview lands (warm-path design target, not a delivery deadline). Sharper pixels develop independently through the quality fade. On a cold path the soft image stays longer; motion never waits. The cached thumbnail preserves the whole frame: its centre crop fills the initial tile, and the same frame opens into the image's fitted aspect without invented edge strips. |
| p ≥ 0.55 | ~F13 | Chrome (top bar, actions) fades in on `focus`. No travel. |
| — | — | Tile detail promotion (region decoding for zoom) starts only after rest. |

**One opening owner.** The tapped photo exclusively owns the transform and readiness callbacks
throughout `Opening`. If a prepended window temporarily leaves the pager's settled index on another
item, that orphaned page is neither rendered nor decoded until the pager reanchors. Neighbours
prepare after the flight. A missing thumbnail plus a suspended decode leaves the source tile intact,
even after motion finishes; only a real image draw transfers that ownership to the overlay.

**Close (back button, back gesture, Esc).** Chrome fades out on `lock` (about 90ms visible). Before the first frame, the grid scrolls *instantly* (it is hidden under the viewer) so that the current photo's tile is on screen, with half a row of margin from the nearest edge. Paging to another photo already does this the moment the page settles, so a dismissal drag reveals the right part of the grid. Then `p` glides from the current snapshot to the tile snapshot. The hole fills in the frame the photo lands. If the photo's tile no longer exists (deleted, filtered), target the surviving neighbour identified by media ID and local offset. If there is no neighbour, lose focus in place (0.92 and fade, `lock`).

**Drag to dismiss** (only at fit scale; vertical intent after 8dp of slop):
- The image follows the finger 1:1. Scale = 1 − 0.3 × clamp(dy / 600dp). The scale pivots on the grab point, so the pixel under the finger stays under the finger.
- Upward movement meets the viscous edge (L = 48dp). Viewer canvas opacity = 1 − 0.92 × clamp(dy / 260dp), so the grid and its waiting hole show through.
- Arm and disarm haptics follow the projected position crossing 120dp (section 5).
- **Release:** if `dy + 0.18 vy > 120dp` or `vy > 900dp/s`, close from the *current* snapshot. The finger velocity is projected onto the path to the tile (3.2), so a hard flick lands in about 200ms. Otherwise return to fit on `carry` with the opposite projected velocity.
- **Mid-flight catch:** touching the photo while it opens or closes stops `p`, and the drag continues from the current snapshot.

**Paging:** horizontal intent at fit. The neighbours sit at ±(screen + 16dp) and follow 1:1, with the viscous edge at the ends. Release uses the projected dx past half the width, or |vx| above that, and lands on `carry` with velocity.

**Predictive back (Android 14+):** it is the same dismissal, previewed. Back progress (already eased by the platform) scales the photo 1 → 0.9 toward the opposite edge and shifts it 8dp toward the gesture edge; the canvas drops to 65%. On commit, close (glide) from the current snapshot. On cancel, return on `carry`.

### b. Pinch density, 3 ↔ 4 ↔ 5 ↔ 7 (`b-pinch.html`)

These densities come from this brief. `docs/design-system.md` lists 2/3/4/6. Recommendation: 3/4/5/7 on phones, with 2 available in the View sheet only. The design-system owner should confirm.

- **Continuous level `L`** (0..3 indexes [3, 4, 5, 7]). Pinch scale maps to tile size by log interpolation between the neighbouring layouts' tile sizes, so equal finger ratios feel like equal steps.
- **Every visible tile is drawn at `lerp(rectInLayoutA, rectInLayoutB, frac(L))`.** Headers interpolate their y. The grid moves as one fabric. The rects of all four layouts are precomputed once per data change, for the visible window plus a margin.
- **Anchor:** on pinch start, find the item under the centroid and its fractional point (u, v). Every frame, solve offsetX and scrollY so that point sits under the current centroid. The prototype measured 0.0px drift on both axes through the full 3 → 7 pinch. This also gives two-finger panning for free.
- **De-clicked stops:** `L = warp(raw, nearestStop, w = 0.22 level, D = 0.75, s)`, with `s` from the pinch speed (it fades between 0.6 and 2.2 levels/s). A slow pinch lingers at each density.
- **Ends:** beyond 3 or 7 columns, a viscous edge of at most a quarter step magnifies the grid around the anchor.
- **Release:** target = round(L + 0.18 × dL/dt), clamped to 0..3. Spring `L` on `carry` with dL/dt as the velocity. Keep the anchor's y at the release centroid while `offsetX` springs to 0 (the grid's edges realign). At rest, clamp the scroll into bounds on `carry`. The anchor outline in the prototype is a study aid and does not ship.
- **Frames:** the gesture is draw-only. On rest, the real `LazyVerticalGrid` is recomposed at the new column count with `scrollToItem(anchorIndex, offset)` computed from the anchor, in the same frame the transition layer is removed. Thumbnails are not re-decoded for density changes; the next decode at the new size happens on settle.
- **Accessible path:** View sheet density control, plus Ctrl + / − with a keyboard. Each step runs `L` on `glide` around the screen centre.

### c. Date scrubber (`c-scrubber.html`)

| Phase | Behaviour |
|---|---|
| Rest | The rail is invisible. It appears on any deliberate scroll (`focus` opacity), and on hover with a mouse or stylus. It hides after 1500ms idle (`glide`). It has a 48dp hit area and a 3dp visual. |
| Passive scroll | The thumb tracks the scroll. The bubble (sand pill, connector hairline) shows the full date 18dp from the rail, or month and year during a fling over 3000 px/s. No detents, no haptics. |
| Grab | Haptic `GESTURE_THRESHOLD_ACTIVATE`. The thumb widens to 8dp and turns bronze. The bubble slides out to 56dp from the rail on `focus`. Pressing away from the thumb jumps there. If the jump is more than 2 viewports, it is a *cut*: the content fades to 0 and back on `focus` with develop. Otherwise it is direct. |
| Scrub | Thumb = finger (coarse). Content = `warp(finger)` around the active detent level (3.5). Bubble text granularity follows speed. Its text changes at most 16 times a second, with a 3dp roll in the direction of travel (90ms, `Decelerate`). |
| Fine | Pulling inward reduces the gain to ¼ and then 1⁄16, interpolated in log space so it never steps. The caption reads "By month" or "By day". Detents re-qualify with the new spacing, so months and then days become de-clicked. |
| Fling on the rail | None. The rail is absolute; release is where you are. Momentum belongs to the content. |
| Release | Settle within 1.5 rows (3.5), otherwise stay. The bubble returns to 18dp. Then the 1500ms idle hide. |
| Far jump, cold thumbnails | Destination tiles paint their micro preview: a ThumbHash-class 32px preview stored in the catalog, about 25 bytes per item, 2.5MB per 100k items. It is upscaled with bilinear filtering, which is free and soft. No decoding runs while content moves over 2500 px/s. On settle, decoding runs outward from the viewport centre in batches, and each tile develops over 120ms when its bitmap arrives. Warm tiles swap instantly. |
| Back to where you were | After a jump of more than 3 viewports, a chip "Back to 24 Aug 2026" fades in on `focus` beneath the header for 6s. Tapping it cuts back. Abandoning a scrub (system back during the drag) restores the start position the same way. |
| Accessibility | The rail is an adjustable control: Up and Down move a month, Page Up and Page Down move a year. TalkBack reads the landed value only. The date picker remains the alternative. |

**Implementation status (25 November 2026).** The All rail now implements the rest mark, the label
granularity table (year above 700dp/s, month above 150, day below), the de-clicked warp with
year/month levels and the release-settle rule. The bubble is the finger-clear label; the small
month label remains next to the thumb. A floating day pill replaces the header once it scrolls
away, and the pinch names its stop. See
[the Google Photos study](../research/competitive/google-photos-ui-re-2026-11-25.md).

### d. Sheets, dialogs, predictive back (`d-sheets.html`)

- **Enter:** visible height 0 → half stop (470dp in the prototype; real stops come from the content) on `carry`. The scrim is not animated separately: `alpha = 0.32 × clamp(h / halfStop)`, so drag and animation can never disagree. Content does not stagger in.
- **Drag:** 1:1. Past full height, the viscous edge applies (L = 32dp). A drag on scrollable content hands over to the sheet only when the content is at its top (nested scroll `onPreScroll` / `onPostFling`).
- **Release:** proj = h + 0.18 v. Dismiss if proj < ½ of the half stop, otherwise go to the nearest stop, on `carry` with v.
- **Predictive back:** `BackEventCompat.progress` p (the platform eases it) → scale 1 → 0.95 pivoted at bottom centre, translateY + 16dp × p, scrim × (1 − 0.4p). Commit: `carry` to closed from the current transform, with scale returning to 1 at the same time. Cancel: p → 0 on `carry`. Use `PredictiveBackHandler` in the host (resolves design-system open decision 4: the sheet should own predictive back via `activity-compose`).
- **Dialog:** scrim `CROSSFADE` 180ms. Card opacity 0 → 1 and scale 0.96 → 1 on `focus`. Exit on `lock` (about 120ms visible). Predictive back: scale × (1 − 0.06p), opacity × (1 − 0.2p).
- No haptics, except `CONFIRM` when a destructive action commits.

### e. Dock, root tabs, AI Search (`e-dock.html`)

- **Dock pill:** the left and right edges are separate `Animatable`s. The edge leading the direction of travel uses `lock`; the trailing edge uses `focus`. Mid-travel the pill stretches a few dp toward its destination and gathers as it lands. There is no overshoot and the shape is never gooey. Draw it as two caps plus a scaled middle, or one `drawRoundRect` from edge to edge in `drawBehind`. The label colour crossfades in 120ms.
- **One dock, session springs (25 November 2026):** only the root on top composes the floating dock; the outgoing root yields it in the same composition, so a root switch never draws two pills for a frame. The pill springs are hoisted to the host (`LumaDockPillState`), so the re-created dock still travels from the previous destination instead of snapping. A viewer overlay keeps the root under it as the dock owner; a child task owns its chrome and the dock is absent.
- **Dock press (25 November 2026):** the tab is 60dp with a 48dp sand pill. Pressing deepens *that pill* behind the icon and label at the pill's own height, with the target's width; it never paints a full-target oval over the content. 90ms in, 150ms out, drawn in the indication node's draw phase so the tab does not recompose.
- **Root tab switch ("rack focus", implemented 25 November 2026):** the content arrives on `focus` as a 6% opacity settle (1 → 0.94 → 1, draw-phase only), with **no travel and no scale**; the dock is the only thing that moves. The old scene is not kept composed (two full roots in a crossfade cost more than the dissolve is worth), so the incoming starts at 94% rather than 0 and the canvas never flashes. The dock's pill springs are hoisted to the host, so it travels between destinations even though the dock itself is owned by the new root. Scroll positions are per tab and preserved. Earlier proposal (scale 0.99 / 1.015) was rejected: it moved the dock and its tap targets.
  - Re-tapping the active tab scrolls to top. If it is more than 2 screens away, cut to 1 screen away, then `glide`.
- **AI Search circle → search field (container transform, `glide`):**

| Progress | What happens |
|---|---|
| F0 | The circle hides. The morph surface takes its exact bounds in the same frame. |
| 0 → 1 | The morph bounds go from the 52dp circle to the field rect (16dp margins, 52dp high). Corners stay 26dp (pill); in Compose the shape is read in the draw phase. The glass icon travels from the circle centre to the field's leading slot. The sparkle turns 90°. |
| 0 → 0.6 | The screen behind loses focus (opacity → 0, scale → 0.985). The dock fades out and lowers 12dp by p = 0.35. |
| 0.55 → 1 | Placeholder and caret, then suggestions (one group, scale 1.015 → 1). |
| 0.7 → 1 | The glass hands over to the back arrow in the same slot. |
| +60ms | The keyboard follows the platform IME animation (`WindowInsetsAnimationCompat`). The field never waits for it. |

  Close reverses on `glide`, and the keyboard retracts on `carry`.

### f. Press, selection, drag-select, delete → undo, favourites (`f-selection.html`)

- **Press:** a warm wash, `PRESS` 90ms in. Media tiles keep fixed image bounds: a pre-flight shrink would move their drawn edges away from the shared-element source rect. Cards may still use the 0.975 press token. Release is `PRESS_RELEASE` 150ms. A 30ms tap shows the full wash (design-system `LumaIndication`).
- **Long press** (`LONG_PRESS` timeout): haptic `LONG_PRESS`. The tile **locks focus**: it insets 4dp and the ring closes from 118% on `lock` (about 155ms). The check appears from 0.8 → 1. The other visible tiles' empty rings fade in on `focus`, delayed by distance from the finger (0.08ms per dp, capped at 160ms), so focus spreads outward from the touch. Off-screen tiles get rings at once, with no animation.
- **Chrome:** the header and dock "rack focus" into the selection header and action bar, on one `focus` progress. The count updates its own text node.
- **Drag-select** (continue holding, or start a drag on any tile while selecting): the range runs from the anchor to the current tile in reading order. Tiles leaving the range revert to their pre-drag state. Haptics fire per new row (≥ 50ms). **Auto-scroll** in a 72dp edge zone: speed = 1400 dp/s × depth², and the hit test re-runs as the content moves under a still finger. Geometry is cached at drag start.
- **Tap while selecting** toggles, with `TOGGLE_*`. When the last item is deselected, selection mode exits.
- **Trash:** haptic `CONFIRM`. Selected tiles lose focus (opacity → 0, scale → 0.92) on `focus`. At +90ms the remaining tiles reflow with FLIP: one read, one layout, then transforms on `glide`, staggered 10ms in reading order and capped at 120ms. The snackbar enters on `focus` from 16dp below, with the thumbnail of the first photo.
- **Undo** reverses the same sequence: neighbours glide back, and the restored tiles come into focus (0.92 → 1).
- **Favourite:** a heart locks onto each selected tile (scale 0.6 → 1 and opacity, `lock`) with `TOGGLE_ON`.
- **Exit selection** (X, back): rings and checks release on `lock`. Empty rings fade together.

### g. AI moments (`g-ai.html`)

- **Thinking without spinners.** The sparkle's four petals dim in sequence, like aperture blades: 1200ms period, 150ms phase offset per petal, opacity 1 → 0.35 → 1. This runs only while work is running, and never longer than the work. Real progress is a 2dp bronze hairline under the field, `scaleX` on `drift`. It is determinate whenever the denominator is known, for example candidate vectors scored out of the library size. Status text updates at 4 Hz or less.
- **Coarse then refined:**

| Time | What happens |
|---|---|
| 0 | Query committed. Petals, hairline and status ("Looking through 7,651 photos"). |
| ~220ms | Coarse results (approximate nearest neighbours over cached vectors) arrive in reading order, 18ms apart. Each comes into focus (opacity, 0.985 → 1) as a soft preview, then develops when its thumbnail decodes. |
| ~900ms | The refined ranking lands. Dropped results lose focus in place (`lock`). After 160ms, one FLIP moves the survivors to their new places on `drift` (about 460ms). New results enter into focus 120ms later. The petals stop, the hairline completes and fades, and the glint plays. |
| touched first | If the user has touched or scrolled the results before the refinement arrives, nothing moves. A quiet "Show refined results" pill fades in on `focus`. Results never move under a finger (principle 7). |

- **The glint:** one band of light crosses the sparkle glyph (masked to its shape) on `drift`, once, when an AI result lands. It never loops or repeats. It is the brand's only "magic" moment, and that is why it stays rare.
- **Face-group merge:** "Same" → `CONFIRM`. The unnamed group's cover glides onto Asha's (`glide`, scale to 0.92, opacity fades out over the last 45%). When it lands, Asha's cover locks focus (ring from about 111%, `lock`) and the count rolls from 482 to 505: old number up 14dp and out, new one up from below, on `lock`. The suggestion card loses focus, and the grid reflows (FLIP `glide`). The snackbar reads "Merged into Asha" with Undo, which reverses everything.
- **Wardrobe generation reveal:** while generating, the petals and status run ("Making a clean product shot on this phone"). A point of light traces the garment's outline at 1.6s per lap. In Compose this is `PathMeasure.getPosition` → `graphicsLayer` translation. The reveal is a development: the generated shot comes into focus over the source on `drift` (opacity, 1.015 → 1), and the source fades from 40% to 100% of progress. Then the "Generated preview" label arrives (`focus`) with the glint. "Hold to compare" springs between the two on `focus` while held. The label is never omitted (design-system AI rules).

### h. First-run indexing (motion only; screens by the first-run agent)

The library comes into focus. Nothing celebrates.

| Phase | Motion |
|---|---|
| Permission granted | The All grid appears immediately: header, then tile slots in sand. MediaStore pages in newest first. Each tile develops (opacity 0 → 1, `DEVELOP` 120ms) when its system thumbnail arrives. There is no stagger beyond natural arrival order, at most one arrival wave per frame, and nothing above the viewport changes height. |
| Counting | The header count ("2,140 photos") updates its text node at 4 Hz or less, with tabular figures and a fixed-width slot. |
| AI indexing (background, can take hours) | The AI Search circle gets a determinate 1.5dp bronze progress ring around its edge: `drawArc` in the draw phase, sweep updated at 4 Hz or less and eased on `drift` between updates. This is the "progress ring that doubles as an indicator" from the creative brief. The petals do not run for background work; thinking petals are for work the user is waiting on. |
| Scrolling during indexing | Arriving tiles off-screen never animate. Indexing yields to scroll (spec). The ring keeps updating. |
| Index ready | The ring completes, then fades on `drift`. The sparkle glints once. No haptic, no toast unless the first-run agent's copy calls for one. |
| Reduced motion | Tiles appear, the ring steps, no glint. |

### i. Screens: push and back (`NavDisplay`, Navigation 3)

Applies to every non-overlay destination: root tabs, child screens, pickers, settings. A dock tap is a back-stack push, so it uses this page push too; the dock pill itself keeps the springs in 8e. The Viewer is the exception (below).

- **Axis.** The logical end is the right in LTR and the left in RTL (`LocalLayoutDirection` only flips the sign; it never flips the semantics). No transition scales a scene, and `sizeTransform` is always `null`. Both are deliberate: animating the AnimatedContent container size, or using the platform default predictive scale-out, shrinks the whole view toward its middle on Back.
- **Push.** The new destination enters from the logical end at one full width on `glide` (critically damped, about 300ms). The outgoing destination recedes **18%** toward the start on the same spring and stays **opaque**: two physical pages, one covering the other. There is no fade. A crossfade at this distance washes the seam and lets the canvas show through on the way (the 25 November pass removed it); depth comes from the parallax, not from dissolving the page under the finger.
- **Back.** The exact reverse. The popped destination leaves toward the logical end at a full width, fully opaque, and the previous destination returns from 18% past the start. The previous page is underneath (Navigation 3 lowers the target z-index on pop), which gives the reveal without a hole.
- **Predictive back.** The gesture previews the committed Back transform. The swipe edge is ignored on purpose so cancelling and committing move in the same direction, with no snap. There is no scale and no dimming.
- **Interruption.** Every entering/leaving value is a Compose animation inside `AnimatedContent`, which retargets from its current value and velocity. Back during a push continues from where the screen is; it never restarts or snaps. Only transforms and opacity are animated; no layout property changes.
- **Overlay scenes.** The Viewer owns its shared-bounds open/close, canvas, chrome and predictive back. The navigation host adds no fade, scale or travel: even the default scene fade would hide the first flight frames and linger after the photo lands.
- **Reduced motion.** No travel: a 120ms cross-fade (`FADE_REDUCED`) in both directions. Nothing else changes.

---

## 9. Accessibility

- Every gesture-led moment has an explicit control. The viewer has back and next/previous actions. Density has the View sheet and keyboard shortcuts. The scrubber is an adjustable control with a date picker. Selection has Select all and a toggle per item. Dismissal has a back button.
- Motion never carries meaning alone. Selected tiles show a check (not just an inset), refined results announce their count, and generated images are always labelled.
- Font scale 1.3–2.0 doesn't change any physics. Springs act on positions, not on text metrics. The bubble and pill widths come from measured text.
- TalkBack announces landed states only: "June 2024", "4 columns", "3 selected". It never reads intermediate values during a scrub or pinch.

## 10. To tune on devices

1. The detent depth and width (0.85, 10dp) against perceived control, A/B against detents off. The prototype has the toggle.
2. The `glide` stiffness for the viewer on large phones and foldables. A size-scaled stiffness `k = 380 × (412dp / width)^0.5` may suit tablets.
3. The 0.18s projection constant against accidental dismissals.
4. Whether `SEGMENT_FREQUENT_TICK` at 12 Hz feels like texture or noise on the Pixel 9, Galaxy S25 and one budget device.
5. The micro-preview format and size (ThumbHash vs 32px WebP) for the cold-jump look.

## 11. Prototype files

`design/explorations/motion/`: `index.html`, `00-candidates.html`, `a-viewer.html`, `b-pinch.html`, `c-scrubber.html`, `d-sheets.html`, `e-dock.html`, `f-selection.html`, `g-ai.html`, plus `lib/lens.js` (spring kernel, velocity tracker, warp, haptics visualiser, toolbar), `lib/lens.css` and `lib/phone.css` / `lib/phone.js` (dock, snackbar, chrome).
