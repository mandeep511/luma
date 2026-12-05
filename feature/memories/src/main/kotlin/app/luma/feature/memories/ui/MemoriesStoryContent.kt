package app.luma.feature.memories.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.luma.core.imageloading.ThumbnailPipeline
import app.luma.core.imageloading.compose.ThumbnailPainter
import app.luma.core.imageloading.compose.thumbnail
import app.luma.core.model.MediaId
import app.luma.core.model.MemoryCard
import app.luma.core.model.MemoryItem
import app.luma.core.model.MemoryStory
import app.luma.designsystem.component.LumaBottomSheet
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaDivider
import app.luma.designsystem.component.LumaIconButton
import app.luma.designsystem.component.LumaIconWell
import app.luma.designsystem.component.LumaImage
import app.luma.designsystem.component.LumaLinkButton
import app.luma.designsystem.component.LumaListRow
import app.luma.designsystem.component.LumaScaffold
import app.luma.designsystem.component.LumaSkeletonGrid
import app.luma.designsystem.component.LumaSnackbarHostState
import app.luma.designsystem.component.LumaSnackbarResult
import app.luma.designsystem.component.LumaStateKind
import app.luma.designsystem.component.LumaStateMaterial
import app.luma.designsystem.component.LumaStatePanel
import app.luma.designsystem.component.LumaTextField
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaDurations
import app.luma.designsystem.theme.LumaEasing
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.memories.state.MemoriesStateMapping
import app.luma.feature.memories.state.MemoryCopy
import app.luma.feature.memories.state.MemoryResume
import app.luma.feature.memories.state.MemoryStoryController
import app.luma.feature.memories.state.MemoryStoryState
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private fun smooth(value: Float, from: Float, to: Float): Float =
    ((value - from) / (to - from)).coerceIn(0f, 1f)

/** Pure lifecycle of the cover layer: it exists only while a sourced flight is still running. */
internal fun coverOverlayVisible(hasOrigin: Boolean, flight: Float): Boolean =
    hasOrigin && flight < 0.999f

/** A restored composition that already flew must not replay stale card bounds. */
internal fun flightOriginFor(origin: FloatArray?, hasFlown: Boolean): FloatArray? =
    if (hasFlown) null else origin

/**
 * A story is a sequence of plates on canvas: no scrim, no type over the photo, no auto-advance. One
 * progress value owns the open/close flight; the plate lands on the card's bounds and the page
 * beneath is already in place.
 */
@Composable
internal fun MemoriesStoryContent(
    controller: MemoryStoryController,
    thumbnails: ThumbnailPipeline,
    origin: FloatArray?,
    onBack: () -> Unit,
    onOpenAll: () -> Unit,
    modifier: Modifier = Modifier,
    startAtItemId: Long? = null,
    onSharePhoto: (suspend (MediaId) -> Unit)? = null,
) {
    val motion = LumaTheme.motion
    val state = MemoriesStateMapping.story(controller.story, controller.loaded)
    val snackbar = remember { LumaSnackbarHostState() }
    val scope = rememberCoroutineScope()
    // The first composition owns the flight. A configuration change or process restore must not
    // replay it from bounds measured in the old window; it settles directly on the plate instead.
    var hasFlown by rememberSaveable { mutableStateOf(false) }
    val flightOrigin = remember { flightOriginFor(origin, hasFlown) }
    val flight = remember {
        Animatable(if (flightOrigin == null || motion.reduced) 1f else 0f)
    }
    val enter = remember {
        Animatable(if (flightOrigin == null && !motion.reduced) 0f else 1f)
    }
    LaunchedEffect(Unit) {
        if (flightOrigin != null) hasFlown = true
    }
    var hadStory by remember { mutableStateOf(false) }
    var closing by remember { mutableStateOf(false) }

    fun close() {
        if (closing) return
        closing = true
        scope.launch {
            if (flightOrigin != null && !motion.reduced) {
                flight.animateTo(0f, motion.sharedBounds())
            } else if (!motion.reduced) {
                enter.animateTo(0f, tween(LumaDurations.CROSSFADE, easing = LumaEasing.Standard))
            }
            onBack()
        }
    }

    LaunchedEffect(Unit) {
        if (flightOrigin == null && !motion.reduced) {
            enter.animateTo(
                1f,
                tween(LumaDurations.CROSSFADE, easing = LumaEasing.Standard),
            )
        }
    }
    // The open flight starts as soon as the story is ready, not when the cover bounds happen to be
    // measured. If the plate is measured a frame later, the overlay still joins it; if it is never
    // measured, the plate is fully visible and the cover is already gone.
    LaunchedEffect(state, flightOrigin, closing) {
        if (
            !closing && state is MemoryStoryState.Ready && flightOrigin != null && !motion.reduced
        ) {
            flight.animateTo(1f, motion.sharedBounds())
        }
    }
    LaunchedEffect(controller) {
        controller.messages.collect { message ->
            val undo = message.undo
            val result = snackbar.show(message.text, if (undo != null) "Undo" else null)
            if (result == LumaSnackbarResult.ActionPerformed && undo != null) {
                scope.launch { undo() }
            }
        }
    }
    // A story that shrinks below its minimum closes; a story that never existed shows the neutral
    // state instead. Neither reveals what was hidden.
    LaunchedEffect(state) {
        if (state is MemoryStoryState.Ready) hadStory = true
        if (state is MemoryStoryState.Unavailable && hadStory) {
            snackbar.show("This memory has changed.")
            delay(400)
            close()
        }
    }
    BackHandler(enabled = !closing) { close() }

    LumaScaffold(
        modifier = modifier,
        snackbar = snackbar,
        overlays = {},
    ) {
        Box(
            Modifier.fillMaxSize().background(LumaTheme.colors.canvas).graphicsLayer {
                if (flightOrigin == null) alpha = enter.value else alpha = 1f
            }
        ) {
            when (state) {
                MemoryStoryState.Loading ->
                    // The story is one read away: hold its hero shape instead of a blank canvas.
                    LumaSkeletonGrid(
                        modifier = Modifier.fillMaxSize().padding(16.dp),
                        columns = 1,
                        rows = 1,
                        withLabels = true,
                    )
                MemoryStoryState.Unavailable ->
                    LumaStatePanel(
                        kind = LumaStateKind.Empty,
                        title = "This memory isn't here now.",
                        body =
                            "It may have been hidden, or its photos moved. " +
                                "Other memories are in Memories.",
                        material = LumaStateMaterial.None,
                        placement = app.luma.designsystem.component.LumaStatePlacement.LowerStart,
                        modifier = Modifier.fillMaxSize(),
                        action = {
                            LumaButton("Back to Memories", onClick = { close() })
                        },
                        secondaryAction = {
                            LumaLinkButton("Open All", onClick = onOpenAll)
                        },
                    )
                is MemoryStoryState.Ready ->
                    key(state.story.card.id.value) {
                        StoryPager(
                            story = state.story,
                            thumbnails = thumbnails,
                            controller = controller,
                            flight = flight,
                            hasOrigin = flightOrigin != null,
                            origin = flightOrigin,
                            startAtItemId = startAtItemId,
                            onClose = ::close,
                            onOpenAll = onOpenAll,
                            onSharePhoto = onSharePhoto,
                        )
                    }
            }
        }
    }
}

@Composable
private fun StoryPager(
    story: MemoryStory,
    thumbnails: ThumbnailPipeline,
    controller: MemoryStoryController,
    flight: Animatable<Float, *>,
    hasOrigin: Boolean,
    origin: FloatArray?,
    startAtItemId: Long?,
    onClose: () -> Unit,
    onOpenAll: () -> Unit,
    onSharePhoto: (suspend (MediaId) -> Unit)?,
) {
    val card = story.card
    val items = story.items
    val pageCount = items.size + 1
    val initial =
        remember(story.card.id.value, startAtItemId) {
            val requested = startAtItemId?.let { id ->
                items.indexOfFirst { it.mediaId.value == id }.takeIf { it >= 0 }
            }
            requested ?: MemoryResume.index(card, items)
        }
    val pager = rememberPagerState(initialPage = initial.coerceIn(0, pageCount - 1)) { pageCount }
    val scope = rememberCoroutineScope()
    var chrome by remember { mutableStateOf(true) }
    var sheet by remember { mutableStateOf(false) }
    var coverPicker by remember { mutableStateOf(false) }
    var titleEditor by remember { mutableStateOf(false) }
    var plateRect by remember { mutableStateOf<Rect?>(null) }
    val chromeAlpha by
        animateFloatAsState(if (chrome) 1f else 0f, LumaTheme.motion.fade, label = "chrome")

    // Seen: previous pages immediately, the settled page after a second. One leaf per settle.
    LaunchedEffect(pager.settledPage) {
        val page = pager.settledPage
        for (i in 0 until page.coerceAtMost(items.lastIndex + 1)) {
            items.getOrNull(i)?.let { controller.markSeen(it.mediaId) }
        }
        val current = items.getOrNull(page) ?: return@LaunchedEffect
        delay(1_000)
        controller.markSeen(current.mediaId)
    }
    // A removed item can shrink the pager underneath the reader.
    LaunchedEffect(items.size) {
        if (pager.currentPage > items.size) pager.scrollToPage(items.size)
    }

    Column(Modifier.fillMaxSize().background(LumaTheme.colors.canvas)) {
        StoryTopBar(
            pager = pager,
            total = items.size,
            alpha = chromeAlpha,
            flight = flight,
            hasOrigin = hasOrigin,
            onBack = onClose,
            onMore = { sheet = true },
            modifier = Modifier.windowInsetsPadding(WindowInsets.statusBars),
        )
        HorizontalPager(
            state = pager,
            modifier =
                Modifier.fillMaxWidth().weight(1f).clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) {
                    chrome = !chrome
                },
            beyondViewportPageCount = 1,
            key = { page -> if (page < items.size) items[page].mediaId.value else Long.MIN_VALUE },
        ) { page ->
            if (page < items.size) {
                val item = items[page]
                val coverOnly = page == initial && hasOrigin
                Plate(
                    item = item,
                    card = card,
                    thumbnails = thumbnails,
                    coverThumbnail =
                        if (coverOnly) remember(card.coverMediaId) { ThumbnailPainter() } else null,
                    onBounds = { if (page == initial && plateRect == null) plateRect = it },
                    flight = if (coverOnly) flight else null,
                    hasOrigin = hasOrigin,
                    origin = origin,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                EndPage(
                    card = card,
                    onOpenAll = onOpenAll,
                    onDone = onClose,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        CaptionBand(
            card = card,
            pager = pager,
            items = items,
            alpha = chromeAlpha,
            flight = flight,
            hasOrigin = hasOrigin,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp).graphicsLayer {
                alpha = chromeAlpha * revealAlpha(flight, hasOrigin)
            },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            LumaIconButton(
                LumaIcons.ArrowBack,
                "Previous photo",
                enabled = chrome && pager.currentPage > 0,
                onClick = {
                    scope.launch {
                        pager.animateScrollToPage((pager.currentPage - 1).coerceAtLeast(0))
                    }
                },
            )
            val currentItem = items.getOrNull(pager.currentPage)
            if (chrome && currentItem != null && onSharePhoto != null) {
                LumaLinkButton(
                    "Share photo",
                    onClick = { controller.sharePhoto(currentItem.mediaId, onSharePhoto) },
                )
            }
            LumaIconButton(
                LumaIcons.ChevronRight,
                "Next photo",
                enabled = chrome && pager.currentPage < items.size,
                onClick = {
                    scope.launch {
                        pager.animateScrollToPage((pager.currentPage + 1).coerceAtMost(items.size))
                    }
                },
            )
        }
        Filmstrip(
            items = items,
            thumbnails = thumbnails,
            pager = pager,
            alpha = chromeAlpha,
            flight = flight,
            hasOrigin = hasOrigin,
            onPick = { index ->
                val distance = kotlin.math.abs(index - pager.currentPage)
                scope.launch {
                    if (distance <= 2) pager.animateScrollToPage(index)
                    else pager.scrollToPage(index)
                }
            },
            modifier =
                Modifier.fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(bottom = 8.dp),
        )
    }

    // Flight layer: a cover crop that grows from the card into the plate, fading out as the real
    // fitted plate fades in. Only transform and alpha animate; layout is fixed at the destination.
    val coverId = card.coverMediaId
    // Once p reaches 1 the cover layer is removed from composition, not merely left at alpha 0.
    // Reading p here is a short 300ms subscription; steady state does not recompose.
    if (
        hasOrigin &&
            origin != null &&
            coverId != null &&
            coverOverlayVisible(hasOrigin, flight.value)
    ) {
        // Before the plate has measured, start exactly on the card so no frame is blank. Once the
        // plate reports its bounds the same progress carries the cover into it.
        val rect =
            plateRect?.takeIf { it.width > 0f && it.height > 0f }
                ?: Rect(origin[0], origin[1], origin[2], origin[3])
        if (rect.width > 0f && rect.height > 0f) {
            val density = LocalDensity.current
            val widthDp = with(density) { rect.width.toDp() }
            val heightDp = with(density) { rect.height.toDp() }
            val painter = remember(coverId) { ThumbnailPainter() }
            val sizePx = with(density) { rect.width.coerceAtLeast(rect.height).roundToInt() }
            Box(
                Modifier.offsetPx(rect.left, rect.top)
                    .size(widthDp, heightDp)
                    .testTag("memory-cover-overlay")
                    .graphicsLayer {
                        val p = flight.value
                        val left = lerp(origin[0], rect.left, p)
                        val top = lerp(origin[1], rect.top, p)
                        val right = lerp(origin[2], rect.right, p)
                        val bottom = lerp(origin[3], rect.bottom, p)
                        val dx = (right - left).coerceAtLeast(1f)
                        val dy = (bottom - top).coerceAtLeast(1f)
                        translationX = left - rect.left
                        translationY = top - rect.top
                        scaleX = dx / rect.width
                        scaleY = dy / rect.height
                        transformOrigin = TransformOrigin(0f, 0f)
                        alpha = 1f - smooth(p, 0.45f, 0.9f)
                    }
            ) {
                LumaImage(
                    painter,
                    shape = LumaTheme.shapes.image,
                    contentScale = ContentScale.Crop,
                    modifier =
                        Modifier.fillMaxSize()
                            .thumbnail(
                                pipeline = thumbnails,
                                painter = painter,
                                mediaId = coverId.value,
                                revision = card.coverRevision,
                                rotationDegrees = card.coverRotationDegrees,
                                uri = card.coverUri.orEmpty(),
                                sizePx = sizePx,
                            ),
                )
            }
        }
    }

    if (sheet) {
        StorySheet(
            card = card,
            item = items.getOrNull(pager.currentPage),
            visible = true,
            onDismiss = { sheet = false },
            onStartOver = {
                sheet = false
                scope.launch { pager.scrollToPage(0) }
            },
            onCover = {
                sheet = false
                coverPicker = true
            },
            onTitle = {
                sheet = false
                titleEditor = true
            },
            onRemove = { item ->
                sheet = false
                controller.removeItem(item.mediaId)
            },
            onHide = {
                sheet = false
                controller.hide()
                onClose()
            },
            onNotNow = {
                sheet = false
                controller.notNow()
                onClose()
            },
            onHideDates = { item ->
                sheet = false
                controller.hideDates(
                    items.minOf { it.day }.coerceAtMost(item.day),
                    items.maxOf { it.day }.coerceAtLeast(item.day),
                )
            },
        )
    }
    if (coverPicker) {
        CoverPicker(
            items = items,
            current = card.coverMediaId,
            thumbnails = thumbnails,
            visible = true,
            onDismiss = { coverPicker = false },
            onPick = { mediaId ->
                coverPicker = false
                controller.setCover(mediaId)
            },
        )
    }
    if (titleEditor) {
        TitleEditor(
            card = card,
            visible = true,
            onDismiss = { titleEditor = false },
            onSave = { title ->
                titleEditor = false
                controller.setTitle(title)
            },
        )
    }
}

private fun revealAlpha(flight: Animatable<Float, *>, hasOrigin: Boolean): Float =
    if (hasOrigin) smooth(flight.value, 0.55f, 1f) else 1f

private fun Modifier.offsetPx(x: Float, y: Float): Modifier =
    this.then(
        Modifier.offset {
            IntOffset(x.roundToInt(), y.roundToInt())
        }
    )

private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

@Composable
private fun StoryTopBar(
    pager: PagerState,
    total: Int,
    alpha: Float,
    flight: Animatable<Float, *>,
    hasOrigin: Boolean,
    onBack: () -> Unit,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp).graphicsLayer {
            this.alpha = alpha * revealAlpha(flight, hasOrigin)
        },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LumaIconButton(LumaIcons.ArrowBack, "Back", onClick = onBack)
        Counter(pager = pager, total = total, modifier = Modifier.weight(1f))
        LumaIconButton(LumaIcons.MoreVert, "More actions", onClick = onMore)
    }
}

@Composable
private fun Counter(pager: PagerState, total: Int, modifier: Modifier = Modifier) {
    // Its own leaf: a settle updates this text and nothing else.
    val current = pager.settledPage
    LumaText(
        if (current in 0 until total) "${current + 1} of $total" else "",
        style = LumaTheme.typography.caption,
        color = LumaTheme.colors.contentSecondary,
        textAlign = TextAlign.Center,
        maxLines = 1,
        modifier = modifier,
    )
}

@Composable
private fun Plate(
    item: MemoryItem,
    card: MemoryCard,
    thumbnails: ThumbnailPipeline,
    coverThumbnail: ThumbnailPainter?,
    onBounds: (Rect) -> Unit,
    flight: Animatable<Float, *>?,
    hasOrigin: Boolean,
    origin: FloatArray?,
    modifier: Modifier = Modifier,
) {
    val painter = remember(item.mediaId) { ThumbnailPainter() }
    val density = LocalDensity.current
    BoxWithConstraints(
        modifier.padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        val ratio =
            painter.intrinsicSize.let {
                if (it.width > 0f && it.height > 0f) it.width / it.height else 4f / 3f
            }
        val useHeight = maxWidth / ratio > maxHeight
        val sized =
            if (useHeight) Modifier.fillMaxHeight().aspectRatio(ratio)
            else Modifier.fillMaxWidth().aspectRatio(ratio)
        val sizePx =
            with(density) {
                (if (useHeight) maxHeight.toPx() * ratio else maxWidth.toPx())
                    .roundToInt()
                    .coerceAtLeast(1)
            }
        Box(
            sized
                .onGloballyPositioned {
                    val p = it.positionInRoot()
                    onBounds(Rect(p.x, p.y, p.x + it.size.width, p.y + it.size.height))
                }
                .graphicsLayer {
                    if (flight != null) {
                        alpha = smooth(flight.value, 0.45f, 0.95f)
                    }
                }
        ) {
            LumaImage(
                painter,
                shape = LumaTheme.shapes.image,
                contentScale = ContentScale.Crop,
                modifier =
                    Modifier.fillMaxSize()
                        .thumbnail(
                            pipeline = thumbnails,
                            painter = painter,
                            mediaId = item.mediaId.value,
                            revision = item.revision,
                            rotationDegrees = item.orientationDegrees,
                            uri = item.uri,
                            sizePx = sizePx,
                        ),
            )
        }
    }
}

@Composable
private fun CaptionBand(
    card: MemoryCard,
    pager: PagerState,
    items: List<MemoryItem>,
    alpha: Float,
    flight: Animatable<Float, *>,
    hasOrigin: Boolean,
    modifier: Modifier = Modifier,
) {
    val item = items.getOrNull(pager.currentPage)
    Column(
        modifier.heightIn(min = 96.dp).padding(horizontal = 16.dp, vertical = 12.dp).graphicsLayer {
            this.alpha = alpha * revealAlpha(flight, hasOrigin)
        }
    ) {
        if (item == null) return@Column
        LumaText(
            MemoryCopy.reason(card, item),
            style = LumaTheme.typography.caption,
            color = LumaTheme.colors.contentSecondary,
            maxLines = 2,
        )
        Spacer(Modifier.height(4.dp))
        LumaText(
            MemoryCopy.itemDate(item),
            style = LumaTheme.typography.date,
            maxLines = 2,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.height(2.dp))
        LumaText(
            MemoryCopy.itemMeta(card),
            style = LumaTheme.typography.body,
            color = LumaTheme.colors.contentSecondary,
            maxLines = 2,
        )
    }
}

@Composable
private fun Filmstrip(
    items: List<MemoryItem>,
    thumbnails: ThumbnailPipeline,
    pager: PagerState,
    alpha: Float,
    flight: Animatable<Float, *>,
    hasOrigin: Boolean,
    onPick: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val sizePx = with(density) { 48.dp.toPx().roundToInt() }
    val current = pager.settledPage
    val visible = pager.currentPage < items.size
    LazyRow(
        modifier.height(56.dp).graphicsLayer {
            this.alpha = if (visible) alpha * revealAlpha(flight, hasOrigin) else 0f
        },
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        itemsIndexed(
            items,
            key = { _, item -> item.mediaId.value },
            contentType = { _, _ -> "story-frame" },
        ) { index, item ->
            val selected = index == current
            val painter = remember(item.mediaId) { ThumbnailPainter() }
            Box(
                Modifier.size(48.dp)
                    .padding(2.dp)
                    .border(
                        2.dp,
                        if (selected) LumaTheme.colors.selectionStroke
                        else androidx.compose.ui.graphics.Color.Transparent,
                        RoundedCornerShape(6.dp),
                    )
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) {
                        onPick(index)
                    }
                    .semantics {
                        contentDescription =
                            if (selected) "Photo ${index + 1}, current" else "Photo ${index + 1}"
                        customActions =
                            listOf(
                                CustomAccessibilityAction("Show this photo") {
                                    onPick(index)
                                    true
                                }
                            )
                    },
                contentAlignment = Alignment.Center,
            ) {
                LumaImage(
                    painter,
                    shape = RoundedCornerShape(4.dp),
                    contentScale = ContentScale.Crop,
                    modifier =
                        Modifier.fillMaxSize()
                            .padding(4.dp)
                            .thumbnail(
                                pipeline = thumbnails,
                                painter = painter,
                                mediaId = item.mediaId.value,
                                revision = item.revision,
                                rotationDegrees = item.orientationDegrees,
                                uri = item.uri,
                                sizePx = sizePx,
                            ),
                )
            }
        }
    }
}

@Composable
private fun EndPage(
    card: MemoryCard,
    onOpenAll: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.padding(horizontal = 24.dp, vertical = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Spacer(Modifier.weight(1f))
        LumaText(
            MemoryCopy.storyEndHeadline(card.itemCount),
            style = LumaTheme.typography.headline,
            modifier = Modifier.semantics { heading() },
        )
        LumaText(
            MemoryCopy.storyEndBody(card),
            style = LumaTheme.typography.body,
            color = LumaTheme.colors.contentSecondary,
        )
        Spacer(Modifier.height(8.dp))
        LumaButton("Open All", onClick = onOpenAll, modifier = Modifier.fillMaxWidth())
        LumaButton(
            "Done",
            onClick = onDone,
            style = LumaButtonStyle.Text,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.weight(1f))
    }
}

@Composable
private fun StorySheet(
    card: MemoryCard,
    item: MemoryItem?,
    visible: Boolean,
    onDismiss: () -> Unit,
    onStartOver: () -> Unit,
    onCover: () -> Unit,
    onTitle: () -> Unit,
    onRemove: (MemoryItem) -> Unit,
    onHide: () -> Unit,
    onNotNow: () -> Unit,
    onHideDates: (MemoryItem) -> Unit,
) {
    LumaBottomSheet(visible = visible, onDismissRequest = onDismiss, title = "More actions") {
        Column(Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
            LumaListRow(
                title = "About this memory",
                supporting = reasonFor(card, item),
                leading = { LumaIconWell(LumaIcons.Info, size = 40.dp) },
            )
            LumaDivider(inset = 16.dp)
            LumaListRow(
                title = "Start over",
                supporting = "Open from the first photo",
                leading = { LumaIconWell(LumaIcons.Undo, size = 40.dp) },
                onClick = onStartOver,
            )
            LumaListRow(
                title = "Change cover",
                supporting = "Choose a cover",
                leading = { LumaIconWell(LumaIcons.Image, size = 40.dp) },
                onClick = onCover,
            )
            LumaListRow(
                title = "Edit title",
                supporting = "Name this memory",
                leading = { LumaIconWell(LumaIcons.Calendar, size = 40.dp) },
                onClick = onTitle,
            )
            if (item != null) {
                LumaListRow(
                    title = "Remove this photo",
                    supporting = "It stays in All; this memory keeps the rest.",
                    leading = { LumaIconWell(LumaIcons.Close, size = 40.dp) },
                    onClick = { onRemove(item) },
                )
            }
            LumaDivider(inset = 16.dp)
            LumaListRow(
                title = "Hide this memory",
                supporting = "It won't appear again. The photos stay in All.",
                leading = { LumaIconWell(LumaIcons.Close, size = 40.dp) },
                onClick = onHide,
            )
            LumaListRow(
                title = "Not now",
                supporting = "Hide this for a while",
                leading = { LumaIconWell(LumaIcons.Clock, size = 40.dp) },
                onClick = onNotNow,
            )
            item?.let {
                LumaListRow(
                    title = "Hide these dates",
                    supporting = "Photos in these ranges stay in All.",
                    leading = { LumaIconWell(LumaIcons.Calendar, size = 40.dp) },
                    onClick = { onHideDates(it) },
                )
            }
        }
    }
}

private fun reasonFor(card: MemoryCard, item: MemoryItem?): String =
    if (item == null) "Because these photos are part of this memory."
    else MemoryCopy.reason(card, item)

@Composable
private fun CoverPicker(
    items: List<MemoryItem>,
    current: MediaId?,
    thumbnails: ThumbnailPipeline,
    visible: Boolean,
    onDismiss: () -> Unit,
    onPick: (MediaId) -> Unit,
) {
    LumaBottomSheet(visible = visible, onDismissRequest = onDismiss, title = "Choose a cover") {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (row in items.chunked(4)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (item in row) {
                        CoverCell(
                            item = item,
                            selected = item.mediaId == current,
                            thumbnails = thumbnails,
                            onPick = onPick,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun CoverCell(
    item: MemoryItem,
    selected: Boolean,
    thumbnails: ThumbnailPipeline,
    onPick: (MediaId) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val sizePx = with(density) { 96.dp.toPx().roundToInt() }
    val painter = remember(item.mediaId) { ThumbnailPainter() }
    Box(
        modifier
            .aspectRatio(1f)
            .padding(2.dp)
            .border(
                2.dp,
                if (selected) LumaTheme.colors.selectionStroke
                else androidx.compose.ui.graphics.Color.Transparent,
                LumaTheme.shapes.image,
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) {
                onPick(item.mediaId)
            }
            .semantics {
                contentDescription =
                    if (selected) "Use this photo, current cover" else "Use this photo"
            }
    ) {
        LumaImage(
            painter,
            shape = LumaTheme.shapes.image,
            contentScale = ContentScale.Crop,
            modifier =
                Modifier.fillMaxSize()
                    .thumbnail(
                        pipeline = thumbnails,
                        painter = painter,
                        mediaId = item.mediaId.value,
                        revision = item.revision,
                        rotationDegrees = item.orientationDegrees,
                        uri = item.uri,
                        sizePx = sizePx,
                    ),
        )
    }
}

@Composable
private fun TitleEditor(
    card: MemoryCard,
    visible: Boolean,
    onDismiss: () -> Unit,
    onSave: (String?) -> Unit,
) {
    var value by remember(card.id.value) { mutableStateOf(card.title) }
    LumaBottomSheet(visible = visible, onDismissRequest = onDismiss, title = "Name this memory") {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            LumaTextField(
                value = value,
                onValueChange = { value = it.take(60) },
                label = "Title",
                singleLine = true,
                helper = "${value.length} of 60",
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LumaLinkButton(
                    "Use the date",
                    onClick = {
                        value = ""
                        onSave(null)
                    },
                )
                Spacer(Modifier.weight(1f))
                LumaButton("Save", onClick = { onSave(value) }, enabled = value.isNotBlank())
            }
        }
    }
}
