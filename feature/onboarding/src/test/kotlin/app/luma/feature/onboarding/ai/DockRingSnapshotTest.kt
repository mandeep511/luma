package app.luma.feature.onboarding.ai

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import app.luma.designsystem.component.LumaRootDock
import app.luma.feature.onboarding.PHONE
import app.luma.feature.onboarding.Snapshotter
import app.luma.feature.onboarding.Themes
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The real dock with the awakening ring applied through its `searchModifier` slot. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = PHONE)
class DockRingSnapshotTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val poses =
        listOf(
            "off" to AiRingState.Off,
            "understanding" to AiRingState(AiRingPhase.Understanding, 0.31f, searchReady = true),
            "charger" to AiRingState(AiRingPhase.PausedCharger, 0.12f),
            "done" to AiRingState(AiRingPhase.Done, 1f, searchReady = true),
        )

    @Test
    fun dockWithRing() {
        val snap = Snapshotter(rule)
        for ((dark, theme) in Themes) {
            for ((name, state) in poses) {
                snap.shot("ai/dock_ring_${name}_$theme", dark, settleMillis = 1_000) {
                    Box(Modifier.fillMaxWidth().padding(vertical = 16.dp)) {
                        LumaRootDock(
                            selectedIndex = 0,
                            onSelect = {},
                            onSearch = {},
                            modifier = Modifier.align(Alignment.Center),
                            searchModifier = Modifier.aiSearchRing({ state }, {}),
                        )
                    }
                }
            }
        }
    }
}
