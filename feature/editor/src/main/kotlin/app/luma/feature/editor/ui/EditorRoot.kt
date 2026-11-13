package app.luma.feature.editor.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.luma.core.model.MediaId
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonSize
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaDialog
import app.luma.designsystem.component.LumaIconButton
import app.luma.designsystem.component.LumaSegment
import app.luma.designsystem.component.LumaSegmentedControl
import app.luma.designsystem.component.LumaSnackbarHost
import app.luma.designsystem.component.LumaSnackbarHostState
import app.luma.designsystem.component.LumaStateKind
import app.luma.designsystem.component.LumaStatePanel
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

/** Loads the photo and hosts the editor. */
@Composable
internal fun EditorRoot(
    mediaId: MediaId,
    viewModel: EditorViewModel,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val config = LocalConfiguration.current
    val density = LocalDensity.current
    // Screen-resolution preview: the long screen edge, never the full source.
    val previewEdge =
        with(density) { max(config.screenWidthDp, config.screenHeightDp).dp.roundToPx() }
            .coerceIn(720, 2560)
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
    val config = LocalConfiguration.current
    val density = LocalDensity.current
    LaunchedEffect(session, scope, reduced, config) {
        session.animationScope = scope
        session.reducedMotion = reduced
        with(density) {
            session.displayW = config.screenWidthDp.dp.roundToPx()
            session.displayH = config.screenHeightDp.dp.roundToPx()
        }
    }
    var sheet by rememberSaveable { mutableStateOf(EditorSheet.None) }
    var confirmDiscard by rememberSaveable { mutableStateOf(false) }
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
        if (session.hasChanges) confirmDiscard = true else viewModel.discard(onExit)
    }
    BackHandler(enabled = sheet == EditorSheet.None && tools.textRequest == null) { cancel() }

    LaunchedEffect(viewModel.export) {
        val e = viewModel.export
        if (e is ExportUi.Done) {
            sheet = EditorSheet.None
            viewModel.clearExportResult()
            snackbar.show("Saved copy · ${e.displayName}")
        }
    }
    LaunchedEffect(viewModel.message) {
        val m = viewModel.message ?: return@LaunchedEffect
        viewModel.messageShown()
        snackbar.show(m)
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
                e.key == Key.Backslash && mode == EditorMode.Adjust -> {
                    session.comparing = down
                    true
                }
                !down -> false
                e.isCtrlPressed && e.key == Key.Z -> {
                    if (e.isShiftPressed) session.redo() else session.undo()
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
                        EditorMode.Adjust -> Modifier.compareOnHold(session)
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
                EditorMode.Adjust -> EditorAdjustPanel(session)
                EditorMode.Markup -> MarkupPanel(session, tools)
            }
        }
    }
    val modes = remember {
        listOf(
            LumaSegment("Frame", LumaIcons.Crop),
            LumaSegment("Adjust", LumaIcons.Adjust),
            LumaSegment("Markup", LumaIcons.Markup),
        )
    }
    val modeSwitch: @Composable () -> Unit = {
        LumaSegmentedControl(
            segments = modes,
            selectedIndex = mode.ordinal,
            onSelect = {
                tools.selected = null
                viewModel.selectMode(EditorMode.entries[it])
            },
            modifier = Modifier.fillMaxWidth(),
        )
    }

    BoxWithConstraints(Modifier.fillMaxSize().then(keys)) {
        val wide = maxWidth > maxHeight && maxWidth >= 600.dp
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
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                    ) {
                        EditorTopBar(
                            mode,
                            onCancel = ::cancel,
                            onDone = { viewModel.done(onExit) },
                            insets = false,
                        )
                        HistoryStrip(session, onExport = { sheet = EditorSheet.Export })
                        Spacer(Modifier.height(8.dp))
                        modeSwitch()
                        Spacer(Modifier.height(16.dp))
                        toolsContent(true)
                    }
                }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                EditorTopBar(
                    mode,
                    onCancel = ::cancel,
                    onDone = { viewModel.done(onExit) },
                    insets = true,
                )
                canvas(Modifier.weight(1f).fillMaxWidth())
                HistoryStrip(session, onExport = { sheet = EditorSheet.Export })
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
                            .padding(horizontal = 16.dp, vertical = 16.dp)
                    ) {
                        modeSwitch()
                        Spacer(Modifier.height(16.dp))
                        toolsContent(false)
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
            onDismiss = {
                if (viewModel.export !is ExportUi.Running) viewModel.clearExportResult()
                sheet = EditorSheet.None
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
}

internal enum class EditorSheet {
    None,
    MoreRatios,
    CustomRatio,
    Straighten,
    Suggest,
    Export,
}

/** Cancel / mode title (serif, as mock 10) / Done. */
@Composable
private fun EditorTopBar(
    mode: EditorMode,
    onCancel: () -> Unit,
    onDone: () -> Unit,
    insets: Boolean,
) {
    Row(
        Modifier.fillMaxWidth()
            .then(if (insets) Modifier.windowInsetsPadding(WindowInsets.statusBars) else Modifier)
            .heightIn(min = 64.dp)
            .padding(horizontal = if (insets) 8.dp else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LumaButton("Cancel", onClick = onCancel, style = LumaButtonStyle.Text)
        LumaText(
            mode.label,
            style = LumaTheme.typography.headline,
            textAlign = TextAlign.Center,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        LumaButton("Done", onClick = onDone, size = LumaButtonSize.Compact)
        if (insets) Spacer(Modifier.width(8.dp))
    }
}

/** Undo / redo on the left, Export copy on the right, between the canvas and the controls. */
@Composable
private fun HistoryStrip(session: EditorSession, onExport: () -> Unit) {
    val canUndo by remember(session) { derivedStateOf { session.history.canUndo } }
    val canRedo by remember(session) { derivedStateOf { session.history.canRedo } }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        LumaIconButton(LumaIcons.Undo, "Undo", onClick = session::undo, enabled = canUndo)
        LumaIconButton(LumaIcons.Redo, "Redo", onClick = session::redo, enabled = canRedo)
        Spacer(Modifier.weight(1f))
        LumaButton(
            "Export copy",
            onClick = onExport,
            style = LumaButtonStyle.Text,
            leadingIcon = EditorGlyphs.Export,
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
    val show = visibleInFrame && (manipulating || tight)
    val alpha by
        animateFloatAsState(if (show) 1f else 0f, tween(if (show) 120 else 300), label = "size")
    LumaSurface(
        modifier =
            modifier
                .graphicsLayer { this.alpha = alpha }
                .semantics { liveRegion = LiveRegionMode.Polite },
        shape = LumaTheme.shapes.pill,
        color = if (tight) LumaTheme.colors.errorContainer else LumaTheme.colors.surfaceRaised,
    ) {
        LumaText(
            (if (tight) "Low resolution · " else "") +
                "${formatPx(size.width)} × ${formatPx(size.height)}",
            style = LumaTheme.typography.bodyNumeric,
            color = if (tight) LumaTheme.colors.error else LumaTheme.colors.content,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

/** Below this short edge a crop prints soft; the label says so (about 1200 px is a 4" print). */
private const val LowResolutionShortEdge = 1200
