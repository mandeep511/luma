package app.luma.feature.onboarding.ai

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.onboarding.ui.quantize
import java.util.concurrent.ConcurrentHashMap
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * first-run.md §16.1: progress recomposes the count leaves only, never the sentence. The sentence
 * container composes once; the understood leaf recomposes at most once per distinct quantized
 * value.
 */
@RunWith(RobolectricTestRunner::class)
class AiStatusLineRecompositionTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val counts = ConcurrentHashMap<String, Int>()

    @After
    fun tearDown() {
        AiProbe.listener = null
    }

    @Test
    fun progressRecomposesOnlyTheLeaves() {
        AiProbe.listener = { name -> counts.merge(name, 1, Int::plus) }
        val progress =
            mutableStateOf(
                IndexProgress(
                    IndexPhase.Understanding,
                    understood = 0,
                    accessible = 8_240,
                    charging = true,
                )
            )
        rule.setContent {
            LumaTheme(darkTheme = false, reducedMotion = false) {
                AiStatusLine(phase = IndexPhase.Understanding, progress = { progress.value })
            }
        }
        rule.waitForIdle()
        val initialLeaves = counts[AiProbe.COUNT] ?: 0
        assertEquals("two count leaves", 2, initialLeaves)

        val distinct = mutableSetOf(0)
        repeat(300) { i ->
            val understood = i * 3
            rule.runOnIdle { progress.value = progress.value.copy(understood = understood) }
            rule.waitForIdle()
            distinct += quantize(understood, AI_COUNT_STEP)
        }

        assertEquals("sentence container compositions", 1, counts[AiProbe.SENTENCE])
        val leafRecompositions = (counts[AiProbe.COUNT] ?: 0) - initialLeaves
        assertTrue(
            "leaf recomposed $leafRecompositions times for ${distinct.size} values",
            leafRecompositions <= distinct.size,
        )
        assertTrue(
            "leaf must actually update ($leafRecompositions)",
            leafRecompositions >= distinct.size - 1,
        )
        // 897 rounds down to 890; accessibility text follows progress without recomposition.
        rule
            .onNode(hasContentDescription("890 of 8,240 photos searchable", substring = true))
            .assertExists()
    }
}
