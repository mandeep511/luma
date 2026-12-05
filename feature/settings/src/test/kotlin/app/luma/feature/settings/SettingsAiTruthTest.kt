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
import app.luma.feature.settings.ai.ModelAction
import app.luma.feature.settings.ai.ModelActionResult
import app.luma.feature.settings.ai.ModelPackSpec
import app.luma.feature.settings.ai.ModelState
import app.luma.feature.settings.ai.PackDisk
import app.luma.feature.settings.ai.SearchWorkPhase
import app.luma.feature.settings.ai.SearchWorkState
import app.luma.feature.settings.ai.actionMessage
import app.luma.feature.settings.ai.modelActions
import app.luma.feature.settings.ai.modelBytesLine
import app.luma.feature.settings.ai.modelPackRow
import app.luma.feature.settings.ai.readinessCount
import app.luma.feature.settings.ai.readinessProgress
import app.luma.feature.settings.ai.readinessStateLine
import app.luma.feature.settings.ai.readinessTitle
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
            searchable = 999,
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
    ) =
        IndexingFacts(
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
        assertFalse(copy.first.contains("Every photo is searchable"))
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
        assertFalse(copy.first.contains("Every photo is searchable"))
        assertFalse(copy.first.contains("Search is ready"))
        assertEquals("Nothing searchable yet", readinessTitle(true, f))
        assertNull(readinessCount(f))
        assertTrue(readinessStateLine(f)!!.contains("starts"))
    }

    @Test
    fun partialVisualCoverageNeverClaimsCompletion() {
        val f = visual(10, 100).toFacts(52, false, false, today = null)
        assertEquals(10, f.done)
        assertEquals(100, f.total)
        assertEquals(90, f.left)
        assertFalse(
            SettingsCopy.statusSentence(true, f).first.contains("Every photo is searchable")
        )
        assertEquals("Search is ready", readinessTitle(true, f))
        assertEquals("10 of 100 photos searchable", readinessCount(f))
        assertTrue(readinessStateLine(f)!!.startsWith("90 left"))
        assertEquals(0.1f, readinessProgress(true, f))
    }

    @Test
    fun chargingOnlyUnpluggedSaysWaitingForAChargerNotWorking() {
        val f =
            facts(10, 100)
                .copy(
                    firstPassDone = true,
                    charging = false,
                    phase = IndexingPhase.Waiting,
                    waitReason = WaitReason.Charger,
                )
        val line = readinessStateLine(f, chargingOnly = true, batteryFloor = 50)!!
        assertTrue(
            line,
            line.contains("waiting for a charger") || line.contains("waits for a charger"),
        )
        assertTrue(line.contains("Only while charging is on"))
        assertFalse(line.contains("working"))
    }

    @Test
    fun aResolvedButPartialIndexDoesNotClaimMoreWorkOrCompletion() {
        val f =
            facts(80, 100)
                .copy(
                    firstPassDone = true,
                    charging = true,
                    phase = IndexingPhase.Complete,
                    waitReason = null,
                )
        val line = readinessStateLine(f)!!
        assertTrue(line, line.contains("no search result"))
        assertFalse(line.contains("Every photo is searchable"))
        assertFalse(line.contains("charging"))
    }

    @Test
    fun anIdleWindowIsNotBlamedOnTheCharger() {
        val f =
            facts(10, 100)
                .copy(
                    firstPassDone = true,
                    charging = false,
                    phase = IndexingPhase.Waiting,
                    waitReason = WaitReason.Charger,
                )
        val line = readinessStateLine(f, chargingOnly = false, batteryFloor = 50)!!
        assertTrue(line, line.contains("idle"))
        assertFalse(line, line.contains("charger"))
    }

    @Test
    fun anytimeUnpluggedSaysItContinuesOnBatteryAboveTheFloor() {
        val f =
            facts(10, 100)
                .copy(
                    firstPassDone = true,
                    charging = false,
                    batteryPercent = 72,
                    phase = IndexingPhase.Running,
                    waitReason = null,
                )
        val line = readinessStateLine(f, chargingOnly = false, batteryFloor = 50)!!
        assertTrue(line, line.contains("on battery above 50%"))
        assertFalse(line.contains("while charging"))
    }

    @Test
    fun batteryLowNamesTheFloorAndTheRealPercent() {
        val f =
            facts(10, 100)
                .copy(
                    firstPassDone = true,
                    charging = false,
                    batteryPercent = 31,
                    phase = IndexingPhase.Waiting,
                    waitReason = WaitReason.BatteryLow,
                )
        val line = readinessStateLine(f, chargingOnly = false, batteryFloor = 50)!!
        assertTrue(line, line.contains("waits for 50% battery"))
        assertTrue(line.contains("now 31%"))
    }

    @Test
    fun thermalAndSaverWaitsDoNotClaimWork() {
        val base =
            facts(10, 100)
                .copy(
                    firstPassDone = true,
                    charging = true,
                    phase = IndexingPhase.Waiting,
                )
        val thermal = readinessStateLine(base.copy(waitReason = WaitReason.Thermal))!!
        assertTrue(thermal, thermal.contains("cool down"))
        val saver = readinessStateLine(base.copy(waitReason = WaitReason.PowerSaver))!!
        assertTrue(saver, saver.contains("Battery Saver"))
    }

    @Test
    fun chargingOnlyBeforeTheFirstPassNeverPromisesBattery() {
        val sentence = SettingsCopy.batterySentence(50, chargingOnly = true, firstPassDone = false)
        assertTrue(sentence, sentence.contains("always needs one"))
        assertFalse(sentence.contains("Turn off Only while charging"))
    }

    @Test
    fun pausedIsNotDescribedAsWorking() {
        val f =
            facts(10, 100)
                .copy(
                    firstPassDone = true,
                    charging = true,
                    phase = IndexingPhase.Paused,
                )
        val line = readinessStateLine(f)!!
        assertTrue(line, line.contains("paused"))
        assertFalse(line.contains("working"))
    }

    @Test
    fun completeVisualCoverageRequiresRealCoverage() {
        val f = visual(100, 100, IndexingPhase.Complete).toFacts(52, true, true)
        assertEquals("Every photo is searchable", readinessStateLine(f))
        assertEquals("Search is ready", readinessTitle(true, f))
        assertEquals(
            "Every photo is searchable.",
            SettingsCopy.statusSentence(true, f).first,
        )
        // The aggregate understood/total is not Visual coverage.
        assertEquals(100, f.done)
        assertTrue(
            SettingsCopy.statusSentence(true, facts(0, 0))
                .first
                .contains("Nothing is searchable yet")
        )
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

    private val pack =
        ModelPackSpec(
            id = "test.pack",
            name = "Test pack",
            role = "Finds test things",
            license = "MIT",
            totalBytes = 1_000,
            published = true,
        )

    private fun row(
        disk: PackDisk = PackDisk(totalBytes = pack.totalBytes),
        work: SearchWorkState = SearchWorkState(),
        resident: Boolean = false,
        verifying: Boolean = false,
        spec: ModelPackSpec = pack,
        freeBytes: Long? = null,
        spaceNeededBytes: Long = 0L,
    ) = modelPackRow(spec, disk, work, resident, verifying, freeBytes, spaceNeededBytes)

    @Test
    fun verifiedDiskIsColdUntilResident() {
        val disk = PackDisk(verified = true, downloadedBytes = 1_000, totalBytes = 1_000)
        val cold = row(disk)
        assertEquals(ModelState.Downloaded, cold.state)
        assertTrue(cold.detail!!.contains("Loads"))
        val warm = row(disk, resident = true)
        assertEquals(ModelState.Loaded, warm.state)
        assertTrue(warm.detail!!.contains("memory"))
    }

    @Test
    fun queuedPartialAndRunningAreNeverDownloaded() {
        assertEquals(ModelState.NotDownloaded, row().state)

        val queued = row(work = SearchWorkState(SearchWorkPhase.Enqueued))
        assertEquals(ModelState.Queued, queued.state)
        assertEquals("Waiting to start.", queued.detail)
        // A queued row shows bytes already on disk, never completion.
        assertTrue(modelBytesLine(queued).startsWith("0 B of 1 KB"))

        val partial =
            row(
                disk = PackDisk(downloadedBytes = 400, totalBytes = 1_000),
                work = SearchWorkState(SearchWorkPhase.Enqueued, unmetered = true),
            )
        assertEquals(ModelState.Queued, partial.state)
        assertTrue(modelBytesLine(partial).startsWith("400 B of 1 KB"))

        val running =
            row(
                work =
                    SearchWorkState(
                        SearchWorkPhase.Running,
                        doneBytes = 500,
                        totalBytes = 1_000,
                        unmetered = true,
                    )
            )
        assertEquals(ModelState.Downloading, running.state)
        assertEquals(0.5f, running.progress)
        assertEquals("Downloading on Wi-Fi.", running.detail)
    }

    @Test
    fun blockedRetryVerifyingAndFailureKeepTheirReason() {
        assertEquals(
            // ENQUEUED alone never proves the Wi-Fi constraint is what is blocking.
            "Waiting to start.",
            row(work = SearchWorkState(SearchWorkPhase.Enqueued, unmetered = true)).detail,
        )
        assertEquals(
            "Waiting for Wi-Fi.",
            row(work = SearchWorkState(SearchWorkPhase.Blocked, unmetered = true)).detail,
        )
        assertEquals(
            ModelState.Retrying,
            row(work = SearchWorkState(SearchWorkPhase.Retrying, attempt = 2)).state,
        )
        assertEquals(ModelState.Verifying, row(verifying = true).state)
        val failed =
            row(
                work =
                    SearchWorkState(SearchWorkPhase.Failed, failure = "Needs 400 MB; 120 MB free.")
            )
        assertEquals(ModelState.Failed, failed.state)
        assertEquals("Needs 400 MB; 120 MB free.", failed.detail)
        assertEquals(
            "The download finished but didn't verify. Try again.",
            row(work = SearchWorkState(SearchWorkPhase.Succeeded)).detail,
        )
    }

    @Test
    fun cancelledIsNotDownloadedAndCanBeRetried() {
        val cancelled = row(work = SearchWorkState(SearchWorkPhase.Cancelled))
        assertEquals(ModelState.NotDownloaded, cancelled.state)
        assertEquals("Download cancelled.", cancelled.detail)
        assertEquals(setOf(ModelAction.Download), cancelled.actions)
    }

    @Test
    fun aSpaceShortageIsAConditionWithLiveNumbersNotAFailure() {
        // 1,000-byte pack, nothing on disk. The app monitor folds the download gate's stated
        // 64 MiB headroom into spaceNeededBytes, so the number the row quotes is what the
        // download actually insists on: ~67.1 MB. The volume has 30 MB.
        val needed = 1_000L + 67_108_864L
        val free = 30_000_000L

        val enqueued =
            row(
                work = SearchWorkState(SearchWorkPhase.Enqueued),
                freeBytes = free,
                spaceNeededBytes = needed,
            )
        assertEquals(ModelState.WaitingSpace, enqueued.state)
        // Both numbers in SettingsCopy.bytes' own shape: the formatter prints 30,000,000 as 30.0
        // MB.
        assertEquals(
            "Needs ~67.1 MB free · 30.0 MB available. It starts on its own once there's room.",
            enqueued.detail,
        )
        assertEquals(setOf(ModelAction.Cancel), enqueued.actions)

        // Retrying under the same condition: the row refuses to say "Trying again".
        val retrying =
            row(
                work = SearchWorkState(SearchWorkPhase.Retrying, attempt = 2),
                freeBytes = free,
                spaceNeededBytes = needed,
            )
        assertEquals(ModelState.WaitingSpace, retrying.state)

        // A terminal record from the pre-fix builds that failed only for space is the same
        // condition once the monitor measures it.
        val terminal =
            row(
                work =
                    SearchWorkState(
                        SearchWorkPhase.Failed,
                        failure = "Needs ~465 MB free · 120 MB available.",
                    ),
                freeBytes = free,
                spaceNeededBytes = needed,
            )
        assertEquals(ModelState.WaitingSpace, terminal.state)
    }

    @Test
    fun aConditionThatHasClearedShowsTheWorkRecordOwnWordsAgain() {
        val needed = 1_000L + 67_108_864L
        // Room to spare: the record's own state speaks; no stale space claim survives.
        assertEquals(
            ModelState.Queued,
            row(
                    work = SearchWorkState(SearchWorkPhase.Enqueued),
                    freeBytes = 10_000_000_000L,
                    spaceNeededBytes = needed,
                )
                .state,
        )
        assertEquals(
            ModelState.Retrying,
            row(
                    work = SearchWorkState(SearchWorkPhase.Retrying, attempt = 2),
                    freeBytes = 10_000_000_000L,
                    spaceNeededBytes = needed,
                )
                .state,
        )
        // Not measured yet: fall back to the work record, never guess a number.
        assertEquals(
            ModelState.Retrying,
            row(work = SearchWorkState(SearchWorkPhase.Retrying, attempt = 2)).state,
        )
    }

    @Test
    fun waitingForSpaceIsCancellableLikeEveryArmedState() {
        assertEquals(setOf(ModelAction.Cancel), modelActions(ModelState.WaitingSpace))
    }

    @Test
    fun changedPinIsUpdateAvailableAndKeepsTheOldModelWorking() {
        val update = row(disk = PackDisk(totalBytes = 1_000, updatePending = true))
        assertEquals(ModelState.UpdateAvailable, update.state)
        assertTrue(update.detail!!.contains("keeps working"))
        assertEquals(setOf(ModelAction.Update, ModelAction.Remove), update.actions)

        val cancelled =
            row(
                disk = PackDisk(totalBytes = 1_000, updatePending = true),
                work = SearchWorkState(SearchWorkPhase.Cancelled),
            )
        assertEquals(ModelState.UpdateAvailable, cancelled.state)
        assertTrue(cancelled.detail!!.contains("still works"))
    }

    @Test
    fun unpinnedPackIsUnavailableWithCatalogNote() {
        val unpinned =
            pack.copy(
                published = false,
                unavailableNote = "Not published yet: The object detector.",
            )
        val unavailable = row(spec = unpinned)
        assertEquals(ModelState.Unavailable, unavailable.state)
        assertEquals("Not published yet: The object detector.", unavailable.detail)
        assertTrue(unavailable.actions.isEmpty())
    }

    @Test
    fun onlyGenuinelyUnavailablePacksLoseTheirActions() {
        assertEquals(setOf(ModelAction.Download), modelActions(ModelState.NotDownloaded))
        assertEquals(setOf(ModelAction.Cancel), modelActions(ModelState.Queued))
        assertEquals(setOf(ModelAction.Cancel), modelActions(ModelState.Downloading))
        assertEquals(emptySet<ModelAction>(), modelActions(ModelState.Verifying))
        assertEquals(
            setOf(ModelAction.Verify, ModelAction.Reinstall, ModelAction.Remove),
            modelActions(ModelState.Downloaded),
        )
        assertEquals(
            setOf(ModelAction.Verify, ModelAction.Reinstall, ModelAction.Remove),
            modelActions(ModelState.Loaded),
        )
        assertEquals(
            setOf(ModelAction.Update, ModelAction.Remove),
            modelActions(ModelState.UpdateAvailable),
        )
        assertEquals(
            setOf(ModelAction.Retry, ModelAction.Verify, ModelAction.Reinstall),
            modelActions(ModelState.Failed),
        )
        assertEquals(emptySet<ModelAction>(), modelActions(ModelState.Unavailable))
    }

    @Test
    fun removalDoesNotClaimAFreshDownloadOrVerification() {
        val downloaded =
            row(disk = PackDisk(verified = true, downloadedBytes = 1_000, totalBytes = 1_000))
        assertEquals(
            "Removed Test pack from this phone.",
            actionMessage(downloaded, ModelAction.Remove, ModelActionResult.Removed),
        )
        assertEquals(
            "Download cancelled. You can resume any time.",
            actionMessage(downloaded, ModelAction.Cancel, ModelActionResult.Cancelled),
        )
        assertEquals(
            "Files check out. Test pack is verified on this phone.",
            actionMessage(downloaded, ModelAction.Verify, ModelActionResult.Verified(true)),
        )
        assertEquals(
            "Some files didn't check out. Reinstall to download them again.",
            actionMessage(downloaded, ModelAction.Verify, ModelActionResult.Verified(false)),
        )
    }
}

/** The ViewModel must build its environment through the injected factory, not a local fake. */
@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelFactoryTest {
    @Before fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After fun tearDown() = Dispatchers.resetMain()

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
        val env = SettingsEnvironment(s, InMemorySecretStore(), searchConsent = port)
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
        val env = SettingsEnvironment(s, InMemorySecretStore(), searchConsent = port)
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
        val env = SettingsEnvironment(s, InMemorySecretStore(), searchConsent = port)
        val controller = SettingsController(env, scope)
        controller.applyDeepLinkChange("ai.understand_enabled", "true")
        assertEquals(listOf(true to false), port.calls)
        controller.snackbar.current.lastOrNull()?.dismiss()
    }
}
