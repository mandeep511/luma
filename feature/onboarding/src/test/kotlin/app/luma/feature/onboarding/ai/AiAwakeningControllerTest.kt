package app.luma.feature.onboarding.ai

import app.luma.feature.onboarding.InMemoryOnboardingStore
import app.luma.feature.onboarding.OnboardingPrefs
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AiAwakeningControllerTest {
    private val scope = TestScope(UnconfinedTestDispatcher())
    private val store = InMemoryOnboardingStore()
    private val sink = FakeAiConsentSink()
    private var env = IndexEnvironment()

    private fun controller() = AiAwakeningController(store, sink, scope, { env })

    @Test
    fun restoredPeopleConsentDoesNotWaitForSearchQueueAcknowledgement() = scope.runTest {
        store.update { OnboardingPrefs(searchConsent = true, faceConsent = true) }
        val ack = kotlinx.coroutines.CompletableDeferred<Unit>()
        val delayed =
            object : AiConsentSink by sink {
                override suspend fun resumeSearchConsent() {
                    ack.await()
                }
            }
        val c = AiAwakeningController(store, delayed, scope) { env }
        c.resumeRestoredConsents()
        try {
            assertEquals(listOf(true), sink.faceCalls)
        } finally {
            ack.complete(Unit)
        }
    }

    @Test
    fun failedEnqueueReportsFailureRatherThanQueuedAndFacesRemainIndependent() = scope.runTest {
        val failed =
            object : AiConsentSink by sink {
                override suspend fun setSearchConsent(enabled: Boolean, allowMobileData: Boolean) {
                    throw IllegalStateException("database unavailable")
                }
            }
        val c = AiAwakeningController(store, failed, scope) { env }
        val got = mutableListOf<AiMessage>()
        val job =
            launch(UnconfinedTestDispatcher(testScheduler)) { c.messages.collect { got += it } }
        c.openSearchSheet()
        c.searchTurnOn()
        c.faceAnswer(false)
        assertEquals(listOf(false), sink.faceCalls)
        assertEquals(listOf(AiMessage.SetupFailed), got)
        job.cancel()
    }

    @Test
    fun finishingSheetsWaitsForSearchEnqueueAcknowledgementAndKeepsFacesIndependent() =
        scope.runTest {
            val accepted = kotlinx.coroutines.CompletableDeferred<Unit>()
            val delayed =
                object : AiConsentSink by sink {
                    override suspend fun setSearchConsent(
                        enabled: Boolean,
                        allowMobileData: Boolean,
                    ) {
                        accepted.await()
                    }
                }
            val c = AiAwakeningController(store, delayed, scope) { env }
            val got = mutableListOf<AiMessage>()
            val job =
                launch(UnconfinedTestDispatcher(testScheduler)) { c.messages.collect { got += it } }
            c.openSearchSheet()
            c.searchTurnOn()
            c.faceAnswer(false)
            assertEquals(listOf(false), sink.faceCalls)
            assertTrue("A queued message requires durable acceptance", got.isEmpty())
            accepted.complete(Unit)
            assertEquals(1, got.size)
            job.cancel()
        }

    @Test
    fun invitation_showsOncePerInstall() {
        val c = controller()
        assertTrue(c.canInvite)
        c.showInvitation()
        assertEquals(AiStage.Invitation, c.stage)
        assertTrue(store.prefs.value!!.aiInviteShown)
        c.invitationIgnored()
        assertEquals(AiStage.Hidden, c.stage)
        assertFalse(c.canInvite)
        // A new session (new controller) still never shows it again.
        assertFalse(controller().canInvite)
    }

    @Test
    fun invitationNotNow_emitsTheSnackbar_andNeverReturns() = scope.runTest {
        val c = controller()
        val got = mutableListOf<AiMessage>()
        val job =
            launch(UnconfinedTestDispatcher(testScheduler)) { c.messages.collect { got += it } }
        c.showInvitation()
        c.invitationNotNow()
        assertEquals(listOf(AiMessage.TurnOnAnytime), got)
        assertFalse(c.canInvite)
        job.cancel()
    }

    @Test
    fun ignoredInvitation_hasNoSnackbar() = scope.runTest {
        val c = controller()
        val got = mutableListOf<AiMessage>()
        val job =
            launch(UnconfinedTestDispatcher(testScheduler)) { c.messages.collect { got += it } }
        c.showInvitation()
        c.invitationIgnored()
        assertTrue(got.isEmpty())
        job.cancel()
    }

    @Test
    fun givingUp_blocksTheInvitationThisSession_only() {
        val c = controller()
        c.markGaveUp()
        assertFalse(c.canInvite)
        assertTrue(controller().canInvite)
    }

    @Test
    fun searchThenFaces_recordsBothAnswers() {
        val c = controller()
        c.openSearchSheet()
        assertEquals(AiStage.SearchSheet, c.stage)
        c.searchTurnOn()
        assertEquals(AiStage.FaceSheet, c.stage)
        assertEquals(true, store.prefs.value!!.searchConsent)
        assertEquals(listOf(FakeAiConsentSink.Search(true, false)), sink.searchCalls)
        c.faceAnswer(granted = true)
        assertEquals(AiStage.Hidden, c.stage)
        assertEquals(true, store.prefs.value!!.faceConsent)
        assertEquals(listOf(true), sink.faceCalls)
    }

    @Test
    fun declinedFaces_areRecordedAsDeclined() {
        val c = controller()
        c.openSearchSheet()
        c.searchTurnOn()
        c.faceAnswer(granted = false)
        assertEquals(false, store.prefs.value!!.faceConsent)
        assertEquals(listOf(false), sink.faceCalls)
    }

    @Test
    fun dismissingTheFaceSheet_isNotAnAnswer() {
        val c = controller()
        c.openSearchSheet()
        c.searchTurnOn()
        c.faceDismissed()
        assertEquals(AiStage.Hidden, c.stage)
        assertNull(store.prefs.value!!.faceConsent)
        assertTrue(sink.faceCalls.isEmpty())
    }

    @Test
    fun searchNotNow_turnsNothingOn() {
        val c = controller()
        c.openSearchSheet()
        c.searchNotNow()
        assertEquals(AiStage.Hidden, c.stage)
        assertEquals(false, store.prefs.value!!.searchConsent)
        assertEquals(listOf(FakeAiConsentSink.Search(false, false)), sink.searchCalls)
    }

    @Test
    fun mobileDataChoice_isPassedToTheSink_andPicksTheSnackbar() = scope.runTest {
        env = IndexEnvironment(unmetered = false)
        val c = controller()
        val got = mutableListOf<AiMessage>()
        val job =
            launch(UnconfinedTestDispatcher(testScheduler)) { c.messages.collect { got += it } }
        c.openSearchSheet()
        assertEquals(SearchConsentVariant.MobileData, c.searchVariant)
        c.searchTurnOn(useMobileData = true)
        c.faceAnswer(false)
        assertEquals(true, sink.searchCalls.single().allowMobileData)
        assertEquals(listOf(AiMessage.Queued), got)
        job.cancel()
    }

    @Test
    fun snackbarFollowsTheCondition() {
        val wifi = IndexEnvironment()
        assertEquals(AiMessage.Queued, messageAfterConsent(wifi, false, false))
        assertEquals(
            AiMessage.WaitsForWifi,
            messageAfterConsent(wifi.copy(unmetered = false), false, false),
        )
        assertEquals(
            AiMessage.WaitsForOnline,
            messageAfterConsent(wifi.copy(online = false), false, false),
        )
        assertEquals(AiMessage.WaitsForRoom, messageAfterConsent(wifi, false, whenRoom = true))
    }

    @Test
    fun answersOutOfOrder_areIgnored() {
        val c = controller()
        c.faceAnswer(true)
        c.searchTurnOn()
        assertEquals(AiStage.Hidden, c.stage)
        assertTrue(sink.faceCalls.isEmpty() && sink.searchCalls.isEmpty())
    }

    @Test
    fun reinstall_resumesRestoredConsents_withoutSheets() {
        store.update { OnboardingPrefs(searchConsent = true, faceConsent = true) }
        val c = controller()
        c.resumeRestoredConsents()
        assertEquals(AiStage.Hidden, c.stage)
        assertEquals(listOf(FakeAiConsentSink.Search(true, false)), sink.searchCalls)
        assertEquals(listOf(true), sink.faceCalls)
        assertFalse(c.canInvite)
    }

    @Test
    fun startFreshClearedConsents_resumeDoesNothing() {
        val c = controller()
        c.resumeRestoredConsents()
        assertTrue(sink.searchCalls.isEmpty())
    }

    @Test
    fun firstRunEndedUnasked_keepsTheRuntimeOff_onlyWithoutAConsent() {
        controller().firstRunEndedUnasked()
        assertEquals(1, sink.keptOff)
        store.update { it.copy(searchConsent = true) }
        controller().firstRunEndedUnasked()
        assertEquals(1, sink.keptOff)
    }
}
