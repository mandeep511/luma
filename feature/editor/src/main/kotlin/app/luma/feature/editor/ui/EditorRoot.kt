package app.luma.feature.editor.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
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
import app.luma.feature.editor.crop.CropCanvas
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
    val config = LocalConfiguration.current
    val density = LocalDensity.current
    // Screen-resolution preview: the long screen edge, never the full source.
    val previewEdge =
        with(density) { max(config.screenWidthDp, config.screenHeightDp).dp.roundToPx() }.coerceIn(720, 2560)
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
                    action = { LumaButton("Close", onClick = onExit, style = LumaButtonStyle.Secondary) },
                )
            is EditorUi.Ready -> EditorContent(ui, viewModel, onExit)
        }
    }
}

@Composable
internal fun EditorContent(ui: EditorUi.Ready, viewModel: EditorViewModel, onExit: () -> Unit) {
    val session = ui.session
    val scope = rememberCoroutineScope()
    val reduced = LumaTheme.motion.reduced
    LaunchedEffect(session, scope, reduced) {
        session.animationScope = scope
        session.reducedMotion = reduced
    }
    var sheet by rememberSaveable { mutableStateOf(EditorSheet.None) }
    var confirmDiscard by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { LumaSnackbarHostState() }
    val painter = rememberEditorPainter(ui.preview, session)

    fun cancel() {
        if (session.hasChanges) confirmDiscard = true else viewModel.discard(onExit)
    }
    BackHandler(enabled = sheet == EditorSheet.None) { cancel() }

    LaunchedEffect(viewModel.export) {
        when (val e = viewModel.export) {
            is ExportUi.Done -> {
                sheet = EditorSheet.None
                viewModel.clearExportResult()
                snackbar.show("Saved copy · ${e.displayName}")
            }
            else -> Unit
        }
    }
    LaunchedEffect(ui.restoredDraft) {
        if (ui.restoredDraft) snackbar.show("Restored your unsaved edit")
    }

    Column(Modifier.fillMaxSize()) {
        EditorTopBar(
            mode = viewModel.mode,
            onCancel = ::cancel,
            onDone = { viewModel.done(onExit) },
        )
        Box(Modifier.weight(1f).fillMaxWidth()) {
            CropCanvas(
                session = session,
                bitmap = ui.preview,
                painter = painter,
                interactive = viewModel.mode == EditorMode.Frame,
                modifier = if (viewModel.mode == EditorMode.Adjust) Modifier.compareOnHold(session) else Modifier,
            )
            ExportSizeLabel(
                session = session,
                capped = viewModel::exportSize,
                visibleInFrame = viewModel.mode == EditorMode.Frame,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 8.dp),
            )
            LumaSnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
        }
        HistoryStrip(
            session = session,
            onExport = { sheet = EditorSheet.Export },
        )
        LumaSurface(
            modifier = Modifier.fillMaxWidth(),
            shape = LumaTheme.shapes.sheet,
            color = LumaTheme.colors.surface,
        ) {
            Column(
                Modifier.fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(horizontal = 16.dp, vertical = 16.dp)
            ) {
                val modes = remember {
                    listOf(
                        LumaSegment("Frame", LumaIcons.Crop),
                        LumaSegment("Adjust", LumaIcons.Adjust),
                        LumaSegment("Markup", LumaIcons.Markup),
                    )
                }
                LumaSegmentedControl(
                    segments = modes,
                    selectedIndex = viewModel.mode.ordinal,
                    onSelect = { viewModel.selectMode(EditorMode.entries[it]) },
                )
                Spacer(Modifier.height(16.dp))
                Crossfade(viewModel.mode, animationSpec = tween(180), label = "mode") { m ->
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
                            )
                        EditorMode.Adjust -> EditorAdjustPanel(session)
                        EditorMode.Markup -> MarkupPlaceholder()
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
            session.applyRecipe(session.currentRecipe().copy(geometry = it.geometry))
            sheet = EditorSheet.None
        },
        onDismiss = { sheet = EditorSheet.None },
    )
    if (sheet == EditorSheet.Export) {
        val requested = session.outputSize()
        ExportSheet(
            visible = true,
            requested = requested,
            capped = viewModel.exportSize(requested),
            destination = ui.info.relativePath?.trimEnd('/') ?: "Pictures/Gallery",
            state = viewModel.export,
            onExport = viewModel::exportCopy,
            onCancelExport = viewModel::cancelExport,
            onDismiss = { sheet = EditorSheet.None },
        )
    }
    if (confirmDiscard) {
        LumaDialog(
            title = "Discard this edit?",
            body = "Your changes since you opened the editor will be lost. The original is unchanged.",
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
private fun EditorTopBar(mode: EditorMode, onCancel: () -> Unit, onDone: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .windowInsetsPadding(WindowInsets.statusBars)
            .heightIn(min = 64.dp)
            .padding(horizontal = 8.dp),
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
        Spacer(Modifier.width(8.dp))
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
        LumaIconButton(EditorGlyphs.Undo, "Undo", onClick = session::undo, enabled = canUndo)
        LumaIconButton(EditorGlyphs.Redo, "Redo", onClick = session::redo, enabled = canRedo)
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
 * while the frame is being manipulated, and permanently when the crop is small. Text updates at most
 * 4 times a second; visibility is a graphicsLayer alpha so the readout never relayouts the canvas.
 */
@Composable
private fun ExportSizeLabel(
    session: EditorSession,
    capped: (IntSize2) -> IntSize2,
    visibleInFrame: Boolean,
    modifier: Modifier = Modifier,
) {
    val size by
        produceState(capped(session.outputSize()), session) {
            snapshotFlow { session.outputSize() }
                .conflate()
                .collect {
                    value = capped(it)
                    delay(250)
                }
        }
    val tight = min(size.width, size.height) < LowResolutionShortEdge
    val visible by remember(session) { derivedStateOf { session.isManipulating } }
    val show = visibleInFrame && (visible || tight)
    val alpha by androidx.compose.animation.core.animateFloatAsState(if (show) 1f else 0f, tween(if (show) 120 else 300), label = "size")
    LumaSurface(
        modifier = modifier.graphicsLayer { this.alpha = alpha }.semantics { liveRegion = LiveRegionMode.Polite },
        shape = LumaTheme.shapes.pill,
        color = if (tight) LumaTheme.colors.errorContainer else LumaTheme.colors.surfaceRaised,
    ) {
        LumaText(
            (if (tight) "Low resolution · " else "") + "${formatPx(size.width)} × ${formatPx(size.height)}",
            style = LumaTheme.typography.bodyNumeric,
            color = if (tight) LumaTheme.colors.error else LumaTheme.colors.content,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

/** Below this short edge a crop prints soft; the label says so (about 1200 px is a 4" print). */
private const val LowResolutionShortEdge = 1200

@Composable
private fun MarkupPlaceholder() {
    Column(Modifier.fillMaxWidth().padding(vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        LumaText("Markup", style = LumaTheme.typography.title)
        Spacer(Modifier.height(4.dp))
        LumaText(
            "Pen, text, arrow and redaction arrive in the next build.",
            color = LumaTheme.colors.contentSecondary,
            textAlign = TextAlign.Center,
        )
    }
}
