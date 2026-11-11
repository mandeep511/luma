package app.luma.core.data

import app.luma.core.data.ml.MlResultsBridge
import app.luma.core.data.ml.UnavailableMlGateway
import app.luma.core.data.people.CatalogPeopleRepository
import app.luma.core.data.search.FlatVectorIndex
import app.luma.core.data.util.Clock
import app.luma.core.data.util.UndoRegistry
import app.luma.core.model.ObjectLabel
import app.luma.core.model.ObjectRecord
import app.luma.core.preferences.InMemorySettingsSource
import app.luma.core.preferences.SettingKeys
import app.luma.core.preferences.SourceSettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Object rows follow visibility, revision and consent; replays are idempotent. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ObjectIngestionTest {
    @Test
    fun writesOnlyCurrentVisibleRevisionsAndDeletesStaleRows() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        TestCatalog().use { c ->
            try {
                c.seed(3)
                val settings = SourceSettingsStore(InMemorySettingsSource(), scope)
                settings.awaitLoaded()
                settings.set(SettingKeys.AiUnderstandEnabled, true)
                val clock = Clock { TestCatalog.NOW }
                val ml = UnavailableMlGateway()
                val index = FlatVectorIndex(c.db, clock, scope, Dispatchers.IO, Dispatchers.Default)
                val people =
                    CatalogPeopleRepository(c.db, ml, UndoRegistry(), clock, Dispatchers.IO, settings)
                val bridge = MlResultsBridge(c.db, ml, index, people, clock, scope, Dispatchers.IO, settings)
                val objects = c.db.objectDao()
                val rows = c.db.mediaDao().visibleRows(listOf(1, 2, 3)).associateBy { it.id }
                val r1 = rows.getValue(1).revision
                val r2 = rows.getValue(2).revision
                val r3 = rows.getValue(3).revision

                // Hide the photo whose record is otherwise current; stale revision covers row 2.
                c.db.mediaDao().setHiddenBit(listOf(2L, 3L), 2)

                bridge.writeObjects(
                    listOf(
                        ObjectRecord(1, r1, listOf(dog), "objects.test@1"),
                        // Stale revision: the file changed after the detector ran.
                        ObjectRecord(2, r2 + 5, listOf(cat), "objects.test@1"),
                        // Hidden photo: not in scope.
                        ObjectRecord(3, r3, listOf(cat), "objects.test@1"),
                        // Missing photo.
                        ObjectRecord(999, 0, listOf(cat), "objects.test@1"),
                    )
                )

                assertEquals(listOf("dog"), objects.observeLabelsFor(1).first().map { it.label })
                assertTrue(objects.observeLabelsFor(2).first().isEmpty())
                assertTrue(objects.observeLabelsFor(3).first().isEmpty())
                assertEquals(1, objects.observeMediaCount().first())

                // Replay of the same page must not duplicate or raise the photo count.
                bridge.writeObjects(listOf(ObjectRecord(1, r1, listOf(dog), "objects.test@1")))
                assertEquals(1, objects.observeLabelsFor(1).first().size)
                assertEquals(1, objects.observeMediaCount().first())

                // A new revision deletes the old labels immediately (trigger) and the stale result
                // cannot write them back.
                val media = c.db.mediaDao().byId(1)!!
                c.db.mediaDao().update(listOf(media.copy(revision = r1 + 1)))
                assertTrue(objects.observeLabelsFor(1).first().isEmpty())
                bridge.writeObjects(listOf(ObjectRecord(1, r1, listOf(dog), "objects.test@1")))
                assertTrue(objects.observeLabelsFor(1).first().isEmpty())

                bridge.writeObjects(listOf(ObjectRecord(1, r1 + 1, listOf(dog), "objects.test@1")))
                assertEquals(listOf("dog"), objects.observeLabelsFor(1).first().map { it.label })

                // Deleting the media cascades to its object rows.
                c.db.mediaDao().deleteByIds(listOf(1L))
                assertTrue(objects.observeLabelsFor(1).first().isEmpty())
                assertEquals(0, objects.observeMediaCount().first())
                assertNull(c.db.searchDao().text(1))
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun consentOffStoresNothing() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        TestCatalog().use { c ->
            try {
                c.seed(1)
                val settings = SourceSettingsStore(InMemorySettingsSource(), scope)
                settings.awaitLoaded()
                settings.set(SettingKeys.AiUnderstandEnabled, false)
                val clock = Clock { TestCatalog.NOW }
                val ml = UnavailableMlGateway()
                val index = FlatVectorIndex(c.db, clock, scope, Dispatchers.IO, Dispatchers.Default)
                val people =
                    CatalogPeopleRepository(c.db, ml, UndoRegistry(), clock, Dispatchers.IO, settings)
                val bridge = MlResultsBridge(c.db, ml, index, people, clock, scope, Dispatchers.IO, settings)
                val revision = c.db.mediaDao().byId(1)!!.revision

                bridge.writeObjects(listOf(ObjectRecord(1, revision, listOf(dog), "objects.test@1")))

                assertTrue(c.db.objectDao().observeLabelsFor(1).first().isEmpty())
            } finally {
                scope.cancel()
            }
        }
    }

    private companion object {
        val dog = ObjectLabel(label = "dog", classId = 16, count = 2, bestScore = 0.91f)
        val cat = ObjectLabel(label = "cat", classId = 15, count = 1, bestScore = 0.77f)
    }
}
