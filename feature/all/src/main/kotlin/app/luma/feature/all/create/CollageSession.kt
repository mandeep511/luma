package app.luma.feature.all.create

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.luma.core.model.MediaId
import kotlin.math.roundToInt

/** Backgrounds are surfaces, not decoration: the photo grid stays the loudest thing. */
enum class CollageBackground(val label: String, val argb: Int) {
    Paper("Paper", 0xFFFDFAF3.toInt()),
    Ivory("Ivory", 0xFFF1ECE2.toInt()),
    Sand("Sand", 0xFFD8C6A9.toInt()),
    Charcoal("Charcoal", 0xFF262321.toInt()),
    Night("Night", 0xFF11100F.toInt()),
    Bronze("Bronze", 0xFF7A5238.toInt()),
}

/**
 * Everything the export needs, and nothing else. Kept immutable so one undo step is one value; the
 * live per-photo zoom/pan is deliberately *not* here (it changes every frame and is not worth a
 * history entry until the finger lifts, see [CollageFrame]).
 */
@Immutable
data class CollageOptions(
    val template: CollageTemplate = CollageTemplate.Grid,
    val aspect: CollageAspect = CollageAspect.Square,
    val background: CollageBackground = CollageBackground.Paper,
    val borderDp: Float = 8f,
    val radiusDp: Float = 12f,
) {
    /** Gap as a fraction of the short edge, shared by preview and export. */
    val borderFraction: Float
        get() = (borderDp.coerceIn(0f, 24f) / 360f)

    val radiusFraction: Float
        get() = (radiusDp.coerceIn(0f, 40f) / 360f)
}

/**
 * A photo's framing inside its slot. Mutable float states so a pinch writes draw-phase state only:
 * the collage does not recompose because a finger moved. Owned by the session, keyed by media id,
 * so swapping slots keeps each photo's framing with the photo.
 */
@Stable
class CollageFrame(val mediaId: MediaId) {
    var scale by mutableFloatStateOf(1f)
    var offsetX by mutableFloatStateOf(0f)
    var offsetY by mutableFloatStateOf(0f)
    var rotation by mutableFloatStateOf(0f)
    private var savedScale = 1f
    private var savedOffsetX = 0f
    private var savedOffsetY = 0f
    private var savedRotation = 0f

    val isEdited: Boolean
        get() =
            scale != savedScale ||
                offsetX != savedOffsetX ||
                offsetY != savedOffsetY ||
                rotation != savedRotation

    fun reset() {
        scale = 1f
        offsetX = 0f
        offsetY = 0f
        rotation = 0f
    }

    /** After a successful save, the current framing is the new baseline for "unsaved". */
    fun markSaved() {
        savedScale = scale
        savedOffsetX = offsetX
        savedOffsetY = offsetY
        savedRotation = rotation
    }

    /** The four framing values as one comparable value; history and no-op checks use this. */
    val transform: FrameTransform
        get() = FrameTransform(scale, offsetX, offsetY, rotation)

    fun apply(to: FrameTransform) {
        scale = to.scale
        offsetX = to.offsetX
        offsetY = to.offsetY
        rotation = to.rotation
    }

    /** Back to the slot centre without changing zoom; the "Align" half of the assist. */
    fun centre() {
        offsetX = 0f
        offsetY = 0f
    }

    /** The nearest right angle; the "Straighten" half of the assist. */
    fun straighten() {
        rotation = CollageSnap.nearestRightAngle(rotation)
    }

    fun rotateQuarterTurn() {
        rotation = CollageSnap.normalize(rotation + 90f)
    }
}

/** One frame's framing as a value, so history and no-op checks compare exactly. */
data class FrameTransform(
    val scale: Float = 1f,
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
    val rotation: Float = 0f,
)

/**
 * The two aids the canvas uses while a finger is down: a photo snaps to the slot centre within
 * [CENTRE_TOLERANCE] (2 % of the slot) and an angle snaps to the nearest right angle within
 * [ANGLE_TOLERANCE]. Both are deliberately small: the aid must feel like the photo agreed, not like
 * the finger lost control.
 */
object CollageSnap {
    const val CENTRE_TOLERANCE: Float = 0.02f
    const val ANGLE_TOLERANCE: Float = 3f

    /** 0f when [value] is close enough to the slot centre, otherwise null. */
    fun centre(value: Float): Float? = if (kotlin.math.abs(value) <= CENTRE_TOLERANCE) 0f else null

    /** The nearest right angle when the finger is close to it, otherwise null. */
    fun rightAngle(degrees: Float, tolerance: Float = ANGLE_TOLERANCE): Float? {
        val nearest = nearestRightAngle(degrees)
        return if (kotlin.math.abs(normalize(degrees) - nearest) <= tolerance) nearest else null
    }

    fun nearestRightAngle(degrees: Float): Float =
        (kotlin.math.round(normalize(degrees) / 90f) * 90f).coerceIn(-180f, 180f)

    /** Wraps an angle to (-180, 180]. */
    fun normalize(degrees: Float): Float {
        val wrapped = ((degrees % 360f) + 360f) % 360f
        return if (wrapped > 180f) wrapped - 360f else wrapped
    }
}

/** One gesture owns its unsnapped coordinates. Slow moves must escape a detent too. */
internal class CollageMotion(frame: CollageFrame) {
    private var x = frame.offsetX
    private var y = frame.offsetY
    private var angle = frame.rotation

    fun turn(delta: Float): Float {
        angle = CollageSnap.normalize(angle + delta)
        return CollageSnap.rightAngle(angle) ?: angle
    }

    fun move(
        target: CollageFrame,
        dx: Float,
        dy: Float,
        limit: PanLimit,
    ) {
        x = (x + dx).coerceIn(-limit.x, limit.x)
        y = (y + dy).coerceIn(-limit.y, limit.y)
        target.offsetX = CollageSnap.centre(x) ?: x
        target.offsetY = CollageSnap.centre(y) ?: y
    }
}

private class CollageUndo(
    val options: CollageOptions,
    val order: List<Long>,
    /** Frame objects, not copies: framing survives an order/layout undo without another model. */
    val frames: List<CollageFrame>,
    /**
     * The framing at snapshot time, keyed by media id. Without this, undo restored layouts but not
     * the pan/zoom/rotation the gesture changed, which made framing feel unfixable.
     */
    val transforms: Map<Long, FrameTransform>,
)

/**
 * One collage editing session. All values the chrome reads are snapshot state; the canvas reads the
 * frame values in graphics layers only, so a drag does not recompose the tool rail or the
 * filmstrip.
 */
@Stable
class CollageSession(
    frames: List<CollageFrame>,
    initial: CollageOptions = CollageOptions(),
) {
    private var initialOptions = initial
    private var initialOrder = frames.map { it.mediaId.value }

    /**
     * Framing is keyed by media id and held in snapshot state, so adding/replacing a photo is a map
     * change the canvas observes. A swap keeps each photo's frame with its photo.
     */
    private val frameMapState =
        mutableStateMapOf<Long, CollageFrame>().apply {
            for (frame in frames) put(frame.mediaId.value, frame)
        }
    val frameMap: Map<Long, CollageFrame>
        get() = frameMapState

    private val frames: List<CollageFrame>
        get() = frameMapState.values.toList()

    private val orderState =
        mutableStateListOf<Long>().apply {
            addAll(frames.map { it.mediaId.value })
        }

    /** Media ids in slot order. Read by the canvas and the filmstrip. */
    val order: List<Long>
        get() = orderState

    var options: CollageOptions by mutableStateOf(initial)
        private set

    var focusedSlot by mutableIntStateOf(-1)
        private set

    private val past = androidx.compose.runtime.mutableStateListOf<CollageUndo>()
    private val future = androidx.compose.runtime.mutableStateListOf<CollageUndo>()
    private var frameStart: CollageUndo? = null

    val canUndo: Boolean
        get() = past.isNotEmpty()

    val canRedo: Boolean
        get() = future.isNotEmpty()

    /** How many photos are in the collage (never more than [CollageLayout.MAX_PHOTOS]). */
    val count: Int
        get() = orderState.size

    /** True when leaving would lose a choice, a framing or a slot order. */
    val isEdited: Boolean
        get() =
            options != initialOptions ||
                orderState.toList() != initialOrder ||
                frames.any { it.isEdited }

    /**
     * Makes [index] the focused slot. Idempotent on purpose: the transform gesture calls this on
     * every pointer frame, and a toggle there made the "Photo N" pill appear and disappear at frame
     * rate (a violent flicker). Tapping an already-focused photo keeps it focused; the pill's reset
     * control is how framing is undone.
     */
    fun focus(index: Int) {
        if (index == focusedSlot) return
        focusedSlot = index
    }

    fun clearFocus() {
        focusedSlot = -1
    }

    /**
     * Applies [change] as one undo step. Returns false when the value did not move; a chip that is
     * already selected must not fill the history with identical snapshots.
     */
    fun change(change: (CollageOptions) -> CollageOptions): Boolean {
        val previous = options
        val next = change(previous)
        if (next == previous) return false
        pushUndo()
        options = next
        if (next.template != previous.template) focusedSlot = -1
        return true
    }

    /**
     * A slider moves every frame; the history must not. The caller holds [before] from drag start,
     * calls this while the finger moves, then [commitLive] once on release. One drag is one step.
     */
    fun preview(change: (CollageOptions) -> CollageOptions) {
        options = change(options)
    }

    fun commitLive(before: CollageOptions) {
        if (options == before) return
        past.add(CollageUndo(before, orderState.toList(), frames, frameTransforms()))
        while (past.size > HISTORY_LIMIT) past.removeAt(0)
        future.clear()
    }

    /** Shuffles the photo order but never the current framing. */
    fun shuffle() {
        if (count < 2) return
        pushUndo()
        val current = orderState.toList()
        // A deterministic derangement that always changes the first slot: “shuffle” must visibly
        // do something even for two photos.
        val next = current.drop(1) + current.first()
        orderState.clear()
        orderState.addAll(next)
        focusedSlot = -1
    }

    /** Swaps two slots. Both the preview and the export read the same order list. */
    fun swap(from: Int, to: Int) {
        if (from == to || from !in orderState.indices || to !in orderState.indices) return
        pushUndo()
        val a = orderState[from]
        orderState[from] = orderState[to]
        orderState[to] = a
        focusedSlot = if (focusedSlot == from) to else if (focusedSlot == to) from else focusedSlot
    }

    /**
     * Adds photos at the open slots, bounded by [CollageLayout.MAX_PHOTOS]. Already-present ids are
     * ignored. Returns the ids actually added so the caller can load only their previews. One undo
     * step for the whole addition.
     */
    fun addPhotos(ids: List<MediaId>): List<MediaId> {
        val room = (CollageLayout.MAX_PHOTOS - count).coerceAtLeast(0)
        if (room == 0) return emptyList()
        val accepted = ids.distinct().filter { it.value !in frameMapState }.take(room)
        if (accepted.isEmpty()) return emptyList()
        pushUndo()
        for (id in accepted) {
            orderState.add(id.value)
            frameMapState[id.value] = CollageFrame(id)
        }
        return accepted
    }

    /**
     * Replaces the photo at [index] (or the focused slot when [index] is null). The old frame is
     * removed; the new photo starts at fit. One undo step restores the old frame and order.
     */
    fun replacePhoto(index: Int, id: MediaId): MediaId? {
        if (index !in orderState.indices || frameMapState.containsKey(id.value)) return null
        val old = orderState[index]
        if (old == id.value) return null
        pushUndo()
        frameMapState.remove(old)
        orderState[index] = id.value
        frameMapState[id.value] = CollageFrame(id)
        return MediaId(old)
    }

    fun captureDraft(routeIds: List<Long>) =
        CollageDraft(routeIds, options, order.toList(), frameTransforms().filterValues { it != FrameTransform() })

    /** Restore framing by identity so a reordered or missing photo never inherits a neighbour's crop. */
    fun restoreDraft(draft: CollageDraft) {
        options = draft.options
        // A non-empty draft is authoritative: it already reflects add/replace. Appending route
        // ids that the owner replaced away would resurrect them after process death.
        val restored =
            draft.order.filter { it in frameMapState }.distinct().take(CollageLayout.MAX_PHOTOS)
        val next = if (restored.isEmpty()) orderState.toList() else restored
        orderState.clear()
        orderState.addAll(next)
        val keep = orderState.toSet()
        frameMapState.keys.retainAll(keep)
        draft.framing.forEach { (id, transform) -> frameMapState[id]?.apply(transform) }
    }

    fun frameAt(index: Int): CollageFrame? = orderState.getOrNull(index)?.let(frameMap::get)

    fun frameFor(id: MediaId): CollageFrame? = frameMap[id.value]

    /** The published pixels are the new “not unsaved” baseline; further edits ask again. */
    fun markSaved() {
        initialOptions = options
        initialOrder = orderState.toList()
        for (frame in frames) frame.markSaved()
    }

    fun undo() {
        val previous = past.removeLastOrNull() ?: return
        future.add(snapshot())
        restore(previous)
    }

    fun redo() {
        val next = future.removeLastOrNull() ?: return
        past.add(snapshot())
        restore(next)
    }

    private fun restore(snapshot: CollageUndo) {
        options = snapshot.options
        orderState.clear()
        orderState.addAll(snapshot.order)
        frameMapState.clear()
        for (frame in snapshot.frames) frameMapState[frame.mediaId.value] = frame
        // The frame objects are shared, so their current values may be the edited ones. The
        // snapshot carries the values the person actually saw; reapply them.
        for (frame in snapshot.frames) {
            snapshot.transforms[frame.mediaId.value]?.let(frame::apply)
        }
        focusedSlot = -1
    }

    /** Removes one photo from the collage; the file is untouched. One undo step. */
    fun removeAt(index: Int): Boolean {
        if (count <= CollageLayout.MIN_PHOTOS) return false
        val id = orderState.getOrNull(index) ?: return false
        pushUndo()
        orderState.removeAt(index)
        frameMapState.remove(id)
        focusedSlot = -1
        return true
    }

    /**
     * One framing gesture is one undo step. The canvas calls this once, after touch slop, and
     * [endFrameEdit] when the finger lifts so an unchanged gesture does not leave a dead step.
     */
    fun beginFrameEdit() {
        frameStart = snapshot()
    }

    fun endFrameEdit() {
        val top = frameStart ?: return
        frameStart = null
        if (
            top.options == options &&
                top.order == orderState.toList() &&
                top.transforms == frameTransforms()
        ) {
            return
        }
        past.add(top)
        while (past.size > HISTORY_LIMIT) past.removeAt(0)
        future.clear()
    }

    /**
     * A discrete framing action (Align, Straighten, 90°, Reset). The snapshot stores the value
     * *before* the edit, so undo lands on what the person saw.
     */
    fun editFrame(index: Int, edit: (CollageFrame) -> Unit): Boolean {
        val frame = frameAt(index) ?: return false
        val before = frame.transform
        edit(frame)
        if (frame.transform == before) return false
        val transforms = frameTransforms().toMutableMap()
        transforms[frame.mediaId.value] = before
        past.add(CollageUndo(options, orderState.toList(), frames, transforms))
        while (past.size > HISTORY_LIMIT) past.removeAt(0)
        future.clear()
        return true
    }

    private fun frameTransforms(): Map<Long, FrameTransform> =
        frameMapState.values.associate { it.mediaId.value to it.transform }

    private fun snapshot(): CollageUndo =
        CollageUndo(options, orderState.toList(), frames, frameTransforms())

    private fun pushUndo() {
        past.add(snapshot())
        while (past.size > HISTORY_LIMIT) past.removeAt(0)
        future.clear()
    }

    fun aspectPixels(longEdge: Int): Pair<Int, Int> {
        val a = options.aspect
        val long = longEdge.coerceAtLeast(64)
        return if (a.w >= a.h) long to (long.toFloat() * a.h / a.w).roundToInt().coerceAtLeast(64)
        else (long.toFloat() * a.w / a.h).roundToInt().coerceAtLeast(64) to long
    }

    private companion object {
        const val HISTORY_LIMIT = 40
    }
}
