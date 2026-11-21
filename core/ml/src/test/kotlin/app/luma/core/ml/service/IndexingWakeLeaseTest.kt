package app.luma.core.ml.service

import app.luma.core.ml.notice.IndexNoticeKind
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.shadows.ShadowPowerManager

@RunWith(RobolectricTestRunner::class)
class IndexingWakeLeaseTest {
    @Test
    fun runningKeepsCpuAvailableAndEveryNonRunningStateReleasesIt() {
        val lease = IndexingWakeLease(RuntimeEnvironment.getApplication())
        try {
            val lock = ShadowPowerManager.getLatestWakeLock()
            for (kind in IndexNoticeKind.entries.filter { it != IndexNoticeKind.Running }) {
                lease.update(IndexNoticeKind.Running)
                lease.update(IndexNoticeKind.Running)
                assertTrue(lock.isHeld)
                lease.update(kind)
                assertFalse("$kind must release the CPU lease", lock.isHeld)
            }
            lease.update(IndexNoticeKind.Running)
            lease.close()
            lease.close()
            assertFalse(lock.isHeld)
        } finally {
            lease.close()
        }
    }
}
