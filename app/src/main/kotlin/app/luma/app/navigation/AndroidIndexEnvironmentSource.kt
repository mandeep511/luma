package app.luma.app.navigation

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import app.luma.core.ml.models.ModelCatalog
import app.luma.core.ml.models.ModelPackManager
import app.luma.core.ml.service.isChargingBatteryIntent
import app.luma.core.preferences.SettingKeys
import app.luma.core.preferences.SettingsStore
import app.luma.feature.onboarding.OnboardingStore
import app.luma.feature.onboarding.ai.IndexEnvironment
import app.luma.feature.onboarding.ai.IndexEnvironmentSource
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Foreground-owned, whole-MB device facts. All disk reads stay on IO; no sample media or progress. */
internal class AndroidIndexEnvironmentSource(
    context: Context,
    settings: SettingsStore,
    store: OnboardingStore,
    scope: CoroutineScope,
) : IndexEnvironmentSource {
    private val app = context.applicationContext
    private val state = MutableStateFlow(IndexEnvironment(online = false, unmetered = false))
    override val environment: StateFlow<IndexEnvironment> = state

    init {
        scope.launch(Dispatchers.IO) {
            val packs = ModelPackManager(File(app.filesDir, "models"))
            val connectivity = app.getSystemService(ConnectivityManager::class.java)
            val battery = app.getSystemService(BatteryManager::class.java)
            while (true) {
                // Sticky battery intents can change between samples; do not keep a plugged-in
                // snapshot after the cable is removed.
                val batteryIntent =
                    app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                val network = connectivity.getNetworkCapabilities(connectivity.activeNetwork)
                val snapshot = packs.snapshot(ModelCatalog.SearchPack)
                val totalMb = ((snapshot.totalBytes + MB - 1) / MB).toInt()
                state.value = IndexEnvironment(
                    consented = store.prefs.value?.searchConsent == true && settings.observe(SettingKeys.AiUnderstandEnabled).value,
                    charging =
                        battery.isCharging ||
                            (batteryIntent?.let(::isChargingBatteryIntent) == true),
                    online = network?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true,
                    unmetered = network?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true,
                    freeMb = (app.filesDir.usableSpace / MB).coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                    packMb = totalMb,
                    // Only verified files may close the download ring, never a complete .part.
                    downloadedMb = if (snapshot.ready) totalMb else (snapshot.downloadedBytes / MB).toInt().coerceAtMost((totalMb - 1).coerceAtLeast(0)),
                    firstIndexComplete = store.prefs.value?.doneDelivered == true,
                )
                delay(1_000)
            }
        }
    }

    private companion object { const val MB = 1_048_576L }
}
