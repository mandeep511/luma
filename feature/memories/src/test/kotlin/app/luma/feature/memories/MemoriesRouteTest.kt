package app.luma.feature.memories

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoriesRouteTest {

    @Test
    fun storyRoute_carriesTheCardBoundsWhenThereIsASourceCard() {
        val route =
            MemoriesStoryRoute(
                storyId = "on_this_day:2026-11-14",
                originLeft = 16f,
                originTop = 100f,
                originRight = 396f,
                originBottom = 575f,
            )
        assertTrue(route.hasOrigin)
    }

    @Test
    fun storyRoute_fromAllOrALink_hasNoFakeOrigin() {
        assertFalse(MemoriesStoryRoute("on_this_day:2026-11-14").hasOrigin)
    }

    @Test
    fun pageRoute_isItsOwnTask() {
        assertTrue(MemoriesRoute() != MemoriesStoryRoute("x"))
    }
}
