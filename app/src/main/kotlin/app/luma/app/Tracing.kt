package app.luma.app

import android.annotation.SuppressLint
import androidx.tracing.Trace
import app.luma.core.common.Tracer

/**
 * Perfetto/System Trace backend for `app.luma.core.common.traceSection`. Near-zero cost when no
 * trace is being recorded, so it stays enabled in release. Labels are static: never put media paths
 * or user data in a label.
 */
internal object AndroidTracer : Tracer {
    override val isEnabled: Boolean
        get() = Trace.isEnabled()

    // Paired by traceSection's finally block (core/common), which lint cannot see across calls.
    @SuppressLint("UnclosedTrace") override fun begin(label: String) = Trace.beginSection(label)

    override fun end() = Trace.endSection()
}
