package app.luma.designsystem.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Elevation levels (BOARD 01: "Base surface: flat", "Elevated surface: gently floating"). */
enum class LumaElevationLevel {
    Flat,
    Raised,
    Floating,
    Modal,
}

/**
 * Elevation recipe for one level. Light theme: a warm, low-alpha RenderNode shadow (no blur passes,
 * so it's cheap). Dark theme: no shadow (it can't read on near-black); depth comes from the tonal
 * surface ([LumaColors.surfaceRaised] / [LumaColors.surfaceOverlay]) plus a 1dp
 * [LumaColors.edgeHighlight].
 */
@Immutable
class LumaElevationSpec(
    val shadowElevation: Dp,
    val ambientAlpha: Float,
    val spotAlpha: Float,
    val edge: Boolean,
)

@Immutable
class LumaElevation(
    val flat: LumaElevationSpec,
    val raised: LumaElevationSpec,
    val floating: LumaElevationSpec,
    val modal: LumaElevationSpec,
) {
    operator fun get(level: LumaElevationLevel): LumaElevationSpec =
        when (level) {
            LumaElevationLevel.Flat -> flat
            LumaElevationLevel.Raised -> raised
            LumaElevationLevel.Floating -> floating
            LumaElevationLevel.Modal -> modal
        }

    companion object {
        val Light =
            LumaElevation(
                flat = LumaElevationSpec(0.dp, 0f, 0f, edge = false),
                raised = LumaElevationSpec(2.dp, 0.05f, 0.06f, edge = false),
                floating = LumaElevationSpec(8.dp, 0.06f, 0.10f, edge = false),
                modal = LumaElevationSpec(16.dp, 0.08f, 0.12f, edge = false),
            )
        val Dark =
            LumaElevation(
                flat = LumaElevationSpec(0.dp, 0f, 0f, edge = false),
                raised = LumaElevationSpec(0.dp, 0f, 0f, edge = true),
                floating = LumaElevationSpec(0.dp, 0f, 0f, edge = true),
                modal = LumaElevationSpec(0.dp, 0f, 0f, edge = true),
            )
    }
}

/**
 * Applies the theme's shadow for [spec]. The edge highlight is drawn by
 * [app.luma.designsystem.foundation.LumaSurface].
 */
@Stable
fun Modifier.lumaShadow(spec: LumaElevationSpec, shape: Shape, shadowColor: Color): Modifier =
    if (spec.shadowElevation == 0.dp) this
    else
        shadow(
            elevation = spec.shadowElevation,
            shape = shape,
            clip = false,
            ambientColor = shadowColor.copy(alpha = spec.ambientAlpha),
            spotColor = shadowColor.copy(alpha = spec.spotAlpha),
        )
