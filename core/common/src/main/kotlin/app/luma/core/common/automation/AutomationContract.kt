package app.luma.core.common.automation

/**
 * The stable vocabulary an automation client speaks.
 *
 * Everything here is a contract: tests, the `luma` CLI and any agent script may depend on these
 * exact strings. Change one only together with its docs and the CLI.
 */
object AutomationContract {
    /** URI scheme accepted by MainActivity: `luma://viewer/42?origin=all`. */
    const val SCHEME: String = "luma"

    /** `<applicationId>.automation`; the app's ContentProvider answers on this authority. */
    const val AUTHORITY_SUFFIX: String = ".automation"

    /** `am start --es luma.route "viewer/42"` on the exported MainActivity. */
    const val EXTRA_ROUTE: String = "luma.route"

    /** `am start --es luma.mode reset` (push | replace | reset). */
    const val EXTRA_MODE: String = "luma.mode"

    /** Prefixes a base64url-encoded UTF-8 JSON payload on the provider `--arg` channel. */
    const val ARG_B64_PREFIX: String = "b64:"

    /** Provider methods. `content call --method <name> --arg <payload>`. */
    const val METHOD_PING: String = "ping"
    const val METHOD_MANIFEST: String = "manifest"
    const val METHOD_STATE: String = "state"
    const val METHOD_NAVIGATE: String = "navigate"
    const val METHOD_BACK: String = "back"
    const val METHOD_ROOT: String = "root"
    const val METHOD_ACT: String = "act"
    const val METHOD_TREE: String = "tree"
    const val METHOD_EVENTS: String = "events"
    const val METHOD_LIBRARY: String = "library"
    const val METHOD_SETTINGS_GET: String = "settings.get"
    const val METHOD_SETTINGS_SET: String = "settings.set"
    const val METHOD_SETTINGS_LIST: String = "settings.list"
    const val METHOD_INDEX_STATUS: String = "index.status"
    const val METHOD_INDEX_FINISH: String = "index.finish"
    const val METHOD_INDEX_PAUSE: String = "index.pause"
    const val METHOD_INDEX_RESUME: String = "index.resume"
    const val METHOD_SEMANTICS: String = "semantics"
    const val METHOD_SEMANTICS_ACT: String = "semantics.act"

    /** Navigation modes. */
    const val MODE_PUSH: String = "push"
    const val MODE_REPLACE: String = "replace"
    const val MODE_RESET: String = "reset"

    /** Reserved for future incompatible changes; clients may refuse a newer major. */
    const val VERSION: Int = 1
}

/**
 * Stable ids for controls that every agent and every UI test can address by name.
 *
 * A tag is the same string Compose exposes as the accessibility resource id
 * (`testTagsAsResourceId`), so UiAutomator can find `dock.all` as `By.res("dock.all")`, and the
 * in-app automation provider can invoke exactly the same node without coordinates.
 */
object AutomationTag {
    // Root navigation (present on every root screen).
    const val DOCK_ALL: String = "dock.all"
    const val DOCK_FOLDERS: String = "dock.folders"
    const val DOCK_EXPLORE: String = "dock.explore"
    const val DOCK_SEARCH: String = "dock.search"
    const val SCREEN_SETTINGS: String = "screen.settings"

    // Shared chrome.
    const val HEADER_SETTINGS: String = "header.settings"
    const val HEADER_TITLE: String = "header.title"
    const val SCREEN_BACK: String = "screen.back"

    // All.
    const val ALL_TITLE: String = "all.title"
    const val ALL_VIEW_OPTIONS: String = "all.viewOptions"
    const val ALL_COUNT: String = "all.count"
    const val ALL_OPEN_LOCKED: String = "all.locked"
    const val ALL_GRID: String = "all_grid"

    // Folders / Explore roots.
    const val FOLDERS_SCOPE: String = "folders.scope"
    const val EXPLORE_SEARCH: String = "explore.search"

    // Search.
    const val SEARCH_FIELD: String = "search.field"
    const val SEARCH_CLOSE: String = "search.close"
    const val SEARCH_RESULTS: String = "search-results"
    const val SEARCH_IMAGE_QUERY: String = "search.imageQuery"

    // Viewer.
    const val VIEWER_ROOT: String = "viewer_root"
    const val VIEWER_BACK: String = "viewer.back"
    const val VIEWER_TITLE: String = "viewer.title"
    const val VIEWER_MORE: String = "viewer.more"
    const val VIEWER_DETAILS: String = "viewer.details"
    const val VIEWER_FAVOURITE: String = "viewer.favourite"
    const val VIEWER_SHARE: String = "viewer.share"
    const val VIEWER_EDIT: String = "viewer.edit"
    const val VIEWER_NEXT: String = "viewer.next"
    const val VIEWER_PREVIOUS: String = "viewer.previous"

    // Settings.
    const val SETTINGS_SEARCH: String = "settings.search"
    const val SETTINGS_BACK: String = "settings.back"

    // People, memories and wardrobe roots.
    const val PEOPLE_BACK: String = "people.back"
    const val MEMORIES_BACK: String = "memories.back"
    const val WARDROBE_BACK: String = "wardrobe.back"

    fun dock(index: Int): String =
        when (index) {
            0 -> DOCK_ALL
            1 -> DOCK_FOLDERS
            else -> DOCK_EXPLORE
        }

    fun settingsRoom(roomId: String): String = "settings.room.$roomId"

    fun settingsRow(settingId: String): String = "settings.row.$settingId"

    fun settingsOption(settingId: String, token: String): String =
        "settings.option.$settingId.$token"

    fun person(personId: Long): String = "people.person.$personId"

    fun folder(folderId: Long): String = "folders.folder.$folderId"

    fun collection(collectionId: Long): String = "folders.collection.$collectionId"
}

/** Canonical screen ids used by routes, state and the capability manifest. */
object AutomationScreen {
    const val ALL: String = "all"
    const val LOCKED: String = "locked"
    const val FOLDERS: String = "folders"
    const val FOLDER: String = "folder"
    const val COLLECTION: String = "collection"
    const val EXPLORE: String = "explore"
    const val SEARCH: String = "search"
    const val FIND_SIMILAR: String = "find-similar"
    const val DOCUMENTS: String = "documents"
    const val THINGS: String = "things"
    const val PEOPLE: String = "people"
    const val PERSON: String = "person"
    const val TAG_FACE: String = "tag-face"
    const val VIEWER: String = "viewer"
    const val EDITOR: String = "editor"
    const val VIDEO_EDITOR: String = "video-editor"
    const val COLLAGE: String = "collage"
    const val MEMORIES: String = "memories"
    const val MEMORIES_PERSON: String = "memories-person"
    const val MEMORIES_STORY: String = "memories-story"
    const val WARDROBE: String = "wardrobe"
    const val WARDROBE_SETUP: String = "wardrobe-setup"
    const val WARDROBE_REVIEW: String = "wardrobe-review"
    const val WARDROBE_ITEM: String = "wardrobe-item"
    const val OUTFIT: String = "outfit"
    const val OUTFIT_BUILDER: String = "outfit-builder"
    const val REFERENCE_PICKER: String = "reference-picker"
    const val TRIP_CAPSULE: String = "trip-capsule"
    const val SETTINGS: String = "settings"
    const val DIAGNOSTICS: String = "diagnostics"
    const val RECENTLY_DELETED: String = "recently-deleted"
    const val SOURCES: String = "sources"
    const val PRIVACY: String = "privacy"
    const val PHOTO_PICKER: String = "photo-picker"
}
