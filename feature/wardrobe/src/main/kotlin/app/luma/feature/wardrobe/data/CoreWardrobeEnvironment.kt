package app.luma.feature.wardrobe.data

import android.content.Context
import androidx.core.content.FileProvider
import app.luma.core.common.ApplicationScope
import app.luma.core.common.Outcome
import app.luma.core.data.CatalogPhotoPicker
import app.luma.core.data.MediaRepository
import app.luma.core.data.api.GenerationService
import app.luma.core.data.api.PeopleRepository
import app.luma.core.data.api.ReferencePhotoStore
import app.luma.core.data.api.WardrobeRepository
import app.luma.core.data.generation.GenerationQueue
import app.luma.core.data.generation.GenerationStateStore
import app.luma.core.data.generation.QueueState
import app.luma.core.data.generation.RenderCache
import app.luma.core.model.GenCandidate
import app.luma.core.model.GenPlan
import app.luma.core.model.MediaId
import app.luma.core.preferences.SettingsStore
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext

/** Production repositories replace the sample wardrobe used only by screen tests. */
@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class CoreWardrobeEnvironment(
    override val wardrobe: WardrobeRepository,
    override val references: ReferencePhotoStore,
    override val generation: GenerationService,
    override val people: PeopleRepository,
    settings: SettingsStore,
    @ApplicationScope scope: CoroutineScope,
    mediaRepository: MediaRepository,
    photoPicker: CatalogPhotoPicker,
    renderCache: RenderCache,
    generationQueue: GenerationQueue,
    generationState: GenerationStateStore,
    context: Context,
) : WardrobeEnvironment {
    override val prefs: WardrobePrefs = SettingsWardrobePrefs(settings, scope)
    override val media =
        object : WardrobeMediaLookup {
            override suspend fun caption(id: MediaId): String? =
                withContext(Dispatchers.Default) {
                    mediaRepository.item(id)?.let { item ->
                        DateTimeFormatter.ofPattern("d MMM yyyy")
                            .withZone(ZoneId.systemDefault())
                            .format(Instant.ofEpochMilli(item.sortTimeMillis))
                    }
                }
        }
    override val renders = RenderLookup { key -> flow { emit(renderCache.get(key)) } }
    override val queue =
        object : PreviewQueue {
            override fun observe(): Flow<List<QueuedPreview>> =
                combine(
                    generationQueue.observeQueue(),
                    generationState.state,
                    prefs.queueOnWifiOnly,
                ) { jobs, state, wifi ->
                    jobs.map { job ->
                        QueuedPreview(
                            job.id,
                            job.request.outfitId,
                            "Queued preview",
                            state.provider(job.provider)?.displayName ?: "Provider",
                            wifi && job.state == QueueState.Waiting,
                        )
                    }
                }

            override suspend fun enqueue(
                title: String,
                plan: GenPlan,
                candidate: GenCandidate,
            ): Outcome<String> = generationQueue.enqueue(plan, candidate)

            override suspend fun cancel(id: String): Outcome<Unit> = generationQueue.cancel(id)
        }
    override val pickers =
        object : WardrobePickers {
            override suspend fun pickPhotos(purpose: PickPurpose): List<MediaId>? =
                photoPicker.pickPhotos(multiple = purpose == PickPurpose.SetupScope)

            override suspend fun newCaptureUri(): String? =
                withContext(Dispatchers.IO) {
                    val directory = File(context.cacheDir, "reference-capture")
                    if (!directory.isDirectory && !directory.mkdirs()) return@withContext null
                    val file = File.createTempFile("reference-", ".jpg", directory)
                    FileProvider.getUriForFile(context, "${context.packageName}.reference", file)
                        .toString()
                }
        }

    override fun nowMillis(): Long = System.currentTimeMillis()
}
