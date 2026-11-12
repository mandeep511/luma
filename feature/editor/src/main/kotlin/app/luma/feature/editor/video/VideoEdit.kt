package app.luma.feature.editor.video

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.roundToLong

/**
 * One immutable trim decision for a video.
 *
 * [durationMs] is the measured source duration. [frameStepMs] is the nominal frame duration used by
 * the one-frame nudge buttons and by the release snap; a variable-frame-rate clip can differ by a
 * few milliseconds, so the UI calls the buttons "step", never a promise of an exact codec frame.
 *
 * [startMs] is inclusive and [endMs] exclusive. The selection always keeps at least
 * [MinSelectionMs] (or the whole clip when it is shorter), so an export can never be empty.
 */
@Immutable
data class VideoEdit(
    val durationMs: Long,
    val frameStepMs: Long,
    val startMs: Long,
    val endMs: Long,
    val muted: Boolean,
) {
    val selectionMs: Long
        get() = (endMs - startMs).coerceAtLeast(0L)

    val isFullClip: Boolean
        get() = startMs <= 0L && endMs >= durationMs

    /** True when this differs from a fresh, full-length, unmuted session. */
    val isEdited: Boolean
        get() = !isFullClip || muted

    fun withStart(ms: Long): VideoEdit = copy(startMs = clampStart(ms))

    fun withEnd(ms: Long): VideoEdit = copy(endMs = clampEnd(ms))

    fun withMuted(muted: Boolean): VideoEdit = copy(muted = muted)

    fun nudgeStart(steps: Int): VideoEdit = withStart(startMs + steps * frameStepMs)

    fun nudgeEnd(steps: Int): VideoEdit = withEnd(endMs + steps * frameStepMs)

    /** Snaps the requested edges to the nominal frame grid; used on drag release. */
    fun snapped(snapStart: Boolean = true, snapEnd: Boolean = true): VideoEdit {
        val s = if (snapStart) snap(startMs, frameStepMs) else startMs
        val e = if (snapEnd) snap(endMs, frameStepMs) else endMs
        return VideoEdit.clamp(durationMs, frameStepMs, s, e, muted)
    }

    private fun clampStart(ms: Long): Long {
        val min = minSelection(durationMs)
        return ms.coerceIn(0L, (endMs - min).coerceAtLeast(0L))
    }

    private fun clampEnd(ms: Long): Long {
        val min = minSelection(durationMs)
        return ms.coerceIn((startMs + min).coerceAtMost(durationMs), durationMs)
    }

    companion object {
        /** Shortest exported selection. Below this a trim is not a useful video. */
        const val MinSelectionMs = 200L

        const val DefaultFrameStepMs = 33L

        fun initial(
            durationMs: Long,
            frameStepMs: Long = DefaultFrameStepMs,
            muted: Boolean = false,
        ): VideoEdit =
            VideoEdit(
                durationMs = durationMs.coerceAtLeast(1L),
                frameStepMs = frameStepMs.coerceIn(1L, 1_000L),
                startMs = 0L,
                endMs = durationMs.coerceAtLeast(1L),
                muted = muted,
            )

        /** Restores persisted or suggested values, clamped to the measured clip. */
        fun clamp(
            durationMs: Long,
            frameStepMs: Long,
            startMs: Long,
            endMs: Long,
            muted: Boolean,
        ): VideoEdit {
            val d = durationMs.coerceAtLeast(1L)
            val step = frameStepMs.coerceIn(1L, 1_000L)
            val min = minSelection(d)
            var s = startMs.coerceIn(0L, d)
            var e = endMs.coerceIn(0L, d)
            if (e < s) {
                val t = s
                s = e
                e = t
            }
            if (e - s < min) {
                if (s + min <= d) e = s + min else s = (e - min).coerceAtLeast(0L)
            }
            return VideoEdit(d, step, s, e, muted)
        }

        fun minSelection(durationMs: Long): Long =
            MinSelectionMs.coerceAtMost(durationMs.coerceAtLeast(1L))

        private fun snap(ms: Long, stepMs: Long): Long {
            if (stepMs <= 0L) return ms
            return ((ms.toDouble() / stepMs).roundToLong() * stepMs).coerceAtLeast(0L)
        }
    }
}

/**
 * Bounded undo/redo over [VideoEdit]. Trim drags commit once on release, so one drag is one step.
 */
@Immutable
data class VideoEditHistory(
    val present: VideoEdit,
    val past: List<VideoEdit> = emptyList(),
    val future: List<VideoEdit> = emptyList(),
    val limit: Int = DefaultLimit,
) {
    val canUndo: Boolean
        get() = past.isNotEmpty()

    val canRedo: Boolean
        get() = future.isNotEmpty()

    fun push(next: VideoEdit): VideoEditHistory {
        if (next == present) return this
        return copy(
            present = next,
            past = (past + present).takeLast(limit.coerceAtLeast(1)),
            future = emptyList(),
        )
    }

    fun undo(): VideoEditHistory {
        if (!canUndo) return this
        return copy(
            present = past.last(),
            past = past.dropLast(1),
            future = (listOf(present) + future).take(limit.coerceAtLeast(1)),
        )
    }

    fun redo(): VideoEditHistory {
        if (!canRedo) return this
        return copy(
            present = future.first(),
            past = (past + present).takeLast(limit.coerceAtLeast(1)),
            future = future.drop(1),
        )
    }

    companion object {
        const val DefaultLimit = 50
    }
}

/**
 * Live editor state for one clip. The timeline writes [previewStart]/[previewEnd] while a handle is
 * under the finger and commits once on release; mute, reset, suggestions and undo are immediate
 * steps. Chrome observes [history]; the timeline reads [edit] in draw.
 */
@Stable
class VideoEditSession(
    initial: VideoEdit,
    private val onCommitted: (VideoEdit) -> Unit = {},
) {
    var history: VideoEditHistory by mutableStateOf(VideoEditHistory(initial))
        private set

    var edit: VideoEdit by mutableStateOf(initial)
        private set

    private var dragging = false
    private var editedStart = false
    private var editedEnd = false

    val canUndo: Boolean
        get() = history.canUndo

    val canRedo: Boolean
        get() = history.canRedo

    val hasChanges: Boolean
        get() = edit.isEdited

    fun beginTrim() {
        dragging = true
        editedStart = false
        editedEnd = false
    }

    fun previewStart(ms: Long) {
        if (!dragging) beginTrim()
        editedStart = true
        edit = edit.withStart(ms)
    }

    fun previewEnd(ms: Long) {
        if (!dragging) beginTrim()
        editedEnd = true
        edit = edit.withEnd(ms)
    }

    /** Ends a handle drag: snaps only the moved edges and records one undo step. */
    fun endTrim() {
        if (!dragging) return
        dragging = false
        edit = edit.snapped(editedStart, editedEnd)
        commit()
    }

    fun setMuted(muted: Boolean) {
        edit = edit.withMuted(muted)
        commit()
    }

    fun applyRange(startMs: Long, endMs: Long) {
        edit = VideoEdit.clamp(edit.durationMs, edit.frameStepMs, startMs, endMs, edit.muted)
        commit()
    }

    fun reset() {
        edit = VideoEdit.initial(edit.durationMs, edit.frameStepMs, muted = false)
        commit()
    }

    fun undo() {
        if (!history.canUndo) return
        history = history.undo()
        edit = history.present
        onCommitted(edit)
    }

    fun redo() {
        if (!history.canRedo) return
        history = history.redo()
        edit = history.present
        onCommitted(edit)
    }

    private fun commit() {
        val next = history.push(edit)
        if (next !== history) {
            history = next
            onCommitted(edit)
        }
    }
}
