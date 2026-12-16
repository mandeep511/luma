package app.luma.feature.editor.video

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.StatFs
import android.os.SystemClock
import android.provider.MediaStore
import androidx.compose.runtime.Immutable
import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.common.LumaError
import app.luma.core.common.Outcome
import app.luma.core.data.MediaRepository
import app.luma.core.data.api.ExportEvent
import app.luma.core.model.ExportedCopy
import app.luma.core.model.MediaId
import app.luma.core.model.Progress
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.ByteBuffer
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.max
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext

/** One requested trim. [startMs] is inclusive, [endMs] exclusive. */
@Immutable
data class VideoExportRequest(
    val startMs: Long,
    val endMs: Long,
    val muted: Boolean,
    /** Clockwise rotation to write into the container's orientation hint (0/90/180/270). */
    val rotationDelta: Int = 0,
    val treatment: VideoTreatment = VideoTreatment(),
)

enum class VideoContainer(
    val mimeType: String,
    val extension: String,
) {
    Mp4("video/mp4", "mp4"),
    Webm("video/webm", "webm"),
}

internal fun VideoContainer.muxerFormat(): Int =
    when (this) {
        VideoContainer.Mp4 -> MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
        VideoContainer.Webm -> MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM
    }

/**
 * What the exporter actually measured. [actualStartMs] is the nearest sync sample at or before the
 * requested in point; a stream copy cannot start mid-GOP without re-encoding. The UI shows that
 * shift instead of pretending the cut is frame-exact.
 */
@Immutable
data class VideoTrimPlan(
    val sourceId: MediaId,
    val requestedStartMs: Long,
    val requestedEndMs: Long,
    val actualStartMs: Long,
    val endMs: Long,
    val container: VideoContainer,
    val displayName: String,
    val hasAudio: Boolean,
    val audioIncluded: Boolean,
    val estimatedBytes: Long?,
    val rotationDegrees: Int,
    val widthPx: Int,
    val heightPx: Int,
    /**
     * Free bytes on the destination volume, measured with StatFs when the plan is made. Null when
     * the volume cannot be measured; the sheet then says nothing rather than inventing a number.
     */
    val availableBytes: Long? = null,
    val treatment: VideoTreatment = VideoTreatment(),
    val sourceDurationMs: Long = requestedEndMs,
) {
    val keyframeShiftMs: Long
        get() = (requestedStartMs - actualStartMs).coerceAtLeast(0L)

    val durationMs: Long
        get() = treatment.playbackDuration(endMs - actualStartMs) + treatment.reel.extraMs

    /** How much more space the estimated copy needs, or null when it should fit. */
    val storageShortfallBytes: Long?
        get() {
            val estimate = estimatedBytes ?: return null
            val available = availableBytes ?: return null
            return (estimate - available).takeIf { it > 0L }
        }
}

interface VideoExporter {
    /** Real keyframe/container/audio facts for the export sheet. Main-safe. */
    suspend fun plan(id: MediaId, request: VideoExportRequest): Outcome<VideoTrimPlan>

    /** Cold; cancelling the collector deletes the pending MediaStore row. */
    fun export(id: MediaId, request: VideoExportRequest): Flow<ExportEvent>

    /** Removes pending rows left by a process death during an earlier export. Main-safe. */
    suspend fun cleanupStalePending()
}

/** Pure rules shared by the export sheet, the exporter and tests. */
object VideoExportMath {
    /** Container orientation hint: source rotation plus the editor's quarter turns, 0..359. */
    fun orientationHint(sourceRotation: Int, rotationDelta: Int): Int =
        VideoEdit.normalizeRotation(sourceRotation + rotationDelta)

    fun containerFor(videoMime: String?, audioMime: String?): VideoContainer {
        val v = videoMime.orEmpty().lowercase()
        val a = audioMime.orEmpty().lowercase()
        val webmVideo = v.contains("vp8") || v.contains("vp9") || v.contains("av01")
        val webmAudio = a.isEmpty() || a.contains("vorbis") || a.contains("opus")
        return if (webmVideo && webmAudio) VideoContainer.Webm else VideoContainer.Mp4
    }

    fun displayName(sourceName: String, container: VideoContainer): String {
        val base = sourceName.substringBeforeLast('.').ifBlank { "Clip" }.take(120)
        return "$base-trim.${container.extension}"
    }

    fun estimateBytes(totalBitrateBitsPerSecond: Int?, durationMs: Long): Long? {
        if (totalBitrateBitsPerSecond == null || totalBitrateBitsPerSecond <= 0) return null
        if (durationMs <= 0L) return null
        return totalBitrateBitsPerSecond.toLong() / 8L * durationMs / 1_000L
    }

    /**
     * A hard ceiling for the stream copy: three times the bitrate estimate, never below 32 MiB. A
     * sample reader that stops advancing would otherwise write until the disk is full; the copy
     * loop checks its own timeline first, and this is the second, size-based net.
     */
    fun maxOutputBytes(estimatedBytes: Long?): Long {
        val estimate = estimatedBytes?.takeIf { it > 0L } ?: return 1L shl 30 // 1 GiB unmeasured
        return (estimate * 3L).coerceAtLeast(32L * 1024 * 1024)
    }

    fun relativePath(source: String?): String {
        val p = source?.trim().orEmpty()
        return if (p.isEmpty()) "Movies/Gallery/" else p.trimEnd('/') + "/"
    }

    fun progressFraction(sampleTimeUs: Long, startUs: Long, endUs: Long): Float {
        val span = (endUs - startUs).coerceAtLeast(1L)
        return ((sampleTimeUs - startUs).toFloat() / span).coerceIn(0f, 1f)
    }
}

/**
 * Stream-copy exporter: MediaExtractor reads the source tracks and MediaMuxer writes a new MP4 or
 * WebM into a pending MediaStore row. There is no re-encode, so the cut starts at the nearest sync
 * sample; the sheet says so. Cancellation or any failure deletes the pending row, and validation
 * re-opens the row before it is published, so a "Done" means a real, playable file.
 */
@Inject
@ContributesBinding(AppScope::class)
class PlatformVideoExporter(
    private val context: Context,
    private val media: MediaRepository,
    @Dispatcher(LumaDispatcher.IO) private val io: CoroutineDispatcher,
) : VideoExporter {
    override suspend fun plan(id: MediaId, request: VideoExportRequest): Outcome<VideoTrimPlan> =
        withContext(io) {
            val item = media.item(id) ?: return@withContext Outcome.Failure(LumaError.NotFound)
            try {
                Outcome.Success(
                    probe(
                        id = id,
                        uri = item.uri,
                        displayName = item.displayName,
                        catalogDurationMs = item.durationMillis,
                        request = request,
                    )
                )
            } catch (e: FileNotFoundException) {
                Outcome.Failure(LumaError.SourceUnavailable)
            } catch (e: SecurityException) {
                Outcome.Failure(LumaError.AccessRevoked)
            } catch (e: IOException) {
                Outcome.Failure(LumaError.Io(e.message))
            } catch (e: RuntimeException) {
                Outcome.Failure(LumaError.Io("This clip's format can't be trimmed on this device."))
            }
        }

    override fun export(
        id: MediaId,
        request: VideoExportRequest,
    ): Flow<ExportEvent> = channelFlow { exportInto(id, request) }.buffer(1).flowOn(io)

    override suspend fun cleanupStalePending() {
        withContext(io) {
            VideoStoreWriter(context).cleanupStalePending()
            removeAbandonedRenders(context.cacheDir, System.currentTimeMillis())
        }
    }

    private suspend fun ProducerScope<ExportEvent>.exportInto(
        id: MediaId,
        request: VideoExportRequest,
    ) {
        var lastSent = 0L
        fun progress(percent: Int, force: Boolean = false) {
            val now = SystemClock.uptimeMillis()
            if (!force && now - lastSent < PROGRESS_INTERVAL_MS) return
            lastSent = now
            trySend(ExportEvent.Running(Progress(percent.toLong(), 100)))
        }
        progress(0, force = true)
        val item = media.item(id)
        if (item == null) {
            send(ExportEvent.Failed(LumaError.NotFound))
            return
        }
        val writer = VideoStoreWriter(context)
        var pending: Uri? = null
        var published = false
        var muxer: MediaMuxer? = null
        var pfd: ParcelFileDescriptor? = null
        var videoExtractor: MediaExtractor? = null
        var audioExtractor: MediaExtractor? = null
        var started = false
        try {
            val plan =
                probe(
                    id = id,
                    uri = item.uri,
                    displayName = item.displayName,
                    catalogDurationMs = item.durationMillis,
                    request = request,
                )
            progress(5, force = true)
            val pendingUri = writer.insertPending(plan, item.relativePath, item.dateTakenMillis)
            pending = pendingUri
            if (request.treatment.requiresRender) {
                renderSelection(context, item.uri, request, plan, pendingUri) { percent ->
                    progress(5 + percent * 74 / 100)
                }
            } else {
                val opened =
                    writer.openFd(pendingUri)
                        ?: throw IOException("Can't open the copy for writing")
                pfd = opened
                val mux = MediaMuxer(opened.fileDescriptor, plan.container.muxerFormat())
                muxer = mux
                mux.setOrientationHint(plan.rotationDegrees)
                val source = Uri.parse(item.uri)
                val videoSource = MediaExtractor().also { it.setDataSource(context, source, null) }
                videoExtractor = videoSource
                val videoIndex = findTrack(videoSource, "video/")
                if (videoIndex < 0) throw IOException("This file has no video track.")
                val videoFormat = videoSource.getTrackFormat(videoIndex)
                val audioIndex = if (plan.audioIncluded) findTrack(videoSource, "audio/") else -1
                val audioFormat =
                    if (audioIndex >= 0) videoSource.getTrackFormat(audioIndex) else null
                val audioSource =
                    if (audioIndex >= 0) {
                        MediaExtractor().also {
                            it.setDataSource(context, source, null)
                            audioExtractor = it
                        }
                    } else null
                val startUs = plan.actualStartMs * 1_000L
                val endUs = plan.endMs * 1_000L
                val videoReader =
                    TrackReader(
                        extractor = videoSource,
                        trackIndex = videoIndex,
                        bufferSize = trackBufferSize(videoFormat, 8 shl 20),
                        startUs = startUs,
                        endUs = endUs,
                        seekMode = MediaExtractor.SEEK_TO_PREVIOUS_SYNC,
                    )
                var hasVideo = videoReader.advance()
                if (!hasVideo) throw IOException("The selection has no frames to keep.")
                val audioReader =
                    if (audioFormat != null && audioSource != null)
                        TrackReader(
                            extractor = audioSource,
                            trackIndex = audioIndex,
                            bufferSize = trackBufferSize(audioFormat, 1 shl 20),
                            startUs = startUs,
                            endUs = endUs,
                            seekMode = MediaExtractor.SEEK_TO_CLOSEST_SYNC,
                        )
                    else null
                var hasAudio = audioReader?.advance() == true
                val videoOut = mux.addTrack(videoFormat)
                val audioOut =
                    if (audioReader != null && hasAudio && audioFormat != null)
                        mux.addTrack(audioFormat)
                    else -1
                mux.start()
                started = true
                var wrote = false
                var lastVideoUs = Long.MIN_VALUE
                var lastVideoSize = -1
                var repeats = 0
                var writtenBytes = 0L
                val byteCap = VideoExportMath.maxOutputBytes(plan.estimatedBytes)
                while (hasVideo || hasAudio) {
                    currentCoroutineContext().ensureActive()
                    val takeVideo =
                        hasVideo &&
                            (!hasAudio ||
                                audioReader == null ||
                                videoReader.timeUs <= audioReader.timeUs)
                    if (takeVideo) {
                        // A stuck reader returns the very same sample forever; a valid stream may
                        // move
                        // its presentation time backwards (B-frames), so time order alone is not a
                        // progress signal. Eight identical samples in a row is a stuck reader.
                        if (
                            videoReader.timeUs == lastVideoUs &&
                                videoReader.sampleSize == lastVideoSize
                        ) {
                            repeats++
                            if (repeats > 8) {
                                throw IOException("The clip's samples aren't advancing.")
                            }
                        } else {
                            repeats = 0
                            lastVideoUs = videoReader.timeUs
                            lastVideoSize = videoReader.sampleSize
                        }
                        writtenBytes += videoReader.sampleSize
                        videoReader.write(mux, videoOut)
                        wrote = true
                        progress(
                            (5 +
                                    VideoExportMath.progressFraction(
                                        videoReader.timeUs,
                                        startUs,
                                        endUs,
                                    ) * 75f)
                                .toInt()
                        )
                        hasVideo = videoReader.advance()
                    } else if (hasAudio && audioReader != null && audioOut >= 0) {
                        writtenBytes += audioReader.sampleSize
                        audioReader.write(mux, audioOut)
                        wrote = true
                        hasAudio = audioReader.advance()
                    } else {
                        break
                    }
                    if (writtenBytes > byteCap) {
                        throw IOException(
                            "The copy grew past its expected size; the source may be corrupt."
                        )
                    }
                }
                if (!wrote) throw IOException("The selection has no frames to keep.")
                mux.stop()
                started = false
                mux.release()
                muxer = null
                opened.close()
                pfd = null
                videoSource.release()
                videoExtractor = null
                audioSource?.release()
                audioExtractor = null
            }
            progress(80, force = true)
            if (!writer.validate(pendingUri, plan)) {
                throw IOException("The exported copy didn't check out")
            }
            currentCoroutineContext().ensureActive()
            progress(95, force = true)
            val sizeBytes = writer.publish(pendingUri)
            published = true
            send(
                ExportEvent.Done(
                    ExportedCopy(
                        sourceMediaId = id,
                        uri = pendingUri.toString(),
                        displayName = plan.displayName,
                        widthPx = plan.widthPx,
                        heightPx = plan.heightPx,
                        sizeBytes = sizeBytes,
                    )
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: OutOfMemoryError) {
            send(ExportEvent.Failed(LumaError.Io("Not enough memory to trim this clip.")))
        } catch (e: FileNotFoundException) {
            send(ExportEvent.Failed(LumaError.SourceUnavailable))
        } catch (e: SecurityException) {
            send(ExportEvent.Failed(LumaError.AccessRevoked))
        } catch (e: IOException) {
            val noSpace = e.message?.let { "ENOSPC" in it || "No space" in it } == true
            send(ExportEvent.Failed(if (noSpace) LumaError.NoSpace else LumaError.Io(e.message)))
        } catch (e: IllegalStateException) {
            send(
                ExportEvent.Failed(
                    LumaError.Io("This clip's codec can't be copied on this device.")
                )
            )
        } catch (e: IllegalArgumentException) {
            send(
                ExportEvent.Failed(
                    LumaError.Io("This clip's codec can't be copied on this device.")
                )
            )
        } finally {
            if (started) runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            runCatching { videoExtractor?.release() }
            runCatching { audioExtractor?.release() }
            runCatching { pfd?.close() }
            val uri = pending
            if (uri != null && !published) withContext(NonCancellable) { writer.delete(uri) }
        }
    }

    /**
     * Reads track facts and the first sync sample. Called on IO. Throws IOException for a missing
     * track or an empty selection; the caller maps it to a user-readable failure.
     */
    private fun probe(
        id: MediaId,
        uri: String,
        displayName: String,
        catalogDurationMs: Long?,
        request: VideoExportRequest,
    ): VideoTrimPlan {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, Uri.parse(uri), null)
            val videoIndex = findTrack(extractor, "video/")
            if (videoIndex < 0) throw IOException("This file has no video track.")
            val videoFormat = extractor.getTrackFormat(videoIndex)
            val videoMime = videoFormat.getString(MediaFormat.KEY_MIME)
            val audioIndex = findTrack(extractor, "audio/")
            val audioFormat = if (audioIndex >= 0) extractor.getTrackFormat(audioIndex) else null
            val audioMime = audioFormat?.getString(MediaFormat.KEY_MIME)
            val durationMs =
                durationOf(videoFormat)
                    ?: catalogDurationMs
                    ?: throw IOException("The clip's duration isn't readable.")
            extractor.selectTrack(videoIndex)
            extractor.seekTo(
                request.startMs.coerceAtLeast(0L) * 1_000L,
                MediaExtractor.SEEK_TO_PREVIOUS_SYNC,
            )
            var firstUs = extractor.sampleTime
            if (firstUs < 0L && extractor.advance()) firstUs = extractor.sampleTime
            if (firstUs < 0L) throw IOException("The clip has no frame at that point.")
            val actualStartMs =
                if (request.treatment.requiresRender) request.startMs
                else (firstUs / 1_000L).coerceAtLeast(0L)
            if (actualStartMs > request.startMs + 50L) {
                throw IOException("The clip's keyframes can't be read at that point.")
            }
            val minEnd = (actualStartMs + VideoEdit.MinSelectionMs).coerceAtMost(durationMs)
            val endMs = request.endMs.coerceIn(0L, durationMs).coerceAtLeast(minEnd)
            if (endMs - actualStartMs < VideoEdit.MinSelectionMs) {
                throw IOException("The nearest keyframe is after the out point.")
            }
            val container =
                if (request.treatment.requiresRender) VideoContainer.Mp4
                else VideoExportMath.containerFor(videoMime, audioMime)
            val bitrate = bitrateOf(videoFormat) + (audioFormat?.let(::bitrateOf) ?: 0)
            val sourceRotation = rotationOf(videoFormat)
            // Display dimensions include the source rotation. The renderer receives only
            // the user's delta because Media3 already applies the source orientation.
            val rotation = VideoExportMath.orientationHint(sourceRotation, request.rotationDelta)
            var width =
                if (videoFormat.containsKey(MediaFormat.KEY_WIDTH))
                    videoFormat.getInteger(MediaFormat.KEY_WIDTH)
                else 0
            var height =
                if (videoFormat.containsKey(MediaFormat.KEY_HEIGHT))
                    videoFormat.getInteger(MediaFormat.KEY_HEIGHT)
                else 0
            if (rotation % 180 != 0) {
                val t = width
                width = height
                height = t
            }
            val (outputWidth, outputHeight) = request.treatment.dimensions(width, height)
            return VideoTrimPlan(
                sourceId = id,
                requestedStartMs = request.startMs,
                requestedEndMs = request.endMs,
                actualStartMs = actualStartMs,
                endMs = endMs,
                container = container,
                displayName =
                    if (request.treatment.requiresRender)
                        displayName.substringBeforeLast('.').ifBlank { "Clip" }.take(120) +
                            "-edit.mp4"
                    else VideoExportMath.displayName(displayName, container),
                hasAudio = audioIndex >= 0,
                audioIncluded =
                    request.treatment.reel.music != null ||
                        request.treatment.reel.clipAudio(audioIndex >= 0, request.muted),
                sourceDurationMs = durationMs,
                estimatedBytes =
                    if (request.treatment.requiresRender) null
                    else
                        VideoExportMath.estimateBytes(
                            bitrate.takeIf { it > 0 },
                            endMs - actualStartMs,
                        ),
                rotationDegrees = rotation,
                widthPx = outputWidth,
                heightPx = outputHeight,
                availableBytes = freeBytes(),
                treatment = request.treatment,
            )
        } finally {
            extractor.release()
        }
    }

    /**
     * Free space on the same volume MediaStore will write to. The app-specific external directory
     * is the closest path this process can stat without a broad storage permission; a failed stat
     * returns null and the sheet stays quiet instead of guessing.
     */
    private fun freeBytes(): Long? = runCatching {
        val dir = context.getExternalFilesDir(null) ?: context.filesDir
        StatFs(dir.absolutePath).availableBytes
    }
        .getOrNull()
        ?.takeIf { it > 0L }

    private fun findTrack(extractor: MediaExtractor, prefix: String): Int {
        for (i in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME).orEmpty()
            if (mime.startsWith(prefix)) return i
        }
        return -1
    }

    private fun durationOf(format: MediaFormat): Long? =
        if (format.containsKey(MediaFormat.KEY_DURATION))
            (format.getLong(MediaFormat.KEY_DURATION) / 1_000L).takeIf { it > 0L }
        else null

    private fun bitrateOf(format: MediaFormat): Int =
        if (format.containsKey(MediaFormat.KEY_BIT_RATE))
            format.getInteger(MediaFormat.KEY_BIT_RATE)
        else 0

    private fun rotationOf(format: MediaFormat): Int =
        if (format.containsKey(MediaFormat.KEY_ROTATION))
            format.getInteger(MediaFormat.KEY_ROTATION)
        else 0

    private fun trackBufferSize(format: MediaFormat, fallback: Int): Int {
        val declared =
            if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE))
                format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE)
            else 0
        return max(fallback, declared * 2).coerceIn(1 shl 20, 32 shl 20)
    }

    /**
     * One track's current sample. [advance] skips samples before the cut and stops at the out
     * point; [write] writes the current sample with a timeline starting at zero.
     */
    private class TrackReader(
        private val extractor: MediaExtractor,
        trackIndex: Int,
        bufferSize: Int,
        private val startUs: Long,
        private val endUs: Long,
        seekMode: Int,
    ) {
        private val buffer: ByteBuffer = ByteBuffer.allocateDirect(bufferSize)
        private val info = MediaCodec.BufferInfo()
        var timeUs: Long = -1L
            private set

        private var size: Int = 0
        private var flags: Int = 0

        init {
            extractor.selectTrack(trackIndex)
            extractor.seekTo(startUs, seekMode)
        }

        fun advance(): Boolean {
            while (true) {
                val t = extractor.sampleTime
                if (t < 0L) return false
                if (t >= endUs) return false
                if (t < startUs) {
                    if (!extractor.advance()) return false
                    continue
                }
                buffer.clear()
                val n = extractor.readSampleData(buffer, 0)
                if (n < 0) return false
                timeUs = t
                size = n
                flags = extractor.sampleFlags
                // Move past the sample just read. Without this the next call re-reads the same
                // frame and the mux loop writes it forever (a 3-second clip produced 3 GB before
                // the cancel path ran). The caller's timeline guard is the second line of defence.
                extractor.advance()
                return true
            }
        }

        /** Bytes of the sample held for [write]; the copy loop uses it for the runaway guard. */
        val sampleSize: Int
            get() = size

        fun write(muxer: MediaMuxer, outTrack: Int) {
            buffer.position(0)
            buffer.limit(size)
            info.set(0, size, timeUs - startUs, flags)
            muxer.writeSampleData(outTrack, buffer, info)
        }
    }

    private companion object {
        const val PROGRESS_INTERVAL_MS = 250L
    }
}

/**
 * MediaStore side of a video export: pending row, direct file descriptor for MediaMuxer, validate,
 * publish, or delete on failure. Blocking; call on IO.
 */
private class VideoStoreWriter(private val context: Context) {
    private val resolver
        get() = context.contentResolver

    fun insertPending(
        plan: VideoTrimPlan,
        relativePath: String?,
        dateTakenMillis: Long?,
    ): Uri {
        val collection = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        fun values(path: String) =
            ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, plan.displayName)
                put(MediaStore.MediaColumns.MIME_TYPE, plan.container.mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, path)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
                if (dateTakenMillis != null) {
                    put(MediaStore.Video.VideoColumns.DATE_TAKEN, dateTakenMillis)
                }
            }
        val preferred = VideoExportMath.relativePath(relativePath)
        try {
            resolver.insert(collection, values(preferred))?.let {
                return it
            }
        } catch (e: IllegalArgumentException) {
            // Not a valid primary directory for videos: fall through to the default.
        }
        return resolver.insert(collection, values(FALLBACK_PATH))
            ?: throw IOException("MediaStore refused the copy")
    }

    fun openFd(uri: Uri): ParcelFileDescriptor? = resolver.openFileDescriptor(uri, "rw")

    fun publish(uri: Uri): Long {
        val size = resolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: -1L
        val values = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
        if (resolver.update(uri, values, null, null) <= 0) {
            throw IOException("Couldn't publish the copy")
        }
        return size
    }

    fun delete(uri: Uri) {
        runCatching { resolver.delete(uri, null, null) }
    }

    /** Re-opens the pending copy and checks it has a video track and a plausible duration. */
    fun validate(uri: Uri, plan: VideoTrimPlan): Boolean = runCatching {
        val pfd = resolver.openFileDescriptor(uri, "r") ?: return@runCatching false
        pfd.use { descriptor ->
            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(descriptor.fileDescriptor)
                var videos = 0
                var audios = 0
                var durationUs = -1L
                for (i in 0 until extractor.trackCount) {
                    val format = extractor.getTrackFormat(i)
                    val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                    if (mime.startsWith("video/")) videos++
                    if (mime.startsWith("audio/")) audios++
                    if (format.containsKey(MediaFormat.KEY_DURATION)) {
                        durationUs = max(durationUs, format.getLong(MediaFormat.KEY_DURATION))
                    }
                }
                val hasVideo = videos > 0
                val hasExpectedAudio = if (plan.audioIncluded) audios > 0 else audios == 0
                val durationOk =
                    if (plan.treatment.requiresRender)
                        kotlin.math.abs(durationUs - plan.durationMs * 1000L) <= 250_000L &&
                            durationUs > 0
                    else durationUs <= 0L || durationUs >= plan.durationMs * 500L
                hasVideo && hasExpectedAudio && durationOk
            } finally {
                extractor.release()
            }
        }
    }
        .getOrDefault(false)

    /**
     * Pending rows are invisible to the gallery but can survive a process death. Delete our own
     * pending video rows older than an hour; only this app's pending rows are selected.
     */
    fun cleanupStalePending() {
        runCatching {
            val collection =
                MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val projection =
                arrayOf(
                    MediaStore.MediaColumns._ID,
                    MediaStore.MediaColumns.DATE_ADDED,
                )
            val selection =
                "${MediaStore.MediaColumns.IS_PENDING}=1 AND " +
                    "${MediaStore.MediaColumns.OWNER_PACKAGE_NAME}=?"
            val args = arrayOf(context.packageName)
            val cutoff = System.currentTimeMillis() / 1_000L - STALE_PENDING_SECONDS
            resolver.query(collection, projection, selection, args, null)?.use { c ->
                val idCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val dateCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
                while (c.moveToNext()) {
                    val added = c.getLong(dateCol)
                    if (added in 1..cutoff) {
                        resolver.delete(
                            ContentUris.withAppendedId(collection, c.getLong(idCol)),
                            null,
                            null,
                        )
                    }
                }
            }
        }
    }

    private companion object {
        const val FALLBACK_PATH = "Movies/Gallery/"
        const val STALE_PENDING_SECONDS = 60L * 60L
    }
}
