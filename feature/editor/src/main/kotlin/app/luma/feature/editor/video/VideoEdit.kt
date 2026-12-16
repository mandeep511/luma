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
    /**
     * Clockwise display rotation applied on export, 0/90/180/270. This is a container orientation
     * hint, not pixels: the copy keeps the source resolution and quality, and every player that
     * honours the hint shows it upright. That is how phone cameras store rotation in the first
     * place.
     */
    val rotationDelta: Int = 0,
    val treatment: VideoTreatment = VideoTreatment(),
) {
    val selectionMs: Long
        get() = (endMs - startMs).coerceAtLeast(0L)

    val isFullClip: Boolean
        get() = startMs <= 0L && endMs >= durationMs

    /** True when this differs from a fresh, full-length, unmuted, unrotated session. */
    val isEdited: Boolean
        get() = !isFullClip || muted || rotationDelta != 0 || outputTreatment.requiresRender

    /** A trim preference cannot force a full-length re-encode after resetting the handles. */
    val outputTreatment: VideoTreatment
        get() {
            val output = treatment.forOutput(muted)
            return if (isFullClip && output.precise) output.copy(precise = false) else output
        }

    fun withStart(ms: Long): VideoEdit = copy(startMs = clampStart(ms))

    fun withEnd(ms: Long): VideoEdit = copy(endMs = clampEnd(ms))

    fun withMuted(muted: Boolean): VideoEdit = copy(muted = muted)

    /** One quarter turn; [degrees] may be negative (rotate left). */
    fun withRotation(degrees: Int): VideoEdit =
        copy(rotationDelta = normalizeRotation(rotationDelta + degrees))

    fun nudgeStart(steps: Int): VideoEdit = withStart(startMs + steps * frameStepMs)

    fun nudgeEnd(steps: Int): VideoEdit = withEnd(endMs + steps * frameStepMs)

    /** Snaps the requested edges to the nominal frame grid; used on drag release. */
    fun snapped(snapStart: Boolean = true, snapEnd: Boolean = true): VideoEdit {
        val s = if (snapStart) snap(startMs, frameStepMs) else startMs
        val e = if (snapEnd) snap(endMs, frameStepMs) else endMs
        return VideoEdit.clamp(durationMs, frameStepMs, s, e, muted, rotationDelta)
            .copy(treatment = treatment)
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
            rotationDelta: Int = 0,
        ): VideoEdit =
            VideoEdit(
                durationMs = durationMs.coerceAtLeast(1L),
                frameStepMs = frameStepMs.coerceIn(1L, 1_000L),
                startMs = 0L,
                endMs = durationMs.coerceAtLeast(1L),
                muted = muted,
                rotationDelta = normalizeRotation(rotationDelta),
            )

        /** Restores persisted or suggested values, clamped to the measured clip. */
        fun clamp(
            durationMs: Long,
            frameStepMs: Long,
            startMs: Long,
            endMs: Long,
            muted: Boolean,
            rotationDelta: Int = 0,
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
            return VideoEdit(d, step, s, e, muted, normalizeRotation(rotationDelta))
        }

        /** 0/90/180/270, clockwise. Any other value is rounded to the nearest quarter turn. */
        fun normalizeRotation(degrees: Int): Int {
            val wrapped = ((degrees % 360) + 360) % 360
            return ((wrapped + 45) / 90 * 90) % 360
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

    /** An interrupted gesture never becomes an edit or consumes an undo step. */
    fun cancelTrim() {
        if (!dragging) return
        dragging = false
        editedStart = false
        editedEnd = false
        edit = history.present
    }

    fun setTreatment(value: VideoTreatment) {
        edit = edit.copy(treatment = value)
        commit()
    }

    fun setMuted(muted: Boolean) {
        edit = edit.withMuted(muted)
        commit()
    }

    fun setStart(ms: Long) {
        edit = edit.withStart(ms)
        commit()
    }

    fun setEnd(ms: Long) {
        edit = edit.withEnd(ms)
        commit()
    }

    /** One quarter turn, committed as one history step (the export only writes a hint). */
    fun rotateBy(degrees: Int) {
        val next = edit.withRotation(degrees)
        if (next == edit) return
        edit = next
        commit()
    }

    fun applyRange(startMs: Long, endMs: Long) {
        edit =
            VideoEdit.clamp(
                    edit.durationMs,
                    edit.frameStepMs,
                    startMs,
                    endMs,
                    edit.muted,
                    edit.rotationDelta,
                )
                .copy(treatment = edit.treatment)
        commit()
    }

    fun reset() {
        edit = VideoEdit.initial(edit.durationMs, edit.frameStepMs, muted = false)
        commit()
    }

    /** Reset only the range; sound and orientation belong to their own tools. */
    fun resetTrim() {
        applyRange(0L, edit.durationMs)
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
