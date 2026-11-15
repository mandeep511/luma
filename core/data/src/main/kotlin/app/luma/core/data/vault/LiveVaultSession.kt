package app.luma.core.data.vault

import app.luma.core.data.api.VaultSession
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The one unlock authority. It is intentionally in memory only: no token is written to disk, so a
 * process kill closes the door, and the UI closes it on `ON_STOP` and when the route leaves.
 */
@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class LiveVaultSession : VaultSession {
    private val unlocked = AtomicBoolean(false)

    override val isUnlocked: Boolean
        get() = unlocked.get()

    override fun unlock() {
        unlocked.set(true)
    }

    override fun lock() {
        unlocked.set(false)
    }
}
