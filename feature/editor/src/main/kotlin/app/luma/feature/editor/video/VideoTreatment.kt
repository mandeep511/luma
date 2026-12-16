package app.luma.feature.editor.video

import android.content.Context
import android.net.Uri
import android.text.SpannableString
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.SpeedParameters
import androidx.media3.common.audio.DefaultGainProvider
import androidx.media3.common.audio.GainProcessor
import androidx.media3.common.audio.SpeedProvider
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.effect.RgbAdjustment
import androidx.media3.effect.RgbFilter
import androidx.media3.effect.RgbMatrix
import androidx.media3.effect.ScaleAndRotateTransformation
import androidx.media3.effect.StaticOverlaySettings
import androidx.media3.effect.TextOverlay
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import java.io.File
import java.io.IOException
import kotlin.math.roundToLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

@Serializable
enum class ClipLook {
    Original,
    Warm,
    Cool,
    Mono,
}

@Serializable
enum class ClipCrop(val ratio: Float) {
    Original(0f),
    Reel(9f / 16),
    Square(1f),
    Wide(16f / 9),
}

@Serializable
enum class TitlePosition(val anchor: Float) {
    Top(.64f),
    Middle(0f),
    Lower(-.58f),
}

@Serializable
data class VideoTreatment(
    val precise: Boolean = false,
    val mirror: Boolean = false,
    val look: ClipLook = ClipLook.Original,
    val speed: Float = 1f,
    val crop: ClipCrop = ClipCrop.Original,
    val title: String = "",
    val fadeIn: Boolean = false,
    val fadeOut: Boolean = false,
    val level: Int = 100,
    val titlePosition: TitlePosition = TitlePosition.Lower,
    val captions: List<VideoCaption> = emptyList(),
    val reel: Reel = Reel(),
    val motion: List<MotionKey> = emptyList(),
) {
    init {
        require(validMotion(motion))
        require(validCaptionTrack(captions))
        require(speed in speeds && title.length <= 40 && level in 1..100)
    }

    val changesPicture: Boolean
        get() =
            motion.isNotEmpty() ||
                captions.isNotEmpty() ||
                mirror ||
                look != ClipLook.Original ||
                crop != ClipCrop.Original ||
                title.isNotEmpty()

    val requiresRender: Boolean
        get() = precise || needsProcessing

    val needsProcessing: Boolean
        get() =
            reel.active ||
                speed != 1f ||
                changesPicture ||
                fadeIn ||
                fadeOut ||
                level != 100

    /** Muting bypasses gain processing, but unmuting restores the user's mix. */
    fun forOutput(muted: Boolean) = if (muted && level != 100) copy(level = 100) else this

    fun withTitle(value: String) =
        if (value.isBlank()) copy(title = "", titlePosition = TitlePosition.Lower)
        else copy(title = value.trim())

    /** Half a second at each selected edge, shortened symmetrically on tiny selections. */
    fun brightnessAt(elapsedMs: Long, durationMs: Long): Float {
        val length = minOf(500L, durationMs / 2).coerceAtLeast(1L)
        val start = if (fadeIn) elapsedMs else length
        val end = if (fadeOut) durationMs - elapsedMs else length
        val t = minOf(start, end).coerceIn(0L, length).toFloat() / length
        return t * t * (3f - 2f * t)
    }

    fun samePicture(other: VideoTreatment): Boolean =
        mirror == other.mirror &&
            look == other.look &&
            crop == other.crop &&
            title == other.title &&
            titlePosition == other.titlePosition &&
            motion == other.motion &&
            captions == other.captions

    fun playbackDuration(ms: Long) = (ms.coerceAtLeast(0) / speed.toDouble()).roundToLong()

    fun dimensions(w: Int, h: Int): Pair<Int, Int> {
        if (crop == ClipCrop.Original || w <= 0 || h <= 0) return w to h
        return minOf(w, (h * crop.ratio).toInt()) to minOf(h, (w / crop.ratio).toInt())
    }

    companion object {
        val speeds = listOf(0.5f, 0.75f, 1f, 1.5f, 2f)
    }
}

/** Same order for the preview and the saved copy. Text stays readable after mirroring. */
@androidx.annotation.OptIn(UnstableApi::class)
internal fun VideoTreatment.effects(
    rotation: Int,
    width: Int,
    height: Int,
    sourceStart: Long = 0L,
    rate: Float = 1f,
): List<Effect> = buildList {
    if (rotation != 0)
        add(ScaleAndRotateTransformation.Builder().setRotationDegrees(-rotation.toFloat()).build())
    if (mirror) add(ScaleAndRotateTransformation.Builder().setScale(-1f, 1f).build())
    if (crop != ClipCrop.Original) {
        add(
            Presentation.createForAspectRatio(
                crop.ratio,
                Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP,
            )
        )
    }
    when (look) {
        ClipLook.Original -> Unit
        ClipLook.Warm -> add(RgbAdjustment.Builder().setRedScale(1.08f).setBlueScale(.90f).build())
        ClipLook.Cool -> add(RgbAdjustment.Builder().setRedScale(.91f).setBlueScale(1.08f).build())
        ClipLook.Mono -> add(RgbFilter.createGrayscaleFilter())
    }
    if (motion.isNotEmpty()) add(motionEffect(motion, sourceStart, rate))
    if (captions.isNotEmpty()) add(captionEffect(captions, width, height, sourceStart, rate))
    if (title.isNotEmpty()) {
        val text = SpannableString("  $title  ")
        text.setSpan(ForegroundColorSpan(0xffffffff.toInt()), 0, text.length, 0)
        text.setSpan(BackgroundColorSpan(0xc0000000.toInt()), 0, text.length, 0)
        val paint =
            android.graphics.Paint().apply { textSize = TextOverlay.TEXT_SIZE_PIXELS.toFloat() }
        val scale =
            minOf(
                width * .84f / paint.measureText(text.toString()),
                height * .055f / paint.textSize,
            )
        val settings =
            StaticOverlaySettings.Builder()
                .setBackgroundFrameAnchor(0f, titlePosition.anchor)
                .setScale(scale, scale)
                .build()
        add(OverlayEffect(listOf(TextOverlay.createStaticTextOverlay(text, settings))))
    }
}

/** The encoder supplies output timestamps. Reuse one matrix on its GL thread. */
@androidx.annotation.OptIn(UnstableApi::class)
private class ClipFade(private val treatment: VideoTreatment, private val durationMs: Long) :
    RgbMatrix {
    private val matrix = FloatArray(16).apply { this[15] = 1f }

    override fun getMatrix(presentationTimeUs: Long, useHdr: Boolean): FloatArray {
        val v = treatment.brightnessAt(presentationTimeUs / 1000, durationMs)
        // The shader operates in linear light.
        val scale = v * v
        matrix[0] = scale
        matrix[5] = scale
        matrix[10] = scale
        return matrix
    }
}

/** Shared by on-demand project playback and export. No clip is rendered to an intermediate. */
@androidx.annotation.OptIn(UnstableApi::class, androidx.media3.common.util.ExperimentalApi::class)
internal fun videoComposition(
    source: String,
    request: VideoExportRequest,
    durationMs: Long,
    hasAudio: Boolean,
    width: Int,
    height: Int,
): Composition {
    val t = request.treatment
    val reel = t.reel
    val primary = ReelClip(source, "", durationMs, hasAudio, request.startMs, request.endMs)
    val clips = reel.clips.toMutableList().apply { add(reel.primaryIndex, primary) }
    fun gain(level: Int) =
        if (level == 100) emptyList()
        else listOf(GainProcessor(DefaultGainProvider.Builder(level / 100f).build()))
    val items = clips.mapIndexed { index, clip ->
        val main = index == reel.primaryIndex
        val range =
            MediaItem.ClippingConfiguration.Builder()
                .setStartPositionMs(clip.startMs)
                .setEndPositionMs(clip.endMs)
                .build()
        val media = MediaItem.Builder().setUri(clip.uri).setClippingConfiguration(range).build()
        val treatment = if (main) t else VideoTreatment()
        val fade =
            treatment.copy(
                fadeIn = treatment.fadeIn || (reel.dip && index > 0),
                fadeOut = treatment.fadeOut || (reel.dip && index < clips.lastIndex),
            )
        val picture =
            buildList<Effect> {
                if (main)
                    addAll(
                        t.effects(request.rotationDelta, width, height, request.startMs, t.speed)
                    )
                if (clips.size > 1)
                    add(
                        Presentation.createForWidthAndHeight(
                            width,
                            height,
                            Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP,
                        )
                    )
                if (fade.fadeIn || fade.fadeOut)
                    add(ClipFade(fade, treatment.playbackDuration(clip.endMs - clip.startMs)))
            }
        val edited =
            EditedMediaItem.Builder(media)
                .setDurationUs(clip.durationMs * 1000)
                .setRemoveAudio(request.muted)
                .setEffects(
                    Effects(
                        if (!request.muted && clip.hasAudio) gain(t.level) else emptyList(),
                        picture,
                    )
                )
        if (treatment.speed != 1f) {
            edited.setSpeed(
                SpeedParameters(
                    object : SpeedProvider {
                        override fun getSpeed(timeUs: Long) = treatment.speed

                        override fun getNextSpeedChangeTimeUs(timeUs: Long) = C.TIME_UNSET
                    },
                    true,
                )
            )
        }
        edited.build()
    }
    val pictures =
        if (reel.clipAudio(hasAudio, request.muted))
            EditedMediaItemSequence.withAudioAndVideoFrom(items)
        else EditedMediaItemSequence.withVideoFrom(items)
    val music = reel.music ?: return Composition.Builder(pictures).build()
    val projectMs = t.playbackDuration(request.endMs - request.startMs) + reel.extraMs
    val musicItem =
        MediaItem.Builder()
            .setUri(music.uri)
            .apply {
                if (!music.loop && music.durationMs > projectMs)
                    setClippingConfiguration(
                        MediaItem.ClippingConfiguration.Builder()
                            .setEndPositionMs(projectMs)
                            .build()
                    )
            }
            .build()
    val bed =
        EditedMediaItem.Builder(musicItem)
            .setDurationUs(music.durationMs * 1000)
            .setRemoveVideo(true)
            .setEffects(Effects(gain(music.level), emptyList()))
            .build()
    val track =
        EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO))
            .addItem(bed)
            .setIsLooping(music.loop)
            .build()
    return Composition.Builder(pictures, track).build()
}

private const val RENDER_PREFIX = "gallery-render-"

/** Only our staging files, never the source or a published copy. Called on IO at editor entry. */
internal fun removeAbandonedRenders(cache: File, now: Long) {
    val cutoff = now - 24L * 60 * 60 * 1000
    cache
        .listFiles { _, name -> name.startsWith(RENDER_PREFIX) && name.endsWith(".mp4") }
        ?.forEach { file ->
            if (file.isFile && file.lastModified() in 1..cutoff) file.delete()
        }
}

@androidx.annotation.OptIn(UnstableApi::class, androidx.media3.common.util.ExperimentalApi::class)
internal suspend fun renderSelection(
    context: Context,
    source: String,
    request: VideoExportRequest,
    plan: VideoTrimPlan,
    destination: Uri,
    progress: (Int) -> Unit,
) {
    val temp = File.createTempFile(RENDER_PREFIX, ".mp4", context.cacheDir)
    try {
        withContext(Dispatchers.Main.immediate) {
            val result = CompletableDeferred<Unit>()
            val transformer =
                Transformer.Builder(context)
                    .setVideoMimeType(MimeTypes.VIDEO_H264)
                    .setAudioMimeType(MimeTypes.AUDIO_AAC)
                    .addListener(
                        object : Transformer.Listener {
                            override fun onCompleted(
                                composition: Composition,
                                exportResult: ExportResult,
                            ) {
                                result.complete(Unit)
                            }

                            override fun onError(
                                composition: Composition,
                                exportResult: ExportResult,
                                exportException: ExportException,
                            ) {
                                result.completeExceptionally(
                                    IOException(
                                        "Can't render this clip. Try the original format or a shorter selection.",
                                        exportException,
                                    )
                                )
                            }
                        }
                    )
                    .build()
            val composition =
                videoComposition(
                    source,
                    request,
                    plan.sourceDurationMs,
                    plan.hasAudio,
                    plan.widthPx,
                    plan.heightPx,
                )
            try {
                transformer.start(composition, temp.absolutePath)
                val holder = ProgressHolder()
                while (!result.isCompleted) {
                    delay(120)
                    if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE)
                        progress(holder.progress)
                }
                result.await()
            } finally {
                if (!result.isCompleted) transformer.cancel()
            }
        }
        val stream =
            context.contentResolver.openOutputStream(destination, "w")
                ?: throw IOException("Can't write the rendered copy.")
        stream.use { output ->
            temp.inputStream().use { input ->
                val buffer = ByteArray(256 * 1024)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = input.read(buffer)
                    if (read < 0) break
                    output.write(buffer, 0, read)
                }
            }
        }
    } finally {
        temp.delete()
    }
}
