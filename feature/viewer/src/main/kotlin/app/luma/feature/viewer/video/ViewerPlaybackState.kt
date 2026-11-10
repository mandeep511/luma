package app.luma.feature.viewer.video

import androidx.compose.runtime.Stable
import app.luma.core.model.MediaId
import app.luma.core.model.MediaItem

/**
 * What the video UI reads and drives. [ViewerPlayer] implements it over the viewer's single
 * ExoPlayer; tests and previews implement it with fixed values, so the controls render without a
 * decoder.
 *
 * Every `val` is snapshot state that changes at event rates (play, pause, buffer, seek, first
 * frame), never per frame. The moving playhead is [positionMs], a plain read: the rail calls it in
 * draw and the elapsed text samples it at 4 Hz, so playback never recomposes anything.
 */
@Stable
interface ViewerPlaybackState {
    /** Item currently bound to the decoder (the active video page), or null. */
    val boundItemId: MediaId?

    /** Item whose first frame has rendered; its page hides the poster from then on. */
    val firstFrameItemId: MediaId?

    /**
     * Play intent (`playWhenReady` and not ended). Not the decoder's instantaneous state, so the
     * button does not flicker while buffering or scrubbing.
     */
    val isPlaying: Boolean

    /** Waiting for data with play intent (a seek far away, a slow card). */
    val isBuffering: Boolean

    /** Reached the end; play restarts from 0. */
    val isEnded: Boolean

    /** The clip could not be opened or decoded. The page keeps its poster. */
    val hasError: Boolean

    /** Duration in ms once known (0 before). Callers fall back to `MediaItem.durationMillis`. */
    val durationMs: Long

    /** User's mute preference (remembered across clips). */
    val isMuted: Boolean

    /** Changes on seeks, discontinuities and pauses so a paused readout re-samples once. */
    val positionEpoch: Int

    /** Current playhead in ms. Not snapshot state: read it in draw or a throttled loop only. */
    fun positionMs(): Long

    /** Binds the decoder to [item] (the active, settled page). Neighbour pages never bind. */
    fun bind(item: MediaItem, autoplay: Boolean = true)

    /** Releases the binding if [item] holds it (page left or became inactive). */
    fun unbind(item: MediaItem)

    fun play()

    fun pause()

    fun togglePlayPause()

    fun seekTo(positionMs: Long)

    /** Drag on the rail started: the player switches to its scrubbing mode. */
    fun beginScrub()

    /** Throttled preview seek during a drag (see [SeekThrottle]). */
    fun scrubTo(positionMs: Long)

    /** Drag released: exact seek to [positionMs], playback resumes if it was playing. */
    fun endScrub(positionMs: Long)

    fun updateMuted(muted: Boolean)
}
