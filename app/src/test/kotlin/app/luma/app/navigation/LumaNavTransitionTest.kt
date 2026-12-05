package app.luma.app.navigation

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.TargetBasedAnimation
import androidx.compose.animation.core.VectorConverter
import androidx.compose.ui.unit.IntOffset
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The forward/back navigation contract (docs/design/motion.md 8i). The Compose specs are thin
 * wrappers over [navPageMotion], so these are the values the device actually animates: a push is
 * one full screen from the logical end plus an 18%-width parallax back, and Back is its exact
 * reverse. Both pages stay opaque, and no motion ever scales a scene or animates the container size.
 */
class LumaNavTransitionTest {
    private val delta = 0.0001f

    @Test
    fun pageMotionFinishesWithinTheSameBudgetOnPhonesAndWideScreens() {
        for (width in listOf(360, 1080, 2208, 4096)) {
            for (direction in listOf(-1, 1)) {
                val animation = TargetBasedAnimation(
                    navigationTravel(reduced = false),
                    IntOffset.VectorConverter,
                    IntOffset(width * direction, 0),
                    IntOffset.Zero,
                )
                assertEquals(180_000_000L, animation.durationNanos)
                assertTrue(abs(animation.getValueFromNanos(32_000_000L).x) < width)
                assertEquals(IntOffset.Zero, animation.getValueFromNanos(180_000_000L))
            }
        }
    }

    @Test
    fun overlayOwnsItsMotionWithoutASecondHostFadeOrScale() {
        for (reduced in listOf(false, true)) {
            for (rtl in listOf(false, true)) {
                val overlay = LumaNavTransitions(rtl, reduced).overlay
                assertEquals(EnterTransition.None, overlay.targetContentEnter)
                assertEquals(ExitTransition.None, overlay.initialContentExit)
                assertEquals(null, overlay.sizeTransform)
            }
        }
    }

    @Test
    fun aPushEntersFromTheEndAndRecedesTheOldPage() {
        val push = navPageMotion(back = false, rtl = false, reduced = false)
        assertEquals(1f, push.enterFraction, delta) // one full width from the right (LTR)
        assertEquals(-0.18f, push.exitFraction, delta) // 18% toward the left: depth, not a second slide
        assertTrue(push.travels)
        assertFalse("the arriving page is opaque", push.enterFades)
        assertFalse("the leaving page stays opaque; a fade would expose canvas at the seam", push.exitFades)
    }

    @Test
    fun backIsTheExactReverseOfThePush() {
        val push = navPageMotion(back = false, rtl = false, reduced = false)
        val back = navPageMotion(back = true, rtl = false, reduced = false)

        // The popped page leaves where the pushed page arrived; the previous one returns from
        // where the pushed page left. This is what keeps gesture-preview and commit continuous.
        assertEquals(push.enterFraction, back.exitFraction, delta)
        assertEquals(push.exitFraction, back.enterFraction, delta)
        assertEquals(1f, back.exitFraction, delta)
        assertEquals(-0.18f, back.enterFraction, delta)
        // The page underneath must stay opaque while the popped page slides away, otherwise the
        // background would show through the resulting gap.
        assertFalse(back.enterFades)
        assertFalse(back.exitFades)
    }

    @Test
    fun rightToLeftMirrorsTheAxisAndNothingElse() {
        val push = navPageMotion(back = false, rtl = true, reduced = false)
        val back = navPageMotion(back = true, rtl = true, reduced = false)

        // The logical end is the left in RTL: enter from -width, recede toward +width.
        assertEquals(-1f, push.enterFraction, delta)
        assertEquals(0.18f, push.exitFraction, delta)
        assertEquals(-1f, back.exitFraction, delta) // leaves toward the left (end)
        assertEquals(0.18f, back.enterFraction, delta)
    }

    @Test
    fun reducedMotionIsAShortCrossFadeWithNoTravel() {
        for (back in listOf(false, true)) {
            for (rtl in listOf(false, true)) {
                val reduced = navPageMotion(back = back, rtl = rtl, reduced = true)
                assertEquals(0f, reduced.enterFraction, delta)
                assertEquals(0f, reduced.exitFraction, delta)
                assertFalse(reduced.travels)
                assertTrue(reduced.enterFades)
                assertTrue(reduced.exitFades)
            }
        }
    }

    @Test
    fun everyDirectionMirrorsAndEveryPairIsInverse() {
        for (rtl in listOf(false, true)) {
            val push = navPageMotion(back = false, rtl = rtl, reduced = false)
            val back = navPageMotion(back = true, rtl = rtl, reduced = false)
            val sign = if (rtl) -1f else 1f

            assertEquals(sign, push.enterFraction, delta)
            assertEquals(-sign * 0.18f, push.exitFraction, delta)
            assertEquals(push.enterFraction, back.exitFraction, delta)
            assertEquals(push.exitFraction, back.enterFraction, delta)

            // Exactly one edge crosses a full width; the other only parallaxes, so the total
            // travel never doubles into a "both screens fly off" effect.
            val enter = abs(push.enterFraction)
            val exit = abs(push.exitFraction)
            assertEquals(1f, maxOf(enter, exit), delta)
            assertTrue(minOf(enter, exit) <= 0.18f)
        }
    }
}
