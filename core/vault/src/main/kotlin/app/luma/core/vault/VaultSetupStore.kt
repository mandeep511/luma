package app.luma.core.vault

import app.luma.core.preferences.InternalKeys
import app.luma.core.preferences.SettingsStore
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.StateFlow

/**
 * The first-use setup's durable half. It stores two facts and nothing else: whether the owner has
 * been shown what Locked is and proved the check, and which unlock method he chose. The door reads
 * [method] on every later open, so the explainer never returns.
 *
 * Not a user-facing setting: no registry entry, no "changed" badge, and it is not reset by Settings
 * › Reset. A debug broadcast can reset it for verification.
 */
@Inject
@SingleIn(AppScope::class)
class VaultSetupStore(private val settings: SettingsStore) {
    val completed: StateFlow<Boolean> = settings.observe(InternalKeys.VaultSetupComplete)

    /** Raw token flow; map it with [VaultUnlockMethod.fromToken] where a state is needed. */
    fun observeMethodToken(): StateFlow<String> = settings.observe(InternalKeys.VaultUnlockMethod)

    suspend fun method(): VaultUnlockMethod =
        VaultUnlockMethod.fromToken(settings.read(InternalKeys.VaultUnlockMethod))

    /** Records a proved choice. The proof itself happened in [VaultPrompt]. */
    suspend fun complete(method: VaultUnlockMethod) {
        settings.set(InternalKeys.VaultUnlockMethod, method.token)
        settings.set(InternalKeys.VaultSetupComplete, true)
    }

    /** Debug/verification only: the next Move to Locked explains and asks again. */
    suspend fun reset() {
        settings.reset(InternalKeys.VaultSetupComplete)
        settings.reset(InternalKeys.VaultUnlockMethod)
    }
}
