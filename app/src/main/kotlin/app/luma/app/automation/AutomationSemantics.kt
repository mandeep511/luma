package app.luma.app.automation

import android.view.View
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsConfiguration
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsOwner
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.text.AnnotatedString
import java.lang.reflect.Method
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * A generic bridge to Compose's own semantics tree, for elements no component has individually
 * registered.
 *
 * Compose publishes one merged `SemanticsOwner` per composed view. Reading it gives the same
 * information TalkBack uses — test tag, text, content description, role, enabled/selected state and
 * bounds — without going through the platform accessibility provider (which was slow enough to
 * starve the main thread). Performing a node's `OnClick`, `OnLongClick`, `SetText` or `ScrollBy`
 * action runs the **production Compose action**, so it is exactly a screen-reader activation rather
 * than a synthetic finger at a guessed coordinate.
 *
 * Registered nodes (`tree`/`act`) remain the preferred path because their ids are stable across
 * recomposition and their callbacks are explicit. This fallback covers everything visible and
 * semantic, including text fields and third-party composables.
 */
object AutomationSemantics {
    private const val MAX_NODES = 300
    private const val MAX_DEPTH = 60

    private class ViewNode(val view: View, val node: SemanticsNode)

    private val semanticsOwnerMethod: Method? by lazy {
        runCatching {
                Class.forName("androidx.compose.ui.platform.AndroidComposeView")
                    .getMethod("getSemanticsOwner")
            }
            .getOrNull()
    }

    /** The Compose view class is internal in Kotlin metadata but public on the JVM. */
    private fun ownerOf(view: View): SemanticsOwner? = runCatching {
        semanticsOwnerMethod?.invoke(view) as? SemanticsOwner
    }
        .getOrNull()

    private fun <T> SemanticsConfiguration.opt(key: SemanticsPropertyKey<T>): T? =
        if (contains(key)) get(key) else null

    data class Dump(val nodes: List<JsonObject>, val roots: Int, val truncated: Boolean)

    fun dump(root: View?): JsonObject? {
        val views = composeViews(root)
        if (views.isEmpty()) return null
        val out = ArrayList<JsonObject>(64)
        var truncated = false
        for (view in views) {
            val owner = ownerOf(view) ?: continue
            walk(view, owner.rootSemanticsNode, 0, out) { truncated = true }
        }
        return buildJsonObject {
            put("count", out.size)
            put("composeRoots", views.size)
            put("truncated", truncated)
            putJsonArray("nodes") { out.forEach { add(it) } }
        }
    }

    /**
     * Finds a node by test tag, visible text, content description or role name, then invokes one
     * Compose semantics action. Returns null when no matching node exists.
     */
    fun perform(
        root: View?,
        key: String,
        action: String,
        text: String?,
        scopeTag: String? = null,
    ): JsonObject? {
        val found = findScoped(root, key, scopeTag) ?: return null
        val node = found.node
        val config = node.config
        val performed: Boolean
        val actionName = action.lowercase()
        when (actionName) {
            "click", "tap" -> {
                val onClick = config.opt(SemanticsActions.OnClick)?.action
                    ?: return result(found, actionName, false)
                performed = onClick.invoke()
            }
            "longclick", "long_click" -> {
                val onLongClick = config.opt(SemanticsActions.OnLongClick)?.action
                    ?: return result(found, actionName, false)
                performed = onLongClick.invoke()
            }
            "settext", "set_text" -> {
                val setText = config.opt(SemanticsActions.SetText)?.action
                    ?: return result(found, actionName, false)
                performed = setText.invoke(AnnotatedString(text.orEmpty()))
            }
            "scrollforward", "scroll_forward" ->
                performed = scroll(found, forward = true)
            "scrollbackward", "scroll_backward" ->
                performed = scroll(found, forward = false)
            else ->
                throw IllegalArgumentException(
                    "action must be click, longClick, scrollForward, scrollBackward or setText"
                )
        }
        return result(found, actionName, performed)
    }

    /** Scrolls the first node that exposes a ScrollBy action (a grid, list, pager or page). */
    fun performScrollable(root: View?, action: String, scopeTag: String? = null): JsonObject? {
        val scope = scopeTag?.let { find(root, it) }
        val found =
            if (scope != null) {
                findIn(scope.view, scope.node, 0) { config, _ ->
                    config.opt(SemanticsActions.ScrollBy) != null
                }
            } else {
                findFirst(root) { config -> config.opt(SemanticsActions.ScrollBy) != null }
            } ?: return null
        val performed = scroll(found, forward = !action.lowercase().startsWith("scrollbackward"))
        return result(found, action.lowercase(), performed)
    }

    private fun findScoped(root: View?, key: String, scopeTag: String?): ViewNode? {
        if (scopeTag == null) return find(root, key)
        val scope = find(root, scopeTag) ?: return null
        return findIn(scope.view, scope.node, 0) { config, node -> matches(config, node, key) }
    }

    private fun scroll(found: ViewNode, forward: Boolean): Boolean {
        val scrollBy = found.node.config.opt(SemanticsActions.ScrollBy)?.action
            ?: return false
        val height = found.node.boundsInRoot.height
        val step = (height * 0.8f).coerceAtLeast(120f)
        return scrollBy.invoke(0f, if (forward) step else -step)
    }

    private fun result(found: ViewNode, action: String, performed: Boolean): JsonObject =
        buildJsonObject {
            put("ok", performed)
            put("via", "semantics")
            put("action", action)
            put("nodeId", found.node.id)
            tagOf(found.node.config)?.let { put("tag", it) }
            textOf(found.node.config)?.let { put("text", it) }
            descOf(found.node.config)?.let { put("desc", it) }
            putBounds(found)
        }

    private fun walk(
        view: View,
        node: SemanticsNode,
        depth: Int,
        out: MutableList<JsonObject>,
        onTruncate: () -> Unit,
    ) {
        if (depth > MAX_DEPTH) {
            onTruncate()
            return
        }
        if (out.size >= MAX_NODES) {
            onTruncate()
            return
        }
        out.add(describe(view, node, depth))
        for (child in node.children) walk(view, child, depth + 1, out, onTruncate)
    }

    private fun find(root: View?, key: String): ViewNode? {
        // Prefer the most recently composed match: an overlay (viewer) is composed after the grid
        // beneath it, so a label like "Photo" resolves to the visible surface, never the hidden one.
        var best: ViewNode? = null
        for (view in composeViews(root)) {
            val owner = ownerOf(view) ?: continue
            collectMatches(view, owner.rootSemanticsNode, 0, key) { candidate ->
                if (best == null || candidate.node.id > best!!.node.id) best = candidate
            }
        }
        return best
    }

    private fun collectMatches(
        view: View,
        node: SemanticsNode,
        depth: Int,
        key: String,
        onMatch: (ViewNode) -> Unit,
    ) {
        if (depth > MAX_DEPTH) return
        val config = node.config
        if (matches(config, node, key)) onMatch(ViewNode(view, node))
        for (child in node.children) collectMatches(view, child, depth + 1, key, onMatch)
    }

    private fun findFirst(
        root: View?,
        predicate: (SemanticsConfiguration, SemanticsNode) -> Boolean,
    ): ViewNode? {
        for (view in composeViews(root)) {
            val owner = ownerOf(view) ?: continue
            findIn(view, owner.rootSemanticsNode, 0, predicate)?.let { return it }
        }
        return null
    }

    private fun findFirst(
        root: View?,
        predicate: (SemanticsConfiguration) -> Boolean,
    ): ViewNode? = findFirst(root) { config, _ -> predicate(config) }

    private fun findIn(
        view: View,
        node: SemanticsNode,
        depth: Int,
        predicate: (SemanticsConfiguration, SemanticsNode) -> Boolean,
    ): ViewNode? {
        if (depth > MAX_DEPTH) return null
        if (predicate(node.config, node)) return ViewNode(view, node)
        for (child in node.children) {
            findIn(view, child, depth + 1, predicate)?.let { return it }
        }
        return null
    }

    private fun matches(config: SemanticsConfiguration, node: SemanticsNode, key: String): Boolean =
        tagOf(config) == key ||
            labelMatches(textOf(config), key) ||
            labelMatches(descOf(config), key) ||
            roleOf(config)?.equals(key, ignoreCase = true) == true ||
            config.opt(SemanticsProperties.StateDescription)?.equals(key, ignoreCase = true) ==
                true ||
            "${node.id}" == key

    /**
     * Exact label first, then the merged-row prefix ("Group faces Finds the same person...").
     * Matching a substring anywhere would risk activating an unrelated row whose secondary text
     * happens to contain the phrase.
     */
    private fun labelMatches(value: String?, key: String): Boolean {
        if (value == null) return false
        if (value.equals(key, ignoreCase = true)) return true
        return value.length > key.length &&
            value.regionMatches(0, key, 0, key.length, ignoreCase = true) &&
            value[key.length] == ' '
    }

    /** All ComposeView / AndroidComposeView descendants of the window; popups may compose their own. */
    private fun composeViews(view: View?): List<View> {
        val out = ArrayList<View>(2)
        fun visit(current: View?) {
            if (current == null) return
            if (current::class.java.name.endsWith("AndroidComposeView")) out.add(current)
            if (current is android.view.ViewGroup) {
                for (i in 0 until current.childCount) visit(current.getChildAt(i))
            }
        }
        visit(view)
        return out
    }

    private fun describe(view: View, node: SemanticsNode, depth: Int): JsonObject =
        buildJsonObject {
            val config = node.config
            put("depth", depth)
            put("nodeId", node.id)
            tagOf(config)?.let { put("tag", it) }
            textOf(config)?.takeIf { it.isNotEmpty() }?.let { put("text", it) }
            descOf(config)?.takeIf { it.isNotEmpty() }?.let { put("desc", it) }
            roleOf(config)?.let { put("role", it) }
            put("clickable", config.opt(SemanticsActions.OnClick) != null)
            put("longClickable", config.opt(SemanticsActions.OnLongClick) != null)
            put("editable", config.opt(SemanticsActions.SetText) != null)
            put("scrollable", config.opt(SemanticsActions.ScrollBy) != null)
            put("enabled", config.opt(SemanticsProperties.Disabled) == null)
            put("selected", config.opt(SemanticsProperties.Selected) ?: false)
            put("heading", config.opt(SemanticsProperties.Heading) != null)
            config.opt(SemanticsProperties.ToggleableState)?.let {
                put("checkable", true)
                put("checked", it == androidx.compose.ui.state.ToggleableState.On)
            }
            putBounds(ViewNode(view, node))
            val actions =
                buildList {
                    if (config.opt(SemanticsActions.OnClick) != null) add("click")
                    if (config.opt(SemanticsActions.OnLongClick) != null) add("longClick")
                    if (config.opt(SemanticsActions.ScrollBy) != null) {
                        add("scrollForward")
                        add("scrollBackward")
                    }
                    if (config.opt(SemanticsActions.SetText) != null) add("setText")
                }
            putJsonArray("actions") { actions.forEach { add(it) } }
        }

    private fun kotlinx.serialization.json.JsonObjectBuilder.putBounds(found: ViewNode) {
        val bounds = found.node.boundsInRoot
        val location = IntArray(2)
        found.view.getLocationOnScreen(location)
        putJsonArray("bounds") {
            add(bounds.left + location[0])
            add(bounds.top + location[1])
            add(bounds.right + location[0])
            add(bounds.bottom + location[1])
        }
    }

    private fun tagOf(config: SemanticsConfiguration): String? =
        config.opt(SemanticsProperties.TestTag)

    private fun textOf(config: SemanticsConfiguration): String? =
        config
            .opt(SemanticsProperties.Text)
            ?.joinToString(" ")
            ?.takeIf { it.isNotBlank() }

    private fun descOf(config: SemanticsConfiguration): String? =
        config
            .opt(SemanticsProperties.ContentDescription)
            ?.joinToString(" ")
            ?.takeIf { it.isNotBlank() }

    private fun roleOf(config: SemanticsConfiguration): String? =
        config.opt(SemanticsProperties.Role)?.toString()?.lowercase()
}
