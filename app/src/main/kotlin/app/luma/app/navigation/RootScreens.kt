package app.luma.app.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.navigation3.runtime.NavKey
import app.luma.feature.all.AllRoute
import app.luma.feature.folders.FoldersRoute
import app.luma.feature.folders.FoldersScope
import app.luma.feature.search.ExploreRoute

/**
 * The three root pages, composed once and kept alive while the user moves between them.
 *
 * A root joins the layer on its first visit and then stays composed for the session. The active
 * root fills the screen; a visited-but-hidden root is **measured at the same constraints** - so its
 * ViewModel, paging position, composed subtree and measured layout survive a tab switch - but it
 * reports a zero-size layout and is never placed, which means it cannot be drawn, hit by a pointer,
 * or read by accessibility while hidden. That is the whole reason this exists: a returning tab must
 * not pay a composition/measure pass, and it must never leak a touch or a screen-reader node.
 *
 * Draw state is deliberately not preserved: Compose re-records visible content every frame anyway,
 * so a hidden page has nothing cheaper to hand back on activation.
 *
 * [activeIndex] is the dock position (0 All, 1 Folders, 2 Explore). The caller renders exactly
 * three slots, in that order; inactive slots stay composed, never duplicated.
 */
@Composable
fun RootScreens(
    activeIndex: Int,
    modifier: Modifier = Modifier,
    content: @Composable (index: Int) -> Unit,
) {
    // A root joins the layer on its first visit, not at launch: composing three pages on the first
    // frame would charge startup for pages the user may never open. A visited root is never dropped.
    var visited by remember { mutableStateOf(setOf(activeIndex)) }
    LaunchedEffect(activeIndex) { if (activeIndex !in visited) visited = visited + activeIndex }
    Box(modifier) {
        for (index in 0 until ROOT_COUNT) {
            val active = index == activeIndex
            // The incoming root composes in the same frame as the switch, before `visited` catches up.
            if (!active && index !in visited) continue
            Box(
                Modifier.fillMaxSize()
                    .then(if (active) Modifier else HiddenRoot)
                    .then(if (active) Modifier else Modifier.clearAndSetSemantics {})
            ) {
                content(index)
            }
        }
    }
}

/**
 * Measures its child with the constraints the visible root would get, then reports an empty layout
 * and places nothing. A `Layout` modifier rather than a conditional wrapper: the subtree keeps the
 * same node and parent, so switching visibility never disposes the page.
 */
private val HiddenRoot: Modifier =
    Modifier.layout { measurable, constraints ->
        // Measured, not placed: layout stays warm for activation, and a node with no bounds cannot
        // be hit or drawn.
        measurable.measure(constraints)
        layout(0, 0) {}
    }

private const val ROOT_COUNT = 3
/**
 * The root the layer shows: the topmost root in the back stack, so a child route on top (viewer,
 * settings, a folder) leaves its root visible beneath, and All when the stack holds no root.
 */
internal fun activeRootOf(stack: List<NavKey>): Int =
    stack.asReversed().firstNotNullOfOrNull(::rootIndexOf) ?: 0

private fun rootIndexOf(key: NavKey): Int? =
    when (key) {
        is AllRoute -> 0
        is FoldersRoute -> 1
        is ExploreRoute -> 2
        else -> null
    }

/**
 * The physical Folders root the layer owns. A Collections entry is a second FoldersRoute pushed
 * above it: the layer must not render it, because a composed page keeps its first `initialScope`.
 */
internal fun layerFoldersRoute(stack: List<NavKey>): FoldersRoute? =
    stack.filterIsInstance<FoldersRoute>().firstOrNull { it.initialScope == FoldersScope.Folders }

/** True for a Folders entry that renders its own screen because the layer does not own it. */
internal fun FoldersRoute.drawnByEntry(): Boolean = initialScope == FoldersScope.Collections