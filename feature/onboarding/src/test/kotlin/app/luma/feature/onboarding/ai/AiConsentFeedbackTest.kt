package app.luma.feature.onboarding.ai

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.onboarding.InMemoryOnboardingStore
import app.luma.feature.onboarding.R
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AiConsentFeedbackTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun layerShowsAcknowledgedQueueOnceAndDoesNotReplayAfterRecreation() {
        val effects = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val ack = CompletableDeferred<Unit>()
        val sink =
            object : AiConsentSink by FakeAiConsentSink() {
                override suspend fun setSearchConsent(enabled: Boolean, allowMobileData: Boolean) {
                    ack.await()
                }
            }
        val controller =
            AiAwakeningController(InMemoryOnboardingStore(), sink, effects) { IndexEnvironment() }
        val shown = mutableStateOf(true)
        val message = rule.activity.getString(R.string.onb_ai_snack_queued)
        try {
            rule.setContent {
                LumaTheme(darkTheme = false, reducedMotion = true) {
                    if (shown.value) AiConsentFeedback(controller)
                }
            }
            rule.runOnIdle {
                controller.openSearchSheet()
                controller.searchTurnOn()
                controller.faceDismissed()
            }
            rule.onNodeWithText(message).assertDoesNotExist()
            rule.runOnIdle { ack.complete(Unit) }
            rule.onNodeWithText(message).assertExists()
            rule.runOnIdle { shown.value = false }
            rule.waitForIdle()
            rule.runOnIdle { shown.value = true }
            rule.onNodeWithText(message).assertDoesNotExist()
        } finally {
            effects.cancel()
        }
    }
}
