package app.luma.feature.folders

import androidx.compose.runtime.Immutable
import app.luma.core.model.FolderSummary
import app.luma.core.model.MediaCollection

/**
 * The label a folder shows: the user's display label, else the on-disk name. Never renames files.
 */
internal val FolderSummary.label: String
    get() = customLabel ?: folder.displayName

internal val FolderSummary.idValue: Long
    get() = folder.id.value

/**
 * What the Folders root draws, already partitioned so composition never filters or sorts:
 * - [pinned]: pinned folders by pin order (the repository order).
 * - [folders]: every other visible folder in repository order (latest first). Empty and unavailable
 *   folders stay listed.
 * - [excluded]: folders the user excluded from view; never drawn in the grid, listed in one place
 *   (the Excluded sheet) so every exclusion can be inspected and undone.
 * - [ambiguousIds]: folders whose label also belongs to another visible folder; their caption adds
 *   the parent path so two "Camera"s are never told apart by name alone.
 *
 * Built off the main thread by [buildFoldersState] and replaced as one immutable value.
 */
@Immutable
public data class FoldersUiState(
    val loaded: Boolean = false,
    val pinned: List<FolderSummary> = emptyList(),
    val folders: List<FolderSummary> = emptyList(),
    val excluded: List<FolderSummary> = emptyList(),
    val collections: List<MediaCollection> = emptyList(),
    val ambiguousIds: Set<Long> = emptySet(),
    val unavailableCount: Int = 0,
    val trashCount: Int = 0,
) {
    val visibleCount: Int
        get() = pinned.size + folders.size

    fun find(id: Long): FolderSummary? =
        pinned.firstOrNull { it.idValue == id }
            ?: folders.firstOrNull { it.idValue == id }
            ?: excluded.firstOrNull { it.idValue == id }
}

/** Pure partition of the repository output. Runs on a background dispatcher; allocation is fine. */
internal fun buildFoldersState(
    all: List<FolderSummary>,
    collections: List<MediaCollection>,
    trashCount: Int,
): FoldersUiState {
    val visible = ArrayList<FolderSummary>(all.size)
    val excluded = ArrayList<FolderSummary>()
    for (s in all) if (s.excluded) excluded.add(s) else visible.add(s)

    val pinned = visible.filter { it.pinned }.sortedBy { it.pinOrder }
    val rest = visible.filterNot { it.pinned }

    val byLabel = HashMap<String, Int>(visible.size)
    for (s in visible) byLabel.merge(s.label.lowercase(), 1, Int::plus)
    val ambiguous = HashSet<Long>()
    for (s in visible) if ((byLabel[s.label.lowercase()] ?: 0) > 1) ambiguous.add(s.idValue)

    return FoldersUiState(
        loaded = true,
        pinned = pinned,
        folders = rest,
        excluded = excluded,
        collections = collections,
        ambiguousIds = ambiguous,
        unavailableCount = visible.count { !it.available },
        trashCount = trashCount,
    )
}

/**
 * Display rule for Recently deleted expiry: whole days left, rounded up so "0 days" never shows.
 */
internal fun daysLeft(expiresAtMillis: Long, nowMillis: Long): Int {
    val remaining = expiresAtMillis - nowMillis
    if (remaining <= 0L) return 0
    return ((remaining + DAY_MILLIS - 1) / DAY_MILLIS).toInt()
}

internal const val DAY_MILLIS: Long = 24L * 60 * 60 * 1000
