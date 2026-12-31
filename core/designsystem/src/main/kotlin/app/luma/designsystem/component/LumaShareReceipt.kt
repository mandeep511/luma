package app.luma.designsystem.component

import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.border
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import app.luma.designsystem.foundation.lumaClickable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import app.luma.designsystem.icons.LumaIcons
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.luma.designsystem.R
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.theme.LumaTheme
import java.text.NumberFormat

/**
 * What a share is about to hand to another app, reduced to what the receipt says out loud. The same
 * shape is built by every surface that shares, so the privacy note cannot be skipped by using a
 * different grid.
 */
@Immutable
data class LumaShareFacts(
    val count: Int,
    val bytes: Long,
    val withLocation: Int,
    val locationUnknown: Int,
)

/**
 * The receipt before Android's chooser: count, bytes, known locations, and unknown locations called
 * unknown. Outside Locked the originals stay in the library; inside Locked the note says a copy
 * leaves the folder's protection. Shared by All, People and Search.
 */
@Composable
fun LumaShareReceiptSheet(
    visible: Boolean,
    facts: LumaShareFacts,
    locked: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    onRemovePreview: (suspend (Int) -> Unit)? = null,
    onRestoreSelection: (suspend () -> Unit)? = null,
    previewCount: Int = 0,
    preview: (Int, Int) -> Modifier = { _, _ -> Modifier },
) {
    if (!visible) return
    val numbers = remember { NumberFormat.getIntegerInstance() }
    val count = facts.count
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var focused by remember(facts, locked) { mutableStateOf<Int?>(null) }

    // Never launch the chooser while the payload and location totals disagree.
    fun revise(action: suspend () -> Unit) {
        if (locked || refreshing) return
        refreshing = true
        failed = false
        scope.launch {
            try {
                action()
                focused = null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed = true
            } finally {
                refreshing = false
            }
        }
    }

    LumaBottomSheet(
        visible = visible,
        onDismissRequest = onDismiss,
        title =
            pluralStringResource(
                R.plurals.luma_share_receipt_title,
                count,
                numbers.format(count),
            ),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val shown = minOf(previewCount, count)
            if (!locked && shown > 0) {
                val shape = LumaTheme.shapes.card
                val editable = count > 1 && onRemovePreview != null
                val edge = if (shown == 1) 128.dp else 96.dp
                val px = with(LocalDensity.current) { edge.roundToPx() }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(shown) { index ->
                        val active = focused == index
                        val description = stringResource(R.string.luma_share_preview, index + 1, count)
                        Box(
                            Modifier.size(edge)
                                .clip(shape)
                                .background(LumaTheme.colors.surface)
                                .then(remember(facts, index, px) { preview(index, px) })
                                .then(
                                    if (active) Modifier.border(3.dp, LumaTheme.colors.accent, shape)
                                    else Modifier
                                )
                                .semantics {
                                    contentDescription = description
                                    if (editable) selected = active
                                }
                                .then(
                                    if (editable) {
                                        Modifier.lumaClickable(shape = shape, enabled = !refreshing) {
                                            focused = if (active) null else index
                                        }
                                    } else Modifier
                                )
                        )
                    }
                    if (count > shown) {
                        item {
                            Box(Modifier.size(edge).clip(shape).background(LumaTheme.colors.surface),
                                contentAlignment = Alignment.Center) {
                                LumaText("+${numbers.format(count - shown)}", style = LumaTheme.typography.control)
                            }
                        }
                    }
                }
                val index = focused
                if (editable && index != null && index in 0 until shown && onRemovePreview != null) {
                    LumaButton(
                        text = stringResource(R.string.luma_share_exclude, index + 1),
                        leadingIcon = LumaIcons.Minus,
                        onClick = { revise { onRemovePreview(index) } },
                        style = LumaButtonStyle.Secondary,
                        enabled = !refreshing,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else if (editable) {
                    LumaText(
                        stringResource(
                            if (shown < count) R.string.luma_share_preview_subset
                            else R.string.luma_share_preview_hint
                        ),
                        style = LumaTheme.typography.caption,
                        color = LumaTheme.colors.contentSecondary,
                    )
                }
            }
            if (!locked && onRestoreSelection != null) {
                LumaButton(
                    text = stringResource(R.string.luma_share_restore),
                    leadingIcon = LumaIcons.Undo,
                    onClick = { revise(onRestoreSelection) },
                    enabled = !refreshing,
                    style = LumaButtonStyle.Text,
                )
            }
            if (failed) {
                LumaText(stringResource(R.string.luma_share_refresh_error), color = LumaTheme.colors.error)
            }
            if (count > 0) {
                ShareSize(locked, facts.bytes)
            } else {
                LumaText(stringResource(R.string.luma_share_unavailable), style = LumaTheme.typography.body)
            }
            if (facts.withLocation > 0) {
                LumaText(
                    pluralStringResource(
                        R.plurals.luma_share_receipt_location,
                        facts.withLocation,
                        numbers.format(facts.withLocation),
                    ),
                    style = LumaTheme.typography.body,
                    color = LumaTheme.colors.contentSecondary,
                )
            }
            if (facts.locationUnknown > 0) {
                LumaText(
                    pluralStringResource(
                        R.plurals.luma_share_receipt_location_unknown,
                        facts.locationUnknown,
                        numbers.format(facts.locationUnknown),
                    ),
                    style = LumaTheme.typography.body,
                    color = LumaTheme.colors.contentSecondary,
                )
            }
            if (count > 0) LumaText(
                stringResource(
                    if (locked) R.string.luma_share_receipt_locked_note
                    else R.string.luma_share_receipt_library_note
                ),
                style = LumaTheme.typography.body,
                color = if (locked) LumaTheme.colors.content else LumaTheme.colors.contentSecondary,
            )
            LumaButton(
                text = stringResource(R.string.luma_share_receipt_confirm),
                onClick = { if (!refreshing && !failed) onConfirm() },
                enabled = count > 0 && !refreshing && !failed,
                loading = refreshing,
                leadingIcon = LumaIcons.Share,
                modifier = Modifier.fillMaxWidth(),
            )
            LumaButton(
                text = stringResource(R.string.photo_action_cancel),
                onClick = onDismiss,
                style = LumaButtonStyle.Text,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun ShareSize(locked: Boolean, bytes: Long) {
    LumaText(
        stringResource(
            if (locked) R.string.luma_share_copy_size else R.string.luma_share_originals_size,
            Formatter.formatShortFileSize(LocalContext.current, bytes),
        ),
        style = LumaTheme.typography.title,
    )
}
