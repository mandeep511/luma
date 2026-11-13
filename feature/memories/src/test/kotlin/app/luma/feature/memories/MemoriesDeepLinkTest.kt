package app.luma.feature.memories

import app.luma.core.model.MemoryNotification
import app.luma.core.model.MemoryType
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoriesDeepLinkTest {

    @Test
    fun parsesPageStoryAndPerson() {
        assertEquals(MemoriesLink.Page, MemoriesDeepLinks.parse("gallery://memories"))
        assertEquals(MemoriesLink.Page, MemoriesDeepLinks.parse("gallery://memories/"))
        assertEquals(
            MemoriesLink.Story("on_this_day:2026-11-14"),
            MemoriesDeepLinks.parse("gallery://memories/story/on_this_day%3A2026-11-14"),
        )
        assertEquals(
            MemoriesLink.Person(7),
            MemoriesDeepLinks.parse("gallery://memories/person/7"),
        )
    }

    @Test
    fun rejectsForeignOrMalformedLinks() {
        assertNull(MemoriesDeepLinks.parse(null))
        assertNull(MemoriesDeepLinks.parse(""))
        assertNull(MemoriesDeepLinks.parse("https://memories"))
        assertNull(MemoriesDeepLinks.parse("gallery://elsewhere"))
        assertNull(MemoriesDeepLinks.parse("gallery://memories/nope"))
        assertNull(MemoriesDeepLinks.parse("gallery://memories/story/"))
        assertNull(MemoriesDeepLinks.parse("gallery://memories/person/notanumber"))
    }

    @Test
    fun readyStoryResolvesToItsRoute() = runTest {
        val repo = FakeMemoriesRepository()
        repo.notification =
            MemoryNotification.Ready(
                card = MemoryFixtures.card(),
                neutralTitle = "A memory from 2021",
                items = MemoryFixtures.story().items,
            )
        val target =
            MemoriesDeepLinks.resolve(
                MemoriesLink.Story("on_this_day:2026-11-14"),
                repo,
            )
        assertEquals(MemoriesLinkTarget.Story("on_this_day:2026-11-14"), target)
        assertEquals(
            listOf("MemoriesRoute", "MemoriesStoryRoute"),
            MemoriesDeepLinks.routesFor(target).map { it::class.simpleName },
        )
    }

    @Test
    fun suppressedExpiredAndMissingStoryFallBackToTheNeutralPage() = runTest {
        val repo =
            FakeMemoriesRepository().apply {
                notification =
                    MemoryNotification.Suppressed(app.luma.core.model.MemorySuppression.DateHidden)
            }
        assertEquals(
            MemoriesLinkTarget.Neutral,
            MemoriesDeepLinks.resolve(MemoriesLink.Story("hidden"), repo),
        )
        repo.notification = MemoryNotification.Expired
        assertEquals(
            MemoriesLinkTarget.Neutral,
            MemoriesDeepLinks.resolve(MemoriesLink.Story("old"), repo),
        )
        repo.notification = MemoryNotification.NotFound
        assertEquals(
            MemoriesLinkTarget.Neutral,
            MemoriesDeepLinks.resolve(MemoriesLink.Story("gone"), repo),
        )
        val routes = MemoriesDeepLinks.routesFor(MemoriesLinkTarget.Neutral)
        assertEquals(1, routes.size)
        assertTrue((routes.single() as MemoriesRoute).notice)
    }

    @Test
    fun personLinkResolvesOnlyWhenTheChronologyStillExists() = runTest {
        val repo = FakeMemoriesRepository()
        repo.storyFlow.value =
            MemoryFixtures.story(
                card =
                    MemoryFixtures.card(
                        id = "person:7",
                        type = MemoryType.PersonOverYears,
                        title = "Asha",
                        anchorYear = null,
                    )
            )
        assertEquals(
            MemoriesLinkTarget.Person("person:7"),
            MemoriesDeepLinks.resolve(MemoriesLink.Person(7), repo),
        )
        repo.storyFlow.value = null
        assertEquals(
            MemoriesLinkTarget.Neutral,
            MemoriesDeepLinks.resolve(MemoriesLink.Person(7), repo),
        )
    }

    @Test
    fun pageLinkOpensThePage() = runTest {
        val repo = FakeMemoriesRepository()
        val target = MemoriesDeepLinks.resolve(MemoriesLink.Page, repo)
        assertEquals(MemoriesLinkTarget.Page, target)
        assertEquals(
            listOf("MemoriesRoute"),
            MemoriesDeepLinks.routesFor(target).map { it::class.simpleName },
        )
    }

    @Test
    fun notificationTapReusesTheStoryResolver() = runTest {
        val repo = FakeMemoriesRepository()
        repo.notification =
            MemoryNotification.Ready(
                card = MemoryFixtures.card(),
                neutralTitle = "A memory from 2021",
                items = MemoryFixtures.story().items,
            )
        assertEquals(
            MemoriesLinkTarget.Story("on_this_day:2026-11-14"),
            MemoriesDeepLinks.resolveNotificationTap("on_this_day:2026-11-14", repo),
        )
        repo.notification =
            MemoryNotification.Suppressed(app.luma.core.model.MemorySuppression.Dismissed)
        assertEquals(
            MemoriesLinkTarget.Neutral,
            MemoriesDeepLinks.resolveNotificationTap("on_this_day:2026-11-14", repo),
        )
    }
}
