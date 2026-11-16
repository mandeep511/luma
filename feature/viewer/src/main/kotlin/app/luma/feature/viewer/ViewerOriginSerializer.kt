package app.luma.feature.viewer

import app.luma.core.model.AiFilter
import app.luma.core.model.FolderId
import app.luma.core.model.ImageQuery
import app.luma.core.model.MediaId
import app.luma.core.model.MediaKind
import app.luma.core.model.MediaSort
import app.luma.core.model.NormBox
import app.luma.core.model.PersonId
import app.luma.core.model.SearchQuery
import app.luma.core.model.SearchScope
import app.luma.core.model.SourceId
import app.luma.core.model.TimeRange
import app.luma.core.model.ViewerOrigin
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/** Keeps serialization out of the pure domain module while restoring exact task identity. */
object ViewerOriginSerializer : KSerializer<ViewerOrigin> {
    @Serializable
    private data class Wire(
        val kind: String,
        val id: Long = 0,
        val sort: Int = 0,
        val search: WireSearch? = null,
    )

    /**
     * The full ranked-query identity: text and example image/region, every scope filter the grid
     * applied, and the example refinements. Two searches that would produce different results have
     * different wires; the viewer never guesses an order from the catalog.
     */
    @Serializable
    private data class WireSearch(
        val text: String? = null,
        val imageId: Long? = null,
        val left: Float? = null,
        val top: Float? = null,
        val right: Float? = null,
        val bottom: Float? = null,
        val people: List<Long> = emptyList(),
        val from: Long? = null,
        val to: Long? = null,
        val sources: List<Long> = emptyList(),
        val folders: List<Long> = emptyList(),
        val kinds: List<Int> = emptyList(),
        val favorites: Boolean = false,
        val ai: Int? = null,
        val estimates: Boolean = false,
        val hasText: Boolean = false,
        val moreLike: List<Long> = emptyList(),
        val lessLike: List<Long> = emptyList(),
    )

    override val descriptor: SerialDescriptor = Wire.serializer().descriptor

    override fun serialize(encoder: Encoder, value: ViewerOrigin) {
        val wire =
            when (value) {
                is ViewerOrigin.All -> Wire("all", sort = value.sort.ordinal)
                is ViewerOrigin.Folder -> Wire("folder", value.id, value.sort.ordinal)
                is ViewerOrigin.Collection -> Wire("collection", value.id, value.sort.ordinal)
                is ViewerOrigin.Person -> Wire("person", value.id)
                ViewerOrigin.Documents -> Wire("documents")
                is ViewerOrigin.Locked -> Wire("locked", sort = value.sort.ordinal)
                is ViewerOrigin.Search -> Wire("search", search = value.query.toWire())
                ViewerOrigin.Single -> Wire("single")
            }
        encoder.encodeSerializableValue(Wire.serializer(), wire)
    }

    override fun deserialize(decoder: Decoder): ViewerOrigin {
        val wire = decoder.decodeSerializableValue(Wire.serializer())
        val sort =
            MediaSort.entries.getOrNull(wire.sort)
                ?: throw SerializationException("Unknown viewer sort")
        return when (wire.kind) {
            "all" -> ViewerOrigin.All(sort)
            "folder" -> ViewerOrigin.Folder(wire.id, sort)
            "collection" -> ViewerOrigin.Collection(wire.id, sort)
            "person" -> ViewerOrigin.Person(wire.id)
            "documents" -> ViewerOrigin.Documents
            "locked" -> ViewerOrigin.Locked(sort)
            "search" ->
                ViewerOrigin.Search(
                    wire.search?.toQuery()
                        ?: throw SerializationException("Missing search identity")
                )
            "single" -> ViewerOrigin.Single
            else -> throw SerializationException("Unknown viewer origin")
        }
    }

    private fun SearchQuery.toWire(): WireSearch {
        val region = image?.region
        return WireSearch(
            text = text,
            imageId = image?.mediaId?.value,
            left = region?.left,
            top = region?.top,
            right = region?.right,
            bottom = region?.bottom,
            people = scope.people.map { it.value },
            from = scope.time?.fromMillis,
            to = scope.time?.toMillis,
            sources = scope.sources.map { it.value },
            folders = scope.folders.map { it.value },
            kinds = scope.kinds.map { it.ordinal },
            favorites = scope.favoritesOnly,
            ai = scope.ai?.ordinal,
            estimates = scope.includeAiEstimates,
            hasText = scope.hasText,
            moreLike = moreLike.map { it.value },
            lessLike = lessLike.map { it.value },
        )
    }

    private fun WireSearch.toQuery(): SearchQuery {
        val region =
            if (left != null && top != null && right != null && bottom != null)
                NormBox(left, top, right, bottom)
            else null
        return SearchQuery(
            text = text,
            image = imageId?.let { ImageQuery(MediaId(it), region) },
            scope =
                SearchScope(
                    people = people.map { PersonId(it) }.toSet(),
                    time = if (from != null || to != null) TimeRange(from, to) else null,
                    sources = sources.map { SourceId(it) }.toSet(),
                    folders = folders.map { FolderId(it) }.toSet(),
                    kinds = kinds.mapNotNull { MediaKind.entries.getOrNull(it) }.toSet(),
                    favoritesOnly = favorites,
                    ai = ai?.let { AiFilter.entries.getOrNull(it) },
                    includeAiEstimates = estimates,
                    hasText = hasText,
                ),
            moreLike = moreLike.map { MediaId(it) },
            lessLike = lessLike.map { MediaId(it) },
        )
    }
}
