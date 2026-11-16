package app.luma.feature.all

import app.luma.core.preferences.SettingsRegistry
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The grid's density set and the Settings option set are one fact. If they drift, one surface
 * offers a value the other cannot name — the old bug where Settings saved 2 and the sheet
 * highlighted 3.
 */
class GridDensityTest {
    @Test
    fun settingsOffersExactlyTheDensitiesTheGridRenders() {
        val d = SettingsRegistry.resolve("appearance.grid_columns")
        requireNotNull(d)
        assertEquals(DENSITIES.map { it.toString() }, d.options.map { it.token })
        assertEquals(DENSITIES.map { "$it per row" }, d.options.map { it.label })
    }

    @Test
    fun anUnrenderableSavedValueFallsBackToTheDefault() {
        assertEquals(DEFAULT_COLUMNS, gridColumns(2))
        assertEquals(DEFAULT_COLUMNS, gridColumns(0))
        assertEquals(5, gridColumns(5))
        assertEquals(7, gridColumns(7))
    }

    @Test
    fun theSheetNamesTheStopTheGridUses() {
        assertEquals(0, densityIndex(3))
        assertEquals(1, densityIndex(4))
        assertEquals(3, densityIndex(7))
        // A legacy value maps to the first stop, never to -1 (which highlighted the wrong chip).
        assertEquals(0, densityIndex(2))
    }
}
