package app.luma.feature.settings

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.luma.core.preferences.InternalKeys
import app.luma.core.preferences.ProviderKeys
import app.luma.core.preferences.SettingDescriptor
import app.luma.core.preferences.SettingKey
import app.luma.core.preferences.SettingKeys
import app.luma.core.preferences.SettingsRegistry
import app.luma.designsystem.component.LumaSnackbarHostState
import app.luma.designsystem.component.LumaSnackbarResult
import app.luma.feature.settings.search.SettingsSearchState
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** One page on the Settings stack. [arg] is the provider id for `provider`. */
@Immutable
data class SettingsDestination(
    val pageId: String,
    val arg: String? = null,
    /** Row to centre and highlight once (deep link or cross-link). */
    val highlight: String? = null,
)

/** A sheet request; [content] gets a dismiss callback. */
@Immutable
class SheetSpec(
    val title: String?,
    val content: @Composable ColumnScope.(dismiss: () -> Unit) -> Unit,
)

@Immutable
class DialogSpec(
    val title: String,
    val body: String?,
    val confirmLabel: String,
    val destructive: Boolean,
    val onConfirm: () -> Unit,
    /** Optional extra content, for example a checkbox for a second consequence. */
    val details: (@Composable ColumnScope.() -> Unit)? = null,
)

/**
 * Settings state holder shared by every page: navigation stack, sheet/dialog/snackbar hosts and
 * writes. Values are never held here; rows observe [SettingsEnvironment.store] per key.
 */
@Stable
class SettingsController(
    val env: SettingsEnvironment,
    val scope: CoroutineScope,
    initial: SettingsDestination = SettingsDestination("root"),
    /** Caller label for "Back to {caller}" when opened by a deep link. */
    val fromLabel: String? = null,
) {
    val stack = mutableStateListOf(initial)
    val current: SettingsDestination
        get() = stack.last()

    /**
     * Direction of the last stack change. Back must animate back even at depth 3+, so the
     * transition reads this event, never the remaining stack size (which is always > 1 after a pop
     * at depth >= 3).
     */
    var forward by mutableStateOf(true)
        private set

    // One subscription per Settings session, started by the Models panel's first collector.
    @OptIn(FlowPreview::class)
    internal val modelRows by lazy {
        val models = env.ai.models
        models
            .sample(250)
            .onStart { emit(models.value) }
            .distinctUntilChanged()
            .stateIn(scope, SharingStarted.WhileSubscribed(), models.value)
    }

    val snackbar = LumaSnackbarHostState()
    var sheet by mutableStateOf<SheetSpec?>(null)
        private set

    /**
     * The Library rows' host commands. `:app` installs real navigation/intent actions through
     * [SettingsScreen]; previews and tests keep the environment port's recording fakes.
     */
    var library: SettingsLibraryActions =
        SettingsLibraryActions(
            managePhotoAccess = { env.library.openPhotoAccess() },
            openTrash = { env.library.openTrash() },
            connectFolder = { env.library.addFolder() },
            openRecovery = { env.library.openRecovery() },
        )

    var dialog by mutableStateOf<DialogSpec?>(null)
        private set

    /** True when this Settings session started on a deep-linked page, not the root. */
    val deepLinked: Boolean = initial.pageId != "root"

    fun <T> observe(key: SettingKey<T>): StateFlow<T> = env.store.observe(key)

    /** Free space and attached volumes are facts, not settings: re-measure them on resume. */
    fun refreshDeviceFacts() {
        scope.launch { env.facts.refreshDeviceFacts() }
    }

    fun <T> set(key: SettingKey<T>, value: T) {
        scope.launch { write(key, value) }
    }

    /**
     * One write path. Search consent (`ai.understand_enabled`, `ai.model_downloads`) goes through
     * [SearchConsentPort] so the app can persist it, queue/cancel the real download and await the
     * durable acknowledgement. Everything else is a plain store write.
     */
    private suspend fun <T> write(key: SettingKey<T>, value: T) {
        if (
            key.id == SettingKeys.AiUnderstandEnabled.id ||
                key.id == SettingKeys.AiModelDownloads.id
        ) {
            writeSearchConsent(key, value)
        } else {
            env.store.set(key, value)
        }
    }

    @Suppress("UNCHECKED_CAST")
    private suspend fun <T> writeSearchConsent(key: SettingKey<T>, value: T) {
        try {
            val switch = key.id == SettingKeys.AiUnderstandEnabled.id
            val enabled =
                if (switch) value as Boolean else env.store.read(SettingKeys.AiUnderstandEnabled)
            val mobile =
                if (switch) env.store.read(SettingKeys.AiModelDownloads) == "any"
                else (value as String) == "any"
            if (!switch && !enabled) {
                // With understanding off the coordinator only cancels work; keep the network
                // choice for the next acceptance instead of losing it.
                env.store.set(SettingKeys.AiModelDownloads, if (mobile) "any" else "wifi")
            }
            env.searchConsent.setSearchConsent(enabled, mobile)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            snackbar.show(ConsentWriteFailed)
        }
    }

    /** Resets one setting and offers Undo ("{label} reset to {default} · Undo"). */
    fun <T> resetWithUndo(key: SettingKey<T>, label: String, defaultLabel: String) {
        val before = observe(key).value
        scope.launch {
            env.store.reset(key)
            val result = snackbar.show("$label reset to $defaultLabel", actionLabel = "Undo")
            if (result == LumaSnackbarResult.ActionPerformed) env.store.set(key, before)
        }
    }

    /**
     * A deep link whose intent is itself a change (the indexing notification's "Only while
     * charging"): apply it first, then the page opens on it and the snackbar offers Undo.
     */
    fun applyDeepLinkChange(settingId: String, token: String) {
        val d = SettingsRegistry.descriptor(settingId) ?: return
        @Suppress("UNCHECKED_CAST") val key = d.key as? SettingKey<Any?> ?: return
        val value = key.decode(token)
        if (!key.isValid(value)) return
        scope.launch {
            val before = env.store.read(key)
            write(key, value)
            val text =
                if (settingId == "ai.charging_only" && token == "true")
                    "Now works only while charging"
                else "${d.label} changed"
            val r = snackbar.show(text, actionLabel = "Undo")
            if (r == LumaSnackbarResult.ActionPerformed) write(key, before)
        }
    }

    fun open(pageId: String, arg: String? = null, highlight: String? = null) {
        forward = true
        stack.add(SettingsDestination(pageId, arg, highlight))
    }

    /** Opens the page that shows [settingId] (or its anchor) and highlights the row. */
    fun openSetting(settingId: String) {
        val d = SettingsRegistry.resolve(settingId) ?: return
        val arg = ProviderKeys.parse(settingId)?.first
        open(d.page, arg, d.anchor ?: d.id)
    }

    /** Pops one page; returns false when the stack is at its first page (leave Settings). */
    fun back(): Boolean {
        if (sheet != null) {
            sheet = null
            return true
        }
        if (stack.size <= 1) return false
        forward = false
        stack.removeAt(stack.lastIndex)
        return true
    }

    /** Breadcrumb tap: replaces the stack with the path to [pageId]. */
    fun replaceWithPath(pageId: String) {
        forward = false
        val path = SettingsRegistry.path(pageId).map { SettingsDestination(it.id) }
        stack.clear()
        stack.add(SettingsDestination("root"))
        stack.addAll(path)
    }

    fun consumeHighlight() {
        val last = stack.last()
        if (last.highlight != null) stack[stack.lastIndex] = last.copy(highlight = null)
    }

    fun showSheet(title: String?, content: @Composable ColumnScope.(dismiss: () -> Unit) -> Unit) {
        sheet = SheetSpec(title, content)
    }

    fun dismissSheet() {
        sheet = null
    }

    fun confirm(
        title: String,
        body: String?,
        confirmLabel: String,
        destructive: Boolean = true,
        details: (@Composable ColumnScope.() -> Unit)? = null,
        onConfirm: () -> Unit,
    ) {
        dialog = DialogSpec(title, body, confirmLabel, destructive, onConfirm, details)
    }

    fun dismissDialog() {
        dialog = null
    }

    fun message(text: String, actionLabel: String? = null, onAction: (() -> Unit)? = null) {
        scope.launch {
            val r = snackbar.show(text, actionLabel = actionLabel)
            if (r == LumaSnackbarResult.ActionPerformed) onAction?.invoke()
        }
    }

    /** Default for action rows nobody has implemented yet: confirm what would happen. */
    fun performAction(descriptor: SettingDescriptor) {
        message(descriptor.label)
    }

    val labsEnabled: StateFlow<Boolean>
        get() = observe(InternalKeys.LabsEnabled)

    val search: SettingsSearchState by lazy { SettingsSearchState(scope, labsEnabled) }

    private val pageChanged = ConcurrentHashMap<String, StateFlow<Boolean>>()

    /** True when any counted setting on [pageId] or its child pages differs from default. */
    fun pageChanged(pageId: String): StateFlow<Boolean> =
        pageChanged.getOrPut(pageId) {
            val ids = SettingsPages.countedIdsUnder(pageId)
            env.store.changed
                .map { changed -> ids.any { it in changed } }
                .distinctUntilChanged()
                .stateIn(scope, SharingStarted.Eagerly, false)
        }
}

/** Precomputed page relations. */
object SettingsPages {
    private val childPages: Map<String, List<String>> =
        SettingsRegistry.pages.filter { it.parent != null }.groupBy({ it.parent!! }, { it.id })

    private val countedByPage: Map<String, Set<String>> =
        SettingsRegistry.descriptors
            .filter { it.countsAsChanged }
            .groupBy({ it.page }, { it.id })
            .mapValues { it.value.toSet() }

    private val under = ConcurrentHashMap<String, Set<String>>()

    fun countedIdsUnder(pageId: String): Set<String> =
        under.getOrPut(pageId) {
            buildSet {
                val queue = ArrayDeque(listOf(pageId))
                while (queue.isNotEmpty()) {
                    val p = queue.removeFirst()
                    countedByPage[p]?.let(::addAll)
                    childPages[p]?.let(queue::addAll)
                }
            }
        }
}

/** Shown when the download/indexing owner cannot acknowledge a consent change. */
private const val ConsentWriteFailed =
    "Couldn't save that change. Check storage and connection, then try again."
