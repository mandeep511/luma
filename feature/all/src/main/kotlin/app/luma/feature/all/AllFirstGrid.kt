package app.luma.feature.all

import android.graphics.Bitmap
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Stable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import app.luma.core.imageloading.ThumbnailKey
import app.luma.core.imageloading.ThumbnailPipeline
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** App bridge: only real laid-out grid and memory-cache pixels; never queries or decodes. */
interface AllFirstGrid {
    fun bounds(position: Int): Rect?
    fun thumbnail(position: Int): Bitmap?
    val ready: StateFlow<Int>
    val scrolling: Boolean
    val visiblePhotos: Int
    val lastTouchAtMs: Long?
    val viewportCompletedAtMs: Long?
}

@Stable
internal class AllFirstGridState(private val grid: LazyGridState, private val window: TimelineWindow,
    private val pipeline: ThumbnailPipeline) : AllFirstGrid {
    var rootOffset = Offset.Zero
    var cellPx = 1
    var touchTime: Long? = null
    private val readyState = MutableStateFlow(0)
    override val ready: StateFlow<Int> = readyState
    override val scrolling: Boolean get() = grid.isScrollInProgress
    override val lastTouchAtMs: Long? get() = touchTime
    override var viewportCompletedAtMs: Long? = null
        private set
    override val visiblePhotos: Int
        get() = grid.layoutInfo.visibleItemsInfo.count { it.index > 0 && it.index - 1 < window.layout.itemCount && !window.layout.isHeader(it.index - 1) }

    override fun bounds(position: Int): Rect? {
        if (position !in 0 until minOf(8, window.layout.mediaCount)) return null
        val index = window.layout.itemIndexOfOrdinal(position) + 1
        val info = grid.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index } ?: return null
        val left = rootOffset.x + info.offset.x
        val top = rootOffset.y + info.offset.y
        return Rect(left, top, left + info.size.width, top + info.size.height)
    }

    override fun thumbnail(position: Int): Bitmap? {
        if (position !in 0 until minOf(8, window.layout.mediaCount)) return null
        val item = window.peek(position) ?: return null
        return pipeline.peek(ThumbnailKey(item.id, item.revision, 0), cellPx, cellPx)
    }

    fun sample(nowMs: Long) {
        val count = (0 until minOf(8, window.layout.mediaCount)).count { bounds(it) != null && thumbnail(it) != null }
        readyState.value = count
        if (viewportCompletedAtMs == null && count > 0 && visiblePhotos > 0) {
            val allReady = grid.layoutInfo.visibleItemsInfo.all { info ->
                val index = info.index - 1
                if (index !in 0 until window.layout.itemCount || window.layout.isHeader(index)) true
                else {
                    val item = window.peek(window.layout.mediaOrdinalAt(index))
                    item != null && pipeline.peek(ThumbnailKey(item.id, item.revision, 0), cellPx, cellPx) != null
                }
            }
            if (allReady) viewportCompletedAtMs = nowMs
        }
    }
}
