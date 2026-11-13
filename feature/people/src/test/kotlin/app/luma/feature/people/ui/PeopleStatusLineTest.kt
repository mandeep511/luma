package app.luma.feature.people.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import app.luma.core.model.IndexingPhase
import app.luma.core.model.WaitReason
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.people.data.FaceIndexProgress
import app.luma.feature.people.model.PeopleStage
import app.luma.feature.people.model.PeopleWait
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The status line's wait copy: a waiting or paused pass must name the real reason and keep the
 * counts visible, not keep saying "Finding faces" as if it were moving.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-port-420dpi")
class PeopleStatusLineTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun aChargerWaitKeepsTheFindingCountsAndOffersPause() {
        show(
            FaceIndexProgress(
                10_708,
                23_057,
                phase = IndexingPhase.Waiting,
                waitingFor = WaitReason.Charger,
            ),
            PeopleStage.Scanning(
                10_708,
                23_057,
                8_957,
                5_703,
                wait = PeopleWait.Waiting(WaitReason.Charger),
            ),
        )

        rule.onNodeWithText("Waiting for a charger", substring = true).assertIsDisplayed()
        rule.onNodeWithText("10,708 of 23,057 photos", substring = true).assertIsDisplayed()
        rule.onNodeWithText("8,957 faces found", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Pause").assertIsDisplayed()
    }

    @Test
    fun aPausedPassSaysPausedAndResumeClearsIt() {
        var resumed = false
        show(
            FaceIndexProgress(23_057, 23_057, phase = IndexingPhase.Paused),
            PeopleStage.Learning(
                5_703,
                8_957,
                wait = PeopleWait.Paused,
            ),
            onResume = { resumed = true },
        )

        rule.onNodeWithText("Face learning paused", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Resume").assertIsDisplayed().performClick()
        rule.runOnIdle { assertTrue("the inline Resume must call the host", resumed) }
    }

    @Test
    fun aThermalWaitDuringLearningStillShowsTheFaceCounts() {
        show(
            FaceIndexProgress(
                23_057,
                23_057,
                phase = IndexingPhase.Waiting,
                waitingFor = WaitReason.Thermal,
            ),
            PeopleStage.Learning(
                5_703,
                8_957,
                wait = PeopleWait.Waiting(WaitReason.Thermal),
            ),
        )

        rule.onNodeWithText("Cooling down", substring = true).assertIsDisplayed()
        rule.onNodeWithText("5,703 of 8,957 faces", substring = true).assertIsDisplayed()
    }

    private fun show(
        progress: FaceIndexProgress,
        stage: PeopleStage,
        onResume: () -> Unit = {},
    ) {
        val progressState = mutableStateOf(progress)
        val stageState = mutableStateOf(stage)
        rule.setContent {
            // Font scale 2.0: the wait prefix plus counts must still lay out (wraps, no crash).
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) {
                LumaTheme(darkTheme = false, reducedMotion = true) {
                    PeopleStatusLine(
                        progressState,
                        stageState,
                        onPause = {},
                        onResume = onResume,
                    )
                }
            }
        }
        rule.waitForIdle()
    }
}
