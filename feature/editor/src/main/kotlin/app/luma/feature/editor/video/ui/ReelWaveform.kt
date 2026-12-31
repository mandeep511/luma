package app.luma.feature.editor.video.ui

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.editor.video.ReelMusic
import java.nio.ByteOrder
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private val waveformIo = Dispatchers.IO.limitedParallelism(1)

@Composable
internal fun ReelWaveform(track: ReelMusic, level: () -> Int = { track.level }) {
    val context = LocalContext.current.applicationContext
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val spanMs = track.durationMs.coerceAtMost(30_000)
    var peaks by remember(track.uri) { mutableStateOf<IntArray?>(null) }
    LaunchedEffect(lifecycle, track.uri) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            if (peaks == null) {
                peaks =
                    try {
                        withTimeoutOrNull(8000) {
                            withContext(waveformIo) {
                                decodePeaks(context, Uri.parse(track.uri), spanMs)
                            }
                        } ?: IntArray(0)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        IntArray(0)
                    }
            }
        }
    }
    val data = peaks
    LumaText(
        when {
            data == null -> "Reading audio…"
            data.isEmpty() -> "Waveform unavailable. Play the reel to check the sound."
            else -> "Mix over source · 0:00 – ${VideoTimelineMath.precise(spanMs)}"
        },
        style = LumaTheme.typography.caption,
        color = LumaTheme.colors.contentSecondary,
        modifier = Modifier.padding(horizontal = 16.dp),
    )
    if (data == null || data.isEmpty()) return
    val accent = LumaTheme.colors.accent
    Canvas(Modifier.fillMaxWidth().height(42.dp).padding(horizontal = 16.dp)) {
        val gain = level() / 100f
        val source = accent.copy(alpha = 0.24f)
        val step = size.width / data.size
        data.forEachIndexed { index, peak ->
            val x = (index + 0.5f) * step
            val h = (peak / 32768f * center.y).coerceAtLeast(1f)
            drawLine(source, Offset(x, center.y - h), Offset(x, center.y + h), step * 0.7f)
            val mixed = (h * gain).coerceAtLeast(1f)
            drawLine(accent, Offset(x, center.y - mixed), Offset(x, center.y + mixed), step * 0.7f)
        }
    }
}

/** Stream one codec buffer at a time. Never retain PCM or allocate from a file-provided size. */
internal suspend fun decodePeaks(context: Context, uri: Uri, spanMs: Long): IntArray {
    val source = MediaExtractor()
    try {
        source.setDataSource(context, uri, null)
        val index =
            (0 until source.trackCount.coerceAtMost(16)).first {
                source.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") ==
                    true
            }
        source.selectTrack(index)
        val format = source.getTrackFormat(index)
        val codec =
            MediaCodec.createDecoderByType(requireNotNull(format.getString(MediaFormat.KEY_MIME)))
        try {
            codec.configure(format, null, null, 0)
            codec.start()
            return readPeaks(source, codec, spanMs * 1000)
        } finally {
            codec.release()
        }
    } finally {
        source.release()
    }
}

private suspend fun readPeaks(source: MediaExtractor, codec: MediaCodec, spanUs: Long): IntArray {
    val peaks = IntArray(96)
    val info = MediaCodec.BufferInfo()
    // AAC encoder priming may have a negative timestamp. Only the track index proves EOF.
    val origin = source.sampleTime
    var draining = false
    var rate = 0
    var channels = 0
    var read = 0
    repeat(12_000) {
        currentCoroutineContext().ensureActive()
        if (!draining) {
            val slot = codec.dequeueInputBuffer(1000)
            if (slot >= 0) {
                val pts = source.sampleTime
                val count =
                    if (source.sampleTrackIndex < 0 || pts - origin >= spanUs) -1
                    else source.readSampleData(requireNotNull(codec.getInputBuffer(slot)), 0)
                if (count < 0) {
                    codec.queueInputBuffer(slot, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    draining = true
                } else {
                    codec.queueInputBuffer(slot, 0, count, pts - origin, 0)
                    source.advance()
                }
            }
        }
        val slot = codec.dequeueOutputBuffer(info, 1000)
        if (slot == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
            val pcm = codec.outputFormat
            require(
                !pcm.containsKey(MediaFormat.KEY_PCM_ENCODING) ||
                    pcm.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_16BIT
            )
            rate = pcm.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            channels = pcm.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            require(rate in 1..192000 && channels in 1..8)
        } else if (slot >= 0) {
            try {
                if (info.size > 0) {
                    require(rate > 0 && info.size <= 1_048_576)
                    val pcm =
                        requireNotNull(codec.getOutputBuffer(slot)).order(ByteOrder.nativeOrder())
                    val start = info.presentationTimeUs.coerceIn(0, spanUs)
                    val frames = info.size / (2 * channels)
                    read += frames * channels
                    require(read <= 12_000_000)
                    for (frame in 0 until frames) {
                        val time = start + frame * 1_000_000L / rate
                        if (time >= spanUs) break
                        val bin = (time * peaks.size / spanUs).toInt()
                        repeat(channels) { peaks[bin] = maxOf(peaks[bin], abs(pcm.short.toInt())) }
                    }
                }
            } finally {
                codec.releaseOutputBuffer(slot, false)
            }
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                require(read > 0)
                return peaks
            }
        }
    }
    error("Audio decode budget exhausted")
}
