package app.luma.feature.search.data

import app.luma.core.common.LumaError
import app.luma.core.common.Outcome
import app.luma.core.data.api.ExploreRepository
import app.luma.core.model.ExploreSpace
import app.luma.core.model.ExploreSpaceKind
import app.luma.core.model.MediaId
import app.luma.core.model.PersonId
import app.luma.core.model.SpaceId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * In-memory [ExploreRepository] with the mock 05 set pinned (People, Wardrobe, Documents,
 * Collections). Order and pins persist for the process only.
 */
internal class FakeExploreRepository(initial: List<ExploreSpace> = defaultSpaces()) :
    ExploreRepository {
    private val spaces = MutableStateFlow(sorted(initial))

    override fun observeSpaces(): Flow<List<ExploreSpace>> = spaces

    override fun observeAddableKinds(): Flow<List<ExploreSpaceKind>> =
        spaces
            .map { list ->
                val present = list.map { it.kind }.toSet()
                ADDABLE.filter { it !in present || it == ExploreSpaceKind.LiveCollection }
            }
            .distinctUntilChanged()

    override suspend fun addSpace(kind: ExploreSpaceKind): Outcome<SpaceId> {
        val current = spaces.value
        val id = SpaceId("${kind.name.lowercase()}-${current.size}")
        val order = (current.filter { it.pinned }.maxOfOrNull { it.order } ?: -1) + 1
        spaces.value = sorted(current + space(id.value, kind, null, true, order))
        return Outcome.Success(id)
    }

    override suspend fun removeSpace(id: SpaceId): Outcome<Unit> {
        val current = spaces.value
        if (current.none { it.id == id }) return Outcome.Failure(LumaError.NotFound)
        spaces.value = current.filter { it.id != id }
        return Outcome.Success(Unit)
    }

    override suspend fun setPinned(id: SpaceId, pinned: Boolean): Outcome<Unit> {
        val current = spaces.value
        val order = (current.filter { it.pinned }.maxOfOrNull { it.order } ?: -1) + 1
        spaces.value =
            sorted(current.map { if (it.id == id) it.copy(pinned = pinned, order = order) else it })
        return Outcome.Success(Unit)
    }

    override suspend fun reorder(ordered: List<SpaceId>): Outcome<Unit> {
        val index = ordered.withIndex().associate { (i, id) -> id to i }
        spaces.value =
            sorted(spaces.value.map { s -> index[s.id]?.let { s.copy(order = it) } ?: s })
        return Outcome.Success(Unit)
    }

    companion object {
        private val ADDABLE =
            listOf(
                ExploreSpaceKind.People,
                ExploreSpaceKind.Wardrobe,
                ExploreSpaceKind.Documents,
                ExploreSpaceKind.Things,
                ExploreSpaceKind.Collections,
                ExploreSpaceKind.LiveCollection,
                ExploreSpaceKind.Cleanup,
                ExploreSpaceKind.Places,
            )

        private fun sorted(list: List<ExploreSpace>): List<ExploreSpace> =
            list.sortedWith(compareBy<ExploreSpace>({ !it.pinned }, { it.order }))

        private fun ids(vararg tag: String): List<MediaId> =
            SampleLibrary.items
                .filter { item -> tag.any { it in item.tags } }
                .take(4)
                .map {
                    MediaId(it.id)
                }

        private fun space(
            id: String,
            kind: ExploreSpaceKind,
            subtitle: String?,
            pinned: Boolean,
            order: Int,
        ): ExploreSpace =
            ExploreSpace(
                id = SpaceId(id),
                kind = kind,
                title = kind.name,
                subtitle = subtitle,
                pinned = pinned,
                order = order,
                previewMediaIds =
                    when (kind) {
                        ExploreSpaceKind.Wardrobe -> ids("shirt").take(3)
                        ExploreSpaceKind.Documents -> ids("document", "receipt", "screenshot")
                        ExploreSpaceKind.Collections -> ids("beach", "boat", "food")
                        ExploreSpaceKind.Things -> ids("dog", "boat", "cake")
                        ExploreSpaceKind.Places -> ids("city", "mountain")
                        else -> ids("beach")
                    },
                previewPeople =
                    if (kind == ExploreSpaceKind.People)
                        SampleLibrary.names.keys.map { PersonId(it) }
                    else emptyList(),
                count = null,
                collectionId = null,
            )

        fun defaultSpaces(): List<ExploreSpace> =
            listOf(
                space("people", ExploreSpaceKind.People, null, true, 0),
                space("wardrobe", ExploreSpaceKind.Wardrobe, "Items and outfits", true, 1),
                space("documents", ExploreSpaceKind.Documents, "Tickets, IDs and more", true, 2),
                space(
                    "collections",
                    ExploreSpaceKind.Collections,
                    "Trips, occasions and more",
                    true,
                    3,
                ),
            )
    }
}
