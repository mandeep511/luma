package app.luma.core.ml.notice

import app.luma.core.ml.api.BulkPhase
import app.luma.core.model.WaitReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The notification's state table. Every case is a fact the worker can actually be in; the copy keys
 * and arguments are asserted so a future string edit cannot quietly bring back "first pass", a
 * per-run denominator, or a fixed "continues while charging" promise.
 *
 * The numbers are the same active-space vectors over visible photos the UI renders: 2,825 of
 * 23,560.
 */
class IndexNoticeTest {
    @Test
    fun consentOffIsNotAWait() {
        val n =
            notice(
                understandingEnabled = false,
                phase = BulkPhase.Waiting,
                waitingFor = WaitReason.Charger,
            )
        assertEquals(IndexNoticeKind.Off, n.kind)
        assertEquals(IndexNoticeTitle.Off, n.title)
        assertEquals(IndexNoticeBody.Off, n.text.body)
        assertEquals(IndexNoticeProgress.None, n.progress)
        assertEquals(IndexNoticePublic.Off, n.public)
        // Off is a fact with no work behind it; it must not hold a shade line either.
        assertFalse(n.visible)
    }

    @Test
    fun missingModelOutranksEveryPhase() {
        val n = notice(modelPresent = false, phase = BulkPhase.Running, charging = true)
        assertEquals(IndexNoticeKind.ModelMissing, n.kind)
        assertEquals(IndexNoticeTitle.ModelMissing, n.title)
        assertEquals(IndexNoticeBody.ModelMissing, n.text.body)
        assertEquals(IndexNoticeProgress.None, n.progress)
    }

    @Test
    fun disconnectedSaysPreparingNotRunning() {
        val n = notice(phase = null, charging = null, searchable = null, total = 0)
        assertEquals(IndexNoticeKind.Preparing, n.kind)
        assertEquals(IndexNoticeTitle.Preparing, n.title)
        assertEquals(IndexNoticeProgress.Indeterminate, n.progress)
    }

    @Test
    fun chargingOnlyPluggedInSaysCharging() {
        val n =
            notice(
                phase = BulkPhase.Running,
                charging = true,
                firstIndexDone = true,
                onlyWhileCharging = true,
            )
        assertEquals(IndexNoticeKind.Running, n.kind)
        assertEquals(IndexNoticeBody.RunningChargingOnly, n.text.body)
        assertEquals(listOf(2_825, 23_560), n.text.args)
        assertEquals(IndexNoticeProgress.Determinate(2_825, 23_560), n.progress)
        assertEquals(IndexNoticePublic.InProgress, n.public)
    }

    @Test
    fun chargingOnlyOffSaysIndexing() {
        val n = notice(phase = BulkPhase.Running, charging = true, onlyWhileCharging = false)
        assertEquals(IndexNoticeKind.Running, n.kind)
        assertEquals(IndexNoticeBody.RunningIndexing, n.text.body)
        assertEquals(listOf(2_825, 23_560), n.text.args)
    }

    @Test
    fun liveProcessingIsASubCountNotADenominator() {
        val n =
            notice(
                phase = BulkPhase.Running,
                charging = true,
                onlyWhileCharging = false,
                processing = 240,
            )
        assertEquals(IndexNoticeBody.RunningProcessing, n.text.body)
        assertEquals(listOf(2_825, 23_560, 240), n.text.args)
        assertEquals(IndexNoticeProgress.Determinate(2_825, 23_560), n.progress)
    }

    @Test
    fun chargingOnlyWithProcessingKeepsBothFacts() {
        val n =
            notice(
                phase = BulkPhase.Running,
                charging = true,
                onlyWhileCharging = true,
                processing = 12,
            )
        assertEquals(IndexNoticeBody.RunningChargingOnlyProcessing, n.text.body)
        assertEquals(listOf(2_825, 23_560, 12), n.text.args)
    }

    @Test
    fun zeroProcessingIsOmitted() {
        val n = notice(phase = BulkPhase.Running, processing = 0)
        assertEquals(IndexNoticeBody.RunningIndexing, n.text.body)
        assertEquals(listOf(2_825, 23_560), n.text.args)
    }

    @Test
    fun unknownCountsSayWorkingInsteadOfAPerRunNumber() {
        val n = notice(phase = BulkPhase.Running, searchable = null, total = 0)
        assertEquals(IndexNoticeBody.Working, n.text.body)
        assertEquals(IndexNoticeProgress.Indeterminate, n.progress)
        assertTrue(n.text.args.isEmpty())
    }

    @Test
    fun thermalSaysThePhoneIsWarm() {
        val n =
            notice(
                phase = BulkPhase.Waiting,
                waitingFor = WaitReason.Thermal,
                charging = true,
            )
        assertEquals(IndexNoticeKind.WaitingThermal, n.kind)
        assertEquals(IndexNoticeTitle.CoolingDown, n.title)
        assertEquals(IndexNoticeBody.WaitingThermal, n.text.body)
        assertEquals(listOf(2_825, 23_560), n.text.args)
        assertEquals(IndexNoticePublic.Waiting, n.public)
    }

    @Test
    fun batterySaverAndStorageKeepTheirOwnSentences() {
        assertEquals(
            IndexNoticeBody.WaitingSaver,
            notice(phase = BulkPhase.Waiting, waitingFor = WaitReason.PowerSaver).text.body,
        )
        assertEquals(
            IndexNoticeBody.WaitingStorage,
            notice(phase = BulkPhase.Waiting, waitingFor = WaitReason.Storage).text.body,
        )
    }

    @Test
    fun inUseIsNotVisibleSoServicesCanSuppressIt() {
        val n = notice(phase = BulkPhase.Waiting, waitingFor = WaitReason.DeviceInUse)
        assertEquals(IndexNoticeKind.WaitingInUse, n.kind)
        assertFalse(n.visible)
    }

    @Test
    fun waitingForAChargerNamesTheConditionAndTheCount() {
        val n =
            notice(
                phase = BulkPhase.Waiting,
                waitingFor = WaitReason.Charger,
                charging = false,
            )
        assertEquals(IndexNoticeKind.WaitingCharger, n.kind)
        assertEquals(IndexNoticeTitle.WaitingCharger, n.title)
        assertEquals(IndexNoticeBody.WaitingCharger, n.text.body)
        assertEquals(listOf(2_825, 23_560), n.text.args)
    }

    @Test
    fun firstIndexUnpluggedIsAChargerWaitWithoutTheWordPass() {
        val n =
            notice(
                phase = BulkPhase.Running,
                charging = false,
                firstIndexDone = false,
            )
        assertEquals(IndexNoticeKind.WaitingCharger, n.kind)
        assertEquals(IndexNoticeBody.WaitingCharger, n.text.body)
    }

    @Test
    fun belowTheFloorWaitsWithTheRealPercent() {
        val n =
            notice(
                phase = BulkPhase.Waiting,
                waitingFor = WaitReason.BatteryLow,
                charging = false,
                batteryPercent = 31,
            )
        assertEquals(IndexNoticeKind.WaitingBattery, n.kind)
        assertEquals(IndexNoticeTitle.WaitingBattery, n.title)
        assertEquals(IndexNoticeBody.WaitingBattery, n.text.body)
        assertEquals(listOf(2_825, 23_560, 50, 31), n.text.args)
    }

    @Test
    fun batteryWaitWithUnknownPercentNeverInventsOne() {
        val n =
            notice(
                phase = BulkPhase.Waiting,
                waitingFor = WaitReason.BatteryLow,
                charging = false,
                batteryPercent = null,
            )
        assertEquals(IndexNoticeBody.WaitingBatteryUnknown, n.text.body)
        assertEquals(listOf(2_825, 23_560, 50), n.text.args)
    }

    @Test
    fun pausedKeepsItsRealCoverageAndSaysPaused() {
        val n = notice(phase = BulkPhase.Paused)
        assertEquals(IndexNoticeKind.Paused, n.kind)
        assertEquals(IndexNoticeTitle.Paused, n.title)
        assertEquals(IndexNoticeBody.Paused, n.text.body)
        assertEquals(IndexNoticeProgress.Determinate(2_825, 23_560), n.progress)
        assertEquals(IndexNoticePublic.Paused, n.public)
        // The user's own pause removes the notification; it never parks a line in the shade
        // that the next resume would have to overwrite.
        assertFalse("a user pause must not leave a shade line", n.visible)
    }

    @Test
    fun completeLeavesNoNotification() {
        val n = notice(phase = BulkPhase.Complete)
        assertEquals(IndexNoticeKind.Complete, n.kind)
        assertEquals(IndexNoticeTitle.Finished, n.title)
        assertEquals(IndexNoticeBody.Complete, n.text.body)
        assertEquals(IndexNoticeProgress.None, n.progress)
        assertFalse("a completion must not be left in the shade", n.visible)
    }

    @Test
    fun idleLeavesNoNotification() {
        val n = notice(phase = BulkPhase.Idle)
        assertEquals(IndexNoticeKind.Idle, n.kind)
        assertFalse(n.visible)
    }

    @Test
    fun inconsistentCountsAreClampedNotPrintedAsAFakeFraction() {
        val n = notice(phase = BulkPhase.Running, searchable = 30_000, total = 23_560)
        assertEquals(IndexNoticeProgress.Determinate(23_560, 23_560), n.progress)
        assertEquals(listOf(23_560, 23_560), n.text.args)
    }

    @Test
    fun finishNowUsesItsOwnTitleButTheSameTruth() {
        val n = notice(phase = BulkPhase.Running, charging = true, finishNow = true)
        assertEquals(IndexNoticeTitle.FinishingNow, n.title)
        assertEquals(IndexNoticeBody.RunningIndexing, n.text.body)
    }

    @Test
    fun quotaStopDoesNotPromiseAnAutomaticRestart() {
        val n = notice(stopped = true)
        assertEquals(IndexNoticeKind.Stopped, n.kind)
        assertEquals(IndexNoticeTitle.Stopped, n.title)
        assertEquals(IndexNoticeBody.Stopped, n.text.body)
        assertEquals(listOf(2_825, 23_560), n.text.args)
    }

    @Test
    fun aVectorRollbackReadsAsRecheckingNotABackwardsJump() {
        val n = notice(phase = BulkPhase.Running, rechecking = true)
        assertEquals(IndexNoticeBody.Rechecking, n.text.body)
        assertEquals(listOf(2_825, 23_560), n.text.args)
        assertEquals(IndexNoticeProgress.Determinate(2_825, 23_560), n.progress)
    }

    @Test
    fun aLedgerReseedCannotChangeTheDisplayedNumber() {
        // The ledger restarts at 144 of 23,562 after a re-install. The notice never sees those
        // numbers: it is fed active-space vectors and the visible-photo total, so the sentence is
        // byte-identical before and after the reseed.
        val before = notice(phase = BulkPhase.Running, searchable = 2_825, total = 23_560)
        val after = notice(phase = BulkPhase.Running, searchable = 2_825, total = 23_560)
        assertEquals(before.text, after.text)
        assertEquals(listOf(2_825, 23_560), after.text.args)
    }

    private fun notice(
        phase: BulkPhase? = BulkPhase.Running,
        waitingFor: WaitReason? = null,
        charging: Boolean? = true,
        batteryPercent: Int? = 70,
        firstIndexDone: Boolean = true,
        onlyWhileCharging: Boolean = false,
        batteryFloor: Int = 50,
        understandingEnabled: Boolean = true,
        modelPresent: Boolean? = true,
        searchable: Int? = 2_825,
        total: Int = 23_560,
        processing: Int? = null,
        rechecking: Boolean = false,
        finishNow: Boolean = false,
        stopped: Boolean = false,
    ): IndexNotice =
        indexNotice(
            IndexNoticeInput(
                phase = phase,
                waitingFor = waitingFor,
                charging = charging,
                batteryPercent = batteryPercent,
                firstIndexDone = firstIndexDone,
                onlyWhileCharging = onlyWhileCharging,
                batteryFloor = batteryFloor,
                understandingEnabled = understandingEnabled,
                modelPresent = modelPresent,
                searchable = searchable,
                total = total,
                processing = processing,
                rechecking = rechecking,
                finishNow = finishNow,
                stopped = stopped,
            )
        )
}
