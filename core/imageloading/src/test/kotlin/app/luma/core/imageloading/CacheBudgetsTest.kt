package app.luma.core.imageloading

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CacheBudgetsTest {
    @Test
    fun lowRamDevicesGetTheSmallestTier() {
        val low = CacheBudgets.forDevice(memoryClassMb = 512, isLowRam = true)
        assertEquals(24L * 1024 * 1024, low.memoryCacheBytes)
        assertEquals(2, low.maxConcurrentThumbnailDecodes)
    }

    @Test
    fun budgetsGrowMonotonicallyWithMemoryClass() {
        val tiers = listOf(128, 256, 512).map { CacheBudgets.forDevice(it, isLowRam = false) }
        tiers.zipWithNext { a, b ->
            assertTrue(a.memoryCacheBytes <= b.memoryCacheBytes)
            assertTrue(a.diskCacheBytes <= b.diskCacheBytes)
        }
    }
}
