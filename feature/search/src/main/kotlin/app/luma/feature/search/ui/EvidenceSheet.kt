package app.luma.feature.search.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.luma.core.imageloading.compose.ThumbnailPainter
import app.luma.core.imageloading.compose.thumbnail
import app.luma.core.model.MatchStrength
import app.luma.core.model.SearchEvidence
import app.luma.core.model.SearchHit
import app.luma.designsystem.component.LumaBottomSheet
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonSize
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaImage
import app.luma.designsystem.component.LumaStatusLineDefaults
import app.luma.designsystem.foundation.LumaIcon
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.search.R
import app.luma.feature.search.state.SearchController

/**
 * "Why this matched" (single selection's bar action; long press now selects): the photo, then every
 * piece of evidence in plain words (spec: AI results show source evidence; strength as words, never
 * a percentage), then the example actions: Open, Find similar, More like this, Less like this.
 *
 * The sheet keeps the last hit while it animates out, so its content never empties mid-exit.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EvidenceSheet(controller: SearchController, actions: ResultActions) {
    val current = controller.evidence
    // A long press on a result must not leave the search keyboard over the evidence.
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    LaunchedEffect(current) {
        if (current != null) {
            focus.clearFocus(force = true)
            keyboard?.hide()
        }
    }
    // Plain holder (not state): keeps the last hit drawn while the sheet animates out.
    val last = remember { arrayOfNulls<SearchHit>(1) }
    if (current != null) last[0] = current
    val shown = current ?: last[0]
    LumaBottomSheet(
        visible = current != null,
        onDismissRequest = controller::dismissEvidence,
        title = stringResource(R.string.search_evidence_title),
    ) {
        val hit = shown ?: return@LumaBottomSheet
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 24.dp)) {
            EvidencePhoto(hit, actions)
            Spacer(Modifier.height(16.dp))
            for (e in hit.evidence) EvidenceRow(e, controller)
            Spacer(Modifier.height(20.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                LumaButton(
                    stringResource(R.string.search_action_open),
                    onClick = {
                        controller.dismissEvidence()
                        actions.open(hit.mediaId.value)
                    },
                    size = LumaButtonSize.Compact,
                )
                LumaButton(
                    stringResource(R.string.search_action_similar),
                    onClick = { controller.findSimilar(hit.mediaId) },
                    style = LumaButtonStyle.Secondary,
                    size = LumaButtonSize.Compact,
                    leadingIcon = LumaIcons.ImageQuery,
                )
                LumaButton(
                    stringResource(R.string.search_action_more_like),
                    onClick = { controller.moreLikeThis(hit.mediaId) },
                    style = LumaButtonStyle.Text,
                    size = LumaButtonSize.Compact,
                )
                LumaButton(
                    stringResource(R.string.search_action_less_like),
                    onClick = { controller.lessLikeThis(hit.mediaId) },
                    style = LumaButtonStyle.Text,
                    size = LumaButtonSize.Compact,
                )
            }
        }
    }
}

@Composable
private fun EvidencePhoto(hit: SearchHit, actions: ResultActions) {
    val painter = remember(hit.mediaId) { ThumbnailPainter() }
    val density = LocalDensity.current
    val widthPx =
        with(density) { (LocalConfiguration.current.screenWidthDp.dp - 48.dp).roundToPx() }
    LumaImage(
        painter = painter,
        modifier =
            Modifier.fillMaxWidth()
                .height(220.dp)
                .thumbnail(
                    pipeline = actions.pipeline,
                    painter = painter,
                    mediaId = hit.mediaId.value,
                    revision = hit.revision,
                    rotationDegrees = 0,
                    uri = hit.uri,
                    sizePx = widthPx,
                ),
    )
}

@Composable
private fun EvidenceRow(evidence: SearchEvidence, controller: SearchController) {
    val colors = LumaTheme.colors
    val locale = LocalConfiguration.current.locales[0]
    val (icon, text) =
        when (evidence) {
            is SearchEvidence.Visual ->
                LumaIcons.Sparkle to
                    AnnotatedString(
                        stringResource(
                            when (evidence.strength) {
                                MatchStrength.Strong -> R.string.search_evidence_visual_strong
                                MatchStrength.Good -> R.string.search_evidence_visual_good
                                MatchStrength.Weak -> R.string.search_evidence_visual_weak
                            }
                        )
                    )
            is SearchEvidence.Text -> {
                val emphasis = remember(colors) { LumaStatusLineDefaults.emphasis(colors) }
                val label = stringResource(R.string.search_evidence_text)
                LumaIcons.Pencil to
                    remember(evidence, emphasis) {
                        buildAnnotatedString {
                            append(label)
                            append(": ")
                            append(highlighted(evidence, emphasis))
                        }
                    }
            }
            is SearchEvidence.Person -> {
                val name =
                    controller.personNames[evidence.personId]
                        ?: stringResource(R.string.search_scope_person_unnamed)
                LumaIcons.Person to
                    AnnotatedString(stringResource(R.string.search_evidence_person, name))
            }
            is SearchEvidence.PersonInPhoto -> {
                val name =
                    controller.personNames[evidence.personId]
                        ?: stringResource(R.string.search_scope_person_unnamed)
                LumaIcons.Person to
                    AnnotatedString(stringResource(R.string.search_evidence_person_in_photo, name))
            }
            is SearchEvidence.Thing ->
                LumaIcons.Frame to
                    AnnotatedString(stringResource(R.string.search_evidence_thing, evidence.label))
            is SearchEvidence.Place ->
                LumaIcons.Compass to
                    AnnotatedString(
                        stringResource(R.string.search_evidence_place, evidence.placeName)
                    )
            is SearchEvidence.Date -> {
                val label = remember(evidence.range, locale) { formatRange(evidence.range, locale) }
                LumaIcons.Calendar to
                    AnnotatedString(stringResource(R.string.search_evidence_date, label))
            }
            is SearchEvidence.Metadata ->
                LumaIcons.Info to
                    AnnotatedString(
                        stringResource(
                            R.string.search_evidence_metadata,
                            evidence.field,
                            evidence.value,
                        )
                    )
        }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LumaIcon(icon, contentDescription = null, tint = colors.accent, size = 20.dp)
        Spacer(Modifier.width(14.dp))
        LumaText(text, style = LumaTheme.typography.body, color = colors.contentSecondary)
    }
}

/** The OCR snippet with the matched ranges emphasised (ranges index into the snippet). */
private fun highlighted(
    e: SearchEvidence.Text,
    emphasis: SpanStyle,
): AnnotatedString = buildAnnotatedString {
    val s = e.snippet
    var at = 0
    for (r in e.ranges.sortedBy { it.first }) {
        val start = r.first.coerceIn(0, s.length)
        val end = (r.last + 1).coerceIn(start, s.length)
        if (start < at) continue
        append(s.substring(at, start))
        withStyle(emphasis) { append(s.substring(start, end)) }
        at = end
    }
    append(s.substring(at))
}
