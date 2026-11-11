package app.luma.feature.search.explore

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.luma.core.data.api.ExploreRepository
import app.luma.core.model.ExploreSpace
import app.luma.core.model.ExploreSpaceKind
import app.luma.core.model.MediaId
import app.luma.core.model.PersonId
import app.luma.core.model.SpaceId
import app.luma.feature.search.data.PersonLabel
import app.luma.feature.search.data.PreviewLookup
import app.luma.feature.search.data.PreviewRef
import app.luma.feature.search.data.SearchPeopleDirectory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * One Explore row (mock 05): People and Wardrobe span the width; the other spaces pair up two to a
 * row. Rows are keyed by their first space, so pinning or reordering moves rows, never rebuilds
 * them.
 */
@Immutable
internal sealed interface ExploreRow {
    val key: String

    data class Full(val space: ExploreSpace) : ExploreRow {
        override val key: String
            get() = space.id.value
    }

    data class Twin(val first: ExploreSpace, val second: ExploreSpace?) : ExploreRow {
        override val key: String
            get() = first.id.value
    }

    /** Content types, as constants so `contentType` never allocates. */
    companion object {
        const val TYPE_FULL = 0
        const val TYPE_TWIN = 1
        const val TYPE_ADD = 2
        const val TYPE_HEADER = 3

        fun isFullWidth(kind: ExploreSpaceKind): Boolean =
            kind == ExploreSpaceKind.People ||
                kind == ExploreSpaceKind.Wardrobe ||
                kind == ExploreSpaceKind.LiveCollection

        /** Pure: groups ordered spaces into rows, preserving order. */
        fun of(spaces: List<ExploreSpace>): List<ExploreRow> {
            val out = ArrayList<ExploreRow>(spaces.size)
            var held: ExploreSpace? = null
            for (s in spaces) {
                if (isFullWidth(s.kind)) {
                    held?.let { out += Twin(it, null) }
                    held = null
                    out += Full(s)
                } else if (held == null) {
                    held = s
                } else {
                    out += Twin(held, s)
                    held = null
                }
            }
            held?.let { out += Twin(it, null) }
            return out
        }
    }
}

/**
 * Explore's state: spaces (pinned first, by order), the kinds "Add a space" offers, edit mode, and
 * resolved preview refs. Writes happen on [scope]'s (main) dispatcher; repositories are main-safe.
 */
@Stable
class ExploreController(
    private val repository: ExploreRepository,
    private val people: SearchPeopleDirectory,
    private val previews: PreviewLookup,
    private val scope: CoroutineScope,
) {
    var spaces: List<ExploreSpace> by mutableStateOf(emptyList())
        private set

    internal var rows: List<ExploreRow> by mutableStateOf(emptyList())
        private set

    var addable: List<ExploreSpaceKind> by mutableStateOf(emptyList())
        private set

    /** False until the first spaces snapshot lands (no empty-state flash on open). */
    var loaded: Boolean by mutableStateOf(false)
        private set

    var editing: Boolean by mutableStateOf(false)
        private set

    var addSheetOpen: Boolean by mutableStateOf(false)

    /** Resolved thumbnails for preview ids; grows as spaces change, never re-resolves. */
    var refs: Map<MediaId, PreviewRef> by mutableStateOf(emptyMap())
        private set

    var peopleById: Map<PersonId, PersonLabel> by mutableStateOf(emptyMap())
        private set

    private var started = false

    fun start() {
        if (started) return
        started = true
        scope.launch {
            repository.observeSpaces().collectLatest { list ->
                spaces = list
                rows = ExploreRow.of(list)
                loaded = true
                resolve(list.flatMap { it.previewMediaIds })
            }
        }
        scope.launch { repository.observeAddableKinds().collect { addable = it } }
        scope.launch {
            people.observePeople().collectLatest { list ->
                peopleById = list.associateBy { it.id }
                resolve(list.mapNotNull { it.coverMediaId })
            }
        }
    }

    private suspend fun resolve(ids: List<MediaId>) {
        val known = refs
        val missing = ids.filter { it !in known }.distinct()
        if (missing.isEmpty()) return
        val found = HashMap<MediaId, PreviewRef>(missing.size * 2)
        for (id in missing) previews.resolve(id)?.let { found[id] = it }
        if (found.isNotEmpty()) refs = refs + found
    }

    fun toggleEditing() {
        editing = !editing
    }

    fun setPinned(id: SpaceId, pinned: Boolean) {
        scope.launch { repository.setPinned(id, pinned) }
    }

    fun remove(id: SpaceId) {
        scope.launch { repository.removeSpace(id) }
    }

    fun add(kind: ExploreSpaceKind) {
        addSheetOpen = false
        scope.launch { repository.addSpace(kind) }
    }

    /** Empty spaces lead to their actual setup task; populated kinds are added normally. */
    fun chooseSpace(kind: ExploreSpaceKind, onSetup: (ExploreSpaceKind) -> Unit) {
        addSheetOpen = false
        if (kind in SETUP_KINDS && spaces.none { it.kind == kind }) onSetup(kind)
        else add(kind)
    }

    private companion object {
        val SETUP_KINDS =
            setOf(
                ExploreSpaceKind.People,
                ExploreSpaceKind.Wardrobe,
                ExploreSpaceKind.Documents,
                ExploreSpaceKind.Things,
                ExploreSpaceKind.Collections,
            )
    }

    /** Moves a pinned space one place up or down among the pinned ones. */
    fun move(id: SpaceId, by: Int) {
        val pinned = spaces.filter { it.pinned }.map { it.id }
        val from = pinned.indexOf(id)
        if (from < 0) return
        val to = (from + by).coerceIn(0, pinned.lastIndex)
        if (to == from) return
        val next = pinned.toMutableList().apply { add(to, removeAt(from)) }
        scope.launch { repository.reorder(next) }
    }
}
