package app.luma.feature.settings.privacy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Storage bar must draw the same measured ratio the headline states, and a size action must not
 * be offered when there is nothing to act on. These regressions cover the emulator walk of
 * 2026-11-12: a 100 % bar over an 18.7 MB total, and an enabled red Remove at 0 B.
 */
class StorageMathTest {
    private val mb = 1_000_000L
    private val gb = 1_000_000_000L

    private fun sizes(
        thumbs: Long = 126_000L,
        models: Long = 0L,
        unsaved: Long = 0L,
        saved: Long = 0L,
        index: Long = 18_500_000L,
        diagnostics: Long = 71_000L,
        unavailable: Set<StorageCategory> = emptySet(),
    ) =
        StorageSizes(
            bytes =
                mapOf(
                    StorageCategory.Thumbnails to thumbs,
                    StorageCategory.Models to models,
                    StorageCategory.UnsavedPreviews to unsaved,
                    StorageCategory.SavedPreviews to saved,
                    StorageCategory.Index to index,
                    StorageCategory.Diagnostics to diagnostics,
                ),
            unavailable = unavailable,
        )

    @Test
    fun barIsHiddenUntilTheDenominatorIsMeasured() {
        assertNull(storageBar(null, 256 * gb))
        assertNull(storageBar(sizes(), null))
        assertNull(storageBar(sizes(), 0L))
        assertNull(storageBar(sizes(), -1L))
    }

    @Test
    fun barUsesTheDeviceCapacityNotTheUsedTotal() {
        // The old bar divided by the used total, so it always filled to 100 %.
        val bar = storageBar(sizes(), 256 * gb)!!
        val expected = bar.usedBytes.toDouble() / bar.capacityBytes
        assertEquals(expected, bar.segments.sumOf { it.toDouble() }, 1e-9)
        assertTrue("a 18.7 MB share of 256 GB is not a full bar", bar.segments.sum() < 0.01f)
    }

    @Test
    fun barSegmentsFollowEachMeasuredCategory() {
        val measured = sizes(thumbs = 500 * mb, index = 500 * mb, diagnostics = 0L)
        val bar = storageBar(measured, 10 * gb)!!
        assertEquals(StorageCategory.entries.size, bar.segments.size)
        assertEquals(0.1f, bar.segments.sum(), 1e-6f)
        assertEquals(0.05f, bar.segments[StorageCategory.Thumbnails.ordinal], 1e-6f)
        assertEquals(0.05f, bar.segments[StorageCategory.Index.ordinal], 1e-6f)
        assertEquals(0f, bar.segments[StorageCategory.Models.ordinal], 0f)
    }

    @Test
    fun unmeasurableCategoriesAreNotInTheNumerator() {
        val withUnavailable =
            sizes(
                thumbs = 500 * mb,
                unsaved = 4 * gb,
                index = 0L,
                diagnostics = 0L,
                unavailable = setOf(StorageCategory.UnsavedPreviews),
            )
        val bar = storageBar(withUnavailable, 10 * gb)!!
        assertEquals(500 * mb, bar.usedBytes)
        assertEquals(0f, bar.segments[StorageCategory.UnsavedPreviews.ordinal], 0f)
        assertEquals(0.05f, bar.segments.sum(), 1e-6f)
        assertEquals("Gallery uses at least 500 MB", storageUsage(withUnavailable))
        assertEquals("of 10.0 GB", storageCapacity(10 * gb))
    }

    @Test
    fun headlineAndCaptionNameTheSameNumeratorAndDenominatorAsTheBar() {
        val measured = sizes()
        assertEquals("Gallery uses 18.7 MB", storageUsage(measured))
        assertEquals("of 256.0 GB", storageCapacity(256 * gb))
        // No denominator measured: no caption, no "of …" claim, and no bar.
        assertNull(storageCapacity(null))
        assertNull(storageCapacity(0L))
        assertNull(storageBar(measured, null))
    }

    @Test
    fun emptyGalleryDrawsAnEmptyBarWithARealCapacity() {
        val empty = sizes(thumbs = 0L, index = 0L, diagnostics = 0L)
        val bar = storageBar(empty, 256 * gb)!!
        assertEquals(0L, bar.usedBytes)
        assertTrue(bar.segments.all { it == 0f })
    }

    @Test
    fun overflowCannotDrawMoreThanTheTrack() {
        val bar = storageBar(sizes(thumbs = 9 * gb, index = 9 * gb), 10 * gb)!!
        assertTrue(bar.segments.sum() <= 1f)
        assertEquals(1f, bar.segments.sum(), 1e-6f)
    }

    @Test
    fun zeroByteDestructiveActionIsDisabledAndExplainsWhy() {
        val models =
            storageActionState(
                0L,
                unavailable = false,
                busy = false,
                zeroReason = "Nothing downloaded to remove",
            )
        assertFalse(models.enabled)
        assertEquals("Nothing downloaded to remove", models.reason)

        val thumbnails =
            storageActionState(
                0L,
                unavailable = false,
                busy = false,
                zeroReason = "Nothing cached to clear",
            )
        assertFalse(thumbnails.enabled)
        assertEquals("Nothing cached to clear", thumbnails.reason)
    }

    @Test
    fun measuredActionIsEnabledWithoutAReason() {
        val state =
            storageActionState(
                126_000L,
                unavailable = false,
                busy = false,
                zeroReason = "Nothing cached to clear",
            )
        assertTrue(state.enabled)
        assertNull(state.reason)
    }

    @Test
    fun measuringOrUnmeasurableActionIsDisabledWithoutRepeatingTheTrailingCopy() {
        // The trailing slot already says "Not available yet"; the subtitle must not repeat it.
        val unavailable =
            storageActionState(null, unavailable = true, busy = false, zeroReason = "x")
        assertFalse(unavailable.enabled)
        assertNull(unavailable.reason)

        val measuring =
            storageActionState(null, unavailable = false, busy = false, zeroReason = "x")
        assertFalse(measuring.enabled)
        assertNull(measuring.reason)
    }

    @Test
    fun busyActionStaysDisabledWhileItRuns() {
        val state = storageActionState(126_000L, unavailable = false, busy = true, zeroReason = "x")
        assertFalse(state.enabled)
        assertNull(state.reason)
    }
}
