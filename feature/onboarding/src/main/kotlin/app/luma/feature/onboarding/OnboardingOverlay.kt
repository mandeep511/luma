package app.luma.feature.onboarding

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import app.luma.core.model.MediaAccessLevel
import app.luma.designsystem.theme.LumaDurations
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.onboarding.access.rememberMediaAccessRequest
import app.luma.feature.onboarding.flow.AccessOutcome
import app.luma.feature.onboarding.flow.OnboardingEvent
import app.luma.feature.onboarding.flow.OnboardingStep
import app.luma.feature.onboarding.flow.StartupVariant
import app.luma.feature.onboarding.hang.FirstGridHost
import app.luma.feature.onboarding.hang.FrameHangController
import app.luma.feature.onboarding.hang.FrameHangOverlay
import app.luma.feature.onboarding.welcome.WallPlacement
import app.luma.feature.onboarding.welcome.WelcomeScreen

/**
 * The first-run flow as an overlay on top of All (first-run.md 2, 4 to 6). All is composed
 * underneath from the first frame, so the grid is real while the wall hangs above it: it is not a
 * separate navigation destination (the permission result, the grid's first page and the hang all
 * need the same window).
 *
 * Draw order, bottom to top: All (feature/all), this overlay (wall, panel), the hang's canvas.
 * Compose it once per process, directly above All, and keep it composed until the step is
 * [OnboardingStep.Done]: after that it draws nothing and consumes no touches.
 *
 * Performance: this composable reads [OnboardingController.step] in composition, which changes a
 * handful of times in the whole flow. The hang's clock and the wall's fade are read in draw and
 * `graphicsLayer` only; nothing here recomposes per frame.
 *
 * @param hang shared with feature/all (tile ghosts) and the dock ([firstRunDockArrival]); create
 *   it once above both with [androidx.compose.runtime.remember].
 * @param access the current grant, read off the main thread by `:app`, or null until known. The
 *   flow stays on its canvas ([OnboardingStep.Loading]) until it is.
 * @param firstGrid feature/all's side of the hand-off (first-run.md 6.3); null skips the hang.
 * @param onAccessGranted fires synchronously in the permission callback on Full or Partial.
 *   feature/all starts its first-page query here, on an IO dispatcher (first-run.md 6.2 item 1).
 * @param onPrivacy opens the privacy page ([app.luma.feature.onboarding.privacy.PrivacyScreen]).
 * @param onFirstRunFinished fires once when the flow reaches [OnboardingStep.Done], with the
 *   startup variant (for telemetry and for resuming restored consents).
 */
@Composable
fun OnboardingOverlay(
    controller: OnboardingController,
    hang: FrameHangController,
    access: MediaAccessLevel?,
    firstGrid: FirstGridHost?,
    onPrivacy: () -> Unit,
    modifier: Modifier = Modifier,
    onAccessGranted: (AccessOutcome) -> Unit = {},
    onFirstRunFinished: (StartupVariant?, AccessOutcome?) -> Unit = { _, _ -> },
) {
    val wallPlacement = remember { WallPlacement() }
    val reduced = LumaTheme.motion.reduced
    val currentGrid by rememberUpdatedState(firstGrid)
    val currentGranted by rememberUpdatedState(onAccessGranted)
    val currentFinished by rememberUpdatedState(onFirstRunFinished)

    // Prefs load off the main thread; the flow starts when both they and the grant are known.
    LaunchedEffect(controller, access) {
        if (access == null) return@LaunchedEffect
        controller.awaitPrefs()
        controller.start(access)
    }

    val request =
        rememberMediaAccessRequest(
            priorDenials = controller::priorDenials,
            onResult = controller::onPermissionResult,
        )
    DisposableEffect(controller, request) {
        controller.launchPermissionRequest = request::launch
        controller.onAccessGranted = { currentGranted(it) }
        onDispose {
            controller.launchPermissionRequest = {}
            controller.onAccessGranted = {}
        }
    }

    val step = controller.step
    val isHandoff = step is OnboardingStep.Handoff
    val isDone = step is OnboardingStep.Done

    // The hang: starts when the grant arrives, ends in HandoffFinished. Skipped without a grid.
    LaunchedEffect(controller, isHandoff) {
        if (!isHandoff) return@LaunchedEffect
        val grid = currentGrid
        if (grid != null) {
            hang.run(grid, wallPlacement::frameRectInRoot, reducedMotion = reduced)
        }
        controller.send(OnboardingEvent.HandoffFinished)
    }

    // Any end state completes the choreography so no tile stays a ghost and the dock is shown.
    LaunchedEffect(controller, isDone) {
        if (!isDone) return@LaunchedEffect
        hang.finish()
        val done = controller.step as? OnboardingStep.Done
        currentFinished(controller.variant, done?.outcome)
    }

    Box(modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible = !isDone,
            enter = EnterTransition.None,
            exit =
                fadeOut(
                    tween(if (reduced) LumaDurations.FADE_REDUCED else LumaDurations.CROSSFADE)
                ),
        ) {
            WelcomeScreen(
                step = controller.step,
                apiLevel = Build.VERSION.SDK_INT,
                wallPlacement = wallPlacement,
                onShowMyPhotos = { controller.send(OnboardingEvent.ShowMyPhotos) },
                onChooseAccess = { controller.send(OnboardingEvent.ChooseAccess) },
                onNotNow = { controller.send(OnboardingEvent.NotNow) },
                onStartFresh = { controller.send(OnboardingEvent.StartFresh) },
                onPrivacy = onPrivacy,
                // The wall fades with the hang's clock, in the layer, never in composition.
                modifier =
                    Modifier.graphicsLayer {
                        if (controller.step is OnboardingStep.Handoff) alpha = hang.wallAlpha()
                    },
            )
        }
        if (isHandoff) FrameHangOverlay(hang)
    }
}
