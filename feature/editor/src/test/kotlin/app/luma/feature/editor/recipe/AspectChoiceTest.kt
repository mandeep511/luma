package app.luma.feature.editor.recipe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AspectChoiceTest {
    private val eps = 1e-6f

    private fun ratio(c: AspectChoice, w: Float = 4000f, h: Float = 3000f) = c.ratio(w, h)!!

    @Test
    fun freeHasNoRatioAndIsUnlocked() {
        val c = AspectChoice(RatioPreset.Free)
        assertNull(c.ratio(4000f, 3000f))
        assertFalse(c.locked)
        assertTrue(AspectChoice(RatioPreset.Square).locked)
    }

    @Test
    fun presetRatiosLandscapeAndPortrait() {
        val expected =
            mapOf(
                RatioPreset.Square to 1f,
                RatioPreset.FourThree to 4f / 3f,
                RatioPreset.ThreeTwo to 3f / 2f,
                RatioPreset.SixteenNine to 16f / 9f,
            )
        for ((preset, r) in expected) {
            assertEquals("$preset landscape", r, ratio(AspectChoice(preset, portrait = false)), eps)
            assertEquals(
                "$preset portrait",
                1f / r,
                ratio(AspectChoice(preset, portrait = true)),
                eps,
            )
            // The photo's shape does not matter for fixed presets.
            assertEquals(r, ratio(AspectChoice(preset), 3000f, 4000f), eps)
        }
    }

    @Test
    fun customRatioIsOrientedRegardlessOfEntryOrder() {
        assertEquals(1.25f, ratio(AspectChoice(RatioPreset.Custom, customW = 5, customH = 4)), eps)
        assertEquals(1.25f, ratio(AspectChoice(RatioPreset.Custom, customW = 4, customH = 5)), eps)
        assertEquals(
            0.8f,
            ratio(AspectChoice(RatioPreset.Custom, portrait = true, customW = 5, customH = 4)),
            eps,
        )
        assertEquals(
            0.8f,
            ratio(AspectChoice(RatioPreset.Custom, portrait = true, customW = 4, customH = 5)),
            eps,
        )
    }

    @Test
    fun originalFollowsThePhoto() {
        // Landscape photo: unswapped is the photo ratio, swapped the inverse.
        val land = AspectChoice.fresh(RatioPreset.Original, 4000f, 3000f)
        assertFalse(land.portrait)
        assertEquals(4f / 3f, ratio(land, 4000f, 3000f), eps)
        assertEquals(3f / 4f, ratio(land.swapped(), 4000f, 3000f), eps)
        // Portrait photo.
        val port = AspectChoice.fresh(RatioPreset.Original, 3000f, 4000f)
        assertTrue(port.portrait)
        assertEquals(3f / 4f, ratio(port, 3000f, 4000f), eps)
        assertEquals(4f / 3f, ratio(port.swapped(), 3000f, 4000f), eps)
        // The portrait flag is an absolute orientation.
        assertEquals(
            3f / 4f,
            ratio(AspectChoice(RatioPreset.Original, portrait = true), 4000f, 3000f),
            eps,
        )
        assertEquals(
            4f / 3f,
            ratio(AspectChoice(RatioPreset.Original, portrait = false), 3000f, 4000f),
            eps,
        )
    }

    @Test
    fun freshFollowsThePhotoOrientation() {
        for (p in RatioPreset.entries) {
            assertFalse("$p", AspectChoice.fresh(p, 4000f, 3000f).portrait)
            assertTrue("$p", AspectChoice.fresh(p, 3000f, 4000f).portrait)
            assertFalse("$p square photo", AspectChoice.fresh(p, 3000f, 3000f).portrait)
            assertEquals(p, AspectChoice.fresh(p, 1f, 1f).preset)
        }
        assertEquals(3f / 4f, ratio(AspectChoice.fresh(RatioPreset.FourThree, 3000f, 4000f)), eps)
        assertEquals(
            16f / 9f,
            ratio(AspectChoice.fresh(RatioPreset.SixteenNine, 4000f, 3000f)),
            eps,
        )
    }

    @Test
    fun canSwapRules() {
        assertFalse(AspectChoice(RatioPreset.Free).canSwap)
        assertFalse(AspectChoice(RatioPreset.Square).canSwap)
        assertTrue(AspectChoice(RatioPreset.Original).canSwap)
        assertTrue(AspectChoice(RatioPreset.FourThree).canSwap)
        assertTrue(AspectChoice(RatioPreset.ThreeTwo).canSwap)
        assertTrue(AspectChoice(RatioPreset.SixteenNine).canSwap)
        assertTrue(AspectChoice(RatioPreset.Custom, customW = 5, customH = 4).canSwap)
        assertFalse(AspectChoice(RatioPreset.Custom, customW = 3, customH = 3).canSwap)
    }

    @Test
    fun swappedTogglesPortraitOnly() {
        val c = AspectChoice(RatioPreset.Custom, portrait = false, customW = 7, customH = 2)
        val s = c.swapped()
        assertTrue(s.portrait)
        assertEquals(c, s.swapped())
        assertEquals(7, s.customW)
    }
}
