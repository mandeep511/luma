package app.luma.core.telemetry.store

import app.luma.core.telemetry.StoreTier
import java.io.File
import java.time.Instant
import java.time.ZoneId

/** Retention and quota numbers from section 5 / decision U4. */
class Policy(
    val capBytes: Long = 8L * 1024 * 1024,
    /** Eviction stops once usage is below this (hysteresis, so we do not evict every persist). */
    val targetBytes: Long = 7L * 1024 * 1024,
    val minuteDays: Int = 7,
    val hourDays: Int = 90,
    val dayDays: Int = 400,
    val eventDays: Int = 30,
    val eventsCapBytes: Long = 1024L * 1024,
    val protectedBytes: Long = 512L * 1024,
    val protectedCrashArtifacts: Int = 3,
)

/**
 * Age retention then the quota manager (section 5.4). Runs after every persist on `luma-telemetry`.
 *
 * Eviction order, oldest first inside each stage: Debug ring, sampled events, minute tier, hour
 * tier, day tier. Protected events (errors, crashes, exits) and the last crash artifacts are
 * shielded up to [Policy.protectedBytes] until nothing else is left to evict.
 */
class Maintenance(
    private val root: File,
    private val zone: ZoneId,
    private val policy: Policy = Policy(),
    private val onEvict: (StoreTier) -> Unit = {},
) {
    private val dayMs = 24L * 3600 * 1000

    /** Deletes whole files that are entirely older than their tier's retention. */
    fun applyRetention(nowMs: Long) {
        for ((tier, days) in
            listOf(
                Tier.Minute to policy.minuteDays,
                Tier.Hour to policy.hourDays,
                Tier.Day to policy.dayDays,
            )) {
            val files = File(root, tier.dir).listFiles() ?: continue
            for (f in files) {
                val key = f.name.substringBefore('.')
                if (Layout.keyEndMs(tier, key, zone) < nowMs - days * dayMs) f.delete()
            }
        }
        val cutoff = nowMs - policy.eventDays * dayMs
        File(root, Layout.EVENTS_DIR).listFiles()?.forEach {
            if (it.lastModified() < cutoff) it.delete()
        }
        File(root, Layout.CRASH_DIR).listFiles()?.forEach {
            if (it.lastModified() < cutoff) it.delete()
        }
        // Events: 30 days or 1 MB, whichever comes first.
        evictWhile(StoreTier.Events, { eventBytes() > policy.eventsCapBytes }) {
            nextEventVictim(includeProtected = false)
        }
    }

    fun usage(): Map<StoreTier, Long> {
        val out = HashMap<StoreTier, Long>()
        for (t in StoreTier.entries) out[t] = 0L
        fun add(t: StoreTier, v: Long) {
            out[t] = (out[t] ?: 0L) + v
        }
        root
            .walkTopDown()
            .filter { it.isFile }
            .forEach { f ->
                val top = f.relativeTo(root).path.replace('\\', '/').substringBefore('/')
                add(
                    when (top) {
                        Tier.Minute.dir -> StoreTier.Minute
                        Tier.Hour.dir -> StoreTier.Hour
                        Tier.Day.dir -> StoreTier.Day
                        Layout.EVENTS_DIR -> StoreTier.Events
                        Layout.DEBUG_DIR -> StoreTier.Debug
                        else -> StoreTier.Other
                    },
                    f.length(),
                )
            }
        return out
    }

    fun totalBytes(): Long = usage().values.sum()

    /**
     * Evicts until under [Policy.targetBytes] if over [Policy.capBytes]. Returns eviction
     * operations.
     */
    fun enforceQuota(): Int {
        if (totalBytes() <= policy.capBytes) return 0
        var deleted = 0
        val under = { totalBytes() < policy.targetBytes }
        deleted +=
            evictWhile(StoreTier.Debug, { !under() }) {
                File(root, Layout.DEBUG_DIR).listFiles()?.minByOrNull { it.name }
            }
        deleted +=
            evictWhile(StoreTier.Events, { !under() }) { nextEventVictim(includeProtected = false) }
        deleted += evictWhile(StoreTier.Minute, { !under() }) { oldestExceptNewest(Tier.Minute) }
        if (!under()) compressCurrent(Tier.Minute)
        if (!under()) deleted += trimCurrent(Tier.Minute, StoreTier.Minute)
        deleted += evictWhile(StoreTier.Hour, { !under() }) { oldestExceptNewest(Tier.Hour) }
        if (!under()) compressCurrent(Tier.Hour)
        if (!under()) deleted += trimCurrent(Tier.Hour, StoreTier.Hour)
        deleted += evictWhile(StoreTier.Day, { !under() }) { oldestExceptNewest(Tier.Day) }
        if (!under()) compressCurrent(Tier.Day)
        if (!under()) deleted += trimCurrent(Tier.Day, StoreTier.Day)
        // Last resort: the shielded protected set.
        deleted +=
            evictWhile(StoreTier.Events, { !under() }) { nextEventVictim(includeProtected = true) }
        return deleted
    }

    /** Keep the newest period, but remove its raw encoding overhead under pressure. */
    private fun compressCurrent(tier: Tier) {
        File(root, tier.dir)
            .listFiles()
            ?.filter { it.name.endsWith(Layout.OPEN_EXT) }
            ?.maxByOrNull { it.name }
            ?.let(SegmentCompression::compress)
    }

    /** Keep source frames for the current hour/day until its higher-tier rollup is durable. */
    private fun trimCurrent(tier: Tier, storeTier: StoreTier): Int {
        val current =
            File(root, tier.dir)
                .listFiles()
                ?.filter { it.name.endsWith(Layout.CLOSED_EXT) }
                ?.maxByOrNull { it.name } ?: return 0
        val otherBytes = totalBytes() - current.length()
        val budget = maxOf(0L, policy.targetBytes - otherBytes - 1L)
        if (
            !SegmentCompression.trimOldest(current, budget) { minute ->
                when (tier) {
                    Tier.Minute -> Math.floorDiv(minute, 60L)
                    Tier.Hour ->
                        Instant.ofEpochSecond(minute * 60L).atZone(zone).toLocalDate().toEpochDay()
                    Tier.Day -> minute
                }
            }
        )
            return 0
        onEvict(storeTier)
        return 1
    }

    private fun evictWhile(tier: StoreTier, cond: () -> Boolean, next: () -> File?): Int {
        var n = 0
        while (cond()) {
            val v = next() ?: break
            if (!v.delete()) break
            onEvict(tier)
            n++
        }
        return n
    }

    private fun eventFiles(prefix: String?): List<File> =
        (File(root, Layout.EVENTS_DIR).listFiles() ?: emptyArray())
            .filter { prefix == null || it.name.startsWith(prefix) }
            .sortedBy { it.name }

    private fun eventBytes(): Long = eventFiles(null).sumOf { it.length() }

    private fun crashArtifacts(): List<File> =
        (File(root, Layout.CRASH_DIR).listFiles() ?: emptyArray()).sortedBy { it.lastModified() }

    /**
     * Next event-stage victim: sampled files first; then protected files and crash artifacts beyond
     * the shielded budget (oldest first), and with [includeProtected] anything left.
     */
    private fun nextEventVictim(includeProtected: Boolean): File? {
        eventFiles("s-").firstOrNull()?.let {
            return it
        }
        val prot = eventFiles("p-")
        val artifacts = crashArtifacts()
        val extraArtifacts = artifacts.dropLast(policy.protectedCrashArtifacts)
        extraArtifacts.firstOrNull()?.let {
            return it
        }
        var shield = prot.sumOf { it.length() }
        if (shield > policy.protectedBytes) return prot.first()
        if (includeProtected) return prot.firstOrNull() ?: artifacts.firstOrNull()
        return null
    }

    private fun oldestExceptNewest(tier: Tier): File? {
        val files =
            (File(root, tier.dir).listFiles() ?: return null).filter { !it.name.endsWith(".tmp") }
        if (files.isEmpty()) return null
        val newest = files.maxOf { it.name.substringBefore('.') }
        return files.filter { it.name.substringBefore('.') != newest }.minByOrNull { it.name }
    }
}
