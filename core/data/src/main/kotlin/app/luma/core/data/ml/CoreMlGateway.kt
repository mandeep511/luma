package app.luma.core.data.ml

import app.luma.core.ml.AssetId
import app.luma.core.ml.DetectKind
import app.luma.core.ml.Hint
import app.luma.core.ml.Ml
import app.luma.core.ml.MlResult
import app.luma.core.ml.MlTask
import app.luma.core.ml.Priority
import app.luma.core.ml.SupersessionKey
import app.luma.core.model.IndexSpace
import app.luma.core.model.MediaId
import app.luma.core.model.NormBox
import app.luma.core.model.SearchUnavailable
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/**
 * [MlGateway] over the `Ml` client of `:core:ml`, written against the Kotlin API sketch in
 * docs/architecture/ml-runtime.md §8. This is the ONLY file in `:core:data` that names `:core:ml`
 * types; if the runtime's final names differ (task classes, result fields, the vector type), adjust
 * them here. Assumptions are listed in core/data/IMPLEMENTATION_NOTES.md ("core/ml API").
 *
 * Tasks the §8 sketch does not define yet (region embedding, garment embedding, finish-now,
 * pause/resume, results streams) report "unavailable" until the runtime exposes them.
 */
@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class CoreMlGateway(private val ml: Ml) : MlGateway {
    override suspend fun embedText(text: String, supersede: String?): Embedding =
        when (
            val r =
                ml.run(
                    MlTask.EmbedText(text, dims = DIMS),
                    priority = Priority.Interactive,
                    supersede = supersede?.let(::SupersessionKey),
                )
        ) {
            is MlResult.Ok -> Embedding.Ok(r.value.values, MODEL_TEXT)
            is MlResult.Unavailable -> Embedding.Unavailable(SearchUnavailable.ModelMissing)
            is MlResult.Failed -> Embedding.Unavailable(SearchUnavailable.ModelMissing)
        }

    override suspend fun embedRegion(mediaId: MediaId, region: NormBox?, supersede: String?): Embedding =
        // No region-embedding task in the §8 sketch yet; whole-image queries use stored vectors.
        Embedding.Unavailable(SearchUnavailable.ModelMissing)

    override fun hintSearchLikely() {
        // The lease expires on its own ttl (§8: never forces work over budget).
        ml.hint(Hint.SearchLikely)
    }

    override suspend fun detectFaces(mediaId: MediaId): List<FaceDetection>? =
        when (val r = ml.run(MlTask.Detect(AssetId(mediaId.value), DetectKind.Face), priority = Priority.Visible)) {
            is MlResult.Ok ->
                r.value.map { d ->
                    FaceDetection(
                        box = NormBox(d.box.left, d.box.top, d.box.right, d.box.bottom),
                        quality = d.score,
                        sizePx = 0,
                        frontal = true,
                        sharp = true,
                        occluded = false,
                        embedding = null,
                    )
                }
            else -> null
        }

    override suspend fun detectGarments(mediaId: MediaId, visible: Boolean): List<GarmentDetection>? =
        when (
            val r =
                ml.run(
                    MlTask.Detect(AssetId(mediaId.value), DetectKind.Garment),
                    priority = if (visible) Priority.Visible else Priority.Bulk,
                )
        ) {
            is MlResult.Ok ->
                r.value.map { d ->
                    GarmentDetection(
                        box = NormBox(d.box.left, d.box.top, d.box.right, d.box.bottom),
                        category = d.label,
                        score = d.score,
                        wearerFaceBox = null,
                        vector = null,
                    )
                }
            else -> null
        }

    override suspend fun embedGarment(mediaId: MediaId, box: NormBox): FloatArray? = null

    override fun coverage(space: IndexSpace): Flow<SpaceProgress> =
        ml.coverage(space).map { SpaceProgress(it.done, it.total) }.distinctUntilChanged()

    // TODO(integration): map `ml.state` (RuntimeState) to phase / wait reason / ETA once its fields
    // are final; until then indexing status derives phase from coverage alone.
    override val runtime: Flow<RuntimeSnapshot> = flowOf(RuntimeSnapshot.Idle)

    override suspend fun enqueueLibraryIndex() {
        // TODO(integration): `ml.enqueueBulk(BulkPlan...)` once BulkPlan's constructor is final.
    }

    override suspend fun finishNow(): Boolean = false

    override suspend fun pause(): Boolean = false

    override suspend fun resume(): Boolean = false

    private companion object {
        const val DIMS = 256
        const val MODEL_TEXT = "embeddinggemma2-256"
    }
}
