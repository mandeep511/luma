package app.luma.feature.editor

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.luma.feature.editor.recipe.AdjustParam
import app.luma.feature.editor.recipe.Adjustments
import app.luma.feature.editor.recipe.AspectChoice
import app.luma.feature.editor.recipe.CropBox
import app.luma.feature.editor.recipe.CropMath
import app.luma.feature.editor.recipe.EditHistory
import app.luma.feature.editor.recipe.EditRecipe
import app.luma.feature.editor.recipe.EditStep
import app.luma.feature.editor.recipe.Geometry
import app.luma.feature.editor.recipe.IntSize2
import app.luma.feature.editor.recipe.MarkupNode
import app.luma.feature.editor.recipe.RatioPreset
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Carry spring (docs/design/motion.md: stiffness 600, critically damped) for ratio changes. */
internal val CarrySpring =
    spring<Float>(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 600f)

/**
 * Live editing state for one photo. Two layers:
 * - **Live values** (crop box, angle, adjustments) are individual float snapshot states. Gestures
 *   write them every frame; only draw lambdas read them, so a drag invalidates draw and nothing
 *   recomposes.
 * - **History** ([EditHistory] of immutable steps) changes only on commit: gesture end, a tap on a
 *   ratio, rotate, flip, reset, a finished markup shape. That is what the chrome (undo/redo, ratio
 *   tiles) observes. Markup is commit-level only: a shape in progress lives in the markup layer's
 *   own live state until it is finished.
 *
 * [srcW]/[srcH] are oriented source pixels. Every commit is reported to [onCommitted] so the owner
 * can persist the draft (process death) off the main thread.
 */
@Stable
class EditorSession(
    val srcW: Int,
    val srcH: Int,
    initial: EditHistory,
    /** Frame-clocked scope for animations; set by the composable that shows the session. */
    var animationScope: CoroutineScope? = null,
    private val onCommitted: (EditHistory) -> Unit = {},
) {
    var history: EditHistory by mutableStateOf(initial)
        private set

    /** The ratio lock (chrome state; changes only on taps and undo). */
    var aspect: AspectChoice by mutableStateOf(initial.present.aspect)
        private set

    var quarterTurns: Int by mutableIntStateOf(initial.present.recipe.geometry.quarterTurns)
        private set

    var flipH: Boolean by mutableStateOf(initial.present.recipe.geometry.flipH)
        private set

    private val straightenState = mutableFloatStateOf(initial.present.recipe.geometry.straighten)
    private val cxState = mutableFloatStateOf(0f)
    private val cyState = mutableFloatStateOf(0f)
    private val wState = mutableFloatStateOf(0f)
    private val hState = mutableFloatStateOf(0f)
    private val adjustStates = Array(Adjustments.Count) { mutableFloatStateOf(0f) }

    /** Number of active manipulations (gestures on the canvas or a control). Read in draw. */
    private val manipulations = mutableIntStateOf(0)

    /** Press-and-hold or the Compare toggle: draw the original adjustments. Read in draw. */
    private val comparingState = mutableStateOf(false)

    /** Committed markup, in drawing order. Changes only on commit and undo/redo. */
    var markup: List<MarkupNode> by mutableStateOf(initial.present.recipe.markup)
        private set

    /** Rule-of-thirds grid pinned on (spec: "appear during manipulation or when pinned"). */
    var gridPinned: Boolean by mutableStateOf(false)

    /** With a wallpaper lock: preview the clock and icon safe regions. */
    var showSafeRegions: Boolean by mutableStateOf(true)

    /** The display in pixels (portrait or landscape as held), for the wallpaper lock. */
    var displayW: Int = 1080
    var displayH: Int = 2400

    /**
     * Visual-only quarter-turn animation, degrees still to turn (90 -> 0). Read in draw by the
     * canvas.
     */
    val turnAnimation = Animatable(0f)

    /** Reduced motion: ratio changes and quarter turns snap. Set by the composable. */
    var reducedMotion: Boolean = false

    private var ratioJob: Job? = null
    private val scratch = CropBox()
    private val startBox = CropBox()

    init {
        applyStep(initial.present)
    }

    // ---- reads (call from draw/layout lambdas or derivedStateOf) ----

    val baseW: Float
        get() = CropMath.baseWidth(srcW, srcH, quarterTurns).toFloat()

    val baseH: Float
        get() = CropMath.baseHeight(srcW, srcH, quarterTurns).toFloat()

    val straighten: Float
        get() = straightenState.floatValue

    val isManipulating: Boolean
        get() = manipulations.intValue > 0

    var comparing: Boolean
        get() = comparingState.value
        set(value) {
            comparingState.value = value
        }

    fun readBox(out: CropBox): CropBox =
        out.set(cxState.floatValue, cyState.floatValue, wState.floatValue, hState.floatValue)

    fun adjust(param: AdjustParam): Float = adjustStates[param.ordinal].floatValue

    /** Writes the shader parameters for this frame; neutral while comparing. No allocation. */
    fun adjustInto(out: FloatArray) {
        val compare = comparingState.value
        for (i in adjustStates.indices) out[i] = if (compare) 0f else adjustStates[i].floatValue
    }

    /** Full-resolution output pixels of the live crop (source pixels; base = source scale). */
    fun outputSize(): IntSize2 =
        IntSize2(
            wState.floatValue.roundToInt().coerceAtLeast(1),
            hState.floatValue.roundToInt().coerceAtLeast(1),
        )

    fun lockedRatio(): Float? = aspect.ratio(baseW, baseH)

    // ---- live writes (gestures) ----

    fun writeBox(box: CropBox) {
        cxState.floatValue = box.cx
        cyState.floatValue = box.cy
        wState.floatValue = box.w
        hState.floatValue = box.h
    }

    fun beginManipulation() {
        ratioJob?.cancel()
        manipulations.intValue += 1
        readBox(startBox)
    }

    /** Ends a manipulation; the last one to end commits one undo step. */
    fun endManipulation() {
        manipulations.intValue = (manipulations.intValue - 1).coerceAtLeast(0)
        if (manipulations.intValue == 0) commit()
    }

    /** Straighten from the crop captured at [beginManipulation] (shrinks and grows back). */
    fun setStraighten(degrees: Float) {
        val d = degrees.coerceIn(-CropMath.MaxStraighten, CropMath.MaxStraighten)
        straightenState.floatValue = d
        val ref = if (isManipulating) startBox else readBox(CropBox())
        CropMath.straighten(ref, d, baseW, baseH, scratch)
        writeBox(scratch)
    }

    /** One-shot straighten (numeric entry, accessibility, reset): its own undo step. */
    fun straightenTo(degrees: Float) {
        beginManipulation()
        setStraighten(degrees)
        endManipulation()
    }

    fun setAdjust(param: AdjustParam, value: Float) {
        adjustStates[param.ordinal].floatValue = value.coerceIn(-1f, 1f)
    }

    fun resetAdjust(param: AdjustParam) {
        setAdjust(param, 0f)
        commit()
    }

    fun resetAllAdjust() {
        for (s in adjustStates) s.floatValue = 0f
        commit()
    }

    /** Replaces every adjustment in one undo step (a Look, or the measured Auto). */
    fun applyAdjustments(values: Adjustments) {
        var changed = false
        for (p in AdjustParam.entries) {
            if (adjustStates[p.ordinal].floatValue != values[p]) changed = true
            adjustStates[p.ordinal].floatValue = values[p]
        }
        if (changed) commit()
    }

    /** A copy for the Look rail's selected state; allocation is tiny and only on a commit read. */
    fun adjustmentsSnapshot(): Adjustments {
        val out = FloatArray(Adjustments.Count) { adjustStates[it].floatValue }
        return Adjustments.of(out)
    }

    // ---- discrete operations ----

    fun selectRatio(
        preset: RatioPreset,
        customW: Int = aspect.customW,
        customH: Int = aspect.customH,
    ) {
        val next =
            if (preset == aspect.preset && preset != RatioPreset.Custom) aspect
            else
                AspectChoice.fresh(preset, baseW, baseH).let {
                    if (preset == RatioPreset.Custom) it.copy(customW = customW, customH = customH)
                    else it
                }
        applyAspect(next)
    }

    /** More > Wallpaper: a lock with the display's shape (portrait), safe regions shown. */
    fun selectWallpaper() {
        showSafeRegions = true
        applyAspect(AspectChoice.wallpaper(displayW, displayH))
    }

    fun swapOrientation() {
        if (!aspect.canSwap) return
        applyAspect(aspect.swapped())
    }

    private fun applyAspect(next: AspectChoice) {
        aspect = next
        val r = next.ratio(baseW, baseH)
        if (r == null) {
            commit()
            return
        }
        val from = readBox(CropBox())
        val to = CropMath.reproject(from, straighten, r, baseW, baseH)
        animateBox(from, to)
        commitWith(boxOverride = to)
    }

    /** Counter-clockwise by default (the common "rotate" button); the crop and lock turn too. */
    fun rotate(clockwise: Boolean = false) {
        ratioJob?.cancel()
        val box = readBox(CropBox())
        CropMath.rotateQuarter(box, clockwise, baseW, baseH)
        quarterTurns = Math.floorMod(quarterTurns + if (clockwise) 1 else -1, 4)
        if (aspect.canSwap || aspect.preset == RatioPreset.Original) aspect = aspect.swapped()
        writeBox(box)
        if (!reducedMotion)
            animationScope?.launch {
                turnAnimation.snapTo(if (clockwise) -90f else 90f)
                turnAnimation.animateTo(0f, CarrySpring)
            }
        commit()
    }

    fun flip() {
        ratioJob?.cancel()
        val box = readBox(CropBox())
        CropMath.flip(box, baseW)
        flipH = !flipH
        straightenState.floatValue = -straightenState.floatValue
        writeBox(box)
        commit()
    }

    /** Resets geometry only (Frame's reset); adjustments stay. */
    fun resetGeometry() {
        ratioJob?.cancel()
        aspect = AspectChoice()
        quarterTurns = 0
        flipH = false
        straightenState.floatValue = 0f
        writeBox(CropBox(srcW / 2f, srcH / 2f, srcW.toFloat(), srcH.toFloat()))
        commit()
    }

    fun undo() {
        if (!history.canUndo) return
        history = history.undo()
        applyStep(history.present)
        onCommitted(history)
    }

    fun redo() {
        if (!history.canRedo) return
        history = history.redo()
        applyStep(history.present)
        onCommitted(history)
    }

    // ---- markup (commit-level) ----

    /** Apply all detected covers as a single reversible edit. */
    internal fun addCovers(covers: List<MarkupNode.Redact>): Int {
        val existing = markup.filterIsInstance<MarkupNode.Redact>().toHashSet()
        val additions = covers.filter { existing.add(it) }
        if (additions.isNotEmpty()) {
            markup = markup + additions
            commit()
        }
        return additions.size
    }

    fun addMarkup(node: MarkupNode) {
        markup = markup + node
        commit()
    }

    /** Replaces [old] (e.g. edited text) in place: one undo step. */
    fun replaceMarkup(old: MarkupNode, new: MarkupNode) {
        val i = markup.indexOfFirst { it === old }
        if (i < 0) return
        markup = markup.toMutableList().also { it[i] = new }.toList()
        commit()
    }

    fun removeMarkup(node: MarkupNode) {
        val next = markup.filterNot { it === node }
        if (next.size == markup.size) return
        markup = next
        commit()
    }

    /** Markup's Clear all: one undo step. */
    fun clearMarkup() {
        if (markup.isEmpty()) return
        markup = emptyList()
        commit()
    }

    /** Applies a suggested or restored recipe as one undo step. */
    fun applyRecipe(recipe: EditRecipe, lock: AspectChoice = AspectChoice()) {
        applyStep(EditStep(recipe, lock))
        commit()
    }

    val hasChanges: Boolean
        get() = history.canUndo

    fun currentRecipe(): EditRecipe = currentStep().recipe

    // ---- internals ----

    private fun animateBox(from: CropBox, to: CropBox) {
        ratioJob?.cancel()
        val box = CropBox()
        if (animationScope == null || reducedMotion) {
            writeBox(to)
            return
        }
        ratioJob = animationScope?.launch {
            val a = Animatable(0f)
            a.animateTo(1f, CarrySpring) {
                val t = value
                box.set(
                    from.cx + (to.cx - from.cx) * t,
                    from.cy + (to.cy - from.cy) * t,
                    from.w + (to.w - from.w) * t,
                    from.h + (to.h - from.h) * t,
                )
                writeBox(box)
            }
            writeBox(to)
        }
    }

    private fun currentStep(boxOverride: CropBox? = null): EditStep {
        val box = boxOverride ?: readBox(CropBox())
        val values = FloatArray(Adjustments.Count) { adjustStates[it].floatValue }
        return EditStep(
            recipe =
                EditRecipe(
                    geometry =
                        Geometry(
                            quarterTurns = quarterTurns,
                            flipH = flipH,
                            straighten = straighten,
                            crop = CropMath.toNorm(box, baseW, baseH),
                        ),
                    adjustments = Adjustments.of(values),
                    markup = markup,
                ),
            aspect = aspect,
        )
    }

    private fun commit() = commitWith(null)

    private fun commitWith(boxOverride: CropBox?) {
        val next = history.push(currentStep(boxOverride))
        if (next !== history) {
            history = next
            onCommitted(next)
        }
    }

    private fun applyStep(step: EditStep) {
        ratioJob?.cancel()
        val g = step.recipe.geometry
        aspect = step.aspect
        quarterTurns = g.quarterTurns
        flipH = g.flipH
        straightenState.floatValue = g.straighten
        writeBox(CropMath.fromNorm(g.crop, baseW, baseH))
        for (p in AdjustParam.entries) adjustStates[p.ordinal].floatValue =
            step.recipe.adjustments[p]
        markup = step.recipe.markup
    }
}
