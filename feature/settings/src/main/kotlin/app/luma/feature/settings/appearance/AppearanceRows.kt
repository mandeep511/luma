package app.luma.feature.settings.appearance

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.luma.core.preferences.SettingDescriptor
import app.luma.core.preferences.SettingKeys
import app.luma.designsystem.component.LumaSegmentedControl
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.theme.LumaColorSchemes
import app.luma.designsystem.theme.LumaColors
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.settings.SettingsController
import app.luma.feature.settings.ui.CustomRow
import app.luma.feature.settings.ui.SettingRow
import app.luma.feature.settings.ui.changedState
import app.luma.feature.settings.ui.state
import app.luma.feature.settings.ui.subtitleState

/** Custom rows for the Appearance page, by registry id. */
internal val appearanceRows: Map<String, CustomRow> =
    mapOf<String, CustomRow>(
        "appearance.theme" to { d, c, _ -> ThemePicker(d, c) },
        "appearance.grid_columns" to { d, c, a -> GridDensityPicker(d, c, a) },
    )

/** Stored token and visible name of each theme tile. */
private val ThemeTiles = listOf("system" to "Match Android", "light" to "Light", "dark" to "Dark")

/**
 * `LumaThemePicker`: three 3:4 preview tiles (diagonal split, light, dark). Selected: 2dp accent
 * ring and a check badge, so colour is never the only cue. Above 1.6x font scale the tiles become a
 * 2 + 1 grid. The row reads only `appearance.theme`.
 */
@Composable
private fun ThemePicker(d: SettingDescriptor, c: SettingsController) {
    val selected by c.state(SettingKeys.AppearanceTheme)
    val changed = c.changedState(SettingKeys.AppearanceTheme, d)
    val wide = LocalDensity.current.fontScale > 1.6f
    SettingRow(
        d.label,
        changed = changed,
        role = null,
        below = {
            if (wide) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        ThemeTiles.take(2).forEach { (token, name) ->
                            ThemeTile(token, name, selected == token, c, Modifier.weight(1f))
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        val (token, name) = ThemeTiles[2]
                        ThemeTile(token, name, selected == token, c, Modifier.weight(1f))
                        Box(Modifier.weight(1f))
                    }
                }
            } else {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    ThemeTiles.forEach { (token, name) ->
                        ThemeTile(token, name, selected == token, c, Modifier.weight(1f))
                    }
                }
            }
        },
    )
}

@Composable
private fun ThemeTile(
    token: String,
    name: String,
    selected: Boolean,
    c: SettingsController,
    modifier: Modifier,
) {
    val accent = LumaTheme.colors.accent
    val onAccent = LumaTheme.colors.onAccent
    val outline = LumaTheme.colors.divider
    Column(
        modifier.selectable(selected = selected, role = Role.RadioButton) {
            c.set(SettingKeys.AppearanceTheme, token)
        }
    ) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(3f / 4f).clip(LumaTheme.shapes.control).drawBehind {
                drawTheme(token)
                drawRoundRect(
                    outline,
                    cornerRadius = CornerRadius(12.dp.toPx()),
                    style = Stroke(1.dp.toPx()),
                )
                if (selected) {
                    val inset = 1.dp.toPx()
                    drawRoundRect(
                        accent,
                        Offset(inset, inset),
                        Size(size.width - inset * 2, size.height - inset * 2),
                        CornerRadius(11.dp.toPx()),
                        style = Stroke(2.dp.toPx()),
                    )
                    val r = 10.dp.toPx()
                    val center = Offset(size.width - r - 8.dp.toPx(), size.height - r - 8.dp.toPx())
                    drawCircle(accent, r, center)
                    val tick =
                        Path().apply {
                            moveTo(center.x - r * 0.45f, center.y)
                            lineTo(center.x - r * 0.1f, center.y + r * 0.35f)
                            lineTo(center.x + r * 0.5f, center.y - r * 0.3f)
                        }
                    drawPath(tick, onAccent, style = Stroke(1.8.dp.toPx()))
                }
            }
        )
        LumaText(
            name,
            Modifier.padding(top = 8.dp),
            style = LumaTheme.typography.controlSmallRegular,
            color = if (selected) LumaTheme.colors.content else LumaTheme.colors.contentSecondary,
        )
    }
}

/** A tiny screen in the given scheme: canvas, a title bar and a 3x2 photo grid. */
private fun DrawScope.drawScheme(s: LumaColors) {
    drawRect(s.canvas)
    val pad = size.width * 0.12f
    drawRoundRect(
        s.content,
        Offset(pad, pad),
        Size(size.width * 0.4f, size.height * 0.04f),
        CornerRadius(3f),
    )
    val gap = size.width * 0.04f
    val cell = (size.width - pad * 2 - gap * 2) / 3f
    val top = pad + size.height * 0.1f
    for (row in 0 until 3) for (col in 0 until 3) {
        drawRoundRect(
            if ((row + col) % 2 == 0) s.surfacePlaceholder else s.accentContainer,
            Offset(pad + col * (cell + gap), top + row * (cell * 1.2f + gap)),
            Size(cell, cell * 1.2f),
            CornerRadius(3f),
        )
    }
}

private fun DrawScope.drawTheme(token: String) {
    val light = LumaColorSchemes.PearlLight
    val dark = LumaColorSchemes.PearlDark
    when (token) {
        "light" -> drawScheme(light)
        "dark" -> drawScheme(dark)
        else -> {
            drawScheme(light)
            // Lower-right triangle in dark: the diagonal light/dark split.
            val tri =
                Path().apply {
                    moveTo(size.width, 0f)
                    lineTo(size.width, size.height)
                    lineTo(0f, size.height)
                    close()
                }
            clipPath(tri) { drawScheme(dark) }
        }
    }
}

/**
 * `LumaGridDensityPicker`: a live preview of the grid above a 3/4/5/7 control. The preview reads
 * the column count in draw only, so changing it redraws a 132dp box and nothing else. A value the
 * control does not offer (an older build's 2) is shown as the first stop, never as a number the
 * grid would not render.
 */
@Composable
private fun GridDensityPicker(d: SettingDescriptor, c: SettingsController, arg: String?) {
    val columns = c.state(SettingKeys.AppearanceGridColumns)
    val changed = c.changedState(SettingKeys.AppearanceGridColumns, d)
    val labels = remember(d.id) { d.options.map { it.label.substringBefore(' ') } }
    val index =
        remember(d.id, columns.value) {
            d.options.indexOfFirst { it.token == columns.value.toString() }.coerceAtLeast(0)
        }
    val shown = d.options[index].token.toInt()
    val tile = LumaTheme.colors.surfacePlaceholder
    val tileAlt = LumaTheme.colors.accentContainer
    val bg = LumaTheme.colors.surface
    SettingRow(
        d.label,
        subtitle = c.subtitleState(d, arg),
        changed = changed,
        role = null,
        below = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(
                    Modifier.fillMaxWidth()
                        .height(132.dp)
                        .clip(LumaTheme.shapes.control)
                        .drawBehind {
                            drawRect(bg)
                            val n = shown.coerceAtLeast(1)
                            val gap = 3.dp.toPx()
                            val cell = (size.width - gap * (n + 1)) / n
                            var row = 0
                            while (gap + row * (cell + gap) < size.height) {
                                for (col in 0 until n) {
                                    drawRoundRect(
                                        if ((row + col) % 2 == 0) tile else tileAlt,
                                        Offset(gap + col * (cell + gap), gap + row * (cell + gap)),
                                        Size(cell, cell),
                                        CornerRadius(2.dp.toPx()),
                                    )
                                }
                                row++
                            }
                        }
                )
                LumaSegmentedControl(
                    labels = labels,
                    selectedIndex = index,
                    onSelect = { i ->
                        c.set(SettingKeys.AppearanceGridColumns, d.options[i].token.toInt())
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
    )
}
