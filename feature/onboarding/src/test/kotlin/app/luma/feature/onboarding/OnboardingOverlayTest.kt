package app.luma.feature.onboarding

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import app.luma.core.model.MediaAccessLevel
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.onboarding.flow.AccessOutcome
import app.luma.feature.onboarding.flow.OnboardingEvent
import app.luma.feature.onboarding.flow.OnboardingStep
import app.luma.feature.onboarding.hang.FakeFirstGridHost
import app.luma.feature.onboarding.hang.FrameHangController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The overlay wired to a real controller: first run, hand-off, returning launch. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = PHONE)
class OnboardingOverlayTest {

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun host(
        controller: OnboardingController,
        hang: FrameHangController,
        access: MediaAccessLevel?,
        withGrid: Boolean = true,
        onGranted: (AccessOutcome) -> Unit = {},
    ) {
        rule.setContent {
            LumaTheme(darkTheme = false, reducedMotion = false) {
                val grid =
                    if (withGrid) {
                        val d = LocalDensity.current
                        remember(d) {
                            with(d) {
                                FakeFirstGridHost(
                                    rootWidthPx = 412.dp.toPx(),
                                    gridTopPx = 112.dp.toPx(),
                                    insetPx = 8.dp.toPx(),
                                    gutterPx = 4.dp.toPx(),
                                )
                            }
                        }
                    } else null
                Box(Modifier.fillMaxSize()) {
                    OnboardingOverlay(
                        controller = controller,
                        hang = hang,
                        access = access,
                        firstGrid = grid,
                        onPrivacy = {},
                        onAccessGranted = onGranted,
                    )
                }
            }
        }
    }

    @Test
    fun firstRun_startsOnWelcome_andGrantHangsThenFinishes() {
        val controller = OnboardingController(InMemoryOnboardingStore(), currentVersionCode = 1)
        val hang = FrameHangController()
        var granted: AccessOutcome? = null
        host(controller, hang, MediaAccessLevel.None, onGranted = { granted = it })

        rule.waitUntil(5_000) { controller.step == OnboardingStep.Welcome }
        rule.runOnIdle {
            // This test supplies the grant directly; launching a platform dialog would
            // pause the activity and prevent the handoff composition from running.
            controller.launchPermissionRequest = {}
            controller.send(OnboardingEvent.ShowMyPhotos)
            controller.send(OnboardingEvent.ChooseAccess)
            controller.onPermissionResult(AccessOutcome.Full)
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
        }
        assertEquals(AccessOutcome.Full, granted)
        assertTrue(
            controller.step is OnboardingStep.Handoff || controller.step is OnboardingStep.Done
        )

        rule.waitForIdle()
        rule.waitUntil(10_000) { controller.step is OnboardingStep.Done }
        assertTrue(hang.finished)
    }

    @Test
    fun grantWithoutAGrid_finishesImmediately() {
        val controller = OnboardingController(InMemoryOnboardingStore(), currentVersionCode = 1)
        val hang = FrameHangController()
        host(controller, hang, MediaAccessLevel.None, withGrid = false)
        rule.waitUntil(5_000) { controller.step == OnboardingStep.Welcome }
        rule.runOnIdle {
            // This test supplies the grant directly; launching a platform dialog would
            // pause the activity and prevent the handoff composition from running.
            controller.launchPermissionRequest = {}
            controller.send(OnboardingEvent.ShowMyPhotos)
            controller.send(OnboardingEvent.ChooseAccess)
            controller.onPermissionResult(AccessOutcome.Partial)
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
        }
        rule.waitForIdle()
        rule.waitUntil(5_000) { controller.step is OnboardingStep.Done }
        assertTrue(hang.finished)
    }

    @Test
    fun returningLaunch_composesNothingAndUnghostsTheGrid() {
        val store =
            InMemoryOnboardingStore(
                OnboardingPrefs(completed = true, installMarkerPresent = true, lastVersionCode = 1)
            )
        val controller = OnboardingController(store, currentVersionCode = 1)
        val hang = FrameHangController()
        host(controller, hang, MediaAccessLevel.Full)
        rule.waitForIdle()
        rule.waitUntil(5_000) { controller.step is OnboardingStep.Done }
        rule.waitUntil(5_000) { hang.finished }
        assertEquals(false, hang.isGhost(0))
    }
}
