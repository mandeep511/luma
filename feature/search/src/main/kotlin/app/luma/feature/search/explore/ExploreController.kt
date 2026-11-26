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
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope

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
        const val TYPE_MEMORIES = 4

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
 * What a space card does when tapped. Places has real catalog place names but no grouped browse
 * view, so it explains the missing grouping instead of running a literal text query for "Places".
 */
@Immutable
internal enum class SpaceTap {
    Open,
    ExplainPlaces,
}

internal fun spaceTap(kind: ExploreSpaceKind): SpaceTap =
    if (kind == ExploreSpaceKind.Places) SpaceTap.ExplainPlaces else SpaceTap.Open

/**
 * What "Add a space" does for a kind. People, Wardrobe and Collections need their own setup or
 * consent task before a space can exist; Documents and Things already have a real screen whose
 * empty state is the honest destination. A zero count must never hijack a card to Settings: the
 * emulator walk (12 November 2026) showed Documents opening "AI & search" instead of the Documents
 * space, which hid the honest empty state that already existed.
 */
internal enum class SpaceEntry {
    /** Opens the owning setup/consent task; nothing is added yet. */
    Setup,

    /** Adds the space, then opens its own screen (which may be empty). */
    AddAndOpen,

    /** Adds the space and leaves the user on Explore (Places, Cleanup, saved searches). */
    AddOnly,
}

internal fun spaceEntry(kind: ExploreSpaceKind): SpaceEntry =
    when (kind) {
        ExploreSpaceKind.People,
        ExploreSpaceKind.Wardrobe,
        ExploreSpaceKind.Collections -> SpaceEntry.Setup
        ExploreSpaceKind.Documents,
        ExploreSpaceKind.Things -> SpaceEntry.AddAndOpen
        ExploreSpaceKind.Places,
        ExploreSpaceKind.Cleanup,
        ExploreSpaceKind.LiveCollection -> SpaceEntry.AddOnly
    }

/**
 * A route descriptor for a space that is not in the list yet (zero results are filtered out of
 * Explore until they have content). It carries no invented count or previews; the host only needs
 * the kind to choose the destination.
 */
internal fun spaceRoute(kind: ExploreSpaceKind, title: String): ExploreSpace =
    ExploreSpace(
        id = SpaceId(kind.name.lowercase()),
        kind = kind,
        title = title,
        subtitle = null,
        pinned = false,
        order = 0,
        previewMediaIds = emptyList(),
        previewPeople = emptyList(),
        count = null,
        collectionId = null,
    )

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

    /** The space whose explanation sheet is open (Places today), or null. */
    var explaining: ExploreSpace? by mutableStateOf(null)
        private set

    /** Resolved thumbnails for preview ids; grows as spaces change, never re-resolves. */
    var refs: Map<MediaId, PreviewRef> by mutableStateOf(emptyMap())
        private set

    var peopleById: Map<PersonId, PersonLabel> by mutableStateOf(emptyMap())
        private set

    /** Real regrouping state; the card keeps showing the last groups instead of blanking. */
    var peopleGrouping: ExplorePeopleGrouping by mutableStateOf(ExplorePeopleGrouping())
        private set

    private var observation: Job? = null

    /** Resume live facts while keeping the last useful screen and resolved previews in memory. */
    fun start() {
        if (observation?.isActive == true) return
        observation = scope.launch {
            supervisorScope {
                launch {
                    repository.observeSpaces().collectLatest { list ->
                        if (spaces != list) {
                            spaces = list
                            rows = ExploreRow.of(list)
                        }
                        loaded = true
                        resolve(list.flatMap { it.previewMediaIds })
                    }
                }
                launch { repository.observeAddableKinds().collect { addable = it } }
                launch {
                    people.observePeople().collectLatest { list ->
                        // The card shows the three covers the spaces snapshot already carries; the
                        // directory is only needed for names. (Cover resolution lives with the
                        // spaces pass, so a 5k-person library costs no extra catalog reads here.)
                        peopleById = list.associateBy { it.id }
                    }
                }
                launch {
                    people.observeFaceLearning().collect {
                        peopleGrouping = explorePeopleGrouping(it)
                    }
                }
            }
        }
    }

    /**
     * Stop offscreen reads, including preview resolution; user-initiated writes keep their scope.
     */
    fun stop() {
        observation?.cancel()
        observation = null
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

    /** Opens the honest explanation for a space that has no browse view yet. */
    fun explain(space: ExploreSpace) {
        explaining = space
    }

    fun dismissExplanation() {
        explaining = null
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

    /**
     * Adds a space, or opens the task that makes it possible. A setup kind is chosen first and
     * then opens its task: the space is chosen, and its card appears as soon as the task makes it
     * available. Without the add, removing People and choosing it again would open People and
     * leave Explore unchanged.
     */
    fun chooseSpace(
        kind: ExploreSpaceKind,
        onSetup: (ExploreSpaceKind) -> Unit,
        onOpen: (ExploreSpaceKind) -> Unit = {},
    ) {
        addSheetOpen = false
        if (spaces.any { it.kind == kind }) {
            onOpen(kind)
            return
        }
        when (spaceEntry(kind)) {
            SpaceEntry.Setup -> {
                add(kind)
                onSetup(kind)
            }
            SpaceEntry.AddAndOpen -> {
                add(kind)
                onOpen(kind)
            }
            SpaceEntry.AddOnly -> add(kind)
        }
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
