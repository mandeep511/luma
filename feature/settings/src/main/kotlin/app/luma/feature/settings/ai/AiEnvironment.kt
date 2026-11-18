package app.luma.feature.settings.ai

import androidx.compose.runtime.Immutable
import app.luma.feature.settings.SettingsCopy
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * What the app actually knows about one model pack. Disk verification, a queued download and a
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
    /** Local re-hash/verification is running; nothing is downloaded again. */
    Verifying,
    /** A previous attempt is waiting for its backoff, then will run again. */
    Retrying,
    /**
     * The pack is wanted and unverified, and the measured free space is under what its download
     * insists on. A condition with a way out, not a failure: the work stays armed and re-measures.
     */
    WaitingSpace,
    /** A different pinned revision is on this phone and the new one is not verified yet. */
    UpdateAvailable,
    Failed,
    /** The artifact is not published/pinned, so it can never be downloaded. */
    Unavailable,
    NotDownloaded,
}

/** One action a row can actually perform right now. */
enum class ModelAction {
    Download,
    Retry,
    Update,
    Verify,
    Reinstall,
    Cancel,
    Remove,
}

/** Honest outcome of a model action; dispatch is never reported as completion. */
sealed interface ModelActionResult {
    data object Started : ModelActionResult

    data object Cancelled : ModelActionResult

    /** Returned only after the pack files are gone from this phone. */
    data object Removed : ModelActionResult

    data object AlreadyComplete : ModelActionResult

    /** Search downloads follow photo-understanding consent. */
    data object ConsentOff : ModelActionResult

    /** No pinned artifact exists in the catalog, so there is nothing to fetch. */
    data object Unavailable : ModelActionResult

    /** Re-hash result. [valid] false means at least one file is corrupt or missing. */
    data class Verified(val valid: Boolean) : ModelActionResult

    data class Failed(val reason: String? = null) : ModelActionResult
}

/**
 * One pack as the catalog describes it. The feature never reads `ModelCatalog`; `:app` maps the
 * packed artifacts to this small, stable shape.
 */
@Immutable
data class ModelPackSpec(
    val id: String,
    val name: String,
    /** What it does, in plain words ("Finds photos by what they show"). */
    val role: String,
    val license: String,
    /** Bytes that can actually be downloaded (unpublished artifacts excluded). */
    val totalBytes: Long,
    /** False only when the catalog has no pinned file for this pack. */
    val published: Boolean,
    /** Honest note derived from unpinned catalog files, never a literal "not published" row. */
    val unavailableNote: String? = null,
)

/** Verified disk evidence for one pack; a complete `.part` is never verified. */
@Immutable
data class PackDisk(
    val verified: Boolean = false,
    /** Verified bytes plus the resumable `.part` bytes, never a queued download. */
    val downloadedBytes: Long = 0,
    val totalBytes: Long = 0,
    /** A different pinned revision has an `.ok` marker on this phone. */
    val updatePending: Boolean = false,
    /** Files that exist but do not verify, so "Reinstall" has something to explain. */
    val unverifiedFiles: List<String> = emptyList(),
    /** Pinned files whose `.ok` marker currently matches; cheap, never hashed here. */
    val verifiedFiles: List<String> = emptyList(),
)

/** One model pack on this phone (AI & search > Fine-tuning > Models on this phone). */
@Immutable
data class ModelRow(
    val id: String,
    val name: String,
    val role: String,
    val license: String,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val state: ModelState,
    /** 0..1 while [state] is [ModelState.Downloading]. */
    val progress: Float = 0f,
    /** Honest, specific state text (failure reason, waiting condition), else null. */
    val detail: String? = null,
    /** Actions the row can perform; derived once from the observed state, never in draw. */
    val actions: Set<ModelAction> = modelActions(state),
)

/** Which actions are truthful for [state]. Pure, so the UI and tests share one rule. */
fun modelActions(state: ModelState): Set<ModelAction> =
    when (state) {
        ModelState.NotDownloaded -> setOf(ModelAction.Download)
        ModelState.Queued,
        ModelState.Downloading,
        ModelState.Retrying,
        ModelState.WaitingSpace -> setOf(ModelAction.Cancel)
        ModelState.Verifying -> emptySet()
        ModelState.Downloaded,
        ModelState.Loaded -> setOf(ModelAction.Verify, ModelAction.Reinstall, ModelAction.Remove)
        ModelState.UpdateAvailable -> setOf(ModelAction.Update, ModelAction.Remove)
        ModelState.Failed -> setOf(ModelAction.Retry, ModelAction.Verify, ModelAction.Reinstall)
        ModelState.Unavailable -> emptySet()
    }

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

/**
 * Hidden people need a real People route; until one is wired, explain that instead of faking it.
 */
sealed interface HiddenPeopleResult {
    data object Opened : HiddenPeopleResult

    data class Unavailable(val reason: String) : HiddenPeopleResult
}

/** One honest view of a pack's unique model-download work, without WorkManager types here. */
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

/**
 * Maps catalog facts, disk evidence, unique work and runtime residency to one row. A verified file
 * is [ModelState.Downloaded] (cold) unless the runtime has it resident. A queued download is never
 * "downloaded", and cancellation is never reported as a finished download.
 *
 * [freeBytes]/[spaceNeededBytes] come from the app monitor's own measurement on the I/O lane (never
 * invented here): when the pack is wanted, unverified and the volume is under its requirement, the
 * row says the condition with live numbers instead of "Trying again" — that state is
 * [ModelState.WaitingSpace], not a failure, and it heals on its own.
 */
fun modelPackRow(
    spec: ModelPackSpec,
    disk: PackDisk,
    work: SearchWorkState,
    resident: Boolean,
    verifying: Boolean = false,
    /** Live free bytes on the models volume, or null when not measured yet. */
    freeBytes: Long? = null,
    /** What the download insists on (remaining bytes plus stated headroom). */
    spaceNeededBytes: Long = 0L,
): ModelRow {
    val total = if (spec.totalBytes > 0) spec.totalBytes else disk.totalBytes
    val workDone =
        if (work.phase == SearchWorkPhase.Running && work.totalBytes > 0) work.doneBytes else 0L
    val downloaded = maxOf(disk.downloadedBytes, workDone).coerceIn(0L, total)
    val progress =
        when {
            work.phase == SearchWorkPhase.Running && work.totalBytes > 0 ->
                (work.doneBytes.toFloat() / work.totalBytes).coerceIn(0f, 1f)
            total > 0 -> (downloaded.toFloat() / total).coerceIn(0f, 1f)
            else -> 0f
        }
    // The measured condition. Null free bytes means "not measured": the row falls back to the
    // work record's own words rather than guessing a number it cannot defend.
    val spaceShort = freeBytes != null && freeBytes < spaceNeededBytes

    fun row(state: ModelState, detail: String?, progress: Float): ModelRow =
        ModelRow(
            id = spec.id,
            name = spec.name,
            role = spec.role,
            license = spec.license,
            downloadedBytes = downloaded,
            totalBytes = total,
            state = state,
            progress = progress,
            detail = detailWithNote(detail, spec.unavailableNote),
        )

    fun row(state: ModelState, detail: String?): ModelRow = row(state, detail, 0f)

    fun row(state: ModelState): ModelRow = row(state, null, 0f)

    /** "Needs ~240 MB free · 3.2 GB available" — both numbers measured, neither invented. */
    fun waitingForSpace(): ModelRow =
        row(
            ModelState.WaitingSpace,
            freeBytes?.let {
                "Needs ~${SettingsCopy.bytes(spaceNeededBytes)} free · " +
                    "${SettingsCopy.bytes(it)} available. It starts on its own once there's room."
            } ?: "Waiting for space on this phone.",
        )

    if (!spec.published) {
        return ModelRow(
            id = spec.id,
            name = spec.name,
            role = spec.role,
            license = spec.license,
            downloadedBytes = downloaded,
            totalBytes = total,
            state = ModelState.Unavailable,
            detail = spec.unavailableNote ?: "No published file yet.",
        )
    }
    if (verifying) {
        return row(
            ModelState.Verifying,
            "Checking the files on this phone. Nothing is downloaded again.",
        )
    }
    if (disk.verified) {
        return if (resident) row(ModelState.Loaded, "In memory. Available right now.")
        else row(ModelState.Downloaded, "On this phone. Loads when it's first needed.")
    }
    return when (work.phase) {
        SearchWorkPhase.Running ->
            row(
                ModelState.Downloading,
                if (work.unmetered) "Downloading on Wi-Fi." else "Downloading.",
                progress,
            )
        SearchWorkPhase.Enqueued ->
            if (spaceShort) waitingForSpace() else row(ModelState.Queued, "Waiting to start.")
        SearchWorkPhase.Retrying ->
            if (spaceShort) waitingForSpace() else row(ModelState.Retrying, "Trying again.")
        SearchWorkPhase.Blocked ->
            if (spaceShort) waitingForSpace()
            else
                row(
                    ModelState.Queued,
                    if (work.unmetered) "Waiting for Wi-Fi." else "Waiting to start.",
                )
        SearchWorkPhase.Failed ->
            // A terminal record that failed only for space (the pre-fix builds wrote one) is the
            // same live condition once the monitor measures it; anything else keeps its reason.
            if (spaceShort && work.failure != null) waitingForSpace()
            else
                row(
                    ModelState.Failed,
                    work.failure
                        ?: if (disk.updatePending)
                            "The update didn't finish. The version on this phone still works."
                        else "The download did not finish.",
                )
        SearchWorkPhase.Cancelled ->
            if (disk.updatePending)
                row(
                    ModelState.UpdateAvailable,
                    "Update cancelled. The version on this phone still works.",
                )
            else if (spaceShort) waitingForSpace()
            else row(ModelState.NotDownloaded, "Download cancelled.")
        SearchWorkPhase.Succeeded ->
            if (disk.updatePending)
                row(
                    ModelState.UpdateAvailable,
                    "The new version didn't verify. The version on this phone still works.",
                )
            else row(ModelState.Failed, "The download finished but didn't verify. Try again.")
        SearchWorkPhase.Missing ->
            when {
                disk.updatePending ->
                    row(
                        ModelState.UpdateAvailable,
                        "A newer version is ready. The current one keeps working until the new " +
                            "one verifies.",
                    )
                disk.unverifiedFiles.isNotEmpty() ->
                    row(
                        ModelState.Failed,
                        "A downloaded file didn't verify. Reinstall it.",
                    )
                else ->
                    row(
                        ModelState.NotDownloaded,
                        if (downloaded > 0) "Partly downloaded. It resumes on Wi-Fi." else null,
                    )
            }
    }
}

private fun detailWithNote(detail: String?, note: String?): String? =
    when {
        note == null -> detail
        detail == null -> note
        else -> "$detail $note"
    }

/** What the AI pages ask of the app. Every call is main-safe. */
interface AiEnvironment {
    /**
     * Every catalog pack, in display order, or null until the disk probe has answered. A null list
     * means "not measured yet"; the UI must not draw zeros for it.
     */
    val models: StateFlow<ImmutableList<ModelRow>?>

    /** Named people for "This is me" (excludes hidden people). Empty is an honest state. */
    val people: StateFlow<ImmutableList<PersonOption>>

    /** The person marked "This is me", by id, or null. The same source People shows. */
    val me: StateFlow<PersonOption?>

    /** Marks [id] as "me" (null clears it) in the People directory. */
    suspend fun setMe(id: String?): Boolean

    /** "Finish now while charging": starts the foreground index, or explains why it cannot. */
    suspend fun finishNow(): FinishNowResult

    /** Deletes face groups, names and embeddings; photos stay. */
    suspend fun deleteFaceData(): DeleteFaceDataResult

    /** Opens the hidden-people list (managed in People). */
    fun openHiddenPeople(): HiddenPeopleResult

    /** One real download/remove/verify/update action for [id]. */
    suspend fun modelAction(id: String, action: ModelAction): ModelActionResult
}

class FakeAiEnvironment(
    models: List<ModelRow> = defaultModelRows(),
    people: List<PersonOption> = emptyList(),
) : AiEnvironment {
    override val models = MutableStateFlow<ImmutableList<ModelRow>?>(models.toImmutableList())
    override val people = MutableStateFlow(people.toImmutableList())
    override val me = MutableStateFlow<PersonOption?>(null)
    var finished = 0
    var facesDeleted = false
    var hiddenOpened = 0
    val actions = mutableListOf<Pair<String, ModelAction>>()

    override suspend fun setMe(id: String?): Boolean {
        me.value = id?.let { wanted -> people.value.firstOrNull { it.id == wanted } }
        return true
    }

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

    override suspend fun modelAction(id: String, action: ModelAction): ModelActionResult {
        actions += id to action
        return when (action) {
            ModelAction.Remove -> ModelActionResult.Removed
            ModelAction.Cancel -> ModelActionResult.Cancelled
            ModelAction.Verify -> ModelActionResult.Verified(true)
            ModelAction.Download,
            ModelAction.Retry,
            ModelAction.Update,
            ModelAction.Reinstall -> ModelActionResult.Started
        }
    }
}

/** Preview/screenshot inventory only; production rows come from `ModelCatalog.packs` in `:app`. */
private fun defaultModelRows(): List<ModelRow> {
    val search =
        ModelPackSpec(
            id = "search",
            name = "Search and objects",
            role = "Finds photos by what they show, and things in them",
            license = "Apache-2.0 (Gemma 2 embedding); AGPL-3.0 (YOLO26)",
            totalBytes = 387_710_976,
            published = true,
        )
    val people =
        ModelPackSpec(
            id = "people",
            name = "People and faces",
            role = "Groups faces and recognises people you name",
            license = "MIT (YuNet); InsightFace non-commercial",
            totalBytes = 13_848_688,
            published = true,
        )
    val editing =
        ModelPackSpec(
            id = "editing",
            name = "Editing",
            role = "Cutouts and subject masks for editing",
            license = "Apache-2.0 (EdgeTAM); MIT (BiRefNet); MediaPipe model card terms",
            totalBytes = 185_959_656,
            published = true,
        )
    val text =
        ModelPackSpec(
            id = "text",
            name = "Text in photos",
            role = "Finds photos by the words in them",
            license = "Apache-2.0 (PP-OCRv6 Small)",
            totalBytes = 34_026_242,
            published = true,
        )
    return listOf(
        modelPackRow(
            search,
            PackDisk(
                verified = true,
                downloadedBytes = search.totalBytes,
                totalBytes = search.totalBytes,
            ),
            SearchWorkState(),
            resident = false,
        ),
        modelPackRow(people, PackDisk(totalBytes = people.totalBytes), SearchWorkState(), false),
        modelPackRow(text, PackDisk(totalBytes = text.totalBytes), SearchWorkState(), false),
        modelPackRow(editing, PackDisk(totalBytes = editing.totalBytes), SearchWorkState(), false),
    )
}
