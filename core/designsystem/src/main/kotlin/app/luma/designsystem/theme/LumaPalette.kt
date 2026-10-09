package app.luma.designsystem.theme

import androidx.compose.ui.graphics.Color

/**
 * Layer 1 of 3: the raw palette.
 *
 * Raw values carry no meaning. Components never read them; only [LumaColors] factories do (layer
 * 2), and component tokens (layer 3) read [LumaColors]. To retune a hue, change it here and re-run
 * `ContrastTest`.
 *
 * Provenance: `SPEC` values come from docs/spec.md "Proposed colour tokens". `A11Y` values are the
 * smallest shift of a spec value that passes WCAG 2.2 for the pairing that failed (see
 * docs/design-system.md). `MOCK` values are read from design/mocks. `DARK` values were designed for
 * the warm dark theme.
 */
object LumaPalette {

    // Pearl (light) family
    /** SPEC canvas, "matte ivory". */
    val Ivory100 = Color(0xFFF6F2EB)
    /** SPEC surface. */
    val Ivory50 = Color(0xFFFFFCF6)
    /** MOCK info banner / icon well tint (mock 07 "Review 4 matches"). */
    val Ivory200 = Color(0xFFF1E8DA)
    /** MOCK selected radio-card fill (mock 19). */
    val Ivory150 = Color(0xFFF3E9DB)
    /** BOARD 06/07 disabled fill. */
    val Ivory300 = Color(0xFFEFEBE5)
    /** BOARD 07 skeleton tiles; also the empty-tile placeholder. */
    val Ivory400 = Color(0xFFE9E3DA)
    /** BOARD 07 skeleton bar / shimmer trough. */
    val Ivory500 = Color(0xFFDFD9D0)
    /** FIRST-RUN unexposed tile ground and empty-frame mat (first-run.md 3). */
    val Ivory450 = Color(0xFFECE4D7)
    /** FIRST-RUN inner mat of an empty frame on the welcome wall. */
    val Ivory250 = Color(0xFFEFE7DA)
    /** FIRST-RUN develop flash layer (fades from 55% to 0). */
    val Ivory25 = Color(0xFFFFF8EC)

    /** SPEC ink, "dark taupe". */
    val Taupe900 = Color(0xFF30261B)
    /** A11Y muted text on tinted fills (sand, info tint, selected fill): 4.5:1 or better. */
    val Taupe650 = Color(0xFF6F6254)
    /** SPEC muted. 4.64:1 on canvas, 5.06:1 on surface. */
    val Taupe600 = Color(0xFF786B5C)
    /** A11Y control boundary: 3.25:1 on canvas (line was 1.33:1). */
    val Taupe450 = Color(0xFF8F8578)
    /**
     * Disabled content: legible but clearly inactive (disabled UI is exempt from WCAG minimums).
     */
    val Taupe350 = Color(0xFF9E9283)
    /** SPEC line: decorative hairlines only (dividers, date rule). */
    val Taupe200 = Color(0xFFDDD3C5)

    /** SPEC bronze, the restrained accent. */
    val Bronze700 = Color(0xFF7A542E)
    /**
     * Warm umber used as the light-theme press/hover overlay (sand plus 9% gives board
     * 06's #E4D0B6).
     */
    val Umber800 = Color(0xFF6B4423)

    /** SPEC sand active fill. */
    val Sand200 = Color(0xFFEEDFCB)
    /** BOARD 06 primary pressed. */
    val Sand300 = Color(0xFFE4D0B6)
    /** MOCK 03/08/12/16 selection outline (sand gold). */
    val Sand400 = Color(0xFFD9BE96)
    /** MOCK 19 selected radio-card border. */
    val Sand350 = Color(0xFFD9C3A5)

    /** SPEC success status. */
    val Moss700 = Color(0xFF586A48)
    /** SPEC error / destructive status. */
    val Brick700 = Color(0xFF9A423C)
    /** BOARD 07 error icon-well tint. */
    val Brick100 = Color(0xFFF4DDD8)

    // Umber night (dark) family
    /**
     * DARK canvas: warm near-black. Not #000, so OLED pixels stay lit and scrolling doesn't smear.
     */
    val Night950 = Color(0xFF12100D)
    /** DARK surface (tonal level 1). */
    val Night900 = Color(0xFF1B1815)
    /** DARK raised surface (tonal level 2: dock, floating chips). */
    val Night850 = Color(0xFF231F1B)
    /** DARK overlay surface (tonal level 3: sheets, dialogs, snackbar). */
    val Night800 = Color(0xFF2B2621)
    /** DARK disabled fill. */
    val Night820 = Color(0xFF26221E)
    /** DARK placeholder / skeleton base. */
    val Night870 = Color(0xFF201C18)
    /** DARK skeleton highlight. */
    val Night780 = Color(0xFF2F2A25)
    /** DARK decorative hairline. */
    val Night760 = Color(0xFF332D27)
    /** FIRST-RUN DARK unexposed tile ground and empty-frame mat. */
    val Night880 = Color(0xFF1E1B17)
    /** FIRST-RUN DARK inner mat of an empty frame. */
    val Night920 = Color(0xFF1A1714)
    /** FIRST-RUN DARK develop flash layer. */
    val Night740 = Color(0xFF3A3229)

    /** DARK content: warm ivory, not pure white, to avoid halation next to bright photos. */
    val Parchment100 = Color(0xFFF1E9DD)
    /** DARK secondary content: 5.5:1 or better on every dark surface. */
    val Parchment400 = Color(0xFFA99B8A)
    /** DARK secondary content on tinted fills. */
    val Parchment350 = Color(0xFFB8AA98)
    /** DARK control boundary: 3:1 or better on every dark surface. */
    val Parchment600 = Color(0xFF807364)
    /** DARK disabled content. */
    val Parchment700 = Color(0xFF7A7064)

    /** DARK accent: bronze lifted for a dark ground and kept below "gold" saturation. */
    val Bronze300 = Color(0xFFCFA373)
    /**
     * DARK accent container: deep "dune" instead of pale sand, so it doesn't glare beside photos.
     */
    val Dune700 = Color(0xFF3B3127)
    /** DARK accent container pressed. */
    val Dune650 = Color(0xFF473B2F)
    /** DARK selection outline. */
    val Dune300 = Color(0xFFC9A574)
    /** DARK selected-fill border. */
    val Dune500 = Color(0xFF6E5A44)
    /** DARK selected-fill. */
    val Dune800 = Color(0xFF2F2821)

    /** DARK success. */
    val Moss300 = Color(0xFFA3BA8E)
    /** DARK error text / glyph. */
    val Brick300 = Color(0xFFE8907F)
    /** DARK destructive fill (carries [Linen50]). */
    val Brick600 = Color(0xFFA84B41)
    /** DARK error well. */
    val Brick900 = Color(0xFF3A221D)
    /** DARK on-destructive. */
    val Linen50 = Color(0xFFFFF6F0)

    // Diagnostics class ramp (docs/design/diagnostics.md 4.4): one bronze hue stepping in
    // lightness, validated as an ordinal palette for each surface.
    val ClassLight0 = Color(0xFF3F2410)
    val ClassLight1 = Color(0xFF66411F)
    val ClassLight2 = Color(0xFF8A6030)
    val ClassLight3 = Color(0xFFAD7F45)
    val ClassLight4 = Color(0xFFC59B63)
    val ClassDark0 = Color(0xFFF3D7AE)
    val ClassDark1 = Color(0xFFD9AD78)
    val ClassDark2 = Color(0xFFB48752)
    val ClassDark3 = Color(0xFF8C6A41)
    val ClassDark4 = Color(0xFF65503A)

    // Neutral media colors (shared by both themes)
    val White = Color(0xFFFFFFFF)
    val Black = Color(0xFF000000)
}
