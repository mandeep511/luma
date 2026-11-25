package app.luma.feature.viewer.details

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.mandatorySystemGestures
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import app.luma.core.model.MediaItem
import app.luma.designsystem.component.LumaIconButton
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.viewer.R
import app.luma.feature.viewer.ViewerDestination
import app.luma.feature.viewer.zoom.fitRect
import app.luma.feature.viewer.zoom.orientedHeight
import app.luma.feature.viewer.zoom.orientedWidth
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

/**
 * Details, direction A "Story" (docs/design/viewer-details.md). Composed by the viewer above the
 * pager only while details is engaged; fills the screen.
 *
 * Draws the held print (the current photo via [photo], moving from the viewer's fit rect at p = 0
 * to the 288dp print at p = 1, so the hand-off is invisible) and the story sheet. [progress] is
 * read only in layout/draw lambdas: a drag or the spring never recomposes. [details] null renders
 * the catalog headline with skeletons (§7 Loading).
 *
 * [photo] must draw the already-decoded bitmap filling the modifier it gets (Crop or FillBounds at
 * the photo's own aspect). It is also used for face crops and similar-shot thumbnails.
 */
@Composable
fun ViewerDetailsLayer(
    item: MediaItem,
    details: MediaDetails?,
    progress: ViewerDetailsProgress,
    photo: @Composable (Modifier) -> Unit,
    onRequestClose: () -> Unit,
    modifier: Modifier = Modifier,
    actions: DetailsActions = DetailsActions.None,
    onNavigate: (ViewerDestination) -> Unit = {},
    onOpenAiSetup: () -> Unit = {},
    /** False for Locked: Details may not offer a jump to the library timeline. */
    inLibrary: Boolean = true,
) {
    val state = rememberDetailsSheetState()
    ViewerDetailsLayer(
        item,
        details,
        progress,
        photo,
        onRequestClose,
        state,
        modifier,
        actions,
        onNavigate,
        onOpenAiSetup,
        inLibrary,
    )
}

/**
 * Details as a side pane (phone landscape, Expanded and wider; adaptive-layouts.md "Viewer"): the
 * same story sections without the held print, in a column the caller sizes and slides in. The photo
 * stays fully visible beside it.
 */
@Composable
fun ViewerDetailsPane(
    item: MediaItem,
    details: MediaDetails?,
    photo: @Composable (Modifier) -> Unit,
    onRequestClose: () -> Unit,
    modifier: Modifier = Modifier,
    actions: DetailsActions = DetailsActions.None,
    onNavigate: (ViewerDestination) -> Unit = {},
    onOpenAiSetup: () -> Unit = {},
    /** False for Locked: Details may not offer a jump to the library timeline. */
    inLibrary: Boolean = true,
) {
    val typography = LumaTheme.typography
    val styles = remember(typography) { DetailsStyles(typography) }
    val copy = remember { DetailsCopy() }
    // A fresh sheet state per photo: expansion and selection belong to the story being read.
    val state = key(item.id) { rememberDetailsSheetState() }
    val progress = remember { ViewerDetailsProgress(1f, reducedMotion = true) }
    val noPump = remember { DragPumpHandle {} }
    val navBottom = rememberDetailsBottomInsetPx()
    val headline =
        remember(details, item) {
            if (details != null) copy.headline(details) else catalogHeadline(copy, item)
        }
    var correcting by remember(item.id) { mutableStateOf<DetailsPerson?>(null) }
    var check by remember(item.id) { mutableStateOf<WatermarkCheck?>(null) }
    val colors = LumaTheme.colors
    CompositionLocalProvider(LocalDetailsStyles provides styles) {
        Column(modifier.fillMaxSize().background(colors.surfaceRaised)) {
            Row(
                Modifier.fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .height(56.dp)
                    .padding(start = 4.dp, end = 16.dp),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            ) {
                LumaIconButton(
                    LumaIcons.Close,
                    stringResource(R.string.details_close),
                    onRequestClose,
                )
                Spacer(Modifier.width(8.dp))
                LumaText(
                    stringResource(R.string.viewer_info),
                    Modifier.weight(1f).semantics { heading() },
                    style = styles.barTitle,
                    color = colors.content,
                    maxLines = 1,
                )
            }
            Box(Modifier.weight(1f)) {
                DetailsSheet(
                    item = item,
                    details = details,
                    headline = headline,
                    copy = copy,
                    state = state,
                    progress = progress,
                    pump = noPump,
                    flingPx = 0f,
                    sheetTopPx = 0f,
                    bottomInsetPx = navBottom,
                    photo = photo,
                    onClose = onRequestClose,
                    actions = actions,
                    onNavigate = onNavigate,
                    onCorrect = { correcting = it },
                    onWatermarkCheck = { check = WatermarkCheck(it, asking = false) },
                    onOpenAiSetup = onOpenAiSetup,
                    pane = true,
                    inLibrary = inLibrary,
                )
            }
        }
        PeopleCorrectionSheet(
            person = correcting,
            item = item,
            actions = actions,
            onNavigate = onNavigate,
            onDismiss = { correcting = null },
            photo = photo,
        )
        WatermarkCheckSheet(check, item.id, actions) { check = it }
    }
}

/**
 * Sheet-local UI state. Hoisted so rows keep their expansion when they scroll out of composition.
 */
@Stable
internal class DetailsSheetState(val listState: LazyListState, initiallyExpanded: Set<String>) {
    val expanded =
        mutableStateMapOf<String, Boolean>().apply { initiallyExpanded.forEach { put(it, true) } }
    var selectedPerson by mutableStateOf<String?>(null)
    var selectedThing by mutableStateOf<String?>(null)
    /** Per-photo override of the share-location switch; null = the photo's stored value. */
    var removeLocation by mutableStateOf<Boolean?>(null)
    var reverted by mutableStateOf<Boolean?>(null)

    fun isExpanded(key: String): Boolean = expanded[key] == true

    fun toggle(key: String) {
        expanded[key] = !isExpanded(key)
    }
}

@Composable
internal fun rememberDetailsSheetState(
    initiallyExpanded: Set<String> = emptySet()
): DetailsSheetState {
    val list = rememberLazyListState()
    return remember(list) { DetailsSheetState(list, initiallyExpanded) }
}

/**
 * The bottom inset the story sheet must clear, in px. Immersive viewing hides the navigation bar,
 * which reports 0 while hidden, but the gesture handle is still there; the mandatory system-gesture
 * inset keeps its height, so take the larger of the two. The value is therefore stable while the
 * bars come and go on a gesture-navigation device (no layout jump), and still correct for
 * three-button navigation when the bar is visible.
 */
@Composable
internal fun rememberDetailsBottomInsetPx(): Int {
    val density = LocalDensity.current
    val navigation = WindowInsets.navigationBars.getBottom(density)
    val gesture = WindowInsets.mandatorySystemGestures.getBottom(density)
    return maxOf(navigation, gesture)
}

/** Fixed layout numbers from §4, in dp. */
internal object PrintSpec {
    const val TOP_DP = 44f
    const val WIDTH_DP = 288f
    const val MAX_HEIGHT_DP = 384f
    const val GAP_DP = 16f
    const val SIDE_MARGIN_DP = 24f
    const val PANORAMA_RATIO = 2.4f
    const val RADIUS_DP = 16f
    const val SHEET_TRAVEL_DP = 520f
    const val BAR_FROM_DP = 330f
    const val BAR_TO_DP = 390f
}

/**
 * The print rect at p = 1 (§4): 288dp wide at the source aspect, height capped at 384 (tall images
 * narrow), panoramas wider than 2.4:1 at full width minus 24dp margins; centred horizontally and
 * vertically within the [bandTop, bandTop + 384] band. Never crops.
 */
internal fun printRect(
    viewportWidth: Float,
    imageWidth: Int,
    imageHeight: Int,
    bandTop: Float,
    dp: Float,
): Rect {
    val aspect =
        if (imageWidth > 0 && imageHeight > 0) imageWidth.toFloat() / imageHeight else 0.75f
    val maxH = PrintSpec.MAX_HEIGHT_DP * dp
    var w =
        if (aspect > PrintSpec.PANORAMA_RATIO) viewportWidth - 2 * PrintSpec.SIDE_MARGIN_DP * dp
        else PrintSpec.WIDTH_DP * dp
    var h = w / aspect
    if (h > maxH) {
        h = maxH
        w = h * aspect
    }
    val left = (viewportWidth - w) / 2f
    val top = bandTop + (maxH - h) / 2f
    return Rect(left, top, left + w, top + h)
}

/** Written in layout (only when the viewport or photo changes), read in the print's layer block. */
private class PrintGeometry {
    var fit = Rect.Zero
    var print = Rect.Zero
    var scaleAtOpen = 1f
    var radiusPx = 0f
    var sheetTopPx = 0f
    var edge = Stroke(1f)
    var faceStroke = Stroke(2f)
    /** Corner shapes in local (pre-scale) pixels, 0.5px steps, built lazily once per geometry. */
    var shapes: Array<Shape?> = emptyArray()

    fun update(fit: Rect, print: Rect, radiusPx: Float, dp: Float) {
        if (fit == this.fit && print == this.print) return
        this.fit = fit
        this.print = print
        this.radiusPx = radiusPx
        scaleAtOpen = if (fit.width > 0f) print.width / fit.width else 1f
        edge = Stroke(1f * dp / scaleAtOpen)
        faceStroke = Stroke(2f * dp / scaleAtOpen)
        val maxLocal = radiusPx / min(1f, scaleAtOpen)
        shapes = arrayOfNulls((maxLocal * 2f).toInt() + 2)
    }

    fun shapeFor(localRadiusPx: Float): Shape {
        val i = (localRadiusPx * 2f).roundToInt().coerceIn(0, shapes.size - 1)
        return shapes[i] ?: RoundedCornerShape(i / 2f).also { shapes[i] = it }
    }

    fun scale(p: Float): Float = 1f + (scaleAtOpen - 1f) * p
}

/** Coalesces drag deltas into [ViewerDetailsProgress.dragBy] without a coroutine per frame. */
private class DragPump(
    private val scope: CoroutineScope,
    private val progress: ViewerDetailsProgress,
) : DragPumpHandle {
    private var pending = 0f
    private var running = false

    override fun drag(dy: Float) {
        pending += dy
        if (running) return
        running = true
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                while (pending != 0f) {
                    val d = pending
                    pending = 0f
                    progress.dragBy(d)
                }
            } finally {
                running = false
            }
        }
    }
}

@Composable
internal fun ViewerDetailsLayer(
    item: MediaItem,
    details: MediaDetails?,
    progress: ViewerDetailsProgress,
    photo: @Composable (Modifier) -> Unit,
    onRequestClose: () -> Unit,
    state: DetailsSheetState,
    modifier: Modifier = Modifier,
    actions: DetailsActions = DetailsActions.None,
    onNavigate: (ViewerDestination) -> Unit = {},
    onOpenAiSetup: () -> Unit = {},
    inLibrary: Boolean = true,
) {
    var correcting by remember(item.id) { mutableStateOf<DetailsPerson?>(null) }
    var check by remember(item.id) { mutableStateOf<WatermarkCheck?>(null) }
    val typography = LumaTheme.typography
    val styles = remember(typography) { DetailsStyles(typography) }
    val copy = remember { DetailsCopy() }
    val density = LocalDensity.current
    val dp = density.density
    val statusTop = WindowInsets.statusBars.getTop(density)
    val navBottom = rememberDetailsBottomInsetPx()
    val bandTop = statusTop + PrintSpec.TOP_DP * dp
    val sheetTopPx = bandTop + (PrintSpec.MAX_HEIGHT_DP + PrintSpec.GAP_DP) * dp
    val listState = state.listState
    val scope = rememberCoroutineScope()
    val pump = remember(progress) { DragPump(scope, progress) }
    val close by rememberUpdatedState(onRequestClose)
    val flingPx = ViewerDetailsProgress.FLING_DP_PER_SEC * dp
    val headline =
        remember(details, item) {
            if (details != null) copy.headline(details) else catalogHeadline(copy, item)
        }

    CompositionLocalProvider(LocalDetailsStyles provides styles) {
        Box(modifier.fillMaxSize()) {
            // Backdrop: hides the viewer's ground behind the lifted print as details opens.
            val canvas = LumaTheme.colors.canvas
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = progress.value }.background(canvas))

            DetailsSheet(
                item = item,
                details = details,
                headline = headline,
                copy = copy,
                state = state,
                progress = progress,
                pump = pump,
                flingPx = flingPx,
                sheetTopPx = sheetTopPx,
                bottomInsetPx = navBottom,
                photo = photo,
                onClose = { close() },
                actions = actions,
                onNavigate = onNavigate,
                onCorrect = { correcting = it },
                onWatermarkCheck = { check = WatermarkCheck(it, asking = false) },
                onOpenAiSetup = onOpenAiSetup,
                inLibrary = inLibrary,
            )

            HeldPrint(
                item = item,
                details = details,
                progress = progress,
                state = state,
                pump = pump,
                flingPx = flingPx,
                bandTop = bandTop,
                sheetTopPx = sheetTopPx,
                description = stringResource(R.string.details_print_open, headline),
                onClose = { close() },
                photo = photo,
            )

            CompactBar(
                headline = headline,
                listState = listState,
                statusTopPx = statusTop,
                onBack = { close() },
            )

            PeopleCorrectionSheet(
                person = correcting,
                item = item,
                actions = actions,
                onNavigate = onNavigate,
                onDismiss = { correcting = null },
                photo = photo,
            )
            WatermarkCheckSheet(check, item.id, actions) { check = it }
        }
    }
}

/** The headline before EXIF/provenance arrive: catalog facts only, never a skeleton (§7). */
private fun catalogHeadline(copy: DetailsCopy, item: MediaItem): String {
    val at =
        java.time.LocalDateTime.ofInstant(
            java.time.Instant.ofEpochMilli(item.sortTimeMillis),
            java.time.ZoneId.systemDefault(),
        )
    val source =
        if (item.dateTakenMillis != null) DateSourceKind.CameraClock else DateSourceKind.Added
    return copy.headline(
        StoryOrigin.Camera,
        DetailsDate(source, at.toLocalDate(), at.toLocalTime()),
        null,
    )
}

/** Total sheet scroll in px while the lift spacer is visible; beyond it, a large value. */
internal fun LazyListState.sheetScrollPx(): Float =
    if (firstVisibleItemIndex == 0) firstVisibleItemScrollOffset.toFloat() else Float.MAX_VALUE / 4f

@Composable
private fun HeldPrint(
    item: MediaItem,
    details: MediaDetails?,
    progress: ViewerDetailsProgress,
    state: DetailsSheetState,
    pump: DragPump,
    flingPx: Float,
    bandTop: Float,
    sheetTopPx: Float,
    description: String,
    onClose: () -> Unit,
    photo: @Composable (Modifier) -> Unit,
) {
    val colors = LumaTheme.colors
    val dark = colors.isDark
    val dp = LocalDensity.current.density
    val listState = state.listState
    val geo = remember { PrintGeometry() }
    val dim = if (details?.storage?.connected == false) 0.25f else 0f // 75% at p = 1 (section 7)
    val shadowColor = colors.shadow.copy(alpha = 0.45f)
    val edgeColor = colors.edgeHighlight
    val ringColor = colors.onMedia
    val faces = (details?.people as? PeopleFacts.Found)?.people
    val flingBehavior: FlingBehavior = ScrollableDefaults.flingBehavior()
    val layerBlock: androidx.compose.ui.graphics.GraphicsLayerScope.() -> Unit =
        remember(geo, dark, dim, shadowColor) {
            {
                val p = progress.value
                val s = geo.scale(p)
                transformOrigin = TransformOrigin(0f, 0f)
                scaleX = s
                scaleY = s
                translationX = (geo.print.left - geo.fit.left) * p
                val scroll = min(listState.sheetScrollPx(), geo.sheetTopPx + geo.fit.height)
                translationY = (geo.print.top - geo.fit.top) * p - scroll
                shape = geo.shapeFor(geo.radiusPx * p / s)
                clip = true
                if (!dark) {
                    shadowElevation = 18f * dp * p
                    ambientShadowColor = shadowColor
                    spotShadowColor = shadowColor
                }
                alpha = 1f - dim * p
            }
        }
    var closing by remember { mutableStateOf(false) }
    val dragState = rememberDraggableState { dy ->
        val atTop =
            listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0
        if (closing || (dy > 0f && atTop)) {
            closing = true
            pump.drag(dy)
        } else listState.dispatchRawDelta(-dy)
    }
    Box(
        Modifier.layout { measurable, constraints ->
                val vw = constraints.maxWidth
                val vh = constraints.maxHeight
                val fit = fitRect(Size(vw.toFloat(), vh.toFloat()), item)
                val print =
                    printRect(vw.toFloat(), item.orientedWidth, item.orientedHeight, bandTop, dp)
                geo.update(fit, print, PrintSpec.RADIUS_DP * dp, dp)
                geo.sheetTopPx = sheetTopPx
                val placeable =
                    measurable.measure(
                        Constraints.fixed(
                            fit.width.roundToInt().coerceAtLeast(1),
                            fit.height.roundToInt().coerceAtLeast(1),
                        )
                    )
                layout(vw, vh) {
                    placeable.placeWithLayer(
                        fit.left.roundToInt(),
                        fit.top.roundToInt(),
                        layerBlock = layerBlock,
                    )
                }
            }
            .testTag("details-print")
            .semantics {
                contentDescription = description
                role = Role.Button
                onClick(label = null) {
                    onClose()
                    true
                }
            }
            .pointerInput(Unit) { detectTapGestures { onClose() } }
            .draggable(
                dragState,
                Orientation.Vertical,
                onDragStarted = { progress.stop() },
                onDragStopped = { v ->
                    if (closing) {
                        closing = false
                        progress.settle(v, flingPx)
                    } else {
                        listState.scroll { with(flingBehavior) { performFling(-v) } }
                    }
                },
            )
            .drawWithContent {
                drawContent()
                val p = if (dark || state.selectedPerson != null) progress.value else 0f
                if (dark && edgeColor.alpha > 0f) {
                    val r = geo.radiusPx / geo.scaleAtOpen
                    drawRoundRect(
                        edgeColor,
                        alpha = p,
                        cornerRadius = CornerRadius(r, r),
                        style = geo.edge,
                    )
                }
                // Face outline for the selected person (§5.6, C's idea), 2dp ivory.
                val sel = state.selectedPerson
                val face = if (sel != null) faces?.firstOrNull { it.id == sel }?.face else null
                if (face != null) {
                    val r = 12f * dp / geo.scaleAtOpen
                    drawRoundRect(
                        ringColor,
                        topLeft = Offset(face.left * size.width, face.top * size.height),
                        size =
                            Size(
                                (face.right - face.left) * size.width,
                                (face.bottom - face.top) * size.height,
                            ),
                        cornerRadius = CornerRadius(r, r),
                        style = geo.faceStroke,
                        alpha = p,
                    )
                }
            }
    ) {
        photo(Modifier.fillMaxSize())
    }
}

/**
 * Compact top bar fading in over sheet scroll 330–390dp (§4). Alpha only, read in graphicsLayer.
 */
@Composable
private fun CompactBar(
    headline: String,
    listState: LazyListState,
    statusTopPx: Int,
    onBack: () -> Unit,
) {
    val dp = LocalDensity.current.density
    val from = PrintSpec.BAR_FROM_DP * dp
    val to = PrintSpec.BAR_TO_DP * dp
    val shown by remember(listState) { derivedStateOf { listState.sheetScrollPx() > from } }
    if (!shown) return
    val colors = LumaTheme.colors
    val divider = colors.divider
    val statusTop = with(LocalDensity.current) { statusTopPx.toDp() }
    Column(
        Modifier.fillMaxWidth()
            .graphicsLayer {
                alpha = ((listState.sheetScrollPx() - from) / (to - from)).coerceIn(0f, 1f)
            }
            .background(colors.surfaceRaised)
            .drawWithContent {
                drawContent()
                drawLine(
                    divider,
                    Offset(0f, size.height - 0.5f),
                    Offset(size.width, size.height - 0.5f),
                    1f * dp,
                )
            }
    ) {
        Spacer(Modifier.height(statusTop))
        Row(
            Modifier.fillMaxWidth().height(56.dp).padding(start = 4.dp, end = 24.dp),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
        ) {
            LumaIconButton(LumaIcons.ArrowBack, stringResource(R.string.details_back), onBack)
            Spacer(Modifier.width(8.dp))
            LumaText(
                headline,
                Modifier.weight(1f).semantics { heading() },
                style = LocalDetailsStyles.current.barTitle,
                color = colors.content,
                maxLines = 1,
            )
        }
    }
}
