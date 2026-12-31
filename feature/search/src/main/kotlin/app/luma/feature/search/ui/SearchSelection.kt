package app.luma.feature.search.ui

import app.luma.core.imageloading.compose.originalPreview
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.luma.core.data.action.PhotoActionSession
import app.luma.core.data.api.ShareFacts
import app.luma.core.model.MediaId
import app.luma.core.model.PhotoAction
import app.luma.core.model.PhotoSpace
import app.luma.designsystem.component.LumaSelectionDock
import app.luma.designsystem.component.LumaDialog
import app.luma.designsystem.component.LumaLinkButton
import app.luma.designsystem.component.LumaSelectionTopBar
import app.luma.designsystem.component.LumaShareFacts
import app.luma.designsystem.component.LumaShareReceiptSheet
import app.luma.designsystem.component.LumaToolbarAction
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.photo.photoActionConfirmBody
import app.luma.designsystem.photo.photoActionConfirmLabel
import app.luma.designsystem.photo.photoActionConfirmTitle
import app.luma.designsystem.photo.photoActionLabel
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.search.R
import app.luma.feature.search.state.SearchController
import java.text.NumberFormat
import kotlinx.coroutines.launch

/**
 * The result selection's own chrome: a top bar that replaces the query field (same viewport, same
 * scroll offset) and the bottom action bar where the normal photo actions live next to the two
 * search-specific ones ("Why this matched" and "Find similar", both for a single result).
 *
 * It reads the selection itself, so a toggle recomposes this layer and the one cell whose ring
 * changed, never the search screen or the grid. The panel is only composed while something is
 * selected.
 */
@Composable
internal fun androidx.compose.foundation.layout.BoxScope.SearchSelectionLayer(
    thumbnails: app.luma.core.imageloading.ThumbnailPipeline,
    controller: SearchController,
    actions: ResultActions,
    media: PhotoActionSession?,
    moveToLocked: ((LongArray) -> Unit)?,
) {
    val selection = controller.selection
    if (selection.isEmpty()) return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    var pendingTrash by remember { mutableStateOf<LongArray?>(null) }
    var shareRequest by remember { mutableStateOf<ShareRequest?>(null) }
    val count = selection.size
    val numbers = remember { NumberFormat.getIntegerInstance() }
    val allSelected =
        controller.hits.isNotEmpty() && controller.hits.all { it.mediaId.value in selection }

    LaunchedEffect(Unit) {
        focus.clearFocus(force = true)
        keyboard?.hide()
    }
    // Selection owns Back before the search surface does, unless a sheet or dialog is above it;
    // the next Back after those closes the selection, then Search itself.
    BackHandler(
        enabled =
            controller.evidence == null && pendingTrash == null && shareRequest == null
    ) {
        controller.clearSelection()
    }

    LumaSelectionTopBar(
        title = pluralStringResource(R.plurals.search_selected_count, count, numbers.format(count)),
        onClose = controller::clearSelection,
        closeContentDescription = stringResource(R.string.search_cancel_selection),
        modifier =
            Modifier.fillMaxWidth()
                // A compact bar, sized to cover the query field it replaces while selection owns
                // the surface; the results keep their exact viewport and scroll offset.
                .heightIn(min = 64.dp)
                .background(LumaTheme.colors.canvas)
                // The bar floats over the query field: its whole footprint must swallow a tap so
                // the field can never take focus through it.
                .pointerInput(Unit) { detectTapGestures { } },
        actions = {
            LumaLinkButton(
                stringResource(
                    if (allSelected) R.string.search_deselect_all
                    else R.string.search_select_all
                ),
                onClick = {
                    if (allSelected) controller.clearSelection()
                    else controller.selectAllVisible()
                },
            )
        },
    )

    val only = if (count == 1) selection.first() else null
    LumaSelectionDock(Modifier.align(Alignment.BottomCenter)) {
        if (media != null) {
            LumaToolbarAction(
                icon = LumaIcons.Share,
                label = photoActionLabel(PhotoAction.Share, PhotoSpace.Library),
                onClick = {
                    val ids = selection.toLongArray()
                    scope.launch {
                        if (ids.isEmpty()) return@launch
                        shareRequest = ShareRequest(ids, media.shareFacts(ids))
                    }
                },
                modifier = Modifier.weight(1f),
            )
            if (moveToLocked != null && controller.selection.isNotEmpty()) {
                LumaToolbarAction(
                    icon = LumaIcons.Lock,
                    label = photoActionLabel(PhotoAction.MoveToLocked, PhotoSpace.Library),
                    onClick = {
                        val ids = selection.toLongArray()
                        moveToLocked(ids)
                        controller.clearSelection()
                    },
                    modifier = Modifier.weight(1f),
                )
            }
        }
        if (only != null) {
            LumaToolbarAction(
                icon = LumaIcons.Sparkle,
                label = stringResource(R.string.search_tile_evidence),
                onClick = {
                    controller.hitById(only)?.let(controller::showEvidence)
                },
                modifier = Modifier.weight(1f),
            )
            LumaToolbarAction(
                icon = LumaIcons.ImageQuery,
                label = stringResource(R.string.search_action_similar),
                onClick = {
                    controller.clearSelection()
                    controller.findSimilar(MediaId(only))
                },
                modifier = Modifier.weight(1f),
            )
        }
        if (media != null) {
            LumaToolbarAction(
                icon = LumaIcons.Trash,
                label = photoActionLabel(PhotoAction.Delete, PhotoSpace.Library),
                onClick = { pendingTrash = selection.toLongArray() },
                modifier = Modifier.weight(1f),
            )
        }
    }

    pendingTrash?.let { ids ->
        if (ids.isEmpty()) {
            pendingTrash = null
        } else {
            LumaDialog(
                title =
                    photoActionConfirmTitle(PhotoAction.Delete, PhotoSpace.Library, ids.size)
                        ?: return@let,
                body = photoActionConfirmBody(PhotoAction.Delete, PhotoSpace.Library),
                confirmLabel =
                    photoActionConfirmLabel(PhotoAction.Delete, PhotoSpace.Library).orEmpty(),
                dismissLabel = stringResource(R.string.search_cancel),
                icon = LumaIcons.Trash,
                destructive = true,
                onConfirm = {
                    pendingTrash = null
                    media?.trash(ids)
                    controller.removeHits(ids.toHashSet())
                },
                onDismissRequest = { pendingTrash = null },
            )
        }
    }

    shareRequest?.let { request ->
        val facts = request.facts
        LumaShareReceiptSheet(
            visible = true,
            facts =
                LumaShareFacts(
                    count = facts.count,
                    bytes = facts.bytes,
                    withLocation = facts.withLocation,
                    locationUnknown = facts.locationUnknown,
                ),
            locked = false,
            previewCount = facts.previews.size,
            onRemovePreview = { index ->
                val removed = facts.previews[index].id.value
                val ids = request.ids.filterNot { it == removed }.toLongArray()
                val updated = requireNotNull(media).shareFacts(ids)
                if (shareRequest === request) shareRequest = ShareRequest(ids, updated, request.originalIds)
            },
            onRestoreSelection =
                if (request.ids.size == request.originalIds.size) null
                else ({
                    val updated = requireNotNull(media).shareFacts(request.originalIds)
                    if (shareRequest === request) shareRequest = ShareRequest(request.originalIds, updated)
                }),
            preview = { index, px -> thumbnails.originalPreview(facts.previews[index], px) },
            onConfirm = {
                shareRequest = null
                scope.launch {
                    val uris = media?.shareUris(request.ids).orEmpty()
                    if (uris.isNotEmpty()) context.share(uris)
                }
            },
            onDismiss = { shareRequest = null },
        )
    }
}

/** The ids and receipt facts pinned when Share was tapped, before the chooser opens. */
private class ShareRequest(
    val ids: LongArray,
    val facts: ShareFacts,
    val originalIds: LongArray = ids,
)

/** The library's share chooser. One attachment uses SEND; several use SEND_MULTIPLE. */
private fun Context.share(uris: List<String>) {
    val parsed = uris.map(Uri::parse)
    if (parsed.isEmpty()) return
    val intent =
        if (parsed.size == 1) {
            Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, parsed[0])
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE)
                .putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(parsed))
        }
    intent.type = "*/*"
    intent.clipData =
        ClipData.newRawUri(null, parsed[0]).apply {
            parsed.drop(1).forEach { addItem(ClipData.Item(it)) }
        }
    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    startActivity(Intent.createChooser(intent, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
