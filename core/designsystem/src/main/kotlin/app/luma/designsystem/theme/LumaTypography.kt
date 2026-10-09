package app.luma.designsystem.theme

import androidx.annotation.FontRes
import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.DeviceFontFamilyName
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.googlefonts.Font as GoogleFontFace
import androidx.compose.ui.text.googlefonts.GoogleFont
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
)

/**
 * Luma's pairing is **Newsreader** (Production Type, OFL) for editorial serif and **Figtree** (Erik
 * Kennedy, OFL) for UI sans. Reasoning is in docs/design-system.md, section "Type".
 */
object LumaFonts {

    private val provider =
        GoogleFont.Provider(
            providerAuthority = "com.google.android.gms.fonts",
            providerPackage = "com.google.android.gms",
            certificates = R.array.luma_gms_fonts_certs,
        )

    private val newsreader = GoogleFont("Newsreader")
    private val figtree = GoogleFont("Figtree")

    /**
     * Default: Google Play Services downloadable fonts, with platform fonts as synchronous
     * fallbacks. Text renders in the fallback until the download lands, then swaps without a blank
     * frame. Call [preload] at app start so the swap happens before first draw.
     */
    val Downloadable: LumaFontFamilies by lazy {
        val serif =
            FontFamily(
                GoogleFontFace(newsreader, provider, FontWeight.Normal),
                GoogleFontFace(newsreader, provider, FontWeight.Medium),
                Font(DeviceFontFamilyName("serif"), FontWeight.Normal),
                Font(DeviceFontFamilyName("serif"), FontWeight.Medium),
            )
        LumaFontFamilies(
            serifDisplay = serif,
            serifText = serif,
            sans =
                FontFamily(
                    GoogleFontFace(figtree, provider, FontWeight.Normal),
                    GoogleFontFace(figtree, provider, FontWeight.Medium),
                    GoogleFontFace(figtree, provider, FontWeight.SemiBold),
                    Font(DeviceFontFamilyName("sans-serif"), FontWeight.Normal),
                    Font(DeviceFontFamilyName("sans-serif-medium"), FontWeight.Medium),
                    Font(DeviceFontFamilyName("sans-serif-medium"), FontWeight.SemiBold),
                ),
        )
    }

    /**
     * Platform fonts only. Use for de-Googled builds until bundled fonts are added, and for tests.
     */
    val System =
        LumaFontFamilies(
            serifDisplay = FontFamily.Serif,
            serifText = FontFamily.Serif,
            sans = FontFamily.SansSerif,
        )

    /**
     * Bundled OFL variable fonts (F-Droid and other non-GMS builds). Pass resource ids from the
     * flavor that ships `newsreader_variable.ttf` (`Newsreader[opsz,wght].ttf`) and
     * `figtree_variable.ttf` (`Figtree[wght].ttf`). Uses real optical sizes: 36 for display and 16
     * for text. Variable-font axes need API 26.
     */
    @OptIn(ExperimentalTextApi::class)
    fun bundledVariable(
        @FontRes newsreaderVariable: Int,
        @FontRes figtreeVariable: Int,
    ): LumaFontFamilies {
        fun serif(opsz: Float, weight: FontWeight) =
            Font(
                resId = newsreaderVariable,
                weight = weight,
                variationSettings =
                    FontVariation.Settings(
                        FontVariation.weight(weight.weight),
                        FontVariation.Setting("opsz", opsz),
                    ),
            )
        fun sans(weight: FontWeight) =
            Font(
                resId = figtreeVariable,
                weight = weight,
                variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)),
            )
        return LumaFontFamilies(
            serifDisplay = FontFamily(serif(36f, FontWeight.Normal), serif(36f, FontWeight.Medium)),
            serifText = FontFamily(serif(16f, FontWeight.Normal), serif(16f, FontWeight.Medium)),
            sans =
                FontFamily(
                    sans(FontWeight.Normal),
                    sans(FontWeight.Medium),
                    sans(FontWeight.SemiBold),
                ),
        )
    }

    /**
     * Warms the font cache (e.g. from Application.onCreate scope) so first frames use final faces.
     */
    suspend fun preload(families: LumaFontFamilies, resolver: FontFamily.Resolver) {
        resolver.preload(families.serifDisplay)
        resolver.preload(families.serifText)
        resolver.preload(families.sans)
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
)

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
    )
