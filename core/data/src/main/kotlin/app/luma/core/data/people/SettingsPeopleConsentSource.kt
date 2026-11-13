package app.luma.core.data.people

import app.luma.core.data.api.PeopleConsentSource
import app.luma.core.preferences.SettingKeys
import app.luma.core.preferences.SettingsStore
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

/** Reads the live face-grouping setting; the historical `kv_state` consent is not authoritative. */
@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class SettingsPeopleConsentSource(private val settings: SettingsStore) : PeopleConsentSource {
    override suspend fun granted(): Boolean {
        settings.awaitLoaded()
        return settings.read(SettingKeys.AiFaces)
    }
}
