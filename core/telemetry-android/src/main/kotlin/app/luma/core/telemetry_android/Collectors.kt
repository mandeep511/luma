package app.luma.core.telemetry_android

import android.content.ComponentCallbacks2
import android.os.Build
import android.os.Debug
import android.os.StrictMode
import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
import app.luma.core.telemetry.Level
import app.luma.core.telemetry.Telemetry
import app.luma.core.telemetry.catalog.ProcTelemetry
import app.luma.core.telemetry.catalog.StrictKind
import app.luma.core.telemetry.catalog.TrimKind
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.Executor

/**
 * Memory gauges (telemetry.md section 7). They are pull gauges: the flusher reads them on
 * `luma-telemetry` once per window (60 s), so there is no sampler thread and no timer.
 * `/proc/self/statm` costs about 20 microseconds; `Debug.getPss` is cached for five minutes and is
 * never called from the main thread (the flusher thread is the only caller).
 */
class MemorySampler(private val freeBytes: () -> Long) {
    private val pageKib: Long =
        try {
            Os.sysconf(OsConstants._SC_PAGESIZE) / 1024L
        } catch (_: Throwable) {
            4L
        }
    private val statm = ByteArray(96)
    private var pssKib = 0L
    private var pssAt = Long.MIN_VALUE

    fun bind() {
        ProcTelemetry.rssKib.bind { residentKib() }
        ProcTelemetry.javaKib.bind {
            val rt = Runtime.getRuntime()
            (rt.totalMemory() - rt.freeMemory()) / 1024L
        }
        ProcTelemetry.nativeKib.bind { Debug.getNativeHeapAllocatedSize() / 1024L }
        ProcTelemetry.pssKib.bind { cachedPssKib() }
        ProcTelemetry.storageFreeBucket.bind { bucket(freeBytes()) }
    }

    /** Second field of `/proc/self/statm` is the resident set in pages. */
    private fun residentKib(): Long =
        try {
            RandomAccessFile("/proc/self/statm", "r").use { f ->
                val n = f.read(statm)
                var i = 0
                var field = 0
                var value = 0L
                var inNumber = false
                var result = 0L
                while (i < n) {
                    val c = statm[i].toInt()
                    if (c in 48..57) {
                        value = value * 10 + (c - 48)
                        inNumber = true
                    } else if (inNumber) {
                        if (field == 1) {
                            result = value
                            break
                        }
                        field++
                        value = 0
                        inNumber = false
                    }
                    i++
                }
                result * pageKib
            }
        } catch (_: Throwable) {
            0L
        }

    private fun cachedPssKib(): Long {
        val now = SystemClock.elapsedRealtime()
        if (pssAt == Long.MIN_VALUE || now - pssAt >= PSS_EVERY_MS) {
            pssKib = Debug.getPss()
            pssAt = now
        }
        return pssKib
    }

    private companion object {
        const val PSS_EVERY_MS = 5L * 60_000L

        /**
         * 0: under 200 MB (telemetry pauses), 1: under 1 GB, 2: under 4 GB, 3: under 16 GB, 4:
         * more.
         */
        fun bucket(bytes: Long): Long =
            when {
                bytes < 200L * 1024 * 1024 -> 0L
                bytes < 1024L * 1024 * 1024 -> 1L
                bytes < 4L * 1024 * 1024 * 1024 -> 2L
                bytes < 16L * 1024 * 1024 * 1024 -> 3L
                else -> 4L
            }
    }
}

/**
 * Counts main-thread disk and network violations in release at Full (decision U7). Counts only: no
 * log, no death, no stack. The number should be about zero and catches regressions in the field.
 * The policy is per thread, so call [install] on the main thread in `Application.onCreate`. Debug
 * builds keep the app's own StrictMode setup (`DebugHooks`); this skips them.
 */
@android.annotation.SuppressLint("NewApi") // every use sits behind the SDK_INT >= 28 guard
object StrictModeCounter {
    fun install(debuggable: Boolean) {
        if (debuggable || Build.VERSION.SDK_INT < 28) return
        if (Telemetry.level < Level.FULL) return
        val direct = Executor { it.run() } // the listener only bumps a counter
        val policy =
            StrictMode.ThreadPolicy.Builder()
                .detectDiskReads()
                .detectDiskWrites()
                .detectNetwork()
                .detectCustomSlowCalls()
                .penaltyListener(direct) { v -> ProcTelemetry.strictmode.inc(kindOf(v)) }
                .build()
        StrictMode.setThreadPolicy(policy)
    }

    private fun kindOf(v: android.os.strictmode.Violation): StrictKind =
        when (v) {
            is android.os.strictmode.DiskReadViolation -> StrictKind.DiskRead
            is android.os.strictmode.DiskWriteViolation -> StrictKind.DiskWrite
            is android.os.strictmode.NetworkViolation -> StrictKind.Network
            is android.os.strictmode.CustomViolation -> StrictKind.SlowCall
            is android.os.strictmode.UnbufferedIoViolation -> StrictKind.UnbufferedIo
            else -> StrictKind.Other
        }
}

/** Maps `ComponentCallbacks2` trim levels to the `proc.trim` dimension. */
internal fun trimKindOf(level: Int): TrimKind? =
    when (level) {
        ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> TrimKind.UiHidden
        ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE -> TrimKind.RunningModerate
        ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> TrimKind.RunningLow
        ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL -> TrimKind.RunningCritical
        ComponentCallbacks2.TRIM_MEMORY_BACKGROUND -> TrimKind.Background
        ComponentCallbacks2.TRIM_MEMORY_MODERATE -> TrimKind.Moderate
        ComponentCallbacks2.TRIM_MEMORY_COMPLETE -> TrimKind.Complete
        else -> null
    }

/** Free space helper kept here so the host and the sampler share one definition. */
internal fun File.freeBytes(): Long =
    try {
        usableSpace
    } catch (_: Throwable) {
        Long.MAX_VALUE
    }
