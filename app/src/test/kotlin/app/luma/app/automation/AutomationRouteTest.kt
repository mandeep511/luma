package app.luma.app.automation

import app.luma.core.model.MediaSort
import app.luma.core.model.ViewerOrigin
import app.luma.feature.all.AllRoute
import app.luma.feature.all.create.CollageRoute
import app.luma.feature.folders.CollectionRoute
import app.luma.feature.folders.FolderDetailRoute
import app.luma.feature.folders.FoldersRoute
import app.luma.feature.folders.FoldersScope
import app.luma.feature.memories.MemoriesStoryRoute
import app.luma.feature.people.PersonRoute
import app.luma.feature.search.SearchQueryRoute
import app.luma.feature.settings.SettingsRoute
import app.luma.feature.viewer.ViewerRoute
import app.luma.feature.wardrobe.OutfitBuilderRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AutomationRouteTest {
    @Test
    fun parsesTheUrlAndPathSpellings() {
        assertEquals(AutomationRouteSpec("all"), AutomationRouteSpec.parse("all"))
        assertEquals(AutomationRouteSpec("all"), AutomationRouteSpec.parse("luma://all"))
        assertEquals(AutomationRouteSpec("all"), AutomationRouteSpec.parse("luma://open/all"))
        assertEquals(
            AutomationRouteSpec("viewer", mapOf("id" to "42", "origin" to "all")),
            AutomationRouteSpec.parse("luma://viewer/42?origin=all"),
        )
        assertEquals(
            AutomationRouteSpec("viewer", mapOf("id" to "42", "details" to "true")),
            AutomationRouteSpec.parse("viewer/42/details"),
        )
    }

    @Test
    fun settingsSupportsBothDeepLinkAndPathForms() {
        assertEquals(
            AutomationRouteSpec(
                "settings",
                mapOf("highlight" to "ai.faces", "from" to "Cli"),
            ),
            AutomationRouteSpec.parse("settings?highlight=ai.faces&from=Cli"),
        )
        assertEquals(
            AutomationRouteSpec("settings", mapOf("highlight" to "ai.faces")),
            AutomationRouteSpec.parse("luma://settings/ai.faces"),
        )
    }

    @Test
    fun decodesPercentEncodedArguments() {
        val spec = AutomationRouteSpec.parse("search?q=dog%20on%20a%20beach")
        assertEquals("dog on a beach", spec.arg("q"))
        assertEquals("search?q=dog+on+a+beach", spec.canonical)
    }

    @Test
    fun resolvesRootsAndChildTasks() {
        assertEquals(AllRoute, AutomationRoutes.resolve(AutomationRouteSpec("all")))
        assertEquals(
            FoldersRoute(FoldersScope.Collections),
            AutomationRoutes.resolve(AutomationRouteSpec("folders", mapOf("scope" to "collections"))),
        )
        assertEquals(
            FolderDetailRoute(12),
            AutomationRoutes.resolve(AutomationRouteSpec("folder", mapOf("id" to "12"))),
        )
        assertEquals(
            CollectionRoute(7),
            AutomationRoutes.resolve(AutomationRouteSpec("collection", mapOf("id" to "7"))),
        )
        assertEquals(
            PersonRoute(3),
            AutomationRoutes.resolve(AutomationRouteSpec("person", mapOf("id" to "3"))),
        )
        assertEquals(
            CollageRoute(listOf(1, 2, 3)),
            AutomationRoutes.resolve(AutomationRouteSpec("collage", mapOf("ids" to "1,2,3"))),
        )
        assertEquals(
            OutfitBuilderRoute(null, listOf(4, 5)),
            AutomationRoutes.resolve(AutomationRouteSpec("outfit-builder", mapOf("items" to "4,5"))),
        )
        assertEquals(
            MemoriesStoryRoute("trip-2025"),
            AutomationRoutes.resolve(
                AutomationRouteSpec("memories-story", mapOf("id" to "trip-2025"))
            ),
        )
        assertEquals(
            SearchQueryRoute("beach"),
            AutomationRoutes.resolve(AutomationRouteSpec("search", mapOf("q" to "beach"))),
        )
    }

    @Test
    fun viewerOriginCarriesTheBrowsingContext() {
        assertEquals(
            ViewerRoute(42, origin = ViewerOrigin.All(MediaSort.Added)),
            AutomationRoutes.resolve(
                AutomationRouteSpec("viewer", mapOf("id" to "42", "origin" to "all", "sort" to "added"))
            ),
        )
        assertEquals(
            ViewerRoute(42, origin = ViewerOrigin.Folder(5)),
            AutomationRoutes.resolve(
                AutomationRouteSpec("viewer", mapOf("id" to "42", "origin" to "folder:5"))
            ),
        )
        assertEquals(
            ViewerRoute(42, origin = ViewerOrigin.Collection(6)),
            AutomationRoutes.resolve(
                AutomationRouteSpec("viewer", mapOf("id" to "42", "origin" to "collection:6"))
            ),
        )
        assertEquals(
            ViewerRoute(42, origin = ViewerOrigin.Person(7)),
            AutomationRoutes.resolve(
                AutomationRouteSpec("viewer", mapOf("id" to "42", "origin" to "person:7"))
            ),
        )
        assertEquals(
            ViewerRoute(42, origin = ViewerOrigin.Single),
            AutomationRoutes.resolve(
                AutomationRouteSpec("viewer", mapOf("id" to "42", "origin" to "single"))
            ),
        )
        assertEquals(
            ViewerRoute(42, details = true, origin = ViewerOrigin.All()),
            AutomationRoutes.resolve(
                AutomationRouteSpec("viewer", mapOf("id" to "42", "details" to "true"))
            ),
        )
    }

    @Test
    fun settingsRouteCarriesHighlightFromAndApply() {
        assertEquals(
            SettingsRoute(highlightKey = "ai.faces", from = "Cli", applyChange = "ai.charging_only=true"),
            AutomationRoutes.resolve(
                AutomationRouteSpec(
                    "settings",
                    mapOf(
                        "highlight" to "ai.faces",
                        "from" to "Cli",
                        "apply" to "ai.charging_only=true",
                    ),
                )
            ),
        )
    }

    @Test
    fun describeIsAStableCanonicalRoundTrip() {
        val viewer =
            ViewerRoute(42, details = true, origin = ViewerOrigin.Folder(5), selecting = true)
        val described = AutomationRoutes.describe(viewer)
        assertEquals("viewer", described.screen)
        assertEquals("folder:5", described.arg("origin"))
        assertEquals("true", described.arg("details"))
        assertEquals("true", described.arg("selecting"))
        assertEquals(
            ViewerRoute(42, details = true, origin = ViewerOrigin.Folder(5), selecting = true),
            AutomationRoutes.resolve(described),
        )

        val settings = SettingsRoute(highlightKey = "ai.faces", from = "Automation")
        assertEquals("settings?from=Automation&highlight=ai.faces", AutomationRoutes.describe(settings).canonical)
        assertEquals(settings, AutomationRoutes.resolve(AutomationRoutes.describe(settings)))
    }

    @Test
    fun unknownScreensFailWithTheAcceptedVocabulary() {
        val error = runCatching {
            AutomationRoutes.resolve(AutomationRouteSpec("nonsense"))
        }
            .exceptionOrNull()
        assertTrue(error is IllegalArgumentException)
        assertTrue(error!!.message!!.contains("known:"))
    }

    @Test
    fun foldersAndCollectionsAcceptTheirNaturalPluralSpelling() {
        assertEquals(
            FolderDetailRoute(12),
            AutomationRoutes.resolve(AutomationRouteSpec("folders", mapOf("id" to "12"))),
        )
        assertEquals(
            CollectionRoute(9),
            AutomationRoutes.resolve(AutomationRouteSpec("collections", mapOf("id" to "9"))),
        )
    }
}
