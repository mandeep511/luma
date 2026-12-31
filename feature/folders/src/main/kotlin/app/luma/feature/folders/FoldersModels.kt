package app.luma.feature.folders

import androidx.compose.runtime.Immutable
import app.luma.core.model.FolderSummary
import app.luma.core.model.MediaCollection
import kotlin.math.roundToInt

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
    val collectionsLoaded: Boolean = false,
    val foldersFailed: Boolean = false,
    val collectionsFailed: Boolean = false,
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

/** Resolve a lazy index without copying the catalog. Only the grid has section titles. */
internal fun FoldersUiState.folderAt(
    index: Int,
    sectionTitles: Boolean,
    unavailableSources: Int = 0,
): FolderSummary? {
    if (!loaded) return null
    var row = index
    if (foldersFailed) row--
    if (unavailableCount > 0 || unavailableSources > 0) row--
    if (pinned.isNotEmpty()) {
        if (sectionTitles) row--
        if (row < pinned.size) return pinned.getOrNull(row)
        row -= pinned.size
        if (sectionTitles) row--
    }
    return folders.getOrNull(row)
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
        collectionsLoaded = true,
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

// Card captions ---------------------------------------------------------------------------------

/**
 * How many characters the one-line card caption can show at the current font scale. The two-column
 * card is ~184dp wide; its 4dp lead and 48dp overflow target leave ~132dp, about 20 characters of
 * the 14sp body role (the design's own "86 photos · Internal" example). Screenshot 21 showed a
 * five-digit count fitting only "30,000 items · Sam…", so a wide count still compacts before the
 * source; the budget makes our whole-token truncation run before Compose's ellipsis, so a larger
 * font never produces a bare mid-word tail like "Sam…".
 */
internal const val FOLDER_CAPTION_BUDGET = 20

internal fun folderCaptionBudget(fontScale: Float): Int =
    (FOLDER_CAPTION_BUDGET / fontScale.coerceIn(0.8f, 2.5f)).roundToInt().coerceAtLeast(12)

/**
 * The short source form a card has room for: "Sample library" -> "Sample", "Internal storage" ->
 * "Internal". Labels that already fit ("SD card", "USB drive") stay whole. The full label remains
 * in the folder detail header and Show source.
 */
internal fun compactSourceLabel(label: String, maxChars: Int = 9): String {
    val trimmed = label.trim()
    if (trimmed.length <= maxChars) return trimmed
    val space = trimmed.lastIndexOf(' ', maxChars)
    return if (space > 0) trimmed.substring(0, space) else trimmed
}

/**
 * "30,000 items · Sample", plus the parent path when the name is not unique ("· DCIM"), so two
 * "Camera"s are told apart by storage and place, never by name alone.
 *
 * Over budget, whole tokens are dropped before a word is cut. The .nomedia note goes first, then
 * the count unit ("30,000 items" -> "30,000"). When the parent path is present (two folders share a
 * name), storage + place are the identity, so the count gives way before either of them; an
 * ordinary folder keeps its count and drops the source instead. The last resort cuts on a word
 * boundary and ends in an ellipsis, so the visible tail is always meaningful.
 */
internal fun fitCaption(
    count: String,
    compactCount: String? = null,
    source: String?,
    parent: String?,
    nomedia: String?,
    budget: Int = FOLDER_CAPTION_BUDGET,
): String {
    var shownCount: String? = count
    var shortSource = source?.takeIf { it.isNotBlank() }
    var shortParent = parent?.takeIf { it.isNotBlank() }
    var note = nomedia?.takeIf { it.isNotBlank() }
    fun joined(): String =
        listOfNotNull(shownCount, shortSource, shortParent, note).joinToString(" · ")
    while (joined().length > budget) {
        val unitOnly = compactCount != null && shownCount == count && count != compactCount
        when {
            note != null -> note = null
            shortParent != null && shownCount != null -> shownCount = null
            unitOnly -> shownCount = compactCount
            shortParent == null && shortSource != null -> shortSource = null
            else -> break
        }
    }
    return truncateAtWord(joined(), budget)
}

/** Cuts on the last space inside [budget]; never a bare mid-word cut, always an ellipsis. */
internal fun truncateAtWord(text: String, budget: Int): String {
    if (text.length <= budget) return text
    val space = text.lastIndexOf(' ', budget)
    val head = if (space > 0) text.substring(0, space) else text.take(budget)
    return head.trimEnd(' ', '·') + "…"
}
