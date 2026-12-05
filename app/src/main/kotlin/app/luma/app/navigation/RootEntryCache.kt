package app.luma.app.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.lifecycle.viewmodel.ViewModelStoreProvider
import androidx.lifecycle.viewmodel.compose.rememberViewModelStoreProvider
import androidx.navigation3.runtime.NavKey
import app.luma.feature.all.AllRoute
import app.luma.feature.folders.CollectionRoute
import app.luma.feature.folders.FolderDetailRoute
import app.luma.feature.folders.FoldersRoute
import app.luma.feature.folders.RecentlyDeletedRoute
import app.luma.feature.folders.SourcesRoute
import app.luma.feature.memories.MemoriesPersonRoute
import app.luma.feature.memories.MemoriesRoute
import app.luma.feature.memories.MemoriesStoryRoute
import app.luma.feature.people.PeopleRoute
import app.luma.feature.people.PersonRoute
import app.luma.feature.search.DocumentsRoute
import app.luma.feature.search.ExploreRoute
import app.luma.feature.search.ThingsRoute
import app.luma.feature.wardrobe.OutfitRoute
import app.luma.feature.wardrobe.TripCapsuleRoute
import app.luma.feature.wardrobe.WardrobeItemRoute
import app.luma.feature.wardrobe.WardrobeRoute
import kotlinx.coroutines.delay

/** How long a page keeps its ViewModel and saved state after Back. */
internal const val PAGE_RETENTION_MILLIS = 60_000L

/** The most inactive pages kept warm at once, oldest first. Roots and the active stack are never capped. */
internal const val PAGE_CACHE_SIZE = 8

/**
 * Keeps recently visited pages warm: their ViewModels, paging windows and saveable scroll/selection
 * anchors survive Back for [retentionMillis], bounded by [PAGE_CACHE_SIZE] and never composed while
 * they are not on the back stack.
 *
 * This is the difference between a page that repaints from nothing and one that returns exactly as
 * it was left. The roots are always eligible and are kept for the session: the dock can return to
 * All, Folders or Explore at any time, and rebuilding one after a minute of viewing is exactly the
 * repaint the owner reported. Content pages (a folder, a collection, a person, a memory, a wardrobe
 * piece, a browse list) keep the [retentionMillis] window; tasks with their own lifecycle are never
 * retained: a viewer, editor, settings page, search, picker or the Locked door must start fresh and
 * own their own state.
 */
@Composable
internal fun rememberPageCache(
    active: List<NavKey>,
    retentionMillis: Long = PAGE_RETENTION_MILLIS,
): List<NavKey> {
    val cached = remember { mutableStateListOf<NavKey>() }
    // Recency is a plain map, deliberately not snapshot state: touching it on every composition
    // must not invalidate the composition. Only a genuine add/remove changes `cached`.
    val lastUsed = remember { HashMap<NavKey, Long>() }
    val clock = remember { longArrayOf(0L) }
    val retainable = active.filter(::isRetainable)
    SideEffect {
        val activeSet = active.toHashSet()
        retainable.forEach { route ->
            if (route !in cached) cached.add(route)
            lastUsed[route] = ++clock[0]
        }
        if (cached.size > PAGE_CACHE_SIZE) {
            while (cached.size > PAGE_CACHE_SIZE) {
                var victim: NavKey? = null
                var oldest = Long.MAX_VALUE
                for (route in cached) {
                    if (route in activeSet || isRoot(route)) continue
                    val used = lastUsed[route] ?: 0L
                    if (used < oldest) {
                        oldest = used
                        victim = route
                    }
                }
                val evicted = victim ?: break
                cached.remove(evicted)
            }
        }
        // A TTL removal also leaves its recency behind; keep the map as small as the cache.
        lastUsed.keys.retainAll(cached.toSet())
    }
    for (route in cached.toList()) {
        key(route) {
            val inUse = route in active
            LaunchedEffect(inUse) {
                // Roots are the three pages the dock can always return to; a minute in the viewer
                // must not turn Folders back into a first visit. Their ViewModels are a few
                // hundred catalog rows, not image pixels.
                if (!inUse && !isRoot(route)) {
                    delay(retentionMillis)
                    cached.remove(route)
                }
            }
        }
    }
    return cached.filter { it !in active } + active
}

/** The dock's three destinations. Never expired or evicted; always cheap to keep. */
private fun isRoot(key: NavKey): Boolean =
    key is AllRoute || key is FoldersRoute || key is ExploreRoute

/**
 * The host's entry point. It began as a root-only cache; since 25 November 2026 it retains the
 * browsable child pages too (see [isRetainable]), which is what stops a folder or a person from
 * repainting from nothing on every Back. The name stays because it is the navigation entry seam.
 */
@Composable
internal fun rememberRootEntryCache(
    active: List<NavKey>,
    retentionMillis: Long = PAGE_RETENTION_MILLIS,
): List<NavKey> = rememberPageCache(active, retentionMillis)

/**
 * Holds a reference token for every page the cache keeps, and returns the provider those stores
 * live in.
 *
 * Navigation3's ViewModel store is reference-counted: the decorator clears a page's store as soon
 * as it is popped from the displayed entries, and an uncomposed page's own token is released too.
 * Without a second reference a "cached" page therefore came back with a brand-new ViewModel - the
 * cache held a route, not a page. A token per retained key keeps the store alive until the cache
 * really drops the page; [ViewModelStoreProvider.clearKey] is idempotent and only removes at zero
 * references.
 */
@Composable
internal fun rememberPinnedPageStores(keys: List<NavKey>): ViewModelStoreProvider {
    val provider = rememberViewModelStoreProvider()
    val pins = remember(provider) { HashMap<NavKey, ViewModelStoreProvider.ReferenceToken>() }
    SideEffect {
        val wanted = keys.toHashSet()
        for (key in pins.keys.toList()) {
            if (key !in wanted) {
                pins.remove(key)?.close()
                provider.clearKey(key)
            }
        }
        for (key in keys) {
            if (key !in pins) pins[key] = provider.acquireToken(key)
        }
    }
    DisposableEffect(provider) {
        onDispose {
            pins.values.forEach { it.close() }
            pins.clear()
        }
    }
    return provider
}

/**
 * Pages a person can come back to and expect to find as they left it. Anything not listed here is
 * a task: it owns a result, a draft or a security boundary, and a warm copy would be a second
 * source of truth.
 */
private fun isRetainable(key: NavKey): Boolean =
    when (key) {
        is AllRoute,
        is FoldersRoute,
        is ExploreRoute,
        is FolderDetailRoute,
        is CollectionRoute,
        RecentlyDeletedRoute,
        SourcesRoute,
        is PeopleRoute,
        is PersonRoute,
        is MemoriesRoute,
        is MemoriesStoryRoute,
        is MemoriesPersonRoute,
        is WardrobeRoute,
        is WardrobeItemRoute,
        is OutfitRoute,
        is TripCapsuleRoute,
        is DocumentsRoute,
        is ThingsRoute -> true
        else -> false
    }

/** Suppress a switch's accidental second up-event; deliberate reselect still scrolls to top. */
internal class RootTapGate {
    private var switchedAt = Long.MIN_VALUE
    private var switchedTo = -1

    fun accept(index: Int, currentIndex: Int, nowMillis: Long): Boolean {
        if (index != currentIndex) {
            switchedTo = index
            switchedAt = nowMillis
            return true
        }
        return index != switchedTo || nowMillis - switchedAt >= 300L
    }
}
