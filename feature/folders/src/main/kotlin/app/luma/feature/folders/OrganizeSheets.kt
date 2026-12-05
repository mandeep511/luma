package app.luma.feature.folders

import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.luma.core.model.Capabilities
import app.luma.core.model.FolderSummary
import app.luma.core.model.MediaCollection
import app.luma.core.model.MovePlan
import app.luma.designsystem.component.LumaBottomSheet
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaDialog
import app.luma.designsystem.component.LumaDivider
import app.luma.designsystem.component.LumaIconWell
import app.luma.designsystem.component.LumaLinkButton
import app.luma.designsystem.component.LumaListRow
import app.luma.designsystem.component.LumaProgressRing
import app.luma.designsystem.component.LumaSearchField
import app.luma.designsystem.component.LumaStatusLead
import app.luma.designsystem.component.LumaStatusLine
import app.luma.designsystem.component.lumaScrollIndicator
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import java.text.NumberFormat

/**
 * The Organize flow's sheets, one per [OrganizeStage] (mock 03). Reads [OrganizeController.stage]
 * and nothing else that changes quickly: progress is read in [MoveProgressLine] only.
 */
@Composable
internal fun OrganizeHost(vm: FolderDetailViewModel) {
    val controller = vm.organize
    when (val stage = controller.stage) {
        OrganizeStage.Idle,
        is OrganizeStage.Running -> Unit
        is OrganizeStage.Menu -> OrganizeMenuSheet(stage.selection.count, controller)
        OrganizeStage.Working ->
            LumaBottomSheet(visible = true, onDismissRequest = {}) {
                Box(
                    Modifier.fillMaxWidth().navigationBarsPadding().padding(32.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    LumaProgressRing(progress = null, size = 28.dp)
                }
            }
        is OrganizeStage.ChooseCollection -> CollectionChooserSheet(stage.ids.size, vm, controller)
        is OrganizeStage.ChooseDestination ->
            DestinationSheet(stage.ids.size, stage.copy, vm, controller)
        is OrganizeStage.Review -> MoveReviewSheet(stage, controller)
        is OrganizeStage.Result -> MoveResultDialog(stage, controller)
    }
}

@Composable
private fun OrganizeMenuSheet(count: Int, controller: OrganizeController) {
    LumaBottomSheet(
        visible = true,
        onDismissRequest = controller::dismiss,
        title =
            pluralStringResource(
                R.plurals.folders_organize_title,
                count,
                NumberFormat.getInstance().format(count),
            ),
    ) {
        SheetRow(
            icon = LumaIcons.Collection,
            title = stringResource(R.string.folders_organize_add),
            supporting = stringResource(R.string.folders_organize_add_help),
            onClick = controller::chooseCollection,
        )
        SheetRow(
            icon = LumaIcons.Folder,
            title = stringResource(R.string.folders_organize_move),
            supporting = stringResource(R.string.folders_organize_move_help),
            onClick = { controller.chooseDestination(copy = false) },
        )
        SheetRow(
            icon = LumaIcons.FolderFilled,
            title = stringResource(R.string.folders_organize_copy),
            supporting = stringResource(R.string.folders_organize_copy_help),
            onClick = { controller.chooseDestination(copy = true) },
        )
    }
}

@Composable
private fun CollectionChooserSheet(
    count: Int,
    vm: FolderDetailViewModel,
    controller: OrganizeController,
) {
    val collections by vm.collectionList.collectAsStateWithLifecycle()
    var creating by rememberSaveable { mutableStateOf(false) }
    LumaBottomSheet(
        visible = true,
        onDismissRequest = controller::back,
        title =
            pluralStringResource(
                R.plurals.folders_add_to_collection_title,
                count,
                NumberFormat.getInstance().format(count),
            ),
        // The capped list owns scrolling; its thumb must not be doubled by the sheet body.
        scrollableBody = false,
    ) {
        val listState = rememberLazyListState()
        SheetRow(
            icon = LumaIcons.Plus,
            title = stringResource(R.string.folders_new_collection),
            supporting = stringResource(R.string.folders_add_new_help),
            onClick = { creating = true },
        )
        LumaDivider(inset = 24.dp)
        LazyColumn(
            Modifier.heightIn(max = 360.dp)
                .navigationBarsPadding()
                .lumaScrollIndicator(listState),
            state = listState,
        ) {
            items(collections, key = { it.id.value }, contentType = { 0 }) { c ->
                CollectionChoice(c) { controller.addTo(c) }
            }
        }
    }
    if (creating) {
        CreateCollectionDialog(
            onCreate = {
                creating = false
                controller.createCollection(it)
            },
            onDismiss = { creating = false },
        )
    }
}

@Composable
private fun CollectionChoice(c: MediaCollection, onClick: () -> Unit) {
    val count =
        pluralStringResource(
            R.plurals.folders_item_count,
            c.itemCount,
            NumberFormat.getInstance().format(c.itemCount),
        )
    LumaListRow(
        title = c.name,
        supporting = count,
        leading = { LumaIconWell(LumaIcons.Collection, size = 40.dp) },
        onClick = onClick,
    )
}

@Composable
private fun DestinationSheet(
    count: Int,
    copy: Boolean,
    vm: FolderDetailViewModel,
    controller: OrganizeController,
) {
    val all by vm.destinationList.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var creating by rememberSaveable { mutableStateOf(false) }
    val choices =
        remember(all, query, copy) {
            all.filter { f ->
                Capabilities.Write in f.capabilities &&
                    (copy || !controller.isOrigin(f)) &&
                    (query.isBlank() ||
                        f.label.contains(query, ignoreCase = true) ||
                        f.folder.relativePath.contains(query, ignoreCase = true))
            }
        }
    val formatted = NumberFormat.getInstance().format(count)
    LumaBottomSheet(
        visible = true,
        onDismissRequest = controller::back,
        title =
            if (copy) pluralStringResource(R.plurals.folders_copy_to_title, count, formatted)
            else pluralStringResource(R.plurals.folders_move_to_title, count, formatted),
        scrollableBody = false,
    ) {
        val listState = rememberLazyListState()
        LumaSearchField(
            value = query,
            onValueChange = { query = it },
            placeholder = stringResource(R.string.folders_find_folder),
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        SheetRow(
            icon = LumaIcons.Plus,
            title = stringResource(R.string.folders_new_folder),
            supporting = stringResource(R.string.folders_new_folder_help),
            onClick = { creating = true },
        )
        LumaDivider(inset = 24.dp)
        if (choices.isEmpty()) {
            LumaText(
                stringResource(R.string.folders_no_destinations),
                style = LumaTheme.typography.body,
                color = LumaTheme.colors.contentSecondary,
                modifier = Modifier.padding(24.dp),
            )
        } else {
            LazyColumn(
                Modifier.heightIn(max = 360.dp)
                    .navigationBarsPadding()
                    .lumaScrollIndicator(listState)
                    .testTag(DESTINATION_LIST_TEST_TAG),
                state = listState,
            ) {
                items(choices, key = { it.idValue }, contentType = { 0 }) { f ->
                    DestinationRow(f) {
                        controller.pickDestination(
                            f.folder.sourceId,
                            f.folder.relativePath,
                            f.label,
                        )
                    }
                }
            }
        }
    }
    if (creating) {
        val sourceId = controller.originSourceId() ?: all.firstOrNull()?.folder?.sourceId
        CreateCollectionDialogFolder(
            enabled = sourceId != null,
            onCreate = { name ->
                creating = false
                if (sourceId != null) {
                    controller.pickDestination(sourceId, NEW_FOLDER_ROOT + "/" + name, name)
                }
            },
            onDismiss = { creating = false },
        )
    }
}

/** New physical folders are created under Pictures (the MediaStore-sanctioned root for photos). */
private const val NEW_FOLDER_ROOT = "Pictures"

/** Test tag for the capped destination list, so a UI test can scroll it before choosing. */
internal const val DESTINATION_LIST_TEST_TAG = "folders_destination_list"

@Composable
private fun DestinationRow(f: FolderSummary, onClick: () -> Unit) {
    LumaListRow(
        title = f.label,
        supporting = f.sourceLabel + " · " + f.folder.relativePath,
        leading = { LumaIconWell(LumaIcons.Folder, size = 40.dp) },
        onClick = onClick,
    )
}

/** Name entry for a new folder; strips path separators so the name is one segment. */
@Composable
private fun CreateCollectionDialogFolder(
    enabled: Boolean,
    onCreate: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by rememberSaveable { mutableStateOf("") }
    LumaDialog(
        title = stringResource(R.string.folders_new_folder),
        body = stringResource(R.string.folders_new_folder_body),
        confirmLabel = stringResource(R.string.folders_continue),
        onConfirm = {
            val clean = text.trim().replace(Regex("[\\\\/:*?\"<>|]"), "")
            if (enabled && clean.isNotEmpty()) onCreate(clean)
        },
        onDismissRequest = onDismiss,
        dismissLabel = stringResource(R.string.folders_cancel),
        details = {
            app.luma.designsystem.component.LumaTextField(
                value = text,
                onValueChange = { text = it },
                label = stringResource(R.string.folders_folder_name),
                modifier = Modifier.fillMaxWidth(),
            )
        },
    )
}

/** The reviewed plan (spec: capability-aware review). Nothing has changed yet. */
@Composable
private fun MoveReviewSheet(stage: OrganizeStage.Review, controller: OrganizeController) {
    val plan = stage.plan
    val context = LocalContext.current
    val fmt = NumberFormat.getInstance()
    val total = stage.ids.size
    val movable = plan.movableCount
    val title =
        pluralStringResource(
            if (plan.copy) R.plurals.folders_review_copy_title
            else R.plurals.folders_review_move_title,
            movable,
            fmt.format(movable),
            stage.destinationLabel,
        )
    LumaBottomSheet(visible = true, onDismissRequest = controller::back, title = title) {
        ReviewLine(
            icon = LumaIcons.Folder,
            text = stringResource(R.string.folders_review_to, plan.destinationRelativePath),
        )
        if (plan.crossProvider) {
            ReviewLine(
                icon = LumaIcons.SdCard,
                text =
                    stringResource(
                        if (plan.copy) R.string.folders_review_cross_copy
                        else R.string.folders_review_cross_move
                    ),
            )
        }
        if (plan.nameConflicts > 0) {
            ReviewLine(
                icon = LumaIcons.Image,
                text =
                    pluralStringResource(
                        R.plurals.folders_review_conflicts,
                        plan.nameConflicts,
                        fmt.format(plan.nameConflicts),
                    ),
            )
        }
        ReviewLine(icon = LumaIcons.Info, text = spaceLine(context, plan))
        if (movable < total) {
            val left = total - movable
            ReviewLine(
                icon = LumaIcons.Alert,
                text =
                    pluralStringResource(
                        R.plurals.folders_review_skipped,
                        left,
                        fmt.format(left),
                    ),
            )
        }
        plan.blockedReason?.let { ReviewLine(icon = LumaIcons.Alert, text = it, error = true) }
        Row(
            Modifier.fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LumaButton(
                text = stringResource(R.string.folders_cancel),
                onClick = controller::dismiss,
                style = LumaButtonStyle.Text,
            )
            LumaButton(
                text =
                    stringResource(
                        if (plan.copy) R.string.folders_review_confirm_copy
                        else R.string.folders_review_confirm_move,
                        fmt.format(movable),
                    ),
                onClick = controller::confirm,
                enabled = plan.blockedReason == null && movable > 0,
            )
        }
    }
}

private fun spaceLine(context: android.content.Context, plan: MovePlan): String {
    val needed = Formatter.formatShortFileSize(context, plan.bytesRequired)
    val free = plan.bytesAvailable
    return if (free == null) context.getString(R.string.folders_review_space_unknown, needed)
    else
        context.getString(
            R.string.folders_review_space,
            needed,
            Formatter.formatShortFileSize(context, free),
        )
}

@Composable
private fun ReviewLine(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    text: String,
    error: Boolean = false,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        app.luma.designsystem.foundation.LumaIcon(
            icon,
            contentDescription = null,
            size = 20.dp,
            tint = if (error) LumaTheme.colors.error else LumaTheme.colors.contentSecondary,
        )
        LumaText(
            text,
            style = LumaTheme.typography.body,
            color = if (error) LumaTheme.colors.error else LumaTheme.colors.content,
        )
    }
}

/**
 * "Moving 3 of 8 to Goa" with a ring. The text and fraction lambdas read the controller's progress
 * state, so only this line updates as items finish; the grid never recomposes.
 */
@Composable
internal fun MoveProgressLine(
    stage: OrganizeStage.Running,
    controller: OrganizeController,
    modifier: Modifier = Modifier,
) {
    val res = LocalContext.current.resources
    val fmt = remember { NumberFormat.getInstance() }
    val copy = stage.plan.copy
    val label = stage.destinationLabel
    val lead =
        remember(controller) {
            LumaStatusLead.Progress(
                fraction = {
                    val total = controller.progressTotal
                    if (total <= 0L) 0f
                    else (controller.progressDone.toFloat() / total).coerceIn(0f, 1f)
                }
            )
        }
    LumaStatusLine(
        text = {
            AnnotatedString(
                res.getString(
                    if (copy) R.string.folders_progress_copying
                    else R.string.folders_progress_moving,
                    fmt.format(controller.progressDone),
                    fmt.format(controller.progressTotal),
                    label,
                )
            )
        },
        lead = lead,
        modifier = modifier,
        action = {
            LumaLinkButton(
                text = stringResource(R.string.folders_stop),
                onClick = controller::stop,
            )
        },
    )
}

/** A move that did not fully complete: the numbers, the retry, and what stayed safe. */
@Composable
private fun MoveResultDialog(stage: OrganizeStage.Result, controller: OrganizeController) {
    val fmt = NumberFormat.getInstance()
    val moved = stage.done.moved.size
    val failed = stage.done.failed.size
    val crossMove = stage.plan.crossProvider && !stage.plan.copy
    LumaDialog(
        title =
            stringResource(
                if (stage.plan.copy) R.string.folders_result_title_copy
                else R.string.folders_result_title_move,
                fmt.format(moved),
                fmt.format(failed),
            ),
        body =
            stringResource(
                if (crossMove) R.string.folders_result_body_cross else R.string.folders_result_body
            ),
        confirmLabel = stringResource(R.string.folders_retry, fmt.format(failed)),
        onConfirm = controller::retryFailed,
        onDismissRequest = controller::closeResult,
        dismissLabel = stringResource(R.string.folders_done),
    )
}
