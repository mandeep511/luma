package app.luma.feature.diagnostics.data

import app.luma.core.telemetry.CaptureState
import app.luma.core.telemetry.DiagnosticsHost
import app.luma.core.telemetry.Level
import app.luma.core.telemetry.StoreTier
import app.luma.core.telemetry.store.CrashArtifact
import app.luma.feature.diagnostics.model.CaptureUi
import app.luma.feature.diagnostics.model.CrashDetail
import app.luma.feature.diagnostics.model.CrashRowData
import app.luma.feature.diagnostics.model.CrashesView
import app.luma.feature.diagnostics.model.ExitRow
import app.luma.feature.diagnostics.model.ExitsView
import app.luma.feature.diagnostics.model.Gate
import app.luma.feature.diagnostics.model.Series
import app.luma.feature.diagnostics.model.StorageView
import app.luma.feature.diagnostics.model.TableData
import app.luma.feature.diagnostics.model.TableSlot
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

/** Errors tab (diagnostics.md section 4.5). Always reads history: exits are ingested at start. */
object ErrorsBuilder {
    private val Unexpected = setOf("Crash", "NativeCrash", "Anr", "Lmk", "Resource")

    private val Labels =
        mapOf(
            "Crash" to "Crash",
            "NativeCrash" to "Native crash",
            "Anr" to "Not responding (ANR)",
            "Lmk" to "Killed for memory",
            "Freezer" to "Frozen in background",
            "Resource" to "Used too many resources",
            "UserRequested" to "Closed by you",
            "Signalled" to "Stopped by a signal",
            "DependencyDied" to "A dependency died",
            "Other" to "Other",
        )

    /**
     * [process] is "Ui", "Ml" or null for both; it filters on the second label of `exit.reason`.
     */
    fun exits(src: MetricSource, short: Boolean, process: String?): ExitsView {
        val reasons = src.seriesOf(M.EXIT_REASON).mapNotNull { it.getOrNull(0) }.distinct()
        val f: (String) -> LabelFilter = { r ->
            { l -> l.getOrNull(0) == r && (process == null || l.getOrNull(1) == process) }
        }
        val rows =
            reasons
                .map { r ->
                    val total = src.counter(M.EXIT_REASON, f(r))
                    ExitRow(
                        Labels[r] ?: r,
                        total.toString(),
                        Series(src.counterSeries(M.EXIT_REASON, f(r))),
                        r in Unexpected,
                    ) to total
                }
                .filter { it.second > 0L }
                .sortedWith(
                    compareByDescending<Pair<ExitRow, Long>> { it.first.unexpected }
                        .thenByDescending { it.second }
                )
                .map { it.first }
        return ExitsView(
            gate = if (rows.isEmpty()) Gate.NoData else Gate.Open,
            rows = rows.toImmutableList(),
            emptyText =
                if (short) "Nothing has stopped in the last hour"
                else "Nothing has stopped in this range",
        )
    }

    fun crashes(artifacts: List<CrashArtifact>, nowMs: Long, process: String?): CrashesView {
        val rows =
            artifacts
                .filter { process == null || it.process.equals(process, ignoreCase = true) }
                .take(8)
                .map {
                    CrashRowData(
                        id = it.name,
                        kind = kindLabel(it.kind),
                        process = if (it.process == "ml") "ML process" else "App",
                        title = it.title.ifEmpty { "No details" },
                        whenText = Fmt.ago(nowMs, it.tsMs),
                    )
                }
        return CrashesView(if (rows.isEmpty()) Gate.NoData else Gate.Open, rows.toImmutableList())
    }

    fun crashDetail(a: CrashArtifact, nowMs: Long): CrashDetail =
        CrashDetail(
            title = "${kindLabel(a.kind)}: ${a.title}",
            meta = "${if (a.process == "ml") "ML process" else "App"}, ${Fmt.ago(nowMs, a.tsMs)}",
            text = a.body,
        )

    private fun kindLabel(k: String) =
        when (k) {
            "anr" -> "Not responding"
            "native_crash" -> "Native crash"
            else -> "Crash"
        }

    /** Domain and code counts with recovery ratio and recovery p95 per domain. */
    fun errors(src: MetricSource): TableSlot {
        val raised = src.seriesOf(M.ERR_RAISED)
        class Row(val domain: String, val code: String, val n: Long)
        val rows =
            raised
                .mapNotNull { l ->
                    val n = src.counter(M.ERR_RAISED) { it == l }
                    if (n > 0L) Row(l.getOrElse(0) { "" }, l.getOrElse(1) { "" }, n) else null
                }
                .sortedByDescending { it.n }
                .take(12)
        val cells = rows.map { r ->
            val domainRaised = src.counter(M.ERR_RAISED, labelAt(0, r.domain))
            val rec = src.counter(M.ERR_RECOVERED, labelAt(0, r.domain))
            val p95 = src.histogram(M.ERR_RECOVERY_US, labelAt(0, r.domain))?.percentile(0.95)
            persistentListOf(
                    r.domain,
                    r.code,
                    r.n.toString(),
                    if (domainRaised == 0L) "–"
                    else Fmt.pct((rec.toDouble() / domainRaised).coerceAtMost(1.0), 0),
                    p95?.let { Fmt.ms(it) } ?: "–",
                )
                .toImmutableList()
        }
        return TableSlot(
            if (cells.isEmpty()) Gate.NoData else Gate.Open,
            TableData(
                headers = persistentListOf("Area", "Kind", "Raised", "Recovered", "Recovery p95"),
                rows = cells.toImmutableList(),
                emptyText = "No errors in this range",
            ),
        )
    }
}

/** Storage tab (diagnostics.md section 4.6). */
object StorageBuilder {
    fun view(host: DiagnosticsHost): StorageView {
        val usage = host.usage()
        val used = usage.values.sum()
        val cap = host.capBytes
        val free = host.freeBytes()
        val tiers =
            listOf(
                    Triple(StoreTier.Minute, "Minute", "7 days"),
                    Triple(StoreTier.Hour, "Hour", "90 days"),
                    Triple(StoreTier.Day, "Day", "400 days"),
                    Triple(StoreTier.Events, "Events", "30 days or 1 MiB"),
                    Triple(StoreTier.Debug, "Debug ring", "while in Debug"),
                    Triple(StoreTier.Other, "Dictionary and crash", "last 8 artifacts"),
                )
                .map { (t, name, keep) ->
                    persistentListOf(name, Fmt.bytes(usage[t] ?: 0L), keep).toImmutableList()
                }
        val others =
            host.otherStorage().map {
                persistentListOf(it.label, Fmt.bytes(it.bytes)).toImmutableList()
            } +
                listOf(
                    persistentListOf(
                            "Free storage",
                            if (free == Long.MAX_VALUE) "unknown" else Fmt.bytes(free),
                        )
                        .toImmutableList()
                )
        val debugMs = host.debugRemainingMs()
        return StorageView(
            usedText = Fmt.bytes(used),
            capText = "of ${Fmt.bytes(cap)}",
            ratio = Fmt.coarse(clamp01(used.toDouble() / cap)),
            tick = 7f / 8f,
            tiers = TableData(persistentListOf("Tier", "Size", "Kept"), tiers.toImmutableList()),
            others = TableData(persistentListOf("Item", "Size"), others.toImmutableList()),
            level = host.level,
            debugCountdown = if (debugMs >= 0L) "Returns to Full in ${Fmt.clock(debugMs)}" else "",
            freeText = Fmt.bytes(free),
            pausedNotice =
                if (free < 200L * 1024 * 1024)
                    "Free storage is under 200 MiB, so minute blocks are paused. Hour and day continue."
                else "",
        )
    }

    fun captureUi(s: CaptureState): CaptureUi =
        when (s) {
            CaptureState.Unsupported -> CaptureUi.Unsupported
            CaptureState.Idle -> CaptureUi.Idle
            CaptureState.Busy -> CaptureUi.Busy
            CaptureState.Done -> CaptureUi.Done
            CaptureState.Failed -> CaptureUi.Failed
            CaptureState.LimitReached -> CaptureUi.LimitReached
        }

    val LevelDescriptions =
        listOf(
            Level.OFF to "Nothing is recorded. Stored history stays readable.",
            Level.BASIC to "Counters and the core timings, exits and errors.",
            Level.FULL to "Everything: all dimensions, sampled jobs, the lane timeline.",
            Level.DEBUG to "Full plus raw per-frame records. Returns to Full after 30 minutes.",
        )
}
