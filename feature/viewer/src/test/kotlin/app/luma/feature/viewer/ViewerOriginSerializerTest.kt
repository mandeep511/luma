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
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The viewer route is saved across process death. Every field that changes which photos page (the
 * full ranked query, the collection's active sort) must survive the wire, or a restored viewer
 * silently pages a different set.
 */
class ViewerOriginSerializerTest {
    private val json = Json { ignoreUnknownKeys = true }

    private fun roundTrip(origin: ViewerOrigin): ViewerOrigin =
        json.decodeFromString(
            ViewerOriginSerializer,
            json.encodeToString(ViewerOriginSerializer, origin),
        )

    @Test
    fun theFullRankedSearchIdentitySurvivesTheWire() {
        val origin =
            ViewerOrigin.Search(
                SearchQuery(
                    text = "beach dog",
                    image = ImageQuery(MediaId(42), NormBox(0.1f, 0.2f, 0.6f, 0.7f)),
                    scope =
                        SearchScope(
                            people = setOf(PersonId(7), PersonId(8)),
                            time = TimeRange(100L, 200L),
                            sources = setOf(SourceId(1)),
                            folders = setOf(FolderId(3)),
                            kinds = setOf(MediaKind.Image, MediaKind.Video),
                            favoritesOnly = true,
                            ai = AiFilter.EditedWithAi,
                            includeAiEstimates = true,
                            hasText = true,
                        ),
                    moreLike = listOf(MediaId(11)),
                    lessLike = listOf(MediaId(12)),
                )
            )
        assertEquals(origin, roundTrip(origin))
    }

    @Test
    fun everyDurableOriginKeepsItsSort() {
        val origins =
            listOf(
                ViewerOrigin.All(MediaSort.Added),
                ViewerOrigin.Folder(4, MediaSort.Modified),
                ViewerOrigin.Collection(5, MediaSort.Added),
                ViewerOrigin.Collection(6),
                ViewerOrigin.Person(7),
                ViewerOrigin.Documents,
                ViewerOrigin.Single,
            )
        origins.forEach { assertEquals(it, roundTrip(it)) }
    }
}
