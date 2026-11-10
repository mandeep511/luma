package app.luma.core.telemetry_android

import android.content.Context
import android.os.Build
import android.os.ProfilingManager
import app.luma.core.telemetry.CaptureState
import java.io.File
import java.util.concurrent.Executors

/**
 * Explicit "Capture trace" from Diagnostics, Storage (telemetry.md section 7, decision U5).
 * `ProfilingManager.requestProfiling` needs API 35 *(verify the exact signature against the
 * platform docs)*. Results are moved into `noBackupFilesDir/captures/` outside the 8 MiB telemetry
 * cap: at most 2 files, 32 MB in total, deleted after 3 days. Never automatic.
 */
@android.annotation.SuppressLint("NewApi") // every use sits behind the SDK_INT >= 35 guard
class TraceCapture(private val context: Context) {
    @Volatile
    var state: CaptureState =
        if (Build.VERSION.SDK_INT >= 35) CaptureState.Idle else CaptureState.Unsupported
        private set

    private val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "luma-capture") }
    private val dir: File
        get() = File(context.noBackupFilesDir, "captures")

    fun count(): Int = prune().size

    fun bytes(): Long = prune().sumOf { it.length() }

    fun request() {
        if (Build.VERSION.SDK_INT < 35) return
        if (state == CaptureState.Busy) return
        if (prune().size >= MAX_FILES) {
            state = CaptureState.LimitReached
            return
        }
        state = CaptureState.Busy
        try {
            val pm = context.getSystemService(ProfilingManager::class.java)
            if (pm == null) {
                state = CaptureState.Unsupported
                return
            }
            pm.requestProfiling(
                ProfilingManager.PROFILING_TYPE_SYSTEM_TRACE,
                null,
                "luma-diagnostics",
                null,
                executor,
            ) { result ->
                state =
                    if (result.errorCode == 0 && result.resultFilePath != null) {
                        adopt(File(result.resultFilePath!!))
                        CaptureState.Done
                    } else CaptureState.Failed
            }
        } catch (_: Throwable) {
            state = CaptureState.Failed
        }
    }

    private fun adopt(src: File) {
        try {
            dir.mkdirs()
            val target = File(dir, "trace-${System.currentTimeMillis()}.perfetto-trace")
            src.copyTo(target, overwrite = true)
            src.delete()
            prune()
        } catch (_: java.io.IOException) {}
    }

    /** Deletes captures older than 3 days or beyond the cap; returns what remains. */
    private fun prune(): List<File> {
        val files = dir.listFiles()?.sortedBy { it.lastModified() } ?: return emptyList()
        val cutoff = System.currentTimeMillis() - MAX_AGE_MS
        var total = 0L
        val keep = ArrayList<File>()
        for (f in files.reversed()) {
            if (
                f.lastModified() < cutoff ||
                    keep.size >= MAX_FILES ||
                    total + f.length() > MAX_BYTES
            ) {
                f.delete()
            } else {
                keep.add(f)
                total += f.length()
            }
        }
        if (state == CaptureState.LimitReached && keep.size < MAX_FILES) state = CaptureState.Idle
        return keep
    }

    private companion object {
        const val MAX_FILES = 2
        const val MAX_BYTES = 32L * 1024 * 1024
        const val MAX_AGE_MS = 3L * 24 * 3600 * 1000
    }
}
