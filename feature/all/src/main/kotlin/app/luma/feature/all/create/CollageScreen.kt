package app.luma.feature.all.create

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.Saver
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.navigation3.runtime.NavKey
import app.luma.core.model.MediaId
import app.luma.designsystem.component.LumaAdjustmentSlider
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonSize
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaDialog
import app.luma.designsystem.component.LumaFilterChip
import app.luma.designsystem.component.LumaIconButton
import app.luma.designsystem.component.LumaLinearProgress
import app.luma.designsystem.component.LumaProgressRing
import app.luma.designsystem.component.LumaSnackbarHost
import app.luma.designsystem.component.LumaSnackbarHostState
import app.luma.designsystem.component.LumaSnackbarResult
import app.luma.designsystem.component.LumaStateKind
import app.luma.designsystem.component.LumaStatePanel
import app.luma.designsystem.component.LumaTool
import app.luma.designsystem.component.LumaToolRail
import app.luma.designsystem.component.lumaScrollIndicator
import app.luma.designsystem.foundation.LumaIcon
import app.luma.designsystem.foundation.LumaSurface
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.foundation.lumaClickable
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaHapticEvent
import app.luma.designsystem.theme.LumaTheme
import dev.zacsweers.metrox.viewmodel.metroViewModel
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import app.luma.designsystem.component.LumaBottomSheet
import app.luma.designsystem.component.LumaSavedActions
import kotlinx.serialization.Serializable

/** Navigation 3 key for a collage made from an explicit, already-resolved photo selection. */
@Serializable data class CollageRoute(val ids: List<Long>) : NavKey

/** Entry point. `:app` owns the back stack; this surface owns only its editing session. */
@Composable
fun CollageScreen(
    ids: List<Long>,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    /**
     * Opens the catalog picker on this task. It suspends until the owner picks or cancels, so the
     * collage keeps its session (and its photos) behind the picker route. Null hides Add/Replace.
     */
    onPickPhotos: (suspend (multiple: Boolean) -> List<MediaId>?)? = null,
    /**
     * Opens the saved image. [MediaId] is the catalog item when it is already known; null means the
     * host should open the published URI itself. Null callback keeps the snackbar informational.
     */
    onOpenSaved: ((SavedCollage, MediaId?) -> Unit)? = null,
    viewModel: CollageViewModel = metroViewModel(),
) {
    val saver = remember(ids, viewModel) {
        Saver<CollageDraft, Any>(
            save = { restored ->
                val session = (viewModel.ui as? CollageUi.Ready)?.session
                with(CollageDraft.Saver) { save(session?.captureDraft(ids) ?: restored) }
            },
            restore = { CollageDraft.Saver.restore(it) },
        )
    }
    val draft = rememberSaveable(ids, saver = saver) { CollageDraft() }
    LaunchedEffect(ids) {
        viewModel.open(ids, draft.takeIf { it.routeIds == ids && it.order.isNotEmpty() })
    }
    val snackbar = remember { LumaSnackbarHostState() }
    LaunchedEffect(viewModel.message) {
        val m = viewModel.message ?: return@LaunchedEffect
        viewModel.messageShown()
        snackbar.show(m)
    }
    Box(modifier.fillMaxSize().background(LumaTheme.colors.canvas)) {
        when (val ui = viewModel.ui) {
            CollageUi.Loading ->
                Column(
                    Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    LumaProgressRing(progress = null, size = 30.dp)
                    Spacer(Modifier.height(12.dp))
                    LumaText(
                        "Preparing your photos",
                        style = LumaTheme.typography.body,
                        color = LumaTheme.colors.contentSecondary,
                    )
                }
            is CollageUi.Failed -> {
                // A dead end is a design bug. The most likely cause is a selection with fewer than
                // two photos once videos are dropped, so the failure offers the one repair that
                // keeps the task: pick photos, and the editor reopens with them. "Close" stays as
                // the quiet exit.
                LumaStatePanel(
                    kind = LumaStateKind.Error,
                    title = "Can't make this collage",
                    body = ui.message,
                    modifier = Modifier.align(Alignment.Center).padding(24.dp),
                    action = {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (onPickPhotos != null) {
                                LumaButton(
                                    "Choose photos",
                                    onClick = { viewModel.requestChoosePhotos(onPickPhotos) },
                                )
                            }
                            LumaButton(
                                "Close",
                                onClick = onDone,
                                style = LumaButtonStyle.Secondary,
                            )
                        }
                    },
                )
            }
            is CollageUi.Ready -> CollageContent(ui, viewModel, onDone, snackbar, onPickPhotos)
        }
        val saved = (viewModel.save as? CollageSaveUi.Done)?.saved
        LumaBottomSheet(
            visible = saved != null,
            onDismissRequest = viewModel::clearResult,
            title = "Collage saved",
        ) {
            if (saved != null) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                    LumaText(saved.displayName, style = LumaTheme.typography.body)
                    LumaText(
                        "Pictures/Gallery · ${saved.widthPx} × ${saved.heightPx}",
                        color = LumaTheme.colors.contentSecondary,
                        modifier = Modifier.padding(top = 4.dp, bottom = 16.dp),
                    )
                    LumaSavedActions(saved.uri, "image/jpeg", "View collage", onOpenSaved?.let { open ->
                        {
                            val id = viewModel.savedMediaId
                            viewModel.clearResult()
                            open(saved, id)
                        }
                    })
                    LumaButton("Keep editing", viewModel::clearResult, Modifier.fillMaxWidth(), LumaButtonStyle.Text)
                }
            }
        }
        LumaSnackbarHost(
            snackbar,
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding(),
        )
    }
}

private enum class CollageTool {
    Layout,
    Format,
    Border,
    Photos,
}

/**
 * The collage tray is a complete, fixed panel: the canvas must not move when a photo context opens,
 * and the surface is not a draggable sheet, so it must not look like one. 76 dp of tools plus 140
 * dp of content holds every tool and the framing context without re-measuring the screen.
 */
private val CollageTrayHeight = 196.dp

@Composable
private fun CollageContent(
    ui: CollageUi.Ready,
    viewModel: CollageViewModel,
    onDone: () -> Unit,
    snackbar: LumaSnackbarHostState,
    onPickPhotos: (suspend (multiple: Boolean) -> List<MediaId>?)?,
) {
    val session = ui.session
    var tool by rememberSaveable { mutableIntStateOf(0) }
    var photoPanel by rememberSaveable { mutableStateOf(false) }
    var confirmDiscard by rememberSaveable { mutableStateOf(false) }
    val photoIndex = if (photoPanel) session.focusedSlot else -1
    // An undo, a template change or a cleared focus takes the context away with it.
    LaunchedEffect(session.focusedSlot) {
        if (session.focusedSlot < 0) photoPanel = false
    }
    // Reading the whole `save` object here would recompose this screen — top bar, eight cells and
    // the eleven-tile rail — on every export tick. These derived values change only when the phase
    // changes (idle → running → done/failed), while the progress fraction is read in the bar's draw
    // lambda below.
    val savingNow by remember { derivedStateOf { viewModel.save is CollageSaveUi.Running } }
    val failure by remember {
        derivedStateOf { (viewModel.save as? CollageSaveUi.Failed)?.reason }
    }
    val addPhotos: (() -> Unit)? = onPickPhotos?.let { pick ->
        { viewModel.requestAddPhotos(pick) }
    }
    val replacePhoto: (() -> Unit)? = onPickPhotos?.let { pick ->
        { viewModel.requestReplacePhoto(pick) }
    }
    val tools = remember {
        listOf(
            LumaTool("Layout", LumaIcons.Grid),
            LumaTool("Format", LumaIcons.Crop),
            LumaTool("Border", LumaIcons.Frame),
            LumaTool("Photos", LumaIcons.Image),
        )
    }
    fun close() {
        if (session.isEdited) confirmDiscard = true else onDone()
    }
    BackHandler(enabled = !savingNow) {
        // Back leaves the photo context first; the next Back leaves the editor. One control owns
        // one exit, so the cross and the system gesture agree.
        if (photoPanel) {
            photoPanel = false
            session.clearFocus()
        } else close()
    }
    LaunchedEffect(failure) {
        val message = failure ?: return@LaunchedEffect
        // A failed export keeps the whole session intact, so the honest recovery is the same verb
        // again, not a trip back through the picker. The collage is still on screen behind this.
        val result =
            snackbar.show(
                message = message,
                actionLabel = "Try again",
                durationMillis = 8000,
            )
        if (result == LumaSnackbarResult.ActionPerformed && !savingNow) viewModel.save()
    }
    // A video in the selection is left out on purpose, but never silently: the header only says
    // "8 photos", so without this sentence the owner would think a photo went missing. Keyed on the
    // count, not on `ui`, because every preview decode republishes a new Ready.
    val skippedVideos = ui.skippedVideos
    LaunchedEffect(skippedVideos) {
        if (skippedVideos > 0) {
            snackbar.show(
                if (skippedVideos == 1) "One video was left out — a collage holds photos."
                else "$skippedVideos videos were left out — a collage holds photos."
            )
        }
    }

    // The screen width is the window width in modern Android (configuration is per-window), so this
    // needs no BoxWithConstraints of its own — the nested subcomposition was pure overhead on every
    // open.
    val wide = LocalConfiguration.current.screenWidthDp >= 720
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            CollageTopBar(
                count = session.count,
                canUndo = session.canUndo,
                canRedo = session.canRedo,
                saving = savingNow,
                onClose = ::close,
                onUndo = session::undo,
                onRedo = session::redo,
                onSave = viewModel::save,
            )
            if (savingNow) {
                LumaLinearProgress(
                    // Read in the bar's own draw lambda: an export tick repaints the bar instead
                    // of recomposing the top bar, the canvas and the rail.
                    progress = { (viewModel.save as? CollageSaveUi.Running)?.fraction ?: 0f },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    contentDescription = "Saving collage",
                )
            }
            if (wide) {
                Row(Modifier.fillMaxSize()) {
                    CollageCanvas(
                        ui = ui,
                        onOpenPhoto = { index ->
                            session.focus(index)
                            photoPanel = true
                        },
                        modifier = Modifier.weight(1f).fillMaxSize(),
                    )
                    CollageTray(
                        ui = ui,
                        toolIndex = tool,
                        tools = tools,
                        photoIndex = photoIndex,
                        onExitPhoto = {
                            photoPanel = false
                            session.clearFocus()
                        },
                        onContentHeight = null,
                        onTool = { tool = it },
                        onAddPhotos = addPhotos,
                        onReplacePhoto = replacePhoto,
                        modifier =
                            Modifier.width(380.dp)
                                .fillMaxSize()
                                .windowInsetsPadding(WindowInsets.navigationBars),
                    )
                }
            } else {
                // A real sheet with exactly two meaningful positions: the peek (handle + tool rail)
                // and the point where the active panel's own content ends. Fixed fractions were
                // useless in both directions — the low one hid most of a tool, the high one covered
                // the collage — so the sheet now snaps to the content it is showing: a short
                // framing panel stops early, a long one stops at the ceiling and scrolls. On a
                // small screen the collage keeps whatever the panel does not need.
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                    val density = LocalDensity.current
                    val sheetCeiling = min(maxHeight * 0.72f, 580.dp)
                    val navInset = WindowInsets.navigationBars.asPaddingValues()
                        .calculateBottomPadding()
                    // The sheet wraps its content instead of being forced to a height. Forcing it
                    // would be circular: `LumaSurface` propagates its min constraint, so the panel
                    // would always measure the sheet's own height and could never shrink.
                    val contentCeiling = (sheetCeiling - navInset).coerceAtLeast(CollageTrayHeight)
                    var contentPx by remember { mutableIntStateOf(0) }
                    val openHeight =
                        (if (contentPx <= 0) sheetCeiling
                        else with(density) { contentPx.toDp() } + navInset)
                            .coerceIn(CollageTrayHeight, sheetCeiling)
                    val maxOffsetPx =
                        with(density) { (openHeight - CollageTrayHeight).toPx() }
                            .coerceAtLeast(1f)
                    var sheetFraction by rememberSaveable { mutableFloatStateOf(1f) }
                    val scope = rememberCoroutineScope()
                    fun settleSheet() {
                        // Two snap points, both useful: the peek, or the whole panel. There is no
                        // intermediate stop that shows half a tool.
                        val target = if (sheetFraction < 0.5f) 0f else 1f
                        scope.launch {
                            animate(sheetFraction, target, 0f, tween(200)) { value, _ ->
                                sheetFraction = value
                            }
                        }
                    }
                    // The peek is exactly the tool rail. Choosing a tool, or touching a photo, is
                    // the intent to see controls, so the sheet opens itself instead of showing a
                    // half-clipped row.
                    fun expandSheet() {
                        if (sheetFraction <= 0.01f) return
                        scope.launch {
                            animate(sheetFraction, 0f, 0f, tween(220)) { value, _ ->
                                sheetFraction = value
                            }
                        }
                    }
                    CollageCanvas(
                        ui = ui,
                        onOpenPhoto = { index ->
                            session.focus(index)
                            photoPanel = true
                            expandSheet()
                        },
                        modifier =
                            Modifier.fillMaxSize().padding(bottom = CollageTrayHeight),
                    )
                    CollageTray(
                        ui = ui,
                        toolIndex = tool,
                        tools = tools,
                        photoIndex = photoIndex,
                        onExitPhoto = {
                            photoPanel = false
                            session.clearFocus()
                        },
                        onContentHeight = { contentPx = it },
                        onTool = {
                            tool = it
                            expandSheet()
                        },
                        onAddPhotos = addPhotos,
                        onReplacePhoto = replacePhoto,
                        onSheetDrag = { delta ->
                            sheetFraction =
                                (sheetFraction + delta / maxOffsetPx).coerceIn(0f, 1f)
                        },
                        onSheetDragEnd = ::settleSheet,
                        modifier =
                            Modifier.align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                // Wrap the content, capped so a long panel scrolls rather than
                                // growing past the sheet ceiling.
                                .windowInsetsPadding(WindowInsets.navigationBars)
                                .heightIn(max = contentCeiling)
                                .offset {
                                    IntOffset(0, (sheetFraction * maxOffsetPx).roundToInt())
                                },
                    )
                }
            }
        }
    }

    if (confirmDiscard) {
        LumaDialog(
            title = "Discard this collage?",
            body =
                "The arrangements and framings you chose won't be saved. The photos are untouched.",
            confirmLabel = "Discard",
            dismissLabel = "Keep editing",
            destructive = true,
            onConfirm = {
                confirmDiscard = false
                onDone()
            },
            onDismissRequest = { confirmDiscard = false },
        )
    }
}

@Composable
private fun CollageTopBar(
    count: Int,
    canUndo: Boolean,
    canRedo: Boolean,
    saving: Boolean,
    onClose: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onSave: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth()
            .windowInsetsPadding(WindowInsets.statusBars)
            .heightIn(min = 64.dp)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LumaIconButton(LumaIcons.Close, "Close collage", onClick = onClose)
        Column(Modifier.weight(1f).padding(start = 8.dp)) {
            LumaText("Collage", style = LumaTheme.typography.headline, maxLines = 1)
            LumaText(
                pluralStringResource(
                    app.luma.feature.all.R.plurals.create_collage_count,
                    count,
                    count,
                ),
                style = LumaTheme.typography.caption,
                color = LumaTheme.colors.contentSecondary,
                maxLines = 1,
            )
        }
        LumaIconButton(LumaIcons.Undo, "Undo", onClick = onUndo, enabled = canUndo)
        LumaIconButton(LumaIcons.Redo, "Redo", onClick = onRedo, enabled = canRedo)
        LumaButton(
            text = if (saving) "Saving" else "Save",
            onClick = onSave,
            enabled = !saving,
            // No spinner while exporting. We have real progress, so the determinate bar above is
            // the honest indicator; an indeterminate spinner would ask for a frame every vsync and
            // compete with the encoder for the CPU it needs, which is exactly when the UI is
            // allowed to be calm rather than busy.
            size = LumaButtonSize.Compact,
            modifier = Modifier.padding(end = 8.dp),
        )
    }
}

@Composable
internal fun CollageCanvas(
    ui: CollageUi.Ready,
    modifier: Modifier = Modifier,
    onOpenPhoto: (Int) -> Unit = {},
) {
    val session = ui.session
    val options = session.options
    BoxWithConstraints(
        modifier.padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        val density = LocalDensity.current
        val ratio = options.aspect.ratio
        val width = min(maxWidth, maxHeight * ratio)
        val height = width / ratio
        val widthPx = with(density) { width.roundToPx() }.coerceAtLeast(1)
        val heightPx = with(density) { height.roundToPx() }.coerceAtLeast(1)
        val gapPx = options.borderFraction * min(widthPx, heightPx)
        val radiusPx = options.radiusFraction * min(widthPx, heightPx)
        val slots = CollageLayout.slots(options.template, session.count)
        val haptics = LumaTheme.haptics
        val view = LocalView.current
        // A held photo lifts off its slot and the ghost follows the finger. The point is read
        // inside
        // the offset lambda, so following the finger is layout-only: the cells never recompose.
        var dragFrom by remember { mutableIntStateOf(-1) }
        var dragHover by remember { mutableIntStateOf(-1) }
        var dragPoint by remember { mutableStateOf(Offset.Zero) }
        val corner = RoundedCornerShape(with(density) { radiusPx.toDp() })
        LumaSurface(
            modifier = Modifier.size(width, height),
            shape = LumaTheme.shapes.card,
            color = Color(options.background.argb),
        ) {
            Box(Modifier.fillMaxSize()) {
                slots.forEachIndexed { index, slot ->
                    val id = session.order.getOrNull(index) ?: return@forEachIndexed
                    val frame = session.frameMap[id] ?: return@forEachIndexed
                    val rect = CollageExportMath.slotRect(slot, widthPx, heightPx, gapPx)
                    val left = with(density) { rect.left.toDp() }
                    val top = with(density) { rect.top.toDp() }
                    val w = with(density) { rect.width().toDp() }
                    val h = with(density) { rect.height().toDp() }
                    val focused = session.focusedSlot == index
                    CollageCell(
                        id = id,
                        index = index,
                        count = session.count,
                        focused = focused,
                        dragging = dragFrom == index,
                        // The cell reads its own key, so an arrival redraws one tile instead of
                        // recomposing the canvas, the top bar and the tray with it.
                        previews = ui.previews,
                        frame = frame,
                        radiusDp = with(density) { radiusPx.toDp() },
                        onOpenControls = { onOpenPhoto(index) },
                        onFrameStart = {
                            // A pinch must never raise the tray across the second finger.
                            session.focus(index)
                            session.beginFrameEdit()
                        },
                        onFrameEnd = session::endFrameEdit,
                        onRotate = { delta ->
                            session.focus(index)
                            session.editFrame(index) {
                                it.rotation = CollageSnap.normalize(it.rotation + delta)
                            }
                        },
                        onReset = {
                            session.focus(index)
                            session.editFrame(index) { it.reset() }
                        },
                        // TalkBack's road to the framing verbs. The gesture path is unavailable to
                        // a screen reader, so each slot must expose the same moves as named
                        // actions; every one is a single undo step, like its gesture twin.
                        onEdit = { edit ->
                            session.focus(index)
                            session.editFrame(index, edit)
                        },
                        isDragActive = { dragFrom >= 0 },
                        onDragStart = { local ->
                            dragFrom = index
                            dragHover = index
                            dragPoint = Offset(rect.left + local.x, rect.top + local.y)
                            haptics.perform(view, LumaHapticEvent.SelectionStart)
                        },
                        onDragTo = { local ->
                            val point = Offset(rect.left + local.x, rect.top + local.y)
                            dragPoint = point
                            val hover =
                                CollageExportMath.slotIndexAt(
                                    slots,
                                    widthPx,
                                    heightPx,
                                    gapPx,
                                    point.x,
                                    point.y,
                                )
                            if (hover != dragHover) {
                                dragHover = hover
                                if (hover >= 0) {
                                    haptics.perform(view, LumaHapticEvent.Detent)
                                }
                            }
                        },
                        onDragEnd = { dropped ->
                            if (dropped && dragFrom >= 0 && dragHover >= 0 && dragHover != dragFrom) {
                                session.swap(dragFrom, dragHover)
                                haptics.perform(view, LumaHapticEvent.SelectionOn)
                            }
                            dragFrom = -1
                            dragHover = -1
                        },
                        modifier =
                            Modifier.offset {
                                    IntOffset(rect.left.roundToInt(), rect.top.roundToInt())
                                }
                                .size(w, h)
                                .then(
                                    if (focused)
                                        Modifier.border(2.dp, LumaTheme.colors.accent, corner)
                                    else Modifier
                                ),
                    )
                }
                // The slot the photo would land in: a quiet accent wash and one border, over the
                // photo, so the hand can see the target without reading a label.
                if (dragHover in slots.indices && dragHover != dragFrom) {
                    val hoverRect =
                        CollageExportMath.slotRect(slots[dragHover], widthPx, heightPx, gapPx)
                    Box(
                        Modifier.offset {
                                IntOffset(hoverRect.left.roundToInt(), hoverRect.top.roundToInt())
                            }
                            .size(
                                with(density) { hoverRect.width().toDp() },
                                with(density) { hoverRect.height().toDp() },
                            )
                            .background(LumaTheme.colors.accent.copy(alpha = 0.16f), corner)
                            .border(2.dp, LumaTheme.colors.accent, corner)
                    )
                }
                if (dragFrom in slots.indices) {
                    val fromRect =
                        CollageExportMath.slotRect(slots[dragFrom], widthPx, heightPx, gapPx)
                    val id = session.order.getOrNull(dragFrom)
                    val bitmap = id?.let { ui.previews[it] }
                    if (bitmap != null) {
                        Box(
                            Modifier.offset {
                                    IntOffset(
                                        (dragPoint.x - fromRect.width() / 2f).roundToInt(),
                                        (dragPoint.y - fromRect.height() / 2f).roundToInt(),
                                    )
                                }
                                .size(
                                    with(density) { fromRect.width().toDp() },
                                    with(density) { fromRect.height().toDp() },
                                )
                                .graphicsLayer {
                                    scaleX = 1.04f
                                    scaleY = 1.04f
                                }
                                .clip(corner)
                                .background(LumaTheme.colors.surfacePlaceholder)
                        ) {
                            // Same reason as the strip: one wrapper per bitmap, not per frame.
                            val ghost = remember(bitmap) { bitmap.asImageBitmap() }
                            Image(
                                ghost,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CollageCell(
    id: Long,
    index: Int,
    count: Int,
    focused: Boolean,
    dragging: Boolean,
    previews: CollagePreviews,
    frame: CollageFrame,
    radiusDp: androidx.compose.ui.unit.Dp,
    onOpenControls: () -> Unit,
    onFrameStart: () -> Unit,
    onFrameEnd: () -> Unit,
    onRotate: (Float) -> Unit,
    onReset: () -> Unit,
    /** Runs one framing edit as one undo step, with this slot focused. */
    onEdit: ((CollageFrame) -> Unit) -> Unit,
    isDragActive: () -> Boolean,
    onDragStart: (Offset) -> Unit,
    onDragTo: (Offset) -> Unit,
    onDragEnd: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Read inside the cell so only this tile recomposes when its own preview lands.
    val bitmap = previews[id]
    val shape = remember(radiusDp) { RoundedCornerShape(radiusDp) }
    val haptics = LumaTheme.haptics
    val view = LocalView.current
    // Which slot axis is currently snapped. Drawn inside the cell, so the guide is exactly the
    // axis the photo is aligning to; it is state only while a finger is down.
    var guide by remember { mutableIntStateOf(0) }
    // The measured slot, for TalkBack's pan/zoom actions: limits are a function of the slot size,
    // and the accessibility layer has no gesture stream to read it from.
    var cellSize by remember { mutableStateOf(IntSize.Zero) }
    fun panBy(dx: Float, dy: Float) {
        val picture = bitmap ?: return
        if (cellSize.width <= 0 || cellSize.height <= 0) return
        onEdit { target ->
            CollageExportMath.panFrame(
                target,
                dx,
                dy,
                picture.width,
                picture.height,
                cellSize.width.toFloat(),
                cellSize.height.toFloat(),
            )
        }
    }
    fun zoomBy(factor: Float) {
        val picture = bitmap ?: return
        if (cellSize.width <= 0 || cellSize.height <= 0) return
        onEdit { target ->
            CollageExportMath.zoomFrame(
                target,
                factor,
                picture.width,
                picture.height,
                cellSize.width.toFloat(),
                cellSize.height.toFloat(),
            )
        }
    }
    val guideColor = LumaTheme.colors.accent.copy(alpha = 0.8f)
    Box(
        modifier
            .clip(shape)
            .background(LumaTheme.colors.surfacePlaceholder)
            .onSizeChanged { cellSize = it }
            // The held photo steps back while its ghost follows the finger.
            .graphicsLayer { alpha = if (dragging) 0.35f else 1f }
            .pointerInput(frame, index) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { offset -> onDragStart(offset) },
                    onDrag = { change, _ ->
                        onDragTo(change.position)
                        change.consume()
                    },
                    onDragEnd = { onDragEnd(true) },
                    onDragCancel = { onDragEnd(false) },
                )
            }
            .pointerInput(frame, index, bitmap) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    guide = 0
                    var started = false
                    var pastSlop = false
                    var accumulated = Offset.Zero
                    // A tick only when an axis *engages*, never on every frame and never when the
                    // photo was already centred or straight before the finger arrived.
                    val motion = CollageMotion(frame)
                    var wasX = CollageSnap.centre(frame.offsetX) != null
                    var wasY = CollageSnap.centre(frame.offsetY) != null
                    var wasAngle = CollageSnap.rightAngle(frame.rotation) != null
                    do {
                        val event = awaitPointerEvent()
                        // Once the long-press move has lifted the photo, it owns the gesture; the
                        // framing path must not also pan it. Both the shared drag flag and a
                        // consumed change end this loop before it can steal a move.
                        if (isDragActive() || event.changes.any { it.isConsumed }) break
                        val zoom = event.calculateZoom()
                        val spin = event.calculateRotation()
                        val pan = event.calculatePan()
                        if (!pastSlop) {
                            accumulated += pan
                            if (
                                accumulated.getDistance() > viewConfiguration.touchSlop ||
                                    zoom != 1f ||
                                    spin != 0f
                            ) {
                                pastSlop = true
                            }
                        }
                        if (pastSlop) {
                            if (!started) {
                                started = true
                                onFrameStart()
                            }
                            val width = size.width.coerceAtLeast(1).toFloat()
                            val height = size.height.coerceAtLeast(1).toFloat()
                            val previousAngle = frame.rotation
                            val previousScale = frame.scale
                            if (zoom != 1f) {
                                frame.scale = (frame.scale * zoom).coerceIn(1f, 4f)
                            }
                            if (spin != 0f) {
                                frame.rotation = motion.turn(spin)
                                val isAngle = CollageSnap.rightAngle(frame.rotation) != null
                                if (isAngle && !wasAngle) {
                                    haptics.perform(view, LumaHapticEvent.Detent)
                                }
                                wasAngle = isAngle
                            }
                            // Never pan a photo off its own slot. The covering crop itself is slack
                            // (a portrait in a square slot can move vertically before any pinch),
                            // and rotation grows the drawn bounds further.
                            val cover =
                                CollageExportMath.minScaleForRotation(
                                    frame.rotation,
                                    size.width.toFloat().coerceAtLeast(1f),
                                    size.height.toFloat().coerceAtLeast(1f),
                                )
                            val limits =
                                CollageExportMath.panLimits(
                                    srcW = bitmap?.width ?: 0,
                                    srcH = bitmap?.height ?: 0,
                                    dstW = size.width.toFloat().coerceAtLeast(1f),
                                    dstH = size.height.toFloat().coerceAtLeast(1f),
                                    effectiveScale = max(frame.scale, cover),
                                    rotationDegrees = frame.rotation,
                                )
                            var dx = pan.x
                            var dy = pan.y
                            // Anchor the photo under the fingers even for an off-centre pinch.
                            if (previousScale != frame.scale || previousAngle != frame.rotation) {
                                val pivot = event.calculateCentroid(useCurrent = false)
                                if (pivot != Offset.Unspecified) {
                                    val oldCover = CollageExportMath.minScaleForRotation(previousAngle, width, height)
                                    val ratio = max(frame.scale, cover) / max(previousScale, oldCover)
                                    val radians = Math.toRadians((frame.rotation - previousAngle).toDouble())
                                    val c = kotlin.math.cos(radians).toFloat() * ratio
                                    val sin = kotlin.math.sin(radians).toFloat() * ratio
                                    val px = pivot.x - (0.5f + frame.offsetX) * width
                                    val py = pivot.y - (0.5f + frame.offsetY) * height
                                    dx += (1f - c) * px + sin * py
                                    dy += (1f - c) * py - sin * px
                                }
                            }
                            motion.move(frame, dx / width, dy / height, limits)
                            val isX = frame.offsetX == 0f
                            val isY = frame.offsetY == 0f
                            if ((isX && !wasX) || (isY && !wasY)) {
                                haptics.perform(view, LumaHapticEvent.Detent)
                            }
                            wasX = isX
                            wasY = isY
                            guide = (if (isX) 1 else 0) or (if (isY) 2 else 0)
                            event.changes.forEach { it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                    if (started) onFrameEnd()
                    guide = 0
                }
            }
            .pointerInput(frame, index) {
                detectTapGestures(
                    onTap = { onOpenControls() },
                    onDoubleTap = { onReset() },
                )
            }
            .semantics {
                contentDescription = "Photo ${index + 1} of $count"
                stateDescription =
                    if (focused)
                        "Selected. Pinch to zoom, drag to move, twist to straighten, double tap to reset."
                    else "Tap to open framing controls"
                role = Role.Button
                customActions =
                    listOf(
                        androidx.compose.ui.semantics.CustomAccessibilityAction(
                            "Rotate clockwise"
                        ) {
                            onRotate(90f)
                            true
                        },
                        androidx.compose.ui.semantics.CustomAccessibilityAction(
                            "Rotate anticlockwise"
                        ) {
                            onRotate(-90f)
                            true
                        },
                        androidx.compose.ui.semantics.CustomAccessibilityAction(
                            "Straighten this photo"
                        ) {
                            onReset()
                            true
                        },
                        // The rest of the gesture grammar, named. A screen reader cannot pinch or
                        // drag a photo, so pan and zoom need their own verbs or the framing tools
                        // are half-usable for anyone not using two fingers.
                        androidx.compose.ui.semantics.CustomAccessibilityAction("Pan image left") {
                            panBy(-0.08f, 0f)
                            true
                        },
                        androidx.compose.ui.semantics.CustomAccessibilityAction("Pan image right") {
                            panBy(0.08f, 0f)
                            true
                        },
                        androidx.compose.ui.semantics.CustomAccessibilityAction("Pan image up") {
                            panBy(0f, -0.08f)
                            true
                        },
                        androidx.compose.ui.semantics.CustomAccessibilityAction("Pan image down") {
                            panBy(0f, 0.08f)
                            true
                        },
                        androidx.compose.ui.semantics.CustomAccessibilityAction("Zoom in") {
                            zoomBy(1.25f)
                            true
                        },
                        androidx.compose.ui.semantics.CustomAccessibilityAction("Zoom out") {
                            zoomBy(1f / 1.25f)
                            true
                        },
                    )
            }
    ) {
        if (bitmap != null && !bitmap.isRecycled) {
            val paint = remember {
                android.graphics.Paint(
                    android.graphics.Paint.FILTER_BITMAP_FLAG or
                        android.graphics.Paint.ANTI_ALIAS_FLAG
                )
            }
            val matrix = remember { android.graphics.Matrix() }
            val dst = remember { android.graphics.RectF() }
            androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                dst.set(0f, 0f, size.width, size.height)
                // The exact same matrix the exporter uses. Reading frame state here invalidates
                // draw only; no recomposition and no per-frame allocation.
                CollageExportMath.frameMatrix(
                    out = matrix,
                    dst = dst,
                    srcW = bitmap.width,
                    srcH = bitmap.height,
                    scale = frame.scale,
                    panX = frame.offsetX,
                    panY = frame.offsetY,
                    rotationDegrees = frame.rotation,
                )
                drawIntoCanvas { it.nativeCanvas.drawBitmap(bitmap, matrix, paint) }
            }
        } else {
            // A real placeholder: the slot's own number, not a blur of a photo that isn't loaded.
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                LumaText(
                    "${index + 1}",
                    style = LumaTheme.typography.titleNumeric,
                    color = LumaTheme.colors.contentDisabled,
                )
            }
        }
        if (guide != 0) {
            androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                val stroke = 1.dp.toPx()
                if (guide and 1 != 0) {
                    drawLine(
                        guideColor,
                        Offset(size.width / 2f, 0f),
                        Offset(size.width / 2f, size.height),
                        stroke,
                    )
                }
                if (guide and 2 != 0) {
                    drawLine(
                        guideColor,
                        Offset(0f, size.height / 2f),
                        Offset(size.width, size.height / 2f),
                        stroke,
                    )
                }
            }
        }
    }
}

@Composable
internal fun CollageTray(
    ui: CollageUi.Ready,
    toolIndex: Int,
    tools: List<LumaTool>,
    photoIndex: Int,
    onExitPhoto: () -> Unit,
    onSheetDrag: ((Float) -> Unit)? = null,
    onSheetDragEnd: (() -> Unit)? = null,
    /** Reports the measured height of the handle + rail + panel, so the sheet can snap to it. */
    onContentHeight: ((Int) -> Unit)? = null,
    onTool: (Int) -> Unit,
    onAddPhotos: (() -> Unit)?,
    onReplacePhoto: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val session = ui.session
    val frame = if (photoIndex >= 0) session.frameAt(photoIndex) else null
    LumaSurface(
        modifier = modifier,
        shape = LumaTheme.shapes.sheet,
        color = LumaTheme.colors.surface,
    ) {
        Column(
            Modifier.fillMaxWidth()
                .then(
                    if (onContentHeight != null)
                        Modifier.onGloballyPositioned { onContentHeight(it.size.height) }
                    else Modifier
                )
        ) {
            if (onSheetDrag != null) {
                // A real handle for a real sheet: drag it up to use the vertical space.
                Row(
                    Modifier.fillMaxWidth()
                        .height(22.dp)
                        .draggable(
                            orientation = Orientation.Vertical,
                            state = rememberDraggableState { delta -> onSheetDrag(delta) },
                            onDragStopped = { onSheetDragEnd?.invoke() },
                        ),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Spacer(
                        Modifier.size(width = 34.dp, height = 4.dp)
                            .background(LumaTheme.colors.divider, LumaTheme.shapes.pill)
                    )
                }
            } else {
                Spacer(Modifier.height(6.dp))
            }
            if (frame != null) {
                PhotoHeader(
                    index = photoIndex,
                    count = session.count,
                    frame = frame,
                    onExit = onExitPhoto,
                )
                FramingTools(
                    session = session,
                    index = photoIndex,
                    frame = frame,
                    onReplacePhoto = onReplacePhoto,
                    onRemove = {
                        if (session.removeAt(photoIndex)) onExitPhoto()
                    },
                    modifier =
                        Modifier.fillMaxWidth()
                            // `fill = false`: take the content height, not the leftover sheet
                            // space. That is what lets the sheet size itself to this panel.
                            .weight(1f, fill = false)
                            .padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 10.dp),
                )
            } else {
                LumaToolRail(
                    tools = tools,
                    selectedIndex = toolIndex,
                    onSelect = onTool,
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                )
                val scroll = rememberScrollState()
                Column(
                    Modifier.fillMaxWidth()
                        // Same rule as the framing panel: wrap the content, scroll only when the
                        // content is taller than the sheet's ceiling.
                        .weight(1f, fill = false)
                        .verticalScroll(scroll)
                        .lumaScrollIndicator(scroll)
                        .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp)
                ) {
                    when (
                        CollageTool.entries[toolIndex.coerceIn(0, CollageTool.entries.size - 1)]
                    ) {
                        CollageTool.Layout -> LayoutTools(session, ui.previews, onAddPhotos = onAddPhotos)
                        CollageTool.Format -> FormatTools(session)
                        CollageTool.Border -> BorderTools(session)
                        CollageTool.Photos ->
                            PhotoTools(
                                ui,
                                onAddPhotos = onAddPhotos,
                                onReplacePhoto = onReplacePhoto,
                            )
                    }
                }
            }
        }
    }
}

/**
 * The photo context: one line that names the photo and its live angle, a cross back to the main
 * tools, and exactly the framing verbs. It replaces the tool rail rather than adding a second bar,
 * so the canvas never moves under the finger when the context opens.
 */
@Composable
private fun PhotoHeader(
    index: Int,
    count: Int,
    frame: CollageFrame,
    onExit: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 76.dp).padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LumaText(
            "Photo ${index + 1} of $count",
            style = LumaTheme.typography.control,
            maxLines = 1,
        )
        Spacer(Modifier.weight(1f))
        PhotoAngle(frame)
        LumaIconButton(LumaIcons.Close, "Back to tools", onClick = onExit)
    }
}

/** The live angle. A fixed-width slot and a real sign keep it from twitching while twisting. */
@Composable
private fun PhotoAngle(frame: CollageFrame) {
    val angle = CollageSnap.normalize(frame.rotation).roundToInt()
    LumaText(
        text = "${if (angle > 0) "+" else ""}$angle°",
        style = LumaTheme.typography.caption,
        color = LumaTheme.colors.contentSecondary,
        maxLines = 1,
        textAlign = androidx.compose.ui.text.style.TextAlign.End,
        modifier = Modifier.widthIn(min = 44.dp).padding(end = 4.dp),
    )
}

/**
 * The framing verbs. "Align" and "Straighten" are the two halves of the assist; the canvas does the
 * same work continuously while a finger is down. Both are one undo step, and the tick is the same
 * detent the rest of the app uses for a value landing on neutral.
 */
@Composable
private fun FramingTools(
    session: CollageSession,
    index: Int,
    frame: CollageFrame,
    onReplacePhoto: (() -> Unit)?,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LumaTheme.haptics
    val view = LocalView.current
    // Derived, not read directly: a twist changes the transform every frame, and only the flip
    // from "untouched" to "edited" may invalidate this row or its Reset button.
    val edited by remember(frame) { derivedStateOf { frame.isEdited } }
    fun run(edit: (CollageFrame) -> Unit) {
        if (session.editFrame(index, edit)) haptics.perform(view, LumaHapticEvent.Detent)
    }
    // The panel is exactly as tall as this content. It used to stretch to a fixed sheet height,
    // which put the zoom control a screen away from the verbs behind a field of empty surface. The
    // sheet now snaps to this height, so the collage keeps the rest of the screen.
    Column(modifier) {
        // The same icon-over-label grammar as the tool rail: the context replaces the tools, it does
        // not put a second, louder control language underneath the canvas.
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FramingAction(LumaIcons.Align, "Align") { run { it.centre() } }
            FramingAction(LumaIcons.Straighten, "Straighten") { run { it.straighten() } }
            FramingAction(LumaIcons.Retry, "90°") { run { it.rotateQuarterTurn() } }
            FramingAction(LumaIcons.Reset, "Reset", enabled = edited) { run { it.reset() } }
            if (onReplacePhoto != null) {
                FramingAction(LumaIcons.Swap, "Replace", onClick = onReplacePhoto)
            }
            FramingAction(
                LumaIcons.Minus,
                "Remove",
                enabled = session.count > CollageLayout.MIN_PHOTOS,
                onClick = onRemove,
            )
        }
        Spacer(Modifier.height(12.dp))
        // Always present: zoom is the fine control for the same gesture the verbs start, and it is
        // the reason the panel needs height at all. Hiding it until "expanded" is what produced a
        // half-empty drawer with the control out of reach.
        LumaAdjustmentSlider(
            value = { frame.scale },
            onValueChange = { value -> frame.scale = value.coerceIn(1f, 4f) },
            label = "Zoom",
            valueRange = 1f..4f,
            neutral = 1f,
            onValueChangeStarted = { session.beginFrameEdit() },
            onValueChangeFinished = { session.endFrameEdit() },
            valueText = { value -> "%.1f×".format(value) },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(4.dp))
        LumaText(
            "Drag to move · hold to move to another slot · twist to straighten",
            style = LumaTheme.typography.caption,
            color = LumaTheme.colors.contentSecondary,
        )
    }
}

@Composable
private fun FramingAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val colors = LumaTheme.colors
    Column(
        Modifier.width(76.dp)
            .heightIn(min = 64.dp)
            .lumaClickable(shape = LumaTheme.shapes.control, enabled = enabled, onClick = onClick)
            .padding(vertical = 6.dp, horizontal = 4.dp)
            .semantics {
                role = Role.Button
                if (!enabled) contentDescription = "$label, unavailable"
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        LumaIcon(
            icon,
            contentDescription = null,
            size = 23.dp,
            tint = if (enabled) colors.content else colors.contentDisabled,
        )
        Spacer(Modifier.height(2.dp))
        LumaText(
            label,
            style = LumaTheme.typography.controlSmallRegular,
            color = if (enabled) colors.content else colors.contentDisabled,
            maxLines = 1,
        )
    }
}

@Composable
private fun LayoutTools(
    session: CollageSession,
    previews: CollagePreviews,
    onAddPhotos: (() -> Unit)?,
) {
    val options = session.options
    val count = session.count
    // Computed once per count, not per gap tick: dragging the border slider must not rebuild the
    // style list or the slot geometry eight times a frame.
    val styles = remember(count) { CollageLayout.stylesFor(count) }
    val chosen =
        remember(count, options.template) {
            CollageLayout.representativeOf(options.template, count)
        }
    // Read in the tile's draw lambda, so a gap or radius drag invalidates the pixels of the visible
    // previews instead of recomposing them.
    val gap = remember(session) { { session.options.borderFraction } }
    val radius = remember(session) { { session.options.radiusFraction } }
    val activeIndex = styles.indexOf(chosen).coerceAtLeast(0)
    val strip = androidx.compose.foundation.lazy.rememberLazyListState(activeIndex)
    LaunchedEffect(activeIndex, count) {
        val layout = strip.layoutInfo
        val tile = layout.visibleItemsInfo.firstOrNull { it.index == activeIndex }
        if (tile == null || tile.offset < layout.viewportStartOffset ||
            tile.offset + tile.size > layout.viewportEndOffset
        ) {
            strip.scrollToItem(activeIndex)
        }
    }
    // The template strip owns the full width: it is the primary decision here, and squeezing it
    // beside two buttons is what made this row feel crowded. Commands move to their own row.
    LazyRow(
        Modifier.fillMaxWidth(),
        state = strip,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(end = 8.dp),
    ) {
        items(styles, key = { it.name }, contentType = { 0 }) { template ->
            TemplateTile(
                template = template,
                count = count,
                selected = chosen == template,
                gapFraction = gap,
                radiusFraction = radius,
                previews = previews,
                session = session,
                onClick = { session.change { it.copy(template = template) } },
            )
        }
    }
    Spacer(Modifier.height(10.dp))
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onAddPhotos != null) {
            LumaButton(
                text = "Add photos",
                onClick = onAddPhotos,
                enabled = session.count < CollageLayout.MAX_PHOTOS,
                style = LumaButtonStyle.Secondary,
                size = LumaButtonSize.Compact,
                leadingIcon = LumaIcons.Plus,
            )
        }
        LumaButton(
            text = "Shuffle order",
            onClick = session::shuffle,
            style = LumaButtonStyle.Secondary,
            size = LumaButtonSize.Compact,
            leadingIcon = LumaIcons.Swap,
        )
    }
    Spacer(Modifier.height(8.dp))
    LumaText(
        "Pinch to zoom, drag to move, twist to straighten. Hold a photo to move it to another slot.",
        style = LumaTheme.typography.caption,
        color = LumaTheme.colors.contentSecondary,
    )
}

/** The slot rects and rounded clip paths of one style tile, rebuilt only when its geometry changes. */
private class TilePathCache {
    val rects = ArrayList<android.graphics.RectF>()
    val paths = ArrayList<android.graphics.Path>()
    private var w = -1f
    private var h = -1f
    private var gap = -1f
    private var radius = -1f
    private var count = -1

    fun needs(count: Int, w: Float, h: Float, gap: Float, radius: Float): Boolean =
        count != this.count || w != this.w || h != this.h || gap != this.gap || radius != this.radius

    fun rebuild(slots: List<CollageSlot>, w: Float, h: Float, gap: Float, radius: Float) {
        this.count = slots.size
        this.w = w
        this.h = h
        this.gap = gap
        this.radius = radius
        rects.clear()
        paths.clear()
        val widthPx = w.toInt().coerceAtLeast(1)
        val heightPx = h.toInt().coerceAtLeast(1)
        for (slot in slots) {
            val rect = android.graphics.RectF()
            CollageExportMath.slotRect(slot, widthPx, heightPx, gap, rect)
            rects.add(rect)
            val path = android.graphics.Path()
            path.addRoundRect(rect, radius, radius, android.graphics.Path.Direction.CW)
            paths.add(path)
        }
    }
}

@Composable
private fun TemplateTile(
    template: CollageTemplate,
    count: Int,
    selected: Boolean,
    gapFraction: () -> Float,
    radiusFraction: () -> Float,
    previews: CollagePreviews,
    session: CollageSession,
    onClick: () -> Unit,
) {
    val colors = LumaTheme.colors
    val slots = remember(template, count) { CollageLayout.slots(template, count) }
    val paint = remember { android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG) }
    // Rects and their rounded clip paths depend on the template, the count, the tile size, the gap
    // and the radius — not on which previews exist. Building them per draw meant ~30 Path
    // constructions per tile on every preview arrival (19 draw passes per open); built once, the
    // steady-state draw is a clip plus a bitmap blit per slot.
    val cache = remember(template, count) { TilePathCache() }
    val matrix = remember { android.graphics.Matrix() }
    val aspect = session.options.aspect.ratio
    Column(
        Modifier.width(80.dp)
            .selectable(
                selected = selected,
                role = Role.Tab,
                interactionSource = null,
                indication = null,
                onClick = onClick,
            )
            .semantics {
                role = Role.Tab
                this.selected = selected
            },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(64.dp)
                .background(
                    if (selected) colors.accentContainer else colors.surfacePlaceholder,
                    LumaTheme.shapes.card,
                )
                .border(
                    1.dp,
                    if (selected) colors.accent else colors.divider,
                    LumaTheme.shapes.card,
                )
                .padding(5.dp),
            contentAlignment = Alignment.Center,
        ) {
            androidx.compose.foundation.Canvas(
                Modifier.size(54.dp * min(1f, aspect), 54.dp / max(1f, aspect))
            ) {
                drawRect(Color(session.options.background.argb))
                // Both fractions are read here, in the draw phase, so a slider drag repaints the
                // tile without recomposing it.
                val w = size.width
                val h = size.height
                val gapPx = gapFraction() * min(w, h)
                val radiusPx = (radiusFraction() * min(w, h)).coerceIn(0f, min(w, h) / 4f)
                // With the owner's own photos inside the slots, choosing a style is a look at the
                // result instead of a guess at a diagram. The bitmaps are the previews already in
                // memory (no extra decode); a slot falls back to the flat shape until its photo
                // lands, so the tile never shows a hole.
                val native = drawContext.canvas.nativeCanvas
                if (cache.needs(slots.size, w, h, gapPx, radiusPx)) {
                    cache.rebuild(slots, w, h, gapPx, radiusPx)
                }
                slots.forEachIndexed { index, _ ->
                    val dst = cache.rects[index]
                    val frame = session.frameAt(index)
                    val photo = frame?.let { previews[it.mediaId.value] }?.takeIf { !it.isRecycled }
                    native.save()
                    if (photo == null || frame == null) {
                        drawRoundRect(
                            color = if (selected) colors.accent else colors.contentSecondary,
                            topLeft = androidx.compose.ui.geometry.Offset(dst.left, dst.top),
                            size =
                                androidx.compose.ui.geometry.Size(
                                    dst.width().coerceAtLeast(1f),
                                    dst.height().coerceAtLeast(1f),
                                ),
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(radiusPx),
                        )
                    } else {
                        native.clipPath(cache.paths[index])
                        CollageExportMath.frameMatrix(
                            matrix, dst, photo.width, photo.height, frame.scale,
                            frame.offsetX, frame.offsetY, frame.rotation,
                        )
                        native.drawBitmap(photo, matrix, paint)
                    }
                    native.restore()
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        LumaText(
            template.label,
            style =
                if (selected) LumaTheme.typography.controlSmall
                else LumaTheme.typography.controlSmallRegular,
            color = if (selected) colors.content else colors.contentSecondary,
            maxLines = 1,
        )
    }
}

@Composable
private fun FormatTools(session: CollageSession) {
    val options = session.options
    LazyRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(end = 8.dp),
    ) {
        items(CollageAspect.entries, key = { it.name }, contentType = { 0 }) { aspect ->
            LumaFilterChip(
                label = aspect.label,
                selected = options.aspect == aspect,
                onSelectedChange = { session.change { it.copy(aspect = aspect) } },
            )
        }
    }
    Spacer(Modifier.height(12.dp))
    LumaText(
        "Background",
        style = LumaTheme.typography.controlSmall,
        color = LumaTheme.colors.contentSecondary,
    )
    Spacer(Modifier.height(4.dp))
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CollageBackground.entries.forEach { background ->
            val selected = options.background == background
            Box(
                Modifier.size(44.dp)
                    .clip(LumaTheme.shapes.circle)
                    .background(Color(background.argb))
                    .border(
                        if (selected) 2.dp else 1.dp,
                        if (selected) LumaTheme.colors.accent else LumaTheme.colors.outline,
                        LumaTheme.shapes.circle,
                    )
                    .lumaClickable(
                        shape = LumaTheme.shapes.circle,
                        onClick = { session.change { it.copy(background = background) } },
                    )
                    .semantics {
                        contentDescription = background.label
                        role = Role.RadioButton
                        this.selected = selected
                    }
            )
        }
    }
}

@Composable
private fun BorderTools(session: CollageSession) {
    // Every value is read in draw by the slider, so a drag invalidates the canvas (which must
    // re-measure the slots) but not this tray. One `before` capture makes the whole drag one step.
    var before by remember { mutableStateOf(session.options) }
    LumaAdjustmentSlider(
        value = { session.options.borderDp },
        onValueChange = { v -> session.preview { it.copy(borderDp = v) } },
        label = "Gap",
        valueRange = 0f..24f,
        neutral = 0f,
        valueText = { "${it.roundToInt()} dp" },
        onValueChangeStarted = { before = session.options },
        onValueChangeFinished = { session.commitLive(before) },
    )
    Spacer(Modifier.height(8.dp))
    LumaAdjustmentSlider(
        value = { session.options.radiusDp },
        onValueChange = { v -> session.preview { it.copy(radiusDp = v) } },
        label = "Corner radius",
        valueRange = 0f..40f,
        neutral = 0f,
        valueText = { "${it.roundToInt()} dp" },
        onValueChangeStarted = { before = session.options },
        onValueChangeFinished = { session.commitLive(before) },
    )
}

@Composable
private fun PhotoTools(
    ui: CollageUi.Ready,
    onAddPhotos: (() -> Unit)?,
    onReplacePhoto: (() -> Unit)?,
) {
    val session = ui.session
    val focused = session.focusedSlot
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onAddPhotos != null) {
            LumaButton(
                text =
                    if (session.count >= CollageLayout.MAX_PHOTOS) {
                        "${session.count} of ${CollageLayout.MAX_PHOTOS} photos"
                    } else "Add photos",
                onClick = onAddPhotos,
                enabled = session.count < CollageLayout.MAX_PHOTOS,
                style = LumaButtonStyle.Secondary,
                size = LumaButtonSize.Compact,
                leadingIcon = LumaIcons.Plus,
            )
        }
        if (focused >= 0 && onReplacePhoto != null) {
            LumaButton(
                text = "Replace",
                onClick = onReplacePhoto,
                style = LumaButtonStyle.Secondary,
                size = LumaButtonSize.Compact,
                leadingIcon = LumaIcons.Swap,
            )
            LumaButton(
                text = "Reset",
                onClick = { session.frameAt(focused)?.reset() },
                style = LumaButtonStyle.Text,
                size = LumaButtonSize.Compact,
                leadingIcon = LumaIcons.Reset,
            )
        }
    }
    Spacer(Modifier.height(4.dp))
    LumaText(
        if (focused >= 0)
            "Tap a photo here to put it in slot ${focused + 1}. Or hold a photo on the canvas to drag it."
        else "Hold a photo on the canvas to move it. Or tap a slot, then a photo here.",
        style = LumaTheme.typography.caption,
        color = LumaTheme.colors.contentSecondary,
    )
    Spacer(Modifier.height(6.dp))
    LazyRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(end = 8.dp),
    ) {
        itemsIndexed(session.order, key = { _, id -> id }, contentType = { _, _ -> 0 }) { index, id
            ->
            val bitmap = ui.previews[id]
            val selected = focused == index
            Box(
                Modifier.size(64.dp)
                    .clip(LumaTheme.shapes.card)
                    .background(LumaTheme.colors.surfacePlaceholder)
                    .border(
                        if (selected) 2.dp else 1.dp,
                        if (selected) LumaTheme.colors.accent else LumaTheme.colors.divider,
                        LumaTheme.shapes.card,
                    )
                    .lumaClickable(
                        shape = LumaTheme.shapes.card,
                        onClick = {
                            if (focused >= 0 && focused != index) session.swap(focused, index)
                            else session.focus(index)
                        },
                    ),
                contentAlignment = Alignment.BottomStart,
            ) {
                if (bitmap != null && !bitmap.isRecycled) {
                    // Cached per bitmap: `asImageBitmap()` allocates a new wrapper on every call,
                    // and a new wrapper makes Compose re-upload the texture. Called bare in
                    // composition, every preview arrival re-uploaded all N thumbnails — which is why
                    // an eight-photo open cost ~40 ms per publish against ~2 ms for two photos.
                    val image = remember(bitmap) { bitmap.asImageBitmap() }
                    Image(
                        bitmap = image,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                LumaText(
                    "${index + 1}",
                    style = LumaTheme.typography.caption,
                    color = Color.White,
                    modifier =
                        Modifier.padding(4.dp)
                            .background(Color.Black.copy(alpha = 0.45f), LumaTheme.shapes.pill)
                            .padding(horizontal = 5.dp, vertical = 1.dp),
                )
            }
        }
    }
}
