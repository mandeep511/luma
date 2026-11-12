package app.luma.app.settings

import app.luma.core.common.ApplicationScope
import app.luma.core.common.Outcome
import app.luma.core.data.api.PeopleRepository
import app.luma.core.preferences.SettingKeys
import app.luma.core.preferences.SettingsStore
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * One owner for "This is me" across Settings and People.
 *
 * The People directory (`persons.is_me`) is the source of truth: People draws its "You" badge from
 * it and Settings writes through [PeopleRepository.setMe]. [SettingKeys.AiThisIsMe] is kept as a
 * mirror of the **person id** for settings copy and the changed marker.
 *
 * Before ids, the key held a display name. On first run after the upgrade, a stored name is
 * resolved against the directory only when it matches exactly one person; an ambiguous or unknown
 * name is left untouched (never guessed). Once resolved (or when the stored value is already an
 * id), the mirror keeps the key in step with People, so renames and merges cannot make it stale.
 */
@Inject
@SingleIn(AppScope::class)
class ThisIsMeSync(
    private val settings: SettingsStore,
    private val people: PeopleRepository,
    @ApplicationScope private val scope: CoroutineScope,
) {
    fun start() {
        scope.launch {
            val stored = settings.read(SettingKeys.AiThisIsMe)?.trim()?.takeIf { it.isNotEmpty() }
            if (stored != null && !migrate(stored)) return@launch
            people.observeMe().collect { me ->
                settings.set(SettingKeys.AiThisIsMe, me?.id?.value?.toString())
            }
        }
    }

    /** Returns true when the stored value is settled (migrated or authoritatively cleared). */
    private suspend fun migrate(stored: String): Boolean {
        val all = people.observePeople(includeHidden = true).first()
        // Consent off: the directory is gated empty. Keep the legacy value and retry later.
        if (all.isEmpty()) return false
        val id = stored.toLongOrNull()
        val byId = id?.let { wanted -> all.firstOrNull { it.id.value == wanted } }
        val byName =
            if (byId != null) null
            else all.filter { it.name?.equals(stored, ignoreCase = true) == true }.singleOrNull()
        val resolved = byId ?: byName
        if (resolved == null) {
            // A vanished id is stale; a name may still be attached to someone later. Do not guess
            // between two people who share it.
            if (id != null) settings.set(SettingKeys.AiThisIsMe, null)
            return id != null
        }
        val current = people.observeMe().first()
        val effective =
            current
                ?: resolved.also {
                    if (people.setMe(it.id) !is Outcome.Success) return false
                }
        settings.set(SettingKeys.AiThisIsMe, effective.id.value.toString())
        return true
    }
}
