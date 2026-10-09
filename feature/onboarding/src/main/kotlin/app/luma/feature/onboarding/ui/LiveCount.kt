package app.luma.feature.onboarding.ui

import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import app.luma.designsystem.theme.LumaTheme
import java.text.NumberFormat
import java.util.Locale

/**
 * A live number as a leaf (first-run.md §16.1). [value] is read inside this composable only,
 * through `derivedStateOf` with [step] quantization, so only this Text recomposes, and only when
 * the shown value changes. Tabular figures in a slot measured once for [maxValue], so a digit-count
 * change never shifts the sentence around it.
 */
@Composable
fun LiveCount(
    value: () -> Int,
    maxValue: Int,
    modifier: Modifier = Modifier,
    step: Int = 1,
    style: TextStyle = LumaTheme.typography.bodyNumeric,
    color: Color = LumaTheme.colors.content,
) {
    val tnum =
        remember(style) { style.copy(fontFeatureSettings = "tnum", textAlign = TextAlign.End) }
    val format = remember { NumberFormat.getIntegerInstance(Locale.getDefault()) }
    val measurer = rememberTextMeasurer(cacheSize = 1)
    val density = LocalDensity.current
    val slot =
        remember(maxValue, tnum, density) {
            with(density) { measurer.measure(format.format(maxValue), tnum).size.width.toDp() }
        }
    val shown by remember(step) { derivedStateOf { quantize(value(), step) } }
    BasicText(
        text = format.format(shown),
        modifier = modifier.widthIn(min = slot),
        style = tnum,
        color = { color },
        maxLines = 1,
    )
}

/** Rounds down to [step] (counts to tens, MB to whole numbers). */
fun quantize(value: Int, step: Int): Int = if (step <= 1) value else value - value % step
