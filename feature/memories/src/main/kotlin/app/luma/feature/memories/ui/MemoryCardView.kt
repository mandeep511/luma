package app.luma.feature.memories.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.luma.core.imageloading.ThumbnailPipeline
import app.luma.core.imageloading.compose.ThumbnailPainter
import app.luma.core.imageloading.compose.thumbnail
import app.luma.designsystem.component.LumaIconButton
import app.luma.designsystem.component.LumaImage
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.memories.state.MemoryCardCopy
import app.luma.feature.memories.state.MemoryCardVariant
import kotlin.math.max

private class CardBounds {
    var rect: Rect? = null
}

/**
 * One memory card. The cover is the only decoration: no surface, no elevation, no type on the
 * photo. The whole card is one TalkBack node; the overflow is a custom action and a hover/focus
 * affordance, never a second node.
 *
 * @param onOpen receives the card's root bounds so the story can fly from it; null is passed when
 *   the surface has no flight (reduced motion).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun MemoryCardView(
    copy: MemoryCardCopy,
    thumbnails: ThumbnailPipeline,
    onOpen: (Rect?) -> Unit,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
    onVisible: () -> Unit = {},
    coverAspectRatio: Float? = null,
) {
    val colors = LumaTheme.colors
    val motion = LumaTheme.motion
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    var focused by remember { mutableStateOf(false) }
    val bounds = remember { CardBounds() }
    val scale by
        animateFloatAsState(
            if (pressed) 0.975f else 1f,
            if (pressed) motion.pressIn else motion.pressOut,
            label = "memory-press",
        )
    // Animate 0..1 and apply the 6% wash in the layer: the press must not recompose the card (and
    // its text and cover) once per frame.
    val wash = animateFloatAsState(if (pressed) 1f else 0f, motion.pressIn, label = "wash")

    val aspect =
        coverAspectRatio
            ?: when (copy.variant) {
                MemoryCardVariant.Hero -> 4f / 5f
                MemoryCardVariant.Standard -> 3f / 2f
                MemoryCardVariant.Portrait -> 1f
            }
    val shape = LumaTheme.shapes.image

    Column(
        modifier
            .fillMaxWidth()
            .onFocusChanged { focused = it.isFocused }
            .semantics(mergeDescendants = true) {
                contentDescription = copy.description
                role = Role.Button
                customActions =
                    listOf(
                        CustomAccessibilityAction("More actions") {
                            onMore()
                            true
                        }
                    )
            }
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onLongClick = onMore,
                onClick = {
                    onVisible()
                    onOpen(bounds.rect)
                },
            )
    ) {
        LumaText(
            copy.kickerLabel,
            style = LumaTheme.typography.caption,
            color = colors.contentSecondary,
            maxLines = 2,
            modifier = Modifier.padding(start = 2.dp).clearAndSetSemantics {},
        )
        Spacer(Modifier.height(8.dp))
        // 2dp reserved for the focus ring: focus never reflows the card.
        Box(
            Modifier.fillMaxWidth()
                .padding(2.dp)
                .border(
                    2.dp,
                    if (focused) colors.focusRing else Color.Transparent,
                    shape,
                )
        ) {
            BoxWithConstraints(
                Modifier.fillMaxWidth()
                    .aspectRatio(aspect)
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                    }
                    .onGloballyPositioned {
                        val p = it.positionInRoot()
                        bounds.rect = Rect(p.x, p.y, p.x + it.size.width, p.y + it.size.height)
                    }
            ) {
                val widthPx = constraints.maxWidth
                val heightPx = (constraints.maxWidth / aspect).toInt()
                val sizePx = max(widthPx, heightPx)
                val painter = remember(copy.coverMediaId, copy.coverUri, copy.coverRevision) { ThumbnailPainter() }
                LumaImage(
                    painter,
                    shape = shape,
                    contentScale = ContentScale.Crop,
                    placeholder = colors.surfacePlaceholder,
                    modifier =
                        Modifier.fillMaxSize()
                            .thumbnail(
                                pipeline = thumbnails,
                                painter = painter,
                                mediaId = copy.coverMediaId?.value ?: 0L,
                                revision = copy.coverRevision,
                                rotationDegrees = copy.coverRotationDegrees,
                                uri = copy.coverUri.orEmpty(),
                                sizePx = sizePx,
                            ),
                )
                Box(
                    Modifier.fillMaxSize()
                        .graphicsLayer { alpha = wash.value * WASH_ALPHA }
                        .background(colors.accent, shape)
                )
                if (copy.partSeen) {
                    Box(
                        Modifier.align(Alignment.BottomStart)
                            .fillMaxWidth(copy.seenFraction)
                            .height(2.dp)
                            .background(colors.accent)
                    )
                }
                if (hovered || focused) {
                    LumaIconButton(
                        LumaIcons.MoreVert,
                        contentDescription = "More actions",
                        onClick = onMore,
                        modifier = Modifier.align(Alignment.TopEnd).padding(4.dp),
                        style = app.luma.designsystem.component.LumaIconButtonStyle.Tonal,
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        LumaText(
            copy.title,
            style =
                if (copy.variant == MemoryCardVariant.Hero) LumaTheme.typography.headline
                else LumaTheme.typography.section,
            maxLines = 2,
            modifier = Modifier.padding(horizontal = 2.dp).clearAndSetSemantics {},
        )
        Spacer(Modifier.height(2.dp))
        LumaText(
            copy.meta,
            style = LumaTheme.typography.body,
            color = colors.contentSecondary,
            maxLines = 3,
            modifier = Modifier.padding(horizontal = 2.dp).clearAndSetSemantics {},
        )
    }
}

/** The card press wash: the same quiet 6% accent as the shared indication, applied as a layer. */
private const val WASH_ALPHA = 0.06f
