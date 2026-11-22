package app.luma.core.data

import app.luma.core.data.ml.MlResultsBridge
import app.luma.core.data.ml.UnavailableMlGateway
import app.luma.core.data.people.CatalogPeopleRepository
import app.luma.core.data.people.PeopleRebuildPolicy
import app.luma.core.data.search.FlatVectorIndex
import app.luma.core.data.util.Clock
import app.luma.core.data.util.UndoRegistry
import app.luma.core.database.model.FaceEntity
import app.luma.core.preferences.InMemorySettingsSource
import app.luma.core.preferences.SettingKeys
import app.luma.core.preferences.SourceSettingsStore
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PeopleAutomaticMaintenanceTest {
    @Test
    fun startupRebuildsStoredEvidenceWithoutOpeningPeopleOrRunningInference() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        TestCatalog().use { catalog ->
            try {
                catalog.seed(4)
                catalog.db.mediaDao().setHiddenBit(listOf(4L), 2)
                val settings = SourceSettingsStore(InMemorySettingsSource(), scope)
                settings.awaitLoaded()
                settings.set(SettingKeys.AiFaces, true)
                var now = TestCatalog.NOW
                val clock = Clock { now }
                val ml = UnavailableMlGateway()
                val index =
                    FlatVectorIndex(catalog.db, clock, scope, Dispatchers.IO, Dispatchers.Default)
                val people =
                    CatalogPeopleRepository(
                        catalog.db,
                        ml,
                        UndoRegistry(),
                        clock,
                        Dispatchers.IO,
                        settings,
                    )
                val media = catalog.db.mediaDao().visibleRows(listOf(1, 2, 3)).associateBy { it.id }
                catalog.db
                    .peopleDao()
                    .upsertFaces(
                        (1L..3L).map { id ->
                            FaceEntity(
                                id,
                                id,
                                .1f,
                                .1f,
                                .3f,
                                .3f,
                                .95f,
                                120,
                                true,
                                true,
                                false,
                                null,
                                null,
                                1,
                                false,
                                id,
                                ByteArray(512).also { it[0] = 127 },
                                TestCatalog.NOW,
                                "test.maintenance",
                                media.getValue(id).revision,
                            )
                        }
                    )
                catalog.db
                    .peopleDao()
                    .upsertPersons(
                        listOf(
                            app.luma.core.database.model.PersonEntity(
                                42,
                                "synthetic hidden",
                                4,
                                false,
                                0,
                                false,
                                true,
                                0,
                                now,
                                now,
                            )
                        )
                    )
                catalog.db
                    .peopleDao()
                    .upsertClusters(
                        listOf(
                            app.luma.core.database.model.FaceClusterEntity(
                                999,
                                null,
                                99,
                                "1",
                                TestCatalog.NOW,
                            ),
                            app.luma.core.database.model.FaceClusterEntity(
                                555,
                                null,
                                1,
                                "4",
                                TestCatalog.NOW,
                            ),
                        )
                    )
                catalog.db
                    .peopleDao()
                    .upsertFaces(
                        listOf(
                            FaceEntity(
                                4,
                                4,
                                .1f,
                                .1f,
                                .3f,
                                .3f,
                                .95f,
                                120,
                                true,
                                true,
                                false,
                                42,
                                555,
                                2,
                                false,
                                4,
                                ByteArray(512).also { it[1] = 127 },
                                TestCatalog.NOW,
                                "test.maintenance",
                                catalog.db.mediaDao().byId(4)!!.revision,
                            )
                        )
                    )
                MlResultsBridge(
                        catalog.db,
                        ml,
                        index,
                        people,
                        clock,
                        scope,
                        Dispatchers.IO,
                        settings,
                    )
                    .start()
                withTimeout(15_000) {
                    while (
                        catalog.db.searchDao().kv(PeopleRebuildPolicy.GENERATION) != "complete"
                    ) delay(50)
                }
                val faces = catalog.db.peopleDao().regroupFaces()
                assertTrue(faces.all { it.personId != null })
                assertEquals(1, faces.map { it.personId }.distinct().size)
                assertTrue(catalog.db.peopleDao().clustersOfIds(listOf(999)).isEmpty())
                assertEquals(1, catalog.db.peopleDao().clustersOfIds(listOf(555)).size)
                val owner = faces.first().personId!!
                val previousStamp =
                    catalog.db.peopleDao().regroupPersons().first { it.id == owner }.updatedAtMillis
                now += 1_000
                catalog.db
                    .searchDao()
                    .putKv(
                        app.luma.core.database.model.KvEntity(
                            "${PeopleRebuildPolicy.GENERATION}.faces",
                            "-50",
                        )
                    )
                people.rebuildAutomaticGroups()
                assertEquals(
                    previousStamp,
                    catalog.db
                        .peopleDao()
                        .regroupPersons()
                        .first { it.id == owner }
                        .updatedAtMillis,
                )

                assertEquals(
                    "3",
                    catalog.db.searchDao().kv("${PeopleRebuildPolicy.GENERATION}.faces"),
                )
            } finally {
                scope.coroutineContext[Job]?.cancelAndJoin()
            }
        }
    }
}
