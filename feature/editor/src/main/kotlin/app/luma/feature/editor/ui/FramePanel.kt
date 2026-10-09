package app.luma.feature.editor.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selectableGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaRatioTile
import app.luma.designsystem.component.LumaStraightenRuler
import app.luma.designsystem.component.LumaToolbarAction
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.editor.EditorSession
import app.luma.feature.editor.recipe.RatioPreset

/** Presets that live behind More (spec: More opens 3:2, 16:9, custom). */
internal val MorePresets = listOf(RatioPreset.ThreeTwo, RatioPreset.SixteenNine, RatioPreset.Custom)

/**
 * Frame controls (mock 10): ratio tiles with the orientation swap, the straighten ruler with reset
 * and numeric entry, rotate/flip, and Suggest frame. Recomposes only when the ratio lock changes;
 * the ruler and canvas read live values in draw.
 */
@Composable
internal fun FramePanel(
    session: EditorSession,
    onMoreRatios: () -> Unit,
    onNumericStraighten: () -> Unit,
    onSuggestFrame: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val aspect = session.aspect
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().semantics { selectableGroup() },
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val tile = Modifier.weight(1f)
            LumaRatioTile(
                label = "Free",
                icon = LumaIcons.Frame,
                selected = aspect.preset == RatioPreset.Free,
                onClick = { session.selectRatio(RatioPreset.Free) },
                modifier = tile,
                contentDescription = "Freeform",
            )
            LumaRatioTile(
                label = "Original",
                icon = LumaIcons.Image,
                selected = aspect.preset == RatioPreset.Original,
                onClick = { session.selectRatio(RatioPreset.Original) },
                modifier = tile,
            )
            LumaRatioTile(
                label = "1:1",
                icon = LumaIcons.RatioSquare,
                selected = aspect.preset == RatioPreset.Square,
                onClick = { session.selectRatio(RatioPreset.Square) },
                modifier = tile,
                contentDescription = "Square, 1 to 1",
            )
            LumaRatioTile(
                label = orientedLabel(RatioPreset.FourThree, aspect.portrait),
                icon = LumaIcons.Ratio43,
                selected = aspect.preset == RatioPreset.FourThree,
                onClick = { session.selectRatio(RatioPreset.FourThree) },
                modifier = tile,
                contentDescription = if (aspect.portrait && aspect.preset == RatioPreset.FourThree) "3 to 4" else "4 to 3",
            )
            // More shows the active hidden preset in its place, so the selection is always visible.
            val hidden = aspect.preset.takeIf { it in MorePresets }
            LumaRatioTile(
                label = if (hidden != null) aspectLabel(aspect) else "More",
                icon = when (hidden) {
                    RatioPreset.ThreeTwo -> EditorGlyphs.Ratio32
                    RatioPreset.SixteenNine -> EditorGlyphs.Ratio169
                    RatioPreset.Custom -> EditorGlyphs.Custom
                    else -> LumaIcons.MoreHoriz
                },
                selected = hidden != null,
                onClick = onMoreRatios,
                modifier = tile,
                contentDescription = if (hidden != null) "More ratios, ${hidden.label} selected" else "More ratios",
            )
            Spacer(Modifier.width(1.dp).height(40.dp).background(LumaTheme.colors.divider))
            LumaRatioTile(
                label = null,
                icon = LumaIcons.Swap,
                selected = false,
                onClick = { session.swapOrientation() },
                modifier = Modifier.semantics { role = Role.Button },
                contentDescription =
                    if (aspect.canSwap) {
                        if (aspect.portrait) "Switch to landscape" else "Switch to portrait"
                    } else "Swap orientation, not available for this ratio",
            )
        }
        Spacer(Modifier.height(16.dp))
        Box(Modifier.observeManipulation(session)) {
            LumaStraightenRuler(
                degrees = { session.straighten },
                onDegreesChange = { d ->
                    if (session.isManipulating) session.setStraighten(d) else session.straightenTo(d)
                },
                onReset = { session.straightenTo(0f) },
                onRequestNumericEntry = onNumericStraighten,
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LumaToolbarAction(EditorGlyphs.RotateLeft, "Rotate", onClick = { session.rotate() })
            LumaToolbarAction(EditorGlyphs.FlipHorizontal, "Flip", onClick = { session.flip() })
            LumaToolbarAction(LumaIcons.Reset, "Reset", onClick = { session.resetGeometry() })
            Spacer(Modifier.weight(1f))
            LumaButton(
                text = "Suggest frame",
                onClick = onSuggestFrame,
                style = LumaButtonStyle.Secondary,
                leadingIcon = LumaIcons.Sparkle,
            )
        }
    }
}

/** "16:9", "9:16", "5:4"… as the lock is currently oriented. */
internal fun aspectLabel(a: app.luma.feature.editor.recipe.AspectChoice): String =
    when (a.preset) {
        RatioPreset.Custom -> {
            val long = maxOf(a.customW, a.customH)
            val short = minOf(a.customW, a.customH)
            if (a.portrait) "$short:$long" else "$long:$short"
        }
        else -> orientedLabel(a.preset, a.portrait)
    }

private fun orientedLabel(p: RatioPreset, portrait: Boolean): String =
    if (portrait && p.longSide != p.shortSide) "${fmt(p.shortSide)}:${fmt(p.longSide)}" else p.label

private fun fmt(v: Float) = if (v == v.toInt().toFloat()) v.toInt().toString() else v.toString()

/**
 * Brackets a child control's gesture with begin/endManipulation without consuming anything: the
 * design-system sliders have no start/finish callbacks yet. One gesture = one undo step, and the
 * canvas shows its thirds grid while it's held.
 */
internal fun Modifier.observeManipulation(session: EditorSession): Modifier =
    pointerInput(session) {
        awaitPointerEventScope {
            while (true) {
                val first = awaitPointerEvent(PointerEventPass.Initial)
                if (first.changes.none { it.pressed }) continue
                session.beginManipulation()
                try {
                    while (true) {
                        val ev = awaitPointerEvent(PointerEventPass.Initial)
                        if (ev.changes.none { it.pressed }) break
                    }
                } finally {
                    session.endManipulation()
                }
            }
        }
    }
