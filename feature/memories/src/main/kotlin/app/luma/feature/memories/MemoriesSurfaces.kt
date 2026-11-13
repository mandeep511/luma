package app.luma.feature.memories

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.luma.core.imageloading.ThumbnailPipeline
import app.luma.core.imageloading.compose.ThumbnailPainter
import app.luma.core.imageloading.compose.thumbnail
import app.luma.core.model.MemoryCard
import app.luma.core.model.MemoryId
import app.luma.designsystem.component.LumaImage
import app.luma.designsystem.component.LumaSpaceCard
import app.luma.designsystem.foundation.LumaIcon
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.foundation.lumaClickable
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.memories.state.MemoriesStateMapping
import dev.zacsweers.metrox.viewmodel.metroViewModel

/**
 * Explore › Memories. Pinned by default, editable like any other space in the next slice; here it
 * is a real entry with an honest supporting line and up to three covers. It never shows a fake
 * frame or a fabricated count.
 */
@Composable
fun MemoriesExploreCard(onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val viewModel: MemoriesViewModel = metroViewModel()
    val controller = viewModel.controller
    LaunchedEffect(controller) { controller.start() }
    val feed = controller.feed
    LumaSpaceCard(
        title = "Memories",
        onClick = onOpen,
        modifier = modifier,
        caption = MemoriesStateMapping.exploreCaption(feed, controller.failed),
        seeAllLabel = null,
    ) {
        val covers = feed?.cards?.filter { it.coverMediaId != null }?.take(3).orEmpty()
        if (covers.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (card in covers) {
                    ExploreCover(card, viewModel.thumbnails, Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun ExploreCover(card: MemoryCard, thumbnails: ThumbnailPipeline, modifier: Modifier) {
    val density = androidx.compose.ui.platform.LocalDensity.current
    val sizePx = with(density) { 96.dp.toPx().toInt() }
    val painter = androidx.compose.runtime.remember(card.coverMediaId) { ThumbnailPainter() }
    LumaImage(
        painter,
        modifier =
            modifier
                .aspectRatio(1f)
                .thumbnail(
                    pipeline = thumbnails,
                    painter = painter,
                    mediaId = card.coverMediaId?.value ?: 0L,
                    revision = card.coverRevision,
                    rotationDegrees = card.coverRotationDegrees,
                    uri = card.coverUri.orEmpty(),
                    sizePx = sizePx,
                ),
    )
}

/**
 * The All header line. It is part of the scrolling title item, so it never changes the grid's
 * geometry, and it only exists when an exact On this day story is in the persisted feed.
 */
@Composable
fun AllMemoriesLine(onOpen: (MemoryId) -> Unit, modifier: Modifier = Modifier) {
    val viewModel: MemoriesViewModel = metroViewModel()
    val controller = viewModel.controller
    LaunchedEffect(controller) { controller.start() }
    val card = MemoriesStateMapping.allLine(controller.feed) ?: return
    val text = MemoriesStateMapping.allLineText(card) ?: return
    if (!controller.showOnAll) return
    val description = "$text. Opens this memory."
    Row(
        modifier
            .fillMaxWidth()
            .height(48.dp)
            .lumaClickable(role = Role.Button, onClick = { onOpen(card.id) })
            .semantics {
                contentDescription = description
                role = Role.Button
            }
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LumaText(
            text,
            style = LumaTheme.typography.body,
            color = LumaTheme.colors.content,
            maxLines = 2,
            modifier = Modifier.weight(1f).clearAndSetSemantics {},
        )
        Spacer(Modifier.width(8.dp))
        LumaIcon(
            LumaIcons.ChevronRight,
            contentDescription = null,
            tint = LumaTheme.colors.contentSecondary,
            size = 16.dp,
        )
    }
}
