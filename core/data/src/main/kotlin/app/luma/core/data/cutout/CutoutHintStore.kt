package app.luma.core.data.cutout

import android.content.Context
import app.luma.core.database.dao.CutoutHintDao
import app.luma.core.database.dao.SearchDao
import app.luma.core.database.model.CutoutHintEntity
import app.luma.core.database.model.KvEntity
import app.luma.core.ml.models.MatteProducer
import app.luma.core.model.MediaId
import app.luma.core.model.MediaItem
import app.luma.core.model.MediaKind
import app.luma.core.preferences.SettingKeys
import app.luma.core.preferences.SettingsStore
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * The controller's narrow view of the hint's memories. One implementation ([CutoutHintStore]);
 * the seam exists so the state machine's timing and repeat rules are testable without a Context,
 * a Room database or a filesystem.
 */
interface CutoutHintRepository {
    /** The matte producer identity this cache and its rows are keyed by. */
    val modelVersion: String

    fun open()

    fun onTrimMemory()

    fun cachedMask(id: MediaId, revision: Long): CachedMask?

    fun cacheMask(mask: CachedMask)

    suspend fun hint(id: MediaId, revision: Long): HintRecord?

    suspend fun record(id: MediaId, revision: Long, stats: GateStats, verdict: Verdict)

    suspend fun markGlowed(id: MediaId, revision: Long, at: Long)

    suspend fun isRetired(): Boolean

    suspend fun retire()

    suspend fun facts(item: MediaItem): HintFacts

    suspend fun recordAudit(
        id: MediaId,
        revision: Long,
        stats: GateStats,
        verdict: Verdict,
        computedMask: Boolean,
        gateMillis: Int,
        maskMillis: Int,
        source: String,
    )

    fun label(mediaId: MediaId, honest: Boolean)

    fun calibration(): AuditSummary?
}

/** The two facts the hint policy needs from a photo's row; never the alpha. */
data class HintRecord(val glowedAt: Long?, val verdict: String)

/**
 * The hint's two memories, kept apart on purpose:
 *
 * - **The mask** lives in [CutoutMaskStore] (`cacheDir/cutout-masks`, 64 / 24 MB), so the first
 *   long-press on a photo whose mask was already computed costs zero inference. It is cached
 *   whether or not the gate glows: the gate withholds the light, not the cutout.
 * - **The hint row** (`cutout_hint`, one small row per viewed photo) answers "has this photo
 *   glowed, ever" across restarts and holds the statistics the 200-photo calibration exports.
 *   No alpha here.
 *
 * Neither touches the thumbnail cache: the grid never pays for the viewer's hint, and evicting a
 * thumbnail can never invalidate a mask.
 *
 * **Not a vector-space citizen.** `cutout_hint` has no `space` column and no store identity; a
 * semantic-space migration or `SPACE_UNDO` must not clear it. The hint is keyed only by the photo,
 * its revision and the matte producer.
 */
@Inject
@SingleIn(AppScope::class)
class CutoutHintStore(
    context: Context,
    private val hints: CutoutHintDao,
    private val search: SearchDao,
    settings: SettingsStore,
) : CutoutHintRepository {
    override val modelVersion: String = MatteProducer.ORMBG

    private val json = Json { ignoreUnknownKeys = true }

    val masks: CutoutMaskStore =
        CutoutMaskStore(
            root = File(context.cacheDir, CutoutMaskStore.DIRECTORY),
            model = MatteProducer.ORMBG,
        )

    val audit: CutoutHintAudit =
        CutoutHintAudit(
            dir = File(context.cacheDir, CutoutHintAudit.DIRECTORY),
            enabled = { settings.observe(SettingKeys.LabsCutoutGlow).value },
        )

    /** Called on viewer entry: creates the directory and trims it to the cap. Blocking. */
    override fun open() = masks.open()

    /** `onTrimMemory`: the mask cache is the only thing the viewer owns. */
    override fun onTrimMemory() = masks.prune()

    override fun cachedMask(id: MediaId, revision: Long): CachedMask? = masks.read(id, revision)

    override fun cacheMask(mask: CachedMask) = masks.write(mask)

    override suspend fun hint(id: MediaId, revision: Long): HintRecord? =
        hints
            .byKey(id.value, revision, MatteProducer.ORMBG)
            ?.let { HintRecord(glowedAt = it.glowedAt, verdict = it.verdict) }

    /** Records the gate result. The mask is already cached by the caller. */
    override suspend fun record(
        id: MediaId,
        revision: Long,
        stats: GateStats,
        verdict: Verdict,
    ) {
        hints.put(
            CutoutHintEntity(
                mediaId = id.value,
                revision = revision,
                model = MatteProducer.ORMBG,
                verdict = encodeVerdict(verdict),
                features = json.encodeToString(StatsDto.of(stats)),
                glowedAt = null,
                createdAt = System.currentTimeMillis(),
            )
        )
    }

    /** Written when the glow **starts**, so a viewer closed mid-animation still counts as shown. */
    override suspend fun markGlowed(id: MediaId, revision: Long, at: Long) =
        hints.markGlowed(id.value, revision, MatteProducer.ORMBG, at)

    /** `hint.lifted`: the first successful lift retires the hint for the whole library. */
    override suspend fun isRetired(): Boolean = search.kv(RETIRED_KEY) == "1"

    override suspend fun retire() {
        search.putKv(KvEntity(RETIRED_KEY, "1"))
    }

    /** True when a committed Documents label exists for this revision. */
    suspend fun isDocument(id: MediaId, revision: Long): Boolean =
        hints.documentRevision(id.value) == revision

    /** The cheap pre-inference veto; builds [HintFacts] from the catalog and the item. */
    override suspend fun facts(item: MediaItem): HintFacts =
        HintFacts(
            video = item.kind != MediaKind.Image,
            document = isDocument(item.id, item.revision),
            screenshot = looksLikeScreenshot(item),
            widthPx = item.widthPx,
            heightPx = item.heightPx,
        )

    override suspend fun recordAudit(
        id: MediaId,
        revision: Long,
        stats: GateStats,
        verdict: Verdict,
        computedMask: Boolean,
        gateMillis: Int,
        maskMillis: Int,
        source: String,
    ) {
        // File append, never on the main thread.
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            audit.record(
                CutoutHintAudit.entry(
                    mediaId = id.value,
                    revision = revision,
                    model = MatteProducer.ORMBG,
                    stats = stats,
                    verdict = verdict,
                    computedMask = computedMask,
                    glowWithheld = !computedMask || verdict is Verdict.Silent,
                    gateMillis = gateMillis,
                    maskMillis = maskMillis,
                    source = source,
                )
            )
        }
    }

    override fun label(mediaId: MediaId, honest: Boolean) = audit.label(mediaId.value, honest)

    override fun calibration(): AuditSummary? = audit.summary()

    /** Calibration export, newest first. The DB rows already contain the statistics. */
    suspend fun calibrationRows(limit: Int = 500): List<CutoutHintEntity> = hints.recent(limit)

    /**
     * The screenshot veto, cheapest first: a `Screenshots` folder or a screenshot-shaped name is
     * direct; a PNG at display resolution with no camera EXIF signal is the second half of the
     * spec's "2 of 4" rule. EXIF flags are not in [MediaItem], so PNG + display-size is what we can
     * prove here; the gate is the backstop for the rest.
     */
    private fun looksLikeScreenshot(item: MediaItem): Boolean {
        val path = (item.relativePath ?: "") + "/" + item.displayName
        if (path.contains("screenshot", ignoreCase = true)) return true
        val png = item.mimeType.equals("image/png", ignoreCase = true)
        val displaySized =
            item.widthPx in DISPLAY_SHORT_SIDE_MIN..DISPLAY_LONG_SIDE_MAX &&
                item.heightPx in DISPLAY_SHORT_SIDE_MIN..DISPLAY_LONG_SIDE_MAX
        return png && displaySized
    }

    @Serializable
    private data class StatsDto(
        val ambiguous: Float,
        val area: Float,
        val border: Float,
        val component: Float,
        val large: Int,
        val spanX: Float,
        val spanY: Float,
        val aspect: Float,
    ) {
        companion object {
            fun of(s: GateStats) =
                StatsDto(
                    ambiguous = s.ambiguousFraction,
                    area = s.areaFraction,
                    border = s.borderContact,
                    component = s.largestComponentShare,
                    large = s.largeComponents,
                    spanX = s.bboxSpanX,
                    spanY = s.bboxSpanY,
                    aspect = s.frameAspect,
                )
        }
    }

    companion object {
        const val RETIRED_KEY: String = "cutout.hint.lifted"
        const val VERDICT_GLOW: String = CutoutMaskStore.VERDICT_GLOW
        private const val DISPLAY_SHORT_SIDE_MIN = 240
        private const val DISPLAY_LONG_SIDE_MAX = 2600

        fun encodeVerdict(v: Verdict): String = CutoutMaskStore.encodeVerdict(v)
    }
}
