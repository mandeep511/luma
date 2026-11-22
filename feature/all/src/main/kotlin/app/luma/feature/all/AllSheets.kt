package app.luma.feature.all

import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.luma.core.data.api.ShareFacts
import app.luma.core.model.MediaSort
import app.luma.core.model.TimelineDay
import app.luma.core.model.TimelineLayout
import app.luma.designsystem.component.LumaBottomSheet
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaDivider
import app.luma.designsystem.component.LumaListRow
import app.luma.designsystem.component.LumaSegmentedControl
import app.luma.designsystem.component.lumaScrollIndicator
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.theme.LumaTheme
import java.text.NumberFormat
import kotlinx.coroutines.flow.Flow

/** View options (spec: density, sort; later fit, source lenses). Same choices as the gestures. */
@Composable
internal fun ViewOptionsSheet(
    visible: Boolean,
    columns: Int,
    sort: MediaSort,
    onColumns: (Int) -> Unit,
    onSort: (MediaSort) -> Unit,
    onDismiss: () -> Unit,
    debugTools: (@Composable ColumnScope.() -> Unit)?,
    onMoreSettings: (() -> Unit)? = null,
    onOpenRecentlyDeleted: (() -> Unit)? = null,
    recentlyDeletedCount: Flow<Int>? = null,
    onOpenLocked: (() -> Unit)? = null,
    lockedCount: Flow<Int>? = null,
) {
    LumaBottomSheet(
        visible = visible,
        onDismissRequest = onDismiss,
        title = stringResource(R.string.all_view_options),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Places first, then display settings. Locked and Recently deleted are doors, not
            // preferences; the hairline is the category boundary, and it keeps the doors above
            // the fold at every font scale and phone height.
            onOpenLocked?.let { navigate -> LockedRow(count = lockedCount, onClick = navigate) }
            onOpenRecentlyDeleted?.let { navigate ->
                RecentlyDeletedRow(count = recentlyDeletedCount, onClick = navigate)
            }
            if (onOpenLocked != null || onOpenRecentlyDeleted != null)
                LumaDivider(inset = LumaTheme.spacing.screenMargin)

            LumaText(
                stringResource(R.string.all_density),
                style = LumaTheme.typography.controlSmall,
            )
            val densityLabels = remember { DENSITIES.map { it.toString() } }
            LumaSegmentedControl(
                labels = densityLabels,
                selectedIndex = densityIndex(columns),
                onSelect = { onColumns(DENSITIES[it]) },
            )
            LumaText(stringResource(R.string.all_sort), style = LumaTheme.typography.controlSmall)
            val sortLabels =
                listOf(
                    stringResource(R.string.all_sort_taken),
                    stringResource(R.string.all_sort_added),
                    stringResource(R.string.all_sort_modified),
                )
            LumaSegmentedControl(
                labels = sortLabels,
                selectedIndex = sort.ordinal,
                onSelect = { onSort(MediaSort.entries[it]) },
            )
            LumaText(
                stringResource(R.string.all_sort_explainer),
                style = LumaTheme.typography.caption,
                color = LumaTheme.colors.contentSecondary,
            )
            onMoreSettings?.let { navigate ->
                LumaListRow(title = stringResource(R.string.all_more_settings), onClick = navigate)
            }
            debugTools?.invoke(this)
        }
    }
}

/**
 * "Recently deleted" row with the real number waiting in the trash. Nothing is shown at zero, so
 * the row never claims a count the repository did not report.
 */
@Composable
private fun RecentlyDeletedRow(count: Flow<Int>?, onClick: () -> Unit) {
    val numbers = remember { NumberFormat.getIntegerInstance() }
    val title = stringResource(R.string.all_recently_deleted)
    if (count == null) {
        LumaListRow(title = title, onClick = onClick)
        return
    }
    val reported by count.collectAsStateWithLifecycle(initialValue = 0)
    val badge = recentlyDeletedBadgeCount(reported)
    LumaListRow(
        title = title,
        supporting =
            badge?.let {
                pluralStringResource(R.plurals.all_recently_deleted_count, it, numbers.format(it))
            },
        onClick = onClick,
    )
}

/** The badge's count, or null when nothing is waiting: the row never shows a fabricated zero. */
internal fun recentlyDeletedBadgeCount(count: Int): Int? = count.takeIf { it > 0 }

/**
 * The Locked row is entry, not a badge: it is visible at zero so the place exists before the first
 * photo is put away. The count is the catalog's committed locked count, never a local tally.
 */
@Composable
private fun LockedRow(count: Flow<Int>?, onClick: () -> Unit) {
    val numbers = remember { NumberFormat.getIntegerInstance() }
    val reported = count?.collectAsStateWithLifecycle(initialValue = 0)?.value ?: 0
    LumaListRow(
        title = stringResource(R.string.all_locked),
        supporting =
            if (reported > 0)
                pluralStringResource(
                    R.plurals.all_locked_count,
                    reported,
                    numbers.format(reported),
                )
            else null,
        onClick = onClick,
    )
}

/**
 * The receipt before Android's chooser. Shared by the library and Locked so the consequence is
 * named in one place: count, bytes, known locations, and unknown locations called unknown. In
 * Locked the note must also say that a share creates a copy outside the folder's protection.
 */
@Composable
internal fun ShareReceiptSheet(
    visible: Boolean,
    facts: ShareFacts,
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
                R.plurals.all_share_receipt_title,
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
                    R.plurals.all_share_receipt_count,
                    count,
                    numbers.format(count),
                ) + " · " + Formatter.formatShortFileSize(context, facts.bytes),
                style = LumaTheme.typography.title,
            )
            if (facts.withLocation > 0) {
                LumaText(
                    pluralStringResource(
                        R.plurals.all_share_receipt_location,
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
                        R.plurals.all_share_receipt_location_unknown,
                        facts.locationUnknown,
                        numbers.format(facts.locationUnknown),
                    ),
                    style = LumaTheme.typography.body,
                    color = LumaTheme.colors.contentSecondary,
                )
            }
            LumaText(
                stringResource(
                    if (locked) R.string.all_share_receipt_locked_note
                    else R.string.all_share_receipt_library_note
                ),
                style = LumaTheme.typography.body,
                color = if (locked) LumaTheme.colors.content else LumaTheme.colors.contentSecondary,
            )
            LumaButton(
                text = stringResource(R.string.all_share_receipt_confirm),
                onClick = onConfirm,
                modifier = Modifier.fillMaxWidth(),
            )
            LumaButton(
                text = stringResource(R.string.all_cancel),
                onClick = onDismiss,
                style = LumaButtonStyle.Text,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Immutable private class MonthEntry(val monthKey: Int, val firstDayIndex: Int, val count: Int)

/**
 * The accessible alternative to scrubbing (spec): every month that has photos, newest first, with
 * its real count. Built from the layout's buckets, so it never touches the media table.
 */
@Composable
internal fun DatePickerSheet(
    visible: Boolean,
    layout: TimelineLayout,
    labels: DateLabels,
    onPick: (dayIndex: Int) -> Unit,
    onDismiss: () -> Unit,
) {
    LumaBottomSheet(
        visible = visible,
        onDismissRequest = onDismiss,
        title = stringResource(R.string.all_choose_date),
        // The month list is this sheet's one scroller; the title stays fixed above it.
        scrollableBody = false,
    ) {
        val listState = rememberLazyListState()
        val months =
            remember(layout) {
                List(layout.monthCount) { m ->
                    val from = layout.monthStart(m)
                    val to =
                        if (m + 1 < layout.monthCount) layout.monthStart(m + 1) else layout.dayCount
                    var count = 0
                    for (d in from until to) count += layout.count(d)
                    MonthEntry(TimelineDay.monthKey(layout.day(from)), from, count)
                }
            }
        val numbers = remember { NumberFormat.getIntegerInstance() }
        LazyColumn(
            Modifier.fillMaxWidth().heightIn(max = 480.dp).lumaScrollIndicator(listState),
            state = listState,
        ) {
            items(months, key = { it.firstDayIndex }, contentType = { 0 }) { month ->
                LumaListRow(
                    title = labels.monthYear(month.monthKey),
                    supporting =
                        pluralStringResource(
                            R.plurals.all_count,
                            month.count,
                            numbers.format(month.count),
                        ),
                    onClick = { onPick(month.firstDayIndex) },
                )
            }
        }
    }
}
