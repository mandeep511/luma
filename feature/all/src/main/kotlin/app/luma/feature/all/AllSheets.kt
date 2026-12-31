package app.luma.feature.all

import app.luma.core.imageloading.compose.originalPreview
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.Role
import app.luma.designsystem.foundation.LumaIcon
import app.luma.designsystem.icons.LumaIcons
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.luma.core.data.api.ShareFacts
import app.luma.core.model.MediaSort
import app.luma.core.model.TimelineDay
import app.luma.core.model.TimelineLayout
import app.luma.designsystem.component.LumaBottomSheet
import app.luma.designsystem.component.LumaDivider
import app.luma.designsystem.component.LumaListRow
import app.luma.designsystem.component.LumaSegmentedControl
import app.luma.designsystem.component.LumaShareFacts
import app.luma.designsystem.component.LumaShareReceiptSheet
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
            DensityChoices(columns, onColumns)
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
                stringResource(
                    when (sort) {
                        MediaSort.Taken -> R.string.all_taken_hint
                        MediaSort.Added -> R.string.all_added_hint
                        MediaSort.Modified -> R.string.all_modified_hint
                    }
                ),
                style = LumaTheme.typography.caption,
                color = LumaTheme.colors.contentSecondary,
            )
            onMoreSettings?.let { navigate ->
                LumaListRow(
                    title = stringResource(R.string.all_more_settings),
                    leading = { LumaIcon(LumaIcons.Settings, null) },
                    showChevron = true,
                    onClick = navigate,
                )
            }
            debugTools?.invoke(this)
        }
    }
}

/** Each diagram uses the same viewport. The real grid remains the live preview. */
@Composable
private fun DensityChoices(columns: Int, onColumns: (Int) -> Unit) {
    val colors = LumaTheme.colors
    Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        DENSITIES.forEach { count ->
            val active = columns == count
            val ink = if (active) colors.onAccentContainer else colors.contentSecondary
            Column(
                Modifier.weight(1f)
                    .background(if (active) colors.accentContainer else colors.surface, LumaTheme.shapes.control)
                    .selectable(selected = active, role = Role.RadioButton, onClick = { if (!active) onColumns(count) })
                    .padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Canvas(Modifier.size(36.dp, 26.dp)) {
                    val step = size.width / count
                    val side = step - 1.dp.toPx()
                    val rows = (size.height / step).toInt().coerceAtLeast(1)
                    val top = (size.height - rows * step) / 2f
                    repeat(rows) { row ->
                        repeat(count) { column ->
                            drawRect(ink, Offset(column * step, top + row * step), Size(side, side))
                        }
                    }
                }
                LumaText(count.toString(), style = LumaTheme.typography.control, color = ink)
            }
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
        LumaListRow(title = title, leading = { LumaIcon(LumaIcons.Trash, null) }, showChevron = true, onClick = onClick)
        return
    }
    val reported by count.collectAsStateWithLifecycle(initialValue = 0)
    val badge = recentlyDeletedBadgeCount(reported)
    LumaListRow(
        title = title,
        leading = { LumaIcon(LumaIcons.Trash, null) },
        showChevron = true,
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
        leading = { LumaIcon(LumaIcons.Lock, null) },
        showChevron = true,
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
 *
 * The words live in `core:designsystem`'s [LumaShareReceiptSheet], so People and Search show the
 * same receipt All and Locked show.
 */
@Composable
internal fun ShareReceiptSheet(
    visible: Boolean,
    facts: ShareFacts,
    thumbnails: app.luma.core.imageloading.ThumbnailPipeline,
    locked: Boolean,
    onRemovePreview: (suspend (Int) -> Unit)? = null,
    onRestoreSelection: (suspend () -> Unit)? = null,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    LumaShareReceiptSheet(
        visible = visible,
        facts =
            remember(facts) {
                LumaShareFacts(
                    count = facts.count,
                    bytes = facts.bytes,
                    withLocation = facts.withLocation,
                    locationUnknown = facts.locationUnknown,
                )
            },
        locked = locked,
        onRemovePreview = onRemovePreview,
        onRestoreSelection = onRestoreSelection,
        previewCount = facts.previews.size,
        preview = { index, px -> thumbnails.originalPreview(facts.previews[index], px) },
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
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
