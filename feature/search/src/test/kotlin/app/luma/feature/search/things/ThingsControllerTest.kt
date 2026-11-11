package app.luma.feature.search.things

import app.luma.core.data.api.ObjectCatalogRepository
import app.luma.core.model.MediaId
import app.luma.core.model.ObjectLabel
import app.luma.core.model.ThingSummary
import app.luma.feature.search.controllerScope
import app.luma.feature.search.data.PreviewLookup
import app.luma.feature.search.data.PreviewRef
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ThingsControllerTest {
    @Test
    fun listsLabelsWithCountsAndPreviewRefs() = runTest {
        val repository =
            FakeObjects(
                listOf(
                    ThingSummary("dog", 16, 412, listOf(MediaId(1), MediaId(2))),
                    ThingSummary("cat", 15, 87, listOf(MediaId(3))),
                )
            )
        val controller = ThingsController(repository, FakePreviews(), controllerScope())
        assertFalse(controller.loaded)

        controller.start()
        advanceUntilIdle()

        assertTrue(controller.loaded)
        assertEquals(listOf("dog", "cat"), controller.things.map { it.label })
        assertEquals(412, controller.things.first().photoCount)
        assertEquals("content://1", controller.things.first().previews.first().uri)
        controller.start()
        assertEquals(1, repository.subscriptions)
    }

    private class FakeObjects(private val labels: List<ThingSummary>) : ObjectCatalogRepository {
        var subscriptions = 0
            private set

        override fun observeTopLabels(limit: Int): Flow<List<ThingSummary>> {
            subscriptions++
            return flowOf(labels)
        }

        override fun observeLabels(mediaId: MediaId): Flow<List<ObjectLabel>> = flowOf(emptyList())
    }

    private class FakePreviews : PreviewLookup {
        override suspend fun resolve(id: MediaId): PreviewRef =
            PreviewRef(id, "content://${id.value}", revision = 1, orientationDegrees = 0)
    }
}
