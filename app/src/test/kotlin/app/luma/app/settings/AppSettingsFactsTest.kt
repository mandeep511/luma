package app.luma.app.settings

import app.luma.core.data.api.DeviceStorage
import app.luma.core.media.mediastore.MediaVolume
import app.luma.core.ml.api.RuntimeState
import app.luma.core.model.IndexSpace
import app.luma.core.model.IndexingPhase
import app.luma.core.model.IndexingStatus
import app.luma.core.model.MediaAccessLevel
import app.luma.core.model.SearchCoverage
import app.luma.core.model.SpaceCoverage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Readiness and library facts must not turn demo values or a disconnected runtime into truth. */
class AppSettingsFactsTest {
    private class FakeSource : SettingsFactsSource {
        override val indexingStatus = MutableStateFlow(IndexingStatus.Idle)
        override val coverage = MutableStateFlow(SearchCoverage(0, 0, 0, 0))
        override val modelVerified = MutableStateFlow(false)
        override val runtime = MutableStateFlow(RuntimeState.Disconnected)
        override val access = MutableStateFlow<MediaAccessLevel?>(null)
        override val visiblePhotos = MutableStateFlow<Int?>(null)
        override val trashItems = MutableStateFlow<Int?>(null)
        override val trashBytes = MutableStateFlow<Long?>(null)
        override val peopleCount = MutableStateFlow<Int?>(null)
        override val attachedVolumes = MutableStateFlow<List<MediaVolume>?>(null)
        override val deviceStorage = MutableStateFlow<DeviceStorage?>(null)
        override val connectedFolders = MutableStateFlow(0)
        override val firstProvider = MutableStateFlow<String?>(null)
        override val diagnosticsBytes = MutableStateFlow<Long?>(null)
        var deviceRefreshes = 0

        override suspend fun refreshDeviceFacts() {
            deviceRefreshes++
        }
    }

    private val visual =
        IndexingStatus(
            phase = IndexingPhase.Running,
            understood = 990,
            total = 1_000,
            spaces =
                listOf(
                    SpaceCoverage(IndexSpace.Visual, 7, 10),
                    SpaceCoverage(IndexSpace.Faces, 900, 1_000),
                ),
            waitingFor = null,
            percent = 70,
            etaMinutes = null,
        )

    private fun facts(source: FakeSource = FakeSource()) =
        AppSettingsFacts(
            source,
            versionName = "9.9.9",
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        )

    @Test
    fun disconnectedRuntimeLeavesBatteryAndChargerUnknown() {
        // RuntimeState.Disconnected deliberately carries batteryPercent = 100; it is not real.
        val source = FakeSource().apply { indexingStatus.value = visual }
        val f = facts(source).indexing.value
        assertNull(f.batteryPercent)
        assertNull(f.charging)
        assertFalse(f.firstPassDone)
        assertNull(f.today)
        assertNull(f.minutesLeft)
    }

    @Test
    fun searchCoverageIsTheCanonicalVisualCountNotRuntimeLedgerProgress() {
        val source =
            FakeSource().apply {
                indexingStatus.value = visual
                coverage.value =
                    SearchCoverage(total = 10, visualIndexed = 5, textIndexed = 0, facesIndexed = 0)
            }
        val f = facts(source).indexing.value
        // Runtime spaces say 7/10; Search (media_vectors) says 5/10. Settings must agree with
        // Search.
        assertEquals(5, f.done)
        assertEquals(10, f.total)
        assertEquals(5, f.left)
    }

    @Test
    fun connectedRuntimeSuppliesBatteryChargerAndFirstPass() {
        val source =
            FakeSource().apply {
                indexingStatus.value = visual
                modelVerified.value = true
                runtime.value =
                    RuntimeState.Disconnected.copy(
                        connected = true,
                        batteryPercent = 52,
                        charging = false,
                        firstIndexDone = true,
                    )
            }
        val f = facts(source).indexing.value
        assertEquals(52, f.batteryPercent)
        assertEquals(false, f.charging)
        assertTrue(f.firstPassDone)
        assertTrue(f.searchModelOnDisk)
    }

    @Test
    fun modelVerificationFlowsIntoFacts() {
        val source = FakeSource()
        assertFalse(facts(source).indexing.value.searchModelOnDisk)
        source.modelVerified.value = true
        assertTrue(facts(source).indexing.value.searchModelOnDisk)
    }

    @Test
    fun libraryCountsComeFromRealSources() {
        val source =
            FakeSource().apply {
                access.value = MediaAccessLevel.Partial
                visiblePhotos.value = 123
                trashItems.value = 4
                trashBytes.value = 900L
                peopleCount.value = 2
                attachedVolumes.value =
                    listOf(MediaVolume("external_primary", "Internal storage", removable = false))
                deviceStorage.value = DeviceStorage(freeBytes = 1_000L, totalBytes = 2_000L)
                connectedFolders.value = 1
            }
        val lib = facts(source).library.value
        assertEquals(123, lib.photosVisible)
        assertEquals(MediaAccessLevel.Partial, lib.access)
        assertEquals(4, lib.trashItems)
        assertEquals(900L, lib.trashBytes)
        assertEquals(2, lib.peopleCount)
        assertEquals(1_000L, lib.internalFreeBytes)
        assertEquals(2_000L, lib.internalTotalBytes)
        assertEquals(false, lib.sdCardAvailable)
        // One attached volume plus one connected SAF folder.
        assertEquals(2, lib.sourceCount)
    }

    @Test
    fun revokedAccessDoesNotPresentStaleCatalogRowsAsCurrentPhotos() {
        val source =
            FakeSource().apply {
                access.value = MediaAccessLevel.None
                visiblePhotos.value = 123
            }
        assertNull(facts(source).library.value.photosVisible)
    }

    @Test
    fun unavailableSourcesStayNullInsteadOfShowingDemoNumbers() {
        val f = facts()
        assertNull(f.library.value.photosVisible)
        assertNull(f.library.value.access)
        assertNull(f.library.value.trashItems)
        assertNull(f.library.value.internalFreeBytes)
        assertNull(f.library.value.sdCardAvailable)
        assertNull(f.spentCents.value)
        assertNull(f.collectorHost.value)
        assertNull(f.diagnosticsBytes.value)
        assertEquals("9.9.9", f.versionName)
    }

    @Test
    fun firstProviderIsTheFirstEnabledRealProvider() {
        val source = FakeSource().apply { firstProvider.value = "OpenRouter" }
        assertEquals("OpenRouter", facts(source).firstProvider.value)
    }

    /** Settings refreshes the device facts on resume; a value measured once is stale, not truth. */
    @Test
    fun deviceFactsAreRemeasuredOnDemand() = runBlocking {
        val source = FakeSource()
        val f = facts(source)
        f.refreshDeviceFacts()
        assertEquals(1, source.deviceRefreshes)
    }
}
