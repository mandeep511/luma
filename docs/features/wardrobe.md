# Wardrobe (`:feature:wardrobe`)

## 1. What it does
Builds a wardrobe from photos you already took: setup (whose clothes, which photos), candidate review, an items grid, item detail with evidence, exact-cutout outfits, trip capsules, and optional labelled AI previews (on you with a private reference, flat-lay or ghost mannequin).
Product rules: [spec.md](../spec.md) screens 12–23 and "Your reference"; [generation-providers.md](../architecture/generation-providers.md); [wardrobe-research.md](../research/wardrobe-research.md); D20–D24 in [decisions.md](../decisions.md).

## 2. Entry points
| What | Where |
|---|---|
| Routes `WardrobeRoute`, `WardrobeSetupRoute`, `WardrobeReviewRoute`, `WardrobeItemRoute`, `OutfitBuilderRoute`, `OutfitRoute`, `ReferencePickerRoute`, `TripCapsuleRoute` | `WardrobeNavigation.kt` |
| Screens `WardrobeScreen` (home), `WardrobeSetupScreen`, `…ReviewScreen`, `…ItemScreen`, `OutfitBuilderScreen`, `OutfitScreen`, `ReferencePickerScreen`, `TripCapsuleScreen` | `WardrobeNavigation.kt` |
| `WardrobeNavigator`: every way out (`navigate`, `back`, `openMedia`, `openSettings(key)`, `openUrl`) | `WardrobeNavigation.kt` |
| `WardrobeEnvironment`: the one injectable seam (contracts plus narrow feature seams) | `data/WardrobeEnvironment.kt` |
| `WardrobeImages` / `LocalWardrobeImages`: pixel source | `ui/WardrobeImages.kt` |
| Stateless `…Content(controller, nav)`, used by screens and screenshot tests | each package |

## 3. How it works
```
WardrobeViewModel (one per back-stack entry) ── holder ──► XxxController(env, viewModelScope)
                                                           │ collects env flows → snapshot state
XxxContent(controller, nav) ◄── reads state in leaves ─────┘
GenerationController (owned by builder / saved outfit / item detail)
  openChoice → plan(without ref) + plan(with ref) → MethodOptions
  proceed: Choice → Disclosure (once) → Cost (ask-above) → generate() | queue (offline)
  GenEvent → RunState(Running/Done/Failed) + progress float (draw only)
```
| Type | Role |
|---|---|
| `ItemsController`, `SetupController`, `ReviewController`, `ItemDetailController`, `BuilderController`, `SavedOutfitController`, `ReferencePickerController`, `CapsuleController` | Screen state holders. Plain classes with snapshot state, unit-testable. |
| `GenerationController` | Screens 19/20 state machine: include flag, method list, disclosure, cost, run, recoveries (`Recovery`), queue chip. |
| `GenerationRequests` | Pure request builder: feature choice, input order (person, face, cutouts), template prompt, upload summary, indicator copy. |
| `referenceUi()` / `ReferenceUi` | Pure mapping of stored references to the chip table (None / Ready / NeedsUpdate / Sending / Unsupported / Unavailable). |
| `CollageLayout`, `OutfitEdits`, `OutfitCollage` | Deterministic slot placement; pin, swap, pin rest, one-piece swap; the canvas is placed in layout. |
| `Capsule.pack` | Dedupes pieces across outfits, groups by slot, ranks by reuse. |
| `GenerationSheet`, `GenerationOverlays`, `GenerationStatus`, `GeneratedPreviewPane`, `Modifier.generating` | Choice/disclosure/cost/retry sheet, reference sheet host, status line and recovery panel, reveal plus hold-to-compare, glint. |
| `InMemoryWardrobeEnvironment` + `data/fake/*` | Bound in the graph today. Sample world: Asha's Goa trip. Also the test environment. |

## 4. Decisions & why
| Decision | Why | Rejected |
|---|---|---|
| One `WardrobeEnvironment` seam bound to an in-memory fake | `:core:data` has no wardrobe or reference implementation yet. Binding the core contracts directly would break the Metro graph, or clash later. | Contributing fakes for `WardrobeRepository` etc. (duplicate bindings when the real ones land) |
| "Can't use a reference" is detected by planning with and without the reference | Uses only the `GenerationService` contract. The app asks and never drops the reference silently (D20). | Parsing `blockedReason` text; reading `GenCapabilities` directly |
| `ReferenceUi.usable` = a stored, unblocked full-body photo exists | The request state (sending, unsupported) must not make the reference look absent. | Deriving it from chip status (it made the guard pass and dropped the reference) |
| Collage placement is automatic by slot, applied in `Layout` | Exact, instant, useful without generation; a placement change never recomposes cutouts. | Free drag as the primary input (later refinement) |
| Generation lives in the screen that owns the subject; the include choice is remembered per outfit | Spec: a changed choice holds for that outfit's retries. | Global include state |
| Picker writes straight to `ReferencePhotoStore` | Every caller sees the new reference on return, with its own choices intact. | Returning results through navigation |
| Delete and remove show an in-place state with Undo | Reversible ops, without depending on another screen's snackbar. | Pop and lose the Undo |
| "Not mine" uses a close glyph | It's a dismissal reason, not a deletion. | Trash (mock 13) |

## 5. Performance contracts
- Progress is `GenerationController.progress: () -> Float`. Read it only in draw (`LumaStatusLead.Progress`, ring, `Modifier.generating` graphicsLayer). Writes below a 1% step are dropped.
- `RunState` changes a few times per run. The status text is read in `LumaStatusLine`'s leaf lambda.
- Glint (`rememberGlint`) and reveal (`Animatable`) are read in `graphicsLayer`/draw only. Path, `PathMeasure` and brush are cached in `drawWithCache`.
- Hold to compare animates from the gesture coroutine, so pressing causes no recomposition.
- Every lazy list and grid has stable keys and `contentType`. Derived lists in item composition are `remember`ed (`collagePieces`, sort order).
- Models are `core.model` (stable by config) or `@Immutable` / immutable collections.
- Threading: controllers only call main-safe contract functions. No I/O, decode or parsing in this module. Pixels come through `WardrobeImages` painters whose bitmaps land in draw state.

## 6. How to extend
- **New screen:** add `@Serializable` route + `XxxScreen` in `WardrobeNavigation.kt`, a controller `(env, scope)` and an `XxxContent`. Register it in WIRING §1. Add a Roborazzi shot.
- **New generation entry (e.g. batch studio previews):** create a `GenerationController` with a `GenSubject` and place `GenerationOverlays` + `GenerationStatus`. Add a subject type in `GenSubject` and a case in `GenerationRequests.feature/prompt`.
- **New recovery action:** add it to `Recovery`, map it in `GenerationController.recoveries()`, and handle it in `perform()`. Return false (and add it to `handleRecovery`) if navigation owns it.
- **New category:** `core.model.GarmentCategory` (slot) + `WardrobeFormat.category` if the name isn't plain.
- **New collage slot rule:** `CollageLayout.base/zOf`, then the `CollageLayoutTest` bounds test.
- **Swap the backend:** WIRING §2 (`replaces = [InMemoryWardrobeEnvironment::class]`).

## 7. Wiring
See [feature/wardrobe/WIRING.md](../../feature/wardrobe/WIRING.md): routes, navigator, DI swap, image provider, FileProvider and needed contract additions.

## 8. Gotchas & TODOs
- The app runs on the in-memory sample wardrobe until WIRING §2 lands. `PlaceholderWardrobeImages` draws only fills.
- The optional reference-photo setup Skip is stored under `InternalKeys.ReferenceSetupSkipped` in the existing typed settings store. The choice survives recreated preferences and app restarts; clearing it persists too. It remains separate from People/face-recognition and photo-understanding consent. `ReferenceSetupPersistenceTest` checks the default, Skip after store recreation, and clearing after another recreation; its store-recreation regression and 37 Wardrobe integration cases passed on 25 October 2026 (see [independent verification](../development/overlap-resume-2026-10-25.md)). The dedicated regression uses an in-memory SettingsSource; it does not establish disk or process-death behavior.
- TODO: `observeRender` contract. `RenderLookup` is a seam.
- TODO: item studio previews last for the session only (no model field). Capsule "packed" ticks last for the screen only.
- TODO: "Crop to you" re-imports a centre band. Replace it with a crop editor when screen 22 gets a mock.
- `FallbackSuggested` cancels the run and offers "Try {next}". That assumes the router does not keep the flow open.
- "Dismiss" keeps the job in the entry's `viewModelScope`. Popping the screen cancels it; background continuation belongs to the `GenerationQueue`.
- The fake's undo restores a whole snapshot (fine for tests, not a reference).

## 9. Tests
`feature/wardrobe/src/test/kotlin/app/luma/feature/wardrobe/`:

| File | Covers |
|---|---|
| `PureLogicTest.kt` | Collage bounds and determinism, outfit edits (pin rest, one-piece swap), reference chip table, request building (reference iff included, input order, blocked never sent, prompt has no names or places, upload copy), capsule dedupe, formatting |
| `ControllerTest.kt` | Generation: default include, disclosure once, cost ask, offline queue, unsupported reference asks (never silent), flat-lay instead, refusal → try without reference, cancel. Plus items filter, review add/not-mine, builder seed/pin/save with generation off. |
| `WardrobeScreenshotTest.kt` | Roborazzi shots of screens 12–22 and the capsule, light and dark, plus states (empty, selecting, manual setup, same item, studio, generation off, no reference, unsupported, disclosure, offline, retry, picker fixes, no consent, framing card). |

Run: `./gradlew :feature:wardrobe:testDebugUnitTest`. Snapshots: `:feature:wardrobe:recordRoborazziDebug` / `verifyRoborazziDebug` (into `src/test/snapshots`).
