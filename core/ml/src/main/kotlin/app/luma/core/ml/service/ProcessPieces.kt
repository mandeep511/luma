package app.luma.core.ml.service

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Debug
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.tracing.Trace
import app.luma.core.ml.scheduler.JobClass
import app.luma.core.ml.scheduler.Lane
import app.luma.core.ml.scheduler.LaneDispatchers
import app.luma.core.ml.scheduler.MemoryReading
import app.luma.core.ml.scheduler.MlLog
import app.luma.core.ml.scheduler.MlTracer
import app.luma.core.ml.scheduler.SystemSignal
import java.io.File
import java.io.RandomAccessFile
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Plugged-in is charging for indexing policy even when Android reports `NOT_CHARGING` at 100%.
 * `BatteryManager.isCharging` and the status alone both go false in that state, which used to leave
 * background analysis waiting for a charger that was already connected.
 */
fun isChargingBatteryIntent(intent: Intent): Boolean =
    isChargingBatteryState(
        status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1),
        plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0),
    )

fun isChargingBatteryState(status: Int, plugged: Int): Boolean =
    plugged != 0 ||
        status == BatteryManager.BATTERY_STATUS_CHARGING ||
        status == BatteryManager.BATTERY_STATUS_FULL

/**
 * One dedicated thread per lane (section 2.4). Nice values are set on the thread itself, so backend
 * thread pools created there (XNNPACK, ORT intra-op) inherit them: C0/CPU-big at FOREGROUND (never
 * display priority), bulk lanes at BACKGROUND (+10).
 */
class LaneThreads : LaneDispatchers, AutoCloseable {
    private val executors =
        Lane.entries.associateWith { lane ->
            Executors.newSingleThreadExecutor { r ->
                Thread(
                    {
                        Process.setThreadPriority(priorityOf(lane))
                        r.run()
                    },
                    "luma-${lane.trackName.replace('/', '-')}",
                )
            }
        }
    private val dispatchers: Map<Lane, CoroutineDispatcher> = executors.mapValues {
        it.value.asCoroutineDispatcher()
    }

    /** The Conductor's own thread. */
    val conductor: CoroutineDispatcher =
        Executors.newSingleThreadExecutor { r ->
                Thread(
                    {
                        Process.setThreadPriority(Process.THREAD_PRIORITY_DEFAULT)
                        r.run()
                    },
                    "luma-ml-conductor",
                )
            }
            .asCoroutineDispatcher()

    override fun dispatcherFor(lane: Lane): CoroutineDispatcher = dispatchers.getValue(lane)

    override fun close() {
        executors.values.forEach { it.shutdownNow() }
    }

    private fun priorityOf(lane: Lane): Int =
        when (lane) {
            Lane.CpuBig,
            Lane.Gpu -> Process.THREAD_PRIORITY_FOREGROUND
            Lane.Npu,
            Lane.Decode ->
                Process.THREAD_PRIORITY_BACKGROUND + Process.THREAD_PRIORITY_MORE_FAVORABLE
            Lane.CpuLittle,
            Lane.Net -> Process.THREAD_PRIORITY_BACKGROUND
        }
}

/** Perfetto: one async track per lane, `class:label` sections, counters (section 7). */
object AndroidMlTracer : MlTracer {
    override fun beginQuantum(lane: Lane, cls: JobClass, label: String, cookie: Int) {
        if (Trace.isEnabled())
            Trace.beginAsyncSection(lane.trackName + ":" + cls.name + ":" + label, cookie)
    }

    override fun endQuantum(lane: Lane, cls: JobClass, label: String, cookie: Int) {
        if (Trace.isEnabled())
            Trace.endAsyncSection(lane.trackName + ":" + cls.name + ":" + label, cookie)
    }

    override fun counter(name: String, value: Long) {
        if (Trace.isEnabled())
            Trace.setCounter(
                name,
                value.coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt(),
            )
    }
}

/**
 * 4 KB mmap'd flight recorder (section 1.6): the asset fingerprint and node in flight before each
 * invoke. A dirty mapped page survives a native SIGSEGV, so the next start can attribute the crash
 * to the asset and feed quarantine.
 */
class FlightRecorder(file: File) {
    private val map: MappedByteBuffer =
        RandomAccessFile(file, "rw").use { raf ->
            raf.setLength(SIZE.toLong())
            raf.channel.map(FileChannel.MapMode.READ_WRITE, 0, SIZE.toLong())
        }

    /** What was in flight when the previous process died (read once at startup). */
    val previous: Pair<String, String>? = read()

    private fun read(): Pair<String, String>? {
        val len = map.getShort(0).toInt()
        if (len <= 0 || len > SIZE - 2) return null
        val bytes = ByteArray(len)
        for (i in 0 until len) bytes[i] = map.get(2 + i)
        val s = String(bytes, Charsets.UTF_8)
        val bar = s.indexOf('|')
        return if (bar < 0) null else s.substring(0, bar) to s.substring(bar + 1)
    }

    @Synchronized
    fun mark(fp: String, node: String) {
        val b = "$fp|$node".toByteArray(Charsets.UTF_8)
        for (i in b.indices) map.put(2 + i, b[i])
        map.putShort(0, b.size.toShort())
    }

    @Synchronized
    fun clear() {
        map.putShort(0, 0)
    }

    private companion object {
        const val SIZE = 4096
    }
}

/**
 * ApplicationExitInfo for the `:ml` process (API 30+): LMK penalty and native-crash attribution.
 */
class ExitHistory(private val context: Context) {
    class Summary(val lmkRecently: Boolean, val nativeCrashLast: Boolean, val deathsThisWeek: Int)

    fun read(processName: String): Summary {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return Summary(false, false, 0)
        val am =
            context.getSystemService(ActivityManager::class.java) ?: return Summary(false, false, 0)
        val exits =
            am.getHistoricalProcessExitReasons(null, 0, 32).filter { it.processName == processName }
        val now = System.currentTimeMillis()
        val day = 24L * 3600 * 1000
        val lmk = exits.any {
            it.reason == ApplicationExitInfo.REASON_LOW_MEMORY && now - it.timestamp < day
        }
        val native = exits.firstOrNull()?.reason == ApplicationExitInfo.REASON_CRASH_NATIVE
        val week = exits.count {
            now - it.timestamp < 7 * day &&
                (it.reason == ApplicationExitInfo.REASON_LOW_MEMORY ||
                    it.reason == ApplicationExitInfo.REASON_CRASH_NATIVE ||
                    it.reason == ApplicationExitInfo.REASON_CRASH)
        }
        return Summary(lmk, native, week)
    }
}

/**
 * Thermal, power and memory readings for the governor and residency budget (section 4.1): thermal
 * headroom at <= 0.1 Hz while ML is active, live status even while work is thermally blocked,
 * battery via sticky broadcasts, memory info at <= 1 Hz. Runs in the `:ml` process on a background
 * dispatcher. Forecast sampling and memory errors cannot kill the live-status polling loop.
 */
class SystemMonitor(
    private val context: Context,
    private val onSignal: (SystemSignal) -> Unit,
    private val onMemory: (MemoryReading) -> Unit,
) {
    private val power = context.getSystemService(PowerManager::class.java)
    private val activity = context.getSystemService(ActivityManager::class.java)
    @Volatile var lmkPenalty: Float = 1f
    private var sampling: Job? = null
    private var lastHeadroomSampleAt = Long.MIN_VALUE / 2
    private var thermalListenerRegistered = false
    private val thermalListener = PowerManager.OnThermalStatusChangedListener {
        // Re-read current status instead of forwarding a potentially queued older callback.
        sampleSafely("thermal status callback") { sampleThermalStatus() }
    }

    private val batteryReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) = publishPower(intent)
        }

    private val powerSaveReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.let {
                    publishPower(it)
                }
            }
        }

    fun start(scope: CoroutineScope, active: () -> Boolean) {
        ContextCompat.registerReceiver(
                context,
                batteryReceiver,
                IntentFilter(Intent.ACTION_BATTERY_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            ?.let { publishPower(it) }
        val f =
            IntentFilter().apply {
                addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
                addAction(PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED)
            }
        ContextCompat.registerReceiver(
            context,
            powerSaveReceiver,
            f,
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        sampleSafely("thermal listener registration") {
            val listenerExecutor =
                java.util.concurrent.Executor { command ->
                    scope.launch { command.run() }
                }
            power?.addThermalStatusListener(listenerExecutor, thermalListener)
            thermalListenerRegistered = power != null
        }
        sampling = scope.launch {
            while (isActive) {
                // A thermal pause must not stop the readings needed to lift that pause.
                sampleSafely("thermal status") { sampleThermalStatus() }
                if (active()) {
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastHeadroomSampleAt >= 10_000) {
                        lastHeadroomSampleAt = now
                        sampleSafely("thermal forecast") { sampleThermalForecast() }
                    }
                    sampleSafely("memory") { sampleMemory() }
                }
                delay(1_000)
            }
        }
        sampleSafely("initial memory") { sampleMemory() }
    }

    fun stop() {
        sampling?.cancel()
        sampling = null
        if (thermalListenerRegistered) {
            sampleSafely("thermal listener removal") {
                power?.removeThermalStatusListener(thermalListener)
            }
            thermalListenerRegistered = false
        }
        runCatching { context.unregisterReceiver(batteryReceiver) }
        runCatching { context.unregisterReceiver(powerSaveReceiver) }
    }

    private fun publishPower(intent: Intent) {
        val charging = isChargingBatteryIntent(intent)
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, 100)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        onSignal(
            SystemSignal.Power(
                charging = charging,
                batteryPercent = level * 100 / scale,
                powerSave = power?.isPowerSaveMode == true,
                deviceIdle = power?.isDeviceIdleMode == true,
            )
        )
    }

    private fun sampleThermalStatus() {
        val pm = power ?: return
        val severe = pm.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE
        onSignal(SystemSignal.Thermal(Float.NaN, severe))
    }

    private fun sampleThermalForecast() {
        val pm = power ?: return
        val headroom =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) pm.getThermalHeadroom(10)
            else Float.NaN
        val status = pm.currentThermalStatus
        val severe = status >= PowerManager.THERMAL_STATUS_SEVERE
        // Log transitions only: the governor treats >=0.85 headroom as hot, and a frozen reading is
        // indistinguishable from a real one unless the samples are visible.
        val now = System.currentTimeMillis()
        val bucket = (headroom * 100).toInt()
        if (
            status != lastThermalStatus ||
                bucket != lastThermalBucket ||
                now - lastThermalAt >= 30_000
        ) {
            lastThermalStatus = status
            lastThermalBucket = bucket
            lastThermalAt = now
            MlLog.info("thermal sample status=$status forecast10s=$headroom severe=$severe")
        }
        onSignal(SystemSignal.Thermal(headroom, severe))
    }

    private inline fun sampleSafely(stage: String, sample: () -> Unit) {
        try {
            sample()
        } catch (error: RuntimeException) {
            MlLog.error("system monitor $stage failed; sampling will retry", error)
        }
    }

    private var lastThermalStatus = -1
    private var lastThermalBucket = -1
    private var lastThermalAt = 0L

    private fun sampleMemory() {
        val am = activity ?: return
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        val resident =
            readPrivateResidentBytes()
                ?: run {
                    // Fallback for a kernel/API without smaps_rollup: this parses the whole
                    // /proc/self/smaps (2.3 MB, ~75k lines on a model-mapped :ml), so it is never
                    // the steady-state path.
                    val process = Debug.MemoryInfo()
                    Debug.getMemoryInfo(process)
                    (process.totalPrivateDirty.toLong() + process.totalPrivateClean) * 1024L
                }
        onMemory(MemoryReading(info.totalMem, info.availMem, info.threshold, lmkPenalty, resident))
    }

    /**
     * Private resident bytes from the kernel's aggregated rollup (670 B), not from per-VMA smaps.
     * `Debug.getMemoryInfo` walks every mapping: on `:ml` that is 2.3 MB and 75k lines per call,
     * which at 1 Hz cost ~12 % of a core and 2 MB/s of page-cache reads.
     */
    private fun readPrivateResidentBytes(): Long? =
        runCatching {
                val text = java.io.File("/proc/self/smaps_rollup").readText()
                parsePrivateResidentKb(text)?.let { it * 1024L }
            }
            .getOrNull()
}

/** Sums `Private_Clean` and `Private_Dirty` from an `smaps_rollup` body, or null when absent. */
internal fun parsePrivateResidentKb(smapsRollup: String): Long? {
    var clean = -1L
    var dirty = -1L
    for (line in smapsRollup.lineSequence()) {
        if (line.startsWith("Private_Clean:")) {
            clean = line.substringAfter(':').trim().substringBefore(' ').toLongOrNull() ?: return null
        } else if (line.startsWith("Private_Dirty:")) {
            dirty = line.substringAfter(':').trim().substringBefore(' ').toLongOrNull() ?: return null
        }
        if (clean >= 0 && dirty >= 0) return clean + dirty
    }
    return null
}
