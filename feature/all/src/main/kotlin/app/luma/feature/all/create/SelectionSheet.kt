package app.luma.feature.all.create

import androidx.compose.animation.core.animate
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.activity.compose.BackHandler
import app.luma.designsystem.component.lumaVerticalScroll
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalWindowInfo
import app.luma.designsystem.component.LumaIconButton
import kotlinx.coroutines.Job
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import app.luma.core.imageloading.ThumbnailPipeline
import app.luma.core.imageloading.compose.ThumbnailPainter
import app.luma.core.imageloading.compose.thumbnail
import androidx.compose.ui.draw.paint
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import app.luma.core.model.MediaCollection
import app.luma.core.model.PhotoAction
import app.luma.core.model.PhotoSpace
import app.luma.designsystem.component.LumaDialog
import app.luma.designsystem.component.LumaIconWell
import app.luma.designsystem.component.LumaLinkButton
import app.luma.designsystem.component.LumaProgressRing
import app.luma.designsystem.component.LumaTextField
import app.luma.designsystem.foundation.LumaIcon
import app.luma.designsystem.foundation.LumaSurface
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.foundation.lumaClickable
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.photo.photoActionLabel
import app.luma.designsystem.theme.LumaElevationLevel
import app.luma.designsystem.theme.LumaHapticEvent
import app.luma.designsystem.theme.LumaLens
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.all.CollectionsUi
import app.luma.feature.all.R
import app.luma.feature.all.SelectionState
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/** Which inline tray is open below the action rail. At most one; the sheet never stacks panels. */
private enum class InlinePanel {
    None,
    Overview,
    Create,
    Collections,
}

/** Separate stops for a direct task and a drag to browse all actions. */
private val SheetTrayReserve = 128.dp

/**
 * The selection action sheet, drawn over the live grid.
 *
 * Deliberately not a modal [app.luma.designsystem.component.LumaBottomSheet]: adding or removing a
 * photo must stay possible while the actions are visible, so there is no scrim and no full-screen
 * blocker. The selection and secondary actions share a header. The main actions have
 * complete slots, with a second line of actions at large font scales.
 */
@Composable
fun BoxScope.SelectionActionSheet(
    selection: SelectionState,
    space: PhotoSpace,
    collections: CollectionsUi,
    collectionBusy: Boolean,
    /**
     * Library only: a Locked photo must never become a visible collection member or collage source.
     */
    creationsAllowed: Boolean,
    /** The host wired the collage route. False disables only Collage, with a visible reason. */
    collageAvailable: Boolean = true,
    onOpen: ((Long) -> Unit)?,
    onShare: () -> Unit,
    onAddToCollection: (MediaCollection) -> Unit,
    onCreateCollection: (String) -> Unit,
    onCreateCollage: (List<Long>) -> Unit,
    onMoveToLocked: (() -> Unit)?,
    onMoveOut: (() -> Unit)?,
    onDelete: (() -> Unit)?,
    onTrash: () -> Unit,
    trashEnabled: () -> Boolean,
    onRetryCollections: () -> Unit,
    onPeekHeight: (Int) -> Unit = {},
    gridPress: Long = 0L,
    collectionThumbnails: ThumbnailPipeline? = null,
    resolvePhotos: (suspend (List<Long>) -> List<Long>)? = null,
) {
    var panel by rememberSaveable { mutableStateOf(InlinePanel.None) }
    var namingCollection by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val motion = LumaTheme.motion
    val haptics = LumaTheme.haptics
    val view = LocalView.current
    val count = selection.count
    val canAct = count > 0 && !collectionBusy
    // Collage is exact: no inverted select-all, and only 2–9 photos. The reason is on the card
    // before the tap instead of in an error afterwards.
    val collageEnabled =
        creationsAllowed &&
            collageAvailable &&
            canAct &&
            !selection.allSelected &&
            count in CollageLayout.MIN_PHOTOS..CollageLayout.MAX_PHOTOS
    // Only query a bounded explicit selection while Create is visible. A changed selection
    // immediately invalidates the previous result, even when the total stays the same.
    val checkingPhotos = (panel == InlinePanel.Create || panel == InlinePanel.Overview) && collageEnabled
    val candidates = remember(selection, selection.changeToken, checkingPhotos) {
        if (checkingPhotos) selection.explicitIds().toList() else emptyList()
    }
    var photos by remember(candidates) {
        mutableStateOf<List<Long>?>(if (resolvePhotos == null) candidates else null)
    }
    LaunchedEffect(candidates) {
        if (resolvePhotos != null && candidates.isNotEmpty()) {
            photos = try {
                resolvePhotos(candidates)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // The editor can retry a failed lookup and explain permission changes.
                candidates
            }
        }
    }
    val createTools: @Composable () -> Unit = {
        CreateTray(
            count = count,
            canCreate = canAct,
            photoCount = photos?.size,
            collageEnabled = collageEnabled && photos.orEmpty().size >= CollageLayout.MIN_PHOTOS,
            collageAvailable = collageAvailable,
            allSelected = selection.allSelected,
            onNewCollection = { if (canAct) namingCollection = true },
            onCollage = {
                if (collageEnabled) {
                    val ids = photos.orEmpty()
                    if (ids.size < CollageLayout.MIN_PHOTOS) return@CreateTray
                    selection.clear()
                    onCreateCollage(ids)
                }
            },
        )
    }
    val openId = if (canAct) onOpen?.let { selection.onlySelected() } else null

    // A fixed band under the rail holds the panel and stays *below the screen* until one opens.
    // Open and close are then a single offset spring over an unchanged layout: no gesture ever has
    // to fight a height animation, and the card never re-measures under the finger. That double
    // animation (drag + animateContentSize on different curves) was the jank.
    val windowHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    val density = LocalDensity.current
    val scale = density.fontScale.coerceIn(1f, 1.6f)
    val hasDestinations = collections.items.isNotEmpty() || collections.failed || !collections.loaded
    val overview = SheetTrayReserve + (if (hasDestinations) 120.dp else 0.dp) +
        (if (onMoveToLocked != null) 56.dp else 0.dp)
    val trayReserve = if (creationsAllowed) {
        (overview * scale).coerceAtMost((windowHeight * .36f).coerceAtLeast(88.dp))
    } else 0.dp
    val reservePx = with(density) { trayReserve.toPx() }
    fun stop(target: InlinePanel): Float {
        val height = when (target) {
            InlinePanel.None -> 0.dp
            InlinePanel.Create -> SheetTrayReserve * scale
            InlinePanel.Collections -> 96.dp * scale
            InlinePanel.Overview -> trayReserve
        }
        return with(density) { (trayReserve - height).coerceAtLeast(0.dp).toPx() }
    }
    var offset by remember(reservePx) { mutableFloatStateOf(stop(panel)) }
    var settling by remember(reservePx) { mutableStateOf<Job?>(null) }
    androidx.compose.runtime.DisposableEffect(reservePx) {
        onDispose { settling?.cancel() }
    }

    fun openAt(velocity: Float) {
        if (panel == InlinePanel.None) panel = InlinePanel.Overview
        settling?.cancel()
        val target = stop(panel)
        // A direct tool can be shorter than Overview. Keep the current position when
        // switching, then settle to the new height without snapping on the first frame.
        val lowerBound = minOf(offset, target)
        settling = scope.launch {
            animate(offset, target, velocity, motion.sheetSettle) { v, _ ->
                offset = v.coerceIn(lowerBound, reservePx)
            }
        }
    }

    fun closeAt(velocity: Float) {
        settling?.cancel()
        settling = scope.launch {
            animate(offset, reservePx, velocity, motion.sheetSettle) { v, _ -> offset = v.coerceIn(0f, reservePx) }
            // The band is fully off-screen now, so dropping its content cannot be seen.
            panel = InlinePanel.None
        }
    }

    fun settle(velocity: Float) {
        if (reservePx <= 0f) return
        haptics.perform(view, LumaHapticEvent.Detent)
        // Project like a real sheet: a short flick and a long slow drag reach the same stop.
        val projected = offset + LumaLens.PROJECTION_SECONDS * velocity
        if (projected < stop(panel) + (reservePx - stop(panel)) * 0.55f) openAt(velocity) else closeAt(velocity)
    }

    fun dragBy(delta: Float) {
        if (reservePx <= 0f) return
        settling?.cancel()
        if (delta < 0f && (panel == InlinePanel.None || offset + delta < stop(panel))) {
            panel = InlinePanel.Overview
        }
        offset = (offset + delta).coerceIn(stop(panel), reservePx)
    }

    fun togglePanel(next: InlinePanel) {
        if (panel == next) closeAt(0f)
        else {
            panel = next
            openAt(0f)
        }
    }

    val settleRef by rememberUpdatedState<(Float) -> Unit> { v -> settle(v) }
    // A drag that starts anywhere on the card moves the sheet once the inner list has hit its own
    // edge; the handle, the header and the rail all feel like one surface.
    val nestedScroll =
        remember(reservePx, panel) {
            object : NestedScrollConnection {
                override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                    if (source != NestedScrollSource.UserInput) return Offset.Zero
                    if (offset <= stop(panel) + 0.5f || available.y >= 0f) return Offset.Zero
                    settling?.cancel()
                    val target = (offset + available.y).coerceAtLeast(stop(panel))
                    val spent = target - offset
                    offset = target
                    return Offset(0f, spent)
                }

                override fun onPostScroll(
                    consumed: Offset,
                    available: Offset,
                    source: NestedScrollSource,
                ): Offset {
                    if (source != NestedScrollSource.UserInput || available.y == 0f) {
                        return Offset.Zero
                    }
                    dragBy(available.y)
                    return Offset(0f, available.y)
                }

                override suspend fun onPostFling(
                    consumed: Velocity,
                    available: Velocity,
                ): Velocity {
                    if (offset > stop(panel) + 0.5f) settleRef(available.y)
                    return Velocity.Zero
                }
            }
        }

    val initialPress = remember { gridPress }
    LaunchedEffect(gridPress) {
        if (gridPress != initialPress && panel != InlinePanel.None) closeAt(0f)
    }
    BackHandler(enabled = panel != InlinePanel.None && !namingCollection) { closeAt(0f) }

    LumaSurface(
        modifier =
            Modifier.align(Alignment.BottomCenter)
                .widthIn(max = 640.dp)
                .fillMaxWidth()
                // Layout offset, not a draw-only translation: the band below the fold must not
                // occupy the grid's touch area while it is hidden. The lambda is read during
                // layout, so dragging never recomposes the sheet.
                .offset { IntOffset(0, offset.roundToInt()) }
                .nestedScroll(nestedScroll)
                .draggable(
                    orientation = Orientation.Vertical,
                    state = rememberDraggableState { delta -> dragBy(delta) },
                    onDragStopped = { velocity -> settle(velocity) },
                )
                .testTag("selection_action_sheet"),
        shape = LumaTheme.shapes.sheet,
        color = LumaTheme.colors.surfaceRaised,
        elevation = LumaElevationLevel.Modal,
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
            Column(Modifier.fillMaxWidth().onSizeChanged { onPeekHeight(it.height) }) {
                if (creationsAllowed) {
                    Box(
                        Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp)
                            .size(34.dp, 4.dp).background(LumaTheme.colors.contentSecondary.copy(alpha = .35f), LumaTheme.shapes.pill)
                    )
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val shape = LumaTheme.shapes.pill
                    Row(
                        Modifier.weight(1f).heightIn(min = 48.dp)
                            .then(
                                if (creationsAllowed) Modifier.lumaClickable(shape = shape) {
                                    if (panel == InlinePanel.None) openAt(0f) else closeAt(0f)
                                } else Modifier
                            )
                            .padding(horizontal = 8.dp)
                            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (collectionBusy) {
                            LumaProgressRing(progress = null, size = 18.dp, strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                        }
                        LumaText(
                            selectionSummary(selection),
                            style = LumaTheme.typography.control,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (creationsAllowed) {
                            Spacer(Modifier.width(6.dp))
                            LumaIcon(
                                if (panel == InlinePanel.None) LumaIcons.ChevronUp else LumaIcons.ChevronDown,
                                contentDescription = if (panel == InlinePanel.None) "Show all actions" else "Hide tools",
                                size = 18.dp,
                            )
                        }
                    }
                    if (openId != null && onOpen != null) {
                        LumaIconButton(LumaIcons.FitScreen, stringResource(R.string.all_open), { onOpen(openId) })
                    }
                    if (space != PhotoSpace.Locked && onMoveToLocked != null && panel != InlinePanel.Overview) {
                        LumaIconButton(
                            LumaIcons.Lock,
                            photoActionLabel(PhotoAction.MoveToLocked, space),
                            onMoveToLocked,
                            enabled = canAct && !selection.allSelected,
                        )
                    }
                }
                ActionRail(
                    selection = selection,
                    space = space,
                    canAct = canAct,
                    creationsAllowed = creationsAllowed,
                    createOpen = panel == InlinePanel.Create,
                    collectionsOpen = panel == InlinePanel.Collections,
                    onShare = onShare,
                    onCreate = { togglePanel(InlinePanel.Create) },
                    onCollections = { togglePanel(InlinePanel.Collections) },
                    onMoveOut = onMoveOut,
                    onDelete = onDelete,
                    onTrash = onTrash,
                    trashEnabled = trashEnabled,
                )
            }
            // Fixed band: it is laid out once and simply rides with the card, which is why the
            // open/close spring never triggers a re-measure of the sheet.
            Box(
                Modifier.fillMaxWidth().height(trayReserve).clipToBounds(),
                contentAlignment = Alignment.TopCenter,
            ) {
                when {
                    !creationsAllowed -> Unit
                    panel == InlinePanel.Overview -> {
                        Column(Modifier.fillMaxWidth().lumaVerticalScroll()) {
                            if (hasDestinations) {
                                LumaText(
                                    stringResource(R.string.create_add_to_collection),
                                    style = LumaTheme.typography.control,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                                )
                                CollectionTray(
                                    collections, collectionBusy, onRetryCollections,
                                    onNewCollection = { namingCollection = true },
                                    onPick = { closeAt(0f); onAddToCollection(it) },
                                    thumbnails = collectionThumbnails,
                                    showNew = false,
                                )
                            }
                            createTools()
                            if (onMoveToLocked != null) {
                                Box(Modifier.padding(horizontal = 8.dp)) {
                                    CreateRow(
                                        LumaIcons.Lock, photoActionLabel(PhotoAction.MoveToLocked, space),
                                        "Hide from your library and search", canAct && !selection.allSelected,
                                        onMoveToLocked,
                                    )
                                }
                            }
                        }
                    }
                    panel == InlinePanel.Create -> Column(
                        Modifier.heightIn(max = SheetTrayReserve * scale).lumaVerticalScroll()
                    ) {
                        createTools()
                    }
                    panel == InlinePanel.Collections -> Column(
                        Modifier.heightIn(max = 96.dp * scale).lumaVerticalScroll()
                    ) {
                        CollectionTray(
                            thumbnails = collectionThumbnails,
                            collections = collections,
                            busy = collectionBusy,
                            onRetry = onRetryCollections,
                            onNewCollection = { namingCollection = true },
                            onPick = { collection ->
                                closeAt(0f)
                                onAddToCollection(collection)
                            },
                        )
                    }
                }
            }
        }
    }

    if (namingCollection) {
        CollectionNameDialog(
            count = count,
            onCreate = {
                namingCollection = false
                closeAt(0f)
                onCreateCollection(it)
            },
            onDismiss = { namingCollection = false },
        )
    }
}

/**
 * The count, as a capsule above the sheet. The reference spends no header row on it; the capsule
 * carries the only fact that is not an action. The scope stays in it too ("17 photos · one day"),
 * so the day-hold truth the old second line carried is not lost to the redesign. A live region
 * keeps TalkBack current as photos are added; [busy] swaps the check for a ring during a collection
 * write.
 */
@Composable
private fun ActionRail(
    selection: SelectionState,
    space: PhotoSpace,
    canAct: Boolean,
    creationsAllowed: Boolean,
    createOpen: Boolean,
    collectionsOpen: Boolean,
    onShare: () -> Unit,
    onCreate: () -> Unit,
    onCollections: () -> Unit,
    onMoveOut: (() -> Unit)?,
    onDelete: (() -> Unit)?,
    onTrash: () -> Unit,
    trashEnabled: () -> Boolean,
) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)) {
        val locked = space == PhotoSpace.Locked
        val slots = 1 + (if (creationsAllowed) 2 else 0) +
            (if (locked && onMoveOut != null) 1 else 0) + (if (!locked || onDelete != null) 1 else 0)
        val columns = if (slots > 2 && maxWidth / slots < 74.dp * LocalDensity.current.fontScale) 2 else slots
        val width = with(LocalDensity.current) { (constraints.maxWidth / columns).toDp() }
        androidx.compose.foundation.layout.FlowRow(
            modifier = Modifier.fillMaxWidth(),
            maxItemsInEachRow = columns,
            horizontalArrangement = Arrangement.Center,
        ) {
            RailAction(
                LumaIcons.Share, photoActionLabel(PhotoAction.Share, space), false,
                canAct && !selection.allSelected, onShare, width = width,
            )
            if (creationsAllowed) {
                RailAction(
                    LumaIcons.PlusCircle, stringResource(R.string.create_action),
                    createOpen, canAct, onCreate, width = width,
                )
                RailAction(
                    LumaIcons.Collection, stringResource(R.string.create_add_short),
                    collectionsOpen, canAct, onCollections, width = width,
                )
            }
            if (locked && onMoveOut != null) {
                RailAction(
                    LumaIcons.FolderFilled, photoActionLabel(PhotoAction.MoveOutOfLocked, space),
                    false, canAct, onMoveOut, width = width,
                )
            }
            if (!locked || onDelete != null) {
                RailAction(
                    LumaIcons.Trash, photoActionLabel(PhotoAction.Delete, space), false,
                    canAct && (if (locked) !selection.allSelected else trashEnabled()),
                    if (locked) requireNotNull(onDelete) else onTrash,
                    destructive = true, width = width,
                )
            }
        }
    }
}

@Composable
private fun RailAction(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    destructive: Boolean = false,
    width: androidx.compose.ui.unit.Dp = 78.dp,
) {
    val colors = LumaTheme.colors
    val content =
        when {
            !enabled -> colors.contentDisabled
            destructive -> colors.error
            else -> colors.content
        }
    val iconTint = if (enabled && selected) colors.onAccentContainer else content
    val shape = LumaTheme.shapes.card
    Column(
        Modifier.width(width)
            .heightIn(min = 68.dp)
            .lumaClickable(shape = shape, enabled = enabled, onClick = onClick)
            .padding(vertical = 6.dp, horizontal = 2.dp)
            .semantics {
                role = androidx.compose.ui.semantics.Role.Button
                if (selected) stateDescription = "Selected"
                if (!enabled) contentDescription = "$label, unavailable"
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Top,
    ) {
        Box(
            Modifier.size(width = 48.dp, height = 30.dp)
                .then(if (selected && enabled) Modifier.background(colors.accentContainer, LumaTheme.shapes.pill) else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            LumaIcon(icon, contentDescription = null, tint = iconTint, size = 23.dp)
        }
        Spacer(Modifier.height(2.dp))
        LumaText(
            label,
            style = LumaTheme.typography.controlSmallRegular,
            color = content,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
    }
}

@Composable
private fun CreateTray(
    photoCount: Int?,
    count: Int,
    canCreate: Boolean,
    collageEnabled: Boolean,
    collageAvailable: Boolean,
    allSelected: Boolean,
    onNewCollection: () -> Unit,
    onCollage: () -> Unit,
) {
    // The reference's create menu is a list, not a pair of tiles: a 24 dp icon, one line of title,
    // and only the line that is needed. Two full-width rows read as one calm menu and leave the
    // sheet shallower than two cards ever did.
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)) {
        CreateRow(
            icon = LumaIcons.Collection,
            title = stringResource(R.string.create_collection_title),
            supporting = stringResource(R.string.create_collection_supporting),
            enabled = canCreate,
            onClick = onNewCollection,
        )
        CreateRow(
            icon = LumaIcons.Frame,
            title = stringResource(R.string.create_collage_title),
            supporting =
                when {
                    !collageAvailable -> stringResource(R.string.create_collage_unavailable_here)
                    allSelected -> stringResource(R.string.create_collage_select_individually)
                    count > CollageLayout.MAX_PHOTOS ->
                        stringResource(R.string.create_collage_too_many)
                    count < CollageLayout.MIN_PHOTOS ->
                        stringResource(R.string.create_collage_unavailable)
                    photoCount == null -> stringResource(R.string.create_collage_checking)
                    photoCount < CollageLayout.MIN_PHOTOS -> stringResource(R.string.create_collage_need_images)
                    photoCount < count -> stringResource(R.string.create_collage_images_only, photoCount)
                    else -> stringResource(R.string.create_collage_ready, photoCount)
                },
            enabled = collageEnabled,
            previewSlots = photoCount?.takeIf { collageEnabled },
            onClick = onCollage,
        )
    }
}

@Composable
private fun CreateRow(
    icon: ImageVector,
    title: String,
    supporting: String,
    enabled: Boolean,
    onClick: () -> Unit,
    previewSlots: Int? = null,
) {
    val colors = LumaTheme.colors
    Row(
        Modifier.fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(LumaTheme.shapes.card)
            .then(
                if (enabled) {
                    Modifier.lumaClickable(shape = LumaTheme.shapes.card, onClick = onClick)
                } else Modifier
            )
            .padding(horizontal = 8.dp, vertical = 6.dp)
            .semantics {
                if (!enabled) contentDescription = "$title, unavailable. $supporting"
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
            if (previewSlots != null) {
                // Match the default template without decoding any photos on a drag.
                val cells = remember(previewSlots) {
                    CollageLayout.slots(CollageTemplate.Grid, previewSlots)
                }
                Canvas(Modifier.size(26.dp)) {
                    val inset = 0.8.dp.toPx()
                    val radius = CornerRadius(1.5.dp.toPx())
                    cells.forEachIndexed { i, cell ->
                        drawRoundRect(
                            color = colors.accent,
                            topLeft = Offset(cell.left * size.width + inset, cell.top * size.height + inset),
                            size = Size(cell.width * size.width - 2 * inset, cell.height * size.height - 2 * inset),
                            cornerRadius = radius,
                            alpha = if (i % 3 == 1) .60f else 1f,
                        )
                    }
                }
            } else {
                LumaIcon(
                    icon,
                    contentDescription = null,
                    size = 24.dp,
                    tint = if (enabled) colors.accent else colors.contentDisabled,
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            LumaText(
                title,
                style = LumaTheme.typography.control,
                color = if (enabled) colors.content else colors.contentDisabled,
                maxLines = 1,
            )
            LumaText(
                supporting,
                style = LumaTheme.typography.caption,
                color = colors.contentSecondary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (enabled) {
            Spacer(Modifier.width(8.dp))
            LumaIcon(LumaIcons.ChevronRight, contentDescription = null, size = 18.dp, tint = colors.contentSecondary)
        }
    }
}

/** "12 photos · one day" reads as one thing; the scope sentence is the existing owner's words. */
@Composable
private fun selectionSummary(selection: SelectionState): String {
    val days = selection.heldDayCount()
    val numbers = remember { java.text.NumberFormat.getIntegerInstance() }
    val photos = pluralStringResource(R.plurals.all_count, selection.count, numbers.format(selection.count))
    return when {
        selection.allSelected ->
            stringResource(
                R.string.all_selected_all,
                numbers.format(selection.count),
            )
        days == 1 ->
            stringResource(
                R.string.all_scope_joiner,
                photos,
                stringResource(R.string.all_scope_one_day),
            )
        days > 1 ->
            stringResource(
                R.string.all_scope_joiner,
                photos,
                pluralStringResource(R.plurals.all_scope_days, days, days),
            )
        else -> pluralStringResource(R.plurals.all_selected_count, selection.count, selection.count)
    }
}

@Composable
private fun CollectionTray(
    collections: CollectionsUi,
    busy: Boolean,
    onRetry: () -> Unit,
    onNewCollection: () -> Unit,
    onPick: (MediaCollection) -> Unit,
    thumbnails: ThumbnailPipeline?,
    showNew: Boolean = true,
) {
    Column(Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 8.dp)) {
        when {
            busy ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 80.dp).padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LumaProgressRing(progress = null, size = 22.dp, strokeWidth = 2.dp)
                    Spacer(Modifier.width(12.dp))
                    LumaText(
                        stringResource(R.string.create_collection_progress),
                        style = LumaTheme.typography.body,
                        color = LumaTheme.colors.contentSecondary,
                    )
                }
            collections.failed ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 80.dp).padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LumaText(
                        "Collections couldn't be loaded.",
                        style = LumaTheme.typography.body,
                        color = LumaTheme.colors.contentSecondary,
                        modifier = Modifier.weight(1f),
                    )
                    LumaLinkButton("Try again", onClick = onRetry)
                }
            !collections.loaded ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 80.dp).padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LumaProgressRing(progress = null, size = 22.dp, strokeWidth = 2.dp)
                    Spacer(Modifier.width(12.dp))
                    LumaText(
                        "Loading collections",
                        style = LumaTheme.typography.body,
                        color = LumaTheme.colors.contentSecondary,
                    )
                }
            else ->
                LazyRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding =
                        androidx.compose.foundation.layout.PaddingValues(
                            start = 16.dp,
                            end = 16.dp,
                        ),
                ) {
                    if (showNew) item(key = "new", contentType = "new") {
                        CollectionCard(
                            title = stringResource(R.string.create_new_collection),
                            supporting = null,
                            icon = LumaIcons.Plus,
                            enabled = true,
                            onClick = onNewCollection,
                        )
                    }
                    if (collections.items.isEmpty()) {
                        item(key = "empty", contentType = "empty") {
                            Box(
                                Modifier.width(220.dp).heightIn(min = 76.dp),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                LumaText(
                                    stringResource(R.string.create_collection_empty_body),
                                    style = LumaTheme.typography.body,
                                    color = LumaTheme.colors.contentSecondary,
                                    maxLines = 2,
                                )
                            }
                        }
                    } else {
                        items(
                            items = collections.items,
                            key = { it.id.value },
                            contentType = { "collection" },
                        ) { collection ->
                            CollectionCard(
                                cover = collection.cover,
                                thumbnails = thumbnails,
                                title = collection.name,
                                supporting =
                                    pluralStringResource(
                                        R.plurals.all_count,
                                        collection.itemCount,
                                        collection.itemCount,
                                    ),
                                icon = LumaIcons.Collection,
                                enabled = true,
                                onClick = { onPick(collection) },
                            )
                        }
                    }
                }
        }
    }
}

@Composable
private fun CollectionCard(
    cover: app.luma.core.model.CoverImage? = null,
    thumbnails: ThumbnailPipeline? = null,
    title: String,
    supporting: String?,
    icon: ImageVector,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = LumaTheme.colors
    Row(
        Modifier.width(164.dp)
            .heightIn(min = 68.dp)
            .background(colors.surface, LumaTheme.shapes.card)
            .lumaClickable(shape = LumaTheme.shapes.card, enabled = enabled, onClick = onClick)
            .padding(10.dp)
            .semantics { contentDescription = title },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (cover != null && thumbnails != null) {
            val painter = remember(cover) { ThumbnailPainter() }
            val px = with(LocalDensity.current) { 48.dp.roundToPx() }
            Box(Modifier.size(48.dp).clip(LumaTheme.shapes.card)
                .thumbnail(thumbnails, painter, cover.mediaId.value, cover.revision,
                    cover.rotationDegrees, cover.uri, px)
                .paint(painter, contentScale = ContentScale.Crop))
        } else {
            LumaIconWell(icon = icon, size = 40.dp, tint = colors.accent)
        }
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            LumaText(
                title,
                style = LumaTheme.typography.control,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (supporting != null) {
                LumaText(
                    supporting,
                    style = LumaTheme.typography.caption,
                    color = colors.contentSecondary,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun CollectionNameDialog(count: Int, onCreate: (String) -> Unit, onDismiss: () -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    LumaDialog(
        title = stringResource(R.string.create_new_collection),
        body = pluralStringResource(R.plurals.create_collection_body, count, count),
        confirmLabel = stringResource(R.string.create_collection_confirm),
        onConfirm = {
            val clean = name.trim()
            if (clean.isNotEmpty()) onCreate(clean)
        },
        onDismissRequest = onDismiss,
        dismissLabel = stringResource(app.luma.designsystem.R.string.photo_action_cancel),
        details = {
            LumaTextField(
                value = name,
                onValueChange = { if (it.length <= 80) name = it },
                label = stringResource(R.string.create_collection_name),
                helper = stringResource(R.string.create_collection_name_hint),
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
        },
    )
}
