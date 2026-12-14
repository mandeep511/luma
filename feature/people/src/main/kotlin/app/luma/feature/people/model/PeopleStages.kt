package app.luma.feature.people.model

import androidx.compose.runtime.Immutable
import app.luma.core.model.FaceLearning
import app.luma.core.model.IndexingPhase
import app.luma.core.model.WaitReason
import app.luma.feature.people.data.FaceIndexProgress

/**
 * Why the active stage is not moving. The source is the same `IndexingStatus` the notification and
 * Settings read: a wait reason is never invented here, and "paused" is the user's own pause, not a
 * power wait.
 */
@Immutable
sealed interface PeopleWait {
    /** The user paused the pass from People, Settings or the notification. */
    data object Paused : PeopleWait

    /** The runtime is waiting for the named device condition or permission. */
    data class Waiting(val reason: WaitReason) : PeopleWait
}

/**
 * What the People status line may say. The pipeline has two stages and they are not the same
 * number: detection finds faces in photos, learning gives a face an identity vector so it can be
 * grouped. Groups can therefore exist while learning continues (partial clustering); the copy for
 * [Learning] says so rather than implying the list is final.
 *
 * [wait] is only set while that stage has work left. It is the runtime's real phase/wait reason, so
 * a waiting or paused pass never looks like work in progress.
 */
@Immutable
sealed interface PeopleStage {
    /** Nothing to report: no photos, no consent, or the runtime has not answered yet. */
    data object Nothing : PeopleStage

    /**
     * Stored face vectors are being regrouped without legacy automatic assignments. [faces] is the
     * catalog's real learned-face count, the vectors available to regroup; zero means the catalog
     * has not reported one, and the copy then omits the number.
     */
    data class Regrouping(val faces: Int = 0) : PeopleStage

    /** Detection is still scanning photos. Counts are real, not estimates. */
    data class Scanning(
        val scanned: Int,
        val photos: Int,
        val found: Int,
        val learned: Int,
        val wait: PeopleWait? = null,
    ) : PeopleStage

    /** Detection is done; identity vectors are still being computed for [detected] faces. */
    data class Learning(
        val learned: Int,
        val detected: Int,
        val wait: PeopleWait? = null,
    ) : PeopleStage

    /** Learning cannot run because the face model is verifiably absent. Counts stay honest. */
    data class ModelMissing(val learned: Int, val detected: Int) : PeopleStage

    /** Both stages complete: a quiet confirmation instead of a progress bar. */
    data class UpToDate(val faces: Int) : PeopleStage
}

/**
 * Maps the two independent sources onto one stage. Detection uses the runtime's photo coverage;
 * learning uses the catalog's detected/learned face counts. Counts are never derived from each
 * other and never shown as estimates. The model flag is tri-state: null means the runtime has not
 * proven either way, so it is not treated as missing.
 *
 * A wait reason only applies while the reported stage is incomplete: once the face work is done,
 * another space waiting for a charger is not the People screen's business.
 */
fun peopleStage(progress: FaceIndexProgress, faces: FaceLearning): PeopleStage {
    if (faces.regrouping) return PeopleStage.Regrouping(faces.learned.coerceAtLeast(0))
    if (progress.total <= 0) return PeopleStage.Nothing
    // A paused pass outranks a wait: it is the reason nothing will move even if the charger
    // arrives. The runtime clears waitingFor when it pauses (see MlIndexing/IndexingStatus).
    val wait =
        when {
            progress.phase == IndexingPhase.Paused -> PeopleWait.Paused
            progress.phase == IndexingPhase.Waiting && progress.waitingFor != null ->
                PeopleWait.Waiting(progress.waitingFor)
            else -> null
        }
    val learningBacklog = faces.learned < faces.detected && !progress.settled()
    if (progress.done < progress.total && !(progress.pending == 0 && learningBacklog)) {
        return PeopleStage.Scanning(
            scanned = progress.done.coerceIn(0, progress.total),
            photos = progress.total,
            found = faces.detected,
            learned = faces.learned,
            wait = wait,
        )
    }
    if (faces.detected > 0 && faces.learned < faces.detected && !progress.settled()) {
        return if (progress.modelMissing == true) {
            PeopleStage.ModelMissing(faces.learned, faces.detected)
        } else {
            PeopleStage.Learning(faces.learned, faces.detected, wait)
        }
    }
    if (faces.detected <= 0) return PeopleStage.Nothing
    return PeopleStage.UpToDate(faces.detected)
}

/**
 * The runtime has no face work left. A face that ends without a vector (skipped by a quality gate)
 * must not keep the screen in "Learning faces" forever: the stage line reports work, and there is
 * none. [FaceLearning.complete] is the count side of the same fact.
 */
private fun FaceIndexProgress.settled(): Boolean =
    phase == IndexingPhase.Complete || phase == IndexingPhase.Idle

/** Fraction of the stage, 0..1. Only the active stage gets a determinate lead. */
fun PeopleStage.fraction(): Float =
    when (this) {
        is PeopleStage.Scanning ->
            if (photos <= 0) 1f else (scanned.toFloat() / photos).coerceIn(0f, 1f)
        is PeopleStage.Learning ->
            if (detected <= 0) 1f else (learned.toFloat() / detected).coerceIn(0f, 1f)
        else -> 1f
    }

/** True while the active stage still has work (so pausing it is meaningful). */
fun PeopleStage.inProgress(): Boolean = this is PeopleStage.Scanning || this is PeopleStage.Learning

/** The hold of the active stage, if any. */
fun PeopleStage.wait(): PeopleWait? =
    when (this) {
        is PeopleStage.Scanning -> wait
        is PeopleStage.Learning -> wait
        else -> null
    }
