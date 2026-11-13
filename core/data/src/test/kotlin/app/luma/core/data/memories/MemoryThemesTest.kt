package app.luma.core.data.memories

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Closed vocabulary and coordinate helpers that the providers rely on. */
class MemoryThemesTest {
    @Test
    fun everyObjectLabelBelongsToExactlyOneTheme() {
        val labels = MemoryThemes.all.flatMap { it.labels }
        assertEquals(labels.size, labels.distinct().size)
        assertTrue(MemoryThemes.labels.contains("boat"))
        assertTrue(MemoryThemes.labels.contains("dog"))
        assertEquals(6, MemoryThemes.all.size)
    }

    @Test
    fun distanceIsMetricEnoughForClustering() {
        val zero = MemoryGeoMath.distanceMeters(0.0, 0.0, 0.0, 0.0)
        assertEquals(0.0, zero, 0.0001)
        val oneDegree = MemoryGeoMath.distanceMeters(0.0, 0.0, 1.0, 0.0)
        assertTrue(oneDegree in 110_000.0..112_000.0)
        assertEquals(
            MemoryGeoMath.distanceMeters(10.0, 10.0, 11.0, 11.0),
            MemoryGeoMath.distanceMeters(11.0, 11.0, 10.0, 10.0),
            0.0001,
        )
    }

    @Test
    fun coordinateCellIsStableAndUsesNoCommaSeparator() {
        val a = MemoryGeoMath.cellKey(10.004, 19.996)
        val b = MemoryGeoMath.cellKey(10.0, 20.0)
        assertEquals(a, b)
        assertFalse(a.contains(','))
        assertTrue(a.startsWith("geo:"))
    }
}
