package app.luma.feature.viewer.image

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TileLruTest {
    private val evicted = ArrayList<Long>()
    private val lru = TileLru<Int>(budgetBytes = 10, sizeOf = { it }) { k, _ -> evicted += k }

    @Test
    fun evictsLeastRecentlyUsedFirst_touchProtects() {
        lru.put(1, 4)
        lru.put(2, 4)
        lru.touch(1) // 2 is now eldest
        lru.put(3, 4) // 12 > 10 -> evict 2
        assertEquals(listOf(2L), evicted)
        assertEquals(listOf(1L, 3L), lru.keysByRecency())
        assertEquals(8L, lru.bytes)
    }

    @Test
    fun oversizedInsertKeepsItselfAndEvictsEverythingElse() {
        lru.put(1, 3)
        lru.put(2, 3)
        lru.put(3, 20)
        assertEquals(listOf(1L, 2L), evicted)
        assertTrue(3L in lru)
        assertEquals(20L, lru.bytes)
    }

    @Test
    fun removeIfAndClearReportEvictions() {
        lru.put(TileMath.tileKey(1, 0, 0), 1)
        lru.put(TileMath.tileKey(2, 0, 0), 1)
        lru.put(TileMath.tileKey(1, 1, 0), 1)
        lru.removeIf { TileMath.sampleOf(it) != 2 }
        assertEquals(2, evicted.size)
        assertEquals(1, lru.size)
        lru.clear()
        assertEquals(3, evicted.size)
        assertEquals(0L, lru.bytes)
    }

    @Test
    fun replacingAKeyReleasesTheOldValue() {
        lru.put(1, 4)
        lru.put(1, 6)
        assertEquals(listOf(1L), evicted)
        assertEquals(6L, lru.bytes)
    }
}
