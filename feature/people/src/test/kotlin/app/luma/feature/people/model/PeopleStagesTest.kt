package app.luma.feature.people.model

import app.luma.core.model.FaceLearning
import app.luma.core.model.IndexingPhase
import app.luma.core.model.WaitReason
import app.luma.feature.people.data.FaceIndexProgress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The two-stage status mapping: detection first, learning second, never conflated. */
class PeopleStagesTest {
    @Test
    fun drainedDetectorWithCoverageGapShowsRemainingFaceWork() {
        val progress = FaceIndexProgress(98, 100, IndexingPhase.Running, pending = 0)
        val faces = FaceLearning(detected = 150, learned = 70)
        assertEquals(PeopleStage.Learning(70, 150), peopleStage(progress, faces))
        assertTrue(peopleStage(progress.copy(pending = 1), faces) is PeopleStage.Scanning)
    }

    private val scanning =
        FaceIndexProgress(done = 10_708, total = 23_057, phase = IndexingPhase.Running)

    @Test
    fun incompleteDetectionIsScanningEvenWhenFacesAreAlreadyGrouped() {
        val stage = peopleStage(scanning, FaceLearning(detected = 8_957, learned = 8_957))
        assertEquals(PeopleStage.Scanning(10_708, 23_057, 8_957, 8_957), stage)
        assertEquals(10_708f / 23_057f, stage.fraction(), 0.0001f)
    }

    @Test
    fun detectionDoneWithUnlearnedFacesIsLearning() {
        val progress = FaceIndexProgress(23_057, 23_057, phase = IndexingPhase.Running)
        val stage = peopleStage(progress, FaceLearning(detected = 8_957, learned = 5_703))
        assertEquals(PeopleStage.Learning(5_703, 8_957), stage)
        assertEquals(5_703f / 8_957f, stage.fraction(), 0.0001f)
    }

    @Test
    fun bothStagesDoneIsAQuietUpToDate() {
        val progress = FaceIndexProgress(23_057, 23_057, phase = IndexingPhase.Complete)
        val stage = peopleStage(progress, FaceLearning(detected = 8_957, learned = 8_957))
        assertEquals(PeopleStage.UpToDate(8_957), stage)
        assertFalse(stage.inProgress())
    }

    @Test
    fun noPhotosOrNoAnswerIsNothing() {
        assertEquals(
            PeopleStage.Nothing,
            peopleStage(FaceIndexProgress.Complete, FaceLearning(0, 0)),
        )
        assertEquals(
            PeopleStage.Nothing,
            peopleStage(
                FaceIndexProgress(0, 0, phase = IndexingPhase.Idle),
                FaceLearning(400, 100),
            ),
        )
    }

    @Test
    fun aVerifiedMissingModelIsReportedWithoutPretendingItIsLearning() {
        val progress =
            FaceIndexProgress(
                23_057,
                23_057,
                phase = IndexingPhase.Running,
                modelMissing = true,
            )
        val stage = peopleStage(progress, FaceLearning(detected = 8_957, learned = 1_200))
        assertEquals(PeopleStage.ModelMissing(1_200, 8_957), stage)
        assertFalse(stage.inProgress())
    }

    @Test
    fun unknownModelPresenceIsNotTreatedAsMissing() {
        val progress =
            FaceIndexProgress(23_057, 23_057, phase = IndexingPhase.Running, modelMissing = null)
        assertEquals(
            PeopleStage.Learning(400, 8_957),
            peopleStage(progress, FaceLearning(8_957, 400)),
        )
    }

    @Test
    fun detectionCompleteAndNoFacesFoundIsNothingNotUpToDate() {
        val progress = FaceIndexProgress(100, 100, phase = IndexingPhase.Complete)
        assertEquals(PeopleStage.Nothing, peopleStage(progress, FaceLearning(0, 0)))
    }

    @Test
    fun aChargerWaitHoldsDetectionWithItsRealCounts() {
        val progress =
            FaceIndexProgress(
                10_708,
                23_057,
                phase = IndexingPhase.Waiting,
                waitingFor = WaitReason.Charger,
            )
        val stage = peopleStage(progress, FaceLearning(detected = 8_957, learned = 5_703))
        assertEquals(
            PeopleStage.Scanning(
                10_708,
                23_057,
                8_957,
                5_703,
                PeopleWait.Waiting(WaitReason.Charger),
            ),
            stage,
        )
        // A wait never invents progress: the ring keeps the real, frozen fraction.
        assertEquals(10_708f / 23_057f, stage.fraction(), 0.0001f)
        assertTrue(stage.inProgress())
    }

    @Test
    fun aThermalWaitHoldsLearningRatherThanDetection() {
        val progress =
            FaceIndexProgress(
                23_057,
                23_057,
                phase = IndexingPhase.Waiting,
                waitingFor = WaitReason.Thermal,
            )
        val stage = peopleStage(progress, FaceLearning(detected = 8_957, learned = 5_703))
        assertEquals(
            PeopleStage.Learning(5_703, 8_957, PeopleWait.Waiting(WaitReason.Thermal)),
            stage,
        )
    }

    @Test
    fun aUserPauseOutranksTheWaitAndIsItsOwnState() {
        val progress =
            FaceIndexProgress(
                23_057,
                23_057,
                phase = IndexingPhase.Paused,
                waitingFor = null,
            )
        val stage = peopleStage(progress, FaceLearning(detected = 8_957, learned = 5_703))
        assertEquals(PeopleStage.Learning(5_703, 8_957, PeopleWait.Paused), stage)
        assertEquals(PeopleWait.Paused, stage.wait())
    }

    @Test
    fun resumingClearsThePause() {
        val paused = FaceIndexProgress(23_057, 23_057, phase = IndexingPhase.Paused)
        val resumed = FaceIndexProgress(23_057, 23_057, phase = IndexingPhase.Running)
        val faces = FaceLearning(detected = 8_957, learned = 5_703)

        assertEquals(
            PeopleWait.Paused,
            peopleStage(paused, faces).wait(),
        )
        assertNull(peopleStage(resumed, faces).wait())
    }

    @Test
    fun aWaitingPhaseWithoutAReasonKeepsTheNormalLine() {
        val progress =
            FaceIndexProgress(23_057, 23_057, phase = IndexingPhase.Waiting, waitingFor = null)
        val stage = peopleStage(progress, FaceLearning(detected = 8_957, learned = 5_703))
        assertEquals(PeopleStage.Learning(5_703, 8_957), stage)
        assertNull(stage.wait())
    }

    @Test
    fun aFinishedFaceStageIgnoresAnotherSpacesWait() {
        // The runtime can wait for a charger for another space while People is complete. People
        // must not claim its own work is waiting.
        val progress =
            FaceIndexProgress(
                23_057,
                23_057,
                phase = IndexingPhase.Waiting,
                waitingFor = WaitReason.Charger,
            )
        val stage = peopleStage(progress, FaceLearning(detected = 8_957, learned = 8_957))
        assertEquals(PeopleStage.UpToDate(8_957), stage)
        assertNull(stage.wait())
    }

    @Test
    fun regroupingOutranksTheOtherStagesAndCarriesTheLearnedCount() {
        // Detection is still incomplete, yet a rebuild is the surface's real state.
        val stage = peopleStage(scanning, FaceLearning(8_957, 5_703, regrouping = true))
        assertEquals(PeopleStage.Regrouping(5_703), stage)
    }

    @Test
    fun aFaceWithoutAVectorDoesNotHoldTheScreenInLearningForever() {
        // A face skipped by a quality gate has no vector, but the runtime has no work left. The
        // status reports work, so it must not claim there is some.
        val progress = FaceIndexProgress(23_057, 23_057, phase = IndexingPhase.Complete)
        val stage = peopleStage(progress, FaceLearning(detected = 8_957, learned = 8_957 - 12))
        assertEquals(PeopleStage.UpToDate(8_957), stage)
    }
}
