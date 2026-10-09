package app.luma.feature.onboarding.hang

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** The wall hangs this many photos; positions 0 until [HANG_COUNT] are the grid's first tiles. */
const val HANG_COUNT = 8

/**
 * The contract between first run and the All grid (first-run.md §6.3). Features can't depend on
 * each other, so `feature/all` implements this and `:app` hands it to onboarding.
 *
 * All calls are main-thread and cheap: they are made once, on the frame the hang starts.
 */
interface FirstGridHost {
    /**
     * Bounds of the tile at [position] (0 until [HANG_COUNT], reading order) in root coordinates,
     * computed arithmetically from grid geometry (inset, gutter, column width, header heights), not
     * from per-tile `onGloballyPositioned`. Null if the tile is not laid out on screen.
     */
    fun tileRectInRoot(position: Int): Rect?

    /** The tile's thumbnail from the memory LRU; null means not ready (never decodes here). */
    fun thumbnail(position: Int): ImageBitmap?

    /** How many of the first [HANG_COUNT] thumbnails are in the memory LRU. */
    val readyThumbnails: StateFlow<Int>
}

/**
 * Test and preview host: a [columns]-column grid of square tiles under a header, with warm gradient
 * "photos" in mixed aspect ratios (so centre-crop and distortion are visible). No assets.
 *
 * @param gridTopPx top of the first tile row in root coordinates.
 */
class FakeFirstGridHost(
    private val rootWidthPx: Float,
    private val gridTopPx: Float,
    private val insetPx: Float,
    private val gutterPx: Float,
    private val columns: Int = 3,
    ready: Int = HANG_COUNT,
    private val thumbLongEdgePx: Int = 384,
) : FirstGridHost {
    private val ready = MutableStateFlow(ready.coerceIn(0, HANG_COUNT))
    private val bitmaps = arrayOfNulls<ImageBitmap>(HANG_COUNT)

    override val readyThumbnails: StateFlow<Int> = this.ready

    /** Simulates the LRU filling (or not). */
    fun setReady(count: Int) {
        ready.value = count.coerceIn(0, HANG_COUNT)
    }

    val cellPx: Float
        get() = (rootWidthPx - 2 * insetPx - (columns - 1) * gutterPx) / columns

    override fun tileRectInRoot(position: Int): Rect? {
        if (position < 0) return null
        val cell = cellPx
        val left = insetPx + (position % columns) * (cell + gutterPx)
        val top = gridTopPx + (position / columns) * (cell + gutterPx)
        return Rect(left, top, left + cell, top + cell)
    }

    override fun thumbnail(position: Int): ImageBitmap? {
        if (position !in 0 until ready.value) return null
        return bitmaps[position]
            ?: fakePhoto(position, thumbLongEdgePx).also { bitmaps[position] = it }
    }

    companion object {
        /**
         * A warm gradient "photo" with a horizon and a round sun: a circle that stays a circle
         * proves the image is scaled uniformly. Aspect cycles portrait 3:4, landscape 4:3, square,
         * 2:3.
         */
        fun fakePhoto(index: Int, longEdgePx: Int = 384): ImageBitmap {
            val (aw, ah) =
                when (index % 4) {
                    0 -> 3 to 4
                    1 -> 4 to 3
                    2 -> 1 to 1
                    else -> 2 to 3
                }
            val w = if (aw >= ah) longEdgePx else longEdgePx * aw / ah
            val h = if (ah >= aw) longEdgePx else longEdgePx * ah / aw
            val image = ImageBitmap(w, h)
            val palette = WarmSkies[index % WarmSkies.size]
            CanvasDrawScope().draw(
                Density(1f),
                LayoutDirection.Ltr,
                Canvas(image),
                Size(w.toFloat(), h.toFloat()),
            ) {
                val horizon = size.height * (0.58f + 0.06f * (index % 3))
                drawRect(Brush.verticalGradient(listOf(palette[0], palette[1]), endY = horizon))
                val r = minOf(size.width, size.height) * 0.16f
                drawCircle(
                    palette[2],
                    r,
                    Offset(size.width * (0.3f + 0.12f * (index % 4)), horizon - r * 1.4f),
                )
                drawRect(
                    Brush.verticalGradient(listOf(palette[3], palette[4]), startY = horizon),
                    topLeft = Offset(0f, horizon),
                    size = Size(size.width, size.height - horizon),
                )
            }
            return image
        }

        // Photo content, not UI colour: fake pixels stand in for the library.
        private val WarmSkies =
            listOf(
                listOf(
                    Color(0xFFF3C79A),
                    Color(0xFFE58E61),
                    Color(0xFFFFF1D6),
                    Color(0xFF8A4B3A),
                    Color(0xFF4A2A24),
                ),
                listOf(
                    Color(0xFFF6D9B5),
                    Color(0xFFD9A07A),
                    Color(0xFFFFF6E6),
                    Color(0xFF6E7F5E),
                    Color(0xFF3B4634),
                ),
                listOf(
                    Color(0xFFE9B4A0),
                    Color(0xFFC8746A),
                    Color(0xFFFFE3C2),
                    Color(0xFF7A5446),
                    Color(0xFF3E2C27),
                ),
                listOf(
                    Color(0xFFF1E0C0),
                    Color(0xFFE2B276),
                    Color(0xFFFFFAEE),
                    Color(0xFF9C7A52),
                    Color(0xFF5A4530),
                ),
                listOf(
                    Color(0xFFDDB89C),
                    Color(0xFFB9785F),
                    Color(0xFFFCE7CF),
                    Color(0xFF5F6B70),
                    Color(0xFF2F383C),
                ),
                listOf(
                    Color(0xFFF4CDA8),
                    Color(0xFFEF9C6B),
                    Color(0xFFFFEBD0),
                    Color(0xFFA0603F),
                    Color(0xFF55301F),
                ),
                listOf(
                    Color(0xFFEAD3B8),
                    Color(0xFFCB9C7C),
                    Color(0xFFFFF4E2),
                    Color(0xFF7D8463),
                    Color(0xFF424734),
                ),
                listOf(
                    Color(0xFFF0BFA0),
                    Color(0xFFD7805E),
                    Color(0xFFFFE9CC),
                    Color(0xFF85584A),
                    Color(0xFF42291F),
                ),
            )
    }
}
