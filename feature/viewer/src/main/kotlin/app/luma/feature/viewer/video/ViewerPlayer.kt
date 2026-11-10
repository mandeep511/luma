package app.luma.feature.viewer.video

import android.content.Context
import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import app.luma.core.model.MediaId
import app.luma.core.model.MediaItem

/**
 * The viewer's one video decoder (spec: "keep only bounded neighbors and one video decoder").
 *
 * - The ExoPlayer is created lazily by the first [bind] (opening the viewer on a photo costs
 *   nothing) and released by [rememberViewerPlayer] when the viewer leaves composition.
 * - Only the active, settled page binds; neighbours show their poster. Binding another clip swaps
 *   the media item on the same player, so there is never a second codec.
 * - [unbind] stops the player, which frees the codec but keeps the item and position: swiping back
 *   to the clip resumes where it was.
 * - Audio focus is handled by ExoPlayer (`handleAudioFocus`) and playback pauses when headphones
 *   are unplugged (becoming noisy). While muted, focus is not requested, so a silent clip does not
 *   pause or duck the user's music.
 *
 * ExoPlayer is built on the main thread (its application looper) and decodes on its own playback
 * thread; the listener below runs on main and only writes snapshot state at event rates.
 */
@Stable
@OptIn(UnstableApi::class)
class ViewerPlayer internal constructor(private val context: Context) : ViewerPlaybackState {
    private var exo: ExoPlayer? = null

    /** What the player has loaded (survives [unbind] so a return resumes in place). */
    private var loaded: MediaItem? = null

    private var resumeAfterScrub = false

    /** The player for the active page's surface; null until the first bind. */
    internal var surfacePlayer: Player? by mutableStateOf(null)
        private set

    override var boundItemId: MediaId? by mutableStateOf(null)
        private set

    override var firstFrameItemId: MediaId? by mutableStateOf(null)
        private set

    override var isPlaying: Boolean by mutableStateOf(false)
        private set

    override var isBuffering: Boolean by mutableStateOf(false)
        private set

    override var isEnded: Boolean by mutableStateOf(false)
        private set

    override var hasError: Boolean by mutableStateOf(false)
        private set

    override var durationMs: Long by mutableLongStateOf(0L)
        private set

    override var isMuted: Boolean by mutableStateOf(VideoPreferences.muted)
        private set

    override var positionEpoch: Int by mutableIntStateOf(0)
        private set

    private val listener =
        object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                publishPlayState()
                positionEpoch++
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                val player = exo ?: return
                if (playbackState == Player.STATE_READY) {
                    val d = player.duration
                    if (d != C.TIME_UNSET && d > 0L) durationMs = d
                    hasError = false
                }
                publishPlayState()
                if (playbackState == Player.STATE_ENDED) positionEpoch++
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int,
            ) {
                positionEpoch++
            }

            override fun onRenderedFirstFrame() {
                firstFrameItemId = boundItemId
            }

            override fun onPlayerError(error: PlaybackException) {
                hasError = true
                publishPlayState()
            }
        }

    private fun publishPlayState() {
        val player = exo
        if (player == null) {
            isPlaying = false
            isBuffering = false
            isEnded = false
            return
        }
        val state = player.playbackState
        val ended = state == Player.STATE_ENDED
        isEnded = ended
        isPlaying = player.playWhenReady && !ended && !hasError
        isBuffering = player.playWhenReady && state == Player.STATE_BUFFERING
    }

    private fun obtain(): ExoPlayer =
        exo
            ?: ExoPlayer.Builder(context)
                .setAudioAttributes(MEDIA_AUDIO, /* handleAudioFocus= */ !isMuted)
                .setHandleAudioBecomingNoisy(true)
                .setSeekBackIncrementMs(ACCESSIBILITY_SEEK_STEP_MS)
                .setSeekForwardIncrementMs(ACCESSIBILITY_SEEK_STEP_MS)
                // Library clips are local: a short buffer starts sooner and holds less memory than
                // the streaming defaults (50 s).
                .setLoadControl(
                    DefaultLoadControl.Builder()
                        .setBufferDurationsMs(
                            /* minBufferMs= */ 4_000,
                            /* maxBufferMs= */ 15_000,
                            /* bufferForPlaybackMs= */ 500,
                            /* bufferForPlaybackAfterRebufferMs= */ 1_000,
                        )
                        .build()
                )
                .build()
                .also { player ->
                    player.volume = if (isMuted) 0f else 1f
                    player.addListener(listener)
                    exo = player
                    surfacePlayer = player
                }

    override fun bind(item: MediaItem, autoplay: Boolean) {
        val player = obtain()
        val previous = loaded
        if (
            previous == null ||
                previous.id != item.id ||
                previous.uri != item.uri ||
                previous.revision != item.revision
        ) {
            player.setMediaItem(
                androidx.media3.common.MediaItem.Builder()
                    .setUri(item.uri)
                    .setMediaId(item.id.value.toString())
                    .build()
            )
            loaded = item
            durationMs = item.durationMillis ?: 0L
            hasError = false
        }
        // A stopped player keeps its item and position; preparing again resumes there.
        firstFrameItemId = null
        boundItemId = item.id
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
        if (player.playbackState == Player.STATE_ENDED) player.seekTo(0L)
        player.playWhenReady = autoplay
        publishPlayState()
        positionEpoch++
    }

    override fun unbind(item: MediaItem) {
        if (boundItemId != item.id) return
        exo?.let {
            it.playWhenReady = false
            it.isScrubbingModeEnabled = false
            // Frees the codec (one decoder total, none while on a photo); item and position stay.
            it.stop()
        }
        boundItemId = null
        firstFrameItemId = null
        publishPlayState()
    }

    override fun positionMs(): Long =
        if (boundItemId == null) 0L else exo?.currentPosition?.coerceAtLeast(0L) ?: 0L

    override fun play() {
        val player = exo ?: return
        if (boundItemId == null) return
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
        if (player.playbackState == Player.STATE_ENDED) player.seekTo(0L)
        player.play()
    }

    override fun pause() {
        exo?.pause()
    }

    override fun togglePlayPause() {
        if (isPlaying) pause() else play()
    }

    override fun seekTo(positionMs: Long) {
        val player = exo ?: return
        if (boundItemId == null) return
        player.seekTo(positionMs.coerceAtLeast(0L))
    }

    override fun beginScrub() {
        val player = exo ?: return
        if (boundItemId == null) return
        resumeAfterScrub = player.playWhenReady
        // Scrubbing mode tunes ExoPlayer for many rapid seeks (no audio, cheaper frame seeks).
        player.isScrubbingModeEnabled = true
    }

    override fun scrubTo(positionMs: Long) {
        val player = exo ?: return
        if (boundItemId == null) return
        player.seekTo(positionMs.coerceAtLeast(0L))
    }

    override fun endScrub(positionMs: Long) {
        val player = exo ?: return
        if (boundItemId == null) return
        player.isScrubbingModeEnabled = false
        player.seekTo(positionMs.coerceAtLeast(0L))
        if (resumeAfterScrub && player.playbackState != Player.STATE_ENDED) player.play()
        resumeAfterScrub = false
    }

    override fun updateMuted(muted: Boolean) {
        isMuted = muted
        VideoPreferences.muted = muted
        exo?.let {
            it.volume = if (muted) 0f else 1f
            it.setAudioAttributes(MEDIA_AUDIO, /* handleAudioFocus= */ !muted)
        }
    }

    internal fun release() {
        exo?.let {
            it.removeListener(listener)
            it.release()
        }
        exo = null
        loaded = null
        surfacePlayer = null
        boundItemId = null
        firstFrameItemId = null
        publishPlayState()
    }

    private companion object {
        val MEDIA_AUDIO: AudioAttributes =
            AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build()
    }
}

/**
 * In-memory video preferences shared by every viewer instance in this process.
 *
 * TODO: persist [muted] through core/preferences once its settings store lands (research: "mute
 *   state is obvious and remembered by user preference").
 */
internal object VideoPreferences {
    @Volatile var muted: Boolean = false
}

/**
 * The viewer's shared player. Nothing is allocated until the first video page binds; playback
 * pauses when the screen stops (app backgrounded, screen off) and the decoder is released when the
 * viewer leaves composition.
 */
@Composable
fun rememberViewerPlayer(): ViewerPlayer {
    val context = LocalContext.current.applicationContext
    val player = remember(context) { ViewerPlayer(context) }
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
