package app.luma.feature.diagnostics.data

import app.luma.feature.diagnostics.model.Status
import java.util.Locale

/**
 * Number formatting shared by every slot. Output is rounded to the displayed precision, so a value
 * that did not visibly change compares equal and its slot does no work (diagnostics.md section 7
 * rule 8). Locale is fixed to ROOT so tabular columns never change width with the device locale's
 * digits; the app's own number formatting is not needed for an engineering screen.
 */
object Fmt {
    private val L = Locale.ROOT

    /** Microseconds as ms with one decimal under 10 ms, none above. */
    fun ms(us: Double): String =
        when {
            us.isNaN() -> "–"
            us < 100.0 -> "0.0 ms"
            us < 10_000.0 -> String.format(L, "%.1f ms", us / 1000.0)
            us < 1_000_000.0 -> String.format(L, "%d ms", Math.round(us / 1000.0))
            else -> String.format(L, "%.1f s", us / 1_000_000.0)
        }

    /** Microseconds to ms as a bare number (table cells where the unit is in the header). */
    fun msBare(us: Double): String = if (us.isNaN()) "–" else String.format(L, "%.1f", us / 1000.0)

    fun pct(ratio: Double, decimals: Int = 1): String =
        if (ratio.isNaN()) "–" else String.format(L, "%.${decimals}f%%", ratio * 100.0)

    fun count(n: Long): String =
        when {
            n < 10_000L -> n.toString()
            n < 1_000_000L -> String.format(L, "%.1fk", n / 1000.0)
            else -> String.format(L, "%.1fM", n / 1_000_000.0)
        }

    fun kib(kib: Long): String =
        when {
            kib < 1024L -> "$kib KiB"
            kib < 1024L * 1024 -> String.format(L, "%.0f MiB", kib / 1024.0)
            else -> String.format(L, "%.1f GiB", kib / (1024.0 * 1024.0))
        }

    fun bytes(b: Long): String =
        when {
            b < 0L -> "unknown"
            b < 1024L -> "$b B"
            b < 1024L * 1024 -> String.format(L, "%.1f KiB", b / 1024.0)
            b < 1024L * 1024 * 1024 -> String.format(L, "%.1f MiB", b / (1024.0 * 1024.0))
            else -> String.format(L, "%.2f GiB", b / (1024.0 * 1024.0 * 1024.0))
        }

    fun mib(bytes: Long): String = String.format(L, "%.0f MiB", bytes / (1024.0 * 1024.0))

    /** `m:ss` for countdowns. */
    fun clock(ms: Long): String {
        val s = (ms / 1000L).coerceAtLeast(0L)
        return String.format(L, "%d:%02d", s / 60, s % 60)
    }

    fun ago(nowMs: Long, thenMs: Long): String {
        val d = (nowMs - thenMs).coerceAtLeast(0L) / 1000L
        return when {
            d < 60 -> "just now"
            d < 3600 -> "${d / 60} min ago"
            d < 86_400 -> "${d / 3600} h ago"
            else -> "${d / 86_400} d ago"
        }
    }

    fun fixed(v: Double, decimals: Int = 2): String =
        if (v.isNaN()) "–" else String.format(L, "%.${decimals}f", v)

    /** Range 0 to 1, rounded to a coarse step so a sparkline does not redraw on noise. */
    fun coarse(v: Float, steps: Int = 64): Float = Math.round(v * steps) / steps.toFloat()
}

/**
 * Thresholds from the spec (diagnostics.md section 4). Targets are goals until validated on device.
 */
object Targets {
    /** Missed frames: under 0.7 % ok, 0.7 to 1 % near, 1 % and over: over. */
    fun missedStatus(ratio: Double): Status =
        when {
            ratio.isNaN() -> Status.None
            ratio < 0.007 -> Status.Ok
            ratio < 0.01 -> Status.Near
            else -> Status.Over
        }

    const val MISSED_TARGET = 0.01
    const val MISSED_METER_MAX = 0.02

    const val COLD_START_US = 1_000_000.0
    const val WARM_START_US = 400_000.0
    const val PSS_CEILING_KIB = 250L * 1024
    const val WASTE_BUDGET = 0.20
    const val STILL_QUANTUM_US = 30_000.0

    /** `ml.thermal_headroom` is stored x1000. */
    const val DUTY_STARTS = 500f
    const val BULK_OFF = 850f

    fun startStatus(p95Us: Double, targetUs: Double): Status =
        when {
            p95Us.isNaN() -> Status.None
            p95Us <= targetUs * 0.8 -> Status.Ok
            p95Us <= targetUs -> Status.Near
            else -> Status.Over
        }

    fun pssStatus(kib: Long): Status =
        when {
            kib <= 0L -> Status.None
            kib <= PSS_CEILING_KIB * 0.8 -> Status.Ok
            kib <= PSS_CEILING_KIB -> Status.Near
            else -> Status.Over
        }
}
