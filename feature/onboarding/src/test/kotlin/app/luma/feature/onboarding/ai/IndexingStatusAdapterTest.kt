package app.luma.feature.onboarding.ai

import app.luma.core.model.IndexSpace
import app.luma.core.model.IndexingPhase
import app.luma.core.model.IndexingStatus
import app.luma.core.model.SpaceCoverage
import app.luma.core.model.WaitReason as RuntimeWait
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IndexingStatusAdapterTest {
    private fun status(
        phase: IndexingPhase,
        waiting: RuntimeWait? = null,
        visualDone: Int = 120,
        total: Int = 1_000,
    ) =
        IndexingStatus(
            phase = phase,
            searchable = visualDone / 2,
            total = total * 2,
            spaces = listOf(SpaceCoverage(IndexSpace.Visual, visualDone, total)),
            waitingFor = waiting,
            percent = 12,
            etaMinutes = null,
        )

    private val consented = IndexEnvironment(consented = true, downloadedMb = 388)

    @Test
    fun noConsent_isOff_whateverTheRuntimeSays() {
        val p = progressOf(status(IndexingPhase.Running), IndexEnvironment(consented = false))
        assertEquals(IndexPhase.Off, p.phase)
    }

    @Test
    fun usesTheVisualSpace_asTheDenominator() {
        val p = progressOf(status(IndexingPhase.Running), consented)
        assertEquals(120, p.understood)
        assertEquals(1_000, p.accessible)
        assertEquals(IndexPhase.Understanding, p.phase)
    }

    @Test
    fun chargerWait_isAChargerPause() {
        val p = progressOf(status(IndexingPhase.Waiting, RuntimeWait.Charger), consented)
        assertEquals(IndexPhase.Paused(PauseReason.Charger), p.phase)
        assertEquals(AiRingPhase.PausedCharger, ringStateOf(p).phase)
    }

    @Test
    fun modelWait_tellsOfflineSpaceAndWifiApart() {
        val s = status(IndexingPhase.Waiting, RuntimeWait.Model)
        val base = consented.copy(downloadedMb = 0)
        assertEquals(
            IndexPhase.Waiting(WaitReason.Offline),
            progressOf(s, base.copy(online = false)).phase,
        )
        assertEquals(
            IndexPhase.Waiting(WaitReason.Space),
            progressOf(s, base.copy(freeMb = 100)).phase,
        )
        assertEquals(
            IndexPhase.Waiting(WaitReason.Wifi),
            progressOf(s, base.copy(unmetered = false)).phase,
        )
        assertEquals(IndexPhase.Downloading, progressOf(s, base).phase)
    }

    @Test
    fun runningBeforeThePackIsOnDisk_isDownloading() {
        val p = progressOf(status(IndexingPhase.Running), consented.copy(downloadedMb = 200))
        assertEquals(IndexPhase.Downloading, p.phase)
        assertEquals(200, p.downloadedMb)
    }

    @Test
    fun complete_isTheFirstIndexDone() {
        val p = progressOf(status(IndexingPhase.Complete, visualDone = 1_000), consented)
        assertEquals(IndexPhase.Done, p.phase)
        assertTrue(p.firstIndexComplete)
        assertEquals(AiRingPhase.Done, ringStateOf(p).phase)
    }

    @Test
    fun userPause_andIdleBeforeTheFirstIndex() {
        assertEquals(
            IndexPhase.Paused(PauseReason.User),
            progressOf(status(IndexingPhase.Paused), consented).phase,
        )
        val idle = progressOf(status(IndexingPhase.Idle), consented)
        assertEquals(IndexPhase.Off, idle.phase)
        assertFalse(idle.firstIndexComplete)
    }

    @Test
    fun upgrade_onlyAfterTheFirstIndex() {
        val s = status(IndexingPhase.Running)
        val env = consented.copy(upgrading = true)
        assertEquals(IndexPhase.Understanding, progressOf(s, env).phase)
        assertEquals(IndexPhase.Upgrade, progressOf(s, env.copy(firstIndexComplete = true)).phase)
    }

    @Test
    fun sheetVariant_followsTheEnvironment() {
        assertEquals(SearchConsentVariant.OnWifi, consentVariantOf(IndexEnvironment()))
        assertEquals(
            SearchConsentVariant.Offline,
            consentVariantOf(IndexEnvironment(online = false)),
        )
        assertEquals(
            SearchConsentVariant.MobileData,
            consentVariantOf(IndexEnvironment(unmetered = false)),
        )
        assertEquals(
            SearchConsentVariant.LowStorage,
            consentVariantOf(IndexEnvironment(freeMb = 260)),
        )
        // Unknown free space (0) never claims the phone is full.
        assertEquals(SearchConsentVariant.OnWifi, consentVariantOf(IndexEnvironment(freeMb = 0)))
    }
}
