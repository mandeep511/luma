package app.luma.feature.editor.ui

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selectableGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaRatioTile
import app.luma.designsystem.component.LumaStraightenRuler
import app.luma.designsystem.component.LumaToolbarAction
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.editor.EditorSession
import app.luma.feature.editor.recipe.AspectChoice
import app.luma.feature.editor.recipe.RatioPreset

/** Presets that live behind More (spec: More opens 3:2, 16:9, custom; plus Wallpaper). */
internal val MorePresets = listOf(RatioPreset.ThreeTwo, RatioPreset.SixteenNine, RatioPreset.Custom)

/** Order for the [ / ] keyboard shortcuts (adaptive-layouts.md §8). */
internal val RatioCycle =
    listOf(
        RatioPreset.Free,
        RatioPreset.Original,
        RatioPreset.Square,
        RatioPreset.FourThree,
        RatioPreset.ThreeTwo,
        RatioPreset.SixteenNine,
    )

/**
 * Frame controls (mock 10): ratio tiles with the orientation swap, the straighten ruler with reset
 * and numeric entry, rotate / flip / grid / reset, and Suggest frame. Recomposes only when the
 * ratio lock or a pinned toggle changes; the ruler and canvas read live values in draw.
 *
 * [grid] lays the six tiles out as a 3 × 2 grid (phone landscape end panel, adaptive-layouts.md)
 * and moves Suggest frame into the ratio overflow to save height.
 */
@Composable
internal fun FramePanel(
    session: EditorSession,
    onMoreRatios: () -> Unit,
    onNumericStraighten: () -> Unit,
    onSuggestFrame: () -> Unit,
    modifier: Modifier = Modifier,
    grid: Boolean = false,
) {
    val aspect = session.aspect
    Column(modifier.fillMaxWidth()) {
        if (grid) {
            Column(
                Modifier.fillMaxWidth().semantics { selectableGroup() },
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FreeTile(session, aspect, Modifier.weight(1f))
                    OriginalTile(session, aspect, Modifier.weight(1f))
                    SquareTile(session, aspect, Modifier.weight(1f))
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FourThreeTile(session, aspect, Modifier.weight(1f))
                    MoreTile(aspect, onMoreRatios, Modifier.weight(1f))
                    SwapTile(session, aspect, Modifier.weight(1f))
                }
            }
        } else {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
                val fits = maxWidth >= 318.dp * scale
                val more = aspect.preset in MorePresets
                Row(
                    Modifier.fillMaxWidth()
                        .then(if (fits && !more) Modifier else Modifier.horizontalScroll(androidx.compose.foundation.rememberScrollState()))
                        .semantics { selectableGroup() }
                        .padding(horizontal = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val slot = if (fits && !more) Modifier.weight(1f) else Modifier.width(58.dp * scale)
                    FreeTile(session, aspect, slot)
                    OriginalTile(session, aspect, slot)
                    SquareTile(session, aspect, slot)
                    FourThreeTile(session, aspect, slot)
                    MoreTile(aspect, onMoreRatios, if (more) Modifier.width(108.dp * scale) else slot)
                    SwapTile(session, aspect, slot)
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        LumaStraightenRuler(
            degrees = { session.straighten },
            onDegreesChange = session::setStraighten,
            onReset = { session.straightenTo(0f) },
            onRequestNumericEntry = onNumericStraighten,
            onValueChangeStarted = session::beginManipulation,
            onValueChangeFinished = session::endManipulation,
        )
        Spacer(Modifier.height(8.dp))
        BoxWithConstraints(Modifier.fillMaxWidth()) {
        Row(
            Modifier.horizontalScroll(androidx.compose.foundation.rememberScrollState()).widthIn(min = maxWidth),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LumaToolbarAction(LumaIcons.Rotate90, "Rotate", onClick = { session.rotate() })
            LumaToolbarAction(LumaIcons.FlipHorizontal, "Flip", onClick = { session.flip() })
            val pinned = session.gridPinned
            LumaToolbarAction(
                LumaIcons.Grid,
                "Grid",
                onClick = { session.gridPinned = !pinned },
                selected = pinned,
                modifier =
                    Modifier.semantics {
                        role = Role.Switch
                        stateDescription =
                            if (pinned) "Thirds grid pinned" else "Thirds grid while editing"
                    },
            )
            LumaToolbarAction(LumaIcons.Reset, "Reset", onClick = { session.resetGeometry() })
            if (!grid) {
                LumaToolbarAction(
                    LumaIcons.Sparkle,
                    "Suggest",
                    modifier = Modifier.semantics { contentDescription = "Suggest frame" },
                    onClick = onSuggestFrame,
                )
            }
        }
        }
        if (grid) {
            Spacer(Modifier.height(8.dp))
            LumaButton(
                text = "Suggest frame",
                onClick = onSuggestFrame,
                style = LumaButtonStyle.Secondary,
                leadingIcon = LumaIcons.Sparkle,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun FreeTile(session: EditorSession, aspect: AspectChoice, modifier: Modifier) =
    LumaRatioTile(
        label = "Free",
        icon = LumaIcons.RatioFree,
        selected = aspect.preset == RatioPreset.Free,
        onClick = { session.selectRatio(RatioPreset.Free) },
        modifier = modifier,
        contentDescription = "Freeform",
    )

@Composable
private fun OriginalTile(session: EditorSession, aspect: AspectChoice, modifier: Modifier) =
    LumaRatioTile(
        label = "As shot",
        contentDescription = "Original aspect ratio",
        icon = LumaIcons.RatioOriginal,
        selected = aspect.preset == RatioPreset.Original,
        onClick = { session.selectRatio(RatioPreset.Original) },
        modifier = modifier,
    )

@Composable
private fun SquareTile(session: EditorSession, aspect: AspectChoice, modifier: Modifier) =
    LumaRatioTile(
        label = "1:1",
        icon = LumaIcons.RatioSquare,
        selected = aspect.preset == RatioPreset.Square,
        onClick = { session.selectRatio(RatioPreset.Square) },
        modifier = modifier,
        contentDescription = "Square, 1 to 1",
    )

@Composable
private fun FourThreeTile(session: EditorSession, aspect: AspectChoice, modifier: Modifier) {
    val portrait = aspect.portrait && aspect.preset == RatioPreset.FourThree
    LumaRatioTile(
        label = if (portrait) "3:4" else "4:3",
        icon = LumaIcons.Ratio43,
        selected = aspect.preset == RatioPreset.FourThree,
        onClick = { session.selectRatio(RatioPreset.FourThree) },
        modifier = modifier,
        contentDescription = if (portrait) "3 to 4" else "4 to 3",
    )
}

/** More shows the active hidden preset in its place, so the selection is always visible. */
@Composable
private fun MoreTile(aspect: AspectChoice, onMoreRatios: () -> Unit, modifier: Modifier) {
    val hidden = aspect.preset.takeIf { it in MorePresets }
    LumaRatioTile(
        label = if (hidden != null) aspectLabel(aspect) else "More",
        icon =
            when {
                aspect.wallpaper -> LumaIcons.Phone
                hidden == RatioPreset.ThreeTwo -> LumaIcons.Ratio32
                hidden == RatioPreset.SixteenNine -> LumaIcons.Ratio169
                hidden == RatioPreset.Custom -> EditorGlyphs.Custom
                else -> LumaIcons.MoreHoriz
            },
        selected = hidden != null,
        onClick = onMoreRatios,
        modifier = modifier,
        contentDescription =
            if (hidden != null) "More ratios, ${aspectLabel(aspect)} selected" else "More ratios",
    )
}

@Composable
private fun SwapTile(session: EditorSession, aspect: AspectChoice, modifier: Modifier) =
    LumaRatioTile(
        label = null,
        icon = LumaIcons.Swap,
        selected = false,
        onClick = { session.swapOrientation() },
        modifier = modifier.semantics { role = Role.Button },
        contentDescription =
            if (aspect.canSwap) {
                if (aspect.portrait) "Switch to landscape" else "Switch to portrait"
            } else {
                "Swap orientation, not available for this ratio"
            },
    )

/** "16:9", "9:16", "5:4", "Wallpaper"… as the lock is currently oriented. */
internal fun aspectLabel(a: AspectChoice): String =
    when {
        a.wallpaper -> "Wallpaper"
        a.preset == RatioPreset.Custom -> {
            val long = maxOf(a.customW, a.customH)
            val short = minOf(a.customW, a.customH)
            if (a.portrait) "$short:$long" else "$long:$short"
        }
        else -> orientedLabel(a.preset, a.portrait)
    }

private fun orientedLabel(p: RatioPreset, portrait: Boolean): String =
    if (portrait && p.longSide != p.shortSide && p.longSide > 0f) {
        "${fmt(p.shortSide)}:${fmt(p.longSide)}"
    } else {
        p.label
    }

private fun fmt(v: Float) = if (v == v.toInt().toFloat()) v.toInt().toString() else v.toString()
