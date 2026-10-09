package app.luma.app

import androidx.tracing.Trace

/**
 * Named section in Perfetto/System Trace and Macrobenchmark traces. Near-zero cost when no trace is
 * being recorded, so it stays enabled in release. Labels are static: never put media paths or user
 * data in a label.
 */
internal inline fun <T> traceSection(label: String, block: () -> T): T {
    Trace.beginSection(label)
    try {
        return block()
    } finally {
        Trace.endSection()
    }
}
