package app.luma.feature.onboarding.ai

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import app.luma.designsystem.component.LumaLinkButton
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.onboarding.R
import app.luma.feature.onboarding.ui.LiveCount
import app.luma.feature.onboarding.ui.quantize
import java.text.NumberFormat
import java.util.Locale

/** Understood counts move in tens on screen (first-run.md §16.1). */
const val AI_COUNT_STEP = 10

/**
 * Test hook for the performance contract: the sentence container and the count leaves report each
 * composition here. With no listener (always, in the app) it's one field read and nothing else.
 */
internal object AiProbe {
    @Volatile var listener: ((String) -> Unit)? = null
    const val SENTENCE = "AiStatusLine"
    const val COUNT = "AiCount"
}

@Composable
@NonRestartableComposable
private fun aiProbe(name: String) {
    val listener = AiProbe.listener ?: return
    SideEffect { listener(name) }
}

/** A live number inside the sentence: what to read, the largest it can be, and its step. */
private class Slot(val value: (IndexProgress) -> Int, val max: Int, val step: Int)

/**
 * The coverage sentence under the Search field (first-run.md §9.4), for example "2,140 of 8,240
 * photos searchable. Still learning, newest first."
 *
 * Performance (first-run.md §16.1): the sentence composes once per [phase]. [progress] is never
 * read here in composition; numbers are [LiveCount] leaves set in inline slots measured once for
 * their largest value, so a tick recomposes only the leaf whose quantized value changed, and the
 * sentence never reflows. Pass a lambda that reads the sampled (≤ 4 Hz) progress state. The
 * accessibility text is read in the semantics block, so it follows progress without recomposition.
 *
 * @param onTurnOn shown as "Turn on describe to find" in the Off state.
 */
@Composable
fun AiStatusLine(
    phase: IndexPhase,
    progress: () -> IndexProgress,
    modifier: Modifier = Modifier,
    batteryThresholdPercent: Int = 50,
    onTurnOn: (() -> Unit)? = null,
) {
    aiProbe(AiProbe.SENTENCE)
    val colors = LumaTheme.colors
    val body = LumaTheme.typography.body
    val numberStyle = remember(body) { body.copy(fontWeight = FontWeight.Medium) }
    // Read once per phase, untracked: it fixes plural forms and slot widths, never subscribes.
    val at = remember(phase) { Snapshot.withoutReadObservation { progress() } }
    val format = remember { NumberFormat.getIntegerInstance(Locale.getDefault()) }
    val total = at.accessible.coerceAtLeast(0)

    val pauseText =
        (phase as? IndexPhase.Paused)?.let {
            when (it.reason) {
                PauseReason.User -> stringResource(R.string.onb_ai_pause_user)
                PauseReason.Thermal -> stringResource(R.string.onb_ai_pause_thermal)
                PauseReason.Saver -> stringResource(R.string.onb_ai_pause_saver)
                PauseReason.Charger -> stringResource(R.string.onb_ai_pause_charger)
                PauseReason.Battery ->
                    stringResource(R.string.onb_ai_pause_battery, batteryThresholdPercent)
            }
        }
    val understood = Slot({ it.understood }, total, AI_COUNT_STEP)
    val accessible = Slot({ it.accessible }, total, 1)
    // Template (raw, with %n$s), fixed text for some placeholders, live slots for the others.
    val (template, fixed, slots) =
        when (phase) {
            IndexPhase.Off ->
                Triple(stringResource(R.string.onb_ai_status_off), emptyMap(), emptyMap())
            is IndexPhase.Waiting ->
                when (phase.reason) {
                    WaitReason.Wifi ->
                        Triple(
                            stringResource(R.string.onb_ai_status_waiting_wifi),
                            mapOf(1 to format.format(at.packMb)),
                            emptyMap(),
                        )
                    WaitReason.Offline ->
                        Triple(
                            stringResource(R.string.onb_ai_status_waiting_offline),
                            mapOf(1 to format.format(at.packMb)),
                            emptyMap(),
                        )
                    WaitReason.Space ->
                        Triple(
                            stringResource(R.string.onb_ai_status_waiting_space),
                            mapOf(
                                1 to format.format(at.packMb + IndexProgress.SPACE_MARGIN_MB),
                                2 to format.format(at.freeMb),
                            ),
                            emptyMap(),
                        )
                }
            IndexPhase.Downloading ->
                Triple(
                    stringResource(R.string.onb_ai_status_downloading),
                    mapOf(2 to format.format(at.packMb)),
                    mapOf(1 to Slot({ it.downloadedMb }, at.packMb, 1)),
                )
            IndexPhase.Understanding ->
                Triple(
                    pluralStringResource(R.plurals.onb_ai_status_understanding, total),
                    emptyMap(),
                    mapOf(1 to understood, 2 to accessible),
                )
            is IndexPhase.Paused ->
                Triple(
                    pluralStringResource(R.plurals.onb_ai_status_paused, total),
                    mapOf(3 to pauseText.orEmpty()),
                    mapOf(1 to understood, 2 to accessible),
                )
            IndexPhase.Done ->
                Triple(
                    pluralStringResource(R.plurals.onb_ai_status_done, total),
                    emptyMap(),
                    mapOf(1 to accessible),
                )
            IndexPhase.Upgrade ->
                Triple(
                    stringResource(R.string.onb_ai_status_upgrade),
                    emptyMap(),
                    mapOf(1 to understood, 2 to accessible),
                )
        }

    val measurer = rememberTextMeasurer(cacheSize = 4)
    val density = LocalDensity.current
    val tnum = remember(numberStyle) { numberStyle.copy(fontFeatureSettings = "tnum") }
    val (text, inline) =
        remember(phase, template, total, tnum, density) {
            val parts = parseTemplate(template)
            val annotated = buildAnnotatedString {
                for (p in parts) {
                    when {
                        p.arg == null -> append(p.text)
                        slots.containsKey(p.arg) -> appendInlineContent("slot${p.arg}", "#")
                        else -> append(fixed[p.arg].orEmpty())
                    }
                }
            }
            val content =
                slots.entries.associate { (arg, slot) ->
                    val widthPx = measurer.measure(format.format(slot.max), tnum).size.width
                    val placeholder =
                        with(density) {
                            Placeholder(
                                width = (widthPx + 1).toSp(),
                                height = tnum.lineHeight,
                                placeholderVerticalAlign = PlaceholderVerticalAlign.TextCenter,
                            )
                        }
                    "slot$arg" to
                        InlineTextContent(placeholder) {
                            AiCount({ slot.value(progress()) }, slot.max, slot.step, tnum)
                        }
                }
            annotated to content
        }

    Column(modifier.heightIn(min = 56.dp)) {
        BasicText(
            text = text,
            style = body.copy(color = colors.contentSecondary),
            inlineContent = inline,
            modifier =
                Modifier.clearAndSetSemantics {
                    // Read here, not in composition: invalidates semantics only.
                    val p = progress()
                    contentDescription =
                        render(parseTemplate(template)) { arg ->
                            slots[arg]?.let { s -> format.format(quantize(s.value(p), s.step)) }
                                ?: fixed[arg].orEmpty()
                        }
                },
        )
        if (phase == IndexPhase.Off && onTurnOn != null) {
            LumaLinkButton(stringResource(R.string.onb_ai_status_turn_on), onTurnOn)
        }
    }
}

/** The leaf: only this recomposes when its quantized value changes. */
@Composable
private fun AiCount(value: () -> Int, max: Int, step: Int, style: TextStyle) {
    if (AiProbe.listener != null) {
        // Test-only subscription that mirrors LiveCount's own (same quantization), so the probe
        // counts exactly the leaf's recompositions. Never taken in the app.
        val shown = remember(step) { derivedStateOf { quantize(value(), step) } }
        shown.value
        aiProbe(AiProbe.COUNT)
    }
    LiveCount(
        value = value,
        maxValue = max,
        step = step,
        style = style,
        color = LumaTheme.colors.content,
    )
}

private class Part(val text: String, val arg: Int?)

private val ARG = Regex("%(\\d)\\\$s")

/** Splits "%1\$s of %2\$s photos" into text and argument parts. */
private fun parseTemplate(template: String): List<Part> {
    val out = ArrayList<Part>()
    var last = 0
    for (m in ARG.findAll(template)) {
        if (m.range.first > last) out += Part(template.substring(last, m.range.first), null)
        out += Part("", m.groupValues[1].toInt())
        last = m.range.last + 1
    }
    if (last < template.length) out += Part(template.substring(last), null)
    return out
}

private inline fun render(parts: List<Part>, arg: (Int) -> String): String = buildString {
    for (p in parts) append(if (p.arg == null) p.text else arg(p.arg))
}
