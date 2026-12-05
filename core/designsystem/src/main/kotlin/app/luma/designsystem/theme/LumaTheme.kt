package app.luma.designsystem.theme

import android.animation.ValueAnimator
import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import app.luma.designsystem.foundation.LocalLumaShimmer
import app.luma.designsystem.foundation.LocalLumaTextMeasurer
import app.luma.designsystem.foundation.LumaIndication
import app.luma.designsystem.foundation.rememberLumaShimmerClock

// Tokens change rarely (theme switch, font load, a11y setting), so static locals: no per-read
// tracking cost, and a change recomposes the subtree, which is what a theme change needs anyway.
val LocalLumaColors = staticCompositionLocalOf { LumaColorSchemes.PearlLight }
val LocalLumaTypography = staticCompositionLocalOf { lumaTypography(LumaFonts.System) }
val LocalLumaShapes = staticCompositionLocalOf { LumaShapes() }
val LocalLumaSpacing = staticCompositionLocalOf { LumaSpacing() }
val LocalLumaLayout = staticCompositionLocalOf { LumaLayout() }
val LocalLumaMotion = staticCompositionLocalOf { LumaMotion() }
val LocalLumaElevation = staticCompositionLocalOf { LumaElevation.Light }
val LocalLumaHaptics = staticCompositionLocalOf { LumaHaptics() }
val LocalLumaStateAlphas = staticCompositionLocalOf { LumaColorSchemes.LightStateAlphas }
val LocalLumaComponents = staticCompositionLocalOf {
    LumaComponentTokens.from(LumaColorSchemes.PearlLight)
}

// These change per subtree (a sand button sets ink content), so they're dynamic locals.
val LocalLumaContentColor = compositionLocalOf { Color.Unspecified }
val LocalLumaTextStyle = compositionLocalOf { TextStyle.Default }

/**
 * Root of the Luma design system.
 *
 * Add a theme (high contrast, dynamic accent) by passing a different [colors] (and optionally
 * [components]); nothing else changes. Example: `colors =
 * LumaColorSchemes.PearlLight.withAccent(seed)`.
 *
 * @param fonts the single typeface swap point. Default is the bundled Newsreader + Figtree variable
 *   fonts ([LumaFonts.Bundled]).
 * @param reducedMotion defaults to the system "Remove animations" setting. Pass an app setting to
 *   override.
 * @param hapticsEnabled Luma's global haptics switch (the system setting is always honoured too).
 */
@Composable
fun LumaTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    colors: LumaColors = if (darkTheme) LumaColorSchemes.PearlDark else LumaColorSchemes.PearlLight,
    fonts: LumaFontFamilies = LumaFonts.Bundled,
    reducedMotion: Boolean = rememberSystemReducedMotion(),
    hapticsEnabled: Boolean = true,
    components: LumaComponentTokens = remember(colors) { LumaComponentTokens.from(colors) },
    content: @Composable () -> Unit,
) {
    val typography = remember(fonts) { lumaTypography(fonts) }
    val motion = remember(reducedMotion) { LumaMotion(reduced = reducedMotion) }
    val haptics = remember(hapticsEnabled) { LumaHaptics(enabled = hapticsEnabled) }
    val elevation = if (colors.isDark) LumaElevation.Dark else LumaElevation.Light
    val alphas =
        if (colors.isDark) LumaColorSchemes.DarkStateAlphas else LumaColorSchemes.LightStateAlphas
    val selection =
        remember(colors) {
            TextSelectionColors(
                handleColor = colors.accent,
                backgroundColor = colors.accent.copy(alpha = 0.28f),
            )
        }
    val shimmer = rememberLumaShimmerClock(enabled = !reducedMotion)
    // One measurer (with a larger cache) for all draw-phase text: tile badges, rail labels.
    val measurer = rememberTextMeasurer(cacheSize = 32)

    CompositionLocalProvider(
        LocalLumaColors provides colors,
        LocalLumaTypography provides typography,
        LocalLumaMotion provides motion,
        LocalLumaHaptics provides haptics,
        LocalLumaElevation provides elevation,
        LocalLumaStateAlphas provides alphas,
        LocalLumaComponents provides components,
        LocalLumaContentColor provides colors.content,
        LocalLumaTextStyle provides typography.body,
        LocalIndication provides LumaIndication.Default,
        LocalTextSelectionColors provides selection,
        LocalLumaShimmer provides shimmer,
        LocalLumaTextMeasurer provides measurer,
        content = content,
    )
}

/** Accessors. Example: `LumaTheme.colors.accent`, `LumaTheme.typography.display`. */
object LumaTheme {
    val colors: LumaColors
        @Composable @ReadOnlyComposable get() = LocalLumaColors.current

    val typography: LumaTypography
        @Composable @ReadOnlyComposable get() = LocalLumaTypography.current

    val shapes: LumaShapes
        @Composable @ReadOnlyComposable get() = LocalLumaShapes.current

    val spacing: LumaSpacing
        @Composable @ReadOnlyComposable get() = LocalLumaSpacing.current

    val layout: LumaLayout
        @Composable @ReadOnlyComposable get() = LocalLumaLayout.current

    val motion: LumaMotion
        @Composable @ReadOnlyComposable get() = LocalLumaMotion.current

    val elevation: LumaElevation
        @Composable @ReadOnlyComposable get() = LocalLumaElevation.current

    val haptics: LumaHaptics
        @Composable @ReadOnlyComposable get() = LocalLumaHaptics.current

    val components: LumaComponentTokens
        @Composable @ReadOnlyComposable get() = LocalLumaComponents.current

    val stateAlphas: LumaStateAlphas
        @Composable @ReadOnlyComposable get() = LocalLumaStateAlphas.current
}

/** Tracks the system "Remove animations" setting (animator duration scale 0) live. */
@Composable
fun rememberSystemReducedMotion(): Boolean {
    if (LocalInspectionMode.current) return false
    val context = LocalContext.current
    // `areAnimatorsEnabled` is a cached static check, not a ContentProvider read during the
    // composition of the theme (and of every preview that composes it). The observer below still
    // reads the setting when the user actually changes it.
    var reduced by remember(context) { mutableStateOf(!ValueAnimator.areAnimatorsEnabled()) }
    DisposableEffect(context) {
        val resolver = context.contentResolver
        val observer =
            object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) {
                    reduced = readReducedMotion(context)
                }
            }
        val uri = Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE)
        resolver.registerContentObserver(uri, false, observer)
        onDispose { resolver.unregisterContentObserver(observer) }
    }
    return reduced
}

private fun readReducedMotion(context: Context): Boolean =
    try {
        Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f,
        ) == 0f
    } catch (_: Exception) {
        false
    }
