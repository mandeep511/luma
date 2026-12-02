package app.luma.core.common.automation

/**
 * One addressable node in the live UI.
 *
 * A node is created by `Modifier.lumaNode(...)` (core:designsystem). It carries the stable [id] an
 * agent addresses, a human [label], the semantic [role], its latest window [bounds] and, when the
 * component supplied one, the exact [onClick] lambda to invoke. The callback is the real production
 * action, so invoking a node is equivalent to a tap but never depends on coordinates, animation
 * state or the element being on screen at a particular pixel.
 *
 * Instances are owned by the composition that registered them; [AutomationRegistry] only keeps
 * weak-ish references until that composition disposes. All mutable fields are volatile and the
 * registry synchronizes structural changes, because the automation provider reads them from a
 * binder thread while the UI writes them from the main thread.
 */
class AutomationNode internal constructor(
    val id: String,
    val label: String?,
    val role: String?,
) {
    // These three are written by the design system (`Modifier.lumaNode`), which is a different
    // module, so they cannot be `internal`: the registry owns their storage, the component owns
    // their values. Everything else about the node stays read-only to features.
    @Volatile var onClick: (() -> Unit)? = null

    @Volatile var enabled: Boolean = true

    @Volatile internal var left: Float = 0f

    @Volatile internal var top: Float = 0f

    @Volatile internal var right: Float = 0f

    @Volatile internal var bottom: Float = 0f

    val actionable: Boolean
        get() = enabled && onClick != null

    val hasBounds: Boolean
        get() = right > left && bottom > top

    /** Window-space bounds as left, top, right, bottom; null until the node has been laid out. */
    fun boundsOrNull(): FloatArray? =
        if (hasBounds) floatArrayOf(left, top, right, bottom) else null

    /** Window-space bounds; written by the design system's layout callback. */
    fun place(l: Float, t: Float, r: Float, b: Float) {
        left = l
        top = t
        right = r
        bottom = b
    }
}

/**
 * The one registry of automation-addressable UI nodes, shared by every feature module.
 *
 * This is deliberately a process singleton: the app has one window, and the content provider that
 * serves agent commands needs one place to look. Duplicate ids are allowed because cached root
 * screens stay composed; [snapshot] returns the most recently placed visible instance for an id, and
 * [click] prefers the most recently placed actionable instance.
 */
object AutomationRegistry {
    private val lock = Any()
    private val byId = LinkedHashMap<String, MutableList<AutomationNode>>()

    /** Registers one node. Call [detach] from the composition's `onDispose`. */
    fun attach(id: String, label: String? = null, role: String? = null): AutomationNode {
        val node = AutomationNode(id, label, role)
        synchronized(lock) { byId.getOrPut(id) { ArrayList(2) }.add(node) }
        return node
    }

    fun detach(node: AutomationNode) {
        synchronized(lock) {
            val list = byId[node.id] ?: return
            list.remove(node)
            if (list.isEmpty()) byId.remove(node.id)
        }
    }

    fun find(id: String): AutomationNode? {
        synchronized(lock) {
            val list = byId[id] ?: return null
            return list.lastOrNull { it.hasBounds } ?: list.lastOrNull()
        }
    }

    /** All ids with their preferred instance, most recently registered first within an id. */
    fun snapshot(): List<AutomationNode> {
        synchronized(lock) {
            return byId.values.mapNotNull { list ->
                list.lastOrNull { it.hasBounds } ?: list.lastOrNull()
            }
        }
    }

    /**
     * Invokes the node's production action. Must be called on the main thread; the automation
     * runtime marshals it there. Returns false when the id is unknown or not currently actionable.
     */
    fun click(id: String): Boolean {
        val node = find(id) ?: return false
        if (!node.enabled) return false
        val action = node.onClick ?: return false
        action()
        return true
    }

    fun clear() {
        synchronized(lock) { byId.clear() }
    }
}

/** One line in the automation trace, mirrored to logcat under [TAG] and served by the provider. */
data class AutomationEvent(
    val sequence: Long,
    val atMillis: Long,
    val type: String,
    val message: String,
)

/**
 * A small ring of what the app has done. Navigation, provider commands and node activations land
 * here, so an agent can correlate an action with the screen it produced without a screen recording.
 */
object AutomationEventLog {
    const val TAG: String = "LumaAutomation"

    private const val CAPACITY = 200

    private val lock = Any()
    private val events = ArrayDeque<AutomationEvent>(CAPACITY)
    private var next = 1L

    fun record(type: String, message: String = "") {
        synchronized(lock) {
            val event = AutomationEvent(next++, System.currentTimeMillis(), type, message)
            if (events.size == CAPACITY) events.removeFirst()
            events.addLast(event)
        }
    }

    fun since(sequence: Long): List<AutomationEvent> =
        synchronized(lock) { events.filter { it.sequence > sequence } }

    fun latestSequence(): Long = synchronized(lock) { next - 1 }

    fun clear() {
        synchronized(lock) { events.clear() }
    }
}
