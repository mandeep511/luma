package app.luma.designsystem.component

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.luma.designsystem.foundation.LumaIcon
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.foundation.lumaProbe
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaColors
import app.luma.designsystem.theme.LumaTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** Ring colour of a [LumaStatusLead.Progress]. Bronze means "acquiring", green means "learning". */
enum class LumaProgressTone {
    /** `success`: indexing, clustering, understanding. */
    Learning,
    /** `accent`: downloads, sync, loading. */
    Acquiring,
    /**
     * The stage is held (waiting for a charger/battery/headroom/space, or paused). The ring still
     * shows the real position, but muted so it never reads as work in progress.
     */
    Held,
}

/** Leading mark of a [LumaStatusLine]. */
@Immutable
sealed interface LumaStatusLead {
    /**
     * 18dp ring. [fraction] is read in the ring's draw only; pass a remembered lambda (and remember
     * the lead) so the line itself skips. Quantise upstream to the visible step (1%) at most 4 Hz.
     */
    class Progress(
        val fraction: () -> Float,
        val tone: LumaProgressTone = LumaProgressTone.Learning,
    ) : LumaStatusLead

    /** 18dp indeterminate ring, for work with no measurable fraction. */
    data class Indeterminate(val tone: LumaProgressTone = LumaProgressTone.Acquiring) :
        LumaStatusLead

    /** 16dp glyph in a 28dp sand well ("SD card removed", "Offline"). */
    data class Glyph(val icon: ImageVector) : LumaStatusLead

    /**
     * Error: an `error`-tinted glyph in a neutral well. Status colour tints only the glyph
     * (design-system conflict #5); the copy carries the meaning, never the colour alone.
     */
    data class ErrorGlyph(val icon: ImageVector = LumaIcons.Alert) : LumaStatusLead
}

object LumaStatusLineDefaults {
    /** Auto-dismiss delay after the done copy shows; scaled by the accessibility timeout. */
    const val DONE_DISMISS_MILLIS = 4_000L

    /** At most one live-region announcement this often while progress runs. */
    const val ANNOUNCE_INTERVAL_MILLIS = 10_000L

    /**
     * The emphasis span (the number or the noun that matters): `content`, Medium. Build the text
     * once per value (`remember`), not per frame.
     */
    fun emphasis(colors: LumaColors): SpanStyle =
        SpanStyle(color = colors.content, fontWeight = FontWeight.Medium)
}

private val NeverDone: () -> Boolean = { false }
private val EmptyText = AnnotatedString("")

/**
 * Status line (docs/design/empty-edge-states.md section 3.2): the lightest state surface, for work
 * in progress or partial availability while content stays useful. One per screen; merge two facts
 * into one line with the more urgent lead.
 *
 * 40dp minimum height, 16dp horizontal padding, 10dp gap after the lead. The text is body 14/20 in
 * `contentSecondary` with tabular figures; style the emphasis span with
 * [LumaStatusLineDefaults.emphasis]. The text is a polite live region.
 *
 * @param action a text action in accent colour (for example [LumaLinkButton]); 48dp touch target.
 * @param onDismiss shows a close button when set.
 */
@Composable
fun LumaStatusLine(
    text: AnnotatedString,
    lead: LumaStatusLead,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
    onDismiss: (() -> Unit)? = null,
    dismissLabel: String = "Dismiss",
) {
    StatusLineRow(lead, modifier, action, onDismiss, dismissLabel) {
        LumaText(
            text,
            style = LumaTheme.typography.bodyNumeric,
            color = LumaTheme.colors.contentSecondary,
            modifier = Modifier.semantics(text),
        )
    }
}

/**
 * Streaming form: [text] is read in a leaf, so a progress tick recomposes only the text (throttle
 * it to about 4 Hz upstream), and the live region announces at most every
 * [LumaStatusLineDefaults.ANNOUNCE_INTERVAL_MILLIS].
 *
 * When [isDone] turns true and [doneText] is set, the text cross-fades once to [doneText] (180ms,
 * 120ms reduced; keyed on the boolean, never on the number), is announced once, and [onDismiss] is
 * called after [LumaStatusLineDefaults.DONE_DISMISS_MILLIS] (scaled for accessibility timeouts).
 */
@Composable
fun LumaStatusLine(
    text: () -> AnnotatedString,
    lead: LumaStatusLead,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
    onDismiss: (() -> Unit)? = null,
    doneText: AnnotatedString? = null,
    isDone: () -> Boolean = NeverDone,
    dismissLabel: String = "Dismiss",
) {
    StatusLineRow(lead, modifier, action, onDismiss, dismissLabel) {
        StreamingStatusText(text, doneText, isDone, onDismiss, action != null)
    }
}

@Composable
private fun StatusLineRow(
    lead: LumaStatusLead,
    modifier: Modifier,
    action: (@Composable () -> Unit)?,
    onDismiss: (() -> Unit)?,
    dismissLabel: String,
    text: @Composable () -> Unit,
) {
    lumaProbe("LumaStatusLine")
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp)
            .padding(start = 16.dp, end = if (action != null || onDismiss != null) 4.dp else 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StatusLead(lead)
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f)) { text() }
        if (action != null) action()
        if (onDismiss != null) {
            LumaIconButton(
                LumaIcons.Close,
                contentDescription = dismissLabel,
                onClick = onDismiss,
                tint = LumaTheme.colors.contentSecondary,
                iconSize = 18.dp,
            )
        }
    }
}

@Composable
private fun StatusLead(lead: LumaStatusLead) {
    val colors = LumaTheme.colors
    when (lead) {
        is LumaStatusLead.Progress ->
            LumaProgressRing(
                progress = lead.fraction,
                size = 18.dp,
                color = lead.tone.color(colors),
                trackColor = colors.divider,
            )
        is LumaStatusLead.Indeterminate ->
            LumaProgressRing(
                progress = null,
                size = 18.dp,
                color = lead.tone.color(colors),
                trackColor = colors.divider,
            )
        is LumaStatusLead.Glyph -> GlyphWell(lead.icon, colors.accentContainer, colors.content)
        is LumaStatusLead.ErrorGlyph -> GlyphWell(lead.icon, colors.surfaceTint, colors.error)
    }
}

private fun LumaProgressTone.color(colors: LumaColors) =
    when (this) {
        LumaProgressTone.Learning -> colors.success
        LumaProgressTone.Acquiring -> colors.accent
        // Muted, not success: a held stage has a position but is not moving.
        LumaProgressTone.Held -> colors.contentSecondary
    }

@Composable
private fun GlyphWell(icon: ImageVector, well: Color, tint: Color) {
    Box(
        Modifier.size(28.dp).background(well, LumaTheme.shapes.circle),
        contentAlignment = Alignment.Center,
    ) {
        LumaIcon(icon, contentDescription = null, tint = tint, size = 16.dp)
    }
}

/** Polite live region carrying [announced]; the visible text's own semantics are replaced. */
private fun Modifier.semantics(announced: AnnotatedString): Modifier = clearAndSetSemantics {
    text = announced
    liveRegion = LiveRegionMode.Polite
}

@Composable
private fun StreamingStatusText(
    text: () -> AnnotatedString,
    doneText: AnnotatedString?,
    isDone: () -> Boolean,
    onDismiss: (() -> Unit)?,
    hasAction: Boolean,
) {
    val currentText by rememberUpdatedState(text)
    val currentIsDone by rememberUpdatedState(isDone)
    val currentDoneText by rememberUpdatedState(doneText)
    val currentDismiss by rememberUpdatedState(onDismiss)
    // Keyed on the boolean, never on the number: one swap per run.
    val done by remember { derivedStateOf { currentDoneText != null && currentIsDone() } }
    var announced by remember { mutableStateOf(EmptyText) }

    LaunchedEffect(Unit) {
        snapshotFlow { if (done) currentDoneText ?: currentText() else currentText() }
            .collect { value ->
                announced = value
                // Throttle progress announcements; the done copy is announced as soon as it lands.
                if (!done) {
                    withTimeoutOrNull(LumaStatusLineDefaults.ANNOUNCE_INTERVAL_MILLIS) {
                        snapshotFlow { done }.first { it }
                    }
                }
            }
    }

    if (done && currentDismiss != null) {
        val a11y = LocalAccessibilityManager.current
        LaunchedEffect(Unit) {
            val timeout =
                a11y?.calculateRecommendedTimeoutMillis(
                    LumaStatusLineDefaults.DONE_DISMISS_MILLIS,
                    containsIcons = true,
                    containsText = true,
                    containsControls = hasAction,
                ) ?: LumaStatusLineDefaults.DONE_DISMISS_MILLIS
            delay(timeout)
            currentDismiss?.invoke()
        }
    }

    val style = LumaTheme.typography.bodyNumeric
    val color = LumaTheme.colors.contentSecondary
    Box(Modifier.semantics(announced)) {
        Crossfade(targetState = done, animationSpec = LumaTheme.motion.fade, label = "statusDone") {
            if (it) {
                LumaText(currentDoneText ?: EmptyText, style = style, color = color)
            } else {
                LiveStatusText(currentText, style, color)
            }
        }
    }
}

/** The only scope that reads the streaming text, so a tick recomposes this leaf alone. */
@Composable
private fun LiveStatusText(
    text: () -> AnnotatedString,
    style: TextStyle,
    color: Color,
) {
    lumaProbe("LumaStatusLineText")
    LumaText(text(), style = style, color = color)
}
