package app.luma.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.paint
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.luma.designsystem.foundation.LumaIcon
import app.luma.designsystem.foundation.LumaSurface
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.foundation.lumaClickable
import app.luma.designsystem.foundation.lumaSkeleton
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme

/** Cropped image in [shape] with the placeholder fill behind it while loading. */
@Composable
fun LumaImage(
    painter: Painter?,
    modifier: Modifier = Modifier,
    shape: Shape = LumaTheme.shapes.image,
    contentScale: ContentScale = ContentScale.Crop,
    placeholder: Color = LumaTheme.colors.surfacePlaceholder,
) {
    Box(
        modifier
            .clip(shape)
            .background(placeholder)
            .then(
                if (painter != null) Modifier.paint(painter, contentScale = contentScale)
                else Modifier
            )
    )
}

/**
 * Physical folder card (mock 04, conflict #17): bare square cover (spec: "coherent square covers")
 * with no card container, name and "count · source" below, overflow beside the label. Pinned shows
 * a pin button on the cover. Unavailable (SD card out) stays listed with an offline badge and an
 * explanation; it's never styled like deletion.
 */
@Composable
fun LumaFolderCard(
    name: String,
    caption: String,
    cover: Painter?,
    onClick: () -> Unit,
    onOverflow: () -> Unit,
    modifier: Modifier = Modifier,
    pinned: Boolean = false,
    onTogglePin: (() -> Unit)? = null,
    unavailableText: String? = null,
    /**
     * A cover exists but its pixels are still arriving. The slot draws the shared skeleton sweep
     * instead of a bare placeholder, so a cold open reads as loading rather than as an empty card
     * that later pops.
     */
    coverLoading: Boolean = false,
) {
    val colors = LumaTheme.colors
    Column(modifier) {
        Box(
            Modifier.fillMaxWidth()
                .aspectRatio(1f)
                .lumaClickable(shape = LumaTheme.shapes.image, onClick = onClick)
        ) {
            if (coverLoading) {
                Box(Modifier.matchParentSize().lumaSkeleton(LumaTheme.shapes.image))
            }
            LumaImage(cover, Modifier.fillMaxWidth().aspectRatio(1f))
            when {
                unavailableText != null ->
                    Box(
                        Modifier.align(Alignment.TopEnd)
                            .padding(8.dp)
                            .size(36.dp)
                            .background(
                                colors.content.copy(alpha = 0.62f),
                                LumaTheme.shapes.circle,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        LumaIcon(
                            LumaIcons.CloudOff,
                            "Unavailable",
                            tint = colors.onMedia,
                            size = 20.dp,
                        )
                    }
                pinned ->
                    LumaIconButton(
                        LumaIcons.Pin,
                        contentDescription = "Unpin $name",
                        onClick = onTogglePin ?: {},
                        style = LumaIconButtonStyle.OnMedia,
                        visualSize = 32.dp,
                        iconSize = 18.dp,
                        modifier = Modifier.align(Alignment.TopEnd),
                    )
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f).padding(start = 4.dp)) {
                LumaText(name, style = LumaTheme.typography.itemName, maxLines = 1)
                LumaText(
                    caption,
                    style = LumaTheme.typography.caption,
                    color = colors.contentSecondary,
                    maxLines = 1,
                )
                if (unavailableText != null) {
                    LumaText(
                        unavailableText,
                        style = LumaTheme.typography.body,
                        color = colors.contentSecondary,
                        maxLines = 2,
                    )
                }
            }
            LumaIconButton(
                LumaIcons.MoreVert,
                "More options for $name",
                onClick = onOverflow,
                iconSize = 22.dp,
            )
        }
    }
}

/**
 * Person cover for the 2-column People grid (mock 07, conflict #18): rounded-square photo, name,
 * count. Selection uses the sand-gold ring plus a check (never colour alone).
 */
@Composable
fun LumaPersonCover(
    name: String,
    caption: String,
    cover: Painter?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
) {
    val colors = LumaTheme.colors
    val shape = LumaTheme.shapes.card
    Column(modifier.lumaClickable(shape = shape, role = Role.Button, onClick = onClick)) {
        Box {
            LumaImage(
                cover,
                Modifier.fillMaxWidth()
                    .aspectRatio(1f)
                    .then(
                        if (selected) Modifier.border(2.dp, colors.selectionStroke, shape)
                        else Modifier
                    ),
                shape = shape,
            )
            if (selected) LumaSelectionCheck(true, Modifier.align(Alignment.TopEnd).padding(10.dp))
        }
        Spacer(Modifier.height(8.dp))
        LumaText(
            name,
            style = LumaTheme.typography.title,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 2.dp),
        )
        LumaText(
            caption,
            style = LumaTheme.typography.body,
            color = colors.contentSecondary,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 2.dp),
        )
    }
}

/**
 * Circular person avatar with label (Explore preview, mock 05; person picker, mock 08). Selected
 * adds a 2dp sand-gold ring with a 3dp gap.
 */
@Composable
fun LumaPersonAvatar(
    name: String,
    cover: Painter?,
    modifier: Modifier = Modifier,
    caption: String? = null,
    size: Dp = 96.dp,
    selected: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    val colors = LumaTheme.colors
    Column(
        modifier.then(
            if (onClick != null)
                Modifier.lumaClickable(shape = LumaTheme.shapes.card, onClick = onClick)
            else Modifier
        ),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(size)
                .then(
                    if (selected)
                        Modifier.border(2.dp, colors.selectionStroke, LumaTheme.shapes.circle)
                    else Modifier
                )
                .padding(if (selected) 5.dp else 0.dp)
        ) {
            LumaImage(cover, Modifier.size(size), shape = LumaTheme.shapes.circle)
        }
        Spacer(Modifier.height(8.dp))
        LumaText(
            name,
            style = LumaTheme.typography.title,
            maxLines = 1,
            textAlign = TextAlign.Center,
        )
        if (caption != null) {
            LumaText(
                caption,
                style = LumaTheme.typography.body,
                color = colors.contentSecondary,
                maxLines = 1,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** Dashed "create" target shown beside avatars (mock 08 "Create person"). */
@Composable
fun LumaCreateAvatar(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 96.dp,
) {
    val colors = LumaTheme.colors
    Column(
        modifier.lumaClickable(shape = LumaTheme.shapes.card, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(size).border(1.dp, colors.outline, LumaTheme.shapes.circle),
            contentAlignment = Alignment.Center,
        ) {
            LumaIcon(LumaIcons.PersonAdd, null, size = 30.dp)
        }
        Spacer(Modifier.height(8.dp))
        LumaText(
            label,
            style = LumaTheme.typography.title,
            color = colors.contentSecondary,
            maxLines = 1,
        )
    }
}

/**
 * Wardrobe item (board 04, mock 14): square cutout tile on a warm placeholder, name below, optional
 * source-photo badge bottom-right (evidence stays visible). Pinned items show a pin; selected tray
 * items get the sand-gold outline.
 */
@Composable
fun LumaWardrobeItemCard(
    name: String?,
    cutout: Painter?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    source: Painter? = null,
    selected: Boolean = false,
    pinned: Boolean = false,
    onLongClick: (() -> Unit)? = null,
) {
    val colors = LumaTheme.colors
    val shape = LumaTheme.shapes.image
    Column(modifier) {
        Box(
            Modifier.fillMaxWidth()
                .aspectRatio(1f)
                .then(
                    if (selected) Modifier.border(2.dp, colors.selectionStroke, shape) else Modifier
                )
                .lumaClickable(shape = shape, onLongClick = onLongClick, onClick = onClick)
        ) {
            LumaImage(
                cutout,
                Modifier.fillMaxWidth().aspectRatio(1f),
                contentScale = ContentScale.Fit,
                placeholder = colors.surfaceTint,
            )
            if (source != null) {
                LumaImage(
                    source,
                    Modifier.align(Alignment.BottomEnd)
                        .padding(8.dp)
                        .size(56.dp)
                        .border(2.dp, colors.surface, shape),
                )
            }
            if (pinned) {
                Box(
                    Modifier.align(Alignment.TopEnd)
                        .padding(8.dp)
                        .size(28.dp)
                        .background(colors.accentContainer, LumaTheme.shapes.circle),
                    contentAlignment = Alignment.Center,
                ) {
                    LumaIcon(LumaIcons.Pin, "Pinned", tint = colors.onAccentContainer, size = 16.dp)
                }
            }
        }
        if (name != null) {
            Spacer(Modifier.height(8.dp))
            LumaText(
                name,
                style = LumaTheme.typography.itemName,
                maxLines = 1,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
    }
}

/** Dashed "Add item" tray tile (mock 16). */
@Composable
fun LumaAddTile(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = LumaTheme.colors
    val shape = LumaTheme.shapes.control
    Column(
        modifier
            .border(1.dp, colors.divider, shape)
            .lumaClickable(shape = shape, onClick = onClick)
            .padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            Modifier.size(44.dp).border(1.dp, colors.outline, LumaTheme.shapes.circle),
            contentAlignment = Alignment.Center,
        ) {
            LumaIcon(LumaIcons.Plus, null, size = 22.dp)
        }
        Spacer(Modifier.height(8.dp))
        LumaText(label, style = LumaTheme.typography.body, color = colors.contentSecondary)
    }
}

/**
 * Explore space card (mock 05): serif section header, a single "See all ›" (conflict #19: no
 * duplicate bottom chevron), preview content, optional caption. The whole card opens the space.
 */
@Composable
fun LumaSpaceCard(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    caption: String? = null,
    seeAllLabel: String? = "See all",
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = LumaTheme.colors
    LumaSurface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = LumaTheme.shapes.card,
        color = colors.surface,
    ) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LumaText(
                    title,
                    style = LumaTheme.typography.section,
                    modifier = Modifier.weight(1f).semantics { heading() },
                    maxLines = 1,
                )
                if (seeAllLabel != null)
                    LumaLinkButton(seeAllLabel, onClick = onClick, quiet = true)
            }
            Column(Modifier.padding(end = 8.dp, top = 4.dp), content = content)
            if (caption != null) {
                Spacer(Modifier.height(10.dp))
                LumaText(
                    caption,
                    style = LumaTheme.typography.body,
                    color = colors.contentSecondary,
                )
            }
        }
    }
}
