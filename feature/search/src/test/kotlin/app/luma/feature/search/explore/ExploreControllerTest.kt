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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ExploreControllerTest {
    private val lookup = PreviewLookup { id -> PreviewRef(id, "content://test/${id.value}", 1L, 0) }

    @Test
    fun emptySpaceChoiceAddsTheSpaceAndOpensSetup() = runTest {
        val c = ExploreController(FakeExploreRepository(emptyList()), FakeSearchPeopleDirectory(), lookup, controllerScope())
        c.start()
        advanceUntilIdle()
        c.addSheetOpen = true
        var opened: ExploreSpaceKind? = null
        c.chooseSpace(ExploreSpaceKind.People, onSetup = { opened = it })
        advanceUntilIdle()
        assertEquals(ExploreSpaceKind.People, opened)
        assertTrue(!c.addSheetOpen)
        // Chosen is not the same as shown: the repository hides the card until setup makes the
        // space available. The choice persists so a later setup reveals it instead of a dead end.
        assertTrue(c.spaces.any { it.kind == ExploreSpaceKind.People })
    }

    @Test
    fun aRemovedSpaceCanBeChosenAgain() = runTest {
        val c =
            ExploreController(
                FakeExploreRepository(),
                FakeSearchPeopleDirectory(),
                lookup,
                controllerScope(),
            )
        c.start()
        advanceUntilIdle()
        c.remove(SpaceId("people"))
        advanceUntilIdle()
        assertTrue(c.spaces.none { it.kind == ExploreSpaceKind.People })
        var setup: ExploreSpaceKind? = null
        c.chooseSpace(ExploreSpaceKind.People, onSetup = { setup = it })
        advanceUntilIdle()
        assertEquals(ExploreSpaceKind.People, setup)
        assertEquals(1, c.spaces.count { it.kind == ExploreSpaceKind.People })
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

    @Test
    fun placesExplainsInsteadOfOpeningALiteralQuery() = runTest {
        val c =
            ExploreController(
                FakeExploreRepository(),
                FakeSearchPeopleDirectory(),
                lookup,
                controllerScope(),
            )
        c.start()
        advanceUntilIdle()
        assertEquals(SpaceTap.ExplainPlaces, spaceTap(ExploreSpaceKind.Places))
        assertEquals(SpaceTap.Open, spaceTap(ExploreSpaceKind.Documents))
        c.add(ExploreSpaceKind.Places)
        advanceUntilIdle()
        val places = c.spaces.first { it.kind == ExploreSpaceKind.Places }
        c.explain(places)
        assertEquals(places, c.explaining)
        c.dismissExplanation()
        assertNull(c.explaining)
    }

    @Test
    fun documentsAndThingsOpenTheirOwnScreen_evenAtZero() = runTest {
        // A zero count is not a reason to hijack the card to Settings: the Documents/Things screen
        // owns the honest empty state. People/Wardrobe/Collections still open their setup task.
        assertEquals(SpaceEntry.Setup, spaceEntry(ExploreSpaceKind.People))
        assertEquals(SpaceEntry.Setup, spaceEntry(ExploreSpaceKind.Wardrobe))
        assertEquals(SpaceEntry.Setup, spaceEntry(ExploreSpaceKind.Collections))
        assertEquals(SpaceEntry.AddAndOpen, spaceEntry(ExploreSpaceKind.Documents))
        assertEquals(SpaceEntry.AddAndOpen, spaceEntry(ExploreSpaceKind.Things))

        val c =
            ExploreController(
                FakeExploreRepository(emptyList()),
                FakeSearchPeopleDirectory(),
                lookup,
                controllerScope(),
            )
        c.start()
        advanceUntilIdle()
        var setup: ExploreSpaceKind? = null
        var opened: ExploreSpaceKind? = null
        c.chooseSpace(
            ExploreSpaceKind.Documents,
            onSetup = { setup = it },
            onOpen = { opened = it },
        )
        advanceUntilIdle()
        assertNull(setup)
        assertEquals(ExploreSpaceKind.Documents, opened)
        assertTrue(c.spaces.any { it.kind == ExploreSpaceKind.Documents })
    }

    @Test
    fun addingPlacesAddsTheCardRatherThanOpeningSetup() = runTest {
        val c =
            ExploreController(
                FakeExploreRepository(),
                FakeSearchPeopleDirectory(),
                lookup,
                controllerScope(),
            )
        c.start()
        advanceUntilIdle()
        var opened: ExploreSpaceKind? = null
        c.chooseSpace(ExploreSpaceKind.Places, onSetup = { opened = it })
        advanceUntilIdle()
        assertNull(opened)
        assertTrue(c.spaces.any { it.kind == ExploreSpaceKind.Places })
    }
}
