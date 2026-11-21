package app.luma.core.ml.service

import android.content.Context
import android.os.PowerManager
import app.luma.core.ml.notice.IndexNoticeKind

/** The user-started service has no WorkManager wake owner. Never holds the display awake. */
internal class IndexingWakeLease(context: Context) : AutoCloseable {
    private val lock =
        context
            .getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Gallery:FinishNow")
            .apply { setReferenceCounted(false) }

    @Synchronized
    fun update(kind: IndexNoticeKind) {
        if (kind == IndexNoticeKind.Running) {
            if (!lock.isHeld) lock.acquire(MAX_RUN_MILLIS)
        } else close()
    }

    @Synchronized
    override fun close() {
        if (lock.isHeld) lock.release()
    }

    private companion object {
        // Same upper bound as mediaProcessing FGS. Normal waits/endings release much sooner.
        const val MAX_RUN_MILLIS = 6L * 60 * 60 * 1000
    }
}
