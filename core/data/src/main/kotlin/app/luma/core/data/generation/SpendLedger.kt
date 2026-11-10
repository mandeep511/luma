package app.luma.core.data.generation

import app.luma.core.model.ProviderId
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId

/** Outcome of a spend check (generation-providers.md section 4.4, DG8). */
enum class SpendDecision {
    Ok,
    /** Above the ask threshold, or the estimate is unknown while a limit is set: confirm first. */
    Ask,
    /**
     * A monthly cap (global or per provider) would be passed: confirm interactively, pause
     * unattended.
     */
    CapReached,
}

/** Pure spend rules, unit-tested. All amounts in micro-USD. */
object SpendRules {
    fun decide(
        estimateMaxMicros: Long?,
        askAboveMicros: Long?,
        monthlyCapMicros: Long?,
        spentThisMonthMicros: Long,
        providerCapMicros: Long?,
        providerSpentMicros: Long,
        /** Keyless localhost/LAN servers and on-device runs cost nothing. */
        free: Boolean,
    ): SpendDecision {
        if (free) return SpendDecision.Ok
        val estimate = estimateMaxMicros
        if (monthlyCapMicros != null) {
            if (spentThisMonthMicros >= monthlyCapMicros) return SpendDecision.CapReached
            if (estimate != null && spentThisMonthMicros + estimate > monthlyCapMicros) {
                return SpendDecision.CapReached
            }
        }
        if (providerCapMicros != null) {
            if (providerSpentMicros >= providerCapMicros) return SpendDecision.CapReached
            if (estimate != null && providerSpentMicros + estimate > providerCapMicros) {
                return SpendDecision.CapReached
            }
        }
        if (estimate == null) {
            // Unknown price: ask only when the user set a limit or threshold to protect.
            return if (askAboveMicros != null || monthlyCapMicros != null) SpendDecision.Ask
            else SpendDecision.Ok
        }
        if (askAboveMicros != null && estimate > askAboveMicros) return SpendDecision.Ask
        return SpendDecision.Ok
    }

    /** `2026-10`: the ledger bucket for [nowMillis] in the device zone. */
    fun monthKey(nowMillis: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        YearMonth.from(Instant.ofEpochMilli(nowMillis).atZone(zone)).toString()
}

/**
 * Local monthly spend counters per provider: actual `usage.cost` when the provider reports it, else
 * the estimate (shown as "about"). Kept in [GenerationStateStore]; never leaves the device.
 */
@SingleIn(AppScope::class)
@Inject
class SpendLedger(private val store: GenerationStateStore) {
    suspend fun spentThisMonth(
        nowMillis: Long = System.currentTimeMillis()
    ): Map<ProviderId, Long> = store.snapshot().spend[SpendRules.monthKey(nowMillis)].orEmpty()

    suspend fun record(
        provider: ProviderId,
        micros: Long,
        nowMillis: Long = System.currentTimeMillis(),
    ) {
        if (micros <= 0) return
        val month = SpendRules.monthKey(nowMillis)
        store.update { s ->
            val bucket = s.spend[month].orEmpty()
            val next = bucket + (provider to (bucket[provider] ?: 0L) + micros)
            // Keep the current and the previous eleven months only.
            val months = (s.spend + (month to next)).toSortedMap().entries.toList().takeLast(12)
            s.copy(spend = months.associate { it.key to it.value })
        }
    }

    suspend fun decide(
        provider: ProviderId,
        providerCapMicros: Long?,
        estimateMaxMicros: Long?,
        policy: GenerationPolicy,
        free: Boolean,
    ): SpendDecision {
        val spent = spentThisMonth()
        return SpendRules.decide(
            estimateMaxMicros = estimateMaxMicros,
            askAboveMicros = policy.askAboveMicrosUsd,
            monthlyCapMicros = policy.monthlyCapMicrosUsd,
            spentThisMonthMicros = spent.values.sum(),
            providerCapMicros = providerCapMicros,
            providerSpentMicros = spent[provider] ?: 0L,
            free = free,
        )
    }
}
