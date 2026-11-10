package app.luma.core.data.provenance

import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.common.LumaError
import app.luma.core.common.Outcome
import app.luma.core.data.api.ProvenanceRepository
import app.luma.core.data.json.ProvenanceSignalCodec
import app.luma.core.data.util.Clock
import app.luma.core.data.util.guarded
import app.luma.core.database.LumaDatabase
import app.luma.core.database.model.GeneratedRenderEntity
import app.luma.core.database.model.ProvenanceEntity
import app.luma.core.media.provenance.ProvenanceMeta
import app.luma.core.media.provenance.ProvenanceMetaReader
import app.luma.core.media.provenance.ProvenanceMetaSource
import app.luma.core.model.AiInfoState
import app.luma.core.model.GenFeature
import app.luma.core.model.GenerationRecord
import app.luma.core.model.MediaId
import app.luma.core.model.Provenance
import app.luma.core.model.ProvenanceSignal
import app.luma.core.model.ProvenanceTier
import app.luma.core.model.RenderKey
import app.luma.core.model.SignalKind
import app.luma.core.model.UserWatermarkCheck
import app.luma.core.model.WardrobeItemId
import app.luma.core.model.WatermarkService
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Positive provenance only (docs/research/ai-image-provenance.md §6). Gallery's own renders are
 * `AI_LUMA` straight from `generated_renders`; everything else comes from the cheap `prov.meta`
 * container pass, run on demand when Details opens (one IO pass per revision) or in bulk by
 * [ProvenanceIndexer]. C2PA validation (P1.5) is not wired yet: a manifest marker is recorded as
 * evidence ("not validated") and never upgrades the state. Nothing here touches the network.
 */
@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class CatalogProvenanceRepository(
    private val db: LumaDatabase,
    private val reader: ProvenanceMetaSource,
    private val clock: Clock,
    @Dispatcher(LumaDispatcher.IO) private val io: CoroutineDispatcher,
) : ProvenanceRepository {
    private val dao = db.detailsDao()

    override fun observeProvenance(id: MediaId): Flow<Provenance> = channelFlow {
        val media = db.mediaDao().byId(id.value)
        if (media != null && media.kind == 0 && dao.generatedFor(id.value) == null) {
            val existing = dao.provenance(id.value)
            if (
                existing == null ||
                    existing.revision != media.revision ||
                    existing.parserVersion != ProvenanceMetaReader.PARSER_VERSION
            ) {
                launch { check(id.value, media.uri, media.revision, existing) }
            }
        }
        combine(dao.observeProvenance(id.value), dao.observeGeneratedFor(id.value)) { row, generated
                ->
                toModel(id, row, generated)
            }
            .collect { send(it) }
    }
        .distinctUntilChanged()
        .flowOn(io)

    override fun observeGlyphIds(): Flow<Set<MediaId>> =
        // TODO(settings): honour the grid-glyph setting; default per §6.1 is
        // AI_LUMA/VERIFIED/EDITED.
        dao.observeGlyphIds(GLYPH_DEFAULT.map { it.ordinal })
            .map { ids -> ids.mapTo(HashSet(ids.size * 2), ::MediaId) as Set<MediaId> }
            .distinctUntilChanged()
            .flowOn(io)

    override suspend fun recordUserCheck(
        id: MediaId,
        service: WatermarkService,
        found: Boolean,
    ): Outcome<Unit> =
        withContext(io) {
            val media =
                db.mediaDao().byId(id.value)
                    ?: return@withContext Outcome.Failure(LumaError.NotFound)
            guarded {
                val row = dao.provenance(id.value) ?: emptyRow(id.value, media.revision)
                val current = AiInfoState.entries.getOrElse(row.state) { AiInfoState.NO_SIGNALS }
                // A found watermark adds evidence; it never overrides a higher-precedence state.
                val state =
                    if (found && AiInfoState.AI_WATERMARK_USER.ordinal < current.ordinal)
                        AiInfoState.AI_WATERMARK_USER
                    else current
                dao.upsertProvenance(
                    row.copy(
                        state = state.ordinal,
                        evidenceMask = row.evidenceMask or if (found) EV_WM_USER else 0,
                        userCheckFound = found,
                        userCheckService = service.ordinal,
                        userCheckAtMillis = clock.now(),
                    )
                )
            }
        }

    override suspend fun recheck(id: MediaId): Outcome<Unit> =
        withContext(io) {
            val media =
                db.mediaDao().byId(id.value)
                    ?: return@withContext Outcome.Failure(LumaError.NotFound)
            guarded { check(id.value, media.uri, media.revision, dao.provenance(id.value)) }
        }

    /** One metadata pass for one item; keeps any user check already recorded. */
    internal suspend fun check(
        mediaId: Long,
        uri: String,
        revision: Long,
        previous: ProvenanceEntity?,
    ) {
        val meta = reader.read(uri)
        val result = ProvenanceClassifier.classify(meta)
        val userFound = previous?.userCheckFound
        var state = result.state
        if (userFound == true && AiInfoState.AI_WATERMARK_USER.ordinal < state.ordinal)
            state = AiInfoState.AI_WATERMARK_USER
        dao.upsertProvenance(
            ProvenanceEntity(
                mediaId = mediaId,
                revision = revision,
                state = state.ordinal,
                evidenceMask = result.evidenceMask or (if (userFound == true) EV_WM_USER else 0),
                sourceType = result.sourceType,
                generator = result.generator,
                signalsJson = ProvenanceSignalCodec.encode(result.signals),
                checkedAtMillis = clock.now(),
                parserVersion = ProvenanceMetaReader.PARSER_VERSION,
                userCheckFound = previous?.userCheckFound,
                userCheckService = previous?.userCheckService,
                userCheckAtMillis = previous?.userCheckAtMillis,
            )
        )
    }

    private fun emptyRow(mediaId: Long, revision: Long) =
        ProvenanceEntity(
            mediaId = mediaId,
            revision = revision,
            state = AiInfoState.NO_SIGNALS.ordinal,
            evidenceMask = 0,
            sourceType = null,
            generator = null,
            signalsJson = "[]",
            checkedAtMillis = 0,
            parserVersion = "",
            userCheckFound = null,
            userCheckService = null,
            userCheckAtMillis = null,
        )

    private fun toModel(
        id: MediaId,
        row: ProvenanceEntity?,
        generated: GeneratedRenderEntity?,
    ): Provenance {
        val userCheck =
            row?.userCheckAtMillis?.let { at ->
                UserWatermarkCheck(
                    WatermarkService.entries.getOrElse(row.userCheckService ?: 0) {
                        WatermarkService.Google
                    },
                    row.userCheckFound == true,
                    at,
                )
            }
        if (generated != null) {
            return Provenance(
                mediaId = id,
                state = AiInfoState.AI_LUMA,
                signals =
                    listOf(
                        ProvenanceSignal(
                            SignalKind.GalleryRecord,
                            ProvenanceTier.Recorded,
                            "Gallery record",
                            "${generated.provider} · ${generated.model}",
                            null,
                            true,
                            null,
                        )
                    ),
                checkedAtMillis = generated.createdAtMillis,
                readerVersion = null,
                trustListVersion = null,
                generated =
                    GenerationRecord(
                        renderKey = RenderKey(generated.renderKey),
                        providerName = generated.provider,
                        model = generated.model,
                        feature =
                            GenFeature.entries.firstOrNull { it.name == generated.feature }
                                ?: GenFeature.entries.first(),
                        createdAtMillis = generated.createdAtMillis,
                        sourceItems =
                            generated.sourceItems.split(',').mapNotNull {
                                it.trim().toLongOrNull()?.let(::WardrobeItemId)
                            },
                        referenceRevision = generated.referenceRevision,
                        costMicrosUsd = generated.costMicrosUsd,
                        providerSignalsFound = generated.providerSignalsFound,
                    ),
                userCheck = userCheck,
                inheritedFromOriginal = null,
            )
        }
        if (row == null || row.checkedAtMillis == 0L)
            return Provenance.unchecked(id).copy(userCheck = userCheck)
        return Provenance(
            mediaId = id,
            state = AiInfoState.entries.getOrElse(row.state) { AiInfoState.NO_SIGNALS },
            signals = ProvenanceSignalCodec.decode(row.signalsJson),
            checkedAtMillis = row.checkedAtMillis,
            readerVersion = row.parserVersion,
            trustListVersion = null,
            generated = null,
            userCheck = userCheck,
            inheritedFromOriginal = null,
        )
    }

    internal companion object {
        const val EV_C2PA = 1
        const val EV_IPTC = 2
        const val EV_XMP = 4
        const val EV_EXIF = 8
        const val EV_PNG_TEXT = 16
        const val EV_WM_USER = 32

        val GLYPH_DEFAULT =
            listOf(AiInfoState.AI_LUMA, AiInfoState.AI_VERIFIED, AiInfoState.AI_EDITED)
    }
}

/** The cheap pass's verdict: unsigned claims can only reach `AI_TAGGED`. */
internal object ProvenanceClassifier {
    class Result(
        val state: AiInfoState,
        val signals: List<ProvenanceSignal>,
        val evidenceMask: Int,
        val sourceType: String?,
        val generator: String?,
    )

    private val AI_SOURCE_TYPES =
        setOf(
            "trainedAlgorithmicMedia",
            "compositeWithTrainedAlgorithmicMedia",
            "algorithmicMedia",
            "compositeSynthetic",
        )

    /** Known generator names in Software/CreatorTool strings (lowercase substrings). */
    private val GENERATORS =
        listOf(
            "midjourney" to "Midjourney",
            "dall-e" to "DALL·E (OpenAI)",
            "dall·e" to "DALL·E (OpenAI)",
            "chatgpt" to "ChatGPT (OpenAI)",
            "openai" to "OpenAI",
            "stable diffusion" to "Stable Diffusion",
            "comfyui" to "ComfyUI",
            "invokeai" to "InvokeAI",
            "automatic1111" to "Stable Diffusion WebUI",
            "firefly" to "Adobe Firefly",
            "imagen" to "Imagen (Google)",
            "gemini" to "Gemini (Google)",
            "nano banana" to "Gemini (Google)",
            "flux" to "FLUX",
            "leonardo" to "Leonardo.Ai",
            "ideogram" to "Ideogram",
            "bing image creator" to "Bing Image Creator",
            "designer" to "Microsoft Designer",
        )

    fun generatorIn(value: String?): String? {
        val v = value?.lowercase() ?: return null
        return GENERATORS.firstOrNull { v.contains(it.first) }?.second
    }

    fun classify(meta: ProvenanceMeta?): Result {
        if (meta == null) return Result(AiInfoState.NO_SIGNALS, emptyList(), 0, null, null)
        val signals = ArrayList<ProvenanceSignal>(4)
        var mask = 0
        var tagged = false
        var generator: String? = null
        meta.digitalSourceType?.let { t ->
            mask = mask or CatalogProvenanceRepository.EV_IPTC
            val ai = t in AI_SOURCE_TYPES
            tagged = tagged || ai
            signals +=
                ProvenanceSignal(
                    SignalKind.IptcDigitalSourceType,
                    ProvenanceTier.Tagged,
                    "IPTC digital source type",
                    t,
                    null,
                    true,
                    null,
                )
        }
        meta.creatorTool?.let { tool ->
            mask = mask or CatalogProvenanceRepository.EV_XMP
            generatorIn(tool)?.let {
                generator = it
                tagged = true
                signals +=
                    ProvenanceSignal(
                        SignalKind.XmpTag,
                        ProvenanceTier.Tagged,
                        "XMP CreatorTool",
                        tool,
                        null,
                        true,
                        null,
                    )
            }
        }
        val software = meta.exifSoftware ?: meta.pngSoftware
        software?.let { sw ->
            generatorIn(sw)?.let {
                generator = generator ?: it
                tagged = true
                mask = mask or CatalogProvenanceRepository.EV_EXIF
                signals +=
                    ProvenanceSignal(
                        SignalKind.ExifSoftware,
                        ProvenanceTier.Tagged,
                        "Software",
                        sw,
                        null,
                        true,
                        null,
                    )
            }
        }
        val sdParams =
            meta.pngParameters?.let {
                it.contains("Steps:") && (it.contains("Sampler:") || it.contains("Seed:"))
            } == true
        val comfy = "workflow" in meta.pngTextKeys || "prompt" in meta.pngTextKeys
        if (sdParams || comfy) {
            tagged = true
            mask = mask or CatalogProvenanceRepository.EV_PNG_TEXT
            generator = generator ?: if (comfy) "ComfyUI" else "Stable Diffusion"
            signals +=
                ProvenanceSignal(
                    SignalKind.PngTextChunk,
                    ProvenanceTier.Tagged,
                    "PNG text",
                    if (comfy) "workflow/prompt" else meta.pngParameters?.take(80),
                    null,
                    true,
                    null,
                )
        }
        if (meta.c2paManifestPresent) {
            mask = mask or CatalogProvenanceRepository.EV_C2PA
            signals +=
                ProvenanceSignal(
                    SignalKind.C2pa,
                    ProvenanceTier.Unverified,
                    "Content Credentials",
                    null,
                    null,
                    true,
                    "Not validated yet",
                )
        }
        return Result(
            state = if (tagged) AiInfoState.AI_TAGGED else AiInfoState.NO_SIGNALS,
            signals = signals,
            evidenceMask = mask,
            sourceType = meta.digitalSourceType,
            generator = generator,
        )
    }
}

/**
 * Bulk `prov.meta` pass over images without a current result. File I/O only (no model), small
 * batches, cancellable between files. Scheduling (charger, idle windows) belongs to the indexing
 * worker that calls [indexPending]; this class never decides when to run.
 */
@Inject
@SingleIn(AppScope::class)
class ProvenanceIndexer(
    private val db: LumaDatabase,
    private val repository: CatalogProvenanceRepository,
    @Dispatcher(LumaDispatcher.IO) private val io: CoroutineDispatcher,
) {
    /** Processes up to [maxItems]; returns how many were checked. */
    suspend fun indexPending(maxItems: Int = 500): Int =
        withContext(io) {
            var done = 0
            var after = 0L
            while (done < maxItems) {
                val ids =
                    db.detailsDao()
                        .provenancePending(after, ProvenanceMetaReader.PARSER_VERSION, BATCH)
                if (ids.isEmpty()) break
                for (row in db.mediaDao().byIds(ids)) {
                    kotlinx.coroutines.yield()
                    repository.check(
                        row.id,
                        row.uri,
                        row.revision,
                        db.detailsDao().provenance(row.id),
                    )
                    done++
                }
                after = ids.last()
            }
            done
        }

    private companion object {
        const val BATCH = 50
    }
}
