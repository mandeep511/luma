package app.luma.feature.editor.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.luma.core.model.MediaId
import app.luma.designsystem.component.LumaBottomSheet
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonSize
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaDialog
import app.luma.designsystem.component.LumaIconButton
import app.luma.designsystem.component.LumaListRow
import app.luma.designsystem.component.LumaSnackbarHost
import app.luma.designsystem.component.LumaSnackbarHostState
import app.luma.designsystem.component.LumaStateKind
import app.luma.designsystem.component.LumaStatePanel
import app.luma.designsystem.component.LumaTool
import app.luma.designsystem.component.LumaToolRail
import app.luma.designsystem.component.lumaScrollIndicator
import app.luma.designsystem.foundation.LumaSurface
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.editor.EditorMode
import app.luma.feature.editor.EditorSession
import app.luma.feature.editor.EditorUi
import app.luma.feature.editor.EditorViewModel
import app.luma.feature.editor.ExportUi
import app.luma.feature.editor.crop.CanvasTransform
import app.luma.feature.editor.crop.CropCanvas
import app.luma.feature.editor.look.LookPanel
import app.luma.feature.editor.markup.LiveMarkup
import app.luma.feature.editor.markup.MarkupOverlay
import app.luma.feature.editor.markup.MarkupPanel
import app.luma.feature.editor.markup.MarkupRenderer
import app.luma.feature.editor.markup.MarkupTextDialog
import app.luma.feature.editor.markup.MarkupTools
import app.luma.feature.editor.markup.markupInput
import app.luma.feature.editor.markup.textNodeFor
import app.luma.feature.editor.recipe.IntSize2
import app.luma.feature.editor.recipe.RatioPreset
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch

/** Loads the photo and hosts the editor. */
@Composable
internal fun EditorRoot(
    mediaId: MediaId,
    viewModel: EditorViewModel,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val window = LocalWindowInfo.current.containerSize
    val previewEdge = max(window.width, window.height).coerceIn(720, 2560)
    LaunchedEffect(mediaId) { viewModel.open(mediaId, previewEdge) }
    Box(modifier.fillMaxSize().background(LumaTheme.colors.canvas)) {
        when (val ui = viewModel.ui) {
            EditorUi.Loading -> Unit // The viewer's image stays behind; no spinner for a fast open.
            is EditorUi.Failed ->
                LumaStatePanel(
                    kind = LumaStateKind.Error,
                    title = "Can't edit this photo",
                    body = ui.message,
                    modifier = Modifier.align(Alignment.Center).padding(24.dp),
                    action = {
                        LumaButton("Close", onClick = onExit, style = LumaButtonStyle.Secondary)
                    },
                )
            is EditorUi.Ready -> EditorContent(ui, viewModel, onExit)
        }
    }
}

/**
 * The editor (mock 10, adaptive-layouts.md "Editor"): canvas plus tools. Phone portrait puts the
 * tools in a bottom surface; a wide window (landscape, ≥ 600dp) puts the canvas at the start and
 * the tools in an end panel (320dp, 380dp from 840dp) with Cancel / mode / Done on top.
 *
 * Composition only changes with chrome state (mode, sheets, ratio lock, history flags); every live
 * value is read in draw by the canvas, the ruler and the sliders.
 */
@Composable
internal fun EditorContent(ui: EditorUi.Ready, viewModel: EditorViewModel, onExit: () -> Unit) {
    val session = ui.session
    val scope = rememberCoroutineScope()
    val reduced = LumaTheme.motion.reduced
    val window = LocalWindowInfo.current.containerSize
    val density = LocalDensity.current
    LaunchedEffect(session, scope, reduced, window) {
        session.animationScope = scope
        session.reducedMotion = reduced
        session.displayW = window.width.coerceAtLeast(1)
        session.displayH = window.height.coerceAtLeast(1)
    }
    var sheet by rememberSaveable { mutableStateOf(EditorSheet.None) }
    var confirmDiscard by rememberSaveable { mutableStateOf(false) }
    var confirmCancelExport by rememberSaveable { mutableStateOf(false) }
    var copyOpenError by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val snackbar = remember { LumaSnackbarHostState() }
    val (base, included) = rememberPreviewBase(ui.preview, session)
    val painter = rememberEditorPainter(base.value.bitmap, session)
    val tools = remember(session) { MarkupTools() }
    val live = remember(session) { LiveMarkup() }
    val renderer = remember(session) { MarkupRenderer(session.srcW, session.srcH) }
    val transform = remember(session) { CanvasTransform() }
    val overlay =
        remember(session) {
            MarkupOverlay(session, renderer, live, tools, included, density.density)
        }
    val focus = remember { FocusRequester() }

    fun cancel() {
        when {
            viewModel.export is ExportUi.Running -> confirmCancelExport = true
            session.hasChanges -> confirmDiscard = true
            else -> viewModel.discard(onExit)
        }
    }
    BackHandler(
        enabled =
            sheet == EditorSheet.None &&
                tools.textRequest == null &&
                !confirmDiscard &&
                !confirmCancelExport
    ) {
        cancel()
    }

    fun showEdits(action: () -> Unit) {
        session.comparing = false
        action()
    }
    LaunchedEffect(viewModel) {
        snapshotFlow { viewModel.message }
            .collect { message ->
                if (message != null) {
                    viewModel.messageShown()
                    launch { snackbar.show(message) }
                }
            }
    }
    LaunchedEffect(viewModel.export) {
        if (viewModel.export !is ExportUi.Running) confirmCancelExport = false
    }
    LaunchedEffect(ui) {
        focus.requestFocus()
        when {
            ui.sourceChanged ->
                snackbar.show("The file changed outside Gallery. Your saved edit is paused.")
            ui.restoredDraft -> snackbar.show("Restored your unsaved edit")
        }
    }

    val mode = viewModel.mode
    val keys =
        Modifier.focusRequester(focus).focusable().onPreviewKeyEvent { e ->
            val down = e.type == KeyEventType.KeyDown
            when {
                e.key == Key.Backslash &&
                    (mode == EditorMode.Adjust || mode == EditorMode.Look) -> {
                    session.comparing = down
                    true
                }
                !down -> false
                e.isCtrlPressed && e.key == Key.Z -> {
                    showEdits { if (e.isShiftPressed) session.redo() else session.undo() }
                    true
                }
                mode != EditorMode.Frame -> false
                e.key == Key.R -> {
                    session.rotate(clockwise = true)
                    true
                }
                e.key == Key.H -> {
                    session.flip()
                    true
                }
                e.key == Key.LeftBracket || e.key == Key.RightBracket -> {
                    val i = RatioCycle.indexOf(session.aspect.preset).coerceAtLeast(0)
                    val n = RatioCycle.size
                    val next = if (e.key == Key.RightBracket) (i + 1) % n else (i + n - 1) % n
                    session.selectRatio(RatioCycle[next])
                    true
                }
                else -> false
            }
        }

    var histogram by rememberSaveable { mutableStateOf(false) }
    val canvas: @Composable (Modifier) -> Unit = { m ->
        Box(m) {
            CropCanvas(
                session = session,
                bitmap = base.value.bitmap,
                painter = painter,
                interactive = mode == EditorMode.Frame,
                overlay = overlay,
                transform = transform,
                modifier =
                    when (mode) {
                        EditorMode.Adjust,
                        EditorMode.Look -> Modifier.compareOnHold(session)
                        EditorMode.Markup ->
                            Modifier.markupInput(session, tools, live, renderer, transform)
                        EditorMode.Frame -> Modifier
                    },
            )
            ExportSizeLabel(
                session = session,
                cap = { viewModel.exportSize(it, null, ui.hasHdr) },
                visibleInFrame = mode == EditorMode.Frame,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 8.dp),
            )
            if (mode == EditorMode.Look || mode == EditorMode.Adjust) {
                if (histogram)
                    app.luma.feature.editor.adjust.PhotoHistogram(
                        session,
                        base.value.bitmap,
                        Modifier.align(Alignment.TopStart).padding(12.dp),
                    )
                PhotoCompareButton(
                    session = session,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp),
                )
            }
            LumaSnackbarHost(
                snackbar,
                Modifier.align(Alignment.BottomCenter).navigationBarsPadding(),
            )
        }
    }
    val toolsContent: @Composable (Boolean) -> Unit = { wide ->
        Crossfade(mode, animationSpec = tween(if (reduced) 120 else 180), label = "mode") { m ->
            when (m) {
                EditorMode.Frame ->
                    FramePanel(
                        session = session,
                        onMoreRatios = { sheet = EditorSheet.MoreRatios },
                        onNumericStraighten = { sheet = EditorSheet.Straighten },
                        onSuggestFrame = {
                            viewModel.requestSuggestions()
                            sheet = EditorSheet.Suggest
                        },
                        grid = wide,
                    )
                EditorMode.Look ->
                    LookPanel(
                        session = session,
                        auto = viewModel.autoLook,
                        previews = viewModel.lookPreviews,
                        loading = viewModel.looksLoading,
                        onApply = { look -> showEdits { viewModel.applyLook(look) } },
                    )
                EditorMode.Adjust -> EditorAdjustPanel(session)
                EditorMode.Markup ->
                    MarkupPanel(
                        session,
                        tools,
                        coverFaces = { viewModel.coverDetected(session, text = false) },
                        coverText = { viewModel.coverDetected(session, text = true) },
                    )
            }
        }
    }
    val adjustmentsEdited by
        remember(session) { derivedStateOf { !session.adjustmentsSnapshot().isNeutral } }
    val markupPresent by remember(session) { derivedStateOf { session.markup.isNotEmpty() } }
    val modes =
        remember(adjustmentsEdited, markupPresent) {
            listOf(
                LumaTool("Frame", LumaIcons.Crop),
                LumaTool("Look", LumaIcons.Filter),
                LumaTool("Adjust", LumaIcons.Adjust, badge = adjustmentsEdited),
                LumaTool("Markup", LumaIcons.Markup, badge = markupPresent),
            )
        }
    var expanded by rememberSaveable(mode) { mutableStateOf(true) }
    val modeSwitch: @Composable (Boolean) -> Unit = { docked ->
        LumaToolRail(
            tools = modes,
            selectedIndex = mode.ordinal,
            expanded = if (docked) expanded else null,
            onSelect = {
                if (docked && it == mode.ordinal) {
                    expanded = !expanded
                    return@LumaToolRail
                }
                expanded = true
                tools.selected = null
                showEdits { viewModel.selectMode(EditorMode.entries[it]) }
            },
            modifier = Modifier.fillMaxWidth(),
        )
    }
    LaunchedEffect(mode) {
        if (mode == EditorMode.Look) viewModel.prepareLooks()
    }

    BoxWithConstraints(Modifier.fillMaxSize().then(keys)) {
        val wide = maxWidth > maxHeight && maxWidth >= 600.dp
        val stageHeight = maxHeight
        val narrow = maxWidth < 360.dp
        if (wide) {
            val panel: Dp = if (maxWidth >= 840.dp) 380.dp else 320.dp
            Row(Modifier.fillMaxSize()) {
                canvas(
                    Modifier.weight(1f).fillMaxHeight().windowInsetsPadding(WindowInsets.statusBars)
                )
                LumaSurface(
                    Modifier.width(panel).fillMaxHeight(),
                    color = LumaTheme.colors.surface,
                ) {
                    Column(
                        Modifier.fillMaxSize()
                            .windowInsetsPadding(WindowInsets.statusBars)
                            .windowInsetsPadding(WindowInsets.navigationBars)
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                    ) {
                        EditorTopBar(
                            mode = mode,
                            canUndo = session.history.canUndo,
                            canRedo = session.history.canRedo,
                            onCancel = ::cancel,
                            onUndo = { showEdits(session::undo) },
                            onRedo = { showEdits(session::redo) },
                            onMenu = { sheet = EditorSheet.Menu },
                            onDone = { viewModel.done(onExit) },
                            insets = false,
                            compact = true,
                        )
                        Spacer(Modifier.height(4.dp))
                        modeSwitch(false)
                        Spacer(Modifier.height(16.dp))
                        key(mode) {
                            val toolsScroll = rememberScrollState()
                            Column(
                                Modifier.fillMaxWidth()
                                    .weight(1f)
                                    .verticalScroll(toolsScroll)
                                    .lumaScrollIndicator(toolsScroll)
                            ) {
                                toolsContent(true)
                            }
                        }
                    }
                }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                EditorTopBar(
                    mode = mode,
                    canUndo = session.history.canUndo,
                    canRedo = session.history.canRedo,
                    onCancel = ::cancel,
                    onUndo = { showEdits(session::undo) },
                    onRedo = { showEdits(session::redo) },
                    onMenu = { sheet = EditorSheet.Menu },
                    onDone = { viewModel.done(onExit) },
                    insets = true,
                    compact = narrow,
                )
                canvas(Modifier.weight(1f).fillMaxWidth())
                LumaSurface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = LumaTheme.shapes.sheet,
                    color = LumaTheme.colors.surface,
                ) {
                    Column(
                        Modifier.fillMaxWidth()
                            .widthIn(max = 640.dp)
                            .align(Alignment.TopCenter)
                            .windowInsetsPadding(WindowInsets.navigationBars)
                            .padding(vertical = 8.dp)
                    ) {
                        val toolsHeight = (stageHeight * 0.32f).coerceAtMost(288.dp)
                        if (expanded) key(mode) {
                            val toolsScroll = rememberScrollState()
                            Column(
                                Modifier.fillMaxWidth()
                                    .heightIn(max = toolsHeight)
                                    .verticalScroll(toolsScroll)
                                    .lumaScrollIndicator(toolsScroll)
                            ) {
                                toolsContent(false)
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        modeSwitch(true)
                    }
                }
            }
        }
    }

    MoreRatiosSheet(
        visible = sheet == EditorSheet.MoreRatios,
        aspect = session.aspect,
        onSelect = {
            session.selectRatio(it)
            sheet = EditorSheet.None
        },
        onCustom = { sheet = EditorSheet.CustomRatio },
        onWallpaper = {
            session.selectWallpaper()
            sheet = EditorSheet.None
        },
        onDismiss = { sheet = EditorSheet.None },
    )
    if (sheet == EditorSheet.CustomRatio) {
        CustomRatioDialog(
            initial = session.aspect,
            onApply = { w, h ->
                session.selectRatio(RatioPreset.Custom, w, h)
                sheet = EditorSheet.None
            },
            onDismiss = { sheet = EditorSheet.None },
        )
    }
    if (sheet == EditorSheet.Straighten) {
        StraightenDialog(
            current = session.straighten,
            onApply = {
                session.straightenTo(it)
                sheet = EditorSheet.None
            },
            onDismiss = { sheet = EditorSheet.None },
        )
    }
    SuggestFrameSheet(
        visible = sheet == EditorSheet.Suggest,
        suggestions = viewModel.suggestions,
        preview = ui.preview,
        srcW = ui.info.width,
        srcH = ui.info.height,
        onApply = {
            session.applyRecipe(
                session.currentRecipe().copy(geometry = it.geometry),
                session.aspect,
            )
            sheet = EditorSheet.None
        },
        onDismiss = { sheet = EditorSheet.None },
    )
    if (sheet == EditorSheet.Menu) {
        LumaBottomSheet(
            visible = true,
            onDismissRequest = { sheet = EditorSheet.None },
            title = "Editing options",
        ) {
            LumaListRow(
                title = "Export a copy",
                supporting = "Write a new image; the original and this edit stay untouched",
                leading = {
                    app.luma.designsystem.component.LumaIconWell(
                        icon = EditorGlyphs.Export,
                        size = 40.dp,
                    )
                },
                onClick = {
                    sheet = EditorSheet.Export
                },
            )
            LumaListRow(
                title = if (session.comparing) "Showing original" else "Compare with original",
                supporting = "Compare light, colour and detail in Look or Adjust",
                leading = {
                    app.luma.designsystem.component.LumaIconWell(
                        icon = LumaIcons.Compare,
                        size = 40.dp,
                    )
                },
                onClick = {
                    session.comparing = !session.comparing
                    if (mode != EditorMode.Look && mode != EditorMode.Adjust) {
                        viewModel.selectMode(EditorMode.Adjust)
                    }
                    sheet = EditorSheet.None
                },
            )
            LumaListRow(
                title = if (histogram) "Hide histogram" else "Show histogram",
                supporting = "Whole photo brightness after each adjustment",
                leading = {
                    app.luma.designsystem.component.LumaIconWell(
                        icon = LumaIcons.Adjust,
                        size = 40.dp,
                    )
                },
                onClick = {
                    histogram = !histogram
                    if (histogram && mode != EditorMode.Look)
                        viewModel.selectMode(EditorMode.Adjust)
                    sheet = EditorSheet.None
                },
            )
            // Copy/Paste: the batch workflow a photographer expects from a Look, carried across
            // photos without carrying a crop that belongs to the photo it was drawn on. The copy
            // is read here, when the sheet opens, not per frame.
            val currentEdits = session.adjustmentsSnapshot()
            LumaListRow(
                title = "Copy edits",
                supporting =
                    if (currentEdits.isNeutral) "Adjust this photo or add a look first"
                    else "Light, colour and detail from this photo",
                leading = {
                    app.luma.designsystem.component.LumaIconWell(
                        icon = LumaIcons.Copy,
                        size = 40.dp,
                    )
                },
                enabled = !currentEdits.isNeutral,
                onClick =
                    if (currentEdits.isNeutral) null
                    else {
                        {
                            viewModel.copyEdits()
                            sheet = EditorSheet.None
                        }
                    },
            )
            val clipboard = viewModel.clipboard
            LumaListRow(
                title = "Paste edits",
                supporting =
                    if (!clipboard.hasEdits) "Copy edits from another photo first"
                    else
                        clipboard.sourceName?.let { "Light, colour and detail from $it" }
                            ?: "Light, colour and detail",
                leading = {
                    app.luma.designsystem.component.LumaIconWell(
                        icon = EditorGlyphs.Paste,
                        size = 40.dp,
                    )
                },
                enabled = clipboard.hasEdits,
                onClick =
                    if (!clipboard.hasEdits) null
                    else {
                        {
                            viewModel.pasteEdits()
                            sheet = EditorSheet.None
                        }
                    },
            )
            LumaListRow(
                title = "Reset all adjustments",
                supporting = "Frame, crop and markup are not changed",
                leading = {
                    app.luma.designsystem.component.LumaIconWell(
                        icon = LumaIcons.Reset,
                        size = 40.dp,
                    )
                },
                onClick = {
                    session.resetAllAdjust()
                    sheet = EditorSheet.None
                },
            )
        }
    }
    if (sheet == EditorSheet.Export) {
        ExportSheet(
            visible = true,
            requested = session.outputSize(),
            sourceMime = ui.info.mimeType,
            hasHdr = ui.hasHdr,
            cap = viewModel::exportSize,
            destination = ui.info.relativePath?.trimEnd('/') ?: "Pictures/Gallery",
            state = viewModel.export,
            onExport = viewModel::exportCopy,
            onCancelExport = viewModel::cancelExport,
            openError = copyOpenError,
            onOpenCopy = {
                copyOpenError = null
                val saved = viewModel.export as? ExportUi.Done
                if (saved != null && saved.uri.isNotEmpty()) {
                    try {
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW)
                                .setDataAndType(Uri.parse(saved.uri), "image/*")
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        )
                    } catch (_: ActivityNotFoundException) {
                        copyOpenError =
                            "No app is available to open this copy. It is saved in your library."
                    } catch (_: SecurityException) {
                        copyOpenError =
                            "This copy can no longer be opened. Check that its storage is available."
                    }
                }
            },
            onDismiss = {
                if (viewModel.export is ExportUi.Running) {
                    confirmCancelExport = true
                } else {
                    viewModel.clearExportResult()
                    copyOpenError = null
                    sheet = EditorSheet.None
                }
            },
        )
    }
    tools.textRequest?.let { req ->
        MarkupTextDialog(
            request = req,
            onApply = { text ->
                val node = textNodeFor(req, text, tools, session.srcW, session.srcH)
                val old = req.existing
                when {
                    node == null && old != null -> session.removeMarkup(old)
                    node == null -> Unit
                    old != null -> {
                        renderer.prepare(node)
                        session.replaceMarkup(old, node)
                    }
                    else -> {
                        renderer.prepare(node)
                        session.addMarkup(node)
                    }
                }
                tools.selected = null
                tools.textRequest = null
            },
            onDelete =
                req.existing?.let { old ->
                    {
                        session.removeMarkup(old)
                        tools.selected = null
                        tools.textRequest = null
                    }
                },
            onDismiss = { tools.textRequest = null },
        )
    }
    if (confirmDiscard) {
        LumaDialog(
            title = "Discard this edit?",
            body =
                "Your changes since you opened the editor will be lost. The original is unchanged.",
            confirmLabel = "Discard",
            destructive = true,
            dismissLabel = "Keep editing",
            onConfirm = {
                confirmDiscard = false
                viewModel.discard(onExit)
            },
            onDismissRequest = { confirmDiscard = false },
        )
    }
    if (confirmCancelExport && viewModel.export is ExportUi.Running) {
        LumaDialog(
            title = "Cancel this export?",
            body = "The unfinished copy will be removed. Your edit stays here.",
            confirmLabel = "Cancel export",
            destructive = true,
            dismissLabel = "Keep exporting",
            onConfirm = {
                confirmCancelExport = false
                if (viewModel.export is ExportUi.Running) viewModel.cancelExport()
            },
            onDismissRequest = { confirmCancelExport = false },
        )
    }
}

/** Comparison belongs beside the pixels, with the same accessible route as the hold gesture. */
@Composable
private fun PhotoCompareButton(session: EditorSession, modifier: Modifier = Modifier) {
    val comparing = session.comparing
    LumaButton(
        text = if (comparing) "Show edits" else "Compare",
        onClick = { session.comparing = !session.comparing },
        leadingIcon = LumaIcons.Compare,
        style = if (comparing) LumaButtonStyle.Primary else LumaButtonStyle.Secondary,
        size = LumaButtonSize.Compact,
        modifier =
            modifier.semantics {
                stateDescription = if (comparing) "Original adjustments" else "Edited adjustments"
            },
    )
}

internal enum class EditorSheet {
    None,
    MoreRatios,
    CustomRatio,
    Straighten,
    Suggest,
    Menu,
    Export,
}

/**
 * Close / mode title / undo / redo / overflow / Done. One row instead of a title row plus a history
 * row: the canvas gets that height back, and every control is still a 48 dp target.
 */
@Composable
private fun EditorTopBar(
    mode: EditorMode,
    canUndo: Boolean,
    canRedo: Boolean,
    onCancel: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onMenu: () -> Unit,
    onDone: () -> Unit,
    insets: Boolean,
    compact: Boolean = false,
) {
    Row(
        Modifier.fillMaxWidth()
            .then(if (insets) Modifier.windowInsetsPadding(WindowInsets.statusBars) else Modifier)
            .heightIn(min = 60.dp)
            .padding(horizontal = if (insets) 4.dp else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LumaIconButton(LumaIcons.Close, "Close editor", onClick = onCancel)
        if (compact) {
            // The mode rail directly below already names the mode. On a 320 dp phone the duplicate
            // title would shrink to "F..." between four icon buttons and Done.
            Spacer(Modifier.weight(1f))
        } else {
            LumaText(
                mode.label,
                style = LumaTheme.typography.headline,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f).semantics { heading() },
                maxLines = 1,
            )
        }
        LumaIconButton(LumaIcons.Undo, "Undo", onClick = onUndo, enabled = canUndo)
        LumaIconButton(LumaIcons.Redo, "Redo", onClick = onRedo, enabled = canRedo)
        LumaIconButton(LumaIcons.MoreVert, "More editing options", onClick = onMenu)
        LumaButton(
            "Done",
            onClick = onDone,
            size = LumaButtonSize.Compact,
            modifier = Modifier.padding(end = if (insets) 8.dp else 0.dp),
        )
    }
}

/**
 * Real export resolution (spec: "Tight crops expose real export resolution when relevant"). Shown
 * while the frame is being manipulated, and permanently when the crop is small. Text updates at
 * most 4 times a second with tabular figures; visibility is a graphicsLayer alpha so the readout
 * never relayouts the canvas.
 */
@Composable
private fun ExportSizeLabel(
    session: EditorSession,
    cap: (IntSize2) -> IntSize2,
    visibleInFrame: Boolean,
    modifier: Modifier = Modifier,
) {
    val size by
        produceState(cap(session.outputSize()), session) {
            snapshotFlow { session.outputSize() }
                .conflate()
                .collect {
                    value = cap(it)
                    delay(250)
                }
        }
    val tight = min(size.width, size.height) < LowResolutionShortEdge
    val manipulating by remember(session) { derivedStateOf { session.isManipulating } }
    val show = visibleInFrame && (manipulating || (tight && session.hasChanges))
    val alpha by
        animateFloatAsState(if (show) 1f else 0f, tween(if (show) 120 else 300), label = "size")
    LumaSurface(
        modifier =
            modifier
                .graphicsLayer { this.alpha = alpha }
                .semantics { liveRegion = LiveRegionMode.Polite },
        shape = LumaTheme.shapes.pill,
        color = LumaTheme.colors.surfaceRaised,
    ) {
        LumaText(
            (if (tight) "Low resolution · " else "") +
                "${formatPx(size.width)} × ${formatPx(size.height)}",
            style = LumaTheme.typography.bodyNumeric,
            color = LumaTheme.colors.content,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

/** Below this short edge a crop prints soft; the label says so (about 1200 px is a 4" print). */
private const val LowResolutionShortEdge = 1200
