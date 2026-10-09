package app.luma.designsystem.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/**
 * Layer 3 of 3: component tokens, derived only from [LumaColors]. A theme overrides a component by
 * passing a modified [LumaComponentTokens] to [LumaTheme]; components never read raw palette
 * values.
 *
 * Press and hover are not listed here: [app.luma.designsystem.foundation.LumaIndication] draws them
 * in the draw phase with [LumaColors.stateOverlay], so pressing never recomposes.
 */
@Immutable
class LumaButtonColors(
    val container: Color,
    val content: Color,
    val border: Color,
    val disabledContainer: Color,
    val disabledContent: Color,
    val disabledBorder: Color,
)

@Immutable
class LumaSelectableColors(
    val container: Color,
    val selectedContainer: Color,
    val content: Color,
    val selectedContent: Color,
    val secondaryContent: Color,
    val selectedSecondaryContent: Color,
    val border: Color,
    val selectedBorder: Color,
    val disabledContent: Color,
)

@Immutable
class LumaToggleColors(
    /** Switch: track; checkbox/radio: box border. */
    val uncheckedTrack: Color,
    val uncheckedBorder: Color,
    val uncheckedThumb: Color,
    val checkedTrack: Color,
    val checkedBorder: Color,
    val checkedThumb: Color,
    val checkmark: Color,
    val disabledAlpha: Float,
)

@Immutable
class LumaFieldColors(
    val container: Color,
    val content: Color,
    val placeholder: Color,
    val label: Color,
    val border: Color,
    val focusedBorder: Color,
    val errorBorder: Color,
    val errorText: Color,
    val disabledContainer: Color,
    val disabledContent: Color,
    val cursor: Color,
)

@Immutable
class LumaMediaTileColors(
    val placeholder: Color,
    val selectionStroke: Color,
    val badgeFill: Color,
    val badgeCheck: Color,
    val badgeRingUnselected: Color,
    val onMedia: Color,
    val badgeScrim: Color,
    /** Dimming when a tile is unavailable (offline source). */
    val unavailableVeil: Color,
)

@Immutable
class LumaComponentTokens(
    val primaryButton: LumaButtonColors,
    val secondaryButton: LumaButtonColors,
    val textButton: LumaButtonColors,
    val destructiveButton: LumaButtonColors,
    val iconButton: LumaButtonColors,
    val segmented: LumaSelectableColors,
    val chip: LumaSelectableColors,
    val dock: LumaSelectableColors,
    val radioCard: LumaSelectableColors,
    val switch: LumaToggleColors,
    val check: LumaToggleColors,
    val field: LumaFieldColors,
    val mediaTile: LumaMediaTileColors,
) {
    companion object {
        fun from(c: LumaColors): LumaComponentTokens =
            LumaComponentTokens(
                primaryButton =
                    LumaButtonColors(
                        container = c.accentContainer,
                        content = c.onAccentContainer,
                        border = Color.Transparent,
                        disabledContainer = c.disabledContainer,
                        disabledContent = c.contentDisabled,
                        disabledBorder = Color.Transparent,
                    ),
                // Secondary uses the 3:1 outline: mock 19's taupe "Cancel" outline (the board's
                // pale
                // line outline read 1.33:1).
                secondaryButton =
                    LumaButtonColors(
                        container = Color.Transparent,
                        content = c.content,
                        border = c.outline,
                        disabledContainer = Color.Transparent,
                        disabledContent = c.contentDisabled,
                        disabledBorder = c.divider,
                    ),
                textButton =
                    LumaButtonColors(
                        container = Color.Transparent,
                        content = c.accent,
                        border = Color.Transparent,
                        disabledContainer = Color.Transparent,
                        disabledContent = c.contentDisabled,
                        disabledBorder = Color.Transparent,
                    ),
                destructiveButton =
                    LumaButtonColors(
                        container = c.destructive,
                        content = c.onDestructive,
                        border = Color.Transparent,
                        disabledContainer = c.disabledContainer,
                        disabledContent = c.contentDisabled,
                        disabledBorder = Color.Transparent,
                    ),
                iconButton =
                    LumaButtonColors(
                        container = Color.Transparent,
                        content = c.content,
                        border = Color.Transparent,
                        disabledContainer = Color.Transparent,
                        disabledContent = c.contentDisabled,
                        disabledBorder = Color.Transparent,
                    ),
                segmented =
                    LumaSelectableColors(
                        container = c.surface,
                        selectedContainer = c.accentContainer,
                        content = c.contentSecondary,
                        selectedContent = c.onAccentContainer,
                        secondaryContent = c.contentSecondary,
                        selectedSecondaryContent = c.contentSecondaryOnTint,
                        border = c.divider,
                        selectedBorder = Color.Transparent,
                        disabledContent = c.contentDisabled,
                    ),
                chip =
                    LumaSelectableColors(
                        container = c.surface,
                        selectedContainer = c.accentContainer,
                        content = c.content,
                        selectedContent = c.onAccentContainer,
                        secondaryContent = c.contentSecondary,
                        selectedSecondaryContent = c.contentSecondaryOnTint,
                        border = c.divider,
                        selectedBorder = c.selectionFillStroke,
                        disabledContent = c.contentDisabled,
                    ),
                dock =
                    LumaSelectableColors(
                        container = c.surfaceRaised,
                        selectedContainer = c.accentContainer,
                        content = c.contentSecondary,
                        selectedContent = c.onAccentContainer,
                        secondaryContent = c.contentSecondary,
                        selectedSecondaryContent = c.contentSecondaryOnTint,
                        border = c.edgeHighlight,
                        selectedBorder = Color.Transparent,
                        disabledContent = c.contentDisabled,
                    ),
                radioCard =
                    LumaSelectableColors(
                        container = Color.Transparent,
                        selectedContainer = c.selectionFill,
                        content = c.content,
                        selectedContent = c.content,
                        secondaryContent = c.contentSecondary,
                        selectedSecondaryContent = c.contentSecondaryOnTint,
                        // The radio ring (3:1 or better) identifies the control; the card border is
                        // decorative, so it follows mock 19.
                        border = c.divider,
                        selectedBorder = c.selectionFillStroke,
                        disabledContent = c.contentDisabled,
                    ),
                // Switch follows mock 11 (sand track + taupe thumb) with a 3:1 outline track so the
                // OFF state and the track boundary meet WCAG 1.4.11. State is also carried by thumb
                // position and size, never by colour alone.
                switch =
                    LumaToggleColors(
                        uncheckedTrack = c.surface,
                        uncheckedBorder = c.outline,
                        uncheckedThumb = c.outline,
                        checkedTrack = c.accentContainer,
                        checkedBorder = c.selectionFillStroke,
                        checkedThumb = c.content,
                        checkmark = c.accentContainer,
                        disabledAlpha = 0.38f,
                    ),
                check =
                    LumaToggleColors(
                        uncheckedTrack = Color.Transparent,
                        uncheckedBorder = c.outline,
                        uncheckedThumb = Color.Transparent,
                        checkedTrack = c.accent,
                        checkedBorder = c.accent,
                        checkedThumb = c.accent,
                        checkmark = c.onAccent,
                        disabledAlpha = 0.38f,
                    ),
                field =
                    LumaFieldColors(
                        container = c.surface,
                        content = c.content,
                        placeholder = c.contentSecondary,
                        label = c.contentSecondary,
                        border = c.outline,
                        focusedBorder = c.focusRing,
                        errorBorder = c.error,
                        errorText = c.error,
                        disabledContainer = c.disabledContainer,
                        disabledContent = c.contentDisabled,
                        cursor = c.accent,
                    ),
                mediaTile =
                    LumaMediaTileColors(
                        placeholder = c.surfacePlaceholder,
                        selectionStroke = c.selectionStroke,
                        badgeFill = c.surface.copy(alpha = 0.94f),
                        badgeCheck = c.content,
                        badgeRingUnselected = c.onMedia,
                        onMedia = c.onMedia,
                        badgeScrim = c.mediaBadgeScrim,
                        unavailableVeil = c.canvas.copy(alpha = 0.45f),
                    ),
            )
    }
}
