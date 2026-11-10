package app.luma.feature.wardrobe.data

import app.luma.core.common.Outcome
import app.luma.core.data.api.GenerationService
import app.luma.core.data.api.PeopleRepository
import app.luma.core.data.api.ReferencePhotoStore
import app.luma.core.data.api.WardrobeRepository
import app.luma.core.model.GenCandidate
import app.luma.core.model.GenPlan
import app.luma.core.model.GenerationResult
import app.luma.core.model.MediaId
import app.luma.core.model.OutfitId
import app.luma.core.model.PersonId
import app.luma.core.model.RenderKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * Everything the wardrobe feature talks to, in one injectable seam.
 *
 * The five contracts ([wardrobe], [references], [generation], [people] and the settings behind
 * [prefs]) are the shared ones from `docs/architecture/contracts.md`. The other members are narrow
 * feature-local seams for things the contracts do not cover yet (see `feature/wardrobe/WIRING.md`):
 * a caption lookup for evidence lines, a render lookup for preview labels, the offline preview
 * queue and the system pickers.
 *
 * Every suspend member is main-safe and every flow is safe to collect on Main (contract rules). The
 * feature binds
 * [InMemoryWardrobeEnvironment][app.luma.feature.wardrobe.data.fake.InMemoryWardrobeEnvironment]
 * until `:core:data` provides the real contracts.
 */
interface WardrobeEnvironment {
    val wardrobe: WardrobeRepository
    val references: ReferencePhotoStore
    val generation: GenerationService
    val people: PeopleRepository
    val prefs: WardrobePrefs
    val media: WardrobeMediaLookup
    val renders: RenderLookup
    val queue: PreviewQueue
    val pickers: WardrobePickers

    fun nowMillis(): Long
}

/** The settings this feature reads, one narrow flow each (settings.md section 12). */
interface WardrobePrefs {
    /** Settings > Wardrobe > Image generation > Enabled (`gen.enabled`). Off hides every AI row. */
    val generationEnabled: StateFlow<Boolean>

    /** `reference.include_default`: a new generation includes a usable reference. */
    val includeReferenceByDefault: StateFlow<Boolean>

    /** `reference.update_after` in months; 0 = never suggest updating. */
    val referenceUpdateAfterMonths: StateFlow<Int>

    /** "Show outfits on you" was skipped once in setup; the row then lives only in Settings. */
    val referenceSetupSkipped: StateFlow<Boolean>

    /** `gen.queue_network` is "wifi" (the default). */
    val queueOnWifiOnly: StateFlow<Boolean>

    suspend fun setReferenceSetupSkipped(skipped: Boolean)

    /** `wardrobe.person`: whose wardrobe this is (null = chosen manually from photos). */
    suspend fun setWardrobePerson(person: PersonId?)
}

/** Evidence lines for a source photo ("24 Aug 2026 · Goa"). */
interface WardrobeMediaLookup {
    /** Date and place of a library item, or null when it is gone or unavailable. */
    suspend fun caption(id: MediaId): String?
}

/** Generated renders by key, for the preview label, details line and source links. */
fun interface RenderLookup {
    fun observe(key: RenderKey): Flow<GenerationResult?>
}

/** A preview waiting for a network (generation-providers.md section 4.2, offline queue). */
data class QueuedPreview(
    /** Queue id (`GenerationQueue` ids are strings). */
    val id: String,
    val outfitId: OutfitId?,
    val title: String,
    val providerName: String,
    /** True while the job waits for an unmetered network ("waits for Wi-Fi"). */
    val waitingForWifi: Boolean,
)

/**
 * Queue-and-notify for previews made while offline. The job stores the confirmed disclosure; the
 * implementation asks again instead of sending when provider, upload set or cost changed.
 */
interface PreviewQueue {
    fun observe(): Flow<List<QueuedPreview>>

    suspend fun enqueue(title: String, plan: GenPlan, candidate: GenCandidate): Outcome<String>

    suspend fun cancel(id: String): Outcome<Unit>
}

/** Why the feature needs photos from the library. */
enum class PickPurpose {
    /** "Photos to use" in setup: any number. */
    SetupScope,
    /** A reference photo: exactly one. */
    Reference,
}

/** System entry points the screens cannot reach through the contracts. */
interface WardrobePickers {
    /**
     * Lets the user choose library items (the app's own picker over the catalog, so ids are catalog
     * [MediaId]s). Null when cancelled.
     */
    suspend fun pickPhotos(purpose: PickPurpose): List<MediaId>?

    /**
     * An app-private, writable content URI for one system-camera capture (never in the gallery).
     * Null when no camera is available.
     */
    suspend fun newCaptureUri(): String?
}
