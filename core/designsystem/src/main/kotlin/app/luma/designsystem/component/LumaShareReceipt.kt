package app.luma.designsystem.component

import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
) {
    if (!visible) return
    val context = LocalContext.current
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
            LumaText(
                pluralStringResource(
                    R.plurals.luma_share_receipt_count,
                    count,
                    numbers.format(count),
                ) + " · " + Formatter.formatShortFileSize(context, facts.bytes),
                style = LumaTheme.typography.title,
            )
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
            LumaText(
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
