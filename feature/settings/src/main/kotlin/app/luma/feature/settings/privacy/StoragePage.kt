package app.luma.feature.settings.privacy

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.luma.core.preferences.SettingDescriptor
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonSize
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaSkeletonLine
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.foundation.lumaSkeleton
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.settings.PageBody
import app.luma.feature.settings.SettingsController
import app.luma.feature.settings.SettingsCopy
import app.luma.feature.settings.ui.CustomRow
import app.luma.feature.settings.ui.SettingChevron
import app.luma.feature.settings.ui.SettingRow
import kotlinx.coroutines.launch

@Composable
private fun categoryColors(): List<Color> {
    val c = LumaTheme.colors
    return listOf(
        c.accent,
        c.accent.copy(alpha = 0.7f),
        c.accent.copy(alpha = 0.45f),
        c.content.copy(alpha = 0.6f),
        c.content.copy(alpha = 0.35f),
        c.content.copy(alpha = 0.2f),
    )
}

private class Row_(
    val category: StorageCategory,
    val title: String,
    val help: String,
    val action: String?,
)

private val Rows =
    mapOf(
        "storage.clear_thumbs" to
            Row_(StorageCategory.Thumbnails, "Thumbnails", "Rebuilt as you scroll", "Clear"),
        "storage.remove_models" to
            Row_(StorageCategory.Models, "Models", "Downloaded again when needed", "Remove"),
        "storage.clear_previews" to
            Row_(
                StorageCategory.UnsavedPreviews,
                "Unsaved previews",
                "Previews you haven't saved",
                "Clear",
            ),
        "storage.rebuild_index" to
            Row_(
                StorageCategory.Index,
                "Search and face index",
                "Rebuilt from your photos",
                "Rebuild",
            ),
    )

/** Custom rows of Storage & cache, by registry id. */
internal val storageRows: Map<String, CustomRow> =
    mapOf<String, CustomRow>(
        "storage.clear_thumbs" to { d, c, _ -> StorageRow(d, c, Rows.getValue(d.id)) },
        "storage.remove_models" to { d, c, _ -> StorageRow(d, c, Rows.getValue(d.id)) },
        "storage.clear_previews" to { d, c, _ -> StorageRow(d, c, Rows.getValue(d.id)) },
        "storage.rebuild_index" to
            { d, c, _ ->
                Column {
                    StorageRow(d, c, Rows.getValue(d.id))
                    // No registry entries for these two: shown as plain rows after the last action.
                    StorageRow(
                        null,
                        c,
                        Row_(
                            StorageCategory.SavedPreviews,
                            "Saved previews",
                            "Kept until you delete them in Wardrobe",
                            null,
                        ),
                    )
                    StorageRow(
                        null,
                        c,
                        Row_(
                            StorageCategory.Diagnostics,
                            "Diagnostics",
                            "Never more than 8 MB",
                            null,
                        ),
                    )
                }
            },
        "storage.empty_trash" to { d, c, _ -> TrashRow(d, c) },
    )

internal val storagePageBodies: Map<String, PageBody> =
    mapOf("storage" to { _, c, _ -> StorageHeader(c) })

@Composable
private fun sizeState(c: SettingsController, category: StorageCategory): State<Long?> {
    val sizes = c.env.privacy.storage.collectAsStateWithLifecycle()
    return remember(sizes, category) {
        derivedStateOf(structuralEqualityPolicy()) { sizes.value?.get(category) }
    }
}

/** Title, the "photos aren't counted" lead and the stacked bar; triggers the measurement. */
@Composable
private fun StorageHeader(c: SettingsController) {
    val sizes by c.env.privacy.storage.collectAsState()
    LaunchedEffect(Unit) { c.env.privacy.measure() }
    val colors = categoryColors()
    val track = LumaTheme.colors.accentContainer
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        LumaText(
            sizes?.let { "Gallery uses ${SettingsCopy.bytes(it.total)}" } ?: "Measuring…",
            style = LumaTheme.typography.headline.copy(fontFeatureSettings = "tnum"),
        )
        LumaText(
            "Your photos aren't counted here. They belong to their folders, not to Gallery.",
            Modifier.padding(top = 4.dp, bottom = 12.dp),
            style = LumaTheme.typography.body,
            color = LumaTheme.colors.contentSecondary,
        )
        val s = sizes
        Box(
            Modifier.fillMaxWidth()
                .height(14.dp)
                .clip(LumaTheme.shapes.pill)
                .then(if (s == null) Modifier.lumaSkeleton(LumaTheme.shapes.pill) else Modifier)
                .drawBehind {
                    if (s == null) return@drawBehind
                    drawRect(track)
                    val total = s.total.coerceAtLeast(1L).toFloat()
                    val gap = 2.dp.toPx()
                    var x = 0f
                    StorageCategory.entries.forEachIndexed { i, cat ->
                        val w = size.width * (s[cat] / total)
                        if (w > gap) {
                            drawRoundRect(
                                colors[i],
                                Offset(x, 0f),
                                Size(w - gap, size.height),
                                CornerRadius(2.dp.toPx()),
                            )
                        }
                        x += w
                    }
                }
        )
    }
}

/** One size slot: a skeleton while measuring, cross-fading to the value in the same fixed width. */
@Composable
private fun SizeSlot(state: State<Long?>) {
    val ready = animateFloatAsState(if (state.value == null) 0f else 1f, tween(240), label = "size")
    Box(Modifier.width(72.dp), contentAlignment = Alignment.CenterEnd) {
        Box(Modifier.graphicsLayer { alpha = 1f - ready.value }) { LumaSkeletonLine(width = 44.dp) }
        Box(Modifier.graphicsLayer { alpha = ready.value }) {
            LumaText(
                SettingsCopy.bytes(state.value ?: 0L),
                style = LumaTheme.typography.bodyNumeric,
                color = LumaTheme.colors.contentSecondary,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun StorageRow(d: SettingDescriptor?, c: SettingsController, row: Row_) {
    val size = sizeState(c, row.category)
    val swatch = categoryColors()[row.category.ordinal]
    var busy by remember { mutableStateOf(false) }
    SettingRow(
        row.title,
        staticSubtitle = row.help,
        role = null,
        leadingSwatch = swatch,
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SizeSlot(size)
                if (row.action != null && d != null) {
                    Spacer(Modifier.width(8.dp))
                    LumaButton(
                        if (busy) "Clearing…" else row.action,
                        {
                            val go = {
                                busy = true
                                c.scope.launch {
                                    val freed = c.runStorageAction(row.category)
                                    busy = false
                                    if (row.category == StorageCategory.Index)
                                        c.message("Rebuilding the search index")
                                    else c.message("Cleared ${SettingsCopy.bytes(freed)}")
                                }
                                Unit
                            }
                            when (row.category) {
                                StorageCategory.Models ->
                                    c.confirm(
                                        title = "Remove downloaded models?",
                                        body =
                                            "Search and faces stop working until the models download again.",
                                        confirmLabel = "Remove models",
                                    ) {
                                        go()
                                    }
                                StorageCategory.Index ->
                                    c.confirm(
                                        title = "Rebuild the search index?",
                                        body =
                                            "Gallery reads your photos again. This takes a while and waits for a charger.",
                                        confirmLabel = "Rebuild",
                                        destructive = false,
                                    ) {
                                        go()
                                    }
                                else -> go()
                            }
                        },
                        style =
                            if (row.category == StorageCategory.Models) LumaButtonStyle.Destructive
                            else LumaButtonStyle.Text,
                        size = LumaButtonSize.Compact,
                        enabled = size.value != null && !busy,
                    )
                }
            }
        },
    )
}

private suspend fun SettingsController.runStorageAction(category: StorageCategory): Long =
    if (category == StorageCategory.Index) {
        env.privacy.rebuildIndex()
        0L
    } else env.privacy.clear(category)

@Composable
private fun TrashRow(d: SettingDescriptor, c: SettingsController) {
    val sizes by c.env.privacy.storage.collectAsState()
    val items = sizes?.trashItems ?: 0
    SettingRow(
        "Trash" + if (sizes != null) " · " + SettingsCopy.plural(items, "item") else "",
        staticSubtitle = "Deleted items still on this phone",
        role = null,
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LumaText(
                    sizes?.let { SettingsCopy.bytes(it.trashBytes) } ?: "",
                    Modifier.width(72.dp),
                    style = LumaTheme.typography.bodyNumeric,
                    color = LumaTheme.colors.contentSecondary,
                    maxLines = 1,
                )
                if (items > 0) {
                    Spacer(Modifier.width(8.dp))
                    LumaButton(
                        "Empty",
                        {
                            c.confirm(
                                title = "Delete ${SettingsCopy.plural(items, "item")} permanently?",
                                body =
                                    "This can't be undone. ${SettingsCopy.bytes(sizes?.trashBytes ?: 0L)} is freed.",
                                confirmLabel = "Delete permanently",
                            ) {
                                c.scope.launch {
                                    if (c.env.privacy.emptyTrash()) c.message("Trash emptied")
                                }
                            }
                        },
                        style = LumaButtonStyle.Destructive,
                        size = LumaButtonSize.Compact,
                    )
                }
            }
        },
    )
}

/** Privacy & data summary row: "Gallery uses 1.9 GB · Trash holds 1.2 GB" plus a thin bar. */
@Composable
internal fun StorageSummaryRow(c: SettingsController) {
    val sizes by c.env.privacy.storage.collectAsState()
    val colors = categoryColors()
    val track = LumaTheme.colors.accentContainer
    SettingRow(
        "Storage & cache",
        staticSubtitle =
            sizes?.let {
                "Gallery uses ${SettingsCopy.bytes(it.total)} · Trash holds ${SettingsCopy.bytes(it.trashBytes)}"
            } ?: "Open to see what Gallery keeps",
        onClick = { c.open("storage") },
        trailing = { SettingChevron() },
        below = {
            val s = sizes
            Box(
                Modifier.fillMaxWidth().height(8.dp).clip(LumaTheme.shapes.pill).drawBehind {
                    drawRect(track)
                    if (s != null) {
                        val total = s.total.coerceAtLeast(1L).toFloat()
                        var x = 0f
                        StorageCategory.entries.forEachIndexed { i, cat ->
                            val w = size.width * (s[cat] / total)
                            drawRect(
                                colors[i],
                                Offset(x, 0f),
                                Size((w - 1.dp.toPx()).coerceAtLeast(0f), size.height),
                            )
                            x += w
                        }
                    }
                }
            )
        },
    )
}
