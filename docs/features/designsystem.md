# :core:designsystem

## 1. What it does
Luma's Compose design system on `foundation` only (no Material 3): theme and tokens, ~60 components, the lens motion language, adaptive navigation, settings and diagnostics building blocks. Long reference: [docs/design-system.md](../design-system.md). Motion: [docs/design/motion.md](../design/motion.md).

Media-tile presses use the warm wash without scaling the photo. Their drawn edges therefore stay
aligned with the shared-element source bounds before a viewer opens. Selection no longer insets the
photo either (25 November 2026): the ring, scrim and check sit on its real bounds, so opening
selection cannot move the contact sheet. Other cards can still opt into
`LumaIndication.pressScaling`.

## 2. Entry points
Package `app.luma.designsystem` in `core/designsystem/src/main/kotlin/app/luma/designsystem/`.

| API | File | One line |
|---|---|---|
| `LumaTheme { }`, `LumaTheme.colors/typography/motion/…` | `theme/LumaTheme.kt` | Root; follows dark mode and Remove animations; `hapticsEnabled`, `reducedMotion` overrides. |
| `LumaText`, `LumaIcon`, `LumaSurface`, `Modifier.lumaClickable` | `foundation/LumaPrimitives.kt`, `LumaClickable.kt` | Basics; clickables use `LumaIndication` (no ripple). |
| `LumaButton`, `LumaIconButton`, `LumaLinkButton` | `component/LumaButtons.kt` | Sand primary, outline secondary, text, destructive. |
| `LumaMediaTile` | `component/LumaMediaTile.kt` | One-node grid cell: selection, badges, states, `alpha`/`hidden` hooks. |
| `LumaTileExpandButton` | `component/LumaTileExpand.kt` | The viewer affordance on every tile while selecting (subdued when unselected); 48dp target in comfortable cells, 36dp in dense ones. |
| `LumaShareReceiptSheet`, `LumaShareFacts` | `component/LumaShareReceipt.kt` | The one pre-chooser share receipt (count, bytes, location truth, Locked copy note) for All, People and Search. |
| `LumaPhotoFeedbackEffect`, `LumaConsentEffect`, `LumaConsentRequest` | `component/LumaPhotoFeedback.kt`, `LumaConsent.kt` | The one snackbar reader and system-consent launcher for photo writes on any surface. |
| `lumaGridGestures`, `LumaGridGestureHandler`, `LumaGridDragSelection`, `lumaGridIndexAt` | `gesture/LumaGridGestures.kt` | The one long-press + drag-to-select (and optional pinch) owner for every lazy photo grid. |
| `LumaRootDock(orientation)` | `component/LumaDock.kt` | Bottom dock or start-edge rail + AI Search circle. |
| `LumaScaffold`, `LumaChildScaffold` | `component/LumaScaffold.kt` | Child-task chrome: a `topBar` laid out above content, bottom bar above the navigation inset, snackbar and overlays last. |
| `LumaRootScaffold`, `LumaRootInsets`, `rememberLumaRootInsets` | `component/LumaRootScaffold.kt` | Root chrome with the floating dock: the only place that measures the dock clearance, safe horizontal/navigation insets and the status-bar inset. Hosts the optional root swipe and the quiet status-bar fade over scrolling grids. |
| `RootPaging`, `RootSwipe`, `RootPageGesture`, `Modifier.rootPageSwipe` | `component/LumaRootPaging.kt` | The gated All/Folders/Explore swipe: pure axis/edge/commit decisions (tested) plus the recogniser. |
| `LumaPageArrival`, `PageArrivalRequest`, `Modifier.lumaPageArrival`, `Modifier.stationaryPageHeader` | `foundation/LumaPageArrival.kt` | One-shot draw-only root body arrival (final 8% opacity over 160ms) and the stationary header boundary; consumed once and never replayed on restore or child return. |
| `PhotoGridTarget`, `rememberLazyPhotoGridTarget` | `photo/PhotoGridTarget.kt` | A photo grid as the viewer's shared-element source: a media tile rect, the one hidden tile and settle-to-media. `:app` provides one holder per navigation entry so Folder, Person and Search can own their own grid. |
| `LumaUnderlineTabs` | `component/LumaUnderlineTabs.kt` | Text scope tabs with a short travelling underline and 48dp targets; scrolls for large type and localisation. Used by Folders. |
| `LumaSegmentedControl`, `LumaSwitch`, `LumaCheckbox`, `LumaRadioCard` | `LumaSegmentedControl.kt`, `LumaSelectionControls.kt` | Local switches and toggles. |
| `LumaToolRail`, `LumaTool` | `component/LumaToolRail.kt` | A mode/tool rail with natural item widths, 48 dp targets, icon + word, Tab semantics, and a non-colour `badge` dot (announced as “Changed”). It centres the tools when they fit, scrolls instead of squeezing labels when they don't, and animates the selected tool to the centre (instant under reduced motion). Used by the image editor, video editor and collage tray so a fourth mode or a 2.0 font scale stays reachable. |
| `LumaListRow`, `LumaStatusRow` | `component/LumaRows.kt` | 56/72dp rows. |
| `LumaBottomSheet`, `LumaDialog`, `LumaSnackbarHost` | `component/LumaOverlays.kt` | Predictive back, carry springs, IME-safe sheets, and a compact feedback deck: one readable card plus receding slivers, a count handle that fans on request, paused hidden timers, and a visible dismiss/swipe per card (6s Undo; 4s confirmation). |
| `photoActionLabel/Icon`, `photoActionConfirm*`, `photoActionMessage`, `photoActionErrorText` | `photo/PhotoActionUi.kt` + `strings_photo_actions.xml` | The one set of words for delete, Locked moves, share, edit, add-to-collection and select-text, keyed by `core:model`'s `PhotoAction` and `PhotoSpace`. The grid batch bar and the viewer More sheet both read it, so a consequence cannot be rephrased on one surface. |
| `LumaStatePanel`, `LumaStatusLine`, `LumaSkeleton*` | `LumaStates.kt`, `LumaStatusLine.kt` | Empty/partial/unavailable/error. |
| `LumaProgressRing`, `LumaLinearProgress` | `component/LumaProgress.kt` | Lambda progress, draw-only. |
| `LumaSetting*Row`, `LumaBatteryThreshold`, `LumaThemePicker`, … | `LumaSettings.kt`, `LumaSettingsControls.kt`, `LumaReorder.kt` | The 16 settings components ([settings.md](../design/settings.md) §4). |
| `LumaSparkline`, `LumaHistogram`, `LumaLaneTimeline` | `component/LumaCharts.kt` | Diagnostics charts on `LumaRingSeries`/`LumaBarSeries`/`LumaLaneSeries`. |
| `LumaAiThinkingSparkle`, `LumaAiHairline` | `component/LumaAiMotion.kt` | Thinking petals, rare glint, AI progress hairline. |
| Lens helpers, window classes | `foundation/LumaLensMotion.kt`, `LumaSharedBounds.kt`, `LumaWindow.kt` | See §3. |

## 3. How it works
**Token layers** (components read only 2 and 3):
```
LumaPalette (raw hex) -> LumaColors (semantic roles, PearlLight / PearlDark) -> LumaComponentTokens.from(colors)
```
Other tokens (`LumaTypography`, `LumaShapes`, `LumaSpacing`/`LumaLayout`, `LumaMotion`, `LumaHaptics`, `LumaElevation`) are `@Immutable`, provided with `staticCompositionLocalOf`. `LumaChartColors` is the one component set with raw values (a validated data palette).

**Lens motion, which role when** (`LumaSprings`, all ζ = 1):

| Role | Settle | Use |
|---|---|---|
| `detent` | 120ms | scrub settle, pinch stops, battery knob |
| `lock` | 155ms | selection ring/inset/check, toggles, favourites, quick exits, dock leading edge |
| `focus` | 195ms | chips, pills, segment thumb, snackbar in, arrivals |
| `carry` | 240ms | gesture hand-offs: sheets, cancel-returns, paging, reorder settle |
| `glide` | 300ms | shared bounds, container transforms, FLIP reflow |
| `drift` | 460ms | ambient AI: rerank, hairline, glint |

Wrap with `motion.spatial(spec)` (snap when reduced) or `motion.opacity(spec)` (120ms fade). Helpers: `lensAnimateTo`/`carryTo` (velocity carried), `lumaArrival`/`lumaDevelop`/`lumaFocus`, `LumaFlipState`+`lumaFlip`, `LumaSheetPhysics`, `LumaPredictiveBackMapping`+`lumaPredictiveBack`, `LumaSharedMedia`/`LumaMediaSnapshot`, `LumaGlintState`, `LumaLens` (projection, viscous edge, staggers, closed-form spring). Press 0.975: `LumaIndication(shape, pressScale = true)`.

**Adaptive:** `rememberLumaWindowInfo(posture, hinge…)` → `ProvideLumaWindowInfo` → `LumaWindow.info.navigation` / `.dockOrientation` / `.listDetail`; `LumaPhotoGridCells` computes columns in measure.

**Chrome and window insets (the rule):** a screen never pads around the status bar, navigation bar or dock by hand.

| Screen kind | Uses | Notes |
|---|---|---|
| Child task with an app bar | `LumaScaffold` / `LumaChildScaffold` | The bar is a Column sibling above content; it is inset-aware once (`LumaTopAppBar` uses `WindowInsets.statusBars`). |
| Root screen with the floating dock | `LumaRootScaffold` | Owns the dock, its content clearance (`dock.contentClearance`), the navigation-bar inset and the safe horizontal insets. Content pads with `LumaRootInsets.contentPadding(ownInset)`; a floating control uses `LumaRootInsets.contentBottom`. The dock is skipped automatically in rail mode and when `dockVisible = false` (selection, picker). |
| Edge-to-edge (viewer, editor) | nothing | Deliberate full-bleed; its own chrome. |

No `statusBarsPadding()` plus a second status-bar inset, no `padding(top = 56.dp)` standing in for a bar, no per-screen `dock.contentClearance`. If a list needs to start below a fixed bar, make the bar a Column sibling (or consume its measured height); do not guess.

The full three-class policy (immersive media / root browsing / reading surfaces), toast and snackbar rules, and the gesture gates are written down in [interaction polish, 14 November 2026](../development/interaction-polish-2026-11-14.md). `LumaRootInsets.statusBar` exists so a scrolling root can compute a reveal/return offset without re-measuring.


## 4. Decisions & why
| Decision | Why | Rejected |
|---|---|---|
| Foundation only, own indication and icons | Pearl look, no ripple, small APK | Material 3, material-icons-extended |
| Newsreader + Figtree, bundled variable fonts | Closest open match to mocks; no GMS, no fallback flash | Downloadable fonts, Inter, Roboto |
| Critically damped springs everywhere spatial | Lens: weight not bounce; interruptible with velocity | Tweens, bouncy selection spring |
| Grid tile radius 4dp | Matches mock 01; 8dp read as separate cards | Spec's single 8dp |
| Bronze-filled switch ON track | 6.5:1 ON vs OFF (WCAG 1.4.11) | Mock 11's sand track |
| Rail is the dock stood up | One component, same physics | Material navigation rail |
| Window info from `LocalConfiguration`, posture passed in | Keeps the module free of `androidx.window` | Depending on window/material3-adaptive here |
| Glint policy app-wide (6s) | "Rare by rule" | Per-sparkle throttling |

## 5. Performance contracts
- Streaming values are lambdas read in a leaf, in layout or in draw; `lumaProbe` guards it in tests.
- `LumaMediaTile`: one layout node; image layer re-recorded only when what it shows changes; selection, ring scale, check, heart, veil, `alpha`, `hidden` are draw-phase reads; snaps on lazy reuse.
- Animations read in `graphicsLayer`/draw only: dock pill edges, segment thumb, sheet offset, back preview, arrivals, FLIP, reorder lift, battery fill/knob, meters, chart slides.
- No allocation per frame: cached paths/strokes in `drawWithCache` or node fields; `LumaMediaSnapshot` and chart series are rewritten in place.
- No `composed {}`; nodes (`Modifier.Node`) for indication, tile, arrival, highlight.
- Nothing here touches I/O or the main-thread-heavy work; fonts are resources.

## 6. How to extend
- **Add a component:** `component/LumaX.kt`; `modifier` first optional param; hoist state; semantic/component tokens only (never `LumaPalette`); `lumaClickable`/`LumaIndication`; stream values as lambdas; add `lumaProbe("LumaX")` if it streams; document in `docs/design-system.md`.
- **Add a theme:** new `LumaColors` (e.g. `PearlLight.copy(...)` or `withAccent(seed)`), pass to `LumaTheme(colors = …)`, add pairs to `ContrastTest`.
- **Add component colours:** a class in `LumaComponentTokens.kt`, a field in `LumaComponentTokens` + `copy`, derive it in `from(c)`.
- **Add a motion role:** constant + `SpringSpec` in `LumaSprings` (`theme/LumaLens.kt`), a named spec in `LumaMotion` via `spatial`/`opacity`, table row in motion.md §3.1, `LensMotionTest`.
- **Add an icon:** `icons/LumaIcons.kt`, 24 grid, 1.6 stroke, `by lazy`.
- **Add a Roborazzi golden:** a `snap.shot("dir/name_$theme", dark) { … }` line in a `screenshot/*ScreenshotTest` (use `Snapshotter`, `Themes`), then `./gradlew :core:designsystem:recordRoborazziDebug`; goldens live in `src/test/snapshots` (LFS).

## 7. Wiring
- No DI. `:app` wraps content in `LumaTheme`, `LumaSharedTransitionLayout`, and (TODO) `ProvideLumaWindowInfo`.
- Build: `luma.android.library` + `luma.android.compose` + Roborazzi; namespace `app.luma.designsystem`; api deps on Compose foundation/animation/ui; `activity-compose` for `PredictiveBackHandler`.
- `:app` manifest: `android:enableOnBackInvokedCallback="true"` for the back preview.

## 8. Gotchas & TODOs
- Tile `hidden` blanks the tile node only; the indication's press wash (its own node) still draws while the finger is down.
- `LumaReorderRow` neighbours glide only inside a lazy list with `animateItem`; `LumaReorderList` (Column) jumps.
- Chart series are main-thread objects: push and `commit()` from the UI ticker, at most 4 Hz.
- TODO: wire `rememberLumaWindowInfo` + rail in `app/navigation/LumaNavDisplay.kt` (posture/hinge from `WindowInfoTracker`).
- TODO: move `feature/settings` `TODO-move` copies (`SettingRow`, `CheckSequence`, `ReturnPill`, more section) and the viewer's private springs (`ViewerMotion`) onto these APIs.
- TODO: date rail still uses `LumaDateAttraction`; move to `LumaDetentWarp`.
- TODO: add the new components to `DesignSystemCatalog` (baseline-profile warm-up).
- TODO: re-record goldens: bottom sheet back preview (0.95 + 16dp) changed; new suites have no goldens yet.

## 9. Tests
`core/designsystem/src/test/kotlin/app/luma/designsystem/` (Robolectric, JVM):
- `LensMotionTest`, `LensHelpersTest`, `MotionTokensTest`, `WarpDetentTest`: springs, lens physics, snapshots, sheet/back mapping, glint policy, window classes and the adaptive column table, battery and highlight math, series.
- `RecompositionTest`, `NewComponentsTest`: leaf-only recomposition, rail, switch row, battery semantics, check sequence, hidden tile.
- `ContrastTest`, `InteractionTest`, `StatesTest`, `ReferenceComponentsTest`.
- `screenshot/*`: catalog, component states, overlays, settings/charts/rail goldens.
- Run: `./gradlew :core:designsystem:testDebugUnitTest`; goldens: `verifyRoborazziDebug` / `recordRoborazziDebug`.

## Integration update (9 October 2026)

The first assembleDebug exposed receiver shadowing in LumaPhotoGridCells: Density.density (Float) hid the grid's LumaGridDensity property inside the measure extension. The call now explicitly selects this@LumaPhotoGridCells.density; column math and hot-path work are unchanged.

Segmented controls wrap their segment content with a 40dp minimum rather than filling their parent's height. This keeps a switch in a Column from consuming the whole viewport and starving the folder grid of height; folder visibility and recomposition tests exercise that regression.


## Segmented-control layout correction (11 October 2026)

Segments retain a 40dp minimum and wrap their content instead of filling their parent height. This prevents a switch from consuming the Folders viewport. Build 23 passed all 69 Folders tests; build 21 on API 36 displays the GalleryTest card and opens its seven-photo detail grid.

## Central chrome and insets (11 November 2026)

`LumaScaffold` / `LumaChildScaffold` lay the top bar and content out as Column siblings (a bar can
never cover the first row), own bottom-bar/snackbar/overlay placement, and remove magic screen
padding. `LumaRootScaffold` does the same for root docks, safe horizontal insets and content
clearance. Settings child pages, Wardrobe, All and Folders are migrated; Viewer/Editor stay
edge-to-edge by design. Remaining screens should use these helpers rather than adding status/nav
padding individually.

### Smoothness and root chrome (25 November 2026)

Root dock targets and Search are 56dp high; the selected surface is 44dp. Icon slots remain
measured at their full width, while icon reveal and label centering change only graphics layers.
No animation can move a tab's hit bounds. Constrained widths use labeled accessibility semantics
with icons. Cancelled presses stop their press-in instead of displaying a completed tap after a
scroll takes over. Released taps retain the intentional short press feedback.

The navigation host moves one dock composition between root scaffold slots. Root-to-root changes
exchange content in place; the indicator carries the motion. Child pushes and viewer flights keep
their own transitions. This keeps the dock below each screen's sheets and above its list.
