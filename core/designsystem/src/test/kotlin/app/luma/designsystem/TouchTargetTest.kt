package app.luma.designsystem

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaIconButton
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The design system's tap targets are a promise, not a habit: every primary control must offer at
 * least the 48 dp minimum. This pins the two primitives so a future density or padding tweak cannot
 * quietly shrink what the finger hits. The one deliberate exception - a secondary action inside a
 * dense photo tile - passes a smaller [LumaIconButton] target explicitly and is not covered here.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class TouchTargetTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun anIconButtonHitsAtLeastTheMinimumTarget() {
        rule.setContent {
            LumaTheme {
                Box(Modifier.size(120.dp)) {
                    LumaIconButton(
                        icon = LumaIcons.Settings,
                        contentDescription = "Settings",
                        onClick = {},
                        modifier = Modifier.testTag("icon"),
                    )
                }
            }
        }
        val target = 48.dp
        rule.onNodeWithTag("icon").assertWidthIsAtLeast(target)
        rule.onNodeWithTag("icon").assertHeightIsAtLeast(target)
    }

    @Test
    fun aTextButtonHitsAtLeastTheMinimumTarget() {
        rule.setContent {
            LumaTheme {
                Box(Modifier.size(200.dp)) {
                    LumaButton(
                        text = "Continue",
                        onClick = {},
                        modifier = Modifier.testTag("button"),
                    )
                }
            }
        }
        val target = 48.dp
        rule.onNodeWithTag("button").assertWidthIsAtLeast(target)
        rule.onNodeWithTag("button").assertHeightIsAtLeast(target)
    }
}
