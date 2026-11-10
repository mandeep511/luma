package app.luma.feature.onboarding.welcome

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import app.luma.feature.onboarding.PHONE
import app.luma.feature.onboarding.Snapshotter
import app.luma.feature.onboarding.Themes
import app.luma.feature.onboarding.access.AccessRecoveryPanel
import app.luma.feature.onboarding.flow.AccessPanelKind
import app.luma.feature.onboarding.flow.OnboardingStep
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = PHONE)
class WelcomeSnapshotTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun welcome(step: OnboardingStep, apiLevel: Int = 34) =
        @androidx.compose.runtime.Composable {
            WelcomeScreen(
                step = step,
                apiLevel = apiLevel,
                wallPlacement = WallPlacement(),
                onShowMyPhotos = {},
                onChooseAccess = {},
                onNotNow = {},
                onStartFresh = {},
                onPrivacy = {},
            )
        }

    @Test
    fun welcomeSteps() {
        val snap = Snapshotter(rule)
        for ((dark, theme) in Themes) {
            // Long settle: the light sweep (2.6 s after a 420 ms delay) has to finish.
            snap.screen("welcome/welcome_$theme", dark, 4_000, welcome(OnboardingStep.Welcome))
            snap.screen(
                "welcome/welcome_back_$theme",
                dark,
                4_000,
                welcome(OnboardingStep.WelcomeBack),
            )
            snap.screen(
                "welcome/access_api34_$theme",
                dark,
                4_000,
                welcome(OnboardingStep.Access, 34),
            )
            snap.screen(
                "welcome/access_api33_$theme",
                dark,
                4_000,
                welcome(OnboardingStep.Access, 33),
            )
        }
    }

    @Test
    fun recoveryPanels() {
        val snap = Snapshotter(rule)
        for ((dark, theme) in Themes) {
            for (kind in AccessPanelKind.entries) {
                snap.screen("welcome/panel_${kind.name.lowercase()}_$theme", dark) {
                    AccessRecoveryPanel(
                        kind,
                        onChooseAccess = {},
                        onOpenSettings = {},
                        onPickPhotos = {},
                    )
                }
            }
        }
    }
}
