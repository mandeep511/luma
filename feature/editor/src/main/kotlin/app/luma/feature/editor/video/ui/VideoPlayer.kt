package app.luma.feature.editor.video.ui

import android.content.Context
import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import app.luma.feature.editor.video.VideoSourceInfo
import app.luma.feature.editor.video.VideoTreatment
import app.luma.feature.editor.video.effects

/**
 * One ExoPlayer for the trim preview. The clip is loaded once; the trim range is enforced in
 * [updatePosition] rather than with a clipping configuration, so dragging a handle never reloads or
 * resets the decoder. Audio focus follows the mute state, so a muted preview does not duck music.
 */
@Stable
@OptIn(UnstableApi::class)
class VideoPlayerController internal constructor(private val context: Context) {
    private var exo: ExoPlayer? = null
    private var loadedUri: String? = null

    /** The player for [PlayerSurface]; null until the first bind. */
    internal var surfacePlayer: Player? by mutableStateOf(null)
        private set

    var isPlaying: Boolean by mutableStateOf(false)
        private set

    var isBuffering: Boolean by mutableStateOf(false)
        private set

    var hasError: Boolean by mutableStateOf(false)
        private set

    var hasFirstFrame: Boolean by mutableStateOf(false)
        private set

    var durationMs: Long by mutableLongStateOf(0L)
        private set

    private val gain: Float
        get() = (lastTreatment?.level ?: 100) / 100f

    private var mutedState: Boolean by mutableStateOf(false)

    /**
     * One public setter: a `var isMuted` with a private setter still compiles to `setMuted(Z)V`,
     * which clashes with an explicit `setMuted(...)` on the JVM.
     */
    var isMuted: Boolean
        get() = mutedState
        set(value) {
            if (mutedState == value) return
            mutedState = value
            exo?.let {
                it.volume = if (value) 0f else gain
                it.setAudioAttributes(MEDIA_AUDIO, /* handleAudioFocus= */ !value)
            }
        }

    /** Playhead in ms. Read in draw and by the 4 Hz text; never in composition per frame. */
    var positionMs: Long by mutableLongStateOf(0L)
        private set

    var loopSelection: Boolean = true

    private var rangeStartMs: Long = 0L
    private var rangeEndMs: Long = Long.MAX_VALUE

    private val listener =
        object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
                if (!playing && !scrubbing)
                    positionMs = exo?.currentPosition?.coerceAtLeast(0L) ?: positionMs
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                val p = exo ?: return
                // At the natural end the frame clock stops before updatePosition can loop.
                if (
                    playbackState == Player.STATE_ENDED &&
                        p.playWhenReady &&
                        loopSelection &&
                        !scrubbing
                ) {
                    seekTo(rangeStartMs)
                }
                if (playbackState == Player.STATE_READY) {
                    val d = p.duration
                    if (d != C.TIME_UNSET && d > 0L) durationMs = d
                    hasError = false
                }
                isBuffering = p.playWhenReady && playbackState == Player.STATE_BUFFERING
            }

            override fun onRenderedFirstFrame() {
                hasFirstFrame = true
            }

            override fun onPlayerError(error: PlaybackException) {
                hasError = true
                isPlaying = false
                isBuffering = false
            }
        }

    private fun obtain(): ExoPlayer =
        exo
            ?: ExoPlayer.Builder(context)
                .setAudioAttributes(MEDIA_AUDIO, /* handleAudioFocus= */ !isMuted)
                .setHandleAudioBecomingNoisy(true)
                .setSeekBackIncrementMs(FRAME_SEEK_MS)
                .setSeekForwardIncrementMs(FRAME_SEEK_MS)
                .setLoadControl(
                    DefaultLoadControl.Builder()
                        .setBufferDurationsMs(4_000, 15_000, 500, 1_000)
                        .build()
                )
                .build()
                .also { player ->
                    player.volume = if (isMuted) 0f else gain
                    player.addListener(listener)
                    exo = player
                    surfacePlayer = player
                }

    private var lastTreatment: VideoTreatment? = null
    private var lastRotation = 0

    private var effectsEnabled = false

    fun updateTreatment(info: VideoSourceInfo, treatment: VideoTreatment, rotation: Int) {
        val previous = lastTreatment
        val sameSource = loadedUri == info.uri
        if (sameSource && previous == treatment && lastRotation == rotation) return
        val player = obtain()
        if (previous?.speed != treatment.speed) player.setPlaybackSpeed(treatment.speed)
        val changed =
            !sameSource || lastRotation != rotation || previous?.samePicture(treatment) != true
        if (changed && (effectsEnabled || treatment.changesPicture || rotation != 0)) {
            // Keep the direct decoder surface for ordinary trim, sound and speed sessions.
            // Media3 needs its first effect list before prepare. Restart only on that first edit.
            val prepareAgain = sameSource && !effectsEnabled
            val position = player.currentPosition
            if (prepareAgain) player.stop()
            val w = VideoPreviewMath.displayWidth(info.widthPx, info.heightPx, rotation)
            val h = VideoPreviewMath.displayHeight(info.widthPx, info.heightPx, rotation)
            val (width, height) = treatment.dimensions(w, h)
            player.setVideoEffects(treatment.effects(rotation, width, height))
            effectsEnabled = true
            if (prepareAgain) player.prepare()
            if (sameSource && !player.isPlaying) player.seekTo(position)
        }
        lastTreatment = treatment
        if (!isMuted && previous?.level != treatment.level) player.volume = gain
        lastRotation = rotation
    }

    fun bind(info: VideoSourceInfo, muted: Boolean, startMs: Long, endMs: Long) {
        val player = obtain()
        if (loadedUri != info.uri) {
            player.setMediaItem(androidx.media3.common.MediaItem.fromUri(info.uri))
            loadedUri = info.uri
            hasFirstFrame = false
            hasError = false
            durationMs = info.durationMs
            player.prepare()
        }
        isMuted = muted
        player.volume = if (muted) 0f else gain
        player.setAudioAttributes(MEDIA_AUDIO, /* handleAudioFocus= */ !muted)
        setRange(startMs, endMs)
        player.seekTo(startMs.coerceAtLeast(0L))
        positionMs = startMs.coerceAtLeast(0L)
    }

    fun setRange(startMs: Long, endMs: Long) {
        val start = startMs.coerceAtLeast(0L)
        val end = endMs.coerceAtLeast(start)
        if (rangeStartMs == start && rangeEndMs == end) return
        rangeStartMs = start
        rangeEndMs = end
        if (scrubbing) return
        val p = exo ?: return
        val position = p.currentPosition.coerceAtLeast(0L)
        if (position < rangeStartMs || position > rangeEndMs) {
            p.seekTo(rangeStartMs)
            positionMs = rangeStartMs
        }
    }

    fun play() {
        val player = exo ?: return
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
        if (player.playbackState == Player.STATE_ENDED) seekTo(rangeStartMs)
        val position = player.currentPosition.coerceAtLeast(0L)
        if (position < rangeStartMs || position >= rangeEndMs) seekTo(rangeStartMs)
        player.play()
    }

    fun pause() {
        exo?.pause()
        positionMs = exo?.currentPosition?.coerceAtLeast(0L) ?: positionMs
    }

    fun togglePlayPause() {
        if (isPlaying) pause() else play()
    }

    private var scrubbing = false
    private var pendingSeek: Long? = null
    private val seekFrame =
        android.view.Choreographer.FrameCallback {
            val target = pendingSeek
            pendingSeek = null
            if (target != null) exo?.seekTo(target)
        }

    fun beginScrub() {
        pause()
        scrubbing = true
        exo?.setScrubbingModeEnabled(true)
    }

    fun finishScrub(finalMs: Long?) {
        if (!scrubbing) return
        scrubbing = false
        android.view.Choreographer.getInstance().removeFrameCallback(seekFrame)
        pendingSeek = null
        exo?.setScrubbingModeEnabled(false)
        seekTo(finalMs ?: positionMs)
    }

    fun seekTo(ms: Long) {
        val player = exo ?: return
        val target = ms.coerceIn(0L, (durationMs.takeIf { it > 0L } ?: ms).coerceAtLeast(0L))
        // Track the finger immediately but only ask the decoder for the newest target per frame.
        if (scrubbing) {
            if (pendingSeek == null)
                android.view.Choreographer.getInstance().postFrameCallback(seekFrame)
            pendingSeek = target
        } else player.seekTo(target)
        positionMs = target
    }

    /**
     * Called from a frame clock while playing. Enforces the selection end: loop back to the in
     * point, or pause when looping is off.
     */
    fun updatePosition() {
        val player = exo ?: return
        val p = player.currentPosition.coerceAtLeast(0L)
        positionMs = p
        if (player.isPlaying && p >= rangeEndMs) {
            if (loopSelection) {
                player.seekTo(rangeStartMs)
                positionMs = rangeStartMs
            } else {
                player.pause()
                positionMs = rangeEndMs
            }
        }
    }

    internal fun release() {
        if (scrubbing) android.view.Choreographer.getInstance().removeFrameCallback(seekFrame)
        pendingSeek = null
        scrubbing = false
        exo?.let {
            it.removeListener(listener)
            it.release()
        }
        exo = null
        effectsEnabled = false
        lastTreatment = null
        surfacePlayer = null
        loadedUri = null
        isPlaying = false
        isBuffering = false
        hasFirstFrame = false
        hasError = false
    }

    private companion object {
        const val FRAME_SEEK_MS = 1_000L
        val MEDIA_AUDIO: AudioAttributes =
            AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build()
    }
}

/** Shared player; pauses when the screen stops and releases when it leaves composition. */
@Composable
fun rememberVideoPlayer(): VideoPlayerController {
    val context = LocalContext.current.applicationContext
    val player = remember(context) { VideoPlayerController(context) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, player) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) player.pause()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    return player
}
