package app.luma.feature.editor.adjust

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import app.luma.designsystem.component.LumaAdjustmentSlider
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonSize
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaFilterChip
import app.luma.designsystem.component.LumaSegmentedControl
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.editor.EditorSession
import app.luma.feature.editor.recipe.AdjustGroup
import app.luma.feature.editor.recipe.AdjustParam
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val Groups = AdjustGroup.entries
private val GroupLabels = Groups.map { it.label }
private val ParamsByGroup: Map<AdjustGroup, List<AdjustParam>> =
    AdjustParam.entries.groupBy { it.group }

/** Accessibility (setProgress) edits arrive without a gesture; commit them after this pause. */
private const val A11Y_COMMIT_DELAY_MS = 600L

/**
 * Adjust mode controls under the canvas: group switch, a chip per parameter of the group (a dot
 * marks edited ones), one neutral-point slider, Reset current / Reset all and Compare.
 *
 * Dragging writes [EditorSession.setAdjust] only; the slider reads its value in draw, so nothing
 * here recomposes per frame. Each drag is one undo step: an Initial-pass observer begins the
 * manipulation on down and ends it (Final pass, after the slider handled the up and any double-tap
 * reset) when every pointer is up or cancelled.
 */
@Composable
fun AdjustPanel(session: EditorSession, modifier: Modifier = Modifier) {
    val spacing = LumaTheme.spacing
    var groupIndex by rememberSaveable { mutableIntStateOf(0) }
    var paramOrdinal by rememberSaveable { mutableIntStateOf(AdjustParam.Exposure.ordinal) }
    val group = Groups[groupIndex]
    val params = ParamsByGroup.getValue(group)
    val param = AdjustParam.entries[paramOrdinal].takeIf { it.group == group } ?: params.first()
    val scope = rememberCoroutineScope()
    val commit = remember(session, scope) { GestureCommit(session, scope) }
    DisposableEffect(commit) { onDispose { commit.flush() } }

    Column(
        modifier.fillMaxWidth().padding(horizontal = spacing.l, vertical = spacing.m),
        verticalArrangement = Arrangement.spacedBy(spacing.m),
    ) {
        LumaSegmentedControl(
            labels = GroupLabels,
            selectedIndex = groupIndex,
            onSelect = { i ->
                if (i != groupIndex) {
                    groupIndex = i
                    paramOrdinal = ParamsByGroup.getValue(Groups[i]).first().ordinal
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(spacing.s),
        ) {
            for (p in params) {
                key(p) {
                    ParamChip(
                        session = session,
                        param = p,
                        selected = p == param,
                        onSelect = { paramOrdinal = p.ordinal },
                    )
                }
            }
        }
        key(param) { ParamSlider(session, param, commit) }
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
        ) {
            ResetButtons(session, param)
            Spacer(Modifier.weight(1f))
            CompareToggle(session)
        }
    }
}

@Composable
private fun ParamChip(
    session: EditorSession,
    param: AdjustParam,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    val edited by remember(session, param) { derivedStateOf { session.adjust(param) != 0f } }
    val colors = LumaTheme.colors
    LumaFilterChip(
        label = param.label,
        selected = selected,
        onSelectedChange = { onSelect() },
        modifier =
            Modifier.semantics {
                    if (edited) stateDescription = if (selected) "Selected, edited" else "Edited"
                }
                .drawWithContent {
                    drawContent()
                    // Non-colour cue: a dot at the top end marks a non-neutral value. Read in draw
                    // only, so editing never recomposes the chip.
                    if (edited) {
                        val r = 3.5f * density
                        drawCircle(
                            colors.accent,
                            radius = r,
                            center = Offset(size.width - r * 3f, r * 3f),
                        )
                    }
                },
    )
}

@Composable
private fun ParamSlider(session: EditorSession, param: AdjustParam, commit: GestureCommit) {
    LumaAdjustmentSlider(
        value = { session.adjust(param) * 100f },
        onValueChange = { v ->
            commit.ensureOpen()
            session.setAdjust(param, v / 100f)
        },
        label = param.label,
        modifier = Modifier.observeManipulation(commit),
    )
}

/**
 * Brackets slider edits with [EditorSession.beginManipulation]/[EditorSession.endManipulation]. A
 * pointer gesture opens and closes it; an edit outside a gesture (accessibility setProgress,
 * keyboard) opens one that closes after [A11Y_COMMIT_DELAY_MS] without further edits.
 */
private class GestureCommit(val session: EditorSession, val scope: CoroutineScope) {
    var inGesture = false
    private var pendingA11y: Job? = null

    fun gestureDown() {
        closeA11y()
        inGesture = true
        session.beginManipulation()
    }

    fun gestureUp() {
        if (!inGesture) return
        inGesture = false
        session.endManipulation()
    }

    fun ensureOpen() {
        if (inGesture) return
        if (pendingA11y == null) session.beginManipulation() else pendingA11y?.cancel()
        pendingA11y = scope.launch {
            delay(A11Y_COMMIT_DELAY_MS)
            pendingA11y = null
            session.endManipulation()
        }
    }

    /** Commits anything still open (panel leaving composition). */
    fun flush() {
        closeA11y()
        gestureUp()
    }

    private fun closeA11y() {
        val job = pendingA11y ?: return
        job.cancel()
        pendingA11y = null
        session.endManipulation()
    }
}

/** Observes without consuming: down on the Initial pass, release on the Final pass. */
private fun Modifier.observeManipulation(commit: GestureCommit): Modifier =
    pointerInput(commit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            commit.gestureDown()
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Final)
                    var anyPressed = false
                    val changes = event.changes
                    for (i in changes.indices) if (changes[i].pressed) anyPressed = true
                    if (!anyPressed) break
                }
            } finally {
                commit.gestureUp()
            }
        }
    }

@Composable
private fun ResetButtons(session: EditorSession, param: AdjustParam) {
    val canResetCurrent by
        remember(session, param) { derivedStateOf { session.adjust(param) != 0f } }
    val canResetAll by
        remember(session) {
            derivedStateOf {
                val all = AdjustParam.entries
                var any = false
                for (i in all.indices) if (session.adjust(all[i]) != 0f) any = true
                any
            }
        }
    LumaButton(
        text = "Reset",
        onClick = { session.resetAdjust(param) },
        style = LumaButtonStyle.Text,
        size = LumaButtonSize.Compact,
        enabled = canResetCurrent,
        modifier = Modifier.semantics { contentDescription = "Reset ${param.label}" },
    )
    LumaButton(
        text = "Reset all",
        onClick = { session.resetAllAdjust() },
        style = LumaButtonStyle.Text,
        size = LumaButtonSize.Compact,
        enabled = canResetAll,
    )
}

/** Explicit Compare for switch access and TalkBack; mirrors press-and-hold on the canvas. */
@Composable
private fun CompareToggle(session: EditorSession) {
    val on = session.comparing
    LumaButton(
        text = if (on) "Showing original" else "Compare",
        onClick = { session.comparing = !on },
        style = if (on) LumaButtonStyle.Primary else LumaButtonStyle.Secondary,
        size = LumaButtonSize.Compact,
        modifier =
            Modifier.semantics {
                role = Role.Switch
                stateDescription = if (on) "Showing original" else "Showing edit"
            },
    )
}

/**
 * Press-and-hold on the canvas shows the original while held (spec). Apply to the canvas; it never
 * consumes, and gives up as soon as the touch moves past slop, a second finger lands or another
 * handler consumes (pan, pinch, crop handles).
 */
fun Modifier.compareOnHold(session: EditorSession): Modifier =
    pointerInput(session) {
        val holdMs = viewConfiguration.longPressTimeoutMillis
        val slop = viewConfiguration.touchSlop
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            var travelled = Offset.Zero
            val released =
                withTimeoutOrNull(holdMs) {
                    while (true) {
                        val e = awaitPointerEvent()
                        val c = e.changes
                        if (c.size > 1) return@withTimeoutOrNull true
                        val ch = c[0]
                        if (!ch.pressed || ch.isConsumed) return@withTimeoutOrNull true
                        travelled += ch.positionChange()
                        if (abs(travelled.x) > slop || abs(travelled.y) > slop)
                            return@withTimeoutOrNull true
                    }
                }
            if (released != null) return@awaitEachGesture
            val wasComparing = session.comparing
            session.comparing = true
            try {
                while (true) {
                    val e = awaitPointerEvent()
                    var anyPressed = false
                    for (i in e.changes.indices) if (e.changes[i].pressed) anyPressed = true
                    if (!anyPressed) break
                }
            } finally {
                session.comparing = wasComparing
            }
        }
    }
