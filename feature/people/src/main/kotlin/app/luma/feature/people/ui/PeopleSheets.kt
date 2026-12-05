package app.luma.feature.people.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.luma.designsystem.component.LumaBottomSheet
import app.luma.designsystem.component.lumaScrollIndicator
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaIconWell
import app.luma.designsystem.component.LumaListRow
import app.luma.designsystem.component.LumaRadio
import app.luma.designsystem.component.LumaTextField
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.foundation.lumaClickable
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.people.R
import app.luma.feature.people.data.FaceImageLoader
import app.luma.feature.people.model.NameRules
import app.luma.feature.people.model.PersonCard
import java.text.NumberFormat
import kotlinx.collections.immutable.ImmutableList

/** One row of a menu sheet. */
@Composable
internal fun SheetRow(
    title: String,
    onClick: () -> Unit,
    icon: ImageVector? = null,
    supporting: String? = null,
    destructive: Boolean = false,
) {
    LumaListRow(
        title = title,
        supporting = supporting,
        leading =
            icon?.let {
                {
                    LumaIconWell(
                        it,
                        size = 40.dp,
                        tint =
                            if (destructive) LumaTheme.colors.error else LumaTheme.colors.content,
                    )
                }
            },
        onClick = onClick,
    )
}

/** A menu in a sheet (overflow on People and on a person). */
@Composable
internal fun MenuSheet(
    visible: Boolean,
    onDismiss: () -> Unit,
    title: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    LumaBottomSheet(
        visible = visible,
        onDismissRequest = onDismiss,
        title = title,
        content = content,
    )
}

/**
 * Rename (or name) a person. Names are user-provided only; an empty field removes the name. When
 * the name is already someone else's, the sheet offers a merge instead (never automatic).
 */
@Composable
internal fun NameSheet(
    visible: Boolean,
    initial: String?,
    selfId: Long,
    others: ImmutableList<PersonCard>,
    onSave: (String) -> Unit,
    onMergeWith: (PersonCard) -> Unit,
    onDismiss: () -> Unit,
) {
    LumaBottomSheet(
        visible = visible,
        onDismissRequest = onDismiss,
        title = stringResource(R.string.people_name_title),
    ) {
        var text by rememberSaveable(visible, initial) { mutableStateOf(initial.orEmpty()) }
        val duplicate = remember(text, others) { NameRules.duplicateOf(text, others, selfId) }
        Column(
            Modifier.padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            LumaTextField(
                value = text,
                onValueChange = { if (NameRules.accepts(it)) text = it },
                label = stringResource(R.string.people_name_label),
                helper = stringResource(R.string.people_name_helper),
                keyboardOptions =
                    KeyboardOptions(
                        capitalization = KeyboardCapitalization.Words,
                        imeAction = ImeAction.Done,
                    ),
                keyboardActions = KeyboardActions(onDone = { onSave(text) }),
                notchColor = LumaTheme.colors.surfaceOverlay,
            )
            if (duplicate != null) {
                LumaText(
                    stringResource(R.string.people_name_taken, duplicate.name.orEmpty()),
                    style = LumaTheme.typography.body,
                    color = LumaTheme.colors.contentSecondary,
                )
                LumaButton(
                    stringResource(R.string.people_merge_with_named, duplicate.name.orEmpty()),
                    onClick = { onMergeWith(duplicate) },
                    style = LumaButtonStyle.Secondary,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (initial != null) {
                    LumaButton(
                        stringResource(R.string.people_remove_name),
                        onClick = { onSave("") },
                        style = LumaButtonStyle.Secondary,
                        modifier = Modifier.weight(1f),
                    )
                }
                LumaButton(
                    stringResource(R.string.people_save),
                    onClick = { onSave(text) },
                    enabled = NameRules.clean(text) != null || initial != null,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/**
 * Pick one person (mock 08 "Move to a different person"): avatars in a row with the selected one
 * ringed, an optional "Create person", and one primary action naming the target. Moving one
 * observation never merges identities; "Merge with…" uses the same picker, then its own review.
 */
@Composable
internal fun PersonPickerSheet(
    visible: Boolean,
    title: String,
    people: ImmutableList<PersonCard>,
    excludeId: Long?,
    suggestedId: Long?,
    images: FaceImageLoader,
    confirmLabel: @Composable (PersonCard?) -> String,
    onPick: (PersonCard) -> Unit,
    onDismiss: () -> Unit,
    onCreate: ((String) -> Unit)? = null,
) {
    LumaBottomSheet(visible = visible, onDismissRequest = onDismiss, title = title) {
        val candidates = remember(people, excludeId) { people.filter { it.key != excludeId } }
        var chosen by rememberSaveable(visible) { mutableLongStateOf(suggestedId ?: NONE) }
        var creating by rememberSaveable(visible) { mutableStateOf(false) }
        var newName by rememberSaveable(visible) { mutableStateOf("") }
        val row = rememberLazyListState()
        // Open on the face this decision is about instead of an arbitrary first avatar. The row
        // itself is the only horizontal scroller in the sheet, so a sideways drag never competes
        // with the sheet's vertical dismiss gesture.
        LaunchedEffect(visible, candidates) {
            if (!visible || creating) return@LaunchedEffect
            val at = candidates.indexOfFirst { it.key == chosen }
            if (at > 0) row.scrollToItem(at)
        }
        val canBack by remember { derivedStateOf { row.canScrollBackward } }
        val canForward by remember { derivedStateOf { row.canScrollForward } }
        val backAlpha by
            animateFloatAsState(
                if (canBack) 1f else 0f,
                tween(PICKER_EDGE_FADE_MS),
                label = "pickerBack",
            )
        val forwardAlpha by
            animateFloatAsState(
                if (canForward) 1f else 0f,
                tween(PICKER_EDGE_FADE_MS),
                label = "pickerForward",
            )
        val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
        val edge = LumaTheme.colors.surfaceOverlay
        Box(
            Modifier.fillMaxWidth().drawWithContent {
                drawContent()
                // The row runs under the sheet edge; a local fade says "there is more" without
                // adding an arrow, a track or a second control.
                val fade = PICKER_EDGE_FADE.toPx()
                if (backAlpha > 0f) {
                    drawRect(
                        brush =
                            Brush.horizontalGradient(
                                colors =
                                    if (rtl) listOf(edge.copy(alpha = 0f), edge)
                                    else listOf(edge, edge.copy(alpha = 0f)),
                                startX = if (rtl) size.width - fade else 0f,
                                endX = if (rtl) size.width else fade,
                            ),
                        alpha = backAlpha,
                    )
                }
                if (forwardAlpha > 0f) {
                    drawRect(
                        brush =
                            Brush.horizontalGradient(
                                colors =
                                    if (rtl) listOf(edge, edge.copy(alpha = 0f))
                                    else listOf(edge.copy(alpha = 0f), edge),
                                startX = if (rtl) 0f else size.width - fade,
                                endX = if (rtl) fade else size.width,
                            ),
                        alpha = forwardAlpha,
                    )
                }
            }
        ) {
            LazyRow(
                state = row,
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).testTag(PICKER_ROW_TAG),
                contentPadding = PaddingValues(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                items(candidates, key = { it.key }, contentType = { "person" }) { p ->
                    PersonAvatar(
                        p,
                        images,
                        selected = !creating && chosen == p.key,
                        onClick = {
                            creating = false
                            chosen = p.key
                        },
                    )
                }
                if (onCreate != null) {
                    item(key = "create") {
                        CreatePersonAvatar(
                            onClick = {
                                creating = true
                                chosen = NONE
                            }
                        )
                    }
                }
            }
        }
        Column(
            Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (creating && onCreate != null) {
                LumaTextField(
                    value = newName,
                    onValueChange = { if (NameRules.accepts(it)) newName = it },
                    label = stringResource(R.string.people_name_label),
                    helper = stringResource(R.string.people_name_helper),
                    keyboardOptions =
                        KeyboardOptions(
                            capitalization = KeyboardCapitalization.Words,
                            imeAction = ImeAction.Done,
                        ),
                    keyboardActions = KeyboardActions(onDone = { onCreate(newName) }),
                    notchColor = LumaTheme.colors.surfaceOverlay,
                )
                val clean = NameRules.clean(newName)
                LumaButton(
                    if (clean != null) stringResource(R.string.people_create_named, clean)
                    else stringResource(R.string.people_create_unnamed),
                    onClick = { onCreate(newName) },
                    leadingIcon = LumaIcons.PersonAdd,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                val target = candidates.firstOrNull { it.key == chosen }
                LumaButton(
                    confirmLabel(target),
                    onClick = { target?.let(onPick) },
                    enabled = target != null,
                    leadingIcon = LumaIcons.Person,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

/** "Move to {name}" / "Move to this person" for [PersonPickerSheet]. */
@Composable
internal fun moveLabel(target: PersonCard?): String {
    val name = target?.name
    return if (name != null) stringResource(R.string.people_move_to_named, name)
    else stringResource(R.string.people_move_to_unnamed)
}

/**
 * Whole-group merge review (its own review, spec 08): both groups with their counts, a choice of
 * which name is kept, and Merge. Undo reverses it.
 */
@Composable
internal fun MergeSheet(
    visible: Boolean,
    people: ImmutableList<PersonCard>,
    images: FaceImageLoader,
    onMerge: (into: PersonCard) -> Unit,
    onDismiss: () -> Unit,
) {
    LumaBottomSheet(
        visible = visible,
        onDismissRequest = onDismiss,
        title = pluralStringResource(R.plurals.people_merge_title, people.size, people.size),
        // The group list owns scrolling; apply the indicator to it rather than drawing a second
        // thumb on the sheet body.
        scrollableBody = false,
    ) {
        val listState = rememberLazyListState()
        // Default target: a named person (most photos first), else the biggest group.
        val default =
            remember(people) {
                people.filter { it.named }.maxByOrNull { it.photoCount }
                    ?: people.maxByOrNull { it.photoCount }
            }
        var into by rememberSaveable(visible, people) { mutableLongStateOf(default?.key ?: NONE) }
        val format = remember { NumberFormat.getIntegerInstance() }
        LumaText(
            stringResource(R.string.people_merge_body),
            style = LumaTheme.typography.body,
            color = LumaTheme.colors.contentSecondary,
            modifier = Modifier.padding(horizontal = 20.dp),
        )
        Spacer(Modifier.height(8.dp))
        LazyColumn(
            Modifier.heightIn(max = 360.dp).lumaScrollIndicator(listState),
            state = listState,
        ) {
            items(people, key = { it.key }, contentType = { MERGE_ROW }) { p ->
                Row(
                    Modifier.fillMaxWidth()
                        .lumaClickable(onClick = { into = p.key })
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FaceDot(p, images, size = 52.dp)
                    Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                        LumaText(
                            p.name ?: stringResource(R.string.people_unnamed),
                            style = LumaTheme.typography.title,
                            maxLines = 1,
                        )
                        LumaText(
                            pluralStringResource(
                                R.plurals.people_photo_count,
                                p.photoCount,
                                format.format(p.photoCount),
                            ),
                            style = LumaTheme.typography.bodyNumeric,
                            color = LumaTheme.colors.contentSecondary,
                        )
                    }
                    LumaRadio(selected = into == p.key, onClick = { into = p.key })
                }
            }
        }
        val target = people.firstOrNull { it.key == into }
        LumaButton(
            if (target?.name != null) stringResource(R.string.people_merge_into, target.name)
            else stringResource(R.string.people_merge_into_unnamed),
            onClick = { target?.let(onMerge) },
            enabled = target != null && people.size >= 2,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        )
    }
}

/**
 * "No" in review: every honest answer, never a forced binary (research: correction workbench).
 * Order: the most common fix first.
 */
@Composable
internal fun ReviewAnswersSheet(
    visible: Boolean,
    suggestedName: String?,
    onMoveToSomeoneElse: () -> Unit,
    onNotThisPerson: (() -> Unit)?,
    onStranger: () -> Unit,
    onNotAFace: () -> Unit,
    onDismiss: () -> Unit,
) {
    LumaBottomSheet(
        visible = visible,
        onDismissRequest = onDismiss,
        title = stringResource(R.string.people_other_answers),
    ) {
        SheetRow(stringResource(R.string.people_move_title), onMoveToSomeoneElse, LumaIcons.Person)
        if (onNotThisPerson != null) {
            SheetRow(
                if (suggestedName != null)
                    stringResource(R.string.people_not_named_leave, suggestedName)
                else stringResource(R.string.people_not_this_person),
                onNotThisPerson,
                LumaIcons.Close,
            )
        }
        SheetRow(stringResource(R.string.people_stranger), onStranger, LumaIcons.People)
        SheetRow(stringResource(R.string.people_not_a_face), onNotAFace, LumaIcons.Image)
    }
}

private const val NONE = Long.MIN_VALUE
private const val MERGE_ROW = 0

/** Edge fade width for the person row: enough to read as "more", narrow enough to keep faces. */
private val PICKER_EDGE_FADE = 28.dp

/** Matches the app's small state-change tempo; never a decorative entrance. */
private const val PICKER_EDGE_FADE_MS = 160

/** Test handle for the one horizontal scroller in the picker. */
internal const val PICKER_ROW_TAG = "person-picker-row"
