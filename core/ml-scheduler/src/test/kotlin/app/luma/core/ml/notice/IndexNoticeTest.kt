package app.luma.core.ml.notice

import app.luma.core.ml.api.BulkPhase
import app.luma.core.model.WaitReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The notification's state table. Every case is a fact the worker can actually be in; the copy keys
 * are asserted so a future string edit cannot quietly bring back "continues while charging".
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
        val n = notice(phase = null, charging = null, done = 0, total = 0)
        assertEquals(IndexNoticeKind.Preparing, n.kind)
        assertEquals(IndexNoticeTitle.Preparing, n.title)
        assertEquals(IndexNoticeProgress.Indeterminate, n.progress)
    }

    @Test
    fun staleCoverageWhileDisconnectedIsNotShownAsLiveProgress() {
        val n = notice(phase = null, charging = null, done = 40, total = 100)
        assertEquals(IndexNoticeKind.Preparing, n.kind)
        assertEquals(IndexNoticeProgress.Indeterminate, n.progress)
    }

    @Test
    fun firstPassOnChargerRunsAndSaysItIsChargingOnly() {
        val n = notice(phase = BulkPhase.Running, charging = true, firstIndexDone = false)
        assertEquals(IndexNoticeKind.RunningFirstPass, n.kind)
        assertEquals(IndexNoticeBody.RunningFirstPass, n.text.body)
        assertEquals(listOf(40, 100), n.text.args)
        assertEquals(IndexNoticeProgress.Determinate(40, 100), n.progress)
    }

    @Test
    fun firstPassUnpluggedWaitsForACharger() {
        val n =
            notice(
                phase = BulkPhase.Waiting,
                waitingFor = WaitReason.Charger,
                charging = false,
                firstIndexDone = false,
            )
        assertEquals(IndexNoticeKind.WaitingFirstPassCharger, n.kind)
        assertEquals(IndexNoticeTitle.WaitingCharger, n.title)
        assertEquals(IndexNoticeBody.WaitingFirstPassCharger, n.text.body)
        assertEquals(listOf(40, 100), n.text.args)
    }

    @Test
    fun chargingOnlyPluggedInSaysOnlyWhileCharging() {
        val n =
            notice(
                phase = BulkPhase.Running,
                charging = true,
                firstIndexDone = true,
                onlyWhileCharging = true,
            )
        assertEquals(IndexNoticeKind.RunningChargingOnly, n.kind)
        assertEquals(IndexNoticeBody.RunningChargingOnly, n.text.body)
    }

    @Test
    fun chargingOnlyUnpluggedWaitsForACharger() {
        val n =
            notice(
                phase = BulkPhase.Waiting,
                waitingFor = WaitReason.Charger,
                charging = false,
                firstIndexDone = true,
                onlyWhileCharging = true,
            )
        assertEquals(IndexNoticeKind.WaitingChargerOnly, n.kind)
        assertEquals(IndexNoticeBody.WaitingChargerOnly, n.text.body)
    }

    @Test
    fun anytimeChargingNamesTheBatteryFloorItWillUseAfterUnplugging() {
        val n = notice(phase = BulkPhase.Running, charging = true, batteryFloor = 60)
        assertEquals(IndexNoticeKind.RunningCharging, n.kind)
        assertEquals(IndexNoticeBody.RunningCharging, n.text.body)
        assertEquals(listOf(40, 100, 60), n.text.args)
    }

    @Test
    fun anytimeOnBatteryAboveTheFloorRuns() {
        val n = notice(phase = BulkPhase.Running, charging = false, batteryPercent = 72)
        assertEquals(IndexNoticeKind.RunningOnBattery, n.kind)
        assertEquals(IndexNoticeBody.RunningOnBattery, n.text.body)
        assertEquals(listOf(40, 100, 50), n.text.args)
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
        assertEquals(listOf(40, 100, 50, 31), n.text.args)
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
        assertEquals(listOf(40, 100, 50), n.text.args)
    }

    @Test
    fun thermalSaverStorageAndInUseEachSayTheirOwnReason() {
        assertEquals(
            IndexNoticeKind.WaitingThermal,
            notice(phase = BulkPhase.Waiting, waitingFor = WaitReason.Thermal).kind,
        )
        assertEquals(
            IndexNoticeKind.WaitingPowerSaver,
            notice(phase = BulkPhase.Waiting, waitingFor = WaitReason.PowerSaver).kind,
        )
        assertEquals(
            IndexNoticeKind.WaitingStorage,
            notice(phase = BulkPhase.Waiting, waitingFor = WaitReason.Storage).kind,
        )
        assertEquals(
            IndexNoticeKind.WaitingDeviceInUse,
            notice(phase = BulkPhase.Waiting, waitingFor = WaitReason.DeviceInUse).kind,
        )
    }

    @Test
    fun pausedKeepsItsRealCoverageAndSaysPaused() {
        val n = notice(phase = BulkPhase.Paused)
        assertEquals(IndexNoticeKind.Paused, n.kind)
        assertEquals(IndexNoticeTitle.Paused, n.title)
        assertEquals(IndexNoticeBody.Paused, n.text.body)
        assertEquals(IndexNoticeProgress.Determinate(40, 100), n.progress)
        assertEquals(IndexNoticePublic.Paused, n.public)
    }

    @Test
    fun completeOnlyWhenTheLedgerProvesIt() {
        val n = notice(phase = BulkPhase.Complete, done = 100)
        assertEquals(IndexNoticeKind.Complete, n.kind)
        assertEquals(IndexNoticeTitle.Complete, n.title)
        assertEquals(IndexNoticeBody.Complete, n.text.body)
        assertEquals(listOf(100), n.text.args)
        assertEquals(IndexNoticeProgress.Determinate(100, 100), n.progress)
        assertEquals(IndexNoticePublic.Finished, n.public)
    }

    @Test
    fun completePhaseWithLaggingsCoverageIsNotCalledComplete() {
        val n = notice(phase = BulkPhase.Complete, done = 80)
        assertNotEquals(IndexNoticeKind.Complete, n.kind)
        assertNotEquals(IndexNoticeTitle.Complete, n.title)
        assertEquals(IndexNoticeKind.Resolved, n.kind)
        assertEquals(IndexNoticeBody.Resolved, n.text.body)
        assertEquals(listOf(80, 100), n.text.args)
        assertEquals(IndexNoticeProgress.Determinate(80, 100), n.progress)
    }

    @Test
    fun idleIsUpToDateWithNoBar() {
        val n = notice(phase = BulkPhase.Idle, done = 0, total = 0)
        assertEquals(IndexNoticeKind.Idle, n.kind)
        assertEquals(IndexNoticeTitle.UpToDate, n.title)
        assertEquals(IndexNoticeProgress.None, n.progress)
    }

    @Test
    fun unknownTotalStaysIndeterminateAndOmitsCounts() {
        val n = notice(phase = BulkPhase.Running, done = 0, total = 0)
        assertEquals(IndexNoticeBody.Working, n.text.body)
        assertEquals(IndexNoticeProgress.Indeterminate, n.progress)
        assertTrue(n.text.args.isEmpty())
    }

    @Test
    fun waitingWithoutACoverageTotalStillNamesTheReason() {
        val n =
            notice(
                phase = BulkPhase.Waiting,
                waitingFor = WaitReason.Charger,
                charging = false,
                done = 0,
                total = 0,
                firstIndexDone = false,
            )
        assertEquals(IndexNoticeTitle.WaitingCharger, n.title)
        assertEquals(IndexNoticeBody.WaitingFirstPassChargerNoCount, n.text.body)
        assertEquals(IndexNoticeProgress.Indeterminate, n.progress)
    }

    @Test
    fun inconsistentCountsAreClampedNotPrintedAsAFakeFraction() {
        val n = notice(phase = BulkPhase.Running, done = 140, total = 100)
        assertEquals(IndexNoticeProgress.Determinate(100, 100), n.progress)
        assertEquals(listOf(100, 100, 50), n.text.args)
    }

    @Test
    fun finishNowUsesItsOwnTitleButTheSameTruth() {
        val n =
            notice(
                phase = BulkPhase.Running,
                charging = true,
                firstIndexDone = false,
                finishNow = true,
            )
        assertEquals(IndexNoticeTitle.FinishingNow, n.title)
        assertEquals(IndexNoticeBody.RunningFirstPass, n.text.body)
    }

    @Test
    fun quotaStopDoesNotPromiseAnAutomaticRestart() {
        val n = notice(stopped = true)
        assertEquals(IndexNoticeKind.Stopped, n.kind)
        assertEquals(IndexNoticeTitle.Stopped, n.title)
        assertEquals(IndexNoticeBody.Stopped, n.text.body)
    }

    @Test
    fun unknownChargerStateNeverClaimsAChargingRun() {
        val n =
            notice(
                phase = BulkPhase.Running,
                charging = null,
                firstIndexDone = true,
                onlyWhileCharging = false,
            )
        assertEquals(IndexNoticeKind.RunningUnknown, n.kind)
        assertEquals(IndexNoticeBody.RunningUnknown, n.text.body)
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
        done: Int = 40,
        total: Int = 100,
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
                done = done,
                total = total,
                finishNow = finishNow,
                stopped = stopped,
            )
        )
}
