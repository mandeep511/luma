package app.luma.feature.viewer.video

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.luma.core.model.MediaId
import app.luma.core.model.MediaItem

/** Fixed playback values for renders: no ExoPlayer, no decoder. */
class FakePlaybackState(
    bound: MediaId? = null,
    private var position: Long = 0L,
    duration: Long = 0L,
    playing: Boolean = false,
    muted: Boolean = false,
    firstFrame: MediaId? = null,
) : ViewerPlaybackState {
    override var boundItemId: MediaId? by mutableStateOf(bound)
    override var firstFrameItemId: MediaId? by mutableStateOf(firstFrame)
    override var isPlaying: Boolean by mutableStateOf(playing)
    override val isBuffering: Boolean = false
    override val isEnded: Boolean = false
    override val hasError: Boolean = false
    override val durationMs: Long = duration
    override var isMuted: Boolean by mutableStateOf(muted)
    override var positionEpoch: Int by mutableStateOf(0)

    val seeks = mutableListOf<Long>()

    override fun positionMs(): Long = position

    /** Pre-bound items keep their state (a clip the user already paused), like a rebind. */
    override fun bind(item: MediaItem, autoplay: Boolean) {
        if (boundItemId == item.id) return
        boundItemId = item.id
        isPlaying = autoplay
    }

    override fun unbind(item: MediaItem) {
        if (boundItemId == item.id) boundItemId = null
    }

    override fun play() {
        isPlaying = true
    }

    override fun pause() {
        isPlaying = false
    }

    override fun togglePlayPause() {
        isPlaying = !isPlaying
    }

    override fun seekTo(positionMs: Long) {
        seeks += positionMs
        position = positionMs
        positionEpoch++
    }

    override fun beginScrub() {}

    override fun scrubTo(positionMs: Long) = seekTo(positionMs)

    override fun endScrub(positionMs: Long) = seekTo(positionMs)

    override fun updateMuted(muted: Boolean) {
        isMuted = muted
    }
}
