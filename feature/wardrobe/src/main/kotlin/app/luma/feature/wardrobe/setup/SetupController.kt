package app.luma.feature.wardrobe.setup

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.luma.core.common.Outcome
import app.luma.core.data.api.WardrobeScope
import app.luma.core.model.FaceGroupingConsent
import app.luma.core.model.MediaId
import app.luma.core.model.Person
import app.luma.core.model.PersonId
import app.luma.feature.wardrobe.WardrobeFormat
import app.luma.feature.wardrobe.data.PickPurpose
import app.luma.feature.wardrobe.data.WardrobeEnvironment
import app.luma.feature.wardrobe.reference.ReferenceUi
import app.luma.feature.wardrobe.reference.referenceUi
import app.luma.feature.wardrobe.ui.WardrobeMessages
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Wardrobe setup (screen 12): whose clothes, which photos, then a candidate scan. Three separate
 * decisions live here and never merge: face grouping (already decided in People; absent means
 * manual only), the optional reference (a quiet row, skippable once and for good) and remote
 * generation (not asked here at all).
 *
 * The person is never assumed: only someone already marked "This is me" is preselected.
 */
@Stable
class SetupController(private val env: WardrobeEnvironment, private val scope: CoroutineScope) {
    val messages = WardrobeMessages()

    var consent: FaceGroupingConsent by mutableStateOf(FaceGroupingConsent.NotAsked)
        private set

    /** Up to three people to choose from, "me" first, then by photo count. */
    var people: ImmutableList<Person> by mutableStateOf(persistentListOf())
        private set

    var person: PersonId? by mutableStateOf(null)
        private set

    /** Chosen photos; null = all photos of [person]. */
    var photos: ImmutableList<MediaId>? by mutableStateOf(null)
        private set

    /** A few real photos from the scope ("small truthful source examples"). */
    var examples: ImmutableList<MediaId> by mutableStateOf(persistentListOf())
        private set

    var reference: ReferenceUi by mutableStateOf(ReferenceUi.None)
        private set

    var referenceSkipped: Boolean by mutableStateOf(false)
        private set

    var starting: Boolean by mutableStateOf(false)
        private set

    private var preselected = false
    private var examplesJob: Job? = null

    val selectedPerson: Person?
        get() = people.firstOrNull { it.id == person }

    val manual: Boolean
        get() = person == null

    /** "Goa · 86 photos" style line for the scope row. */
    val scopeTitle: String
        get() {
            val p = photos
            val who = selectedPerson
            return when {
                p != null -> WardrobeFormat.count(p.size, "chosen photo")
                who != null -> "All photos of ${who.name ?: "this person"} · ${who.photoCount}"
                else -> "No photos chosen yet"
            }
        }

    val findLabel: String
        get() {
            val who = selectedPerson
            return if (who?.name != null && !who.isMe) "Find ${who.name}'s items"
            else "Find my items"
        }

    val canStart: Boolean
        get() = !starting && (person != null || !photos.isNullOrEmpty())

    /** The reference row shows only until it is skipped once, and never once a reference exists. */
    val showReferenceRow: Boolean
        get() = !referenceSkipped

    init {
        scope.launch { env.people.consent.collect { consent = it } }
        scope.launch {
            env.people.observePeople().collect { list ->
                val sorted =
                    list
                        .filter { it.name != null }
                        .sortedWith(
                            compareByDescending<Person> { it.isMe }
                                .thenByDescending { it.photoCount }
                        )
                        .take(3)
                people = sorted.toImmutableList()
                if (!preselected) {
                    preselected = true
                    sorted.firstOrNull { it.isMe }?.let { choosePerson(it.id) }
                }
                if (person != null && sorted.none { it.id == person }) choosePerson(null)
            }
        }
        scope.launch {
            env.references.observeReferences().collect { list ->
                reference =
                    referenceUi(list, env.nowMillis(), env.prefs.referenceUpdateAfterMonths.value)
            }
        }
        scope.launch { env.prefs.referenceSetupSkipped.collect { referenceSkipped = it } }
    }

    /** Selects a person (or "Choose manually" with null) and refreshes the examples. */
    fun choosePerson(id: PersonId?) {
        person = id
        if (id != null) photos = null
        refreshExamples()
    }

    /** "Change" / "Choose manually": the app's photo picker. Cancel keeps the current scope. */
    fun choosePhotos() {
        scope.launch {
            val picked = env.pickers.pickPhotos(PickPurpose.SetupScope) ?: return@launch
            if (picked.isEmpty()) return@launch
            photos = picked.toImmutableList()
            refreshExamples()
        }
    }

    private fun refreshExamples() {
        examplesJob?.cancel()
        val p = photos
        val who = person
        examplesJob = scope.launch {
            examples =
                when {
                    p != null -> p.take(EXAMPLES).toImmutableList()
                    who != null ->
                        env.people.mediaPage(who, null, EXAMPLES).map { it.id }.toImmutableList()
                    else -> persistentListOf()
                }
        }
    }

    fun skipReference() {
        scope.launch { env.prefs.setReferenceSetupSkipped(true) }
    }

    /**
     * Marks the chosen person as "me" (People's single "This is me"), remembers it, and starts the
     * incremental scan. [onStarted] navigates to review; the tray fills as scanning proceeds.
     */
    fun start(onStarted: () -> Unit) {
        if (!canStart) return
        starting = true
        scope.launch {
            val who = person
            if (who != null) {
                env.people.setMe(who)
                env.prefs.setWardrobePerson(who)
            } else {
                env.prefs.setWardrobePerson(null)
            }
            val scanScope =
                photos?.let { WardrobeScope.Photos(it) }
                    ?: who?.let { WardrobeScope.PersonGroup(it) }
            val result = scanScope?.let { env.wardrobe.scan(it) }
            starting = false
            when (result) {
                is Outcome.Success -> onStarted()
                is Outcome.Failure ->
                    messages.post("Couldn't start. Your photos are untouched; try again.")
                null -> Unit
            }
        }
    }

    private companion object {
        const val EXAMPLES = 8
    }
}
