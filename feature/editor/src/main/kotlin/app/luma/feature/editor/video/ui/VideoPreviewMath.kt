package app.luma.feature.editor.video.ui

import androidx.compose.ui.geometry.Rect
import kotlin.math.min

/**
 * Where a clip is drawn inside the editor's preview stage.
 *
 * The stage is whatever space the layout gives it (a wide box above the controls on a phone, a tall
 * one beside the panel on a tablet). The video must keep **its own** aspect ratio there: filling
 * the stage stretches a portrait clip sideways, which is the reported bug. [fitRect] is the
 * letterbox: the largest centred rect with the source's aspect, touching the stage on one axis and
 * leaving a calm matte on the other.
 *
 * [widthPx] and [heightPx] are display dimensions (rotation already applied), which is what
 * [VideoSourceInfo] measures. Degenerate input (no measured size yet) fills the stage rather than
 * collapsing it, so the poster and the loading ring still have a home.
 */
internal object VideoPreviewMath {
    fun fitRect(boxW: Float, boxH: Float, widthPx: Int, heightPx: Int): Rect {
        if (boxW <= 0f || boxH <= 0f) return Rect.Zero
        if (widthPx <= 0 || heightPx <= 0) return Rect(0f, 0f, boxW, boxH)
        val scale = min(boxW / widthPx, boxH / heightPx)
        val w = widthPx * scale
        val h = heightPx * scale
        val left = (boxW - w) / 2f
        val top = (boxH - h) / 2f
        return Rect(left, top, left + w, top + h)
    }
}
