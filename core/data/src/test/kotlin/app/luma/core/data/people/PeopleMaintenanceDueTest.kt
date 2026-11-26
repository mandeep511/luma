package app.luma.core.data.people

import app.luma.core.data.TestCatalog
import app.luma.core.data.ml.UnavailableMlGateway
import app.luma.core.data.util.Clock
import app.luma.core.data.util.UndoRegistry
import app.luma.core.database.model.FaceEntity
import app.luma.core.preferences.InMemorySettingsSource
import app.luma.core.preferences.SettingKeys
import app.luma.core.preferences.SourceSettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The durable worker must not promote a notification for a generation that cannot do work. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PeopleMaintenanceDueTest {
    @Test
    fun dueOnlyWhenAFaceGenerationCouldDoRealWork() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        TestCatalog().use { catalog ->
            try {
                val settings = SourceSettingsStore(InMemorySettingsSource(), scope)
                settings.awaitLoaded()
                settings.set(SettingKeys.AiFaces, true)
                val people =
                    CatalogPeopleRepository(
                        catalog.db,
                        UnavailableMlGateway(),
                        UndoRegistry(),
                        Clock { TestCatalog.NOW },
                        Dispatchers.IO,
                        settings,
                    )
                assertFalse("an empty catalog has nothing to group", people.maintenanceDue())

                catalog.seed(4)
                val media =
                    catalog.db.mediaDao().visibleRows((1L..3L).toList()).associateBy { it.id }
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
                                PRODUCER,
                                media.getValue(id).revision,
                            )
                        }
                    )
                assertTrue("three unseen faces are due", people.maintenanceDue())

                assertTrue(people.rebuildAutomaticGroups())
                assertFalse(
                    "a completed generation with no growth is not due",
                    people.maintenanceDue(),
                )
            } finally {
                scope.coroutineContext[Job]?.cancelAndJoin()
            }
        }
    }

    private companion object {
        const val PRODUCER = "test.people.due"
    }
}
