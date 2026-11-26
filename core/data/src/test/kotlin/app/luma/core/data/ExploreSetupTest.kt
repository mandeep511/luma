package app.luma.core.data

import app.luma.core.data.search.CatalogExploreRepository
import app.luma.core.data.util.Clock
import app.luma.core.model.ExploreSpaceKind
import app.luma.core.model.SpaceId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ExploreSetupTest {
    @Test
    fun freshLibraryOffersSetupWithoutInventingCardsOrCounts() = runTest {
        TestCatalog().use { catalog ->
            val repository =
                CatalogExploreRepository(
                    catalog.db,
                    Clock { TestCatalog.NOW },
                    Dispatchers.IO,
                    backgroundScope,
                )
            assertTrue(repository.observeSpaces().first().isEmpty())
            assertEquals(
                listOf(
                    ExploreSpaceKind.People,
                    ExploreSpaceKind.Wardrobe,
                    ExploreSpaceKind.Documents,
                    ExploreSpaceKind.Collections,
                ),
                repository.observeAddableKinds().first(),
            )
            // A seeded hidden space must remain reachable even after it is added again.
            repository.addSpace(ExploreSpaceKind.People)
            assertTrue(ExploreSpaceKind.People in repository.observeAddableKinds().first())
            assertTrue(repository.observeSpaces().first().isEmpty())
            // Removing it must not lose the way back either.
            repository.removeSpace(SpaceId("people"))
            assertTrue(ExploreSpaceKind.People in repository.observeAddableKinds().first())
        }
    }
}
