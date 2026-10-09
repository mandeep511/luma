package app.luma.feature.onboarding.privacy

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import app.luma.feature.onboarding.PHONE
import app.luma.feature.onboarding.Snapshotter
import app.luma.feature.onboarding.Themes
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = PHONE)
class PrivacyScreenshotTest {

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun privacy() {
        val snap = Snapshotter(rule)
        for ((dark, theme) in Themes) {
            snap.screen("privacy/privacy_$theme", dark) { PrivacyScreen(onBack = {}) }
        }
    }
}
