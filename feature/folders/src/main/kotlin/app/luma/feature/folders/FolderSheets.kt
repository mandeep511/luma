package app.luma.feature.folders

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.luma.core.model.Capabilities
import app.luma.core.model.FolderSummary
import app.luma.designsystem.component.LumaBottomSheet
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaDialog
import app.luma.designsystem.component.LumaDivider
import app.luma.designsystem.component.LumaIconWell
import app.luma.designsystem.component.LumaListRow
import app.luma.designsystem.component.LumaTextField
import app.luma.designsystem.component.lumaScrollIndicator
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import java.text.NumberFormat

/** Keeps the last non-null value so a sheet's exit animation still has content to draw. */
internal class Retained<T : Any> {
    private var value: T? = null

    fun update(next: T?): T? {
        if (next != null) value = next
        return value
    }
}

/** Per-folder actions (mock 04: pin, rename display label, exclude, inspect source). */
@Composable
internal fun FolderActionsSheet(
    visible: Boolean,
    folder: FolderSummary?,
    onDismiss: () -> Unit,
    onTogglePin: (FolderSummary) -> Unit,
    onRename: (FolderSummary) -> Unit,
    onExclude: (FolderSummary) -> Unit,
    onInspect: (FolderSummary) -> Unit,
) {
    val held = remember { Retained<FolderSummary>() }
    val shown = held.update(folder)
    LumaBottomSheet(
        visible = visible && shown != null,
        onDismissRequest = onDismiss,
        title = shown?.label,
    ) {
        val f = shown ?: return@LumaBottomSheet
        SheetRow(
            icon = LumaIcons.Pin,
            title =
                stringResource(
                    if (f.pinned) R.string.folders_action_unpin else R.string.folders_action_pin
                ),
            supporting = stringResource(R.string.folders_action_pin_help),
            onClick = { onTogglePin(f) },
        )
        SheetRow(
            icon = LumaIcons.Pencil,
            title = stringResource(R.string.folders_action_rename),
            supporting = stringResource(R.string.folders_action_rename_help),
            onClick = { onRename(f) },
        )
        SheetRow(
            icon = LumaIcons.Lock,
            title = stringResource(R.string.folders_action_exclude),
            supporting = stringResource(R.string.folders_action_exclude_help),
            onClick = { onExclude(f) },
        )
        SheetRow(
            icon = LumaIcons.Info,
            title = stringResource(R.string.folders_action_inspect),
            supporting = stringResource(R.string.folders_action_inspect_help),
            onClick = { onInspect(f) },
        )
    }
}

@Composable
internal fun ColumnScope.SheetRow(
    icon: ImageVector,
    title: String,
    supporting: String?,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    LumaListRow(
        title = title,
        supporting = supporting,
        leading = { LumaIconWell(icon, size = 40.dp) },
        onClick = onClick,
        enabled = enabled,
    )
}

/** Root overflow: places that are not folders. */
@Composable
internal fun FoldersMoreSheet(
    visible: Boolean,
    excludedCount: Int,
    onDismiss: () -> Unit,
    onSources: () -> Unit,
    onExcluded: () -> Unit,
) {
    LumaBottomSheet(visible = visible, onDismissRequest = onDismiss) {
        SheetRow(
            icon = LumaIcons.SdCard,
            title = stringResource(R.string.folders_more_sources),
            supporting = stringResource(R.string.folders_more_sources_help),
            onClick = onSources,
        )
        SheetRow(
            icon = LumaIcons.Lock,
            title = stringResource(R.string.folders_more_excluded),
            supporting =
                pluralStringResource(
                    R.plurals.folders_more_excluded_help,
                    excludedCount,
                    NumberFormat.getInstance().format(excludedCount),
                ),
            onClick = onExcluded,
        )
    }
}

/** The one place to inspect and undo every exclusion (research: exclusions must be manageable). */
@Composable
internal fun ExcludedFoldersSheet(
    visible: Boolean,
    folders: List<FolderSummary>,
    onShowAgain: (FolderSummary) -> Unit,
    onDismiss: () -> Unit,
) {
    LumaBottomSheet(
        visible = visible,
        onDismissRequest = onDismiss,
        title = stringResource(R.string.folders_excluded_title),
        // The list is the sheet's one scroller; the body keeps a bounded height for it.
        scrollableBody = false,
    ) {
        LumaText(
            stringResource(R.string.folders_excluded_body),
            style = LumaTheme.typography.body,
            color = LumaTheme.colors.contentSecondary,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
        )
        if (folders.isEmpty()) {
            LumaText(
                stringResource(R.string.folders_excluded_none),
                style = LumaTheme.typography.body,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
            )
        } else {
            val listState = rememberLazyListState()
            LazyColumn(
                Modifier.fillMaxWidth().navigationBarsPadding().lumaScrollIndicator(listState),
                state = listState,
            ) {
                items(folders, key = { it.idValue }, contentType = { 0 }) { f ->
                    ExcludedRow(f, onShowAgain)
                    LumaDivider(inset = 24.dp)
                }
            }
        }
    }
}

@Composable
private fun ExcludedRow(folder: FolderSummary, onShowAgain: (FolderSummary) -> Unit) {
    LumaListRow(
        title = folder.label,
        supporting = folder.sourceLabel,
        trailing = {
            LumaButton(
                text = stringResource(R.string.folders_excluded_show),
                onClick = { onShowAgain(folder) },
                style = LumaButtonStyle.Text,
            )
        },
    )
}

/** Rename = display label only; the dialog says so (spec: never rename on disk). */
@Composable
internal fun RenameFolderDialog(
    folder: FolderSummary,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by rememberSaveable(folder.idValue) { mutableStateOf(folder.customLabel.orEmpty()) }
    LumaDialog(
        title = stringResource(R.string.folders_rename_title),
        body = stringResource(R.string.folders_rename_body, folder.folder.displayName),
        confirmLabel = stringResource(R.string.folders_save),
        onConfirm = { onConfirm(text) },
        onDismissRequest = onDismiss,
        dismissLabel = stringResource(R.string.folders_cancel),
        details = {
            LumaTextField(
                value = text,
                onValueChange = { text = it },
                label = stringResource(R.string.folders_rename_label),
                helper = stringResource(R.string.folders_rename_helper),
                modifier = Modifier.fillMaxWidth(),
            )
        },
    )
}

/** "Show source": the real path, the source, and what hiding means. Read-only. */
@Composable
internal fun InspectFolderDialog(folder: FolderSummary, onDismiss: () -> Unit) {
    val path = stringResource(R.string.folders_inspect_path, folder.folder.relativePath)
    val source = stringResource(R.string.folders_inspect_source, folder.sourceLabel)
    val availability =
        stringResource(
            if (folder.available) R.string.folders_inspect_available
            else R.string.folders_inspect_unavailable
        )
    val noMedia = stringResource(R.string.folders_inspect_nomedia)
    val capability = stringResource(capabilityLineRes(folder.capabilities))
    val body = buildString {
        append(path).append('\n').append(source).append('\n').append(availability)
        if (folder.hiddenByNoMedia) append('\n').append(noMedia)
        append('\n').append(capability)
    }
    LumaDialog(
        title = folder.label,
        body = body,
        confirmLabel = stringResource(R.string.folders_done),
        onConfirm = onDismiss,
        onDismissRequest = onDismiss,
        dismissLabel = stringResource(R.string.folders_close),
    )
}

internal fun capabilityLineRes(c: Capabilities): Int =
    when {
        Capabilities.Write !in c -> R.string.folders_cap_read_only
        Capabilities.Trash !in c -> R.string.folders_cap_no_trash
        else -> R.string.folders_cap_full
    }

/** What `.nomedia` does, in plain words (spec: not encryption; affects other apps). */
@Composable
internal fun NoMediaInfoDialog(onDismiss: () -> Unit) {
    LumaDialog(
        title = stringResource(R.string.folders_nomedia_title),
        body = stringResource(R.string.folders_nomedia_body),
        confirmLabel = stringResource(R.string.folders_done),
        onConfirm = onDismiss,
        onDismissRequest = onDismiss,
        dismissLabel = stringResource(R.string.folders_close),
    )
}

@Composable
internal fun CreateCollectionDialog(
    onCreate: (String) -> Unit,
    onDismiss: () -> Unit,
    initialName: String = "",
) {
    var text by rememberSaveable { mutableStateOf(initialName) }
    LumaDialog(
        title = stringResource(R.string.folders_new_collection),
        body = stringResource(R.string.folders_new_collection_body),
        confirmLabel = stringResource(R.string.folders_create),
        onConfirm = { if (text.isNotBlank()) onCreate(text) },
        onDismissRequest = onDismiss,
        dismissLabel = stringResource(R.string.folders_cancel),
        details = {
            LumaTextField(
                value = text,
                onValueChange = { text = it },
                label = stringResource(R.string.folders_collection_name),
                modifier = Modifier.fillMaxWidth(),
            )
        },
    )
}
