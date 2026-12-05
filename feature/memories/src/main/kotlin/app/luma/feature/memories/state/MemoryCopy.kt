package app.luma.feature.memories.state

import app.luma.core.model.MediaId
import app.luma.core.model.MemoryCard
import app.luma.core.model.MemoryId
import app.luma.core.model.MemoryItem
import app.luma.core.model.MemoryTitleSource
import app.luma.core.model.MemoryType
import app.luma.core.model.MemoryWindowKind
import app.luma.core.model.PersonId
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

/** Card shapes. The hero is reserved for an exact On this day story. */
enum class MemoryCardVariant {
    Hero,
    Standard,
    Portrait,
}

/** The basis line. It is never a ranking explanation. */
enum class MemoryKicker {
    OnThisDay,
    NearThisDay,
    ThisWeek,
    Month,
    OverTheYears,
    Trip,
    Place,
    SimilarShots,
    Theme,
    Annual,
    /** A provider that has not landed yet; the card still carries the engine's own title. */
    Memory,
}

/** Everything one card says, formatted once from structured engine fields. */
data class MemoryCardCopy(
    val id: MemoryId,
    val type: MemoryType,
    val subjects: ImmutableList<PersonId>,
    val kicker: MemoryKicker,
    val kickerLabel: String,
    val title: String,
    val meta: String,
    val variant: MemoryCardVariant,
    val approximate: Boolean,
    val count: Int,
    val seenCount: Int,
    val coverMediaId: MediaId?,
    val coverUri: String?,
    val coverRevision: Long,
    val coverRotationDegrees: Int,
    val years: ImmutableList<Int>,
    /** One TalkBack node; the reason is the first thing it says. */
    val description: String,
    /** Structured selection evidence, never derived from a user-editable title. */
    val basis: String,
) {
    /** 0..1, only meaningful when some but not all items are seen. */
    val seenFraction: Float
        get() = if (count == 0) 0f else (seenCount.toFloat() / count).coerceIn(0f, 1f)

    val partSeen: Boolean
        get() = seenCount in 1 until count
}

private val FullDate: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH)
private val DayMonth: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMMM", Locale.ENGLISH)

/**
 * Copy is a pure function of the card: no Compose, no clock, no resources that can drift from the
 * tested strings. Dates use en-GB month names, counts are real post-policy counts, and a basis the
 * engine did not state is never invented.
 */
object MemoryCopy {

    fun card(card: MemoryCard): MemoryCardCopy {
        val kicker = kickerOf(card)
        val years =
            (if (card.years.isNotEmpty()) card.years else listOfNotNull(card.anchorYear))
                .distinct()
                .sortedDescending()
                .toImmutableList()
        val title = titleOf(card)
        val meta = metaOf(card, years)
        val partSeen = card.seenCount in 1 until card.itemCount
        return MemoryCardCopy(
            id = card.id,
            type = card.type,
            subjects = card.subjects.toImmutableList(),
            kicker = kicker,
            kickerLabel = kickerLabel(kicker),
            title = title,
            meta = meta,
            variant =
                when (card.type) {
                    MemoryType.OnThisDay ->
                        if (card.approximateDate) MemoryCardVariant.Standard
                        else MemoryCardVariant.Hero
                    MemoryType.PersonOverYears -> MemoryCardVariant.Portrait
                    else -> MemoryCardVariant.Standard
                },
            approximate = card.approximateDate,
            count = card.itemCount,
            seenCount = card.seenCount,
            coverMediaId = card.coverMediaId,
            coverUri = card.coverUri,
            coverRevision = card.coverRevision,
            coverRotationDegrees = card.coverRotationDegrees,
            years = years,
            description =
                "${kickerLabel(kicker)}. $title. $meta." +
                    (if (partSeen) " Partly seen." else "") +
                    " Opens this memory.",
            basis = basisOf(card, years),
        )
    }

    private fun basisOf(card: MemoryCard, years: List<Int>): String =
        when (card.type) {
            MemoryType.OnThisDay -> {
                val date = DayMonth.format(dateOf(card.windowStartDay))
                if (card.approximateDate) "Photos taken near $date in an earlier year."
                else "Photos taken on $date in earlier years."
            }
            MemoryType.RecentWeek -> "Photos taken in the last seven days."
            MemoryType.RecentMonth -> "Photos taken between ${dateRange(card.windowStartDay, card.windowEndDay)}."
            MemoryType.PersonOverYears ->
                if (years.size >= 2) "Photos of one named person from ${years.min()} to ${years.max()}."
                else "Photos of one named person across years."
            MemoryType.Trip -> "Photos taken together over ${dateRange(card.windowStartDay, card.windowEndDay)}."
            MemoryType.Place -> card.geo?.placeName?.takeIf { it.isNotBlank() }?.let { "Photos taken in $it." }
                ?: "Photos grouped by where they were taken."
            MemoryType.SimilarShots -> "Similar photos taken close together."
            MemoryType.AnnualRecap -> "Photos taken in ${dateOf(card.windowStartDay).year}."
            MemoryType.Themed -> card.theme?.label?.takeIf { it.isNotBlank() }?.let { "Grouped by the $it theme." }
                ?: "Grouped by what is in the photos."
        }

    fun kickerOf(card: MemoryCard): MemoryKicker =
        when (card.type) {
            MemoryType.OnThisDay ->
                if (card.approximateDate) MemoryKicker.NearThisDay else MemoryKicker.OnThisDay
            MemoryType.RecentWeek -> MemoryKicker.ThisWeek
            MemoryType.RecentMonth -> MemoryKicker.Month
            MemoryType.PersonOverYears -> MemoryKicker.OverTheYears
            MemoryType.Trip -> MemoryKicker.Trip
            MemoryType.Place -> MemoryKicker.Place
            MemoryType.SimilarShots -> MemoryKicker.SimilarShots
            MemoryType.Themed -> MemoryKicker.Theme
            MemoryType.AnnualRecap -> MemoryKicker.Annual
            else -> MemoryKicker.Memory
        }

    fun kickerLabel(kicker: MemoryKicker): String =
        when (kicker) {
            MemoryKicker.OnThisDay -> "On this day"
            MemoryKicker.NearThisDay -> "Near this day"
            MemoryKicker.ThisWeek -> "This week"
            MemoryKicker.Month -> "Month"
            MemoryKicker.OverTheYears -> "Over the years"
            MemoryKicker.Trip -> "Trip"
            MemoryKicker.Place -> "Place"
            MemoryKicker.SimilarShots -> "Similar shots"
            MemoryKicker.Theme -> "Theme"
            MemoryKicker.Annual -> "The year"
            MemoryKicker.Memory -> "Memory"
        }

    fun titleOf(card: MemoryCard): String =
        if (card.titleSource == MemoryTitleSource.User) card.title
        else
            when (card.type) {
                MemoryType.OnThisDay -> {
                    val reference = dateOf(card.windowStartDay)
                    val year = card.anchorYear
                    when {
                        card.approximateDate -> "Around ${DayMonth.format(reference)}"
                        year != null -> FullDate.format(reference.withYear(year))
                        else -> DayMonth.format(reference)
                    }
                }
                MemoryType.RecentWeek -> dateRange(card.windowStartDay, card.windowEndDay)
                else -> card.title
            }

    fun metaOf(card: MemoryCard, years: List<Int>): String {
        val count = photos(card.itemCount)
        return when (card.type) {
            MemoryType.OnThisDay -> {
                val named = if (years.size > 1) years.joinToString(", ") else null
                if (named == null) count else "$count · $named"
            }
            MemoryType.PersonOverYears -> {
                if (years.size >= 2) "${years.min()}–${years.max()} · $count" else count
            }
            MemoryType.RecentMonth -> count
            MemoryType.RecentWeek -> count
            MemoryType.Trip,
            MemoryType.Place,
            MemoryType.SimilarShots -> count
            else -> count
        }
    }

    /** The story's first caption line: the same basis, plus relative time for an anniversary. */
    fun reason(card: MemoryCard, item: MemoryItem): String =
        when (card.type) {
            MemoryType.OnThisDay -> {
                val referenceYear = dateOf(card.windowStartDay).year
                val itemYear = dateOf(item.day).year
                val ago = referenceYear - itemYear
                val basis =
                    if (card.approximateDate || card.windowKind == MemoryWindowKind.NearbyDay)
                        "Near this day"
                    else "On this day"
                if (ago in 1..99) "$basis · $ago ${if (ago == 1) "year" else "years"} ago"
                else basis
            }
            MemoryType.PersonOverYears -> "${card.title} · ${dateOf(item.day).year}"
            MemoryType.RecentWeek -> "This week"
            MemoryType.RecentMonth -> card.title
            MemoryType.Trip -> card.title
            MemoryType.Place -> card.title
            MemoryType.SimilarShots -> "Similar shots"
            else -> kickerLabel(kickerOf(card))
        }

    fun itemDate(item: MemoryItem): String = FullDate.format(dateOf(item.day))

    fun itemMeta(card: MemoryCard): String = photos(card.itemCount)

    fun photos(count: Int): String = if (count == 1) "1 photo" else "$count photos"

    fun storyEndHeadline(count: Int): String =
        if (count == 1) "That's all 1." else "That's all $count."

    fun storyEndBody(card: MemoryCard): String {
        if (card.itemCount == 1) return "1 photo from ${titleOf(card)}."
        return "${card.itemCount} photos from ${titleOf(card)}."
    }

    fun todayLabel(epochDay: Int): String = DayMonth.format(dateOf(epochDay))

    fun dateRange(startDay: Int, endDay: Int): String {
        if (startDay == endDay) return FullDate.format(dateOf(startDay))
        val start = dateOf(startDay)
        val end = dateOf(endDay)
        return when {
            start.year != end.year -> "${FullDate.format(start)} – ${FullDate.format(end)}"
            start.month != end.month -> "${DayMonth.format(start)} – ${FullDate.format(end)}"
            else -> "${start.dayOfMonth}–${FullDate.format(end)}"
        }
    }

    fun hiddenRange(startDay: Int, endDay: Int): String = dateRange(startDay, endDay)

    fun dateOf(epochDay: Int): LocalDate = LocalDate.ofEpochDay(epochDay.toLong())

    /** Every type the engine may select, in the order Settings › Memories lists them. */
    fun typeLabel(type: MemoryType): String =
        when (type) {
            MemoryType.OnThisDay -> "On this day"
            MemoryType.RecentWeek -> "This week"
            MemoryType.RecentMonth -> "Months"
            MemoryType.PersonOverYears -> "People"
            MemoryType.Trip -> "Trips"
            MemoryType.Place -> "Places"
            MemoryType.SimilarShots -> "Similar shots"
            MemoryType.Themed -> "Themes"
            MemoryType.AnnualRecap -> "Year in review"
            else -> type.name
        }

    /**
     * Types with a live provider in this build. Provider-pending types join this list when their
     * generator lands; a switch that can never produce a card is not a control.
     */
    val settingsTypes: ImmutableList<MemoryType> =
        persistentListOf(
            MemoryType.OnThisDay,
            MemoryType.RecentWeek,
            MemoryType.RecentMonth,
            MemoryType.PersonOverYears,
            MemoryType.Trip,
            MemoryType.Place,
            MemoryType.SimilarShots,
            MemoryType.AnnualRecap,
            MemoryType.Themed,
        )
}
