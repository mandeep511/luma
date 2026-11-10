package app.luma.core.telemetry_android

import android.app.Application
import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import androidx.tracing.Trace
import app.luma.core.telemetry.CaptureState
import app.luma.core.telemetry.DiagnosticsHost
import app.luma.core.telemetry.Flusher
import app.luma.core.telemetry.Level
import app.luma.core.telemetry.MetricGroup
import app.luma.core.telemetry.ProcessFilter
import app.luma.core.telemetry.StorageEntry
import app.luma.core.telemetry.StoreTier
import app.luma.core.telemetry.Telemetry
import app.luma.core.telemetry.TelemetryConfig
import app.luma.core.telemetry.Tracer
import app.luma.core.telemetry.catalog.ProcTelemetry
import app.luma.core.telemetry.catalog.ProcessKind
import app.luma.core.telemetry.catalog.standardGroups
import app.luma.core.telemetry.live.LaneSource
import app.luma.core.telemetry.live.LiveStats
import app.luma.core.telemetry.reader.TelemetryReader
import app.luma.core.telemetry.store.Policy
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import java.io.File
import java.io.OutputStream
import java.time.ZoneId
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** Perfetto hook (section 6.3): the `traced {}` label becomes an atrace section. */
object AndroidTracer : Tracer {
    override fun begin(label: String) = Trace.beginSection(label)

    override fun end() = Trace.endSection()
}

class TelemetryOptions(
    /**
     * `Ui` for the main process, `Ml` inside the `:ml` process (segments go to `telemetry/ml/`).
     */
    val process: ProcessKind = ProcessKind.Ui,
    /** `ApplicationInfo.FLAG_DEBUGGABLE`. Debug builds start at Debug level; release at Full. */
    val debuggable: Boolean = false,
    val startLevel: Int = if (debuggable) Level.DEBUG else Level.FULL,
    /**
     * Extra per-frame consumers (the ML governor's feedback). Same callback, no second listener.
     */
    val frameListeners: List<FrameCollector.FrameListener> = emptyList(),
    /** Count main-thread disk and network violations (release, Full). */
    val strictModeCounting: Boolean = true,
)

/**
 * One-call setup for `:app` (and for the `:ml` process). See `feature/diagnostics/WIRING.md`.
 *
 * ```
 * // LumaApplication.onCreate, right after the graph is created (it only wires factories):
 * val rt = AndroidTelemetry.install(this, graph.metricGroups, TelemetryOptions(debuggable = ...))
 * ```
 *
 * Main-thread cost: registry freeze, the main stripe, a few object constructions and listener
 * registrations (target <= 0.2 ms, to verify). Everything involving files runs on `luma-telemetry`.
 */
object AndroidTelemetry {
    @Volatile private var runtime: TelemetryRuntime? = null

    /** The one [DiagnosticsHost]; a harmless stub until [install] ran. */
    val host: DiagnosticsHost
        get() = runtime?.host ?: UnavailableHost

    /** Start-type bookkeeping; call `startup.fullyDrawn()` when the first viewport is drawn. */
    val startup: StartupMarks?
        get() = runtime?.startup

    /** The single exit-reason reader; subscribe here instead of reading `ApplicationExitInfo`. */
    val exits: ExitInfoReader?
        get() = runtime?.exitReader

    fun install(
        app: Application,
        groups: Collection<MetricGroup>,
        options: TelemetryOptions = TelemetryOptions(),
    ): TelemetryRuntime {
        runtime?.let {
            return it
        }
        val rt = TelemetryRuntime(app, groups, options)
        runtime = rt
        rt.start()
        return rt
    }

    /** `ComponentCallbacks2.onTrimMemory`. Counts the level and persists on `UI_HIDDEN`. */
    fun onTrimMemory(level: Int) {
        trimKindOf(level)?.let { ProcTelemetry.trim.inc(it) }
        if (level == android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) onBackground(false)
    }

    /**
     * `ProcessLifecycleOwner` ON_STOP (`sync = true`, fsync) or trim UI_HIDDEN (`sync = false`).
     */
    fun onBackground(sync: Boolean) {
        runtime?.postFlush(sync)
    }

    /** `:core:ml` installs the binder-backed lane source here (the `:ml` process owns the ring). */
    fun setLaneSource(source: LaneSource) {
        runtime?.lanes = source
    }

    /**
     * Adds a row to Diagnostics, Storage, "Everything else" (thumbnail cache, vector index, ...).
     */
    fun registerStorageProbe(label: String, bytes: () -> Long) {
        probes.add(label to bytes)
    }

    internal val probes = CopyOnWriteArrayList<Pair<String, () -> Long>>()
}

/** Owns the telemetry thread and everything that lives for the process. */
class TelemetryRuntime
internal constructor(
    private val app: Application,
    private val groups: Collection<MetricGroup>,
    private val options: TelemetryOptions,
) {
    private val thread =
        HandlerThread("luma-telemetry", Process.THREAD_PRIORITY_LOWEST).also { it.start() }
    private val handler = Handler(thread.looper)
    private val ready = CountDownLatch(1)

    @Volatile private var flusher: Flusher? = null
    @Volatile private var rootDir: File? = null
    @Volatile internal var lanes: LaneSource = LaneSource.Local
    private var ticks = 0
    private var crashRecorder: CrashRecorder? = null
    private var live: LiveStats? = null

    val startup: StartupMarks? = if (options.process == ProcessKind.Ui) StartupMarks() else null
    var frames: FrameCollector? = null
        private set

    var exitReader: ExitInfoReader? = null
        private set

    internal val capture = TraceCapture(app)

    internal val host: DiagnosticsHost = Host()

    private val tickTask =
        object : Runnable {
            override fun run() {
                val f = flusher ?: return
                f.tick()
                if (++ticks % PERSIST_EVERY_TICKS == 0) f.persist(false)
                handler.postDelayed(this, WINDOW_MS)
            }
        }

    /** Main thread, first thing in `Application.onCreate` (after the graph exists). */
    internal fun start() {
        val registry =
            Telemetry.start(
                standardGroups + groups,
                TelemetryConfig(
                    mainThread = Looper.getMainLooper().thread,
                    level = options.startLevel,
                    strict = options.debuggable,
                ),
            )
        Telemetry.tracer = AndroidTracer
        live = LiveStats(registry)

        if (options.process == ProcessKind.Ui) {
            // `proc.*` is the UI process's series; `:ml` reports its memory through `ml.*`.
            ProcTelemetry.session.inc()
            MemorySampler { rootDir?.freeBytes() ?: Long.MAX_VALUE }.bind()
            val marks = startup!!
            marks.attachTo(app)
            val fc = FrameCollector(marks, options.frameListeners)
            fc.attachTo(app)
            frames = fc
            if (options.strictModeCounting) StrictModeCounter.install(options.debuggable)
            StartInfoReader(app) { handler.post(it) }.register()
            marks.onApplicationCreated()
        }
        handler.post(::initOnTelemetryThread)
    }

    private fun initOnTelemetryThread() {
        val base = File(app.noBackupFilesDir, "telemetry")
        val root =
            if (options.process == ProcessKind.Ml) File(base, TelemetryReader.ML_DIR) else base
        rootDir = root
        val registry = Telemetry.registry ?: return
        val f = Flusher.open(registry, root, zone = ZoneId.systemDefault())
        try {
            f.recover()
        } catch (_: java.io.IOException) {}
        flusher = f

        val recorder = CrashRecorder(root, options.process)
        val crashRecovered = recorder.recover()
        recorder.install()
        crashRecorder = recorder

        // The persisted level wins over the start level once the prefs file is readable.
        val prefs = app.getSharedPreferences(ExitInfoReader.PREFS, Context.MODE_PRIVATE)
        if (prefs.contains(KEY_LEVEL) && !options.debuggable) {
            Telemetry.level = prefs.getInt(KEY_LEVEL, Level.FULL)
        }
        ready.countDown()
        handler.postDelayed(tickTask, WINDOW_MS)

        if (options.process == ProcessKind.Ui) {
            val reader = ExitInfoReader(app, root)
            exitReader = reader
            // About 5 s after the first frame in practice: nothing here is needed to draw.
            handler.postDelayed({ reader.ingest(crashRecovered) }, EXIT_INGEST_DELAY_MS)
        }
    }

    internal fun postFlush(sync: Boolean) {
        handler.post {
            val f = flusher ?: return@post
            f.tick()
            f.persist(sync)
        }
    }

    /** Runs [block] on `luma-telemetry` and waits (bounded). Inline when already on that thread. */
    private fun <T> call(default: T, block: (Flusher, File) -> T): T {
        if (!ready.await(3, TimeUnit.SECONDS)) return default
        val f = flusher ?: return default
        val root = rootDir ?: return default
        if (Looper.myLooper() === thread.looper) return block(f, root)
        val task = FutureTask { block(f, root) }
        handler.post(task)
        return try {
            task.get(5, TimeUnit.SECONDS)
        } catch (_: TimeoutException) {
            default
        }
    }

    private inner class Host : DiagnosticsHost {
        override val isAvailable: Boolean = true

        override var level: Int
            get() = Telemetry.level
            set(value) {
                Telemetry.level = value
                app.getSharedPreferences(ExitInfoReader.PREFS, Context.MODE_PRIVATE)
                    .edit()
                    // Debug is never persisted: it must not survive a restart.
                    .putInt(KEY_LEVEL, value.coerceAtMost(Level.FULL))
                    .apply()
            }

        override fun flushNow(sync: Boolean) {
            call(Unit) { f, _ -> f.flushNow(sync) }
        }

        override fun live(): LiveStats? = live

        override fun openReader(filter: ProcessFilter): TelemetryReader {
            flushNow(false)
            val root = rootDir.let { if (options.process == ProcessKind.Ml) it?.parentFile else it }
            return TelemetryReader.openProcesses(
                root ?: File(app.noBackupFilesDir, "telemetry"),
                ui = filter != ProcessFilter.MlOnly,
                ml = filter != ProcessFilter.UiOnly,
            )
        }

        override val lanes: LaneSource
            get() = this@TelemetryRuntime.lanes

        override fun usage(): Map<StoreTier, Long> = flusher?.lastUsageBytes ?: emptyMap()

        override val capBytes: Long = Policy().capBytes

        override fun otherStorage(): List<StorageEntry> {
            val list = ArrayList<StorageEntry>()
            for ((label, bytes) in AndroidTelemetry.probes) {
                list.add(
                    StorageEntry(
                        label,
                        try {
                            bytes()
                        } catch (_: Throwable) {
                            -1L
                        },
                    )
                )
            }
            list.add(StorageEntry("Trace captures", capture.bytes()))
            return list
        }

        override fun freeBytes(): Long = rootDir?.freeBytes() ?: Long.MAX_VALUE

        override fun debugRemainingMs(): Long = Telemetry.debugRemainingMs()

        override fun exportBundle(out: OutputStream) {
            flushNow(true)
            val root = rootDir.let { if (options.process == ProcessKind.Ml) it?.parentFile else it }
            if (root != null) TelemetryReader.writeBundle(root, out)
        }

        override fun deleteAll() {
            call(Unit) { f, root -> f.deleteAllData(root) }
        }

        override val captureState: CaptureState
            get() = capture.state

        override fun requestCapture() = capture.request()

        override val captureCount: Int
            get() = capture.count()

        override val refreshHz: Float
            get() = frames?.refreshHz ?: 0f
    }

    private companion object {
        const val WINDOW_MS = 60_000L
        const val PERSIST_EVERY_TICKS = 5
        const val EXIT_INGEST_DELAY_MS = 10_000L
        const val KEY_LEVEL = "level"
    }
}

/** Metro bindings so `:feature:diagnostics` (and anything else) can inject the host. */
@BindingContainer
@ContributesTo(AppScope::class)
object TelemetryBindings {
    @Provides fun diagnosticsHost(): DiagnosticsHost = AndroidTelemetry.host

    @Provides
    fun telemetryControl(): app.luma.core.telemetry.TelemetryControl = AndroidTelemetry.host
}

/** Before install (and in previews): everything empty, nothing throws. */
internal object UnavailableHost : DiagnosticsHost {
    override val isAvailable = false
    override var level: Int = Level.OFF

    override fun flushNow(sync: Boolean) = Unit

    override fun live(): LiveStats? = null

    override fun openReader(filter: ProcessFilter): TelemetryReader = TelemetryReader(emptyList())

    override val lanes: LaneSource = LaneSource.Local

    override fun usage(): Map<StoreTier, Long> = emptyMap()

    override val capBytes: Long = Policy().capBytes

    override fun otherStorage(): List<StorageEntry> = emptyList()

    override fun freeBytes(): Long = Long.MAX_VALUE

    override fun debugRemainingMs(): Long = -1L

    override fun exportBundle(out: OutputStream) = Unit

    override fun deleteAll() = Unit

    override val captureState = CaptureState.Unsupported

    override fun requestCapture() = Unit

    override val captureCount = 0
    override val refreshHz = 0f
}
