package app.luma.designsystem.component

import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
    previewCount: Int = 0,
    preview: (Int, Int) -> Modifier = { _, _ -> Modifier },
) {
    if (!visible) return
    val numbers = remember { NumberFormat.getIntegerInstance() }
    val count = facts.count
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
            if (!locked && previewCount > 0) {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val slots = if (maxWidth < 340.dp) 4 else 5
                    val shown = minOf(slots, previewCount, count)
                    val edge = ((maxWidth - 6.dp * (slots - 1)) / slots).coerceIn(1.dp, 100.dp)
                    val px = with(LocalDensity.current) { edge.roundToPx() }
                    val inline = maxWidth - (edge + 6.dp) * shown >= 160.dp * LocalDensity.current.fontScale
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        repeat(shown) { index ->
                            Box(
                                Modifier.size(edge).clip(LumaTheme.shapes.card)
                                    .background(LumaTheme.colors.surfaceRaised)
                                    .then(remember(facts, index, px) { preview(index, px) }),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (index == shown - 1 && count > shown) {
                                    Box(
                                        Modifier.size(edge).background(LumaTheme.colors.surface.copy(alpha = .85f)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        LumaText("+${numbers.format(count - shown + 1)}", style = LumaTheme.typography.controlSmall)
                                    }
                                }
                            }
                        }
                        if (inline) {
                            Row(Modifier.weight(1f).align(Alignment.CenterVertically)) {
                                ShareSize(locked, facts.bytes)
                            }
                        }
                    }
                    if (!inline) {
                        // Render the summary below the strip when the selection fills the row.
                        Box(Modifier.padding(top = edge + 12.dp)) { ShareSize(locked, facts.bytes) }
                    }
                }
            } else if (count > 0) {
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
                onClick = onConfirm,
                enabled = count > 0,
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
