package app.luma.feature.people.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.luma.core.model.FolderSummary
import app.luma.designsystem.component.LumaBottomSheet
import app.luma.designsystem.component.LumaListRow
import app.luma.designsystem.component.LumaSwitch
import app.luma.designsystem.component.lumaScrollIndicator
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.people.R
import app.luma.feature.people.model.IndexScopeState
import java.text.NumberFormat

/**
 * The AI folder scope: every folder that has photos, with one switch each. All folders start on,
 * including folders the phone gains later, so turning one off is a deliberate act rather than the
 * default. The copy says exactly what changes (Search, People, understanding) and what does not
 * (the photos, their names, corrections and stored vectors).
 *
 * Rows are keyed by folder id and only the toggled switch recomposes; the screen's person grid is
 * not rebuilt by a switch.
 */
@Composable
internal fun IndexedFoldersSheet(
    visible: Boolean,
    scope: IndexScopeState,
    onSetIndexed: (folderId: Long, indexed: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    LumaBottomSheet(
        visible = visible,
        onDismissRequest = onDismiss,
        title = stringResource(R.string.people_index_scope_title),
        // The list owns scrolling; a nested scrollable body would fight it.
        scrollableBody = false,
    ) {
        val listState = rememberLazyListState()
        LazyColumn(
            Modifier.fillMaxWidth().heightIn(max = 468.dp).lumaScrollIndicator(listState),
            state = listState,
        ) {
            item(key = KEY_INDEX_SCOPE_INTRO, contentType = TYPE_INDEX_SCOPE_TEXT) {
                Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
                    LumaText(
                        stringResource(R.string.people_index_scope_body),
                        style = LumaTheme.typography.body,
                        color = LumaTheme.colors.contentSecondary,
                    )
                    if (scope.loaded) {
                        val format = remember { NumberFormat.getIntegerInstance() }
                        LumaText(
                            pluralStringResource(
                                R.plurals.people_index_scope_folders,
                                scope.total,
                                format.format(scope.enabled),
                                format.format(scope.total),
                            ),
                            style = LumaTheme.typography.bodyNumeric,
                            color = LumaTheme.colors.content,
                            modifier = Modifier.padding(top = 12.dp),
                        )
                        LumaText(
                            pluralStringResource(
                                R.plurals.people_index_scope_photos,
                                scope.enabledPhotos,
                                format.format(scope.enabledPhotos),
                            ),
                            style = LumaTheme.typography.caption,
                            color = LumaTheme.colors.contentSecondary,
                        )
                    }
                }
            }
            if (!scope.loaded) {
                item(key = KEY_INDEX_SCOPE_LOADING, contentType = TYPE_INDEX_SCOPE_TEXT) {
                    LumaText(
                        stringResource(R.string.people_index_scope_loading),
                        style = LumaTheme.typography.body,
                        color = LumaTheme.colors.contentSecondary,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                    )
                }
            } else if (scope.folders.isEmpty()) {
                item(key = KEY_INDEX_SCOPE_EMPTY, contentType = TYPE_INDEX_SCOPE_TEXT) {
                    LumaText(
                        stringResource(R.string.people_index_scope_empty),
                        style = LumaTheme.typography.body,
                        color = LumaTheme.colors.contentSecondary,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                    )
                }
            } else {
                items(
                    scope.folders,
                    key = { it.folder.id.value },
                    contentType = { TYPE_INDEX_SCOPE_FOLDER },
                ) { folder ->
                    IndexFolderRow(
                        folder = folder,
                        onSetIndexed = { onSetIndexed(folder.folder.id.value, it) },
                    )
                }
            }
            item(key = KEY_INDEX_SCOPE_FOOTER, contentType = TYPE_INDEX_SCOPE_TEXT) {
                Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
                    LumaText(
                        stringResource(R.string.people_index_scope_footer),
                        style = LumaTheme.typography.caption,
                        color = LumaTheme.colors.contentSecondary,
                    )
                }
            }
        }
    }
}

@Composable
private fun IndexFolderRow(folder: FolderSummary, onSetIndexed: (Boolean) -> Unit) {
    val label = folder.customLabel ?: folder.folder.displayName
    val format = remember { NumberFormat.getIntegerInstance() }
    val count =
        pluralStringResource(
            R.plurals.people_photo_count,
            folder.folder.itemCount,
            format.format(folder.folder.itemCount),
        )
    val supporting =
        folder.parentLabel?.let { parent -> "$count · ${folder.sourceLabel} · $parent" }
            ?: "$count · ${folder.sourceLabel}"
    LumaListRow(
        title = label,
        supporting = supporting,
        onClick = { onSetIndexed(!folder.indexed) },
        trailing = {
            LumaSwitch(checked = folder.indexed, onCheckedChange = onSetIndexed)
        },
    )
}

private const val KEY_INDEX_SCOPE_INTRO = "index-scope-intro"
private const val KEY_INDEX_SCOPE_LOADING = "index-scope-loading"
private const val KEY_INDEX_SCOPE_EMPTY = "index-scope-empty"
private const val KEY_INDEX_SCOPE_FOOTER = "index-scope-footer"
private const val TYPE_INDEX_SCOPE_TEXT = "index-scope-text"
private const val TYPE_INDEX_SCOPE_FOLDER = "index-scope-folder"
