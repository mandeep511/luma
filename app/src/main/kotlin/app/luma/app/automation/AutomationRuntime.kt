package app.luma.app.automation

import android.app.Activity
import android.content.Context
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.Base64
import android.util.Log
import app.luma.app.BuildConfig
import app.luma.app.di.AppGraph
import app.luma.core.common.automation.AutomationContract
import app.luma.core.common.automation.AutomationEventLog
import app.luma.core.common.automation.AutomationRegistry
import app.luma.core.common.automation.AutomationScreen
import app.luma.core.common.automation.AutomationTag
import app.luma.core.model.IndexingStatus
import app.luma.core.preferences.ProviderKeys
import app.luma.core.preferences.SettingDescriptor
import app.luma.core.preferences.SettingKey
import app.luma.core.preferences.SettingType
import app.luma.core.preferences.SettingsRegistry
import java.lang.ref.WeakReference
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.json.JSONArray
import org.json.JSONObject

/** One queued navigation request, applied by `LumaNavDisplay` on the Compose side. */
data class PendingNavigation(val id: Long, val spec: AutomationRouteSpec, val mode: String)

/** Snapshot of where the app is, published by the host after every back-stack change. */
data class AutomationUiState(
    val stack: List<String> = listOf(AutomationScreen.ALL),
    val screen: String = AutomationScreen.ALL,
    val args: Map<String, String> = emptyMap(),
    val canonical: String = AutomationScreen.ALL,
    val canGoBack: Boolean = false,
    val sequence: Long = 0,
)

/**
 * The in-process command plane behind the `luma` CLI and the exported ContentProvider.
 *
 * Responsibilities:
 * - queue navigation requests for the Compose host (never touches the Navigation 3 stack itself),
 * - publish the current screen stack after every change,
 * - serve the capability manifest, live node tree, settings and indexing commands,
 * - marshal UI work onto the main thread because a ContentProvider `call` arrives on a binder
 *   thread.
 *
 * Security: the provider accepts only the shell (UID 2000), root (UID 0) or the app's own UID. A
 * normal third-party app on the device cannot drive Gallery even though the provider is exported
 * (adb has to reach it). Every command is recorded in [AutomationEventLog], mirrored to logcat
 * under `LumaAutomation`.
 */
object AutomationRuntime {
    private const val TAG = AutomationEventLog.TAG
    private const val MAIN_TIMEOUT_MS = 15_000L

    private val lock = Any()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val requests = kotlinx.coroutines.flow.MutableStateFlow<List<PendingNavigation>>(emptyList())
    private val uiState = kotlinx.coroutines.flow.MutableStateFlow(AutomationUiState())
    private var nextId = 1L
    private var publishedCanonical: String? = null
    private var publishedTop: String? = null
    @Volatile private var currentMediaId: Long? = null

    @Volatile private var activityRef: WeakReference<Activity>? = null
    @Volatile private var graphRef: AppGraph? = null
    @Volatile private var appContextRef: Context? = null

    val state: kotlinx.coroutines.flow.StateFlow<AutomationUiState> = uiState
    val pending: kotlinx.coroutines.flow.StateFlow<List<PendingNavigation>> = requests

    fun attachApplication(context: Context, graph: AppGraph?) {
        appContextRef = context.applicationContext
        if (graph != null) graphRef = graph
    }

    fun attach(activity: Activity, graph: AppGraph) {
        activityRef = WeakReference(activity)
        graphRef = graph
        appContextRef = activity.applicationContext
    }

    fun detach(activity: Activity) {
        if (activityRef?.get() === activity) activityRef = null
    }

    /** Called from `MainActivity` for a cold-start or new deep-link intent. */
    fun submit(spec: AutomationRouteSpec, mode: String) {
        val resolved =
            runCatching { AutomationRoutes.resolve(spec) }
                .getOrElse {
                    Log.w(TAG, "ignored route ${spec.canonical}: ${it.message}")
                    return
                }
        // Resolve once here so a typo never sits silently in the queue.
        @Suppress("UNUSED_VARIABLE") val checked = resolved
        val id = synchronized(lock) { nextId++ }
        AutomationEventLog.record("navigate", "${spec.canonical} ($mode)")
        requests.value = requests.value + PendingNavigation(id, spec, mode)
    }

    fun complete(ids: Collection<Long>) {
        if (ids.isEmpty()) return
        val done = ids.toSet()
        requests.value = requests.value.filterNot { it.id in done }
    }

    /** The settled photo in the viewer; swiping pages updates this without changing the route. */
    fun noteViewerMedia(mediaId: Long) {
        currentMediaId = mediaId
    }

    /** Published by `LumaNavDisplay` after every back-stack change. */
    fun publish(stack: List<AutomationRouteSpec>, canGoBack: Boolean) {
        val canonicalStack = stack.map { it.canonical }
        val top = stack.lastOrNull() ?: AutomationRouteSpec(AutomationScreen.ALL)
        currentMediaId =
            if (top.screen == AutomationScreen.VIEWER) {
                // A new viewer route opens at its own id; swiping within one route updates through
                // noteViewerMedia. Never carry the previous route's photo into a fresh viewer.
                if (top.canonical != publishedTop || currentMediaId == null) {
                    top.arg("id")?.toLongOrNull()
                } else {
                    currentMediaId
                }
            } else {
                null
            }
        publishedTop = top.canonical
        if (canonicalStack.joinToString("|") == publishedCanonical) return
        publishedCanonical = canonicalStack.joinToString("|")
        uiState.value =
            AutomationUiState(
                stack = canonicalStack,
                screen = top.screen,
                args = top.args,
                canonical = top.canonical,
                canGoBack = canGoBack,
                sequence = uiState.value.sequence + 1,
            )
        AutomationEventLog.record("screen", top.canonical)
    }

    // ---------------------------------------------------------------- provider entry point

    /** Called from `AutomationProvider.call` on a binder thread. Never throws. */
    fun handle(method: String, rawArg: String?): Bundle {
        val caller = Binder.getCallingUid()
        return if (!isTrusted(caller)) {
            Log.w(TAG, "rejected $method from uid $caller")
            errorBundle("forbidden", "automation accepts only adb shell, root or the app itself")
        } else {
            try {
                val payload = decodePayload(rawArg)
                AutomationEventLog.record("command", method)
                val data =
                    when (method) {
                        AutomationContract.METHOD_SETTINGS_GET -> settingsGet(payload)
                        AutomationContract.METHOD_SETTINGS_SET -> settingsSet(payload)
                        AutomationContract.METHOD_SETTINGS_LIST -> settingsList(payload)
                        AutomationContract.METHOD_INDEX_STATUS -> indexStatus()
                        AutomationContract.METHOD_INDEX_FINISH -> indexAction("finish")
                        AutomationContract.METHOD_INDEX_PAUSE -> indexAction("pause")
                        AutomationContract.METHOD_INDEX_RESUME -> indexAction("resume")
                        // Read-only commands touch threadsafe snapshots and never need the main
                        // thread, so a busy screen cannot make `state`, `tree` or `navigate` slow.
                        AutomationContract.METHOD_PING -> ping()
                        AutomationContract.METHOD_MANIFEST -> manifest()
                        AutomationContract.METHOD_STATE -> stateJson()
                        AutomationContract.METHOD_NAVIGATE -> navigate(payload)
                        AutomationContract.METHOD_BACK -> back()
                        AutomationContract.METHOD_ROOT -> root(payload)
                        AutomationContract.METHOD_TREE -> tree()
                        AutomationContract.METHOD_EVENTS -> events(payload)
                        AutomationContract.METHOD_LIBRARY -> library(payload)
                        // Compose semantics and registered callbacks are main-thread state.
                        AutomationContract.METHOD_SEMANTICS -> onMain { semanticsTree() }
                        AutomationContract.METHOD_SEMANTICS_ACT -> onMain { semanticsAct(payload) }
                        AutomationContract.METHOD_ACT -> onMain { act(payload, allowSemanticsFallback = true) }
                        else -> throw IllegalArgumentException("unknown method '$method'")
                    }
                okBundle(data)
            } catch (t: Throwable) {
                Log.w(TAG, "$method failed", t)
                errorBundle(t::class.simpleName ?: "error", t.message ?: t.toString())
            }
        }
    }

    fun isTrusted(uid: Int): Boolean =
        uid == Process.myUid() || uid == Process.ROOT_UID || uid == SHELL_UID

    private const val SHELL_UID = 2000

    private fun ping(): JsonObject {
        val context = appContext()
        val activity = activityRef?.get()
        val packageInfo =
            context.packageManager.getPackageInfo(context.packageName, 0)
        return buildJsonObject {
            put("ok", true)
            put("app", "Gallery")
            put("package", context.packageName)
            put("versionName", packageInfo.versionName ?: "")
            put("versionCode", packageInfo.longVersionCode)
            put("buildType", BuildConfig.BUILD_TYPE)
            put("automationVersion", AutomationContract.VERSION)
            put("sdk", Build.VERSION.SDK_INT)
            put("device", "${Build.MANUFACTURER} ${Build.MODEL}")
            put("provider", "${context.packageName}${AutomationContract.AUTHORITY_SUFFIX}")
            put("state", uiState.value.canonical)
            put("nodes", AutomationRegistry.snapshot().size)
            put("uiAttached", activity != null)
            put("appVisible", activity?.hasWindowFocus() ?: false)
            put("logTag", AutomationEventLog.TAG)
        }
    }

    private fun manifest(): JsonObject =
        buildJsonObject {
            put("ok", true)
            put("app", "Gallery")
            put("automationVersion", AutomationContract.VERSION)
            put("routeScheme", "luma://<screen>[/<id>][?key=value]")
            put("deepLink", "adb shell am start -a android.intent.action.VIEW -d 'luma://viewer/42?origin=all'")
            put("providerAuthority", "${appContext().packageName}${AutomationContract.AUTHORITY_SUFFIX}")
            putJsonObject("security") {
                put("transport", "android.content.ContentProvider.call")
                put("allowedCallers", "adb shell (uid 2000), root (uid 0), the app itself")
            }
            putJsonObject("commands") {
                put("ping", "liveness, package, version and current route")
                put("manifest", "this capability document")
                put("state", "current back stack, screen id, route args")
                put("navigate", "{route|screen+args, mode: push|replace|reset}")
                put("back", "pop one destination")
                put("root", "{index 0..2} or {name: all|folders|explore}")
                put("act", "{id} runs a registered control action; falls back to semantics")
                put("tree", "live registered nodes: id, label, role, bounds, actionable")
                put("library", "{offset, count, sort} catalog ids to open in the viewer")
                put("semantics", "full accessibility tree of the current window")
                put("semantics.act", "{tag|text, action: click|longClick|scrollForward|scrollBackward|setText, text}")
                put("events", "{since} automation trace lines")
                put("settings.list", "registry rows; {q, values}")
                put("settings.get", "{id}")
                put("settings.set", "{id, value}")
                put("index.status", "phase, searchable, total, percent, wait reason, spaces")
                put("index.finish|pause|resume", "drive indexing")
            }
            putJsonArray("screens") {
                SCREEN_CATALOG.forEach { entry ->
                    addJsonObject {
                        put("id", entry.id)
                        put("example", entry.example)
                        put("args", entry.args)
                        put("note", entry.note)
                    }
                }
            }
            putJsonArray("tags") {
                listOf(
                        AutomationTag.DOCK_ALL,
                        AutomationTag.DOCK_FOLDERS,
                        AutomationTag.DOCK_EXPLORE,
                        AutomationTag.DOCK_SEARCH,
                        AutomationTag.HEADER_SETTINGS,
                        AutomationTag.SCREEN_BACK,
                        AutomationTag.ALL_VIEW_OPTIONS,
                        AutomationTag.VIEWER_BACK,
                        AutomationTag.VIEWER_TITLE,
                        AutomationTag.VIEWER_MORE,
                        AutomationTag.VIEWER_FAVOURITE,
                        AutomationTag.VIEWER_SHARE,
                        AutomationTag.VIEWER_EDIT,
                        AutomationTag.SEARCH_FIELD,
                        AutomationTag.SETTINGS_SEARCH,
                    )
                    .forEach { addJsonObject { put("id", it) } }
            }
        }

    private fun navigate(payload: JsonObject): JsonObject {
        val spec = routeFromPayload(payload)
        val mode =
            payload["mode"]?.jsonPrimitive?.content?.lowercase()
                ?: AutomationContract.MODE_RESET
        require(mode in setOf(AutomationContract.MODE_PUSH, AutomationContract.MODE_REPLACE, AutomationContract.MODE_RESET)) {
            "mode must be push, replace or reset"
        }
        AutomationRoutes.resolve(spec) // validate before queueing
        val id = synchronized(lock) { nextId++ }
        AutomationEventLog.record("navigate", "${spec.canonical} ($mode)")
        requests.value = requests.value + PendingNavigation(id, spec, mode)
        return buildJsonObject {
            put("ok", true)
            put("accepted", true)
            put("requestId", id)
            put("route", spec.canonical)
            put("screen", spec.screen)
            put("mode", mode)
            put("note", "applied by the UI thread; poll state to confirm")
        }
    }

    private fun back(): JsonObject {
        val changed = uiState.value.canGoBack
        if (changed) {
            // The Compose host observes this as a synthetic back request.
            requests.value =
                requests.value +
                    PendingNavigation(
                        synchronized(lock) { nextId++ },
                        AutomationRouteSpec("__back__"),
                        MODE_BACK,
                    )
            AutomationEventLog.record("back", "requested")
        }
        return buildJsonObject {
            put("ok", true)
            put("changed", changed)
        }
    }

    private fun root(payload: JsonObject): JsonObject {
        val index =
            payload["index"]?.jsonPrimitive?.content?.toIntOrNull()
                ?: when (payload["name"]?.jsonPrimitive?.content?.lowercase()) {
                    "all" -> 0
                    "folders" -> 1
                    "explore" -> 2
                    null -> 0
                    else -> throw IllegalArgumentException("root name must be all, folders or explore")
                }
        require(index in 0..2) { "root index must be 0..2" }
        val spec =
            AutomationRouteSpec(
                when (index) {
                    0 -> AutomationScreen.ALL
                    1 -> AutomationScreen.FOLDERS
                    else -> AutomationScreen.EXPLORE
                }
            )
        requests.value =
            requests.value +
                PendingNavigation(
                    synchronized(lock) { nextId++ },
                    spec,
                    MODE_ROOT,
                )
        AutomationEventLog.record("root", spec.canonical)
        return buildJsonObject {
            put("ok", true)
            put("root", spec.screen)
        }
    }

    private fun act(payload: JsonObject, allowSemanticsFallback: Boolean): JsonObject {
        val id =
            payload["id"]?.jsonPrimitive?.content
                ?: payload["tag"]?.jsonPrimitive?.content
        val action = payload["action"]?.jsonPrimitive?.content ?: "click"
        if (id == null && action.lowercase().startsWith("scroll")) {
            val result = AutomationSemantics.performScrollable(rootView(), action, semanticsScope())
            if (result != null) {
                AutomationEventLog.record("act", action)
                return result
            }
        }
        if (id == null) throw IllegalArgumentException("act needs {id} or {tag}")
        if (action.equals("click", ignoreCase = true) && AutomationRegistry.click(id)) {
            AutomationEventLog.record("act", id)
            return buildJsonObject {
                put("ok", true)
                put("id", id)
                put("via", "node")
            }
        }
        if (allowSemanticsFallback) {
            val result =
                AutomationSemantics.perform(
                    rootView(),
                    id,
                    action,
                    payload.textOrNull("text"),
                    semanticsScope(),
                )
            if (result != null) {
                AutomationEventLog.record("act", "$id via semantics")
                return result
            }
        }
        throw IllegalArgumentException("no actionable node '$id' (see tree / semantics)")
    }

    private fun tree(): JsonObject =
        buildJsonObject {
            put("ok", true)
            putJsonObject("state") { putState(this) }
            putJsonArray("nodes") {
                AutomationRegistry
                    .snapshot()
                    .sortedBy { it.id }
                    .forEach { node ->
                        addJsonObject {
                            put("id", node.id)
                            node.label?.let { put("label", it) }
                            node.role?.let { put("role", it) }
                            put("actionable", node.actionable)
                            put("enabled", node.enabled)
                            node.boundsOrNull()?.let { b ->
                                putJsonArray("bounds") { b.forEach { add(it) } }
                            }
                        }
                    }
            }
        }

    private fun events(payload: JsonObject): JsonObject {
        val since = payload["since"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0L
        val lines = AutomationEventLog.since(since)
        return buildJsonObject {
            put("ok", true)
            put("latest", AutomationEventLog.latestSequence())
            putJsonArray("events") {
                lines.forEach { e ->
                    addJsonObject {
                        put("seq", e.sequence)
                        put("at", e.atMillis)
                        put("type", e.type)
                        put("message", e.message)
                    }
                }
            }
        }
    }

    /**
     * Lists catalog rows so an agent can choose a real photo id without tapping a tile. The read
     * uses the same timeline repository as All; it never triggers a storage walk.
     */
    private fun library(payload: JsonObject): JsonObject {
        val offset = payload["offset"]?.jsonPrimitive?.content?.toIntOrNull()?.coerceAtLeast(0) ?: 0
        val count =
            (payload["count"]?.jsonPrimitive?.content?.toIntOrNull() ?: 20)
                .coerceIn(1, 100)
        val sort =
            when (payload["sort"]?.jsonPrimitive?.content?.lowercase()) {
                "added" -> app.luma.core.model.MediaSort.Added
                "modified" -> app.luma.core.model.MediaSort.Modified
                else -> app.luma.core.model.MediaSort.Taken
            }
        val graph = requireGraph()
        val layout = runBlocking { graph.timelineRepository.layout(sort) }
        val total = layout.mediaCount
        val start = if (total == 0) 0 else offset.coerceIn(0, total - 1)
        val block =
            if (total == 0) null
            else runBlocking { graph.timelineRepository.block(layout, start, count, null) }
        return buildJsonObject {
            put("ok", true)
            put("total", total)
            put("offset", start)
            put("sort", sort.name.lowercase())
            putJsonArray("items") {
                block?.items?.forEach { item ->
                    addJsonObject {
                        put("id", item.id.value)
                        put("name", item.uri.substringAfterLast('/'))
                        put("kind", item.kind.name.lowercase())
                        put("uri", item.uri)
                        put("sortKey", item.sortKey)
                        put("day", item.day)
                        put("duration", item.durationMillis)
                        put("revision", item.revision)
                    }
                }
            }
        }
    }

    private fun semanticsTree(): JsonObject {
        val tree =
            AutomationSemantics.dump(rootView())
                ?: throw IllegalStateException("no UI window attached; launch MainActivity first")
        return buildJsonObject {
            put("ok", true)
            put("source", "accessibility")
            put("tree", tree)
        }
    }

    private fun semanticsAct(payload: JsonObject): JsonObject {
        val id =
            payload["id"]?.jsonPrimitive?.content
                ?: payload["tag"]?.jsonPrimitive?.content
                ?: payload["key"]?.jsonPrimitive?.content
                ?: throw IllegalArgumentException("semantics.act needs {id}")
        val action = payload["action"]?.jsonPrimitive?.content ?: "click"
        val result =
            AutomationSemantics.perform(
                rootView(),
                id,
                action,
                payload.textOrNull("text"),
                semanticsScope(),
            )
                ?: throw IllegalArgumentException("no semantic node '$id'")
        AutomationEventLog.record("semantics.act", "$id ${action.lowercase()}")
        return result
    }

    private fun stateJson(): JsonObject =
        buildJsonObject {
            put("ok", true)
            putState(this)
        }

    private fun JsonObjectBuilder.putState(builder: kotlinx.serialization.json.JsonObjectBuilder) {
        val s = uiState.value
        builder.put("screen", s.screen)
        builder.put("route", s.canonical)
        builder.put("canGoBack", s.canGoBack)
        builder.put("sequence", s.sequence)
        builder.putJsonArray("stack") { s.stack.forEach { addJsonObject { put("route", it) } } }
        builder.putJsonObject("args") { s.args.forEach { (k, v) -> put(k, v) } }
        builder.put("nodes", AutomationRegistry.snapshot().size)
        currentMediaId?.let { builder.put("mediaId", it) }
        val activity = activityRef?.get()
        builder.put("uiAttached", activity != null)
        builder.put("appVisible", activity?.hasWindowFocus() ?: false)
    }

    // ---------------------------------------------------------------- settings / indexing

    private fun settingsList(payload: JsonObject): JsonObject {
        val query = payload["q"]?.jsonPrimitive?.content?.lowercase()
        val withValues = payload["values"]?.jsonPrimitive?.content?.toBooleanStrictOrNull() ?: false
        val graph = requireGraph()
        return buildJsonObject {
            put("ok", true)
            putJsonArray("settings") {
                SettingsRegistry.descriptors
                    .asSequence()
                    .filter { !it.hidden }
                    .filter {
                        query == null ||
                            it.id.lowercase().contains(query) ||
                            it.label.lowercase().contains(query)
                    }
                    .forEach { d ->
                        addJsonObject {
                            put("id", d.id)
                            put("label", d.label)
                            put("type", d.type.name.lowercase())
                            put("page", d.page)
                            put("stored", d.stored)
                            if (d.options.isNotEmpty())
                                putJsonArray("options") {
                                    d.options.forEach { o ->
                                        addJsonObject {
                                            put("token", o.token)
                                            put("label", o.label)
                                        }
                                    }
                                }
                            if (withValues && d.key != null) {
                                runCatching { readSetting(d, d.id) }.getOrNull()?.let {
                                    put("value", valueToJson(it))
                                }
                            }
                        }
                    }
            }
        }
    }

    private fun settingsGet(payload: JsonObject): JsonObject {
        val id = requireString(payload, "id")
        val d = SettingsRegistry.resolve(id) ?: throw IllegalArgumentException("unknown setting '$id'")
        val value = readSetting(d, id)
        return buildJsonObject {
            put("ok", true)
            put("id", id)
            put("label", d.label)
            put("type", d.type.name.lowercase())
            put("value", valueToJson(value))
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun settingsSet(payload: JsonObject): JsonObject {
        val id = requireString(payload, "id")
        val raw = requireString(payload, "value")
        val d = SettingsRegistry.resolve(id) ?: throw IllegalArgumentException("unknown setting '$id'")
        val template = d.key ?: throw IllegalArgumentException("'$id' is not a stored setting")
        val descriptorKey = template as SettingKey<Any?>
        val provider = ProviderKeys.parse(id)
        val key: SettingKey<Any?> =
            if (provider != null) ProviderKeys.of(provider.first, descriptorKey) else descriptorKey
        val value: Any? =
            if (d.type == SettingType.List) {
                raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toImmutableList()
            } else {
                descriptorKey.decode(raw)
            }
        val graph = requireGraph()
        runBlocking { graph.settingsStore.set(key, value) }
        AutomationEventLog.record("setting", "$id=$raw")
        val after = readSetting(d, id)
        return buildJsonObject {
            put("ok", true)
            put("id", id)
            put("value", valueToJson(after))
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun readSetting(d: SettingDescriptor, id: String): Any? {
        val template = d.key ?: return null
        val descriptorKey = template as SettingKey<Any?>
        val provider = ProviderKeys.parse(id)
        val key: SettingKey<Any?> =
            if (provider != null) ProviderKeys.of(provider.first, descriptorKey) else descriptorKey
        return runBlocking { requireGraph().settingsStore.read(key) }
    }

    private fun indexStatus(): JsonObject {
        val status: IndexingStatus = requireGraph().indexingStatus.status.value
        return buildJsonObject {
            put("ok", true)
            put("phase", status.phase.name.lowercase())
            put("searchable", status.searchable)
            put("total", status.total)
            put("percent", status.percent)
            put("etaMinutes", status.etaMinutes)
            put("waitingFor", status.waitingFor?.name?.lowercase())
            putJsonArray("spaces") {
                status.spaces.forEach { s ->
                    addJsonObject {
                        put("space", s.space.toString())
                        put("done", s.done)
                        put("total", s.total)
                        put("complete", s.complete)
                    }
                }
            }
        }
    }

    private fun indexAction(action: String): JsonObject {
        val graph = requireGraph()
        val outcome =
            runBlocking {
                when (action) {
                    "finish" -> graph.indexingControl.finishNow()
                    "pause" -> graph.indexingControl.pause()
                    else -> graph.indexingControl.resume()
                }
            }
        return buildJsonObject {
            put("ok", outcome is app.luma.core.common.Outcome.Success)
            put("action", action)
            put("result", outcome.toString())
            put("status", indexStatus())
        }
    }

    // ---------------------------------------------------------------- helpers

    private fun appContext(): Context =
        appContextRef
            ?: activityRef?.get()?.applicationContext
            ?: throw IllegalStateException("the Gallery process is not attached yet")

    private fun requireGraph(): AppGraph =
        graphRef
            ?: runCatching {
                    (appContext() as? app.luma.app.LumaApplication)?.graph
                }
                .getOrNull()
            ?: throw IllegalStateException("the app graph is not attached yet; launch Gallery")

    private fun rootView(): android.view.View? = activityRef?.get()?.window?.decorView

    /**
     * The visible overlay owns the semantic search when it is on top. Otherwise a label like
     * "Photo" would match the covered All grid and navigate behind the viewer.
     */
    private fun semanticsScope(): String? =
        when (uiState.value.screen) {
            AutomationScreen.VIEWER -> AutomationTag.VIEWER_ROOT
            else -> null
        }

    private fun routeFromPayload(payload: JsonObject): AutomationRouteSpec {
        payload["route"]?.jsonPrimitive?.content?.let { return AutomationRouteSpec.parse(it) }
        val screen =
            payload["screen"]?.jsonPrimitive?.content
                ?: throw IllegalArgumentException("navigate needs {route} or {screen}")
        val args = LinkedHashMap<String, String>()
        payload.forEach { (k, v) ->
            if (k == "screen" || k == "mode") return@forEach
            if (v is JsonObject) return@forEach
            args[k] = v.jsonPrimitive.content
        }
        return AutomationRouteSpec(screen.lowercase(), args)
    }

    private fun requireString(payload: JsonObject, key: String): String =
        payload[key]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("missing '$key'")

    private fun JsonObject.textOrNull(key: String): String? =
        this[key]?.jsonPrimitive?.content

    private fun valueToJson(value: Any?): kotlinx.serialization.json.JsonElement =
        when (value) {
            null -> kotlinx.serialization.json.JsonNull
            is Boolean -> kotlinx.serialization.json.JsonPrimitive(value)
            is Number -> kotlinx.serialization.json.JsonPrimitive(value)
            is List<*> -> kotlinx.serialization.json.JsonArray(value.map { valueToJson(it) })
            else -> kotlinx.serialization.json.JsonPrimitive(value.toString())
        }

    private fun decodePayload(raw: String?): JsonObject {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return JsonObject(emptyMap())
        val decoded =
            if (text.startsWith(AutomationContract.ARG_B64_PREFIX)) {
                val bytes =
                    Base64.decode(
                        text.removePrefix(AutomationContract.ARG_B64_PREFIX),
                        Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING,
                    )
                String(bytes, Charsets.UTF_8)
            } else {
                text
            }
        val element = orgJsonToKotlin(JSONObject(decoded))
        return element as? JsonObject
            ?: throw IllegalArgumentException("command payload must be a JSON object")
    }

    private fun orgJsonToKotlin(value: Any?): kotlinx.serialization.json.JsonElement =
        when (value) {
            null,
            JSONObject.NULL -> kotlinx.serialization.json.JsonNull
            is JSONObject ->
                JsonObject(
                    value.keys().asSequence().associateWith { orgJsonToKotlin(value.get(it)) }
                )
            is JSONArray ->
                kotlinx.serialization.json.JsonArray((0 until value.length()).map { orgJsonToKotlin(value.get(it)) })
            is Boolean -> kotlinx.serialization.json.JsonPrimitive(value)
            is Number -> kotlinx.serialization.json.JsonPrimitive(value)
            else -> kotlinx.serialization.json.JsonPrimitive(value.toString())
        }

    private fun <T> onMain(block: () -> T): T {
        if (Looper.myLooper() == Looper.getMainLooper()) return block()
        val latch = CountDownLatch(1)
        var result: Result<T>? = null
        mainHandler.post {
            result = runCatching(block)
            latch.countDown()
        }
        check(latch.await(MAIN_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
            "the UI thread did not answer within ${MAIN_TIMEOUT_MS}ms"
        }
        return result!!.getOrThrow()
    }

    private fun okBundle(data: JsonObject): Bundle =
        Bundle().apply {
            putBoolean("ok", true)
            putString("result", encode(data.toString()))
        }

    private fun errorBundle(code: String, message: String): Bundle =
        Bundle().apply {
            putBoolean("ok", false)
            putString("errorCode", code)
            putString("error", message)
        }

    private fun encode(json: String): String =
        AutomationContract.ARG_B64_PREFIX +
            Base64.encodeToString(
                json.toByteArray(Charsets.UTF_8),
                Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING,
            )

    const val MODE_ROOT: String = "root"
    const val MODE_BACK: String = "back"

    private class ScreenEntry(
        val id: String,
        val example: String,
        val args: String,
        val note: String,
    )

    private val SCREEN_CATALOG =
        listOf(
            ScreenEntry(AutomationScreen.ALL, "all", "", "Root timeline."),
            ScreenEntry(AutomationScreen.LOCKED, "locked", "", "Locked folder (the vault door decides)."),
            ScreenEntry(AutomationScreen.FOLDERS, "folders", "scope=folders|collections", "Folders root."),
            ScreenEntry(AutomationScreen.FOLDER, "folder/12", "id", "One physical folder."),
            ScreenEntry(AutomationScreen.COLLECTION, "collection/7", "id", "One collection."),
            ScreenEntry(AutomationScreen.EXPLORE, "explore", "", "Explore root."),
            ScreenEntry(AutomationScreen.SEARCH, "search?q=beach", "q (optional)", "AI Search; q opens a committed text query."),
            ScreenEntry(AutomationScreen.FIND_SIMILAR, "find-similar/42", "id", "Image-to-image results for a photo."),
            ScreenEntry(AutomationScreen.DOCUMENTS, "documents", "", "Photos with recognised text."),
            ScreenEntry(AutomationScreen.THINGS, "things", "", "Detected object labels."),
            ScreenEntry(AutomationScreen.PEOPLE, "people", "", "People space."),
            ScreenEntry(AutomationScreen.PERSON, "person/3", "id", "One person's photos."),
            ScreenEntry(AutomationScreen.TAG_FACE, "tag-face/42", "id", "Name faces in one photo."),
            ScreenEntry(AutomationScreen.VIEWER, "viewer/42?origin=all", "id, origin=all|locked|documents|single|folder:<id>|collection:<id>|person:<id>|search:<text>, details, selecting, sort=taken|added|modified", "Full-screen viewer."),
            ScreenEntry(AutomationScreen.EDITOR, "editor/42", "id", "Photo editor."),
            ScreenEntry(AutomationScreen.VIDEO_EDITOR, "video-editor/42", "id", "Video editor."),
            ScreenEntry(AutomationScreen.COLLAGE, "collage?ids=1,2,3", "ids (>=2)", "Collage creation."),
            ScreenEntry(AutomationScreen.MEMORIES, "memories", "", "Memories reading list."),
            ScreenEntry(AutomationScreen.MEMORIES_PERSON, "memories-person/<storyId>", "id", "Person chronology in Memories."),
            ScreenEntry(AutomationScreen.MEMORIES_STORY, "memories-story/<storyId>", "id", "One memory story."),
            ScreenEntry(AutomationScreen.WARDROBE, "wardrobe", "", "Wardrobe home."),
            ScreenEntry(AutomationScreen.WARDROBE_SETUP, "wardrobe-setup", "", "Wardrobe setup."),
            ScreenEntry(AutomationScreen.WARDROBE_REVIEW, "wardrobe-review", "", "Wardrobe candidate review."),
            ScreenEntry(AutomationScreen.WARDROBE_ITEM, "wardrobe-item/4", "id", "One wardrobe item."),
            ScreenEntry(AutomationScreen.OUTFIT, "outfit/3?preview=true", "id, preview", "Saved outfit."),
            ScreenEntry(AutomationScreen.OUTFIT_BUILDER, "outfit-builder?items=1,2", "id?, items", "Outfit builder."),
            ScreenEntry(AutomationScreen.REFERENCE_PICKER, "reference-picker?camera=true", "slot?, camera", "Wardrobe reference picker."),
            ScreenEntry(AutomationScreen.TRIP_CAPSULE, "trip-capsule?outfits=1,2", "outfits", "Trip capsule."),
            ScreenEntry(AutomationScreen.SETTINGS, "settings?highlight=ai.faces", "highlight (setting id), from, apply=id=token", "Settings; highlight deep-links one row."),
            ScreenEntry(AutomationScreen.DIAGNOSTICS, "diagnostics", "", "Diagnostics."),
            ScreenEntry(AutomationScreen.RECENTLY_DELETED, "recently-deleted", "", "Trash with restore and expiry."),
            ScreenEntry(AutomationScreen.SOURCES, "sources", "", "Sources and recovery."),
            ScreenEntry(AutomationScreen.PRIVACY, "privacy", "", "Privacy explanation."),
        )
}
