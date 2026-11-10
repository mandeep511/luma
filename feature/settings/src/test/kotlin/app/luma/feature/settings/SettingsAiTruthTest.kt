package app.luma.feature.settings

import app.luma.core.model.IndexSpace
import app.luma.core.model.IndexingPhase
import app.luma.core.model.IndexingStatus
import app.luma.core.model.SpaceCoverage
import app.luma.core.model.WaitReason
import app.luma.core.preferences.InMemorySecretStore
import app.luma.core.preferences.InMemorySettingsSource
import app.luma.core.preferences.SettingKeys
import app.luma.core.preferences.SettingsStore
import app.luma.core.preferences.SourceSettingsStore
import app.luma.feature.settings.ai.ModelState
import app.luma.feature.settings.ai.SearchModelDisk
import app.luma.feature.settings.ai.SearchWorkPhase
import app.luma.feature.settings.ai.SearchWorkState
import app.luma.feature.settings.ai.readinessCount
import app.luma.feature.settings.ai.readinessProgress
import app.luma.feature.settings.ai.readinessStateLine
import app.luma.feature.settings.ai.readinessTitle
import app.luma.feature.settings.ai.searchModelRows
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Consent, coverage and verified disk are separate facts; these tests keep the leaves honest. */
class SettingsAiTruthTest {
    private fun visual(done: Int, total: Int, phase: IndexingPhase = IndexingPhase.Running) =
        IndexingStatus(
            phase,
            understood = 999,
            total = 1_000,
            spaces =
                listOf(
                    SpaceCoverage(IndexSpace.Visual, done, total),
                    SpaceCoverage(IndexSpace.Faces, 400, 1_000),
                ),
            waitingFor = null,
            percent = 10,
            etaMinutes = null,
        )

    private fun facts(
        done: Int,
        total: Int,
        model: Boolean = true,
    ) = IndexingFacts(
        done = done,
        total = total,
        today = null,
        firstPassDone = false,
        waitingForCharger = false,
        batteryPercent = 52,
        charging = false,
        minutesLeft = null,
        searchModelOnDisk = model,
    )

    @Test
    fun emptyUnknownCoverageDoesNotClaimReadyOrComplete() {
        val f = facts(0, 0, model = false)
        val copy = SettingsCopy.statusSentence(true, f)
        assertFalse(copy.first.contains("Every photo is understood"))
        assertFalse(copy.first.contains("Search is ready"))
        assertFalse(readinessTitle(true, f).contains("Search is ready"))
        assertNull(readinessCount(f))
        assertEquals(0f, readinessProgress(true, f))
        assertTrue(readinessStateLine(f)!!.contains("downloads"))
    }

    @Test
    fun enabledWithoutCoverageSaysNotIndexedYet() {
        val f = facts(0, 0, model = true)
        val copy = SettingsCopy.statusSentence(true, f)
        assertFalse(copy.first.contains("Every photo is understood"))
        assertFalse(copy.first.contains("Search is ready"))
        assertEquals("Not indexed yet", readinessTitle(true, f))
        assertNull(readinessCount(f))
        assertTrue(readinessStateLine(f)!!.contains("starts"))
    }

    @Test
    fun partialVisualCoverageNeverClaimsCompletion() {
        val f = visual(10, 100).toFacts(52, false, false, today = null)
        assertEquals(10, f.done)
        assertEquals(100, f.total)
        assertEquals(90, f.left)
        assertFalse(SettingsCopy.statusSentence(true, f).first.contains("Every photo is understood"))
        assertEquals("Search is ready", readinessTitle(true, f))
        assertEquals("10 of 100 photos understood", readinessCount(f))
        assertTrue(readinessStateLine(f)!!.startsWith("90 left"))
        assertEquals(0.1f, readinessProgress(true, f))
    }

    @Test
    fun completeVisualCoverageRequiresRealCoverage() {
        val f = visual(100, 100, IndexingPhase.Complete).toFacts(52, true, true)
        assertEquals("Every photo is understood", readinessStateLine(f))
        assertEquals("Search is ready", readinessTitle(true, f))
        assertEquals(
            "Every photo is understood.",
            SettingsCopy.statusSentence(true, f).first,
        )
        // The aggregate understood/total is not Visual coverage.
        assertEquals(100, f.done)
        assertFalse(SettingsCopy.statusSentence(true, facts(0, 0)).first.contains("understood"))
    }

    @Test
    fun disconnectedRuntimeLeavesBatteryUnknownAndDoesNotClaimChargerWait() {
        val status =
            IndexingStatus(
                IndexingPhase.Waiting,
                10,
                100,
                listOf(SpaceCoverage(IndexSpace.Visual, 10, 100)),
                WaitReason.DeviceInUse,
                10,
                null,
            )
        val f = status.toFacts(batteryPercent = null, charging = null, firstPassDone = false)
        assertNull(f.batteryPercent)
        assertNull(f.charging)
        assertFalse(f.waitingForCharger)
    }

    @Test
    fun disabledConsentIsNeverReadiness() {
        val f = facts(100, 100)
        assertEquals(
            "Photo understanding is off." to " Search finds dates, places and folders.",
            SettingsCopy.statusSentence(false, f),
        )
        assertEquals("Photo understanding is off", readinessTitle(false, f))
        assertEquals(0f, readinessProgress(false, f))
    }

    @Test
    fun verifiedDiskIsColdUntilResident() {
        val disk = SearchModelDisk(verified = true, downloadedBytes = 387_710_976, totalBytes = 387_710_976)
        val cold = searchModelRows(387_710_976, 5_500_000, disk, SearchWorkState(), resident = false)
        assertEquals(ModelState.Downloaded, cold[0].state)
        assertTrue(cold[0].detail!!.contains("Loads"))
        val warm = searchModelRows(387_710_976, 5_500_000, disk, SearchWorkState(), resident = true)
        assertEquals(ModelState.Loaded, warm[0].state)
    }

    @Test
    fun workStatesMapHonestly() {
        fun row(work: SearchWorkState, disk: SearchModelDisk = SearchModelDisk()) =
            searchModelRows(387_710_976, 5_500_000, disk, work, resident = false)[0]

        assertEquals(ModelState.Queued, row(SearchWorkState(SearchWorkPhase.Enqueued)).state)
        assertEquals(
            // ENQUEUED alone never proves the Wi-Fi constraint is what is blocking.
            "Waiting to start",
            row(SearchWorkState(SearchWorkPhase.Enqueued, unmetered = true)).detail,
        )
        assertEquals(
            ModelState.Queued,
            row(SearchWorkState(SearchWorkPhase.Blocked, unmetered = true)).state,
        )
        assertEquals(
            "Waiting for Wi-Fi",
            row(SearchWorkState(SearchWorkPhase.Blocked, unmetered = true)).detail,
        )
        assertEquals(
            ModelState.Retrying,
            row(SearchWorkState(SearchWorkPhase.Retrying, attempt = 2)).state,
        )
        val running =
            row(SearchWorkState(SearchWorkPhase.Running, doneBytes = 50, totalBytes = 100))
        assertEquals(ModelState.Downloading, running.state)
        assertEquals(0.5f, running.progress)
        val failed =
            row(SearchWorkState(SearchWorkPhase.Failed, failure = "Needs 400 MB; 120 MB free."))
        assertEquals(ModelState.Failed, failed.state)
        assertEquals("Needs 400 MB; 120 MB free.", failed.detail)
        val cancelled = row(SearchWorkState(SearchWorkPhase.Cancelled))
        assertEquals(ModelState.NotDownloaded, cancelled.state)
        assertEquals("Download cancelled", cancelled.detail)
        val succeededUnverified = row(SearchWorkState(SearchWorkPhase.Succeeded))
        assertEquals(ModelState.Failed, succeededUnverified.state)
        assertEquals(ModelState.NotDownloaded, row(SearchWorkState()).state)
    }

    @Test
    fun objectDetectorIsAlwaysUnavailable() {
        val rows =
            searchModelRows(
                387_710_976,
                5_500_000,
                SearchModelDisk(verified = true),
                SearchWorkState(),
                resident = true,
            )
        assertEquals(2, rows.size)
        assertEquals(ModelState.Unavailable, rows[1].state)
        assertTrue(rows[1].detail!!.contains("Not published"))
    }
}

/** The ViewModel must build its environment through the injected factory, not a local fake. */
@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelFactoryTest {
    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun viewModelCreatesEnvironmentThroughFactory() {
        var calls = 0
        var created: SettingsEnvironment? = null
        val factory =
            object : SettingsEnvironmentFactory {
                override fun create(scope: CoroutineScope): SettingsEnvironment {
                    calls++
                    return testEnvironment().also { created = it }
                }
            }
        val vm = SettingsViewModel(factory)
        assertEquals(1, calls)
        assertSame(created, vm.env)
    }
}

/** Consent writes must reach the app-owned port; direct store writes would skip queueing. */
class SettingsConsentRoutingTest {
    private class RecordingConsent(private val store: SettingsStore) : SearchConsentPort {
        val calls = mutableListOf<Pair<Boolean, Boolean>>()

        override suspend fun setSearchConsent(enabled: Boolean, allowMobileData: Boolean) {
            calls += enabled to allowMobileData
            store.set(SettingKeys.AiModelDownloads, if (allowMobileData) "any" else "wifi")
            store.set(SettingKeys.AiUnderstandEnabled, enabled)
        }
    }

    private fun store(scope: CoroutineScope): SettingsStore =
        SourceSettingsStore(InMemorySettingsSource(), scope)

    @Test
    fun enablingRoutesThroughCoordinatorPort() = runTest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val s = store(scope)
        val port = RecordingConsent(s)
        val env =
            SettingsEnvironment(s, InMemorySecretStore(), searchConsent = port)
        val controller = SettingsController(env, scope)
        controller.set(SettingKeys.AiUnderstandEnabled, true)
        assertEquals(listOf(true to false), port.calls)
        assertTrue(s.read(SettingKeys.AiUnderstandEnabled))
        assertEquals("wifi", s.read(SettingKeys.AiModelDownloads))
    }

    @Test
    fun mobileChoiceWhileEnabledReachesPort() = runTest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val s = store(scope)
        val port = RecordingConsent(s)
        val env =
            SettingsEnvironment(s, InMemorySecretStore(), searchConsent = port)
        val controller = SettingsController(env, scope)
        controller.set(SettingKeys.AiUnderstandEnabled, true)
        controller.set(SettingKeys.AiModelDownloads, "any")
        assertEquals(true to false, port.calls[0])
        assertEquals(true to true, port.calls[1])
        assertEquals("any", s.read(SettingKeys.AiModelDownloads))
    }

    @Test
    fun deepLinkConsentChangeUsesPort() = runTest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val s = store(scope)
        val port = RecordingConsent(s)
        val env =
            SettingsEnvironment(s, InMemorySecretStore(), searchConsent = port)
        val controller = SettingsController(env, scope)
        controller.applyDeepLinkChange("ai.understand_enabled", "true")
        assertEquals(listOf(true to false), port.calls)
        controller.snackbar.current?.dismiss()
    }
}
