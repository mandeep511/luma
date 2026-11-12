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
                it.volume = if (value) 0f else 1f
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
                if (!playing) positionMs = exo?.currentPosition?.coerceAtLeast(0L) ?: positionMs
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                val p = exo ?: return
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
                    player.volume = if (isMuted) 0f else 1f
                    player.addListener(listener)
                    exo = player
                    surfacePlayer = player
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
        player.volume = if (muted) 0f else 1f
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

    fun seekTo(ms: Long) {
        val player = exo ?: return
        val target = ms.coerceIn(0L, (durationMs.takeIf { it > 0L } ?: ms).coerceAtLeast(0L))
        player.seekTo(target)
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
        exo?.let {
            it.removeListener(listener)
            it.release()
        }
        exo = null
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
