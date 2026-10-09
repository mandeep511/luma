package app.luma.feature.wardrobe.data

import app.luma.core.model.PersonId
import app.luma.core.preferences.SettingKeys
import app.luma.core.preferences.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/**
 * [WardrobePrefs] over the typed settings store: each member is the key's own narrow flow, so a
 * write to an unrelated setting wakes nothing here.
 *
 * TODO(wiring): "skipped in setup" has no key yet. Add `InternalKeys.ReferenceSetupSkipped`
 * (`internal.reference_setup_skipped`, Boolean, false) to :core:preferences and read it here; until
 * then the choice lasts for the process only.
 */
class SettingsWardrobePrefs(private val store: SettingsStore, scope: CoroutineScope) :
    WardrobePrefs {
    override val generationEnabled: StateFlow<Boolean> = store.observe(SettingKeys.GenEnabled)

    override val includeReferenceByDefault: StateFlow<Boolean> =
        store.observe(SettingKeys.ReferenceIncludeDefault)

    override val referenceUpdateAfterMonths: StateFlow<Int> =
        store.observe(SettingKeys.ReferenceUpdateAfter)

    private val skipped = MutableStateFlow(false)
    override val referenceSetupSkipped: StateFlow<Boolean> = skipped.asStateFlow()

    override val queueOnWifiOnly: StateFlow<Boolean> =
        store
            .observe(SettingKeys.GenQueueNetwork)
            .map { it == "wifi" }
            .stateIn(scope, SharingStarted.Eagerly, store.observe(SettingKeys.GenQueueNetwork).value == "wifi")

    override suspend fun setReferenceSetupSkipped(skipped: Boolean) {
        this.skipped.value = skipped
    }

    override suspend fun setWardrobePerson(person: PersonId?) {
        store.set(SettingKeys.WardrobePerson, person?.value?.toString())
    }
}
