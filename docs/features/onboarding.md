# feature/onboarding

First run for Gallery: welcome wall, photo access (Android 14+ full/partial/deny/blocked/revoked), the instant first grid ("frame hang"), limited-access card, and the AI awakening (invitation, consent sheets, Search-circle ring, ready/done pills). Spec: [docs/design/first-run.md](../../docs/design/first-run.md). Integration with `:app`, feature/all, search and settings: [WIRING.md](../../feature/onboarding/WIRING.md).

## Entry points

| What | Where |
|---|---|
| Flow overlay (draws over All) | `OnboardingOverlay(controller, hang, access, firstGrid, ...)` |
| Route (privacy page and deep links only) | `OnboardingRoute`; `privacy.PrivacyScreen(onBack)` |
| State | `OnboardingController` (step, variant), `OnboardingStore` / `AndroidOnboardingStore` |
| Grid hand-off contract | `hang.FirstGridHost` (feature/all implements), `FrameHangController` |
| Re-asking access from All | `rememberAccessRecovery`, `AccessPanelHost`, `limited.LimitedAccessFooterHost` |
| AI | `AiAwakeningController`, `AiAwakeningLayer`, `rememberAiRingState`, `Modifier.aiSearchRing`, `AiStatusLine` |
| Contract adapters | `IndexingProgressSource`, `IndexEnvironmentSource`, `AiConsentSink` |

## How it works

```
prefs (IO) + grant ──> OnboardingController.start ──> StartupVariant ──> OnboardingStep
Welcome -> Access -> AwaitingSystem -> Handoff(outcome) -> Done      (OnboardingMachine, pure)
                         |permission result            |FrameHangController.run(FirstGridHost)
IndexingStatus + IndexEnvironment -progressOf-> IndexProgress -sample 4Hz-> AiRingState (draw only)
AiAwakeningController: Hidden -> Invitation -> SearchSheet -> FaceSheet -> Hidden  --> AiConsentSink
```

- `flow/OnboardingFlow.kt`: variants, outcomes, reducer, `accessPanelFor`. All pure and unit tested.
- `hang/`: one clock (`withFrameNanos`) drives photos, wall alpha and dock arrival; read only in draw.
- `limited/LimitedAccessPolicy`: 30-day snooze, plain placard after 3 dismissals.
- `ai/IndexProgress` is the UI contract; `progressOf` maps the shared `IndexingStatus` to it.

## Decisions and why

| Decision | Why | Rejected |
|---|---|---|
| Overlay on All, not a route | The grid must be real under the wall; permission result, first query and hang share one window | Separate nav destination (no live grid to hang onto) |
| Pure `OnboardingMachine` + thin controller | Testable without Compose; effects are an enum | ViewModel with inline logic |
| No Metro annotations here | Would need bindings that don't exist yet; graph validation fails | `@Inject` ViewModel |
| Prefs in Auto Backup, marker in `noBackupFilesDir` | "Done but no marker" detects a restored reinstall | One store (cannot tell reinstall) |
| `IndexEnvironment` seam beside `IndexingStatus` | Status lacks charger, network, space, pack size | Widening `IndexingStatus` (contract change for all consumers) |
| Equal, unbiased face-consent buttons; Back is not an answer | Biometric-like data, no dark patterns | Default-focused "Turn on" |
| Hang is opportunistic (8 ready or 300 ms) | Speed is never traded for theatre | Waiting for thumbnails |
| Ring never completes before first full index | D22: first pass waits for a charger | Closing at the download end |

## Performance contracts

- Never recompose per frame or per tick: hang clock, wall alpha, dock arrival, ring, semantics text are read in draw, `graphicsLayer` or semantics lambdas only.
- Progress numbers live in `LiveCount` leaves (tabular figures, fixed-width slot, quantized, at most 4 Hz). Sentences compose once per phase.
- `OnboardingOverlay` and `AiAwakeningLayer` read state that changes only on person-driven steps or once-only moments.
- Draw and hang paths allocate nothing (scratch objects, preallocated arrays); `FrameHangController` is main-thread only.
- Threads: prefs, marker file, MediaStore query, thumbnails and sink calls are off Main; the permission callback must only start work. The invitation timer is one `LaunchedEffect` polling at 200 ms.
- Nothing AI runs before consent (D21).

## How to extend

| Task | Touch |
|---|---|
| New onboarding step | `OnboardingStep`, `OnboardingEvent`, `OnboardingMachine.reduce`, `WelcomeScreen` (`panelFor`, content), strings, `OnboardingFlowTest` |
| New permission outcome or panel | `AccessOutcome`, `classifyPermissionResult`, `accessPanelFor`, `AccessPanels.kt` copy, `AccessLevel`/flow tests |
| New consent (like faces) | `AiStage`, `AiAwakeningController`, sheet in `ConsentSheets.kt`, `AiConsentSink` + impl, `OnboardingPrefs` + `AndroidOnboardingStore` keys, `AiAwakeningControllerTest` |
| New persisted flag | `OnboardingPrefs`, `AndroidOnboardingStore` (load, save, key), store test |
| New ring state or pill | `IndexPhase`/`AiRingPhase`, `progressOf`, `ringStateOf`, `nextMoment`, strings |
| New startup variant | `StartupVariant`, `startupVariant`, `OnboardingMachine.initial`, controller test |

## Gotchas and TODOs

- `finishHangOnTouch` goes on `:app`'s root Box, not the overlay (a front pointer-input node blocks the grid).
- Welcome consumes touches except during `Handoff`; `Done` removes it after a short fade.
- Denied vs Blocked relies on `shouldShowRequestPermissionRationale` after a prior denial; verify on device. `NO_DIALOG_THRESHOLD_MS` is a guess.
- `ai.understand_enabled` defaults false. Unanswered onboarding leaves persisted Settings untouched.
- TODO: real `IndexEnvironmentSource`, telemetry (§17), morning-note sheet (§9.5), editable battery slider (Settings owns it).
- Strings use `onb_` prefix; plurals go through `pluralStringResource`.

## Tests (`src/test`, Robolectric + Roborazzi; goldens in `src/test/snapshots`)

| Area | Tests |
|---|---|
| Flow, controller, store | `OnboardingFlowTest`, `OnboardingControllerTest`, `AndroidOnboardingStoreTest`, `AccessLevelTest` |
| Hang | `HangDecisionTest`, `FrameHangControllerTest`, `FrameHangScreenshotTest` (incl. no per-frame recomposition) |
| Overlay end to end | `OnboardingOverlayTest` |
| Limited access | `LimitedAccessPolicyTest`, `LimitedAccessCardScreenshotTest` |
| AI | `AiRingStateTest`, `InvitePolicyTest`, `IndexingStatusAdapterTest`, `AiAwakeningControllerTest`, `AiConsentFeedbackTest`, `ReadyMomentsTest`, `AiStatusLineRecompositionTest`, `AiSnapshotTest`, `DockRingSnapshotTest` |
| Screens | `WelcomeSnapshotTest`, `PrivacyScreenshotTest` |

Record goldens: `./gradlew :feature:onboarding:recordRoborazziDebug`.

## Integration update (9 October 2026)

App keeps AndroidOnboardingStore and OnboardingController for the process and draws OnboardingOverlay over All. Permission state is read on IO at resume and after grants; grants refresh access/request catalog sync. PrivacyRoute is registered. All exposes `AllFirstGrid`: bounded real layout metadata and memory-LRU pixels, adapted in the app to `FirstGridHost`. The title/date headers are accounted for through TimelineLayout; one grid-root position callback supplies the root offset, with no per-tile position observers. Ghost opacity reads the hang controller only in graphicsLayer; a touch during Handoff finishes the choreography without consuming the gesture. The no-host/slow/reduced-motion fallback remains.

The app owns `SearchSetupCoordinator` and starts its single reconciliation collector after graph initialization in the main process. It waits for Settings load, then uses authoritative `SettingsStore.read` values (cached UI flows are wakeups only). Persisted Search consent and its Wi-Fi/explicit-mobile rule recover after process restart. Default-off and explicit denial never queue work; opening a page does not grant consent.

Search acceptance persists policy before enabled consent, then awaits the actual WorkManager database acknowledgement in application scope. `WorkManagerSearchDownload` uses only `luma-model-search`, keeps active matching work, and cancels/awaits before replacing changed network constraints. Verified pinned SearchPack files skip network. The first-index charger gate stays in indexing, never the download. Indexing wakes separately after acknowledgement; a slow or failed indexing call cannot hold up the download. Revocation persists independently of a suspended older enqueue, then cancels the download and pending indexing wake. Post-enqueue authoritative rechecks settle suspension races on the latest consent/policy; an already in-flight enqueue may commit before cancellation. Three conflicting policy changes in one reconciliation fail safely with cancellation instead of spinning.

`FirstRunOverlay` gives the controller application-owned consent effects and keeps environment sampling screen-owned. Face consent stays independent. Completing the sheets waits for Search acceptance before emitting queued/waiting feedback; failures emit setup-failed instead. The layer collects these events in the existing snackbar host, with no replay after recreation. Restored onboarding requests reconciliation without rewriting Settings consent or its network rule; restoring People consent runs independently of Search acknowledgement/failure. `AndroidIndexEnvironmentSource` samples battery, validated network, whole-MB storage and actual verified/partial model files on IO at 1 Hz. A complete unverified partial never closes the download ring. The All dock ring reads progress in draw/semantics, and the invitation reads idle/viewport signals in its existing polling loop. Foreground composition owns and cancels sampling scopes. Global backup exclusions currently disable preference restoration, including onboarding.

11 October resumed batch: source implemented, independent compilation/tests/device review still required. In particular verify first-run grant-to-grid bounds/ghosts, touch interruption, consent sheets, decline-faces with search enabled, download constraints, dark mode and wide-layout dock behavior. No performance targets are claimed as measured. Model error/retry controls and ring continuity on other roots remain follow-up gaps.
Validation: source wiring applied; awaiting first full assembleDebug and device checks. No performance targets are claimed as measured.

Search setup regression coverage lives in `:app` (`SearchSetupCoordinatorTest`, `WorkManagerSearchDownloadTest`): suspended/throwing indexing, durable acknowledgement, screen cancellation, restart, delayed/pre-created preference caches, revocation/policy suspension races, real unique WorkManager DB state and actual request constraints. Fixtures never execute model downloads. Bootstrap wiring is source-reviewed; these tests do not qualify device download/inference or performance.
