package app.luma.app.settings

import app.luma.core.model.FaceGroupingConsent
import app.luma.core.model.PersonId
import app.luma.core.preferences.InMemorySettingsSource
import app.luma.core.preferences.SettingKeys
import app.luma.core.preferences.SourceSettingsStore
import app.luma.feature.people.fake.InMemoryPeopleRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/**
 * "This is me" is one identity: the People directory's `is_me` flag, with the settings key kept as
 * a mirror of the person id. A legacy name is migrated only when it resolves to exactly one person.
 */
class ThisIsMeSyncTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var repo: InMemoryPeopleRepository

    @Before
    fun setUp() {
        runBlocking {
            repo = InMemoryPeopleRepository()
            repo.setConsent(FaceGroupingConsent.Granted)
        }
    }

    @After fun tearDown() = scope.cancel()

    private fun store(value: String?): SourceSettingsStore {
        val initial = if (value == null) emptyMap() else mapOf(SettingKeys.AiThisIsMe.id to value)
        return SourceSettingsStore(InMemorySettingsSource(initial), scope)
    }

    @Test
    fun aLegacyNameThatResolvesToExactlyOnePersonMigratesToTheId() = runBlocking {
        val settings = store("Asha")
        settings.awaitLoaded()
        ThisIsMeSync(settings, repo, scope).start()

        val id = withTimeout(5_000) { settings.observe(SettingKeys.AiThisIsMe).first { it == "1" } }
        assertEquals("1", id)
        assertEquals("Asha", repo.observeMe().first()?.name)
    }

    @Test
    fun anAmbiguousNameIsNeverGuessed() = runBlocking {
        repo.rename(PersonId(1), "Sam")
        repo.rename(PersonId(2), "Sam")
        val settings = store("Sam")
        settings.awaitLoaded()
        ThisIsMeSync(settings, repo, scope).start()

        assertNull(withTimeoutOrNull(500) { repo.observeMe().first { it != null } })
        assertEquals("Sam", settings.observe(SettingKeys.AiThisIsMe).value)
    }

    @Test
    fun aRenameCannotStaleTheStoredValue() = runBlocking {
        repo.setMe(PersonId(1))
        val settings = store(null)
        settings.awaitLoaded()
        ThisIsMeSync(settings, repo, scope).start()
        withTimeout(5_000) { settings.observe(SettingKeys.AiThisIsMe).first { it == "1" } }

        repo.rename(PersonId(1), "Asha Ramesh")
        withTimeout(5_000) {
            settings.observe(SettingKeys.AiThisIsMe).first { it == "1" }
        }
        assertEquals("1", settings.observe(SettingKeys.AiThisIsMe).value)
        assertEquals("Asha Ramesh", repo.observeMe().first()?.name)
    }
}
