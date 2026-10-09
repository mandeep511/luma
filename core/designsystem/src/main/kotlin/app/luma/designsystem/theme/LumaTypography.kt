package app.luma.designsystem.theme

import androidx.annotation.FontRes
import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.luma.designsystem.R

/**
 * Font families: the single swap point for every typeface in Luma.
 *
 * - [serifDisplay]: display and headline sizes (32 and 26sp). Gets the display optical size when
 *   the font supports it.
 * - [serifText]: section titles and editorial dates (18 to 21sp).
 * - [sans]: every control, label, status and body string. The spec reserves serif for editorial
 *   titles and dates.
 */
@Immutable
class LumaFontFamilies(
    val serifDisplay: FontFamily,
    val serifText: FontFamily,
    val sans: FontFamily,
    /** The wordmark (48sp and up): the largest optical size. Defaults to [serifDisplay]. */
    val serifBrand: FontFamily = serifDisplay,
)

/**
 * Luma's pairing is **Newsreader** (Production Type, OFL) for editorial serif and **Figtree** (Erik
 * Kennedy, OFL) for UI sans. Reasoning is in docs/design-system.md, section "Type".
 *
 * Both ship inside the APK as variable fonts (`res/font`, from github.com/google/fonts), so there
 * is no Play Services font provider, no download and no fallback swap: the first frame uses the
 * final faces on every build, including de-Googled ones. Their OFL texts ship as Java resources
 * under `licenses/`.
 */
object LumaFonts {

    /** Newsreader `opsz` for display and headline roles (26 to 32sp). Axis range 6 to 72. */
    const val SERIF_DISPLAY_OPSZ = 32f

    /** Newsreader `opsz` for section titles and dates (18 to 21sp); the font's own default. */
    const val SERIF_TEXT_OPSZ = 18f

    /** Newsreader `opsz` for the brand wordmark (48sp, first-run Welcome): the axis maximum. */
    const val SERIF_BRAND_OPSZ = 72f

    /** Default: the bundled variable fonts. */
    val Bundled: LumaFontFamilies by lazy { bundledVariable() }

    /** Platform fonts only. For tests that must not depend on font files. */
    val System =
        LumaFontFamilies(
            serifDisplay = FontFamily.Serif,
            serifText = FontFamily.Serif,
            sans = FontFamily.SansSerif,
        )

    /**
     * Bundled OFL variable fonts: `Newsreader[opsz,wght].ttf` (wght 200 to 800, opsz 6 to 72) and
     * `Figtree[wght].ttf` (wght 300 to 900), plus their italics. Every face sets `wght` explicitly
     * (Figtree's default instance is Light 300) and every serif face sets `opsz`, so display sizes
     * get Newsreader's finer display cut and dates keep the sturdier text cut. Variation axes need
     * API 26; minSdk is 29.
     *
     * The parameters exist so a flavor can swap in other files with the same axes.
     */
    @OptIn(ExperimentalTextApi::class)
    fun bundledVariable(
        @FontRes newsreader: Int = R.font.newsreader_variable,
        @FontRes newsreaderItalic: Int = R.font.newsreader_variable_italic,
        @FontRes figtree: Int = R.font.figtree_variable,
        @FontRes figtreeItalic: Int = R.font.figtree_variable_italic,
    ): LumaFontFamilies {
        fun serif(opsz: Float, weight: FontWeight, style: FontStyle) =
            Font(
                resId = if (style == FontStyle.Italic) newsreaderItalic else newsreader,
                weight = weight,
                style = style,
                variationSettings =
                    FontVariation.Settings(
                        FontVariation.weight(weight.weight),
                        FontVariation.Setting("opsz", opsz),
                    ),
            )
        fun serifFamily(opsz: Float) =
            FontFamily(
                serif(opsz, FontWeight.Normal, FontStyle.Normal),
                serif(opsz, FontWeight.Medium, FontStyle.Normal),
                serif(opsz, FontWeight.SemiBold, FontStyle.Normal),
                serif(opsz, FontWeight.Normal, FontStyle.Italic),
                serif(opsz, FontWeight.Medium, FontStyle.Italic),
            )
        fun sans(weight: FontWeight, style: FontStyle) =
            Font(
                resId = if (style == FontStyle.Italic) figtreeItalic else figtree,
                weight = weight,
                style = style,
                variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)),
            )
        return LumaFontFamilies(
            serifDisplay = serifFamily(SERIF_DISPLAY_OPSZ),
            serifText = serifFamily(SERIF_TEXT_OPSZ),
            sans =
                FontFamily(
                    sans(FontWeight.Normal, FontStyle.Normal),
                    sans(FontWeight.Medium, FontStyle.Normal),
                    sans(FontWeight.SemiBold, FontStyle.Normal),
                    sans(FontWeight.Normal, FontStyle.Italic),
                    sans(FontWeight.Medium, FontStyle.Italic),
                ),
            // One face: the wordmark is Regular only.
            serifBrand = FontFamily(serif(SERIF_BRAND_OPSZ, FontWeight.Normal, FontStyle.Normal)),
        )
    }
}

/**
 * Type roles. Sizes marked SPEC are from docs/spec.md; headline and section fill the spec's 18 to
 * 32sp gap that the mocks use (child titles, sheet and dialog titles, card headers).
 */
@Immutable
class LumaTypography(
    /** SPEC 32/36 serif: root titles "All", "Folders", "Explore", "Whose clothes?". */
    val display: TextStyle,
    /** 26/32 serif: child app bars, sheet titles, dialog titles, empty-state headlines. */
    val headline: TextStyle,
    /** 21/28 serif: card and section headers ("People", "Seen in 3 photos"). */
    val section: TextStyle,
    /** SPEC 18/24 serif: editorial date groups "24 Aug 2026 · Goa", viewer date. */
    val date: TextStyle,
    /** SPEC 18/24 sans: item and row titles, "3 selected". */
    val title: TextStyle,
    /** SPEC 16/20 sans medium: buttons, chips, segments, fields. */
    val control: TextStyle,
    /** 14/20 sans medium: dock labels, toolbar labels, compact pills. */
    val controlSmall: TextStyle,
    /** SPEC 14/20 sans: subtitles, metadata, helper text. */
    val body: TextStyle,
    /** SPEC 12/16 sans: labels, "Optional", "Generated preview", rail month. */
    val caption: TextStyle,
    /** 11/14 sans medium, tabular figures: on-media duration and count badges. */
    val badge: TextStyle,
    /** 48/52 serif, opsz 72, tracking -1.5%: the wordmark on first-run Welcome. */
    val brand: TextStyle,
) {
    // Derived variants, built once per typography so components never call TextStyle.copy() in
    // composition (list items, readouts and live counts recompose often).

    /** [control] at regular weight: chip labels. */
    val controlRegular: TextStyle = control.copy(fontWeight = FontWeight.Normal)

    /** [controlSmall] at regular weight: unselected tool labels, context pills. */
    val controlSmallRegular: TextStyle = controlSmall.copy(fontWeight = FontWeight.Normal)

    /** [title] at control size: names under covers and item cards. */
    val itemName: TextStyle = title.copy(fontSize = control.fontSize)

    /** Selection app bar title ("3 selected"), tabular so the count never shifts the bar. */
    val selectionTitle: TextStyle =
        title.copy(fontSize = headline.fontSize * 0.85f, fontFeatureSettings = "tnum")

    /** [title] with tabular figures: live numeric readouts (slider values, straighten angle). */
    val titleNumeric: TextStyle = title.copy(fontFeatureSettings = "tnum")

    /** [body] with tabular figures: counts that change in place ("4,200 of 8,240"). */
    val bodyNumeric: TextStyle = body.copy(fontFeatureSettings = "tnum")

    /**
     * Date bubble: caption size, medium, tabular figures so a right-anchored pill doesn't jitter.
     */
    val dateBubble: TextStyle =
        caption.copy(fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum")

    /** [headline] with tabular figures: large values that step in place (the money sheet). */
    val headlineNumeric: TextStyle = headline.copy(fontFeatureSettings = "tnum")

    /** Diagnostics hero and stat values: [title] semibold, tabular (diagnostics.md 3). */
    val statNumeric: TextStyle =
        title.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum")

    /** Chart axis text: 11sp regular, tabular (diagnostics.md 3). */
    val chartAxis: TextStyle =
        badge.copy(fontWeight = FontWeight.Normal, fontFeatureSettings = "tnum")

    /** Knob and in-control values: 10sp semibold, tabular (battery threshold knob). */
    val knobValue: TextStyle =
        badge.copy(
            fontSize = badge.fontSize * (10f / 11f),
            fontWeight = FontWeight.SemiBold,
            fontFeatureSettings = "tnum",
        )
}

private val Balanced =
    LineHeightStyle(
        alignment = LineHeightStyle.Alignment.Center,
        trim = LineHeightStyle.Trim.None,
    )

fun lumaTypography(fonts: LumaFontFamilies): LumaTypography =
    LumaTypography(
        display =
            TextStyle(
                fontFamily = fonts.serifDisplay,
                fontWeight = FontWeight.Normal,
                fontSize = 32.sp,
                lineHeight = 36.sp,
                letterSpacing = (-0.012).em,
                lineHeightStyle = Balanced,
            ),
        headline =
            TextStyle(
                fontFamily = fonts.serifDisplay,
                fontWeight = FontWeight.Normal,
                fontSize = 26.sp,
                lineHeight = 32.sp,
                letterSpacing = (-0.008).em,
                lineHeightStyle = Balanced,
            ),
        section =
            TextStyle(
                fontFamily = fonts.serifText,
                fontWeight = FontWeight.Normal,
                fontSize = 21.sp,
                lineHeight = 28.sp,
                letterSpacing = (-0.004).em,
                lineHeightStyle = Balanced,
            ),
        date =
            TextStyle(
                fontFamily = fonts.serifText,
                fontWeight = FontWeight.Normal,
                fontSize = 18.sp,
                lineHeight = 24.sp,
                letterSpacing = 0.em,
                lineHeightStyle = Balanced,
                fontFeatureSettings = "lnum",
            ),
        title =
            TextStyle(
                fontFamily = fonts.sans,
                fontWeight = FontWeight.Normal,
                fontSize = 18.sp,
                lineHeight = 24.sp,
                letterSpacing = 0.em,
                lineHeightStyle = Balanced,
            ),
        control =
            TextStyle(
                fontFamily = fonts.sans,
                fontWeight = FontWeight.Medium,
                fontSize = 16.sp,
                lineHeight = 20.sp,
                letterSpacing = 0.006.em,
                lineHeightStyle = Balanced,
            ),
        controlSmall =
            TextStyle(
                fontFamily = fonts.sans,
                fontWeight = FontWeight.Medium,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                letterSpacing = 0.008.em,
                lineHeightStyle = Balanced,
            ),
        body =
            TextStyle(
                fontFamily = fonts.sans,
                fontWeight = FontWeight.Normal,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                letterSpacing = 0.004.em,
                lineHeightStyle = Balanced,
            ),
        caption =
            TextStyle(
                fontFamily = fonts.sans,
                fontWeight = FontWeight.Normal,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                letterSpacing = 0.016.em,
                lineHeightStyle = Balanced,
            ),
        badge =
            TextStyle(
                fontFamily = fonts.sans,
                fontWeight = FontWeight.Medium,
                fontSize = 11.sp,
                lineHeight = 14.sp,
                letterSpacing = 0.02.em,
                lineHeightStyle = Balanced,
                fontFeatureSettings = "tnum",
            ),
        brand =
            TextStyle(
                fontFamily = fonts.serifBrand,
                fontWeight = FontWeight.Normal,
                fontSize = 48.sp,
                lineHeight = 52.sp,
                letterSpacing = (-0.015).em,
                lineHeightStyle = Balanced,
            ),
    )
