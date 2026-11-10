package app.luma.feature.diagnostics.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import app.luma.designsystem.theme.LumaTheme

/**
 * The diagnostics chart tokens (diagnostics.md section 10): `diagBar`, `diagBarStrong`,
 * `diagTrack`, `diagGrid`, `diagErrTint`, neutral steps `diagN1..N6` (content mixed into the
 * surface at 78, 56, 40, 27, 17 and 10 percent) and the validated class ramp C0 to C4. They are
 * derived from semantic colour roles, never raw hexes, except the class ramp which was validated as
 * an ordinal palette for both surfaces and is specified as hex in section 4.4.
 */
@Immutable
class DiagColors(
    val surface: Color,
    val content: Color,
    val secondary: Color,
    val accent: Color,
    val error: Color,
    val bar: Color,
    val barStrong: Color,
    val track: Color,
    val grid: Color,
    val errTint: Color,
    val neutral: List<Color>,
    val classFill: List<Color>,
    val classInk: List<Color>,
)

private val ClassLight =
    listOf(0xFF3F2410, 0xFF66411F, 0xFF8A6030, 0xFFAD7F45, 0xFFC59B63).map { Color(it) }
private val ClassDark =
    listOf(0xFFF3D7AE, 0xFFD9AD78, 0xFFB48752, 0xFF8C6A41, 0xFF65503A).map { Color(it) }
private val InkLight =
    listOf(0xFFFFFCF6, 0xFFFFFCF6, 0xFFFFFCF6, 0xFF30261B, 0xFF30261B).map { Color(it) }
private val InkDark =
    listOf(0xFF30261B, 0xFF30261B, 0xFF1B1815, 0xFFF1E9DD, 0xFFF1E9DD).map { Color(it) }

@Composable
fun rememberDiagColors(): DiagColors {
    val c = LumaTheme.colors
    return remember(c) {
        fun mix(p: Float) = lerp(c.surface, c.content, p)
        DiagColors(
            surface = c.surface,
            content = c.content,
            secondary = c.contentSecondary,
            accent = c.accent,
            error = c.error,
            bar = mix(0.40f),
            barStrong = mix(0.56f),
            track = mix(0.10f),
            grid = mix(0.10f),
            errTint = lerp(c.surface, c.error, 0.22f),
            neutral = listOf(0.78f, 0.56f, 0.40f, 0.27f, 0.17f, 0.10f).map { mix(it) },
            classFill = if (c.isDark) ClassDark else ClassLight,
            classInk = if (c.isDark) InkDark else InkLight,
        )
    }
}
