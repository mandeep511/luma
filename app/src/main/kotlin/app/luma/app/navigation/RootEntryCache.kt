package app.luma.app.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.navigation3.runtime.NavKey
import app.luma.feature.all.AllRoute
import app.luma.feature.folders.FoldersRoute
import app.luma.feature.search.ExploreRoute
import kotlinx.coroutines.delay

internal const val ROOT_RETENTION_MILLIS = 60_000L

/**
 * Keeps only root entry decorators warm. Offscreen roots are not composed or collecting UI flows;
 * their ViewModels, paging windows and saveable scroll anchors survive a short round trip.
 * Children (including Locked and viewers) are never retained after Back.
 */
@Composable
internal fun rememberRootEntryCache(
    active: List<NavKey>,
    retentionMillis: Long = ROOT_RETENTION_MILLIS,
): List<NavKey> {
    val cached = remember { mutableStateListOf<NavKey>() }
    val roots = active.filter(::isCacheableRoot)
    SideEffect {
        roots.forEach { if (it !in cached) cached.add(it) }
    }
    for (route in cached.toList()) {
        key(route) {
            val inUse = route in active
            LaunchedEffect(inUse) {
                if (!inUse) {
                    delay(retentionMillis)
                    cached.remove(route)
                }
            }
        }
    }
    return cached.filter { it !in active } + active
}

private fun isCacheableRoot(key: NavKey): Boolean =
    key is AllRoute || key is FoldersRoute || key is ExploreRoute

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
