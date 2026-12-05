package app.luma.feature.memories

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.luma.core.model.MemoryId
import app.luma.core.model.MemoryType
import app.luma.designsystem.component.LumaIconWell
import app.luma.designsystem.component.LumaListRow
import app.luma.designsystem.icons.LumaIcons
import app.luma.feature.memories.state.MemoriesStateMapping
import app.luma.feature.memories.ui.MemoryShelf
import dev.zacsweers.metrox.viewmodel.metroViewModel

/**
 * Explore's page-level door to Memories. All owns the photographic discovery shelf; Explore keeps
 * one quiet row so the page stays reachable when the shelf is off or has no ready covers. The
 * supporting line is the same honest state the shelf would report, never a fabricated preview.
 */
@Composable
fun MemoriesExploreEntry(onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val viewModel: MemoriesViewModel = metroViewModel()
    val controller = viewModel.controller
    LaunchedEffect(controller) { controller.start() }
    LumaListRow(
        title = "Memories",
        supporting = MemoriesStateMapping.exploreCaption(controller.feed, controller.failed),
        leading = { LumaIconWell(LumaIcons.Clock, size = 44.dp) },
        showChevron = true,
        onClick = onOpen,
        modifier = modifier,
    )
}

/** A photographic shelf in All's scrolling header; the public name preserves existing callers. */
@Composable
fun AllMemoriesLine(
    onOpen: (MemoryId) -> Unit,
    modifier: Modifier = Modifier,
    onSeeAll: (() -> Unit)? = null,
    onOpenStory: ((MemoryId, FloatArray?) -> Unit)? = null,
    onOpenPerson: ((MemoryId) -> Unit)? = null,
) {
    val viewModel: MemoriesViewModel = metroViewModel()
    val controller = viewModel.controller
    LaunchedEffect(controller) { controller.start() }
    if (!controller.showOnAll) return
    val cards = MemoriesStateMapping.shelfCandidates(controller.feed)
    if (cards.isEmpty()) return
    MemoryShelf(
        cards = cards,
        thumbnails = viewModel.thumbnails,
        onOpen = { card, bounds ->
            when {
                card.type == MemoryType.PersonOverYears && onOpenPerson != null ->
                    onOpenPerson(card.id)
                onOpenStory != null -> onOpenStory(card.id, bounds)
                else -> onOpen(card.id)
            }
        },
        onSeeAll = onSeeAll,
        onVisible = controller::impression,
        modifier = modifier,
    )
}
