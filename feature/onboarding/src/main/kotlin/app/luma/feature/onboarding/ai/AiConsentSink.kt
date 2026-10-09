package app.luma.feature.onboarding.ai

import app.luma.core.data.api.IndexingControl
import app.luma.core.data.api.PeopleRepository
import app.luma.core.model.FaceGroupingConsent
import app.luma.core.preferences.SettingKeys
import app.luma.core.preferences.SettingsStore

/**
 * Where the person's two AI answers go (first-run.md §8). Every call is main-safe: the
 * implementation moves to IO itself. Nothing runs before consent (D21): until the first answer the
 * runtime must read "off".
 */
interface AiConsentSink {
    /**
     * Sheet 1 answered. [enabled] false is Not now (nothing is downloaded, nothing runs).
     * [allowMobileData] is "Turn on and use mobile data" for this download; otherwise Wi-Fi only.
     */
    suspend fun setSearchConsent(enabled: Boolean, allowMobileData: Boolean)

    /** Sheet 2 answered with one of the two equal choices. */
    suspend fun setFaceConsent(granted: Boolean)

    /**
     * First run ended without a "yes": keeps the runtime off. `ai.understand_enabled` defaults to
     * true in Settings (after consent), so this writes false once, only while it's still default.
     */
    suspend fun keepOffUntilAsked()
}

/** Settings, indexing control and people consent behind one seam. */
class PreferencesAiConsentSink(
    private val settings: SettingsStore,
    private val indexing: IndexingControl,
    private val people: PeopleRepository,
) : AiConsentSink {

    override suspend fun setSearchConsent(enabled: Boolean, allowMobileData: Boolean) {
        settings.set(SettingKeys.AiUnderstandEnabled, enabled)
        if (!enabled) return
        settings.set(SettingKeys.AiModelDownloads, if (allowMobileData) "any" else "wifi")
        // The runtime schedules itself (charger for the first pass, D22); this only wakes it.
        indexing.resume()
    }

    override suspend fun setFaceConsent(granted: Boolean) {
        settings.set(SettingKeys.AiFaces, granted)
        people.setConsent(
            if (granted) FaceGroupingConsent.Granted else FaceGroupingConsent.Declined,
            purge = false,
        )
    }

    override suspend fun keepOffUntilAsked() {
        if (!settings.isChanged(SettingKeys.AiUnderstandEnabled).value) {
            settings.set(SettingKeys.AiUnderstandEnabled, false)
        }
    }
}

/** Records calls; for tests and previews. */
class FakeAiConsentSink : AiConsentSink {
    data class Search(val enabled: Boolean, val allowMobileData: Boolean)

    val searchCalls = mutableListOf<Search>()
    val faceCalls = mutableListOf<Boolean>()
    var keptOff = 0
        private set

    override suspend fun setSearchConsent(enabled: Boolean, allowMobileData: Boolean) {
        searchCalls += Search(enabled, allowMobileData)
    }

    override suspend fun setFaceConsent(granted: Boolean) {
        faceCalls += granted
    }

    override suspend fun keepOffUntilAsked() {
        keptOff++
    }
}
