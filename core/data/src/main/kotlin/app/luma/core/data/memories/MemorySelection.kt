package app.luma.core.data.memories

import app.luma.core.model.MemoriesPolicy
import app.luma.core.model.MemoryCoverMode
import app.luma.core.model.MemoryDetail
import app.luma.core.model.MemoryHideMode
import app.luma.core.model.MemoryTitleSource
import app.luma.core.model.MemoryType
import app.luma.core.model.MemoryWindowKind
import app.luma.core.model.PersonId
import java.util.concurrent.TimeUnit

/** One policy-filtered media row waiting to become a member. */
internal data class CandidateItem(
    val mediaId: Long,
    val uri: String,
    val kind: Int,
    val durationMillis: Long,
    val revision: Long,
    val orientationDegrees: Int,
    val sortTakenMillis: Long,
    val dayTaken: Int,
    val widthPx: Int,
    val heightPx: Int,
    val favorite: Boolean,
) {
    val pixels: Long
        get() = widthPx.toLong() * heightPx.toLong()
}

/** A story the generator proposes, before cooldowns, caps and one-per-day are applied. */
internal data class Candidate(
    val id: String,
    val type: MemoryType,
    val windowKind: MemoryWindowKind,
    val windowStartDay: Int,
    val windowEndDay: Int,
    val anchorYear: Int?,
    val title: String,
    val titleSource: MemoryTitleSource,
    val subtitle: String?,
    val ranking: Int,
    val approximateDate: Boolean,
    val items: List<CandidateItem>,
    val subjects: List<Long> = emptyList(),
    val coverMode: MemoryCoverMode = MemoryCoverMode.Whole,
    /** Optional computed cover (e.g. a burst best shot); user overrides still win. */
    val coverId: Long? = null,
    /** Stable event identity for caps beyond one-per-day (theme, place, trip, year). */
    val eventKey: String? = null,
    /** Structured provider detail persisted for the UI. */
    val detail: MemoryDetail? = null,
)

internal data class Selected(val candidate: Candidate, val ranking: Int)

internal data class Rejected(val candidate: Candidate, val reason: MemoryReason)

internal data class SelectionResult(
    val selected: List<Selected>,
    val rejected: List<Rejected>,
)

/**
 * Persisted/derived evidence the selector may use. All maps are small and loaded in one pass.
 *
 * Impressions are expressed as **local epoch days**, never raw timestamps: a cooldown decision is a
 * day-boundary decision, and the selector must not re-derive the device zone. Caps carry only
 * evidence from previous local days; same-day impressions never count against them.
 */
internal data class Exposure(
    val lastImpressionDayByType: Map<MemoryType, Int> = emptyMap(),
    val lastImpressionDayByStory: Map<String, Int> = emptyMap(),
    val dismissedByStory: Map<String, Long> = emptyMap(),
    val mediaCardCounts: Map<Long, Int> = emptyMap(),
    val personStoryCounts: Map<Long, Int> = emptyMap(),
    val placeStoryCounts: Map<String, Int> = emptyMap(),
    val themeStoryCounts: Map<String, Int> = emptyMap(),
)

/**
 * Our selection constants. None of these were recovered from Photos or Snapchat; the research
 * explicitly did not recover cooldown values, caps or old/recent ratios, so these are labelled as
 * ours and live in one place for tuning.
 */
internal data class SelectionPolicy(
    val maxFeed: Int = 12,
    val rollingWindowMs: Long = TimeUnit.DAYS.toMillis(7),
    val personCapPerWeek: Int = 2,
    val mediaCardCapPerWeek: Int = 2,
    val placeCapPerWeek: Int = 1,
    val themeCapPerWeek: Int = 1,
    val showLessPenalty: Int = 300,
    val minItems: Map<MemoryType, Int> =
        mapOf(
            MemoryType.OnThisDay to 1,
            MemoryType.RecentWeek to 3,
            MemoryType.RecentMonth to 3,
            MemoryType.PersonOverYears to 3,
            MemoryType.Trip to 3,
            MemoryType.Place to 6,
            MemoryType.SimilarShots to 2,
            MemoryType.AnnualRecap to 1,
            MemoryType.Themed to 4,
        ),
    val impressionCooldownMs: Map<MemoryType, Long> =
        mapOf(
            MemoryType.OnThisDay to TimeUnit.HOURS.toMillis(20),
            MemoryType.RecentWeek to TimeUnit.DAYS.toMillis(3),
            MemoryType.RecentMonth to TimeUnit.DAYS.toMillis(7),
            MemoryType.PersonOverYears to TimeUnit.DAYS.toMillis(5),
            MemoryType.Trip to TimeUnit.DAYS.toMillis(7),
            MemoryType.Place to TimeUnit.DAYS.toMillis(14),
            MemoryType.SimilarShots to TimeUnit.DAYS.toMillis(7),
            MemoryType.AnnualRecap to TimeUnit.DAYS.toMillis(30),
            MemoryType.Themed to TimeUnit.DAYS.toMillis(14),
        ),
    val dismissalMs: Map<MemoryType, Long> =
        mapOf(
            MemoryType.OnThisDay to TimeUnit.DAYS.toMillis(7),
            MemoryType.RecentWeek to TimeUnit.DAYS.toMillis(7),
            MemoryType.RecentMonth to TimeUnit.DAYS.toMillis(14),
            MemoryType.PersonOverYears to TimeUnit.DAYS.toMillis(30),
            MemoryType.Trip to TimeUnit.DAYS.toMillis(30),
            MemoryType.Place to TimeUnit.DAYS.toMillis(30),
            MemoryType.SimilarShots to TimeUnit.DAYS.toMillis(14),
            MemoryType.AnnualRecap to TimeUnit.DAYS.toMillis(60),
            MemoryType.Themed to TimeUnit.DAYS.toMillis(30),
        ),
) {
    fun minimum(type: MemoryType): Int = minItems[type] ?: 1

    fun impressionCooldown(type: MemoryType): Long = impressionCooldownMs[type] ?: 0

    fun dismissal(type: MemoryType): Long = dismissalMs[type] ?: 0

    /** The longest time any dismissal can last; exposure must look back at least this far. */
    val maxDismissalMs: Long
        get() = dismissalMs.values.maxOrNull() ?: rollingWindowMs
}

/**
 * Pure selection: candidate set, policy, exposure and clock in; an ordered, explained list out.
 * Deterministic for a fixed input, which is what the determinism test asserts.
 *
 * Order of checks (first rejection wins, so the debug reason is stable): type, dismissal, cooldown,
 * blocked people, minimum size, media cap, person cap, place/theme cap, one-per-day, event cap,
 * balance, feed cap.
 *
 * **Cooldown rule.** A same-day impression never rejects a card: the page records an impression for
 * every card it renders, and those cards are still the current surface. An impression cools only
 * when its local day is before today, for the length of the type's cooldown. `OnThisDay` ignores
 * type cooldowns entirely because its basis changes with the calendar date; a dismissal still hides
 * it. Caps (media, person, place, theme) likewise count previous-day evidence only.
 *
 * **Fallback rule.** If normal selection is empty and every rejection was exposure-derived
 * (cooldown or cap), selection is retried once with those maps cleared. Policy, dismissals,
 * size/event rules and the feed cap still apply, so an existing candidate set can never persist an
 * empty feed; the on-this-day card is placed first.
 */
internal object MemorySelection {
    fun select(
        candidates: List<Candidate>,
        policy: MemoriesPolicy,
        exposure: Exposure,
        nowMillis: Long,
        todayDay: Int,
        rules: SelectionPolicy = SelectionPolicy(),
    ): SelectionResult {
        val primary = selectOnce(candidates, policy, exposure, nowMillis, todayDay, rules)
        if (primary.selected.isNotEmpty()) return primary
        if (primary.rejected.isEmpty() || primary.rejected.any { it.reason !in EXPOSURE_REASONS }) {
            return primary
        }
        val fallback =
            selectOnce(candidates, policy, exposure.withoutExposure(), nowMillis, todayDay, rules)
        if (fallback.selected.isEmpty()) return primary
        val onThisDay = fallback.selected.firstOrNull { it.candidate.type == MemoryType.OnThisDay }
        val ordered =
            if (onThisDay == null) {
                fallback.selected
            } else {
                listOf(onThisDay) + fallback.selected.filter { it !== onThisDay }
            }
        val selectedIds = ordered.mapTo(HashSet()) { it.candidate.id }
        return SelectionResult(
            ordered,
            (primary.rejected + fallback.rejected).filterNot { it.candidate.id in selectedIds },
        )
    }

    private fun selectOnce(
        candidates: List<Candidate>,
        policy: MemoriesPolicy,
        exposure: Exposure,
        nowMillis: Long,
        todayDay: Int,
        rules: SelectionPolicy,
    ): SelectionResult {
        val rejected = ArrayList<Rejected>()
        val viable = ArrayList<Selected>(candidates.size)

        for (candidate in candidates.sortedBy { it.id }) {
            if (!policy.isTypeEnabled(candidate.type)) {
                rejected += Rejected(candidate, MemoryReason.TypeDisabled)
                continue
            }
            val dismissedAt = exposure.dismissedByStory[candidate.id]
            if (dismissedAt != null && nowMillis - dismissedAt < rules.dismissal(candidate.type)) {
                rejected += Rejected(candidate, MemoryReason.Dismissed)
                continue
            }
            val lastShownDay =
                if (candidate.type == MemoryType.PersonOverYears) {
                    exposure.lastImpressionDayByStory[candidate.id]
                } else {
                    exposure.lastImpressionDayByType[candidate.type]
                }
            if (
                candidate.type != MemoryType.OnThisDay &&
                    lastShownDay != null &&
                    coolsDown(lastShownDay, todayDay, rules.impressionCooldown(candidate.type))
            ) {
                rejected += Rejected(candidate, MemoryReason.Cooldown)
                continue
            }

            val blocks = candidate.subjects.mapNotNull { policy.blockFor(PersonId(it)) }
            if (candidate.type == MemoryType.PersonOverYears) {
                val blockedAll =
                    candidate.subjects.isEmpty() ||
                        candidate.subjects.all {
                            policy.blockFor(PersonId(it)) == MemoryHideMode.Block
                        }
                if (blockedAll) {
                    rejected += Rejected(candidate, MemoryReason.PersonBlocked)
                    continue
                }
            }
            val visibleSubjects =
                candidate.subjects.filterNot { subject ->
                    policy.blockFor(PersonId(subject)) == MemoryHideMode.Block
                }

            // Cross-card dedupe: a photo may recur, but not more than twice in a rolling week.
            if (candidate.items.size < rules.minimum(candidate.type)) {
                rejected += Rejected(candidate, MemoryReason.NoItems)
                continue
            }
            val keptItems =
                candidate.items.filter {
                    (exposure.mediaCardCounts[it.mediaId] ?: 0) < rules.mediaCardCapPerWeek
                }
            if (keptItems.size < rules.minimum(candidate.type)) {
                rejected += Rejected(candidate, MemoryReason.MediaCap)
                continue
            }

            // Per-person cap: count distinct recent stories per subject, not impressions.
            val overCap =
                candidate.type == MemoryType.PersonOverYears &&
                    visibleSubjects.any {
                        (exposure.personStoryCounts[it] ?: 0) >= rules.personCapPerWeek
                    }
            if (overCap) {
                rejected += Rejected(candidate, MemoryReason.PersonCap)
                continue
            }
            val placeKey = candidate.detail?.geo?.key
            if (
                placeKey != null &&
                    (exposure.placeStoryCounts[placeKey] ?: 0) >= rules.placeCapPerWeek
            ) {
                rejected += Rejected(candidate, MemoryReason.PlaceCap)
                continue
            }
            val themeId = candidate.detail?.theme?.id
            if (
                themeId != null &&
                    (exposure.themeStoryCounts[themeId] ?: 0) >= rules.themeCapPerWeek
            ) {
                rejected += Rejected(candidate, MemoryReason.ThemeCap)
                continue
            }

            val penalty = if (blocks.contains(MemoryHideMode.ShowLess)) rules.showLessPenalty else 0
            viable +=
                Selected(
                    candidate.copy(items = keptItems, subjects = visibleSubjects),
                    candidate.ranking - penalty,
                )
        }

        // One memory per local day for single-day stories: highest rank wins, extras are dropped.
        val byDay = HashMap<Int, Selected>()
        val deduped = ArrayList<Selected>(viable.size)
        for (candidate in viable) {
            val singleDay =
                candidate.candidate.windowKind == MemoryWindowKind.SingleDay ||
                    candidate.candidate.windowKind == MemoryWindowKind.NearbyDay
            if (!singleDay) {
                deduped += candidate
                continue
            }
            val day = candidate.candidate.windowStartDay
            val previous = byDay[day]
            if (previous == null) {
                byDay[day] = candidate
                deduped += candidate
            } else {
                val winner = better(candidate, previous)
                val loser = if (winner === candidate) previous else candidate
                rejected += Rejected(loser.candidate, MemoryReason.OnePerDay)
                if (winner === candidate) {
                    byDay[day] = candidate
                    deduped[deduped.indexOf(previous)] = candidate
                }
            }
        }

        val sorted =
            deduped.sortedWith(
                compareByDescending<Selected> { it.ranking }
                    .thenByDescending { it.candidate.windowStartDay }
                    .thenBy { it.candidate.type.storageId() }
                    .thenBy { it.candidate.id }
            )
        val onePerEvent = onePerEvent(sorted, rejected)
        val balanced = balanceOldAndRecent(onePerEvent, todayDay)
        val capped = balanced.take(rules.maxFeed)
        for (candidate in balanced.drop(rules.maxFeed)) {
            rejected += Rejected(candidate.candidate, MemoryReason.FeedCap)
        }
        return SelectionResult(capped, rejected)
    }

    /**
     * An impression cools only on a later local day. Rounded up, so a three-day cooldown means the
     * next three local days. Same-day impressions describe the surface currently on screen.
     */
    private fun coolsDown(lastDay: Int, todayDay: Int, cooldownMs: Long): Boolean {
        if (cooldownMs <= 0L || lastDay >= todayDay) return false
        val cooldownDays = ((cooldownMs + DAY_MS - 1) / DAY_MS).toInt()
        return todayDay - lastDay < cooldownDays
    }

    /** Fallback copy: forget exposure memory, keep dismissals and every non-exposure rule. */
    private fun Exposure.withoutExposure(): Exposure =
        copy(
            lastImpressionDayByType = emptyMap(),
            lastImpressionDayByStory = emptyMap(),
            mediaCardCounts = emptyMap(),
            personStoryCounts = emptyMap(),
            placeStoryCounts = emptyMap(),
            themeStoryCounts = emptyMap(),
        )

    /**
     * One card per stable event: recap window, trip, place, theme or year, even if two providers
     * propose the same one.
     */
    private fun onePerEvent(
        sorted: List<Selected>,
        rejected: MutableList<Rejected>,
    ): List<Selected> {
        val out = ArrayList<Selected>(sorted.size)
        val seen = HashMap<String, Selected>()
        for (candidate in sorted) {
            val key =
                candidate.candidate.eventKey
                    ?: when (candidate.candidate.windowKind) {
                        MemoryWindowKind.Week,
                        MemoryWindowKind.Month,
                        MemoryWindowKind.Trip ->
                            "${candidate.candidate.windowKind.name}:" +
                                "${candidate.candidate.windowStartDay}:" +
                                "${candidate.candidate.windowEndDay}"
                        else -> null
                    }
            if (key == null) {
                out += candidate
                continue
            }
            val previous = seen[key]
            if (previous == null) {
                seen[key] = candidate
                out += candidate
                continue
            }
            val winner = better(candidate, previous)
            val loser = if (winner === candidate) previous else candidate
            rejected += Rejected(loser.candidate, MemoryReason.EventCap)
            if (winner === candidate) {
                seen[key] = candidate
                out[out.indexOf(previous)] = candidate
            }
        }
        return out
    }

    private fun better(a: Selected, b: Selected): Selected =
        when {
            a.ranking != b.ranking -> if (a.ranking > b.ranking) a else b
            a.candidate.windowStartDay != b.candidate.windowStartDay ->
                if (a.candidate.windowStartDay > b.candidate.windowStartDay) a else b
            a.candidate.type.storageId() != b.candidate.type.storageId() ->
                if (a.candidate.type.storageId() < b.candidate.type.storageId()) a else b
            else -> if (a.candidate.id <= b.candidate.id) a else b
        }

    /**
     * At least one older-than-a-year card in the first three, and no more than two recent cards in
     * a row. Moves whole candidates (never mutates a story's membership); deterministic.
     */
    private fun balanceOldAndRecent(ordered: List<Selected>, todayDay: Int): List<Selected> {
        if (ordered.size <= 2) return ordered
        val out = ordered.toMutableList()
        val isOld = { s: Selected -> newestDay(s.candidate) < todayDay - 365 }
        val firstOld = out.indexOfFirst(isOld)
        if (firstOld > 2) {
            val card = out.removeAt(firstOld)
            out.add(2, card)
        }
        var recentRun = 0
        var i = 0
        while (i < out.size) {
            if (isOld(out[i])) {
                recentRun = 0
            } else {
                recentRun++
                if (recentRun > 2) {
                    val nextOld = (i + 1 until out.size).firstOrNull { isOld(out[it]) }
                    if (nextOld != null) {
                        val card = out.removeAt(nextOld)
                        out.add(i, card)
                        recentRun = 0
                    }
                }
            }
            i++
        }
        return out
    }

    private fun newestDay(candidate: Candidate): Int =
        candidate.items.maxOfOrNull { it.dayTaken } ?: candidate.windowEndDay

    private const val DAY_MS = 24L * 60 * 60 * 1000

    /** Rejections that an empty primary selection may legitimately retry without exposure. */
    private val EXPOSURE_REASONS =
        setOf(
            MemoryReason.Cooldown,
            MemoryReason.MediaCap,
            MemoryReason.PersonCap,
            MemoryReason.PlaceCap,
            MemoryReason.ThemeCap,
        )
}
