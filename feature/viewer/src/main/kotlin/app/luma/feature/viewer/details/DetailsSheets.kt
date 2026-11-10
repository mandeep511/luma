package app.luma.feature.viewer.details

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.luma.core.model.FaceId
import app.luma.core.model.MediaId
import app.luma.core.model.MediaItem
import app.luma.core.model.PersonCorrection
import app.luma.core.model.PersonId
import app.luma.core.model.WatermarkService
import app.luma.designsystem.component.LumaBottomSheet
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaListRow
import app.luma.designsystem.component.LumaTextField
import app.luma.designsystem.foundation.LumaIcon
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaHapticEvent
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.viewer.R
import app.luma.feature.viewer.ViewerDestination
import kotlinx.collections.immutable.persistentListOf

/** Which step of the correction sheet is showing. */
private enum class CorrectionStep {
    Options,
    Pick,
    Name,
}

/**
 * The people correction sheet (viewer-details.md §5.6, spec 08): opened by a second tap on a face.
 * One observation at a time; moving a face never merges identities. Every commit goes through
 * [actions] (local at once, re-clustering async) and comes back as a snackbar with Undo.
 *
 * [person] null hides the sheet. [photo] draws the 88dp face crop from the already-decoded pixels.
 */
@Composable
internal fun PeopleCorrectionSheet(
    person: DetailsPerson?,
    item: MediaItem,
    actions: DetailsActions,
    onNavigate: (ViewerDestination) -> Unit,
    onDismiss: () -> Unit,
    photo: @Composable (Modifier) -> Unit,
) {
    // Keep the last person while the sheet animates out.
    var shown by remember { mutableStateOf<DetailsPerson?>(null) }
    if (person != null) shown = person
    val p = shown
    var step by remember(p?.id) { mutableStateOf(CorrectionStep.Options) }
    val view = LocalView.current
    val haptics = LumaTheme.haptics
    val named = p?.name != null && p.kind != PersonKind.Unnamed
    val title =
        when {
            p == null -> null
            step == CorrectionStep.Pick -> stringResource(R.string.details_pick_title)
            step == CorrectionStep.Name -> stringResource(R.string.details_correct_name)
            named -> stringResource(R.string.details_correct_named_title, p.name!!)
            else -> stringResource(R.string.details_correct_unnamed_title)
        }
    fun commit(correction: PersonCorrection, name: String?) {
        haptics.perform(view, LumaHapticEvent.Confirm)
        actions.correct(correction, name)
        onDismiss()
    }
    LumaBottomSheet(visible = person != null, onDismissRequest = onDismiss, title = title) {
        if (p == null) return@LumaBottomSheet
        val face = p.faceId?.let(::FaceId)
        when (step) {
            CorrectionStep.Options -> {
                Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
                    LumaText(
                        stringResource(R.string.details_correct_subtitle),
                        style = LumaTheme.typography.caption,
                        color = LumaTheme.colors.contentSecondary,
                    )
                    val crop = p.face
                    if (crop != null) {
                        Spacer(Modifier.height(16.dp))
                        Box(
                            Modifier.size(88.dp)
                                .clip(CircleShape)
                                .background(LumaTheme.colors.surfacePlaceholder)
                        ) {
                            photo(Modifier.faceCropOf(crop, item))
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
                val personId = p.personId?.let(::PersonId)
                if (named && p.name != null) {
                    val name = p.name
                    LumaListRow(
                        stringResource(R.string.details_correct_yes, name),
                        supporting = stringResource(R.string.details_correct_yes_caption, name),
                        leading = { LumaIcon(LumaIcons.Check, null) },
                        enabled = face != null && personId != null,
                        onClick = { commit(PersonCorrection.Confirm(face!!, personId!!), name) },
                    )
                    LumaListRow(
                        stringResource(R.string.details_correct_someone_else),
                        supporting = stringResource(R.string.details_correct_someone_else_caption),
                        leading = { LumaIcon(LumaIcons.Swap, null) },
                        enabled = face != null,
                        onClick = { step = CorrectionStep.Pick },
                    )
                    LumaListRow(
                        stringResource(R.string.details_correct_not, name),
                        supporting = stringResource(R.string.details_correct_not_caption, name),
                        leading = { LumaIcon(LumaIcons.Close, null) },
                        enabled = face != null && personId != null,
                        onClick = {
                            commit(PersonCorrection.NotThisPerson(face!!, personId!!), name)
                        },
                    )
                    if (personId != null)
                        LumaListRow(
                            stringResource(R.string.details_correct_open_photos, name),
                            supporting =
                                p.photoCount?.let {
                                    pluralStringResource(R.plurals.details_photo_count, it, it)
                                },
                            leading = { LumaIcon(LumaIcons.Grid, null) },
                            showChevron = true,
                            onClick = {
                                onDismiss()
                                onNavigate(ViewerDestination.Person(personId))
                            },
                        )
                } else {
                    LumaListRow(
                        stringResource(R.string.details_correct_name),
                        leading = { LumaIcon(LumaIcons.Pencil, null) },
                        enabled = face != null || personId != null,
                        onClick = { step = CorrectionStep.Name },
                    )
                    LumaListRow(
                        stringResource(R.string.details_correct_same_as),
                        leading = { LumaIcon(LumaIcons.People, null) },
                        enabled = face != null,
                        onClick = { step = CorrectionStep.Pick },
                    )
                    LumaListRow(
                        stringResource(R.string.details_correct_stranger),
                        supporting = stringResource(R.string.details_correct_stranger_caption),
                        leading = { LumaIcon(LumaIcons.Person, null) },
                        enabled = face != null,
                        onClick = { commit(PersonCorrection.Stranger(face!!), null) },
                    )
                    LumaListRow(
                        stringResource(R.string.details_correct_not_face),
                        supporting = stringResource(R.string.details_correct_not_face_caption),
                        leading = { LumaIcon(LumaIcons.Close, null) },
                        enabled = face != null,
                        onClick = { commit(PersonCorrection.NotAFace(face!!), null) },
                    )
                }
                Spacer(Modifier.height(16.dp))
            }
            CorrectionStep.Pick -> {
                val choices by
                    remember(actions) { actions.peopleChoices() }
                        .collectAsStateWithLifecycle(persistentListOf())
                LumaListRow(
                    stringResource(R.string.details_pick_new),
                    supporting = stringResource(R.string.details_pick_new_caption),
                    leading = { LumaIcon(LumaIcons.PersonAdd, null) },
                    onClick = { step = CorrectionStep.Name },
                )
                choices.forEach { c ->
                    if (c.id == p.personId) return@forEach
                    LumaListRow(
                        c.name,
                        supporting =
                            pluralStringResource(
                                R.plurals.details_photo_count,
                                c.photoCount,
                                c.photoCount,
                            ),
                        leading = { LumaIcon(LumaIcons.Person, null) },
                        onClick = {
                            commit(PersonCorrection.MoveFace(face!!, PersonId(c.id)), c.name)
                        },
                    )
                }
                Spacer(Modifier.height(16.dp))
            }
            CorrectionStep.Name -> {
                var text by remember { mutableStateOf(p.name.orEmpty()) }
                val save = {
                    val name = text.trim()
                    if (name.isNotEmpty()) {
                        haptics.perform(view, LumaHapticEvent.Confirm)
                        if (named && face != null) {
                            // A named person's face going to a new person: move, don't rename.
                            actions.correct(PersonCorrection.MoveFaceToNewPerson(face, name), name)
                        } else {
                            actions.nameFace(p, name)
                        }
                        onDismiss()
                    }
                }
                Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
                    LumaTextField(
                        value = text,
                        onValueChange = { text = it },
                        label = stringResource(R.string.details_name_label),
                        keyboardOptions =
                            KeyboardOptions(
                                capitalization = KeyboardCapitalization.Words,
                                imeAction = ImeAction.Done,
                            ),
                        keyboardActions = KeyboardActions(onDone = { save() }),
                    )
                    Spacer(Modifier.height(16.dp))
                    LumaButton(
                        text = stringResource(R.string.details_name_save),
                        onClick = save,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(16.dp))
                }
            }
        }
    }
}

/** Two steps: the hand-off explanation, then "What did {service} say?". */
@Immutable internal data class WatermarkCheck(val service: WatermarkService, val asking: Boolean)

/**
 * "Check with Google / OpenAI" (viewer-details.md §6). Gallery never uploads anything: it opens the
 * service in the browser for the user to upload the photo themselves, then records only what the
 * user says they saw.
 */
@Composable
internal fun WatermarkCheckSheet(
    check: WatermarkCheck?,
    mediaId: MediaId,
    actions: DetailsActions,
    onChange: (WatermarkCheck?) -> Unit,
) {
    var shown by remember { mutableStateOf<WatermarkCheck?>(null) }
    if (check != null) shown = check
    val c = shown
    val context = LocalContext.current
    val google = c?.service == WatermarkService.Google
    val serviceName = if (google) "Google" else "OpenAI"
    val title =
        when {
            c == null -> null
            c.asking -> stringResource(R.string.details_result_title, serviceName)
            google -> stringResource(R.string.details_handoff_google_title)
            else -> stringResource(R.string.details_handoff_openai_title)
        }
    LumaBottomSheet(visible = check != null, onDismissRequest = { onChange(null) }, title = title) {
        if (c == null) return@LumaBottomSheet
        if (!c.asking) {
            LumaText(
                stringResource(
                    if (google) R.string.details_handoff_google_body
                    else R.string.details_handoff_openai_body
                ),
                Modifier.padding(horizontal = 24.dp).padding(bottom = 8.dp),
                style = LumaTheme.typography.body,
                color = LumaTheme.colors.contentSecondary,
            )
            LumaListRow(
                stringResource(
                    if (google) R.string.details_handoff_google_open
                    else R.string.details_handoff_openai_open
                ),
                supporting =
                    stringResource(
                        if (google) R.string.details_handoff_google_open_caption
                        else R.string.details_handoff_openai_open_caption
                    ),
                leading = { LumaIcon(LumaIcons.Link, null) },
                onClick = {
                    val url = if (google) SYNTHID_URL else OPENAI_VERIFY_URL
                    runCatching {
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse(url))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }
                    // Waiting for the user's answer when they come back.
                    onChange(c.copy(asking = true))
                },
            )
            LumaListRow(
                stringResource(R.string.details_cancel),
                leading = { LumaIcon(LumaIcons.Close, null) },
                onClick = { onChange(null) },
            )
        } else {
            LumaListRow(
                stringResource(R.string.details_result_found),
                leading = { LumaIcon(LumaIcons.Sparkle, null) },
                onClick = {
                    actions.recordWatermarkCheck(mediaId, c.service, true)
                    onChange(null)
                },
            )
            LumaListRow(
                stringResource(R.string.details_result_not_found),
                supporting = stringResource(R.string.details_result_not_found_caption),
                leading = { LumaIcon(LumaIcons.Check, null) },
                onClick = {
                    actions.recordWatermarkCheck(mediaId, c.service, false)
                    onChange(null)
                },
            )
            LumaListRow(
                stringResource(R.string.details_result_skip),
                leading = { LumaIcon(LumaIcons.Close, null) },
                onClick = { onChange(null) },
            )
        }
        Spacer(Modifier.height(16.dp))
    }
}

// TODO(product): confirm the hand-off URLs before release (viewer-details.md §11).
private const val SYNTHID_URL = "https://synthid.com"
private const val OPENAI_VERIFY_URL = "https://openai.com/verify"

/** Face crop for the correction sheet: the full photo laid out so [face] fills the box. */
private fun Modifier.faceCropOf(face: FaceRegion, item: MediaItem): Modifier =
    this.then(Modifier.faceCrop(face, orientedW(item), orientedH(item)))

private fun orientedW(item: MediaItem): Int =
    if (item.orientationDegrees % 180 != 0) item.heightPx else item.widthPx

private fun orientedH(item: MediaItem): Int =
    if (item.orientationDegrees % 180 != 0) item.widthPx else item.heightPx
