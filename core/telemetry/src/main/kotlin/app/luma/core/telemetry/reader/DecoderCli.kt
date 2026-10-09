package app.luma.core.telemetry.reader

import app.luma.core.telemetry.codec.DefKind
import app.luma.core.telemetry.store.Tier
import java.io.File
import java.time.Instant
import kotlin.system.exitProcess

/**
 * Desktop decoder: `java -cp core-telemetry.jar app.luma.core.telemetry.reader.DecoderCli
 * <dir|.lumatel>`. Prints a per-tier summary, the busiest counters, histogram percentiles and event
 * counts.
 */
object DecoderCli {
    @JvmStatic
    fun main(args: Array<String>) {
        if (args.isEmpty()) {
            System.err.println("usage: DecoderCli <telemetry dir | bundle.lumatel> [series-key]")
            exitProcess(2)
        }
        val reader = TelemetryReader.open(File(args[0]))
        if (args.size > 1) {
            printSeries(reader, args[1])
            return
        }
        println("series in dictionary: ${reader.keys().size}")
        for (t in Tier.entries) {
            val r = reader.range(t)
            val span =
                if (r == null) "empty"
                else
                    "${Instant.ofEpochSecond(r.first * 60)} .. ${Instant.ofEpochSecond(r.last * 60)}"
            println("tier ${t.dir}: ${reader.blockCount(t)} blocks, $span")
        }
        val tier = Tier.entries.firstOrNull { reader.blockCount(it) > 0 } ?: return
        println("-- counters (tier ${tier.dir}, top 15 by total)")
        reader
            .keys()
            .filter { reader.definition(it)?.kind == DefKind.Counter }
            .map { it to reader.counterTotal(it, tier) }
            .filter { it.second > 0 }
            .sortedByDescending { it.second }
            .take(15)
            .forEach { println("%-48s %d".format(it.first, it.second)) }
        println("-- histograms (count, mean, p50, p95, p99)")
        reader
            .keys()
            .filter { reader.definition(it)?.kind == DefKind.Histogram }
            .forEach { k ->
                val h = reader.histogram(k, tier) ?: return@forEach
                if (h.count > 0) {
                    println(
                        "%-48s n=%d mean=%.1f p50=%.1f p95=%.1f p99=%.1f"
                            .format(
                                k,
                                h.count,
                                h.mean,
                                h.percentile(0.5),
                                h.percentile(0.95),
                                h.percentile(0.99),
                            )
                    )
                }
            }
        val ev = reader.events()
        println("-- events: ${ev.size} (${ev.count { it.isProtected }} protected)")
    }

    private fun printSeries(reader: TelemetryReader, key: String) {
        val def = reader.definition(key)
        if (def == null) {
            System.err.println("unknown series: $key")
            return
        }
        for (t in Tier.entries) {
            when (def.kind) {
                DefKind.Counter ->
                    reader.counterPoints(key, t).forEach {
                        println(
                            "${t.dir} ${Instant.ofEpochSecond(it.windowStartMin * 60)} ${it.value}"
                        )
                    }
                DefKind.Gauge ->
                    reader.gaugePoints(key, t).forEach {
                        println(
                            "${t.dir} ${Instant.ofEpochSecond(it.windowStartMin * 60)} last=${it.last} max=${it.max}"
                        )
                    }
                DefKind.Histogram ->
                    reader.histogram(key, t)?.let {
                        println(
                            "${t.dir} n=${it.count} p50=${it.percentile(0.5)} p95=${it.percentile(0.95)}"
                        )
                    }
                DefKind.Event -> Unit
            }
        }
    }
}
