package app.luma.feature.memories

import app.luma.core.model.MediaId
import app.luma.core.model.MemoryId
import app.luma.core.model.MemoryType
import app.luma.feature.memories.state.MemoriesController
import app.luma.feature.memories.state.MemoryStoryController
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MemoriesControllerTest {

    @Test
    fun shareRechecksMembershipBeforeOpeningTheChooser() = runTest {
        val repo = FakeMemoriesRepository()
        val controller = MemoryStoryController(repo, controllerScope())
        val shared = mutableListOf<MediaId>()
        controller.start(MemoryId("on_this_day:2026-11-14"))
        advanceUntilIdle()
        controller.sharePhoto(MediaId(1)) { shared += it }
        advanceUntilIdle()
        assertEquals(listOf(MediaId(1)), shared)
        repo.storyFlow.value = null
        controller.sharePhoto(MediaId(2)) { shared += it }
        advanceUntilIdle()
        assertEquals(listOf(MediaId(1)), shared)
    }

    @Test
    fun start_materializesOnce_andReadsTheFeed() = runTest {
        val repo = FakeMemoriesRepository()
        val scope = controllerScope()
        val controller = MemoriesController(repo, MutableStateFlow(true), {}, scope)
        controller.start()
        controller.start()
        advanceUntilIdle()
        assertEquals(1, repo.materializations)
        assertTrue(controller.feed?.cards?.isNotEmpty() == true)
    }

    @Test
    fun dismiss_offersUndoThatRestores() = runTest {
        val repo = FakeMemoriesRepository()
        val scope = controllerScope()
        val controller = MemoriesController(repo, MutableStateFlow(true), {}, scope)
        val messages = collectMessages(controller)
        controller.start()
        controller.dismiss(MemoryId("on_this_day:2026-11-14"))
        advanceUntilIdle()
        assertEquals(listOf("on_this_day:2026-11-14"), repo.dismissed.map { it.value })
        assertEquals("Hidden from Memories", messages.last().text)
        messages.last().undo?.invoke()
        advanceUntilIdle()
        assertEquals(1, repo.restored.size)
    }

    @Test
    fun impression_isRecordedOncePerStory() = runTest {
        val repo = FakeMemoriesRepository()
        val scope = controllerScope()
        val controller = MemoriesController(repo, MutableStateFlow(true), {}, scope)
        val id = MemoryId("on_this_day:2026-11-14")
        controller.impression(id)
        controller.impression(id)
        advanceUntilIdle()
        assertEquals(1, repo.impressions.size)
    }

    @Test
    fun removeItem_undoesWithTheEngineToken() = runTest {
        val repo = FakeMemoriesRepository()
        val scope = controllerScope()
        val controller = MemoriesController(repo, MutableStateFlow(true), {}, scope)
        val messages = collectMessages(controller)
        val story = MemoryId("on_this_day:2026-11-14")
        controller.removeItem(story, MediaId(2))
        advanceUntilIdle()
        assertEquals(story to MediaId(2), repo.removed.single())
        messages.last().undo?.invoke()
        advanceUntilIdle()
        assertEquals(1, repo.undone.size)
    }

    @Test
    fun hiddenDates_coverTheStoryItems_andUndoUnhides() = runTest {
        val repo = FakeMemoriesRepository()
        val scope = controllerScope()
        val controller = MemoriesController(repo, MutableStateFlow(true), {}, scope)
        val messages = collectMessages(controller)
        controller.hideDateRange(20_000, 20_002)
        advanceUntilIdle()
        assertEquals(20_000 to 20_002, repo.hiddenRanges.single())
        messages.last().undo?.invoke()
        advanceUntilIdle()
        assertEquals(21L, repo.unhidden.single())
    }

    @Test
    fun clearSeen_isExplicitAndNotUndoable() = runTest {
        val repo = FakeMemoriesRepository()
        val scope = controllerScope()
        val controller = MemoriesController(repo, MutableStateFlow(true), {}, scope)
        controller.clearSeen()
        advanceUntilIdle()
        assertEquals(1, repo.clearedSeen)
    }

    @Test
    fun showOnAllIsStoredAndObserved() = runTest {
        val repo = FakeMemoriesRepository()
        val scope = controllerScope()
        val stored = MutableStateFlow(true)
        val controller = MemoriesController(repo, stored, { stored.value = it }, scope)
        controller.start()
        advanceUntilIdle()
        assertTrue(controller.showOnAll)
        controller.setShowOnAllEnabled(false)
        advanceUntilIdle()
        assertEquals(false, stored.value)
    }

    @Test
    fun story_marksSeenAndEditsThroughTheEngine() = runTest {
        val repo = FakeMemoriesRepository()
        val scope = controllerScope()
        val controller = MemoryStoryController(repo, scope)
        controller.start(MemoryId("on_this_day:2026-11-14"))
        advanceUntilIdle()
        controller.markSeen(MediaId(2))
        controller.setCover(MediaId(3))
        controller.setTitle("A day")
        controller.removeItem(MediaId(2))
        advanceUntilIdle()
        assertEquals(MediaId(2), repo.seen.single().second)
        assertEquals(MediaId(3), repo.covers.single().second)
        assertEquals("A day", repo.titles.single().second)
        assertEquals(MediaId(2), repo.removed.single().second)
    }

    @Test
    fun typeSwitch_usesTheEngineAndItsMessageIsQuiet() = runTest {
        val repo = FakeMemoriesRepository()
        val scope = controllerScope()
        val controller = MemoriesController(repo, MutableStateFlow(true), {}, scope)
        controller.setTypeEnabled(MemoryType.OnThisDay, false)
        advanceUntilIdle()
        assertEquals(MemoryType.OnThisDay to false, repo.typeStates.single())
    }
}
