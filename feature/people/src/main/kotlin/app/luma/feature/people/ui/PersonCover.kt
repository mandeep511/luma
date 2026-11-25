package app.luma.feature.people.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.luma.designsystem.component.LumaCreateAvatar
import app.luma.designsystem.component.LumaImage
import app.luma.designsystem.component.LumaPersonAvatar
import app.luma.designsystem.component.LumaSelectionCheck
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.foundation.lumaClickable
import app.luma.designsystem.theme.LumaSprings
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.people.R
import app.luma.feature.people.data.FaceImageLoader
import app.luma.feature.people.model.PersonCard
import java.text.NumberFormat
import kotlinx.coroutines.delay

/** How a cover takes part in a whole-group merge (motion.md "Face-group merge"). */
internal enum class MergeRole {
    None,
    /** Being folded in: glides out to 0.92 and fades over the last 45%. */
    Absorbing,
    /** The target: its ring locks focus from about 111% when the others land. */
    Landing,
}

/**
 * One person in the 2-column cover grid (mock 07): a rounded-square face cover, the name (or
 * "Unnamed"), and the photo count. Long press starts selection; selected covers get the sand-gold
 * ring plus a check (never colour alone). The cover pixels and every motion value are read in draw
 * or layer blocks only.
 */
@Composable
internal fun PersonCoverCell(
    card: PersonCard,
    images: FaceImageLoader,
    coverPx: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    selectionMode: Boolean = false,
    selected: Boolean = false,
    mergeRole: MergeRole = MergeRole.None,
) {
    PeopleProbe.hit(PeopleProbe.COVER)
    val colors = LumaTheme.colors
    val motion = LumaTheme.motion
    val shape = LumaTheme.shapes.card
    val painter = remember { FaceCropPainter() }
    val absorb = remember { Animatable(0f) }
    val ring = remember { Animatable(0f) }
    LaunchedEffect(mergeRole) {
        when (mergeRole) {
            MergeRole.Absorbing -> absorb.animateTo(1f, motion.spatial(LumaSprings.glide))
            MergeRole.Landing -> {
                // Wait for the absorbing covers to arrive, then lock focus.
                delay(LANDING_DELAY_MS)
                ring.snapTo(1f)
                ring.animateTo(0f, motion.spatial(LumaSprings.lock))
            }
            MergeRole.None -> {
                absorb.snapTo(0f)
                ring.snapTo(0f)
            }
        }
    }
    val exitTo = motion.scales.exitTo
    val ringFrom = RING_FROM
    val stroke = with(LocalDensity.current) { 2.dp.toPx() }
    val radius = with(LocalDensity.current) { LumaTheme.shapes.cardRadius.toPx() }
    val selectedText = stringResource(R.string.people_selected_state)
    val youText = stringResource(R.string.people_you)
    Column(
        modifier
            .graphicsLayer {
                val p = absorb.value
                if (p > 0f) {
                    val s = 1f - (1f - exitTo) * p
                    scaleX = s
                    scaleY = s
                    // Opacity fades over the last 45% of the glide.
                    alpha = (1f - ((p - 0.55f) / 0.45f).coerceIn(0f, 1f))
                }
            }
            .lumaClickable(
                shape = shape,
                role = if (selectionMode) Role.Checkbox else Role.Button,
                onLongClick = onLongClick,
                onClick = onClick,
            )
            .semantics {
                if (selectionMode) {
                    this.selected = selected
                    if (selected) stateDescription = selectedText
                } else if (card.isMe) {
                    stateDescription = youText
                }
            }
    ) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(1f).drawWithContent {
                drawContent()
                val inset = stroke / 2f
                if (selected) {
                    drawRoundRect(
                        colors.selectionStroke,
                        topLeft = Offset(inset, inset),
                        size = Size(size.width - stroke, size.height - stroke),
                        cornerRadius = CornerRadius(radius),
                        style = Stroke(stroke),
                    )
                }
                val r = ring.value
                if (r > 0f) {
                    // Lock ring: closes from ~111% onto the cover; fades as it lands.
                    scale(1f + (ringFrom - 1f) * r) {
                        drawRoundRect(
                            colors.selectionStroke,
                            alpha = (0.35f + 0.65f * r),
                            topLeft = Offset(inset, inset),
                            size = Size(size.width - stroke, size.height - stroke),
                            cornerRadius = CornerRadius(radius),
                            style = Stroke(stroke),
                        )
                    }
                }
            }
        ) {
            LumaImage(
                painter,
                Modifier.fillMaxWidth()
                    .aspectRatio(1f)
                    .faceCrop(images, painter, card.cover, coverPx),
                shape = shape,
            )
            if (selectionMode) {
                LumaSelectionCheck(selected, Modifier.align(Alignment.TopEnd).padding(10.dp))
            }
            if (card.isMe) YouBadge(Modifier.align(Alignment.BottomStart).padding(10.dp))
        }
        Spacer(Modifier.height(8.dp))
        LumaText(
            card.name ?: stringResource(R.string.people_unnamed),
            style = LumaTheme.typography.title,
            color = if (card.named) colors.content else colors.contentSecondary,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 2.dp),
        )
        PhotoCount(
            count = card.photoCount,
            style = LumaTheme.typography.bodyNumeric,
            modifier = Modifier.padding(horizontal = 2.dp),
        )
    }
}

/** Quiet "You" tag on the person marked "This is me". */
@Composable
internal fun YouBadge(modifier: Modifier = Modifier) {
    val colors = LumaTheme.colors
    Box(
        modifier
            .background(colors.surfaceOverlay.copy(alpha = 0.92f), LumaTheme.shapes.pill)
            .padding(horizontal = 10.dp, vertical = 4.dp)
    ) {
        LumaText(
            stringResource(R.string.people_you),
            style = LumaTheme.typography.controlSmall,
            color = colors.content,
            maxLines = 1,
        )
    }
}

/**
 * "482 photos" that rolls when the number changes (merge: old number up 14dp and out, new one up
 * from below, on `lock`). Only this leaf reads the count; tabular figures keep the width steady.
 */
@Composable
internal fun PhotoCount(
    count: Int,
    style: TextStyle,
    modifier: Modifier = Modifier,
    align: TextAlign = TextAlign.Start,
) {
    val colors = LumaTheme.colors
    val reduced = LumaTheme.motion.reduced
    val format = remember { NumberFormat.getIntegerInstance() }
    AnimatedContent(
        targetState = count,
        modifier = modifier,
        transitionSpec = {
            if (reduced) {
                fadeIn(CountFade) togetherWith fadeOut(CountFade)
            } else {
                val dir = if (targetState > initialState) 1 else -1
                (slideInVertically(LumaSprings.lock(IntOffset.VisibilityThreshold)) { h ->
                    h * dir
                } + fadeIn(CountFade)) togetherWith
                    (slideOutVertically(LumaSprings.lock(IntOffset.VisibilityThreshold)) { h ->
                        -h * dir
                    } + fadeOut(CountFade)) using
                    SizeTransform(clip = true)
            }
        },
        label = "photoCount",
    ) { n ->
        LumaText(
            pluralStringResource(R.plurals.people_photo_count, n, format.format(n)),
            style = style,
            color = colors.contentSecondary,
            textAlign = align,
            maxLines = 1,
        )
    }
}

private val CountFade = tween<Float>(120)

/** Circular avatar for pickers (mock 08 "Move to a different person"). */
@Composable
internal fun PersonAvatar(
    card: PersonCard,
    images: FaceImageLoader,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 96.dp,
) {
    val painter = remember { FaceCropPainter() }
    val px = with(LocalDensity.current) { size.roundToPx() }
    LumaPersonAvatar(
        name = card.name ?: stringResource(R.string.people_unnamed),
        cover = painter,
        modifier = modifier.faceCrop(images, painter, card.cover, px),
        size = size,
        selected = selected,
        onClick = onClick,
    )
}

/** "Create person" target beside the avatars. */
@Composable
internal fun CreatePersonAvatar(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 96.dp,
) {
    LumaCreateAvatar(stringResource(R.string.people_create_person), onClick, modifier, size)
}

/** Small round face for inline evidence (suggestion cards, merge rows). */
@Composable
internal fun FaceDot(
    card: PersonCard,
    images: FaceImageLoader,
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
) {
    val painter = remember { FaceCropPainter() }
    val px = with(LocalDensity.current) { size.roundToPx() }
    LumaImage(
        painter,
        modifier.size(size).faceCrop(images, painter, card.cover, px),
        shape = LumaTheme.shapes.circle,
    )
}

private const val RING_FROM = 1.11f
private const val LANDING_DELAY_MS = 260L
