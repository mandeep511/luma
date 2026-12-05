package app.luma.feature.memories.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.luma.core.imageloading.ThumbnailPipeline
import app.luma.core.imageloading.compose.ThumbnailPainter
import app.luma.core.imageloading.compose.thumbnail
import app.luma.core.model.MemoryCard
import app.luma.core.model.MemoryId
import app.luma.designsystem.component.LumaImage
import app.luma.designsystem.component.LumaLinkButton
import app.luma.designsystem.component.rootSwipeGuard
import app.luma.designsystem.foundation.LocalRootPageInteracting
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.foundation.lumaClickable
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.memories.state.MemoryCopy
import app.luma.feature.memories.state.stableMemoryShelf

private class ShelfBounds(var rect: Rect? = null)

/** Shared photographic entry. Eligibility is uncapped; at most six stories are displayed. */
@Composable
internal fun MemoryShelf(
    cards: List<MemoryCard>,
    thumbnails: ThumbnailPipeline,
    onOpen: (MemoryCard, FloatArray?) -> Unit,
    onSeeAll: (() -> Unit)?,
    modifier: Modifier = Modifier,
    onVisible: (MemoryId) -> Unit = {},
) {
    val list = rememberLazyListState()
    val rootInteracting = LocalRootPageInteracting.current
    var settled by remember { mutableStateOf(emptyList<MemoryCard>()) }
    val visible = stableMemoryShelf(settled, cards, list.isScrollInProgress || rootInteracting())
    SideEffect { if (settled != visible) settled = visible }
    if (visible.isEmpty()) return
    Column(modifier.fillMaxWidth().rootSwipeGuard().padding(bottom = 16.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LumaText(
                "Memories",
                style = LumaTheme.typography.section,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            if (onSeeAll != null) LumaLinkButton("See all", onClick = onSeeAll, quiet = true)
        }
        LazyRow(
            state = list,
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(visible, key = { it.id.value }, contentType = { "memory-cover" }) { card ->
                LaunchedEffect(card.id) { onVisible(card.id) }
                ShelfCover(card, thumbnails, onOpen)
            }
        }
    }
}

@Composable
private fun ShelfCover(
    card: MemoryCard,
    thumbnails: ThumbnailPipeline,
    onOpen: (MemoryCard, FloatArray?) -> Unit,
) {
    val density = LocalDensity.current
    val width = if (density.fontScale > 1.3f) 176.dp else 144.dp
    val height = if (density.fontScale > 1.3f) 216.dp else 176.dp
    val sizePx = with(density) { height.roundToPx() }
    val painter =
        remember(card.coverMediaId, card.coverUri, card.coverRevision) { ThumbnailPainter() }
    val copy = remember(card) { MemoryCopy.card(card) }
    val bounds = remember { ShelfBounds() }
    val colors = LumaTheme.colors
    val shape = LumaTheme.shapes.image
    val reduced = LumaTheme.motion.reduced
    Box(
        Modifier.width(width)
            .height(height)
            .clip(shape)
            .onGloballyPositioned {
                val point = it.positionInRoot()
                bounds.rect =
                    Rect(point.x, point.y, point.x + it.size.width, point.y + it.size.height)
            }
            .lumaClickable(shape = shape) {
                val origin =
                    if (reduced) null
                    else bounds.rect?.let { floatArrayOf(it.left, it.top, it.right, it.bottom) }
                onOpen(card, origin)
            }
            .semantics(mergeDescendants = true) { contentDescription = copy.description }
    ) {
        LumaImage(
            painter = painter,
            shape = shape,
            contentScale = ContentScale.Crop,
            placeholder = colors.surfacePlaceholder,
            modifier =
                Modifier.fillMaxSize()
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
        Box(
            Modifier.fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Transparent, colors.mediaBadgeScrim.copy(alpha = .88f))
                    )
                )
        )
        Column(Modifier.align(Alignment.BottomStart).padding(12.dp).clearAndSetSemantics {}) {
            LumaText(
                copy.title,
                style = LumaTheme.typography.body,
                color = colors.onMedia,
                maxLines = 2,
            )
            LumaText(
                copy.kickerLabel,
                style = LumaTheme.typography.caption,
                color = colors.onMedia,
                maxLines = 2,
            )
        }
    }
}
