package app.luma.core.ml.service

import android.Manifest
import android.content.Intent
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class IndexingForegroundServiceTest {
    @Test
    fun systemTimeBudgetReleasesTheServiceInsteadOfLeavingItToCrash() {
        shadowOf(RuntimeEnvironment.getApplication())
            .declareComponentUnbindable(
                android.content.ComponentName(
                    RuntimeEnvironment.getApplication(),
                    MlService::class.java,
                )
            )
        val controller = Robolectric.buildService(IndexingForegroundService::class.java).create()
        try {
            controller
                .get()
                .onTimeout(1, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            org.junit.Assert.assertTrue(shadowOf(controller.get()).isStoppedBySelf)
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun deniedShadePermissionDoesNotDisableTheIndexingWorkHost() {
        shadowOf(RuntimeEnvironment.getApplication())
            .denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(RuntimeEnvironment.getApplication())
            .declareComponentUnbindable(
                android.content.ComponentName(
                    RuntimeEnvironment.getApplication(),
                    MlService::class.java,
                )
            )
        val controller = Robolectric.buildService(IndexingForegroundService::class.java).create()
        try {
            controller.get().onStartCommand(Intent(), 0, 1)
            assertNotNull(
                "An FGS notification is required even when Android hides it from the shade",
                shadowOf(controller.get()).lastForegroundNotification,
            )
        } finally {
            controller.destroy()
        }
    }
}
