package app.luma.designsystem.component

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.luma.designsystem.theme.LumaTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h800dp-port-mdpi")
class LumaUnderlineTabsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun directCollectionEntryAndScopeChangeRevealTheSelectedLargeTextTab() {
        var selected by mutableIntStateOf(1)
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 2f)) {
                LumaTheme(reducedMotion = true) {
                    Box(Modifier.width(240.dp)) {
                        LumaUnderlineTabs(listOf("Folders", "Collections"), selected, { selected = it })
                    }
                }
            }
        }
        assertVisibleSelection("Collections")
        rule.runOnIdle { selected = 0 }
        assertVisibleSelection("Folders")
    }

    private fun assertVisibleSelection(label: String) {
        rule.waitForIdle()
        val tab = rule.onNodeWithText(label).assertIsSelected()
        val bounds = tab.fetchSemanticsNode().boundsInRoot
        assertTrue("$label must be fully visible: $bounds", bounds.left >= 0f && bounds.right <= 240f)
    }
}
