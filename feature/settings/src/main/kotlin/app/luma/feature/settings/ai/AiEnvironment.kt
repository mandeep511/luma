package app.luma.feature.settings.ai

import androidx.compose.runtime.Immutable
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * What the app actually knows about one model file. Disk verification, a queued download and a
 * loaded session are separate facts; a downloaded pack is still cold until the runtime maps it.
 */
enum class ModelState {
    /** Verified on disk, not resident. It loads on first use. */
    Downloaded,
    /** Verified on disk and currently held by the runtime. */
    Loaded,
    /** Unique work exists and is waiting for constraints or a worker slot. */
    Queued,
    Downloading,
    /** A previous attempt is waiting for its backoff, then will run again. */
    Retrying,
    Failed,
    /** The artifact is not published/pinned, so it can never be downloaded. */
    Unavailable,
    NotDownloaded,
}

/** One model on this phone (AI & search > Fine-tuning > Models on this phone). */
@Immutable
data class ModelRow(
    val id: String,
    val name: String,
    /** What it does, in plain words ("Understands what a photo shows"). */
    val role: String,
    val sizeBytes: Long,
    val state: ModelState,
    /** 0..1 while [state] is [ModelState.Downloading]. */
    val progress: Float = 0f,
    /** Honest, specific state text (failure reason, waiting condition), else null. */
    val detail: String? = null,
)

@Immutable data class PersonOption(val id: String, val name: String)

/** Result of "Finish now"; the foreground service starting is not inference completion. */
sealed interface FinishNowResult {
    data object Started : FinishNowResult

    data object NeedsCharger : FinishNowResult

    data object ConsentOff : FinishNowResult

    data class Failed(val reason: String?) : FinishNowResult
}

/** Result of deleting face data; [Deleted] is only returned after the repository succeeded. */
sealed interface DeleteFaceDataResult {
    data object Deleted : DeleteFaceDataResult

    data class Failed(val reason: String?) : DeleteFaceDataResult
}

/** Result of asking the download owner to fetch missing search models. */
sealed interface ModelDownloadResult {
    data object Started : ModelDownloadResult

    data object AlreadyComplete : ModelDownloadResult

    data object ConsentOff : ModelDownloadResult

    data class Failed(val reason: String?) : ModelDownloadResult
}

/** Hidden people need a real People route; until one is wired, explain that instead of faking it. */
sealed interface HiddenPeopleResult {
    data object Opened : HiddenPeopleResult

    data class Unavailable(val reason: String) : HiddenPeopleResult
}

/** One honest view of the unique model-download work, without WorkManager types in the feature. */
enum class SearchWorkPhase {
    /** No work record exists. */
    Missing,
    /** Enqueued and waiting for constraints or a worker slot. */
    Enqueued,
    /** Running now. */
    Running,
    /** Enqueued with a run attempt already counted: waiting for backoff. */
    Retrying,
    Blocked,
    Succeeded,
    Failed,
    Cancelled,
}

@Immutable
data class SearchWorkState(
    val phase: SearchWorkPhase = SearchWorkPhase.Missing,
    val attempt: Int = 0,
    val doneBytes: Long = 0,
    val totalBytes: Long = 0,
    /** Storage failure text from the worker output, when it reported bytes. */
    val failure: String? = null,
    /** The pending work is constrained to unmetered networks. */
    val unmetered: Boolean = false,
)

/** Verified disk evidence for the search pack; a complete `.part` is never verified. */
@Immutable
data class SearchModelDisk(
    val verified: Boolean = false,
    val downloadedBytes: Long = 0,
    val totalBytes: Long = 0,
)

/**
 * Builds the two models-on-this-phone rows from real evidence:
 * - EmbeddingGemma comes from the pinned search pack on disk plus the unique download work.
 * - YOLO26 is unpinned and unhosted in the catalog, so it is always [ModelState.Unavailable].
 *
 * A verified file is [ModelState.Downloaded] (cold) unless the runtime has it resident, in which
 * case it is [ModelState.Loaded]. Cancellation is never reported as a finished download.
 */
fun searchModelRows(
    semanticBytes: Long,
    objectDetectorBytes: Long,
    disk: SearchModelDisk,
    work: SearchWorkState,
    resident: Boolean,
): ImmutableList<ModelRow> {
    val semantic =
        ModelRow(
            id = "search.semantic",
            name = "Photo understanding",
            role = "Finds photos by what they show",
            sizeBytes = semanticBytes,
            state =
                when {
                    disk.verified ->
                        if (resident) ModelState.Loaded else ModelState.Downloaded
                    work.phase == SearchWorkPhase.Running -> ModelState.Downloading
                    work.phase == SearchWorkPhase.Retrying -> ModelState.Retrying
                    work.phase == SearchWorkPhase.Enqueued -> ModelState.Queued
                    work.phase == SearchWorkPhase.Blocked -> ModelState.Queued
                    work.phase == SearchWorkPhase.Failed -> ModelState.Failed
                    work.phase == SearchWorkPhase.Cancelled -> ModelState.NotDownloaded
                    work.phase == SearchWorkPhase.Succeeded -> ModelState.Failed
                    else -> ModelState.NotDownloaded
                },
            progress =
                if (work.phase == SearchWorkPhase.Running && work.totalBytes > 0)
                    (work.doneBytes.toFloat() / work.totalBytes).coerceIn(0f, 1f)
                else 0f,
            detail =
                when {
                    disk.verified ->
                        if (resident) "In memory. Available right now."
                        else "On this phone. Loads when search first needs it."
                    work.phase == SearchWorkPhase.Retrying -> "Trying again"
                    work.phase == SearchWorkPhase.Blocked ->
                        if (work.unmetered) "Waiting for Wi-Fi" else "Waiting to start"
                    work.phase == SearchWorkPhase.Enqueued -> "Waiting to start"
                    work.phase == SearchWorkPhase.Failed ->
                        work.failure ?: "The download did not finish."
                    work.phase == SearchWorkPhase.Cancelled -> "Download cancelled"
                    work.phase == SearchWorkPhase.Succeeded ->
                        "The downloaded file did not verify. Try again."
                    else -> null
                },
        )
    val objects =
        ModelRow(
            id = "search.objects",
            name = "Objects",
            role = "Finds things you touch in the viewer",
            sizeBytes = objectDetectorBytes,
            state = ModelState.Unavailable,
            detail = "Not published for download yet",
        )
    return listOf(semantic, objects).toImmutableList()
}

/** What the AI pages ask of the app. Every call is main-safe. */
interface AiEnvironment {
    /** Models on the phone, in display order. Changes only on coarse steps. */
    val models: StateFlow<ImmutableList<ModelRow>>

    /** Named people for "This is me" (excludes hidden people). Empty is an honest state. */
    val people: StateFlow<ImmutableList<PersonOption>>

    /** "Finish now while charging": starts the foreground index, or explains why it cannot. */
    suspend fun finishNow(): FinishNowResult

    /** Deletes face groups, names and embeddings; photos stay. */
    suspend fun deleteFaceData(): DeleteFaceDataResult

    /** Opens the hidden-people list (managed in People). */
    fun openHiddenPeople(): HiddenPeopleResult

    /** Asks the download owner for missing search models (Wi-Fi rule applies). */
    suspend fun downloadMissingModels(): ModelDownloadResult
}

class FakeAiEnvironment(
    models: List<ModelRow> =
        listOf(
            ModelRow(
                "search.semantic",
                "Photo understanding",
                "Finds photos by what they show",
                387_710_976,
                ModelState.Downloaded,
                detail = "On this phone. Loads when search first needs it.",
            ),
            ModelRow(
                "search.objects",
                "Objects",
                "Finds things you touch in the viewer",
                5_500_000,
                ModelState.Unavailable,
                detail = "Not published for download yet",
            ),
        ),
    people: List<PersonOption> = emptyList(),
) : AiEnvironment {
    override val models = MutableStateFlow(models.toImmutableList())
    override val people = MutableStateFlow(people.toImmutableList())
    var finished = 0
    var facesDeleted = false
    var downloads = 0
    var hiddenOpened = 0

    override suspend fun finishNow(): FinishNowResult {
        finished++
        return FinishNowResult.Started
    }

    override suspend fun deleteFaceData(): DeleteFaceDataResult {
        facesDeleted = true
        return DeleteFaceDataResult.Deleted
    }

    override fun openHiddenPeople(): HiddenPeopleResult {
        hiddenOpened++
        return HiddenPeopleResult.Opened
    }

    override suspend fun downloadMissingModels(): ModelDownloadResult {
        downloads++
        return ModelDownloadResult.Started
    }
}
