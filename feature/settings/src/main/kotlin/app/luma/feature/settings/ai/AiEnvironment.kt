package app.luma.feature.settings.ai

import androidx.compose.runtime.Immutable
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class ModelState {
    Ready,
    Downloading,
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
)

@Immutable data class PersonOption(val id: String, val name: String)

/** What the AI pages ask of the app. Every call is main-safe. */
interface AiEnvironment {
    /** Models on the phone, in display order. Changes only on coarse steps. */
    val models: StateFlow<ImmutableList<ModelRow>>

    /** Named people for "This is me" (excludes hidden people). */
    val people: StateFlow<ImmutableList<PersonOption>>

    /** "Finish now while charging": starts the foreground index. False if it could not start. */
    suspend fun finishNow(): Boolean

    /** Deletes face groups, names and embeddings; photos stay. */
    suspend fun deleteFaceData()

    /** Opens the hidden-people list (managed in People). */
    fun openHiddenPeople()

    /** Starts downloading any model that is not on the phone yet (Wi-Fi rule applies). */
    fun downloadMissingModels()
}

class FakeAiEnvironment(
    models: List<ModelRow> =
        listOf(
            ModelRow(
                "embed",
                "Photo understanding",
                "Finds photos by what they show",
                190_000_000,
                ModelState.Ready,
            ),
            ModelRow("text", "Text reading", "Reads words in photos", 62_000_000, ModelState.Ready),
            ModelRow(
                "objects",
                "Objects",
                "Finds things you touch in the viewer",
                48_000_000,
                ModelState.Ready,
            ),
            ModelRow("faces", "Faces", "Groups the same person", 91_000_000, ModelState.Ready),
            ModelRow(
                "cutout",
                "Cutouts",
                "Lifts clothes out of photos",
                40_000_000,
                ModelState.Ready,
            ),
        ),
    people: List<PersonOption> =
        listOf(PersonOption("1", "Asha"), PersonOption("2", "Rohan"), PersonOption("3", "Meera")),
) : AiEnvironment {
    override val models = MutableStateFlow(models.toImmutableList())
    override val people = MutableStateFlow(people.toImmutableList())
    var finished = 0
    var facesDeleted = false
    var downloads = 0
    var hiddenOpened = 0

    override suspend fun finishNow(): Boolean {
        finished++
        return true
    }

    override suspend fun deleteFaceData() {
        facesDeleted = true
    }

    override fun openHiddenPeople() {
        hiddenOpened++
    }

    override fun downloadMissingModels() {
        downloads++
    }
}
