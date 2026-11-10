package app.luma.feature.wardrobe.reference

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.luma.core.common.Outcome
import app.luma.core.model.FaceGroupingConsent
import app.luma.core.model.MediaId
import app.luma.core.model.NormBox
import app.luma.core.model.ReferencePhoto
import app.luma.core.model.ReferencePhotoId
import app.luma.core.model.ReferenceSlot
import app.luma.core.model.ReferenceSuggestion
import app.luma.feature.wardrobe.data.PickPurpose
import app.luma.feature.wardrobe.data.WardrobeEnvironment
import app.luma.feature.wardrobe.ui.WardrobeMessages
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableSet
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableSet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** At most six suggestions in total (spec screen 22): four full body, two face close-ups. */
private const val FULL_BODY_SUGGESTIONS = 4
private const val FACE_SUGGESTIONS = 2

/**
 * Reference picker (screen 22). Writes go straight to the private store, so every caller (setup,
 * the reference sheet, Settings) sees the new state when it returns, with its own choices intact.
 * Quality checks arrive after the tiles; nothing waits for them, and only blocked photos stop Done.
 */
@Stable
class ReferencePickerController(
    private val env: WardrobeEnvironment,
    private val scope: CoroutineScope,
    firstSlot: ReferenceSlot?,
) {
    val messages = WardrobeMessages()
    private val actions = ReferenceActions(env, scope, messages)

    var consent: FaceGroupingConsent by mutableStateOf(FaceGroupingConsent.NotAsked)
        private set

    var fullBody: ImmutableList<ReferenceSuggestion> by mutableStateOf(persistentListOf())
        private set

    var faces: ImmutableList<ReferenceSuggestion> by mutableStateOf(persistentListOf())
        private set

    var photos: ImmutableList<ReferencePhoto> by mutableStateOf(persistentListOf())
        private set

    /** Where the next gallery pick or capture goes. */
    var target: ReferenceSlot by mutableStateOf(firstSlot ?: ReferenceSlot.FullBody)
        private set

    private var targetChosen = firstSlot != null

    var importing: ReferenceSlot? by mutableStateOf(null)
        private set

    /** Checks the user answered with "Use anyway" (their fix chips hide). */
    var accepted: ImmutableSet<ReferencePhotoId> by mutableStateOf(persistentSetOf())
        private set

    var framingOpen: Boolean by mutableStateOf(false)

    private var pendingCapture: Pair<String, ReferenceSlot>? = null
    private val sources = HashMap<ReferenceSlot, MediaId>()

    init {
        scope.launch { env.people.consent.collect { consent = it } }
        scope.launch {
            env.references.observeSuggestions(ReferenceSlot.FullBody).collect {
                fullBody = it.take(FULL_BODY_SUGGESTIONS).toImmutableList()
            }
        }
        scope.launch {
            env.references.observeSuggestions(ReferenceSlot.Face).collect {
                faces = it.take(FACE_SUGGESTIONS).toImmutableList()
            }
        }
        scope.launch {
            env.references.observeReferences().collect { list ->
                photos = list.toImmutableList()
                if (!targetChosen) target = firstEmpty(list)
            }
        }
    }

    private fun firstEmpty(list: List<ReferencePhoto>): ReferenceSlot =
        ReferenceSlot.entries.firstOrNull { s -> list.none { it.slot == s } }
            ?: ReferenceSlot.FullBody

    fun photo(slot: ReferenceSlot): ReferencePhoto? = photos.firstOrNull { it.slot == slot }

    /** Suggestions need face grouping; without it the screen opens on the gallery browse. */
    val suggestionsAvailable: Boolean
        get() =
            consent == FaceGroupingConsent.Granted && (fullBody.isNotEmpty() || faces.isNotEmpty())

    /** Done is enabled once a usable full-body photo is chosen. */
    val canFinish: Boolean
        get() = photo(ReferenceSlot.FullBody)?.blocked == false

    fun chooseSlot(slot: ReferenceSlot) {
        target = slot
        targetChosen = true
    }

    fun useSuggestion(s: ReferenceSuggestion) = import(s.slot, s.mediaId)

    fun chooseFromGallery() {
        val slot = target
        scope.launch {
            val picked =
                env.pickers.pickPhotos(PickPurpose.Reference)?.firstOrNull() ?: return@launch
            import(slot, picked)
        }
    }

    private fun import(slot: ReferenceSlot, media: MediaId, crop: NormBox? = null) {
        importing = slot
        sources[slot] = media
        scope.launch {
            when (env.references.importFromLibrary(media, slot, crop)) {
                is Outcome.Success -> {
                    targetChosen = false
                }
                is Outcome.Failure -> messages.post("Couldn't use that photo. Try another.")
            }
            importing = null
        }
    }

    /**
     * "Crop to you": re-imports the same library photo cropped to the centre band.
     *
     * TODO(design): replace with the crop editor once the picker gets one (no mock yet).
     */
    fun cropToYou(slot: ReferenceSlot) {
        val media = sources[slot] ?: return chooseFromGallery()
        import(slot, media, NormBox(0.15f, 0f, 0.85f, 1f))
    }

    fun useAnyway(photo: ReferencePhoto) {
        accepted = (accepted + photo.id).toImmutableSet()
    }

    fun remove(photo: ReferencePhoto) = actions.remove(photo)

    /** "Take a photo": the framing card comes first. */
    fun openFraming(slot: ReferenceSlot = target) {
        chooseSlot(slot)
        framingOpen = true
    }

    /**
     * An app-private capture URI for the system camera, or null (no camera; a message is shown).
     */
    suspend fun prepareCapture(): String? {
        val uri = env.pickers.newCaptureUri()
        if (uri == null) {
            messages.post("No camera is available. Choose a photo from your gallery instead.")
            return null
        }
        pendingCapture = uri to target
        return uri
    }

    fun onCaptured(success: Boolean) {
        framingOpen = false
        val (uri, slot) = pendingCapture ?: return
        pendingCapture = null
        if (!success) return
        importing = slot
        scope.launch {
            if (env.references.importCapture(uri, slot) is Outcome.Failure)
                messages.post("Couldn't use that photo. Try again.")
            importing = null
        }
    }
}
