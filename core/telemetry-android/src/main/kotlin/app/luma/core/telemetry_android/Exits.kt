package app.luma.core.telemetry_android

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import app.luma.core.telemetry.catalog.ExitReason
import app.luma.core.telemetry.catalog.ExitTelemetry
import app.luma.core.telemetry.catalog.ProcessKind
import app.luma.core.telemetry.store.CrashArtifact
import app.luma.core.telemetry.store.Layout
import app.luma.core.telemetry.store.Scrubber
import java.io.File
import java.io.InputStream
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.CopyOnWriteArrayList

/** One process death, as published to subscribers (ML residency's LMK penalty, flight recorder). */
class ExitRecord(
    val reason: ExitReason,
    val process: ProcessKind,
    val tsMs: Long,
    val pssKib: Long,
    val rssKib: Long,
    /** `ApplicationExitInfo.importance` at death. */
    val importance: Int,
)

/**
 * Subscribers read exits from the single reader, so an exit is never processed twice (section 7).
 */
fun interface ExitListener {
    fun onExits(exits: List<ExitRecord>)
}

/**
 * Reads `ApplicationExitInfo` once per start, on `luma-telemetry`, with a high-water timestamp so
 * each exit is counted once. Needs API 30. ANR traces and native crash descriptions are scrubbed
 * (paths and content URIs redacted, at most 32 frames, at most 64 KB) before they touch disk.
 *
 * The Java-crash stack comes from [CrashRecorder.recover] (the dirty mmap), which is more precise
 * than anything `ApplicationExitInfo` carries, so this reader writes no artifact for plain crashes
 * when the mmap record exists.
 */
@android.annotation.SuppressLint("NewApi") // guarded by SDK_INT >= 30 in ingest()
class ExitInfoReader(private val context: Context, private val root: File) {
    private val listeners = CopyOnWriteArrayList<ExitListener>()

    fun addListener(l: ExitListener) = listeners.add(l)

    /**
     * Returns the new exits (already counted and published). [crashRecovered] says a Java crash
     * artifact was already written from the mmap, so the matching exit gets no second artifact.
     */
    fun ingest(crashRecovered: Boolean): List<ExitRecord> {
        if (Build.VERSION.SDK_INT < 30) return emptyList()
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val last = prefs.getLong(KEY_HIGH_WATER, 0L)
        val am = context.getSystemService(ActivityManager::class.java) ?: return emptyList()
        val infos =
            try {
                am.getHistoricalProcessExitReasons(null, 0, 32).filter { it.timestamp > last }
            } catch (_: Throwable) {
                emptyList()
            }
        if (infos.isEmpty()) return emptyList()

        val out = ArrayList<ExitRecord>(infos.size)
        var crashArtifactSkipped = crashRecovered
        for (i in infos.sortedBy { it.timestamp }) {
            val kind = kindOf(i.reason)
            val proc = if (i.processName.endsWith(":ml")) ProcessKind.Ml else ProcessKind.Ui
            ExitTelemetry.reason.inc(kind, proc)
            ExitTelemetry.pssAtDeathKib.record(kind, i.pss)
            val rec = ExitRecord(kind, proc, i.timestamp, i.pss, i.rss, i.importance)
            out.add(rec)
            when (kind) {
                ExitReason.Anr -> {
                    ExitTelemetry.anr.emit(proc.ordinal.toLong(), i.timestamp, i.pss)
                    writeArtifact("anr", proc, i, anrText(i))
                }
                ExitReason.NativeCrash -> {
                    ExitTelemetry.nativeCrash.emit(proc.ordinal.toLong(), i.timestamp, i.pss)
                    writeArtifact(
                        "native_crash",
                        proc,
                        i,
                        "description=${i.description.orEmpty()}\n",
                    )
                }
                ExitReason.Crash -> {
                    if (crashArtifactSkipped && proc == ProcessKind.Ui) {
                        crashArtifactSkipped = false // the mmap already produced this one
                    } else {
                        ExitTelemetry.crash.emit(proc.ordinal.toLong(), i.timestamp, i.pss)
                        writeArtifact("crash", proc, i, "description=${i.description.orEmpty()}\n")
                    }
                }
                else -> Unit
            }
        }
        prefs.edit().putLong(KEY_HIGH_WATER, infos.maxOf { it.timestamp }).apply()
        for (l in listeners) l.onExits(out)
        return out
    }

    private fun anrText(i: ApplicationExitInfo): String {
        var stream: InputStream? = null
        try {
            stream = i.traceInputStream
        } catch (_: Throwable) {}
        if (stream == null) return "description=${i.description.orEmpty()}\n"
        return stream.use { mainThreadSection(it.readNBytesCapped(256 * 1024)) }
    }

    /**
     * Keeps the `"main"` thread block (at most 32 frames); everything else in the trace is dropped.
     */
    private fun mainThreadSection(trace: String): String {
        val lines = trace.lines()
        val start = lines.indexOfFirst { it.startsWith("\"main\"") }
        if (start < 0) return "description=no main thread section\n"
        val sb = StringBuilder()
        sb.append(lines[start]).append('\n')
        var frames = 0
        for (j in start + 1 until lines.size) {
            val l = lines[j]
            if (l.isBlank()) break
            if (l.trimStart().startsWith("at ") || l.trimStart().startsWith("native:")) {
                if (++frames > Scrubber.MAX_FRAMES) break
                sb.append(l.trim()).append('\n')
            }
        }
        return sb.toString()
    }

    private fun writeArtifact(
        kind: String,
        proc: ProcessKind,
        i: ApplicationExitInfo,
        body: String,
    ) {
        CrashArtifacts.write(root, kind, proc.name.lowercase(), "main", i.timestamp, body)
    }

    private fun kindOf(reason: Int): ExitReason =
        when (reason) {
            ApplicationExitInfo.REASON_LOW_MEMORY -> ExitReason.Lmk
            ApplicationExitInfo.REASON_ANR -> ExitReason.Anr
            ApplicationExitInfo.REASON_CRASH -> ExitReason.Crash
            ApplicationExitInfo.REASON_CRASH_NATIVE -> ExitReason.NativeCrash
            ApplicationExitInfo.REASON_FREEZER -> ExitReason.Freezer
            ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> ExitReason.Resource
            ApplicationExitInfo.REASON_USER_REQUESTED,
            ApplicationExitInfo.REASON_USER_STOPPED -> ExitReason.UserRequested
            ApplicationExitInfo.REASON_SIGNALED -> ExitReason.Signalled
            ApplicationExitInfo.REASON_DEPENDENCY_DIED -> ExitReason.DependencyDied
            else -> ExitReason.Other
        }

    private fun InputStream.readNBytesCapped(max: Int): String {
        val buf = ByteArray(max)
        var n = 0
        while (n < max) {
            val r = read(buf, n, max - n)
            if (r < 0) break
            n += r
        }
        return String(buf, 0, n, Charsets.UTF_8)
    }

    companion object {
        const val PREFS = "luma_telemetry"
        const val KEY_HIGH_WATER = "exit_high_water"
    }
}

/** Writes scrubbed artifacts under `crash/` and keeps the newest [CrashArtifact.KEEP]. */
object CrashArtifacts {
    fun write(root: File, kind: String, process: String, thread: String, tsMs: Long, body: String) {
        try {
            val dir = File(root, Layout.CRASH_DIR).also { it.mkdirs() }
            val name = "%013d-%s-%s.txt".format(tsMs, process, kind)
            File(dir, name).writeText(CrashArtifact.format(kind, process, thread, tsMs, body))
            dir.listFiles()
                ?.sortedByDescending { it.name }
                ?.drop(CrashArtifact.KEEP)
                ?.forEach { it.delete() }
        } catch (_: java.io.IOException) {
            // Best effort: the counters and the protected event already carry the fact.
        }
    }
}

/**
 * The crash path (telemetry.md section 4). An `UncaughtExceptionHandler` writes the crash record
 * into a pre-mapped 64 KB `crash.mmap`: dirty mmap pages survive process death, so there is no file
 * open, no flush and no syscall on the crash path beyond the stores themselves. The record is the
 * class-name chain plus frames (class, method, file, line) and **never the message**, because
 * exception messages routinely contain file paths. It chains to the previous handler afterwards.
 *
 * On the next start [recover] converts the record to a scrubbed `crash/` artifact and a protected
 * `exit.crash` event, then clears the mapping.
 */
class CrashRecorder(private val root: File, private val process: ProcessKind) :
    Thread.UncaughtExceptionHandler {
    private val file = File(root, "crash.mmap")
    private val buf: MappedByteBuffer
    private var previous: Thread.UncaughtExceptionHandler? = null

    init {
        root.mkdirs()
        buf =
            java.io.RandomAccessFile(file, "rw").use { raf ->
                if (raf.length() < SIZE) raf.setLength(SIZE.toLong())
                raf.channel.map(FileChannel.MapMode.READ_WRITE, 0, SIZE.toLong())
            }
    }

    fun install() {
        previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler(this)
    }

    override fun uncaughtException(t: Thread, e: Throwable) {
        try {
            write(t, e)
        } catch (_: Throwable) {
            // Never let the recorder mask the real crash.
        }
        previous?.uncaughtException(t, e)
    }

    private fun write(t: Thread, e: Throwable) {
        val b = buf
        b.putInt(OFF_MAGIC, 0) // invalidate while writing
        b.putLong(OFF_TS, System.currentTimeMillis())
        b.put(OFF_PROC, process.ordinal.toByte())
        var p = OFF_TEXT
        p = put(b, p, "thread=")
        p = put(b, p, t.name)
        p = put(b, p, "\nchain=")
        var c: Throwable? = e
        var depth = 0
        while (c != null && depth < 8) {
            if (depth > 0) p = put(b, p, " < ")
            p = put(b, p, c.javaClass.name)
            c = c.cause
            depth++
        }
        p = put(b, p, "\n")
        val st = e.stackTrace
        for (i in 0 until minOf(Scrubber.MAX_FRAMES, st.size)) {
            val f = st[i]
            p = put(b, p, "at ")
            p = put(b, p, f.className)
            p = put(b, p, ".")
            p = put(b, p, f.methodName)
            p = put(b, p, "(")
            p = put(b, p, f.fileName ?: "Unknown")
            p = put(b, p, ":")
            p = putInt(b, p, f.lineNumber)
            p = put(b, p, ")\n")
        }
        b.putInt(OFF_LEN, p - OFF_TEXT)
        b.putInt(OFF_MAGIC, MAGIC) // publish last
    }

    /** ASCII only, stops at the buffer end, allocation-free. */
    private fun put(b: MappedByteBuffer, from: Int, s: String): Int {
        var p = from
        for (i in 0 until s.length) {
            if (p >= SIZE) return p
            val ch = s[i].code
            b.put(p++, if (ch in 32..126 || ch == 10) ch.toByte() else '?'.code.toByte())
        }
        return p
    }

    private fun putInt(b: MappedByteBuffer, from: Int, v: Int): Int {
        var value = v
        var p = from
        if (value < 0) {
            if (p < SIZE) b.put(p++, '-'.code.toByte())
            value = -value
        }
        var div = 1
        while (value / div >= 10) div *= 10
        while (div > 0 && p < SIZE) {
            b.put(p++, ('0'.code + (value / div) % 10).toByte())
            div /= 10
        }
        return p
    }

    /** Next start: turns the record into an artifact and an event. True when one was found. */
    fun recover(): Boolean {
        if (buf.getInt(OFF_MAGIC) != MAGIC) return false
        val len = buf.getInt(OFF_LEN).coerceIn(0, SIZE - OFF_TEXT)
        val ts = buf.getLong(OFF_TS)
        val proc = ProcessKind.entries.getOrElse(buf.get(OFF_PROC).toInt()) { ProcessKind.Ui }
        val bytes = ByteArray(len)
        for (i in 0 until len) bytes[i] = buf.get(OFF_TEXT + i)
        buf.putInt(OFF_MAGIC, 0)
        val text = String(bytes, Charsets.US_ASCII)
        val thread = text.lineSequence().firstOrNull()?.removePrefix("thread=") ?: "?"
        val body = text.lines().drop(1).joinToString("\n")
        CrashArtifacts.write(root, "crash", proc.name.lowercase(), thread, ts, body)
        ExitTelemetry.crash.emit(proc.ordinal.toLong(), ts, 0L)
        return true
    }

    private companion object {
        const val SIZE = 64 * 1024
        const val MAGIC = 0x4C554D43 // "LUMC"
        const val OFF_MAGIC = 0
        const val OFF_LEN = 4
        const val OFF_TS = 8
        const val OFF_PROC = 16
        const val OFF_TEXT = 24
    }
}
