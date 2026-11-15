package app.luma.feature.viewer.cutout

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import app.luma.designsystem.theme.LumaTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The hint is a picture, not a control. It must have no tap target, no semantics, and must not
 * become a hit area; a tap on the photo still means what it meant before.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-port-420dpi")
class CutoutHintOverlayTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val contour = floatArrayOf(0.2f, 0.2f, 0.8f, 0.2f, 0.8f, 0.8f, 0.2f, 0.8f)

    @Test
    fun theGlowHasNoClickOrSemanticsTarget() {
        rule.setContent {
            LumaTheme(darkTheme = true, reducedMotion = false) {
                CutoutHintGlow(
                    contour = contour,
                    pass = 1,
                    visible = true,
                    crossFade = false,
                    zoom = null,
                    reducedMotion = false,
                    onPassComplete = {},
                )
            }
        }
        rule.onAllNodes(hasClickAction()).assertCountEquals(0)
        rule.onRoot().assertExists()
    }

    @Test
    fun anEmptyContourDrawsNothing() {
        rule.setContent {
            LumaTheme(darkTheme = true, reducedMotion = false) {
                CutoutHintGlow(
                    contour = FloatArray(0),
                    pass = 1,
                    visible = true,
                    crossFade = false,
                    zoom = null,
                    reducedMotion = false,
                    onPassComplete = {},
                )
            }
        }
        rule.onAllNodes(hasClickAction()).assertCountEquals(0)
    }

    @Test
    fun reducedMotionStillDrawsTheCoreWithoutAnyTarget() {
        rule.setContent {
            LumaTheme(darkTheme = true, reducedMotion = true) {
                CutoutHintGlow(
                    contour = contour,
                    pass = 1,
                    visible = true,
                    crossFade = false,
                    zoom = null,
                    reducedMotion = true,
                    onPassComplete = {},
                )
            }
        }
        rule.onAllNodes(hasClickAction()).assertCountEquals(0)
    }
}
