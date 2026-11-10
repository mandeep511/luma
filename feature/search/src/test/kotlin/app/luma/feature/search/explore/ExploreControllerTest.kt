package app.luma.feature.search.explore

import app.luma.core.model.ExploreSpaceKind
import app.luma.core.model.SpaceId
import app.luma.feature.search.controllerScope
import app.luma.feature.search.data.FakeExploreRepository
import app.luma.feature.search.data.FakeSearchPeopleDirectory
import app.luma.feature.search.data.PreviewLookup
import app.luma.feature.search.data.PreviewRef
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ExploreControllerTest {
    private val lookup = PreviewLookup { id -> PreviewRef(id, "content://test/${id.value}", 1L, 0) }

    @Test
    fun emptySpaceChoiceOpensSetupWithoutCreatingSyntheticCard() = runTest {
        val c = ExploreController(FakeExploreRepository(emptyList()), FakeSearchPeopleDirectory(), lookup, controllerScope())
        c.start()
        advanceUntilIdle()
        c.addSheetOpen = true
        var opened: ExploreSpaceKind? = null
        c.chooseSpace(ExploreSpaceKind.People) { opened = it }
        advanceUntilIdle()
        assertEquals(ExploreSpaceKind.People, opened)
        assertTrue(!c.addSheetOpen)
        assertTrue(c.spaces.isEmpty())
    }

    @Test
    fun rows_pairHalfWidthSpaces_keepOrder() {
        val rows = ExploreRow.of(FakeExploreRepository.defaultSpaces())
        assertEquals(3, rows.size)
        assertTrue(rows[0] is ExploreRow.Full) // People
        assertTrue(rows[1] is ExploreRow.Full) // Wardrobe
        val twin = rows[2] as ExploreRow.Twin
        assertEquals(ExploreSpaceKind.Documents, twin.first.kind)
        assertEquals(ExploreSpaceKind.Collections, twin.second?.kind)
    }

    @Test
    fun loads_resolvesPreviews_andOffersOnlyMissingKinds() = runTest {
        val c =
            ExploreController(
                FakeExploreRepository(),
                FakeSearchPeopleDirectory(),
                lookup,
                controllerScope(),
            )
        c.start()
        advanceUntilIdle()
        assertTrue(c.loaded)
        assertEquals(4, c.spaces.size)
        assertTrue(c.refs.isNotEmpty())
        assertTrue(ExploreSpaceKind.Documents !in c.addable)
        assertTrue(ExploreSpaceKind.Cleanup in c.addable)
        assertEquals(3, c.peopleById.size)
    }

    @Test
    fun move_reordersPinned_add_appends_remove_drops() = runTest {
        val c =
            ExploreController(
                FakeExploreRepository(),
                FakeSearchPeopleDirectory(),
                lookup,
                controllerScope(),
            )
        c.start()
        advanceUntilIdle()
        c.move(SpaceId("collections"), -1)
        advanceUntilIdle()
        assertEquals(
            listOf("people", "wardrobe", "collections", "documents"),
            c.spaces.map { it.id.value },
        )
        c.add(ExploreSpaceKind.Cleanup)
        advanceUntilIdle()
        assertEquals(ExploreSpaceKind.Cleanup, c.spaces.last().kind)
        c.remove(SpaceId("wardrobe"))
        advanceUntilIdle()
        assertTrue(c.spaces.none { it.id.value == "wardrobe" })
    }
}
