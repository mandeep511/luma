package app.luma.core.data

import app.luma.core.data.ml.UnavailableMlGateway
import app.luma.core.data.people.CatalogPeopleRepository
import app.luma.core.data.util.Clock
import app.luma.core.data.util.UndoRegistry
import app.luma.core.model.FaceGroupingConsent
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PeopleConsentIntegrationTest {
    @Test
    fun purgeForgetsTheCurrentRegroupGenerationToo() = runBlocking {
        TestCatalog().use { catalog ->
            val dao = catalog.db.searchDao()
            dao.putKv(app.luma.core.database.model.KvEntity("people.regroup.clean.v3", "complete"))
            dao.putKv(app.luma.core.database.model.KvEntity("people.regroup.batch.v9", "complete"))
            dao.putKv(
                app.luma.core.database.model.KvEntity("people.regroup.batch.v9.faces", "6976")
            )
            dao.putKv(app.luma.core.database.model.KvEntity("unrelated.preference", "keep"))
            catalog.db.peopleDao().resetRegroupGeneration()
            org.junit.Assert.assertNull(dao.kv("people.regroup.clean.v3"))
            org.junit.Assert.assertNull(dao.kv("people.regroup.batch.v9"))
            org.junit.Assert.assertNull(dao.kv("people.regroup.batch.v9.faces"))
            org.junit.Assert.assertEquals("keep", dao.kv("unrelated.preference"))
        }
    }

    @Test
    fun peopleAndSettingsUseTheSameFaceConsent() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        TestCatalog().use { catalog ->
            try {
                val settings = SourceSettingsStore(InMemorySettingsSource(), scope)
                settings.awaitLoaded()
                val people =
                    CatalogPeopleRepository(
                        catalog.db,
                        UnavailableMlGateway(),
                        UndoRegistry(),
                        Clock { TestCatalog.NOW },
                        Dispatchers.IO,
                        settings,
                    )
                assertEquals(FaceGroupingConsent.NotAsked, people.consent.first())
                people.setConsent(FaceGroupingConsent.Granted)
                people.consent.first { it == FaceGroupingConsent.Granted }
                assertTrue(settings.observe(SettingKeys.AiFaces).value)
                settings.set(SettingKeys.AiFaces, false)
                people.consent.first { it == FaceGroupingConsent.Declined }
                assertFalse(settings.observe(SettingKeys.AiFaces).value)
                settings.set(SettingKeys.AiFaces, true)
                people.consent.first { it == FaceGroupingConsent.Granted }
                people.setConsent(FaceGroupingConsent.Declined)
                people.consent.first { it == FaceGroupingConsent.Declined }
                assertFalse(settings.observe(SettingKeys.AiFaces).value)
            } finally {
                scope.cancel()
            }
        }
    }
}
