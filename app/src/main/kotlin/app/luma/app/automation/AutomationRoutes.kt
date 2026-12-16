package app.luma.app.automation

import androidx.navigation3.runtime.NavKey
import app.luma.core.common.automation.AutomationScreen
import app.luma.core.model.MediaSort
import app.luma.core.model.SearchQuery
import app.luma.core.model.ViewerOrigin
import app.luma.feature.all.AllRoute
import app.luma.feature.all.LockedRoute
import app.luma.feature.all.create.CollageRoute
import app.luma.feature.diagnostics.DiagnosticsRoute
import app.luma.feature.editor.EditorRoute
import app.luma.feature.editor.VideoEditorRoute
import app.luma.feature.folders.CollectionRoute
import app.luma.feature.folders.FolderDetailRoute
import app.luma.feature.folders.FoldersRoute
import app.luma.feature.folders.FoldersScope
import app.luma.feature.folders.RecentlyDeletedRoute
import app.luma.feature.folders.SourcesRoute
import app.luma.feature.memories.MemoriesPersonRoute
import app.luma.feature.memories.MemoriesRoute
import app.luma.feature.memories.MemoriesStoryRoute
import app.luma.feature.onboarding.privacy.PrivacyRoute
import app.luma.feature.people.PeopleRoute
import app.luma.feature.people.PeopleTagRoute
import app.luma.feature.people.PersonRoute
import app.luma.feature.search.DocumentsRoute
import app.luma.feature.search.ExploreRoute
import app.luma.feature.search.FindSimilarRoute
import app.luma.feature.search.SearchQueryRoute
import app.luma.feature.search.SearchRoute
import app.luma.feature.search.ThingsRoute
import app.luma.feature.settings.SettingsRoute
import app.luma.feature.viewer.ViewerRoute
import app.luma.feature.wardrobe.OutfitBuilderRoute
import app.luma.feature.wardrobe.OutfitRoute
import app.luma.feature.wardrobe.ReferencePickerRoute
import app.luma.feature.wardrobe.TripCapsuleRoute
import app.luma.feature.wardrobe.WardrobeItemRoute
import app.luma.feature.wardrobe.WardrobeReviewRoute
import app.luma.feature.wardrobe.WardrobeRoute
import app.luma.feature.wardrobe.WardrobeSetupRoute
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * A route expressed as data: the stable [screen] id plus string [args].
 *
 * Accepts both the CLI/JSON form and a URL-shaped route (`viewer/42?origin=folder:7`). The canonical
 * string returned by [canonical] is exactly what `state` reports and what `manifest` advertises.
 */
data class AutomationRouteSpec(val screen: String, val args: Map<String, String> = emptyMap()) {
    fun arg(name: String): String? = args[name]?.takeIf { it.isNotBlank() }

    fun longArg(name: String, required: Boolean = true): Long? {
        val raw = arg(name) ?: run {
            require(!required) { "missing '$name' for '$screen'" }
            return null
        }
        return raw.toLongOrNull() ?: throw IllegalArgumentException("'$name' must be a number")
    }

    fun boolArg(name: String): Boolean =
        when (arg(name)?.lowercase()) {
            "1",
            "true",
            "yes",
            "on" -> true
            else -> false
        }

    fun longListArg(name: String): List<Long> =
        arg(name)
            ?.split(',', ' ', '+')
            ?.mapNotNull { it.trim().toLongOrNull() }
            .orEmpty()

    val canonical: String
        get() {
            if (args.isEmpty()) return screen
            val query =
                args.entries
                    .sortedBy { it.key }
                    .joinToString("&") { (k, v) ->
                        "${encode(k)}=${encode(v)}"
                    }
            return "$screen?$query"
        }

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")

    companion object {
        /**
         * Parses `screen[/segments][?k=v]`, optionally prefixed with `luma://` and/or `open/`.
         * A bare trailing numeric segment is the screen's primary id (`viewer/42`).
         */
        fun parse(raw: String): AutomationRouteSpec {
            var text = raw.trim()
            require(text.isNotEmpty()) { "empty route" }
            val lowered = text.lowercase()
            if (lowered.startsWith("luma://")) {
                text = text.substring("luma://".length)
                // luma://open/viewer/42 and luma://go?route=viewer/42 are supported spellings.
                if (text.startsWith("open/")) text = text.substring("open/".length)
            }
            val queryAt = text.indexOf('?')
            val path = if (queryAt >= 0) text.substring(0, queryAt) else text
            val query = if (queryAt >= 0) text.substring(queryAt + 1) else ""
            val segments = path.split('/').filter { it.isNotBlank() }.map(::decode)
            require(segments.isNotEmpty()) { "route has no screen" }
            val args = LinkedHashMap<String, String>()
            if (query.isNotBlank()) {
                query.split('&').forEach { pair ->
                    if (pair.isBlank()) return@forEach
                    val eq = pair.indexOf('=')
                    val key = decode(if (eq >= 0) pair.substring(0, eq) else pair)
                    val value = if (eq >= 0) decode(pair.substring(eq + 1)) else ""
                    if (value.isNotBlank()) args[key] = value
                }
            }
            if (args["route"] != null) return parse(args.getValue("route"))
            val screen = normalizeScreen(segments.first())
            val rest = segments.drop(1)
            when {
                rest.isEmpty() -> Unit
                screen == AutomationScreen.SETTINGS -> args["highlight"] = rest.joinToString("/")
                else -> args.putIfAbsent("id", rest.first())
            }
            // The viewer's `/details` suffix is a document-style flag, not part of the id.
            if (screen == AutomationScreen.VIEWER && rest.size > 1 && rest[1] == "details") {
                args["details"] = "true"
            }
            return AutomationRouteSpec(screen, args)
        }

        private fun decode(value: String): String = runCatching {
            URLDecoder.decode(value, "UTF-8")
        }
            .getOrDefault(value)

        private fun normalizeScreen(value: String): String =
            when (value.lowercase()) {
                "recentlydeleted",
                "recently_deleted",
                "trash" -> AutomationScreen.RECENTLY_DELETED
                "recents" -> AutomationScreen.ALL
                "findSimilar".lowercase() -> AutomationScreen.FIND_SIMILAR
                "tagface".lowercase() -> AutomationScreen.TAG_FACE
                "setup" -> AutomationScreen.WARDROBE_SETUP
                "collections" -> AutomationScreen.COLLECTION
                "outfits" -> AutomationScreen.OUTFIT
                "wardrobe-items" -> AutomationScreen.WARDROBE_ITEM
                else -> value.lowercase()
            }
    }
}

/**
 * Translates the stable route vocabulary into the app's typed Navigation 3 keys, and back.
 *
 * Only `:app` may know every feature route, which is why this lives here. Unknown screens fail with
 * a message that names the accepted ids rather than silently doing nothing.
 */
object AutomationRoutes {
    val screens: List<String> =
        listOf(
            AutomationScreen.ALL,
            AutomationScreen.LOCKED,
            AutomationScreen.FOLDERS,
            AutomationScreen.FOLDER,
            AutomationScreen.COLLECTION,
            AutomationScreen.EXPLORE,
            AutomationScreen.SEARCH,
            AutomationScreen.FIND_SIMILAR,
            AutomationScreen.DOCUMENTS,
            AutomationScreen.THINGS,
            AutomationScreen.PEOPLE,
            AutomationScreen.PERSON,
            AutomationScreen.TAG_FACE,
            AutomationScreen.VIEWER,
            AutomationScreen.EDITOR,
            AutomationScreen.VIDEO_EDITOR,
            AutomationScreen.COLLAGE,
            AutomationScreen.MEMORIES,
            AutomationScreen.MEMORIES_PERSON,
            AutomationScreen.MEMORIES_STORY,
            AutomationScreen.WARDROBE,
            AutomationScreen.WARDROBE_SETUP,
            AutomationScreen.WARDROBE_REVIEW,
            AutomationScreen.WARDROBE_ITEM,
            AutomationScreen.OUTFIT,
            AutomationScreen.OUTFIT_BUILDER,
            AutomationScreen.REFERENCE_PICKER,
            AutomationScreen.TRIP_CAPSULE,
            AutomationScreen.SETTINGS,
            AutomationScreen.DIAGNOSTICS,
            AutomationScreen.RECENTLY_DELETED,
            AutomationScreen.SOURCES,
            AutomationScreen.PRIVACY,
        )

    fun resolve(spec: AutomationRouteSpec): NavKey =
        when (spec.screen) {
            AutomationScreen.ALL -> AllRoute
            AutomationScreen.LOCKED -> LockedRoute
            AutomationScreen.FOLDERS ->
                if (spec.arg("id") != null) FolderDetailRoute(spec.longArg("id")!!)
                else
                    FoldersRoute(
                        when (spec.arg("scope")?.lowercase()) {
                            "collections" -> FoldersScope.Collections
                            else -> FoldersScope.Folders
                        }
                    )
            AutomationScreen.FOLDER ->
                FolderDetailRoute(spec.longArg("id") ?: spec.longArg("folderId")!!)
            AutomationScreen.COLLECTION,
            "collections" ->
                CollectionRoute(spec.longArg("id") ?: spec.longArg("collectionId")!!)
            AutomationScreen.EXPLORE -> ExploreRoute
            AutomationScreen.SEARCH -> {
                val text = spec.arg("q") ?: spec.arg("text")
                if (text != null) SearchQueryRoute(text) else SearchRoute
            }
            AutomationScreen.FIND_SIMILAR -> FindSimilarRoute(spec.longArg("id") ?: spec.longArg("mediaId")!!)
            AutomationScreen.DOCUMENTS -> DocumentsRoute
            AutomationScreen.THINGS -> ThingsRoute
            AutomationScreen.PEOPLE -> PeopleRoute
            AutomationScreen.PERSON -> PersonRoute(spec.longArg("id") ?: spec.longArg("personId")!!)
            AutomationScreen.TAG_FACE -> PeopleTagRoute(spec.longArg("id") ?: spec.longArg("mediaId")!!)
            AutomationScreen.VIEWER ->
                ViewerRoute(
                    mediaId = spec.longArg("id") ?: spec.longArg("mediaId")!!,
                    details = spec.boolArg("details"),
                    origin = viewerOrigin(spec),
                    selecting = spec.boolArg("selecting"),
                )
            AutomationScreen.EDITOR -> EditorRoute(spec.longArg("id") ?: spec.longArg("mediaId")!!)
            AutomationScreen.VIDEO_EDITOR ->
                VideoEditorRoute(spec.longArg("id") ?: spec.longArg("mediaId")!!)
            AutomationScreen.COLLAGE -> CollageRoute(spec.longListArg("ids").also {
                require(it.size >= 2) { "collage needs at least two ids: ids=1,2" }
            })
            AutomationScreen.MEMORIES -> MemoriesRoute(notice = spec.boolArg("notice"))
            AutomationScreen.MEMORIES_PERSON ->
                MemoriesPersonRoute(spec.arg("id") ?: spec.arg("storyId")!!)
            AutomationScreen.MEMORIES_STORY ->
                MemoriesStoryRoute(storyId = spec.arg("id") ?: spec.arg("storyId")!!)
            AutomationScreen.WARDROBE -> WardrobeRoute
            AutomationScreen.WARDROBE_SETUP -> WardrobeSetupRoute
            AutomationScreen.WARDROBE_REVIEW -> WardrobeReviewRoute
            AutomationScreen.WARDROBE_ITEM -> WardrobeItemRoute(spec.longArg("id") ?: spec.longArg("itemId")!!)
            AutomationScreen.OUTFIT ->
                OutfitRoute(
                    spec.longArg("id") ?: spec.longArg("outfitId")!!,
                    showPreview = spec.boolArg("preview"),
                )
            AutomationScreen.OUTFIT_BUILDER ->
                OutfitBuilderRoute(
                    outfitId = spec.longArg("id", required = false),
                    itemIds = spec.longListArg("items"),
                )
            AutomationScreen.REFERENCE_PICKER ->
                ReferencePickerRoute(
                    slot = spec.arg("slot"),
                    camera = spec.boolArg("camera"),
                )
            AutomationScreen.TRIP_CAPSULE -> TripCapsuleRoute(spec.longListArg("outfits"))
            AutomationScreen.SETTINGS ->
                SettingsRoute(
                    highlightKey = spec.arg("highlight") ?: spec.arg("setting"),
                    from = spec.arg("from") ?: "Automation",
                    applyChange = spec.arg("apply"),
                )
            AutomationScreen.DIAGNOSTICS -> DiagnosticsRoute
            AutomationScreen.RECENTLY_DELETED -> RecentlyDeletedRoute
            AutomationScreen.SOURCES -> SourcesRoute
            AutomationScreen.PRIVACY -> PrivacyRoute
            else -> throw IllegalArgumentException(
                "unknown screen '${spec.screen}'; known: ${screens.joinToString(", ")}"
            )
        }

    fun describe(key: NavKey): AutomationRouteSpec =
        when (key) {
            AllRoute -> AutomationRouteSpec(AutomationScreen.ALL)
            LockedRoute -> AutomationRouteSpec(AutomationScreen.LOCKED)
            is FoldersRoute ->
                AutomationRouteSpec(
                    AutomationScreen.FOLDERS,
                    if (key.initialScope == FoldersScope.Collections)
                        mapOf("scope" to "collections")
                    else emptyMap(),
                )
            is FolderDetailRoute -> AutomationRouteSpec(AutomationScreen.FOLDER, mapOf("id" to "${key.folderId}"))
            is CollectionRoute ->
                AutomationRouteSpec(AutomationScreen.COLLECTION, mapOf("id" to "${key.collectionId}"))
            ExploreRoute -> AutomationRouteSpec(AutomationScreen.EXPLORE)
            is SearchQueryRoute -> AutomationRouteSpec(AutomationScreen.SEARCH, mapOf("q" to key.text))
            SearchRoute -> AutomationRouteSpec(AutomationScreen.SEARCH)
            is FindSimilarRoute -> AutomationRouteSpec(AutomationScreen.FIND_SIMILAR, mapOf("id" to "${key.mediaId}"))
            DocumentsRoute -> AutomationRouteSpec(AutomationScreen.DOCUMENTS)
            ThingsRoute -> AutomationRouteSpec(AutomationScreen.THINGS)
            PeopleRoute -> AutomationRouteSpec(AutomationScreen.PEOPLE)
            is PersonRoute -> AutomationRouteSpec(AutomationScreen.PERSON, mapOf("id" to "${key.personId}"))
            is PeopleTagRoute -> AutomationRouteSpec(AutomationScreen.TAG_FACE, mapOf("id" to "${key.mediaId}"))
            is ViewerRoute ->
                AutomationRouteSpec(
                    AutomationScreen.VIEWER,
                    buildMap {
                        put("id", "${key.mediaId}")
                        put("origin", originToken(key.origin))
                        if (key.details) put("details", "true")
                        if (key.selecting) put("selecting", "true")
                    },
                )
            is EditorRoute -> AutomationRouteSpec(AutomationScreen.EDITOR, mapOf("id" to "${key.mediaId}"))
            is VideoEditorRoute ->
                AutomationRouteSpec(AutomationScreen.VIDEO_EDITOR, mapOf("id" to "${key.mediaId}"))
            is CollageRoute -> AutomationRouteSpec(AutomationScreen.COLLAGE, mapOf("ids" to key.ids.joinToString(",")))
            is MemoriesRoute -> AutomationRouteSpec(AutomationScreen.MEMORIES)
            is MemoriesPersonRoute ->
                AutomationRouteSpec(AutomationScreen.MEMORIES_PERSON, mapOf("id" to key.storyId))
            is MemoriesStoryRoute ->
                AutomationRouteSpec(AutomationScreen.MEMORIES_STORY, mapOf("id" to key.storyId))
            WardrobeRoute -> AutomationRouteSpec(AutomationScreen.WARDROBE)
            WardrobeSetupRoute -> AutomationRouteSpec(AutomationScreen.WARDROBE_SETUP)
            WardrobeReviewRoute -> AutomationRouteSpec(AutomationScreen.WARDROBE_REVIEW)
            is WardrobeItemRoute -> AutomationRouteSpec(AutomationScreen.WARDROBE_ITEM, mapOf("id" to "${key.itemId}"))
            is OutfitRoute ->
                AutomationRouteSpec(
                    AutomationScreen.OUTFIT,
                    buildMap {
                        put("id", "${key.outfitId}")
                        if (key.showPreview) put("preview", "true")
                    },
                )
            is OutfitBuilderRoute ->
                AutomationRouteSpec(
                    AutomationScreen.OUTFIT_BUILDER,
                    buildMap {
                        key.outfitId?.let { put("id", "$it") }
                        if (key.itemIds.isNotEmpty()) put("items", key.itemIds.joinToString(","))
                    },
                )
            is ReferencePickerRoute ->
                AutomationRouteSpec(
                    AutomationScreen.REFERENCE_PICKER,
                    buildMap {
                        key.slot?.let { put("slot", it) }
                        if (key.camera) put("camera", "true")
                    },
                )
            is TripCapsuleRoute ->
                AutomationRouteSpec(AutomationScreen.TRIP_CAPSULE, mapOf("outfits" to key.outfitIds.joinToString(",")))
            is SettingsRoute ->
                AutomationRouteSpec(
                    AutomationScreen.SETTINGS,
                    buildMap {
                        key.highlightKey?.let { put("highlight", it) }
                        key.from?.let { put("from", it) }
                        key.applyChange?.let { put("apply", it) }
                    },
                )
            DiagnosticsRoute -> AutomationRouteSpec(AutomationScreen.DIAGNOSTICS)
            RecentlyDeletedRoute -> AutomationRouteSpec(AutomationScreen.RECENTLY_DELETED)
            SourcesRoute -> AutomationRouteSpec(AutomationScreen.SOURCES)
            PrivacyRoute -> AutomationRouteSpec(AutomationScreen.PRIVACY)
            // CatalogPhotoPickRoute and any future host-owned task: visible by class name only.
            else -> AutomationRouteSpec(key::class.simpleName?.lowercase() ?: "unknown")
        }

    private fun viewerOrigin(spec: AutomationRouteSpec): ViewerOrigin {
        val raw = spec.arg("origin") ?: "all"
        return when {
            raw == "all" -> ViewerOrigin.All(sort(spec))
            raw == "locked" -> ViewerOrigin.Locked(sort(spec))
            raw == "documents" -> ViewerOrigin.Documents
            raw == "single" -> ViewerOrigin.Single
            raw.startsWith("folder:") ->
                ViewerOrigin.Folder(raw.substringAfter(':').toLongOrNull() ?: 0L, sort(spec))
            raw.startsWith("collection:") ->
                ViewerOrigin.Collection(raw.substringAfter(':').toLongOrNull() ?: 0L, sort(spec))
            raw.startsWith("person:") ->
                ViewerOrigin.Person(raw.substringAfter(':').toLongOrNull() ?: 0L)
            raw.startsWith("search:") -> {
                val text = raw.substringAfter(':')
                if (text.isBlank()) ViewerOrigin.Single else ViewerOrigin.Search(SearchQuery(text = text))
            }
            spec.arg("q") != null -> ViewerOrigin.Search(SearchQuery(text = spec.arg("q")))
            else -> ViewerOrigin.All(sort(spec))
        }
    }

    private fun sort(spec: AutomationRouteSpec): MediaSort =
        when (spec.arg("sort")?.lowercase()) {
            "added" -> MediaSort.Added
            "modified" -> MediaSort.Modified
            else -> MediaSort.Taken
        }

    private fun originToken(origin: ViewerOrigin): String =
        when (origin) {
            is ViewerOrigin.All -> "all"
            is ViewerOrigin.Locked -> "locked"
            is ViewerOrigin.Folder -> "folder:${origin.id}"
            is ViewerOrigin.Collection -> "collection:${origin.id}"
            is ViewerOrigin.Person -> "person:${origin.id}"
            ViewerOrigin.Documents -> "documents"
            is ViewerOrigin.Search -> "search:${origin.query.text.orEmpty()}"
            ViewerOrigin.Single -> "single"
        }
}
