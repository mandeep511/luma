package app.luma.feature.onboarding.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import app.luma.designsystem.theme.LumaTheme

/**
 * First-run tokens from docs/design/first-run.md §3 that are not in `:core:designsystem` yet. Each
 * maps to an existing semantic token so nothing is hard-coded; the design system will add the real
 * tokens (tileUnexposed, wallMat, exposure, type.brand) and these become one-line forwards.
 */
internal object OnboardingTokens {
    /** Tile ground before pixels arrive, and the empty-frame mat. */
    val tileUnexposed: Color
        @Composable @ReadOnlyComposable get() = LumaTheme.colors.surfacePlaceholder

    /** Inner mat of an empty frame. */
    val wallMat: Color
        @Composable @ReadOnlyComposable get() = LumaTheme.colors.surfaceTint

    /** Frame surface on the wall. */
    val wallFrame: Color
        @Composable @ReadOnlyComposable get() = LumaTheme.colors.surfaceRaised

    /** Develop flash layer, fades from 55% to 0. */
    val exposure: Color
        @Composable @ReadOnlyComposable get() = LumaTheme.colors.surface

    /** Wordmark (stand-in for type.brand, Newsreader 48/52). */
    val brand: TextStyle
        @Composable
        @ReadOnlyComposable
        get() = LumaTheme.typography.display.copy(fontSize = 48.sp, lineHeight = 52.sp)

    // Motion (first-run.md §3 and §15; motion.md owns the curves).
    const val DEVELOP_MS = 260
    const val HANG_MS = 420
    const val HANG_STAGGER_MS = 18
    const val REVEAL_STAGGER_MS = 22
    const val REVEAL_CAP_MS = 520
    const val FRAME_DEVELOP_STAGGER_MS = 40
    const val HANG_START_MS = 560
    const val WALL_FADE_MS = 240
    const val HANG_DEADLINE_MS = 300
}
