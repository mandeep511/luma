package app.luma.designsystem.component

import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.foundation.OverscrollEffect
import androidx.compose.foundation.OverscrollFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.luma.designsystem.foundation.LumaBackSurface
import app.luma.designsystem.foundation.LumaIcon
import app.luma.designsystem.foundation.LumaIndication
import app.luma.designsystem.foundation.LumaPredictiveBackMapping
import app.luma.designsystem.foundation.LumaSheetPhysics
import app.luma.designsystem.foundation.LumaSurface
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaDurations
import app.luma.designsystem.theme.LumaElevationLevel
import app.luma.designsystem.theme.LumaLens
import app.luma.designsystem.theme.LumaSprings
import app.luma.designsystem.theme.LumaTheme
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * Bottom sheet (boards 04/07, mocks 03/08), drawn in the host layout: no extra window, no blur.
 * Enters and exits on [app.luma.designsystem.theme.LumaSprings.carry] (motion.md 8d), the same
 * physics as a drag release. The drag follows the finger 1:1 (past fully open it meets the viscous
 * edge), and a release dismisses when the projected visible height (`h + 0.18v`) falls under half
 * the sheet, or on a downward fling; otherwise it settles back carrying the finger velocity.
 * Interruptible: reversing mid-animation retargets from the current position. Reduced motion: fade
 * only.
 *
 * Back: the sheet owns it while visible. On Android 14+ it follows the predictive back gesture (it
 * shrinks slightly toward the bottom edge and the scrim lifts; reduced motion fades instead),
 * dismisses when the release passes the system threshold and springs back on cancel. Older versions
 * get a plain back = [onDismissRequest].
 *
 * The handle and title stay fixed; only the body scrolls when it exceeds the space between them and
 * the navigation-bar inset. A drag that starts on the body is spent on the body until it reaches a
 * bound, then on the sheet, so an inner list never fights the dismiss gesture. Nested overscroll is
 * off: the sheet's own drag is the only overscroll physics here.
 *
 * The body carries the quiet vertical scroll indicator automatically
 * ([Modifier.lumaScrollIndicator]). A short sheet shows nothing; a tall one shows the thumb only
 * while it moves. A caller that owns an inner scroller sets [scrollableBody] false and applies the
 * indicator to that scroller instead, so one viewport never draws two.
 *
 * The sheet owns the IME inset: the whole surface (and a focused field inside it) rides above the
 * keyboard, and opening the sheet clears focus from the field behind it. The IME and navigation
 * insets are unioned, so the keyboard never adds the system bar a second time.
 *
 * Place it last inside a full-screen Box.
 *
 * @param scrollableBody false only for a sheet that already owns a single inner scroll (and
 *   optionally a pinned footer); the body then keeps a bounded height instead of nesting two
 *   scrollers. Prefer the default and let the sheet scroll.
 */
@Composable
fun LumaBottomSheet(
    visible: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    title: String? = null,
    scrollableBody: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val motion = LumaTheme.motion
    val colors = LumaTheme.colors
    val progress = remember { Animatable(0f) }
    var drag by remember { mutableFloatStateOf(0f) }
    // Written in measure, read only in the drag callback: a plain holder, not snapshot state.
    val sheetHeight = remember { FloatArray(1) }
    var mounted by remember { mutableStateOf(visible) }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val back = rememberLumaPredictiveBack(enabled = visible && mounted, onBack = onDismissRequest)
    // Downward fling that dismisses: 530dp/s (about 1400px/s at 2.625x), density independent.
    val density = LocalDensity.current
    val dismissVelocity = with(density) { 530.dp.toPx() }
    val viscousLimit = with(density) { LumaLens.VISCOUS_SHEET_DP.dp.toPx() }
    val backTokens = motion.predictiveBack
    val bodyScroll = rememberScrollState()
    // Release is shared by the handle/title drag and by a drag that starts on the scrolling body,
    // so both routes decide with the same projected-height rule and the same settle spring.
    val settleDrag by
        rememberUpdatedState<(Float) -> Unit> { velocity ->
            val full = sheetHeight[0]
            val shownHeight = full - max(0f, drag)
            val target =
                LumaSheetPhysics.releaseTarget(
                    visibleHeight = shownHeight,
                    velocityPerSecond = -velocity,
                    halfStop = full,
                    stops = floatArrayOf(full),
                )
            if (target == 0f || velocity > dismissVelocity) {
                onDismissRequest()
            } else {
                scope.launch {
                    animate(drag, 0f, velocity, motion.sheetSettle) { v, _ -> drag = v }
                }
            }
        }
    // The body scroll owns a drag until it reaches a bound; what it cannot consume moves the sheet.
    // Pre-scroll spends an upward drag on returning the sheet first, so reversing never scrolls the
    // content while the sheet is still displaced.
    val sheetNestedScroll = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput) return Offset.Zero
                if (drag <= 0f || available.y >= 0f) return Offset.Zero
                val target = (drag + available.y).coerceAtLeast(0f)
                val consumed = target - drag
                drag = target
                return Offset(0f, consumed)
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (source != NestedScrollSource.UserInput || available.y == 0f) {
                    return Offset.Zero
                }
                // Nested-scroll y is positive when the finger moves down, the same sign the
                // draggable route uses for `drag`.
                drag += available.y
                return Offset(0f, available.y)
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (drag == 0f) return Velocity.Zero
                settleDrag(available.y)
                return available
            }
        }
    }

    LaunchedEffect(visible) {
        if (visible) {
            // A sheet is a task of its own: a field behind it must not keep the keyboard up
            // (which used to open the sheet already buried behind it).
            focus.clearFocus(force = true)
            keyboard?.hide()
            mounted = true
            drag = 0f
            back.reset()
            progress.animateTo(1f, motion.sheetEnter)
        } else {
            // Leaving the sheet also gives the keyboard back; otherwise it lingered over the
            // exit animation after the sheet's own field lost the screen.
            if (mounted) {
                focus.clearFocus(force = true)
                keyboard?.hide()
            }
            progress.animateTo(0f, motion.sheetExit)
            mounted = false
        }
    }
    if (!mounted) return

    Box(Modifier.fillMaxSize()) {
        // Scrim
        Box(
            Modifier.fillMaxSize()
                .graphicsLayer {
                    alpha = progress.value * LumaPredictiveBackMapping.scrim(back.value, backTokens)
                }
                .background(colors.scrim)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismissRequest,
                )
                .semantics {
                    contentDescription = "Close sheet"
                    onClick {
                        onDismissRequest()
                        true
                    }
                }
        )
        Column(
            modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .widthIn(max = 640.dp)
                .layout { measurable, constraints ->
                    val placeable = measurable.measure(constraints)
                    sheetHeight[0] = placeable.height.toFloat()
                    layout(placeable.width, placeable.height) {
                        val travel =
                            if (motion.reduced) 0f else (1f - progress.value) * placeable.height
                        // Dragging up past fully open meets the viscous edge (motion.md 8d).
                        val shown = if (drag < 0f) LumaLens.viscous(drag, viscousLimit) else drag
                        placeable.placeRelativeWithLayer(0, (travel + shown).roundToInt()) {
                            val backAlpha =
                                applyPredictiveBack(back.value, motion, LumaBackSurface.Sheet)
                            alpha = (if (motion.reduced) progress.value else 1f) * backAlpha
                        }
                    }
                }
                .nestedScroll(sheetNestedScroll)
                .draggable(
                    orientation = Orientation.Vertical,
                    state = rememberDraggableState { delta -> drag += delta },
                    // Decide on the projected position (x + 0.18v), so a gentle long drag and a
                    // short flick both work. Velocity is positive downward here.
                    onDragStopped = { velocity -> settleDrag(velocity) },
                )
                .semantics {
                    isTraversalGroup = true
                    if (title != null) paneTitle = title
                }
        ) {
            LumaSurface(
                shape = LumaTheme.shapes.sheet,
                color = colors.surfaceOverlay,
                elevation = LumaElevationLevel.Modal,
            ) {
                CompositionLocalProvider(LocalOverscrollFactory provides NoOverscrollFactory) {
                    Column(
                        Modifier.fillMaxWidth()
                            // Union, not sum: when the keyboard is visible it already covers the
                            // navigation bar. The sheet's body (and a focused field) rides above
                            // the IME instead of sitting behind it.
                            .windowInsetsPadding(
                                WindowInsets.navigationBars.union(WindowInsets.ime)
                            )
                            .padding(bottom = 16.dp)
                    ) {
                        Box(
                            Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 6.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Spacer(
                                Modifier.size(width = 36.dp, height = 4.dp)
                                    .background(colors.divider, LumaTheme.shapes.pill)
                            )
                        }
                        if (title != null) {
                            LumaText(
                                title,
                                style = LumaTheme.typography.headline,
                                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                            )
                        }
                        // Only the body scrolls; the handle and title above stay put. The scroll
                        // viewport ends above the navigation-bar inset applied by this Column, so
                        // the last row can always clear the system bar. Overscroll is off for the
                        // body and every inner scroller: a sheet that fits must not stretch, and a
                        // sheet that does not fit must not fight dismiss with a second bounce.
                        val bodyModifier =
                            Modifier.fillMaxWidth()
                                .then(
                                    if (scrollableBody)
                                        Modifier.verticalScroll(
                                                bodyScroll,
                                                overscrollEffect = null,
                                            )
                                            // The sheet owns this scroll, so the thumb comes with
                                            // it. A caller that passes its own inner scroller sets
                                            // scrollableBody = false and opts that scroller in, so
                                            // one viewport never draws two thumbs.
                                            .lumaScrollIndicator(bodyScroll)
                                    else Modifier
                                )
                                .padding(horizontal = 4.dp)
                        Column(bodyModifier, content = content)
                    }
                }
            }
        }
    }
}

/**
 * The sheet owns vertical overscroll. A nested list at its bound hands the drag back to the sheet
 * instead of stretching, and a sheet that fits has nothing to bounce. Declared once, inherited by
 * every scrollable inside the sheet.
 */
private object NoOverscrollFactory : OverscrollFactory {
    override fun createOverscrollEffect(): OverscrollEffect = NoOverscrollEffect

    override fun equals(other: Any?): Boolean = other === this

    override fun hashCode(): Int = 0
}

private object NoOverscrollEffect : OverscrollEffect {
    override fun applyToScroll(
        delta: Offset,
        source: NestedScrollSource,
        performScroll: (Offset) -> Offset,
    ): Offset = performScroll(delta)

    override suspend fun applyToFling(
        velocity: Velocity,
        performFling: suspend (Velocity) -> Velocity,
    ) {
        // No overscroll physics: let the scrollable's own fling run untouched.
        performFling(velocity)
    }

    override val isInProgress: Boolean = false
}

/**
 * Confirmation dialog (board 07 B). Destructive confirms are explicit and separate (spec):
 * error-tinted icon well, serif headline, plain explanation, an optional detail slot (the
 * Keep/Trash source rows), then Cancel (outline) and the confirm action.
 *
 * Predictive back on Android 14+: the card shrinks a little toward its centre (reduced motion:
 * fades) and a committed gesture calls [onDismissRequest].
 */
@Composable
fun LumaDialog(
    title: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    body: String? = null,
    icon: ImageVector? = null,
    destructive: Boolean = false,
    dismissLabel: String = "Cancel",
    confirmLoading: Boolean = false,
    details: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val colors = LumaTheme.colors
    val motion = LumaTheme.motion
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        // Inside the dialog window, so it registers on the dialog's own back dispatcher.
        val back = rememberLumaPredictiveBack(enabled = true, onBack = onDismissRequest)
        LumaSurface(
            modifier =
                modifier
                    .padding(24.dp)
                    .graphicsLayer {
                        alpha = applyPredictiveBack(back.value, motion, LumaBackSurface.Dialog)
                    }
                    .widthIn(max = 420.dp)
                    .semantics { paneTitle = title },
            shape = LumaTheme.shapes.dialog,
            color = colors.surfaceOverlay,
            elevation = LumaElevationLevel.Modal,
        ) {
            Column(
                Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (icon != null) {
                    LumaIconWell(
                        icon,
                        size = 64.dp,
                        container = if (destructive) colors.errorContainer else colors.surfaceTint,
                        tint = if (destructive) colors.error else colors.accent,
                    )
                }
                LumaText(title, style = LumaTheme.typography.headline, textAlign = TextAlign.Center)
                if (body != null)
                    LumaText(body, style = LumaTheme.typography.body, textAlign = TextAlign.Center)
                if (details != null)
                    Column(
                        Modifier.fillMaxWidth().padding(top = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        content = details,
                    )
                Row(
                    Modifier.fillMaxWidth().padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    LumaButton(
                        dismissLabel,
                        onClick = onDismissRequest,
                        style = LumaButtonStyle.Secondary,
                        modifier = Modifier.weight(1f),
                    )
                    LumaButton(
                        confirmLabel,
                        onClick = onConfirm,
                        style =
                            if (destructive) LumaButtonStyle.Destructive
                            else LumaButtonStyle.Primary,
                        loading = confirmLoading,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

/** A detail row inside a dialog (board 07 B "Keep · Camera · Internal"). */
@Composable
fun LumaDialogDetailRow(
    text: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    destructive: Boolean = false,
) {
    val colors = LumaTheme.colors
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .background(colors.canvas, LumaTheme.shapes.control)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LumaIcon(icon, null, tint = if (destructive) colors.error else colors.content, size = 20.dp)
        Spacer(Modifier.width(12.dp))
        LumaText(text, style = LumaTheme.typography.body)
    }
}

// Snackbar / toast

enum class LumaSnackbarResult {
    Dismissed,
    ActionPerformed,
}

enum class LumaSnackbarTone {
    Neutral,
    Error,
}

@Stable
class LumaSnackbarData
internal constructor(
    val id: Long,
    val message: String,
    val actionLabel: String?,
    val tone: LumaSnackbarTone,
    val leading: (@Composable () -> Unit)?,
    val durationMillis: Int,
    private val continuation: CancellableContinuation<LumaSnackbarResult>,
) {
    fun performAction() {
        if (continuation.isActive) continuation.resume(LumaSnackbarResult.ActionPerformed)
    }

    fun dismiss() {
        if (continuation.isActive) continuation.resume(LumaSnackbarResult.Dismissed)
    }
}

/**
 * Feedback deck. A message stays from the moment it is posted until it is dismissed (by its close
 * button, a horizontal swipe, or its window), and every caller gets its own result. The deck keeps
 * the three newest messages: the newest is readable, older ones recede behind it, and a fourth
 * retires the oldest (the Sonner rule) so a burst never grows an unreadable wall.
 *
 * Messages can overlap in time; a second post does not wait for a first to leave. Only the front
 * card owns the clock, and the host pauses every clock while the deck is fanned for reading.
 */
@Stable
class LumaSnackbarHostState {
    private var nextId = 0L
    private val entries = mutableStateListOf<LumaSnackbarData>()

    /** Oldest first; the host draws the newest at the bottom. Read in composition. */
    val current: List<LumaSnackbarData>
        get() = entries

    suspend fun show(
        message: String,
        actionLabel: String? = null,
        tone: LumaSnackbarTone = LumaSnackbarTone.Neutral,
        leading: (@Composable () -> Unit)? = null,
        durationMillis: Int? = null,
    ): LumaSnackbarResult {
        var shown: LumaSnackbarData? = null
        return try {
            suspendCancellableCoroutine { cont ->
                val data =
                    LumaSnackbarData(
                        id = nextId++,
                        message = message,
                        actionLabel = actionLabel,
                        tone = tone,
                        leading = leading,
                        durationMillis =
                            durationMillis
                                ?: if (actionLabel != null) LumaDurations.SNACKBAR_UNDO_VISIBLE
                                else LumaDurations.SNACKBAR_VISIBLE,
                        continuation = cont,
                    )
                shown = data
                // Retire the oldest before adding, so the stack never exceeds the readable three.
                while (entries.size >= MAX_STACKED) {
                    entries.removeAt(0).dismiss()
                }
                entries.add(data)
                cont.invokeOnCancellation { entries.remove(data) }
            }
        } finally {
            shown?.let(entries::remove)
        }
    }

    private companion object {
        const val MAX_STACKED = 3
    }
}

/**
 * Hosts [LumaSnackbar]s as a physical deck. Only the newest card is fully readable; up to two older
 * cards recede behind it as narrow, scaled slivers — one card's footprint, not a growing column.
 * The newest card owns the clock. A small "N more" handle fans the deck when the user asks; while
 * fanned, every card is interactive and every timer is paused. The fanned state collapses itself
 * after [STACK_EXPANDED_LINGER_MS].
 *
 * Each card keeps its own Undo, close button, horizontal swipe and accessibility-long timeout. A
 * fourth message retires the oldest, so the deck can never grow past three.
 */
@Composable
fun LumaSnackbarHost(state: LumaSnackbarHostState, modifier: Modifier = Modifier) {
    val entries = state.current
    val density = LocalDensity.current
    val motion = LumaTheme.motion
    val heights = remember { mutableStateMapOf<Long, Int>() }
    var expanded by remember { mutableStateOf(false) }
    val count = entries.size
    val hasMore = count > 1

    // Reading the deck pauses every clock; it folds back on its own instead of covering the screen.
    LaunchedEffect(expanded, count) {
        if (expanded) {
            delay(STACK_EXPANDED_LINGER_MS)
            expanded = false
        }
    }
    LaunchedEffect(count) { if (count <= 1) expanded = false }
    LaunchedEffect(entries.map { it.id }) {
        val live = entries.mapTo(HashSet()) { it.id }
        heights.keys.retainAll(live)
    }

    val peekPx = with(density) { STACK_PEEK.toPx() }
    val gapPx = with(density) { STACK_GAP.toPx() }
    val fallbackPx = with(density) { STACK_CARD_FALLBACK.toPx() }
    val handleReservePx = with(density) { if (hasMore) STACK_HANDLE_RESERVE.toPx() else 0f }

    fun heightOf(id: Long): Float = heights[id]?.toFloat() ?: fallbackPx

    val expandedOffsets = FloatArray(count)
    var running = 0f
    var collapsedHeightPx = 0f
    var expandedHeightPx = 0f
    for (depth in 0 until count) {
        val data = entries[count - 1 - depth]
        val height = heightOf(data.id)
        expandedOffsets[depth] = running
        running += height + gapPx
        expandedHeightPx = max(expandedHeightPx, expandedOffsets[depth] + height)
        collapsedHeightPx = max(collapsedHeightPx, depth * peekPx + height)
    }
    val stackHeightPx = if (expanded) expandedHeightPx else collapsedHeightPx
    val totalHeightPx = handleReservePx + stackHeightPx
    // The footprint lands with the state change, not 220ms later. The cards animate their
    // transforms inside it; a height tween from zero used to lay the first card off-screen and made
    // its controls unhittable for a frame.
    val totalHeight = with(density) { totalHeightPx.toDp() }
    // Only the slivers above the front card are a second way to open the deck. This never covers
    // the front card's message or controls, so a tap on Undo/close is never stolen.
    val peekHitHeight =
        with(density) {
            if (!expanded && count > 1) {
                (totalHeightPx - (entries.lastOrNull()?.let { heightOf(it.id) } ?: 0f))
                    .coerceAtLeast(0f)
                    .toDp()
            } else 0.dp
        }

    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
        if (count > 0) {
            Box(
                Modifier.fillMaxWidth()
                    .height(totalHeight)
                    // Keep a sideways miss on the deck's edge from paging the root behind it.
                    .pointerInput(count) {
                        detectHorizontalDragGestures { change, _ -> change.consume() }
                    },
                contentAlignment = Alignment.BottomCenter,
            ) {
                // Behind the cards: a tap in the deck's transparent margins must not open a photo
                // in the grid underneath. It consumes and does nothing; the card and peek hit
                // targets still win above it.
                Box(
                    Modifier.matchParentSize().pointerInput(count) {
                        detectTapGestures { }
                    }
                )
                entries.forEachIndexed { index, data ->
                    val depth = count - 1 - index
                    val targetOffsetPx = if (expanded) expandedOffsets[depth] else depth * peekPx
                    val targetScale =
                        if (expanded || depth == 0) 1f else 1f - STACK_BACK_SCALE * depth
                    val targetAlpha =
                        if (expanded || depth == 0) 1f else 1f - STACK_BACK_ALPHA * depth
                    val interactive = expanded || depth == 0
                    key(data.id) {
                        LumaSnackbarEntry(
                            data = data,
                            autoDismiss = depth == 0 && !expanded,
                            interactive = interactive,
                            targetOffsetPx = targetOffsetPx,
                            targetScale = targetScale,
                            targetAlpha = targetAlpha,
                            onMeasured = { measured ->
                                if (heights[data.id] != measured) heights[data.id] = measured
                            },
                        )
                    }
                }
                if (!expanded && count > 1) {
                    Box(
                        Modifier.align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .height(peekHitHeight)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                role = Role.Button,
                                onClickLabel = "Show ${count - 1} older messages",
                                onClick = { expanded = true },
                            )
                            .semantics { hideFromAccessibility() }
                    )
                }
                AnimatedVisibility(
                    visible = hasMore,
                    modifier = Modifier.align(Alignment.TopCenter),
                    enter = fadeIn(tween(160)),
                    exit = fadeOut(tween(120)),
                ) {
                    StackHandle(
                        expanded = expanded,
                        hiddenCount = count - 1,
                        onToggle = { expanded = !expanded },
                    )
                }
            }
        }
    }
}

@Composable
private fun StackHandle(expanded: Boolean, hiddenCount: Int, onToggle: () -> Unit) {
    val colors = LumaTheme.colors
    val shapes = LumaTheme.shapes
    val source = remember { MutableInteractionSource() }
    val label = if (expanded) "Hide" else if (hiddenCount == 1) "1 more" else "$hiddenCount more"
    Box(
        Modifier.height(STACK_HANDLE_HEIGHT)
            .clickable(
                interactionSource = source,
                indication = null,
                role = Role.Button,
                onClickLabel =
                    if (expanded) "Hide older messages"
                    else "Show $hiddenCount older ${if (hiddenCount == 1) "message" else "messages"}",
                onClick = onToggle,
            )
            .semantics(mergeDescendants = true) {
                role = Role.Button
                stateDescription = if (expanded) "Expanded" else "Collapsed"
            },
        contentAlignment = Alignment.TopCenter,
    ) {
        Row(
            Modifier.height(STACK_HANDLE_VISUAL)
                .indication(source, LumaIndication.Pill)
                .background(colors.surfaceOverlay, shapes.pill)
                .border(1.dp, colors.divider, shapes.pill)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            LumaText(
                label,
                style = LumaTheme.typography.caption,
                color = colors.contentSecondary,
                maxLines = 1,
            )
            LumaIcon(
                if (expanded) LumaIcons.ChevronDown else LumaIcons.ChevronUp,
                null,
                tint = colors.contentSecondary,
                size = 12.dp,
            )
        }
    }
}

@Composable
private fun LumaSnackbarEntry(
    data: LumaSnackbarData,
    autoDismiss: Boolean,
    interactive: Boolean,
    targetOffsetPx: Float,
    targetScale: Float,
    targetAlpha: Float,
    onMeasured: (Int) -> Unit,
) {
    val context = LocalContext.current
    val motion = LumaTheme.motion
    val scope = rememberCoroutineScope()
    val appear = remember(data.id) { Animatable(0f) }
    var widthPx by remember(data.id) { mutableIntStateOf(0) }
    var dragX by remember(data.id) { mutableFloatStateOf(0f) }
    // A finger on the card owns the clock: no timeout may fire mid-swipe.
    var dragging by remember(data.id) { mutableStateOf(false) }
    val offsetPx by
        animateFloatAsState(
            targetOffsetPx,
            motion.spatial(LumaSprings.focus),
            label = "snackbarCardOffset",
        )
    val scale by
        animateFloatAsState(
            targetScale,
            motion.spatial(LumaSprings.focus),
            label = "snackbarCardScale",
        )
    val stackAlpha by
        animateFloatAsState(
            targetAlpha,
            motion.opacity(LumaSprings.focus),
            label = "snackbarCardAlpha",
        )

    LaunchedEffect(data.id) { appear.animateTo(1f, motion.snackbarEnter) }
    LaunchedEffect(data.id, autoDismiss, dragging) {
        if (!autoDismiss || dragging) return@LaunchedEffect
        val am = context.getSystemService(AccessibilityManager::class.java)
        val timeout =
            am?.getRecommendedTimeoutMillis(
                    data.durationMillis,
                    AccessibilityManager.FLAG_CONTENT_TEXT or
                        AccessibilityManager.FLAG_CONTENT_CONTROLS,
                )
                ?.toLong() ?: data.durationMillis.toLong()
        delay(timeout)
        // The window elapsed: finish the exit even if the deck is fanned in the same frame.
        // Otherwise a cancellation between the fade and the removal leaves an invisible card.
        withContext(NonCancellable) {
            appear.animateTo(0f, motion.snackbarExit)
            data.dismiss()
        }
    }

    val close: () -> Unit = {
        scope.launch {
            appear.animateTo(0f, motion.snackbarExit)
            data.dismiss()
        }
    }
    // An action is a decision, not an exit animation: commit it on the tap. The host removes the
    // card immediately; the caller may pop a screen from the result.
    val performAction: () -> Unit = { data.performAction() }

    Box(
        Modifier.testTag(SNACKBAR_CARD_TAG)
            .onSizeChanged {
                widthPx = it.width
                onMeasured(it.height)
            }
            .graphicsLayer {
                alpha = appear.value * stackAlpha
                if (!motion.reduced) {
                    translationY = (1f - appear.value) * 16.dp.toPx()
                }
                translationY -= offsetPx
                translationX = dragX
                scaleX = scale
                scaleY = scale
                transformOrigin = TransformOrigin(0.5f, 1f)
            }
            .semantics { if (!interactive) hideFromAccessibility() }
            .then(
                if (interactive) {
                    Modifier.pointerInput(data.id) {
                        detectHorizontalDragGestures(
                            onDragStart = { dragging = true },
                            onHorizontalDrag = { change, delta ->
                                change.consume()
                                dragX += delta
                            },
                            onDragCancel = {
                                scope.launch {
                                    animate(dragX, 0f, 0f, motion.snackbarEnter) { value, _ ->
                                        dragX = value
                                    }
                                }
                                dragging = false
                            },
                            onDragEnd = {
                                val threshold = widthPx * SWIPE_DISMISS_SHARE
                                if (widthPx > 0 && abs(dragX) > threshold) {
                                    val target =
                                        if (dragX > 0f) widthPx.toFloat()
                                        else -widthPx.toFloat()
                                    scope.launch {
                                        animate(dragX, target, 0f, motion.snackbarExit) { value, _ ->
                                            dragX = value
                                        }
                                        data.dismiss()
                                    }
                                } else {
                                    scope.launch {
                                        animate(dragX, 0f, 0f, motion.snackbarEnter) { value, _ ->
                                            dragX = value
                                        }
                                    }
                                    dragging = false
                                }
                            },
                        )
                    }
                } else Modifier
            )
    ) {
        LumaSnackbar(
            message = data.message,
            actionLabel = if (interactive) data.actionLabel else null,
            onAction = performAction,
            onDismiss = if (interactive) close else null,
            tone = data.tone,
            leading = data.leading,
        )
    }
}

/**
 * Snackbar (mock 18, conflict #4): light raised card, optional leading visual (thumbnail stack),
 * message, a hairline divider, then the accent Undo. Error tone adds an alert glyph. A close
 * affordance always exists (the visible route; the card also swipes away horizontally), so a
 * message is never a wait you cannot end.
 */
@Composable
fun LumaSnackbar(
    message: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: () -> Unit = {},
    tone: LumaSnackbarTone = LumaSnackbarTone.Neutral,
    leading: (@Composable () -> Unit)? = null,
    onDismiss: (() -> Unit)? = null,
) {
    val colors = LumaTheme.colors
    LumaSurface(
        modifier =
            modifier
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .fillMaxWidth()
                .widthIn(max = 560.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
        shape = LumaTheme.shapes.card,
        color = colors.surfaceOverlay,
        elevation = LumaElevationLevel.Modal,
    ) {
        Row(
            Modifier.heightIn(min = 64.dp)
                .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (tone == LumaSnackbarTone.Error) {
                LumaIcon(LumaIcons.Alert, null, tint = colors.error, size = 22.dp)
                Spacer(Modifier.width(12.dp))
            } else if (leading != null) {
                leading()
                Spacer(Modifier.width(14.dp))
            } else {
                Spacer(Modifier.width(4.dp))
            }
            // Mock 18: the message is body size (14sp) so the bronze action leads.
            LumaText(
                message,
                style = LumaTheme.typography.body,
                modifier = Modifier.weight(1f),
                maxLines = 2,
            )
            if (actionLabel != null) {
                Spacer(Modifier.width(8.dp))
                Spacer(Modifier.width(1.dp).height(28.dp).background(colors.divider))
                LumaButton(onClick = onAction, style = LumaButtonStyle.Text) {
                    LumaText(actionLabel, color = colors.accent)
                }
            }
            if (onDismiss != null) {
                Spacer(Modifier.width(2.dp))
                LumaIconButton(
                    LumaIcons.Close,
                    contentDescription = "Dismiss",
                    onClick = onDismiss,
                    visualSize = 32.dp,
                    iconSize = 18.dp,
                    tint = colors.contentSecondary,
                )
            }
        }
    }
}

/** How far a card must travel before the release dismisses it. */
private const val SWIPE_DISMISS_SHARE = 0.32f

/** Each older card peeks this far above the one in front of it. */
private val STACK_PEEK = 12.dp

/** Air between cards while the deck is fanned. The card keeps its own 12dp breathing room. */
private val STACK_GAP = 2.dp

/** Space above the deck reserved for the count handle. */
private val STACK_HANDLE_RESERVE = 24.dp

/** Touch target of the count handle; the visible pill inside it is [STACK_HANDLE_VISUAL]. */
private val STACK_HANDLE_HEIGHT = 48.dp
private val STACK_HANDLE_VISUAL = 24.dp

/** Estimated card height before the first measurement (LumaSnackbar's default one-line height). */
private val STACK_CARD_FALLBACK = 88.dp

/** Depth cue per place in the deck: a little smaller, a little quieter. */
private const val STACK_BACK_SCALE = 0.05f
private const val STACK_BACK_ALPHA = 0.08f

/** A fanned deck folds itself back rather than covering the library indefinitely. */
private const val STACK_EXPANDED_LINGER_MS = 6000L

/** Test handle for one feedback card. */
internal const val SNACKBAR_CARD_TAG = "luma-snackbar-card"
