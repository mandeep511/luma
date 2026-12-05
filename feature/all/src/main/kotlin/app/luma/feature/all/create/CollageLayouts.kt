package app.luma.feature.all.create

import androidx.compose.runtime.Immutable
import kotlin.math.ceil

/**
 * One slot of a collage, in normalized canvas coordinates (0..1 from the top-left). The layout is
 * pure data: the preview, the hit testing and the full-resolution export all read the same numbers,
 * so what the finger sees is what the file contains.
 */
@Immutable
data class CollageSlot(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float
        get() = right - left

    val height: Float
        get() = bottom - top

    val centerX: Float
        get() = (left + right) / 2f

    val centerY: Float
        get() = (top + bottom) / 2f
}

/** The shape family. Names are verbs people already use, not template IDs. */
enum class CollageTemplate(val label: String) {
    Grid("Grid"),
    Mosaic("Mosaic"),
    Hero("Hero"),
    Strip("Strip"),
    Rows("Rows"),
    Columns("Columns"),
    Split("Split"),
    Rhythm("Rhythm"),
    Banner("Banner"),
    Triptych("Triptych"),
    Ladder("Ladder"),
}

/** Output shape. The canvas is the crop; the export uses the same ratio. */
enum class CollageAspect(val label: String, val w: Int, val h: Int) {
    Square("1:1", 1, 1),
    Portrait("4:5", 4, 5),
    Classic("3:2", 3, 2),
    Wide("16:9", 16, 9),
    Story("9:16", 9, 16);

    val ratio: Float
        get() = w.toFloat() / h.toFloat()
}

/**
 * The collage grammar. Every template covers the whole canvas with non-overlapping slots for 2..9
 * photos, so there is never a hole behind a photo and never a photo hidden under another.
 *
 * The layouts are generated, not hand-drawn per count: one rule per family means a new count is a
 * test row, not a new asset. The visual interest comes from weighted rows and one hero region, not
 * from random placement (which would make the same selection look different every time).
 */
object CollageLayout {

    const val MIN_PHOTOS: Int = 2
    const val MAX_PHOTOS: Int = 9

    fun slots(template: CollageTemplate, count: Int): List<CollageSlot> {
        val n = count.coerceIn(MIN_PHOTOS, MAX_PHOTOS)
        return when (template) {
            CollageTemplate.Grid -> grid(n)
            CollageTemplate.Mosaic -> mosaic(n)
            CollageTemplate.Hero -> hero(n)
            CollageTemplate.Strip -> strip(n)
            CollageTemplate.Rows -> rows(n)
            CollageTemplate.Columns -> columns(n)
            CollageTemplate.Split -> split(n)
            CollageTemplate.Rhythm -> rhythm(n)
            CollageTemplate.Banner -> banner(n)
            CollageTemplate.Triptych -> triptych(n)
            CollageTemplate.Ladder -> ladder(n)
        }
    }

    /**
     * Full-width bands with a rhythm in their heights, the editorial "ladder" Google Photos leans
     * on for two to four photos (`GRID_TWO_3`, `GRID_TWO_4`, `GRID_FOUR_1`): one band carries the
     * frame and the others support it. Distinct from [rows] (equal) and from [rhythm] (which
     * alternates a full-width band with a paired row instead of stacking singles).
     */
    private fun ladder(n: Int): List<CollageSlot> {
        // At two photos the asymmetric split already exists as [rhythm]; an unequal *stack* here
        // would only differ by a hair and the twin filter would (rightly) hide it.
        if (n < 3) return rows(n)
        val weights =
            FloatArray(n) { i ->
                when {
                    n == 2 -> if (i == 0) 1.32f else 0.88f
                    // A single heavy band reads as the subject; the rest step down evenly.
                    i == 0 -> 1.45f
                    else -> 1f - 0.12f * ((i - 1) % 3)
                }
            }
        val total = weights.sum()
        val out = ArrayList<CollageSlot>(n)
        var y = 0f
        for (i in 0 until n) {
            val h = weights[i] / total
            out += CollageSlot(0f, y, 1f, y + h)
            y += h
        }
        return out
    }

    /**
     * One full-width banner over a supporting row of photos: the editorial lead image, not a grid
     * with one tall cell. With six or more the support folds into three columns so no cell becomes
     * a sliver.
     */
    private fun banner(n: Int): List<CollageSlot> {
        val topH = 0.44f
        val out = ArrayList<CollageSlot>(n)
        out += CollageSlot(0f, 0f, 1f, topH)
        val rest = n - 1
        val rows = balancedRows(rest, if (rest <= 4) rest else 3)
        val rowH = (1f - topH) / rows.size
        var y = topH
        for (cols in rows) {
            val w = 1f / cols
            for (c in 0 until cols) {
                out += CollageSlot(c * w, y, (c + 1) * w, y + rowH)
            }
            y += rowH
        }
        return out
    }

    /**
     * Three weighted columns with the middle one carrying the eye; photos are dealt top to bottom
     * so the centre is never empty while an edge column is crowded.
     */
    private fun triptych(n: Int): List<CollageSlot> {
        if (n < 3) return columns(n)
        val weights = floatArrayOf(0.9f, 1.16f, 0.9f)
        val total = weights.sum()
        val counts = IntArray(3) { n / 3 }
        var extra = n % 3
        // Centre first, then the sides: [1,2,1] reads better than [2,1,1].
        for (index in intArrayOf(1, 0, 2)) {
            if (extra <= 0) break
            counts[index]++
            extra--
        }
        val out = ArrayList<CollageSlot>(n)
        var x = 0f
        for (column in 0 until 3) {
            val w = weights[column] / total
            val cells = counts[column]
            val h = 1f / cells
            for (row in 0 until cells) {
                out += CollageSlot(x, row * h, x + w, (row + 1) * h)
            }
            x += w
        }
        return out
    }

    /**
     * The styles worth showing for [count], in priority order. At small counts some families
     * necessarily describe the same picture (two photos can only be split left/right or top/bottom,
     * with at most a slightly different seam), and a rail that offers "Grid" twice under two names
     * looks careless. A family is dropped when its geometry at this count is already represented,
     * so every visible tile is a different arrangement. The canvas keeps the selected family
     * regardless; see [representativeOf].
     */
    fun stylesFor(count: Int): List<CollageTemplate> {
        val n = count.coerceIn(MIN_PHOTOS, MAX_PHOTOS)
        val kept = ArrayList<CollageTemplate>(CollageTemplate.entries.size)
        val keptSlots = ArrayList<List<CollageSlot>>(CollageTemplate.entries.size)
        for (template in CollageTemplate.entries) {
            val candidate = slots(template, n)
            if (keptSlots.none { sameGeometry(it, candidate) }) {
                kept += template
                keptSlots += candidate
            }
        }
        return kept
    }

    /**
     * The tile that stands for [template] at [count]. When a family is hidden because it duplicates
     * a shown one, the shown twin is selected instead, so the rail always has exactly one
     * highlighted style and adding a photo never leaves the selection unrepresented.
     */
    fun representativeOf(template: CollageTemplate, count: Int): CollageTemplate {
        val n = count.coerceIn(MIN_PHOTOS, MAX_PHOTOS)
        val own = slots(template, n)
        return stylesFor(n).firstOrNull { sameGeometry(slots(it, n), own) } ?: template
    }

    /**
     * How close two slot lists must be before they are treated as the same picture. 3% of the
     * canvas is about 12 dp on a phone preview: below what reads as a deliberate difference, above
     * what a seam tolerance would produce by accident.
     */
    internal const val TWIN_TOLERANCE: Float = 0.03f

    /**
     * True when two slot lists describe the same picture within [TWIN_TOLERANCE]. Slots are
     * compared as sets: two families can list their cells in a different order and still be the
     * same picture.
     */
    private fun sameGeometry(a: List<CollageSlot>, b: List<CollageSlot>): Boolean {
        if (a.size != b.size) return false
        return a.all { left ->
            b.any { right ->
                kotlin.math.abs(left.left - right.left) <= TWIN_TOLERANCE &&
                    kotlin.math.abs(left.top - right.top) <= TWIN_TOLERANCE &&
                    kotlin.math.abs(left.right - right.right) <= TWIN_TOLERANCE &&
                    kotlin.math.abs(left.bottom - right.bottom) <= TWIN_TOLERANCE
            }
        }
    }

    /** Full-width horizontal bands: the panorama / skyline shape. */
    private fun rows(n: Int): List<CollageSlot> {
        val h = 1f / n
        return List(n) { i -> CollageSlot(0f, i * h, 1f, (i + 1) * h) }
    }

    /** Two steady columns of equal cells, with the seam placed to balance an odd count. */
    private fun columns(n: Int): List<CollageSlot> {
        val left = (n + 1) / 2
        val right = n - left
        val seam = if (right == 0) 1f else if (left == right) 0.5f else 0.46f
        val out = ArrayList<CollageSlot>(n)
        for (i in 0 until left) {
            val h = 1f / left
            out += CollageSlot(0f, i * h, seam, (i + 1) * h)
        }
        if (right > 0) {
            for (i in 0 until right) {
                val h = 1f / right
                out += CollageSlot(seam, i * h, 1f, (i + 1) * h)
            }
        }
        return out
    }

    /**
     * Staggered two-column mosaic: the horizontal seam never aligns between the columns, which is
     * what makes a photo wall read as designed rather than as a table.
     */
    private fun split(n: Int): List<CollageSlot> {
        val left = (n + 1) / 2
        val right = n - left
        val seam = if (left == right) 0.52f else 0.56f
        val out = ArrayList<CollageSlot>(n)
        fun column(x0: Float, x1: Float, cells: Int, tallFirst: Boolean) {
            if (cells <= 0) return
            val weights =
                FloatArray(cells) { i ->
                    val odd = i % 2 == 1
                    if (odd != tallFirst) 1.14f else 0.86f
                }
            val total = weights.sum()
            var y = 0f
            for (i in 0 until cells) {
                val h = weights[i] / total
                out += CollageSlot(x0, y, x1, y + h)
                y += h
            }
        }
        column(0f, seam, left, tallFirst = true)
        column(seam, 1f, right, tallFirst = false)
        return out
    }

    /**
     * Magazine rhythm: full-width rows alternate with paired rows, and the single-photo rows take
     * more height. With three or more photos it never repeats another family's shape.
     */
    private fun rhythm(n: Int): List<CollageSlot> {
        val patterns = ArrayList<Int>(n)
        var placed = 0
        var single = true
        while (placed < n) {
            val take = minOf(if (single) 1 else 2, n - placed)
            patterns += take
            placed += take
            single = !single
        }
        val weights = FloatArray(patterns.size) { if (patterns[it] == 1) 1.32f else 0.82f }
        val total = weights.sum()
        val out = ArrayList<CollageSlot>(n)
        var y = 0f
        patterns.forEachIndexed { r, cols ->
            val h = weights[r] / total
            for (c in 0 until cols) {
                val w = 1f / cols
                out += CollageSlot(c * w, y, (c + 1) * w, y + h)
            }
            y += h
        }
        return out
    }

    /** Equal rows, with each row's photos stretched across the full width. */
    private fun grid(n: Int): List<CollageSlot> {
        val columns = ceil(n / ceil(n / 3f).toFloat()).toInt().coerceIn(2, 3)
        // Re-balance: 5 in a 3 + 2 split reads better than 4 + 1.
        val rowCounts = balancedRows(n, columns)
        val rowH = 1f / rowCounts.size
        return buildList(n) {
            rowCounts.forEachIndexed { r, cols ->
                val w = 1f / cols
                for (c in 0 until cols) {
                    add(CollageSlot(c * w, r * rowH, (c + 1) * w, (r + 1) * rowH))
                }
            }
        }
    }

    /** Weighted rows and alternating widths: the contact-sheet look, still strictly aligned. */
    private fun mosaic(n: Int): List<CollageSlot> {
        val rowCounts =
            when (n) {
                2 -> intArrayOf(1, 1)
                3 -> intArrayOf(1, 2)
                4 -> intArrayOf(2, 2)
                5 -> intArrayOf(2, 3)
                6 -> intArrayOf(3, 3)
                7 -> intArrayOf(3, 4)
                8 -> intArrayOf(4, 4)
                else -> intArrayOf(3, 3, 3)
            }
        val weights =
            when (rowCounts.size) {
                2 -> floatArrayOf(1.18f, 0.82f)
                else -> floatArrayOf(1.1f, 0.85f, 1.05f)
            }
        val total = weights.sum()
        val heights = FloatArray(rowCounts.size) { weights[it] / total }
        return buildList(n) {
            var y = 0f
            rowCounts.forEachIndexed { r, cols ->
                val h = heights[r]
                val columnWeights =
                    FloatArray(cols) { i ->
                        // Alternating emphasis, kept subtle enough that no photo looks accidental.
                        if (cols == 3 && i == 1) 1.16f else if (i % 2 == 0) 1f else 0.88f
                    }
                val columnTotal = columnWeights.sum()
                var x = 0f
                for (c in 0 until cols) {
                    val w = columnWeights[c] / columnTotal
                    add(CollageSlot(x, y, x + w, y + h))
                    x += w
                }
                y += h
            }
        }
    }

    /** One large opening photo, the rest in a compact grid beside it. */
    private fun hero(n: Int): List<CollageSlot> {
        val leftW = if (n <= 3) 0.62f else 0.58f
        val rest = n - 1
        val out = ArrayList<CollageSlot>(n)
        out += CollageSlot(0f, 0f, leftW, 1f)
        val cols = if (rest <= 3) 1 else 2
        val rows = ceil(rest / cols.toFloat()).toInt()
        val cellW = (1f - leftW) / cols
        val cellH = 1f / rows
        var placed = 0
        for (r in 0 until rows) {
            val inRow = minOf(cols, rest - placed)
            if (inRow <= 0) break
            // The last short row stretches; a half-empty right column would look like a mistake.
            val w = (1f - leftW) / inRow
            for (c in 0 until inRow) {
                out +=
                    CollageSlot(
                        leftW + c * w,
                        r * cellH,
                        leftW + (c + 1) * w,
                        (r + 1) * cellH,
                    )
            }
            placed += inRow
        }
        return out
    }

    /** Vertical strips with varied widths; 7–9 fold into two comfortable rows. */
    private fun strip(n: Int): List<CollageSlot> {
        if (n <= 6) {
            val weights = FloatArray(n) { i -> if (i % 2 == 0) 1.12f else 0.88f }
            val total = weights.sum()
            val out = ArrayList<CollageSlot>(n)
            var x = 0f
            for (i in 0 until n) {
                val w = weights[i] / total
                out += CollageSlot(x, 0f, x + w, 1f)
                x += w
            }
            return out
        }
        val top = (n + 1) / 2
        val bottom = n - top
        val out = ArrayList<CollageSlot>(n)
        for (i in 0 until top) {
            val w = 1f / top
            out += CollageSlot(i * w, 0f, (i + 1) * w, 0.52f)
        }
        for (i in 0 until bottom) {
            val w = 1f / bottom
            out += CollageSlot(i * w, 0.52f, (i + 1) * w, 1f)
        }
        return out
    }

    private fun balancedRows(n: Int, maxColumns: Int): IntArray {
        val rows = ceil(n / maxColumns.toFloat()).toInt().coerceAtLeast(1)
        val base = n / rows
        val extra = n % rows
        return IntArray(rows) { if (it < extra) base + 1 else base }
    }
}
