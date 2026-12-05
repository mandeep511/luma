package app.luma.core.data.search

import app.luma.core.data.TestCatalog
import app.luma.core.data.ml.UnavailableMlGateway
import app.luma.core.data.util.Clock
import app.luma.core.database.model.CollectionEntity
import app.luma.core.database.model.CollectionMemberEntity
import app.luma.core.database.model.FavoriteEntity
import app.luma.core.database.model.MediaDocumentEntity
import app.luma.core.model.SearchEvidence
import app.luma.core.model.SearchQuery
import app.luma.core.model.SearchScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HybridSearchTest {
    private suspend fun rename(
        catalog: TestCatalog,
        id: Long,
        name: String,
        path: String,
    ) {
        val row = catalog.db.mediaDao().byId(id) ?: error("missing seed row $id")
        catalog.db.mediaDao().update(listOf(row.copy(displayName = name, relativePath = path)))
    }

    @Test
    fun aadhaarFindsTheSingleAadharFilenameAndExactOcrComesFirst() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        TestCatalog().use { catalog ->
            try {
                catalog.seed(3)
                rename(catalog, 1, "aadhar_1.jpg", "Pictures/Adobe Scan Exports/")
                rename(catalog, 2, "aadhaar_2.jpg", "Pictures/")
                rename(catalog, 3, "harprertaadhar_1.jpg", "Pictures/")
                catalog.db.searchDao().setFtsOcr(2, "Government of India Aadhaar")
                val index =
                    FlatVectorIndex(
                        catalog.db,
                        Clock { TestCatalog.NOW },
                        scope,
                        Dispatchers.IO,
                        Dispatchers.Default,
                    )
                val engine =
                    SearchEngine(catalog.db, index, UnavailableMlGateway(), scope, Dispatchers.IO)
                val plan = engine.plan(SearchQuery(text = "aadhaar"))
                val fused = HybridRanker.fuse(engine.lexicalHits(plan), emptyList(), limit = 20)

                assertEquals(listOf(2L, 1L), fused.map { it.mediaId.value })
                assertTrue(
                    fused.first().evidence.any {
                        it is SearchEvidence.Text && it.snippet.contains("Aadhaar")
                    }
                )
                assertTrue(
                    fused.last().evidence.any {
                        it is SearchEvidence.Metadata && it.value.contains("fuzzy")
                    }
                )
                // The long unrelated token is beyond one edit and must not be a broad match.
                assertFalse(fused.any { it.mediaId.value == 3L })
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun aadhaarStillWorksInsideTheDocumentsScopeAndPathOnlyIsRankedBelowName() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        TestCatalog().use { catalog ->
            try {
                catalog.seed(3)
                rename(catalog, 1, "aadhar_1.jpg", "Pictures/Adobe Scan Exports/")
                rename(catalog, 2, "aadhaar_2.jpg", "Pictures/")
                rename(catalog, 3, "random.jpg", "Pictures/aadhaar/")
                val index =
                    FlatVectorIndex(
                        catalog.db,
                        Clock { TestCatalog.NOW },
                        scope,
                        Dispatchers.IO,
                        Dispatchers.Default,
                    )
                val engine =
                    SearchEngine(catalog.db, index, UnavailableMlGateway(), scope, Dispatchers.IO)
                val plan =
                    engine.plan(
                        SearchQuery(
                            text = "aadhaar",
                            scope = SearchScope(hasText = true),
                        )
                    )
                val fused = HybridRanker.fuse(engine.lexicalHits(plan), emptyList(), limit = 20)
                val ids = fused.map { it.mediaId.value }
                assertTrue("exact name survives the Documents scope", 2L in ids)
                assertTrue("fuzzy name survives the Documents scope", 1L in ids)
                assertTrue(
                    "path-only must rank below the exact name",
                    ids.indexOf(2L) < ids.indexOf(3L),
                )
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun collectionNamesAndDocumentLabelsAreMetadataSources() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        TestCatalog().use { catalog ->
            try {
                catalog.seed(2)
                val first = catalog.db.mediaDao().byId(1)!!
                val collectionId =
                    catalog.db
                        .libraryDao()
                        .insertCollection(
                            CollectionEntity(
                                kind = 0,
                                name = "Goa Trip",
                                itemCount = 1,
                                coverMediaId = null,
                                coverPinned = false,
                                createdAtMillis = TestCatalog.NOW,
                                updatedAtMillis = TestCatalog.NOW,
                                queryJson = null,
                                pinned = false,
                            )
                        )
                catalog.db
                    .libraryDao()
                    .insertMembers(
                        listOf(
                            CollectionMemberEntity(
                                collectionId = collectionId,
                                mediaId = first.id,
                                addedAtMillis = TestCatalog.NOW,
                                sortKey = TestCatalog.NOW,
                            )
                        )
                    )
                val second = catalog.db.mediaDao().byId(2)!!
                catalog.db
                    .searchDao()
                    .upsertDocument(
                        MediaDocumentEntity(
                            mediaId = second.id,
                            revision = second.revision,
                            score = 0.8f,
                            margin = 0.1f,
                            model = "test",
                            updatedAtMillis = TestCatalog.NOW,
                        )
                    )
                val index =
                    FlatVectorIndex(
                        catalog.db,
                        Clock { TestCatalog.NOW },
                        scope,
                        Dispatchers.IO,
                        Dispatchers.Default,
                    )
                val engine =
                    SearchEngine(catalog.db, index, UnavailableMlGateway(), scope, Dispatchers.IO)

                val collection =
                    HybridRanker.fuse(
                        engine.lexicalHits(engine.plan(SearchQuery(text = "goa"))),
                        emptyList(),
                        limit = 20,
                    )
                assertEquals(listOf(first.id), collection.map { it.mediaId.value })
                assertTrue(
                    collection.first().evidence.any {
                        it is SearchEvidence.Metadata && it.field == "Collection"
                    }
                )

                val document =
                    HybridRanker.fuse(
                        engine.lexicalHits(engine.plan(SearchQuery(text = "document"))),
                        emptyList(),
                        limit = 20,
                    )
                assertTrue(document.any { it.mediaId.value == second.id })
                assertTrue(
                    document
                        .first { it.mediaId.value == second.id }
                        .evidence
                        .any { it is SearchEvidence.Metadata && it.field == "Document" }
                )
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun collectionMatchesRespectScopeBeforeApplyingTheSourceLimit() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        TestCatalog().use { catalog ->
            try {
                catalog.seed(55)
                val collectionId =
                    catalog.db
                        .libraryDao()
                        .insertCollection(
                            CollectionEntity(
                                kind = 0,
                                name = "Goa Trip",
                                itemCount = 55,
                                coverMediaId = null,
                                coverPinned = false,
                                createdAtMillis = TestCatalog.NOW,
                                updatedAtMillis = TestCatalog.NOW,
                                queryJson = null,
                                pinned = false,
                            )
                        )
                catalog.db
                    .libraryDao()
                    .insertMembers(
                        (1L..55L).map { id ->
                            CollectionMemberEntity(collectionId, id, TestCatalog.NOW, id)
                        }
                    )
                // The matching favorite is beyond the first 50 unfiltered collection members.
                catalog.db.libraryDao().insertFavorites(listOf(FavoriteEntity(1, TestCatalog.NOW)))
                val index =
                    FlatVectorIndex(
                        catalog.db,
                        Clock { TestCatalog.NOW },
                        scope,
                        Dispatchers.IO,
                        Dispatchers.Default,
                    )
                val engine =
                    SearchEngine(catalog.db, index, UnavailableMlGateway(), scope, Dispatchers.IO)
                val plan =
                    engine.plan(
                        SearchQuery(text = "goa", scope = SearchScope(favoritesOnly = true))
                    )
                val fused = HybridRanker.fuse(engine.lexicalHits(plan), emptyList(), limit = 20)
                assertEquals(listOf(1L), fused.map { it.mediaId.value })
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun aSubstringInsideAGarmentQueryDoesNotMatchEveryDocument() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        TestCatalog().use { catalog ->
            try {
                catalog.seed(1)
                val row = catalog.db.mediaDao().byId(1)!!
                catalog.db
                    .searchDao()
                    .upsertDocument(
                        MediaDocumentEntity(
                            row.id,
                            row.revision,
                            0.8f,
                            0.1f,
                            "test",
                            TestCatalog.NOW,
                        )
                    )
                val index =
                    FlatVectorIndex(
                        catalog.db,
                        Clock { TestCatalog.NOW },
                        scope,
                        Dispatchers.IO,
                        Dispatchers.Default,
                    )
                val engine =
                    SearchEngine(catalog.db, index, UnavailableMlGateway(), scope, Dispatchers.IO)
                assertTrue(engine.lexicalHits(engine.plan(SearchQuery(text = "uniform"))).isEmpty())
                assertTrue(
                    engine.lexicalHits(engine.plan(SearchQuery(text = "paperweight"))).isEmpty()
                )
                assertEquals(
                    listOf(1L),
                    engine
                        .lexicalHits(engine.plan(SearchQuery(text = "documents")))
                        .flatMap { it.hits }
                        .map { it.mediaId.value },
                )
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun singleAadharQueryFindsTheDoubleAVariantWithoutFlooding() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        TestCatalog().use { catalog ->
            try {
                catalog.seed(3)
                rename(catalog, 1, "aadhar_1.jpg", "Pictures/Adobe Scan Exports/")
                rename(catalog, 2, "aadhaar_2.jpg", "Pictures/")
                rename(catalog, 3, "receipt.jpg", "Pictures/")
                val index =
                    FlatVectorIndex(
                        catalog.db,
                        Clock { TestCatalog.NOW },
                        scope,
                        Dispatchers.IO,
                        Dispatchers.Default,
                    )
                val engine =
                    SearchEngine(catalog.db, index, UnavailableMlGateway(), scope, Dispatchers.IO)
                val plan = engine.plan(SearchQuery(text = "aadhar"))
                val fused = HybridRanker.fuse(engine.lexicalHits(plan), emptyList(), limit = 20)
                assertEquals(listOf(1L, 2L), fused.map { it.mediaId.value })
                assertFalse(fused.any { it.mediaId.value == 3L })
            } finally {
                scope.cancel()
            }
        }
    }
}
