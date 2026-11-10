package app.luma.feature.onboarding

import android.content.Context
import android.content.SharedPreferences
import app.luma.feature.onboarding.flow.AccessOutcome
import app.luma.feature.onboarding.limited.LimitedCardMemory
import java.io.File
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * [OnboardingStore] over a private `SharedPreferences` file plus a marker file in
 * `noBackupFilesDir` (first-run.md 12).
 *
 * - The preferences file is included in Auto Backup, so a reinstall brings back "completed" and the
 *   consents. The marker is excluded from backup, so "completed but no marker" means a restored
 *   reinstall (the Welcome back panel). The marker is never written from preferences.
 * - Loading and saving run on [io]; [prefs] is null until the first load finishes. Updates made
 *   before that are queued and applied on top of what was loaded.
 * - Writes are coalesced (conflated), so a burst of updates costs one disk write.
 *
 * Nothing stored is an identifier.
 */
class AndroidOnboardingStore(
    context: Context,
    scope: CoroutineScope,
    io: CoroutineDispatcher = Dispatchers.IO,
) : OnboardingStore {
    private val appContext = context.applicationContext
    private val state = MutableStateFlow<OnboardingPrefs?>(null)
    private val lock = Any()
    private var pending: MutableList<(OnboardingPrefs) -> OnboardingPrefs>? = mutableListOf()
    private val writes = Channel<OnboardingPrefs>(Channel.CONFLATED)

    override val prefs: StateFlow<OnboardingPrefs?> = state

    init {
        scope.launch(io) {
            val loaded = load()
            synchronized(lock) {
                var value = loaded
                pending?.forEach { value = it(value) }
                pending = null
                state.value = value
                if (value != loaded) writes.trySend(value)
            }
        }
        scope.launch(io) { for (p in writes) save(p) }
    }

    override fun update(transform: (OnboardingPrefs) -> OnboardingPrefs) {
        synchronized(lock) {
            val queue = pending
            if (queue != null) {
                queue += transform
                return
            }
            val next = transform(state.value ?: OnboardingPrefs())
            if (next == state.value) return
            state.value = next
            writes.trySend(next)
        }
    }

    private fun sp(): SharedPreferences =
        appContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    private fun marker() = File(appContext.noBackupFilesDir, MARKER)

    private fun load(): OnboardingPrefs {
        val p = sp()
        fun tri(key: String): Boolean? = if (p.contains(key)) p.getBoolean(key, false) else null
        return OnboardingPrefs(
            completed = p.getBoolean(K_COMPLETED, false),
            installMarkerPresent = marker().exists(),
            lastVersionCode = p.getLong(K_VERSION, 0L),
            everGranted = p.getBoolean(K_EVER_GRANTED, false),
            denialCount = p.getInt(K_DENIALS, 0),
            lastOutcome =
                p.getString(K_OUTCOME, null)?.let { n ->
                    AccessOutcome.entries.firstOrNull { it.name == n }
                },
            limitedCard =
                LimitedCardMemory(
                    dismissedAtEpochDay = p.getLong(K_CARD_DAY, LimitedCardMemory.NEVER_DISMISSED),
                    dismissCount = p.getInt(K_CARD_COUNT, 0),
                ),
            aiInviteShown = p.getBoolean(K_INVITE_SHOWN, false),
            searchConsent = tri(K_SEARCH),
            faceConsent = tri(K_FACES),
            readyDelivered = p.getBoolean(K_READY, false),
            doneDelivered = p.getBoolean(K_DONE, false),
        )
    }

    private fun save(v: OnboardingPrefs) {
        sp()
            .edit()
            .apply {
                putBoolean(K_COMPLETED, v.completed)
                putLong(K_VERSION, v.lastVersionCode)
                putBoolean(K_EVER_GRANTED, v.everGranted)
                putInt(K_DENIALS, v.denialCount)
                if (v.lastOutcome == null) remove(K_OUTCOME)
                else putString(K_OUTCOME, v.lastOutcome.name)
                putLong(K_CARD_DAY, v.limitedCard.dismissedAtEpochDay)
                putInt(K_CARD_COUNT, v.limitedCard.dismissCount)
                putBoolean(K_INVITE_SHOWN, v.aiInviteShown)
                v.searchConsent.let {
                    if (it == null) remove(K_SEARCH) else putBoolean(K_SEARCH, it)
                }
                v.faceConsent.let { if (it == null) remove(K_FACES) else putBoolean(K_FACES, it) }
                putBoolean(K_READY, v.readyDelivered)
                putBoolean(K_DONE, v.doneDelivered)
            }
            .apply()
        val m = marker()
        if (v.installMarkerPresent) {
            if (!m.exists()) runCatching { m.createNewFile() }
        } else if (m.exists()) {
            m.delete()
        }
    }

    private companion object {
        const val FILE = "luma_onboarding"
        const val MARKER = "luma_onboarding_marker"
        const val K_COMPLETED = "completed"
        const val K_VERSION = "last_version_code"
        const val K_EVER_GRANTED = "ever_granted"
        const val K_DENIALS = "denial_count"
        const val K_OUTCOME = "last_outcome"
        const val K_CARD_DAY = "limited_card_dismissed_day"
        const val K_CARD_COUNT = "limited_card_dismiss_count"
        const val K_INVITE_SHOWN = "ai_invite_shown"
        const val K_SEARCH = "search_consent"
        const val K_FACES = "face_consent"
        const val K_READY = "ready_delivered"
        const val K_DONE = "done_delivered"
    }
}
