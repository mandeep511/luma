package app.luma.core.data

import app.luma.core.data.ml.UnavailableMlGateway
import app.luma.core.data.people.CatalogPeopleRepository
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
class PeopleIncrementalPublicationTest {
    @Test
    fun movingOneFaceDoesNotRewriteAnUnrelatedIdentity() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        TestCatalog().use { catalog ->
            try {
                catalog.seed(9)
                val settings = SourceSettingsStore(InMemorySettingsSource(), scope)
                settings.awaitLoaded()
                settings.set(SettingKeys.AiFaces, true)
                var now = TestCatalog.NOW
                val people =
                    CatalogPeopleRepository(
                        catalog.db,
                        UnavailableMlGateway(),
                        UndoRegistry(),
                        Clock { now },
                        Dispatchers.IO,
                        settings,
                    )
                val dao = catalog.db.peopleDao()
                val media =
                    catalog.db.mediaDao().visibleRows((1L..9L).toList()).associateBy { it.id }
                val faces =
                    (1L..9L).map { id ->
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
                            ByteArray(512).also { it[((id - 1) / 3).toInt()] = 127 },
                            now,
                            "test.incremental",
                            media.getValue(id).revision,
                        )
                    }
                dao.upsertFaces(faces)
                assertTrue(people.rebuildAutomaticGroups())
                val initial = dao.regroupFaces().associateBy { it.id }
                val untouchedFace = initial.getValue(7)
                val untouchedPerson = dao.regroupPersons().first { it.id == untouchedFace.personId }
                val untouchedCluster = dao.clustersOfIds(listOf(untouchedFace.clusterId!!)).single()
                now += 1_000
                dao.upsertFaces(
                    listOf(
                        initial.getValue(3).copy(embedding = ByteArray(512).also { it[1] = 127 })
                    )
                )
                // This replaces existing evidence rather than adding observations. A fabricated
                // small count delta selects the attachment-only refresh, which deliberately
                // retains existing assignments; force the clean replan this test is exercising.
                assertTrue(people.rebuildAutomaticGroups(force = true))
                val updated = dao.regroupFaces().associateBy { it.id }
                assertNotNull(updated.getValue(3).personId)
                assertEquals(updated.getValue(4).personId, updated.getValue(3).personId)
                assertEquals(
                    untouchedPerson,
                    dao.regroupPersons().first { it.id == untouchedPerson.id },
                )
                assertEquals(
                    untouchedCluster,
                    dao.clustersOfIds(listOf(untouchedCluster.id)).single(),
                )
            } finally {
                scope.coroutineContext[Job]?.cancelAndJoin()
            }
        }
    }
}
