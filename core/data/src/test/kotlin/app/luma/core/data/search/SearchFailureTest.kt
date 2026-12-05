package app.luma.core.data.search

import androidx.room3.useWriterConnection
import app.luma.core.data.CatalogVersion
import app.luma.core.data.LibraryStatus
import app.luma.core.data.LibrarySync
import app.luma.core.data.TestCatalog
import app.luma.core.data.ml.FakeMl
import app.luma.core.data.ml.UnavailableMlGateway
import app.luma.core.data.util.Clock
import app.luma.core.database.model.FavoriteEntity
import app.luma.core.model.SearchPhase
import app.luma.core.model.SearchQuery
import app.luma.core.model.SearchScope
import app.luma.core.model.SearchUnavailable
import app.luma.core.preferences.InMemorySettingsSource
import app.luma.core.preferences.SourceSettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SearchFailureTest {
    @Test
    fun failedFavoriteLookupIsAnErrorRatherThanASuccessfulEmptySearch() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            TestCatalog().use { catalog ->
                catalog.seed(2)
                catalog.db.libraryDao().insertFavorites(listOf(FavoriteEntity(1, TestCatalog.NOW)))
                val settings = SourceSettingsStore(InMemorySettingsSource(), scope)
                settings.awaitLoaded()
                val clock = Clock { TestCatalog.NOW }
                val index =
                    FlatVectorIndex(catalog.db, clock, scope, Dispatchers.IO, Dispatchers.Default)
                val gateway = UnavailableMlGateway()
                val engine = SearchEngine(catalog.db, index, gateway, scope, Dispatchers.IO)
                val repository =
                    CatalogSearchRepository(
                        catalog.db,
                        engine,
                        index,
                        gateway,
                        FakeMl(),
                        settings,
                        FixedSync(),
                        clock,
                        SearchDoctor.None,
                        scope,
                        Dispatchers.IO,
                    )
                val query = SearchQuery(scope = SearchScope(favoritesOnly = true))

                val before = repository.search(query).toList().last()
                assertEquals(listOf(1L), before.hits.map { it.mediaId.value })
                assertNull(before.unavailableReason)

                // Keep coverage and planning available while the actual filter lookup fails.
                catalog.db.useWriterConnection { connection ->
                    connection.usePrepared("DROP TABLE favorites") { it.step() }
                }
                val failed = repository.search(query).toList()
                assertEquals(SearchPhase.Final, failed.last().phase)
                assertTrue(failed.last().hits.isEmpty())
                assertEquals(SearchUnavailable.RuntimeError, failed.last().unavailableReason)
                assertTrue(failed.all { it.unavailableReason == SearchUnavailable.RuntimeError })
            }
        } finally {
            scope.cancel()
        }
    }

    private class FixedSync : LibrarySync {
        override val status = MutableStateFlow(LibraryStatus.Unknown)
        override val version = MutableStateFlow(CatalogVersion.Initial)
        override val requestedPermissions = emptyArray<String>()

        override fun start() = Unit

        override fun requestSync() = Unit

        override fun refreshAccess() = Unit

        override suspend fun seedSynthetic(count: Int) = Unit

        override suspend fun clearSynthetic() = Unit
    }
}
