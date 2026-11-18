package app.luma.app.ai

import android.app.Application
import android.content.Context
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.WorkManager
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.impl.utils.futures.SettableFuture
import app.luma.core.ml.work.ModelDownloadWorker
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class WorkManagerSearchDownloadTest {
    @Test
    fun searchRequestUsesOnlyExplicitNetworkPermissionAndNeverRequiresCharger() {
        for ((mobile, network) in
            listOf(false to NetworkType.UNMETERED, true to NetworkType.CONNECTED)) {
            val request = ModelDownloadWorker.request("search", mobile)
            assertEquals("search", request.workSpec.input.getString("pack"))
            assertEquals(
                "app.luma.core.ml.work.ModelDownloadWorker",
                request.workSpec.workerClassName,
            )
            assertEquals(network, request.workSpec.constraints.requiredNetworkType)
            // The OS "storage low" flag parked the 16 Nov downloads in a queue that could not
            // name its condition; the pre-flight's own numbers are the storage gate now.
            assertFalse(request.workSpec.constraints.requiresStorageNotLow())
            assertFalse(request.workSpec.constraints.requiresCharging())
        }
    }

    @Test
    fun acknowledgedUniqueWorkSurvivesAdapterRecreationAndPolicyChangesReplaceOnlySearch() =
        runBlocking {
            val context = RuntimeEnvironment.getApplication()
            // Even if a Robolectric scheduler starts work, no real download implementation can run.
            val factory =
                object : WorkerFactory() {
                    override fun createWorker(
                        appContext: Context,
                        workerClassName: String,
                        workerParameters: WorkerParameters,
                    ): ListenableWorker =
                        object : ListenableWorker(appContext, workerParameters) {
                            override fun startWork() = SettableFuture.create<Result>()
                        }
                }
            // Re-initializable per test: a plain initialize would leak the singleton across
            // Robolectric classes in the same sandbox.
            androidx.work.testing.WorkManagerTestInitHelper.initializeTestWorkManager(
                context,
                Configuration.Builder().setWorkerFactory(factory).build(),
            )
            val manager = WorkManager.getInstance(context)
            val transport = WorkManagerSearchDownload(context, manager)
            fun active() =
                manager.getWorkInfosForUniqueWork("luma-model-search").get().filter {
                    !it.state.isFinished
                }
            try {
                transport.ensureQueued(false)
                val wifi = active().single()
                assertEquals(NetworkType.UNMETERED, wifi.constraints.requiredNetworkType)
                WorkManagerSearchDownload(context, manager).ensureQueued(false)
                assertEquals(wifi.id, active().single().id)
                transport.ensureQueued(true)
                val mobile = active().single()
                assertNotEquals(wifi.id, mobile.id)
                assertEquals(NetworkType.CONNECTED, mobile.constraints.requiredNetworkType)
                assertFalse(mobile.constraints.requiresCharging())
                assertTrue(manager.getWorkInfosForUniqueWork("luma-model-people").get().isEmpty())
                assertTrue(manager.getWorkInfosForUniqueWork("luma-model-editing").get().isEmpty())
                transport.cancel()
                assertTrue(active().isEmpty())
            } finally {
                manager.cancelAllWork().result.get()
            }
        }
}
