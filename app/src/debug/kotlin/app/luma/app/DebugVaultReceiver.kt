package app.luma.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import kotlinx.coroutines.launch

/**
 * Debug-only recovery and verification hooks for the Locked folder. Contributed by the `debug`
 * source set, so release builds never expose a way to empty the vault.
 *
 * `app.luma.debug.VAULT_RESTORE` is the permanent non-UI escape hatch: every committed entry goes
 * back into MediaStore with its original name, date and folder, and the vault row is removed. It
 * logs one line per entry and a summary under the `LumaVault` tag, including failures.
 */
class DebugVaultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as LumaApplication
        val action = intent.action ?: return
        if (action != ACTION_RESTORE && action != ACTION_RESET_SETUP) return
        Log.i(TAG, "debug receive $action")
        val pending = goAsync()
        app.onboardingScope.launch {
            try {
                when (action) {
                    ACTION_RESTORE -> {
                        val report = app.graph.vaultRepository.restoreAll()
                        Log.i(
                            TAG,
                            "VAULT_RESTORE restored=${report.restored} " +
                                "discarded=${report.discarded} failed=${report.failed}",
                        )
                        report.details.forEach { Log.i(TAG, it) }
                    }
                    ACTION_RESET_SETUP -> {
                        app.graph.vaultSetupStore.reset()
                        Log.i(TAG, "VAULT_RESET_SETUP done: the next move explains again")
                    }
                }
            } catch (error: Exception) {
                Log.e(TAG, "$action failed", error)
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        const val TAG = "LumaVault"
        const val ACTION_RESTORE = "app.luma.debug.VAULT_RESTORE"
        const val ACTION_RESET_SETUP = "app.luma.debug.VAULT_RESET_SETUP"
    }
}
