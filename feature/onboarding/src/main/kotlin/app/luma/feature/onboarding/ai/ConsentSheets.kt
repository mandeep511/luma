package app.luma.feature.onboarding.ai

import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.luma.designsystem.component.LumaBottomSheet
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaIconWell
import app.luma.designsystem.component.LumaListRow
import app.luma.designsystem.foundation.LumaIcon
import app.luma.designsystem.foundation.LumaSurface
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.foundation.lumaClickable
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaDurations
import app.luma.designsystem.theme.LumaEasing
import app.luma.designsystem.theme.LumaElevationLevel
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.onboarding.R
import java.text.NumberFormat
import java.util.Locale
import kotlinx.coroutines.delay

/** Network and storage conditions that change sheet 1 (first-run.md §8.2 variants). */
enum class SearchConsentVariant {
    OnWifi,
    /** Mobile data, metered Wi-Fi or roaming. */
    MobileData,
    Offline,
    /** Free space < pack + 32 MB. */
    LowStorage,
}

/** Font scale at which side-by-side choices stack (first-run.md §14). */
private const val STACK_FONT_SCALE = 1.3f

/**
 * Sheet 1 of 2: search consent (first-run.md §8.2). Static composition: nothing in it ticks.
 *
 * Callbacks by [variant]:
 * - [onTurnOn]: "Turn on" (Wi-Fi, offline), "Turn on (waits for Wi-Fi)" (mobile data), "Turn on
 *   when there's room" (low storage).
 * - [onUseMobileData]: "Turn on and use mobile data" (mobile data only).
 * - [onFreeUpSpace]: "Free up space" (low storage; launch `ACTION_MANAGE_STORAGE`).
 *
 * Scrim and Back call [onDismissRequest], which defaults to Not now.
 */
@Composable
fun SearchConsentSheet(
    visible: Boolean,
    variant: SearchConsentVariant,
    onTurnOn: () -> Unit,
    onNotNow: () -> Unit,
    modifier: Modifier = Modifier,
    packMb: Int = IndexProgress.DEFAULT_PACK_MB,
    freeMb: Int = 0,
    batteryThresholdPercent: Int = 50,
    onUseMobileData: () -> Unit = {},
    onFreeUpSpace: () -> Unit = {},
    onPrivacy: () -> Unit = {},
    onDismissRequest: () -> Unit = onNotNow,
    initiallyExpanded: Boolean = false,
) {
    val headline = stringResource(R.string.onb_ai_search_headline)
    LumaBottomSheet(
        visible = visible,
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        title = null,
    ) {
        SheetBody {
            SheetHeader(
                count = stringResource(R.string.onb_ai_search_count),
                headline = headline,
                body = stringResource(R.string.onb_ai_search_body),
            )
            ExampleQueries(
                listOf(
                    stringResource(R.string.onb_ai_search_example_1),
                    stringResource(R.string.onb_ai_search_example_2),
                    stringResource(R.string.onb_ai_search_example_3),
                )
            )
            Spacer(Modifier.height(8.dp))
            val mb = remember { NumberFormat.getIntegerInstance(Locale.getDefault()) }
            if (variant == SearchConsentVariant.LowStorage) {
                FactRow(
                    icon = LumaIcons.Alert,
                    title =
                        stringResource(
                            R.string.onb_ai_fact_space_title,
                            mb.format(packMb + IndexProgress.SPACE_MARGIN_MB),
                        ),
                    supporting = stringResource(R.string.onb_ai_fact_space_body, mb.format(freeMb)),
                    error = true,
                )
            } else {
                FactRow(
                    icon = LumaIcons.Download,
                    title = stringResource(R.string.onb_ai_fact_download_title, mb.format(packMb)),
                    supporting =
                        stringResource(
                            when (variant) {
                                SearchConsentVariant.MobileData ->
                                    R.string.onb_ai_fact_download_mobile
                                SearchConsentVariant.Offline ->
                                    R.string.onb_ai_fact_download_offline
                                else -> R.string.onb_ai_fact_download_wifi
                            }
                        ),
                )
            }
            FactRow(
                icon = LumaIcons.Clock,
                title = stringResource(R.string.onb_ai_fact_power_title),
                supporting =
                    stringResource(R.string.onb_ai_fact_power_body, batteryThresholdPercent),
            )
            FactRow(
                icon = LumaIcons.Lock,
                title = stringResource(R.string.onb_ai_fact_privacy_title),
                supporting = stringResource(R.string.onb_ai_fact_privacy_link),
                onClick = onPrivacy,
            )
            HowItWorks(batteryThresholdPercent, initiallyExpanded)
            Spacer(Modifier.height(16.dp))
            SheetActions {
                when (variant) {
                    SearchConsentVariant.OnWifi,
                    SearchConsentVariant.Offline -> PrimaryAction(R.string.onb_ai_turn_on, onTurnOn)
                    SearchConsentVariant.MobileData -> {
                        PrimaryAction(R.string.onb_ai_turn_on_wait_wifi, onTurnOn)
                        SecondaryAction(R.string.onb_ai_turn_on_mobile, onUseMobileData)
                    }
                    SearchConsentVariant.LowStorage -> {
                        PrimaryAction(R.string.onb_ai_free_up_space, onFreeUpSpace)
                        SecondaryAction(R.string.onb_ai_turn_on_when_room, onTurnOn)
                    }
                }
                QuietAction(R.string.onb_ai_not_now, onNotNow)
            }
        }
    }
}

/**
 * Sheet 2 of 2: face groups, explicit consent (first-run.md §8.3). The two answers are equal: both
 * secondary, 56dp, equal width, side by side, no default focus, no colour bias, no pre-selection.
 * At font scale ≥ 1.3 they stack, "Don't use faces" first. Scrim and Back are not an answer: they
 * call [onDismissRequest] and the caller keeps faces off.
 */
@Composable
fun FaceConsentSheet(
    visible: Boolean,
    onDontUseFaces: () -> Unit,
    onTurnOnFaceGroups: () -> Unit,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    extraMb: Int = 40,
) {
    LumaBottomSheet(visible = visible, onDismissRequest = onDismissRequest, modifier = modifier) {
        SheetBody {
            SheetHeader(
                count = stringResource(R.string.onb_ai_face_count),
                headline = stringResource(R.string.onb_ai_face_headline),
                body = stringResource(R.string.onb_ai_face_body),
            )
            Spacer(Modifier.height(8.dp))
            FactRow(
                icon = LumaIcons.People,
                title = stringResource(R.string.onb_ai_face_fact_title, extraMb.toString()),
                supporting = stringResource(R.string.onb_ai_face_fact_body),
            )
            Spacer(Modifier.height(16.dp))
            val stack = LocalDensity.current.fontScale >= STACK_FONT_SCALE
            val decline = stringResource(R.string.onb_ai_face_decline)
            val accept = stringResource(R.string.onb_ai_face_accept)
            val pad = Modifier.padding(horizontal = LumaTheme.spacing.screenMargin)
            if (stack) {
                Column(pad.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    EqualChoice(decline, onDontUseFaces, Modifier.fillMaxWidth())
                    EqualChoice(accept, onTurnOnFaceGroups, Modifier.fillMaxWidth())
                }
            } else {
                Row(pad.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    EqualChoice(decline, onDontUseFaces, Modifier.weight(1f))
                    EqualChoice(accept, onTurnOnFaceGroups, Modifier.weight(1f))
                }
            }
            LumaText(
                stringResource(R.string.onb_ai_face_caption),
                style = LumaTheme.typography.caption,
                color = LumaTheme.colors.contentSecondary,
                modifier = pad.padding(top = 16.dp),
            )
        }
    }
}

@Composable
private fun EqualChoice(text: String, onClick: () -> Unit, modifier: Modifier) {
    LumaButton(
        onClick = onClick,
        modifier = modifier.heightIn(min = 56.dp),
        style = LumaButtonStyle.Secondary,
    ) {
        LumaText(text, maxLines = 2, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

// ---- Ready pill (first-run.md §9.3, §9.5) ------------------------------------------------------

/** Auto-dismiss for the ready pill, before the accessibility timeout scaling. */
const val READY_PILL_MS = 6_000
const val DONE_PILL_MS = 5_000

/**
 * `LumaReadyPill`: a snackbar variant without Undo (title, caption, one action). Place it above the
 * dock (16dp margins, bottom 104dp at the reference size). A polite live region, announced once.
 * Enters with opacity and scale 0.98 → 1 (240ms). If [onTimeout] is set it fires after [timeoutMs],
 * scaled by the system accessibility timeout.
 */
@Composable
fun ReadyPill(
    title: String,
    caption: String,
    actionLabel: String,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
    timeoutMs: Int = READY_PILL_MS,
    onTimeout: (() -> Unit)? = null,
) {
    val colors = LumaTheme.colors
    val reduced = LumaTheme.motion.reduced
    val enter = remember { Animatable(0f) }
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        enter.animateTo(
            1f,
            if (reduced) tween(LumaDurations.FADE_REDUCED)
            else tween(InvitationCalloutDefaults.ENTER_MS, easing = LumaEasing.Decelerate),
        )
    }
    if (onTimeout != null) {
        LaunchedEffect(timeoutMs) {
            val am = context.getSystemService(AccessibilityManager::class.java)
            val ms =
                am?.getRecommendedTimeoutMillis(
                    timeoutMs,
                    AccessibilityManager.FLAG_CONTENT_TEXT or
                        AccessibilityManager.FLAG_CONTENT_CONTROLS,
                ) ?: timeoutMs
            delay(ms.toLong())
            onTimeout()
        }
    }
    LumaSurface(
        modifier =
            modifier
                .padding(horizontal = 16.dp)
                .fillMaxWidth()
                .widthIn(max = 560.dp)
                .graphicsLayer {
                    val t = enter.value
                    alpha = t
                    if (!reduced) {
                        val s = 0.98f + 0.02f * t
                        scaleX = s
                        scaleY = s
                        transformOrigin = TransformOrigin(0.5f, 1f)
                    }
                }
                .semantics(mergeDescendants = false) { liveRegion = LiveRegionMode.Polite },
        shape = LumaTheme.shapes.card,
        color = colors.surfaceOverlay,
        elevation = LumaElevationLevel.Modal,
    ) {
        Row(
            Modifier.heightIn(min = 64.dp)
                .padding(start = 16.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LumaIcon(LumaIcons.Sparkle, null, tint = colors.accent, size = 20.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                LumaText(
                    title,
                    style = LumaTheme.typography.body.copy(fontWeight = FontWeight.Medium),
                    color = colors.content,
                    maxLines = 2,
                )
                LumaText(
                    caption,
                    style = LumaTheme.typography.caption,
                    color = colors.contentSecondary,
                    maxLines = 3,
                )
            }
            Spacer(Modifier.width(8.dp))
            Spacer(Modifier.width(1.dp).height(28.dp).background(colors.divider))
            LumaButton(onClick = onAction, style = LumaButtonStyle.Text) {
                LumaText(actionLabel, color = colors.accent)
            }
        }
    }
}

/** §9.3: "Search is ready for your newest 2,000 photos" · Try it. */
@Composable
fun SearchReadyPill(
    readyCount: Int,
    onTryIt: () -> Unit,
    modifier: Modifier = Modifier,
    onTimeout: (() -> Unit)? = null,
) {
    val n =
        remember(readyCount) {
            NumberFormat.getIntegerInstance(Locale.getDefault()).format(readyCount)
        }
    ReadyPill(
        title = pluralStringResource(R.plurals.onb_ai_ready_title, readyCount, n),
        caption = stringResource(R.string.onb_ai_ready_caption),
        actionLabel = stringResource(R.string.onb_ai_ready_action),
        onAction = onTryIt,
        modifier = modifier,
        timeoutMs = READY_PILL_MS,
        onTimeout = onTimeout,
    )
}

/** §9.5: "Your photos are ready to search" · Search. [people] is null when faces are off. */
@Composable
fun SearchDonePill(
    total: Int,
    people: Int?,
    onSearch: () -> Unit,
    modifier: Modifier = Modifier,
    onTimeout: (() -> Unit)? = null,
) {
    val f = remember { NumberFormat.getIntegerInstance(Locale.getDefault()) }
    val caption =
        if (people == null || people <= 0)
            pluralStringResource(R.plurals.onb_ai_done_caption, total, f.format(total))
        else
            stringResource(
                R.string.onb_ai_done_caption_people,
                f.format(total),
                pluralStringResource(R.plurals.onb_ai_done_people, people, f.format(people)),
            )
    ReadyPill(
        title = stringResource(R.string.onb_ai_done_title),
        caption = caption,
        actionLabel = stringResource(R.string.onb_ai_done_action),
        onAction = onSearch,
        modifier = modifier,
        timeoutMs = DONE_PILL_MS,
        onTimeout = onTimeout,
    )
}

// ---- Sheet parts --------------------------------------------------------------------------------

@Composable
private fun SheetBody(content: @Composable ColumnScope.() -> Unit) {
    // LumaBottomSheet gives 4dp sides and 16dp bottom; this makes the spec's 8/16/40 with rows
    // keeping their own 16dp margin.
    Column(
        Modifier.fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(top = 8.dp, bottom = 24.dp),
        content = content,
    )
}

@Composable
private fun SheetHeader(count: String, headline: String, body: String) {
    val colors = LumaTheme.colors
    val pad = Modifier.padding(horizontal = LumaTheme.spacing.screenMargin)
    LumaText(
        count,
        style = LumaTheme.typography.caption,
        color = colors.contentSecondary,
        modifier = pad,
    )
    LumaText(
        headline,
        style = LumaTheme.typography.headline,
        color = colors.content,
        modifier = pad.padding(top = 6.dp).semantics { heading() },
    )
    LumaText(
        body,
        style = LumaTheme.typography.body,
        color = colors.contentSecondary,
        modifier = pad.padding(top = 8.dp),
    )
}

/** `LumaExampleQuery`: Newsreader italic 15/20 on sand at 60% (first-run.md §3). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExampleQueries(examples: List<String>) {
    val colors = LumaTheme.colors
    val style =
        LumaTheme.typography.date.copy(
            fontStyle = FontStyle.Italic,
            fontSize = 15.sp,
            lineHeight = 20.sp,
        )
    val fill = colors.accentContainer.copy(alpha = 0.6f)
    FlowRow(
        Modifier.padding(horizontal = LumaTheme.spacing.screenMargin).padding(top = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        examples.forEach { text ->
            LumaText(
                text,
                style = style,
                color = colors.onAccentContainer,
                maxLines = 1,
                modifier =
                    Modifier.background(fill, LumaTheme.shapes.pill)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
    }
}

@Composable
private fun FactRow(
    icon: ImageVector,
    title: String,
    supporting: String,
    error: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    val colors = LumaTheme.colors
    LumaListRow(
        title = title,
        supporting = supporting,
        leading = {
            LumaIconWell(
                icon,
                size = 40.dp,
                container = if (error) colors.errorContainer else colors.surfaceTint,
                tint = if (error) colors.error else colors.content,
            )
        },
        showChevron = onClick != null,
        onClick = onClick,
    )
}

/** `LumaDisclosure`: "How it works", a 48dp accent header that expands its content. */
@Composable
private fun HowItWorks(threshold: Int, initiallyExpanded: Boolean) {
    val colors = LumaTheme.colors
    val reduced = LumaTheme.motion.reduced
    var expanded by rememberSaveable { mutableStateOf(initiallyExpanded) }
    val turn by
        animateFloatAsState(
            if (expanded) 180f else 0f,
            if (reduced) tween(0) else tween(LumaDurations.CROSSFADE, easing = LumaEasing.Standard),
            label = "disclosure",
        )
    val margin = LumaTheme.spacing.screenMargin
    val expandedLabel =
        stringResource(
            if (expanded) R.string.onb_ai_disclosure_expanded
            else R.string.onb_ai_disclosure_collapsed
        )
    Row(
        Modifier.fillMaxWidth()
            .heightIn(min = 48.dp)
            .lumaClickable(role = Role.Button) { expanded = !expanded }
            .semantics { stateDescription = expandedLabel }
            .padding(horizontal = margin),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LumaText(
            stringResource(R.string.onb_ai_how_it_works),
            style = LumaTheme.typography.control,
            color = colors.accent,
            modifier = Modifier.weight(1f),
        )
        LumaIcon(
            LumaIcons.ChevronDown,
            null,
            tint = colors.accent,
            size = 22.dp,
            modifier = Modifier.graphicsLayer { rotationZ = turn },
        )
    }
    AnimatedVisibility(
        visible = expanded,
        enter =
            if (reduced) fadeIn(tween(LumaDurations.FADE_REDUCED))
            else expandVertically() + fadeIn(),
        exit =
            if (reduced) fadeOut(tween(LumaDurations.FADE_REDUCED))
            else shrinkVertically() + fadeOut(),
    ) {
        Column(
            Modifier.padding(horizontal = margin).padding(bottom = 4.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val body = LumaTheme.typography.body
            LumaText(
                stringResource(R.string.onb_ai_how_newest),
                style = body,
                color = colors.contentSecondary,
            )
            LumaText(
                stringResource(R.string.onb_ai_how_background),
                style = body,
                color = colors.contentSecondary,
            )
            // The slider lives in Settings; here it's the current value, read-only (§8.2).
            LumaText(
                stringResource(R.string.onb_ai_how_threshold, threshold),
                style = body.copy(fontWeight = FontWeight.Medium),
                color = colors.content,
            )
            LumaText(
                stringResource(R.string.onb_ai_how_space),
                style = body,
                color = colors.contentSecondary,
            )
        }
    }
}

@Composable
private fun SheetActions(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = LumaTheme.spacing.screenMargin),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        content = content,
    )
}

@Composable
private fun PrimaryAction(text: Int, onClick: () -> Unit) {
    LumaButton(
        text = stringResource(text),
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
        style = LumaButtonStyle.Primary,
    )
}

@Composable
private fun SecondaryAction(text: Int, onClick: () -> Unit) {
    LumaButton(
        text = stringResource(text),
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        style = LumaButtonStyle.Secondary,
    )
}

@Composable
private fun QuietAction(text: Int, onClick: () -> Unit) {
    LumaButton(
        onClick = onClick,
        style = LumaButtonStyle.Text,
        modifier = Modifier.fillMaxWidth(),
    ) {
        LumaText(stringResource(text), color = LumaTheme.colors.contentSecondary)
    }
}
