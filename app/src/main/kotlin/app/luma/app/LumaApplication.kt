package app.luma.app

import android.app.Application
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.os.PowerManager
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.work.WorkManager
import app.luma.app.di.AppGraph
import app.luma.app.settings.DiskModelPackFiles
import app.luma.app.settings.PackHealth
import app.luma.app.settings.PackHealthScheduler
import app.luma.core.common.LumaTrace
import app.luma.core.common.traceSection
import app.luma.core.ml.work.ModelDownloadWorker
import app.luma.core.telemetry_android.AndroidTelemetry
import app.luma.core.telemetry_android.TelemetryOptions
import dev.zacsweers.metro.createGraphFactory
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class LumaApplication : Application(), androidx.work.Configuration.Provider {
    override val workManagerConfiguration: androidx.work.Configuration
        get() =
            androidx.work.Configuration.Builder()
                .apply {
                    if (::graph.isInitialized) setWorkerFactory(graph.generationWorkerFactory)
                }
                .build()

    /**
     * Process-wide DI graph. Construction only wires factories; every @SingleIn binding is created
     * on first use, so nothing heavy (database open, model load) happens at startup.
     */
    val onboardingScope by lazy {
        kotlinx.coroutines.CoroutineScope(
            kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default
        )
    }
    val onboardingStore by lazy {
        app.luma.feature.onboarding.AndroidOnboardingStore(this, onboardingScope)
    }
    val onboardingController by lazy {
        app.luma.feature.onboarding.OnboardingController(
            onboardingStore,
            BuildConfig.VERSION_CODE.toLong(),
        )
    }

    val searchSetup by lazy {
        app.luma.app.ai.SearchSetupCoordinator(
            graph.settingsStore,
            app.luma.app.ai.WorkManagerSearchDownload(this),
            { graph.mlGateway.resumeBackgroundIndexing() },
            onboardingScope,
        )
    }
    val aiConsentSink by lazy {
        val preferences =
            app.luma.feature.onboarding.ai.PreferencesAiConsentSink(
                graph.settingsStore,
                graph.indexingControl,
                graph.peopleRepository,
            )
        object : app.luma.feature.onboarding.ai.AiConsentSink by preferences {
            override suspend fun setSearchConsent(enabled: Boolean, allowMobileData: Boolean) =
                searchSetup.setSearchConsent(enabled, allowMobileData)

            override suspend fun resumeSearchConsent() = searchSetup.reconcile()
        }
    }

    lateinit var graph: AppGraph
        private set

    override fun onCreate() {
        super.onCreate()
        val processName = Application.getProcessName()
        if (processName.endsWith(":ml") || processName.endsWith(":embedding_probe")) return
        LumaTrace.install(AndroidTracer)
        DebugHooks.onApplicationCreate(this)
        graph =
            traceSection("Luma.createGraph") { createGraphFactory<AppGraph.Factory>().create(this) }
        app.luma.app.automation.AutomationRuntime.attachApplication(this, graph)
        // The scheduler distinguishes Still from Background/ScreenOff; without these signals C3
        // bulk is capped at 30 ms and never starts. Wire both, including the initial state.
        val power = getSystemService(PowerManager::class.java)
        graph.mlGateway.setScreenOn(power?.isInteractive == true)
        ContextCompat.registerReceiver(
            this,
            object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    graph.mlGateway.setScreenOn(intent?.action == Intent.ACTION_SCREEN_ON)
                }
            },
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        searchSetup.start()
        // A pack whose download failed (space, network) re-arms itself once the condition clears:
        // one quiet pass here — the moment the app opens with room to spare — and the periodic
        // charging-constrained pass covers the phone that stays in a pocket.
        PackHealthScheduler.schedule(this)
        onboardingScope.launch(Dispatchers.IO) {
            val root = File(filesDir, ModelDownloadWorker.MODELS_DIR)
            PackHealth(
                    settings = graph.settingsStore,
                    files = DiskModelPackFiles(root),
                    queue = app.luma.app.ai.WorkManagerSearchDownload(this@LumaApplication),
                    liveRoot = root,
                    workManager = { WorkManager.getInstance(this@LumaApplication) },
                )
                .pass()
        }
        onboardingScope.launch {
            val reminders =
                app.luma.feature.memories.state.MemoriesReminderSettings(this@LumaApplication)
            if (reminders.isEnabled()) {
                app.luma.app.memories.MemoriesReminderScheduler.sync(
                    this@LumaApplication,
                    enabled = true,
                )
            }
        }
        graph.thisIsMeSync.start()
        // Library change observation belongs to the process, not to whichever screen happened to be
        // first composed. Started here, a restored session that lands on the viewer, a folder or
        // search still notices a new screenshot or a deletion; the All ViewModel's own start() is
        // idempotent and stays as the path for tests and fixtures.
        graph.librarySync.start()
        // Evidence delivery belongs to the process, independent of which gallery surface opened.
        // The bridge owns consent checks and visibility-gated runtime polling, and start is
        // idempotent.
        // Jobs remain owned when the Activity disappears; the repository mutex coalesces this
        // fallback with direct evidence-driven maintenance. No model inference or Pause change.
        app.luma.app.people.PeopleMaintenanceScheduler.schedule(this)
        graph.mlResultsBridge.start()
        // A face purge recorded before this build left the runtime claiming face results the
        // catalog no longer holds; nothing the owner taps can restart that state. Settle it once
        // per process start, before any collection replays it back.
        onboardingScope.launch(Dispatchers.IO) {
            runCatching {
                (graph.peopleRepository as? app.luma.core.data.people.CatalogPeopleRepository)
                    ?.reconcilePurgedFaceEvidence()
            }
        }
        // A process death inside Locked leaves no session, and a move interrupted at any step is
        // resolved before the grid can render: the photo is in exactly one place afterwards.
        onboardingScope.launch {
            graph.vaultRepository.recover()
            graph.vaultRepository.purgeShareCache()
        }
        // The notification's one number comes from the same model the app renders; publish it
        // while the app is hidden, when the notification is the only surface.
        app.luma.app.ai.IndexProgressRelay(graph.indexingStatus, onboardingScope).start()
        AndroidTelemetry.install(
            this,
            graph.metricGroups,
            TelemetryOptions(
                debuggable = BuildConfig.DEBUG,
                // The one per-window frame callback also feeds the ML governor: real frame activity
                // and real overrun windows, so bulk quanta yield while the user is scrolling.
                frameListeners = listOf(app.luma.app.perf.MlFrameFeedback(graph.mlGateway::signal)),
            ),
        )
        ProcessLifecycleOwner.get()
            .lifecycle
            .addObserver(
                object : DefaultLifecycleObserver {
                    override fun onStart(owner: LifecycleOwner) {
                        // Wake catalog delivery immediately when the user returns.
                        app.luma.core.ml.work.IndexResultAccess.visible = true
                        graph.mlGateway.setAppVisible(true)
                        // Gallery is visible again: its own surfaces carry progress.
                        app.luma.core.ml.service.IndexingForegroundService.stop(
                            this@LumaApplication
                        )
                    }

                    override fun onStop(owner: LifecycleOwner) {
                        app.luma.core.ml.work.IndexResultAccess.visible = false
                        // The Locked door is closed by the process's own lifecycle, not only by a
                        // composed screen: a viewer over Locked can never outlive backgrounding.
                        graph.vaultSession.lock()
                        graph.thumbnailPipeline.purgeSecure()
                        graph.mlGateway.setAppVisible(false)
                        // Opening the notification may finish the foreground bulk window. Re-arm
                        // durable work on every hide so close-after-open never silently ends it.
                        graph.mlGateway.resumeBackgroundIndexing()
                        // The foreground service is started from MainActivity.onPause: onStop is
                        // too late for an FGS start on Android 12+, and stopping it here would undo
                        // that start immediately.
                        AndroidTelemetry.onBackground(sync = true)
                    }
                }
            )
        registerComponentCallbacks(
            object : ComponentCallbacks2 {
                // Drop prefetch, then shrink the thumbnail cache (pipeline contract).
                override fun onTrimMemory(level: Int) {
                    graph.thumbnailPipeline.onTrimMemory(level)
                    AndroidTelemetry.onTrimMemory(level)
                }

                override fun onConfigurationChanged(newConfig: Configuration) = Unit

                @Deprecated("Superseded by onTrimMemory")
                override fun onLowMemory() =
                    graph.thumbnailPipeline.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
            }
        )
    }
}
