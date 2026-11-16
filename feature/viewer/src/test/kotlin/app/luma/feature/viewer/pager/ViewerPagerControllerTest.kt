package app.luma.feature.viewer.pager

import app.luma.core.model.MediaId
import app.luma.core.model.ViewerOrigin
import app.luma.feature.viewer.NoticeKind
import app.luma.feature.viewer.ViewerNotice
import app.luma.feature.viewer.ViewerPagerController
import app.luma.feature.viewer.fake.FakeFavoritesRepository
import app.luma.feature.viewer.fake.FakeViewerMediaSource
import app.luma.feature.viewer.fake.SampleMedia
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ViewerPagerControllerTest {
    private val library = (1L..100L).map { SampleMedia.photo(it) }

    /**
     * The controller collects catalog mutations for its lifetime, so it runs on a child scope that
     * the test cancels at the end (runTest would otherwise wait for it forever).
     */
    private fun TestScope.controller(
        media: FakeViewerMediaSource = FakeViewerMediaSource(library),
        favorites: FakeFavoritesRepository = FakeFavoritesRepository(),
        notices: MutableList<ViewerNotice> = ArrayList(),
    ): ViewerPagerController {
        // Drain finite queued work; backgroundScope's marker stops advanceUntilIdle too early.
        val scope =
            CoroutineScope(
                StandardTestDispatcher(testScheduler) +
                    SupervisorJob(backgroundScope.coroutineContext[Job])
            )
        return ViewerPagerController(media, favorites, scope) { notices += it }
    }

    @Test
    fun startLoadsNeighboursOnBothSides() = runTest {
        val c = controller()
        c.start(MediaId(50))
        advanceUntilIdle()
        val ids = c.window.items.map { it.id.value }
        assertEquals(1 + 2 * ViewerWindow.PAGE_SIZE, ids.size)
        assertEquals(50L - ViewerWindow.PAGE_SIZE, ids.first())
        assertEquals(50L + ViewerWindow.PAGE_SIZE, ids.last())
        assertEquals(MediaId(50), c.currentId)
    }

    @Test
    fun taskWithoutDurableOrderDoesNotFallBackToTheLibrary() = runTest {
        val c = controller()
        c.start(MediaId(50), ViewerOrigin.Single)
        advanceUntilIdle()
        assertEquals(listOf(MediaId(50)), c.window.items.map { it.id })
        assertFalse(c.window.moreBefore)
        assertFalse(c.window.moreAfter)
    }

    @Test
    fun settlingNearTheEndExtendsTheWindow() = runTest {
        val c = controller()
        c.start(MediaId(50))
        advanceUntilIdle()
        val last = c.window.items.last().id
        c.onPageSettled(last)
        advanceUntilIdle()
        assertTrue(c.window.items.last().id.value > last.value)
    }

    @Test
    fun atTheNewestItemThereIsNothingBefore() = runTest {
        val c = controller()
        c.start(MediaId(1))
        advanceUntilIdle()
        assertEquals(1L, c.window.items.first().id.value)
        assertFalse(c.window.moreBefore)
    }

    @Test
    fun missingItemIsReported() = runTest {
        val c = controller()
        c.start(MediaId(999))
        advanceUntilIdle()
        assertTrue(c.missing)
    }

    @Test
    fun favouriteFollowsTheCurrentPage() = runTest {
        val favorites = FakeFavoritesRepository(initial = setOf(51L))
        val c = controller(favorites = favorites)
        c.start(MediaId(50))
        advanceUntilIdle()
        assertFalse(c.favourite)
        c.onPageSettled(MediaId(51))
        advanceUntilIdle()
        assertTrue(c.favourite)
        c.toggleFavourite()
        assertFalse("optimistic", c.favourite)
        advanceUntilIdle()
        assertFalse(c.favourite)
        assertFalse(favorites.isFavourite(MediaId(51)))
    }

    @Test
    fun failedFavouriteWriteFlipsBack() = runTest {
        val favorites = FakeFavoritesRepository(failWrites = true)
        val notices = ArrayList<ViewerNotice>()
        val c = controller(favorites = favorites, notices = notices)
        c.start(MediaId(50))
        advanceUntilIdle()
        c.toggleFavourite()
        assertTrue(c.favourite)
        advanceUntilIdle()
        assertFalse(c.favourite)
        assertEquals(NoticeKind.Failed, notices.single().kind)
    }

    @Test
    fun removedCurrentMovesToNeighbour() = runTest {
        val c = controller()
        c.start(MediaId(50))
        advanceUntilIdle()
        assertEquals(MediaId(51), c.onRemoved(MediaId(50)))
        assertEquals(MediaId(51), c.currentId)
    }

    @Test
    fun aViewerActionRemovesThePhotoAndLandsOnTheNeighbour() = runTest {
        val c = controller()
        c.start(MediaId(50))
        advanceUntilIdle()
        val gone = ArrayList<MediaId>()
        c.onItemGone = { gone += it }

        c.onActed(MediaId(50))

        assertEquals(MediaId(51), c.currentId)
        assertEquals(-1, c.window.indexOf(MediaId(50)))
        assertEquals(listOf(MediaId(50)), gone)
        assertFalse("the origin list still has photos", c.departed)
    }

    @Test
    fun deletingTheOnlyPhotoLeavesNothingToShowSoTheViewerDeparts() = runTest {
        val c = controller()
        c.start(MediaId(50), ViewerOrigin.Single)
        advanceUntilIdle()
        assertEquals(1, c.window.size)

        c.onActed(MediaId(50))

        assertEquals(0, c.window.size)
        assertTrue(c.departed)
    }

    @Test
    fun aPhotoRemovedByAnotherAppStillReportsTheHonestMissingState() = runTest {
        val c = controller()
        c.start(MediaId(50), ViewerOrigin.Single)
        advanceUntilIdle()

        c.onRemoved(MediaId(50))

        assertTrue(c.missing)
        assertFalse("only a viewer action departs", c.departed)
    }

    @Test
    fun deletedElsewhereMovesOnAndSaysSo() = runTest {
        val media = FakeViewerMediaSource(library)
        val notices = ArrayList<ViewerNotice>()
        val c = controller(media = media, notices = notices)
        c.start(MediaId(50))
        advanceUntilIdle()
        media.remove(MediaId(50))
        advanceUntilIdle()
        assertEquals(MediaId(51), c.currentId)
        assertEquals(-1, c.window.indexOf(MediaId(50)))
        assertEquals(NoticeKind.RemovedElsewhere, notices.single().kind)
    }

    @Test
    fun aDeletedPhotoIsReportedSoASelectionCannotOutliveIt() = runTest {
        val media = FakeViewerMediaSource(library)
        val c = controller(media = media)
        val gone = ArrayList<MediaId>()
        c.onItemGone = { gone += it }
        c.start(MediaId(50))
        advanceUntilIdle()
        media.remove(MediaId(50))
        advanceUntilIdle()
        assertEquals(listOf(MediaId(50)), gone)
    }

    @Test
    fun changedElsewhereRefreshesInPlace() = runTest {
        val media = FakeViewerMediaSource(library)
        val c = controller(media = media)
        c.start(MediaId(50))
        advanceUntilIdle()
        val index = c.window.indexOf(MediaId(50))
        media.replace(library[49].copy(revision = 2L))
        advanceUntilIdle()
        assertEquals(index, c.window.indexOf(MediaId(50)))
        assertEquals(2L, c.window.items[index].revision)
    }
}
