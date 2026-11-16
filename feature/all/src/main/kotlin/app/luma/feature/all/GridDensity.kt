package app.luma.feature.all

/**
 * The densities the All grid can render, in ascending order. This is the one owner of the value
 * set: Settings → Appearance offers exactly these options (the registry is asserted against this
 * list in `GridDensityTest`), pinch steps through them, and the View sheet lists them.
 *
 * 7 is the densest a phone-width grid is allowed to go; 3 is the default.
 */
internal val DENSITIES = intArrayOf(3, 4, 5, 7)

internal const val DEFAULT_COLUMNS = 3

/** The segmented-control index for a column count; an unknown value reads as the first stop. */
internal fun densityIndex(columns: Int): Int = DENSITIES.indexOf(columns).coerceAtLeast(0)

/**
 * The saved value the grid may use. A value the grid cannot render (an old build's `2`, or a
 * hand-edited store) falls back to the default instead of laying out at a density the sheet cannot
 * name.
 */
internal fun gridColumns(saved: Int): Int = if (saved in DENSITIES) saved else DEFAULT_COLUMNS
