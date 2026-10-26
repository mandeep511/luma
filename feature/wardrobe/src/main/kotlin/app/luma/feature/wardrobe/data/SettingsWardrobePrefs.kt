package app.luma.feature.wardrobe.data

import app.luma.core.model.PersonId
import app.luma.core.preferences.InternalKeys
import app.luma.core.preferences.SettingKeys
import app.luma.core.preferences.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/**
 * [WardrobePrefs] over the typed settings store: each member is the key's own narrow flow, so a
 * write to an unrelated setting wakes nothing here.
 */
class SettingsWardrobePrefs(private val store: SettingsStore, scope: CoroutineScope) :
    WardrobePrefs {
    override val generationEnabled: StateFlow<Boolean> = store.observe(SettingKeys.GenEnabled)

    override val includeReferenceByDefault: StateFlow<Boolean> =
        store.observe(SettingKeys.ReferenceIncludeDefault)

    override val referenceUpdateAfterMonths: StateFlow<Int> =
        store.observe(SettingKeys.ReferenceUpdateAfter)

    override val referenceSetupSkipped: StateFlow<Boolean> =
        store.observe(InternalKeys.ReferenceSetupSkipped)

    override val queueOnWifiOnly: StateFlow<Boolean> =
        store
            .observe(SettingKeys.GenQueueNetwork)
            .map { it == "wifi" }
            .stateIn(
                scope,
                SharingStarted.Eagerly,
                store.observe(SettingKeys.GenQueueNetwork).value == "wifi",
            )

    override suspend fun setReferenceSetupSkipped(skipped: Boolean) {
        store.set(InternalKeys.ReferenceSetupSkipped, skipped)
    }

    override suspend fun setWardrobePerson(person: PersonId?) {
        store.set(SettingKeys.WardrobePerson, person?.value?.toString())
    }
}
