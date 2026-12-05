package app.luma.feature.search.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import app.luma.core.model.SearchUnavailable
import app.luma.designsystem.component.LumaIndexingState
import app.luma.designsystem.component.LumaLinkButton
import app.luma.designsystem.component.LumaProgressRing
import app.luma.designsystem.foundation.LumaIcon
import app.luma.designsystem.foundation.LumaSurface
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaElevationLevel
import app.luma.designsystem.theme.LumaSprings
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.search.R
import app.luma.feature.search.state.CoverageLine
import app.luma.feature.search.state.SearchController
import java.text.NumberFormat
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop

/**
 * The 48dp status slot under the scope row: "Looking through 7,651 photos" with the thinking
 * sparkle while a query runs (and for the glint after a result lands), the inline visual state when
 * exact results are already visible (`VisualSearchStatus`), otherwise the coverage line
 * ("Indexed photos · Coverage ›"). One slot, so switching does not add a second row; it grows only
 * when a sentence must wrap.
 *
 * Recomposes only when the state switches; the numbers are read in leaf texts and the ring fraction
 * in draw.
 */
@Composable
internal fun StatusSlot(
    controller: SearchController,
    modifier: Modifier = Modifier,
    onOpenSettings: (() -> Unit)? = null,
) {
    val running by remember(controller) { derivedStateOf { controller.running } }
    val settings = rememberUpdatedState(onOpenSettings)
    // Exact results can already be on screen while the visual half is still admitted, loading,
    // busy or stopped. This is the one place that says so without taking the results away.
    val notice by
        remember(controller) {
            derivedStateOf {
                visualNotice(
                    hasHits = controller.hits.isNotEmpty(),
                    semantic = controller.text.isNotBlank() || controller.image != null,
                    delivered = controller.phase != null,
                    running = controller.running,
                    modelReady = controller.encoderReady,
                    unavailable = controller.unavailableNow,
                    canOpenSettings = settings.value != null,
                )
            }
        }
    var glinting by remember { mutableStateOf(false) }
    LaunchedEffect(controller) {
        snapshotFlow { controller.glint }
            .distinctUntilChanged()
            .drop(1)
            .collect {
                glinting = true
                delay(GLINT_HOLD_MILLIS)
                glinting = false
            }
    }
    val formatter = rememberCountFormat()
    Box(
        modifier.fillMaxWidth().heightIn(min = LumaTheme.layout.minTouchTarget),
        contentAlignment = Alignment.CenterStart,
    ) {
        val inline = notice
        when {
            inline != null ->
                VisualSearchStatus(
                    inline,
                    onAction = { action ->
                        when (action) {
                            VisualAction.Retry -> controller.refreshCurrent()
                            VisualAction.Details -> controller.coverageOpen = true
                            VisualAction.Settings ->
                                settings.value?.invoke()
                                    ?: run { controller.coverageOpen = true }
                        }
                    },
                )
            running || glinting -> ThinkingStatus(controller, formatter)
            else -> CoverageStatus(controller, formatter)
        }
    }
}

private const val GLINT_HOLD_MILLIS = 640L

/** The no-hit status reason while a semantic query is alive. */
private enum class VisualLoad {
    Retrying,
    Model,
    Busy,
    Preparing,
    Restarting,
    Throttled,
    Rebuilding,
    Failed,
    Error,
}

@Composable
private fun ThinkingStatus(controller: SearchController, formatter: NumberFormat) {
    val many = stringResource(R.string.search_looking)
    val generic = stringResource(R.string.search_looking_generic)
    val loadingLabel = stringResource(R.string.search_visual_loading_model_waiting)
    val retryingLabel = stringResource(R.string.search_visual_retrying)
    val busyLabel = stringResource(R.string.search_visual_busy_waiting)
    val preparingLabel = stringResource(R.string.search_coverage_preparing)
    val restartingLabel = stringResource(R.string.search_coverage_restarting)
    val throttledLabel = stringResource(R.string.search_coverage_throttled)
    val rebuildingLabel = stringResource(R.string.search_visual_rebuilding_waiting)
    val failedLabel = stringResource(R.string.search_visual_failed_waiting)
    val errorLabel = stringResource(R.string.search_visual_error_waiting)
    // No exact hits yet is the owner's "shirt" case: a cold model or a busy encoder is the only
    // thing happening, so name it instead of saying "Looking through 22,049 photos" for a minute.
    val state by
        remember(controller) {
            derivedStateOf {
                val semantic = controller.text.isNotBlank() || controller.image != null
                when {
                    !controller.running || !semantic -> null
                    controller.retrying -> VisualLoad.Retrying
                    !controller.encoderReady -> VisualLoad.Model
                    controller.unavailableNow == SearchUnavailable.RuntimeBusy -> VisualLoad.Busy
                    controller.unavailableNow == SearchUnavailable.Preparing ->
                        VisualLoad.Preparing
                    controller.unavailableNow == SearchUnavailable.Restarting ->
                        VisualLoad.Restarting
                    controller.unavailableNow == SearchUnavailable.Throttled ->
                        VisualLoad.Throttled
                    controller.unavailableNow == SearchUnavailable.Rebuilding ->
                        VisualLoad.Rebuilding
                    controller.unavailableNow == SearchUnavailable.RuntimeFailure ->
                        VisualLoad.Failed
                    controller.unavailableNow == SearchUnavailable.RuntimeError ->
                        VisualLoad.Error
                    else -> null
                }
            }
        }
    var waitingSeconds by remember(controller) { mutableStateOf(0) }
    LaunchedEffect(state) {
        waitingSeconds = 0
        if (state == VisualLoad.Model) {
            val started = System.nanoTime()
            while (true) {
                delay(1_000)
                waitingSeconds = ((System.nanoTime() - started) / 1_000_000_000).toInt()
            }
        }
    }
    val label =
        when (state) {
            VisualLoad.Retrying -> retryingLabel
            VisualLoad.Model ->
                if (waitingSeconds > 0)
                    stringResource(R.string.search_visual_loading_model_seconds, waitingSeconds)
                else loadingLabel
            VisualLoad.Busy -> busyLabel
            VisualLoad.Preparing -> preparingLabel
            VisualLoad.Restarting -> restartingLabel
            VisualLoad.Throttled -> throttledLabel
            VisualLoad.Rebuilding -> rebuildingLabel
            VisualLoad.Failed -> failedLabel
            VisualLoad.Error -> errorLabel
            null -> null
        }
    Row(
        Modifier.padding(start = LumaTheme.spacing.screenMargin, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ThinkingSparkle(
            running = { controller.running },
            glint = { controller.glint },
            size = 18.dp,
        )
        Spacer(Modifier.width(10.dp))
        LiveText(
            text = {
                label
                    ?: run {
                        val total = controller.coverage.total
                        if (total > 0) many.format(formatter.format(total)) else generic
                    }
            },
            style = LumaTheme.typography.bodyNumeric,
            color = LumaTheme.colors.contentSecondary,
            modifier = Modifier.weight(1f),
            maxLines = if (label != null) 2 else 1,
        )
        if (label != null) {
            LumaLinkButton(
                stringResource(R.string.search_visual_details),
                onClick = { controller.coverageOpen = true },
            )
        }
    }
}

@Composable
private fun CoverageStatus(controller: SearchController, formatter: NumberFormat) {
    val line by
        remember(controller) {
            derivedStateOf { CoverageLine.of(controller.coverage, controller.unavailableNow) }
        }
    // The ring's category changes rarely; read it alone so a count tick never recomposes the row.
    val preparing by
        remember(controller) {
            derivedStateOf { line == CoverageLine.DescribeUnavailable(SearchUnavailable.Preparing) }
        }
    val rebuilding by
        remember(controller) {
            derivedStateOf {
                line == CoverageLine.DescribeUnavailable(SearchUnavailable.Rebuilding)
            }
        }
    val state by
        remember(controller) {
            derivedStateOf {
                when (line) {
                    is CoverageLine.Done -> LumaIndexingState.Complete
                    // A first load (or a rebuild) is not an error: a calm working ring, not the
                    // alert mark.
                    is CoverageLine.DescribeUnavailable ->
                        if (preparing || rebuilding) LumaIndexingState.Running
                        else LumaIndexingState.Unavailable
                    CoverageLine.Unknown,
                    is CoverageLine.Learning,
                    is CoverageLine.Queued -> LumaIndexingState.Running
                }
            }
        }
    val known by remember(controller) { derivedStateOf { line != CoverageLine.Unknown } }
    // True once a query produced results: the coverage sentence becomes a quiet footer about how
    // much of the library that query actually searched, instead of a claim about the corpus.
    val searched by remember(controller) { derivedStateOf { controller.hits.isNotEmpty() } }
    // The real, durable fraction behind every line. Read alone so a tick invalidates the ring draw,
    // never the row's text.
    val coverageFraction by
        remember(controller) {
            derivedStateOf {
                val c = controller.coverage
                if (c.total <= 0) 0f else (c.visualIndexed.toFloat() / c.total).coerceIn(0f, 1f)
            }
        }
    if (!known) return
    val learning = stringResource(R.string.search_coverage_learning)
    val searchedCopy = stringResource(R.string.search_coverage_searched)
    val done = stringResource(R.string.search_coverage_done)
    val queued = stringResource(R.string.search_coverage_queued)
    val off =
        stringResource(
            if (!controller.coverage.space(app.luma.core.model.IndexSpace.Visual).consented)
                R.string.search_coverage_status_consent_off
            else R.string.search_coverage_off
        )
    val missing = stringResource(R.string.search_coverage_model_missing)
    val unsupported = stringResource(R.string.search_coverage_unsupported)
    val preparingLabel = stringResource(R.string.search_coverage_preparing)
    val restarting = stringResource(R.string.search_coverage_restarting)
    val throttled = stringResource(R.string.search_coverage_throttled)
    val failed = stringResource(R.string.search_coverage_failed)
    val indexingContinues = stringResource(R.string.search_coverage_indexing_continues)
    val timedOut = stringResource(R.string.search_coverage_timed_out)
    val runtimeFailed = stringResource(R.string.search_coverage_runtime_failed)
    val rebuildingLabel = stringResource(R.string.search_coverage_rebuilding)
    val reference = stringResource(R.string.search_coverage_reference_unavailable)
    CoverageStatusRow(
        state = state,
        indeterminate = preparing,
        fraction = {
            when (val l = line) {
                is CoverageLine.Learning -> l.fraction
                is CoverageLine.Done -> 1f
                // A preparing/unavailable line shows the durable coverage fraction, so there is no
                // animation anywhere in this slot that can run without an end.
                else -> coverageFraction
            }
        },
        label = {
            when (val l = line) {
                is CoverageLine.Learning ->
                    if (searched) {
                        searchedCopy.format(
                            formatter.format(l.searchable),
                            formatter.format(l.total),
                        )
                    } else
                        learning.format(formatter.format(l.searchable), formatter.format(l.total))
                is CoverageLine.Done -> done.format(formatter.format(l.total))
                is CoverageLine.Queued -> queued.format(formatter.format(l.queued))
                is CoverageLine.DescribeUnavailable ->
                    when (l.reason) {
                        SearchUnavailable.ModelMissing -> missing
                        SearchUnavailable.DeviceUnsupported -> unsupported
                        SearchUnavailable.IndexNotStarted -> off
                        SearchUnavailable.Preparing -> preparingLabel
                        // Contention never suppresses the line any more (CoverageLine.of ignores
                        // it); if it is ever surfaced, it is a quiet note, not "only exact
                        // results".
                        SearchUnavailable.RuntimeBusy -> indexingContinues
                        SearchUnavailable.Restarting -> restarting
                        SearchUnavailable.Throttled -> throttled
                        SearchUnavailable.RuntimeFailure -> failed
                        SearchUnavailable.Rebuilding -> rebuildingLabel
                        SearchUnavailable.RuntimeError -> runtimeFailed
                        SearchUnavailable.ReferenceUnavailable -> reference
                        SearchUnavailable.TimedOut -> timedOut
                    }
                CoverageLine.Unknown -> ""
            }
        },
        onCoverage = { controller.coverageOpen = true },
        coverageLabel = stringResource(R.string.search_coverage),
    )
}

/**
 * The coverage line is a sentence, not a badge: it wraps instead of ellipsizing. The design-system
 * status row is single-line, and at default font scale the unavailable copy lost the half that says
 * what still works ("Dates, pl…", emulator 12 November 2026). The row grows; the 48dp minimum keeps
 * the short states exactly as they were.
 *
 * The ring is always determinate: this slot may never host an animation with no end (an
 * indeterminate ring in a stuck "preparing" state is a spinner that never stops).
 */
@Composable
private fun CoverageStatusRow(
    state: LumaIndexingState,
    indeterminate: Boolean,
    fraction: () -> Float,
    label: () -> String,
    onCoverage: () -> Unit,
    coverageLabel: String,
) {
    val colors = LumaTheme.colors
    Row(
        Modifier.fillMaxWidth()
            .heightIn(min = LumaTheme.layout.minTouchTarget)
            .padding(start = LumaTheme.spacing.screenMargin, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when (state) {
            LumaIndexingState.Complete ->
                LumaIcon(LumaIcons.Check, null, tint = colors.success, size = 18.dp)
            LumaIndexingState.Paused ->
                LumaIcon(LumaIcons.Pause, null, tint = colors.contentSecondary, size = 18.dp)
            LumaIndexingState.Unavailable ->
                LumaIcon(LumaIcons.Alert, null, tint = colors.contentSecondary, size = 18.dp)
            LumaIndexingState.Running ->
                if (indeterminate)
                    LumaProgressRing(
                        progress = null,
                        size = 18.dp,
                        color = colors.success,
                        trackColor = colors.divider,
                    )
                else
                    LumaProgressRing(
                        progress = fraction,
                        size = 18.dp,
                        color = colors.success,
                        trackColor = colors.divider,
                    )
        }
        Spacer(Modifier.width(10.dp))
        LumaText(
            label(),
            Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
            style = LumaTheme.typography.bodyNumeric,
            color = colors.contentSecondary,
        )
        LumaLinkButton(coverageLabel, onClick = onCoverage)
    }
}

/** A text leaf: [text] is read here only, so a changing value recomposes this node alone. */
@Composable
internal fun LiveText(
    text: () -> String,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    maxLines: Int = 1,
) {
    LumaText(
        text(),
        modifier.semantics { liveRegion = LiveRegionMode.Polite },
        style = style,
        color = color,
        maxLines = maxLines,
    )
}

/** Grouped integer format for the current locale ("8,240"), remembered per locale. */
@Composable
internal fun rememberCountFormat(): NumberFormat {
    val locale = LocalConfiguration.current.locales[0]
    return remember(locale) { NumberFormat.getIntegerInstance(locale) }
}

/**
 * "Show refined results" (motion.md §g, touched first): fades in on `focus` when a refined order is
 * waiting because the results were touched. Results never move under a finger; this is the only way
 * the refined order is applied after a touch.
 */
@Composable
internal fun RefinedPill(controller: SearchController, modifier: Modifier = Modifier) {
    val visible by remember(controller) { derivedStateOf { controller.refinedPending } }
    val motion = LumaTheme.motion
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = fadeIn(motion.opacity(LumaSprings.focus)),
        exit = fadeOut(motion.opacity(LumaSprings.lock)),
    ) {
        LumaSurface(
            onClick = controller::applyRefined,
            shape = LumaTheme.shapes.pill,
            color = LumaTheme.colors.surfaceRaised,
            elevation = LumaElevationLevel.Floating,
        ) {
            LumaText(
                stringResource(R.string.search_show_refined),
                Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                style = LumaTheme.typography.control,
                color = LumaTheme.colors.content,
            )
        }
    }
}
