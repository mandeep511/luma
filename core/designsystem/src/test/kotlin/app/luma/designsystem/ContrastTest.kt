package app.luma.designsystem

import androidx.compose.ui.graphics.Color
import app.luma.designsystem.theme.LumaColorSchemes
import app.luma.designsystem.theme.LumaColors
import app.luma.designsystem.theme.LumaComponentTokens
import app.luma.designsystem.theme.LumaContrast
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Asserts WCAG contrast for every text and control pairing the components use, in both themes.
 * Text: 4.5:1 (AA body). Control boundaries and state glyphs: 3:1 (WCAG 1.4.11). Run with:
 * ./gradlew :core:designsystem:testDebugUnitTest
 */
class ContrastTest {

    private data class Pair(val name: String, val fg: Color, val bg: Color, val min: Float)

    private fun pairs(c: LumaColors): List<Pair> {
        val grounds =
            listOf(
                "canvas" to c.canvas,
                "surface" to c.surface,
                "surfaceRaised" to c.surfaceRaised,
                "surfaceOverlay" to c.surfaceOverlay,
            )
        val tinted =
            listOf(
                "accentContainer" to c.accentContainer,
                "surfaceTint" to c.surfaceTint,
                "selectionFill" to c.selectionFill,
            )
        val text = LumaContrast.TEXT
        val ui = LumaContrast.LARGE_TEXT_OR_UI
        return buildList {
            (grounds + tinted + ("accentContainerPressed" to c.accentContainerPressed)).forEach {
                (n, bg) ->
                add(Pair("content on $n", c.content, bg, text))
            }
            grounds.forEach { (n, bg) ->
                add(Pair("contentSecondary on $n", c.contentSecondary, bg, text))
                add(Pair("accent (links) on $n", c.accent, bg, text))
                add(Pair("error on $n", c.error, bg, text))
                add(Pair("success on $n", c.success, bg, text))
                add(Pair("outline (control boundary) on $n", c.outline, bg, ui))
                add(Pair("focusRing on $n", c.focusRing, bg, ui))
            }
            tinted.forEach { (n, bg) ->
                add(Pair("contentSecondaryOnTint on $n", c.contentSecondaryOnTint, bg, text))
                add(Pair("accent on $n", c.accent, bg, text))
            }
            add(
                Pair(
                    "onAccentContainer on accentContainer (primary button)",
                    c.onAccentContainer,
                    c.accentContainer,
                    text,
                )
            )
            add(
                Pair(
                    "onAccentContainer on accentContainerPressed",
                    c.onAccentContainer,
                    c.accentContainerPressed,
                    text,
                )
            )
            add(Pair("error on errorContainer", c.error, c.errorContainer, text))
            add(Pair("onDestructive on destructive", c.onDestructive, c.destructive, text))
            add(Pair("onAccent tick on accent (checkbox)", c.onAccent, c.accent, ui))
            val sw = LumaComponentTokens.from(c).switch
            grounds.forEach { (n, bg) ->
                add(Pair("switch ON track on $n", sw.checkedTrack, bg, ui))
            }
            add(Pair("switch ON track vs OFF track", sw.checkedTrack, sw.uncheckedTrack, ui))
            add(Pair("switch ON thumb (ivory) on ON track", sw.checkedThumb, sw.checkedTrack, ui))
            add(
                Pair(
                    "switch OFF thumb (outline) on OFF track",
                    sw.uncheckedThumb,
                    sw.uncheckedTrack,
                    ui,
                )
            )
            add(Pair("switch OFF border on surface", sw.uncheckedBorder, c.surface, ui))
            add(Pair("focusRing on accentContainer", c.focusRing, c.accentContainer, ui))
        }
    }

    private fun check(name: String, colors: LumaColors) {
        val failures =
            pairs(colors).mapNotNull { p ->
                val r = LumaContrast.ratio(p.fg, p.bg)
                println("%-6s %-58s %5.2f:1 (min %.1f)".format(name, p.name, r, p.min))
                if (r + 1e-3f < p.min) "${p.name}: %.2f < %.1f".format(r, p.min) else null
            }
        assertTrue("$name contrast failures:\n" + failures.joinToString("\n"), failures.isEmpty())
    }

    @Test fun pearlLightMeetsWcag() = check("light", LumaColorSchemes.PearlLight)

    @Test fun pearlDarkMeetsWcag() = check("dark", LumaColorSchemes.PearlDark)

    @Test
    fun specMutedOnSandStillFails_documentingWhyOnTintRoleExists() {
        // The spec value is kept for canvas/surface. It must never be used on sand: 3.96:1.
        val r =
            LumaContrast.ratio(
                LumaColorSchemes.PearlLight.contentSecondary,
                LumaColorSchemes.PearlLight.accentContainer,
            )
        assertTrue(r < 4.5f)
    }

    @Test
    fun dynamicAccentIsContrastGuarded() {
        listOf(Color(0xFFFFE08A), Color(0xFF9FD3FF), Color(0xFF3B1F0F)).forEach { seed ->
            listOf(LumaColorSchemes.PearlLight, LumaColorSchemes.PearlDark).forEach { base ->
                val tuned = base.withAccent(seed)
                listOf(tuned.canvas, tuned.surface, tuned.surfaceOverlay, tuned.accentContainer)
                    .forEach { bg ->
                        val r = LumaContrast.ratio(tuned.accent, bg)
                        assertTrue("accent $seed on ${bg} = $r", r >= 4.5f)
                    }
            }
        }
    }
}
