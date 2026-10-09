package app.luma.designsystem.component

import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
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
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.luma.designsystem.foundation.LumaBackSurface
import app.luma.designsystem.foundation.LumaIcon
import app.luma.designsystem.foundation.LumaPredictiveBackMapping
import app.luma.designsystem.foundation.LumaSheetPhysics
import app.luma.designsystem.foundation.LumaSurface
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaDurations
import app.luma.designsystem.theme.LumaElevationLevel
import app.luma.designsystem.theme.LumaLens
import app.luma.designsystem.theme.LumaTheme
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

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
 * Place it last inside a full-screen Box.
 */
@Composable
fun LumaBottomSheet(
    visible: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    title: String? = null,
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
    val back = rememberLumaPredictiveBack(enabled = visible && mounted, onBack = onDismissRequest)
    // Downward fling that dismisses: 530dp/s (about 1400px/s at 2.625x), density independent.
    val density = LocalDensity.current
    val dismissVelocity = with(density) { 530.dp.toPx() }
    val viscousLimit = with(density) { LumaLens.VISCOUS_SHEET_DP.dp.toPx() }
    val backTokens = motion.predictiveBack

    LaunchedEffect(visible) {
        if (visible) {
            mounted = true
            drag = 0f
            back.reset()
            progress.animateTo(1f, motion.sheetEnter)
        } else {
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
                    alpha =
                        progress.value * LumaPredictiveBackMapping.scrim(back.value, backTokens)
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
                .draggable(
                    orientation = Orientation.Vertical,
                    state = rememberDraggableState { delta -> drag += delta },
                    onDragStopped = { velocity ->
                        // Decide on the projected position (x + 0.18v), so a gentle long drag
                        // and a short flick both work. Velocity is positive downward here.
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
                    },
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
                Column(
                    Modifier.fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.navigationBars)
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
                    Column(Modifier.padding(horizontal = 4.dp), content = content)
                }
            }
        }
    }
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

// Snackbar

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
    val message: String,
    val actionLabel: String?,
    val tone: LumaSnackbarTone,
    val leading: (@Composable () -> Unit)?,
    private val continuation: CancellableContinuation<LumaSnackbarResult>,
) {
    fun performAction() {
        if (continuation.isActive) continuation.resume(LumaSnackbarResult.ActionPerformed)
    }

    fun dismiss() {
        if (continuation.isActive) continuation.resume(LumaSnackbarResult.Dismissed)
    }
}

/** Queue for Undo feedback. One message at a time; new ones wait their turn. */
@Stable
class LumaSnackbarHostState {
    private val mutex = Mutex()
    var current: LumaSnackbarData? by mutableStateOf(null)
        private set

    suspend fun show(
        message: String,
        actionLabel: String? = null,
        tone: LumaSnackbarTone = LumaSnackbarTone.Neutral,
        leading: (@Composable () -> Unit)? = null,
    ): LumaSnackbarResult = mutex.withLock {
        try {
            suspendCancellableCoroutine { cont ->
                current = LumaSnackbarData(message, actionLabel, tone, leading, cont)
            }
        } finally {
            current = null
        }
    }
}

/**
 * Hosts [LumaSnackbar]s. The undo window is 6s, stretched to the user's accessibility timeout
 * preference (AccessibilityManager.getRecommendedTimeoutMillis). Enter and exit are fade plus a
 * short rise; reduced motion is fade only.
 */
@Composable
fun LumaSnackbarHost(state: LumaSnackbarHostState, modifier: Modifier = Modifier) {
    val data = state.current
    val context = LocalContext.current
    val motion = LumaTheme.motion
    val appear = remember { Animatable(0f) }
    LaunchedEffect(data) {
        if (data == null) return@LaunchedEffect
        appear.snapTo(0f)
        appear.animateTo(1f, motion.snackbarEnter)
        val am = context.getSystemService(AccessibilityManager::class.java)
        val timeout =
            am?.getRecommendedTimeoutMillis(
                    LumaDurations.SNACKBAR_UNDO_VISIBLE,
                    AccessibilityManager.FLAG_CONTENT_TEXT or
                        AccessibilityManager.FLAG_CONTENT_CONTROLS,
                )
                ?.toLong() ?: LumaDurations.SNACKBAR_UNDO_VISIBLE.toLong()
        delay(timeout)
        appear.animateTo(0f, motion.snackbarExit)
        data.dismiss()
    }
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
        if (data != null) {
            LumaSnackbar(
                message = data.message,
                actionLabel = data.actionLabel,
                onAction = { data.performAction() },
                tone = data.tone,
                leading = data.leading,
                modifier =
                    Modifier.graphicsLayer {
                        alpha = appear.value
                        if (!motion.reduced) translationY = (1f - appear.value) * 16.dp.toPx()
                    },
            )
        }
    }
}

/**
 * Snackbar (mock 18, conflict #4): light raised card, optional leading visual (thumbnail stack),
 * message, a hairline divider, then the accent Undo. Error tone adds an alert glyph.
 */
@Composable
fun LumaSnackbar(
    message: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: () -> Unit = {},
    tone: LumaSnackbarTone = LumaSnackbarTone.Neutral,
    leading: (@Composable () -> Unit)? = null,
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
        }
    }
}
