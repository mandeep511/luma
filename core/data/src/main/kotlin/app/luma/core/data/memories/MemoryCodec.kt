package app.luma.core.data.memories

import app.luma.core.model.MemoriesState
import app.luma.core.model.MemoryCoverMode
import app.luma.core.model.MemoryHideMode
import app.luma.core.model.MemoryItemRole
import app.luma.core.model.MemorySurface
import app.luma.core.model.MemoryTitleSource
import app.luma.core.model.MemoryType
import app.luma.core.model.MemoryWindowKind

/**
 * Storage ids for the memory enums. Written down instead of using ordinals: the database outlives
 * refactors, and reordering an enum must never reinterpret existing rows. These are *our* ids; none
 * of the Photos or Snapchat registries are imported.
 */
internal fun MemoryType.storageId(): Int =
    when (this) {
        MemoryType.OnThisDay -> 1
        MemoryType.RecentWeek -> 2
        MemoryType.RecentMonth -> 3
        MemoryType.PersonOverYears -> 4
        MemoryType.Trip -> 5
        MemoryType.Place -> 6
        MemoryType.SimilarShots -> 7
        MemoryType.AnnualRecap -> 8
        MemoryType.Themed -> 9
    }

internal fun memoryTypeOf(id: Int): MemoryType? =
    when (id) {
        1 -> MemoryType.OnThisDay
        2 -> MemoryType.RecentWeek
        3 -> MemoryType.RecentMonth
        4 -> MemoryType.PersonOverYears
        5 -> MemoryType.Trip
        6 -> MemoryType.Place
        7 -> MemoryType.SimilarShots
        8 -> MemoryType.AnnualRecap
        9 -> MemoryType.Themed
        else -> null
    }

internal fun MemoryWindowKind.storageId(): Int =
    when (this) {
        MemoryWindowKind.SingleDay -> 0
        MemoryWindowKind.NearbyDay -> 1
        MemoryWindowKind.Week -> 2
        MemoryWindowKind.Month -> 3
        MemoryWindowKind.Years -> 4
        MemoryWindowKind.Trip -> 5
        MemoryWindowKind.Year -> 6
        MemoryWindowKind.Moment -> 7
    }

internal fun windowKindOf(id: Int): MemoryWindowKind =
    MemoryWindowKind.entries.firstOrNull { it.storageId() == id } ?: MemoryWindowKind.SingleDay

internal fun MemoryTitleSource.storageId(): Int =
    when (this) {
        MemoryTitleSource.Date -> 0
        MemoryTitleSource.Person -> 1
        MemoryTitleSource.Place -> 2
        MemoryTitleSource.Fallback -> 3
        MemoryTitleSource.User -> 4
        MemoryTitleSource.Theme -> 5
    }

internal fun titleSourceOf(id: Int): MemoryTitleSource =
    MemoryTitleSource.entries.firstOrNull { it.storageId() == id } ?: MemoryTitleSource.Date

internal fun MemoryCoverMode.storageId(): Int =
    when (this) {
        MemoryCoverMode.Whole -> 0
        MemoryCoverMode.Crop -> 1
        MemoryCoverMode.FaceCrop -> 2
    }

internal fun coverModeOf(id: Int): MemoryCoverMode =
    MemoryCoverMode.entries.firstOrNull { it.storageId() == id } ?: MemoryCoverMode.Whole

internal fun MemorySurface.storageId(): Int =
    when (this) {
        MemorySurface.Home -> 0
        MemorySurface.Widget -> 1
        MemorySurface.Notification -> 2
    }

internal fun MemoryHideMode.storageId(): Int =
    when (this) {
        MemoryHideMode.Block -> 1
        MemoryHideMode.ShowLess -> 2
    }

internal fun hideModeOf(id: Int): MemoryHideMode =
    MemoryHideMode.entries.firstOrNull { it.storageId() == id } ?: MemoryHideMode.Block

internal fun MemoriesState.storageId(): Int =
    when (this) {
        MemoriesState.NotReady -> 0
        MemoriesState.Empty -> 1
        MemoriesState.Ready -> 2
        MemoriesState.Disabled -> 3
    }

internal fun memoriesStateOf(id: Int): MemoriesState =
    MemoriesState.entries.firstOrNull { it.storageId() == id } ?: MemoriesState.NotReady

/** Stored item role. [EXCLUDED] is the user's "remove from this story" and is never shown. */
internal object ItemRoles {
    const val NORMAL: Int = 0
    const val COVER: Int = 1
    const val THUMBNAIL: Int = 2

    /** Removed by the user; the row is kept so regeneration cannot silently re-add the item. */
    const val EXCLUDED: Int = 3
}

internal fun MemoryItemRole.storageId(): Int =
    when (this) {
        MemoryItemRole.Normal -> ItemRoles.NORMAL
        MemoryItemRole.Cover -> ItemRoles.COVER
        MemoryItemRole.Thumbnail -> ItemRoles.THUMBNAIL
    }

/** Why a candidate was kept or dropped. Codes are logged and shown in the debug dump. */
internal enum class MemoryReason(val code: Int) {
    Selected(0),
    TypeDisabled(1),
    PersonBlocked(2),
    NoItems(3),
    Cooldown(4),
    Dismissed(5),
    OnePerDay(6),
    PersonCap(7),
    MediaCap(8),
    NotReady(9),
    DateHidden(10),
    FeedCap(11),
    EventCap(12),
    PlaceCap(13),
    ThemeCap(14),
}
