package app.luma.core.data.api

import app.luma.core.common.Outcome
import app.luma.core.model.GenCandidate
import app.luma.core.model.GenEvent
import app.luma.core.model.GenModel
import app.luma.core.model.GenPlan
import app.luma.core.model.GenerationRequest
import app.luma.core.model.IndexingStatus
import app.luma.core.model.MediaId
import app.luma.core.model.Provenance
import app.luma.core.model.ProviderConfig
import app.luma.core.model.ProviderHealth
import app.luma.core.model.ProviderId
import app.luma.core.model.RenderKey
import app.luma.core.model.WatermarkService
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * AI information (positive provenance). Implemented in :core:data: the cheap metadata pass
 * (XMP/EXIF/PNG text/IPTC) and, later, C2PA validation run as background jobs; Gallery's own
 * renders are `AI_LUMA` straight from the database. Everything is computed on the phone; nothing
 * here touches the network.
 */
interface ProvenanceRepository {
    /**
     * Emits [Provenance.unchecked] (`checkedAtMillis == null`) immediately when the item has not
     * been read yet, then the checked result once the on-demand read finishes (one IO pass).
     */
    fun observeProvenance(id: MediaId): Flow<Provenance>

    /**
     * Ids whose state shows a grid glyph under the current setting. For grid badges: one set,
     * re-emitted only when membership changes.
     */
    fun observeGlyphIds(): Flow<Set<MediaId>>

    /** Records the user's hand-off result ("Mark as checked: watermark found / not found"). */
    suspend fun recordUserCheck(
        id: MediaId,
        service: WatermarkService,
        found: Boolean,
    ): Outcome<Unit>

    /** Re-reads one item now (Details "Try again"). */
    suspend fun recheck(id: MediaId): Outcome<Unit>
}

/**
 * Image generation through a provider chain (docs/architecture/generation-providers.md).
 * Implemented in :core:data for now (adapters for OpenAI-compatible, OpenRouter, Gemini and
 * on-device behind it; may move to a dedicated :core:generation module without changing this
 * interface). Keys live in `app.luma.core.preferences.SecretStore`; only `SecretRef`s appear here.
 *
 * Uploads garment cutouts, plus the reference photo only when the request includes it. Original
 * library photos are never uploaded. Results carry no visible mark or embedded metadata; the
 * "Generated in Gallery" record is written to the database (provenance `AI_LUMA`).
 */
interface GenerationService {
    /** Configured providers in chain order. */
    fun observeProviders(): Flow<List<ProviderConfig>>

    /** Adds or updates a provider (key handled separately via [setApiKey]). */
    suspend fun saveProvider(config: ProviderConfig): Outcome<Unit>

    /** Removes the provider and deletes its key. */
    suspend fun removeProvider(id: ProviderId): Outcome<Unit>

    /**
     * Stores [key] in the secure store and links it. The implementation zeroes [key] after use;
     * callers must not keep a copy (never a String, never logged).
     */
    suspend fun setApiKey(id: ProviderId, key: CharArray): Outcome<Unit>

    /** Discovered models (cached 24 h). */
    suspend fun models(id: ProviderId, refresh: Boolean = false): Outcome<List<GenModel>>

    /** "Test connection": a free probe that never uploads user images. */
    suspend fun testConnection(id: ProviderId): ProviderHealth

    /** Passive health per provider, from recent real calls. */
    fun observeHealth(): Flow<Map<ProviderId, ProviderHealth>>

    /** Resolves candidates without running anything: capability-filtered, health-aware, ordered. */
    suspend fun plan(request: GenerationRequest): GenPlan

    /**
     * Records that the user confirmed [candidate]'s disclosure (one-time per provider and input
     * class). Must be called before [generate] when `disclosure.needsConfirmation` is true.
     */
    suspend fun confirmDisclosure(candidate: GenCandidate): Outcome<Unit>

    /**
     * Runs [candidate] from [plan]. Cold; cancelling the collector cancels the HTTP call or local
     * job (best effort). Emits progress at most ~4 Hz and ends with exactly one terminal event
     * (`Done` or `Failed`). Retries follow the policy in the doc; `ContentRefused` is never retried
     * and fallback is only suggested ([GenEvent.FallbackSuggested]) unless the user turned on
     * automatic switching.
     */
    fun generate(plan: GenPlan, candidate: GenCandidate): Flow<GenEvent>

    /** Saves a render to the library as a new MediaStore item (no embedded metadata). */
    suspend fun saveToLibrary(render: RenderKey): Outcome<MediaId>

    suspend fun deleteRender(render: RenderKey): Outcome<Unit>
}

/**
 * Coarse indexing status for Settings, Search Coverage and onboarding. Implemented in :core:data
 * over the :core:ml runtime's durable progress.
 *
 * Performance: [status] changes only on coarse steps (whole percent, phase or wait-reason change)
 * and at most ~4 Hz, so collectors never recompose faster than the eye needs. Read it in the leaf
 * composable that displays it.
 */
interface IndexingStatusSource {
    val status: StateFlow<IndexingStatus>
}

/** Indexing controls (Settings, notification actions). Implemented in :core:data. */
interface IndexingControl {
    /** "Finish now": the only foreground-service path. */
    suspend fun finishNow(): Outcome<Unit>

    suspend fun pause(): Outcome<Unit>

    suspend fun resume(): Outcome<Unit>
}
