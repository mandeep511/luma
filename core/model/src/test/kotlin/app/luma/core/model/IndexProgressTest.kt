package app.luma.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The one progress model every surface renders. Progress is cumulative vectors in the active space,
 * never work done in a run, so a ledger re-seed cannot make the displayed number go backwards.
 */
class IndexProgressTest {
    @Test
    fun runningOnAChargerUnderChargingOnlySaysSo() {
        val p =
            progress(
                searchable = 2_825,
                total = 23_560,
                phase = IndexingPhase.Running,
                charging = true,
                onlyWhileCharging = true,
            )
        assertEquals(IndexPhase.Running, p.phase)
        assertNull(p.pauseReason)
        assertEquals(2_825, p.searchable)
        assertEquals(23_560, p.total)
        assertEquals(2_825f / 23_560f, p.fraction, 1e-6f)
    }

    @Test
    fun aRunningPhaseThePolicyCannotSustainIsAChargerPause() {
        val beforeFirst =
            progress(phase = IndexingPhase.Running, charging = false, firstIndexDone = false)
        assertEquals(IndexPhase.Paused, beforeFirst.phase)
        assertEquals(IndexPauseReason.Charging, beforeFirst.pauseReason)

        val chargingOnly =
            progress(
                phase = IndexingPhase.Running,
                charging = false,
                onlyWhileCharging = true,
                firstIndexDone = true,
            )
        assertEquals(IndexPhase.Paused, chargingOnly.phase)
        assertEquals(IndexPauseReason.Charging, chargingOnly.pauseReason)
    }

    @Test
    fun everyWaitReasonMapsToItsOwnPauseReason() {
        assertEquals(IndexPauseReason.Charging, wait(WaitReason.Charger))
        assertEquals(IndexPauseReason.Battery, wait(WaitReason.BatteryLow))
        // Battery Saver is not "waiting for 50 %": the sentence would be false.
        assertEquals(IndexPauseReason.Saver, wait(WaitReason.PowerSaver))
        assertEquals(IndexPauseReason.Thermal, wait(WaitReason.Thermal))
        assertEquals(IndexPauseReason.Storage, wait(WaitReason.Storage))
        assertEquals(IndexPauseReason.InUse, wait(WaitReason.DeviceInUse))
        assertEquals(IndexPauseReason.Consent, wait(WaitReason.Consent))
        assertEquals(IndexPauseReason.Model, wait(WaitReason.Model))
    }

    @Test
    fun consentAndMissingModelOutrankThePhase() {
        val off = progress(phase = IndexingPhase.Running, consent = false)
        assertEquals(IndexPhase.Paused, off.phase)
        assertEquals(IndexPauseReason.Consent, off.pauseReason)

        val model = progress(phase = IndexingPhase.Running, modelPresent = false)
        assertEquals(IndexPhase.Paused, model.phase)
        assertEquals(IndexPauseReason.Model, model.pauseReason)
    }

    @Test
    fun completeAndIdleAreTerminalWithoutAReason() {
        val complete = progress(phase = IndexingPhase.Complete)
        assertEquals(IndexPhase.Complete, complete.phase)
        assertNull(complete.pauseReason)
        val idle = progress(phase = IndexingPhase.Idle)
        assertEquals(IndexPhase.Idle, idle.phase)
    }

    @Test
    fun unknownTotalMeansNoCountsSoCopyOmitsNumbers() {
        val p = progress(searchable = 0, total = 0, phase = IndexingPhase.Running)
        assertFalse(p.hasCounts)
        assertEquals(0f, p.fraction, 0f)
    }

    @Test
    fun searchableIsClampedToTheVisiblePhotoCount() {
        val p = progress(searchable = 30_000, total = 23_560, phase = IndexingPhase.Running)
        assertEquals(23_560, p.searchable)
        assertTrue(p.allSearchable)
    }

    @Test
    fun aLedgerReseedCannotMakeTheNumberGoBackwards() {
        // Measured before the fix: the ledger's per-run counter went ~2,789 -> 144 after a
        // re-install while the catalog still held 2,825 vectors. Every one of these transitions is
        // a real reseed/reconnect shape; the displayed number is derived from vectors only.
        val states =
            listOf(
                progress(searchable = 2_825, total = 23_560, phase = IndexingPhase.Running),
                // The ledger is wiped and re-seeded; work restarts from zero.
                progress(searchable = 2_825, total = 23_560, phase = IndexingPhase.Idle),
                progress(searchable = 2_825, total = 23_560, phase = IndexingPhase.Running),
                // A reconnect reports "not reported yet".
                progress(searchable = 2_825, total = 23_560, phase = IndexingPhase.Idle),
            )
        val shown = states.map { it.searchable }
        assertEquals(shown.sorted(), shown)
        assertEquals(listOf(2_825, 2_825, 2_825, 2_825), shown)
        assertTrue(states.all { it.total == 23_560 })
    }

    @Test
    fun oneDefinitionOfTotalIsTheOnlyOneAnySurfaceCanShow() {
        // Both the UI status and the notification model clamp against the same visible-photo total;
        // the ledger's own total (23,562) is never a user-facing number.
        val ui = progress(searchable = 2_825, total = 23_560, phase = IndexingPhase.Running)
        val notification =
            progress(searchable = 2_825, total = 23_560, phase = IndexingPhase.Running)
        assertEquals(ui.searchable, notification.searchable)
        assertEquals(ui.total, notification.total)
        assertEquals(23_560, ui.total)
    }

    @Test
    fun defaultStatusProgressUsesTheSameNumbersAndNeverInventsAWait() {
        val status =
            IndexingStatus(
                phase = IndexingPhase.Running,
                searchable = 2_825,
                total = 23_560,
                spaces = emptyList(),
                waitingFor = null,
                percent = 11,
                etaMinutes = null,
            )
        assertEquals(2_825, status.progress.searchable)
        assertEquals(23_560, status.progress.total)
        assertEquals(IndexPhase.Running, status.progress.phase)
        assertNull(status.progress.pauseReason)
    }

    @Test
    fun recheckingIsCarriedSoCopyCanNameADrop() {
        val p = progress(rechecking = true)
        assertTrue(p.rechecking)
        assertFalse(progress().rechecking)
    }

    private fun wait(reason: WaitReason): IndexPauseReason? =
        progress(phase = IndexingPhase.Waiting, waitingFor = reason).pauseReason

    private fun progress(
        searchable: Int = 2_825,
        total: Int = 23_560,
        processing: Int? = null,
        phase: IndexingPhase = IndexingPhase.Running,
        waitingFor: WaitReason? = null,
        charging: Boolean? = true,
        onlyWhileCharging: Boolean = false,
        firstIndexDone: Boolean = true,
        consent: Boolean = true,
        modelPresent: Boolean? = true,
        rechecking: Boolean = false,
    ): IndexProgress =
        indexProgress(
            searchable = searchable,
            total = total,
            processing = processing,
            phase = phase,
            waitingFor = waitingFor,
            charging = charging,
            onlyWhileCharging = onlyWhileCharging,
            firstIndexDone = firstIndexDone,
            consent = consent,
            modelPresent = modelPresent,
            rechecking = rechecking,
        )
}
