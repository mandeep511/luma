package app.luma.app.settings

import app.luma.core.data.api.IndexingStatusSource
import app.luma.core.ml.api.Ml
import app.luma.feature.settings.FakeSettingsFacts
import app.luma.feature.settings.IndexingFacts
import app.luma.feature.settings.SettingsFacts
import app.luma.feature.settings.toFacts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

/**
 * Real readiness facts for Settings. Visual coverage comes from the shared indexer, the battery and
 * charger come from the ML runtime snapshot, and the search-model flag comes from verified disk
 * evidence. A disconnected runtime reports unknown battery/charge, never the snapshot's stand-in
 * 100%. Non-AI facts still delegate to the demo values until their domains are wired.
 */
class AppSettingsFacts(
    source: IndexingStatusSource,
    modelVerified: StateFlow<Boolean>,
    ml: Ml,
    scope: CoroutineScope,
) : SettingsFacts by FakeSettingsFacts() {
    override val indexing: StateFlow<IndexingFacts> =
        combine(source.status, modelVerified, ml.state) { status, verified, runtime ->
            status.toFacts(
                batteryPercent = if (runtime.connected) runtime.batteryPercent else null,
                charging = if (runtime.connected) runtime.charging else null,
                firstPassDone = runtime.connected && runtime.firstIndexDone,
                today = null,
                searchModelOnDisk = verified,
            )
        }
            .stateIn(scope, SharingStarted.Eagerly, initial(source, modelVerified, ml))
}

private fun initial(
    source: IndexingStatusSource,
    modelVerified: StateFlow<Boolean>,
    ml: Ml,
): IndexingFacts {
    val runtime = ml.state.value
    return source.status.value.toFacts(
        batteryPercent = if (runtime.connected) runtime.batteryPercent else null,
        charging = if (runtime.connected) runtime.charging else null,
        firstPassDone = runtime.connected && runtime.firstIndexDone,
        today = null,
        searchModelOnDisk = modelVerified.value,
    )
}
