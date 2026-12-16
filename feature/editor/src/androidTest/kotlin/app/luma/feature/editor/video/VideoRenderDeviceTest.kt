package app.luma.feature.editor.video

import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import app.luma.core.model.MediaId
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoRenderDeviceTest {
    @Test
    fun waveformAcceptsAacWithNegativePrimingTime() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val source = File.createTempFile("waveform-", ".m4a", context.cacheDir)
        try {
            instrumentation.context.assets.open("primed-tone.m4a").use { input ->
                source.outputStream().use { input.copyTo(it) }
            }
            val peaks = app.luma.feature.editor.video.ui.decodePeaks(context, Uri.fromFile(source), 2000L)
            assertEquals(96, peaks.size)
            assertTrue(peaks.count { it > 0 } >= 90)
        } finally {
            source.delete()
        }
    }

    @androidx.annotation.OptIn(
        androidx.media3.common.util.ExperimentalApi::class,
        androidx.media3.common.util.UnstableApi::class,
    )
    @Test
    fun reelPlayerSeeksAcrossTheCutWithLoopedMusic() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val source = File.createTempFile("preview-", ".mp4", context.cacheDir)
        try {
            instrumentation.context.assets.open("editor-pattern.mp4").use { input ->
                source.outputStream().use { input.copyTo(it) }
            }
            val uri = Uri.fromFile(source).toString()
            val reel = Reel(
                listOf(ReelClip(uri, "A", 3000, true, 100, 2100)), 1,
                ReelMusic(uri, "Tone", 25, 3000), dip = true
            )
            val request = VideoExportRequest(500, 2500, false, treatment = VideoTreatment(reel = reel))
            kotlinx.coroutines.withContext(Dispatchers.Main) {
                val player = androidx.media3.transformer.CompositionPlayer.Builder(context).build()
                try {
                    player.setComposition(videoComposition(uri, request, 3000, true, 320, 240))
                    player.prepare()
                    player.seekTo(3200)
                    withTimeout(25000) {
                        while (player.playbackState != androidx.media3.common.Player.STATE_READY) {
                            player.playerError?.let { throw it }
                            kotlinx.coroutines.delay(40)
                        }
                    }
                    assertEquals(4000L, player.duration)
                    assertEquals(3200L, player.currentPosition)
                } finally {
                    player.release()
                }
            }
        } finally {
            source.delete()
        }
    }

    @Test
    fun playerCanScrubThenActivateEffectsAndUndoThem() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val file = File.createTempFile("scrub-", ".mp4", context.cacheDir)
        try {
            instrumentation.context.assets.open("editor-pattern.mp4").use { input ->
                file.outputStream().use { input.copyTo(it) }
            }
            val info =
                VideoSourceInfo(
                    MediaId(1),
                    Uri.fromFile(file).toString(),
                    file.name,
                    "video/mp4",
                    3000L,
                    320,
                    240,
                    0,
                    42L,
                    true,
                    null,
                    null,
                    "pattern",
                )
            kotlinx.coroutines.withContext(Dispatchers.Main) {
                val controller = app.luma.feature.editor.video.ui.VideoPlayerController(context)
                suspend fun waitReady() {
                    withTimeout(20_000) {
                        while (
                            controller.surfacePlayer?.playbackState !=
                                androidx.media3.common.Player.STATE_READY
                        ) {
                            check(!controller.hasError)
                            kotlinx.coroutines.delay(25)
                        }
                    }
                }
                try {
                    controller.updateTreatment(info, VideoTreatment(), 0)
                    controller.bind(info, true, 0L, 3000L)
                    waitReady()
                    controller.beginScrub()
                    repeat(120) { controller.seekTo(it * 10L) }
                    controller.finishScrub(1250)
                    assertEquals(1250L, controller.positionMs)
                    waitReady()
                    controller.updateTreatment(
                        info,
                        VideoTreatment(look = ClipLook.Mono, speed = .5f),
                        90,
                    )
                    waitReady()
                    assertEquals(.5f, controller.surfacePlayer!!.playbackParameters.speed, .001f)
                    controller.updateTreatment(info, VideoTreatment(), 0)
                    waitReady()
                    assertEquals(1f, controller.surfacePlayer!!.playbackParameters.speed, .001f)
                    assertTrue(!controller.hasError)
                } finally {
                    controller.release()
                }
            }
        } finally {
            file.delete()
        }
    }

    // Three seconds of FFmpeg testsrc2 at 320x240, 24 fps, GOP 72, plus a sine tone.
    @Test
    fun renderBetweenKeyframesAndReopen() =
        runBlocking(Dispatchers.IO) {
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            val context = instrumentation.targetContext
            val source = File.createTempFile("pattern-", ".mp4", context.cacheDir)
            val out = File.createTempFile("output-", ".mp4", context.cacheDir)
            try {
                instrumentation.context.assets.open("editor-pattern.mp4").use { input ->
                    source.outputStream().use { input.copyTo(it) }
                }
                val variants =
                    listOf(
                        VideoTreatment(precise = true),
                        VideoTreatment(
                            mirror = true,
                            crop = ClipCrop.Square,
                            look = ClipLook.Mono,
                            title = "Field notes",
                            speed = .5f,
                        ),
                        VideoTreatment(speed = 2f, look = ClipLook.Warm),
                        VideoTreatment(fadeIn = true, fadeOut = true),
                        VideoTreatment(
                            level = 25,
                            title = "Test",
                            titlePosition = TitlePosition.Top,
                        ),
                        VideoTreatment(
                            captions = listOf(VideoCaption("Morning", 550, 1500)),
                            reel =
                                Reel(
                                    clips =
                                        listOf(
                                            ReelClip(
                                                Uri.fromFile(source).toString(),
                                                "Second",
                                                3000,
                                                true,
                                                500,
                                                2400,
                                            )
                                        ),
                                    music =
                                        ReelMusic(
                                            Uri.fromFile(source).toString(),
                                            "Tone",
                                            25,
                                            3000,
                                        ),
                                    dip = true,
                                ),
                        ),
                    )
                for ((index, treatment) in variants.withIndex()) {
                    val muted = index == 2
                    val width = if (index == 1) 240 else 320
                    val request = VideoExportRequest(500, 2500, muted, treatment = treatment)
                    val plan =
                        VideoTrimPlan(
                            MediaId(1),
                            500,
                            2500,
                            500,
                            2500,
                            VideoContainer.Mp4,
                            out.name,
                            true,
                            !muted,
                            null,
                            0,
                            width,
                            240,
                            treatment = treatment,
                            sourceDurationMs = 3000,
                        )
                    withTimeout(90_000) {
                        renderSelection(
                            context,
                            Uri.fromFile(source).toString(),
                            request,
                            plan,
                            Uri.fromFile(out),
                        ) {}
                    }
                    val reader = MediaMetadataRetriever()
                    try {
                        reader.setDataSource(out.absolutePath)
                        val duration =
                            reader
                                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!
                                .toLong()
                        assertTrue(
                            "duration $duration for $treatment",
                            kotlin.math.abs(duration - plan.durationMs) < 180,
                        )
                        assertEquals(
                            !muted,
                            reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) ==
                                "yes",
                        )
                        val image =
                            checkNotNull(
                                reader.getFrameAtTime(
                                    100_000,
                                    MediaMetadataRetriever.OPTION_CLOSEST,
                                )
                            )
                        assertEquals(width, image.width)
                        assertEquals(240, image.height)
                        if (treatment.level == 25) {
                            val ratio = peak(out) / peak(source).toDouble()
                            assertTrue(
                                "Expected quarter volume, measured $ratio",
                                ratio in 0.18..0.32,
                            )
                        }
                        if (index == 0) {
                            val original = MediaMetadataRetriever()
                            try {
                                original.setDataSource(source.absolutePath)
                                val expected =
                                    checkNotNull(
                                        original.getFrameAtTime(
                                            600_000,
                                            MediaMetadataRetriever.OPTION_CLOSEST,
                                        )
                                    )
                                val early =
                                    checkNotNull(
                                        original.getFrameAtTime(
                                            100_000,
                                            MediaMetadataRetriever.OPTION_CLOSEST,
                                        )
                                    )
                                assertTrue(
                                    "Precise cut included the preceding keyframe",
                                    distance(image, expected) < distance(image, early),
                                )
                                expected.recycle()
                                early.recycle()
                            } finally {
                                original.release()
                            }
                        }
                        if (treatment.fadeIn) {
                            val middle =
                                checkNotNull(
                                    reader.getFrameAtTime(
                                        1_000_000,
                                        MediaMetadataRetriever.OPTION_CLOSEST,
                                    )
                                )
                            val end =
                                checkNotNull(
                                    reader.getFrameAtTime(
                                        1_900_000,
                                        MediaMetadataRetriever.OPTION_CLOSEST,
                                    )
                                )
                            assertTrue(
                                "Start should fade in",
                                brightness(image) < brightness(middle) / 2,
                            )
                            assertTrue(
                                "End should fade out",
                                brightness(end) < brightness(middle) / 2,
                            )
                            middle.recycle()
                            end.recycle()
                        }
                        if (index == 1) {
                            val pixel = image.getPixel(80, 60)
                            assertTrue(
                                kotlin.math.abs(
                                    android.graphics.Color.red(pixel) -
                                        android.graphics.Color.blue(pixel)
                                ) < 12
                            )
                        }
                        image.recycle()
                    } finally {
                        reader.release()
                    }
                }
            } finally {
                source.delete()
                out.delete()
            }
        }

    // The fixture is a constant sine tone. Decode past AAC priming and compare PCM amplitudes.
    private fun peak(file: File): Int {
        val extractor = android.media.MediaExtractor()
        try {
            extractor.setDataSource(file.path)
            val track =
                (0 until extractor.trackCount).first {
                    extractor
                        .getTrackFormat(it)
                        .getString(android.media.MediaFormat.KEY_MIME)!!
                        .startsWith("audio/")
                }
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val decoder =
                android.media.MediaCodec.createDecoderByType(
                    format.getString(android.media.MediaFormat.KEY_MIME)!!
                )
            try {
                decoder.configure(format, null, null, 0)
                decoder.start()
                val info = android.media.MediaCodec.BufferInfo()
                repeat(100) {
                    val input = decoder.dequeueInputBuffer(10_000)
                    if (input >= 0) {
                        val size = extractor.readSampleData(decoder.getInputBuffer(input)!!, 0)
                        check(size > 0)
                        decoder.queueInputBuffer(input, 0, size, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                    val output = decoder.dequeueOutputBuffer(info, 10_000)
                    if (output >= 0) {
                        var peak = 0
                        if (info.presentationTimeUs >= 200_000 && info.size > 0) {
                            val samples =
                                decoder
                                    .getOutputBuffer(output)!!
                                    .order(java.nio.ByteOrder.nativeOrder())
                                    .asShortBuffer()
                            while (samples.hasRemaining()) peak =
                                maxOf(peak, kotlin.math.abs(samples.get().toInt()))
                        }
                        decoder.releaseOutputBuffer(output, false)
                        if (peak > 0) return peak
                    }
                }
                error("No decoded audio")
            } finally {
                decoder.release()
            }
        } finally {
            extractor.release()
        }
    }

    private fun brightness(frame: android.graphics.Bitmap) = distance(frame, null)

    private fun distance(frame: android.graphics.Bitmap, other: android.graphics.Bitmap?): Long {
        var total = 0L
        for (y in 0 until frame.height step 6) for (x in 0 until frame.width step 6) {
            val a = frame.getPixel(x, y)
            val b = other?.getPixel(x, y) ?: 0
            for (shift in 0..16 step 8) {
                total += kotlin.math.abs(((a shr shift) and 255) - ((b shr shift) and 255))
            }
        }
        return total
    }
}
