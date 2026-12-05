package app.luma.core.ml.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The 1 Hz memory sample must read the kernel's 670-byte rollup, never walk the 2.3 MB / 75k-line
 * per-VMA `smaps` (that walk was ~12 % of a core in `:ml`).
 */
class SmapsRollupTest {
    @Test
    fun sumsPrivateCleanAndDirty() {
        val rollup =
            """
            Rss:               12345 kB
            Pss:               10000 kB
            Private_Clean:      4096 kB
            Private_Dirty:      2048 kB
            Swap:                  0 kB
            """
                .trimIndent()

        assertEquals(6144L, parsePrivateResidentKb(rollup))
    }

    @Test
    fun orderDoesNotMatterAndThePairEndsTheParse() {
        val rollup = "Private_Dirty: 3 kB\nPrivate_Clean: 4 kB\nPrivate_Dirty: 99 kB\n"

        assertEquals(7L, parsePrivateResidentKb(rollup))
    }

    @Test
    fun aRollupWithoutPrivateFieldsIsNotGuessed() {
        assertNull(parsePrivateResidentKb("Rss: 12 kB\nPss: 10 kB\n"))
    }
}
