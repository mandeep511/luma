package app.luma.feature.wardrobe.data.fake

import app.luma.core.common.Outcome
import app.luma.core.data.api.GenerationService
import app.luma.core.data.api.PeopleRepository
import app.luma.core.data.api.ReferencePhotoStore
import app.luma.core.data.api.WardrobeRepository
import app.luma.core.model.GenCandidate
import app.luma.core.model.GenPlan
import app.luma.core.model.MediaId
import app.luma.core.model.PersonId
import app.luma.core.model.ReferencePhoto
import app.luma.feature.wardrobe.data.PickPurpose
import app.luma.feature.wardrobe.data.PreviewQueue
import app.luma.feature.wardrobe.data.QueuedPreview
import app.luma.feature.wardrobe.data.RenderLookup
import app.luma.feature.wardrobe.data.WardrobeEnvironment
import app.luma.feature.wardrobe.data.WardrobeMediaLookup
import app.luma.feature.wardrobe.data.WardrobePickers
import app.luma.feature.wardrobe.data.WardrobePrefs
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * The whole wardrobe world in memory: sample items and outfits, a reference store, two online
 * providers and the on-device row. Bound in the app graph until :core:data implements the contracts
 * (WIRING.md); also the test and screenshot environment.
 */
@SingleIn(AppScope::class)
class InMemoryWardrobeEnvironment @Inject constructor() : WardrobeEnvironment {
    override val prefs: FakeWardrobePrefs = FakeWardrobePrefs()
    override val media: WardrobeMediaLookup = SampleMediaLookup
    override val queue: FakePreviewQueue = FakePreviewQueue(prefs.queueOnWifiOnly)
    override val pickers: FakeWardrobePickers = FakeWardrobePickers()

    val wardrobeFake: FakeWardrobeRepository = FakeWardrobeRepository(now = ::nowMillis)
    val referencesFake: FakeReferencePhotoStore = FakeReferencePhotoStore(now = ::nowMillis)
    val peopleFake: FakePeopleRepository = FakePeopleRepository()
    val generationFake: FakeGenerationService =
        FakeGenerationService(referencesFake, ::nowMillis) { result, request ->
            request.outfitId?.let { wardrobeFake.linkPreview(it, result.renderKey) }
        }

    override val wardrobe: WardrobeRepository
        get() = wardrobeFake

    override val references: ReferencePhotoStore
        get() = referencesFake

    override val generation: GenerationService
        get() = generationFake

    override val people: PeopleRepository
        get() = peopleFake

    override val renders: RenderLookup = RenderLookup { key -> generationFake.observeResult(key) }

    /** Fixed "now" so dates and staleness are deterministic in tests; the app uses the clock. */
    var fixedNow: Long? = null

    override fun nowMillis(): Long = fixedNow ?: System.currentTimeMillis()

    companion object {
        /** A seeded environment for tests and screenshots: fixed clock, instant generation. */
        fun sample(
            candidates: Boolean = true,
            reference: ReferencePhoto? = WardrobeSamples.reference,
        ): InMemoryWardrobeEnvironment =
            InMemoryWardrobeEnvironment().also { env ->
                env.fixedNow = WardrobeSamples.GOA_DAY
                env.generationFake.stepMillis = 0
                if (candidates) env.wardrobeFake.seedCandidates(WardrobeSamples.candidates)
                if (reference != null) env.referencesFake.seed(listOf(reference))
            }
    }
}

/** In-memory [WardrobePrefs] with the shipped defaults. */
class FakeWardrobePrefs : WardrobePrefs {
    val enabled = MutableStateFlow(true)
    val includeDefault = MutableStateFlow(true)
    val updateAfter = MutableStateFlow(12)
    val skipped = MutableStateFlow(false)
    val wifiOnly = MutableStateFlow(true)
    var person: PersonId? = null

    override val generationEnabled: StateFlow<Boolean> = enabled.asStateFlow()
    override val includeReferenceByDefault: StateFlow<Boolean> = includeDefault.asStateFlow()
    override val referenceUpdateAfterMonths: StateFlow<Int> = updateAfter.asStateFlow()
    override val referenceSetupSkipped: StateFlow<Boolean> = skipped.asStateFlow()
    override val queueOnWifiOnly: StateFlow<Boolean> = wifiOnly.asStateFlow()

    override suspend fun setReferenceSetupSkipped(skipped: Boolean) {
        this.skipped.value = skipped
    }

    override suspend fun setWardrobePerson(person: PersonId?) {
        this.person = person
    }
}

object SampleMediaLookup : WardrobeMediaLookup {
    override suspend fun caption(id: MediaId): String = WardrobeSamples.caption(id)
}

class FakePreviewQueue(private val wifiOnly: StateFlow<Boolean>) : PreviewQueue {
    private val ids = AtomicLong(0)
    private val items = MutableStateFlow<List<QueuedPreview>>(emptyList())

    override fun observe(): Flow<List<QueuedPreview>> = items.asStateFlow()

    override suspend fun enqueue(
        title: String,
        plan: GenPlan,
        candidate: GenCandidate,
    ): Outcome<String> {
        val id = "queued-${ids.incrementAndGet()}"
        items.update {
            it +
                QueuedPreview(
                    id,
                    plan.request.outfitId,
                    title,
                    candidate.providerName,
                    wifiOnly.value,
                )
        }
        return Outcome.Success(id)
    }

    override suspend fun cancel(id: String): Outcome<Unit> {
        items.update { list -> list.filter { it.id != id } }
        return Outcome.Success(Unit)
    }
}

class FakeWardrobePickers : WardrobePickers {
    /** What the next pick returns; null = the user cancelled. */
    var nextPick: List<MediaId>? = WardrobeSamples.goaPhotos.take(24)
    var captureUri: String? = null

    override suspend fun pickPhotos(purpose: PickPurpose): List<MediaId>? =
        when (purpose) {
            PickPurpose.SetupScope -> nextPick
            PickPurpose.Reference -> nextPick?.take(1)
        }

    override suspend fun newCaptureUri(): String? = captureUri
}
