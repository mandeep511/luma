package app.luma.feature.editor.video

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.compose.runtime.Immutable
import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.common.Outcome
import app.luma.core.data.MediaRepository
import app.luma.core.data.api.EditRepository
import app.luma.core.data.ml.MlGateway
import app.luma.core.model.MediaId
import app.luma.core.model.MediaKind
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import java.io.IOException
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToLong
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Everything the trim UI needs about one video, measured from the file. */
@Immutable
data class VideoSourceInfo(
    val id: MediaId,
    val uri: String,
    val displayName: String,
    val mimeType: String,
    val durationMs: Long,
    val widthPx: Int,
    val heightPx: Int,
    val rotationDegrees: Int,
    val frameStepMs: Long,
    val hasAudio: Boolean,
    val relativePath: String?,
    val dateTakenMillis: Long?,
    val fingerprint: String,
)

/**
 * Source access for the video editor. The real implementation reads the catalog, MediaStore
 * metadata and the file header. Filmstrip frames are decoded off the main thread and bounded by
 * [count]; the caller owns and recycles the returned bitmaps.
 */
interface VideoEditorSource {
    suspend fun info(id: MediaId): VideoSourceInfo?

    suspend fun filmstrip(
        info: VideoSourceInfo,
        count: Int,
        widthPx: Int,
        heightPx: Int,
    ): List<Bitmap?>
}

@Immutable
data class VideoMomentSuggestion(
    val startMs: Long,
    val endMs: Long,
    /** Average frame-to-frame luma change inside the window, 0..1. Not a model confidence. */
    val motionScore: Float,
    val sampledFrames: Int,
)

sealed interface VideoMomentResult {
    data class Found(val suggestion: VideoMomentSuggestion) : VideoMomentResult

    /** Measured, but no window was clearly more active than the rest. */
    data object None : VideoMomentResult

    data class Failed(val reason: String) : VideoMomentResult
}

/**
 * Finds a plausible trim range from real frame data: the window with the strongest sustained
 * frame-to-frame change. It is deliberately not labelled as a model result; the UI says it was
 * measured from the clip's own frames.
 */
interface VideoMomentAnalyzer {
    suspend fun analyze(info: VideoSourceInfo): VideoMomentResult
}

/** Pure math shared by the analyzer and its tests. */
object VideoMomentMath {
    data class MotionSample(
        val timeMs: Long,
        val score: Float,
        val activity: Float = score,
        val group: Int = 0,
    )

    /** Below this a clip is effectively static and a suggestion would be invented. */
    const val MinMotionScore = 0.03f

    /** The best window must also be clearly above the clip's median activity. */
    const val MinLeadOverMedian = 0.012f

    /**
     * Picks the strongest sustained-motion window, or null when the clip has no clear moment.
     * Windows are one quarter of the clip, clamped to [minWindowMs]..[maxWindowMs].
     */
    fun suggestion(
        samples: List<MotionSample>,
        durationMs: Long,
        minWindowMs: Long = 2_500L,
        maxWindowMs: Long = 12_000L,
    ): VideoMomentSuggestion? {
        if (samples.size < 3 || durationMs < 1_500L) return null
        val window =
            (durationMs / 4L).coerceIn(minWindowMs, maxWindowMs).coerceAtMost(durationMs)
        if (window >= durationMs) return null
        val sorted = samples.sortedBy { it.timeMs }
        val median = sorted.map { it.activity }.sorted()[sorted.size / 2]
        var bestRank = -1f
        var best: VideoMomentSuggestion? = null
        for (sample in sorted) {
            val start = (sample.timeMs - window / 2).coerceIn(0L, durationMs - window)
            var motion = 0f
            var activity = 0f
            var peak = 0f
            var n = 0
            for (s in sorted) {
                if (s.group != sample.group || s.timeMs !in start..start + window) continue
                motion += s.score
                activity += s.activity
                peak = maxOf(peak, s.activity)
                n++
            }
            // A single hard edit can dominate the average. Require supporting motion even
            // with the largest change removed, then give sustained activity twice its weight.
            if (n < 2) continue
            val support = (activity - peak) / (n - 1)
            if (support < MinMotionScore || support < median + MinLeadOverMedian) continue
            val rank = (activity / n + 2f * support) / 3f
            if (rank <= bestRank) continue
            bestRank = rank
            val snapped = start / 100L * 100L
            best = VideoMomentSuggestion(snapped, snapped + window, motion / n, sorted.size)
        }
        return best?.takeIf { window >= VideoEdit.MinSelectionMs }
    }

    /** Mean absolute luma difference, normalized to 0..1. Allocation-free. */
    fun frameDifference(previous: IntArray, current: IntArray): Float {
        val n = min(previous.size, current.size)
        if (n == 0) return 0f
        var sum = 0.0
        for (i in 0 until n) {
            val a = previous[i]
            val b = current[i]
            val la =
                (((a shr 16) and 0xFF) * 77 + ((a shr 8) and 0xFF) * 150 + (a and 0xFF) * 29) shr
                    8
            val lb =
                (((b shr 16) and 0xFF) * 77 + ((b shr 8) and 0xFF) * 150 + (b and 0xFF) * 29) shr
                    8
            sum += abs(la - lb)
        }
        return (sum / n / 255.0).toFloat()
    }
}

/** Catalog + MediaStore metadata, with a measured frame step and audio presence. */
@Inject
@ContributesBinding(AppScope::class)
class MediaStoreVideoSource(
    private val context: Context,
    private val media: MediaRepository,
    private val edits: EditRepository,
    @Dispatcher(LumaDispatcher.IO) private val io: CoroutineDispatcher,
) : VideoEditorSource {
    override suspend fun info(id: MediaId): VideoSourceInfo? {
        val item = media.item(id) ?: return null
        if (item.kind != MediaKind.Video) return null
        val fingerprint =
            when (val f = edits.sourceFingerprint(id)) {
                is Outcome.Success -> f.value
                is Outcome.Failure ->
                    "rev:${item.revision}|${item.sizeBytes}|${item.dateModifiedMillis}"
            }
        return withContext(io) {
            try {
                val uri = Uri.parse(item.uri)
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(context, uri)
                    val duration =
                        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                            ?.toLongOrNull()
                            ?: item.durationMillis
                            ?: 0L
                    if (duration <= 0L) return@withContext null
                    var rotation =
                        retriever
                            .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                            ?.toIntOrNull()
                            ?: item.orientationDegrees
                    var width =
                        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                            ?.toIntOrNull()
                            ?: item.widthPx
                    var height =
                        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                            ?.toIntOrNull()
                            ?: item.heightPx
                    var hasAudio =
                        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) ==
                            "yes"
                    var frameRate = 0f
                    val extractor = MediaExtractor()
                    try {
                        extractor.setDataSource(context, uri, null)
                        for (i in 0 until extractor.trackCount) {
                            val format = extractor.getTrackFormat(i)
                            val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                            if (mime.startsWith("video/")) {
                                if (format.containsKey(MediaFormat.KEY_ROTATION)) {
                                    rotation = format.getInteger(MediaFormat.KEY_ROTATION)
                                }
                                if (format.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                                    frameRate =
                                        runCatching { format.getFloat(MediaFormat.KEY_FRAME_RATE) }
                                            .getOrElse {
                                                runCatching {
                                                        format.getInteger(
                                                            MediaFormat.KEY_FRAME_RATE
                                                        )
                                                            .toFloat()
                                                    }
                                                    .getOrDefault(0f)
                                            }
                                }
                            } else if (mime.startsWith("audio/")) {
                                hasAudio = true
                            }
                        }
                    } catch (e: IOException) {
                        // The retriever metadata above is still enough to trim.
                    } catch (e: RuntimeException) {
                        // Same: a missing track table must not hide an otherwise readable clip.
                    } finally {
                        extractor.release()
                    }
                    if (rotation % 180 != 0) {
                        val t = width
                        width = height
                        height = t
                    }
                    val step =
                        if (frameRate > 1f && frameRate < 240f)
                            (1_000.0 / frameRate).roundToLong().coerceIn(8L, 1_000L)
                        else VideoEdit.DefaultFrameStepMs
                    VideoSourceInfo(
                        id = id,
                        uri = item.uri,
                        displayName = item.displayName,
                        mimeType = item.mimeType,
                        durationMs = duration,
                        widthPx = width,
                        heightPx = height,
                        rotationDegrees = rotation,
                        frameStepMs = step,
                        hasAudio = hasAudio,
                        relativePath = item.relativePath,
                        dateTakenMillis = item.dateTakenMillis,
                        fingerprint = fingerprint,
                    )
                } finally {
                    retriever.release()
                }
            } catch (e: IOException) {
                null
            } catch (e: SecurityException) {
                null
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: RuntimeException) {
                null
            }
        }
    }

    override suspend fun filmstrip(
        info: VideoSourceInfo,
        count: Int,
        widthPx: Int,
        heightPx: Int,
    ): List<Bitmap?> =
        withContext(io) {
            val n = count.coerceIn(1, 16)
            val out = ArrayList<Bitmap?>(n)
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, Uri.parse(info.uri))
                for (i in 0 until n) {
                    ensureActive()
                    val timeMs =
                        (info.durationMs * (i + 0.5) / n)
                            .toLong()
                            .coerceIn(0L, (info.durationMs - 1L).coerceAtLeast(0L))
                    out +=
                        runCatching {
                                retriever.getScaledFrameAtTime(
                                    timeMs * 1_000L,
                                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                                    widthPx,
                                    heightPx,
                                )
                            }
                            .getOrNull()
                }
            } catch (e: IOException) {
                return@withContext emptyList()
            } catch (e: SecurityException) {
                return@withContext emptyList()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: RuntimeException) {
                return@withContext emptyList()
            } finally {
                retriever.release()
            }
            out
        }
}

/** Samples real frames at a bounded rate and scores frame-to-frame change. */
@Inject
@ContributesBinding(AppScope::class)
class MediaStoreVideoMomentAnalyzer(
    private val context: Context,
    @Dispatcher(LumaDispatcher.IO) private val io: CoroutineDispatcher,
    private val ml: MlGateway,
) : VideoMomentAnalyzer {
    override suspend fun analyze(info: VideoSourceInfo): VideoMomentResult =
        withContext(io) {
            if (info.durationMs <= 2_500L) return@withContext VideoMomentResult.None
            decoder.withLock {
                // Observe the scheduler without changing the user's pause or consent state.
                val state =
                    withTimeoutOrNull(100L) {
                        // Scheduler telemetry is optional. A disconnected runtime must not
                        // prevent a local, model-free measurement.
                        ml.runtime
                            .catch { error ->
                                if (error !is IOException) {
                                    throw error
                                }
                            }
                            .firstOrNull()
                    }
                ensureActive()
                val plan = momentPlan(info.durationMs, state)
                try {
                    val retriever = MediaMetadataRetriever()
                    try {
                        retriever.setDataSource(context, Uri.parse(info.uri))
                        analyzeFrames(plan, info.durationMs) { timeMs, pixels ->
                            val frame =
                                retriever.getScaledFrameAtTime(
                                    timeMs * 1_000L,
                                    MediaMetadataRetriever.OPTION_CLOSEST,
                                    SAMPLE_SIZE,
                                    SAMPLE_SIZE,
                                ) ?: return@analyzeFrames 0
                            try {
                                ensureActive()
                                // Android preserves aspect ratio. Read only the returned area.
                                frame.getPixels(
                                    pixels,
                                    0,
                                    frame.width,
                                    0,
                                    0,
                                    frame.width,
                                    frame.height,
                                )
                                frame.width * frame.height
                            } finally {
                                frame.recycle()
                            }
                        }
                    } finally {
                        retriever.release()
                    }
                } catch (e: IOException) {
                    VideoMomentResult.Failed("This clip's frames can't be read.")
                } catch (e: SecurityException) {
                    VideoMomentResult.Failed("Gallery no longer has access.")
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: RuntimeException) {
                    VideoMomentResult.Failed("This clip's frames can't be read.")
                }
            }
        }

    private companion object {
        val decoder = Mutex()
    }
}
