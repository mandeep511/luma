package app.luma.designsystem

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import app.luma.designsystem.foundation.LumaIndication
import app.luma.designsystem.theme.LumaTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-port-mdpi")
class IndicationCancellationTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun gestureCancellationFadesThePressInsteadOfCompletingIt() {
        lateinit var source: MutableInteractionSource
        rule.setContent {
            LumaTheme {
                source = remember { MutableInteractionSource() }
                Box(
                    Modifier.size(80.dp)
                        .background(Color.White)
                        .indication(source, LumaIndication.Default)
                        .testTag("press")
                )
            }
        }
        rule.mainClock.autoAdvance = false
        val press = PressInteraction.Press(Offset(40f, 40f))
        rule.runOnIdle { source.tryEmit(press) }
        rule.mainClock.advanceTimeBy(48)
        fun brightness(): Float {
            val pixels = rule.onNodeWithTag("press").captureToImage().toPixelMap()
            return pixels[40, 40].red
        }
        val down = brightness()
        rule.runOnIdle { source.tryEmit(PressInteraction.Cancel(press)) }
        rule.mainClock.advanceTimeBy(32)
        assertTrue("a cancelled gesture must not deepen the press wash", brightness() >= down)
        rule.mainClock.autoAdvance = true
    }
}
