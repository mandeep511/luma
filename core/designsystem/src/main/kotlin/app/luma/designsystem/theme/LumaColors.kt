package app.luma.designsystem.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import app.luma.designsystem.theme.LumaPalette as P

/**
 * Layer 2 of 3: semantic color roles.
 *
 * A role names a job ("secondary text on a tinted fill"), never a hue. Components and component
 * tokens read only these roles. A new theme (high contrast, dynamic accent, a seasonal edition) is
 * a new [LumaColors] instance; no component changes.
 *
 * Rules for content pairs (enforced by `ContrastTest`):
 * - `content*` on any `canvas`/`surface*` role: 4.5:1 or better.
 * - `contentSecondaryOnTint` is the only secondary text allowed on `accentContainer`, `surfaceTint`
 *   and `selectionFill`.
 * - `outline` (control boundaries) is 3:1 or better on every surface. `divider` is decorative only.
 */
@Immutable
class LumaColors(
    val isDark: Boolean,
    // Grounds
    /** App background behind everything. */
    val canvas: Color,
    /** Cards, list cards, inline containers. Tonal level 1. */
    val surface: Color,
    /** Floating chrome: dock, AI Search, selection toolbar, context pill. Tonal level 2. */
    val surfaceRaised: Color,
    /** Modal layers: sheets, dialogs, snackbar. Tonal level 3. */
    val surfaceOverlay: Color,
    /** Quiet informational tint: review banners, icon wells. */
    val surfaceTint: Color,
    /** Empty media tile / image placeholder. */
    val surfacePlaceholder: Color,
    // Content
    val content: Color,
    val contentSecondary: Color,
    /** Secondary text on sand, tint and selected fills (the spec muted fails there: 3.96:1). */
    val contentSecondaryOnTint: Color,
    val contentDisabled: Color,
    // Accent
    /** Links, focus, checks, radios, progress, AI sparkle. */
    val accent: Color,
    /** Glyph or label drawn on a solid [accent] fill (checkbox tick). */
    val onAccent: Color,
    /** Primary action fill, active segment, active dock item. */
    val accentContainer: Color,
    val accentContainerPressed: Color,
    val onAccentContainer: Color,
    // Selection
    /** Outline around selected tiles, people, tray items. Always paired with a check or ring. */
    val selectionStroke: Color,
    /** Selected row/card fill. */
    val selectionFill: Color,
    val selectionFillStroke: Color,
    // Lines
    /** Decorative hairlines: dividers, date-header rule. Not a control boundary. */
    val divider: Color,
    /** Control boundary: fields, unchecked boxes, switch track, outline buttons. 3:1 or better. */
    val outline: Color,
    val focusRing: Color,
    // Disabled
    val disabledContainer: Color,
    // Status (status cues only, never decoration)
    val success: Color,
    val error: Color,
    val errorContainer: Color,
    val destructive: Color,
    val onDestructive: Color,
    // Interaction state layers (drawn by LumaIndication, never recompose)
    /** Overlay color for press and hover. Alpha comes from [LumaStateAlphas]. */
    val stateOverlay: Color,
    // Media and overlays
    /** Glyphs and strokes drawn directly on photos. */
    val onMedia: Color,
    /** Small scrim behind on-media badges (duration, favorite). */
    val mediaBadgeScrim: Color,
    /**
     * Full-bleed ground behind video editing. Video is an emissive medium: a near-black stage in
     * both themes removes letterbox seams and makes the picture the only light source. The
     * surrounding chrome stays the theme's own surface.
     */
    val mediaStage: Color,
    /** Round buttons floating on photos (pin, overflow on folder covers). */
    val mediaControl: Color,
    /** Area outside the crop frame. */
    val cropScrim: Color,
    /** Modal scrim behind sheets and dialogs. */
    val scrim: Color,
    val skeletonBase: Color,
    val skeletonHighlight: Color,
    /**
     * 1dp edge on floating surfaces in dark mode, where shadows cannot read. Transparent in light.
     */
    val edgeHighlight: Color,
    /** Warm shadow color for light-theme elevation. */
    val shadow: Color,
    // First run (docs/design/first-run.md section 3)
    /** Tile ground before pixels arrive, and the empty-frame mat. */
    val tileUnexposed: Color,
    /** Inner mat of an empty frame on the welcome wall. */
    val wallMat: Color,
    /** Develop flash layer over a revealing tile (drawn from 55% alpha to 0). */
    val exposure: Color,
) {

    fun copy(
        isDark: Boolean = this.isDark,
        canvas: Color = this.canvas,
        surface: Color = this.surface,
        surfaceRaised: Color = this.surfaceRaised,
        surfaceOverlay: Color = this.surfaceOverlay,
        surfaceTint: Color = this.surfaceTint,
        surfacePlaceholder: Color = this.surfacePlaceholder,
        content: Color = this.content,
        contentSecondary: Color = this.contentSecondary,
        contentSecondaryOnTint: Color = this.contentSecondaryOnTint,
        contentDisabled: Color = this.contentDisabled,
        accent: Color = this.accent,
        onAccent: Color = this.onAccent,
        accentContainer: Color = this.accentContainer,
        accentContainerPressed: Color = this.accentContainerPressed,
        onAccentContainer: Color = this.onAccentContainer,
        selectionStroke: Color = this.selectionStroke,
        selectionFill: Color = this.selectionFill,
        selectionFillStroke: Color = this.selectionFillStroke,
        divider: Color = this.divider,
        outline: Color = this.outline,
        focusRing: Color = this.focusRing,
        disabledContainer: Color = this.disabledContainer,
        success: Color = this.success,
        error: Color = this.error,
        errorContainer: Color = this.errorContainer,
        destructive: Color = this.destructive,
        onDestructive: Color = this.onDestructive,
        stateOverlay: Color = this.stateOverlay,
        onMedia: Color = this.onMedia,
        mediaBadgeScrim: Color = this.mediaBadgeScrim,
        mediaStage: Color = this.mediaStage,
        mediaControl: Color = this.mediaControl,
        cropScrim: Color = this.cropScrim,
        scrim: Color = this.scrim,
        skeletonBase: Color = this.skeletonBase,
        skeletonHighlight: Color = this.skeletonHighlight,
        edgeHighlight: Color = this.edgeHighlight,
        shadow: Color = this.shadow,
        tileUnexposed: Color = this.tileUnexposed,
        wallMat: Color = this.wallMat,
        exposure: Color = this.exposure,
    ) =
        LumaColors(
            isDark,
            canvas,
            surface,
            surfaceRaised,
            surfaceOverlay,
            surfaceTint,
            surfacePlaceholder,
            content,
            contentSecondary,
            contentSecondaryOnTint,
            contentDisabled,
            accent,
            onAccent,
            accentContainer,
            accentContainerPressed,
            onAccentContainer,
            selectionStroke,
            selectionFill,
            selectionFillStroke,
            divider,
            outline,
            focusRing,
            disabledContainer,
            success,
            error,
            errorContainer,
            destructive,
            onDestructive,
            stateOverlay,
            onMedia,
            mediaBadgeScrim,
            mediaStage,
            mediaControl,
            cropScrim,
            scrim,
            skeletonBase,
            skeletonHighlight,
            edgeHighlight,
            shadow,
            tileUnexposed,
            wallMat,
            exposure,
        )

    /**
     * Dynamic-accent hook: swaps the bronze family for [accent] while keeping contrast. [accent] is
     * nudged toward [content] until it reaches 4.5:1 on [accentContainer] and every ground, so a
     * wallpaper-derived hue can never produce unreadable links.
     */
    fun withAccent(accent: Color): LumaColors {
        val grounds = listOf(canvas, surface, surfaceRaised, surfaceOverlay)
        var tuned = accent
        var t = 0f
        while (t <= 1f) {
            tuned = lerp(accent, content, t)
            val okOnGrounds = grounds.all { LumaContrast.ratio(tuned, it) >= 4.5f }
            val container = containerFor(tuned)
            if (okOnGrounds && LumaContrast.ratio(tuned, container) >= 4.5f) break
            t += 0.05f
        }
        val container = containerFor(tuned)
        return copy(
            accent = tuned,
            focusRing = tuned,
            accentContainer = container,
            accentContainerPressed = stateOverlay.copy(alpha = 0.09f).compositeOver(container),
            selectionStroke = lerp(container, tuned, 0.45f),
        )
    }

    private fun containerFor(accent: Color): Color =
        if (isDark) accent.copy(alpha = 0.22f).compositeOver(surface)
        else accent.copy(alpha = 0.16f).compositeOver(surface)
}

/** Alpha values for state overlays, per theme. Light overlays darken, dark overlays lift. */
@Immutable
class LumaStateAlphas(
    val pressed: Float,
    val hovered: Float,
    val dragged: Float,
)

object LumaColorSchemes {

    /** The approved pearl theme (spec colors, with the a11y fixes applied as separate roles). */
    val PearlLight =
        LumaColors(
            isDark = false,
            canvas = P.Ivory100,
            surface = P.Ivory50,
            surfaceRaised = P.Ivory50,
            surfaceOverlay = P.Ivory50,
            surfaceTint = P.Ivory200,
            surfacePlaceholder = P.Ivory400,
            content = P.Taupe900,
            contentSecondary = P.Taupe600,
            contentSecondaryOnTint = P.Taupe650,
            contentDisabled = P.Taupe350,
            accent = P.Bronze700,
            onAccent = P.Ivory50,
            accentContainer = P.Sand200,
            accentContainerPressed = P.Sand300,
            onAccentContainer = P.Taupe900,
            selectionStroke = P.Sand400,
            selectionFill = P.Ivory150,
            selectionFillStroke = P.Sand350,
            divider = P.Taupe200,
            outline = P.Taupe450,
            focusRing = P.Bronze700,
            disabledContainer = P.Ivory300,
            success = P.Moss700,
            error = P.Brick700,
            errorContainer = P.Brick100,
            destructive = P.Brick700,
            onDestructive = P.White,
            stateOverlay = P.Umber800,
            onMedia = P.Ivory50,
            mediaBadgeScrim = P.Black.copy(alpha = 0.32f),
            mediaStage = P.Night950,
            mediaControl = P.Ivory50.copy(alpha = 0.90f),
            cropScrim = P.Black.copy(alpha = 0.45f),
            scrim = P.Taupe900.copy(alpha = 0.32f),
            skeletonBase = P.Ivory400,
            skeletonHighlight = P.Ivory300,
            edgeHighlight = Color.Transparent,
            shadow = P.Taupe900,
            tileUnexposed = P.Ivory450,
            wallMat = P.Ivory250,
            exposure = P.Ivory25,
        )

    /**
     * Umber night: the dark counterpart. Designed, not inverted (see docs/design-system.md): a warm
     * near-black ground so photos pop, tonal layers instead of shadows, a deep dune container
     * instead of pale sand, and bronze lifted to stay restrained but legible.
     */
    val PearlDark =
        LumaColors(
            isDark = true,
            canvas = P.Night950,
            surface = P.Night900,
            surfaceRaised = P.Night850,
            surfaceOverlay = P.Night800,
            surfaceTint = P.Dune800,
            surfacePlaceholder = P.Night870,
            content = P.Parchment100,
            contentSecondary = P.Parchment400,
            contentSecondaryOnTint = P.Parchment350,
            contentDisabled = P.Parchment700,
            accent = P.Bronze300,
            onAccent = P.Night950,
            accentContainer = P.Dune700,
            accentContainerPressed = P.Dune650,
            onAccentContainer = P.Parchment100,
            selectionStroke = P.Dune300,
            selectionFill = P.Dune800,
            selectionFillStroke = P.Dune500,
            divider = P.Night760,
            outline = P.Parchment600,
            focusRing = P.Bronze300,
            disabledContainer = P.Night820,
            success = P.Moss300,
            error = P.Brick300,
            errorContainer = P.Brick900,
            destructive = P.Brick600,
            onDestructive = P.Linen50,
            stateOverlay = P.Parchment100,
            onMedia = P.Parchment100,
            mediaBadgeScrim = P.Black.copy(alpha = 0.40f),
            mediaStage = P.Night950,
            mediaControl = P.Night850.copy(alpha = 0.88f),
            cropScrim = P.Black.copy(alpha = 0.55f),
            scrim = P.Black.copy(alpha = 0.56f),
            skeletonBase = P.Night870,
            skeletonHighlight = P.Night780,
            edgeHighlight = P.Parchment100.copy(alpha = 0.07f),
            shadow = P.Black,
            tileUnexposed = P.Night880,
            wallMat = P.Night920,
            exposure = P.Night740,
        )

    val LightStateAlphas = LumaStateAlphas(pressed = 0.09f, hovered = 0.045f, dragged = 0.12f)
    val DarkStateAlphas = LumaStateAlphas(pressed = 0.10f, hovered = 0.05f, dragged = 0.14f)
}
