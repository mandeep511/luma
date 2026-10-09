package app.luma.feature.viewer.pager

import app.luma.core.model.MediaId
import app.luma.feature.viewer.ViewerPagerController
import app.luma.feature.viewer.fake.FakeViewerActions
import app.luma.feature.viewer.fake.FakeViewerMediaSource
import app.luma.feature.viewer.fake.SampleMedia
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ViewerPagerControllerTest {
    private val library = (1L..100L).map { SampleMedia.photo(it) }

    @Test
    fun startLoadsNeighboursOnBothSides() = runTest {
        val c = ViewerPagerController(FakeViewerMediaSource(library), FakeViewerActions(), this)
        c.start(MediaId(50))
        advanceUntilIdle()
        val ids = c.window.items.map { it.id.value }
        assertEquals(1 + 2 * ViewerWindow.PAGE_SIZE, ids.size)
        assertEquals(50L - ViewerWindow.PAGE_SIZE, ids.first())
        assertEquals(50L + ViewerWindow.PAGE_SIZE, ids.last())
        assertEquals(MediaId(50), c.currentId)
    }

    @Test
    fun settlingNearTheEndExtendsTheWindow() = runTest {
        val c = ViewerPagerController(FakeViewerMediaSource(library), FakeViewerActions(), this)
        c.start(MediaId(50))
        advanceUntilIdle()
        val last = c.window.items.last().id
        c.onPageSettled(last)
        advanceUntilIdle()
        assertTrue(c.window.items.last().id.value > last.value)
    }

    @Test
    fun atTheNewestItemThereIsNothingBefore() = runTest {
        val c = ViewerPagerController(FakeViewerMediaSource(library), FakeViewerActions(), this)
        c.start(MediaId(1))
        advanceUntilIdle()
        assertEquals(1L, c.window.items.first().id.value)
        assertFalse(c.window.moreBefore)
    }

    @Test
    fun missingItemIsReported() = runTest {
        val c = ViewerPagerController(FakeViewerMediaSource(library), FakeViewerActions(), this)
        c.start(MediaId(999))
        advanceUntilIdle()
        assertTrue(c.missing)
    }

    @Test
    fun favouriteFollowsTheCurrentPage() = runTest {
        val actions = FakeViewerActions(initial = setOf(51L))
        val c = ViewerPagerController(FakeViewerMediaSource(library), actions, this)
        c.start(MediaId(50))
        advanceUntilIdle()
        assertFalse(c.favourite)
        c.onPageSettled(MediaId(51))
        advanceUntilIdle()
        assertTrue(c.favourite)
        c.toggleFavourite()
        advanceUntilIdle()
        assertFalse(c.favourite)
        assertFalse(actions.isFavourite(MediaId(51)))
    }

    @Test
    fun removedCurrentMovesToNeighbour() = runTest {
        val c = ViewerPagerController(FakeViewerMediaSource(library), FakeViewerActions(), this)
        c.start(MediaId(50))
        advanceUntilIdle()
        assertEquals(MediaId(51), c.onRemoved(MediaId(50)))
        assertEquals(MediaId(51), c.currentId)
    }
}
